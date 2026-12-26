package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Minimaler HA-WebSocket-Client: auth, subscribe_entities (nur gewaehlte IDs), call_service. */
class HaClient(
    private val baseUrl: String,
    /** liefert das Zugangstoken (blockierend, im Hintergrund aufgerufen) – Refresh-Token oder Langzeit-Token, siehe Auth;
     *  force = neu holen statt zwischengespeichertes verwenden */
    private val tokenSource: (Boolean) -> String?,
    private val listener: Listener,
) {
    /** zuletzt verwendetes Zugangstoken (auch für Bilder) */
    @Volatile var token: String = ""
        private set
    /** wird nach jedem neuen Token im Hauptthread aufgerufen */
    var onToken: ((String) -> Unit)? = null
    interface Listener {
        fun onConnection(text: String, ok: Boolean)
        /** Fehler einer Anfrage/Aktion (kurz anzeigen, protokollieren). */
        fun onError(text: String)
        /** Nach erfolgreicher Anmeldung: Layout holen und Entitaeten abonnieren. */
        fun onReady()
        fun onChanged(ids: Set<String>)
        fun onLatency(entityId: String, ms: Long)
        fun onLayout(config: JSONObject)
        fun onLayoutChanged(urlPath: String)
        /** Ein Abo wurde von HA abgelehnt (z. B. Entität beim HA-Start noch nicht geladen); es ist bereits entfernt. */
        fun onSubscriptionFailed(subId: Int, error: JSONObject) {}
    }

    val states = HashMap<String, EntityState>()
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        // ab 1.64 (HP-048): kein OkHttp-Ping mehr. Der trennte, wenn das Pong länger als 20 s brauchte – am X2i
        // nach dem Aufwecken regelmäßig, weil das Pong hinter großen Antworten (Register, Übersetzungen, Bilder) in
        // der Leitung wartet; nach dem Neuaufbau wurde alles erneut geladen → Schleife über 2–3 min. Jetzt [watchdog]:
        // tot erst, wenn [SILENT_MS] lang gar nichts ankommt (jede Nachricht zählt).
        .connectTimeout(10, TimeUnit.SECONDS)
        // ab 3.4.2b2: Zeitlimits statt OkHttp-Standard 10 s. Die gelten auch nach dem Upgrade auf WebSocket: für jedes
        // Schreiben und für den Rumpf eines Frames (nur das Warten auf den nächsten Frame ist frei). Am X2i hängt das WLAN
        // nach dem Aufwecken oft 10–20 s; die 10 s brachen die Verbindung dann ab („Fehler: timeout“, 98× in einer Woche am
        // Bad) und alles wurde neu geladen. Echte tote Verbindungen erkennen [watchdog] (75 s Stille) und [probe] (6 s).
        .writeTimeout(IO_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(IO_TIMEOUT_S, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null
    /** Letzte empfangene Nachricht (Empfangs-Thread), für [watchdog]. */
    @Volatile private var lastRx = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            val s = ws ?: return
            val silent = SystemClock.elapsedRealtime() - lastRx
            if (silent > SILENT_MS) {
                ws = null; s.cancel()
                dropped(I18n.s(R.string.conn_silent, silent / 1000))
                return
            }
            // HA-Ping (Antwort „pong“ zählt als Lebenszeichen, wenn sonst nichts kommt)
            if (authOk) s.send(JSONObject().put("id", nextId++).put("type", "ping").toString())
            main.postDelayed(this, PING_MS)
        }
    }
    private var nextId = 1

    /** ab 3.4.2b2: Stand von [lastRx] beim Start von [probe]; -1 = keine Prüfung offen. */
    private var probeRx = -1L
    private val probeCheck = Runnable {
        val s = ws
        val since = probeRx
        probeRx = -1L
        if (s == null || since < 0 || lastRx != since) return@Runnable
        // nichts angekommen, auch kein pong: Verbindung ist tot (halb offen nach dem Schlaf) → sofort neu statt nach 75 s
        ws = null; s.cancel()
        backoffMs = 1000L
        dropped(I18n.s(R.string.conn_probe, PROBE_MS / 1000))
    }

    /**
     * ab 3.4.2b2: Verbindung beim Einschalten des Bildschirms prüfen. Ein ping geht raus; kommt binnen [PROBE_MS]
     * gar nichts zurück, wird gleich neu verbunden. Bis dahin bleiben die alten Werte stehen.
     */
    fun probe() {
        val s = ws ?: return
        if (!authOk || probeRx >= 0) return
        probeRx = lastRx
        s.send(JSONObject().put("id", nextId++).put("type", "ping").toString())
        main.removeCallbacks(probeCheck); main.postDelayed(probeCheck, PROBE_MS)
    }

    /** ab 3.0rc1: Dienstaufrufe über die Integration („hapanel/device/call_service“), damit HA im Logbuch und unter
     *  „Was ist passiert“ das Display nennt; null = noch unbekannt, false = Integration zu alt (dann direkt call_service). */
    var deviceIdOf: () -> String = { "" }
    private var viaHub: Boolean? = null
    private val viaHubMsgs = HashMap<Int, JSONObject>()

    /** call_service über die Integration schicken (ohne Antwortdaten, mit Display-ID); merkt sich die Nachricht für den Rückfall. */
    private fun routeCall(msg: JSONObject) {
        val dev = deviceIdOf()
        if (viaHub == false || dev.isEmpty() || msg.optString("type") != "call_service" || msg.optBoolean("return_response")) return
        viaHubMsgs[msg.getInt("id")] = JSONObject(msg.toString())
        msg.put("type", "hapanel/device/call_service").put("device_id", dev)
    }

    /** Antwort auf einen umgeleiteten Aufruf: bei unbekanntem Befehl direkt erneut senden (neue ID). true = erledigt. */
    private fun rerouteFallback(id: Int, ok: Boolean, msg: JSONObject): Boolean {
        val orig = viaHubMsgs.remove(id) ?: return false
        if (ok) { viaHub = true; return false }
        if (msg.optJSONObject("error")?.optString("code") != "unknown_command") return false
        viaHub = false
        val s = ws ?: return true
        val nid = nextId++
        callbacks.remove(id)?.let { callbacks[nid] = it }
        predCalls.remove(id)?.let { predCalls[nid] = it }
        s.send(orig.put("id", nid).toString())
        return true
    }
    private var backoffMs = 1000L
    private var stopped = false
    private var authOk = false
    /** nächste Verbindung holt das Token neu (nach auth_invalid) */
    private var forceToken = false
    /** seit der letzten erfolgreichen Anmeldung schon einmal neu angemeldet */
    private var authRetried = false
    private val pending = HashMap<String, Long>()
    private var entitySubId = -1
    private var lovelaceSubId = -1
    /** offene Dashboard-Abfragen: id → url_path; resolveReqs = Strategie-Dashboards über die Integration (ab 2.35) */
    private val layoutReqs = HashMap<Int, String>()
    private val resolveReqs = HashMap<Int, String>()
    private val resolveStored = HashMap<Int, JSONObject>()
    private val callbacks = HashMap<Int, (Boolean, JSONObject) -> Unit>()
    private val eventHandlers = HashMap<Int, (JSONObject) -> Unit>()

    // Zusatz-Abos (HP-059): alle watch()-Entitäten teilen ein gemeinsames subscribe_entities mit Referenzzählung,
    // statt eines eigenen Abos je Entität. watch() gibt eine Marke zurück, unsubscribe(Marke) gibt frei.
    private val extra = EntityRefs()
    private var extraSubId = -1
    private val watchTokens = HashMap<Int, String>()
    private val firstWaiters = HashMap<String, MutableList<() -> Unit>>()
    private val syncExtras = Runnable { resubscribeExtras() }
    /** Diagnose: (Zusatz-Entitäten, Nutzer gesamt). */
    val extraStats: Pair<Int, Int> get() = extra.size to extra.total

    fun start() {
        stopped = false
        connect()
    }

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        ws?.close(1000, null)
        ws = null
    }

    private fun connect() {
        if (stopped) return
        authOk = false
        listener.onConnection(I18n.s(R.string.connecting), false)
        // Token zuerst holen (Refresh-Token: Netzzugriff), dann verbinden
        Thread {
            val force = forceToken
            forceToken = false
            val t = try { tokenSource(force) } catch (e: Exception) { null }
            main.post {
                if (stopped) return@post
                if (t.isNullOrEmpty()) { dropped(I18n.s(R.string.conn_no_token)); return@post }
                token = t
                onToken?.invoke(t)
                open()
            }
        }.start()
    }

    private fun open() {
        val url = baseUrl.trimEnd('/').replaceFirst("http", "ws") + "/api/websocket"
        val req = Request.Builder().url(url).build()
        lastRx = SystemClock.elapsedRealtime()
        main.removeCallbacks(watchdog); main.postDelayed(watchdog, PING_MS)
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                lastRx = SystemClock.elapsedRealtime()
                // JSON im Empfangs-Thread lesen (große Antworten wie Registry/Übersetzungen blockierten sonst
                // den Hauptthread mehrere Sekunden); verarbeitet wird weiter im Hauptthread.
                val msgs = parse(text)
                main.post { if (webSocket === ws) msgs.forEach { handleMsg(webSocket, it) } }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                main.post { if (webSocket === ws) dropped(I18n.s(R.string.conn_error, t.message.orEmpty())) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                main.post { if (webSocket === ws) dropped("getrennt ($code)") }
            }
        })
    }

    private fun dropped(why: String) {
        ws = null
        main.removeCallbacks(watchdog)
        main.removeCallbacks(probeCheck); probeRx = -1L
        failPending(callbacks, "connection_lost")  // ab HA-Panel#70
        if (stopped) return
        listener.onConnection(I18n.s(R.string.conn_retry, why, backoffMs / 1000), false)
        main.postDelayed({ connect() }, backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
    }

    private fun parse(text: String): List<JSONObject> = try {
        val t = text.trimStart()
        if (t.startsWith("[")) {
            val arr = JSONArray(t)
            (0 until arr.length()).map { arr.getJSONObject(it) }
        } else listOf(JSONObject(t))
    } catch (e: Exception) {
        Log.w(TAG, "Nachricht nicht lesbar", e)
        emptyList()
    }

    private fun handleMsg(socket: WebSocket, msg: JSONObject) {
        when (msg.optString("type")) {
            "auth_required" -> socket.send(
                JSONObject().put("type", "auth").put("access_token", token).toString()
            )
            "auth_ok" -> {
                authOk = true
                authRetried = false
                backoffMs = 1000L
                entitySubId = -1
                // ab HA-Panel#70: offene Anfragen der alten Verbindung mit Fehler beantworten statt still zu verwerfen
                // (sonst warteten z. B. M3-Karten mit eigener Sensorsuche bis zum Neustart der App)
                failPending(callbacks, "connection_lost")
                eventHandlers.clear(); layoutReqs.clear(); resolveReqs.clear(); resolveStored.clear(); viaHubMsgs.clear(); viaHub = null
                // ab 3.3.9b7: Zusatz-Abos (watch) überstehen den Reconnect – Marken bleiben gültig, das gemeinsame Abo wird
                // neu angelegt. Vorher gingen sie verloren: Karten, die watch() direkt nutzen (M3-Sensorsuche, Power List aus dem
                // Energie-Dashboard, Bildschirmschoner), zeigten danach fehlende Werte bis zum Neuaufbau. Panels geben ihre
                // eigenen Marken in resubscribe() frei, bevor sie sie neu anlegen.
                extraSubId = -1; main.removeCallbacks(syncExtras)
                if (extra.size > 0) scheduleExtras()
                listener.onConnection(I18n.s(R.string.conn_ok), true)
                lovelaceSubId = nextId++
                socket.send(
                    JSONObject().put("id", lovelaceSubId).put("type", "subscribe_events")
                        .put("event_type", "lovelace_updated").toString()
                )
                listener.onReady()
            }
            "auth_invalid" -> {
                if (!authRetried) {
                    // z. B. zwischengespeichertes Token widerrufen: einmal mit neu geholtem Token anmelden
                    authRetried = true
                    forceToken = true
                    ws = null
                    socket.close(1000, null)
                    listener.onConnection(I18n.s(R.string.conn_token_rejected), false)
                    main.postDelayed({ connect() }, 1000)
                } else {
                    stopped = true
                    listener.onConnection(I18n.s(R.string.conn_token_invalid, msg.optString("message")), false)
                    socket.close(1000, null)
                }
            }
            "event" -> {
                val id = msg.optInt("id", -1)
                // Ereignis als Liste (z. B. config_entries/flow/subscribe): als {"list": [...]} weitergeben
                val ev = msg.optJSONObject("event") ?: msg.optJSONArray("event")?.let { JSONObject().put("list", it) } ?: return
                eventHandlers[id]?.let { it(ev); return }
                when (id) {
                    entitySubId -> {
                        applyEvent(ev)
                        // ab 3.3.6b5 (HA-Panel#69): erste Meldung des Abos enthält alle vorhandenen Entitäten – fehlende sind HA unbekannt
                        if (!entitiesComplete) {
                            entitiesComplete = true
                            // ab 3.4.2b2: stehen gelassene Werte von Entitäten, die HA nicht mehr kennt, entfernen
                            val first = EntityEvent.parse(ev).adds.keys
                            val stale = subscribedIds.filterTo(HashSet()) { it !in first && states.remove(it) != null }
                            if (stale.isNotEmpty()) listener.onChanged(stale)
                            val gone = subscribedIds.filterTo(HashSet()) { states[it] == null && real[it] == null }
                            if (gone.isNotEmpty()) listener.onChanged(gone)
                        }
                    }
                    extraSubId -> applyEvent(ev)
                    lovelaceSubId -> ev.optJSONObject("data")?.let { d -> listener.onLayoutChanged(if (d.isNull("url_path")) "lovelace" else d.optString("url_path")) }
                }
            }
            "result" -> {
                val id = msg.optInt("id", -1)
                val ok = msg.optBoolean("success", true)
                if (rerouteFallback(id, ok, msg)) return
                // abgelehntes Abo: ohne Ereignis-Handler, damit es später nicht abgemeldet wird („Subscription not found“)
                val failedSub = !ok && eventHandlers.remove(id) != null
                val cb = callbacks.remove(id)
                if (cb != null) {
                    cb(ok, msg)
                    if (failedSub) listener.onSubscriptionFailed(id, msg.optJSONObject("error") ?: JSONObject())
                } else if (layoutReqs.containsKey(id)) {
                    val path = layoutReqs.remove(id)!!
                    val res = msg.optJSONObject("result")
                    val code = msg.optJSONObject("error")?.optString("code")
                    // Strategie-Dashboard (nur {strategy}) oder Standard ohne Konfig (= Übersicht): Integration rechnet es aus
                    if (ok && res != null && DashResolve.strategy(res)) resolveLayout(path)
                    else if (ok && res != null && DashResolve.grafit(res)) resolveLayout(path, res)
                    else if (!ok && code == "config_not_found") resolveLayout(path)
                    else if (ok) res?.let { CardMod.normalizeUix(it); listener.onLayout(it) }
                    else listener.onError("Dashboard: ${msg.optJSONObject("error")?.optString("message")}")
                } else if (resolveReqs.containsKey(id)) {
                    resolveReqs.remove(id)
                    val stored = resolveStored.remove(id)
                    if (ok) msg.optJSONObject("result")?.optJSONObject("config")?.let { CardMod.normalizeUix(it); listener.onLayout(it) }
                    else if (stored != null) {
                        AppLog.add("Grafit-Karten: Integration ohne Ergebnis (${msg.optJSONObject("error")?.optString("message")})")
                        CardMod.normalizeUix(stored); listener.onLayout(stored)
                    } else listener.onError("Dashboard: ${msg.optJSONObject("error")?.optString("message")}")
                } else if (ok && predCalls.remove(id) != null) {
                } else if (failedSub) {
                    listener.onSubscriptionFailed(id, msg.optJSONObject("error") ?: JSONObject())
                } else if (!ok) {
                    predCalls.remove(id)?.let { revert(it) }
                    val err = msg.optJSONObject("error")?.optString("message") ?: "?"
                    Log.w(TAG, "Fehler: $err")
                    // Abmelden eines serverseitig bereits beendeten Abos (z. B. render_template nach Neuaufbau) ist folgenlos: kein Hinweis
                    if (msg.optJSONObject("error")?.optString("code") != "not_found" || !err.startsWith("Subscription not found")) listener.onError(err)
                }
            }
        }
    }

    // --- Vorwegnahme (Predict): für vorweggenommene Entitäten liegt der echte Zustand in real, states zeigt die Überlagerung

    private val real = HashMap<String, EntityState>()
    private val preds = HashMap<String, Predict.Pred>()
    /** Aufruf-ID → vorweggenommene Entitäten (bei Fehler zurücksetzen). */
    private val predCalls = HashMap<Int, Map<String, Predict.Pred>>()

    private fun revert(m: Map<String, Predict.Pred>) {
        val ids = m.filter { (id, p) -> preds[id] === p }.keys
        for (id in ids) { preds.remove(id); real.remove(id)?.let { states[id] = it } }
        if (ids.isNotEmpty()) listener.onChanged(ids)
    }

    private fun copy(s: EntityState) = s.copy()

    private fun overlay(r: EntityState, p: Predict.Pred): EntityState {
        val o = copy(r)
        p.state?.let { o.state = it }
        for (k in p.attrs.keys()) { val v = p.attrs.get(k); if (v == JSONObject.NULL) o.attrs.remove(k) else o.attrs.put(k, v) }
        return o
    }

    private fun predict(callId: Int, domain: String, service: String, target: JSONObject?, data: JSONObject) {
        val map = try { Predict.of(domain, service, target, data) { real[it] ?: states[it] } } catch (e: Exception) { emptyMap() }
        if (map.isEmpty()) return
        predCalls[callId] = map
        for ((id, p) in map) {
            val r = real[id] ?: states[id]?.let { copy(it) } ?: continue
            real[id] = r; preds[id] = p
            states[id] = overlay(r, p)
            main.postDelayed({
                if (preds[id] === p) { preds.remove(id); real.remove(id)?.let { states[id] = it }; listener.onChanged(setOf(id)) }
            }, Predict.TIMEOUT_MS)
        }
        listener.onChanged(map.keys)
    }

    /** Nach einer echten Änderung: Vorwegnahme beenden, wenn erfüllt, sonst weiter überlagern. */
    private fun settle(id: String) {
        val p = preds[id] ?: return
        val r = real[id] ?: return
        if (r.state == "unavailable" || r.state == "unknown" || p.done(r)) { preds.remove(id); real.remove(id); states[id] = r } else states[id] = overlay(r, p)
    }

    /** Komprimiertes subscribe_entities-Format: a = add, c = change (+/-), r = remove. */
    private fun applyEvent(ev: JSONObject) {
        val changed = HashSet<String>()
        val e = EntityEvent.parse(ev)
        for ((id, ns) in e.adds) {
            if (preds.containsKey(id)) { real[id] = ns; settle(id) } else states[id] = ns
            changed += id
        }
        for ((id, diff) in e.changes) {
            val st = real[id] ?: states[id] ?: continue
            st.applyDiff(diff)
            settle(id)
            changed += id
        }
        for (id in e.removes) { states.remove(id); real.remove(id); preds.remove(id); changed += id }
        if (changed.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        for (id in changed) pending.remove(id)?.let { listener.onLatency(id, now - it) }
        listener.onChanged(changed)
        if (firstWaiters.isNotEmpty()) for (id in changed) firstWaiters.remove(id)?.forEach { it() }
    }

    /** ab 3.3.6b5: IDs des Dashboard-Abos und ob dessen erste (vollständige) Meldung schon da ist. */
    private var subscribedIds: Set<String> = emptySet()
    @Volatile private var entitiesComplete = false

    /** HA kennt die Entität nicht (im Abo angefragt, aber nicht in der ersten Meldung); vorher immer false. */
    fun missing(id: String): Boolean = entitiesComplete && id in subscribedIds && states[id] == null && real[id] == null

    /** Abo auf genau diese Entitaeten (ersetzt ein vorheriges). */
    fun setEntities(ids: Collection<String>) {
        val s = ws ?: return
        if (!authOk) return
        if (entitySubId >= 0) {
            s.send(JSONObject().put("id", nextId++).put("type", "unsubscribe_events")
                .put("subscription", entitySubId).toString())
        }
        // ab 3.4.2b2: letzte Werte stehen lassen, bis die erste Meldung des neuen Abos sie ersetzt. Bisher wurde hier
        // geleert – nach dem Aufwecken (Abo ruhte im Schlaf) zeigten Kacheln dann keine Werte, solange das WLAN hing.
        // Vorwegnahmen enden: ihr echter Zustand wird wieder der angezeigte.
        for ((id, r) in real) states[id] = r
        real.clear(); preds.clear(); predCalls.clear()
        subscribedIds = EntityIds.filter(ids).toHashSet(); entitiesComplete = false
        entitySubId = nextId++
        s.send(JSONObject().put("id", entitySubId).put("type", "subscribe_entities")
            .put("entity_ids", JSONArray(EntityIds.filter(ids))).toString())
        // states wurde geleert: Zusatz-Entitäten neu anfordern (HA schickt dann wieder den vollen Zustand)
        if (extra.size > 0) resubscribeExtras()
    }

    /** Entitäten-Abo beenden (Bildschirm aus, HP-048): Verbindung bleibt, es kommen keine Zustände mehr. */
    fun dropEntities() {
        if (entitySubId < 0) return
        ws?.takeIf { authOk }?.send(JSONObject().put("id", nextId++).put("type", "unsubscribe_events")
            .put("subscription", entitySubId).toString())
        entitySubId = -1
    }

    /**
     * Zusätzliches Abo für eine Entität außerhalb des Dashboards (z. B. Detail-Dialog); onFirst nach der ersten
     * Meldung, wenn der Zustand noch fehlt. Rückgabe: Marke für [unsubscribe] (-1 = nicht verbunden).
     */
    fun watch(id: String, onFirst: () -> Unit): Int {
        if (ws == null || !authOk) return -1
        val token = nextId++
        watchTokens[token] = id
        if (states[id] == null) firstWaiters.getOrPut(id) { mutableListOf() } += onFirst
        if (extra.acquire(id)) scheduleExtras()
        return token
    }

    private fun scheduleExtras() {
        // mehrere watch()/unsubscribe() beim Aufbau einer Ansicht zu einem Abo-Wechsel bündeln
        main.removeCallbacks(syncExtras); main.postDelayed(syncExtras, 50)
    }

    private fun resubscribeExtras() {
        main.removeCallbacks(syncExtras)
        val s = ws ?: return
        if (!authOk) return
        if (extraSubId >= 0) s.send(JSONObject().put("id", nextId++).put("type", "unsubscribe_events").put("subscription", extraSubId).toString())
        extraSubId = -1
        val ids = EntityIds.filter(extra.ids())
        if (ids.isEmpty()) return
        extraSubId = nextId++
        s.send(JSONObject().put("id", extraSubId).put("type", "subscribe_entities").put("entity_ids", JSONArray(ids)).toString())
    }

    /** Einzelne Anfrage, cb(ok, ganze Antwort). */
    /** Verbunden und angemeldet: request/subscribe werden gesendet (sonst -1 ohne Rückruf). */
    val ready: Boolean get() = ws != null && authOk

    fun request(payload: JSONObject, cb: (Boolean, JSONObject) -> Unit): Int {
        val s = ws ?: return -1
        if (!authOk) return -1
        val id = nextId++
        val sn = Theme.snapshot()
        callbacks[id] = if (sn.empty) cb else ({ ok, r -> Theme.withScopes(sn) { cb(ok, r) } })
        payload.put("id", id)
        routeCall(payload)
        s.send(payload.toString())
        return id
    }

    /** Abo (subscribe_*, render_template ...): Ereignisse gehen an onEvent. Rueckgabe: Abo-ID. */
    fun subscribe(payload: JSONObject, onResult: ((Boolean, JSONObject) -> Unit)? = null, onEvent: (JSONObject) -> Unit): Int {
        val s = ws ?: return -1
        if (!authOk) return -1
        val id = nextId++
        // Element-Variablen (Karten-/Ansichts-Theme, card-mod) gelten auch in späteren Ereignissen (2.31b1)
        val sn = Theme.snapshot()
        eventHandlers[id] = if (sn.empty) onEvent else ({ ev -> Theme.withScopes(sn) { onEvent(ev) } })
        if (onResult != null) callbacks[id] = if (sn.empty) onResult else ({ ok, r -> Theme.withScopes(sn) { onResult(ok, r) } })
        s.send(payload.put("id", id).toString())
        return id
    }

    /** ab 3.4.5b6 (HA-Panel#88): Größe der Rückruf-Tabellen für den Speicherbericht (Hauptthread). */
    fun memCounts(): JSONObject = JSONObject().put("callbacks", callbacks.size).put("event_handlers", eventHandlers.size)
        .put("watch_tokens", watchTokens.size).put("first_waiters", firstWaiters.values.sumOf { it.size }).put("states", states.size)

    fun unsubscribe(subId: Int) {
        watchTokens.remove(subId)?.let { id ->
            if (extra.release(id)) { firstWaiters.remove(id); scheduleExtras() }
            return
        }
        if (eventHandlers.remove(subId) == null) return
        ws?.send(JSONObject().put("id", nextId++).put("type", "unsubscribe_events").put("subscription", subId).toString())
    }

    /** ab 3.3.6b5: Abo, das HA selbst beendet (assist_pipeline/run nach run-end), nur lokal vergessen. */
    fun forget(subId: Int) { eventHandlers.remove(subId) }

    fun fetchLayout(urlPath: String) {
        val s = ws ?: return
        if (!authOk) return
        // ab 2.35: Übersicht (Panel home) ist kein Lovelace-Dashboard → direkt über die Integration
        if (urlPath == "home" || urlPath in setOf("light", "climate", "security", "maintenance", "energy")) { resolveLayout(urlPath); return }
        val id = nextId++
        layoutReqs[id] = urlPath
        // Standard-Dashboard: HA erwartet url_path null, nicht "lovelace"
        val p: Any = if (urlPath.isEmpty() || urlPath == "lovelace") JSONObject.NULL else urlPath
        s.send(JSONObject().put("id", id).put("type", "lovelace/config").put("url_path", p).toString())
    }

    /** Automatisches Dashboard (Strategie): die Integration führt die Strategie aus und liefert fertige Ansichten (ab 1.4.0).
     *  [stored] = gespeicherte Konfiguration, falls die Integration scheitert (normale Dashboards mit Grafit-Karten, ab 3.3.4b3). */
    private fun resolveLayout(urlPath: String, stored: JSONObject? = null) {
        val s = ws ?: return
        val id = nextId++
        resolveReqs[id] = urlPath
        if (stored != null) resolveStored[id] = stored
        s.send(JSONObject().put("id", id).put("type", "hapanel/dashboard/resolve").put("url_path", urlPath).put("language", I18n.lang).toString())
    }

    /** Aufruf mit beliebigem target-Objekt (wie im Dashboard), z. B. {"entity_id": "..."} */
    fun callObj(domain: String, service: String, target: JSONObject?, data: JSONObject, track: String?): Boolean {
        val s = ws ?: return false
        if (!authOk) return false
        val callId = nextId++
        val msg = JSONObject()
            .put("id", callId)
            .put("type", "call_service")
            .put("domain", domain)
            .put("service", service)
            .put("service_data", data)
        if (target != null && target.length() > 0) msg.put("target", target)
        if (track != null) pending[track] = SystemClock.uptimeMillis()
        routeCall(msg)
        val sent = s.send(msg.toString())
        if (sent) predict(callId, domain, service, target, data)
        return sent
    }

    fun call(
        domain: String,
        service: String,
        target: String?,
        data: JSONObject = JSONObject(),
        track: String? = target,
    ): Boolean {
        val s = ws ?: return false
        if (!authOk) return false
        val callId = nextId++
        val tgt = target?.let { JSONObject().put("entity_id", it) }
        val msg = JSONObject()
            .put("id", callId)
            .put("type", "call_service")
            .put("domain", domain)
            .put("service", service)
            .put("service_data", data)
        if (tgt != null) msg.put("target", tgt)
        if (track != null) pending[track] = SystemClock.uptimeMillis()
        routeCall(msg)
        val sent = s.send(msg.toString())
        if (sent) predict(callId, domain, service, tgt, data)
        return sent
    }

    companion object {
        /**
         * ab HA-Panel#70: alle offenen Rückrufe mit (false, {"success":false,"error":{code}}) aufrufen und entfernen.
         * Erst leeren, dann aufrufen: neue Anfragen aus einem Rückruf bleiben erhalten; ein Fehler bricht die übrigen nicht ab.
         */
        internal fun failPending(cbs: MutableMap<Int, (Boolean, JSONObject) -> Unit>, code: String): Int {
            if (cbs.isEmpty()) return 0
            val list = cbs.entries.sortedBy { it.key }.map { it.value }
            cbs.clear()
            for (cb in list) {
                val err = JSONObject().put("success", false).put("error", JSONObject().put("code", code).put("message", code))
                try { cb(false, err) } catch (e: Exception) { Log.w(TAG, "Rückruf nach Verbindungsverlust", e) }
            }
            return list.size
        }

        const val TAG = "HaPanel"
        /** HA-Ping alle 20 s; als getrennt gilt die Verbindung erst nach 75 s ohne jede Nachricht. */
        const val PING_MS = 20_000L
        const val SILENT_MS = 75_000L
        const val PROBE_MS = 6_000L
        const val IO_TIMEOUT_S = 60L
    }
}
