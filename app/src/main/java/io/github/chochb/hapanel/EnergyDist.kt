package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.ceil

/**
 * hui-energy-distribution-card (Tageswerte): Kreise 80 (Rand 2) für Solar (oben), Netz (links), Zuhause (rechts),
 * Batterie (unten), Beschriftung 12, Linien aus dem SVG-Pfad (viewBox 100 × 100, slice) in Quellfarben, Zuhause-Kreis mit
 * Anteilsbögen (Solar, Batterie, Netz). Werte wie formatConsumptionShort in der größten Einheit.
 * Offen: CO₂-Kreis, Gas/Wasser, bewegte Punkte, Link zum Energie-Dashboard (link_dashboard), Tippen auf Kreise.
 */
object EnergyDistributionCardType : CardType {
    override val types = setOf("energy-distribution")
    override val specs = mapOf("energy-distribution" to """{"keys": ["title", "link_dashboard"], "superfluous": ["collection_key"],
        "partial": {"link_dashboard": {"en": "No link to the energy dashboard", "de": "Ohne Link zum Energie-Dashboard"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    /** formatConsumptionShort mit Zieleinheit. */
    private fun fmtShort(v: Double, unit: String?): String {
        val units = listOf("Wh", "kWh", "MWh", "GWh")
        var i = 1; var x = v
        val t = unit?.let { units.indexOf(it) } ?: -1
        if (t >= 0) { while (t < i) { x *= 1000; i-- }; while (t > i) { x /= 1000; i++ } }
        else { while (abs(x) < 1 && i > 0) { x *= 1000; i-- }; while (abs(x) >= 1000 && i < 3) { x /= 1000; i++ } }
        val dig = if (abs(x) < 10) 2 else if (abs(x) < 100) 1 else 0
        return Energy.fmt(x, units[i], dig)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val hasTitle = card.optString("title").isNotEmpty()
        card.optString("title").ifEmpty { null }?.let { root.addView(cardHeader(ctx, it)) }
        // .card-content unter dem Kopf ohne Abstand oben
        val body = DistView(ctx).apply { topPad = if (hasTitle) 0 else 16 }
        root.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        var tries = 0
        val watched = HashSet<String>()
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                val prefs = run { var r: JSONObject? = null; Energy.prefs(p) { r = it }; r } ?: JSONObject()
                val src = Energy.sources(prefs)
                val hasGrid = src.any { it.optString("type") == "grid" }
                val hasReturn = src.any { it.optString("type") == "grid" && it.optString("stat_energy_to").isNotEmpty() }
                val hasSolar = src.any { it.optString("type") == "solar" }
                val hasBattery = src.any { it.optString("type") == "battery" }
                val cons = EnergyData.consumption(d).total
                val t = d.total
                val fromGrid = t["from_grid"] ?: 0.0; val toGrid = if (hasReturn) t["to_grid"] ?: 0.0 else null
                val solar = t["solar"] ?: 0.0
                val batIn = t["to_battery"] ?: 0.0; val batOut = t["from_battery"] ?: 0.0
                val home = max(0.0, cons.getValue("used_total"))
                val usedSolar = if (hasSolar) cons.getValue("used_solar") else 0.0
                val usedBat = if (hasBattery) max(cons.getValue("used_battery"), 0.0) else 0.0
                val usedGrid = if (hasGrid) max(cons.getValue("used_grid"), 0.0) else 0.0
                val maxE = listOf(solar, toGrid ?: 0.0, fromGrid, home, batIn, batOut).max()
                val unit = fmtShort(maxE, null).split(" ").last()
                // SOC (stat_soc) aus dem Zustand, wenn vorhanden
                val socId = src.firstOrNull { it.optString("type") == "battery" }?.optString("stat_soc")?.ifEmpty { null }
                val soc = socId?.let { id -> p.state(id)?.state?.toDoubleOrNull() ?: run {
                    // stat_soc steht nicht im Dashboard: eigenes Abo, dann neu zeichnen
                    if (watched.add(id)) p.subscription { c -> c.watch(id) { root.post { load() } } }; null } }
                body.set(DistView.Data(hasGrid, toGrid != null, hasSolar, hasBattery,
                    grid = listOfNotNull(toGrid?.let { "←" to fmtShort(it, unit) }, (if (toGrid != null) "→" else "") to fmtShort(fromGrid, unit)),
                    solar = fmtShort(solar, unit), home = fmtShort(home, unit),
                    battery = listOf("↓" to fmtShort(batIn, unit), "↑" to fmtShort(batOut, unit)),
                    soc = soc?.let { Energy.fmt(it, "%", 0) }, socVal = soc,
                    usedSolar = usedSolar, usedBattery = usedBat, usedGrid = usedGrid,
                    labels = listOf(if (de) "Netz" else "Grid", if (de) "PV" else "Solar", "Home", if (de) "Batterie" else "Battery")))
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        return root
    }
}

@SuppressLint("ViewConstructor")
class DistView(ctx: Context) : FrameLayout(ctx) {
    class Data(val hasGrid: Boolean, val hasReturn: Boolean, val hasSolar: Boolean, val hasBattery: Boolean,
               val grid: List<Pair<String, String>>, val solar: String, val home: String, val battery: List<Pair<String, String>>,
               val soc: String?, val socVal: Double?, val usedSolar: Double, val usedBattery: Double, val usedGrid: Double, val labels: List<String>)

    private var data: Data? = null
    private val dp = ctx.resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * dp }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f * dp }
    private val colGrid get() = Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt())
    private val colReturn get() = Theme.color("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt())
    private val colSolar get() = Theme.color("energy-solar-color", 0xFFFF9800.toInt())
    private val colBatOut get() = Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt())
    private val colBatIn get() = Theme.color("energy-battery-in-color", 0xFFF06292.toInt())
    private var homeCircle: View? = null
    var topPad = 16

    init { setWillNotDraw(false) }

    fun set(d: Data) { data = d; rebuild() }

    private fun dpi(v: Int) = (v * dp).toInt()

    private fun circle(border: Int?, lines: List<Pair<String, Int>>, icon: String, iconCol: Int, side: String? = null): View {
        val c = context
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            if (border != null) background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(dpi(2), border) }
            val ic = IconView(c, 24, false).apply { set(icon, iconCol, false) }
            if (side == null) addView(ic, LinearLayout.LayoutParams(dpi(24), dpi(26)))
            else addView(LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(ic, LinearLayout.LayoutParams(dpi(24), dpi(26)))
                addView(TextView(c).apply { text = side; textSize = 12f; setTextColor(C.TEXT); includeFontPadding = false }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(2) })
            }, LinearLayout.LayoutParams(WRAP, WRAP))
            for ((t, col) in lines) addView(TextView(c).apply { text = t; textSize = 12f; setTextColor(col); includeFontPadding = false; maxLines = 1
                gravity = Gravity.CENTER }, LinearLayout.LayoutParams(WRAP, dpi(13)))
        }
    }

    private fun label(t: String) = TextView(context).apply { text = t; textSize = 12f; setTextColor(C.DIM); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER }

    private fun spacer() = View(context)

    private fun rebuild() {
        removeAllViews()
        val d = data ?: return
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16), dpi(topPad), dpi(16), dpi(16)) }
        fun row(vararg v: Pair<View, Int>): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            v.forEachIndexed { i, (view, w) ->
                if (i > 0) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(view, LinearLayout.LayoutParams(dpi(w), WRAP))
            }
        }
        fun container(top: View?, circle: View, bottom: View?, h: Int?, endAlign: Boolean = false) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL or (if (endAlign) Gravity.BOTTOM else Gravity.TOP)
            if (h != null) minimumHeight = dpi(h)
            top?.let { addView(it, LinearLayout.LayoutParams(dpi(80), dpi(20))) }
            addView(circle, LinearLayout.LayoutParams(dpi(80), dpi(80)))
            bottom?.let { addView(it, LinearLayout.LayoutParams(dpi(80), dpi(20))) }
        }
        if (d.hasSolar) {
            val sc = circle(colSolar, listOf(d.solar to C.TEXT), "mdi:solar-power", C.TEXT)
            col.addView(row(spacer() to 84, container(label(d.labels[1]), sc, null, 130) to 80, spacer() to 84), LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val gridView = if (d.hasGrid) container(null, circle(colGrid, d.grid.mapIndexed { i, (a, v) -> "$a$v".trim() to (if (d.hasReturn && i == 0) colReturn else colGrid) },
            "mdi:transmission-tower", C.TEXT), label(d.labels[0]), null) else View(context)
        val hc = circle(null, listOf(d.home to C.TEXT), "mdi:home", C.TEXT)
        homeCircle = hc
        col.addView(row(gridView to (if (d.hasGrid) 80 else 84), container(null, hc, label(d.labels[2]), null) to 80), LinearLayout.LayoutParams(MATCH, WRAP))
        if (d.hasBattery) {
            val lines = ArrayList<Pair<String, Int>>()
            lines += "${d.battery[0].first}${d.battery[0].second}" to colBatIn
            lines += "${d.battery[1].first}${d.battery[1].second}" to colBatOut
            // batteryLevelIconPath: Symbol nach Ladestand, Ladestand rechts daneben (.battery-soc)
            val lvl = d.socVal?.let { ((it / 10).toInt() * 10).coerceIn(0, 100) }
            val icon = when (lvl) { null -> "mdi:battery-high"; 0 -> "mdi:battery-outline"; 100 -> "mdi:battery"; else -> "mdi:battery-$lvl" }
            val bc = circle(colBatOut, lines, icon, C.TEXT, d.soc)
            col.addView(row(spacer() to 84, container(null, bc, label(d.labels[3]), 110, endAlign = true) to 80, spacer() to 84), LinearLayout.LayoutParams(MATCH, WRAP))
        }
        addView(col, LayoutParams(MATCH, WRAP))
        // Inhalt höchstens 500 breit, mittig (.row max-width 500)
        col.post { val w = width - dpi(32); if (w > dpi(500)) col.setPadding(dpi(16) + (w - dpi(500)) / 2, dpi(topPad), dpi(16) + (w - dpi(500)) / 2, dpi(16)) }
        invalidate()
    }

    override fun dispatchDraw(c: Canvas) {
        val d = data
        if (d != null && width > 0) drawLines(c, d)
        super.dispatchDraw(c)
        if (d != null) drawHomeArcs(c, d)
    }

    /** .lines: unten 0 (mit Batterie 100), Höhe 146 (156), Innenabstand 0 16 16; .flow Breite 100 % − 160 (≤ 340), SVG slice. */
    private fun drawLines(c: Canvas, d: Data) {
        val high = d.hasBattery
        val h = (if (high) 156 else 146) * dp
        val bottom = height - (if (high) 100 * dp else 0f)
        val top = bottom - h
        val innerW = width - 32 * dp
        val fw = min(innerW - 160 * dp, 340 * dp); val fh = h - 16 * dp
        val fx = 16 * dp + (innerW - fw) / 2
        val s = max(fw / 100f, fh / 100f)
        val ox = fx + (fw - 100 * s) / 2; val oy = top + (fh - 100 * s) / 2
        c.save(); c.clipRect(fx, top, fx + fw, top + fh)
        fun X(v: Float) = ox + v * s
        fun Y(v: Float) = oy + v * s
        fun draw(color: Int, build: Path.() -> Unit) { line.color = color; c.drawPath(Path().apply(build), line) }
        val b = d.hasBattery
        if (d.hasReturn && d.hasSolar) draw(colReturn) {
            val x0 = if (b) 45f else 47f; moveTo(X(x0), Y(0f)); lineTo(X(x0), Y(15f))
            if (b) cubicTo(X(x0), Y(50f), X(x0 - 10), Y(45f), X(x0 - 30), Y(45f)) else cubicTo(X(x0), Y(55f), X(x0 - 10), Y(50f), X(x0 - 30), Y(50f))
            rLineTo(-20 * s, 0f)
        }
        if (d.hasSolar) draw(colSolar) {
            val x0 = if (b) 55f else 53f; moveTo(X(x0), Y(0f)); lineTo(X(x0), Y(15f))
            if (b) cubicTo(X(x0), Y(50f), X(x0 + 10), Y(45f), X(x0 + 30), Y(45f)) else cubicTo(X(x0), Y(55f), X(x0 + 10), Y(50f), X(x0 + 30), Y(50f))
            rLineTo(20 * s, 0f)
        }
        if (b) {
            draw(colBatOut) { moveTo(X(55f), Y(100f)); lineTo(X(55f), Y(85f)); cubicTo(X(55f), Y(50f), X(65f), Y(55f), X(85f), Y(55f)); rLineTo(20 * s, 0f) }
            if (d.hasGrid) draw(C.TEXT) { moveTo(X(45f), Y(100f)); lineTo(X(45f), Y(85f)); cubicTo(X(45f), Y(50f), X(35f), Y(55f), X(15f), Y(55f)); rLineTo(-20 * s, 0f) }
            if (d.hasSolar) draw(colBatIn) { moveTo(X(50f), Y(0f)); lineTo(X(50f), Y(100f)) }
        }
        if (d.hasGrid) draw(colGrid) { val y = if (b) 50f else if (d.hasSolar) 56f else 53f; moveTo(X(0f), Y(y)); lineTo(X(100f), Y(y)) }
        c.restore()
    }

    /** computeEnergyDistributionHomeCircleArcs (vereinfacht): Bögen nach Anteil, Netz ab 3 Uhr, dann Batterie, Solar bis 3 Uhr. */
    private fun drawHomeArcs(c: Canvas, d: Data) {
        val hc = homeCircle ?: return
        val loc = IntArray(2); hc.getLocationInWindow(loc); val me = IntArray(2); getLocationInWindow(me)
        val x = (loc[0] - me[0]).toFloat(); val y = (loc[1] - me[1]).toFloat()
        val total = d.usedSolar + d.usedBattery + d.usedGrid
        val r = 38 * dp; val cx = x + 40 * dp; val cy = y + 40 * dp
        val oval = RectF(cx - r, cy - r, cx + r, cy + r)
        if (total <= 0 || (!d.hasSolar && !d.hasBattery)) {
            arc.strokeWidth = 2 * dp; arc.color = if (d.hasSolar) colSolar else colGrid
            c.drawCircle(cx, cy, 39 * dp, arc); arc.strokeWidth = 4 * dp; return
        }
        val g = (360 * d.usedGrid / total).toFloat(); val bat = (360 * d.usedBattery / total).toFloat(); val so = (360 * d.usedSolar / total).toFloat()
        if (g > 0) { arc.color = colGrid; c.drawArc(oval, 0f, g, false, arc) }
        if (bat > 0) { arc.color = colBatOut; c.drawArc(oval, 360f - so - bat, bat, false, arc) }
        if (so > 0) { arc.color = colSolar; c.drawArc(oval, 360f - so, so, false, arc) }
    }
}

/**
 * hui-energy-devices-graph-card (Balkenmodus): Tagesverbrauch je Gerät (device_consumption) als waagerechte Balken,
 * absteigend, Farbe --graph-color-n (Fläche 50 %, Rand voll, Ecken rechts 4), Namen links (12, höchstens 100 breit),
 * Achse kWh; Höhe Anzahl × 28 + 50. Ohne hide_compound_stats werden enthaltene Geräte vom übergeordneten abgezogen.
 * Offen: Kreisdiagramm (modes pie), Umschaltknopf, Legende, Vergleich, Tippen für Details.
 */
object EnergyDevicesGraphCardType : CardType {
    override val types = setOf("energy-devices-graph")
    override val specs = mapOf("energy-devices-graph" to """{"keys": ["title", "max_devices", "hide_compound_stats", "modes", "expand_legend"],
        "superfluous": ["collection_key"],
        "partial": {"modes": {"en": "Bar chart only", "de": "Nur Balkendiagramm"}, "expand_legend": {"en": "No legend", "de": "Ohne Legende"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        card.optString("title").ifEmpty { null }?.let { root.addView(cardHeader(ctx, it)) }
        val bars = DeviceBars(ctx)
        root.addView(bars, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(ctx.dpi(16), if (card.has("title")) -ctx.dpi(16) else ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) })
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client?.takeIf { it.ready } ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                val devs = prefs?.optJSONArray("device_consumption") ?: return@prefs
                val list = (0 until devs.length()).mapNotNull { devs.optJSONObject(it) }
                if (list.isEmpty()) return@prefs
                val ids = org.json.JSONArray(list.map { it.optString("stat_consumption") })
                val cal = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
                var start = cal.timeInMillis
                if (System.currentTimeMillis() < start + 3_600_000) start -= 86_400_000
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("end_time", StatsUtil.iso(start + 86_400_000)).put("statistic_ids", ids).put("period", "hour")
                    .put("units", JSONObject().put("energy", "kWh")).put("types", org.json.JSONArray().put("change"))) { ok, msg ->
                    if (!ok) return@request
                    val res = msg.optJSONObject("result") ?: JSONObject()
                    val tot = HashMap<String, Double>()
                    for (d in list) {
                        val id = d.optString("stat_consumption"); val a = res.optJSONArray(id)
                        tot[id] = if (a == null) 0.0 else (0 until a.length()).sumOf { a.optJSONObject(it)?.optDouble("change", 0.0)?.takeIf { v -> !v.isNaN() } ?: 0.0 }
                    }
                    val hide = card.optBoolean("hide_compound_stats")
                    val compound = list.mapNotNull { it.optString("included_in_stat").ifEmpty { null } }.toSet()
                    val rows = ArrayList<DeviceBars.Row>()
                    list.forEachIndexed { i, d ->
                        val id = d.optString("stat_consumption")
                        var v = tot[id] ?: 0.0
                        if (!hide) { val child = list.filter { it.optString("included_in_stat") == id }.sumOf { tot[it.optString("stat_consumption")] ?: 0.0 }; v -= min(v, child) }
                        else if (id in compound) return@forEachIndexed
                        val name = d.optString("name").ifEmpty { null } ?: p.state(id)?.let { Ha.friendly(it, id) } ?: Registry.registryName(id) ?: id
                        rows += DeviceBars.Row(name, v, StatsUtil.color(i))
                    }
                    rows.sortByDescending { it.value }
                    val max = card.optInt("max_devices", 0)
                    val shown = if (max > 0) rows.take(max) else rows
                    bars.post { bars.set(shown) }
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        return root
    }
}

@SuppressLint("ViewConstructor")
class DeviceBars(ctx: Context) : View(ctx) {
    class Row(val name: String, val value: Double, val color: Int)
    private var rows = listOf<Row>()
    private val dp = ctx.resources.displayMetrics.density
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * dp }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp }

