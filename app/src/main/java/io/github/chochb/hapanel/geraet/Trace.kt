package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Ablaufprotokoll (ab 2.54b10, HP-127; Integration ab 2.4.7b9): Bildschirm, Schoner und Thermostat melden jede Änderung
 * mit Auslöser an die Integration („hapanel/device/trace“). Die Integration schreibt daraus Logbuch-Zeilen und den
 * Verlauf in der Seitenleiste. Ohne Verbindung werden bis zu [MAX] Einträge vorgehalten; eine ältere Integration
 * lehnt den Befehl ab, dann sendet die App bis zum Neustart nichts mehr.
 */
object Trace {
    private const val MAX = 30
    private val queue = ArrayDeque<JSONObject>()
    private var unsupported = false
    /** MainActivity: senden; false = gerade keine Verbindung (Eintrag bleibt). Rückmeldung false = Befehl unbekannt (ältere Integration). */
    var sender: ((JSONObject, (Boolean) -> Unit) -> Boolean)? = null

    /** Auslöser-Code aus dem Text, mit dem Bildschirm/Schoner geschaltet wurden (siehe Screen.setOn/showSaver/hideSaver). */
    fun causeOf(why: String?): String {
        val w = why ?: return "app"
        return when {
            w == "Berührung" -> "touch"
            w == "Annäherung" || w.startsWith("Näherung") -> "proximity"
            w.startsWith("Geste") || w.startsWith("Wischen") -> "gesture"
            w.startsWith("Taste") -> "key"
            w == "Anwesenheit" || w == "Abwesenheit" -> "presence"
            w.startsWith("Kamera") || w.startsWith("Bewegung") -> "motion"
            w == "Mitteilung" -> "notification"
            w == "voice" || w.startsWith("Sprach") -> "voice"
            w == "Integration" || w == "Befehl" || w == "von außen" -> "ha"
            w == "Wartezeit" || w == "Bildschirmschoner" -> "timer"
            w == "Start" || w.startsWith("Neustart") -> "boot"
            else -> "app"
        }
    }

    fun add(kind: String, state: String, cause: String, why: String? = null, detail: String? = null) {
        if (unsupported) return
        val ev = JSONObject().put("t", System.currentTimeMillis()).put("kind", kind).put("state", state).put("cause", cause)
        why?.let { ev.put("why", it) }
        detail?.let { ev.put("detail", it) }
        queue.addLast(ev)
        while (queue.size > MAX) queue.removeFirst()
        flush()
    }

    /** Vorgehaltene Einträge senden (nach dem Verbinden). */
    fun flush() {
        val s = sender ?: return
        while (!unsupported && queue.isNotEmpty()) {
            val ev = queue.first()
            if (!s(ev) { ok -> if (!ok) { unsupported = true; queue.clear() } }) return
            queue.removeFirst()
        }
    }
}
