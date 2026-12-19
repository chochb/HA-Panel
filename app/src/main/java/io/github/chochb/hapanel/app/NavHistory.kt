package io.github.chochb.hapanel

/** ab 3.3.6b5 (HA-Panel#69): Hilfen für den Sprungverlauf (navigate) und die Aktion „url“. */
object NavHistory {
    const val MAX = 20

    /** Bisherigen Ort ablegen: keine doppelten Einträge hintereinander, höchstens MAX (älteste fallen weg). */
    fun push(h: ArrayDeque<String>, from: String, max: Int = MAX) {
        if (h.lastOrNull() != from) h.addLast(from)
        while (h.size > max) h.removeFirst()
    }

    /** url_path mit Schema (https:, tel:, intent: …) unverändert, sonst relativ zur HA-Adresse wie window.open in HA. */
    fun absoluteUrl(url: String, base: String): String {
        val u = url.trim()
        return if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(u)) u else base.trimEnd('/') + "/" + u.trimStart('/')
    }
}
