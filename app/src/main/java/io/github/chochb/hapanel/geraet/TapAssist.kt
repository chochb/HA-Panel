package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup

/**
 * ab 3.4.6b3 (HP-157): größere Tippfläche um kleine Bedienelemente (Chips, Badges, Knöpfe in Kacheln, Nav-Leiste).
 *
 * Beim Aufsetzen des Fingers sucht die App ein kleines tippbares Element (kürzere Seite unter [targetDp]) in der Nähe.
 * Liegt der Finger in dessen vergrößerter Fläche (höchstens [maxGrowDp] je Seite), wird die ganze Berührung um den
 * Abstand dorthin verschoben – aber nur, wenn unter dem Finger sonst nichts Tippbares liegt oder nur ein Element, das das
 * kleine enthält (Karte dahinter). Ein benachbarter, eigener Knopf behält seine Berührung. Unter mehreren gewinnt das
 * nächste. Der Versatz bleibt für die ganze Berührung gleich: Wischen/Scrollen (Abstände) ändert sich nicht.
 *
 * Stufen (Integration: `tap_assist`, je Display): "off", "normal" (48 dp, bis 12 dp), "large" (64 dp, bis 20 dp).
 * Diagnose: Intent `--ez tap_debug true` zeigt kleine Elemente (rot) und ihre Tippflächen (grün).
 */
object TapAssist {
    val LEVELS = listOf("off", "normal", "large")

    internal class Level(val targetDp: Float, val maxGrowDp: Float)
    internal fun level(name: String): Level? = when (name) {
        "normal" -> Level(48f, 12f)
        "large" -> Level(64f, 20f)
        else -> null
    }

    private var dx = 0f
    private var dy = 0f
    private var active = false
    /** Zuletzt gemessene Suchzeit in µs (Diagnose). */
    var lastMicros = 0L; private set

    private val loc = IntArray(2)

    /** Element und seine vergrößerte Fläche (Bildschirmkoordinaten). */
    class Hit(val view: View, val rect: RectF, val grown: RectF)

