package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Energiedaten des Tages wie die Energie-Sammlung von HA (data/energy.ts): Zeitraum heute (vor 01:00 gestern),
 * recorder/statistics_during_period, period hour, types change, Einheit kWh; Summen und Verbrauchsaufteilung
 * (getSummedData, computeConsumptionData/Single, calculateSolarConsumedGauge). Zwischenspeicher 5 min.
 * Ab 2.27 (HP-005): Zeiträume Tag/Woche/Monat/Jahr ([range], [offset]; Statistik je Stunde/Tag/Tag/Monat), Vergleich mit
 * dem vorigen Zeitraum ([compare], [loadCompare]). collection_key: alle Energiekarten teilen einen Zeitraum.
 */
object EnergyData {
    private val main = Handler(Looper.getMainLooper())

    class Sum(val total: Map<String, Double>, val series: Map<String, Map<Long, Double>>, val timestamps: List<Long>)
    class Cons(val total: Map<String, Double>, val perT: Map<String, Map<Long, Double>>)

    private var cache: Sum? = null
    private var at = 0L
    private var loading = false
    private var loadAt = 0L
    private val waiting = ArrayList<(Sum?) -> Unit>()

    /** Versatz der Auswahl in Einheiten von [range] (energy-date-selection): 0 = aktueller Zeitraum, −1 = voriger … */
    var offsetDays = 0
        set(v) { if (field != v) { field = v; cache = null; prevCache = null; listeners.toList().forEach { it() } } }
    /** ab 2.27: day | week | month | year */
    var range = "day"
        set(v) { if (field != v && v in RANGES) { field = v; offsetDays = 0; cache = null; prevCache = null; listeners.toList().forEach { it() } } }
    val RANGES = listOf("day", "week", "month", "year")
    /** ab 2.27: Vergleich mit dem vorigen Zeitraum (energy-compare) */
    var compare = false
        set(v) { if (field != v) { field = v; prevCache = null; listeners.toList().forEach { it() } } }
    private var prevCache: Sum? = null

    /**
     * HA 2026.12 (combineSources der Energie-Sammlung): Schalter „Quellen zusammenfassen“ im Menü der Datumsauswahl
     * (show_combine_sources), gespeichert wie localStorage; null = Standard der Karte. Wirkt nur, solange eine
     * Quellenart mehrfach eingerichtet ist (hasCombinableEnergySources).
     */
    private var combineStored: Boolean? = null
    private var combineDefault: Boolean? = null
    private var combineLoaded = false
    fun combineSetting(ctx: android.content.Context): Boolean? {
        if (!combineLoaded) { combineLoaded = true
            ctx.getSharedPreferences("energy", android.content.Context.MODE_PRIVATE).let { if (it.contains("combine")) combineStored = it.getBoolean("combine", false) } }
        return combineStored ?: combineDefault
    }
    fun setCombine(ctx: android.content.Context, v: Boolean) {
        combineLoaded = true; combineStored = v
        ctx.getSharedPreferences("energy", android.content.Context.MODE_PRIVATE).edit().putBoolean("combine", v).apply()
        listeners.toList().forEach { it() }
    }
    /** setDefaultCombineSources: sichtbarer Schalter ohne gespeicherte Wahl → alle Karten getrennt. */
    fun defaultCombine(ctx: android.content.Context, v: Boolean) {
        if (combineSetting(ctx) == null) { combineDefault = v; listeners.toList().forEach { it() } }
    }
    /** combine_sources der Karte, sonst Einstellung der Sammlung (nur bei mehrfacher Quellenart), sonst [def]. */
    fun combine(ctx: android.content.Context, card: JSONObject, prefs: JSONObject?, def: Boolean): Boolean {
        if (card.has("combine_sources") && !card.isNull("combine_sources")) return card.optBoolean("combine_sources", def)
        return (if (prefs != null && Energy.hasCombinable(prefs)) combineSetting(ctx) else null) ?: def
    }

