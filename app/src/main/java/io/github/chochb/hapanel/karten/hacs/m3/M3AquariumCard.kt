package io.github.chochb.hapanel

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-aquarium-card variant: classic (Layout vor 2.16; neu: M3AquariumView.kt) (src/m3-aquarium-card.ts + shared/aquarium-feeding.ts): Kopf (Symbol 46/17 oder Kamera-Vorschau 56/19,
 * Wassertemperatur 21/700 in Zielbereichsfarbe), Kamera als Banner/Live/aufklappbar, Tagesplan (Spur 16/8, Phasen, Jetzt-Marke 4×28,
 * Stunden 0/6/12/18/24), Geräte-Kacheln (Tag/Nacht/Pumpe/Heizer/CO₂/Säubern/Füttern/weitere; aus 19 → an 13, Tönung 6/17 %),
 * Chips (28/14; Temperatur-Abweichung, Heizer ohne Leistung, Säubern, Füttern, Wasserstand, pH, TDS, Leistung; max. 4 + „+n“).
 */
object M3AquariumCard : CardType {
    override val types = setOf("custom:m3-aquarium-card")
    override val specs = mapOf("custom:m3-aquarium-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "camera_entity", "camera_live_on_tap", "camera_mode", "camera_refresh", "camera_style", "card_background", "card_version", "cleaning_entity", "cleaning_interval", "cleaning_interval_entity", "cleaning_notify_service", "cleaning_notify_time", "co2", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "devices", "extra_devices", "feeding_due_time", "feeding_entity", "feeding_notify_automation_id", "feeding_notify_enabled", "feeding_notify_service", "glass_background", "heater", "heater_power_entity", "icon", "leak_entities", "light_day", "light_night", "max_devices_per_row", "name", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "ph_entity", "power_entity", "pump", "radius", "scale_max", "scale_min", "schedule", "schedule_entity", "scroll_duration", "scroll_on_expand", "secondary_text_color", "show_schedule", "subtitle", "tap_action", "target", "target_entity", "target_range", "tasks", "tds_entity", "text_color", "tile_tint_opacity", "tolerance", "variant", "water_level_entity", "water_temperature_entity"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? = when (card.optString("variant")) {
        "classic" -> classic(card, p)
        else -> M3AquariumView.create(card, p, card.optString("variant") == "compact")
    }

    private const val DRY = 0xFF5DCAA5.toInt()
    private val SLOTS = listOf(Triple("light_day", "Tag", "mdi:white-balance-sunny") to M3.LIGHT, Triple("light_night", "Nacht", "mdi:weather-night") to M3.GRID,
        Triple("pump", "Pumpe", "mdi:pump") to M3.COOL, Triple("heater", "Heizer", "mdi:radiator") to M3.HEAT, Triple("co2", "CO₂", "mdi:molecule-co2") to DRY)
    private val MOMENTARY = setOf("button", "input_button", "scene", "script", "input_datetime")
    private val ACTIVE = setOf("on", "open", "heat", "cool", "auto", "playing", "home", "active")

    class Tile(val entity: String, val name: String, val icon: String, val color: Int, val domain: String, val momentary: Boolean, val unavailable: Boolean, val active: Boolean, val secondary: String)
    class Chip(val icon: String, val text: String, val warn: Boolean)

