package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTest {
    @Test fun schwelleAusEmpfindlichkeit() {
        assertEquals(0.97f, WakeWord.cutoff(0.97f, 50), 0.0001f)
        assertEquals(0.99f, WakeWord.cutoff(0.97f, 0), 0.0001f)
        assertEquals(0.5f, WakeWord.cutoff(0.97f, 100), 0.0001f)
        assertEquals(0.735f, WakeWord.cutoff(0.97f, 75), 0.0001f)
        assertEquals(0.99f, WakeWord.cutoff(0.97f, -10), 0.0001f)
    }
}
