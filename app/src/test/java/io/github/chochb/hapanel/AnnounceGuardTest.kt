package io.github.chochb.hapanel

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** ab 3.4.7b9: Ansagen auf dem Lautsprecher öffnen den Schoner „Wiedergabe“ nicht. */
class AnnounceGuardTest {
    private var now = 1_000_000L
    private val ma = "media_player.arbeitszimmer_apple_tv"

    @Before fun setUp() { AnnounceGuard.reset(); AnnounceGuard.clock = { now } }
    @After fun tearDown() { AnnounceGuard.reset() }

    @Test fun shortAnnouncementFromOtherSourceIsNoMusic() {
        // Music Assistant: idle → playing (alter Titel) für 6 s → idle
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += 6_000
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += 1_000
        assertFalse(AnnounceGuard.playing(ma, "idle"))
    }

    @Test fun musicCountsAfterGrace() {
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += AnnounceGuard.GRACE_MS
        assertTrue(AnnounceGuard.playing(ma, "playing"))
    }

    @Test fun musicAlreadyPlayingWhenSaverOpensShowsAtOnce() {
        assertTrue(AnnounceGuard.playing(ma, "playing", changedAgoMs = 60_000))
    }

    @Test fun ownLongAnswerIsNoMusic() {
        AnnounceGuard.hold(ma, 330_000)
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += 25_000
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        AnnounceGuard.release(ma)
        now += 2_000
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += AnnounceGuard.TAIL_MS
        assertFalse(AnnounceGuard.playing(ma, "idle"))
    }

    @Test fun confirmedMusicStaysDuringOwnAnswer() {
        assertTrue(AnnounceGuard.playing(ma, "playing", changedAgoMs = 60_000))
        AnnounceGuard.hold(ma, 330_000)
        assertTrue(AnnounceGuard.playing(ma, "playing"))
        AnnounceGuard.release(ma)
    }

    @Test fun timerEndBlocksWithoutRelease() {
        AnnounceGuard.block(ma, 30_000)
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += 29_000
        assertFalse(AnnounceGuard.playing(ma, "playing"))
        now += 2_000 + AnnounceGuard.GRACE_MS
        assertTrue(AnnounceGuard.playing(ma, "playing"))
    }

    @Test fun otherPlayersUnaffected() {
        AnnounceGuard.hold(ma, 330_000)
        assertTrue(AnnounceGuard.playing("media_player.wohnzimmer_homepod", "playing", changedAgoMs = 60_000))
        AnnounceGuard.release(ma)
    }
}