    /** Statistik-Periode zum Zeitraum. */
    fun statPeriod(): String = when (range) { "week", "month" -> "day"; "year" -> "month"; else -> "hour" }
    fun statMs(): Long = when (range) { "week", "month" -> 86_400_000L; "year" -> 30L * 86_400_000L; else -> 3_600_000L }

    /** Kalender in der Profil-Zeitzone (calc_date: TZDate mit resolveTimeZone, ab 3.3.3b1). */
    private fun zcal() = Calendar.getInstance(java.util.TimeZone.getTimeZone(HaTime.zone().id))
    private fun cal(t: Long) = zcal().apply { timeInMillis = t }
    private fun unitField() = when (range) { "week" -> Calendar.WEEK_OF_YEAR; "month" -> Calendar.MONTH; "year" -> Calendar.YEAR; else -> Calendar.DAY_OF_MONTH }

    /** Beginn des Zeitraums (Tag wie bisher, Woche ab Wochenbeginn des Profils, Monat/Jahr ab dem 1.). */
    fun periodStart(off: Int = offsetDays): Long {
        if (range == "day") return dayStartFor(off)
        val c = zcal().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        when (range) {
            // startOfWeek mit weekStartsOn = firstWeekdayIndex (Profil)
            "week" -> { val first = HaTime.firstDayOfWeek().value % 7 + 1; c.firstDayOfWeek = first; while (c.get(Calendar.DAY_OF_WEEK) != first) c.add(Calendar.DAY_OF_MONTH, -1) }
            "month" -> c.set(Calendar.DAY_OF_MONTH, 1)
            "year" -> c.set(Calendar.DAY_OF_YEAR, 1)
        }
        c.add(unitField(), off)
        return c.timeInMillis
    }
    fun periodEnd(off: Int = offsetDays): Long = cal(periodStart(off)).apply { add(unitField(), 1) }.timeInMillis
    private val listeners = ArrayList<() -> Unit>()
    /** Bei Zeitraumwechsel neu laden (solange die View angehängt ist). */
    fun onPeriod(v: View, f: () -> Unit) {
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { listeners += f }
            override fun onViewDetachedFromWindow(x: View) { listeners -= f }
        })
        if (v.isAttachedToWindow) listeners += f
    }

    fun dayStart(): Long = periodStart()

    private fun dayStartFor(offsetDays: Int): Long {
        val c = zcal()
        val today = c.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        // getEnergyFirstStatisticAt: bis 01:00 gilt gestern (nur ohne eigene Auswahl)
        if (offsetDays != 0) return zcal().apply { timeInMillis = today; add(Calendar.DAY_OF_MONTH, offsetDays) }.timeInMillis
        return if (System.currentTimeMillis() < today + 3_600_000) today - 86_400_000 else today
    }

    /** Summen des vorigen Zeitraums für den Vergleich (null ohne Vergleich oder ohne Daten). */
    fun loadCompare(p: Panel, cb: (Sum?) -> Unit) {
        if (!compare) { cb(null); return }
        prevCache?.let { cb(it); return }
        fetch(p, periodStart(offsetDays - 1), periodEnd(offsetDays - 1)) { s -> main.post { prevCache = s; cb(s) } }
    }

    fun load(p: Panel, cb: (Sum?) -> Unit) {
        cache?.let { if (System.currentTimeMillis() - at < 5 * 60 * 1000) { cb(it); return } }
        waiting += cb
        if (loading && System.currentTimeMillis() - loadAt < 15_000) return
        loading = true; loadAt = System.currentTimeMillis()
        fun done(s: Sum?) { main.post { loading = false; if (s != null) { cache = s; at = System.currentTimeMillis() }
            val w = waiting.toList(); waiting.clear(); w.forEach { it(s) } } }
        fetch(p, periodStart(), periodEnd()) { done(it) }
    }

    private fun fetch(p: Panel, start: Long, end: Long, done: (Sum?) -> Unit) {
        Energy.prefs(p) { prefs ->
            val c = p.client?.takeIf { it.ready }
            if (prefs == null || c == null) { done(null); return@prefs }
            val ids = HashMap<String, MutableList<String>>()
            fun add(k: String, id: String?) { if (!id.isNullOrEmpty()) ids.getOrPut(k) { mutableListOf() } += id }
            for (s in Energy.sources(prefs)) when (s.optString("type")) {
                "solar" -> add("solar", s.optString("stat_energy_from"))
                "home" -> add("home", s.optString("stat_energy_to"))
                "battery" -> { add("to_battery", s.optString("stat_energy_to")); add("from_battery", s.optString("stat_energy_from")) }
                "grid" -> { add("from_grid", s.optString("stat_energy_from")); add("to_grid", s.optString("stat_energy_to")) }
            }
            val all = ids.values.flatten().distinct()
            if (all.isEmpty()) { done(Sum(emptyMap(), emptyMap(), emptyList())); return@prefs }
            val req = JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                .put("end_time", StatsUtil.iso(end)).put("statistic_ids", JSONArray(all)).put("period", statPeriod())
                .put("units", JSONObject().put("energy", "kWh")).put("types", JSONArray().put("change"))
            val id = c.request(req) { ok, msg ->
                if (!ok) { done(null); return@request }
                val res = msg.optJSONObject("result") ?: JSONObject()
                val total = HashMap<String, Double>(); val series = HashMap<String, Map<Long, Double>>(); val ts = sortedSetOf<Long>()
                for ((k, list) in ids) {
                    val m = HashMap<Long, Double>(); var sum = 0.0
                    for (sid in list) {
                        val a = res.optJSONArray(sid) ?: continue
                        for (i in 0 until a.length()) {
                            val o = a.optJSONObject(i) ?: continue
                            if (!o.has("change") || o.isNull("change")) continue
                            val v = o.optDouble("change"); val t = o.optLong("start")
                            sum += v; m[t] = (m[t] ?: 0.0) + v; ts += t
                        }
                    }
                    series[k] = m; total[k] = sum
                }
                done(Sum(total, series, ts.toList()))
            }
            if (id < 0) done(null)
        }
    }

    private val KEYS = listOf("used_total", "grid_to_battery", "battery_to_grid", "solar_to_battery", "solar_to_grid", "used_solar", "used_grid", "used_battery")

    /** computeConsumptionSingle */
    fun single(fromGrid0: Double?, toGrid0: Double?, solar0: Double?, toBat0: Double?, fromBat0: Double?): Map<String, Double> {
        var toGrid = max(toGrid0 ?: 0.0, 0.0); var toBat = max(toBat0 ?: 0.0, 0.0); var solar = max(solar0 ?: 0.0, 0.0)
        var fromGrid = max(fromGrid0 ?: 0.0, 0.0); var fromBat = max(fromBat0 ?: 0.0, 0.0)
        val usedTotal = fromGrid + solar + fromBat - toGrid - toBat
        var gridToBat = 0.0
        var remaining = max(usedTotal, 0.0)
        val excess = max(0.0, min(toBat, fromGrid - remaining))
        gridToBat += excess; toBat -= excess; fromGrid -= excess
        val solarToBat = min(solar, toBat); toBat -= solarToBat; solar -= solarToBat
        val solarToGrid = min(solar, toGrid); toGrid -= solarToGrid; solar -= solarToGrid
        val batToGrid = min(fromBat, toGrid); fromBat -= batToGrid
        val g2 = min(fromGrid, toBat); gridToBat += g2; fromGrid -= g2
        val usedSolar = min(remaining, solar); remaining -= usedSolar
        val usedBat = min(fromBat, remaining); remaining -= usedBat
        val usedGrid = min(remaining, fromGrid)
        return mapOf("used_solar" to usedSolar, "used_grid" to usedGrid, "used_battery" to usedBat, "used_total" to usedTotal,
            "grid_to_battery" to gridToBat, "battery_to_grid" to batToGrid, "solar_to_battery" to solarToBat, "solar_to_grid" to solarToGrid)
    }

    /** computeConsumptionDataPartial */
    fun consumption(d: Sum): Cons {
        val total = HashMap<String, Double>().apply { KEYS.forEach { put(it, 0.0) } }
        val perT = HashMap<String, HashMap<Long, Double>>().apply { KEYS.forEach { put(it, HashMap()) } }
        fun at(k: String, t: Long): Double? = d.series[k]?.let { it[t] ?: 0.0 }
        for (t in d.timestamps) {
            val home = d.series["home"]?.get(t)
            val r = single(at("from_grid", t), at("to_grid", t), at("solar", t), at("to_battery", t), at("from_battery", t))
            for (k in KEYS) {
                val v = if (k == "used_total" && home != null) max(home, 0.0) else r.getValue(k)
                perT.getValue(k)[t] = v; total[k] = total.getValue(k) + v
            }
        }
        return Cons(total, perT)
    }

    /** calculateSolarConsumedGauge */
    fun solarConsumed(d: Sum): Double? {
        val solarTotal = d.total["solar"] ?: return null
        if (solarTotal == 0.0) return null
        val c = consumption(d)
        val hasBattery = d.series.containsKey("to_battery") || d.series.containsKey("from_battery")
        if (!hasBattery) return c.total.getValue("used_solar") / solarTotal * 100
        var consumed = 0.0; var returned = 0.0
        val lifo = ArrayList<Pair<String, DoubleArray>>()
        for (t in d.timestamps) {
            consumed += c.perT["used_solar"]?.get(t) ?: 0.0
            returned += c.perT["solar_to_grid"]?.get(t) ?: 0.0
            c.perT["grid_to_battery"]?.get(t)?.takeIf { it != 0.0 }?.let { lifo += "grid" to doubleArrayOf(it) }
            c.perT["solar_to_battery"]?.get(t)?.takeIf { it != 0.0 }?.let { lifo += "solar" to doubleArrayOf(it) }
            var toGrid = c.perT["battery_to_grid"]?.get(t) ?: 0.0
            var used = c.perT["used_battery"]?.get(t) ?: 0.0
            fun drain(amount: Double): Pair<Double, String> {
                val last = lifo.last()
                return if (amount >= last.second[0]) { lifo.removeAt(lifo.size - 1); last.second[0] to last.first }
                else { last.second[0] -= amount; amount to last.first }
            }
            while (used > 0 && lifo.isNotEmpty()) { val (e, ty) = drain(used); if (ty == "solar") consumed += e; used -= e }
            while (toGrid > 0 && lifo.isNotEmpty()) { val (e, ty) = drain(toGrid); if (ty == "solar") returned += e; toGrid -= e }
        }
        val prod = consumed + returned
        return if (prod != 0.0) consumed / prod * 100 else null
    }
}

