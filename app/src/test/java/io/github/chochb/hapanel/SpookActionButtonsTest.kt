package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.3.7b3 (HA-Panel#73): Spook action buttons wie action-buttons-feature.ts / action-buttons/state.ts. */
class SpookActionButtonsTest {
    @Test fun registered() {
        assertTrue("custom:spook-action-buttons-feature" in Features.SUPPORTED)
    }

    @Test fun shown() {
        assertTrue(SpookActionButtonsFeature.isShown(JSONObject("""{"icon":"mdi:curtains"}""")))
        assertTrue(SpookActionButtonsFeature.isShown(JSONObject("""{"label":"Auf"}""")))
        assertFalse(SpookActionButtonsFeature.isShown(JSONObject("""{"label":"  ","entity":"light.a"}""")))
    }

    @Test fun actionOf() {
        assertEquals("none", SpookActionButtonsFeature.actionOf(JSONObject("{}")).optString("action"))
        val tap = """{"action":"perform-action","perform_action":"automation.trigger","confirmation":{"text":"A"}}"""
        // ohne confirmation der Taste bleibt die der Aktion
        assertEquals("A", SpookActionButtonsFeature.actionOf(JSONObject("""{"tap_action":$tap}""")).getJSONObject("confirmation").getString("text"))
        assertEquals("A", SpookActionButtonsFeature.actionOf(JSONObject("""{"tap_action":$tap,"confirmation":false}""")).getJSONObject("confirmation").getString("text"))
        // die der Taste gewinnt
        assertEquals("B", SpookActionButtonsFeature.actionOf(JSONObject("""{"tap_action":$tap,"confirmation":{"text":"B"}}""")).getJSONObject("confirmation").getString("text"))
        assertEquals(true, SpookActionButtonsFeature.actionOf(JSONObject("""{"tap_action":{"action":"toggle"},"confirmation":true}""")).get("confirmation"))
    }

    @Test fun active() {
        fun st(s: String) = EntityState(s, JSONObject())
        assertTrue(SpookActionButtonsFeature.isActive("cover.a", st("open")))
        assertFalse(SpookActionButtonsFeature.isActive("cover.a", st("closed")))
        assertTrue(SpookActionButtonsFeature.isActive("timer_list.a", st("2")))
        assertFalse(SpookActionButtonsFeature.isActive("timer_list.a", st("0")))
        assertTrue(SpookActionButtonsFeature.isActive("scene.a", st("unknown")))
        assertFalse(SpookActionButtonsFeature.isActive("light.a", st("off")))
    }
}
