package com.mihomoturbo.phone.ui.vpn

import com.mihomoturbo.phone.core.VPNRoutingConfig
import com.mihomoturbo.phone.core.VPNStaticRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnMetaStaticRouteTest {

    @Test
    fun parseStaticRouteInput_supportsCidrDottedMasksSingleIpAndCanonicalization() {
        val standard = VpnMeta.parseStaticRouteInput("10.20.0.0/16")
        assertTrue(standard.valid)
        assertEquals("10.20.0.0/16", standard.route?.cidr)
        assertEquals("vpn", standard.route?.action)
        assertTrue(standard.route?.enabled == true)
        assertEquals("", standard.route?.note)
        assertNull(standard.warning)

        // 主机位归零规范化
        val unmasked = VpnMeta.parseStaticRouteInput("192.168.50.123/24")
        assertTrue(unmasked.valid)
        assertEquals("192.168.50.0/24", unmasked.route?.cidr)

        // 传统空格分隔子网掩码
        val spaceMask = VpnMeta.parseStaticRouteInput("192.168.50.0 255.255.255.0")
        assertTrue(spaceMask.valid)
        assertEquals("192.168.50.0/24", spaceMask.route?.cidr)

        // 斜杠分隔点分掩码
        val slashMask = VpnMeta.parseStaticRouteInput("172.20.15.9/255.255.0.0")
        assertTrue(slashMask.valid)
        assertEquals("172.20.0.0/16", slashMask.route?.cidr)

        // 单 IP 自动补 /32 或 /128
        val singleV4 = VpnMeta.parseStaticRouteInput("10.8.0.5")
        assertTrue(singleV4.valid)
        assertEquals("10.8.0.5/32", singleV4.route?.cidr)

        val singleV6 = VpnMeta.parseStaticRouteInput("fd00:0000::1")
        assertTrue(singleV6.valid)
        assertEquals("fd00::1/128", singleV6.route?.cidr)

        // IPv6 前缀规范化
        val v6Cidr = VpnMeta.parseStaticRouteInput("2001:0db8:0000:0000::abcd/64")
        assertTrue(v6Cidr.valid)
        assertEquals("2001:db8::/64", v6Cidr.route?.cidr)
    }

    @Test
    fun parseStaticRouteInput_supportsExclusionPrefixCommentsAndDefaultAction() {
        val exclHash = VpnMeta.parseStaticRouteInput("!192.168.1.0/24 # 家庭路由器")
        assertTrue(exclHash.valid)
        assertEquals("192.168.1.0/24", exclHash.route?.cidr)
        assertEquals("direct", exclHash.route?.action)
        assertEquals("家庭路由器", exclHash.route?.note)

        val exclSemicolon = VpnMeta.parseStaticRouteInput("! 192.168.0.0 255.255.255.0 ; 排除本地局域网")
        assertTrue(exclSemicolon.valid)
        assertEquals("192.168.0.0/24", exclSemicolon.route?.cidr)
        assertEquals("direct", exclSemicolon.route?.action)
        assertEquals("排除本地局域网", exclSemicolon.route?.note)

        val withDefaultDirect = VpnMeta.parseStaticRouteInput(
            raw = "192.168.31.0/24",
            defaultAction = VpnRouteAction.Direct,
            noteOverride = "手写备注",
        )
        assertTrue(withDefaultDirect.valid)
        assertEquals("direct", withDefaultDirect.route?.action)
        assertEquals("手写备注", withDefaultDirect.route?.note)
    }

    @Test
    fun parseStaticRouteInput_supportsOpenVpnDirectives() {
        val routeCmd = VpnMeta.parseStaticRouteInput("route 172.20.0.0 255.255.0.0 vpn_gateway 100 # 研发内网")
        assertTrue(routeCmd.valid)
        assertEquals("172.20.0.0/16", routeCmd.route?.cidr)
        assertEquals("vpn", routeCmd.route?.action)
        assertEquals("研发内网", routeCmd.route?.note)

        val routeNetGw = VpnMeta.parseStaticRouteInput("route 192.168.1.0 255.255.255.0 net_gateway")
        assertTrue(routeNetGw.valid)
        assertEquals("192.168.1.0/24", routeNetGw.route?.cidr)
        assertEquals("direct", routeNetGw.route?.action)

        val routeSingleHost = VpnMeta.parseStaticRouteInput("route 10.10.1.99")
        assertTrue(routeSingleHost.valid)
        assertEquals("10.10.1.99/32", routeSingleHost.route?.cidr)

        val pushDoubleQuote = VpnMeta.parseStaticRouteInput("""push "route 10.30.0.0 255.255.255.0"""")
        assertTrue(pushDoubleQuote.valid)
        assertEquals("10.30.0.0/24", pushDoubleQuote.route?.cidr)
        assertEquals("vpn", pushDoubleQuote.route?.action)

        val pushSingleQuote = VpnMeta.parseStaticRouteInput("push 'route 10.40.0.0 255.255.0.0' # 测试环境")
        assertTrue(pushSingleQuote.valid)
        assertEquals("10.40.0.0/16", pushSingleQuote.route?.cidr)
        assertEquals("测试环境", pushSingleQuote.route?.note)

        val routeV6 = VpnMeta.parseStaticRouteInput("route-ipv6 fd7a:115c:a1e0::/48")
        assertTrue(routeV6.valid)
        assertEquals("fd7a:115c:a1e0::/48", routeV6.route?.cidr)

        val pushRouteV6 = VpnMeta.parseStaticRouteInput("""push "route-ipv6 fd00:1234::/32"""")
        assertTrue(pushRouteV6.valid)
        assertEquals("fd00:1234::/32", pushRouteV6.route?.cidr)
    }

    @Test
    fun parseStaticRouteInput_emitsBroadDefaultRouteWarningsAndRejectsInvalidInputs() {
        val allV4 = VpnMeta.parseStaticRouteInput("0.0.0.0/0")
        assertTrue(allV4.valid)
        assertEquals("0.0.0.0/0", allV4.route?.cidr)
        assertNotNull(allV4.warning)
        assertTrue(allV4.warning!!.contains("全局接管"))

        val allV4Mask = VpnMeta.parseStaticRouteInput("0.0.0.0 0.0.0.0")
        assertTrue(allV4Mask.valid)
        assertEquals("0.0.0.0/0", allV4Mask.route?.cidr)
        assertNotNull(allV4Mask.warning)

        val allV6 = VpnMeta.parseStaticRouteInput("::/0")
        assertTrue(allV6.valid)
        assertEquals("::/0", allV6.route?.cidr)
        assertNotNull(allV6.warning)

        val excludeDefault = VpnMeta.parseStaticRouteInput("!0.0.0.0/0")
        assertTrue(excludeDefault.valid)
        assertEquals("direct", excludeDefault.route?.action)
        assertNotNull(excludeDefault.warning)

        // 非连续掩码必须拒绝
        val badMask = VpnMeta.parseStaticRouteInput("192.168.50.0 255.0.255.0")
        assertFalse(badMask.valid)
        assertNotNull(badMask.error)

        // 前缀超限、非法 push 指令与空输入
        assertFalse(VpnMeta.parseStaticRouteInput("10.0.0.0/33").valid)
        assertFalse(VpnMeta.parseStaticRouteInput("fd00::/129").valid)
        assertFalse(VpnMeta.parseStaticRouteInput("""push "dhcp-option DNS 10.0.0.53"""").valid)
        assertFalse(VpnMeta.parseStaticRouteInput("not-an-ip").valid)
        assertFalse(VpnMeta.parseStaticRouteInput("   ").valid)
        assertFalse(VpnMeta.parseStaticRouteInput("# only comment").valid)
        assertFalse(VpnMeta.parseStaticRouteInput("10.0.0.1 255.255.255.0 extra").valid)
    }

    @Test
    fun parseStaticRoutesBatch_parsesMultilineCommaDedupAndReportsLineErrors() {
        val raw = """
            # 公司内网路由表
            ; 空行和注释应自动忽略

            10.20.0.0/16 # 总部网段
            192.168.50.0 255.255.255.0
            route 172.20.0.0 255.255.0.0 # 研发环境
            push "route 10.30.0.0 255.255.255.0"
            !192.168.1.0/24 ; 家庭路由直连
            10.20.0.0/16
            10.8.0.10, fd00:1234::/48 # 批量逗号项
            invalid-route-line
            0.0.0.0/0
        """.trimIndent()

        val batch = VpnMeta.parseStaticRoutesBatch(raw)
        assertEquals(8, batch.routes.size)
        assertEquals(
            listOf(
                "10.20.0.0/16",
                "192.168.50.0/24",
                "172.20.0.0/16",
                "10.30.0.0/24",
                "192.168.1.0/24",
                "10.8.0.10/32",
                "fd00:1234::/48",
                "0.0.0.0/0",
            ),
            batch.routes.map { it.cidr },
        )
        // 去重后应保留首条已有备注
        assertEquals("总部网段", batch.routes.first().note)
        assertEquals("direct", batch.routes.first { it.cidr == "192.168.1.0/24" }.action)
        assertEquals("家庭路由直连", batch.routes.first { it.cidr == "192.168.1.0/24" }.note)
        assertEquals(1, batch.errors.size)
        assertEquals(11, batch.errors.first().lineNumber)
        assertEquals("invalid-route-line", batch.errors.first().rawLine)
        assertEquals(1, batch.warnings.size)
    }

    @Test
    fun lpmSortingRoutingSyncAndMetadataEnumsWorkConsistently() {
        val unsorted = listOf(
            VPNStaticRoute(cidr = "10.0.0.0/8", action = "vpn"),
            VPNStaticRoute(cidr = "192.168.1.0/24", action = "vpn"),
            VPNStaticRoute(cidr = "192.168.1.0/24", action = "direct"),
            VPNStaticRoute(cidr = "10.20.30.40/32", action = "vpn"),
            VPNStaticRoute(cidr = "fd00::/48", action = "vpn"),
        )
        val sorted = VpnMeta.sortStaticRoutesByLpm(unsorted)
        assertEquals(
            listOf(
                "fd00::/48" to "vpn",
                "10.20.30.40/32" to "vpn",
                "192.168.1.0/24" to "direct",
                "192.168.1.0/24" to "vpn",
                "10.0.0.0/8" to "vpn",
            ),
            sorted.map { it.cidr to it.action },
        )

        // 旧配置仅含 intranetCidrs 时自动补全结构化列表
        val legacyRouting = VPNRoutingConfig(intranetCidrs = listOf("10.0.0.0/8", "172.16.0.0/12"))
        val effective = VpnMeta.effectiveStaticRoutes(legacyRouting)
        assertEquals(2, effective.size)
        assertTrue(effective.all { it.action == "vpn" && it.enabled })

        // 保存静态路由时镜像回 intranetCidrs（仅包含启用中的 vpn 路由）
        val synced = VpnMeta.syncRoutingStaticRoutes(
            routing = legacyRouting,
            routes = listOf(
                VPNStaticRoute(cidr = "10.20.0.0/16", action = "vpn", enabled = true),
                VPNStaticRoute(cidr = "192.168.1.0/24", action = "direct", enabled = true),
                VPNStaticRoute(cidr = "172.20.0.0/16", action = "vpn", enabled = false),
            ),
        )
        assertEquals(listOf("10.20.0.0/16"), synced.intranetCidrs)
        assertEquals(3, synced.staticRoutes.size)

        // 枚举与预设
        assertEquals(VpnRouteMode.Split, VpnMeta.normalizeRouteMode(""))
        assertEquals(VpnRouteMode.Private, VpnMeta.normalizeRouteMode("private"))
        assertEquals(VpnRouteMode.Global, VpnMeta.normalizeRouteMode("GLOBAL"))
        assertEquals(VpnRouteAction.Direct, VpnMeta.normalizeRouteAction("direct"))
        assertEquals(VpnRouteAction.Vpn, VpnMeta.normalizeRouteAction("vpn"))
        assertEquals(3, VpnEditorTab.entries.size)
        assertTrue(VpnMeta.excludeCidrPresets.any { it.cidr == "192.168.1.0/24" })
        assertTrue(VpnMeta.excludeCidrPresets.any { it.cidr == "192.168.0.0/24" })
        assertEquals(
            listOf("", "ipv4-prefer", "ipv4", "ipv6-prefer", "ipv6"),
            VpnMeta.ipVersionOptions.map { it.value },
        )
        assertEquals("", VpnMeta.normalizeIpVersion("dual"))
        assertEquals("ipv4-prefer", VpnMeta.normalizeIpVersion("ipv4-prefer"))

        // 向后兼容：原有 validateCidr 行为保持完好
        assertTrue(VpnMeta.validateCidr("10.0.0.0/8").valid)
        assertFalse(VpnMeta.validateCidr("10.0.0.1").valid)
    }
}
