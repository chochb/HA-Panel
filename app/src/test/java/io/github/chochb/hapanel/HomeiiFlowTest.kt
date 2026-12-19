package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.2.2b1: reine Logik der HOMEii Music Flow Karte (Antworten der HOMEii Flow Engine). */
class HomeiiFlowTest {
    private val playersJson = JSONObject("""{"players": [
        {"entity_id": "media_player.a", "friendly_name": "Anlage", "state": "idle", "available": true, "mass_player_id": "1158",
         "mass_player_type": "player", "group_members": [], "can_group_with": ["ap1"], "volume_level": 0.3, "source_list": []},
        {"entity_id": "media_player.tv", "friendly_name": "TV", "state": "playing", "available": true, "mass_player_id": "apd",
         "homeii_artwork_url": "/api/homeii_flow/artwork/item/1", "media_title": "Thunderbolts*", "media_duration": 7609,
         "active_source": "com.firecore.infuse", "source_list": [{"id": "com.firecore.infuse", "name": "Infuse"}],
         "group_members": [], "can_group_with": ["1158", "ap1"]},
        {"entity_id": "media_player.hp", "friendly_name": "HomePods", "state": "idle", "mass_player_id": "ap1", "mass_player_type": "group",
         "group_members": ["media_player.hp", "media_player.x"], "can_group_with": []},
        {"entity_id": "sensor.nope"}
    ]}""")

    @Test fun parsesPlayers() {
        val p = HomeiiFlow.parsePlayers(playersJson)
        assertEquals(listOf("media_player.a", "media_player.tv", "media_player.hp"), p.map { it.id })
        assertEquals("Infuse", p[1].sourceName)
        assertEquals("/api/homeii_flow/artwork/item/1", p[1].art)
        assertTrue(p[1].playing)
        assertTrue(p[2].leader)
        assertEquals(0.3, p[0].volume, 0.001)
    }

    @Test fun orderAndDefault() {
        val p = HomeiiFlow.parsePlayers(playersJson)
        assertEquals("media_player.tv", HomeiiFlow.pickDefault(p, JSONObject()))
        assertEquals("media_player.a", HomeiiFlow.pickDefault(p, JSONObject("""{"entity": "media_player.a"}""")))
        val o = HomeiiFlow.ordered(p, JSONObject("""{"excluded_player_entities": ["media_player.hp"], "player_order_entity_1": "media_player.tv"}"""))
        assertEquals(listOf("media_player.tv", "media_player.a"), o.map { it.id })
        val ex = HomeiiFlow.ordered(p, JSONObject("""{"pinned_player_entities": ["media_player.a"], "pinned_players_exclusive": true}"""))
        assertEquals(listOf("media_player.a"), ex.map { it.id })
    }

    @Test fun groupableMapsMaIds() {
        val p = HomeiiFlow.parsePlayers(playersJson)
        assertEquals(listOf("media_player.a", "media_player.hp"), HomeiiFlow.groupable(p, p[1]).map { it.id })
    }

    @Test fun parsesQueueWithRadioMetadata() {
        val q = HomeiiFlow.parseQueue(JSONObject("""{"normalized": {"queue_id": "1158", "items_count": 2, "shuffle_enabled": true, "repeat_mode": "all",
            "items": [
              {"queue_item_id": "q1", "name": "ElektroFlux", "media_type": "radio", "uri": "library://radio/8", "title": "ElektroFlux",
               "streamdetails": {"stream_metadata": {"title": "As I Am", "artist": "DRAMA"}}, "homeii_artwork_url": "/art/1", "favorite": true},
              {"queue_item_id": "q2", "title": "Song", "artist": "Band", "album_name": "LP", "duration": 200, "uri": "spotify://track/1"}
            ],
            "current_item": {"queue_item_id": "q1", "name": "ElektroFlux", "media_type": "radio", "uri": "library://radio/8"}}}"""))
        assertNotNull(q)
        q!!
        assertEquals("1158", q.queueId)
        assertEquals("As I Am", q.items[0].title); assertEquals("DRAMA", q.items[0].artist); assertEquals("ElektroFlux", q.items[0].album)
        assertTrue(q.items[0].favorite); assertFalse(q.items[1].favorite)
        assertEquals(0, q.currentIndex)
        assertTrue(q.shuffle); assertEquals("all", q.repeat)
        assertEquals(200.0, q.items[1].duration, 0.0)
    }

