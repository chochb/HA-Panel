package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Rechnung der power-flow-card-plus (flixlix/flixlix-cards, packages/shared/src/card-state, Stand 0.6.x) ohne Android:
 * Messwerte lesen (W/kW/MW, mehrere Entitäten mit „|“ addiert), Richtungen trennen, Flüsse in der Reihenfolge des
 * HA-Energie-Dashboards verteilen (solve.ts), Punktdauer je Linie (flows.ts) und Werte formatieren (format.ts).
 */
object PowerFlow {
    const val MAX_FLOW_RATE = 6.0
    const val MIN_FLOW_RATE = 0.75
    const val MIN_EXPECTED = 0.01
    const val MAX_EXPECTED = 2000.0
    const val KILO = 1000.0
    const val MEGA = 1_000_000.0
    const val FIXED_DURATION = 1.66
    const val REFERENCE_LINE = 175.0
    const val THIN = "\u2009"

    /** Zahl wie isNumberValue (parseFloat und Number beide gültig). */
    fun num(s: String?): Double? {
        val t = s?.trim() ?: return null
        if (t.isEmpty()) return null
        return t.toDoubleOrNull()?.takeIf { !it.isNaN() }
    }

    fun ids(entity: String?): List<String> = entity?.split("|")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    /** Faktor einer Leistungs-/Energieeinheit zu W bzw. Wh (unit-prefix.ts), null = keine W/Wh-Einheit. */
    fun unitFactor(unit: String): Double? {
        val m = Regex("^(.?)Wh?$").find(unit) ?: return null
        return when (m.groupValues[1]) {
            "" -> 1.0; "m" -> 1e-3; "k", "K" -> 1e3; "M" -> 1e6; "G" -> 1e9; "T" -> 1e12; "P" -> 1e15; "E" -> 1e18; "Z" -> 1e21; "Y" -> 1e24
            else -> null
        }
    }

    /** Summe der Zustände (alle Teile müssen Zahlen sein), sonst null (getEntityState). */
    fun state(src: StateSource, entity: String?): Double? {
        val list = ids(entity)
        if (list.isEmpty()) return null
        var sum = 0.0
        for (id in list) sum += num(src.state(id)?.state) ?: return null
        return sum
    }

    /** Leistung in W: Summe × Faktor der Einheit der ersten Entität (getEntityStateWatts). */
    fun watts(src: StateSource, entity: String?): Double? {
        val v = state(src, entity) ?: return null
        val unit = ids(entity).firstOrNull()?.let { src.state(it)?.attrs?.optString("unit_of_measurement") } ?: ""
        return v * (unitFactor(unit) ?: 1.0)
    }

    fun tolerate(v: Double, tol: Double): Double = when {
        v == 0.0 -> 0.0
        tol <= 0 -> v
        abs(v) >= tol -> v
        else -> 0.0
    }

    class Totals(
        val gridImport: Double, val gridExport: Double, val solar: Double,
        val batteryCharge: Double, val batteryDischarge: Double, val measuredHome: Double?, val nonFossilFraction: Double,
    )

    class Flows(
        val solarToHome: Double, val solarToBattery: Double, val solarToGrid: Double, val gridToHome: Double,
        val gridToBattery: Double, val batteryToHome: Double, val batteryToGrid: Double,
    ) {
        val home get() = solarToHome + batteryToHome + gridToHome
        val total get() = gridToHome + solarToHome + solarToGrid + solarToBattery + batteryToHome + gridToBattery + batteryToGrid
    }

    private val MISSING = mapOf(
        "battery_hub" to setOf("solarToHome", "solarToGrid", "gridToHome"),
        "isolated_battery" to setOf("gridToBattery", "batteryToGrid"),
    )

    fun hasWire(topology: String, flow: String) = flow !in (MISSING[topology] ?: emptySet())

