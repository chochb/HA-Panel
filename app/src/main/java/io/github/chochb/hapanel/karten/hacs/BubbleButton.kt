package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * bubble-card button (3.2.0) nach bubble-card.js:
 * - card_layout normal / large (Standard im Abschnittsraster) / large-2-rows / large-sub-buttons-grid
 * - Symbolfläche 38 (+ Rand 6) bzw. large 42 (Rand links 8), Radius/Farbe über --bubble-button-icon-* → --bubble-icon-* …
 * - Name 13/600, Zustand 12 normal 70 % (ohne Name: 14, deckend), Abstand 4/16, ohne Symbol links 16
 * - show_icon, show_name, Zustandszeile nach Bubble.content (state_content / show_*), scrolling_effect, force_icon
 * - button_type switch: Hintergrund an = Lichtfarbe 70 % bzw. Akzentfarbe (use_accent_color), Fehler rot
 * - button_type slider: Fläche als Regler (BubbleRange) mit min/max/step, tap_to_slide, relative_slide, read_only_slider,
 *   slider_live_update, light_slider_type, allow_light_slider_to_0, invert_slider_value, slider_fill_orientation,
 *   slider_value_position, light_transition(_time), cover_slider_type, min/max_volume
 * - aus 50 %, nicht verfügbar 50 % Deckkraft
 */
object BubbleButton {

    fun layoutOf(card: JSONObject): String = card.optString("card_layout").ifEmpty { "large" }