/**
 * hui-energy-self-sufficiency-gauge-card, hui-energy-solar-consumed-gauge-card, hui-energy-grid-neutrality-gauge-card:
 * ha-card padding 16, Inhalt mittig; ha-gauge (höchstens 250), Name 14 darunter (Abstand 8), Info-Symbol oben rechts (4/4).
 */
object EnergyGaugeCardType : CardType {
    override val types = setOf("energy-self-sufficiency-gauge", "energy-solar-consumed-gauge", "energy-grid-neutrality-gauge")
    override val specs = mapOf(
        "energy-self-sufficiency-gauge" to """{"keys": ["title"], "superfluous": ["collection_key"], "partial": {"title": {"en": "Not shown (as in HA)", "de": "Nicht angezeigt (wie in HA)"}}}""",
        "energy-solar-consumed-gauge" to """{"keys": ["title"], "superfluous": ["collection_key"], "partial": {"title": {"en": "Not shown (as in HA)", "de": "Nicht angezeigt (wie in HA)"}}}""",
        "energy-grid-neutrality-gauge" to """{"keys": ["title"], "superfluous": ["collection_key"], "partial": {"title": {"en": "Not shown (as in HA)", "de": "Nicht angezeigt (wie in HA)"}}}""")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val type = card.optString("type")
        val root = FrameLayout(ctx).apply { background = cardBg(ctx) }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) }
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        val info = IconView(ctx, 24, false).apply { set("mdi:information-outline", C.DIM, false) }
        root.addView(info, FrameLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24), Gravity.TOP or Gravity.END).apply { topMargin = ctx.dpi(4); marginEnd = ctx.dpi(4) })
        val de = I18n.de
        val gaugeCfg = when (type) {
            "energy-grid-neutrality-gauge" -> {
                val ret = if (Theme.dark) "#a280db" else "#8353d1"
                JSONObject().put("min", -1).put("max", 1).put("needle", true).put("segments", JSONArray()
                    .put(JSONObject().put("from", -1).put("color", "var(--energy-grid-return-color, $ret)"))
                    .put(JSONObject().put("from", 0).put("color", "var(--energy-grid-consumption-color, #488fc2)")))
            }
            // _computeSeverity: > 75 grün, < 50 gelb, sonst normal (--info-color)
            else -> JSONObject().put("min", 0).put("max", 100).put("segments", JSONArray()
                .put(JSONObject().put("from", 0).put("color", "var(--warning-color, #ffa600)"))
                .put(JSONObject().put("from", 50).put("color", "var(--info-color, #039be5)"))
                .put(JSONObject().put("from", 75.000001).put("color", "var(--success-color, #43a047)")))
        }
        val gauge = GaugeView(ctx, gaugeCfg)
        val name = StdUtil.text(ctx, 14f, C.TEXT).apply { gravity = Gravity.CENTER }
        // Hinweistext ohne Messgerät: Fließtext im Karteninhalt (HA-Vergleich X2 22.11.2026: 14, Zeile 22, mehrzeilig, linksbündig)
        val msg = StdUtil.text(ctx, 14f, C.TEXT).apply { gravity = Gravity.START; maxLines = Int.MAX_VALUE; ellipsize = null
            includeFontPadding = false; setPadding(0, ctx.dpi(4), 0, ctx.dpi(4)); setLineSpacing(ctx.dpf(22f) - (paint.fontMetrics.descent - paint.fontMetrics.ascent), 1f); text = I18n.s(R.string.txt_loading) }
        col.addView(msg, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(gauge, LinearLayout.LayoutParams(MATCH, WRAP).apply { width = MATCH })
        col.addView(name, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) })
        gauge.visibility = View.GONE; name.visibility = View.GONE; info.visibility = View.GONE
        fun show(v: Double?, text: String, unit: String, label: String, err: String?) {
            if (v == null) { msg.text = err ?: ""; msg.visibility = View.VISIBLE; gauge.visibility = View.GONE; name.visibility = View.GONE; info.visibility = View.GONE; return }
            msg.visibility = View.GONE; gauge.visibility = View.VISIBLE; name.visibility = View.VISIBLE; info.visibility = View.VISIBLE
            gauge.set(v, text, unit); name.text = label
        }
        fun fmt0(v: Double) = Energy.fmt(v, "", 0)
        var tries = 0
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                when (type) {
                    "energy-self-sufficiency-gauge" -> {
                        val fromGrid = d.total["from_grid"] ?: 0.0
                        val used = max(0.0, EnergyData.consumption(d).total.getValue("used_total"))
                        val v = if (used > 0) (1 - min(1.0, fromGrid / used)) * 100 else null
                        show(v, v?.let { fmt0(it) } ?: "", "%", I18n.s(R.string.txt_self_sufficiency),
                            I18n.s(R.string.txt_self_sufficiency_couldn_t_be_calculated))
                    }
                    "energy-solar-consumed-gauge" -> {
                        if (!d.total.containsKey("solar")) { root.visibility = View.GONE; return@load }
                        val hasToGrid = d.total.containsKey("to_grid")
                        val v = if (hasToGrid) EnergyData.solarConsumed(d) else null
                        show(v, v?.let { fmt0(it) } ?: "", "%", I18n.s(R.string.txt_self_consumed_solar_energy),
                            if (hasToGrid) (I18n.s(R.string.txt_you_have_not_produced_any_solar_energy))
                            else (I18n.s(R.string.txt_self_consumed_solar_energy_couldn_t_be_c)))
                    }
                    else -> {
                        if (!d.total.containsKey("from_grid")) { root.visibility = View.GONE; return@load }
                        val from = d.total["from_grid"] ?: 0.0; val to = d.total["to_grid"] ?: 0.0
                        val v = when { to > from -> (1 - from / to) * -1; to < from -> 1 - to / from; else -> 0.0 }
                        show(v, Energy.fmt(abs(to - from), "", 2), "kWh",
                            if (to >= from) (I18n.s(R.string.txt_net_exported_to_the_grid))
                            else (I18n.s(R.string.txt_net_imported_from_the_grid)), null)
                    }
                }
            }
        }
        load()
        // Aktualisierung wie die Sammlung (hier alle 5 min, solange sichtbar)
        EnergyData.onPeriod(root) { load() }
        val tick = object : Runnable { override fun run() { load(); root.postDelayed(this, 5 * 60 * 1000L) } }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { root.postDelayed(tick, 5 * 60 * 1000L) }
            override fun onViewDetachedFromWindow(v: View) { root.removeCallbacks(tick) }
        })
        return root
    }
}

