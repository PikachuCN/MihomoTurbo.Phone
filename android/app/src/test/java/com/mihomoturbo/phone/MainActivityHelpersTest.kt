package com.mihomoturbo.phone

import com.mihomoturbo.phone.ui.components.SemanticTone
import org.junit.Assert.assertEquals
import org.junit.Test

class MainActivityHelpersTest {

    @Test
    fun resolveTopBarProxyMode_mapsRuleGlobalDirectAndFallbacks() {
        val rule = resolveTopBarProxyMode(statusMode = "rule", configMode = "global")
        assertEquals("规则", rule.label)
        assertEquals(SemanticTone.Accent, rule.tone)

        val global = resolveTopBarProxyMode(statusMode = "", configMode = "GLOBAL")
        assertEquals("全局", global.label)
        assertEquals(SemanticTone.Amber, global.tone)

        val direct = resolveTopBarProxyMode(statusMode = " direct ", configMode = "rule")
        assertEquals("直连", direct.label)
        assertEquals(SemanticTone.Emerald, direct.tone)

        val unknown = resolveTopBarProxyMode(statusMode = "invalid", configMode = "unknown")
        assertEquals("规则", unknown.label)
    }

    @Test
    fun formatSessionTrafficSummary_formatsIdleZeroAndActiveBreakdown() {
        assertEquals(
            "本次累计 0 B",
            formatSessionTrafficSummary(running = false, upTotalBytes = 1024L, downTotalBytes = 2048L),
        )
        assertEquals(
            "本次累计 0 B",
            formatSessionTrafficSummary(running = true, upTotalBytes = 0L, downTotalBytes = 0L),
        )
        assertEquals(
            "本次累计 3.00 MB · ↑ 1.00 MB · ↓ 2.00 MB",
            formatSessionTrafficSummary(
                running = true,
                upTotalBytes = 1024L * 1024L,
                downTotalBytes = 2L * 1024L * 1024L,
            ),
        )
    }
}
