package io.github.chochb.hapanel

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.Calendar

/**
 * m3-energy-usage-card (src/m3-energy-usage-card.ts, shared/energy-usage.ts, energy-period.ts): Datumsauswahl (Pfeile 44 R14,
 * Beschriftung 17/700, Segmente 38 Tag/Woche/Monat), Gesamtverbrauch 40/700 + Autarkie-Pille 34, gestapelte Balken (180, Netz
 * unten, Akku, Solar oben, R8), Tabelle der Quellen (Zeile 46, R6/18) mit Kosten. collection_key koppelt Karten.
 */
object M3EnergyUsageCard : CardType {
    override val types = setOf("custom:m3-energy-usage-card")
    override val specs = mapOf("custom:m3-energy-usage-card" to """{"keys": ["animation", "battery_color", "card_background", "card_version", "collection_key", "corners", "daily_fee", "detail_mode", "detail_options", "export_color", "glass_background", "grid_color", "max_devices", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "period", "periods", "radius", "secondary_text_color", "show_date", "show_devices", "show_graph", "show_self_sufficiency", "show_table", "solar_color", "sources", "split_grid", "text_color", "title", "y_axis"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    class Period(val kind: String, val start: Long, val end: Long)
    fun periodFor(kind: String, anchor: Long): Period {
        val s = Calendar.getInstance().apply { timeInMillis = M3Energy.startOfDay(anchor) }
        when (kind) { "week" -> s.add(Calendar.DAY_OF_MONTH, -((s.get(Calendar.DAY_OF_WEEK) + 5) % 7)); "month" -> s.set(Calendar.DAY_OF_MONTH, 1); "year" -> s.set(Calendar.DAY_OF_YEAR, 1) }
        val e = (s.clone() as Calendar).apply { when (kind) { "day" -> add(Calendar.DAY_OF_MONTH, 1); "week" -> add(Calendar.DAY_OF_MONTH, 7); "month" -> add(Calendar.MONTH, 1); else -> add(Calendar.YEAR, 1) } }
        return Period(kind, s.timeInMillis, e.timeInMillis)
    }
    fun shift(p: Period, dir: Int): Period = periodFor(p.kind, Calendar.getInstance().apply { timeInMillis = p.start
        when (p.kind) { "day" -> add(Calendar.DAY_OF_MONTH, dir); "week" -> add(Calendar.DAY_OF_MONTH, 7 * dir); "month" -> add(Calendar.MONTH, dir); else -> add(Calendar.YEAR, dir) } }.timeInMillis)
    fun unitOf(kind: String) = when (kind) { "day" -> "hour"; "year" -> "month"; else -> "day" }
    fun buckets(p: Period): List<Long> { val out = ArrayList<Long>(); val c = Calendar.getInstance().apply { timeInMillis = p.start }
        while (c.timeInMillis < p.end) { out += c.timeInMillis; when (unitOf(p.kind)) { "hour" -> c.add(Calendar.HOUR_OF_DAY, 1); "day" -> c.add(Calendar.DAY_OF_MONTH, 1); else -> c.add(Calendar.MONTH, 1) } }
        return out }
    private val shared = HashMap<String, Pair<Period, MutableSet<(Period) -> Unit>>>()

    /** Beschriftung eines Zeitraums (energy-period.ts periodLabel): „Heute, 8. Dez.“, „1. – 7. Dez.“, „Dezember 2026“, „2026“. */
    fun label(period: Period, today: String, yesterday: String): String {
        val now = System.currentTimeMillis()
        val today0 = M3Energy.startOfDay(now)
        val dm = java.text.SimpleDateFormat("d. MMM", I18n.locale)
        return when (period.kind) {
            "day" -> when (period.start) { today0 -> today + ", " + dm.format(java.util.Date(period.start))
                today0 - 86_400_000L -> yesterday + ", " + dm.format(java.util.Date(period.start))
                else -> java.text.SimpleDateFormat("EEE, d. MMM", I18n.locale).format(java.util.Date(period.start)) }
            "week" -> { val last = period.end - 86_400_000L; val sm = Calendar.getInstance().apply { timeInMillis = last }.get(Calendar.MONTH) == Calendar.getInstance().apply { timeInMillis = period.start }.get(Calendar.MONTH)
                (if (sm) java.text.SimpleDateFormat("d.", I18n.locale).format(java.util.Date(period.start)) else dm.format(java.util.Date(period.start))) + " – " + dm.format(java.util.Date(last)) }
            "month" -> java.text.SimpleDateFormat("LLLL yyyy", I18n.locale).format(java.util.Date(period.start))
            else -> java.text.SimpleDateFormat("yyyy", I18n.locale).format(java.util.Date(period.start)) }
    }

    /**
     * collection_key (2.16.0, #111, energy-period.ts followEnergyPeriod): Zeitraum einer Datumsauswahl folgen. Hat eine
     * M3-Verbrauchskarte den Schlüssel, deren geteilter Zeitraum; „energy“/„energy_…“ = HAs eigene Datumsauswahl (EnergyData);
     * sonst ein geteilter Zeitraum mit [fallback]. Liefert den aktuellen Zeitraum, [onChange] bei jedem Wechsel (solange [v] hängt).
     */
    fun follow(v: View, key: String, fallback: () -> Period, onChange: (Period) -> Unit): Period {
        if (!shared.containsKey(key) && (key == "energy" || key.startsWith("energy_"))) {
            fun cur() = Period(EnergyData.range, EnergyData.periodStart(), EnergyData.periodEnd())
            EnergyData.onPeriod(v) { onChange(cur()) }
            return cur()
        }
        val e = shared.getOrPut(key) { fallback() to HashSet() }
        val l: (Period) -> Unit = { onChange(it) }
        if (v.isAttachedToWindow) e.second += l
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { shared[key]?.second?.add(l) }
            override fun onViewDetachedFromWindow(x: View) { shared[key]?.second?.remove(l) } })
        return e.first
    }

    class Flows(var gridIn: Double = 0.0, var gridOut: Double = 0.0, var solar: Double = 0.0, var batOut: Double = 0.0, var batIn: Double = 0.0)
    class Usage(val grid: Double, val solar: Double, val battery: Double, val export: Double, val gridIn: Double) { val total get() = grid + solar + battery }
    fun split(f: Flows): Usage {
        var toGrid = Math.max(0.0, f.gridOut); var toBat = Math.max(0.0, f.batIn); var solar = Math.max(0.0, f.solar); var fromGrid = Math.max(0.0, f.gridIn); var fromBat = Math.max(0.0, f.batOut)
        var left = Math.max(0.0, fromGrid + solar + fromBat - toGrid - toBat)
        val usedSolar = Math.min(left, solar); left -= usedSolar; solar -= usedSolar
        val b2g = Math.min(fromBat, toGrid); fromBat -= b2g; toGrid -= b2g
        val s2b = Math.min(solar, toBat); toBat -= s2b; solar -= s2b
        val g2b = Math.min(fromGrid, toBat); fromGrid -= g2b
        val usedBat = Math.min(left, fromBat); left -= usedBat
        val usedGrid = Math.min(left, fromGrid)
        return Usage(usedGrid, usedSolar, usedBat, Math.max(0.0, f.gridOut), Math.max(0.0, f.gridIn))
    }
    fun scale(kwh: Double): Pair<Double, String> { val a = Math.abs(kwh); return if (a > 0 && a < 1) kwh * 1000 to "Wh" else if (a >= 10_000) kwh / 1000 to "MWh" else kwh to "kWh" }
    fun energy(kwh: Double?): String { if (kwh == null || kwh.isNaN()) return "–"; val (v, u) = scale(kwh)
        return java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (u == "Wh") 0 else 1 }.format(v) + " " + u }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val periods = M3.list(card.optJSONArray("periods")).map { it.toString() }.ifEmpty { listOf("day", "week", "month") }
        val key = M3.str(card, "collection_key")
        val cur = card.optString("currency").ifEmpty { Registry.currency ?: "EUR" }
        fun mixW(c: Int, pct: Float) = M3.mix(Color.WHITE, c, pct)
        val cGrid = M3.color(card.opt("grid_color")) ?: mixW(M3.GRID, 0.6f); val cSolar = M3.color(card.opt("solar_color")) ?: mixW(M3.SOLAR, 0.65f)
        val cBat = M3.color(card.opt("battery_color")) ?: mixW(M3.OK, 0.75f); val cExp = M3.color(card.opt("export_color")) ?: M3.OFF
        var period = key?.let { shared[it]?.first } ?: periodFor(card.optString("period", "day").let { if (it in setOf("day", "week", "month", "year")) it else "day" }, System.currentTimeMillis())

        M3.str(card, "title")?.let { f.add(M3.text(ctx, 16f, 700).apply { text = it }) }
        fun navBtn(ic: String) = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = ctx.dpf(14f); setStroke(ctx.dpi(1), M3.tint(C.TEXT, 18f)) }
            addView(IconView(ctx, 24, false).apply { gravity = Gravity.CENTER; set(ic, C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1)) }
        val prev = navBtn("mdi:chevron-left"); val next = navBtn("mdi:chevron-right")
        val dateLbl = M3.text(ctx, 17f, 700).apply { gravity = Gravity.CENTER }
        val dateRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(prev, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44))); addView(dateLbl, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
            addView(next, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44))) }
        val seg = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(3), ctx.dpi(3), ctx.dpi(3), ctx.dpi(3)); background = M3.rounded(M3.tint(C.TEXT, 6f), 22f, ctx) }
        val date = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(dateRow); addView(seg, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(10) }) }
        if (M3.bool(card, "show_date", true)) f.add(date)
        val hero = M3.text(ctx, 40f, 700).apply { includeFontPadding = false }
        val selfTxt = M3.text(ctx, 14f, 700, M3.ink(M3.OK, M3.tint(M3.OK, 20f), 4.5))
        val self = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(M3.tint(M3.OK, 20f), 17f, ctx); setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
            addView(IconView(ctx, 16, false).apply { set("mdi:leaf", M3.ink(M3.OK, M3.tint(M3.OK, 20f), 4.5), false) }); addView(selfTxt, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
        val heroRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(hero, LinearLayout.LayoutParams(0, -2, 1f)); addView(self, LinearLayout.LayoutParams(-2, ctx.dpi(34))) }
        val empty = M3.text(ctx, 13f, 400).apply { alpha = 0.6f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)) }
        val bars = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val axis = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val tip = M3.text(ctx, 12f, 400, Color.parseColor("#313033"), 6).apply { background = M3.rounded(Color.parseColor("#E6E1E5"), 14f, ctx); setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(10), ctx.dpi(8)); visibility = View.GONE }
        val graph = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dpi(18), 0, 0); addView(tip, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ctx.dpi(6) })
            addView(bars, LinearLayout.LayoutParams(-1, ctx.dpi(180))); addView(axis, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) }) }
        val table = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val devTable = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val showGraph = M3.bool(card, "show_graph", true); val showTable = M3.bool(card, "show_table", true)
        if (showGraph || showTable) f.add(heroRow)
        f.add(empty); if (showGraph) f.add(graph); if (showTable) { f.add(table); f.add(devTable) }

        var src: M3Energy.Src? = null; var noDash = false
        var data: Triple<List<Flows>, Pair<Double?, Double?>, List<Pair<String, Double>>>? = null; var dataKey = ""
        var gridFlowData: List<Triple<String, Double, Double?>> = emptyList()
        fun money(v: Double?) = if (v == null) "–" else M3Energy.currency(v, cur)
        var tipI = -1
        var setP: (Period) -> Unit = {}
        fun render() {
            val now = System.currentTimeMillis()
            dateLbl.text = label(period, M3.t(ctx, "usage_today"), M3.t(ctx, "usage_yesterday"))
            next.alpha = if (shift(period, 1).start > now) 0.35f else 1f
            seg.removeAllViews()
            periods.forEach { k -> val on = k == period.kind
                seg.addView(M3.text(ctx, 14f, 600, C.TEXT).apply { gravity = Gravity.CENTER; text = M3.t(ctx, "usage_$k"); alpha = if (on) 1f else 0.65f
                    background = if (on) M3.rounded(M3.mix(M3.surface, C.PRIMARY, 0.22f), 19f, ctx) else null
                    setOnClickListener { setP(periodFor(k, if (on) period.start else Math.min(now, period.end - 1))) } },
                    LinearLayout.LayoutParams(0, -1, 1f).apply { if (seg.childCount > 0) marginStart = ctx.dpi(4) }) }
            if (noDash) { empty.text = M3.t(ctx, "usage_no_dashboard"); empty.visibility = View.VISIBLE; heroRow.visibility = View.GONE; graph.visibility = View.GONE; table.visibility = View.GONE; return }
            val d = data
            val us = d?.first?.map { split(it) } ?: emptyList()
            val tot = if (d == null) null else Usage(us.sumOf { it.grid }, us.sumOf { it.solar }, us.sumOf { it.battery }, us.sumOf { it.export }, us.sumOf { it.gridIn })
            val own = (src?.solar?.isNotEmpty() == true) || (src?.batteryFrom?.isNotEmpty() == true)
            val selfP = if (tot != null && tot.total > 0 && own && M3.bool(card, "show_self_sufficiency", true)) Math.round((1 - Math.min(1.0, tot.gridIn / tot.total)) * 100) else null
            hero.text = if (tot == null) "–" else scale(tot.total).let { (v, u) -> android.text.SpannableStringBuilder(java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (u == "Wh") 0 else 1 }.format(v)).apply {
                val s0 = length; append(" $u"); setSpan(android.text.style.AbsoluteSizeSpan(18, true), s0, length, 0); setSpan(android.text.style.ForegroundColorSpan(HaUi.alpha(C.TEXT, 0.6f)), s0, length, 0) } }
            self.visibility = if (selfP != null) View.VISIBLE else View.GONE; selfTxt.text = M3.t(ctx, "usage_self").replace("{p}", "$selfP")
            val hasData = us.any { it.total > 0 }
            empty.visibility = if (d != null && showGraph && !hasData) View.VISIBLE else View.GONE; empty.text = M3.t(ctx, "usage_no_data")
            graph.visibility = if (showGraph && hasData) View.VISIBLE else View.GONE
            if (showGraph && hasData) {
                val mx0 = us.maxOf { it.total }
                val mag = Math.pow(10.0, Math.floor(Math.log10(mx0)))
                var best: Pair<Double, Int>? = null
                for (m in doubleArrayOf(0.1, 0.2, 0.25, 0.5, 1.0, 2.0, 2.5, 5.0)) { val st = m * mag; val n = Math.ceil(mx0 / st - 1e-9).toInt(); if (n < 3 || n > 5) continue
                    val top = n * st; val b = best; if (b == null || top < b.first * b.second - 1e-9 || (Math.abs(top - b.first * b.second) < 1e-9 && n < b.second)) best = st to n }
                val mx = best?.let { it.first * it.second } ?: (Math.ceil(mx0 / mag) * mag)
                val starts = buckets(period)
                val gap = ctx.dpi(if (us.size > 20) 3 else 6)
                bars.removeAllViews(); axis.removeAllViews()
                us.forEachIndexed { i, u ->
                    val col = FrameLayout(ctx)
                    val stack = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    listOf(cSolar to u.solar, cBat to u.battery, cGrid to u.grid).forEach { (c, v) -> if (v > 0) stack.addView(View(ctx).apply { background = M3.rounded(c, 8f, ctx); minimumHeight = ctx.dpi(2) },
                        LinearLayout.LayoutParams(-1, 0, (v / u.total).toFloat()).apply { if (stack.childCount > 0) topMargin = ctx.dpi(2) }) }
                    val h = if (u.total > 0) Math.max(ctx.dpi(180) * 3 / 100, (ctx.dpi(180) * u.total / mx).toInt()) else 0
                    col.addView(stack, FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM))
                    col.setOnClickListener { tipI = if (tipI == i) -1 else i; tip.visibility = if (tipI >= 0) View.VISIBLE else View.GONE
                        val head = java.text.SimpleDateFormat(when (period.kind) { "day" -> "HH:mm"; "year" -> "LLLL"; else -> "EEE, d. MMM" }, I18n.locale).format(java.util.Date(starts[i]))
                        tip.text = head + listOf("solar" to u.solar, "battery" to u.battery, "grid" to u.grid).filter { it.second > 0 }.joinToString("") { "\n● ${M3.t(ctx, "usage_${it.first}")}  ${energy(it.second)}" } }
                    bars.addView(col, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = gap })
                    val last = starts.size - 1
                    val lbl = when (period.kind) { "day" -> if (i % 6 == 0) String.format("%02d", Calendar.getInstance().apply { timeInMillis = starts[i] }.get(Calendar.HOUR_OF_DAY)) else ""
                        "week" -> java.text.SimpleDateFormat("EEE", I18n.locale).format(java.util.Date(starts[i])).removeSuffix(".")
                        "month" -> if (i % 7 == 0 || (i == last && last % 7 >= 3)) "${Calendar.getInstance().apply { timeInMillis = starts[i] }.get(Calendar.DAY_OF_MONTH)}" else ""
                        else -> java.text.SimpleDateFormat("LLLLL", I18n.locale).format(java.util.Date(starts[i])) }
                    axis.addView(M3.text(ctx, 11f, 400).apply { alpha = 0.7f; text = lbl; maxLines = 1; ellipsize = null; setHorizontallyScrolling(true) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = gap })
                }
            }
            table.removeAllViews(); devTable.removeAllViews()
            val s = src
            if (showTable && tot != null && s != null) {
                class R(val c: Int?, val ic: String?, val lbl: String, val kwh: String, val money: String, val ent: String?)
                val rows = ArrayList<R>()
                // split_grid (2.17, #132): jeder Netzbezug eigene Zeile, Name des Zählers, Netzfarbe je Zähler heller
                val gf = gridFlowData
                if (M3.bool(card, "split_grid", false) && gf.size > 1) gf.forEachIndexed { i, (gid, kwh, mon) ->
                    rows += R(HaUi.alpha(cGrid, Math.max(35, 100 - i * 25) / 100f), null, p.state(gid)?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: gid, energy(kwh), money(mon), gid) }
                else if (s.gridFrom.isNotEmpty()) rows += R(cGrid, null, M3.t(ctx, "usage_grid"), energy(d!!.first.sumOf { it.gridIn }), money(d.second.first), s.gridFrom[0])
                if (s.solar.isNotEmpty()) rows += R(cSolar, null, M3.t(ctx, "usage_solar"), energy(tot.solar), "–", s.solar[0])
                if (s.batteryFrom.isNotEmpty()) rows += R(cBat, null, M3.t(ctx, "usage_battery"), energy(tot.battery), "–", s.batteryFrom[0])
                if (s.gridTo.isNotEmpty()) rows += R(cExp, null, M3.t(ctx, "usage_export"), energy(tot.export), money(d!!.second.second), s.gridTo[0])
                val fee = card.optDouble("daily_fee", 0.0)
                if (fee > 0) { var n = 0; var x = period.start; while (x < period.end && x <= now) { n++; x += 86_400_000L }
                    if (n > 0) rows += R(null, "mdi:calendar-today-outline", M3.t(ctx, "usage_daily_fee"), if (n == 1) M3.t(ctx, "usage_daily_fee_day") else M3.t(ctx, "usage_daily_fee_days").replace("{n}", "$n"), money(fee * n), null) }
                fun addRows(target: LinearLayout, list: List<R>) = list.forEachIndexed { i, r ->
                    val o = ctx.dpf(18f); val inn = ctx.dpf(6f)
                    val tl = if (i == 0) o else inn; val bl = if (i == list.size - 1) o else inn
                    target.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                        background = GradientDrawable().apply { setColor(M3.tint(C.TEXT, 6f)); cornerRadii = floatArrayOf(tl, tl, tl, tl, bl, bl, bl, bl) }
                        if (r.c != null) addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(r.c) } }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
                        else addView(IconView(ctx, 18, false).apply { set(r.ic, C.TEXT, false); alpha = 0.7f })
                        addView(M3.text(ctx, 15f, 400).apply { text = r.lbl }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                        addView(M3.text(ctx, 15f, 700).apply { text = r.kwh })
                        addView(M3.text(ctx, 14f, 400).apply { alpha = 0.7f; gravity = Gravity.END; text = r.money; minWidth = ctx.dpi(64) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                        r.ent?.let { e -> if (p.state(e) != null) setOnClickListener { M3DetailSheet.open(p, card, e) } }
                    }, LinearLayout.LayoutParams(-1, -2).apply { height = ctx.dpi(46); if (i > 0) topMargin = ctx.dpi(3) })
                }
                addRows(table, rows)
                if (M3.bool(card, "show_devices", false)) addRows(devTable, d!!.third.take(card.optInt("max_devices", 10)).map { (id, k) ->
                    R(null, "mdi:power-plug-outline", s.devices.firstOrNull { it.first == id }?.second ?: p.state(id)?.let { M3.name(JSONObject(), id, it) } ?: id, energy(k), "", id) })
            }
            table.visibility = if (table.childCount > 0) View.VISIBLE else View.GONE
            devTable.visibility = if (devTable.childCount > 0) View.VISIBLE.also { (devTable.layoutParams as? LinearLayout.LayoutParams)?.topMargin = 0 } else View.GONE
        }
        fun fetch() {
            val per = period; val k = "${per.kind}:${per.start}"; dataKey = k
            M3Energy.sources(p) { s ->
                if (dataKey != k) return@sources
                if (s == null) { noDash = true; render(); return@sources }
                src = s; noDash = false
                val unit = unitOf(per.kind); val end = Math.min(per.end, System.currentTimeMillis())
                val ids = (s.gridFrom + s.gridTo + s.solar + s.batteryFrom + s.batteryTo + (if (M3.bool(card, "show_devices", false)) s.devices.map { it.first } else emptyList())).distinct()
                val costIds = (s.gridCost + s.comp).distinct()
                M3Energy.stats(p, ids, per.start, end, unit) { e ->
                    M3Energy.stats(p, costIds, per.start, end, unit) { c ->
                        if (dataKey != k) return@stats
                        val starts = buckets(per)
                        val cal = Calendar.getInstance()
                        fun keyOf(t: Long): String { cal.timeInMillis = t; return when (unit) { "hour" -> "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}-${cal.get(Calendar.HOUR_OF_DAY)}"
                            "day" -> "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"; else -> "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.MONTH)}" } }
                        val slots = HashMap<String, Int>(); starts.forEachIndexed { i, t -> slots[keyOf(t)] = i }
                        val b = starts.map { Flows() }
                        fun add(l: List<String>, fn: (Flows, Double) -> Unit) { for (id in l) e?.optJSONArray(id)?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                            if (!o.has("change") || o.isNull("change")) continue; val idx = slots[keyOf(M3Energy.rowStart(o))] ?: continue; fn(b[idx], Math.max(0.0, o.optDouble("change"))) } } }
                        add(s.gridFrom) { f0, v -> f0.gridIn += v }; add(s.gridTo) { f0, v -> f0.gridOut += v }; add(s.solar) { f0, v -> f0.solar += v }
                        add(s.batteryFrom) { f0, v -> f0.batOut += v }; add(s.batteryTo) { f0, v -> f0.batIn += v }
                        fun sumIds(l: List<String>) = if (l.isEmpty() || c == null) null else l.sumOf { M3Energy.sumOf(c.optJSONArray(it)) }
                        val devs = if (M3.bool(card, "show_devices", false)) s.devices.map { (id, _) -> var t = 0.0
                            e?.optJSONArray(id)?.let { a -> for (i in 0 until a.length()) t += Math.max(0.0, a.optJSONObject(i)?.optDouble("change", 0.0) ?: 0.0) }; id to t }.filter { it.second > 0 }.sortedByDescending { it.second } else emptyList()
                        gridFlowData = s.gridFlows.map { (fid, cid) -> var t = 0.0
                            e?.optJSONArray(fid)?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; if (o.has("change") && !o.isNull("change")) t += Math.max(0.0, o.optDouble("change")) } }
                            Triple(fid, t, cid?.let { sumIds(listOf(it)) }) }
                        data = Triple(b, sumIds(s.gridCost) to sumIds(s.comp), devs)
                        render()
                    }
                }
            }
        }
        val listener: (Period) -> Unit = { np -> period = np; tipI = -1; render(); fetch() }
        setP = { np -> if (key != null) { val e = shared.getOrPut(key) { np to HashSet() }; shared[key] = np to e.second; e.second.forEach { it(np) } } else listener(np) }
        prev.setOnClickListener { setP(shift(period, -1)) }
        next.setOnClickListener { val n = shift(period, 1); if (n.start <= System.currentTimeMillis()) setP(n) }
        if (key != null) { val e = shared.getOrPut(key) { period to HashSet() }; e.second += listener
            f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener { override fun onViewAttachedToWindow(v: View) { e.second += listener }
                override fun onViewDetachedFromWindow(v: View) { e.second -= listener } }) }
        render(); fetch()
        val ticker = object : Runnable { override fun run() { if (f.isAttachedToWindow) fetch(); f.postDelayed(this, 5 * 60_000L) } }
        f.postDelayed(ticker, 5 * 60_000L)
        return f
    }
}
