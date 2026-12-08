package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Diagramm wie HA statistics-chart / history-chart (ECharts): Linien 1,5 px ohne Punkte, Band zwischen Min und Max
 * (Farbe 25 %), Balken (Füllung 50 %, Rand 1,5), Y-Achse links mit „schönen“ Werten und Einheit als Achsenname oben,
 * Gitterlinien, Zeitachse unten. Farben --graph-color-<n>.
 */
class SeriesChart(ctx: Context) : View(ctx) {
    class Series(
        val id: String, val name: String, val color: Int,
        val pts: List<DoubleArray>,                 // [t ms, wert]
        val lo: List<DoubleArray>? = null, val hi: List<DoubleArray>? = null,   // Band
        val step: Boolean = false, val bar: Boolean = false, val barMs: Long = 0, val toNow: Boolean = false,
        // gestapelte Balken (ECharts stack): positive nach oben, negative nach unten, in Reihenfolge der Liste
        val stack: Boolean = false,
        // gestrichelte Linie (ECharts lineStyle.type [7, 5]), Strichstärke in dp
        val dash: Boolean = false, val width: Float = 1.5f,
        // Fläche bis zur Nulllinie (Verlauf 0,75 → 0,25 wie power-sources-graph)
        val area: Boolean = false,
    )

    var series: List<Series> = emptyList(); set(v) { field = v; invalidate() }
    var t0 = 0L; var t1 = 0L
    var unit = ""
    var minY: Double? = null; var maxY: Double? = null; var fitY = false
    /** logarithmic_scale (HA: echarts type "log", Basis 10; Werte <= 0 entfallen). */
    var log = false
    var message: String? = null; set(v) { field = v; invalidate() }
    var autoHeightDp = 200

