package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.Calendar

/**
 * m3-cost-card (src/m3-cost-card.ts): Kosten im Zeitraum (Tag/Monat/Jahr). Kopf Symbol 52 + Betrag 32/700 (Gutschrift grün),
 * Chips 30 (Prognose-Vergleich ↑/↓ %, Budget), Tagesbalken 76 hoch (Lücke 3, R5; heute voll, vergangen 30 %, Zukunft gestrichelt
 * mit Tagesschnitt), Fußzeile 10, Zeitraum-Navigation (Pfeile 44×52 R26/10, Mitte 52 R18) und Tarifzeile bei input_number/fixed.
 * Quelle energy_dashboard = Netz-Kostenstatistik (stat_cost), sonst Verbrauch (change) × Preis.
 */
object M3CostCard : CardType {
    override val types = setOf("custom:m3-cost-card")
    override val specs = mapOf("custom:m3-cost-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "base_fee", "budget", "card_background", "card_version", "corners", "currency", "currency_position", "daily_fee", "daily_fee_entity", "detail_mode", "detail_options", "entity", "export_compensation", "glass_background", "icon", "name", "notify_automation_id", "notify_budget_percent", "notify_cost_entity", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "period", "price", "price_entity", "price_quantity_factor", "price_source", "price_unit", "price_unit_label", "radius", "secondary_text_color", "show_comparison", "show_projection", "statistic_type", "subtitle", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)
    private const val DAY = 86_400_000L

    /** periodBounds: Start/Ende (exklusiv) des Zeitraums mit Versatz zurück. */
    private fun bounds(period: String, offset: Int): Pair<Calendar, Calendar> {
        val s = Calendar.getInstance().apply { timeInMillis = M3Energy.startOfDay(System.currentTimeMillis()) }
        when (period) { "day" -> s.add(Calendar.DAY_OF_MONTH, -offset)
            "year" -> { s.set(Calendar.DAY_OF_YEAR, 1); s.add(Calendar.YEAR, -offset) }
            else -> { s.set(Calendar.DAY_OF_MONTH, 1); s.add(Calendar.MONTH, -offset) } }
        val e = (s.clone() as Calendar).apply { when (period) { "day" -> add(Calendar.DAY_OF_MONTH, 1); "year" -> add(Calendar.YEAR, 1); else -> add(Calendar.MONTH, 1) } }
        return s to e
    }
    private fun bucketsTotal(period: String, s: Calendar) = when (period) { "day" -> 1; "year" -> 12; else -> s.getActualMaximum(Calendar.DAY_OF_MONTH) }
    private fun bucketOf(period: String, s: Calendar, dayKey: String): Int {
        val y = dayKey.substring(0, 4).toInt(); val m = dayKey.substring(5, 7).toInt(); val d = dayKey.substring(8, 10).toInt()
        return when (period) { "year" -> if (y == s.get(Calendar.YEAR)) m - 1 else -1
            "day" -> 0
            else -> if (y == s.get(Calendar.YEAR) && m == s.get(Calendar.MONTH) + 1) d - 1 else -1 }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val period = card.optString("period", "month").let { if (it in setOf("day", "month", "year")) it else "month" }
        val cur = card.optString("currency").ifEmpty { "EUR" }
        val src = card.optString("price_source", "energy_dashboard").ifEmpty { "energy_dashboard" }
        val accent = M3.color(card.opt("accent_color")) ?: M3.SOLAR
        val wellPct = card.optDouble("accent_opacity", 18.0).toFloat()
        val sym = try { java.util.Currency.getInstance(cur).getSymbol(I18n.locale) } catch (_: Exception) { cur }
        fun money(v: Double) = M3Energy.currency(v, cur)

        val iconBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f) }
        val icon = IconView(ctx, 26, false).apply { gravity = Gravity.CENTER }
        val label = M3.text(ctx, 12f, 400).apply { alpha = 0.6f }
        val amount = M3.text(ctx, 32f, 700).apply { includeFontPadding = false }
        // export_compensation (2.17, #133): Zeile „Bezug … · Einspeisung −…“ unter dem Betrag
        val breakdown = M3.text(ctx, 12f, 400).apply { alpha = 0.6f; fontFeatureSettings = "tnum"; visibility = View.GONE }
        var importSoFar: Double? = null; var exportSoFar: Double? = null
        val symBefore = card.optString("currency_position") == "before"
        /** daily_fee_entity (2.17, #124): feste Gebühr je Tag aus dem Sensor, sonst daily_fee. */
        fun dailyFee(): Double = M3.str(card, "daily_fee_entity")?.let { p.state(it)?.state?.toDoubleOrNull() }?.takeIf { it.isFinite() } ?: card.optDouble("daily_fee", 0.0)
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(ctx).apply { background = iconBg; addView(icon, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(label); addView(amount); addView(breakdown) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) }) }
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val bars = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val bubble = M3.text(ctx, 11f, 600).apply { setPadding(ctx.dpi(8), ctx.dpi(3), ctx.dpi(8), ctx.dpi(3)); visibility = View.GONE }
        val footL = M3.text(ctx, 10f, 400); val footM = M3.text(ctx, 10f, 400).apply { gravity = Gravity.CENTER }; val footR = M3.text(ctx, 10f, 400).apply { gravity = Gravity.END }
        val foot = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; alpha = 0.4f
            addView(footL, LinearLayout.LayoutParams(0, -2, 1f)); addView(footM, LinearLayout.LayoutParams(-2, -2)); addView(footR, LinearLayout.LayoutParams(0, -2, 1f)) }
        val barBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(bubble, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ctx.dpi(4) })
            addView(bars, LinearLayout.LayoutParams(-1, ctx.dpi(76))); addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) }
        fun stepBtn(ic: String, left: Boolean) = FrameLayout(ctx).apply {
            val o = ctx.dpf(26f); val i = ctx.dpf(10f)
            background = GradientDrawable().apply { setColor(M3.tint(C.TEXT, 8f)); cornerRadii = if (left) floatArrayOf(o, o, i, i, i, i, o, o) else floatArrayOf(i, i, o, o, o, o, i, i) }
            addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(ic, C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1)) }
        val prev = stepBtn("mdi:chevron-left", true); val next = stepBtn("mdi:chevron-right", false)
        val navVal = M3.text(ctx, 14f, 600)
        fun infoRow(ic: String, lbl: String, value: android.widget.TextView) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = M3.rounded(M3.tint(C.TEXT, 6f), 18f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(accent, 20f), 11f, ctx)
                addView(IconView(ctx, 17, false).apply { gravity = Gravity.CENTER; set(ic, M3.ink(accent, M3.tint(accent, 20f)), false) }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(M3.text(ctx, 10f, 400).apply { alpha = 0.6f; text = lbl }); addView(value) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) }) }
        val nav = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
            addView(prev, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(52)))
            addView(infoRow("mdi:calendar-month-outline", M3.t(ctx, "cost_nav_period_label"), navVal), LinearLayout.LayoutParams(0, ctx.dpi(52), 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
            addView(next, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(52))) }
        val priceVal = M3.text(ctx, 14f, 600)
        val tariff = infoRow("mdi:tag-outline", M3.t(ctx, "cost_tariff_label"), priceVal).apply {
            if (src == "input_number") setOnClickListener { M3.str(card, "price_entity")?.let { M3DetailSheet.open(p, card, it) } } }
        val empty = M3.text(ctx, 13f, 400, C.TEXT, 4).apply { alpha = 0.7f; text = M3.t(ctx, "cost_no_price_configured") }
        f.add(head); f.add(empty); f.add(chips, LinearLayout.LayoutParams(-1, ctx.dpi(30))); if (period != "day") f.add(barBox); f.add(nav)
        if (src != "energy_dashboard") f.add(tariff, LinearLayout.LayoutParams(-1, ctx.dpi(52)))

        var offset = 0
        var buckets = DoubleArray(0); var total = 0.0; var prevTotal: Double? = null; var noPrice = false; var loaded = false
        var activeBar = -1
        fun chip(text: String, ic: String?, fg: Int, bg: Int) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            if (ic != null) addView(IconView(ctx, 15, false).apply { set(ic, fg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(4) })
            addView(M3.text(ctx, 13f, 600, fg).apply { this.text = text }) }

        fun render() {
            val (s, e) = bounds(period, offset)
            val now = System.currentTimeMillis()
            val complete = e.timeInMillis <= now
            val tot = bucketsTotal(period, s)
            val elapsed = if (complete) tot else when (period) { "day" -> 1; "year" -> Calendar.getInstance().get(Calendar.MONTH) + 1; else -> Calendar.getInstance().get(Calendar.DAY_OF_MONTH) }
            val credit = total < 0
            val col = if (credit) M3.OK else accent
            iconBg.setColor(M3.tint(col, wellPct)); icon.set(M3.str(card, "icon") ?: "mdi:cash-multiple", M3.ink(col, M3.tint(col, wellPct), 3.0), false)
            empty.visibility = if (noPrice) View.VISIBLE else View.GONE
            amount.visibility = if (noPrice) View.GONE else View.VISIBLE
            chips.visibility = View.GONE; barBox.visibility = if (noPrice || period == "day") View.GONE else View.VISIBLE
            nav.visibility = if (noPrice) View.GONE else View.VISIBLE; tariff.visibility = nav.visibility
            if (noPrice) { label.text = M3.str(card, "name") ?: M3.t(ctx, "cost_default_name"); return }
            val yr = if (s.get(Calendar.YEAR) != Calendar.getInstance().get(Calendar.YEAR)) " ${s.get(Calendar.YEAR)}" else ""
            val monthName = java.text.SimpleDateFormat("LLLL", I18n.locale).format(s.time)
            label.text = M3.str(card, "subtitle") ?: if (credit) M3.t(ctx, "cost_credit_label") else when (period) {
                "day" -> if (complete) M3.t(ctx, "cost_subtitle_day_date").replace("{date}", java.text.SimpleDateFormat("d. MMMM", I18n.locale).format(s.time)) else M3.t(ctx, "cost_subtitle_day")
                "year" -> M3.t(ctx, "cost_subtitle_year").replace("{year}", "${s.get(Calendar.YEAR)}")
                else -> M3.t(ctx, "cost_subtitle_month").replace("{month}", monthName + yr) }
            val txt = if (loaded) money(Math.abs(total)).replace(sym, "").trim() else "–"
            amount.text = android.text.SpannableStringBuilder(txt).apply { if (loaded) {
                if (symBefore) { insert(0, sym); setSpan(android.text.style.AbsoluteSizeSpan(16, true), 0, sym.length, 0) }
                else { val i = length; append(sym); setSpan(android.text.style.AbsoluteSizeSpan(16, true), i, length, 0) } } }
            val imp = importSoFar; val exp = exportSoFar
            breakdown.visibility = if (loaded && imp != null && exp != null) View.VISIBLE else View.GONE
            if (imp != null && exp != null) breakdown.text = M3.t(ctx, "cost_export_breakdown").replace("{import}", money(imp)).replace("{export}", money(exp))
            amount.setTextColor(if (credit) M3.OK else C.TEXT)
            // Chips
            chips.removeAllViews()
            val showProj = M3.bool(card, "show_projection", true) && !complete
            val proj = if (showProj && elapsed > 1) total / elapsed * tot else null
            if (showProj && elapsed <= 1) chips.addView(chip(M3.t(ctx, "cost_forecast_hint"), null, C.TEXT, M3.tint(C.TEXT, 8f)))
            else if (M3.bool(card, "show_comparison", true) && proj != null && (prevTotal ?: 0.0) != 0.0) {
                val pc = (proj - prevTotal!!) / Math.abs(prevTotal!!) * 100; val more = pc > 0; val c = if (more) M3.HEAT else M3.OK
                chips.addView(chip(M3.t(ctx, if (more) "cost_chip_more" else "cost_chip_less").replace("{value}", "${Math.round(Math.abs(pc))}"),
                    if (more) "mdi:arrow-up" else "mdi:arrow-down", M3.ink(c, M3.tint(c, 16f), 4.5), M3.tint(c, 16f)))
            }
            if (card.has("budget") && card.optDouble("budget") > 0) {
                val pc = Math.round((proj ?: total) / card.optDouble("budget") * 100); val c = if (pc > 100) M3.HEAT else M3.OK
                chips.addView(chip(M3.t(ctx, "cost_budget_percent").replace("{value}", "$pc"), null, M3.ink(c, M3.tint(c, 16f), 4.5), M3.tint(c, 16f)),
                    LinearLayout.LayoutParams(-2, -1).apply { if (chips.childCount > 0) marginStart = ctx.dpi(8) })
            }
            for (i in 0 until chips.childCount) chips.getChildAt(i).layoutParams = (chips.getChildAt(i).layoutParams as LinearLayout.LayoutParams).apply { height = -1 }
            chips.visibility = if (chips.childCount > 0) View.VISIBLE else View.GONE
            // Balken
            if (period != "day") {
                val avg = if (elapsed > 0) total / elapsed else 0.0
                val mx = maxOf(buckets.maxOfOrNull { Math.abs(it) } ?: 0.0, avg, 0.01)
                bars.removeAllViews()
                for (i in 0 until tot) {
                    val fut = i >= elapsed; val cur0 = i == elapsed - 1
                    val v = if (fut) avg else buckets.getOrElse(i) { 0.0 }
                    val h = Math.max(ctx.dpi(5), (Math.min(1.0, Math.abs(v) / mx) * ctx.dpi(76)).toInt())
                    val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(5f)
                        if (fut) { setColor(0); setStroke(Math.max(1, ctx.dpf(1.5f).toInt()), M3.tint(accent, 55f), ctx.dpf(3f), ctx.dpf(2f)) }
                        else setColor(if (v < 0) M3.tint(M3.OK, 55f) else if (cur0) M3.fill(accent) else M3.tint(accent, 30f)) }
                    val col0 = FrameLayout(ctx)
                    col0.addView(View(ctx).apply { background = bg }, FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM))
                    col0.setOnClickListener { activeBar = if (activeBar == i) -1 else i; bubble.visibility = if (activeBar >= 0) View.VISIBLE else View.GONE
                        bubble.text = if (symBefore) sym + money(v).replace(sym, "").trim() else money(v) }
                    bars.addView(col0, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = ctx.dpi(3) })
                }
                bubble.background = M3.rounded(M3.tint(accent, 30f), 8f, ctx)
                val df = java.text.SimpleDateFormat("d. MMM", I18n.locale)
                footL.text = if (period == "year") "${s.get(Calendar.YEAR)}" else df.format(s.time)
                footR.text = if (period == "year") "${s.get(Calendar.YEAR)}" else df.format(java.util.Date(e.timeInMillis - DAY))
                footM.text = M3.t(ctx, "cost_avg_per_day").replace("{value}", money(avg))
            }
            navVal.text = when (period) { "day" -> java.text.SimpleDateFormat("d. MMMM yyyy", I18n.locale).format(s.time); "year" -> "${s.get(Calendar.YEAR)}"
                else -> java.text.SimpleDateFormat("LLLL yyyy", I18n.locale).format(s.time) }
            next.alpha = if (offset <= 0) 0.38f else 1f
            if (src != "energy_dashboard") {
                priceVal.text = if (src == "input_number") M3.str(card, "price_entity")?.let { p.state(it) }?.let { st -> st.state.toDoubleOrNull()?.let { M3PowerListCard.nf(it, 3) + " " + M3.unit(st) } } ?: "–"
                    else if (card.has("price")) M3PowerListCard.nf(card.optDouble("price"), 3) + " " + (if (card.optString("price_unit") == "ct_per_kwh") "ct/kWh" else "$sym/kWh") else "–"
            }
        }
        var gen = 0
        fun fetch() {
            val my = ++gen
            val (s, e) = bounds(period, offset); val (ps, pe) = bounds(period, offset + 1)
            val now = System.currentTimeMillis()
            fun apply(cm: Map<String, Double>, pm: Map<String, Double>, factor: Double) {
                if (my != gen) return
                val tot = bucketsTotal(period, s)
                val b = DoubleArray(tot); cm.forEach { (k, v) -> val i = bucketOf(period, s, k); if (i in 0 until tot) b[i] += v * factor }
                buckets = b
                var t = cm.values.sum() * factor
                val complete = e.timeInMillis <= now
                val elapsed = if (complete) tot else when (period) { "day" -> 1; "year" -> Calendar.getInstance().get(Calendar.MONTH) + 1; else -> Calendar.getInstance().get(Calendar.DAY_OF_MONTH) }
                val baseFee = card.optDouble("base_fee", 0.0); val dailyFee = dailyFee()
                if (period == "month" && baseFee > 0) t += baseFee / s.getActualMaximum(Calendar.DAY_OF_MONTH) * elapsed
                fun daysBegun(a: Long, b: Long): Int { var n = 0; var d = a; while (d < b && d <= now) { n++; d += DAY }; return n }
                if (dailyFee > 0) t += dailyFee * daysBegun(s.timeInMillis, if (complete) e.timeInMillis else now)
                var pt = pm.values.sum() * factor
                if (period == "month" && baseFee > 0) pt += baseFee
                if (dailyFee > 0) pt += dailyFee * daysBegun(ps.timeInMillis, pe.timeInMillis)
                total = t; prevTotal = pt; loaded = true; noPrice = false; render()
            }
            if (src == "energy_dashboard") {
                M3Energy.sources(p) { srcs ->
                    if (my != gen) return@sources
                    val ids = srcs?.gridCost.orEmpty()
                    if (ids.isEmpty()) { noPrice = true; render(); return@sources }
                    val comp = if (M3.bool(card, "export_compensation", false)) srcs?.comp.orEmpty() else emptyList()
                    M3Energy.daySeries(p, ids, s.timeInMillis, Math.min(e.timeInMillis, now), "change") { cm ->
                        M3Energy.daySeries(p, ids, ps.timeInMillis, pe.timeInMillis, "change") { pm ->
                            if (comp.isEmpty()) { importSoFar = null; exportSoFar = null; apply(cm ?: emptyMap(), pm ?: emptyMap(), 1.0); return@daySeries }
                            // Einspeisevergütung je Tag abziehen, wie die Netto-Zahl des Energie-Dashboards
                            M3Energy.daySeries(p, comp, s.timeInMillis, Math.min(e.timeInMillis, now), "change") { cc ->
                                M3Energy.daySeries(p, comp, ps.timeInMillis, pe.timeInMillis, "change") { pc ->
                                    fun sub(a: Map<String, Double>, b: Map<String, Double>) = HashMap(a).also { o -> b.forEach { (k, v) -> o[k] = (o[k] ?: 0.0) - v } }
                                    val c0 = cm ?: emptyMap(); val e0 = cc ?: emptyMap()
                                    importSoFar = c0.values.sum(); exportSoFar = e0.values.sum()
                                    apply(sub(c0, e0), sub(pm ?: emptyMap(), pc ?: emptyMap()), 1.0) } } } }
                }
            } else {
                importSoFar = null; exportSoFar = null
                val price = M3Energy.currentPrice(p, JSONObject(card.toString()).put("price_source", src))
                val ent = M3.str(card, "entity")
                if (price == null || ent == null) { noPrice = true; render(); return }
                val type = if (card.optString("statistic_type") == "state") "state" else "change"
                val fac = if (card.optString("price_unit") == "custom") card.optDouble("price_quantity_factor", 1.0) else 1.0
                M3Energy.daySeries(p, listOf(ent), s.timeInMillis, Math.min(e.timeInMillis, now), type) { cm ->
                    M3Energy.daySeries(p, listOf(ent), ps.timeInMillis, pe.timeInMillis, type) { pm -> apply(cm ?: emptyMap(), pm ?: emptyMap(), price * fac) } }
            }
        }
        prev.setOnClickListener { offset++; activeBar = -1; bubble.visibility = View.GONE; loaded = false; render(); fetch() }
        next.setOnClickListener { if (offset > 0) { offset--; activeBar = -1; bubble.visibility = View.GONE; loaded = false; render(); fetch() } }
        render(); fetch()
        val ticker = object : Runnable { override fun run() { if (f.isAttachedToWindow) { fetch(); f.postDelayed(this, 5 * 60_000L) } } }
        f.postDelayed(ticker, 5 * 60_000L)
        M3.str(card, "price_entity")?.let { p.bind(it) { fetch() } }
        M3.str(card, "daily_fee_entity")?.let { p.bind(it) { fetch() } }
        return f
    }
}
