package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/**
 * Bedienelemente der HA-Kachelfunktionen (ha-control-*), Masse aus dem HA-Frontend:
 * Hoehe 42 dp, Radius 12 dp, Tastenabstand 12 dp, Hintergrund = Farbe mit 20 % Deckkraft.
 */
object HaUi {
    const val HEIGHT = 42
    /** --feature-border-radius: ha-card-features-border-radius bzw. ha-border-radius-lg (HA-Standard 12). */
    val RADIUS: Float get() = Theme.px("ha-card-features-border-radius") ?: Theme.px("ha-border-radius-lg") ?: 12f
    const val GAP = 12
    /** --disabled-color */
    val DISABLED: Int get() = C.DISABLED

    fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a * 255).toInt() shl 24)
    /** ab 2.29b3 (HP-105): Deckkraft wie CSS opacity auf eine Farbe mit eigenem Alpha (z. B. rgba(208,208,208,0.5) × 0,2). */
    fun mul(c: Int, a: Float) = alpha(c, (c ushr 24) / 255f * a)

    /** ha-control-button: --control-button-background-color (Standard disabled-color) mit --control-button-background-opacity (0,2). */
    val BUTTON: Int get() = Theme.color("control-button-background-color", DISABLED)
    val BUTTON_A: Float get() = Theme.raw("control-button-background-opacity")?.let { Theme.expand(it, 0).trim().toFloatOrNull() } ?: 0.2f
    /** ha-control-select: --control-select-background mit --control-select-background-opacity. */
    val SELECT: Int get() = Theme.color("control-select-background", DISABLED)
    val SELECT_A: Float get() = Theme.raw("control-select-background-opacity")?.let { Theme.expand(it, 0).trim().toFloatOrNull() } ?: 0.2f

    /**
     * Abgerundeter Zuschnitt über die View-Outline statt Canvas.clipPath (2.10): clipPath mit Pillenform
     * (Radius >= halbe Höhe, z. B. Theme visionos) lässt auf Android 8.1 (X2, Stencil-Clip) mittig eine
     * 1-px-Zeile frei → waagerechter Strich durch den Regler. Radius auf halbe Kante begrenzt.
     */
    fun clipRound(v: View, radiusPx: () -> Float) {
        v.clipToOutline = true
        v.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, view.width, view.height, minOf(radiusPx(), minOf(view.width, view.height) / 2f))
            }
        }
    }

    fun rounded(ctx: Context, color: Int, r: Float = RADIUS) = GradientDrawable().apply {
        setColor(color); cornerRadius = ctx.dpf(r)
    }

    /** Hintergrund mit Druckzustand (HA: Ripple, hier hellere Flaeche). */
    fun pressable(ctx: Context, base: Int, a: Float = 0.2f) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(ctx, alpha(base, (a + 0.15f).coerceAtMost(1f))))
        addState(intArrayOf(), rounded(ctx, alpha(base, a)))
    }

    /** Symbol als View (MDI-Zeichen oder Fremdsymbol), ohne Kreis. */
    fun iconText(ctx: Context, icon: String, sizeDp: Float = 20f, col: Int = C.TEXT): IconView =
        IconView(ctx, sizeDp.toInt(), false).apply { set(icon, col, false) }

    fun label(ctx: Context, s: String, sp: Float = 14f, col: Int = C.TEXT, medium: Boolean = true) = TextView(ctx).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp); setTextColor(col); gravity = Gravity.CENTER
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /**
     * Aussehen einer ha-control-button (ab 3.4.4b4, #83): Fläche und Symbolfarbe, deaktiviert eigene Werte aus
     * `hp-disabled-control-button-*` (card_mod/UIX `.button:disabled`), sonst blasses Symbol wie bisher.
     */
    class ButtonLook(val bg: Int, val bgA: Float, val fg: Int, val disBg: Int?, val disBgA: Float?, val disFg: Int?)

    fun buttonLook(): ButtonLook {
        fun num(n: String) = Theme.raw(n)?.let { Theme.expand(it, 0).trim().toFloatOrNull() }
        val dBg = Theme.colorOrNull("hp-disabled-control-button-background-color"); val dA = num("hp-disabled-control-button-background-opacity")
        return ButtonLook(BUTTON, BUTTON_A, Theme.color("control-button-icon-color", C.TEXT),
            dBg, dA, Theme.colorOrNull("hp-disabled-control-button-icon-color"))
    }

    /** ha-control-button: Symbol oder Text auf grauer Flaeche (20 %). */
    fun button(ctx: Context, icon: String?, text: String? = null, onClick: () -> Unit): TextView {
        val look = buttonLook()
        return (if (icon != null) iconText(ctx, icon, 20f, look.fg) else label(ctx, text ?: "", 14f, look.fg)).apply {
            background = pressable(ctx, look.bg, look.bgA); isClickable = true
            tag = look
            setOnClickListener { onClick() }
        }
    }

    /** ha-control-button-group: Tasten gleich breit, 12 dp Abstand. */
    fun group(ctx: Context, views: List<View>) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = ctx.dpi(GAP) }) }
    }

    /** Auswahlliste als Dialog (ersetzt das HA-Dropdown-Menue). */
    /** Aussehen einer Auswahlliste: Fläche, Radius der Liste und der Einträge, Farbe des gewählten Eintrags (null = Standard). */
    class ListStyle(val background: Int, val radiusDp: Float, val itemRadiusDp: Float, val selected: Int?)

    fun choose(ctx: Context, title: String, labels: List<String>, icons: List<String?>, selected: Int, style: ListStyle? = null, onPick: (Int) -> Unit) {
        val act = ctx as? android.app.Activity
        if (style == null && act != null) { chooseHa(act, title, labels, icons, selected, onPick); return }
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dpi(8), 0, ctx.dpi(8)) }
        col.addView(label(ctx, title, 16f).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(20), 0, ctx.dpi(20), 0) },
            LinearLayout.LayoutParams(MATCH, ctx.dpi(48)))
        labels.forEachIndexed { i, l ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(20), 0, ctx.dpi(20), 0)
                background = if (i != selected) null
                    else if (style?.selected != null) rounded(ctx, style.selected, style.itemRadiusDp)
                    else ColorDrawable(alpha(C.TEXT, 0.08f))
                isClickable = true
                setOnClickListener { d.dismiss(); onPick(i) }
            }
            icons.getOrNull(i)?.let { row.addView(iconText(ctx, it, 20f, C.DIM), LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.dpi(16) }) }
            row.addView(label(ctx, l, 14f, C.TEXT, false).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (i == selected) row.addView(iconText(ctx, "mdi:check", 20f, C.TEXT))
            col.addView(row, LinearLayout.LayoutParams(MATCH, ctx.dpi(48)).apply { if (style != null) { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) } })
        }
        val sv = ScrollView(ctx).apply { background = rounded(ctx, style?.background ?: C.DIALOG, style?.radiusDp ?: 16f); addView(col) }
        d.setContentView(sv)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((ctx.resources.displayMetrics.widthPixels * 0.8).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
        d.setCanceledOnTouchOutside(true)
        d.show()
    }

    /** Auswahl im HA-Dialog: Einträge wie ha-list-item (48 hoch, Symbol 24, Text m), gewählter mit Haken und Fläche. */
    private fun chooseHa(act: android.app.Activity, title: String, labels: List<String>, icons: List<String?>, selected: Int, onPick: (Int) -> Unit) {
        val d = HaDialog(act, title)
        d.content.setPadding(0, act.space(2), 0, act.space(2))
        labels.forEachIndexed { i, l ->
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(act.space(6), 0, act.space(6), 0)
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(alpha(C.TEXT, 0.12f)),
                    if (i == selected) ColorDrawable(alpha(C.PRIMARY, 0.12f)) else null, ColorDrawable(Color.WHITE))
                isClickable = true
                setOnClickListener { d.dismiss(); onPick(i) }
            }
            icons.getOrNull(i)?.let { row.addView(iconText(act, it, 20f, C.DIM), LinearLayout.LayoutParams(act.dpi(24), act.dpi(24)).apply { marginEnd = act.space(4) }) }
            row.addView(TextView(act).apply { text = l; haFont("m", 14f); setTextColor(if (i == selected) C.PRIMARY else C.TEXT); maxLines = 2 }, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (i == selected) row.addView(iconText(act, "mdi:check", 20f, C.PRIMARY))
            d.content.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { }.also { row.minimumHeight = act.dpi(48) })
        }
        d.dialog.setCanceledOnTouchOutside(true)
        d.show()
    }
}

