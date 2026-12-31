package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.4.9b2: isFullyOpen wie data/cover.ts (HA-Frontend 20261230.0, #57231). */
class CoverStateTest {
    @Test fun positionDecides() {
        assertTrue(CoverState.fullyOpen("open", JSONObject("""{"current_position": 100, "supported_features": 15}""")))
        assertFalse(CoverState.fullyOpen("open", JSONObject("""{"current_position": 40, "supported_features": 3}""")))
    }

    @Test fun withoutPositionOpenWithoutStopIsFullyOpen() {
        assertTrue(CoverState.fullyOpen("open", JSONObject("""{"supported_features": 3}""")))
    }

    @Test fun withoutPositionStoppedPartwayIsNotFullyOpen() {
        // Stopp-Funktion: „open“ kann auch ein unterwegs angehaltener Rollladen sein → Auf bleibt bedienbar
        assertFalse(CoverState.fullyOpen("open", JSONObject("""{"supported_features": 11}""")))
    }

    @Test fun closedIsNeverFullyOpen() {
        assertFalse(CoverState.fullyOpen("closed", JSONObject("""{"supported_features": 3}""")))
        assertFalse(CoverState.fullyOpen(null, null))
    }
}
