package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-vacuum-card (src/m3-vacuum-card.ts + shared/vacuum.ts): Kopf (Zustandsfarbe, Status-Sensor als Unterzeile,
 * Akku-Pille 30/15), Fortschritt (Welle, nur show_progress), Startknopf 56 (Radius 18, pausiert 28) + 2 Nebenknöpfe 60,
 * Karte (image/camera am Gerät, 360 hoch, Radius 20, Chip Fläche/Zeit), Räume (clean_area), Saugstufe/Wischstufen als
 * Stufenreihe, Hinweis-Chips (Fehler, Wasser, Mopp), Reinigungsmodus-Zeile 48 mit Auswahlblatt.
 * Begleit-Entitäten werden wie im Original über die Entitätsregistrierung am Gerät gefunden.
 */
object M3VacuumCard : CardType {
    override val types = setOf("custom:m3-vacuum-card")
    override val specs = mapOf("custom:m3-vacuum-card" to """{"keys": ["accent_color", "accent_opacity", "active_fill", "animation", "area_entity", "buttons", "buttons_justify", "buttons_stretch", "buttons_wrap", "card_background", "card_version", "child_lock_switch", "cleaning_mode_entity", "collapse_blocks", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "dnd_switch", "empty_mode_entity", "entity", "fold_when_idle", "glass_background", "icon", "layout", "map_entity", "map_fit", "map_height", "map_max_zoom", "map_tap_action", "map_zoom", "max_chips", "mop_intensity_entity", "mop_mode_entity", "name", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "optimistic_timeout", "popup", "progress_area", "progress_entity", "radius", "reminders", "rooms", "scroll_duration", "scroll_on_expand", "secondary_actions", "secondary_text_color", "shape_by_state", "show_battery", "show_cleaning_mode", "show_fan_speed", "show_map", "show_mop_intensity", "show_mop_mode", "show_progress", "show_rooms", "show_station_chips", "states", "status_entity", "tap_action", "text_color", "time_entity", "volume_entity"]}""")
    // layout (2.16.0): tile 6×3, compact 6 breit, row/medium 12; sonst volle Karte
    override fun defaultSize(card: JSONObject) = when (card.optString("layout")) { "tile" -> SectionGrid.LP(6, 3); "compact" -> SectionGrid.LP(6, 0); else -> SectionGrid.LP(12, 0) }
    override fun minSize(card: JSONObject) = when (card.optString("layout")) { "tile" -> SectionGrid.LP(4, 2); "compact" -> SectionGrid.LP(4, 0); else -> SectionGrid.LP(6, 0) }

    private const val CLEAN_AREA = 16384
    private val FEAT = mapOf("PAUSE" to 4, "STOP" to 8, "RETURN_HOME" to 16, "FAN_SPEED" to 32, "LOCATE" to 512, "START" to 8192, "CLEAN_AREA" to CLEAN_AREA)
    private val KNOWN = setOf("cleaning", "docked", "paused", "idle", "returning", "error")
    fun activity(s: String?) = when { s == null || s == "unknown" || s == "unavailable" -> "unavailable"; s == "returning_home" -> "returning"; s in KNOWN -> s; else -> "idle" }
    fun color(a: String) = when (a) { "cleaning" -> M3.HOME; "docked" -> M3.OK; "paused" -> M3.SOLAR; "returning" -> M3.MEDIA; "error" -> M3.HEAT; else -> M3.OFF }
    fun supports(sf: Int?, f: String) = sf == null || (sf and FEAT.getValue(f)) != 0
    private val FAN_KEYS = listOf("silent", "quiet", "balanced", "turbo", "max_plus", "max", "custom", "off")
    private val HEALTHY = setOf("ok", "none", "no_error", "No error", "unknown", "unavailable", "")

    class Found { var deviceId: String? = null; var map: String? = null; var mopMode: String? = null; var mopIntensity: String? = null
        var cleaningMode: String? = null; var progress: String? = null; var area: String? = null; var time: String? = null; var status: String? = null
        var dockError: String? = null; var vacuumError: String? = null; var battery: String? = null; var sensors: List<String> = emptyList()
        val binary = HashMap<String, String>()
        val consumables = LinkedHashMap<String, String>(); val resets = HashMap<String, String>(); val switches = LinkedHashMap<String, String>(); val totals = HashMap<String, String>()
        var volume: String? = null; var childLock: String? = null; var dnd: String? = null
        fun all() = listOfNotNull(map, mopMode, mopIntensity, cleaningMode, progress, area, time, status, dockError, vacuumError, battery) + binary.values + sensors + consumables.values + switches.values + totals.values + listOfNotNull(volume, childLock, dnd) }

    private val BINARY = mapOf("mop_attached" to listOf("mop_attached"), "mop_drying" to listOf("mop_drying_status", "mop_drying"),
        "water_shortage" to listOf("water_shortage"), "clean_water_box" to listOf("clean_box_empty", "clean_water_box"),
        "dirty_water_box" to listOf("dirty_box_full", "dirty_water_box"))

