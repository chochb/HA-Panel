package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper

/**
 * ab 3.4.8b3 (Int#72): Aktion hapanel.navigate (Integration ab 3.2.9b1) – Ansicht von HA aus öffnen, wie die Aktion
 * „Navigieren“ einer Karte (Pfad /dashboard/ansicht oder ansicht relativ zum Dashboard, anderes Dashboard vorübergehend).
 * Mit return_after geht das Display danach zurück an den Ort vor dem ersten Aufruf; ein neuer Aufruf verschiebt die Rückkehr.
 */
internal object RemoteNav {
    private val h = Handler(Looper.getMainLooper())
    private var back: Runnable? = null
    private var from: String? = null

    fun go(a: MainActivity, path: String, returnAfter: Int) {
        if (path.isBlank()) return
        back?.let { h.removeCallbacks(it) }; back = null
        val origin = from ?: a.currentLocation()
        from = null
        Screen.wake("on", "Aktion navigate")
        MoreInfo.current?.dismiss()
        AppLog.add("Aktion navigate: $path" + if (returnAfter > 0) " (zurück nach $returnAfter s)" else "")
        a.navigate(path)
        if (returnAfter > 0 && origin != null) {
            from = origin
            back = Runnable {
                back = null; from = null
                if (a.isFinishing || a.isDestroyed) return@Runnable
                AppLog.add("Aktion navigate: zurück nach $origin")
                a.navigate(origin, replace = true)
            }.also { h.postDelayed(it, returnAfter * 1000L) }
        }
    }
}
