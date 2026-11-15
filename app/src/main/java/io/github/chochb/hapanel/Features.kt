package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Kachelfunktionen nach HA (hui-*-card-feature). Unbekannte Typen liefern null. Farbe = Kachelfarbe (--feature-color), folgt dem Zustand. */
object Features {
    /** Typen, die die App darstellen kann (Abgleich mit capabilities.json). */
    val SUPPORTED = setOf(
        "toggle", "light-brightness", "light-color-temp", "light-effect", "light-color-favorites",
        "cover-open-close", "cover-position", "cover-tilt", "cover-tilt-position", "cover-position-favorite", "cover-tilt-favorite",
        "valve-open-close", "valve-position", "valve-position-favorite",
        "fan-speed", "fan-preset-modes", "fan-direction", "fan-oscillate",
        "climate-hvac-modes", "climate-fan-modes", "climate-preset-modes", "climate-swing-modes", "climate-swing-horizontal-modes",
        "target-temperature", "target-humidity", "humidifier-modes", "humidifier-toggle", "water-heater-operation-modes",
        "media-player-playback", "media-player-volume-buttons", "media-player-volume-slider", "media-player-source", "media-player-sound-mode",
        "lock-commands", "lock-open-door", "vacuum-commands", "vacuum-fan-speed", "lawn-mower-commands",
        "counter-actions", "timer-actions", "update-actions", "button", "select-options", "numeric-input", "alarm-modes", "trend-graph"
    )

    private val PRESET_ICON = mapOf("none" to "mdi:circle-medium", "eco" to "mdi:leaf", "away" to "mdi:account-arrow-right",
        "boost" to "mdi:rocket-launch", "comfort" to "mdi:sofa", "home" to "mdi:home", "sleep" to "mdi:bed", "activity" to "mdi:motion-sensor")
    private val PRESET_TEXT = mapOf("none" to "Keine", "eco" to "Eco", "away" to "Abwesend", "boost" to "Boost", "comfort" to "Komfort",
        "home" to "Zuhause", "sleep" to "Schlafen", "activity" to "Aktivität")
    private val FAN_ICON = mapOf("on" to "mdi:fan", "off" to "mdi:fan-off", "auto" to "mdi:fan-auto", "low" to "mdi:fan-speed-1",
        "medium" to "mdi:fan-speed-2", "middle" to "mdi:fan-speed-2", "high" to "mdi:fan-speed-3", "focus" to "mdi:target", "diffuse" to "mdi:weather-windy", "top" to "mdi:fan-chevron-up")
    private val FAN_TEXT = mapOf("on" to "An", "off" to "Aus", "auto" to "Auto", "low" to "Niedrig", "medium" to "Mittel", "middle" to "Mittel",
        "high" to "Hoch", "focus" to "Fokus", "diffuse" to "Diffus", "top" to "Oben")
    private val SWING_ICON = mapOf("off" to "mdi:arrow-oscillating-off", "on" to "mdi:arrow-oscillating", "vertical" to "mdi:arrow-up-down",
        "horizontal" to "mdi:arrow-left-right", "both" to "mdi:arrow-all")
    private val SWING_TEXT = mapOf("off" to "Aus", "on" to "An", "vertical" to "Vertikal", "horizontal" to "Horizontal", "both" to "Beide")
    private val WH_ICON = mapOf("off" to "mdi:power", "eco" to "mdi:leaf", "electric" to "mdi:lightning-bolt", "gas" to "mdi:fire-circle",
        "heat_pump" to "mdi:heat-wave", "high_demand" to "mdi:finance", "performance" to "mdi:rocket-launch")
    private val WH_TEXT = mapOf("off" to "Aus", "eco" to "Eco", "electric" to "Elektrisch", "gas" to "Gas", "heat_pump" to "Wärmepumpe",
        "high_demand" to "Hoher Bedarf", "performance" to "Leistung")
    private val ALARM = linkedMapOf(
        "armed_home" to Triple("mdi:home", "Zuhause", "alarm_arm_home"), "armed_away" to Triple("mdi:lock", "Abwesend", "alarm_arm_away"),
        "armed_night" to Triple("mdi:moon-waning-crescent", "Nacht", "alarm_arm_night"), "armed_vacation" to Triple("mdi:airplane", "Urlaub", "alarm_arm_vacation"),
        "armed_custom_bypass" to Triple("mdi:shield", "Benutzerdefiniert", "alarm_arm_custom_bypass"), "disarmed" to Triple("mdi:shield-off", "Unscharf", "alarm_disarm"))

