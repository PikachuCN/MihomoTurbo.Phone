package com.mihomoturbo.phone.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

/**
 * 在线升级清单中的单个架构产物条目（与 R2 latest.json schemaVersion=1 严格对齐）。
 */
@Serializable
data class UpdateAsset(
    @SerialName("abi") val abi: String = "",
    @SerialName("fileName") val fileName: String = "",
    @SerialName("path") val path: String = "",
    @SerialName("sizeBytes") val sizeBytes: Long = 0L,
    @SerialName("sha256") val sha256: String = "",
)

/**
 * 在线升级清单（与 R2 latest.json schemaVersion=1 严格对齐）。
 */
@Serializable
data class UpdateManifest(
    @SerialName("schemaVersion") val schemaVersion: Int = 1,
    @SerialName("appId") val appId: String = "",
    @SerialName("version") val version: String = "",
    @SerialName("tag") val tag: String = "",
    @SerialName("versionCode") val versionCode: Int = 0,
    @SerialName("publishedAt") val publishedAt: String = "",
    @SerialName("signingMode") val signingMode: String = "",
    @SerialName("notes") val notes: String = "",
    @SerialName("assets") val assets: List<UpdateAsset> = emptyList(),
)

/**
 * 升级服务器访问令牌变更动作：保留现状 / 替换为新令牌 / 清除已存令牌。
 */
sealed interface UpdateTokenAction {
    data object Keep : UpdateTokenAction
    data class Replace(val token: String) : UpdateTokenAction
    data object Clear : UpdateTokenAction
}

/**
 * 在线升级界面与下载任务状态快照（纯内存不可变状态）。
 */
data class AppUpdateUiState(
    val hasToken: Boolean = false,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val manifest: UpdateManifest? = null,
    val matchedAsset: UpdateAsset? = null,
    val resolvedManifestUrl: String = "",
    val hasUpdate: Boolean = false,
    val downloadedApkPath: String? = null,
    val viaProxy: Boolean = false,
    val lastCheckedAt: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
private val SCHEME_PREFIX_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")
private val HOST_LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
private val IPV6_BRACKET_REGEX = Regex("^\\[[0-9a-fA-F:]+]$")
private val UNSAFE_FILENAME_CHARS_REGEX = Regex("[^a-zA-Z0-9._-]")

/**
 * 校验并规范化用户配置的在线升级服务器地址。
 *
 * - 空串视为清空配置，返回 `Result.success("")`；
 * - 非空时严格要求 `https://` 与合法主机名（仅在单测中允许 `allowCleartextForTests` 放行本机回环 `http://`）；
 * - 拒绝内嵌账号密码、`#fragment` 与 `..` 路径穿越片段；
 * - 统一小写 scheme/host、省略默认 `:443` 端口并移除末尾冗余 `/`。
 */
fun normalizeUpdateServerUrl(
    raw: String,
    allowCleartextForTests: Boolean = false,
): Result<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return Result.success("")
    }
    if (trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
        return Result.failure(IllegalArgumentException("升级服务器地址不能包含空白或控制字符"))
    }
    val uri = try {
        URI(trimmed)
    } catch (_: URISyntaxException) {
        return Result.failure(IllegalArgumentException("升级服务器地址格式无效"))
    }

    val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
    if (scheme.isEmpty()) {
        return Result.failure(IllegalArgumentException("升级服务器地址必须以 https:// 开头"))
    }
    val rawHost = uri.host?.trim().orEmpty()
    if (rawHost.isEmpty() || !isValidHost(rawHost)) {
        return Result.failure(IllegalArgumentException("升级服务器地址缺少合法主机名"))
    }
    val hostLower = rawHost.lowercase(Locale.ROOT)
    val isAllowedScheme = scheme == "https" ||
        (allowCleartextForTests && scheme == "http" && isLoopbackHost(hostLower))
    if (!isAllowedScheme) {
        return if (scheme == "http") {
            Result.failure(IllegalArgumentException("升级服务器地址必须使用 HTTPS 协议"))
        } else {
            Result.failure(IllegalArgumentException("不支持的协议类型：$scheme，请使用 https://"))
        }
    }
    if (!uri.rawUserInfo.isNullOrEmpty()) {
        return Result.failure(IllegalArgumentException("升级服务器地址不允许在链接中内嵌认证信息"))
    }
    if (uri.rawFragment != null) {
        return Result.failure(IllegalArgumentException("升级服务器地址不能包含 # 片段标识"))
    }
    val port = uri.port
    if (port != -1 && port !in 1..65535) {
        return Result.failure(IllegalArgumentException("升级服务器端口超出有效范围"))
    }

    val rawPath = uri.rawPath.orEmpty()
    if (containsPathTraversal(rawPath)) {
        return Result.failure(IllegalArgumentException("升级服务器地址不能包含非法路径穿越片段"))
    }
    val cleanedPath = rawPath.trimEnd('/')
    val effectivePortPart = when {
        port == -1 -> ""
        scheme == "https" && port == 443 -> ""
        scheme == "http" && port == 80 -> ""
        else -> ":$port"
    }
    val queryPart = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
    return Result.success("$scheme://$hostLower$effectivePortPart$cleanedPath$queryPart")
}

