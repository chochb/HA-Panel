package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Wisch- und Touch-Gesten als HA-Ereignisse (Übernahme „gestures“ von ShellyElevate).
 *
 * Erkennung portiert aus ShellyElevate (helper/touch: SwipeClassifier, GestureClassifier, TapSequencer;
 * Apache License 2.0, © RapierXbox und chochb), damit Ereignisnamen und Schwellen gleich bleiben:
 * - Wischen: 1 Finger nur senkrecht und streng (⅓ der kurzen Seite, ≥ 1 px/ms) → „up“/„down“;
 *   2–5 Finger gemeinsam (20 % bei ≥ 0,12 px/ms oder Schnipsen 10 % bei ≥ 0,5 px/ms, kein Zoomen) → „left_2“ …
 * - Gesten: tap_2–5, double_tap_1–5 (Fenster 300 ms, Abprallen 250 ms), long_press_1–5 (600 ms, ruhig),
 *   edge_left/right/top/bottom (1 Finger aus dem äußeren 5-%-Rand nach innen). Ein Tippen mit 1 Finger meldet sie nie.
 * Wie bisher bei ShellyElevate wird nur beobachtet: die Berührung wirkt im Dashboard unverändert weiter.
 */
object Gestures {
    private const val SLOP_FRACTION = 0.02f
    private const val MIN_SLOP_PX = 12f
    private const val LONG_PRESS_MS = 600L
    private const val EDGE_BAND_FRACTION = 0.05f
    private const val MIN_EDGE_BAND_PX = 24f
    private const val SINGLE_DISTANCE_FRACTION = 1f / 3f
    private const val SINGLE_MIN_VELOCITY = 1.0f
    private const val MULTI_DISTANCE_FRACTION = 0.2f
    private const val MULTI_MIN_VELOCITY = 0.12f
    private const val FLICK_DISTANCE_FRACTION = 0.1f
    private const val FLICK_MIN_VELOCITY = 0.5f
    private const val DEAD_ZONE_FRACTION = 0.03f
    private const val AGREE_COS = 0.5f
    private const val PINCH_RATIO = 0.4f
    private const val DOUBLE_TAP_MS = 300L
    private const val BOUNCE_MS = 250L

    var publishSwipes = false; private set
    var publishGestures = false; private set
    /** Ereignis an die Integration: (Art „swipe“|„gesture“, Typ). */
    var onEvent: ((String, String) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var w = 0f
    private var h = 0f

    private class Track(val sx: Float, val sy: Float) { var ex = sx; var ey = sy }
    private val tracks = LinkedHashMap<Int, Track>()
    private var startMs = 0L
    private var lastJoinMs = 0L
    private var maxPointers = 0
    private var serial = 0
    private var longPressSerial = -1
    private var active = false

    // Tipp-Folge (TapSequencer)
    private var pending = false
    private var pendingFingers = 1
    private var pendingUpMs = 0L
    private var bounceUntilMs = 0L
    private var lastDownMs = -1L

    fun attach(ctx: Context) {
        val p = ctx.getSharedPreferences("gestures", Context.MODE_PRIVATE)
        publishSwipes = p.getBoolean("publish_swipes", false); publishGestures = p.getBoolean("publish_gestures", false)
    }

    fun configure(ctx: Context, c: JSONObject) {
        if (c.has("publish_swipes")) publishSwipes = c.optBoolean("publish_swipes")
        if (c.has("publish_gestures")) publishGestures = c.optBoolean("publish_gestures")
        ctx.getSharedPreferences("gestures", Context.MODE_PRIVATE).edit()
            .putBoolean("publish_swipes", publishSwipes).putBoolean("publish_gestures", publishGestures).apply()
    }

    fun state(o: JSONObject): JSONObject = o.put("publish_swipes", publishSwipes).put("publish_gestures", publishGestures)

    private val slop get() = maxOf(MIN_SLOP_PX, minOf(w, h) * SLOP_FRACTION)

    /** Jede Berührung (MainActivity.dispatchTouchEvent), auch die verschluckte Aufweck-Berührung: [ignore] = nicht auswerten. */
    fun onTouch(e: MotionEvent, width: Int, height: Int, ignore: Boolean) {
        if (!publishSwipes && !publishGestures) return
        w = width.toFloat(); h = height.toFloat()
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracks.clear(); active = !ignore; serial++; maxPointers = 1
                startMs = now; lastJoinMs = now; lastDownMs = now
                tracks[e.getPointerId(0)] = Track(e.x, e.y)
                val s = serial
                if (active) handler.postDelayed({ checkLongPress(s) }, LONG_PRESS_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                tracks[e.getPointerId(i)] = Track(e.getX(i), e.getY(i))
                maxPointers = maxOf(maxPointers, e.pointerCount); lastJoinMs = now
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) tracks[e.getPointerId(i)]?.let { it.ex = e.getX(i); it.ey = e.getY(i) }
            MotionEvent.ACTION_POINTER_UP -> { val i = e.actionIndex; tracks[e.getPointerId(i)]?.let { it.ex = e.getX(i); it.ey = e.getY(i) } }
            MotionEvent.ACTION_UP -> {
                tracks[e.getPointerId(0)]?.let { it.ex = e.x; it.ey = e.y }
                lastDownMs = -1
                if (active) finish(now)
                active = false
            }
            MotionEvent.ACTION_CANCEL -> { active = false; lastDownMs = -1; serial++ }
        }
    }