/** ha-control-select: Segmente, das gewaehlte in der Funktionsfarbe. */
class HaSegmented(ctx: Context) : LinearLayout(ctx) {
    init {
        orientation = HORIZONTAL
        background = HaUi.rounded(ctx, HaUi.alpha(HaUi.SELECT, HaUi.SELECT_A))
    }

    /** Farbe nicht gewählter Segmente: `color` an ha-control-select (card_mod/UIX, ab 3.4.4b4 #83), sonst Textfarbe. */
    private val fg = Theme.color("hp-control-select-color", C.TEXT)

    /** options: (Wert, Symbol, Text) */
    fun set(options: List<Triple<String, String?, String>>, selected: String?, colorOf: (String) -> Int, onPick: (String) -> Unit) {
        removeAllViews()
        for ((v, icon, text) in options) {
            val sel = v == selected
            val o = (if (icon != null) HaUi.iconText(context, icon) else HaUi.label(context, text)).apply {
                setTextColor(if (sel) Color.WHITE else fg)
                background = if (sel) HaUi.rounded(context, colorOf(v)) else null
                isClickable = true
                setOnClickListener { if (!sel) onPick(v) }
                contentDescription = text
            }
            addView(o, LayoutParams(0, MATCH, 1f))
        }
    }
}

/** ha-control-select-menu: Feld mit Symbol, Bezeichnung und Wert; Tippen oeffnet die Auswahl. */
class HaSelectMenu(ctx: Context, private val title: String) : LinearLayout(ctx) {
    private val icon = HaUi.iconText(ctx, "mdi:circle-outline")
    private val name = HaUi.label(ctx, title, 12f, C.TEXT, false).apply { gravity = Gravity.START; letterSpacing = 0.03f }
    private val value = HaUi.label(ctx, "", 14f, C.TEXT, false).apply { gravity = Gravity.START }
    private var opts: List<Triple<String, String?, String>> = emptyList()
    private var sel: String? = null
    private var pick: (String) -> Unit = {}

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = HaUi.pressable(ctx, HaUi.BUTTON, HaUi.BUTTON_A)
        setPadding(ctx.dpi(10), ctx.dpi(6), ctx.dpi(10), ctx.dpi(6))
        addView(icon, LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.dpi(10) })
        val col = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL; addView(name); addView(value) }
        addView(col, LayoutParams(0, WRAP, 1f))
        addView(HaUi.iconText(ctx, "mdi:menu-down", 20f, C.DIM))
        isClickable = true
        setOnClickListener {
            if (opts.isEmpty()) return@setOnClickListener
            HaUi.choose(ctx, title, opts.map { it.third }, opts.map { it.second }, opts.indexOfFirst { it.first == sel }) { i -> pick(opts[i].first) }
        }
    }

    fun set(options: List<Triple<String, String?, String>>, selected: String?, fallbackIcon: String, onPick: (String) -> Unit) {
        opts = options; sel = selected; pick = onPick
        val cur = options.firstOrNull { it.first == selected }
        icon.set(cur?.second ?: fallbackIcon, C.TEXT, false)
        value.text = cur?.third ?: selected ?: "–"
    }
}

