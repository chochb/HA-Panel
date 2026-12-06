package io.github.chochb.hapanel

import android.graphics.Color

/** Zustandsfarben wie HA (state_color.ts + Standard-Theme, dunkel). */
object StateColor {
    val AMBER = 0xFFFFC107.toInt(); val BLUE = 0xFF2196F3.toInt(); val BLUE_GREY = 0xFF607D8B.toInt()
    val CYAN = 0xFF00BCD4.toInt(); val DEEP_ORANGE = 0xFFFF6F22.toInt(); val DEEP_PURPLE = 0xFF6E41AB.toInt()
    val GREEN = 0xFF4CAF50.toInt(); val GREY = 0xFF9E9E9E.toInt(); val INDIGO = 0xFF3F51B5.toInt()
    val LIGHT_BLUE = 0xFF03A9F4.toInt(); val LIGHT_GREEN = 0xFF8BC34A.toInt(); val LIME = 0xFFCDDC39.toInt()
    val ORANGE = 0xFFFF9800.toInt(); val PINK = 0xFFE91E63.toInt(); val PURPLE = 0xFF926BC7.toInt()
    val RED = 0xFFF44336.toInt(); val TEAL = 0xFF009688.toInt(); val YELLOW = 0xFFFFEB3B.toInt()
    val BROWN = 0xFF795548.toInt(); val LIGHT_GREY = 0xFFBDBDBD.toInt(); val DARK_GREY = 0xFF606060.toInt()

    /** --state-icon-color, --state-inactive-color, --state-unavailable-color (aus dem Theme, Ersatz: dunkles Standard-Theme). */
    val ICON: Int get() = Theme.color("state-icon-color", 0xFF44739E.toInt())
    val INACTIVE: Int get() = Theme.color("state-inactive-color", GREY)
    val UNAVAILABLE: Int get() = Theme.color("state-unavailable-color", 0xFF6F6F6F.toInt())

    /** Benannte Farben fuer die Kartenoption color (HA computeCssColor). */
    val NAMED = mapOf(
        "primary" to 0xFF03A9F4.toInt(), "accent" to 0xFFFF9800.toInt(), "disabled" to 0xFF464646.toInt(),
        "red" to RED, "pink" to PINK, "purple" to PURPLE, "deep-purple" to DEEP_PURPLE, "indigo" to INDIGO,
        "blue" to BLUE, "light-blue" to LIGHT_BLUE, "cyan" to CYAN, "teal" to TEAL, "green" to GREEN,
        "light-green" to LIGHT_GREEN, "lime" to LIME, "yellow" to YELLOW, "amber" to AMBER, "orange" to ORANGE,
        "deep-orange" to DEEP_ORANGE, "brown" to BROWN, "light-grey" to LIGHT_GREY, "grey" to GREY,
        "dark-grey" to DARK_GREY, "blue-grey" to BLUE_GREY, "black" to Color.BLACK, "white" to Color.WHITE,
        "state" to ICON
    )

