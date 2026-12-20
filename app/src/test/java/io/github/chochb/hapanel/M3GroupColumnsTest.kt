package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

/** ab 3.3.7b1: m3-group-card columns wie shared/group-columns.ts (ganze Zahl 1..6, sonst 1). */
class M3GroupColumnsTest {
    @Test fun columns() {
        assertEquals(1, M3GroupCard.columns(null))
        assertEquals(1, M3GroupCard.columns(0))
        assertEquals(1, M3GroupCard.columns(-3))
        assertEquals(2, M3GroupCard.columns(2))
        assertEquals(2, M3GroupCard.columns(2.7))
        assertEquals(3, M3GroupCard.columns("3"))
        assertEquals(6, M3GroupCard.columns(9))
        assertEquals(1, M3GroupCard.columns("abc"))
        assertEquals(1, M3GroupCard.columns(true))
    }
}
