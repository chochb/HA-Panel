package io.github.chochb.hapanel

/**
 * Proximity from a raw IR reflectance sensor (ab 2.32, NSPanel Pro): the Android sensor reports reflected light
 * (higher = closer) instead of a distance below maximumRange. The resting level differs per unit and drifts, so
 * "near" means: the value rose at least [delta] above the learned resting level. Released below half of that
 * (hysteresis). While nobody is near, the resting level follows the value slowly upwards and at once downwards;
 * a "near" lasting longer than [stuckMs] (object placed in front) becomes the new resting level.
 * Pure logic without Android classes (unit tests).
 */
class Reflectance(var delta: Int = DEFAULT_DELTA, private val stuckMs: Long = 10 * 60_000L) {
    var baseline = Float.NaN; private set
    var near = false; private set
    private var nearSince = 0L

    /** Feeds one value; returns the near state afterwards. */
    fun feed(value: Float, now: Long): Boolean {
        if (value.isNaN() || value < 0f) return near
        if (baseline.isNaN()) baseline = value
        val d = delta.coerceIn(MIN_DELTA, MAX_DELTA).toFloat()
        if (near) {
            if (value < baseline + d / 2f) near = false
            else if (now - nearSince >= stuckMs) { baseline = value; near = false }
        } else if (value >= baseline + d) {
            near = true; nearSince = now
        }
        if (!near) baseline = if (value < baseline) value else baseline + (value - baseline) * 0.05f
        return near
    }

    companion object {
        const val DEFAULT_DELTA = 20
        const val MIN_DELTA = 5
        const val MAX_DELTA = 500
    }
}
