package io.github.chochb.hapanel

/**
 * Timer ended on its own (hui-tile-card timer-finished-pulse) from the entity's own state changes.
 *
 * HA fires `timer.finished`, but display users are not admins and `subscribe_events` only allows the event types of
 * SUBSCRIBE_ALLOWLIST; `timer.finished` is not one of them (HA-Panel#62). So the tile watches the state instead: while
 * the timer is active it remembers `finishes_at`; a change active → idle at (or after) that moment is the natural end.
 * A cancel before the end stays silent. A `timer.finish` call before the end is not told apart from a cancel.
 */
class TimerFinish {
    private var wasActive = false
    private var finishesAt: Long? = null

    /**
     * Next state of the timer; true if this change is the natural end.
     * @param state new state (active, paused, idle)
     * @param finishesAtMs `finishes_at` of the new state in ms (only set while active)
     * @param changedMs moment of the change (last_changed) in ms
     */
    fun update(state: String, finishesAtMs: Long?, changedMs: Long): Boolean {
        val end = finishesAt
        val done = wasActive && state == "idle" && end != null && changedMs >= end - TOLERANCE_MS
        wasActive = state == "active"
        finishesAt = if (wasActive) finishesAtMs else null
        return done
    }

    companion object {
        /** HA sets the timer idle in a callback at finishes_at; last_changed may round a little. */
        const val TOLERANCE_MS = 1_500L
    }
}
