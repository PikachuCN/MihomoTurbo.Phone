package com.mihomoturbo.phone.update

import com.mihomoturbo.phone.core.CoreJson
import com.mihomoturbo.phone.core.MobileConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateModelsTest {

    @Test
    fun mobileConfig_defaultsUpdateServerUrlEmptyAndRoundTrips() {
        val legacyJson = """{"mode":"rule","themeMode":"system"}"""
        val legacy = CoreJson.decodeFromString(MobileConfig.serializer(), legacyJson)
        assertEquals("", legacy.updateServerUrl)

        val configured = legacy.copy(updateServerUrl = "https://updates.example.com/mihomoturbo")
        val encoded = CoreJson.encodeToString(MobileConfig.serializer(), configured)
        val decoded = CoreJson.decodeFromString(MobileConfig.serializer(), encoded)
        assertEquals("https://updates.example.com/mihomoturbo", decoded.updateServerUrl)
    }

    @Test
    fun updateManifest_decodesSchemaVersion1AndRoundTrips() {
        val rawJson = """
            {
              "schemaVersion": 1,
              "appId": "com.mihomoturbo.phone",
              "version": "1.2.0",
              "tag": "v1.2.0",
              "versionCode": 1002000,
              "publishedAt": "2026-12-04T07:00:00Z",
              "signingMode": "release",
              "notes": "## 更新内容\n- 新增在线升级支持",
              "assets": [
                {
                  "abi": "arm64-v8a",
                  "fileName": "MihomoTurbo-v1.2.0-arm64-v8a.apk",
                  "path": "releases/v1.2.0/MihomoTurbo-v1.2.0-arm64-v8a.apk",
                  "sizeBytes": 26633830,
                  "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                }
              ],
              "unknownFutureField": true
            }
        """.trimIndent()

        val manifest = CoreJson.decodeFromString(UpdateManifest.serializer(), rawJson)
        assertEquals(1, manifest.schemaVersion)
        assertEquals("com.mihomoturbo.phone", manifest.appId)
        assertEquals("1.2.0", manifest.version)
        assertEquals("v1.2.0", manifest.tag)
        assertEquals(1002000, manifest.versionCode)
        assertEquals("release", manifest.signingMode)
        assertEquals(1, manifest.assets.size)
        assertEquals("arm64-v8a", manifest.assets.first().abi)
        assertEquals(26633830L, manifest.assets.first().sizeBytes)

        val reEncoded = CoreJson.encodeToString(UpdateManifest.serializer(), manifest)
        val roundTrip = CoreJson.decodeFromString(UpdateManifest.serializer(), reEncoded)
        assertEquals(manifest, roundTrip)
    }

    @Test
    fun normalizeUpdateServerUrl_validatesHttpsAllowsClearAndRejectsInvalid() {
        assertEquals("", normalizeUpdateServerUrl("").getOrThrow())
        assertEquals("", normalizeUpdateServerUrl("   ").getOrThrow())
        assertEquals(
            "https://dl.example.com",
            normalizeUpdateServerUrl("  HTTPS://DL.Example.COM///  ").getOrThrow(),
        )
        assertEquals(
            "https://dl.example.com/MihomoTurbo",
            normalizeUpdateServerUrl("https://dl.example.com:443/MihomoTurbo/").getOrThrow(),
        )
        assertEquals(
            "https://dl.example.com:8443/prefix/latest.json",
            normalizeUpdateServerUrl("https://dl.example.com:8443/prefix/latest.json").getOrThrow(),
        )

        // 拒绝明文 HTTP、缺少协议、内嵌认证、非法主机名、片段标识与路径穿越
        assertTrue(normalizeUpdateServerUrl("http://dl.example.com").isFailure)
        assertTrue(normalizeUpdateServerUrl("ftp://dl.example.com/latest.json").isFailure)
        assertTrue(normalizeUpdateServerUrl("dl.example.com").isFailure)
        assertTrue(normalizeUpdateServerUrl("https://").isFailure)
        assertTrue(normalizeUpdateServerUrl("https://user:pass@dl.example.com").isFailure)
        assertTrue(normalizeUpdateServerUrl("https://dl.example.com#section").isFailure)
        assertTrue(normalizeUpdateServerUrl("https://dl.example.com/a/../b").isFailure)
        assertTrue(normalizeUpdateServerUrl("https://dl example.com").isFailure)

        // 单测开关仅放行本机回环 http://
        assertEquals(
            "http://127.0.0.1:8080/prefix",
            normalizeUpdateServerUrl("http://127.0.0.1:8080/prefix/", allowCleartextForTests = true).getOrThrow(),
        )
        assertTrue(normalizeUpdateServerUrl("http://dl.example.com", allowCleartextForTests = true).isFailure)
    }

    @Test
    fun resolveManifestUrl_handlesRootPrefixAndFullJsonUrl() {
        assertEquals("", resolveManifestUrl("   "))
        assertEquals(
            "https://dl.example.com/latest.json",
            resolveManifestUrl("https://dl.example.com"),
        )
        assertEquals(
            "https://dl.example.com/latest.json",
            resolveManifestUrl("https://dl.example.com/"),
        )
        assertEquals(
            "https://dl.example.com/mihomoturbo/latest.json",
            resolveManifestUrl("https://dl.example.com/mihomoturbo"),
        )
        assertEquals(
            "https://dl.example.com/mihomoturbo/latest.json",
            resolveManifestUrl("https://dl.example.com/mihomoturbo/"),
        )
        assertEquals(
            "https://dl.example.com/channel/stable.json",
            resolveManifestUrl("https://dl.example.com/channel/stable.json"),
        )
    }

    @Test
    fun resolveAssetDownloadUrl_resolvesSafeRelativeAndHttpsAndBlocksDowngradeOrTraversal() {
        val manifestAtRoot = "https://dl.example.com/latest.json"
        val manifestAtPrefix = "https://dl.example.com/mihomoturbo/latest.json"

        assertEquals(
            "https://dl.example.com/releases/v1.2.0/app.apk",
            resolveAssetDownloadUrl(
                manifestAtRoot,
                UpdateAsset(path = "releases/v1.2.0/app.apk"),
            ).getOrThrow(),
        )
        assertEquals(
            "https://dl.example.com/mihomoturbo/releases/v1.2.0/app.apk",
            resolveAssetDownloadUrl(
                manifestAtPrefix,
                UpdateAsset(path = "releases/v1.2.0/app.apk"),
            ).getOrThrow(),
        )
        assertEquals(
            "https://cdn.other.example/releases/v1.2.0/app.apk",
            resolveAssetDownloadUrl(
                manifestAtPrefix,
                UpdateAsset(path = "https://cdn.other.example/releases/v1.2.0/app.apk"),
            ).getOrThrow(),
        )

        // 严格拒绝降级 HTTP、协议相对地址、根越界与各种路径穿越变体
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "http://dl.example.com/app.apk")).isFailure)
        assertTrue(
            resolveAssetDownloadUrl(
                manifestAtPrefix,
                UpdateAsset(path = "http://127.0.0.1:8080/app.apk"),
                allowCleartextForTests = true,
            ).isFailure,
        )
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "//evil.example/app.apk")).isFailure)
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "/other/app.apk")).isFailure)
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "../other/app.apk")).isFailure)
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "releases/%2e%2e/%2e%2e/app.apk")).isFailure)
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "releases\\..\\app.apk")).isFailure)
        assertTrue(resolveAssetDownloadUrl(manifestAtPrefix, UpdateAsset(path = "file:///data/local/tmp/a.apk")).isFailure)
    }

    @Test
    fun isNewerVersion_prioritizesVersionCodeWithSemVerFallback() {
        assertTrue(isNewerVersion(1002000, "1.2.0", 1001000, "1.1.0"))
        assertFalse(isNewerVersion(1001000, "1.1.0", 1002000, "1.2.0"))
        assertFalse(isNewerVersion(1002000, "1.2.0", 1002000, "1.2.0"))

        // 同 versionCode 下正式版高于预发布版
        assertTrue(isNewerVersion(1002000, "1.2.0", 1002000, "1.2.0-rc.1"))
        assertFalse(isNewerVersion(1002000, "1.2.0-rc.1", 1002000, "1.2.0"))

        // 兜底 SemVer 比较
        assertTrue(isNewerVersion(0, "v1.10.0", 0, "v1.2.9"))
        assertTrue(isNewerVersion(0, "1.2.0-beta.2", 0, "1.2.0-beta.1"))
        assertFalse(isNewerVersion(0, "1.2.0", 0, "1.2.0"))
        assertFalse(isNewerVersion(0, "invalid", 0, "1.2.0"))
    }

    @Test
    fun selectBestAssetForAbis_respectsPriorityFallsBackToUniversalOrNull() {
        val arm64 = UpdateAsset(abi = "arm64-v8a", path = "releases/v1.2.0/arm64.apk")
        val x86 = UpdateAsset(abi = "x86_64", path = "releases/v1.2.0/x86_64.apk")
        val universal = UpdateAsset(abi = "universal", path = "releases/v1.2.0/universal.apk")

        assertEquals(arm64, selectBestAssetForAbis(listOf(x86, arm64, universal), listOf("arm64-v8a", "x86_64")))
        assertEquals(x86, selectBestAssetForAbis(listOf(arm64, x86, universal), listOf("x86_64", "x86")))
        assertEquals(universal, selectBestAssetForAbis(listOf(arm64, universal), listOf("armeabi-v7a")))
        assertNull(selectBestAssetForAbis(listOf(arm64), listOf("x86_64")))
    }

    @Test
    fun originSha256AndFileNameHelpers_behaveSafely() {
        assertTrue(isSameOrigin("https://dl.example.com/a", "https://DL.EXAMPLE.COM:443/b"))
        assertFalse(isSameOrigin("https://dl.example.com/a", "https://dl.example.com:8443/b"))
        assertFalse(isSameOrigin("https://dl.example.com/a", "https://cdn.example.com/b"))
        assertFalse(isSameOrigin("https://dl.example.com/a", "http://dl.example.com/a"))

        assertTrue(isValidSha256Hex("a".repeat(64)))
        assertFalse(isValidSha256Hex("a".repeat(63)))
        assertFalse(isValidSha256Hex("g".repeat(64)))

        val safe = sanitizeApkFileName(
            UpdateAsset(abi = "arm64-v8a", fileName = "../../evil name?.apk", path = "releases/v1.2.0/app.apk"),
            version = "1.2.0",
        )
        assertNotNull(safe)
        assertFalse(safe.contains("/"))
        assertFalse(safe.contains("\\"))
        assertFalse(safe.contains(".."))
        assertTrue(safe.endsWith(".apk"))
    }
}
