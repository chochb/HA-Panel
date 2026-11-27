package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Lüfter

object FanSpeedFeature : FeatureType {
    override val types = setOf("fan-speed")
    override val specs = mapOf(
        "fan-speed" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            slider({ if (st()?.state == "on") a().optDouble("percentage", 0.0).toFloat() / 100f else 0f }) { fr ->
            val step = a().optDouble("percentage_step", 1.0).coerceAtLeast(1.0)
            val pct = (Math.round(fr * 100 / step) * step).roundToInt()
            if (pct <= 0) call("fan.turn_off") else call("fan.set_percentage", JSONObject().put("percentage", pct))
        }
    } }
}

object FanPresetModesFeature : FeatureType {
    override val types = setOf("fan-preset-modes")
    override val specs = mapOf(
        "fan-preset-modes" to """["preset_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.preset), "preset_modes", { a().optString("preset_mode").ifEmpty { null } }, "preset_modes", false,
            PRESET_ICON, PRESET_TEXT, "mdi:tune") { call("fan.set_preset_mode", JSONObject().put("preset_mode", it)) }
    } }
}

object FanDirectionFeature : FeatureType {
    override val types = setOf("fan-direction")
    override val specs = mapOf(
        "fan-direction" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            HaSegmented(ctx).also { seg ->
            p.bind(id, own) {
                seg.set(listOf(Triple("forward", "mdi:axis-z-rotate-counterclockwise", I18n.s(R.string.forward)), Triple("reverse", "mdi:axis-z-rotate-clockwise", I18n.s(R.string.reverse))),
                    a().optString("direction"), { col() }) { call("fan.set_direction", JSONObject().put("direction", it)) }
            }
        }
    } }
}

object FanOscillateFeature : FeatureType {
    override val types = setOf("fan-oscillate")
    override val specs = mapOf(
        "fan-oscillate" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            HaSegmented(ctx).also { seg ->
            p.bind(id, own) {
                seg.set(listOf(Triple("false", "mdi:arrow-oscillating-off", I18n.s(R.string.off)), Triple("true", "mdi:arrow-oscillating", I18n.s(R.string.on))),
                    a().optBoolean("oscillating").toString(), { col() }) { call("fan.oscillate", JSONObject().put("oscillating", it == "true")) }
            }
        }
    } }
}
