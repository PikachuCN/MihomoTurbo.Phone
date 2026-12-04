package com.mihomoturbo.phone.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NotificationTextFormatTest {

    @Test
    fun sanitizeNotificationSingleLine_preservesLongNodeNameOnSingleLineWithoutFlags() {
        val raw = "  \uD83C\uDDED\uD83C\uDDF0 香港原生家宽超长名称高速专线节点 IEPL-Premium-01-Ultra-Low-Latency-2026  "
        val sanitized = sanitizeNotificationSingleLine(raw)

        assertEquals(
            "香港原生家宽超长名称高速专线节点 IEPL-Premium-01-Ultra-Low-Latency-2026",
            sanitized,
        )
        assertFalse(sanitized.contains('\n'))
        assertFalse(sanitized.contains('\r'))
        assertFalse(sanitized.contains('\t'))
        assertFalse(sanitized.contains("\uD83C\uDDED"))
        assertFalse(sanitized.contains("\uD83C\uDDF0"))
    }

    @Test
    fun sanitizeNotificationSingleLine_collapsesCrLfTabsAndConsecutiveSpaces() {
        val raw = "\r\n  香港\r\n专线\n\t多线路   集群\u00A0\u3000BGP  01 \r\n"
        assertEquals("香港 专线 多线路 集群 BGP 01", sanitizeNotificationSingleLine(raw))

        val unicodeBreaks = "日本\u2028东京\u2029高速\u008501"
        assertEquals("日本 东京 高速 01", sanitizeNotificationSingleLine(unicodeBreaks))
    }

    @Test
    fun sanitizeNotificationSingleLine_stripsMultipleFlagsAndEmojiModifiers() {
        val raw = "\uD83C\uDDFA\uD83C\uDDF8\uFE0F  美国洛杉矶 \uD83C\uDDEF\uD83C\uDDF5 中转节点  02 "
        assertEquals("美国洛杉矶 中转节点 02", sanitizeNotificationSingleLine(raw))

        // 仅含国旗符号或空白字符时归零，交由调用方回退默认文案
        assertEquals("", sanitizeNotificationSingleLine("\uD83C\uDDED\uD83C\uDDF0"))
        assertEquals("", sanitizeNotificationSingleLine("  \uD83C\uDDED\uD83C\uDDF0 \r\n \uD83C\uDDFA\uD83C\uDDF8  "))
        assertEquals("", sanitizeNotificationSingleLine(""))
        assertEquals("", sanitizeNotificationSingleLine("   \r\n\t  "))
    }

    @Test
    fun resolveNotificationNodeText_appliesFallbackWhenBlankOrFlagOnly() {
        assertEquals(
            "新加坡 专线 03",
            resolveNotificationNodeText(
                selectedNode = "\uD83C\uDDF8\uD83C\uDDEC 新加坡\r\n专线  03",
                tunActive = true,
                mixedPort = 7890,
            ),
        )
        assertEquals(
            "虚拟网卡运行中",
            resolveNotificationNodeText(
                selectedNode = "   \r\n  ",
                tunActive = true,
                mixedPort = 7890,
            ),
        )
        assertEquals(
            "本地代理 :7891",
            resolveNotificationNodeText(
                selectedNode = "\uD83C\uDDED\uD83C\uDDF0",
                tunActive = false,
                mixedPort = 7891,
            ),
        )
    }

    @Test
    fun resolveTileSubtitle_sanitizesRunningNodeAndHandlesAllStates() {
        assertEquals(
            "连接中",
            resolveTileSubtitle(
                selectedNode = "\uD83C\uDDED\uD83C\uDDF0 香港\n01",
                running = false,
                starting = true,
                connectingLabel = "连接中",
                runningFallbackLabel = "运行中",
                stoppedLabel = "未连接",
            ),
        )
        assertEquals(
            "香港 专线 01",
            resolveTileSubtitle(
                selectedNode = " \uD83C\uDDED\uD83C\uDDF0 香港\r\n  专线\t01 ",
                running = true,
                starting = false,
                connectingLabel = "连接中",
                runningFallbackLabel = "运行中",
                stoppedLabel = "未连接",
            ),
        )
        assertEquals(
            "运行中",
            resolveTileSubtitle(
                selectedNode = " \uD83C\uDDED\uD83C\uDDF0 \r\n ",
                running = true,
                starting = false,
                connectingLabel = "连接中",
                runningFallbackLabel = "运行中",
                stoppedLabel = "未连接",
            ),
        )
        assertEquals(
            "未连接",
            resolveTileSubtitle(
                selectedNode = "香港 01",
                running = false,
                starting = false,
                connectingLabel = "连接中",
                runningFallbackLabel = "运行中",
                stoppedLabel = "未连接",
            ),
        )
    }
}
