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

/** Baut native Views aus Lovelace-Kartenkonfigurationen über die [CardRegistry]. Unbekannte Karten: null (gezählt). */
object Cards {
    fun lp(card: JSONObject): SectionGrid.LP {
        val def = CardRegistry.of(card.optString("type"))?.defaultSize(card) ?: SectionGrid.LP(12, 0)
        val go = card.optJSONObject("grid_options")
        val cols = when (val c = go?.opt("columns")) { is Number -> c.toInt(); "full" -> 12; else -> def.cols }
        val rows0 = when (val r = go?.opt("rows")) { is Number -> r.toInt(); "auto" -> 0; else -> def.rows }
        // wie HA: Zahlenwerte auf min_rows/min_columns der Karte anheben, „auto“ (0) bleibt
        val min = CardRegistry.of(card.optString("type"))?.minSize(card)
        val rows = if (rows0 > 0 && min != null) maxOf(rows0, min.rows) else rows0
        return SectionGrid.LP(if (min != null) maxOf(cols, min.cols).coerceAtMost(12) else cols, rows)
    }

    fun create(card: JSONObject, p: Panel): View? {
        val type = card.optString("type")
        val t = CardRegistry.of(type)
        if (t == null) {
            p.unsupported++
            Log.i(HaClient.TAG, "Karte nicht unterstuetzt: $type")
            return null
        }
        // card-mod-Stile des Themes (card-mod-card) für diese Karte: Variablen und Fläche
        val v = ThemeCss.build("card-mod-card", ThemeCss.cardHost(card),
            listOf("ha-card", "ha-card::before", "bubble-container", "bubble-container::before")) { t.create(card, p) } ?: return null
        p.visibility(v, card.optJSONArray("visibility"), card.optString("entity").ifEmpty { null })
        return v
    }

    fun addAll(g: SectionGrid, cards: JSONArray?, p: Panel, full: Boolean = false) {
        if (cards == null) return
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            val v = create(c, p) ?: continue
            val lp = lp(c)
            g.addView(v, if (full) SectionGrid.LP(12, lp.rows) else lp)
        }
    }
}
