package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId

/** ab 3.3.5b8: Kachelfunktionen time-set und timer-progress (HA-Frontend dev). */
class TimeFeaturesTest {
    @Test fun durationSeconds() {
        assertEquals(300.0, TimerProgressFeature.seconds("0:05:00")!!, 0.0)
        assertEquals(90061.0, TimerProgressFeature.seconds("1 day, 1:01:01")!!, 0.0)
        assertNull(TimerProgressFeature.seconds("abc"))
    }

    @Test fun ratioIdlePausedActive() {
        assertEquals(0f, TimerProgressFeature.ratio("idle", JSONObject().put("duration", "0:10:00"), 0), 0f)
        assertEquals(0.25f, TimerProgressFeature.ratio("paused", JSONObject().put("duration", "0:10:00").put("remaining", "0:02:30"), 0), 0.001f)
        val now = java.time.Instant.parse("2026-12-18T10:00:00Z").toEpochMilli()
        assertEquals(0.5f, TimerProgressFeature.ratio("active", JSONObject().put("duration", "0:10:00").put("finishes_at", "2026-12-18T10:05:00+00:00"), now), 0.001f)
    }

    @Test fun timeOfDomains() {
        val z = ZoneId.of("Europe/Berlin")
        assertEquals(LocalTime.of(7, 30), TimeSetFeature.timeOf("time", "07:30:00", JSONObject(), z))
        assertEquals(LocalTime.of(6, 15), TimeSetFeature.timeOf("input_datetime", "2026-12-18 06:15:00", JSONObject().put("hour", 6).put("minute", 15).put("second", 0), z))
        assertEquals(LocalTime.of(11, 0), TimeSetFeature.timeOf("datetime", "2026-12-18T10:00:00+00:00", JSONObject(), z))
    }
}