    @Test fun helpers() {
        assertEquals("all", HomeiiFlow.nextRepeat("off")); assertEquals("one", HomeiiFlow.nextRepeat("all")); assertEquals("off", HomeiiFlow.nextRepeat("one"))
        assertEquals("91:12", HomeiiFlow.time(5472.0))
        assertEquals(listOf(5, 6, 0, 1, 2), HomeiiFlow.window(7, 0))
        assertEquals(listOf(1, 0), HomeiiFlow.window(2, 0))
        assertEquals(15.0, HomeiiFlow.position(10.0, 1000L, true, 6000L, 100.0), 0.001)
        assertEquals(10.0, HomeiiFlow.position(10.0, 1000L, false, 6000L, 100.0), 0.001)
    }

    @Test fun parsesLibraryAndSearch() {
        val lib = HomeiiFlow.parseLibrary(JSONObject("""{"items": [
            {"item_id": "942", "provider": "library", "name": "+", "version": "Deluxe Version", "uri": "library://album/942", "media_type": "album",
             "year": 2011, "artists": [{"name": "Ed Sheeran"}], "metadata": {"homeii_artwork_url": "/api/homeii_flow/artwork/item/9"}, "favorite": true},
            {"name": "no uri"}
        ]}"""))
        assertEquals(1, lib.size)
        assertEquals("+ (Deluxe Version)", lib[0].name)
        assertEquals("Ed Sheeran · 2011", lib[0].sub)
        assertEquals("/api/homeii_flow/artwork/item/9", lib[0].image)
        assertTrue(lib[0].favorite)
        assertEquals("music/albums/album_tracks", HomeiiFlow.detailCommand(lib[0]))
        val s = HomeiiFlow.parseSearch(JSONObject("""{"groups": {"albums": [{"name": "A", "uri": "library://album/1"}],
            "tracks": [{"name": "T", "uri": "library://track/2", "duration": 61, "album": {"name": "A"}, "artists": [{"name": "X"}]}], "radio": []}}"""))
        assertEquals(listOf("tracks", "albums"), s.map { it.first })
        assertEquals("X · A", s[0].second[0].sub)
        assertEquals(null, HomeiiFlow.detailCommand(s[0].second[0]))
    }

    @Test fun albumTracksSortedWithoutDuplicates() {
        val r = JSONObject("""{"data": [
            {"name": "Grade 8", "uri": "library://track/1", "disc_number": 0, "track_number": 4},
            {"name": "The A Team", "uri": "library://track/2", "disc_number": 1, "track_number": 1},
            {"name": "Grade 8", "uri": "library://track/3", "disc_number": 1, "track_number": 4},
            {"name": "Drunk", "uri": "library://track/4", "disc_number": 1, "track_number": 2}
        ]}""")
        assertEquals(listOf("The A Team", "Drunk", "Grade 8"), HomeiiFlow.parseDetail(r, true).map { it.name })
        assertEquals(4, HomeiiFlow.parseDetail(r, false).size)
    }

    @Test fun libraryTabsFromConfig() {
        assertEquals(HomeiiFlow.LIB_TABS to true, HomeiiFlow.libTabs(JSONObject()))
        val (tabs, liked) = HomeiiFlow.libTabs(JSONObject("""{"mobile_library_tabs": ["library_search", "library_albums", "library_radio"]}"""))
        assertEquals(listOf("album", "radio"), tabs)
        assertFalse(liked)
    }

    // ---------------- ab 3.3.4b5: Extras ----------------

