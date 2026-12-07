package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.max

/**
 * Energie-Einstellungen (WS energy/get_prefs) für Energie-Badges und -Karten; zwischengespeichert (10 min).
 * Rechenwege wie data/energy.ts (getPowerFromState, computeTotalFlowRate).
 */
object Energy {
    private val main = Handler(Looper.getMainLooper())
    private var prefs: JSONObject? = null
    private var at = 0L
    private var loading = false
    private var loadAt = 0L
    private val waiting = ArrayList<(JSONObject?) -> Unit>()

    fun prefs(p: Panel, cb: (JSONObject?) -> Unit) {
        prefs?.let { if (System.currentTimeMillis() - at < 10 * 60 * 1000) { cb(it); return } }
        waiting += cb
        if (loading && System.currentTimeMillis() - loadAt < 10_000) return
        loading = true; loadAt = System.currentTimeMillis()
        val id = p.client?.request(JSONObject().put("type", "energy/get_prefs")) { ok, msg ->
            main.post {
                loading = false
                if (ok) { prefs = msg.optJSONObject("result"); at = System.currentTimeMillis() }
                val w = waiting.toList(); waiting.clear(); w.forEach { it(prefs) }
            }
        } ?: -1
        if (id < 0) { loading = false; val w = waiting.toList(); waiting.clear(); w.forEach { it(null) } }
    }

    fun sources(prefs: JSONObject): List<JSONObject> {
        val a = prefs.optJSONArray("energy_sources") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /** hasCombinableEnergySources: eine Quellenart (ggf. aus [types]) ist mehrfach eingerichtet. */
    fun hasCombinable(prefs: JSONObject, types: Set<String>? = null): Boolean {
        val t = sources(prefs).map { it.optString("type") }.filter { types == null || it in types }
        return t.toSet().size < t.size
    }

    /** Leistungsquellen (solar, home, grid, battery) mit stat_rate, für das Abo. */
    fun rateIds(prefs: JSONObject, types: Set<String>): List<String> =
        sources(prefs).filter { it.optString("type") in types }.mapNotNull { it.optString("stat_rate").ifEmpty { null } }

    private fun si(v: Double, unit: String): Double = when {
        unit.length > 1 && unit[0] == 'k' -> v * 1e3
        unit.length > 1 && unit[0] == 'M' -> v * 1e6
        unit.length > 1 && unit[0] == 'G' -> v * 1e9
        unit.length > 1 && unit[0] == 'm' && unit != "min" -> v / 1e3
        else -> v
    }

    /** getPowerFromState: Wert in W (SI-Vorsatz der Einheit), sonst null. */
    fun power(p: Panel, id: String): Double? {
        val st = p.state(id) ?: return null
        val v = st.state.toDoubleOrNull() ?: return null
        return si(v, st.attrs.optString("unit_of_measurement"))
    }

    /** hui-power-total-badge _computeTotalPower */
    fun totalPower(p: Panel, prefs: JSONObject): Double {
        val src = sources(prefs)
        src.firstOrNull { it.optString("type") == "home" && it.optString("stat_rate").isNotEmpty() }?.let { h ->
            power(p, h.optString("stat_rate"))?.let { return max(0.0, it) }
        }
        var solar = 0.0; var fromGrid = 0.0; var toGrid = 0.0; var fromBat = 0.0; var toBat = 0.0
        for (s in src) {
            val id = s.optString("stat_rate").ifEmpty { null } ?: continue
            val v = power(p, id) ?: 0.0
            when (s.optString("type")) {
                "solar" -> if (v > 0) solar += v
                "grid" -> if (v > 0) fromGrid += v else if (v < 0) toGrid += abs(v)
                "battery" -> if (v > 0) fromBat += v else if (v < 0) toBat += abs(v)
            }
        }
        return max(0.0, fromGrid + solar + fromBat - toGrid - toBat)
    }

    private val FLOW = mapOf("m³/h" to 1000.0 / 60, "m³/min" to 1000.0, "m³/s" to 60000.0, "ft³/min" to 28.316846592,
        "L/h" to 1.0 / 60, "L/min" to 1.0, "L/s" to 60.0, "gal/h" to 3.785411784 / 60, "gal/min" to 3.785411784,
        "gal/d" to 3.785411784 / 1440, "mL/s" to 60.0 / 1000)

    /** computeTotalFlowRate: Summe in der Einheit der ersten Quelle. */
    fun totalFlow(p: Panel, prefs: JSONObject, type: String): Pair<Double, String> {
        var unit: String? = null; var total = 0.0
        for (s in sources(prefs)) {
            if (s.optString("type") != type) continue
            val st = p.state(s.optString("stat_rate").ifEmpty { null } ?: continue) ?: continue
            var v = st.state.toDoubleOrNull() ?: continue
            if (v < 0) v = 0.0
            val u = st.attrs.optString("unit_of_measurement").ifEmpty { null } ?: continue
            if (unit == null) { unit = u; total += v; continue }
            if (u == unit) { total += v; continue }
            val sf = FLOW[u]; val tf = FLOW[unit]
            total += if (sf != null && tf != null) v * sf / tf else v
        }
        return max(0.0, total) to (unit ?: "")
    }

    /** computeEnergyLabel: eigener Name, sonst Gerätename, sonst Name der Entität bzw. Statistik. */
    fun label(p: Panel, id: String, custom: String?): String =
        custom?.ifEmpty { null } ?: Registry.device(id) ?: p.state(id)?.let { Ha.friendly(it, id) } ?: Registry.registryName(id) ?: id

    /** formatNumber mit genau einer Nachkommastelle (min/max 1). */
    fun fmt1(v: Double): String = NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }.format(v)

    /** formatNumberWithUnit mit maximumFractionDigits. */
    fun fmt(v: Double, unit: String, maxFrac: Int): String {
        val nf = NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = maxFrac; minimumFractionDigits = 0 }
        return if (unit.isEmpty()) nf.format(v) else "${nf.format(v)} $unit"
    }
}
