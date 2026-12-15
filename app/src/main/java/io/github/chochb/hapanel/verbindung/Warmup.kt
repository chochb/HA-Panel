package io.github.chochb.hapanel

import android.content.Context
import java.util.Locale

/**
 * Beim Start im Hintergrund vorladen, was der erste Aufbau sonst im Hauptthread lädt:
 * Symbolschrift (Mdi, 8000 Namen) und ICU-Daten für Datums-/Zahlformate (erste Uhr-Karte auf dem X2 sonst ~0,7 s).
 */
object Warmup {
    @Volatile private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        Thread({
            val t0 = android.os.SystemClock.uptimeMillis()
            try { Mdi.init(app) } catch (_: Throwable) {}
            try {
                for (loc in listOf(Locale.getDefault(), Locale.GERMANY)) {
                    val now = java.util.Date()
                    android.icu.text.DateFormat.getTimeInstance(android.icu.text.DateFormat.SHORT, loc).format(now)
                    android.icu.text.DateFormat.getDateInstance(android.icu.text.DateFormat.MEDIUM, loc).format(now)
                    android.icu.text.SimpleDateFormat("EEE d. MMM HH:mm", loc).format(now)
                    android.icu.text.DateTimePatternGenerator.getInstance(loc).getBestPattern("EEEdMMM")
                    if (loc == Locale.getDefault()) { HaTime.time(now.time); HaTime.relative(now.time) }
                    android.icu.text.NumberFormat.getInstance(loc).format(1234.5)
                    java.text.NumberFormat.getInstance(loc).format(1234.5)
                }
                android.icu.util.TimeZone.getDefault()
            } catch (_: Throwable) {}
            Perf.log("warmup", "ms=${android.os.SystemClock.uptimeMillis() - t0}")
        }, "hapanel-warmup").apply { priority = Thread.NORM_PRIORITY }.start()
    }
}
