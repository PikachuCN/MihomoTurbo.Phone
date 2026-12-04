package com.mihomoturbo.phone.update

import com.mihomoturbo.phone.BuildConfig
import com.mihomoturbo.phone.core.CoreJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

/**
 * 在线升级客户端通用异常（中文可读错误信息）。
 */
open class UpdateClientException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * HTTP 业务/服务状态码异常（例如 401/403/404），不触发本地代理回退。
 */
class UpdateHttpStatusException(
    val statusCode: Int,
    message: String,
) : UpdateClientException(message)

/**
 * 协议校验、清单格式、安全重定向或 SHA-256 校验异常，不触发本地代理回退。
 */
class UpdateProtocolException(
    message: String,
    cause: Throwable? = null,
) : UpdateClientException(message, cause)

/**
 * 拉取更新清单成功结果。
 */
data class ManifestFetchResult(
    val manifest: UpdateManifest,
    val manifestUrl: String,
    val viaProxy: Boolean,
)

/**
 * 下载并校验 APK 成功结果。
 */
data class ApkDownloadResult(
    val file: File,
    val sha256: String,
    val sizeBytes: Long,
    val reusedCache: Boolean,
    val viaProxy: Boolean,
)

/**
 * 在线升级网络引擎契约（便于 JVM 单元测试替换网络实现）。
 */
interface UpdateClient {
    suspend fun fetchManifest(
        serverUrl: String,
        token: String? = null,
        localProxyPort: Int? = null,
    ): Result<ManifestFetchResult>

