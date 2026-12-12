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
    private val rings = HashMap<String, ArrayDeque<Pair<Long, Float>>>()

    @Synchronized
    fun add(kind: String, v: Float) {
        val r = rings.getOrPut(kind) { ArrayDeque() }
        val now = System.currentTimeMillis()
        val last = r.lastOrNull()
        if (last != null && last.second == v) return
        if (last != null && now - last.first < MIN_GAP_MS) r.removeLast()
        r.addLast(now to v)
        while (r.size > MAX) r.removeFirst()
        AppLog.debug("Sensor $kind $v")
    }

    @Synchronized
    fun json(): JSONObject {
        val o = JSONObject()
        for ((k, r) in rings) o.put(k, JSONArray().apply { r.forEach { (t, v) -> put(JSONArray().put(t / 1000.0).put(v.toDouble())) } })
        return o
    }
}
