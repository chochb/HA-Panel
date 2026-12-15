package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TimestampParseTest {
    private fun local(s: String) = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).parse(s)!!

    // Int#50: Waste Collection Schedule liefert „2026-12-16 00:00:00“ – Frontend liest das als Ortszeit
    @Test fun leerzeichenStattT() = assertEquals(local("2026-12-16T00:00:00"), WeatherMoreInfo.parseIso("2026-12-16 00:00:00"))

    @Test fun leerzeichenMitZone() = assertNotNull(WeatherMoreInfo.parseIso("2026-12-16 00:00:00+01:00"))

    @Test fun isoUnveraendert() = assertEquals(local("2026-12-16T07:30:00"), WeatherMoreInfo.parseIso("2026-12-16T07:30:00"))
}
