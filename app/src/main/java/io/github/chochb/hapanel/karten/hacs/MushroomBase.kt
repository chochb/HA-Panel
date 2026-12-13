package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Mushroom 5 (lovelace-mushroom v5.3.0), gemeinsame Teile:
 * - mushroom-card: Inhalt (state-item) und darunter .actions (Abstand 12, Höhe 42, Radius 12); layout horizontal:
 *   Steuerung rechts in der Zeile (Höhe 36 = --icon-size, Abstand 10).
 * - state-item: Abstand 10 (--spacing), Symbol 36 (--icon-size) rund, Fläche aktiv 20 % der Farbe, ohne Farbe 5 % Text,
 *   inaktiv --rgb-disabled 20 %; Name 14/500 (Zeile 20), Zustand 12/400 (Zeile 16); vertical: Symbol oben, Text mittig.
 * - Badge (16, rund) oben rechts −3: nicht verfügbar → mdi:help auf Warnfarbe.
 * - Farben: Zustandsfarben über --mush-rgb-state-*, sonst Mushroom-Standardnamen (Templates.NAMED).
 */
object Mush {
    fun color(name: String?): Int? = name?.trim()?.takeIf { it.isNotEmpty() }?.let { Templates.parseColor(it) }
    fun state(key: String, fallback: String): Int = Theme.parse("rgb(var(--mush-rgb-state-$key))") ?: Templates.parseColor(fallback) ?: C.PRIMARY
    val disabled: Int get() = Templates.parseColor("disabled") ?: 0xFF6F6F6F.toInt()
    fun a(c: Int, f: Float) = HaUi.alpha(c, f)
    /** rgba(var(--rgb-primary-text-color), 0.05): ohne diese Theme-Variable ungültig → transparent (wie im Browser). */
    val faint: Int get() = Theme.parse("rgba(var(--rgb-primary-text-color), 0.05)") ?: Color.TRANSPARENT

    fun info(kind: String, name: String, stateTxt: String, st: EntityState?): String? = when (kind) {
        "name" -> name
        "state" -> stateTxt
        "last-changed", "last-updated" -> st?.lc?.takeIf { it > 0 }?.let { WeatherMoreInfo.relative(it) }
        else -> null
    }

    /** Größe wie MushroomBaseCard.getGridOptions (Steuerung nach Konfiguration, ohne Zustand). */
    fun grid(card: JSONObject, hasControls: Boolean): SectionGrid.LP {
        val ap = MushAppearance(card)
        var cols = 6; var rows = 0
        val hasInfo = ap.hasInfo; val hasIcon = ap.iconType != "none"
        when (ap.layout) {
            "vertical" -> { if (hasIcon) rows++; if (hasInfo) rows++; if (hasControls) rows++ }
            "horizontal" -> { rows = 1; cols = 12 }
            else -> { if (hasInfo || hasIcon) rows++; if (hasControls) rows++ }
        }
        if (!hasControls && !hasInfo) { cols = 3; rows = 1 }
        return SectionGrid.LP(cols, maxOf(rows, 1))
    }

    fun keys(vararg extra: String): String {
        val base = listOf("entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info",
            "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture")
        return (base + extra).joinToString(", ") { "\"$it\"" }
    }
}

class MushAppearance(card: JSONObject) {
    val layout = card.optString("layout").ifEmpty { if (card.optBoolean("vertical")) "vertical" else "default" }
    val fill = card.optBoolean("fill_container")
    val primary = card.optString("primary_info").ifEmpty { if (card.optBoolean("hide_name")) "none" else "name" }
    val secondary = card.optString("secondary_info").ifEmpty { if (card.optBoolean("hide_state")) "none" else "state" }
    val iconType = card.optString("icon_type").ifEmpty {
        if (card.optBoolean("hide_icon")) "none" else if (card.optBoolean("use_entity_picture") || card.optBoolean("use_media_artwork")) "entity-picture" else "icon" }
    val hasInfo get() = primary != "none" || secondary != "none"
}

