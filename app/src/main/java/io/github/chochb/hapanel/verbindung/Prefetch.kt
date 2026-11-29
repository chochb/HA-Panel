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
    /** Start laufender Anfragen: Antworten, die nach einem Verbindungsabbruch nie kommen, blockieren sonst den Schlüssel. */
    private val inflightAt = HashMap<String, Long>()
    private const val INFLIGHT_MAX = 30_000L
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
            Debug.detail(key, true, now - e.at)
            cb(e.ok, e.msg)
            if (now - e.at > ttl / 2) send(c, key, payload) { _, _ -> }
            return
        }
        if (Debug.enabled) send(c, key, payload) { ok, msg -> Debug.detail(key, false, System.currentTimeMillis() - now); cb(ok, msg) }
        else send(c, key, payload, cb)
    }

    /** Nur in den Speicher laden (Warteschlange), ohne Rückruf. */
    fun warm(c: HaClient, key: String, ttl: Long = TTL, payload: () -> JSONObject) {
        val e = synchronized(cache) { cache[key] }
        if (e != null && System.currentTimeMillis() - e.at < ttl / 2) return
        enqueue { send(c, key, payload) { _, _ -> } }
    }

    fun clear() = synchronized(cache) { cache.clear() }

    /** Neue Verbindung: Antworten der alten kommen nicht mehr – laufende Anfragen vergessen. */
    fun reset() = synchronized(inflight) { inflight.clear(); inflightAt.clear() }

    /** Alter eines gültigen Eintrags in ms, sonst null (für die Debug-Prüfung). */
    fun age(key: String, ttl: Long = TTL): Long? {
        val e = synchronized(cache) { cache[key] } ?: return null
        val a = System.currentTimeMillis() - e.at
        return if (a < ttl) a else null
    }

    /** Schlüssel der Detail-Daten einer Entität (wie [entity] sie vorlädt). */
    fun keys(p: Panel, id: String): List<String> {
        p.state(id) ?: return emptyList()
        val out = ArrayList<String>()
        out += HistoryChart.key(p, id)
        if (MoreInfo.showsLogbook(p, id)) out += "logbook|$id"
        if (Ha.domain(id) == "script") out += ScriptFields.KEY
        return out
    }

    /** Je Schlüssel: Antwort vor dem Zwischenspeichern kürzen (z. B. nur die Domäne script aus get_services). */
    val shrink = HashMap<String, (JSONObject) -> JSONObject>()

    private fun send(c: HaClient, key: String, payload: () -> JSONObject, cb: (Boolean, JSONObject) -> Unit) {
        val now = System.currentTimeMillis()
        synchronized(inflight) {
            val pending = inflight[key]
            // laufende Anfrage mitnutzen – außer sie hängt (keine Antwort nach 30 s, z. B. Verbindung getrennt)
            if (pending != null && now - (inflightAt[key] ?: 0L) < INFLIGHT_MAX) { pending += cb; return }
            inflight[key] = mutableListOf(cb); inflightAt[key] = now
        }
        val id = c.request(payload()) { ok, msg0 ->
            // große Antworten (get_services) auf das Nötige kürzen, bevor sie im Speicher landen
            val msg = if (ok) shrink[key]?.invoke(msg0) ?: msg0 else msg0
            if (ok) synchronized(cache) { cache[key] = Entry(System.currentTimeMillis(), true, msg) }
            val cbs = synchronized(inflight) { if (inflightAt[key] == now) { inflightAt.remove(key); inflight.remove(key) } else null } ?: listOf(cb)
            cbs.forEach { it(ok, msg) }
        }
        if (id < 0) synchronized(inflight) { inflight.remove(key); inflightAt.remove(key) }
    }

    /** f ausführen, sobald Warteschlange und laufende Anfragen abgearbeitet sind (höchstens nach 60 s). */
    fun whenIdle(f: () -> Unit) {
        val start = System.currentTimeMillis()
        val r = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                val busy = queue.isNotEmpty() || synchronized(inflight) { inflightAt.values.any { now - it < INFLIGHT_MAX } }
                if (busy && System.currentTimeMillis() - start < 60_000) main.postDelayed(this, 500) else f()
            }
        }
        main.postDelayed(r, 500)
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
        if (Ha.domain(id) == "script") warm(c, ScriptFields.KEY, payload = ScriptFields.payload)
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
        // ab 2.13 (HP-096): Bilder (Cover, Bild-Entitäten, Bildkarten) mit vorladen
        ImagePreload.view(p, view, ids)
    }
}
