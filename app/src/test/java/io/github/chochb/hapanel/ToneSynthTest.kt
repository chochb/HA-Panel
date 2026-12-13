package io.github.chochb.hapanel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ToneSynthTest {
    @Test fun alleToeneKurzHoerbarOhneUebersteuerung() {
        for (id in ToneSynth.IDS) {
            val pcm = ToneSynth.render(id)
            assertTrue("$id leer", pcm.isNotEmpty())
            assertTrue("$id zu lang", pcm.size <= ToneSynth.RATE * 4 / 10)
            val peak = pcm.maxOf { abs(it.toInt()) }
            assertTrue("$id zu leise ($peak)", peak > 8000)
            assertTrue("$id übersteuert ($peak)", peak < 30000)
            // weicher Anfang: erste Probe fast still (kein Knacken)
            assertTrue("$id knackt", abs(pcm[0].toInt()) < 2000)
        }
    }

    @Test fun unbekannterTonIstBlip() {
        assertArrayEquals(ToneSynth.render("blip"), ToneSynth.render("gibt-es-nicht"))
    }
}
