package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Gemeinsame Termin-Quelle der Kalender-Custom-Cards (ab 2.48b6/2.49b1, HA-Panel#15): je Kalender ein Abo
 * `calendar/event/subscribe` über [Panel.subscription] (nach Neuverbinden neu, Zeitraum ab heute neu berechnet).
 */
internal object CalSource {
    class Cal(val entity: String, val color: Int, val name: String?, val allow: Regex?, val block: Regex?)
    class Ev(val title: String, val start: Date, val end: Date, val allDay: Boolean, val location: String,
             val description: String, val cal: Cal)

    fun parse(s: String): Pair<Date, Boolean>? {
        if (s.isEmpty()) return null
        if (s.length == 10) return try { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(s)!! to true } catch (e: Exception) { null }
        return HaTime.parseMs(s)?.let { Date(it) to false }
    }

    private fun regex(s: String?): Regex? = s?.takeIf { it.isNotEmpty() }?.let { runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() }

    /** Kalenderliste aus `entities`/`calendars` (Text oder Objekt mit entity, color, name, allowlist/blocklist bzw. filter). */
    fun calendars(arr: JSONArray?): List<Cal> {
        arr ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            when (val o = arr.opt(i)) {
                is String -> Cal(o, StatsUtil.color(i), null, null, null)
                is JSONObject -> {
                    val e = o.optString("entity").ifEmpty { return@mapNotNull null }
                    val col = o.optString("color").ifEmpty { null }?.let { StateColor.named(it) ?: Theme.parse(it) } ?: StatsUtil.color(i)
                    Cal(e, col, o.optString("name").ifEmpty { null }, regex(o.optString("allowlist")),
                        regex(o.optString("blocklist").ifEmpty { o.optString("filter") }))
                }
                else -> null
            }.takeIf { it?.entity?.startsWith("calendar.") == true }
        }
    }

    /** Termine von heute (+ startDays) über days Tage; onChange bekommt alle Termine aller Kalender, sortiert. */
    fun subscribe(p: Panel, cals: List<Cal>, startDays: Int, days: Int, view: View, onChange: (List<Ev>) -> Unit) {
        val byCal = HashMap<String, List<Ev>>()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        for (cal in cals) p.subscription { c ->
            val s = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_MONTH, startDays) }
            val e = (s.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, days.coerceAtLeast(1)) }
            c.subscribe(JSONObject().put("type", "calendar/event/subscribe").put("entity_id", cal.entity)
                .put("start", iso.format(s.time)).put("end", iso.format(e.time))) { ev ->
                val a = ev.optJSONArray("events") ?: return@subscribe
                val list = (0 until a.length()).mapNotNull { j -> a.optJSONObject(j)?.let { o ->
                    val st = parse(o.optString("start")) ?: return@let null
                    val en = parse(o.optString("end"))?.first ?: Date(st.first.time + 3_600_000)
                    val title = o.optString("summary")
                    if (cal.allow != null && !cal.allow.containsMatchIn(title)) return@let null
                    if (cal.block != null && cal.block.containsMatchIn(title)) return@let null
                    Ev(title, st.first, en, st.second, o.optString("location"), o.optString("description"), cal)
                } }
                view.post {
                    byCal[cal.entity] = list
                    onChange(byCal.values.flatten().sortedWith(compareBy({ dayKey(it.start) }, { !it.allDay }, { it.start })))
                }
            }
        }
    }

    fun dayKey(d: Date): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(d)

    /** Termine, die den Tag [d0, d1) berühren. */
    fun on(evs: List<Ev>, d0: Date, d1: Date) = evs.filter { it.start.before(d1) && it.end.after(d0) }
        .sortedWith(compareBy({ !it.allDay }, { it.start }))

    fun dayStart(offset: Int): Date = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, offset) }.time

    fun next(d: Date, days: Int = 1): Date = Calendar.getInstance().apply { time = d; add(Calendar.DAY_OF_MONTH, days) }.time

    fun timeFmt(ctx: android.content.Context, fmt: String?): SimpleDateFormat =
        SimpleDateFormat(fmt?.takeIf { it.isNotEmpty() }?.replace("A", "a")
            ?: if (I18n.is24(ctx)) "HH:mm" else "h:mm a", I18n.locale)

    fun bar(ctx: android.content.Context, col: Int) = View(ctx).apply {
        background = GradientDrawable().apply { cornerRadius = ctx.dpf(2f); setColor(col) }
    }
}

