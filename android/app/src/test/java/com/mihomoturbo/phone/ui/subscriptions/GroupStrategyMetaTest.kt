package com.mihomoturbo.phone.ui.subscriptions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupStrategyMetaTest {

    @Test
    fun allFiveStrategies_haveCompleteZeroEmojiMetadataAndRoutingSteps() {
        assertEquals(5, AllGroupStrategySpecs.size)
        val expectedIds = listOf(
            GROUP_STRATEGY_SMART,
            GROUP_STRATEGY_FINE_GRAINED,
            GROUP_STRATEGY_OVERSEAS_ONLY,
            GROUP_STRATEGY_MINIMAL,
            GROUP_STRATEGY_SUBSCRIPTION,
        )
        assertEquals(expectedIds, AllGroupStrategySpecs.map { it.id })

        AllGroupStrategySpecs.forEach { spec ->
            assertTrue("title blank for ${spec.id}", spec.title.isNotBlank())
            assertTrue("shortLabel blank for ${spec.id}", spec.shortLabel.isNotBlank())
            assertTrue("summary blank for ${spec.id}", spec.summary.isNotBlank())
            assertTrue("description blank for ${spec.id}", spec.description.isNotBlank())
            assertNoEmoji(spec.title)
            assertNoEmoji(spec.shortLabel)
            assertNoEmoji(spec.badgeText)
            assertNoEmoji(spec.summary)
            assertNoEmoji(spec.description)

            if (spec.id != GROUP_STRATEGY_SUBSCRIPTION) {
                assertTrue("groupBadges empty for ${spec.id}", spec.groupBadges.isNotEmpty())
                assertTrue("routingSteps empty for ${spec.id}", spec.routingSteps.size >= 4)
                spec.groupBadges.forEach { badge ->
                    assertTrue(badge.label.isNotBlank())
                    assertNoEmoji(badge.label)
                }
                spec.routingSteps.forEachIndexed { idx, step ->
                    assertEquals(idx + 1, step.stepNumber)
                    assertTrue(step.title.isNotBlank())
                    assertTrue(step.actionLabel.isNotBlank())
                    assertTrue(step.detail.isNotBlank())
                    assertNoEmoji(step.title)
                    assertNoEmoji(step.actionLabel)
                    assertNoEmoji(step.detail)
                }
            }
        }

        assertFalse(groupStrategySpecOf(GROUP_STRATEGY_OVERSEAS_ONLY).usesGeoIP)
        assertTrue(groupStrategySpecOf(GROUP_STRATEGY_SMART).usesGeoIP)
        assertTrue(groupStrategySpecOf(GROUP_STRATEGY_FINE_GRAINED).usesGeoIP)
        assertTrue(groupStrategySpecOf(GROUP_STRATEGY_MINIMAL).usesGeoIP)
    }

    @Test
    fun normalizeAndLookup_handlesCaseAndUnknownFallback() {
        assertEquals(GROUP_STRATEGY_FINE_GRAINED, normalizeGroupStrategy("  FINE_GRAINED "))
        assertEquals(GROUP_STRATEGY_OVERSEAS_ONLY, normalizeGroupStrategy("OVERSEAS_ONLY"))
        assertEquals(GROUP_STRATEGY_MINIMAL, normalizeGroupStrategy("Minimal"))
        assertEquals(GROUP_STRATEGY_SUBSCRIPTION, normalizeGroupStrategy("subscription"))
        assertEquals(GROUP_STRATEGY_SMART, normalizeGroupStrategy(""))
        assertEquals(GROUP_STRATEGY_SMART, normalizeGroupStrategy("unknown_mode"))
        assertEquals("精细场景分流", groupStrategySpecOf("fine_grained").title)
        assertEquals("智能分流（绕过大陆）", groupStrategySpecOf("invalid").title)
    }

    private fun assertNoEmoji(text: String) {
        text.codePoints().forEach { cp ->
            assertFalse("forbidden emoji codepoint U+${cp.toString(16)} in \"$text\"", cp >= 0x1F000)
        }
    }
}
