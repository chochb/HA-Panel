package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.3.5rc1: media_bar der m3-nav-card (m3-cards 2.19, shared/nav-media-bar.ts). */
class M3NavMediaBarTest {
    private fun st(state: String, vararg a: Pair<String, Any>, lc: Long? = null) =
        M3NavMediaBar.St(state, JSONObject().apply { a.forEach { put(it.first, it.second) } }, lc)

    private class FakeReg(val dev: Map<String, String> = emptyMap(), val names: Map<String, String> = emptyMap(),
                          val areas: Map<String, String> = emptyMap(), val platforms: Map<String, String> = emptyMap()) : M3NavMediaBar.Reg {
        override fun platform(id: String) = platforms[id]
        override fun device(id: String) = dev[id]
        override fun deviceName(deviceId: String) = names[deviceId]
        override fun area(id: String) = areas[id]
    }

    @Test fun configSwitches() {
        assertNotNull(M3NavMediaBar.config(true))
        assertNull(M3NavMediaBar.config(false))
        assertNull(M3NavMediaBar.config(null))
        assertNull(M3NavMediaBar.config(JSONObject().put("enabled", false)))
        val c = M3NavMediaBar.config(JSONObject().put("players", JSONArray().put("media_player.a").put("light.x")).put("align", "left"))!!
        assertEquals(listOf("media_player.a"), c.players)
        assertEquals("left", c.align)
        assertTrue(c.showPaused && c.showProgress && c.swipeTracks && c.remote)
    }

    @Test fun pausedRuleAndRunning() {
        val now = 10_000_000L
        val rule = M3NavMediaBar.pausedRule(M3NavMediaBar.config(true)!!)
        assertEquals(30.0, rule.minutes, 0.0)
        val states = mapOf(
            "media_player.a" to st("playing"),
            "media_player.b" to st("paused", lc = now - 10 * 60_000),
            "media_player.c" to st("paused", lc = now - 40 * 60_000),
            "media_player.d" to st("idle"))
        val run = M3NavMediaBar.runningPlayers(states.keys.toList(), states::get, rule, now, null)
        assertEquals(listOf("media_player.a", "media_player.b"), run)
        val forever = M3NavMediaBar.pausedRule(M3NavMediaBar.config(JSONObject().put("paused_timeout", 0))!!)
        assertTrue(M3NavMediaBar.isRunning("media_player.c", states::get, forever, now))
        val hide = M3NavMediaBar.pausedRule(M3NavMediaBar.config(JSONObject().put("show_paused", false))!!)
        assertFalse(M3NavMediaBar.isRunning("media_player.b", states::get, hide, now))
    }

    @Test fun groupedPlayerOnce() {
        val g = JSONArray().put("media_player.kitchen").put("media_player.bath")
        val states = mapOf("media_player.kitchen" to st("playing", "group_members" to g), "media_player.bath" to st("playing", "group_members" to g))
        val rule = M3NavMediaBar.pausedRule(M3NavMediaBar.config(true)!!)
        assertEquals(listOf("media_player.kitchen"), M3NavMediaBar.runningPlayers(states.keys.toList(), states::get, rule, 0, null))
    }

    @Test fun pickedFirstPlayingFirst() {
        val states = mapOf("media_player.a" to st("paused"), "media_player.b" to st("playing"))
        val run = listOf("media_player.a", "media_player.b")
        assertEquals("media_player.b", M3NavMediaBar.player(run, states::get, null))
        assertEquals("media_player.a", M3NavMediaBar.player(run, states::get, "media_player.a"))
        assertEquals("media_player.b", M3NavMediaBar.player(run, states::get, "media_player.gone"))
        assertNull(M3NavMediaBar.player(emptyList(), states::get, null))
    }

    @Test fun candidatesExcludeAndSpotifyMirror() {
        val states = mapOf(
            "media_player.kitchen" to st("playing", "friendly_name" to "Kitchen"),
            "media_player.spotify_me" to st("playing", "source" to "Kitchen"),
            "media_player.tv" to st("off"))
        val cfg = M3NavMediaBar.config(JSONObject().put("exclude", JSONArray().put("media_player.tv")))!!
        assertEquals(listOf("media_player.kitchen"), M3NavMediaBar.candidates(cfg, states.keys.sorted(), states::get, null))
        // genannte Player bleiben, wie sie sind
        val listed = M3NavMediaBar.config(JSONObject().put("players", JSONArray().put("media_player.spotify_me")))!!
        assertEquals(listOf("media_player.spotify_me"), M3NavMediaBar.candidates(listed, states.keys, states::get, null))
        // auf dem Telefon ist Spotifys Player das einzige Zeichen der Musik
        val phone = mapOf("media_player.spotify_me" to st("playing", "source" to "Pixel"))
        assertFalse(M3NavMediaBar.spotifyMirror("media_player.spotify_me", phone.keys.toList(), phone::get, null))
    }