    private val dp = ctx.resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 11f, ctx.resources.displayMetrics) }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onMeasure(w: Int, h: Int) {
        val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (autoHeightDp * dp).toInt()
        setMeasuredDimension(MeasureSpec.getSize(w), hh)
    }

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

    override fun onDraw(c: Canvas) {
        message?.let { m ->
            text.color = C.DIM; text.textAlign = Paint.Align.CENTER
            c.drawText(m, width / 2f, height / 2f, text); return
        }
        if (series.isEmpty() || t1 <= t0) return
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (s in series) {
            for (q in s.pts) { lo = min(lo, q[1]); hi = max(hi, q[1]) }
            s.lo?.forEach { lo = min(lo, it[1]) }; s.hi?.forEach { hi = max(hi, it[1]) }
            if (s.bar) { lo = min(lo, 0.0); hi = max(hi, 0.0) }
        }
        // Stapel: Summen je Zeitpunkt
        val stacked = series.filter { it.bar && it.stack }
        if (stacked.isNotEmpty()) {
            val pos = HashMap<Double, Double>(); val neg = HashMap<Double, Double>()
            for (s in stacked) for (q in s.pts) { if (q[1] >= 0) pos[q[0]] = (pos[q[0]] ?: 0.0) + q[1] else neg[q[0]] = (neg[q[0]] ?: 0.0) + q[1] }
            pos.values.maxOrNull()?.let { hi = max(hi, it) }; neg.values.minOrNull()?.let { lo = min(lo, it) }
        }
        if (lo == Double.MAX_VALUE) return
        minY?.let { lo = if (fitY) min(lo, it) else it }
        maxY?.let { hi = if (fitY) max(hi, it) else it }
        val logScale = log && hi > 0
        if (logScale) {
            if (lo <= 0) lo = series.flatMap { s -> s.pts.map { it[1] } }.filter { it > 0 }.minOrNull() ?: hi
            minY?.takeIf { it > 0 && !fitY }?.let { lo = it }
        }
        if (lo == hi) { if (logScale) { lo /= 10; hi *= 10 } else { lo -= 1; hi += 1 } }
        val step = ChartAxis.step(hi - lo)
        val yMin = if (logScale) floor(log10(lo)) else if (minY != null && !fitY) lo else floor(lo / step) * step
        val yMax = if (logScale) ceil(log10(hi)).let { if (it <= yMin) yMin + 1 else it } else if (maxY != null && !fitY) hi else ceil(hi / step) * step
        // Beschriftungen: linear je Schritt, logarithmisch je Zehnerpotenz
        val ticks = ArrayList<Pair<Double, String>>()
        if (logScale) {
            var k = yMin
            while (k <= yMax + 0.5) { val tv = 10.0.pow(k); ticks.add(k to fmt(tv, if (k >= 0) 1.0 else tv)); k += 1 }
        } else {
            var v = yMin
            while (v <= yMax + step / 2) { ticks.add(v to fmt(v, step)); v += step }
        }
        var lw = 0f
        for ((_, s) in ticks) lw = max(lw, text.measureText(s))
        val left = lw + 8 * dp; val right = width - 4 * dp
        val top = if (unit.isNotEmpty()) 18 * dp else 8 * dp
        val bottom = height - 20 * dp
        fun X(t: Double) = left + ((t - t0) / (t1 - t0) * (right - left)).toFloat()
        fun pos(y: Double) = if (logScale) log10(if (y > 0) y else 10.0.pow(yMin)) else y
        val vMin = if (logScale) 10.0.pow(yMin) else yMin; val vMax = if (logScale) 10.0.pow(yMax) else yMax
        fun Y(y: Double) = bottom - ((pos(y) - yMin) / (yMax - yMin) * (bottom - top)).toFloat()
        grid.color = Theme.color("divider-color", HaUi.alpha(C.DIM, 0.3f))
        text.color = C.DIM; text.textAlign = Paint.Align.RIGHT
        for ((tv, s) in ticks) {
            val y = bottom - ((tv - yMin) / (yMax - yMin) * (bottom - top)).toFloat()
            c.drawLine(left, y, right, y, grid)
            c.drawText(s, left - 6 * dp, y + text.textSize / 3, text)
        }
        if (unit.isNotEmpty()) { text.textAlign = Paint.Align.LEFT; c.drawText(unit, 2 * dp, 11 * dp, text) }
        xAxis(c, left, right, height - 6 * dp)
        c.save(); c.clipRect(left, 0f, right, height.toFloat())
        // gestapelte Balken: eine Spalte je Zeitraum (80 %), Teile übereinander
        val posAcc = HashMap<Double, Double>(); val negAcc = HashMap<Double, Double>()
        for (s in stacked) for (q in s.pts) {
            if (q[1] == 0.0) continue
            val acc = if (q[1] >= 0) posAcc else negAcc
            val base = acc[q[0]] ?: 0.0; val top2 = base + q[1]; acc[q[0]] = top2
            val x0 = X(q[0] + s.barMs * 0.1); val x1 = X(q[0] + s.barMs * 0.9)
            val y0 = Y(base.coerceIn(vMin, vMax)); val y1 = Y(top2.coerceIn(vMin, vMax))
            fill.color = HaUi.alpha(s.color, 0.5f); c.drawRect(x0, min(y0, y1), x1, max(y0, y1), fill)
            line.color = s.color; c.drawRect(x0, min(y0, y1), x1, max(y0, y1), line)
        }
        val bars = series.filter { it.bar && !it.stack }
        bars.forEachIndexed { bi, s ->
            val slot = s.barMs * 0.8 / bars.size
            for (q in s.pts) {
                val x0 = X(q[0] + s.barMs * 0.1 + slot * bi); val x1 = X(q[0] + s.barMs * 0.1 + slot * (bi + 1))
                val y0 = Y(0.0.coerceIn(vMin, vMax)); val y1 = Y(q[1])
                fill.color = HaUi.alpha(s.color, 0.5f); c.drawRect(x0, min(y0, y1), x1, max(y0, y1), fill)
                line.color = s.color; c.drawRect(x0, min(y0, y1), x1, max(y0, y1), line)
            }
        }
        for (s in series.filter { !it.bar }) {
            val l = s.lo; val h = s.hi
            if (l != null && h != null && l.isNotEmpty() && l.size == h.size) {
                val band = Path()
                h.forEachIndexed { i, q -> if (i == 0) band.moveTo(X(q[0]), Y(q[1])) else band.lineTo(X(q[0]), Y(q[1])) }
                for (i in l.indices.reversed()) band.lineTo(X(l[i][0]), Y(l[i][1]))
                band.close(); fill.color = HaUi.alpha(s.color, 0.25f); c.drawPath(band, fill)
            }
            if (s.pts.isEmpty()) continue
            val path = Path(); var py = 0f
            s.pts.forEachIndexed { i, q ->
                val x = X(q[0]); val y = Y(q[1])
                if (i == 0) path.moveTo(x, y) else if (s.step) { path.lineTo(x, py); path.lineTo(x, y) } else path.lineTo(x, y)
                py = y
            }
            if (s.toNow) path.lineTo(X(t1.toDouble()), py)
            if (s.area && s.pts.size > 1) {
                val y0 = Y(0.0.coerceIn(vMin, vMax))
                val ap = Path(path).apply { lineTo(X(s.pts.last()[0]), y0); lineTo(X(s.pts.first()[0]), y0); close() }
                val peak = s.pts.maxOf { abs(it[1]) }.let { v -> if (s.pts.any { it[1] < 0 } && s.pts.none { it[1] > 0 }) Y(-v) else Y(v) }
                fill.shader = android.graphics.LinearGradient(0f, peak, 0f, y0, HaUi.alpha(s.color, 0.75f), HaUi.alpha(s.color, 0.25f), android.graphics.Shader.TileMode.CLAMP)
                c.drawPath(ap, fill); fill.shader = null
            }
            line.color = s.color; line.strokeWidth = s.width * dp
            line.pathEffect = if (s.dash) android.graphics.DashPathEffect(floatArrayOf(7 * dp, 5 * dp), 0f) else null
            c.drawPath(path, line)
            line.pathEffect = null; line.strokeWidth = 1.5f * dp
        }
        c.restore()
    }

    private fun xAxis(c: Canvas, left: Float, right: Float, y: Float) {
        text.color = C.DIM; text.textAlign = Paint.Align.CENTER
        val span = (t1 - t0).toDouble()
        val maxLabels = ((right - left) / (52 * dp)).toInt().coerceAtLeast(2)
        for ((t, s) in ChartAxis.timeTicks(t0, t1, maxLabels, android.text.format.DateFormat.is24HourFormat(context)))
            c.drawText(s, left + ((t - t0) / span * (right - left)).toFloat(), y, text)
    }
}

