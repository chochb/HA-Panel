package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Gemeinsame Energie-Helfer der M3-Karten (shared/energy-sources.ts, ha-statistics.ts, pricing.ts). */
object M3Energy {
    private val main = Handler(Looper.getMainLooper())

    class Src(val gridFrom: List<String>, val gridTo: List<String>, val solar: List<String>, val batteryFrom: List<String>, val batteryTo: List<String>,
              val gridCost: List<String>, val comp: List<String>, val devices: List<Pair<String, String?>>, val gridRate: List<String>, val solarRate: List<String>,
              val batteryRate: List<String>, val gridFlows: List<Pair<String, String?>> = emptyList()) {
        val noDashboard get() = gridFrom.size + solar.size + batteryFrom.size == 0
    }

    private var info: JSONObject? = null; private var infoAt = 0L

    /** energy/get_prefs + energy/info (cost_sensors) zu Quellen. */
    fun sources(p: Panel, cb: (Src?) -> Unit) {
        Energy.prefs(p) { prefs ->
            if (prefs == null) { cb(null); return@prefs }
            fun build(costs: JSONObject) {
                val flows = ArrayList<Pair<String, String?>>()  // je Netzbezug (Zähler, Kosten), split_grid 2.17
                val from = ArrayList<String>(); val to = ArrayList<String>(); val gc = ArrayList<String>(); val comp = ArrayList<String>(); val gridRate = ArrayList<String>()
                fun lst(o: JSONObject, k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
                for (g in Energy.sources(prefs).filter { it.optString("type") == "grid" }) {
                    val fl = lst(g, "flow_from") ?: g.optString("stat_energy_from").takeIf { it.isNotEmpty() }?.let { listOf(JSONObject().put("stat_energy_from", it).put("stat_cost", g.opt("stat_cost"))) } ?: emptyList()
                    val tl = lst(g, "flow_to") ?: g.optString("stat_energy_to").takeIf { it.isNotEmpty() }?.let { listOf(JSONObject().put("stat_energy_to", it).put("stat_compensation", g.opt("stat_compensation"))) } ?: emptyList()
                    for (f in fl) { val s = f.optString("stat_energy_from").ifEmpty { null } ?: continue; from += s
                        val cs = f.optString("stat_cost").takeIf { it.isNotEmpty() && it != "null" } ?: costs.optString(s).ifEmpty { null }
                        cs?.let { gc += it }; flows += s to cs }
                    for (t in tl) { val s = t.optString("stat_energy_to").ifEmpty { null } ?: continue; to += s
                        (t.optString("stat_compensation").takeIf { it.isNotEmpty() && it != "null" } ?: costs.optString(s).ifEmpty { null })?.let { comp += it } }
                    g.optString("stat_rate").takeIf { it.isNotEmpty() }?.let { gridRate += it }
                }
                fun of(type: String, k: String) = Energy.sources(prefs).filter { it.optString("type") == type }.mapNotNull { it.optString(k).ifEmpty { null } }
                val dev = prefs.optJSONArray("device_consumption")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                    .mapNotNull { d -> d.optString("stat_consumption").ifEmpty { null }?.let { it to d.optString("name").ifEmpty { null } } } } ?: emptyList()
                cb(Src(from, to, of("solar", "stat_energy_from"), of("battery", "stat_energy_from"), of("battery", "stat_energy_to"), gc, comp, dev,
                    gridRate, of("solar", "stat_rate"), of("battery", "stat_rate"), flows))
            }
            val cached = info
            if (cached != null && System.currentTimeMillis() - infoAt < 10 * 60_000) { build(cached.optJSONObject("cost_sensors") ?: JSONObject()); return@prefs }
            val id = p.client?.request(JSONObject().put("type", "energy/info")) { ok, msg ->
                main.post { if (ok) { info = msg.optJSONObject("result"); infoAt = System.currentTimeMillis() }
                    build(info?.optJSONObject("cost_sensors") ?: JSONObject()) } } ?: -1
            if (id < 0) build(JSONObject())
        }
    }

    /** Zeitraum (today, yesterday, week, month) → Start, Ende, Periode. */
    fun window(period: String): Triple<Long, Long, String> {
        val now = System.currentTimeMillis()
        val mid = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        return when (period) {
            "yesterday" -> Triple(mid.timeInMillis - 86_400_000L, mid.timeInMillis, "hour")
            "week" -> Triple(mid.apply { add(Calendar.DAY_OF_MONTH, -6) }.timeInMillis, now, "day")
            "month" -> Triple(mid.apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis, now, "day")
            else -> Triple(mid.timeInMillis, now, "hour")
        }
    }

