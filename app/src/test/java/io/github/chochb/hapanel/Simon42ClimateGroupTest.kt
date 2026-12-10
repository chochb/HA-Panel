package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

/** simon42 getClimateGroup (src/utils/climate-state-utils.ts, #577). */
class Simon42ClimateGroupTest {
    private fun g(state: String?, action: String?) = Simon42ClimateGroupCard.group(state, action)

    @Test fun offStates() {
        listOf("off", "unavailable", "unknown", null).forEach { assertEquals("off", g(it, "heating")) }
    }

    @Test fun actionDecides() {
        assertEquals("heating", g("auto", "heating"))
        assertEquals("cooling", g("heat_cool", "cooling"))
        assertEquals("idle", g("heat", "idle"))
        assertEquals("idle", g("heat", "preheating"))
        assertEquals("idle", g("cool", "drying"))
    }

    @Test fun modeWithoutAction() {
        assertEquals("heating", g("heat", null))
        assertEquals("heating", g("heat", ""))
        assertEquals("cooling", g("cool", null))
        assertEquals("idle", g("auto", null))
        assertEquals("idle", g("fan_only", null))
    }
}
