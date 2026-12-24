package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

/** HA frontend #56155: kein „-0“, wenn ein negativer Wert auf 0 rundet. */
class NegZeroTest {
    @Test fun dropsMinusOnZero() {
        assertEquals("0", Ha.noNegZero("-0"))
        assertEquals("0,0", Ha.noNegZero("-0,0"))
        assertEquals("0.00", Ha.noNegZero("-0.00"))
    }

    @Test fun keepsRealNegatives() {
        assertEquals("-1", Ha.noNegZero("-1"))
        assertEquals("-0,1", Ha.noNegZero("-0,1"))
        assertEquals("-10", Ha.noNegZero("-10"))
        assertEquals("0", Ha.noNegZero("0"))
    }
}
