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

class EntityState(var state: String, var attrs: JSONObject)

/** Minimaler HA-WebSocket-Client: auth, subscribe_entities (nur gewaehlte IDs), call_service. */
class HaClient(
    private val baseUrl: String,
    private val token: String,
    private val entityIds: List<String>,
    private val listener: Listener,
) {
    interface Listener {
        fun onConnection(text: String, ok: Boolean)
        fun onChanged(ids: Set<String>)
        fun onLatency(entityId: String, ms: Long)
    }

    val states = HashMap<String, EntityState>()
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()
    private var ws: WebSocket? = null
    private var nextId = 1
    private var backoffMs = 1000L
    private var stopped = false
    private var authOk = false
    private val pending = HashMap<String, Long>()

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
        listener.onConnection("verbinde …", false)
        val url = baseUrl.trimEnd('/').replaceFirst("http", "ws") + "/api/websocket"
        val req = Request.Builder().url(url).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                main.post { if (webSocket === ws) handle(webSocket, text) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                main.post { if (webSocket === ws) dropped("Fehler: ${t.message}") }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                main.post { if (webSocket === ws) dropped("getrennt ($code)") }
            }
        })
    }

    private fun dropped(why: String) {
        ws = null
        if (stopped) return
        listener.onConnection("$why – neu in ${backoffMs / 1000} s", false)
        main.postDelayed({ connect() }, backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
    }

    private fun handle(socket: WebSocket, text: String) {
        try {
            val t = text.trimStart()
            if (t.startsWith("[")) {
                val arr = JSONArray(t)
                for (i in 0 until arr.length()) handleMsg(socket, arr.getJSONObject(i))
            } else {
                handleMsg(socket, JSONObject(t))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Nachricht nicht lesbar", e)
        }
    }

    private fun handleMsg(socket: WebSocket, msg: JSONObject) {
        when (msg.optString("type")) {
            "auth_required" -> socket.send(
                JSONObject().put("type", "auth").put("access_token", token).toString()
            )
            "auth_ok" -> {
                authOk = true
                backoffMs = 1000L
                listener.onConnection("verbunden", true)
                socket.send(
                    JSONObject()
                        .put("id", nextId++)
                        .put("type", "subscribe_entities")
                        .put("entity_ids", JSONArray(entityIds))
                        .toString()
                )
            }
            "auth_invalid" -> {
                stopped = true
                listener.onConnection("Token ungültig: ${msg.optString("message")}", false)
                socket.close(1000, null)
            }
            "event" -> msg.optJSONObject("event")?.let { applyEvent(it) }
            "result" -> if (!msg.optBoolean("success", true)) {
                val err = msg.optJSONObject("error")?.optString("message") ?: "?"
                Log.w(TAG, "Fehler: $err")
                listener.onConnection("Aktion fehlgeschlagen: $err", true)
            }
        }
    }

    /** Komprimiertes subscribe_entities-Format: a = add, c = change (+/-), r = remove. */
    private fun applyEvent(ev: JSONObject) {
        val changed = HashSet<String>()
        ev.optJSONObject("a")?.let { a ->
            for (id in a.keys()) {
                val o = a.getJSONObject(id)
                states[id] = EntityState(o.optString("s"), o.optJSONObject("a") ?: JSONObject())
                changed += id
            }
        }
        ev.optJSONObject("c")?.let { c ->
            for (id in c.keys()) {
                val diff = c.getJSONObject(id)
                val st = states[id] ?: continue
                diff.optJSONObject("+")?.let { plus ->
                    if (plus.has("s")) st.state = plus.getString("s")
                    plus.optJSONObject("a")?.let { pa -> for (k in pa.keys()) st.attrs.put(k, pa.get(k)) }
                }
                diff.optJSONObject("-")?.optJSONArray("a")?.let { ra ->
                    for (i in 0 until ra.length()) st.attrs.remove(ra.getString(i))
                }
                changed += id
            }
        }
        ev.optJSONArray("r")?.let { r ->
            for (i in 0 until r.length()) {
                states.remove(r.getString(i)); changed += r.getString(i)
            }
        }
        if (changed.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        for (id in changed) pending.remove(id)?.let { listener.onLatency(id, now - it) }
        listener.onChanged(changed)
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
        val msg = JSONObject()
            .put("id", nextId++)
            .put("type", "call_service")
            .put("domain", domain)
            .put("service", service)
            .put("service_data", data)
        if (target != null) msg.put("target", JSONObject().put("entity_id", target))
        if (track != null) pending[track] = SystemClock.uptimeMillis()
        return s.send(msg.toString())
    }

    companion object {
        const val TAG = "HaPanel"
    }
}
