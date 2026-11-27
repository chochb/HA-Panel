package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Ein Ereignis von subscribe_entities im komprimierten Format, zerlegt (ohne Android, testbar):
 * `a` = neue/ersetzte Entitäten, `c` = Änderungen (+/-, siehe [EntityState.applyDiff]), `r` = entfernte IDs.
 */
class EntityEvent(
    val adds: Map<String, EntityState>,
    val changes: Map<String, JSONObject>,
    val removes: List<String>,
) {
    /** Auf eine einfache Zustandstabelle anwenden; Rückgabe: betroffene IDs (Änderungen an unbekannten IDs zählen nicht). */
    fun applyTo(states: MutableMap<String, EntityState>): Set<String> {
        val changed = LinkedHashSet<String>()
        for ((id, st) in adds) { states[id] = st; changed += id }
        for ((id, diff) in changes) { val st = states[id] ?: continue; st.applyDiff(diff); changed += id }
        for (id in removes) { states.remove(id); changed += id }
        return changed
    }

    companion object {
        fun parse(ev: JSONObject): EntityEvent {
            val adds = LinkedHashMap<String, EntityState>()
            ev.optJSONObject("a")?.let { a -> for (id in a.keys()) a.optJSONObject(id)?.let { adds[id] = EntityState.fromCompressed(it) } }
            val changes = LinkedHashMap<String, JSONObject>()
            ev.optJSONObject("c")?.let { c -> for (id in c.keys()) c.optJSONObject(id)?.let { changes[id] = it } }
            val removes = ArrayList<String>()
            ev.optJSONArray("r")?.let { r -> for (i in 0 until r.length()) (r.opt(i) as? String)?.ifEmpty { null }?.let { removes += it } }
            return EntityEvent(adds, changes, removes)
        }
    }
}
