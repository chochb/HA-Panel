package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Dynamische Strompreise (m3-cards 2.20, shared/dynamic-prices.ts, #170): Tibber, Nord Pool, EPEX Spot, aWATTar & Co. als
 * Liste im Attribut eines Sensors oder in einer Dienst-Antwort. Jeder schreibt sie anders, hier wird alles zu Slots
 * (Beginn, Ende, Preis). Rein rechnend, ohne Android, damit testbar.
 */
object M3DynamicPrices {
    data class Slot(val start: Long, val end: Long, val price: Double)
    data class Window(val start: Long, val end: Long, val average: Double, val index: Int, val count: Int)
    class Rule(val fixed: Boolean, val percent: Double? = null, val cheapBelow: Double? = null, val expensiveAbove: Double? = null)

    const val HOUR = 3_600_000L
    const val DAY = 86_400_000L
    const val DEFAULT_LEVEL_PERCENT = 10.0

    private val START_KEYS = listOf("startsAt", "start", "start_time", "starts_at", "from", "time", "datetime", "date")
    private val END_KEYS = listOf("endsAt", "end", "end_time", "ends_at", "till", "to")
    private val PRICE_KEYS = listOf("total", "price", "value", "price_per_kwh", "price_ct_per_kwh", "marketprice", "electricity_price")
    val TODAY_ATTRIBUTES = listOf("raw_today", "today", "prices_today", "data", "prices", "forecast")
    val TOMORROW_ATTRIBUTES = listOf("raw_tomorrow", "tomorrow", "prices_tomorrow")

    private fun pick(o: JSONObject, first: String?, keys: List<String>): Any? {
        if (first != null && o.has(first) && !o.isNull(first)) return o.opt(first)
        for (k in keys) if (o.has(k) && !o.isNull(k)) return o.opt(k)
        return null
    }

    private fun toTime(v: Any?): Long? = when (v) {
        is Number -> v.toDouble().let { if (it < 1e12) (it * 1000).toLong() else it.toLong() }
        is String -> HaTime.parseMs(v.trim())
        else -> null
    }

    private fun toNumber(v: Any?): Double? = when (v) {
        is Number -> v.toDouble().takeIf { it.isFinite() }
        is String -> v.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }
        else -> null
    }

    /**
     * Eine Liste zu Slots. Objekte mit Beginn und Preis, oder nackte Zahlen (Nord Pools `today`), die gleichmäßig über den
     * Tag ab [dayStart] verteilt werden. Ein Slot ohne Ende läuft bis zum Beginn des nächsten, der letzte so lang wie die anderen.
     */
    fun parseList(list: JSONArray?, dayStart: Long, priceKey: String? = null, startKey: String? = null): List<Slot> {
        if (list == null || list.length() == 0) return emptyList()
        val items = (0 until list.length()).map { if (list.isNull(it)) null else list.opt(it) }
        if (items.all { it == null || it is Number }) {
            val step = DAY.toDouble() / items.size
            return items.mapIndexedNotNull { i, v -> (v as? Number)?.toDouble()?.takeIf { it.isFinite() }?.let {
                Slot(dayStart + (i * step).toLong(), dayStart + ((i + 1) * step).toLong(), it) } }
        }
        val raw = items.mapNotNull { it as? JSONObject }.mapNotNull { o ->
            val s = toTime(pick(o, startKey, START_KEYS)) ?: return@mapNotNull null
            val pr = toNumber(pick(o, priceKey, PRICE_KEYS)) ?: return@mapNotNull null
            Triple(s, toTime(pick(o, null, END_KEYS)), pr)
        }.sortedBy { it.first }
        val steps = raw.zipWithNext { a, b -> b.first - a.first }.filter { it > 0 }
        val step = steps.minOrNull() ?: HOUR
        return raw.mapIndexed { i, (s, e, pr) -> Slot(s, if (e != null && e > s) e else raw.getOrNull(i + 1)?.first ?: (s + step), pr) }
    }

    /** Slots in Beginn-Reihenfolge, einer je Beginn; eine spätere Liste gewinnt. */
    fun merge(vararg lists: List<Slot>): List<Slot> {
        val by = LinkedHashMap<Long, Slot>()
        for (l in lists) for (s in l) by[s.start] = s
        return by.values.sortedBy { it.start }
    }

    fun midnight(t: Long, addDays: Int = 0): Long = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, addDays) }.timeInMillis

    /** Attribute eines Preissensors zu Slots: heutige und morgige Liste. */
    fun fromAttributes(attrs: JSONObject?, now: Long, todayAttr: String? = null, tomorrowAttr: String? = null, priceKey: String? = null, startKey: String? = null): List<Slot> {
        if (attrs == null) return emptyList()
        fun first(names: List<String>, own: String?): JSONArray? {
            for (n in listOfNotNull(own) + names) { val v = attrs.optJSONArray(n); if (v != null && v.length() > 0) return v }
            return null
        }
        return merge(parseList(first(TODAY_ATTRIBUTES, todayAttr), midnight(now), priceKey, startKey),
            parseList(first(TOMORROW_ATTRIBUTES, tomorrowAttr), midnight(now, 1), priceKey, startKey))
    }

    /** Dienst-Antwort (tibber.get_prices, nordpool.get_prices_for_date …): die erste Liste, die sich als Preise liest, egal wie tief. */
    fun fromResponse(response: Any?, now: Long, priceKey: String? = null, startKey: String? = null): List<Slot> {
        fun walk(v: Any?, depth: Int): List<Slot> {
            if (depth > 6) return emptyList()
            return when (v) {
                is JSONArray -> parseList(v, midnight(now), priceKey, startKey)
                is JSONObject -> { for (k in v.keys()) { val r = walk(v.opt(k), depth + 1); if (r.isNotEmpty()) return r }; emptyList() }
                else -> emptyList()
            }
        }
        return walk(response, 0)
    }

    /** 15-Minuten-Preise zu Stunden: Mittel der Slots jeder Stunde. */
    fun toHourly(slots: List<Slot>): List<Slot> {
        val by = sortedMapOf<Long, MutableList<Double>>()
        for (s in slots) { val k = Calendar.getInstance().apply { timeInMillis = s.start; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
            by.getOrPut(k) { mutableListOf() } += s.price }
        return by.map { (k, ps) -> Slot(k, k + HOUR, ps.average()) }
    }

    fun isSubHourly(slots: List<Slot>) = slots.any { it.end - it.start < HOUR - 1000 }

    /** Was eine Ansicht zeigt: ein Kalendertag, oder 24 h ab der laufenden Stunde (next_24h). */
    fun view(slots: List<Slot>, view: String, now: Long): List<Slot> {
        val from: Long; val to: Long
        if (view == "next_24h") { from = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis; to = from + DAY }
        else { val add = if (view == "tomorrow") 1 else 0; from = midnight(now, add); to = midnight(now, add + 1) }
        return slots.filter { it.start in from until to }
    }

    fun slotAt(slots: List<Slot>, now: Long) = slots.indexOfFirst { it.start <= now && now < it.end }

    fun average(slots: List<Slot>): Double? = if (slots.isEmpty()) null else slots.sumOf { it.price } / slots.size

    /** cheap, average, expensive; unter null immer negative (man bekommt Geld). */
    fun level(price: Double, avg: Double?, rule: Rule): String {
        if (price < 0) return "negative"
        if (rule.fixed) {
            if (rule.cheapBelow != null && price <= rule.cheapBelow) return "cheap"
            if (rule.expensiveAbove != null && price >= rule.expensiveAbove) return "expensive"
            return "average"
        }
        if (avg == null) return "average"
        val band = Math.abs(avg) * ((rule.percent ?: DEFAULT_LEVEL_PERCENT) / 100)
        return when { price <= avg - band -> "cheap"; price >= avg + band -> "expensive"; else -> "average" }
    }

    /** Das günstigste (oder teuerste) Fenster aus [hours] Stunden am Stück unter den Slots, die bis [from] nicht vorbei sind. */
    fun bestWindow(slots: List<Slot>, hours: Double, from: Long, cheapest: Boolean = true): Window? {
        if (!(hours > 0) || slots.isEmpty()) return null
        val firstOpen = slots.indexOfFirst { it.end > from }; if (firstOpen < 0) return null
        val step = (slots[0].end - slots[0].start).takeIf { it > 0 } ?: HOUR
        val count = Math.max(1, Math.round(hours * HOUR / step).toInt())
        var best: Window? = null
        var i = firstOpen
        while (i + count <= slots.size) {
            val run = slots.subList(i, i + count)
            // eine Lücke in den Daten bricht das Fenster: es wären nicht [hours] am Stück
            if (run.last().end - run.first().start <= count * step + 1000) {
                val avg = run.sumOf { it.price } / count
                if (best == null || (if (cheapest) avg < best.average else avg > best.average)) best = Window(run.first().start, run.last().end, avg, i, count)
            }
            i++
        }
        return best
    }

    /** Ab [index]: bis wann der Preis auf derselben Stufe bleibt; null, wenn bis zum Ende der Daten. */
    fun levelRunEnd(slots: List<Slot>, levels: List<String>, index: Int): Long? {
        if (index < 0 || index >= slots.size) return null
        var i = index
        while (i + 1 < slots.size && levels[i + 1] == levels[index] && slots[i + 1].start == slots[i].end) i++
        return if (i + 1 < slots.size) slots[i].end else null
    }

    /** Anzeige: €/kWh als Cent, sonst wie geliefert. Ohne Einheit (Dienst) aus der Größe: ≤ 5 je kWh, ≥ 20 je MWh. */
    fun displayUnit(sensorUnit: String?, factor: Double?, unit: String?, slots: List<Slot>? = null): Pair<Double, String> {
        val u = (sensorUnit ?: "").trim()
        val perKwh = u.replace(Regex("\\s*/\\s*kwh$", RegexOption.IGNORE_CASE), "")
        var auto = if (Regex("^(eur|€)$", RegexOption.IGNORE_CASE).matches(perKwh)) 100.0 to "ct" else 1.0 to perKwh.ifEmpty { u }
        if (u.isEmpty() && !slots.isNullOrEmpty()) {
            val top = slots.maxOf { Math.abs(it.price) }
            if (top <= 5) auto = 100.0 to "ct" else if (top >= 20) auto = 0.1 to "ct"
        }
        return (factor ?: auto.first) to (unit ?: auto.second)
    }

    /** So viele Stellen, dass Cent 19,8 und Euro 0,198 lesen. */
    fun defaultDecimals(slots: List<Slot>, factor: Double): Int {
        val avg = average(slots) ?: return 1
        return if (Math.abs(avg * factor) < 5) 3 else 1
    }
}
