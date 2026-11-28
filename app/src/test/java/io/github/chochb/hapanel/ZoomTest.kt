package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Zoom als Faktor der Systemdichte (HP-087), gleiche Stufen wie Integration 0.44.0. */
class ZoomTest {
    @Test fun x2Range() {
        val p = zoomPercents(720, 280)
        assertEquals(60, p.first()); assertEquals(170, p.last()); assertEquals(true, 100 in p)
    }

    @Test fun xlRange() {
        val p = zoomPercents(1280, 180)
        assertEquals(90, p.first()); assertEquals(200, p.last())
    }

    @Test fun current() {
        assertNull(zoomPercent(0, 280)); assertNull(zoomPercent(280, 280))
        assertEquals(125, zoomPercent(350, 280)); assertEquals(95, zoomPercent(265, 280))
    }
}
