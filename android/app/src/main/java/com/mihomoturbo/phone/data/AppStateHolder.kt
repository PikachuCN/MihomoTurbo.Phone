package com.mihomoturbo.phone.data

import android.content.Intent
import com.mihomoturbo.phone.BuildConfig
import com.mihomoturbo.phone.core.ClearLogsResult
import com.mihomoturbo.phone.core.CloseAllConnectionsResult
import com.mihomoturbo.phone.core.CloseConnectionResult
import com.mihomoturbo.phone.core.CoreEvent
import com.mihomoturbo.phone.core.CoreGateway
import com.mihomoturbo.phone.core.CoreRpcException
import com.mihomoturbo.phone.core.CustomSiteTestRequest
import com.mihomoturbo.phone.core.DeleteVPNResult
import com.mihomoturbo.phone.core.DiagnosticsProgressEvent
import com.mihomoturbo.phone.core.DiagnosticsRequest
import com.mihomoturbo.phone.core.DiagnosticsTargetOption
import com.mihomoturbo.phone.core.ExitRiskReport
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
import com.mihomoturbo.phone.core.SiteConnectivityReport
import com.mihomoturbo.phone.core.SiteRouteItem
import com.mihomoturbo.phone.core.StreamingReport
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
import com.mihomoturbo.phone.ui.components.cleanNodeDisplayName
import com.mihomoturbo.phone.ui.diagnostics.evaluatePresetRouteHealth
import com.mihomoturbo.phone.ui.subscriptions.groupStrategySpecOf
import com.mihomoturbo.phone.ui.theme.GLASS_PRESET_CUSTOM
import com.mihomoturbo.phone.ui.theme.MAX_CARD_RADIUS_DP
import com.mihomoturbo.phone.ui.theme.MAX_GLASS_TRANSPARENCY
import com.mihomoturbo.phone.ui.theme.MAX_SCRIM_OPACITY
import com.mihomoturbo.phone.ui.theme.MIN_CARD_RADIUS_DP
import com.mihomoturbo.phone.ui.theme.MIN_GLASS_TRANSPARENCY
import com.mihomoturbo.phone.ui.theme.MIN_SCRIM_OPACITY
import com.mihomoturbo.phone.ui.theme.MihomoSkins
import com.mihomoturbo.phone.update.AppUpdateUiState
import com.mihomoturbo.phone.update.HttpAppUpdateClient
import com.mihomoturbo.phone.update.NoOpUpdateTokenRepository
import com.mihomoturbo.phone.update.UpdateClient
import com.mihomoturbo.phone.update.UpdateTokenAction
import com.mihomoturbo.phone.update.UpdateTokenRepository
import com.mihomoturbo.phone.update.computeFileSha256
import com.mihomoturbo.phone.update.isNewerVersion
import com.mihomoturbo.phone.update.isValidSha256Hex
import com.mihomoturbo.phone.update.normalizeUpdateServerUrl
import com.mihomoturbo.phone.update.resolveManifestUrl
import com.mihomoturbo.phone.update.sanitizeApkFileName
import com.mihomoturbo.phone.update.selectBestAssetForAbis
import kotlinx.coroutines.CancellationException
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
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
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
 * 出口风险、AI / 流媒体解锁与网站分流诊断的纯内存状态（不额外持久化，随应用生命周期留存）。
 */
data class DiagnosticsUiState(
    val targetKind: String = "active",
    val selectedTargetId: String = "",
    val selectedTargetName: String = "",
    val selectedTargetType: String = "node",
    val maskIp: Boolean = false,
    val targetOptions: List<DiagnosticsTargetOption> = emptyList(),
    val exitRiskReport: ExitRiskReport? = null,
    val streamingReport: StreamingReport? = null,
    val siteReport: SiteConnectivityReport? = null,
    val liveSiteItems: Map<String, SiteRouteItem> = emptyMap(),
    val siteCompletedCount: Int = 0,
    val siteTotalCount: Int = 0,
    val customSiteResults: List<SiteRouteItem> = emptyList(),
    val testingSiteIds: Set<String> = emptySet(),
    val runningExitRisk: Boolean = false,
    val runningStreaming: Boolean = false,
    val runningSites: Boolean = false,
    val runningCustomSite: Boolean = false,
    val exitRiskError: String? = null,
    val streamingError: String? = null,
    val siteError: String? = null,
    val customSiteError: String? = null,
    val activeExitRunId: String? = null,
    val activeStreamingRunId: String? = null,
    val activeSiteRunId: String? = null,
    val exitProgressMessage: String = "",
    val streamingProgressMessage: String = "",
)

