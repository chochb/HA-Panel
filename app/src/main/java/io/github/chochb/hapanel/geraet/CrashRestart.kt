package io.github.chochb.hapanel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import kotlin.system.exitProcess

/**
 * Selbstneustart nach einem Absturz (HP-060, Variante „nur Selbstneustart“): Ein unerwarteter Fehler plant über den
 * AlarmManager den Start der Oberfläche in [DELAY_MS] und beendet dann den Prozess wie bisher. Dashboard, Sensoren,
 * Relais und Tasten sind so nach wenigen Sekunden wieder da. Höchstens [MAX] Neustarts in [WINDOW_MS], damit ein
 * Fehler beim Start keine Schleife erzeugt (danach greift nur noch der Wächter in [AutostartService]).
 *
 * Ab 3.3.5b5 (#64): Hilft auch der sichere Modus nicht, geht der Absturz an Android (Standard-Handler) statt stumm
 * killProcess. Android zählt ihn dann als Absturz, zeigt „HA Panel wird wiederholt beendet“ und startet die App nicht
 * mehr als Startbildschirm neu (Emulator 8.1: Launcher bleibt vorn; die Startbildschirm-Wahl selbst bleibt gesetzt),
 * auf Shelly ist dann Stargate vorn statt eines schwarzen Bildschirms. Vorher wird der adb-Rückfall sofort geprüft.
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
            val handled = try { onCrash(app, t, e) } catch (_: Throwable) { false }
            if (handled) {
                // ab 1.67: Prozess selbst beenden statt Standard-Handler, sonst bleibt der System-Dialog
                // „HA Panel wurde beendet“ über dem neu gestarteten Dashboard stehen (Test HP-060, 27.11.2026)
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(10)
            }
            previous?.uncaughtException(t, e)
        }
    }

    /** true, wenn der Absturz übernommen ist (Neustart geplant): dann ohne System-Dialog beenden; false = an Android. */
    private fun onCrash(ctx: Context, t: Thread, e: Throwable): Boolean {
        Log.e("HaPanelLog", "Absturz", e)
        // ab 3.1b6: Stacktrace für den Diagnose-Download sichern (auch ohne Autostart)
        try { CrashStore.save(ctx, t, e) } catch (_: Throwable) {}
        // ab 3.3.4b7 (Int#56): beim nächsten Verbinden an die Integration melden (Reparatur in HA)
        try { SafeMode.rememberCrash(ctx, e) } catch (_: Throwable) {}
        if (!Autostart.enabled(ctx)) return false
        val prefs = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val recent = prefs.getString("crash_times", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            .filter { it <= now }  // nach einem Geräteneustart beginnt elapsedRealtime neu
        val ok = CrashBudget.allowed(recent, now, MAX, WINDOW_MS)
        // commit(): der Prozess endet gleich danach
        prefs.edit().putString("crash_times", CrashBudget.remember(recent, now, MAX, WINDOW_MS).joinToString(",")).commit()
        // ab 3.3.4b7 (Int#56): Budget erschöpft → noch ein Start im sicheren Modus (ohne Dashboard, mit HA verbunden).
        // Stürzt auch der ab, bleibt es wie bisher beim Wächter des Autostart-Dienstes.
        val safe = !ok && !SafeMode.active(ctx)
        if (safe) SafeMode.enter(ctx, e)
        AppLog.add("Absturz: ${e.javaClass.simpleName}: ${e.message} – ${when { ok -> "Neustart in ${DELAY_MS / 1000} s"; safe -> "Neustart im sicheren Modus"; else -> "kein Neustart ($MAX in 5 min)" }}")
        if (!ok && !safe) {
            // ab 3.3.5b5 (#64): adb-Rückfall nicht erst per Wecker (der kam in der Schleife nie dran), dann an Android
            try { AdbCtl.guard(ctx) } catch (_: Throwable) {}
            return false
        }
        val pi = PendingIntent.getActivity(ctx, 4712,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.set(AlarmManager.ELAPSED_REALTIME, now + DELAY_MS, pi)
        return true
    }
}
