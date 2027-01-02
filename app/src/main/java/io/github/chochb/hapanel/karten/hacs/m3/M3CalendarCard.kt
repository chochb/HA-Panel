package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * m3-calendar-card (src/m3-calendar-card.ts): mehrere Kalender, Agenda (Tagesköpfe 12/10, Zeilen Polster 9/12, Radius 16,
 * Zeitspalte 44 bzw. 62 bei 12 h, Balken 4, „Jetzt“-Abzeichen 22/8) oder Monat (Navigation 32/11, Raster 7×n, Lücke 3,
 * Heute-Fläche 16 %, Auswahl Akzent, Punkte 4 max. 3, Tagesliste 40/14). Umschalter 28/13 in Fläche 6 %. Termine per
 * calendar.get_events (return_response), alle 5 min neu. Tippen = Detailblatt (Öffnen → navigation_path).
 */
object M3CalendarCard : CardType {
    override val types = setOf("custom:m3-calendar-card")
    override val specs = mapOf("custom:m3-calendar-card" to """{"keys": ["accent_color", "all_day_style", "animation", "card_background", "card_version", "corners", "days_ahead", "detail_mode", "detail_options", "entities", "font_scale", "glass_background", "hide_past_today", "icon", "max_events", "name", "navigation_path", "radius", "secondary_text_color", "show_add_event", "show_adjacent_days", "show_calendar_filter", "show_calendar_name", "show_next_chip", "show_view_switch", "tap_action", "text_color", "view"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val PALETTE = intArrayOf(M3.HOME, M3.MEDIA, M3.DRY_AUTO, M3.SOLAR, M3.HEAT, M3.LIGHT)
    private const val DAY = 86_400_000L

    class Ev(val cal: String, val summary: String, val desc: String?, val loc: String?, val start: Long, val end: Long, val allDay: Boolean)
    private class Cal(val id: String, val name: String, val color: Int, val text: Int?)

    private val cache = HashMap<String, Pair<Long, List<Ev>>>()

    private fun dayStart(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    private fun addDays(ms: Long, n: Int) = Calendar.getInstance().apply { timeInMillis = ms; add(Calendar.DAY_OF_MONTH, n) }.timeInMillis
    private fun same(a: Long, b: Long) = dayStart(a) == dayStart(b)
    private fun localTs(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(ms))

    fun parse(raw: String): Pair<Long, Boolean> {
        if (!raw.contains('T') && !raw.contains(':')) { val p = raw.split('-').map { it.toIntOrNull() ?: 1 }
            return Calendar.getInstance().apply { clear(); set(p[0], p.getOrElse(1) { 1 } - 1, p.getOrElse(2) { 1 }) }.timeInMillis to true }
        return (HaTime.parseMs(raw) ?: 0L) to false
    }

    /** Termine mehrerer Kalender (Cache 60 s je Bereich); failed = Kalender ohne Antwort. */
    fun fetch(p: Panel, ids: List<String>, start: Long, end: Long, cb: (List<Ev>, List<String>) -> Unit) {
        val now = System.currentTimeMillis(); val out = ArrayList<Ev>(); val failed = ArrayList<String>(); var left = ids.size
        if (left == 0) { cb(emptyList(), emptyList()); return }
        fun done() { if (--left == 0) cb(out.sortedBy { it.start }, failed) }
        for (id in ids) {
            val key = "$id|$start|$end"
            val hit = cache[key]?.takeIf { now - it.first < 60_000 }
            if (hit != null) { out += hit.second; done() } else {
                val req = JSONObject().put("type", "call_service").put("domain", "calendar").put("service", "get_events")
                    .put("service_data", JSONObject().put("start_date_time", localTs(start)).put("end_date_time", localTs(end)))
                    .put("target", JSONObject().put("entity_id", id)).put("return_response", true)
                val rid = p.client?.request(req) { ok, msg -> android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (!ok) failed += id else {
                        val arr = msg.optJSONObject("result")?.optJSONObject("response")?.optJSONObject(id)?.optJSONArray("events") ?: JSONArray()
                        val evs = (0 until arr.length()).map { arr.getJSONObject(it) }.map { e ->
                            val (s, ad) = parse(e.optString("start")); val (en, _) = parse(e.optString("end"))
                            Ev(id, e.optString("summary"), e.optString("description").takeIf { it.isNotEmpty() && it != "null" },
                                e.optString("location").takeIf { it.isNotEmpty() && it != "null" }, s, if (ad) en - 1 else en, ad) }
                        cache[key] = now to evs; out += evs }
                    done() } } ?: -1
                if (rid < 0) { failed += id; done() }
            }
        }
    }

    fun occursOn(e: Ev, day: Long): Boolean { val d0 = dayStart(day); val d1 = addDays(d0, 1)
        return if (e.allDay) e.start < d1 && e.end >= d0 else e.start < d1 && (e.end > d0 || (e.end == e.start && e.start >= d0)) }

    // ---- 2.16.0 (shared/calendar-source.ts): je Kalender label, include/exclude, all_day_until ----
    private fun terms(v: Any?): List<String> = when (v) { is JSONArray -> (0 until v.length()).map { v.optString(it) }; is String -> v.split(","); else -> emptyList() }
        .map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    fun titlePasses(summary: String, include: Any?, exclude: Any?): Boolean {
        val t = summary.lowercase(); val inc = terms(include)
        if (inc.isNotEmpty() && inc.none { t.contains(it) }) return false
        return terms(exclude).none { t.contains(it) }
    }
    fun clockMinutes(v: String?): Int? { val m = Regex("^(\\d{1,2}):(\\d{2})(?::\\d{2})?$").find((v ?: "").trim()) ?: return null
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt(); return if (h < 24 && mi < 60) h * 60 + mi else null }
    fun allDayOver(e: Ev, day: Long, now: Long, until: String?): Boolean {
        if (!e.allDay) return false
        val cut = clockMinutes(until) ?: return false
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return same(day, now) && c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) >= cut
    }
    private const val CREATE_EVENT = 1

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        val lang = I18n.locale
        val entries = card.optJSONArray("entities") ?: JSONArray()
        fun cals(): List<Cal> = (0 until entries.length()).map { i -> val o = entries.opt(i)
            val cfg = if (o is JSONObject) o else JSONObject().put("entity", o.toString()); val id = cfg.optString("entity")
            Cal(id, M3.str(cfg, "name") ?: p.state(id)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id,
                M3.color(cfg.opt("color")) ?: PALETTE[i % PALETTE.size], M3.color(cfg.opt("text_color"))) }
        val srcCfg: Map<String, JSONObject> = (0 until entries.length()).associate { i -> val o = entries.opt(i)
            val cfg = if (o is JSONObject) o else JSONObject().put("entity", o.toString()); cfg.optString("entity") to cfg }
        // show_calendar_filter: ausgeblendete Kalender je Gerät merken
        val prefs = ctx.getSharedPreferences("m3", android.content.Context.MODE_PRIVATE)
        val hiddenKey = "m3-calendar-hidden:" + srcCfg.keys.joinToString(",")
        val filterOn = M3.bool(card, "show_calendar_filter", false)
        val hidden = HashSet<String>().apply { if (filterOn) prefs.getString(hiddenKey, null)?.let { runCatching { val a = JSONArray(it); for (i in 0 until a.length()) add(a.optString(i)) } } }
        val accent = M3.color(card.opt("accent_color")) ?: PALETTE[0]
        val ink = M3.on(accent)
        val scale = card.optDouble("font_scale", 1.0).let { if (it.isNaN() || it <= 0) 1.0 else it.coerceIn(0.75, 2.0) }.toFloat()
        val h12 = M3.use12h(card, ctx)
        val timeFmt = M3.F(if (h12) "jmm" else "jjmm", card, ctx)
        val dayDate = M3.F("MMMd", card, ctx)
        val weekday = M3.F("EEEE", card, ctx); val wdShort = M3.F("EEE", card, ctx); val monthTitle = M3.F("yMMMM", card, ctx)
        var view = card.optString("view").takeIf { it == "month" } ?: "agenda"
        var anchor = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }.let { dayStart(it.timeInMillis) }
        var selected: Long? = null
        var events = listOf<Ev>(); var failed = listOf<String>(); var loading = true; var lastFetch = 0L; var token = 0
        val daysAhead = card.optInt("days_ahead", 7).coerceIn(1, 30)
        val weekStart = HaTime.firstDayOfWeek().value % 7
        fun firstOfMonth(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms; set(Calendar.DAY_OF_MONTH, 1) }.let { dayStart(it.timeInMillis) }
        fun dow(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.DAY_OF_WEEK) - 1
        fun range(): Pair<Long, Long> = if (view == "month") { val first = firstOfMonth(anchor)
            val s = addDays(first, -((dow(first) - weekStart + 7) % 7) - 7); s to addDays(s, 49) }
            else { val s = dayStart(System.currentTimeMillis()); s to addDays(s, daysAhead) }
        fun shown() = if (hidden.isEmpty()) events else events.filter { it.cal !in hidden }
        fun eventsOn(day: Long): List<Ev> { val now = System.currentTimeMillis()
            return shown().filter { occursOn(it, day) && !allDayOver(it, day, now, M3.str(srcCfg[it.cal] ?: JSONObject(), "all_day_until")) }.sortedWith(compareBy({ !it.allDay }, { it.start })) }
        /** label des Kalenders vor dem Titel: mdi-Symbol, Entität (Bild bzw. Anfangsbuchstabe) oder Text/Emoji. */
        fun labelView(calId: String, sizeSp: Float, color: Int): View? {
            val v = M3.str(srcCfg[calId] ?: JSONObject(), "label")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val px = ctx.dpf(sizeSp * 1.25f).toInt()
            val lp = LinearLayout.LayoutParams(px, px).apply { marginEnd = ctx.dpi(6); gravity = Gravity.CENTER_VERTICAL }
            if (Regex("^[a-z]+:[a-z0-9-]+$", RegexOption.IGNORE_CASE).matches(v) && !v.contains('.'))
                return IconView(ctx, (sizeSp * 1.2f).toInt(), false).apply { set(v, color, false); layoutParams = lp }
            if (Regex("^[a-z_]+\\.[a-z0-9_]+$").matches(v)) {
                val st = p.state(v); val pic = st?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() && it != "null" }
                if (pic != null) return android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(x: View, o: android.graphics.Outline) { o.setOval(0, 0, x.width, x.height) } }
                    layoutParams = lp; Images.load(pic, this, px) }
                val nm = st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: v.substringAfter('.')
                return M3.text(ctx, sizeSp, 700, color).apply { text = nm.take(1).uppercase(); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6); gravity = Gravity.CENTER_VERTICAL } }
            }
            return M3.text(ctx, sizeSp, 400, color).apply { text = v; layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6); gravity = Gravity.CENTER_VERTICAL } }
        }
        /** Titelzeile mit optionalem label davor. */
        fun titleRow(e: Ev, title: android.widget.TextView, sizeSp: Float, color: Int): View {
            val lv = labelView(e.cal, sizeSp, color) ?: return title
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(lv); addView(title, LinearLayout.LayoutParams(0, -2, 1f)) }
        }
        fun dayLabel(d: Long): String { val now = System.currentTimeMillis()
            return when { same(d, now) -> M3.t(ctx, "calendar_today"); same(d, addDays(now, 1)) -> M3.t(ctx, "calendar_tomorrow"); else -> weekday.format(Date(d)) } }
        fun relative(ms: Long): String = M3.rel(ms)

        /** Inhalt der Termine (für „hat sich etwas geändert?“). */
        fun dataSig(): Int = events.fold(failed.hashCode()) { h, e -> 31 * h + java.util.Objects.hash(e.cal, e.summary, e.desc, e.loc, e.start, e.end, e.allDay) }
        /**
         * ab 3.4.13b4: alles, was sich im Bild allein durch die Zeit ändert (Tag, „in 5 Min.“, läuft/vorbei, ganztägig
         * ausgeblendet). Der Minutentakt baut nur neu auf, wenn sich das geändert hat.
         */
        fun timeKey(): String { val now = System.currentTimeMillis(); val sh = shown()
            return buildString { append(dayStart(now)).append('|').append(sh.firstOrNull { it.start > now }?.let { relative(it.start) }).append('|')
                for (e in sh) append(if (e.start <= now) '1' else '0').append(if (e.end <= now) '1' else '0')
                append('|').append(eventsOn(now).size) } }
        lateinit var render: () -> Unit
        var lastKey = ""; var lastSig = 0
        fun load() { val ids = cals().map { it.id }; val (s, e) = range(); val t = ++token; lastFetch = System.currentTimeMillis()
            fetch(p, ids, s, e) { evs, fl -> if (t == token) {
                events = evs.filter { ev -> srcCfg[ev.cal]?.let { c -> titlePasses(ev.summary, c.opt("include"), c.opt("exclude")) } ?: true }
                failed = fl
                // ab 3.4.13b4: gleiche Termine wie vorher und zeitabhängige Texte unverändert → nicht neu aufbauen (X2: bis 0,3 s Hauptthread je Aufbau)
                val sig = dataSig(); if (loading || sig != lastSig || timeKey() != lastKey) { lastSig = sig; loading = false; render() } } } }

        // show_add_event: + im Kopf, Kalender mit CREATE_EVENT
        fun writable() = cals().filter { c -> val st = p.state(c.id); st != null && st.state != "unavailable" && (st.attrs.optInt("supported_features", 0) and CREATE_EVENT) != 0 }
        fun openDraft(day: Long?) {
            val ws = writable(); if (ws.isEmpty()) return
            val now = Calendar.getInstance()
            val base = day ?: now.timeInMillis
            val startH = if (day != null && !same(day, now.timeInMillis)) 9 else minOf(22, now.get(Calendar.HOUR_OF_DAY) + 1)
            var calId = ws.firstOrNull { it.id !in hidden }?.id ?: ws[0].id
            var date = dayStart(base); var allDay = false; var sH = startH * 60; var eH = (startH + 1) * 60
            val dlg = M3SheetDialog(p, card, M3.t(ctx, "calendar_add"), "mdi:calendar-plus", accent)
            val title = android.widget.EditText(ctx).apply { hint = M3.t(ctx, "calendar_add_title"); setSingleLine(); textSize = 15f; setTextColor(C.TEXT); setHintTextColor(HaUi.alpha(C.TEXT, 0.5f))
                background = M3.rounded(M3.tint(C.TEXT, 6f), 12f, ctx); setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(14), ctx.dpi(10)) }
            dlg.content.addView(title, LinearLayout.LayoutParams(-1, -2))
            fun field(): android.widget.TextView = M3.text(ctx, 14f, 500).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(M3.tint(C.TEXT, 6f), 12f, ctx) }
            val calF = field(); val dateF = field(); val startF = field(); val endF = field()
            val err = M3.text(ctx, 13f, 500, M3.HEAT, 3).apply { visibility = View.GONE }
            val df = M3.F("EEEdMMMy", card, ctx)
            fun hm(m: Int) = timeFmt.format(Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, m / 60); set(Calendar.MINUTE, m % 60) }.time)
            val allDayBox = android.widget.CheckBox(ctx).apply { text = M3.t(ctx, "calendar_add_all_day"); setTextColor(C.TEXT) }
            val times = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(startF, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f)); addView(M3.text(ctx, 14f, 400).apply { text = "–"; setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0) }); addView(endF, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f)) }
            fun upd() { calF.text = cals().firstOrNull { it.id == calId }?.name ?: calId; dateF.text = df.format(Date(date)); startF.text = hm(sH); endF.text = hm(eH)
                times.visibility = if (allDay) View.GONE else View.VISIBLE }
            if (ws.size > 1) { dlg.content.addView(calF, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(8) })
                calF.setOnClickListener { val names = ws.map { it.name }.toTypedArray()
                    android.app.AlertDialog.Builder(ctx).setItems(names) { _, w -> calId = ws[w].id; upd() }.show() } }
            dlg.content.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(dateF, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f)); addView(allDayBox, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
            dlg.content.addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
            dlg.content.addView(err, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
            dateF.setOnClickListener { val c = Calendar.getInstance().apply { timeInMillis = date }
                android.app.DatePickerDialog(ctx, { _, y, m, d -> date = Calendar.getInstance().apply { set(y, m, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis; upd() },
                    c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show() }
            startF.setOnClickListener { android.app.TimePickerDialog(ctx, { _, h, m -> sH = h * 60 + m; if (eH <= sH) eH = minOf(sH + 60, 23 * 60 + 59); upd() }, sH / 60, sH % 60, !h12).show() }
            endF.setOnClickListener { android.app.TimePickerDialog(ctx, { _, h, m -> eH = h * 60 + m; upd() }, eH / 60, eH % 60, !h12).show() }
            allDayBox.setOnCheckedChangeListener { _, c -> allDay = c; upd() }
            upd()
            var saving = false
            dlg.footerAction(M3.t(ctx, "calendar_close"), false) { dlg.dismiss() }
            dlg.footerAction(M3.t(ctx, "calendar_add_save"), true) {
                val sum = title.text.toString().trim(); if (sum.isEmpty() || saving) return@footerAction
                val iso = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val data = JSONObject().put("summary", sum)
                if (allDay) { data.put("start_date", iso.format(Date(date))); data.put("end_date", iso.format(Date(addDays(date, 1)))) }
                else { if (eH <= sH) { err.text = M3.t(ctx, "calendar_add_error_time"); err.visibility = View.VISIBLE; return@footerAction }
                    fun dt(m: Int) = iso.format(Date(date)) + " %02d:%02d:00".format(m / 60, m % 60)
                    data.put("start_date_time", dt(sH)); data.put("end_date_time", dt(eH)) }
                saving = true; err.visibility = View.GONE
                val req = JSONObject().put("type", "call_service").put("domain", "calendar").put("service", "create_event")
                    .put("service_data", data).put("target", JSONObject().put("entity_id", calId))
                val sent = p.client?.request(req) { ok, msg -> f.post {
                    saving = false
                    if (ok) { dlg.dismiss(); load() }
                    else { err.text = msg.optJSONObject("error")?.optString("message") ?: "?"; err.visibility = View.VISIBLE } } } ?: -1
                if (sent < 0) { saving = false; err.text = M3.t(ctx, "calendar_unavailable"); err.visibility = View.VISIBLE }
            }
            dlg.show()
        }

        fun openEvent(e: Ev) {
            when (card.optString("tap_action").ifEmpty { "detail" }) {
                "none" -> return
                "more-info" -> { M3DetailSheet.open(p, card, e.cal); return }
                "navigate" -> { M3.run(p, JSONObject().put("action", "navigate").put("navigation_path", card.optString("navigation_path").ifEmpty { "/calendar" }), null, card = card); return }
            }
            val cal = cals().firstOrNull { it.id == e.cal }
            val span = ((dayStart(e.end) - dayStart(e.start)) / DAY + 1).toInt()
            val whenTxt = if (e.allDay) { if (span > 1) "${dayDate.format(Date(e.start))} – ${dayDate.format(Date(e.end))}"
                else "${dayLabel(e.start)}, ${dayDate.format(Date(e.start))} · ${M3.t(ctx, "calendar_all_day")}" }
                else "${dayLabel(e.start)}, ${dayDate.format(Date(e.start))} · ${timeFmt.format(Date(e.start))} – ${timeFmt.format(Date(e.end))}"
            val dlg = M3SheetDialog(p, card, e.summary)
            dlg.content.addView(dlg.text(whenTxt))
            e.loc?.let { dlg.content.addView(dlg.text(it)) }
            e.desc?.let { dlg.content.addView(dlg.text(it)) }
            if (cal != null) dlg.content.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, ctx.dpi(8), 0, 0)
                addView(View(ctx).apply { background = M3.rounded(cal.color, 5f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
                addView(M3.text(ctx, 13f, 500).apply { text = cal.name }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) })
            dlg.footerAction(M3.t(ctx, "calendar_close"), false) { dlg.dismiss() }
            dlg.footerAction(M3.t(ctx, "calendar_open"), true) { dlg.dismiss()
                M3.run(p, JSONObject().put("action", "navigate").put("navigation_path", card.optString("navigation_path").ifEmpty { "/calendar" }), null, card = card) }
            dlg.show()
        }

        /** HA-Zeilenhöhe 1,6 (ha-card line-height). */
        fun lh(size: Float) = LinearLayout.LayoutParams(-1, ctx.dpf(size * scale * 1.6f).toInt())
        fun eventRow(e: Ev, day: Long): View {
            val cal = cals().firstOrNull { it.id == e.cal }; val color = cal?.color ?: M3.OFF
            val now = System.currentTimeMillis()
            val running = !e.allDay && e.start <= now && now < e.end || e.allDay && same(day, now) && occursOn(e, now)
            val past = if (e.allDay) dayStart(e.end) < dayStart(now) else e.end <= now
            val span = ((dayStart(e.end) - dayStart(e.start)) / DAY + 1).toInt()
            val subParts = listOfNotNull(if (span > 1) M3.t(ctx, "calendar_day_of", "n" to ((dayStart(day) - dayStart(e.start)) / DAY + 1), "m" to span) else e.loc,
                if (M3.bool(card, "show_calendar_name", false)) cal?.name else null)
            // all_day_style: compact (2.17, #115): Balken, Markierung und Titel, ohne Zeitspalte, etwa halb so hoch
            val compact = e.allDay && card.optString("all_day_style") == "compact"
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                val pv = if (compact) 5 else 9
                setPadding(ctx.dpi(12), ctx.dpi(pv), ctx.dpi(12), ctx.dpi(pv))
                background = M3.rounded(if (running) M3.tint(color, 12f) else M3.tint(sec, 5f), 16f, ctx)
                if (past && !running) alpha = 0.45f
                if (!compact) addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                    if (e.allDay) addView(M3.text(ctx, 9f * scale, 700, color).apply { text = M3.t(ctx, "calendar_all_day").uppercase(); letterSpacing = 0.03f }, lh(9f))
                    else { addView(M3.text(ctx, 12f * scale, 700).apply { text = timeFmt.format(Date(e.start)); fontFeatureSettings = "tnum" }, lh(12f))
                        addView(M3.text(ctx, 9f * scale, 400).apply { text = timeFmt.format(Date(e.end)); alpha = 0.4f; fontFeatureSettings = "tnum" }, lh(9f)) } },
                    LinearLayout.LayoutParams(ctx.dpi(((if (h12) 62 else 44) * scale).toInt()), -2).apply { gravity = Gravity.CENTER_VERTICAL })
                addView(View(ctx).apply { background = M3.rounded(color, 2f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(4), -1).apply { marginStart = if (compact) 0 else ctx.dpi(10) })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                    addView(titleRow(e, M3.text(ctx, 12f * scale, 600, cal?.text ?: C.TEXT).apply { text = e.summary.replace('\n', ' '); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 12f * scale, color), lh(12f))
                    if (subParts.isNotEmpty() && !compact) addView(M3.text(ctx, 10f * scale, 400, sec).apply { text = subParts.joinToString(" · ").replace(Regex("\\s*\\n\\s*"), " "); alpha = 0.45f; maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END }, lh(10f).apply { topMargin = ctx.dpi(1) }) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10); gravity = Gravity.CENTER_VERTICAL })
                if (running) addView(M3.text(ctx, 10f * scale, 700, M3.on(color)).apply { text = M3.t(ctx, "calendar_now").uppercase(); letterSpacing = 0.04f
                    gravity = Gravity.CENTER; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(color, 8f, ctx) },
                    LinearLayout.LayoutParams(-2, ctx.dpi(22)).apply { gravity = Gravity.CENTER_VERTICAL; marginStart = ctx.dpi(10) })
                setOnClickListener { openEvent(e) } }
        }

        render = render@{
            lastKey = timeKey(); lastSig = dataSig()
            f.removeAllViews()
            val now = System.currentTimeMillis()
            // Kopf
            val head = M3Header(ctx)
            val today = eventsOn(now)
            val sub = if (view == "month") monthTitle.format(Date(anchor)) else when {
                today.isEmpty() -> shown().firstOrNull { it.start > now }?.let { M3.t(ctx, "calendar_next", "t" to relative(it.start)) } ?: M3.t(ctx, "calendar_no_events_today")
                today.size == 1 -> M3.t(ctx, "calendar_one_event_today"); else -> M3.t(ctx, "calendar_events_today", "n" to today.size) }
            head.bind(M3.str(card, "icon") ?: "mdi:calendar-month", accent, 16f, M3.str(card, "name") ?: M3.t(ctx, "calendar_default_name"), sub)
            head.icon.set(M3.str(card, "icon") ?: "mdi:calendar-month", accent, false)
            if (M3.bool(card, "show_next_chip", false)) shown().firstOrNull { it.start > now }?.let { nx ->
                head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(M3.tint(accent, 16f), 13f, ctx)
                    addView(IconView(ctx, 14, false).apply { set("mdi:clock-outline", accent, false) })
                    addView(M3.text(ctx, 11f, 600, accent).apply { text = nx.summary; maxLines = 1; maxWidth = ctx.dpi(110); ellipsize = android.text.TextUtils.TruncateAt.END },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) })
                    addView(M3.text(ctx, 11f, 600, accent).apply { text = relative(nx.start); alpha = 0.7f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) }) },
                    LinearLayout.LayoutParams(-2, ctx.dpi(26)).apply { marginEnd = ctx.dpi(8) }) }
            if (M3.bool(card, "show_view_switch", true)) head.right.addView(LinearLayout(ctx).apply { setPadding(ctx.dpi(3), ctx.dpi(3), ctx.dpi(3), ctx.dpi(3))
                background = M3.rounded(M3.tint(accent, 6f), 16f, ctx)
                for ((i, v) in listOf("agenda", "month").withIndex()) addView(M3.text(ctx, 12f, 600, if (view == v) ink else C.TEXT).apply {
                    text = M3.t(ctx, if (v == "agenda") "calendar_agenda" else "calendar_month"); gravity = Gravity.CENTER; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                    if (view == v) background = M3.rounded(accent, 10f, ctx)
                    setOnClickListener { if (view != v) { view = v; if (v == "month") anchor = firstOfMonth(now); selected = null; loading = events.isEmpty(); render(); load() } } },
                    LinearLayout.LayoutParams(-2, ctx.dpi(28)).apply { if (i > 0) marginStart = ctx.dpi(2) }) })
            if (M3.bool(card, "show_add_event", false) && writable().isNotEmpty()) head.right.addView(FrameLayout(ctx).apply {
                background = M3.rounded(accent, 16f, ctx); contentDescription = M3.t(ctx, "calendar_add")
                addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:plus", ink, false) }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener { openDraft(if (view == "month") selected else null) } },
                LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { marginStart = ctx.dpi(8) })
            f.add(head)
            // show_calendar_filter: Chips je Kalender (ab 2) zum Aus-/Einblenden, je Gerät gemerkt
            val cl = cals()
            if (filterOn && cl.size >= 2) f.add(android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    cl.forEachIndexed { i, c -> val on = c.id !in hidden
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(12), 0)
                            background = GradientDrawable().apply { cornerRadius = ctx.dpf(16f); if (on) setColor(M3.tint(c.color, 18f)) else setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.18f)) }
                            alpha = if (on) 1f else 0.6f
                            addView(View(ctx).apply { background = M3.rounded(c.color, 5f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
                            addView(M3.text(ctx, 13f, 500).apply { text = c.name }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                            setOnClickListener { if (!hidden.remove(c.id)) hidden += c.id
                                prefs.edit().putString(hiddenKey, JSONArray(hidden.toList()).toString()).apply(); render() } },
                            LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { if (i > 0) marginStart = ctx.dpi(6) }) } }) })
            if (failed.isNotEmpty()) f.add(M3.text(ctx, 11f, 400, sec).apply { alpha = 0.7f
                text = if (failed.size == 1) M3.t(ctx, "calendar_unavailable") else M3.t(ctx, "calendar_unavailable_many", "n" to failed.size) })
            fun empty(txt: String, pad: Int) = M3.text(ctx, 11f, 400, sec).apply { text = txt; alpha = 0.4f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(pad), 0, ctx.dpi(pad)) }
            if (view == "agenda") {
                val (s, e) = range(); val groups = ArrayList<Pair<Long, List<Ev>>>()
                var d = s; while (d < e) { val evs = eventsOn(d).filter { !(M3.bool(card, "hide_past_today", false) && same(d, now) && (if (it.allDay) false else it.end <= now)) }
                    if (evs.isNotEmpty()) groups += d to evs; d = addDays(d, 1) }
                val limit = card.optInt("max_events", 0); var kept = 0; val total = groups.sumOf { it.second.size }
                if (groups.isEmpty()) { f.add(empty(if (loading) M3.t(ctx, "calendar_loading") else M3.t(ctx, "calendar_empty", "n" to daysAhead), 18)); return@render }
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    for ((gi, g) in groups.withIndex()) {
                        if (limit > 0 && kept >= limit) break
                        val slice = if (limit > 0) g.second.take(limit - kept) else g.second; kept += slice.size
                        addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                            addView(M3.text(ctx, 12f * scale, 700, if (same(g.first, now)) accent else C.TEXT).apply { text = dayLabel(g.first); gravity = Gravity.BOTTOM }, LinearLayout.LayoutParams(-2, ctx.dpf(12f * scale * 1.6f).toInt()))
                            addView(M3.text(ctx, 10f * scale, 400, sec).apply { text = dayDate.format(Date(g.first)); alpha = 0.4f; gravity = Gravity.BOTTOM }, LinearLayout.LayoutParams(-2, ctx.dpf(12f * scale * 1.6f).toInt()).apply { marginStart = ctx.dpi(8); bottomMargin = ctx.dpi(1) }) },
                            M3.lp().apply { topMargin = ctx.dpi(if (gi == 0) 2 else 16) })
                        for (ev in slice) addView(eventRow(ev, g.first), M3.lp().apply { topMargin = ctx.dpi(4) })
                    }
                    if (limit > 0 && total > kept) addView(M3.text(ctx, 11f * scale, 400, sec).apply { text = M3.t(ctx, "calendar_more", "n" to total - kept); alpha = 0.5f
                        setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8)) }, M3.lp().apply { topMargin = ctx.dpi(4) })
                })
            } else {
                val first = firstOfMonth(anchor); val lead = (dow(first) - weekStart + 7) % 7; val gridStart = addDays(first, -lead)
                val dim = Calendar.getInstance().apply { timeInMillis = first }.getActualMaximum(Calendar.DAY_OF_MONTH)
                val cells = ((lead + dim + 6) / 7) * 7
                val showAdj = M3.bool(card, "show_adjacent_days", true)
                val month = Calendar.getInstance().apply { timeInMillis = first }.get(Calendar.MONTH)
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    fun nav(icon: String, d: Int) = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(accent, 7f), 11f, ctx)
                        addView(IconView(ctx, 20, false).apply { set(icon, C.TEXT, false) }, FrameLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20), Gravity.CENTER))
                        setOnClickListener { anchor = firstOfMonth(addDays(first, if (d > 0) 32 else -1)); selected = null; render(); load() } }
                    addView(nav("mdi:chevron-left", -1), LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
                    addView(M3.text(ctx, 13f, 700).apply { text = monthTitle.format(Date(first)); gravity = Gravity.CENTER
                        setOnClickListener { anchor = firstOfMonth(now); selected = null; render(); load() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                    addView(nav("mdi:chevron-right", 1), LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32))) })
                val grid = M3Flow(ctx, ctx.dpi(3), ctx.dpi(3), 0, 7)
                for (i in 0 until 7) grid.addView(M3.text(ctx, 9f, 600, sec).apply { text = wdShort.format(Date(addDays(gridStart, i))); alpha = 0.35f; gravity = Gravity.CENTER })
                f.add(grid)
                val cellsGrid = object : ViewGroup(ctx) {
                    val gap = ctx.dpi(3)
                    override fun onMeasure(w: Int, h: Int) { val W = MeasureSpec.getSize(w); val cw = (W - gap * 6) / 7
                        for (j in 0 until childCount) getChildAt(j).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY))
                        val rows = (childCount + 6) / 7; setMeasuredDimension(W, rows * cw + (rows - 1).coerceAtLeast(0) * gap) }
                    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { val cw = (width - gap * 6) / 7
                        for (j in 0 until childCount) { val x = (j % 7) * (cw + gap); val y = (j / 7) * (cw + gap); getChildAt(j).layout(x, y, x + cw, y + cw) } }
                }
                for (i in 0 until cells) {
                    val day = addDays(gridStart, i); val adj = Calendar.getInstance().apply { timeInMillis = day }.get(Calendar.MONTH) != month
                    if (adj && !showAdj) { cellsGrid.addView(View(ctx)); continue }
                    val evs = eventsOn(day); val isToday = same(day, now); val sel = selected?.let { same(it, day) } == true
                    cellsGrid.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                        if (adj) alpha = 0.3f
                        if (sel) background = M3.rounded(accent, 10f, ctx) else if (isToday) background = M3.rounded(M3.tint(accent, 16f), 14f, ctx)
                        addView(M3.text(ctx, 12f, if (sel || isToday) 700 else 500, if (sel) ink else if (isToday) accent else C.TEXT).apply {
                            text = Calendar.getInstance().apply { timeInMillis = day }.get(Calendar.DAY_OF_MONTH).toString(); gravity = Gravity.CENTER; fontFeatureSettings = "tnum" })
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER
                            evs.take(3).forEachIndexed { k, ev ->
                                if (k == 2 && evs.size > 3) addView(M3.text(ctx, 9f, 700, if (sel) ink else C.TEXT).apply { text = "+"; alpha = 0.7f; includeFontPadding = false },
                                    LinearLayout.LayoutParams(-2, ctx.dpi(8)).apply { if (k > 0) marginStart = ctx.dpi(2) })
                                else addView(View(ctx).apply { val c = cals().firstOrNull { it.id == ev.cal }?.color ?: M3.OFF
                                    background = M3.rounded(if (sel) M3.mix(c, 0xFF000000.toInt(), 0.65f) else c, 2f, ctx) },
                                    LinearLayout.LayoutParams(ctx.dpi(4), ctx.dpi(4)).apply { if (k > 0) marginStart = ctx.dpi(2) }) } },
                            LinearLayout.LayoutParams(-2, ctx.dpi(4)).apply { topMargin = ctx.dpi(3) })
                        setOnClickListener { selected = if (sel) null else day; render() } })
                }
                f.add(cellsGrid, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
                selected?.let { sd -> val evs = eventsOn(sd)
                    if (evs.isEmpty()) f.add(empty(M3.t(ctx, "calendar_empty_day"), 10))
                    else f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        evs.forEachIndexed { k, ev -> val cal = cals().firstOrNull { it.id == ev.cal }
                            val time = if (ev.allDay) M3.t(ctx, "calendar_all_day") else timeFmt.format(Date(ev.start))
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                                background = M3.rounded(M3.tint(sec, 5f), 14f, ctx)
                                addView(View(ctx).apply { background = M3.rounded(cal?.color ?: M3.OFF, 2f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(4), ctx.dpi(20)))
                                addView(titleRow(ev, M3.text(ctx, 12f, 600, cal?.text ?: C.TEXT).apply { text = ev.summary; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, 12f, cal?.color ?: accent),
                                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                                addView(M3.text(ctx, 10f, 400, sec).apply { alpha = 0.5f
                                    text = if (M3.bool(card, "show_calendar_name", false) && cal != null) "${cal.name} · $time" else time }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                                setOnClickListener { openEvent(ev) } }, LinearLayout.LayoutParams(-1, ctx.dpi(40)).apply { if (k > 0) topMargin = ctx.dpi(4) }) } }) }
            }
        }

        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return
            // ab 3.4.13b4: unter dem deckenden Schoner unsichtbar → nichts aufbauen, alle 5 s nachsehen (danach sofort aktuell)
            if (Saver.covers(f)) { f.postDelayed(this, 5_000); return }
            if (System.currentTimeMillis() - lastFetch >= 300_000) load() else if (timeKey() != lastKey) render(); f.postDelayed(this, 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        for (c in cals()) p.bind(c.id) { }
        render(); load()
        return f
    }
}
