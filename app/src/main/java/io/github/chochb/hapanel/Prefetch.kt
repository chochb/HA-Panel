package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Vorladen: Antworten von HA-Anfragen (Verlauf, Statistik, Aktivität, Medien …) je Schlüssel zwischenspeichern.
 * Beim Öffnen werden sie sofort gezeigt; ist der Stand älter als die halbe Gültigkeit, wird im Hintergrund
 * nachgeladen (für das nächste Öffnen). Vorladen läuft über eine Warteschlange mit Abstand, damit HA und das
 * Display nicht auf einmal belastet werden.
 */
object Prefetch {
    private class Entry(val at: Long, val ok: Boolean, val msg: JSONObject)
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Entry>?) = size > 300
    }
    private val inflight = HashMap<String, MutableList<(Boolean, JSONObject) -> Unit>>()
    private val queue = ArrayDeque<() -> Unit>()
    private var draining = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    const val TTL = 5 * 60_000L

    fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** Anfrage über den Zwischenspeicher; payload wird erst beim tatsächlichen Senden erzeugt (aktuelle Zeiten). */
    fun request(c: HaClient, key: String, ttl: Long = TTL, payload: () -> JSONObject, cb: (Boolean, JSONObject) -> Unit) {
        val now = System.currentTimeMillis()
        val e = synchronized(cache) { cache[key] }
        if (e != null && now - e.at < ttl) {
            cb(e.ok, e.msg)
            if (now - e.at > ttl / 2) send(c, key, payload) { _, _ -> }
            return
        }
        send(c, key, payload, cb)
    }

    /** Nur in den Speicher laden (Warteschlange), ohne Rückruf. */
    fun warm(c: HaClient, key: String, ttl: Long = TTL, payload: () -> JSONObject) {
        val e = synchronized(cache) { cache[key] }
        if (e != null && System.currentTimeMillis() - e.at < ttl / 2) return
        enqueue { send(c, key, payload) { _, _ -> } }
    }

    fun clear() = synchronized(cache) { cache.clear() }

    private fun send(c: HaClient, key: String, payload: () -> JSONObject, cb: (Boolean, JSONObject) -> Unit) {
        synchronized(inflight) {
            inflight[key]?.let { it += cb; return }
            inflight[key] = mutableListOf(cb)
        }
        val id = c.request(payload()) { ok, msg ->
            if (ok) synchronized(cache) { cache[key] = Entry(System.currentTimeMillis(), true, msg) }
            val cbs = synchronized(inflight) { inflight.remove(key) } ?: emptyList()
            cbs.forEach { it(ok, msg) }
        }
        if (id < 0) synchronized(inflight) { inflight.remove(key) }
    }

    private fun enqueue(f: () -> Unit) {
        queue.addLast(f)
        if (!draining) { draining = true; main.post(drain) }
    }

    private val drain: Runnable = object : Runnable {
        override fun run() {
            val f = queue.removeFirstOrNull()
            if (f == null) { draining = false; return }
            f()
            main.postDelayed(this, 120)
        }
    }

    // ------------------------------------------------------------ Detail-Dialog

    /** Daten des Detail-Dialogs einer Entität vorladen: Verlauf bzw. Statistik, Aktivität, Medien. */
    fun entity(p: Panel, id: String) {
        val c = p.client ?: return
        val st = p.state(id) ?: return
        HistoryChart.warm(p, id)
        if (MoreInfo.showsLogbook(p, id)) warm(c, "logbook|$id") { logbookPayload(id) }
        if (Ha.domain(id) == "media_player") enqueue { MediaExtras.prefetch(p, id) }
        if (st.state == "unavailable") return
    }

    fun logbookPayload(id: String): JSONObject {
        val now = System.currentTimeMillis()
        return JSONObject().put("type", "logbook/get_events").put("start_time", iso(now - 86_400_000L))
            .put("end_time", iso(now)).put("entity_ids", JSONArray().put(id))
    }

    /** Alle Entitäten einer Ansicht (Konfiguration) vorladen. */
    fun view(p: Panel, view: JSONObject?) {
        if (view == null) return
        val ids = LinkedHashSet<String>()
        Visibility.collectEntities(view, ids)
        for (id in ids) entity(p, id)
    }
}