/**
 * 将已配置的升级服务器地址解析为最终更新清单 `latest.json` 地址。
 *
 * 支持以下形态：
 * - 根地址：`https://dl.example.com` -> `https://dl.example.com/latest.json`
 * - 子路径：`https://dl.example.com/mihomoturbo` -> `https://dl.example.com/mihomoturbo/latest.json`
 * - 完整 JSON 地址：`https://dl.example.com/mihomoturbo/latest.json` -> 原样保留
 */
fun resolveManifestUrl(serverUrl: String): String {
    val trimmed = serverUrl.trim()
    if (trimmed.isEmpty()) return ""
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
    val rawPath = uri.rawPath.orEmpty()
    if (rawPath.lowercase(Locale.ROOT).endsWith(".json")) {
        return trimmed
    }
    val normalizedBasePath = rawPath.trimEnd('/')
    val manifestPath = "$normalizedBasePath/latest.json"
    val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
    val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
    if (scheme.isEmpty() || host.isEmpty()) {
        return trimmed.trimEnd('/') + "/latest.json"
    }
    val portPart = when {
        uri.port == -1 -> ""
        scheme == "https" && uri.port == 443 -> ""
        scheme == "http" && uri.port == 80 -> ""
        else -> ":${uri.port}"
    }
    val queryPart = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
    return "$scheme://$host$portPart$manifestPath$queryPart"
}

/**
 * 基于更新清单地址安全解析 APK 安装包下载地址。
 *
 * - 支持清单相对路径（如 `releases/v1.2.0/MihomoTurbo-v1.2.0-arm64-v8a.apk`）与显式 `https://` 绝对地址；
 * - 严格拒绝 `http://` 降级、协议相对链接（`//...`）、根路径越界（`/...`）与 `..` / `%2e%2e` / `\` 路径穿越。
 */
