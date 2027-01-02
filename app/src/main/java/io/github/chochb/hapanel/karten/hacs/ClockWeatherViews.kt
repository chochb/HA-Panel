package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Hilfsansichten von custom:clock-weather-card (aus ClockWeatherCard.kt ausgelagert, HP-061).

/** Kopf: Symbol-Kasten und Zeilen nebeneinander, Restbreite gleichmäßig verteilt (space-evenly), Abstand 8. */
@SuppressLint("ViewConstructor")
internal class CwHeaderLayout(ctx: Context) : ViewGroup(ctx) {
    var iconPath: String? = null
    var iconSizeDp: Float? = null
    var animated = false
    private var box = 0; private var bx = 0; private var by = 0
    private val dens = ctx.resources.displayMetrics.density
    init { setWillNotDraw(false) }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val details = getChildAt(0)
        details?.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val rowsH = details?.measuredHeight ?: 0
        val s = iconSizeDp?.let { it * dens } ?: min(0.35f * w * 98f / 96f, max(rowsH.toFloat(), 9f * ClockWeatherCard.REM * dens))
        box = (s * 96f / 98f).roundToInt()
        val boxH = (box * 98f / 96f).roundToInt()
        val gap = (8 * dens).roundToInt()
        val dw = min(details?.measuredWidth ?: 0, max(0, w - box - gap))
        details?.measure(MeasureSpec.makeMeasureSpec(dw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(w, max(boxH, details?.measuredHeight ?: 0))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t
        val details = getChildAt(0)
        val gap = (8 * dens).roundToInt()
        val dw = details?.measuredWidth ?: 0
        val free = max(0, w - box - gap - dw) / 3
        bx = free; by = (h - (box * 98f / 96f).roundToInt()) / 2
        details?.let { val x = free + box + gap + free; val y = (h - it.measuredHeight) / 2; it.layout(x, y, x + dw, y + it.measuredHeight) }
    }

    override fun onDraw(c: Canvas) {
        val path = iconPath ?: return
        val img = (box * 128f / 96f).roundToInt()
        val bmp = SvgLite.bitmap(context, path, img, C.TEXT) ?: return
        val x = bx - box * 16f / 96f; val y = by - box * 16f / 96f
        if (animated && CwAnim.draw(this, c, path, bmp, x, y)) return
        c.drawBitmap(bmp, x, y, null)
    }
}

/** Wettersymbol (Meteocons) als Bitmap in Viewgröße. */
@SuppressLint("ViewConstructor")
internal class CwWeatherIcon(ctx: Context, private val path: String, private val animated: Boolean = false) : View(ctx) {
    /** ab 3.4.13b1: true, solange das Symbol außerhalb des sichtbaren Bereichs ruht (z. B. im Wetterstreifen weggescrollt). */
    private var resting = false
    private val onScroll = android.view.ViewTreeObserver.OnScrollChangedListener { if (resting) invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (animated) viewTreeObserver.addOnScrollChangedListener(onScroll) }
    override fun onDetachedFromWindow() { if (animated) viewTreeObserver.removeOnScrollChangedListener(onScroll); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        val s = min(width, height)
        val bmp = SvgLite.bitmap(context, path, s, C.TEXT) ?: return
        val x = (width - s) / 2f; val y = (height - s) / 2f
        if (animated) {
            // ab 3.4.13b1: nur sichtbare Symbole animieren. Der Stundenstreifen hat bis zu 24 Einträge, am X2 passen ~5 ins Bild;
            // vorher zeichneten alle in jedem Takt neu (am X2 Arbeitszimmer 2400 von ~2900 neu gezeichneten Ansichten je 10 s).
            // Weggescrollte ruhen: Scrollen weckt sie sofort, sonst sehen sie einmal je Sekunde nach (Seitenwechsel ohne Scrollen).
            resting = !CwAnim.visible(this)
            if (resting) { c.drawBitmap(bmp, x, y, null); postInvalidateDelayed(IdleAnim.delayToGrid(1000.0)); return }
            if (CwAnim.draw(this, c, path, bmp, x, y)) return
        }
        c.drawBitmap(bmp, x, y, null)
    }
}

/**
 * HP-055: animierte Wettersymbole – Sonne dreht, Wolken treiben, Regen/Schnee wippt, Gewitter flackert, Nebel/Wind pendelt.
 * ab 3.4.13b1: Lage auf ganze Pixel (Drehung: ~0,75 px am Rand) gerastert; neu gezeichnet wird nur, wenn sich die
 * gerasterte Lage ändert (IdleAnim.scheduleIfChanged). Kleine Symbole im Streifen stehen so meist mehrere Takte still.
 */
internal object CwAnim {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val vis = android.graphics.Rect()
    /** ab 3.4.13b1: true, wenn ein Teil von v im Fenster zu sehen ist (berücksichtigt Scrollen und Beschneiden der Eltern). */
    fun visible(v: View): Boolean = v.isShown && v.getLocalVisibleRect(vis) && !vis.isEmpty
    private val state = java.util.WeakHashMap<View, St>()

