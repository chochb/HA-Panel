package io.github.chochb.hapanel

import android.graphics.drawable.StateListDrawable
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs

/** Icon aus dem MDI-Font, optional im getoenten Kreis. */
class IconView(ctx: Context, val sizeDp: Int, circle: Boolean) : TextView(ctx) {
    private val bg = if (circle) GradientDrawable().apply { shape = GradientDrawable.OVAL } else null

    /** card_mod `ha-state-icon` der Karte, in der das Symbol gebaut wird (ab 3.0b6, Issue #25). */
    private val cm: CardMod.IconStyle? = CardMod.icon

    /** --mdc-icon-size aus card_mod in dp (px wie dp, vw/vh relativ zur Bildschirmgröße); null = keine Angabe. */
    val cmSizeDp: Float? = cm?.size?.let { dpOf(ctx, it) }

    /** ab 3.2.1b5 (Card Style Studio): --tile-icon-size (Kreis der Tile) in dp; null = keine Angabe. */
    val cmBoxDp: Float? = cm?.box?.let { dpOf(ctx, it) }

    private fun dpOf(ctx: Context, v: String): Float? {
        val dm = ctx.resources.displayMetrics
        return Regex("^([0-9.]+)(vw|vh)$").find(v.trim())?.let { m -> m.groupValues[1].toFloat() / 100f * (if (m.groupValues[2] == "vw") dm.widthPixels else dm.heightPixels) / dm.density }
            ?: Theme.len(v.trim())
    }

