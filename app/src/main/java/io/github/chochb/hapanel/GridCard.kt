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
                "cards"
              ]
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? = gridCard(card, p)

    private fun gridCard(card: JSONObject, p: Panel): View? {
        val n = card.optInt("columns", 3).coerceIn(1, 12)
        val g = SectionGrid(p.act, n)
        val cards = card.optJSONArray("cards") ?: return null
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            Cards.create(c, p)?.let { g.addView(it, SectionGrid.LP(1, 0)) }
        }
        return if (g.childCount == 0) null else g
    }
}
