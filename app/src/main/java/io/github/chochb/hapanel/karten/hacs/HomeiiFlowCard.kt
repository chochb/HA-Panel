package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * ab 3.2.2b1: HOMEii Music Flow (custom:homeii-music-flow, r11a/homeii-music-flow 6.2.0) nativ, Welle 1: immersiver
 * Player (Cover-Hintergrund mit Farbe aus dem Cover, Cover mit Quell-Badge, Titel, Fortschritt, Zurück/Play/Weiter,
 * Lautstärke-Pille mit Stumm), Aktionen-Fächer (Zufall, Wiederholen, Favorit, Warteschlange, Player, Gruppe,
 * Übertragen), Player-Fächer zur Auswahl, Seiten „Warteschlange“ (Liste, Tippen spielt, Menü Als Nächstes / Hoch /
 * Runter / Entfernen, Leeren) und „Player“ (Karten mit Lautstärke, Hierher verschieben, Gruppe).
 * Daten wie im Original über die Integration HOMEii Flow Engine (WebSocket `homeii_flow/…`): players/get,
 * queue/get, player/command, queue/action, queue/transfer, group/apply, favorites/set, ma/command (play_index) und
 * subscribe_music_assistant_events (nur Signale → neu laden). Laufende Werte (Position, Lautstärke, Titel) kommen
 * zusätzlich aus den HA-Zuständen der Player (eigenes Abo per HaClient.watch).
 * Nicht nativ: Sendspin „Dieses Gerät“, Bildschirmschoner, Ambient-Licht, Sprachdiktat, Nachtmodus, Editor;
 * Bibliothek/Suche folgen mit Welle 2.
 */
object HomeiiFlowCard : CardType {
    override val types = setOf("custom:homeii-music-flow", "custom:homeii-music-mobile")

    /** Ausgewertete Optionen (keys ohne superfluous); superfluous = Optionen des Originals ohne Wirkung in der App. */
    private const val HOMEII_SPEC = """
            {
              "keys": [
                "entity",
                "card_id",
                "homeii_engine_instance_id",
                "homeii_engine_profile_id",
                "homeii_engine_mode",
                "homeii_engine_timeout_ms",
                "show_source_badge",
                "show_quality_badge",
                "action_menu_labels",
                "mobile_volume_step_buttons",
                "mobile_volume_step_percent",
                "pinned_player_entity",
                "pinned_player_entities",
                "pinned_player_master",
                "pinned_players_exclusive",
                "excluded_player_entities",
                "player_sort_mode",
                "player_order_entities",
                "language",
                "main_opacity",
                "player_design",
                "player_order_entity_1",
                "player_order_entity_2",
                "player_order_entity_3",
                "player_order_entity_4",
                "player_order_entity_5",
                "player_order_entity_6",
                "player_order_entity_7",
                "player_order_entity_8",
                "player_order_entity_9",
                "player_order_entity_10",
                "player_order_entity_11",
                "player_order_entity_12",
                "player_order_entity_13",
                "player_order_entity_14",
                "player_order_entity_15",
                "player_order_entity_16",
                "player_order_entity_17",
                "player_order_entity_18",
                "player_order_entity_19",
                "player_order_entity_20",
                "mobile_library_tabs",
                "screensaver_enabled",
                "lrclib_lyrics_enabled",
                "ambient_light_enabled",
                "voice_assistant_enabled",
                "radio_shortcuts_enabled",
                "shortcut_scope",
                "mobile_studio_shortcut",
                "show_theme_toggle",
                "volume_wheel",
                "power_button_enabled",
                "aux_button_2_enabled",
                "aux_button_3_enabled",
                "aux_button_4_enabled",
                "hotel_mode",
                "mobile_home_shortcut",
                "mobile_show_up_next",
                "mobile_cover_flow",
                "night_mode",
                "mobile_quick_actions"
              ],
              "partial": {
                "player_design": {
                  "en": "Always the immersive player layout",
                  "de": "Immer die immersive Player-Ansicht"
                }
              },
              "superfluous": [
                "config_entry_id",
                "active_player_helper_entity",
                "rtl",
                "show_ma_button",
                "ma_interface_url",
                "ma_interface_target",
                "music_assistant_timeout_ms",
                "theme_mode",
                "performance_profile",
                "performance_mode",
                "popup_opacity",
                "layout_mode",
                "settings_source",
                "night_mode_auto_start",
                "night_mode_auto_end",
                "night_mode_days",
                "mobile_custom_color",
                "mobile_dynamic_theme_mode",
                "mobile_background_motion_mode",
                "mobile_custom_text_tone",
                "mobile_font_scale",
                "mobile_icon_scale",
                "mobile_compact_mode",
                "mobile_compact_widget_mode",
                "mobile_compact_edge_to_edge",
                "mobile_edge_to_edge",
                "mobile_layout_mode",
                "mobile_queue_flow",
                "mobile_library_default_layout",
                "mobile_footer_search_enabled",
                "mobile_footer_mode",
                "fan_theme",
                "fan_style",
                "mobile_home_shortcut_path",
                "mobile_volume_mode",
                "mobile_mic_mode",
                "voice_assistant_mode",
                "voice_assistant_agent_id",
                "voice_assistant_speak_feedback",
                "flow_assistant_response_timeout_ms",
                "flow_assistant_listen_timeout_ms",
                "flow_assistant_auto_close_ms",
                "mobile_main_bar_items",
                "show_empty_quick_shelf",
                "mobile_swipe_mode",
                "mobile_radio_source_mode",
                "mobile_radio_browser_country",
                "mobile_announcement_presets",
                "mobile_announcement_volume",
                "announcement_tts_entity",
                "announcement_dictation_mode",
                "announcement_assist_pipeline",
                "announcement_tts_language",
                "ambient_light_entities",
                "ambient_light_player_map",
                "ambient_light_brightness",
                "ambient_light_transition",
                "ambient_light_cooldown",
                "screensaver_auto_lyrics_when_playing",
                "screensaver_control_buttons",
                "screensaver_clock_mode",
                "screensaver_timeout_seconds",
                "screensaver_message",
                "screensaver_clock_size",
                "screensaver_clock_x",
                "screensaver_clock_y",
                "power_button_name",
                "power_button_icon",
                "power_button_action",
                "power_button_entity",
                "discovery_mode_enabled",
                "entity_sticky",
                "mobile_main_bar_item_1",
                "mobile_main_bar_item_2",
                "mobile_main_bar_item_3",
                "mobile_main_bar_item_4",
                "mobile_main_bar_item_5",
                "mobile_main_bar_item_6",
                "mobile_main_bar_item_7",
                "mobile_quick_action_1",
                "mobile_quick_action_2",
                "mobile_quick_action_3",
                "mobile_quick_action_4",
                "mobile_quick_action_5",
                "mobile_quick_action_6",
                "mobile_quick_action_7",
                "mobile_quick_action_8",
                "mobile_quick_action_9",
                "mobile_quick_action_10",
                "aux_button_2_name",
                "aux_button_2_icon",
                "aux_button_2_action",
                "aux_button_2_entity",
                "aux_button_3_name",
                "aux_button_3_icon",
                "aux_button_3_action",
                "aux_button_3_entity",
                "aux_button_4_name",
                "aux_button_4_icon",
                "aux_button_4_action",
                "aux_button_4_entity"
              ],
              "values": {
                "screensaver_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "the card's own screensaver is missing (use the HA Panel screensaver) ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "eigener Bildschirmschoner der Karte fehlt (HA-Panel-Schoner nutzen) ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "ambient_light_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "ambient light from cover colours is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Ambient-Licht nach Cover-Farbe fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "voice_assistant_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "voice assistant in the card is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Sprachassistent in der Karte fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "power_button_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "power button is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Ein/Aus-Taste fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "aux_button_2_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "extra button 2 is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Zusatztaste 2 fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "aux_button_3_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "extra button 3 is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Zusatztaste 3 fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "aux_button_4_enabled": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "extra button 4 is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Zusatztaste 4 fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "hotel_mode": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "hotel mode is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Hotelmodus fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "mobile_home_shortcut": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "home shortcut is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Home-Abkürzung fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "mobile_show_up_next": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "up-next preview is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "„Als Nächstes“-Vorschau fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "mobile_cover_flow": {
                  "allowed": [
                    false
                  ],
                  "partial": [
                    true
                  ],
                  "message": {
                    "en": "cover flow is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Cover Flow fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "night_mode": {
                  "allowed": [
                    "off"
                  ],
                  "partial": [
                    "on",
                    "auto"
                  ],
                  "message": {
                    "en": "night mode is missing ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "Nachtmodus fehlt ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                },
                "mobile_quick_actions": {
                  "items": [
                    "like",
                    "queue",
                    "timer",
                    "lyrics",
                    "queue_flow",
                    "radio",
                    "history",
                    "shuffle",
                    "repeat",
                    "players",
                    "group",
                    "transfer"
                  ],
                  "message": {
                    "en": "this quick action is missing natively (actions fan) ([wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow))",
                    "de": "diese Schnellaktion fehlt nativ (Aktionen-Fächer) ([Wiki](https://github.com/chochb/HA-Panel-Integration/wiki/HOMEii-Music-Flow.de))"
                  }
                }
              }
            }
        """

    override val specs = mapOf(
        "custom:homeii-music-flow" to HOMEII_SPEC.trimIndent(),
        "custom:homeii-music-mobile" to HOMEII_SPEC.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View = HomeiiView(p, card)

    /** Gewählter Player je Karte (card_id bzw. Konfiguration), bleibt beim Neuaufbau der Ansicht. */
    val selected = HashMap<String, String>()

    /** Für lrclib.net (Liedtexte, nur mit lrclib_lyrics_enabled). */
    val http by lazy { okhttp3.OkHttpClient() }
}

@SuppressLint("ViewConstructor")
private class HomeiiView(private val p: Panel, private val card: JSONObject) : FrameLayout(p.act) {
    private val ctx: Context = p.act
    private val key = card.optString("card_id").ifEmpty { card.toString().hashCode().toString() }
    private val RAD = ctx.dpf(28f)
    private val WHITE = Color.WHITE
    private val DIM = 0xB3FFFFFF.toInt()
    private val PAGE = 60
    private var accent: Int = C.PRIMARY

    // ---------------- Daten ----------------
    private var players: List<HomeiiFlow.Player> = emptyList()
    private var playerId: String? = HomeiiFlowCard.selected[key]
    private var queue: HomeiiFlow.Queue? = null
    private var engineOk: Boolean? = null
    private var subId = -1
    private val watches = ArrayList<Int>()
    private val unbinds = ArrayList<() -> Unit>()
    private var watched = emptySet<String>()
    private var lastPlayersLoad = 0L
    private var lastContent: String? = null

    val player: HomeiiFlow.Player? get() = players.firstOrNull { it.id == playerId } ?: players.firstOrNull()