fun resolveAssetDownloadUrl(
    manifestUrl: String,
    asset: UpdateAsset,
    allowCleartextForTests: Boolean = false,
): Result<String> {
    val trimmedManifest = manifestUrl.trim()
    if (trimmedManifest.isEmpty()) {
        return Result.failure(IllegalArgumentException("更新清单地址为空"))
    }
    val manifestUri = try {
        URI(trimmedManifest)
    } catch (_: URISyntaxException) {
        return Result.failure(IllegalArgumentException("更新清单地址格式无效"))
    }
    val manifestScheme = manifestUri.scheme?.lowercase(Locale.ROOT).orEmpty()
    val manifestHost = manifestUri.host?.lowercase(Locale.ROOT).orEmpty()
    if (manifestHost.isEmpty() || !isSchemeAllowed(manifestScheme, manifestHost, allowCleartextForTests)) {
        return Result.failure(IllegalArgumentException("更新清单地址协议或主机名无效"))
    }

    val rawAssetPath = asset.path.trim()
    if (rawAssetPath.isEmpty()) {
        return Result.failure(IllegalArgumentException("更新清单中的安装包路径为空"))
    }
    if (rawAssetPath.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
        return Result.failure(IllegalArgumentException("安装包路径包含非法空白或控制字符"))
    }
    if (rawAssetPath.contains('\\') || rawAssetPath.contains("%5c", ignoreCase = true) || rawAssetPath.contains("%00")) {
        return Result.failure(IllegalArgumentException("安装包路径包含非法转义字符"))
    }
    if (rawAssetPath.contains('#')) {
        return Result.failure(IllegalArgumentException("安装包路径不允许包含片段标识"))
    }
    if (rawAssetPath.startsWith("//")) {
        return Result.failure(IllegalArgumentException("安装包路径不允许使用协议相对地址"))
    }

    if (SCHEME_PREFIX_REGEX.matches(rawAssetPath)) {
        val assetUri = try {
            URI(rawAssetPath)
        } catch (_: URISyntaxException) {
            return Result.failure(IllegalArgumentException("安装包绝对地址格式无效"))
        }
        val scheme = assetUri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = assetUri.host?.lowercase(Locale.ROOT).orEmpty()
        if (scheme == "http" && manifestScheme == "https") {
            return Result.failure(IllegalArgumentException("拒绝降级为非加密 HTTP 下载安装包"))
        }
        if (host.isEmpty() || !isValidHost(host)) {
            return Result.failure(IllegalArgumentException("安装包绝对地址缺少合法主机名"))
        }
        if (!isSchemeAllowed(scheme, host, allowCleartextForTests)) {
            return if (scheme == "http") {
                Result.failure(IllegalArgumentException("安装包下载地址必须使用 HTTPS 协议"))
            } else {
                Result.failure(IllegalArgumentException("不支持的安装包下载协议：$scheme"))
            }
        }
        if (!assetUri.rawUserInfo.isNullOrEmpty()) {
            return Result.failure(IllegalArgumentException("安装包地址不允许内嵌认证信息"))
        }
        if (containsPathTraversal(assetUri.rawPath.orEmpty())) {
            return Result.failure(IllegalArgumentException("安装包地址包含非法路径穿越片段"))
        }
        return Result.success(assetUri.toASCIIString())
    }

    if (rawAssetPath.startsWith("/")) {
        return Result.failure(IllegalArgumentException("相对安装包路径不允许以 / 开头越界访问"))
    }
    val pathPartOnly = rawAssetPath.substringBefore('?')
    if (containsPathTraversal(pathPartOnly, rejectEmptySegment = true)) {
        return Result.failure(IllegalArgumentException("相对安装包路径包含非法路径穿越片段"))
    }

    val relativeUri = try {
        URI(rawAssetPath)
    } catch (_: URISyntaxException) {
        return Result.failure(IllegalArgumentException("相对安装包路径格式无效"))
    }
    val resolved = try {
        manifestUri.resolve(relativeUri)
    } catch (_: IllegalArgumentException) {
        return Result.failure(IllegalArgumentException("无法解析安装包下载地址"))
    }

    val resolvedStr = resolved.toASCIIString()
    if (!isSameOrigin(resolvedStr, trimmedManifest)) {
        return Result.failure(IllegalArgumentException("相对安装包路径解析结果跨源，已拒绝"))
    }
    val baseDir = manifestDirectoryPath(manifestUri.rawPath.orEmpty())
    val resolvedPath = resolved.rawPath.orEmpty()
    if (!resolvedPath.startsWith(baseDir) || containsPathTraversal(resolvedPath)) {
        return Result.failure(IllegalArgumentException("安装包路径超出更新清单所在目录范围"))
    }
    val resolvedScheme = resolved.scheme?.lowercase(Locale.ROOT).orEmpty()
    if (manifestScheme == "https" && resolvedScheme != "https") {
        return Result.failure(IllegalArgumentException("拒绝降级为非加密 HTTP 下载安装包"))
    }
    return Result.success(resolvedStr)
}

/**
 * 比较远程版本是否高于当前应用版本。
 *
 * - 当远程与本地 `versionCode` 均大于 0 且不相等时，严格以 `versionCode` 为准；
 * - 当任一 `versionCode <= 0` 或二者相等（例如 `1.2.0` 与 `1.2.0-rc.1` 同为 `1002000`）时，回退 SemVer 2.0 比较。
 */
fun isNewerVersion(
    remoteVersionCode: Int,
    remoteVersion: String,
    currentVersionCode: Int,
    currentVersion: String,
): Boolean {
    if (remoteVersionCode > 0 && currentVersionCode > 0 && remoteVersionCode != currentVersionCode) {
        return remoteVersionCode > currentVersionCode
    }
    return compareSemVer(remoteVersion, currentVersion) > 0
}

