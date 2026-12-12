package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryPresenceTest {
    @Test fun zeroOneIsTheState() {
        val b = BinaryPresence()
        assertEquals(false, b.feed(0f))
        assertEquals(true, b.feed(1f))
        assertEquals(false, b.feed(0f))
    }

    @Test fun otherValueSwitchesToAnalogForGood() {
        val b = BinaryPresence()
        assertEquals(true, b.feed(1f))
        assertNull(b.feed(5f))
        assertTrue(b.analog)
        assertNull(b.feed(0f))
        assertNull(b.feed(1f))
    }

    @Test fun invalidValuesIgnored() {
        val b = BinaryPresence()
        assertNull(b.feed(Float.NaN))
        assertNull(b.feed(-1f))
        assertEquals(false, b.feed(0f))
    }
}
