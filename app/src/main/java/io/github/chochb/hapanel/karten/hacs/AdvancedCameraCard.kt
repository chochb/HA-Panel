package io.github.chochb.hapanel

import android.view.View
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kamera live (custom:advanced-camera-card, früher custom:frigate-card; dermotduffy/advanced-camera-card), ab 2.49b1
 * (HA-Panel#15): nur die Live-Ansicht. Gezeigt wird die erste Kamera aus `cameras` (camera_entity) wie picture-entity
 * mit `camera_view: live` (WebRTC/HLS über HA, wie die Bildkarten). Mehrere Kameras: Tippen wechselt zur nächsten, sonst
 * öffnet Tippen die Kamera groß. Clips, Snapshots, Timeline, Menü und Frigate-Ereignisse gibt es nicht.
 */
object AdvancedCameraCard : CardType {
    override val types = setOf("custom:advanced-camera-card", "custom:frigate-card")

    private val SPEC = """
        {
          "keys": ["cameras", "dimensions", "type"],
          "partial": {
            "view": {"en": "Live view only", "de": "Nur Live-Ansicht"},
            "live": {"en": "Live view with the default player (WebRTC/HLS via Home Assistant)", "de": "Live-Ansicht mit dem Standard-Player (WebRTC/HLS über Home Assistant)"},
            "menu": {"en": "No menu", "de": "Ohne Menü"},
            "media_viewer": {"en": "No clips or snapshots", "de": "Ohne Clips und Schnappschüsse"},
            "media_gallery": {"en": "No clips or snapshots", "de": "Ohne Clips und Schnappschüsse"},
            "timeline": {"en": "No timeline", "de": "Ohne Zeitleiste"},
            "elements": {"en": "No overlay elements", "de": "Ohne Overlay-Elemente"}
          },
          "superfluous": ["cameras_global", "performance", "debug", "status_bar", "image", "card_wide_config",
                          "overrides", "profiles", "remote_control", "folders", "card_id", "automations"]
        }
    """.trimIndent()
    override val specs = mapOf("custom:advanced-camera-card" to SPEC, "custom:frigate-card" to SPEC)

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    /** camera_entity aller Kameras (ältere frigate-card: auch `camera_entity` direkt auf der Karte). */
    private fun cameras(card: JSONObject): List<String> {
        val out = ArrayList<String>()
        val arr = card.optJSONArray("cameras") ?: JSONArray()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { c ->
            (c.optString("camera_entity").ifEmpty { c.optJSONObject("webrtc_card")?.optString("entity").orEmpty() })
                .takeIf { it.startsWith("camera.") }?.let { out += it }
        }
        card.optString("camera_entity").takeIf { it.startsWith("camera.") && it !in out }?.let { out += it }
        return out
    }

    /** dimensions.aspect_ratio der Karte ("16:9", "4/3", Zahl), Vorgabe 16:9 wie die Karte. */
    private fun ratio(card: JSONObject): String {
        val r = card.optJSONObject("dimensions")?.opt("aspect_ratio") ?: return "16:9"
        return when (r) {
            is Number -> r.toString()
            is JSONArray -> if (r.length() == 2) "${r.opt(0)}:${r.opt(1)}" else "16:9"
            else -> r.toString().replace('/', ':').replace(' ', ':').ifEmpty { "16:9" }
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val cams = cameras(card).ifEmpty { return null }
        val box = FrameLayout(p.act)
        var idx = 0
        fun show() {
            box.removeAllViews()
            val pic = JSONObject().put("type", "picture-entity").put("entity", cams[idx]).put("camera_view", "live")
                .put("show_name", false).put("show_state", false).put("aspect_ratio", ratio(card))
                .put("tap_action", JSONObject().put("action", "none"))
            PictureEntityCardType.create(pic, p)?.let { v ->
                v.isClickable = false
                box.addView(v, FrameLayout.LayoutParams(MATCH, WRAP))
            }
        }
        show()
        box.isClickable = true
        box.setOnClickListener {
            if (cams.size > 1) { idx = (idx + 1) % cams.size; show() } else MoreInfo.show(p, cams[idx])
        }
        return box
    }
}