    suspend fun downloadApk(
        manifestUrl: String,
        asset: UpdateAsset,
        version: String,
        token: String? = null,
        localProxyPort: Int? = null,
        cacheDir: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<ApkDownloadResult>
}

/**
 * 零外部依赖的在线升级 HTTP 客户端（仅使用标准库 HttpURLConnection + MessageDigest + CoreJson）。
 *
 * 核心安全与容错约束：
 * 1. `serverUrl` 为空时直接拒绝并返回失败，绝不发起任何网络请求；
 * 2. 直连（`Proxy.NO_PROXY`）优先，仅当直连遭遇传输层网络/超时/连接异常且代理运行中时自动回退至本机混合代理重试一次；
 * 3. 手动跟随 301/302/307/308 重定向（最多 5 跳），拒绝降级为 `http://`，且仅对同源请求携带 `Authorization: Bearer` 令牌；
 * 4. APK 下载命中已存在且 SHA-256 校验一致的缓存文件直接复用，否则流式写入 `.part`、强校验 64 位 SHA-256 后原子落盘并清理旧缓存。
 */
class HttpAppUpdateClient(
    private val userAgent: String = "MihomoTurbo-Android/${BuildConfig.VERSION_NAME}",
    private val expectedAppId: String = DEFAULT_EXPECTED_APP_ID,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val downloadReadTimeoutMs: Int = DEFAULT_DOWNLOAD_READ_TIMEOUT_MS,
    private val maxRedirects: Int = DEFAULT_MAX_REDIRECTS,
    private val allowCleartextForTests: Boolean = false,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : UpdateClient {

    override suspend fun fetchManifest(
        serverUrl: String,
        token: String?,
        localProxyPort: Int?,
    ): Result<ManifestFetchResult> {
        if (serverUrl.isBlank()) {
            return Result.failure(UpdateProtocolException("请先配置在线升级服务器地址"))
        }
        val normalizedServer = normalizeUpdateServerUrl(
            raw = serverUrl,
            allowCleartextForTests = allowCleartextForTests,
        ).getOrElse { err ->
            return Result.failure(UpdateProtocolException(err.message ?: "升级服务器地址无效", err))
        }
        if (normalizedServer.isEmpty()) {
            return Result.failure(UpdateProtocolException("请先配置在线升级服务器地址"))
        }
        val manifestUrl = resolveManifestUrl(normalizedServer)

        return withContext(ioDispatcher) {
            executeWithProxyFallback(
                localProxyPort = localProxyPort,
                block = { proxy, viaProxy ->
                    val bodyText = executeGetRequest(
                        initialUrl = manifestUrl,
                        tokenOriginUrl = manifestUrl,
                        token = token,
                        acceptHeader = "application/json",
                        readTimeout = readTimeoutMs,
                        proxy = proxy,
                    ) { conn ->
                        readBoundedText(conn, MAX_MANIFEST_BYTES)
                    }
                    val manifest = parseAndValidateManifest(bodyText)
                    ManifestFetchResult(
                        manifest = manifest,
                        manifestUrl = manifestUrl,
                        viaProxy = viaProxy,
                    )
                },
            )
        }
    }

    override suspend fun downloadApk(
        manifestUrl: String,
        asset: UpdateAsset,
        version: String,
        token: String?,
        localProxyPort: Int?,
        cacheDir: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<ApkDownloadResult> {
        if (manifestUrl.isBlank()) {
            return Result.failure(UpdateProtocolException("更新清单地址为空，无法下载安装包"))
        }
        val expectedSha256 = asset.sha256.trim().lowercase(Locale.ROOT)
        if (!isValidSha256Hex(expectedSha256)) {
            return Result.failure(UpdateProtocolException("更新清单缺少有效的 64 位 SHA-256 校验值"))
        }
        val downloadUrl = resolveAssetDownloadUrl(
            manifestUrl = manifestUrl,
            asset = asset,
            allowCleartextForTests = allowCleartextForTests,
        ).getOrElse { err ->
            return Result.failure(UpdateProtocolException(err.message ?: "安装包下载地址无效", err))
        }

        return withContext(ioDispatcher) {
            val updatesDir = File(cacheDir, UPDATES_SUBDIR).apply {
                if (!exists()) mkdirs()
            }
            val safeName = sanitizeApkFileName(asset, version)
            val targetFile = File(updatesDir, safeName)

            // 1. 优先检测并复用本地已校验通过的安装包缓存
            if (targetFile.isFile && targetFile.length() > 0L) {
                currentCoroutineContext().ensureActive()
                val sizeOk = asset.sizeBytes <= 0L || targetFile.length() == asset.sizeBytes
                val cachedHash = if (sizeOk) runCatching { computeFileSha256(targetFile) }.getOrNull() else null
                if (sizeOk && cachedHash.equals(expectedSha256, ignoreCase = true)) {
                    cleanupStaleFiles(updatesDir, keepFileName = targetFile.name)
                    val len = targetFile.length()
                    onProgress(len, len)
                    return@withContext Result.success(
                        ApkDownloadResult(
                            file = targetFile,
                            sha256 = expectedSha256,
                            sizeBytes = len,
                            reusedCache = true,
                            viaProxy = false,
                        ),
                    )
                } else {
                    targetFile.delete()
                }
            }

            // 2. 直连优先下载至 .part，传输层失败时自动回退至本地混合代理
            val partFile = File(updatesDir, "$safeName.part")
            executeWithProxyFallback(
                localProxyPort = localProxyPort,
                block = { proxy, viaProxy ->
                    if (partFile.exists()) {
                        partFile.delete()
                    }
                    try {
                        val (downloadedBytes, actualSha256) = executeGetRequest(
                            initialUrl = downloadUrl,
                            tokenOriginUrl = manifestUrl,
                            token = token,
                            acceptHeader = "application/vnd.android.package-archive, application/octet-stream, */*",
                            readTimeout = downloadReadTimeoutMs,
                            proxy = proxy,
                        ) { conn ->
                            streamToPartAndHash(
                                conn = conn,
                                partFile = partFile,
                                fallbackTotalBytes = asset.sizeBytes.coerceAtLeast(0L),
                                onProgress = onProgress,
                            )
                        }

                        if (asset.sizeBytes > 0L && downloadedBytes != asset.sizeBytes) {
                            throw UpdateProtocolException(
                                "安装包体积校验失败（预期 ${asset.sizeBytes} 字节，实际 $downloadedBytes 字节）",
                            )
                        }
                        if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                            throw UpdateProtocolException("安装包 SHA-256 校验失败，已自动丢弃")
                        }

                        moveAtomically(partFile, targetFile)
                        cleanupStaleFiles(updatesDir, keepFileName = targetFile.name)
                        ApkDownloadResult(
                            file = targetFile,
                            sha256 = actualSha256,
                            sizeBytes = downloadedBytes,
                            reusedCache = false,
                            viaProxy = viaProxy,
                        )
                    } catch (t: Throwable) {
                        partFile.delete()
                        throw t
                    }
                },
            )
        }
    }

    private suspend fun <T> executeWithProxyFallback(
        localProxyPort: Int?,
        block: suspend (proxy: Proxy, viaProxy: Boolean) -> T,
    ): Result<T> {
        val directError = try {
            return Result.success(block(Proxy.NO_PROXY, false))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: UpdateHttpStatusException) {
            return Result.failure(e)
        } catch (e: UpdateProtocolException) {
            return Result.failure(e)
        } catch (io: IOException) {
            io
        } catch (t: Throwable) {
            return Result.failure(UpdateClientException(formatNetworkError(t), t))
        }

        currentCoroutineContext().ensureActive()

        val validProxyPort = localProxyPort?.takeIf { it in 1..65535 }
            ?: return Result.failure(UpdateClientException(formatNetworkError(directError), directError))

        val localProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", validProxyPort))
        return try {
            Result.success(block(localProxy, true))
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: UpdateHttpStatusException) {
            Result.failure(e)
        } catch (e: UpdateProtocolException) {
            Result.failure(e)
        } catch (t: Throwable) {
            currentCoroutineContext().ensureActive()
            Result.failure(
                UpdateClientException(
                    "直连与本地代理回退均失败：${formatNetworkError(t)}",
                    t,
                ),
            )
        }
    }

    private suspend fun <T> executeGetRequest(
        initialUrl: String,
        tokenOriginUrl: String,
        token: String?,
        acceptHeader: String,
        readTimeout: Int,
        proxy: Proxy,
        bodyHandler: suspend (HttpURLConnection) -> T,
    ): T {
        var currentUrl = initialUrl
        var prevScheme: String? = null
        val normalizedToken = token?.trim()?.takeIf { it.isNotEmpty() }

        for (hop in 0..maxRedirects) {
            currentCoroutineContext().ensureActive()
            val parsedUri = runCatching { URI(currentUrl) }.getOrNull()
                ?: throw UpdateProtocolException("请求地址格式无效")
            val scheme = parsedUri.scheme?.lowercase(Locale.ROOT).orEmpty()
            val host = parsedUri.host?.lowercase(Locale.ROOT).orEmpty()
            if (prevScheme == "https" && scheme == "http") {
                throw UpdateProtocolException("拒绝从 HTTPS 降级重定向至非加密 HTTP")
            }
            if (host.isEmpty() || !isSchemeAllowed(scheme, host, allowCleartextForTests)) {
                throw UpdateProtocolException(
                    if (scheme == "http") "拒绝使用非加密 HTTP 访问升级服务器" else "不支持的重定向协议：$scheme",
                )
            }

            val conn = (URL(currentUrl).openConnection(proxy) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                this.readTimeout = readTimeout
                useCaches = false
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", acceptHeader)
                setRequestProperty("Cache-Control", "no-cache")
                if (normalizedToken != null && isSameOrigin(currentUrl, tokenOriginUrl)) {
                    setRequestProperty("Authorization", "Bearer $normalizedToken")
                }
            }

            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) {
                    runCatching { conn.disconnect() }
                }
            }

            try {
                val code = conn.responseCode
                if (code in REDIRECT_STATUS_CODES) {
                    if (hop >= maxRedirects) {
                        throw UpdateProtocolException("升级服务器重定向次数超过上限（$maxRedirects 次）")
                    }
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) {
                        throw UpdateProtocolException("升级服务器重定向响应缺少 Location 地址")
                    }
                    val nextUri = try {
                        parsedUri.resolve(location)
                    } catch (_: IllegalArgumentException) {
                        throw UpdateProtocolException("升级服务器返回无效的重定向地址")
                    }
                    prevScheme = scheme
                    currentUrl = nextUri.toASCIIString()
                    continue
                }

                if (code != HttpURLConnection.HTTP_OK) {
                    throw UpdateHttpStatusException(code, formatHttpStatusError(code))
                }

                return bodyHandler(conn)
            } finally {
                cancelHandle?.dispose()
                runCatching { conn.disconnect() }
            }
        }

