package io.github.chochb.hapanel

/**
 * ab HA-Panel#70: mehrere Aufrufer teilen sich eine laufende Anfrage. join() gibt dem ersten eine Kennung (er schickt die
 * Anfrage), alle weiteren warten mit (null). finish(gen, v) beantwortet genau die Aufrufer dieser Runde – eine späte
 * Antwort nach der Zeitgrenze (oder umgekehrt) geht ins Leere, statt die nächste Runde zu beantworten.
 */
class SharedRequest<T> {
    private val waiting = ArrayList<(T) -> Unit>()
    private var gen = 0
    private var open = false

    @Synchronized fun join(cb: (T) -> Unit): Int? {
        waiting += cb
        if (open) return null
        open = true
        return ++gen
    }

    fun finish(g: Int, value: T): Boolean {
        val l = synchronized(this) {
            if (!open || g != gen) return false
            open = false
            waiting.toList().also { waiting.clear() }
        }
        l.forEach { it(value) }
        return true
    }

    @get:Synchronized val pending: Int get() = waiting.size
}
