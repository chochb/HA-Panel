package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FarLevelTest {
    @Test fun firstValueIsFree() {
        assertFalse(FarLevel().feed(1f, 5f))
    }

    @Test fun sensorBelowMaxRangeIsFreeAtItsFarLevel() {
        val f = FarLevel()
        assertFalse(f.feed(1f, 5f))
        assertTrue(f.feed(0f, 5f))
        assertFalse(f.feed(1f, 5f))
        assertEquals(1f, f.far)
    }

    @Test fun wellBehavedSensorUnchanged() {
        val f = FarLevel()
        assertFalse(f.feed(5f, 5f))
        assertTrue(f.feed(0f, 5f))
        assertFalse(f.feed(5f, 5f))
    }

    @Test fun valuesAboveRangeAreCapped() {
        val f = FarLevel()
        assertFalse(f.feed(8f, 5f))
        assertEquals(5f, f.far)
        assertTrue(f.feed(3f, 5f))
    }
}
