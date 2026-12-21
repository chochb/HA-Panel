package io.github.chochb.hapanel

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Hardware report (ab 2.32): what HA Panel can see on an unknown or new display, so that a device profile can be
 * written without having the device (NSPanel Pro, community testers). Sent on request „hw_report“; the integration
 * offers it as diagnostics download. Contains no network addresses, serial numbers or account data.
 */
object HwReport {
    private const val MAX_ENTRIES = 80

    fun build(ctx: Context): JSONObject {
        val dm = ctx.resources.displayMetrics
        return JSONObject()
            .put("app", BuildConfigLite.VERSION)
            .put("profile", Hardware.model?.name ?: JSONObject.NULL)
            // ab 3.0b4 (HP-128): Uhr und Zeitzone für die Selbstprüfung der Integration (3.0.0b2)
            .put("clock", JSONObject().put("ms", System.currentTimeMillis()).put("tz", java.util.TimeZone.getDefault().id))
            .put("build", JSONObject()
                .put("model", Build.MODEL).put("device", Build.DEVICE).put("product", Build.PRODUCT)
                .put("board", Build.BOARD).put("hardware", Build.HARDWARE).put("manufacturer", Build.MANUFACTURER)
                .put("brand", Build.BRAND).put("display", Build.DISPLAY).put("type", Build.TYPE)
                .put("sdk", Build.VERSION.SDK_INT).put("release", Build.VERSION.RELEASE)
                .put("abis", JSONArray(Build.SUPPORTED_ABIS.toList())))
            .put("screen", JSONObject().put("width", dm.widthPixels).put("height", dm.heightPixels)
                .put("density", dm.densityDpi).put("write_settings", android.provider.Settings.System.canWrite(ctx)))
            .put("sensors", sensors(ctx))
            .put("hw", Hardware.state())
            .put("backlight", nodes("/sys/class/backlight", listOf("brightness", "max_brightness", "bl_power")))
            .put("leds", nodes("/sys/class/leds", listOf("brightness")))
            .put("gpio", nodes("/sys/class/gpio", listOf("direction", "value")))
            .put("relay_nodes", nodes("/sys/class/strelay", emptyList()))
            // ab 3.3.9b2 (Int#60): the nodes the app actually switches (X2: leds/red_enable|green_enable), not only strelay
            .put("relay_files", Hardware.relayNodes())
            .put("climate_node", File("/sys/devices/platform/sht3x-user/sht3x_access").exists())
            .put("input", inputs())
            .put("home_apps", homeApps(ctx))
    }

    private fun sensors(ctx: Context): JSONArray {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return JSONArray()
        return JSONArray(sm.getSensorList(Sensor.TYPE_ALL).take(MAX_ENTRIES).map { s ->
            JSONObject().put("type", s.type).put("name", s.name).put("vendor", s.vendor)
                .put("max_range", s.maximumRange.toDouble()).put("resolution", s.resolution.toDouble())
        })
    }

    /** Entries of a sysfs class: per entry its files with readable/writable and (if readable) a short value. */
    private fun nodes(dir: String, files: List<String>): JSONArray {
        val d = File(dir)
        val names = (d.list() ?: return JSONArray()).sorted().take(MAX_ENTRIES)
        return JSONArray(names.map { n ->
            val o = JSONObject().put("name", n)
            for (f in files) {
                val file = File(d, "$n/$f")
                if (!file.exists()) continue
                val v = if (file.canRead()) runCatching { file.readText().trim().take(32) }.getOrNull() else null
                o.put(f, JSONObject().put("r", file.canRead()).put("w", file.canWrite()).put("v", v ?: JSONObject.NULL))
            }
            o
        })
    }

    private fun inputs(): JSONArray {
        val d = File("/sys/class/input")
        val names = (d.list() ?: return JSONArray()).filter { it.startsWith("event") }.sorted().take(MAX_ENTRIES)
        return JSONArray(names.map { n ->
            fun cap(c: String) = runCatching { File(d, "$n/device/capabilities/$c").readText().trim() }.getOrNull()
            JSONObject().put("node", n)
                .put("name", runCatching { File(d, "$n/device/name").readText().trim() }.getOrNull() ?: JSONObject.NULL)
                .put("readable", File("/dev/input/$n").canRead())
                .put("key", cap("key") ?: JSONObject.NULL).put("abs", cap("abs") ?: JSONObject.NULL)
        })
    }

    private fun homeApps(ctx: Context): JSONArray {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val list = runCatching { ctx.packageManager.queryIntentActivities(i, 0) }.getOrNull() ?: return JSONArray()
        return JSONArray(list.map { it.activityInfo.packageName + "/" + it.activityInfo.name }.distinct())
    }
}