/** ha-control-number-buttons: Minus, Wert, Plus. */
class HaNumberButtons(ctx: Context, onStep: (Int) -> Unit) : LinearLayout(ctx) {
    val value = HaUi.label(ctx, "–", 14f)
    val minus = HaUi.iconText(ctx, "mdi:minus").apply { isClickable = true; background = HaUi.pressable(ctx, HaUi.BUTTON, 0f); setOnClickListener { onStep(-1) } }
    val plus = HaUi.iconText(ctx, "mdi:plus").apply { isClickable = true; background = HaUi.pressable(ctx, HaUi.BUTTON, 0f); setOnClickListener { onStep(1) } }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = HaUi.rounded(ctx, HaUi.alpha(HaUi.SELECT, HaUi.SELECT_A))
        addView(minus, LayoutParams(ctx.dpi(HaUi.HEIGHT), MATCH))
        addView(value, LayoutParams(0, WRAP, 1f))
        addView(plus, LayoutParams(ctx.dpi(HaUi.HEIGHT), MATCH))
    }
}

/** ha-control-switch: Schalter ueber die ganze Breite, Knopf zeigt den Zustand. */
@SuppressLint("ViewConstructor")
class HaSwitch(ctx: Context, private val onIcon: String, private val offIcon: String, private val onToggle: () -> Unit) : View(ctx) {
    var color = StateColor.ICON
        set(v) { field = v; invalidate() }
    var checked = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Mdi.typeface; textAlign = Paint.Align.CENTER; color = Color.WHITE }
    private val r = RectF()

    init { isClickable = true; setOnClickListener { onToggle() } }

    override fun onDraw(c: Canvas) {
        val rad = context.dpf(HaUi.RADIUS)
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        p.color = HaUi.alpha(color, 0.2f); c.drawRoundRect(r, rad, rad, p)
        val half = width / 2f
        if (checked) r.set(half, 0f, width.toFloat(), height.toFloat()) else r.set(0f, 0f, half, height.toFloat())
        p.color = color; c.drawRoundRect(r, rad, rad, p)
        tp.textSize = context.dpf(20f)
        val fm = tp.fontMetrics
        c.drawText(Mdi.glyph(if (checked) onIcon else offIcon) ?: "", r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, tp)
    }
}

