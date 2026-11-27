package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CssColorsTest {
    @Test fun bekannteNamen() {
        assertEquals(0xFFFF0000.toInt(), CssColors.of("red"))
        assertEquals(0xFF663399.toInt(), CssColors.of("rebeccapurple"))
        assertEquals(CssColors.of("gray"), CssColors.of("grey"))
    }

    @Test fun unbekannt() = assertNull(CssColors.of("notacolor"))
}
