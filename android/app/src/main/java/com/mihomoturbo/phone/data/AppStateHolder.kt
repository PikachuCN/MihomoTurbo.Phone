package com.mihomoturbo.phone.data

import android.content.Intent
import com.mihomoturbo.phone.core.ClearLogsResult
import com.mihomoturbo.phone.core.CloseAllConnectionsResult
import com.mihomoturbo.phone.core.CloseConnectionResult
import com.mihomoturbo.phone.core.CoreEvent
import com.mihomoturbo.phone.core.CoreGateway
import com.mihomoturbo.phone.core.CoreRpcException
import com.mihomoturbo.phone.core.DeleteVPNResult
import com.mihomoturbo.phone.core.GeoDBStatus
import com.mihomoturbo.phone.core.GetLogsRequest
import com.mihomoturbo.phone.core.IdRequest
import com.mihomoturbo.phone.core.ImportGeoDBRequest
import com.mihomoturbo.phone.core.ImportSubTextRequest
import com.mihomoturbo.phone.core.ImportSubUrlRequest
import com.mihomoturbo.phone.core.ImportVPNOpenVPNRequest
import com.mihomoturbo.phone.core.ImportVPNWireGuardRequest
import com.mihomoturbo.phone.core.ImportVPNYamlRequest
import com.mihomoturbo.phone.core.MemoryStats
import com.mihomoturbo.phone.core.MobileAppearanceConfig
import com.mihomoturbo.phone.core.MobileConfig
import com.mihomoturbo.phone.core.OptimizeMemoryRequest
import com.mihomoturbo.phone.core.PreviewVPNYamlRequest
import com.mihomoturbo.phone.core.ProbeVPNRequest
import com.mihomoturbo.phone.core.PromoteVPNPushedRoutesRequest
import com.mihomoturbo.phone.core.PromoteVPNPushedRoutesResult
import com.mihomoturbo.phone.core.ProxyConnectionsSnapshot
import com.mihomoturbo.phone.core.ProxyDelayResult
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.ProxyLogEntry
import com.mihomoturbo.phone.core.ProxyRuntimeStatus
import com.mihomoturbo.phone.core.ProxyTrafficSample
import com.mihomoturbo.phone.core.RealSpeedRecord
import com.mihomoturbo.phone.core.ResetNetworkResult
import com.mihomoturbo.phone.core.ResetRealSpeedsRequest
import com.mihomoturbo.phone.core.ResetRealSpeedsResult
import com.mihomoturbo.phone.core.ResetVPNStateResult
import com.mihomoturbo.phone.core.RpcMethods
import com.mihomoturbo.phone.core.SelectProxyRequest
import com.mihomoturbo.phone.core.SetGroupStrategyRequest
import com.mihomoturbo.phone.core.SetGroupStrategyResult
import com.mihomoturbo.phone.core.SetModeRequest
import com.mihomoturbo.phone.core.SubscriptionListResult
import com.mihomoturbo.phone.core.SubscriptionMutationResult
import com.mihomoturbo.phone.core.SubscriptionSource
import com.mihomoturbo.phone.core.SubscriptionTemplateSummary
import com.mihomoturbo.phone.core.SyncVPNPushedRoutesResult
import com.mihomoturbo.phone.core.TestGroupDelayRequest
import com.mihomoturbo.phone.core.TestNodeDelayRequest
import com.mihomoturbo.phone.core.ToggleVPNRequest
import com.mihomoturbo.phone.core.VPNImportResult
import com.mihomoturbo.phone.core.VPNProbeResult
import com.mihomoturbo.phone.core.VPNProfileDetail
import com.mihomoturbo.phone.core.VPNProfileInput
import com.mihomoturbo.phone.core.VPNProfileSummary
import com.mihomoturbo.phone.core.VPNRuntimeInfo
import com.mihomoturbo.phone.core.VPNYAMLPreview
import com.mihomoturbo.phone.core.VaultKeyResult
import com.mihomoturbo.phone.core.call
import com.mihomoturbo.phone.ui.theme.GLASS_PRESET_CUSTOM
import com.mihomoturbo.phone.ui.theme.MAX_CARD_RADIUS_DP
import com.mihomoturbo.phone.ui.theme.MAX_GLASS_TRANSPARENCY
import com.mihomoturbo.phone.ui.theme.MAX_SCRIM_OPACITY
import com.mihomoturbo.phone.ui.theme.MIN_CARD_RADIUS_DP
import com.mihomoturbo.phone.ui.theme.MIN_GLASS_TRANSPARENCY
import com.mihomoturbo.phone.ui.theme.MIN_SCRIM_OPACITY
import com.mihomoturbo.phone.ui.theme.MihomoSkins
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * 一次性界面提示消息（用于 Snackbar / Toast 展示）。
 */
data class ToastMessage(
    val id: Long,
    val message: String,
    val isError: Boolean = false,
)

/**
 * 全应用单一不可变 UI 状态快照，供全部 4 个主页面、弹窗与系统服务共享订阅。
 */
data class AppUiState(
    val initialized: Boolean = false,
    val initializing: Boolean = false,
    val initError: String? = null,
    val usingKeystoreVault: Boolean = false,
    val vaultError: String? = null,
    val status: ProxyRuntimeStatus = ProxyRuntimeStatus(),
    val config: MobileConfig = MobileConfig(),
    val groups: List<ProxyGroupView> = emptyList(),
    val subscriptions: List<SubscriptionSource> = emptyList(),
    val subTemplates: List<SubscriptionTemplateSummary> = emptyList(),
    val totalNodeCount: Int = 0,
    val rawNodeCount: Int = 0,
    val dedupRemovedCount: Int = 0,
    val vpns: List<VPNProfileSummary> = emptyList(),
    val latestTraffic: ProxyTrafficSample = ProxyTrafficSample(),
    val trafficHistory: List<ProxyTrafficSample> = emptyList(),
    val connections: ProxyConnectionsSnapshot = ProxyConnectionsSnapshot(),
    val logs: List<ProxyLogEntry> = emptyList(),
    val geoStatus: GeoDBStatus = GeoDBStatus(),
    val testingGroup: String? = null,
    val testingNodes: Set<String> = emptySet(),
    val probingVpnIds: Set<String> = emptySet(),
    val syncingPushedVpnIds: Set<String> = emptySet(),
    val busyAction: String? = null,
    val toastEvent: ToastMessage? = null,
)

/**
 * 抽象 Android 前台 VPN 服务与快捷磁贴控制接口，便于在 JVM 单元测试中解耦系统组件。
 */
interface CoreServiceController {
    /** 检查系统 VPN 权限：需要授权时返回待拉起的 Intent，已授权返回 null。 */
    fun prepareVpnIntent(): Intent?

    /** 启动前台服务并拉起内嵌代理核心。 */
    fun startService()

    /** 停止前台服务与内嵌代理核心。 */
    fun stopService()

    /** 重建运行中的 TUN 接口或重载代理服务。 */
    fun reloadService()

    /** 同步状态至系统下拉快捷磁贴。 */
    fun syncTile()
}

/**
 * 应用级单一状态源，封装与内嵌 Go 核心的全部 44 个 JSON-RPC 交互与 5 类异步事件订阅。
 */
