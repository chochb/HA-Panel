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
        // collapse (Kartenpakete, ab 2.52): {"after": n, "expanded": bool} – Karten ab Index n auf- und zuklappbar
        val col = if (horizontal) null else card.optJSONObject("collapse")
        val after = col?.optInt("after", -1) ?: -1
        var details: LinearLayout? = null
        for (i in 0 until cards.length()) {
            val v = cards.optJSONObject(i)?.let { Cards.create(it, p) } ?: continue
            val lp = if (horizontal) LinearLayout.LayoutParams(0, WRAP, 1f) else LinearLayout.LayoutParams(MATCH, WRAP)
            if (col != null && after in 1..i) {
                val d = details ?: LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(0); setSize(gap, gap) }
                    showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
                }.also { details = it }
                d.addView(v, lp)
            } else box.addView(v, lp)
        }
        details?.let { d -> addCollapse(box, d, card, col!!, p) }
        return if (box.childCount == 0) null else box
    }

    /** Auf-/Zuklappen merken, solange die App läuft (Neuaufbau nach Zustandswechsel oder Drehen). */
    private val expandedState = HashMap<Int, Boolean>()

    private fun addCollapse(box: LinearLayout, details: LinearLayout, card: JSONObject, col: JSONObject, p: Panel) {
        val ctx = p.act
        val key = card.toString().hashCode()
        val ex = col.opt("expanded")
        var open = expandedState[key] ?: (ex == true || ex == "true")
        val chevron = IconView(ctx, 24, false).apply { set("mdi:chevron-down", StateColor.ICON, false) }
        val toggle = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; minimumHeight = ctx.dpi(32)
            addView(chevron, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
            isClickable = true; isFocusable = true
        }
        fun show() {
            details.visibility = if (open) View.VISIBLE else View.GONE
            chevron.rotation = if (open) 180f else 0f
        }
        toggle.setOnClickListener { open = !open; expandedState[key] = open; show() }
        box.addView(toggle, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(details, LinearLayout.LayoutParams(MATCH, WRAP))
        show()
    }
}