    /**
     * kind: Kartentyp für Farben/Radien (button, cover, climate, select); main: Hauptknöpfe rechts
     * (.bubble-buttons-container, Abstand 8, Rand rechts 8); iconFor: Symbol je Zustand; defTap: Standard-Tippaktion.
     */
    fun create(card: JSONObject, p: Panel, kind: String = "button", main: ((LinearLayout) -> Unit)? = null,
               iconFor: ((EntityState?) -> String?)? = null, defTapOverride: String? = null,
               colorFor: ((EntityState?) -> Int?)? = null): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val type = if (kind == "button") card.optString("button_type", if (id == null) "name" else "switch") else "state-$kind"
        val layout = layoutOf(card)
        val large = layout.startsWith("large")
        // Stil-Standard: Bubble-styles (.bubble-button-card-container/.bubble-container) vor Theme-Variablen
        val radius = BubbleStyles.props(card, "bubble-button-card-container")["border-radius"]?.let { BubbleStyles.firstLen(it) }
            ?: BubbleStyles.props(card, "bubble-container")["border-radius"]?.let { BubbleStyles.firstLen(it) }
            ?: Theme.len("var(--bubble-$kind-border-radius, var(--bubble-border-radius, 28px))") ?: 28f
        val bg = Theme.color(arrayOf("bubble-$kind-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
        val root = FrameLayout(ctx).apply { background = Bubble.surface(ctx, bg, radius); minimumHeight = ctx.dpi(56) }
        // innere, gerundet beschnittene Ebene für Schalterfarbe und Reglerfüllung
        val clip = FrameLayout(ctx).apply {
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(radius)) }
            }
        }
        root.addView(clip, FrameLayout.LayoutParams(MATCH, MATCH))
        val tint = View(ctx).apply { alpha = 0f }
        clip.addView(tint, FrameLayout.LayoutParams(MATCH, MATCH))
        val range = if (type == "slider" && id != null) BubbleRange(ctx, card, id, p).also { clip.addView(it, FrameLayout.LayoutParams(MATCH, MATCH)) } else null

        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        root.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        // Symbolfläche
        val iconSize = if (large) 42 else 38
        val iconBg = GradientDrawable()
        val iconBox = FrameLayout(ctx).apply {
            background = iconBg.apply {
                setColor(Theme.color(arrayOf("bubble-$kind-icon-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN))
                val r = Theme.len("var(--bubble-$kind-icon-border-radius, var(--bubble-icon-border-radius, var(--bubble-border-radius, 50%)))", iconSize.toFloat()) ?: (iconSize / 2f)
                cornerRadius = ctx.dpf(r.coerceAtMost(iconSize / 2f))
            }
            clipToOutline = true
        }
        val icon = IconView(ctx, 24, false)
        iconBox.addView(icon, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        val pic = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        iconBox.addView(pic, FrameLayout.LayoutParams(MATCH, MATCH))
        val showIcon = card.optBoolean("show_icon", true)
        // Pop-up-Kopf ohne entity und icon: bubble-card zeigt kein Symbol, der Platz bleibt
        if (card.optBoolean("_popup_header") && id == null && card.optString("icon").isEmpty()) iconBox.visibility = View.INVISIBLE
        if (showIcon) row.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(iconSize), ctx.dpi(iconSize)).apply {
            if (large) { marginStart = ctx.dpi(8); setMargins(ctx.dpi(8), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6)) } else setMargins(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6))
        })
        // Name und Zustand
        val scroll = card.optBoolean("scrolling_effect", true)
        // scrolling_effect: false = höchstens zwei Zeilen, dann „…“ (applyNonScrollingLayout: line-clamp 2, Int#41)
        fun line(t: TextView) = t.apply {
            if (scroll) { maxLines = 1; isSingleLine = true; ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; isSelected = true; setHorizontallyScrolling(true) }
            else { isSingleLine = false; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
        }
        val name = line(TextView(ctx).apply { textSize = 13f; setTextColor(C.TEXT); typeface = Theme.typeface(600) })
        val state = line(TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); alpha = 0.7f })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        val showName = card.optBoolean("show_name", true)
        val content = Bubble.content(card, "card", id)
        if (showName) texts.addView(name)
        if (content != null && id != null) texts.addView(state)
        if (!showName) { state.textSize = 14f; state.alpha = 1f }
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(if (showIcon) 4 else 16); marginEnd = ctx.dpi(16) })
        // Unterknöpfe: large-2-rows bzw. Raster in zwei Reihen
        Bubble.subButtons(card, p)?.let { sb ->
            if (layout == "large-2-rows" && sb is LinearLayout && sb.childCount > 1) {
                // ab 2.53b1 (#43): .rows-2 .bubble-sub-button-container = Raster mit 2 Zeilen, grid-auto-flow column (Spalten
                // zu je 2 Knöpfen), Abstand 4, Knöpfe 20 hoch und linksbündig (justify-content start); Block mittig rechts,
                // die Karte bleibt eine Zeile (56) hoch
                val kids = (0 until sb.childCount).map { sb.getChildAt(it) }
                sb.removeAllViews()
                val grid = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                kids.chunked(2).forEach { part ->
                    val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START or Gravity.CENTER_VERTICAL }
                    part.forEach { v ->
                        (v.parent as? android.view.ViewGroup)?.removeView(v)
                        col.addView(v, LinearLayout.LayoutParams(WRAP, ctx.dpi(20)).apply { if (col.childCount > 0) topMargin = ctx.dpi(4); gravity = Gravity.START })
                    }
                    grid.addView(col, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (grid.childCount > 0) marginStart = ctx.dpi(4) })
                }
                row.addView(grid, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
            } else if (layout == "large-sub-buttons-grid" && sb is LinearLayout && sb.childCount > 1) {
                val kids = (0 until sb.childCount).map { sb.getChildAt(it) }
                sb.removeAllViews()
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
                val half = (kids.size + 1) / 2
                for (part in listOf(kids.take(half), kids.drop(half))) {
                    val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
                    part.forEach { v -> (v.parent as? android.view.ViewGroup)?.removeView(v); r.addView(v, v.layoutParams) }
                    col.addView(r, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (col.childCount > 0) topMargin = ctx.dpi(8) })
                }
                row.addView(col, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
            } else row.addView(sb, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
        }
        if (main != null) {
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            main(box)
            // Stil-Standard: .bubble-buttons-container (Hintergrund, Radius, opacity; ohne Vorlagen)
            BubbleStyles.props(card, "bubble-buttons-container").filterValues { !it.contains("\${") }.let { bp ->
                (bp["background-color"] ?: bp["background"])?.let { Theme.parse(it) }?.let { c ->
                    box.background = GradientDrawable().apply { setColor(c); cornerRadius = ctx.dpf(bp["border-radius"]?.let { BubbleStyles.firstLen(it) } ?: 0f) } }
                bp["opacity"]?.let { BubbleStyles.alpha(it) }?.let { box.alpha = it }
            }
            if (card.optString("main_buttons_position") == "bottom") {
                // .bubble-buttons-container.bottom-fixed: absolut unten (8), Rand 0 8, full_width Standard an, Ausrichtung end
                val full = card.optBoolean("main_buttons_full_width", true)
                val align = card.optString("main_buttons_alignment", "end")
                val kids = (0 until box.childCount).map { box.getChildAt(it) }
                if (full) kids.forEachIndexed { i, c -> (c.layoutParams as? LinearLayout.LayoutParams)?.let { lp -> lp.width = 0; lp.weight = 1f; lp.marginStart = if (i > 0) ctx.dpi(4) else 0 } }
                else if (align == "space-between" && kids.size > 1) {
                    box.removeAllViews()
                    kids.forEachIndexed { i, c -> if (i > 0) box.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)); (c.layoutParams as? LinearLayout.LayoutParams)?.marginStart = 0; box.addView(c) }
                } else box.gravity = Gravity.CENTER_VERTICAL or when (align) { "start" -> Gravity.START; "center" -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END }
                root.addView(box, FrameLayout.LayoutParams(MATCH, ctx.dpi(36), Gravity.BOTTOM).apply { setMargins(ctx.dpi(8), 0, ctx.dpi(8), ctx.dpi(8)) })
                (row.layoutParams as FrameLayout.LayoutParams).apply { height = ctx.dpi(56); gravity = Gravity.TOP }
                root.minimumHeight = ctx.dpi(100)
            } else row.addView(box, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
        }

        val styled = BubbleStyles.has(card)
        val iconCfg = card.optString("icon").ifEmpty { null }
        val forceIcon = card.optBoolean("force_icon", false)
        val accent = card.optBoolean("use_accent_color", false)
        var lastPic: String? = null
        p.bind(id) {
            val st = id?.let { p.state(it) }
            name.text = card.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) } ?: ""
            val on = id != null && Ha.isActive(st)
            val unavailable = id != null && (st == null || st.state == "unavailable")
            root.alpha = if (unavailable) 0.5f else 1f
            // climate (getClimateColor): Symbol und Hintergrund nur mit Überlagerungsfarbe, sonst Textfarbe
            val overlay = colorFor?.invoke(st)
            val activeColor = (if (styled) BubbleStyles.colorOf(card, ICON, listOf("color"), st, p) else null)
                ?: if (colorFor != null) (overlay ?: C.TEXT) else if (on && type != "name") Ha.activeColor(Ha.domain(id!!), st) else C.TEXT
            // Deckkraft 0,6: Angleich an gemessene HA-Darstellung (Liquid Glass, 22.11.); Ursache der Abdunklung in HA offen
            if (colorFor != null) { tint.setBackgroundColor(overlay ?: Color.TRANSPARENT); tint.alpha = if (overlay != null) 0.6f else 0f }
            icon.set(iconFor?.invoke(st) ?: iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap", activeColor, false)
            icon.alpha = if (id != null && !on) 0.6f else 1f
            // Bild der Entität (entity_picture), außer force_icon
            val url = if (!forceIcon) st?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() && it != "null" } else null
            if (url != lastPic) {
                lastPic = url
                if (url != null) { pic.visibility = View.VISIBLE; Images.load(url, pic, ctx.dpi(iconSize)) } else pic.visibility = View.GONE
            }
            if (content != null && id != null) state.text = Bubble.contentText(id, st, content)
            // Schalter: Hintergrund wie bubble-card (getBackgroundColor)
            if (type == "switch") {
                val isErr = st?.state == "error"
                val light = id != null && Ha.domain(id) == "light" && st?.attrs?.optJSONArray("rgb_color") != null
                val (c, a) = when {
                    !on -> Color.TRANSPARENT to 0.5f
                    isErr -> (Theme.parse("var(--red-color, var(--error-color))") ?: Color.RED) to 1f
                    light && !accent -> Ha.activeColor("light", st) to 0.7f
                    else -> accentColor() to 1f
                }
                tint.setBackgroundColor(c); tint.alpha = a
            }
            range?.refresh()
            if (styled) applyStyles(card, p, st, root, bg, radius, iconBg, icon, name, state, unavailable)
        }
        // Aktionen: tap_action für die Karte, button_action für den Hintergrund (bubble-card); Symbol: more-info
        val actions = card.optJSONObject("button_action")?.let { ba ->
            JSONObject(card.toString()).also { c -> for (k in ba.keys()) if (!card.has(k)) c.put(k, ba.get(k)) }
        } ?: card
        val defTap = defTapOverride ?: when { id == null -> "none"; type == "switch" -> "toggle"; type == "slider" -> "none"; else -> "more-info" }
        if (range != null) range.onTap = { root.performClick() }
        attachActions(root, p, actions, id, defTap, defHold = if (id != null) "more-info" else "none")
        attachActions(iconBox, p, actions, id, if (id != null) "more-info" else defTap, defHold = "none")
        return root
    }

    private val CONT = listOf("bubble-button-card-container", "bubble-container")
    private val ICON = listOf("bubble-main-icon", "bubble-icon")
    private val BG = listOf("background-color", "background")

    /**
     * Bubble-styles nach dem Stil-Standard auf die nativen Teile legen (je Zustand, wegen ${…}):
     * Kartenfläche (Hintergrund, opacity), Symbolfläche (Hintergrund), Name/Zustand (color, font-size, font-weight, opacity),
     * Symbol (opacity; color über activeColor). Nicht gesetzte Eigenschaften bleiben beim Standardaussehen.
     */
    private fun applyStyles(card: JSONObject, p: Panel, st: EntityState?, root: View, bg: Int, radius: Float,
                            iconBg: GradientDrawable, icon: View, name: TextView, state: TextView, unavailable: Boolean) {
        val ctx = p.act
        root.background = Bubble.surface(ctx, BubbleStyles.colorOf(card, CONT, BG, st, p) ?: bg, radius)
        BubbleStyles.value(card, CONT, "opacity", st, p)?.let { BubbleStyles.alpha(it) }?.let { root.alpha = it * (if (unavailable) 0.5f else 1f) }
        BubbleStyles.colorOf(card, listOf("bubble-icon-container"), BG, st, p)?.let { iconBg.setColor(it) }
        BubbleStyles.value(card, ICON, "opacity", st, p)?.let { BubbleStyles.alpha(it) }?.let { icon.alpha = it }
        for ((tv, cls, defSize, defW) in listOf(Quad(name, "bubble-name", 13f, 600), Quad(state, "bubble-state", 12f, 400))) {
            val c = listOf(cls)
            BubbleStyles.colorOf(card, c, listOf("color"), st, p)?.let { tv.setTextColor(it) }
            BubbleStyles.value(card, c, "font-size", st, p)?.let { tv.textSize = Theme.fs(it, defSize) }
            BubbleStyles.value(card, c, "font-weight", st, p)?.let { tv.typeface = Theme.typeface(Theme.fw(it, defW)) }
            BubbleStyles.value(card, c, "opacity", st, p)?.let { BubbleStyles.alpha(it) }?.let { tv.alpha = it }
        }
    }
    private data class Quad(val tv: TextView, val cls: String, val size: Float, val weight: Int)

    fun accentColor(): Int = Theme.parse("var(--bubble-button-accent-color, var(--bubble-accent-color, var(--bubble-default-color, var(--accent-color))))") ?: C.PRIMARY
}

