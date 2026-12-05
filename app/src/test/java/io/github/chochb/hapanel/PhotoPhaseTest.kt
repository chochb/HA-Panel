package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoPhaseTest {
    @Test fun phaseFromFolderOrFileName() {
        assertEquals("night", PhotoPhase.of("ms:media-source://media_source/local/Schoner/Nacht/IMG_1.jpg"))
        assertEquals("dusk", PhotoPhase.of("media-source://media_source/local/Urlaub/see_abend.jpg"))
        assertEquals("dawn", PhotoPhase.of("media-source://media_source/local/Sonnenaufgang%20Alpen/a.jpg"))
        assertEquals("day", PhotoPhase.of("https://example.com/cams/day/latest.jpg?x=night"))
        // Dateiname vor Ordner
        assertEquals("night", PhotoPhase.of("media-source://media_source/local/Tag/stadt-night.jpg"))
        assertEquals(null, PhotoPhase.of("media-source://media_source/local/Schoner/IMG_2041.jpg"))
        // „Tagung“, „Morgenland“ sind keine Tageszeit
        assertEquals(null, PhotoPhase.of("media-source://media_source/local/Tagung/Morgenland.jpg"))
    }

    @Test fun candidatesFallBack() {
        val items = listOf("a/nacht/1.jpg", "a/tag/2.jpg", "a/3.jpg", "a/nacht/4.jpg")
        assertEquals(listOf(0, 3), PhotoPhase.candidates(items, "night"))
        assertEquals(listOf(1), PhotoPhase.candidates(items, "day"))
        assertEquals(listOf(2), PhotoPhase.candidates(items, "dusk"))
        val tagged = listOf("a/nacht/1.jpg", "a/tag/2.jpg")
        assertEquals(listOf(1), PhotoPhase.candidates(tagged, "dawn"))
        assertEquals(listOf(0, 1), PhotoPhase.candidates(listOf("a/nacht/1.jpg", "a/nacht/2.jpg"), "day"))
        assertEquals(3, PhotoPhase.next(items, "night", 1))
        assertEquals(0, PhotoPhase.next(items, "night", 4))
    }
}
