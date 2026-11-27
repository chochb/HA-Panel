package io.github.chochb.hapanel

/**
 * Referenzzählung für Zusatz-Abos (Entitäten außerhalb des Dashboard-Abos, z. B. Detail-Dialog, Energie-Karten):
 * mehrere Nutzer derselben Entität teilen ein Abo, die Entität fällt erst mit dem letzten Nutzer heraus (HP-059).
 */
class EntityRefs {
    private val counts = LinkedHashMap<String, Int>()

    /** true = Entität ist neu im Satz (Abo muss erweitert werden). */
    fun acquire(id: String): Boolean {
        val n = counts[id] ?: 0
        counts[id] = n + 1
        return n == 0
    }

    /** true = Entität ist aus dem Satz gefallen. Freigeben ohne vorheriges acquire wird ignoriert. */
    fun release(id: String): Boolean {
        val n = counts[id] ?: return false
        return if (n <= 1) { counts.remove(id); true } else { counts[id] = n - 1; false }
    }

    fun count(id: String): Int = counts[id] ?: 0
    fun ids(): Set<String> = counts.keys.toSet()
    val size: Int get() = counts.size
    /** Summe aller Nutzer (Diagnose: wächst sie bei gleicher Ansicht, wird irgendwo nicht freigegeben). */
    val total: Int get() = counts.values.sum()
    fun clear() = counts.clear()
}
