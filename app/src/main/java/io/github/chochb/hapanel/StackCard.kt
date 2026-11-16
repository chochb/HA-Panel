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

/** Vertikaler und horizontaler Stapel. */
object StackCard : CardType {
    override val types = setOf("vertical-stack", "horizontal-stack")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "vertical-stack" to """
            {
              "keys": [
                "cards"
              ]
            }
        """.trimIndent(),
        "horizontal-stack" to """
            {
              "keys": [
                "cards"
              ]
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? = stack(card, p)

    private fun stack(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val horizontal = card.optString("type") == "horizontal-stack"
        val box = LinearLayout(ctx).apply { orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val cards = card.optJSONArray("cards") ?: return null
        for (i in 0 until cards.length()) {
            val v = cards.optJSONObject(i)?.let { Cards.create(it, p) } ?: continue
            val lp = if (horizontal) LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (box.childCount > 0) marginStart = ctx.dpi(8) }
            else LinearLayout.LayoutParams(MATCH, WRAP).apply { if (box.childCount > 0) topMargin = ctx.dpi(8) }
            box.addView(v, lp)
        }
        return if (box.childCount == 0) null else box
    }
}
