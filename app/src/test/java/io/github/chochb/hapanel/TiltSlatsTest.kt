package io.github.chochb.hapanel


import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** ab 3.3.6b4: Lamellen des Schiebers cover-tilt-position wie HA computeTiltGradient. */
class TiltSlatsTest {
    @Test fun defaultOpenAt100() {
        val s = tiltSlats(JSONObject())
        assertEquals(24, s.size)
        // rechts (Neigung 0) fast geschlossen = breite Lamelle, links (Neigung 100) offen = schmal
        assertEquals(1f, s[23], 0.05f)
        assertEquals(0.2f, s[0], 0.05f)
    }

    @Test fun openInTheMiddle() {
        val s = tiltSlats(JSONObject("""{"open_tilt_position": 50}"""))
        assertEquals(0.2f, s[12], 0.05f)
        assertEquals(1f, s[0], 0.05f)
        assertEquals(1f, s[23], 0.05f)
    }
}