/**
 * 按设备 `Build.SUPPORTED_ABIS` 优先级选择最适配的 APK 产物，未精确命中时回退 `universal` / `all`。
 */
fun selectBestAssetForAbis(
    assets: List<UpdateAsset>,
    supportedAbis: List<String>,
): UpdateAsset? {
    val validAssets = assets.filter { it.path.isNotBlank() }
    if (validAssets.isEmpty()) return null

    for (rawAbi in supportedAbis) {
        val target = rawAbi.trim().lowercase(Locale.ROOT)
        if (target.isEmpty()) continue
        val exact = validAssets.firstOrNull { it.abi.trim().lowercase(Locale.ROOT) == target }
        if (exact != null) return exact
    }
    return validAssets.firstOrNull {
        val normalized = it.abi.trim().lowercase(Locale.ROOT)
        normalized == "universal" || normalized == "all"
    }
}

/**
 * 判断两个 URL 是否同源（scheme、host、有效端口完全一致）。
 */
fun isSameOrigin(urlA: String, urlB: String): Boolean {
    val a = runCatching { URI(urlA.trim()) }.getOrNull() ?: return false
    val b = runCatching { URI(urlB.trim()) }.getOrNull() ?: return false
    val schemeA = a.scheme?.lowercase(Locale.ROOT) ?: return false
    val schemeB = b.scheme?.lowercase(Locale.ROOT) ?: return false
    val hostA = a.host?.lowercase(Locale.ROOT) ?: return false
    val hostB = b.host?.lowercase(Locale.ROOT) ?: return false
    if (schemeA != schemeB || hostA != hostB) return false
    return effectivePort(schemeA, a.port) == effectivePort(schemeB, b.port)
}

/**
 * 校验 64 位十六进制 SHA-256 摘要格式。
 */
fun isValidSha256Hex(raw: String): Boolean {
    return SHA256_HEX_REGEX.matches(raw.trim())
}

/**
 * 生成安全的本地缓存 APK 文件名（剥离路径分隔符与非法字符，固定 `.apk` 后缀）。
 */
fun sanitizeApkFileName(asset: UpdateAsset, version: String): String {
    val rawCandidate = asset.fileName.trim()
        .ifEmpty { asset.path.substringBefore('?').substringAfterLast('/') }
        .substringAfterLast('/')
        .substringAfterLast('\\')
    val sanitizedBase = UNSAFE_FILENAME_CHARS_REGEX.replace(rawCandidate, "_")
        .trim('.')
        .take(120)
    if (sanitizedBase.isNotEmpty() && sanitizedBase.lowercase(Locale.ROOT).endsWith(".apk")) {
        return sanitizedBase
    }
    val safeVersion = UNSAFE_FILENAME_CHARS_REGEX.replace(version.trim().ifEmpty { "latest" }, "_")
        .trim('.')
        .ifEmpty { "latest" }
    val safeAbi = UNSAFE_FILENAME_CHARS_REGEX.replace(asset.abi.trim().ifEmpty { "apk" }, "_")
        .trim('.')
        .ifEmpty { "apk" }
    return "MihomoTurbo-$safeVersion-$safeAbi.apk"
}

/**
 * 流式计算本地文件的 64 位小写 SHA-256 摘要。
 */
fun computeFileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16 * 1024)
    FileInputStream(file).use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return bytesToLowerHex(digest.digest())
}

internal fun bytesToLowerHex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    val hex = "0123456789abcdef"
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        chars[i * 2] = hex[v ushr 4]
        chars[i * 2 + 1] = hex[v and 0x0F]
    }
    return String(chars)
}

internal fun isSchemeAllowed(
    schemeLower: String,
    hostLower: String,
    allowCleartextForTests: Boolean,
): Boolean {
    return schemeLower == "https" ||
        (allowCleartextForTests && schemeLower == "http" && isLoopbackHost(hostLower))
}

internal fun isLoopbackHost(hostLower: String): Boolean {
    return hostLower == "127.0.0.1" || hostLower == "localhost" || hostLower == "[::1]" || hostLower == "::1"
}

