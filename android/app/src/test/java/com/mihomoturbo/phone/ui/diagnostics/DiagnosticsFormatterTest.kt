package com.mihomoturbo.phone.ui.diagnostics

import com.mihomoturbo.phone.core.AIUnlock
import com.mihomoturbo.phone.core.ExitIPInfo
import com.mihomoturbo.phone.core.ExitIPProfileSlot
import com.mihomoturbo.phone.core.ExitRiskReport
import com.mihomoturbo.phone.core.ProxyGroupView
import com.mihomoturbo.phone.core.ProxyItemView
import com.mihomoturbo.phone.core.RouteMatchInfo
import com.mihomoturbo.phone.core.SiteConnectivityReport
import com.mihomoturbo.phone.core.SiteRouteItem
import com.mihomoturbo.phone.core.StreamingReport
import com.mihomoturbo.phone.core.StreamingUnlock
import com.mihomoturbo.phone.core.UnlockStatus
import com.mihomoturbo.phone.ui.components.SemanticTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsFormatterTest {

    @Test
    fun maskIpAddress_handlesIpv4Ipv6CidrAndUnmasked() {
        assertEquals("--", maskIpAddress("", masked = true))
        assertEquals("104.28.12.34", maskIpAddress("104.28.12.34", masked = false))
        assertEquals("104.28.*.*", maskIpAddress("104.28.12.34", masked = true))
        assertEquals("104.28.*.*/24", maskIpAddress("104.28.12.34/24", masked = true))
        assertEquals("2606:4700:****:****", maskIpAddress("2606:4700:4700::1111", masked = true))
        assertEquals("2001:db8:****:****/64", maskIpAddress("2001:db8::1/64", masked = true))
        assertEquals("2606:4700::1111", maskIpAddress("2606:4700::1111", masked = false))

        assertEquals(
            "出口 203.0.*.* 存在异常",
            maskIpInText("出口 203.0.113.45 存在异常", masked = true),
        )
        assertEquals(
            "出口 203.0.113.45 存在异常",
            maskIpInText("出口 203.0.113.45 存在异常", masked = false),
        )
    }

    @Test
    fun formatCountryBadgesAndUnlockStatuses_matchExpectedSemantics() {
        assertEquals("美国 · 洛杉矶", formatCountryWithCity("US", "", "United States", "洛杉矶"))
        assertEquals("中国 · 上海", formatCountryWithCity("CN", "中国", "China", "中国·上海"))
        assertEquals("日本", formatUnlockRegion("JP", ""))
        assertEquals("香港", formatUnlockRegion("HK", "香港"))

        val residential = formatExitIpTypeBadge(ExitIPInfo(isResidential = true, ipType = "Residential"))
        assertEquals("家宽住宅", residential.label)
        assertEquals(SemanticTone.Emerald, residential.tone)

        val broadcast = formatExitIpTypeBadge(ExitIPInfo(isBroadcast = true))
        assertEquals("广播 IP", broadcast.label)
        assertEquals(SemanticTone.Amber, broadcast.tone)

        val datacenter = formatExitIpTypeBadge(ExitIPInfo(isDatacenter = true, ipType = "Datacenter"))
        assertEquals("机房 IP", datacenter.label)
        assertEquals(SemanticTone.Neutral, datacenter.tone)

        assertEquals(LabelTone("可用", SemanticTone.Emerald), formatUnlockStatus(UnlockStatus(status = "unlocked"), isStreaming = false))
        assertEquals(LabelTone("完整解锁", SemanticTone.Emerald), formatUnlockStatus(UnlockStatus(status = "unlocked"), isStreaming = true))
        assertEquals(LabelTone("仅自制剧", SemanticTone.Amber), formatUnlockStatus(UnlockStatus(status = "originals_only"), isStreaming = true))
        assertEquals(LabelTone("已封禁", SemanticTone.Rose), formatUnlockStatus(UnlockStatus(status = "blocked"), isStreaming = false))
        assertEquals(LabelTone("未检测", SemanticTone.Neutral), formatUnlockStatus(UnlockStatus(), isStreaming = false))

        assertEquals(LabelTone("极低风险", SemanticTone.Emerald), formatRiskLevelLabel("very_low"))
        assertEquals(LabelTone("低风险", SemanticTone.Emerald), formatRiskLevelLabel("low"))
        assertEquals(LabelTone("中风险", SemanticTone.Amber), formatRiskLevelLabel("elevated"))
        assertEquals(LabelTone("中风险", SemanticTone.Amber), formatRiskLevelLabel("medium"))
        assertEquals(LabelTone("高风险", SemanticTone.Rose), formatRiskLevelLabel("high"))
        assertEquals(LabelTone("极高风险", SemanticTone.Rose), formatRiskLevelLabel("very_high"))
    }

    @Test
    fun resolveApplicableGroupsForNode_filtersManualSelectAndPrioritizesCoreGroups() {
        val groups = listOf(
            ProxyGroupView(
                name = "自动测速组",
                type = "URLTest",
                all = listOf("日本 01"),
            ),
            ProxyGroupView(
                name = "日本节点",
                type = "Selector",
                all = listOf("日本 01", "日本 02"),
            ),
            ProxyGroupView(
                name = "流媒体解锁",
                type = "Selector",
                all = listOf("日本 01", "新加坡 01"),
            ),
            ProxyGroupView(
                name = "AI 专用",
                type = "select",
                items = listOf(ProxyItemView(name = "日本 01")),
            ),
            ProxyGroupView(
                name = "节点选择",
                type = "Selector",
                all = listOf("日本 01", "香港 01"),
            ),
            ProxyGroupView(
                name = "其他分组",
                type = "Selector",
                all = listOf("香港 01"),
            ),
        )

        val matched = resolveApplicableGroupsForNode(groups, "日本 01")
        assertEquals(
            listOf("节点选择", "AI 专用", "流媒体解锁", "日本节点"),
            matched.map { it.name },
        )
        assertTrue(resolveApplicableGroupsForNode(groups, "不存在节点").isEmpty())
    }

    @Test
    fun evaluatePresetRouteHealth_matchesGoSiteHealthRulesAcrossModes() {
        val domesticViaProxy = evaluatePresetRouteHealth(
            expectedRoute = "direct",
            route = RouteMatchInfo(mode = "rule", action = "proxy"),
        )
        assertEquals("warn", domesticViaProxy.first)
        assertEquals("提醒：国内站点走代理", domesticViaProxy.second)

        val overseasViaDirect = evaluatePresetRouteHealth(
            expectedRoute = "proxy",
            route = RouteMatchInfo(mode = "rule", action = "direct"),
        )
        assertEquals("warn", overseasViaDirect.first)
        assertEquals("提醒：海外未走代理", overseasViaDirect.second)

        val directModeOverseas = evaluatePresetRouteHealth(
            expectedRoute = "proxy",
            route = RouteMatchInfo(mode = "direct", action = "direct"),
        )
        assertEquals("warn", directModeOverseas.first)
        assertEquals("当前处于直连模式", directModeOverseas.second)

        val directModeDomestic = evaluatePresetRouteHealth(
            expectedRoute = "direct",
            route = RouteMatchInfo(mode = "direct", action = "direct"),
        )
        assertEquals("info", directModeDomestic.first)
        assertEquals("直连模式访问", directModeDomestic.second)

        val globalModeDirectSiteViaProxy = evaluatePresetRouteHealth(
            expectedRoute = "direct",
            route = RouteMatchInfo(mode = "global", action = "proxy"),
        )
        assertEquals("info", globalModeDirectSiteViaProxy.first)
        assertEquals("全局模式走代理", globalModeDirectSiteViaProxy.second)

        val rejected = evaluatePresetRouteHealth(
            expectedRoute = "proxy",
            route = RouteMatchInfo(mode = "rule", action = "reject"),
        )
        assertEquals("warn", rejected.first)
        assertEquals("命中拦截规则 (REJECT)", rejected.second)
    }

    @Test
    fun buildDiagnosticsSummaryText_respectsIpMaskingAndContainsNoEmoji() {
        val exitReport = ExitRiskReport(
            generatedAt = "2026-12-02T16:00:00Z",
            targetKind = "active",
            targetName = "当前出口",
            purityScore = 92.0,
            riskLevel = "low",
            verdict = "safe",
            verdictTitle = "纯净家宽出口",
            manualSelectSafe = true,
            exitIp = ExitIPInfo(
                ip = "203.0.113.88",
                countryCode = "JP",
                countryNameZh = "日本",
                city = "东京",
                asn = 2516,
                isp = "KDDI",
                ipType = "Residential",
                isResidential = true,
            ),
            exitSlots = listOf(
                ExitIPProfileSlot(
                    slotKey = "main",
                    roles = listOf("主出口"),
                    proxyName = "香港 01",
                    exitIp = ExitIPInfo(ip = "198.51.100.7"),
                    purityScore = 76.0,
                    verdict = "caution",
                ),
                ExitIPProfileSlot(
                    slotKey = "ai",
                    roles = listOf("AI 专用"),
                    proxyName = "日本家宽 01",
                    exitIp = ExitIPInfo(ip = "203.0.113.88"),
                    purityScore = 92.0,
                    verdict = "safe",
                ),
            ),
            ai = AIUnlock(
                chatgpt = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 142.0, outbound = "日本家宽 01"),
                claude = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 168.0),
                gemini = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 95.0),
                perplexity = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 120.0),
                copilot = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 110.0),
            ),
            aiUnlockedCount = 5,
            aiTotalCount = 5,
            positiveTags = listOf("住宅家宽", "低风险 ASN"),
            suggestions = listOf("保持手动选择节点 203.0.113.88 以免 IP 漂移"),
        )
        val streamingReport = StreamingReport(
            unlockedCount = 5,
            totalCount = 6,
            streaming = StreamingUnlock(
                netflix = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 180.0),
                disneyPlus = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 210.0),
                youtube = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 88.0),
                tiktok = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 155.0),
                spotify = UnlockStatus(status = "unlocked", region = "JP", regionZh = "日本", latencyMs = 132.0),
                bilibiliHkmotw = UnlockStatus(status = "unsupported", region = "JP", regionZh = "日本"),
            ),
        )
        val siteReport = SiteConnectivityReport(
            proxyMode = "rule",
            totalCount = 20,
            reachableCount = 19,
            directCount = 4,
            proxyCount = 16,
            warnCount = 1,
            items = listOf(
                SiteRouteItem(
                    id = "baidu",
                    name = "百度",
                    category = "domestic",
                    host = "www.baidu.com",
                    reachable = true,
                    route = RouteMatchInfo(mode = "rule", action = "proxy", outbound = "香港 01"),
                    routeHealth = "warn",
                    routeNote = "提醒：国内站点走了代理",
                ),
            ),
        )

        val maskedSummary = buildDiagnosticsSummaryText(exitReport, streamingReport, siteReport, maskIp = true)
        assertTrue(maskedSummary.contains("203.0.*.*"))
        assertTrue(maskedSummary.contains("198.51.*.*"))
        assertFalse(maskedSummary.contains("203.0.113.88"))
        assertFalse(maskedSummary.contains("198.51.100.7"))
        assertTrue(maskedSummary.contains("AI 平台解锁 (5/5)"))
        assertTrue(maskedSummary.contains("流媒体解锁 (5/6)"))
        assertTrue(maskedSummary.contains("百度 [www.baidu.com]"))
        assertFalse("报告文本不得包含 emoji", containsEmojiOrFlag(maskedSummary))

        val unmaskedSummary = buildDiagnosticsSummaryText(exitReport, streamingReport, siteReport, maskIp = false)
        assertTrue(unmaskedSummary.contains("203.0.113.88"))
        assertTrue(unmaskedSummary.contains("198.51.100.7"))
    }

    private fun containsEmojiOrFlag(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isEmoji = (cp in 0x1F1E6..0x1F1FF) ||
                (cp in 0x1F300..0x1FAFF) ||
                (cp in 0x2600..0x27BF)
            if (isEmoji) return true
            i += Character.charCount(cp)
        }
        return false
    }
}
