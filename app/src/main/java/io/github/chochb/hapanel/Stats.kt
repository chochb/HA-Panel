package io.github.chochb.hapanel

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.File

/**
 * Messwerte für die Integration (Sensoren Systemlast, Arbeitsspeicher, App-CPU, App-Speicher), alle 60 s per
 * hapanel/device/state „stats“. Systemweite CPU-Auslastung ist für Apps nicht messbar: /proc/stat ist gesperrt, und
 * die Leerlaufzeit aus /proc/uptime ist auf dem X2 (Kerne gehen per sprdhotplug offline) unbrauchbar. Gemeldet wird
 * daher die Linux-Systemlast (loadavg, 1 min) – auf Android zählen wartende Kernel-Threads mit, im Leerlauf ~6.
 * App-CPU aus /proc/self/stat (utime+stime) als Anteil der gesamten CPU seit der letzten Messung.
 */
object Stats {
    private var lastTicks = -1L
    private var lastWall = 0L

    private fun r1(v: Double) = Math.round(v * 10) / 10.0

    fun collect(ctx: Context): JSONObject {
        val o = JSONObject()
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        runCatching {
            val l = File("/proc/loadavg").readText().trim().split(" ")
            o.put("loadavg", l[0].toDouble()).put("load_5m", l[1].toDouble()).put("load_15m", l[2].toDouble()).put("cores", cores)
        }
        runCatching {
            val mi = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
            val total = mi.totalMem / 1048576; val free = mi.availMem / 1048576
            o.put("ram", r1((total - free) * 100.0 / total)).put("ram_total_mb", total).put("ram_free_mb", free).put("low_memory", if (mi.lowMemory) 1 else 0)
        }
        runCatching {
            val f = File("/proc/self/stat").readText().substringAfterLast(')').trim().split(" ")
            val ticks = f[11].toLong() + f[12].toLong()
            val now = SystemClock.elapsedRealtime()
            if (lastTicks >= 0 && now > lastWall) {
                val hz = Os.sysconf(OsConstants._SC_CLK_TCK).takeIf { it > 0 } ?: 100L
                o.put("app_cpu", r1(((ticks - lastTicks).toDouble() / hz) / ((now - lastWall) / 1000.0 * cores) * 100))
            }
            lastTicks = ticks; lastWall = now
        }
        runCatching {
            val dm = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            val rt = Runtime.getRuntime()
            o.put("app_ram", dm.totalPss / 1024).put("app_heap_mb", (rt.totalMemory() - rt.freeMemory()) / 1048576)
        }
        return o
    }

    /** IP und MAC der aktiven Schnittstelle (für die Zuordnung zum ShellyElevate-Gerät in der Integration). */
    fun network(): JSONObject {
        val o = JSONObject()
        runCatching {
            val ifs = java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
            val nif = ifs.firstOrNull { it.name == "wlan0" } ?: ifs.firstOrNull { it.name.startsWith("eth") } ?: ifs.firstOrNull()
            nif?.inetAddresses?.toList()?.firstOrNull { it is java.net.Inet4Address }?.let { o.put("ip", it.hostAddress) }
            nif?.hardwareAddress?.takeIf { it.size == 6 }?.joinToString(":") { "%02x".format(it) }
                ?.takeIf { it != "02:00:00:00:00:00" }?.let { o.put("mac", it) }
        }
        return o
    }

    const val ELEVATE_PACKAGE = "me.rapierxbox.shellyelevatev2"

    /**
     * Gerät und Betriebsart (ab 1.50, HP-035): ob ShellyElevate installiert ist und welche Funktionen HA Panel selbst
     * bereitstellen kann (unabhängig davon, ob sie gerade eingeschaltet sind – das meldet takes_over).
     */
    fun hardware(ctx: android.content.Context): org.json.JSONObject {
        val elevate = org.json.JSONObject()
        try {
            val pi = ctx.packageManager.getPackageInfo(ELEVATE_PACKAGE, 0)
            elevate.put("installed", pi.applicationInfo?.enabled != false).put("version", pi.versionName ?: "")
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            elevate.put("installed", false)
        }
        val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
        val light = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT) != null
        // ab 1.57 (HP-039/HP-040): Sensoren, Relais, Tasten/Eingang aus Hardware; dazu Ausstattung (Relais, Ereignisquellen)
        val provides = listOfNotNull("start", if (Screen.available) "screen" else null, if (Screen.available && light) "brightness" else null) +
            Hardware.provides()
        val hw = Hardware.info()
        return org.json.JSONObject().put("elevate", elevate).put("provides", org.json.JSONArray(provides))
            .put("model", hw.optString("model")).put("relays", hw.optInt("relays")).put("buttons", hw.optJSONArray("buttons"))
    }

    /** Funktionen, die HA Panel selbst übernimmt (die Integration prüft danach ShellyElevate). */
    fun takesOver(ctx: android.content.Context): List<String> = listOfNotNull(if (Screen.enabled) "screen" else null,
        if (Screen.enabled && Screen.autoBrightness) "brightness" else null,
        // ab 1.39: Start nach dem Neustart des Displays (Autostart.ready) – ShellyElevate kann dann in den Lite-Modus
        if (Autostart.ready(ctx)) "start" else null,
        // ab 1.54: HA Panel schaltet adb (ShellyElevate „ADB über WLAN“ dann aus)
        if (AdbCtl.control(ctx)) "adb" else null)
}
