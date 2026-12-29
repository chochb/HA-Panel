package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Modus des Displays (ab 3.1b9; Integration ab 3.0.1b9, modes.py): Standard, Nicht stören, Fokus, Schlafen, eigene.
 * Die Integration setzt die Einstellungen des Modus selbst; die App kennt nur den aktiven Modus und die Liste
 * (Anmeldeantwort „op_mode“, danach Auftrag „op_mode“) für Einstellungsseite und Schnellwahl (Geste/Taste „mode“).
 */
object OpMode {
    data class Mode(val id: String, val name: String, val icon: String)
    /** ab 3.4.9a2 (Integration ab 3.2.9a18): Benutzer; access = Einstellungszugang mit diesem Benutzer (PIN beim Wechsel zu mehr Rechten). */
    data class Person(val id: String, val name: String, val icon: String, val color: String?, val picture: String?, val access: String)

    var id = "standard"; private set
    var name = ""; private set
    var icon = "mdi:circle-outline"; private set
    var until: String? = null; private set
    /** Farbe des Modus (#rrggbb aus der Integration), null = keine. */
    var color: String? = null; private set
    var modes: List<Mode> = emptyList(); private set
    var person: Person? = null; private set
    var persons: List<Person> = emptyList(); private set
    /** Karte „Am Display“ (show off|circle|badge, mode, user, pos_*, place_*, size_*, tap, reset). */
    var indicator: JSONObject = JSONObject(); private set
    /** Benutzer wechseln über die Integration (ab 3.4.9a2). */
    var personSender: ((String) -> Unit)? = null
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
        fun pers(it: JSONObject) = Person(it.optString("id"), it.optString("name"), it.optString("icon").takeIf { i -> i.isNotEmpty() && i != "null" } ?: "mdi:account-outline",
            it.optString("color").takeIf { c -> c.startsWith("#") }, it.optString("picture").takeIf { u -> u.isNotEmpty() && u != "null" }, it.optString("access").ifEmpty { "always" })
        o.optJSONArray("persons")?.let { a -> persons = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { pers(it) } }
        o.optJSONObject("person")?.let { p -> person = persons.firstOrNull { it.id == p.optString("id") } ?: pers(p) }
        o.optJSONObject("indicator")?.let { indicator = it }
        AppLog.add("Modus: $name${until?.let { " bis $it" } ?: ""}${person?.takeIf { persons.size > 1 }?.let { " · Benutzer ${it.name}" } ?: ""}")
        WhoBadge.refresh()
        // ab 3.1rc2: Modus-Symbol in der Badge-Leiste des Schoners (Option)
        Notifications.modeChanged()
        onChange?.invoke()
    }

    fun set(modeId: String, minutes: Int? = null) { sender?.invoke(modeId, minutes) }
    fun setPerson(id: String) { personSender?.invoke(id) }

    /** Rang des Einstellungszugangs: höher = mehr Rechte (Wechsel nach oben braucht die PIN). */
    fun rank(access: String) = when (access) { "never" -> 0; "offline_pin" -> 1; "offline" -> 2; "always_pin" -> 3; else -> 4 }

    /** Ende eines vorübergehenden Modus als lokale Uhrzeit (HH:mm), sonst null. */
    fun untilClock(): String? = until?.let {
        HaTime.parseMs(it)?.let { ms -> HaTime.time(ms) }   // ab 3.3.2b9: Profilformat (12/24 h, Zeitzone)
    }

    fun label(modeId: String) = modes.firstOrNull { it.id == modeId }?.name ?: modeId
}
