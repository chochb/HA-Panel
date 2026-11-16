package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// Kachelfunktionen: Medien

object MediaPlayerPlaybackFeature : FeatureType {
    override val types = setOf("media-player-playback")
    override val specs = mapOf(
        "media-player-playback" to """["controls"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val ctrls = cfgList("controls") ?: listOf("previous", "play_pause", "next")
            val views = ArrayList<View>()
            for (c in ctrls) {
                val (icon, svc) = when (c) {
                    "previous" -> "mdi:skip-previous" to "media_previous_track"; "next" -> "mdi:skip-next" to "media_next_track"
                    "play_pause" -> "mdi:play-pause" to "media_play_pause"; "play" -> "mdi:play" to "media_play"
                    "pause" -> "mdi:pause" to "media_pause"; "stop" -> "mdi:stop" to "media_stop"
                    "turn_on" -> "mdi:power" to "turn_on"; "turn_off" -> "mdi:power" to "turn_off"
                    "volume_up" -> "mdi:volume-plus" to "volume_up"; "volume_down" -> "mdi:volume-minus" to "volume_down"
                    else -> continue
                }
                val b = HaUi.button(ctx, icon) { call("media_player.$svc") }
                if (c == "play_pause") p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "playing") "mdi:pause" else "mdi:play") }
                views += b
            }
            HaUi.group(ctx, views)
    } }
}

object MediaPlayerVolumeButtonsFeature : FeatureType {
    override val types = setOf("media-player-volume-buttons")
    override val specs = mapOf(
        "media-player-volume-buttons" to """["step"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val step = f.optInt("step", 5) / 100.0
            var local = Double.NaN
            lateinit var nb: HaNumberButtons
            nb = HaNumberButtons(ctx) { dir ->
                val cur = a().optDouble("volume_level", Double.NaN)
                val base = if (!local.isNaN()) local else cur
                if (base.isNaN()) call(if (dir > 0) "media_player.volume_up" else "media_player.volume_down")
                else {
                    local = (base + dir * step).coerceIn(0.0, 1.0)
                    nb.value.text = "${(local * 100).roundToInt()} %"
                    call("media_player.volume_set", JSONObject().put("volume_level", local))
                }
            }
            p.bind(id, own) {
                local = Double.NaN
                val v = a().optDouble("volume_level", Double.NaN)
                nb.value.text = if (v.isNaN()) "–" else "${(v * 100).roundToInt()} %"
            }
            nb
    } }
}

object MediaPlayerVolumeSliderFeature : FeatureType {
    override val types = setOf("media-player-volume-slider")
    override val specs = mapOf(
        "media-player-volume-slider" to """[]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            slider({ a().optDouble("volume_level", 0.0).toFloat() }) { fr ->
            call("media_player.volume_set", JSONObject().put("volume_level", fr.toDouble()))
        }
    } }
}

object MediaPlayerSourceFeature : FeatureType {
    override val types = setOf("media-player-source")
    override val specs = mapOf(
        "media-player-source" to """["style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.source), "source_list", { a().optString("source").ifEmpty { null } }, "sources", false,
            emptyMap(), emptyMap(), "mdi:import") { call("media_player.select_source", JSONObject().put("source", it)) }
    } }
}

object MediaPlayerSoundModeFeature : FeatureType {
    override val types = setOf("media-player-sound-mode")
    override val specs = mapOf(
        "media-player-sound-mode" to """["style"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.sound_mode), "sound_mode_list", { a().optString("sound_mode").ifEmpty { null } }, "sound_modes", false,
            emptyMap(), emptyMap(), "mdi:music-note") { call("media_player.select_sound_mode", JSONObject().put("sound_mode", it)) }
    } }
}