/** Reglerfläche wie bubble-card (.bubble-range-slider / .bubble-range-fill / .bubble-range-value). */
@SuppressLint("ViewConstructor")
class BubbleRange(ctx: Context, private val cfg: JSONObject, private val id: String, private val p: Panel) : View(ctx) {
    var onTap: (() -> Unit)? = null
    /** Wert dauerhaft zeigen (Regler-Unterknopf mit always_visible). */
    var showValue = false
    /** Füllfarbe des Unterknopf-Reglers: .bubble-range-fill ohne slider-use-accent-color (--bubble-accent-color). */
    var subSlider = false
    private val dom = Ha.domain(id)
    private val lightType = cfg.optString("light_slider_type", "brightness")
    private val orient = cfg.optString("slider_fill_orientation").takeIf { it in setOf("left", "right", "top", "bottom") } ?: "left"
    private val valuePos = cfg.optString("slider_value_position", "right")
    private val readOnly = cfg.optBoolean("read_only_slider")
    private val relative = cfg.optBoolean("relative_slide")
    private val tapToSlide = cfg.optBoolean("tap_to_slide")
    private val live = cfg.optBoolean("slider_live_update")
    private val invert = cfg.optBoolean("invert_slider_value") && !(dom == "light" && lightType in setOf("hue", "saturation", "white_temp"))
    private var pct = 0f
    private var dragging = false
    private var downX = 0f; private var downY = 0f; private var startPct = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(13f) }
    private var lastSent = 0L

    private fun hasMinMax() = cfg.has("min_value") || cfg.has("max_value")
    private fun st() = p.state(id)
    private fun a() = st()?.attrs ?: JSONObject()

    private fun minV(): Double = when (dom) {
        "input_number", "number" -> a().optDouble("min", 0.0)
        "climate" -> a().optDouble("min_temp", 7.0)
        else -> cfg.optDouble("min_value", if (dom == "media_player") cfg.optDouble("min_volume", 0.0) else 0.0)
    }.let { if (cfg.has("min_value")) cfg.optDouble("min_value") else it }
    private fun maxV(): Double = when (dom) {
        "input_number", "number" -> a().optDouble("max", 100.0)
        "climate" -> a().optDouble("max_temp", 35.0)
        else -> cfg.optDouble("max_value", if (dom == "media_player") cfg.optDouble("max_volume", 100.0) else 100.0)
    }.let { if (cfg.has("max_value")) cfg.optDouble("max_value") else it }
    private fun stepV(): Double = (if (cfg.has("step")) cfg.optDouble("step") else when (dom) {
        "input_number", "number" -> a().optDouble("step", 1.0)
        "climate" -> a().optDouble("target_temp_step", 0.5)
        else -> 1.0
    }).takeIf { it > 0 && !it.isNaN() } ?: 1.0

    private fun toPct(v: Double): Float { val lo = minV(); val hi = maxV(); return if (hi <= lo) 0f else (((v - lo) / (hi - lo)) * 100).toFloat().coerceIn(0f, 100f) }
    private fun fromPct(q: Float): Double {
        val lo = minV(); var hi = maxV(); if (hi <= lo) hi = lo + 100
        val v = lo + q / 100.0 * (hi - lo); val s = stepV()
        return (Math.round((v - lo) / s) * s + lo).coerceIn(lo, hi)
    }

    /** Aktueller Wert in % (bubble-card getCurrentValue). */
    private fun current(): Float {
        val s = st() ?: return 0f
        val a = s.attrs
        val raw: Float = when (dom) {
            "light" -> when (lightType) {
                "hue" -> ((a.optJSONArray("hs_color")?.optDouble(0) ?: 0.0) % 360 / 3.6).toFloat()
                "saturation" -> (a.optJSONArray("hs_color")?.optDouble(1) ?: 0.0).toFloat()
                "white_temp" -> {
                    val k = a.optDouble("color_temp_kelvin", Double.NaN); val lo = a.optDouble("min_color_temp_kelvin", 2000.0); val hi = a.optDouble("max_color_temp_kelvin", 6500.0)
                    if (k.isNaN() || hi <= lo) 0f else ((hi - k.coerceIn(lo, hi)) / (hi - lo) * 100).toFloat()
                }
                else -> { val b = a.optDouble("brightness", 0.0) * 100 / 255; if (hasMinMax()) toPct(b) else b.toFloat() }
            }
            "media_player" -> { val v = a.optDouble("volume_level", 0.0) * 100; if (hasMinMax() || cfg.has("min_volume") || cfg.has("max_volume")) toPct(v) else v.toFloat() }
            "cover" -> { val v = a.optDouble(if (cfg.optString("cover_slider_type") == "tilt_position") "current_tilt_position" else "current_position", 0.0); if (hasMinMax()) toPct(v) else v.toFloat() }
            "input_number", "number" -> s.state.toDoubleOrNull()?.let { toPct(it) } ?: 0f
            "fan" -> if (Ha.isActive(s)) { val v = a.optDouble("percentage", 0.0); if (hasMinMax()) toPct(v) else v.toFloat() } else 0f
            "climate" -> if (Ha.isActive(s)) a.optDouble("temperature", Double.NaN).let { if (it.isNaN()) 0f else toPct(it) } else 0f
            "sensor" -> if (a.optString("unit_of_measurement") == "%") (s.state.toFloatOrNull() ?: 0f) else s.state.toDoubleOrNull()?.let { if (hasMinMax()) toPct(it) else 0f } ?: 0f
            else -> if (hasMinMax()) s.state.toDoubleOrNull()?.let { toPct(it) } ?: 0f else 0f
        }.coerceIn(0f, 100f)
        return if (invert) 100 - raw else raw
    }

    fun refresh() { if (!dragging) { pct = current(); invalidate() } }

    /** Wert setzen (bubble-card updateEntity). */
    private fun send(q0: Float) {
        val q = (if (invert) 100 - q0 else q0).coerceIn(0f, 100f)
        val d = fromPct(q)
        val data = JSONObject()
        when (dom) {
            "light" -> when (lightType) {
                "hue", "saturation" -> {
                    val hs = a().optJSONArray("hs_color"); val h0 = hs?.optDouble(0) ?: 0.0; val s0 = hs?.optDouble(1) ?: 0.0
                    val force = cfg.optBoolean("hue_force_saturation"); val fv = cfg.optDouble("hue_force_saturation_value", 100.0).coerceIn(0.0, 100.0)
                    val h = if (lightType == "hue") Math.round(q / 100.0 * 360).toDouble() else h0
                    val s = if (lightType == "saturation") Math.round(q.toDouble()).toDouble() else if (force) fv else if (s0 < 10) 100.0 else s0
                    p.callEntity("light.turn_on", id, data.put("hs_color", org.json.JSONArray().put(h).put(s)))
                }
                "white_temp" -> {
                    val lo = a().optDouble("min_color_temp_kelvin", 2000.0); val hi = a().optDouble("max_color_temp_kelvin", 6500.0)
                    val k = (hi - q / 100.0 * (hi - lo)).roundToInt().coerceIn(lo.toInt(), hi.toInt())
                    p.callEntity("light.turn_on", id, data.put("color_temp_kelvin", k))
                }
                else -> {
                    var b = if (hasMinMax()) Math.round(255 * d / 100).toInt() else Math.round(255 * q / 100.0).toInt()
                    if (!cfg.optBoolean("allow_light_slider_to_0") && !tapToSlide && b < 3) b = 3
                    data.put("brightness", b)
                    if (cfg.optBoolean("light_transition")) data.put("transition", (cfg.optDouble("light_transition_time", 500.0).takeIf { !it.isNaN() } ?: 500.0) / 1000)
                    p.callEntity("light.turn_on", id, data)
                }
            }
            "media_player" -> p.callEntity("media_player.volume_set", id, data.put("volume_level",
                ((if (hasMinMax() || cfg.has("min_volume") || cfg.has("max_volume")) d / 100 else q / 100.0)).coerceIn(0.0, 1.0)))
            "cover" -> { val n = (if (hasMinMax()) d else q.toDouble()).roundToInt()
                if (cfg.optString("cover_slider_type") == "tilt_position") p.callEntity("cover.set_cover_tilt_position", id, data.put("tilt_position", n))
                else p.callEntity("cover.set_cover_position", id, data.put("position", n)) }
            "input_number", "number" -> p.callEntity("$dom.set_value", id, data.put("value", d))
            "fan" -> p.callEntity("fan.set_percentage", id, data.put("percentage", (if (hasMinMax()) d else q.toDouble()).roundToInt()))
            "climate" -> p.callEntity("climate.set_temperature", id, data.put("temperature", Math.round(d * 10) / 10.0))
        }
    }

    private fun pctAt(x: Float, y: Float): Float {
        val v = orient == "top" || orient == "bottom"
        var q = if (v) y / height * 100 else x / width * 100
        if (orient == "right" || orient == "bottom") q = 100 - q
        return q.coerceIn(0f, 100f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (readOnly) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false; startPct = pct; parent.requestDisallowInterceptTouchEvent(true); return true }
            MotionEvent.ACTION_MOVE -> {
                val v = orient == "top" || orient == "bottom"
                val d = if (v) abs(e.y - downY) else abs(e.x - downX)
                if (!dragging && d > slop) dragging = true
                if (dragging) {
                    pct = if (relative) {
                        val delta = if (v) (e.y - downY) / height * 100 else (e.x - downX) / width * 100
                        (startPct + (if (orient == "right" || orient == "bottom") -delta else delta)).coerceIn(0f, 100f)
                    } else pctAt(e.x, e.y)
                    invalidate()
                    val now = System.currentTimeMillis()
                    if (live && now - lastSent > 200) { lastSent = now; send(pct) }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) { dragging = false; send(pct); invalidate() }
                else if (tapToSlide) { pct = pctAt(e.x, e.y); send(pct); invalidate() }
                else onTap?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; refresh() }
        }
        return true
    }

    /** Wert mit so vielen Nachkommastellen wie die Schrittweite (step 1 → „50“, 0,5 → „50,5“). */
    private fun stepFmt(v: Double): String {
        val step = cfg.optDouble("step", a().optDouble("step", if (dom == "climate") a().optDouble("target_temp_step", 0.5) else 1.0))
        val dec = step.toBigDecimal().stripTrailingZeros().scale().coerceIn(0, 3)
        return String.format(I18n.locale, "%.${dec}f", v)
    }

    override fun onDraw(c: Canvas) {
        val st = st()
        val light = dom == "light" && lightType == "brightness" && Ha.isActive(st) && !cfg.optBoolean("use_accent_color") && st?.attrs?.optJSONArray("rgb_color") != null
        val col = Theme.parse("var(--bubble-slider-fill-color)") ?: if (light) Ha.activeColor("light", st)
            else if (subSlider && !cfg.optBoolean("use_accent_color")) (Theme.colorOrNull("bubble-accent-color") ?: Theme.colorOrNull("bubble-default-color") ?: run {
                // --bubble-default-color: 0,7 × rgb(0,145,255) + 0,3 × --primary-background-color (HA-Messung 22.11.2026: rgb(5,107,184))
                val pb = Theme.colorOrNull("primary-background-color") ?: if (Theme.dark) Color.rgb(17, 17, 17) else Color.WHITE
                Color.rgb((0.3 * Color.red(pb)).roundToInt(), (0.7 * 145 + 0.3 * Color.green(pb)).roundToInt(), (0.7 * 255 + 0.3 * Color.blue(pb)).roundToInt().coerceAtMost(255))
            })
            else BubbleButton.accentColor()
        paint.color = col; paint.alpha = if (light) (255 * 0.7f).toInt() else 255
        val w = width.toFloat(); val h = height.toFloat(); val f = pct / 100f
        val r = when (orient) {
            "right" -> RectF(w - w * f, 0f, w, h)
            "top" -> RectF(0f, 0f, w, h * f)
            "bottom" -> RectF(0f, h - h * f, w, h)
            else -> RectF(0f, 0f, w * f, h)
        }
        c.drawRect(r, paint)
        // Wert beim Ziehen (bubble-range-value, value-position right/left/center, hidden)
        if ((dragging || showValue) && valuePos != "hidden") {
            val q = if (invert) 100 - pct else pct
            val label = when {
                dom == "light" && lightType == "white_temp" -> "${(a().optDouble("max_color_temp_kelvin", 6500.0) - q / 100.0 * (a().optDouble("max_color_temp_kelvin", 6500.0) - a().optDouble("min_color_temp_kelvin", 2000.0))).roundToInt()} K"
                dom == "light" && lightType == "hue" -> "${(q * 3.6f).roundToInt()}°"
                dom in setOf("input_number", "number", "climate") || hasMinMax() -> stepFmt(fromPct(q)) + (a().optString("unit_of_measurement").let { if (it.isEmpty()) if (dom == "climate") "°" else "" else " $it" })
                else -> "${q.roundToInt()} %"
            }
            text.color = if (subSlider) HaUi.alpha(C.TEXT, 0.8f) else C.TEXT
            if (subSlider) text.textSize = context.dpf(12f)
            val tw = text.measureText(label); val pad = context.dpf(20f)
            val x = when (valuePos) { "left", "inline-start" -> pad; "center" -> (w - tw) / 2; else -> w - tw - pad }
            c.drawText(label, x, h / 2 - (text.descent() + text.ascent()) / 2, text)
        }
    }
}
