package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationsTest {
    @Test fun countdownMinutes() = assertEquals("4:05", Notifications.clock(1_000_000L + 245_000L, 1_000_000L))
    @Test fun countdownHours() = assertEquals("1:02:03", Notifications.clock(3_723_000L, 0L))
    @Test fun elapsedAfterWhen() = assertEquals("0:10", Notifications.clock(0L, 10_000L))

    private fun live(data: String, whenMs: Long? = null) = JSONObject().put("title", "Washer").put("message", "Rinse")
        .put("data", JSONObject(data)).apply { whenMs?.let { put("when_ms", it) } }

    @Test fun badgeTitleByDefault() = assertEquals("Washer · 42 %", Notifications.badgeText(live("""{"progress":42,"progress_max":100}""")))
    @Test fun badgeAutoCountdownFirst() =
        assertEquals("42 min", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"progress":42,"progress_max":100}""", 2_500_000L), 0L))
    @Test fun badgeAutoPercentAfterCountdown() =
        assertEquals("100 %", Notifications.badgeText(live("""{"badge_text":"auto","chronometer":true,"progress":100,"progress_max":100}""", 0L), 1_000L))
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
    @Test fun sourceMusicAssistantAlbum() = assertEquals("mdi:album" to "Album", SaverMusic.sourceOf(JSONObject().put("media_content_id", "library://track/12").put("media_album_name", "Album")))
    @Test fun browseRadio() = assertEquals(SaverMusic.BrowseStart("radio", "music_assistant"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://radio/7").put("app_id", "music_assistant")))
    @Test fun browsePlaylist() = assertEquals(SaverMusic.BrowseStart("playlists", "playlist"), SaverMusic.browseStart(JSONObject().put("media_content_id", "spotify://playlist/abc")))
    @Test fun browseAlbum() = assertEquals(SaverMusic.BrowseStart("albums", "album", "Abbey Road", "The Beatles"), SaverMusic.browseStart(JSONObject().put("media_content_id", "library://track/3").put("media_album_name", "Abbey Road").put("media_artist", "The Beatles")))
    @Test fun albumTitleMusicAssistant() = assertEquals(true, SaverMusic.matchesAlbum("The Beatles - Abbey Road", "Abbey Road", "The Beatles"))
    @Test fun albumTitleOther() = assertEquals(false, SaverMusic.matchesAlbum("Ed Sheeran - +", "Abbey Road", null))
    @Test fun browseOtherPlayerRoot() = assertEquals(null, SaverMusic.browseStart(JSONObject().put("media_content_id", "x-sonos-http:abc").put("media_channel", "SWR3")))
    @Test fun sourceNone() = assertEquals(null, SaverMusic.sourceOf(JSONObject().put("media_title", "Song")))
}