    /** Gerasterte Lage: dx/dy in px, Drehung in Schritten von step Grad, Deckkraft. */
    private class St(var file: String, var w: Float, var h: Float) : IdleAnim.Change {
        var key = Long.MIN_VALUE
        override fun changed(): Boolean = keyAt(file, w, h, IdleAnim.now()) != key
    }

    private fun kind(file: String): Int = when {
        file.startsWith("thunderstorms") -> 1
        file.startsWith("clear-day") || file == "sunrise.svg" || file == "sunset.svg" -> 2
        file.startsWith("clear-night") -> 3
        file.contains("rain") || file.contains("snow") || file.contains("sleet") || file.contains("hail") || file.contains("drizzle") -> 4
        file.contains("cloud") || file.startsWith("fog") || file.startsWith("wind") -> 5
        else -> 0
    }

    /** Drehschritt (Grad), bei dem sich der Rand eines Symbols der Größe w×h um ~0,75 px bewegt. */
    private fun rotStep(w: Float, h: Float): Double = Math.toDegrees(0.75 / (maxOf(w, h) / 2.0).coerceAtLeast(1.0))

    /** Lage zur Zeit ms als [dx, dy, Drehschritte, alpha] – ganzzahlig gerastert. */
    private fun pose(k: Int, w: Float, h: Float, ms: Long): IntArray {
        val t = (ms % 60_000L) / 1000.0
        val phase = (2 * Math.PI * t / 4.0)
        val step = rotStep(w, h)
        return when (k) {
            1 -> { val f = (t * 10).toInt() % 40; intArrayOf(0, Math.round(Math.sin(phase) * h * 0.02).toInt(), 0, if (f == 0 || f == 2) 140 else 255) }
            2 -> intArrayOf(0, 0, Math.round((t * 12 % 360) / step).toInt(), 255)
            3 -> intArrayOf(0, 0, Math.round(Math.sin(phase / 2) * 8 / step).toInt(), 255)
            4 -> intArrayOf(0, Math.round(Math.sin(phase * 1.5) * h * 0.03).toInt(), 0, 255)
            else -> intArrayOf(Math.round(Math.sin(phase / 2) * w * 0.04).toInt(), 0, 0, 255)
        }
    }

    private fun keyOf(p: IntArray): Long =
        ((p[0].toLong() and 0xFFFF) shl 48) or ((p[1].toLong() and 0xFFFF) shl 32) or ((p[2].toLong() and 0xFFFF) shl 16) or (p[3].toLong() and 0xFFFF)

    private fun keyAt(file: String, w: Float, h: Float, ms: Long): Long {
        val k = kind(file)
        return if (k == 0) 0L else keyOf(pose(k, w, h, ms))
    }

    fun draw(v: View, c: Canvas, path: String, bmp: android.graphics.Bitmap, x: Float, y: Float): Boolean {
        if (!v.isShown) return false
        val file = path.substringAfterLast('/')
        val k = kind(file)
        if (k == 0) return false
        val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        val p = pose(k, w, h, IdleAnim.now())
        val cx = x + w / 2; val cy = y + h / 2
        c.save()
        paint.alpha = p[3]
        if (p[2] != 0) c.rotate((p[2] * rotStep(w, h)).toFloat(), cx, cy)
        if (p[0] != 0 || p[1] != 0) c.translate(p[0].toFloat(), p[1].toFloat())
        c.drawBitmap(bmp, x, y, paint)
        c.restore()
        val st = state[v]?.also { it.file = file; it.w = w; it.h = h } ?: St(file, w, h).also { state[v] = it }
        st.key = keyOf(p)
        IdleAnim.scheduleIfChanged(v, st)
        return true
    }
}

/** Streifen: Einträge nebeneinander; passt alles, verteilt der Rest den Raum dazwischen (space-between). */
internal class CwStripRow(ctx: Context) : ViewGroup(ctx) {
    private var avail = 0
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        var sum = 0; var h = 0
        for (k in 0 until childCount) {
            val v = getChildAt(k); v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            sum += v.measuredWidth; h = max(h, v.measuredHeight)
        }
        avail = (parent as? View)?.width?.takeIf { it > 0 } ?: MeasureSpec.getSize(wSpec)
        setMeasuredDimension(max(sum, avail), h)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val sum = (0 until childCount).sumOf { getChildAt(it).measuredWidth }
        val extra = if (childCount > 1) max(0, (r - l) - sum).toFloat() / (childCount - 1) else 0f
        var x = 0f
        for (k in 0 until childCount) {
            val v = getChildAt(k)
            v.layout(x.roundToInt(), 0, x.roundToInt() + v.measuredWidth, v.measuredHeight)
            x += v.measuredWidth + extra
        }
    }
}

