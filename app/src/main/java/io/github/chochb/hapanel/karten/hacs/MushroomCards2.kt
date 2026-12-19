package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

object MushroomEntityCard : CardType {
    override val types = setOf("custom:mushroom-entity-card")
    override val specs = mapOf("custom:mushroom-entity-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "icon_color"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, false)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        // ab 3.2.1b5 (Card Style Studio): --rgb-state-entity aus card_mod vor der Mushroom-Zustandsfarbe
        val cmRgb = CardMod.static(card)?.vars?.get("rgb-state-entity")?.let { Theme.parse("rgb($it)") }
        val col = Mush.color(card.optString("icon_color")) ?: cmRgb ?: Mush.state("entity", "blue")
        p.bind(id) {
            val st = p.state(id)
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), Ha.isActive(st),
                if (card.has("icon_color") || cmRgb != null) col else null)
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

object MushroomPersonCard : CardType {
    override val types = setOf("custom:mushroom-person-card")
    override val specs = mapOf("custom:mushroom-person-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, false)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        p.bind(id) {
            val st = p.state(id)
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), Ha.isActive(st), null)
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
            // Zustands-Badge (person-card/utils.ts): zu Hause, abwesend, Zone, unbekannt
            if (st != null && st.state != "unavailable") {
                val (ic, c) = when (st.state) {
                    "unknown" -> "mdi:help" to Mush.state("person-unknown", "grey")
                    "not_home" -> "mdi:home-export-outline" to Mush.state("person-not-home", "red")
                    "home" -> "mdi:home" to Mush.state("person-home", "green")
                    else -> "mdi:home" to Mush.state("person-zone", "blue")
                }
                m.setBadge(ic, c)
            }
        }
        return m.finish()
    }
}

object MushroomLightCard : CardType {
    override val types = setOf("custom:mushroom-light-card")
    override val specs = mapOf("custom:mushroom-light-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "icon_color", "show_brightness_control", "show_color_temp_control", "show_color_control", "collapsible_controls", "use_light_color"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, card.optBoolean("show_brightness_control") || card.optBoolean("show_color_temp_control") || card.optBoolean("show_color_control"))
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val cfgCol = Mush.color(card.optString("icon_color"))
        val modes = { st: EntityState? -> st?.attrs?.optJSONArray("supported_color_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList() }
        val controls = ArrayList<String>()
        var active = ""
        var curBri: Int? = null
        val bri = MushSlider(m.ctx) { f -> val v = (f * 100).roundToInt().coerceAtLeast(1); curBri = null
            p.callEntity("light.turn_on", id, JSONObject().put("brightness_pct", v)) }
        val ct = MushSlider(m.ctx) { f ->
            val st = p.state(id); val lo = st?.attrs?.optInt("min_color_temp_kelvin", 2000) ?: 2000; val hi = st?.attrs?.optInt("max_color_temp_kelvin", 6500) ?: 6500
            p.callEntity("light.turn_on", id, JSONObject().put("color_temp_kelvin", (lo + f * (hi - lo)).roundToInt())) }.apply { showActive = false
            gradient = intArrayOf(0xFFFFA000.toInt(), 0xFFFFF3E0.toInt(), 0xFFA6D1FF.toInt()) }
        val hue = MushSlider(m.ctx) { f -> p.callEntity("light.turn_on", id, JSONObject().put("hs_color", JSONArray().put((f * 360).toDouble()).put(100))) }.apply {
            showActive = false; gradient = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) } }
        val sliders = mapOf("brightness_control" to bri, "color_temp_control" to ct, "color_control" to hue)
        val icons = mapOf("brightness_control" to "mdi:brightness-4", "color_temp_control" to "mdi:thermometer", "color_control" to "mdi:palette")
        bri.onMove = { f -> curBri = (f * 100).roundToInt() }
        fun rebuild() {
            m.actions.removeAllViews()
            if (controls.isEmpty()) return
            if (active !in controls) active = controls[0]
            m.addControl(sliders[active]!!)
            controls.filter { it != active }.forEach { c -> m.addControl(m.button(icons[c]!!) { active = c; rebuild() }, widthDp = m.controlH) }
        }
        m.attachActionsRow()
        p.bind(id) {
            val st = p.state(id)
            val on = Ha.isActive(st)
            val ms = modes(st)
            val list = ArrayList<String>()
            if (card.optBoolean("show_brightness_control") && ms.any { it != "onoff" }) list += "brightness_control"
            if (card.optBoolean("show_color_temp_control") && "color_temp" in ms) list += "color_temp_control"
            if (card.optBoolean("show_color_control") && ms.any { it in setOf("hs", "rgb", "rgbw", "rgbww", "xy") }) list += "color_control"
            if (list != controls) { controls.clear(); controls += list; rebuild() }
            m.actions.visibility = if (controls.isEmpty() || (card.optBoolean("collapsible_controls") && !on)) View.GONE else View.VISIBLE
            val rgb = st?.attrs?.optJSONArray("rgb_color")?.takeIf { it.length() == 3 }
            val lightCol = if (rgb != null && card.optBoolean("use_light_color")) StateColor.lightColor(rgb.optInt(0), rgb.optInt(1), rgb.optInt(2)) else null
            val col = lightCol ?: cfgCol ?: Mush.state("light", "orange")
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, col, if (lightCol != null) 0.25f else 0.2f)
            val b = st?.attrs?.optDouble("brightness", Double.NaN) ?: Double.NaN
            bri.main = lightCol ?: cfgCol ?: Mush.state("light", "orange"); bri.inactive = !on
            bri.set(if (b.isNaN() || !on) 0f else (b / 255.0).toFloat())
            val k = st?.attrs?.optDouble("color_temp_kelvin", Double.NaN) ?: Double.NaN
            val lo = st?.attrs?.optDouble("min_color_temp_kelvin", 2000.0) ?: 2000.0; val hi = st?.attrs?.optDouble("max_color_temp_kelvin", 6500.0) ?: 6500.0
            if (!k.isNaN()) ct.set(((k - lo) / (hi - lo)).toFloat())
            st?.attrs?.optJSONArray("hs_color")?.let { hue.set((it.optDouble(0) / 360.0).toFloat()) }
            val stateTxt = if (on && !b.isNaN()) "${(b / 255.0 * 100).roundToInt()} %" else Ha.stateText(id, st)
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, curBri?.let { "$it %" } ?: stateTxt)
        }
        return m.finish("toggle")
    }
}

