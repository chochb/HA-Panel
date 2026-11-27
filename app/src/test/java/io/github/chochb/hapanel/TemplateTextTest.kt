package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateTextTest {
    @Test fun ganzeZahlOhneNachkomma() { assertEquals("50", jsText(50.0)); assertEquals("-3", jsText(-3.0)); assertEquals("7", jsText(7f)) }
    @Test fun bruchBleibt() { assertEquals("21.5", jsText(21.5)); assertEquals("0.1", jsText(0.1)) }
    @Test fun nullUndJsonNullLeer() { assertEquals("", jsText(null)); assertEquals("", jsText(JSONObject.NULL)) }
    @Test fun sonderwerteUnveraendert() { assertEquals("NaN", jsText(Double.NaN)); assertEquals("1.0E15", jsText(1e15)) }
    @Test fun textUndBool() { assertEquals("an", jsText("an")); assertEquals("true", jsText(true)); assertEquals("42", jsText(42)) }

    @Test fun vorlageErkannt() {
        assertTrue(TemplateText.isTemplate("{{ states('sensor.x') }}"))
        assertTrue(TemplateText.isTemplate("{% if true %}a{% endif %}"))
        assertFalse(TemplateText.isTemplate("Wohnzimmer {Licht}"))
        assertFalse(TemplateText.isTemplate(""))
    }

    @Test fun mushroomVariablen() {
        val card = JSONObject("""{"type":"custom:mushroom-template-card","entity":"light.flur","area":"flur"}""")
        val v = TemplateText.mushVars(card)
        assertEquals("light.flur", v.getString("entity")); assertEquals("flur", v.getString("area"))
        assertEquals("custom:mushroom-template-card", v.getJSONObject("config").getString("type"))
    }

    @Test fun mushroomVariablenOhneEntitaet() {
        val v = TemplateText.mushVars(JSONObject("""{"type":"x"}"""))
        assertFalse(v.has("entity")); assertFalse(v.has("area")); assertTrue(v.has("config"))
    }

    @Test fun mushroomEntitaetUeberschrieben() =
        assertEquals("sensor.b", TemplateText.mushVars(JSONObject("""{"entity":"sensor.a"}"""), "sensor.b").getString("entity"))
}