class AppStateHolder(
    private val gateway: CoreGateway,
    private val dataDirProvider: () -> String,
    private val bundledGeoPathProvider: () -> String,
    private val masterKeyProvider: suspend () -> VaultKeyResult,
    private val serviceController: CoreServiceController,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val callbackDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val appearanceCache: AppearanceSnapshotCache? = null,
) {

    private val _uiState = MutableStateFlow(createInitialUiState(appearanceCache))
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val initMutex = Mutex()
    private val toastSeq = AtomicLong(0L)
    private val appearanceMutationSeq = AtomicLong(0L)
    private var appearancePersistJob: Job? = null

    init {
        observeCoreEvents()
    }

    // =========================================================================
    // 初始化与全局刷新
    // =========================================================================

    /**
     * 异步触发内核初始化（幂等，重复调用不会重复加载）。
     */
    fun initialize() {
        scope.launch {
            ensureInitialized()
        }
    }

    /**
     * 挂起等待内核与本地存储初始化完成，返回是否初始化成功。
     */
    suspend fun ensureInitialized(): Boolean {
        if (_uiState.value.initialized) {
            return true
        }
        return initMutex.withLock {
            if (_uiState.value.initialized) {
                return@withLock true
            }
            _uiState.update { it.copy(initializing = true, initError = null) }

            val keyResult = runCatching { masterKeyProvider() }.getOrElse { err ->
                VaultKeyResult(masterKey = null, error = err.message ?: "获取 Keystore 主密钥失败")
            }
            val keyBytes = keyResult.masterKey
            val initResult = try {
                gateway.init(
                    dataDir = dataDirProvider(),
                    bundledGeoPath = bundledGeoPathProvider(),
                    vaultMasterKey = keyBytes,
                )
            } finally {
                keyBytes?.fill(0)
            }

            initResult.fold(
                onSuccess = { res ->
                    val mergedVaultError = res.vaultError.ifBlank { keyResult.error.orEmpty() }
                        .ifBlank { null }
                    val normalizedConfig = res.config.copy(
                        appearance = MihomoSkins.normalize(res.config.appearance),
                    )
                    var syncedConfig = normalizedConfig
                    _uiState.update { state ->
                        val effectiveConfig = if (appearanceMutationSeq.get() > 0L) {
                            normalizedConfig.copy(appearance = state.config.appearance)
                        } else {
                            normalizedConfig
                        }
                        syncedConfig = effectiveConfig
                        state.copy(
                            initialized = true,
                            initializing = false,
                            initError = null,
                            usingKeystoreVault = res.usingKeystoreVault,
                            vaultError = mergedVaultError,
                            status = res.status,
                            config = effectiveConfig,
                            geoStatus = res.geoStatus,
                            totalNodeCount = res.nodeCount,
                        )
                    }
                    appearanceCache?.save(syncedConfig.themeMode, syncedConfig.appearance)
                    refreshInitialSnapshotsLocked()
                    serviceController.syncTile()
                    true
                },
                onFailure = { err ->
                    val msg = err.message ?: "代理内核初始化失败"
                    _uiState.update {
                        it.copy(
                            initialized = false,
                            initializing = false,
                            initError = msg,
                        )
                    }
                    showToast(msg, isError = true)
                    false
                },
            )
        }
    }

    /**
     * 并行刷新所有业务域快照（策略组、订阅、VPN、流量历史、GeoIP、运行状态与配置）。
     */
    suspend fun refreshAll() {
        if (!ensureInitialized()) return
        coroutineScope {
            val statusDeferred = async { gateway.call<ProxyRuntimeStatus>(RpcMethods.GET_STATUS) }
            val configDeferred = async { gateway.call<MobileConfig>(RpcMethods.GET_CONFIG) }
            val groupsDeferred = async { gateway.call<List<ProxyGroupView>>(RpcMethods.LIST_GROUPS) }
            val subsDeferred = async { gateway.call<SubscriptionListResult>(RpcMethods.LIST_SUBSCRIPTIONS) }
            val vpnsDeferred = async { gateway.call<List<VPNProfileSummary>>(RpcMethods.LIST_VPNS) }
            val trafficDeferred = async { gateway.call<List<ProxyTrafficSample>>(RpcMethods.GET_TRAFFIC_HISTORY) }
            val geoDeferred = async { gateway.call<GeoDBStatus>(RpcMethods.GET_GEO_STATUS) }

            val status = statusDeferred.await().getOrNull()
            val config = configDeferred.await().getOrNull()
            val groups = groupsDeferred.await().getOrNull()
            val subs = subsDeferred.await().getOrNull()
            val vpns = vpnsDeferred.await().getOrNull()
            val history = trafficDeferred.await().getOrNull()
            val geo = geoDeferred.await().getOrNull()

            val normalizedConfig = config?.copy(
                appearance = MihomoSkins.normalize(config.appearance),
            )
            var syncedConfig: MobileConfig? = null
            _uiState.update { state ->
                val effectiveConfig = if (normalizedConfig != null) {
                    val merged = if (appearanceMutationSeq.get() > 0L && appearancePersistJob?.isActive == true) {
                        normalizedConfig.copy(appearance = state.config.appearance)
                    } else {
                        normalizedConfig
                    }
                    syncedConfig = merged
                    merged
                } else {
                    state.config
                }
                state.copy(
                    status = status ?: state.status,
                    config = effectiveConfig,
                    groups = groups ?: state.groups,
                    subscriptions = subs?.subscriptions ?: state.subscriptions,
                    subTemplates = subs?.templates ?: state.subTemplates,
                    totalNodeCount = subs?.nodeCount ?: state.totalNodeCount,
                    rawNodeCount = subs?.rawNodeCount ?: state.rawNodeCount,
                    dedupRemovedCount = subs?.dedupRemovedCount ?: state.dedupRemovedCount,
                    vpns = vpns ?: state.vpns,
                    trafficHistory = history?.takeLast(MAX_TRAFFIC_HISTORY) ?: state.trafficHistory,
                    latestTraffic = history?.lastOrNull() ?: state.latestTraffic,
                    geoStatus = geo ?: state.geoStatus,
                )
            }
            syncedConfig?.let { appearanceCache?.save(it.themeMode, it.appearance) }
        }
        serviceController.syncTile()
    }

    private suspend fun refreshInitialSnapshotsLocked() {
        coroutineScope {
            val groupsDeferred = async { gateway.call<List<ProxyGroupView>>(RpcMethods.LIST_GROUPS) }
            val subsDeferred = async { gateway.call<SubscriptionListResult>(RpcMethods.LIST_SUBSCRIPTIONS) }
            val vpnsDeferred = async { gateway.call<List<VPNProfileSummary>>(RpcMethods.LIST_VPNS) }
            val trafficDeferred = async { gateway.call<List<ProxyTrafficSample>>(RpcMethods.GET_TRAFFIC_HISTORY) }
            val logsDeferred = async {
                gateway.call<GetLogsRequest, List<ProxyLogEntry>>(RpcMethods.GET_LOGS, GetLogsRequest(200))
            }

            val groups = groupsDeferred.await().getOrNull()
            val subs = subsDeferred.await().getOrNull()
            val vpns = vpnsDeferred.await().getOrNull()
            val history = trafficDeferred.await().getOrNull()
            val logs = logsDeferred.await().getOrNull()

            _uiState.update { state ->
                state.copy(
                    groups = groups ?: state.groups,
                    subscriptions = subs?.subscriptions ?: state.subscriptions,
                    subTemplates = subs?.templates ?: state.subTemplates,
                    totalNodeCount = subs?.nodeCount ?: state.totalNodeCount,
                    rawNodeCount = subs?.rawNodeCount ?: state.rawNodeCount,
                    dedupRemovedCount = subs?.dedupRemovedCount ?: state.dedupRemovedCount,
                    vpns = vpns ?: state.vpns,
                    trafficHistory = history?.takeLast(MAX_TRAFFIC_HISTORY) ?: state.trafficHistory,
                    latestTraffic = history?.lastOrNull() ?: state.latestTraffic,
                    logs = logs?.takeLast(MAX_LOG_ENTRIES) ?: state.logs,
                )
            }
        }
    }

    fun showToast(message: String, isError: Boolean = false) {
        val text = message.trim()
        if (text.isEmpty()) return
        val toast = ToastMessage(
            id = toastSeq.incrementAndGet(),
            message = text,
            isError = isError,
        )
        _uiState.update { it.copy(toastEvent = toast) }
    }

    fun dismissToast(id: Long? = null) {
        _uiState.update { state ->
            val current = state.toastEvent
            if (current != null && (id == null || current.id == id)) {
                state.copy(toastEvent = null)
            } else {
                state
            }
        }
    }

    // =========================================================================
    // 代理启停与核心控制（供首页 ProxyScreen 及 MihomoVpnService 调用）
    // =========================================================================

    /**
     * 启动代理服务；当开启 TUN 模式且尚未获得系统 VPN 授权时，通过 [onNeedVpnPermission] 回调引导授权。
     */
    fun startProxy(onNeedVpnPermission: ((Intent) -> Unit)? = null) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            val state = _uiState.value
            if (state.status.running || state.status.starting) {
                return@launch
            }
            if (state.config.tunEnabled) {
                val prepareIntent = serviceController.prepareVpnIntent()
                if (prepareIntent != null) {
                    if (onNeedVpnPermission != null) {
                        withContext(callbackDispatcher) {
                            onNeedVpnPermission(prepareIntent)
                        }
                    } else {
                        showToast("请先授予系统 VPN 权限以启用虚拟网卡接管", isError = true)
                    }
                    return@launch
                }
            }
            _uiState.update {
                it.copy(
                    status = it.status.copy(starting = true, lastError = ""),
                    busyAction = "正在启动代理内核",
                )
            }
            serviceController.syncTile()
            serviceController.startService()
        }
    }

    /**
     * 停止代理服务并断开 TUN。
     */
    fun stopProxy() {
        scope.launch {
            _uiState.update { it.copy(busyAction = "正在停止代理内核") }
            serviceController.stopService()
        }
    }

    /**
     * 切换代理启停状态。
     */
    fun toggleProxy(onNeedVpnPermission: ((Intent) -> Unit)? = null) {
        val status = _uiState.value.status
        if (status.running || status.starting) {
            stopProxy()
        } else {
            startProxy(onNeedVpnPermission)
        }
    }

    /**
     * 处理系统 VPN 权限授权结果。
     */
    fun onVpnPermissionResult(granted: Boolean, isReload: Boolean = false) {
        if (!granted) {
            _uiState.update {
                it.copy(
                    status = it.status.copy(starting = false),
                    busyAction = null,
                )
            }
            showToast("未授予系统 VPN 权限，无法开启虚拟网卡接管", isError = true)
            serviceController.syncTile()
            return
        }
        if (isReload) {
            _uiState.update { it.copy(busyAction = "正在重建虚拟网卡") }
            serviceController.reloadService()
        } else {
            _uiState.update {
                it.copy(
                    status = it.status.copy(starting = true, lastError = ""),
                    busyAction = "正在启动代理内核",
                )
            }
            serviceController.syncTile()
            serviceController.startService()
        }
    }

    /**
     * 由 [com.mihomoturbo.phone.service.MihomoVpnService] 在建立 TUN（或纯代理 tunFd=0）后调用。
     */
    suspend fun startCoreFromService(tunFd: Int): Result<ProxyRuntimeStatus> {
        if (!ensureInitialized()) {
            val err = CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化")
            return Result.failure(err)
        }
        _uiState.update {
            it.copy(
                status = it.status.copy(starting = true, lastError = ""),
                busyAction = "正在启动代理内核",
            )
        }
        val result = gateway.startCore(tunFd)
        result.fold(
            onSuccess = { status ->
                _uiState.update { it.copy(status = status, busyAction = null) }
                refreshGroupsInternal()
                refreshVpnsInternal()
                serviceController.syncTile()
            },
            onFailure = { err ->
                val msg = err.message ?: "启动代理内核失败"
                _uiState.update {
                    it.copy(
                        status = it.status.copy(
                            running = false,
                            starting = false,
                            tunActive = false,
                            lastError = msg,
                        ),
                        busyAction = null,
                    )
                }
                showToast(msg, isError = true)
                serviceController.syncTile()
            },
        )
        return result
    }

    /**
     * 由 [com.mihomoturbo.phone.service.MihomoVpnService] 停止服务或系统撤销 VPN 权限时调用。
     */
    suspend fun stopCoreFromService(): Result<ProxyRuntimeStatus> {
        if (!_uiState.value.initialized) {
            _uiState.update {
                it.copy(
                    status = it.status.copy(running = false, starting = false, tunActive = false),
                    latestTraffic = ProxyTrafficSample(),
                    connections = ProxyConnectionsSnapshot(),
                    busyAction = null,
                )
            }
            serviceController.syncTile()
            return Result.success(_uiState.value.status)
        }
        val result = gateway.stopCore()
        result.fold(
            onSuccess = { status ->
                _uiState.update {
                    it.copy(
                        status = status,
                        latestTraffic = ProxyTrafficSample(),
                        connections = ProxyConnectionsSnapshot(),
                        busyAction = null,
                    )
                }
                refreshGroupsInternal()
                refreshVpnsInternal()
                serviceController.syncTile()
            },
            onFailure = { err ->
                val msg = err.message ?: "停止代理内核失败"
                _uiState.update {
                    it.copy(
                        status = it.status.copy(running = false, starting = false, tunActive = false),
                        busyAction = null,
                    )
                }
                showToast(msg, isError = true)
                serviceController.syncTile()
            },
        )
        return result
    }

    /**
     * 供前台服务上报系统层异常（如建立 TUN 失败）。
     */
    fun notifyServiceError(message: String) {
        _uiState.update {
            it.copy(
                status = it.status.copy(
                    running = false,
                    starting = false,
                    tunActive = false,
                    lastError = message,
                ),
                busyAction = null,
            )
        }
        showToast(message, isError = true)
        serviceController.syncTile()
    }

    /**
     * 切换分流模式："rule"（规则）、"global"（全局）、"direct"（直连）。
     */
    fun setMode(mode: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<SetModeRequest, ProxyRuntimeStatus>(
                RpcMethods.SET_MODE,
                SetModeRequest(mode = mode),
            ).fold(
                onSuccess = { status ->
                    _uiState.update { state ->
                        state.copy(
                            status = status,
                            config = state.config.copy(mode = status.mode),
                        )
                    }
                    serviceController.syncTile()
                },
                onFailure = { err ->
                    showToast(err.message ?: "切换代理模式失败", isError = true)
                },
            )
        }
    }

    /**
     * 手动切换指定策略组的当前出站节点（严格纯手动 select）。
     */
    fun selectProxy(group: String, proxy: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<SelectProxyRequest, ProxyRuntimeStatus>(
                RpcMethods.SELECT_PROXY,
                SelectProxyRequest(group = group, proxy = proxy),
            ).fold(
                onSuccess = { status ->
                    _uiState.update { state ->
                        val updatedSelected = state.config.selectedNodes.toMutableMap().apply {
                            put(group, proxy)
                        }
                        val updatedGroups = state.groups.map { g ->
                            if (g.name == group) {
                                g.copy(
                                    now = proxy,
                                    items = g.items.map { item ->
                                        item.copy(selected = item.name == proxy)
                                    },
                                )
                            } else {
                                g
                            }
                        }
                        state.copy(
                            status = status,
                            config = state.config.copy(selectedNodes = updatedSelected),
                            groups = updatedGroups,
                        )
                    }
                    serviceController.syncTile()
                },
                onFailure = { err ->
                    showToast(err.message ?: "切换节点失败", isError = true)
                },
            )
        }
    }

    /**
     * 对单个节点执行 HTTP URL-test 延迟测量。
     */
    fun testNodeDelay(name: String, url: String = "", timeoutMs: Int = 5000) {
        if (name.isBlank()) return
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(testingNodes = it.testingNodes + name) }
            try {
                gateway.call<TestNodeDelayRequest, ProxyDelayResult>(
                    RpcMethods.TEST_NODE_DELAY,
                    TestNodeDelayRequest(name = name, url = url, timeoutMs = timeoutMs),
                ).fold(
                    onSuccess = { res ->
                        if (res.delayMs != 0) {
                            applyDelayResults(listOf(res))
                        } else if (res.error.isNotBlank()) {
                            showToast(res.error, isError = true)
                        }
                    },
                    onFailure = { err ->
                        showToast(err.message ?: "测量节点延迟失败", isError = true)
                    },
                )
            } finally {
                _uiState.update { it.copy(testingNodes = it.testingNodes - name) }
            }
        }
    }

    /**
     * 对指定策略组内全部叶子节点执行并发延迟测量。
     */
    fun testGroupDelay(group: String, url: String = "", timeoutMs: Int = 5000) {
        if (group.isBlank()) return
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!_uiState.value.status.running) {
                showToast("请先启动代理内核后再执行延迟测速", isError = true)
                return@launch
            }
            _uiState.update { it.copy(testingGroup = group) }
            try {
                gateway.call<TestGroupDelayRequest, List<ProxyDelayResult>>(
                    RpcMethods.TEST_GROUP_DELAY,
                    TestGroupDelayRequest(group = group, url = url, timeoutMs = timeoutMs),
                ).fold(
                    onSuccess = { results ->
                        applyDelayResults(results)
                        val aliveCount = results.count { it.alive }
                        showToast("测速完成：$aliveCount/${results.size} 个节点可用")
                    },
                    onFailure = { err ->
                        showToast(err.message ?: "策略组延迟测速失败", isError = true)
                    },
                )
            } finally {
                _uiState.update {
                    if (it.testingGroup == group) it.copy(testingGroup = null) else it
                }
            }
        }
    }

    /**
     * 刷新策略组与节点视图。
     */
    fun refreshGroups() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            refreshGroupsInternal()
        }
    }

    /**
     * 立即触发低内存优化与 Go GC 内存释放。
     */
    fun optimizeMemory(reason: String = "manual") {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<OptimizeMemoryRequest, MemoryStats>(
                RpcMethods.OPTIMIZE_MEMORY,
                OptimizeMemoryRequest(reason = reason),
            ).fold(
                onSuccess = { stats ->
                    _uiState.update { state ->
                        val nextTraffic = state.latestTraffic.copy(
                            memoryRssBytes = if (stats.processRssBytes > 0L) stats.processRssBytes else state.latestTraffic.memoryRssBytes,
                            memoryGoBytes = if (stats.goRuntimeBytes > 0L) stats.goRuntimeBytes else state.latestTraffic.memoryGoBytes,
                            memoryPssBytes = if (stats.processPssBytes > 0L) stats.processPssBytes else state.latestTraffic.memoryPssBytes,
                        )
                        state.copy(
                            status = state.status.copy(memoryStats = stats),
                            latestTraffic = nextTraffic,
                        )
                    }
                    val freedMb = stats.freedBytesEstimate / (1024.0 * 1024.0)
                    val tip = if (freedMb >= 0.1) {
                        "内存已释放（约 ${String.format(java.util.Locale.US, "%.1f", freedMb)} MB）"
                    } else {
                        "已完成内存整理"
                    }
                    showToast(tip)
                },
                onFailure = { err ->
                    showToast(err.message ?: "释放内存失败", isError = true)
                },
            )
        }
    }

    /**
     * 网络切换时清理陈旧连接并重置 DNS 缓存。
     */
    fun resetNetwork() {
        scope.launch {
            if (!_uiState.value.initialized || !_uiState.value.status.running) return@launch
            gateway.call<ResetNetworkResult>(RpcMethods.RESET_NETWORK)
        }
    }

    // =========================================================================
    // 系统设置与配置更新（供 SettingsScreen / PerAppProxyScreen 调用）
    // =========================================================================

    fun setThemeMode(themeMode: String) {
        val normalized = normalizeThemeMode(themeMode)
        if (_uiState.value.initialized) {
            _uiState.update { state ->
                val updated = state.config.copy(themeMode = normalized)
                appearanceCache?.save(updated.themeMode, updated.appearance)
                state.copy(config = updated)
            }
        }
        saveConfig(transform = { it.copy(themeMode = normalized) })
    }

    /**
     * 切换内置皮肤：套用目标皮肤默认光学预设；切换至非默认皮肤且当前为纯色时自动升至液态玻璃。
     */
    fun selectSkin(skinId: String) {
        mutateAppearance(commitImmediately = true) { current ->
            MihomoSkins.applySkinSelection(current, skinId)
        }
    }

    /**
     * 切换表面材质（"glass" / "mica" / "solid"）。
     */
    fun setSurfaceMaterial(material: String) {
        mutateAppearance(commitImmediately = true) { current ->
            MihomoSkins.normalize(current.copy(surfaceMaterial = material))
        }
    }

    /**
     * 应用内置光学预设（"clear" / "balanced" / "frosted"）。
     */
    fun applyGlassPreset(presetId: String) {
        mutateAppearance(commitImmediately = true) { current ->
            MihomoSkins.applyGlassPreset(current, presetId)
        }
    }

    /**
     * 实时微调遮罩强度、卡片通透度与卡片圆角：
     * 乐观立即更新内存 StateFlow，拖动中按 220ms 防抖落盘，松手（commitImmediately = true）立即落盘。
     */
    fun updateAppearanceTuning(
        scrimOpacity: Int? = null,
        glassTransparency: Int? = null,
        cardRadiusDp: Int? = null,
        commitImmediately: Boolean = false,
    ) {
        mutateAppearance(commitImmediately = commitImmediately) { current ->
            val norm = MihomoSkins.normalize(current)
            val nextScrim = scrimOpacity?.coerceIn(MIN_SCRIM_OPACITY, MAX_SCRIM_OPACITY) ?: norm.scrimOpacity
            val nextTransparency = glassTransparency?.coerceIn(
                MIN_GLASS_TRANSPARENCY,
                MAX_GLASS_TRANSPARENCY,
            ) ?: norm.glassTransparency
            val nextRadius = cardRadiusDp?.coerceIn(MIN_CARD_RADIUS_DP, MAX_CARD_RADIUS_DP) ?: norm.cardRadiusDp
            val opticalChanged = (scrimOpacity != null && nextScrim != norm.scrimOpacity) ||
                (glassTransparency != null && nextTransparency != norm.glassTransparency)
            val nextPreset = if (opticalChanged) GLASS_PRESET_CUSTOM else norm.glassPreset
            norm.copy(
                glassPreset = nextPreset,
                scrimOpacity = nextScrim,
                glassTransparency = nextTransparency,
                cardRadiusDp = nextRadius,
            )
        }
    }

    /**
     * 一键恢复默认外观配置并提示用户。
     */
    fun resetAppearance() {
        mutateAppearance(commitImmediately = true) { MobileAppearanceConfig() }
        showToast("已恢复默认外观")
    }

    private fun mutateAppearance(
        commitImmediately: Boolean,
        transform: (MobileAppearanceConfig) -> MobileAppearanceConfig,
    ) {
        var desiredAppearance = MobileAppearanceConfig()
        var currentThemeMode = "system"
        _uiState.update { state ->
            val nextAppearance = MihomoSkins.normalize(transform(state.config.appearance))
            desiredAppearance = nextAppearance
            currentThemeMode = state.config.themeMode
            state.copy(config = state.config.copy(appearance = nextAppearance))
        }
        appearanceCache?.save(currentThemeMode, desiredAppearance)

        val seq = appearanceMutationSeq.incrementAndGet()
        appearancePersistJob?.cancel()
        appearancePersistJob = scope.launch {
            if (!commitImmediately) {
                delay(APPEARANCE_DEBOUNCE_MS)
            }
            if (appearanceMutationSeq.get() != seq) return@launch
            if (!ensureInitialized()) return@launch
            if (appearanceMutationSeq.get() != seq) return@launch

            val snapshotConfig = _uiState.value.config.copy(appearance = desiredAppearance)
            gateway.call<MobileConfig, MobileConfig>(RpcMethods.SAVE_CONFIG, snapshotConfig).fold(
                onSuccess = { saved ->
                    val savedAppearance = MihomoSkins.normalize(saved.appearance)
                    if (appearanceMutationSeq.get() == seq) {
                        var latestTheme = saved.themeMode
                        _uiState.update { state ->
                            latestTheme = state.config.themeMode
                            state.copy(config = state.config.copy(appearance = savedAppearance))
                        }
                        appearanceCache?.save(latestTheme, savedAppearance)
                    }
                },
                onFailure = { err ->
                    if (appearanceMutationSeq.get() == seq) {
                        showToast(err.message ?: "保存外观配置失败", isError = true)
                    }
                },
            )
        }
    }

    fun setTunEnabled(enabled: Boolean, onNeedVpnPermission: ((Intent) -> Unit)? = null) {
        saveConfig(
            transform = { it.copy(tunEnabled = enabled) },
            onNeedVpnPermission = onNeedVpnPermission,
        )
    }

    fun setPerAppConfig(mode: String, packages: List<String>) {
        saveConfig(
            transform = {
                it.copy(
                    perAppMode = mode,
                    perAppPackages = packages.distinct(),
                )
            },
        )
    }

    fun setAllowLan(allowLan: Boolean) {
        saveConfig(transform = { it.copy(allowLan = allowLan) })
    }

    fun setBypassLan(bypassLan: Boolean) {
        saveConfig(transform = { it.copy(bypassLan = bypassLan) })
    }

    fun setIPv6(ipv6: Boolean) {
        saveConfig(transform = { it.copy(ipv6 = ipv6) })
    }

    fun setMixedPort(port: Int) {
        saveConfig(transform = { it.copy(mixedPort = port) })
    }

    fun setLogLevel(logLevel: String) {
        saveConfig(transform = { it.copy(logLevel = logLevel) })
    }

    fun setRecordRealSpeedPeak(enabled: Boolean) {
        saveConfig(transform = { it.copy(recordRealSpeedPeak = enabled) })
    }

    fun setLowMemoryMode(enabled: Boolean, memoryLimitMb: Int? = null) {
        saveConfig(
            transform = {
                it.copy(
                    lowMemoryMode = enabled,
                    memoryLimitMb = memoryLimitMb ?: it.memoryLimitMb,
                )
            },
        )
    }

    /**
     * 原子保存移动端配置；当 TUN/分应用/IPv6 在运行期间变更时自动触发 VpnService 重建。
     */
    fun saveConfig(
        transform: (MobileConfig) -> MobileConfig,
        onNeedVpnPermission: ((Intent) -> Unit)? = null,
    ) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            val seqBeforeSave = appearanceMutationSeq.get()
            val prev = _uiState.value.config
            val next = transform(prev)
            val isRunning = _uiState.value.status.running
            val appearanceOnly = isAppearanceOnlyChange(prev, next)

            val switchingTunOnWhileRunning = isRunning && !prev.tunEnabled && next.tunEnabled
            if (switchingTunOnWhileRunning) {
                val prepareIntent = serviceController.prepareVpnIntent()
                if (prepareIntent != null) {
                    // 先持久化期望配置，待系统 VPN 权限授予后由 onVpnPermissionResult(..., isReload = true) 重建 TUN
                    gateway.call<MobileConfig, MobileConfig>(RpcMethods.SAVE_CONFIG, next)
                        .onSuccess { saved ->
                            val normalizedSaved = saved.copy(
                                appearance = MihomoSkins.normalize(saved.appearance),
                            )
                            _uiState.update { state ->
                                val merged = if (appearanceMutationSeq.get() != seqBeforeSave) {
                                    normalizedSaved.copy(appearance = state.config.appearance)
                                } else {
                                    normalizedSaved
                                }
                                state.copy(config = merged)
                            }
                            val currentCfg = _uiState.value.config
                            appearanceCache?.save(currentCfg.themeMode, currentCfg.appearance)
                        }
                    if (onNeedVpnPermission != null) {
                        withContext(callbackDispatcher) {
                            onNeedVpnPermission(prepareIntent)
                        }
                    } else {
                        showToast("请先授予系统 VPN 权限以启用虚拟网卡接管", isError = true)
                    }
                    return@launch
                }
            }

            gateway.call<MobileConfig, MobileConfig>(RpcMethods.SAVE_CONFIG, next).fold(
                onSuccess = { saved ->
                    val normalizedSaved = saved.copy(
                        appearance = MihomoSkins.normalize(saved.appearance),
                    )
                    var appliedConfig = normalizedSaved
                    _uiState.update { state ->
                        val merged = if (appearanceMutationSeq.get() != seqBeforeSave) {
                            normalizedSaved.copy(appearance = state.config.appearance)
                        } else {
                            normalizedSaved
                        }
                        appliedConfig = merged
                        state.copy(config = merged)
                    }
                    appearanceCache?.save(appliedConfig.themeMode, appliedConfig.appearance)

                    if (!appearanceOnly && !isAppearanceOnlyChange(prev, normalizedSaved)) {
                        val needsTunRebuild = isRunning && (
                            prev.tunEnabled != normalizedSaved.tunEnabled ||
                                prev.perAppMode != normalizedSaved.perAppMode ||
                                prev.perAppPackages != normalizedSaved.perAppPackages ||
                                (normalizedSaved.tunEnabled && prev.ipv6 != normalizedSaved.ipv6)
                            )
                        if (needsTunRebuild) {
                            serviceController.reloadService()
                        } else if (isRunning) {
                            gateway.call<ProxyRuntimeStatus>(RpcMethods.GET_STATUS).onSuccess { st ->
                                _uiState.update { it.copy(status = st) }
                            }
                        }
                        serviceController.syncTile()
                    }
                },
                onFailure = { err ->
                    showToast(err.message ?: "保存配置失败", isError = true)
                },
            )
        }
    }

    /**
     * 清除单个节点（传入 nodeId）或全部节点（nodeId 为空）的历史实测网速峰值记录。
     */
    fun resetRealSpeeds(nodeId: String = "") {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<ResetRealSpeedsRequest, ResetRealSpeedsResult>(
                RpcMethods.RESET_REAL_SPEEDS,
                ResetRealSpeedsRequest(nodeId = nodeId),
            ).fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updatedGroups = state.groups.map { group ->
                            group.copy(
                                items = group.items.map { item ->
                                    if (nodeId.isBlank() || item.nodeId == nodeId) {
                                        item.copy(
                                            realPeakDownloadMbps = 0.0,
                                            realPeakUploadMbps = 0.0,
                                            realPeakAt = "",
                                        )
                                    } else {
                                        item
                                    }
                                },
                            )
                        }
                        state.copy(groups = updatedGroups)
                    }
                    showToast(if (nodeId.isBlank()) "已清空全部实测峰值记录" else "已重置节点实测峰值")
                },
                onFailure = { err ->
                    showToast(err.message ?: "重置实测峰值失败", isError = true)
                },
            )
        }
    }

    // =========================================================================
    // 订阅管理（供 SubscriptionsScreen / QrScannerScreen 调用）
    // =========================================================================

    fun refreshSubscriptionsState() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            refreshSubscriptionsInternal()
        }
    }

    fun importSubscriptionUrl(
        url: String,
        name: String = "",
        userAgent: String = "",
        onResult: ((Result<SubscriptionMutationResult>) -> Unit)? = null,
    ) {
        scope.launch {
            if (!ensureInitialized()) {
                val fail = Result.failure<SubscriptionMutationResult>(
                    CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"),
                )
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            _uiState.update { it.copy(busyAction = "正在拉取订阅链接") }
            val result = gateway.call<ImportSubUrlRequest, SubscriptionMutationResult>(
                RpcMethods.IMPORT_SUB_URL,
                ImportSubUrlRequest(name = name, url = url, userAgent = userAgent),
            )
            _uiState.update { it.copy(busyAction = null) }
            result.fold(
                onSuccess = { res ->
                    applySubscriptionMutation(res)
                    refreshGroupsInternal()
                    val subName = res.subscription?.name?.ifBlank { "订阅" } ?: "订阅"
                    showToast("已导入「$subName」（共 ${res.nodeCount} 个有效节点）")
                },
                onFailure = { err ->
                    showToast(err.message ?: "导入订阅链接失败", isError = true)
                },
            )
            onResult?.let { cb -> withContext(callbackDispatcher) { cb(result) } }
        }
    }

    fun importSubscriptionText(
        content: String,
        name: String = "",
        onResult: ((Result<SubscriptionMutationResult>) -> Unit)? = null,
    ) {
        scope.launch {
            if (!ensureInitialized()) {
                val fail = Result.failure<SubscriptionMutationResult>(
                    CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"),
                )
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            _uiState.update { it.copy(busyAction = "正在解析订阅内容") }
            val result = gateway.call<ImportSubTextRequest, SubscriptionMutationResult>(
                RpcMethods.IMPORT_SUB_TEXT,
                ImportSubTextRequest(name = name, content = content),
            )
            _uiState.update { it.copy(busyAction = null) }
            result.fold(
                onSuccess = { res ->
                    applySubscriptionMutation(res)
                    refreshGroupsInternal()
                    val subName = res.subscription?.name?.ifBlank { "文本订阅" } ?: "文本订阅"
                    showToast("已导入「$subName」（共 ${res.nodeCount} 个有效节点）")
                },
                onFailure = { err ->
                    showToast(err.message ?: "导入订阅文本失败", isError = true)
                },
            )
            onResult?.let { cb -> withContext(callbackDispatcher) { cb(result) } }
        }
    }

    fun refreshSubscription(id: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(busyAction = "正在刷新订阅") }
            gateway.call<IdRequest, SubscriptionMutationResult>(
                RpcMethods.REFRESH_SUB,
                IdRequest(id = id),
            ).fold(
                onSuccess = { res ->
                    _uiState.update { it.copy(busyAction = null) }
                    applySubscriptionMutation(res)
                    refreshGroupsInternal()
                    val warn = res.warnings.firstOrNull()
                    if (!warn.isNullOrBlank()) {
                        showToast(warn)
                    } else {
                        showToast("订阅已更新（当前共 ${res.nodeCount} 个有效节点）")
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(busyAction = null) }
                    refreshSubscriptionsInternal()
                    showToast(err.message ?: "刷新订阅失败", isError = true)
                },
            )
        }
    }

    fun refreshAllSubscriptions() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(busyAction = "正在刷新全部订阅") }
            gateway.call<SubscriptionMutationResult>(RpcMethods.REFRESH_ALL_SUBS).fold(
                onSuccess = { res ->
                    _uiState.update { it.copy(busyAction = null) }
                    applySubscriptionMutation(res)
                    refreshGroupsInternal()
                    val warn = res.warnings.firstOrNull()
                    if (!warn.isNullOrBlank()) {
                        showToast(warn)
                    } else {
                        showToast("全部订阅已刷新（共 ${res.nodeCount} 个有效节点）")
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(busyAction = null) }
                    refreshSubscriptionsInternal()
                    showToast(err.message ?: "刷新全部订阅失败", isError = true)
                },
            )
        }
    }

    fun deleteSubscription(id: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(busyAction = "正在删除订阅") }
            gateway.call<IdRequest, SubscriptionMutationResult>(
                RpcMethods.DELETE_SUB,
                IdRequest(id = id),
            ).fold(
                onSuccess = { res ->
                    _uiState.update { it.copy(busyAction = null) }
                    applySubscriptionMutation(res)
                    refreshGroupsInternal()
                    gateway.call<MobileConfig>(RpcMethods.GET_CONFIG).onSuccess { cfg ->
                        _uiState.update { it.copy(config = cfg) }
                    }
                    val warn = res.warnings.firstOrNull()
                    showToast(warn?.ifBlank { "已删除订阅源" } ?: "已删除订阅源")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(busyAction = null) }
                    showToast(err.message ?: "删除订阅失败", isError = true)
                },
            )
        }
    }

    /**
     * 切换策略组生成策略："smart"（纯手动智能地区分组）或 "subscription"（保留订阅原分组）。
     */
    fun setGroupStrategy(strategy: String, templateSourceId: String = "") {
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(busyAction = "正在切换分组策略") }
            gateway.call<SetGroupStrategyRequest, SetGroupStrategyResult>(
                RpcMethods.SET_GROUP_STRATEGY,
                SetGroupStrategyRequest(strategy = strategy, templateSourceId = templateSourceId),
            ).fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            config = res.config,
                            status = res.status,
                            busyAction = null,
                        )
                    }
                    refreshGroupsInternal()
                    serviceController.syncTile()
                    val label = if (res.config.groupStrategy == "subscription") "订阅原始分组" else "智能手动分组"
                    showToast("已切换至$label")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(busyAction = null) }
                    showToast(err.message ?: "切换分组策略失败", isError = true)
                },
            )
        }
    }

    // =========================================================================
    // 完整 8 协议 VPN 中心（供 VpnCenterScreen / VpnEditorSheet 调用）
    // =========================================================================

    fun refreshVpns() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            refreshVpnsInternal()
        }
    }

    suspend fun getVpnDetail(id: String): Result<VPNProfileDetail> {
        if (!ensureInitialized()) {
            return Result.failure(CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"))
        }
        return gateway.call<IdRequest, VPNProfileDetail>(RpcMethods.GET_VPN_DETAIL, IdRequest(id = id))
    }

    suspend fun saveVpn(input: VPNProfileInput): Result<VPNProfileDetail> {
        if (!ensureInitialized()) {
            return Result.failure(CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"))
        }
        val result = gateway.call<VPNProfileInput, VPNProfileDetail>(RpcMethods.SAVE_VPN, input)
        result.fold(
            onSuccess = { detail ->
                refreshVpnsInternal()
                refreshGroupsInternal()
                showToast("已保存 VPN 隧道「${detail.profile.name}」")
            },
            onFailure = { err ->
                showToast(err.message ?: "保存 VPN 配置失败", isError = true)
            },
        )
        return result
    }

    fun toggleVpn(id: String, enabled: Boolean) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<ToggleVPNRequest, VPNProfileSummary>(
                RpcMethods.TOGGLE_VPN,
                ToggleVPNRequest(id = id, enabled = enabled),
            ).fold(
                onSuccess = { updated ->
                    _uiState.update { state ->
                        val nextList = state.vpns.map { if (it.id == updated.id) updated else it }
                        state.copy(vpns = nextList)
                    }
                    refreshGroupsInternal()
                    val actionText = if (enabled) "已启用" else "已停用"
                    showToast("$actionText「${updated.name}」")
                },
                onFailure = { err ->
                    showToast(err.message ?: "切换 VPN 开关失败", isError = true)
                },
            )
        }
    }

    fun deleteVpn(id: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<IdRequest, DeleteVPNResult>(
                RpcMethods.DELETE_VPN,
                IdRequest(id = id),
            ).fold(
                onSuccess = {
                    _uiState.update { state ->
                        state.copy(vpns = state.vpns.filterNot { it.id == id })
                    }
                    refreshGroupsInternal()
                    showToast("已删除 VPN 隧道")
                },
                onFailure = { err ->
                    showToast(err.message ?: "删除 VPN 隧道失败", isError = true)
                },
            )
        }
    }

    fun probeVpn(
        id: String,
        mode: String = "",
        target: String = "",
        timeoutMs: Int = 0,
        onResult: ((Result<VPNProbeResult>) -> Unit)? = null,
    ) {
        scope.launch {
            if (!ensureInitialized()) {
                val fail = Result.failure<VPNProbeResult>(
                    CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"),
                )
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            _uiState.update { it.copy(probingVpnIds = it.probingVpnIds + id) }
            val result = try {
                gateway.call<ProbeVPNRequest, VPNProbeResult>(
                    RpcMethods.PROBE_VPN,
                    ProbeVPNRequest(id = id, mode = mode, target = target, timeoutMs = timeoutMs),
                )
            } finally {
                _uiState.update { it.copy(probingVpnIds = it.probingVpnIds - id) }
            }
            result.fold(
                onSuccess = { res ->
                    refreshVpnsInternal()
                    val msg = if (res.ok) {
                        when {
                            res.mode.equals("wake", ignoreCase = true) ->
                                res.message.ifBlank { "组网隧道已唤醒并就绪" }
                            res.rttMs > 0 ->
                                "连通性探活成功（${res.rttMs} ms）"
                            else ->
                                res.message.ifBlank { "隧道探活成功" }
                        }
                    } else {
                        res.error.ifBlank { res.message.ifBlank { "隧道探活未通过" } }
                    }
                    showToast(msg, isError = !res.ok)
                },
                onFailure = { err ->
                    showToast(err.message ?: "VPN 探活失败", isError = true)
                },
            )
            onResult?.let { cb -> withContext(callbackDispatcher) { cb(result) } }
        }
    }

    /**
     * 主动连接 OpenVPN 服务端执行一次轻量握手，拉取并缓存服务端推送路由与 DNS。
     */
    fun syncVpnPushedRoutes(
        id: String,
        onResult: ((Result<SyncVPNPushedRoutesResult>) -> Unit)? = null,
    ) {
        scope.launch {
            if (id.isBlank()) {
                val msg = "请先保存该 VPN 隧道后再拉取服务端推送路由"
                showToast(msg, isError = true)
                val fail = Result.failure<SyncVPNPushedRoutesResult>(CoreRpcException(msg))
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            if (!ensureInitialized()) {
                val fail = Result.failure<SyncVPNPushedRoutesResult>(
                    CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"),
                )
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            _uiState.update { it.copy(syncingPushedVpnIds = it.syncingPushedVpnIds + id) }
            val result = try {
                gateway.call<IdRequest, SyncVPNPushedRoutesResult>(
                    RpcMethods.SYNC_VPN_PUSHED_ROUTES,
                    IdRequest(id = id),
                )
            } finally {
                _uiState.update { it.copy(syncingPushedVpnIds = it.syncingPushedVpnIds - id) }
            }
            result.fold(
                onSuccess = { res ->
                    refreshVpnsInternal()
                    refreshStatusInternal()
                    serviceController.syncTile()
                    val toastMsg = res.message.trim().ifEmpty {
                        val routeCount = res.pushed.routes.size
                        val dnsCount = res.pushed.dns.size
                        val suffix = if (res.reloaded) "，并已自动生效" else ""
                        when {
                            routeCount > 0 && dnsCount > 0 ->
                                "已捕获服务端推送 $routeCount 条路由与 $dnsCount 个 DNS$suffix"
                            routeCount > 0 ->
                                "已捕获服务端推送 $routeCount 条路由$suffix"
                            dnsCount > 0 ->
                                "已捕获服务端推送 $dnsCount 个 DNS$suffix"
                            res.pushed.redirectGateway ->
                                "服务端推送了全局网关重定向（未推送额外分流网段）"
                            else -> "握手成功，服务端未推送额外路由或 DNS"
                        }
                    }
                    showToast(toastMsg)
                },
                onFailure = { err ->
                    showToast(err.message ?: "拉取服务端推送路由失败", isError = true)
                },
            )
            onResult?.let { cb -> withContext(callbackDispatcher) { cb(result) } }
        }
    }

    /**
     * 将已缓存的 OpenVPN 服务端推送路由（及可选 DNS）一键固化合并至静态路由表。
     */
    fun promoteVpnPushedRoutes(
        id: String,
        includeDns: Boolean = true,
        onResult: ((Result<PromoteVPNPushedRoutesResult>) -> Unit)? = null,
    ) {
        scope.launch {
            if (id.isBlank()) {
                val msg = "请先保存该 VPN 隧道后再固化服务端推送路由"
                showToast(msg, isError = true)
                val fail = Result.failure<PromoteVPNPushedRoutesResult>(CoreRpcException(msg))
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            if (!ensureInitialized()) {
                val fail = Result.failure<PromoteVPNPushedRoutesResult>(
                    CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"),
                )
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }
            val result = gateway.call<PromoteVPNPushedRoutesRequest, PromoteVPNPushedRoutesResult>(
                RpcMethods.PROMOTE_VPN_PUSHED_ROUTES,
                PromoteVPNPushedRoutesRequest(id = id, includeDns = includeDns),
            )
            result.fold(
                onSuccess = { res ->
                    refreshVpnsInternal()
                    refreshStatusInternal()
                    serviceController.syncTile()
                    val toastMsg = res.message.trim().ifEmpty {
                        when {
                            res.addedRoutes > 0 && res.addedDns > 0 ->
                                "已固化 ${res.addedRoutes} 条静态路由与 ${res.addedDns} 个内网 DNS"
                            res.addedRoutes > 0 ->
                                "已固化 ${res.addedRoutes} 条静态路由"
                            res.addedDns > 0 ->
                                "已固化 ${res.addedDns} 个内网 DNS"
                            else -> "服务端推送项均已存在，无需重复固化"
                        }
                    }
                    showToast(toastMsg)
                },
                onFailure = { err ->
                    showToast(err.message ?: "固化服务端推送路由失败", isError = true)
                },
            )
            onResult?.let { cb -> withContext(callbackDispatcher) { cb(result) } }
        }
    }

    fun resetVpnState(id: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<IdRequest, ResetVPNStateResult>(
                RpcMethods.RESET_VPN_STATE,
                IdRequest(id = id),
            ).fold(
                onSuccess = { res ->
                    _uiState.update { state ->
                        val next = state.vpns.map {
                            if (it.id == id) it.copy(runtime = res.runtime) else it
                        }
                        state.copy(vpns = next)
                    }
                    showToast("已重置 VPN 本地运行状态")
                },
                onFailure = { err ->
                    showToast(err.message ?: "重置 VPN 状态失败", isError = true)
                },
            )
        }
    }

    suspend fun previewVpnYaml(
        input: VPNProfileInput,
        revealSecrets: Boolean = false,
    ): Result<VPNYAMLPreview> {
        if (!ensureInitialized()) {
            return Result.failure(CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"))
        }
        return gateway.call(
            RpcMethods.PREVIEW_VPN_YAML,
            PreviewVPNYamlRequest(input = input, revealSecrets = revealSecrets),
        )
    }

    suspend fun importVpnWireGuard(
        content: String,
        fileName: String = "",
    ): Result<VPNImportResult> {
        if (!ensureInitialized()) {
            return Result.failure(CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"))
        }
        return gateway.call(
            RpcMethods.IMPORT_VPN_WIREGUARD,
            ImportVPNWireGuardRequest(content = content, fileName = fileName),
        )
    }

    suspend fun importVpnOpenVpn(
        content: String,
        fileName: String = "",
        filePath: String = "",
    ): Result<VPNImportResult> {
        if (!ensureInitialized()) {
            return Result.failure(CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"))
        }
        return gateway.call(
            RpcMethods.IMPORT_VPN_OPENVPN,
            ImportVPNOpenVPNRequest(content = content, fileName = fileName, filePath = filePath),
        )
    }

    suspend fun importVpnYaml(content: String): Result<VPNImportResult> {
        if (!ensureInitialized()) {
            return Result.failure(CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"))
        }
        return gateway.call(
            RpcMethods.IMPORT_VPN_YAML,
            ImportVPNYamlRequest(content = content),
        )
    }

    // =========================================================================
    // 诊断、连接、实时日志与 GeoIP 管理（供 SettingsScreen / DiagnosticsSheets 调用）
    // =========================================================================

    fun refreshConnections() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<ProxyConnectionsSnapshot>(RpcMethods.GET_CONNECTIONS).onSuccess { snap ->
                _uiState.update { it.copy(connections = snap) }
            }
        }
    }

    fun closeConnection(id: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<IdRequest, CloseConnectionResult>(
                RpcMethods.CLOSE_CONNECTION,
                IdRequest(id = id),
            ).fold(
                onSuccess = {
                    gateway.call<ProxyConnectionsSnapshot>(RpcMethods.GET_CONNECTIONS).onSuccess { snap ->
                        _uiState.update { it.copy(connections = snap) }
                    }
                },
                onFailure = { err ->
                    showToast(err.message ?: "关闭连接失败", isError = true)
                },
            )
        }
    }

    fun closeAllConnections() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<CloseAllConnectionsResult>(RpcMethods.CLOSE_ALL_CONNECTIONS).fold(
                onSuccess = { res ->
                    gateway.call<ProxyConnectionsSnapshot>(RpcMethods.GET_CONNECTIONS).onSuccess { snap ->
                        _uiState.update { it.copy(connections = snap) }
                    }
                    showToast("已断开 ${res.closedCount} 条活动连接")
                },
                onFailure = { err ->
                    showToast(err.message ?: "断开全部连接失败", isError = true)
                },
            )
        }
    }

    fun refreshLogs(limit: Int = 200) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<GetLogsRequest, List<ProxyLogEntry>>(
                RpcMethods.GET_LOGS,
                GetLogsRequest(limit = limit),
            ).onSuccess { entries ->
                _uiState.update { it.copy(logs = entries.takeLast(MAX_LOG_ENTRIES)) }
            }
        }
    }

    fun clearLogs() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<ClearLogsResult>(RpcMethods.CLEAR_LOGS).onSuccess {
                _uiState.update { it.copy(logs = emptyList()) }
                showToast("已清空运行日志")
            }
        }
    }

    fun refreshGeoStatus() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            gateway.call<GeoDBStatus>(RpcMethods.GET_GEO_STATUS).onSuccess { geo ->
                _uiState.update { it.copy(geoStatus = geo) }
            }
        }
    }

    fun updateGeoDb() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(busyAction = "正在更新 GeoIP 数据库") }
            gateway.call<GeoDBStatus>(RpcMethods.UPDATE_GEO_DB).fold(
                onSuccess = { geo ->
                    _uiState.update { it.copy(geoStatus = geo, busyAction = null) }
                    showToast(geo.message.ifBlank { "GeoIP 数据库更新成功" })
                },
                onFailure = { err ->
                    _uiState.update { it.copy(busyAction = null) }
                    showToast(err.message ?: "更新 GeoIP 数据库失败", isError = true)
                },
            )
        }
    }

    fun importGeoDb(filePath: String) {
        scope.launch {
            if (!ensureInitialized()) return@launch
            _uiState.update { it.copy(busyAction = "正在导入本地 GeoIP 数据库") }
            gateway.call<ImportGeoDBRequest, GeoDBStatus>(
                RpcMethods.IMPORT_GEO_DB,
                ImportGeoDBRequest(filePath = filePath),
            ).fold(
                onSuccess = { geo ->
                    _uiState.update { it.copy(geoStatus = geo, busyAction = null) }
                    showToast(geo.message.ifBlank { "本地 GeoIP 数据库导入成功" })
                },
                onFailure = { err ->
                    _uiState.update { it.copy(busyAction = null) }
                    showToast(err.message ?: "导入 GeoIP 数据库失败", isError = true)
                },
            )
        }
    }

    // =========================================================================
    // 异步事件消费与内部更新辅助
    // =========================================================================

    private fun observeCoreEvents() {
        scope.launch {
            gateway.events.collect { event ->
                when (event) {
                    is CoreEvent.ProxyStatus -> handleProxyStatusEvent(event.status)
                    is CoreEvent.ProxyTraffic -> handleTrafficSampleEvent(event.sample)
                    is CoreEvent.ProxyLogs -> handleLogBatchEvent(event.batch.entries)
                    is CoreEvent.VpnStatus -> handleVpnStatusEvent(event.update.profileId, event.update.runtime)
                    is CoreEvent.RealSpeedPeak -> handleRealSpeedPeakEvent(event.record)
                    is CoreEvent.Unknown -> Unit
                }
            }
        }
    }

    private fun handleProxyStatusEvent(nextStatus: ProxyRuntimeStatus) {
        val prev = _uiState.value.status
        val structureChanged = prev.running != nextStatus.running ||
            prev.groupCount != nextStatus.groupCount ||
            prev.proxyCount != nextStatus.proxyCount ||
            prev.vpnCount != nextStatus.vpnCount ||
            prev.groupStrategyActive != nextStatus.groupStrategyActive ||
            prev.activeProfileLabel != nextStatus.activeProfileLabel ||
            prev.selectedNode != nextStatus.selectedNode

        _uiState.update { state ->
            val nextTraffic = if (!nextStatus.running) {
                state.latestTraffic.copy(
                    upBps = 0L,
                    downBps = 0L,
                    upTotal = 0L,
                    downTotal = 0L,
                    activeConnections = 0,
                )
            } else {
                state.latestTraffic
            }
            state.copy(
                status = nextStatus,
                latestTraffic = nextTraffic,
                busyAction = if (!nextStatus.starting && state.busyAction == "正在启动代理内核") null else state.busyAction,
            )
        }

        serviceController.syncTile()
        if (structureChanged && _uiState.value.initialized) {
            scope.launch {
                refreshGroupsInternal()
            }
        }
    }

    private fun handleTrafficSampleEvent(sample: ProxyTrafficSample) {
        _uiState.update { state ->
            val nextHistory = (state.trafficHistory + sample).takeLast(MAX_TRAFFIC_HISTORY)
            val currentMem = state.status.memoryStats
            val nextMemStats = if (
                sample.memoryGoBytes > 0L ||
                sample.memoryPssBytes > 0L ||
                sample.memoryRssBytes > 0L
            ) {
                currentMem.copy(
                    processRssBytes = if (sample.memoryRssBytes > 0L) sample.memoryRssBytes else currentMem.processRssBytes,
                    processPssBytes = if (sample.memoryPssBytes > 0L) sample.memoryPssBytes else currentMem.processPssBytes,
                    goRuntimeBytes = if (sample.memoryGoBytes > 0L) sample.memoryGoBytes else currentMem.goRuntimeBytes,
                )
            } else {
                currentMem
            }
            state.copy(
                latestTraffic = sample,
                trafficHistory = nextHistory,
                status = state.status.copy(
                    activeConnections = sample.activeConnections,
                    memoryStats = nextMemStats,
                ),
            )
        }
    }

    private fun handleLogBatchEvent(entries: List<ProxyLogEntry>) {
        if (entries.isEmpty()) return
        _uiState.update { state ->
            val existingIds = state.logs.asSequence().map { it.id }.toHashSet()
            val merged = ArrayList<ProxyLogEntry>(state.logs.size + entries.size)
            merged.addAll(state.logs)
            for (entry in entries) {
                if (entry.id == 0L || existingIds.add(entry.id)) {
                    merged.add(entry)
                }
            }
            state.copy(logs = merged.takeLast(MAX_LOG_ENTRIES))
        }
    }

    private fun handleVpnStatusEvent(
        profileId: String,
        runtime: VPNRuntimeInfo,
    ) {
        var matched = false
        var pushedChanged = false
        _uiState.update { state ->
            matched = false
            pushedChanged = false
            val updated = state.vpns.map { summary ->
                if (summary.id == profileId) {
                    matched = true
                    val prev = summary.runtime
                    if (prev.pushedRoutes != runtime.pushedRoutes ||
                        prev.pushedDns != runtime.pushedDns ||
                        prev.assignedIps != runtime.assignedIps ||
                        prev.pushedRedirectGateway != runtime.pushedRedirectGateway
                    ) {
                        pushedChanged = true
                    }
                    summary.copy(runtime = runtime)
                } else {
                    summary
                }
            }
            state.copy(vpns = updated)
        }
        if ((!matched || pushedChanged) && _uiState.value.initialized) {
            scope.launch { refreshVpnsInternal() }
        }
    }

    private fun handleRealSpeedPeakEvent(record: RealSpeedRecord) {
        _uiState.update { state ->
            val updatedGroups = state.groups.map { group ->
                var changed = false
                val nextItems = group.items.map { item ->
                    val isTarget = (record.nodeId.isNotEmpty() && item.nodeId == record.nodeId) ||
                        (record.proxyName.isNotEmpty() && item.name == record.proxyName)
                    if (isTarget) {
                        changed = true
                        item.copy(
                            realPeakDownloadMbps = record.downloadMbps,
                            realPeakUploadMbps = record.uploadMbps,
                            realPeakAt = record.observedAt,
                        )
                    } else {
                        item
                    }
                }
                if (changed) group.copy(items = nextItems) else group
            }
            state.copy(groups = updatedGroups)
        }
    }

    private fun applyDelayResults(results: List<ProxyDelayResult>) {
        if (results.isEmpty()) return
        val byName = results.associateBy { it.name }
        _uiState.update { state ->
            val updatedGroups = state.groups.map { group ->
                var changed = false
                val nextItems = group.items.map { item ->
                    val delayRes = byName[item.name]
                    if (delayRes != null) {
                        changed = true
                        item.copy(
                            alive = delayRes.alive,
                            delayMs = delayRes.delayMs,
                        )
                    } else {
                        item
                    }
                }
                if (changed) group.copy(items = nextItems) else group
            }
            state.copy(groups = updatedGroups)
        }
    }

    private fun applySubscriptionMutation(res: SubscriptionMutationResult) {
        _uiState.update { state ->
            state.copy(
                subscriptions = res.subscriptions,
                subTemplates = res.templates,
                totalNodeCount = res.nodeCount,
                rawNodeCount = res.rawNodeCount,
                dedupRemovedCount = res.dedupRemovedCount,
            )
        }
    }

    private suspend fun refreshGroupsInternal() {
        gateway.call<List<ProxyGroupView>>(RpcMethods.LIST_GROUPS).onSuccess { groups ->
            _uiState.update { it.copy(groups = groups) }
        }
    }

    private suspend fun refreshSubscriptionsInternal() {
        gateway.call<SubscriptionListResult>(RpcMethods.LIST_SUBSCRIPTIONS).onSuccess { res ->
            _uiState.update { state ->
                state.copy(
                    subscriptions = res.subscriptions,
                    subTemplates = res.templates,
                    totalNodeCount = res.nodeCount,
                    rawNodeCount = res.rawNodeCount,
                    dedupRemovedCount = res.dedupRemovedCount,
                )
            }
        }
    }

    private suspend fun refreshStatusInternal() {
        gateway.call<ProxyRuntimeStatus>(RpcMethods.GET_STATUS).onSuccess { status ->
            _uiState.update { it.copy(status = status) }
        }
    }

    private suspend fun refreshVpnsInternal() {
        gateway.call<List<VPNProfileSummary>>(RpcMethods.LIST_VPNS).onSuccess { vpns ->
            _uiState.update { it.copy(vpns = vpns) }
        }
    }

    companion object {
        const val MAX_TRAFFIC_HISTORY = 60
        const val MAX_LOG_ENTRIES = 300
        const val APPEARANCE_DEBOUNCE_MS = 220L

        private fun normalizeThemeMode(themeMode: String): String {
            return when (themeMode.trim().lowercase()) {
                "light" -> "light"
                "dark" -> "dark"
                else -> "system"
            }
        }

        private fun isAppearanceOnlyChange(prev: MobileConfig, next: MobileConfig): Boolean {
            return prev.copy(
                themeMode = next.themeMode,
                appearance = next.appearance,
            ) == next
        }

        private fun createInitialUiState(cache: AppearanceSnapshotCache?): AppUiState {
            val snapshot = runCatching { cache?.load() }.getOrNull() ?: return AppUiState()
            val (themeMode, appearance) = snapshot
            return AppUiState(
                config = MobileConfig(
                    themeMode = normalizeThemeMode(themeMode),
                    appearance = MihomoSkins.normalize(appearance),
                ),
            )
        }
    }
}
