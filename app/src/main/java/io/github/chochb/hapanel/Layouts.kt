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
    // Höhe fester Zeilen ungerundet rechnen (n × 56 + (n − 1) × 8), sonst fehlen je Zeile Bruchteile (X2: 92,75 → 92)
    private val rowHf = ctx.dpf(Theme.len("var(--ha-section-grid-row-height, 56px)") ?: 56f)
    private val rgapf = ctx.dpf(Theme.len("var(--ha-section-grid-row-gap, 8px)") ?: 8f)
    private val xs = ArrayList<Int>()
    private val ys = ArrayList<Int>()

    class LP(val cols: Int, val rows: Int) : ViewGroup.LayoutParams(MATCH, WRAP)

    /**
     * Abschnitt wie hui-section ausblenden, wenn alle Karten ausgeblendet sind; der Rand des Abschnitts (Abstand
     * in der Ansicht) entfällt dann mit. Eigene Sichtbarkeit (visibility des Abschnitts) bleibt davon unberührt.
     */
    var hideWhenEmpty = false
    private var selfHidden = false

    // Sichtbarkeit der Karten ändert sich über Bedingungen: nach jedem Layout-Durchlauf prüfen (auch wenn der Abschnitt selbst ausgeblendet ist)
    private val emptyCheck = android.view.ViewTreeObserver.OnGlobalLayoutListener { checkEmpty() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (hideWhenEmpty) viewTreeObserver.addOnGlobalLayoutListener(emptyCheck); checkEmpty() }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalLayoutListener(emptyCheck); super.onDetachedFromWindow() }

    private fun checkEmpty() {
        if (!hideWhenEmpty) return
        val empty = (0 until childCount).all { getChildAt(it).visibility == View.GONE }
        if (empty && visibility == View.VISIBLE) { selfHidden = true; visibility = View.GONE }
        else if (!empty && selfHidden) { selfHidden = false; visibility = View.VISIBLE }
    }

    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams = LP(columns, 0)
    override fun checkLayoutParams(p: ViewGroup.LayoutParams?) = p is LP
    override fun generateLayoutParams(p: ViewGroup.LayoutParams?): ViewGroup.LayoutParams = LP(columns, 0)

    /**
     * Wie das CSS-Raster von hui-grid-section (HA 2026.11): grid-auto-rows auto, Platzierung zeilenweise ohne „dense“
     * (Cursor wandert nur vorwärts), Karten mit Zeilenzahl belegen so viele Spuren (feste Höhe, .fit-rows), Karten mit
     * Höhe „auto“ eine Spur und werden auf deren Höhe gestreckt. Spurhöhen nach dem CSS-Grid-Algorithmus ([trackSizes]).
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
            val hs = if (lp.rows > 0) MeasureSpec.makeMeasureSpec(Math.round(rowHf * lp.rows + rgapf * (lp.rows - 1)), MeasureSpec.EXACTLY)
            else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), hs)
        }
        // Schutz: einmal (22.11.2026, X2) lieferte eine Karte im ersten Durchgang eine Höhe um 2^29 – Seite dann leer.
        // Solche Werte als 0 werten und mit Klasse protokollieren (Ursache offen).
        fun h(i: Int): Int { val v = getChildAt(i).measuredHeight
            if (v > 100_000) { android.util.Log.w("HaPanelLog", "Kartenhöhe unplausibel: ${getChildAt(i).javaClass.simpleName} $v"); return 0 }
            return v }
        val tracks = trackSizes(occ.size, (0 until n).filter { pr[it] >= 0 }.map { Triple(pr[it], prs[it], h(it)) })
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

    /**
     * Zeilenspuren „auto“ wie CSS Grid Level 1, 12.5 „Resolve Intrinsic Track Sizes“ (Container-Höhe unbestimmt):
     * 1. Karten über eine Spur setzen Grundgröße und Wachstumsgrenze ihrer Spur.
     * 2. Mehrzeilige Karten, nach Spannweite aufsteigend: fehlende Höhe zuerst auf die Grundgrößen bis zu den
     *    Wachstumsgrenzen (Spuren ohne eigene Karte sind unbegrenzt), Rest gleichmäßig; danach die Wachstumsgrenzen,
     *    bevorzugt Spuren mit unbegrenzter Grenze. Erhöhungen einer Spannweite gelten als Maximum je Spur.
     * 3. „Maximize tracks“ bei unbestimmter Höhe: jede Spur wächst bis zu ihrer Wachstumsgrenze.
     * items: (erste Spur, Spannweite, Höhe).
     */
    private fun trackSizes(count: Int, items: List<Triple<Int, Int, Int>>): IntArray {
        val inf = Int.MAX_VALUE
        val base = IntArray(count); val limit = IntArray(count) { inf }
        for ((r, rs, h) in items) if (rs == 1) { base[r] = max(base[r], h); limit[r] = if (limit[r] == inf) h else max(limit[r], h) }
        for (span in items.filter { it.second > 1 }.map { it.second }.distinct().sorted()) {
            val group = items.filter { it.second == span }
            val plan = IntArray(count)
            for ((r0, rs, h) in group) {
                val ts = (r0 until r0 + rs).toList()
                val extra = h - ts.sumOf { base[it] } - rgap * (rs - 1)
                if (extra > 0) distribute(extra, ts, base, limit).forEachIndexed { k, v -> plan[ts[k]] = max(plan[ts[k]], v) }
            }
            for (t in 0 until count) { base[t] += plan[t]; if (limit[t] != inf && limit[t] < base[t]) limit[t] = base[t] }
            val planL = IntArray(count); val grow = BooleanArray(count)
            for ((r0, rs, h) in group) {
                val ts = (r0 until r0 + rs).toList()
                val eff = ts.map { if (limit[it] == inf) base[it] else limit[it] }
                var extra = h - eff.sum() - rgap * (rs - 1)
                if (extra <= 0) continue
                // zuerst Spuren mit unbegrenzter Wachstumsgrenze, sonst alle
                val to = ts.filter { limit[it] == inf }.ifEmpty { ts }
                to.forEachIndexed { k, t -> val add = extra / (to.size - k); extra -= add; planL[t] = max(planL[t], add); grow[t] = true }
            }
            for (t in 0 until count) if (grow[t]) limit[t] = (if (limit[t] == inf) base[t] else limit[t]) + planL[t]
        }
        return IntArray(count) { t -> if (limit[t] == inf) base[t] else max(base[t], limit[t]) }
    }

    /** Zusätzlichen Platz gleichmäßig auf die Spuren verteilen, je Spur bis zur Wachstumsgrenze; Rest danach gleichmäßig auf alle. */
    private fun distribute(extra0: Int, ts: List<Int>, base: IntArray, limit: IntArray): IntArray {
        val inc = IntArray(ts.size)
        var extra = extra0
        val open = ts.indices.filter { limit[ts[it]] == Int.MAX_VALUE || base[ts[it]] < limit[ts[it]] }.toMutableList()
        while (extra > 0 && open.isNotEmpty()) {
            val share = max(1, extra / open.size)
            val it2 = open.iterator()
            while (it2.hasNext() && extra > 0) {
                val k = it2.next(); val t = ts[k]
                val room = if (limit[t] == Int.MAX_VALUE) Int.MAX_VALUE else limit[t] - base[t] - inc[k]
                val add = minOf(share, room, extra)
                inc[k] += add; extra -= add
                if (add < share || (limit[t] != Int.MAX_VALUE && base[t] + inc[k] >= limit[t])) it2.remove()
            }
        }
        if (extra > 0) ts.indices.forEach { k -> val add = extra / (ts.size - k); inc[k] += add; extra -= add }
        return inc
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
