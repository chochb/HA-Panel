package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Testdaten mit aioesphomeapi (api_pb2, SerializeToString) bzw. python-zstandard erzeugt (3.4.2b2).
class EspVoiceTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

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
}
