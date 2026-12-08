package io.github.chochb.hapanel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Eigener Start (ab 1.38):
 * - [AutostartReceiver]: nach dem Neustart des Displays (und nach einem Update der App) Dienst und Oberfläche starten.
 * - [AutostartService]: Vordergrunddienst mit Wächter – ist HA Panel bei eingeschaltetem Bildschirm länger als
 *   [GRACE_MS] nicht vorn (Absturz, Launcher, andere App), holt er es zurück.
 * Ab Android 10 darf eine App sich aus dem Hintergrund nur mit „Über anderen Apps einblenden“ (SYSTEM_ALERT_WINDOW)
 * nach vorn holen; das Recht wird bei der Installation per adb gesetzt (appops). Abschaltbar: Prefs „autostart“
 * (adb: --ez autostart false).
 */
object Autostart {
    const val GRACE_MS = 60_000L
    const val CHECK_MS = 30_000L
    private const val CHANNEL = "hapanel_autostart"

    /** Oberfläche vorn (onResume … onPause) und Zeitpunkt, seit dem sie es nicht mehr ist. */
    @Volatile var visible = false
    @Volatile var hiddenSince = SystemClock.elapsedRealtime()

    fun enabled(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("autostart", true)

    private fun bootCount(ctx: Context): Int =
        try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) } catch (_: Exception) { -1 }

    /** Startmeldung dieses Systemstarts erhalten (Hersteller-Startsperren verwerfen sie sonst still, z. B. Unisoc im X2). */
    fun markBoot(ctx: Context) { ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putInt("boot_seen", bootCount(ctx)).apply() }

    /**
     * Startet sich HA Panel nachweislich selbst? An, Recht „Über anderen Apps einblenden“ (ab Android 10 nötig) und
     * Startmeldung in diesem Systemstart erhalten. Nur dann meldet die App „start“ an die Integration (takes_over).
     */
    fun ready(ctx: Context): Boolean {
        if (!enabled(ctx)) return false
        if (Build.VERSION.SDK_INT >= 29 && !android.provider.Settings.canDrawOverlays(ctx)) return false
        val bc = bootCount(ctx)
        return bc >= 0 && ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getInt("boot_seen", -2) == bc
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean("autostart", on).apply()
        if (on) startService(ctx) else ctx.stopService(Intent(ctx, AutostartService::class.java))
        AppLog.add("Autostart: ${if (on) "an" else "aus"}")
    }

    fun startService(ctx: Context) {
        if (!enabled(ctx)) return
        val i = Intent(ctx, AutostartService::class.java)
        try { if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
        catch (e: Exception) { AppLog.add("Autostart-Dienst nicht gestartet: ${e.message}") }
    }

    fun launch(ctx: Context, why: String) {
        AppLog.add("Autostart: Oberfläche starten ($why)")
        try {
            ctx.startActivity(Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } catch (e: Exception) { AppLog.add("Autostart: Start abgelehnt: ${e.message}") }
    }

    fun notification(ctx: Context): Notification {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "HA Panel", NotificationManager.IMPORTANCE_MIN))
            Notification.Builder(ctx, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(ctx).setPriority(Notification.PRIORITY_MIN)
        }.setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("HA Panel").setOngoing(true).build()
    }
}

const val ACTION_STARGATE = "io.github.chochb.hapanel.STARGATE"
const val ACTION_ADMIN_OFF = "io.github.chochb.hapanel.ADMIN_OFF"

class AutostartReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AppLog.init(ctx)
        AdbCtl.schedule(ctx)  // Rückfall adb nach Neustart/Update neu planen (auch ohne Autostart)
        // ab 2.11 (HP-088): Stargate-Modus per adb (am broadcast -a io.github.chochb.hapanel.STARGATE --ez on true|false)
        // ab 2.50b2: Geräteadministrator abgeben (vor „pm uninstall“; dpm remove-active-admin geht nur bei Test-Apps)
        if (intent.action == ACTION_ADMIN_OFF) {
            runCatching {
                (ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager)
                    .removeActiveAdmin(AdminReceiver.component(ctx))
            }.onFailure { AppLog.add("Geräteadministrator: ${it.message}") }
            AppLog.add("Geräteadministrator abgegeben")
            return
        }
        if (intent.action == ACTION_STARGATE) {
            val on = intent.getBooleanExtra("on", true)
            AdbCtl.setStargate(ctx, on, intent.getStringExtra("home"))   // ab 2.48b2: --es home pkg/activity (non-Shelly)
            AppLog.add("Stargate-Modus: ${if (on) "an" else "aus"}")
            if (on) {
                AdbCtl.set(ctx, true)
                ctx.stopService(Intent(ctx, AutostartService::class.java))
                // Oberfläche und HA-Verbindung beenden; ohne laufenden Dienst startet Android den Prozess nicht neu
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 500)
            }
            return
        }
        if (AdbCtl.stargate(ctx)) {
            // Shelly Stargate ist Startbildschirm: nur adb an lassen (Rückweg für HA Panel), nichts starten
            AdbCtl.set(ctx, true)
            AdbCtl.scheduleSoon(ctx)
            return
        }
        if (!Autostart.enabled(ctx)) return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON", Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) Autostart.markBoot(ctx)
                Autostart.startService(ctx)
                Autostart.launch(ctx, intent.action ?: "")
            }
        }
    }
}

class AutostartService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val check = object : Runnable {
        override fun run() {
            if (!Autostart.enabled(this@AutostartService)) { stopSelf(); return }
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val interactive = if (Build.VERSION.SDK_INT >= 20) pm.isInteractive else @Suppress("DEPRECATION") pm.isScreenOn
            if (!Autostart.visible && interactive && SystemClock.elapsedRealtime() - Autostart.hiddenSince > Autostart.GRACE_MS) {
                Autostart.launch(this@AutostartService, "nicht vorn")
                Autostart.hiddenSince = SystemClock.elapsedRealtime()
            }
            handler.postDelayed(this, Autostart.CHECK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        CrashRestart.install(this)
        // ab 1.94: Typ ausdrücklich (Manifest nennt auch „microphone“; ab Android 14 nur mit erteiltem Mikrofon-Recht)
        if (Build.VERSION.SDK_INT >= 34) {
            val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            startForeground(4711, Autostart.notification(this), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                (if (mic) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))
        } else startForeground(4711, Autostart.notification(this))
        handler.postDelayed(check, Autostart.CHECK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); super.onDestroy() }

    override fun onBind(intent: Intent?): IBinder? = null
}
