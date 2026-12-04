package com.mihomoturbo.phone.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/**
 * 与内嵌 Go 核心统一使用的容错 JSON 编解码器。
 */
@OptIn(ExperimentalSerializationApi::class)
val CoreJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
}

/**
 * RPC 调用业务或通信异常（错误信息为中文可读描述）。
 */
class CoreRpcException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * 统一 JSON-RPC 响应信封：
 * 成功：{"ok":true,"data":<T>}
 * 失败：{"ok":false,"error":"<中文错误信息>"}
 */
@Serializable
data class RpcEnvelope<T>(
    @SerialName("ok") val ok: Boolean = false,
    @SerialName("data") val data: T? = null,
    @SerialName("error") val error: String? = null,
)

/**
 * 解析 Go 核心返回的 JSON-RPC 响应信封。
 */
fun <T> decodeRpcEnvelope(
    rawJson: String,
    dataSerializer: KSerializer<T>,
): Result<T> {
    if (rawJson.isBlank()) {
        return Result.failure(CoreRpcException("内核返回空响应"))
    }
    val envelope = try {
        CoreJson.decodeFromString(RpcEnvelope.serializer(dataSerializer), rawJson)
    } catch (t: Throwable) {
        return Result.failure(CoreRpcException("解析内核响应失败: ${t.message ?: t.javaClass.simpleName}", t))
    }
    if (!envelope.ok) {
        val msg = envelope.error?.trim().orEmpty().ifEmpty { "内核请求失败" }
        return Result.failure(CoreRpcException(msg))
    }
    val payload = envelope.data
        ?: return Result.failure(CoreRpcException("内核返回成功状态但缺少数据字段"))
    return Result.success(payload)
}

/**
 * reified 便捷重载，自动推导目标序列化器。
 */
inline fun <reified T> decodeRpcEnvelope(rawJson: String): Result<T> {
    return decodeRpcEnvelope(rawJson, CoreJson.serializersModule.serializer<T>())
}

/**
 * 全部 49 个 Go JSON-RPC 方法名常量（与 core/bridge/app.go 一一对应）。
 */
object RpcMethods {
    // 生命周期与代理控制（13）
    const val INIT = "init"
    const val START_PROXY = "start_proxy"
    const val STOP_PROXY = "stop_proxy"
    const val RELOAD_PROXY = "reload_proxy"
    const val RESET_NETWORK = "reset_network"
    const val SET_MODE = "set_mode"
    const val SELECT_PROXY = "select_proxy"
    const val TEST_NODE_DELAY = "test_node_delay"
    const val TEST_GROUP_DELAY = "test_group_delay"
    const val LIST_GROUPS = "list_groups"
    const val GET_STATUS = "get_status"
    const val OPTIMIZE_MEMORY = "optimize_memory"
    const val GET_TRAFFIC_HISTORY = "get_traffic_history"

    // 订阅管理（7）
    const val LIST_SUBSCRIPTIONS = "list_subscriptions"
    const val IMPORT_SUB_URL = "import_sub_url"
    const val IMPORT_SUB_TEXT = "import_sub_text"
    const val REFRESH_SUB = "refresh_sub"
    const val REFRESH_ALL_SUBS = "refresh_all_subs"
    const val DELETE_SUB = "delete_sub"
    const val SET_GROUP_STRATEGY = "set_group_strategy"

    // VPN 中心（13）
    const val LIST_VPNS = "list_vpns"
    const val GET_VPN_DETAIL = "get_vpn_detail"
    const val SAVE_VPN = "save_vpn"
    const val TOGGLE_VPN = "toggle_vpn"
    const val DELETE_VPN = "delete_vpn"
    const val PROBE_VPN = "probe_vpn"
    const val RESET_VPN_STATE = "reset_vpn_state"
    const val PREVIEW_VPN_YAML = "preview_vpn_yaml"
    const val IMPORT_VPN_WIREGUARD = "import_vpn_wireguard"
    const val IMPORT_VPN_OPENVPN = "import_vpn_openvpn"
    const val IMPORT_VPN_YAML = "import_vpn_yaml"
    const val SYNC_VPN_PUSHED_ROUTES = "sync_vpn_pushed_routes"
    const val PROMOTE_VPN_PUSHED_ROUTES = "promote_vpn_pushed_routes"

    // 配置与运维（11）
    const val GET_CONFIG = "get_config"
    const val SAVE_CONFIG = "save_config"
    const val RESET_REAL_SPEEDS = "reset_real_speeds"
    const val GET_CONNECTIONS = "get_connections"
    const val CLOSE_CONNECTION = "close_connection"
    const val CLOSE_ALL_CONNECTIONS = "close_all_connections"
    const val GET_LOGS = "get_logs"
    const val CLEAR_LOGS = "clear_logs"
    const val GET_GEO_STATUS = "get_geo_status"
    const val UPDATE_GEO_DB = "update_geo_db"
    const val IMPORT_GEO_DB = "import_geo_db"

    // 出口风险、平台解锁与网站分流诊断（5）
    const val DIAG_LIST_TARGETS = "diag_list_targets"
    const val DIAG_CHECK_EXIT_RISK = "diag_check_exit_risk"
    const val DIAG_CHECK_STREAMING = "diag_check_streaming"
    const val DIAG_CHECK_SITES = "diag_check_sites"
    const val DIAG_CHECK_CUSTOM_SITE = "diag_check_custom_site"
}

/**
 * 全部 6 个 Go 异步推送事件名常量（与 core/bridge/app.go 一一对应）。
 */
object CoreEventTypes {
    const val PROXY_STATUS = "proxy:status"
    const val PROXY_TRAFFIC = "proxy:traffic"
    const val PROXY_LOGS = "proxy:logs"
    const val VPN_STATUS = "vpn:status"
    const val REAL_SPEED_PEAK = "real_speed:peak"
    const val DIAGNOSTICS_PROGRESS = "diagnostics:progress"
}

/**
 * 内核异步推送事件密封模型。
 */
sealed interface CoreEvent {
    data class ProxyStatus(val status: ProxyRuntimeStatus) : CoreEvent
    data class ProxyTraffic(val sample: ProxyTrafficSample) : CoreEvent
    data class ProxyLogs(val batch: ProxyLogBatch) : CoreEvent
    data class VpnStatus(val update: VPNStatusUpdate) : CoreEvent
    data class RealSpeedPeak(val record: RealSpeedRecord) : CoreEvent
    data class DiagnosticsProgress(val event: DiagnosticsProgressEvent) : CoreEvent
    data class Unknown(val eventType: String, val payloadJson: String) : CoreEvent
}

/**
 * 将 JNI 回调的 (eventType, payloadJson) 解析为强类型 [CoreEvent]。
 */
fun parseCoreEvent(eventType: String, payloadJson: String): CoreEvent {
    return try {
        when (eventType.trim()) {
            CoreEventTypes.PROXY_STATUS ->
                CoreEvent.ProxyStatus(CoreJson.decodeFromString(ProxyRuntimeStatus.serializer(), payloadJson))

            CoreEventTypes.PROXY_TRAFFIC ->
                CoreEvent.ProxyTraffic(CoreJson.decodeFromString(ProxyTrafficSample.serializer(), payloadJson))

            CoreEventTypes.PROXY_LOGS ->
                CoreEvent.ProxyLogs(CoreJson.decodeFromString(ProxyLogBatch.serializer(), payloadJson))

            CoreEventTypes.VPN_STATUS ->
                CoreEvent.VpnStatus(CoreJson.decodeFromString(VPNStatusUpdate.serializer(), payloadJson))

            CoreEventTypes.REAL_SPEED_PEAK ->
                CoreEvent.RealSpeedPeak(CoreJson.decodeFromString(RealSpeedRecord.serializer(), payloadJson))

            CoreEventTypes.DIAGNOSTICS_PROGRESS ->
                CoreEvent.DiagnosticsProgress(
                    CoreJson.decodeFromString(DiagnosticsProgressEvent.serializer(), payloadJson),
                )

            else -> CoreEvent.Unknown(eventType, payloadJson)
        }
    } catch (_: Throwable) {
        CoreEvent.Unknown(eventType, payloadJson)
    }
}

