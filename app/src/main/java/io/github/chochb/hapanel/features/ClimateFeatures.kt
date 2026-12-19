package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Klima, Luftbefeuchter, Warmwasser

object ClimateHvacModesFeature : FeatureType {
    override val types = setOf("climate-hvac-modes")
    override val specs = mapOf(
        "climate-hvac-modes" to """["hvac_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.mode), "hvac_modes", { st()?.state }, "hvac_modes", true, Ha.HVAC_ICON,
            mapOf("off" to "Aus", "heat" to "Heizen", "cool" to "Kühlen", "heat_cool" to "Heizen/Kühlen", "auto" to "Auto", "dry" to "Entfeuchten", "fan_only" to "Nur Lüften"),
            "mdi:thermostat", { m -> StateColor.stateColor(id, EntityState(m, a())) ?: col() },
            // hui-climate-hvac-modes: HVAC_MODES-Reihenfolge umgekehrt (off zuerst)
            listOf("auto", "heat_cool", "heat", "cool", "dry", "fan_only", "off").reversed()) { call("climate.set_hvac_mode", JSONObject().put("hvac_mode", it)) }
    } }
}

object ClimateFanModesFeature : FeatureType {
    override val types = setOf("climate-fan-modes")
    override val specs = mapOf(
        "climate-fan-modes" to """["fan_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.fan_mode), "fan_modes", { a().optString("fan_mode").ifEmpty { null } }, "fan_modes", false,
            FAN_ICON, FAN_TEXT, "mdi:fan") { call("climate.set_fan_mode", JSONObject().put("fan_mode", it)) }
    } }
}

object ClimatePresetModesFeature : FeatureType {
    override val types = setOf("climate-preset-modes")
    override val specs = mapOf(
        "climate-preset-modes" to """["preset_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.preset), "preset_modes", { a().optString("preset_mode").ifEmpty { null } }, "preset_modes", false,
            PRESET_ICON, PRESET_TEXT, "mdi:tune") { call("climate.set_preset_mode", JSONObject().put("preset_mode", it)) }
    } }
}

object ClimateSwingModesFeature : FeatureType {
    override val types = setOf("climate-swing-modes")
    override val specs = mapOf(
        "climate-swing-modes" to """["swing_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.swing_mode), "swing_modes", { a().optString("swing_mode").ifEmpty { null } }, "swing_modes", false,
            SWING_ICON, SWING_TEXT, "mdi:arrow-oscillating") { call("climate.set_swing_mode", JSONObject().put("swing_mode", it)) }
    } }
}

object ClimateSwingHorizontalModesFeature : FeatureType {
    override val types = setOf("climate-swing-horizontal-modes")
    override val specs = mapOf(
        "climate-swing-horizontal-modes" to """["swing_horizontal_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.swing_horizontal_mode), "swing_horizontal_modes", { a().optString("swing_horizontal_mode").ifEmpty { null } },
            "swing_horizontal_modes", false, SWING_H_ICON, SWING_TEXT, "mdi:arrow-left-right") { call("climate.set_swing_horizontal_mode", JSONObject().put("swing_horizontal_mode", it)) }
    } }
}

object TargetTemperatureFeature : FeatureType {
    override val types = setOf("target-temperature")
    override val specs = mapOf(
        "target-temperature" to """["style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            if (f.optString("style") == "slider") return@with targetSlider(c, "temperature", "min_temp", "max_temp", 7.0, 35.0,
                { a().optDouble("target_temp_step", Double.NaN).takeIf { !it.isNaN() } ?: 0.5 }) { v ->
                call(if (d == "water_heater") "water_heater.set_temperature" else "climate.set_temperature", JSONObject().put("temperature", v)) }
            numberButtons(id, p, own, "temperature", "min_temp", "max_temp", 7.0, 35.0,
            { a().optDouble("target_temp_step", Double.NaN).takeIf { !it.isNaN() } ?: if (a().optString("temperature_unit") == "°F") 1.0 else 0.5 },
            { a().optString("temperature_unit").ifEmpty { "°C" } }) { v ->
            call(if (d == "water_heater") "water_heater.set_temperature" else "climate.set_temperature", JSONObject().put("temperature", v))
        }
    } }
}

object TargetHumidityFeature : FeatureType {
    override val types = setOf("target-humidity")
    override val specs = mapOf(
        "target-humidity" to """["style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // wie hui-target-humidity-card-feature: Regler, außer style: buttons; Schritt target_humidity_step (Standard 1)
            val step = { a().optDouble("target_humidity_step", 1.0).takeIf { it > 0 } ?: 1.0 }
            if (f.optString("style") != "buttons") return@with targetSlider(c, "humidity", "min_humidity", "max_humidity", 0.0, 100.0, step) { v ->
                call("humidifier.set_humidity", JSONObject().put("humidity", v.roundToInt())) }
            numberButtons(id, p, own, "humidity", "min_humidity", "max_humidity", 0.0, 100.0, step, { "%" }) { v ->
            call("humidifier.set_humidity", JSONObject().put("humidity", v.roundToInt()))
        }
    } }
}

object HumidifierModesFeature : FeatureType {
    override val types = setOf("humidifier-modes")
    override val specs = mapOf(
        "humidifier-modes" to """["modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.mode), "available_modes", { a().optString("mode").ifEmpty { null } }, "modes", false,
            emptyMap(), emptyMap(), "mdi:tune") { call("humidifier.set_mode", JSONObject().put("mode", it)) }
    } }
}

object HumidifierToggleFeature : FeatureType {
    override val types = setOf("humidifier-toggle")
    override val specs = mapOf(
        "humidifier-toggle" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // wie hui-humidifier-toggle-card-feature: ha-control-select mit Aus (mdi:power) und An (mdi:water-percent), nur Symbole
            HaSegmented(ctx).also { seg ->
            p.bind(id, own) {
                val s = st()
                seg.set(listOf(Triple("off", "mdi:power", I18n.s(R.string.off)), Triple("on", "mdi:water-percent", I18n.s(R.string.on))),
                    s?.state, { col() }) { v -> if (v != st()?.state) call(if (v == "on") "humidifier.turn_on" else "humidifier.turn_off") }
            }
        }
    } }
}

object WaterHeaterOperationModesFeature : FeatureType {
    override val types = setOf("water-heater-operation-modes")
    override val specs = mapOf(
        "water-heater-operation-modes" to """["operation_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.operation_mode), "operation_list", { st()?.state }, "operation_modes", true,
            WH_ICON, WH_TEXT, "mdi:water-boiler",
            { m -> StateColor.stateColor(id, EntityState(m, a())) ?: col() }) { call("water_heater.set_operation_mode", JSONObject().put("operation_mode", it)) }
    } }
}


/** style: slider – Regler zwischen min und max (Schritt), Wert in der Zustandsfarbe. */
internal fun targetSlider(c: FeatureCtx, attr: String, minKey: String, maxKey: String, minDef: Double, maxDef: Double,
                          step: () -> Double, send: (Double) -> Unit): android.view.View = with(c) {
    fun lo() = a().optDouble(minKey, minDef)
    fun hi() = a().optDouble(maxKey, maxDef)
    val sl = HaSlider(ctx) { fr ->
        val s = step(); val v = Math.round((lo() + fr * (hi() - lo())) / s) * s
        send(v.coerceIn(lo(), hi()))
    }
    p.bind(id, own) {
        val v = a().optDouble(attr, Double.NaN)
        sl.color = col()
        sl.set(if (v.isNaN() || hi() <= lo()) 0f else ((v - lo()) / (hi() - lo())).toFloat())
    }
    sl
}
