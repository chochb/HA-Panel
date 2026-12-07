package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionMathTest {
    private fun flat(v: Float) = FloatArray(16 * 12) { v }

    @Test fun globalBrightnessChangeIsNoMotion() {
        val (changed, _) = MotionMath.changedCells(flat(150f), flat(80f), 100)
        assertEquals(0, changed)
    }

    @Test fun localChangeIsMotion() {
        val prev = flat(100f)
        val now = flat(100f).also { for (i in 0 until 30) it[i] = 180f }
        val (changed, need) = MotionMath.changedCells(now, prev, 50)
        assertTrue("changed $changed need $need", changed >= need)
    }

    @Test fun smallChangeOnlyAtHighSensitivity() {
        val prev = flat(100f)
        val now = flat(100f).also { for (i in 0 until 6) it[i] = 125f }
        val low = MotionMath.changedCells(now, prev, 1)
        val high = MotionMath.changedCells(now, prev, 100)
        assertTrue(low.first < low.second)
        assertTrue(high.first >= high.second)
    }

    @Test fun lampScalingIsNoMotion() {
        // light on: every cell brighter by 60 % (bright areas gain more in absolute steps)
        val prev = FloatArray(16 * 12) { 40f + (it % 16) * 10f }
        val now = FloatArray(prev.size) { prev[it] * 1.6f }
        val (changed, need) = MotionMath.changedCells(now, prev, 100)
        assertTrue("changed $changed need $need", changed < need)
        assertTrue(MotionMath.lightJump(now, prev))
    }

    @Test fun localMotionIsNoLightJump() {
        val prev = flat(100f)
        val now = flat(100f).also { for (i in 0 until 30) it[i] = 180f }
        assertTrue(!MotionMath.lightJump(now, prev))
    }

    @Test fun luxFromExposure() {
        // EV100 10 at mid grey ≈ 2560 lx (bright room ≈ EV 7–8 → 320–640 lx)
        assertEquals(2560f, MotionMath.luxFrom(10.0, 118f), 1f)
        assertEquals(1280f, MotionMath.luxFrom(10.0, 59f), 1f)
        assertTrue(MotionMath.luxFrom(-20.0, 118f) >= 0f)
    }
}
