package io.github.chochb.hapanel

import android.view.View
import org.json.JSONObject

/**
 * m3-group-card (src/m3-group-card.ts): eine gemeinsame Fläche (Radius card, Innenabstand 12) um beliebige Karten,
 * Abstand gap (8). Verschachtelte M3-Karten verlieren ihren eigenen Rahmen (--m3-group-*), andere behalten ihn.
 */
object M3GroupCard : CardType {
    override val types = setOf("custom:m3-group-card")
    override val specs = mapOf("custom:m3-group-card" to """{"keys": ["card_background", "card_version", "cards", "corners", "detail_mode", "gap", "glass_background", "radius"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val f = M3Frame(p, card, M3.R_CARD, card.optInt("gap", 8), 12)
        M3.groupDepth++
        try {
            for (c in M3.objs(card.optJSONArray("cards"))) Cards.create(c, p)?.let { f.add(it) }
        } finally { M3.groupDepth-- }
        return f
    }
}
