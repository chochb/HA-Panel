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
        // HA getIconFromRange: größte Schwelle <= Zahlenwert (z. B. sensor.battery 0 → battery-alert … 100 → battery)
        st?.state?.toDoubleOrNull()?.let { v -> o.optJSONObject("range")?.let { r ->
            r.keys().asSequence().mapNotNull { k -> k.toDoubleOrNull()?.let { it to r.optString(k) } }.filter { it.first <= v }
                .maxByOrNull { it.first }?.second?.ifEmpty { null }?.let { return it } } }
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
        return pick(comp?.optJSONObject("_"), st) ?: FALLBACK[d]?.takeIf { Mdi.glyph(it) != null } ?: own
    }

    /** FALLBACK_DOMAIN_ICONS aus dem HA-Frontend (src/data/icons.ts, 2026.11) für Domänen ohne Symbol-Übersetzung, z. B. sun. */
    private val FALLBACK = mapOf("ai_task" to "mdi:star-four-points", "air_quality" to "mdi:air-filter", "alert" to "mdi:alert", "automation" to "mdi:robot", "battery" to "mdi:battery", "calendar" to "mdi:calendar", "climate" to "mdi:thermostat", "configurator" to "mdi:cog", "conversation" to "mdi:forum-outline", "counter" to "mdi:counter", "date" to "mdi:calendar", "datetime" to "mdi:calendar-clock", "demo" to "mdi:home-assistant", "device_tracker" to "mdi:account", "door" to "mdi:door-open", "garage_door" to "mdi:garage-open", "gate" to "mdi:gate", "google_assistant" to "mdi:google-assistant", "group" to "mdi:google-circles-communities", "homeassistant" to "mdi:home-assistant", "homekit" to "mdi:home-automation", "humidity" to "mdi:water-percent", "illuminance" to "mdi:brightness-6", "image_processing" to "mdi:image-filter-frames", "image" to "mdi:image", "infrared" to "mdi:led-on", "input_boolean" to "mdi:toggle-switch", "input_button" to "mdi:button-pointer", "input_datetime" to "mdi:calendar-clock", "input_number" to "mdi:ray-vertex", "input_select" to "mdi:format-list-bulleted", "input_text" to "mdi:form-textbox", "lawn_mower" to "mdi:robot-mower", "light" to "mdi:lightbulb", "moisture" to "mdi:water", "motion" to "mdi:motion-sensor", "notify" to "mdi:comment-alert", "number" to "mdi:ray-vertex", "occupancy" to "mdi:home-account", "persistent_notification" to "mdi:bell", "person" to "mdi:account", "plant" to "mdi:flower", "power" to "mdi:flash", "proximity" to "mdi:apple-safari", "radio_frequency" to "mdi:radio-tower", "remote" to "mdi:remote", "scene" to "mdi:palette", "schedule" to "mdi:calendar-clock", "script" to "mdi:script-text", "select" to "mdi:format-list-bulleted", "sensor" to "mdi:eye", "simple_alarm" to "mdi:bell", "siren" to "mdi:bullhorn", "stt" to "mdi:microphone-message", "sun" to "mdi:white-balance-sunny", "temperature" to "mdi:thermometer", "text" to "mdi:form-textbox", "time" to "mdi:clock", "timer" to "mdi:timer-outline", "template" to "mdi:code-braces", "todo" to "mdi:clipboard-list", "tts" to "mdi:speaker-message", "vacuum" to "mdi:robot-vacuum", "wake_word" to "mdi:chat-sleep", "weather" to "mdi:weather-partly-cloudy", "window" to "mdi:window-closed", "zone" to "mdi:map-marker-radius")

    private val missing = HashSet<String>()
    fun logMissing(name: String) {
        if (missing.add(name)) { Log.w(HaClient.TAG, "Icon unbekannt: $name"); AppLog.add("Icon unbekannt: $name") }
    }
}
