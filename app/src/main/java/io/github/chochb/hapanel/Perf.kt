package io.github.chochb.hapanel

import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver

/**
 * Zeitmessung für hapanel-dev (Werkzeug perf): Zeilen im Log mit Tag HaPanelPerf.
 * build: Aufbau einer Ansicht (Hauptthread); show: von setContentView bis zum ersten Zeichnen;
 * first: erste gezeichnete Dashboard-Seite seit Prozessstart.
 */
object Perf {
    const val TAG = "HaPanelPerf"
    private var firstDone = false

    fun log(kind: String, msg: String) { Log.i(TAG, "$kind $msg") }

    /** Einmalig beim nächsten Zeichnen von v: Dauer seit t0 melden (und beim ersten Mal die Zeit seit Prozessstart). */
    fun firstDraw(v: View, what: String, t0: Long) {
        val l = object : ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() {
                if (done) return
                done = true
                val now = SystemClock.uptimeMillis()
                log("show", "${what.removePrefix("show ")} ms=${now - t0}")
                if (!firstDone) { firstDone = true; log("first", "ms=${now - Process.getStartUptimeMillis()}") }
                v.post { v.viewTreeObserver.takeIf { it.isAlive }?.removeOnDrawListener(this) }
            }
        }
        v.viewTreeObserver.addOnDrawListener(l)
    }
}
