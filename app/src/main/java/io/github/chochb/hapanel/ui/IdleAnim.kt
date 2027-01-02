package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor

/**
 * ab 3.3.9b6: gemeinsamer Takt für Dauer-Animationen im Leerlauf (animierte Wettersymbole von clock-weather-card,
 * Welle der M3-Regler). Vorher plante jede Ansicht ihr Neuzeichnen selbst (alle 50 ms bzw. in jedem Bild); zueinander
 * versetzt ergab das am XL ~50 Bilder/s Dauer-Neuzeichnen und über einen CPU-Kern, auch unter dem Schoner.
 * Jetzt zeichnen alle im selben Bild, 20 Bilder/s (Android 7/8: 10), und ruhen, solange der Schoner sie ganz verdeckt.
 * Ansichten melden sich in onDraw mit [schedule] für den nächsten Takt an und rechnen ihre Lage aus [now].
 * Andere Bildschleifen (Uhr, Schoner-Wetter) rastern mit [delayToGrid] auf dieselben Zeitpunkte.
 */
object IdleAnim {
    /** Takt: 50 ms, auf schwachen Geräten (Android 7/8: X2, NSPanel) 100 ms – dort kostet jedes Bild ~15 ms Renderzeit. */
    val PERIOD_MS = if (android.os.Build.VERSION.SDK_INT < 28) 100L else 50L
    private const val COVERED_CHECK_MS = 1000L
    private val handler = Handler(Looper.getMainLooper())
    private val views: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())
    private val paused: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())
    private val checks = java.util.WeakHashMap<View, Change>()
    private var posted = false
    private var pausedPosted = false

    /** ab 3.4.13b1: fragt im Takt, ob sich das Bild einer Ansicht sichtbar ändert; sonst kein invalidate(). */
    fun interface Change { fun changed(): Boolean }

    /** true, wenn v gerade ganz verdeckt ist (Schoner über dem Dashboard); dann ruht seine Animation. */
    var covered: (View) -> Boolean = { false }

    private val tick: Runnable = Runnable {
        posted = false
        val list = views.toList()
        views.clear()
        var again: MutableList<View>? = null
        for (v in list) {
            if (!v.isAttachedToWindow) { checks.remove(v); continue }
            val ch = checks[v]
            when {
                covered(v) -> paused.add(v)
                ch == null || ch.changed() -> { checks.remove(v); v.invalidate() }
                else -> (again ?: mutableListOf<View>().also { again = it }).add(v)
            }
        }
        again?.let { for (v in it) views.add(v); if (!posted) { posted = true; handler.postDelayed(tick, delayToGrid(PERIOD_MS.toDouble())) } }
        if (paused.isNotEmpty() && !pausedPosted) { pausedPosted = true; handler.postDelayed(recheck, COVERED_CHECK_MS) }
    }

    private val recheck = Runnable {
        pausedPosted = false
        val list = paused.toList()
        paused.clear()
        for (v in list) if (v.isAttachedToWindow) schedule(v)
    }

    /**
     * ab 3.4.13b1: wie [schedule], zeichnet v aber erst neu, wenn [change] eine sichtbare Änderung meldet (bis dahin nur
     * die Frage je Takt). Kleine Wettersymbole im Streifen bewegen sich je Takt oft nur um Bruchteile eines Pixels –
     * vorher zeichnete die clock-weather-card am X2 alle ~21 Symbole in jedem Takt neu.
     */
    fun scheduleIfChanged(v: View, change: Change) { checks[v] = change; schedule(v) }

    /** v im nächsten gemeinsamen Takt neu zeichnen (aus onDraw aufrufen, solange animiert wird). */
    fun schedule(v: View) {
        views.add(v)
        if (!posted) { posted = true; handler.postDelayed(tick, delayToGrid(PERIOD_MS.toDouble())) }
    }

    /**
     * ab 3.4.2b1: nächstes Bild einer Dauer-Animation, die ihr Neuzeichnen selbst plant (eigene Bildrate). Liegt v ganz
     * unter dem Schoner (auch dem deckenden Musik-Schoner), nur einmal je Sekunde nachsehen statt weiterzuzeichnen –
     * vorher zeichneten z. B. die Wellenleiste der M3-Medienkarte oder Energiefluss-Linien darunter mit bis zu 60 Bildern/s.
     * delayMs 0 = nächstes Bild (postInvalidateOnAnimation).
     */
    fun redraw(v: View, delayMs: Long = 0L) {
        when {
            // ab 3.4.12b5 aufs Sekundenraster: jedes fremde invalidate() (z. B. Positionsmeldung) startete sonst eine weitere,
            // versetzte 1-s-Kette, die nie zusammenfiel – die Wellenleiste zeichnete unter dem Musik-Schoner so mit ~16 Bildern/s
            covered(v) -> v.postInvalidateDelayed(delayToGrid(COVERED_CHECK_MS.toDouble()))
            delayMs <= 0L -> v.postInvalidateOnAnimation()
            else -> v.postInvalidateDelayed(delayMs)
        }
    }

    /**
     * ab 3.4.12b5: nächstes Bild einer Dauer-Animation im gemeinsamen Takt (20 bzw. 10 Bilder/s) statt in jedem vsync.
     * Für Wellen, die laufen, solange etwas läuft (Wiedergabe, Saugroboter, Fortschritt) – die Wellenleiste der
     * M3-Medienkarte zeichnete bei laufender Wiedergabe mit 60 Bildern/s (X2 Zusammenspiel S4 rot seit 3.4.9b1).
     * Kurze Übergänge (Amplitude ein/aus) weiter mit [redraw] ohne Verzögerung.
     */
    fun loop(v: View) = redraw(v, delayToGrid(PERIOD_MS.toDouble()))

    /** ab 3.4.12b5: Wellenphase aus der Zeit statt je Bild; radPerFrame = bisheriger Schritt je Bild bei 60 Bildern/s (Tempo bleibt). */
    fun wavePhase(radPerFrame: Float): Float = -((now() * radPerFrame * 0.06) % (2 * Math.PI)).toFloat()

    /** Zeit auf den Takt gerundet (ms): alle Ansichten eines Bildes rechnen mit derselben Zeit. */
    fun now(): Long = SystemClock.uptimeMillis() / PERIOD_MS * PERIOD_MS

    /** Wartezeit bis zum nächsten Vielfachen von stepMs (uptime) – Schleifen mit Vielfachen desselben Rasters fallen ins selbe Bild. */
    fun delayToGrid(stepMs: Double): Long {
        val now = SystemClock.uptimeMillis().toDouble()
        val next = (floor(now / stepMs) + 1) * stepMs
        return ceil(next - now).toLong().coerceAtLeast(1)
    }
}
