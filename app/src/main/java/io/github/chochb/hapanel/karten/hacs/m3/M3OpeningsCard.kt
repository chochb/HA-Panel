package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** shared/state-since.ts: echter letzter Wechsel aus dem Verlauf (unavailable-Lücken zählen nicht) + Dauer-Text. */
object M3Held {
    private val MISSING = setOf("unavailable", "unknown", "", "null")
    class Change(val at: Long?, val older: Boolean)

    fun real(rows: JSONArray?, current: String, windowStart: Long): Change {
        var start: Long? = null
        if (rows != null) for (i in rows.length() - 1 downTo 0) {
            val r = rows.optJSONObject(i) ?: continue
            val s = if (r.isNull("s")) null else r.optString("s")
            if (s == null || s in MISSING) continue
            val at = ((if (r.has("lc")) r.optDouble("lc") else r.optDouble("lu", Double.NaN)) * 1000)
            if (s == current) { if (!at.isNaN()) start = at.toLong(); continue }
            return Change(start, false)
        }
        if (start == null) return Change(null, false)
        if (start <= windowStart + 60_000) return Change(null, true)
        return Change(start, false)
    }

    /** Verlauf für die Entitäten (ohne fehlende), Ergebnis auf dem Hauptthread. */
    fun fetch(p: Panel, view: View, states: Map<String, String>, days: Int, cb: (Map<String, Change>) -> Unit) {
        val wanted = states.filter { it.value !in MISSING }
        if (wanted.isEmpty()) { cb(emptyMap()); return }
        val ws = System.currentTimeMillis() - days * 86_400_000L
        val rid = p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(ws))
            .put("entity_ids", JSONArray(wanted.keys.toList())).put("minimal_response", true).put("no_attributes", true).put("significant_changes_only", false)) { ok, msg ->
            val res = if (ok) msg.optJSONObject("result") else null
            val out = wanted.mapValues { (id, s) -> real(res?.optJSONArray(id), s, ws) }
            view.post { cb(out) }
        } ?: -1
        if (rid < 0) cb(emptyMap())
    }

    fun heldFor(ctx: android.content.Context, since: Long, now: Long = System.currentTimeMillis()): String {
        val minutes = Math.max(0L, (now - since) / 60000); val h = minutes / 60
        return when { h == 0L -> M3.t(ctx, "checkin_m", "m" to minutes)
            h < 24 -> M3.t(ctx, "checkin_hm", "h" to h, "m" to minutes % 60)
            h < 48 -> if (h - 24 == 0L) M3.t(ctx, "checkin_1d") else M3.t(ctx, "checkin_1d_h", "h" to h - 24)
            else -> M3.t(ctx, "checkin_days", "d" to h / 24) }
    }

    /** formatClock: heute nur Uhrzeit, sonst „6. Dez., 14:05“. */
    fun clock(card: JSONObject, ctx: android.content.Context, t: Long, now: Long = System.currentTimeMillis()): String {
        val a = java.util.Calendar.getInstance().apply { timeInMillis = t }; val b = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val time = java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "hh:mm a" else "HH:mm", I18n.locale).format(java.util.Date(t))
        if (a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)) return time
        return "${java.text.SimpleDateFormat("d. MMM", I18n.locale).format(java.util.Date(t))}, $time"
    }
}

/**
 * m3-openings-card (src/m3-openings-card.ts): Fenster/Türen. Offen: Anzahl 34/700 + „offen“ im Kopf, offene als verbundene
 * Gruppe (Zeile 56, außen 18, innen 8, Lücke 4, Symbol 32/12, Fläche 10 %) mit „offen seit …“, längste zuerst, Warnung bei
 * Kälte (Pille Außentemperatur). Rest als Chips 30 (zu / nicht erreichbar, max_chips). Alles zu: eine Zeile + Pille.
 */
