package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.2.1b2: reine Logik der Music Assistant Player Card (custom:mass-player-card) wie im Original. */
class MassPlayerCardTest {
    private fun card(json: String) = JSONObject(json)

    @Test fun entitiesFromTextAndObjects() {
        val e = MassPlayer.entities(card("""{"entities": ["media_player.a", {"entity_id": "media_player.b", "name": "B", "max_volume": 60,
            "volume_entity_id": "media_player.amp", "inactive_when_idle": true}, "light.x"]}"""))
        assertEquals(listOf("media_player.a", "media_player.b"), e.map { it.id })
        assertEquals("media_player.a", e[0].volumeId); assertEquals(100, e[0].maxVolume); assertTrue(e[0].inactiveWhenNotUpdated)
        assertEquals("B", e[1].name); assertEquals(60, e[1].maxVolume); assertEquals("media_player.amp", e[1].volumeId); assertTrue(e[1].inactiveWhenIdle)
    }

    @Test fun sectionsInFixedOrderAndDefault() {
        val c = card("""{"entities": ["media_player.a"], "queue": {"enabled": false}, "default_section": "players"}""")
        val s = MassPlayer.sections(c)
        assertEquals(listOf("music_player", "players"), s)
        assertEquals("players", MassPlayer.startSection(c, s))
        assertEquals("music_player", MassPlayer.startSection(card("""{"default_section": "queue", "queue": {"enabled": false}}"""), s))
    }

    @Test fun hiddenIsEntityOrSection() {
        val c = card("""{"entities": [{"entity_id": "media_player.a", "hide": {"player": {"volume": true}}}], "player": {"hide": {"shuffle_button": true}}}""")
        val e = MassPlayer.entities(c)[0]
        assertTrue(MassPlayer.hidden(c, e, "music_player", "volume"))
        assertTrue(MassPlayer.hidden(c, e, "music_player", "shuffle_button"))
        assertFalse(MassPlayer.hidden(c, e, "music_player", "repeat_button"))
        assertFalse(MassPlayer.hidden(c, e, "queue", "volume"))
    }

    @Test fun activeNeedsMassQueueAndItem() {
        val e = MassPlayer.entities(card("""{"entities": ["media_player.a"]}"""))[0]
        val now = 10_000_000L
        val mass = JSONObject("""{"app_id": "music_assistant", "active_queue": "q1", "media_content_id": "library://track/1"}""")
        assertTrue(MassPlayer.isActive("idle", mass, now - 1000, e, now))
        assertFalse(MassPlayer.isActive("off", mass, now, e, now))
        assertFalse(MassPlayer.isActive("playing", JSONObject("""{"app_id": "com.firecore.infuse", "media_content_id": "x"}"""), now, e, now))
        assertFalse(MassPlayer.isActive("playing", mass, now - 7_300_000L, e, now))
        val idle = e.copy(inactiveWhenIdle = true, inactiveWhenNotUpdated = false)
        assertFalse(MassPlayer.isActive("idle", mass, 0, idle, now))
        assertTrue(MassPlayer.isActive("paused", mass, 0, idle, now))
    }

    @Test fun repeatCycleAndTime() {
        assertEquals("one", MassPlayer.nextRepeat("all")); assertEquals("off", MassPlayer.nextRepeat("one")); assertEquals("all", MassPlayer.nextRepeat("off"))
        assertEquals("mdi:repeat-off", MassPlayer.repeatIcon("off"))
        assertEquals("1:55", MassPlayer.time(115.4)); assertEquals("1:02:03", MassPlayer.time(3723.0)); assertEquals("0:00", MassPlayer.time(-3.0))
    }

    @Test fun ticksLikeVolumeRow() {
        val t = MassPlayer.ticks(50.0, 100)
        assertEquals(19, t.size)
        assertEquals(10, t.count { it })   // 5, 10, … 50
        assertEquals(0, MassPlayer.ticks(0.0, 60).count { it })
    }

    @Test fun queueParseAndButtons() {
        val resp = JSONObject("""{"media_player.a": [
            {"queue_item_id": "1", "media_title": "A", "media_artist": "X", "media_album_name": "", "media_content_id": "c1", "media_image": "", "favorite": false},
            {"queue_item_id": "2", "media_title": "B", "media_artist": "Y", "media_album_name": "Alb", "media_content_id": "c2", "media_image": "http://i", "favorite": true},
            {"queue_item_id": "3", "media_title": "C", "media_artist": "Z", "media_content_id": "c3"},
            {"media_title": "ohne id"}]}""")
        val q = MassPlayer.parseQueue(resp, "media_player.a")
        assertEquals(listOf("1", "2", "3"), q.map { it.id })
        assertNull(q[0].image); assertEquals("http://i", q[1].image); assertTrue(q[1].favorite)
        assertEquals(1, MassPlayer.playingIndex(q, "c2")); assertEquals(-1, MassPlayer.playingIndex(q, null))
        assertEquals(false to false, MassPlayer.rowButtons(0, 1))
        assertEquals(false to false, MassPlayer.rowButtons(1, 1))
        assertEquals(true to false, MassPlayer.rowButtons(2, 1))
        assertEquals(true to true, MassPlayer.rowButtons(3, 1))
        assertEquals("B - Alb", MassPlayer.titleLine("B", "Alb", false)); assertEquals("B", MassPlayer.titleLine("B", "", false)); assertEquals("B", MassPlayer.titleLine("B", "Alb", true))
    }

    @Test fun schemeFromCoverColor() {
        // rotes Cover: Quellfarbe rot, Schema mit hellem Hintergrund im Hellmodus, dunklem im Dunkelmodus
        val px = IntArray(48 * 48) { if (it % 3 == 0) 0xFFD03030.toInt() else 0xFF202020.toInt() }
        val src = MassColors.source(px)
        assertNotNull(src)
        val h = MassColors.lch(src!!)[2]
        assertTrue("hue $h", h < 50 || h > 340)
        val light = MassColors.scheme(src, "tonal_spot", false); val dark = MassColors.scheme(src, "tonal_spot", true)
        assertTrue(MassColors.lch(light.background)[0] > 90); assertTrue(MassColors.lch(dark.background)[0] < 12)
        assertTrue(MassColors.lch(light.primary)[0] in 35.0..45.0)
        // graues Bild: keine Quellfarbe
        assertNull(MassColors.source(IntArray(100) { 0xFF777777.toInt() }))
        // alle Schemata liefern Farben
        for (v in MassColors.SCHEMES) assertNotNull(MassColors.scheme(src, v, true).primaryContainer)
    }

    @Test fun lchRoundTrip() {
        for (c in listOf(0xFF336699.toInt(), 0xFFFFCC00.toInt(), 0xFF00A86B.toInt())) {
            val (l, ch, h) = MassColors.lch(c).let { Triple(it[0], it[1], it[2]) }
            val back = MassColors.fromLch(l, ch, h)
            for (sh in listOf(16, 8, 0)) assertTrue(Math.abs((c shr sh and 255) - (back shr sh and 255)) <= 2)
        }
    }
}
