package io.github.chochb.hapanel

/**
 * Gültige Entitäts-IDs wie HA (homeassistant.core.valid_entity_id). subscribe_entities lehnt das ganze Abo ab,
 * sobald eine ID ungültig ist (z. B. „a.b|c.d“ aus power-flow-card-plus) – darum vor jedem Abo filtern.
 */
object EntityIds {
    private val RE = Regex("^(?!.+__)(?!_)[\\da-z_]+(?<!_)\\.(?!_)[\\da-z_]+(?<!_)$")

    fun valid(id: String): Boolean = RE.matches(id)

    fun filter(ids: Collection<String>): List<String> = ids.filter(::valid)
}
