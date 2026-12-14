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

    /** #25 (3.0b9): `ha-tile-info$` wird nach dem Rendern zu Variablen an ha-card (Jinja mit Klammern bleibt heil). */
    @Test fun tileInfoShadowPart() {
        val card = JSONObject("""{"type":"tile","card_mod":{"style":{".":"ha-card { border: none }","ha-tile-info$":".primary { color: {{ 'red' }}; font-size: 18px } .secondary { color: gray }"}}}""")
        val raw = CardMod.raw(card)!!
        assertEquals(true, CardMod.hasTemplate(card))
        // Ergebnis von HA: Jinja ersetzt
        val s = CardMod.Style(raw.replace("{{ 'red' }}", "red"), ThemeCss.cardHost(card))
        assertEquals("red", s.vars["tile-info-primary-color"])
        assertEquals("18px", s.vars["ha-tile-info-primary-font-size"])
        assertEquals("gray", s.vars["tile-info-secondary-color"])
        assertEquals(true, s.noBorder)
    }

    @Test fun tileInfoOnlyAndPlainMain() {
        assertEquals("ha-card { --tile-info-primary-color: blue; }", CardMod.expand("/*ha-tile-info$*/ .primary { color: blue }"))
        assertEquals("ha-card { border: none }", CardMod.expand("border: none"))
        assertEquals("", CardMod.tileInfo(".icon { color: red }"))
    }

    /** Int#45: `uix:` (UIX, Nachfolger von card-mod) wird zu `card_mod`, auch verschachtelt; `uix` geht vor. */
    @Test fun uixKeyBecomesCardMod() {
        val cfg = JSONObject("""{"views":[{"cards":[{"type":"tile","uix":{"style":"ha-card { border: none }"}},
            {"type":"entities","card_mod":{"style":"a"},"uix":{"style":"b"},"entities":[{"entity":"x","uix":{"style":"c"}}]}],
            "badges":[{"type":"entity","card_mod":{"style":"d"}}]}]}""")
        CardMod.normalizeUix(cfg)
        val cards = cfg.getJSONArray("views").getJSONObject(0).getJSONArray("cards")
        assertEquals("ha-card { border: none }", CardMod.raw(cards.getJSONObject(0)))
        assertEquals("b", CardMod.raw(cards.getJSONObject(1)))
        assertEquals(false, cards.getJSONObject(1).has("uix"))
        assertEquals("c", CardMod.raw(cards.getJSONObject(1).getJSONArray("entities").getJSONObject(0)))
        assertEquals("d", CardMod.raw(cfg.getJSONArray("views").getJSONObject(0).getJSONArray("badges").getJSONObject(0)))
    }
}
