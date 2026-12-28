package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationsTest {
    @Test fun peekLongerWithVisibleButtons() {
        assertEquals(30_000L, Notifications.peekMs(org.json.JSONObject("""{"actions_visible":true}""")))
        assertEquals(8_000L, Notifications.peekMs(org.json.JSONObject()))
    }
    @Test fun peekLongerWithButtons() =
        assertEquals(30_000L, Notifications.peekMs(org.json.JSONObject("""{"actions":[{"action":"X"}]}""")))
    @Test fun soundNames() {
        assertEquals("alarm", Notifications.soundName(org.json.JSONObject("""{"sound":"alarm"}""")))
        assertEquals("chime", Notifications.soundName(org.json.JSONObject("""{"sound":"Chime"}""")))
        assertEquals("default", Notifications.soundName(org.json.JSONObject("""{"sound":true}""")))
        assertEquals("default", Notifications.soundName(org.json.JSONObject("""{"sound":"bing.wav"}""")))
    }
    @Test fun countdownMinutes() = assertEquals("4:05", Notifications.clock(1_000_000L + 245_000L, 1_000_000L))
    @Test fun countdownHours() = assertEquals("1:02:03", Notifications.clock(3_723_000L, 0L))
    @Test fun elapsedAfterWhen() = assertEquals("0:10", Notifications.clock(0L, 10_000L))
    // 3.4.7b8: die Karten-Uhr ruft clock(when) mit einem Argument auf, das muss der Countdown bis when bleiben
    @Test fun cardClockOneArgIsCountdown() = assertEquals(true, Notifications.clock(System.currentTimeMillis() + 65_500L).let { it == "1:05" || it == "1:04" })

    private fun live(data: String, whenMs: Long? = null) = JSONObject().put("title", "Washer").put("message", "Rinse")
        .put("data", JSONObject(data)).apply { whenMs?.let { put("when_ms", it) } }

    @Test fun badgeTitleByDefault() = assertEquals("Washer · 42 %", Notifications.badgeText(live("""{"progress":42,"progress_max":100}""")))
    @Test fun badgeAutoCountdownFirst() =
        assertEquals("42 min", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"progress":42,"progress_max":100}""", 2_500_000L), 0L))
    @Test fun badgeAutoPercentAfterCountdown() =
        assertEquals("100 %", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"progress":100,"progress_max":100}""", 0L), 1_000L))
    @Test fun badgeSecondsShowsClock() {
        assertEquals("4:05", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"badge_seconds":true}""", 244_100L), 0L))
        assertEquals("1:02:03", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"badge_seconds":true}""", 3_723_000L), 0L))
        assertEquals("0:01", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"badge_seconds":true}""", 400L), 0L))
    }
    @Test fun badgeAutoWithoutValueIsIconOnly() = assertEquals("", Notifications.badgeText(live("""{"badge_text":"auto","progress":0,"progress_max":100}""")))
    @Test fun badgeEmptyIsIconOnly() = assertEquals("", Notifications.badgeText(live("""{"badge_text":"","progress":42,"progress_max":100}""")))
    @Test fun badgeOwnText() = assertEquals("180 °C", Notifications.badgeText(live("""{"badge_text":"180 °C","progress":42,"progress_max":100}""")))
    @Test fun remainingHours() = assertEquals("1:05 h", Notifications.remaining(65 * 60_000L))
    @Test fun remainingRoundsUp() = assertEquals("1 min", Notifications.remaining(5_000L))

    @Test fun cardTypeOnlyGetsEntity() = assertEquals("""{"type":"tile","entity":"light.x"}""",
        Notifications.cardOf(JSONObject().put("card", "tile").put("entity_id", "light.x")).toString())
    @Test fun cardKeepsOwnEntity() = assertEquals("light.y",
        Notifications.cardOf(JSONObject().put("card", JSONObject().put("type", "tile").put("entity", "light.y")).put("entity_id", "light.x"))!!.optString("entity"))
    @Test fun cardWithoutTypeIsNone() = assertEquals(null, Notifications.cardOf(JSONObject().put("card", JSONObject().put("entity", "light.y"))))
    @Test fun sourceRadio() = assertEquals("mdi:radio" to "SWR3", SaverMusic.sourceOf(JSONObject().put("media_channel", "SWR3").put("media_playlist", "x")))
    @Test fun sourceMusicAssistantRadio() = assertEquals("mdi:radio" to "FluxFM", SaverMusic.sourceOf(JSONObject().put("media_content_id", "library://radio/7").put("media_album_name", "FluxFM").put("media_title", "Christmas Holiday")))
    @Test fun sourceMusicAssistantAlbum() = assertEquals("mdi:album" to "Album", SaverMusic.sourceOf(JSONObject().put("media_content_id", "library://track/12").put("media_album_name", "Album"), true))
    @Test fun sourceTrackUnknownHidden() = assertEquals(null, SaverMusic.sourceOf(JSONObject().put("media_content_id", "library://track/12").put("media_album_name", "Album")))
    // Music Assistant provider instance IDs in the URI scheme (hyphens, digits, uppercase) – must still resolve source / browse / queue
    @Test fun sourceProviderInstanceTrack() = assertEquals("mdi:album" to "Merry Christmas",
        SaverMusic.sourceOf(JSONObject().put("media_content_id", "spotify--Y8WNHzSC://track/0bYg9bo50gSsH3LtXe2SQn")
            .put("media_album_name", "Merry Christmas").put("media_title", "All I Want for Christmas Is You").put("media_artist", "Mariah Carey"), true))
    @Test fun sourceProviderInstanceRadio() = assertEquals("mdi:radio" to "FluxFM",
        SaverMusic.sourceOf(JSONObject().put("media_content_id", "radiobrowser--1234://radio/abc").put("media_album_name", "FluxFM")))
    @Test fun sourceProviderInstanceTrackUnknownHidden() = assertEquals(null,
        SaverMusic.sourceOf(JSONObject().put("media_content_id", "spotify--Y8WNHzSC://track/0bYg9bo50gSsH3LtXe2SQn").put("media_album_name", "Merry Christmas")))
    @Test fun sourcePlainSpotifyRadio() = assertEquals("mdi:radio" to "Station",
        SaverMusic.sourceOf(JSONObject().put("media_content_id", "spotify://radio/xyz").put("media_album_name", "Station")))
    @Test fun browseRadio() = assertEquals(SaverMusic.BrowseStart("radio", "music_assistant"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://radio/7").put("app_id", "music_assistant")))
    @Test fun browsePlaylist() = assertEquals(SaverMusic.BrowseStart("playlists", "playlist"), SaverMusic.browseStart(JSONObject().put("media_content_id", "spotify://playlist/abc")))
    @Test fun browseProviderInstanceTrack() = assertEquals(SaverMusic.BrowseStart("playlists", "playlist", find = "Mariah Carey - All I Want for Christmas Is You", next = null),
        SaverMusic.browseStart(JSONObject().put("media_content_id", "spotify--Y8WNHzSC://track/0bYg9bo50gSsH3LtXe2SQn")
            .put("media_title", "All I Want for Christmas Is You").put("media_artist", "Mariah Carey")))
    @Test fun browseProviderInstanceRadio() = assertEquals(SaverMusic.BrowseStart("radio", "music_assistant"),
        SaverMusic.browseStart(JSONObject().put("media_content_id", "radiobrowser--1234://radio/abc")))
    @Test fun browseAlbumById() = assertEquals(SaverMusic.BrowseStart("library://album/5", "album"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://track/3").put("media_album_name", "Abbey Road"), SaverMusic.QueueInfo(true, "library://album/5", null, "A - x", "A - y")))
    @Test fun browseAlbumByName() = assertEquals(SaverMusic.BrowseStart("albums", "album", "Abbey Road", "The Beatles"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://track/3").put("media_album_name", "Abbey Road").put("media_artist", "The Beatles"), SaverMusic.QueueInfo(true, null, null, null, null)))
    @Test fun browseTrackFindPlaylist() = assertEquals(SaverMusic.BrowseStart("playlists", "playlist", find = "Izzy Bizu - Diamond", next = "Izzy Bizu - Skinny"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://track/3").put("media_title", "Diamond").put("media_artist", "Izzy Bizu"), SaverMusic.QueueInfo(false, "library://album/5", null, null, "Izzy Bizu - Skinny")))
    @Test fun browseTrackKnownPlaylist() = assertEquals(SaverMusic.BrowseStart("library://playlist/159", "music"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://track/3"), null, SaverMusic.PlaylistHit("library://playlist/159", "music", "Test", null, listOf("a"))))
    @Test fun queueInfoParse() = assertEquals(SaverMusic.QueueInfo(true, "library://album/5", null, "X - a", "X - b"), SaverMusic.queueInfoOf(JSONObject("""{"current_item":{"name":"X - a","media_item":{"media_type":"track","album":{"uri":"library://album/5","image":"img"}}},"next_item":{"name":"X - b","media_item":{"album":{"uri":"library://album/5"}}}}""")))
    @Test fun originPlaylist() = assertEquals(SaverMusic.PlaylistHit("library://playlist/175", "playlist", "Guten Morgen", "/api/x", emptyList()), SaverMusic.originOf(JSONObject("""{"normalized":{"current_item":{"origin":{"container":{"uri":"library://playlist/175","media_type":"playlist","name":"Guten Morgen","homeii_artwork_url":"/api/x"}}}}}""")))
    @Test fun originNone() = assertEquals(null, SaverMusic.originOf(JSONObject("""{"normalized":{"current_item":{"origin":null}}}""")))
    @Test fun browseOrigin() = assertEquals(SaverMusic.BrowseStart("library://playlist/175", "playlist"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://track/3"), SaverMusic.QueueInfo(true, "library://album/5", null, null, null), SaverMusic.PlaylistHit("library://playlist/175", "playlist", "G", null, emptyList())))
    @Test fun queueAlbum() = assertEquals(true, SaverMusic.isAlbumQueue(JSONObject("""{"current_item":{"media_item":{"album":{"uri":"library://album/5"}}},"next_item":{"media_item":{"album":{"uri":"library://album/5"}}}}""")))
    @Test fun queuePlaylist() = assertEquals(false, SaverMusic.isAlbumQueue(JSONObject("""{"current_item":{"media_item":{"album":{"uri":"library://album/5"}}},"next_item":{"media_item":{"album":{"uri":"library://album/9"}}}}""")))
    @Test fun queueLastTrack() = assertEquals(false, SaverMusic.isAlbumQueue(JSONObject("""{"current_item":{"media_item":{"album":{"uri":"library://album/5"}}},"next_item":null}""")))
    @Test fun albumTitleMusicAssistant() = assertEquals(true, SaverMusic.matchesAlbum("The Beatles - Abbey Road", "Abbey Road", "The Beatles"))
    @Test fun albumTitleOther() = assertEquals(false, SaverMusic.matchesAlbum("Ed Sheeran - +", "Abbey Road", null))
    @Test fun browseOtherPlayerRoot() = assertEquals(null, SaverMusic.browseStart(JSONObject().put("media_content_id", "x-sonos-http:abc").put("media_channel", "SWR3")))
    @Test fun sourceNone() = assertEquals(null, SaverMusic.sourceOf(JSONObject().put("media_title", "Song")))
    @Test fun miniCoverAlbumNever() = assertEquals(null, SaverMusic.miniCover("mdi:album", "http://ma/imageproxy/aaa?size=256", "http://ma/imageproxy/bbb?size=512"))
    @Test fun miniCoverSameImageBadge() = assertEquals(null, SaverMusic.miniCover("mdi:radio", "http://ma:8095/imageproxy/abc?size=256&fmt=png", "http://10.0.2.13:8095/imageproxy/abc?size=512&fmt=jpg"))
    @Test fun miniCoverOtherImage() = assertEquals("http://ma/imageproxy/pl1", SaverMusic.miniCover("mdi:playlist-music", "http://ma/imageproxy/pl1", "http://ma/imageproxy/track9?size=512"))
    @Test fun miniCoverUnknownCover() = assertEquals("http://x/r.png", SaverMusic.miniCover("mdi:radio", "http://x/r.png", "/api/media_player_proxy/media_player.az?token=t&cache=1"))
    @Test fun miniCoverNoImage() = assertEquals(null, SaverMusic.miniCover("mdi:radio", null, "http://x/r.png"))
    @Test fun sameImagePathOnly() = assertEquals(true, SaverMusic.sameImage("https://a.b/logo.png?w=100", "https://a.b/logo.png"))
    @Test fun queueImageRadio() = assertEquals("http://ma/imageproxy/r1", SaverMusic.queueImageOf(JSONObject("""{"current_item":{"media_item":{"media_type":"radio","image":"http://ma/imageproxy/r1"}}}""")))
    @Test fun queueImageTrackNone() = assertEquals(null, SaverMusic.queueImageOf(JSONObject("""{"current_item":{"media_item":{"media_type":"track","image":"t","album":{"image":"a"}}}}""")))
}
