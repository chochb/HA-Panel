package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** ab 3.2.1b5: Ausgaben von Card Style Studio 1.0 (generateCss, wörtlich) werden gelesen. */
class CardStyleStudioTest {
    private fun card(type: String, css: String) = JSONObject().put("type", type).put("entity", "sensor.x").put("card_mod", JSONObject().put("style", css))

    @Test fun iconColorEntityCard() {
        val c = card("entity", "ha-state-icon {\n  color: #e53935 !important;\n}")
        val st = CardMod.iconStyleOf(CardMod.static(c)!!.css, ThemeCss.cardHost(c))
        assertEquals(0xFFE53935.toInt(), st!!.color)
    }

    @Test fun iconSizeTile() {
        val c = card("tile", "ha-tile-icon {\n  --tile-icon-size: 60px;\n  --mdc-icon-size: 40px;\n}")
        val st = CardMod.iconStyleOf(CardMod.static(c)!!.css, ThemeCss.cardHost(c))!!
        assertEquals("40px", st.size)
        assertEquals("60px", st.box)
    }

    @Test fun iconSizeInheritedFromCard() {
        val c = card("entity", "ha-card {\n  --mdc-icon-size: 40px;\n  --ha-icon-size: 40px;\n}")
        assertEquals("40px", CardMod.iconStyleOf(CardMod.static(c)!!.css, ThemeCss.cardHost(c))!!.size)
    }

    @Test fun tileAccent() {
        val c = card("tile", "ha-card {\n  --accent-color: #fb8c00;\n  --tile-color: #fb8c00 !important;\n  --state-icon-color: #fb8c00;\n}")
        assertEquals(0xFFFB8C00.toInt(), CardMod.static(c)!!.varColor("tile-color"))
    }

    @Test fun gaugeColor() {
        val c = card("gauge", "ha-card {\n  --accent-color: #8e24aa;\n}\n\nha-gauge {\n  --gauge-color: #8e24aa !important;\n}")
        val s = CardMod.static(c)!!
        assertEquals(0xFF8E24AA.toInt(), s.color(s.sub("ha-gauge").vars["gauge-color"]))
    }

    @Test fun headingContainer() {
        val css = ".container {\n  justify-content: center !important;\n  --ha-heading-card-title-font-size: 28px;\n  --ha-heading-card-title-color: #e53935;\n}\n\n" +
            ".content p,\n.content .heading {\n  font-family: serif;\n}\n\n.content ha-icon {\n  --mdc-icon-size: 36px;\n  color: #43a047 !important;\n}"
        val c = JSONObject().put("type", "heading").put("heading", "x").put("card_mod", JSONObject().put("style", css))
        val s = CardMod.static(c)!!
        val cont = s.sub("container")
        assertEquals("center", cont.props["justify-content"])
        assertEquals("28px", cont.vars["ha-heading-card-title-font-size"])
        val ic = s.sub("ha-icon", ThemeCss.Host("div", setOf("content")))
        assertEquals("36px", ic.vars["mdc-icon-size"])
        assertNotNull(ic.props["color"])
    }
}
