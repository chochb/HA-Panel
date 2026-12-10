package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Kartenvorlage home-connect (assets/card-templates/home-connect.json) durch CardTemplates.resolve. */
class CardTemplatesTest {
    private lateinit var pkg: JSONObject

    @Before fun load() {
        val f = listOf(File("src/main/assets/card-templates/home-connect.json"), File("app/src/main/assets/card-templates/home-connect.json")).first { it.exists() }
        pkg = JSONObject(f.readText())
        val cards = pkg.getJSONObject("cards")
        val defs = cards.keys().asSequence().associateWith { cards.getJSONObject(it) }
        CardTemplates::class.java.getDeclaredField("defs").apply { isAccessible = true }.set(null, defs)
    }

    private fun rows(out: JSONObject): JSONArray = out.getJSONArray("cards").getJSONObject(1).getJSONArray("entities")
    private fun entities(out: JSONObject) = (0 until rows(out).length()).mapNotNull { rows(out).optJSONObject(it)?.optString("entity")?.ifEmpty { null } }

    @Test fun nurGesetzteEntitaeten() {
        val out = CardTemplates.resolve(JSONObject("""{"type":"custom:home-connect-dishwasher-card","entity":"sensor.sm_status",
            "status_entity":"sensor.sm_status","aquastop_entity":"binary_sensor.sm_aquastop","silent_entity":"switch.sm_silent"}"""))!!
        assertEquals(listOf("sensor.sm_status", "binary_sensor.sm_aquastop", "switch.sm_silent"), entities(out))
        // ohne default_expanded: zugeklappt wie das Original (defaults)
        assertEquals(false, out.getJSONObject("collapse").get("expanded"))
        assertEquals(1, out.getJSONObject("collapse").getInt("after"))
        assertTrue((0 until rows(out).length()).none { rows(out).get(it) is JSONArray })
        // Knöpfe nur für gesetzte Entitäten (ohne start/pause/resume/cancel keine Knöpfe)
        assertEquals(0, out.getJSONArray("cards").getJSONObject(2).getJSONArray("cards").length())
    }

    @Test fun programmNamenUndAufgeklappt() {
        val out = CardTemplates.resolve(JSONObject("""{"type":"custom:home-connect-oven-card","entity":"sensor.bo",
            "selected_program_entity":"select.bo_prog","active_program_entity":"sensor.bo_akt","default_expanded":true,
            "program_names":{"cooking_oven_program_heatingmode_hotair":"Heißluft"}}"""))!!
        assertEquals(true, out.getJSONObject("collapse").get("expanded"))
        val sel = (0 until rows(out).length()).map { rows(out).getJSONObject(it) }.first { it.optString("entity") == "select.bo_prog" }
        assertEquals("Heißluft", sel.getJSONObject("state_names").getString("cooking_oven_program_heatingmode_hotair"))
    }

    @Test fun eigeneZeilenMitBedingungen() {
        val out = CardTemplates.resolve(JSONObject("""{"type":"custom:home-connect-dryer-card","entity":"sensor.wm",
            "extra_status":[{"entity":"sensor.wm_twindos_1","name":"TwinDos 1","thresholds":[{"below":15,"color":"red"}]}],
            "extra_program":[{"entity":"input_datetime.wm_start","name":"Startzeit","conditions":[{"entity":"sensor.wm","state":["on","programmed"]}]}],
            "extra_warnings":[{"name":"Mobiler Start aus","icon":"mdi:cellphone-off","conditions":[{"entity":"binary_sensor.wm_mobil","state":"off"}]}]}"""))!!
        val r = (0 until rows(out).length()).map { rows(out).getJSONObject(it) }
        assertEquals("TwinDos 1", r.first { it.optString("entity") == "sensor.wm_twindos_1" }.getString("name"))
        val cond = r.filter { it.optString("type") == "conditional" }
        assertEquals(2, cond.size)
        val prog = cond.first { it.getJSONObject("row").optString("entity") == "input_datetime.wm_start" }
        assertFalse(prog.getJSONObject("row").has("conditions"))
        val warn = cond.first { it.getJSONObject("row").optString("type") == "text" }
        assertEquals("Mobiler Start aus", warn.getJSONObject("row").getString("name"))
        assertEquals("binary_sensor.wm_mobil", warn.getJSONArray("conditions").getJSONObject(0).getString("entity"))
    }

    @Test fun unbekannterTyp() = assertNull(CardTemplates.resolve(JSONObject("""{"type":"custom:unknown-card"}""")))

    @Test fun alleTypenInVorlage() {
        val types = pkg.getJSONObject("cards").keys().asSequence().toSet()
        assertEquals(setOf("dishwasher", "dryer", "washer", "oven", "coffee").map { "custom:home-connect-$it-card" }.toSet(), types)
    }
}