/** Gemeinsames für die Statistik-Karten. */
object StatsUtil {
    /** --color-1 … --color-54 (HA color.globals, 2026.11). */
    val PALETTE = intArrayOf(0xFF4269D0.toInt(), 0xFFF4BD4A.toInt(), 0xFFFF725C.toInt(), 0xFF6CC5B0.toInt(), 0xFFA463F2.toInt(), 0xFFFF8AB7.toInt(), 0xFF9C6B4E.toInt(), 0xFF97BBF5.toInt(), 0xFF01AB63.toInt(), 0xFF094BAD.toInt(), 0xFFC99000.toInt(), 0xFFD84F3E.toInt(), 0xFF49A28F.toInt(), 0xFF048732.toInt(), 0xFFD96895.toInt(), 0xFF8043CE.toInt(), 0xFF7599D1.toInt(), 0xFF7A4C31.toInt(), 0xFF6989F4.toInt(), 0xFFFFD444.toInt(), 0xFFFF957C.toInt(), 0xFF8FE9D3.toInt(), 0xFF62CC71.toInt(), 0xFFFFADDA.toInt(), 0xFFC884FF.toInt(), 0xFFBADEFF.toInt(), 0xFFBF8B6D.toInt(), 0xFF927ACC.toInt(), 0xFF97EE3F.toInt(), 0xFFBF3947.toInt(), 0xFF9F5B00.toInt(), 0xFFF48758.toInt(), 0xFF8CAED6.toInt(), 0xFFF2B94F.toInt(), 0xFFEFF26E.toInt(), 0xFFE43872.toInt(), 0xFFD9B100.toInt(), 0xFF9D7A00.toInt(), 0xFF698CFF.toInt(), 0xFF00D27E.toInt(), 0xFFD06800.toInt(), 0xFF009F82.toInt(), 0xFFC49200.toInt(), 0xFFCBE8FF.toInt(), 0xFFFECDDF.toInt(), 0xFFC27EB6.toInt(), 0xFF8CD2CE.toInt(), 0xFFC4B8D9.toInt(), 0xFFF883B0.toInt(), 0xFFA49100.toInt(), 0xFFF48800.toInt(), 0xFF27D0DF.toInt(), 0xFFA04A9B.toInt())