object MushroomFanCard : CardType {
    override val types = setOf("custom:mushroom-fan-card")
    override val specs = mapOf("custom:mushroom-fan-card" to """{"keys": ["entity", "name", "icon", "icon_type", "icon_color", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "icon_animation", "show_percentage_control", "show_oscillate_control", "show_direction_control", "collapsible_controls"],
        "partial": {"icon_animation": {"en": "Icon does not spin", "de": "Symbol dreht sich nicht"}}}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, card.optBoolean("show_percentage_control") || card.optBoolean("show_oscillate_control") || card.optBoolean("show_direction_control"))
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Mush.color(card.optString("icon_color")) ?: Mush.state("fan", "green")
        val pct = MushSlider(m.ctx) { f -> p.callEntity("fan.set_percentage", id, JSONObject().put("percentage", (f * 100).roundToInt())) }.apply { main = col }
        val osc = m.button("mdi:arrow-oscillating") { p.callEntity("fan.oscillate", id, JSONObject().put("oscillating", p.state(id)?.attrs?.optBoolean("oscillating") != true)) }
        val dir = m.button("mdi:rotate-right") { p.callEntity("fan.set_direction", id, JSONObject().put("direction", if (p.state(id)?.attrs?.optString("direction") == "forward") "reverse" else "forward")) }
        if (card.optBoolean("show_percentage_control")) m.addControl(pct)
        if (card.optBoolean("show_oscillate_control")) m.addControl(osc, widthDp = m.controlH)
        if (card.optBoolean("show_direction_control")) m.addControl(dir, widthDp = m.controlH)
        if (m.actions.childCount > 0) m.attachActionsRow()
        p.bind(id) {
            val st = p.state(id); val on = Ha.isActive(st)
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, col)
            val pc = st?.attrs?.optDouble("percentage", Double.NaN) ?: Double.NaN
            pct.disabled = st == null || st.state == "unavailable"
            pct.inactive = !on; pct.set(if (pc.isNaN() || !on) 0f else (pc / 100).toFloat())
            osc.tint(if (st?.attrs?.optBoolean("oscillating") == true) col else null)
            dir.setIcon(if (st?.attrs?.optString("direction") == "reverse") "mdi:rotate-left" else "mdi:rotate-right")
            m.actions.visibility = if (m.actions.childCount == 0 || (card.optBoolean("collapsible_controls") && !on)) View.GONE else View.VISIBLE
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, if (on && !pc.isNaN()) "${pc.roundToInt()} %" else Ha.stateText(id, st))
        }
        return m.finish("toggle")
    }
}

object MushroomCoverCard : CardType {
    override val types = setOf("custom:mushroom-cover-card")
    override val specs = mapOf("custom:mushroom-cover-card" to """{"keys": ["entity", "name", "icon", "icon_type", "icon_color", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "show_buttons_control", "show_position_control", "show_tilt_position_control"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, card.optBoolean("show_buttons_control") || card.optBoolean("show_position_control") || card.optBoolean("show_tilt_position_control"))
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Theme.parse("rgb(var(--mush-rgb-state-cover-open))") ?: Mush.color("blue")!!
        // Mushroom 5.4.0: icon_color colors icon and sliders only while open/opening (_computeColor)
        val cfgCol = Mush.color(card.optString("icon_color"))
        val list = ArrayList<String>()
        if (card.optBoolean("show_buttons_control")) list += "buttons_control"
        if (card.optBoolean("show_position_control")) list += "position_control"
        if (card.optBoolean("show_tilt_position_control")) list += "tilt_position_control"
        var active = list.firstOrNull() ?: ""
        val btnOpen = m.button("mdi:arrow-up") { p.callEntity("cover.open_cover", id) }
        val btnStop = m.button("mdi:stop") { p.callEntity("cover.stop_cover", id) }
        val btnClose = m.button("mdi:arrow-down") { p.callEntity("cover.close_cover", id) }
        val pos = MushSlider(m.ctx) { f -> p.callEntity("cover.set_cover_position", id, JSONObject().put("position", (f * 100).roundToInt())) }.apply { main = col }
        val tilt = MushSlider(m.ctx) { f -> p.callEntity("cover.set_cover_tilt_position", id, JSONObject().put("tilt_position", (f * 100).roundToInt())) }.apply { main = col }
        val icons = mapOf("buttons_control" to "mdi:gesture-tap-button", "position_control" to "mdi:gesture-swipe-horizontal", "tilt_position_control" to "mdi:arrow-top-right-bottom-left")
        fun rebuild() {
            m.actions.removeAllViews()
            when (active) {
                "buttons_control" -> listOf(btnOpen, btnStop, btnClose).forEach { b -> (b.parent as? android.view.ViewGroup)?.removeView(b); m.addControl(b) }
                "position_control" -> { (pos.parent as? android.view.ViewGroup)?.removeView(pos); m.addControl(pos) }
                "tilt_position_control" -> { (tilt.parent as? android.view.ViewGroup)?.removeView(tilt); m.addControl(tilt) }
            }
            list.filter { it != active }.forEach { c -> m.addControl(m.button(icons[c]!!) { active = c; rebuild() }, widthDp = m.controlH) }
        }
        if (list.isNotEmpty()) { rebuild(); m.attachActionsRow() }
        p.bind(id) {
            val st = p.state(id)
            val s = st?.state ?: "unavailable"
            val on = s in setOf("open", "opening", "closing")
            val cur = if (cfgCol != null && (s == "open" || s == "opening")) cfgCol else col
            pos.main = cur; tilt.main = cur
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, cur)
            val cp = st?.attrs?.optDouble("current_position", Double.NaN) ?: Double.NaN
            pos.disabled = s == "unavailable"; tilt.disabled = pos.disabled
            if (!cp.isNaN()) pos.set((cp / 100).toFloat())
            st?.attrs?.optDouble("current_tilt_position", Double.NaN)?.takeIf { !it.isNaN() }?.let { tilt.set((it / 100).toFloat()) }
            btnOpen.setEnabledLook(s != "open" && s != "opening" && s != "unavailable" || cp < 100)
            btnClose.setEnabledLook(s != "closed" && s != "closing" && s != "unavailable")
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st) + if (!cp.isNaN() && s == "open") " · ${cp.roundToInt()} %" else "")
        }
        return m.finish("toggle")
    }
}