    /**
     * Berührung prüfen; liefert das Ereignis (ggf. verschobene Kopie, vom Aufrufer zu recyceln, wenn != ev).
     */
    fun adjust(root: View, ev: MotionEvent): MotionEvent {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            active = false
            val lv = level(Screen.tapAssist) ?: return ev
            val t0 = SystemClock.elapsedRealtimeNanos()
            val target = find(root, ev.rawX, ev.rawY, lv)
            lastMicros = (SystemClock.elapsedRealtimeNanos() - t0) / 1000
            if (target != null) {
                // Punkt in die Fläche des Elements ziehen (1 px nach innen)
                val r = target.rect
                val nx = ev.rawX.coerceIn(r.left + 1f, r.right - 1f)
                val ny = ev.rawY.coerceIn(r.top + 1f, r.bottom - 1f)
                dx = nx - ev.rawX; dy = ny - ev.rawY
                active = dx != 0f || dy != 0f
            }
        }
        if (!active) return ev
        val c = MotionEvent.obtain(ev)
        c.offsetLocation(dx, dy)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) active = false
        return c
    }

    /** Ziel für den Punkt (x, y) oder null (Berührung bleibt, wo sie ist). */
    internal fun find(root: View, x: Float, y: Float, lv: Level): Hit? {
        val d = root.resources.displayMetrics.density
        val target = lv.targetDp * d; val maxGrow = lv.maxGrowDp * d
        val layer = topLayer(root, x, y) ?: return null
        val direct = deepestClickable(layer, x, y)
        // direkt getroffen und selbst klein: nichts zu tun
        if (direct != null && isSmall(direct, target)) return null
        var best: Hit? = null; var bestDist = Float.MAX_VALUE
        collect(layer, x, y, target, maxGrow) { h ->
            if (direct != null && !isAncestor(direct, h.view)) return@collect
            val dist = distance(h.rect, x, y)
            if (dist < bestDist) { bestDist = dist; best = h }
        }
        return best
    }

    private fun isSmall(v: View, target: Float): Boolean = minOf(v.width * v.scaleX, v.height * v.scaleY) < target

    private fun isAncestor(a: View, v: View): Boolean {
        var p = v.parent
        while (p is View) { if (p === a) return true; p = p.parent }
        return false
    }

    private fun distance(r: RectF, x: Float, y: Float): Float {
        val ddx = maxOf(r.left - x, 0f, x - r.right); val ddy = maxOf(r.top - y, 0f, y - r.bottom)
        return ddx * ddx + ddy * ddy
    }

    private fun bounds(v: View, out: RectF): RectF {
        v.getLocationOnScreen(loc)
        out.set(loc[0].toFloat(), loc[1].toFloat(), loc[0] + v.width * v.scaleX, loc[1] + v.height * v.scaleY)
        return out
    }

    private fun shown(v: View): Boolean = v.visibility == View.VISIBLE && v.alpha > 0.05f && v.width > 0 && v.height > 0

    /** Oberste Ebene unter dem Punkt: von oben das erste Kind der Wurzel(n), das den Punkt enthält und Kinder hat. */
    private fun topLayer(root: View, x: Float, y: Float): View? {
        var v: View = root
        val r = RectF()
        // durch einfache Hüllen (decor → content) bis zur ersten Ebene mit mehreren Kindern
        while (v is ViewGroup && v.childCount == 1) v = v.getChildAt(0)
        if (v !is ViewGroup) return v
        for (i in v.childCount - 1 downTo 0) {
            val c = v.getChildAt(i)
            if (c !is Overlay && shown(c) && bounds(c, r).contains(x, y)) return c
        }
        return null
    }

    private fun deepestClickable(v: View, x: Float, y: Float): View? {
        if (!shown(v)) return null
        if (!bounds(v, RectF()).contains(x, y)) return null
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) deepestClickable(v.getChildAt(i), x, y)?.let { return it }
        return if (v.isEnabled && (v.isClickable || v.isLongClickable)) v else null
    }

    private fun collect(v: View, x: Float, y: Float, target: Float, maxGrow: Float, found: (Hit) -> Unit) {
        val r = RectF()
        fun walk(w: View) {
            if (!shown(w)) return
            bounds(w, r)
            // Teilbaum überspringen, wenn der Punkt auch mit größter Vergrößerung nicht hineinreicht
            if (x < r.left - maxGrow || x > r.right + maxGrow || y < r.top - maxGrow || y > r.bottom + maxGrow) return
            if (w.isEnabled && (w.isClickable || w.isLongClickable) && minOf(r.width(), r.height()) < target) {
                val gx = ((target - r.width()) / 2f).coerceIn(0f, maxGrow)
                val gy = ((target - r.height()) / 2f).coerceIn(0f, maxGrow)
                val g = RectF(r.left - gx, r.top - gy, r.right + gx, r.bottom + gy)
                if (g.contains(x, y)) found(Hit(w, RectF(r), g))
            }
            if (w is ViewGroup) for (i in 0 until w.childCount) walk(w.getChildAt(i))
        }
        walk(v)
    }

    /** Alle kleinen Elemente der obersten Ebene (Diagnose-Overlay). */
    internal fun smallTargets(root: View): List<Hit> {
        val lv = level(Screen.tapAssist) ?: level("normal")!!
        val d = root.resources.displayMetrics.density
        val target = lv.targetDp * d; val maxGrow = lv.maxGrowDp * d
        val out = ArrayList<Hit>()
        val r = RectF()
        fun walk(w: View) {
            if (!shown(w) || w is Overlay) return
            if (w.isEnabled && (w.isClickable || w.isLongClickable)) {
                bounds(w, r)
                if (minOf(r.width(), r.height()) < target) {
                    val gx = ((target - r.width()) / 2f).coerceIn(0f, maxGrow)
                    val gy = ((target - r.height()) / 2f).coerceIn(0f, maxGrow)
                    out += Hit(w, RectF(r), RectF(r.left - gx, r.top - gy, r.right + gx, r.bottom + gy))
                }
            }
            if (w is ViewGroup) for (i in 0 until w.childCount) walk(w.getChildAt(i))
        }
        walk(root)
        return out
    }

    /** Diagnose: Overlay über dem Fenster ein/aus. */
    fun debug(root: ViewGroup, on: Boolean) {
        (0 until root.childCount).map { root.getChildAt(it) }.filterIsInstance<Overlay>().forEach { root.removeView(it) }
        if (on) root.addView(Overlay(root.context, root), ViewGroup.LayoutParams(-1, -1))
        AppLog.add("Tippflächen-Diagnose: ${if (on) "an" else "aus"} (Stufe ${Screen.tapAssist}, letzte Suche $lastMicros µs)")
    }

    private class Overlay(ctx: Context, private val root: View) : View(ctx) {
        private val small = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.RED }
        private val grown = Paint().apply { style = Paint.Style.FILL; color = Color.argb(60, 0, 200, 0) }
        private val me = IntArray(2)
        init { isClickable = false; isFocusable = false }
        override fun onDraw(c: Canvas) {
            getLocationOnScreen(me)
            c.save(); c.translate(-me[0].toFloat(), -me[1].toFloat())
            for (h in smallTargets(root)) { c.drawRect(h.grown, grown); c.drawRect(h.rect, small) }
            c.restore()
            postInvalidateDelayed(1000)
        }
    }
}
