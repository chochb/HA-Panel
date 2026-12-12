package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Modus des Displays (ab 3.1b9; Integration ab 3.0.1b9, modes.py): Standard, Nicht stören, Fokus, Schlafen, eigene.
 * Die Integration setzt die Einstellungen des Modus selbst; die App kennt nur den aktiven Modus und die Liste
 * (Anmeldeantwort „op_mode“, danach Auftrag „op_mode“) für Einstellungsseite und Schnellwahl (Geste/Taste „mode“).
 */
object OpMode {
    data class Mode(val id: String, val name: String, val icon: String)

    var id = "standard"; private set
    var name = ""; private set
    var icon = "mdi:circle-outline"; private set
    var until: String? = null; private set
    /** Farbe des Modus (#rrggbb aus der Integration), null = keine. */
    var color: String? = null; private set
    var modes: List<Mode> = emptyList(); private set
    /** Umschalten über die Integration: (Modus-ID, Minuten oder null). Setzt MainActivity nach der Anmeldung. */
    var sender: ((String, Int?) -> Unit)? = null
    var onChange: (() -> Unit)? = null

    val known get() = modes.isNotEmpty()

    fun apply(o: JSONObject?) {
        o ?: return
        id = o.optString("id").ifEmpty { "standard" }
        name = o.optString("name")
        icon = o.optString("icon").ifEmpty { "mdi:circle-outline" }
        until = o.optString("until").takeIf { it.isNotEmpty() && it != "null" }
        color = o.optString("color").takeIf { it.startsWith("#") }
        o.optJSONArray("modes")?.let { a ->
            modes = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                Mode(it.optString("id"), it.optString("name"), it.optString("icon").ifEmpty { "mdi:tune-variant" }.let { i -> if (i == "null") "mdi:tune-variant" else i })
            }
        }
        AppLog.add("Modus: $name${until?.let { " bis $it" } ?: ""}")
        // ab 3.1rc2: Modus-Symbol in der Badge-Leiste des Schoners (Option)
        Notifications.modeChanged()
        onChange?.invoke()
    }

    fun set(modeId: String, minutes: Int? = null) { sender?.invoke(modeId, minutes) }

    /** Ende eines vorübergehenden Modus als lokale Uhrzeit (HH:mm), sonst null. */
    fun untilClock(): String? = until?.let {
        runCatching {
            java.time.OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrNull()
    }

    fun label(modeId: String) = modes.firstOrNull { it.id == modeId }?.name ?: modeId
}
