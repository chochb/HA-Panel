package io.github.chochb.hapanel

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup

/**
 * ab 2.54b10: Tippton. Displays haben keinen Vibrationsmotor; statt Haptik (Kartenoption „haptics“ u. a.) spielt die App
 * bei eingeschaltetem Tippton (Screen.touchSound, Seitenleiste bzw. HA-Panel-Einstellungen am Gerät) einen kurzen Klick,
 * wenn ein kurzes Tippen auf einem bedienbaren Element (klickbar oder lang klickbar) endet. Wischen löst keinen Ton aus.
 * ab 3.0b2: eigener Klick per AudioTrack über die Medienlautstärke. Der Systemklick (playSoundEffect) läuft über
 * STREAM_SYSTEM, das auf den Shelly-Displays im Lautlos-Klingelmodus stumm ist (X2 Arbeitszimmer: kein Ton).
 */
object TouchSound {
    private const val MAX_TAP_MS = 600L
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var moved = false
    private const val RATE = 22050
    private var track: AudioTrack? = null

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

    /** Probeklick (Einstellungen: Lautstärke geändert), auch bei ausgeschaltetem Tippton. */
    fun test(ctx: Context) = click(ctx)

    /** Kurzer Klick (~12 ms): 2,4-kHz-Ton mit schnellem Abklingen, einmal erzeugt, statisch wiederverwendet. */
    private fun buildTrack(): AudioTrack {
        val n = RATE * 12 / 1000
        val pcm = ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            (Math.sin(2 * Math.PI * 2400 * t) * Math.exp(-t * 450) * Short.MAX_VALUE * 0.9).toInt().toShort()
        }
        @Suppress("DEPRECATION")
        val tr = AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC)
        tr.write(pcm, 0, n)
        return tr
    }

    private fun click(@Suppress("UNUSED_PARAMETER") ctx: Context) {
        try {
            val t = track ?: buildTrack().also { track = it }
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            @Suppress("DEPRECATION") t.setStereoVolume(Screen.touchVolume / 100f, Screen.touchVolume / 100f)
            t.reloadStaticData()
            t.play()
        } catch (_: Exception) {
            track?.release(); track = null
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