object MushroomClimateCard : CardType {
    override val types = setOf("custom:mushroom-climate-card")
    override val specs = mapOf("custom:mushroom-climate-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "show_temperature_control", "hvac_modes", "collapsible_controls"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, card.optBoolean("show_temperature_control") || (card.optJSONArray("hvac_modes")?.length() ?: 0) > 0)
    private val MODE = mapOf("auto" to "green", "heat_cool" to "green", "idle" to "disabled", "heat" to "deep-orange", "cool" to "blue", "dry" to "orange", "fan_only" to "teal", "off" to "disabled")
    private val MODE_ICON = mapOf("auto" to "mdi:thermostat-auto", "heat_cool" to "mdi:sun-snowflake-variant", "heat" to "mdi:fire", "cool" to "mdi:snowflake",
        "dry" to "mdi:water-percent", "fan_only" to "mdi:fan", "off" to "mdi:power")
    fun modeColor(m: String) = Mush.state("climate-${m.replace('_', '-')}", MODE[m] ?: "grey")
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val modesCfg = card.optJSONArray("hvac_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val temp = MushNumber(m.ctx) { v -> p.callEntity("climate.set_temperature", id, JSONObject().put("temperature", v)) }
        val modeBtns = modesCfg.associateWith { md -> m.button(MODE_ICON[md] ?: "mdi:thermostat") { p.callEntity("climate.set_hvac_mode", id, JSONObject().put("hvac_mode", md)) } }
        var showModes = !card.optBoolean("show_temperature_control") && modesCfg.isNotEmpty()
        fun rebuild() {
            m.actions.removeAllViews()
            if (!showModes && card.optBoolean("show_temperature_control")) {
                // Temperaturregler (input-number, Breite 3 × Höhe) links in einer füllenden Gruppe
                (temp.parent as? android.view.ViewGroup)?.removeView(temp)
                m.addControl(FrameLayout(m.ctx).apply { addView(temp, FrameLayout.LayoutParams(m.ctx.dpi(m.controlH * 3), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START)) })
                if (modesCfg.isNotEmpty()) m.addControl(m.button("mdi:thermostat") { showModes = true; rebuild() }, widthDp = m.controlH)
            } else {
                modeBtns.values.forEach { b -> (b.parent as? android.view.ViewGroup)?.removeView(b); m.addControl(b) }
                if (card.optBoolean("show_temperature_control")) m.addControl(m.button("mdi:thermometer") { showModes = false; rebuild() }, widthDp = m.controlH)
            }
        }
        if (card.optBoolean("show_temperature_control") || modesCfg.isNotEmpty()) { rebuild(); m.attachActionsRow() }
        p.bind(id) {
            val st = p.state(id); val s = st?.state ?: "unavailable"
            val on = s != "off" && s != "unavailable"
            val a = st?.attrs ?: JSONObject()
            val action = a.optString("hvac_action")
            val c = when (action) { "heating" -> modeColor("heat"); "cooling" -> modeColor("cool"); "drying" -> modeColor("dry"); "fan" -> modeColor("fan_only"); else -> modeColor(s) }
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, c)
            // Badge nach hvac_action (climate-card renderBadge)
            if (s != "unavailable") { if (action.isNotEmpty() && action != "off") m.setBadge(mapOf("cooling" to "mdi:snowflake", "drying" to "mdi:water-percent",
                "heating" to "mdi:fire", "idle" to "mdi:clock-outline", "fan" to "mdi:fan")[action] ?: "mdi:power",
                when (action) { "heating" -> modeColor("heat"); "cooling" -> modeColor("cool"); "drying" -> modeColor("dry"); "fan" -> modeColor("fan_only"); else -> modeColor("idle") })
                else m.setBadge(null, 0) }
            temp.step = a.optDouble("target_temp_step", if (a.optString("temperature_unit") == "°F") 1.0 else 0.5)
            temp.min = a.optDouble("min_temp", 7.0); temp.max = a.optDouble("max_temp", 35.0)
            temp.show(a.optDouble("temperature", Double.NaN))
            temp.color = if (s != "unavailable") C.TEXT else Mush.disabled
            modeBtns.forEach { (md, b) -> b.tint(if (md == s) modeColor(md) else null) }
            m.actions.visibility = if (m.actions.childCount == 0 || (card.optBoolean("collapsible_controls") && !on)) View.GONE else View.VISIBLE
            val hum = a.optDouble("current_humidity", Double.NaN)
            val stTxt = Ha.stateText(id, st) + if (!hum.isNaN()) " · ${hum.roundToInt()} %" else ""
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, stTxt)
        }
        return m.finish()
    }
}

