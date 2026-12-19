package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

/** ab 3.3.6rc2 (HP-152): Wortuhr – leuchtende Wörter. */
class SaverClockTest {
    private val de = listOf("ESKISTAFÜNF", "ZEHNZWANZIG", "DREIVIERTEL", "VORFUNKNACH", "HALBAELFÜNF",
        "EINSXAMZWEI", "DREIPMJVIER", "SECHSNLACHT", "SIEBENZWÖLF", "ZEHNEUNKUHR")
    private val en = listOf("ITLISASAMPM", "ACQUARTERDC", "TWENTYFIVEX", "HALFSTENFTO", "PASTERUNINE",
        "ONESIXTHREE", "FOURFIVETWO", "EIGHTELEVEN", "SEVENTWELVE", "TENSEOCLOCK")

    private fun read(h: Int, m: Int, isDe: Boolean): String {
        val g = if (isDe) de else en
        val lit = SaverClock.wordCells(h, m, isDe)
        return g.indices.flatMap { r -> g[r].indices.filter { (r to it) in lit }.map { g[r][it] } }.joinToString("")
    }

    @Test fun german() {
        assertEquals("ESISTEINUHR", read(13, 0, true))
        assertEquals("ESISTVIERTELNACHZEHN", read(10, 17, true))
        assertEquals("ESISTFÜNFVORHALBELF", read(10, 25, true))
        assertEquals("ESISTHALBZWÖLF", read(23, 30, true))
        assertEquals("ESISTZWANZIGVORZWÖLF", read(11, 40, true))
    }

    @Test fun english() {
        assertEquals("ITISTWELVEOCLOCK", read(0, 2, false))
        assertEquals("ITISAQUARTERPASTTEN", read(10, 15, false))
        assertEquals("ITISTWENTYFIVETOELEVEN", read(10, 35, false))
    }
}
