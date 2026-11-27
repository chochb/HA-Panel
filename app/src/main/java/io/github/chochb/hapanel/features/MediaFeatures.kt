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

/** HA stateActive für media_player: aktiv außer standby, off, unavailable, unknown. */
internal fun mediaActive(st: EntityState?): Boolean = st != null && st.state !in setOf("standby", "off", "unavailable", "unknown")

/** Tastenzustand wie media-player-playback-controls (HA 2026.11): Taste deaktiviert, wenn sie im Zustand nicht greift. */
private fun mediaContext(st: EntityState?): Boolean =
    st != null && (st.state == "playing" || st.state == "paused" || st.attrs.optBoolean("assumed_state"))

/** Deaktivierte Taste wie ha-control-button[disabled]: Symbol halb durchsichtig, nicht antippbar. */
internal fun setDisabled(b: View, disabled: Boolean) {
    b.isEnabled = !disabled; b.isClickable = !disabled
    // ha-control-button[disabled]: Fläche bleibt, nur das Symbol wird blass (--disabled-text-color)
    (b as? android.widget.TextView)?.let { tv ->
        val base = (tv.tag as? Int) ?: tv.currentTextColor.also { tv.tag = it }
        tv.setTextColor(if (disabled) (base and 0x00FFFFFF) or (0x61 shl 24) else base)
    }
}