    private fun still(): Boolean = tracks.values.all { hypot(it.ex - it.sx, it.ey - it.sy) <= slop }

    private fun checkLongPress(s: Int) {
        if (s != serial || !active || !still()) return
        longPressSerial = s
        report(sequence("long_press", maxPointers.coerceIn(1, 5), startMs, SystemClock.uptimeMillis()))
    }

    private fun finish(now: Long) {
        val list = tracks.values.toList()
        val total = now - startMs
        val edge = edge(list, total)
        val swipe = if (edge != null) null else swipe(list, now - if (maxPointers > 1) lastJoinMs else startMs)
        val press = if (edge != null || swipe != null || !still()) null
            else (if (total >= LONG_PRESS_MS) "long_press" else "tap") to maxPointers.coerceIn(1, 5)
        if (serial != longPressSerial) {
            report(sequence(edge?.let { "edge" to 0 }?.first ?: press?.first, press?.second ?: 1, startMs, now, edge))
            scheduleFlush()
        }
        swipe?.let { if (publishSwipes) onEvent?.invoke("swipe", it) }
    }

    /** Tipp-Folge nach TapSequencer.onTouchEnd; liefert die zu meldenden Gesten-IDs. */
    private fun sequence(kind: String?, fingers: Int, downMs: Long, upMs: Long, edge: String? = null): List<String> {
        val out = ArrayList<String>(2)
        val tap = kind == "tap"
        if (tap && downMs < bounceUntilMs) return out
        if (pending) {
            if (tap && downMs - pendingUpMs <= DOUBLE_TAP_MS) {
                if (fingers == pendingFingers) {
                    pending = false
                    if (pendingFingers > 1) bounceUntilMs = upMs + BOUNCE_MS
                    out += "double_tap_$pendingFingers"; return out
                }
                if (pendingFingers > 1 && downMs - pendingUpMs <= BOUNCE_MS) return out
            }
            pending = false
            out += "tap_$pendingFingers"
        }
        if (kind == null) return out
        if (!tap) { out += if (kind == "edge") "edge_$edge" else "${kind}_$fingers"; return out }
        pending = true; pendingFingers = fingers; pendingUpMs = upMs
        return out
    }

    private fun scheduleFlush() {
        if (!pending) return
        val at = pendingUpMs + DOUBLE_TAP_MS
        handler.postAtTime({
            if (pending && SystemClock.uptimeMillis() >= pendingUpMs + DOUBLE_TAP_MS && !(lastDownMs >= pendingUpMs)) {
                pending = false; report(listOf("tap_$pendingFingers"))
            }
        }, at)
    }

    private fun report(ids: List<String>) {
        if (!publishGestures) return
        for (id in ids) if (id != "tap_1") onEvent?.invoke("gesture", id)
    }

