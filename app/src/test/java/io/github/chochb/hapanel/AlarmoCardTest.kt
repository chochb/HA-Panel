package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.2bX (#49): reine Logik der Alarmo-Karte (custom:alarmo-card) wie im Original (data/entity.ts, actions-bar, state-badge). */
class AlarmoCardTest {
    private fun card(json: String = "{}") = JSONObject(json)

    @Test fun supportedActionsInUpstreamOrder() {
        // home 1, away 2, night 4, custom 16, vacation 32 → Reihenfolge away, home, night, vacation, custom_bypass
        assertEquals(listOf("arm_away", "arm_home", "arm_night", "arm_vacation", "arm_custom_bypass"), Alarmo.supportedActions(63))
        assertEquals(listOf("arm_away", "arm_home"), Alarmo.supportedActions(3))
        assertEquals(emptyList<String>(), Alarmo.supportedActions(0))
    }

    @Test fun actionsStartWithDisarm() {
        assertEquals(listOf("disarm", "arm_away", "arm_home", "arm_night"), Alarmo.actions(card(), 7, "disarmed"))
    }

    @Test fun hideOverrides() {
        val c = card("""{"states": {"armed_night": {"hide": true}, "armed_home": {"hide": "armed"}, "disarmed": {"hide": "disarmed"}, "armed_away": {"hide": "never"}}}""")
        // unscharf: home sichtbar (nur bei unscharf), disarm ausgeblendet? "disarmed" = nur wenn nicht unscharf sichtbar
        assertEquals(listOf("arm_away", "arm_home"), Alarmo.actions(c, 7, "disarmed"))
        // scharf: home weg (armed = nur unscharf), disarm sichtbar
        assertEquals(listOf("disarm", "arm_away"), Alarmo.actions(c, 7, "armed_away"))
        assertFalse(Alarmo.buttonVisible("always", "disarmed"))
        assertTrue(Alarmo.buttonVisible(false, "disarmed"))
        assertTrue(Alarmo.buttonVisible(null, "armed_home"))
    }

    @Test fun buttonOrder() {
        val c = card("""{"states": {"armed_home": {"button_order": 1}, "disarmed": {"button_order": 2}}}""")
        assertEquals(listOf("arm_home", "disarm", "arm_away", "arm_night"), Alarmo.actions(c, 7, "disarmed"))
    }

    @Test fun labelsAndIcons() {
        val c = card("""{"states": {"armed_away": {"button_label": "", "button_icon": "mdi:car"}, "armed_home": {"button_label": "Daheim"}}}""")
        assertEquals("", Alarmo.buttonLabel(c, "arm_away"))
        assertEquals("Daheim", Alarmo.buttonLabel(c, "arm_home"))
        assertNull(Alarmo.buttonLabel(c, "disarm"))
        assertEquals("mdi:car", Alarmo.buttonIcon(c, "arm_away"))
        assertEquals("mdi:shield-off", Alarmo.buttonIcon(c, "disarm"))
        // Text, sobald ein Knopf Text hat (disarm ohne button_label)
        assertTrue(Alarmo.hasTextLabel(c, listOf("disarm", "arm_away")))
        val allEmpty = card("""{"states": {"armed_away": {"button_label": ""}, "disarmed": {"button_label": ""}}}""")
        assertFalse(Alarmo.hasTextLabel(allEmpty, listOf("disarm", "arm_away")))
    }

    @Test fun stateLabelAndName() {
        val c = card("""{"name": "", "states": {"triggered": {"state_label": "ALARM!"}}}""")
        assertEquals("ALARM!", Alarmo.stateLabel(c, "triggered"))
        assertNull(Alarmo.stateLabel(c, "disarmed"))
        assertEquals("Alarmo", Alarmo.name(c, JSONObject().put("friendly_name", "Alarmo"), "alarm_control_panel.alarmo"))
        assertEquals("Haus", Alarmo.name(card("""{"name": "Haus"}"""), JSONObject().put("friendly_name", "Alarmo"), "x"))
    }

    @Test fun selectedAndColorState() {
        assertEquals("armed_away", Alarmo.selected("arming", "armed_away"))
        assertEquals("disarmed", Alarmo.selected("disarmed", "armed_away"))
        assertEquals("triggered", Alarmo.colorState(card(), "triggered", "armed_away", 3, false))
        assertEquals("armed_away", Alarmo.colorState(card(), "pending", "armed_away", 3, true))
        // nur noch eine Aktion sichtbar → deren Zustand färbt die Leiste
        val one = card("""{"states": {"disarmed": {"hide": true}, "armed_home": {"hide": true}}}""")
        assertEquals("armed_away", Alarmo.colorState(one, "disarmed", null, 3, true))
        assertEquals("red", Alarmo.configColor(card("""{"states": {"armed_away": {"color": "red"}}}"""), "armed_away"))
    }

    @Test fun countdown() {
        assertEquals(12.5, Alarmo.remaining(12_500, 0), 1e-9)
        assertEquals(0.0, Alarmo.remaining(0, 5_000), 1e-9)
        assertEquals("13", Alarmo.countdownText(12.5))
        assertEquals("0", Alarmo.countdownText(0.2))
        assertEquals(0.5f, Alarmo.fraction(30.6, 60.0), 1e-6f)
        assertEquals(1f, Alarmo.fraction(10.0, 0.0), 1e-6f)
        assertEquals(0f, Alarmo.fraction(0.0, 30.0), 1e-6f)
    }

    @Test fun scaleWithLegacyAndBounds() {
        assertEquals(1.0, Alarmo.scale(card(), "button_scale_actions"), 1e-9)
        assertEquals(1.5, Alarmo.scale(card("""{"button_scale": 1.5}"""), "button_scale_keypad"), 1e-9)
        assertEquals(2.0, Alarmo.scale(card("""{"button_scale": 1.5, "button_scale_keypad": 2}"""), "button_scale_keypad"), 1e-9)
        assertEquals(2.5, Alarmo.scale(card("""{"button_scale_actions": 9}"""), "button_scale_actions"), 1e-9)
    }

    @Test fun codeRequiredAndEvents() {
        assertFalse(Alarmo.codeRequired(JSONObject().put("code_format", JSONObject.NULL)))
        assertTrue(Alarmo.codeRequired(JSONObject().put("code_format", "number")))
        assertTrue(Alarmo.sameArea(JSONObject.NULL, null))
        assertTrue(Alarmo.sameArea("garden", "garden"))
        assertFalse(Alarmo.sameArea("garden", null))
        assertTrue(Alarmo.sameArea(2, "2"))
        assertEquals("armed_night", Alarmo.modeOfCommand("arm_night"))
        assertEquals("armed_home", Alarmo.modeOfCommand("armed_home"))
        assertNull(Alarmo.modeOfCommand(null))
    }

    @Test fun messages() {
        val open = JSONObject().put("open_sensors", JSONObject().put("binary_sensor.door", "on"))
        assertEquals("triggered", Alarmo.message(card(), "triggered", open, false))
        assertEquals("blocking", Alarmo.message(card(), "disarmed", open, true))
        assertNull(Alarmo.message(card(), "disarmed", open, false))
        assertNull(Alarmo.message(card("""{"show_messages": false}"""), "triggered", open, false))
        val bypassed = JSONObject().put("open_sensors", JSONObject.NULL).put("bypassed_sensors", JSONArray().put("binary_sensor.window"))
        assertEquals("bypassed", Alarmo.message(card(), "armed_away", bypassed, false))
        assertNull(Alarmo.message(card("""{"show_bypassed_sensors": false}"""), "armed_away", bypassed, false))
        assertEquals(listOf("binary_sensor.door"), Alarmo.sensorIds(open.opt("open_sensors")))
    }

    @Test fun specParses() {
        for ((_, spec) in AlarmoCard.specs) JSONObject(spec)
        assertTrue(AlarmoCard in CardRegistry.ALL)
    }
}
