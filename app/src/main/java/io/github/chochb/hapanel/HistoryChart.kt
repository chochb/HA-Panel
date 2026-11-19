package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Verlauf der letzten 24 h im Detail-Dialog wie `ha-more-info-history` (HA 2026.11.1):
 * - Sensor mit `state_class`: Langzeitstatistik in 5-Minuten-Werten (Mittel als Linie, Min/Max als Band),
 * - Zahlenwert mit Einheit: Linie (Stufen wie state-history-chart-line),
 * - sonst Zeitleiste (Abschnitte je Zustand, Farbe nach Zustand).
 * Achsen: Werte links (5 Stufen, gerundet), Uhrzeiten unten.
 */
@SuppressLint("ViewConstructor")
class HistoryChart(private val p: Panel, private val id: String) : View(p.act) {
    private enum class Mode { STATS, LINE, TIMELINE }

    private val hours = 24.0
    private var mode: Mode
    private val pts = ArrayList<DoubleArray>()            // [t ms, mean, min, max] bzw. [t, wert]
    private val segs = ArrayList<Pair<Long, String>>()    // Zeitleiste: Beginn, Zustand
    private var loaded = false
    private var failed = false
    private val unit: String

    private val dp = context.resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 12f, context.resources.displayMetrics) }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp; pathEffect = DashPathEffect(floatArrayOf(4 * dp, 4 * dp), 0f) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hhmm = SimpleDateFormat("HH:mm", I18n.locale)

    init {
        unit = p.state(id)?.attrs?.optString("unit_of_measurement").orEmpty()
        mode = modeOf(p, id)
        load()
    }

    companion object {
        private fun modeOf(p: Panel, id: String): Mode {
            val st = p.state(id)
            val unit = st?.attrs?.optString("unit_of_measurement").orEmpty()
            val numeric = st?.state?.toDoubleOrNull() != null || (unit.isNotEmpty() && Ha.domain(id) in setOf("sensor", "number", "input_number"))
            return when {
                Ha.domain(id) == "sensor" && st?.attrs?.optString("state_class").orEmpty().isNotEmpty() -> Mode.STATS
                numeric && unit.isNotEmpty() -> Mode.LINE
                else -> Mode.TIMELINE
            }
        }
        private fun statsPayload(id: String) = JSONObject().put("type", "recorder/statistics_during_period")
            .put("start_time", Prefetch.iso(System.currentTimeMillis() - 24 * 3600_000L))
            .put("statistic_ids", JSONArray().put(id)).put("period", "5minute").put("types", JSONArray().put("mean").put("min").put("max"))
        private fun historyPayload(id: String) = JSONObject().put("type", "history/history_during_period")
            .put("start_time", Prefetch.iso(System.currentTimeMillis() - 24 * 3600_000L))
            .put("entity_ids", JSONArray().put(id)).put("minimal_response", true)
            .put("no_attributes", true).put("significant_changes_only", false)

        fun key(p: Panel, id: String) = if (modeOf(p, id) == Mode.STATS) "stats|$id" else "hist|$id"

        /** Daten des Verlaufs vorladen (wie beim Öffnen). */
        fun warm(p: Panel, id: String) {
            val c = p.client ?: return
            if (modeOf(p, id) == Mode.STATS) Prefetch.warm(c, "stats|$id") { statsPayload(id) }
            else Prefetch.warm(c, "hist|$id") { historyPayload(id) }
        }
    }

    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private fun start() = System.currentTimeMillis() - (hours * 3600_000).toLong()

    private fun load() {
        val c = p.client ?: return
        if (mode == Mode.STATS) {
            Prefetch.request(c, "stats|$id", payload = { statsPayload(id) }) { ok, msg ->
                val arr = msg.optJSONObject("result")?.optJSONArray(id)
                if (!ok || arr == null || arr.length() == 0) { mode = if (unit.isNotEmpty()) Mode.LINE else Mode.TIMELINE; post { load() }; return@request }
                val list = ArrayList<DoubleArray>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val mean = o.optDouble("mean", Double.NaN); if (mean.isNaN()) continue
                    list += doubleArrayOf(o.optDouble("start"), mean, o.optDouble("min", mean), o.optDouble("max", mean))
                }
                post { pts.clear(); pts.addAll(list); loaded = true; requestLayout(); invalidate() }
            }
            return
        }
        Prefetch.request(c, "hist|$id", payload = { historyPayload(id) }) { ok, msg ->
            val arr = msg.optJSONObject("result")?.optJSONArray(id)
            if (!ok) { post { failed = true; loaded = true; invalidate() }; return@request }
            val line = ArrayList<DoubleArray>()
            val tl = ArrayList<Pair<Long, String>>()
            var last = 0.0
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optDouble("lu", o.optDouble("lc", last)); last = t
                val s = o.optString("s")
                if (tl.lastOrNull()?.second != s) tl += (t * 1000).toLong() to s
                s.toDoubleOrNull()?.let { line += doubleArrayOf(t * 1000, it) }
            }
            post {
                pts.clear(); pts.addAll(line); segs.clear(); segs.addAll(tl)
                if (mode == Mode.LINE && pts.isEmpty() && segs.isNotEmpty()) mode = Mode.TIMELINE
                loaded = true; requestLayout(); invalidate()
            }
        }
    }

    /** Neuer Zustand (aus dem laufenden Abo): an die Linie bzw. Zeitleiste anhängen. */
    fun update() {
        val st = p.state(id) ?: return
        val now = System.currentTimeMillis()
        if (mode == Mode.TIMELINE) { if (segs.lastOrNull()?.second != st.state) segs += now to st.state }
        else if (mode == Mode.LINE) st.state.toDoubleOrNull()?.let { pts += doubleArrayOf(now.toDouble(), it) }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = if (mode == Mode.TIMELINE) 72 else 220
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (h * dp).toInt())
    }

    private fun msg(c: Canvas, s: String) {
        text.color = C.DIM; text.textAlign = Paint.Align.CENTER
        c.drawText(s, width / 2f, height / 2f, text)
    }

    override fun onDraw(c: Canvas) {
        if (!loaded) return msg(c, I18n.s(R.string.history_loading))
        if (failed) return msg(c, I18n.s(R.string.history_error))
        if (mode == Mode.TIMELINE) return timeline(c)
        if (pts.isEmpty()) return msg(c, I18n.s(R.string.history_none))
        chart(c)
    }

    private fun xAxis(c: Canvas, left: Float, right: Float, y: Float, t0: Long, t1: Long) {
        text.color = C.DIM; text.textAlign = Paint.Align.CENTER
        // Uhrzeiten auf vollen Stunden, Abstand so, dass mindestens 56 dp zwischen den Beschriftungen liegen
        val span = (t1 - t0).toDouble()
        val steps = intArrayOf(1, 2, 3, 4, 6, 12)
        val maxLabels = ((right - left) / (56 * dp)).toInt().coerceAtLeast(2)
        val stepH = steps.firstOrNull { span / (it * 3600_000.0) <= maxLabels } ?: 12
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = t0; set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0); add(java.util.Calendar.HOUR_OF_DAY, 1) }
        while (cal.get(java.util.Calendar.HOUR_OF_DAY) % stepH != 0) cal.add(java.util.Calendar.HOUR_OF_DAY, 1)
        while (cal.timeInMillis < t1) {
            val x = left + ((cal.timeInMillis - t0) / span * (right - left)).toFloat()
            c.drawText(hhmm.format(cal.time), x, y, text)
            cal.add(java.util.Calendar.HOUR_OF_DAY, stepH)
        }
    }

    /** „Schöne“ Achsenwerte (1, 2, 2,5, 5 × 10^n). */
    private fun niceStep(range: Double, n: Int): Double {
        val raw = (if (range <= 0) 1.0 else range) / n
        val mag = 10.0.pow(floor(log10(raw)))
        val f = raw / mag
        return mag * (if (f <= 1) 1.0 else if (f <= 2) 2.0 else if (f <= 2.5) 2.5 else if (f <= 5) 5.0 else 10.0)
    }

    private fun fmt(v: Double, step: Double): String {
        val dec = if (step >= 1) 0 else ceil(-log10(step)).toInt().coerceAtMost(3)
        return String.format(I18n.locale, "%.${dec}f", v)
    }

    private fun chart(c: Canvas) {
        val t1 = System.currentTimeMillis(); val t0 = start()
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (q in pts) { val a = if (q.size > 2) q[2] else q[1]; val b = if (q.size > 3) q[3] else q[1]; lo = minOf(lo, a); hi = maxOf(hi, b) }
        if (lo == hi) { lo -= 1; hi += 1 }
        val step = niceStep(hi - lo, 4)
        val yMin = floor(lo / step) * step; val yMax = ceil(hi / step) * step
        // linke Spalte: breiteste Beschriftung
        var lw = 0f
        var v = yMin
        while (v <= yMax + step / 2) { lw = maxOf(lw, text.measureText(fmt(v, step) + if (unit.isNotEmpty()) " $unit" else "")); v += step }
        val left = lw + 8 * dp; val right = width - 4 * dp; val top = 8 * dp; val bottom = height - 24 * dp
        fun X(t: Double) = left + ((t - t0) / (t1 - t0) * (right - left)).toFloat()
        fun Y(y: Double) = bottom - ((y - yMin) / (yMax - yMin) * (bottom - top)).toFloat()
        grid.color = Theme.color("divider-color", HaUi.alpha(C.DIM, 0.3f))
        text.color = C.DIM; text.textAlign = Paint.Align.RIGHT
        v = yMin
        while (v <= yMax + step / 2) {
            val y = Y(v)
            c.drawLine(left, y, right, y, grid)
            c.drawText(fmt(v, step) + if (unit.isNotEmpty()) " $unit" else "", left - 6 * dp, y + text.textSize / 3, text)
            v += step
        }
        xAxis(c, left, right, height - 6 * dp, t0, t1)
        val col = Theme.color("graph-color-1", 0xFF4269D0.toInt())
        c.save(); c.clipRect(left, 0f, right, height.toFloat())
        if (mode == Mode.STATS && pts.isNotEmpty()) {
            // Band Min..Max
            val band = Path()
            pts.forEachIndexed { i, q -> if (i == 0) band.moveTo(X(q[0]), Y(q[3])) else band.lineTo(X(q[0]), Y(q[3])) }
            for (i in pts.indices.reversed()) band.lineTo(X(pts[i][0]), Y(pts[i][2]))
            band.close()
            fill.color = HaUi.alpha(col, 0.2f); c.drawPath(band, fill)
        }
        val path = Path()
        var px = 0f; var py = 0f
        pts.forEachIndexed { i, q ->
            val x = X(q[0]); val y = Y(q[1])
            if (i == 0) path.moveTo(x, y)
            else if (mode == Mode.LINE) { path.lineTo(x, py); path.lineTo(x, y) } else path.lineTo(x, y)
            px = x; py = y
        }
        // bis jetzt fortführen (up-to-now)
        if (pts.isNotEmpty()) path.lineTo(right, py)
        line.color = col
        c.drawPath(path, line)
        c.restore()
    }

    private val palette = intArrayOf(0xFF4269D0.toInt(), 0xFFEFB118.toInt(), 0xFFFF725C.toInt(), 0xFF6CC5B0.toInt(),
        0xFF3CA951.toInt(), 0xFFFF8AB7.toInt(), 0xFFA463F2.toInt(), 0xFF97BBF5.toInt())

    /** Farbe eines Zustands wie HA computeTimelineColor: Zustandsfarbe, sonst Farbfolge; nicht verfügbar = durchsichtig. */
    private fun colorOf(state: String, order: MutableList<String>): Int? {
        if (state == "unavailable" || state == "unknown") return null
        val st = EntityState(state, p.state(id)?.attrs ?: JSONObject())
        StateColor.stateColor(id, st)?.let { return it }
        if (state !in order) order += state
        return palette[order.indexOf(state) % palette.size]
    }

    private fun timeline(c: Canvas) {
        val t1 = System.currentTimeMillis(); val t0 = start()
        val left = 4 * dp; val right = width - 4 * dp; val top = 8 * dp; val bottom = top + 32 * dp
        fun X(t: Long) = left + ((t - t0).toDouble() / (t1 - t0) * (right - left)).toFloat()
        if (segs.isEmpty()) return msg(c, I18n.s(R.string.history_none))
        val order = ArrayList<String>()
        val r = RectF()
        for (i in segs.indices) {
            val (t, s) = segs[i]
            val a = X(maxOf(t, t0)); val b = X(if (i + 1 < segs.size) segs[i + 1].first else t1)
            val col = colorOf(s, order) ?: continue
            fill.color = col
            r.set(a, top, b, bottom)
            c.drawRect(r, fill)
            val label = Ha.stateText(id, EntityState(s, p.state(id)?.attrs ?: JSONObject()))
            if (text.measureText(label) + 8 * dp < b - a) {
                text.textAlign = Paint.Align.LEFT
                text.color = if (luma(col) > 0.6) 0xDE000000.toInt() else 0xFFFFFFFF.toInt()
                c.drawText(label, a + 4 * dp, (top + bottom) / 2 + text.textSize / 3, text)
            }
        }
        xAxis(c, left, right, height - 6 * dp, t0, t1)
    }

    private fun luma(c: Int): Double {
        val r = (c shr 16 and 255) / 255.0; val g = (c shr 8 and 255) / 255.0; val b = (c and 255) / 255.0
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

}