// =============================================================================
// 核心领域模型（对齐 core/model/types.go）
// =============================================================================

@Serializable
data class MobileAppearanceConfig(
    @SerialName("activeSkinId") val activeSkinId: String = "default",
    @SerialName("surfaceMaterial") val surfaceMaterial: String = "glass",
    @SerialName("glassPreset") val glassPreset: String = "balanced",
    @SerialName("scrimOpacity") val scrimOpacity: Int = 34,
    @SerialName("glassTransparency") val glassTransparency: Int = 52,
    @SerialName("cardRadiusDp") val cardRadiusDp: Int = 12,
)

@Serializable
data class MobileConfig(
    @SerialName("mode") val mode: String = "rule",
    @SerialName("tunEnabled") val tunEnabled: Boolean = true,
    @SerialName("perAppMode") val perAppMode: String = "all",
    @SerialName("perAppPackages") val perAppPackages: List<String> = emptyList(),
    @SerialName("allowLan") val allowLan: Boolean = false,
    @SerialName("bypassLan") val bypassLan: Boolean = true,
    @SerialName("mixedPort") val mixedPort: Int = 7890,
    @SerialName("ipv6") val ipv6: Boolean = false,
    @SerialName("logLevel") val logLevel: String = "info",
    @SerialName("groupStrategy") val groupStrategy: String = "smart",
    @SerialName("groupTemplateSourceId") val groupTemplateSourceId: String = "",
    @SerialName("recordRealSpeedPeak") val recordRealSpeedPeak: Boolean = true,
    @SerialName("lowMemoryMode") val lowMemoryMode: Boolean = true,
    @SerialName("memoryLimitMb") val memoryLimitMb: Int = 64,
    @SerialName("themeMode") val themeMode: String = "system",
    @SerialName("appearance") val appearance: MobileAppearanceConfig = MobileAppearanceConfig(),
    @SerialName("selectedNodes") val selectedNodes: Map<String, String> = emptyMap(),
    @SerialName("updateServerUrl") val updateServerUrl: String = "",
)

@Serializable
data class SubscriptionSource(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("type") val type: String = "url",
    @SerialName("url") val url: String = "",
    @SerialName("filePath") val filePath: String = "",
    @SerialName("rawContent") val rawContent: String = "",
    @SerialName("userAgent") val userAgent: String = "",
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("rawNodeCount") val rawNodeCount: Int = 0,
    @SerialName("nodeCount") val nodeCount: Int = 0,
    @SerialName("hasTemplate") val hasTemplate: Boolean = false,
    @SerialName("lastUpdated") val lastUpdated: String = "",
    @SerialName("lastError") val lastError: String = "",
)

@Serializable
data class SubscriptionTemplateSummary(
    @SerialName("sourceId") val sourceId: String = "",
    @SerialName("sourceName") val sourceName: String = "",
    @SerialName("groupCount") val groupCount: Int = 0,
    @SerialName("ruleCount") val ruleCount: Int = 0,
    @SerialName("groupNames") val groupNames: List<String> = emptyList(),
    @SerialName("updatedAt") val updatedAt: String = "",
)

@Serializable
data class RealSpeedRecord(
    @SerialName("nodeId") val nodeId: String = "",
    @SerialName("proxyName") val proxyName: String = "",
    @SerialName("downloadMbps") val downloadMbps: Double = 0.0,
    @SerialName("uploadMbps") val uploadMbps: Double = 0.0,
    @SerialName("observedAt") val observedAt: String = "",
)

@Serializable
data class MemoryStats(
    @SerialName("processRssBytes") val processRssBytes: Long = 0L,
    @SerialName("processPssBytes") val processPssBytes: Long = 0L,
    @SerialName("goRuntimeBytes") val goRuntimeBytes: Long = 0L,
    @SerialName("goHeapAllocBytes") val goHeapAllocBytes: Long = 0L,
    @SerialName("goHeapInuseBytes") val goHeapInuseBytes: Long = 0L,
    @SerialName("goHeapSysBytes") val goHeapSysBytes: Long = 0L,
    @SerialName("goSysBytes") val goSysBytes: Long = 0L,
    @SerialName("goroutines") val goroutines: Int = 0,
    @SerialName("gcPercent") val gcPercent: Int = 0,
    @SerialName("memoryLimitMb") val memoryLimitMb: Int = 64,
    @SerialName("lowMemoryMode") val lowMemoryMode: Boolean = true,
    @SerialName("lastTrimmedAt") val lastTrimmedAt: String = "",
    @SerialName("lastTrimReason") val lastTrimReason: String = "",
    @SerialName("freedBytesEstimate") val freedBytesEstimate: Long = 0L,
)

@Serializable
data class ProxyRuntimeStatus(
    @SerialName("running") val running: Boolean = false,
    @SerialName("starting") val starting: Boolean = false,
    @SerialName("mode") val mode: String = "rule",
    @SerialName("configSourceActive") val configSourceActive: String = "",
    @SerialName("groupStrategyActive") val groupStrategyActive: String = "",
    @SerialName("groupTemplateName") val groupTemplateName: String = "",
    @SerialName("activeProfileLabel") val activeProfileLabel: String = "",
    @SerialName("mixedPort") val mixedPort: Int = 7890,
    @SerialName("allowLan") val allowLan: Boolean = false,
    @SerialName("tunActive") val tunActive: Boolean = false,
    @SerialName("startedAt") val startedAt: String = "",
    @SerialName("uptimeSec") val uptimeSec: Long = 0L,
    @SerialName("activeGroup") val activeGroup: String = "",
    @SerialName("selectedNode") val selectedNode: String = "",
    @SerialName("proxyCount") val proxyCount: Int = 0,
    @SerialName("groupCount") val groupCount: Int = 0,
    @SerialName("vpnCount") val vpnCount: Int = 0,
    @SerialName("vpnRuleCount") val vpnRuleCount: Int = 0,
    @SerialName("activeConnections") val activeConnections: Int = 0,
    @SerialName("lastError") val lastError: String = "",
    @SerialName("memoryStats") val memoryStats: MemoryStats = MemoryStats(),
)

@Serializable
data class ProxyTrafficSample(
    @SerialName("timestamp") val timestamp: String = "",
    @SerialName("upBps") val upBps: Long = 0L,
    @SerialName("downBps") val downBps: Long = 0L,
    @SerialName("upTotal") val upTotal: Long = 0L,
    @SerialName("downTotal") val downTotal: Long = 0L,
    @SerialName("activeConnections") val activeConnections: Int = 0,
    @SerialName("memoryRssBytes") val memoryRssBytes: Long = 0L,
    @SerialName("memoryGoBytes") val memoryGoBytes: Long = 0L,
    @SerialName("memoryPssBytes") val memoryPssBytes: Long = 0L,
)

@Serializable
data class ProxyItemView(
    @SerialName("name") val name: String = "",
    @SerialName("displayName") val displayName: String = "",
    @SerialName("type") val type: String = "",
    @SerialName("shortProtocol") val shortProtocol: String = "",
    @SerialName("kind") val kind: String = "direct",
    @SerialName("nodeId") val nodeId: String = "",
    @SerialName("countryCode") val countryCode: String = "",
    @SerialName("countryName") val countryName: String = "",
    @SerialName("supportUdp") val supportUdp: Boolean = false,
    @SerialName("alive") val alive: Boolean = false,
    @SerialName("delayMs") val delayMs: Int = 0,
    @SerialName("downloadMbps") val downloadMbps: Double = 0.0,
    @SerialName("uploadMbps") val uploadMbps: Double = 0.0,
    @SerialName("realPeakDownloadMbps") val realPeakDownloadMbps: Double = 0.0,
    @SerialName("realPeakUploadMbps") val realPeakUploadMbps: Double = 0.0,
    @SerialName("realPeakAt") val realPeakAt: String = "",
    @SerialName("selected") val selected: Boolean = false,
)

