package io.github.chochb.hapanel

/** Was Vorlagen und Sichtbarkeitsbedingungen vom Laufzeit-Kontext brauchen (in Tests ohne Android ersetzbar). */
interface StateSource {
    fun state(id: String): EntityState?
    val userId: String?
    val screenWidthDp: Int
    /** Spalten der Ansicht (hui-sections-view max_columns-Provider) für die Bedingung view_columns; null = unbekannt (erfüllt). */
    val viewColumns: Int? get() = null
}
