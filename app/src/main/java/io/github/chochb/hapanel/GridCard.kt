package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Raster (grid). */
object GridCard : CardType {
    override val types = setOf("grid")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "grid" to """
            {
              "keys": [
                "columns",
                "cards",
                "square"
              ]
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? = gridCard(card, p)

    private fun gridCard(card: JSONObject, p: Panel): View? {
        val n = card.optInt("columns", 3).coerceIn(1, 12)
        val g = SectionGrid(p.act, n)
        val cards = card.optJSONArray("cards") ?: return null
        // HA hui-grid-card: square (Standard true) = jede Zelle so hoch wie breit
        val square = card.optBoolean("square", true)
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            Cards.create(c, p)?.let { v ->
                g.addView(if (square) SquareFrame(p.act).apply { addView(v, android.widget.FrameLayout.LayoutParams(MATCH, MATCH)) } else v, SectionGrid.LP(1, 0))
            }
        }
        return if (g.childCount == 0) null else g
    }
}

/** Zelle mit Höhe = Breite (grid square). */
class SquareFrame(ctx: android.content.Context) : android.widget.FrameLayout(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        val size = MeasureSpec.getSize(w)
        val spec = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
        super.onMeasure(spec, spec)
    }
}
