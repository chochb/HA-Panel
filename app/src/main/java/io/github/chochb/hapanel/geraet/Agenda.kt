package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Termine & To-dos im Bildschirmschoner (ab App 3.4.2b6 / Integration 3.2.2b5, Einstellungen agenda_*).
 *
 * Ein Eintrag erscheint ab show_before vor Beginn (Termin) bzw. Fälligkeit (To-do) und verschwindet show_after nach
 * dem Ende (until: start = nach dem Beginn). Je Eintrag überschreibt eine Zeile `[anzeige -1d +2h]` / `[show …]` in
 * der Beschreibung die Zeiten, `[anzeige immer]` zeigt ihn immer. To-do nur mit Datum = ganzer Tag.
 * Neu gezeichnet wird nur bei neuen Daten und zum nächsten Wechselzeitpunkt (kein Minutentakt).
 */
object Agenda {
    private const val MIN = 60_000L
    const val DAY = 86_400_000L

    // --- Regeln, ohne Android-Abhängigkeit testbar ---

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

    /** Vorlauf: Minuten, "all"/"alle" = alle anstehenden (unendlich, nur durch days_ahead begrenzt). */
    fun before(v: Any?): Double? =
        if (v is String && v.trim().lowercase(Locale.ROOT) in setOf("all", "alle")) Double.POSITIVE_INFINITY else duration(v)

    /** ab 3.4.4b3: eigene Werte je Kalender/To-do-Liste (agenda_sources); null = allgemeiner Wert. */
    class Src(val before: Double?, val after: Double?, val untilStart: Boolean?, val withoutDue: Boolean?,
              val keepOverdue: Boolean?, val daysAhead: Int?)

    class Cfg(val calendars: List<Pair<String, String?>>, val todos: List<String>, val before: Double, val after: Double,
              val untilStart: Boolean, val withoutDue: Boolean, val keepOverdue: Boolean, val showDescription: Boolean,
              val hideWhenEmpty: Boolean, val maxItems: Int, val daysAhead: Int, val sources: Map<String, Src> = emptyMap()) {
        fun before(e: String) = sources[e]?.before ?: before
        fun after(e: String) = sources[e]?.after ?: after
        fun untilStart(e: String) = sources[e]?.untilStart ?: untilStart
        fun withoutDue(e: String) = sources[e]?.withoutDue ?: withoutDue
        fun keepOverdue(e: String) = sources[e]?.keepOverdue ?: keepOverdue
        fun daysAhead(e: String) = sources[e]?.daysAhead ?: daysAhead
    }

