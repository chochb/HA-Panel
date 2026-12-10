package io.github.chochb.hapanel

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup

/**
 * ab 2.54b10: Tippton. Displays haben keinen Vibrationsmotor; statt Haptik (Kartenoption „haptics“ u. a.) spielt die App
 * bei eingeschaltetem Tippton (Screen.touchSound, Seitenleiste bzw. HA-Panel-Einstellungen am Gerät) einen kurzen Klick,
 * wenn ein kurzes Tippen auf einem bedienbaren Element (klickbar oder lang klickbar) endet. Wischen löst keinen Ton aus.
 * playSoundEffect mit Lautstärke spielt unabhängig von der Android-Einstellung „Töne bei Berührung“.
 */
object TouchSound {
    private const val MAX_TAP_MS = 600L
    private const val VOLUME = 0.5f
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false
    private var audio: AudioManager? = null

    fun onTouch(root: View, ev: MotionEvent) {
        if (!Screen.touchSound) return
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; downAt = SystemClock.uptimeMillis(); moved = false }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(root.context).scaledTouchSlop
                if (Math.abs(ev.rawX - downX) > slop || Math.abs(ev.rawY - downY) > slop) moved = true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> moved = true
            MotionEvent.ACTION_UP -> {
                if (moved || SystemClock.uptimeMillis() - downAt > MAX_TAP_MS) return
                if (hitsControl(root, ev.rawX.toInt(), ev.rawY.toInt())) click(root.context)
            }
        }
    }

    private fun click(ctx: Context) {
        try {
            val a = audio ?: (ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audio = it } ?: return
            a.playSoundEffect(AudioManager.FX_KEY_CLICK, VOLUME)
        } catch (_: Exception) {
        }
    }

    private val loc = IntArray(2)

    /** Liegt unter dem Punkt (Bildschirmkoordinaten) ein sichtbares, bedienbares Element? */
    private fun hitsControl(v: View, x: Int, y: Int): Boolean {
        if (v.visibility != View.VISIBLE || !v.isEnabled && v !is ViewGroup) return false
        v.getLocationOnScreen(loc)
        if (x < loc[0] || y < loc[1] || x >= loc[0] + v.width || y >= loc[1] + v.height) return false
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) if (hitsControl(v.getChildAt(i), x, y)) return true
        return v.isEnabled && (v.isClickable || v.isLongClickable)
    }
}
