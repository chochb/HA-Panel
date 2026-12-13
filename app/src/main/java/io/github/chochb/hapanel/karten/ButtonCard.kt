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
import kotlin.math.roundToInt

/** Button und Shortcut. */
object ButtonCard : CardType {
    // entity-button: alter Name von button (HA leitet weiter)
    override val types = setOf("button", "entity-button")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "button" to """
            {
              "keys": ["theme", "color", "state_color", "icon_height",
                "entity",
                "name",
                "label",
                "icon",
                "show_icon",
                "show_name",
                "show_state",
                "tap_action",
                "hold_action",
                "double_tap_action"
              ]
            }
        """.trimIndent(),
        "entity-button" to """{"keys": ["theme", "color", "state_color", "icon_height", "entity", "name", "label", "icon", "show_icon", "show_name", "show_state", "tap_action", "hold_action", "double_tap_action"]}""",
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(3, 0)

    override fun create(card: JSONObject, p: Panel): View? = button(card, p)

    private fun button(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = cardBg(ctx); setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6))
        }
        // icon_height (z. B. „40px“) setzt die Symbolgröße
        val iconH = card.optString("icon_height").ifEmpty { null }?.let { Theme.len(it) }?.roundToInt()
        val icon = IconView(ctx, iconH ?: 30, false)
        val label = TextView(ctx).apply { textSize = 13f; setTextColor(C.TEXT); gravity = Gravity.CENTER; maxLines = 2 }
        if (card.optBoolean("show_icon", true)) col.addView(icon, LinearLayout.LayoutParams(WRAP, WRAP))
        val showName = card.optBoolean("show_name", true)
        val showState = card.optBoolean("show_state", false)
        if (showName || showState) col.addView(label, LinearLayout.LayoutParams(WRAP, WRAP))
        val iconCfg = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = id?.let { p.state(it) }
            // state_color (Standard an) und color wie hui-button-card _computeColor
            val stateColor = card.optBoolean("state_color", true)
            val cfgColor = card.optString("color").ifEmpty { null }
            val col = when {
                id == null -> C.TEXT
                // ha-state-icon: ohne Zustandsfarbe --state-icon-color (gemessen HA 2026.12, auch Akzentfarbe aus card_mod)
                !stateColor || !StateColor.isActive(id, st) -> StateColor.ICON
                cfgColor != null && cfgColor != "state" -> StateColor.named(cfgColor) ?: Theme.parse(cfgColor) ?: Ha.activeColor(Ha.domain(id), st)
                else -> Ha.activeColor(Ha.domain(id), st)
            }
            icon.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap", col, false)
            val n = card.optString("label").ifEmpty { null } ?: Ha.cardName(card, "name", st, id)
            label.text = listOfNotNull(if (showName) n else null, if (showState && id != null) Ha.stateText(id, st) else null).joinToString("\n")
        }
        val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
        attachActions(col, p, card, id, defTap, defHold = if (id != null) "more-info" else "none")
        return col
    }
}