object MediaPlayerPlaybackFeature : FeatureType {
    /** Dienstnamen aus dem HA-Editor → interne Schlüssel */
    private val CONTROL_ALIASES = mapOf(
        "media_previous_track" to "previous", "media_next_track" to "next", "media_play_pause" to "play_pause",
        "media_play" to "play", "media_pause" to "pause", "media_stop" to "stop",
        "volume_up" to "volume_up", "volume_down" to "volume_down", "turn_on" to "turn_on", "turn_off" to "turn_off",
    )
    override val types = setOf("media-player-playback")
    override val specs = mapOf(
        "media-player-playback" to """["controls", "hide_disabled_controls"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val ctrls = cfgList("controls") ?: listOf("previous", "play_pause", "next")
            val hide = f.optBoolean("hide_disabled_controls")
            val views = ArrayList<View>()
            val group = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (raw in ctrls) {
                // ab 1.69: HA speichert die Tasten als Dienstnamen (media_previous_track, media_play_pause …)
                val k = CONTROL_ALIASES[raw] ?: raw
                val (icon, svc) = when (k) {
                    "previous" -> "mdi:skip-previous" to "media_previous_track"; "next" -> "mdi:skip-next" to "media_next_track"
                    "play_pause" -> "mdi:play-pause" to "media_play_pause"; "play" -> "mdi:play" to "media_play"
                    "pause" -> "mdi:pause" to "media_pause"; "stop" -> "mdi:stop" to "media_stop"
                    "turn_on" -> "mdi:power" to "turn_on"; "turn_off" -> "mdi:power" to "turn_off"
                    "volume_up" -> "mdi:volume-plus" to "volume_up"; "volume_down" -> "mdi:volume-minus" to "volume_down"
                    else -> continue
                }
                var action = svc
                val b = HaUi.button(ctx, icon) { call("media_player.$action") }
                // Zustand je Taste wie MEDIA_PLAYER_PLAYBACK_CONTROLS_BUTTONS
                p.bind(id, own) {
                    val st = st()
                    val playing = st?.state == "playing"
                    val disabled = when (k) {
                        "previous", "next", "stop" -> !mediaContext(st)
                        "play_pause" -> {
                            val canPause = (a().optInt("supported_features") and 1) != 0
                            action = if (!playing) "media_play" else if (canPause) "media_pause" else "media_stop"
                            b.text = Mdi.glyph(if (!playing) "mdi:play" else if (canPause) "mdi:pause" else "mdi:stop")
                            !mediaActive(st)
                        }
                        "play" -> !st?.attrs?.optBoolean("assumed_state").let { it == true } && (!mediaActive(st) || playing)
                        "pause" -> !playing && st?.attrs?.optBoolean("assumed_state") != true
                        "turn_on" -> st == null || st.state == "unavailable" || mediaActive(st)
                        "turn_off" -> !mediaActive(st)
                        else -> !mediaActive(st)
                    }
                    setDisabled(b, disabled)
                    // hide_disabled_controls: deaktivierte Tasten ausblenden statt grau
                    if (hide) b.visibility = if (disabled) View.GONE else View.VISIBLE
                }
                views += b
            }
            // Abstand 12 nur zwischen sichtbaren Tasten (wie gap)
            group.dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(0); setSize(ctx.dpi(HaUi.GAP), 1) }
            group.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            for (v in views) group.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            group
    } }
}

object MediaPlayerVolumeButtonsFeature : FeatureType {
    override val types = setOf("media-player-volume-buttons")
    override val specs = mapOf(
        "media-player-volume-buttons" to """["step", "show_mute_button"]""",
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
            // Stummschalten daneben wie HA: nur mit VOLUME_MUTE (8) und show_mute_button nicht false
            // ab 1.69: Merkmale erst beim Zustand prüfen (beim Aufbau fehlt der Zustand oft noch)
            if (!f.optBoolean("show_mute_button", true)) return@with nb
            val mute = HaUi.button(ctx, "mdi:volume-high") {
                call("media_player.volume_mute", JSONObject().put("is_volume_muted", !a().optBoolean("is_volume_muted")))
            }
            p.bind(id, own) {
                mute.text = Mdi.glyph(if (a().optBoolean("is_volume_muted")) "mdi:volume-off" else "mdi:volume-high")
                mute.visibility = if ((a().optInt("supported_features") and 8) != 0) View.VISIBLE else View.GONE
            }
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(nb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                addView(mute, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = ctx.dpi(HaUi.GAP) })
                addOnLayoutChangeListener { _, _, t, _, b, _, _, _, _ ->
                    val h = b - t
                    if (h > 0 && mute.layoutParams.width != h) post { mute.layoutParams = mute.layoutParams.apply { width = h } } }
            }
    } }
}

object MediaPlayerVolumeSliderFeature : FeatureType {
    override val types = setOf("media-player-volume-slider")
    override val specs = mapOf(
        "media-player-volume-slider" to """["show_mute_button"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val sl = slider({ a().optDouble("volume_level", 0.0).toFloat() }) { fr ->
                call("media_player.volume_set", JSONObject().put("volume_level", fr.toDouble()))
            }
            // Stummschalten daneben wie HA (renderMuteButton): nur mit VOLUME_MUTE (8) und show_mute_button nicht false
            // ab 1.69: Merkmale erst beim Zustand prüfen (beim Aufbau fehlt der Zustand oft noch)
            if (!f.optBoolean("show_mute_button", true)) return@with sl
            val mute = HaUi.button(ctx, "mdi:volume-high") {
                call("media_player.volume_mute", JSONObject().put("is_volume_muted", !a().optBoolean("is_volume_muted")))
            }
            p.bind(id, own) {
                mute.text = Mdi.glyph(if (a().optBoolean("is_volume_muted")) "mdi:volume-off" else "mdi:volume-high")
                setDisabled(mute, st()?.state == "unavailable")
                mute.visibility = if ((a().optInt("supported_features") and 8) != 0) View.VISIBLE else View.GONE
            }
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(sl, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                // .mute: Breite = --feature-height (quadratisch), Abstand --feature-button-spacing
                addView(mute, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = ctx.dpi(HaUi.GAP) })
                addOnLayoutChangeListener { _, _, t, _, b, _, _, _, _ ->
                    val h = b - t
                    if (h > 0 && mute.layoutParams.width != h) post { mute.layoutParams = mute.layoutParams.apply { width = h } } }
            }
    } }
}

object MediaPlayerSourceFeature : FeatureType {
    override val types = setOf("media-player-source")
    override val specs = mapOf(
        "media-player-source" to """["style", "sources"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.source), "source_list", { a().optString("source").ifEmpty { null } }, "sources", false,
            emptyMap(), emptyMap(), "mdi:import") { call("media_player.select_source", JSONObject().put("source", it)) }
    } }
}

object MediaPlayerSoundModeFeature : FeatureType {
    override val types = setOf("media-player-sound-mode")
    override val specs = mapOf(
        "media-player-sound-mode" to """["style", "sound_modes"]""",
    )

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            modes(I18n.s(R.string.sound_mode), "sound_mode_list", { a().optString("sound_mode").ifEmpty { null } }, "sound_modes", false,
            emptyMap(), emptyMap(), "mdi:music-note") { call("media_player.select_sound_mode", JSONObject().put("sound_mode", it)) }
    } }
}
