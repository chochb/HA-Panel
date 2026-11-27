package io.github.chochb.hapanel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log

/**
 * Selbstneustart nach einem Absturz (HP-060, Variante „nur Selbstneustart“): Ein unerwarteter Fehler plant über den
 * AlarmManager den Start der Oberfläche in [DELAY_MS] und beendet dann den Prozess wie bisher. Dashboard, Sensoren,
 * Relais und Tasten sind so nach wenigen Sekunden wieder da. Höchstens [MAX] Neustarts in [WINDOW_MS], damit ein
 * Fehler beim Start keine Schleife erzeugt (danach greift nur noch der Wächter in [AutostartService]).
 */
object CrashRestart {
    const val DELAY_MS = 2_000L
    const val MAX = 3
    const val WINDOW_MS = 5 * 60_000L
    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { onCrash(app, e) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
    }

    private fun onCrash(ctx: Context, e: Throwable) {
        Log.e("HaPanelLog", "Absturz", e)
        if (!Autostart.enabled(ctx)) return
        val prefs = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val recent = prefs.getString("crash_times", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            .filter { it <= now }  // nach einem Geräteneustart beginnt elapsedRealtime neu
        val ok = CrashBudget.allowed(recent, now, MAX, WINDOW_MS)
        // commit(): der Prozess endet gleich danach
        prefs.edit().putString("crash_times", CrashBudget.remember(recent, now, MAX, WINDOW_MS).joinToString(",")).commit()
        AppLog.add("Absturz: ${e.javaClass.simpleName}: ${e.message} – ${if (ok) "Neustart in ${DELAY_MS / 1000} s" else "kein Neustart ($MAX in 5 min)"}")
        if (!ok) return
        val pi = PendingIntent.getActivity(ctx, 4712,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.set(AlarmManager.ELAPSED_REALTIME, now + DELAY_MS, pi)
    }
}
