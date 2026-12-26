package io.github.chochb.hapanel

import android.content.ComponentCallbacks2
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * ab 2.06 (HP-049): Speicher-Spitzen begrenzen. Befund XL 28.11.2026: ohne Bedienung wächst die App um etwa
 * 4 MB/min (Zustandsmeldungen, Diagramme), ART sammelt bei 256 MB Grenze und heapmaxfree 32 MB erst spät ein –
 * PSS bis 283 MB, nach einer Speicherbereinigung 130 MB (kein Leck). Bitmaps liegen im Native-Heap und werden erst
 * mit ihrem Java-Objekt frei, daher steigt auch der Native-Heap mit.
 * Darum: in Ruhe (keine Berührung seit IDLE_MS) alle INTERVAL_MS eine gleichzeitige Bereinigung im Hintergrund
 * (Pause < 1 ms), zusätzlich kurz nach jedem Neuaufbau aller Seiten; bei Speichermangel Bild-Caches leeren.
 */
object MemCare {
    private const val INTERVAL_MS = 120_000L
    private const val IDLE_MS = 5_000L
    private const val AFTER_REBUILD_MS = 4_000L

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastTouch = 0L
    @Volatile private var lastGc = 0L
    @Volatile private var running = false
    private var started = false
    private var count = 0

    private val tick = object : Runnable {
        override fun run() { maybeGc("ruhe", INTERVAL_MS); main.postDelayed(this, 30_000) }
    }
    private val afterRebuild = Runnable { maybeGc("neuaufbau", 0L) }

    fun start() { if (!started) { started = true; main.postDelayed(tick, 30_000) } }
    fun stop() { started = false; main.removeCallbacks(tick); main.removeCallbacks(afterRebuild) }

    /** Aus dispatchTouchEvent: Bedienung läuft, nicht bereinigen. */
    fun touched() { lastTouch = SystemClock.uptimeMillis() }

    /** ms since the last touch (pre-building waits for a quiet display). */
    fun idleMs(): Long = SystemClock.uptimeMillis() - lastTouch

    /** Alle Seiten wurden neu gebaut: die alten Ansichten (und ihre Bitmaps) sind Müll. */
    fun rebuilt() { main.removeCallbacks(afterRebuild); main.postDelayed(afterRebuild, AFTER_REBUILD_MS) }

    private fun maybeGc(why: String, minGap: Long) {
        val now = SystemClock.uptimeMillis()
        if (running || now - lastGc < minGap) return
        if (now - lastTouch < IDLE_MS) { if (why == "neuaufbau") rebuilt(); return }
        running = true; lastGc = now
        Thread({
            try {
                val t0 = SystemClock.uptimeMillis()
                // ab 2.12: Runtime.gc() – System.gc() sammelt unter Android nur nach runFinalization (Befund XL: ms=0, PSS 370 MB)
                Runtime.getRuntime().gc()
                // ab 3.4.5b6 (HA-Panel#88): belegter Heap nach der Bereinigung – wächst er stark, Speicherbericht
                MemReport.afterGc(Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() })
                // alle 10 Läufe PSS ins Log (Debug.getPss liest smaps, ~50 ms)
                if (count++ % 10 == 0) Perf.log("mem", "gc=$why ms=${SystemClock.uptimeMillis() - t0} pss=${Debug.getPss() / 1024}MB")
            } catch (_: Throwable) {
            } finally { running = false }
        }, "MemCare").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /** onTrimMemory: bei knappem Speicher Caches leeren (werden bei Bedarf neu geladen bzw. gezeichnet). */
    fun trim(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return  // RUNNING_LOW, UI_HIDDEN, BACKGROUND …
        Images.trim(); SvgLite.trim(); MapTiles.trim(); Shadows.trim()
        Perf.log("mem", "trim level=$level")
        maybeGc("trim", 0L)
    }
}