    /** solve.ts: Quellen (Netz, Solar, Akku) nacheinander auf Senken (Akku, Netz, Haus) verteilen. */
    fun solve(t: Totals, topology: String = "standard"): Flows {
        if (topology == "battery_hub") {
            val f = solve(t, "standard")
            return Flows(0.0, f.solarToBattery + f.solarToHome + f.solarToGrid, 0.0, 0.0, f.gridToBattery + f.gridToHome,
                f.batteryToHome + f.solarToHome + f.gridToHome, f.batteryToGrid + f.solarToGrid)
        }
        val src = doubleArrayOf(t.gridImport, t.solar, t.batteryDischarge) // grid, solar, battery
        val sink = doubleArrayOf(t.batteryCharge, t.gridExport, max(t.gridImport + t.solar + t.batteryDischarge - t.gridExport - t.batteryCharge, 0.0)) // battery, grid, home
        val out = HashMap<String, Double>()
        fun step(flow: String, s: Int, k: Int, cap: Double = Double.POSITIVE_INFINITY) {
            if (!hasWire(topology, flow)) return
            val a = max(0.0, min(min(src[s], sink[k]), cap))
            src[s] -= a; sink[k] -= a; out[flow] = (out[flow] ?: 0.0) + a
        }
        step("gridToBattery", 0, 0, max(0.0, src[0] - sink[2]))
        step("solarToBattery", 1, 0)
        step("solarToGrid", 1, 1)
        step("batteryToGrid", 2, 1)
        step("gridToBattery", 0, 0)
        step("solarToHome", 1, 2)
        step("batteryToHome", 2, 2)
        step("gridToHome", 0, 2)
        fun g(k: String) = out[k] ?: 0.0
        return Flows(g("solarToHome"), g("solarToBattery"), g("solarToGrid"), g("gridToHome"), g("gridToBattery"), g("batteryToHome"), g("batteryToGrid"))
    }

    /** Werte der Kartenkonfiguration mit Standardwerten (setConfig + defaultValues). */
    class Cfg(val card: JSONObject) {
        private fun d(k: String, def: Double): Double = when (val v = card.opt(k)) { is Number -> v.toDouble(); is String -> num(v) ?: def; else -> def }
        private fun dn(k: String): Double? = when (val v = card.opt(k)) { is Number -> v.toDouble(); is String -> num(v); else -> null }
        val minFlow = d("min_flow_rate", MIN_FLOW_RATE)
        val maxFlow = d("max_flow_rate", MAX_FLOW_RATE)
        val minExpected = d("min_expected_power", MIN_EXPECTED)
        val maxExpected = d("max_expected_power", MAX_EXPECTED)
        val baseDecimals = d("base_decimals", 0.0).toInt()
        val kiloDecimals = d("kilo_decimals", 1.0).toInt()
        val megaDecimals = dn("mega_decimals")?.toInt()
        val kiloThreshold = d("kilo_threshold", KILO)
        val megaThreshold = d("mega_threshold", MEGA)
        val keepZeros = card.optBoolean("keep_trailing_zeros", false)
        val model: String = card.optString("flow_rate_model").takeIf { it in setOf("duration", "speed", "relative") }
            ?: if (card.opt("use_new_flow_rate_model") == false) "relative" else "duration"
        val zeroLines: JSONObject = card.optJSONObject("display_zero_lines") ?: JSONObject()
        val zeroMode: String = zeroLines.optString("mode", "show").ifEmpty { "show" }
        val transparency = when (val v = zeroLines.opt("transparency")) { is Number -> v.toDouble(); is String -> num(v) ?: 50.0; else -> 50.0 }
        val clickable = card.opt("clickable_entities") != false
        val topology: String = card.optString("topology", "standard").takeIf { it in setOf("standard", "battery_hub", "isolated_battery") } ?: "standard"
    }

    /** Sekunden je 175 px Linie (flowRate). */
    fun flowRate(c: Cfg, value: Double, total: Double): Double {
        val r = when (c.model) {
            "speed" -> {
                val slowest = 1 / max(c.maxFlow, 0.01); val fastest = 1 / max(c.minFlow, 0.01)
                val p = ((value - c.minExpected) / (c.maxExpected - c.minExpected)).coerceIn(0.0, 1.0)
                1 / (slowest + p * (fastest - slowest))
            }
            "relative" -> { val den = if (total > 0) total else if (value > 0) value else 1.0; c.maxFlow - value / den * (c.maxFlow - c.minFlow) }
            else -> if (value > c.maxExpected) c.minFlow else (value - c.minExpected) * (c.minFlow - c.maxFlow) / (c.maxExpected - c.minExpected) + c.maxFlow
        }
        return if (r.isFinite()) r else c.maxFlow
    }

    /** calculate_flow_rate: Zahl = feste Dauer, false = 1,66 s, sonst berechnet. */
    fun configured(calc: Any?, rate: Double): Double = when (calc) {
        is Number -> calc.toDouble()
        false -> FIXED_DURATION
        else -> if (rate != 0.0) rate else FIXED_DURATION
    }