    // ---------------- Ansichten ----------------
    private val bg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val scrim = View(ctx)
    private val main = FrameLayout(ctx)
    private val fan = FanView()
    private val screen = FrameLayout(ctx)
    private val msg = TextView(ctx).apply {
        setTextColor(WHITE); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f); gravity = Gravity.CENTER
        setPadding(ctx.dpi(32), 0, ctx.dpi(32), 0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val h = if (mode == MeasureSpec.EXACTLY && MeasureSpec.getSize(heightMeasureSpec) > ctx.dpi(200)) MeasureSpec.getSize(heightMeasureSpec)
        else minOf(ctx.dpi(HomeiiFlow.DEFAULT_HEIGHT_DP), (ctx.resources.displayMetrics.heightPixels * 0.9f).toInt())
        // Option `height` deckelt nur (280–1800 px wie im Original), vergrößert nie
        val cap = card.optInt("height", 0).takeIf { it > 0 }?.let { ctx.dpi(it.coerceIn(280, 1800)) } ?: h
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(h, cap), MeasureSpec.EXACTLY))
    }

    // =================================================================================================================
    // Engine
    // =================================================================================================================

    private fun req(cmd: String, data: JSONObject = JSONObject(), cb: ((Boolean, JSONObject?) -> Unit)? = null) {
        val c = p.client
        if (c == null) { cb?.invoke(false, null); return }
        data.put("type", "homeii_flow/$cmd")
        card.optString("card_id").takeIf { it.isNotEmpty() }?.let { data.put("card_id", it) }
        card.optString("homeii_engine_instance_id").takeIf { it.isNotEmpty() }?.let { data.put("instance_id", it) }
        card.optString("homeii_engine_profile_id").takeIf { it.isNotEmpty() }?.let { data.put("profile_id", it) }
        val id = c.request(data) { ok, r -> post { cb?.invoke(ok && r.optBoolean("success", true), r.optJSONObject("result")) } }
        if (id < 0) cb?.invoke(false, null)
    }

    private fun command(command: String, extra: JSONObject = JSONObject(), id: String? = playerId, after: (() -> Unit)? = null) {
        val pid = id ?: return
        req("player/command", extra.put("player", pid).put("command", command)) { _, _ -> after?.invoke() }
    }

    private fun loadPlayers(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastPlayersLoad < 4000) { postDelayed({ loadPlayers(true) }, 4000 - (now - lastPlayersLoad)); return }
        lastPlayersLoad = now
        req("players/get") { ok, r ->
            if (!ok || r == null) {
                if (engineOk == null || players.isEmpty()) { engineOk = false; render() }
                return@req
            }
            engineOk = true
            players = HomeiiFlow.ordered(HomeiiFlow.parsePlayers(r), card)
            if (playerId == null || players.none { it.id == playerId }) playerId = HomeiiFlow.pickDefault(players, card)
            watchPlayers()
            render()
            if (queue == null || screenKind == "queue") loadQueue()
            loadRadio()
        }
    }

    /**
     * Radio-Schnellwahl: mit shortcut_scope user/global (Engine ab 1.3.1, media_shortcuts) die gemeinsame Liste aus
     * homeii_flow/shortcuts/get – alle 20 s neu wie das Original; sonst bzw. ohne Engine-Unterstützung die Pins dieses Displays.
     */
    private fun loadRadio(force: Boolean = false) {
        val radioOn = card.optBoolean("radio_shortcuts_enabled", true)
        if (syncScope == null) { if (radioOn) showRadio(); return }
        val now = System.currentTimeMillis()
        if (!force && now - syncLoaded < 20_000) return
        syncLoaded = now
        // ab 3.3.6b3: wie das Original erst die Fähigkeit media_shortcuts aus get_context prüfen (einmal je Karte)
        if (shortcutsCap == null) {
            req("get_context", JSONObject().put("card_version", "hapanel").put("selected_player", playerId ?: "")) { ok, r ->
                shortcutsCap = ok && HomeiiFlow.hasCapability(r, "media_shortcuts")
                syncLoaded = 0L; loadRadio(true)
            }
            return
        }
        if (shortcutsCap == false) { useLocalPins(); if (radioOn) showRadio(); return }
        req("shortcuts/get", JSONObject().put("scope", syncScope)) { ok, r ->
            val arr = r?.optJSONArray("radio")
            if (ok && r != null && arr != null) {
                syncRev = r.optInt("revision", 0)
                radioPins = HomeiiFlow.pinsFromJson(arr.toString())
                pickPins = HomeiiFlow.picksFromJson(r.optJSONArray("picks")?.toString())
            } else useLocalPins()
            if (radioOn) showRadio()
        }
    }

    /** Ohne Engine-Unterstützung: Pins dieses Displays. */
    private fun useLocalPins() {
        syncRev = null
        radioPins = HomeiiFlow.pinsFromJson(radioPrefs.getString(key, null))
        pickPins = HomeiiFlow.picksFromJson(pickPrefs.getString(key, null))
    }

    /** Pins zeigen, ohne Pins die Radio-Favoriten aus Music Assistant (höchstens einmal pro Minute neu). */
    private fun showRadio() {
        if (radioPins.isNotEmpty()) { renderRadio(radioPins); return }
        val now = System.currentTimeMillis()
        if (now - radioLoaded < 60_000) return
        radioLoaded = now
        val d = JSONObject().put("media_type", "radio").put("favorite", true).put("limit", HomeiiFlow.RADIO_SHORTCUTS).put("offset", 0).put("compact", true)
        req("library/get", d) { ok, r ->
            if (!ok) { radioLoaded = 0L; return@req }
            renderRadio(HomeiiFlow.radioShortcuts(HomeiiFlow.parseLibrary(r)))
        }
    }

    private fun renderRadio(items: List<HomeiiFlow.MItem>) {
        radioRow.removeAllViews()
        items.forEachIndexed { i, m ->
            radioRow.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                setPadding(ctx.dpi(14), 0, ctx.dpi(16), 0); minimumWidth = ctx.dpi(92)
                background = ripple(0x1AFFFFFF, ctx.dpf(22f), 0x29FFFFFF)
                contentDescription = m.name
                addView(icon("mdi:radio", 18), LinearLayout.LayoutParams(-2, -2))
                addView(text(13f, 500).apply { text = m.name; maxWidth = ctx.dpi(150) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                setOnClickListener { playMedia(m, "play") }
                setOnLongClickListener { v -> PopupMenu(ctx, v).apply {
                    menu.add(HomeiiFlow.tr(if (radioPins.any { it.uri == m.uri }) "unpin_radio" else "pin_radio"))
                    setOnMenuItemClickListener { togglePin(m); true }
                }.show(); true }
            }, LinearLayout.LayoutParams(-2, -1, 1f).apply { if (i > 0) marginStart = ctx.dpi(8) })
        }
        val v = if (items.isEmpty()) GONE else VISIBLE
        if (radioScroll.visibility != v) { radioScroll.visibility = v; post { layoutMain(width, height) } }
    }

    /** Sender an-/abheften; ohne Pins zeigt die Reihe wieder die Radio-Favoriten aus Music Assistant. */
    private fun togglePin(m: HomeiiFlow.MItem) {
        val next = HomeiiFlow.togglePin(radioPins, m)
        if (next == null) { Toast.makeText(ctx, HomeiiFlow.tr("pins_full"), Toast.LENGTH_SHORT).show(); return }
        val rev = syncRev
        if (syncScope != null && rev != null) {
            val items = JSONArray(HomeiiFlow.pinsToJson(next.map { HomeiiFlow.MItem("", "", it.name, "", it.uri, "radio", null, false, 0.0, 0, 0) }))
            req("shortcuts/set", JSONObject().put("scope", syncScope).put("kind", "radio").put("revision", rev).put("items", items)) { ok, r ->
                val arr = r?.optJSONArray("radio")
                if (ok && r != null && arr != null) {
                    syncRev = r.optInt("revision", rev + 1); syncLoaded = System.currentTimeMillis()
                    radioPins = HomeiiFlow.pinsFromJson(arr.toString())
                    r.optJSONArray("picks")?.let { pickPins = HomeiiFlow.picksFromJson(it.toString()) }
                    radioLoaded = 0L
                    if (radioPins.isEmpty()) renderRadio(emptyList())
                    showRadio()
                } else {
                    Toast.makeText(ctx, HomeiiFlow.tr(if (syncScope == "global") "pin_failed_global" else "pin_failed"), Toast.LENGTH_LONG).show()
                    loadRadio(true)
                }
            }
            return
        }
        radioPins = next
        radioPrefs.edit().apply { if (next.isEmpty()) remove(key) else putString(key, HomeiiFlow.pinsToJson(next)) }.apply()
        radioLoaded = 0L
        if (next.isEmpty()) renderRadio(emptyList())
        showRadio()
    }

    /**
     * ab 3.3.6b3 (r11a/homeii-music-flow#115): Quick play anheften/lösen wie quick-picks.js – höchstens 5 Titel, Alben,
     * Künstler, Playlists oder Sender; mit shortcut_scope user/global in der Engine (kind „picks“, mit Revision), sonst auf diesem Display.
     */
    private fun togglePickItem(m: HomeiiFlow.MItem, done: (() -> Unit)? = null) {
        val adding = pickPins.none { it.uri == m.uri }
        val next = HomeiiFlow.togglePick(pickPins, m)
        if (next == null) { if (HomeiiFlow.canPick(m)) Toast.makeText(ctx, HomeiiFlow.tr("picks_full"), Toast.LENGTH_LONG).show(); return }
        val saved = {
            Toast.makeText(ctx, HomeiiFlow.tr(if (adding) "pick_pinned" else "pick_unpinned"), Toast.LENGTH_SHORT).show()
            done?.invoke(); Unit
        }
        val rev = syncRev
        if (syncScope != null && shortcutsCap == true) {
            if (rev == null) { Toast.makeText(ctx, HomeiiFlow.tr("pick_sync_failed"), Toast.LENGTH_LONG).show(); loadRadio(true); return }
            val items = JSONArray(HomeiiFlow.picksToJson(next))
            req("shortcuts/set", JSONObject().put("scope", syncScope).put("kind", "picks").put("revision", rev).put("items", items)) { ok, r ->
                val arr = r?.optJSONArray("picks")
                if (ok && r != null && arr != null) {
                    syncRev = r.optInt("revision", rev + 1); syncLoaded = System.currentTimeMillis()
                    pickPins = HomeiiFlow.picksFromJson(arr.toString())
                    r.optJSONArray("radio")?.let { radioPins = HomeiiFlow.pinsFromJson(it.toString()) }
                    saved()
                } else {
                    Toast.makeText(ctx, HomeiiFlow.tr(if (syncScope == "global") "pin_failed_global" else "pick_sync_failed"), Toast.LENGTH_LONG).show()
                    loadRadio(true)
                }
            }
            return
        }
        pickPins = next
        pickPrefs.edit().apply { if (next.isEmpty()) remove(key) else putString(key, HomeiiFlow.picksToJson(next)) }.apply()
        saved()
    }

    /** Bibliothek gedrückt halten: Fächer „Quick play“ über dem Knopf (Pins, angeheftete Sender, zuletzt Gespieltes). */
    private fun showQuickPlay(anchor: View) {
        closeQuickPlay()
        val overlay = FrameLayout(ctx).apply { isClickable = true; setOnClickListener { closeQuickPlay() } }
        quickOverlay = overlay
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(10), ctx.dpi(12))
            background = GradientDrawable().apply { setColor(0xF0202024.toInt()); cornerRadius = ctx.dpf(22f); setStroke(ctx.dpi(1), 0x29FFFFFF) }
            elevation = ctx.dpf(12f)
        }
        var editing = false
        var recent: List<HomeiiFlow.MItem> = emptyList()
        lateinit var render: () -> Unit
        render = {
            panel.removeAllViews()
            val items = HomeiiFlow.quickPicks(pickPins, if (card.optBoolean("radio_shortcuts_enabled", true)) radioPins else emptyList(), recent)
            if (editing && items.none { it.second }) editing = false
            panel.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(text(15f, 700).apply { text = HomeiiFlow.tr("quick_play") }, LinearLayout.LayoutParams(-2, -2))
                addView(text(13f, 400, DIM).apply { text = players.firstOrNull { it.id == playerId }?.name.orEmpty() },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
                if (items.any { it.second } && true)
                    addView(text(13f, 600, accent).apply {
                        text = HomeiiFlow.tr(if (editing) "pick_done" else "pick_edit"); setPadding(ctx.dpi(10), ctx.dpi(6), ctx.dpi(10), ctx.dpi(6))
                        background = ripple(0, ctx.dpf(14f)); setOnClickListener { editing = !editing; render() }
                    }, LinearLayout.LayoutParams(-2, -2))
                addView(roundButton("mdi:close", 36, 20, 0, DIM, "×") { closeQuickPlay() }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
            }, LinearLayout.LayoutParams(-1, -2))
            if (items.isEmpty()) {
                panel.addView(text(14f, 500, WHITE, lines = 2).apply {
                    text = HomeiiFlow.tr("pick_empty"); gravity = Gravity.CENTER; setPadding(ctx.dpi(12), ctx.dpi(14), ctx.dpi(12), ctx.dpi(14))
                    background = ripple(0x14FFFFFF, ctx.dpf(14f)); setOnClickListener { closeQuickPlay(); openScreen("library") }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) })
            } else {
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
                items.forEach { (m, pinned) ->
                    row.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(ctx.dpi(4), ctx.dpi(6), ctx.dpi(4), ctx.dpi(4)); background = ripple(0, ctx.dpf(14f))
                        contentDescription = m.name
                        alpha = if (editing && !pinned) 0.35f else 1f
                        val box = FrameLayout(ctx)
                        box.addView(icon(typeIcon(m.type), 30, 0x66FFFFFF), LayoutParams(-2, -2, Gravity.CENTER))
                        val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                        rounded(img, ctx.dpf(if (m.type == "artist") 32f else 12f))
                        box.addView(img, LayoutParams(-1, -1))
                        if (!m.image.isNullOrEmpty()) Images.load(m.image, img, ctx.dpi(64))
                        box.background = GradientDrawable().apply { setColor(0x1AFFFFFF); cornerRadius = ctx.dpf(if (m.type == "artist") 32f else 12f) }
                        if (pinned) box.addView(icon(if (editing) "mdi:close-circle" else "mdi:pin", 16, if (editing) WHITE else accent),
                            LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dpi(3), ctx.dpi(3), 0) })
                        addView(box, LinearLayout.LayoutParams(ctx.dpi(64), ctx.dpi(64)))
                        addView(text(12f, 500).apply { text = m.name; gravity = Gravity.CENTER; maxWidth = ctx.dpi(76); ellipsize = android.text.TextUtils.TruncateAt.END },
                            LinearLayout.LayoutParams(ctx.dpi(76), -2).apply { topMargin = ctx.dpi(4) })
                        setOnClickListener {
                            if (editing) { if (pinned) togglePickItem(m) { if (quickOverlay === overlay) render() } }
                            else { closeQuickPlay(); playMedia(m, "play") }
                        }
                    }, LinearLayout.LayoutParams(-2, -2))
                }
                panel.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) })
                panel.addView(text(12f, 400, DIM).apply {
                    text = if (editing) HomeiiFlow.tr("pick_remove_hint") else HomeiiFlow.tr("play_now"); gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) })
            }
        }
        render()
        val a = IntArray(2); val me = IntArray(2)
        anchor.getLocationInWindow(a); getLocationInWindow(me)
        val bottom = (height - (a[1] - me[1]) + ctx.dpi(6)).coerceIn(ctx.dpi(6), (height - ctx.dpi(60)).coerceAtLeast(ctx.dpi(6)))
        overlay.addView(panel, LayoutParams((width - ctx.dpi(16)).coerceAtMost(ctx.dpi(460)), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = bottom })
        addView(overlay, LayoutParams(-1, -1))
        // wie das Original auffüllen mit zuletzt Gespieltem
        if (pickPins.size + radioPins.size < HomeiiFlow.QUICK_PICKS)
            req("ma/command", JSONObject().put("command", "music/recently_played_items").put("args", JSONObject().put("limit", 10))) { ok, r ->
                if (!ok || quickOverlay !== overlay) return@req
                recent = HomeiiFlow.parseDetail(r, false); render()
            }
        if (syncScope != null) loadRadio(true)
    }

    private fun closeQuickPlay() {
        quickOverlay?.let { removeView(it) }; quickOverlay = null
    }

    private fun loadQueue() {
        val pid = playerId ?: return
        val full = screenKind == "queue" || screenKind == "queue_flow"
        req("queue/get", JSONObject().put("entity_id", pid).put("limit_before", if (full) 25 else 0).put("limit_after", if (full) 250 else 0)) { ok, r ->
            if (pid != playerId) return@req
            queue = if (ok) HomeiiFlow.parseQueue(r) else null
            renderMain()
            if (screenKind == "queue") renderQueue()
            if (screenKind == "queue_flow") renderQueueFlow()
            if (screenKind == "lyrics") loadLyrics()
        }
    }

    private fun subscribe() {
        val c = p.client ?: return
        if (subId >= 0) return
        val d = JSONObject().put("type", "homeii_flow/subscribe_music_assistant_events")
        card.optString("homeii_engine_instance_id").takeIf { it.isNotEmpty() }?.let { d.put("instance_id", it) }
        subId = c.subscribe(d, { ok, _ -> if (!ok) subId = -1 }) { ev ->
            val kind = ev.optJSONObject("event")?.optString("kind").orEmpty()
            if (kind == "queue" && (screenKind == "queue" || screenKind == "queue_flow")) refreshQueueSoon()
            if (kind != "connection") loadPlayersSoon()
        }
    }

    private val playersRunnable = Runnable { loadPlayers() }
    private fun loadPlayersSoon() { removeCallbacks(playersRunnable); postDelayed(playersRunnable, 700) }
    private val queueRunnable = Runnable { loadQueue() }
    private fun refreshQueueSoon() { removeCallbacks(queueRunnable); postDelayed(queueRunnable, 500) }

    /** HA-Zustände der Player abonnieren (Position, Lautstärke, Titel laufend). */
    private fun watchPlayers() {
        val ids = players.map { it.id }.toSet()
        if (ids == watched) return
        clearWatches()
        watched = ids
        val c = p.client ?: return
        for (id in ids) {
            val t = c.watch(id) { post { onLive() } }
            if (t >= 0) watches += t
            p.bind(id, unbinds) { if (isAttachedToWindow) onLive(id) }
        }
    }

    private fun clearWatches() {
        val c = p.client
        watches.forEach { c?.unsubscribe(it) }
        watches.clear(); unbinds.forEach { it() }; unbinds.clear(); watched = emptySet()
    }

    private var liveSig: String? = null

    private fun onLive(id: String? = null) {
        if (id != null && id != playerId && screenKind != "players") return
        val s = p.state(playerId ?: return)
        val a = s?.attrs
        val content = a?.optString("media_content_id").orEmpty() + "|" + a?.optString("media_title")
        if (content != lastContent) { lastContent = content; loadQueue(); if (lastContent != null) loadPlayersSoon() }
        val sig = "${s?.state}|${a?.toString()}"
        if (screenKind == "players" && id != null) renderPlayersSoon()
        if (sig == liveSig) return
        liveSig = sig
        renderMain()
    }

    // =================================================================================================================
    // Live-Werte (HA-Zustand vor Engine-Momentaufnahme)
    // =================================================================================================================

    private class Live(
        val state: String, val title: String, val artist: String, val album: String, val art: String?, val duration: Double,
        val pos: Double, val posAt: Long, val volume: Double, val muted: Boolean, val shuffle: Boolean, val repeat: String,
    )

    private fun live(pl: HomeiiFlow.Player?): Live? {
        pl ?: return null
        val s = p.state(pl.id)
        val a = s?.attrs
        fun str(k: String, d: String) = a?.optString(k)?.takeIf { it.isNotEmpty() && !a.isNull(k) && it != "null" } ?: d
        val title = str("media_title", pl.title)
        val pic = if (title == pl.title && pl.art != null) pl.art else str("entity_picture_local", "").ifEmpty { str("entity_picture", "") }.ifEmpty { pl.art }
        val at = WeatherMoreInfo.parseIso(str("media_position_updated_at", ""))?.time ?: 0L
        return Live(
            state = s?.state ?: pl.state, title = title, artist = str("media_artist", pl.artist), album = str("media_album_name", pl.album),
            art = pic, duration = a?.optDouble("media_duration", pl.duration)?.takeIf { !it.isNaN() } ?: pl.duration,
            pos = a?.optDouble("media_position", 0.0)?.takeIf { !it.isNaN() } ?: 0.0, posAt = at,
            volume = a?.optDouble("volume_level", pl.volume)?.takeIf { !it.isNaN() } ?: pl.volume,
            muted = a?.optBoolean("is_volume_muted", pl.muted) ?: pl.muted,
            shuffle = queue?.shuffle ?: a?.optBoolean("shuffle") ?: false,
            repeat = queue?.repeat ?: str("repeat", "off"),
        )
    }

    // =================================================================================================================
    // Farben
    // =================================================================================================================

    private var artFor: String? = "-"

    private fun updateArt(url: String?) {
        if (url == artFor) return
        artFor = url
        if (url == null) { bg.setImageDrawable(null); setAccent(C.PRIMARY); mainArt.setImageDrawable(null); return }
        Images.load(url, mainArt, ctx.dpi(480))
        val probe = ImageView(ctx)
        Images.load(url, probe, ctx.dpi(96)) { ok ->
            val bmp = (probe.drawable as? BitmapDrawable)?.bitmap
            post {
                if (artFor != url) return@post
                if (ok && bmp != null) { bg.setImageBitmap(blurred(bmp)); setAccent(dominant(bmp) ?: C.PRIMARY) }
            }
        }
    }

    /** Starke Unschärfe: auf 12 px verkleinern, beim Vergrößern gefiltert (weiche Farbflächen wie backdrop blur 60px). */
    private fun blurred(b: Bitmap): Bitmap = try {
        val s1 = Bitmap.createScaledBitmap(b, 24, 24, true)
        val s2 = Bitmap.createScaledBitmap(s1, 12, 12, true)
        if (s1 !== b) s1.recycle()
        Bitmap.createScaledBitmap(s2, 96, 96, true).also { if (it !== s2) s2.recycle() }
    } catch (e: Exception) { b }

    /** Leuchtende Hauptfarbe (gewichtet nach Sättigung × Helligkeit), für Fortschritt, Lautstärke, Hervorhebung. */
    private fun dominant(b: Bitmap): Int? = try {
        val s = Bitmap.createScaledBitmap(b, 32, 32, true)
        val px = IntArray(32 * 32); s.getPixels(px, 0, 32, 0, 0, 32, 32)
        if (s !== b) s.recycle()
        var r = 0.0; var g = 0.0; var bl = 0.0; var w = 0.0
        val hsv = FloatArray(3)
        for (c in px) {
            Color.colorToHSV(c, hsv)
            val wt = (hsv[1] * hsv[2]).toDouble().let { it * it }
            r += Color.red(c) * wt; g += Color.green(c) * wt; bl += Color.blue(c) * wt; w += wt
        }
        if (w < 1.0) null else {
            val c = Color.rgb((r / w).toInt(), (g / w).toInt(), (bl / w).toInt())
            Color.colorToHSV(c, hsv)
            hsv[1] = maxOf(hsv[1], 0.45f); hsv[2] = maxOf(hsv[2], 0.78f)
            Color.HSVToColor(hsv)
        }
    } catch (e: Exception) { null }

    private fun setAccent(c: Int) {
        if (c == accent) return
        accent = c
        scrim.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(HaUi.alpha(over(Color.BLACK, c, 0.35f), 0.25f), HaUi.alpha(Color.BLACK, 0.45f), HaUi.alpha(Color.BLACK, 0.72f)))
        paintMain()
        fan.invalidate()
    }

    // =================================================================================================================
    // Bausteine
    // =================================================================================================================

    fun ripple(fill: Int, radius: Float, stroke: Int = 0): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(fill); cornerRadius = radius; if (stroke != 0) setStroke(ctx.dpi(1), stroke) }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radius }
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, mask)
    }

    fun text(size: Float, weight: Int, color: Int = WHITE, lines: Int = 1): TextView = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size); typeface = Theme.typeface(weight); setTextColor(color); includeFontPadding = false
        maxLines = lines; ellipsize = TextUtils.TruncateAt.END
    }

    fun icon(name: String, sizeDp: Int, color: Int = WHITE): IconView = IconView(ctx, sizeDp, false).apply { set(name, color, false) }

    /** Runder Knopf mit Symbol. */
    fun roundButton(icon: String, sizeDp: Int, iconDp: Int, fill: Int, fg: Int, desc: String, onClick: () -> Unit): FrameLayout =
        FrameLayout(ctx).apply {
            background = ripple(fill, ctx.dpf(sizeDp / 2f))
            contentDescription = desc
            addView(icon(icon, iconDp, fg), LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { onClick() }
        }

    fun glass(radius: Float, a: Float = 0.10f): GradientDrawable = GradientDrawable().apply {
        setColor(HaUi.alpha(Color.WHITE, a)); cornerRadius = radius; setStroke(ctx.dpi(1), HaUi.alpha(Color.WHITE, 0.16f))
    }

    /** Wiederverwendete Views vor dem erneuten Einhängen vom alten Elternteil lösen. */
    private fun <V : View> V.detached(): V = apply { (parent as? ViewGroup)?.removeView(this) }

    fun rounded(v: View, radius: Float) {
        v.clipToOutline = true
        v.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, radius) } }
    }

    /** Listen in der Karte behalten die senkrechte Geste, solange sie in diese Richtung scrollen können (3.2.1b6). */
    private class TouchGuard {
        var lastY = 0f
        fun on(v: View, e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastY = e.rawY; v.parent?.requestDisallowInterceptTouchEvent(v.canScrollVertically(1) || v.canScrollVertically(-1)) }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - lastY; lastY = e.rawY
                    if (dy != 0f) v.parent?.requestDisallowInterceptTouchEvent(v.canScrollVertically(if (dy < 0) 1 else -1))
                }
            }
        }
    }

    fun innerScroll(): ScrollView = object : ScrollView(ctx) {
        val g = TouchGuard()
        override fun dispatchTouchEvent(e: MotionEvent): Boolean { g.on(this, e); return super.dispatchTouchEvent(e) }
    }.apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }

    fun innerList(): ListView = object : ListView(ctx) {
        val g = TouchGuard()
        override fun dispatchTouchEvent(e: MotionEvent): Boolean { g.on(this, e); return super.dispatchTouchEvent(e) }
    }.apply { divider = null; selector = GradientDrawable().apply { setColor(Color.TRANSPARENT) }; isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }

    // =================================================================================================================
    // Hauptansicht (immersive)
    // =================================================================================================================

    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
    private val artBox = FrameLayout(ctx)
    private val mainArt = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val artIcon = icon("mdi:music", 72, 0x66FFFFFF)
    private val badge = text(11f, 700).apply {
        setPadding(ctx.dpi(9), ctx.dpi(4), ctx.dpi(9), ctx.dpi(4))
        background = GradientDrawable().apply { setColor(0xB3141414.toInt()); cornerRadius = ctx.dpf(12f); setStroke(ctx.dpi(1), 0x33FFFFFF) }
    }
    private val titleView = text(26f, 500).apply { gravity = Gravity.CENTER }
    private val subView = text(14f, 400, DIM).apply { gravity = Gravity.CENTER }
    private val progress = HSlider(ctx, thin = true) { f -> seek(f) }
    private val posView = text(12f, 400, DIM)
    private val durView = text(12f, 400, DIM)
    private val playIcon = icon("mdi:play", 36, 0xFF141414.toInt())
    private val prevBtn = roundButton("mdi:skip-previous-outline", 64, 34, 0, WHITE, "Previous") { command("previous") }
    private val nextBtn = roundButton("mdi:skip-next-outline", 64, 34, 0, WHITE, "Next") { command("next") }
    private val playBtn = FrameLayout(ctx).apply {
        background = ripple(WHITE, ctx.dpf(38f))
        addView(playIcon, LayoutParams(-2, -2, Gravity.CENTER))
        setOnClickListener { val l = live(player); command(if (l?.state == "playing") "pause" else "play") }
    }
    private val volPct = text(15f, 500)
    private val volume = HSlider(ctx, thin = false, onChange = { f -> volPct.text = "${(f * 100).roundToInt()}%" }) { f -> command("volume", JSONObject().put("volume_level", (f * 100).roundToInt() / 100.0)) }
    private val muteIcon = icon("mdi:volume-high", 22)
    private val muteBtn = FrameLayout(ctx).apply {
        addView(muteIcon, LayoutParams(-2, -2, Gravity.CENTER))
        setOnClickListener { val l = live(player) ?: return@setOnClickListener; command(if (l.muted) "unmute" else "mute") }
        contentDescription = HomeiiFlow.tr("mute")
    }
    private val volStep = card.optInt("mobile_volume_step_percent", 5).coerceIn(1, 25)
    private val volMinus = roundButton("mdi:minus", 36, 20, 0, WHITE, "-") { stepVolume(-volStep) }
    private val volPlus = roundButton("mdi:plus", 36, 20, 0, WHITE, "+") { stepVolume(volStep) }
    private val volPill = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dpi(18), 0, ctx.dpi(10), 0)
    }
    private val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val divider = View(ctx).apply { setBackgroundColor(0x26FFFFFF) }
    // ab 3.3.4b6: Radio-Schnellwahl (radio_shortcuts_enabled, Standard an) – das Original liest angeheftete Sender aus dem
    // Browser-Speicher, nativ kommen bis zu 5 Radio-Favoriten aus Music Assistant
    private val radioRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val radioScroll = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false; isFillViewport = true; visibility = GONE
        addView(radioRow, LayoutParams(-2, -1))
    }
    private var radioLoaded = 0L
    private val radioPrefs = ctx.getSharedPreferences("homeii_radio_shortcuts", Context.MODE_PRIVATE)
    private var radioPins: List<HomeiiFlow.MItem> = HomeiiFlow.pinsFromJson(radioPrefs.getString(key, null))
    // ab 3.3.4b9: shortcut_scope user/global = Liste in der Engine (Card 6.3.1 / Engine 1.3.1); null = nur dieses Display
    private val syncScope: String? = card.optString("shortcut_scope").takeIf { it == "user" || it == "global" }
    private var syncRev: Int? = null
    private var syncLoaded = 0L
    // ab 3.3.6b3: Quick play (homeii_quick_picks je card_id), Engine-Fähigkeit media_shortcuts (null = noch nicht gefragt)
    private val pickPrefs = ctx.getSharedPreferences("homeii_quick_picks", Context.MODE_PRIVATE)
    private var pickPins: List<HomeiiFlow.MItem> = HomeiiFlow.picksFromJson(pickPrefs.getString(key, null))
    private var shortcutsCap: Boolean? = null
    private var quickOverlay: FrameLayout? = null
    private val radioTick = object : Runnable {
        override fun run() { loadRadio(); postDelayed(this, 20_000) }
    }
    private val chipName = text(13f, 500)
    private val chip = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
        background = ripple(Color.TRANSPARENT, ctx.dpf(22f))
        addView(icon("mdi:speaker", 26), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(8) })
        addView(chipName, LinearLayout.LayoutParams(-2, -2))
        contentDescription = HomeiiFlow.tr("choose_player")
        setOnClickListener { openFan("players") }
    }
    private val actionsBtn = FrameLayout(ctx).apply {
        background = ripple(Color.TRANSPARENT, ctx.dpf(28f))
        addView(icon("mdi:orbit-variant", 28), LayoutParams(-2, -2, Gravity.CENTER))
        contentDescription = HomeiiFlow.tr("actions")
        setOnClickListener { openFan("actions") }
    }

    private var posBase = 0.0; private var posAt = 0L; private var duration = 0.0; private var playing = false
    private val ticker = object : Runnable { override fun run() { tick(); if (playing && isAttachedToWindow) postDelayed(this, 1000) } }

    private fun buildMain() {
        main.addView(column, LayoutParams(-1, -1))
        artBox.background = GradientDrawable().apply { setColor(0x1AFFFFFF); cornerRadius = ctx.dpf(22f); setStroke(ctx.dpi(1), 0x33FFFFFF) }
        rounded(artBox, ctx.dpf(22f))
        artBox.addView(artIcon, LayoutParams(-2, -2, Gravity.CENTER))
        artBox.addView(mainArt, LayoutParams(-1, -1))
        artBox.addView(badge, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(ctx.dpi(8), ctx.dpi(8), 0, 0) })
        column.addView(artBox, LinearLayout.LayoutParams(ctx.dpi(300), ctx.dpi(300)))
        column.addView(titleView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(16) })
        column.addView(subView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
        column.addView(progress, LinearLayout.LayoutParams(-1, ctx.dpi(32)).apply { topMargin = ctx.dpi(18) })
        column.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(posView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(durView, LinearLayout.LayoutParams(-2, -2))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(2) })
        column.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(prevBtn, LinearLayout.LayoutParams(ctx.dpi(64), ctx.dpi(64)))
            addView(playBtn, LinearLayout.LayoutParams(ctx.dpi(76), ctx.dpi(76)).apply { marginStart = ctx.dpi(52); marginEnd = ctx.dpi(52) })
            addView(nextBtn, LinearLayout.LayoutParams(ctx.dpi(64), ctx.dpi(64)))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(14) })
        volPill.addView(volPct, LinearLayout.LayoutParams(ctx.dpi(44), -2))
        // ab 3.3.4b5: volume_wheel (Standard an) – Antippen der Prozentzahl öffnet das Lautstärkerad
        if (card.optBoolean("volume_wheel", true)) volPct.apply {
            background = ripple(Color.TRANSPARENT, ctx.dpf(14f)); gravity = Gravity.CENTER; minHeight = ctx.dpi(40)
            contentDescription = HomeiiFlow.tr("volume"); setOnClickListener { openWheel() }
        }
        if (card.optBoolean("mobile_volume_step_buttons", false)) volPill.addView(volMinus, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        volPill.addView(volume, LinearLayout.LayoutParams(0, ctx.dpi(40), 1f).apply { marginStart = ctx.dpi(6); marginEnd = ctx.dpi(6) })
        if (card.optBoolean("mobile_volume_step_buttons", false)) volPill.addView(volPlus, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        volPill.addView(muteBtn, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
        column.addView(volPill, LinearLayout.LayoutParams(-1, ctx.dpi(66)).apply { topMargin = ctx.dpi(12) })
        column.addView(divider, LinearLayout.LayoutParams(-1, ctx.dpi(1)).apply { topMargin = ctx.dpi(12) })
        bar.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(roundButton("mdi:music-box-multiple-outline", 48, 26, 0, WHITE, HomeiiFlow.tr("library")) { openScreen("library") }.apply {
                setOnLongClickListener { v -> showQuickPlay(v); true }
            }, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)))
            addView(roundButton("mdi:magnify", 48, 26, 0, WHITE, HomeiiFlow.tr("search")) { openScreen("search") }, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)).apply { marginStart = ctx.dpi(6) })
        }, LinearLayout.LayoutParams(0, -1, 1f))
        bar.addView(actionsBtn, LinearLayout.LayoutParams(ctx.dpi(76), ctx.dpi(56)))
        bar.addView(FrameLayout(ctx).apply { addView(chip, LayoutParams(-2, ctx.dpi(44), Gravity.CENTER)) }, LinearLayout.LayoutParams(0, -1, 1f))
        column.addView(radioScroll, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(8) })
        column.addView(bar, LinearLayout.LayoutParams(-1, ctx.dpi(60)))
    }

    /** Spalte höchstens 620 dp breit, Cover füllt die übrige Höhe (wie das Original im immersive-Layout). */
    private fun layoutMain(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val colW = minOf(w - ctx.dpi(48), ctx.dpi(620))
        val side = (w - colW) / 2
        column.setPadding(side, ctx.dpi(14), side, ctx.dpi(4))
        val fixed = ctx.dpi(14 + 16 + 30 + 8 + 18 + 18 + 32 + 16 + 14 + 76 + 12 + 66 + 12 + 1 + 60 + 6 + (if (radioScroll.visibility == VISIBLE) 52 else 0))
        // ab 3.3.2b4: im Hochformat darf das Cover bis zur Spaltenbreite wachsen (vorher 62 %), Rest mittig verteilt
        val s = (h - fixed).coerceIn(ctx.dpi(96), minOf(colW, ctx.dpi(520)))
        (artBox.layoutParams as LinearLayout.LayoutParams).apply { width = s; height = s }
        artBox.layoutParams = artBox.layoutParams
        val compact = h < ctx.dpi(470)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (compact) 20f else 26f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { layoutMain(w, h); fan.requestLayout(); fan.invalidate() }
    }

    private fun paintMain() {
        val btnFill = HaUi.alpha(over(Color.BLACK, accent, 0.45f), 0.35f)
        prevBtn.background = ripple(btnFill, ctx.dpf(32f))
        nextBtn.background = ripple(btnFill, ctx.dpf(32f))
        muteBtn.background = ripple(btnFill, ctx.dpf(22f))
        volMinus.background = ripple(btnFill, ctx.dpf(18f)); volPlus.background = ripple(btnFill, ctx.dpf(18f))
        volPill.background = glass(ctx.dpf(24f), 0.07f)
        progress.fill = accent; progress.track = 0x4DFFFFFF; progress.invalidate()
        volume.fill = accent; volume.track = 0x33FFFFFF; volume.invalidate()
    }

    private fun renderMain() {
        val pl = player
        val l = live(pl)
        msg.visibility = if (engineOk == false || (engineOk == true && players.isEmpty()) || engineOk == null) VISIBLE else GONE
        msg.text = when { engineOk == false -> HomeiiFlow.tr("no_engine"); engineOk == null -> HomeiiFlow.tr("loading"); else -> HomeiiFlow.tr("no_players") }
        main.visibility = if (msg.visibility == VISIBLE || screenKind != null) INVISIBLE else VISIBLE
        if (pl == null || l == null) return
        val active = l.state == "playing" || l.state == "paused" || l.state == "buffering"
        titleView.text = if (active || l.title.isNotEmpty()) l.title.ifEmpty { pl.name } else HomeiiFlow.tr("nothing")
        subView.text = listOf(l.artist, l.album).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "–" }
        updateArt(if (active || l.title.isNotEmpty()) l.art else null)
        artIcon.visibility = if (artFor == null) VISIBLE else GONE
        val src = queue?.current?.let { null } ?: pl.sourceName
        badge.text = src ?: providerLabel()
        badge.visibility = if (card.optBoolean("show_source_badge", true) && badge.text.isNotEmpty() && active) VISIBLE else GONE
        playing = l.state == "playing"
        playIcon.set(if (playing) "mdi:pause" else "mdi:play", 0xFF141414.toInt(), false)
        posBase = l.pos; posAt = if (l.posAt > 0) l.posAt else System.currentTimeMillis(); duration = l.duration
        progress.isEnabled = duration > 0
        tick()
        removeCallbacks(ticker); if (playing) postDelayed(ticker, 1000)
        if (!volume.dragging) {
            volume.set(l.volume.toFloat())
            volPct.text = "${(l.volume * 100).roundToInt()}%"
        }
        muteIcon.set(if (l.muted) "mdi:volume-off" else if (l.volume < 0.34) "mdi:volume-low" else if (l.volume < 0.67) "mdi:volume-medium" else "mdi:volume-high", WHITE, false)
        chipName.text = pl.name
        chipName.maxWidth = ctx.dpi(150)
        if (fan.visibility == VISIBLE) fan.invalidateItems()
    }

    private fun providerLabel(): String {
        val q = queue?.current ?: return ""
        val prov = q.uri.substringBefore("://", "")
        return when {
            prov.isEmpty() || prov == "library" -> ""
            prov.startsWith("apple_music") -> "Apple Music"
            prov.startsWith("spotify") -> "Spotify"
            prov.startsWith("tidal") -> "Tidal"
            prov.startsWith("deezer") -> "Deezer"
            prov.startsWith("ytmusic") -> "YouTube Music"
            prov.startsWith("radiobrowser") -> "Radio Browser"
            else -> prov.substringBefore("--").replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        val pos = HomeiiFlow.position(posBase, posAt, playing, now, duration)
        posView.text = HomeiiFlow.time(pos)
        durView.text = if (duration > 0) HomeiiFlow.time(duration) else ""
        progress.set(if (duration > 0) (pos / duration).toFloat() else 0f)
    }

    private fun seek(f: Float) {
        if (duration <= 0) return
        posBase = f * duration; posAt = System.currentTimeMillis(); tick()
        command("seek", JSONObject().put("seek_position", (f * duration).roundToInt()))
    }

    private fun stepVolume(d: Int) {
        val l = live(player) ?: return
        val v = ((l.volume * 100).roundToInt() + d).coerceIn(0, 100)
        volume.set(v / 100f); volPct.text = "$v%"
        command("volume", JSONObject().put("volume_level", v / 100.0))
    }

    private fun toggleLike() {
        val cur = queue?.current ?: return
        if (cur.uri.isEmpty()) return
        val fav = !cur.favorite
        req("favorites/set", JSONObject().put("favorite", fav).put("uri", cur.uri)) { ok, _ -> if (ok) loadQueue() }
        queue = queue?.let { q -> HomeiiFlow.Queue(q.queueId, q.items, q.currentIndex,
            HomeiiFlow.QItem(cur.id, cur.title, cur.artist, cur.album, cur.image, cur.uri, cur.duration, fav), q.shuffle, q.repeat, q.total) }
        fan.invalidateItems()
    }

    private fun select(id: String) {
        if (id == playerId) return
        playerId = id
        HomeiiFlowCard.selected[key] = id
        queue = null; liveSig = null; lastContent = null
        render()
        loadQueue()
    }

    // =================================================================================================================
    // Fächer (immersive-fan): Aktionen bzw. Player auf einem Halbkreis, Mitte hervorgehoben, Pfeile/Wischen drehen
    // =================================================================================================================

    private class FanItem(val icon: String, val label: String, val art: String?, val active: Boolean, val onClick: () -> Unit)

    private var fanKind = "actions"
    private var fanCenter = 0

    private fun fanItems(): List<FanItem> {
        val l = live(player)
        return if (fanKind == "players") players.map { pl ->
            FanItem(if (pl.type == "group" || pl.groupMembers.size > 1) "mdi:speaker-multiple" else "mdi:speaker", pl.name,
                live(pl)?.takeIf { it.state == "playing" || it.state == "paused" }?.art, pl.playing) { select(pl.id); closeFan() }
        } else HomeiiFlow.actions(card).map { a ->
            when (a) {
                "shuffle" -> FanItem(if (l?.shuffle == true) "mdi:shuffle-variant" else "mdi:shuffle-disabled",
                    HomeiiFlow.tr(if (l?.shuffle == true) "shuffle" else "shuffle_off"), null, l?.shuffle == true) {
                    command("shuffle", JSONObject().put("shuffle", l?.shuffle != true)) { loadQueue() }
                }
                "repeat" -> { val r = l?.repeat ?: "off"
                    FanItem(HomeiiFlow.repeatIcon(r), HomeiiFlow.tr("repeat_$r"), null, r != "off") {
                        command("repeat", JSONObject().put("repeat", HomeiiFlow.nextRepeat(r))) { loadQueue() }
                    } }
                "like" -> { val f = queue?.current?.favorite == true
                    FanItem(if (f) "mdi:heart" else "mdi:heart-outline", HomeiiFlow.tr("like"), null, f) { toggleLike() } }
                "queue" -> FanItem("mdi:playlist-play", HomeiiFlow.tr("queue"), null, false) { closeFan(); openScreen("queue") }
                "players" -> FanItem("mdi:speaker-multiple", HomeiiFlow.tr("players"), null, false) { closeFan(); openScreen("players") }
                "group" -> FanItem("mdi:link-variant", HomeiiFlow.tr("group"), null, (player?.groupMembers?.size ?: 0) > 1) { closeFan(); openScreen("players") }
                "timer" -> FanItem(if (sleep?.enabled == true) "mdi:timer-sand" else "mdi:timer-outline", HomeiiFlow.tr("timer"), null, sleep?.enabled == true) { closeFan(); openScreen("timer") }
                "lyrics" -> FanItem("mdi:script-text-outline", HomeiiFlow.tr("lyrics"), null, false) { closeFan(); openScreen("lyrics") }
                "queue_flow" -> FanItem("mdi:view-carousel-outline", HomeiiFlow.tr("queue_flow"), null, false) { closeFan(); openScreen("queue_flow") }
                "radio" -> FanItem("mdi:radio-tower", HomeiiFlow.tr("track_radio"), null, false) { closeFan(); trackRadio() }
                "history" -> FanItem("mdi:history", HomeiiFlow.tr("history"), null, false) { closeFan(); openScreen("history") }
                else -> FanItem("mdi:swap-horizontal", HomeiiFlow.tr("transfer"), null, false) { closeFan(); openScreen("players") }
            }
        }
    }

    private fun openFan(kind: String) {
        if (fan.visibility == VISIBLE && fanKind == kind) { closeFan(); return }
        fanKind = kind
        fanCenter = if (kind == "players") players.indexOfFirst { it.id == playerId }.coerceAtLeast(0) else minOf(2, HomeiiFlow.actions(card).size - 1)
        if (kind == "actions" && "timer" in HomeiiFlow.actions(card)) loadSleep()
        fan.visibility = VISIBLE
        fan.invalidateItems()
    }

    private fun closeFan() { fan.visibility = GONE }

    private inner class FanView : FrameLayout(ctx) {
        val labels = card.optBoolean("action_menu_labels", true)
        val slots = ArrayList<FrameLayout>()
        val status = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val statusTitle = text(13f, 500).apply { gravity = Gravity.CENTER }
        val statusSub = text(11f, 400, DIM).apply { gravity = Gravity.CENTER }
        val allBtn = text(12f, 500).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0) }
        val pt = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        var downX = 0f; var moved = false

        init {
            setWillNotDraw(false)
            visibility = GONE
            isClickable = true
            for (i in 0 until 5) { val s = FrameLayout(ctx); slots += s; addView(s, LayoutParams(ctx.dpi(78), ctx.dpi(92))) }
            status.background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = ctx.dpf(28f); setStroke(ctx.dpi(1), 0x40FFFFFF) }
            status.addView(roundButton("mdi:chevron-left", 44, 22, 0, WHITE, "<") { rotate(-1) }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(48)))
            status.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(statusTitle, LinearLayout.LayoutParams(-1, -2))
                addView(statusSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(3) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            status.addView(allBtn, LinearLayout.LayoutParams(-2, ctx.dpi(48)))
            status.addView(roundButton("mdi:chevron-right", 44, 22, 0, WHITE, ">") { rotate(1) }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(48)))
            addView(status, LayoutParams(-1, ctx.dpi(56)))
            allBtn.setOnClickListener { closeFan(); openScreen(if (fanKind == "players") "players" else "queue") }
            allBtn.background = ripple(Color.TRANSPARENT, ctx.dpf(20f))
        }

        fun rotate(d: Int) {
            val n = fanItems().size
            if (n == 0) return
            fanCenter = ((fanCenter + d) % n + n) % n
            invalidateItems()
        }

        /** Breite wie das Original (max. 560 dp), Höhe halbe Breite + Statusleiste; unten bündig über der Leiste. */
        fun fanW() = minOf(this@HomeiiView.width - ctx.dpi(24), ctx.dpi(560))
        fun fanH() = (fanW() * 0.52f).toInt() + ctx.dpi(16)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = fanW().coerceAtLeast(ctx.dpi(200)); val h = fanH()
            for (s in slots) s.measure(MeasureSpec.makeMeasureSpec(ctx.dpi(78), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ctx.dpi(92), MeasureSpec.EXACTLY))
            status.measure(MeasureSpec.makeMeasureSpec(w - ctx.dpi(56), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ctx.dpi(56), MeasureSpec.EXACTLY))
            setMeasuredDimension(w, h)
        }

        // Lagen der 5 Plätze wie im Original (x relativ zur Breite, y relativ zur Höhe, Mittelpunkte)
        private val XS = floatArrayOf(-0.355f, -0.205f, 0f, 0.205f, 0.355f)
        private val YS = floatArrayOf(0.47f, 0.32f, 0.255f, 0.32f, 0.47f)

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; val h = b - t
            val n = fanItems().size
            val idx = HomeiiFlow.window(n, fanCenter, 5)
            val offset = (5 - idx.size) / 2
            slots.forEachIndexed { i, s ->
                val k = i - offset
                if (k < 0 || k >= idx.size) { s.layout(0, 0, 0, 0); return@forEachIndexed }
                val pos = if (idx.size == 5) i else (2 - idx.size / 2 + k)
                val sw = s.measuredWidth; val sh = s.measuredHeight
                // schmale Karten: äußere Plätze bleiben ganz im Fächer
                val cx = (w / 2f + XS[pos] * w).coerceIn(sw / 2f + ctx.dpf(4f), w - sw / 2f - ctx.dpf(4f)); val cy = YS[pos] * h
                s.layout((cx - sw / 2).toInt(), (cy - sh / 2).toInt(), (cx + sw / 2).toInt(), (cy + sh / 2).toInt())
            }
            val sw = status.measuredWidth; val sh = status.measuredHeight
            status.layout((w - sw) / 2, h - sh - ctx.dpi(6), (w + sw) / 2, h - ctx.dpi(6))
        }

        fun invalidateItems() {
            val items = fanItems()
            val idx = HomeiiFlow.window(items.size, fanCenter, 5)
            val offset = (5 - idx.size) / 2
            slots.forEachIndexed { i, s ->
                s.removeAllViews()
                val k = i - offset
                if (k < 0 || k >= idx.size) { s.visibility = GONE; return@forEachIndexed }
                s.visibility = VISIBLE
                val itemIndex = idx[k]
                val it = items[itemIndex]
                val center = itemIndex == fanCenter
                val color = if (it.active) accent else WHITE
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
                if (fanKind == "players" && it.art != null) {
                    val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    rounded(img, ctx.dpf(26f))
                    img.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33FFFFFF) }
                    Images.load(it.art, img, ctx.dpi(52))
                    col.addView(img, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)))
                } else col.addView(icon(it.icon, if (center) 30 else 28, color), LinearLayout.LayoutParams(-2, -2))
                if (labels) col.addView(text(12f, 500, color).apply { this.text = it.label; gravity = Gravity.CENTER; maxWidth = ctx.dpi(86) },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
                s.addView(col, LayoutParams(-1, -1))
                s.background = ripple(if (center) 0x1FFFFFFF else Color.TRANSPARENT, ctx.dpf(16f))
                s.contentDescription = it.label
                s.setOnClickListener { _ -> it.onClick() }
            }
            val cur = items.getOrNull(fanCenter)
            statusTitle.text = if (fanKind == "players") "${HomeiiFlow.tr("players")} · ${cur?.label.orEmpty()}" else cur?.label.orEmpty()
            statusSub.text = if (items.isEmpty()) "" else "${fanCenter + 1} / ${items.size}"
            allBtn.text = HomeiiFlow.tr(if (fanKind == "players") "all_players" else "queue")
            requestLayout(); invalidate()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val r = w / 2f
            path.reset()
            path.moveTo(0f, h - ctx.dpf(24f))
            path.lineTo(0f, r.coerceAtMost(h))
            path.arcTo(RectF(0f, 0f, w, 2 * r), 180f, 180f)
            path.lineTo(w, h - ctx.dpf(24f))
            path.quadTo(w, h, w - ctx.dpf(24f), h)
            path.lineTo(ctx.dpf(24f), h)
            path.quadTo(0f, h, 0f, h - ctx.dpf(24f))
            path.close()
            // Deckkraft zurücksetzen: die Linienfarbe (0x14FFFFFF) vom letzten Zeichnen bliebe sonst als Alpha 8 % am
            // Verlauf hängen – der Fächer war nur beim ersten Zeichnen deckend (3.3.2b5)
            pt.style = Paint.Style.FILL; pt.color = Color.BLACK
            // deckend: das Original legt rgba(19,22,28,.91) über backdrop-filter blur – ohne Unschärfe schimmerten
            // Lautstärke und Tasten bei 90 % Deckkraft scharf durch; Fallback des Originals ohne blur ist #202226
            pt.shader = LinearGradient(0f, 0f, 0f, h, over(0xFF202226.toInt(), accent, 0.10f), 0xFF13161C.toInt(), Shader.TileMode.CLAMP)
            c.drawPath(path, pt)
            pt.shader = null
            pt.style = Paint.Style.STROKE; pt.strokeWidth = ctx.dpf(1f); pt.color = 0x33FFFFFF
            c.drawPath(path, pt)
            // innerer Bogen
            pt.color = 0x14FFFFFF
            val inset = w * 0.13f
            c.drawArc(RectF(inset, inset * 0.6f, w - inset, 2 * r - inset), 180f, 180f, false, pt)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; moved = false }
                MotionEvent.ACTION_MOVE -> if (abs(e.x - downX) > ctx.dpf(24f)) { moved = true; parent?.requestDisallowInterceptTouchEvent(true); return true }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val step = ctx.dpf(56f)
                    val d = e.x - downX
                    if (abs(d) > step) { rotate(if (d < 0) 1 else -1); downX = e.x; moved = true }
                }
            }
            return true
        }
    }

    /** Antippen außerhalb des Fächers schließt ihn. */
    private val fanShade = View(ctx).apply { visibility = GONE; setOnClickListener { closeFan() } }

    // =================================================================================================================
    // Seiten (Warteschlange, Player): Glasfläche mit Kopf, Inhalt und Leiste
    // =================================================================================================================

    private var screenKind: String? = null
    private val screenPanel = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val screenTitle = text(22f, 700)
    private val screenIcon = icon("mdi:playlist-play", 24)
    private val screenBody = FrameLayout(ctx)
    private val screenPlay = icon("mdi:play", 30)
    private val screenChipName = text(12f, 500).apply { gravity = Gravity.CENTER }

    private fun buildScreen() {
        screen.visibility = GONE
        screen.isClickable = true
        screen.addView(screenPanel, LayoutParams(-1, -1).apply { setMargins(ctx.dpi(20), ctx.dpi(18), ctx.dpi(20), ctx.dpi(18)) })
        screenPanel.background = GradientDrawable().apply { setColor(0x8C101010.toInt()); cornerRadius = ctx.dpf(26f); setStroke(ctx.dpi(1), 0x26FFFFFF) }
        rounded(screenPanel, ctx.dpf(26f))
        screenPanel.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(screenIcon, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(10) })
            addView(screenTitle, LinearLayout.LayoutParams(-2, -2))
        }, LinearLayout.LayoutParams(-1, ctx.dpi(60)))
        screenPanel.addView(View(ctx).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(-1, ctx.dpi(1)))
        screenPanel.addView(screenBody, LinearLayout.LayoutParams(-1, 0, 1f))
        val sbar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(0xF2161819.toInt()); cornerRadius = ctx.dpf(24f) }
        }
        fun slot(v: View) = FrameLayout(ctx).apply { addView(v, LayoutParams(-2, -2, Gravity.CENTER)) }
        sbar.addView(slot(roundButton("mdi:chevron-left", 48, 28, 0, WHITE, HomeiiFlow.tr("back")) { closeScreen() }), LinearLayout.LayoutParams(0, -1, 1f))
        sbar.addView(slot(roundButton("mdi:orbit-variant", 48, 26, 0, WHITE, HomeiiFlow.tr("actions")) { closeScreen(); openFan("actions") }), LinearLayout.LayoutParams(0, -1, 1f))
        sbar.addView(slot(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = ripple(Color.TRANSPARENT, ctx.dpf(16f)); setPadding(ctx.dpi(10), ctx.dpi(2), ctx.dpi(10), ctx.dpi(2))
            addView(icon("mdi:speaker", 24), LinearLayout.LayoutParams(-2, -2))
            addView(screenChipName, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(3) })
            setOnClickListener { closeScreen(); openFan("players") }
        }), LinearLayout.LayoutParams(0, -1, 1f))
        sbar.addView(slot(FrameLayout(ctx).apply {
            background = ripple(Color.TRANSPARENT, ctx.dpf(24f))
            addView(screenPlay, LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { val l = live(player); command(if (l?.state == "playing") "pause" else "play") }
        }.also { it.layoutParams = ViewGroup.LayoutParams(ctx.dpi(48), ctx.dpi(48)) }), LinearLayout.LayoutParams(0, -1, 1f))
        screenPanel.addView(sbar, LinearLayout.LayoutParams(-1, ctx.dpi(66)))
    }

    private fun openScreen(kind: String) {
        screenKind = kind
        screen.visibility = VISIBLE
        main.visibility = INVISIBLE
        val (ic, ti) = when (kind) {
            "queue" -> "mdi:playlist-play" to "queue"
            "library" -> "mdi:music-box-multiple-outline" to "library"
            "search" -> "mdi:magnify" to "search"
            "timer" -> "mdi:timer-outline" to "timer"
            "lyrics" -> "mdi:script-text-outline" to "lyrics"
            "queue_flow" -> "mdi:view-carousel-outline" to "queue_flow"
            "history" -> "mdi:history" to "history"
            else -> "mdi:speaker" to "players"
        }
        screenIcon.set(ic, accent, false)
        screenTitle.text = HomeiiFlow.tr(ti)
        screenBody.removeAllViews()
        when (kind) {
            "queue" -> { buildQueue(); renderQueue(); loadQueue() }
            "players" -> { renderPlayers(); loadPlayers(true) }
            "library", "search" -> buildMedia(kind == "search")
            "history" -> buildMedia(search = false, history = true)
            "timer" -> { buildTimer(); loadSleep() }
            "lyrics" -> buildLyrics()
            "queue_flow" -> { buildQueueFlow(); renderQueueFlow(); loadQueue() }
        }
        renderScreenBar()
    }

    private fun closeScreen() {
        hideKeyboard()
        removeCallbacks(lyricsTick)
        screenKind = null
        screen.visibility = GONE
        screenBody.removeAllViews()
        main.visibility = VISIBLE
        renderMain()
    }

    private fun renderScreenBar() {
        val l = live(player)
        screenPlay.set(if (l?.state == "playing") "mdi:pause" else "mdi:play", WHITE, false)
        screenChipName.text = player?.name.orEmpty()
    }

    // ---------------- Warteschlange ----------------

    private val qCount = text(13f, 700)
    private val qList by lazy { innerList() }
    private val qEmpty = text(15f, 500).apply {
        gravity = Gravity.CENTER; setPadding(ctx.dpi(18), ctx.dpi(12), ctx.dpi(18), ctx.dpi(12))
        background = GradientDrawable().apply { setColor(0x26000000); cornerRadius = ctx.dpf(24f); setStroke(ctx.dpi(1), 0x26FFFFFF) }
    }
    private var qItems: List<HomeiiFlow.QItem> = emptyList()
    private val qAdapter = object : BaseAdapter() {
        override fun getCount() = qItems.size
        override fun getItem(i: Int) = qItems[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, convert: View?, parent: ViewGroup?): View = queueRow(i, convert as? LinearLayout)
    }

    private fun buildQueue() {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val tools = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(10), ctx.dpi(16), ctx.dpi(6)) }
        tools.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = glass(ctx.dpf(12f), 0.08f)
            addView(icon("mdi:playlist-play", 18), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) })
            addView(qCount.detached(), LinearLayout.LayoutParams(-2, -2))
        }, LinearLayout.LayoutParams(-2, ctx.dpi(40)))
        tools.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        tools.addView(roundButton("mdi:playlist-remove", 42, 22, 0x1AFFFFFF, WHITE, HomeiiFlow.tr("clear_queue")) {
            command("clear") { qItems = emptyList(); renderQueue(); loadQueue() }
        }.apply { background = ripple(0x1AFFFFFF, ctx.dpf(12f), 0x26FFFFFF) }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(42)))
        box.addView(tools, LinearLayout.LayoutParams(-1, -2))
        val listBox = FrameLayout(ctx)
        qList.adapter = qAdapter
        listBox.addView(qList.detached(), LayoutParams(-1, -1).apply { setMargins(ctx.dpi(10), 0, ctx.dpi(10), ctx.dpi(8)) })
        listBox.addView(qEmpty.detached(), LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = ctx.dpi(16) })
        box.addView(listBox, LinearLayout.LayoutParams(-1, 0, 1f))
        screenBody.addView(box, LayoutParams(-1, -1))
    }

    private fun renderQueue() {
        val q = queue
        qItems = q?.items.orEmpty()
        qCount.setTextColor(accent)
        qCount.text = (q?.total ?: 0).toString()
        qEmpty.text = HomeiiFlow.tr("queue_empty")
        qEmpty.visibility = if (qItems.isEmpty()) VISIBLE else GONE
        qAdapter.notifyDataSetChanged()
        val cur = q?.items?.indexOfFirst { it.id == q.current?.id } ?: -1
        if (cur > 1 && qList.firstVisiblePosition == 0) qList.setSelection(cur - 1)
    }

    private fun queueRow(i: Int, old: LinearLayout?): View {
        val it = qItems[i]
        val q = queue
        val current = it.id == q?.current?.id
        val r = old ?: LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(4), ctx.dpi(6))
            layoutParams = android.widget.AbsListView.LayoutParams(-1, ctx.dpi(64))
        }
        r.removeAllViews()
        r.background = ripple(if (current) HaUi.alpha(accent, 0.18f) else Color.TRANSPARENT, ctx.dpf(14f))
        val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0x1AFFFFFF) }
        rounded(img, ctx.dpf(8f))
        if (it.image != null) Images.load(it.image, img, ctx.dpi(48))
        r.addView(img, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        r.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(15f, if (current) 700 else 500, if (current) accent else WHITE).apply { this.text = it.title }, LinearLayout.LayoutParams(-1, -2))
            addView(text(13f, 400, DIM).apply { this.text = listOf(it.artist, it.album).filter { s -> s.isNotEmpty() }.joinToString(" · ") }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12); marginEnd = ctx.dpi(8) })
        if (it.duration > 0) r.addView(text(12f, 400, DIM).apply { this.text = HomeiiFlow.time(it.duration) }, LinearLayout.LayoutParams(-2, -2))
        val more = roundButton("mdi:dots-vertical", 40, 22, 0, DIM, "…") {}
        more.setOnClickListener { v -> queueMenu(v, it) }
        r.addView(more, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        r.setOnClickListener { _ -> playIndex(it) }
        r.setOnLongClickListener { v -> queueMenu(v, it); true }
        return r
    }

    private fun playIndex(it: HomeiiFlow.QItem) {
        val qid = queue?.queueId?.takeIf { s -> s.isNotEmpty() } ?: return
        req("ma/command", JSONObject().put("command", "player_queues/play_index").put("args", JSONObject().put("queue_id", qid).put("index", it.id))) { _, _ -> refreshQueueSoon() }
    }

    private fun queueAction(it: HomeiiFlow.QItem, action: String) {
        val pid = playerId ?: return
        val d = JSONObject().put("player", pid).put("action", action).put("queue_item_id", it.id)
        queue?.queueId?.takeIf { s -> s.isNotEmpty() }?.let { d.put("queue_id", it) }
        req("queue/action", d) { _, _ -> refreshQueueSoon() }
    }

    private fun queueMenu(anchor: View, it: HomeiiFlow.QItem) {
        val m = PopupMenu(ctx, anchor)
        val opts = listOf("play" to "play_now", "next" to "play_next", "up" to "move_up", "down" to "move_down", "remove" to "remove")
        opts.forEachIndexed { i, (_, k) -> m.menu.add(0, i, i, HomeiiFlow.tr(k)) }
        m.setOnMenuItemClickListener { mi ->
            when (val a = opts[mi.itemId].first) { "play" -> playIndex(it); else -> queueAction(it, a) }
            true
        }
        m.show()
    }

    // ---------------- Schlaf-Timer (ab 3.3.4b5) ----------------

    private var sleep: HomeiiFlow.Sleep? = null
    private var sleepError = false
    private val timerBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
    private val timerStatus = text(30f, 600).apply { gravity = Gravity.CENTER }
    private val timerTick = object : Runnable {
        override fun run() { if (screenKind == "timer") { renderTimerStatus(); postDelayed(this, 1000) } }
    }

    /** Music-Assistant-Schlaf-Timer des gewählten Players lesen (timers/get mit player). */
    private fun loadSleep() {
        val pid = playerId ?: return
        req("timers/get", JSONObject().put("player", pid)) { ok, r ->
            if (pid != playerId) return@req
            sleep = if (ok) HomeiiFlow.parseSleep(r, pid) else null
            if (screenKind == "timer") renderTimer()
            if (fan.visibility == VISIBLE) fan.invalidateItems()
        }
    }

    private fun setSleep(mode: String, seconds: Int? = null) {
        val pid = playerId ?: return
        val d = JSONObject().put("player", pid).put("scope", "music_assistant").put("mode", mode).put("action", "stop")
        if (seconds != null) d.put("seconds", seconds)
        req("timers/set", d) { ok, _ -> sleepError = !ok; loadSleep() }
    }

    private fun cancelSleep() {
        val pid = playerId ?: return
        req("timers/delete", JSONObject().put("player", pid).put("scope", "music_assistant")) { ok, _ -> sleepError = !ok; loadSleep() }
    }

    private fun buildTimer() {
        sleepError = false
        val sc = innerScroll()
        sc.addView(timerBox.detached(), LayoutParams(-1, -2))
        screenBody.addView(sc, LayoutParams(-1, -1))
        renderTimer()
    }

    private fun renderTimer() {
        timerBox.removeAllViews()
        val pad = ctx.dpi(16)
        timerBox.setPadding(pad, ctx.dpi(18), pad, pad)
        timerBox.addView(timerStatus.detached(), LinearLayout.LayoutParams(-1, -2))
        renderTimerStatus()
        fun pill(label: String, on: Boolean, click: () -> Unit) = text(16f, 600, if (on) 0xFF141414.toInt() else WHITE).apply {
            text = label; gravity = Gravity.CENTER
            background = ripple(if (on) accent else 0x1AFFFFFF, ctx.dpf(24f), if (on) 0 else 0x26FFFFFF)
            setOnClickListener { click() }
        }
        val grid = android.widget.GridLayout(ctx).apply { columnCount = 3 }
        val cellW = ctx.dpi(118)
        val s = sleep
        for (m in HomeiiFlow.TIMER_MINUTES) grid.addView(pill(HomeiiFlow.tr("min").format(m), false) { setSleep("duration", m * 60) },
            android.widget.GridLayout.LayoutParams().apply { width = cellW; height = ctx.dpi(52); setMargins(ctx.dpi(5), ctx.dpi(5), ctx.dpi(5), ctx.dpi(5)) })
        grid.addView(pill(HomeiiFlow.tr("timer_end"), s?.enabled == true && s.mode == "end_of_item") { setSleep("end_of_item") },
            android.widget.GridLayout.LayoutParams().apply { width = cellW; height = ctx.dpi(52); setMargins(ctx.dpi(5), ctx.dpi(5), ctx.dpi(5), ctx.dpi(5)) })
        timerBox.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(18) })
        if (s?.enabled == true) timerBox.addView(pill(HomeiiFlow.tr("timer_off"), false) { cancelSleep() }.apply { setTextColor(0xFFFF8A80.toInt()) },
            LinearLayout.LayoutParams(ctx.dpi(220), ctx.dpi(52)).apply { topMargin = ctx.dpi(14) })
        removeCallbacks(timerTick); if (s?.enabled == true && s.endsAt != null) postDelayed(timerTick, 1000)
    }

    private fun renderTimerStatus() {
        val s = sleep
        timerStatus.setTextColor(if (s?.enabled == true) accent else DIM)
        timerStatus.text = when {
            sleepError -> HomeiiFlow.tr("unavailable")
            s?.enabled != true -> HomeiiFlow.tr("timer_none")
            s.endsAt != null -> HomeiiFlow.tr("timer_left").format(HomeiiFlow.left(s.endsAt - System.currentTimeMillis()))
            else -> HomeiiFlow.tr("timer_end")
        }
    }

    // ---------------- Track-Radio (ab 3.3.4b5) ----------------

    /** Radio zum laufenden Titel (Music Assistant radio_mode) wie die Schnellaktion „radio“ des Originals. */
    private fun trackRadio() {
        val cur = queue?.current ?: return
        if (cur.uri.isEmpty()) return
        playMedia(HomeiiFlow.MItem(cur.id, "", cur.title, cur.artist, cur.uri, "track", cur.image, cur.favorite, cur.duration, 0, 0), "play", radio = true)
    }

    // ---------------- Liedtexte (ab 3.3.4b5) ----------------

    private var lyricsKey: String? = null
    private var lyrics: HomeiiFlow.Lyrics? = null
    private var lyricsLoading = false
    private var lyricLine = -2
    private val lyricsCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val lyricsScroll by lazy { innerScroll() }
    private val lyricsTick = object : Runnable {
        override fun run() { if (screenKind == "lyrics") { highlightLyric(); postDelayed(this, 400) } }
    }

    private fun buildLyrics() {
        lyricsScroll.removeAllViews()
        lyricsScroll.addView(lyricsCol.detached(), LayoutParams(-1, -2))
        lyricsScroll.isVerticalScrollBarEnabled = false
        screenBody.addView(lyricsScroll.detached(), LayoutParams(-1, -1))
        lyricLine = -2
        renderLyrics()
        loadLyrics()
    }

    /** Quelle wie das Original: MA-Metadaten des Titels, dann metadata/get_track_lyrics, dann lrclib.net (lrclib_lyrics_enabled). */
    private fun loadLyrics() {
        val l = live(player)
        val cur = queue?.current
        val title = cur?.title?.ifEmpty { null } ?: l?.title.orEmpty()
        val artist = cur?.artist?.ifEmpty { null } ?: l?.artist.orEmpty()
        val key = "${cur?.uri}|$title|$artist"
        if (key == lyricsKey) return
        lyricsKey = key; lyrics = null; lyricsLoading = true; lyricLine = -2
        renderLyrics()
        fun done(ly: HomeiiFlow.Lyrics?) {
            if (lyricsKey != key) return
            if (ly != null) { lyrics = ly; lyricsLoading = false; renderLyrics(); return }
            if (card.optBoolean("lrclib_lyrics_enabled", false) && title.isNotEmpty()) lrclib(title, artist, cur?.album ?: l?.album.orEmpty(), cur?.duration ?: l?.duration ?: 0.0) { r ->
                if (lyricsKey != key) return@lrclib
                lyrics = r; lyricsLoading = false; renderLyrics()
            } else { lyricsLoading = false; renderLyrics() }
        }
        val uri = cur?.uri.orEmpty()
        if (uri.isEmpty()) { done(null); return }
        val args = JSONObject().put("uri", uri).put("allow_update_metadata", false)
        req("ma/command", JSONObject().put("command", "music/item_by_uri").put("args", args)) { ok, r ->
            val item = r?.optJSONObject("data")
            HomeiiFlow.lyricsFromItem(item)?.let { done(it); return@req }
            if (!ok || item == null || item.optString("media_type") != "track") { done(null); return@req }
            req("ma/command", JSONObject().put("command", "metadata/get_track_lyrics").put("args", JSONObject().put("track", item))) { _, r2 ->
                done(HomeiiFlow.lyricsFromMa(r2))
            }
        }
    }

    private fun lrclib(title: String, artist: String, album: String, duration: Double, cb: (HomeiiFlow.Lyrics?) -> Unit) {
        val q = HomeiiFlow.lrclibQuery(title, artist, album, duration)
        Thread {
            fun get(url: String): String? = try {
                val rq = okhttp3.Request.Builder().url(url).header("User-Agent", "HA-Panel (https://github.com/chochb/HA-Panel)").build()
                HomeiiFlowCard.http.newCall(rq).execute().use { if (it.isSuccessful) it.body.string() else null }
            } catch (e: Exception) { null }
            val r = try {
                HomeiiFlow.lyricsFromLrclib(get("https://lrclib.net/api/get?$q"))
                    ?: HomeiiFlow.lyricsFromLrclib(get("https://lrclib.net/api/search?" + HomeiiFlow.lrclibQuery(title, artist, "", 0.0)))
            } catch (e: Exception) { null }
            post { cb(r) }
        }.start()
    }

    private fun renderLyrics() {
        lyricsCol.removeAllViews()
        val pad = ctx.dpi(22)
        lyricsCol.setPadding(pad, ctx.dpi(18), pad, ctx.dpi(18))
        val ly = lyrics
        if (ly == null) {
            lyricsCol.addView(text(16f, 500, DIM).apply {
                gravity = Gravity.CENTER; text = HomeiiFlow.tr(if (lyricsLoading) "loading" else "no_lyrics")
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(24) })
            removeCallbacks(lyricsTick)
            return
        }
        // Radio/Streams ohne Dauer: die Position läuft seit Senderstart, Zeitmarken passen nicht → Text ohne Mitlaufen
        if (ly.synced && duration > 0) {
            // Platz oben/unten, damit erste und letzte Zeile in die Mitte scrollen können
            lyricsCol.addView(View(ctx), LinearLayout.LayoutParams(-1, ctx.dpi(120)))
            for ((_, t) in ly.lines) lyricsCol.addView(text(22f, 600, 0x66FFFFFF, lines = 4).apply {
                text = t.ifEmpty { "♪" }; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(7), 0, ctx.dpi(7))
            }, LinearLayout.LayoutParams(-1, -2))
            lyricsCol.addView(View(ctx), LinearLayout.LayoutParams(-1, ctx.dpi(160)))
            lyricLine = -2
            removeCallbacks(lyricsTick); post(lyricsTick)
        } else {
            lyricsCol.addView(text(18f, 500, WHITE, lines = 2000).apply {
                text = ly.plain.ifBlank { ly.lines.joinToString("\n") { it.second } }; gravity = Gravity.CENTER; setLineSpacing(ctx.dpf(6f), 1f)
            }, LinearLayout.LayoutParams(-1, -2))
            removeCallbacks(lyricsTick)
        }
    }

    /** Aktuelle Zeile hervorheben und mittig halten (synchroner Text). */
    private fun highlightLyric() {
        val ly = lyrics?.takeIf { it.synced && duration > 0 } ?: return
        val pos = HomeiiFlow.position(posBase, posAt, playing, System.currentTimeMillis(), duration)
        val i = HomeiiFlow.lyricIndex(ly.lines, pos)
        if (i == lyricLine) return
        val old = lyricLine
        lyricLine = i
        (lyricsCol.getChildAt(old + 1) as? TextView)?.let { it.setTextColor(0x66FFFFFF); it.scaleX = 1f; it.scaleY = 1f }
        val v = lyricsCol.getChildAt(i + 1) as? TextView ?: return
        v.setTextColor(WHITE)
        v.pivotX = v.width / 2f; v.scaleX = 1.06f; v.scaleY = 1.06f
        lyricsScroll.smoothScrollTo(0, (v.top + v.height / 2 - lyricsScroll.height / 2).coerceAtLeast(0))
    }

    // ---------------- Queue Flow (ab 3.3.4b5) ----------------

    private val flowRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val flowScroll by lazy {
        object : android.widget.HorizontalScrollView(ctx) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean { parent?.requestDisallowInterceptTouchEvent(true); return super.dispatchTouchEvent(e) }
        }.apply { isHorizontalScrollBarEnabled = false; isFillViewport = true }
    }
    private val flowTitle = text(20f, 700).apply { gravity = Gravity.CENTER }
    private val flowSub = text(14f, 400, DIM).apply { gravity = Gravity.CENTER }
    private var flowSig: String? = null

    /** Cover der Warteschlange nebeneinander (aktueller Titel mittig, größer); Antippen springt direkt dorthin (6.3.0). */
    private fun buildQueueFlow() {
        flowSig = null
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        flowScroll.removeAllViews()
        flowScroll.addView(flowRow.detached(), LayoutParams(-2, -1))
        box.addView(flowScroll.detached(), LinearLayout.LayoutParams(-1, ctx.dpi(236)))
        box.addView(flowTitle.detached(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(12); marginStart = ctx.dpi(20); marginEnd = ctx.dpi(20) })
        box.addView(flowSub.detached(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6); marginStart = ctx.dpi(20); marginEnd = ctx.dpi(20) })
        screenBody.addView(box, LayoutParams(-1, -1))
    }

    private fun renderQueueFlow() {
        val q = queue
        val items = q?.items.orEmpty()
        val curId = q?.current?.id
        flowTitle.text = q?.current?.title ?: HomeiiFlow.tr("queue_empty")
        flowSub.text = q?.current?.let { listOf(it.artist, it.album).filter { s -> s.isNotEmpty() }.joinToString(" · ") }.orEmpty()
        val sig = items.joinToString("|") { it.id } + "#" + curId
        if (sig == flowSig) return
        flowSig = sig
        flowRow.removeAllViews()
        val side = ((width - ctx.dpi(40)) / 2 - ctx.dpi(90)).coerceAtLeast(ctx.dpi(16))
        flowRow.setPadding(side, 0, side, 0)
        var curView: View? = null
        items.forEach { it ->
            val current = it.id == curId
            val sz = ctx.dpi(if (current) 180 else 136)
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val box = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { setColor(0x1AFFFFFF); cornerRadius = ctx.dpf(16f); if (current) setStroke(ctx.dpi(2), accent) }
            }
            rounded(box, ctx.dpf(16f))
            box.addView(icon("mdi:music", 40, 0x66FFFFFF), LayoutParams(-2, -2, Gravity.CENTER))
            val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            box.addView(img, LayoutParams(-1, -1))
            if (it.image != null) Images.load(it.image, img, sz)
            if (!current) box.alpha = 0.72f
            col.addView(box, LinearLayout.LayoutParams(sz, sz))
            col.addView(text(12f, if (current) 700 else 500, if (current) accent else DIM).apply {
                text = it.title; gravity = Gravity.CENTER; maxWidth = sz
            }, LinearLayout.LayoutParams(sz, -2).apply { topMargin = ctx.dpi(6) })
            col.setOnClickListener { _ -> if (!current) playIndex(it) }
            col.contentDescription = it.title
            flowRow.addView(col, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
            if (current) curView = col
        }
        curView?.let { v -> flowScroll.post { flowScroll.smoothScrollTo((v.left + v.width / 2 - flowScroll.width / 2).coerceAtLeast(0), 0) } }
    }

    // ---------------- Lautstärkerad (volume_wheel, ab 3.3.4b5) ----------------

    private var wheel: VolumeWheel? = null

    /** Antippen der Prozentzahl öffnet das Rad wie im Original (Drehen setzt die Lautstärke, Mitte zeigt %, Stumm/Schließen). */
    private fun openWheel() {
        val l = live(player) ?: return
        val w = wheel ?: VolumeWheel().also { wheel = it; it.outlineProvider = null; it.elevation = ctx.dpf(15f); addView(it, LayoutParams(-1, -1)) }
        w.show(l.volume.toFloat(), l.muted)
    }

    private inner class VolumeWheel : FrameLayout(ctx) {
        val dial = Dial()
        val pct = text(40f, 600).apply { gravity = Gravity.CENTER }
        val label = text(13f, 500, DIM).apply { gravity = Gravity.CENTER; text = HomeiiFlow.tr("volume") }
        val muteI = icon("mdi:volume-high", 24)
        var muted = false

        init {
            setBackgroundColor(0xB3000000.toInt())
            isClickable = true
            setOnClickListener { hide() }
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true }
            val dialBox = FrameLayout(ctx)
            dialBox.addView(dial, LayoutParams(-1, -1))
            dialBox.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(pct, LinearLayout.LayoutParams(-2, -2)); addView(label, LinearLayout.LayoutParams(-2, -2))
            }, LayoutParams(-2, -2, Gravity.CENTER))
            box.addView(dialBox, LinearLayout.LayoutParams(ctx.dpi(260), ctx.dpi(260)))
            box.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                addView(FrameLayout(ctx).apply {
                    background = ripple(0x26FFFFFF, ctx.dpf(26f)); addView(muteI, LayoutParams(-2, -2, Gravity.CENTER))
                    contentDescription = HomeiiFlow.tr("mute")
                    setOnClickListener { muted = !muted; paintMute(); command(if (muted) "mute" else "unmute") }
                }, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)))
                addView(roundButton("mdi:close", 52, 24, 0x26FFFFFF, WHITE, HomeiiFlow.tr("close")) { hide() },
                    LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)).apply { marginStart = ctx.dpi(28) })
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(12) })
            addView(box, LayoutParams(-2, -2, Gravity.CENTER))
        }

        fun show(v: Float, m: Boolean) { dial.value = v; muted = m; paintPct(v); paintMute(); dial.invalidate(); visibility = VISIBLE }
        fun hide() { visibility = GONE; renderMain() }
        fun paintPct(v: Float) { pct.text = "${(v * 100).roundToInt()}%" }
        fun paintMute() = muteI.set(if (muted) "mdi:volume-off" else "mdi:volume-high", if (muted) accent else WHITE, false)

        /** Ring mit 270°-Bogen (unten offen), Füllung in Akzentfarbe, Griff am Ende; Ziehen dreht, Loslassen setzt. */
        inner class Dial : View(ctx) {
            var value = 0f
            private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
            private var lastSent = 0L
            override fun onDraw(c: Canvas) {
                val sw = ctx.dpf(16f)
                val r = minOf(width, height) / 2f - sw
                val cx = width / 2f; val cy = height / 2f
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                pt.style = Paint.Style.FILL; pt.color = 0xFF1B1D22.toInt(); c.drawCircle(cx, cy, r + sw / 2, pt)
                pt.style = Paint.Style.STROKE; pt.strokeWidth = sw; pt.strokeCap = Paint.Cap.ROUND
                pt.color = 0x26FFFFFF; c.drawArc(oval, 135f, 270f, false, pt)
                pt.color = accent; if (value > 0f) c.drawArc(oval, 135f, 270f * value, false, pt)
                val a = Math.toRadians(135.0 + 270.0 * value)
                pt.style = Paint.Style.FILL; pt.color = WHITE
                c.drawCircle(cx + r * kotlin.math.cos(a).toFloat(), cy + r * kotlin.math.sin(a).toFloat(), sw * 0.85f, pt)
            }

            private fun valueAt(x: Float, y: Float): Float {
                var deg = Math.toDegrees(kotlin.math.atan2((y - height / 2f).toDouble(), (x - width / 2f).toDouble())) - 135.0
                while (deg < 0) deg += 360.0
                // Lücke unten: zur näheren Seite einrasten
                if (deg > 270.0) return if (deg > 315.0) 0f else 1f
                return (deg / 270.0).toFloat()
            }

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        val v = valueAt(e.x, e.y)
                        // kein Sprung über die Lücke von 0 auf 100 % beim Ziehen
                        if (e.actionMasked == MotionEvent.ACTION_MOVE && abs(v - value) > 0.5f) return true
                        value = v; paintPct(v); invalidate()
                        val now = System.currentTimeMillis()
                        if (now - lastSent > 350) { lastSent = now; send() }
                    }
                    MotionEvent.ACTION_UP -> send()
                }
                return true
            }

            private fun send() = command("volume", JSONObject().put("volume_level", (value * 100).roundToInt() / 100.0))
        }
    }

    // ---------------- Bibliothek und Suche (Welle 2) ----------------

    /** Zeile der Medienliste: Überschrift (Suchgruppe / Detailkopf) oder Eintrag. */
    private class MRow(val header: String? = null, val item: HomeiiFlow.MItem? = null, val container: HomeiiFlow.MItem? = null)

    private var mSearch = false
    private var mHistory = false
    private val libTabs = HomeiiFlow.libTabs(card)
    private var mTab = libTabs.first.first()
    private var mFav = false
    private var mQuery = ""
    private var mRows: List<MRow> = emptyList()
    private var mOffset = 0
    private var mMore = false
    private var mLoading = false
    private var mSeq = 0
    /** Drill-down: Stapel geöffneter Einträge (Künstler → Album). */
    private val mStack = ArrayList<HomeiiFlow.MItem>()
    private val mList by lazy { innerList() }
    private val mEmpty = text(15f, 500).apply {
        gravity = Gravity.CENTER; setPadding(ctx.dpi(18), ctx.dpi(12), ctx.dpi(18), ctx.dpi(12))
        background = GradientDrawable().apply { setColor(0x26000000); cornerRadius = ctx.dpf(24f); setStroke(ctx.dpi(1), 0x26FFFFFF) }
    }
    private val mTop = FrameLayout(ctx)
    private val mAdapter = object : BaseAdapter() {
        override fun getCount() = mRows.size
        override fun getItem(i: Int) = mRows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (mRows[i].header != null) 0 else 1
        override fun getView(i: Int, convert: View?, parent: ViewGroup?): View = mediaRow(mRows[i], convert)
    }
    private var searchField: android.widget.EditText? = null
    private val searchRun = Runnable { runSearch() }

    private fun buildMedia(search: Boolean, history: Boolean = false) {
        mSearch = search
        mHistory = history
        mStack.clear(); mRows = emptyList()
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        box.addView(mTop.detached(), LinearLayout.LayoutParams(-1, -2))
        val listBox = FrameLayout(ctx)
        mList.adapter = mAdapter
        mList.setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: android.widget.AbsListView?, s: Int) {}
            override fun onScroll(v: android.widget.AbsListView?, first: Int, visible: Int, total: Int) {
                if (!mSearch && !mHistory && mStack.isEmpty() && mMore && !mLoading && total > 0 && first + visible >= total - 6) loadLibrary(false)
            }
        })
        listBox.addView(mList.detached(), LayoutParams(-1, -1).apply { setMargins(ctx.dpi(10), 0, ctx.dpi(10), ctx.dpi(8)) })
        listBox.addView(mEmpty.detached(), LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = ctx.dpi(16) })
        box.addView(listBox, LinearLayout.LayoutParams(-1, 0, 1f))
        screenBody.addView(box, LayoutParams(-1, -1))
        renderMediaTop()
        if (search) { renderMedia(); searchField?.let { f -> f.requestFocus(); showKeyboard(f) } } else reloadMediaRoot()
    }

    /** Kopf: Reiter + Favoriten (Bibliothek), Suchfeld (Suche) oder Zurück-Zeile (Drill-down). */
    private fun renderMediaTop() {
        mTop.removeAllViews()
        val pad = ctx.dpi(14)
        val open = mStack.lastOrNull()
        if (open != null) {
            mTop.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(pad, ctx.dpi(10), pad, ctx.dpi(6))
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.dpi(6), 0, ctx.dpi(14), 0); background = ripple(0x1AFFFFFF, ctx.dpf(20f), 0x26FFFFFF)
                    addView(icon("mdi:chevron-left", 22), LinearLayout.LayoutParams(-2, -2))
                    addView(text(14f, 600).apply { text = mStack.getOrNull(mStack.size - 2)?.name ?: HomeiiFlow.tr(if (mHistory) "history" else if (mSearch) "search" else "t_$mTab") },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
                    setOnClickListener { mStack.removeAt(mStack.size - 1); renderMediaTop(); if (mStack.isEmpty()) reloadMediaRoot() else loadDetail() }
                }, LinearLayout.LayoutParams(-2, ctx.dpi(40)))
            }, LayoutParams(-1, -2))
            return
        }
        if (mHistory) return
        if (mSearch) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(14), 0, ctx.dpi(4), 0); background = glass(ctx.dpf(22f), 0.08f)
            }
            row.addView(icon("mdi:magnify", 22, DIM), LinearLayout.LayoutParams(-2, -2))
            val f = (searchField ?: android.widget.EditText(ctx).also { searchField = it }).apply {
                (parent as? ViewGroup)?.removeView(this)
                background = null; setTextColor(WHITE); setHintTextColor(0x80FFFFFF.toInt()); hint = HomeiiFlow.tr("search_hint")
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); typeface = Theme.typeface(500); isSingleLine = true
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                setOnEditorActionListener { _, _, _ -> removeCallbacks(searchRun); runSearch(); hideKeyboard(); true }
            }
            if (f.tag == null) {
                f.tag = "w"
                f.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) { removeCallbacks(searchRun); postDelayed(searchRun, 450) }
                })
            }
            row.addView(f, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = ctx.dpi(8) })
            row.addView(roundButton("mdi:close", 40, 20, 0, DIM, "×") { f.setText(""); f.requestFocus(); showKeyboard(f) }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
            mTop.addView(row, LayoutParams(-1, ctx.dpi(46)).apply { setMargins(pad, ctx.dpi(10), pad, ctx.dpi(6)) })
            return
        }
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(pad, ctx.dpi(10), pad, ctx.dpi(6)) }
        fun chip(label: String, iconName: String?, on: Boolean, click: () -> Unit) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
            background = ripple(if (on) HaUi.alpha(accent, 0.30f) else 0x14FFFFFF, ctx.dpf(18f), if (on) HaUi.alpha(accent, 0.7f) else 0x26FFFFFF)
            if (iconName != null) addView(icon(iconName, 18, if (on) WHITE else DIM), LinearLayout.LayoutParams(-2, -2))
            if (label.isNotEmpty()) addView(text(14f, if (on) 700 else 500, if (on) WHITE else DIM).apply { text = label },
                LinearLayout.LayoutParams(-2, -2).apply { if (iconName != null) marginStart = ctx.dpi(6) })
            setOnClickListener { click() }
        }
        if (libTabs.second) chips.addView(chip("", if (mFav) "mdi:heart" else "mdi:heart-outline", mFav) { mFav = !mFav; renderMediaTop(); loadLibrary(true) }
            .apply { contentDescription = HomeiiFlow.tr("favorites") }, LinearLayout.LayoutParams(-2, ctx.dpi(36)).apply { marginEnd = ctx.dpi(8) })
        for (tab in libTabs.first) chips.addView(chip(HomeiiFlow.tr("t_$tab"), null, tab == mTab) { if (mTab != tab) { mTab = tab; renderMediaTop(); loadLibrary(true) } },
            LinearLayout.LayoutParams(-2, ctx.dpi(36)).apply { marginEnd = ctx.dpi(8) })
        val hs = object : android.widget.HorizontalScrollView(ctx) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean { parent?.requestDisallowInterceptTouchEvent(true); return super.dispatchTouchEvent(e) }
        }.apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(chips) }
        mTop.addView(hs, LayoutParams(-1, -2))
        post { val i = libTabs.first.indexOf(mTab) + (if (libTabs.second) 1 else 0); chips.getChildAt(i)?.let { c -> if (c.right + pad > hs.width) hs.smoothScrollTo((c.left - pad).coerceAtLeast(0), 0) } }
    }

    private fun renderMedia(loading: Boolean = false) {
        mEmpty.text = when {
            loading -> HomeiiFlow.tr("loading")
            mSearch && mStack.isEmpty() && mQuery.length < 2 -> HomeiiFlow.tr("search_hint")
            else -> HomeiiFlow.tr("nothing_found")
        }
        mEmpty.visibility = if (mRows.isEmpty()) VISIBLE else GONE
        mAdapter.notifyDataSetChanged()
    }

    private fun loadLibrary(reset: Boolean) {
        if (reset) { mOffset = 0; mRows = emptyList(); mMore = false; mList.setSelection(0) }
        val seq = ++mSeq
        mLoading = true
        renderMedia(loading = mRows.isEmpty())
        val d = JSONObject().put("media_type", mTab).put("limit", PAGE).put("offset", mOffset).put("compact", true)
        if (mFav) d.put("favorite", true)
        if (mTab == "track") d.put("order_by", "name")
        req("library/get", d) { _, r ->
            if (seq != mSeq || screenKind != "library") return@req
            mLoading = false
            val items = HomeiiFlow.parseLibrary(r)
            mRows = mRows + items.map { MRow(item = it) }
            mOffset += items.size
            mMore = items.size >= PAGE
            renderMedia()
        }
    }

    private fun reloadMediaRoot() = when { mHistory -> loadHistory(); mSearch -> runSearch(); else -> loadLibrary(true) }

    /** Verlauf wie im Original: zuletzt gespielte Alben (music/recently_played_items). */
    private fun loadHistory() {
        val seq = ++mSeq
        mRows = emptyList(); renderMedia(loading = true)
        val args = JSONObject().put("limit", 50).put("media_types", JSONArray().put("album"))
        req("ma/command", JSONObject().put("command", "music/recently_played_items").put("args", args)) { _, r ->
            if (seq != mSeq || screenKind != "history" || mStack.isNotEmpty()) return@req
            mRows = HomeiiFlow.parseDetail(r, false).map { MRow(item = it) }
            renderMedia()
        }
    }

    private fun runSearch() {
        if (screenKind != "search" || mStack.isNotEmpty()) return
        mQuery = searchField?.text?.toString()?.trim().orEmpty()
        val seq = ++mSeq
        if (mQuery.length < 2) { mRows = emptyList(); renderMedia(); return }
        renderMedia(loading = true)
        req("search/get", JSONObject().put("query", mQuery).put("limit", 8)) { _, r ->
            if (seq != mSeq || screenKind != "search" || mStack.isNotEmpty()) return@req
            mRows = HomeiiFlow.parseSearch(r).flatMap { (g, l) -> listOf(MRow(header = HomeiiFlow.tr("t_" + g.removeSuffix("s")))) + l.map { MRow(item = it) } }
            mList.setSelection(0)
            renderMedia()
        }
    }

    /** Einträge mit Detailliste (Album, Playlist, Künstler) öffnen statt abspielen. */
    private fun openMedia(m: HomeiiFlow.MItem) {
        if (HomeiiFlow.detailCommand(m) == null) { playMedia(m, "play"); return }
        hideKeyboard()
        mStack.add(m)
        renderMediaTop()
        loadDetail()
    }

    private fun loadDetail() {
        val m = mStack.lastOrNull() ?: return
        val cmd = HomeiiFlow.detailCommand(m) ?: return
        val seq = ++mSeq
        mRows = listOf(MRow(container = m)); mList.setSelection(0)
        renderMedia(loading = true)
        val args = JSONObject().put("item_id", m.id).put("provider_instance_id_or_domain", m.provider.ifEmpty { "library" })
        req("ma/command", JSONObject().put("command", cmd).put("args", args)) { _, r ->
            if (seq != mSeq || mStack.lastOrNull() !== m) return@req
            mRows = listOf(MRow(container = m)) + HomeiiFlow.parseDetail(r, m.type == "album").map { MRow(item = it) }
            renderMedia()
            mEmpty.visibility = if (mRows.size <= 1) VISIBLE else GONE
            mEmpty.text = HomeiiFlow.tr("nothing_found")
        }
    }

    private fun playMedia(m: HomeiiFlow.MItem, enqueue: String, radio: Boolean = false) {
        val pid = playerId ?: return
        val d = JSONObject().put("player", pid).put("media_id", m.uri).put("media_type", m.type).put("enqueue", enqueue).put("media_name", m.name)
        if (radio) d.put("radio_mode", true)
        req("playback/play_media", d) { ok, _ ->
            if (ok && enqueue in setOf("play", "replace")) { closeScreen(); loadQueue() } else refreshQueueSoon()
        }
    }

    private fun mediaMenu(anchor: View, m: HomeiiFlow.MItem) {
        val pm = PopupMenu(ctx, anchor)
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts += HomeiiFlow.tr("play_now") to { playMedia(m, "play") }
        opts += HomeiiFlow.tr("play_next") to { playMedia(m, "next") }
        opts += HomeiiFlow.tr("play_add") to { playMedia(m, "add") }
        opts += HomeiiFlow.tr("play_replace") to { playMedia(m, "replace") }
        if (m.type in setOf("track", "artist", "album", "playlist")) opts += HomeiiFlow.tr("radio_mode") to { playMedia(m, "play", radio = true) }
        if (m.type != "radio" || m.uri.isNotEmpty()) opts += HomeiiFlow.tr(if (m.favorite) "fav_remove" else "fav_add") to {
            req("favorites/set", JSONObject().put("favorite", !m.favorite).put("uri", m.uri)) { ok, _ -> if (ok) { if (mStack.isEmpty()) reloadMediaRoot() else loadDetail() } }
        }
        if (m.type == "radio" && m.uri.isNotEmpty() && card.optBoolean("radio_shortcuts_enabled", true))
            opts += HomeiiFlow.tr(if (radioPins.any { it.uri == m.uri }) "unpin_radio" else "pin_radio") to { togglePin(m) }
        if (HomeiiFlow.canPick(m)) opts += HomeiiFlow.tr(if (pickPins.any { it.uri == m.uri }) "unpin_pick" else "pin_pick") to { togglePickItem(m) }
        opts.forEachIndexed { i, (l, _) -> pm.menu.add(0, i, i, l) }
        pm.setOnMenuItemClickListener { mi -> opts[mi.itemId].second(); true }
        pm.show()
    }

    private fun mediaRow(row: MRow, old: View?): View {
        row.header?.let { h ->
            val tv = (old as? TextView) ?: text(13f, 700, DIM).apply {
                setPadding(ctx.dpi(10), ctx.dpi(14), ctx.dpi(10), ctx.dpi(6)); isAllCaps = true; letterSpacing = 0.06f
                layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
            }
            tv.text = h
            return tv
        }
        val head = row.container
        val m = head ?: row.item!!
        val big = head != null
        val r = (old as? LinearLayout) ?: LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(4), ctx.dpi(6))
        }
        r.layoutParams = android.widget.AbsListView.LayoutParams(-1, ctx.dpi(if (big) 108 else 64))
        r.removeAllViews()
        r.background = ripple(if (big) 0x14FFFFFF else Color.TRANSPARENT, ctx.dpf(14f))
        val sz = if (big) 92 else 48
        val round = m.type == "artist"
        val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0x1AFFFFFF) }
        rounded(img, if (round) ctx.dpf(sz / 2f) else ctx.dpf(if (big) 12f else 8f))
        val box = FrameLayout(ctx)
        box.addView(icon(typeIcon(m.type), if (big) 40 else 24, 0x66FFFFFF), LayoutParams(-2, -2, Gravity.CENTER))
        box.addView(img, LayoutParams(-1, -1))
        if (m.image != null) Images.load(m.image, img, ctx.dpi(sz)) else img.setBackgroundColor(Color.TRANSPARENT)
        r.addView(box, LinearLayout.LayoutParams(ctx.dpi(sz), ctx.dpi(sz)))
        r.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(if (big) 18f else 15f, if (big) 700 else 500, lines = if (big) 2 else 1).apply { text = m.name }, LinearLayout.LayoutParams(-1, -2))
            if (m.sub.isNotEmpty()) addView(text(13f, 400, DIM).apply { text = m.sub }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12); marginEnd = ctx.dpi(8) })
        if (!big && m.favorite) r.addView(icon("mdi:heart", 16, accent), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) })
        if (!big && m.duration > 0 && m.type == "track") r.addView(text(12f, 400, DIM).apply { text = HomeiiFlow.time(m.duration) }, LinearLayout.LayoutParams(-2, -2))
        if (big && m.type != "artist") r.addView(roundButton("mdi:play", 52, 30, WHITE, 0xFF141414.toInt(), HomeiiFlow.tr("play_now")) { playMedia(m, "play") },
            LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)).apply { marginEnd = ctx.dpi(4) })
        val more = roundButton("mdi:dots-vertical", 40, 22, 0, DIM, "…") {}
        more.setOnClickListener { v -> mediaMenu(v, m) }
        r.addView(more, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        if (big) { r.setOnClickListener(null); r.isClickable = false } else r.setOnClickListener { openMedia(m) }
        r.setOnLongClickListener { v -> mediaMenu(v, m); true }
        return r
    }

    private fun typeIcon(type: String) = when (type) {
        "artist" -> "mdi:account-music"; "album" -> "mdi:album"; "playlist" -> "mdi:playlist-music"; "radio" -> "mdi:radio"
        "podcast" -> "mdi:podcast"; "audiobook" -> "mdi:book-music"; else -> "mdi:music-note"
    }

    private fun showKeyboard(v: View) {
        v.post { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.showSoftInput(v, 0) }
    }

    private fun hideKeyboard() {
        val f = searchField ?: return
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(f.windowToken, 0)
        f.clearFocus()
    }

    // ---------------- Player ----------------

    private val playersRender = Runnable { if (screenKind == "players") renderPlayers() }
    private fun renderPlayersSoon() { removeCallbacks(playersRender); postDelayed(playersRender, 250) }
    private var pScroll: ScrollView? = null

    private fun renderPlayers() {
        val y = pScroll?.scrollY ?: 0
        screenBody.removeAllViews()
        val sv = innerScroll().also { pScroll = it }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), ctx.dpi(16)) }
        val avail = players.count { it.available && it.state != "unavailable" }
        val play = players.count { live(it)?.state == "playing" }
        box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(text(13f, 400, DIM).apply { text = HomeiiFlow.tr("available") }, LinearLayout.LayoutParams(-2, -2))
            addView(text(13f, 700).apply { text = "$avail" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6); marginEnd = ctx.dpi(18) })
            addView(text(13f, 400, DIM).apply { text = HomeiiFlow.tr("playing_now") }, LinearLayout.LayoutParams(-2, -2))
            addView(text(13f, 700).apply { text = "$play" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(14) })
        val cols = if (width - ctx.dpi(72) >= ctx.dpi(640)) 2 else 1
        val sel = player
        val groupable = sel?.let { HomeiiFlow.groupable(players, it) }.orEmpty().map { it.id }.toSet()
        var row: LinearLayout? = null
        // nicht verfügbare Player ans Ende (wie das Original: zuerst nutzbare)
        val list = players.sortedBy { if (it.available && live(it)?.state != "unavailable") 0 else 1 }
        list.forEachIndexed { i, pl ->
            if (i % cols == 0) { row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }; box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(14) }) }
            row?.addView(playerCard(pl, pl.id == sel?.id, pl.id in groupable, sel), LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (cols == 2) { if (i % 2 == 0) marginEnd = ctx.dpi(7) else marginStart = ctx.dpi(7) }
            })
        }
        if (list.size % cols != 0) row?.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = ctx.dpi(7) })
        sv.addView(box, LayoutParams(-1, -2))
        screenBody.addView(sv, LayoutParams(-1, -1))
        sv.post { sv.scrollTo(0, y) }
        renderScreenBar()
    }

    private fun playerCard(pl: HomeiiFlow.Player, selected: Boolean, canGroup: Boolean, sel: HomeiiFlow.Player?): View {
        val l = live(pl)
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dpi(18), ctx.dpi(18), ctx.dpi(18), ctx.dpi(16))
            background = ripple(if (selected) HaUi.alpha(accent, 0.10f) else 0x14FFFFFF, ctx.dpf(22f), if (selected) HaUi.alpha(accent, 0.7f) else 0x26FFFFFF)
            setOnClickListener { select(pl.id); closeScreen() }
        }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val art = FrameLayout(ctx).apply { background = GradientDrawable().apply { setColor(0x1AFFFFFF); cornerRadius = ctx.dpf(14f); setStroke(ctx.dpi(1), 0x26FFFFFF) } }
        rounded(art, ctx.dpf(14f))
        val activeArt = l?.takeIf { it.state == "playing" || it.state == "paused" }?.art
        if (activeArt != null) {
            val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            Images.load(activeArt, img, ctx.dpi(80)); art.addView(img, LayoutParams(-1, -1))
        } else art.addView(icon(if (pl.type == "group") "mdi:speaker-multiple" else "mdi:speaker", 30), LayoutParams(-2, -2, Gravity.CENTER))
        top.addView(art, LinearLayout.LayoutParams(ctx.dpi(80), ctx.dpi(80)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        info.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(text(19f, 500).apply { text = pl.name }, LinearLayout.LayoutParams(0, -2, 1f).apply { width = -2; weight = 0f })
            if (selected) addView(icon("mdi:check-circle", 18, accent), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
        }, LinearLayout.LayoutParams(-1, -2))
        val stateText = HomeiiFlow.stateText(HomeiiFlow.Player(pl.id, pl.name, l?.state ?: pl.state, pl.available, pl.powered, pl.maId, pl.type,
            null, "", "", "", 0.0, 0.0, false, emptyList(), emptyList(), emptySet(), null, false))
        info.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(if (l?.state == "playing") icon("mdi:equalizer", 14, accent) else View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(DIM) } }, LinearLayout.LayoutParams(ctx.dpi(if (l?.state == "playing") 14 else 5), ctx.dpi(if (l?.state == "playing") 14 else 5)))
            addView(text(12f, 400, DIM).apply { text = stateText }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) })
        val now = l?.title.orEmpty()
        if (now.isNotEmpty()) info.addView(text(13f, 400, DIM).apply { text = now }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
        if (pl.groupMembers.size > 1) {
            val others = pl.groupMembers.filter { it != pl.id }.mapNotNull { id -> players.firstOrNull { it.id == id }?.name }
            info.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(icon("mdi:speaker-multiple", 16, DIM), LinearLayout.LayoutParams(-2, -2))
                addView(text(12f, 400, DIM).apply { text = "${HomeiiFlow.tr("group_leader")} · ${others.joinToString(", ")}" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
        }
        top.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(18) })
        c.addView(top, LinearLayout.LayoutParams(-1, -2))
        // Lautstärke
        val vol = l?.volume ?: pl.volume
        val pct = text(13f, 500).apply { text = "${(vol * 100).roundToInt()}%" }
        val slider = HSlider(ctx, thin = false, onChange = { f -> pct.text = "${(f * 100).roundToInt()}%" }) { f ->
            command("volume", JSONObject().put("volume_level", (f * 100).roundToInt() / 100.0), pl.id)
        }.apply { fill = accent; track = 0x33FFFFFF; set(vol.toFloat()) }
        val muted = l?.muted ?: pl.muted
        c.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(pct, LinearLayout.LayoutParams(ctx.dpi(44), -2))
            addView(slider, LinearLayout.LayoutParams(0, ctx.dpi(40), 1f).apply { marginEnd = ctx.dpi(8) })
            addView(roundButton(if (muted) "mdi:volume-off" else "mdi:volume-high", 40, 20, 0, WHITE, HomeiiFlow.tr("mute")) {
                command(if (muted) "unmute" else "mute", id = pl.id)
            }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(16) })
        // Hierher verschieben / Gruppe
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        fun pill(label: String, onClick: () -> Unit) = text(14f, 500).apply {
            text = label; gravity = Gravity.CENTER; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
            background = ripple(HaUi.alpha(accent, 0.16f), ctx.dpf(12f), 0x26FFFFFF)
            setOnClickListener { onClick() }
        }
        if (!selected && sel != null && pl.available) {
            actions.addView(pill(HomeiiFlow.tr("move_here")) {
                req("queue/transfer", JSONObject().put("source_entity_id", sel.id).put("target_entity_id", pl.id).put("auto_play", true)) { ok, _ ->
                    if (ok) select(pl.id); loadPlayers(true)
                }
            }, LinearLayout.LayoutParams(-2, ctx.dpi(40)).apply { marginEnd = ctx.dpi(10) })
        }
        if (!selected && sel != null && canGroup) {
            val inGroup = pl.id in sel.groupMembers
            actions.addView(pill(HomeiiFlow.tr(if (inGroup) "remove_group" else "add_group")) {
                val d = JSONObject().put("owner", sel.id)
                if (inGroup) d.put("remove_members", JSONArray().put(pl.id)).put("members", JSONArray())
                else d.put("members", JSONArray().put(pl.id)).put("remove_members", JSONArray())
                req("group/apply", d) { _, _ -> loadPlayers(true) }
            }, LinearLayout.LayoutParams(-2, ctx.dpi(40)))
        }
        if (selected && pl.groupMembers.size > 1) {
            actions.addView(pill(HomeiiFlow.tr("ungroup")) {
                req("group/apply", JSONObject().put("owner", pl.id).put("clear_all", true).put("members", JSONArray(pl.groupMembers))) { _, _ -> loadPlayers(true) }
            }, LinearLayout.LayoutParams(-2, ctx.dpi(40)))
        }
        if (actions.childCount > 0) c.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(14) })
        return c
    }

    // =================================================================================================================

    private fun render() {
        renderMain()
        if (screenKind == "players") renderPlayersSoon()
        if (screenKind != null) renderScreenBar()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        subscribe()
        loadPlayers(true)
        if (players.isNotEmpty()) watchPlayers()
        if (syncScope != null) { removeCallbacks(radioTick); postDelayed(radioTick, 20_000) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(ticker); removeCallbacks(playersRunnable); removeCallbacks(queueRunnable); removeCallbacks(playersRender); removeCallbacks(radioTick)
        closeQuickPlay()
        if (subId >= 0) { p.client?.unsubscribe(subId); subId = -1 }
        clearWatches()
    }

    init {
        rounded(this, RAD)
        setBackgroundColor(0xFF16171A.toInt())
        addView(bg, LayoutParams(-1, -1))
        addView(scrim, LayoutParams(-1, -1))
        addView(main, LayoutParams(-1, -1))
        addView(fanShade, LayoutParams(-1, -1))
        // Above main incl. elevated children, without shadows
        listOf(fanShade to 12f, fan to 12f, screen to 14f, msg to 16f).forEach { (v, z) -> v.outlineProvider = null; v.elevation = ctx.dpf(z) }
        addView(fan, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ctx.dpi(70) })
        addView(screen, LayoutParams(-1, -1))
        addView(msg, LayoutParams(-1, -1))
        buildMain(); buildScreen()
        accent = 0; setAccent(C.PRIMARY)
        fan.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fanShade.visibility = fan.visibility }
        renderMain()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        fanShade.visibility = fan.visibility
        return super.dispatchTouchEvent(ev)
    }
}

