package com.mihomoturbo.phone.ui.proxy

import com.mihomoturbo.phone.core.ProxyItemView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyScreenLogicTest {

    @Test
    fun proxySortMode_containsAllFourModesAndCyclesCleanly() {
        assertEquals(
            listOf(
                ProxySortMode.DEFAULT,
                ProxySortMode.REGION,
                ProxySortMode.DELAY,
                ProxySortMode.SPEED,
            ),
            ProxySortMode.entries,
        )
        assertEquals("默认序", ProxySortMode.DEFAULT.label)
        assertEquals("按地区", ProxySortMode.REGION.label)
        assertEquals("按延迟", ProxySortMode.DELAY.label)
        assertEquals("按速度", ProxySortMode.SPEED.label)

        assertEquals(ProxySortMode.REGION, ProxySortMode.DEFAULT.next())
        assertEquals(ProxySortMode.DELAY, ProxySortMode.REGION.next())
        assertEquals(ProxySortMode.SPEED, ProxySortMode.DELAY.next())
        assertEquals(ProxySortMode.DEFAULT, ProxySortMode.SPEED.next())
    }

    @Test
    fun effectiveDelayForSort_ranksMeasuredBeforeUntestedBeforeBuiltinBeforeTimeout() {
        val fast = ProxyItemView(name = "fast", delayMs = 28, alive = true)
        val slow = ProxyItemView(name = "slow", delayMs = 280, alive = true)
        val untested = ProxyItemView(name = "untested", delayMs = 0, alive = false)
        val builtin = ProxyItemView(name = "DIRECT", kind = "builtin", delayMs = 0, alive = true)
        val timeout = ProxyItemView(name = "timeout", delayMs = -1, alive = false)

        assertTrue(effectiveDelayForSort(fast) < effectiveDelayForSort(slow))
        assertTrue(effectiveDelayForSort(slow) < effectiveDelayForSort(untested))
        assertTrue(effectiveDelayForSort(untested) < effectiveDelayForSort(builtin))
        assertTrue(effectiveDelayForSort(builtin) < effectiveDelayForSort(timeout))
    }

    @Test
    fun groupProxyItemsByRegion_ordersRegionsByPriorityAndSpecialBuckets() {
        val items = listOf(
            ProxyItemView(name = "DIRECT", kind = "builtin", type = "Direct"),
            ProxyItemView(name = "高速节点 01", kind = "direct", countryCode = "UN", countryName = "未知"),
            ProxyItemView(name = "VPN-公司内网", kind = "vpn", type = "tailscale"),
            ProxyItemView(name = "AI 专用", kind = "group", type = "Selector"),
            ProxyItemView(name = "中国回国 01", kind = "direct", countryCode = "CN", countryName = "中国"),
            ProxyItemView(name = "南极科研 01", kind = "direct", countryCode = "AQ", countryName = "南极洲"),
            ProxyItemView(name = "波多黎各 01", kind = "direct", countryCode = "PR", countryName = ""),
            ProxyItemView(name = "波多黎各 02", kind = "direct", countryCode = "PR", countryName = "波多黎各"),
            ProxyItemView(name = "安道尔 01", kind = "direct", countryCode = "AD", countryName = "安道尔"),
            ProxyItemView(name = "法兰克福 01", kind = "direct", countryCode = "DE", countryName = "德国"),
            ProxyItemView(name = "伦敦 01", kind = "direct", countryCode = "UK", countryName = ""),
            ProxyItemView(name = "洛杉矶 01", kind = "direct", countryCode = "US", countryName = "美国"),
            ProxyItemView(name = "狮城 01", kind = "direct", countryCode = "SG", countryName = "新加坡"),
            ProxyItemView(name = "东京 01", kind = "direct", countryCode = "JP", countryName = "日本"),
            ProxyItemView(name = "香港 02", kind = "direct", countryCode = "", countryName = "香港", delayMs = 55, alive = true),
            ProxyItemView(name = "香港 01", kind = "direct", countryCode = "HK", countryName = "", delayMs = 30, alive = true),
            ProxyItemView(name = "台北 01", kind = "direct", countryCode = "TW", countryName = "台湾"),
        )

        val sections = groupProxyItemsByRegion(items)

        // 验证分组顺序：HK(1) < TW(2) < JP(3) < SG(4) < US(5) < GB(7) < DE(8) < AQ(80) < CN(90)
        // < 未知国家(100, 按标题字典序: 安道尔 < 波多黎各) < 策略组(950) < VPN(960) < 其他地区(980) < 内置(990)
        assertEquals(
            listOf(
                "HK",
                "TW",
                "JP",
                "SG",
                "US",
                "GB",
                "DE",
                "AQ",
                "CN",
                "AD",
                "PR",
                "__GROUP__",
                "__VPN__",
                "__OTHER__",
                "__BUILTIN__",
            ),
            sections.map { it.key },
        )
        assertEquals(
            listOf(
                "香港",
                "台湾",
                "日本",
                "新加坡",
                "美国",
                "英国",
                "德国",
                "南极洲",
                "中国",
                "安道尔",
                "波多黎各",
                "策略组",
                "VPN 隧道",
                "其他地区",
                "内置选项",
            ),
            sections.map { it.title },
        )

        // 验证同地区（仅 countryCode 或仅 countryName）合并到同一香港分组
        val hkSection = sections.first { it.key == "HK" }
        assertEquals(1, hkSection.priority)
        assertEquals(listOf("香港 01", "香港 02"), hkSection.items.map { it.name })

        // 验证同未知国家代码合并并升级为中文标题
        val prSection = sections.first { it.key == "PR" }
        assertEquals(100, prSection.priority)
        assertEquals("波多黎各", prSection.title)
        assertEquals(2, prSection.items.size)
    }

    @Test
    fun groupProxyItemsByRegion_sortsIntraSectionByLatencyAndPreservesUntestedOrder() {
        val items = listOf(
            ProxyItemView(name = "HK-timeout-1", countryCode = "HK", countryName = "香港", delayMs = -1, alive = false),
            ProxyItemView(name = "HK-untested-A", countryCode = "HK", countryName = "香港", delayMs = 0, alive = false),
            ProxyItemView(name = "HK-slow", countryCode = "HK", countryName = "香港", delayMs = 240, alive = true),
            ProxyItemView(name = "HK-untested-B", countryCode = "HK", countryName = "香港", delayMs = 0, alive = false, selected = true),
            ProxyItemView(name = "HK-fast", countryCode = "HK", countryName = "香港", delayMs = 32, alive = true),
            ProxyItemView(name = "HK-medium", countryCode = "HK", countryName = "香港", delayMs = 88, alive = true),
            ProxyItemView(name = "HK-untested-C", countryCode = "HK", countryName = "香港", delayMs = 0, alive = false),
            ProxyItemView(name = "HK-timeout-2", countryCode = "HK", countryName = "香港", delayMs = -1, alive = false),
        )

        val sections = groupProxyItemsByRegion(items)
        assertEquals(1, sections.size)

        val hk = sections.single()
        assertEquals("HK", hk.key)
        assertEquals(countryCodeToFlagEmoji("HK"), hk.flagEmoji)
        assertTrue(hk.hasSelected)
        // 已选中的节点置顶，其余按延迟升序 -> 未测速保持原序 -> 超时沉底
        assertEquals(
            listOf(
                "HK-untested-B",
                "HK-fast",
                "HK-medium",
                "HK-slow",
                "HK-untested-A",
                "HK-untested-C",
                "HK-timeout-1",
                "HK-timeout-2",
            ),
            hk.items.map { it.name },
        )
    }

    @Test
    fun groupProxyItemsByRegion_setsHasSelectedFlagAccuratelyAndHandlesEmptyInput() {
        assertTrue(groupProxyItemsByRegion(emptyList()).isEmpty())

        val items = listOf(
            ProxyItemView(name = "香港 01", countryCode = "HK", countryName = "香港", selected = false),
            ProxyItemView(name = "日本 01", countryCode = "JP", countryName = "日本", selected = false),
            ProxyItemView(name = "日本 02", countryCode = "JP", countryName = "日本", selected = true),
            ProxyItemView(name = "VPN-办公", kind = "vpn", selected = false),
            ProxyItemView(name = "DIRECT", kind = "builtin", selected = false),
        )

        val sections = groupProxyItemsByRegion(items)
        // 含已选节点的「日本」分组应排在第一位，且组内「日本 02」排第一位
        assertEquals(listOf("JP", "HK", "__VPN__", "__BUILTIN__"), sections.map { it.key })
        assertEquals(listOf("日本 02", "日本 01"), sections.first().items.map { it.name })
        val selectedByKey = sections.associate { it.key to it.hasSelected }
        assertEquals(
            mapOf(
                "HK" to false,
                "JP" to true,
                "__VPN__" to false,
                "__BUILTIN__" to false,
            ),
            selectedByKey,
        )
    }

    @Test
    fun filterAndSortProxyItems_supportsAllFourSortModes() {
        val items = listOf(
            ProxyItemView(
                name = "US-01",
                countryCode = "US",
                countryName = "美国",
                type = "vless",
                delayMs = 190,
                alive = true,
                realPeakDownloadMbps = 180.0,
            ),
            ProxyItemView(
                name = "HK-02",
                countryCode = "HK",
                countryName = "香港",
                type = "hysteria2",
                delayMs = 95,
                alive = true,
                realPeakDownloadMbps = 90.0,
            ),
            ProxyItemView(
                name = "HK-01",
                countryCode = "HK",
                countryName = "香港",
                type = "shadowsocks",
                delayMs = 36,
                alive = true,
                downloadMbps = 240.0,
                selected = true,
            ),
            ProxyItemView(
                name = "JP-timeout",
                countryCode = "JP",
                countryName = "日本",
                type = "trojan",
                delayMs = -1,
                alive = false,
            ),
            ProxyItemView(
                name = "JP-untested",
                countryCode = "JP",
                countryName = "日本",
                type = "trojan",
                delayMs = 0,
                alive = false,
            ),
            ProxyItemView(
                name = "DIRECT",
                kind = "builtin",
                type = "Direct",
                delayMs = 0,
                alive = true,
            ),
        )

        // 1. DEFAULT：已选节点 HK-01 置顶，其余保持原序
        assertEquals(
            listOf("HK-01", "US-01", "HK-02", "JP-timeout", "JP-untested", "DIRECT"),
            filterAndSortProxyItems(items, "", ProxySortMode.DEFAULT).map { it.name },
        )

        // 2. REGION：香港(36, 95) -> 日本(untested, timeout) -> 美国(190) -> 内置(DIRECT)
        assertEquals(
            listOf("HK-01", "HK-02", "JP-untested", "JP-timeout", "US-01", "DIRECT"),
            filterAndSortProxyItems(items, "", ProxySortMode.REGION).map { it.name },
        )

        // 3. DELAY：已选置顶，其余 95 -> 190 -> untested -> builtin -> timeout
        assertEquals(
            listOf("HK-01", "HK-02", "US-01", "JP-untested", "DIRECT", "JP-timeout"),
            filterAndSortProxyItems(items, "", ProxySortMode.DELAY).map { it.name },
        )

        // 4. SPEED：已选置顶，其余 180 -> 90 -> 0 Mbps 按延迟序(untested, builtin, timeout)
        assertEquals(
            listOf("HK-01", "US-01", "HK-02", "JP-untested", "DIRECT", "JP-timeout"),
            filterAndSortProxyItems(items, "", ProxySortMode.SPEED).map { it.name },
        )

        // 5. 当较慢/靠后地区的 US-01 被选中时，4 种排序模式均将 US-01 放在第一位
        val usSelected = items.map { it.copy(selected = it.name == "US-01") }
        assertEquals("US-01", filterAndSortProxyItems(usSelected, "", ProxySortMode.DEFAULT).first().name)
        assertEquals("US-01", filterAndSortProxyItems(usSelected, "", ProxySortMode.REGION).first().name)
        assertEquals("US-01", filterAndSortProxyItems(usSelected, "", ProxySortMode.DELAY).first().name)
        assertEquals("US-01", filterAndSortProxyItems(usSelected, "", ProxySortMode.SPEED).first().name)
    }

    @Test
    fun filterAndSortProxyItems_combinesSearchWithRegionGrouping() {
        val items = listOf(
            ProxyItemView(
                name = "美国 HY2 01",
                countryCode = "US",
                countryName = "美国",
                type = "hysteria2",
                delayMs = 175,
                alive = true,
            ),
            ProxyItemView(
                name = "香港 VLESS 01",
                countryCode = "HK",
                countryName = "香港",
                type = "vless",
                delayMs = 40,
                alive = true,
            ),
            ProxyItemView(
                name = "香港 HY2 02",
                countryCode = "HK",
                countryName = "香港",
                type = "hysteria2",
                delayMs = 65,
                alive = true,
                selected = true,
            ),
            ProxyItemView(
                name = "香港 HY2 01",
                countryCode = "HK",
                countryName = "香港",
                type = "hysteria2",
                delayMs = 29,
                alive = true,
            ),
            ProxyItemView(
                name = "日本 HY2 01",
                countryCode = "JP",
                countryName = "日本",
                type = "hysteria2",
                delayMs = 72,
                alive = true,
            ),
        )

        // 搜索协议别名 "hy2" 后再按地区分组：保留 HK / JP / US 三组且 HK 组内已选节点置顶
        val filteredHy2 = filterAndSortProxyItems(items, "hy2", ProxySortMode.REGION)
        val sections = groupProxyItemsByRegion(filteredHy2)

        assertEquals(listOf("HK", "JP", "US"), sections.map { it.key })
        assertEquals(listOf("香港 HY2 02", "香港 HY2 01"), sections[0].items.map { it.name })
        assertTrue(sections[0].hasSelected)
        assertFalse(sections[1].hasSelected)
        assertFalse(sections[2].hasSelected)

        // 多词组合搜索（地区 + 协议）
        val filteredHkHy2 = filterAndSortProxyItems(items, "香港 hysteria2", ProxySortMode.REGION)
        assertEquals(listOf("香港 HY2 02", "香港 HY2 01"), filteredHkHy2.map { it.name })
    }

    @Test
    fun resolveHelpers_stripFlagIndicatorsAndNormalizeCountryLabels() {
        val flagged = ProxyItemView(
            name = "\uD83C\uDDED\uD83C\uDDF0 香港高速 01",
            countryCode = "UK",
            countryName = "",
            kind = "direct",
        )
        assertEquals("香港高速 01", resolveItemDisplayName(flagged))
        assertEquals("英国", resolveCountryLabelZh(flagged))

        val unknownBareCode = ProxyItemView(
            name = "节点 PR",
            countryCode = "PR",
            countryName = "PR",
            kind = "direct",
        )
        assertEquals("", resolveCountryLabelZh(unknownBareCode))

        val builtinItem = ProxyItemView(
            name = "DIRECT",
            countryCode = "HK",
            countryName = "香港",
            kind = "builtin",
        )
        assertEquals("", resolveCountryLabelZh(builtinItem))
        assertEquals("", resolveCountryFlagEmoji(builtinItem))

        // 验证国家码与中文地区名回退生成旗帜 Emoji
        assertEquals("\uD83C\uDDED\uD83C\uDDF0", countryCodeToFlagEmoji("HK"))
        assertEquals("\uD83C\uDDEC\uD83C\uDDE7", countryCodeToFlagEmoji("UK"))
        assertEquals("\uD83C\uDDFA\uD83C\uDDF8", countryCodeToFlagEmoji("us"))
        assertEquals("", countryCodeToFlagEmoji("UN"))
        assertEquals("", countryCodeToFlagEmoji("__VPN__"))
        assertEquals("\uD83C\uDDEC\uD83C\uDDE7", resolveCountryFlagEmoji(flagged))
        assertEquals(
            "\uD83C\uDDEF\uD83C\uDDF5",
            resolveCountryFlagEmoji(ProxyItemView(name = "东京 01", countryCode = "", countryName = "日本")),
        )
    }

    @Test
    fun regionCollapseHelpers_toggleAllCollapseAndExpandCleanly() {
        assertFalse(areAllRegionSectionsCollapsed(emptyList(), emptySet()))
        assertTrue(toggleAllRegionSectionsCollapsed(emptyList(), listOf("HK")).isEmpty())

        val sections = groupProxyItemsByRegion(
            listOf(
                ProxyItemView(name = "香港 01", countryCode = "HK", countryName = "香港"),
                ProxyItemView(name = "日本 01", countryCode = "JP", countryName = "日本"),
                ProxyItemView(name = "美国 01", countryCode = "US", countryName = "美国"),
            ),
        )
        assertEquals(listOf("HK", "JP", "US"), sections.map { it.key })

        // 初始全部展开 -> 一键折叠全部
        assertFalse(areAllRegionSectionsCollapsed(sections, emptySet()))
        val collapsedAll = toggleAllRegionSectionsCollapsed(sections, emptyList())
        assertEquals(listOf("HK", "JP", "US"), collapsedAll)
        assertTrue(areAllRegionSectionsCollapsed(sections, collapsedAll.toSet()))

        // 部分折叠 -> 仍优先折叠全部
        assertFalse(areAllRegionSectionsCollapsed(sections, setOf("HK")))
        assertEquals(
            listOf("HK", "JP", "US"),
            toggleAllRegionSectionsCollapsed(sections, listOf("HK")),
        )

        // 含陈旧键但已全部折叠 -> 一键全部展开清空
        val withStale = listOf("HK", "JP", "US", "TW")
        assertTrue(areAllRegionSectionsCollapsed(sections, withStale.toSet()))
        assertTrue(toggleAllRegionSectionsCollapsed(sections, withStale).isEmpty())
    }

    @Test
    fun buildProxySearchSuggestions_emptyQueryReturnsHotRegionsAndCommonProtocols() {
        assertTrue(buildProxySearchSuggestions(emptyList(), "").isEmpty())

        val items = listOf(
            ProxyItemView(name = "香港 HY2 01", countryCode = "HK", countryName = "香港", type = "hysteria2"),
            ProxyItemView(name = "香港 HY2 02", countryCode = "HK", countryName = "香港", type = "hysteria2"),
            ProxyItemView(name = "香港 VLESS 03", countryCode = "HK", countryName = "香港", type = "vless"),
            ProxyItemView(name = "日本 HY2 01", countryCode = "JP", countryName = "日本", type = "hysteria2"),
            ProxyItemView(name = "日本 VLESS 02", countryCode = "JP", countryName = "日本", type = "vless"),
            ProxyItemView(name = "美国 SS 01", countryCode = "US", countryName = "美国", type = "shadowsocks"),
            ProxyItemView(name = "新加坡 Trojan 01", countryCode = "SG", countryName = "新加坡", type = "trojan"),
            ProxyItemView(name = "德国 VLESS 01", countryCode = "DE", countryName = "德国", type = "vless"),
            ProxyItemView(name = "DIRECT", kind = "builtin", type = "Direct"),
            ProxyItemView(name = "AI 专用", kind = "group", type = "Selector"),
        )

        val suggestions = buildProxySearchSuggestions(items, "", maxSuggestions = 6)
        assertEquals(6, suggestions.size)
        // 4 个热门地区（按数量降序、同数按地区优先序：HK(3), JP(2), SG(1), US(1)）+ 2 个常见协议（HY2(3), VLESS(3)）
        assertEquals(
            listOf("香港", "日本", "新加坡", "美国", "HY2", "VLESS"),
            suggestions.map { it.insertQuery },
        )
        assertEquals(
            listOf("地区", "地区", "地区", "地区", "协议", "协议"),
            suggestions.map { it.category },
        )
        assertEquals(listOf(3, 2, 1, 1, 3, 3), suggestions.map { it.count })
    }

    @Test
    fun buildProxySearchSuggestions_nonEmptyQueryMatchesRegionsProtocolsAndNodesWithDedupAndCap() {
        val items = listOf(
            ProxyItemView(name = "香港 HY2 01", countryCode = "HK", countryName = "香港", type = "hysteria2", delayMs = 28, alive = true),
            ProxyItemView(name = "香港 HY2 02", countryCode = "HK", countryName = "香港", type = "hysteria2", delayMs = 45, alive = true),
            ProxyItemView(name = "香港 VLESS 专线", countryCode = "HK", countryName = "香港", type = "vless", delayMs = 35, alive = true),
            ProxyItemView(name = "伦敦 HY2 01", countryCode = "UK", countryName = "", type = "hysteria2", delayMs = 150, alive = true),
            ProxyItemView(name = "日本 Reality 01", countryCode = "JP", countryName = "日本", type = "vless", delayMs = 60, alive = true),
            ProxyItemView(name = "香港 HY2 01", countryCode = "HK", countryName = "香港", type = "hysteria2", delayMs = 28, alive = true),
        )

        // ISO 国家码 "hk" -> 优先建议地区「香港」（附带旗帜），随后补充匹配节点且去重
        val byIso = buildProxySearchSuggestions(items, "hk", maxSuggestions = 4)
        assertEquals(4, byIso.size)
        assertEquals(
            ProxySearchSuggestion("香港", "香港", "地区", 4, flag = countryCodeToFlagEmoji("HK")),
            byIso.first(),
        )
        assertEquals(byIso.map { it.insertQuery.lowercase() }.distinct().size, byIso.size)

        // "uk" 兼容映射到「英国」并生成 GB 旗帜
        val byUk = buildProxySearchSuggestions(items, "uk", maxSuggestions = 6)
        assertEquals(
            ProxySearchSuggestion("英国", "英国", "地区", 1, flag = countryCodeToFlagEmoji("GB")),
            byUk.first(),
        )

        // 协议别名 "hysteria" -> 优先建议协议「HY2」
        val byProtoAlias = buildProxySearchSuggestions(items, "hysteria", maxSuggestions = 6)
        assertEquals(ProxySearchSuggestion("HY2", "HY2", "协议", 4), byProtoAlias.first())

        // 完全匹配已有输入词时排除自身（输入 "香港" 不重复推荐 "香港"，转而推荐具体节点）
        val exactRegion = buildProxySearchSuggestions(items, "香港", maxSuggestions = 6)
        assertFalse(exactRegion.any { it.insertQuery == "香港" })
        assertTrue(exactRegion.all { it.category == "节点" })
        assertTrue(exactRegion.any { it.insertQuery == "香港 HY2 01" })

        // 完全匹配协议词 "HY2" 时排除 "HY2" 自身，仅推荐含 HY2 的具体节点
        val exactProto = buildProxySearchSuggestions(items, "HY2", maxSuggestions = 6)
        assertFalse(exactProto.any { it.insertQuery.equals("HY2", ignoreCase = true) })
        assertTrue(exactProto.all { it.category == "节点" })

        // 节点关键词匹配 + 上限生效
        val byNodeKeyword = buildProxySearchSuggestions(items, "专线", maxSuggestions = 2)
        assertEquals(
            listOf(ProxySearchSuggestion("香港 VLESS 专线", "香港 VLESS 专线", "节点", null, flag = countryCodeToFlagEmoji("HK"))),
            byNodeKeyword,
        )
        assertTrue(buildProxySearchSuggestions(items, "hk", maxSuggestions = 0).isEmpty())
    }
}