@Serializable
data class ProxyGroupView(
    @SerialName("name") val name: String = "",
    @SerialName("type") val type: String = "Selector",
    @SerialName("now") val now: String = "",
    @SerialName("all") val all: List<String> = emptyList(),
    @SerialName("items") val items: List<ProxyItemView> = emptyList(),
    @SerialName("hidden") val hidden: Boolean = false,
    @SerialName("iconKey") val iconKey: String = "",
)

@Serializable
data class ProxyDelayResult(
    @SerialName("name") val name: String = "",
    @SerialName("alive") val alive: Boolean = false,
    @SerialName("delayMs") val delayMs: Int = 0,
    @SerialName("error") val error: String = "",
)

@Serializable
data class ProxyConnectionItem(
    @SerialName("id") val id: String = "",
    @SerialName("host") val host: String = "",
    @SerialName("dstIp") val dstIp: String = "",
    @SerialName("dstPort") val dstPort: String = "",
    @SerialName("srcIp") val srcIp: String = "",
    @SerialName("srcPort") val srcPort: String = "",
    @SerialName("network") val network: String = "",
    @SerialName("type") val type: String = "",
    @SerialName("process") val process: String = "",
    @SerialName("rule") val rule: String = "",
    @SerialName("rulePayload") val rulePayload: String = "",
    @SerialName("chains") val chains: List<String> = emptyList(),
    @SerialName("upload") val upload: Long = 0L,
    @SerialName("download") val download: Long = 0L,
    @SerialName("start") val start: String = "",
)

@Serializable
data class ProxyConnectionsSnapshot(
    @SerialName("downloadTotal") val downloadTotal: Long = 0L,
    @SerialName("uploadTotal") val uploadTotal: Long = 0L,
    @SerialName("activeCount") val activeCount: Int = 0,
    @SerialName("memoryBytes") val memoryBytes: Long = 0L,
    @SerialName("connections") val connections: List<ProxyConnectionItem> = emptyList(),
    @SerialName("timestamp") val timestamp: String = "",
)

@Serializable
data class ProxyLogEntry(
    @SerialName("id") val id: Long = 0L,
    @SerialName("timestamp") val timestamp: String = "",
    @SerialName("level") val level: String = "info",
    @SerialName("payload") val payload: String = "",
)

@Serializable
data class ProxyLogBatch(
    @SerialName("entries") val entries: List<ProxyLogEntry> = emptyList(),
)

@Serializable
data class GeoDBStatus(
    @SerialName("ready") val ready: Boolean = false,
    @SerialName("path") val path: String = "",
    @SerialName("sizeBytes") val sizeBytes: Long = 0L,
    @SerialName("updatedAt") val updatedAt: String = "",
    @SerialName("isFullDb") val isFullDb: Boolean = false,
    @SerialName("message") val message: String = "",
)

// =============================================================================
// 完整 8 协议 VPN 领域模型（对齐 core/model/vpn_types.go）
// =============================================================================

@Serializable
data class VPNStaticRoute(
    @SerialName("cidr") val cidr: String = "",
    @SerialName("action") val action: String = "vpn",
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("note") val note: String = "",
)

@Serializable
data class VPNPushedState(
    @SerialName("assignedIps") val assignedIps: List<String> = emptyList(),
    @SerialName("routes") val routes: List<String> = emptyList(),
    @SerialName("dns") val dns: List<String> = emptyList(),
    @SerialName("redirectGateway") val redirectGateway: Boolean = false,
    @SerialName("updatedAt") val updatedAt: String = "",
)

@Serializable
data class VPNRoutingConfig(
    @SerialName("intranetCidrs") val intranetCidrs: List<String> = emptyList(),
    @SerialName("staticRoutes") val staticRoutes: List<VPNStaticRoute> = emptyList(),
    @SerialName("intranetDomains") val intranetDomains: List<String> = emptyList(),
    @SerialName("intranetDns") val intranetDns: List<String> = emptyList(),
    @SerialName("routeMode") val routeMode: String = "split",
    @SerialName("resolveRoutes") val resolveRoutes: Boolean = false,
    @SerialName("bypassFakeIp") val bypassFakeIp: Boolean = true,
    @SerialName("acceptPushedRoutes") val acceptPushedRoutes: Boolean = true,
    @SerialName("acceptPushedDns") val acceptPushedDns: Boolean = true,
    @SerialName("autoProtocolDns") val autoProtocolDns: Boolean = false,
    @SerialName("includeInVpnGroup") val includeInVpnGroup: Boolean = true,
    @SerialName("dialerProxy") val dialerProxy: String = "",
    @SerialName("ipVersion") val ipVersion: String = "",
)

@Serializable
data class VPNProbeConfig(
    @SerialName("mode") val mode: String = "auto",
    @SerialName("target") val target: String = "",
    @SerialName("timeoutMs") val timeoutMs: Int = 8000,
)

@Serializable
data class AmneziaWGConfig(
    @SerialName("version") val version: Int = 0,
    @SerialName("jc") val jc: Int = 0,
    @SerialName("jmin") val jmin: Int = 0,
    @SerialName("jmax") val jmax: Int = 0,
    @SerialName("s1") val s1: Int = 0,
    @SerialName("s2") val s2: Int = 0,
    @SerialName("s3") val s3: Int = 0,
    @SerialName("s4") val s4: Int = 0,
    @SerialName("h1") val h1: String = "",
    @SerialName("h2") val h2: String = "",
    @SerialName("h3") val h3: String = "",
    @SerialName("h4") val h4: String = "",
    @SerialName("i1") val i1: String = "",
    @SerialName("i2") val i2: String = "",
    @SerialName("i3") val i3: String = "",
    @SerialName("i4") val i4: String = "",
    @SerialName("i5") val i5: String = "",
    @SerialName("j1") val j1: String = "",
    @SerialName("j2") val j2: String = "",
    @SerialName("j3") val j3: String = "",
    @SerialName("itime") val itime: Long = 0L,
    @SerialName("headerProtectionKey") val headerProtectionKey: String = "",
    @SerialName("contentPaddingAddition") val contentPaddingAddition: String = "",
    @SerialName("rekeyAfterTime") val rekeyAfterTime: String = "",
    @SerialName("rekeyTimeout") val rekeyTimeout: String = "",
    @SerialName("rejectAfterTime") val rejectAfterTime: String = "",
    @SerialName("keepaliveTimeout") val keepaliveTimeout: String = "",
    @SerialName("maxHandshakeAttempts") val maxHandshakeAttempts: String = "",
    @SerialName("randomTrailers") val randomTrailers: Boolean = false,
    @SerialName("disableCookies") val disableCookies: Boolean = false,
)

@Serializable
data class WireGuardPeerConfig(
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 51820,
    @SerialName("publicKey") val publicKey: String = "",
    @SerialName("allowedIps") val allowedIps: List<String> = emptyList(),
    @SerialName("reserved") val reserved: List<Int> = emptyList(),
)

@Serializable
data class WireGuardVPNConfig(
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 51820,
    @SerialName("ip") val ip: String = "",
    @SerialName("ipv6") val ipv6: String = "",
    @SerialName("publicKey") val publicKey: String = "",
    @SerialName("allowedIps") val allowedIps: List<String> = emptyList(),
    @SerialName("reserved") val reserved: List<Int> = emptyList(),
    @SerialName("mtu") val mtu: Int = 0,
    @SerialName("workers") val workers: Int = 0,
    @SerialName("persistentKeepalive") val persistentKeepalive: Int = 0,
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("remoteDnsResolve") val remoteDnsResolve: Boolean = false,
    @SerialName("dns") val dns: List<String> = emptyList(),
    @SerialName("ipStackMode") val ipStackMode: String = "",
    @SerialName("congestionController") val congestionController: String = "",
    @SerialName("refreshServerIpInterval") val refreshServerIpInterval: Int = 0,
    @SerialName("peers") val peers: List<WireGuardPeerConfig> = emptyList(),
    @SerialName("amneziaWg") val amneziaWg: AmneziaWGConfig? = null,
)