    private fun classic(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val f = M3Frame(p, card)
        fun t(k: String) = M3.t(ctx, k)
        val de = I18n.locale.language == "de"
        fun nf(v: Double, min: Int, max: Int) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = min; maximumFractionDigits = max }.format(v)
        fun num(id: String?): Double? = id?.let { p.state(it) }?.state?.takeIf { it != "unavailable" && it != "unknown" }?.toDoubleOrNull()
        fun clock(ms: Long) = java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))
        fun parseDate(s: String?): Long? { if (s == null || s == "unknown" || s == "unavailable") return null
            return try { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) {
                try { java.time.LocalDateTime.parse(if (s.contains("T")) s else s.replace(" ", "T")).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e2: Exception) {
                    try { java.time.LocalDate.parse(s).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e3: Exception) { null } } } }
        fun minutesOf(s: String?): Int? { val m = Regex("^(\\d{1,2}):(\\d{2})").find(s ?: "") ?: return null; val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); return if (h <= 24 && mi <= 59) h * 60 + mi else null }
        fun sameDay(a: Long, b: Long): Boolean { val z = java.time.ZoneId.systemDefault(); return java.time.Instant.ofEpochMilli(a).atZone(z).toLocalDate() == java.time.Instant.ofEpochMilli(b).atZone(z).toLocalDate() }
        fun daysAgo(ms: Long) = Math.floor((System.currentTimeMillis() - ms) / 86_400_000.0).toInt()

        lateinit var render: () -> Unit
        var camTick = 0L; var expanded = false
        val camImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        var camSrc: String? = null
        render = render@{
            f.removeAllViews()
            val now = System.currentTimeMillis()
            fun tile(o: JSONObject, fbName: String?, fbIcon: String, col: Int): Tile { val id = o.optString("entity"); val st = p.state(id); val dom = id.substringBefore('.')
                val mom = dom in MOMENTARY; val unav = st == null || st.state == "unavailable"; val act = st != null && !mom && st.state in ACTIVE
                val sec = if (dom == "input_datetime") parseDate(st?.state)?.let { val d = daysAgo(it); if (d <= 0) t("aquarium_cleaned_today") else t("aquarium_cleaned_days_ago").replace("{n}", d.toString()) } ?: "—"
                    else if (mom) t("aquarium_action_start") else if (act) t("aquarium_state_on") else t("off")
                return Tile(id, M3.str(o, "name") ?: fbName ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id, M3.str(o, "icon") ?: fbIcon, M3.color(o.opt("color")) ?: col, dom, mom, unav, act, sec) }
            val feedId = M3.str(card, "feeding_entity")
            val fedAt = feedId?.let { parseDate(p.state(it)?.state) }
            val fedToday = fedAt != null && sameDay(fedAt, now)
            val due = minutesOf(card.optString("feeding_due_time", "19:00:00"))
            val nowMin = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
            val overdue = feedId != null && !fedToday && due != null && nowMin >= due
            val tiles = ArrayList<Tile>()
            for ((s, col) in SLOTS) card.optJSONObject(s.first)?.takeIf { it.optString("entity").isNotEmpty() }?.let { tiles += tile(it, s.second, s.third, col) }
            M3.str(card, "cleaning_entity")?.let { tiles += tile(JSONObject().put("entity", it), "Säubern", "mdi:water-sync", M3.COVER) }
            feedId?.let { val tl = tile(JSONObject().put("entity", it), t("aquarium_feed"), "mdi:fish", M3.OK)
                tiles += Tile(tl.entity, tl.name, tl.icon, tl.color, tl.domain, tl.momentary, tl.unavailable, !tl.unavailable && fedToday, if (fedToday && fedAt != null) t("aquarium_fed_at").replace("{time}", clock(fedAt)) else t("aquarium_not_fed")) }
            card.optJSONArray("extra_devices")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("entity").isNotEmpty() }?.let { tiles += tile(it, null, "mdi:power-socket-eu", DRY) } }
            // Plan
            data class Ph(val device: String, val s: Int, val e: Int, val col: Int)
            val phases = ArrayList<Ph>()
            if (card.optBoolean("show_schedule", true)) {
                fun colFor(dev: String, ov: Any?): Int = M3.color(ov) ?: when (dev) { "day" -> M3.LIGHT; "night" -> M3.GRID; else -> card.optJSONObject(dev)?.let { M3.color(it.opt("color")) } ?: DRY }
                fun push(dev: String, s: Int, e: Int, c: Int) { if (e > s) phases += Ph(dev, s, e, c) else { phases += Ph(dev, s, 1440, c); if (e > 0) phases += Ph(dev, 0, e, c) } }
                val sch = card.optJSONArray("schedule")
                if (sch != null && sch.length() > 0) for (i in 0 until sch.length()) { val en = sch.optJSONObject(i) ?: continue; val s = minutesOf(en.optString("start")) ?: continue; val e = minutesOf(en.optString("end")) ?: continue
                    push(en.optString("device"), s, e, colFor(en.optString("device"), en.opt("color"))) }
                else M3.str(card, "schedule_entity")?.let { id -> val day = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")[java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1]
                    p.state(id)?.attrs?.optJSONArray(day)?.let { a -> for (i in 0 until a.length()) { val r = a.optJSONObject(i) ?: continue; val s = minutesOf(r.optString("from")) ?: continue; val e = minutesOf(r.optString("to")) ?: continue; push("on", s, e, DRY) } } }
                phases.sortBy { it.s }
            }
            val cur = phases.firstOrNull { nowMin >= it.s && nowMin < it.e }
            val schedLine = cur?.let { c -> val rem = c.e - nowMin; val tx = if (rem >= 60) t("aquarium_phase_remaining_hours").replace("{h}", (rem / 60).toString()) else t("aquarium_phase_remaining_minutes").replace("{m}", Math.max(1, rem).toString())
                "${if (c.device == "day") t("aquarium_phase_day") else c.device} · $tx" }
            val sw = tiles.filter { !it.momentary }; val ac = sw.count { it.active }
            val statusLine = schedLine ?: if (sw.isEmpty()) "" else if (ac == 0) (if (de) "Alle Geräte aus" else "All devices off") else if (de) "$ac von ${sw.size} Geräte an" else "$ac of ${sw.size} devices on"
            // Wasser
            val wId = M3.str(card, "water_temperature_entity"); val wSt = wId?.let { p.state(it) }
            val wUnav = wSt != null && (wSt.state == "unavailable" || wSt.state == "unknown"); val wVal = wSt?.state?.toDoubleOrNull()
            val range = card.optJSONArray("target_range")?.let { (it.optDouble(0, 24.0)) to it.optDouble(1, 26.0) } ?: (24.0 to 26.0)
            fun waterColor(v: Double): Int { val (lo, hi) = range; if (v in lo..hi) return DRY; val dev = if (v < lo) lo - v else v - hi; return if (dev >= 1) M3.HEAT else if (v < lo) M3.COOL else M3.LIGHT }
            val accent = if (wVal != null && !wUnav) waterColor(wVal) else M3.color(card.opt("accent_color")) ?: DRY
            val name = M3.str(card, "name") ?: t("aquarium_default_name"); val icon = M3.str(card, "icon") ?: "mdi:fishbowl-outline"
            val unit = "°C"
            val waterText = if (wVal != null && !wUnav) "${nf(wVal, 1, 1)}$unit" else null
            // Chips
            val chips = ArrayList<Chip>()
            if (wVal != null && !wUnav) { val (lo, hi) = range; if (wVal < lo || wVal > hi) { val dv = if (wVal < lo) lo - wVal else wVal - hi
                chips += Chip("mdi:thermometer-alert", t(if (wVal < lo) "aquarium_chip_temp_below" else "aquarium_chip_temp_above").replace("{x}", nf(dv, 1, 1)), true) } }
            val heater = card.optJSONObject("heater")?.let { M3.str(it, "entity") }
            if (heater != null && M3.str(card, "heater_power_entity") != null) { val ht = tiles.firstOrNull { it.entity == heater }; val pw = num(M3.str(card, "heater_power_entity"))
                if (ht?.active == true && pw != null && pw <= 0) chips += Chip("mdi:radiator-disabled", t("aquarium_chip_heater_no_power"), true) }
            M3.str(card, "cleaning_entity")?.let { id -> parseDate(p.state(id)?.state)?.let { d -> val days = daysAgo(d)
                val interval = M3.str(card, "cleaning_interval_entity")?.let { num(it) }?.takeIf { it > 0 } ?: card.optDouble("cleaning_interval", 14.0)
                chips += if (days >= interval) Chip("mdi:broom", t("aquarium_chip_cleaning_due"), true) else Chip("mdi:broom", if (days <= 0) t("aquarium_chip_cleaned_today") else t("aquarium_chip_cleaned_days_ago").replace("{n}", days.toString()), false) } }
            if (feedId != null) chips += if (fedToday && fedAt != null) Chip("mdi:fish", t("aquarium_chip_fed").replace("{time}", clock(fedAt)), false) else Chip("mdi:fish", t("aquarium_chip_not_fed"), overdue)
            M3.str(card, "water_level_entity")?.let { if (p.state(it)?.state == "on") chips += Chip("mdi:waves-arrow-up", t("aquarium_chip_water_level_low"), true) }
            num(M3.str(card, "ph_entity"))?.let { chips += Chip("mdi:flask-outline", "pH ${nf(it, 0, 1)}", false) }
            M3.str(card, "tds_entity")?.let { id -> num(id)?.let { chips += Chip("mdi:water-opacity", "${nf(it, 0, 0)} ${p.state(id)?.attrs?.optString("unit_of_measurement")?.ifEmpty { null } ?: "ppm"}", false) } }
            M3.str(card, "power_entity")?.let { id -> num(id)?.let { chips += Chip("mdi:flash", "${nf(it, 0, 0)} ${p.state(id)?.attrs?.optString("unit_of_measurement")?.ifEmpty { null } ?: "W"}", false) } }
            // Kamera
            val camId = M3.str(card, "camera_entity"); val camSt = camId?.let { p.state(it) }
            val camOk = camSt != null && camSt.state != "unavailable"
            val style = card.optString("camera_style", "")
            fun camUrl(): String? { val tok = camSt?.attrs?.optString("access_token")?.ifEmpty { null } ?: return null; return "/api/camera_proxy/$camId?token=$tok&t=${camTick / 10_000}" }
            fun camMedia(withCaption: Boolean): View = object : FrameLayout(ctx) { override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 9 / 16, MeasureSpec.EXACTLY)) } }.apply {
                background = M3.rounded(HaUi.alpha(C.TEXT, 0.06f), 20f, ctx); clipToOutline = true
                addView(IconView(ctx, 28, false).apply { gravity = Gravity.CENTER; set("mdi:camera-outline", HaUi.alpha(C.TEXT, 0.4f), false) }, FrameLayout.LayoutParams(-1, -1))
                (camImg.parent as? android.view.ViewGroup)?.removeView(camImg); addView(camImg, FrameLayout.LayoutParams(-1, -1))
                camUrl()?.let { u -> if (u != camSrc) { camSrc = u; Images.load(u, camImg, ctx.dpi(480), false) {} } }
                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(9), 0, ctx.dpi(9), 0); background = M3.rounded(0x73000000, 9f, ctx)
                    addView(View(ctx).apply { background = M3.rounded(M3.HEAT, 4f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(8), ctx.dpi(8)).apply { marginEnd = ctx.dpi(5) })
                    addView(M3.text(ctx, 10f, 700, Color.WHITE).apply { text = t("aquarium_live"); letterSpacing = 0.04f }) }, FrameLayout.LayoutParams(-2, ctx.dpi(24)).apply { leftMargin = ctx.dpi(10); topMargin = ctx.dpi(10) })
                if (withCaption) {
                    addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x99000000.toInt(), 0)) }, FrameLayout.LayoutParams(-1, ctx.dpi(80), Gravity.BOTTOM))
                    waterText?.let { addView(M3.text(ctx, 13f, 700, Color.WHITE).apply { text = it; gravity = Gravity.CENTER; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(0x73000000, 11f, ctx) },
                        FrameLayout.LayoutParams(-2, ctx.dpi(28), Gravity.END or Gravity.TOP).apply { rightMargin = ctx.dpi(10); topMargin = ctx.dpi(10) }) }
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 15f, 700, Color.WHITE).apply { text = name }); addView(M3.text(ctx, 11f, 400, 0xD9FFFFFF.toInt()).apply { text = statusLine }) },
                        FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { leftMargin = ctx.dpi(12); rightMargin = ctx.dpi(12); bottomMargin = ctx.dpi(10) }) }
                setOnClickListener { if (card.optBoolean("camera_live_on_tap", true) && camId != null) { if (camId.startsWith("camera.")) CameraFull.show(p, camId) else M3DetailSheet.open(p, card, camId) } } }
            if ((style == "banner" || style == "live") && camOk) f.add(camMedia(true))
            else {
                val head = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
                if (style == "thumbnail" && camOk) head.addView(FrameLayout(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.06f), if (expanded) 13f else 19f, ctx); clipToOutline = true
                    if (!expanded) { (camImg.parent as? android.view.ViewGroup)?.removeView(camImg); addView(camImg, FrameLayout.LayoutParams(-1, -1)); camUrl()?.let { u -> if (u != camSrc) { camSrc = u; Images.load(u, camImg, ctx.dpi(112), false) {} } } }
                    addView(View(ctx).apply { background = M3.rounded(M3.HEAT, 4f, ctx) }, FrameLayout.LayoutParams(ctx.dpi(8), ctx.dpi(8), Gravity.END or Gravity.TOP).apply { rightMargin = ctx.dpi(6); topMargin = ctx.dpi(6) })
                    setOnClickListener { expanded = !expanded; render() } }, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)).apply { marginEnd = ctx.dpi(12) })
                else { val well = M3.tint(accent, 18f)
                    head.addView(IconView(ctx, 23, false).apply { gravity = Gravity.CENTER; background = M3.rounded(well, 17f, ctx); set(icon, M3.ink(accent, well), false) }, LinearLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46)).apply { marginEnd = ctx.dpi(12) }) }
                head.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 14f, 700).apply { text = name; ellipsize = android.text.TextUtils.TruncateAt.END })
                    addView(M3.text(ctx, 11f, 400).apply { text = statusLine; alpha = 0.6f; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) }) }, LinearLayout.LayoutParams(0, -2, 1f))
                if (wVal != null && !wUnav) head.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    addView(M3.text(ctx, 21f, 700, accent).apply { includeFontPadding = false; text = android.text.SpannableStringBuilder(nf(wVal, 1, 1)).apply { val s0 = length; append(unit); setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpi(12)), s0, length, 0) } }, LinearLayout.LayoutParams(-2, -2))
                    addView(M3.text(ctx, 9f, 400).apply { text = t("aquarium_water_label"); alpha = 0.5f }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) })
                    setOnClickListener { M3DetailSheet.open(p, card, wId!!) } })
                f.add(head)
                if (style == "thumbnail" && camOk && expanded) f.add(camMedia(false))
            }
            // Plan
            if (phases.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(object : View(ctx) {
                    val pnt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                    override fun onDraw(c: android.graphics.Canvas) { val d = resources.displayMetrics.density; val w = width.toFloat(); val h = height.toFloat(); val th = 16 * d; val top = (h - th) / 2
                        val nx = w * nowMin / 1440f; val gap = 6 * d; val mw = 4 * d
                        pnt.color = HaUi.alpha(Color.WHITE, 0.09f); c.drawRoundRect(0f, top, w, top + th, 8 * d, 8 * d, pnt)
                        c.save(); c.clipRect(0f, 0f, nx - gap, h); for (ph in phases) { pnt.color = HaUi.alpha(ph.col, if (nowMin >= ph.s && nowMin < ph.e) 0.85f else 0.5f); c.drawRoundRect(w * ph.s / 1440f, top, w * ph.e / 1440f, top + th, 8 * d, 8 * d, pnt) }; c.restore()
                        c.save(); c.clipRect(nx + gap + mw, 0f, w, h); for (ph in phases) { pnt.color = HaUi.alpha(ph.col, if (nowMin >= ph.s && nowMin < ph.e) 0.85f else 0.5f); c.drawRoundRect(w * ph.s / 1440f, top, w * ph.e / 1440f, top + th, 8 * d, 8 * d, pnt) }; c.restore()
                        pnt.color = C.TEXT; c.drawRoundRect(nx, 0f, nx + mw, h, 2 * d, 2 * d, pnt) } }, LinearLayout.LayoutParams(-1, ctx.dpi(28)))
                addView(LinearLayout(ctx).apply { for ((i, hh) in listOf(0, 6, 12, 18, 24).withIndex()) { if (i > 0) addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(M3.text(ctx, 9f, 400).apply { alpha = 0.35f; text = if (M3.use12h(card, ctx)) java.text.SimpleDateFormat("h a", I18n.locale).format(java.util.Date(0).apply { hours = hh % 24 }) else (hh % 24).toString() }) } },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) }) })
            // Kacheln
            if (tiles.isNotEmpty()) { val cols = if (tiles.size >= 6) Math.max(1, (f.width.takeIf { it > 0 } ?: ctx.dpi(380)) / ctx.dpi(70)).coerceAtMost(tiles.size) else tiles.size
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    tiles.chunked(cols).forEachIndexed { ri, row -> addView(LinearLayout(ctx).apply { for (ci in 0 until cols) { val tl = row.getOrNull(ci)
                        if (tl == null) { addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { if (ci > 0) marginStart = ctx.dpi(6) }); continue }
                        val bg = M3.tint(tl.color, if (tl.active) 17f else 6f)
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(4), ctx.dpi(9), ctx.dpi(4), ctx.dpi(8))
                            background = M3.rounded(bg, if (tl.active) 13f else 19f, ctx); if (tl.unavailable) alpha = 0.4f
                            val ib = M3.tint(tl.color, 22f)
                            addView(IconView(ctx, 16, false).apply { gravity = Gravity.CENTER; if (tl.active) background = M3.rounded(ib, 9f, ctx); set(tl.icon, if (tl.active) M3.ink(tl.color, ib) else HaUi.alpha(tl.color, 0.85f), false) },
                                LinearLayout.LayoutParams(ctx.dpi(28), ctx.dpi(28)).apply { bottomMargin = ctx.dpi(4) })
                            addView(M3.text(ctx, 9f, 600).apply { text = tl.name; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(4) })
                            addView(M3.text(ctx, 8f, 400).apply { text = tl.secondary; alpha = 0.6f; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2))
                            setOnClickListener { if (tl.unavailable) return@setOnClickListener
                                when { tl.domain == "input_datetime" -> { val n = java.time.LocalDateTime.now(); p.call("input_datetime.set_datetime", JSONObject().put("entity_id", tl.entity), JSONObject().put("date", n.toLocalDate().toString()).put("time", n.toLocalTime().withNano(0).toString())) }
                                    tl.momentary -> p.call("${tl.domain}.${if (tl.domain == "button" || tl.domain == "input_button") "press" else "turn_on"}", JSONObject().put("entity_id", tl.entity))
                                    else -> p.call("homeassistant.toggle", JSONObject().put("entity_id", tl.entity)) } }
                            setOnLongClickListener { M3DetailSheet.open(p, card, tl.entity); true } },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { if (ci > 0) marginStart = ctx.dpi(6) }) } }, LinearLayout.LayoutParams(-1, -2).apply { if (ri > 0) topMargin = ctx.dpi(6) }) } }) }
            // Chips
            if (chips.isNotEmpty()) f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply {
                for (c in chips.take(4)) { val col = if (c.warn) M3.HEAT else C.TEXT
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                        background = M3.rounded(if (c.warn) M3.tint(M3.HEAT, 14f) else M3.tint(C.TEXT, 10f), 14f, ctx)
                        addView(IconView(ctx, 14, false).apply { set(c.icon, if (c.warn) M3.ink(M3.HEAT, M3.tint(M3.HEAT, 14f)) else col, false) }, LinearLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14)).apply { marginEnd = ctx.dpi(5) })
                        addView(M3.text(ctx, 12f, 600, if (c.warn) M3.ink(M3.HEAT, M3.tint(M3.HEAT, 14f)) else col).apply { text = c.text }) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28))) }
                if (chips.size > 4) addView(M3.text(ctx, 12f, 600).apply { text = "+${chips.size - 4}"; gravity = Gravity.CENTER; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(M3.tint(C.TEXT, 10f), 14f, ctx) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28))) })
        }
        val ids = (SLOTS.mapNotNull { card.optJSONObject(it.first.first)?.let { o -> M3.str(o, "entity") } } +
            listOf("cleaning_entity", "feeding_entity", "water_temperature_entity", "heater_power_entity", "cleaning_interval_entity", "water_level_entity", "ph_entity", "tds_entity", "power_entity", "camera_entity", "schedule_entity").mapNotNull { M3.str(card, it) } +
            (card.optJSONArray("extra_devices")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> M3.str(o, "entity") } } } ?: emptyList())).toSet()
        for (id in ids) { p.bind(id) { f.post { render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } } }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; camTick += 10_000; render(); f.postDelayed(this, if (M3.str(card, "camera_entity") != null) 10_000 else 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 10_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        render()
        return f
    }
}
