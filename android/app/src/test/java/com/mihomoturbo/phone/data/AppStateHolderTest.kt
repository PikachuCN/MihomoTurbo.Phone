package com.mihomoturbo.phone.data

import android.content.Intent
import com.mihomoturbo.phone.core.ClearLogsResult
import com.mihomoturbo.phone.core.CoreEvent
import com.mihomoturbo.phone.core.CoreGateway
import com.mihomoturbo.phone.core.CoreJson
import com.mihomoturbo.phone.core.GeoDBStatus
import com.mihomoturbo.phone.core.InitResult
import com.mihomoturbo.phone.core.MemoryStats
import com.mihomoturbo.phone.core.MobileConfig
import com.mihomoturbo.phone.core.ProxyDelayResult
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.ProxyItemView
import com.mihomoturbo.phone.core.ProxyLogBatch
import com.mihomoturbo.phone.core.ProxyLogEntry
import com.mihomoturbo.phone.core.ProxyRuntimeStatus
import com.mihomoturbo.phone.core.ProxyTrafficSample
import com.mihomoturbo.phone.core.RealSpeedRecord
import com.mihomoturbo.phone.core.ResetRealSpeedsResult
import com.mihomoturbo.phone.core.RpcEnvelope
import com.mihomoturbo.phone.core.RpcMethods
import com.mihomoturbo.phone.core.SelectProxyRequest
import com.mihomoturbo.phone.core.SetModeRequest
import com.mihomoturbo.phone.core.SubscriptionListResult
import com.mihomoturbo.phone.core.SubscriptionSource
import com.mihomoturbo.phone.core.TestGroupDelayRequest
import com.mihomoturbo.phone.core.TestNodeDelayRequest
import com.mihomoturbo.phone.core.ToggleVPNRequest
import com.mihomoturbo.phone.core.VPNProfileSummary
import com.mihomoturbo.phone.core.VPNRuntimeInfo
import com.mihomoturbo.phone.core.VPNStatusUpdate
import com.mihomoturbo.phone.core.VaultKeyResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppStateHolderTest {

    @Test
    fun initialize_loadsInitialSnapshotsAndZeroesMasterKey() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val providedKey = ByteArray(32) { (it + 1).toByte() }

        val holder = AppStateHolder(
            gateway = gateway,
            dataDirProvider = { "/tmp/data" },
            bundledGeoPathProvider = { "/tmp/geo/Country.mmdb" },
            masterKeyProvider = { VaultKeyResult(masterKey = providedKey) },
            serviceController = controller,
            scope = TestScope(dispatcher),
            callbackDispatcher = dispatcher,
        )

        val ok = holder.ensureInitialized()
        advanceUntilIdle()

        assertTrue(ok)
        assertEquals(32, gateway.receivedMasterKeySize)
        assertTrue("主密钥在注入后应被原地清零", providedKey.all { it == 0.toByte() })

        val state = holder.uiState.value
        assertTrue(state.initialized)
        assertTrue(state.usingKeystoreVault)
        assertNull(state.initError)
        assertEquals(1, state.groups.size)
        assertEquals("香港 01", state.groups.first().now)
        assertEquals(1, state.subscriptions.size)
        assertEquals(1, state.vpns.size)
        assertTrue(state.geoStatus.ready)
        assertTrue(controller.tileSyncCount >= 1)
    }

    @Test
    fun events_updateTrafficLogsVpnStatusAndRealSpeedPeakFeedback() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        advanceUntilIdle()

        // 1. 实时流量推送（验证 60 条上限与活跃连接/RSS 更新）
        for (i in 1..65) {
            gateway.emit(
                CoreEvent.ProxyTraffic(
                    ProxyTrafficSample(
                        timestamp = "t-$i",
                        upBps = i * 100L,
                        downBps = i * 1024L,
                        activeConnections = i,
                        memoryRssBytes = 32_000_000L + i,
                    ),
                ),
            )
        }
        advanceUntilIdle()

        val afterTraffic = holder.uiState.value
        assertEquals(AppStateHolder.MAX_TRAFFIC_HISTORY, afterTraffic.trafficHistory.size)
        assertEquals(65 * 1024L, afterTraffic.latestTraffic.downBps)
        assertEquals(65, afterTraffic.status.activeConnections)
        assertEquals(32_000_065L, afterTraffic.status.memoryStats.processRssBytes)

        // 2. VPN 状态推送（Tailscale authUrl 实时回传）
        gateway.emit(
            CoreEvent.VpnStatus(
                VPNStatusUpdate(
                    profileId = "vpn-ts-1",
                    runtime = VPNRuntimeInfo(
                        state = "auth_required",
                        authUrl = "https://login.tailscale.com/a/live-auth",
                        lastMessage = "请在浏览器完成授权登录",
                    ),
                    timestamp = "2026-12-02T10:10:00Z",
                ),
            ),
        )
        advanceUntilIdle()

        val vpn = holder.uiState.value.vpns.first { it.id == "vpn-ts-1" }
        assertEquals("auth_required", vpn.runtime.state)
        assertEquals("https://login.tailscale.com/a/live-auth", vpn.runtime.authUrl)

        // 3. 实测峰值网速反哺到对应节点卡片
        gateway.emit(
            CoreEvent.RealSpeedPeak(
                RealSpeedRecord(
                    nodeId = "node-hk-1",
                    proxyName = "香港 01",
                    downloadMbps = 186.4,
                    uploadMbps = 42.8,
                    observedAt = "2026-12-02T10:11:00Z",
                ),
            ),
        )
        advanceUntilIdle()

        val hkNode = holder.uiState.value.groups.first().items.first { it.nodeId == "node-hk-1" }
        assertEquals(186.4, hkNode.realPeakDownloadMbps, 0.001)
        assertEquals(42.8, hkNode.realPeakUploadMbps, 0.001)
        assertEquals("2026-12-02T10:11:00Z", hkNode.realPeakAt)

        // 4. 日志批量推送与去重
        gateway.emit(
            CoreEvent.ProxyLogs(
                ProxyLogBatch(
                    entries = listOf(
                        ProxyLogEntry(id = 10, timestamp = "10:12:00", level = "info", payload = "line 10"),
                        ProxyLogEntry(id = 11, timestamp = "10:12:01", level = "warning", payload = "line 11"),
                    ),
                ),
            ),
        )
        gateway.emit(
            CoreEvent.ProxyLogs(
                ProxyLogBatch(
                    entries = listOf(
                        ProxyLogEntry(id = 11, timestamp = "10:12:01", level = "warning", payload = "line 11"),
                    ),
                ),
            ),
        )
        advanceUntilIdle()
        assertEquals(2, holder.uiState.value.logs.count { it.id >= 10L })
    }

    @Test
    fun modeAndNodeSelectionAndDelayTestingUpdateStateImmediately() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        holder.startCoreFromService(tunFd = 15)
        advanceUntilIdle()
        assertTrue(holder.uiState.value.status.running)
        assertTrue(holder.uiState.value.status.tunActive)

        // 切换模式
        holder.setMode("global")
        advanceUntilIdle()
        assertEquals("global", holder.uiState.value.status.mode)
        assertEquals("global", holder.uiState.value.config.mode)

        // 切换策略组节点
        holder.selectProxy("节点选择", "日本 02")
        advanceUntilIdle()
        val group = holder.uiState.value.groups.first { it.name == "节点选择" }
        assertEquals("日本 02", group.now)
        assertTrue(group.items.first { it.name == "日本 02" }.selected)
        assertFalse(group.items.first { it.name == "香港 01" }.selected)
        assertEquals("日本 02", holder.uiState.value.config.selectedNodes["节点选择"])
        assertEquals("日本 02", holder.uiState.value.status.selectedNode)

        // 单节点测速与整组测速
        holder.testNodeDelay("香港 01")
        advanceUntilIdle()
        assertTrue(holder.uiState.value.testingNodes.isEmpty())
        assertEquals(35, holder.uiState.value.groups.first().items.first { it.name == "香港 01" }.delayMs)

        holder.testGroupDelay("节点选择")
        advanceUntilIdle()
        assertNull(holder.uiState.value.testingGroup)
        assertEquals(52, holder.uiState.value.groups.first().items.first { it.name == "日本 02" }.delayMs)

        // 一键释放内存
        holder.optimizeMemory("manual")
        advanceUntilIdle()
        assertEquals("manual", holder.uiState.value.status.memoryStats.lastTrimReason)
        assertNotNull(holder.uiState.value.toastEvent)

        // 清空实测峰值
        holder.resetRealSpeeds()
        advanceUntilIdle()
        assertEquals(0.0, holder.uiState.value.groups.first().items.first().realPeakDownloadMbps, 0.001)
    }

    @Test
    fun configChangeWhileRunningTriggersTunReloadWhenPerAppChanges() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        holder.startCoreFromService(tunFd = 21)
        advanceUntilIdle()

        holder.setPerAppConfig("disallow", listOf("com.example.bank"))
        advanceUntilIdle()

        assertEquals("disallow", holder.uiState.value.config.perAppMode)
        assertEquals(listOf("com.example.bank"), holder.uiState.value.config.perAppPackages)
        assertEquals(1, controller.reloadCount)

        // 切换主题不需要重建 TUN
        holder.setThemeMode("dark")
        advanceUntilIdle()
        assertEquals("dark", holder.uiState.value.config.themeMode)
        assertEquals(1, controller.reloadCount)

        // 切换 VPN 开关
        holder.toggleVpn("vpn-ts-1", enabled = false)
        advanceUntilIdle()
        assertFalse(holder.uiState.value.vpns.first { it.id == "vpn-ts-1" }.enabled)
    }

    private fun createHolder(
        gateway: FakeCoreGateway,
        controller: FakeServiceController,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): AppStateHolder {
        return AppStateHolder(
            gateway = gateway,
            dataDirProvider = { "/tmp/data" },
            bundledGeoPathProvider = { "/tmp/geo/Country.mmdb" },
            masterKeyProvider = { VaultKeyResult(masterKey = ByteArray(32) { 7 }) },
            serviceController = controller,
            scope = TestScope(dispatcher),
            callbackDispatcher = dispatcher,
        )
    }

    private class FakeServiceController : CoreServiceController {
        var startCount = 0
        var stopCount = 0
        var reloadCount = 0
        var tileSyncCount = 0
        var pendingPermissionIntent: Intent? = null

        override fun prepareVpnIntent(): Intent? = pendingPermissionIntent
        override fun startService() { startCount++ }
        override fun stopService() { stopCount++ }
        override fun reloadService() { reloadCount++ }
        override fun syncTile() { tileSyncCount++ }
    }

    private class FakeCoreGateway : CoreGateway {
        private val _events = MutableSharedFlow<CoreEvent>(
            replay = 0,
            extraBufferCapacity = 128,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        override val events: SharedFlow<CoreEvent> = _events.asSharedFlow()

        var receivedMasterKeySize: Int = 0
        var config: MobileConfig = MobileConfig()
        var status: ProxyRuntimeStatus = ProxyRuntimeStatus(
            running = false,
            mode = "rule",
            activeGroup = "节点选择",
            selectedNode = "香港 01",
            proxyCount = 2,
            groupCount = 1,
            vpnCount = 1,
        )
        var groups: MutableList<ProxyGroupView> = mutableListOf(
            ProxyGroupView(
                name = "节点选择",
                type = "Selector",
                now = "香港 01",
                all = listOf("香港 01", "日本 02"),
                items = listOf(
                    ProxyItemView(
                        name = "香港 01",
                        displayName = "香港 01",
                        type = "Hysteria2",
                        shortProtocol = "HY2",
                        kind = "direct",
                        nodeId = "node-hk-1",
                        countryCode = "HK",
                        countryName = "香港",
                        selected = true,
                    ),
                    ProxyItemView(
                        name = "日本 02",
                        displayName = "日本 02",
                        type = "VLESS",
                        shortProtocol = "VLESS",
                        kind = "direct",
                        nodeId = "node-jp-2",
                        countryCode = "JP",
                        countryName = "日本",
                        selected = false,
                    ),
                ),
                iconKey = "globe",
            ),
        )
        var vpns: MutableList<VPNProfileSummary> = mutableListOf(
            VPNProfileSummary(
                id = "vpn-ts-1",
                name = "家庭 Tailscale",
                protocol = "tailscale",
                enabled = true,
                endpointSummary = "phone",
                runtime = VPNRuntimeInfo(state = "idle"),
            ),
        )
        var subs: MutableList<SubscriptionSource> = mutableListOf(
            SubscriptionSource(
                id = "sub-1",
                name = "测试订阅",
                type = "url",
                url = "https://example.com/sub",
                enabled = true,
                nodeCount = 2,
                rawNodeCount = 2,
            ),
        )

        fun emit(event: CoreEvent) {
            _events.tryEmit(event)
        }

        override suspend fun init(
            dataDir: String,
            bundledGeoPath: String,
            vaultMasterKey: ByteArray?,
        ): Result<InitResult> {
            receivedMasterKeySize = vaultMasterKey?.size ?: 0
            return Result.success(
                InitResult(
                    dataDir = dataDir,
                    homeDir = "$dataDir/mihomo",
                    usingKeystoreVault = receivedMasterKeySize == 32,
                    status = status,
                    config = config,
                    geoStatus = GeoDBStatus(ready = true, sizeBytes = 233948, isFullDb = false, message = "轻量 CN 库"),
                    subscriptionCount = subs.size,
                    nodeCount = 2,
                    vpnCount = vpns.size,
                ),
            )
        }

        override suspend fun startCore(tunFd: Int): Result<ProxyRuntimeStatus> {
            status = status.copy(running = true, starting = false, tunActive = tunFd > 0)
            return Result.success(status)
        }

        override suspend fun stopCore(): Result<ProxyRuntimeStatus> {
            status = status.copy(running = false, starting = false, tunActive = false)
            return Result.success(status)
        }

        override suspend fun callRaw(method: String, payloadJson: String): String {
            return when (method) {
                RpcMethods.GET_STATUS -> ok(ProxyRuntimeStatus.serializer(), status)
                RpcMethods.GET_CONFIG -> ok(MobileConfig.serializer(), config)
                RpcMethods.SAVE_CONFIG -> {
                    config = CoreJson.decodeFromString(MobileConfig.serializer(), payloadJson)
                    ok(MobileConfig.serializer(), config)
                }
                RpcMethods.LIST_GROUPS -> ok(ListSerializer(ProxyGroupView.serializer()), groups)
                RpcMethods.LIST_SUBSCRIPTIONS -> ok(
                    SubscriptionListResult.serializer(),
                    SubscriptionListResult(
                        subscriptions = subs,
                        nodeCount = 2,
                        rawNodeCount = 2,
                    ),
                )
                RpcMethods.LIST_VPNS -> ok(ListSerializer(VPNProfileSummary.serializer()), vpns)
                RpcMethods.GET_TRAFFIC_HISTORY -> ok(ListSerializer(ProxyTrafficSample.serializer()), emptyList())
                RpcMethods.GET_LOGS -> ok(ListSerializer(ProxyLogEntry.serializer()), emptyList())
                RpcMethods.CLEAR_LOGS -> ok(ClearLogsResult.serializer(), ClearLogsResult(cleared = true))
                RpcMethods.GET_GEO_STATUS -> ok(
                    GeoDBStatus.serializer(),
                    GeoDBStatus(ready = true, sizeBytes = 233948, isFullDb = false),
                )
                RpcMethods.SET_MODE -> {
                    val req = CoreJson.decodeFromString(SetModeRequest.serializer(), payloadJson)
                    config = config.copy(mode = req.mode)
                    status = status.copy(mode = req.mode)
                    ok(ProxyRuntimeStatus.serializer(), status)
                }
                RpcMethods.SELECT_PROXY -> {
                    val req = CoreJson.decodeFromString(SelectProxyRequest.serializer(), payloadJson)
                    status = status.copy(selectedNode = req.proxy)
                    ok(ProxyRuntimeStatus.serializer(), status)
                }
                RpcMethods.TEST_NODE_DELAY -> {
                    val req = CoreJson.decodeFromString(TestNodeDelayRequest.serializer(), payloadJson)
                    ok(
                        ProxyDelayResult.serializer(),
                        ProxyDelayResult(name = req.name, alive = true, delayMs = 35),
                    )
                }
                RpcMethods.TEST_GROUP_DELAY -> {
                    CoreJson.decodeFromString(TestGroupDelayRequest.serializer(), payloadJson)
                    ok(
                        ListSerializer(ProxyDelayResult.serializer()),
                        listOf(
                            ProxyDelayResult(name = "香港 01", alive = true, delayMs = 35),
                            ProxyDelayResult(name = "日本 02", alive = true, delayMs = 52),
                        ),
                    )
                }
                RpcMethods.OPTIMIZE_MEMORY -> {
                    val stats = MemoryStats(
                        processRssBytes = 28_000_000L,
                        lastTrimReason = "manual",
                        freedBytesEstimate = 4 * 1024 * 1024L,
                    )
                    status = status.copy(memoryStats = stats)
                    ok(MemoryStats.serializer(), stats)
                }
                RpcMethods.RESET_REAL_SPEEDS -> ok(ResetRealSpeedsResult.serializer(), ResetRealSpeedsResult(cleared = true))
                RpcMethods.TOGGLE_VPN -> {
                    val req = CoreJson.decodeFromString(ToggleVPNRequest.serializer(), payloadJson)
                    val idx = vpns.indexOfFirst { it.id == req.id }
                    val updated = vpns[idx].copy(enabled = req.enabled)
                    vpns[idx] = updated
                    ok(VPNProfileSummary.serializer(), updated)
                }
                else -> """{"ok":false,"error":"unhandled method $method"}"""
            }
        }

        private fun <T> ok(serializer: KSerializer<T>, data: T): String {
            return CoreJson.encodeToString(
                RpcEnvelope.serializer(serializer),
                RpcEnvelope(ok = true, data = data),
            )
        }
    }
}