object MushroomMediaPlayerCard : CardType {
    override val types = setOf("custom:mushroom-media-player-card")
    override val specs = mapOf("custom:mushroom-media-player-card" to """{"keys": ["entity", "name", "icon", "icon_type", "icon_color", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "use_media_info", "use_media_artwork", "show_volume_level", "media_controls", "volume_controls", "collapsible_controls"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, (card.optJSONArray("media_controls")?.length() ?: 0) + (card.optJSONArray("volume_controls")?.length() ?: 0) > 0)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Mush.color(card.optString("icon_color")) ?: Mush.state("media-player", "indigo")
        fun list(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val media = list("media_controls"); val vol = list("volume_controls")
        val btns = LinkedHashMap<String, MushButton>()
        for (c in media) btns[c] = when (c) {
            "on_off" -> m.button("mdi:power") { p.toggle(id) }
            "shuffle" -> m.button("mdi:shuffle") { p.callEntity("media_player.shuffle_set", id, JSONObject().put("shuffle", p.state(id)?.attrs?.optBoolean("shuffle") != true)) }
            "previous" -> m.button("mdi:skip-previous") { p.callEntity("media_player.media_previous_track", id) }
            "play_pause_stop" -> m.button("mdi:play-pause") { p.callEntity("media_player.media_play_pause", id) }
            "next" -> m.button("mdi:skip-next") { p.callEntity("media_player.media_next_track", id) }
            "repeat" -> m.button("mdi:repeat") { val r = p.state(id)?.attrs?.optString("repeat")
                p.callEntity("media_player.repeat_set", id, JSONObject().put("repeat", when (r) { "off" -> "all"; "all" -> "one"; else -> "off" })) }
            else -> continue
        }
        val volSlider = MushSlider(m.ctx) { f -> p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", f.toDouble())) }.apply { main = col }
        val volBtns = LinkedHashMap<String, MushButton>()
        if ("volume_mute" in vol) volBtns["mute"] = m.button("mdi:volume-high") { p.callEntity("media_player.volume_mute", id, JSONObject().put("is_volume_muted", p.state(id)?.attrs?.optBoolean("is_volume_muted") != true)) }
        if ("volume_buttons" in vol) { volBtns["down"] = m.button("mdi:volume-minus") { p.callEntity("media_player.volume_down", id) }
            volBtns["up"] = m.button("mdi:volume-plus") { p.callEntity("media_player.volume_up", id) } }
        var showVol = media.isEmpty()
        fun rebuild() {
            m.actions.removeAllViews()
            fun add(v: View, w: Int? = null) { (v.parent as? android.view.ViewGroup)?.removeView(v); m.addControl(v, widthDp = w) }
            if (!showVol && btns.isNotEmpty()) {
                btns.values.forEach { add(it) }
                if (vol.isNotEmpty()) add(m.button("mdi:volume-high") { showVol = true; rebuild() }, m.controlH)
            } else {
                if ("volume_set" in vol) add(volSlider)
                volBtns.values.forEach { add(it, m.controlH) }
                if (btns.isNotEmpty()) add(m.button("mdi:play-pause") { showVol = false; rebuild() }, m.controlH)
            }
        }
        if (media.isNotEmpty() || vol.isNotEmpty()) { rebuild(); m.attachActionsRow() }
        p.bind(id) {
            val st = p.state(id); val a = st?.attrs ?: JSONObject(); val s = st?.state ?: "unavailable"
            val on = s !in setOf("off", "unavailable", "unknown", "standby")
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, col)
            btns["play_pause_stop"]?.setIcon(if (s == "playing") "mdi:pause" else "mdi:play")
            // Sichtbarkeit wie computeMediaControls (media-player-card/utils.ts): Zustand und supported_features
            val f = a.optInt("supported_features", 0)
            val pp = s == "playing" || s == "paused" || a.optBoolean("assumed_state")
            fun vis(b: Boolean) = if (b) View.VISIBLE else View.GONE
            btns["on_off"]?.visibility = vis(if (s == "off") f and 128 != 0 else f and 256 != 0)
            btns["shuffle"]?.visibility = vis(pp && f and 32768 != 0)
            btns["previous"]?.visibility = vis(pp && f and 16 != 0)
            btns["next"]?.visibility = vis(pp && f and 32 != 0)
            btns["repeat"]?.visibility = vis(pp && f and 262144 != 0)
            btns["play_pause_stop"]?.visibility = vis((s == "playing" && f and (1 or 4096) != 0) || ((s == "paused" || s == "idle") && f and 16384 != 0)
                || (s == "on" && f and (16384 or 1) != 0) || a.optBoolean("assumed_state"))
            btns["play_pause_stop"]?.setIcon(when { s == "on" -> "mdi:play-pause"; s != "playing" -> "mdi:play"; f and 1 != 0 -> "mdi:pause"; else -> "mdi:stop" })
            btns["shuffle"]?.setIcon(if (a.optBoolean("shuffle")) "mdi:shuffle" else "mdi:shuffle-disabled")
            btns["repeat"]?.setIcon(when (a.optString("repeat")) { "all" -> "mdi:repeat"; "one" -> "mdi:repeat-once"; else -> "mdi:repeat-off" })
            volBtns["mute"]?.setIcon(if (a.optBoolean("is_volume_muted")) "mdi:volume-off" else "mdi:volume-high")
            volSlider.inactive = !on; volSlider.set(a.optDouble("volume_level", 0.0).toFloat())
            m.actions.visibility = if (m.actions.childCount == 0 || (card.optBoolean("collapsible_controls") && !on)) View.GONE else View.VISIBLE
            val title = a.optString("media_title").ifEmpty { null }
            var name = Ha.cardName(card, "name", st, id) ?: id
            var stTxt = Ha.stateText(id, st)
            if (card.optBoolean("use_media_info") && title != null && on) { name = title; stTxt = a.optString("media_artist").ifEmpty { a.optString("app_name").ifEmpty { stTxt } } }
            if (card.optBoolean("show_volume_level") && a.has("volume_level")) stTxt += " · ${(a.optDouble("volume_level") * 100).roundToInt()} %"
            m.bindInfo(st, name, stTxt)
        }
        return m.finish()
    }
}

object MushroomLockCard : CardType {
    override val types = setOf("custom:mushroom-lock-card")
    override val specs = mapOf("custom:mushroom-lock-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, true)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val lockB = m.button("mdi:lock") { p.callEntity("lock.lock", id) }
        val unlockB = m.button("mdi:lock-open") { p.callEntity("lock.unlock", id) }
        val openB = m.button("mdi:door-open") { p.callEntity("lock.open", id) }
        m.addControl(lockB); m.addControl(unlockB); m.addControl(openB); m.attachActionsRow()
        p.bind(id) {
            val st = p.state(id); val s = st?.state ?: "unavailable"
            val c = when (s) { "locked" -> Mush.state("lock-locked", "green"); "unlocked", "open" -> Mush.state("lock-unlocked", "red")
                "locking", "unlocking", "opening" -> Mush.state("lock-pending", "orange"); else -> Mush.state("lock", "blue") }
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), s != "unavailable", c)
            lockB.visibility = if (s == "unlocked" || s == "open" || s == "jammed") View.VISIBLE else View.GONE
            unlockB.visibility = if (s == "locked") View.VISIBLE else View.GONE
            openB.visibility = if ((st?.attrs?.optInt("supported_features", 0) ?: 0) and 1 != 0 && s != "open") View.VISIBLE else View.GONE
            listOf(lockB, unlockB, openB).forEach { it.setEnabledLook(s !in setOf("locking", "unlocking", "opening", "unavailable")) }
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

object MushroomAlarmCard : CardType {
    override val types = setOf("custom:mushroom-alarm-control-panel-card")
    override val specs = mapOf("custom:mushroom-alarm-control-panel-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "states"],
        "partial": {"code": {"en": "Codes are entered in the more-info dialog", "de": "Code wird im Detaildialog eingegeben"}}}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, true)
    private val SVC = mapOf("disarmed" to "alarm_disarm", "armed_away" to "alarm_arm_away", "armed_home" to "alarm_arm_home", "armed_night" to "alarm_arm_night",
        "armed_vacation" to "alarm_arm_vacation", "armed_custom_bypass" to "alarm_arm_custom_bypass")
    private val ICON = mapOf("disarmed" to "mdi:shield-off-outline", "armed_away" to "mdi:shield-lock-outline", "armed_home" to "mdi:shield-home-outline",
        "armed_night" to "mdi:shield-moon-outline", "armed_vacation" to "mdi:shield-airplane-outline", "armed_custom_bypass" to "mdi:shield-half-full")
    fun stateColor(s: String) = when (s.substringBefore('_')) { "disarmed" -> Mush.state("alarm-disarmed", "blue"); "armed" -> Mush.state("alarm-armed", "green")
        "triggered" -> Mush.state("alarm-triggered", "red"); "unavailable" -> Mush.color("orange")!!; else -> Mush.color("grey")!! }
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val states = card.optJSONArray("states")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("armed_home", "armed_away")
        val disarm = m.button(ICON["disarmed"]!!) { p.callEntity("alarm_control_panel.alarm_disarm", id) }
        val arms = states.associateWith { s -> m.button(ICON[s] ?: "mdi:shield") { SVC[s]?.let { p.callEntity("alarm_control_panel.$it", id) } } }
        m.addControl(disarm); arms.values.forEach { m.addControl(it) }; m.attachActionsRow()
        p.bind(id) {
            val st = p.state(id); val s = st?.state ?: "unavailable"
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), true, stateColor(s))
            val disarmed = s == "disarmed"
            disarm.visibility = if (disarmed) View.GONE else View.VISIBLE
            arms.values.forEach { it.visibility = if (disarmed) View.VISIBLE else View.GONE }
            (listOf(disarm) + arms.values).forEach { it.setEnabledLook(s != "unavailable") }
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

object MushroomSelectCard : CardType {
    override val types = setOf("custom:mushroom-select-card")
    override val specs = mapOf("custom:mushroom-select-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "icon_color"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, true)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Mush.color(card.optString("icon_color")) ?: Mush.state("select", "blue")
        // mushroom-select-option-control: Auswahlfeld (Fläche Text 5 %, Radius 12) mit Pfeil
        val box = LinearLayout(m.ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = m.ctx.dpf(12f); setColor(Mush.faint) }; setPadding(m.ctx.dpi(12), 0, m.ctx.dpi(8), 0) }
        val tv = TextView(m.ctx).apply { textSize = 14f; setTextColor(C.TEXT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        box.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(IconView(m.ctx, 24, false).apply { set("mdi:menu-down", C.TEXT, false) })
        box.setOnClickListener { Bubble.openSelect(JSONObject().put("name", card.optString("name")), id, p) }
        m.addControl(box); m.attachActionsRow()
        p.bind(id) {
            val st = p.state(id)
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), st != null && st.state != "unavailable", col)
            tv.text = Ha.stateText(id, st)
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

object MushroomNumberCard : CardType {
    override val types = setOf("custom:mushroom-number-card")
    override val specs = mapOf("custom:mushroom-number-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "icon_color", "display_mode"],
        "values": {"display_mode": {"allowed": ["slider", "buttons", "default"]}}}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, true)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Mush.color(card.optString("icon_color")) ?: Mush.state("number", "blue")
        val svc = if (Ha.domain(id) == "input_number") "input_number.set_value" else "number.set_value"
        var lo = 0.0; var hi = 100.0; var step = 1.0
        val buttons = card.optString("display_mode").let { if (it.isEmpty() || it == "default") p.state(id)?.attrs?.optString("mode") == "box" else it == "buttons" }
        val slider = MushSlider(m.ctx) { f -> val v = (Math.round((lo + f * (hi - lo)) / step) * step).coerceIn(lo, hi); p.callEntity(svc, id, JSONObject().put("value", v)) }.apply { main = col }
        val num = MushNumber(m.ctx) { v -> p.callEntity(svc, id, JSONObject().put("value", v)) }
        if (buttons) m.addControl(num) else m.addControl(slider)
        m.attachActionsRow()
        var moving: Float? = null
        slider.onMove = { f -> moving = f; val st = p.state(id); val u = st?.attrs?.optString("unit_of_measurement").orEmpty()
            m.secondary.text = Ha.fmtNum((Math.round((lo + f * (hi - lo)) / step) * step).toString()) + if (u.isNotEmpty()) " $u" else "" }
        p.bind(id) {
            val st = p.state(id); val a = st?.attrs ?: JSONObject()
            lo = a.optDouble("min", 0.0); hi = a.optDouble("max", 100.0); step = a.optDouble("step", 1.0).takeIf { it > 0 } ?: 1.0
            num.min = lo; num.max = hi; num.step = step
            val v = st?.state?.toDoubleOrNull() ?: Double.NaN
            slider.disabled = st == null || st.state == "unavailable"
            num.show(v); if (!v.isNaN() && hi > lo) slider.set(((v - lo) / (hi - lo)).toFloat())
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), st != null && st.state != "unavailable", col)
            moving = null
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

object MushroomHumidifierCard : CardType {
    override val types = setOf("custom:mushroom-humidifier-card")
    override val specs = mapOf("custom:mushroom-humidifier-card" to """{"keys": ["entity", "name", "icon", "icon_type", "icon_color", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "show_target_humidity_control", "collapsible_controls"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, card.optBoolean("show_target_humidity_control"))
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Mush.color(card.optString("icon_color")) ?: Mush.state("humidifier", "purple")
        var lo = 0.0; var hi = 100.0
        val slider = MushSlider(m.ctx) { f -> p.callEntity("humidifier.set_humidity", id, JSONObject().put("humidity", (lo + f * (hi - lo)).roundToInt())) }.apply { main = col }
        if (card.optBoolean("show_target_humidity_control")) { m.addControl(slider); m.attachActionsRow() }
        p.bind(id) {
            val st = p.state(id); val a = st?.attrs ?: JSONObject(); val on = Ha.isActive(st)
            lo = a.optDouble("min_humidity", 0.0); hi = a.optDouble("max_humidity", 100.0)
            val h = a.optDouble("humidity", Double.NaN)
            slider.inactive = !on; if (!h.isNaN() && hi > lo) slider.set(((h - lo) / (hi - lo)).toFloat())
            m.actions.visibility = if (!card.optBoolean("show_target_humidity_control") || (card.optBoolean("collapsible_controls") && !on)) View.GONE else View.VISIBLE
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, col)
            // wie mushroom humidifier-card: Zustand · Ist-Feuchte (current_humidity), auch wenn aus
            val cur = a.optDouble("current_humidity", Double.NaN)
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st) + if (!cur.isNaN()) " · ${Ha.fmtTrim(cur)} %" else "")
        }
        return m.finish("toggle")
    }
}

