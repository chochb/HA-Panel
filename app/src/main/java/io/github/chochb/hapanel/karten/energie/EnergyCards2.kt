package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * hui-energy-grid-balance-card: Kopf wie Kachel (Symbol mdi:transmission-tower in --state-inactive-color, Titel,
 * Gleichung Bezug − Einspeisung = Saldo in Netzfarben) und Balken 42 hoch (links Einspeisung, rechts Bezug, Füllung 0,3,
 * Saldo deckend, Mittellinie 2 breit, 6 über und unter dem Balken). Offen: Tooltips.
 */
object EnergyGridBalanceCardType : CardType {
    override val types = setOf("energy-grid-balance")
    override val specs = mapOf("energy-grid-balance" to """{"keys": ["title"], "superfluous": ["collection_key"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val colIn = Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt())
        val colOut = Theme.color("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt())
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val (tile, sec) = HomeSummaryCardType.tileShell(ctx, JSONObject(), "mdi:transmission-tower", StateColor.INACTIVE,
            card.optString("title").ifEmpty { null } ?: I18n.s(R.string.txt_grid_energy_balance))
        tile.background = null
        root.addView(tile, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val bar = FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false }
        val halves = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val r = ctx.dpf(Theme.len("var(--ha-border-radius-lg)") ?: 12f)
        fun half(col: Int, left: Boolean): Pair<FrameLayout, Pair<View, View>> {
            val f = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { setStroke(ctx.dpi(1), HaUi.alpha(col, 0.3f))
                    cornerRadii = if (left) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f) }
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) {
                    val path = android.graphics.Path().apply { addRoundRect(android.graphics.RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()),
                        if (left) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f), android.graphics.Path.Direction.CW) }
                    @Suppress("DEPRECATION") o.setConvexPath(path) } }
            }
            val fill = View(ctx).apply { setBackgroundColor(HaUi.alpha(col, 0.3f)) }
            val net = View(ctx).apply { setBackgroundColor(col) }
            val g = if (left) Gravity.END else Gravity.START
            f.addView(fill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT, g))
            f.addView(net, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT, g))
            return f to (fill to net)
        }
        val (lh, lv) = half(colOut, true); val (rh, rv) = half(colIn, false)
        halves.addView(lh, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        halves.addView(rh, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        bar.addView(halves, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ctx.dpi(42), Gravity.CENTER_VERTICAL))
        bar.addView(View(ctx).apply { setBackgroundColor(C.TEXT) }, FrameLayout.LayoutParams(ctx.dpi(2), ctx.dpi(54), Gravity.CENTER))
        root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ctx.dpi(54)).apply {
            setMargins(ctx.dpi(12), -ctx.dpi(6), ctx.dpi(12), ctx.dpi(16) - ctx.dpi(6)) })
        fun fmtE(v: Double): String {
            val nf = java.text.NumberFormat.getNumberInstance(I18n.locale)
            if (abs(v) < 0.01 && v != 0.0) { val bd = java.math.BigDecimal(v).round(java.math.MathContext(2)); return "${nf.apply { maximumFractionDigits = 10 }.format(bd.toDouble())} kWh" }
            nf.maximumFractionDigits = 2; return "${nf.format(v)} kWh"
        }
        var tries = 0
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                val imp = Math.round((d.total["from_grid"] ?: 0.0) * 1000) / 1000.0
                val exp = Math.round((d.total["to_grid"] ?: 0.0) * 1000) / 1000.0
                val net = imp - exp
                val cons = net >= 0
                val m = max(imp, exp)
                val dim = C.DIM
                sec.text = android.text.SpannableStringBuilder().apply {
                    fun add(t: String, c: Int) { val st = length; append(t); setSpan(android.text.style.ForegroundColorSpan(c), st, length, 0) }
                    add(fmtE(imp), colIn); add(" - ", dim); add(fmtE(exp), colOut); add(" = ", dim); add(fmtE(net), if (cons) colIn else colOut)
                }
                sec.visibility = View.VISIBLE
                bar.post {
                    val w = lh.width
                    fun setW(v: View, frac: Double) { v.layoutParams = v.layoutParams.apply { width = (w * frac).toInt() } }
                    setW(lv.first, if (m > 0) exp / m else 0.0); setW(rv.first, if (m > 0) imp / m else 0.0)
                    setW(lv.second, if (!cons && m > 0) abs(net) / m else 0.0); setW(rv.second, if (cons && m > 0) abs(net) / m else 0.0)
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}

/**
 * hui-energy-date-selection-card: Kalendersymbol und Zeitraum, vor/zurück, darunter Tag/Woche/Monat/Jahr und (ohne
 * disable_compare) „Vergleichen“; Menü-Taste springt auf den aktuellen Zeitraum. Stellt den Zeitraum aller
 * Energiekarten der App um (EnergyData.range/offsetDays/compare, ab 2.27 HP-005).
 */
object EnergyDateSelectionCardType : CardType {
    override val types = setOf("energy-date-selection")
    override val specs = mapOf("energy-date-selection" to """{"keys": ["disable_compare", "opening_direction", "vertical_opening_direction", "collection_key", "show_combine_sources"],
        "superfluous": ["opening_direction", "vertical_opening_direction"],
        "partial": {"collection_key": {"en": "All energy cards share one period", "de": "Alle Energiekarten teilen einen Zeitraum"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 2)

    /** hui-energy-period-selector Kopf (ab 3.3.2b9 über HaTime, Profil). Jahr-Unterzeile = [yearLine]. */
    private fun label(): String {
        val s = EnergyData.periodStart(); val e = EnergyData.periodEnd() - 1
        return when (EnergyData.range) {
            "week" -> HaTime.dateVeryShort(s) + "–" + HaTime.dateVeryShort(e)
            "month" -> HaTime.dateMonth(s)
            "year" -> HaTime.dateYear(s)
            else -> HaTime.dateWeekdayVeryShortDate(s)
        }
    }

    /** showSubtitleYear: Jahr unter dem Zeitraum, wenn es nicht das aktuelle ist bzw. Anfang/Ende verschieden. */
    private fun yearLine(): String? {
        if (EnergyData.range == "year") return null
        val s = EnergyData.periodStart(); val e = EnergyData.periodEnd() - 1
        val z = HaTime.zone(); val ys = java.time.Instant.ofEpochMilli(s).atZone(z).year; val ye = java.time.Instant.ofEpochMilli(e).atZone(z).year
        val both = ys != ye
        if (ys == java.time.LocalDate.now(z).year && !both) return null
        return HaTime.dateYear(s) + if (both) "–" + HaTime.dateYear(e) else ""
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx); setPadding(ctx.dpi(16), ctx.dpi(4), ctx.dpi(8), ctx.dpi(8)) }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48) }
        val ic = IconView(ctx, 24, false).apply { set("mdi:calendar", C.TEXT, false) }
        val lab = TextView(ctx).apply { textSize = 14f; setTextColor(C.TEXT); typeface = Theme.typeface(500); maxLines = 2 }
        row.addView(ic, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)))
        row.addView(lab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(8) })
        fun btn(icon: String, f: () -> Unit) = IconView(ctx, 24, false).apply { set(icon, C.TEXT, false); isClickable = true
            background = pressBg(ctx, android.graphics.Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 24f); setOnClickListener { f() } }
        row.addView(btn("mdi:chevron-left") { EnergyData.offsetDays = EnergyData.offsetDays.let { if (EnergyData.range == "day" && it == 0 && EnergyData.dayStart() < System.currentTimeMillis() - 86_400_000) -2 else it - 1 } }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        row.addView(btn("mdi:chevron-right") { if (EnergyData.periodEnd() < System.currentTimeMillis() + 1) EnergyData.offsetDays += 1 }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        row.addView(btn("mdi:calendar-today") { EnergyData.offsetDays = 0 }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        box.addView(row)
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val names = mapOf("day" to I18n.s(R.string.range_day), "week" to I18n.s(R.string.range_week), "month" to I18n.s(R.string.range_month), "year" to I18n.s(R.string.range_year))
        val chipViews = EnergyData.RANGES.map { r ->
            TextView(ctx).apply { text = names[r]; textSize = 13f; typeface = Theme.typeface(500); gravity = Gravity.CENTER; isClickable = true
                setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); setOnClickListener { EnergyData.range = r } }
                .also { chips.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(32)).apply { marginEnd = ctx.dpi(6) }) } to r
        }
        val cmp = if (card.optBoolean("disable_compare")) null else TextView(ctx).apply {
            textSize = 13f; typeface = Theme.typeface(500); gravity = Gravity.CENTER; isClickable = true; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            text = I18n.s(R.string.txt_compare); setOnClickListener { EnergyData.compare = !EnergyData.compare }
        }.also { chips.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(32))) }
        // HA 2026.12 show_combine_sources: „Quellen zusammenfassen“ (in HA im Menü), nur wenn eine Quellenart mehrfach
        // eingerichtet ist; ohne gespeicherte Wahl gelten dann alle Karten als getrennt (setDefaultCombineSources(false)).
        val comb = if (!card.optBoolean("show_combine_sources")) null else TextView(ctx).apply {
            textSize = 13f; typeface = Theme.typeface(500); gravity = Gravity.CENTER; isClickable = true; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            text = I18n.s(R.string.energy_combine_sources); visibility = View.GONE
            setOnClickListener { EnergyData.setCombine(ctx, EnergyData.combineSetting(ctx) != true) }
        }.also { chips.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dpi(32)).apply { marginStart = ctx.dpi(6) }) }
        if (comb != null) Energy.prefs(p) { prefs -> if (prefs != null && Energy.hasCombinable(prefs)) { comb.visibility = View.VISIBLE; EnergyData.defaultCombine(ctx, false) } }
        box.addView(android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        fun chipBg(on: Boolean) = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(16f)
            if (on) setColor(HaUi.alpha(C.PRIMARY, 0.2f)) else { setColor(android.graphics.Color.TRANSPARENT); setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.25f)) } }
        fun show() {
            lab.text = label() + (yearLine()?.let { "\n$it" } ?: "")
            chipViews.forEach { (v, r) -> val on = r == EnergyData.range; v.background = chipBg(on); v.setTextColor(if (on) C.PRIMARY else C.TEXT) }
            cmp?.let { it.background = chipBg(EnergyData.compare); it.setTextColor(if (EnergyData.compare) C.PRIMARY else C.TEXT) }
            comb?.let { val on = EnergyData.combineSetting(ctx) == true; it.background = chipBg(on); it.setTextColor(if (on) C.PRIMARY else C.TEXT) }
        }
        show()
        EnergyData.onPeriod(box) { show() }
        return box
    }
}

