package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTest {
    @Test fun schwelleAusEmpfindlichkeit() {
        assertEquals(0.97f, WakeWord.cutoff(0.97f, 50), 0.0001f)
        assertEquals(0.99f, WakeWord.cutoff(0.97f, 0), 0.0001f)
        assertEquals(0.5f, WakeWord.cutoff(0.97f, 100), 0.0001f)
        assertEquals(0.735f, WakeWord.cutoff(0.97f, 75), 0.0001f)
        assertEquals(0.99f, WakeWord.cutoff(0.97f, -10), 0.0001f)
    }

    /** Pre-wake-Flush: Reihenfolge und Chunk-Größe wie Voice.beginStream (100 ms). */
    @Test fun preWakeFlushOrdering() {
        val samples = ShortArray(PcmRing.PRE_WAKE_SAMPLES) { it.toShort() }
        val ring = PcmRing(PcmRing.PRE_WAKE_SAMPLES)
        ring.write(samples, samples.size)
        val pcm = ring.toPcmBytes()
        assertEquals(PcmRing.PRE_WAKE_SAMPLES * 2, pcm.size)
        val chunks = PcmRing.chunks(pcm, Voice.CHUNK * 2)
        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.dropLast(1).all { it.size == Voice.CHUNK * 2 })
        val joined = chunks.reduce { a, b -> a + b }
        assertEquals(pcm.size, joined.size)
        // erstes und letztes Sample (LE)
        assertEquals(0, joined[0].toInt() and 0xFF)
        assertEquals(0, joined[1].toInt() and 0xFF)
        val last = (PcmRing.PRE_WAKE_SAMPLES - 1).toShort().toInt()
        assertEquals(last and 0xFF, joined[joined.size - 2].toInt() and 0xFF)
        assertEquals((last shr 8) and 0xFF, joined[joined.size - 1].toInt() and 0xFF)
        // ohne Verifikation: leerer Puffer → kein Flush
        assertTrue(PcmRing.chunks(ByteArray(0), Voice.CHUNK * 2).isEmpty())
        assertFalse(EspVoice.FEATURES and EspVoice.FEATURE_WAKE_WORD_AUDIO == 0)
    }

    /** ab 3.3.9b3 (Int#59): Manifest des eigenen Aktivworts wie ESPHome micro_wake_word v2. */
    @Test fun eigenesAktivwortManifest() {
        val ok = """{"type":"micro","wake_word":"Hey Aether","model":"hey_aether.tflite","version":2,
            "micro":{"probability_cutoff":0.9,"sliding_window_size":5,"feature_step_size":10}}"""
        assertEquals(5, CustomWakeWord.checkManifest(JSONObject(ok)).optInt("sliding_window_size"))
        for (bad in listOf(
            """{"type":"openwakeword","model":"a.tflite","version":2,"micro":{}}""",
            """{"type":"micro","model":"a.tflite","version":1,"micro":{}}""",
            """{"type":"micro","version":2,"micro":{}}""",
            """{"type":"micro","model":"a.tflite","version":2}""",
            """{"type":"micro","model":"a.tflite","version":2,"micro":{"feature_step_size":20}}""",
            """{"type":"micro","model":"a.tflite","version":2,"micro":{"probability_cutoff":1.5}}""",
        )) assertThrows(IllegalArgumentException::class.java) { CustomWakeWord.checkManifest(JSONObject(bad)) }
    }
}
