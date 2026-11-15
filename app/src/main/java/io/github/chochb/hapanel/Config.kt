package io.github.chochb.hapanel

sealed class TileDef(val entity: String, val name: String)
class LightDef(entity: String, name: String) : TileDef(entity, name)
class CoverDef(entity: String, name: String, val tapScript: String?) : TileDef(entity, name)
class ClimateDef(entity: String, name: String) : TileDef(entity, name)

/** v0.1: Layout fest im Code. Spaeter aus HA laden. */
object Layouts {
    const val WEATHER = "weather.forecast_home"

    val ARBEITSZIMMER: List<TileDef> = listOf(
        LightDef("light.arbeitszimmer_decke", "Decke"),
        LightDef("light.arbeitszimmer_schreibtisch", "Schreibtisch"),
        LightDef("light.klavier", "Klavier"),
        CoverDef("cover.arbeitszimmer_rolladen", "Rollladen", "script.rolladen_steuern"),
        ClimateDef("climate.arbeitszimmer_shelly_wall_display_x2_thermostat", "Heizung"),
    )
}
