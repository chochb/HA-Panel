package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * Pure parts of [HaTime]; reference values from the HA frontend logic run in Node/V8 (TZ Europe/Berlin,
 * now 2026-12-15T08:00:00Z). The ICU wording is checked against the browser outside the Android unit tests.
 */
class HaTimeTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-15T08:00:00Z")

    @Test fun parseLikeNewDate() {
        assertEquals(1797292800000, HaTime.parseMs("2026-12-15"))   // date only = UTC midnight
        assertEquals(1797318000000, HaTime.parse("2026-12-15T08:00", zone = berlin)?.toEpochMilli())
        assertEquals(1797318000000, HaTime.parse("2026-12-15 08:00:00", zone = berlin)?.toEpochMilli())
        assertEquals(1797321600000, HaTime.parseMs("2026-12-15T08:00:00Z"))
        assertEquals(1797321600123, HaTime.parseMs("2026-12-15T08:00:00.123456+00:00"))
        assertEquals(1797318000000, HaTime.parseMs("2026-12-15 08:00:00+01:00"))
        assertEquals(1797341400000, HaTime.parseMs("2026-12-15T08:00:00-0530"))
        assertNull(HaTime.parseMs("x"))
        assertNull(HaTime.parseMs("2026-12-15T25:00:00"))
        assertNull(HaTime.parseMs(null))
    }

    @Test fun parseIsoDateOnlyLocal() =
        assertEquals(1797289200000, HaTime.parse("2026-12-15", dateOnlyLocal = true, zone = berlin)?.toEpochMilli())

    private fun sel(offsetSec: Long, first: DayOfWeek = DayOfWeek.MONDAY) =
        HaTime.selectUnit(now.plusSeconds(offsetSec), now, berlin, first).let { "${it.unit.name.lowercase()}:${it.value}" }

    @Test fun selectUnitThresholds() {
        assertEquals("second:0", sel(0))
        assertEquals("second:-58", sel(-58))
        assertEquals("minute:-1", sel(-59))
        assertEquals("minute:-50", sel(-3000))
        assertEquals("hour:-1", sel(-3540))
        assertEquals("hour:-20", sel(-20 * 3600))
        assertEquals("day:-1", sel(-22 * 3600))
        assertEquals("day:-4", sel(-4 * 86400))
        assertEquals("week:-1", sel(-5 * 86400))
        assertEquals("week:-2", sel(-15 * 86400))
        assertEquals("month:-1", sel(-29 * 86400))
        assertEquals("month:-10", sel(-300 * 86400))
        assertEquals("month:-11", sel(-340 * 86400))   // same year → months
        assertEquals("year:-1", sel(-400 * 86400))
        assertEquals("hour:20", sel(20 * 3600))
        assertEquals("day:1", sel(30 * 3600))
        assertEquals("week:1", sel(6 * 86400))
        assertEquals("week:1", sel(10 * 86400))
        assertEquals("month:7", sel(200 * 86400))
    }

    @Test fun selectUnitWeekStart() {
        // Tuesday + 5 days = Sunday: same week with Monday start (days), next week with Sunday start
        assertEquals("day:5", sel(5 * 86400))
        assertEquals("week:1", sel(5 * 86400, DayOfWeek.SUNDAY))
    }

    @Test fun customDateFormat() {
        assertEquals(listOf("YYYY", "-", "MM", "-", "DD"), HaTime.customParts("YYYY-MM-DD"))
        assertEquals(listOf("D", ".", "M", ".", "YY"), HaTime.customParts("D.M.YY"))
        assertNull(HaTime.customParts("YYYY-MM"))
        assertNull(HaTime.customParts("DD-DD-YYYY"))
        assertNull(HaTime.customParts("YYYY-MM-DDx"))
    }

    @Test fun numericOrder() {
        val de = listOf("day" to "1", "literal" to ".", "month" to "3", "literal" to ".", "year" to "2026")
        assertEquals("3.1.2026", HaTime.reorderNumeric(de, "MDY", "de"))
        assertEquals("2026.3.1", HaTime.reorderNumeric(de, "YMD", "de"))
        val sk = listOf("day" to "1", "literal" to ". ", "month" to "3", "literal" to ". ", "year" to "2026")
        assertEquals("2026. 3. 1", HaTime.reorderNumeric(sk, "YMD", "sk"))
        val bg = listOf("day" to "1", "literal" to ".", "month" to "03", "literal" to ".", "year" to "2026", "literal" to " г.")
        assertEquals("1.03.2026 г.", HaTime.reorderNumeric(bg, "DMY", "bg"))
        assertEquals("2026.03.1", HaTime.reorderNumeric(bg, "YMD", "bg"))
    }

    @Test fun isDate() {
        assertEquals(true, HaTime.isDate("2026-12-15"))
        assertEquals(false, HaTime.isDate("2026-13-15"))
        assertEquals(false, HaTime.isDate("2026-12-15T08:00"))
    }

    /** state-display TIMESTAMP_DOMAIN_CONTENTS: only the listed attributes of those domains, only with a value (Int#50). */
    @Test fun domainTimestampContentScope() {
        val cal = org.json.JSONObject().put("message", "Papier").put("start_time", org.json.JSONObject.NULL)
        assertNull(HaTime.domainTimestampContent("calendar", "message", cal))       // normal attribute
        assertNull(HaTime.domainTimestampContent("calendar", "start_time", cal))    // no value
        assertNull(HaTime.domainTimestampContent("calendar", "end_time", cal))      // missing
        assertNull(HaTime.domainTimestampContent("sensor", "start_time", org.json.JSONObject().put("start_time", "2026-12-16 00:00:00")))
        assertNull(HaTime.domainTimestampContent("input_datetime", "timestamp", org.json.JSONObject().put("timestamp", "x")))
    }
}
