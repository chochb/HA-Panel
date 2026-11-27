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
        // Abstand 8 (--stack-card-gap) nur zwischen sichtbaren Karten wie CSS gap: Trenner statt Rand, LinearLayout
        // lässt Trenner vor ausgeblendeten Karten weg (ausgeblendete Karte am Anfang verschob sonst die nächste)
        val gap = ctx.dpi(8)
        val box = LinearLayout(ctx).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(0); setSize(gap, gap) }
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        val cards = card.optJSONArray("cards") ?: return null
        for (i in 0 until cards.length()) {
            val v = cards.optJSONObject(i)?.let { Cards.create(it, p) } ?: continue
            val lp = if (horizontal) LinearLayout.LayoutParams(0, WRAP, 1f) else LinearLayout.LayoutParams(MATCH, WRAP)
            box.addView(v, lp)
        }
        return if (box.childCount == 0) null else box
    }
}
