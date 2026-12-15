package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Chips (shared/chip-buttons.ts): Höhe 34, Radius 15 (an 10 mit shape_by_state), Innenabstand 0 14, Abstand 6,
 * Symbol 18, Schrift 13/600, Zustand 500 mit 75 %. Fläche Farbe 20 % (aktiv) bzw. 8 %, Schrift mit Mindestkontrast.
 */
object M3Chips {
    fun visible(p: Panel, b: JSONObject): Boolean {
        when (val h = b.opt("hidden")) { true -> return false; is String -> if (h.trim().lowercase() in setOf("true", "on", "yes", "1")) return false }
        val v = b.opt("visible") ?: return true
        val conds = when (v) { is JSONObject -> listOf(v); is org.json.JSONArray -> M3.objs(v); else -> return true }
        return conds.all { c -> cond(p, c, M3.str(b, "entity")) }
    }

    /** Bedingung wie die Fahrzeugkarte: value, above/below, regex, attribute; ohne Angabe = Entität aktiv. */
    fun cond(p: Panel, c: JSONObject, def: String?): Boolean {
        val id = M3.str(c, "entity") ?: def ?: return true
        val st = p.state(id) ?: return false
        val raw: String = M3.str(c, "attribute")?.let { st.attrs.opt(it)?.toString() } ?: st.state
        var any = false
        if (c.has("value")) { any = true; val v = c.get("value"); val ok = if (v is org.json.JSONArray) M3.list(v).any { it.toString() == raw } else v.toString() == raw; if (!ok) return false }
        if (c.has("above")) { any = true; if ((raw.toDoubleOrNull() ?: return false) <= c.optDouble("above")) return false }
        if (c.has("below")) { any = true; if ((raw.toDoubleOrNull() ?: return false) >= c.optDouble("below")) return false }
        M3.str(c, "regex")?.let { any = true; if (!Regex(it).containsMatchIn(raw)) return false }
        return any || M3.isActive(id, st)
    }