    @Test fun quickActionsFromCard() {
        val a = HomeiiFlow.actions(JSONObject("""{"mobile_quick_actions": ["timer", "like", "lyrics", "queue", "queue_flow", "radio", "history", "settings"]}"""))
        assertEquals(listOf("timer", "like", "lyrics", "queue", "queue_flow", "radio", "history", "shuffle", "repeat"), a)
        assertEquals(HomeiiFlow.ACTIONS, HomeiiFlow.actions(JSONObject("{}")))
        assertEquals(listOf("lyrics", "shuffle", "repeat"), HomeiiFlow.actions(JSONObject("""{"mobile_quick_action_1": "lyrics"}""")))
    }

    @Test fun parsesLrc() {
        val l = HomeiiFlow.parseLrc("[ar:Freya]\n[00:12.50]Second\n[00:01.00][01:00.00]First\nno tag")
        assertEquals(listOf(1.0 to "First", 12.5 to "Second", 60.0 to "First"), l)
        assertEquals(-1, HomeiiFlow.lyricIndex(l, 0.2))
        assertEquals(0, HomeiiFlow.lyricIndex(l, 5.0))
        assertEquals(1, HomeiiFlow.lyricIndex(l, 12.4))
        assertEquals(2, HomeiiFlow.lyricIndex(l, 99.0))
    }

    @Test fun lyricsSources() {
        val g = HomeiiFlow.lyricsFromLrclib("""{"instrumental": false, "plainLyrics": "a\nb", "syncedLyrics": "[00:01.00]a\n[00:02.00]b"}""")
        assertNotNull(g); assertTrue(g!!.synced); assertEquals("a\nb", g.plain)
        val s = HomeiiFlow.lyricsFromLrclib("""[{"plainLyrics": "x"}, {"syncedLyrics": "[00:03.00]y"}]""")
        assertEquals(listOf(3.0 to "y"), s!!.lines)
        assertEquals(null, HomeiiFlow.lyricsFromLrclib("""{"instrumental": true}"""))
        assertEquals(null, HomeiiFlow.lyricsFromMa(JSONObject("""{"data": [null, null]}""")))
        assertEquals("plain", HomeiiFlow.lyricsFromMa(JSONObject("""{"data": ["plain", null]}"""))!!.plain)
        assertEquals(null, HomeiiFlow.lyricsFromItem(JSONObject("""{"metadata": {"lyrics": null, "lrc_lyrics": null}}""")))
        assertTrue(HomeiiFlow.lrclibQuery("Waking Up", "Freya Ridings", "", 226.4).startsWith("track_name=Waking+Up&artist_name=Freya+Ridings&duration=226"))
    }

    @Test fun parsesSleepTimer() {
        val off = HomeiiFlow.parseSleep(JSONObject("""{"timers": [], "native_timer": {"enabled": false, "ends_at": null, "mode": "duration"}}"""), "media_player.a")
        assertFalse(off.enabled)
        val on = HomeiiFlow.parseSleep(JSONObject("""{"native_timer": {"enabled": true, "ends_at": "2026-12-16T12:00:00+00:00", "mode": "duration"}}"""), "media_player.a")
        assertTrue(on.enabled); assertEquals(1797422400000L, on.endsAt)
        assertEquals("1:01:05", HomeiiFlow.left(3665_000)); assertEquals("4:05", HomeiiFlow.left(245_000))
    }

    @Test
    fun radioShortcutsFromFavorites() {
        val a = JSONArray()
        for (n in 1..7) a.put(JSONObject().put("uri", "library://radio/$n").put("name", "R$n").put("media_type", "radio"))
        a.put(1, JSONObject().put("uri", "").put("name", "ohne"))
        val l = HomeiiFlow.radioShortcuts(HomeiiFlow.parseLibrary(JSONObject().put("items", a)))
        assertEquals(listOf("R1", "R3", "R4", "R5", "R6"), l.map { it.name })
        assertEquals("radio", l[0].type)
    }

