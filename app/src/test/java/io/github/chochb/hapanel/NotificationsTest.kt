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
}
