package io.github.chochb.hapanel

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class VisibilityTest {
    private val p = FakeStates(
        "light.flur" to ("on" to """{"brightness": 128}"""),
        "sensor.temp" to ("21.5" to "{}"),
        "person.chris" to ("home" to "{}"),
        userId = "u1",
        screenWidthDp = 800,
    )

    private fun ok(json: String, def: String? = null, now: Calendar = Calendar.getInstance()) =
        Visibility.eval(JSONArray(json), p, def, now)

    private fun at(h: Int, m: Int, dow: Int = Calendar.WEDNESDAY): Calendar = Calendar.getInstance().apply {
        set(Calendar.DAY_OF_WEEK, dow); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0)
    }

    @Test fun ohneBedingungSichtbar() = assertTrue(Visibility.eval(null, p, null))

    @Test fun state() {
        assertTrue(ok("""[{"condition":"state","entity":"light.flur","state":"on"}]"""))
        assertFalse(ok("""[{"condition":"state","entity":"light.flur","state":"off"}]"""))
        assertTrue(ok("""[{"condition":"state","entity":"light.flur","state":["off","on"]}]"""))
        assertTrue(ok("""[{"condition":"state","entity":"light.flur","state_not":"off"}]"""))
    }

    @Test fun stateAltesFormatOhneCondition() =
        assertTrue(ok("""[{"entity":"person.chris","state":"home"}]"""))

    @Test fun stateStandardEntitaetDerKarte() =
        assertTrue(ok("""[{"condition":"state","state":"on"}]""", def = "light.flur"))

    @Test fun fehlendeEntitaetGiltAlsUnavailable() {
        assertTrue(ok("""[{"condition":"state","entity":"light.fehlt","state":"unavailable"}]"""))
        assertFalse(ok("""[{"condition":"state","entity":"light.fehlt","state_not":"unavailable"}]"""))
    }

    @Test fun stateAttribut() =
        assertTrue(ok("""[{"condition":"state","entity":"light.flur","attribute":"brightness","state":"128"}]"""))

    @Test fun numericState() {
        assertTrue(ok("""[{"condition":"numeric_state","entity":"sensor.temp","above":20,"below":22}]"""))
        assertFalse(ok("""[{"condition":"numeric_state","entity":"sensor.temp","above":21.5}]"""))
        assertFalse(ok("""[{"condition":"numeric_state","entity":"person.chris","above":0}]"""))
    }

    @Test fun oderUndNicht() {
        assertTrue(ok("""[{"condition":"or","conditions":[{"condition":"state","entity":"light.flur","state":"off"},{"condition":"state","entity":"person.chris","state":"home"}]}]"""))
        assertFalse(ok("""[{"condition":"and","conditions":[{"condition":"state","entity":"light.flur","state":"on"},{"condition":"state","entity":"person.chris","state":"away"}]}]"""))
        assertTrue(ok("""[{"condition":"not","conditions":[{"condition":"state","entity":"light.flur","state":"off"}]}]"""))
    }

    @Test fun mehrereBedingungenMuessenAlleGelten() =
        assertFalse(ok("""[{"condition":"state","entity":"light.flur","state":"on"},{"condition":"user","users":["u2"]}]"""))

    @Test fun benutzer() {
        assertTrue(ok("""[{"condition":"user","users":["u0","u1"]}]"""))
        assertFalse(ok("""[{"condition":"user","users":["u2"]}]"""))
    }

    @Test fun bildschirm() {
        assertTrue(ok("""[{"condition":"screen","media_query":"(min-width: 768px)"}]"""))
        assertFalse(ok("""[{"condition":"screen","media_query":"(max-width: 767px)"}]"""))
    }

    @Test fun zeitfenster() {
        val c = """[{"condition":"time","after":"08:00","before":"18:00"}]"""
        assertTrue(ok(c, now = at(12, 0)))
        assertFalse(ok(c, now = at(19, 0)))
    }

    @Test fun zeitfensterUeberMitternacht() {
        val c = """[{"condition":"time","after":"22:00","before":"06:00"}]"""
        assertTrue(ok(c, now = at(23, 30)))
        assertTrue(ok(c, now = at(5, 0)))
        assertFalse(ok(c, now = at(12, 0)))
    }

    @Test fun wochentage() {
        val c = """[{"condition":"time","weekdays":["sat","sun"]}]"""
        assertTrue(ok(c, now = at(10, 0, Calendar.SUNDAY)))
        assertFalse(ok(c, now = at(10, 0, Calendar.MONDAY)))
    }

    @Test fun unbekannteBedingungGiltAlsErfuellt() = assertTrue(ok("""[{"condition":"location","locations":["home"]}]"""))

    @Test fun entitaetenSammeln() {
        val out = HashSet<String>()
        Visibility.collectEntities(org.json.JSONObject("""{"type":"entities","entities":["light.a",{"entity":"sensor.b"}],
            "card":{"entity_id":["switch.c"]},"tap_action":{"entity":"kein_punkt"}}"""), out)
        assertEquals(setOf("light.a", "sensor.b", "switch.c"), out)
    }

    @Test fun clockWeatherCardSubscribesToSun() {
        val out = HashSet<String>()
        Visibility.collectEntities(org.json.JSONObject("""{"type":"custom:clock-weather-card","entity":"weather.home"}"""), out)
        assertEquals(setOf("weather.home", "sun.sun"), out)
    }
}