    class Chip(val p: Panel, val b: JSONObject, val shaped: Boolean, val card: JSONObject? = null) : LinearLayout(p.act) {
        val id = M3.str(b, "entity")
        private val bg = GradientDrawable()
        val icon = IconView(context, 18, false)
        val name = M3.text(context, 13f, 600)
        val state = M3.text(context, 13f, 500).apply { alpha = 0.75f }
        private var on: Boolean? = null

        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = bg; bg.cornerRadius = context.dpf(M3.R_CHIP)
            addView(icon, LayoutParams(context.dpi(18), context.dpi(18)))
            addView(name, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dpi(6) })
            addView(state, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dpi(4) })
            if (b.optBoolean("interactive", true)) {
                attachActions(this, p, b, id, "none", defHold = "none", onTap = { M3.run(p, null, id, M3.defaultTap(id), card = card) })
            }
            p.bind(id) { bind() }
        }

        fun bind() {
            val st = id?.let { p.state(it) }
            val d = M3.domain(id)
            val un = st?.state == "unavailable"
            val active = b.optBoolean("static_color") || (!un && (id != null && M3.isActive(id, st)))
            val override = st?.let { b.optJSONObject("state_colors")?.optString(it.state)?.ifEmpty { null } }
            val activeColor = M3.color(override) ?: if (b.optBoolean("use_entity_color")) (StateColor.stateColor(id ?: "", st) ?: C.PRIMARY)
                else M3.color(b.opt("color")) ?: C.PRIMARY
            val inactiveColor = if (b.optBoolean("use_entity_color")) (StateColor.stateColor(id ?: "", st) ?: C.TEXT) else M3.color(b.opt("inactive_color")) ?: C.TEXT
            val hl = active || (override != null && !un)
            val col = if (hl) activeColor else inactiveColor
            val fill = M3.tint(col, if (hl) 20f else 8f)
            val ink = M3.ink(col, fill)
            bg.setColor(fill)
            icon.set(M3.str(b, "icon") ?: st?.attrs?.optString("icon")?.ifEmpty { null } ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap-button", ink, false)
            val nm = M3.str(b, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id ?: ""
            val showName = b.optBoolean("show_name", true) && nm.isNotEmpty()
            val showState = b.optBoolean("show_state", true) && st != null && d !in M3.STATELESS
            name.text = nm; name.setTextColor(ink); name.visibility = if (showName) VISIBLE else GONE
            state.text = if (st != null) M3.stateWithUnit(id!!, st) else ""; state.setTextColor(ink); state.visibility = if (showState) VISIBLE else GONE
            (state.layoutParams as LayoutParams).marginStart = if (showName) context.dpi(4) else context.dpi(6)
            val iconOnly = !showName && !showState
            setPadding(if (iconOnly) 0 else context.dpi(14), 0, if (iconOnly) 0 else context.dpi(14), 0)
            gravity = if (iconOnly) Gravity.CENTER else Gravity.CENTER_VERTICAL
            layoutParams?.let { if (iconOnly) it.width = context.dpi(34) }
            alpha = if (un) 0.5f else 1f
            if (shaped && on != hl) {
                val to = context.dpf(if (hl) 10f else M3.R_CHIP)
                if (on == null) bg.cornerRadius = to else ValueAnimator.ofFloat(bg.cornerRadius, to).setDuration(300).apply { addUpdateListener { bg.cornerRadius = it.animatedValue as Float; invalidate() }; start() }
                on = hl
            }
            visibility = if (visible(p, b)) VISIBLE else GONE
        }
    }

    /** Reihe: wrap = Umbruch, sonst waagerecht scrollbar; justify start/center/end/space-between; stretch true/smart. */
    fun row(p: Panel, buttons: List<JSONObject>, wrap: Boolean, justify: String, stretch: Any?, shaped: Boolean, card: JSONObject? = null): View {
        val ctx = p.act
        val chips = buttons.map { Chip(p, it, shaped, card) }
        if (wrap) {
            val w = M3Wrap(ctx, 8, justify == "center")
            chips.forEach { w.addView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dpi(34))); it.bind() }
            return w
        }
        val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val st = stretch == true || stretch == "true"
        val smart = stretch == "smart"
        chips.forEachIndexed { i, c ->
            val lp = if (st) LinearLayout.LayoutParams(0, ctx.dpi(34), 1f) else if (smart) LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(34), 1f)
                else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(34))
            if (i > 0) lp.marginStart = ctx.dpi(8)
            if (justify == "space-between" && i > 0 && !st && !smart) { line.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)) }
            line.addView(c, lp); c.bind()
            if (st || smart) c.gravity = Gravity.CENTER
        }
        if (st || smart) return line
        val sv = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; isFillViewport = justify == "space-between"; overScrollMode = View.OVER_SCROLL_NEVER
            isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(ctx.dpi(24)) }
        sv.addView(line, FrameLayout.LayoutParams(if (justify == "space-between") ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dpi(34),
            when (justify) { "center" -> Gravity.CENTER_HORIZONTAL; "end" -> Gravity.END; else -> Gravity.START }))
        // Ausrichtung, solange alles passt: eine Hülle, die die Zeile innerhalb der Breite verschiebt
        val box = FrameLayout(ctx)
        box.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ctx.dpi(34), when (justify) { "center" -> Gravity.CENTER_HORIZONTAL; "end" -> Gravity.END; else -> Gravity.START }))
        sv.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> val lp = v.layoutParams; val want = if (line.width > box.width) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            if (lp.width != want) { lp.width = want; v.post { v.requestLayout() } } }
        return box
    }
}

