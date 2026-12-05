package com.mihomoturbo.phone.data

import android.content.Intent
import com.mihomoturbo.phone.core.AIUnlock
import com.mihomoturbo.phone.core.ClearLogsResult
import com.mihomoturbo.phone.core.CoreEvent
import com.mihomoturbo.phone.core.CoreGateway
import com.mihomoturbo.phone.core.CoreJson
import com.mihomoturbo.phone.core.CustomSiteTestRequest
import com.mihomoturbo.phone.core.DiagnosticsProgressEvent
import com.mihomoturbo.phone.core.DiagnosticsRequest
import com.mihomoturbo.phone.core.DiagnosticsTargetOption
import com.mihomoturbo.phone.core.ExitIPInfo
import com.mihomoturbo.phone.core.ExitRiskReport
import com.mihomoturbo.phone.core.GeoDBStatus
import com.mihomoturbo.phone.core.IdRequest
import com.mihomoturbo.phone.core.InitResult
import com.mihomoturbo.phone.core.MemoryStats
import com.mihomoturbo.phone.core.MobileAppearanceConfig
import com.mihomoturbo.phone.core.MobileConfig
import com.mihomoturbo.phone.core.ProbeVPNRequest
import com.mihomoturbo.phone.core.PromoteVPNPushedRoutesRequest
import com.mihomoturbo.phone.core.PromoteVPNPushedRoutesResult
import com.mihomoturbo.phone.core.ProxyDelayResult
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.ProxyItemView
import com.mihomoturbo.phone.core.ProxyLogBatch
import com.mihomoturbo.phone.core.ProxyLogEntry
import com.mihomoturbo.phone.core.ProxyRuntimeStatus
import com.mihomoturbo.phone.core.ProxyTrafficSample
import com.mihomoturbo.phone.core.RealSpeedRecord
import com.mihomoturbo.phone.core.ResetRealSpeedsResult
import com.mihomoturbo.phone.core.RouteMatchInfo
import com.mihomoturbo.phone.core.RpcEnvelope
import com.mihomoturbo.phone.core.RpcMethods
import com.mihomoturbo.phone.core.SelectProxyRequest
import com.mihomoturbo.phone.core.SetGroupStrategyRequest
import com.mihomoturbo.phone.core.SetGroupStrategyResult
import com.mihomoturbo.phone.core.SetModeRequest
import com.mihomoturbo.phone.core.SiteConnectivityReport
import com.mihomoturbo.phone.core.SiteRouteItem
import com.mihomoturbo.phone.core.StreamingReport
import com.mihomoturbo.phone.core.StreamingUnlock
import com.mihomoturbo.phone.core.SubscriptionListResult
import com.mihomoturbo.phone.core.SubscriptionSource
import com.mihomoturbo.phone.core.SyncVPNPushedRoutesResult
import com.mihomoturbo.phone.core.TestGroupDelayRequest
import com.mihomoturbo.phone.core.TestNodeDelayRequest
import com.mihomoturbo.phone.core.ToggleVPNRequest
import com.mihomoturbo.phone.core.UnlockStatus
import com.mihomoturbo.phone.core.VPNProbeResult
import com.mihomoturbo.phone.core.VPNProfileDetail
import com.mihomoturbo.phone.core.VPNProfileRecord
import com.mihomoturbo.phone.core.VPNProfileSummary
import com.mihomoturbo.phone.core.VPNPushedState
import com.mihomoturbo.phone.core.VPNRoutingConfig
import com.mihomoturbo.phone.core.VPNRuntimeInfo
import com.mihomoturbo.phone.core.VPNStaticRoute
import com.mihomoturbo.phone.core.VPNStatusUpdate
import com.mihomoturbo.phone.core.VaultKeyResult
import kotlinx.coroutines.CompletableDeferred
import com.mihomoturbo.phone.ui.theme.DEFAULT_SKIN_ID
import com.mihomoturbo.phone.ui.theme.GLASS_PRESET_BALANCED
import com.mihomoturbo.phone.ui.theme.GLASS_PRESET_CLEAR
import com.mihomoturbo.phone.ui.theme.GLASS_PRESET_CUSTOM
import com.mihomoturbo.phone.ui.theme.GLASS_PRESET_FROSTED
import com.mihomoturbo.phone.ui.theme.SKIN_ID_AMBER
import com.mihomoturbo.phone.ui.theme.SKIN_ID_AURORA
import com.mihomoturbo.phone.ui.theme.SKIN_ID_EMERALD
import com.mihomoturbo.phone.ui.theme.SURFACE_MATERIAL_GLASS
import com.mihomoturbo.phone.ui.theme.SURFACE_MATERIAL_MICA
import com.mihomoturbo.phone.ui.theme.SURFACE_MATERIAL_SOLID
import com.mihomoturbo.phone.update.ApkDownloadResult
import com.mihomoturbo.phone.update.HttpAppUpdateClient
import com.mihomoturbo.phone.update.ManifestFetchResult
import com.mihomoturbo.phone.update.UpdateAsset
import com.mihomoturbo.phone.update.UpdateClient
import com.mihomoturbo.phone.update.UpdateManifest
import com.mihomoturbo.phone.update.UpdateTokenAction
import com.mihomoturbo.phone.update.UpdateTokenRepository
import com.mihomoturbo.phone.update.bytesToLowerHex
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class AppStateHolderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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
    fun setGroupStrategy_supportsAllFivePresetsAndUpdatesToast() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        advanceUntilIdle()

        val cases = listOf(
            "fine_grained" to "已切换至精细场景分流",
            "overseas_only" to "已切换至仅代理海外（黑名单）",
            "minimal" to "已切换至精简绕过大陆",
            "subscription" to "已切换至订阅原始分组",
            "smart" to "已切换至智能分流（绕过大陆）",
        )
        for ((strategy, expectedToast) in cases) {
            holder.setGroupStrategy(strategy, if (strategy == "subscription") "sub-1" else "")
            advanceUntilIdle()
            val state = holder.uiState.value
            assertEquals(strategy, state.config.groupStrategy)
            assertEquals(strategy, state.status.groupStrategyActive)
            assertEquals(expectedToast, state.toastEvent?.message)
            assertFalse(state.toastEvent?.isError ?: true)
        }
    }

    @Test
    fun events_updateTrafficLogsVpnStatusAndRealSpeedPeakFeedback() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        advanceUntilIdle()

        // 1. 实时流量推送（验证 60 条上限与活跃连接/Go 内存/PSS/RSS 更新）
        for (i in 1..65) {
            gateway.emit(
                CoreEvent.ProxyTraffic(
                    ProxyTrafficSample(
                        timestamp = "t-$i",
                        upBps = i * 100L,
                        downBps = i * 1024L,
                        activeConnections = i,
                        memoryRssBytes = 32_000_000L + i,
                        memoryGoBytes = 18_000_000L + i,
                        memoryPssBytes = if (i % 5 == 0) 24_000_000L + i else 0L,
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
        assertEquals(18_000_065L, afterTraffic.status.memoryStats.goRuntimeBytes)
        assertEquals(24_000_065L, afterTraffic.status.memoryStats.processPssBytes)

        // 当后续采样未刷新 PSS（memoryPssBytes=0）时，不应清空既有 processPssBytes
        gateway.emit(
            CoreEvent.ProxyTraffic(
                ProxyTrafficSample(
                    timestamp = "t-66",
                    upBps = 200L,
                    downBps = 4096L,
                    activeConnections = 12,
                    memoryRssBytes = 33_000_000L,
                    memoryGoBytes = 19_500_000L,
                    memoryPssBytes = 0L,
                ),
            ),
        )
        advanceUntilIdle()

        val afterPartialTraffic = holder.uiState.value
        assertEquals(33_000_000L, afterPartialTraffic.status.memoryStats.processRssBytes)
        assertEquals(19_500_000L, afterPartialTraffic.status.memoryStats.goRuntimeBytes)
        assertEquals(24_000_065L, afterPartialTraffic.status.memoryStats.processPssBytes)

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
        assertEquals(16_000_000L, holder.uiState.value.status.memoryStats.goRuntimeBytes)
        assertEquals(22_000_000L, holder.uiState.value.status.memoryStats.processPssBytes)
        assertEquals(16_000_000L, holder.uiState.value.latestTraffic.memoryGoBytes)
        assertEquals(22_000_000L, holder.uiState.value.latestTraffic.memoryPssBytes)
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

    @Test
    fun syncAndPromoteVpnPushedRoutesAndStatusEventRefreshCachedPush() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        advanceUntilIdle()

        // 1. 主动拉取推送路由并自动刷新列表与状态
        var syncCallbackResult: Result<SyncVPNPushedRoutesResult>? = null
        holder.syncVpnPushedRoutes("vpn-ts-1") { syncCallbackResult = it }
        advanceUntilIdle()

        assertTrue(holder.uiState.value.syncingPushedVpnIds.isEmpty())
        assertNotNull(syncCallbackResult)
        assertTrue(syncCallbackResult!!.isSuccess)
        assertEquals(listOf("172.20.0.0/16"), syncCallbackResult!!.getOrThrow().pushed.routes)
        assertEquals(listOf("172.20.0.0/16"), holder.uiState.value.vpns.first().cachedPush?.routes)
        assertEquals(3, holder.uiState.value.status.vpnRuleCount)
        assertNotNull(holder.uiState.value.toastEvent)

        // 2. 一键固化推送路由至静态路由表
        var promoteCallbackResult: Result<PromoteVPNPushedRoutesResult>? = null
        holder.promoteVpnPushedRoutes("vpn-ts-1", includeDns = true) { promoteCallbackResult = it }
        advanceUntilIdle()

        assertNotNull(promoteCallbackResult)
        assertTrue(promoteCallbackResult!!.isSuccess)
        assertEquals(1, promoteCallbackResult!!.getOrThrow().addedRoutes)
        assertEquals(1, promoteCallbackResult!!.getOrThrow().addedDns)
        assertTrue(gateway.lastPromoteIncludeDns == true)
        assertEquals(
            listOf("172.20.0.0/16"),
            holder.uiState.value.vpns.first().routing.staticRoutes.map { it.cidr },
        )

        // 3. 被动收到 VPNStatusUpdate 且 pushedRoutes 变化时触发轻量 refreshVpnsInternal 同步缓存与冲突
        val listCallsBefore = gateway.listVpnsCallCount
        gateway.vpns[0] = gateway.vpns[0].copy(
            cachedPush = VPNPushedState(routes = listOf("10.99.0.0/16"), dns = listOf("10.99.0.53")),
            routingConflicts = listOf("检测到网段重叠"),
        )
        gateway.emit(
            CoreEvent.VpnStatus(
                VPNStatusUpdate(
                    profileId = "vpn-ts-1",
                    runtime = VPNRuntimeInfo(
                        state = "connected",
                        assignedIps = listOf("10.8.0.8/24"),
                        pushedRoutes = listOf("10.99.0.0/16"),
                        pushedDns = listOf("10.99.0.53"),
                    ),
                    timestamp = "2026-12-02T11:30:00Z",
                ),
            ),
        )
        advanceUntilIdle()

        assertTrue(gateway.listVpnsCallCount > listCallsBefore)
        val refreshedVpn = holder.uiState.value.vpns.first { it.id == "vpn-ts-1" }
        assertEquals(listOf("10.99.0.0/16"), refreshedVpn.cachedPush?.routes)
        assertEquals(listOf("检测到网段重叠"), refreshedVpn.routingConflicts)
    }

    @Test
    fun probeVpnWakeModeShowsGuidanceWithoutFakeRtt() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        advanceUntilIdle()

        holder.probeVpn("vpn-ts-1")
        advanceUntilIdle()

        val toast = holder.uiState.value.toastEvent
        assertNotNull(toast)
        assertFalse(toast!!.isError)
        assertTrue(toast.message.contains("ZeroTier 隧道已就绪"))
        assertFalse(toast.message.contains("ms"))
    }

    @Test
    fun appearanceCache_hydratesInitialFrameAndSyncsWithCore() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val cachedAppearance = MobileAppearanceConfig(
            activeSkinId = SKIN_ID_AURORA,
            surfaceMaterial = SURFACE_MATERIAL_GLASS,
            glassPreset = GLASS_PRESET_CLEAR,
            scrimOpacity = 20,
            glassTransparency = 72,
            cardRadiusDp = 15,
        )
        val cache = FakeAppearanceSnapshotCache(initial = "dark" to cachedAppearance)

        // Go 侧返回权威配置（emerald-depth / light）
        gateway.config = MobileConfig(
            themeMode = "light",
            appearance = MobileAppearanceConfig(
                activeSkinId = SKIN_ID_EMERALD,
                surfaceMaterial = SURFACE_MATERIAL_MICA,
                glassPreset = GLASS_PRESET_FROSTED,
                scrimOpacity = 50,
                glassTransparency = 32,
                cardRadiusDp = 14,
            ),
        )

        val holder = createHolder(gateway, controller, dispatcher, appearanceCache = cache)

        // 冷启动初始化前应立即呈现缓存中的主题与皮肤防闪烁
        assertEquals("dark", holder.uiState.value.config.themeMode)
        assertEquals(cachedAppearance, holder.uiState.value.config.appearance)

        holder.ensureInitialized()
        advanceUntilIdle()

        // 初始化后以 Go 侧 config.json 为权威并回写缓存
        assertEquals("light", holder.uiState.value.config.themeMode)
        assertEquals(SKIN_ID_EMERALD, holder.uiState.value.config.appearance.activeSkinId)
        assertEquals("light", cache.lastSaved?.first)
        assertEquals(SKIN_ID_EMERALD, cache.lastSaved?.second?.activeSkinId)
    }

    @Test
    fun appearanceActions_handleSkinLinkageDebounceResetAndSkipRedundantCoreCalls() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val cache = FakeAppearanceSnapshotCache()
        val holder = createHolder(gateway, controller, dispatcher, appearanceCache = cache)

        holder.ensureInitialized()
        holder.startCoreFromService(tunFd = 18)
        advanceUntilIdle()

        val statusCallsBefore = gateway.getStatusCallCount
        val tileSyncsBefore = controller.tileSyncCount
        val reloadBefore = controller.reloadCount

        // 1. 先切到纯色，再切非默认皮肤应自动升级液态玻璃并套用目标皮肤默认预设
        holder.setSurfaceMaterial(SURFACE_MATERIAL_SOLID)
        assertEquals(SURFACE_MATERIAL_SOLID, holder.uiState.value.config.appearance.surfaceMaterial)
        advanceUntilIdle()

        holder.selectSkin(SKIN_ID_AURORA)
        assertEquals(SKIN_ID_AURORA, holder.uiState.value.config.appearance.activeSkinId)
        assertEquals(SURFACE_MATERIAL_GLASS, holder.uiState.value.config.appearance.surfaceMaterial)
        assertEquals(GLASS_PRESET_CLEAR, holder.uiState.value.config.appearance.glassPreset)
        assertEquals(20, holder.uiState.value.config.appearance.scrimOpacity)
        assertEquals(72, holder.uiState.value.config.appearance.glassTransparency)
        advanceUntilIdle()
        assertEquals(SKIN_ID_AURORA, gateway.config.appearance.activeSkinId)

        // 2. 应用光学预设
        holder.applyGlassPreset(GLASS_PRESET_FROSTED)
        assertEquals(GLASS_PRESET_FROSTED, holder.uiState.value.config.appearance.glassPreset)
        assertEquals(50, holder.uiState.value.config.appearance.scrimOpacity)
        assertEquals(32, holder.uiState.value.config.appearance.glassTransparency)
        advanceUntilIdle()

        // 3. 滑块微调防抖：仅调圆角不改变 preset，拖动遮罩/通透度转 custom 且 220ms 合并为单次落盘
        val saveCountBeforeDrag = gateway.saveConfigCallCount
        holder.updateAppearanceTuning(cardRadiusDp = 16, commitImmediately = false)
        assertEquals(16, holder.uiState.value.config.appearance.cardRadiusDp)
        assertEquals(GLASS_PRESET_FROSTED, holder.uiState.value.config.appearance.glassPreset)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(saveCountBeforeDrag, gateway.saveConfigCallCount)

        holder.updateAppearanceTuning(scrimOpacity = 40, commitImmediately = false)
        assertEquals(40, holder.uiState.value.config.appearance.scrimOpacity)
        assertEquals(GLASS_PRESET_CUSTOM, holder.uiState.value.config.appearance.glassPreset)
        advanceTimeBy(120)
        runCurrent()
        assertEquals(saveCountBeforeDrag, gateway.saveConfigCallCount)

        holder.updateAppearanceTuning(scrimOpacity = 46, glassTransparency = 64, commitImmediately = false)
        assertEquals(46, holder.uiState.value.config.appearance.scrimOpacity)
        assertEquals(64, holder.uiState.value.config.appearance.glassTransparency)
        advanceTimeBy(AppStateHolder.APPEARANCE_DEBOUNCE_MS)
        runCurrent()
        assertEquals(saveCountBeforeDrag + 1, gateway.saveConfigCallCount)
        assertEquals(46, gateway.config.appearance.scrimOpacity)
        assertEquals(64, gateway.config.appearance.glassTransparency)
        assertEquals(16, gateway.config.appearance.cardRadiusDp)

        // 松手立即提交不应等待 220ms
        holder.updateAppearanceTuning(scrimOpacity = 18, commitImmediately = true)
        runCurrent()
        assertEquals(saveCountBeforeDrag + 2, gateway.saveConfigCallCount)
        assertEquals(18, gateway.config.appearance.scrimOpacity)

        // 4. 仅切换主题模式走 saveConfig 时应跳过 GET_STATUS 与 syncTile
        holder.setThemeMode("dark")
        advanceUntilIdle()
        assertEquals("dark", holder.uiState.value.config.themeMode)
        assertEquals("dark", gateway.config.themeMode)

        // 5. 一键恢复默认外观并弹出指定提示
        holder.selectSkin(SKIN_ID_AMBER)
        advanceUntilIdle()
        holder.resetAppearance()
        advanceUntilIdle()
        assertEquals(MobileAppearanceConfig(), holder.uiState.value.config.appearance)
        assertEquals(DEFAULT_SKIN_ID, gateway.config.appearance.activeSkinId)
        assertEquals(GLASS_PRESET_BALANCED, gateway.config.appearance.glassPreset)
        assertEquals("已恢复默认外观", holder.uiState.value.toastEvent?.message)
        assertEquals(MobileAppearanceConfig(), cache.lastSaved?.second)

        // 全程外观与主题变更均未触发多余的 GET_STATUS、reloadService 与 syncTile
        assertEquals(statusCallsBefore, gateway.getStatusCallCount)
        assertEquals(tileSyncsBefore, controller.tileSyncCount)
        assertEquals(reloadBefore, controller.reloadCount)
    }

    @Test
    fun diagnostics_runsFullChecksStreamsProgressFiltersStaleRunIdAndAppliesNode() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        advanceUntilIdle()

        // 1. 初始化后自动加载诊断目标列表
        assertEquals(2, holder.uiState.value.diagnostics.targetOptions.size)
        assertEquals("node-hk-1", holder.uiState.value.diagnostics.selectedTargetId)

        // 2. 一键全测并发拉起 3 个 RPC，并测试流式进度与 runId 防串台
        val siteGate = CompletableDeferred<Unit>()
        gateway.siteCheckGate = siteGate

        holder.runFullDiagnostics()
        runCurrent()

        assertTrue(holder.uiState.value.diagnostics.runningSites)
        val activeRunId = holder.uiState.value.diagnostics.activeSiteRunId
        assertNotNull(activeRunId)
        assertNotNull(holder.uiState.value.diagnostics.exitRiskReport)
        assertNotNull(holder.uiState.value.diagnostics.streamingReport)
        assertEquals(1, gateway.diagExitRiskCallCount)
        assertEquals(1, gateway.diagStreamingCallCount)
        assertEquals(1, gateway.diagSitesCallCount)

        // 错误 runId 的迟到事件必须被忽略
        gateway.emit(
            CoreEvent.DiagnosticsProgress(
                DiagnosticsProgressEvent(
                    runId = "stale-run-999",
                    stage = "site",
                    completed = 1,
                    total = 20,
                    siteItem = SiteRouteItem(id = "stale", name = "陈旧站点", category = "domestic", host = "stale.test", reachable = true),
                ),
            ),
        )
        runCurrent()
        assertTrue(holder.uiState.value.diagnostics.liveSiteItems.isEmpty())

        // 匹配当前 activeRunId 的流式站点事件应实时点亮 liveSiteItems
        gateway.emit(
            CoreEvent.DiagnosticsProgress(
                DiagnosticsProgressEvent(
                    runId = activeRunId!!,
                    stage = "site",
                    completed = 1,
                    total = 20,
                    siteItem = SiteRouteItem(
                        id = "baidu",
                        name = "百度",
                        category = "domestic",
                        host = "www.baidu.com",
                        reachable = true,
                        statusCode = 200,
                        latencyMs = 24.0,
                        route = RouteMatchInfo(mode = "rule", action = "direct", outbound = "DIRECT"),
                        routeHealth = "normal",
                    ),
                ),
            ),
        )
        runCurrent()
        assertEquals(1, holder.uiState.value.diagnostics.liveSiteItems.size)
        assertEquals(1, holder.uiState.value.diagnostics.siteCompletedCount)
        assertTrue(holder.uiState.value.diagnostics.liveSiteItems.containsKey("baidu"))

        // 放行站点总报告后应替换为完整报告并清空 liveSiteItems
        siteGate.complete(Unit)
        advanceUntilIdle()

        val afterFull = holder.uiState.value.diagnostics
        assertFalse(afterFull.runningSites)
        assertTrue(afterFull.liveSiteItems.isEmpty())
        assertNotNull(afterFull.siteReport)
        assertEquals(2, afterFull.siteReport!!.items.size)
        assertEquals(1, afterFull.siteReport!!.warnCount)

        // 3. 隐私打码开关
        assertFalse(afterFull.maskIp)
        holder.toggleDiagMaskIp()
        assertTrue(holder.uiState.value.diagnostics.maskIp)

        // 4. 自定义站点检测与清空
        holder.runCustomSiteCheck("openai.com")
        advanceUntilIdle()
        assertEquals(1, holder.uiState.value.diagnostics.customSiteResults.size)
        assertEquals("openai.com", holder.uiState.value.diagnostics.customSiteResults.first().host)
        holder.clearCustomSiteResults()
        assertTrue(holder.uiState.value.diagnostics.customSiteResults.isEmpty())

        // 5. 指定节点模式切换与一键应用至手动 select 策略组
        holder.setDiagTarget(kind = "node", targetId = "node-jp-2", targetName = "日本 02", targetType = "node")
        assertEquals("node", holder.uiState.value.diagnostics.targetKind)
        assertEquals("node-jp-2", holder.uiState.value.diagnostics.selectedTargetId)

        holder.runExitRiskCheck()
        advanceUntilIdle()
        assertEquals("node", gateway.lastExitRiskReq?.targetKind)
        assertEquals("node-jp-2", gateway.lastExitRiskReq?.targetId)

        holder.applyDiagnosedNode("节点选择", "日本 02")
        advanceUntilIdle()
        val mainGroup = holder.uiState.value.groups.first { it.name == "节点选择" }
        assertEquals("日本 02", mainGroup.now)
        assertEquals("已将「节点选择」切换为「日本 02」", holder.uiState.value.toastEvent?.message)
    }

    @Test
    fun retestSingleSite_preservesDirectAndNodeNotesAndEvaluatesActiveMode() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val holder = createHolder(gateway, controller, dispatcher)

        holder.ensureInitialized()
        holder.startCoreFromService(tunFd = 15)
        advanceUntilIdle()

        holder.runSiteMatrixCheck()
        advanceUntilIdle()

        // 1. direct 模式下单站复测保留 Go 返回的 info / 本机物理直连，不被 evaluatePresetRouteHealth 覆盖
        holder.setDiagTarget(kind = "direct")
        val baiduItem = holder.uiState.value.diagnostics.siteReport!!.items.first { it.id == "baidu" }
        holder.retestSingleSite(baiduItem)
        advanceUntilIdle()

        val afterDirectRetest = holder.uiState.value.diagnostics.siteReport!!.items.first { it.id == "baidu" }
        assertEquals("info", afterDirectRetest.routeHealth)
        assertEquals("本机物理直连", afterDirectRetest.routeNote)

        // 2. node 模式下单站复测保留 Go 返回的 info / 指定节点隔离通道
        holder.setDiagTarget(kind = "node", targetId = "node-jp-2", targetName = "日本 02", targetType = "node")
        val googleItem = holder.uiState.value.diagnostics.siteReport!!.items.first { it.id == "google" }
        holder.retestSingleSite(googleItem)
        advanceUntilIdle()

        val afterNodeRetest = holder.uiState.value.diagnostics.siteReport!!.items.first { it.id == "google" }
        assertEquals("info", afterNodeRetest.routeHealth)
        assertEquals("指定节点隔离通道", afterNodeRetest.routeNote)

        // 3. active + 直连模式下海外预置站点复测标记 warn / 当前处于直连模式
        holder.setDiagTarget(kind = "active")
        gateway.customSiteModeOverride = "direct"
        gateway.customSiteActionOverride = "direct"
        holder.retestSingleSite(googleItem)
        advanceUntilIdle()

        val afterActiveDirectRetest = holder.uiState.value.diagnostics.siteReport!!.items.first { it.id == "google" }
        assertEquals("warn", afterActiveDirectRetest.routeHealth)
        assertEquals("当前处于直连模式", afterActiveDirectRetest.routeNote)
    }

    @Test
    fun update_unconfiguredServerNeverRequestsAndConfiguredColdStartChecksOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val updateClient = FakeUpdateClient()
        val tokenStore = InMemoryUpdateTokenRepository()
        val cacheDir = tempFolder.newFolder("update_unconfigured")

        // 1. 默认未配置升级服务器：冷启动与手动检查均绝不发起网络请求
        val unconfiguredHolder = createHolder(
            gateway = gateway,
            controller = controller,
            dispatcher = dispatcher,
            updateClient = updateClient,
            updateTokenStore = tokenStore,
            updateCacheDir = cacheDir,
        )
        unconfiguredHolder.ensureInitialized()
        advanceUntilIdle()
        assertEquals(0, updateClient.fetchCount)
        assertFalse(unconfiguredHolder.uiState.value.update.hasUpdate)

        unconfiguredHolder.checkForUpdates(silent = false)
        advanceUntilIdle()
        assertEquals(0, updateClient.fetchCount)
        assertTrue(unconfiguredHolder.uiState.value.update.errorMessage?.contains("请先配置") == true)
        assertTrue(unconfiguredHolder.uiState.value.toastEvent?.isError == true)

        // 2. 已配置升级服务器：首次 ensureInitialized 成功后静默检查一次且单进程仅自动触发一次
        val configuredGateway = FakeCoreGateway().apply {
            config = MobileConfig(updateServerUrl = "https://updates.example.com/mihomoturbo")
        }
        val configuredClient = FakeUpdateClient()
        tokenStore.saveToken("startup-secret-token")

        val configuredHolder = createHolder(
            gateway = configuredGateway,
            controller = controller,
            dispatcher = dispatcher,
            updateClient = configuredClient,
            updateTokenStore = tokenStore,
            updateCacheDir = cacheDir,
            appVersionCode = 1001000,
            appVersionName = "1.1.0",
        )
        configuredHolder.ensureInitialized()
        advanceUntilIdle()

        assertEquals(1, configuredClient.fetchCount)
        assertEquals("https://updates.example.com/mihomoturbo", configuredClient.lastServerUrl)
        assertEquals("startup-secret-token", configuredClient.lastToken)
        assertTrue(configuredHolder.uiState.value.update.hasToken)
        assertTrue(configuredHolder.uiState.value.update.hasUpdate)
        assertEquals("1.2.0", configuredHolder.uiState.value.update.manifest?.version)
        assertEquals("arm64-v8a", configuredHolder.uiState.value.update.matchedAsset?.abi)

        // 再次调用 ensureInitialized 不重复静默检查
        configuredHolder.ensureInitialized()
        advanceUntilIdle()
        assertEquals(1, configuredClient.fetchCount)
    }

    @Test
    fun update_saveConfigDoesNotInterruptProxyAndDownloadCancelClearFlowWorks() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeCoreGateway()
        val controller = FakeServiceController()
        val updateClient = FakeUpdateClient()
        val tokenStore = InMemoryUpdateTokenRepository()
        val cacheDir = tempFolder.newFolder("update_flow")

        val holder = createHolder(
            gateway = gateway,
            controller = controller,
            dispatcher = dispatcher,
            updateClient = updateClient,
            updateTokenStore = tokenStore,
            updateCacheDir = cacheDir,
            appVersionCode = 1001000,
            appVersionName = "1.1.0",
        )
        holder.ensureInitialized()
        holder.startCoreFromService(tunFd = 18)
        advanceUntilIdle()

        val reloadBefore = controller.reloadCount
        val statusBefore = gateway.getStatusCallCount

        // 保存服务器地址与访问令牌：绝不重启或打断运行中的代理/VPN
        var saveRes: Result<String>? = null
        holder.saveUpdateServerConfig(
            serverUrl = "HTTPS://Updates.Example.COM/r2/",
            tokenAction = UpdateTokenAction.Replace("bearer-xyz"),
        ) { saveRes = it }
        advanceUntilIdle()

        assertTrue(saveRes?.isSuccess == true)
        assertEquals("https://updates.example.com/r2", holder.uiState.value.config.updateServerUrl)
        assertTrue(holder.uiState.value.update.hasToken)
        assertEquals("bearer-xyz", tokenStore.readToken())
        assertEquals(reloadBefore, controller.reloadCount)
        assertEquals(statusBefore, gateway.getStatusCallCount)
        assertTrue(holder.uiState.value.status.running)

        // 运行中检查更新会自动传入本地混合代理端口供直连失败回退
        holder.checkForUpdates(silent = false)
        advanceUntilIdle()
        assertEquals(7890, updateClient.lastLocalProxyPort)
        assertTrue(holder.uiState.value.update.hasUpdate)

        // 挂起下载后测试取消下载
        val downloadGate = CompletableDeferred<Unit>()
        updateClient.downloadGate = downloadGate
        holder.downloadAvailableUpdate()
        runCurrent()
        assertTrue(holder.uiState.value.update.downloading)

        holder.cancelUpdateDownload()
        advanceUntilIdle()
        assertFalse(holder.uiState.value.update.downloading)
        assertEquals("已取消下载", holder.uiState.value.update.statusMessage)

        // 恢复正常下载并验证回调与本地缓存落盘
        updateClient.downloadGate = null
        var readyApkFile: File? = null
        holder.downloadAvailableUpdate { readyApkFile = it }
        advanceUntilIdle()

        assertNotNull(readyApkFile)
        assertTrue(readyApkFile!!.isFile)
        assertEquals(readyApkFile!!.absolutePath, holder.uiState.value.update.downloadedApkPath)
        assertEquals(1f, holder.uiState.value.update.downloadProgress, 0.001f)

        // 清空服务器配置后同步重置更新状态、清除令牌并清理 updates/ 缓存
        holder.saveUpdateServerConfig(serverUrl = "", tokenAction = UpdateTokenAction.Clear)
        advanceUntilIdle()
        assertEquals("", holder.uiState.value.config.updateServerUrl)
        assertFalse(holder.uiState.value.update.hasToken)
        assertFalse(holder.uiState.value.update.hasUpdate)
        assertNull(holder.uiState.value.update.manifest)
        assertFalse("清空服务器配置时应同步清理本地缓存 APK", readyApkFile!!.exists())
    }

    private fun createHolder(
        gateway: FakeCoreGateway,
        controller: FakeServiceController,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        appearanceCache: AppearanceSnapshotCache? = null,
        updateClient: UpdateClient = FakeUpdateClient(),
        updateTokenStore: UpdateTokenRepository = InMemoryUpdateTokenRepository(),
        updateCacheDir: File = File(System.getProperty("java.io.tmpdir"), "mihomo-test-updates"),
        appVersionCode: Int = 1001000,
        appVersionName: String = "1.1.0",
    ): AppStateHolder {
        return AppStateHolder(
            gateway = gateway,
            dataDirProvider = { "/tmp/data" },
            bundledGeoPathProvider = { "/tmp/geo/Country.mmdb" },
            masterKeyProvider = { VaultKeyResult(masterKey = ByteArray(32) { 7 }) },
            serviceController = controller,
            scope = TestScope(dispatcher),
            callbackDispatcher = dispatcher,
            appearanceCache = appearanceCache,
            updateClient = updateClient,
            updateTokenStore = updateTokenStore,
            updateCacheDirProvider = { updateCacheDir },
            appVersionCode = appVersionCode,
            appVersionName = appVersionName,
            supportedAbis = listOf("arm64-v8a"),
            nowIsoProvider = { "2026-12-04T08:00:00Z" },
        )
    }

    private class InMemoryUpdateTokenRepository : UpdateTokenRepository {
        private var stored: String? = null

        override fun hasToken(): Boolean = !stored.isNullOrBlank()

        override fun readToken(): String? = stored

        override fun saveToken(token: String): Result<Unit> {
            stored = token.trim().ifEmpty { null }
            return Result.success(Unit)
        }

        override fun clearToken(): Result<Unit> {
            stored = null
            return Result.success(Unit)
        }
    }

    private class FakeUpdateClient : UpdateClient {
        var fetchCount: Int = 0
        var lastServerUrl: String? = null
        var lastToken: String? = null
        var lastLocalProxyPort: Int? = null
        var downloadGate: CompletableDeferred<Unit>? = null

        private val sampleApkBytes = "fake-verified-apk-bytes-1.2.0".toByteArray()
        private val sampleSha256 = bytesToLowerHex(
            MessageDigest.getInstance("SHA-256").digest(sampleApkBytes),
        )

        override suspend fun fetchManifest(
            serverUrl: String,
            token: String?,
            localProxyPort: Int?,
        ): Result<ManifestFetchResult> {
            fetchCount++
            lastServerUrl = serverUrl
            lastToken = token
            lastLocalProxyPort = localProxyPort
            val manifest = UpdateManifest(
                schemaVersion = 1,
                appId = "com.mihomoturbo.phone",
                version = "1.2.0",
                tag = "v1.2.0",
                versionCode = 1002000,
                publishedAt = "2026-12-04T07:00:00Z",
                signingMode = "release",
                notes = "修复问题并优化体验",
                assets = listOf(
                    UpdateAsset(
                        abi = "arm64-v8a",
                        fileName = "MihomoTurbo-v1.2.0-arm64-v8a.apk",
                        path = "releases/v1.2.0/MihomoTurbo-v1.2.0-arm64-v8a.apk",
                        sizeBytes = sampleApkBytes.size.toLong(),
                        sha256 = sampleSha256,
                    ),
                ),
            )
            return Result.success(
                ManifestFetchResult(
                    manifest = manifest,
                    manifestUrl = "$serverUrl/latest.json",
                    viaProxy = false,
                ),
            )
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
            onProgress(sampleApkBytes.size.toLong() / 2L, sampleApkBytes.size.toLong())
            downloadGate?.await()
            val dir = File(cacheDir, HttpAppUpdateClient.UPDATES_SUBDIR).apply { mkdirs() }
            val outFile = File(dir, asset.fileName.ifBlank { "update.apk" })
            outFile.writeBytes(sampleApkBytes)
            onProgress(sampleApkBytes.size.toLong(), sampleApkBytes.size.toLong())
            return Result.success(
                ApkDownloadResult(
                    file = outFile,
                    sha256 = sampleSha256,
                    sizeBytes = sampleApkBytes.size.toLong(),
                    reusedCache = false,
                    viaProxy = false,
                ),
            )
        }
    }

    private class FakeAppearanceSnapshotCache(
        initial: Pair<String, MobileAppearanceConfig>? = null,
    ) : AppearanceSnapshotCache {
        var lastSaved: Pair<String, MobileAppearanceConfig>? = initial
        var saveCount: Int = 0

        override fun load(): Pair<String, MobileAppearanceConfig>? = lastSaved

        override fun save(themeMode: String, appearance: MobileAppearanceConfig) {
            saveCount++
            lastSaved = themeMode to appearance
        }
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
        var listVpnsCallCount: Int = 0
        var saveConfigCallCount: Int = 0
        var getStatusCallCount: Int = 0
        var diagExitRiskCallCount: Int = 0
        var diagStreamingCallCount: Int = 0
        var diagSitesCallCount: Int = 0
        var lastExitRiskReq: DiagnosticsRequest? = null
        var siteCheckGate: CompletableDeferred<Unit>? = null
        var customSiteModeOverride: String = "rule"
        var customSiteActionOverride: String = "proxy"
        var lastPromoteIncludeDns: Boolean? = null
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
                RpcMethods.GET_STATUS -> {
                    getStatusCallCount++
                    ok(ProxyRuntimeStatus.serializer(), status)
                }
                RpcMethods.GET_CONFIG -> ok(MobileConfig.serializer(), config)
                RpcMethods.SAVE_CONFIG -> {
                    saveConfigCallCount++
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
                RpcMethods.LIST_VPNS -> {
                    listVpnsCallCount++
                    ok(ListSerializer(VPNProfileSummary.serializer()), vpns)
                }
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
                RpcMethods.SET_GROUP_STRATEGY -> {
                    val req = CoreJson.decodeFromString(SetGroupStrategyRequest.serializer(), payloadJson)
                    config = config.copy(
                        groupStrategy = req.strategy,
                        groupTemplateSourceId = req.templateSourceId,
                    )
                    status = status.copy(groupStrategyActive = req.strategy)
                    ok(
                        SetGroupStrategyResult.serializer(),
                        SetGroupStrategyResult(config = config, status = status),
                    )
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
                        processPssBytes = 22_000_000L,
                        goRuntimeBytes = 16_000_000L,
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
                RpcMethods.PROBE_VPN -> {
                    val req = CoreJson.decodeFromString(ProbeVPNRequest.serializer(), payloadJson)
                    ok(
                        VPNProbeResult.serializer(),
                        VPNProbeResult(
                            profileId = req.id,
                            ok = true,
                            mode = "wake",
                            target = "100.100.100.100:80",
                            rttMs = 1,
                            message = "ZeroTier 隧道已就绪；未配置探活目标，填写网段内设备地址可测量真实延迟",
                        ),
                    )
                }
                RpcMethods.SYNC_VPN_PUSHED_ROUTES -> {
                    val req = CoreJson.decodeFromString(IdRequest.serializer(), payloadJson)
                    val pushed = VPNPushedState(
                        assignedIps = listOf("10.8.0.6/24"),
                        routes = listOf("172.20.0.0/16"),
                        dns = listOf("172.20.0.53"),
                        redirectGateway = false,
                        updatedAt = "2026-12-02T11:20:00Z",
                    )
                    val idx = vpns.indexOfFirst { it.id == req.id }
                    if (idx >= 0) {
                        vpns[idx] = vpns[idx].copy(
                            cachedPush = pushed,
                            runtime = vpns[idx].runtime.copy(
                                state = "connected",
                                assignedIps = pushed.assignedIps,
                                pushedRoutes = pushed.routes,
                                pushedDns = pushed.dns,
                            ),
                        )
                    }
                    status = status.copy(vpnRuleCount = 3)
                    ok(
                        SyncVPNPushedRoutesResult.serializer(),
                        SyncVPNPushedRoutesResult(
                            profileId = req.id,
                            pushed = pushed,
                            changed = true,
                            reloaded = true,
                            detail = VPNProfileDetail(
                                profile = VPNProfileRecord(id = req.id, name = "家庭 Tailscale", cachedPush = pushed),
                            ),
                            message = "已捕获服务端推送 1 条路由与 1 个 DNS，并已自动生效",
                        ),
                    )
                }
                RpcMethods.PROMOTE_VPN_PUSHED_ROUTES -> {
                    val req = CoreJson.decodeFromString(PromoteVPNPushedRoutesRequest.serializer(), payloadJson)
                    lastPromoteIncludeDns = req.includeDns
                    val idx = vpns.indexOfFirst { it.id == req.id }
                    val nextRouting = VPNRoutingConfig(
                        intranetCidrs = listOf("172.20.0.0/16"),
                        staticRoutes = listOf(
                            VPNStaticRoute(cidr = "172.20.0.0/16", action = "vpn", enabled = true, note = "来自服务端推送"),
                        ),
                        intranetDns = if (req.includeDns) listOf("172.20.0.53") else emptyList(),
                    )
                    if (idx >= 0) {
                        vpns[idx] = vpns[idx].copy(routing = nextRouting)
                    }
                    ok(
                        PromoteVPNPushedRoutesResult.serializer(),
                        PromoteVPNPushedRoutesResult(
                            profileId = req.id,
                            addedRoutes = 1,
                            addedDns = if (req.includeDns) 1 else 0,
                            detail = VPNProfileDetail(
                                profile = VPNProfileRecord(id = req.id, name = "家庭 Tailscale", routing = nextRouting),
                            ),
                            message = "已固化 1 条静态路由与 1 个内网 DNS",
                        ),
                    )
                }
                RpcMethods.DIAG_LIST_TARGETS -> ok(
                    ListSerializer(DiagnosticsTargetOption.serializer()),
                    listOf(
                        DiagnosticsTargetOption(
                            id = "node-hk-1",
                            name = "香港 01",
                            displayName = "香港 01",
                            kind = "node",
                            protocol = "HY2",
                            countryCode = "HK",
                            countryName = "香港",
                            activeInRuntime = true,
                        ),
                        DiagnosticsTargetOption(
                            id = "node-jp-2",
                            name = "日本 02",
                            displayName = "日本 02",
                            kind = "node",
                            protocol = "VLESS",
                            countryCode = "JP",
                            countryName = "日本",
                            activeInRuntime = false,
                        ),
                    ),
                )
                RpcMethods.DIAG_CHECK_EXIT_RISK -> {
                    diagExitRiskCallCount++
                    val req = CoreJson.decodeFromString(DiagnosticsRequest.serializer(), payloadJson)
                    lastExitRiskReq = req
                    ok(
                        ExitRiskReport.serializer(),
                        ExitRiskReport(
                            generatedAt = "2026-12-02T16:00:00Z",
                            durationMs = 680L,
                            targetKind = req.targetKind,
                            targetId = req.targetId,
                            targetName = req.targetName.ifBlank { "当前出口" },
                            viaProxy = req.targetKind != "direct",
                            exitIp = ExitIPInfo(
                                ip = "203.0.113.20",
                                countryCode = "JP",
                                countryNameZh = "日本",
                                city = "东京",
                                asn = 2516L,
                                isp = "KDDI",
                                ipType = "Residential",
                                isResidential = true,
                                purityScore = 92.0,
                                riskLevel = "low",
                            ),
                            ai = AIUnlock(
                                chatgpt = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 120.0),
                                claude = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 135.0),
                                gemini = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 95.0),
                                perplexity = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 110.0),
                                copilot = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 105.0),
                            ),
                            purityScore = 92.0,
                            riskLevel = "low",
                            verdict = "safe",
                            verdictTitle = "纯净出口",
                            manualSelectSafe = true,
                            aiUnlockedCount = 5,
                            aiTotalCount = 5,
                        ),
                    )
                }
                RpcMethods.DIAG_CHECK_STREAMING -> {
                    diagStreamingCallCount++
                    val req = CoreJson.decodeFromString(DiagnosticsRequest.serializer(), payloadJson)
                    ok(
                        StreamingReport.serializer(),
                        StreamingReport(
                            generatedAt = "2026-12-02T16:00:01Z",
                            durationMs = 820L,
                            targetKind = req.targetKind,
                            targetId = req.targetId,
                            targetName = req.targetName.ifBlank { "当前出口" },
                            viaProxy = req.targetKind != "direct",
                            streaming = StreamingUnlock(
                                netflix = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 150.0),
                                disneyPlus = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 170.0),
                                youtube = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 85.0),
                                tiktok = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 130.0),
                                spotify = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 110.0),
                                bilibiliHkmotw = UnlockStatus(status = "unsupported", region = "JP", regionZh = "日本"),
                            ),
                            unlockedCount = 5,
                            totalCount = 6,
                        ),
                    )
                }
                RpcMethods.DIAG_CHECK_SITES -> {
                    diagSitesCallCount++
                    val req = CoreJson.decodeFromString(DiagnosticsRequest.serializer(), payloadJson)
                    siteCheckGate?.await()
                    ok(
                        SiteConnectivityReport.serializer(),
                        SiteConnectivityReport(
                            generatedAt = "2026-12-02T16:00:02Z",
                            durationMs = 950L,
                            targetKind = req.targetKind,
                            targetId = req.targetId,
                            targetName = req.targetName.ifBlank { "当前出口" },
                            proxyRunning = true,
                            proxyMode = "rule",
                            totalCount = 2,
                            reachableCount = 2,
                            directCount = 1,
                            proxyCount = 1,
                            warnCount = 1,
                            items = listOf(
                                SiteRouteItem(
                                    id = "baidu",
                                    name = "百度",
                                    category = "domestic",
                                    host = "www.baidu.com",
                                    url = "https://www.baidu.com",
                                    expectedRoute = "direct",
                                    reachable = true,
                                    statusCode = 200,
                                    latencyMs = 24.0,
                                    route = RouteMatchInfo(mode = "rule", action = "direct", outbound = "DIRECT", ruleDisplay = "GEOIP,CN"),
                                    routeHealth = "normal",
                                ),
                                SiteRouteItem(
                                    id = "google",
                                    name = "Google",
                                    category = "overseas",
                                    host = "www.google.com",
                                    url = "https://www.google.com/generate_204",
                                    expectedRoute = "proxy",
                                    reachable = true,
                                    statusCode = 204,
                                    latencyMs = 88.0,
                                    route = RouteMatchInfo(mode = "rule", action = "proxy", outbound = "香港 01", ruleDisplay = "MATCH"),
                                    routeHealth = "warn",
                                    routeNote = "示例提醒",
                                ),
                            ),
                        ),
                    )
                }
                RpcMethods.DIAG_CHECK_CUSTOM_SITE -> {
                    val req = CoreJson.decodeFromString(CustomSiteTestRequest.serializer(), payloadJson)
                    val (health, note) = when (req.targetKind) {
                        "direct" -> "info" to "本机物理直连"
                        "node" -> "info" to "指定节点隔离通道"
                        else -> "info" to "规则匹配代理"
                    }
                    ok(
                        SiteRouteItem.serializer(),
                        SiteRouteItem(
                            id = "custom-1",
                            name = req.input,
                            category = "custom",
                            host = req.input,
                            url = "https://${req.input}",
                            expectedRoute = "any",
                            reachable = true,
                            statusCode = 200,
                            latencyMs = 112.0,
                            route = RouteMatchInfo(
                                mode = if (req.targetKind == "active") customSiteModeOverride else req.targetKind,
                                action = if (req.targetKind == "direct") "direct" else customSiteActionOverride,
                                outbound = if (req.targetKind == "direct") "DIRECT" else "日本 02",
                                ruleDisplay = "DOMAIN-SUFFIX,openai.com",
                            ),
                            routeHealth = health,
                            routeNote = note,
                        ),
                    )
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