    private val VARS = mapOf(
        "--state-active-color" to AMBER,
        "--state-alarm_control_panel-armed_away-color" to GREEN, "--state-alarm_control_panel-armed_custom_bypass-color" to GREEN,
        "--state-alarm_control_panel-armed_home-color" to GREEN, "--state-alarm_control_panel-armed_night-color" to GREEN,
        "--state-alarm_control_panel-armed_vacation-color" to GREEN, "--state-alarm_control_panel-arming-color" to ORANGE,
        "--state-alarm_control_panel-disarming-color" to ORANGE, "--state-alarm_control_panel-pending-color" to ORANGE,
        "--state-alarm_control_panel-triggered-color" to RED,
        "--state-alert-off-color" to ORANGE, "--state-alert-on-color" to RED,
        "--state-binary_sensor-active-color" to AMBER,
        "--state-binary_sensor-battery-on-color" to RED, "--state-binary_sensor-carbon_monoxide-on-color" to RED,
        "--state-binary_sensor-gas-on-color" to RED, "--state-binary_sensor-glass_break-on-color" to RED,
        "--state-binary_sensor-heat-on-color" to RED, "--state-binary_sensor-lock-on-color" to RED,
        "--state-binary_sensor-moisture-on-color" to RED, "--state-binary_sensor-problem-on-color" to RED,
        "--state-binary_sensor-safety-on-color" to RED, "--state-binary_sensor-smoke-on-color" to RED,
        "--state-binary_sensor-sound-on-color" to RED, "--state-binary_sensor-tamper-on-color" to RED,
        "--state-climate-auto-color" to GREEN, "--state-climate-cool-color" to BLUE, "--state-climate-dry-color" to ORANGE,
        "--state-climate-fan_only-color" to CYAN, "--state-climate-heat-color" to DEEP_ORANGE, "--state-climate-heat_cool-color" to AMBER,
        "--state-cover-active-color" to BLUE,   // HA 2026.12 (vorher purple)
        "--state-device_tracker-active-color" to BLUE, "--state-device_tracker-home-color" to GREEN,
        "--state-fan-active-color" to CYAN, "--state-humidifier-on-color" to BLUE,
        "--state-lawn_mower-active-color" to TEAL, "--state-lawn_mower-error-color" to RED,
        "--state-light-active-color" to AMBER,
        "--state-lock-jammed-color" to RED, "--state-lock-locked-color" to GREEN, "--state-lock-locking-color" to ORANGE,
        "--state-lock-open-color" to RED, "--state-lock-opening-color" to ORANGE, "--state-lock-unlocked-color" to RED,
        "--state-lock-unlocking-color" to ORANGE,
        "--state-media_player-active-color" to LIGHT_BLUE,
        "--state-person-active-color" to BLUE, "--state-person-home-color" to GREEN,
        "--state-plant-active-color" to RED,
        "--state-sensor-battery-high-color" to GREEN, "--state-sensor-battery-low-color" to RED,
        "--state-sensor-battery-medium-color" to ORANGE,
        "--state-siren-active-color" to RED,
        "--state-sun-above_horizon-color" to AMBER, "--state-sun-below_horizon-color" to INDIGO,
        "--state-switch-active-color" to AMBER,
        "--state-update-active-color" to ORANGE,
        "--state-vacuum-active-color" to TEAL, "--state-vacuum-error-color" to RED,
        "--state-valve-active-color" to BLUE,
        "--state-water_heater-eco-color" to GREEN, "--state-water_heater-electric-color" to ORANGE,
        "--state-water_heater-gas-color" to ORANGE, "--state-water_heater-heat_pump-color" to ORANGE,
        "--state-water_heater-high_demand-color" to DEEP_ORANGE, "--state-water_heater-performance-color" to DEEP_ORANGE,
        "--state-weather-clear_night-color" to DEEP_PURPLE, "--state-weather-cloudy-color" to LIGHT_GREY,
        "--state-weather-exceptional-color" to RED, "--state-weather-fog-color" to GREY, "--state-weather-hail-color" to CYAN,
        "--state-weather-lightning-color" to YELLOW, "--state-weather-lightning_rainy-color" to LIME,
        "--state-weather-partlycloudy-color" to BLUE_GREY, "--state-weather-pouring-color" to INDIGO,
        "--state-weather-rainy-color" to BLUE, "--state-weather-snowy-color" to 0xFFC0E0FF.toInt(),
        "--state-weather-snowy_rainy-color" to LIGHT_BLUE, "--state-weather-sunny-color" to AMBER,
        "--state-weather-windy-color" to GREEN, "--state-weather-windy_variant-color" to GREEN
    )

    val COLORED = setOf("alarm_control_panel", "alert", "automation", "binary_sensor", "calendar", "camera",
        "climate", "cover", "device_tracker", "fan", "group", "humidifier", "input_boolean", "lawn_mower", "light", "lock",
        "media_player", "person", "plant", "remote", "schedule", "script", "siren", "sun", "switch", "timer", "update",
        "vacuum", "valve", "water_heater", "weather")

    /** Domains, die immer aktiv sind, solange sie verfuegbar sind (HA fm). */
    private val ALWAYS_ACTIVE = setOf("ai_task", "button", "conversation", "event", "image", "infrared", "input_button",
        "notify", "radio_frequency", "scene", "stt", "tag", "tts", "wake_word", "datetime")

