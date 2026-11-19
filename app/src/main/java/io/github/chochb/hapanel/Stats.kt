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
 * hapanel/device/state „stats“. Android 8 sperrt /proc/stat für Apps – Systemlast daher aus /proc/loadavg je Kern.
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
            val l1 = File("/proc/loadavg").readText().trim().split(" ")[0].toDouble()
            o.put("load", r1((l1 / cores * 100).coerceAtMost(100.0))).put("load_1m", l1).put("cores", cores)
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
}