private fun effectivePort(schemeLower: String, port: Int): Int {
    if (port in 1..65535) return port
    return when (schemeLower) {
        "https" -> 443
        "http" -> 80
        else -> -1
    }
}

private fun isValidHost(host: String): Boolean {
    val lower = host.lowercase(Locale.ROOT)
    if (lower.isEmpty() || lower.length > 253) return false
    if (IPV6_BRACKET_REGEX.matches(lower)) return true
    if (IPV4_REGEX.matches(lower)) {
        return lower.split('.').all { part ->
            val value = part.toIntOrNull() ?: return false
            value in 0..255
        }
    }
    if (lower.startsWith('.') || lower.endsWith('.') || lower.contains("..")) return false
    val labels = lower.split('.')
    return labels.all { HOST_LABEL_REGEX.matches(it) }
}

private fun manifestDirectoryPath(rawManifestPath: String): String {
    if (rawManifestPath.isEmpty() || rawManifestPath == "/") return "/"
    val idx = rawManifestPath.lastIndexOf('/')
    return if (idx < 0) "/" else rawManifestPath.substring(0, idx + 1)
}

private fun containsPathTraversal(
    rawPath: String,
    rejectEmptySegment: Boolean = false,
): Boolean {
    if (rawPath.isEmpty()) return false
    if (rawPath.contains('\\') || rawPath.contains("%5c", ignoreCase = true) || rawPath.contains("%00")) {
        return true
    }
    val segments = rawPath.split('/')
    for (i in segments.indices) {
        val seg = segments[i]
        if (seg.isEmpty()) {
            // 绝对路径首尾斜杠可为空；相对路径不允许出现空段（如 a//b 或末尾 /）
            if (rejectEmptySegment) return true
            continue
        }
        val decoded = runCatching {
            URLDecoder.decode(seg.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrNull() ?: return true
        if (seg == "." || seg == ".." || decoded == "." || decoded == "..") {
            return true
        }
        if (decoded.contains('/') || decoded.contains('\\') || decoded.contains('\u0000')) {
            return true
        }
    }
    return false
}

private data class ParsedSemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String>,
)

private fun parseSemVer(raw: String): ParsedSemVer? {
    val cleaned = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('+')
    if (cleaned.isEmpty()) return null
    val hyphenIdx = cleaned.indexOf('-')
    val coreStr = if (hyphenIdx >= 0) cleaned.substring(0, hyphenIdx) else cleaned
    val preStr = if (hyphenIdx >= 0) cleaned.substring(hyphenIdx + 1) else ""
    val coreParts = coreStr.split('.')
    if (coreParts.isEmpty() || coreParts.size > 3) return null
    val major = coreParts.getOrNull(0)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val minor = coreParts.getOrNull(1)?.let { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: return null } ?: 0
    val patch = coreParts.getOrNull(2)?.let { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: return null } ?: 0
    val preIds = if (preStr.isEmpty()) {
        emptyList()
    } else {
        preStr.split('.').also { list ->
            if (list.any { it.isEmpty() }) return null
        }
    }
    return ParsedSemVer(major = major, minor = minor, patch = patch, preRelease = preIds)
}

private fun compareSemVer(remote: String, current: String): Int {
    val r = parseSemVer(remote) ?: return 0
    val c = parseSemVer(current) ?: return 0
    if (r.major != c.major) return r.major.compareTo(c.major)
    if (r.minor != c.minor) return r.minor.compareTo(c.minor)
    if (r.patch != c.patch) return r.patch.compareTo(c.patch)

    val rPre = r.preRelease
    val cPre = c.preRelease
    if (rPre.isEmpty() && cPre.isEmpty()) return 0
    if (rPre.isEmpty()) return 1 // 正式版高于预发布版
    if (cPre.isEmpty()) return -1

    val len = minOf(rPre.size, cPre.size)
    for (i in 0 until len) {
        val a = rPre[i]
        val b = cPre[i]
        if (a == b) continue
        val aNum = a.toLongOrNull()
        val bNum = b.toLongOrNull()
        return when {
            aNum != null && bNum != null -> aNum.compareTo(bNum)
            aNum != null -> -1 // SemVer 2.0: 纯数字标识符优先级低于非数字
            bNum != null -> 1
            else -> a.compareTo(b)
        }
    }
    return rPre.size.compareTo(cPre.size)
}
