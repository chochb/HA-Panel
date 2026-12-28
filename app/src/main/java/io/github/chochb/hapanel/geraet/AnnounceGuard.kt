package io.github.chochb.hapanel

import android.os.SystemClock

/**
 * ab 3.4.7b9: Ansagen auf einem Lautsprecher zählen im Schoner nicht als Wiedergabe.
 *
 * HA kennzeichnet eine Ansage (play_media mit announce) am Player nicht: Music Assistant meldet währenddessen „playing“
 * mit Titel und Bild des zuletzt gespielten Stücks, nur die Lautstärke springt. Darum öffnen „Automatisch ein“, die
 * Ansicht „Musik läuft“ und die Zeile „Wiedergabe“ erst, wenn ein Player [GRACE_MS] lang durchgehend spielt.
 * Eigene Ausgaben dieses Displays (Sprachantwort, Ansage, Timer-Ende auf dem Lautsprecher) sperren den Player
 * zusätzlich für ihre ganze Dauer ([hold]/[release]), auch wenn sie länger als [GRACE_MS] dauern.
 * Läuft auf dem Player schon bestätigte Musik, bleibt sie gezeigt.
 */
object AnnounceGuard {
    /** So lang muss ein Player spielen, bevor er als Musik zählt (Ansagen anderer Quellen sind kürzer). */
    const val GRACE_MS = 10_000L
    /** Nach dem Ende der eigenen Ausgabe meldet der Player noch kurz „playing“. */
    const val TAIL_MS = 4_000L

    private val since = HashMap<String, Long>()
    private val confirmed = HashSet<String>()
    private val blockedUntil = HashMap<String, Long>()
    private val holds = HashMap<String, Int>()

    var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /** Eigene Ausgabe auf [entityId] beginnt (höchstens [maxMs], falls das Ende nie gemeldet wird). */
    @Synchronized fun hold(entityId: String, maxMs: Long) {
        if (entityId.isEmpty()) return
        holds[entityId] = (holds[entityId] ?: 0) + 1
        blockedUntil[entityId] = maxOf(blockedUntil[entityId] ?: 0L, clock() + maxMs)
    }

    /** Ausgabe ohne gemeldetes Ende (Timer-Ende, das die Integration spielt): [entityId] [ms] lang sperren. */
    @Synchronized fun block(entityId: String, ms: Long) {
        if (entityId.isEmpty()) return
        blockedUntil[entityId] = maxOf(blockedUntil[entityId] ?: 0L, clock() + ms)
    }

    /** Eigene Ausgabe auf [entityId] ist fertig: noch [TAIL_MS] sperren. */
    @Synchronized fun release(entityId: String) {
        if (entityId.isEmpty()) return
        val n = (holds[entityId] ?: 0) - 1
        if (n > 0) { holds[entityId] = n; return }
        holds.remove(entityId)
        blockedUntil[entityId] = clock() + TAIL_MS
    }

    /** Zählt [entityId] mit Zustand [state] als laufende Musik? Merkt sich dabei, seit wann der Player spielt.
     *  [changedAgoMs]: wie lange der Zustand laut HA (last_changed) schon besteht – Musik, die schon lief, als der
     *  Schoner aufging, wartet so nicht noch einmal [GRACE_MS]. */
    @Synchronized fun playing(entityId: String, state: String?, changedAgoMs: Long = 0L): Boolean {
        val now = clock()
        if (state != "playing") { since.remove(entityId); confirmed.remove(entityId); return false }
        if (entityId in confirmed) return true
        val blocked = (holds[entityId] ?: 0) > 0 || (blockedUntil[entityId] ?: 0L) > now
        if (blocked) { since[entityId] = now; return false }
        val start = since.getOrPut(entityId) { now - changedAgoMs.coerceIn(0L, GRACE_MS) }
        if (now - start < GRACE_MS) return false
        confirmed += entityId
        return true
    }

    /** Zustand [st] von [entityId] als laufende Musik (mit last_changed aus HA). */
    fun playing(entityId: String, st: EntityState?): Boolean =
        playing(entityId, st?.state, st?.lc?.takeIf { it > 0 }?.let { System.currentTimeMillis() - (it * 1000).toLong() } ?: 0L)

    @Synchronized fun reset() { since.clear(); confirmed.clear(); blockedUntil.clear(); holds.clear() }
}