/** Aufbau einer Mushroom-Karte mit state-item und optionaler Steuerzeile. */
class MushCard(val p: Panel, val card: JSONObject, val id: String?) {
    val ctx = p.act
    val ap = MushAppearance(card)
    val horizontal = ap.layout == "horizontal"
    val vertical = ap.layout == "vertical"
    val controlH = if (horizontal) 36 else 42
    private val gap = if (horizontal) 10 else 12
    val root = LinearLayout(ctx).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = if (horizontal) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
        background = cardBg(ctx)
    }
    val item = LinearLayout(ctx).apply { clipChildren = false
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(ctx.dpi(10), ctx.dpi(10), ctx.dpi(10), ctx.dpi(10))
    }
    private val shape = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    /** --icon-size (Kreis, 36): ab 3.2.1b5 (Card Style Studio) aus card_mod an ha-card. */
    private val iconDp = CardMod.static(card)?.vars?.get("icon-size")?.let { Theme.len(it) }?.coerceIn(16f, 200f) ?: 36f
    private val iconPx = ctx.dpi(Math.round(iconDp))
    val icon = IconView(ctx, 36, false).apply { background = shape; gravity = Gravity.CENTER
        // --icon-symbol-size 0,667 em von --icon-size
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, iconDp * 2f / 3f) }
    val pic = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } } }
    private val badgeBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    val badge = IconView(ctx, 16, false).apply { background = badgeBg; gravity = Gravity.CENTER; visibility = View.GONE
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12f) }
    val iconFrame = FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false }
    private var unavailBadge = false
    val primary = TextView(ctx).apply {
        haFont("var(--mush-card-primary-font-size, 14px)", 14f, "var(--mush-card-primary-font-weight, 500)", 500); setTextColor(C.TEXT)
        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; letterSpacing = 0.1f / 14f
        if (vertical) gravity = Gravity.CENTER_HORIZONTAL
    }
    val secondary = TextView(ctx).apply {
        haFont("var(--mush-card-secondary-font-size, 12px)", 12f, "var(--mush-card-secondary-font-weight, 400)", 400); setTextColor(C.DIM)
        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; letterSpacing = 0.4f / 12f
        if (vertical) gravity = Gravity.CENTER_HORIZONTAL
    }
    val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; if (vertical) gravity = Gravity.CENTER_HORIZONTAL
        addView(primary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ctx.dpi(20)))
        addView(secondary, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ctx.dpi(16))) }
    val actions = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        if (horizontal) setPadding(0, 0, ctx.dpi(10), 0) else setPadding(ctx.dpi(12), 0, ctx.dpi(12), ctx.dpi(12))
    }

    init {
        iconFrame.addView(icon, FrameLayout.LayoutParams(iconPx, iconPx))
        iconFrame.addView(pic, FrameLayout.LayoutParams(iconPx, iconPx))
        iconFrame.addView(badge, FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.TOP or Gravity.END).apply { topMargin = -ctx.dpi(3); rightMargin = -ctx.dpi(3) })
        if (ap.iconType != "none") item.addView(iconFrame, LinearLayout.LayoutParams(iconPx, iconPx))
        if (ap.hasInfo) {
            if (vertical) item.addView(texts, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (item.childCount > 0) topMargin = ctx.dpi(10) })
            else item.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (item.childCount > 0) marginStart = ctx.dpi(10) })
        }
        if (horizontal) root.addView(item, LinearLayout.LayoutParams(if (ap.hasInfo) 0 else LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT, if (ap.hasInfo) 1f else 0f))
        else root.addView(item, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        if (ap.iconType == "none" && !ap.hasInfo) item.visibility = View.GONE
    }

    /** Symbolfarbe: aktiv mit Farbe → Farbe (Fläche 20 %), aktiv ohne → Text (5 %), inaktiv → disabled (20 %). */
    fun paintIcon(name: String, active: Boolean, color: Int?, shapeAlpha: Float = 0.2f) {
        val c = if (!active) Mush.disabled else color ?: C.TEXT
        icon.set(name, c, false)
        shape.setColor(if (!active) Mush.a(Mush.disabled, 0.2f) else if (color != null) Mush.a(color, shapeAlpha) else Mush.faint)
    }

    fun setBadge(iconName: String?, color: Int) {
        if (iconName == null) { badge.visibility = View.GONE; return }
        badge.visibility = View.VISIBLE; badge.set(iconName, Color.WHITE, false); badgeBg.setColor(color)
    }

    /** Name/Zustand und Bild nach appearance; unavailable → Badge. */
    fun bindInfo(st: EntityState?, name: String, stateTxt: String) {
        // Entität fehlt (renderNotFound): Symbol mdi:help (inaktiv), Badge „!“ in Gefahrfarbe, Zustand „Entität nicht gefunden“
        if (st == null && id != null && p.client?.ready == true) {
            paintIcon("mdi:help", false, null)
            primary.text = id; primary.visibility = View.VISIBLE
            secondary.text = I18n.s(R.string.txt_entity_not_found); secondary.visibility = View.VISIBLE
            setBadge("mdi:exclamation-thick", Theme.parse("rgb(var(--mush-rgb-danger))") ?: Mush.color("red")!!); unavailBadge = true
            pic.visibility = View.GONE; icon.visibility = View.VISIBLE
            return
        }
        val pr = Mush.info(ap.primary, name, stateTxt, st); val se = Mush.info(ap.secondary, name, stateTxt, st)
        primary.text = pr ?: ""; primary.visibility = if (pr == null) View.GONE else View.VISIBLE
        secondary.text = se ?: ""; secondary.visibility = if (se == null) View.GONE else View.VISIBLE
        val url = if (ap.iconType == "entity-picture") st?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() && it != "null" } else null
        if (url != null) { pic.visibility = View.VISIBLE; icon.visibility = View.INVISIBLE; Images.load(url, pic, ctx.dpi(72)) }
        else { pic.visibility = View.GONE; icon.visibility = View.VISIBLE }
        // nicht verfügbar: Hinweis-Badge; danach nur das eigene wieder entfernen (Karten setzen ihr Badge nach bindInfo)
        if (st == null || st.state == "unavailable") { setBadge("mdi:help", Theme.parse("rgb(var(--mush-rgb-warning))") ?: Mush.color("orange")!!); unavailBadge = true }
        else if (unavailBadge) { setBadge(null, 0); unavailBadge = false }
    }

    fun addControl(v: View, weight: Float = 1f, widthDp: Int? = null) {
        val lp = if (widthDp != null) LinearLayout.LayoutParams(ctx.dpi(widthDp), ctx.dpi(controlH)) else LinearLayout.LayoutParams(0, ctx.dpi(controlH), weight)
        if (actions.childCount > 0) lp.marginStart = ctx.dpi(gap)
        actions.addView(v, lp)
    }

    /** Steuerzeile anhängen (nur wenn Inhalt). */
    fun attachActionsRow() {
        if (horizontal) root.addView(actions, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        else root.addView(actions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    fun button(iconName: String, onClick: () -> Unit): MushButton = MushButton(ctx, iconName, onClick)

    fun finish(defTap: String = "more-info"): View {
        attachActions(item, p, card, id, if (id != null) defTap else "none", defHold = if (id != null) "more-info" else "none")
        return root
    }
}

/** mushroom-button: Höhe/Breite --control-height, Radius 12, Fläche Text 5 %, Symbol 0,5 em. */
class MushButton(ctx: Context, iconName: String, onClick: () -> Unit) : FrameLayout(ctx) {
    private val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(12f); setColor(Mush.faint) }
    val iconView = IconView(ctx, 21, false).apply { set(iconName, C.TEXT, false) }
    init {
        background = bg
        addView(iconView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setOnClickListener { onClick() }
    }
    fun setIcon(name: String, color: Int = C.TEXT) = iconView.set(name, color, false)
    fun setEnabledLook(on: Boolean) { isEnabled = on; bg.setColor(if (on) Mush.faint else Mush.a(Mush.disabled, 0.2f))
        iconView.setTextColor(if (on) C.TEXT else Mush.disabled) }
    fun tint(color: Int?) { bg.setColor(if (color != null) Mush.a(color, 0.2f) else Mush.faint); iconView.setTextColor(color ?: C.TEXT) }
}

/** mushroom-slider: Radius 12, Fläche Farbe 20 % (bzw. Verlauf), aktive Füllung, weißer Griff 10 mit Strich 2 × 20. */
class MushSlider(ctx: Context, private val onCommit: (Float) -> Unit) : View(ctx) {
    var main = C.PRIMARY; set(v) { field = v; invalidate() }
    var gradient: IntArray? = null; set(v) { field = v; invalidate() }
    var showActive = true
    var inactive = false; set(v) { field = v; invalidate() }
    var onMove: ((Float) -> Unit)? = null
    /** disabled (nicht verfügbar): grau und ohne Bedienung */
    var disabled = false; set(v) { field = v; invalidate() }
    private var frac = 0f
    private var drag = false
    private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF(); private val path = Path()
    fun set(f: Float) { if (!drag) { frac = f.coerceIn(0f, 1f); invalidate() } }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = context.dpf(12f)
        path.reset(); rect.set(0f, 0f, w, h); path.addRoundRect(rect, r, r, Path.Direction.CW)
        val off = inactive || disabled
        val mc = if (off) Mush.disabled else main
        c.save(); c.clipPath(path)
        val g = gradient
        if (g != null && !off) { pnt.shader = LinearGradient(0f, 0f, w, 0f, g, null, Shader.TileMode.CLAMP); c.drawRect(rect, pnt); pnt.shader = null }
        else { pnt.color = Mush.a(mc, 0.2f); c.drawRect(rect, pnt) }
        if (showActive && (g == null || off)) { pnt.color = mc; c.drawRect(0f, 0f, w * frac, h, pnt) }
        c.restore()
        if (off) return
        val iw = context.dpf(10f); val x = frac * (w - iw)
        pnt.color = Color.WHITE; rect.set(x, 0f, x + iw, h); c.drawRoundRect(rect, context.dpf(3f), context.dpf(3f), pnt)
        pnt.color = if (g != null) Mush.a(Color.BLACK, 0.4f) else mc
        val lh = minOf(context.dpf(20f), h * 0.6f)
        rect.set(x + iw / 2 - context.dpf(1f), (h - lh) / 2, x + iw / 2 + context.dpf(1f), (h + lh) / 2)
        c.drawRoundRect(rect, context.dpf(1f), context.dpf(1f), pnt)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (disabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { drag = true; parent?.requestDisallowInterceptTouchEvent(true); move(e.x) }
            MotionEvent.ACTION_MOVE -> move(e.x)
            MotionEvent.ACTION_UP -> { move(e.x); drag = false; onCommit(frac) }
            MotionEvent.ACTION_CANCEL -> drag = false
        }
        return true
    }
    private fun move(x: Float) { frac = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f); invalidate(); onMove?.invoke(frac) }
}