    @Test
    fun radioPinsToggleAndPersist() {
        fun r(n: Int) = HomeiiFlow.MItem("$n", "p", "R$n", "", "library://radio/$n", "radio", null, true, 0.0, 0, 0)
        var pins = emptyList<HomeiiFlow.MItem>()
        for (n in 1..5) pins = HomeiiFlow.togglePin(pins, r(n))!!
        assertEquals(null, HomeiiFlow.togglePin(pins, r(6)))
        pins = HomeiiFlow.togglePin(pins, r(2))!!
        assertEquals(listOf("R1", "R3", "R4", "R5"), pins.map { it.name })
        val back = HomeiiFlow.pinsFromJson(HomeiiFlow.pinsToJson(pins))
        assertEquals(pins.map { it.uri }, back.map { it.uri })
        assertTrue(HomeiiFlow.pinsFromJson("kaputt").isEmpty())
    }

    // ab 3.3.6b3: Quick play (#115)
    private fun m(n: Int, type: String = "album") = HomeiiFlow.MItem("", "", "N$n", "", "library://$type/$n", type, null, false, 0.0, 0, 0)

    @Test fun picksToggleCapAndOrder() {
        var p = emptyList<HomeiiFlow.MItem>()
        for (n in 1..5) p = HomeiiFlow.togglePick(p, m(n))!!
        assertEquals(listOf("N5", "N4", "N3", "N2", "N1"), p.map { it.name })
        assertEquals(null, HomeiiFlow.togglePick(p, m(6)))
        assertEquals(null, HomeiiFlow.togglePick(emptyList(), m(1, "podcast")))
        p = HomeiiFlow.togglePick(p, m(3))!!
        assertEquals(4, p.size)
    }

    @Test fun picksJsonRoundTripDropsSignedImages() {
        val l = listOf(HomeiiFlow.MItem("", "", "A", "", "spotify://album/1", "album", "https://x/a.jpg?token=1", false, 0.0, 0, 0),
            HomeiiFlow.MItem("", "", "T", "", "library://track/2", "track", "https://x/t.jpg", false, 0.0, 0, 0))
        val j = JSONArray(HomeiiFlow.picksToJson(l))
        assertEquals("", j.getJSONObject(0).getString("image"))
        assertEquals("album", j.getJSONObject(0).getString("media_type"))
        val back = HomeiiFlow.picksFromJson(j.toString() + "")
        assertEquals(listOf("spotify://album/1", "library://track/2"), back.map { it.uri })
        assertEquals("track", back[1].type)
        assertTrue(HomeiiFlow.picksFromJson("""[{"uri": "x://p/1", "media_type": "podcast", "name": "P"}]""").isEmpty())
    }

    @Test fun quickPicksMergePinsRadiosRecent() {
        val radio = HomeiiFlow.MItem("", "", "R", "", "library://radio/9", "radio", null, false, 0.0, 0, 0)
        val q = HomeiiFlow.quickPicks(listOf(m(1)), listOf(radio), listOf(m(1), m(2), m(3), m(4), m(5)))
        assertEquals(listOf("N1", "R", "N2", "N3", "N4"), q.map { it.first.name })
        assertEquals(listOf(true, false, false, false, false), q.map { it.second })
    }

    @Test fun capabilitiesListOrObject() {
        assertTrue(HomeiiFlow.hasCapability(JSONObject("""{"capabilities": ["wheels", "media_shortcuts"]}"""), "media_shortcuts"))
        assertTrue(HomeiiFlow.hasCapability(JSONObject("""{"data": {"capabilities": {"media_shortcuts": true}}}"""), "media_shortcuts"))
        assertFalse(HomeiiFlow.hasCapability(JSONObject("""{"capabilities": {"media_shortcuts": false}}"""), "media_shortcuts"))
        assertFalse(HomeiiFlow.hasCapability(null, "media_shortcuts"))
    }
}