    private val CONSUMABLE = linkedMapOf("main_brush" to listOf("main_brush_time_left", "main_brush_left", "main_brush"), "side_brush" to listOf("side_brush_time_left", "side_brush_left", "side_brush"),
        "filter" to listOf("filter_time_left", "filter_left", "filter"), "sensor" to listOf("sensor_time_left", "sensor_dirty_left", "sensor_left"),
        "strainer" to listOf("strainer_time_left", "strainer_left"), "maintenance_brush" to listOf("cleaning_brush_time_left", "maintenance_brush_time_left", "maintenance_brush_left"))
    private val RESET = mapOf("main_brush" to listOf("reset_main_brush_consumable", "reset_main_brush", "main_brush_reset"), "side_brush" to listOf("reset_side_brush_consumable", "reset_side_brush", "side_brush_reset"),
        "filter" to listOf("reset_air_filter_consumable", "reset_filter_consumable", "reset_filter", "filter_reset"), "sensor" to listOf("reset_sensor_consumable", "reset_sensor", "sensor_reset"),
        "strainer" to listOf("reset_strainer_consumable", "reset_strainer", "strainer_reset"), "maintenance_brush" to listOf("reset_cleaning_brush_consumable", "reset_maintenance_brush_consumable", "cleaning_brush_reset"))
    private val SWITCH = linkedMapOf("dust_emptying" to listOf("dust_emptying"), "mop_washing" to listOf("mop_washing"), "mop_drying" to listOf("mop_drying"), "status_indicator" to listOf("status_indicator_light", "status_indicator"))
    private val TOTAL = mapOf("total_time" to listOf("total_cleaning_time"), "total_area" to listOf("total_cleaning_area"), "total_count" to listOf("total_cleaning_count"))

    /** discoverVacuum: Geschwister am selben Gerät (und an der Station mit via_device). */
    fun discover(reg: JSONArray, vac: String, p: Panel): Found {
        val f = Found()
        val rows = (0 until reg.length()).mapNotNull { reg.optJSONObject(it) }
        val own = rows.firstOrNull { it.optString("entity_id") == vac } ?: return f
        val dev = own.optString("device_id").takeIf { it.isNotEmpty() && it != "null" } ?: return f
        f.deviceId = dev
        val sib = rows.filter { it.optString("device_id") == dev && it.isNull("disabled_by") }
        fun suffix(id: String) = id.substringAfter('.')
        fun matches(e: JSONObject, keys: List<String>): Boolean { val tk = e.optString("translation_key"); if (tk.isNotEmpty() && tk != "null" && tk in keys) return true
            val s = suffix(e.optString("entity_id")); return keys.any { s == it || s.endsWith("_$it") } }
        fun inDomain(d: String) = sib.filter { it.optString("entity_id").startsWith("$d.") }
        fun pick(d: String, keys: List<String>) = inDomain(d).firstOrNull { matches(it, keys) }?.optString("entity_id")
        f.map = inDomain("image").firstOrNull()?.optString("entity_id") ?: run {
            val extra = Regex("(^|_)(map_data|map_\\d+|wifi_map(_\\d+)?)$"); val cams = inDomain("camera")
            cams.firstOrNull { val tk = it.optString("translation_key"); if (tk.isNotEmpty() && tk != "null") tk == "map" else suffix(it.optString("entity_id")).let { s -> (s == "map" || s.endsWith("_map")) && !extra.containsMatchIn(s) } }?.optString("entity_id")
                ?: cams.filter { !extra.containsMatchIn(it.optString("translation_key").takeIf { t -> t.isNotEmpty() && t != "null" } ?: suffix(it.optString("entity_id"))) }.singleOrNull()?.optString("entity_id") }
        f.mopMode = pick("select", listOf("mop_mode")); f.mopIntensity = pick("select", listOf("mop_intensity"))
        f.cleaningMode = pick("select", listOf("cleaning_mode"))
        f.progress = pick("sensor", listOf("cleaning_progress")); f.area = pick("sensor", listOf("cleaning_area")); f.time = pick("sensor", listOf("cleaning_time"))
        f.status = pick("sensor", listOf("status")); f.dockError = pick("sensor", listOf("dock_error")); f.vacuumError = pick("sensor", listOf("vacuum_error", "error"))
        for ((k, keys) in BINARY) pick("binary_sensor", keys)?.let { f.binary[k] = it }
        inDomain("binary_sensor").firstOrNull { it.optString("original_device_class") == "battery_charging" || it.optString("device_class") == "battery_charging" }?.let { f.binary["charging"] = it.optString("entity_id") }
        f.battery = inDomain("sensor").firstOrNull { (it.optString("original_device_class").ifEmpty { it.optString("device_class") }) == "battery" }?.optString("entity_id")
        for ((k, keys) in CONSUMABLE) pick("sensor", keys)?.let { f.consumables[k] = it }
        for ((k, keys) in RESET) pick("button", keys)?.let { f.resets[k] = it }
        for ((k, keys) in SWITCH) pick("switch", keys)?.let { f.switches[k] = it }
        for ((k, keys) in TOTAL) pick("sensor", keys)?.let { f.totals[k] = it }
        f.volume = pick("number", listOf("volume")); f.childLock = pick("switch", listOf("child_lock")); f.dnd = pick("switch", listOf("dnd_switch", "do_not_disturb"))
        if (f.battery == null) f.sensors = inDomain("sensor").map { it.optString("entity_id") }
        return f
    }

