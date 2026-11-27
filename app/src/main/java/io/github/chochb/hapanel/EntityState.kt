package io.github.chochb.hapanel

import org.json.JSONObject

/** Zustand einer Entität (Zustand, Attribute, last_changed in Sekunden). */
class EntityState(var state: String, var attrs: JSONObject, var lc: Double = 0.0) {
    fun copy() = EntityState(state, JSONObject(attrs.toString()), lc)

    /** Änderung im komprimierten subscribe_entities-Format anwenden: `+` (s, lc, a) und `-` (a = Liste entfernter Attribute). */
    fun applyDiff(diff: JSONObject) {
        diff.optJSONObject("+")?.let { plus ->
            if (plus.has("s")) state = plus.getString("s")
            if (plus.has("lc")) lc = plus.optDouble("lc", lc)
            plus.optJSONObject("a")?.let { pa -> for (k in pa.keys()) attrs.put(k, pa.get(k)) }
        }
        diff.optJSONObject("-")?.optJSONArray("a")?.let { ra ->
            for (i in 0 until ra.length()) attrs.remove(ra.getString(i))
        }
    }

    companion object {
        /** Neue Entität aus dem `a`-Teil von subscribe_entities (s, a, lc). */
        fun fromCompressed(o: JSONObject) = EntityState(o.optString("s"), o.optJSONObject("a") ?: JSONObject(), o.optDouble("lc", 0.0))
    }
}