    /** HA getGraphColorByIndex: --graph-color-<n>. */
    fun color(i: Int): Int = Theme.colorOrNull("graph-color-${i + 1}") ?: Theme.color("color-${i % 54 + 1}", PALETTE[i % PALETTE.size])

    fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** Einträge `entities` (Zeichenkette oder Objekt) → (entity, name?, color?). */
    fun entities(card: JSONObject): List<Triple<String, String?, String?>> {
        val a = card.optJSONArray("entities") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            when (val e = a.opt(i)) {
                is String -> Triple(e, null, null)
                is JSONObject -> e.optString("entity").ifEmpty { null }?.let { Triple(it, e.optString("name").ifEmpty { null }, e.optString("color").ifEmpty { null }) }
                else -> null
            }
        }
    }

    /** Karte wie ha-card mit optionaler Kopfzeile, Diagramm (füllt feste Höhen) und Legende darunter. */
    fun frame(ctx: Context, card: JSONObject, chart: View, legend: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(ctx)
        val title = card.optString("title").trim()
        if (title.isNotEmpty()) addView(cardHeader(ctx, title).apply { setPadding(paddingLeft, paddingTop, paddingRight, 0) }, LinearLayout.LayoutParams(MATCH, WRAP))
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.space(4), if (title.isNotEmpty()) 0 else ctx.space(4), ctx.space(4), ctx.space(4))
            addView(chart, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(legend, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    fun legend(ctx: Context): FlowRow = FlowRow(ctx)

    fun setLegend(row: FlowRow, items: List<Pair<String, Int>>) {
        row.removeAllViews()
        row.visibility = if (items.size > 1) View.VISIBLE else View.GONE
        val ctx = row.context
        for ((name, col) in items) row.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ctx.dpi(6), ctx.dpi(6), 0)
            addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(HaUi.alpha(col, 0.5f)); setStroke(ctx.dpi(1), col); cornerRadius = ctx.dpf(2f) } },
                LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(10)).apply { marginEnd = ctx.dpi(6) })
            addView(TextView(ctx).apply { text = name; haFont("s", 12f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        })
    }

    /** Wiederholt laden, solange die View angehängt ist. */
    fun every(v: View, ms: Long, f: () -> Unit) {
        var last = 0L
        val r = object : Runnable { override fun run() { last = System.currentTimeMillis(); f(); v.postDelayed(this, ms) } }
        // sofort laden – auch auf vorgebauten Seiten, die noch nicht angezeigt werden
        android.os.Handler(android.os.Looper.getMainLooper()).post { last = System.currentTimeMillis(); f() }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) {
                v.removeCallbacks(r)
                val wait = (ms - (System.currentTimeMillis() - last)).coerceAtLeast(0)
                v.postDelayed(r, wait)
            }
            override fun onViewDetachedFromWindow(x: View) { v.removeCallbacks(r) }
        })
    }
}