/** mushroom-input-number: Breite 3 × Höhe, Fläche Text 5 %, Radius 12, −/Wert (fett)/+. */
class MushNumber(ctx: Context, private val onChange: (Double) -> Unit) : LinearLayout(ctx) {
    var value = Double.NaN; var step = 0.5; var min = 7.0; var max = 35.0
    var fmt: (Double) -> String = { Ha.fmtNum(String.format(java.util.Locale.US, if (step < 1) "%.1f" else "%.0f", it)) }
    private val label = TextView(ctx).apply { textSize = 14f; typeface = Theme.typeface(700); setTextColor(C.TEXT); gravity = Gravity.CENTER; maxLines = 1 }
    private val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(12f); setColor(Mush.faint) }
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var pending: Runnable? = null
    var color: Int = C.TEXT; set(v) { field = v; minus.setTextColor(v); plus.setTextColor(v); label.setTextColor(v) }
    private val minus = IconView(ctx, 21, false).apply { set("mdi:minus", C.TEXT, false); gravity = Gravity.CENTER; setOnClickListener { bump(-1) } }
    private val plus = IconView(ctx, 21, false).apply { set("mdi:plus", C.TEXT, false); gravity = Gravity.CENTER; setOnClickListener { bump(1) } }
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = bg; setPadding(ctx.dpi(6), 0, ctx.dpi(6), 0)
        addView(minus, LayoutParams(ctx.dpi(28), LayoutParams.MATCH_PARENT)); addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(plus, LayoutParams(ctx.dpi(28), LayoutParams.MATCH_PARENT))
    }
    fun show(v: Double) { if (pending == null) { value = v; label.text = if (v.isNaN()) "–" else fmt(v) } }
    fun setBg(c: Int) = bg.setColor(c)
    private fun bump(d: Int) {
        if (value.isNaN()) return
        value = ((Math.round((value + d * step) / step) * step)).coerceIn(min, max)
        label.text = fmt(value); label.alpha = 0.5f
        pending?.let { h.removeCallbacks(it) }
        pending = Runnable { pending = null; label.alpha = 1f; onChange(value) }.also { h.postDelayed(it, 1000) }
    }
}

// ------------------------------------------------------------------------------------------------ Karten
