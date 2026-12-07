package io.github.chochb.hapanel

import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-popup-card (src/m3-popup-card.ts): unsichtbar auf dem Dashboard; öffnet bei Navigation auf seinen Hash ein Blatt
 * (Telefon unten, Tablet mittig, Höhe nach Inhalt) mit Karten auf 12 Spalten. Nativ über die Pop-up-Mechanik
 * (Bubble.popups, Hash-Navigation, Zurück schließt) mit Griff, Titel, Schließen.
 */
object M3PopupCard : CardType {
    override val types = setOf("custom:m3-popup-card")
    override val specs = mapOf("custom:m3-popup-card" to """{"keys": ["animation", "card_background", "card_version", "cards", "glass_background", "hash", "height", "icon", "mobile_height", "mobile_width", "return_to_origin", "secondary_text_color", "text_color", "title", "width"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val raw = M3.str(card, "hash") ?: return null
        val hash = if (raw.startsWith("#")) raw else "#$raw"
        val cfg = JSONObject().put("type", "custom:bubble-card").put("card_type", "pop-up").put("hash", hash)
            .put("name", M3.str(card, "title") ?: "").put("popup_mode", "adaptive-dialog").put("popup_style", "classic")
            .put("show_previous_button", false).put("cards", card.optJSONArray("cards") ?: JSONArray())
            .put("close_by_clicking_outside", true).put("_m3_sheet", true).put("m3_glass", M3.bool(card, "glass_background", true))
        M3.str(card, "icon")?.let { cfg.put("icon", it) } ?: cfg.put("show_icon", false)
        if (card.optString("animation") == "off") cfg.put("animation", false)
        M3.str(card, "width")?.let { cfg.put("width_desktop", it) }
        M3.str(card, "mobile_width")?.let { cfg.put("m3_mobile_width", it) }
        M3.color(card.opt("card_background"))?.let { cfg.put("bg_color", String.format("#%08X", it)) }
        if (M3.bool(card, "return_to_origin", false)) cfg.put("return_to_origin", true)
        Bubble.popups[hash] = cfg
        return null
    }
}
