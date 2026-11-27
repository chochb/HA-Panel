package io.github.chochb.hapanel

/** Begrenzung der Selbstneustarts von [CrashRestart] (ohne Android, testbar). */
object CrashBudget {
    /** Darf nach Abstürzen zu den Zeiten [recent] (elapsedRealtime) jetzt neu gestartet werden? */
    fun allowed(recent: List<Long>, now: Long, max: Int = 3, windowMs: Long = 5 * 60_000L): Boolean =
        recent.count { it in (now - windowMs + 1)..now } < max

    /** Neue Liste der gemerkten Absturzzeiten (nur im Zeitfenster, höchstens [max]). */
    fun remember(recent: List<Long>, now: Long, max: Int = 3, windowMs: Long = 5 * 60_000L): List<Long> =
        (recent.filter { it in (now - windowMs + 1)..now } + now).takeLast(max)
}