    @Test fun tvApps() {
        assertEquals("Netflix", M3NavMediaBar.tvApp(st("on", "app_id" to "com.netflix.ninja"))!!.name)
        assertNull(M3NavMediaBar.tvApp(st("on", "app_id" to "com.google.android.tvlauncher")))
        assertNull(M3NavMediaBar.tvApp(st("on", "app_id" to "CC32E753")))
        assertEquals("Exaring", M3NavMediaBar.tvApp(st("on", "app_id" to "de.exaring.waipu"))!!.name)
        assertEquals("TV Wohnzimmer", M3NavMediaBar.tvApp(st("on", "app_id" to "com.google.android.tv.remote.service", "friendly_name" to "TV Wohnzimmer"))!!.name)
        // Fernseher mit App vorn läuft, Startbildschirm nicht
        val rule = M3NavMediaBar.pausedRule(M3NavMediaBar.config(true)!!)
        val s = mapOf("media_player.tv" to st("on", "app_id" to "com.netflix.ninja"), "media_player.tv2" to st("on", "app_id" to "com.google.android.tvlauncher"))
        assertEquals(listOf("media_player.tv"), M3NavMediaBar.runningPlayers(s.keys.toList(), s::get, rule, 0, null))
    }

    @Test fun textLines() {
        assertEquals("Song" to "Artist", M3NavMediaBar.text(st("playing", "media_title" to "Song", "media_artist" to "Artist", "friendly_name" to "Kitchen")))
        assertEquals("Radio" to "", M3NavMediaBar.text(st("playing", "app_name" to "Radio", "friendly_name" to "Kitchen")))
        assertEquals("Netflix" to "", M3NavMediaBar.text(st("on", "app_id" to "com.netflix.ninja", "friendly_name" to "TV")))
        assertEquals("Ep" to "Spotify", M3NavMediaBar.text(st("playing", "media_title" to "Ep", "app_name" to "Spotify")))
    }

    @Test fun progressRunsWithClock() {
        assertEquals(0.5, M3NavMediaBar.progress(st("paused", "media_duration" to 200, "media_position" to 100), 0)!!, 1e-9)
        assertNull(M3NavMediaBar.progress(st("playing", "media_position" to 3), 0))
        val at = HaTime.parseMs("2026-12-18T10:00:00+00:00")!!
        val p = M3NavMediaBar.progress(st("playing", "media_duration" to 100, "media_position" to 10, "media_position_updated_at" to "2026-12-18T10:00:00+00:00"), at + 20_000)!!
        assertEquals(0.3, p, 1e-9)
    }

    @Test fun remoteOfTv() {
        val cfg = M3NavMediaBar.config(true)!!
        // eigenes Gerät
        val own = FakeReg(dev = mapOf("media_player.tv" to "d1", "remote.tv" to "d1"))
        assertEquals("remote.tv", M3NavMediaBar.remote(cfg, "media_player.tv", listOf("remote.tv"), own))
        // Google TV: Cast- und Android-TV-Gerät gleichen Namens im selben Raum
        val twins = FakeReg(dev = mapOf("media_player.cast" to "c", "remote.atv" to "a", "remote.other" to "o"),
            names = mapOf("c" to "Wohnzimmer TV", "a" to "wohnzimmer tv", "o" to "Küche"), areas = mapOf("media_player.cast" to "wz", "remote.atv" to "wz"))
        assertEquals("remote.atv", M3NavMediaBar.remote(cfg, "media_player.cast", listOf("remote.atv", "remote.other"), twins))
        // zwei eigene: keine
        val two = FakeReg(dev = mapOf("media_player.tv" to "d1", "remote.a" to "d1", "remote.b" to "d1"))
        assertNull(M3NavMediaBar.remote(cfg, "media_player.tv", listOf("remote.a", "remote.b"), two))
        // remotes gewinnt, remote: false schaltet ab
        val listed = M3NavMediaBar.config(JSONObject().put("remotes", JSONObject().put("media_player.tv", "remote.x")))!!
        assertEquals("remote.x", M3NavMediaBar.remote(listed, "media_player.tv", emptyList(), FakeReg()))
        assertNull(M3NavMediaBar.remote(M3NavMediaBar.config(JSONObject().put("remote", false))!!, "media_player.tv", listOf("remote.tv"), own))
    }
}
