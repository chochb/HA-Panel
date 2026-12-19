package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** ab 3.3.5rc3: light-color-favorites ohne gespeicherte Favoriten wie computeDefaultFavoriteColors (HA data/light.ts). */
class LightFavoritesTest {
    private fun attrs(vararg modes: String) = JSONObject().put("supported_color_modes", JSONArray(modes.toList()))
        .put("min_color_temp_kelvin", 2700).put("max_color_temp_kelvin", 6500)

    @Test fun colorTempOnly() {
        val f = LightColorFavoritesFeature.defaultFavoriteColors(attrs("color_temp"))
        assertEquals(4, f.length())
        assertEquals(listOf(2700, 3967, 5233, 6500), (0 until 4).map { f.getJSONObject(it).getInt("color_temp_kelvin") })
    }

    @Test fun colorTempAndColor() {
        val f = LightColorFavoritesFeature.defaultFavoriteColors(attrs("color_temp", "xy"))
        assertEquals(8, f.length())
        assertEquals("[127,172,255]", f.getJSONObject(4).getJSONArray("rgb_color").toString())
        assertEquals("[255,110,84]", f.getJSONObject(7).getJSONArray("rgb_color").toString())
    }

    @Test fun colorOnlyUsesWarmToColdRgb() {
        val f = LightColorFavoritesFeature.defaultFavoriteColors(attrs("hs"))
        assertEquals(8, f.length())
        assertEquals(255, f.getJSONObject(0).getJSONArray("rgb_color").getInt(0))   // 2000 K: rot voll
        assertEquals(false, f.getJSONObject(0).has("color_temp_kelvin"))
    }

    @Test fun brightnessOnlyHasNone() {
        assertEquals(0, LightColorFavoritesFeature.defaultFavoriteColors(attrs("brightness")).length())
    }
}