@Serializable
data class EasyTierVPNConfig(
    @SerialName("networkName") val networkName: String = "",
    @SerialName("hostname") val hostname: String = "",
    @SerialName("ipv4") val ipv4: String = "",
    @SerialName("dhcp") val dhcp: Boolean = false,
    @SerialName("peers") val peers: List<String> = emptyList(),
    @SerialName("listeners") val listeners: List<String> = emptyList(),
    @SerialName("noListener") val noListener: Boolean? = null,
    @SerialName("mappedListeners") val mappedListeners: List<String> = emptyList(),
    @SerialName("exitNodes") val exitNodes: List<String> = emptyList(),
    @SerialName("proxyNetworks") val proxyNetworks: List<String> = emptyList(),
    @SerialName("instanceName") val instanceName: String = "",
    @SerialName("tldDnsZone") val tldDnsZone: String = "",
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("acceptDns") val acceptDns: Boolean? = null,
    @SerialName("enableExitNode") val enableExitNode: Boolean? = null,
    @SerialName("enableEncryption") val enableEncryption: Boolean? = null,
    @SerialName("encryptionAlgorithm") val encryptionAlgorithm: String = "",
    @SerialName("privateMode") val privateMode: Boolean? = null,
    @SerialName("latencyFirst") val latencyFirst: Boolean? = null,
    @SerialName("disableP2p") val disableP2p: Boolean? = null,
    @SerialName("enableKcpProxy") val enableKcpProxy: Boolean? = null,
    @SerialName("disableKcpInput") val disableKcpInput: Boolean? = null,
    @SerialName("enableQuicProxy") val enableQuicProxy: Boolean? = null,
    @SerialName("disableQuicInput") val disableQuicInput: Boolean? = null,
    @SerialName("mtu") val mtu: Int = 0,
    @SerialName("secureMode") val secureMode: Boolean? = null,
    @SerialName("localPublicKey") val localPublicKey: String = "",
)

@Serializable
data class TailscaleVPNConfig(
    @SerialName("hostname") val hostname: String = "",
    @SerialName("controlUrl") val controlUrl: String = "",
    @SerialName("ephemeral") val ephemeral: Boolean = false,
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("acceptRoutes") val acceptRoutes: Boolean? = null,
    @SerialName("exitNode") val exitNode: String = "",
    @SerialName("exitNodeAllowLanAccess") val exitNodeAllowLanAccess: Boolean? = null,
)

@Serializable
data class SSHVPNConfig(
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 22,
    @SerialName("username") val username: String = "",
    @SerialName("authType") val authType: String = "password",
    @SerialName("hostKey") val hostKey: List<String> = emptyList(),
    @SerialName("hostKeyAlgorithms") val hostKeyAlgorithms: List<String> = emptyList(),
)

@Serializable
data class MasqueVPNConfig(
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 443,
    @SerialName("publicKey") val publicKey: String = "",
    @SerialName("ip") val ip: String = "",
    @SerialName("ipv6") val ipv6: String = "",
    @SerialName("uri") val uri: String = "",
    @SerialName("sni") val sni: String = "",
    @SerialName("network") val network: String = "",
    @SerialName("mtu") val mtu: Int = 0,
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("handshakeTimeout") val handshakeTimeout: Int = 0,
    @SerialName("skipCertVerify") val skipCertVerify: Boolean = false,
    @SerialName("congestionController") val congestionController: String = "",
    @SerialName("cwnd") val cwnd: Int = 0,
    @SerialName("bbrProfile") val bbrProfile: String = "",
    @SerialName("ipStackMode") val ipStackMode: String = "",
    @SerialName("remoteDnsResolve") val remoteDnsResolve: Boolean = false,
    @SerialName("dns") val dns: List<String> = emptyList(),
)

@Serializable
data class TrustTunnelVPNConfig(
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 443,
    @SerialName("username") val username: String = "",
    @SerialName("sni") val sni: String = "",
    @SerialName("alpn") val alpn: List<String> = emptyList(),
    @SerialName("clientFingerprint") val clientFingerprint: String = "",
    @SerialName("skipCertVerify") val skipCertVerify: Boolean = false,
    @SerialName("nameCertVerify") val nameCertVerify: String = "",
    @SerialName("fingerprint") val fingerprint: String = "",
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("healthCheck") val healthCheck: Boolean = false,
    @SerialName("quic") val quic: Boolean = false,
    @SerialName("congestionController") val congestionController: String = "",
    @SerialName("cwnd") val cwnd: Int = 0,
    @SerialName("bbrProfile") val bbrProfile: String = "",
    @SerialName("maxConnections") val maxConnections: Int = 0,
    @SerialName("minStreams") val minStreams: Int = 0,
    @SerialName("maxStreams") val maxStreams: Int = 0,
)

@Serializable
data class ZeroTierOrbitConfig(
    @SerialName("world") val world: String = "",
    @SerialName("seed") val seed: String = "",
)

@Serializable
data class ZeroTierVPNConfig(
    @SerialName("network") val network: String = "",
    @SerialName("planet") val planet: String = "",
    @SerialName("mtu") val mtu: Int = 0,
    @SerialName("physicalMtu") val physicalMtu: Int = 0,
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("remoteDnsResolve") val remoteDnsResolve: Boolean = false,
    @SerialName("dns") val dns: List<String> = emptyList(),
    @SerialName("lowBandwidth") val lowBandwidth: Boolean = false,
    @SerialName("encryptedHello") val encryptedHello: Boolean = false,
    @SerialName("primaryPort") val primaryPort: Int = 0,
    @SerialName("secondaryPort") val secondaryPort: Int = 0,
    @SerialName("tcpFallbackMode") val tcpFallbackMode: String = "",
    @SerialName("tcpFallbackRelay") val tcpFallbackRelay: String = "",
    @SerialName("orbit") val orbit: List<ZeroTierOrbitConfig> = emptyList(),
    @SerialName("ipStackMode") val ipStackMode: String = "",
    @SerialName("congestionController") val congestionController: String = "",
    @SerialName("remoteTraceTarget") val remoteTraceTarget: String = "",
    @SerialName("remoteTraceLevel") val remoteTraceLevel: Long = 0L,
)

@Serializable
data class OpenVPNConfig(
    @SerialName("server") val server: String = "",
    @SerialName("port") val port: Int = 1194,
    @SerialName("proto") val proto: String = "udp",
    @SerialName("dev") val dev: String = "tun",
    @SerialName("cipher") val cipher: String = "",
    @SerialName("dataCiphers") val dataCiphers: List<String> = emptyList(),
    @SerialName("dataCipherFallback") val dataCipherFallback: String = "",
    @SerialName("auth") val auth: String = "",
    @SerialName("compLzo") val compLzo: String = "",
    @SerialName("keyDirection") val keyDirection: String = "",
    @SerialName("username") val username: String = "",
    @SerialName("ping") val ping: Int = 0,
    @SerialName("pingRestart") val pingRestart: Int = 0,
    @SerialName("tranWindow") val tranWindow: Int? = null,
    @SerialName("handshakeTimeout") val handshakeTimeout: Int = 0,
    @SerialName("mtu") val mtu: Int = 0,
    @SerialName("udp") val udp: Boolean = true,
    @SerialName("remoteDnsResolve") val remoteDnsResolve: Boolean = false,
    @SerialName("dns") val dns: List<String> = emptyList(),
    @SerialName("ipStackMode") val ipStackMode: String = "",
    @SerialName("congestionController") val congestionController: String = "",
    @SerialName("peerInfo") val peerInfo: Map<String, String> = emptyMap(),
    @SerialName("ca") val ca: String = "",
    @SerialName("cert") val cert: String = "",
)

