package com.mihomoturbo.phone.core

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CoreModelsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun proxyRuntimeStatus_decodesGoContractAccurately() {
        val goJson = """
            {
              "running": true,
              "starting": false,
              "mode": "rule",
              "configSourceActive": "all_nodes",
              "groupStrategyActive": "smart",
              "groupTemplateName": "",
              "activeProfileLabel": "智能分组 (12 节点) · 1 VPN",
              "mixedPort": 7890,
              "allowLan": true,
              "tunActive": true,
              "startedAt": "2026-12-02T10:00:00Z",
              "uptimeSec": 365,
              "activeGroup": "节点选择",
              "selectedNode": "香港 01",
              "proxyCount": 12,
              "groupCount": 6,
              "vpnCount": 1,
              "vpnRuleCount": 4,
              "activeConnections": 18,
              "lastError": "",
              "memoryStats": {
                "processRssBytes": 41943040,
                "processPssBytes": 26214400,
                "goRuntimeBytes": 18874368,
                "goHeapAllocBytes": 12582912,
                "goHeapInuseBytes": 16777216,
                "goHeapSysBytes": 25165824,
                "goSysBytes": 33554432,
                "goroutines": 42,
                "gcPercent": 50,
                "memoryLimitMb": 64,
                "lowMemoryMode": true,
                "lastTrimmedAt": "2026-12-02T10:03:00Z",
                "lastTrimReason": "proxy_started",
                "freedBytesEstimate": 5242880
              },
              "futureExtraField": "ignored"
            }
        """.trimIndent()

        val status = CoreJson.decodeFromString(ProxyRuntimeStatus.serializer(), goJson)
        assertTrue(status.running)
        assertFalse(status.starting)
        assertEquals("rule", status.mode)
        assertEquals("all_nodes", status.configSourceActive)
        assertEquals("smart", status.groupStrategyActive)
        assertEquals("智能分组 (12 节点) · 1 VPN", status.activeProfileLabel)
        assertEquals(7890, status.mixedPort)
        assertTrue(status.allowLan)
        assertTrue(status.tunActive)
        assertEquals(365L, status.uptimeSec)
        assertEquals("节点选择", status.activeGroup)
        assertEquals("香港 01", status.selectedNode)
        assertEquals(12, status.proxyCount)
        assertEquals(6, status.groupCount)
        assertEquals(1, status.vpnCount)
        assertEquals(4, status.vpnRuleCount)
        assertEquals(18, status.activeConnections)
        assertEquals(41943040L, status.memoryStats.processRssBytes)
        assertEquals(26214400L, status.memoryStats.processPssBytes)
        assertEquals(18874368L, status.memoryStats.goRuntimeBytes)
        assertEquals(64, status.memoryStats.memoryLimitMb)
        assertEquals("proxy_started", status.memoryStats.lastTrimReason)
        assertEquals(5242880L, status.memoryStats.freedBytesEstimate)
    }

    @Test
    fun memoryStatsAndTrafficSample_decodeGoRuntimeAndPssFieldsWithBackwardCompat() {
        val legacyStatsJson = """{"processRssBytes":52428800,"goHeapInuseBytes":14680064}"""
        val legacyStats = CoreJson.decodeFromString(MemoryStats.serializer(), legacyStatsJson)
        assertEquals(52428800L, legacyStats.processRssBytes)
        assertEquals(0L, legacyStats.processPssBytes)
        assertEquals(0L, legacyStats.goRuntimeBytes)
        assertEquals(14680064L, legacyStats.goHeapInuseBytes)

        val fullStats = MemoryStats(
            processRssBytes = 157286400L,
            processPssBytes = 58720256L,
            goRuntimeBytes = 23068672L,
            goHeapInuseBytes = 16777216L,
            memoryLimitMb = 64,
        )
        val encodedStats = CoreJson.encodeToString(MemoryStats.serializer(), fullStats)
        val decodedStats = CoreJson.decodeFromString(MemoryStats.serializer(), encodedStats)
        assertEquals(157286400L, decodedStats.processRssBytes)
        assertEquals(58720256L, decodedStats.processPssBytes)
        assertEquals(23068672L, decodedStats.goRuntimeBytes)

        val legacySampleJson = """{"upBps":100,"downBps":200,"memoryRssBytes":31457280}"""
        val legacySample = CoreJson.decodeFromString(ProxyTrafficSample.serializer(), legacySampleJson)
        assertEquals(31457280L, legacySample.memoryRssBytes)
        assertEquals(0L, legacySample.memoryGoBytes)
        assertEquals(0L, legacySample.memoryPssBytes)

        val fullSampleJson = """{"timestamp":"2026-12-02T10:00:02Z","upBps":512,"downBps":8192,"memoryRssBytes":140000000,"memoryGoBytes":20971520,"memoryPssBytes":52428800}"""
        val fullSample = CoreJson.decodeFromString(ProxyTrafficSample.serializer(), fullSampleJson)
        assertEquals(140000000L, fullSample.memoryRssBytes)
        assertEquals(20971520L, fullSample.memoryGoBytes)
        assertEquals(52428800L, fullSample.memoryPssBytes)

        val reEncodedSample = CoreJson.encodeToString(ProxyTrafficSample.serializer(), fullSample)
        val roundTripSample = CoreJson.decodeFromString(ProxyTrafficSample.serializer(), reEncodedSample)
        assertEquals(fullSample, roundTripSample)
    }

    @Test
    fun mobileConfig_handlesNullCollectionsAndRoundTrip() {
        val goJsonWithNulls = """
            {
              "mode": "global",
              "tunEnabled": false,
              "perAppMode": "disallow",
              "perAppPackages": null,
              "allowLan": true,
              "bypassLan": true,
              "mixedPort": 7891,
              "ipv6": true,
              "logLevel": "warning",
              "groupStrategy": "subscription",
              "groupTemplateSourceId": "sub-abc",
              "recordRealSpeedPeak": true,
              "lowMemoryMode": true,
              "memoryLimitMb": 96,
              "themeMode": "dark",
              "selectedNodes": null
            }
        """.trimIndent()

        val decoded = CoreJson.decodeFromString(MobileConfig.serializer(), goJsonWithNulls)
        assertEquals("global", decoded.mode)
        assertFalse(decoded.tunEnabled)
        assertEquals("disallow", decoded.perAppMode)
        assertTrue(decoded.perAppPackages.isEmpty())
        assertTrue(decoded.allowLan)
        assertEquals(7891, decoded.mixedPort)
        assertTrue(decoded.ipv6)
        assertEquals("subscription", decoded.groupStrategy)
        assertEquals("sub-abc", decoded.groupTemplateSourceId)
        assertEquals(96, decoded.memoryLimitMb)
        assertEquals("dark", decoded.themeMode)
        assertTrue(decoded.selectedNodes.isEmpty())

        val reEncoded = CoreJson.encodeToString(
            MobileConfig.serializer(),
            decoded.copy(
                perAppPackages = listOf("com.example.a", "com.example.b"),
                selectedNodes = mapOf("节点选择" to "香港 01"),
            ),
        )
        val roundTrip = CoreJson.decodeFromString(MobileConfig.serializer(), reEncoded)
        assertEquals(listOf("com.example.a", "com.example.b"), roundTrip.perAppPackages)
        assertEquals("香港 01", roundTrip.selectedNodes["节点选择"])
        assertEquals(MobileAppearanceConfig(), roundTrip.appearance)
    }

    @Test
    fun mobileAppearanceConfig_handlesLegacyMissingFieldExplicitZeroesAndRoundTrip() {
        // 1. 旧版 MobileConfig JSON 缺少 appearance 或为 null 时应安全回退默认值
        val legacyWithNullAppearance = """
            {
              "mode": "rule",
              "themeMode": "light",
              "appearance": null
            }
        """.trimIndent()
        val decodedLegacy = CoreJson.decodeFromString(MobileConfig.serializer(), legacyWithNullAppearance)
        assertEquals(MobileAppearanceConfig(), decodedLegacy.appearance)
        assertEquals("default", decodedLegacy.appearance.activeSkinId)
        assertEquals("glass", decodedLegacy.appearance.surfaceMaterial)
        assertEquals("balanced", decodedLegacy.appearance.glassPreset)
        assertEquals(34, decodedLegacy.appearance.scrimOpacity)
        assertEquals(52, decodedLegacy.appearance.glassTransparency)
        assertEquals(12, decodedLegacy.appearance.cardRadiusDp)

        // 2. 显式 0 滑块值完整保留与往返编解码
        val customAppearance = MobileAppearanceConfig(
            activeSkinId = "aurora-glass",
            surfaceMaterial = "mica",
            glassPreset = "custom",
            scrimOpacity = 0,
            glassTransparency = 0,
            cardRadiusDp = 16,
        )
        val encoded = CoreJson.encodeToString(
            MobileConfig.serializer(),
            MobileConfig(themeMode = "dark", appearance = customAppearance),
        )
        val jsonObj = CoreJson.parseToJsonElement(encoded).jsonObject
        val appearanceObj = jsonObj["appearance"]?.jsonObject
        assertNotNull(appearanceObj)
        assertEquals("0", appearanceObj!!["scrimOpacity"].toString())
        assertEquals("0", appearanceObj["glassTransparency"].toString())

        val decoded = CoreJson.decodeFromString(MobileConfig.serializer(), encoded)
        assertEquals("dark", decoded.themeMode)
        assertEquals(customAppearance, decoded.appearance)
    }

    @Test
    fun vpnProfileInput_omitsNullOptionalProtocolBlocksAndPointers() {
        val input = VPNProfileInput(
            id = "vpn-01",
            name = "公司 WireGuard",
            protocol = "wireguard",
            enabled = true,
            routing = VPNRoutingConfig(
                intranetCidrs = listOf("10.0.0.0/8"),
                intranetDomains = listOf("corp.local"),
                intranetDns = listOf("10.0.0.53"),
                autoProtocolDns = false,
                includeInVpnGroup = true,
            ),
            probe = VPNProbeConfig(mode = "tcp", target = "10.0.0.1:22", timeoutMs = 5000),
            wireguard = WireGuardVPNConfig(
                server = "vpn.example.com",
                port = 51820,
                ip = "10.8.0.2/32",
                publicKey = "SERVER_PUB_KEY",
                udp = true,
                amneziaWg = AmneziaWGConfig(jc = 4, jmin = 40, jmax = 70, h1 = "12345"),
            ),
            secrets = VPNSecretsInput(
                wireguardPrivateKey = "CLIENT_PRIV_KEY",
            ),
        )

        val encoded = CoreJson.encodeToString(VPNProfileInput.serializer(), input)
        val jsonObj = CoreJson.parseToJsonElement(encoded).jsonObject

        assertTrue(jsonObj.containsKey("wireguard"))
        assertFalse(jsonObj.containsKey("tailscale"))
        assertFalse(jsonObj.containsKey("easytier"))
        assertFalse(jsonObj.containsKey("openvpn"))
        assertFalse(jsonObj.containsKey("zerotier"))

        val decoded = CoreJson.decodeFromString(VPNProfileInput.serializer(), encoded)
        assertEquals("vpn-01", decoded.id)
        assertEquals("wireguard", decoded.protocol)
        assertEquals("vpn.example.com", decoded.wireguard?.server)
        assertEquals(4, decoded.wireguard?.amneziaWg?.jc)
        assertEquals("12345", decoded.wireguard?.amneziaWg?.h1)
        assertEquals("CLIENT_PRIV_KEY", decoded.secrets.wireguardPrivateKey)
        assertEquals(listOf("10.0.0.0/8"), decoded.routing.intranetCidrs)
    }

    @Test
    fun vpnProfileSummary_decodesAuthUrlAndSecretMask() {
        val goJson = """
            {
              "id": "vpn-ts-1",
              "name": "家庭 Tailscale",
              "protocol": "tailscale",
              "enabled": true,
              "sortOrder": 1,
              "endpointSummary": "tailnet-phone",
              "routing": {
                "intranetCidrs": ["100.64.0.0/10"],
                "intranetDomains": ["ts.net"],
                "intranetDns": [],
                "autoProtocolDns": true,
                "includeInVpnGroup": true
              },
              "probe": {
                "mode": "auto",
                "target": "100.64.0.1:22",
                "timeoutMs": 8000
              },
              "ruleCount": 2,
              "secretMask": {
                "hasTailscaleAuthKey": true
              },
              "runtime": {
                "state": "auth_required",
                "runtimeProxyName": "VPN-家庭 Tailscale",
                "authUrl": "https://login.tailscale.com/a/example123",
                "zeroTierNodeId": "",
                "lastMessage": "等待浏览器完成 Tailscale 授权",
                "lastProbeOk": false,
                "lastProbeRttMs": 0
              },
              "hasStateDir": true
            }
        """.trimIndent()

        val summary = CoreJson.decodeFromString(VPNProfileSummary.serializer(), goJson)
        assertEquals("vpn-ts-1", summary.id)
        assertEquals("tailscale", summary.protocol)
        assertTrue(summary.secretMask.hasTailscaleAuthKey)
        assertFalse(summary.secretMask.hasWireguardPrivateKey)
        assertEquals("auth_required", summary.runtime.state)
        assertEquals("https://login.tailscale.com/a/example123", summary.runtime.authUrl)
        assertTrue(summary.hasStateDir)
        assertEquals(2, summary.ruleCount)
    }

    @Test
    fun vpnStaticRoutesAndPushedState_roundTripAndLegacyDefaultsMatchGoContract() {
        // 1. 旧版 JSON 缺少新增字段时，默认开启项（bypassFakeIp / acceptPushedRoutes / acceptPushedDns）与 routeMode 应安全回退
        val legacyRoutingJson = """
            {
              "intranetCidrs": ["10.0.0.0/8"],
              "intranetDomains": ["corp.local"],
              "intranetDns": ["10.0.0.53"],
              "autoProtocolDns": false,
              "includeInVpnGroup": true,
              "bypassFakeIp": null,
              "acceptPushedRoutes": null,
              "acceptPushedDns": null,
              "staticRoutes": null
            }
        """.trimIndent()

        val legacyRouting = CoreJson.decodeFromString(VPNRoutingConfig.serializer(), legacyRoutingJson)
        assertEquals(listOf("10.0.0.0/8"), legacyRouting.intranetCidrs)
        assertTrue(legacyRouting.staticRoutes.isEmpty())
        assertEquals("split", legacyRouting.routeMode)
        assertFalse(legacyRouting.resolveRoutes)
        assertTrue(legacyRouting.bypassFakeIp)
        assertTrue(legacyRouting.acceptPushedRoutes)
        assertTrue(legacyRouting.acceptPushedDns)
        assertEquals("", legacyRouting.ipVersion)

        // 2. 完整新字段序列化与反序列化（包含显式 false 与静态路由备注）
        val fullRouting = VPNRoutingConfig(
            intranetCidrs = listOf("10.20.0.0/16"),
            staticRoutes = listOf(
                VPNStaticRoute(cidr = "10.20.0.0/16", action = "vpn", enabled = true, note = "公司内网"),
                VPNStaticRoute(cidr = "192.168.1.0/24", action = "direct", enabled = true, note = "家庭局域网直连"),
                VPNStaticRoute(cidr = "172.20.0.0/16", action = "vpn", enabled = false, note = "临时停用"),
            ),
            intranetDomains = listOf("corp.local"),
            intranetDns = listOf("10.20.0.53"),
            routeMode = "private",
            resolveRoutes = true,
            bypassFakeIp = false,
            acceptPushedRoutes = false,
            acceptPushedDns = false,
            autoProtocolDns = false,
            includeInVpnGroup = true,
            dialerProxy = "节点选择",
            ipVersion = "ipv4-prefer",
        )
        val encodedRouting = CoreJson.encodeToString(VPNRoutingConfig.serializer(), fullRouting)
        val decodedRouting = CoreJson.decodeFromString(VPNRoutingConfig.serializer(), encodedRouting)
        assertEquals(fullRouting, decodedRouting)

        // 3. VPNProfileSummary（含 cachedPush、routingConflicts 与 runtime 推送遥测）
        val summaryJson = """
            {
              "id": "vpn-ovpn-1",
              "name": "公司 OpenVPN",
              "protocol": "openvpn",
              "enabled": true,
              "endpointSummary": "vpn.corp.example:1194 (UDP)",
              "routing": {
                "intranetCidrs": ["10.20.0.0/16"],
                "staticRoutes": [
                  {"cidr": "10.20.0.0/16", "action": "vpn", "enabled": true, "note": "办公网"}
                ],
                "intranetDomains": ["corp.local"],
                "intranetDns": [],
                "routeMode": "split",
                "resolveRoutes": false,
                "bypassFakeIp": true,
                "acceptPushedRoutes": true,
                "acceptPushedDns": true,
                "autoProtocolDns": false,
                "includeInVpnGroup": true,
                "ipVersion": "ipv4"
              },
              "cachedPush": {
                "assignedIps": ["10.8.0.6/24"],
                "routes": ["172.20.0.0/16", "192.168.50.0/24"],
                "dns": ["172.20.0.53"],
                "redirectGateway": true,
                "updatedAt": "2026-12-02T11:00:00Z"
              },
              "routingConflicts": ["网段 172.20.0.0/16 与隧道「备选 WG」存在重叠"],
              "runtime": {
                "state": "connected",
                "assignedIps": ["10.8.0.6/24"],
                "pushedRoutes": ["172.20.0.0/16", "192.168.50.0/24"],
                "pushedDns": ["172.20.0.53"],
                "pushedRedirectGateway": true,
                "lastMessage": "OpenVPN 握手成功"
              }
            }
        """.trimIndent()
        val summary = CoreJson.decodeFromString(VPNProfileSummary.serializer(), summaryJson)
        assertEquals("vpn-ovpn-1", summary.id)
        assertEquals("ipv4", summary.routing.ipVersion)
        assertEquals(1, summary.routing.staticRoutes.size)
        assertEquals("办公网", summary.routing.staticRoutes.first().note)
        assertNotNull(summary.cachedPush)
        assertEquals(listOf("10.8.0.6/24"), summary.cachedPush!!.assignedIps)
        assertEquals(listOf("172.20.0.0/16", "192.168.50.0/24"), summary.cachedPush!!.routes)
        assertEquals(listOf("172.20.0.53"), summary.cachedPush!!.dns)
        assertTrue(summary.cachedPush!!.redirectGateway)
        assertEquals(1, summary.routingConflicts.size)
        assertEquals(listOf("172.20.0.0/16", "192.168.50.0/24"), summary.runtime.pushedRoutes)
        assertTrue(summary.runtime.pushedRedirectGateway)

        // 4. VPNYAMLPreview（含 fakeIpFilter 与 conflicts）
        val previewJson = """
            {
              "proxyYaml": "name: VPN-OVPN\ntype: openvpn\nip-version: ipv4",
              "rules": ["IP-CIDR,192.168.1.0/24,DIRECT,no-resolve", "IP-CIDR,172.20.0.0/16,VPN-OVPN,no-resolve"],
              "fakeIpFilter": ["+.corp.local"],
              "dnsNameservers": {"+.corp.local": "172.20.0.53"},
              "conflicts": ["与另一条隧道网段重叠"],
              "valid": true
            }
        """.trimIndent()
        val preview = CoreJson.decodeFromString(VPNYAMLPreview.serializer(), previewJson)
        assertTrue(preview.valid)
        assertEquals(listOf("+.corp.local"), preview.fakeIpFilter)
        assertEquals(listOf("与另一条隧道网段重叠"), preview.conflicts)

        // 5. 新增 RPC 常量与请求/响应编解码
        assertEquals("sync_vpn_pushed_routes", RpcMethods.SYNC_VPN_PUSHED_ROUTES)
        assertEquals("promote_vpn_pushed_routes", RpcMethods.PROMOTE_VPN_PUSHED_ROUTES)

        val syncEnvelopeJson = """
            {
              "ok": true,
              "data": {
                "profileId": "vpn-ovpn-1",
                "pushed": {
                  "assignedIps": ["10.8.0.6/24"],
                  "routes": ["172.20.0.0/16"],
                  "dns": ["172.20.0.53"],
                  "redirectGateway": false,
                  "updatedAt": "2026-12-02T11:05:00Z"
                },
                "changed": true,
                "reloaded": true,
                "detail": {
                  "profile": {
                    "id": "vpn-ovpn-1",
                    "name": "公司 OpenVPN",
                    "protocol": "openvpn",
                    "cachedPush": {
                      "routes": ["172.20.0.0/16"]
                    }
                  },
                  "secretMask": {},
                  "runtime": {"state": "connected"}
                },
                "message": "已拉取 1 条推送路由并自动生效"
              }
            }
        """.trimIndent()
        val syncResult = decodeRpcEnvelope<SyncVPNPushedRoutesResult>(syncEnvelopeJson).getOrThrow()
        assertEquals("vpn-ovpn-1", syncResult.profileId)
        assertTrue(syncResult.changed)
        assertTrue(syncResult.reloaded)
        assertEquals(listOf("172.20.0.0/16"), syncResult.pushed.routes)
        assertEquals(listOf("172.20.0.0/16"), syncResult.detail.profile.cachedPush?.routes)

        val promoteReq = PromoteVPNPushedRoutesRequest(id = "vpn-ovpn-1", includeDns = false)
        val promoteReqJson = CoreJson.encodeToString(PromoteVPNPushedRoutesRequest.serializer(), promoteReq)
        val promoteReqDecoded = CoreJson.decodeFromString(PromoteVPNPushedRoutesRequest.serializer(), promoteReqJson)
        assertEquals("vpn-ovpn-1", promoteReqDecoded.id)
        assertFalse(promoteReqDecoded.includeDns)

        val promoteEnvelopeJson = """
            {
              "ok": true,
              "data": {
                "profileId": "vpn-ovpn-1",
                "addedRoutes": 2,
                "addedDns": 1,
                "detail": {
                  "profile": {"id": "vpn-ovpn-1", "name": "公司 OpenVPN", "protocol": "openvpn"},
                  "secretMask": {},
                  "runtime": {"state": "connected"}
                },
                "message": "已固化 2 条静态路由与 1 个内网 DNS"
              }
            }
        """.trimIndent()
        val promoteResult = decodeRpcEnvelope<PromoteVPNPushedRoutesResult>(promoteEnvelopeJson).getOrThrow()
        assertEquals("vpn-ovpn-1", promoteResult.profileId)
        assertEquals(2, promoteResult.addedRoutes)
        assertEquals(1, promoteResult.addedDns)
    }

    @Test
    fun proxyGroupView_decodesItemsAndRealSpeedFields() {
        val goJson = """
            {
              "name": "节点选择",
              "type": "Selector",
              "now": "香港 01",
              "all": ["香港 01", "日本 02"],
              "items": [
                {
                  "name": "香港 01",
                  "displayName": "香港 01",
                  "type": "Hysteria2",
                  "shortProtocol": "HY2",
                  "kind": "direct",
                  "nodeId": "node-hk-1",
                  "countryCode": "HK",
                  "countryName": "香港",
                  "supportUdp": true,
                  "alive": true,
                  "delayMs": 38,
                  "realPeakDownloadMbps": 124.5,
                  "realPeakUploadMbps": 32.1,
                  "realPeakAt": "2026-12-02T09:30:00Z",
                  "selected": true
                }
              ],
              "hidden": false,
              "iconKey": "globe"
            }
        """.trimIndent()

        val group = CoreJson.decodeFromString(ProxyGroupView.serializer(), goJson)
        assertEquals("节点选择", group.name)
        assertEquals("Selector", group.type)
        assertEquals("香港 01", group.now)
        assertEquals("globe", group.iconKey)
        assertEquals(1, group.items.size)
        val item = group.items.first()
        assertEquals("HY2", item.shortProtocol)
        assertEquals("node-hk-1", item.nodeId)
        assertEquals(38, item.delayMs)
        assertEquals(124.5, item.realPeakDownloadMbps, 0.001)
        assertEquals(32.1, item.realPeakUploadMbps, 0.001)
        assertTrue(item.selected)
    }

    @Test
    fun decodeRpcEnvelope_handlesSuccessEmptyListAndErrors() {
        val okJson = """{"ok":true,"data":{"closedConnections":7}}"""
        val okResult = decodeRpcEnvelope<ResetNetworkResult>(okJson)
        assertTrue(okResult.isSuccess)
        assertEquals(7, okResult.getOrThrow().closedConnections)

        val emptyListJson = """{"ok":true,"data":[]}"""
        val listResult = decodeRpcEnvelope<List<ProxyGroupView>>(emptyListJson)
        assertTrue(listResult.isSuccess)
        assertTrue(listResult.getOrThrow().isEmpty())

        val errJson = """{"ok":false,"error":"暂无可用代理节点"}"""
        val errResult = decodeRpcEnvelope<ProxyRuntimeStatus>(errJson)
        assertTrue(errResult.isFailure)
        assertEquals("暂无可用代理节点", errResult.exceptionOrNull()?.message)

        val invalidResult = decodeRpcEnvelope<ProxyRuntimeStatus>("not-json")
        assertTrue(invalidResult.isFailure)
    }

    @Test
    fun parseCoreEvent_handlesAllFiveEventTypes() {
        val statusEvent = parseCoreEvent(
            CoreEventTypes.PROXY_STATUS,
            """{"running":true,"mode":"rule","selectedNode":"日本 01"}""",
        )
        assertTrue(statusEvent is CoreEvent.ProxyStatus)
        assertEquals("日本 01", (statusEvent as CoreEvent.ProxyStatus).status.selectedNode)

        val trafficEvent = parseCoreEvent(
            CoreEventTypes.PROXY_TRAFFIC,
            """{"timestamp":"2026-12-02T10:00:01Z","upBps":1024,"downBps":20480,"activeConnections":5,"memoryRssBytes":31457280,"memoryGoBytes":18874368,"memoryPssBytes":25165824}""",
        )
        assertTrue(trafficEvent is CoreEvent.ProxyTraffic)
        val trafficSample = (trafficEvent as CoreEvent.ProxyTraffic).sample
        assertEquals(20480L, trafficSample.downBps)
        assertEquals(31457280L, trafficSample.memoryRssBytes)
        assertEquals(18874368L, trafficSample.memoryGoBytes)
        assertEquals(25165824L, trafficSample.memoryPssBytes)

        val logsEvent = parseCoreEvent(
            CoreEventTypes.PROXY_LOGS,
            """{"entries":[{"id":1,"timestamp":"10:00:01","level":"info","payload":"core started"}]}""",
        )
        assertTrue(logsEvent is CoreEvent.ProxyLogs)
        assertEquals(1, (logsEvent as CoreEvent.ProxyLogs).batch.entries.size)

        val vpnEvent = parseCoreEvent(
            CoreEventTypes.VPN_STATUS,
            """{"profileId":"vpn-zt-1","runtime":{"state":"auth_required","zeroTierNodeId":"a1b2c3d4e5"}}""",
        )
        assertTrue(vpnEvent is CoreEvent.VpnStatus)
        assertEquals("a1b2c3d4e5", (vpnEvent as CoreEvent.VpnStatus).update.runtime.zeroTierNodeId)

        val speedEvent = parseCoreEvent(
            CoreEventTypes.REAL_SPEED_PEAK,
            """{"nodeId":"n1","proxyName":"香港 01","downloadMbps":88.6,"uploadMbps":15.2,"observedAt":"2026-12-02T10:01:00Z"}""",
        )
        assertTrue(speedEvent is CoreEvent.RealSpeedPeak)
        assertEquals(88.6, (speedEvent as CoreEvent.RealSpeedPeak).record.downloadMbps, 0.001)

        val diagEvent = parseCoreEvent(
            CoreEventTypes.DIAGNOSTICS_PROGRESS,
            """{"runId":"sites-1","stage":"site","completed":3,"total":20,"siteItem":{"id":"baidu","name":"百度","category":"domestic","host":"www.baidu.com","reachable":true,"statusCode":200,"latencyMs":18.5,"route":{"mode":"rule","ruleType":"GEOIP","rulePayload":"CN","ruleDisplay":"GEOIP,CN","outbound":"DIRECT","chains":["DIRECT"],"action":"direct"},"routeHealth":"normal"},"message":"正在探测"}""",
        )
        assertTrue(diagEvent is CoreEvent.DiagnosticsProgress)
        val diagPayload = (diagEvent as CoreEvent.DiagnosticsProgress).event
        assertEquals("sites-1", diagPayload.runId)
        assertEquals("site", diagPayload.stage)
        assertEquals(3, diagPayload.completed)
        assertEquals(20, diagPayload.total)
        assertEquals("baidu", diagPayload.siteItem?.id)
        assertEquals("DIRECT", diagPayload.siteItem?.route?.outbound)

        val unknownEvent = parseCoreEvent("custom:event", "{}")
        assertTrue(unknownEvent is CoreEvent.Unknown)
    }

    @Test
    fun diagnosticsModels_decodeGoContractWithNullSlicesAndRoundTrip() {
        assertEquals("diag_list_targets", RpcMethods.DIAG_LIST_TARGETS)
        assertEquals("diag_check_exit_risk", RpcMethods.DIAG_CHECK_EXIT_RISK)
        assertEquals("diag_check_streaming", RpcMethods.DIAG_CHECK_STREAMING)
        assertEquals("diag_check_sites", RpcMethods.DIAG_CHECK_SITES)
        assertEquals("diag_check_custom_site", RpcMethods.DIAG_CHECK_CUSTOM_SITE)
        assertEquals("diagnostics:progress", CoreEventTypes.DIAGNOSTICS_PROGRESS)

        val exitJson = """
            {
              "generatedAt": "2026-12-02T16:00:00Z",
              "durationMs": 1245,
              "targetKind": "active",
              "targetId": "",
              "targetName": "当前出口",
              "viaProxy": true,
              "primarySlotKey": "main",
              "aiSlotKey": "ai",
              "exitSlots": [
                {
                  "slotKey": "ai",
                  "roles": ["AI 专用"],
                  "groupNames": ["AI 专用"],
                  "proxyName": "日本 01",
                  "viaProxy": true,
                  "exitIp": {
                    "ip": "203.0.113.10",
                    "asn": 13335,
                    "purityScore": 88.5,
                    "trustScore": 91.0,
                    "repThreat": 0,
                    "riskTags": null
                  },
                  "purityScore": 88.5,
                  "riskLevel": "low",
                  "verdict": "safe",
                  "verdictTitle": "安全可用",
                  "riskTags": null,
                  "positiveTags": ["原生 IP"]
                }
              ],
              "exitIp": {
                "ip": "203.0.113.10",
                "countryCode": "JP",
                "countryNameZh": "日本",
                "asn": 13335,
                "purityScore": 88.5,
                "repThreat": 0,
                "riskTags": null
              },
              "ai": {
                "chatgpt": {"status": "unlocked", "region": "JP", "regionZh": "日本", "latencyMs": 120.5, "viaProxy": true}
              },
              "purityScore": 88.5,
              "riskLevel": "low",
              "verdict": "safe",
              "manualSelectSafe": true,
              "aiRoutingEnabled": true,
              "streamingRoutingEnabled": false,
              "aiUnlockedCount": 1,
              "aiTotalCount": 5,
              "suggestions": null
            }
        """.trimIndent()
        val exitReport = CoreJson.decodeFromString(ExitRiskReport.serializer(), exitJson)
        assertEquals(1245L, exitReport.durationMs)
        assertEquals(13335L, exitReport.exitIp.asn)
        assertEquals(88.5, exitReport.purityScore, 0.001)
        assertTrue(exitReport.exitIp.riskTags.isEmpty())
        assertTrue(exitReport.suggestions.isEmpty())
        assertEquals(1, exitReport.exitSlots.size)
        assertEquals("unlocked", exitReport.ai.chatgpt.status)

        val streamJson = """
            {
              "generatedAt": "2026-12-02T16:00:01Z",
              "durationMs": 980,
              "targetKind": "active",
              "streaming": {
                "netflix": {"status": "originals_only", "region": "SG", "regionZh": "新加坡", "latencyMs": 145.2},
                "bilibiliHkmotw": {"status": "unlocked", "region": "HK", "regionZh": "香港", "latencyMs": 62.0}
              },
              "unlockedCount": 1,
              "totalCount": 6
            }
        """.trimIndent()
        val streamReport = CoreJson.decodeFromString(StreamingReport.serializer(), streamJson)
        assertEquals("originals_only", streamReport.streaming.netflix.status)
        assertEquals("unlocked", streamReport.streaming.bilibiliHkmotw.status)
        assertEquals(6, streamReport.totalCount)

        val siteJson = """
            {
              "generatedAt": "2026-12-02T16:00:02Z",
              "durationMs": 1500,
              "proxyRunning": true,
              "proxyMode": "rule",
              "totalCount": 1,
              "reachableCount": 1,
              "directCount": 0,
              "proxyCount": 1,
              "warnCount": 0,
              "items": [
                {
                  "id": "github",
                  "name": "GitHub",
                  "category": "social_dev",
                  "host": "github.com",
                  "url": "https://github.com/robots.txt",
                  "expectedRoute": "proxy",
                  "reachable": true,
                  "statusCode": 200,
                  "latencyMs": 91.4,
                  "route": {
                    "mode": "rule",
                    "ruleType": "GEOSITE",
                    "rulePayload": "github",
                    "ruleDisplay": "GEOSITE,github",
                    "targetGroup": "节点选择",
                    "outbound": "香港 01",
                    "chains": null,
                    "action": "proxy"
                  },
                  "routeHealth": "normal"
                }
              ]
            }
        """.trimIndent()
        val siteReport = CoreJson.decodeFromString(SiteConnectivityReport.serializer(), siteJson)
        assertEquals(1, siteReport.items.size)
        assertTrue(siteReport.items.first().route.chains.isEmpty())
        assertEquals(200, siteReport.items.first().statusCode)
    }

    @Test
    fun coreBridge_callbacksDispatchEventsAndProtectSocketsSafely() = runTest {
        var received: CoreEvent? = null
        val job = launch {
            received = CoreBridge.events.first()
        }
        testScheduler.runCurrent()

        CoreBridge.onCoreEvent(
            CoreEventTypes.PROXY_TRAFFIC,
            """{"upBps":512,"downBps":4096,"activeConnections":3}""",
        )
        testScheduler.runCurrent()
        job.join()

        assertNotNull(received)
        assertTrue(received is CoreEvent.ProxyTraffic)
        assertEquals(4096L, (received as CoreEvent.ProxyTraffic).sample.downBps)

        // protectSocket delegation + exception isolation
        try {
            CoreBridge.socketProtector = { fd -> fd == 42 }
            assertTrue(CoreBridge.protectSocket(42))
            assertFalse(CoreBridge.protectSocket(99))

            CoreBridge.socketProtector = { throw IllegalStateException("boom") }
            assertFalse(CoreBridge.protectSocket(42))
        } finally {
            CoreBridge.socketProtector = null
        }
    }

    @Test
    fun vaultKeyManager_wrapsUnwrapsAndRecoversCorruptFileWithoutPlaintext() {
        val keyFile = File(tempFolder.newFolder("vault_test"), VaultKeyManager.VAULT_KEY_FILE_NAME)
        val swCipher = InMemoryAesGcmCipher()
        val manager = VaultKeyManager(keyFile = keyFile, cipher = swCipher)

        // 1. 首次创建：生成 32 字节密钥并写入密文（不能包含明文）
        val first = manager.getOrCreateMasterKey()
        assertNotNull(first.masterKey)
        assertEquals(VaultKeyManager.MASTER_KEY_BYTES, first.masterKey!!.size)
        assertFalse(first.regenerated)
        assertTrue(keyFile.exists())

        val diskBytes = keyFile.readBytes()
        assertFalse("磁盘文件不得明文包含主密钥", containsSubArray(diskBytes, first.masterKey!!))

        // 2. 二次读取：解封得到完全一致的 32 字节主密钥
        val second = manager.getOrCreateMasterKey()
        assertNotNull(second.masterKey)
        assertFalse(second.regenerated)
        assertArrayEquals(first.masterKey, second.masterKey)

        // 3. 封装文件损坏：自动备份并安全重建新主密钥
        keyFile.writeBytes("CORRUPTED".toByteArray())
        val recovered = manager.getOrCreateMasterKey()
        assertNotNull(recovered.masterKey)
        assertEquals(VaultKeyManager.MASTER_KEY_BYTES, recovered.masterKey!!.size)
        assertTrue(recovered.regenerated)
        assertNotNull(recovered.error)
    }

    private fun containsSubArray(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        for (i in 0..(haystack.size - needle.size)) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    private class InMemoryAesGcmCipher : VaultKeyCipher {
        private var key: SecretKey = generateKey()
        private val random = SecureRandom()

        override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            return iv to cipher.doFinal(plaintext)
        }

        override fun decrypt(iv: ByteArray, ciphertextWithTag: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertextWithTag)
        }

        override fun resetKey() {
            key = generateKey()
        }

        private fun generateKey(): SecretKey {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            return gen.generateKey()
        }
    }
}
