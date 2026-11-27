package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashBudgetTest {
    private val min = 60_000L

    @Test fun ersterAbsturzNeustart() = assertTrue(CrashBudget.allowed(emptyList(), 10 * min))

    @Test fun dreiIn5MinutenDannSchluss() {
        val now = 10 * min
        assertTrue(CrashBudget.allowed(listOf(now - 2 * min, now - min), now))
        assertFalse(CrashBudget.allowed(listOf(now - 3 * min, now - 2 * min, now - min), now))
    }

    @Test fun alteAbstuerzeZaehlenNicht() =
        assertTrue(CrashBudget.allowed(listOf(10 * min - 6 * min, 10 * min - 5 * min, 10 * min - min), 10 * min))

    @Test fun merkenBehaeltNurFensterUndMax() {
        val now = 10 * min
        assertEquals(listOf(now - 2 * min, now - min, now),
            CrashBudget.remember(listOf(now - 8 * min, now - 3 * min, now - 2 * min, now - min), now))
    }
}