/**
 * hui-energy-usage-graph-card: Tagesverbrauch je Stunde als gestapelte Balken (ECharts stack „usage“) – nach oben
 * Solar (genutzt), Batterie (genutzt), Netz; nach unten Batterie-Ladung und Einspeisung; Farben --energy-*-color
 * (Fläche 50 %, Rand voll); Kopfzeile title. Je Kategorie eine Reihe (HA: je Statistik; bei einer Quelle je
 * Kategorie gleich). Offen: Summen-Chip, Tooltips, Vergleich, used_home, mehrere Quellen je Kategorie.
 */
private fun prefsOf(p: Panel): JSONObject? { var r: JSONObject? = null; Energy.prefs(p) { r = it }; return r }

object EnergyUsageGraphCardType : CardType {
    override val types = setOf("energy-usage-graph")
    override val specs = mapOf("energy-usage-graph" to """{"keys": ["title", "expand_legend", "show_legend", "combine_sources"], "superfluous": ["collection_key"],
        "partial": {"title": {"en": "No total chip", "de": "Ohne Summen-Chip"}, "combine_sources": {"en": "Sources of one kind are always combined", "de": "Quellen einer Art immer zusammengefasst"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    private fun col(name: String, def: Int): Int = Theme.color(name, def)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val chart = SeriesChart(ctx).apply { autoHeightDp = 250; unit = "kWh" }
        val legend = StatsUtil.legend(ctx)
        val root = StatsUtil.frame(ctx, card, chart, legend)
        val showLegend = card.optBoolean("show_legend", true)
        var tries = 0
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                val c = EnergyData.consumption(d)
                val hasBat = d.series.containsKey("to_battery") || d.series.containsKey("from_battery")
                val solar = col("energy-solar-color", 0xFFFF9800.toInt())
                val gridIn = col("energy-grid-consumption-color", 0xFF488FC2.toInt())
                val gridOut = col("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt())
                val batOut = col("energy-battery-out-color", 0xFF4DB6AC.toInt())
                val batIn = col("energy-battery-in-color", 0xFFF06292.toInt())
                fun pts(m: Map<Long, Double>?, neg: Boolean = false) = d.timestamps.map { t -> doubleArrayOf(t.toDouble(), (m?.get(t) ?: 0.0).let { if (neg) -it else it }) }
                val list = ArrayList<SeriesChart.Series>(); val leg = ArrayList<Pair<String, Int>>()
                fun add(key: String, name: String, color: Int, m: Map<Long, Double>?, neg: Boolean = false) {
                    list += SeriesChart.Series(key, name, color, pts(m, neg), bar = true, barMs = EnergyData.statMs(), stack = true)
                    leg += name to color
                }
                // stackOrder: to_battery, to_grid, used_solar, Batterie, Netz
                // Batterie-Reihen tragen in HA den Statistiknamen (statLabels/getStatisticLabel)
                fun statName(type: String, key: String, def: String): String = Energy.sources(prefsOf(p) ?: JSONObject()).firstOrNull { it.optString("type") == type }
                    ?.optString(key)?.let { id -> p.state(id)?.let { Ha.friendly(it, id) } ?: Registry.registryName(id) } ?: def
                if (d.series.containsKey("to_battery")) add("to_battery", statName("battery", "stat_energy_to", I18n.s(R.string.txt_battery_charged)), batIn, d.series["to_battery"], true)
                if (d.series.containsKey("to_grid")) add("to_grid", I18n.s(R.string.txt_exported_to_grid), gridOut, d.series["to_grid"], true)
                if (d.series.containsKey("solar")) add("used_solar", I18n.s(R.string.txt_solar), solar, c.perT["used_solar"])
                if (d.series.containsKey("from_battery")) add("used_battery", statName("battery", "stat_energy_from", I18n.s(R.string.txt_battery)), batOut, c.perT["used_battery"])
                if (d.series.containsKey("from_grid")) add("from_grid", I18n.s(R.string.txt_grid), gridIn, if (hasBat) c.perT["used_grid"] else d.series["from_grid"])
                val day0 = EnergyData.dayStart()
                chart.t0 = day0; chart.t1 = EnergyData.periodEnd()
                // no-data nur ohne Datenpunkte; nur Nullwerte: Achse 0–1 wie ECharts
                chart.message = if (d.timestamps.isEmpty()) (I18n.s(R.string.txt_there_is_no_data_to_show)) else null
                val allZero = list.all { s -> s.pts.all { it[1] == 0.0 } }
                chart.minY = if (allZero) 0.0 else null; chart.maxY = if (allZero) 1.0 else null
                chart.series = list
                if (showLegend) StatsUtil.setLegend(legend, leg) else legend.visibility = View.GONE
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}

/**
 * hui-energy-solar-graph-card: Erzeugung je Solarquelle und Stunde als Balken (--energy-solar-color), Prognose
 * (energy/solar_forecast, wh_hours in kWh, Stundenmitte) als gestrichelte Linie; Kopfzeile title.
 * Offen: Summen-Chip, Vergleich, Farbstufen bei mehreren Quellen.
 */
object EnergySolarGraphCardType : CardType {
    override val types = setOf("energy-solar-graph")
    override val specs = mapOf("energy-solar-graph" to """{"keys": ["title", "combine_sources"], "superfluous": ["collection_key"],
        "partial": {"title": {"en": "No total chip", "de": "Ohne Summen-Chip"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val chart = SeriesChart(ctx).apply { autoHeightDp = 190; unit = "kWh" }
        val legend = StatsUtil.legend(ctx)
        val root = StatsUtil.frame(ctx, card, chart, legend)
        val solar = Theme.color("energy-solar-color", 0xFFFF9800.toInt())
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client?.takeIf { it.ready } ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                val srcs = Energy.sources(prefs ?: return@prefs).filter { it.optString("type") == "solar" }
                if (srcs.isEmpty()) return@prefs
                val start = EnergyData.dayStart()
                val end = EnergyData.periodEnd()
                val ids = JSONArray(srcs.map { it.optString("stat_energy_from") })
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("end_time", StatsUtil.iso(end)).put("statistic_ids", ids).put("period", EnergyData.statPeriod())
                    .put("units", JSONObject().put("energy", "kWh")).put("types", JSONArray().put("change"))) { ok, msg ->
                    val res = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                    val hasForecast = srcs.any { (it.optJSONArray("config_entry_solar_forecast")?.length() ?: 0) > 0 }
                    fun ptsOf(id: String): List<DoubleArray> { val a = res.optJSONArray(id) ?: return emptyList()
                        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
                            o.optDouble("change", Double.NaN).takeIf { !it.isNaN() }?.let { doubleArrayOf(o.optDouble("start"), it) } } } }
                    // HA 2026.12 combine_sources (Standard aus): alle Solarquellen als eine Reihe „Solar“ (combineSolarSources)
                    val combine = srcs.size > 1 && EnergyData.combine(ctx, card, prefs, false)
                    val chartSrcs: List<Triple<String, String, Pair<List<DoubleArray>, JSONArray?>>> = if (combine) {
                        val sum = java.util.TreeMap<Double, Double>()
                        srcs.forEach { s -> ptsOf(s.optString("stat_energy_from")).forEach { sum[it[0]] = (sum[it[0]] ?: 0.0) + it[1] } }
                        val entries = JSONArray(); srcs.flatMap { s -> s.optJSONArray("config_entry_solar_forecast")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList() }.distinct().forEach { entries.put(it) }
                        listOf(Triple("solar", I18n.s(R.string.txt_solar), sum.map { (t, v) -> doubleArrayOf(t, v) } to entries))
                    } else srcs.map { s -> val id = s.optString("stat_energy_from")
                        Triple(id, s.optString("name").ifEmpty { null } ?: p.state(id)?.let { Ha.friendly(it, id) } ?: Registry.registryName(id) ?: id,
                            ptsOf(id) to s.optJSONArray("config_entry_solar_forecast")) }
                    fun build(fc: JSONObject?) {
                        val list = ArrayList<SeriesChart.Series>(); val leg = ArrayList<Pair<String, Int>>()
                        for ((id, name, data) in chartSrcs) {
                            val pts = data.first
                            val pn = I18n.s(R.string.energy_production, name)
                            list += SeriesChart.Series(id, pn, solar, pts, bar = true, barMs = EnergyData.statMs(), stack = true)
                            leg += pn to solar
                            // Prognose je Konfigurationseintrag, stündlich aufsummiert
                            val entries = data.second
                            if (fc != null && entries != null) {
                                val sum = java.util.TreeMap<Long, Double>()
                                for (i in 0 until entries.length()) {
                                    val wh = fc.optJSONObject(entries.optString(i))?.optJSONObject("wh_hours") ?: continue
                                    for (k in wh.keys()) {
                                        val t = HaTime.parseMs(k) ?: continue
                                        if (t < start || t > end) continue
                                        val h = t - t % 3_600_000
                                        sum[h] = (sum[h] ?: 0.0) + wh.optDouble(k)
                                    }
                                }
                                if (sum.isNotEmpty()) {
                                    val fn = I18n.s(R.string.energy_forecast, name)
                                    list += SeriesChart.Series("forecast-$id", fn, C.TEXT, sum.map { (t, v) -> doubleArrayOf((t + 1_800_000).toDouble(), v / 1000) }, dash = true)
                                    leg += fn to C.TEXT
                                }
                            }
                        }
                        chart.post {
                            chart.t0 = start; chart.t1 = end
                            val allZero = list.all { s -> s.pts.all { it[1] == 0.0 } }
                            chart.minY = if (allZero) 0.0 else null; chart.maxY = if (allZero) 1.0 else null
                            chart.series = list
                            // HA-Vergleich X2 22.11.2026: ohne Legende
                            legend.visibility = View.GONE
                        }
                    }
                    if (hasForecast) c.request(JSONObject().put("type", "energy/solar_forecast")) { ok2, m2 -> build(if (ok2) m2.optJSONObject("result") else null) }
                    else build(null)
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}
