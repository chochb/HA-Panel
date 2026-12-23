package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.TimeZone

/** ab 3.2b6 (#50): reine Logik der Mini Graph Card (graph.js / buildConfig.js / main.js). */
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

    @Test fun groupingPutsEntriesAtTheEndIntoTheLastBucket() {
        val end = 1_000_000_000_000L
        // v0.14: Alter 0 → Schlüssel 24 wird auf maxKey 23 begrenzt statt zu entfallen
        val g = M.group(listOf(pt(24.0, 1.0, end), pt(0.0, 9.0, end)), end, 24.0, 1.0)
        assertEquals(listOf(1.0), g[0])
        assertEquals(listOf(9.0), g[23])
    }

    @Test fun calcValuesHasLeftBorderPointCarriesValuesAndKeepsGaps() {
        val groups = listOf(listOf(5.0), listOf(2.0, 4.0), null, listOf(10.0), null)
        // Punkt 0 = erster Eintrag von Abschnitt 0, danach je Abschnitt; leer → letzter Wert
        assertArrayEquals(doubleArrayOf(5.0, 5.0, 3.0, 3.0, 10.0, 10.0), M.calcValues(groups, "avg"), eps)
        // sum/delta/diff beginnen bei 0 und übernehmen bei leeren Abschnitten den letzten Wert
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 2.0, 2.0, 0.0, 0.0), M.calcValues(groups, "delta"), eps)
        // ohne Daten am Anfang: Lücke (NaN) bis zum ersten Wert
        val v = M.calcValues(listOf(null, listOf(1.0)), "avg")
        assertTrue(v[0].isNaN() && v[1].isNaN()); assertEquals(1.0, v[2], eps)
        // unavailable (NaN) im Abschnitt zählt nicht; nur NaN → Lücke
        assertEquals(4.0, M.aggregate("avg", listOf(Double.NaN, 4.0)), eps)
        assertTrue(M.aggregate("max", listOf(Double.NaN)).isNaN())
    }

    @Test fun pointsPerHourFollowsGroupByAndBarLimit() {
        assertEquals(1.0 / 24, M.pointsPerHour(4.0, "date", false, 24.0, 1), eps)
        assertEquals(1.0, M.pointsPerHour(4.0, "hour", false, 24.0, 1), eps)
        assertEquals(0.5, M.pointsPerHour(0.0, "interval", false, 24.0, 1), eps)
        // 36 h × 1 × 5 = 180 Balken > 96 → 96 / (36 × 5)
        assertEquals(96.0 / 180, M.pointsPerHour(1.0, "interval", true, 36.0, 5), eps)
        assertEquals(4.0, M.pointsPerHour(1.0, "15min", false, 24.0, 1), eps)
        assertEquals(1.0 / 168, M.pointsPerHour(1.0, "week", false, 336.0, 1), eps)
        assertEquals("interval", M.checkGroupBy("week", 100.0))
        assertEquals("12h", M.checkGroupBy("12h", 36.0))
        assertEquals("interval", M.checkGroupBy("month", 24.0))
    }

    @Test fun endTimeRoundsUpForHourAndDate() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = 1_700_000_123_456L   // 2023-11-14T22:15:23Z
        assertEquals(now, M.endTime(now, "interval", tz))
        assertEquals(1_700_002_800_000L, M.endTime(now, "hour", tz))   // 23:00
        assertEquals(1_700_006_400_000L, M.endTime(now, "date", tz))   // 2023-11-15T00:00Z
        assertEquals(1_700_006_400_000L, M.endTime(now, "12h", tz))    // nach 12 Uhr → Mitternacht
        assertEquals(1_700_001_000_000L, M.endTime(now, "30min", tz))  // 22:30
        assertEquals(1_700_001_000_000L, M.endTime(now, "15min", tz))  // 22:15:23 → ceil((15+1)/15)·15 = 22:30
        assertEquals(1_700_438_400_000L, M.endTime(now, "week", tz))   // Dienstag → Montag 2023-11-20T00:00Z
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
        // v0.14: Breite / Anzahl Abschnitte, ein Punkt mehr als Abschnitte
        assertArrayEquals(doubleArrayOf(0.0, 250.0, 500.0), M.xCoords(3, 500.0, 0.0, 2.0), eps)
        assertArrayEquals(doubleArrayOf(5.0, 495.0), M.xCoords(2, 490.0, 5.0, 1.0), eps)
    }

    @Test fun lineSegmentsSplitAtGapsAndSmoothCubic() {
        val xs = doubleArrayOf(0.0, 10.0, 20.0, 30.0, 40.0); val ys = doubleArrayOf(0.0, 10.0, Double.NaN, 5.0, 5.0)
        val segs = M.lineSegments(xs, ys, 2, 0.9)
        assertEquals(2, segs.size)
        assertEquals(0.0, segs[0].firstX, eps); assertEquals(10.0, segs[0].lastX, eps)
        // Rand: Tangenten 0 → Kontrollpunkte waagerecht auf Drittel
        assertArrayEquals(doubleArrayOf(3.0, 10.0 / 3, 0.0, 20.0 / 3, 10.0, 10.0, 10.0), segs[0].cmds[1], eps)
        // Einzelpunkt-Abschnitt: moveTo + lineTo
        val single = M.lineSegments(doubleArrayOf(0.0, 10.0, 20.0), doubleArrayOf(Double.NaN, 4.0, Double.NaN), 2, 0.9)
        assertEquals(1, single.size); assertEquals(1.0, single[0].cmds[1][0], eps)
        // monoton steigend: harmonische Tangente, mit tension skaliert
        val m = M.monotoneTangent(0.0, 0.0, 10.0, 10.0, 20.0, 30.0)
        assertTrue(m > 1.0 && m < 2.0)
        // quadratic: M p0, L Mitte, Q(p1 → Mitte), Q(p2 → p2)
        val q = M.lineSegments(doubleArrayOf(0.0, 10.0, 20.0), doubleArrayOf(0.0, 10.0, 0.0), 1, 0.9)[0].cmds
        assertArrayEquals(doubleArrayOf(1.0, 5.0, 5.0), q[1], eps)
        assertArrayEquals(doubleArrayOf(2.0, 10.0, 10.0, 15.0, 5.0), q[2], eps)
        assertArrayEquals(doubleArrayOf(2.0, 20.0, 0.0, 20.0, 0.0), q[3], eps)
    }

    @Test fun baselineMovesToEdgesInsideMargins() {
        assertEquals(100.0, M.baselineY(null, 0.0, 10.0, 80.0, 5.0, false), eps)
        assertEquals(50.0, M.baselineY(5.0, 0.0, 10.0, 80.0, 5.0, false), eps)
        assertEquals(0.0, M.baselineY(20.0, 0.0, 10.0, 80.0, 5.0, false), eps)
        assertEquals(100.0, M.baselineY(-5.0, 0.0, 10.0, 80.0, 5.0, false), eps)
    }

    @Test fun relaxedStateMapLabels() {
        val map = listOf(JSONObject().put("value", 1000).put("label", "Danger").put("tolerance", 5),
            JSONObject().put("min", 0).put("max", 10).put("label", "Low"))
        assertEquals("Danger", M.relaxedLabel(map, 1003.0))
        assertEquals("Low", M.relaxedLabel(map, 9.9))
        assertNull(M.relaxedLabel(map, 10.0))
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

    @Test fun barsSplitGroupsPerEntity() {
        // 2 Gruppen, 2 Entitäten, bar_spacing 4, bar_spacing_group 4, Breite 490, Rand 5, Grundlinie unten (100)
        val b = M.bars(doubleArrayOf(10.0, 20.0), doubleArrayOf(1.0, 2.0), 1, 2, 4.0, 4.0, 490.0, 5.0, 100.0)
        val gw = (490.0 - 4.0) / 2; val bw = (gw - 4.0) / 2
        assertEquals(5.0 + bw + 4.0, b[0][0], eps)
        assertEquals(bw, b[0][2], eps)
        assertEquals(10.0, b[0][1], eps); assertEquals(90.0, b[0][3], eps)
        assertEquals(5.0 + gw + 4.0 + bw + 4.0, b[1][0], eps)
        // Grundlinie in der Mitte: Wert darunter wächst nach unten
        val d = M.bars(doubleArrayOf(70.0), doubleArrayOf(-1.0), 0, 1, -1.0, 4.0, 490.0, 5.0, 50.0)
        assertEquals(50.0, d[0][1], eps); assertEquals(20.0, d[0][3], eps); assertEquals(490.0, d[0][2], eps)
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
        // v0.14: y des Werts / Gesamthöhe (Höhe 80 + 4 × Rand 5)
        val g = M.gradient(th, 0.0, 10.0, false, 80.0, 5.0)
        assertEquals(10.0, g[0].second, eps); assertEquals(90.0, g[1].second, eps)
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
        val ex = M.extrema(h)!!
        assertNull(M.extrema(listOf(MiniGraphMath.Pt(1, Double.NaN))))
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
