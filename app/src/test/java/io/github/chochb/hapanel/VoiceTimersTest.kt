package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTimersTest {
    @Test fun activeTimerIsLiveCountdown() {
        val n = VoiceTimers.liveItem("t1", "Pizza", total = 600, left = 293, active = true, now = 1_000_000L)
        val d = n.getJSONObject("data")
        assertEquals("voice_timer:t1", n.getString("tag"))
        assertEquals("Pizza", n.getString("title"))
        assertTrue(Notifications.isLive(n))
        assertEquals(1_293_000L, n.getLong("when_ms"))
        assertEquals(48, d.getInt("progress"))
        assertEquals("low", d.getString("importance"))
        assertEquals("4:53", Notifications.badgeText(n, 1_000_000L))
    }

    @Test fun pausedTimerShowsFrozenTime() {
        val n = VoiceTimers.liveItem("t2", "Nudeln", total = 480, left = 125, active = false)
        assertFalse(n.has("when_ms"))
        assertFalse(n.getJSONObject("data").optBoolean("chronometer"))
        assertEquals("mdi:timer-pause-outline", n.getJSONObject("data").getString("notification_icon"))
        assertEquals("2:05", Notifications.badgeText(n))
    }

    @Test fun zeroTotalHasNoProgress() =
        assertFalse(VoiceTimers.liveItem("t3", "x", total = 0, left = 10, active = true).getJSONObject("data").has("progress"))

    @Test fun durationLabels() {
        assertEquals("5 min", Notifications.durationLabel(300))
        assertEquals("1 h 30 min", Notifications.durationLabel(5400))
        assertEquals("2 h", Notifications.durationLabel(7200))
        assertEquals("25 s", Notifications.durationLabel(25))
    }

    @Test fun runningTimerHasButtons() {
        val d = VoiceTimers.liveItem("t4", "Tee", total = 300, left = 200, active = true).getJSONObject("data")
        assertEquals("t4", d.getString("voice_timer_id"))
        val a = d.getJSONArray("actions")
        assertEquals(4, a.length())
        assertEquals(VoiceTimers.ACT_ADD, a.getJSONObject(0).getString("action"))
        assertEquals(300, a.getJSONObject(0).getInt("duration"))
        assertEquals("duration", a.getJSONObject(1).getString("behavior"))
        assertEquals(VoiceTimers.ACT_SET, a.getJSONObject(1).getString("action"))
        assertEquals(VoiceTimers.ACT_PAUSE, a.getJSONObject(2).getString("action"))
        assertEquals(VoiceTimers.ACT_CANCEL, a.getJSONObject(3).getString("action"))
    }

    // ab 3.4.7b7: angehaltener Timer bietet „Fortsetzen“ statt „Pause“
    @Test fun sourceControlsLimitButtons() {
        // ab 3.4.7rc3: Timer anderer Dienste (Integration 3.2.8rc4) bringen ihre Tasten mit
        val g = VoiceTimers.liveItem("ext-1", "Tee", total = 300, left = 200, active = true, controls = setOf("cancel"))
            .getJSONObject("data").getJSONArray("actions")
        assertEquals(1, g.length()); assertEquals(VoiceTimers.ACT_CANCEL, g.getJSONObject(0).getString("action"))
        assertFalse(VoiceTimers.liveItem("ext-2", "Spüler", total = 300, left = 200, active = true, controls = emptySet())
            .getJSONObject("data").has("actions"))
    }

    @Test fun pausedTimerOffersResume() {
        val n = VoiceTimers.liveItem("t8", "Tee", total = 300, left = 200, active = false)
        val a = n.getJSONObject("data").getJSONArray("actions")
        assertEquals(VoiceTimers.ACT_RESUME, a.getJSONObject(2).getString("action"))
        assertFalse(n.has("when_ms"))
        assertEquals("3:20", n.getJSONObject("data").getString("badge_text"))
    }

    // ab 3.4.6rc4: lokale und gespiegelte Timer
    @Test fun mirroredTimerShowsOrigin() {
        val n = VoiceTimers.liveItem("t5", "Tee", total = 300, left = 200, active = true, origin = "Küche")
        assertEquals("Küche", n.getString("message"))
    }

    @Test fun timerListGoesIntoLiveItem() {
        // ab 3.4.7b5: Timer-Liste für „Tippen auf den Timer“; lokale Timer haben keine
        assertEquals("timer_list.az_timer", VoiceTimers.liveItem("t6", "Tee", total = 300, left = 200, active = true,
            entity = "timer_list.az_timer").getJSONObject("data").optString("timer_entity"))
        assertFalse(VoiceTimers.liveItem("local-x", "", total = 300, left = 200, active = true,
            entity = "timer_list.az_timer").getJSONObject("data").has("timer_entity"))
        assertFalse(VoiceTimers.liveItem("t7", "", total = 300, left = 200, active = true).getJSONObject("data").has("timer_entity"))
    }

    @Test fun localTimerShowsDuration() =
        assertEquals("5 min", VoiceTimers.liveItem("local-abc", "", total = 300, left = 120, active = true).getString("message"))

    @Test fun localEndLikeIntegration() {
        val n = VoiceTimers.endItem("local-kx3p9a2b", "Tee", 300, end = true, sound = "alarm", ring = "until_confirmed", edge = true)!!
        val d = n.getJSONObject("data")
        assertEquals("timer_kx3p9a2b", n.getString("tag"))
        assertEquals("alarm", d.getString("sound"))
        assertEquals(200, d.getInt("sound_repeat"))
        assertEquals(600, d.getInt("sound_ring_s"))
        assertEquals("#ff9f1a", d.getString("edge_glow"))
        assertTrue(d.getBoolean("voice_timer"))
        assertFalse(d.has("actions"))
        assertEquals(false, VoiceTimers.endItem("local-x", "", 0, end = true, sound = "off", ring = "short", edge = false)!!.getJSONObject("data").get("sound"))
        assertEquals(null, VoiceTimers.endItem("local-x", "", 0, end = false))
        // ab 3.4.7rc1: Klingeltöne, Klingeldauer, eigene Datei
        val f = VoiceTimers.endItem("local-x", "", 60, end = true, sound = "oxygen", ring = "1m", edge = false)!!.getJSONObject("data")
        assertEquals("oxygen", f.getString("sound")); assertEquals(60, f.getInt("sound_ring_s")); assertEquals(20, f.getInt("sound_repeat"))
        assertFalse(VoiceTimers.endItem("local-x", "", 60, end = true, sound = "chime", ring = "short", edge = false)!!
            .getJSONObject("data").has("sound_ring_s"))
    }
    @Test fun articleOnlyNameIsNameless() {
        for (raw in listOf("Den", "den", " Der ", "meinen", "Den.", "the", "My", "la", "het", "il", null, ""))
            assertEquals(raw.toString(), "", VoiceTimers.cleanName(raw))
        for (raw in listOf("Pizza", "Den Pizza", "Nudeln", "Dennis", "Eier", "Lasagne", "Tee"))
            assertEquals(raw, VoiceTimers.cleanName(raw))
    }
}
