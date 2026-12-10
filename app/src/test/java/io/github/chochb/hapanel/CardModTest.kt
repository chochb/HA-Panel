package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** HP-126: eigenes card_mod einer Karte wirkt wie Theme-Stile auf die Kartenfläche. */
class CardModTest {
    @Test fun opacityPercent() {
        assertEquals(0.5f, CardMod.opacity("50%")!!, 0.001f)
        assertEquals(0.3f, CardMod.opacity(" 0.3 ")!!, 0.001f)
        assertNull(CardMod.opacity("x"))
    }

    @Test fun ownCardModInBuild() {
        val card = JSONObject("""{"type":"entities","card_mod":{"style":"ha-card { border: 2px solid red; box-shadow: none; border-radius: 4px }"}}""")
        val css = CardMod.static(card)!!.css
        val r = ThemeCss.build("card-mod-card-test-none", ThemeCss.cardHost(card), listOf("ha-card"), css) {
            listOf(ThemeCss.prop("ha-card", "border"), ThemeCss.prop("ha-card", "box-shadow"), ThemeCss.prop("ha-card", "border-radius"))
        }
        assertEquals(listOf("2px solid red", "none", "4px"), r)
        // ohne card_mod: nichts gesetzt
        assertNull(ThemeCss.build("card-mod-card-test-none", ThemeCss.cardHost(card), listOf("ha-card"), null) { ThemeCss.prop("ha-card", "border") })
    }

    @Test fun plainTextIsHaCard() {
        val card = JSONObject("""{"type":"tile","card_mod":{"style":"--ha-card-background: #112233; border: none"}}""")
        val s = CardMod.static(card)!!
        assertEquals(true, s.noBorder)
        val r = ThemeCss.build("card-mod-card-test-none", ThemeCss.cardHost(card), listOf("ha-card"), s.css) { ThemeCss.prop("ha-card", "border") }
        assertEquals("none", r)
    }
}
