package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Balkenreihe der M3-Energiekarten: gefüllt/aktuell/Zukunft (gestrichelt), Prognose-Rest gestrichelt oben, Durchschnittslinie, Tipp-Blase. */
class M3Bars(ctx: Context) : View(ctx) {
    class Bar(val value: Double, val current: Boolean = false, val future: Boolean = false, val forecast: Double? = null)
    var bars: List<Bar> = emptyList(); set(v) { field = v; invalidate() }
    var maxH = 90f; var minH = 8f; var gap = 6f; var radius = 9f; var outlineRadius = 4f
    var fill = 0; var current = 0; var outline = 0
    var average: Double? = null
    var fmt: (Double) -> String = { it.toString() }
    private var active = -1
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val r = RectF()
    private val hide = Runnable { active = -1; invalidate() }
    init { setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) tap(e.x); true } }
    private fun tap(x: Float) {
        val n = bars.size; if (n == 0) return
        val w = (width - gap * d * (n - 1)) / n
        val i = (x / (w + gap * d)).toInt().coerceIn(0, n - 1)
        active = if (active == i) -1 else i; removeCallbacks(hide); if (active >= 0) postDelayed(hide, 2000); invalidate()
    }
    private fun ext(b: Bar) = if (b.future) b.forecast ?: 0.0 else if (b.current) maxOf(b.value, b.forecast ?: 0.0) else b.value
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((maxH + 2) * d).toInt())
    override fun onDraw(c: Canvas) {
        val n = bars.size; if (n == 0) return
        val bottom = height.toFloat()
        val g = gap * d; val w = (width - g * (n - 1)) / n
        val mx = maxOf(0.001, bars.maxOf { ext(it) })
        average?.let { a -> p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = M3.tint(C.TEXT, 28f); p.pathEffect = DashPathEffect(floatArrayOf(4 * d, 3 * d), 0f)
            val y = bottom - (a / mx * maxH * d).toFloat(); c.drawLine(0f, y, width.toFloat(), y, p); p.pathEffect = null }
        bars.forEachIndexed { i, b ->
            val x = i * (w + g)
            val h = (minH + (maxH - minH) * (b.value / mx)).toFloat() * d
            if (!b.future) { p.style = Paint.Style.FILL; p.color = if (b.current) current else fill
                r.set(x, bottom - h, x + w, bottom); val rr = minOf(radius * d, w / 2, h / 2); c.drawRoundRect(r, rr, rr, p) }
            val rem = if (b.forecast != null) maxOf(0.0, b.forecast - b.value) else 0.0
            if (rem > 0) { val rh = maxOf(minH * d, (maxH * d * rem / mx).toFloat()); val top = if (b.future) bottom else bottom - h - 2 * d
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = outline; p.pathEffect = DashPathEffect(floatArrayOf(3 * d, 2 * d), 0f)
                r.set(x + 0.75f * d, top - rh + 0.75f * d, x + w - 0.75f * d, top - 0.75f * d); val rr = minOf(outlineRadius * d, w / 2); c.drawRoundRect(r, rr, rr, p); p.pathEffect = null }
        }
        if (active in bars.indices) {
            val b = bars[active]; val v = if (b.future) b.forecast ?: 0.0 else b.value
            val t = fmt(v); p.style = Paint.Style.FILL; p.textSize = 11 * d; p.typeface = Theme.typeface(600)
            val tw = p.measureText(t) + 16 * d; val cx = active * (w + g) + w / 2
            val left = (cx - tw / 2).coerceIn(0f, width - tw)
            val top = maxOf(0f, bottom - (minH + (maxH - minH) * (ext(b) / mx)).toFloat() * d - 26 * d)
            p.color = C.TEXT; r.set(left, top, left + tw, top + 20 * d); c.drawRoundRect(r, 8 * d, 8 * d, p)
            p.color = M3.surface; p.textAlign = Paint.Align.CENTER; c.drawText(t, left + tw / 2, top + 14 * d, p); p.textAlign = Paint.Align.LEFT
        }
    }
}