    /** Fortschrittswelle (wave.ts): gefüllt als Sinus, Rest als gerade Linie, Lücke 8, Strich 6. */
    class WaveBar(ctx: android.content.Context) : View(ctx) {
        var value = 0f; var color = M3.HOME; var amp = 2.4f; var phase = 0f; var running = false; var stroke = 6f
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val path = Path()
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val w = width.toFloat(); val mid = height / 2f
            pnt.strokeWidth = stroke * d; val x = value * w; val end = (x - 4 * d).coerceAtLeast(0f); val rest = (x + 4 * d).coerceAtMost(w)
            if (rest < w - d) { pnt.color = HaUi.alpha(C.TEXT, 0.12f); c.drawLine(rest + 3 * d, mid, w - 3 * d, mid, pnt) }
            if (end > d) { pnt.color = color; path.reset(); val wl = 20 * d; var px = 3 * d
                path.moveTo(px, mid + amp * d * Math.sin((px / wl * 2 * Math.PI + phase)).toFloat())
                while (px < end - 3 * d) { px += d; path.lineTo(px, mid + amp * d * Math.sin((px / wl * 2 * Math.PI + phase)).toFloat()) }
                c.drawPath(path, pnt) }
            if (running && isAttachedToWindow) { phase = IdleAnim.wavePhase(0.12f); IdleAnim.loop(this) }  // ab 3.4.12b5 im Takt
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val vac = M3.str(card, "entity")?.takeIf { it.startsWith("vacuum.") } ?: return null
        val f = M3Frame(p, card)
        var found = Found()
        var optimistic: Pair<String, Long>? = null
        var fanOpt: Pair<String, Long>? = null
        val selOpt = HashMap<String, Pair<String, Long>>()
        val rooms = ArrayList<String>()
        val tokens = HashMap<String, Int>()
        var lastSpeed: String? = null
        fun t(k: String, vararg a: Pair<String, Any>) = M3.t(ctx, k, *a)
        fun optLabel(prefix: String, v: String): String { val k = prefix + v; val s = t(k); return if (s == k) v else s }
        fun ent(key: String, fallback: String?) = M3.str(card, key) ?: fallback
        fun fmt(v: Double) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 1 }.format(v)
        fun num(id: String?) = id?.let { p.state(it)?.state?.toDoubleOrNull() }
        fun sf() = p.state(vac)?.attrs?.let { if (it.has("supported_features")) it.optInt("supported_features") else null }
        fun act(): Pair<String, Boolean> { val real = activity(p.state(vac)?.state)
            optimistic?.let { (a, at) -> if (a != real && System.currentTimeMillis() - at < 70_000) return a to true }; optimistic = null; return real to false }
        fun accent(a: String) = M3.color(card.opt("accent_color")) ?: color(a)
        fun call(svc: String, data: JSONObject = JSONObject()) = p.call("vacuum.$svc", JSONObject().put("entity_id", vac), data)

