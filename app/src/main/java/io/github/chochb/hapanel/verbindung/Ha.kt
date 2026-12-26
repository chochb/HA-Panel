package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Wissen ueber HA-Domains: Standard-Icons, Zustandstexte, Toggle-Aktionen. */
object Ha {
    fun domain(id: String) = id.substringBefore('.', "")

    /** Text eines Attributs; JSON-null und fehlend → "" (optString liefert für null den Text "null"). */
    fun str(o: org.json.JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)

    /** Anzeigename ohne name in der Karte: friendly_name, mit Gerätename davor wo HA ihn nach next_name_part ergänzt. */
    fun friendly(st: EntityState?, id: String): String {
        val f = st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() }
        return Registry.defaultName(id, f) ?: f ?: id
    }

    /** Name aus Kartenkonfiguration: String direkt, sonst (Objekt/Liste/fehlend) friendly_name. */
    fun cardName(card: JSONObject, key: String, st: EntityState?, id: String?): String? {
        val v = card.opt(key)
        if (v is String && v.isNotBlank()) return v
        // HA 2025.x: name als Objekt/Liste {type: entity|device|area|text}, Namen aus den Registern
        val parts = when (v) { is org.json.JSONObject -> listOf(v); is org.json.JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }; else -> emptyList() }
        if (parts.isNotEmpty()) {
            val fr = if (id != null) friendly(st, id) else ""
            val s = parts.mapNotNull { if (id != null) Registry.part(it, id, fr) else if (it.optString("type") == "text") it.optString("text") else null }
                .filter { it.isNotBlank() }.joinToString(" ")
            if (s.isNotBlank()) return s
        }
        if (id == null) return null
        return friendly(st, id)
    }

    val TOGGLEABLE = setOf("light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier",
        "cover", "script", "scene", "button", "input_button", "lock", "media_player", "group", "valve")

    /** Kann die Entitaet umgeschaltet werden? (wie HA: media_player nur mit TURN_ON+TURN_OFF) */
    fun canToggle(id: String, st: EntityState?): Boolean {
        val sf = st?.attrs?.optInt("supported_features", 0) ?: 0
        return when (domain(id)) {
            "media_player" -> sf and 128 != 0 && sf and 256 != 0
            "cover" -> sf and 3 != 0
            "climate", "sensor", "binary_sensor", "weather", "person", "device_tracker", "image" -> false
            else -> domain(id) in TOGGLEABLE
        }
    }

    fun isActive(st: EntityState?): Boolean {
        val s = st?.state ?: return false
        return s !in setOf("off", "closed", "unavailable", "unknown", "idle", "standby", "paused", "locked", "not_home", "0")
    }

    /** Symbolfarbe einer aktiven Entität wie HA (stateColorCss, Licht in RGB-Farbe; aus dem Theme). */
    fun activeColor(domain: String, st: EntityState?): Int = StateColor.tileColor("$domain.x", st, null)

    fun toggleCall(id: String, st: EntityState?): Pair<String, String> = when (val d = domain(id)) {
        "script" -> "script" to "turn_on"
        "scene" -> "scene" to "turn_on"
        "button", "input_button" -> d to "press"
        "lock" -> "lock" to (if (st?.state == "locked") "unlock" else "lock")
        "cover" -> "cover" to "toggle"
        "light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "media_player", "valve" -> d to "toggle"
        else -> "homeassistant" to "toggle"
    }

    /** HA 2026.12 cover/icons.json: Symbol je Geräteklasse und Zustand (Markise eigenes Symbol, Tor mit Pfeilen beim Fahren). */
    fun coverIcon(dc: String, state: String?): String {
        val t = COVER_ICONS[dc] ?: COVER_ICONS.getValue("")
        return when (state) {
            "closed" -> t[1]; "closing" -> t[2] ?: t[0]; "opening" -> t[3] ?: t[0]
            else -> t[0]
        } ?: t[0]!!
    }

    private val COVER_ICONS: Map<String, Array<String?>> = mapOf(
        "" to arrayOf("mdi:dock-top", "mdi:card", "mdi:arrow-down-box", "mdi:arrow-up-box"),
        "awning" to arrayOf("mdi:awning", "mdi:awning-outline", "mdi:arrow-collapse-up", "mdi:arrow-expand-down"),
        "blind" to arrayOf("mdi:blinds-horizontal", "mdi:blinds-horizontal-closed", "mdi:arrow-down-box", "mdi:arrow-up-box"),
        "curtain" to arrayOf("mdi:curtains", "mdi:curtains-closed", "mdi:arrow-collapse-horizontal", "mdi:arrow-split-vertical"),
        "damper" to arrayOf("mdi:circle", "mdi:circle-slice-8", null, null),
        "door" to arrayOf("mdi:door-open", "mdi:door-closed", null, null),
        "garage" to arrayOf("mdi:garage-open", "mdi:garage", "mdi:arrow-down-box", "mdi:arrow-up-box"),
        "gate" to arrayOf("mdi:gate-open", "mdi:gate", "mdi:arrow-collapse-horizontal", "mdi:arrow-split-vertical"),
        "shade" to arrayOf("mdi:roller-shade", "mdi:roller-shade-closed", "mdi:arrow-down-box", "mdi:arrow-up-box"),
        "shutter" to arrayOf("mdi:window-shutter-open", "mdi:window-shutter", "mdi:arrow-down-box", "mdi:arrow-up-box"),
        "window" to arrayOf("mdi:window-open-variant", "mdi:window-closed-variant", "mdi:arrow-down-box", "mdi:arrow-up-box"),
    )

    fun icon(id: String, st: EntityState?): String {
        st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() }?.let { return it }
        val on = isActive(st)
        val dc = st?.attrs?.optString("device_class") ?: ""
        return when (domain(id)) {
            "light" -> if (on) "mdi:lightbulb" else "mdi:lightbulb-off"
            "switch" -> if (on) "mdi:toggle-switch-variant" else "mdi:toggle-switch-variant-off"
            "input_boolean" -> if (on) "mdi:check-circle-outline" else "mdi:close-circle-outline"
            "cover" -> coverIcon(dc, st?.state)
            "climate" -> "mdi:thermostat"
            "media_player" -> if (st?.state == "off") "mdi:speaker-off" else "mdi:speaker"
            "script" -> "mdi:script-text"
            "scene" -> "mdi:palette"
            "button", "input_button" -> "mdi:button-pointer"
            "automation" -> "mdi:robot"
            "person" -> "mdi:account"
            "image" -> "mdi:image"
            "weather" -> "mdi:" + (WEATHER_ICON[st?.state] ?: "weather-partly-cloudy")
            "sensor" -> when (dc) {
                "temperature" -> "mdi:thermometer"
                "humidity" -> "mdi:water-percent"
                "power" -> "mdi:flash"
                "energy" -> "mdi:lightning-bolt"
                "battery" -> "mdi:battery"
                "duration" -> "mdi:timer-outline"
                else -> "mdi:eye"
            }
            "binary_sensor" -> when (dc) {
                "door", "garage_door", "opening" -> if (on) "mdi:door-open" else "mdi:door-closed"
                "window" -> if (on) "mdi:window-open-variant" else "mdi:window-closed-variant"
                "motion", "occupancy", "presence" -> if (on) "mdi:motion-sensor" else "mdi:motion-sensor-off"
                else -> if (on) "mdi:checkbox-marked-circle" else "mdi:radiobox-blank"
            }
            else -> "mdi:bookmark"
        }
    }

    /** Zustandstext wie HA: Übersetzung aus HA, Zahlen in der Anzeigegenauigkeit; eingebaute Tabellen nur als Rückfall bei Deutsch. */
    fun stateText(id: String, st: EntityState?): String {
        if (st == null) return "–"
        val s = st.state
        if (s == "unavailable") return I18n.s(R.string.unavailable)
        if (s == "unknown") return I18n.s(R.string.unknown)
        val d = domain(id)
        if (d in NUMERIC && s.toDoubleOrNull() != null) return stateTextDe(id, st)
        if (d == "input_datetime" || d == "date" || d == "time" || (d == "sensor" && st.attrs.optString("device_class") == "date" && HaTime.dateStates2027))
            datetimeText(st)?.let { return it }
        // ab 2.49b3: Zeitstempel-Sensoren wie HA computeStateDisplay als Datum + Uhrzeit (formatDateTime) statt ISO-Text
        if (d == "sensor" && st.attrs.optString("device_class") in HaTime.SENSOR_TIMESTAMP_DEVICE_CLASSES) HaTime.timestampState(s)?.let { return it }
        // ab 2.52b1 (#41): Tasten/Szenen/Ereignisse wie HA state-display relativ („Gestern“, „Vor 3 Monaten“)
        if (d in StdUtil.TIMESTAMP_DOMAINS) StdUtil.timestamp(st, null, id)?.let { return it }
        val dc = st.attrs.optString("device_class")
        val label = Registry.translateState(id, s, dc) ?: return if (I18n.de) stateTextDe(id, st) else s
        return when (d) {
            "cover", "valve" -> MoreInfoControls.stateSuffix(id, st)?.let { "$label · $it" } ?: label
            "climate" -> st.attrs.optDouble("current_temperature", Double.NaN).let { if (it.isNaN()) label else "$label · ${fmt1(it)} °C" }
            else -> label
        }
    }

    private val NUMERIC = setOf("sensor", "number", "input_number")

    /** input_datetime/date/time wie HA computeStateDisplay (ab 3.3.2b9 über [HaTime.dateTimeState]). */
    private fun datetimeText(st: EntityState): String? = HaTime.dateTimeState(st.state)

    private fun stateTextDe(id: String, st: EntityState?): String {
        if (st == null) return "–"
        val s = st.state
        if (s == "unavailable") return "Nicht verfügbar"
        if (s == "unknown") return "Unbekannt"
        val dc = st.attrs.optString("device_class")
        val out = when (domain(id)) {
            "sensor", "number", "input_number" -> {
                val unit = st.attrs.optString("unit_of_measurement")
                val num = s.toDoubleOrNull()
                val dp = Registry.precision(id)
                // input_number/number: Nachkommastellen aus step (HA getNumberFormatOptions), z. B. step 1 → „42“
                val stepDp = if (domain(id) != "sensor") st.attrs.optString("step").takeIf { it.isNotEmpty() }?.let { stp ->
                    stp.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) 0 else stp.substringAfter('.', "").trimEnd('0').length } } else null
                val v = if (num != null && (dp ?: stepDp) != null) noNegZero(String.format(I18n.locale, "%.${dp ?: stepDp}f", num))
                    else if (num != null) fmtNum(s) else Registry.translateState(id, s, dc) ?: s
                if (unit.isNotEmpty()) "$v $unit" else v
            }
            "binary_sensor" -> when (dc) {
                "door", "window", "garage_door", "opening" -> if (s == "on") "Offen" else "Geschlossen"
                "motion", "occupancy", "presence" -> if (s == "on") "Erkannt" else "Frei"
                else -> if (s == "on") "An" else "Aus"
            }
            "cover" -> {
                val t = mapOf("open" to "Offen", "closed" to "Geschlossen", "opening" to "Öffnet", "closing" to "Schließt")[s] ?: s
                MoreInfoControls.stateSuffix(id, st)?.let { "$t · $it" } ?: t
            }
            "climate" -> {
                val cur = st.attrs.optDouble("current_temperature", Double.NaN)
                val m = HVAC[s] ?: s
                if (cur.isNaN()) m else "$m · ${fmt1(cur)} °C"
            }
            "media_player" -> mapOf("playing" to "Spielt", "paused" to "Pausiert", "idle" to "Inaktiv", "off" to "Aus",
                "on" to "An", "standby" to "Standby", "buffering" to "Lädt")[s] ?: s
            "script" -> if (s == "on") "Läuft" else "Aus"
            "weather" -> COND[s] ?: s
            "light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier" -> if (s == "on") "An" else "Aus"
            "lock" -> if (s == "locked") "Verriegelt" else if (s == "unlocked") "Entriegelt" else s
            "person", "device_tracker" -> if (s == "home") "Zuhause" else if (s == "not_home") "Abwesend" else s
            else -> s
        }
        // was die eigene Zuordnung nicht kennt: Übersetzung aus HA (Integration bzw. Domäne)
        return if (out == s) Registry.translateState(id, s, dc) ?: s else out
    }

    /** state_content einer Tile-Karte (String oder Liste); sep wie die Karte (Tile „ · “, bubble-card „ • “). */
    fun stateContent(id: String, st: EntityState?, content: Any?, sep: String = " · "): String {
        val keys: List<String> = when (content) {
            is String -> listOf(content)
            is JSONArray -> (0 until content.length()).map { content.optString(it) }
            else -> return stateText(id, st)
        }
        if (st == null) return "–"
        val d = domain(id)
        return keys.mapNotNull { k ->
            when (k) {
                "state" -> StdUtil.timestamp(st, null, id) ?: stateText(id, st)   // state-display: Zeitstempel relativ (hui-timestamp-display), ab 3.3.2b9
                // HIDDEN_ZERO_ATTRIBUTES_DOMAINS: Position 0 bei cover/valve, percentage 0 bei fan nicht anzeigen
                "current_position" -> if (st.attrs.has(k) && !st.attrs.isNull(k) && !(d in setOf("cover", "valve") && st.attrs.optInt(k) == 0)) "${st.attrs.optInt(k)} %" else null
                // HA formatEntityAttributeValue: Helligkeit in %, 0/fehlend = nichts (Licht aus)
                "brightness" -> st.attrs.optInt(k, 0).takeIf { it > 0 }?.let { "${Math.round(it / 2.55)} %" }
                "percentage" -> if (st.attrs.has(k) && !st.attrs.isNull(k) && !(d == "fan" && st.attrs.optInt(k) == 0)) "${st.attrs.optInt(k)} %" else null
                // relative Zeit wie ha-relative-time (bubble-card: capitalizeTimes)
                "last_changed", "last_updated" -> if (st.lc > 0) WeatherMoreInfo.relative(st.lc) else null
                "last_triggered" -> st.attrs.optString(k).takeIf { it.isNotEmpty() && it != "null" }
                    ?.let { WeatherMoreInfo.parseIso(it)?.time?.let { t -> WeatherMoreInfo.relative(t / 1000.0) } }
                // formatEntityAttributeValue: Werte mit Übersetzung (state_attributes, z. B. media_content_type „music“ → „Musik“);
                // Zeit-Attribute je Domain (calendar start_time …) relativ wie state-display (Int#50)
                else -> HaTime.domainTimestampContent(d, k, st.attrs) ?: st.attrs.opt(k)?.takeIf { it != JSONObject.NULL }?.toString()?.takeIf { it.isNotEmpty() }
                    ?.let { v -> Registry.translateAttr(id, k, v) ?: attrNumber(id, st, k, v) ?: HaTime.attributeDisplay(v) ?: v }
            }
        }.joinToString(sep).ifEmpty { stateText(id, st) }   // state-display: ohne Werte der Zustand
    }

    /**
     * Kachel ohne state_content wie state-display (HA 2026.12, DEFAULT_STATE_CONTENT_DOMAINS): light Helligkeit, fan Prozent
     * (0 ausgeblendet, dann Zustand), cover/valve Zustand · Position (0 ausgeblendet), humidifier Zustand · Feuchte,
     * climate Zustand · Ist-Temperatur (steckt schon in stateText).
     */
    fun tileDefault(id: String, st: EntityState?): String {
        if (st == null) return "–"
        val a = st.attrs
        fun pct(k: String) = if (a.has(k) && !a.isNull(k) && a.optDouble(k, 0.0) != 0.0) a.optDouble(k) else null
        return when (domain(id)) {
            "light" -> pct("brightness")?.let { "${Math.round(it / 2.55)} %" } ?: stateText(id, st)
            "fan" -> pct("percentage")?.let { "${Math.round(it)} %" } ?: stateText(id, st)
            "cover", "valve" -> { val base = stateText(id, st).substringBefore(" · "); pct("current_position")?.let { "$base · ${Math.round(it)} %" } ?: base }
            "humidifier" -> { val base = stateText(id, st); if (a.has("current_humidity") && !a.isNull("current_humidity")) "$base · ${fmtTrim(a.optDouble("current_humidity"))} %" else base }
            else -> stateText(id, st)
        }
    }

    /** formatEntityAttributeValue für Zahlen: Zahl im Gebietsschema, Einheit der Wetter-/Klima-Attribute (HA computeAttributeValueDisplay). */
    private fun attrNumber(id: String, st: EntityState, k: String, v: String): String? {
        val num = v.toDoubleOrNull() ?: return null
        // ab 3.4.5b9 (#86): computeAttributeValueDisplay – media_player volume_level als gerundete Prozent (0.37 → „37 %“)
        if (k == "volume_level" && domain(id) == "media_player") return "${Math.round(num * 100)} %"
        val unit = when (domain(id)) {
            "weather" -> when (k) {
                "temperature", "apparent_temperature", "dew_point" -> st.attrs.optString("temperature_unit")
                "pressure" -> st.attrs.optString("pressure_unit")
                "wind_speed", "wind_gust_speed" -> st.attrs.optString("wind_speed_unit")
                "visibility" -> st.attrs.optString("visibility_unit")
                "precipitation" -> st.attrs.optString("precipitation_unit")
                "humidity", "cloud_coverage", "precipitation_probability" -> "%"
                else -> ""
            }
            "climate", "water_heater" -> when (k) {
                "current_temperature", "temperature", "target_temp_high", "target_temp_low" -> st.attrs.optString("temperature_unit").ifEmpty { "°C" }
                "current_humidity", "humidity" -> "%"
                else -> ""
            }
            else -> ""
        }
        val n = fmtNum(v)
        return if (unit.isEmpty() || unit == "null") n else if (unit == "%") "$n %" else "$n $unit"
    }

    /** Zahl wie formatEntityAttributeValue/Intl ohne Nachkommavorgabe: höchstens 3 Stellen, ohne Null am Ende (42.0 → 42, 42.5 → 42,5). */
    fun fmtTrim(d: Double): String =
        noNegZero(String.format(I18n.locale, "%.3f", d).let { if (it.contains(',') || it.contains('.')) it.trimEnd('0').trimEnd(',', '.') else it })

    /** ab 3.4.2b6 (HA frontend #56155, 20261223.0): kein „-0“, wenn ein negativer Wert auf 0 rundet (-0,4 ohne Nachkommastellen → „0“). */
    fun noNegZero(s: String): String = if (s.startsWith("-") && s.none { it in '1'..'9' }) s.substring(1) else s

    fun fmtNum(s: String): String {
        val d = s.toDoubleOrNull() ?: return s
        val dec = s.substringAfter('.', "").length
        return noNegZero(String.format(I18n.locale, "%.${dec}f", d))
    }

    val HVAC = mapOf("off" to "Aus", "heat" to "Heizen", "cool" to "Kühlen", "auto" to "Auto",
        "heat_cool" to "Heizen/Kühlen", "dry" to "Trocknen", "fan_only" to "Lüften")

    val HVAC_ICON = mapOf("off" to "mdi:power", "heat" to "mdi:fire", "cool" to "mdi:snowflake", "auto" to "mdi:thermostat-auto",
        "heat_cool" to "mdi:sun-snowflake-variant", "dry" to "mdi:water-percent", "fan_only" to "mdi:fan")

    val COND = mapOf(
        "clear-night" to "Klar", "cloudy" to "Bewölkt", "fog" to "Nebel", "hail" to "Hagel",
        "lightning" to "Gewitter", "lightning-rainy" to "Gewitter, Regen", "partlycloudy" to "Teilweise bewölkt",
        "pouring" to "Starkregen", "rainy" to "Regen", "snowy" to "Schnee", "snowy-rainy" to "Schneeregen",
        "sunny" to "Sonnig", "windy" to "Windig", "windy-variant" to "Windig", "exceptional" to "Unwetter",
    )

    val WEATHER_ICON = mapOf(
        "clear-night" to "weather-night", "cloudy" to "weather-cloudy", "fog" to "weather-fog", "hail" to "weather-hail",
        "lightning" to "weather-lightning", "lightning-rainy" to "weather-lightning-rainy", "partlycloudy" to "weather-partly-cloudy",
        "pouring" to "weather-pouring", "rainy" to "weather-rainy", "snowy" to "weather-snowy", "snowy-rainy" to "weather-snowy-rainy",
        "sunny" to "weather-sunny", "windy" to "weather-windy", "windy-variant" to "weather-windy-variant", "exceptional" to "alert-circle-outline",
    )
}