    private fun cap(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun create(f: JSONObject, id: String, p: Panel, own: MutableList<() -> Unit>? = null, cfgColor: String? = null): View? {
        val ctx = p.act
        val d = Ha.domain(id)
        fun st() = p.state(id)
        fun a() = st()?.attrs ?: JSONObject()
        fun col() = StateColor.tileColor(id, st(), cfgColor)
        fun cfgList(k: String) = f.optJSONArray(k)?.toList()
        fun call(svc: String, data: JSONObject = JSONObject()) = p.callEntity(svc, id, data)

        /** Modusauswahl: Segmente (style icons) oder Liste (dropdown). */
        fun modes(title: String, listAttr: String, curOf: () -> String?, cfgKey: String, defIcons: Boolean,
                  icons: Map<String, String>, texts: Map<String, String>, fallbackIcon: String,
                  colorOf: (String) -> Int = { col() }, set: (String) -> Unit): View {
            val iconsStyle = f.optString("style").let { if (it.isEmpty()) defIcons else it == "icons" }
            val seg = HaSegmented(ctx); val menu = HaSelectMenu(ctx, title)
            val v: View = if (iconsStyle) seg else menu
            p.bind(id, own) {
                val avail = a().optJSONArray(listAttr).toList()
                val list = (cfgList(cfgKey) ?: avail).filter { avail.isEmpty() || it in avail }
                val opts = list.map { Triple(it, icons[it] ?: fallbackIcon, texts[it] ?: cap(it)) }
                if (iconsStyle) seg.set(opts, curOf(), colorOf, set) else menu.set(opts, curOf(), fallbackIcon, set)
            }
            return v
        }

        fun slider(attrFrac: () -> Float, commit: (Float) -> Unit) = HaSlider(ctx, commit).also { s ->
            p.bind(id, own) { s.color = col(); s.set(attrFrac()) }
        }

        fun buttons(list: List<Pair<String, () -> Unit>>) = HaUi.group(ctx, list.map { (icon, fn) -> HaUi.button(ctx, icon) { fn() } })

        return when (f.optString("type")) {
            "toggle" -> HaSwitch(ctx, "mdi:power", "mdi:power-off") { p.toggle(id) }.also { s ->
                p.bind(id, own) { s.color = col(); s.checked = StateColor.isActive(id, st()) }
            }

            "light-brightness" -> slider({ if (st()?.state == "on") (a().optDouble("brightness", 255.0) / 255.0).toFloat() else 0f }) { fr ->
                val pct = (fr * 100).roundToInt()
                if (pct <= 0) call("light.turn_off") else call("light.turn_on", JSONObject().put("brightness_pct", pct))
            }

            "light-color-temp" -> HaSlider(ctx) { fr ->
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

            "light-effect" -> modes("Effekt", "effect_list", { a().optString("effect").ifEmpty { null } }, "effects", false,
                emptyMap(), emptyMap(), "mdi:creation") { call("light.turn_on", JSONObject().put("effect", it)) }

            "light-color-favorites" -> favorites(id, p, own, "light", "favorite_colors") { fav, row ->
                val o = fav as? JSONObject ?: return@favorites null
                val col = o.optJSONArray("rgb_color")?.let { Color.rgb(it.optInt(0), it.optInt(1), it.optInt(2)) }
                    ?: o.optJSONArray("hs_color")?.let { Color.HSVToColor(floatArrayOf(it.optDouble(0).toFloat(), it.optDouble(1).toFloat() / 100f, 1f)) }
                    ?: if (o.has("color_temp_kelvin")) kelvin(o.optInt("color_temp_kelvin")) else Color.WHITE
                TextView(ctx).apply {
                    background = HaUi.rounded(ctx, col, 21f); isClickable = true
                    setOnClickListener { call("light.turn_on", JSONObject(o.toString())) }
                }
            }

            "cover-open-close" -> buttons(listOf("mdi:arrow-up" to { call("cover.open_cover") }, "mdi:stop" to { call("cover.stop_cover") },
                "mdi:arrow-down" to { call("cover.close_cover") }))

            "cover-tilt" -> buttons(listOf("mdi:arrow-top-right" to { call("cover.open_cover_tilt") }, "mdi:stop" to { call("cover.stop_cover_tilt") },
                "mdi:arrow-bottom-left" to { call("cover.close_cover_tilt") }))

            "cover-position" -> slider({ a().optDouble("current_position", 0.0).toFloat() / 100f }) { fr ->
                call("cover.set_cover_position", JSONObject().put("position", (fr * 100).roundToInt()))
            }

            "cover-tilt-position" -> slider({ a().optDouble("current_tilt_position", 0.0).toFloat() / 100f }) { fr ->
                call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", (fr * 100).roundToInt()))
            }

            "cover-position-favorite", "cover-tilt-favorite", "valve-position-favorite" -> {
                val t = f.optString("type")
                val tilt = t == "cover-tilt-favorite"; val valve = t == "valve-position-favorite"
                favorites(id, p, own, if (valve) "valve" else "cover", if (tilt) "favorite_tilt_positions" else "favorite_positions") { fav, _ ->
                    val pos = (fav as? Number)?.toInt() ?: return@favorites null
                    HaUi.button(ctx, null, "$pos %") {
                        when {
                            tilt -> call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", pos))
                            valve -> call("valve.set_valve_position", JSONObject().put("position", pos))
                            else -> call("cover.set_cover_position", JSONObject().put("position", pos))
                        }
                    }
                }
            }

            "valve-open-close" -> buttons(listOf("mdi:valve-open" to { call("valve.open_valve") }, "mdi:stop" to { call("valve.stop_valve") },
                "mdi:valve-closed" to { call("valve.close_valve") }))

            "valve-position" -> slider({ a().optDouble("current_position", 0.0).toFloat() / 100f }) { fr ->
                call("valve.set_valve_position", JSONObject().put("position", (fr * 100).roundToInt()))
            }

            "fan-speed" -> slider({ if (st()?.state == "on") a().optDouble("percentage", 0.0).toFloat() / 100f else 0f }) { fr ->
                val step = a().optDouble("percentage_step", 1.0).coerceAtLeast(1.0)
                val pct = (Math.round(fr * 100 / step) * step).roundToInt()
                if (pct <= 0) call("fan.turn_off") else call("fan.set_percentage", JSONObject().put("percentage", pct))
            }

            "fan-preset-modes" -> modes("Voreinstellung", "preset_modes", { a().optString("preset_mode").ifEmpty { null } }, "preset_modes", false,
                PRESET_ICON, PRESET_TEXT, "mdi:tune") { call("fan.set_preset_mode", JSONObject().put("preset_mode", it)) }

            "fan-direction" -> HaSegmented(ctx).also { seg ->
                p.bind(id, own) {
                    seg.set(listOf(Triple("forward", "mdi:axis-z-rotate-counterclockwise", "Vorwärts"), Triple("reverse", "mdi:axis-z-rotate-clockwise", "Rückwärts")),
                        a().optString("direction"), { col() }) { call("fan.set_direction", JSONObject().put("direction", it)) }
                }
            }

            "fan-oscillate" -> HaSegmented(ctx).also { seg ->
                p.bind(id, own) {
                    seg.set(listOf(Triple("false", "mdi:arrow-oscillating-off", "Aus"), Triple("true", "mdi:arrow-oscillating", "An")),
                        a().optBoolean("oscillating").toString(), { col() }) { call("fan.oscillate", JSONObject().put("oscillating", it == "true")) }
                }
            }

            "climate-hvac-modes" -> modes("Modus", "hvac_modes", { st()?.state }, "hvac_modes", true, Ha.HVAC_ICON,
                mapOf("off" to "Aus", "heat" to "Heizen", "cool" to "Kühlen", "heat_cool" to "Heizen/Kühlen", "auto" to "Auto", "dry" to "Entfeuchten", "fan_only" to "Nur Lüften"),
                "mdi:thermostat", { m -> StateColor.stateColor(id, EntityState(m, a())) ?: col() }) { call("climate.set_hvac_mode", JSONObject().put("hvac_mode", it)) }

            "climate-fan-modes" -> modes("Lüftermodus", "fan_modes", { a().optString("fan_mode").ifEmpty { null } }, "fan_modes", false,
                FAN_ICON, FAN_TEXT, "mdi:fan") { call("climate.set_fan_mode", JSONObject().put("fan_mode", it)) }

            "climate-preset-modes" -> modes("Voreinstellung", "preset_modes", { a().optString("preset_mode").ifEmpty { null } }, "preset_modes", false,
                PRESET_ICON, PRESET_TEXT, "mdi:tune") { call("climate.set_preset_mode", JSONObject().put("preset_mode", it)) }

            "climate-swing-modes" -> modes("Schwenkmodus", "swing_modes", { a().optString("swing_mode").ifEmpty { null } }, "swing_modes", false,
                SWING_ICON, SWING_TEXT, "mdi:arrow-oscillating") { call("climate.set_swing_mode", JSONObject().put("swing_mode", it)) }

            "climate-swing-horizontal-modes" -> modes("Horizontaler Schwenkmodus", "swing_horizontal_modes", { a().optString("swing_horizontal_mode").ifEmpty { null } },
                "swing_horizontal_modes", false, SWING_ICON, SWING_TEXT, "mdi:arrow-left-right") { call("climate.set_swing_horizontal_mode", JSONObject().put("swing_horizontal_mode", it)) }

            "target-temperature" -> numberButtons(id, p, own, "temperature", "min_temp", "max_temp", 7.0, 35.0,
                { a().optDouble("target_temp_step", Double.NaN).takeIf { !it.isNaN() } ?: if (a().optString("temperature_unit") == "°F") 1.0 else 0.5 },
                { a().optString("temperature_unit").ifEmpty { "°C" } }) { v ->
                call(if (d == "water_heater") "water_heater.set_temperature" else "climate.set_temperature", JSONObject().put("temperature", v))
            }

            "target-humidity" -> numberButtons(id, p, own, "humidity", "min_humidity", "max_humidity", 0.0, 100.0, { 1.0 }, { "%" }) { v ->
                call("humidifier.set_humidity", JSONObject().put("humidity", v.roundToInt()))
            }

            "humidifier-modes" -> modes("Modus", "available_modes", { a().optString("mode").ifEmpty { null } }, "modes", false,
                emptyMap(), emptyMap(), "mdi:tune") { call("humidifier.set_mode", JSONObject().put("mode", it)) }

            "humidifier-toggle" -> HaSwitch(ctx, "mdi:power", "mdi:power-off") { p.toggle(id) }.also { s ->
                p.bind(id, own) { s.color = col(); s.checked = st()?.state == "on" }
            }

            "water-heater-operation-modes" -> modes("Betriebsart", "operation_list", { st()?.state }, "operation_modes", true,
                WH_ICON, WH_TEXT, "mdi:water-boiler",
                { m -> StateColor.stateColor(id, EntityState(m, a())) ?: col() }) { call("water_heater.set_operation_mode", JSONObject().put("operation_mode", it)) }

            "media-player-playback" -> {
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
            }

            "media-player-volume-buttons" -> {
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
            }

            "media-player-volume-slider" -> slider({ a().optDouble("volume_level", 0.0).toFloat() }) { fr ->
                call("media_player.volume_set", JSONObject().put("volume_level", fr.toDouble()))
            }

            "media-player-source" -> modes("Quelle", "source_list", { a().optString("source").ifEmpty { null } }, "sources", false,
                emptyMap(), emptyMap(), "mdi:import") { call("media_player.select_source", JSONObject().put("source", it)) }

            "media-player-sound-mode" -> modes("Klangmodus", "sound_mode_list", { a().optString("sound_mode").ifEmpty { null } }, "sound_modes", false,
                emptyMap(), emptyMap(), "mdi:music-note") { call("media_player.select_sound_mode", JSONObject().put("sound_mode", it)) }

            "lock-commands" -> buttons(listOf("mdi:lock" to { call("lock.lock") }, "mdi:lock-open-variant" to { call("lock.unlock") }))

            "lock-open-door" -> HaUi.group(ctx, listOf(HaUi.button(ctx, null, "Tür öffnen") { call("lock.open") }))

            "vacuum-commands" -> {
                val cmds = cfgList("commands") ?: listOf("start_pause", "stop", "return_home")
                val views = cmds.mapNotNull { c ->
                    when (c) {
                        "start_pause" -> HaUi.button(ctx, "mdi:play") { call(if (st()?.state == "cleaning") "vacuum.pause" else "vacuum.start") }.also { b ->
                            p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "cleaning") "mdi:pause" else "mdi:play") }
                        }
                        "stop" -> HaUi.button(ctx, "mdi:stop") { call("vacuum.stop") }
                        "clean_spot" -> HaUi.button(ctx, "mdi:target-variant") { call("vacuum.clean_spot") }
                        "locate" -> HaUi.button(ctx, "mdi:map-marker") { call("vacuum.locate") }
                        "return_home" -> HaUi.button(ctx, "mdi:home-map-marker") { call("vacuum.return_to_base") }
                        else -> null
                    }
                }
                HaUi.group(ctx, views)
            }

            "vacuum-fan-speed" -> modes("Saugleistung", "fan_speed_list", { a().optString("fan_speed").ifEmpty { null } }, "fan_speeds", false,
                emptyMap(), emptyMap(), "mdi:fan") { call("vacuum.set_fan_speed", JSONObject().put("fan_speed", it)) }

            "lawn-mower-commands" -> {
                val cmds = cfgList("commands") ?: listOf("start_pause", "dock")
                HaUi.group(ctx, cmds.mapNotNull { c ->
                    when (c) {
                        "start_pause" -> HaUi.button(ctx, "mdi:play") { call(if (st()?.state == "mowing") "lawn_mower.pause" else "lawn_mower.start_mowing") }.also { b ->
                            p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "mowing") "mdi:pause" else "mdi:play") }
                        }
                        "dock" -> HaUi.button(ctx, "mdi:home-import-outline") { call("lawn_mower.dock") }
                        else -> null
                    }
                })
            }

            "counter-actions" -> {
                val acts = cfgList("actions") ?: listOf("decrement", "reset", "increment")
                HaUi.group(ctx, acts.mapNotNull { c ->
                    when (c) {
                        "increment" -> HaUi.button(ctx, "mdi:plus") { call("counter.increment") }
                        "decrement" -> HaUi.button(ctx, "mdi:minus") { call("counter.decrement") }
                        "reset" -> HaUi.button(ctx, "mdi:restore") { call("counter.reset") }
                        else -> null
                    }
                })
            }

            "timer-actions" -> HaUi.group(ctx, listOf(
                HaUi.button(ctx, "mdi:play") { call(if (st()?.state == "active") "timer.pause" else "timer.start") }.also { b ->
                    p.bind(id, own) { b.text = Mdi.glyph(if (st()?.state == "active") "mdi:pause" else "mdi:play") }
                },
                HaUi.button(ctx, "mdi:stop") { call("timer.cancel") },
                HaUi.button(ctx, "mdi:check") { call("timer.finish") }))

            "update-actions" -> HaUi.group(ctx, listOf(HaUi.button(ctx, null, "Installieren") { call("update.install") }.also { b ->
                p.bind(id, own) { val on = st()?.state == "on"; b.isEnabled = on; b.alpha = if (on) 1f else 0.5f }
            }))

            "button" -> {
                val svc = when (d) { "script" -> "script.turn_on"; "scene" -> "scene.turn_on"; "input_button" -> "input_button.press"; "button" -> "button.press"; else -> "homeassistant.toggle" }
                HaUi.group(ctx, listOf(HaUi.button(ctx, null, f.optString("action_name").ifEmpty { if (d == "button" || d == "input_button") "Drücken" else "Ausführen" }) { call(svc) }))
            }

            "select-options" -> modes("Option", "options", { st()?.state }, "options", false, emptyMap(), emptyMap(), "mdi:format-list-bulleted") {
                call("$d.select_option", JSONObject().put("option", it))
            }

            "numeric-input" -> {
                if (f.optString("style") == "slider") slider({
                    val lo = a().optDouble("min", 0.0); val hi = a().optDouble("max", 100.0)
                    val v = st()?.state?.toDoubleOrNull() ?: lo
                    if (hi > lo) ((v - lo) / (hi - lo)).toFloat() else 0f
                }) { fr ->
                    val lo = a().optDouble("min", 0.0); val hi = a().optDouble("max", 100.0); val step = a().optDouble("step", 1.0)
                    val v = (Math.round((lo + fr * (hi - lo)) / step) * step).coerceIn(lo, hi)
                    call("$d.set_value", JSONObject().put("value", v))
                } else numberButtons(id, p, own, null, "min", "max", 0.0, 100.0, { a().optDouble("step", 1.0) },
                    { a().optString("unit_of_measurement") }) { v -> call("$d.set_value", JSONObject().put("value", v)) }
            }

            "alarm-modes" -> {
                val modes = cfgList("modes") ?: listOf("armed_home", "armed_away", "disarmed")
                HaSegmented(ctx).also { seg ->
                    p.bind(id, own) {
                        seg.set(modes.mapNotNull { m -> ALARM[m]?.let { Triple(m, it.first, it.second) } }, st()?.state,
                            { m -> StateColor.stateColor(id, EntityState(m, a())) ?: col() }) { m -> ALARM[m]?.let { call("alarm_control_panel.${it.third}") } }
                    }
                }
            }

            "trend-graph" -> if (d == "sensor") TrendGraph(p, id, f) { col() } else null

            else -> null
        }
    }

    /** Favoriten aus der Entitaets-Registry (options.<domain>.<key>), eine Taste je Eintrag. */
    private fun favorites(id: String, p: Panel, own: MutableList<() -> Unit>?, domain: String, key: String,
                          make: (Any, LinearLayout) -> View?): View {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        p.subscription { c ->
            c.request(JSONObject().put("type", "config/entity_registry/get").put("entity_id", id)) { ok, msg ->
                if (!ok) return@request
                val favs = msg.optJSONObject("result")?.optJSONObject("options")?.optJSONObject(domain)?.optJSONArray(key) ?: return@request
                row.removeAllViews()
                for (i in 0 until favs.length()) {
                    val v = make(favs.get(i), row) ?: continue
                    row.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (row.childCount > 0) marginStart = ctx.dpi(HaUi.GAP) })
                }
            }
        }
        return row
    }

    /** Zielwert mit Minus/Plus, gesendet 1 s nach der letzten Aenderung (wie HA). attr null = Zustand. */
    private fun numberButtons(id: String, p: Panel, own: MutableList<() -> Unit>?, attr: String?, minKey: String, maxKey: String,
                              minDef: Double, maxDef: Double, step: () -> Double, unit: () -> String, send: (Double) -> Unit): View {
        val ctx = p.act
        var value = Double.NaN
        var local = false
        lateinit var nb: HaNumberButtons
        fun render() {
            val s = step(); val dec = if (s >= 1.0) 0 else if (s >= 0.1) 1 else 2
            nb.value.text = if (value.isNaN()) "–" else String.format(java.util.Locale.GERMANY, "%.${dec}f", value) + unit().let { if (it.isEmpty()) "" else " $it" }
        }
        val sender = Runnable { local = false; if (!value.isNaN()) send(value) }
        nb = HaNumberButtons(ctx) { dir ->
            val a = p.state(id)?.attrs ?: return@HaNumberButtons
            if (value.isNaN()) return@HaNumberButtons
            value = (value + dir * step()).coerceIn(a.optDouble(minKey, minDef), a.optDouble(maxKey, maxDef))
            local = true; render()
            nb.removeCallbacks(sender); nb.postDelayed(sender, 1000)
        }
        p.bind(id, own) {
            if (!local) {
                val st = p.state(id)
                value = if (attr == null) st?.state?.toDoubleOrNull() ?: Double.NaN else st?.attrs?.optDouble(attr, Double.NaN) ?: Double.NaN
            }
            render()
        }
        return nb
    }

    /** Naeherung Farbtemperatur -> RGB fuer Favoriten-Kreise. */
    private fun kelvin(k: Int): Int {
        val t = k / 100.0
        val r = if (t <= 66) 255.0 else 329.698727446 * Math.pow(t - 60, -0.1332047592)
        val g = if (t <= 66) 99.4708025861 * Math.log(t) - 161.1195681661 else 288.1221695283 * Math.pow(t - 60, -0.0755148492)
        val b = if (t >= 66) 255.0 else if (t <= 19) 0.0 else 138.5177312231 * Math.log(t - 10) - 305.0447927307
        return Color.rgb(r.coerceIn(0.0, 255.0).toInt(), g.coerceIn(0.0, 255.0).toInt(), b.coerceIn(0.0, 255.0).toInt())
    }
}

fun JSONArray?.toList(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
