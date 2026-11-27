package io.github.chochb.hapanel

/** Was Vorlagen und Sichtbarkeitsbedingungen vom Laufzeit-Kontext brauchen (in Tests ohne Android ersetzbar). */
interface StateSource {
    fun state(id: String): EntityState?
    val userId: String?
    val screenWidthDp: Int
}
