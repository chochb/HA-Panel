package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-aquarium-card ab 2.16 (src/aquarium/aquarium-view.ts + shared/aquarium/model.ts): ein Akzent, jede Angabe einmal.
 * Kopf (oder Banner aus der Kamera), Wasser gegen Ziel (52/700 + Band mit Punkt), Lichttag (Kasten 22, Spur 6, Jetzt 4×14),
 * Geräte als Knopfgruppe (54 hoch, aus Pille 27 / an 18 in Akzentfläche, ausgeglichene Reihen), Pflege als Liste
 * (60 hoch, Gruppe 20/6, Knopf „Gefüttert“ mit Rückgängig). `variant: compact` bzw. eingeklappt = eine Zeile.
 */
object M3AquariumView {
    private const val DRY = 0xFF5DCAA5.toInt()
    private val MOMENTARY = mapOf("button" to "press", "input_button" to "press", "scene" to "turn_on", "script" to "turn_on")
    private val ACTIVE = setOf("on", "open", "heat", "cool", "auto", "playing", "home", "active", "heat_cool", "dry", "fan_only")
    private val SLOTS = listOf("light_day", "light_night", "pump", "heater", "co2")
    private val SLOT_ICON = mapOf("light_day" to "mdi:white-balance-sunny", "light_night" to "mdi:weather-night", "pump" to "mdi:pump", "heater" to "mdi:fire", "co2" to "mdi:molecule-co2")
    private val VITAL = Regex("heiz|heater|pump|filter", RegexOption.IGNORE_CASE)

    class Dev(val entity: String, val name: String?, val icon: String?, val mode: String, val slot: String?)
    class Phase(val type: String, val start: Int, val end: Int, val color: Int?)
    class LightNow(val on: Boolean, val pause: Boolean, val next: Int?)
    class Task(val key: String, val entity: String, val kind: String?, val name: String?, val icon: String?, val daily: Boolean, val intervalDays: Double?, val intervalEntity: String?, val dueTime: String?, val buttonLabel: String?, val action: JSONObject?)
    class Status(val state: String, val last: Long?, val days: Int? = null, val alert: Boolean = false)
    class Row(val icon: String, val name: String, val status: String, val due: Boolean, val alert: Boolean, val button: String?, val task: Task?, val entity: String)

    // ---- Modell (shared/aquarium/model.ts) ----
    private fun defaultMode(entity: String, name: String?, slot: String?): String = when {
        slot == "pump" || slot == "heater" -> "readonly"; slot != null -> "toggle"
        VITAL.containsMatchIn("${name ?: ""} $entity") -> "readonly"; else -> "toggle" }

    fun devices(cfg: JSONObject): List<Dev> {
        val out = ArrayList<Dev>()
        val list = cfg.optJSONArray("devices")
        if (list != null && list.length() > 0) {
            for (i in 0 until list.length()) { val d = list.optJSONObject(i) ?: continue; val e = M3.str(d, "entity") ?: continue
                out += Dev(e, M3.str(d, "name"), M3.str(d, "icon"), M3.str(d, "mode") ?: defaultMode(e, M3.str(d, "name"), null), null) }
            return out
        }
        for (s in SLOTS) { val d = cfg.optJSONObject(s) ?: continue; val e = M3.str(d, "entity") ?: continue
            out += Dev(e, M3.str(d, "name"), M3.str(d, "icon"), M3.str(d, "mode") ?: defaultMode(e, M3.str(d, "name"), s), s) }
        cfg.optJSONArray("extra_devices")?.let { a -> for (i in 0 until a.length()) { val d = a.optJSONObject(i) ?: continue; val e = M3.str(d, "entity") ?: continue
            out += Dev(e, M3.str(d, "name"), M3.str(d, "icon"), M3.str(d, "mode") ?: defaultMode(e, M3.str(d, "name"), null), null) } }
        return out
    }