/**
 * hui-energy-carbon-consumed-gauge-card: braucht eine CO₂-Signal-Entität (Integration co2signal). Ohne sie wie HA der
 * Hinweis „konnte nicht berechnet werden“; mit ihr Anteil CO₂-neutral = 100 − Mittel(Fossilanteil) über den Netzbezug
 * (stündlich gewichtet). Offen: Tooltip.
 */
object EnergyCarbonGaugeCardType : CardType {
    override val types = setOf("energy-carbon-consumed-gauge")
    override val specs = mapOf("energy-carbon-consumed-gauge" to """{"keys": ["title"], "superfluous": ["collection_key"]}""")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = cardBg(ctx)
            setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) }
        val msg = TextView(ctx).apply { textSize = 14f; setTextColor(C.TEXT); includeFontPadding = false
            setLineSpacing(ctx.dpf(22f) - (paint.fontMetrics.descent - paint.fontMetrics.ascent), 1f); setPadding(0, ctx.dpi(4), 0, ctx.dpi(4)) }
        val gauge = GaugeView(ctx, JSONObject().put("min", 0).put("max", 100).put("segments", JSONArray()
            .put(JSONObject().put("from", 0).put("color", "var(--energy-non-fossil-color, #0f9d58)"))))
        val name = StdUtil.text(ctx, 14f, C.TEXT).apply { gravity = Gravity.CENTER; text = I18n.s(R.string.txt_non_fossil_energy_consumed) }
        root.addView(msg, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(gauge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(name, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpi(8) })
        gauge.visibility = View.GONE; name.visibility = View.GONE
        msg.text = I18n.s(R.string.txt_loading)
        fun fail() { msg.text = I18n.s(R.string.txt_non_fossil_energy_consumed_couldn_t_be_c); msg.visibility = View.VISIBLE }
        var tries = 0
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                val co2 = Registry.idsIn(setOf("sensor")).firstOrNull { Registry.platformOf(it) == "co2signal" && (p.state(it)?.attrs?.optString("unit_of_measurement") == "%") }
                    ?: Registry.idsIn(setOf("sensor")).firstOrNull { Registry.platformOf(it) == "co2signal" }
                val c = p.client
                if (co2 == null || c == null) { root.post { fail() }; return@load }
                val start = EnergyData.dayStart()
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("end_time", StatsUtil.iso(EnergyData.periodEnd())).put("statistic_ids", JSONArray().put(co2)).put("period", EnergyData.statPeriod())
                    .put("types", JSONArray().put("mean"))) { ok, m ->
                    val a = if (ok) m.optJSONObject("result")?.optJSONArray(co2) else null
                    val grid = d.series["from_grid"] ?: emptyMap()
                    var fossil = 0.0
                    if (a != null) for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                        fossil += (grid[o.optLong("start")] ?: 0.0) * o.optDouble("mean", 0.0) / 100 }
                    val total = EnergyData.consumption(d).total.getValue("used_total")
                    root.post {
                        if (a == null || total <= 0) { fail(); return@post }
                        val v = (100 * (1 - fossil / total)).coerceIn(0.0, 100.0)
                        msg.visibility = View.GONE; gauge.visibility = View.VISIBLE; name.visibility = View.VISIBLE
                        gauge.set(v, Energy.fmt(v, "", 0), "%")
                    }
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}

