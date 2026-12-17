package io.github.chochb.hapanel

import kotlin.math.max

/** Reine Raster-Mathematik von [SectionGrid] (ohne Android, in Unit-Tests prüfbar). */
object GridMath {
    class Cell(val row: Int, val col: Int, val span: Int, val rows: Int)
    class Placement(val cells: List<Cell?>, val rowCount: Int)

    /**
     * Platzierung wie hui-grid-section: zeilenweise ohne „dense“ (Cursor wandert nur vorwärts).
     * items: je Karte (Spalten, Zeilen; Zeilen 0 = auto, belegt eine Spur) oder null für ausgeblendet.
     */
    fun place(columns: Int, items: List<Pair<Int, Int>?>): Placement {
        val occ = ArrayList<BooleanArray>()
        fun row(r: Int): BooleanArray { while (occ.size <= r) occ += BooleanArray(columns); return occ[r] }
        fun free(r: Int, c: Int, cs: Int, rs: Int): Boolean {
            for (rr in r until r + rs) { val o = row(rr); for (cc in c until c + cs) if (o[cc]) return false }
            return true
        }
        var cr = 0; var cc = 0
        val cells = items.map { item ->
            if (item == null) return@map null
            val span = item.first.coerceIn(1, columns)
            val rs = if (item.second > 0) item.second else 1
            var r = cr; var col = cc
            while (true) {
                if (col + span > columns) { r++; col = 0; continue }
                if (free(r, col, span, rs)) break
                col++
            }
            for (rr in r until r + rs) { val o = row(rr); for (k in col until col + span) o[k] = true }
            cr = r; cc = col + span
            Cell(r, col, span, rs)
        }
        return Placement(cells, occ.size)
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
    fun trackSizes(count: Int, rgap: Int, items: List<Triple<Int, Int, Int>>): IntArray {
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
    fun distribute(extra0: Int, ts: List<Int>, base: IntArray, limit: IntArray): IntArray {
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

    /**
     * Spaltenzahl von hui-masonry-view (ab 3.3.5b3): je erfüllter Breitenstufe min-width 300/600/900/1200 px eine Spalte,
     * mindestens 1; höchstens so viele Spalten wie Karten. Das Display hat keine angedockte HA-Seitenleiste (dort −1).
     */
    fun masonryColumns(widthDp: Int, cards: Int): Int =
        maxOf(1, listOf(300, 600, 900, 1200).count { widthDp >= it }).coerceAtMost(maxOf(1, cards))

    /**
     * Spaltenwahl von hui-masonry-view getColumnIndex: die erste Spalte unter 5 Einheiten nimmt die Karte, sonst die
     * niedrigste (bei Gleichstand die vordere). sizes = getCardSize je Karte (1 Einheit ≈ 50 px), null = ausgeblendet
     * (wie HA trotzdem mit Größe 0 einsortiert). Ergebnis: Spalte je Karte.
     */
    fun masonryAssign(columns: Int, sizes: List<Int?>): IntArray {
        val col = IntArray(maxOf(1, columns))
        return IntArray(sizes.size) { k ->
            val size = sizes[k] ?: 0
            var min = 0
            for (i in col.indices) {
                if (col[i] < 5) { min = i; break }
                if (col[i] < col[min]) min = i
            }
            col[min] += size
            min
        }
    }
}