/**
 * Terminliste (custom:atomic-calendar-revive, totaldebug/atomic-calendar-revive), Modus „Event“: je Tag links Datum
 * (Tageszahl, darunter Wochentag/Monat), rechts die Termine mit Farbbalken des Kalenders, Titel, Zeit und Ort.
 * Der Monatsmodus (`defaultMode: Calendar`) wird als Liste gezeigt.
 */
object AtomicCalendarCard : CardType {
    override val types = setOf("custom:atomic-calendar-revive")

    override val specs = mapOf(
        "custom:atomic-calendar-revive" to """
            {
              "keys": ["entities", "name", "maxDaysToShow", "maxEventCount", "startDaysAhead", "showLocation",
                       "showDescription", "showNoEventsForToday", "noEventsForTodayText", "noEventText",
                       "hideFinishedEvents", "dimFinishedEvents", "showWeekDay", "showMonth", "hoursFormat",
                       "showMultiDayEventParts", "defaultMode", "showDate", "titleLength", "descLength", "showTodayTomorrow"],
              "values": {"defaultMode": {"allowed": ["Event", "Calendar"]}},
              "partial": {
                "defaultMode": {"en": "Calendar mode is shown as the event list", "de": "Kalendermodus wird als Terminliste gezeigt"},
                "showProgressBar": {"en": "No progress bar", "de": "Ohne Fortschrittsbalken"},
                "showCurrentEventLine": {"en": "No current-time line", "de": "Ohne Linie für die aktuelle Zeit"},
                "showEventIcon": {"en": "No event icons", "de": "Ohne Terminsymbole"},
                "showRelativeTime": {"en": "Absolute times only", "de": "Nur absolute Zeiten"}
              },
              "superfluous": ["language", "showLoader", "refreshInterval", "sortByStartTime", "eventBackground",
                              "eventTitleColor", "dateColor", "dateSize", "timeColor", "timeSize", "locationColor",
                              "locationTextSize", "descColor", "descSize", "dayWrapperLineColor", "eventBarColor",
                              "dateFormat", "showFullDayProgress", "showHiddenText", "showPrivate", "disableEventLink",
                              "disableLocationLink", "linkTarget", "firstDayOfWeek", "compactMode", "calShowDescription"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val cals = CalSource.calendars(card.optJSONArray("entities")).ifEmpty { return null }
        return AtomicView(p, card, cals)
    }

    @SuppressLint("ViewConstructor")
    private class AtomicView(private val p: Panel, private val card: JSONObject, cals: List<CalSource.Cal>) : LinearLayout(p.act) {
        private val ctx = p.act
        private val days = card.optInt("maxDaysToShow", 7).coerceIn(1, 60)
        private val ahead = card.optInt("startDaysAhead", 0).coerceIn(-30, 365)
        private val maxEv = card.optInt("maxEventCount", 0)
        private val showLoc = card.optBoolean("showLocation", true)
        private val showDesc = card.optBoolean("showDescription", false)
        private val noToday = card.optBoolean("showNoEventsForToday", false)
        private val hideDone = card.optBoolean("hideFinishedEvents", false)
        private val dimDone = card.optBoolean("dimFinishedEvents", true)
        private val showWd = card.optBoolean("showWeekDay", false)
        private val showMonth = card.optBoolean("showMonth", false)
        // ab 3.3.9b1 (atomic-calendar-revive 10.4): heute/morgen statt Wochentag/Monat unter der Tageszahl
        private val todayTomorrow = card.optBoolean("showTodayTomorrow", false)
        private val tf = CalSource.timeFmt(ctx, card.optString("hoursFormat"))
        private val body = LinearLayout(ctx).apply { orientation = VERTICAL }

        init {
            orientation = VERTICAL
            background = cardBg(ctx)
            setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(12))
            card.optString("name").ifEmpty { null }?.let { addView(StdUtil.text(ctx, 20f, C.TEXT, 500).apply { text = it
                setPadding(0, ctx.dpi(4), 0, ctx.dpi(8)) }) }
            addView(body, LayoutParams(MATCH, WRAP))
            render(emptyList())
            CalSource.subscribe(p, cals, ahead, days, this) { render(it) }
        }

        private fun render(all: List<CalSource.Ev>) {
            body.removeAllViews()
            val now = Date()
            var evs = if (hideDone) all.filter { it.end.after(now) } else all
            if (maxEv > 0) evs = evs.take(maxEv)
            val line = Theme.color("divider-color", 0x1FFFFFFF)
            var d0 = CalSource.dayStart(ahead)
            var any = false
            repeat(days) { i ->
                val d1 = CalSource.next(d0)
                val dayEvs = CalSource.on(evs, d0, d1)
                val isToday = CalSource.dayKey(d0) == CalSource.dayKey(now)
                if (dayEvs.isNotEmpty() || (isToday && noToday)) {
                    if (any) body.addView(View(ctx).apply { setBackgroundColor(line) }, LayoutParams(MATCH, ctx.dpi(1)))
                    any = true
                    body.addView(dayRow(d0, dayEvs, now))
                }
                d0 = d1
            }
            if (!any) body.addView(StdUtil.text(ctx, 14f, C.DIM).apply {
                text = card.optString("noEventText").ifEmpty { I18n.s(R.string.txt_no_events_to_display) }
                setPadding(0, ctx.dpi(8), 0, ctx.dpi(8)) })
        }

        private fun dayRow(d0: Date, evs: List<CalSource.Ev>, now: Date): View {
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; setPadding(0, ctx.dpi(8), 0, ctx.dpi(8)) }
            val date = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            date.addView(StdUtil.text(ctx, 20f, C.TEXT, 500).apply { text = SimpleDateFormat("d", I18n.locale).format(d0); gravity = Gravity.CENTER })
            val rel = if (!todayTomorrow) null else when (CalSource.dayKey(d0)) {
                CalSource.dayKey(now) -> I18n.s(R.string.txt_today_2)
                CalSource.dayKey(CalSource.dayStart(1)) -> I18n.s(R.string.txt_tomorrow)
                else -> null
            }
            val sub = rel ?: listOfNotNull(if (showWd || !showMonth) SimpleDateFormat("EEE", I18n.locale).format(d0) else null,
                if (showMonth) SimpleDateFormat("MMM", I18n.locale).format(d0) else null).joinToString(" ")
            date.addView(StdUtil.text(ctx, 12f, C.DIM).apply { text = sub; gravity = Gravity.CENTER })
            row.addView(date, LayoutParams(ctx.dpi(52), WRAP))
            val list = LinearLayout(ctx).apply { orientation = VERTICAL }
            if (evs.isEmpty()) list.addView(StdUtil.text(ctx, 14f, C.DIM).apply {
                text = card.optString("noEventsForTodayText").ifEmpty { I18n.s(R.string.txt_no_events_to_display) } })
            evs.forEachIndexed { i, ev -> list.addView(event(ev, now), LayoutParams(MATCH, WRAP).apply { if (i > 0) topMargin = ctx.dpi(8) }) }
            row.addView(list, LayoutParams(0, WRAP, 1f))
            return row
        }

        private fun event(ev: CalSource.Ev, now: Date): View {
            val done = ev.end.before(now)
            val box = LinearLayout(ctx).apply { orientation = HORIZONTAL; if (done && dimDone) alpha = 0.6f }
            box.addView(CalSource.bar(ctx, ev.cal.color), LayoutParams(ctx.dpi(3), MATCH).apply { rightMargin = ctx.dpi(10) })
            val col = LinearLayout(ctx).apply { orientation = VERTICAL }
            col.addView(StdUtil.text(ctx, 15f, C.TEXT, 500).apply { text = ev.title; maxLines = 2 })
            col.addView(StdUtil.text(ctx, 13f, C.DIM).apply {
                text = if (ev.allDay) I18n.s(R.string.txt_all_day) else tf.format(ev.start) + " – " + tf.format(ev.end) })
            if (showLoc && ev.location.isNotEmpty()) col.addView(StdUtil.text(ctx, 13f, C.DIM).apply {
                text = (Mdi.glyph("mdi:map-marker")?.let { "$it " } ?: "") + ev.location; maxLines = 2 })
            if (showDesc && ev.description.isNotEmpty()) col.addView(StdUtil.text(ctx, 13f, C.DIM).apply { text = ev.description; maxLines = 3 })
            box.addView(col, LayoutParams(0, WRAP, 1f))
            box.setOnClickListener { MoreInfo.show(p, ev.cal.entity) }
            return box
        }
    }
}

/**
 * Wochenplaner (custom:week-planner-card, FamousWolf/week-planner-card): Tage als Kacheln im Raster (Spalten nach
 * Breite wie die Karte: `columns` small/medium/large/extraLarge), je Tag Kopf mit Tageszahl und Wochentag (heute /
 * morgen benannt), optional Wetter aus der Tagesvorhersage, darunter die Termine mit Farbrand, Zeit, Titel und Ort.
 */
object WeekPlannerCard : CardType {
    override val types = setOf("custom:week-planner-card")

    override val specs = mapOf(
        "custom:week-planner-card" to """
            {
              "keys": ["calendars", "days", "startingDay", "startingDayOffset", "hideWeekend", "noCardBackground",
                       "compact", "weather", "showLocation", "hidePastEvents", "hideDaysWithoutEvents",
                       "hideTodayWithoutEvents", "title", "columns", "texts", "maxEvents", "maxDayEvents", "timeFormat",
                       "showTitle", "locale"],
              "partial": {
                "legend": {"en": "No legend", "de": "Ohne Legende"},
                "actions": {"en": "Tapping an event opens the calendar", "de": "Tippen auf einen Termin öffnet den Kalender"},
                "dayFormat": {"en": "Day header in the default format", "de": "Tageskopf im Standardformat"},
                "showDescription": {"en": "Without description", "de": "Ohne Beschreibung"}
              },
              "superfluous": ["updateInterval", "dateFormat", "showNavigation", "eventBackground", "combineSimilarEvents",
                              "showLegend", "hideCalendars", "language"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val cals = CalSource.calendars(card.optJSONArray("calendars")).ifEmpty { return null }
        return PlannerView(p, card, cals)
    }

    /** Erster Tag wie startingDay der Karte (today, tomorrow, yesterday oder Wochentag). */
    private fun startOffset(card: JSONObject): Int {
        val base = when (val s = card.optString("startingDay", "today").lowercase(Locale.US)) {
            "today", "" -> 0
            "tomorrow" -> 1
            "yesterday" -> -1
            "month" -> 1 - Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
            else -> {
                val wd = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday").indexOf(s)
                if (wd < 0) 0 else -((Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1 - wd + 7) % 7)
            }
        }
        return base + card.optInt("startingDayOffset", 0) * 7
    }

    @SuppressLint("ViewConstructor")
    private class PlannerView(private val p: Panel, private val card: JSONObject, cals: List<CalSource.Cal>) : LinearLayout(p.act) {
        private val ctx = p.act
        private val days = card.opt("days").let { d -> if (d == "month") Calendar.getInstance().getActualMaximum(Calendar.DAY_OF_MONTH) else (d as? Number)?.toInt() ?: 7 }.coerceIn(1, 62)
        private val start = startOffset(card)
        private val tf = CalSource.timeFmt(ctx, card.optString("timeFormat"))
        private val texts = card.optJSONObject("texts") ?: JSONObject()
        private val grid = LinearLayout(ctx).apply { orientation = VERTICAL }
        private val weather = card.optJSONObject("weather")
        private val weatherId = weather?.optString("entity")?.takeIf { it.startsWith("weather.") }
        private var forecast = HashMap<String, JSONObject>()
        private var evs: List<CalSource.Ev> = emptyList()
        private var cols = 0

        init {
            orientation = VERTICAL
            val bg = !card.optBoolean("noCardBackground")
            if (bg) { background = cardBg(ctx); setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), ctx.dpi(16)) }
            card.optString("title").ifEmpty { null }?.let { addView(StdUtil.text(ctx, 20f, C.TEXT, 500).apply { text = it
                setPadding(0, 0, 0, ctx.dpi(8)) }) }
            addView(grid, LayoutParams(MATCH, WRAP))
            addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
                val c = columnsFor(((r - l) / resources.displayMetrics.density).toInt())
                if (c != cols) { cols = c; post { render() } }
            }
            CalSource.subscribe(p, cals, start, days, this) { evs = it; render() }
            weatherId?.let { id -> p.subscription { c ->
                c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", "daily").put("entity_id", id)) { ev ->
                    val a = ev.optJSONArray("forecast") ?: return@subscribe
                    val m = HashMap<String, JSONObject>()
                    for (i in 0 until a.length()) a.optJSONObject(i)?.let { f -> CalSource.parse(f.optString("datetime"))?.let { m[CalSource.dayKey(it.first)] = f } }
                    post { forecast = m; render() }
                }
            } }
        }

        /** Spalten nach Breite (CSS-Breakpoints der Karte in px ≈ dp): small < 640 ≤ medium < 1024 ≤ large < 1920 ≤ extraLarge. */
        private fun columnsFor(widthDp: Int): Int {
            val c = card.optJSONObject("columns")
            val (key, def) = when {
                widthDp >= 1920 -> "extraLarge" to 7
                widthDp >= 1024 -> "large" to 5
                widthDp >= 640 -> "medium" to 3
                else -> "small" to 1
            }
            return (c?.optInt(key, def) ?: def).coerceIn(1, 7)
        }

        private fun dayName(d: Date): String {
            val today = CalSource.dayKey(Date())
            return when (CalSource.dayKey(d)) {
                today -> texts.optString("today").ifEmpty { I18n.s(R.string.txt_today_2) }
                CalSource.dayKey(CalSource.next(Date())) -> texts.optString("tomorrow").ifEmpty { SimpleDateFormat("EEEE", I18n.locale).format(d) }
                else -> SimpleDateFormat("EEEE", I18n.locale).format(d)
            }
        }

        private fun render() {
            if (cols == 0) return
            grid.removeAllViews()
            val now = Date()
            val hideWeekend = card.optBoolean("hideWeekend")
            val hidePast = card.optBoolean("hidePastEvents")
            val hideEmpty = card.optBoolean("hideDaysWithoutEvents")
            val hideTodayEmpty = card.optBoolean("hideTodayWithoutEvents")
            val maxDay = card.optInt("maxDayEvents", 0)
            val maxAll = card.optInt("maxEvents", 0)
            var shown = 0
            val boxes = ArrayList<View>()
            var d0 = CalSource.dayStart(start)
            repeat(days) {
                val d1 = CalSource.next(d0)
                val wd = Calendar.getInstance().apply { time = d0 }.get(Calendar.DAY_OF_WEEK)
                var list = CalSource.on(evs, d0, d1)
                if (hidePast) list = list.filter { it.end.after(now) }
                if (maxDay > 0) list = list.take(maxDay)
                if (maxAll > 0) list = list.take((maxAll - shown).coerceAtLeast(0))
                shown += list.size
                val isToday = CalSource.dayKey(d0) == CalSource.dayKey(now)
                val skip = (hideWeekend && (wd == Calendar.SATURDAY || wd == Calendar.SUNDAY)) ||
                    (list.isEmpty() && ((hideEmpty && !isToday) || (isToday && hideTodayEmpty)))
                if (!skip) boxes += day(d0, list, isToday)
                d0 = d1
            }
            boxes.chunked(cols).forEachIndexed { r, chunk ->
                val row = LinearLayout(ctx).apply { orientation = HORIZONTAL }
                for (i in 0 until cols) {
                    val v = chunk.getOrNull(i) ?: View(ctx)
                    row.addView(v, LayoutParams(0, WRAP, 1f).apply { if (i > 0) leftMargin = ctx.dpi(12) })
                }
                grid.addView(row, LayoutParams(MATCH, WRAP).apply { if (r > 0) topMargin = ctx.dpi(16) })
            }
            if (boxes.isEmpty()) grid.addView(StdUtil.text(ctx, 14f, C.DIM).apply {
                text = texts.optString("noEvents").ifEmpty { I18n.s(R.string.txt_no_events_to_display) } })
        }

        private fun day(d0: Date, list: List<CalSource.Ev>, isToday: Boolean): View {
            val box = LinearLayout(ctx).apply { orientation = VERTICAL }
            val head = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(StdUtil.text(ctx, 26f, if (isToday) C.PRIMARY else C.TEXT, 500).apply { text = SimpleDateFormat("d", I18n.locale).format(d0) },
                LayoutParams(WRAP, WRAP).apply { rightMargin = ctx.dpi(8) })
            val names = LinearLayout(ctx).apply { orientation = VERTICAL }
            names.addView(StdUtil.text(ctx, 14f, C.TEXT, 500).apply { text = dayName(d0) })
            names.addView(StdUtil.text(ctx, 12f, C.DIM).apply { text = SimpleDateFormat("MMMM", I18n.locale).format(d0) })
            head.addView(names, LayoutParams(0, WRAP, 1f))
            forecast[CalSource.dayKey(d0)]?.let { f -> head.addView(weatherOf(f)) }
            box.addView(head, LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.dpi(6) })
            if (list.isEmpty()) box.addView(StdUtil.text(ctx, 13f, C.DIM).apply { text = texts.optString("noEvents").ifEmpty { I18n.s(R.string.txt_no_events_to_display) } })
            val compact = card.optBoolean("compact")
            val showLoc = card.optBoolean("showLocation")
            val now = Date()
            for (ev in list) {
                val e = LinearLayout(ctx).apply { orientation = HORIZONTAL; if (ev.end.before(now)) alpha = 0.6f }
                e.addView(CalSource.bar(ctx, ev.cal.color), LayoutParams(ctx.dpi(3), MATCH).apply { rightMargin = ctx.dpi(8) })
                val c = LinearLayout(ctx).apply { orientation = VERTICAL; setPadding(0, ctx.dpi(2), 0, ctx.dpi(2)) }
                val time = if (ev.allDay) texts.optString("fullDay").ifEmpty { I18n.s(R.string.txt_all_day) } else tf.format(ev.start) + " – " + tf.format(ev.end)
                if (compact) c.addView(StdUtil.text(ctx, 13f, C.TEXT).apply { text = "$time  ${ev.title}"; maxLines = 1 })
                else {
                    c.addView(StdUtil.text(ctx, 12f, C.DIM).apply { text = time })
                    c.addView(StdUtil.text(ctx, 14f, C.TEXT, 500).apply { text = ev.title; maxLines = 2 })
                    if (showLoc && ev.location.isNotEmpty()) c.addView(StdUtil.text(ctx, 12f, C.DIM).apply { text = ev.location; maxLines = 1 })
                }
                e.addView(c, LayoutParams(0, WRAP, 1f))
                e.setOnClickListener { MoreInfo.show(p, ev.cal.entity) }
                box.addView(e, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(6) })
            }
            return box
        }

        private fun weatherOf(f: JSONObject): View {
            val w = weather ?: JSONObject()
            val box = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            if (w.optBoolean("showCondition", true)) box.addView(IconView(ctx, 22, false).apply {
                set("mdi:" + (Ha.WEATHER_ICON[f.optString("condition")] ?: "weather-cloudy"), C.TEXT, false) },
                LayoutParams(ctx.dpi(24), ctx.dpi(24)))
            val parts = ArrayList<String>()
            if (w.optBoolean("showTemperature", true)) f.optDouble("temperature").takeIf { !it.isNaN() }?.let { parts += "${Math.round(it)}°" }
            if (w.optBoolean("showLowTemperature")) f.optDouble("templow").takeIf { !it.isNaN() }?.let { parts += "${Math.round(it)}°" }
            if (parts.isNotEmpty()) box.addView(StdUtil.text(ctx, 13f, C.DIM).apply { text = parts.joinToString(" / "); setPadding(ctx.dpi(4), 0, 0, 0) })
            return box
        }
    }
}
