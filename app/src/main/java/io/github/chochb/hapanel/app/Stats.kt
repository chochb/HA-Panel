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
        // ab 3.4b1: free storage (app data partition) and CPU temperature + Android thermal status
        runCatching {
            val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            o.put("storage_free", r1(st.availableBytes / 1073741824.0)).put("storage_total_gb", r1(st.totalBytes / 1073741824.0))
        }
        cpuTemp()?.let { o.put("cpu_temp", it) }
        wifiRssi(ctx)?.let { o.put("wifi_rssi", it) }   // ab 3.4.10a: Verbindungsanalyse (schwacher Empfang)
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            // number, not text: the integration's stats schema only takes numbers (older ones would drop the whole message)
            o.put("thermal_status", pm.currentThermalStatus)
        }
        return o
    }

    /** WLAN-Empfang in dBm (null: kein WLAN, z. B. LAN, oder nicht lesbar). */
    @Suppress("DEPRECATION")
    fun wifiRssi(ctx: Context): Int? = runCatching {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        wm.connectionInfo?.rssi?.takeIf { it in -126..-1 }
    }.getOrNull()

    /**
     * WLAN-Details für die Verbindungsanalyse (ab 3.4.11): Band in GHz, Verbindungsgeschwindigkeit in Mbit/s und eine
     * kurze Kennung des Access Points (Hash der BSSID – die MAC selbst verlässt das Display nicht). null ohne WLAN.
     */
    @Suppress("DEPRECATION")
    fun wifiDetails(ctx: Context): JSONObject? = runCatching {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val info = wm.connectionInfo ?: return@runCatching null
        if (info.networkId == -1 && info.rssi <= -127) return@runCatching null
        val o = JSONObject()
        info.frequency.takeIf { it > 0 }?.let { f -> o.put("band", if (f >= 5900) 6 else if (f >= 4900) 5 else 2.4) }
        info.linkSpeed.takeIf { it > 0 }?.let { o.put("link_mbps", it) }
        info.bssid?.takeIf { it != "02:00:00:00:00:00" && it.isNotEmpty() }?.let { b ->
            val h = java.security.MessageDigest.getInstance("SHA-256").digest(b.lowercase().toByteArray())
            o.put("ap", h.take(3).joinToString("") { "%02x".format(it) })
        }
        o.takeIf { it.length() > 0 }
    }.getOrNull()

    private var thermalZone: File? = null
    private var thermalSearched = false

    /**
     * CPU/SoC temperature in °C from the first readable thermal zone whose type names the CPU/SoC (soc-thermal,
     * cpu-thermal, cpu0 …), else the first readable zone with a plausible value. Null if none is readable.
     */
    private fun cpuTemp(): Double? {
        if (!thermalSearched) {
            thermalSearched = true
            val zones = (File("/sys/class/thermal").listFiles() ?: emptyArray()).filter { it.name.startsWith("thermal_zone") }.sortedBy { it.name }
            fun ok(z: File) = runCatching { File(z, "temp").readText().trim().toDouble() }.getOrNull()?.let { it > 0 } == true
            thermalZone = zones.firstOrNull { z ->
                val t = runCatching { File(z, "type").readText().trim().lowercase() }.getOrDefault("")
                (t.contains("cpu") || t.contains("soc")) && ok(z)
            } ?: zones.firstOrNull { ok(it) }
        }
        val raw = runCatching { File(thermalZone ?: return null, "temp").readText().trim().toDouble() }.getOrNull() ?: return null
        val c = if (raw > 1000) raw / 1000.0 else raw   // millidegrees on most kernels
        return if (c in 1.0..150.0) r1(c) else null
    }

    /** IP und MAC der aktiven Schnittstelle (für adb und die Zuordnung zum Kandidaten in der Integration). */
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

    /**
     * Gerät (ab 1.50, HP-035): welche Funktionen HA Panel bereitstellen kann (unabhängig davon, ob sie gerade
     * eingeschaltet sind – das meldet takes_over). Ab 1.58 stand-alone, ohne Abfrage von ShellyElevate.
     */
    fun hardware(ctx: android.content.Context): org.json.JSONObject {
        val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as? android.hardware.SensorManager
        val light = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT) != null
        // ab 1.57 (HP-039/HP-040): Sensoren, Relais, Tasten/Eingang aus Hardware; dazu Ausstattung (Relais, Ereignisquellen)
        val provides = listOfNotNull("start", if (Screen.available) "screen" else null, if (Screen.available && (light || MotionCam.hasCamera)) "brightness" else null) +
            Hardware.provides() + "gestures"   // ab 1.99 (HP-068): Ereignisse „Wischen“ und „Geste“
        val hw = Hardware.info()
        return org.json.JSONObject().put("provides", org.json.JSONArray(provides))
            .put("model", hw.optString("model")).put("relays", hw.optInt("relays")).put("buttons", hw.optJSONArray("buttons"))
            .put("leds", hw.optInt("leds"))   // ab 3.4b1: button LEDs (XL)
            .put("vendor", hw.optString("vendor")).put("title", hw.optString("title"))   // ab 2.32: device profile
            .put("gestures", org.json.JSONArray(Gestures.haNames()))
            .put("gesture_combos", Gestures.json())  // ab 2.29 (HP-108): Gesten-Builder übernimmt sie beim ersten Kontakt
    }

    /** Funktionen, die HA Panel gerade selbst übernimmt. */
    fun takesOver(ctx: android.content.Context): List<String> = listOfNotNull(if (Screen.enabled) "screen" else null,
        if (Screen.enabled && Screen.autoBrightness) "brightness" else null,
        // ab 1.39: Start nach dem Neustart des Displays (Autostart.ready)
        if (Autostart.ready(ctx)) "start" else null,
        // ab 1.54: HA Panel schaltet adb
        if (AdbCtl.control(ctx)) "adb" else null)
}
