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
 * m3-tariff-card (src/m3-tariff-card.ts, shared/tariff.ts): Verbrauch/Kosten über mehrere Tarife. Kopf 44/16 + Gesamtkosten
 * 34/700, aktiver Tarif (Zeile R18, Ersparnis-Pille 30), Anteilsbalken 12, Kachel je Tarif (min 140, R18, Kosten 22/700),
 * Verlauf als gestapelte Tagesbalken (150 hoch, teuerster Tarif oben). Tarif-Töne aus einem Farbton, teurer = heller.
 */
object M3TariffCard : CardType {
    override val types = setOf("custom:m3-tariff-card")
    override val specs = mapOf("custom:m3-tariff-card" to """{"keys": ["accent_color", "active_tariff", "active_until", "animation", "card_background", "card_version", "collection_key", "corners", "currency", "detail_mode", "detail_options", "glass_background", "history_days", "icon", "notify_advance", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_tariffs", "notify_time", "notify_title", "notify_weekday", "period", "radius", "schedule", "secondary_text_color", "show_history", "tariffs", "text_color", "title"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)
    private const val DAY = 86_400_000L

    private fun norm(s: String?) = (s ?: "").trim().lowercase().replace(Regex("[\\s_-]+"), "")
    fun tariffFromState(state: String?, ts: List<JSONObject>): Int {
        val s = norm(state); if (s.isEmpty() || s == "unknown" || s == "unavailable") return -1
        var i = ts.indexOfFirst { norm(it.optString("name")) == s || (it.optString("short").isNotEmpty() && norm(it.optString("short")) == s) }
        if (i >= 0) return i
        i = ts.indexOfFirst { val n = norm(it.optString("name")); n.isNotEmpty() && (n.contains(s) || s.contains(n)) }
        if (i >= 0) return i
        val n = s.toIntOrNull(); return if (n != null && n in 1..ts.size) n - 1 else -1
    }
    private fun minutes(s: String) = s.split(":").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }
    fun fromSchedule(sched: List<JSONObject>, ts: List<JSONObject>, now: Calendar): Pair<Int, Long?> {
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE); val day = now.get(Calendar.DAY_OF_WEEK) - 1
        for (e in sched) {
            val from = minutes(e.optString("from")); val to = minutes(e.optString("to")); val wraps = to <= from
            val today = minute >= from && (wraps || minute < to); val yest = wraps && minute < to
            if (!(today || yest)) continue
            val sd = if (today) day else (day + 6) % 7
            val days = M3.list(e.optJSONArray("days")).mapNotNull { (it as? Number)?.toInt() }
            if (days.isNotEmpty() && sd !in days) continue
            val idx = tariffFromState(e.optString("tariff"), ts); if (idx < 0) continue
            val until = (now.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, to / 60); set(Calendar.MINUTE, to % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            if (until.timeInMillis <= now.timeInMillis) until.add(Calendar.DAY_OF_MONTH, 1)
            return idx to until.timeInMillis
        }
        return -1 to null
    }
    fun shares(v: List<Double>): List<Int> {
        val tot = v.sum(); if (tot <= 0) return v.map { 0 }
        val raw = v.map { it / tot * 100 }; val fl = raw.map { Math.floor(it).toInt() }.toMutableList()
        var rest = 100 - fl.sum()
        for (i in raw.indices.sortedByDescending { raw[it] - Math.floor(raw[it]) }) { if (rest <= 0) break; fl[i]++; rest-- }
        return fl
    }
    fun tones(base: Int, prices: List<Double?>): List<Int> {
        val n = prices.size; val out = IntArray(n)
        prices.mapIndexed { i, p -> i to (p ?: Double.NEGATIVE_INFINITY) }.sortedWith(compareByDescending<Pair<Int, Double>> { it.second }.thenBy { it.first })
            .forEachIndexed { rank, (i, _) -> val t = if (n == 1) 0.5 else rank.toDouble() / (n - 1)
                out[i] = if (t <= 0.5) M3.mix(Color.WHITE, base, ((45 + t * 2 * 55) / 100).toFloat()) else M3.mix(Color.BLACK, base, ((100 - (t - 0.5) * 2 * 30) / 100).toFloat()) }
        return out.toList()
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val ts = M3.objs(card.optJSONArray("tariffs")); if (ts.isEmpty()) return null
        val f = M3Frame(p, card)
        val base = M3.color(card.opt("accent_color")) ?: M3.HOME
        val period = card.optString("period", "day")
        val histN = card.optInt("history_days", 7).coerceIn(1, 31)
        val cur = card.optString("currency").ifEmpty { Registry.currency ?: "EUR" }
        val sched = M3.objs(card.optJSONArray("schedule"))
        val activeEnt = M3.str(card, "active_tariff")
        fun price(t: JSONObject): Double? = when (val v = t.opt("price")) { is Number -> v.toDouble(); is String -> p.state(v)?.state?.toDoubleOrNull(); else -> null }
        fun avail(t: JSONObject) = M3.str(t, "energy")?.let { p.state(it) }?.state?.let { it != "unavailable" && it != "unknown" } ?: false
        fun money(v: Double?) = if (v == null || v.isNaN()) "–" else M3Energy.currency(v, cur)
        fun kwh(v: Double?) = if (v == null || v.isNaN()) "–" else java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = 1; maximumFractionDigits = 1 }.format(v) + " kWh"
        val sym = try { java.util.Currency.getInstance(cur).getSymbol(I18n.locale) } catch (_: Exception) { cur }

        val header = M3Header(ctx, 44, 16f, 24)
        val hero = M3.text(ctx, 34f, 700).apply { includeFontPadding = false }
        header.right.addView(hero)
        f.add(header)
        val actBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f) }
        val actIcon = IconView(ctx, 24, false)
        val actName = M3.text(ctx, 15f, 700); val actSub = M3.text(ctx, 13f, 400).apply { alpha = 0.7f }
        val pill = M3.text(ctx, 14f, 700).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0) }
        val active = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = actBg
            setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(12), ctx.dpi(10))
            addView(actIcon, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(actName); addView(actSub) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
            addView(pill, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            setOnClickListener { activeEnt?.let { M3DetailSheet.open(p, card, it) } } }
        val split = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val tiles = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(140), 0)
        val histTitle = M3.text(ctx, 13f, 400).apply { alpha = 0.7f; setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), 0) }
        val bars = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val labels = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val tip = M3.text(ctx, 12f, 400, Color.parseColor("#313033"), 8).apply { background = M3.rounded(Color.parseColor("#E6E1E5"), 14f, ctx); setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(10), ctx.dpi(8)); visibility = View.GONE }
        if (activeEnt != null || sched.isNotEmpty()) f.add(active)
        f.add(split, LinearLayout.LayoutParams(-1, ctx.dpi(12))); f.add(tiles)
        val hist = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(histTitle); addView(tip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
            addView(bars, LinearLayout.LayoutParams(-1, ctx.dpi(150)).apply { topMargin = ctx.dpi(8) }); addView(labels, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) }
        if (M3.bool(card, "show_history", true)) f.add(hist)

        // Tag → je Tarif (kWh, Kosten)
        var days: Map<String, List<Pair<Double?, Double?>>>? = null
        // collection_key (2.16.0, #111): Zeitraum einer Datumsauswahl; Verlauf dann je Stunde/Tag/Monat dieses Zeitraums
        val key = M3.str(card, "collection_key")
        var linked: M3EnergyUsageCard.Period? = null
        var buckets: Pair<List<Long>, List<List<Pair<Double?, Double?>>>>? = null
        var tipDay = -1
        class Col(val label: String, val name: String, val cells: List<Pair<Double?, Double?>>, val current: Boolean)
        fun bucketLabel(kind: String, t: Long, i: Int, last: Int): String {
            val c = Calendar.getInstance().apply { timeInMillis = t }
            return when (kind) {
                "day" -> if (i % 6 == 0) "%02d".format(c.get(Calendar.HOUR_OF_DAY)) else ""
                "week" -> java.text.SimpleDateFormat("EEE", I18n.locale).format(java.util.Date(t))
                "month" -> if (i % 7 == 0 || (i == last && last % 7 >= 3)) "${c.get(Calendar.DAY_OF_MONTH)}" else ""
                else -> java.text.SimpleDateFormat("LLLLL", I18n.locale).format(java.util.Date(t))
            }
        }
        fun render() {
            val now = Calendar.getInstance()
            val prices = ts.map { price(it) }
            val strong = ts.mapIndexed { i, t -> M3.color(t.opt("color")) ?: tones(base, prices)[i] }
            val muted = strong.map { M3.mix(M3.surface, it, 0.45f) }
            val from = M3Energy.dayKey(when (period) { "week" -> M3Energy.startOfDay(now.timeInMillis).let { val c = Calendar.getInstance().apply { timeInMillis = it }; it - ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) * DAY }
                "month" -> Calendar.getInstance().apply { timeInMillis = M3Energy.startOfDay(now.timeInMillis); set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis; else -> M3Energy.startOfDay(now.timeInMillis) })
            val sumK = DoubleArray(ts.size) { Double.NaN }; val sumC = DoubleArray(ts.size) { Double.NaN }
            val bk = buckets?.takeIf { linked != null }
            val periodRows = bk?.second ?: days?.filterKeys { it >= from }?.values?.toList() ?: emptyList()
            periodRows.forEach { cells -> cells.forEachIndexed { i, (kw, co) ->
                kw?.let { sumK[i] = (if (sumK[i].isNaN()) 0.0 else sumK[i]) + it }; co?.let { sumC[i] = (if (sumC[i].isNaN()) 0.0 else sumC[i]) + it } } }
            val loaded = if (linked != null) bk != null else days != null
            val kw = ts.indices.map { if (avail(ts[it]) || !sumK[it].isNaN()) (if (sumK[it].isNaN()) 0.0 else sumK[it]) else 0.0 }
            val sh = shares(kw); val totK = kw.sum()
            val totC = if (sumC.all { it.isNaN() }) null else sumC.filter { !it.isNaN() }.sum()
            // aktiver Tarif
            var idx = -1; var until: Long? = null
            if (activeEnt != null) {
                idx = tariffFromState(p.state(activeEnt)?.state, ts)
                val u = M3.str(card, "active_until")?.let { p.state(it)?.state }?.let { WeatherMoreInfo.parseIso(it)?.time }
                until = u ?: if (sched.isNotEmpty()) fromSchedule(sched, ts, now).let { if (it.first == idx) it.second else null } else null
            } else if (sched.isNotEmpty()) fromSchedule(sched, ts, now).let { idx = it.first; until = it.second }
            val known = prices.filterNotNull()
            val cheapest = if (known.isEmpty()) -1 else prices.indexOf(known.minOrNull())
            val ap = if (idx >= 0) prices[idx] else null
            val save = if (ap != null && known.isNotEmpty() && known.max() > 0 && ap < known.max()) Math.round((known.max() - ap) / known.max() * 100) else null
            val periodLabel = linked?.let { M3EnergyUsageCard.label(it, M3.t(ctx, "tariff_today_short"), M3.t(ctx, "tariff_yesterday")) }
                ?: M3.t(ctx, when (period) { "week" -> "tariff_week"; "month" -> "tariff_month"; else -> "tariff_today" })
            header.bind(M3.str(card, "icon") ?: "mdi:receipt-text-outline", base, 20f, M3.str(card, "title") ?: M3.t(ctx, "tariff_title"),
                "$periodLabel · ${kwh(if (loaded) totK else null)}")
            header.name.textSize = 16f; header.sub.textSize = 13f
            hero.text = if (totC == null) "–" else android.text.SpannableStringBuilder(M3Energy.currency(totC, cur).replace(sym, "").trim()).apply {
                val s = length; append(" $sym"); setSpan(android.text.style.AbsoluteSizeSpan(16, true), s, length, 0) }
            hero.setTextColor(M3.ink(base, M3.surface, 3.0))
            val at = if (idx >= 0) ts[idx] else null
            val ac = if (at != null) strong[idx] else base
            actBg.setColor(M3.tint(ac, 14f))
            actIcon.set(if (at == null) "mdi:help-circle-outline" else M3.str(at, "icon") ?: if (idx == cheapest && ts.size > 1) "mdi:weather-night" else "mdi:white-balance-sunny",
                if (at != null) M3.ink(ac, M3.tint(ac, 14f), 3.0) else C.TEXT, false)
            actName.text = if (at == null) M3.t(ctx, "tariff_no_active") else M3.t(ctx, "tariff_now").replace("{name}", at.optString("name") + (M3.str(at, "short")?.let { " ($it)" } ?: ""))
            actSub.visibility = if (at != null) View.VISIBLE else View.GONE
            val clock = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, I18n.locale)
            actSub.text = (if (ap == null) "–" else java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = 4; maximumFractionDigits = 4 }.format(ap) + " $sym" + M3.t(ctx, "tariff_per_kwh")) +
                (until?.let { " · " + M3.t(ctx, "tariff_until").replace("{t}", clock.format(java.util.Date(it))) } ?: "")
            pill.visibility = if (save != null) View.VISIBLE else View.GONE; pill.text = "−$save %"; pill.background = M3.rounded(M3.tint(base, 24f), 15f, ctx)
            // Split
            split.removeAllViews()
            val segs = ts.indices.filter { kw[it] > 0 }
            if (totK <= 0) split.addView(View(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 10f), 6f, ctx) }, LinearLayout.LayoutParams(0, -1, 1f))
            else segs.forEachIndexed { j, i -> split.addView(View(ctx).apply { background = GradientDrawable().apply { setColor(strong[i])
                    val l = if (j == 0) ctx.dpf(6f) else ctx.dpf(2f); val r = if (j == segs.size - 1) ctx.dpf(6f) else ctx.dpf(2f)
                    cornerRadii = floatArrayOf(l, l, r, r, r, r, l, l) } }, LinearLayout.LayoutParams(0, -1, kw[i].toFloat()).apply { if (j > 0) marginStart = ctx.dpi(3) }) }
            // Kacheln
            tiles.removeAllViews()
            ts.forEachIndexed { i, t ->
                val ok = avail(t)
                tiles.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = M3.rounded(M3.tint(C.TEXT, 6f), 18f, ctx)
                    setPadding(ctx.dpi(14), ctx.dpi(12), ctx.dpi(14), ctx.dpi(12))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(strong[i]) } }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
                        addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = t.optString("name") + (M3.str(t, "short")?.let { " ($it)" } ?: "") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) })
                    addView(M3.text(ctx, 22f, 700).apply { text = if (ok || !sumC[i].isNaN()) money(sumC[i].takeIf { !it.isNaN() }) else "–" }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
                    addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = if (ok || !sumK[i].isNaN()) "${kwh(sumK[i].takeIf { !it.isNaN() })} · ${sh[i]} %" else "–" })
                    setOnClickListener { M3.str(t, "energy")?.let { M3DetailSheet.open(p, card, it) } } })
            }
            // Verlauf
            hist.visibility = if (loaded && M3.bool(card, "show_history", true)) View.VISIBLE else View.GONE
            if (!loaded) return
            val today0 = M3Energy.startOfDay(now.timeInMillis)
            val nowMs = now.timeInMillis
            val lp = linked
            val cols: List<Col> = if (bk != null && lp != null) {
                val unit = M3EnergyUsageCard.unitOf(lp.kind)
                val fmt = java.text.SimpleDateFormat(when (unit) { "hour" -> "HH:mm"; "day" -> "EEE, d. MMM"; else -> "LLLL yyyy" }, I18n.locale)
                histTitle.text = M3EnergyUsageCard.label(lp, M3.t(ctx, "tariff_today_short"), M3.t(ctx, "tariff_yesterday"))
                bk.first.mapIndexed { i, t -> val nx = bk.first.getOrNull(i + 1) ?: lp.end
                    Col(bucketLabel(lp.kind, t, i, bk.first.size - 1), fmt.format(java.util.Date(t)), bk.second[i], t <= nowMs && nowMs < nx) }
            } else {
                val d = days ?: return
                histTitle.text = M3.t(ctx, "tariff_history").replace("{n}", "$histN")
                val wd = java.text.SimpleDateFormat("EEE", I18n.locale)
                (0 until histN).map { di -> val t = today0 - (histN - 1 - di) * DAY + 12 * 3_600_000L; val isToday = di == histN - 1
                    val lbl = if (isToday) M3.t(ctx, "tariff_today_short") else wd.format(java.util.Date(t))
                    Col(lbl, lbl, d[M3Energy.dayKey(t)] ?: emptyList(), isToday) }
            }
            val n = cols.size; val dense = n > 12
            val gap = ctx.dpi(if (dense) 2 else 8)
            val hourly = lp?.kind == "day" && bk != null
            val tot = cols.map { c -> c.cells.sumOf { it.first ?: 0.0 } }
            val mx = Math.max(0.0001, tot.maxOrNull() ?: 0.0)
            val order = ts.indices.sortedWith(compareByDescending<Int> { prices[it] ?: Double.NEGATIVE_INFINITY }.thenBy { it })
            fun kwhD(v: Double?) = if (v == null || v.isNaN()) "–" else java.text.NumberFormat.getNumberInstance(I18n.locale).apply { val dg = if (hourly) 2 else 1; minimumFractionDigits = dg; maximumFractionDigits = dg }.format(v) + " kWh"
            bars.removeAllViews(); labels.removeAllViews()
            cols.forEachIndexed { di, c ->
                val cells = c.cells
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
                val stack = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                var first = true
                for (i in order) { val v = cells.getOrNull(i)?.first ?: 0.0; if (v <= 0 || tot[di] <= 0) continue
                    stack.addView(View(ctx).apply { background = M3.rounded(if (c.current) strong[i] else muted[i], if (dense) 3f else 10f, ctx); minimumHeight = ctx.dpi(if (dense) 2 else 3) },
                        LinearLayout.LayoutParams(-1, 0, (v / tot[di]).toFloat()).apply { if (!first) topMargin = ctx.dpi(if (dense) 1 else 3) }); first = false }
                val h = Math.max(ctx.dpi(4), (ctx.dpi(150) * tot[di] / mx).toInt())
                col.addView(stack, LinearLayout.LayoutParams(-1, h))
                col.setOnClickListener {
                    tipDay = if (tipDay == di) -1 else di
                    tip.visibility = if (tipDay >= 0) View.VISIBLE else View.GONE
                    tip.text = (if (bk != null) c.name + "\n" else "") +
                        ts.indices.joinToString("\n") { i -> "● ${M3.str(ts[i], "short") ?: ts[i].optString("name")}   ${kwhD(cells.getOrNull(i)?.first)}   ${money(cells.getOrNull(i)?.second)}" }
                }
                bars.addView(col, LinearLayout.LayoutParams(0, -1, 1f).apply { if (di > 0) marginStart = gap })
                labels.addView(M3.text(ctx, if (dense) 10f else 12f, if (c.current) 700 else 400).apply { gravity = Gravity.CENTER; if (!c.current) alpha = 0.7f
                    text = c.label.ifEmpty { "\u00a0" }; if (dense) { maxLines = 1; ellipsize = null; setHorizontallyScrolling(false) } },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { if (di > 0) marginStart = gap })
            }
        }
        var lastFetch = 0L
        fun fetchLinked(lp: M3EnergyUsageCard.Period) {
            val unit = M3EnergyUsageCard.unitOf(lp.kind)
            val starts = M3EnergyUsageCard.buckets(lp)
            val end = minOf(lp.end, System.currentTimeMillis())
            val res = arrayOfNulls<Triple<Map<Long, Double>?, Map<Long, Double>?, Map<Long, Double>?>>(ts.size)
            var left = ts.size
            ts.forEachIndexed { i, t ->
                val e = M3.str(t, "energy"); val c = M3.str(t, "cost"); val pr = t.opt("price") as? String
                var parts = 3; var en: Map<Long, Double>? = null; var co: Map<Long, Double>? = null; var pm: Map<Long, Double>? = null
                fun done() { if (--parts > 0) return; res[i] = Triple(en, co, pm); if (--left > 0) return
                    if (linked !== lp) return
                    val cells = starts.map { s0 -> ts.indices.map { j -> val r = res[j]; val kw = r?.first?.get(s0); val cs = r?.second?.get(s0)
                        if (cs != null) kw to cs else { val pp = r?.third?.get(s0) ?: price(ts[j]); kw to (if (kw != null && pp != null) kw * pp else null) } } }
                    buckets = starts to cells; render() }
                if (e != null) M3Energy.bucketSeries(p, listOf(e), lp.start, end, unit, "change") { en = it; done() } else done()
                if (c != null) M3Energy.bucketSeries(p, listOf(c), lp.start, end, unit, "change") { co = it; done() } else done()
                if (pr != null) M3Energy.bucketSeries(p, listOf(pr), lp.start, end, unit, "mean") { pm = it; done() } else done()
            }
        }
        fun fetch() {
            lastFetch = System.currentTimeMillis()
            linked?.let { fetchLinked(it); return }
            val now = System.currentTimeMillis()
            val histStart = M3Energy.startOfDay(now - (histN - 1) * DAY)
            val ps = when (period) { "month" -> Calendar.getInstance().apply { timeInMillis = M3Energy.startOfDay(now); set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
                "week" -> M3Energy.startOfDay(now).let { val c = Calendar.getInstance().apply { timeInMillis = it }; it - ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7) * DAY }; else -> M3Energy.startOfDay(now) }
            val start = Math.min(histStart, ps)
            val res = arrayOfNulls<Triple<Map<String, Double>?, Map<String, Double>?, Map<String, Double>?>>(ts.size)
            var left = ts.size
            ts.forEachIndexed { i, t ->
                val e = M3.str(t, "energy"); val c = M3.str(t, "cost"); val pr = t.opt("price") as? String
                var parts = 3; var en: Map<String, Double>? = null; var co: Map<String, Double>? = null; var pm: Map<String, Double>? = null
                fun done() { if (--parts > 0) return; res[i] = Triple(en, co, pm); if (--left > 0) return
                    val out = LinkedHashMap<String, List<Pair<Double?, Double?>>>()
                    var d = start
                    while (d <= now) { val k = M3Energy.dayKey(d + 12 * 3_600_000L)
                        out[k] = ts.indices.map { j -> val r = res[j]; val kw = r?.first?.get(k); val cs = r?.second?.get(k)
                            if (cs != null) kw to cs else { val pp = r?.third?.get(k) ?: price(ts[j]); kw to (if (kw != null && pp != null) kw * pp else null) } }
                        d += DAY }
                    days = out; render() }
                if (e != null) M3Energy.daySeries(p, listOf(e), start, now, "change") { en = it; done() } else done()
                if (c != null) M3Energy.daySeries(p, listOf(c), start, now, "change") { co = it; done() } else done()
                if (pr != null) M3Energy.daySeries(p, listOf(pr), start, now, "mean") { pm = it; done() } else done()
            }
        }
        if (key != null) linked = M3EnergyUsageCard.follow(f, key, { M3EnergyUsageCard.periodFor(if (period in setOf("week", "month")) period else "day", System.currentTimeMillis()) }) { np ->
            linked = np; buckets = null; tipDay = -1; tip.visibility = View.GONE; render(); fetch() }
        render(); fetch()
        val ids = (listOfNotNull(activeEnt, M3.str(card, "active_until")) + ts.flatMap { listOfNotNull(M3.str(it, "energy"), it.opt("price") as? String, M3.str(it, "cost")) }).distinct()
        ids.forEach { p.bind(it) { if (System.currentTimeMillis() - lastFetch > 5 * 60_000) fetch() else render() } }
        return f
    }
}