/**
 * hui-energy-gas-graph-card / hui-energy-water-graph-card: Verbrauch je Quelle und Stunde als gestapelte Balken
 * (--energy-gas-color bzw. --energy-water-color), Einheit der Statistik. Ohne Quellen leeres Diagramm.
 */
object EnergyFlowGraphCardType : CardType {
    override val types = setOf("energy-gas-graph", "energy-water-graph")
    override val specs = mapOf(
        "energy-gas-graph" to """{"keys": ["title", "combine_sources"], "superfluous": ["collection_key"]}""",
        "energy-water-graph" to """{"keys": ["title", "combine_sources"], "superfluous": ["collection_key"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val gas = card.optString("type") == "energy-gas-graph"
        val chart = SeriesChart(ctx).apply { autoHeightDp = 190; unit = if (gas) "m³" else "L" }
        val legend = StatsUtil.legend(ctx).apply { visibility = View.GONE }
        val root = StatsUtil.frame(ctx, card, chart, legend)
        val col = if (gas) Theme.color("energy-gas-color", 0xFF8E021B.toInt()) else Theme.color("energy-water-color", 0xFF00BCD4.toInt())
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client?.takeIf { it.ready } ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                val srcs = Energy.sources(prefs ?: return@prefs).filter { it.optString("type") == (if (gas) "gas" else "water") }
                val start = EnergyData.dayStart()
                fun show(list: List<SeriesChart.Series>, unit: String?) = chart.post {
                    chart.t0 = start; chart.t1 = EnergyData.periodEnd()
                    unit?.let { chart.unit = it }
                    chart.minY = if (list.all { s -> s.pts.all { it[1] == 0.0 } }) 0.0 else null
                    chart.maxY = if (chart.minY != null) 1.0 else null
                    chart.series = list
                }
                if (srcs.isEmpty()) { show(emptyList(), null); return@prefs }
                val ids = JSONArray(srcs.map { it.optString("stat_energy_from") })
                c.request(JSONObject().put("type", "recorder/get_statistics_metadata").put("statistic_ids", ids)) { _, mm ->
                    val unit = mm.optJSONArray("result")?.optJSONObject(0)?.optString("statistics_unit_of_measurement")?.ifEmpty { null }
                    c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                        .put("end_time", StatsUtil.iso(EnergyData.periodEnd())).put("statistic_ids", ids).put("period", EnergyData.statPeriod()).put("types", JSONArray().put("change"))) { ok, msg ->
                        val res = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                        fun ptsOf(id: String): List<DoubleArray> { val a = res.optJSONArray(id) ?: return emptyList()
                            return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> doubleArrayOf(o.optDouble("start"), o.optDouble("change", 0.0)) } } }
                        // HA 2026.12 combine_sources (Standard aus): alle Quellen als eine Reihe „Gas“ bzw. „Wasser“
                        if (srcs.size > 1 && EnergyData.combine(ctx, card, prefs, false)) {
                            val sum = java.util.TreeMap<Double, Double>()
                            srcs.forEach { s -> ptsOf(s.optString("stat_energy_from")).forEach { sum[it[0]] = (sum[it[0]] ?: 0.0) + it[1] } }
                            show(listOf(SeriesChart.Series(if (gas) "gas" else "water", I18n.s(if (gas) R.string.txt_gas else R.string.txt_water), col,
                                sum.map { (t, v) -> doubleArrayOf(t, v) }, bar = true, barMs = EnergyData.statMs(), stack = true)), unit)
                        } else
                        show(srcs.map { s -> val id = s.optString("stat_energy_from")
                            SeriesChart.Series(id, s.optString("name").ifEmpty { id }, col, ptsOf(id),
                                bar = true, barMs = EnergyData.statMs(), stack = true) }, unit)
                    }
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}

/**
 * hui-power-sources-graph-card: Leistung des Tages (5-Minuten-Mittel der stat_rate-Quellen in kW) für Solar, Netz,
 * Batterie als Linien mit Fläche bis null, dazu Verbrauch (home-Quelle bzw. Summe) gestrichelt in Textfarbe; heute mit
 * dem aktuellen Wert am Ende. Offen: echte Stapelung, Glättung (smooth 0,4), Legendenwerte.
 */
object PowerSourcesGraphCardType : CardType {
    override val types = setOf("power-sources-graph")
    override val specs = mapOf("power-sources-graph" to """{"keys": ["title", "show_legend", "expand_legend", "combine_sources"], "superfluous": ["collection_key"],
        "partial": {"show_legend": {"en": "Legend without current values", "de": "Legende ohne aktuelle Werte"},
        "combine_sources": {"en": "Sources of one kind are always combined", "de": "Quellen einer Art immer zusammengefasst"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val chart = SeriesChart(ctx).apply { autoHeightDp = 250; unit = "kW" }
        val legend = StatsUtil.legend(ctx)
        val root = StatsUtil.frame(ctx, card, chart, legend)
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client?.takeIf { it.ready } ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                val src = Energy.sources(prefs ?: return@prefs)
                val groups = linkedMapOf(
                    "solar" to Triple(I18n.s(R.string.txt_solar), Theme.color("energy-solar-color", 0xFFFF9800.toInt()), src.filter { it.optString("type") == "solar" }.mapNotNull { it.optString("stat_rate").ifEmpty { null } }),
                    "grid" to Triple(I18n.s(R.string.txt_grid), Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt()), src.filter { it.optString("type") == "grid" }.mapNotNull { it.optString("stat_rate").ifEmpty { null } }),
                    "battery" to Triple(I18n.s(R.string.txt_battery), Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt()), src.filter { it.optString("type") == "battery" }.mapNotNull { it.optString("stat_rate").ifEmpty { null } }))
                val home = src.firstOrNull { it.optString("type") == "home" }?.optString("stat_rate")?.ifEmpty { null }
                val ids = (groups.values.flatMap { it.third } + listOfNotNull(home)).distinct()
                if (ids.isEmpty()) return@prefs
                val start = EnergyData.dayStart(); val end = EnergyData.periodEnd()
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("end_time", StatsUtil.iso(end)).put("statistic_ids", JSONArray(ids)).put("period", if (EnergyData.range == "day") "5minute" else EnergyData.statPeriod())
                    .put("units", JSONObject().put("power", "kW")).put("types", JSONArray().put("mean"))) { ok, msg ->
                    val res = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                    val today = System.currentTimeMillis() in start until end
                    fun series(id: String): List<DoubleArray> {
                        val a = res.optJSONArray(id)
                        val pts = ArrayList<DoubleArray>()
                        if (a != null) for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                            val m = o.optDouble("mean", Double.NaN); if (!m.isNaN()) pts += doubleArrayOf((o.optDouble("start") + o.optDouble("end")) / 2, m) }
                        if (today) Energy.power(p, id)?.let { pts += doubleArrayOf(System.currentTimeMillis().toDouble(), it / 1000) }
                        return pts
                    }
                    fun sum(lists: List<List<DoubleArray>>): List<DoubleArray> {
                        val m = java.util.TreeMap<Double, Double>()
                        lists.forEach { l -> l.forEach { m[it[0]] = (m[it[0]] ?: 0.0) + it[1] } }
                        return m.map { (t, v) -> doubleArrayOf(t, v) }
                    }
                    val list = ArrayList<SeriesChart.Series>(); val leg = ArrayList<Pair<String, Int>>()
                    val sums = ArrayList<List<DoubleArray>>()
                    for ((k, g) in groups) {
                        if (g.third.isEmpty()) continue
                        val pts = sum(g.third.map { series(it) }); sums += pts
                        list += SeriesChart.Series(k, g.first, g.second, pts, width = 1f, area = true); leg += g.first to g.second
                    }
                    val usage = if (home != null) series(home).map { doubleArrayOf(it[0], max(0.0, it[1])) } else sum(sums).map { doubleArrayOf(it[0], max(0.0, it[1])) }
                    val un = I18n.s(R.string.txt_consumption)
                    list += SeriesChart.Series("usage", un, C.TEXT, usage, dash = true); leg += un to C.TEXT
                    chart.post {
                        chart.t0 = start; chart.t1 = end
                        // nur Nullwerte: Achse 0 … 1 wie ECharts
                        val zero = list.all { sr -> sr.pts.all { it[1] == 0.0 } }
                        chart.minY = if (zero) 0.0 else null; chart.maxY = if (zero) 1.0 else null
                        chart.series = list
                        if (card.optBoolean("show_legend", true)) StatsUtil.setLegend(legend, leg) else legend.visibility = View.GONE
                    }
                }
            }
        }
        StatsUtil.every(root, 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}

