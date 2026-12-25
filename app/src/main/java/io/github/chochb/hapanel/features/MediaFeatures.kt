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
        // ab 3.4.4b4 (#83): eigene Werte für den deaktivierten Zustand (card_mod/UIX `.button:disabled`)
        (tv.tag as? HaUi.ButtonLook)?.let { l ->
            val fg = if (disabled) l.disFg ?: ((l.fg and 0x00FFFFFF) or (0x61 shl 24)) else l.fg
            tv.setTextColor(fg)
            if (l.disBg != null || l.disBgA != null)
                tv.background = if (disabled) HaUi.rounded(tv.context, HaUi.alpha(l.disBg ?: l.bg, l.disBgA ?: l.bgA)) else HaUi.pressable(tv.context, l.bg, l.bgA)
            return
        }
        val base = (tv.tag as? Int) ?: tv.currentTextColor.also { tv.tag = it }
        tv.setTextColor(if (disabled) (base and 0x00FFFFFF) or (0x61 shl 24) else base)
    }
}

object MediaPlayerPlaybackFeature : FeatureType {
    override val types = setOf("media-player-playback")
    override val specs = mapOf(
        "media-player-playback" to """["controls", "hide_disabled_controls"]""",
    )

    // MediaPlayerEntityFeature-Bits
    private const val PAUSE = 1; private const val MUTE = 8; private const val PREV = 16; private const val NEXT = 32
    private const val ON = 128; private const val OFF = 256; private const val STEP = 1024; private const val STOP = 4096
    private const val PLAY = 16384; private const val SHUFFLE = 32768; private const val REPEAT = 262144

    /** MEDIA_PLAYER_PLAYBACK_CONTROLS_FEATURES (HA 2026.12): Taste nur, wenn eines der Merkmale unterstützt wird. */
    private val NEEDS = mapOf(
        "turn_on" to ON, "turn_off" to OFF, "power" to (ON or OFF), "media_play" to PLAY, "media_pause" to PAUSE,
        "media_play_pause" to (PLAY or PAUSE), "media_stop" to STOP, "media_previous_track" to PREV, "media_next_track" to NEXT,
        "volume_down" to STEP, "volume_up" to STEP, "volume_mute" to MUTE, "shuffle" to SHUFFLE, "repeat" to REPEAT)
    /** ältere Schlüssel (HA bis 2025 / frühere App) → Dienstnamen */
    private val ALIASES = mapOf("previous" to "media_previous_track", "next" to "media_next_track", "play_pause" to "media_play_pause",
        "play" to "media_play", "pause" to "media_pause", "stop" to "media_stop")
    private val DEFAULT = listOf("power", "media_previous_track", "media_play_pause", "media_next_track")
    private val DEFAULT_ASSUMED = listOf("turn_on", "turn_off", "media_previous_track", "media_play", "media_pause", "media_next_track")

    override fun create(c: FeatureCtx): View? = with(c) { with(Features) {
            val cfg = cfgList("controls")?.map { ALIASES[it] ?: it }
            val hide = f.optBoolean("hide_disabled_controls")
            val group = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            group.dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(0); setSize(ctx.dpi(HaUi.GAP), 1) }
            group.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            var narrow = false
            var shownKey = ""
            fun build() {
                val st = st()
                val assumed = st?.attrs?.optBoolean("assumed_state") == true
                val sf = st?.attrs?.optInt("supported_features", 0) ?: 0
                val active = mediaActive(st); val playing = st?.state == "playing"
                // computeMediaPlayerPlaybackButtons: unterstützte Tasten mit Zustand „disabled“
                data class Btn(val key: String, val icon: String, val action: String, val disabled: Boolean, val extra: JSONObject? = null)
                val list = (cfg ?: if (assumed) DEFAULT_ASSUMED else DEFAULT).filter { k -> NEEDS[k]?.let { sf and it != 0 } ?: false }.map { k ->
                    when (k) {
                        "turn_on" -> Btn(k, "mdi:power-on", "turn_on", st == null || st.state == "unavailable" || (active && !assumed))
                        "turn_off" -> Btn(k, "mdi:power-off", "turn_off", !active && !assumed)
                        "power" -> Btn(k, "mdi:power-standby", if (active) "turn_off" else "turn_on", sf and (if (active) OFF else ON) == 0)
                        "media_play" -> Btn(k, "mdi:play", "media_play", !assumed && (!active || playing))
                        "media_pause" -> Btn(k, "mdi:pause", "media_pause", !playing && !assumed)
                        "media_play_pause" -> { val canPause = sf and PAUSE != 0
                            Btn(k, if (!playing) "mdi:play" else if (canPause) "mdi:pause" else "mdi:stop",
                                if (!playing) "media_play" else if (canPause) "media_pause" else "media_stop", !active) }
                        "media_stop" -> Btn(k, "mdi:stop", "media_stop", !mediaContext(st))
                        "media_previous_track" -> Btn(k, "mdi:skip-previous", "media_previous_track", !mediaContext(st))
                        "media_next_track" -> Btn(k, "mdi:skip-next", "media_next_track", !mediaContext(st))
                        "volume_down" -> Btn(k, "mdi:volume-minus", "volume_down", !active)
                        "volume_up" -> Btn(k, "mdi:volume-plus", "volume_up", !active)
                        "volume_mute" -> Btn(k, if (st?.attrs?.optBoolean("is_volume_muted") == true) "mdi:volume-off" else "mdi:volume-high", "volume_mute", !active,
                            JSONObject().put("is_volume_muted", st?.attrs?.optBoolean("is_volume_muted") != true))
                        "shuffle" -> Btn(k, if (st?.attrs?.optBoolean("shuffle") == true) "mdi:shuffle" else "mdi:shuffle-disabled", "shuffle_set", !mediaContext(st),
                            JSONObject().put("shuffle", st?.attrs?.optBoolean("shuffle") != true))
                        else -> { val r = st?.attrs?.optString("repeat")?.ifEmpty { "off" } ?: "off"
                            Btn(k, if (r == "all") "mdi:repeat" else if (r == "one") "mdi:repeat-once" else "mdi:repeat-off", "repeat_set", !mediaContext(st),
                                JSONObject().put("repeat", if (r == "off") "one" else if (r == "one") "all" else "off")) }
                    }
                }.let { l -> if (hide) l.filter { !it.disabled } else l }
                    // _filterNarrow: unter 200 px Breite und mehr als 3 Tasten ohne Titel vor/zurück
                    .let { l -> if (narrow && l.size > 3) l.filter { it.key != "media_previous_track" && it.key != "media_next_track" } else l }
                val key = list.joinToString(",") { it.key }
                if (key != shownKey) {
                    shownKey = key
                    group.removeAllViews()
                    for (b in list) group.addView(HaUi.button(ctx, b.icon) {}, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                }
                for ((i, b) in list.withIndex()) {
                    val v = group.getChildAt(i) as? TextView ?: continue
                    v.text = Mdi.glyph(b.icon)
                    v.setOnClickListener { call("media_player.${b.action}", b.extra ?: JSONObject()) }
                    setDisabled(v, b.disabled)
                }
            }
            p.bind(id, own) { build() }
            group.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or2, _ ->
                if (r - l != or2 - ol) { val n = r - l < ctx.dpi(204) /* HA misst clientWidth < 200 am Host; Inline-Spur liegt bei ~200 css, Rundung/Rahmen */
                    if (n != narrow) { narrow = n; group.post { build() } } }
            }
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