    private fun src(o: JSONObject): Src = Src(
        before(o.opt("before")), duration(o.opt("after")),
        o.optString("until").takeIf { it == "start" || it == "end" }?.let { it == "start" },
        o.optString("todo_without_due").takeIf { it == "show" || it == "hide" }?.let { it == "show" },
        if (o.opt("keep_overdue") is Boolean) o.optBoolean("keep_overdue") else null,
        o.optInt("days_ahead", 0).takeIf { it > 0 }?.coerceIn(1, 60))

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
            before(card.opt("show_before")) ?: 60.0, duration(card.opt("show_after")) ?: 0.0,
            card.optString("until") == "start", card.optString("todo_without_due") == "show",
            card.optBoolean("keep_overdue", true), card.optBoolean("show_description", false),
            card.optBoolean("hide_when_empty", true), card.optInt("max_items", 0),
            card.optInt("days_ahead", 7).coerceIn(1, 60),
            card.optJSONObject("sources")?.let { o -> o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.let { k to src(it) } }.toMap() }
                ?: emptyMap())
    }

    /** Eintrag; start/end in ms, start = null bei To-do ohne Fälligkeit. */
    class Item(val kind: String, val entity: String, val uid: String, val title: String, val description: String,
               val start: Long?, val end: Long?, val allDay: Boolean, val color: Int = 0, val status: String = "",
               val location: String = "") {
        var ws = Long.MIN_VALUE; var we = Long.MAX_VALUE; var always = false; var overdue = false; var shownDesc = description
    }

    private fun window(it: Item, c: Cfg): Item {
        val t = tag(it.description)
        val before = t.before ?: c.before(it.entity)
        val after = t.after ?: c.after(it.entity)
        val anchor = if (c.untilStart(it.entity) && it.kind == "event") it.start!! else it.end!!
        it.ws = if (before.isInfinite()) Long.MIN_VALUE else it.start!! - (before * MIN).toLong()
        it.we = anchor + (after * MIN).toLong()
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
                if (t.always || c.withoutDue(it.entity)) out += it
                continue
            }
            window(it, c)
            it.overdue = now >= it.end!!
            if (it.always || (now >= it.ws && now < it.we) || (c.keepOverdue(it.entity) && it.overdue)) out += it
        }
        // ab 3.4.4b5: To-dos ohne Datum zählen als „jetzt“ (stehen im Heute-Block statt als zweites „Heute“ am Ende)
        out.sortWith(compareBy<Item>({ if (it.overdue) 0 else 1 }, { it.start ?: now }))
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
        // 8 jetzt, 9 Erledigt, 10 Schließen (ab 3.4.4b1: Darstellungen und Details beim Antippen)
        "en" to listOf("Today", "Tomorrow", "Yesterday", "All day", "until", "Overdue", "Due", "Nothing coming up", "now", "Done", "Close"),
        "de" to listOf("Heute", "Morgen", "Gestern", "Ganztägig", "bis", "Überfällig", "Fällig", "Nichts anstehend", "jetzt", "Erledigt", "Schließen"),
        "fr" to listOf("Aujourd'hui", "Demain", "Hier", "Toute la journée", "jusqu'à", "En retard", "Échéance", "Rien à venir", "maintenant", "Terminé", "Fermer"),
        "nl" to listOf("Vandaag", "Morgen", "Gisteren", "Hele dag", "tot", "Achterstallig", "Vervalt", "Niets gepland", "nu", "Klaar", "Sluiten"),
        "es" to listOf("Hoy", "Mañana", "Ayer", "Todo el día", "hasta", "Atrasado", "Vence", "Nada próximo", "ahora", "Hecho", "Cerrar"),
        "it" to listOf("Oggi", "Domani", "Ieri", "Tutto il giorno", "fino alle", "In ritardo", "Scadenza", "Niente in programma", "ora", "Fatto", "Chiudi"),
        "pl" to listOf("Dziś", "Jutro", "Wczoraj", "Cały dzień", "do", "Zaległe", "Termin", "Nic zaplanowanego", "teraz", "Zrobione", "Zamknij"),
        "sk" to listOf("Dnes", "Zajtra", "Včera", "Celý deň", "do", "Po termíne", "Termín", "Nič naplánované", "teraz", "Hotovo", "Zavrieť"),
    )
    fun t(i: Int) = (TEXT[I18n.locale.language] ?: TEXT.getValue("en"))[i]

    fun dayStart(ms: Long, zone: ZoneId) =
        java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    fun dayLabel(ms: Long, zone: ZoneId): String {
        val d = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return when (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(zone), d)) {
            0L -> t(0); 1L -> t(1); -1L -> t(2)
            else -> HaTime.format(ms, "EEEdM", zone)
        }
    }

    /** Kurz für schmale Spalten: Heute/Morgen/Gestern, sonst Wochentag. */
    fun shortDay(ms: Long, zone: ZoneId): String {
        val d = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return when (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(zone), d)) {
            0L -> t(0); 1L -> t(1); -1L -> t(2)
            // ab 3.4.4b5: ab 7 Tagen Abstand (oder weiter zurück als gestern) Datum statt Wochentag – „Fr“ las sich als diese Woche
            in 2L..6L -> HaTime.format(ms, "EEE", zone)
            else -> HaTime.format(ms, "dMMM", zone)
        }
    }

    /** Tagesüberschrift der Liste: Heute/Morgen, sonst Wochentag und Datum. */
    fun dayHeading(day: Long, zone: ZoneId): String {
        val d = java.time.Instant.ofEpochMilli(day).atZone(zone).toLocalDate()
        return when (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(zone), d)) {
            0L -> t(0); 1L -> t(1)
            else -> HaTime.format(day, "EEEEdMMMM", zone)
        }
    }

    /** Vollständige Zeitangabe für die Details (ohne „bis“ beim laufenden Termin). */
    fun fullTime(it: Item, zone: ZoneId): String {
        val s = it.start ?: return ""
        val e = it.end!!
        if (it.kind == "todo") return (if (it.overdue) t(5) else t(6)) + " · " + dayLabel(s, zone) + if (it.allDay) "" else ", " + HaTime.time(s, zone)
        if (it.allDay) { val last = e - DAY; return if (last > s) dayLabel(s, zone) + " – " + dayLabel(last, zone) else dayLabel(s, zone) + " · " + t(3) }
        return dayLabel(s, zone) + ", " + HaTime.time(s, zone) + " – " + HaTime.time(e, zone)
    }

    fun secondary(it: Item, now: Long, zone: ZoneId): String {
        val s = it.start ?: return ""
        if (it.kind == "todo") return (if (it.overdue) t(5) else t(6)) + " · " + dayLabel(s, zone) + if (it.allDay) "" else ", " + HaTime.time(s, zone)
        val e = it.end!!
        if (it.allDay) { val last = e - DAY; return if (last > s) dayLabel(s, zone) + " – " + dayLabel(last, zone) else dayLabel(s, zone) + " · " + t(3) }
        if (now in s until e) return t(4) + " " + HaTime.time(e, zone)
        return dayLabel(s, zone) + ", " + HaTime.time(s, zone) + " – " + HaTime.time(e, zone)
    }

    // --- Daten ---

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
        val before = c.before(ent)
        val end = today + (c.daysAhead(ent) + 1) * DAY + (if (before.isInfinite()) 0L else (before * MIN).toLong())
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
                if (o.isNull("description")) "" else o.optString("description"), st.first, en, st.second, col,
                location = if (o.isNull("location")) "" else o.optString("location"))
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
}