/**
 * hui-energy-compare-card (ab 2.27, HP-005): nur bei aktivem Vergleich sichtbar; nennt den Vergleichszeitraum und den
 * Verbrauch beider Zeiträume mit Änderung in %.
 */
object EnergyCompareCardType : CardType {
    override val types = setOf("energy-compare")
    override val specs = mapOf("energy-compare" to """{"keys": ["collection_key"], "partial": {"collection_key": {"en": "All energy cards share one period", "de": "Alle Energiekarten teilen einen Zeitraum"}}}""")
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val tv = TextView(ctx).apply { textSize = 14f; setTextColor(C.TEXT); background = cardBg(ctx); setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), ctx.dpi(12)); visibility = View.GONE }
        fun load() {
            if (!EnergyData.compare) { tv.visibility = View.GONE; return }
            EnergyData.load(p) { now ->
                EnergyData.loadCompare(p) { prev ->
                    if (now == null || prev == null) { tv.visibility = View.GONE; return@loadCompare }
                    val a = EnergyData.consumption(now).total.getValue("used_total"); val b = EnergyData.consumption(prev).total.getValue("used_total")
                    val from = HaTime.date(EnergyData.periodStart(EnergyData.offsetDays - 1)); val to = HaTime.date(EnergyData.periodEnd(EnergyData.offsetDays - 1) - 1)
                    val pct = if (b > 0) " (" + (if (a >= b) "+" else "") + Energy.fmt((a - b) / b * 100, "%", 0) + ")" else ""
                    tv.text = I18n.s(R.string.energy_compared, from, to) +
                        Energy.fmt(a, "kWh", 1) + " / " + Energy.fmt(b, "kWh", 1) + pct
                    tv.visibility = View.VISIBLE
                }
            }
        }
        load()
        EnergyData.onPeriod(tv) { load() }
        return tv
    }
}

