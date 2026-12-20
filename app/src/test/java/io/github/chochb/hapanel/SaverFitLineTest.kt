package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaverFitLineTest {
    /** 10 px je Zeichen */
    private fun w(s: String) = s.length * 10f
    private val parts = listOf("2,1 °C", "92 %", "Bewölkt")

    @Test fun fitsOnOneLine() {
        val (k, lines) = SaverFitLine.wrap(parts, 300f, ::w)
        assertEquals(1f, k)
        assertEquals(listOf("2,1 °C · 92 % · Bewölkt"), lines)
    }

    @Test fun breaksOnlyAtSeparators() {
        val (k, lines) = SaverFitLine.wrap(parts, 150f, ::w)
        assertEquals(1f, k)
        assertEquals(listOf("2,1 °C · 92 % ·", "Bewölkt"), lines)
    }

    @Test fun eachValueOnItsOwnLine() {
        val (k, lines) = SaverFitLine.wrap(parts, 80f, ::w)
        assertEquals(1f, k)
        assertEquals(listOf("2,1 °C ·", "92 % ·", "Bewölkt"), lines)
    }

    @Test fun tooNarrowShrinksInsteadOfSplittingAWord() {
        // X1 mit großer Schrift: „Bewölkt“ (70 px) passt nicht in 40 px → kleiner, kein Umbruch im Wort
        val (k, lines) = SaverFitLine.wrap(parts, 40f, ::w)
        assertTrue(k < 1f)
        assertTrue(lines.all { w(it) * k <= 40f })
        assertEquals(listOf("2,1 °C ·", "92 % ·", "Bewölkt"), lines)
    }

    @Test fun emptyStaysEmpty() {
        assertEquals(1f to listOf(""), SaverFitLine.wrap(emptyList(), 100f, ::w))
    }
}