@Serializable
data class VPNSecretsInput(
    // WireGuard
    @SerialName("wireguardPrivateKey") val wireguardPrivateKey: String = "",
    @SerialName("wireguardPreSharedKey") val wireguardPreSharedKey: String = "",
    @SerialName("wireguardPeerPreSharedKeys") val wireguardPeerPreSharedKeys: Map<String, String> = emptyMap(),
    @SerialName("clearWireguardPreSharedKey") val clearWireguardPreSharedKey: Boolean = false,

    // EasyTier
    @SerialName("easytierNetworkSecret") val easytierNetworkSecret: String = "",
    @SerialName("easytierLocalPrivateKey") val easytierLocalPrivateKey: String = "",
    @SerialName("clearEasytierNetworkSecret") val clearEasytierNetworkSecret: Boolean = false,
    @SerialName("clearEasytierLocalPrivateKey") val clearEasytierLocalPrivateKey: Boolean = false,

    // Tailscale
    @SerialName("tailscaleAuthKey") val tailscaleAuthKey: String = "",
    @SerialName("clearTailscaleAuthKey") val clearTailscaleAuthKey: Boolean = false,

    // SSH
    @SerialName("sshPassword") val sshPassword: String = "",
    @SerialName("sshPrivateKey") val sshPrivateKey: String = "",
    @SerialName("sshPrivateKeyPassphrase") val sshPrivateKeyPassphrase: String = "",
    @SerialName("clearSshPassword") val clearSshPassword: Boolean = false,
    @SerialName("clearSshPrivateKey") val clearSshPrivateKey: Boolean = false,
    @SerialName("clearSshPassphrase") val clearSshPassphrase: Boolean = false,

    // MASQUE
    @SerialName("masquePrivateKey") val masquePrivateKey: String = "",

    // TrustTunnel
    @SerialName("trusttunnelPassword") val trusttunnelPassword: String = "",
    @SerialName("trusttunnelPrivateKey") val trusttunnelPrivateKey: String = "",
    @SerialName("trusttunnelCertificate") val trusttunnelCertificate: String = "",
    @SerialName("clearTrusttunnelPassword") val clearTrusttunnelPassword: Boolean = false,
    @SerialName("clearTrusttunnelPrivateKey") val clearTrusttunnelPrivateKey: Boolean = false,
    @SerialName("clearTrusttunnelCertificate") val clearTrusttunnelCertificate: Boolean = false,

    // ZeroTier
    @SerialName("zerotierIdentitySecret") val zerotierIdentitySecret: String = "",
    @SerialName("clearZerotierIdentitySecret") val clearZerotierIdentitySecret: Boolean = false,

    // OpenVPN
    @SerialName("openvpnKey") val openvpnKey: String = "",
    @SerialName("openvpnTlsAuth") val openvpnTlsAuth: String = "",
    @SerialName("openvpnTlsCrypt") val openvpnTlsCrypt: String = "",
    @SerialName("openvpnTlsCryptV2") val openvpnTlsCryptV2: String = "",
    @SerialName("openvpnPassword") val openvpnPassword: String = "",
    @SerialName("clearOpenvpnKey") val clearOpenvpnKey: Boolean = false,
    @SerialName("clearOpenvpnTlsAuth") val clearOpenvpnTlsAuth: Boolean = false,
    @SerialName("clearOpenvpnTlsCrypt") val clearOpenvpnTlsCrypt: Boolean = false,
    @SerialName("clearOpenvpnTlsCryptV2") val clearOpenvpnTlsCryptV2: Boolean = false,
    @SerialName("clearOpenvpnPassword") val clearOpenvpnPassword: Boolean = false,
)

@Serializable
data class VPNSecretMask(
    @SerialName("hasWireguardPrivateKey") val hasWireguardPrivateKey: Boolean = false,
    @SerialName("hasWireguardPreSharedKey") val hasWireguardPreSharedKey: Boolean = false,
    @SerialName("hasEasytierNetworkSecret") val hasEasytierNetworkSecret: Boolean = false,
    @SerialName("hasEasytierLocalPrivateKey") val hasEasytierLocalPrivateKey: Boolean = false,
    @SerialName("hasTailscaleAuthKey") val hasTailscaleAuthKey: Boolean = false,
    @SerialName("hasSshPassword") val hasSshPassword: Boolean = false,
    @SerialName("hasSshPrivateKey") val hasSshPrivateKey: Boolean = false,
    @SerialName("hasSshPassphrase") val hasSshPassphrase: Boolean = false,
    @SerialName("hasMasquePrivateKey") val hasMasquePrivateKey: Boolean = false,
    @SerialName("hasTrusttunnelPassword") val hasTrusttunnelPassword: Boolean = false,
    @SerialName("hasTrusttunnelPrivateKey") val hasTrusttunnelPrivateKey: Boolean = false,
    @SerialName("hasTrusttunnelCertificate") val hasTrusttunnelCertificate: Boolean = false,
    @SerialName("hasZerotierIdentitySecret") val hasZerotierIdentitySecret: Boolean = false,
    @SerialName("hasOpenvpnKey") val hasOpenvpnKey: Boolean = false,
    @SerialName("hasOpenvpnTlsAuth") val hasOpenvpnTlsAuth: Boolean = false,
    @SerialName("hasOpenvpnTlsCrypt") val hasOpenvpnTlsCrypt: Boolean = false,
    @SerialName("hasOpenvpnTlsCryptV2") val hasOpenvpnTlsCryptV2: Boolean = false,
    @SerialName("hasOpenvpnPassword") val hasOpenvpnPassword: Boolean = false,
)

@Serializable
data class VPNRuntimeInfo(
    @SerialName("state") val state: String = "idle",
    @SerialName("runtimeProxyName") val runtimeProxyName: String = "",
    @SerialName("authUrl") val authUrl: String = "",
    @SerialName("zeroTierNodeId") val zeroTierNodeId: String = "",
    @SerialName("easyTierInstanceId") val easyTierInstanceId: String = "",
    @SerialName("peerSummary") val peerSummary: String = "",
    @SerialName("assignedIps") val assignedIps: List<String> = emptyList(),
    @SerialName("pushedRoutes") val pushedRoutes: List<String> = emptyList(),
    @SerialName("pushedDns") val pushedDns: List<String> = emptyList(),
    @SerialName("pushedRedirectGateway") val pushedRedirectGateway: Boolean = false,
    @SerialName("lastMessage") val lastMessage: String = "",
    @SerialName("lastProbeOk") val lastProbeOk: Boolean = false,
    @SerialName("lastProbeMode") val lastProbeMode: String = "",
    @SerialName("lastProbeRttMs") val lastProbeRttMs: Int = 0,
    @SerialName("lastProbeTarget") val lastProbeTarget: String = "",
    @SerialName("lastProbeError") val lastProbeError: String = "",
    @SerialName("lastProbeAt") val lastProbeAt: String = "",
    @SerialName("updatedAt") val updatedAt: String = "",
)

@Serializable
data class VPNProfileRecord(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("protocol") val protocol: String = "wireguard",
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("note") val note: String = "",
    @SerialName("sortOrder") val sortOrder: Int = 0,
    @SerialName("routing") val routing: VPNRoutingConfig = VPNRoutingConfig(),
    @SerialName("probe") val probe: VPNProbeConfig = VPNProbeConfig(),
    @SerialName("wireguard") val wireguard: WireGuardVPNConfig? = null,
    @SerialName("easytier") val easytier: EasyTierVPNConfig? = null,
    @SerialName("tailscale") val tailscale: TailscaleVPNConfig? = null,
    @SerialName("ssh") val ssh: SSHVPNConfig? = null,
    @SerialName("masque") val masque: MasqueVPNConfig? = null,
    @SerialName("trusttunnel") val trusttunnel: TrustTunnelVPNConfig? = null,
    @SerialName("zerotier") val zerotier: ZeroTierVPNConfig? = null,
    @SerialName("openvpn") val openvpn: OpenVPNConfig? = null,
    @SerialName("cachedPush") val cachedPush: VPNPushedState? = null,
    @SerialName("createdAt") val createdAt: String = "",
    @SerialName("updatedAt") val updatedAt: String = "",
) {
    fun toInput(secrets: VPNSecretsInput = VPNSecretsInput()): VPNProfileInput = VPNProfileInput(
        id = id,
        name = name,
        protocol = protocol,
        enabled = enabled,
        note = note,
        sortOrder = sortOrder,
        routing = routing,
        probe = probe,
        wireguard = wireguard,
        easytier = easytier,
        tailscale = tailscale,
        ssh = ssh,
        masque = masque,
        trusttunnel = trusttunnel,
        zerotier = zerotier,
        openvpn = openvpn,
        secrets = secrets,
    )
}

