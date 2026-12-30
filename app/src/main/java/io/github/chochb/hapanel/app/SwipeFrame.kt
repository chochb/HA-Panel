package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Waagerechtes Wischen zwischen Ansichten. Greift erst bei deutlich waagerechter Bewegung
 * (3x Touch-Slop, doppelt so weit wie senkrecht). Regler sperren das Abfangen selbst
 * (requestDisallowInterceptTouchEvent), sobald sie gezogen werden – dann wird nicht gewischt.
 * Ab 3.4.8b3 (#101): Berührungen, die in einer Webansicht (iframe-Karte, Web-Karte) beginnen, gehören ganz der Seite
 * (eigene waagerechte Regler mit touch-action: none); ohne Ziel in der Richtung (nur eine Ansicht) wird gar nicht gewischt.
 * Mit onDrag/onDragEnd folgt die Seite dem Finger (dx ab dem Erkennen der Geste, vx in px/s); ohne nur onSwipe beim Loslassen.
 */
class SwipeFrame(ctx: Context, private val onSwipe: (Int) -> Unit) : FrameLayout(ctx) {
    var swipeEnabled = true
    var onDrag: ((Float) -> Unit)? = null
    var onDragEnd: ((Float, Float) -> Unit)? = null
    /** Ab 1.99 (HP-068): Finger geht waagerecht los (1× Slop, Richtung 1/-1) – Ebenen vorbereiten, bevor gewischt wird. */
    var onPrime: ((Int) -> Unit)? = null
    /** Berührung ohne Wischen beendet (nach onPrime). */
    var onRelease: (() -> Unit)? = null
    /** Ab 3.4.8b3 (#101): gibt es in Richtung dir (1 = nach links wischen, -1 = nach rechts) ein Ziel? Sonst kein Wischen. */
    var canSwipe: ((Int) -> Boolean)? = null
    private var primed = false
    private val slop1 = ViewConfiguration.get(ctx).scaledTouchSlop
    private var xs = 0f
    private var vt: VelocityTracker? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop * 3
    private var x0 = 0f
    private var y0 = 0f
    private var swiping = false
    private var blocked = false
    private val rect = Rect()
    private val loc = IntArray(2)

    /** Liegt der Aufsetzpunkt auf einem Regler? Dann gehoert die Geste dem Regler. */
    private fun onSlider(v: View, x: Int, y: Int): Boolean {
        if (v.visibility != View.VISIBLE) return false
        v.getLocationOnScreen(loc)
        rect.set(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
        if (!rect.contains(x, y)) return false
        if (v is Slider || v is android.webkit.WebView) return true
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) if (onSlider(v.getChildAt(i), x, y)) return true
        return false
    }

    private fun check(e: MotionEvent): Boolean {
        val dx = e.x - x0
        val dy = e.y - y0
        if (!swiping && canSwipe?.invoke(if (dx < 0) 1 else -1) == false) return false
        if (!primed && !swiping && abs(dx) > slop1 && abs(dx) > abs(dy)) { primed = true; onPrime?.invoke(if (dx < 0) 1 else -1) }
        if (!swiping && abs(dx) > slop && abs(dx) > 2 * abs(dy)) { swiping = true; xs = e.x }
        return swiping
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (!swipeEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; swiping = false; primed = false
                blocked = onSlider(this, e.rawX.toInt(), e.rawY.toInt())
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
            }
            MotionEvent.ACTION_MOVE -> { vt?.addMovement(e); return !blocked && check(e) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!swipeEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; swiping = false; primed = false
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (check(e)) onDrag?.invoke(e.x - xs)
            }
            MotionEvent.ACTION_UP -> {
                vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val end = onDragEnd
                if (swiping && end != null) end(e.x - xs, vx)
                else if (swiping && abs(e.x - x0) > width * 0.18f) onSwipe(if (e.x - x0 < 0) 1 else -1)
                if (!swiping) release()
                swiping = false; primed = false; vt?.recycle(); vt = null
            }
            MotionEvent.ACTION_CANCEL -> {
                if (swiping) onDragEnd?.invoke(0f, 0f) else release()
                swiping = false; primed = false; vt?.recycle(); vt = null
            }
        }
        return true
    }

    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (disallow) release()
        super.requestDisallowInterceptTouchEvent(disallow)
    }

    private fun release() {
        if (primed && !swiping) { primed = false; onRelease?.invoke() }
    }
}
