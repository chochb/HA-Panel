package io.github.chochb.hapanel

import io.github.chochb.hapanel.geraet.SaverMusic
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.4.12b5: Herkunft (Playlist) auch bei größeren Warteschlangen vorab, einmal je Warteschlange. */
class SaverMusicOriginTest {
    @Test fun playlistWith150TitlesIsPrefetched() {
        assertTrue(SaverMusic.needsOrigin(true, 150, "q1", null, null))
        assertTrue(SaverMusic.needsOrigin(true, SaverMusic.ORIGIN_PREFETCH_MAX, "q1", null, null))
        assertFalse(SaverMusic.needsOrigin(true, SaverMusic.ORIGIN_PREFETCH_MAX + 1, "q1", null, null))
        assertFalse(SaverMusic.needsOrigin(true, 0, "q1", null, null))
        assertFalse(SaverMusic.needsOrigin(false, 150, "q1", null, null))
    }

    @Test fun onlyOncePerQueue() {
        assertFalse(SaverMusic.needsOrigin(true, 150, "q1", "q1", 150))
        assertTrue(SaverMusic.needsOrigin(true, 151, "q1", "q1", 150))
        assertTrue(SaverMusic.needsOrigin(true, 150, "q2", "q1", 150))
    }

    @Test fun originFromEngineAnswer() {
        val c = JSONObject().put("media_type", "playlist").put("uri", "library://playlist/7").put("name", "Gute Laune ")
            .put("homeii_artwork_url", "http://x/pl.jpg")
        val r = JSONObject().put("normalized", JSONObject().put("current_item", JSONObject().put("origin", JSONObject().put("container", c))))
        val hit = SaverMusic.originOf(r)!!
        assertEquals("library://playlist/7", hit.id)
        assertEquals("Gute Laune", hit.title)
        assertEquals("http://x/pl.jpg", hit.thumb)
        assertNull(SaverMusic.originOf(JSONObject()))
    }
}