@Serializable
data class VPNProfileSummary(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("protocol") val protocol: String = "wireguard",
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("note") val note: String = "",
    @SerialName("sortOrder") val sortOrder: Int = 0,
    @SerialName("endpointSummary") val endpointSummary: String = "",
    @SerialName("routing") val routing: VPNRoutingConfig = VPNRoutingConfig(),
    @SerialName("probe") val probe: VPNProbeConfig = VPNProbeConfig(),
    @SerialName("ruleCount") val ruleCount: Int = 0,
    @SerialName("secretMask") val secretMask: VPNSecretMask = VPNSecretMask(),
    @SerialName("runtime") val runtime: VPNRuntimeInfo = VPNRuntimeInfo(),
    @SerialName("cachedPush") val cachedPush: VPNPushedState? = null,
    @SerialName("routingConflicts") val routingConflicts: List<String> = emptyList(),
    @SerialName("hasStateDir") val hasStateDir: Boolean = false,
    @SerialName("createdAt") val createdAt: String = "",
    @SerialName("updatedAt") val updatedAt: String = "",
)

@Serializable
data class VPNProfileDetail(
    @SerialName("profile") val profile: VPNProfileRecord = VPNProfileRecord(),
    @SerialName("secretMask") val secretMask: VPNSecretMask = VPNSecretMask(),
    @SerialName("runtime") val runtime: VPNRuntimeInfo = VPNRuntimeInfo(),
) {
    fun toInput(secrets: VPNSecretsInput = VPNSecretsInput()): VPNProfileInput =
        profile.toInput(secrets)
}

@Serializable
data class VPNProfileInput(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("protocol") val protocol: String = "wireguard",
    @SerialName("enabled") val enabled: Boolean = true,
    @SerialName("note") val note: String = "",
    @SerialName("sortOrder") val sortOrder: Int = 0,
    @SerialName("routing") val routing: VPNRoutingConfig = VPNRoutingConfig(),
    @SerialName("probe") val probe: VPNProbeConfig = VPNProbeConfig(),
    @SerialName("wireguard") val wireguard: WireGuardVPNConfig? = null,
    @SerialName("easytier") val easytier: EasyTierVPNConfig? = null,
    @SerialName("tailscale") val tailscale: TailscaleVPNConfig? = null,
    @SerialName("ssh") val ssh: SSHVPNConfig? = null,
    @SerialName("masque") val masque: MasqueVPNConfig? = null,
    @SerialName("trusttunnel") val trusttunnel: TrustTunnelVPNConfig? = null,
    @SerialName("zerotier") val zerotier: ZeroTierVPNConfig? = null,
    @SerialName("openvpn") val openvpn: OpenVPNConfig? = null,
    @SerialName("secrets") val secrets: VPNSecretsInput = VPNSecretsInput(),
)

@Serializable
data class VPNImportResult(
    @SerialName("input") val input: VPNProfileInput = VPNProfileInput(),
    @SerialName("source") val source: String = "",
    @SerialName("notes") val notes: List<String> = emptyList(),
    @SerialName("warnings") val warnings: List<String> = emptyList(),
)

@Serializable
data class VPNYAMLPreview(
    @SerialName("proxyYaml") val proxyYaml: String = "",
    @SerialName("rules") val rules: List<String> = emptyList(),
    @SerialName("dnsNameservers") val dnsNameservers: Map<String, String> = emptyMap(),
    @SerialName("fakeIpFilter") val fakeIpFilter: List<String> = emptyList(),
    @SerialName("valid") val valid: Boolean = false,
    @SerialName("validationError") val validationError: String = "",
    @SerialName("warnings") val warnings: List<String> = emptyList(),
    @SerialName("conflicts") val conflicts: List<String> = emptyList(),
    @SerialName("secretsRevealed") val secretsRevealed: Boolean = false,
)

@Serializable
data class VPNProbeResult(
    @SerialName("profileId") val profileId: String = "",
    @SerialName("ok") val ok: Boolean = false,
    @SerialName("mode") val mode: String = "",
    @SerialName("target") val target: String = "",
    @SerialName("rttMs") val rttMs: Int = 0,
    @SerialName("httpCode") val httpCode: Int = 0,
    @SerialName("message") val message: String = "",
    @SerialName("error") val error: String = "",
    @SerialName("testedAt") val testedAt: String = "",
)

@Serializable
data class VPNStatusUpdate(
    @SerialName("profileId") val profileId: String = "",
    @SerialName("runtime") val runtime: VPNRuntimeInfo = VPNRuntimeInfo(),
    @SerialName("timestamp") val timestamp: String = "",
)

// =============================================================================
// JSON-RPC 请求与响应模型（对齐 core/bridge/app.go 全部 49 个方法）
// =============================================================================

@Serializable
class EmptyRequest

@Serializable
data class InitRequest(
    @SerialName("dataDir") val dataDir: String,
    @SerialName("bundledGeoPath") val bundledGeoPath: String = "",
    @SerialName("vaultMasterKeyBase64") val vaultMasterKeyBase64: String = "",
)

@Serializable
data class InitResult(
    @SerialName("dataDir") val dataDir: String = "",
    @SerialName("homeDir") val homeDir: String = "",
    @SerialName("usingKeystoreVault") val usingKeystoreVault: Boolean = false,
    @SerialName("vaultError") val vaultError: String = "",
    @SerialName("status") val status: ProxyRuntimeStatus = ProxyRuntimeStatus(),
    @SerialName("config") val config: MobileConfig = MobileConfig(),
    @SerialName("geoStatus") val geoStatus: GeoDBStatus = GeoDBStatus(),
    @SerialName("subscriptionCount") val subscriptionCount: Int = 0,
    @SerialName("nodeCount") val nodeCount: Int = 0,
    @SerialName("vpnCount") val vpnCount: Int = 0,
)

@Serializable
data class TunFdRequest(
    @SerialName("tunFd") val tunFd: Int = 0,
)

@Serializable
data class ResetNetworkResult(
    @SerialName("closedConnections") val closedConnections: Int = 0,
)

@Serializable
data class SetModeRequest(
    @SerialName("mode") val mode: String,
)

@Serializable
data class SelectProxyRequest(
    @SerialName("group") val group: String,
    @SerialName("proxy") val proxy: String,
)

@Serializable
data class TestNodeDelayRequest(
    @SerialName("name") val name: String,
    @SerialName("url") val url: String = "",
    @SerialName("timeoutMs") val timeoutMs: Int = 0,
)

@Serializable
data class TestGroupDelayRequest(
    @SerialName("group") val group: String,
    @SerialName("url") val url: String = "",
    @SerialName("timeoutMs") val timeoutMs: Int = 0,
)

@Serializable
data class OptimizeMemoryRequest(
    @SerialName("reason") val reason: String = "manual",
)

@Serializable
data class SubscriptionListResult(
    @SerialName("subscriptions") val subscriptions: List<SubscriptionSource> = emptyList(),
    @SerialName("templates") val templates: List<SubscriptionTemplateSummary> = emptyList(),
    @SerialName("nodeCount") val nodeCount: Int = 0,
    @SerialName("rawNodeCount") val rawNodeCount: Int = 0,
    @SerialName("dedupRemovedCount") val dedupRemovedCount: Int = 0,
    @SerialName("groupStrategy") val groupStrategy: String = "smart",
    @SerialName("groupTemplateSourceId") val groupTemplateSourceId: String = "",
)