    fun minutesOf(s: String?): Int? { val m = Regex("^(\\d{1,2}):(\\d{2})").find(s ?: "") ?: return null
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); return if (h < 24 && mi < 60) h * 60 + mi else null }

    fun parseDate(s: String?): Long? {
        if (s == null || s == "unknown" || s == "unavailable" || s.isEmpty()) return null
        return try { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) {
            try { java.time.LocalDateTime.parse(if (s.contains("T")) s else s.replace(" ", "T")).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e2: Exception) {
                try { java.time.LocalDate.parse(s).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e3: Exception) { null } } }
    }

    /** Kalendertage zwischen a und b (lokal). */
    fun dayDiff(a: Long, b: Long): Int { val z = java.time.ZoneId.systemDefault()
        return java.time.temporal.ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(a).atZone(z).toLocalDate(), java.time.Instant.ofEpochMilli(b).atZone(z).toLocalDate()).toInt() }

    fun phases(cfg: JSONObject, p: Panel): List<Phase> {
        val out = ArrayList<Phase>()
        fun resolve(v: String?): Int? { if (v == null) return null
            return if (Regex("^[a-z_]+\\.[a-z0-9_]+$").matches(v)) minutesOf(p.state(v)?.state) else minutesOf(v) }
        val sch = cfg.optJSONArray("schedule")
        if (sch != null && sch.length() > 0) {
            for (i in 0 until sch.length()) { val e = sch.optJSONObject(i) ?: continue
                val s = resolve(M3.str(e, "from") ?: M3.str(e, "start")) ?: continue; val en = resolve(M3.str(e, "to") ?: M3.str(e, "end")) ?: continue
                if (s == en) continue
                out += Phase(M3.str(e, "type") ?: M3.str(e, "device") ?: "day", s, en, M3.color(e.opt("color"))) }
            return out
        }
        M3.str(cfg, "schedule_entity")?.let { id -> val day = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")[java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1]
            p.state(id)?.attrs?.optJSONArray(day)?.let { a -> for (i in 0 until a.length()) { val r = a.optJSONObject(i) ?: continue
                val s = minutesOf(r.optString("from")) ?: continue; val e = minutesOf(r.optString("to")) ?: continue; if (s != e) out += Phase("day", s, e, null) } } }
        return out
    }

    fun segments(ph: Phase): List<Pair<Int, Int>> = if (ph.end > ph.start) listOf(ph.start to ph.end) else listOfNotNull(ph.start to 1440, if (ph.end > 0) 0 to ph.end else null)
    private fun covers(ph: Phase, m: Int) = if (ph.end > ph.start) m >= ph.start && m < ph.end else m >= ph.start || m < ph.end
    private fun lightOn(ps: List<Phase>, min: Int): Boolean { val m = ((min % 1440) + 1440) % 1440
        return ps.any { (it.type == "day" || it.type == "on") && covers(it, m) } && ps.none { it.type == "pause" && covers(it, m) } }
    fun lightNow(ps: List<Phase>, nowMin: Int): LightNow? {
        if (ps.none { it.type == "day" || it.type == "on" }) return null
        val on = lightOn(ps, nowMin); val pause = !on && ps.any { it.type == "pause" && covers(it, nowMin) }
        for (i in 1..1440) if (lightOn(ps, nowMin + i) != on) return LightNow(on, pause, (nowMin + i) % 1440)
        return LightNow(on, pause, null)
    }

    fun tasks(cfg: JSONObject): List<Task> {
        val out = ArrayList<Task>()
        M3.str(cfg, "feeding_entity")?.let { out += Task("feeding", it, "feeding", null, null, true, null, null, M3.str(cfg, "feeding_due_time") ?: "19:00:00", null, null) }
        M3.str(cfg, "cleaning_entity")?.let { out += Task("cleaning", it, "cleaning", null, null, false, cfg.optDouble("cleaning_interval", 14.0), M3.str(cfg, "cleaning_interval_entity"), null, null, null) }
        cfg.optJSONArray("tasks")?.let { a -> for (i in 0 until a.length()) { val t = a.optJSONObject(i) ?: continue; val e = M3.str(t, "last") ?: M3.str(t, "entity") ?: continue
            val iv = if (t.has("interval_days")) t.optDouble("interval_days").takeIf { !it.isNaN() && it > 0 } else null
            out += Task("task$i", e, null, M3.str(t, "name"), M3.str(t, "icon"), t.optBoolean("daily", false) || iv == null, iv, null, M3.str(t, "due_time"), M3.str(t, "button_label"), t.optJSONObject("action")) } }
        return out
    }

    fun taskStatus(task: Task, state: String?, now: Long, interval: Double?): Status {
        val last = parseDate(state)
        if (last != null && dayDiff(last, now) <= 0) return Status("done", last)
        if (task.daily) {
            val since = last?.let { dayDiff(it, now) }
            if (since != null && since > 2) return Status("due", last, alert = true)
            if (since != null && since > 1) return Status("due", last)
            val due = minutesOf(task.dueTime); val lt = java.time.LocalTime.now(); val nowMin = lt.hour * 60 + lt.minute
            return if (due == null || nowMin >= due) Status("due", last) else Status("pending", last)
        }
        if (last == null) return Status("due", null)
        val left = Math.round(interval ?: task.intervalDays ?: 14.0).toInt() - dayDiff(last, now)
        if (left > 0) return Status("ok", last, left)
        val over = Math.max(0, -left)
        return Status("due", last, over, over > 2)
    }

    fun cameraMode(cfg: JSONObject): String = when {
        M3.str(cfg, "camera_entity") == null -> "none"
        M3.str(cfg, "camera_mode") != null -> cfg.optString("camera_mode")
        cfg.optString("camera_style") == "banner" -> "banner"
        cfg.optString("camera_style") == "none" -> "none"
        else -> "button"
    }

    // ---- Ansicht ----
    fun create(card: JSONObject, p: Panel, compact: Boolean): View {
        val ctx = p.act
        val f = M3Frame(p, card)
        fun t(k: String) = M3.t(ctx, k)
        fun nf(v: Double, d: Int = 1) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = d; maximumFractionDigits = d }.format(v)
        fun nfMax(v: Double, d: Int) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = d }.format(v)
        fun st(id: String?) = id?.let { p.state(it) }
        fun num(id: String?): Double? { val s = st(id) ?: return null
            val raw = if (id!!.startsWith("climate.")) s.attrs.opt("temperature")?.toString() else s.state
            return raw?.toDoubleOrNull()?.takeIf { !it.isNaN() } }
        val h12 = M3.use12h(card, ctx)
        fun clock(ms: Long) = java.text.SimpleDateFormat(if (h12) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))
        fun clockAt(min: Int): String { val c = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, (min / 60) % 24); set(java.util.Calendar.MINUTE, min % 60) }; return clock(c.timeInMillis) }
        fun whenText(d: Long, now: Long): String { val diff = dayDiff(d, now)
            return when { diff <= 0 -> "${t("aq_today")} ${clock(d)}"; diff == 1 -> "${t("aq_yesterday")} ${clock(d)}"
                diff < 7 -> "${java.text.SimpleDateFormat("EEE", I18n.locale).format(java.util.Date(d))} ${clock(d)}"
                else -> java.text.SimpleDateFormat("d. MMM", I18n.locale).format(java.util.Date(d)) } }
        fun isOn(id: String): Boolean { val s = st(id) ?: return false; return id.substringBefore('.') !in MOMENTARY && s.state in ACTIVE }
        fun details(id: String?) { if (id != null) M3DetailSheet.open(p, card, id) }

        val accent = M3.color(card.opt("accent_color")) ?: DRY
        val coral = M3.HEAT; val warn = M3.SOLAR
        val name = M3.str(card, "name") ?: t("aq_default_name")
        val icon = M3.str(card, "icon") ?: "mdi:fish"
        val collapsible = !compact && card.optBoolean("collapsible", false)
        val foldEntity = M3.str(card, "collapse_state_entity")
        var folded = collapsible && (foldEntity?.let { st(it)?.state == "on" } ?: card.optBoolean("default_collapsed", false))
        var camTick = 0L
        val camImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.55f }
        var camSrc: String? = null
        var undo: Pair<String, (() -> Unit)?>? = null
        lateinit var render: () -> Unit
        val undoHide = Runnable { undo = null; render() }

        fun pressDevice(d: Dev, dn: String, unavailable: Boolean) {
            if (unavailable) return
            if (d.mode == "readonly") { details(d.entity); return }
            val dom = d.entity.substringBefore('.')
            val run = { MOMENTARY[dom]?.let { p.call("$dom.$it", JSONObject().put("entity_id", d.entity)) } ?: p.call("homeassistant.toggle", JSONObject().put("entity_id", d.entity)); Unit }
            if (d.mode == "confirm") { val on = isOn(d.entity)
                val dlg = M3SheetDialog(p, card, t(if (on) "aq_confirm_off" else "aq_confirm_on").replace("{name}", dn))
                dlg.footerAction(t("alarm_cancel"), false) { dlg.dismiss() }; dlg.footerAction(t(if (on) "aq_turn_off" else "aq_turn_on"), true) { dlg.dismiss(); run() }; dlg.show(); return }
            run()
        }

        fun logTask(r: Row) {
            val task = r.task ?: return
            if (task.action != null) { M3.run(p, task.action, task.entity, card = card); return }
            val s = st(task.entity); val prev = s?.state; val dom = task.entity.substringBefore('.')
            when {
                dom == "input_datetime" -> { val n = java.time.LocalDateTime.now().withNano(0); val data = JSONObject()
                    if (s?.attrs?.optBoolean("has_date", true) != false) data.put("date", n.toLocalDate().toString())
                    if (s?.attrs?.optBoolean("has_time", true) != false) data.put("time", n.toLocalTime().toString())
                    p.call("input_datetime.set_datetime", JSONObject().put("entity_id", task.entity), data) }
                dom in MOMENTARY -> p.call("$dom.${MOMENTARY[dom]}", JSONObject().put("entity_id", task.entity))
                else -> return
            }
            val back: (() -> Unit)? = if (dom == "input_datetime" && prev != null && prev != "unknown" && prev != "unavailable") {
                val hd = s?.attrs?.optBoolean("has_date", true) != false; val ht = s?.attrs?.optBoolean("has_time", true) != false
                ({ p.call("input_datetime.set_datetime", JSONObject().put("entity_id", task.entity), JSONObject().put(if (hd && ht) "datetime" else if (hd) "date" else "time", prev)) })
            } else null
            undo = t("aq_logged").replace("{name}", r.name) to back
            f.removeCallbacks(undoHide); f.postDelayed(undoHide, 5000); render()
        }

        fun round(ic: String, desc: String, onClick: () -> Unit) = M3Button(ctx, 22f, 14f) { onClick() }.apply { bind(M3.tint(C.TEXT, 7f), C.TEXT, ic); contentDescription = desc }

        render = render@{
            f.removeAllViews()
            val now = System.currentTimeMillis()
            val lt = java.time.LocalTime.now(); val nowMin = lt.hour * 60 + lt.minute
            val neutral = M3.tint(C.TEXT, 7f)
            val accentTint = M3.tint(accent, card.optDouble("accent_opacity", 18.0).toFloat())
            val accentFg = M3.ink(accent, accentTint)
            val coralTint = M3.tint(coral, 20f); val warnTint = M3.tint(warn, 16f)
            val phs = phases(card, p); val light = lightNow(phs, nowMin)
            val devs = devices(card)
            // Pflege
            val rows = ArrayList<Row>()
            // leak_entities (2.17, #117): ein nasser Melder steht rot vor allem anderen
            for (id in M3.list(card.optJSONArray("leak_entities")).map { it.toString() }) { val ls = st(id) ?: continue
                if (ls.state == "on") rows += Row("mdi:water-alert", t("aq_leak"), ls.attrs.optString("friendly_name").ifEmpty { id }, true, true, null, null, id) }
            for (task in tasks(card)) { val s = st(task.entity); val ss = taskStatus(task, s?.state, now, num(task.intervalEntity))
                val tn = task.name ?: when (task.kind) { "feeding" -> t("aq_feed"); "cleaning" -> t("aq_clean"); else -> s?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: task.entity }
                val ti = task.icon ?: when (task.kind) { "feeding" -> "mdi:fish"; "cleaning" -> "mdi:water-outline"; else -> "mdi:checkbox-marked-circle-outline" }
                val btn = task.buttonLabel ?: when (task.kind) { "feeding" -> t("aq_fed_btn"); "cleaning" -> t("aq_cleaned_btn"); else -> t("aq_done_btn") }
                val lastTx = ss.last?.let { t("aq_last").replace("{when}", whenText(it, now)) } ?: ""
                val stTx = when (ss.state) {
                    "done" -> t("aq_done_today")
                    "ok" -> if (ss.days == 1) t("aq_tomorrow") else t("aq_in_days").replace("{n}", ss.days.toString())
                    "pending" -> listOf(t("aq_not_yet"), lastTx).filter { it.isNotEmpty() }.joinToString(" · ")
                    else -> when { ss.last == null -> t("aq_never"); ss.days == null -> listOf(t("aq_not_yet"), lastTx).joinToString(" · ")
                        ss.days == 0 -> "${t("aq_due")} · $lastTx"; else -> t(if (ss.days == 1) "aq_due_since_1" else "aq_due_since").replace("{n}", ss.days.toString()) } }
                rows += Row(ti, tn, stTx, ss.state == "due", ss.alert, if (ss.state == "due" || ss.state == "pending") btn else null, task, task.entity) }
            M3.str(card, "water_level_entity")?.let { if (st(it)?.state == "on") rows += Row("mdi:waves-arrow-up", t("aq_water_low"), t("aq_water_top_up"), true, false, null, null, it) }
            val open = rows.count { it.due }
            // Wasser
            val wId = M3.str(card, "water_temperature_entity"); val wSt = st(wId)
            val wVal = wSt?.state?.toDoubleOrNull(); val wUnit = wSt?.attrs?.optString("unit_of_measurement")?.ifEmpty { null } ?: "°C"
            val tol = card.optDouble("tolerance", 1.0)
            val tgt = num(M3.str(card, "target_entity")) ?: card.optDouble("target").takeIf { card.has("target") && !it.isNaN() }
            val (lo, hi, target) = if (tgt != null) Triple(tgt - tol, tgt + tol, tgt) else card.optJSONArray("target_range").let { a ->
                val l = a?.optDouble(0, 24.0) ?: 24.0; val h = a?.optDouble(1, 26.0) ?: 26.0; Triple(Math.min(l, h), Math.max(l, h), (l + h) / 2) }
            val tState = wVal?.let { if (it < lo) "below" else if (it > hi) "above" else "in" }
            val tDelta = wVal?.let { if (it < lo) target - it else if (it > hi) it - target else 0.0 } ?: 0.0
            val tempColor = if (tState == "below" || tState == "above") M3.ink(coral, M3.surface) else M3.ink(accent, M3.surface)
            fun phaseLabel() = light?.let { t(if (it.on) "aq_day" else if (it.pause) "aq_pause" else "aq_night") }
            fun summary(): CharSequence { val openTx = if (open == 0) t("aq_all_done") else if (open == 1) t("aq_task_open") else t("aq_tasks_open").replace("{n}", open.toString())
                return android.text.SpannableStringBuilder().apply { phaseLabel()?.let { append("$it · ") }; val s0 = length; append(openTx)
                    if (open > 0) setSpan(android.text.style.ForegroundColorSpan(M3.ink(warn, M3.surface)), s0, length, 0) } }
            fun tempView() = M3.text(ctx, 22f, 700, tempColor).apply { text = wVal?.let { "${nf(it)}°" } ?: ""; visibility = if (wVal == null) View.GONE else View.VISIBLE }
            fun header(h: M3Header, sub: CharSequence) { h.bind(icon, accent, card.optDouble("accent_opacity", 18.0).toFloat(), name, sub)
                h.sub.alpha = 1f; h.sub.setTextColor(HaUi.alpha(C.TEXT, 0.68f * 0.65f + 0.2f)) }

            if (compact) {
                val h = M3Header(ctx); header(h, summary())
                h.right.addView(tempView())
                val ta = card.optJSONObject("tap_action"); val leads = ta?.optString("action") == "navigate" || ta?.optString("action") == "url"
                if (leads) h.right.addView(IconView(ctx, 20, false).apply { set("mdi:chevron-right", HaUi.alpha(C.TEXT, 0.5f), false) }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)).apply { marginStart = ctx.dpi(8) })
                h.setOnClickListener { M3.run(p, ta ?: JSONObject().put("action", "more-info"), wId, card = card) }
                f.add(h)
                undoBar(f, ctx, undo, accent) { undo = null; render() }
                return@render
            }

            val camId = M3.str(card, "camera_entity"); val camSt = st(camId); val cam = cameraMode(card)
            fun camUrl(): String? { val tok = camSt?.attrs?.optString("access_token")?.ifEmpty { null } ?: return null; return "/api/camera_proxy/$camId?token=$tok&t=${camTick / 10_000}" }
            val bannerUrl = if (!folded && cam == "banner" && camSt != null && camSt.state != "unavailable") camUrl() else null
            val h = M3Header(ctx); header(h, if (folded) summary() else M3.str(card, "subtitle") ?: "")
            if (folded) h.right.addView(tempView())
            val camButton = camId != null && (cam == "button" || (cam == "banner" && bannerUrl == null))
            if (camButton && !folded) h.right.addView(round("mdi:video-outline", t("aq_camera")) { if (camId!!.startsWith("camera.")) CameraFull.show(p, camId) else details(camId) },
                LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(8) })
            if (collapsible) h.right.addView(round("mdi:chevron-down", name) {
                folded = !folded; if (foldEntity != null) p.callEntity("input_boolean.turn_${if (folded) "on" else "off"}", foldEntity); render() }.apply { this.icon.rotation = if (folded) 0f else 180f },
                LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(8) })
            if (bannerUrl != null) {
                f.add(object : FrameLayout(ctx) {
                    override fun onMeasure(w: Int, hs: Int) { val bh = MeasureSpec.getSize(w) * 6 / 16
                        super.onMeasure(w, hs); if (measuredHeight < bh) super.onMeasure(w, MeasureSpec.makeMeasureSpec(bh, MeasureSpec.EXACTLY)) } }.apply {
                    (camImg.parent as? android.view.ViewGroup)?.removeView(camImg); addView(camImg, FrameLayout.LayoutParams(-1, -1))
                    addView(View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0, M3.surface)) }, FrameLayout.LayoutParams(-1, -1))
                    if (bannerUrl != camSrc) { camSrc = bannerUrl; Images.load(bannerUrl, camImg, ctx.dpi(480), false) {} }
                    h.minimumHeight = ctx.dpi(72); addView(h, FrameLayout.LayoutParams(-1, -2))
                    setOnClickListener { if (camId!!.startsWith("camera.")) CameraFull.show(p, camId) else details(camId) } })
            } else f.add(h)
            if (folded) { undoBar(f, ctx, undo, accent) { undo = null; render() }; return@render }

            // Hero
            if (wId != null) {
                val smin = card.optDouble("scale_min", 18.0); val smax = card.optDouble("scale_max", 30.0)
                fun pct(v: Double) = (((v - smin) / (if (smax - smin == 0.0) 1.0 else smax - smin)) * 100).coerceIn(0.0, 100.0).toFloat()
                val devHeater = devs.firstOrNull { it.slot == "heater" } ?: devs.firstOrNull { it.slot == null && Regex("heiz|heater", RegexOption.IGNORE_CASE).containsMatchIn("${it.name ?: ""} ${it.entity}") }
                val heaterOn = devHeater != null && isOn(devHeater.entity)
                val watts = num(M3.str(card, "heater_power_entity"))
                val noPower = heaterOn && M3.str(card, "heater_power_entity") != null && watts != null && watts <= 0
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(M3.text(ctx, 52f, 700, tempColor).apply { includeFontPadding = false; letterSpacing = -0.03f
                            text = android.text.SpannableStringBuilder(wVal?.let { nf(it) } ?: "–").apply { val s0 = length; append(" $wUnit")
                                setSpan(android.text.style.RelativeSizeSpan(20f / 52f), s0, length, 0); setSpan(android.text.style.SuperscriptSpan(), s0, length, 0) } }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                            val (pBg, pFg, pIc, pTx) = when (tState) {
                                null -> listOf(neutral, C.TEXT, null, t("unavailable"))
                                "in" -> listOf(accentTint, accentFg, "mdi:check-circle-outline", t("aq_in_range"))
                                else -> listOf(coralTint, M3.ink(coral, coralTint, 4.5), if (tState == "below") "mdi:fire" else "mdi:thermometer-high", t(if (tState == "below") "aq_below" else "aq_above").replace("{x}", nf(tDelta))) }
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(pBg as Int, 16f, ctx)
                                (pIc as String?)?.let { addView(IconView(ctx, 16, false).apply { set(it, pFg as Int, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) }) }
                                addView(M3.text(ctx, 13f, 600, pFg as Int).apply { text = pTx as String; maxLines = 1 }) }, LinearLayout.LayoutParams(-2, ctx.dpi(32)))
                            val tt = listOf(t("aq_target").replace("{t}", "${nf(target)} $wUnit"), if (heaterOn && tState == "below") t("aq_heater_running") else "").filter { it.isNotEmpty() }.joinToString(" · ")
                            addView(M3.text(ctx, 12f, 400).apply { text = tt; alpha = 0.55f; gravity = Gravity.END }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
                            if (noPower) addView(M3.text(ctx, 12f, 400, M3.ink(coral, M3.surface)).apply { text = t("aq_heater_no_power"); gravity = Gravity.END }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
                        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) }) })
                    val bLo = pct(lo); val bHi = pct(hi); val dot = wVal?.let { pct(it) }
                    val dotCol = if (tState == "below" || tState == "above") coral else accent
                    addView(object : View(ctx) { val pn = Paint(Paint.ANTI_ALIAS_FLAG)
                        override fun onDraw(c: Canvas) { val d = resources.displayMetrics.density; val w = width.toFloat(); val r = 7 * d; val x0 = r; val ww = w - 2 * r
                            pn.color = neutral; c.drawRoundRect(0f, 5 * d, w, 9 * d, 2 * d, 2 * d, pn)
                            pn.color = HaUi.alpha(accent, 0.45f); c.drawRoundRect(x0 + ww * bLo / 100, 5 * d, x0 + ww * bHi / 100, 9 * d, 2 * d, 2 * d, pn)
                            dot?.let { val cx = x0 + ww * it / 100; pn.color = M3.surface; c.drawCircle(cx, r, r + 3 * d, pn); pn.color = dotCol; c.drawCircle(cx, r, r, pn) } } },
                        LinearLayout.LayoutParams(-1, ctx.dpi(14)).apply { topMargin = ctx.dpi(10) })
                    addView(FrameLayout(ctx).apply {
                        addView(M3.text(ctx, 11f, 400).apply { text = "${nf(smin, 0)}°"; alpha = 0.5f }, FrameLayout.LayoutParams(-2, -2, Gravity.START))
                        addView(M3.text(ctx, 11f, 400).apply { text = "${nf(smax, 0)}°"; alpha = 0.5f }, FrameLayout.LayoutParams(-2, -2, Gravity.END))
                        val mid = M3.text(ctx, 11f, 400).apply { text = t("aq_target_range"); alpha = 0.5f; maxLines = 1 }
                        addView(mid, FrameLayout.LayoutParams(-2, -2))
                        addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ -> mid.translationX = ((r - l) * (bLo + bHi) / 200f - mid.width / 2f).coerceIn(0f, ((r - l) - mid.width).toFloat().coerceAtLeast(0f)) } },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(2) })
                    val ph = num(M3.str(card, "ph_entity")); val tdsId = M3.str(card, "tds_entity"); val tds = num(tdsId)
                    val values = listOfNotNull(ph?.let { "pH ${nfMax(it, 1)}" }, tds?.let { "TDS ${nfMax(it, 0)} ${st(tdsId)?.attrs?.optString("unit_of_measurement")?.ifEmpty { null } ?: "ppm"}" })
                    if (values.isNotEmpty()) addView(M3.text(ctx, 12f, 400).apply { text = values.joinToString(" · "); alpha = 0.55f }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
                    setOnClickListener { details(wId) } })
            }

            // Lichttag
            if (light != null && card.optBoolean("show_schedule", true)) {
                val whenTx = light.next?.let { t(if (light.on) "aq_light_until" else "aq_light_from").replace("{time}", clockAt(it)) } ?: ""
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(14), ctx.dpi(16), ctx.dpi(10)); background = M3.rounded(neutral, 22f, ctx)
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(IconView(ctx, 20, false).apply { set(if (light.on) "mdi:white-balance-sunny" else if (light.pause) "mdi:pause-circle-outline" else "mdi:weather-night", if (light.on) M3.LIGHT else M3.GRID, false) },
                            LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)).apply { marginEnd = ctx.dpi(10) })
                        addView(M3.text(ctx, 15f, 600).apply { text = phaseLabel() }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(M3.text(ctx, 13f, 400).apply { text = whenTx; alpha = 0.6f }) })
                    addView(object : View(ctx) { val pn = Paint(Paint.ANTI_ALIAS_FLAG)
                        override fun onDraw(c: Canvas) { val d = resources.displayMetrics.density; val w = width.toFloat()
                            fun col(ph: Phase) = ph.color ?: when (ph.type) { "night" -> M3.GRID; "co2" -> M3.OK; else -> M3.LIGHT }
                            val track = HaUi.alpha(C.TEXT, 0.10f)
                            pn.color = track; c.drawRoundRect(0f, 4 * d, w, 10 * d, 3 * d, 3 * d, pn)
                            for ((types, a) in listOf(setOf("night") to 0.35f, setOf("day", "on") to 0.85f)) for (ph in phs.filter { it.type in types }) for ((s, e) in segments(ph)) {
                                pn.color = HaUi.alpha(col(ph), a); c.drawRoundRect(w * s / 1440f, 4 * d, w * e / 1440f, 10 * d, 3 * d, 3 * d, pn) }
                            for (ph in phs.filter { it.type == "pause" }) for ((s, e) in segments(ph)) { pn.color = M3.mix(neutral, C.TEXT, 0.10f); c.drawRect(w * s / 1440f, 4 * d, w * e / 1440f, 10 * d, pn) }
                            for (ph in phs.filter { it.type == "co2" }) for ((s, e) in segments(ph)) { pn.color = HaUi.alpha(col(ph), 0.8f); c.drawRoundRect(w * s / 1440f, 12 * d, w * e / 1440f, 14 * d, d, d, pn) }
                            val nx = w * nowMin / 1440f; pn.color = neutral; c.drawRoundRect(nx - 4 * d, -2 * d, nx + 4 * d, 16 * d, 4 * d, 4 * d, pn)
                            pn.color = C.TEXT; c.drawRoundRect(nx - 2 * d, 0f, nx + 2 * d, 14 * d, 2 * d, 2 * d, pn) } },
                        LinearLayout.LayoutParams(-1, ctx.dpi(14)).apply { topMargin = ctx.dpi(10) })
                    addView(LinearLayout(ctx).apply { for ((i, hh) in listOf(0, 6, 12, 18, 24).withIndex()) { if (i > 0) addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        addView(M3.text(ctx, 11f, 400).apply { alpha = 0.5f; text = if (h12) java.text.SimpleDateFormat("h a", I18n.locale).format(java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, hh % 24) }.time) else hh.toString() }) } },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(10) }) })
            }

            fun sectionHead(left: CharSequence, aside: String?) = LinearLayout(ctx).apply { setPadding(ctx.dpi(4), 0, ctx.dpi(4), ctx.dpi(5))
                addView(M3.text(ctx, 13f, 500).apply { text = left; alpha = 0.7f }, LinearLayout.LayoutParams(0, -2, 1f))
                aside?.let { addView(M3.text(ctx, 13f, 500).apply { text = it; alpha = 0.7f }) } }

            // Geräte
            if (devs.isNotEmpty()) {
                val per = Math.max(1, Math.min(8, Math.round(card.optDouble("max_devices_per_row", 5.0)).toInt()))
                val rowCount = (devs.size + per - 1) / per; val size = (devs.size + rowCount - 1) / rowCount
                val pwId = M3.str(card, "power_entity"); val pw = num(pwId)
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(sectionHead(t("aq_devices"), pw?.let { "${nfMax(it, 0)} ${st(pwId)?.attrs?.optString("unit_of_measurement")?.ifEmpty { null } ?: "W"}" }))
                    devs.chunked(size).forEachIndexed { ri, row -> addView(LinearLayout(ctx).apply {
                        row.forEachIndexed { ci, d -> val s = st(d.entity); val unav = s == null || s.state == "unavailable"; val on = !unav && isOn(d.entity)
                            val dn = d.name ?: d.slot?.let { t("aq_slot_$it") } ?: s?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: d.entity
                            val di = d.icon ?: d.slot?.let { SLOT_ICON[it] } ?: s?.attrs?.optString("icon")?.ifEmpty { null } ?: "mdi:power-socket-eu"
                            val fg = if (on) M3.on(accent) else C.TEXT
                            addView(FrameLayout(ctx).apply { background = M3.rounded(if (on) accent else neutral, if (on) 18f else 27f, ctx); if (unav) alpha = 0.45f
                                contentDescription = "$dn: ${if (unav) t("unavailable") else t(if (on) "aquarium_state_on" else "off")}"
                                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0)
                                    addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(di, fg, false) }, LinearLayout.LayoutParams(ctx.dpi(22), ctx.dpi(22)))
                                    addView(M3.text(ctx, 12f, 600, fg).apply { text = dn; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) }) },
                                    FrameLayout.LayoutParams(-1, -1))
                                if (unav) addView(IconView(ctx, 14, false).apply { set("mdi:alert", M3.ink(warn, M3.surface), false) }, FrameLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14), Gravity.END or Gravity.TOP).apply { topMargin = ctx.dpi(6); rightMargin = ctx.dpi(10) })
                                setOnClickListener { pressDevice(d, dn, unav) }
                                setOnLongClickListener { details(d.entity); true } },
                                LinearLayout.LayoutParams(0, ctx.dpi(54), 1f).apply { if (ci > 0) marginStart = ctx.dpi(6) }) } },
                        LinearLayout.LayoutParams(-1, -2).apply { if (ri > 0) topMargin = ctx.dpi(3) }) } })
            }

            // Pflege
            if (rows.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                val head = android.text.SpannableStringBuilder(t("aq_care"))
                if (open > 0) { head.append(" · "); val s0 = head.length; head.append(t("aq_care_open").replace("{n}", open.toString()))
                    head.setSpan(android.text.style.ForegroundColorSpan(M3.ink(if (rows.any { it.alert }) coral else warn, M3.surface)), s0, head.length, 0) }
                addView(sectionHead(head, null))
                rows.forEachIndexed { i, r -> val dc = if (r.alert) coral else warn; val bg = if (r.alert) coralTint else if (r.due) warnTint else neutral
                    val d = ctx.resources.displayMetrics.density; val top = (if (i == 0) 20 else 6) * d; val bot = (if (i == rows.size - 1) 20 else 6) * d
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(60); setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8))
                        background = GradientDrawable().apply { setColor(bg); cornerRadii = floatArrayOf(top, top, top, top, bot, bot, bot, bot) }
                        val well = if (r.due) M3.tint(dc, 30f) else accentTint
                        addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; background = M3.rounded(well, 14f, ctx); set(r.icon, if (r.due) M3.ink(dc, well) else accentFg, false) }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 14f, 600).apply { text = r.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                            addView(M3.text(ctx, 12f, 400, if (r.due) M3.ink(dc, bg, 4.5) else C.TEXT).apply { text = r.status; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; if (!r.due) alpha = 0.6f },
                                LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12); marginEnd = ctx.dpi(8) })
                        if (r.button != null) addView(M3Button(ctx, 20f, 12f) { logTask(r) }.apply {
                            if (r.due) bind(dc, M3.on(dc), null, r.button) else bind(accentTint, accentFg, null, r.button); label.textSize = 14f; setPadding(ctx.dpi(18), 0, ctx.dpi(18), 0) },
                            LinearLayout.LayoutParams(-2, ctx.dpi(40)))
                        else if (!r.due) addView(IconView(ctx, 24, false).apply { set("mdi:check-circle-outline", M3.ink(accent, neutral), false) }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.dpi(4) })
                        setOnClickListener { details(r.entity) } }, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = ctx.dpi(3) }) } })
            undoBar(f, ctx, undo, accent) { undo = null; render() }
        }

        val ids = (listOf("water_temperature_entity", "target_entity", "heater_power_entity", "ph_entity", "tds_entity", "power_entity", "water_level_entity", "camera_entity", "schedule_entity", "collapse_state_entity").mapNotNull { M3.str(card, it) } +
            M3.list(card.optJSONArray("leak_entities")).map { it.toString() } +
            devices(card).map { it.entity } + tasks(card).flatMap { listOfNotNull(it.entity, it.intervalEntity) } +
            (card.optJSONArray("schedule")?.let { a -> (0 until a.length()).flatMap { i -> a.optJSONObject(i)?.let { e -> listOfNotNull(M3.str(e, "from"), M3.str(e, "to"), M3.str(e, "start"), M3.str(e, "end")).filter { it.contains('.') } } ?: emptyList() } } ?: emptyList())).toSet()
        for (id in ids) { p.bind(id) { f.post {
            if (id == foldEntity && collapsible) folded = p.state(id)?.state == "on"
            render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } } }
        val bannerOn = cameraMode(card) == "banner"
        val refresh = card.optInt("camera_refresh", 10).coerceAtLeast(0)
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return
            val step = if (bannerOn && refresh > 0) refresh * 1000L else 60_000L; camTick += 10_000; render(); f.postDelayed(this, step) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, if (bannerOn && refresh > 0) refresh * 1000L else 60_000L) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        render()
        return f
    }

    /** Ersatz für showSnackbar: Zeile „… erfasst · Rückgängig“ unten in der Karte, 5 s. */
    private fun undoBar(f: M3Frame, ctx: android.content.Context, undo: Pair<String, (() -> Unit)?>?, accent: Int, close: () -> Unit) {
        val u = undo ?: return
        f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), 0, ctx.dpi(8), 0); background = M3.rounded(M3.mix(M3.surface, C.TEXT, 0.85f), 12f, ctx)
            val fg = M3.on(M3.mix(M3.surface, C.TEXT, 0.85f))
            addView(M3.text(ctx, 14f, 400, fg).apply { text = u.first; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
            u.second?.let { back -> addView(M3Button(ctx, 16f, 8f) { back(); close() }.apply { bind(0, M3.ink(accent, M3.mix(M3.surface, C.TEXT, 0.85f)), null, M3.t(ctx, "aq_undo")) }, LinearLayout.LayoutParams(-2, ctx.dpi(36))) } },
            LinearLayout.LayoutParams(-1, ctx.dpi(48)))
    }
}