/** Waagerechter Regler wie im Original: Spur, Füllung in Akzentfarbe, runder Griff; Tippen/Ziehen setzt den Wert. */
private class HSlider(ctx: Context, val thin: Boolean, val onChange: ((Float) -> Unit)? = null, val onCommit: (Float) -> Unit) : View(ctx) {
    var track = 0x40FFFFFF; var fill = Color.WHITE
    private var frac = 0f
    private var drag: Float? = null
    val dragging get() = drag != null
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    fun set(f: Float) { if (drag == null) { frac = f.coerceIn(0f, 1f); invalidate() } }
    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val f = drag ?: frac
        if (thin) {
            val h = context.dpf(4f); val r = context.dpf(5f)
            val l = paddingLeft + r; val rr = width - paddingRight - r
            val x = l + (rr - l) * f
            pt.color = track; c.drawRoundRect(RectF(l, cy - h / 2, rr, cy + h / 2), h, h, pt)
            pt.color = fill; c.drawRoundRect(RectF(l, cy - h / 2, x, cy + h / 2), h, h, pt)
            c.drawCircle(x, cy, r, pt)
            return
        }
        // ab 3.3.4b5 wie HOMEii 6.3.0: eingelassene Spur (dunkel, feiner Rand), Füllung in Akzentfarbe darin, breiterer Griff
        val h = context.dpf(12f); val gw = context.dpf(30f); val gh = context.dpf(20f); val inset = context.dpf(2.5f)
        val l = paddingLeft + gw / 2; val rr = width - paddingRight - gw / 2
        val x = l + (rr - l) * f
        val outer = RectF(paddingLeft.toFloat(), cy - h / 2, (width - paddingRight).toFloat(), cy + h / 2)
        pt.style = Paint.Style.FILL; pt.color = 0x59000000; c.drawRoundRect(outer, h, h, pt)
        pt.color = track; c.drawRoundRect(outer, h, h, pt)
        pt.style = Paint.Style.STROKE; pt.strokeWidth = context.dpf(1f); pt.color = 0x1FFFFFFF; c.drawRoundRect(outer, h, h, pt)
        pt.style = Paint.Style.FILL; pt.color = fill
        val ih = h - 2 * inset
        if (x > outer.left + inset) c.drawRoundRect(RectF(outer.left + inset, cy - ih / 2, x, cy + ih / 2), ih, ih, pt)
        val grip = RectF(x - gw / 2, cy - gh / 2, x + gw / 2, cy + gh / 2)
        pt.color = 0x40000000; c.drawRoundRect(RectF(grip.left, grip.top + context.dpf(1.5f), grip.right, grip.bottom + context.dpf(1.5f)), gh, gh, pt)
        pt.color = Color.WHITE; c.drawRoundRect(grip, gh, gh, pt)
        pt.color = fill; c.drawCircle(x, cy, context.dpf(3.5f), pt)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        val r = context.dpf(if (thin) 5f else 15f)
        val f = ((e.x - paddingLeft - r) / (width - paddingLeft - paddingRight - 2 * r).coerceAtLeast(1f)).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); drag = f; onChange?.invoke(f); invalidate() }
            MotionEvent.ACTION_MOVE -> { drag = f; onChange?.invoke(f); invalidate() }
            MotionEvent.ACTION_UP -> { drag = null; frac = f; invalidate(); onCommit(f) }
            MotionEvent.ACTION_CANCEL -> { drag = null; invalidate() }
        }
        return true
    }
}
