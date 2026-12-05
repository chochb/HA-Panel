package io.github.chochb.hapanel

/** Local fallback when HA has not supplied entity state translations yet. */
object LuxeState {
    fun text(id: String, st: EntityState?): String {
        val value = Ha.stateText(id, st)
        if (st == null || value != st.state) return value
        val resource = when (Ha.domain(id)) {
            "weather" -> when (st.state) {
                "clear-night" -> R.string.luxe_state_clear_night
                "cloudy" -> R.string.luxe_state_cloudy
                "exceptional" -> R.string.luxe_state_exceptional
                "fog" -> R.string.luxe_state_fog
                "hail" -> R.string.luxe_state_hail
                "lightning" -> R.string.luxe_state_lightning
                "lightning-rainy" -> R.string.luxe_state_lightning_rainy
                "partlycloudy" -> R.string.luxe_state_partlycloudy
                "pouring" -> R.string.luxe_state_pouring
                "rainy" -> R.string.luxe_state_rainy
                "snowy" -> R.string.luxe_state_snowy
                "snowy-rainy" -> R.string.luxe_state_snowy_rainy
                "sunny" -> R.string.luxe_state_sunny
                "windy" -> R.string.luxe_state_windy
                "windy-variant" -> R.string.luxe_state_windy_variant
                else -> null
            }
            "light", "switch", "input_boolean", "media_player", "climate" -> when (st.state) {
                "on" -> R.string.luxe_state_on
                "off" -> R.string.luxe_state_off
                "playing" -> R.string.luxe_state_playing
                "paused" -> R.string.luxe_state_paused
                "idle" -> R.string.luxe_state_idle
                "buffering" -> R.string.luxe_state_buffering
                "heat" -> R.string.luxe_state_heat
                "cool" -> R.string.luxe_state_cool
                "auto" -> R.string.luxe_state_auto
                "heat_cool" -> R.string.luxe_state_heat_cool
                "dry" -> R.string.luxe_state_dry
                "fan_only" -> R.string.luxe_state_fan_only
                else -> null
            }
            else -> null
        }
        return resource?.let { I18n.s(it) } ?: value
    }
}
