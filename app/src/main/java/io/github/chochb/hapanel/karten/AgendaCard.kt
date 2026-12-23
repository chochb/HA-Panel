package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Eigene Karte „Termine & To-dos“ (custom:hapanel-agenda-card, ab App 3.4.2b5 / Integration 3.2.2b4).
 * Web-Gegenstück: Integration frontend/hapanel-agenda-card.js – Regeln (Dauer, [anzeige …], Fenster, Sortierung) gleich halten.
 *
 * Ein Eintrag erscheint ab show_before vor Beginn (Termin) bzw. Fälligkeit (To-do) und verschwindet show_after nach
 * dem Ende (until: start = nach dem Beginn). Je Eintrag überschreibt eine Zeile `[anzeige -1d +2h]` / `[show …]` in
 * der Beschreibung die Zeiten, `[anzeige immer]` zeigt ihn immer. To-do nur mit Datum = ganzer Tag.
 * Neu gezeichnet wird nur bei neuen Daten und zum nächsten Wechselzeitpunkt (kein Minutentakt).
 */
object AgendaCard : CardType {
    const val TYPE = "custom:hapanel-agenda-card"
    override val types = setOf(TYPE)
    override val specs = mapOf(TYPE to """
        {"keys": ["title", "calendars", "todos", "show_before", "show_after", "until", "todo_without_due",
                  "keep_overdue", "show_description", "hide_when_empty", "max_items", "days_ahead"],
         "values": {"until": {"allowed": ["end", "start"]}, "todo_without_due": {"allowed": ["hide", "show"]}}}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(4, 0)

    private const val MIN = 60_000L
    const val DAY = 86_400_000L

    // --- Regeln (wie hapanel-agenda-card.js), ohne Android-Abhängigkeit testbar ---

    /** Dauer in Minuten: Zahl, {days, hours, minutes, seconds}, "HH:MM[:SS]" oder "1d 2h 30m" (d/t, h/std, m/min). */
    fun duration(v: Any?): Double? {
        when (v) {
            null, JSONObject.NULL -> return null
            is Number -> return v.toDouble()
            is JSONObject -> return v.optDouble("days", 0.0).orZero() * 1440 + v.optDouble("hours", 0.0).orZero() * 60 +
                v.optDouble("minutes", 0.0).orZero() + v.optDouble("seconds", 0.0).orZero() / 60
        }
        val s = v.toString().trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null
        Regex("""^(\d+):(\d{1,2})(?::(\d{1,2}))?$""").matchEntire(s)?.let { m ->
            return m.groupValues[1].toDouble() * 60 + m.groupValues[2].toDouble() + (m.groupValues[3].toDoubleOrNull() ?: 0.0) / 60
        }
        var total = 0.0
        var any = false
        for (m in Regex("""(\d+(?:[.,]\d+)?)\s*(d|t|h|std|min|m)?""").findAll(s)) {
            val n = m.groupValues[1].replace(',', '.').toDouble()
            total += when (m.groupValues[2]) { "d", "t" -> n * 1440; "h", "std" -> n * 60; else -> n }
            any = true
        }
        return if (any) total else null
    }

    private fun Double.orZero() = if (isNaN()) 0.0 else this

    class Tag(val before: Double?, val after: Double?, val always: Boolean, val rest: String)

    private val TAG = Regex("""\[(?:anzeige|show)\s+([^\]]*)]""", RegexOption.IGNORE_CASE)

    fun tag(desc: String): Tag {
        val m = TAG.find(desc) ?: return Tag(null, null, false, desc)
        var before: Double? = null; var after: Double? = null; var always = false
        for (tok in m.groupValues[1].trim().split(Regex("""\s+"""))) when {
            tok.equals("immer", true) || tok.equals("always", true) -> always = true
            tok.startsWith("-") -> before = duration(tok.substring(1))
            tok.startsWith("+") -> after = duration(tok.substring(1))
        }
        return Tag(before, after, always, desc.replace(TAG, "").replace(Regex("""\n{2,}"""), "\n").trim())
    }

    class Cfg(val calendars: List<Pair<String, String?>>, val todos: List<String>, val before: Double, val after: Double,
              val untilStart: Boolean, val withoutDue: Boolean, val keepOverdue: Boolean, val showDescription: Boolean,
              val hideWhenEmpty: Boolean, val maxItems: Int, val daysAhead: Int)

    fun cfg(card: JSONObject): Cfg {
        fun list(key: String): List<Pair<String, String?>> {
            val a = card.opt(key)
            val arr = when (a) { is JSONArray -> a; is String -> JSONArray().put(a); else -> JSONArray() }
            return (0 until arr.length()).mapNotNull { i ->
                when (val o = arr.opt(i)) {
                    is JSONObject -> o.optString("entity").ifEmpty { null }?.let { it to o.optString("color").ifEmpty { null } }
                    is String -> o.ifEmpty { null }?.let { it to null }
                    else -> null
                }
            }
        }
        return Cfg(list("calendars"), list("todos").map { it.first },
            duration(card.opt("show_before")) ?: 60.0, duration(card.opt("show_after")) ?: 0.0,
            card.optString("until") == "start", card.optString("todo_without_due") == "show",
            card.optBoolean("keep_overdue", true), card.optBoolean("show_description", false),
            card.optBoolean("hide_when_empty", true), card.optInt("max_items", 0),
            card.optInt("days_ahead", 7).coerceIn(1, 60))
    }

    /** Eintrag; start/end in ms, start = null bei To-do ohne Fälligkeit. */
    class Item(val kind: String, val entity: String, val uid: String, val title: String, val description: String,
               val start: Long?, val end: Long?, val allDay: Boolean, val color: Int = 0, val status: String = "") {
        var ws = Long.MIN_VALUE; var we = Long.MAX_VALUE; var always = false; var overdue = false; var shownDesc = description
    }

    private fun window(it: Item, c: Cfg): Item {
        val t = tag(it.description)
        val before = t.before ?: c.before
        val after = t.after ?: c.after
        val anchor = if (c.untilStart && it.kind == "event") it.start!! else it.end!!
        it.ws = it.start!! - (before * MIN).toLong(); it.we = anchor + (after * MIN).toLong()
        it.always = t.always; it.shownDesc = t.rest
        return it
    }

    fun visible(events: List<Item>, todos: List<Item>, c: Cfg, now: Long): List<Item> {
        val out = ArrayList<Item>()
        for (e in events) { window(e, c); if (e.always || (now >= e.ws && now < e.we)) out += e }
        for (it in todos) {
            if (it.status == "completed") continue
            if (it.start == null) {
                val t = tag(it.description)
                it.shownDesc = t.rest
                if (t.always || c.withoutDue) out += it
                continue
            }
            window(it, c)
            it.overdue = now >= it.end!!
            if (it.always || (now >= it.ws && now < it.we) || (c.keepOverdue && it.overdue)) out += it
        }
        out.sortWith(compareBy<Item>({ if (it.overdue) 0 else 1 }, { it.start ?: Long.MAX_VALUE }))
        return if (c.maxItems > 0) out.take(c.maxItems) else out
    }

    /** Nächster Zeitpunkt, an dem ein Eintrag erscheint oder verschwindet (Long.MAX_VALUE = keiner). */
    fun nextChange(items: List<Item>, c: Cfg, now: Long): Long {
        var next = Long.MAX_VALUE
        for (it in items) {
            if (it.start == null) continue
            window(it, c)
            for (x in longArrayOf(it.ws, it.we, it.end!!)) if (x in (now + 1) until next) next = x
        }
        return next
    }

    // --- Texte (Anzeige) ---

    private val TEXT = mapOf(
        "en" to listOf("Today", "Tomorrow", "Yesterday", "All day", "until", "Overdue", "Due", "Nothing coming up"),
        "de" to listOf("Heute", "Morgen", "Gestern", "Ganztägig", "bis", "Überfällig", "Fällig", "Nichts anstehend"),
        "fr" to listOf("Aujourd'hui", "Demain", "Hier", "Toute la journée", "jusqu'à", "En retard", "Échéance", "Rien à venir"),
        "nl" to listOf("Vandaag", "Morgen", "Gisteren", "Hele dag", "tot", "Achterstallig", "Vervalt", "Niets gepland"),
        "es" to listOf("Hoy", "Mañana", "Ayer", "Todo el día", "hasta", "Atrasado", "Vence", "Nada próximo"),
        "it" to listOf("Oggi", "Domani", "Ieri", "Tutto il giorno", "fino alle", "In ritardo", "Scadenza", "Niente in programma"),
        "pl" to listOf("Dziś", "Jutro", "Wczoraj", "Cały dzień", "do", "Zaległe", "Termin", "Nic zaplanowanego"),
        "sk" to listOf("Dnes", "Zajtra", "Včera", "Celý deň", "do", "Po termíne", "Termín", "Nič naplánované"),
    )
    fun t(i: Int) = (TEXT[I18n.locale.language] ?: TEXT.getValue("en"))[i]

    fun dayStart(ms: Long, zone: ZoneId) =
        java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    private fun dayLabel(ms: Long, zone: ZoneId): String {
        val d = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return when (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(zone), d)) {
            0L -> t(0); 1L -> t(1); -1L -> t(2)
            else -> HaTime.format(ms, "EEEdM", zone)
        }
    }

    fun secondary(it: Item, now: Long, zone: ZoneId): String {
        val s = it.start ?: return ""
        if (it.kind == "todo") return (if (it.overdue) t(5) else t(6)) + " · " + dayLabel(s, zone) + if (it.allDay) "" else ", " + HaTime.time(s, zone)
        val e = it.end!!
        if (it.allDay) { val last = e - DAY; return if (last > s) dayLabel(s, zone) + " – " + dayLabel(last, zone) else dayLabel(s, zone) + " · " + t(3) }
        if (now in s until e) return t(4) + " " + HaTime.time(e, zone)
        return dayLabel(s, zone) + ", " + HaTime.time(s, zone) + " – " + HaTime.time(e, zone)
    }

    // --- Daten (auch für den Bildschirmschoner, ab App 3.4.2b6) ---

    fun calendarColor(i: Int, name: String?): Int = name?.let { StateColor.named(it) ?: Theme.parse(it) } ?: StatsUtil.color(i)

    private fun parse(s: String, zone: ZoneId): Pair<Long, Boolean>? = when {
        s.isEmpty() -> null
        HaTime.isDate(s) -> LocalDate.parse(s).atStartOfDay(zone).toInstant().toEpochMilli() to true
        else -> HaTime.parseMs(s)?.let { it to false }
    }

    /** calendar/event/subscribe: gestern bis heute + days_ahead + Vorlauf. */
    fun calendarPayload(ent: String, c: Cfg, zone: ZoneId): JSONObject {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val today = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today + (c.daysAhead + 1) * DAY + (c.before * MIN).toLong()
        return JSONObject().put("type", "calendar/event/subscribe").put("entity_id", ent)
            .put("start", iso.format(Date(today - DAY))).put("end", iso.format(Date(end)))
    }

    fun todoPayload(ent: String): JSONObject = JSONObject().put("type", "todo/item/subscribe").put("entity_id", ent)

    fun parseEvents(ev: JSONObject, ent: String, col: Int, zone: ZoneId): List<Item> {
        val a = ev.optJSONArray("events") ?: JSONArray()
        return (0 until a.length()).mapNotNull { j -> a.optJSONObject(j)?.let { o ->
            val st = parse(o.optString("start"), zone) ?: return@let null
            val en = parse(o.optString("end"), zone)?.first ?: (st.first + 3_600_000)
            Item("event", ent, o.optString("uid") + "@" + st.first, o.optString("summary"),
                if (o.isNull("description")) "" else o.optString("description"), st.first, en, st.second, col)
        } }
    }

    fun parseTodos(ev: JSONObject, ent: String, zone: ZoneId): List<Item> {
        val a = ev.optJSONArray("items") ?: JSONArray()
        return (0 until a.length()).mapNotNull { j -> a.optJSONObject(j)?.let { o ->
            val d = parse(TodoListCard.str(o, "due"), zone)
            Item("todo", ent, TodoListCard.str(o, "uid"), TodoListCard.str(o, "summary"), TodoListCard.str(o, "description"),
                d?.first, d?.let { if (it.second) it.first + DAY else it.first }, d?.second == true, status = TodoListCard.str(o, "status"))
        } }
    }

    // --- Karte ---

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val c = cfg(card)
        val zone = HaTime.zone()
        val frame = FrameLayout(ctx)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx); setPadding(0, ctx.dpi(4), 0, ctx.dpi(8)) }
        frame.addView(root, FrameLayout.LayoutParams(MATCH, WRAP))
        card.optString("title").ifEmpty { null }?.let { root.addView(cardHeader(ctx, it)) }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list, LinearLayout.LayoutParams(MATCH, WRAP))
        val events = HashMap<String, List<Item>>()
        val todos = HashMap<String, List<Item>>()
        var sig: String? = null
        lateinit var render: () -> Unit
        val timer = Runnable { render() }

        render = {
            val now = System.currentTimeMillis()
            val evs = events.values.flatten(); val tds = todos.values.flatten()
            val shown = visible(evs, tds, c, now)
            val noSource = c.calendars.isEmpty() && c.todos.isEmpty()
            frame.visibility = if (!noSource && shown.isEmpty() && c.hideWhenEmpty) View.GONE else View.VISIBLE
            // nächster Wechsel (spätestens Mitternacht für „Heute/Morgen“)
            frame.removeCallbacks(timer)
            val next = minOf(nextChange(evs + tds, c, now), dayStart(now, zone) + DAY)
            frame.postDelayed(timer, (next - now + 500).coerceIn(1000, 6 * 3_600_000L))
            val newSig = shown.joinToString("|") { "${it.uid}:${it.title}:${it.overdue}:${secondary(it, now, zone)}:${it.shownDesc}" } + noSource
            if (newSig != sig) {
                sig = newSig
                list.removeAllViews()
                if (noSource || shown.isEmpty()) list.addView(StdUtil.text(ctx, 14f, C.DIM).apply {
                    text = if (noSource) "calendars / todos?" else t(7); setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), ctx.dpi(4)) })
                for (it in shown) {
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = ctx.dpi(40); setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(8)) }
                    val lead = FrameLayout(ctx)
                    if (it.kind == "todo") {
                        val box = View(ctx).apply { background = GradientDrawable().apply { cornerRadius = ctx.dpf(4f); setStroke(ctx.dpi(2), C.PRIMARY) } }
                        lead.addView(box, FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18), Gravity.CENTER))
                        val item = it
                        lead.setOnClickListener {
                            box.background = GradientDrawable().apply { cornerRadius = ctx.dpf(4f); setColor(C.PRIMARY) }
                            p.call("todo.update_item", JSONObject().put("entity_id", item.entity), JSONObject().put("item", item.uid).put("status", "completed"))
                        }
                    } else {
                        lead.addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(it.color) } },
                            FrameLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10), Gravity.CENTER))
                    }
                    row.addView(lead, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(40)).apply { rightMargin = ctx.dpi(12) })
                    val main = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    main.addView(StdUtil.text(ctx, 16f, C.TEXT).apply { text = it.title; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    secondary(it, now, zone).ifEmpty { null }?.let { s ->
                        main.addView(StdUtil.text(ctx, 13f, if (it.overdue) C.WARNING else C.DIM).apply { text = s })
                    }
                    if (c.showDescription && it.shownDesc.isNotEmpty()) main.addView(StdUtil.text(ctx, 13f, C.DIM).apply {
                        text = it.shownDesc; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                    row.addView(main, LinearLayout.LayoutParams(0, WRAP, 1f))
                    val ent = it.entity
                    row.setOnClickListener { MoreInfo.show(p, ent) }
                    list.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
                }
            }
        }

        c.calendars.forEachIndexed { i, (ent, colName) ->
            val col = calendarColor(i, colName)
            p.subscription { cl ->
                // Bereich beim (Neu-)Anlegen: gestern bis heute + days_ahead + Vorlauf (Bildschirm aus/an legt neu an)
                cl.subscribe(calendarPayload(ent, c, zone)) { ev -> val l = parseEvents(ev, ent, col, zone); frame.post { events[ent] = l; render() } }
            }
        }
        for (ent in c.todos) p.subscription { cl ->
            cl.subscribe(todoPayload(ent)) { ev -> val l = parseTodos(ev, ent, zone); frame.post { todos[ent] = l; render() } }
        }
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { render() }
            override fun onViewDetachedFromWindow(v: View) { frame.removeCallbacks(timer) }
        })
        return frame
    }
}
