package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-printer-card (src/m3-printer-card.ts + shared/printer.ts): Kamera (16:10, Radius 20, Abzeichen Live/Standbild/Ergebnis,
 * Licht/Vollbild 32), Kopf mit Zustandsfarbe (Druck blau, fertig/bereit grün, Pause bernstein, Fehler rot) und
 * Prozent-Pille (30/15), Welle (Strich 6, 20 hoch) mit Schicht/Restzeit, Temperaturen (Kacheln 8 %, Wert 15/700),
 * Knöpfe (Haupt 50/17, Nebenknöpfe rund 25, Stopp rot), Geschwindigkeit (Pillen 40/20 → 12), AMS (Fächer 26/10, Balken 3),
 * Details (Chips 28/14 mit Rand, Zubehör 46/16), Info-Chips. Entitäten per Geräteregister (translation_key/Suffix).
 */
object M3PrinterCard : CardType {
    override val types = setOf("custom:m3-printer-card")
    override val specs = mapOf("custom:m3-printer-card" to """{"keys": ["accent_color", "accent_opacity", "accessories", "active_fill", "ams_slots", "animation", "bed_target_entity", "bed_temp_entity", "camera_entity", "camera_live", "camera_refresh", "card_background", "card_version", "chamber_target_entity", "chamber_temp_entity", "chip_style", "chips", "collapse_blocks", "collapse_memory", "collapse_state_entity", "collapsible", "confirm_power_off", "confirm_stop", "corners", "default_collapsed", "detail_mode", "detail_options", "end_time_entity", "entity", "error_entity", "filament_action", "filament_warn", "files_action", "finished_picture", "fold_when_idle", "glass_background", "icon", "job_name_entity", "layer_entity", "layout", "light_entity", "name", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_on_start", "notify_service", "notify_start_message", "notify_time", "notify_title", "notify_weekday", "nozzle_target_entity", "nozzle_temp_entity", "online_entity", "optimistic_timeout", "pause_action", "power_entity", "preheat_action", "progress_entity", "radius", "remaining_entity", "resume_action", "scroll_duration", "scroll_on_expand", "secondary_actions", "secondary_text_color", "shape_by_state", "show_ams", "show_camera", "show_details", "show_pause", "show_progress", "show_speed", "show_temps", "speed_entity", "speed_state_entity", "stage_entity", "start_action", "start_time_entity", "state_map", "stop_action", "strip_extension", "tap_action", "text_color", "tile_appearance", "total_layers_entity", "wave_style"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val STATE_MAP = mapOf("printing" to "printing", "running" to "printing", "prepare" to "printing", "slicing" to "printing", "paused" to "paused",
        "pause" to "paused", "idle" to "idle", "init" to "idle", "standby" to "idle", "finish" to "finished", "finished" to "finished", "complete" to "finished",
        "completed" to "finished", "success" to "finished", "failed" to "error", "error" to "error", "offline" to "offline", "unavailable" to "offline",
        "unknown" to "offline", "operational" to "idle", "cancelling" to "printing", "ready" to "idle", "shutdown" to "offline", "startup" to "offline")
    private val STATES = setOf("printing", "paused", "idle", "finished", "error", "offline")
    fun resolveState(raw: String?, map: JSONObject?): String { if (raw == null) return "offline"; val k = raw.lowercase().trim()
        (map?.optString(k)?.ifEmpty { null } ?: map?.optString(raw)?.ifEmpty { null })?.takeIf { it in STATES }?.let { return it }
        STATE_MAP[k]?.let { return it }
        return when { "pause" in k -> "paused"; "error" in k || "fail" in k -> "error"; "offline" in k || "disconnect" in k -> "offline"; "finish" in k || "complete" in k -> "finished"
            listOf("print", "heat", "load", "clean", "level", "calibrat").any { it in k } -> "printing"; else -> "idle" } }
    fun stateColor(s: String) = when (s) { "printing" -> M3.HOME; "finished", "idle" -> M3.OK; "paused" -> M3.SOLAR; "error" -> M3.HEAT; else -> M3.OFF }
    fun stateIcon(s: String) = when (s) { "printing" -> "mdi:printer-3d-nozzle"; "paused" -> "mdi:pause"; "finished" -> "mdi:check-circle-outline"
        "error" -> "mdi:alert-circle-outline"; "offline" -> "mdi:power-plug-off-outline"; else -> "mdi:printer-3d" }
    fun running(s: String) = s == "printing" || s == "paused"

    private val NOT_TARGET = listOf("target", "ziel", "soll", "consigne", "objetivo")
    private val SENSOR_KEYS: List<Triple<String, List<String>, List<String>?>> = listOf(
        Triple("progress", listOf("print_progress", "progress", "job_percentage", "percent_complete"), null),
        Triple("remaining", listOf("remaining_time", "time_remaining", "print_time_left", "remaining"), null),
        Triple("layer", listOf("current_layer", "layer_number", "current_layer_number", "layer"), null),
        Triple("totalLayers", listOf("total_layer_count", "total_layers", "layer_count"), null),
        Triple("jobName", listOf("subtask_name", "task_name", "print_job_name", "job_name", "current_file", "filename", "gcode_file", "gcode_filename"), null),
        Triple("stage", listOf("current_stage", "stage", "print_status", "printer_state", "current_state"), null),
        Triple("nozzleTemp", listOf("nozzle_temperature", "nozzle_temp", "tool0_temperature", "extruder_temperature"), NOT_TARGET),
        Triple("nozzleTarget", listOf("target_nozzle_temp", "target_nozzle_temperature", "nozzle_target_temperature", "nozzle_target", "tool0_target", "extruder_target_temperature", "extruder_target"), null),
        Triple("bedTemp", listOf("bed_temperature", "bed_temp", "heater_bed_temperature"), NOT_TARGET),
        Triple("bedTarget", listOf("target_bed_temp", "target_bed_temperature", "bed_target_temperature", "bed_target"), null),
        Triple("chamberTemp", listOf("chamber_temperature", "chamber_temp"), NOT_TARGET),
        Triple("chamberTarget", listOf("target_chamber_temp", "target_chamber_temperature", "chamber_target_temperature", "chamber_target"), null),
        Triple("startTime", listOf("start_time", "print_start_time"), null),
        Triple("endTime", listOf("end_time", "estimated_end_time", "finish_time", "print_end_time"), null),
        Triple("power", listOf("power", "current_power"), null))

    class Slot(var type: String? = null, var color: String? = null, var remaining: String? = null, var entity: String? = null)

    /** discoverPrinter: Geschwister desselben Geräts nach translation_key bzw. Objekt-ID-Suffix. */
    fun discover(reg: JSONArray?, entity: String, p: Panel): Pair<Map<String, String>, List<Slot>> {
        val out = HashMap<String, String>(); reg ?: return out to emptyList()
        var dev: String? = null
        for (i in 0 until reg.length()) { val r = reg.optJSONObject(i) ?: continue; if (r.optString("entity_id") == entity) { dev = r.optString("device_id").ifEmpty { null }; break } }
        dev ?: return out to emptyList()
        val sib = (0 until reg.length()).mapNotNull { reg.optJSONObject(it) }.filter { it.optString("device_id") == dev && it.optString("disabled_by").isEmpty() }
        fun matches(e: JSONObject, key: String, reject: List<String>?): Boolean { val tk = e.optString("translation_key").ifEmpty { null }; val suf = e.optString("entity_id").substringAfter('.')
            if (reject?.any { (tk?.contains(it) == true) || suf.contains(it) } == true) return false
            return tk == key || suf == key || suf.endsWith("_$key") }
        fun pick(dom: String, keys: List<String>, reject: List<String>? = null): String? { val pool = sib.filter { it.optString("entity_id").startsWith("$dom.") }
            for (k in keys) pool.firstOrNull { matches(it, k, reject) }?.let { return it.optString("entity_id") }; return null }
        for ((f, keys, rej) in SENSOR_KEYS) pick("sensor", keys, rej)?.let { out[f] = it }
        for (f in listOf("nozzleTarget", "bedTarget", "chamberTarget")) if (f !in out) pick("number", SENSOR_KEYS.first { it.first == f }.second)?.let { out[f] = it }
        if ("nozzleTemp" !in out || "bedTemp" !in out) { val temps = sib.map { it.optString("entity_id") }.filter { it.startsWith("sensor.") && p.state(it)?.attrs?.optString("device_class") == "temperature" }
            fun byWord(w: List<String>) = temps.firstOrNull { e -> w.any { e.lowercase().contains(it) } }
            if ("nozzleTemp" !in out) byWord(listOf("nozzle", "tool", "extruder", "hotend"))?.let { out["nozzleTemp"] = it }
            if ("bedTemp" !in out) byWord(listOf("bed"))?.let { out["bedTemp"] = it }
            if ("chamberTemp" !in out) byWord(listOf("chamber"))?.let { out["chamberTemp"] = it } }
        val cam = listOf("camera", "chamber_camera", "chamber_image", "camera_image", "webcam")
        (pick("image", cam) ?: pick("camera", cam) ?: sib.map { it.optString("entity_id") }.firstOrNull { it.startsWith("camera.") })?.let { out["camera"] = it }
        pick("select", listOf("printing_speed", "speed_profile", "print_speed", "speed"))?.let { out["speed"] = it }
        pick("sensor", listOf("speed_profile", "printing_speed", "print_speed"))?.let { out["speedState"] = it }
        (pick("light", listOf("chamber_light", "light")) ?: pick("switch", listOf("chamber_light", "light")))?.let { out["light"] = it }
        pick("button", listOf("pause", "pause_job", "pause_print"))?.let { out["pauseButton"] = it }
        pick("button", listOf("resume", "resume_job", "resume_print"))?.let { out["resumeButton"] = it }
        pick("button", listOf("stop", "stop_job", "stop_print", "cancel_job", "cancel_print"), listOf("emergency", "estop", "e_stop", "firmware", "restart", "reboot", "shutdown", "not_aus", "nothalt"))?.let { out["stopButton"] = it }
        pick("binary_sensor", listOf("online", "connected"))?.let { out["online"] = it }
        (pick("binary_sensor", listOf("print_error", "hms_errors", "error")) ?: pick("sensor", listOf("print_error", "error")))?.let { out["error"] = it }
        val slots = java.util.TreeMap<String, Slot>()
        for (e in sib) { val id = e.optString("entity_id"); val slot = Regex("(?:tray|slot)[_ ]?(\\d+)", RegexOption.IGNORE_CASE).find(id)?.groupValues?.get(1) ?: continue
            val unit = Regex("ams[_ ]?(\\d+)", RegexOption.IGNORE_CASE).find(id)?.groupValues?.get(1) ?: "0"
            val s = slots.getOrPut("${unit.padStart(3, '0')}-${slot.padStart(3, '0')}") { Slot() }; if (s.entity == null) s.entity = id; val l = id.lowercase()
            if (("type" in l || "material" in l || "filament" in l) && s.type == null) s.type = id
            if (("color" in l || "colour" in l) && s.color == null) s.color = id
            if (("remain" in l || "level" in l) && s.remaining == null) s.remaining = id }
        return out to slots.values.toList()
    }
    private val disc = HashMap<String, Pair<Map<String, String>, List<Slot>>>()

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        fun t(k: String) = M3.t(ctx, k)
        fun tOr(k: String): String? = M3.t(ctx, k).takeIf { it != k }
        val entity = M3.str(card, "entity") ?: return M3.text(ctx, 13f, 400).apply { text = "entity?" }
        val CFG = mapOf("stage" to "stage_entity", "progress" to "progress_entity", "remaining" to "remaining_entity", "jobName" to "job_name_entity", "layer" to "layer_entity",
            "totalLayers" to "total_layers_entity", "nozzleTemp" to "nozzle_temp_entity", "nozzleTarget" to "nozzle_target_entity", "bedTemp" to "bed_temp_entity",
            "bedTarget" to "bed_target_entity", "chamberTemp" to "chamber_temp_entity", "chamberTarget" to "chamber_target_entity", "speed" to "speed_entity",
            "speedState" to "speed_state_entity", "camera" to "camera_entity", "light" to "light_entity", "power" to "power_entity", "startTime" to "start_time_entity",
            "endTime" to "end_time_entity", "online" to "online_entity", "error" to "error_entity")
        fun ent(k: String): String? = CFG[k]?.let { M3.str(card, it) } ?: disc[entity]?.first?.get(k)
        fun sv(id: String?): String? = id?.let { p.state(it)?.state }?.takeIf { it != "unknown" && it != "unavailable" }
        fun num(id: String?): Double? = id?.let { p.state(it)?.state?.toDoubleOrNull() }
        val nf = { v: Double -> java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 0 }.format(v) }
        var optimistic: Pair<String, Long>? = null
        var camTick = 0L
        fun confirm(title: String, text: String?, ok: String, run: () -> Unit) { val d = M3SheetDialog(p, card, title); text?.let { d.content.addView(d.text(it)) }
            d.footerAction(t("printer_cancel"), false) { d.dismiss() }; d.footerAction(ok, true) { d.dismiss(); run() }; d.show() }
        fun moreInfo(id: String?) { id?.let { M3DetailSheet.open(p, card, it) } }
        fun pressOr(btn: String?) { if (btn != null) p.call("button.press", JSONObject().put("entity_id", btn)) else moreInfo(entity) }
        fun act(k: String) = card.optJSONObject(k)?.takeIf { it.optString("action") != "none" }

        lateinit var render: () -> Unit
        val wave = M3VacuumCard.WaveBar(ctx)
        val camImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        var camSrc: String? = null
        render = render@{
            f.removeAllViews()
            val st = p.state(entity)
            if (st == null) { f.add(M3.text(ctx, 13f, 400).apply { text = entity; alpha = 0.6f }); return@render }
            val raw = sv(ent("stage")) ?: st.state
            val actual0 = resolveState(raw, card.optJSONObject("state_map"))
            val offline = ent("online")?.let { p.state(it)?.state == "off" } ?: false
            val actual = if (offline) "offline" else actual0
            val opt = optimistic?.takeIf { System.currentTimeMillis() < it.second && actual !in setOf("error", "offline") && actual != it.first }
            if (opt == null) optimistic = null
            val state = opt?.first ?: actual; val pending = opt != null
            val accent = M3.color(card.opt("accent_color")) ?: stateColor(state); val ink = M3.on(accent)
            val run = running(state)
            // Kamera
            val camId = ent("camera")
            if (card.optBoolean("show_camera", true) && state != "offline" && camId != null) {
                val cs = p.state(camId); val pic = cs?.attrs?.optString("entity_picture")?.ifEmpty { null }
                val finished = state == "finished" || (state == "idle" && resolveState(st.state, card.optJSONObject("state_map")) == "finished")
                val result = if (finished) M3.str(card, "finished_picture")?.trim()?.let { s -> if (Regex("^(camera|image)\\.[a-z0-9_]+$").matches(s)) p.state(s)?.attrs?.optString("entity_picture")?.ifEmpty { null } else s } else null
                if (pic != null || result != null) {
                    val live = card.optBoolean("camera_live", false) && camId.startsWith("camera.")
                    val refresh = card.optLong("camera_refresh", 10) * 1000
                    val bucket = if (camId.startsWith("image.")) cs?.state ?: "" else (camTick / Math.max(1000, refresh)).toString()
                    val src = result ?: "$pic${if (pic!!.contains("?")) "&" else "?"}m3=$bucket"
                    val light = ent("light"); val lightOn = light?.let { p.state(it)?.state == "on" } ?: false
                    f.add(object : FrameLayout(ctx) { override fun onMeasure(w: Int, h: Int) { val wd = MeasureSpec.getSize(w); super.onMeasure(w, MeasureSpec.makeMeasureSpec(wd * 10 / 16, MeasureSpec.EXACTLY)) } }.apply {
                        background = M3.rounded(HaUi.alpha(C.TEXT, 0.06f), 20f, ctx); clipToOutline = true
                        (camImg.parent as? android.view.ViewGroup)?.removeView(camImg); addView(camImg, FrameLayout.LayoutParams(-1, -1))
                        camImg.alpha = if (result == null && light != null && !lightOn) 0.55f else 1f
                        if (src != camSrc) { camSrc = src; Images.load(src, camImg, ctx.dpi(480), false) {} }
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(9), 0, ctx.dpi(9), 0); background = M3.rounded(0x73000000, 9f, ctx)
                            addView(View(ctx).apply { background = M3.rounded(if (result == null && run && live) M3.HEAT else 0xB3FFFFFF.toInt(), 3f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(6), ctx.dpi(6)).apply { marginEnd = ctx.dpi(5) })
                            addView(M3.text(ctx, 10f, 700, Color.WHITE).apply { letterSpacing = 0.04f; text = t(if (result != null) "printer_result" else if (live) "printer_live" else "printer_still") }) },
                            FrameLayout.LayoutParams(-2, ctx.dpi(24)).apply { leftMargin = ctx.dpi(8); topMargin = ctx.dpi(8) })
                        addView(LinearLayout(ctx).apply {
                            fun camBtn(icon: String, on: Boolean, click: () -> Unit) = FrameLayout(ctx).apply { background = M3.rounded(if (on) accent else 0x73000000, if (on) 10f else 16f, ctx)
                                addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set(icon, if (on) ink else Color.WHITE, false) }, FrameLayout.LayoutParams(-1, -1)); setOnClickListener { click() } }
                            if (light != null) addView(camBtn(if (lightOn) "mdi:lightbulb-on" else "mdi:lightbulb-outline", lightOn) { p.call("${light.substringBefore('.')}.toggle", JSONObject().put("entity_id", light)) },
                                LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { marginEnd = ctx.dpi(6) })
                            addView(camBtn("mdi:fullscreen", false) { if (camId.startsWith("camera.")) CameraFull.show(p, camId) else moreInfo(camId) }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32))) },
                            FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP).apply { rightMargin = ctx.dpi(8); topMargin = ctx.dpi(8) })
                        setOnClickListener { moreInfo(camId) } })
                }
            }
            // Kopf
            var name = M3.str(card, "name") ?: sv(ent("jobName")) ?: ""
            if (name.isEmpty()) name = t("printer_no_job")
            if (card.optBoolean("strip_extension", true)) name = name.replace(Regex("\\.(3mf|gcode|gco|bgcode)$", RegexOption.IGNORE_CASE), "")
            val stageId = ent("stage")
            val sub = if (stageId != null && sv(stageId) != null) Ha.stateText(stageId, p.state(stageId)!!) else t("printer_$state")
            val head = M3Header(ctx)
            // layout: appliance (m3-cards 2.18, #145): Aussehen der Geräte-Karte – Symbolmulde 20 %, Restzeit groß im Kopf, Balken statt Welle
            val appliance = card.optString("layout") == "appliance"
            head.bind(M3.str(card, "icon") ?: stateIcon(state), accent, if (appliance) 20f else 16f, name, sub)
            val progress = num(ent("progress"))
            val remMin = ent("remaining")?.let { id -> p.state(id)?.takeIf { sv(id) != null }?.let { M3.remainingMinutes(it.state, it.attrs) } }
            if (appliance) { if (run && remMin != null) head.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                val r = Math.max(0, Math.round(remMin).toInt()); val h = r / 60; val m = r % 60
                val tpl = if (h > 0) t("appliance_duration_hm") else t("appliance_duration_m"); val sb = android.text.SpannableStringBuilder()
                for (part in tpl.split(Regex("(?=\\{[hm]\\})|(?<=\\{[hm]\\})")).filter { it.isNotEmpty() }) when (part) {
                    "{h}" -> sb.append(h.toString()); "{m}" -> sb.append(m.toString())
                    else -> { val s0 = sb.length; sb.append(part); sb.setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpi(14)), s0, sb.length, 0) } }
                addView(M3.text(ctx, 34f, 700, accent).apply { text = sb; includeFontPadding = false; fontFeatureSettings = "tnum" })
                val fromSensor = sv(ent("endTime"))?.let { try { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() } catch (e: Exception) { null } }
                val end = fromSensor ?: (System.currentTimeMillis() + (remMin * 60000).toLong())
                addView(M3.text(ctx, 12f, 400, C.TEXT).apply { alpha = 0.7f; text = t("appliance_done_at").replace("{time}", java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(end))) },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(4) }) }) }
            else if (run && progress != null) head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(M3.tint(accent, 14f), 15f, ctx)
                addView(M3.text(ctx, 14f, 700, accent).apply { text = nf(progress) }); addView(M3.text(ctx, 11f, 600, accent).apply { text = "%"; setPadding(ctx.dpi(1), 0, 0, 0) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            head.setOnClickListener { act("tap_action")?.let { M3.run(p, it, entity, card = card) } ?: moreInfo(entity) }
            f.add(head)
            // Fortschritt
            if (appliance && card.optBoolean("show_progress", true) && run && progress != null) {
                val v = progress.coerceIn(0.0, 100.0)
                val layer = num(ent("layer")); val total = num(ent("totalLayers"))
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(FrameLayout(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.16f), 5f, ctx); clipToOutline = true
                            addView(View(ctx).apply { background = M3.rounded(accent, 5f, ctx) }, FrameLayout.LayoutParams(0, -1))
                            addOnLayoutChangeListener { fl, l, _, r, _, _, _, _, _ -> val c = (fl as FrameLayout).getChildAt(0); val w = ((r - l) * v / 100).toInt()
                                if (c.layoutParams.width != w) fl.post { c.layoutParams = FrameLayout.LayoutParams(w, -1) } } },
                            LinearLayout.LayoutParams(0, ctx.dpi(10), 1f))
                        addView(M3.text(ctx, 15f, 700, accent).apply { text = "${nf(v)} %"; fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) }) })
                    layer?.let { l -> addView(M3.text(ctx, 11f, 400).apply { alpha = 0.65f
                        text = if (total != null && total > 0) t("printer_layer_of").replace("{n}", Math.round(l).toString()).replace("{total}", Math.round(total).toString()) else t("printer_layer").replace("{n}", Math.round(l).toString()) },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) } })
            } else if (card.optBoolean("show_progress", true) && run && progress != null) {
                (wave.parent as? android.view.ViewGroup)?.removeView(wave)
                wave.value = (progress.coerceIn(0.0, 100.0) / 100).toFloat(); wave.color = accent; wave.stroke = 6f
                wave.amp = if (state == "paused" || card.optString("wave_style") == "flat") 0f else 3.5f; wave.running = wave.amp > 0 && card.optString("animation", "auto") != "off"; wave.invalidate()
                val layer = num(ent("layer")); val total = num(ent("totalLayers"))
                val remId = ent("remaining"); val remRaw = sv(remId)
                val remaining = remRaw?.toDoubleOrNull()?.takeIf { it >= 0 }?.let { v -> val unit = p.state(remId!!)?.attrs?.optString("unit_of_measurement")?.lowercase()?.trim()?.ifEmpty { "min" } ?: "min"
                    val fac = mapOf("d" to 1440.0, "h" to 60.0, "hr" to 60.0, "min" to 1.0, "m" to 1.0, "s" to 1 / 60.0, "sec" to 1 / 60.0)[unit]
                    fac?.let { val tot = Math.round(v * it).toInt(); if (tot / 60 > 0) t("printer_remaining_hm").replace("{h}", (tot / 60).toString()).replace("{m}", (tot % 60).toString()) else t("printer_remaining_m").replace("{m}", (tot % 60).toString()) } }
                    ?: remRaw?.let { Ha.stateText(remId!!, p.state(remId)!!) }
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(wave, LinearLayout.LayoutParams(-1, ctx.dpi(20)))
                    if (layer != null || remaining != null) addView(LinearLayout(ctx).apply {
                        val lt = layer?.let { l -> if (total != null && total > 0) t("printer_layer_of").replace("{n}", Math.round(l).toString()).replace("{total}", Math.round(total).toString()) else t("printer_layer").replace("{n}", Math.round(l).toString()) } ?: ""
                        addView(M3.text(ctx, 11f, 400).apply { text = lt; alpha = 0.65f }, LinearLayout.LayoutParams(0, -2, 1f))
                        remaining?.let { addView(M3.text(ctx, 11f, 400).apply { text = t("printer_remaining_left").replace("{t}", it); alpha = 0.65f }) } },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) })
            }
            // Temperaturen
            if (card.optBoolean("show_temps", true)) {
                data class Tt(val key: String, val icon: String, val col: Int, val v: Double?, val target: Double?, val te: String?)
                val tiles = listOf(Tt("printer_nozzle", "mdi:thermometer", 0xFFE57368.toInt(), num(ent("nozzleTemp")), num(ent("nozzleTarget")), ent("nozzleTarget")),
                    Tt("printer_bed", "mdi:grill", 0xFFF0A24A.toInt(), num(ent("bedTemp")), num(ent("bedTarget")), ent("bedTarget")),
                    Tt("printer_chamber", "mdi:cube-outline", 0xFF5DCAA5.toInt(), num(ent("chamberTemp")), num(ent("chamberTarget")), ent("chamberTarget"))).filter { it.v != null }
                if (tiles.isNotEmpty()) f.add(LinearLayout(ctx).apply { tiles.forEachIndexed { i, tt ->
                    val heating = tt.target != null && tt.target > 0 && tt.v!! < tt.target - 5
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(9), ctx.dpi(9), ctx.dpi(9), ctx.dpi(9))
                        background = M3.rounded(M3.tint(tt.col, 8f), 16f, ctx)
                        addView(IconView(ctx, 14, false).apply { gravity = Gravity.CENTER; set(tt.icon, tt.col, false) })
                        addView(M3.text(ctx, 15f, 700, tt.col).apply { gravity = Gravity.CENTER
                            text = android.text.SpannableStringBuilder(nf(tt.v!!)).apply { val s0 = length; append("°C"); setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpi(10)), s0, length, 0) }
                            if (heating) alpha = 0.75f })
                        addView(M3.text(ctx, 8f, 400).apply { alpha = 0.5f; gravity = Gravity.CENTER
                            text = t(tt.key) + (if (tt.target != null && tt.target > 0) " · " + t("printer_target").replace("{n}", Math.round(tt.target).toString()) else "") })
                        if (tt.te?.startsWith("number.") == true) setOnClickListener { moreInfo(tt.te) } },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(6) }) } })
            }
            // Knöpfe
            if (state != "offline") {
                val canStart = act("start_action") != null
                // show_pause: false nimmt Pause weg, nie Fortsetzen (m3-cards 2.18, #145)
                val intent = when (state) { "printing" -> if (M3.bool(card, "show_pause", true)) "pause" else "none"; "paused" -> "resume"; "idle", "finished" -> if (canStart) "start" else "none"; "error" -> "confirm"; else -> "none" }
                val d = disc[entity]?.first
                val secondary = card.optJSONArray("secondary_actions")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("stop")
                val secs = secondary.filter { a -> when (a) { "stop" -> run && (act("stop_action") != null || d?.get("stopButton") != null); "preheat" -> !run && act("preheat_action") != null
                    "files" -> act("files_action") != null; "filament" -> act("filament_action") != null; else -> false } }
                if (intent != "none" || secs.isNotEmpty()) f.add(LinearLayout(ctx).apply {
                    if (intent != "none") { val label = when (intent) { "pause" -> t("printer_pause"); "resume" -> t("printer_resume"); "confirm" -> t("printer_confirm_error"); else -> t("printer_start") }
                        val icon = when (intent) { "pause" -> "mdi:pause"; "confirm" -> "mdi:alert-circle-outline"; else -> "mdi:play" }
                        addView(M3Button(ctx, 17f, 12f) {
                            if (intent == "confirm") moreInfo(ent("error") ?: entity) else { optimistic = (if (intent == "pause") "paused" else "printing") to System.currentTimeMillis() + 35_000; render()
                            when (intent) { "pause" -> act("pause_action")?.let { M3.run(p, it, entity, card = card) } ?: pressOr(d?.get("pauseButton"))
                                "resume" -> act("resume_action")?.let { M3.run(p, it, entity, card = card) } ?: pressOr(d?.get("resumeButton"))
                                else -> act("start_action")?.let { M3.run(p, it, entity, card = card) } ?: moreInfo(entity) } }
                        }.apply { bind(accent, ink, icon, label, 20f); this.label.textSize = 15f; this.label.typeface = Theme.typeface(700); alpha = if (pending) 0.62f else 1f }, LinearLayout.LayoutParams(0, ctx.dpi(50), 2f)) }
                    for (a in secs) { val (icon, key) = when (a) { "stop" -> "mdi:stop" to "printer_stop"; "files" -> "mdi:file-document-outline" to "printer_files"; "filament" -> "mdi:swap-horizontal" to "printer_filament"; else -> "mdi:fire" to "printer_preheat" }
                        val stop = a == "stop"; val bg = if (stop) M3.tint(M3.HEAT, 18f) else M3.tint(C.TEXT, 8f); val fg = if (stop) M3.HEAT else HaUi.alpha(C.TEXT, 0.7f)
                        addView(M3Button(ctx, 25f, 12f) {
                            when (a) { "stop" -> { val send = { act("stop_action")?.let { M3.run(p, it, entity, card = card) } ?: pressOr(d?.get("stopButton")); Unit }
                                if (card.optBoolean("confirm_stop", true) == false) send() else confirm(t("printer_stop_confirm"), tOr("printer_stop_confirm_body"), t("printer_stop"), send) }
                                else -> act("${a}_action")?.let { M3.run(p, it, entity, card = card) } ?: moreInfo(entity) }
                        }.apply { bind(bg, fg, icon, null, 20f); contentDescription = t(key) }, LinearLayout.LayoutParams(0, ctx.dpi(50), 1f).apply { if (childCount > 0) marginStart = ctx.dpi(8) }) }
                })
            }
            fun sectionLabel(s: String) = M3.text(ctx, 11f, 600).apply { text = s; alpha = 0.55f }
            // Geschwindigkeit
            if (card.optBoolean("show_speed", true)) {
                val sid = ent("speed"); val rid = ent("speedState"); val se = sid?.let { p.state(it) }; val re = rid?.let { p.state(it) }
                val selectable = se != null && se.state != "unavailable" && se.state != "unknown"
                val current = if (selectable) se!!.state else re?.state
                val opts = (se?.attrs?.optJSONArray("options") ?: re?.attrs?.optJSONArray("options"))?.let { a -> (0 until a.length()).map { a.optString(it) } }
                if (opts != null && opts.size >= 2) {
                    val icons = mapOf("silent" to "mdi:volume-off", "quiet" to "mdi:volume-off", "standard" to "mdi:speedometer", "normal" to "mdi:speedometer", "sport" to "mdi:rocket-launch-outline", "ludicrous" to "mdi:fire", "extreme" to "mdi:fire")
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(sectionLabel(t("printer_speed")))
                        addView(LinearLayout(ctx).apply { opts.forEachIndexed { i, o -> val on = current == o; val k = o.lowercase(); val lbl = tOr("printer_speed_$k") ?: o
                            val bg = if (on) accent else M3.tint(C.TEXT, 7f); val fg = if (on) ink else HaUi.alpha(C.TEXT, 0.7f)
                            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = M3.rounded(bg, if (on) 12f else 20f, ctx)
                                if (!selectable && !on) alpha = 0.55f
                                addView(IconView(ctx, 16, false).apply { gravity = Gravity.CENTER; set(icons[k] ?: "mdi:speedometer", fg, false) })
                                addView(M3.text(ctx, 8f, 600, fg).apply { text = lbl; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END })
                                if (selectable && state != "offline") setOnClickListener { p.call("select.select_option", JSONObject().put("entity_id", sid), JSONObject().put("option", o)) } },
                                LinearLayout.LayoutParams(0, ctx.dpi(40), 1f).apply { if (i > 0) marginStart = ctx.dpi(6) }) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) })
                }
            }
            // AMS
            if (card.optBoolean("show_ams", true)) {
                val slots = card.optJSONArray("ams_slots")?.takeIf { it.length() > 0 }?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { s ->
                    Slot(M3.str(s, "type_entity"), M3.str(s, "color_entity"), M3.str(s, "remaining_entity"), M3.str(s, "type_entity") ?: M3.str(s, "color_entity") ?: M3.str(s, "remaining_entity")) } }
                    ?: disc[entity]?.second ?: emptyList()
                if (slots.isNotEmpty()) { val warn = card.optDouble("filament_warn", 40.0)
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(sectionLabel(t("printer_ams")))
                        addView(LinearLayout(ctx).apply { slots.forEachIndexed { i, s ->
                            val es = s.entity?.let { p.state(it) }; val a = es?.attrs
                            fun attr(names: List<String>) = names.firstNotNullOfOrNull { n -> a?.opt(n)?.takeIf { it != JSONObject.NULL && it.toString().isNotEmpty() }?.toString() }
                            val mat0 = sv(s.type) ?: attr(listOf("type", "material", "filament_type")) ?: es?.state
                            val colour = sv(s.color) ?: attr(listOf("color", "colour", "filament_color"))
                            val rem = num(s.remaining) ?: attr(listOf("remain", "remaining", "remaining_percent", "level"))?.toDoubleOrNull()?.takeIf { it >= 0 }
                            val blank = mat0 == null || mat0.lowercase().trim() in setOf("", "empty", "unknown", "unavailable", "none", "-", "leer")
                            val empty = a?.optBoolean("empty") == true || blank
                            val sw = colour?.let { c -> try { Color.parseColor(if (c.startsWith("#")) c.take(7) else "#" + c.take(6)) } catch (e: Exception) { null } }
                            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(9), ctx.dpi(9), ctx.dpi(9), ctx.dpi(9))
                                background = M3.rounded(M3.tint(C.TEXT, 5f), 16f, ctx)
                                addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(10f); setColor(if (!empty && sw != null) sw else Color.TRANSPARENT)
                                    val bw = (1.5f * ctx.resources.displayMetrics.density).toInt(); if (empty) setStroke(bw, HaUi.alpha(C.TEXT, 0.22f), ctx.dpf(3f), ctx.dpf(2f)) else setStroke(bw, HaUi.alpha(C.TEXT, 0.22f)) } },
                                    LinearLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26)).apply { bottomMargin = ctx.dpi(5) })
                                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER
                                    addView(M3.text(ctx, 9f, 700).apply { text = if (empty) t("printer_ams_empty") else mat0; alpha = 0.85f; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-2, -2).apply { weight = 0f })
                                    if (!empty && rem != null) addView(M3.text(ctx, 9f, 600, if (rem < warn) 0xFFF0A24A.toInt() else C.TEXT).apply { text = "${nf(rem)}%"; alpha = if (rem < warn) 1f else 0.6f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }, LinearLayout.LayoutParams(-1, -2))
                                if (!empty && rem != null) addView(FrameLayout(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.10f), 1.5f, ctx)
                                    addView(View(ctx).apply { background = M3.rounded(if (rem < warn) 0xFFF0A24A.toInt() else 0xFF81C784.toInt(), 1.5f, ctx); pivotX = 0f; scaleX = (rem / 100).toFloat().coerceIn(0f, 1f) }, FrameLayout.LayoutParams(-1, -1)) },
                                    LinearLayout.LayoutParams(-1, ctx.dpi(3)).apply { topMargin = ctx.dpi(5) })
                                s.entity?.let { e -> setOnClickListener { moreInfo(e) } } },
                                LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(6) }) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) })
                }
            }
            // Details
            if (card.optBoolean("show_details", true)) {
                data class Ch(val icon: String, val text: String, val tone: String)
                val chips = ArrayList<Ch>()
                fun clock(id: String?): String? { val s = sv(id) ?: return null
                    return try { val dt = java.time.OffsetDateTime.parse(s).atZoneSameInstant(java.time.ZoneId.systemDefault()); val now = java.time.LocalDate.now()
                        val tm = java.text.SimpleDateFormat("HH:mm", I18n.locale).format(java.util.Date(dt.toInstant().toEpochMilli()))
                        if (dt.toLocalDate() == now) tm else java.text.SimpleDateFormat("d. MMM", I18n.locale).format(java.util.Date(dt.toInstant().toEpochMilli())) + ", " + tm
                    } catch (e: Exception) { Ha.stateText(id!!, p.state(id)!!) } }
                if (run) { clock(ent("startTime"))?.let { chips += Ch("mdi:clock-start", t("printer_started").replace("{when}", it), "plain") }
                    clock(ent("endTime"))?.let { chips += Ch("mdi:clock-end", t("printer_ends").replace("{when}", it), "plain") } }
                num(ent("power"))?.let { chips += Ch("mdi:flash", "${nf(it)} W", "plain") }
                ent("online")?.let { o -> val on = p.state(o)?.state == "on"; chips += Ch(if (on) "mdi:wifi" else "mdi:wifi-off", t(if (on) "printer_online" else "printer_offline_chip"), if (on) "plain" else "error") }
                ent("error")?.let { e -> val v = sv(e); val clean = v == null || v == "off" || v == "0" || v == "none"
                    chips += Ch(if (clean) "mdi:check-circle-outline" else "mdi:alert-circle-outline", if (clean) t("printer_no_errors") else Ha.stateText(e, p.state(e)!!), if (clean) "ok" else "error") }
                val accs = card.optJSONArray("accessories")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                if (chips.isNotEmpty() || accs.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(sectionLabel(t("printer_details")))
                    if (chips.isNotEmpty()) addView(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply { for (c in chips) { val col = when (c.tone) { "ok" -> 0xFF81C784.toInt(); "error" -> M3.HEAT; else -> HaUi.alpha(C.TEXT, 0.7f) }
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(14f); setColor(when (c.tone) { "ok" -> M3.tint(col, 6f); "error" -> M3.tint(col, 8f); else -> 0 })
                                setStroke(ctx.dpi(1), HaUi.alpha(col, if (c.tone == "error") 0.45f else 0.3f)) }
                            addView(IconView(ctx, 14, false).apply { set(c.icon, col, false) }, LinearLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14)).apply { marginEnd = ctx.dpi(6) })
                            addView(M3.text(ctx, 11f, 500, col).apply { text = c.text }) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28))) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(12) })
                    for (a in accs) { val id = M3.str(a, "entity") ?: continue; val es = p.state(id); val on = es?.state == "on"
                        val nm = M3.str(a, "name") ?: es?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id
                        val pw = num(M3.str(a, "power_entity")); val col = M3.color(a.opt("color")) ?: accent
                        val right = if (pw != null && on) "${nf(pw)} W" else t(if (on) "printer_online" else "printer_off")
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(M3.tint(C.TEXT, 5f), 16f, ctx)
                            if (es == null) alpha = 0.4f
                            val wb = if (on) M3.tint(col, 20f) else M3.tint(C.TEXT, 8f)
                            addView(IconView(ctx, 17, false).apply { gravity = Gravity.CENTER; background = M3.rounded(wb, if (on) 9f else 14f, ctx); set(M3.str(a, "icon") ?: "mdi:power-plug-outline", if (on) col else HaUi.alpha(C.TEXT, 0.7f), false) },
                                LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginEnd = ctx.dpi(10) })
                            addView(M3.text(ctx, 13f, 500).apply { text = nm; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(M3.text(ctx, 12f, 500, if (on) col else C.TEXT).apply { text = right; alpha = if (on) 1f else 0.6f })
                            setOnClickListener { if (es == null) return@setOnClickListener; val send = { p.call("${id.substringBefore('.')}.toggle", JSONObject().put("entity_id", id)); Unit }
                                if (!on || card.optBoolean("confirm_power_off", true) == false) send() else confirm(t("printer_off_confirm").replace("{name}", nm), tOr("printer_off_confirm_body"), t("printer_switch_off"), send) } },
                            LinearLayout.LayoutParams(-1, ctx.dpi(46)).apply { topMargin = ctx.dpi(if (chips.isNotEmpty() && childCount == 2) 12 else 8) }) } })
            }
            card.optJSONArray("chips")?.let { a -> M3ApplianceCard.infoChips(p, card, (0 until a.length()).mapNotNull { a.optJSONObject(it) })?.let { f.add(it) } }
            f.alpha = if (state == "offline") 0.6f else 1f
        }
        val watched = HashSet<String>()
        fun watchAll() {
            val d = disc[entity]
            val ids = (listOf(entity) + CFG.values.mapNotNull { M3.str(card, it) } + (d?.first?.values ?: emptyList()) + (d?.second?.flatMap { listOfNotNull(it.entity, it.type, it.color, it.remaining) } ?: emptyList()) +
                (card.optJSONArray("ams_slots")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.flatMap { listOfNotNull(M3.str(it, "type_entity"), M3.str(it, "color_entity"), M3.str(it, "remaining_entity")) } } ?: emptyList()) +
                (card.optJSONArray("accessories")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.flatMap { listOfNotNull(M3.str(it, "entity"), M3.str(it, "power_entity")) } } ?: emptyList()) +
                (card.optJSONArray("chips")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { c -> M3.str(c, "entity") } } } ?: emptyList())).toSet()
            for (id in ids) if (watched.add(id)) { p.bind(id) { f.post { render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } } }
        }
        watchAll()
        if (entity !in disc) M3NasCard.registry(p) { reg -> disc[entity] = discover(reg, entity, p); watchAll(); f.post { render() } }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; camTick += 10_000; render(); f.postDelayed(this, 10_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 10_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        render()
        return f
    }
}
