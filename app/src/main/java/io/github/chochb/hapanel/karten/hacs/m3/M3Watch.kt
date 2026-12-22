package io.github.chochb.hapanel

/**
 * ab 3.4b3: Zusatz-Abos (HaClient.watch) einer Karte für Entitäten außerhalb des Abos der Ansicht – z. B. per
 * auto_discover gefundene Sensoren. Beim Ablösen der Karte (anderes Dashboard, Ansicht verlassen) werden sie
 * freigegeben ([release]), beim Wieder-Anhängen neu abonniert ([renew]). Vorher blieben sie danach weg: die Karte
 * zeigte „nicht erreichbar“ und rohe IDs (Fenster & Türen am XL nach Rückkehr zum Dashboard, 22.12.). Karten rufen
 * watch() immer auf, auch wenn der Zustand gerade (noch aus einem fremden Abo) vorliegt – sonst merkt sich eine neu
 * gebaute Karte nichts und kann nach einem Dashboard-Wechsel nichts erneuern (HaClient zählt Abos je Entität).
 */
class M3Watch(private val p: Panel) {
    private val tokens = HashMap<String, Int>()
    private val callbacks = LinkedHashMap<String, () -> Unit>()

    operator fun contains(id: String): Boolean = id in callbacks

    /** Entität beobachten; onFirst kommt mit dem ersten Zustand. Mehrfachaufrufe je id sind wirkungslos. */
    fun watch(id: String, onFirst: () -> Unit) {
        if (id in callbacks) return
        callbacks[id] = onFirst
        subscribe(id, onFirst)
    }

    private fun subscribe(id: String, onFirst: () -> Unit) {
        if (id in tokens) return
        p.client?.watch(id, onFirst)?.takeIf { it >= 0 }?.let { tokens[id] = it }
    }

    /** Beim Ablösen: Abos freigeben, gemerkte Entitäten behalten. */
    fun release() {
        tokens.values.forEach { p.client?.unsubscribe(it) }
        tokens.clear()
    }

    /** Beim Wieder-Anhängen: alle gemerkten Entitäten neu abonnieren. */
    fun renew() {
        for ((id, cb) in callbacks.entries.toList()) subscribe(id, cb)
    }
}
