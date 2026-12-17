package io.github.chochb.hapanel

/**
 * ab 3.3.5b6 (Integration#58): lokale Wetterstation im Bildschirmschoner. Die Wetter-Entität liefert weiter Zustand,
 * Vorhersage und Fotos; eigene Sensoren für Temperatur, Feuchte und Regen haben Vorrang, wo sie gesetzt sind.
 */
internal object WeatherStation {
    /** Zustände mit Niederschlag, die ein Regensensor bestätigen oder widerlegen kann */
    private val RAIN = setOf("rainy", "pouring", "lightning-rainy", "snowy-rainy")
    /** Niederschlag, den ein Regensensor nicht sicher erkennt – bleibt, auch wenn die Station „trocken“ meldet */
    private val OTHER_WET = setOf("snowy", "hail")

    /**
     * Regen laut Station aus dem Zustand des Sensors: binary_sensor an/aus, sonst Zahl (z. B. mm/h) > 0.
     * null = kein brauchbarer Wert (unavailable, unknown, kein Zahlwert) → Wetter-Entität gilt.
     */
    fun rain(entityId: String, state: String?): Boolean? {
        if (state == null || state == "unavailable" || state == "unknown" || state.isEmpty()) return null
        if (entityId.startsWith("binary_sensor.")) return when (state) { "on" -> true; "off" -> false; else -> null }
        return state.replace(',', '.').toDoubleOrNull()?.let { it > 0.0 }
    }

    /**
     * Zustand der Wetter-Entität mit dem Regen der Station abgleichen. Trocken: Regen wird zu bewölkt (Gewitter bleibt
     * Gewitter, Schneeregen wird Schnee). Regen: trockene Zustände werden Regen, Gewitter wird Gewitter mit Regen.
     */
    fun condition(cond: String?, rain: Boolean?): String? {
        if (rain == null || cond == null) return cond
        return if (rain) when (cond) {
            in RAIN, in OTHER_WET -> cond
            "lightning" -> "lightning-rainy"
            else -> "rainy"
        } else when (cond) {
            "rainy", "pouring" -> "cloudy"
            "lightning-rainy" -> "lightning"
            "snowy-rainy" -> "snowy"
            else -> cond
        }
    }

    /** Zahlwert eines Sensors, null bei unavailable/unknown/kein Zahlwert */
    fun number(state: String?): String? = state?.takeIf { it.replace(',', '.').toDoubleOrNull() != null }
}
