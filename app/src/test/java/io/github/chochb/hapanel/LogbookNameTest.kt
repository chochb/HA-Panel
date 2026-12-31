package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** ab 3.4.9b2: Logbuch-Name wie computeLogbookItem (HA-Frontend 20261230.0, #57243). */
class LogbookNameTest {
    @Test fun loggedEntryKeepsItsName() {
        val ev = JSONObject("""{"entity_id": "sensor.kettle_status", "name": "Kettle", "message": "Water is hot."}""")
        assertEquals("Kettle", logbookName(ev, "sensor.kettle_status", "Status") { "x" })
    }

    @Test fun stateChangeShowsEntityName() {
        val ev = JSONObject("""{"entity_id": "sensor.kettle_status", "name": "Kettle", "state": "on"}""")
        assertEquals("Status", logbookName(ev, "sensor.kettle_status", "Status") { "x" })
    }

    @Test fun automationRunKeepsEntityName() {
        val ev = JSONObject("""{"entity_id": "automation.wake_up", "name": "Wake up", "message": "triggered by time"}""")
        assertEquals("Morning routine", logbookName(ev, "automation.wake_up", "Morning routine") { "x" })
        val sc = JSONObject("""{"entity_id": "script.s", "name": "Logged", "message": "started"}""")
        assertEquals("Script", logbookName(sc, "script.s", "Script") { "x" })
    }

    @Test fun fallbacks() {
        assertEquals("Friendly", logbookName(JSONObject("""{"state": "on"}"""), "light.a", null) { "Friendly" })
        assertEquals("Shown", logbookName(JSONObject("""{"message": "hi"}"""), "light.a", "Shown") { "Friendly" })
    }

    @Test fun valueTakesAtMostSixtyPercent() {
        assertEquals(300, logbookValueMax(500))
        assertEquals(0, logbookValueMax(-20))
    }
}
