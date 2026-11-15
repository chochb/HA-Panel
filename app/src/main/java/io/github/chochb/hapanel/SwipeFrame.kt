package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Waagerechtes Wischen zwischen Ansichten. Greift erst bei deutlich waagerechter Bewegung
 * (3x Touch-Slop, doppelt so weit wie senkrecht). Regler sperren das Abfangen selbst
 * (requestDisallowInterceptTouchEvent), sobald sie gezogen werden – dann wird nicht gewischt.
 */
class SwipeFrame(ctx: Context, private val onSwipe: (Int) -> Unit) : FrameLayout(ctx) {
    var swipeEnabled = true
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
        if (v is Slider) return true
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) if (onSlider(v.getChildAt(i), x, y)) return true
        return false
    }

    private fun check(e: MotionEvent): Boolean {
        val dx = e.x - x0
        val dy = e.y - y0
        if (abs(dx) > slop && abs(dx) > 2 * abs(dy)) swiping = true
        return swiping
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (!swipeEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; swiping = false
                blocked = onSlider(this, e.rawX.toInt(), e.rawY.toInt())
            }
            MotionEvent.ACTION_MOVE -> return !blocked && check(e)
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!swipeEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; swiping = false }
            MotionEvent.ACTION_MOVE -> check(e)
            MotionEvent.ACTION_UP -> {
                val dx = e.x - x0
                if (swiping && abs(dx) > width * 0.18f) onSwipe(if (dx < 0) 1 else -1)
                swiping = false
            }
            MotionEvent.ACTION_CANCEL -> swiping = false
        }
        return true
    }
}
