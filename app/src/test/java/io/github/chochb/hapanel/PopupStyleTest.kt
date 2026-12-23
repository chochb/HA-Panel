package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** ab 3.3.6rc1 (HP-151): Pop-up-Aussehen – Vorgabe, Grenzen, Karte über Display, Entitäten für das Zusatz-Abo. */
class PopupStyleTest {
    @Test fun defaults() {
        val s = PopupStyle.parse(null)
        assertEquals("center", s.position); assertEquals("card", s.color); assertEquals(50, s.dim); assertEquals(true, s.closeOutside)
        assertEquals(60, s.autoClose)  // ab 3.4.2b4: schließt standardmäßig nach 60 s
        assertEquals(0, PopupStyle.parse(JSONObject("""{"auto_close": 0}""")).autoClose)  // 0 = nie bleibt möglich
    }

    @Test fun clampsAndIgnoresUnknown() {
        val s = PopupStyle.parse(JSONObject("""{"position": "left", "blur": 99, "opacity": 1, "color": "red", "auto_close": 15}"""))
        assertEquals("center", s.position); assertEquals(40, s.blur); assertEquals(20, s.opacity); assertEquals("card", s.color); assertEquals(15, s.autoClose)
    }

    @Test fun cardOverDisplay() {
        val display = PopupStyle.parse(JSONObject("""{"position": "sheet", "dim": 30, "color": "theme"}"""))
        val s = PopupStyle.parse(JSONObject("""{"position": "center", "color": "#112233"}"""), display)
        assertEquals("center", s.position); assertEquals(30, s.dim); assertEquals("#112233", s.color)
    }

    @Test fun entityIdsOfNestedCards() {
        val c = JSONObject("""{"type": "vertical-stack", "cards": [{"type": "tile", "entity": "light.a"},
            {"type": "entities", "entities": ["sensor.b", {"entity": "switch.c"}, "not an id"]}]}""")
        assertEquals(setOf("light.a", "sensor.b", "switch.c"), M3CardPopup.entityIds(c))
    }
}
