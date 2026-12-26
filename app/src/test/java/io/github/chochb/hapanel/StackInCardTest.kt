package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** custom:stack-in-card (#86): Regeln für die Flächen enthaltener Karten. */
class StackInCardTest {
    @Test fun outsideNothingIsDropped() {
        assertNull(StackInCard.current)
        assertFalse(StackInCard.dropBackground())
    }

    @Test fun insideBackgroundIsDropped() = StackInCard.with(StackInCard.Bare(true, true, true)) {
        assertTrue(StackInCard.dropBackground())
    }

    @Test fun keepBackgroundOption() = StackInCard.with(StackInCard.Bare(false, true, true)) {
        assertFalse(StackInCard.dropBackground())
    }

    @Test fun keepBackgroundCssVariable() = StackInCard.with(StackInCard.Bare(true, true, true)) {
        Theme.withVars(mapOf("keep-background" to "'true'")) { assertFalse(StackInCard.dropBackground()) }
        Theme.withVars(mapOf("keep-background" to "false")) { assertTrue(StackInCard.dropBackground()) }
    }

    @Test fun nestedRestoresOuter() {
        val outer = StackInCard.Bare(true, false, true)
        StackInCard.with(outer) {
            StackInCard.with(null) { assertNull(StackInCard.current) }
            assertEquals(outer, StackInCard.current)
        }
        assertNull(StackInCard.current)
    }
}
