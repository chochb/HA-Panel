package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Thermostat-Karte nach HA-Vorlage (hui-thermostat-card + ha-state-control-climate-temperature). */
object Thermostat {
    private val MODE_DEFAULT = mapOf(
        "heat" to 0xFFFF6F22.toInt(), "cool" to 0xFF2196F3.toInt(), "auto" to 0xFF4CAF50.toInt(),
        "heat_cool" to 0xFFFFC107.toInt(), "dry" to 0xFFFF9800.toInt(), "fan_only" to 0xFF00BCD4.toInt()
    )
    /** --state-climate-<modus>-color aus dem Theme. */
    val MODE_COLOR: Map<String, Int> get() = MODE_DEFAULT.mapValues { (m, c) -> Theme.color("state-climate-$m-color", c) }
    val ACTION_TEXT = mapOf("cooling" to "Kühlbetrieb", "defrosting" to "Enteisung", "drying" to "Entfeuchtung",
        "fan" to "Lüftung", "heating" to "Heizbetrieb", "idle" to "Leerlauf", "off" to "Aus", "preheating" to "Vorheizen")
    val DISABLED: Int get() = C.DISABLED

    /** Standardhoehe wie HA: 5 Reihen + ceil(2n/3) fuer n Features. */
    fun defaultRows(card: JSONObject): Int {
        val n = card.optJSONArray("features")?.length() ?: 0
        return 5 + ceil(2.0 * n / 3.0).toInt()
    }

    fun card(card: JSONObject, p: Panel): View = ThermostatCard(p, card)
}

@SuppressLint("ViewConstructor")
class ThermostatCard(private val p: Panel, card: JSONObject, private val bare: Boolean = false, private val humid: Boolean = false) : ViewGroup(p.act) {
    private val id = card.optString("entity")
    private val title = TextView(context).apply {
        haFont("l", 16f); setTextColor(C.TEXT); gravity = Gravity.CENTER
        // .title: Schrift normal (400), line-height expanded (2 → 32 px), padding 8 30 → 48 hoch
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setPadding(context.dpi(30), context.dpi(8), context.dpi(30), context.dpi(8))
        minHeight = context.dpi(48)
    }
    private val gauge = ThermostatGauge(context) { v -> send(v) }.apply { currentPrimary = card.optBoolean("show_current_as_primary"); humidifier = humid }
    private val minus = roundButton("mdi:minus") { step(-1) }
    private val plus = roundButton("mdi:plus") { step(1) }
    private val more = iconButton(context, "mdi:dots-vertical") { MoreInfo.show(p, id) }.apply {
        background = null; setTextColor(C.DIM)
    }
    private val feats = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dpi(12), 0, context.dpi(12), context.dpi(12))
    }
    private val handler = Handler(Looper.getMainLooper())
    private val flush = Runnable { gauge.pending?.let { send(it) } }
    private val showButtons get() = gauge.measuredWidth >= context.dpi(250)

    init {
        if (!bare) background = cardBg(context)
        if (bare) { title.visibility = GONE; more.visibility = GONE }
        addView(title); addView(gauge); addView(minus); addView(plus); addView(more); addView(feats)
        card.optJSONArray("features")?.let { a ->
            for (i in 0 until a.length()) {
                val v = a.optJSONObject(i)?.let { Features.create(it, id, p) } ?: continue
                feats.addView(v, LinearLayout.LayoutParams(MATCH, context.dpi(42)).apply { if (feats.childCount > 0) topMargin = context.dpi(12) })
            }
        }
        if (feats.childCount == 0) feats.visibility = GONE
        p.bind(id) {
            val st = p.state(id)
            // name als Text oder Objekt ({type: entity|device|area|text}) wie die übrigen Karten
            title.text = Ha.cardName(card, "name", st, id) ?: id
            gauge.devClass = st?.attrs?.optString("device_class").orEmpty()
            gauge.update(st)
            val on = gauge.enabled
            minus.isEnabled = on; plus.isEnabled = on
            minus.alpha = if (on) 1f else 0.4f; plus.alpha = minus.alpha
        }
    }

    private fun roundButton(icon: String, onClick: () -> Unit) = iconButton(context, icon, onClick).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT)
            setStroke(context.dpi(1), C.DIM)
        }
    }

    private fun step(dir: Int) {
        if (!gauge.enabled) return
        val cur = gauge.pending ?: gauge.target ?: return
        gauge.setPending(gauge.clamp(cur + dir * gauge.step))
        handler.removeCallbacks(flush)
        handler.postDelayed(flush, 1000)
    }

    private fun send(v: Double) {
        handler.removeCallbacks(flush)
        if (humid) p.callEntity("humidifier.set_humidity", id, JSONObject().put("humidity", v.roundToInt()))
        else p.callEntity("climate.set_temperature", id, JSONObject().put("temperature", v))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val pad = context.dpi(8)
        title.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val th = if (bare) 0 else title.measuredHeight
        feats.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val fh = if (feats.visibility == GONE) 0 else feats.measuredHeight
        val h: Int
        val avail: Int
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            h = MeasureSpec.getSize(heightMeasureSpec)
            avail = h - th - fh
        } else {
            avail = w
            h = th + avail + fh
        }
        // HA: .container flex 1 (quadratisch, überlaufend), Regler mit padding 8 → Ring = verfügbare Höhe bzw. Breite − 16
        val s = max(0, min(w - 2 * pad, avail))
        gauge.measure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY))
        val b = MeasureSpec.makeMeasureSpec(context.dpi(48), MeasureSpec.EXACTLY)
        minus.measure(b, b); plus.measure(b, b); more.measure(b, b)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t
        val th = if (bare) 0 else title.measuredHeight
        if (!bare) { title.layout(0, 0, w, th); more.layout(w - more.measuredWidth, 0, w, more.measuredHeight) }
        val fh = if (feats.visibility == GONE) 0 else feats.measuredHeight
        if (fh > 0) feats.layout(0, h - fh, w, h)
        val top = th
        val s = gauge.measuredWidth
        val gx = (w - s) / 2
        val gy = top + (h - fh - top - s) / 2
        gauge.layout(gx, gy, gx + s, gy + s)
        gauge.compact = !showButtons
        val vis = if (showButtons) VISIBLE else GONE
        minus.visibility = vis; plus.visibility = vis
        if (showButtons) {
            val bs = minus.measuredWidth; val gap = context.dpi(24)
            val by = gy + s - context.dpi(10) - bs
            val bx = gx + (s - 2 * bs - gap) / 2
            minus.layout(bx, by, bx + bs, by + bs)
            plus.layout(bx + bs + gap, by, bx + 2 * bs + gap, by + bs)
        }
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); handler.removeCallbacks(flush) }
}