@Serializable
data class SubscriptionMutationResult(
    @SerialName("subscription") val subscription: SubscriptionSource? = null,
    @SerialName("subscriptions") val subscriptions: List<SubscriptionSource> = emptyList(),
    @SerialName("templates") val templates: List<SubscriptionTemplateSummary> = emptyList(),
    @SerialName("nodeCount") val nodeCount: Int = 0,
    @SerialName("rawNodeCount") val rawNodeCount: Int = 0,
    @SerialName("dedupRemovedCount") val dedupRemovedCount: Int = 0,
    @SerialName("warnings") val warnings: List<String> = emptyList(),
)

@Serializable
data class ImportSubUrlRequest(
    @SerialName("name") val name: String = "",
    @SerialName("url") val url: String,
    @SerialName("userAgent") val userAgent: String = "",
)

@Serializable
data class ImportSubTextRequest(
    @SerialName("name") val name: String = "",
    @SerialName("content") val content: String,
)

@Serializable
data class IdRequest(
    @SerialName("id") val id: String,
)

@Serializable
data class SetGroupStrategyRequest(
    @SerialName("strategy") val strategy: String,
    @SerialName("templateSourceId") val templateSourceId: String = "",
)

@Serializable
data class SetGroupStrategyResult(
    @SerialName("config") val config: MobileConfig = MobileConfig(),
    @SerialName("status") val status: ProxyRuntimeStatus = ProxyRuntimeStatus(),
)

@Serializable
data class ToggleVPNRequest(
    @SerialName("id") val id: String,
    @SerialName("enabled") val enabled: Boolean,
)

@Serializable
data class DeleteVPNResult(
    @SerialName("deleted") val deleted: Boolean = false,
    @SerialName("id") val id: String = "",
)

@Serializable
data class ProbeVPNRequest(
    @SerialName("id") val id: String,
    @SerialName("mode") val mode: String = "",
    @SerialName("target") val target: String = "",
    @SerialName("timeoutMs") val timeoutMs: Int = 0,
)

@Serializable
data class ResetVPNStateResult(
    @SerialName("reset") val reset: Boolean = false,
    @SerialName("stateCleared") val stateCleared: Boolean = false,
    @SerialName("id") val id: String = "",
    @SerialName("runtime") val runtime: VPNRuntimeInfo = VPNRuntimeInfo(),
)

@Serializable
data class PreviewVPNYamlRequest(
    @SerialName("input") val input: VPNProfileInput,
    @SerialName("revealSecrets") val revealSecrets: Boolean = false,
)

@Serializable
data class ImportVPNWireGuardRequest(
    @SerialName("content") val content: String,
    @SerialName("fileName") val fileName: String = "",
)

@Serializable
data class ImportVPNOpenVPNRequest(
    @SerialName("content") val content: String,
    @SerialName("fileName") val fileName: String = "",
    @SerialName("filePath") val filePath: String = "",
)

@Serializable
data class ImportVPNYamlRequest(
    @SerialName("content") val content: String,
)

@Serializable
data class SyncVPNPushedRoutesResult(
    @SerialName("profileId") val profileId: String = "",
    @SerialName("pushed") val pushed: VPNPushedState = VPNPushedState(),
    @SerialName("changed") val changed: Boolean = false,
    @SerialName("reloaded") val reloaded: Boolean = false,
    @SerialName("detail") val detail: VPNProfileDetail = VPNProfileDetail(),
    @SerialName("message") val message: String = "",
)

@Serializable
data class PromoteVPNPushedRoutesRequest(
    @SerialName("id") val id: String,
    @SerialName("includeDns") val includeDns: Boolean = true,
)

@Serializable
data class PromoteVPNPushedRoutesResult(
    @SerialName("profileId") val profileId: String = "",
    @SerialName("addedRoutes") val addedRoutes: Int = 0,
    @SerialName("addedDns") val addedDns: Int = 0,
    @SerialName("detail") val detail: VPNProfileDetail = VPNProfileDetail(),
    @SerialName("message") val message: String = "",
)

@Serializable
data class ResetRealSpeedsRequest(
    @SerialName("nodeId") val nodeId: String = "",
)

@Serializable
data class ResetRealSpeedsResult(
    @SerialName("cleared") val cleared: Boolean = false,
    @SerialName("nodeId") val nodeId: String = "",
)

@Serializable
data class CloseConnectionResult(
    @SerialName("closed") val closed: Boolean = false,
    @SerialName("id") val id: String = "",
)

@Serializable
data class CloseAllConnectionsResult(
    @SerialName("closedCount") val closedCount: Int = 0,
)

@Serializable
data class GetLogsRequest(
    @SerialName("limit") val limit: Int = 200,
)

@Serializable
data class ClearLogsResult(
    @SerialName("cleared") val cleared: Boolean = false,
)

@Serializable
data class ImportGeoDBRequest(
    @SerialName("filePath") val filePath: String,
)

// =============================================================================
// 出口 IP 风险检测、AI / 流媒体解锁与网站分流诊断模型（对齐 core/model/diagnostics_types.go）
// =============================================================================

@Serializable
data class DiagnosticsRequest(
    @SerialName("runId") val runId: String = "",
    @SerialName("targetKind") val targetKind: String = "active",
    @SerialName("targetId") val targetId: String = "",
    @SerialName("targetName") val targetName: String = "",
    @SerialName("targetType") val targetType: String = "node",
    @SerialName("timeoutSec") val timeoutSec: Int = 10,
)

@Serializable
data class CustomSiteTestRequest(
    @SerialName("input") val input: String = "",
    @SerialName("targetKind") val targetKind: String = "active",
    @SerialName("targetId") val targetId: String = "",
    @SerialName("targetName") val targetName: String = "",
    @SerialName("targetType") val targetType: String = "node",
    @SerialName("timeoutSec") val timeoutSec: Int = 8,
)

@Serializable
data class DiagnosticsTargetOption(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("displayName") val displayName: String = "",
    @SerialName("kind") val kind: String = "node",
    @SerialName("protocol") val protocol: String = "",
    @SerialName("countryCode") val countryCode: String = "",
    @SerialName("countryName") val countryName: String = "",
    @SerialName("activeInRuntime") val activeInRuntime: Boolean = false,
)

@Serializable
data class RouteMatchInfo(
    @SerialName("mode") val mode: String = "",
    @SerialName("ruleType") val ruleType: String = "",
    @SerialName("rulePayload") val rulePayload: String = "",
    @SerialName("ruleDisplay") val ruleDisplay: String = "",
    @SerialName("targetGroup") val targetGroup: String = "",
    @SerialName("outbound") val outbound: String = "",
    @SerialName("chains") val chains: List<String> = emptyList(),
    @SerialName("action") val action: String = "",
)

