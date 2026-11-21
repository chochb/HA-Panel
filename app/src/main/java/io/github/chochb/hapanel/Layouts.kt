package io.github.chochb.hapanel

import android.content.Context
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/**
 * 12-Spalten-Raster wie hui-section: Zeile --ha-section-grid-row-height (56), Abstände --ha-section-grid-column-gap
 * und --ha-section-grid-row-gap (je 8). Ausgeblendete Karten ruecken nach.
 */
class SectionGrid(ctx: Context, private val columns: Int = 12) : ViewGroup(ctx) {
    private val gap = ctx.dpf(Theme.len("var(--ha-section-grid-column-gap, 8px)") ?: 8f).toInt()
    private val rgap = ctx.dpf(Theme.len("var(--ha-section-grid-row-gap, 8px)") ?: 8f).toInt()
    private val rowH = ctx.dpf(Theme.len("var(--ha-section-grid-row-height, 56px)") ?: 56f).toInt()
    private val xs = ArrayList<Int>()
    private val ys = ArrayList<Int>()

    class LP(val cols: Int, val rows: Int) : ViewGroup.LayoutParams(MATCH, WRAP)

    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams = LP(columns, 0)
    override fun checkLayoutParams(p: ViewGroup.LayoutParams?) = p is LP
    override fun generateLayoutParams(p: ViewGroup.LayoutParams?): ViewGroup.LayoutParams = LP(columns, 0)

    /**
     * Wie das CSS-Raster von hui-grid-section (HA 2026.11): grid-auto-rows auto, Platzierung zeilenweise ohne „dense“
     * (Cursor wandert nur vorwärts), Karten mit Zeilenzahl belegen so viele Spuren (feste Höhe, .fit-rows), Karten mit
     * Höhe „auto“ eine Spur und werden auf deren Höhe gestreckt. Spurhöhen: zuerst aus Karten über eine Spur, dann
     * fehlende Höhe mehrzeiliger Karten gleichmäßig auf ihre Spuren verteilt.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val colW = (w - (columns - 1) * gap) / columns.toFloat()
        xs.clear(); ys.clear()
        val n = childCount
        val pr = IntArray(n) { -1 }; val pc = IntArray(n); val ps = IntArray(n); val prs = IntArray(n)
        val occ = ArrayList<BooleanArray>()
        fun row(r: Int): BooleanArray { while (occ.size <= r) occ += BooleanArray(columns); return occ[r] }
        fun free(r: Int, c: Int, cs: Int, rs: Int): Boolean {
            for (rr in r until r + rs) { val o = row(rr); for (cc in c until c + cs) if (o[cc]) return false }
            return true
        }
        var cr = 0; var cc = 0
        for (i in 0 until n) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            val lp = c.layoutParams as? LP ?: LP(columns, 0)
            val span = lp.cols.coerceIn(1, columns)
            val rs = if (lp.rows > 0) lp.rows else 1
            var r = cr; var col = cc
            while (true) {
                if (col + span > columns) { r++; col = 0; continue }
                if (free(r, col, span, rs)) break
                col++
            }
            for (rr in r until r + rs) { val o = row(rr); for (k in col until col + span) o[k] = true }
            pr[i] = r; pc[i] = col; ps[i] = span; prs[i] = rs
            cr = r; cc = col + span
            val cw = (colW * span + gap * (span - 1)).toInt()
            val hs = if (lp.rows > 0) MeasureSpec.makeMeasureSpec(rowH * lp.rows + rgap * (lp.rows - 1), MeasureSpec.EXACTLY)
            else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), hs)
        }
        val tracks = IntArray(occ.size)
        for (i in 0 until n) if (pr[i] >= 0 && prs[i] == 1) tracks[pr[i]] = max(tracks[pr[i]], getChildAt(i).measuredHeight)
        for (i in (0 until n).filter { pr[it] >= 0 && prs[it] > 1 }.sortedBy { prs[it] }) {
            val r0 = pr[i]; val rs = prs[i]
            val have = (r0 until r0 + rs).sumOf { tracks[it] } + rgap * (rs - 1)
            var need = getChildAt(i).measuredHeight - have
            if (need > 0) for (k in 0 until rs) { val add = need / (rs - k); tracks[r0 + k] += add; need -= add }
        }
        val top = IntArray(tracks.size + 1)
        for (t in tracks.indices) top[t + 1] = top[t] + tracks[t] + rgap
        for (i in 0 until n) {
            if (pr[i] < 0) { xs += 0; ys += 0; continue }
            val c = getChildAt(i)
            val lp = c.layoutParams as? LP ?: LP(columns, 0)
            // „auto“: wie align-items: stretch auf die Spurhöhe
            if (lp.rows <= 0 && c.measuredHeight < tracks[pr[i]])
                c.measure(MeasureSpec.makeMeasureSpec(c.measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tracks[pr[i]], MeasureSpec.EXACTLY))
            xs += (pc[i] * (colW + gap)).toInt(); ys += top[pr[i]]
        }
        val any = tracks.isNotEmpty()
        setMeasuredDimension(w, if (any) top[tracks.size] - rgap else 0)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE || i >= xs.size) continue
            c.layout(xs[i], ys[i], xs[i] + c.measuredWidth, ys[i] + c.measuredHeight)
        }
    }
}

/** Zentrierter Zeilenumbruch fuer Badges. */
class FlowRow(ctx: Context) : ViewGroup(ctx) {
    private val gap = ctx.dpi(8)
    private val pos = ArrayList<IntArray>()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        pos.clear()
        val rows = ArrayList<MutableList<Int>>()
        var cur = mutableListOf<Int>()
        var x = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > w) { rows += cur; cur = mutableListOf(); x = 0 }
            cur += i
            x += c.measuredWidth + gap
        }
        if (cur.isNotEmpty()) rows += cur
        var y = 0
        for (r in rows) {
            val rowW = r.sumOf { getChildAt(it).measuredWidth } + gap * (r.size - 1)
            var cx = (w - rowW) / 2
            val rh = r.maxOf { getChildAt(it).measuredHeight }
            for (i in r) {
                val c = getChildAt(i)
                pos += intArrayOf(i, cx, y)
                cx += c.measuredWidth + gap
            }
            y += rh + gap
        }
        setMeasuredDimension(w, if (rows.isEmpty()) 0 else y - gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (p in pos) {
            val c = getChildAt(p[0])
            c.layout(p[1], p[2], p[1] + c.measuredWidth, p[2] + c.measuredHeight)
        }
    }
}