/** statistics-graph wie hui-statistics-graph-card (recorder/statistics_during_period). */
object StatisticsGraphCard : CardType {
    override val types = setOf("statistics-graph")
    override val specs = mapOf("statistics-graph" to """
        {
          "keys": ["entities", "title", "days_to_show", "period", "chart_type", "stat_types", "min_y_axis", "max_y_axis",
                   "fit_y_data", "hide_legend", "unit", "logarithmic_scale"],
          "values": {
            "period": {"allowed": ["5minute", "hour", "day", "week", "month"]},
            "chart_type": {"allowed": ["line", "bar"]}
          },
          "partial": {
            "energy_date_selection": {"en": "Ignored: the display has no energy date selection", "de": "Ohne Wirkung: Das Display hat keine Energie-Datumsauswahl"}
          },
          "superfluous": ["expand_legend", "collection_key"]
        }
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 3)

    private val PERIOD_MS = mapOf("5minute" to 300_000L, "hour" to 3_600_000L, "day" to 86_400_000L, "week" to 604_800_000L, "month" to 2_592_000_000L)

    @SuppressLint("SetTextI18n")
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val ents = StatsUtil.entities(card).ifEmpty { return null }
        val chart = SeriesChart(ctx).apply { message = I18n.s(R.string.history_loading) }
        val legend = StatsUtil.legend(ctx)
        val root = StatsUtil.frame(ctx, card, chart, legend)
        val days = card.optDouble("days_to_show", 30.0)
        val period = card.optString("period").ifEmpty { if (days > 30) "month" else if (days > 7) "day" else if (days > 2) "hour" else "5minute" }
        val bar = card.optString("chart_type") == "bar"
        val cfgTypes = card.optJSONArray("stat_types")?.let { a -> (0 until a.length()).map { a.optString(it) } }
            ?: (card.optString("stat_types").ifEmpty { null }?.let { listOf(it) })
        chart.minY = card.optDouble("min_y_axis", Double.NaN).takeIf { !it.isNaN() }
        chart.maxY = card.optDouble("max_y_axis", Double.NaN).takeIf { !it.isNaN() }
        chart.fitY = card.optBoolean("fit_y_data")
        chart.log = card.optBoolean("logarithmic_scale")
        fun load() {
            // noch nicht verbunden (Start): gleich erneut versuchen statt erst zum nächsten Intervall
            val c = p.client?.takeIf { it.ready } ?: run { p.act.later(2000) { load() }; return }
            val ids = JSONArray().apply { ents.forEach { put(it.first) } }
            c.request(JSONObject().put("type", "recorder/get_statistics_metadata").put("statistic_ids", ids)) { okM, mm ->
                val meta = HashMap<String, JSONObject>()
                mm.optJSONArray("result")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { meta[it.optString("statistic_id")] = it } }
                // HA: ohne stat_types alle vorhandenen; Mittelwert-Statistiken → mean/min/max, Summen → change
                val types = cfgTypes ?: (if (meta.values.any { it.optBoolean("has_mean") || it.optString("mean_type") == "arithmetic" }) listOf("mean", "min", "max") else listOf("change"))
                val now = System.currentTimeMillis()
                val start = now - ((days * 24 + 1) * 3_600_000).toLong()
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("statistic_ids", ids).put("period", period).put("types", JSONArray(types))) { ok, msg ->
                    val res = msg.optJSONObject("result")
                    val list = ArrayList<SeriesChart.Series>(); val leg = ArrayList<Pair<String, Int>>()
                    var unit = card.optString("unit")
                    var first = Long.MAX_VALUE
                    ents.forEachIndexed { i, (id, name, color) ->
                        val arr = res?.optJSONArray(id) ?: return@forEachIndexed
                        val col = color?.let { Theme.parse(if (it.startsWith("#")) it else "var(--$it-color)") } ?: StatsUtil.color(i)
                        val st = p.state(id)
                        val label = name ?: st?.let { Ha.friendly(it, id) } ?: meta[id]?.optString("name")?.ifEmpty { null } ?: id
                        if (unit.isEmpty()) unit = meta[id]?.optString("statistics_unit_of_measurement").orEmpty().ifEmpty { st?.attrs?.optString("unit_of_measurement").orEmpty() }
                        fun col(k: String) = (0 until arr.length()).mapNotNull { j -> arr.optJSONObject(j)?.let { o -> o.optDouble(k, Double.NaN).takeIf { !it.isNaN() }?.let { doubleArrayOf(o.optDouble("start"), it) } } }
                        arr.optJSONObject(0)?.optDouble("start")?.let { first = min(first, it.toLong()) }
                        val hasBand = !bar && "min" in types && "max" in types
                        var legendDone = false
                        for (t in types) {
                            if (hasBand && (t == "min" || t == "max")) continue
                            val pts = col(t); if (pts.isEmpty()) continue
                            list += SeriesChart.Series("$id-$t", label, col, pts,
                                lo = if (hasBand && t == "mean") col("min") else null, hi = if (hasBand && t == "mean") col("max") else null,
                                bar = bar, barMs = PERIOD_MS[period] ?: 3_600_000L)
                            if (!legendDone) { leg += label to col; legendDone = true }
                        }
                        // nur Band ohne Mittelwert
                        if (hasBand && "mean" !in types) list += SeriesChart.Series("$id-band", label, col, emptyList(), col("min"), col("max"))
                    }
                    chart.post {
                        chart.t0 = if (first != Long.MAX_VALUE) first else start; chart.t1 = now
                        chart.unit = unit
                        chart.message = if (!ok) I18n.s(R.string.history_error) else if (list.isEmpty()) I18n.s(R.string.history_none) else null
                        chart.series = list
                        StatsUtil.setLegend(legend, if (card.optBoolean("hide_legend")) emptyList() else leg)
                    }
                }
            }
        }
        StatsUtil.every(root, if (period == "5minute") 300_000L else 3_600_000L) { load() }
        return root
    }
}

/** history-graph wie hui-history-graph-card: Zahlenwerte als Stufenlinien je Einheit, sonst Zeitleisten. */
object HistoryGraphCard : CardType {
    override val types = setOf("history-graph")
    override val specs = mapOf("history-graph" to """
        {
          "keys": ["entities", "title", "hours_to_show", "min_y_axis", "max_y_axis", "fit_y_data", "hide_legend", "logarithmic_scale"],
          "partial": {
            "split_device_classes": {"en": "Charts are split by unit only", "de": "Diagramme werden nur nach Einheit getrennt"},
            "label_position": {"en": "Labels always beside the chart", "de": "Beschriftung immer neben dem Diagramm"}
          },
          "superfluous": ["expand_legend", "show_names", "refresh_interval"]
        }
    """.trimIndent())
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val ents = StatsUtil.entities(card).ifEmpty { return null }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val legend = StatsUtil.legend(ctx).apply { visibility = View.GONE }
        val root = StatsUtil.frame(ctx, card, box, legend)
        val hours = card.optDouble("hours_to_show", 24.0)
        val loading = TextView(ctx).apply { text = I18n.s(R.string.history_loading); setTextColor(C.DIM); gravity = Gravity.CENTER; haFont("s", 12f) }
        box.addView(loading, LinearLayout.LayoutParams(MATCH, ctx.dpi(60)))
        fun load() {
            // noch nicht verbunden (Start): gleich erneut versuchen statt erst zum nächsten Intervall
            val c = p.client?.takeIf { it.ready } ?: run { p.act.later(2000) { load() }; return }
            val now = System.currentTimeMillis(); val start = now - (hours * 3_600_000).toLong()
            c.request(JSONObject().put("type", "history/history_during_period").put("start_time", StatsUtil.iso(start))
                .put("entity_ids", JSONArray().apply { ents.forEach { put(it.first) } }).put("minimal_response", true)
                .put("no_attributes", true).put("significant_changes_only", false)) { ok, msg ->
                val res = msg.optJSONObject("result")
                // je Einheit ein Diagramm (HA: nach Einheit/Geräteklasse), Rest als Zeitleiste
                val byUnit = LinkedHashMap<String, MutableList<SeriesChart.Series>>()
                val tl = ArrayList<Triple<String, String, List<Pair<Long, String>>>>()
                ents.forEachIndexed { i, (id, name, color) ->
                    val arr = res?.optJSONArray(id) ?: return@forEachIndexed
                    val st = p.state(id)
                    val unit = st?.attrs?.optString("unit_of_measurement").orEmpty()
                    val label = name ?: st?.let { Ha.friendly(it, id) } ?: id
                    val pts = ArrayList<DoubleArray>(); val segs = ArrayList<Pair<Long, String>>()
                    var last = start / 1000.0
                    for (j in 0 until arr.length()) {
                        val o = arr.optJSONObject(j) ?: continue
                        val t = o.optDouble("lu", o.optDouble("lc", last)).let { max(it, start / 1000.0) }; last = t
                        val s = o.optString("s")
                        s.toDoubleOrNull()?.let { pts += doubleArrayOf(t * 1000, it) }
                        if (segs.lastOrNull()?.second != s) segs += (t * 1000).toLong() to s
                    }
                    if (unit.isNotEmpty() && pts.isNotEmpty()) {
                        val col = color?.let { Theme.parse(if (it.startsWith("#")) it else "var(--$it-color)") } ?: StatsUtil.color(byUnit.values.sumOf { it.size })
                        byUnit.getOrPut(unit) { ArrayList() } += SeriesChart.Series(id, label, col, pts, step = true, toNow = true)
                    } else tl += Triple(id, label, segs)
                }
                box.post {
                    box.removeAllViews()
                    for ((unit, list) in byUnit) {
                        box.addView(SeriesChart(ctx).apply {
                            t0 = start; t1 = now; this.unit = unit; series = list; autoHeightDp = 180
                            minY = card.optDouble("min_y_axis", Double.NaN).takeIf { !it.isNaN() }
                            maxY = card.optDouble("max_y_axis", Double.NaN).takeIf { !it.isNaN() }
                            fitY = card.optBoolean("fit_y_data")
                            log = card.optBoolean("logarithmic_scale")
                        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
                        val leg = StatsUtil.legend(ctx)
                        StatsUtil.setLegend(leg, if (card.optBoolean("hide_legend")) emptyList() else list.map { it.name to it.color })
                        box.addView(leg, LinearLayout.LayoutParams(MATCH, WRAP))
                    }
                    for ((tid, label, segs) in tl) box.addView(Timeline(ctx, label, segs, start, now) { s -> Registry.translateState(tid, s, p.state(tid)?.attrs?.optString("device_class").orEmpty()) ?: s }, LinearLayout.LayoutParams(MATCH, ctx.dpi(44)))
                    if (!ok || (byUnit.isEmpty() && tl.isEmpty())) box.addView(loading.apply { text = I18n.s(if (!ok) R.string.history_error else R.string.history_none) })
                }
            }
        }
        StatsUtil.every(root, 300_000L) { load() }
        return root
    }

    /** Zeitleiste: Name, darunter Balken je Zustand (Farbfolge, nicht verfügbar durchsichtig). */
    private class Timeline(ctx: Context, val label: String, val segs: List<Pair<Long, String>>, val t0: Long, val t1: Long,
                           val stateLabel: (String) -> String = { it }) : View(ctx) {
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 11f, ctx.resources.displayMetrics) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 11f, ctx.resources.displayMetrics) }
        override fun onDraw(c: Canvas) {
            val dp = resources.displayMetrics.density
            text.color = C.TEXT; c.drawText(label, 0f, 12 * dp, text)
            val order = ArrayList<String>()
            val top = 16 * dp; val bot = height - 2 * dp
            for (i in segs.indices) {
                val (t, s) = segs[i]; val e = if (i + 1 < segs.size) segs[i + 1].first else t1
                if (s == "unavailable" || s == "unknown") continue
                if (s !in order) order += s
                paint.color = StatsUtil.color(order.indexOf(s))
                val x0 = (t - t0).toFloat() / (t1 - t0) * width; val x1 = (e - t0).toFloat() / (t1 - t0) * width
                c.drawRect(x0, top, x1, bot, paint)
                // ab 2.49b3: Zustandstext im Balken wie HA-Zeitleiste, nur wenn er ganz hineinpasst
                val txt = stateLabel(s); val tw = inner.measureText(txt)
                if (x1 - x0 > tw + 8 * dp) {
                    val col = paint.color
                    val yiq = (Color.red(col) * 299 + Color.green(col) * 587 + Color.blue(col) * 114) / 1000
                    inner.color = if (yiq >= 150) Color.BLACK else Color.WHITE
                    c.drawText(txt, x0 + 4 * dp, (top + bot) / 2 - (inner.ascent() + inner.descent()) / 2, inner)
                }
            }
        }
    }
}

/** statistic wie hui-statistic-card: Name, Symbol, Wert (3xl) mit Einheit über recorder/statistic_during_period. */
object StatisticCard : CardType {
    override val types = setOf("statistic")
    override val specs = mapOf("statistic" to """
        {
          "keys": ["entity", "name", "icon", "unit", "stat_type", "period", "theme"],
          "values": {"stat_type": {"allowed": ["change", "max", "min", "mean"]}},
          "partial": {"energy_date_selection": {"en": "Ignored: the display has no energy date selection", "de": "Ohne Wirkung: Das Display hat keine Energie-Datumsauswahl"}},
          "superfluous": ["footer", "collection_key", "entities"]
        }
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 2)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx); gravity = Gravity.TOP }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), 0); gravity = Gravity.CENTER_VERTICAL }
        val name = TextView(ctx).apply { haFont("l", 16f, "medium"); setTextColor(C.DIM); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; minHeight = ctx.dpi(40); gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(ctx, 24, false)
        head.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f)); head.addView(icon, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(16), 0, ctx.dpi(16), ctx.dpi(16)); gravity = Gravity.BOTTOM; isBaselineAligned = true }
        val value = TextView(ctx).apply { haFont("3xl", 28f); setTextColor(C.TEXT); maxLines = 1 }
        val unit = TextView(ctx).apply { haFont("l", 16f); setTextColor(C.DIM); maxLines = 1 }
        info.addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(4) }); info.addView(unit)
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(View(ctx), LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = -ctx.dpi(4) })
        p.bind(id) {
            val st = p.state(id)
            name.text = card.optString("name").ifEmpty { null } ?: st?.let { Ha.friendly(it, id) } ?: id
            icon.set(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), Theme.color("state-icon-color", 0xFF44739E.toInt()), false)
            if (card.optString("unit").isEmpty()) unit.text = st?.attrs?.optString("unit_of_measurement").orEmpty()
        }
        card.optString("unit").ifEmpty { null }?.let { unit.text = it }
        val stat = card.optString("stat_type", "change")
        fun load() {
            // noch nicht verbunden (Start): gleich erneut versuchen statt erst zum nächsten Intervall
            val c = p.client?.takeIf { it.ready } ?: run { p.act.later(2000) { load() }; return }
            val req = JSONObject().put("type", "recorder/statistic_during_period").put("statistic_id", id).put("types", JSONArray().put(stat))
            card.optJSONObject("period")?.let { per -> for (k in listOf("calendar", "fixed_period", "rolling_window")) per.optJSONObject(k)?.let { req.put(k, it) } }
            c.request(req) { ok, msg ->
                val v = msg.optJSONObject("result")?.opt(stat)
                value.post {
                    value.text = when {
                        !ok -> "?"
                        v == null || v == JSONObject.NULL -> "?"
                        else -> NumberFormat.getNumberInstance(I18n.locale).apply {
                            val prec = Registry.precision(id)
                            if (prec != null) { minimumFractionDigits = prec; maximumFractionDigits = prec } else maximumFractionDigits = 2
                        }.format((v as? Number)?.toDouble() ?: v.toString().toDoubleOrNull() ?: 0.0)
                    }
                }
            }
        }
        attachActions(root, p, JSONObject(), id, "more-info")
        StatsUtil.every(root, 300_000L) { load() }
        return root
    }
}
