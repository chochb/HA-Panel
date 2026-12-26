package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Testdaten mit aioesphomeapi (api_pb2, SerializeToString) bzw. python-zstandard erzeugt (3.4.2b2).
// WAKE_WORD_AUDIO: aioesphomeapi VoiceAssistantFeature (1<<7), SubscriptionFlag (1<<3), Event 10/13.
class EspVoiceTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun wakeWordAudioFeatureFlag() {
        // VoiceAssistantFeature: VOICE_ASSISTANT|API_AUDIO|TIMERS|ANNOUNCE|START_CONVERSATION|WAKE_WORD_AUDIO
        assertEquals(1 or 4 or 8 or 16 or 32 or 128, EspVoice.FEATURES)
        assertTrue(EspVoice.FEATURES and EspVoice.FEATURE_WAKE_WORD_AUDIO != 0)
        assertEquals(128, EspVoice.FEATURE_WAKE_WORD_AUDIO)
        assertEquals(8L, EspVoice.SUBSCRIBE_WAKE_WORD_AUDIO)
    }

    @Test fun subscribeFlagsWakeWordAudio() {
        assertFalse(EspVoice.subscribeWantsWakeWordAudio(false, 4 or 8))
        assertFalse(EspVoice.subscribeWantsWakeWordAudio(true, 4))  // nur API_AUDIO
        assertTrue(EspVoice.subscribeWantsWakeWordAudio(true, 4 or 8))
        assertTrue(EspVoice.subscribeWantsWakeWordAudio(true, 8))  // ESPHome prüft nur Bit 8
    }

    @Test fun sitzungsStartMitPreWakeAudio() {
        val wake = EspVoice.WakeAudio("hey_jarvis", 48_000, 0.75f, 0.5f)
        val p = EspVoice.request("hey_jarvis", EspVoice.Audio(2, 10, 1.5f), wake)
        val f = Proto.fields(p)
        assertEquals(true, f.firstOrNull { it.field == 1 }?.bool)
        assertEquals("Hey Jarvis", f.firstOrNull { it.field == 5 }?.str)
        assertEquals("hey_jarvis", f.firstOrNull { it.field == 6 }?.str)
        assertEquals(48_000L, f.firstOrNull { it.field == 7 }?.num)
        assertEquals(0.75f, f.firstOrNull { it.field == 8 }?.float ?: -1f, 1e-6f)
        assertEquals(0.5f, f.firstOrNull { it.field == 9 }?.float ?: -1f, 1e-6f)
        // ohne WakeAudio unverändert (ältere HA / keine Verifikation)
        assertEquals("080122090802100a1d0000c03f2a0a486579204a6172766973",
            hex(EspVoice.request("hey_jarvis", EspVoice.Audio(2, 10, 1.5f))))
    }

    @Test fun wakeWordAcceptUndRejectEreignisse() {
        assertEquals("wake-word-end", EspVoice.mapEvent(bytes("080a"))!!.first)
        assertEquals("wake-word-rejected", EspVoice.mapEvent(bytes("080d"))!!.first)
        assertNull(EspVoice.mapEvent(bytes("0809")))  // wake_word-start: weiterhin ungenutzt
    }

    @Test fun eigenesWortAusHa() {
        val req = bytes("0aa4010a0a6865795f616574686572120a486579204165746865721a02656e1a02646522056d6963726f28b2de033240414241424142414241424142414241424142414241424142414241424142414241424142414241424142414241424142414241424142414241424142414241423a35687474703a2f2f68613a383132332f6170692f657370686f6d652f77616b655f776f7264732f6865795f6165746865722e6a736f6e")
        val f = Proto.fields(req).single()
        val e = EspVoice.external(f.data!!)!!
        assertEquals("hey_aether", e.id)
        assertEquals("Hey Aether", e.name)
        assertEquals(listOf("en", "de"), e.langs)
        assertEquals("micro", e.type)
        assertEquals(61234L, e.size)
        assertEquals("ab".repeat(32), e.hash)
        assertEquals("http://ha:8123/api/esphome/wake_words/hey_aether.json", e.url)
    }

    @Test fun konfigAntwortEingebauteWoerter() {
        // ohne Angebot aus HA, Wort 1 okay_nabu, Wort 2 aus
        assertEquals("0a1a0a096f6b61795f6e61627512094f6b6179204e6162751a02656e0a1c0a0a6865795f6a6172766973120a486579204a61727669731a02656e" +
            "0a120a05616c6578611205416c6578611a02656e0a1e0a0b6865795f6d7963726f6674120b486579204d7963726f66741a02656e12096f6b61795f6e6162751802",
            hex(EspVoice.configResponse()))
    }

    @Test fun sitzungsStart() {
        assertEquals("080122090802100a1d0000c03f2a0a486579204a6172766973",
            hex(EspVoice.request("hey_jarvis", EspVoice.Audio(2, 10, 1.5f))))
    }

    @Test fun ereignisse() {
        val (n, d) = EspVoice.mapEvent(bytes("080612150a0f636f6e766572736174696f6e5f696412026331121a0a15636f6e74696e75655f636f6e766572736174696f6e120131120f0a06737065656368120548616c6c6f"))!!
        assertEquals("intent-end", n)
        assertTrue(d.getBoolean("continue"))
        assertEquals("Hallo", d.getString("text"))
        assertEquals("c1", EspVoice.conversationId)
        // Streaming: Adresse kommt mit run-start, intent-progress meldet nur den Start
        assertEquals("run-start", EspVoice.mapEvent(bytes("080112190a0375726c1212687474703a2f2f68612f7474732e666c6163"))!!.first)
        val (p, pd) = EspVoice.mapEvent(bytes("086412180a137474735f73746172745f73747265616d696e67120131"))!!
        assertEquals("intent-progress", p)
        assertEquals("http://ha/tts.flac", pd.getString("url"))
        assertNull(EspVoice.mapEvent(bytes("0809")))  // wake_word-start: nicht gebraucht
    }

    @Test fun timer() {
        val j = EspVoice.mapTimer(bytes("120274311a0550697a7a6120ac0228ab023001"))
        assertNotNull(j)
        assertEquals("started", j!!.getString("event"))
        val t = j.getJSONObject("timer")
        assertEquals("t1", t.getString("id")); assertEquals("Pizza", t.getString("name"))
        assertEquals(300L, t.getLong("total")); assertEquals(299L, t.getLong("left")); assertTrue(t.getBoolean("active"))
    }

    @Test fun zstdOhneBibliothek() {
        // python: zstandard.ZstdDecompressor().decompress(...) == b"hello"
        assertEquals("28b52ffda0050000002900006865" + "6c6c6f", hex(Proto.zstdRaw("hello".toByteArray())))
    }

    @Test fun kennungen() {
        assertEquals("hey_jarvis", EspVoice.toEsp("hey_jarvis"))
        assertEquals("hey_aether", EspVoice.toEsp("x:hey_aether"))
        assertNull(EspVoice.toEsp("custom"))
        assertEquals("Okay Nabu", EspVoice.nameOf("okay_nabu"))
    }

    /** Auswahl in HA → sofort übernommen, die direkt folgende Konfigurationsabfrage meldet schon die neuen Wörter. */
    @Test fun setConfigAntwortetSofortMitNeuenWoertern() {
        val before = EspVoice.activeIds()
        fun set(vararg ids: String) = EspVoice.setConfig(java.io.ByteArrayOutputStream().also { o -> ids.forEach { Proto.string(o, 1, it) } }.toByteArray())
        fun active() = Proto.fields(EspVoice.configResponse()).filter { it.field == 2 }.map { it.str }
        try {
            set("hey_jarvis", "okay_nabu")
            assertEquals(setOf("hey_jarvis", "okay_nabu"), active().toSet())
            set("hey_jarvis")
            assertEquals(listOf("hey_jarvis"), active())
        } finally {
            set(*before.toTypedArray())
        }
    }
}
