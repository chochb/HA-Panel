package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** ab 3.2bX (#50): reine Logik der Mini Graph Card (graph.js / buildConfig.js / main.js). */
class MiniGraphCardTest {
    private val M = MiniGraphMath
    private val H = MiniGraphMath.ONE_HOUR
    private val eps = 1e-9

    private fun pt(hoursAgo: Double, v: Double, end: Long) = MiniGraphMath.Pt(end - (hoursAgo * H).toLong(), v)

    @Test fun aggregateFunctions() {
        val xs = listOf(3.0, 1.0, 4.0, 1.0, 5.0)
        assertEquals(2.8, M.aggregate("avg", xs), eps)
        assertEquals(3.0, M.aggregate("median", xs), eps)
        assertEquals(2.5, M.aggregate("median", listOf(4.0, 1.0, 3.0, 2.0)), eps)
        assertEquals(1.0, M.aggregate("min", xs), eps)
        assertEquals(5.0, M.aggregate("max", xs), eps)
        assertEquals(3.0, M.aggregate("first", xs), eps)
        assertEquals(5.0, M.aggregate("last", xs), eps)
        assertEquals(14.0, M.aggregate("sum", xs), eps)
        assertEquals(4.0, M.aggregate("delta", xs), eps)
        assertEquals(2.0, M.aggregate("diff", xs), eps)
        // unbekannt → avg wie upstream
        assertEquals(2.8, M.aggregate("nope", xs), eps)
    }

    @Test fun groupingPutsOldestFirstAndCarriesOlderStateIntoFirstBucket() {
        val end = 1_000_000_000_000L
        val hist = listOf(pt(30.0, 10.0, end), pt(25.0, 11.0, end), pt(23.5, 20.0, end), pt(23.2, 22.0, end), pt(0.5, 30.0, end))
        val g = M.group(hist, end, 24.0, 1.0)
        assertEquals(24, g.size)
        // 25 h alt ersetzt den 30 h alten Eintrag in Abschnitt 0, danach kommen die Werte aus der ersten Stunde dazu
        assertEquals(listOf(11.0, 20.0, 22.0), g[0])
        assertNull(g[1])
        assertEquals(listOf(30.0), g[23])
    }

    @Test fun groupingDropsBucketsBeyondTheEnd() {
        val end = 1_000_000_000_000L
        // Alter 0 → Schlüssel = hours × pph = 24, liegt hinter der letzten Gruppe (length = 24) und entfällt
        val g = M.group(listOf(pt(24.0, 1.0, end), pt(0.0, 9.0, end)), end, 24.0, 1.0)
        assertEquals(listOf(1.0), g[0])
        assertTrue(g.drop(1).all { it == null })
    }

    @Test fun calcValuesFillsGapsWithLastValueOrZeroForDelta() {
        val groups = listOf(null, listOf(2.0, 4.0), null, listOf(10.0), null)
        assertArrayEquals(doubleArrayOf(4.0, 3.0, 4.0, 10.0, 10.0), M.calcValues(groups, "avg"), eps)
        assertArrayEquals(doubleArrayOf(0.0, 2.0, 0.0, 0.0, 0.0), M.calcValues(groups, "delta"), eps)
        assertEquals(0, M.calcValues(listOf(null, null), "avg").size)
    }

    @Test fun pointsPerHourFollowsGroupByAndBarLimit() {
        assertEquals(1.0 / 24, M.pointsPerHour(4.0, "date", false, 24.0, 1), eps)
        assertEquals(1.0, M.pointsPerHour(4.0, "hour", false, 24.0, 1), eps)
        assertEquals(0.5, M.pointsPerHour(0.0, "interval", false, 24.0, 1), eps)
        // 36 h × 1 × 5 = 180 Balken > 96 → 96 / (36 × 5)
        assertEquals(96.0 / 180, M.pointsPerHour(1.0, "interval", true, 36.0, 5), eps)
    }

    @Test fun endTimeRoundsUpForHourAndDate() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = 1_700_000_123_456L   // 2023-11-14T22:15:23Z
        assertEquals(now, M.endTime(now, "interval", tz))
        assertEquals(1_700_002_800_000L, M.endTime(now, "hour", tz))   // 23:00
        assertEquals(1_700_006_400_000L, M.endTime(now, "date", tz))   // 2023-11-15T00:00Z
    }

    @Test fun boundsAutoFixedSoftAndMinRange() {
        val mins = listOf(10.0, 12.0); val maxs = listOf(20.0, 25.0)
        assertArrayEquals(doubleArrayOf(10.0, 25.0), M.boundaries(mins, maxs, null, null, doubleArrayOf(0.0, 0.0), null), eps)
        assertArrayEquals(doubleArrayOf(0.0, 25.0), M.boundaries(mins, maxs, M.parseBound(0), null, doubleArrayOf(0.0, 0.0), null), eps)
        // weich: ~15 unten → min(15, 10) = 10; ~30 oben → max(30, 25) = 30
        assertArrayEquals(doubleArrayOf(10.0, 30.0), M.boundaries(mins, maxs, M.parseBound("~15"), M.parseBound("~30"), doubleArrayOf(0.0, 0.0), null), eps)
        // keine Daten → bisherige Grenzen
        assertArrayEquals(doubleArrayOf(3.0, 4.0), M.boundaries(emptyList(), emptyList(), null, null, doubleArrayOf(3.0, 4.0), null), eps)
        // min_bound_range ohne Vorgaben: gleichmäßig verteilt (Spanne 15 → 25)
        assertArrayEquals(doubleArrayOf(5.0, 30.0), M.boundaries(mins, maxs, null, null, doubleArrayOf(0.0, 0.0), 25.0), eps)
        // untere Grenze fest → alles nach oben
        assertArrayEquals(doubleArrayOf(0.0, 30.0), M.boundaries(mins, maxs, M.parseBound("0"), M.parseBound("~20"), doubleArrayOf(0.0, 0.0), 30.0), eps)
        assertNull(M.parseBound("abc"))
        assertTrue(M.parseBound("~5")?.soft == true)
    }

    @Test fun yCoordinatesUseMarginsAndRatio() {
        // Höhe 100, Rand 5 → Zeichenhöhe 80, oben 2 × Rand
        val ys = M.yCoords(doubleArrayOf(0.0, 5.0, 10.0), 0.0, 10.0, 80.0, 5.0, false)
        assertArrayEquals(doubleArrayOf(90.0, 50.0, 10.0), ys, eps)
        // gleiche Grenzen → Verhältnis 1 statt Division durch 0
        assertArrayEquals(doubleArrayOf(90.0), M.yCoords(doubleArrayOf(3.0), 3.0, 3.0, 80.0, 5.0, false), eps)
    }

    @Test fun xCoordinatesSpreadOverWidth() {
        assertArrayEquals(doubleArrayOf(0.0, 250.0, 500.0), M.xCoords(3, 500.0, 0.0, 3.0), eps)
        // hours × pph = 1 → Division durch 0 → Breite
        assertArrayEquals(doubleArrayOf(5.0), M.xCoords(1, 490.0, 5.0, 1.0), eps)
    }

    @Test fun smoothingUsesMidpointsAsSegmentEnds() {
        val xs = doubleArrayOf(0.0, 10.0, 20.0); val ys = doubleArrayOf(0.0, 10.0, 0.0)
        val s = M.pathSegments(xs, ys, true)
        // moveTo(0,0); Q(0,0 → 5,5); Q(10,10 → 15,5); Q(20,0 → 20,0)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 5.0, 5.0, 10.0, 10.0, 15.0, 5.0, 20.0, 0.0, 20.0, 0.0), s, eps)
        val straight = M.pathSegments(xs, ys, false)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0, 0.0, 10.0, 10.0, 10.0, 10.0, 20.0, 0.0, 20.0, 0.0, 20.0, 0.0), straight, eps)
        val pts = M.points(xs, ys, doubleArrayOf(1.0, 3.0, 5.0), true)
        assertArrayEquals(doubleArrayOf(5.0, 5.0, 2.0, 15.0, 5.0, 4.0), pts, eps)
    }

    @Test fun barsSplitSlotsPerEntity() {
        val b = M.bars(doubleArrayOf(10.0, 20.0), doubleArrayOf(1.0, 2.0), 1, 2, 4.0, 500.0, 80.0, 5.0, 2.0)
        val xr = (496.0 / 2) / 2
        assertEquals(xr * 0 * 2 + xr * 1 + 4.0, b[0][0], eps)
        assertEquals(xr - 4.0, b[0][2], eps)
        assertEquals(80.0 - 10.0 + 20.0, b[0][3], eps)
        assertEquals(xr * 1 * 2 + xr + 4.0, b[1][0], eps)
    }

    @Test fun thresholdInterpolationAndColors() {
        val red = 0xFFFF0000.toInt(); val blue = 0xFF0000FF.toInt(); val green = 0xFF00FF00.toInt()
        val stops = M.interpolateStops(listOf(0.0 to red, null to green, null to green, 4.0 to blue, null to red, 3.0 to green))
        val vals = stops?.map { it.value } ?: emptyList()
        // Beispiel aus der Doku von interpolateStops
        assertArrayEquals(doubleArrayOf(0.0, 4.0 / 3, 8.0 / 3, 4.0, 3.5, 3.0), vals.toDoubleArray(), 1e-6)
        assertNull(M.interpolateStops(listOf(null to red, 1.0 to blue)))

        val th = M.computeThresholds(listOf(MiniGraphMath.Stop(0.0, blue), MiniGraphMath.Stop(10.0, red)), false)
        assertEquals(10.0, th[0].value, eps)
        assertEquals(red, M.colorFor(th, 20.0))      // über allen → erste
        assertEquals(blue, M.colorFor(th, -5.0))     // unter allen → letzte
        assertEquals(M.lerpColor(red, blue, 0.5), M.colorFor(th, 5.0))
        assertEquals(0xFF800080.toInt(), M.lerpColor(red, blue, 0.5))
        assertNull(M.colorFor(emptyList(), 1.0))

        val hard = M.computeThresholds(listOf(MiniGraphMath.Stop(0.0, blue), MiniGraphMath.Stop(10.0, red)), true)
        assertEquals(4, hard.size)
        assertEquals(blue, hard[1].color)
        assertEquals(blue, M.colorFor(hard, 5.0))
    }

    @Test fun gradientOffsetsFollowBounds() {
        val red = 0xFFFF0000.toInt(); val blue = 0xFF0000FF.toInt()
        val th = M.computeThresholds(listOf(MiniGraphMath.Stop(0.0, blue), MiniGraphMath.Stop(10.0, red)), false)
        val g = M.gradient(th, 0.0, 10.0, false)
        assertEquals(0.0, g[0].second, eps); assertEquals(100.0, g[1].second, eps)
        assertArrayEquals(floatArrayOf(0f, 0.5f, 1f), M.clampOffsets(listOf(-20.0, 50.0, 140.0)), 1e-6f)
    }

    @Test fun formatStateLikeComputeState() {
        assertEquals("21.46", M.formatState(21.456, null, 0, Locale.US))
        assertEquals("21,5", M.formatState(21.456, 1, 0, Locale.GERMANY))
        assertEquals("1,234.00", M.formatState(1234.0, 2, 0, Locale.US))
        assertEquals("1.23", M.formatState(1234.0, null, -3, Locale.US))
    }

    @Test fun jsParsingAndTrimming() {
        assertEquals(12.5, M.parseJsFloat(" 12.5abc") ?: 0.0, eps)
        assertNull(M.parseJsFloat("unavailable"))
        assertEquals("3", M.jsNumber(3.0)); assertEquals("3.5", M.jsNumber(3.5))
        val h = mutableListOf(MiniGraphMath.Pt(1, 1.0), MiniGraphMath.Pt(2, 2.0), MiniGraphMath.Pt(5, 3.0))
        M.trim(h, 3)
        assertEquals(listOf(2L, 5L), h.map { it.t })
        val ex = M.extrema(h)
        assertEquals(2.0, ex.min.v, eps); assertEquals(3.0, ex.max.v, eps); assertEquals(2.5, ex.avg, eps)
    }

    @Test fun entitiesAcceptStringsAndObjects() {
        val card = JSONObject("""{"entities": ["sensor.a", {"entity": "sensor.b", "name": "B", "color": "gold", "y_axis": "secondary"}, {"name": "x"}]}""")
        val e = MiniGraphCard.entities(card)
        assertEquals(listOf("sensor.a", "sensor.b"), e.map { it.id })
        assertEquals("gold", e[1].color)
        assertTrue(e[1].secondary)
        assertEquals(42, MiniGraphCard.attr(JSONObject("""{"a": {"b": 42}}"""), "a.b"))
    }
}