/**
 * ha-control-slider: Flaeche in Funktionsfarbe (20 %), Fuellung in voller Farbe, Griff als heller Strich.
 * gradient != null: Farbverlauf als Hintergrund (Farbtemperatur), dann nur Griff.
 */
@SuppressLint("ClickableViewAccessibility")
class HaSlider(ctx: Context, private val onCommit: (Float) -> Unit) : View(ctx) {
    var color = StateColor.ICON
        set(v) { field = v; invalidate() }
    var gradient: IntArray? = null
        set(v) { field = v; shader = null; invalidate() }
    var onDrag: ((Float) -> Unit)? = null
    /** Senkrecht (Detail-Dialog): füllt von unten, Griff waagerecht. */
    var vertical = false
    /** Eckenradius in dp (Kacheln 12, großer Regler im Dialog 36). */
    var radiusDp = HaUi.RADIUS
    /** Griff auch bei 0 (ha-control-slider show-handle), z. B. Rollo-Position (ab 3.0b9, #25). */
    var showHandle = false
    /** ab 3.3.6b4: ha-control-slider mode="cursor" – kein Füllbalken, weißer Cursor (Breite Höhe/4) mit Strich in secondary-text. */
    var cursor = false
    /** ab 3.3.6b4: Lamellen von links nach rechts (Breite je Lamelle 0..1), in der Zustandsfarbe mit Deckkraft 0,6 (cover-tilt-position). */
    var slats: FloatArray? = null
        set(v) { field = v; invalidate() }
    private var frac = 0f
    private var dragging = false
    private var downX = 0f; private var downY = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val rect = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shader: Shader? = null

    init { HaUi.clipRound(this) { context.dpf(if (vertical) radiusDp else HaUi.RADIUS) } }

    fun set(f: Float) { if (dragging) return; frac = f.coerceIn(0f, 1f); invalidate() }

    override fun onDraw(c: Canvas) {
        if (vertical) return drawVertical(c)
        val rad = context.dpf(HaUi.RADIUS)
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        if (cursor) return drawCursor(c, rad)
        c.save()
        val g = gradient
        if (g != null) {
            if (shader == null) shader = LinearGradient(0f, 0f, width.toFloat(), 0f, g, null, Shader.TileMode.CLAMP)
            p.shader = shader; c.drawRect(rect, p); p.shader = null
        } else {
            p.color = HaUi.mul(color, 0.2f); c.drawRect(rect, p)
            // ha-control-slider .slider-track-bar: Ende gerundet mit min(--control-slider-border-radius, --ha-border-radius-md)
            val br = minOf(rad, context.dpf(Theme.len("var(--ha-border-radius-md)") ?: 8f))
            p.color = color; c.drawRoundRect(-br, 0f, width * frac, height.toFloat(), br, br, p)
        }
        c.restore()
        // Griff: 4 dp breiter Strich, Abstand = Hoehe/8 zum Ende der Fuellung
        val hw = context.dpf(4f); val m = height / 8f
        val x = if (g != null) (width * frac).coerceIn(m + hw / 2, width - m - hw / 2) else (width * frac - m - hw / 2).coerceAtLeast(m + hw / 2)
        if (g != null || showHandle || frac > 0f) {
            p.color = if (g != null) Color.WHITE else HaUi.alpha(Color.WHITE, 0.9f)
            rect.set(x - hw / 2, height * 0.25f, x + hw / 2, height * 0.75f)
            c.drawRoundRect(rect, hw, hw, p)
        }
    }

