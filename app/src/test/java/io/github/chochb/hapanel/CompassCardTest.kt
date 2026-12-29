package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** custom:compass-card (#96): Richtungen, Werte, dynamic_style und Skala wie tomvanswam/compass-card 4.0.0. */
class CompassCardTest {
    private fun st(state: String, attrs: JSONObject = JSONObject()) = EntityState(state, attrs)

    @Test fun parseDirection() {
        assertEquals(270, CompassCard.parseDirection("270", "en").degrees)
        assertEquals("W", CompassCard.parseDirection("270", "en").abbreviation)
        assertEquals("O", CompassCard.parseDirection("90", "de").abbreviation)
        assertEquals(23, CompassCard.parseDirection("nne", "en").degrees)   // 22.5 gerundet wie Math.round
        assertEquals(275, CompassCard.parseDirection("275 °", "en").degrees)
        assertEquals(350, CompassCard.parseDirection("-10", "en").degrees)
        assertEquals("N", CompassCard.parseDirection("355", "en").abbreviation)
        assertTrue(CompassCard.parseDirection("unavailable", "en").unknown)
        assertTrue(CompassCard.parseDirection("ungültig", "de").unknown)
        assertFalse(CompassCard.parseDirection("12", "en").unknown)
    }

    @Test fun languages() {
        assertEquals("cz", CompassCard.resolveLanguage("cs"))
        assertEquals("tw", CompassCard.resolveLanguage("zh-Hant"))
        assertEquals("sr_latn", CompassCard.resolveLanguage("sr-Latn"))
        assertEquals("de", CompassCard.resolveLanguage("de-AT"))
        assertNull(CompassCard.resolveLanguage("xx"))
        assertEquals("ungültig", CompassCard.invalid("de"))
    }

    @Test fun example1WindArrowAndValue() {
        val cfg = JSONObject("""{"type":"custom:compass-card","indicator_sensors":[{"sensor":"sensor.dir","indicator":{"image":"arrow_outward"}}],
            "value_sensors":[{"sensor":"sensor.speed"}],"language":"de","header":{"title":{"value":"Wind"}}}""")
        val states = mapOf("sensor.dir" to st("200"), "sensor.speed" to st("12.6", JSONObject().put("unit_of_measurement", "km/h")))
        val m = CompassCard.Model(cfg, { states[it] }, "en")
        assertTrue(m.showHeader())
        assertEquals(1, m.indicators.size)
        val d = m.direction(m.indicators[0])!!
        assertEquals("SSW", d.abbreviation)
        assertEquals(200, d.degrees)
        assertTrue(m.visible(m.indicators[0].abbr!!))
        assertFalse(m.visible(m.indicators[0].value))
        assertEquals("13", m.value("sensor.speed", false, 0))
        assertEquals("km/h", m.values[0].units)
        // Pfeil 19 / Radius 62: Spitze ragt über den Kreis → Skala < 1
        assertEquals(CompassCard.indicatorScale("arrow_outward", 19.0, 62.0), m.svgScale(), 1e-9)
        assertTrue(m.svgScale() < 1.0)
    }

    @Test fun example2SunAzimuthAttribute() {
        val cfg = JSONObject("""{"indicator_sensors":[{"sensor":"sun.sun","attribute":"azimuth","indicator":{"image":"circle"}}],
            "compass":{"north":{"show":true},"east":{"show":true},"circle":{"background_image":"/local/h.png","background_opacity":0.5}},"value_sensors":[{"sensor":""}]}""")
        val states = mapOf("sun.sun" to st("above_horizon", JSONObject().put("azimuth", 133.7)))
        val m = CompassCard.Model(cfg, { states[it] }, "de")
        assertFalse(m.showHeader())
        assertEquals(0, m.values.size)
        assertEquals(134, m.direction(m.indicators[0])!!.degrees)
        assertTrue(m.visible(m.north)); assertFalse(m.visible(m.south))
        assertEquals("/local/h.png", m.background(m.circle))
        assertEquals(0.5, m.circle.bgOpacity, 0.0)
        assertEquals(setOf("sun.sun"), CompassCard.watched(cfg))
    }

    @Test fun dynamicStyleBandsAndUnknown() {
        val cfg = JSONObject("""{"indicator_sensors":[{"sensor":"sensor.dir","indicator":{"color":"blue","dynamic_style":{"sensor":"sensor.speed",
            "bands":[{"from_value":20,"color":"red"},{"from_value":5,"color":"orange","size":30}],"unknown":{"show":false}}}}]}""")
        val states = HashMap<String, EntityState>()
        states["sensor.dir"] = st("90"); states["sensor.speed"] = st("3")
        fun model() = CompassCard.Model(cfg, { states[it] }, "en")
        var m = model(); val ind = m.indicators[0].indicator!!
        assertEquals("blue", m.color(ind))
        states["sensor.speed"] = st("7"); m = model()
        assertEquals("orange", m.color(m.indicators[0].indicator!!)); assertEquals(30.0, m.size(m.indicators[0].indicator!!), 0.0)
        states["sensor.speed"] = st("25"); m = model()
        assertEquals("red", m.color(m.indicators[0].indicator!!)); assertEquals(30.0, m.size(m.indicators[0].indicator!!), 0.0)
        states["sensor.speed"] = st("unavailable"); m = model()
        assertFalse(m.visible(m.indicators[0].indicator!!))
    }

    @Test fun unknownDirectionModes() {
        val cfg = JSONObject("""{"indicator_sensors":[{"sensor":"sensor.dir"}]}""")
        val states = HashMap<String, EntityState>(); states["sensor.dir"] = st("45")
        val mem = HashMap<String, CompassCard.Dir>()
        CompassCard.Model(cfg, { states[it] }, "en").let { it.direction(it.indicators[0], "last", mem) }
        states["sensor.dir"] = st("unknown")
        val m = CompassCard.Model(cfg, { states[it] }, "en")
        assertEquals(45, m.direction(m.indicators[0], "last", mem)!!.degrees)
        assertEquals(0, m.direction(m.indicators[0], "north", HashMap())!!.degrees)
        assertNull(m.direction(m.indicators[0], "hide", HashMap()))
    }

    @Test fun attributePath() {
        val a = JSONObject().put("forecast", JSONArray().put(JSONObject().put("wind_bearing", 30)))
        assertEquals(30, CompassCard.resolveAttr(a, "forecast[0].wind_bearing"))
        assertEquals(30, CompassCard.resolveAttr(a, "forecast.0.wind_bearing"))
        assertNull(CompassCard.resolveAttr(a, "nope.x"))
    }
}