    /** HA stateActive(). */
    fun isActive(id: String, st: EntityState?): Boolean {
        val d = Ha.domain(id)
        val s = st?.state ?: return false
        if (d in ALWAYS_ACTIVE) return s != "unavailable"
        if (s == "unavailable" || s == "unknown") return false
        if (s == "off" && d != "alert") return false
        return when (d) {
            "alarm_control_panel" -> s != "disarmed"
            "alert" -> s != "idle"
            "cover", "valve" -> s != "closed"
            "device_tracker", "person" -> s != "not_home"
            "lawn_mower" -> s !in setOf("docked", "paused", "idle")
            "lock" -> s != "locked"
            "media_player" -> s != "standby"
            "vacuum" -> s !in setOf("idle", "docked", "paused")
            "plant" -> s == "problem"
            "group" -> s in setOf("on", "home", "open", "locked", "problem")
            "timer" -> s == "active"
            "camera" -> s in setOf("streaming", "recording")
            else -> true
        }
    }

    /** HA stateColorCss(): null, wenn HA keine Zustandsfarbe vorsieht. */
    fun stateColor(id: String, st: EntityState?): Int? {
        val s = st?.state ?: return UNAVAILABLE
        if (s == "unavailable") return UNAVAILABLE
        val d = Ha.domain(id)
        val dc = st.attrs.optString("device_class")
        if (d == "sensor" && dc == "battery") {
            s.toDoubleOrNull()?.let { v -> val k = if (v >= 70) "--state-sensor-battery-high-color" else if (v >= 30) "--state-sensor-battery-medium-color" else "--state-sensor-battery-low-color"; return Theme.colorOrNull(k.removePrefix("--")) ?: VARS[k] }
        }
        if (d !in COLORED) return null
        val key = s.replace(Regex("[^a-z0-9]+"), "_")
        val act = if (isActive(id, st)) "active" else "inactive"
        val cands = listOfNotNull(
            if (dc.isNotEmpty()) "--state-$d-$dc-$key-color" else null,
            "--state-$d-$key-color", "--state-$d-$act-color", "--state-$act-color"
        )
        for (c in cands) (Theme.colorOrNull(c.removePrefix("--")) ?: VARS[c])?.let { return it }
        return if (act == "active") null else INACTIVE
    }

    /** Farbe einer Kachel (hui-tile-card _computeStateColor + Fallbacks). */
    fun tileColor(id: String, st: EntityState?, cfgColor: String?): Int {
        val active = isActive(id, st)
        // Mushroom-Vorlage ohne color: --tile-color = --state-inactive-color (template-card :host)
        if (cfgColor == "_inactive") return INACTIVE
        if (!cfgColor.isNullOrEmpty()) return if (active) named(cfgColor) ?: ICON else if (st?.state == "unavailable") UNAVAILABLE else INACTIVE
        val d = Ha.domain(id)
        if (d != "person" && d != "device_tracker") {
            if (d == "light" && active) st?.attrs?.optJSONArray("rgb_color")?.let { rgb -> return lightColor(rgb.optInt(0), rgb.optInt(1), rgb.optInt(2)) }
            stateColor(id, st)?.let { return it }
        }
        return if (active) ICON else if (st?.state == "unavailable") UNAVAILABLE else INACTIVE
    }

    /** HA computeCssColor: Theme-Farbnamen -> var(--<name>-color), sonst CSS-Farbe. */
    fun named(c: String): Int? = NAMED[c]?.let { Theme.color(if (c == "state") "state-icon-color" else "$c-color", it) }
        ?: Theme.parse(c)

    /** HA: blasse Lichtfarben anheben (Saettigung mind. 0,4; fast weiss -> Helligkeit 225). */
    fun lightColor(r: Int, g: Int, b: Int): Int {
        val hsv = FloatArray(3)
        Color.RGBToHSV(r, g, b, hsv)
        if (hsv[1] < 0.4f) { if (hsv[1] < 0.1f) hsv[2] = 225f / 255f else hsv[1] = 0.4f }
        return Color.HSVToColor(hsv)
    }
}