        lateinit var render: () -> Unit
        fun command(intent: String) {
            val cur = act().first
            optimistic = (when (intent) { "start", "resume" -> "cleaning"; "pause" -> "paused"; "return" -> "returning"; "stop" -> "idle"; else -> cur }) to System.currentTimeMillis()
            render()
            when (intent) { "start", "resume" -> call("start"); "pause" -> call("pause"); "return" -> call("return_to_base"); "stop" -> call("stop") }
            f.postDelayed({ render() }, 70_500)
        }
        fun pillScale(steps: List<Pair<String, String>>, current: String?, enabled: Boolean, onPick: (String) -> Unit): View {
            // Stufenreihe (level-slider): gleich breite Stufen 40 hoch, aktive Stufe Akzent, Rest 7 % Text.
            val ac = accent(act().first)
            return M3Segments(ctx, 40, 4).apply { for ((v, lb) in steps) { val on = v == current
                add(M3Button(ctx, if (on) 12f else 20f, 10f) { if (enabled) onPick(v) }.apply {
                    bind(if (on) ac else M3.tint(C.TEXT, 7f), if (on) M3.on(ac) else C.TEXT, null, lb); label.textSize = 12f; label.maxLines = 1
                    alpha = if (enabled) 1f else 0.4f }) } }
        }
        fun selectRow(entity: String?, labelKey: String, prefix: String, show: Boolean, enabled: Boolean): View? {
            if (!show || entity == null) return null
            val st = p.state(entity) ?: return null
            val opts = st.attrs.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: return null
            val scale = opts.filter { it != "custom" && it != "unknown" }; if (scale.size < 2) return null
            val cur = selOpt[entity]?.takeIf { System.currentTimeMillis() - it.second < 70_000 && it.first != st.state }?.first ?: st.state
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(M3.text(ctx, 12f, 500).apply { text = t(labelKey) + if (cur !in scale) " · ${optLabel(prefix, cur)}" else ""; alpha = 0.7f }, M3.lp().apply { bottomMargin = ctx.dpi(6) })
                addView(pillScale(scale.map { it to optLabel(prefix, it) }, cur, enabled) { v -> selOpt[entity] = v to System.currentTimeMillis(); render()
                    p.call("select.select_option", JSONObject().put("entity_id", entity), JSONObject().put("option", v)) }) }
        }
        fun picker(entity: String) {
            val st = p.state(entity) ?: return
            val opts = st.attrs.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: return
            val cur = selOpt[entity]?.first ?: st.state; val ac = accent(act().first)
            val dlg = M3SheetDialog(p, card, t("vacuum_cleaning_mode"))
            for (o in opts) { val on = o == cur
                dlg.content.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                    background = M3.rounded(if (on) ac else M3.tint(C.TEXT, 6f), 16f, ctx)
                    addView(M3.text(ctx, 15f, if (on) 700 else 400, if (on) M3.on(ac) else C.TEXT).apply { text = optLabel("vacuum_clean_", o) }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (on) addView(IconView(ctx, 20, false).apply { set("mdi:check", M3.on(ac), false) })
                    setOnClickListener { dlg.dismiss(); selOpt[entity] = o to System.currentTimeMillis(); render()
                        p.call("select.select_option", JSONObject().put("entity_id", entity), JSONObject().put("option", o)) }
                }, LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { topMargin = ctx.dpi(6) }) }
            dlg.footerAction(t("vacuum_reset_cancel"), false) { dlg.dismiss() }
            dlg.show()
        }

        val wave = WaveBar(ctx)
        val mapImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = false }
        var mapUrl: String? = null
        render = render@{
            f.removeAllViews()
            val st = p.state(vac)
            if (st == null) { f.add(M3.text(ctx, 13f, 400).apply { text = vac; alpha = 0.6f }); return@render }
            val (a, pending) = act(); val unavailable = a == "unavailable"
            val ac = accent(a); val sfv = sf()
            val name = M3.str(card, "name") ?: st.attrs.optString("friendly_name").ifEmpty { vac }
            // Kopf
            val head = M3Header(ctx)
            val statusId = ent("status_entity", found.status)
            val statusTxt = if (pending) t("vacuum_$a") else statusId?.let { id -> p.state(id)?.takeIf { it.state != "unknown" && it.state != "unavailable" }?.let { Ha.stateText(id, it) } } ?: t("vacuum_$a")
            head.bind(M3.str(card, "icon") ?: when (a) { "error" -> "mdi:robot-vacuum-alert"; "unavailable" -> "mdi:robot-vacuum-off"; else -> "mdi:robot-vacuum" }, ac, 16f, name, statusTxt)
            val rawLvl = st.attrs.opt("battery_level").let { (it as? Number)?.toDouble() } ?: num(found.battery ?: found.sensors.firstOrNull { p.state(it)?.attrs?.optString("device_class") == "battery" })
            val charging = found.binary["charging"]?.let { p.state(it)?.state == "on" } == true || a == "docked"
            // show_battery: always | not_full (nur unter 100 %, Laden egal – Roboter melden am Dock oft dauerhaft „lädt“, 2.17.0 #105) | never
            val lvl = when (card.optString("show_battery", "always")) { "never" -> null; "not_full" -> rawLvl?.takeIf { Math.round(it.toDouble()) < 100 }; else -> rawLvl }
            fun batteryPill(): View? = lvl?.let { lv ->
                val base = if (lv > 40) ac else if (lv > 15) color("paused") else color("error"); val bg = M3.tint(base, 16f)
                val step = (Math.round(lv / 10).toInt().coerceIn(0, 10)) * 10
                val icon = if (charging) "mdi:battery-charging" else if (step >= 100) "mdi:battery" else if (step <= 0) "mdi:battery-outline" else "mdi:battery-$step"
                LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(bg, 15f, ctx)
                    addView(IconView(ctx, 16, false).apply { set(icon, M3.ink(base, bg), false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(4) })
                    addView(M3.text(ctx, 12f, 700, M3.ink(base, bg)).apply { text = "${Math.round(lv)} %" }) } }
            val headTap = { M3.run(p, card.optJSONObject("tap_action"), vac, JSONObject().put("action", if (card.optJSONObject("popup")?.has("content") == true) "popup" else "more-info"), card = card) }
            val layout = card.optString("layout")
            /** Start/Pause/Stopp/Fortsetzen als runder Knopf 68×56 (Radius 28, beschäftigt 18). */
            fun roundPrimary(): View {
                val intent = if (a == "returning" && supports(sfv, "STOP")) "stop" else when (a) { "cleaning" -> if (supports(sfv, "PAUSE")) "pause" else if (supports(sfv, "STOP")) "stop" else "none"
                    "paused" -> if (supports(sfv, "START")) "resume" else "none"; "docked", "idle" -> if (supports(sfv, "START")) "start" else "none"; else -> "none" }
                val busy = a == "cleaning" || a == "returning"
                val enabled = !unavailable && intent != "none"
                return M3Button(ctx, if (busy) 18f else 28f, 14f) { if (enabled) command(intent) }.apply {
                    bind(ac, M3.on(ac), when (intent) { "pause" -> "mdi:pause"; "stop" -> "mdi:stop"; else -> "mdi:play" }, null, 26f)
                    contentDescription = when (intent) { "pause" -> t("vacuum_pause"); "stop" -> t("vacuum_stop"); "resume" -> t("vacuum_resume"); else -> t("vacuum_start") }
                    alpha = if (!enabled) 0.4f else if (pending) 0.62f else 1f }
            }
            fun mapBox(h: Int): View? {
                val mapId = ent("map_entity", found.map) ?: return null
                if (!M3.bool(card, "show_map", true)) return null
                val pic = p.state(mapId)?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() } ?: return null
                (mapImg.parent as? android.view.ViewGroup)?.removeView(mapImg)
                if (pic != mapUrl) { mapUrl = pic; Images.load(pic, mapImg, ctx.dpi(h), false) }
                return FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 5f), 20f, ctx); clipToOutline = true
                    addView(mapImg, FrameLayout.LayoutParams(-1, -1))
                    setOnClickListener { val ta = card.optJSONObject("map_tap_action"); if (ta != null) M3.run(p, ta, mapId, card = card) else M3DetailSheet.open(p, card, mapId) } }
            }
            when (layout) {
                "row" -> {
                    batteryPill()?.let { head.right.addView(it, LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginEnd = ctx.dpi(8) }) }
                    head.right.addView(roundPrimary(), LinearLayout.LayoutParams(ctx.dpi(68), ctx.dpi(56)))
                    head.minimumHeight = ctx.dpi(56)
                    head.setOnClickListener { headTap() }
                    f.add(head); f.unavailableLook(false); return@render
                }
                "tile" -> {
                    val well = IconView(ctx, 24, false).apply { gravity = Gravity.CENTER; background = M3.rounded(M3.tint(ac, card.optDouble("accent_opacity", 16.0).toFloat()), 16f, ctx)
                        set(M3.str(card, "icon") ?: when (a) { "error" -> "mdi:robot-vacuum-alert"; "unavailable" -> "mdi:robot-vacuum-off"; else -> "mdi:robot-vacuum" }, ac, false) }
                    val top = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(well, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44))); addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        batteryPill()?.let { addView(it, LinearLayout.LayoutParams(-2, ctx.dpi(30))) } }
                    val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 16f, 600, lines = 2).apply { text = name })
                        addView(M3.text(ctx, 13f, 400, lines = 2).apply { text = statusTxt; alpha = 0.65f }) }
                    val bottom = LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                        addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ctx.dpi(8) })
                        addView(roundPrimary(), LinearLayout.LayoutParams(ctx.dpi(68), ctx.dpi(56))) }
                    val tile = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; minimumHeight = ctx.dpi(140)
                        addView(top); addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f).apply { topMargin = ctx.dpi(12) }); addView(bottom)
                        setOnClickListener { headTap() } }
                    f.add(tile, LinearLayout.LayoutParams(-1, -1)); f.unavailableLook(false); return@render
                }
                "compact" -> {
                    head.bind(M3.str(card, "icon") ?: when (a) { "error" -> "mdi:robot-vacuum-alert"; "unavailable" -> "mdi:robot-vacuum-off"; else -> "mdi:robot-vacuum" }, ac, 16f, name,
                        lvl?.let { "${Math.round(it)} % · $statusTxt" } ?: statusTxt)
                    head.setOnClickListener { headTap() }
                    f.add(head)
                    // verbundene Knopfgruppe (M3 Expressive): außen rund 24, innen 8, 2 dp Abstand
                    val intent = when (a) { "cleaning" -> if (supports(sfv, "PAUSE")) "pause" else "none"; "paused" -> if (supports(sfv, "START")) "resume" else "none"
                        "docked", "idle" -> if (supports(sfv, "START")) "start" else "none"; else -> "none" }
                    val btns = ArrayList<Triple<String, Boolean, () -> Unit>>()
                    btns += Triple(if (intent == "pause") "mdi:pause" else "mdi:play", !unavailable && intent != "none") { command(intent) }
                    if (supports(sfv, "STOP")) btns += Triple("mdi:stop", !unavailable && a != "docked") { command("stop") }
                    if (supports(sfv, "RETURN_HOME")) btns += Triple("mdi:home-import-outline", !unavailable && a != "docked" && a != "returning") { command("return") }
                    val busy = a == "cleaning" || a == "returning"
                    val group = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; alpha = if (pending) 0.62f else 1f }
                    btns.forEachIndexed { i, (icon, en, run) ->
                        val main = i == 0
                        val r = ctx.dpf(24f); val r8 = ctx.dpf(if (main && busy) 12f else 8f)
                        val l = if (i == 0 && !(main && busy)) r else r8; val rr = if (i == btns.size - 1) r else if (main && busy) r8 else ctx.dpf(8f)
                        val bg = if (main) ac else M3.tint(ac, 14f)
                        val v = FrameLayout(ctx).apply {
                            background = android.graphics.drawable.GradientDrawable().apply { setColor(bg); cornerRadii = floatArrayOf(l, l, rr, rr, rr, rr, l, l) }
                            addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(icon, if (main) M3.on(ac) else ac, false); alpha = if (en || main) 1f else 0.38f }, FrameLayout.LayoutParams(-1, -1))
                            if (main && !en) alpha = 0.5f
                            setOnClickListener { if (en) run() } }
                        group.addView(v, LinearLayout.LayoutParams(0, ctx.dpi(48), 1f).apply { if (i > 0) marginStart = ctx.dpi(2) })
                    }
                    f.add(group); f.unavailableLook(false); return@render
                }
                "medium" -> {
                    batteryPill()?.let { head.right.addView(it, LinearLayout.LayoutParams(-2, ctx.dpi(30))) }
                    head.setOnClickListener { headTap() }
                    f.add(head)
                    val mb = mapBox(150)
                    val body = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = if (mb == null) Gravity.END else Gravity.TOP }
                    mb?.let { body.addView(it, LinearLayout.LayoutParams(0, ctx.dpi(150), 1f).apply { marginEnd = ctx.dpi(12) }) }
                    val acts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(roundPrimary(), LinearLayout.LayoutParams(ctx.dpi(68), ctx.dpi(56)))
                        if (a != "docked" && supports(sfv, "RETURN_HOME")) addView(M3Button(ctx, 28f, 14f) { if (!unavailable) command("return") }.apply {
                            bind(M3.tint(ac, 8f), ac, "mdi:home-import-outline"); alpha = if (unavailable) 0.4f else 1f; contentDescription = t("vacuum_return") },
                            LinearLayout.LayoutParams(ctx.dpi(68), ctx.dpi(56)).apply { topMargin = ctx.dpi(12) }) }
                    body.addView(acts)
                    f.add(body); f.unavailableLook(false); return@render
                }
            }
            batteryPill()?.let { head.right.addView(it, LinearLayout.LayoutParams(-2, ctx.dpi(30))) }
            head.setOnClickListener { headTap() }
            f.add(head)
            // Fortschritt
            if (M3.bool(card, "show_progress", false) && (a == "cleaning" || a == "paused")) {
                val area = num(ent("area_entity", found.area)); val prog = num(ent("progress_entity", found.progress))
                val total = card.optDouble("progress_area", Double.NaN)
                val (v, est) = when { prog != null -> (prog / 100).coerceIn(0.0, 1.0) to false; area != null && !total.isNaN() && total > 0 -> (area / total).coerceIn(0.0, 1.0) to true; else -> null to false }
                if (v != null) {
                    wave.value = v.toFloat(); wave.color = ac; wave.amp = if (a == "paused") 0f else 2.4f; wave.running = a == "cleaning" && M3.bool(card, "animation", true); wave.invalidate()
                    (wave.parent as? android.view.ViewGroup)?.removeView(wave)
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(wave, LinearLayout.LayoutParams(-1, ctx.dpi(16)))
                        addView(LinearLayout(ctx).apply {
                            addView(M3.text(ctx, 11f, 400).apply { alpha = 0.7f; text = if (est && area != null) "${fmt(area)} / ${fmt(total)} m²" else "" }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(M3.text(ctx, 11f, 700).apply { text = "${if (est) "~" else ""}${Math.round(v * 100)} %" }) }, M3.lp().apply { topMargin = ctx.dpi(6) }) })
                }
            }
            // Startreihe
            val collapsed = false
            if (!collapsed) {
                val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
                val fg = M3.on(ac)
                if (rooms.isNotEmpty()) {
                    row.addView(M3Button(ctx, 18f, 12f) { if (!unavailable) { optimistic = "cleaning" to System.currentTimeMillis()
                        p.call("vacuum.clean_area", JSONObject().put("entity_id", vac), JSONObject().put("cleaning_area_id", JSONArray(rooms.toList()))); rooms.clear(); render() } }.apply {
                        bind(ac, fg, "mdi:play", if (rooms.size == 1) t("vacuum_clean_one_room") else t("vacuum_clean_rooms").replace("{n}", rooms.size.toString()))
                        label.textSize = 15f; label.typeface = Theme.typeface(700) }, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f))
                    row.addView(M3Button(ctx, 26f, 14f) { rooms.clear(); render() }.apply { bind(M3.tint(ac, 8f), ac, "mdi:close") }, LinearLayout.LayoutParams(ctx.dpi(60), ctx.dpi(56)).apply { marginStart = ctx.dpi(8) })
                } else {
                    val intent = when (a) { "cleaning" -> if (supports(sfv, "PAUSE")) "pause" else if (supports(sfv, "STOP")) "stop" else "none"
                        "paused" -> if (supports(sfv, "START")) "resume" else "none"; "docked", "idle" -> if (supports(sfv, "START")) "start" else "none"; else -> "none" }
                    val label = when (intent) { "pause" -> t("vacuum_pause"); "stop" -> t("vacuum_stop"); "resume" -> t("vacuum_resume"); else -> t("vacuum_start") }
                    val icon = when (intent) { "pause" -> "mdi:pause"; "stop" -> "mdi:stop"; else -> "mdi:play" }
                    val enabled = !unavailable && intent != "none"
                    row.addView(M3Button(ctx, if (a == "paused") 28f else 18f, 12f) { if (enabled) command(intent) }.apply {
                        bind(ac, fg, icon, label); this.label.textSize = 15f; this.label.typeface = Theme.typeface(700)
                        alpha = if (!enabled) 0.4f else if (pending) 0.62f else 1f }, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f))
                    val sec = card.optJSONArray("secondary_actions")?.let { s -> (0 until s.length()).map { s.optString(it) } } ?: listOf("return_to_base", "locate")
                    for (s in sec.filter { when (it) { "return_to_base" -> supports(sfv, "RETURN_HOME"); "locate" -> supports(sfv, "LOCATE"); "stop" -> supports(sfv, "STOP"); "rooms" -> false; else -> true } }.take(2)) {
                        val ic = when (s) { "return_to_base" -> "mdi:home-import-outline"; "locate" -> "mdi:map-marker-radius-outline"; else -> "mdi:stop" }
                        row.addView(M3Button(ctx, 26f, 14f) { if (!unavailable) when (s) { "return_to_base" -> command("return"); "stop" -> command("stop"); else -> call("locate") } }.apply {
                            bind(M3.tint(ac, 8f), ac, ic); alpha = if (unavailable) 0.4f else 1f
                            contentDescription = t(when (s) { "return_to_base" -> "vacuum_return"; "locate" -> "vacuum_locate"; else -> "vacuum_stop" }) },
                            LinearLayout.LayoutParams(ctx.dpi(60), ctx.dpi(56)).apply { marginStart = ctx.dpi(8) })
                    }
                }
                f.add(row)
            }
            // Karte
            val mapId = ent("map_entity", found.map)
            if (M3.bool(card, "show_map", true) && mapId != null) p.state(mapId)?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() }?.let { pic ->
                val h = card.optInt("map_height", 360)
                (mapImg.parent as? android.view.ViewGroup)?.removeView(mapImg)
                if (pic != mapUrl) { mapUrl = pic; Images.load(pic, mapImg, ctx.dpi(h), false) }
                val box = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 5f), 20f, ctx); clipToOutline = true
                    addView(mapImg, FrameLayout.LayoutParams(-1, -1))
                    val parts = ArrayList<String>(); num(ent("area_entity", found.area))?.takeIf { it > 0 }?.let { parts += "${fmt(it)} m²" }
                    num(ent("time_entity", found.time))?.takeIf { it >= 1 }?.let { parts += "${Math.round(it)} min" }
                    if (parts.isNotEmpty()) addView(M3.text(ctx, 11f, 600).apply { text = parts.joinToString(" · "); setPadding(ctx.dpi(8), ctx.dpi(3), ctx.dpi(8), ctx.dpi(3))
                        background = M3.rounded(HaUi.alpha(M3.surface, 0.74f), 9f, ctx) }, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.BOTTOM).apply { setMargins(ctx.dpi(10), 0, 0, ctx.dpi(10)) })
                    setOnClickListener { val ta = card.optJSONObject("map_tap_action"); if (ta != null) M3.run(p, ta, mapId, card = card) else M3DetailSheet.open(p, card, mapId) } }
                f.add(box, LinearLayout.LayoutParams(-1, ctx.dpi(h)))
            }
            // Räume
            val roomCfg = card.optJSONArray("rooms")?.let { r -> (0 until r.length()).map { r.optString(it) } } ?: emptyList()
            if (M3.bool(card, "show_rooms", true) && roomCfg.isNotEmpty() && (sfv == null || sfv and CLEAN_AREA != 0)) {
                val names = roomCfg.mapNotNull { id -> Registry.areaName(id)?.let { id to it } }
                if (names.isNotEmpty()) f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), 0, 0, false).apply { for ((id, nm) in names) { val on = id in rooms
                    addView(M3Button(ctx, if (on) 10f else 16f, 10f) { if (!unavailable) { if (on) rooms -= id else rooms += id; render() } }.apply {
                        bind(if (on) ac else M3.tint(C.TEXT, 7f), if (on) M3.on(ac) else C.TEXT, null, nm); label.textSize = 12f; label.typeface = Theme.typeface(600)
                        setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); minimumHeight = ctx.dpi(32) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(32))) } })
            }
            // Saugstufe
            if (card.optBoolean("show_fan_speed", true) && supports(sfv, "FAN_SPEED")) st.attrs.optJSONArray("fan_speed_list")?.let { l -> (0 until l.length()).map { l.optString(it) } }?.let { list ->
                val scale = list.filter { it != "off" && it != "custom" }
                if (scale.size >= 2) {
                    val shown = fanOpt?.takeIf { System.currentTimeMillis() - it.second < 70_000 && it.first != st.attrs.optString("fan_speed") }?.first ?: st.attrs.optString("fan_speed")
                    if (shown.isNotEmpty() && shown != "off" && shown != "custom") lastSpeed = shown
                    fun setFan(v: String) { fanOpt = v to System.currentTimeMillis(); render(); call("set_fan_speed", JSONObject().put("fan_speed", v)) }
                    val row = LinearLayout(ctx).apply { gravity = Gravity.BOTTOM }
                    if ("off" in list) { val off = shown == "off"
                        row.addView(M3Button(ctx, if (off) 12f else 20f, 10f) { if (!unavailable) setFan(if (off) lastSpeed ?: scale[0] else "off") }.apply {
                            bind(if (off) M3.tint(ac, 16f) else M3.tint(C.TEXT, 7f), C.TEXT, if (off) "mdi:fan-off" else "mdi:fan") }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginEnd = ctx.dpi(8); bottomMargin = ctx.dpi(2) }) }
                    row.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 12f, 500).apply { alpha = 0.7f; text = t("vacuum_fan_speed") + when (shown) { "off" -> " · " + t("vacuum_fan_off"); "custom" -> " · " + t("vacuum_fan_custom"); else -> "" } }, M3.lp().apply { bottomMargin = ctx.dpi(6) })
                        addView(pillScale(scale.map { v -> v to (FAN_KEYS.firstOrNull { k -> v.lowercase().replace(' ', '_').replace("+", "_plus") == k }?.let { optLabel("vacuum_fan_", it) } ?: v) }, shown, !unavailable) { setFan(it) })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    f.add(row)
                }
            }
            // Wischen
            selectRow(ent("mop_intensity_entity", found.mopIntensity), "vacuum_mop_intensity", "vacuum_mop_", card.optBoolean("show_mop_intensity", true), !unavailable)?.let { f.add(it) }
            selectRow(ent("mop_mode_entity", found.mopMode), "vacuum_mop_mode", "vacuum_route_", card.optBoolean("show_mop_mode", false), !unavailable)?.let { f.add(it) }
            // Hinweis-Chips
            if (card.optBoolean("show_station_chips", true)) {
                class Chip(val icon: String, val text: String, val tone: String)
                val chips = ArrayList<Chip>()
                fun enumErr(id: String?): String? = id?.let { i -> p.state(i)?.takeIf { it.state !in HEALTHY }?.let { Ha.stateText(i, it) } }
                enumErr(found.dockError)?.let { chips += Chip("mdi:home-alert-outline", "${t("vacuum_dock_error")}: $it", "error") }
                enumErr(found.vacuumError)?.let { chips += Chip("mdi:alert-circle-outline", "${t("vacuum_vacuum_error")}: $it", "error") }
                fun on(k: String) = found.binary[k]?.let { p.state(it)?.state == "on" } == true
                if (on("clean_water_box")) chips += Chip("mdi:water-alert-outline", t("vacuum_chip_clean_water_empty"), "warn")
                if (on("dirty_water_box")) chips += Chip("mdi:delete-alert-outline", t("vacuum_chip_dirty_water_full"), "warn")
                if (on("water_shortage")) chips += Chip("mdi:water-off-outline", t("vacuum_chip_water_shortage"), "warn")
                if (on("mop_drying")) chips += Chip("mdi:weather-windy", t("vacuum_chip_mop_drying"), "plain")
                if (on("mop_attached")) chips += Chip("mdi:water-outline", t("vacuum_chip_mop_attached"), "plain")
                if (chips.isNotEmpty()) { val max = card.optInt("max_chips", 4); val urgent = chips.filter { it.tone == "error" }
                    val shownC = (urgent + chips.filter { it.tone != "error" }).take(Math.max(urgent.size, max))
                    f.add(M3Flow(ctx, ctx.dpi(10), ctx.dpi(8), 0, 0, false).apply {
                        for (c in shownC) { val col = when (c.tone) { "error" -> color("error"); "warn" -> color("paused"); else -> HaUi.alpha(C.TEXT, 0.7f) }
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(14f); setStroke(ctx.dpi(1), HaUi.alpha(col, 0.6f)) }
                                addView(IconView(ctx, 14, false).apply { set(c.icon, M3.fill(col), false) }, LinearLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14)).apply { marginEnd = ctx.dpi(6) })
                                addView(M3.text(ctx, 11f, 500).apply { text = c.text; maxLines = 1 }) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28))) }
                        if (chips.size > shownC.size) addView(M3.text(ctx, 11f, 500).apply { text = "+${chips.size - shownC.size}"; gravity = Gravity.CENTER_VERTICAL; alpha = 0.7f }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28))) })
                }
            }
            // Reinigungsmodus
            val cm = ent("cleaning_mode_entity", found.cleaningMode)
            if (card.optBoolean("show_cleaning_mode", true) && cm != null) p.state(cm)?.let { cs ->
                val n = cs.attrs.optJSONArray("options")?.length() ?: 0
                if (n >= 2) { val cur = selOpt[cm]?.takeIf { it.first != cs.state && System.currentTimeMillis() - it.second < 70_000 }?.first ?: cs.state
                    f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(M3.tint(C.TEXT, 6f), 16f, ctx)
                        addView(IconView(ctx, 20, false).apply { set("mdi:tune-variant", C.TEXT, false) }, LinearLayout.LayoutParams(ctx.dpi(22), ctx.dpi(22)).apply { marginEnd = ctx.dpi(10) })
                        addView(M3.text(ctx, 13f, 400).apply { text = t("vacuum_cleaning_mode"); alpha = 0.7f }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(M3.text(ctx, 13f, 700, M3.ink(ac, M3.tint(C.TEXT, 6f))).apply { text = optLabel("vacuum_clean_", cur); maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                        addView(IconView(ctx, 20, false).apply { set("mdi:chevron-right", C.TEXT, false); alpha = 0.5f }, LinearLayout.LayoutParams(ctx.dpi(22), ctx.dpi(22)).apply { marginStart = ctx.dpi(6) })
                        alpha = if (unavailable) 0.62f else 1f
                        setOnClickListener { if (!unavailable) picker(cm) } }, LinearLayout.LayoutParams(-1, ctx.dpi(48))) }
            }
            f.unavailableLook(false)
        }

        fun watchAll() { for (id in (found.all() + listOfNotNull(vac, M3.str(card, "status_entity"), M3.str(card, "map_entity"), M3.str(card, "area_entity"),
                M3.str(card, "time_entity"), M3.str(card, "progress_entity"), M3.str(card, "mop_mode_entity"), M3.str(card, "mop_intensity_entity"), M3.str(card, "cleaning_mode_entity"))).toSet()) {
            if (id !in tokens) { p.bind(id) { f.post { render() } }; tokens[id] = -1
                if (p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } } } }
        M3NasCard.registry(p) { reg -> if (reg != null) { found = discover(reg, vac, p); watchAll(); render() } }
        watchAll()
        // Kamera-Karte hat keinen Zeitstempel: alle 5 s beim Saugen, sonst minütlich neu laden.
        val mapTick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return
            val id = ent("map_entity", found.map); if (id?.startsWith("camera.") == true) { mapUrl = null; render() }
            f.postDelayed(this, if (act().first == "cleaning" || act().first == "returning") 5_000 else 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(mapTick); f.postDelayed(mapTick, 5_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(mapTick) } })
        render()
        return f
    }
}
