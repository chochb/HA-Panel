package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * calendar wie hui-calendar-card (ha-full-calendar): Kopf mit Zeitraum, ‹ ›, „Heute“ und Ansichtswahl (Monat, Tag, Liste);
 * Monat als Raster mit Terminpunkten, Liste (listWeek) mit Tageskopf und Zeit · Punkt · Titel.
 */
object CalendarCardType : CardType {
    override val types = setOf("calendar")
    override val specs = mapOf("calendar" to """
        {"keys": ["entities", "title", "initial_view", "theme"],
         "values": {"initial_view": {"allowed": ["dayGridMonth", "dayGridDay", "listWeek"]}},
         "partial": {"show_add_event": {"en": "No 'add event' button", "de": "Ohne Knopf „Termin hinzufügen“"},
                     "add_event_size": {"en": "No 'add event' button", "de": "Ohne Knopf „Termin hinzufügen“"},
                     "add_event_style": {"en": "No 'add event' button", "de": "Ohne Knopf „Termin hinzufügen“"}}}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(4, 4)

    private class Ev(val title: String, val start: Date, val end: Date, val allDay: Boolean, val color: Int, val entity: String)

    private fun parse(s: String): Pair<Date, Boolean>? {
        if (s.isEmpty()) return null
        if (s.length == 10) return try { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(s)!! to true } catch (e: Exception) { null }
        for (f in listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mmXXX"))
            try { return SimpleDateFormat(f, Locale.US).parse(s)!! to false } catch (e: Exception) {}
        return null
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val arr = card.optJSONArray("entities") ?: return null
        val ents = (0 until arr.length()).map { i -> arr.opt(i).let { o -> if (o is JSONObject) o.optString("entity") to o.optString("color").ifEmpty { null } else o.toString() to null } }
        if (ents.isEmpty()) return null
        var view = card.optString("initial_view", "dayGridMonth")
        val anchor = Calendar.getInstance()
        val events = HashMap<String, List<Ev>>()
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx); setPadding(0, 0, 0, ctx.dpi(8)) }
        card.optString("title").ifEmpty { null }?.let { root.addView(cardHeader(ctx, it)) }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(8), 0) }
        val period = StdUtil.text(ctx, 28f, C.TEXT)
        head.addView(period, LinearLayout.LayoutParams(0, WRAP, 1f))
        val prev = iconButton(ctx, "mdi:chevron-left") {}.apply { background = null; setTextColor(C.TEXT) }
        val next = iconButton(ctx, "mdi:chevron-right") {}.apply { background = null; setTextColor(C.TEXT) }
        head.addView(prev, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48))); head.addView(next, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        root.addView(head)
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(12)) }
        val today = StdUtil.text(ctx, 14f, C.PRIMARY, 500).apply { text = if (I18n.de) "Heute" else "Today"; setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8)) }
        bar.addView(today); bar.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        val toggle = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; background = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(HaUi.alpha(C.PRIMARY, 0.4f)) } }
        val views = listOf("dayGridMonth" to "mdi:view-module", "dayGridDay" to "mdi:view-agenda", "listWeek" to "mdi:view-day")
        bar.addView(toggle, LinearLayout.LayoutParams(WRAP, ctx.dpi(36)))
        root.addView(bar)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        val loc = I18n.locale
        val timeF = SimpleDateFormat("HH:mm", loc)

        fun range(): Pair<Date, Date> {
            val c = anchor.clone() as Calendar
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            return when (view) {
                "dayGridMonth" -> { c.set(Calendar.DAY_OF_MONTH, 1); val s = c.time; c.add(Calendar.MONTH, 1); s to c.time }
                "dayGridDay" -> { val s = c.time; c.add(Calendar.DAY_OF_MONTH, 1); s to c.time }
                // listWeek in HA: 7 Tage ab dem gewählten Tag (heute)
                else -> { val s = c.time; c.add(Calendar.DAY_OF_MONTH, 7); s to c.time }
            }
        }

        fun dayEvents(d0: Date, d1: Date) = events.values.flatten().filter { it.start.before(d1) && it.end.after(d0) }.sortedWith(compareBy({ !it.allDay }, { it.start }))

        var loadRef: () -> Unit = {}
        fun dot(col: Int) = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) } }

        fun render() {
            val (s, e) = range()
            period.text = when (view) {
                "dayGridMonth" -> SimpleDateFormat("LLLL yyyy", loc).format(s)
                "dayGridDay" -> SimpleDateFormat(if (I18n.de) "d. MMMM yyyy" else "MMMM d, yyyy", loc).format(s)
                else -> { val last = Date(e.time - 86_400_000)
                    SimpleDateFormat("d.", loc).format(s) + "–" + SimpleDateFormat(if (I18n.de) "d. MMM yyyy" else "MMM d, yyyy", loc).format(last) }
            }
            toggle.removeAllViews()
            for ((v, ic) in views) toggle.addView(IconView(ctx, 20, false).apply {
                set(ic, if (v == view) Theme.color("text-primary-color", android.graphics.Color.WHITE) else C.PRIMARY, false)
                if (v == view) background = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(C.PRIMARY) }
                setOnClickListener { view = v; events.clear(); render(); loadRef() }
            }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(36)))
            body.removeAllViews()
            if (view == "dayGridMonth") {
                val line = Theme.color("divider-color", 0x1FFFFFFF)
                val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0x40000000) }
                val c = Calendar.getInstance().apply { time = s }
                val wf = SimpleDateFormat("EEEEE", loc)
                val tmp = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, Calendar.MONDAY) }
                val hdr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                repeat(7) {
                    hdr.addView(StdUtil.text(ctx, 12f, C.TEXT, 700).apply { text = wf.format(tmp.time).uppercase(loc); gravity = Gravity.CENTER
                        typeface = android.graphics.Typeface.DEFAULT_BOLD }, LinearLayout.LayoutParams(0, ctx.dpi(20), 1f))
                    tmp.add(Calendar.DAY_OF_MONTH, 1)
                }
                box.addView(hdr)
                val lead = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
                c.add(Calendar.DAY_OF_MONTH, -lead)
                val todayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                val month = Calendar.getInstance().apply { time = s }.get(Calendar.MONTH)
                repeat(6) {
                    box.addView(View(ctx).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(MATCH, ctx.dpi(1)))
                    val week = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                    repeat(7) { col ->
                        val d0 = c.time; c.add(Calendar.DAY_OF_MONTH, 1); val d1 = c.time
                        val inMonth = Calendar.getInstance().apply { time = d0 }.get(Calendar.MONTH) == month
                        val isToday = SimpleDateFormat("yyyyMMdd", Locale.US).format(d0) == todayKey
                        val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, ctx.dpi(2), 0, ctx.dpi(2)) }
                        cell.addView(StdUtil.text(ctx, 12f, if (isToday) Theme.color("text-primary-color", android.graphics.Color.WHITE) else if (inMonth) C.TEXT else C.DIM).apply {
                            text = Calendar.getInstance().apply { time = d0 }.get(Calendar.DAY_OF_MONTH).toString(); gravity = Gravity.CENTER
                            if (isToday) background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.PRIMARY) }
                        }, LinearLayout.LayoutParams(ctx.dpi(if (isToday) 26 else 20), ctx.dpi(if (isToday) 26 else 18)))
                        // FullCalendar (schmal): „+n“ unten in der Zelle
                        val n = dayEvents(d0, d1).size
                        cell.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
                        cell.addView(StdUtil.text(ctx, 11f, C.DIM).apply { text = if (n > 0) "+$n" else ""; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, ctx.dpi(13)))
                        val ds = d0
                        cell.setOnClickListener { anchor.time = ds; view = "dayGridDay"; events.clear(); render(); loadRef() }
                        week.addView(cell, LinearLayout.LayoutParams(0, ctx.dpi(41), 1f))
                        if (col < 6) week.addView(View(ctx).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(ctx.dpi(1), MATCH))
                    }
                    box.addView(week)
                }
                body.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = ctx.dpi(8); rightMargin = ctx.dpi(8) })
                return
            }
            // Liste (listWeek) bzw. Tag: Tageskopf, Zeilen Zeit · Punkt · Titel
            val c = Calendar.getInstance().apply { time = s }
            var any = false
            while (c.time.before(e)) {
                val d0 = c.time; c.add(Calendar.DAY_OF_MONTH, 1); val d1 = c.time
                val evs = dayEvents(d0, d1)
                if (evs.isEmpty() && view == "listWeek") continue
                any = true
                val hdr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8)); setBackgroundColor(0x66000000) }
                hdr.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = SimpleDateFormat("EEEE", loc).format(d0) }, LinearLayout.LayoutParams(0, WRAP, 1f))
                hdr.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = SimpleDateFormat(if (I18n.de) "d. MMMM yyyy" else "MMMM d, yyyy", loc).format(d0) })
                body.addView(hdr, LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = ctx.dpi(8); rightMargin = ctx.dpi(8) })
                for (ev in evs) {
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12)) }
                    row.addView(StdUtil.text(ctx, 14f, C.TEXT).apply {
                        text = if (ev.allDay) (if (I18n.de) "ganztägig" else "all-day") else timeF.format(ev.start) + " - " + timeF.format(ev.end)
                    }, LinearLayout.LayoutParams(ctx.dpi(108), WRAP))
                    row.addView(dot(ev.color), LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)).apply { leftMargin = ctx.dpi(8); rightMargin = ctx.dpi(16) })
                    row.addView(StdUtil.text(ctx, 14f, C.TEXT).apply { text = ev.title }, LinearLayout.LayoutParams(0, WRAP, 1f))
                    row.setOnClickListener { MoreInfo.show(p, ev.entity) }
                    body.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = ctx.dpi(8); rightMargin = ctx.dpi(8) })
                }
            }
            if (!any) body.addView(StdUtil.text(ctx, 14f, C.DIM).apply { text = if (I18n.de) "Keine Termine" else "No events to display"; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(24), 0, ctx.dpi(24)) },
                LinearLayout.LayoutParams(MATCH, WRAP))
        }

        fun load() {
            val c = p.client?.takeIf { it.ready } ?: run { root.postDelayed({ load() }, 2000); return }
            val (s, e) = range()
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
            ents.forEachIndexed { i, (ent, colName) ->
                val col = colName?.let { StateColor.named(it) ?: Theme.parse(it) } ?: StatsUtil.color(i)
                c.subscribe(JSONObject().put("type", "calendar/event/subscribe").put("entity_id", ent).put("start", iso.format(s)).put("end", iso.format(e))) { ev ->
                    val a = ev.optJSONArray("events") ?: return@subscribe
                    val list = (0 until a.length()).mapNotNull { j -> a.optJSONObject(j)?.let { o ->
                        val st = parse(o.optString("start")) ?: return@let null
                        val en = parse(o.optString("end"))?.first ?: Date(st.first.time + 3_600_000)
                        Ev(o.optString("summary"), st.first, en, st.second, col, ent) } }
                    root.post { events[ent] = list; render() }
                }
            }
        }
        loadRef = { load() }
        prev.setOnClickListener { when (view) { "dayGridMonth" -> anchor.add(Calendar.MONTH, -1); "dayGridDay" -> anchor.add(Calendar.DAY_OF_MONTH, -1); else -> anchor.add(Calendar.DAY_OF_MONTH, -7) }; events.clear(); render(); load() }
        next.setOnClickListener { when (view) { "dayGridMonth" -> anchor.add(Calendar.MONTH, 1); "dayGridDay" -> anchor.add(Calendar.DAY_OF_MONTH, 1); else -> anchor.add(Calendar.DAY_OF_MONTH, 7) }; events.clear(); render(); load() }
        today.setOnClickListener { anchor.time = Date(); events.clear(); render(); load() }
        render(); load()
        return root
    }
}
