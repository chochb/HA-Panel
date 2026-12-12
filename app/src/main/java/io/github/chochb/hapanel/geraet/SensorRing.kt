package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Rohwerte der Sensoren (ab 3.1b7, Debug-Strategie Stufe 2): je Sensor die letzten [MAX] Änderungen mit Zeit, für den
 * Diagnose-Bericht. Fehler wie „Näherung weckt nicht“ (Int#38) lassen sich so ohne Rückfragen nachvollziehen.
 * Im Modus „ausführlich“ steht jede Änderung zusätzlich im Log.
 */
object SensorRing {
    const val MAX = 120
    private const val MIN_GAP_MS = 250L
    private const val LOG_GAP_MS = 2_000L
    private val rings = HashMap<String, ArrayDeque<Pair<Long, Float>>>()
    // ab 3.1b8: Log höchstens alle 2 s je Sensor, mit Anzahl und Spanne (XL-Lux sprang mehrmals pro Sekunde 1 ↔ 20)
    private class Agg(var at: Long = 0L, var n: Int = 0, var min: Float = Float.MAX_VALUE, var max: Float = -Float.MAX_VALUE)
    private val aggs = HashMap<String, Agg>()

    @Synchronized
    fun add(kind: String, v: Float) {
        val r = rings.getOrPut(kind) { ArrayDeque() }
        val now = System.currentTimeMillis()
        val last = r.lastOrNull()
        if (last != null && last.second == v) return
        if (last != null && now - last.first < MIN_GAP_MS) r.removeLast()
        r.addLast(now to v)
        while (r.size > MAX) r.removeFirst()
        if (!AppLog.verbose) return
        val a = aggs.getOrPut(kind) { Agg() }
        a.n++; a.min = minOf(a.min, v); a.max = maxOf(a.max, v)
        if (now - a.at < LOG_GAP_MS) return
        AppLog.debug("Sensor $kind $v" + if (a.n > 1) " (${a.n} Änderungen, ${a.min}–${a.max})" else "")
        aggs[kind] = Agg(now)
    }

    @Synchronized
    fun json(): JSONObject {
        val o = JSONObject()
        for ((k, r) in rings) o.put(k, JSONArray().apply { r.forEach { (t, v) -> put(JSONArray().put(t / 1000.0).put(v.toDouble())) } })
        return o
    }
}
