package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Licht

object LightBrightnessFeature : FeatureType {
    override val types = setOf("light-brightness")
    override val specs = mapOf(
        "light-brightness" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            slider({ if (st()?.state == "on") (a().optDouble("brightness", 255.0) / 255.0).toFloat() else 0f }) { fr ->
            val pct = (fr * 100).roundToInt()
            if (pct <= 0) call("light.turn_off") else call("light.turn_on", JSONObject().put("brightness_pct", pct))
        }
    } }
}

object LightColorTempFeature : FeatureType {
    override val types = setOf("light-color-temp")
    override val specs = mapOf(
        "light-color-temp" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            HaSlider(ctx) { fr ->
            val lo = a().optInt("min_color_temp_kelvin", 2000); val hi = a().optInt("max_color_temp_kelvin", 6500)
            call("light.turn_on", JSONObject().put("color_temp_kelvin", (lo + fr * (hi - lo)).roundToInt()))
        }.also { s ->
            s.gradient = intArrayOf(0xFFFFA757.toInt(), 0xFFFFE4CE.toInt(), 0xFFE6EBFF.toInt())   // warm -> kalt
            p.bind(id, own) {
                val lo = a().optDouble("min_color_temp_kelvin", 2000.0); val hi = a().optDouble("max_color_temp_kelvin", 6500.0)
                val k = a().optDouble("color_temp_kelvin", Double.NaN)
                s.set(if (k.isNaN() || hi <= lo) 0f else ((k - lo) / (hi - lo)).toFloat())
            }
        }
    } }
}

object LightEffectFeature : FeatureType {
    override val types = setOf("light-effect")
    override val specs = mapOf(
        "light-effect" to """["style", "effects"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.effect), "effect_list", { a().takeUnless { it.isNull("effect") }?.optString("effect")?.ifEmpty { null } }, "effects", false,
            emptyMap(), emptyMap(), "mdi:creation") { call("light.turn_on", JSONObject().put("effect", it)) }
    } }
}

object LightColorFavoritesFeature : FeatureType {
    override val types = setOf("light-color-favorites")

    private val COLOR_MODES = setOf("hs", "xy", "rgb", "rgbw", "rgbww")

    /** Wie computeDefaultFavoriteColors (HA data/light.ts): 4 Weißtöne (color_temp_kelvin, sonst rgb 2000–6500 K),
     *  bei Farblicht dazu Blau, Lila, Rosa, Rot. Gilt, solange in der Registry keine favorite_colors stehen. */
    internal fun defaultFavoriteColors(a: JSONObject): JSONArray {
        val modes = a.optJSONArray("supported_color_modes")?.let { m -> (0 until m.length()).map { m.optString(it) } } ?: emptyList()
        val ct = "color_temp" in modes; val color = modes.any { it in COLOR_MODES }
        val out = JSONArray()
        if (ct) {
            val min = a.optDouble("min_color_temp_kelvin", 2000.0); val max = a.optDouble("max_color_temp_kelvin", 6500.0)
            for (i in 0 until 4) out.put(JSONObject().put("color_temp_kelvin", (min + (max - min) / 3 * i).roundToInt()))
        } else if (color) {
            for (i in 0 until 4) { val c = Features.kelvinRgb((2000 + 4500.0 / 3 * i).roundToInt())
                out.put(JSONObject().put("rgb_color", JSONArray().put(c[0]).put(c[1]).put(c[2]))) }
        }
        if (color) for (rgb in listOf(intArrayOf(127, 172, 255), intArrayOf(215, 150, 255), intArrayOf(255, 158, 243), intArrayOf(255, 110, 84)))
            out.put(JSONObject().put("rgb_color", JSONArray().put(rgb[0]).put(rgb[1]).put(rgb[2])))
        return out
    }
    override val specs = mapOf(
        "light-color-favorites" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            favorites(id, p, own, "light", "favorite_colors", { defaultFavoriteColors(a()) }) { fav, row ->
            val o = fav as? JSONObject ?: return@favorites null
            val col = o.optJSONArray("rgb_color")?.let { Color.rgb(it.optInt(0), it.optInt(1), it.optInt(2)) }
                ?: o.optJSONArray("hs_color")?.let { Color.HSVToColor(floatArrayOf(it.optDouble(0).toFloat(), it.optDouble(1).toFloat() / 100f, 1f)) }
                ?: if (o.has("color_temp_kelvin")) kelvin(o.optInt("color_temp_kelvin")) else Color.WHITE
            TextView(ctx).apply {
                background = HaUi.rounded(ctx, col, 21f); isClickable = true
                setOnClickListener { call("light.turn_on", JSONObject(o.toString())) }
            }
        }
    } }
}