    /** recorder/statistics_during_period (change, kWh) → Rohantwort je Statistik. */
    fun stats(p: Panel, ids: List<String>, start: Long, end: Long, period: String, types: List<String> = listOf("change"), cb: (JSONObject?) -> Unit) {
        if (end <= start) { cb(JSONObject()); return }
        if (ids.isEmpty()) { cb(JSONObject()); return }
        val c = p.client?.takeIf { it.ready } ?: run { cb(null); return }
        val id = c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start)).put("end_time", StatsUtil.iso(end))
            .put("statistic_ids", JSONArray(ids.distinct())).put("period", period).put("types", JSONArray(types)).put("units", JSONObject().put("energy", "kWh"))) { ok, msg ->
            main.post { cb(if (ok) msg.optJSONObject("result") ?: JSONObject() else null) }
        }
        if (id < 0) cb(null)
    }

    /** Summe der Änderung je Statistik. */
    fun change(p: Panel, ids: List<String>, start: Long, end: Long, period: String, cb: (Map<String, Double>?) -> Unit) =
        stats(p, ids, start, end, period) { r -> cb(r?.let { res -> ids.associateWith { id -> sumOf(res.optJSONArray(id)) } }) }

    fun dayKey(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(ms))

    fun rowStart(o: JSONObject): Long = when (val v = o.opt("start")) { is Number -> v.toLong(); is String -> (WeatherMoreInfo.parseIso(v)?.time ?: 0L); else -> 0L }

    /** fetchDaySeries: Tageswerte (change/mean/…) summiert über ids, Schlüssel yyyy-MM-dd. */
    fun daySeries(p: Panel, ids: List<String>, start: Long, end: Long, type: String, cb: (Map<String, Double>?) -> Unit) =
        stats(p, ids, start, end, "day", listOf(type)) { r ->
            if (r == null) { cb(null); return@stats }
            val out = HashMap<String, Double>()
            for (id in ids) r.optJSONArray(id)?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                if (!o.has(type) || o.isNull(type)) continue; val k = dayKey(rowStart(o)); out[k] = (out[k] ?: 0.0) + o.optDouble(type) } }
            cb(out)
        }

    /** fetchBucketSeries (2.16.0): Summe über ids je Statistik-Zeile (Beginn in ms), Periode hour/day/month. */
    fun bucketSeries(p: Panel, ids: List<String>, start: Long, end: Long, unit: String, type: String, cb: (Map<Long, Double>?) -> Unit) =
        stats(p, ids, start, end, unit, listOf(type)) { r ->
            if (r == null) { cb(null); return@stats }
            val out = HashMap<Long, Double>()
            for (id in ids) r.optJSONArray(id)?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                if (!o.has(type) || o.isNull(type)) continue; val k = rowStart(o); out[k] = (out[k] ?: 0.0) + o.optDouble(type) } }
            cb(out)
        }

    /** fetchTodayChangeSum: Änderung seit Mitternacht (volle Stunden + 5-Minuten-Werte der laufenden Stunde), je id. */
    fun todayChange(p: Panel, ids: List<String>, cb: (Map<String, Double>?) -> Unit) {
        if (ids.isEmpty()) { cb(emptyMap()); return }
        val now = System.currentTimeMillis()
        stats(p, ids, startOfDay(now), now, "day") { a -> cb(a?.let { r -> ids.associateWith { id -> r.optJSONArray(id)?.let { arr -> arr.optJSONObject(arr.length() - 1)?.optDouble("change", 0.0) } ?: 0.0 } }) }
    }

    fun startOfDay(ms: Long): Long = Calendar.getInstance().apply { timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    fun sumOf(a: JSONArray?): Double { var s = 0.0; if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> if (o.has("change") && !o.isNull("change")) s += o.optDouble("change") }; return s }

    /** resolveCurrentPrice: fixed / input_number (ct erkannt). */
    fun currentPrice(p: Panel, card: JSONObject): Double? = when (card.optString("price_source")) {
        "fixed" -> if (card.has("price")) card.optDouble("price").let { if (card.optString("price_unit") == "ct_per_kwh") it / 100 else it } else null
        "input_number" -> M3.str(card, "price_entity")?.let { p.state(it) }?.let { st -> st.state.toDoubleOrNull()?.let { raw ->
            val unit = card.optString("price_unit").ifEmpty { if (M3.unit(st).lowercase().let { u -> "ct" in u || "cent" in u || "¢" in u }) "ct_per_kwh" else "eur_per_kwh" }
            if (unit == "ct_per_kwh") raw / 100 else raw } }
        else -> null
    }

    /** resolveEffectivePrice: energy_dashboard (Standard) = Netzkosten ÷ Netzbezug im Zeitraum. */
    fun effectivePrice(p: Panel, card: JSONObject, start: Long, end: Long, cb: (Double?) -> Unit) {
        val src = card.optString("price_source")
        if (src.isNotEmpty() && src != "energy_dashboard") { cb(currentPrice(p, card)); return }
        sources(p) { s ->
            if (s == null || s.gridCost.isEmpty() || s.gridFrom.isEmpty()) { cb(null); return@sources }
            change(p, s.gridCost + s.gridFrom, start, end, "day") { m ->
                if (m == null) { cb(null); return@change }
                val cost = s.gridCost.sumOf { m[it] ?: 0.0 }; val kwh = s.gridFrom.sumOf { m[it] ?: 0.0 }
                cb(if (kwh > 0) cost / kwh else null)
            }
        }
    }

    fun currency(v: Double, cur: String = "EUR"): String = java.text.NumberFormat.getCurrencyInstance(I18n.locale).apply {
        try { currency = java.util.Currency.getInstance(cur) } catch (_: Exception) {}; maximumFractionDigits = 2 }.format(v)

    fun kwh(v: Double): String = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (v >= 100) 0 else if (v >= 10) 1 else 2 }.format(v)
}
