package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** ab 3.4.12b4 (HA-Panel#111): streamline-card wie evaluateVariables/evaluateJavascript (streamline-card 0.2.2). */
class StreamlineCardTest {
    private val tpl = JSONObject("""
        {"default": [{"icon": "mdi:robot-vacuum"}],
         "card": {"type": "tile", "entity": "vacuum.robot", "name": "[[action_name]] ([[map_name]])", "icon": "[[icon]]",
                  "tap_action": {"action": "perform-action", "perform_action": "vacuum.send_command",
                                 "data": {"command": "app_segment_clean", "params": "[[segments]]", "repeat": "[[repeat]]"}}}}
    """)

    @Test fun listVariablesAndDefaults() {
        val vars = JSONArray("""[{"action_name": "Essbereich reinigen"}, {"map_name": "EG"}, {"segments": [6, 7]}, {"repeat": 2}]""")
        val c = StreamlineCard.evaluateVariables(tpl, vars)!!
        assertEquals("Essbereich reinigen (EG)", c.getString("name"))
        assertEquals("mdi:robot-vacuum", c.getString("icon"))
        val data = c.getJSONObject("tap_action").getJSONObject("data")
        assertEquals(JSONArray("[6,7]").toString(), data.getJSONArray("params").toString())
        assertEquals(2, data.getInt("repeat"))
    }

    @Test fun objectVariablesOverrideDefaults() {
        val c = StreamlineCard.evaluateVariables(tpl, JSONObject("""{"icon": "mdi:broom", "action_name": "A", "map_name": "B"}"""))!!
        assertEquals("mdi:broom", c.getString("icon"))
        // nicht gesetzte Variablen bleiben stehen (wie im Original)
        assertEquals("[[segments]]", c.getJSONObject("tap_action").getJSONObject("data").getString("params"))
    }

    @Test fun withoutVariablesAndDefaultCardUnchanged() {
        val t = JSONObject("""{"card": {"type": "tile", "entity": "[[entity]]"}}""")
        assertEquals("[[entity]]", StreamlineCard.evaluateVariables(t, null)!!.getString("entity"))
    }

    @Test fun builtInExampleTile() {
        val t = StreamlineCard.template("example_tile", null)!!
        val c = StreamlineCard.evaluateVariables(t, JSONArray("""[{"entity": "light.kitchen"}]"""))!!
        assertEquals("tile", c.getString("type")); assertEquals("light.kitchen", c.getString("entity"))
        assertEquals("bottom", c.getString("features_position")); assertFalse(c.getBoolean("vertical"))
        // eigene Vorlagen gehen vor
        val own = JSONObject("""{"example_tile": {"card": {"type": "button"}}}""")
        assertEquals("button", StreamlineCard.template("example_tile", own)!!.getJSONObject("card").getString("type"))
        assertNull(StreamlineCard.template("missing", own))
    }

    @Test fun javascriptKeysAreEvaluatedAndRenamed() {
        val c = JSONObject("""{"type": "tile", "name_javascript": "return 'x';", "card_mod": {"style_javascript": "return 'y';"},
            "entities_javascript": ["return 1;", {"icon_javascript": "return 'z';"}], "keep": "return 0;"}""")
        StreamlineCard.evaluateJs(c) { code -> code.removePrefix("return ").removeSuffix(";").trim('\'') }
        assertEquals("x", c.getString("name"))
        assertFalse(c.has("name_javascript"))
        assertEquals("y", c.getJSONObject("card_mod").getString("style"))
        val e = c.getJSONArray("entities")
        assertEquals("1", e.get(0).toString()); assertEquals("z", e.getJSONObject(1).getString("icon"))
        assertEquals("return 0;", c.getString("keep"))
    }

    @Test fun numbersAndBooleansReplaceWithQuotes() {
        assertEquals("""{"a":6,"b":true}""", StreamlineCard.replace(StreamlineCard.replace("""{"a":"[[n]]","b":'[[f]]'}""", "n", 6), "f", true))
        assertEquals("""{"a":1.5}""", StreamlineCard.replace("""{"a":"[[n]]"}""", "n", 1.5))
        assertEquals("""{"a":"x-[[n]]"}""".replace("[[n]]", "6"), StreamlineCard.replace("""{"a":"x-[[n]]"}""", "n", "6"))
    }
}
