package io.github.chochb.hapanel

import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ScrollView

/**
 * ab 3.4b3: Karten weit außerhalb des sichtbaren Bereichs der Seite nicht in die Zeichenliste aufnehmen.
 *
 * Messung XL 22.12. (lange Masonry-Ansicht, 58 Karten): nach dem Glas-Fix bremste der RenderThread – er geht in
 * jedem Bild den ganzen Baum aller Karten durch (prepareTree/syncFrameState ~15 ms), auch der unsichtbaren. Wie
 * eine RecyclerView zeichnet die Spalte nur Karten im Fenster „sichtbar ± eine Bildschirmhöhe“; ändert sich beim
 * Scrollen, welche Karten darin liegen, wird nur die Spalte neu aufgezeichnet (billig, Karten behalten ihre Listen).
 * Nur bei Hardware-Zeichnung (Momentaufnahmen per Software-Canvas zeichnen weiter alles) und nur in einer ScrollView.
 */
class ScrollCull(private val owner: ViewGroup) {
    private var sv: ScrollView? = null
    private var drawnKey = 0L
    private val listener = ViewTreeObserver.OnScrollChangedListener {
        if (sv != null && windowKey() != drawnKey) owner.invalidate()
    }

    fun attached() {
        var p = owner.parent
        while (p != null && p !is ScrollView) p = p.parent
        sv = p as? ScrollView
        if (sv != null) owner.viewTreeObserver.addOnScrollChangedListener(listener)
    }

    fun detached() {
        if (sv != null) owner.viewTreeObserver.removeOnScrollChangedListener(listener)
        sv = null
    }

    /** Lage des Koordinatenursprungs des Besitzers im Inhalt der ScrollView; null, wenn die Kette unterbrochen ist. */
    private fun ownerTop(s: ScrollView): Float? {
        var y = 0f
        var cur: View = owner
        while (true) {
            y += cur.top + cur.translationY
            val p = cur.parent as? View ?: return null
            if (p === s) return y
            y -= p.scrollY
            cur = p
        }
    }

    private fun window(s: ScrollView): Pair<Float, Float> {
        val m = s.height.toFloat()
        return (s.scrollY - m) to (s.scrollY + s.height + m)
    }

    private fun inside(c: View, top: Float, win: Pair<Float, Float>): Boolean {
        val t = top + c.top + c.translationY
        return t + c.height >= win.first && t <= win.second
    }

    /** Fingerabdruck der Karten im Fenster (welche Kinder gezeichnet würden). */
    private fun windowKey(): Long {
        val s = sv ?: return 0L
        val top = ownerTop(s) ?: return 0L
        val win = window(s)
        var k = 1L
        for (i in 0 until owner.childCount) if (inside(owner.getChildAt(i), top, win)) k = k * 31 + i + 1
        return k
    }

    /** Vor dispatchDraw: Fingerabdruck merken. */
    fun beforeDraw(c: Canvas) { drawnKey = if (c.isHardwareAccelerated) windowKey() else 0L }

    /** true = Kind nicht zeichnen (weit außerhalb). */
    fun skip(c: Canvas, child: View): Boolean {
        if (!c.isHardwareAccelerated) return false
        val s = sv ?: return false
        if (s.height <= 0) return false
        val top = ownerTop(s) ?: return false
        return !inside(child, top, window(s))
    }
}
