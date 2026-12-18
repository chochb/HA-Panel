package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ab 3.3.5b8: show_spotify der m3-media-card (m3-cards 2.19) – Spotify oben in der Bibliothek eines Lautsprechers. */
class M3SpotifyLibraryTest {
    private fun st(vararg src: String) = EntityState("idle", JSONObject().put("source_list", JSONArray(src.toList())))
    private val states = mapOf(
        "media_player.kitchen" to EntityState("idle", JSONObject().put("friendly_name", "Kitchen")),
        "media_player.spotify_me" to st("Kitchen", "Living room"),
        "media_player.web" to st("Kitchen"),
    )

    @Test fun findsSpotifyByEntityId() =
        assertEquals("media_player.spotify_me", M3MediaLibrary.spotifyPlayer(JSONObject(), "Kitchen", "media_player.kitchen", states, emptyMap()))

    @Test fun findsSpotifyByPlatform() =
        assertEquals("media_player.web", M3MediaLibrary.spotifyPlayer(JSONObject(), "Kitchen", "media_player.kitchen",
            states - "media_player.spotify_me", mapOf("media_player.web" to "spotify")))

    @Test fun offOrUnknownSpeaker() {
        assertNull(M3MediaLibrary.spotifyPlayer(JSONObject().put("show_spotify", false), "Kitchen", "media_player.kitchen", states, emptyMap()))
        assertNull(M3MediaLibrary.spotifyPlayer(JSONObject(), "Bathroom", "media_player.kitchen", states, emptyMap()))
    }
}