    /** Dauer eines Punkts über eine Linie der Länge [px] (wurzelförmig, damit kurze Linien nicht kriechen). */
    fun lineDuration(secondsPerReference: Double, px: Double): Double = secondsPerReference * sqrt(max(px, 1.0) / REFERENCE_LINE)

    class Fmt(val unit: String? = null, val whiteSpace: Boolean? = null, val decimals: Int? = null, val negative: Boolean = false, val reading: Boolean = false)

    /** displayValue (format.ts): null → „0 W“, Text bleibt Text, sonst W/kW/MW nach Schwellen. */
    fun format(c: Cfg, value: Any?, o: Fmt = Fmt(), locale: Locale = Locale.getDefault(), energy: Boolean = false): String {
        val ws = if (o.whiteSpace == false) "" else THIN
        val base = if (energy) "Wh" else "W"
        val v: Double = when (value) {
            null -> return "0$ws${o.unit ?: base}"
            is Number -> value.toDouble()
            is String -> if (value.isEmpty()) return "0$ws${o.unit ?: base}" else num(value) ?: return value
            else -> return value.toString()
        }
        val divisor: Double; val unit: String; val decs: Int?; val fallback: Int
        if (o.unit != null) {
            divisor = (if (o.reading) unitFactor(o.unit) else null) ?: 1.0
            unit = o.unit
            decs = when (divisor) { 1.0 -> c.baseDecimals; 1000.0 -> c.kiloDecimals; 1_000_000.0 -> c.megaDecimals; else -> null }
            fallback = if (divisor == 1.0) 0 else 2
        } else if (abs(v) >= c.megaThreshold) { divisor = 1e6; unit = "M$base"; decs = c.megaDecimals; fallback = 2 }
        else if (abs(v) >= c.kiloThreshold) { divisor = 1e3; unit = "k$base"; decs = c.kiloDecimals; fallback = 2 }
        else { divisor = 1.0; unit = base; decs = c.baseDecimals; fallback = 0 }
        val dd = (o.decimals ?: decs ?: fallback).coerceIn(0, 20)
        var x = Math.round(v / divisor * Math.pow(10.0, dd.toDouble())) / Math.pow(10.0, dd.toDouble())
        if (!o.negative) x = abs(x)
        val nf = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = dd; minimumFractionDigits = if (c.keepZeros) dd else 0 }
        return nf.format(if (x == 0.0) 0.0 else x) + ws + (o.unit?.ifEmpty { null } ?: unit)
    }

    /** Alle Entitäten der Karte (für Abo und Neuzeichnen). */
    fun watched(card: JSONObject): Set<String> {
        val out = LinkedHashSet<String>()
        val e = card.optJSONObject("entities") ?: return out
        fun add(v: Any?) {
            when (v) {
                is String -> out += ids(v).filter { it.contains('.') }
                is JSONObject -> { add(v.opt("consumption")); add(v.opt("production")) }
            }
        }
        fun node(o: JSONObject?) {
            o ?: return
            add(o.opt("entity")); add(o.opt("state_of_charge"))
            o.optJSONObject("secondary_info")?.let { add(it.opt("entity")) }
            o.optJSONObject("power_outage")?.let { add(it.opt("entity")); add(it.opt("entity_generator")) }
            o.optJSONArray("visibility")?.let { Visibility.collectEntities(it, out) }
        }
        for (k in listOf("grid", "solar", "battery", "home", "fossil_fuel_percentage", "auxiliary")) node(e.optJSONObject(k))
        e.optJSONArray("individual")?.let { a -> for (i in 0 until a.length()) node(a.optJSONObject(i)) }
        card.optJSONArray("buttons")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("entity")?.takeIf { it.contains('.') }?.let { out += it } }
        return out
    }

    /** Farbe aus der Konfiguration: CSS-Text oder [r, g, b]. */
    fun color(v: Any?, parse: (String) -> Int?): Int? = when (v) {
        is String -> v.takeIf { it.isNotBlank() }?.let(parse)
        is JSONArray -> if (v.length() >= 3) (0xFF shl 24) or ((v.optInt(0) and 255) shl 16) or ((v.optInt(1) and 255) shl 8) or (v.optInt(2) and 255) else null
        else -> null
    }
}