/**
 * hui-energy-devices-detail-graph-card: Verbrauch je Gerät und Stunde als gestapelte Balken (Farben --graph-color-n,
 * nach Tagessumme sortiert, max_devices), dazu „nicht erfasst“ (Gesamtverbrauch − Geräte) in --history-unknown-color.
 * Ohne hide_compound_stats werden enthaltene Geräte vom übergeordneten abgezogen. Offen: Vergleich, Legende ausklappen.
 */
object EnergyDevicesDetailGraphCardType : CardType {
    override val types = setOf("energy-devices-detail-graph")
    override val specs = mapOf("energy-devices-detail-graph" to """{"keys": ["title", "max_devices", "expand_legend", "hide_compound_stats"], "superfluous": ["collection_key"],
        "partial": {"expand_legend": {"en": "Legend always fully shown", "de": "Legende immer vollständig"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val chart = SeriesChart(ctx).apply { autoHeightDp = 250; unit = "kWh" }
        val legend = StatsUtil.legend(ctx)
        val root = StatsUtil.frame(ctx, card, chart, legend)
        var tries = 0
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                Energy.prefs(p) { prefs ->
                    val c = p.client ?: return@prefs
                    val devs = prefs?.optJSONArray("device_consumption")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                    if (devs.isEmpty()) return@prefs
                    val start = EnergyData.dayStart()
                    c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                        .put("end_time", StatsUtil.iso(EnergyData.periodEnd())).put("statistic_ids", JSONArray(devs.map { it.optString("stat_consumption") }))
                        .put("period", EnergyData.statPeriod()).put("units", JSONObject().put("energy", "kWh")).put("types", JSONArray().put("change"))) { ok, msg ->
                        val res = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                        val per = HashMap<String, HashMap<Long, Double>>()
                        for (dv in devs) { val id = dv.optString("stat_consumption"); val a = res.optJSONArray(id) ?: continue
                            val m = HashMap<Long, Double>(); for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> m[o.optLong("start")] = o.optDouble("change", 0.0).takeIf { !it.isNaN() } ?: 0.0 }
                            per[id] = m }
                        val hide = card.optBoolean("hide_compound_stats")
                        val compound = devs.mapNotNull { it.optString("included_in_stat").ifEmpty { null } }.toSet()
                        // übergeordnete Geräte ohne enthaltene (je Stunde)
                        val eff = HashMap<String, Map<Long, Double>>()
                        devs.forEach { dv -> val id = dv.optString("stat_consumption"); val m = per[id] ?: return@forEach
                            if (hide && id in compound) return@forEach
                            eff[id] = if (hide) m else m.mapValues { (t, v) -> v - min(v, devs.filter { it.optString("included_in_stat") == id }.sumOf { per[it.optString("stat_consumption")]?.get(t) ?: 0.0 }) } }
                        val order = devs.filter { eff.containsKey(it.optString("stat_consumption")) }
                            .sortedByDescending { eff[it.optString("stat_consumption")]!!.values.sum() }
                        val max = card.optInt("max_devices", 0)
                        val shown = if (max > 0) order.take(max) else order
                        val list = ArrayList<SeriesChart.Series>(); val leg = ArrayList<Pair<String, Int>>()
                        shown.forEach { dv -> val id = dv.optString("stat_consumption"); val i = devs.indexOf(dv)
                            val col = StatsUtil.color(i)
                            val name = Energy.label(p, id, dv.optString("name"))
                            list += SeriesChart.Series(id, name, col, eff[id]!!.toSortedMap().map { (t, v) -> doubleArrayOf(t.toDouble(), v) }, bar = true, barMs = EnergyData.statMs(), stack = true)
                            leg += name to col }
                        // nicht erfasst = Gesamtverbrauch − alle Geräte (ohne enthaltene doppelt)
                        val used = EnergyData.consumption(d).perT["used_total"] ?: emptyMap()
                        // wie HA: positiver Teil = nicht erfasst, negativer Teil = von Geräten mehr gemeldet als verbraucht (nach unten)
                        val untracked = d.timestamps.map { t -> doubleArrayOf(t.toDouble(), (used[t] ?: 0.0) - eff.values.sumOf { it[t] ?: 0.0 }) }
                        val ucol = Theme.color("history-unknown-color", 0xFF606060.toInt())
                        val un = I18n.s(R.string.txt_untracked_consumption)
                        list += SeriesChart.Series("untracked", un, ucol, untracked, bar = true, barMs = EnergyData.statMs(), stack = true); leg += un to ucol
                        chart.post {
                            chart.t0 = start; chart.t1 = EnergyData.periodEnd()
                            val zero = list.all { sr -> sr.pts.all { it[1] == 0.0 } }
                            chart.minY = if (zero) 0.0 else null; chart.maxY = if (zero) 1.0 else null
                            chart.series = list
                            StatsUtil.setLegend(legend, leg)
                        }
                    }
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}
