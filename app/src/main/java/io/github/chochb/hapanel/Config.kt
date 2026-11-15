package io.github.chochb.hapanel

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/** name == null: friendly_name aus HA verwenden. */
sealed class TileDef(val entity: String, val name: String?)
class LightDef(entity: String, name: String?) : TileDef(entity, name)
class CoverDef(entity: String, name: String?, val tapScript: String?) : TileDef(entity, name)
class ClimateDef(entity: String, name: String?) : TileDef(entity, name)

class PanelLayout(val tiles: List<TileDef>, val weather: String?, val skipped: Int) {
    val entityIds: List<String> get() = (tiles.map { it.entity } + listOfNotNull(weather)).distinct()
}

/**
 * Liest die erste Ansicht eines HA-Dashboards. Unterstuetzt: tile-Karten fuer light/cover/climate,
 * weather-forecast (Kopfzeile). Alles andere wird uebersprungen. Verschachtelte "cards" werden durchsucht.
 */
object LayoutParser {
    fun parse(cfg: JSONObject): PanelLayout {
        val view = cfg.optJSONArray("views")?.optJSONObject(0) ?: return PanelLayout(emptyList(), null, 0)
        val cards = ArrayList<JSONObject>()
        collect(view.optJSONArray("cards"), cards)
        view.optJSONArray("sections")?.let { secs ->
            for (i in 0 until secs.length()) collect(secs.optJSONObject(i)?.optJSONArray("cards"), cards)
        }
        val tiles = ArrayList<TileDef>()
        var weather: String? = null
        var skipped = 0
        for (c in cards) {
            val type = c.optString("type")
            val entity = c.optString("entity")
            val domain = entity.substringBefore('.', "")
            val name = (c.opt("name") as? String)?.trim()?.ifEmpty { null }
            when {
                type == "weather-forecast" && domain == "weather" -> if (weather == null) weather = entity
                type == "tile" && domain == "weather" -> if (weather == null) weather = entity
                type == "tile" && domain == "light" -> tiles += LightDef(entity, name)
                type == "tile" && domain == "climate" -> tiles += ClimateDef(entity, name)
                type == "tile" && domain == "cover" -> tiles += CoverDef(entity, name, scriptOf(c.optJSONObject("tap_action")))
                type == "heading" -> {}
                else -> skipped++
            }
        }
        Log.i(HaClient.TAG, "Layout: ${tiles.size} Kacheln, Wetter=$weather, uebersprungen=$skipped")
        return PanelLayout(tiles, weather, skipped)
    }

    private fun collect(arr: JSONArray?, out: MutableList<JSONObject>) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val nested = c.optJSONArray("cards")
            if (nested != null) collect(nested, out) else out += c
        }
    }

    /** tap_action perform-action auf ein Skript -> "script.xyz", sonst null. */
    private fun scriptOf(a: JSONObject?): String? {
        if (a == null || a.optString("action") != "perform-action") return null
        val s = a.optString("perform_action")
        return if (s.startsWith("script.")) s else null
    }
}

fun TileDef.title(st: EntityState?): String =
    name ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: entity