    init {
        typeface = Mdi.typeface
        gravity = Gravity.CENTER
        includeFontPadding = false
        val dm = ctx.resources.displayMetrics
        // --mdc-icon-size: px wie dp, vw/vh relativ zur Bildschirmgröße (in dp)
        val base = cmSizeDp ?: sizeDp.toFloat()
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (circle) base * 0.6f else base)
        if (bg != null) background = bg
        cm?.opacity?.let { alpha = it }
        cm?.glowBlur?.let { b -> if (b > 0f) setShadowLayer(b * dm.density, 0f, 0f, cm.glowColor ?: android.graphics.Color.WHITE) }
        // ab 3.2b6 (Int#40): card_mod-Animation des Symbols; nur Hauptsymbole (nicht Badges, +/- usw.)
        cm?.anim?.let { if (sizeDp >= 24) CardAnims.icon(this, it, cm.glowBlur, cm.glowColor) }
    }

    /** ab 3.2b6 (Int#40): Farbe aus [set] (inkl. card_mod), Grundwert für Farbanimationen. */
    var baseColor: Int = C.TEXT
        private set

    /** Fremdsymbol (ios:, phu: …) aus der Integration; wird in onDraw gezeichnet statt als Zeichen. */
    private var shape: CustomIcons.Shape? = null

    /** Hintergrund ohne Tönung (z. B. bubble-icon-background-color); null = C.BTN. */
    var neutralBg: Int? = null

    /** Hintergrund als abgerundetes Rechteck mit diesem Radius (dp) statt Kreis, z. B. bubble-icon-border-radius. */
    fun bgRadius(dp: Float?) {
        val b = bg ?: return
        if (dp == null || dp >= sizeDp / 2f) { b.shape = GradientDrawable.OVAL } else { b.shape = GradientDrawable.RECTANGLE; b.cornerRadius = context.dpf(dp) }
    }

    fun set(icon: String?, color: Int, tint: Boolean = true) {
        val before = shape
        shape = CustomIcons.shape(icon)
        if ((before == null) != (shape == null)) requestLayout()
        text = if (shape != null) "" else Mdi.glyph(icon) ?: run {
            if (!icon.isNullOrEmpty()) Icons.logMissing(icon)
            Mdi.glyph("mdi:circle-outline")
        }
        val c = cm?.color ?: color
        baseColor = c
        setTextColor(c)
        bg?.setColor(if (tint) (c and 0x00FFFFFF) or 0x33000000 else neutralBg ?: C.BTN)
    }

    /** Ohne Text wuerde WRAP_CONTENT 0 ergeben: Fremdsymbol so gross messen wie ein MDI-Zeichen. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (shape == null) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val fm = paint.fontMetrics
        val w = kotlin.math.ceil(textSize).toInt() + paddingLeft + paddingRight
        val h = kotlin.math.ceil(fm.descent - fm.ascent).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(maxOf(w, suggestedMinimumWidth), widthMeasureSpec), resolveSize(maxOf(h, suggestedMinimumHeight), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        shape?.draw(canvas, width / 2f, height / 2f, textSize, currentTextColor)
    }

    fun lp(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(context.dpi(sizeDp), context.dpi(sizeDp))
}

fun iconButton(ctx: Context, icon: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
    typeface = Mdi.typeface
    text = Mdi.glyph(icon)
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
    setTextColor(C.TEXT)
    gravity = Gravity.CENTER
    includeFontPadding = false
    background = pressBg(ctx, C.BTN, C.BTN_ACTIVE)
    isClickable = true
    setOnClickListener { onClick() }
}

fun buttonRow(ctx: Context, views: List<View>): LinearLayout = LinearLayout(ctx).apply {
    orientation = LinearLayout.HORIZONTAL
    views.forEachIndexed { i, v ->
        addView(v, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = ctx.dpi(6) })
    }
}

/** Waagerechter Regler: Ziehen oder Tippen, Wert wird beim Loslassen gemeldet. */
@SuppressLint("ClickableViewAccessibility")
class Slider(ctx: Context, private val onCommit: (Float) -> Unit) : View(ctx) {
    var color = C.ACCENT
    private var frac = 0f
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val rect = RectF()
    private val clip = Path()
    private val radius = ctx.dpf(10f)
    private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.BTN }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(f: Float) {
        if (dragging) return
        frac = f.coerceIn(0f, 1f); invalidate()
    }

    override fun onDraw(c: Canvas) {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawRoundRect(rect, radius, radius, pTrack)
        if (frac > 0f) {
            clip.reset(); clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            pFill.color = color; pFill.alpha = 200
            c.drawRect(0f, 0f, width * frac, height.toFloat(), pFill)
            c.restore()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(e.x - downX)
                if (!dragging && dx > slop && dx > abs(e.y - downY)) {
                    dragging = true; parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) { frac = (e.x / width).coerceIn(0f, 1f); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging || (abs(e.x - downX) < slop && abs(e.y - downY) < slop)) {
                    frac = (e.x / width).coerceIn(0f, 1f); invalidate()
                    dragging = false
                    onCommit(frac)
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }
}

/**
 * tap/hold/double_tap-Aktionen einer Karte an eine View haengen. prefix "icon_" fuer Tile-Icons.
 * Mit double_tap wartet ein Tipp kurz (wie im HA-Frontend).
 */
@SuppressLint("ClickableViewAccessibility")
fun attachActions(v: View, p: Panel, card: JSONObject, entity: String?, defTap: String, prefix: String = "", defHold: String = "more-info",
                  onTap: (() -> Unit)? = null, pressTarget: View? = null) {
    val tap = card.optJSONObject(prefix + "tap_action")
    // onTap: eigenes Standard-Tippen (z. B. Auswahlliste), nur ohne konfigurierte tap_action
    val tapFn0: () -> Unit = if (onTap != null && tap == null) onTap else { { p.run(tap, entity, defTap, card) } }
    // navigate builds the next page on the UI thread (seconds on the X2): first let the pressed state show
    val tapFn: () -> Unit = if (p.actionOf(tap, defTap) == "navigate") { {
        val t = pressTarget ?: v
        t.isPressed = true
        v.postDelayed({ tapFn0(); t.isPressed = false }, 90)
    } } else tapFn0
    val hold = card.optJSONObject(prefix + "hold_action")
    val dbl = card.optJSONObject(prefix + "double_tap_action")
    val hasDbl = p.actionOf(dbl, "none") != "none"
    val gd = GestureDetector(v.context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!hasDbl) tapFn()
            return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (hasDbl) tapFn()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (hasDbl) p.run(dbl, entity, "none", card)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            p.run(hold, entity, defHold, card)
        }
    })
    v.isClickable = true
    v.setOnTouchListener { view, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> (pressTarget ?: view).isPressed = true
            // keep the pressed state a moment so a quick tap is visible (like the ripple in the browser)
            MotionEvent.ACTION_UP -> view.postDelayed({ (pressTarget ?: view).isPressed = false }, 120)
            MotionEvent.ACTION_CANCEL -> (pressTarget ?: view).isPressed = false
        }
        gd.onTouchEvent(e)
        true
    }
}

