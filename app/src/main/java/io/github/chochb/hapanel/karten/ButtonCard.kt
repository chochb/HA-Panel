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

    /** HA getGridOptions: mit Symbol und Name/Zustand 6×2 (min 2×2), sonst 3×1 (min 2×1). */
    override fun defaultSize(card: JSONObject) = if (withText(card)) SectionGrid.LP(6, 2) else SectionGrid.LP(3, 1)

    override fun minSize(card: JSONObject) = if (withText(card)) SectionGrid.LP(2, 2) else SectionGrid.LP(2, 1)

    private fun withText(card: JSONObject) =
        card.optBoolean("show_icon", true) && (card.optBoolean("show_name", true) || card.optBoolean("show_state", false))

    override fun create(card: JSONObject, p: Panel): View? = button(card, p)

    /**
     * Ab der ersten Beta nach Stable 3.4.5: Maße wie hui-button-card – Innenabstand oben/unten 4 % der Breite, Symbol 40 % der Breite
     * (`icon_height` als Höhe, höchstens 40 % Breite), bei fester Höhe (Raster-Zeilen) höchstens 80 % der Innenhöhe
     * (zu langer Text wird wie in HA abgeschnitten); Name 8 px unter dem Symbol. Vorher festes 30-dp-Symbol: Buttons waren
     * in Stapeln und breiten Spalten viel flacher als in HA (#86-Test).
     */
    internal class ButtonBox(ctx: android.content.Context, private val icon: IconView?, private val iconHPx: Int?) : LinearLayout(ctx) {
        init { orientation = VERTICAL; gravity = Gravity.CENTER }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec).takeIf { MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED } ?: context.dpi(120)
            val exactH = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else null
            val m = metrics(w, exactH, iconHPx, icon?.cmSizeDp?.let { context.dpf(it).toInt() })
            // Höhe nach Inhalt: Padding 4 % oben/unten. Feste Höhe: wie HA (justify-content: center) Inhalt mittig über die
            // ganze Höhe, darf ins Padding laufen – mit Padding fehlte dem Namen unten der Platz (6×2, X2-Messung)
            val pv = if (exactH == null) m.pad else 0
            if (paddingTop != pv || paddingBottom != pv) setPadding(0, pv, 0, pv)
            icon?.let { iv ->
                if (iv.textSize != m.icon.toFloat()) iv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, m.icon.toFloat())
                (iv.layoutParams as? LayoutParams)?.let { lp -> if (lp.width != m.icon || lp.height != m.icon) { lp.width = m.icon; lp.height = m.icon } }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    internal class Metrics(val pad: Int, val icon: Int)

    /**
     * Reine Rechnung (testbar): [w] Breite, [exactH] feste Höhe oder null (Höhe nach Inhalt), [iconH] icon_height in px,
     * [cmIcon] feste Symbolgröße aus card_mod (--mdc-icon-size) in px.
     */
    internal fun metrics(w: Int, exactH: Int?, iconH: Int?, cmIcon: Int?): Metrics {
        val pad = Math.round(w * 0.04f)
        var icon = cmIcon ?: (iconH?.let { minOf(it, Math.round(w * 0.4f)) } ?: Math.round(w * 0.4f))
        if (exactH != null) {
            val inner = maxOf(0, exactH - 2 * pad)
            // wie HA nur max-height 80 %; Text, der nicht mehr passt, schneidet die Karte ab (overflow: hidden)
            icon = minOf(icon, (inner * 0.8f).toInt())
        }
        return Metrics(pad, maxOf(0, icon))
    }

    private fun button(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val showIcon = card.optBoolean("show_icon", true)
        // icon_height (z. B. „40px“) ist die Höhe des Symbols
        val iconHPx = card.optString("icon_height").ifEmpty { null }?.let { Theme.len(it) }?.let { ctx.dpf(it).roundToInt() }
        val icon = if (showIcon) IconView(ctx, 30, false) else null
        val col = ButtonBox(ctx, icon, iconHPx).apply { background = cardBg(ctx) }
        val showName = card.optBoolean("show_name", true)
        val showState = card.optBoolean("show_state", false)
        // Name in --ha-font-size-l (line-height condensed), Zustand 0.9rem in Nebenfarbe
        val name = if (showName) TextView(ctx).apply {
            haFont("var(--ha-font-size-l)", 16f); setTextColor(C.TEXT); gravity = Gravity.CENTER; maxLines = 2
            ellipsize = TextUtils.TruncateAt.END; haLine("var(--ha-line-height-condensed)")
        } else null
        val state = if (showState && id != null) TextView(ctx).apply {
            textSize = 14.4f; setTextColor(C.DIM); gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        } else null
        icon?.let { col.addView(it, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30))) }
        var first = true
        for (t in listOfNotNull(name, state)) {
            col.addView(t, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (icon != null && first) topMargin = ctx.dpi(8) })
            first = false
        }
        val iconCfg = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = id?.let { p.state(it) }
            // state_color (Standard an) und color wie hui-button-card _computeColor
            val stateColor = card.optBoolean("state_color", true)
            val cfgColor = card.optString("color").ifEmpty { null }
            val c = when {
                id == null -> C.TEXT
                // ha-state-icon: ohne Zustandsfarbe --state-icon-color (gemessen HA 2026.12, auch Akzentfarbe aus card_mod)
                !stateColor || !StateColor.isActive(id, st) -> StateColor.ICON
                cfgColor != null && cfgColor != "state" -> StateColor.named(cfgColor) ?: Theme.parse(cfgColor) ?: Ha.activeColor(Ha.domain(id), st)
                else -> Ha.activeColor(Ha.domain(id), st)
            }
            icon?.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap", c, false)
            name?.text = card.optString("label").ifEmpty { null } ?: Ha.cardName(card, "name", st, id)
            state?.text = Ha.stateText(id!!, st)
        }
        val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
        attachActions(col, p, card, id, defTap, defHold = if (id != null) "more-info" else "none")
        return col
    }
}
