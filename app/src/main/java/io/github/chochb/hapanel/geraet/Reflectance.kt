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

/**
 * Distance proximity with a learned "far" level (ab 3.1b3, NSPanel Pro 86 Gen2, Int#38): Android's contract is
 * "far = maximumRange", but some sensors never reach it and read "near" all the time. Far is therefore the largest
 * value seen so far (at most maximumRange); near = clearly below it. Until two different values were seen: free.
 * Pure logic without Android classes (unit tests).
 */
class FarLevel {
    var far = Float.NaN; private set

    fun feed(value: Float, maxRange: Float): Boolean {
        if (value.isNaN() || value < 0f) return false
        val v = if (maxRange > 0f) value.coerceAtMost(maxRange) else value
        if (far.isNaN() || v > far) far = v
        return v < far
    }
}

/**
 * Presence as 0/1 (ab 3.1b5, Int#38): the Sonoff NSPanel Pro (Gen1 86/120 and 86 Gen2) report their proximity sensor
 * as 1 = someone in front, 0 = nobody (tester report, same as Sonoff's own MQTT state) – neither a distance nor a
 * reflectance. As long as only 0 and 1 were seen, the value is the state itself (no threshold, no hold); the first
 * other value switches to the analog evaluation for good (returns null).
 * Pure logic without Android classes (unit tests).
 */
class BinaryPresence {
    var analog = false; private set

    fun feed(value: Float): Boolean? {
        if (analog || value.isNaN() || value < 0f) return null
        if (value != 0f && value != 1f) { analog = true; return null }
        return value >= 1f
    }
}
