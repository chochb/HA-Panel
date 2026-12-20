package io.github.chochb.hapanel

import android.view.View
import org.json.JSONObject

/**
 * m3-group-card (src/m3-group-card.ts): eine gemeinsame Fläche (Radius card, Innenabstand 12) um beliebige Karten,
 * Abstand gap (8). Verschachtelte M3-Karten verlieren ihren eigenen Rahmen (--m3-group-*), andere behalten ihn.
 * 2.20 (#173): columns 1..6 (shared/group-columns.ts) legt die Karten als Raster nebeneinander, gleich breite Spalten.
 */
object M3GroupCard : CardType {
    override val types = setOf("custom:m3-group-card")
    override val specs = mapOf("custom:m3-group-card" to """{"keys": ["card_background", "card_version", "cards", "columns", "corners", "detail_mode", "gap", "glass_background", "radius"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val gap = card.optInt("gap", 8)
        val f = M3Frame(p, card, M3.R_CARD, gap, 12)
        val cols = columns(card.opt("columns"))
        M3.groupDepth++
        try {
            val views = M3.objs(card.optJSONArray("cards")).mapNotNull { Cards.create(it, p) }
            if (cols <= 1) views.forEach { f.add(it) }
            else for (chunk in views.chunked(cols)) {
                val row = android.widget.LinearLayout(p.act).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
                for (i in 0 until cols) {
                    val lp = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    if (i > 0) lp.marginStart = p.act.dpi(gap)
                    row.addView(chunk.getOrNull(i) ?: View(p.act), lp)
                }
                f.add(row)
            }
        } finally { M3.groupDepth-- }
        return f
    }

    /** groupColumns: ganze Zahl 1..6, sonst 1. */
    fun columns(v: Any?): Int {
        val n = when (v) { is Number -> v.toDouble(); is String -> v.trim().toDoubleOrNull(); else -> null } ?: return 1
        if (n.isNaN() || n.isInfinite()) return 1
        val i = kotlin.math.floor(n).toInt()
        return if (i >= 1) minOf(i, 6) else 1
    }
}
