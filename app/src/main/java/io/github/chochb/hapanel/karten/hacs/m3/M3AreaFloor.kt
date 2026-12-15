package io.github.chochb.hapanel

import android.content.Context
import android.widget.TextView
import org.json.JSONObject

/**
 * Bereichs- und Etagenfilter der M3-Suchkarten wie m3-cards 2.18 (shared/area-floor.ts, #135, #147):
 * include_area / exclude_area / include_floor / exclude_floor. Ausgeschlossener Bereich fällt weg; mit include_area
 * nur Treffer in diesen Bereichen; Etage = floor_id des Bereichs, mit include_floor nur Treffer auf diesen Etagen.
 */
class M3AreaFloor(val incA: Set<String>, val excA: Set<String>, val incF: Set<String>, val excF: Set<String>) {
    val active get() = incA.isNotEmpty() || excA.isNotEmpty() || incF.isNotEmpty() || excF.isNotEmpty()

    fun passes(areaId: String?): Boolean {
        val area = areaId?.takeIf { it.isNotEmpty() }
        if (area != null && area in excA) return false
        if (incA.isNotEmpty() && (area == null || area !in incA)) return false
        if (incF.isNotEmpty() || excF.isNotEmpty()) {
            val floor = Registry.floorOf(area)
            if (floor != null && floor in excF) return false
            if (incF.isNotEmpty() && (floor == null || floor !in incF)) return false
        }
        return true
    }

    /** Wie passes, aber die Etagen allein (wenn die Karte Bereiche selbst prüft). */
    fun passesFloor(areaId: String?): Boolean = M3AreaFloor(emptySet(), emptySet(), incF, excF).passes(areaId)

    companion object {
        /** Liste oder einzelner Text (YAML erlaubt beides). */
        fun strs(card: JSONObject?, k: String): Set<String> = when (val v = card?.opt(k)) {
            is org.json.JSONArray -> (0 until v.length()).map { v.optString(it) }.filter { it.isNotEmpty() }.toSet()
            is String -> if (v.isNotEmpty()) setOf(v) else emptySet()
            else -> emptySet()
        }

        fun of(card: JSONObject?) = M3AreaFloor(strs(card, "include_area"), strs(card, "exclude_area"), strs(card, "include_floor"), strs(card, "exclude_floor"))

        /**
         * group_by_floor (#143): Gruppen je Etage in HA-Reihenfolge (level, dann wie angeordnet), Reihenfolge der
         * Einträge bleibt. Ohne Etage zuletzt (name null). Eine Gruppe allein bekommt keine Überschrift.
         */
        fun <T> groupByFloor(items: List<T>, areaOf: (T) -> String?): List<Pair<String?, List<T>>> {
            val floors = Registry.floorEntries()
            val rank = floors.mapIndexed { i, f -> f.optString("floor_id") to Pair(if (f.isNull("level")) Int.MAX_VALUE else f.optInt("level"), i) }.toMap()
            val groups = LinkedHashMap<String, MutableList<T>>(); val none = ArrayList<T>()
            for (it in items) {
                val fl = Registry.floorOf(areaOf(it))
                if (fl == null || fl !in rank) none += it else groups.getOrPut(fl) { ArrayList() } += it
            }
            val sorted = groups.entries.sortedWith(compareBy({ rank[it.key]!!.first }, { rank[it.key]!!.second }))
                .map { e -> (floors.first { it.optString("floor_id") == e.key }.optString("name").ifEmpty { e.key }) as String? to e.value.toList() }
            return if (none.isNotEmpty()) sorted + (null to none.toList()) else sorted
        }

        /**
         * Wie areaOrder (shared/ha-registry.ts, #141): Bereiche in HA-Reihenfolge – nach Etage (Ebene, dann Anordnung),
         * innerhalb der Etage wie in den Bereichseinstellungen angeordnet; ohne Bereich zuletzt (Gleichstand → Aufrufer).
         */
        fun areaOrder(): Comparator<String?> {
            val floors = Registry.floorEntries()
            val floorRank = floors.mapIndexed { i, f -> f.optString("floor_id") to Pair(if (f.isNull("level")) Double.POSITIVE_INFINITY else f.optDouble("level"), i.toDouble()) }.toMap()
            val areaRank = Registry.areaIds().withIndex().associate { it.value to it.index.toDouble() }
            val inf = Double.POSITIVE_INFINITY
            fun key(a: String?): DoubleArray {
                val r = a?.let { areaRank[it] } ?: return doubleArrayOf(inf, inf, inf)
                val fr = Registry.floorOf(a)?.let { floorRank[it] } ?: Pair(inf, inf)
                return doubleArrayOf(fr.first, fr.second, r)
            }
            return Comparator { a, b ->
                val ka = key(a); val kb = key(b)
                for (i in 0..2) if (ka[i] != kb[i]) return@Comparator if (ka[i] == inf) 1 else if (kb[i] == inf) -1 else ka[i].compareTo(kb[i])
                0
            }
        }

        /** Überschrift einer Etagengruppe (11 sp, halbfett, Sekundärfarbe wie .floor-heading). */
        fun heading(ctx: Context, name: String?, color: Int): TextView = M3.text(ctx, 11f, 600, color).apply {
            text = name ?: M3.t(ctx, "floor_none")
            letterSpacing = 0.02f
            setPadding(ctx.dpi(2), ctx.dpi(4), ctx.dpi(2), 0)
        }
    }
}
