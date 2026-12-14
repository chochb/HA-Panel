package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.3b3 (#54): reine Logik der Weather Forecast Card (data/weather.ts, helpers.ts, wfc-forecast-chart.ts). */
class WeatherForecastHacsCardTest {
    private val M = WfcMath
    private val H = 3_600_000L
    private val eps = 1e-9

    private fun fc(h: Int, cond: String, t: Double? = null, tl: Double? = null, pr: Double? = null, pp: Double? = null,
                   ws: Double? = null, wb: Double? = null, uv: Double? = null) =
        WfcMath.Fc(h * H, null, cond, t, tl, pr, pp, null, null, ws, wb, uv, null, null)

    @Test fun parsesForecast() {
        val a = JSONArray().put(JSONObject().put("datetime", "2026-12-14T06:00:00+00:00").put("condition", "rainy")
            .put("temperature", 3.4).put("templow", JSONObject.NULL).put("precipitation", 0.4).put("is_daytime", true))
            .put(JSONObject().put("datetime", "kaputt"))
        val l = M.parse(a)
        assertEquals(1, l.size)
        assertEquals("rainy", l[0].cond)
        assertEquals(3.4, l[0].t!!, eps)
        assertNull(l[0].tl)
        assertEquals(true, l[0].day)
    }

    @Test fun worstCondition() {
        assertEquals("rainy", M.worst(listOf("sunny", "rainy", "cloudy")))
        assertEquals("lightning-rainy", M.worst(listOf("pouring", "lightning-rainy")))
        assertEquals("sunny", M.worst(listOf("sunny")))
        assertEquals("weird", M.worst(listOf("sunny", "weird")))
    }

    @Test fun averageBearingWrapsAroundNorth() {
        assertEquals(0.0, M.avgBearing(listOf(350.0, 10.0)), eps)
        assertEquals(90.0, M.avgBearing(listOf(45.0, 135.0)), eps)
    }

    @Test fun aggregatesAlignedGroups() {
        // Start 1 Uhr, Gruppen zu 3 Stunden: 1–2, 3–5, 6
        val l = listOf(
            fc(1, "sunny", t = 2.0, pr = 0.1, pp = 10.0), fc(2, "rainy", t = 4.0, pr = 0.3, pp = 40.0),
            fc(3, "cloudy", t = 1.0, uv = 1.0), fc(4, "cloudy", t = 2.0, uv = 3.0), fc(5, "fog", t = 3.0),
            fc(6, "sunny", t = 5.0))
        val g = M.aggregate(l, 3) { (it / H).toInt() % 24 }
        assertEquals(3, g.size)
        assertEquals("rainy", g[0].cond)
        assertEquals(3.0, g[0].t!!, eps)
        assertEquals(0.4, g[0].pr!!, 1e-6)
        assertEquals(40.0, g[0].pp!!, eps)
        assertEquals(2 * H + 3_599_000L, g[0].end)
        assertEquals("fog", g[1].cond)
        assertEquals(2.0, g[1].t!!, eps)
        assertNull(g[1].tl)
        assertEquals(3.0, g[1].uv!!, eps)
        assertNull(g[1].pr)
        assertEquals(6, M.aggregate(l, 1) { 0 }.size)
    }

    @Test fun precipitation() {
        assertEquals(8.0, M.maxPrecip("mm", true), eps)
        assertEquals(20.0, M.maxPrecip("mm", false), eps)
        assertEquals(0.3, M.maxPrecip("in", true), eps)
        assertEquals(0, M.barPct(0.05, 8.0))
        assertEquals(10, M.barPct(0.15, 8.0))
        assertEquals(50, M.barPct(4.0, 8.0))
        assertEquals(100, M.barPct(30.0, 8.0))
        assertEquals("", M.precipText(0.04, "mm"))
        assertEquals("0.4 mm", M.precipText(0.4, "mm"))
        assertEquals("0.10 in", M.precipText(0.1, "in"))
        assertTrue(M.hasPrecip(fc(0, "rainy", pp = 5.0)))
        assertFalse(M.hasPrecip(fc(0, "sunny", pr = 0.0)))
    }

    @Test fun scaleLimits() {
        // Spanne < 10 → 10; oben 20 % (2), unten 35 % (3,5 → mindestens 5 mit Tieflinie), sonst 10 % (mindestens 1)
        assertEquals(-5 to 10, M.scaleLimits(listOf(5.0, 8.0), listOf(0.0, 2.0), true))
        assertEquals(4 to 10, M.scaleLimits(listOf(5.0, 8.0), emptyList(), false))
    }

    @Test fun layout() {
        val (item, gap, scroll) = M.layout(400f, 65f, 4)
        assertEquals(66f, item, 1e-3f)
        assertEquals((400f - 4 * 66f) / 3, gap, 1e-3f)
        assertFalse(scroll)
        val (item2, gap2, scroll2) = M.layout(400f, 65f, 24)
        assertEquals(66f, item2, 1e-3f)
        assertEquals(0f, gap2, 1e-3f)
        assertTrue(scroll2)
    }

    @Test fun colours() {
        assertEquals(0xFF289500.toInt(), M.uvColor(2.4))
        assertEquals(0xFFF7E400.toInt(), M.uvColor(2.6))
        assertEquals(0xFF6B49C8.toInt(), M.uvColor(11.0))
        assertEquals(0, M.windLevel(M.windMs(10.0, "km/h")))
        assertEquals(1, M.windLevel(M.windMs(20.0, "km/h")))
        assertEquals(2, M.windLevel(M.windMs(40.0, "km/h")))
        val stops = M.tempStops(-10.0, 34.0, false)
        assertEquals(0f, stops.first().first, 1e-6f)
        assertEquals(1f, stops.last().first, 1e-6f)
    }

    @Test fun attributesConfig() {
        assertEquals(M.CURRENT_ATTRS.size, M.attributes(true).size)
        assertTrue(M.attributes(false).isEmpty())
        assertEquals("humidity", M.attributes("humidity")[0].name)
        val l = M.attributes(JSONArray().put("pressure").put(JSONObject().put("entity", "sensor.x").put("label", "X")))
        assertEquals(2, l.size)
        assertEquals("sensor.x", l[1].entity)
        assertEquals("X", l[1].label)
    }

    @Test fun extrema() {
        val daily = listOf(fc(0, "sunny", t = 6.0, tl = 1.0))
        val hourly = listOf(fc(1, "sunny", t = 7.5), fc(2, "sunny", t = 0.5), fc(30, "sunny", t = 20.0))
        assertEquals(7.5 to 0.5, M.extrema(daily, hourly) { it < 24 * H })
        assertNull(M.extrema(daily, emptyList()) { true })
    }

    @Test fun nightBetweenSunTimes() {
        assertTrue(M.isNight(5 * 60, 8 * 60, 16 * 60))
        assertFalse(M.isNight(12 * 60, 8 * 60, 16 * 60))
        assertTrue(M.isNight(17 * 60, 8 * 60, 16 * 60))
    }

    @Test fun rowSizing() {
        assertEquals(Triple(6, 6, 6), M.rows(JSONObject().put("forecast", JSONObject().put("mode", "chart"))))
        assertEquals(Triple(6, 5, 6), M.rows(JSONObject().put("current", JSONObject().put("show_attributes", true))))
        assertEquals(Triple(3, 3, 4), M.rows(JSONObject().put("show_forecast", false).put("current", JSONObject().put("show_attributes", JSONArray()))))
        assertEquals(Triple(4, 4, 4), M.rows(JSONObject().put("show_current", false).put("forecast", JSONObject().put("mode", "chart"))))
    }

    @Test fun specParses() {
        JSONObject(WeatherForecastHacsCard.specs.getValue("custom:weather-forecast-card"))
    }
}
