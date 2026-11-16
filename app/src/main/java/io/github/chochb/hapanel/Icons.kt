package io.github.chochb.hapanel

import android.util.Log
import org.json.JSONObject

/**
 * Icons wie im HA-Frontend: Icon-Uebersetzungen der Integrationen (translation_key) und
 * Domain-/device_class-Standards aus frontend/get_icons. Faellt sonst auf Ha.icon zurueck.
 */
object Icons {
    private class Reg(val platform: String, val tk: String?)
    private val reg = HashMap<String, Reg>()
    private val integ = HashMap<String, JSONObject>()     // platform -> {domain -> {tk -> {default,state}}}
    private var component: JSONObject? = null              // domain -> {"_"|device_class -> {default,state}}
    var onLoaded: (() -> Unit)? = null

    fun load(c: HaClient) {
        c.request(JSONObject().put("type", "frontend/get_icons").put("category", "entity_component")) { ok, msg ->
            if (ok) { component = msg.optJSONObject("result")?.optJSONObject("resources"); onLoaded?.invoke() }
        }
        c.request(JSONObject().put("type", "config/entity_registry/list_for_display")) { ok, msg ->
            if (!ok) return@request
            val arr = msg.optJSONObject("result")?.optJSONArray("entities") ?: return@request
            val platforms = HashSet<String>()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val pl = e.optString("pl").ifEmpty { continue }
                reg[e.optString("ei")] = Reg(pl, e.optString("tk").ifEmpty { null })
                if (e.has("tk")) platforms += pl
            }
            for (pl in platforms) {
                c.request(JSONObject().put("type", "frontend/get_icons").put("category", "entity").put("integration", pl)) { ok2, m2 ->
                    if (ok2) m2.optJSONObject("result")?.optJSONObject("resources")?.optJSONObject(pl)?.let { integ[pl] = it; onLoaded?.invoke() }
                }
            }
            onLoaded?.invoke()
        }
    }

    private fun pick(o: JSONObject?, st: EntityState?): String? {
        if (o == null) return null
        st?.let { s -> o.optJSONObject("state")?.optString(s.state)?.takeIf { it.isNotEmpty() }?.let { return it } }
        return o.optString("default").ifEmpty { null }
    }

    fun forEntity(id: String, st: EntityState?): String {
        st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() }?.let {
            if (CustomIcons.has(it) || Mdi.glyph(it) != null) return it
            logMissing(it) // unbekanntes Custom-Icon: weiter mit Standard-Icon der Entitaet
        }
        val d = Ha.domain(id)
        reg[id]?.let { r ->
            if (r.tk != null) pick(integ[r.platform]?.optJSONObject(d)?.optJSONObject(r.tk), st)?.let { return it }
        }
        val comp = component?.optJSONObject(d)
        val dc = st?.attrs?.optString("device_class")?.ifEmpty { null }
        if (dc != null) pick(comp?.optJSONObject(dc), st)?.let { return it }
        // eigene Tabelle kennt Zustaende (z. B. Licht aus) genauer als "_" ohne state-Eintrag
        val own = Ha.icon(id, st)
        if (own != "mdi:bookmark") return own
        return pick(comp?.optJSONObject("_"), st) ?: own
    }

    private val missing = HashSet<String>()
    fun logMissing(name: String) {
        if (missing.add(name)) { Log.w(HaClient.TAG, "Icon unbekannt: $name"); AppLog.add("Icon unbekannt: $name") }
    }
}