    fun set(r: List<Row>) { rows = r; requestLayout(); invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), ((max(100, rows.size * 28 + 30)) * dp).toInt())
    }

    override fun onDraw(c: Canvas) {
        if (rows.isEmpty()) return
        val maxV = rows.maxOf { it.value }.coerceAtLeast(0.001)
        val step = ChartAxis.step(maxV)
        val top = ceil(maxV / step) * step
        txt.color = C.DIM
        // HA-Vergleich X2 22.11.2026: Namen höchstens ~98 breit, Achse 0 … mit kWh rechts über den Zahlen
        val labelW = min(98 * dp, rows.maxOf { txt.measureText(it.name) })
        val left = labelW + 5 * dp; val right = width - 40 * dp
        val y0 = 0f; val y1 = height - 22 * dp
        val rowH = (y1 - y0) / rows.size
        grid.color = Theme.color("divider-color", HaUi.alpha(C.DIM, 0.3f))
        var v = 0.0
        txt.textAlign = Paint.Align.CENTER
        while (v <= top + step / 2) {
            val x = left + (v / top * (right - left)).toFloat()
            c.drawLine(x, y0, x, y1, grid)
            c.drawText(Energy.fmt(v, "", 2), x, y1 + 18 * dp, txt)
            v += step
        }
        txt.textAlign = Paint.Align.LEFT
        c.drawText("kWh", right + 8 * dp, y1 + 2 * dp, txt)
        rows.forEachIndexed { i, r ->
            val cy = y0 + rowH * (i + 0.5f)
            txt.textAlign = Paint.Align.RIGHT; txt.color = C.DIM
            val name = TextUtils.ellipsize(r.name, android.text.TextPaint(txt), labelW, TextUtils.TruncateAt.END).toString()
            c.drawText(name, left - 5 * dp, cy - (txt.descent() + txt.ascent()) / 2, txt)
            val x1 = left + (r.value / top * (right - left)).toFloat()
            val bh = min(rowH * 0.7f, 22 * dp)
            if (x1 > left) {
                val rect = RectF(left, cy - bh / 2, x1, cy + bh / 2)
                val rad = min(4 * dp, (x1 - left) / 2)
                val path = Path().apply { addRoundRect(rect, floatArrayOf(0f, 0f, rad, rad, rad, rad, 0f, 0f), Path.Direction.CW) }
                fill.color = HaUi.alpha(r.color, 0.5f); c.drawPath(path, fill)
                stroke.color = r.color; c.drawPath(path, stroke)
            }
        }
    }
}
