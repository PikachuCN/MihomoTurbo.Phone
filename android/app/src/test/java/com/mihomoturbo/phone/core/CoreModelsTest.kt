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
        assertEquals(64, status.memoryStats.memoryLimitMb)
        assertEquals("proxy_started", status.memoryStats.lastTrimReason)
        assertEquals(5242880L, status.memoryStats.freedBytesEstimate)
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
            """{"timestamp":"2026-12-02T10:00:01Z","upBps":1024,"downBps":20480,"activeConnections":5,"memoryRssBytes":31457280}""",
        )
        assertTrue(trafficEvent is CoreEvent.ProxyTraffic)
        assertEquals(20480L, (trafficEvent as CoreEvent.ProxyTraffic).sample.downBps)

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

        val unknownEvent = parseCoreEvent("custom:event", "{}")
        assertTrue(unknownEvent is CoreEvent.Unknown)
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