/**
 * 全应用单一不可变 UI 状态快照，供全部 5 个主页面、弹窗与系统服务共享订阅。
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
    val diagnostics: DiagnosticsUiState = DiagnosticsUiState(),
    val update: AppUpdateUiState = AppUpdateUiState(),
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
 * 应用级单一状态源，封装与内嵌 Go 核心的全部 49 个 JSON-RPC 交互与 6 类异步事件订阅。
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
    private val updateClient: UpdateClient = HttpAppUpdateClient(),
    private val updateTokenStore: UpdateTokenRepository = NoOpUpdateTokenRepository,
    private val updateCacheDirProvider: () -> File = {
        File(System.getProperty("java.io.tmpdir"), "mihomoturbo-updates")
    },
    private val appVersionCode: Int = BuildConfig.VERSION_CODE,
    private val appVersionName: String = BuildConfig.VERSION_NAME,
    private val supportedAbis: List<String> = listOf("arm64-v8a"),
    private val nowIsoProvider: () -> String = { Instant.now().toString() },
) {

    private val _uiState = MutableStateFlow(createInitialUiState(appearanceCache))
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val initMutex = Mutex()
    private val toastSeq = AtomicLong(0L)
    private val appearanceMutationSeq = AtomicLong(0L)
    private val diagRunSeq = AtomicLong(0L)
    private val autoUpdateChecked = AtomicBoolean(false)
    private var appearancePersistJob: Job? = null
    private var exitRiskJob: Job? = null
    private var streamingJob: Job? = null
    private var siteMatrixJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null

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
                    val hasUpdateToken = runCatching { updateTokenStore.hasToken() }.getOrDefault(false)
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
                            update = state.update.copy(hasToken = hasUpdateToken),
                        )
                    }
                    appearanceCache?.save(syncedConfig.themeMode, syncedConfig.appearance)
                    refreshInitialSnapshotsLocked()
                    serviceController.syncTile()
                    if (autoUpdateChecked.compareAndSet(false, true) && syncedConfig.updateServerUrl.isNotBlank()) {
                        updateCheckJob = scope.launch {
                            checkForUpdatesInternal(silent = true)
                        }
                    }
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
            val diagTargetsDeferred = async {
                gateway.call<List<DiagnosticsTargetOption>>(RpcMethods.DIAG_LIST_TARGETS)
            }

            val status = statusDeferred.await().getOrNull()
            val config = configDeferred.await().getOrNull()
            val groups = groupsDeferred.await().getOrNull()
            val subs = subsDeferred.await().getOrNull()
            val vpns = vpnsDeferred.await().getOrNull()
            val history = trafficDeferred.await().getOrNull()
            val geo = geoDeferred.await().getOrNull()
            val diagTargets = diagTargetsDeferred.await().getOrNull()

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
                    diagnostics = if (diagTargets != null) {
                        reconcileDiagTargetOptions(state.diagnostics, diagTargets)
                    } else {
                        state.diagnostics
                    },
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
            val diagTargetsDeferred = async {
                gateway.call<List<DiagnosticsTargetOption>>(RpcMethods.DIAG_LIST_TARGETS)
            }

            val groups = groupsDeferred.await().getOrNull()
            val subs = subsDeferred.await().getOrNull()
            val vpns = vpnsDeferred.await().getOrNull()
            val history = trafficDeferred.await().getOrNull()
            val logs = logsDeferred.await().getOrNull()
            val diagTargets = diagTargetsDeferred.await().getOrNull()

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
                    diagnostics = if (diagTargets != null) {
                        reconcileDiagTargetOptions(state.diagnostics, diagTargets)
                    } else {
                        state.diagnostics
                    },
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
                refreshDiagTargetsInternal()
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
                refreshDiagTargetsInternal()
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
            selectProxyInternal(group = group, proxy = proxy, successToast = null)
        }
    }

    private suspend fun selectProxyInternal(
        group: String,
        proxy: String,
        successToast: String?,
    ) {
        if (!ensureInitialized()) return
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
                if (!successToast.isNullOrBlank()) {
                    showToast(successToast)
                }
            },
            onFailure = { err ->
                showToast(err.message ?: "切换节点失败", isError = true)
            },
        )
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
                    refreshDiagTargetsInternal()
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
                    refreshDiagTargetsInternal()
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
                    refreshDiagTargetsInternal()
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
                    refreshDiagTargetsInternal()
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
                    refreshDiagTargetsInternal()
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
     * 切换策略组生成策略：4 套纯手动内置策略（smart / fine_grained / overseas_only / minimal）
     * 或 subscription（保留订阅原分组）。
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
                    refreshDiagTargetsInternal()
                    serviceController.syncTile()
                    val label = groupStrategySpecOf(res.config.groupStrategy).title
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
                refreshDiagTargetsInternal()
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
                    refreshDiagTargetsInternal()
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
                    refreshDiagTargetsInternal()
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
    // 出口 IP 风险检测、AI / 流媒体解锁与网站分流诊断（供 DiagnosticsScreen 调用）
    // =========================================================================

    fun refreshDiagTargets() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            refreshDiagTargetsInternal()
        }
    }

    fun setDiagTarget(
        kind: String,
        targetId: String = "",
        targetName: String = "",
        targetType: String = "node",
    ) {
        val normalizedKind = when (kind.trim().lowercase()) {
            "node" -> "node"
            "direct" -> "direct"
            else -> "active"
        }
        val normalizedType = if (targetType.trim().equals("vpn", ignoreCase = true)) "vpn" else "node"

        var targetChanged = false
        var shouldRefreshOptions = false
        _uiState.update { state ->
            val current = state.diagnostics
            var nextId = targetId.trim()
            var nextName = targetName.trim()
            var nextType = normalizedType

            if (normalizedKind == "node") {
                val matched = current.targetOptions.firstOrNull {
                    it.id == nextId && it.kind.equals(nextType, ignoreCase = true)
                } ?: current.targetOptions.firstOrNull { it.id == nextId }
                if (matched != null) {
                    nextId = matched.id
                    nextName = matched.name
                    nextType = if (matched.kind.equals("vpn", ignoreCase = true)) "vpn" else "node"
                } else if (nextId.isEmpty()) {
                    val fallback = current.targetOptions.firstOrNull()
                    if (fallback != null) {
                        nextId = fallback.id
                        nextName = fallback.name
                        nextType = if (fallback.kind.equals("vpn", ignoreCase = true)) "vpn" else "node"
                    } else {
                        shouldRefreshOptions = true
                    }
                }
            } else {
                nextId = current.selectedTargetId
                nextName = current.selectedTargetName
                nextType = current.selectedTargetType
            }

            targetChanged = current.targetKind != normalizedKind ||
                (normalizedKind == "node" && (current.selectedTargetId != nextId || current.selectedTargetType != nextType))

            val nextDiag = if (targetChanged) {
                current.copy(
                    targetKind = normalizedKind,
                    selectedTargetId = nextId,
                    selectedTargetName = nextName,
                    selectedTargetType = nextType,
                    runningExitRisk = false,
                    runningStreaming = false,
                    runningSites = false,
                    activeExitRunId = null,
                    activeStreamingRunId = null,
                    activeSiteRunId = null,
                    liveSiteItems = emptyMap(),
                    siteCompletedCount = 0,
                    exitProgressMessage = "",
                    streamingProgressMessage = "",
                    exitRiskError = null,
                    streamingError = null,
                    siteError = null,
                )
            } else {
                current.copy(
                    targetKind = normalizedKind,
                    selectedTargetId = nextId,
                    selectedTargetName = nextName,
                    selectedTargetType = nextType,
                )
            }
            state.copy(diagnostics = nextDiag)
        }

        if (targetChanged) {
            exitRiskJob?.cancel()
            streamingJob?.cancel()
            siteMatrixJob?.cancel()
        }
        if (shouldRefreshOptions) {
            refreshDiagTargets()
        }
    }

    fun toggleDiagMaskIp() {
        _uiState.update { state ->
            state.copy(
                diagnostics = state.diagnostics.copy(maskIp = !state.diagnostics.maskIp),
            )
        }
    }

    /**
     * 一键全测：并发拉起「出口与 AI 风控」「流媒体解锁」「20 站高频分流」三个独立任务，先完成先展示。
     */
    fun runFullDiagnostics() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!ensureSelectedTargetReadyForNodeMode()) return@launch
            launchExitRiskCheckInternal()
            launchStreamingCheckInternal()
            launchSiteMatrixCheckInternal()
        }
    }

    fun runExitRiskCheck() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!ensureSelectedTargetReadyForNodeMode()) return@launch
            launchExitRiskCheckInternal()
        }
    }

    fun runStreamingCheck() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!ensureSelectedTargetReadyForNodeMode()) return@launch
            launchStreamingCheckInternal()
        }
    }

    fun runSiteMatrixCheck() {
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!ensureSelectedTargetReadyForNodeMode()) return@launch
            launchSiteMatrixCheckInternal()
        }
    }

    fun runCustomSiteCheck(input: String) {
        val cleaned = input.trim()
        if (cleaned.isEmpty()) {
            _uiState.update { state ->
                state.copy(diagnostics = state.diagnostics.copy(customSiteError = "请输入域名或完整网址"))
            }
            return
        }
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!ensureSelectedTargetReadyForNodeMode()) return@launch
            val diag = _uiState.value.diagnostics
            _uiState.update { state ->
                state.copy(
                    diagnostics = state.diagnostics.copy(
                        runningCustomSite = true,
                        customSiteError = null,
                    ),
                )
            }
            val req = CustomSiteTestRequest(
                input = cleaned,
                targetKind = diag.targetKind,
                targetId = if (diag.targetKind == "node") diag.selectedTargetId else "",
                targetName = if (diag.targetKind == "node") diag.selectedTargetName else "",
                targetType = if (diag.targetKind == "node") diag.selectedTargetType else "node",
                timeoutSec = 8,
            )
            gateway.call<CustomSiteTestRequest, SiteRouteItem>(
                RpcMethods.DIAG_CHECK_CUSTOM_SITE,
                req,
            ).fold(
                onSuccess = { item ->
                    _uiState.update { state ->
                        val deduped = state.diagnostics.customSiteResults
                            .filterNot {
                                (it.url.isNotBlank() && it.url.equals(item.url, ignoreCase = true)) ||
                                    (it.host.isNotBlank() && it.host.equals(item.host, ignoreCase = true))
                            }
                        val nextList = (listOf(item) + deduped).take(MAX_CUSTOM_SITE_RESULTS)
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                runningCustomSite = false,
                                customSiteResults = nextList,
                                customSiteError = null,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "自定义站点测试失败"
                    _uiState.update { state ->
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                runningCustomSite = false,
                                customSiteError = msg,
                            ),
                        )
                    }
                    showToast(msg, isError = true)
                },
            )
        }
    }

    /**
     * 对 20 站列表中的单个站点执行复测，并原地更新站点行与汇总计数。
     */
    fun retestSingleSite(item: SiteRouteItem) {
        val targetInput = item.url.ifBlank { item.host }.trim()
        if (targetInput.isEmpty()) return
        val siteKey = item.id.ifBlank { item.host }
        scope.launch {
            if (!ensureInitialized()) return@launch
            if (!ensureSelectedTargetReadyForNodeMode()) return@launch
            val diag = _uiState.value.diagnostics
            _uiState.update { state ->
                state.copy(
                    diagnostics = state.diagnostics.copy(
                        testingSiteIds = state.diagnostics.testingSiteIds + siteKey,
                    ),
                )
            }
            val req = CustomSiteTestRequest(
                input = targetInput,
                targetKind = diag.targetKind,
                targetId = if (diag.targetKind == "node") diag.selectedTargetId else "",
                targetName = if (diag.targetKind == "node") diag.selectedTargetName else "",
                targetType = if (diag.targetKind == "node") diag.selectedTargetType else "node",
                timeoutSec = 8,
            )
            try {
                gateway.call<CustomSiteTestRequest, SiteRouteItem>(
                    RpcMethods.DIAG_CHECK_CUSTOM_SITE,
                    req,
                ).fold(
                    onSuccess = { probed ->
                        val isProxyRunning = _uiState.value.status.running
                        val shouldRecomputePreset = diag.targetKind == "active" &&
                            isProxyRunning &&
                            probed.routeNote != "代理内核未运行" &&
                            item.expectedRoute.isNotBlank() &&
                            !item.expectedRoute.equals("any", ignoreCase = true)
                        val (health, note) = if (shouldRecomputePreset) {
                            evaluatePresetRouteHealth(item.expectedRoute, probed.route)
                        } else {
                            probed.routeHealth to probed.routeNote
                        }
                        val merged = probed.copy(
                            id = item.id.ifBlank { probed.id },
                            name = item.name.ifBlank { probed.name },
                            category = item.category.ifBlank { probed.category },
                            expectedRoute = item.expectedRoute.ifBlank { probed.expectedRoute },
                            routeHealth = health,
                            routeNote = note,
                        )
                        _uiState.update { state ->
                            val curDiag = state.diagnostics
                            val nextReport = curDiag.siteReport?.let { rep ->
                                val nextItems = rep.items.map { existing ->
                                    if (existing.id == merged.id || existing.host == merged.host) merged else existing
                                }
                                rep.copy(
                                    items = nextItems,
                                    totalCount = nextItems.size,
                                    reachableCount = nextItems.count { it.reachable },
                                    directCount = nextItems.count { it.route.action.equals("direct", ignoreCase = true) },
                                    proxyCount = nextItems.count { it.route.action.equals("proxy", ignoreCase = true) },
                                    warnCount = nextItems.count { it.routeHealth.equals("warn", ignoreCase = true) },
                                )
                            }
                            val nextLive = if (curDiag.liveSiteItems.containsKey(siteKey)) {
                                curDiag.liveSiteItems + (siteKey to merged)
                            } else {
                                curDiag.liveSiteItems
                            }
                            state.copy(
                                diagnostics = curDiag.copy(
                                    siteReport = nextReport,
                                    liveSiteItems = nextLive,
                                ),
                            )
                        }
                    },
                    onFailure = { err ->
                        showToast(err.message ?: "单站复测失败", isError = true)
                    },
                )
            } finally {
                _uiState.update { state ->
                    state.copy(
                        diagnostics = state.diagnostics.copy(
                            testingSiteIds = state.diagnostics.testingSiteIds - siteKey,
                        ),
                    )
                }
            }
        }
    }

    fun clearCustomSiteResults() {
        _uiState.update { state ->
            state.copy(
                diagnostics = state.diagnostics.copy(
                    customSiteResults = emptyList(),
                    customSiteError = null,
                ),
            )
        }
    }

    /**
     * 将诊断验证通过的节点一键应用至指定手动 select 策略组（如 节点选择 / AI 专用 / 流媒体解锁）。
     */
    fun applyDiagnosedNode(groupName: String, proxyName: String) {
        if (groupName.isBlank() || proxyName.isBlank()) return
        scope.launch {
            val cleanName = cleanNodeDisplayName(proxyName)
            selectProxyInternal(
                group = groupName,
                proxy = proxyName,
                successToast = "已将「$groupName」切换为「$cleanName」",
            )
        }
    }

    private suspend fun ensureSelectedTargetReadyForNodeMode(): Boolean {
        val current = _uiState.value.diagnostics
        if (current.targetKind != "node") return true
        if (current.selectedTargetId.isNotBlank() || current.selectedTargetName.isNotBlank()) return true
        refreshDiagTargetsInternal()
        val after = _uiState.value.diagnostics
        if (after.selectedTargetId.isNotBlank() || after.selectedTargetName.isNotBlank()) return true
        showToast("暂无可选节点或 VPN 隧道，请先导入订阅或配置 VPN", isError = true)
        return false
    }

    private fun buildDiagnosticsRequest(runId: String, timeoutSec: Int): DiagnosticsRequest {
        val diag = _uiState.value.diagnostics
        return DiagnosticsRequest(
            runId = runId,
            targetKind = diag.targetKind,
            targetId = if (diag.targetKind == "node") diag.selectedTargetId else "",
            targetName = if (diag.targetKind == "node") diag.selectedTargetName else "",
            targetType = if (diag.targetKind == "node") diag.selectedTargetType else "node",
            timeoutSec = timeoutSec,
        )
    }

    private fun launchExitRiskCheckInternal() {
        exitRiskJob?.cancel()
        val runId = nextDiagRunId("exit")
        val req = buildDiagnosticsRequest(runId = runId, timeoutSec = 12)
        _uiState.update { state ->
            state.copy(
                diagnostics = state.diagnostics.copy(
                    runningExitRisk = true,
                    exitRiskError = null,
                    activeExitRunId = runId,
                    exitProgressMessage = "正在探测真实出口 IP 与 AI 平台...",
                ),
            )
        }
        exitRiskJob = scope.launch {
            gateway.call<DiagnosticsRequest, ExitRiskReport>(
                RpcMethods.DIAG_CHECK_EXIT_RISK,
                req,
            ).fold(
                onSuccess = { report ->
                    _uiState.update { state ->
                        if (state.diagnostics.activeExitRunId != runId) return@update state
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                exitRiskReport = report,
                                runningExitRisk = false,
                                exitRiskError = report.error.ifBlank { null },
                                exitProgressMessage = "",
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "出口 IP 风险检测失败"
                    _uiState.update { state ->
                        if (state.diagnostics.activeExitRunId != runId) return@update state
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                runningExitRisk = false,
                                exitRiskError = msg,
                                exitProgressMessage = "",
                            ),
                        )
                    }
                    showToast(msg, isError = true)
                },
            )
        }
    }

    private fun launchStreamingCheckInternal() {
        streamingJob?.cancel()
        val runId = nextDiagRunId("stream")
        val req = buildDiagnosticsRequest(runId = runId, timeoutSec = 12)
        _uiState.update { state ->
            state.copy(
                diagnostics = state.diagnostics.copy(
                    runningStreaming = true,
                    streamingError = null,
                    activeStreamingRunId = runId,
                    streamingProgressMessage = "正在探测六大流媒体解锁状态...",
                ),
            )
        }
        streamingJob = scope.launch {
            gateway.call<DiagnosticsRequest, StreamingReport>(
                RpcMethods.DIAG_CHECK_STREAMING,
                req,
            ).fold(
                onSuccess = { report ->
                    _uiState.update { state ->
                        if (state.diagnostics.activeStreamingRunId != runId) return@update state
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                streamingReport = report,
                                runningStreaming = false,
                                streamingError = report.error.ifBlank { null },
                                streamingProgressMessage = "",
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "流媒体解锁检测失败"
                    _uiState.update { state ->
                        if (state.diagnostics.activeStreamingRunId != runId) return@update state
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                runningStreaming = false,
                                streamingError = msg,
                                streamingProgressMessage = "",
                            ),
                        )
                    }
                    showToast(msg, isError = true)
                },
            )
        }
    }

    private fun launchSiteMatrixCheckInternal() {
        siteMatrixJob?.cancel()
        val runId = nextDiagRunId("sites")
        val req = buildDiagnosticsRequest(runId = runId, timeoutSec = 10)
        _uiState.update { state ->
            state.copy(
                diagnostics = state.diagnostics.copy(
                    runningSites = true,
                    siteError = null,
                    activeSiteRunId = runId,
                    liveSiteItems = emptyMap(),
                    siteCompletedCount = 0,
                    siteTotalCount = 20,
                ),
            )
        }
        siteMatrixJob = scope.launch {
            gateway.call<DiagnosticsRequest, SiteConnectivityReport>(
                RpcMethods.DIAG_CHECK_SITES,
                req,
            ).fold(
                onSuccess = { report ->
                    _uiState.update { state ->
                        if (state.diagnostics.activeSiteRunId != runId) return@update state
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                siteReport = report,
                                liveSiteItems = emptyMap(),
                                siteCompletedCount = report.items.size,
                                siteTotalCount = report.totalCount.takeIf { it > 0 } ?: report.items.size,
                                runningSites = false,
                                siteError = report.error.ifBlank { null },
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "高频网站分流检测失败"
                    _uiState.update { state ->
                        if (state.diagnostics.activeSiteRunId != runId) return@update state
                        state.copy(
                            diagnostics = state.diagnostics.copy(
                                runningSites = false,
                                siteError = msg,
                            ),
                        )
                    }
                    showToast(msg, isError = true)
                },
            )
        }
    }

    private fun nextDiagRunId(prefix: String): String {
        return "$prefix-${diagRunSeq.incrementAndGet()}"
    }

    // =========================================================================
    // 在线升级（必须显式配置服务器地址，未配置绝不发起网络请求）
    // =========================================================================

    /**
     * 保存在线升级服务器地址与可选访问令牌（Android Keystore AES-256-GCM 密文存储）。
     * 保存过程仅更新配置与密文令牌，绝不重启或打断运行中的代理/VPN 隧道。
     */
    fun saveUpdateServerConfig(
        serverUrl: String,
        tokenAction: UpdateTokenAction = UpdateTokenAction.Keep,
        onResult: ((Result<String>) -> Unit)? = null,
    ) {
        scope.launch {
            val normalizedUrl = normalizeUpdateServerUrl(serverUrl).getOrElse { err ->
                val msg = err.message ?: "升级服务器地址格式无效"
                showToast(msg, isError = true)
                val fail = Result.failure<String>(err)
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }

            if (!ensureInitialized()) {
                val fail = Result.failure<String>(
                    CoreRpcException(_uiState.value.initError ?: "代理内核尚未初始化"),
                )
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }

            val seqBeforeSave = appearanceMutationSeq.get()
            val prevConfig = _uiState.value.config
            val prevUrl = prevConfig.updateServerUrl.trim()
            val nextConfig = prevConfig.copy(updateServerUrl = normalizedUrl)

            val saveRes = gateway.call<MobileConfig, MobileConfig>(RpcMethods.SAVE_CONFIG, nextConfig)
            val savedConfig = saveRes.getOrElse { err ->
                val msg = err.message ?: "保存升级服务器配置失败"
                showToast(msg, isError = true)
                val fail = Result.failure<String>(err)
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }

            val tokenResult = when (tokenAction) {
                UpdateTokenAction.Keep -> Result.success(Unit)
                is UpdateTokenAction.Replace -> updateTokenStore.saveToken(tokenAction.token)
                UpdateTokenAction.Clear -> updateTokenStore.clearToken()
            }
            if (tokenResult.isFailure) {
                val err = tokenResult.exceptionOrNull() ?: IllegalStateException("保存访问令牌失败")
                val msg = err.message ?: "保存访问令牌失败"
                showToast(msg, isError = true)
                val fail = Result.failure<String>(err)
                onResult?.let { cb -> withContext(callbackDispatcher) { cb(fail) } }
                return@launch
            }

            val hasTokenNow = runCatching { updateTokenStore.hasToken() }.getOrDefault(false)
            val normalizedSaved = savedConfig.copy(
                appearance = MihomoSkins.normalize(savedConfig.appearance),
                updateServerUrl = normalizedUrl,
            )

            if (normalizedUrl.isEmpty() || normalizedUrl != prevUrl) {
                updateCheckJob?.cancel()
                updateCheckJob = null
                updateDownloadJob?.cancel()
                updateDownloadJob = null
            }
            if (normalizedUrl.isEmpty()) {
                runCatching {
                    HttpAppUpdateClient.cleanupStaleFiles(
                        File(updateCacheDirProvider(), HttpAppUpdateClient.UPDATES_SUBDIR),
                    )
                }
            }

            _uiState.update { state ->
                val mergedConfig = if (appearanceMutationSeq.get() != seqBeforeSave) {
                    normalizedSaved.copy(appearance = state.config.appearance)
                } else {
                    normalizedSaved
                }
                val nextUpdateState = when {
                    normalizedUrl.isEmpty() -> AppUpdateUiState(hasToken = hasTokenNow)
                    normalizedUrl != prevUrl -> AppUpdateUiState(
                        hasToken = hasTokenNow,
                        statusMessage = "已保存升级服务器配置",
                    )
                    else -> state.update.copy(
                        hasToken = hasTokenNow,
                        errorMessage = null,
                        statusMessage = "已保存升级服务器配置",
                    )
                }
                state.copy(
                    config = mergedConfig,
                    update = nextUpdateState,
                )
            }

            showToast(if (normalizedUrl.isEmpty()) "已清空在线升级服务器配置" else "已保存在线升级服务器配置")
            onResult?.let { cb -> withContext(callbackDispatcher) { cb(Result.success(normalizedUrl)) } }
        }
    }

    /**
     * 检查在线升级清单。
     * - 未配置升级服务器地址时：静默模式直接跳过，手动模式仅本地提示，绝不发起任何网络请求；
     * - 已配置时：直连优先，代理运行中若直连遇传输层异常自动回退本地混合代理重试一次。
     */
    fun checkForUpdates(silent: Boolean = false) {
        updateCheckJob = scope.launch {
            checkForUpdatesInternal(silent = silent)
        }
    }

    private suspend fun checkForUpdatesInternal(silent: Boolean) {
        if (!ensureInitialized()) return
        val currentUpdate = _uiState.value.update
        if (currentUpdate.checking) return
        if (currentUpdate.downloading) {
            if (!silent) {
                showToast("正在下载更新安装包，请稍候")
            }
            return
        }

        val serverUrl = _uiState.value.config.updateServerUrl.trim()
        if (serverUrl.isEmpty()) {
            _uiState.update { state ->
                state.copy(
                    update = state.update.copy(
                        checking = false,
                        hasUpdate = false,
                        manifest = null,
                        matchedAsset = null,
                        resolvedManifestUrl = "",
                        downloadedApkPath = null,
                        statusMessage = null,
                        errorMessage = if (silent) null else "请先配置在线升级服务器地址",
                    ),
                )
            }
            if (!silent) {
                showToast("请先配置在线升级服务器地址", isError = true)
            }
            return
        }

        _uiState.update { state ->
            state.copy(
                update = state.update.copy(
                    checking = true,
                    errorMessage = if (silent) state.update.errorMessage else null,
                    statusMessage = if (silent) state.update.statusMessage else "正在检查更新...",
                ),
            )
        }

        val token = runCatching { updateTokenStore.readToken() }.getOrNull()
        val localProxyPort = resolveRunningLocalProxyPort()
        val result = updateClient.fetchManifest(
            serverUrl = serverUrl,
            token = token,
            localProxyPort = localProxyPort,
        )

        result.fold(
            onSuccess = { fetched ->
                val manifest = fetched.manifest
                val remoteVersion = manifest.version.trim()
                    .ifEmpty { manifest.tag.trim().removePrefix("v").removePrefix("V") }
                val newer = isNewerVersion(
                    remoteVersionCode = manifest.versionCode,
                    remoteVersion = remoteVersion,
                    currentVersionCode = appVersionCode,
                    currentVersion = appVersionName,
                )
                val matchedAsset = selectBestAssetForAbis(manifest.assets, supportedAbis)
                val hasInstallableUpdate = newer && matchedAsset != null
                val cachedApkPath = if (newer && matchedAsset != null) {
                    findVerifiedCachedApk(matchedAsset, remoteVersion)?.absolutePath
                } else {
                    null
                }
                val abiMissingError = if (newer && matchedAsset == null) {
                    val primaryAbi = supportedAbis.firstOrNull()?.ifBlank { "未知架构" } ?: "未知架构"
                    "发现新版本 v$remoteVersion，但未提供适配当前设备架构（$primaryAbi）的安装包"
                } else {
                    null
                }
                val statusMsg = when {
                    abiMissingError != null -> null
                    hasInstallableUpdate && cachedApkPath != null -> "新版本 v$remoteVersion 已下载并校验就绪"
                    hasInstallableUpdate -> "发现新版本 v$remoteVersion"
                    else -> "当前已是最新版本（v$appVersionName）"
                }

                var applied = false
                _uiState.update { state ->
                    if (state.config.updateServerUrl.trim() != serverUrl) {
                        return@update state.copy(update = state.update.copy(checking = false))
                    }
                    applied = true
                    state.copy(
                        update = state.update.copy(
                            checking = false,
                            manifest = manifest,
                            matchedAsset = matchedAsset,
                            resolvedManifestUrl = fetched.manifestUrl,
                            hasUpdate = hasInstallableUpdate,
                            downloadedApkPath = cachedApkPath,
                            viaProxy = fetched.viaProxy,
                            lastCheckedAt = nowIsoProvider(),
                            statusMessage = statusMsg,
                            errorMessage = abiMissingError,
                        ),
                    )
                }

                if (applied && !silent) {
                    when {
                        abiMissingError != null -> showToast(abiMissingError, isError = true)
                        hasInstallableUpdate -> showToast("发现新版本 v$remoteVersion")
                        else -> showToast("当前已是最新版本")
                    }
                }
            },
            onFailure = { err ->
                if (err is CancellationException) throw err
                val msg = err.message?.trim().orEmpty().ifEmpty { "检查更新失败" }
                _uiState.update { state ->
                    state.copy(
                        update = state.update.copy(
                            checking = false,
                            statusMessage = if (silent) state.update.statusMessage else null,
                            errorMessage = if (silent) state.update.errorMessage else msg,
                        ),
                    )
                }
                if (!silent) {
                    showToast(msg, isError = true)
                }
            },
        )
    }

    /**
     * 下载当前已发现的新版本 APK，执行流式 SHA-256 强校验，完成后通过 [onReadyToInstall] 回调拉起系统安装器。
     */
    fun downloadAvailableUpdate(onReadyToInstall: ((File) -> Unit)? = null) {
        val currentState = _uiState.value
        val update = currentState.update
        if (update.downloading) return

        val serverUrl = currentState.config.updateServerUrl.trim()
        if (serverUrl.isEmpty()) {
            showToast("请先配置在线升级服务器地址", isError = true)
            return
        }
        val manifest = update.manifest
        val asset = update.matchedAsset
        if (manifest == null || asset == null || !update.hasUpdate) {
            showToast("当前没有可下载的新版本", isError = true)
            return
        }

        val remoteVersion = manifest.version.trim()
            .ifEmpty { manifest.tag.trim().removePrefix("v").removePrefix("V") }

        updateDownloadJob = scope.launch {
            // 若已有完整且通过 SHA-256 校验的缓存包，直接回调安装
            val existingVerified = findVerifiedCachedApk(asset, remoteVersion)
            if (existingVerified != null) {
                val len = existingVerified.length()
                _uiState.update { state ->
                    state.copy(
                        update = state.update.copy(
                            downloading = false,
                            downloadProgress = 1f,
                            downloadedBytes = len,
                            totalBytes = len,
                            downloadedApkPath = existingVerified.absolutePath,
                            errorMessage = null,
                            statusMessage = "已复用本地校验通过的安装包",
                        ),
                    )
                }
                onReadyToInstall?.let { cb -> withContext(callbackDispatcher) { cb(existingVerified) } }
                return@launch
            }

            _uiState.update { state ->
                state.copy(
                    update = state.update.copy(
                        downloading = true,
                        downloadProgress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = asset.sizeBytes.coerceAtLeast(0L),
                        errorMessage = null,
                        statusMessage = "正在下载安装包...",
                    ),
                )
            }

            val manifestUrl = update.resolvedManifestUrl.ifBlank { resolveManifestUrl(serverUrl) }
            val token = runCatching { updateTokenStore.readToken() }.getOrNull()
            val localProxyPort = resolveRunningLocalProxyPort()
            val cacheDir = updateCacheDirProvider()

            try {
                val dlResult = updateClient.downloadApk(
                    manifestUrl = manifestUrl,
                    asset = asset,
                    version = remoteVersion,
                    token = token,
                    localProxyPort = localProxyPort,
                    cacheDir = cacheDir,
                    onProgress = { downloaded, total ->
                        val effectiveTotal = total.coerceAtLeast(asset.sizeBytes.coerceAtLeast(0L))
                        val progress = if (effectiveTotal > 0L) {
                            (downloaded.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        _uiState.update { state ->
                            if (!state.update.downloading) return@update state
                            state.copy(
                                update = state.update.copy(
                                    downloadedBytes = downloaded,
                                    totalBytes = effectiveTotal,
                                    downloadProgress = progress,
                                ),
                            )
                        }
                    },
                )

                dlResult.fold(
                    onSuccess = { downloaded ->
                        _uiState.update { state ->
                            state.copy(
                                update = state.update.copy(
                                    downloading = false,
                                    downloadProgress = 1f,
                                    downloadedBytes = downloaded.sizeBytes,
                                    totalBytes = downloaded.sizeBytes,
                                    downloadedApkPath = downloaded.file.absolutePath,
                                    viaProxy = downloaded.viaProxy,
                                    errorMessage = null,
                                    statusMessage = if (downloaded.reusedCache) {
                                        "已复用本地校验通过的安装包"
                                    } else {
                                        "安装包下载并校验完成"
                                    },
                                ),
                            )
                        }
                        showToast(
                            if (downloaded.reusedCache) {
                                "安装包已就绪，正在拉起安装器"
                            } else {
                                "下载并校验完成，正在拉起安装器"
                            },
                        )
                        onReadyToInstall?.let { cb ->
                            withContext(callbackDispatcher) { cb(downloaded.file) }
                        }
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        val msg = err.message?.trim().orEmpty().ifEmpty { "下载安装包失败" }
                        _uiState.update { state ->
                            state.copy(
                                update = state.update.copy(
                                    downloading = false,
                                    downloadProgress = 0f,
                                    errorMessage = msg,
                                    statusMessage = null,
                                ),
                            )
                        }
                        showToast(msg, isError = true)
                    },
                )
            } catch (ce: CancellationException) {
                _uiState.update { state ->
                    state.copy(
                        update = state.update.copy(
                            downloading = false,
                            downloadProgress = 0f,
                            downloadedBytes = 0L,
                            statusMessage = "已取消下载",
                        ),
                    )
                }
                throw ce
            } finally {
                updateDownloadJob = null
            }
        }
    }

    /**
     * 取消正在进行的更新安装包下载任务，并由下载客户端清理未完成的 `.part` 文件。
     */
    fun cancelUpdateDownload() {
        val hadActive = updateDownloadJob != null || _uiState.value.update.downloading
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        if (hadActive) {
            _uiState.update { state ->
                state.copy(
                    update = state.update.copy(
                        downloading = false,
                        downloadProgress = 0f,
                        downloadedBytes = 0L,
                        statusMessage = "已取消下载",
                    ),
                )
            }
            showToast("已取消更新下载")
        }
    }

    private fun resolveRunningLocalProxyPort(): Int? {
        val state = _uiState.value
        if (!state.status.running) return null
        return state.status.mixedPort.takeIf { it in 1..65535 }
            ?: state.config.mixedPort.takeIf { it in 1..65535 }
    }

    private fun findVerifiedCachedApk(
        asset: com.mihomoturbo.phone.update.UpdateAsset,
        version: String,
    ): File? {
        val expectedSha = asset.sha256.trim()
        if (!isValidSha256Hex(expectedSha)) return null
        val updatesDir = File(updateCacheDirProvider(), HttpAppUpdateClient.UPDATES_SUBDIR)
        val candidate = File(updatesDir, sanitizeApkFileName(asset, version))
        if (!candidate.isFile || candidate.length() <= 0L) return null
        if (asset.sizeBytes > 0L && candidate.length() != asset.sizeBytes) return null
        val actualSha = runCatching { computeFileSha256(candidate) }.getOrNull() ?: return null
        return if (actualSha.equals(expectedSha, ignoreCase = true)) candidate else null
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
                    is CoreEvent.DiagnosticsProgress -> handleDiagnosticsProgressEvent(event.event)
                    is CoreEvent.Unknown -> Unit
                }
            }
        }
    }

    private fun handleDiagnosticsProgressEvent(event: DiagnosticsProgressEvent) {
        val runId = event.runId.trim()
        if (runId.isEmpty()) return
        val stage = event.stage.trim().lowercase()
        _uiState.update { state ->
            val diag = state.diagnostics
            when (stage) {
                "site" -> {
                    if (diag.activeSiteRunId != runId) return@update state
                    val nextLive = if (event.siteItem != null) {
                        val key = event.siteItem.id.ifBlank { event.siteItem.host }
                        if (key.isNotBlank()) diag.liveSiteItems + (key to event.siteItem) else diag.liveSiteItems
                    } else {
                        diag.liveSiteItems
                    }
                    val nextCompleted = maxOf(diag.siteCompletedCount, event.completed, nextLive.size)
                    val nextTotal = if (event.total > 0) event.total else diag.siteTotalCount
                    state.copy(
                        diagnostics = diag.copy(
                            liveSiteItems = nextLive,
                            siteCompletedCount = nextCompleted,
                            siteTotalCount = nextTotal,
                        ),
                    )
                }

                "exit_ip", "ai" -> {
                    if (diag.activeExitRunId != runId) return@update state
                    state.copy(
                        diagnostics = diag.copy(
                            exitProgressMessage = event.message.ifBlank { diag.exitProgressMessage },
                        ),
                    )
                }

                "streaming" -> {
                    if (diag.activeStreamingRunId != runId) return@update state
                    state.copy(
                        diagnostics = diag.copy(
                            streamingProgressMessage = event.message.ifBlank { diag.streamingProgressMessage },
                        ),
                    )
                }

                else -> state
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

    private suspend fun refreshDiagTargetsInternal() {
        gateway.call<List<DiagnosticsTargetOption>>(RpcMethods.DIAG_LIST_TARGETS).onSuccess { options ->
            _uiState.update { state ->
                state.copy(diagnostics = reconcileDiagTargetOptions(state.diagnostics, options))
            }
        }
    }

    private fun reconcileDiagTargetOptions(
        current: DiagnosticsUiState,
        options: List<DiagnosticsTargetOption>,
    ): DiagnosticsUiState {
        if (options.isEmpty()) {
            return current.copy(
                targetOptions = emptyList(),
                selectedTargetId = "",
                selectedTargetName = "",
            )
        }
        val matched = if (current.selectedTargetId.isNotBlank()) {
            options.firstOrNull {
                it.id == current.selectedTargetId && it.kind.equals(current.selectedTargetType, ignoreCase = true)
            } ?: options.firstOrNull { it.id == current.selectedTargetId }
        } else {
            null
        }
        val chosen = matched ?: options.first()
        return current.copy(
            targetOptions = options,
            selectedTargetId = chosen.id,
            selectedTargetName = chosen.name,
            selectedTargetType = if (chosen.kind.equals("vpn", ignoreCase = true)) "vpn" else "node",
        )
    }

    companion object {
        const val MAX_TRAFFIC_HISTORY = 60
        const val MAX_LOG_ENTRIES = 300
        const val MAX_CUSTOM_SITE_RESULTS = 10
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
                updateServerUrl = next.updateServerUrl,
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
