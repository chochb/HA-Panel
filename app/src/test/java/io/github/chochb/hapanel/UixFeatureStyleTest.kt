package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HA-Panel#83: Stile der Kachelfunktionen über verschachtelte UIX/card_mod-Pfade; #82: uix-forge. */
class UixFeatureStyleTest {
    private val style = JSONObject("""
        {".": "ha-card { background: red }",
         "hui-card-features $": {"hui-card-feature $": {
           "hui-cover-open-close-card-feature $": {"ha-control-button $":
             ".button { --control-button-background-color: black !important; --control-button-background-opacity: 0.8 !important; --control-button-icon-color: white !important; }\n.button:disabled { --control-button-icon-color: rgba(255, 255, 255, 0.4) !important; --control-button-background-opacity: 0.6 !important; }"},
           "hui-cover-tilt-favorite-card-feature $": "ha-control-select { --control-select-background: black !important; --control-select-background-opacity: 0.8 !important; color: white !important; }",
           "spook-action-buttons-feature $": ".buttons button { background: rgba(0, 0, 0, 0.8) !important; color: white !important; }\n.buttons button > * { color: inherit !important; }\n.buttons button::before { opacity: 0 !important; }"
         }},
         "ha-markdown $": "h1 { color: red }"}
    """)

    private fun styleOf(): CardMod.Style = CardMod.static(JSONObject().put("type", "tile").put("card_mod", JSONObject().put("style", style)))!!

    @Test fun featureTypes() {
        assertEquals("cover-open-close", CardMod.featureType("hui-cover-open-close-card-feature"))
        assertEquals("custom:spook-action-buttons-feature", CardMod.featureType("spook-action-buttons-feature"))
        assertNull(CardMod.featureType("hui-card-feature"))
        assertNull(CardMod.featureType("ha-markdown"))
    }

    @Test fun coverButtons() {
        val v = styleOf().feature("cover-open-close")
        assertEquals("black", v["control-button-background-color"])
        assertEquals("0.8", v["control-button-background-opacity"])
        assertEquals("white", v["control-button-icon-color"])
        assertEquals("rgba(255, 255, 255, 0.4)", v["hp-disabled-control-button-icon-color"])
        assertEquals("0.6", v["hp-disabled-control-button-background-opacity"])
        // Kartenfläche bleibt wie bisher
        assertEquals(Theme.parse("red"), styleOf().background)
    }

    @Test fun tiltSelect() {
        val v = styleOf().feature("cover-tilt-favorite")
        assertEquals("black", v["control-select-background"])
        assertEquals("0.8", v["control-select-background-opacity"])
        assertEquals("white", v["hp-control-select-color"])
        assertTrue(v.keys.none { it.startsWith("control-button") })
    }

    @Test fun spookButtons() {
        val v = styleOf().feature("custom:spook-action-buttons-feature")
        assertEquals("rgba(0, 0, 0, 0.8)", v["control-button-background-color"])
        assertEquals(0.8f, v["control-button-background-opacity"]!!.toFloat(), 0.01f)
        assertEquals("white", v["control-button-icon-color"])
    }

    @Test fun cssAlpha() {
        assertEquals(0.8f, CardMod.cssAlpha("rgba(0, 0, 0, 0.8)"), 0.001f)
        assertEquals(0.5f, CardMod.cssAlpha("rgb(0 0 0 / 50%)"), 0.001f)
        assertEquals(1f, CardMod.cssAlpha("black"), 0.001f)
        assertEquals(0f, CardMod.cssAlpha("transparent"), 0.001f)
        assertEquals(0x80 / 255f, CardMod.cssAlpha("#00000080"), 0.001f)
    }

    @Test fun otherFeaturesAndPathsUntouched() {
        assertTrue(styleOf().feature("light-brightness").isEmpty())
        assertTrue(!styleOf().css.contains("h1"))
    }

    @Test fun featureCssKeepsJinjaForRendering() {
        val st = JSONObject("""{"hui-card-features $": {"hui-card-feature $": {"hui-cover-open-close-card-feature $": {"ha-control-button $": "{% if not is_state(config.entity, 'closed') %}.button { --control-button-icon-color: white }{% endif %}"}}}}""")
        val card = JSONObject().put("type", "tile").put("card_mod", JSONObject().put("style", st))
        assertTrue(CardMod.hasTemplate(card))
        // gerendert (offen): Regel wirkt; geschlossen: leer → keine Variablen
        val open = CardMod.Style(CardMod.raw(card)!!.replace("{% if not is_state(config.entity, 'closed') %}", "").replace("{% endif %}", ""))
        assertEquals("white", open.feature("cover-open-close")["control-button-icon-color"])
        val closed = CardMod.Style(CardMod.raw(card)!!.replace(Regex("\\{% if.*?%}.*\\{% endif %}", RegexOption.DOT_MATCHES_ALL), ""))
        assertTrue(closed.feature("cover-open-close").isEmpty())
    }

    // ------------------------------------------------------------ uix-forge (#82)

    private val foundries = JSONObject("""
        {"dynamic_tile_card_cover": {"forge": {"mold": "card"}, "element": {"type": "tile", "entity": "{{ config.entity }}",
           "uix": {"style": {".": "ha-card { color: red }"}}}},
         "global_card": {"element": {"color": "blue"}}}
    """)

    @Test fun forgeResolvesFoundryOverElementBase() {
        val card = JSONObject("""{"type": "custom:uix-forge", "forge": {"mold": "card"}, "foundry": "dynamic_tile_card_cover",
            "element_base": {"type": "tile", "entity": "cover.x", "vertical": false, "features": [{"type": "cover-open-close"}], "features_position": "inline"},
            "entity": "cover.x"}""")
        val el = UixForgeCard.resolve(card, foundries)!!
        assertEquals("tile", el.getString("type"))
        assertEquals("{{ config.entity }}", el.getString("entity"))  // rendert HA mit config = Forge-Karte
        assertEquals("inline", el.getString("features_position"))
        assertEquals("cover-open-close", el.getJSONArray("features").getJSONObject(0).getString("type"))
        assertEquals("blue", el.getString("color"))  // global_card
        assertTrue(el.has("uix"))
        assertEquals(listOf(listOf<Any>("entity")), UixForgeCard.templatePaths(el))
    }

    @Test fun forgeMergeListsReplaceAndLocalWins() {
        val m = UixForgeCard.merge(JSONObject("""{"a": {"x": 1, "y": 2}, "l": [1, 2]}"""), JSONObject("""{"a": {"y": 3}, "l": [9]}""")) as JSONObject
        assertEquals(1, m.getJSONObject("a").getInt("x")); assertEquals(3, m.getJSONObject("a").getInt("y"))
        assertEquals(1, m.getJSONArray("l").length())
    }

    @Test fun forgeMissingFoundryFails() {
        val card = JSONObject("""{"type": "custom:uix-forge", "foundry": "nope", "element_base": {"type": "tile", "entity": "cover.x"}}""")
        try { UixForgeCard.resolve(card, JSONObject()); throw AssertionError("expected error") } catch (e: IllegalStateException) { }
        val el = UixForgeCard.resolve(JSONObject(card.toString()).apply { remove("foundry") }, null)!!
        assertEquals("cover.x", el.getString("entity"))
    }
}