object M3OpeningsCard : CardType {
    override val types = setOf("custom:m3-openings-card")
    override val specs = mapOf("custom:m3-openings-card" to """{"keys": ["animation", "auto_discover", "card_background", "card_version", "cold_below", "color_closed", "color_open", "color_warn", "corners", "cover_open_above", "detail_mode", "detail_options", "entities", "exclude_area", "exclude_entities", "exclude_floor", "exclude_label", "glass_background", "haptics", "icon", "include_area", "include_covers", "include_floor", "include_label", "max_chips", "outdoor_temperature", "radius", "secondary_text_color", "show_chips_when_closed", "tap_action", "text_color", "title", "warn_after_minutes"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val ICONS = mapOf("window" to ("mdi:window-open-variant" to "mdi:window-closed-variant"), "door" to ("mdi:door-open" to "mdi:door-closed"),
        "garage_door" to ("mdi:garage-open-variant" to "mdi:garage-variant"), "opening" to ("mdi:square-rounded-outline" to "mdi:square-rounded"))
    /** Abdeckungen wie Fenster/Türen (m3-cards 2.18, shared/openings.ts): Klasse → Aussehen; andere Klassen (shutter, blind …) als Rollladen, ohne Klasse Fenster. */
    private val COVER_CLASS = mapOf("garage" to "garage_door", "gate" to "garage_door", "door" to "door", "window" to "window")

    /** open/closed/missing; Abdeckung mit Position offen über cover_open_above %, sonst nach Zustand (#137). */
    fun status(id: String, st: EntityState?, coverOpenAbove: Double): String {
        if (st != null && id.startsWith("cover.")) {
            val pos = st.attrs.opt("current_position").let { (it as? Number)?.toDouble() ?: (it as? String)?.toDoubleOrNull() }
            if (pos != null && !pos.isNaN()) return if (pos > coverOpenAbove) "open" else "closed"
            return when (st.state) { "closed" -> "closed"; "open", "opening", "closing" -> "open"; else -> "missing" }
        }
        return when (st?.state) { "on" -> "open"; "off" -> "closed"; else -> "missing" }
    }

    /** Wie openingIcon: Abdeckungsklassen garage/gate/door/window wie ihr Gegenstück, übrige (shutter, blind …) als Rollladen (#137). */
    fun icon(dc: String?, open: Boolean): String {
        var c = dc
        if (c != null && c !in ICONS) c = COVER_CLASS[c] ?: return if (open) "mdi:window-shutter-open" else "mdi:window-shutter"
        return (ICONS[c ?: ""] ?: ICONS["window"]!!).let { if (open) it.first else it.second }
    }

    class Row(val cfg: JSONObject, val id: String, val name: String, val status: String, val since: Long?, val older: Boolean, val dc: String?)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val colOpen = M3.color(card.opt("color_open")) ?: M3.LIGHT
        val colWarn = M3.color(card.opt("color_warn")) ?: M3.HEAT
        val colClosed = M3.color(card.opt("color_closed")) ?: M3.OK
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        val configured = card.optJSONArray("entities")?.let { a -> (0 until a.length()).mapNotNull { i ->
            when (val o = a.opt(i)) { is String -> JSONObject().put("entity", o); is JSONObject -> o.takeIf { M3.str(it, "entity") != null }; else -> null } } } ?: emptyList()
        val auto = M3.bool(card, "auto_discover", false)
        var discovered: List<String>? = null
        var history: Map<String, M3Held.Change> = emptyMap(); var historyKey = ""; var fetching = ""
        var chipsOpen = false

        fun entries(): List<JSONObject> {
            val d = discovered ?: return if (auto) emptyList() else configured
            val ov = configured.associateBy { it.optString("entity") }
            return d.map { ov[it] ?: JSONObject().put("entity", it) }
        }
        lateinit var render: () -> Unit
        fun fetchHistory() {
            val m = entries().mapNotNull { e -> val id = e.optString("entity"); p.state(id)?.let { id to it } }.filter { it.second.state != "unavailable" && it.second.state != "unknown" }
            val key = m.joinToString(",") { "${it.first}|${it.second.state}|${it.second.lc}" }
            if (key.isEmpty() || key == historyKey || key == fetching) return
            fetching = key
            M3Held.fetch(p, f, m.associate { it.first to it.second.state }, 14) { h -> if (fetching == key) { history = h; historyKey = key; fetching = ""; render() } }
        }
        fun rows(): List<Row> = entries().map { e ->
            val id = e.optString("entity"); val st = p.state(id)
            val status = status(id, st, card.optDouble("cover_open_above", 0.0))
            val lc = st?.let { (it.lc * 1000).toLong() }?.takeIf { it > 0 }
            val h = history[id]?.takeIf { historyKey.contains("$id|${st?.state}|${st?.lc}") }
            val (since, older) = when { h?.older == true -> null to true; h?.at != null && (lc == null || h.at <= lc) -> h.at to false; else -> lc to false }
            val dc = st?.attrs?.optString("device_class")?.takeIf { it.isNotEmpty() && it != "null" }
            Row(e, id, M3.str(e, "name") ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id, status, since, older,
                dc)
        }

        render = {
            f.removeAllViews()
            val now = System.currentTimeMillis()
            val rs = rows()
            val summary = when { rs.isEmpty() -> "empty"; rs.any { it.status == "open" } -> "open"; rs.any { it.status == "missing" } -> "incomplete"; else -> "clear" }
            val coll = java.text.Collator.getInstance(I18n.locale)
            val open = rs.filter { it.status == "open" }.sortedWith(compareBy<Row> { it.since ?: Long.MAX_VALUE }.thenComparator { a, b -> coll.compare(a.name, b.name) })
            val closed = rs.filter { it.status == "closed" }; val missing = rs.filter { it.status == "missing" }
            val tone = when (summary) { "open" -> colOpen; "clear" -> colClosed; else -> M3.OFF }
            val header = M3Header(ctx)
            val sub = when (summary) {
                "empty" -> M3.t(ctx, "openings_none")
                "clear" -> closed.filter { it.since != null }.maxByOrNull { it.since!! }?.let { M3.t(ctx, "openings_last_opened", "name" to it.name, "time" to M3Held.clock(card, ctx, it.since!!, now)) }
                    ?: M3.t(ctx, "openings_all_closed_sub", "n" to closed.size)
                else -> M3.t(ctx, "openings_closed_of", "closed" to closed.size, "total" to rs.size) + if (missing.isNotEmpty()) " · " + M3.t(ctx, "openings_missing_n", "n" to missing.size) else ""
            }
            val hIcon = M3.str(card, "icon") ?: when (summary) { "clear" -> "mdi:lock"; "open" -> icon(open.firstOrNull()?.dc, true); else -> "mdi:alert-circle-outline" }
            header.bind(hIcon, tone, 18f, M3.str(card, "title") ?: M3.t(ctx, "openings_title"), sub)
            if (summary == "open") {
                val hc = M3.ink(colOpen, M3.surface, 3.0)
                header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
                    addView(M3.text(ctx, 34f, 700, hc).apply { text = open.size.toString(); includeFontPadding = false })
                    addView(M3.text(ctx, 14f, 600, hc).apply { text = M3.t(ctx, "openings_open_label") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5); bottomMargin = ctx.dpi(3) }) })
            } else if (summary == "clear") {
                val pb = M3.tint(colClosed, 18f); val fg = M3.ink(colClosed, pb, 4.5)
                header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(pb, 15f, ctx); setPadding(ctx.dpi(8), 0, ctx.dpi(10), 0)
                    addView(IconView(ctx, 16, false).apply { set("mdi:check", fg, false) })
                    addView(M3.text(ctx, 12f, 700, fg).apply { text = M3.t(ctx, "openings_all_closed") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            }
            f.add(header)
            if (open.isNotEmpty()) {
                val outId = M3.str(card, "outdoor_temperature")
                val outSt = outId?.let { p.state(it) }
                val outV = outSt?.state?.toDoubleOrNull()
                val outLabel = outV?.let { v -> val n = Math.round(v).toString(); val u = outSt.attrs.optString("unit_of_measurement"); if (u.isNotEmpty()) "$n $u" else n }
                val group = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                val rowBg = M3.tint(colOpen, 10f)
                open.forEachIndexed { i, r ->
                    val (text, minutes) = when { r.older -> M3.t(ctx, "openings_open_older", "d" to 14) to Double.POSITIVE_INFINITY
                        r.since == null -> M3.t(ctx, "openings_open_unknown") to 0.0
                        now - r.since < 60_000 -> M3.t(ctx, "openings_open_just_now") to 0.0
                        else -> M3.t(ctx, "openings_open_since", "duration" to M3Held.heldFor(ctx, r.since, now)) to (now - r.since) / 60000.0 }
                    val long = minutes >= card.optDouble("warn_after_minutes", 15.0)
                    val (hl, pill) = if (outId == null || outV == null) long to false else { val cold = outV < card.optDouble("cold_below", 10.0); (long && cold) to (long && cold) }
                    val row = M3Row(ctx, 56, 8f, 32, 12f)
                    row.bindBg(rowBg); row.bindIcon(M3.str(r.cfg, "icon") ?: icon(r.dc, true), colOpen, 20f)
                    row.icon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18f)
                    val first = i == 0; val last = i == open.size - 1
                    row.setCorners(if (first) 18f else 8f, if (first) 18f else 8f, if (last) 18f else 8f, if (last) 18f else 8f)
                    row.middle.addView(M3.text(ctx, 14f, 600).apply { this.text = r.name })
                    row.middle.addView(M3.text(ctx, 12f, if (hl) 600 else 400, if (hl) M3.ink(colOpen, rowBg, 4.5) else sec).apply { this.text = text })
                    if (pill && outLabel != null) { val pb = M3.tint(colWarn, 18f); val fg = M3.ink(colWarn, pb, 4.5)
                        row.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(pb, 15f, ctx); setPadding(ctx.dpi(8), 0, ctx.dpi(10), 0)
                            addView(IconView(ctx, 16, false).apply { set("mdi:thermometer", fg, false) })
                            addView(M3.text(ctx, 12f, 700, fg).apply { this.text = outLabel }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30))) }
                    attachActions(row, p, card.let { c -> JSONObject().apply { (r.cfg.optJSONObject("tap_action") ?: c.optJSONObject("tap_action"))?.let { put("tap_action", it) } } }, r.id, "more-info")
                    group.addView(row, M3.lp(-1, ctx.dpi(56)).apply { if (i > 0) topMargin = ctx.dpi(4) })
                }
                f.add(group)
            }
            // show_chips_when_closed (2.17, #119): Chips auch, wenn alles zu ist
            if (summary != "clear" || M3.bool(card, "show_chips_when_closed", false)) {
                val all = missing.sortedWith(compareBy(coll) { it.name }) + closed.sortedWith(compareBy(coll) { it.name })
                if (all.isNotEmpty()) {
                    val max = Math.max(0, card.optInt("max_chips", 4))
                    val overflow = all.size > max
                    val shown = if (overflow && !chipsOpen) all.take(max) else all
                    val fl = FlowRow(ctx).apply { align = -1 }
                    val okBg = M3.tint(colClosed, 14f); val okFg = M3.ink(colClosed, okBg, 4.5); val misBg = M3.tint(C.TEXT, 8f)
                    fun chip(ic: String?, label: String, bg: Int, fg: Int, click: () -> Unit) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = ctx.dpi(30); background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(if (ic != null) 9 else 12), 0, ctx.dpi(12), 0)
                        ic?.let { addView(IconView(ctx, 16, false).apply { set(it, fg, false) }) }
                        addView(M3.text(ctx, 13f, 600, fg).apply { text = label }, LinearLayout.LayoutParams(-2, -2).apply { if (ic != null) marginStart = ctx.dpi(5) })
                        setOnClickListener { click() } }
                    for (r in shown) { val mis = r.status == "missing"
                        fl.addView(chip(if (mis) "mdi:alert-circle-outline" else "mdi:check", r.name, if (mis) misBg else okBg, if (mis) C.TEXT else okFg) { M3DetailSheet.open(p, card, r.id) }) }
                    if (overflow) fl.addView(if (chipsOpen) chip("mdi:chevron-up", "", misBg, C.TEXT) { chipsOpen = false; render() }.apply { getChildAt(1).visibility = View.GONE }
                        else chip(null, "+${all.size - shown.size}", misBg, C.TEXT) { chipsOpen = true; render() })
                    // FlowRow-Abstand 8, Original 6
                    f.add(fl)
                }
            }
        }
        // Gefundene Entitäten sind nicht im Abo der Ansicht: nachträglich beobachten (wie Präsenz/Klima-Übersicht),
        // sonst fehlt ihr Zustand („nicht erreichbar“) und der Verlauf für „offen seit“ wird nie geholt.
        val bound = HashSet<String>(); val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        fun bindAll() {
            for (e in entries()) { val id = e.optString("entity")
                if (bound.add(id)) p.bind(id) { render(); fetchHistory() }
                if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render(); fetchHistory() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
        }
        M3.str(card, "outdoor_temperature")?.let { p.bind(it) { render() } }
        if (auto) M3.discoverByClass(p, f, setOf("binary_sensor"), setOf("door", "window", "opening", "garage_door")) { ids ->
            val af = M3AreaFloor.of(card)
            val exc = card.optJSONArray("exclude_entities")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.toSet() ?: emptySet()
            val lab = M3.labelFilter(card)
            fun take(covers: List<String>) {
                discovered = (ids + covers).filter { it !in exc && !Registry.isHidden(it) && af.passes(Registry.areaIdOf(it)) && lab(it) }
                bindAll(); render(); fetchHistory()
            }
            // include_covers (m3-cards 2.18, discoverOpeningCovers): jede Abdeckung mit Zustand, in Zustandsreihenfolge
            if (!M3.bool(card, "include_covers", false)) take(emptyList())
            else M3MultiGraphCard.allStates(p) { arr ->
                val covers = arr?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("entity_id")?.takeIf { id -> id.startsWith("cover.") } } }
                    ?: Registry.idsIn(setOf("cover")).sorted()
                f.post { take(covers) }
            }
        }
        bindAll(); render(); fetchHistory()
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow) render(); f.postDelayed(this, 60_000) } }
        f.postDelayed(tick, 60_000)
        return f
    }
}
