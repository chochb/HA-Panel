package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** View-Badges: entity und shortcut. */
object Badges {
    fun row(badges: JSONArray, p: Panel): View {
        val flow = FlowRow(p.act)
        for (i in 0 until badges.length()) {
            val card = when (val b = badges.opt(i)) {
                is String -> JSONObject().put("type", "entity").put("entity", b)
                is JSONObject -> b
                else -> null
            } ?: continue
            val v = badge(card, p) ?: continue
            flow.addView(v)
            p.visibility(v, card.optJSONArray("visibility"), card.optString("entity").ifEmpty { null })
        }
        return flow
    }

    private fun truthy(o: Any?, def: Boolean): Boolean = when (o) {
        null, JSONObject.NULL -> def
        is Boolean -> o
        is String -> o.isNotEmpty() && o != "false"
        else -> def
    }

    private fun badge(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pressBg(ctx, C.TILE, 0xFF2C3037.toInt(), 18f)
            setPadding(ctx.dpi(10), ctx.dpi(6), ctx.dpi(12), ctx.dpi(6))
            minimumHeight = ctx.dpi(36)
        }
        val icon = IconView(ctx, 18, false)
        val text = TextView(ctx).apply { textSize = 13f; setTextColor(C.TEXT) }
        pill.addView(icon, LinearLayout.LayoutParams(WRAP, WRAP))
        pill.addView(text, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(6) })
        when (card.optString("type", "entity")) {
            "shortcut" -> {
                icon.set(card.optString("icon").ifEmpty { "mdi:gesture-tap" }, C.TEXT, false)
                val t = card.optString("text").trim()
                text.text = t
                if (t.isEmpty()) { text.visibility = View.GONE; pill.setPadding(ctx.dpi(10), ctx.dpi(6), ctx.dpi(10), ctx.dpi(6)) }
                attachActions(pill, p, card, null, "none", defHold = "none")
            }
            "entity" -> {
                val id = card.optString("entity")
                val showIcon = truthy(card.opt("show_icon"), true)
                val showName = truthy(card.opt("show_name"), false)
                val showState = truthy(card.opt("show_state"), true)
                if (!showIcon) icon.visibility = View.GONE
                val iconCfg = card.optString("icon").ifEmpty { null }
                p.bind(id) {
                    val st = p.state(id)
                    icon.set(iconCfg ?: Icons.forEntity(id, st), if (Ha.isActive(st)) Ha.activeColor(Ha.domain(id), st) else C.DIM, false)
                    val parts = listOfNotNull(
                        if (showName) Ha.cardName(card, "name", st, id) else null,
                        if (showState) Ha.stateText(id, st) else null,
                    )
                    text.text = parts.joinToString(" · ")
                    text.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
                }
                attachActions(pill, p, card, id, "more-info")
            }
            else -> return null
        }
        return pill
    }
}
