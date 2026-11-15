package io.github.chochb.hapanel

/** Abzeichen am Kachelsymbol wie HA (tile badge): Nicht verfuegbar, Person/Tracker, Klima-Aktion, Befeuchter-Aktion. */
object TileBadge {
    private val HVAC_ACTION_ICON = mapOf("heating" to "mdi:fire", "preheating" to "mdi:heat-wave", "cooling" to "mdi:snowflake",
        "drying" to "mdi:water-percent", "fan" to "mdi:fan", "idle" to "mdi:clock-outline", "defrosting" to "mdi:snowflake-melt")
    private val HVAC_ACTION_MODE = mapOf("cooling" to "cool", "defrosting" to "heat", "drying" to "dry", "fan" to "fan_only",
        "heating" to "heat", "idle" to "off", "off" to "off", "preheating" to "heat")
    private val HUM_ACTION_ICON = mapOf("humidifying" to "mdi:arrow-up-bold", "drying" to "mdi:arrow-down-bold", "idle" to "mdi:clock-outline")
    private val HUM_ACTION_STATE = mapOf("humidifying" to "on", "drying" to "on", "idle" to "off", "off" to "off")

    /** Symbol und Hintergrundfarbe oder null (kein Abzeichen). */
    fun of(id: String, st: EntityState?): Pair<String, Int>? {
        val s = st?.state ?: return null
        if (s == "unknown") return null
        if (s == "unavailable") return "mdi:exclamation-thick" to StateColor.ORANGE
        val a = st.attrs
        return when (Ha.domain(id)) {
            "person", "device_tracker" ->
                (a.optString("icon").takeIf { false } ?: if (s == "not_home") "mdi:home-export-outline" else "mdi:home") to
                    (StateColor.stateColor(id, st) ?: StateColor.ICON)
            "climate" -> {
                val act = a.optString("hvac_action").ifEmpty { null } ?: return null
                if (act == "off") return null
                val mode = HVAC_ACTION_MODE[act] ?: return null
                (HVAC_ACTION_ICON[act] ?: "mdi:thermostat") to (StateColor.stateColor(id, EntityState(mode, a)) ?: StateColor.INACTIVE)
            }
            "humidifier" -> {
                val act = a.optString("action").ifEmpty { null } ?: return null
                if (act == "off") return null
                val stt = HUM_ACTION_STATE[act] ?: return null
                (HUM_ACTION_ICON[act] ?: "mdi:air-humidifier") to (StateColor.stateColor(id, EntityState(stt, a)) ?: StateColor.INACTIVE)
            }
            else -> null
        }
    }
}