/** Hintergrund wie ha-card: Farbe, Rahmen (ha-card-border-*), Radius (ha-card-border-radius); gedrueckt mit Ripple. */
fun cardBg(ctx: Context, fill: Int = C.TILE, border: Boolean = true, radiusDp: Float? = null): StateListDrawable =
    StateListDrawable().apply {
        val pressed = cardShape(ctx, over(fill, C.TEXT, 0.12f), border, radiusDp)
        val normal = cardShape(ctx, fill, border, radiusDp)
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        addState(intArrayOf(), normal)
        // ab 3.2b6 (Int#40): CardSurface hat keinen ConstantState → DrawableContainer gibt seine Kinder nicht heraus;
        // für card_mod-Animationen hier merken
        listOf(normal, pressed).filterIsInstance<CardSurface>().takeIf { it.isNotEmpty() }?.let { CardSurface.children[this] = it }
    }

/** Fläche nach den card-mod-Stilen des Themes (Ziel und dessen ::before), siehe [ThemeCss]. */
class CmSurface(val fill: Int, val border: Boolean, val shadows: List<Shadows.Shadow>, val glass: Boolean,
                val borderWidth: Float? = null, val borderColor: Int? = null,
                val grad: Backdrop.Grad? = null, val borderDash: Int = 0)

/**
 * card-mod des Themes auf eine Fläche anwenden: `background` (Farbe, none/transparent), `border: none`, `box-shadow`,
 * `backdrop-filter: none`; eine ::before-Ebene (nur mit `content` ≠ none) legt Tönung, Innenschatten und Glas darüber.
 */
fun cardMod(target: String, fill: Int, border: Boolean, shadows: List<Shadows.Shadow>): CmSurface {
    fun bg(v: String): Int? = when (v) { "none", "transparent" -> Color.TRANSPARENT; else -> Theme.parse(v) }
    var f = fill; var b = border; var sh = shadows; var glass: Boolean? = null
    var grad: Backdrop.Grad? = null
    ThemeCss.prop(target, "background")?.let { v ->
        bg(v)?.let { f = it } ?: run {
            // linear-gradient (card_mod, HP-126): erste Farbe als Fläche für andere Aufrufer, Verlauf zeichnet CardSurface
            Backdrop.parse(v).grad?.let { g -> grad = g; f = g.colors.first() }
        }
    }
    var bw: Float? = null; var bc: Int? = null; var dash = 0
    // border: none | 0 | <breite> <stil> <farbe> (HP-126), dazu border-width/border-color
    ThemeCss.prop(target, "border")?.let { v ->
        if (v == "none" || v.startsWith("0")) b = false
        else for (part in v.split(Regex("\\s+(?![^(]*\\))"))) {
            if (part.firstOrNull()?.let { it.isDigit() || it == '.' } == true) bw = Theme.len(part)
            else if (part in BORDER_STYLES) dash = dashOf(part)
            else Theme.parse(part)?.let { bc = it }
        }
    }
    ThemeCss.prop(target, "border-width")?.let { Theme.len(it.trim().split(Regex("\\s+")).first()) }?.let { bw = it; if (it <= 0f) b = false }
    ThemeCss.prop(target, "border-color")?.let { Theme.parse(it) }?.let { bc = it }
    ThemeCss.prop(target, "border-style")?.trim()?.let { if (it == "none") b = false else dash = dashOf(it) }
    ThemeCss.prop(target, "box-shadow")?.let { sh = Shadows.parse(it) }
    ThemeCss.prop(target, "backdrop-filter")?.let { glass = it != "none" }
    val content = ThemeCss.prop("$target::before", "content")
    if (content != null && content != "none") {
        ThemeCss.prop("$target::before", "background")?.let { v -> bg(v)?.let { t -> f = over(f, t, 1f) } }
        ThemeCss.prop("$target::before", "box-shadow")?.let { sh = sh + Shadows.parse(it) }
        ThemeCss.prop("$target::before", "backdrop-filter")?.let { if (it != "none") glass = true }
    }
    return CmSurface(f, b, sh, (glass ?: true) && Backdrop.glass(f), bw, bc, grad, dash)
}