    private fun drawCursor(c: Canvas, rad: Float) {
        p.color = HaUi.mul(color, 0.2f); c.drawRect(rect, p)
        slats?.let { sl ->
            val cell = width.toFloat() / sl.size
            p.color = HaUi.mul(color, 0.6f)
            sl.forEachIndexed { j, w -> val sw = cell * w; val x0 = j * cell + (cell - sw) / 2; c.drawRect(x0, 0f, x0 + sw, height.toFloat(), p) }
        }
        val cs = height / 4f; val left = frac * (width - cs)
        p.color = Color.WHITE
        rect.set(left, 0f, left + cs, height.toFloat()); c.drawRoundRect(rect, minOf(rad, context.dpf(4f)), minOf(rad, context.dpf(4f)), p)
        val hs = context.dpf(4f)
        p.color = Theme.color("secondary-text-color", 0xFF727272.toInt())
        rect.set(left + cs / 2 - hs / 2, height * 0.25f, left + cs / 2 + hs / 2, height * 0.75f); c.drawRoundRect(rect, hs, hs, p)
    }

    /** Wie oben, gedreht: Füllung von unten, Verlauf von unten (Anfang) nach oben, Griff als waagerechter Strich. */
    private fun drawVertical(c: Canvas) {
        val rad = context.dpf(radiusDp)
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        c.save()
        val g = gradient
        val top = height * (1 - frac)
        if (g != null) {
            if (shader == null) shader = LinearGradient(0f, height.toFloat(), 0f, 0f, g, null, Shader.TileMode.CLAMP)
            p.shader = shader; c.drawRect(rect, p); p.shader = null
        } else {
            p.color = HaUi.mul(color, 0.2f); c.drawRect(rect, p)
            val br = minOf(rad, context.dpf(Theme.len("var(--ha-border-radius-md)") ?: 8f))
            p.color = color; c.drawRoundRect(0f, top, width.toFloat(), height.toFloat() + br, br, br, p)
        }
        c.restore()
        val hw = context.dpf(4f); val m = width / 8f
        val y = if (g != null) top.coerceIn(m + hw / 2, height - m - hw / 2) else (top + m + hw / 2).coerceAtMost(height - m - hw / 2)
        if (g != null || showHandle || frac > 0f) {
            p.color = if (g != null) Color.WHITE else HaUi.alpha(Color.WHITE, 0.9f)
            rect.set(width * 0.25f, y - hw / 2, width * 0.75f, y + hw / 2)
            c.drawRoundRect(rect, hw, hw, p)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); shader = null }

    private fun touchFrac(e: MotionEvent) = if (vertical) (1 - e.y / height).coerceIn(0f, 1f) else (e.x / width).coerceIn(0f, 1f)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (vertical) return verticalTouch(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(e.x - downX)
                if (!dragging && dx > slop && dx > abs(e.y - downY)) { dragging = true; parent.requestDisallowInterceptTouchEvent(true) }
                if (dragging) { frac = (e.x / width).coerceIn(0f, 1f); onDrag?.invoke(frac); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging || (abs(e.x - downX) < slop && abs(e.y - downY) < slop)) {
                    frac = (e.x / width).coerceIn(0f, 1f); invalidate(); dragging = false; onCommit(frac)
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun verticalTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false; parent.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                val dy = abs(e.y - downY)
                if (!dragging && dy > slop) dragging = true
                if (dragging) { frac = touchFrac(e); onDrag?.invoke(frac); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging || (abs(e.x - downX) < slop && abs(e.y - downY) < slop)) { frac = touchFrac(e); invalidate(); onCommit(frac) }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }
}
