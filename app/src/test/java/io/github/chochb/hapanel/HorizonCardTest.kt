package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** custom:horizon-card (#97): suncalc3-Nachbau gegen Werte aus suncalc3 2.0.5 (node), Bahn und Felder wie lovelace-horizon-card 1.5.3. */
class HorizonCardTest {
    private val lat = 48.4; private val lon = 9.99
    private val now = 1798534800000.0   // 2026-12-29 09:00 UTC

    @Test fun sunTimesMatchSuncalc3() {
        val t = HorizonCard.SunCalc.sunTimes(1798542000000.0, lat, lon, 0.0)
        assertEquals(1798543386562.0, t.noon!!, 1.0)
        assertEquals(1798526154286.0, t.dawn!!, 1.0)
        assertEquals(1798560618838.0, t.dusk!!, 1.0)
        assertEquals(1798528356786.0, t.sunrise!!, 1.0)
        assertEquals(1798558416338.0, t.sunset!!, 1.0)
        val polar = HorizonCard.SunCalc.sunTimes(1782036000000.0, 78.2, 15.6, 0.0)
        assertNull(polar.sunrise); assertEquals(1782039635227.0, polar.noon!!, 1.0)
    }

    @Test fun positionsMatchSuncalc3() {
        val p = HorizonCard.SunCalc.sunPosition(now, lat, lon)
        assertEquals(146.9614820485054, p[0], 1e-9); assertEquals(11.612216392350641, p[1], 1e-9)
        val m = HorizonCard.SunCalc.moonPosition(now, lat, lon)
        assertEquals(259.73791195586335, Math.toDegrees(m[0]), 1e-9)
        assertEquals(13.080075315496863, Math.toDegrees(m[1]), 1e-9)
        assertEquals(40.86116779406802, Math.toDegrees(m[2]), 1e-9)
        val i = HorizonCard.SunCalc.moonIllumination(now)
        assertEquals(0.6632030430428711, i.fraction, 1e-12)
        assertEquals("waningGibbousMoon", i.phase)
        assertEquals(1.2686659630311599, i.angle - m[2], 1e-9)   // Radiant wie suncalc3
        val (rise, set) = HorizonCard.SunCalc.moonTimes(1798498800000.0, lat, lon)
        assertEquals(1798583502268.0, rise!!, 1.0); assertEquals(1798539641882.0, set!!, 1.0)
    }

    @Test fun curveAndScale() {
        val c = HorizonCard.Curve(1.0)
        val mid = c.at(c.length / 2)
        assertEquals(275.0, mid[0], 0.5); assertEquals(20.0, mid[1], 0.5)
        val start = c.at(0.0); assertEquals(5.0, start[0], 1e-9); assertEquals(146.0, start[1], 1e-9)
        val d = HorizonCard.Calc(JSONObject(), lat, lon, 0.0, ZoneId.of("Europe/Berlin"), now).compute()
        // Horizont nach dem Verschieben in der Mitte (84), Sonne am Vormittag links der Mitte über dem Horizont
        assertEquals(84.0, d.horizonY + d.offsetY, 1e-9)
        assertTrue(d.scaleY in 0.3..1.0)
        assertTrue(d.sunX < 275 && d.sunX > d.sunriseX)
        assertTrue(d.sunY < d.horizonY)
        assertTrue(d.sunsetX > 275)
        assertEquals(147.0, d.sunAzimuth, 1e-9)
        assertEquals(11.6, d.sunElevation, 1e-9)
        assertEquals(0.0, d.hueReduce, 1e-9)   // Höhe ≥ 10° → volle Farbe
    }

    @Test fun previousDayAfterMidnight() {
        // 00:30 Ortszeit: letzter Sonnenmittag < 12 h? nein (12,5 h) → heutige Zeiten
        val c = HorizonCard.Calc(JSONObject(), lat, lon, 0.0, ZoneId.of("Europe/Berlin"), 1798500600000.0)
        val t = c.sunTimes()
        assertTrue(t.noon > 1798500600000.0)
        assertFalse(c.southernFlip)
        assertTrue(HorizonCard.Calc(JSONObject(), -33.9, 18.4, 0.0, ZoneId.of("Africa/Johannesburg"), now).southernFlip)
    }

    @Test fun fieldsDefaultsAndOverrides() {
        val f = HorizonCard.fields(JSONObject())
        assertTrue(f.getValue("sunrise")); assertTrue(f.getValue("noon")); assertFalse(f.getValue("moon_phase"))
        assertFalse(f.getValue("sun_azimuth"))
        val g = HorizonCard.fields(JSONObject("""{"fields":{"azimuth":true,"moon_azimuth":false,"moon_phase":true}}"""))
        assertTrue(g.getValue("sun_azimuth")); assertFalse(g.getValue("moon_azimuth")); assertTrue(g.getValue("moon_phase"))
        assertTrue(HorizonCard.fields(JSONObject().put("fields", false)).values.none { it })
    }

    @Test fun translations() {
        assertEquals("Sonnenaufgang", HorizonCard.tr("de", "sunrise"))
        assertEquals("Sunrise", HorizonCard.tr("xx", "sunrise"))
        assertEquals("Vollmond", HorizonCard.tr("de", "full_moon"))
        assertNotNull(HorizonCard.MOON_PHASES["thirdQuarterMoon"])
    }
}
