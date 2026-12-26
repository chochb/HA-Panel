package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Maße wie hui-button-card: Padding 4 % Breite, Symbol 40 % Breite, bei fester Höhe ≤ 80 %. */
class ButtonCardSizeTest {
    @Test fun autoHeightIconIs40PercentOfWidth() {
        val m = ButtonCard.metrics(200, null, null, null)
        assertEquals(8, m.pad); assertEquals(80, m.icon)
    }

    @Test fun iconHeightCappedByWidth() {
        assertEquals(40, ButtonCard.metrics(200, null, 40, null).icon)
        assertEquals(80, ButtonCard.metrics(200, null, 120, null).icon)
    }

    @Test fun fixedHeightCapsIconAt80Percent() {
        // 2 Zeilen = 120 px, Breite 400: 40 % = 160, Innenhöhe 120 − 2·16 = 88 → 80 % = 70 (Text verkleinert nicht, wie HA)
        assertEquals(70, ButtonCard.metrics(400, 120, null, null).icon)
    }

    @Test fun cardModIconSizeWins() = assertEquals(24, ButtonCard.metrics(400, null, null, 24).icon)

    @Test fun gridOptionsLikeHa() {
        val withName = ButtonCard.defaultSize(JSONObject("""{"type":"button"}"""))
        assertEquals(6, withName.cols); assertEquals(2, withName.rows)
        val iconOnly = ButtonCard.defaultSize(JSONObject("""{"type":"button","show_name":false}"""))
        assertEquals(3, iconOnly.cols); assertEquals(1, iconOnly.rows)
        assertEquals(2, ButtonCard.minSize(JSONObject("""{"type":"button"}""")).rows)
    }
}
