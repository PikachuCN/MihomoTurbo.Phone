package com.mihomoturbo.phone.update

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class AppUpdateClientTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun fetchManifest_rejectsBlankServerUrlAndPlainHttpWhenStrict() = runTest {
        val strictClient = HttpAppUpdateClient(allowCleartextForTests = false)

        val emptyRes = strictClient.fetchManifest(serverUrl = "   ", token = "secret", localProxyPort = 7890)
        assertTrue(emptyRes.isFailure)
        assertTrue(emptyRes.exceptionOrNull()?.message?.contains("请先配置") == true)

        val httpRes = strictClient.fetchManifest(serverUrl = "http://127.0.0.1:8080")
        assertTrue(httpRes.isFailure)
        assertTrue(httpRes.exceptionOrNull()?.message?.contains("HTTPS") == true)
    }

    @Test
    fun fetchManifest_sendsBearerOnSameOriginAndStripsOnCrossOriginRedirect() = runTest {
        val sameOriginAuth = AtomicReference<String?>(null)
        val sameOriginRedirectAuth = AtomicReference<String?>(null)
        val crossOriginAuth = AtomicReference<String?>(null)

        val payloadBytes = "fake-apk-binary-payload-v1.2.0".toByteArray(StandardCharsets.UTF_8)
        val sha256 = sha256Hex(payloadBytes)
        val manifestJson = buildManifestJson(
            version = "1.2.0",
            versionCode = 1002000,
            size = payloadBytes.size.toLong(),
            sha256 = sha256,
        )

        MiniHttpTestServer { req ->
            crossOriginAuth.set(req.headers["authorization"])
            MiniHttpResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = manifestJson.toByteArray(StandardCharsets.UTF_8),
            )
        }.use { originB ->
            MiniHttpTestServer { req ->
                when (req.target) {
                    "/latest.json" -> {
                        sameOriginAuth.set(req.headers["authorization"])
                        MiniHttpResponse(
                            statusCode = 302,
                            headers = mapOf("Location" to "/same-origin-hop.json"),
                        )
                    }
                    "/same-origin-hop.json" -> {
                        sameOriginRedirectAuth.set(req.headers["authorization"])
                        MiniHttpResponse(
                            statusCode = 302,
                            headers = mapOf("Location" to "http://127.0.0.1:${originB.port}/final-latest.json"),
                        )
                    }
                    else -> MiniHttpResponse(statusCode = 404)
                }
            }.use { originA ->
                val client = HttpAppUpdateClient(allowCleartextForTests = true)
                val result = client.fetchManifest(
                    serverUrl = "http://127.0.0.1:${originA.port}",
                    token = "my-secret-token",
                    localProxyPort = null,
                )

                assertTrue("应成功跟随重定向拉取清单: ${result.exceptionOrNull()}", result.isSuccess)
                val fetched = result.getOrThrow()
                assertFalse(fetched.viaProxy)
                assertEquals("1.2.0", fetched.manifest.version)
                assertEquals("Bearer my-secret-token", sameOriginAuth.get())
                assertEquals("Bearer my-secret-token", sameOriginRedirectAuth.get())
                assertNull("跨源重定向必须剥离 Authorization 头", crossOriginAuth.get())
            }
        }
    }

    @Test
    fun fetchManifest_fallsBackToLocalProxyOnDirectNetworkFailureAndSkipsFallbackOnHttp401() = runTest {
        val payloadBytes = "proxy-fallback-apk-data".toByteArray(StandardCharsets.UTF_8)
        val manifestJson = buildManifestJson(
            version = "1.3.0",
            versionCode = 1003000,
            size = payloadBytes.size.toLong(),
            sha256 = sha256Hex(payloadBytes),
        )

        // 获取已关闭端口，使直连触发 ConnectException
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        val proxyHits = AtomicInteger(0)
        val proxyAuth = AtomicReference<String?>(null)

        MiniHttpTestServer { req ->
            proxyHits.incrementAndGet()
            proxyAuth.set(req.headers["authorization"])
            MiniHttpResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = manifestJson.toByteArray(StandardCharsets.UTF_8),
            )
        }.use { proxyServer ->
            MiniHttpTestServer {
                MiniHttpResponse(statusCode = 401)
            }.use { authFailServer ->
                val client = HttpAppUpdateClient(
                    connectTimeoutMs = 2000,
                    readTimeoutMs = 2000,
                    allowCleartextForTests = true,
                )

                // 1. 直连关闭端口失败 -> 自动回退本地混合代理并成功
                val fallbackRes = client.fetchManifest(
                    serverUrl = "http://127.0.0.1:$closedPort",
                    token = "proxy-token",
                    localProxyPort = proxyServer.port,
                )
                assertTrue("直连失败应自动回退本地代理成功: ${fallbackRes.exceptionOrNull()}", fallbackRes.isSuccess)
                val fetched = fallbackRes.getOrThrow()
                assertTrue(fetched.viaProxy)
                assertEquals("1.3.0", fetched.manifest.version)
                assertEquals(1, proxyHits.get())
                assertEquals("Bearer proxy-token", proxyAuth.get())

                // 2. HTTP 401 业务状态码不得触发代理回退
                val unauthRes = client.fetchManifest(
                    serverUrl = "http://127.0.0.1:${authFailServer.port}",
                    token = "wrong-token",
                    localProxyPort = proxyServer.port,
                )
                assertTrue(unauthRes.isFailure)
                assertTrue(unauthRes.exceptionOrNull() is UpdateHttpStatusException)
                assertEquals(401, (unauthRes.exceptionOrNull() as UpdateHttpStatusException).statusCode)
                assertEquals("HTTP 401 不得回退本地代理", 1, proxyHits.get())
            }
        }
    }

    @Test
    fun downloadApk_verifiesSha256ReusesCacheCleansStaleSupportsProxyFallbackAndBlocksTamperedPayload() = runTest {
        val validApkBytes = ByteArray(128 * 1024) { (it % 251).toByte() }
        val validSha = sha256Hex(validApkBytes)
        val tamperedApkBytes = validApkBytes.copyOf().also { it[100] = (it[100].toInt() xor 0xFF).toByte() }

        val validHits = AtomicInteger(0)
        val cdnAuth = AtomicReference<String?>(null)

        MiniHttpTestServer { req ->
            cdnAuth.set(req.headers["authorization"])
            MiniHttpResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/vnd.android.package-archive"),
                body = validApkBytes,
            )
        }.use { cdnServer ->
            MiniHttpTestServer { req ->
                when (req.target) {
                    "/releases/v1.2.0/MihomoTurbo-v1.2.0-arm64-v8a.apk" -> {
                        validHits.incrementAndGet()
                        MiniHttpResponse(
                            statusCode = 302,
                            headers = mapOf("Location" to "http://127.0.0.1:${cdnServer.port}/signed.apk"),
                        )
                    }
                    "/releases/v1.2.0/tampered.apk" -> {
                        MiniHttpResponse(
                            statusCode = 200,
                            headers = mapOf("Content-Type" to "application/vnd.android.package-archive"),
                            body = tamperedApkBytes,
                        )
                    }
                    else -> MiniHttpResponse(statusCode = 404)
                }
            }.use { originServer ->
                val cacheDir = tempFolder.newFolder("apk_cache")
                val updatesDir = File(cacheDir, HttpAppUpdateClient.UPDATES_SUBDIR).apply { mkdirs() }
                val staleOldApk = File(updatesDir, "MihomoTurbo-v1.0.0-arm64-v8a.apk").apply { writeText("old-apk") }

                val client = HttpAppUpdateClient(allowCleartextForTests = true)
                val manifestUrl = "http://127.0.0.1:${originServer.port}/latest.json"
                val asset = UpdateAsset(
                    abi = "arm64-v8a",
                    fileName = "MihomoTurbo-v1.2.0-arm64-v8a.apk",
                    path = "releases/v1.2.0/MihomoTurbo-v1.2.0-arm64-v8a.apk",
                    sizeBytes = validApkBytes.size.toLong(),
                    sha256 = validSha,
                )

                // 1. 首次下载（跨源 302 剥离 Bearer、进度上报、SHA-256 强校验、旧 APK 清理）
                val progressReports = mutableListOf<Pair<Long, Long>>()
                val firstRes = client.downloadApk(
                    manifestUrl = manifestUrl,
                    asset = asset,
                    version = "1.2.0",
                    token = "secret-download-token",
                    cacheDir = cacheDir,
                    onProgress = { dl, total -> progressReports += dl to total },
                )
                assertTrue("首次下载应成功: ${firstRes.exceptionOrNull()}", firstRes.isSuccess)
                val first = firstRes.getOrThrow()
                assertFalse(first.reusedCache)
                assertFalse(first.viaProxy)
                assertEquals(validSha, first.sha256)
                assertEquals(validApkBytes.size.toLong(), first.file.length())
                assertTrue(progressReports.isNotEmpty())
                assertEquals(validApkBytes.size.toLong(), progressReports.last().first)
                assertNull("APK 下载跨源重定向必须剥离 Authorization 头", cdnAuth.get())
                assertFalse("过期旧版本 APK 应已被自动清理", staleOldApk.exists())
                assertEquals(1, validHits.get())

                // 2. 二次下载同一版本：直接命中 SHA-256 校验通过的本地缓存，零网络请求
                val secondRes = client.downloadApk(
                    manifestUrl = manifestUrl,
                    asset = asset,
                    version = "1.2.0",
                    cacheDir = cacheDir,
                )
                assertTrue(secondRes.isSuccess)
                assertTrue(secondRes.getOrThrow().reusedCache)
                assertEquals(1, validHits.get())

                // 3. 篡改包拦截：SHA-256 校验失败并彻底清理 .part 与目标文件
                val tamperedAsset = UpdateAsset(
                    abi = "arm64-v8a",
                    fileName = "tampered.apk",
                    path = "releases/v1.2.0/tampered.apk",
                    sizeBytes = tamperedApkBytes.size.toLong(),
                    sha256 = validSha,
                )
                val tamperedRes = client.downloadApk(
                    manifestUrl = manifestUrl,
                    asset = tamperedAsset,
                    version = "1.2.0",
                    cacheDir = cacheDir,
                )
                assertTrue(tamperedRes.isFailure)
                assertTrue(tamperedRes.exceptionOrNull()?.message?.contains("SHA-256") == true)
                assertFalse(File(updatesDir, "tampered.apk").exists())
                assertFalse(File(updatesDir, "tampered.apk.part").exists())

                // 4. APK 下载直连失败 -> 自动回退本地代理并校验通过
                val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val proxyCacheDir = tempFolder.newFolder("apk_proxy_cache")
                val proxyAsset = asset.copy(fileName = "proxy-fallback.apk")
                val proxyDlRes = client.downloadApk(
                    manifestUrl = "http://127.0.0.1:$closedPort/latest.json",
                    asset = proxyAsset,
                    version = "1.2.0",
                    localProxyPort = cdnServer.port,
                    cacheDir = proxyCacheDir,
                )
                assertTrue("APK 直连失败应自动回退本地代理: ${proxyDlRes.exceptionOrNull()}", proxyDlRes.isSuccess)
                assertTrue(proxyDlRes.getOrThrow().viaProxy)
                assertEquals(validSha, proxyDlRes.getOrThrow().sha256)
            }
        }
    }

    @Test
    fun fetchManifest_rejectsMismatchedAppIdAndTooManyRedirects() = runTest {
        val wrongAppManifest = """
            {
              "schemaVersion": 1,
              "appId": "com.other.unrelated.app",
              "version": "2.0.0",
              "tag": "v2.0.0",
              "versionCode": 2000000,
              "assets": [
                {
                  "abi": "arm64-v8a",
                  "fileName": "other.apk",
                  "path": "releases/v2.0.0/other.apk",
                  "sizeBytes": 1024,
                  "sha256": "${"a".repeat(64)}"
                }
              ]
            }
        """.trimIndent()

        MiniHttpTestServer { req ->
            when (req.target) {
                "/latest.json" -> MiniHttpResponse(
                    statusCode = 200,
                    headers = mapOf("Content-Type" to "application/json"),
                    body = wrongAppManifest.toByteArray(StandardCharsets.UTF_8),
                )
                "/loop/latest.json" -> MiniHttpResponse(
                    statusCode = 302,
                    headers = mapOf("Location" to "/loop/latest.json"),
                )
                else -> MiniHttpResponse(statusCode = 404)
            }
        }.use { server ->
            val client = HttpAppUpdateClient(allowCleartextForTests = true)

            val mismatchRes = client.fetchManifest("http://127.0.0.1:${server.port}")
            assertTrue(mismatchRes.isFailure)
            assertTrue(mismatchRes.exceptionOrNull()?.message?.contains("应用标识不匹配") == true)

            val loopRes = client.fetchManifest("http://127.0.0.1:${server.port}/loop")
            assertTrue(loopRes.isFailure)
            assertTrue(loopRes.exceptionOrNull()?.message?.contains("重定向次数超过上限") == true)
        }
    }

    private fun buildManifestJson(
        version: String,
        versionCode: Int,
        size: Long,
        sha256: String,
    ): String {
        return """
            {
              "schemaVersion": 1,
              "appId": "com.mihomoturbo.phone",
              "version": "$version",
              "tag": "v$version",
              "versionCode": $versionCode,
              "publishedAt": "2026-12-04T07:00:00Z",
              "signingMode": "release",
              "notes": "修复若干问题并优化稳定性",
              "assets": [
                {
                  "abi": "arm64-v8a",
                  "fileName": "MihomoTurbo-v$version-arm64-v8a.apk",
                  "path": "releases/v$version/MihomoTurbo-v$version-arm64-v8a.apk",
                  "sizeBytes": $size,
                  "sha256": "$sha256"
                }
              ]
            }
        """.trimIndent()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return bytesToLowerHex(digest)
    }

    private data class MiniHttpRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
    )

    private data class MiniHttpResponse(
        val statusCode: Int,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    /**
     * 轻量纯标准库 `ServerSocket` HTTP/1.1 测试桩（兼容 Android 单元测试 bootclasspath，无外部依赖）。
     */
    private class MiniHttpTestServer(
        private val handler: (MiniHttpRequest) -> MiniHttpResponse,
    ) : Closeable {
        private val serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        private val executor = Executors.newCachedThreadPool()

        val port: Int
            get() = serverSocket.localPort

        init {
            executor.execute {
                while (running.get()) {
                    val socket = try {
                        serverSocket.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    executor.execute { handleSocket(socket) }
                }
            }
        }

        private fun handleSocket(socket: Socket) {
            socket.use { s ->
                s.soTimeout = 5000
                val input = BufferedInputStream(s.getInputStream())
                val requestLine = readLineCrLf(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0]
                val target = parts[1]
                val headers = LinkedHashMap<String, String>()
                while (true) {
                    val line = readLineCrLf(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val name = line.substring(0, idx).trim().lowercase(Locale.ROOT)
                        val value = line.substring(idx + 1).trim()
                        headers[name] = value
                    }
                }
                val resp = handler(MiniHttpRequest(method = method, target = target, headers = headers))
                val reason = when (resp.statusCode) {
                    200 -> "OK"
                    302 -> "Found"
                    401 -> "Unauthorized"
                    403 -> "Forbidden"
                    404 -> "Not Found"
                    else -> "Status"
                }
                val headerBuilder = StringBuilder()
                headerBuilder.append("HTTP/1.1 ").append(resp.statusCode).append(' ').append(reason).append("\r\n")
                for ((k, v) in resp.headers) {
                    headerBuilder.append(k).append(": ").append(v).append("\r\n")
                }
                headerBuilder.append("Content-Length: ").append(resp.body.size).append("\r\n")
                headerBuilder.append("Connection: close\r\n\r\n")
                val out = s.getOutputStream()
                out.write(headerBuilder.toString().toByteArray(StandardCharsets.ISO_8859_1))
                if (resp.body.isNotEmpty()) {
                    out.write(resp.body)
                }
                out.flush()
            }
        }

        private fun readLineCrLf(input: BufferedInputStream): String? {
            val buf = ByteArrayOutputStream()
            var sawAny = false
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (sawAny) buf.toString(StandardCharsets.ISO_8859_1.name()) else null
                }
                sawAny = true
                if (b == '\n'.code) {
                    val bytes = buf.toByteArray()
                    val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, len, StandardCharsets.ISO_8859_1)
                }
                buf.write(b)
            }
        }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }
    }
}