/** custom:m3-chip-buttons-card: Reihe Chips in einer Glaskarte (Innenabstand 12) oder ohne Rahmen (frameless). */
object M3ChipButtonsCard : CardType {
    override val types = setOf("custom:m3-chip-buttons-card")
    override val specs = mapOf("custom:m3-chip-buttons-card" to """{"keys": ["animation", "buttons", "buttons[].color", "buttons[].double_tap_action", "buttons[].entity", "buttons[].hidden", "buttons[].hold_action", "buttons[].icon", "buttons[].inactive_color", "buttons[].interactive", "buttons[].name", "buttons[].show_name", "buttons[].show_state", "buttons[].state_colors", "buttons[].static_color", "buttons[].tap_action", "buttons[].use_entity_color", "buttons[].visible", "card_background", "card_version", "corners", "detail_mode", "detail_options", "frameless", "glass_background", "justify", "radius", "shape_by_state", "stretch", "wrap"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val buttons = M3.objs(card.optJSONArray("buttons"))
        val row = M3Chips.row(p, buttons, card.optBoolean("wrap", false), card.optString("justify", "start"), card.opt("stretch"), M3.bool(card, "shape_by_state", false), card)
        if (M3.bool(card, "frameless", false)) return row
        val f = M3Frame(p, card)
        f.add(row)
        // alle Chips ausgeblendet → Karte zeichnet nichts
        val ids = buttons.mapNotNull { M3.str(it, "entity") }.distinct()
        ids.forEach { id -> p.bind(id) { f.post { f.visibility = if (hasVisible(row)) View.VISIBLE else View.GONE } } }
        return f
    }

    private fun hasVisible(v: View): Boolean = when (v) {
        is M3Chips.Chip -> v.visibility == View.VISIBLE
        is ViewGroup -> (0 until v.childCount).any { hasVisible(v.getChildAt(it)) }
        else -> false
    }
}

/**
 * custom:m3-button-card: Kachel mit Symbol (Feld 44, Glyphe 22, Kreis), Name 15/700, Zustand 13 (70 %), Abstand 14;
 * Innenabstand 5/6 bei einer Rasterzeile (min(12px, 9cqh)), Mindesthöhe 56. Aktiv: Farbe (color/state_colors) 20 %
 * im Symbolfeld, solid = volle Farbe; inaktiv: inactive_color (Text) 8 %. Regler (show_slider) als Füllung 45 % von links.
 * shape_by_state: Kapsel aus, Radius 16 an; Symbolfeld Kreis → 28 %. Eingebettete Chips rechts (chip_buttons).
 */
object M3ButtonCard : CardType {
    override val types = setOf("custom:m3-button-card")
    override val specs = mapOf("custom:m3-button-card" to """{"keys": ["align_icons", "animation", "animations", "card_version", "chip_buttons", "chip_buttons_justify", "chip_buttons_layout", "color", "color_opacity", "corners", "detail_mode", "detail_options", "double_tap_action", "entity", "glass_background", "hold_action", "icon", "icon_double_tap_action", "icon_fill", "icon_hold_action", "icon_off", "icon_size", "icon_tap_action", "inactive_color", "inactive_opacity", "invert_colors", "name", "name_wrap", "radius", "shape_by_state", "show_icon_background", "show_slider", "show_state", "state_colors", "state_content", "static_color", "tap_action", "unavailable_style", "vertical"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 1)

    override fun create(card: JSONObject, p: Panel): View? {
        val id = M3.str(card, "entity")
        return BtnView(p, card, id)
    }

    private class BtnView(val p: Panel, val card: JSONObject, val id: String?) : FrameLayout(p.act) {
        val vertical = M3.bool(card, "vertical", false)
        val shaped = M3.bool(card, "shape_by_state", false)
        val baseR = (card.opt("radius") as? Number)?.toFloat() ?: (card.opt("radius") as? String)?.let { M3.RADIUS_PRESETS[it] }
        val frame = M3Frame(p, card, baseR ?: M3.R_CARD, 0, 0)
        val inner = FrameLayout(context)
        val fillView = FillView(context)
        val iconBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        val iconSize = card.optDouble("icon_size", Double.NaN)
        val box = if (iconSize.isNaN()) 44 else iconSize.roundToInt()
        val icon = IconView(context, if (iconSize.isNaN()) 22 else (iconSize / 2).roundToInt(), false)
        val iconBox = FrameLayout(context).apply { addView(icon, LayoutParams(-1, -1)) }
        val name = M3.text(context, 15f, 700)
        val state = M3.text(context, 13f, 400).apply { alpha = 0.7f }
        val content = LinearLayout(context)
        val chips: View?
        var sliderFrac: Float? = null
        var dragFrac: Float? = null
        var downX = 0f; var downY = 0f; var sliding = false
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        var curOn: Boolean? = null
        val sliderDomain = M3.domain(id).takeIf { M3.bool(card, "show_slider", false) && it in setOf("light", "cover", "fan", "input_number", "number") }

        init {
            addView(frame, LayoutParams(-1, -1))
            frame.addView(inner, LinearLayout.LayoutParams(-1, -1))
            inner.minimumHeight = context.dpi(if (vertical) 72 else 56)
            inner.addView(fillView, LayoutParams(-1, -1))
            fillView.visibility = if (sliderDomain != null) VISIBLE else GONE
            val padV = context.dpi(5); val padH = context.dpi(6)
            content.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            content.gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            content.setPadding(padH, padV, context.dpi(16), padV)
            if (card.optBoolean("show_icon_background", true)) iconBox.background = iconBg
            content.addView(iconBox, LinearLayout.LayoutParams(context.dpi(box), context.dpi(box)))
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; if (vertical) gravity = Gravity.CENTER_HORIZONTAL
                addView(name, M3.lp(-2)); addView(state, M3.lp(-2).apply { topMargin = context.dpi(2) }) }
            if (vertical) { name.gravity = Gravity.CENTER; content.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dpi(8) }) }
            else content.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dpi(14) })
            val cb = M3.objs(card.optJSONArray("chip_buttons"))
            chips = if (cb.isNotEmpty()) M3Chips.row(p, cb, card.optString("chip_buttons_layout", "wrap") == "wrap", "end", null, false, card) else null
            if (chips != null && !vertical) content.addView(chips, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dpi(8) })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                addView(content, LinearLayout.LayoutParams(-1, -2))
                if (chips != null && vertical) addView(chips, LinearLayout.LayoutParams(-1, -2)) }
            inner.addView(col, LayoutParams(-1, -1, Gravity.CENTER_VERTICAL))
            if (M3.bool(card, "name_wrap", false)) name.maxLines = 2
            if (sliderDomain == null) {
                attachActions(inner, p, card, id, "none", defHold = if (id != null) "more-info" else "none", onTap = { M3.run(p, null, id, M3.defaultTap(id), card = card) })
            }
            if (card.has("icon_tap_action") || card.has("icon_hold_action")) attachActions(iconBox, p, card, id, "none", prefix = "icon_", defHold = "none")
            else if (sliderDomain != null) iconBox.setOnClickListener { M3.run(p, card.optJSONObject("tap_action"), id, M3.defaultTap(id), card = card) }
            p.bind(id) { bind() }
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (sliderDomain == null) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; sliding = false }
                MotionEvent.ACTION_MOVE -> if (!sliding && abs(e.x - downX) > slop && abs(e.x - downX) > abs(e.y - downY)) { sliding = true; parent?.requestDisallowInterceptTouchEvent(true); return true }
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (sliderDomain == null) return super.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; return true }
                MotionEvent.ACTION_MOVE -> { if (!sliding && abs(e.x - downX) > slop) sliding = true; if (sliding) { dragFrac = (e.x / width).coerceIn(0f, 1f); fillView.frac = dragFrac!! } }
                MotionEvent.ACTION_UP -> { val f = (e.x / width).coerceIn(0f, 1f); dragFrac = null; commit(f); sliding = false; parent?.requestDisallowInterceptTouchEvent(false) }
                MotionEvent.ACTION_CANCEL -> { dragFrac = null; sliding = false; fillView.frac = sliderFrac ?: 0f }
            }
            return true
        }

        private fun commit(f: Float) {
            val i = id ?: return; val st = p.state(i)
            sliderFrac = f; fillView.frac = f
            when (sliderDomain) {
                "light" -> p.callEntity("light.turn_on", i, JSONObject().put("brightness_pct", (f * 100).roundToInt().coerceAtLeast(1)))
                "cover" -> p.callEntity("cover.set_cover_position", i, JSONObject().put("position", (f * 100).roundToInt()))
                "fan" -> p.callEntity("fan.set_percentage", i, JSONObject().put("percentage", (f * 100).roundToInt()))
                else -> { val lo = st?.attrs?.optDouble("min", 0.0) ?: 0.0; val hi = st?.attrs?.optDouble("max", 100.0) ?: 100.0; val step = st?.attrs?.optDouble("step", 1.0) ?: 1.0
                    val v = Math.round((lo + f * (hi - lo)) / step) * step
                    p.callEntity("${sliderDomain}.set_value", i, JSONObject().put("value", v)) }
            }
        }

        fun bind() {
            val st = id?.let { p.state(it) }
            if (id != null && st == null && p.client?.ready == true) { name.text = id; state.text = "–"; return }
            val un = st?.state == "unavailable"
            val style = card.optString("unavailable_style", "dimmed")
            visibility = if (un && style == "hidden") GONE else VISIBLE
            val stateActive = !un && (id == null || M3.isActive(id, st))
            val active = stateActive && !M3.bool(card, "static_color", false)
            val override = st?.let { card.optJSONObject("state_colors")?.optString(it.state)?.ifEmpty { null } }
            val rawActive = M3.color(override ?: card.opt("color")) ?: C.PRIMARY
            val rawInactive = M3.color(card.opt("inactive_color")) ?: C.TEXT
            val inv = M3.bool(card, "invert_colors", false)
            val color = if (inv) rawInactive else rawActive
            val inactive = if (inv) rawActive else rawInactive
            val solid = card.optString("icon_fill") == "solid"
            val accOp = card.optDouble("color_opacity", Double.NaN).takeIf { !it.isNaN() }?.toFloat()
            val bgActive = if (solid) color else M3.tint(color, accOp ?: 20f)
            val bgInactive = M3.tint(inactive, card.optDouble("inactive_opacity", 8.0).toFloat())
            val well = if (active) bgActive else bgInactive
            iconBg.setColor(well)
            val ink = if (active) (if (solid) (if (M3.lum(color) > 0.4) 0xFF1C1B1F.toInt() else 0xFFFFFFFF.toInt()) else M3.ink(color, well)) else M3.ink(inactive, well)
            val ic = (if (!stateActive) M3.str(card, "icon_off") else null) ?: M3.str(card, "icon")
                ?: st?.attrs?.optString("icon")?.ifEmpty { null } ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap-button"
            icon.set(ic, if (card.optBoolean("show_icon_background", true)) ink else if (active) M3.ink(color, M3.surface) else C.TEXT, false)
            name.text = M3.str(card, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id ?: ""
            name.setTextColor(M3.color(card.opt("text_color")) ?: C.TEXT)
            val showState = card.optBoolean("show_state", true) && st != null
            state.visibility = if (showState) VISIBLE else GONE
            state.text = when { st == null -> ""; un -> M3.t(context, "unavailable"); else -> when (card.optString("state_content", "state")) {
                "last_changed", "last_updated" -> WeatherMoreInfo.relative(st.lc); else -> M3.stateWithUnit(id!!, st) } }
            state.setTextColor(M3.color(card.opt("secondary_text_color")) ?: C.TEXT)
            frame.alpha = if (un && style != "normal") 0.4f else 1f
            if (shaped && curOn != stateActive && height > 0) {
                curOn = stateActive
                val to = if (stateActive) context.dpf(baseR ?: 16f) else height / 2f
                frame.setCorner(to)
                iconBg.shape = GradientDrawable.RECTANGLE
                iconBg.cornerRadius = if (stateActive) context.dpf(box * 0.28f) else context.dpf(box / 2f)
            }
            if (sliderDomain != null && st != null && !un) {
                sliderFrac = when (sliderDomain) {
                    "light" -> if (st.state == "on") (st.attrs.optDouble("brightness", 0.0) / 255).toFloat() else 0f
                    "cover" -> (st.attrs.optDouble("current_position", 0.0) / 100).toFloat()
                    "fan" -> (st.attrs.optDouble("percentage", 0.0) / 100).toFloat()
                    else -> { val lo = st.attrs.optDouble("min", 0.0); val hi = st.attrs.optDouble("max", 100.0); ((M3.num(st) - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) }
                }
                fillView.color = M3.tint(color, accOp?.let { it * 2.25f } ?: 45f)
                if (active) iconBg.setColor(M3.tint(color, 20f))
                fillView.frac = dragFrac ?: sliderFrac ?: 0f
                // mit Regler zeigt die Zustandszeile den Reglerwert (Wert+Einheit ohne Leerzeichen)
                val f = dragFrac ?: sliderFrac ?: 0f
                state.text = if (sliderDomain == "input_number" || sliderDomain == "number") {
                    val lo = st.attrs.optDouble("min", 0.0); val hi = st.attrs.optDouble("max", 100.0)
                    "${(lo + f * (hi - lo)).roundToInt()}${st.attrs.optString("unit_of_measurement")}"
                } else "${(f * 100).roundToInt()}%"
            }
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            if (shaped && h != oh) { curOn = null; post { bind() } }
        }

        /** Füllung des Reglers (volle Kartenfläche, unter dem Inhalt). */
        class FillView(ctx: Context) : View(ctx) {
            var color = 0; set(v) { field = v; invalidate() }
            var frac = 0f; set(v) { field = v; invalidate() }
            private val pnt = android.graphics.Paint()
            override fun onDraw(c: Canvas) { pnt.color = color; c.drawRect(0f, 0f, width * frac, height.toFloat(), pnt) }
        }
    }
}