/** Rundregler: 270-Grad-Bogen (viewBox 320, r 145, Strich 24) plus Info in der Mitte. */
class ThermostatGauge(ctx: Context, private val onSet: (Double) -> Unit) : View(ctx) {
    var min = 7.0; var max = 35.0; var step = 0.5
    var target: Double? = null; var current: Double? = null
    var pending: Double? = null; private set
    var enabled = false; private set
    var compact = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** show_current_as_primary: Ist-Temperatur groß, Soll klein mit Ziel-Symbol (ha-state-control-climate-temperature). */
    var currentPrimary = false
    private var mode = "off"; private var action: String? = null; private var modes = listOf<String>()
    private var unit = "°C"; private var label = ""
    private var dragging = false

    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val oval = RectF()
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)

    fun clamp(v: Double): Double {
        val r = Math.round((v - min) / step) * step + min
        return r.coerceIn(min, max)
    }

    fun setPending(v: Double) { pending = v; invalidate() }

    /** humidifier: Ziel-Feuchte (humidity), Ist (current_humidity), 0–100 %, Schritt 1, Farbe nach Gerätetyp. */
    var humidifier = false

    fun update(st: EntityState?) {
        val a = st?.attrs ?: JSONObject()
        if (humidifier) {
            mode = st?.state ?: "unavailable"
            action = a.optString("action").ifEmpty { null }
            modes = emptyList()
            min = a.optDouble("min_humidity", 0.0); max = a.optDouble("max_humidity", 100.0)
            unit = "%"; step = 1.0
            target = a.optDouble("humidity", Double.NaN).takeIf { !it.isNaN() }
            current = a.optDouble("current_humidity", Double.NaN).takeIf { !it.isNaN() }
            enabled = mode == "on" && target != null
            if (!dragging && pending != null && target != null && Math.abs(pending!! - target!!) < 1e-6) pending = null
            label = action?.let { Registry.translateAttr("humidifier.x", "action", it) } ?: Ha.stateText("humidifier.x", st)
            invalidate(); return
        }
        mode = st?.state ?: "unavailable"
        action = a.optString("hvac_action").ifEmpty { null }
        modes = a.optJSONArray("hvac_modes")?.let { m -> (0 until m.length()).map { m.optString(it) } } ?: emptyList()
        min = a.optDouble("min_temp", 7.0); max = a.optDouble("max_temp", 35.0)
        unit = a.optString("temperature_unit").ifEmpty { "°C" }
        step = a.optDouble("target_temp_step", Double.NaN).takeIf { !it.isNaN() && it > 0 } ?: if (unit == "°F") 1.0 else 0.5
        target = a.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() }
        current = a.optDouble("current_temperature", Double.NaN).takeIf { !it.isNaN() }
        enabled = mode != "off" && mode != "unavailable" && mode != "unknown" && target != null
        // Bestaetigter Wert vom Geraet ersetzt den lokalen Zwischenwert
        if (!dragging && pending != null && target != null && Math.abs(pending!! - target!!) < 1e-6) pending = null
        label = when {
            action != null && action != "off" -> Registry.translateAttr("climate.x", "hvac_action", action!!)
                ?: (if (I18n.de) Thermostat.ACTION_TEXT[action!!] else null) ?: action!!
            else -> Ha.stateText("climate.x", st)
        }
        invalidate()
    }

    /** HA: --state-color = Farbe des aktuellen Zustands (auto = gruen). */
    private fun modeColor(): Int = if (humidifier) (if (mode == "on") Theme.color(if (devClass == "dehumidifier") "state-humidifier-dehumidifier-on-color" else "state-humidifier-on-color",
        if (devClass == "dehumidifier") 0xFFFF9800.toInt() else 0xFF2196F3.toInt()) else DISABLED_COLOR) else Thermostat.MODE_COLOR[mode] ?: DISABLED_COLOR
    var devClass = ""

    /** HA: hat das Geraet genau einen von heat/cool/heat_cool, gilt in off/auto dessen Bogenmodus. */
    private fun arcMode(): String {
        if (humidifier) return if (devClass == "dehumidifier") "end" else "start"
        val real = modes.filter { it == "heat" || it == "cool" || it == "heat_cool" }
        val m = if (real.size == 1 && (mode == "off" || mode == "auto")) real[0] else mode
        return MODE_ARC[m] ?: "full"
    }

    private fun actionColor(): Int? {
        if (humidifier) return if (action == "humidifying" || action == "drying") modeColor() else null
        val m = when (action) { null, "idle", "off" -> null; else -> ACTION_MODE(action!!) }
        return m?.let { Thermostat.MODE_COLOR[it] }
    }

    private fun ACTION_MODE(a: String) = when (a) {
        "heating", "preheating" -> "heat"; "cooling" -> "cool"; "drying" -> "dry"; "fan" -> "fan_only"; else -> null
    }

    private fun frac(v: Double) = ((v - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()

    /** .arc-clear wie ha-control-circular-slider: var(--card-background-color) (nicht ha-card-background, die bei Glas-Themes durchsichtig ist). */
    private val CLEAR: Int get() = Theme.color("card-background-color", C.TILE)

    private fun drawArc(c: Canvas, from: Float, to: Float, width: Float, color: Int, alpha: Float = 1f) {
        if (to - from < 0.0005f) { drawDot(c, from, width, color, alpha); return }
        arc.strokeWidth = width; arc.color = color; arc.alpha = (android.graphics.Color.alpha(color) * alpha).roundToInt()
        c.drawArc(oval, 135f + 270f * from, 270f * (to - from), false, arc)
    }

    /** Punkt auf dem Bogen (Bogen der Laenge 0 mit runden Enden zeichnet Android nicht). */
    private fun drawDot(c: Canvas, f: Float, width: Float, color: Int, alpha: Float = 1f) {
        val a = Math.toRadians((135.0 + 270.0 * f))
        val r = oval.width() / 2f
        dot.color = color; dot.alpha = (android.graphics.Color.alpha(color) * alpha).roundToInt()
        c.drawCircle(oval.centerX() + r * Math.cos(a).toFloat(), oval.centerY() + r * Math.sin(a).toFloat(), width / 2f, dot)
    }

    override fun onDraw(c: Canvas) {
        val s = width.toFloat()
        if (s <= 0f) return
        val k = s / 320f
        val r = 145f * k
        val cx = s / 2f; val cy = s / 2f
        oval.set(cx - r, cy - r, cx + r, cy + r)
        val act = actionColor()
        if (act != null) {
            glow.shader = RadialGradient(cx, cy, r, (act and 0x00FFFFFF) or 0x26000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, glow)
        }
        val sw = 24f * k
        // Hintergrundspur
        drawArc(c, 0f, 1f, sw, DISABLED_COLOR, 0.3f)
        val t = pending ?: target
        val cur = current?.takeIf { it in min..max }
        if (enabled && t != null) {
            val col = modeColor()
            val am = arcMode()
            val ft = frac(t)
            // arc-clear + arc-colored (50 %)
            val (a0, a1) = when (am) { "full" -> 0f to 1f; "end" -> ft to 1f; else -> 0f to ft }
            drawArc(c, a0, a1, sw, CLEAR); drawArc(c, a0, a1, sw, col, 0.5f)
            // arc-active: zwischen Ist und Soll, sonst Punkt am Soll
            val reach = cur != null && ((am == "end" && t <= cur) || (am == "start" && cur <= t))
            if (reach && cur != null) {
                val fc = frac(cur)
                drawArc(c, min(fc, ft), max(fc, ft), sw, col)
                drawDot(c, fc, 8f * k, CLEAR)   // arc-current (clear)
            } else drawDot(c, ft, sw, col)
            if (cur != null) drawDot(c, frac(cur), 8f * k, C.TEXT, 0.5f)
            drawDot(c, ft, 24f * k, col)          // target-border
            drawDot(c, ft, 18f * k, Color.WHITE)  // target
        } else if (cur != null && mode != "unavailable") drawDot(c, frac(cur), 8f * k, C.TEXT, 0.5f)
        drawInfo(c, cx, cy, t, act)
    }

    private fun sp(v: Float) = v * resources.displayMetrics.density

    private fun drawInfo(c: Canvas, cx: Float, cy: Float, t: Double?, act: Int?) {
        val wDp = width / resources.displayMetrics.density
        val cls = when { wDp < 130 -> "xs"; wDp < 190 -> "sm"; wDp < 250 -> "md"; else -> "lg" }
        val bigSize = sp(when (cls) { "lg" -> 57f; "md" -> 44f; else -> 32f })
        val small = sp(when (cls) { "lg", "md" -> 16f; "sm" -> 14f; else -> 12f })
        val cur = current
        // wie HA _renderPrimary/_renderSecondary: groß Ist (show_current_as_primary) bzw. Soll, klein jeweils das andere
        // humidifier (ha-state-control-humidifier-humidity): Soll groß, sobald es einen Sollwert gibt – auch wenn aus
        val hasTarget = t != null && (enabled || humidifier)
        val bigVal: Double? = if (currentPrimary && cur != null) cur else if (!currentPrimary && hasTarget) t else null
        val secondary = cls != "xs" && (if (currentPrimary) hasTarget else cur != null)
        val showBig = bigVal != null
        // HA (gemessen, lg): .label line-height 1.6 (25,6), ha-big-number 1.12 (63,84), je 8 px Abstand dazwischen
        val labelH = small * 1.6f
        val bigH = bigSize * 1.12f
        val gap = sp(if (cls == "lg" || cls == "md") 8f else 4f)
        var total = labelH
        if (showBig) total += bigH + gap
        if (secondary) total += labelH + gap
        var y = cy - total / 2f
        // Label (Aktion bzw. Zustand)
        txt.typeface = medium; txt.textSize = small; txt.color = act ?: C.TEXT
        drawCentered(c, label, cx, y + labelH / 2f)
        y += labelH
        if (showBig) {
            y += gap
            val dec = if (currentPrimary) 1 else decimals()
            val str = Ha.noNegZero(String.format(I18n.locale, "%.${dec}f", bigVal))
            val intPart = str.substringBefore(',')
            val decPart = if (dec > 0) "," + str.substringAfter(',') else ""
            txt.typeface = regular; txt.color = C.TEXT
            txt.textSize = bigSize; val wInt = txt.measureText(intPart)
            txt.textSize = bigSize * 0.33f; val wUnit = txt.measureText(unit)
            txt.textSize = bigSize * 0.42f; val wDec = if (decPart.isEmpty()) 0f else txt.measureText(decPart)
            val wAdd = max(wUnit, wDec)
            var x = cx - (wInt + wAdd) / 2f
            txt.textSize = bigSize
            val fm = txt.fontMetrics
            val base = y + bigH / 2f - (fm.ascent + fm.descent) / 2f
            c.drawText(intPart, x, base, txt)
            x += wInt
            val capTop = base + fm.ascent * 0.72f
            txt.textSize = bigSize * 0.33f
            c.drawText(unit, x, capTop - txt.fontMetrics.ascent * 0.8f, txt)
            if (decPart.isNotEmpty()) { txt.textSize = bigSize * 0.42f; c.drawText(decPart, x, base, txt) }
            y += bigH
        }
        if (secondary) {
            y += gap
            // Ist mit Thermometer bzw. (show_current_as_primary) Soll mit Thermostat-Symbol wie HA
            val v = if (currentPrimary) t!! else cur!!
            // humidifier: formatEntityAttributeValue ohne überflüssige Nachkommastelle (42,0 → 42 %)
            val num = Ha.noNegZero(String.format(I18n.locale, "%.${if (currentPrimary) decimals() else 1}f", v))
            val curStr = (if (humidifier && !currentPrimary) Ha.fmtTrim(v) else num) + " " + unit
            txt.typeface = Mdi.typeface; txt.textSize = small
            val icon = Mdi.glyph(if (currentPrimary) "mdi:thermostat" else if (humidifier) "mdi:water-percent" else "mdi:thermometer") ?: ""
            val wi = txt.measureText(icon) + sp(4f)   // Abstand Symbol – Text wie HA
            txt.typeface = medium
            val wt = txt.measureText(curStr)
            val x0 = cx - (wi + wt) / 2f
            // .label: Farbe der Aktion wie die obere Zeile (Heizen orange)
            txt.color = act ?: C.TEXT
            val fm = txt.fontMetrics
            val base = y + labelH / 2f - (fm.ascent + fm.descent) / 2f
            txt.typeface = Mdi.typeface; c.drawText(icon, x0, base, txt)
            txt.typeface = medium; c.drawText(curStr, x0 + wi, base, txt)
        }
    }

    private fun decimals(): Int = when {
        step >= 1.0 -> 0
        step >= 0.1 -> 1
        else -> 2
    }

    private fun drawCentered(c: Canvas, s: String, cx: Float, cyLine: Float) {
        val fm = txt.fontMetrics
        c.drawText(s, cx - txt.measureText(s) / 2f, cyLine - (fm.ascent + fm.descent) / 2f, txt)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!enabled) return false
        val s = width.toFloat(); val k = s / 320f
        val dx = e.x - s / 2f; val dy = e.y - s / 2f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val d = hypot(dx, dy) / k
                if (d < 145f - 40f || d > 145f + 30f) return false
                dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                setPending(valueAt(dx, dy)); return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) { setPending(valueAt(dx, dy)); return true }
            MotionEvent.ACTION_UP -> if (dragging) {
                dragging = false; parent?.requestDisallowInterceptTouchEvent(false)
                pending?.let(onSet); return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; pending = null; invalidate() }
        }
        return dragging
    }

    private fun valueAt(dx: Float, dy: Float): Double {
        val a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        var rel = ((a - 135.0) % 360.0 + 360.0) % 360.0
        if (rel > 270.0) rel = if (rel < 315.0) 270.0 else 0.0
        return clamp(min + rel / 270.0 * (max - min))
    }

    companion object {
        val DISABLED_COLOR: Int get() = Thermostat.DISABLED
        private val MODE_ARC = mapOf("auto" to "full", "cool" to "end", "dry" to "full", "fan_only" to "full",
            "heat" to "start", "heat_cool" to "full", "off" to "full")
    }
}
