package io.github.chochb.hapanel

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.io.File

/**
 * adb am Display schalten (ab 1.54, HP-047).
 *
 * Die Integration schaltet über die bestehende HA-Verbindung (Auftrag set_adb), kein eigener Server am Display.
 * Recht WRITE_SECURE_SETTINGS vergibt die Integration per „pm grant“ (START_RIGHTS). Rückfall: AdbGuardReceiver läuft in
 * eigenem Prozess (:guard) und schaltet adb ein, wenn die App HA seit über 30 min nicht erreicht hat. Ab 3.3.5b5 prüft
 * auch der Absturz-Handler bei erschöpftem Budget sofort ([CrashRestart]).
 */
object AdbCtl {
    private const val PERM = "android.permission.WRITE_SECURE_SETTINGS"
    const val FALLBACK_MS = 30 * 60_000L
    private const val SEEN = "ha_seen"
    private const val STARGATE = "stargate"

    fun control(ctx: Context) = ctx.checkPermission(PERM, Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED

    fun enabled(ctx: Context) = try { Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 } catch (_: Exception) { false }

    fun set(ctx: Context, on: Boolean): Boolean = try {
        Settings.Global.putInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, if (on) 1 else 0)
    } catch (_: SecurityException) { false }

    fun state(ctx: Context): org.json.JSONObject = org.json.JSONObject().put("enabled", enabled(ctx)).put("control", control(ctx))

    /** Verbindung zu HA besteht: Zeitstempel als Dateizeit (vom Prozess :guard lesbar). */
    fun markSeen(ctx: Context) {
        try { val f = File(ctx.filesDir, SEEN); if (!f.exists()) f.createNewFile(); f.setLastModified(System.currentTimeMillis()) } catch (_: Exception) {}
    }

    /** Prüfung alle 15 min (nach Neustart und Update neu planen: AutostartReceiver). */
    fun schedule(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 5 * 60_000L, 15 * 60_000L,
                guardIntent(ctx, PendingIntent.FLAG_UPDATE_CURRENT) ?: return)
        } catch (_: Exception) {}
    }

    /**
     * ab 3.3.5b5 (#64): vom App-Start nur planen, wenn noch kein Wecker steht. Bisher stellte jeder Start den Wecker neu
     * auf „jetzt + 5 min“ – in einer Absturzschleife (HA Panel als Startbildschirm, Neustart alle paar Sekunden) kam
     * der Rückfall so nie dran und adb blieb aus.
     */
    fun scheduleIfMissing(ctx: Context) {
        if (guardIntent(ctx, PendingIntent.FLAG_NO_CREATE) == null) schedule(ctx)
    }

    private fun guardIntent(ctx: Context, flag: Int): PendingIntent? =
        PendingIntent.getBroadcast(ctx, 47, Intent(ctx, AdbGuardReceiver::class.java), flag or PendingIntent.FLAG_IMMUTABLE)

    /** Ab 2.11 (HP-088): Stargate-Modus – Shelly-App ist Startbildschirm, HA Panel ruht; adb bleibt an (Rückweg). */
    fun stargate(ctx: Context) = File(ctx.filesDir, STARGATE).exists()

    fun setStargate(ctx: Context, on: Boolean, home: String? = null) {
        val f = File(ctx.filesDir, STARGATE)
        try { if (on) f.writeText(home?.trim().orEmpty()) else f.delete() } catch (_: Exception) {}
    }

    /**
     * ab 2.48b2 (#15): original home screen of a non-Shelly device (eWeLink launcher, tablet launcher) as „pkg/activity“,
     * stored with the Stargate mode. Android may still start HA Panel as home (e.g. while the eWeLink launcher restarts);
     * MainActivity then hands over to this activity instead of ending the mode. Null on Shelly (Stargate is device owner).
     */
    fun originalHome(ctx: Context): android.content.ComponentName? = try {
        File(ctx.filesDir, STARGATE).takeIf { it.exists() }?.readText()?.trim()?.takeIf { "/" in it }
            ?.let { android.content.ComponentName.unflattenFromString(it) }
    } catch (_: Exception) { null }

    /** Im Stargate-Modus kurz nach dem Start nachprüfen (Shelly-Firmware schaltet adb beim Hochfahren ggf. aus). */
    fun scheduleSoon(ctx: Context) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            for ((code, delay) in listOf(48 to 30_000L, 49 to 120_000L, 50 to 300_000L)) {
                val pi = PendingIntent.getBroadcast(ctx, code, Intent(ctx, AdbGuardReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delay, pi)
            }
        } catch (_: Exception) {}
    }

    /** Rückfall: ohne HA-Verbindung seit 30 min adb einschalten. Ohne Zeitstempel (nie verbunden) nichts tun. */
    fun guard(ctx: Context): String {
        if (stargate(ctx)) return if (!control(ctx) || enabled(ctx)) "skip" else if (set(ctx, true)) "enabled" else "failed"
        val f = File(ctx.filesDir, SEEN)
        if (!f.exists() || !control(ctx) || enabled(ctx)) return "skip"
        if (System.currentTimeMillis() - f.lastModified() < FALLBACK_MS) return "ok"
        return if (set(ctx, true)) "enabled" else "failed"
    }
}

/** Läuft im Prozess :guard – unabhängig von der Oberfläche (auch wenn diese beim Start abstürzt). */
class AdbGuardReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val r = AdbCtl.guard(ctx)
        if (r == "enabled" || r == "failed") Log.w("HaPanelGuard", "adb-Rückfall: $r (keine HA-Verbindung seit über 30 min)")
    }
}
