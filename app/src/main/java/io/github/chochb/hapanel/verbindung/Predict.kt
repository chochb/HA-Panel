package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Vorweggenommener Zustand nach einem Dienstaufruf aus der App (wie die sofortige Anzeige der To-do-Liste):
 * Zustand/Attribute werden sofort gesetzt, Karten, Badges und Sichtbarkeitsbedingungen reagieren ohne auf HA
 * zu warten. Die echte Meldung ersetzt die Vorwegnahme, sobald sie das Erwartete zeigt (done); ohne passende
 * Meldung nach [TIMEOUT_MS] gilt wieder der echte Zustand.
 */
object Predict {
    const val TIMEOUT_MS = 5000L

    class Pred(val state: String?, val attrs: JSONObject, val done: (EntityState) -> Boolean)

    /** Erwarteter Zustand je Ziel-Entität für einen Dienstaufruf; leer = keine Vorwegnahme. */
    fun of(domain: String, service: String, target: JSONObject?, data: JSONObject, stateOf: (String) -> EntityState?): Map<String, Pred> {
        val ids = ids(target?.opt("entity_id")) + ids(data.opt("entity_id"))
        val out = LinkedHashMap<String, Pred>()
        for (id in ids.distinct()) {
            val st = stateOf(id) ?: continue
            if (st.state == "unavailable") continue
            pred(Ha.domain(id), domain, service, data, st)?.let { out[id] = it }
        }
        return out
    }

    private fun ids(o: Any?): List<String> = when (o) {
        is String -> o.split(',').map { it.trim() }.filter { it.contains('.') }
        is JSONArray -> (0 until o.length()).map { o.optString(it) }.filter { it.contains('.') }
        else -> emptyList()
    }

    private fun onOff(on: Boolean) = Pred(if (on) "on" else "off", JSONObject()) { it.state == (if (on) "on" else "off") }

    private fun pred(ed: String, domain: String, service: String, data: JSONObject, st: EntityState): Pred? {
        val a = st.attrs
        // homeassistant.* und Domäne der Entität gleich behandeln
        if (domain != ed && domain != "homeassistant") return null
        val tog = ed in TOGGLE && st.state in setOf("on", "off")
        when (service) {
            "turn_off" -> if (tog) return onOff(false)
            "toggle" -> if (tog) return onOff(st.state == "off")
            "turn_on" -> if (tog) {
                if (ed != "light") return onOff(true)
                val at = JSONObject()
                var bri: Int? = null
                when {
                    data.has("brightness_pct") -> bri = Math.round(data.optDouble("brightness_pct") * 2.55).toInt()
                    data.has("brightness") -> bri = data.optInt("brightness")
                }
                bri?.let { at.put("brightness", it.coerceIn(0, 255)) }
                if (data.has("color_temp_kelvin")) at.put("color_temp_kelvin", data.optInt("color_temp_kelvin")).put("color_mode", "color_temp")
                if (data.has("hs_color")) at.put("hs_color", data.optJSONArray("hs_color")).put("color_mode", "hs").remove("rgb_color")
                if (data.has("effect")) at.put("effect", data.optString("effect"))
                if (bri == 0) return onOff(false)
                return Pred("on", at) { r -> r.state == "on" && (bri == null || Math.abs(r.attrs.optInt("brightness", -99) - bri) <= 4) }
            }
        }
        when (ed) {
            "cover" -> {
                val pos = if (a.has("current_position")) a.optInt("current_position") else null
                // Position einen Schritt Richtung Ziel: Bedingungen „zwischen 0 und 100“ greifen sofort,
                // die echte Position (Shelly: sekündlich) ersetzt sie, sobald sie sich bewegt
                fun move(to: Int): Pred? {
                    val p = pos ?: return Pred(if (to > 0) "opening" else "closing", JSONObject()) { it.state != st.state }
                    if (to == p) return null
                    val step = if (to > p) 1 else -1
                    return Pred(if (to > p) "opening" else "closing", JSONObject().put("current_position", p + step)) { r ->
                        r.attrs.has("current_position") && r.attrs.optInt("current_position") != p }
                }
                return when (service) {
                    "open_cover" -> move(100)
                    "close_cover" -> move(0)
                    "set_cover_position" -> if (data.has("position")) move(data.optInt("position")) else null
                    "toggle" -> move(if (st.state in setOf("closed", "closing")) 100 else 0)
                    else -> null
                }
            }
            "input_select", "select" -> if (service == "select_option" && data.has("option")) {
                val o = data.optString("option"); return Pred(o, JSONObject()) { it.state == o }
            }
            "input_number", "number" -> if (service == "set_value" && data.has("value")) {
                val v = data.optDouble("value")
                val s = if (v == Math.floor(v) && st.state.indexOf('.') < 0) v.toLong().toString() else v.toString()
                return Pred(s, JSONObject()) { r -> r.state.toDoubleOrNull()?.let { Math.abs(it - v) < 1e-6 } ?: false }
            }
            "media_player" -> when (service) {
                "media_play" -> return Pred("playing", JSONObject()) { it.state == "playing" }
                "media_pause" -> return Pred("paused", JSONObject()) { it.state == "paused" }
                "media_play_pause" -> if (st.state in setOf("playing", "paused", "idle")) {
                    val s = if (st.state == "playing") "paused" else "playing"; return Pred(s, JSONObject()) { it.state == s }
                }
                "volume_set" -> if (data.has("volume_level")) {
                    val v = data.optDouble("volume_level")
                    return Pred(null, JSONObject().put("volume_level", v)) { Math.abs(it.attrs.optDouble("volume_level", -1.0) - v) < 0.02 }
                }
                "volume_mute" -> if (data.has("is_volume_muted")) {
                    val m = data.optBoolean("is_volume_muted")
                    return Pred(null, JSONObject().put("is_volume_muted", m)) { it.attrs.optBoolean("is_volume_muted") == m }
                }
            }
            "climate" -> when (service) {
                "set_hvac_mode" -> if (data.has("hvac_mode")) { val m = data.optString("hvac_mode"); return Pred(m, JSONObject()) { it.state == m } }
                "set_temperature" -> if (data.has("temperature")) {
                    val t = data.optDouble("temperature")
                    return Pred(null, JSONObject().put("temperature", t)) { Math.abs(it.attrs.optDouble("temperature", -999.0) - t) < 0.01 }
                }
            }
        }
        return null
    }

    /** Domänen, deren Zustand on/off ist und die turn_on/turn_off/toggle kennen. */
    private val TOGGLE = setOf("light", "switch", "input_boolean", "fan", "siren", "humidifier", "automation", "group")
}
