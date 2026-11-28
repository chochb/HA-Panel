package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    private val dp = 2f

    @Test fun tippen() = assertEquals("tap1", Gestures.classify(1, 120, 3f, 2f, dp))
    @Test fun langDruecken() = assertEquals("long1", Gestures.classify(1, 800, 4f, 0f, dp))
    @Test fun zwischenTippenUndLangKeineGeste() = assertNull(Gestures.classify(1, 520, 0f, 0f, dp))
    @Test fun wischenRechtsZweiFinger() = assertEquals("right2", Gestures.classify(2, 300, 300f, 20f, dp))
    @Test fun wischenRunter() = assertEquals("down1", Gestures.classify(1, 250, 10f, 200f, dp))
    @Test fun schraegKeineGeste() = assertNull(Gestures.classify(1, 250, 150f, 120f, dp))
    @Test fun zuLangsamKeineGeste() = assertNull(Gestures.classify(1, 1500, 300f, 0f, dp))
    @Test fun zuKurzKeineGeste() = assertNull(Gestures.classify(1, 200, 80f, 0f, dp))
    @Test fun vierFingerZaehlenAlsDrei() = assertEquals("up3", Gestures.classify(4, 200, 0f, -300f, dp))

    @Test fun beschriftung() = assertEquals("5× Tippen + Wischen ↓", Gestures.label(listOf("tap1", "tap1", "tap1", "tap1", "tap1", "down1")))
    @Test fun beschriftungFinger() = assertEquals("Wischen → (2 Finger)", Gestures.label(listOf("right2")))

    @Test fun wischEreignis() {
        assertEquals("right_2", Gestures.swipeEvent("right2"))
        assertNull(Gestures.swipeEvent("right1"))
        assertNull(Gestures.swipeEvent("tap2"))
    }

    @Test fun treffer() {
        val c = Gestures.DEFAULTS
        assertEquals("restart", Gestures.match(listOf("tap1", "tap1", "tap1", "tap1", "tap1", "down1"), c)?.action)
        assertNull(Gestures.match(listOf("tap1", "tap1", "tap1", "tap1", "down1"), c))
    }

    @Test fun anfang() {
        val c = Gestures.DEFAULTS
        assertTrue(Gestures.isPrefix(listOf("tap1", "tap1", "tap1"), c))
        assertFalse(Gestures.isPrefix(listOf("tap1", "down1"), c))
        assertFalse(Gestures.isPrefix(c[0].seq, c))
    }

    @Test fun speicherformat() {
        val c = Gestures.Combo("Radio", listOf("tap2", "right2"), "ha")
        assertEquals(c, Gestures.Combo.of(c.json()))
        assertNull(Gestures.Combo.of(org.json.JSONObject().put("name", "x")))
    }

    @Test fun wischTypen() = assertEquals(12, Gestures.SWIPE_TYPES.size)

    @Test fun vomRand() {
        assertEquals("fromleft1", Gestures.classify(1, 250, 300f, 10f, dp, "left"))
        assertEquals("right1", Gestures.classify(1, 250, 300f, 10f, dp, "right"))
        assertEquals("fromtop1", Gestures.classify(1, 250, 0f, 300f, dp, "top"))
        assertEquals("right2", Gestures.classify(2, 250, 300f, 0f, dp, "left"))
        assertEquals("from_left", Gestures.swipeEvent("fromleft1"))
        assertEquals("Vom oberen Rand", Gestures.label(listOf("fromtop1")))
    }

    @Test fun tippEreignisse() {
        assertNull(Gestures.tapEvent(listOf("tap1")))
        assertEquals("double_1", Gestures.tapEvent(listOf("tap1", "tap1")))
        assertEquals("triple_1", Gestures.tapEvent(listOf("tap1", "tap1", "tap1")))
        assertNull(Gestures.tapEvent(listOf("tap1", "tap1", "tap1", "tap1")))
        assertEquals("tap_2", Gestures.tapEvent(listOf("tap2")))
        assertEquals("long_1", Gestures.tapEvent(listOf("long1")))
        assertNull(Gestures.tapEvent(listOf("tap1", "down1")))
        assertTrue(Gestures.tapEvent(listOf("double2".let { "tap2" }, "tap2")) in Gestures.TAP_TYPES)
    }
}