        throw UpdateProtocolException("升级服务器重定向次数超过上限（$maxRedirects 次）")
    }

    private suspend fun readBoundedText(conn: HttpURLConnection, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        conn.inputStream.use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw UpdateProtocolException("更新清单体积超过限制（最大 1 MB）")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun parseAndValidateManifest(bodyText: String): UpdateManifest {
        if (bodyText.isBlank()) {
            throw UpdateProtocolException("更新清单内容为空")
        }
        val manifest = try {
            CoreJson.decodeFromString(UpdateManifest.serializer(), bodyText)
        } catch (t: Throwable) {
            throw UpdateProtocolException("解析更新清单 JSON 失败：${t.message ?: t.javaClass.simpleName}", t)
        }
        if (manifest.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            throw UpdateProtocolException("不支持的更新清单版本：${manifest.schemaVersion}")
        }
        if (expectedAppId.isNotBlank() && manifest.appId.isNotBlank() && manifest.appId != expectedAppId) {
            throw UpdateProtocolException("更新清单应用标识不匹配（预期 $expectedAppId，实际 ${manifest.appId}）")
        }
        if (manifest.version.isBlank() && manifest.tag.isBlank()) {
            throw UpdateProtocolException("更新清单缺少版本号字段")
        }
        if (manifest.assets.isEmpty()) {
            throw UpdateProtocolException("更新清单中未包含任何可用安装包")
        }
        return manifest
    }

    private suspend fun streamToPartAndHash(
        conn: HttpURLConnection,
        partFile: File,
        fallbackTotalBytes: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Pair<Long, String> {
        val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: fallbackTotalBytes
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        var downloaded = 0L
        var lastReportBytes = 0L
        var lastReportMs = 0L

        onProgress(0L, totalBytes)

        conn.inputStream.use { input ->
            FileOutputStream(partFile).use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    downloaded += read

                    val now = System.currentTimeMillis()
                    if (downloaded - lastReportBytes >= PROGRESS_REPORT_STEP_BYTES ||
                        now - lastReportMs >= PROGRESS_REPORT_INTERVAL_MS
                    ) {
                        lastReportBytes = downloaded
                        lastReportMs = now
                        onProgress(downloaded, totalBytes)
                    }
                }
                output.flush()
                runCatching { output.fd.sync() }
            }
        }

        val finalTotal = if (totalBytes > 0L) totalBytes else downloaded
        onProgress(downloaded, finalTotal)
        return downloaded to bytesToLowerHex(digest.digest())
    }

    private fun moveAtomically(src: File, dst: File) {
        val moved = runCatching {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        }.getOrElse {
            runCatching {
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            }.getOrDefault(false)
        }
        if (!moved) {
            if (dst.exists()) {
                dst.delete()
            }
            if (!src.renameTo(dst)) {
                throw IOException("保存已校验安装包至缓存目录失败")
            }
        }
    }

    private fun formatHttpStatusError(code: Int): String = when (code) {
        HttpURLConnection.HTTP_UNAUTHORIZED -> "升级服务器鉴权失败（HTTP 401），请检查访问令牌"
        HttpURLConnection.HTTP_FORBIDDEN -> "升级服务器拒绝访问（HTTP 403），请检查访问令牌或权限"
        HttpURLConnection.HTTP_NOT_FOUND -> "未在升级服务器上找到更新清单或安装包（HTTP 404）"
        else -> "升级服务器返回异常状态码（HTTP $code）"
    }

    private fun formatNetworkError(err: Throwable): String {
        val detail = err.message?.trim().orEmpty()
        return if (detail.isNotEmpty()) {
            "连接升级服务器失败：$detail"
        } else {
            "连接升级服务器失败（${err.javaClass.simpleName}）"
        }
    }

    companion object {
        const val UPDATES_SUBDIR = "updates"
        const val DEFAULT_EXPECTED_APP_ID = "com.mihomoturbo.phone"
        const val SUPPORTED_SCHEMA_VERSION = 1
        const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000
        const val DEFAULT_READ_TIMEOUT_MS = 15_000
        const val DEFAULT_DOWNLOAD_READ_TIMEOUT_MS = 30_000
        const val DEFAULT_MAX_REDIRECTS = 5
        const val MAX_MANIFEST_BYTES = 1024 * 1024 // 1 MiB

        private const val PROGRESS_REPORT_STEP_BYTES = 64L * 1024L
        private const val PROGRESS_REPORT_INTERVAL_MS = 80L
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 307, 308)

        /**
         * 清理 `cacheDir/updates/` 下的过期旧版本 APK 与未完成 `.part` 文件。
         */
        fun cleanupStaleFiles(updatesDir: File, keepFileName: String? = null) {
            val files = updatesDir.listFiles() ?: return
            for (entry in files) {
                if (!entry.isFile) continue
                if (keepFileName != null && entry.name == keepFileName) continue
                if (entry.name.endsWith(".apk", ignoreCase = true) ||
                    entry.name.endsWith(".part", ignoreCase = true)
                ) {
                    runCatching { entry.delete() }
                }
            }
        }
    }
}