/** Liste als Raster: Tag | Symbol | Tief | Balken (Rest) | Hoch, Spalten nach breitestem Eintrag, Abstand [gapDp]. */
internal class CwListGrid(ctx: Context, private val rowDp: Float, private val gapDp: Float) : ViewGroup(ctx) {
    private val dens = ctx.resources.displayMetrics.density
    private val cols = IntArray(5)
    private val rowsH = ArrayList<Int>()
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val gap = (gapDp * dens).roundToInt()
        val rowMin = (rowDp * dens).roundToInt()
        java.util.Arrays.fill(cols, 0)
        val n = childCount / 5
        for (k in 0 until childCount) {
            val v = getChildAt(k); val c = k % 5
            when (c) {
                1 -> { val s = (((v.tag as? Float) ?: rowDp) * dens).roundToInt(); v.measure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY)) }
                3 -> {}
                else -> v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            }
            if (c != 3) cols[c] = max(cols[c], v.measuredWidth)
        }
        cols[3] = max(0, w - cols[0] - cols[1] - cols[2] - cols[4] - 4 * gap)
        rowsH.clear()
        var total = 0
        for (r in 0 until n) {
            var h = rowMin
            for (c in 0 until 5) {
                val v = getChildAt(r * 5 + c)
                if (c == 3) v.measure(MeasureSpec.makeMeasureSpec(cols[3], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowMin, MeasureSpec.EXACTLY))
                else if (c != 1) v.measure(MeasureSpec.makeMeasureSpec(cols[c], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                h = max(h, v.measuredHeight)
            }
            rowsH += h; total += h
        }
        setMeasuredDimension(w, total)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val gap = (gapDp * dens).roundToInt()
        var y = 0
        for (row in rowsH.indices) {
            val h = rowsH[row]
            var x = 0
            for (c in 0 until 5) {
                val v = getChildAt(row * 5 + c)
                val vy = y + (h - v.measuredHeight) / 2
                v.layout(x, vy, x + v.measuredWidth, vy + v.measuredHeight)
                x += cols[c] + gap
            }
            y += h
        }
    }
}

/** Temperaturbalken: Spur (Sekundärfarbe 10 %), Füllung mit Farbverlauf von [left] bis [right] (%), Punkt für jetzt. */
internal class CwBarView(ctx: Context, private val thickDp: Float, private val dotDp: Float) : View(ctx) {
    var left = 0f; var right = 0f
    var stops: List<Pair<Float, Int>> = emptyList()
    var dot: Float? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dens = ctx.resources.displayMetrics.density
    override fun onDraw(c: Canvas) {
        val th = max(8f, thickDp) * dens
        val top = (height - th) / 2f
        val w = width.toFloat()
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Theme.parse("var(--clock-weather-card-bar-track-color)") ?: HaUi.alpha(C.DIM, 0.1f * Color.alpha(C.DIM) / 255f)
        c.drawRoundRect(RectF(0f, top, w, top + th), th / 2, th / 2, paint)
        if (stops.isNotEmpty() && right > left) {
            val x0 = w * left / 100f; val x1 = w * right / 100f
            paint.color = Color.BLACK  // volle Deckkraft, sonst wirkt das Alpha der Spur auf den Verlauf
            paint.shader = LinearGradient(x0, 0f, x1, 0f, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(x0, top, x1, top + th), th / 2, th / 2, paint)
            paint.shader = null
        }
        dot?.let { d ->
            val ds = dotDp * dens
            val cx = (w * d / 100f).coerceIn(ds / 2, w - ds / 2)
            val cy = height / 2f
            paint.color = Theme.color(arrayOf("card-background-color", "ha-card-background"), Color.WHITE)
            c.drawCircle(cx, cy, ds / 2, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * dens; paint.color = C.TEXT
            c.drawCircle(cx, cy, ds / 2 - dens, paint)
            paint.style = Paint.Style.FILL
        }
    }
}