object MushroomVacuumCard : CardType {
    override val types = setOf("custom:mushroom-vacuum-card")
    override val specs = mapOf("custom:mushroom-vacuum-card" to """{"keys": ["entity", "name", "icon", "icon_type", "icon_color", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "commands", "icon_animation"],
        "partial": {"icon_animation": {"en": "Icon is not animated", "de": "Symbol ohne Animation"}}}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, (card.optJSONArray("commands")?.length() ?: 0) > 0)
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val col = Mush.color(card.optString("icon_color")) ?: Mush.state("vacuum", "teal")
        val cmds = card.optJSONArray("commands")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val btns = LinkedHashMap<String, MushButton>()
        for (c in cmds) btns[c] = when (c) {
            "on_off" -> m.button("mdi:power") { p.toggle(id) }
            "start_pause" -> m.button("mdi:play-pause") { p.callEntity(if (p.state(id)?.state == "cleaning") "vacuum.pause" else "vacuum.start", id) }
            "stop" -> m.button("mdi:stop") { p.callEntity("vacuum.stop", id) }
            "locate" -> m.button("mdi:map-marker") { p.callEntity("vacuum.locate", id) }
            "clean_spot" -> m.button("mdi:target-variant") { p.callEntity("vacuum.clean_spot", id) }
            "return_home" -> m.button("mdi:home-map-marker") { p.callEntity("vacuum.return_to_base", id) }
            else -> continue
        }
        if (btns.isNotEmpty()) { btns.values.forEach { m.addControl(it) }; m.attachActionsRow() }
        p.bind(id) {
            val st = p.state(id); val s = st?.state ?: "unavailable"
            val on = s in setOf("on", "cleaning", "returning")
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), on, col)
            btns["start_pause"]?.setIcon(if (s == "cleaning") "mdi:pause" else "mdi:play")
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

object MushroomUpdateCard : CardType {
    override val types = setOf("custom:mushroom-update-card")
    override val specs = mapOf("custom:mushroom-update-card" to """{"keys": ["entity", "name", "icon", "icon_type", "layout", "fill_container", "primary_info", "secondary_info", "tap_action", "hold_action", "double_tap_action", "vertical", "hide_icon", "hide_name", "hide_state", "use_entity_picture", "show_buttons_control", "collapsible_controls"]}""")
    override fun defaultSize(card: JSONObject) = Mush.grid(card, card.optBoolean("show_buttons_control"))
    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val m = MushCard(p, card, id)
        val install = m.button("mdi:cellphone-arrow-down") { p.callEntity("update.install", id) }
        val skip = m.button("mdi:debug-step-over") { p.callEntity("update.skip", id) }
        if (card.optBoolean("show_buttons_control")) { m.addControl(install); m.addControl(skip); m.attachActionsRow() }
        p.bind(id) {
            val st = p.state(id); val a = st?.attrs ?: JSONObject(); val s = st?.state ?: "unavailable"
            val installing = a.optBoolean("in_progress")
            val c = when { installing -> Mush.state("update-installing", "blue"); s == "on" -> Mush.state("update-on", "orange"); else -> Mush.state("update-off", "green") }
            m.paintIcon(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), s != "unavailable", c)
            listOf(install, skip).forEach { it.setEnabledLook(s == "on" && !installing) }
            m.actions.visibility = if (!card.optBoolean("show_buttons_control") || (card.optBoolean("collapsible_controls") && s != "on")) View.GONE else View.VISIBLE
            m.bindInfo(st, Ha.cardName(card, "name", st, id) ?: id, Ha.stateText(id, st))
        }
        return m.finish()
    }
}

/** mushroom-title-card: Titel (24/400, Zeile 32) und Untertitel (16/400 sekundär, Zeile 24), Vorlagen, alignment, Abstand 24 12 12. */
object MushroomTitleCard : CardType {
    override val types = setOf("custom:mushroom-title-card")
    override val specs = mapOf("custom:mushroom-title-card" to """{"keys": ["title", "subtitle", "alignment", "title_tap_action", "subtitle_tap_action"],
        "values": {"alignment": {"allowed": ["start", "end", "center", "justify"]}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val g = when (card.optString("alignment")) { "center" -> Gravity.CENTER_HORIZONTAL; "end" -> Gravity.END; else -> Gravity.START }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = g
            setPadding(ctx.dpi(12), ctx.dpi(24), ctx.dpi(12), ctx.dpi(8)) }
        fun tv(size: Float, color: Int, lineDp: Int) = TextView(ctx).apply { textSize = size; setTextColor(color); gravity = g; includeFontPadding = false
            minHeight = ctx.dpi(lineDp); this.gravity = g or Gravity.CENTER_VERTICAL }
        val title = tv(Theme.fs(Theme.raw("mush-title-font-size") ?: "24px", 24f), C.TEXT, 32)
        val sub = tv(Theme.fs(Theme.raw("mush-subtitle-font-size") ?: "16px", 16f), C.DIM, 24)
        if (card.has("title")) { root.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            Templates.render(p, card.optString("title")) { r -> title.text = r.trim() }
            if (card.has("title_tap_action")) attachActions(title, p, JSONObject().put("tap_action", card.optJSONObject("title_tap_action")), null, "none", defHold = "none") }
        title.letterSpacing = -0.288f / 24f
        if (card.has("subtitle")) { root.addView(sub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (card.has("title")) topMargin = ctx.dpi(8) })
            Templates.render(p, card.optString("subtitle")) { r -> sub.text = r.trim() }
            if (card.has("subtitle_tap_action")) attachActions(sub, p, JSONObject().put("tap_action", card.optJSONObject("subtitle_tap_action")), null, "none", defHold = "none") }
        return root
    }
}

/** mushroom-legacy-template-card: wie die Vorlagenkarte (icon/icon_color/primary/secondary/layout als Vorlagen). */
object MushroomLegacyTemplateCard : CardType {
    override val types = setOf("custom:mushroom-legacy-template-card")
    override val specs = mapOf("custom:mushroom-legacy-template-card" to """{"keys": ["entity", "icon", "icon_color", "primary", "secondary", "layout", "fill_container",
        "multiline_secondary", "tap_action", "hold_action", "double_tap_action", "vertical", "badge_icon", "badge_color", "picture"],
        "superfluous": ["entity_id"],
        "partial": {"icon_type": {"en": "Ignored", "de": "Ohne Wirkung"}, "primary_info": {"en": "Ignored", "de": "Ohne Wirkung"}, "secondary_info": {"en": "Ignored", "de": "Ohne Wirkung"}}}""")
    override fun defaultSize(card: JSONObject): SectionGrid.LP = if (card.optString("layout") == "horizontal") SectionGrid.LP(12, 1) else SectionGrid.LP(6, 0)
    override fun create(card: JSONObject, p: Panel): View? = Templates.mushroomTemplate(card, p)
}
