package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * m3-waste-card (src/m3-waste-card.ts): Abfuhrtermine aus Tage-/Datums-Sensoren und/oder einem Kalender (70 Tage).
 * Voll: Kopf-Fläche (Polster 13, Radius 20, Akzent 9 %, Symbol 56/20 bzw. bis 3 Mini 26/9), Zeitachse 7–28 Tage
 * (Punkte 15/5 auf Linie 3), Zeilen min 56/18 (Symbol 32/12), Aufklapper 44/14. Erinnerungsmodus mit Eskalation (Rot)
 * und Quittieren (input_boolean/input_datetime). Kompakt: row, tile (min 160), pill.
 */
object M3WasteCard : CardType {
    override val types = setOf("custom:m3-waste-card")
    override val specs = mapOf("custom:m3-waste-card" to """{"keys": ["accent_color", "ack_entity", "animation", "auto_discover", "calendar_entity", "calendar_events", "calendar_only_listed", "card_background", "card_version", "corners", "detail_mode", "detail_options", "entities", "expand_on_tap", "glass_background", "hero_icon", "hero_primary", "icon", "layout", "max_rows", "max_visible", "mode", "name", "name_strip", "notify_automation_id", "notify_enabled", "notify_entities", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "radius", "reminder_offset", "reminder_time", "secondary_text_color", "show_entity_picture", "show_timeline", "text_color", "timeline_days"]}""")
    override fun defaultSize(card: JSONObject) = when (card.optString("layout")) { "tile" -> SectionGrid.LP(6, 0); else -> SectionGrid.LP(12, 0) }
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 0)

    private const val DEF_ICON = "mdi:trash-can-outline"
    private const val DEF_COLOR = 0xFF9FB0C0.toInt()
    private val STRIP = listOf(" Abfuhr$", " Collection$", " Waste$", " Tonne$")
    private val ICONS = listOf(
        Regex("(alt)?papier|paper|karton|carton", RegexOption.IGNORE_CASE) to "mdi:newspaper-variant-outline",
        Regex("bio|organi|grüngut|gruengut|compost|gft|tuinafval", RegexOption.IGNORE_CASE) to "mdi:leaf",
        Regex("rest(müll|muell|afval)?|general|r(e|é)sidu|schwarz|ménagers|menagers", RegexOption.IGNORE_CASE) to "mdi:trash-can-outline",
        Regex("wertstoff|gelb|plastik|plastic|verpackung|recycl|lvp|pmc", RegexOption.IGNORE_CASE) to "mdi:recycle",
        Regex("glas|glass|verre", RegexOption.IGNORE_CASE) to "mdi:bottle-soda-outline",
        Regex("sperrm(ü|ue)ll|bulk|encombrant|grofvuil", RegexOption.IGNORE_CASE) to "mdi:sofa-outline")
    private val COLORS = listOf(0xFF6BA7DC, 0xFF81C784, 0xFF888780, 0xFFF0C46E, 0xFF7BC4B0, 0xFFB8946A).map { it.toInt() }

    private class Stream(val entity: String, val name: String, val icon: String, val color: Int, val picture: String?, val days: Int?, val date: Long?)
    private val sessionAck = HashMap<String, String>()

    fun daysFromState(state: String?): Int? {
        val s = state?.trim() ?: return null
        val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        fun days(y: Int, m: Int, d: Int): Int? { if (m !in 1..12 || d !in 1..31) return null
            val at = Calendar.getInstance().apply { clear(); set(y, m - 1, d) }.timeInMillis; return Math.round((at - today) / 86_400_000.0).toInt() }
        if (Regex("^-?\\d+(?:[.,]\\d+)?$").matches(s) && !Regex("^\\d{4}$").matches(s)) return Math.round(s.replace(",", ".").toDouble()).toInt()
        Regex("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?:$|[T ])").find(s)?.let { m ->
            if (s.length > 10 && Regex("[T ]\\d").containsMatchIn(s)) HaTime.parse(s)?.atZone(java.time.ZoneId.systemDefault())?.let { at ->
                return days(at.year, at.monthValue, at.dayOfMonth) }
            return days(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
        Regex("^(\\d{1,2})([-/.])(\\d{1,2})\\2(\\d{4})(?:$|[T ,])").find(s)?.let { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[3].toInt(); val us = m.groupValues[2] == "/" && b > 12 && a <= 12
            return if (us) days(m.groupValues[4].toInt(), a, b) else days(m.groupValues[4].toInt(), b, a) }
        return null
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        val lang = I18n.locale
        val layout = card.optString("layout").takeIf { it in setOf("row", "tile", "pill") } ?: "full"
        val mode = card.optString("mode").ifEmpty { "info" }
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: STRIP
        fun stripName(n: String): String { var o = n; for (pt in strip) o = o.replace(Regex(pt, RegexOption.IGNORE_CASE), ""); return o.trim().ifEmpty { n } }
        fun iconFor(n: String, ex: String?) = ex ?: ICONS.firstOrNull { it.first.containsMatchIn(n) }?.second ?: DEF_ICON
        fun colorFor(n: String, ex: Any?) = M3.color(ex) ?: ICONS.indexOfFirst { it.first.containsMatchIn(n) }.let { if (it >= 0) COLORS[it] else DEF_COLOR }
        val entries = card.optJSONArray("entities") ?: JSONArray()
        fun cfgs() = (0 until entries.length()).map { val o = entries.opt(it); if (o is JSONObject) o else JSONObject().put("entity", o.toString()) }.filter { it.optString("entity").isNotEmpty() }
        val weekday = M3.F("EEEE", card, ctx); val shortDate = M3.F("MMMd", card, ctx)
        val compactDate = M3.F("EEEMMMd", card, ctx)
        var calStreams = listOf<Stream>(); var calKey: String? = null
        var expanded = false

        fun today() = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        fun streams(): List<Stream> {
            val t0 = today()
            val sensors = cfgs().map { c -> val id = c.optString("entity"); val st = p.state(id)
                val raw = M3.str(c, "name") ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id
                val name = if (M3.str(c, "name") != null) raw else stripName(Registry.deviceOf(id)?.let { Registry.deviceName(it) }?.trim()?.takeIf { it.isNotEmpty() && raw.length > it.length && raw.lowercase().startsWith(it.lowercase()) }
                    ?.let { raw.substring(it.length).replace(Regex("^[\\s\\-–:·,]+"), "").ifEmpty { raw } } ?: raw)
                val d = daysFromState(st?.state)?.coerceAtLeast(0)
                Stream(id, name, iconFor(name, M3.str(c, "icon")), colorFor(name, c.opt("color")), st?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() },
                    d, d?.let { Calendar.getInstance().apply { timeInMillis = t0; add(Calendar.DAY_OF_MONTH, it) }.timeInMillis }) }
            val known = sensors.map { it.name.lowercase() }.toSet()
            return (sensors + calStreams.filter { it.name.lowercase() !in known }).sortedWith(compareBy({ it.days == null }, { it.days ?: 0 }))
        }
        fun daysHero(d: Int) = when { d <= 0 -> M3.t(ctx, "waste_today"); d == 1 -> M3.t(ctx, "waste_tomorrow"); else -> M3.t(ctx, "waste_in_days", "n" to d) }
        fun daysRow(d: Int) = when { d <= 0 -> M3.t(ctx, "waste_today_short"); d == 1 -> M3.t(ctx, "waste_tomorrow_short"); else -> M3.t(ctx, "waste_days", "n" to d) }
        fun daysCompact(d: Int) = when { d <= 0 -> M3.t(ctx, "waste_today"); d == 1 -> M3.t(ctx, "waste_tomorrow"); else -> M3.t(ctx, "waste_days_short", "n" to d) }
        fun ackKey(n: Stream?) = n?.date?.let { SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(Date(it)) } ?: ""
        val ackEnt = M3.str(card, "ack_entity")
        fun acked(key: String): Boolean { if (key.isEmpty()) return false
            if (ackEnt != null) { val st = p.state(ackEnt) ?: return false
                if (ackEnt.startsWith("input_boolean.")) return st.state == "on"
                val ts = try { java.time.LocalDateTime.parse(st.state.replace(' ', 'T')).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e: Exception) { null }
                return ts != null && ts >= today() }
            return sessionAck[card.toString()] == key }
        lateinit var render: () -> Unit
        fun ack(key: String) {
            if (ackEnt != null) { if (ackEnt.startsWith("input_boolean.")) p.call("input_boolean.turn_on", JSONObject().put("entity_id", ackEnt))
                else if (ackEnt.startsWith("input_datetime.")) p.call("input_datetime.set_datetime", JSONObject().put("entity_id", ackEnt),
                    JSONObject().put("datetime", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(Date()))) }
            sessionAck[card.toString()] = key; render() }
        fun fetchCalendar() {
            val eid = M3.str(card, "calendar_entity") ?: run { calStreams = emptyList(); return }
            // calendar_events / calendar_only_listed (m3-cards 2.18, #136, #142): Termine nach genauem Titel umbenennen, Icon/Farbe
            // geben oder ausblenden; gleicher neuer Name = eine Tonne
            val rules = M3.objs(card.optJSONArray("calendar_events")).filter { it.optString("match").isNotBlank() }.associateBy { it.optString("match").trim().lowercase() }
            val onlyListed = M3.bool(card, "calendar_only_listed", false)
            val key = "$eid|${today()}|${card.optJSONArray("calendar_events")}|$onlyListed"; if (key == calKey) return; calKey = key
            val t0 = today()
            M3CalendarCard.fetch(p, listOf(eid), t0, t0 + 70L * 86_400_000L) { evs, _ ->
                class B(val name: String, var d: Long, var rule: JSONObject?)
                val best = LinkedHashMap<String, B>()
                for (e in evs) { val raw = e.summary.trim(); if (raw.isEmpty()) continue
                    val rule = rules[raw.lowercase()]
                    if (rule?.optBoolean("hide") == true || (onlyListed && rule == null)) continue
                    val s = rule?.optString("name")?.trim()?.takeIf { it.isNotEmpty() } ?: raw
                    val d = Calendar.getInstance().apply { timeInMillis = e.start
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                    if (d < t0) continue; val k = s.lowercase(); val b = best[k]
                    val named = rule?.optString("name")?.trim()?.isNotEmpty() == true
                    if (b == null || d < b.d) best[k] = B(s, d, if (named) rule else (b?.rule ?: rule)) else if (b.rule == null && rule != null) b.rule = rule }
                calStreams = best.map { (k, v) -> val own = v.rule?.optString("name")?.trim()?.isNotEmpty() == true
                    val raw = if (own) v.name else stripName(v.name); val n = raw.replaceFirstChar { it.uppercase() }
                    Stream("$eid#$k", n, iconFor(n, M3.str(v.rule ?: JSONObject(), "icon")), colorFor(n, v.rule?.opt("color")), null, Math.round((v.d - t0) / 86_400_000.0).toInt(), v.d) }
                render() }
        }
        /** HA-Zeilenhöhe 1,6. */
        fun lh(size: Float) = LinearLayout.LayoutParams(-1, ctx.dpf(size * 1.6f).toInt())
        fun glyph(s: Stream?, size: Int, color: Int, fallback: String = DEF_ICON): View =
            if (M3.bool(card, "show_entity_picture", false) && s?.picture != null) android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                Images.load(s.picture, this, ctx.dpi(size)) }
            else IconView(ctx, size, false).apply { set(s?.icon ?: fallback, color, false) }
        fun well(s: Stream?, sizeDp: Int, r: Float, iconDp: Int, fallback: String): View { val c = s?.color ?: DEF_COLOR; val bg = M3.tint(c, 22f)
            return FrameLayout(ctx).apply { background = M3.rounded(bg, r, ctx); clipToOutline = true
                addView(glyph(s, iconDp, M3.ink(c, bg, 3.0), fallback), FrameLayout.LayoutParams(ctx.dpi(iconDp), ctx.dpi(iconDp), Gravity.CENTER)) }.also {
                it.layoutParams = LinearLayout.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp)) } }
        fun minis(list: List<Stream>, sz: Int, r: Float, icon: Int, overlap: Int) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false
            list.take(3).forEachIndexed { i, s -> val bg = M3.tint(s.color, 22f)
                addView(FrameLayout(ctx).apply { background = M3.rounded(bg, r, ctx); translationZ = (3 - i).toFloat()
                    addView(glyph(s, icon, M3.ink(s.color, bg, 3.0)), FrameLayout.LayoutParams(ctx.dpi(icon), ctx.dpi(icon), Gravity.CENTER)) },
                    LinearLayout.LayoutParams(ctx.dpi(sz), ctx.dpi(sz)).apply { if (i > 0) marginStart = -ctx.dpi(overlap) }) } }

        // expand_on_tap (m3-cards 2.19, #166): kompaktes Layout öffnet sich per Tipp zur vollen Karte, Tipp auf den Kopf faltet zurück
        val expandOnTap = M3.bool(card, "expand_on_tap", false)
        var showFull = false
        render = render@{
            f.removeAllViews()
            if (layout == "pill") { if (showFull) { f.gravity = Gravity.NO_GRAVITY; f.setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12)) }
                else { f.gravity = Gravity.CENTER_VERTICAL; f.setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(18), ctx.dpi(6)) } }
            val all = streams(); val known = all.filter { it.days != null }
            val next = known.firstOrNull(); val same = next?.let { n -> known.filter { it.days == n.days } } ?: emptyList()
            val primary = next?.color ?: DEF_COLOR
            val key = ackKey(next); val isAcked = acked(key)
            var escalate = false
            if (mode == "reminder" && next?.days != null && !isAcked) { val off = card.optInt("reminder_offset", 1)
                val tm = card.optString("reminder_time").ifEmpty { "18:00" }.split(":"); val rem = (tm[0].toIntOrNull() ?: 18) * 60 + (tm.getOrNull(1)?.toIntOrNull() ?: 0)
                val c = Calendar.getInstance(); val nowM = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
                escalate = next.days < off || (next.days == off && nowM >= rem) }
            val accent = if (escalate) M3.HEAT else primary
            val lead = card.optString("hero_primary").ifEmpty { "days" }
            fun openFor(v: View) { if (expandOnTap) { f.morph { showFull = true; render() }; return }; if (next == null) return; if (same.size < 2) M3DetailSheet.open(p, card, next.entity) else
                android.widget.PopupMenu(ctx, v).apply { same.forEachIndexed { i, s -> menu.add(0, i, i, s.name) }
                    setOnMenuItemClickListener { M3DetailSheet.open(p, card, same[it.itemId].entity); true }; show() } }

            if (layout != "full" && !showFull) {
                val days = next?.days
                val urgency = if (escalate || days == 0) "today" else if (days == 1) "tomorrow" else if (days == null) "none" else "later"
                val names = if (same.size > 1) same.joinToString(" · ") { it.name } else next?.name ?: M3.t(ctx, "waste_none_label")
                val byDate = lead != "days" && days != null && days >= 2 && next.date != null
                val wdLead = byDate && lead == "weekday" && days!! <= 6
                val chip = when { days == null -> "—"; !byDate -> daysCompact(days); wdLead -> M3.fmt(next!!.date!!, "EEE", card, ctx); else -> shortDate.format(Date(next!!.date!!)) }
                val date = if (next?.date == null) "" else if (byDate) daysHero(days!!) else compactDate.format(Date(next.date))
                when (urgency) { "today" -> f.bindSurface(M3.tint(accent, 16f), M3.tint(accent, 32f)); "tomorrow" -> f.bindSurface(M3.tint(accent, 9f), null) }
                val icon: View = if (same.size > 1) minis(same, if (layout == "pill") 26 else 30, if (layout == "pill") 13f else 11f, 17, 9)
                    else well(same.firstOrNull(), if (layout == "pill") 36 else 48, if (layout == "pill") 18f else 16f, if (layout == "pill") 20 else 24, M3.str(card, "icon") ?: DEF_ICON)
                val ackBtn = if (escalate && layout != "pill") FrameLayout(ctx).apply {
                    background = M3.rounded(if (isAcked) 0xFF81C784.toInt() else M3.tint(C.TEXT, 12f), if (isAcked) 13f else 20f, ctx)
                    addView(IconView(ctx, 22, false).apply { set("mdi:check", if (isAcked) 0xFF1C1C1C.toInt() else C.TEXT, false) }, FrameLayout.LayoutParams(ctx.dpi(22), ctx.dpi(22), Gravity.CENTER))
                    setOnClickListener { ack(key) } } else null
                val accFg = M3.fill(accent, 4.5)
                when (layout) {
                    "row" -> f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(icon)
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 16f, 700).apply { text = names; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                            if (date.isNotEmpty()) addView(M3.text(ctx, 13f, 400, sec).apply { text = date; alpha = 0.8f; maxLines = 1 }) },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
                        addView(M3.text(ctx, 14f, 700, if (urgency == "today") M3.on(accent) else if (urgency == "tomorrow") M3.ink(accent, M3.tint(accent, 24f), 4.5) else C.TEXT).apply {
                            text = chip; gravity = Gravity.CENTER; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                            background = M3.rounded(when (urgency) { "today" -> accent; "tomorrow" -> M3.tint(accent, 24f); else -> M3.tint(C.TEXT, 9f) }, 17f, ctx) },
                            LinearLayout.LayoutParams(-2, ctx.dpi(34)).apply { marginStart = ctx.dpi(14) })
                        ackBtn?.let { addView(it, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = ctx.dpi(14) }) }
                        setOnClickListener { openFor(it) } })
                    "tile" -> f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; minimumHeight = ctx.dpi(160) - ctx.dpi(24)
                        addView(LinearLayout(ctx).apply { addView(icon); addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                            ackBtn?.let { addView(it, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))) } })
                        addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
                        val bigColor = if (urgency == "today" || urgency == "tomorrow") accFg else C.TEXT
                        addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                            fun num(t: String) = addView(M3.text(ctx, 40f, 700, bigColor).apply { text = t; letterSpacing = -0.02f; includeFontPadding = false })
                            fun unit(t: String) = addView(M3.text(ctx, 18f, 600, bigColor).apply { text = t; includeFontPadding = false }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6); bottomMargin = ctx.dpi(4) })
                            fun word(t: String) = addView(M3.text(ctx, 28f, 700, bigColor).apply { text = t; includeFontPadding = false })
                            when { days == null || days < 2 -> word(chip); !byDate -> { num(days.toString()); unit(M3.t(ctx, "waste_days_unit")) }
                                wdLead -> word(weekday.format(Date(next!!.date!!)))
                                else -> { val d = Date(next!!.date!!); num(SimpleDateFormat(if (lang.language == "de") "d." else "d", lang).format(d)); unit(SimpleDateFormat("MMM", lang).format(d)) } } })
                        val sd = if (next?.date == null) "" else if (byDate) daysHero(days!!) else shortDate.format(Date(next.date))
                        val tn = if (same.size > 2) M3.t(ctx, "waste_count", "n" to same.size) else names
                        addView(M3.text(ctx, 13f, 400, sec).apply { text = if (sd.isNotEmpty()) "$tn · $sd" else tn; alpha = 0.8f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                            M3.lp().apply { topMargin = ctx.dpi(4) })
                        setOnClickListener { openFor(it) } })
                    else -> f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(icon)
                        addView(M3.text(ctx, 15f, 700, if (urgency == "today" || urgency == "tomorrow") accFg else C.TEXT).apply { text = chip },
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                        setOnClickListener { openFor(it) } })
                }
                return@render
            }
            if (escalate) f.bindSurface(M3.tint(accent, 7f), M3.tint(accent, 30f))
            // Kopf-Fläche
            val label = when { next == null -> M3.t(ctx, "waste_none_label"); escalate -> if (next.days == 0) M3.t(ctx, "waste_put_out_now") else M3.t(ctx, "waste_put_out_evening")
                next.days == 0 -> M3.t(ctx, "waste_emptied_today"); else -> M3.t(ctx, "waste_next_label") }
            val joined = same.joinToString(" · ") { it.name }
            val (main, sub) = when { next == null -> "—" to ""
                lead == "date" -> (if (next.days == 0) M3.t(ctx, "waste_today") else next.date?.let { compactDate.format(Date(it)) } ?: "—") to "$joined · ${daysHero(next.days!!)}"
                lead == "weekday" -> (if (next.days == 0) M3.t(ctx, "waste_today") else next.date?.let { weekday.format(Date(it)) } ?: "—") to "$joined · ${daysHero(next.days!!)}"
                else -> daysHero(next.days!!) to (next.date?.let { "$joined · ${weekday.format(Date(it))}" } ?: joined) }
            f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(13), ctx.dpi(13), ctx.dpi(13), ctx.dpi(13))
                background = M3.rounded(M3.tint(accent, if (escalate) 20f else 9f), 20f, ctx)
                if (showFull) setOnClickListener { f.morph { showFull = false; render() } }
                if (card.optString("hero_icon") == "multi" && same.size > 1) addView(FrameLayout(ctx).apply { addView(minis(same, 26, 9f, 16, 8), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL)) },
                    LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                else addView(well(same.firstOrNull() ?: Stream("", "", M3.str(card, "icon") ?: DEF_ICON, primary, null, null, null), 56, 20f, 28, M3.str(card, "icon") ?: DEF_ICON))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 12f, 400, sec).apply { text = label; alpha = 0.7f; gravity = Gravity.CENTER_VERTICAL }, lh(12f))
                    addView(M3.text(ctx, if (escalate) 23f else 21f, 700, M3.ink(accent, M3.tint(accent, if (escalate) 20f else 9f), 4.5)).apply { text = main; gravity = Gravity.CENTER_VERTICAL; includeFontPadding = false },
                        LinearLayout.LayoutParams(-1, ctx.dpf((if (escalate) 23f else 21f) * 1.15f).toInt()))
                    addView(M3.text(ctx, 13f, 400).apply { text = sub; alpha = 0.85f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL }, lh(13f)) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                if (same.size > 1 && !escalate) addView(M3.text(ctx, 12f, 600, sec).apply { text = M3.t(ctx, "waste_count", "n" to same.size); gravity = Gravity.CENTER
                    setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(M3.tint(C.TEXT, 10f), 14f, ctx) }, LinearLayout.LayoutParams(-2, ctx.dpi(28)).apply { marginStart = ctx.dpi(12) })
                if (escalate) addView(FrameLayout(ctx).apply { background = M3.rounded(if (isAcked) 0xFF81C784.toInt() else M3.tint(C.TEXT, 12f), if (isAcked) 15f else 23f, ctx)
                    addView(IconView(ctx, 24, false).apply { set("mdi:check", if (isAcked) 0xFF14201B.toInt() else C.TEXT, false) }, FrameLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24), Gravity.CENTER))
                    setOnClickListener { ack(key) } }, LinearLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46)).apply { marginStart = ctx.dpi(12) })
            })
            // Zeitachse
            val tl = card.optInt("timeline_days", 14).coerceIn(7, 28)
            if (M3.bool(card, "show_timeline", true) && known.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(M3.text(ctx, 12f, 400, sec).apply { alpha = 0.6f; gravity = Gravity.CENTER_VERTICAL
                    text = when (tl) { 7 -> M3.t(ctx, "waste_timeline_week"); 14 -> M3.t(ctx, "waste_timeline_label"); else -> M3.t(ctx, "waste_timeline_days", "n" to tl) } }, lh(12f))
                val dots = known.map { (it.days ?: 0).coerceIn(0, tl) to it.color }
                addView(object : View(ctx) {
                    val pt = Paint(Paint.ANTI_ALIAS_FLAG)
                    override fun onDraw(c: Canvas) { val dp = resources.displayMetrics.density; val cy = height / 2f
                        pt.color = M3.tint(C.TEXT, 12f); c.drawRoundRect(RectF(0f, cy - 1.5f * dp, width.toFloat(), cy + 1.5f * dp), 2 * dp, 2 * dp, pt)
                        val d = 15 * dp; val idx = HashMap<Int, Int>()
                        for ((day, col) in dots) { val i = idx.getOrDefault(day, 0); idx[day] = i + 1
                            val pct = day.toFloat() / tl; val cx = pct * width + d / 2 - pct * d + i * 10 * dp
                            pt.color = col; c.drawRoundRect(RectF(cx - d / 2, cy - d / 2, cx + d / 2, cy + d / 2), 5 * dp, 5 * dp, pt) } }
                }, LinearLayout.LayoutParams(-1, ctx.dpi(20)).apply { topMargin = ctx.dpi(6) })
                addView(LinearLayout(ctx).apply {
                    for ((i, t) in listOf(M3.t(ctx, "waste_today_short"), "+${Math.round(tl / 2.0)}", "+$tl").withIndex()) {
                        if (i > 0) addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        addView(M3.text(ctx, 10f, 400, sec).apply { text = t; alpha = 0.5f; gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(-2, ctx.dpi(16))) } }, M3.lp().apply { topMargin = ctx.dpi(6) })
            })
            // Zeilen
            fun row(s: Stream): View { val unknown = s.days == null; val isNext = next != null && s.entity == next.entity && s.days == next.days
                val rowBg = M3.tint(if (isNext) s.color else C.TEXT, if (isNext) 8f else 5f); val iconBg = M3.tint(if (unknown) C.TEXT else s.color, 14f)
                val subTxt = when { unknown -> M3.t(ctx, "waste_unknown"); s.days!! > 7 && s.date != null -> "${weekday.format(Date(s.date))}, ${shortDate.format(Date(s.date))}"
                    s.date != null -> weekday.format(Date(s.date)); else -> "" }
                return LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(72); setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8))
                    background = M3.rounded(rowBg, 18f, ctx); if (unknown) alpha = 0.55f
                    addView(FrameLayout(ctx).apply { background = M3.rounded(iconBg, 12f, ctx); clipToOutline = true
                        addView(glyph(s, 18, if (unknown) sec else M3.ink(s.color, iconBg, 3.0)), FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18), Gravity.CENTER)) },
                        LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 14f, 700).apply { text = s.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL }, lh(14f))
                        addView(M3.text(ctx, 11f, 400, sec).apply { text = subTxt; alpha = 0.6f; gravity = Gravity.CENTER_VERTICAL }, lh(11f)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    addView(M3.text(ctx, 15f, 700, if (unknown) sec else M3.ink(s.color, rowBg, 4.5)).apply { text = if (unknown) M3.t(ctx, "waste_unknown") else daysRow(s.days!!) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
                    setOnClickListener { if (!s.entity.contains('#')) M3DetailSheet.open(p, card, s.entity) } } }
            val maxRows = card.optInt("max_visible", card.optInt("max_rows", 0))
            val vis = if (maxRows > 0) all.take(maxRows) else all; val hid = if (maxRows > 0) all.drop(maxRows) else emptyList()
            fun list(l: List<Stream>) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                l.forEachIndexed { i, s -> addView(row(s), M3.lp().apply { if (i > 0) topMargin = ctx.dpi(6) }) } }
            if (vis.isNotEmpty()) f.add(list(vis))
            if (hid.isNotEmpty()) {
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER; background = M3.rounded(M3.tint(C.TEXT, 6f), 14f, ctx)
                    addView(M3.text(ctx, 13f, 400, sec).apply { text = if (expanded) M3.t(ctx, "waste_collapse") else M3.t(ctx, "waste_expand", "n" to hid.size) })
                    addView(IconView(ctx, 18, false).apply { set(if (expanded) "mdi:chevron-up" else "mdi:chevron-down", sec, false) }, LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginStart = ctx.dpi(6) })
                    setOnClickListener { expanded = !expanded; render() } }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
                if (expanded) f.add(list(hid))
            }
        }

        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; fetchCalendar(); render(); f.postDelayed(this, 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        for (c in cfgs()) p.bind(c.optString("entity")) { render() }
        ackEnt?.let { p.bind(it) { render() } }
        fetchCalendar(); render()
        return f
    }
}
