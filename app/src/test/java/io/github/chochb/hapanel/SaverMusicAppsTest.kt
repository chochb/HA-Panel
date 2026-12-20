package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.3.8b2: „Musik läuft“ nur bei bestimmten Apps (music_apps). */
class SaverMusicAppsTest {
    private val appleTvMusic = JSONObject().put("app_name", "Musik").put("app_id", "com.apple.TVMusic")
    private val appleTvYoutube = JSONObject().put("app_name", "YouTube").put("app_id", "com.google.ios.youtube")
    private val tvHdmi = JSONObject().put("source", "HDMI 3")

    @Test fun emptyListMatchesEverything() {
        assertTrue(SaverMusic.appMatches(emptyList(), appleTvYoutube))
        assertTrue(SaverMusic.appMatches(listOf(" ", ""), JSONObject()))
    }

    @Test fun matchesAppNameCaseInsensitive() {
        assertTrue(SaverMusic.appMatches(listOf("musik", "Spotify"), appleTvMusic))
        assertFalse(SaverMusic.appMatches(listOf("Musik", "Spotify"), appleTvYoutube))
    }

    @Test fun matchesSourceAndAppId() {
        assertTrue(SaverMusic.appMatches(listOf("HDMI 3"), tvHdmi))
        assertTrue(SaverMusic.appMatches(listOf("com.apple.TVMusic"), appleTvMusic))
        assertFalse(SaverMusic.appMatches(listOf("Spotify"), JSONObject()))
    }
}
