package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

class IframeRatioTest {
    @Test fun ratios() {
        assertEquals(0.5f, IframeCardType.ratio(""), 0.001f)
        assertEquals(0.75f, IframeCardType.ratio("75%"), 0.001f)
        assertEquals(9f / 16f, IframeCardType.ratio("16:9"), 0.001f)
        assertEquals(9f / 16f, IframeCardType.ratio("16x9"), 0.001f)
        assertEquals(0.5f, IframeCardType.ratio("2"), 0.001f)
        assertEquals(0.5f, IframeCardType.ratio("kaputt"), 0.001f)
    }
}
