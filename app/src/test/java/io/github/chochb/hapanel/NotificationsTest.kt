package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationsTest {
    @Test fun countdownMinutes() = assertEquals("4:05", Notifications.clock(1_000_000L + 245_000L, 1_000_000L))
    @Test fun countdownHours() = assertEquals("1:02:03", Notifications.clock(3_723_000L, 0L))
    @Test fun elapsedAfterWhen() = assertEquals("0:10", Notifications.clock(0L, 10_000L))
}