@Serializable
data class ExitIPInfo(
    @SerialName("ip") val ip: String = "",
    @SerialName("cidr") val cidr: String = "",
    @SerialName("countryCode") val countryCode: String = "",
    @SerialName("countryName") val countryName: String = "",
    @SerialName("countryNameZh") val countryNameZh: String = "",
    @SerialName("region") val region: String = "",
    @SerialName("city") val city: String = "",
    @SerialName("asn") val asn: Long = 0L,
    @SerialName("org") val org: String = "",
    @SerialName("isp") val isp: String = "",
    @SerialName("ipType") val ipType: String = "",
    @SerialName("isNative") val isNative: Boolean = false,
    @SerialName("isResidential") val isResidential: Boolean = false,
    @SerialName("isDatacenter") val isDatacenter: Boolean = false,
    @SerialName("isProxy") val isProxy: Boolean = false,
    @SerialName("isVpn") val isVpn: Boolean = false,
    @SerialName("isTor") val isTor: Boolean = false,
    @SerialName("isAbuser") val isAbuser: Boolean = false,
    @SerialName("isCrawler") val isCrawler: Boolean = false,
    @SerialName("isMobile") val isMobile: Boolean = false,
    @SerialName("isBroadcast") val isBroadcast: Boolean = false,
    @SerialName("purityScore") val purityScore: Double = 0.0,
    @SerialName("trustScore") val trustScore: Double = 0.0,
    @SerialName("riskLevel") val riskLevel: String = "",
    @SerialName("abuserScore") val abuserScore: String = "",
    @SerialName("repThreat") val repThreat: Int = 0,
    @SerialName("companyType") val companyType: String = "",
    @SerialName("asnKind") val asnKind: String = "",
    @SerialName("rpkiStatus") val rpkiStatus: String = "",
    @SerialName("rdns") val rdns: String = "",
    @SerialName("riskTags") val riskTags: List<String> = emptyList(),
    @SerialName("provider") val provider: String = "",
    @SerialName("error") val error: String = "",
)

@Serializable
data class UnlockStatus(
    @SerialName("status") val status: String = "",
    @SerialName("region") val region: String = "",
    @SerialName("regionZh") val regionZh: String = "",
    @SerialName("note") val note: String = "",
    @SerialName("latencyMs") val latencyMs: Double = 0.0,
    @SerialName("routeRule") val routeRule: String = "",
    @SerialName("outbound") val outbound: String = "",
    @SerialName("viaProxy") val viaProxy: Boolean = false,
)

@Serializable
data class AIUnlock(
    @SerialName("chatgpt") val chatgpt: UnlockStatus = UnlockStatus(),
    @SerialName("claude") val claude: UnlockStatus = UnlockStatus(),
    @SerialName("gemini") val gemini: UnlockStatus = UnlockStatus(),
    @SerialName("perplexity") val perplexity: UnlockStatus = UnlockStatus(),
    @SerialName("copilot") val copilot: UnlockStatus = UnlockStatus(),
)

@Serializable
data class StreamingUnlock(
    @SerialName("netflix") val netflix: UnlockStatus = UnlockStatus(),
    @SerialName("disneyPlus") val disneyPlus: UnlockStatus = UnlockStatus(),
    @SerialName("youtube") val youtube: UnlockStatus = UnlockStatus(),
    @SerialName("tiktok") val tiktok: UnlockStatus = UnlockStatus(),
    @SerialName("spotify") val spotify: UnlockStatus = UnlockStatus(),
    @SerialName("bilibiliHkmotw") val bilibiliHkmotw: UnlockStatus = UnlockStatus(),
)

@Serializable
data class ExitIPProfileSlot(
    @SerialName("slotKey") val slotKey: String = "",
    @SerialName("roles") val roles: List<String> = emptyList(),
    @SerialName("groupNames") val groupNames: List<String> = emptyList(),
    @SerialName("proxyName") val proxyName: String = "",
    @SerialName("viaProxy") val viaProxy: Boolean = false,
    @SerialName("exitIp") val exitIp: ExitIPInfo = ExitIPInfo(),
    @SerialName("purityScore") val purityScore: Double = 0.0,
    @SerialName("riskLevel") val riskLevel: String = "",
    @SerialName("verdict") val verdict: String = "",
    @SerialName("verdictTitle") val verdictTitle: String = "",
    @SerialName("riskTags") val riskTags: List<String> = emptyList(),
    @SerialName("positiveTags") val positiveTags: List<String> = emptyList(),
)

@Serializable
data class ExitRiskReport(
    @SerialName("generatedAt") val generatedAt: String = "",
    @SerialName("durationMs") val durationMs: Long = 0L,
    @SerialName("targetKind") val targetKind: String = "",
    @SerialName("targetId") val targetId: String = "",
    @SerialName("targetName") val targetName: String = "",
    @SerialName("viaProxy") val viaProxy: Boolean = false,
    @SerialName("primarySlotKey") val primarySlotKey: String = "",
    @SerialName("aiSlotKey") val aiSlotKey: String = "",
    @SerialName("exitSlots") val exitSlots: List<ExitIPProfileSlot> = emptyList(),
    @SerialName("exitIp") val exitIp: ExitIPInfo = ExitIPInfo(),
    @SerialName("ai") val ai: AIUnlock = AIUnlock(),
    @SerialName("purityScore") val purityScore: Double = 0.0,
    @SerialName("riskLevel") val riskLevel: String = "",
    @SerialName("verdict") val verdict: String = "",
    @SerialName("verdictTitle") val verdictTitle: String = "",
    @SerialName("verdictSummary") val verdictSummary: String = "",
    @SerialName("riskTags") val riskTags: List<String> = emptyList(),
    @SerialName("positiveTags") val positiveTags: List<String> = emptyList(),
    @SerialName("manualSelectSafe") val manualSelectSafe: Boolean = true,
    @SerialName("aiRoutingEnabled") val aiRoutingEnabled: Boolean = false,
    @SerialName("streamingRoutingEnabled") val streamingRoutingEnabled: Boolean = false,
    @SerialName("aiUnlockedCount") val aiUnlockedCount: Int = 0,
    @SerialName("aiTotalCount") val aiTotalCount: Int = 5,
    @SerialName("suggestions") val suggestions: List<String> = emptyList(),
    @SerialName("error") val error: String = "",
)

@Serializable
data class StreamingReport(
    @SerialName("generatedAt") val generatedAt: String = "",
    @SerialName("durationMs") val durationMs: Long = 0L,
    @SerialName("targetKind") val targetKind: String = "",
    @SerialName("targetId") val targetId: String = "",
    @SerialName("targetName") val targetName: String = "",
    @SerialName("viaProxy") val viaProxy: Boolean = false,
    @SerialName("streaming") val streaming: StreamingUnlock = StreamingUnlock(),
    @SerialName("unlockedCount") val unlockedCount: Int = 0,
    @SerialName("totalCount") val totalCount: Int = 6,
    @SerialName("error") val error: String = "",
)

@Serializable
data class SiteRouteItem(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("category") val category: String = "",
    @SerialName("host") val host: String = "",
    @SerialName("url") val url: String = "",
    @SerialName("expectedRoute") val expectedRoute: String = "",
    @SerialName("reachable") val reachable: Boolean = false,
    @SerialName("statusCode") val statusCode: Int = 0,
    @SerialName("latencyMs") val latencyMs: Double = 0.0,
    @SerialName("route") val route: RouteMatchInfo = RouteMatchInfo(),
    @SerialName("routeHealth") val routeHealth: String = "",
    @SerialName("routeNote") val routeNote: String = "",
    @SerialName("error") val error: String = "",
)

@Serializable
data class SiteConnectivityReport(
    @SerialName("generatedAt") val generatedAt: String = "",
    @SerialName("durationMs") val durationMs: Long = 0L,
    @SerialName("targetKind") val targetKind: String = "",
    @SerialName("targetId") val targetId: String = "",
    @SerialName("targetName") val targetName: String = "",
    @SerialName("proxyRunning") val proxyRunning: Boolean = false,
    @SerialName("proxyMode") val proxyMode: String = "",
    @SerialName("totalCount") val totalCount: Int = 0,
    @SerialName("reachableCount") val reachableCount: Int = 0,
    @SerialName("directCount") val directCount: Int = 0,
    @SerialName("proxyCount") val proxyCount: Int = 0,
    @SerialName("warnCount") val warnCount: Int = 0,
    @SerialName("items") val items: List<SiteRouteItem> = emptyList(),
    @SerialName("error") val error: String = "",
)

@Serializable
data class DiagnosticsProgressEvent(
    @SerialName("runId") val runId: String = "",
    @SerialName("stage") val stage: String = "",
    @SerialName("completed") val completed: Int = 0,
    @SerialName("total") val total: Int = 0,
    @SerialName("siteItem") val siteItem: SiteRouteItem? = null,
    @SerialName("message") val message: String = "",
)
