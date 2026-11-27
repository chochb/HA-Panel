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
        c.drawBitmap(bmp, bx - box * 16f / 96f, by - box * 16f / 96f, null)
    }
}

/** Wettersymbol (Meteocons) als Bitmap in Viewgröße. */
@SuppressLint("ViewConstructor")
internal class CwWeatherIcon(ctx: Context, private val path: String) : View(ctx) {
    override fun onDraw(c: Canvas) {
        val s = min(width, height)
        val bmp = SvgLite.bitmap(context, path, s, C.TEXT) ?: return
        c.drawBitmap(bmp, (width - s) / 2f, (height - s) / 2f, null)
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
