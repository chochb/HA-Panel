package io.github.chochb.hapanel

import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * m3-departures-card (src/m3-departures-card.ts, PR j0sp0r/m3-cards#106): ÖPNV-Abfahrten aus jeder Integration.
 * Adapter wie src/shared/transit.ts: Presets berlin_transport, db_infoscreen, wiener_linien, hvv, hafas, rmv (an Attributen
 * erkannt), eine Entität je Abfahrt (Zustand = Zeit/Minuten), `fields` mit Punktpfaden. Hero (Polster 13, Radius 20, Akzent 9 %,
 * Symbol 56/20) = nächste erreichbare Abfahrt mit „jetzt losgehen“; Zeilen min 56/18, Linien-Pille 28/8 in Linienfarbe,
 * Ziel 15/600, Meta 12 (Gleis-Chip, Verspätung, Hinweis), rechts Minuten 20/700 + Uhrzeit 12. Layouts list | grouped | row.
 */
object M3DeparturesCard : CardType {
    override val types = setOf("custom:m3-departures-card")
    override val specs = mapOf("custom:m3-departures-card" to """{"keys": ["card_background", "card_version", "corners", "detail_mode", "detail_options", "entities", "entity", "exclude_destinations", "fields", "glass_background", "hero_time_format", "hide_unreachable", "icon", "layout", "line", "line_color", "line_type", "lines", "max", "name", "now_threshold", "radius", "secondary_text_color", "show_arrival_options", "show_delay", "show_header", "show_hero", "show_notes", "show_platform", "source", "text_color", "time_format", "types", "walking_time"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val GRACE_MS = 30_000L
    val TYPE_COLORS = mapOf("bus" to 0xFFA5027D, "tram" to 0xFFD7262D, "subway" to 0xFF2A6EBB, "suburban" to 0xFF2E8B3D,
        "regional" to 0xFFC8102E, "train" to 0xFF5F6368, "ferry" to 0xFF0089B8, "taxi" to 0xFFE0A800, "other" to 0xFF6B6F73).mapValues { it.value.toInt() }
    val TYPE_ICONS = mapOf("bus" to "mdi:bus", "tram" to "mdi:tram", "subway" to "mdi:subway-variant", "suburban" to "mdi:train-variant",
        "regional" to "mdi:train", "train" to "mdi:train", "ferry" to "mdi:ferry", "taxi" to "mdi:taxi", "other" to "mdi:bus-clock")

    // ---- Adapter (shared/transit.ts) ----------------------------------------------------------------------------------

    class Departure(val key: String, val entity: String, val line: String, val type: String, val destination: String,
                    val expected: Long, val planned: Long?, val delay: Int?, val platform: String?, val plannedPlatform: String?,
                    val cancelled: Boolean, val color: Int?, val textColor: Int?, val notes: List<String>, val walk: Int?, val stop: String?,
                    val arrivals: List<Pair<String, Long?>> = emptyList())

    private class Preset(val list: String, val keys: Map<String, List<String>>, val delayS: Boolean, val signature: List<String>)

    private val PRESETS = linkedMapOf(
        "berlin_transport" to Preset("departures", mapOf("line" to listOf("line_name"), "destination" to listOf("direction"), "time" to listOf("timestamp"),
            "type" to listOf("line_type"), "notes" to listOf("warnings")), true, listOf("line_name", "line_type", "timestamp")),
        "db_infoscreen" to Preset("next_departures", mapOf("line" to listOf("train"), "time" to listOf("departure_timestamp", "departure_current"),
            "planned_time" to listOf("scheduled_timestamp", "scheduledDeparture"), "delay" to listOf("delayDeparture"), "planned_platform" to listOf("scheduledPlatform"),
            "cancelled" to listOf("isCancelled"), "notes" to listOf("messages.delay", "messages.qos")), false, listOf("train", "scheduledDeparture")),
        "wiener_linien" to Preset("departures", mapOf("destination" to listOf("towards"), "time" to listOf("time_real", "time_planned"),
            "planned_time" to listOf("time_planned")), false, listOf("towards", "time_planned")),
        "hvv" to Preset("next", mapOf("time" to listOf("departure")), true, listOf("line", "departure", "direction", "origin")),
        "hafas" to Preset("connections", mapOf("line" to listOf("products"), "planned_time" to listOf("departure"), "time" to emptyList(),
            "cancelled" to listOf("canceled"), "notes" to listOf("remarks")), false, listOf("products", "departure", "transfers")),
        "rmv" to Preset("next_departures", mapOf("time" to listOf("departure_time"), "type" to listOf("product")), false, listOf("product", "departure_time", "minutes")))

    private val GENERIC = mapOf(
        "line" to listOf("line", "line_name", "route", "route_short_name", "train", "name", "product_name", "products"),
        "destination" to listOf("destination", "direction", "towards", "headsign", "to", "final_stop"),
        "time" to listOf("expected", "expected_departure", "departure_timestamp", "real_time", "time_real", "timestamp", "departure", "departure_time",
            "departure_time_actual", "expected_at", "datetime", "time"),
        "planned_time" to listOf("planned", "planned_departure", "scheduled", "scheduled_departure", "scheduledDeparture", "time_planned", "departure_time_planned", "aimed_departure"),
        "delay" to listOf("delay", "delay_minutes", "departure_delay", "delayDeparture"),
        "platform" to listOf("platform", "track", "departure_platform_actual", "stop_position"),
        "planned_platform" to listOf("planned_platform", "scheduled_platform", "departure_platform_planned"),
        "cancelled" to listOf("cancelled", "canceled", "is_cancelled", "isCancelled"),
        "type" to listOf("type", "line_type", "mode", "product", "vehicle_type", "route_type_name"),
        "color" to listOf("color", "line_color", "route_color", "background_color"),
        "text_color" to listOf("text_color", "route_text_color", "foreground_color"),
        "notes" to listOf("notes", "warnings", "remarks", "messages", "info"),
        "walking_time" to listOf("walking_time"),
        "arrival_options" to listOf("arrival_options"), "arrival_station" to listOf("station"), "arrival_time" to listOf("arrival_time"),
        "stop" to listOf("stop", "stop_name", "other_stop_name", "station", "origin"))
    private val LIST_KEYS = listOf("departures", "next_departures", "next", "connections", "journeys", "trips")

    private fun readPath(o: Any?, path: String): Any? {
        var cur = o
        for (part in path.split('.')) cur = when (cur) { is JSONObject -> if (cur.isNull(part)) null else cur.opt(part); is JSONArray -> part.toIntOrNull()?.let { cur.opt(it) }; else -> return null }
        return cur
    }
    private fun strList(v: Any?): List<String> = when (v) { is String -> listOf(v); is JSONArray -> (0 until v.length()).map { v.optString(it) }; else -> emptyList() }

    fun parseTime(v: Any?, now: Long): Long? {
        when (v) {
            is Number -> { val d = v.toDouble(); return if (d > 1e12) d.toLong() else if (d > 1e9) (d * 1000).toLong() else null }
            !is String -> return null
        }
        val s = (v as String).trim()
        Regex("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$").find(s)?.let { m ->
            val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, m.groupValues[1].toInt()); set(Calendar.MINUTE, m.groupValues[2].toInt())
                set(Calendar.SECOND, m.groupValues[3].toIntOrNull() ?: 0); set(Calendar.MILLISECOND, 0) }
            if (c.timeInMillis < now - 6 * 3_600_000L) c.add(Calendar.DAY_OF_MONTH, 1) else if (c.timeInMillis > now + 18 * 3_600_000L) c.add(Calendar.DAY_OF_MONTH, -1)
            return c.timeInMillis }
        if (Regex("^\\d{9,13}$").matches(s)) return parseTime(s.toDouble(), now)
        val iso = if (Regex("^\\d{4}-\\d{2}-\\d{2} \\d").containsMatchIn(s)) s.replaceFirst(' ', 'T') else s
        return try { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) {
            try { java.time.LocalDateTime.parse(iso).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e2: Exception) { null } }
    }

    fun parseDelay(v: Any?, seconds: Boolean): Int? {
        if (v is Number) { val d = v.toDouble(); return (if (seconds) d / 60 else d).roundToInt() }
        if (v !is String) return null
        val s = v.trim()
        Regex("^(-)?(?:(\\d+) days?, )?(\\d+):(\\d{2}):(\\d{2})$").find(s)?.let { m ->
            val mins = (m.groupValues[2].toIntOrNull() ?: 0) * 1440 + m.groupValues[3].toInt() * 60 + m.groupValues[4].toInt() + m.groupValues[5].toInt() / 60.0
            return (if (m.groupValues[1].isNotEmpty()) -mins else mins).roundToInt() }
        return s.removePrefix("+").toDoubleOrNull()?.let { parseDelay(it, seconds) }
    }

    private fun asText(v: Any?): String? = when (v) {
        null -> null
        is String -> v.trim().takeIf { it.isNotEmpty() && it != "null" }
        is Number -> if (v.toDouble() == floor(v.toDouble())) v.toLong().toString() else v.toString()
        is JSONArray -> (0 until v.length()).mapNotNull { asText(v.opt(it)) }.joinToString(", ").takeIf { it.isNotEmpty() }
        is JSONObject -> asText(listOf("name", "text", "summary", "title", "head").firstNotNullOfOrNull { k -> v.opt(k)?.takeIf { it != JSONObject.NULL } })
        else -> null
    }
    private fun asBool(v: Any?) = when (v) { is Boolean -> v; is Number -> v.toDouble() != 0.0; is String -> v.lowercase() in setOf("true", "yes", "1", "cancelled", "canceled"); else -> false }
    private fun asNotes(v: Any?): List<String> = when (v) {
        null, false -> emptyList()
        is JSONArray -> (0 until v.length()).mapNotNull { asText(v.opt(it)) }.distinct()
        else -> listOfNotNull(asText(v))
    }

    private val TYPE_WORDS = listOf(
        Regex("^(u|ubahn|u-bahn|subway|metro|underground|tube|ptmetro)$") to "subway",
        Regex("^(s|sbahn|s-bahn|suburban|ptrains|commuter|rer|light_rail)$") to "suburban",
        Regex("^(tram|str|strab|streetcar|tramway|pttram|ptwlb|lightrail)$") to "tram",
        Regex("^(re|rb|regional|regionalexp|regionalexpress|region)$") to "regional",
        Regex("^(ice|ic|ec|ece|train|rail|national|nationalexpress|express|long_distance|ptrain|pttrainr)$") to "train",
        Regex("^(ferry|ship|boat|f|faehre|fähre)$") to "ferry",
        Regex("^(taxi|ast|ruftaxi|on_demand)$") to "taxi",
        Regex("^(bus|b|busse|ptbus|ptbuscity|ptbusnight|ptbusregion|coach|trolleybus|express_bus|metrobus|nachtbus)$") to "bus")

    fun transitType(raw: Any?, line: String): String {
        asText(raw)?.lowercase()?.replace(Regex("[\\s_]+"), "")?.let { w ->
            TYPE_WORDS.firstOrNull { it.first.matches(w) }?.let { return it.second }
            if (w.contains("bus")) return "bus"; if (w.contains("tram")) return "tram" }
        val l = line.trim()
        return when {
            Regex("^U\\s?\\d", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "subway"
            Regex("^S\\s?\\d", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "suburban"
            Regex("^(RE|RB|IRE|MEX)\\s?\\d", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "regional"
            Regex("^(ICE|IC|EC|ECE|TGV|RJX?|NJ|EN|FLX)\\b", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "train"
            Regex("^(STR|Tram|M\\d{1,2}$)", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "tram"
            Regex("^(Bus|X\\d|N\\d|\\d{2,3}$)", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "bus"
            Regex("^F\\s?\\d", RegexOption.IGNORE_CASE).containsMatchIn(l) -> "ferry"
            else -> "other"
        }
    }

    private fun detect(item: JSONObject): String? =
        PRESETS.entries.filter { (_, p) -> p.signature.all { item.has(it) } }.maxByOrNull { it.value.signature.size }?.key

    /** line/lineColor/lineType: Ersatzwerte für Sensoren ohne Linie (IDFM), m3-cards 2.18 (#127); je Halt vor Karte. */
    class Source(val source: String, val fields: JSONObject?, val walk: Int?, val line: String? = null, val lineColor: Int? = null, val lineType: String? = null)

    private fun keysFor(field: String, preset: String?, fields: JSONObject?): List<String> {
        val own = strList(fields?.opt(field))
        val pk = preset?.let { PRESETS[it]?.keys?.get(field) }
        if (pk != null && pk.isEmpty() && own.isEmpty()) return emptyList()
        return own + (pk ?: emptyList()) + (GENERIC[field] ?: emptyList())
    }

    private fun read(item: JSONObject, entity: String, i: Int, now: Long, preset: String?, src: Source, state: String? = null, unit: String? = null): Departure? {
        fun get(f: String): Any? { for (k in keysFor(f, preset, src.fields)) { val v = readPath(item, k); if (v != null && v != "" && v != JSONObject.NULL) return v }; return null }
        val secs = src.fields?.optString("delay_unit")?.takeIf { it.isNotEmpty() }?.let { it == "s" } ?: (preset?.let { PRESETS[it]?.delayS } ?: false)
        val line = asText(get("line")) ?: src.line ?: ""
        val dest = asText(get("destination")) ?: ""
        var expected = parseTime(get("time"), now)
        var planned = parseTime(get("planned_time"), now)
        var delay = parseDelay(get("delay"), secs)
        if (expected == null && planned == null && state != null) {
            val mins = state.toDoubleOrNull()
            expected = if (mins != null && (unit == null || unit == "min") && mins < 1440) now + (mins * 60_000).toLong() else parseTime(state, now)
        }
        if (expected == null && planned == null) {
            listOf("countdown", "minutes", "departure_in", "next_up_in").firstNotNullOfOrNull { (item.opt(it) as? Number)?.toDouble() ?: item.optString(it).toDoubleOrNull() }
                ?.let { expected = now + (it * 60_000).toLong() }
        }
        if (expected != null && planned != null && delay == null) delay = ((expected!! - planned!!) / 60_000.0).roundToInt()
        else if (expected == null && planned != null) expected = planned!! + (delay ?: 0) * 60_000L
        else if (expected != null && planned == null && delay != null) planned = expected!! - delay!! * 60_000L
        val exp = expected ?: return null
        if (line.isEmpty() && dest.isEmpty()) return null
        val walkRaw = asText(get("walking_time"))?.toDoubleOrNull()
        return Departure("$entity|$line|$dest|${planned ?: exp}|$i", entity, line, transitType(get("type") ?: src.lineType, line), dest, exp, planned, delay,
            asText(get("platform")), asText(get("planned_platform")), asBool(get("cancelled")), M3.color(asText(get("color"))) ?: src.lineColor, M3.color(asText(get("text_color"))),
            asNotes(get("notes")), src.walk ?: walkRaw?.takeIf { it > 0 }?.roundToInt(), asText(get("stop")), readArrivals(get("arrival_options"), exp, preset, src))
    }

    /** readArrivals (shared/transit.ts, m3-cards 2.18): Ankunftshalte mit Zeit; reine Uhrzeiten liegen nach der Abfahrt (auch über Mitternacht). */
    private fun readArrivals(options: Any?, expected: Long, preset: String?, src: Source): List<Pair<String, Long?>> {
        val arr = options as? JSONArray ?: return emptyList()
        val out = ArrayList<Pair<String, Long?>>()
        for (i in 0 until arr.length()) {
            val o = arr.opt(i) as? JSONObject ?: continue
            fun get(f: String): Any? { for (k in keysFor(f, preset, src.fields)) { val v = readPath(o, k); if (v != null && v != "" && v != JSONObject.NULL) return v }; return null }
            val station = asText(get("arrival_station")) ?: continue
            val raw = get("arrival_time")
            var at = parseTime(raw, expected)
            val clockOnly = (raw as? String)?.trim()?.let { Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$").matches(it) } == true
            if (clockOnly) {
                val parts = (raw as String).trim().split(":").map { it.toInt() }
                if (parts[0] > 23 || parts[1] > 59 || (parts.getOrNull(2) ?: 0) > 59) at = null
                else if (at != null && at < expected) at += 86_400_000L
            }
            val a = station to at
            if (a !in out) out += a
        }
        return out
    }

    fun readEntity(id: String, st: EntityState?, src: Source, now: Long): List<Departure> {
        if (st == null || st.state == "unavailable") return emptyList()
        val attrs = st.attrs
        if (src.source != "entity") {
            val preset = PRESETS[src.source]
            val listKey = src.fields?.optString("list")?.takeIf { it.isNotEmpty() } ?: preset?.list
            for (key in if (listKey != null) listOf(listKey) else LIST_KEYS) {
                val arr = readPath(attrs, key) as? JSONArray ?: continue
                var items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                val name = if (preset != null) src.source else items.firstOrNull()?.let { detect(it) }
                if (name == "rmv" && attrs.has("line") && attrs.has("departure_time"))
                    items = listOf(JSONObject().put("line", attrs.opt("line")).put("direction", attrs.opt("direction")).put("departure_time", attrs.opt("departure_time"))
                        .put("product", attrs.opt("product")).put("minutes", attrs.opt("minutes"))) + items
                return items.mapIndexedNotNull { i, it -> read(it, id, i, now, name, src) }
            }
        }
        return listOfNotNull(read(attrs, id, 0, now, null, src, st.state, attrs.optString("unit_of_measurement").takeIf { it.isNotEmpty() }))
    }

    fun upcoming(list: List<Departure>, now: Long, lines: List<String>, types: List<String>, exclude: List<String>): List<Departure> {
        val ls = lines.map { it.lowercase() }; val ex = exclude.map { it.lowercase() }; val seen = HashSet<String>()
        return list.filter { it.expected >= now - GRACE_MS }
            .filter { ls.isEmpty() || it.line.lowercase() in ls }
            .filter { types.isEmpty() || it.type in types }
            .filter { d -> ex.none { d.destination.lowercase().contains(it) } }
            .let { l -> // gleiche Abfahrt zweier Sensoren: einmal, Ankunftshalte zusammengeführt
                val m = LinkedHashMap<String, Departure>()
                for (d in l) { val id = "${d.line}|${d.destination}|${d.planned ?: d.expected}"; val prev = m[id]
                    if (prev == null) m[id] = d
                    else if (d.arrivals.isNotEmpty()) m[id] = Departure(prev.key, prev.entity, prev.line, prev.type, prev.destination, prev.expected, prev.planned, prev.delay,
                        prev.platform, prev.plannedPlatform, prev.cancelled, prev.color, prev.textColor, prev.notes, prev.walk, prev.stop, prev.arrivals + d.arrivals.filter { it !in prev.arrivals }) }
                m.values.toList() }
            .sortedBy { it.expected }
    }
    fun minutesUntil(d: Departure, now: Long) = maxOf(0L, (d.expected - now) / 60_000L).toInt()
    fun reachable(d: Departure, now: Long) = d.walk == null || d.expected - now >= d.walk * 60_000L

    // ---- Karte ----------------------------------------------------------------------------------------------------------

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        val layout = card.optString("layout").takeIf { it in setOf("grouped", "row") } ?: "list"
        val fmt = card.optString("time_format").takeIf { it in setOf("countdown", "clock") } ?: "both"
        val max = card.optInt("max", 6).coerceAtLeast(1)
        val nowTh = card.optInt("now_threshold", 0)
        val showHero = layout != "row" && M3.bool(card, "show_hero", true)
        val showHeader = layout != "row" && (card.opt("show_header") as? Boolean ?: !M3.bool(card, "show_hero", true))
        // Uhrzeit folgt der 12/24-h-Einstellung des Profils (Upstream 2.16: hass.locale.time_format)
        val clock = SimpleDateFormat(if (M3.use12h(JSONObject(), ctx)) "hh:mm a" else "HH:mm", I18n.locale)
        val heroFmt = card.optString("hero_time_format").takeIf { it in setOf("clock", "both") } ?: "countdown"
        fun list(k: String) = strList(card.opt(k))
        val stops: List<JSONObject> = (listOfNotNull(M3.str(card, "entity")?.let { JSONObject().put("entity", it) }) +
            (card.optJSONArray("entities")?.let { a -> (0 until a.length()).map { val o = a.opt(it); if (o is JSONObject) o else JSONObject().put("entity", o.toString()) } } ?: emptyList()))
            .filter { it.optString("entity").isNotEmpty() }
        fun srcOf(s: JSONObject) = Source(M3.str(s, "source") ?: M3.str(card, "source") ?: "auto", s.optJSONObject("fields") ?: card.optJSONObject("fields"),
            (s.opt("walking_time") ?: card.opt("walking_time"))?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() }?.takeIf { it > 0 },
            M3.str(s, "line") ?: M3.str(card, "line"), M3.color(s.opt("line_color") ?: card.opt("line_color")), M3.str(s, "line_type") ?: M3.str(card, "line_type"))
        fun friendly(id: String) = p.state(id)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() }
        fun stopName(d: Departure, cardName: Boolean = true): String = (if (cardName) M3.str(card, "name") else null)
            ?: stops.firstOrNull { it.optString("entity") == d.entity }?.let { M3.str(it, "name") } ?: d.stop ?: friendly(d.entity) ?: M3.t(ctx, "departures_default_name")
        fun lineColor(d: Departure) = d.color ?: TYPE_COLORS[d.type] ?: TYPE_COLORS.getValue("other")
        fun whenText(d: Departure, now: Long) = minutesUntil(d, now).let { if (it <= nowTh) M3.t(ctx, "departures_now") else M3.t(ctx, "departures_min", "n" to it) }
        val header = M3Header(ctx)

        fun pill(d: Departure): View { val bg = lineColor(d)
            return M3.text(ctx, 14f, 700, d.textColor ?: M3.on(bg)).apply { text = d.line.ifEmpty { "?" }; gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                minWidth = ctx.dpi(44); maxWidth = ctx.dpi(96); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0); background = M3.rounded(bg, 8f, ctx) } }

        // show_arrival_options (m3-cards 2.18): „Ankunftshaltestellen“ und je Halt Name | Uhrzeit, 12 px
        fun arrivals(d: Departure): View? {
            if (!M3.bool(card, "show_arrival_options", false) || d.arrivals.isEmpty()) return null
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(M3.text(ctx, 12f, 400, sec).apply { text = M3.t(ctx, "departures_arrival_options"); alpha = 0.7f })
                for ((st, at) in d.arrivals) addView(LinearLayout(ctx).apply {
                    addView(M3.text(ctx, 12f, 400).apply { text = st }, LinearLayout.LayoutParams(0, -2, 1f))
                    at?.let { addView(M3.text(ctx, 12f, 400).apply { text = clock.format(Date(it)); fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) } },
                    M3.lp().apply { topMargin = ctx.dpi(2) })
            }
        }

        fun row(d: Departure, then: List<Departure>?, now: Long, plain: Boolean): View {
            val late = (d.delay ?: 0) > 0; val unreachable = !reachable(d, now)
            val showDelay = M3.bool(card, "show_delay", true) && d.delay != null && !d.cancelled
            val lateC = M3.fill(M3.HEAT, 4.5); val okC = M3.fill(M3.OK, 4.5)
            val meta = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            fun span(t: String, color: Int = sec, alpha: Float = 0.65f, shrink: Boolean = false, icon: String? = null) {
                val tv = M3.text(ctx, 12f, 400, color).apply { text = t; this.alpha = if (color == sec) alpha else 1f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
                val wrap: View = if (icon == null) tv else LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    addView(IconView(ctx, 14, false).apply { set(icon, color, false) }, LinearLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14)).apply { marginEnd = ctx.dpi(3) })
                    addView(tv, LinearLayout.LayoutParams(if (shrink) 0 else -2, -2, if (shrink) 1f else 0f)) }
                meta.addView(wrap, LinearLayout.LayoutParams(-2, -2, 0f).apply { if (meta.childCount > 0) marginStart = ctx.dpi(6); if (shrink) { width = 0; weight = 1f } })
            }
            if (d.cancelled) span(M3.t(ctx, "departures_cancelled"), lateC, icon = "mdi:cancel")
            if (M3.bool(card, "show_platform", true) && d.platform != null) {
                val changed = d.plannedPlatform != null && d.plannedPlatform != d.platform
                val c = if (changed) lateC else sec
                meta.addView(M3.text(ctx, 11f, 400, c).apply { text = M3.t(ctx, "departures_platform", "p" to if (changed) "${d.plannedPlatform} → ${d.platform}" else d.platform)
                    gravity = Gravity.CENTER; setPadding(ctx.dpi(6), 0, ctx.dpi(6), 0); if (!changed) alpha = 0.8f
                    background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(6f); setStroke(ctx.dpi(1), M3.tint(c, 45f)) } },
                    LinearLayout.LayoutParams(-2, ctx.dpi(18)).apply { if (meta.childCount > 0) marginStart = ctx.dpi(6) })
            }
            when {
                !then.isNullOrEmpty() -> span(M3.t(ctx, "departures_then", "list" to then.take(3).joinToString(" · ") { minutesUntil(it, now).toString() }))
                unreachable && !d.cancelled -> span(M3.t(ctx, "departures_unreachable"))
                showDelay -> if (late) span("+${d.delay} · " + M3.t(ctx, "departures_planned", "t" to clock.format(Date(d.planned ?: d.expected))), lateC)
                    else span(M3.t(ctx, "departures_on_time"), okC)
            }
            if (M3.bool(card, "show_notes", true) && d.notes.isNotEmpty() && then.isNullOrEmpty()) span(d.notes[0], shrink = true, icon = "mdi:alert-circle-outline")
            if (stops.size > 1) span(stopName(d, false), shrink = true)
            val primary = if (fmt == "clock") clock.format(Date(d.expected)) else whenText(d, now)
            val lateSecondary = !then.isNullOrEmpty() && showDelay && late
            val secondary = if (fmt == "both") (if (lateSecondary) "+${d.delay}" else clock.format(Date(d.expected))) else null
            val arr = arrivals(d)
            val line = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(56); setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(14), ctx.dpi(8))
                // Original: Kartenfarbe 55 % (glassBackground) = auf der Karte unsichtbar → keine Fläche
                if (unreachable) alpha = 0.5f
                addView(pill(d), LinearLayout.LayoutParams(-2, ctx.dpi(28)))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 15f, 600).apply { text = d.destination; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                        if (d.cancelled) { paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; alpha = 0.6f } }, M3.lp())
                    if (meta.childCount > 0) addView(meta, M3.lp().apply { topMargin = ctx.dpi(2) }) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    addView(M3.text(ctx, 20f, 700, if (showDelay && late) lateC else C.TEXT).apply { text = primary; gravity = Gravity.END
                        if (d.cancelled) { paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; alpha = 0.6f } })
                    secondary?.let { addView(M3.text(ctx, 12f, 400, if (lateSecondary) lateC else sec).apply { text = it; gravity = Gravity.END; if (!lateSecondary) alpha = 0.65f }) } },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
                if (arr == null) setOnClickListener { M3DetailSheet.open(p, card, d.entity) } }
            if (arr == null) return line
            // Zeile mit Ankunftshalten: Halte über die volle Breite darunter (.row.with-arrivals, Zeilenabstand 6)
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; if (!reachable(d, now)) alpha = 0.5f
                line.alpha = 1f; line.setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(14), 0); addView(line, M3.lp())
                addView(arr, M3.lp().apply { setMargins(ctx.dpi(12), ctx.dpi(6), ctx.dpi(14), ctx.dpi(8)) })
                setOnClickListener { M3DetailSheet.open(p, card, d.entity) } }
        }

        fun hero(d: Departure, now: Long): View {
            val mins = minutesUntil(d, now)
            val big = when { d.cancelled -> M3.t(ctx, "departures_cancelled"); heroFmt == "clock" -> clock.format(Date(d.expected)); mins <= nowTh -> M3.t(ctx, "departures_now"); else -> M3.t(ctx, "departures_in", "n" to mins) }
            val sub = listOfNotNull("${d.line} → ${d.destination}", if (M3.bool(card, "show_delay", true) && (d.delay ?: 0) > 0 && !d.cancelled) "+${d.delay}" else null,
                if (M3.bool(card, "show_platform", true) && d.platform != null) M3.t(ctx, "departures_platform", "p" to d.platform) else null).joinToString(" · ")
            val leave = d.walk?.takeIf { !d.cancelled }?.let { w -> val slack = ((d.expected - now) / 60_000L).toInt() - w
                val walk = M3.t(ctx, "departures_walk", "n" to w)
                if (slack <= 1) "${M3.t(ctx, "departures_leave_now")} · $walk" else "${M3.t(ctx, "departures_leave_in", "n" to slack)} · $walk" }
            val accent = M3.HOME; val bg = M3.tint(accent, 9f); val col = lineColor(d); val well = M3.tint(col, 22f)
            return LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(13), ctx.dpi(13), ctx.dpi(13), ctx.dpi(13)); background = M3.rounded(bg, 20f, ctx)
                addView(FrameLayout(ctx).apply { background = M3.rounded(well, 20f, ctx)
                    addView(IconView(ctx, 28, false).apply { set(M3.str(card, "icon") ?: TYPE_ICONS[d.type] ?: "mdi:bus-clock", M3.ink(col, well, 3.0), false) },
                        FrameLayout.LayoutParams(ctx.dpi(28), ctx.dpi(28), Gravity.CENTER)) }, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 12f, 400, sec).apply { text = "${stopName(d)} · ${M3.t(ctx, "departures_next")}"; alpha = 0.7f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(M3.text(ctx, 23f, 700, if (d.cancelled) M3.ink(M3.HEAT, bg, 4.5) else M3.ink(accent, bg, 4.5)).apply { includeFontPadding = false
                        // hero_time_format both: „in 4 min · 12:54“, Uhrzeit 0,8 em, 500, Sekundärfarbe
                        text = if (heroFmt == "both" && !d.cancelled) android.text.SpannableString("$big · ${clock.format(Date(d.expected))}").apply {
                            val st = big.length
                            setSpan(android.text.style.RelativeSizeSpan(0.8f), st, length, 0)
                            setSpan(android.text.style.ForegroundColorSpan((sec and 0x00FFFFFF) or (0xA6 shl 24)), st, length, 0)
                            setSpan(android.text.style.TypefaceSpan("sans-serif-medium"), st, length, 0) } else big })
                    addView(M3.text(ctx, 13f, 400).apply { text = sub; alpha = 0.85f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    leave?.let { t -> val goBg = M3.tint(M3.OK, 16f); val goInk = M3.ink(M3.OK, goBg, 4.5)
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(6), ctx.dpi(2), ctx.dpi(10), ctx.dpi(2)); background = M3.rounded(goBg, 15f, ctx)
                            addView(IconView(ctx, 16, false).apply { set("mdi:walk", goInk, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(4) })
                            addView(M3.text(ctx, 12f, 600, goInk).apply { text = t }) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) }) }
                    arrivals(d)?.let { addView(it, M3.lp().apply { topMargin = ctx.dpi(6) }) } },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                setOnClickListener { M3DetailSheet.open(p, card, d.entity) } }
        }

        var sig = ""
        fun render() {
            val now = System.currentTimeMillis()
            var all = upcoming(stops.flatMap { s -> readEntity(s.optString("entity"), p.state(s.optString("entity")), srcOf(s), now) }, now, list("lines"), list("types"), list("exclude_destinations"))
            if (M3.bool(card, "hide_unreachable", false)) all = all.filter { reachable(it, now) }
            val newSig = "${now / 60_000}|" + all.joinToString(";") { "${it.key}|${it.expected}|${it.delay}|${it.cancelled}|${it.platform}" } + stops.joinToString { p.state(it.optString("entity"))?.state ?: "-" }
            if (newSig == sig) return; sig = newSig
            f.removeAllViews()
            val states = stops.map { p.state(it.optString("entity")) }
            val message = when { stops.isEmpty() || states.all { it == null } -> M3.t(ctx, "departures_no_entity")
                states.all { it == null || it.state == "unavailable" } -> M3.t(ctx, "departures_unavailable"); all.isEmpty() -> M3.t(ctx, "departures_none"); else -> null }
            if (layout == "row") {
                f.setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
                val d = all.firstOrNull { !it.cancelled && reachable(it, now) } ?: all.firstOrNull()
                if (d == null) { f.add(M3.text(ctx, 13f, 400, sec).apply { text = message ?: M3.t(ctx, "departures_none"); alpha = 0.65f; setPadding(ctx.dpi(8), ctx.dpi(4), ctx.dpi(8), ctx.dpi(4)) }); return }
                f.add(row(d, all.filter { it.expected > d.expected && it.line == d.line && it.destination == d.destination }, now, true)); return
            }
            val heroDep = if (showHero) all.firstOrNull { !it.cancelled && reachable(it, now) } ?: all.firstOrNull() else null
            if (showHeader) { val first = all.firstOrNull(); val hc = first?.let { lineColor(it) } ?: M3.HOME
                header.bind(M3.str(card, "icon") ?: first?.let { TYPE_ICONS[it.type] } ?: "mdi:bus-clock", hc, 18f,
                    M3.str(card, "name") ?: if (stops.size == 1) M3.str(stops[0], "name") ?: friendly(stops[0].optString("entity")) ?: M3.t(ctx, "departures_default_name") else M3.t(ctx, "departures_default_name"),
                    message ?: first?.let { "${it.line} → ${it.destination}" } ?: "")
                header.setOnClickListener { stops.firstOrNull { p.state(it.optString("entity")) != null }?.let { M3DetailSheet.open(p, card, it.optString("entity")) } }
                f.add(header) }
            heroDep?.let { f.add(hero(it, now)) }
            if (message != null && (showHero || !showHeader)) f.add(M3.text(ctx, 13f, 400, sec).apply { text = message; alpha = 0.65f; setPadding(ctx.dpi(8), ctx.dpi(4), ctx.dpi(8), ctx.dpi(4)) })
            val rest = all.filter { it !== heroDep }
            if (rest.isEmpty()) return
            val rows: List<Pair<Departure, List<Departure>?>> = if (layout == "grouped") {
                val g = LinkedHashMap<String, MutableList<Departure>>(); for (d in rest) g.getOrPut("${d.line}|${d.destination}") { mutableListOf() }.add(d)
                g.values.take(max).map { it.first() to it.drop(1) } } else rest.take(max).map { it to null }
            f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                rows.forEachIndexed { i, (d, then) -> addView(row(d, then, now, false), M3.lp().apply { if (i > 0) topMargin = ctx.dpi(6) }) } })
        }

        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; render(); f.postDelayed(this, 10_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 10_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        for (s in stops) p.bind(s.optString("entity")) { render() }
        render()
        return f
    }
}
