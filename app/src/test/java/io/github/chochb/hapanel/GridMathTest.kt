package io.github.chochb.hapanel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GridMathTest {
    private fun cells(vararg items: Pair<Int, Int>?) =
        GridMath.place(12, items.toList()).cells.map { it?.let { c -> listOf(c.row, c.col, c.span, c.rows) } }

    @Test fun zweiHalbeKartenInEinerZeile() =
        assertEquals(listOf(listOf(0, 0, 6, 1), listOf(0, 6, 6, 1)), cells(6 to 0, 6 to 0))

    @Test fun umbruchWennZeileVoll() =
        assertEquals(listOf(listOf(0, 0, 8, 1), listOf(1, 0, 6, 1)), cells(8 to 0, 6 to 0))

    @Test fun ausgeblendeteKarteBelegtNichts() {
        val c = cells(6 to 0, null, 6 to 0)
        assertNull(c[1])
        assertEquals(listOf(0, 6, 6, 1), c[2])
    }

    @Test fun mehrzeiligeKarteBlockiertDarunter() {
        // 6×2 links, 6×1 rechts, dann 12×1 erst unter beiden
        val c = cells(6 to 2, 6 to 1, 12 to 1)
        assertEquals(listOf(0, 6, 6, 1), c[1])
        assertEquals(listOf(2, 0, 12, 1), c[2])
    }

    @Test fun ohneDenseKeineLueckeFuellen() {
        // 8, dann 6 (Umbruch), dann 4 geht nicht zurück in Zeile 0
        val c = cells(8 to 0, 6 to 0, 4 to 0)
        assertEquals(listOf(1, 6, 4, 1), c[2])
    }

    @Test fun spanwBegrenzt() = assertEquals(listOf(listOf(0, 0, 12, 1)), cells(20 to 0))

    @Test fun zeilenAnzahl() = assertEquals(3, GridMath.place(12, listOf(12 to 2, 12 to 1)).rowCount)

    @Test fun spurhoeheEinzeilig() =
        assertArrayEquals(intArrayOf(100, 50), GridMath.trackSizes(2, 8, listOf(Triple(0, 1, 80), Triple(0, 1, 100), Triple(1, 1, 50))))

    @Test fun mehrzeiligeKarteVergroessertSpurenOhneEigeneKarte() {
        // Karte über 2 Spuren mit 200 px, Spur 0 hat 50 px eigene Karte, Spur 1 keine: Rest geht auf Spur 1
        val t = GridMath.trackSizes(2, 8, listOf(Triple(0, 2, 200), Triple(0, 1, 50)))
        assertEquals(200, t[0] + t[1] + 8)
        assertEquals(50, t[0])
    }

    @Test fun mehrzeiligeKarteKleinerAlsSpurenAendertNichts() =
        assertArrayEquals(intArrayOf(100, 100), GridMath.trackSizes(2, 8, listOf(Triple(0, 2, 50), Triple(0, 1, 100), Triple(1, 1, 100))))

    // ab 3.3.5b3: hui-masonry-view
    @Test fun masonrySpaltenNachBreite() {
        assertEquals(1, GridMath.masonryColumns(480, 5))
        assertEquals(2, GridMath.masonryColumns(600, 5))
        assertEquals(4, GridMath.masonryColumns(1280, 5))
        assertEquals(2, GridMath.masonryColumns(1280, 2))
        assertEquals(1, GridMath.masonryColumns(1280, 0))
    }

    @Test fun masonryErsteSpalteUnterFuenfDannNiedrigste() =
        // 3 → Spalte 0 (0 < 5); 4 → Spalte 0 (3 < 5); 2 → Spalte 1 (0 = 7 ≥ 5, 1 leer); 6 → Spalte 1 (2 < 5); 1 → 0 (7 < 8)
        assertArrayEquals(intArrayOf(0, 0, 1, 1, 0), GridMath.masonryAssign(2, listOf(3, 4, 2, 6, 1)))

    @Test fun masonryAusgeblendetZaehltNull() =
        assertArrayEquals(intArrayOf(0, 0, 0), GridMath.masonryAssign(2, listOf(null, 4, null)))
}
