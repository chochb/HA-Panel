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

/** Überschrift (heading). */
object HeadingCard : CardType {
    override val types = setOf("heading")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "heading" to """
            {
              "keys": [
                "heading",
                "heading_style",
                "icon",
                "tap_action",
                "hold_action",
                "double_tap_action"
              ]
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? = heading(card, p)

    private fun heading(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val title = card.optString("heading_style", "title") == "title"
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(2))
        }
        card.optString("icon").takeIf { it.isNotEmpty() }?.let {
            val ic = IconView(ctx, if (title) 20 else 16, false)
            ic.set(it, if (title) C.TEXT else C.DIM, false)
            row.addView(ic, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
        }
        row.addView(TextView(ctx).apply {
            text = card.optString("heading")
            textSize = if (title) 17f else 13f
            setTextColor(if (title) C.TEXT else C.DIM)
            if (title) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        if (card.has("tap_action")) attachActions(row, p, card, null, "none", defHold = "none")
        return row
    }
}
