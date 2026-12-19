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

/**
 * hui-fan-speed-card-feature (HA 2026.12): Tasten je Stufe (aus, an / niedrig, hoch / 1 … n) bis 6 Stufen (inkl. aus),
 * sonst Schieber; style buttons|slider wählt bei 3 … 11 Stufen (data/fan.ts resolveFanSpeedStyle).
 */
object FanSpeedFeature : FeatureType {
    override val types = setOf("fan-speed")
    override val specs = mapOf(
        "fan-speed" to """["style"]""",
    )

    private val NAMED = mapOf(2 to listOf("off", "on"), 3 to listOf("off", "low", "high"), 4 to listOf("off", "low", "medium", "high"))

    private fun step(a: JSONObject) = a.optDouble("percentage_step", 1.0).takeIf { it > 0 } ?: 1.0
    private fun count(a: JSONObject) = Math.round(100 / step(a)).toInt() + 1
    internal fun speeds(a: JSONObject): List<String>? { val n = count(a); if (n > 11) return null
        return NAMED[n] ?: (listOf("off") + (1 until n).map { it.toString() }) }
    internal fun style(a: JSONObject, cfg: String?): String {
        val n = count(a); val def = if (n <= 6) "buttons" else "slider"
        return if (n in 3..11 && cfg in setOf("buttons", "slider")) cfg!! else def
    }

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
        // Modus erst beim Binden festlegen: beim Aufbau kann der Zustand noch fehlen (dann wäre es immer der Schieber).
        val box = android.widget.FrameLayout(ctx)
        val seg = HaSegmented(ctx)
        val sl = HaSlider(ctx) { fr ->
            val stp = step(a()).coerceAtLeast(1.0)
            val pct = (Math.round(fr * 100 / stp) * stp).roundToInt()
            if (pct <= 0) call("fan.turn_off") else call("fan.set_percentage", JSONObject().put("percentage", pct))
        }
        val icons = mapOf("on" to "mdi:fan", "off" to "mdi:fan-off")
        val lp = android.widget.FrameLayout.LayoutParams(-1, -1)
        p.bind(id, own) {
            val at = a(); val stp = step(at); val list = speeds(at)
            val on = st()?.state == "on"
            val pct = if (on) at.optDouble("percentage", 0.0) else 0.0
            if (list != null && style(at, f.optString("style").ifEmpty { null }) == "buttons") {
                if (seg.parent == null) { box.removeAllViews(); box.addView(seg, lp) }
                val cur = list.getOrNull(Math.round(pct / stp).toInt()) ?: "off"
                seg.set(list.mapIndexed { i, s -> Triple(s, icons[s] ?: (if (s.toIntOrNull() == null) "mdi:fan-speed-${i.coerceIn(1, 3)}" else null), s) },
                    cur, { col() }) { v ->
                    val i = list.indexOf(v).coerceAtLeast(0)
                    call("fan.set_percentage", JSONObject().put("percentage", Math.floor(i * stp).toInt()))
                }
            } else {
                if (sl.parent == null) { box.removeAllViews(); box.addView(sl, lp) }
                sl.color = col(); sl.set((pct / 100).toFloat())
            }
        }
        box
    } }
}

object FanPresetModesFeature : FeatureType {
    override val types = setOf("fan-preset-modes")
    override val specs = mapOf(
        "fan-preset-modes" to """["preset_modes", "style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            // Symbole wie HA (fan/icons.json): jede Voreinstellung mdi:circle-medium, Auswahlfeld mdi:tune-variant
            modes(I18n.s(R.string.preset), "preset_modes", { a().optString("preset_mode").ifEmpty { null } }, "preset_modes", false,
            emptyMap(), PRESET_TEXT, "mdi:tune-variant", optIcon = "mdi:circle-medium") { call("fan.set_preset_mode", JSONObject().put("preset_mode", it)) }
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
                seg.set(listOf(Triple("forward", "mdi:rotate-right", I18n.s(R.string.forward)), Triple("reverse", "mdi:rotate-left", I18n.s(R.string.reverse))),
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