/**
 * m3-energy-card (src/m3-energy-card.ts): Balken je Tag/Stunde/Monat (mode consumption) oder Solar-Tagesverlauf mit Prognose
 * (mode solar). Kopf mit aktuellem Wert 22/700 + Einheit 11, Vergleichs-Chips 28 (Monat/Solar), Wertezeile 10, Balken 90 (Monat 110,
 * Lücke 6/5, R9/8), Beschriftung 10, Legende bei Prognose.
 */
object M3EnergyCard : CardType {
    override val types = setOf("custom:m3-energy-card")
    override val specs = mapOf("custom:m3-energy-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "bar_tint_color", "card_background", "card_version", "comparison_better_color", "comparison_tint_opacity", "comparison_worse_color", "corners", "days", "detail_mode", "detail_options", "entity", "forecast_entity", "full_day", "glass_background", "higher_is_better", "hours", "icon", "mode", "months", "name", "notify_automation_id", "notify_enabled", "notify_entity", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "period", "radius", "secondary_text_color", "show_average", "show_comparison", "show_legend", "show_projection", "show_values", "source", "statistic_type", "subtitle", "text_color", "unit", "y_axis"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)
    private const val H = 3_600_000L

    private fun kwhOf(st: EntityState?): Double {
        val v = st?.state?.toDoubleOrNull() ?: return 0.0
        return when (M3.unit(st).lowercase()) { "wh" -> v / 1000; "mwh" -> v * 1000; else -> v }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val mode = card.optString("mode", "consumption")
        val solar = mode == "solar"
        val fromDash = solar && card.optString("source", "energy") == "energy"
        val ent = M3.str(card, "entity")
        if (!fromDash && ent == null) return null
        val period = if (solar) "solar" else card.optString("period", "day")
        val type = card.optString("statistic_type").ifEmpty { if (solar || period == "month") "change" else "state" }
        val accent = M3.color(card.opt("accent_color")) ?: M3.OK
        val wellPct = card.optDouble("accent_opacity", 18.0).toFloat()
        val better = M3.color(card.opt("comparison_better_color")) ?: M3.OK
        val worse = M3.color(card.opt("comparison_worse_color")) ?: M3.HEAT
        val f = M3Frame(p, card)
        val header = M3Header(ctx)
        val curN = M3.text(ctx, 22f, 700, M3.ink(accent, M3.surface, 3.0)).apply { gravity = Gravity.END; includeFontPadding = false }
        val curU = M3.text(ctx, 11f, 400).apply { alpha = 0.65f; gravity = Gravity.END }
        header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; addView(curN); addView(curU) })
        ent?.let { e -> header.setOnClickListener { M3DetailSheet.open(p, card, e) } }
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val valuesRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val bars = M3Bars(ctx).apply { if (period == "month") { maxH = 110f; minH = 6f; gap = 5f; radius = 8f } }
        val labels = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val legend = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; visibility = View.GONE }
        f.add(header); f.add(chips, LinearLayout.LayoutParams(-1, ctx.dpi(28))); f.add(valuesRow); f.add(bars)
        f.add(labels, LinearLayout.LayoutParams(-1, -2).apply { topMargin = -ctx.dpi(6) }); f.add(legend)

        val nf = { v: Double -> java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 2 }.format(v) }
        var past: List<Double> = emptyList(); var cur = 0.0; var realMonths = 0
        var solarHours: Map<Long, Double> = emptyMap(); var forecast: Map<Long, Double>? = null; var pastDays: List<Double> = emptyList()
        var solarIds: List<String> = listOfNotNull(ent); var noDash = false

        fun chip(text: String, ic: String?, fg: Int, bg: Int) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = M3.rounded(bg, 14f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
            if (ic != null) addView(IconView(ctx, 14, false).apply { set(ic, fg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(5) })
            addView(M3.text(ctx, 12f, 500, fg).apply { this.text = text }) }

        fun render() {
            val st = ent?.let { p.state(it) }
            val unit = M3.str(card, "unit") ?: st?.let { M3.unit(it) }?.ifEmpty { null } ?: "kWh"
            val icon = M3.str(card, "icon") ?: if (solar) "mdi:solar-power-variant" else when (st?.attrs?.optString("device_class")) { "gas" -> "mdi:fire"; "water" -> "mdi:water"; else -> "mdi:lightning-bolt" }
            val name = M3.str(card, "name") ?: st?.let { M3.name(JSONObject(), ent!!, it) } ?: if (solar) M3.t(ctx, "energy_solar_default_name") else ent ?: ""
            val sub = M3.str(card, "subtitle") ?: when (period) { "solar" -> M3.t(ctx, "energy_subtitle_solar")
                "hour" -> M3.t(ctx, "energy_subtitle_hours").replace("{hours}", "${card.optInt("hours", 6)}")
                "month" -> M3.t(ctx, "energy_subtitle_months").replace("{months}", "${card.optInt("months", 12)}")
                else -> M3.t(ctx, "energy_subtitle_days").replace("{days}", "${card.optInt("days", 7)}") }
            header.bind(icon, accent, wellPct, name, if (noDash) M3.t(ctx, "gauge_no_energy_dashboard") else sub)
            val list = ArrayList<M3Bars.Bar>(); val lbls = ArrayList<Pair<String, Boolean>>()
            val now = Calendar.getInstance()
            val h24 = !M3.use12h(card, ctx)
            val hf = java.text.SimpleDateFormat(if (h24) "H:mm" else "h:mm a", I18n.locale)
            when (period) {
                "hour" -> { val n = card.optInt("hours", 6).coerceIn(3, 24); val h0 = now.timeInMillis - now.timeInMillis % H
                    for (i in n downTo 1) { list += M3Bars.Bar(past.getOrElse(n - i) { 0.0 }); lbls += hf.format(java.util.Date(h0 - i * H)) to false }
                    list += M3Bars.Bar(cur, current = true); lbls += M3.t(ctx, "energy_hour_now") to true }
                "month" -> { val mf = java.text.SimpleDateFormat("LLL", I18n.locale); val c = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }
                    past.forEachIndexed { i, v -> list += M3Bars.Bar(v); lbls += mf.format((c.clone() as Calendar).apply { add(Calendar.MONTH, -(past.size - i)) }.time).removeSuffix(".") to false }
                    val proj = cur / now.get(Calendar.DAY_OF_MONTH) * now.getActualMaximum(Calendar.DAY_OF_MONTH)
                    list += M3Bars.Bar(cur, current = true, forecast = if (M3.bool(card, "show_projection", true)) proj else null); lbls += mf.format(c.time).removeSuffix(".") to true }
                "solar" -> { val mid = M3Energy.startOfDay(now.timeInMillis); val ch = now.get(Calendar.HOUR_OF_DAY)
                    val e = (0 until 24).map { h -> Triple(h, if (h == ch) cur else solarHours[mid + h * H] ?: 0.0, forecast?.get(mid + h * H)) }
                    var s = 0; var en = 23
                    if (!M3.bool(card, "full_day", false)) { val nz = e.filter { it.second > 0 || (it.third ?: 0.0) > 0 }; if (nz.isNotEmpty()) { s = nz.first().first; en = nz.last().first } else { s = ch; en = ch } }
                    s = minOf(s, ch); en = maxOf(en, ch)
                    val dense = en - s + 1 > 24
                    for (h in s..en) { val (_, a, fc) = e[h]; list += M3Bars.Bar(if (h > ch) 0.0 else a, current = h == ch, future = h > ch, forecast = fc)
                        lbls += (if (h == ch) M3.t(ctx, "energy_hour_now") else if (h % (if (dense) 4 else 3) == 0) hf.format(java.util.Date(mid + h * H)).replace(":00", "") else "") to (h == ch) } }
                else -> { val n = card.optInt("days", 7).coerceIn(3, 14); val df = java.text.SimpleDateFormat("EEE", I18n.locale); val mid = M3Energy.startOfDay(now.timeInMillis)
                    for (i in n downTo 1) { list += M3Bars.Bar(past.getOrElse(n - i) { 0.0 }); lbls += df.format(java.util.Date(mid - i * 86_400_000L + 12 * H)).removeSuffix(".") to false }
                    list += M3Bars.Bar(cur, current = true); lbls += M3.t(ctx, "energy_weekday_today") to true }
            }
            if (period != "solar" && list.size > 12) lbls.forEachIndexed { i, l -> if ((lbls.size - 1 - i) % 2 != 0) lbls[i] = "" to l.second }
            val curVal = if (solar) list.filter { !it.future }.sumOf { it.value } else cur
            val hasFc = solar && (forecast?.isNotEmpty() == true)
            val fcTotal = if (hasFc) list.sumOf { maxOf(it.value, it.forecast ?: 0.0) } else null
            curN.text = nf(curVal)
            curU.text = when { solar -> if (fcTotal != null) M3.t(ctx, "energy_solar_expected").replace("{value}", nf(fcTotal)).replace("{unit}", unit) else "$unit ${M3.t(ctx, "energy_today_suffix")}"
                period == "month" -> "$unit " + M3.t(ctx, "energy_month_suffix").replace("{month}", java.text.SimpleDateFormat("LLLL", I18n.locale).format(now.time))
                period == "hour" -> "$unit ${M3.t(ctx, "energy_hour_suffix")}"; else -> "$unit ${M3.t(ctx, "energy_today_suffix")}" }
            // Chips
            chips.removeAllViews()
            val avg = when (period) { "month" -> if (realMonths > 0) past.sum() / realMonths else null; "solar" -> if (pastDays.isNotEmpty()) pastDays.average() else null; else -> null }
            if (M3.bool(card, "show_comparison", true)) {
                val prevV = if (period == "month") past.lastOrNull() else if (solar) pastDays.lastOrNull() else null
                if (prevV != null && prevV > 0) {
                    val cmp = if (period == "month") (if (M3.bool(card, "show_projection", true)) list.last().forecast ?: cur else cur) else fcTotal ?: curVal
                    val pc = (cmp - prevV) / prevV * 100; val more = pc > 0
                    val good = if (solar || M3.bool(card, "higher_is_better", false)) more else !more
                    val c = if (good) better else worse; val bg = M3.tint(c, card.optDouble("comparison_tint_opacity", 16.0).toFloat())
                    val pm = java.text.SimpleDateFormat("LLL", I18n.locale).format(Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.time)
                    val key = if (solar) (if (more) "energy_solar_chip_more" else "energy_solar_chip_less") else (if (more) "energy_month_chip_more" else "energy_month_chip_less")
                    chips.addView(chip(M3.t(ctx, key).replace("{value}", "${Math.round(Math.abs(pc))}").replace("{month}", pm), if (more) "mdi:arrow-up" else "mdi:arrow-down", M3.ink(c, bg, 4.5), bg), LinearLayout.LayoutParams(-2, -1))
                }
            }
            if (avg != null) chips.addView(chip(M3.t(ctx, "energy_month_chip_average").replace("{value}", nf(avg)).replace("{unit}", unit), null, C.TEXT, M3.tint(C.TEXT, 8f)),
                LinearLayout.LayoutParams(-2, -1).apply { if (chips.childCount > 0) marginStart = ctx.dpi(8) })
            chips.visibility = if (chips.childCount > 0) View.VISIBLE else View.GONE
            // Werte
            val showValues = when (period) { "hour" -> list.size <= 12; "day" -> M3.bool(card, "show_values", false) && list.size <= 12; else -> false }
            valuesRow.removeAllViews()
            if (showValues) list.forEach { b -> valuesRow.addView(M3.text(ctx, 10f, if (b.current) 700 else 400, if (b.current) M3.ink(accent, M3.surface, 4.5) else C.TEXT).apply {
                gravity = Gravity.CENTER; alpha = if (b.current) 1f else 0.55f; text = nf(b.value) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (valuesRow.childCount > 0) marginStart = ctx.dpi(bars.gap.toInt()) }) }
            valuesRow.visibility = if (showValues) View.VISIBLE else View.GONE
            bars.fill = M3.color(card.opt("bar_tint_color")) ?: M3.tint(accent, if (solar) 30f else 28f)
            bars.current = M3.fill(accent); bars.outline = M3.tint(accent, if (period == "month") 50f else 55f)
            bars.average = if (period == "month" && M3.bool(card, "show_average", true)) avg else null
            bars.fmt = { "${nf(it)} $unit" }
            bars.bars = list
            labels.removeAllViews()
            lbls.forEach { (t, c) -> labels.addView(M3.text(ctx, 10f, if (c) 700 else 400).apply { gravity = Gravity.CENTER; alpha = if (c) 1f else 0.6f; text = t; maxLines = 1 },
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (labels.childCount > 0) marginStart = ctx.dpi(bars.gap.toInt()) }) }
            legend.removeAllViews()
            if (hasFc && M3.bool(card, "show_legend", true)) {
                fun item(t: String, fillC: Int?, dash: Boolean) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(3f)
                        if (dash) setStroke(ctx.dpf(1.5f).toInt(), M3.tint(accent, 55f), ctx.dpf(3f), ctx.dpf(2f)) else setColor(fillC!!) } }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
                    addView(M3.text(ctx, 11f, 400).apply { alpha = 0.7f; text = t }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
                legend.addView(item(M3.t(ctx, "energy_legend_generated"), accent, false))
                legend.addView(item(M3.t(ctx, "energy_legend_forecast"), null, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(16) })
                legend.visibility = View.VISIBLE
            } else legend.visibility = View.GONE
        }

        fun series(ids: List<String>, start: Long, end: Long, per: String, t: String, cb: (Map<Long, Double>) -> Unit) =
            M3Energy.stats(p, ids, start, end, per, listOf(t)) { r ->
                val out = java.util.TreeMap<Long, Double>()
                if (r != null) for (id in ids) r.optJSONArray(id)?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                    if (o.has(t) && !o.isNull(t)) { val k = M3Energy.rowStart(o); out[k] = (out[k] ?: 0.0) + o.optDouble(t) } } }
                cb(out)
            }
        fun liveOrChange(ids: List<String>, since: Long, cb: (Double) -> Unit) {
            if (type != "change") { cb(ids.sumOf { kwhOf(p.state(it)) }); return }
            series(ids, since, System.currentTimeMillis(), "5minute", "change") { m -> cb(m.values.sum()) }
        }
        fun fetch() {
            val now = System.currentTimeMillis(); val mid = M3Energy.startOfDay(now)
            when (period) {
                "hour" -> { val n = card.optInt("hours", 6).coerceIn(3, 24); val h0 = now - now % H
                    series(listOf(ent!!), h0 - n * H, h0, "hour", type) { m -> past = (n downTo 1).map { m[h0 - it * H] ?: 0.0 }
                        liveOrChange(listOf(ent), h0) { cur = it; render() } } }
                "month" -> { val n = card.optInt("months", 12).coerceIn(3, 24) - 1
                    val m0 = Calendar.getInstance().apply { timeInMillis = mid; set(Calendar.DAY_OF_MONTH, 1) }
                    val ms = (1..n).map { (m0.clone() as Calendar).apply { add(Calendar.MONTH, -it) }.timeInMillis }.reversed()
                    series(listOf(ent!!), ms.first(), m0.timeInMillis, "month", type) { m ->
                        past = ms.map { k -> m.entries.firstOrNull { Math.abs(it.key - k) < 3 * H }?.value ?: 0.0 }; realMonths = ms.count { k -> m.keys.any { Math.abs(it - k) < 3 * H } }
                        series(listOf(ent), m0.timeInMillis, mid, "day", type) { dm ->
                            val mtd = dm.values.sum()
                            liveOrChange(listOf(ent), mid) { cur = mtd + it; render() } } } }
                "solar" -> {
                    fun go(ids: List<String>, fcIds: List<String>) {
                        solarIds = ids
                        series(ids, mid, now, "hour", type) { hm -> solarHours = hm
                            series(ids, mid - 7 * 86_400_000L, mid, "day", type) { dm -> pastDays = (7 downTo 1).map { i -> dm.entries.firstOrNull { Math.abs(it.key - (mid - i * 86_400_000L)) < 3 * H }?.value ?: 0.0 }.dropWhile { it == 0.0 }
                                liveOrChange(ids, now - now % H) { cur = it
                                    fun fin(fc: Map<Long, Double>?) { forecast = fc; render() }
                                    if (fcIds.isNotEmpty()) p.client?.request(JSONObject().put("type", "energy/solar_forecast")) { ok, msg -> f.post {
                                        val res = if (ok) msg.optJSONObject("result") else null
                                        if (res == null) { fin(null); return@post }
                                        val sum = HashMap<Long, Double>()
                                        for (eid in fcIds) res.optJSONObject(eid)?.optJSONObject("wh_hours")?.let { wh -> for (k in wh.keys()) {
                                            val t = WeatherMoreInfo.parseIso(k)?.time ?: continue; val hk = t - t % H; sum[hk] = (sum[hk] ?: 0.0) + wh.optDouble(k) / 1000 } }
                                        fin(sum) } } ?: fin(null)
                                    else fin(M3.str(card, "forecast_entity")?.let { p.state(it)?.attrs?.optJSONObject("wh_hours") }?.let { wh ->
                                        val sum = HashMap<Long, Double>(); for (k in wh.keys()) { val t = WeatherMoreInfo.parseIso(k)?.time ?: continue; val hk = t - t % H; sum[hk] = (sum[hk] ?: 0.0) + wh.optDouble(k) / 1000 }; sum })
                                } } } }
                    if (fromDash) Energy.prefs(p) { prefs ->
                        val srcs = prefs?.let { Energy.sources(it).filter { s -> s.optString("type") == "solar" } } ?: emptyList()
                        noDash = prefs == null
                        val fc = srcs.flatMap { s -> M3.list(s.optJSONArray("config_entry_solar_forecast")).map { it.toString() } }.distinct()
                        go(srcs.mapNotNull { it.optString("stat_energy_from").ifEmpty { null } }, fc)
                    } else go(listOf(ent!!), emptyList())
                }
                else -> { val n = card.optInt("days", 7).coerceIn(3, 14)
                    series(listOf(ent!!), mid - n * 86_400_000L, mid, "day", type) { m -> past = (n downTo 1).map { i -> m.entries.firstOrNull { Math.abs(it.key - (mid - i * 86_400_000L)) < 3 * H }?.value ?: 0.0 }
                        liveOrChange(listOf(ent), mid) { cur = it; render() } } }
            }
        }
        render(); fetch()
        val every = when (period) { "hour" -> 5 * 60_000L; "month" -> 60 * 60_000L; else -> 15 * 60_000L }
        val ticker = object : Runnable { override fun run() { if (f.isAttachedToWindow) fetch(); f.postDelayed(this, every) } }
        f.postDelayed(ticker, every)
        ent?.let { e -> p.bind(e) { if (type != "change") { cur = if (period == "month") cur else kwhOf(p.state(e)); render() } } }
        return f
    }
}
