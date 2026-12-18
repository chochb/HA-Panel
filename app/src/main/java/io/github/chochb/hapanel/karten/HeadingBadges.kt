package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Badges einer Überschrift (`hui-heading-badge`, HA 2026.11.1): Typ `entity` (Standard) und `button`.
 * Reihe mit Abstand 8, waagerecht scrollbar wie `.badges` (overflow auto, ohne Bildlaufleiste).
 */
object HeadingBadges {
    /**
     * Spezifikation für die Prüfung (Abschnitt `badges` der heading-Spezifikation). `show_name` (ab 3.2b4): HA kennt
     * die Option am Überschrift-Badge nicht und zeigt nie einen Namen (nur über state_content "name"); die
     * simon42-Strategie setzt sie trotzdem (`show_name: false`), die App verhält sich wie HA.
     */
    const val SPEC = """
        {
          "keys": ["badges", "entities"],
          "types": {
            "entity": {
              "keys": ["entity", "name", "icon", "color", "show_icon", "show_state", "state_content",
                       "tap_action", "hold_action", "double_tap_action", "visibility", "show_name"]
            },
            "button": {
              "keys": ["icon", "text", "label", "color", "tap_action", "hold_action", "double_tap_action", "visibility"]
            }
          }
        }
    """

    /** Alle Badges (`badges` plus Altform `entities`, wie HA `b()`); null ohne Badges. */
    fun row(card: JSONObject, p: Panel): View? {
        val list = ArrayList<Any>()
        for (key in arrayOf("badges", "entities")) card.optJSONArray(key)?.let { a -> for (i in 0 until a.length()) list += a.get(i) }
        if (list.isEmpty()) return null
        val ctx = p.act
        val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (item in list) {
            val b = when (item) {
                is String -> JSONObject().put("type", "entity").put("entity", item)
                is JSONObject -> item
                else -> null
            } ?: continue
            val v = when (b.optString("type", "entity").ifEmpty { "entity" }) {
                "entity" -> entity(b, p)
                "button" -> button(b, p)
                else -> null
            } ?: continue
            if (b.optBoolean("disabled", false)) continue
            r.addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (r.childCount > 0) marginStart = ctx.dpi(8) })
            p.visibility(v, b.optJSONArray("visibility"), b.optString("entity").ifEmpty { null })
        }
        if (r.childCount == 0) return null
        // erster sichtbarer Badge ohne Abstand davor (gap statt margin)
        val fix = { for (i in 0 until r.childCount) { val c = r.getChildAt(i); val lp = c.layoutParams as LinearLayout.LayoutParams
            val first = (0 until i).none { r.getChildAt(it).visibility != View.GONE }
            val m = if (first) 0 else ctx.dpi(8); if (lp.marginStart != m) { lp.marginStart = m; c.layoutParams = lp } } }
        // ab 3.3.5rc2 (#68): nur solange angehängt. Vorher landete der Listener im Fenster-Observer und wurde nie
        // entfernt: jede neu gebaute Seite (Dashboard gespeichert) blieb samt aller Views im Speicher und lief bei jedem Layout mit
        val gl = android.view.ViewTreeObserver.OnGlobalLayoutListener { fix() }
        r.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnGlobalLayoutListener(gl) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnGlobalLayoutListener(gl) }
        })
        fix()
        return HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(r, android.widget.FrameLayout.LayoutParams(WRAP, WRAP))
        }
    }

    private fun size(name: String, def: Float) = Theme.px(name) ?: def

    /** hui-button-heading-badge: ha-control-button 26 hoch, Pille, Symbol 16, Text 12 medium; Farbe 20 % hinterlegt. */
    private fun button(b: JSONObject, p: Panel): View {
        val ctx = p.act
        val text = b.optString("text").trim().takeIf { b.has("text") && b.opt("text") is String && b.optString("text").isNotEmpty() }
        val cfgColor = b.optString("color").ifEmpty { null }?.let { StateColor.named(it) }
        val fg = cfgColor ?: Theme.color("control-button-icon-color", C.TEXT)
        val bgBase = cfgColor ?: Theme.color("control-button-background-color", C.DISABLED)
        val ripple = cfgColor ?: C.DIM
        val h = ctx.dpf(size("ha-heading-badge-size", 26f))
        val radius = (Theme.px("ha-heading-badge-border-radius") ?: Theme.px("ha-border-radius-pill"))?.let { ctx.dpf(it).coerceAtMost(h / 2f) } ?: h / 2f
        fun shape(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = radius }
        val normal = shape(alpha(bgBase, 0.2f))
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), LayerDrawable(arrayOf(shape(alpha(bgBase, 0.2f)), shape(alpha(ripple, 0.12f)))))
                addState(intArrayOf(), normal)
            }
            minimumHeight = h.roundToInt(); minimumWidth = h.roundToInt()
            if (text != null) setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
        }
        val content = alpha(fg, 0.95f * (android.graphics.Color.alpha(fg) / 255f))
        b.optString("icon").takeIf { it.isNotEmpty() }?.let {
            pill.addView(IconView(ctx, size("ha-heading-badge-icon-size", 16f).roundToInt(), false).apply { set(it, content, false) },
                LinearLayout.LayoutParams(WRAP, WRAP))
        }
        if (text != null) pill.addView(TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, Theme.fs("var(--ha-heading-badge-font-size, var(--ha-font-size-s))", 12f))
            setTextColor(content); includeFontPadding = false; maxLines = 1
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        attachActions(pill, p, b, null, "none", defHold = "none")
        return pill
    }

    /**
     * hui-entity-heading-badge: Symbol 16 (Farbe nach `color`), Abstand 3, Text 14 px in ha-heading-badge-text-color,
     * Zeilenhöhe 20; Inhalt wie state-display (state_content, Name, „—“ bei nicht verfügbar).
     */
    private fun entity(b: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = b.optString("entity")
        val showIcon = b.optBoolean("show_icon", true)
        val showState = b.optBoolean("show_state", true)
        val textColor = Theme.color(arrayOf("ha-heading-badge-text-color", "secondary-text-color"), C.DIM)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dpi(20)
        }
        val icon = IconView(ctx, 16, false)
        val text = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, Theme.fs("var(--ha-heading-badge-font-size, var(--ha-font-size-m))", 14f))
            setTextColor(textColor); includeFontPadding = false; maxLines = 1
            letterSpacing = 0.1f / 14f
        }
        row.addView(icon, LinearLayout.LayoutParams(WRAP, WRAP))
        row.addView(text, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(3) })
        p.bind(id) {
            val st = p.state(id)
            if (st == null) {
                // HA: Fehlerbadge mit Ausrufezeichen, Inhalt „-“
                icon.visibility = View.VISIBLE; icon.set("mdi:alert-circle", Theme.color("red-color", StateColor.RED), false)
                text.visibility = View.VISIBLE; text.text = "-"
                return@bind
            }
            icon.visibility = if (showIcon) View.VISIBLE else View.GONE
            if (showIcon) icon.set(b.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), iconColor(id, st, b.optString("color").ifEmpty { null }) ?: textColor, false)
            text.visibility = if (showState) View.VISIBLE else View.GONE
            if (showState) text.text = display(b, id, st)
            (text.layoutParams as LinearLayout.LayoutParams).marginStart = if (showIcon) ctx.dpi(3) else 0
        }
        val hasAction = listOf("tap_action", "hold_action", "double_tap_action").any { p.actionOf(b.optJSONObject(it), "none") != "none" }
        if (hasAction) attachActions(row, p, b, id, "none", defHold = "none")
        return row
    }

    /** _computeStateColor: "state" = Zustandsfarbe (inaktiv: erbt), Farbname nur bei aktivem Zustand, sonst erbt. */
    private fun iconColor(id: String, st: EntityState, color: String?): Int? {
        if (color == null || color == "none") return null
        val active = StateColor.isActive(id, st)
        if (color == "state") {
            if (!active) return null // ha-heading-badge setzt --state-inactive-color: initial
            if (Ha.domain(id) == "light") st.attrs.optJSONArray("rgb_color")?.let { return StateColor.tileColor(id, st, null) }
            return StateColor.stateColor(id, st)
        }
        return if (active) StateColor.named(color) else null
    }

    /** Standardinhalt je Domäne wie state-display (nur, wo die App das Attribut formatieren kann). */
    private val DEFAULT_CONTENT = mapOf("light" to "brightness", "fan" to "percentage")

    private fun display(b: JSONObject, id: String, st: EntityState): String {
        val name = Ha.cardName(b, "name", st, id)
        val content: Any? = b.opt("state_content")?.takeIf { it is String || it is JSONArray } ?: DEFAULT_CONTENT[Ha.domain(id)]
        val keys = when (content) {
            is String -> listOf(content)
            is JSONArray -> (0 until content.length()).map { content.optString(it) }
            else -> listOf("state")
        }
        val parts = keys.mapNotNull { k ->
            when (k) {
                "state" -> if (st.state == "unavailable" || st.state == "unknown") "—" else StdUtil.timestamp(st, null, id) ?: Ha.stateText(id, st)   // Zeitstempel relativ wie state-display
                "name" -> name
                else -> Ha.stateContent(id, st, k).ifEmpty { null }
            }
        }
        return if (parts.isEmpty()) Ha.stateText(id, st) else parts.joinToString(" · ")
    }

    private fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or (((android.graphics.Color.alpha(c) * a).roundToInt().coerceIn(0, 255)) shl 24)
}
