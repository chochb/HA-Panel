package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReflectanceTest {
    @Test fun restingLevelIsNotNear() {
        val r = Reflectance()
        repeat(50) { assertFalse(r.feed(20f + (it % 3), it * 100L)) }
    }

    @Test fun personAndHandAreNear() {
        val r = Reflectance()
        repeat(20) { r.feed(20f, it * 100L) }
        assertTrue(r.feed(60f, 3000))
        assertTrue(r.feed(500f, 3100))
    }

    @Test fun hysteresisReleasesBelowHalfThreshold() {
        val r = Reflectance(delta = 20)
        repeat(20) { r.feed(20f, it * 100L) }
        assertTrue(r.feed(45f, 3000))
        assertTrue(r.feed(32f, 3100))   // still above base + 10
        assertFalse(r.feed(25f, 3200))
    }

    @Test fun baselineFollowsDrift() {
        val r = Reflectance(delta = 20)
        var t = 0L
        repeat(20) { r.feed(20f, t); t += 100 }
        // slow drift upwards by 1 per step never triggers
        for (v in 21..60) repeat(5) { assertFalse(r.feed(v.toFloat(), t)); t += 100 }
        // drops are taken at once
        r.feed(10f, t); assertEquals(10f, r.baseline, 0.01f)
    }

    @Test fun stuckNearBecomesNewBaseline() {
        val r = Reflectance(delta = 20, stuckMs = 1000)
        repeat(5) { r.feed(20f, it * 100L) }
        assertTrue(r.feed(200f, 1000))
        assertFalse(r.feed(200f, 2500))
        assertFalse(r.feed(205f, 2600))
    }

    @Test fun thresholdIsClamped() {
        val r = Reflectance(delta = 1)
        repeat(5) { r.feed(20f, it * 100L) }
        assertFalse(r.feed(23f, 600))   // min delta 5
        assertTrue(r.feed(26f, 700))
    }
}
