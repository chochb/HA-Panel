package io.github.chochb.hapanel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerFinishTest {
    private val end = 1_000_000L

    @Test fun naturalEndPulses() {
        val t = TimerFinish()
        assertFalse(t.update("active", end, end - 60_000))
        assertTrue(t.update("idle", null, end))
    }

    @Test fun lastChangedSlightlyBeforeEndCounts() {
        val t = TimerFinish()
        t.update("active", end, end - 60_000)
        assertTrue(t.update("idle", null, end - 900))
    }

    @Test fun cancelBeforeEndIsSilent() {
        val t = TimerFinish()
        t.update("active", end, end - 60_000)
        assertFalse(t.update("idle", null, end - 30_000))
    }

    @Test fun firstStateIdleIsSilent() {
        val t = TimerFinish()
        assertFalse(t.update("idle", null, end))
    }

    @Test fun pausedThenIdleIsSilent() {
        val t = TimerFinish()
        t.update("active", end, end - 60_000)
        assertFalse(t.update("paused", null, end - 30_000))
        assertFalse(t.update("idle", null, end + 10_000))
    }

    @Test fun restartUsesNewEnd() {
        val t = TimerFinish()
        t.update("active", end, end - 60_000)
        assertFalse(t.update("active", end + 60_000, end - 10_000))
        assertFalse(t.update("idle", null, end + 1_000))   // cancelled before the new end
        t.update("active", end + 120_000, end + 2_000)
        assertTrue(t.update("idle", null, end + 120_000))
    }

    @Test fun activeWithoutFinishesAtIsSilent() {
        val t = TimerFinish()
        t.update("active", null, end - 60_000)
        assertFalse(t.update("idle", null, end))
    }
}