    /** GestureClassifier.classifyEdge: ein Finger aus dem Randstreifen nach innen. */
    private fun edge(list: List<Track>, totalMs: Long): String? {
        if (maxPointers != 1 || list.size != 1 || w <= 0f || h <= 0f) return null
        val t = list[0]
        val dx = t.ex - t.sx; val dy = t.ey - t.sy
        val horizontal = abs(dx) >= abs(dy)
        val travel = if (horizontal) abs(dx) else abs(dy)
        val velocity = travel / totalMs.coerceAtLeast(1L)
        val screen = minOf(w, h)
        val far = travel >= screen * MULTI_DISTANCE_FRACTION && velocity >= MULTI_MIN_VELOCITY
        val flick = travel >= screen * FLICK_DISTANCE_FRACTION && velocity >= FLICK_MIN_VELOCITY
        if (!far && !flick) return null
        val bandX = maxOf(MIN_EDGE_BAND_PX, w * EDGE_BAND_FRACTION)
        val bandY = maxOf(MIN_EDGE_BAND_PX, h * EDGE_BAND_FRACTION)
        return if (horizontal) when {
            dx > 0 && t.sx <= bandX -> "left"
            dx < 0 && t.sx >= w - bandX -> "right"
            else -> null
        } else when {
            dy > 0 && t.sy <= bandY -> "top"
            dy < 0 && t.sy >= h - bandY -> "bottom"
            else -> null
        }
    }

    /** SwipeClassifier.classify; Ereignistyp wie die ShellyElevate-Integration: „up“ bzw. „left_2“. */
    private fun swipe(list: List<Track>, durationMs: Long): String? {
        if (list.isEmpty() || maxPointers <= 0) return null
        val screen = minOf(w, h)
        val duration = durationMs.coerceAtLeast(1L).toFloat()
        if (maxPointers == 1) {
            val p = list.first()
            val dx = p.ex - p.sx; val dy = p.ey - p.sy
            if (abs(dy) <= abs(dx)) return null
            if (abs(dy) <= screen * SINGLE_DISTANCE_FRACTION || abs(dy) / duration <= SINGLE_MIN_VELOCITY) return null
            return if (dy < 0) "up" else "down"
        }
        val n = list.size
        if (n < 2) return null
        val dead = screen * DEAD_ZONE_FRACTION
        var moving = 0; var sumDx = 0f; var sumDy = 0f
        for (t in list) {
            val dx = t.ex - t.sx; val dy = t.ey - t.sy
            if (hypot(dx, dy) <= dead) continue
            moving++; sumDx += dx; sumDy += dy
        }
        if (moving < 2 || moving * 2 < n) return null
        val mdx = sumDx / moving; val mdy = sumDy / moving
        val len = hypot(mdx, mdy)
        if (len <= 0f) return null
        val ux = mdx / len; val uy = mdy / len
        val vertical = abs(mdy) >= abs(mdx)
        val sign = if (vertical) (if (mdy < 0) -1f else 1f) else (if (mdx < 0) -1f else 1f)
        var travel = 0f
        for (t in list) {
            val dx = t.ex - t.sx; val dy = t.ey - t.sy
            val l = hypot(dx, dy)
            if (l <= dead) continue
            if (dx * ux + dy * uy < AGREE_COS * l) return null
            val along = (if (vertical) dy else dx) * sign
            if (along > travel) travel = along
        }
        val meanTravel = abs(if (vertical) mdy else mdx)
        // Zoomen: Spreizen/Schließen um den Startschwerpunkt
        val cx = list.sumOf { it.sx.toDouble() }.toFloat() / n; val cy = list.sumOf { it.sy.toDouble() }.toFloat() / n
        var radial = 0f; var spread = 0f
        for (t in list) {
            val rx = t.sx - cx; val ry = t.sy - cy
            radial += (t.ex - t.sx) * rx + (t.ey - t.sy) * ry
            spread += hypot(rx, ry)
        }
        if (spread > 0f && abs(radial / spread) > maxOf(PINCH_RATIO * meanTravel, dead)) return null
        val velocity = travel / duration
        val far = travel >= screen * MULTI_DISTANCE_FRACTION && velocity >= MULTI_MIN_VELOCITY
        val flick = travel >= screen * FLICK_DISTANCE_FRACTION && velocity >= FLICK_MIN_VELOCITY
        if (!far && !flick) return null
        val dir = if (vertical) (if (mdy < 0) "up" else "down") else (if (mdx < 0) "left" else "right")
        return "${dir}_${maxPointers.coerceIn(2, 5)}"
    }
}