/** Rahmenstil: 0 durchgehend, 1 gestrichelt, 2 gepunktet. */
private fun dashOf(style: String): Int = when (style) { "dashed" -> 1; "dotted" -> 2; else -> 0 }

private val BORDER_STYLES = setOf("solid", "dashed", "dotted", "double", "groove", "ridge", "inset", "outset", "hidden")

fun cardShape(ctx: Context, fill0: Int = C.TILE, border0: Boolean = true, radiusDp: Float? = null): android.graphics.drawable.Drawable {
    val cm = cardMod("ha-card", fill0, border0, Shadows.card())
    // border-radius aus den card-mod-Stilen des Themes (ha-card), wenn der Aufrufer keinen eigenen Radius vorgibt
    // ab 3.4.5b4 (#86): in custom:stack-in-card ohne Hintergrund, Schatten und Radius (Rahmen bleibt wie im Original)
    val bare = StackInCard.current
    val dropBg = StackInCard.dropBackground()
    @Suppress("NAME_SHADOWING") val radiusDp = if (bare?.radius == true) 0f
        else radiusDp ?: ThemeCss.prop("ha-card", "border-radius")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.let { Theme.len(it) }
    val fill = if (dropBg) Color.TRANSPARENT else cm.fill
    val border = cm.border
    val glass = cm.glass && !dropBg
    val shadows = if (bare?.shadow == true) emptyList() else cm.shadows
    val bw = if (border) cm.borderWidth ?: Theme.cardBorderWidth() else 0f
    val bc = cm.borderColor ?: Theme.cardBorderColor()
    // ab 3.2b6 (Int#40): mit card_mod-Animation an ha-card immer CardSurface (Schatten/Rahmen/Fläche animierbar)
    val animated = CardAnims.buildingAnimated || ThemeCss.prop("ha-card", "animation") != null || ThemeCss.prop("ha-card", "animation-name") != null
    if (glass || shadows.isNotEmpty() || cm.grad != null || cm.borderDash != 0 || animated) {
        val dm = ctx.resources.displayMetrics
        return CardSurface(fill, ctx.dpf(radiusDp ?: Theme.cardRadius()),
            if (bw > 0f) Math.max(1, (bw * dm.density + 0.5f).toInt()) else 0, bc, shadows, dm.density, glass, cm.grad, cm.borderDash)
    }
    return GradientDrawable().apply {
        setColor(fill)
        cornerRadius = ctx.dpf(radiusDp ?: Theme.cardRadius())
        if (bw > 0f) setStroke(Math.max(1, (bw * ctx.resources.displayMetrics.density + 0.5f).toInt()), bc)
    }
}


/**
 * Kopfzeile wie ha-card `.card-header`: --ha-card-header-font-size (2xl), --ha-card-header-color, Stärke normal,
 * letter-spacing −0.012em, line-height condensed, padding space-5 space-4 space-6.
 */
fun cardHeader(ctx: Context, title: String): TextView = TextView(ctx).apply {
    text = title
    haFont("var(--ha-card-header-font-size, var(--ha-font-size-2xl))", 24f, "var(--ha-font-weight-normal)")
    setTextColor(Theme.parse("var(--ha-card-header-color, var(--primary-text-color))") ?: C.TEXT)
    letterSpacing = -0.012f
    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
    setPadding(ctx.space(4), ctx.space(5), ctx.space(4), ctx.space(6))
    haLine("var(--ha-line-height-condensed)")
}
