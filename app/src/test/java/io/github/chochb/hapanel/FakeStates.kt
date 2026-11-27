package io.github.chochb.hapanel

import org.json.JSONObject

/** Zustände für Tests: id → (Zustand, Attribute als JSON). */
class FakeStates(
    vararg entries: Pair<String, Pair<String, String>>,
    override val userId: String? = null,
    override val screenWidthDp: Int = 1280,
) : StateSource {
    private val map = entries.associate { (id, v) -> id to EntityState(v.first, JSONObject(v.second)) }
    override fun state(id: String): EntityState? = map[id]
}
