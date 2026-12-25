package io.github.chochb.hapanel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmRingTest {
    @Test fun wraparoundKeepsNewestInOrder() {
        val r = PcmRing(4)
        r.write(shortArrayOf(1, 2, 3), 3)
        assertEquals(3, r.size)
        r.write(shortArrayOf(4, 5), 2)  // drops 1: buffer = 2,3,4,5
        assertEquals(4, r.size)
        assertArrayEquals(pcm(2, 3, 4, 5), r.toPcmBytes())
        r.write(shortArrayOf(6, 7, 8, 9, 10), 5)  // only last 4 kept
        assertArrayEquals(pcm(7, 8, 9, 10), r.toPcmBytes())
    }

    @Test fun toPcmBytesRespectsMaxSamples() {
        val r = PcmRing(8)
        r.write(shortArrayOf(1, 2, 3, 4, 5), 5)
        assertArrayEquals(pcm(3, 4, 5), r.toPcmBytes(3))
        assertEquals(5, r.size)  // snapshot, not drain
    }

    @Test fun preWakeCapacityMatchesHaDefault() {
        assertEquals(24_000, PcmRing.PRE_WAKE_SAMPLES)
        assertEquals(48_000, PcmRing.PRE_WAKE_SAMPLES * 2)
    }

    @Test fun chunksPreserveOrderAndFlushRemainder() {
        val pcm = ByteArray(50) { it.toByte() }
        val parts = PcmRing.chunks(pcm, 20)
        assertEquals(3, parts.size)
        assertEquals(20, parts[0].size)
        assertEquals(20, parts[1].size)
        assertEquals(10, parts[2].size)
        assertArrayEquals(pcm, parts[0] + parts[1] + parts[2])
        assertTrue(PcmRing.chunks(ByteArray(0), 20).isEmpty())
    }

    private fun pcm(vararg samples: Short): ByteArray = ByteArray(samples.size * 2).also { out ->
        samples.forEachIndexed { i, s ->
            out[i * 2] = (s.toInt() and 0xFF).toByte()
            out[i * 2 + 1] = (s.toInt() shr 8).toByte()
        }
    }
}
