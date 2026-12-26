package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ab 3.4.5b6 (HA-Panel#88): Speicherbericht. Wächst der Heap nach der Speicherbereinigung stark (Leck), zählt die App
 * selbst, welche Objekte ihn füllen: Heap-Dump in den Cache, Klassen-Histogramm ([HprofHistogram]) auf dem Gerät,
 * Dump sofort löschen. Es bleiben nur Klassennamen mit Anzahl und Größe sowie Zähler der App (Rückrufe, Abos, Seiten)
 * – keine Texte, Entitäten oder Dashboard-Inhalte. Ergebnis im App-Log und im HA-Diagnose-Download (DiagReport).
 *
 * Wann: einmal als Vergleich („start“), sobald die App [BASELINE_AFTER_MS] läuft und ruhig ist; danach („growth“), wenn
 * der Heap nach der Bereinigung das [GROWTH_FACTOR]-fache des Vergleichs und mindestens [GROWTH_MIN_BYTES] mehr erreicht,
 * höchstens alle [MIN_GAP_MS]. Ein Dump hält die App 1–3 s an; der Auslöser kommt aus [MemCare] (nur in Ruhe).
 */
object MemReport {
    private const val BASELINE_AFTER_MS = 15 * 60_000L
    private const val MIN_GAP_MS = 6 * 3_600_000L
    private const val GROWTH_FACTOR = 3
    private const val GROWTH_MIN_BYTES = 48L shl 20
    private const val KEEP = 3
    private const val TOP = 30

    private var app: Context? = null
    /** Zähler der Oberfläche (Hauptthread), von MainActivity gesetzt. */
    var counters: (() -> JSONObject)? = null
    @Volatile private var baseline = 0L
    @Volatile private var lastGrowth = 0L
    @Volatile private var busy = false

    fun init(ctx: Context) { if (app == null) app = ctx.applicationContext }

    /** Aus dem MemCare-Thread direkt nach Runtime.gc(): belegter Heap danach. */
    fun afterGc(used: Long) {
        if (busy || app == null) return
        val now = SystemClock.elapsedRealtime()
        if (baseline == 0L) {
            // Laufzeit des Prozesses, nicht des Geräts
            if (now - android.os.Process.getStartElapsedRealtime() >= BASELINE_AFTER_MS) { baseline = used; take("start", used) }
            return
        }
        if (used >= baseline * GROWTH_FACTOR && used - baseline >= GROWTH_MIN_BYTES && (lastGrowth == 0L || now - lastGrowth >= MIN_GAP_MS)) {
            lastGrowth = now
            take("growth", used)
        }
    }

    /** Bericht jetzt erstellen (blockiert den aufrufenden Hintergrund-Thread). */
    fun take(why: String, used: Long = usedHeap()): JSONObject? {
        val ctx = app ?: return null
        if (busy) return null
        busy = true
        val dump = File(ctx.cacheDir, "memreport.hprof")
        try {
            // Platz für den Dump (ungefähr so groß wie der belegte Heap) mit Reserve
            if (ctx.cacheDir.usableSpace < used * 2 + (64L shl 20)) { AppLog.add("Speicherbericht ($why): zu wenig freier Speicherplatz"); return null }
            val ui = uiCounters()
            // Müll vorher einsammeln: der Dump zählt sonst auch Unerreichbares
            Runtime.getRuntime().gc()
            val t0 = SystemClock.uptimeMillis()
            android.os.Debug.dumpHprofData(dump.absolutePath)
            val tDump = SystemClock.uptimeMillis() - t0
            val h = HprofHistogram.read(dump, TOP)
            dump.delete()
            val rep = JSONObject()
                .put("why", why)
                .put("at", System.currentTimeMillis())
                .put("uptime_min", (SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) / 60_000)
                .put("heap_used_mb", used shr 20)
                .put("heap_max_mb", Runtime.getRuntime().maxMemory() shr 20)
                .put("baseline_mb", baseline shr 20)
                .put("objects", h.objects)
                .put("objects_mb", h.bytes shr 20)
                .put("dump_ms", tDump)
                .put("parse_ms", SystemClock.uptimeMillis() - t0 - tDump)
                .put("counters", ui)
                .put("classes", JSONArray().apply { for (r in h.rows) put(JSONArray().put(r.name).put(r.count).put(r.bytes)) })
            save(ctx, rep)
            AppLog.add("Speicherbericht ($why): Heap ${used shr 20} MB (Vergleich ${baseline shr 20} MB), ${h.objects} Objekte, Dump ${tDump} ms; Zähler $ui")
            AppLog.add("Speicherbericht ($why) größte Klassen: " + h.rows.take(12).joinToString("; ") { "${it.name} ${it.count}× ${it.bytes / 1024} KB" })
            return rep
        } catch (e: Throwable) {
            AppLog.add("Speicherbericht ($why) fehlgeschlagen: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            return null
        } finally {
            dump.delete()
            busy = false
        }
    }

    /** Gespeicherte Berichte (neueste zuletzt) für den Diagnose-Download. */
    fun json(ctx: Context): JSONArray = try {
        File(ctx.filesDir, "memreport.json").takeIf { it.exists() }?.readText()?.let { JSONArray(it) } ?: JSONArray()
    } catch (_: Exception) { JSONArray() }

    private fun save(ctx: Context, rep: JSONObject) {
        val all = json(ctx)
        // der letzte „start“ bleibt immer erhalten (Vergleich), dazu die neuesten anderen
        val list = (0 until all.length()).mapNotNull { all.optJSONObject(it) } + rep
        val start = list.lastOrNull { it.optString("why") == "start" }
        val rest = list.filter { it.optString("why") != "start" }.takeLast(KEEP - 1)
        val keep = JSONArray()
        start?.let { keep.put(it) }
        rest.forEach { keep.put(it) }
        File(ctx.filesDir, "memreport.json").writeText(keep.toString())
    }

    private fun usedHeap(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    /** Zähler auf dem Hauptthread lesen (HashMaps der Oberfläche), höchstens 2 s warten. */
    private fun uiCounters(): JSONObject {
        val f = counters ?: return JSONObject()
        if (Looper.myLooper() == Looper.getMainLooper()) return try { f() } catch (e: Exception) { JSONObject().put("error", e.toString()) }
        var out = JSONObject()
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { try { out = f() } catch (e: Exception) { out = JSONObject().put("error", e.toString()) } finally { done.countDown() } }
        return if (done.await(2, TimeUnit.SECONDS)) out else JSONObject().put("error", "timeout")
    }
}
