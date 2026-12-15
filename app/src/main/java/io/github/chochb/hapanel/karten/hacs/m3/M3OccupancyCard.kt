package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** shared/room-icons.ts: Raumsymbol aus dem Namen. */
object M3RoomIcons {
    private val RULES = listOf("wohnzimmer|living\\s*room|lounge" to "mdi:sofa", "schlafzimmer|bedroom" to "mdi:bed",
        "kinderzimmer|nursery|kids?\\s*room" to "mdi:teddy-bear", "arbeitszimmer|b(ü|ue)ro|office|study" to "mdi:desk",
        "k(ü|ue)che|kitchen" to "mdi:silverware-fork-knife", "bad(ezimmer)?|bathroom" to "mdi:bathtub",
        "g(ä|ae)ste-?wc|\\bwc\\b|toilette|toilet|\\bklo\\b" to "mdi:toilet", "flur|diele|hallway|corridor|entrance" to "mdi:door",
        "keller|basement|cellar" to "mdi:home-floor-b", "dachboden|attic|loft" to "mdi:home-roof", "garage" to "mdi:garage",
        "garten|garden|outdoor|terrasse|balkon|balcony" to "mdi:flower", "ess-?zimmer|dining" to "mdi:table-furniture")
        .map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }
    fun guess(name: String) = RULES.firstOrNull { it.first.containsMatchIn(name) }?.second ?: "mdi:home-outline"
}

/**
 * m3-occupancy-card (src/m3-occupancy-card.ts): Räume nach Belegung. Kopf 44/16 + Zähl-Chip 30 mit pulsierendem Punkt 9,
 * Zeilen (Polster 11/12, Radius 18, belegt 9 % Akzent, frei 5 %) mit Symbol 36/13 (+ Eckpunkt), Name 13/600, Status 10,
 * Zeitleiste 24 Segmente à 14 (Radius 3, Lücke 2) über die letzten 3 Std., Achse 9. Auto: occupancy/motion/presence je Bereich.
 */
object M3OccupancyCard : CardType {
    override val types = setOf("custom:m3-occupancy-card")
    override val specs = mapOf("custom:m3-occupancy-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "auto_discover", "battery_critical", "battery_warn", "card_background", "card_version", "corners", "detail_mode", "detail_options", "exclude_area", "exclude_entities", "exclude_floor", "exclude_label", "glass_background", "group_by_floor", "icon", "include_area", "include_floor", "include_label", "lqi_warn", "max_visible", "name", "name_strip", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "radius", "secondary_text_color", "sensors", "show_timeline", "show_timeout", "sort", "text_color", "timeline_hours", "timeline_segments"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)
    private val STRIP = listOf("^Präsenzsensor \\d+ ?", " Occupancy$", " Bewegung$")

    class Room(val key: String, val ids: MutableList<String>, val name: String?, val icon: String?)

    /** Segmentleiste: belegt = Akzent, alt (nicht die letzten 2 bei belegt) 60 %. */
    class Timeline(ctx: Context) : View(ctx) {
        var slots: BooleanArray = BooleanArray(0); var occupied = false; var on = 0; var off = 0
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF()
        override fun onDraw(c: Canvas) {
            val n = slots.size; if (n == 0) return
            val d = resources.displayMetrics.density; val gap = 2 * d
            val w = (width - gap * (n - 1)) / n
            for (i in 0 until n) {
                val act = slots[i]; val fresh = occupied && i >= n - 2
                pnt.color = if (act) on else off; pnt.alpha = if (act && !fresh) (255 * 0.6f).toInt() else 255
                r.set(i * (w + gap), 0f, i * (w + gap) + w, height.toFloat()); c.drawRoundRect(r, 3 * d, 3 * d, pnt)
            }
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("accent_color")) ?: 0xFF5DCAA5.toInt()
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        val manual = M3.objs(card.optJSONArray("sensors")).mapNotNull { o -> M3.str(o, "entity")?.let { Room(it, mutableListOf(it), M3.str(o, "name"), M3.str(o, "icon")) } }
        var discovered: List<Room> = emptyList()
        var expanded = false
        val hours = card.optInt("timeline_hours", 3).coerceIn(1, 24)
        val segs = Math.max(4, card.optInt("timeline_segments", 24))
        val showTl = card.optBoolean("show_timeline", true)
        var segments: Map<String, BooleanArray> = emptyMap(); var histKey = ""; var inFlight = false
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: STRIP
        val pulses = ArrayList<ValueAnimator>()
        fun rooms() = if (manual.isNotEmpty()) manual else discovered
        fun dur(t: Long): String { val m = Math.max(0L, (System.currentTimeMillis() - t) / 60000)
            return if (m < 60) M3.t(ctx, "occupancy_minutes", "n" to m) else if (m / 60 < 24) M3.t(ctx, "occupancy_hours", "n" to m / 60) else M3.t(ctx, "occupancy_days", "n" to m / 1440) }

        lateinit var render: () -> Unit
        fun fetch() {
            if (!showTl) return
            val ids = rooms().flatMap { it.ids }; if (ids.isEmpty()) return
            val key = ids.joinToString(",") + "|" + ids.joinToString("") { p.state(it)?.state ?: "?" }
            if (key == histKey || inFlight) return
            histKey = key; inFlight = true
            val now = System.currentTimeMillis(); val start = now - hours * 3_600_000L; val w = (now - start).toDouble() / segs
            val rid = p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(now))
                .put("entity_ids", JSONArray(ids)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                val res = if (ok) msg.optJSONObject("result") else null
                val out = HashMap<String, BooleanArray>()
                if (res != null) for (id in ids) {
                    val a = res.optJSONArray(id) ?: JSONArray()
                    val pts = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.has("lu") && it.has("s") }.map { (it.optDouble("lu") * 1000).toLong() to (it.optString("s") == "on") }.sortedBy { it.first }
                    val sl = BooleanArray(segs)
                    for (i in pts.indices) { if (!pts[i].second) continue
                        val from = Math.max(pts[i].first, start); val to = if (i + 1 < pts.size) pts[i + 1].first else now
                        if (to <= start) continue
                        val first = Math.max(0, ((from - start) / w).toInt()); val last = Math.min(segs - 1, Math.ceil((to - start) / w).toInt() - 1)
                        for (s in first..last) sl[s] = true }
                    out[id] = sl
                }
                f.post { inFlight = false; if (res != null) segments = out; render() }
            } ?: -1
            if (rid < 0) inFlight = false
        }

        render = render@{
            pulses.forEach { it.cancel() }; pulses.clear()
            f.removeAllViews()
            class Row(val r: Room, val name: String, val icon: String, val occ: Boolean, val avail: Boolean, val since: Long?, val primary: String)
            val rows = rooms().map { room ->
                val sts = room.ids.mapNotNull { id -> p.state(id)?.let { id to it } }
                val live = sts.filter { it.second.state != "unavailable" && it.second.state != "unknown" }
                val occS = live.filter { it.second.state == "on" }
                val occ = occS.isNotEmpty()
                val ts = (if (occ) occS else live).map { (it.second.lc * 1000).toLong() }.filter { it > 0 }
                val name = room.name ?: sts.firstOrNull()?.second?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: room.ids[0]
                Row(room, name, room.icon ?: M3RoomIcons.guess(name), occ, live.isNotEmpty(), if (ts.isEmpty()) null else if (occ) ts.minOrNull() else ts.maxOrNull(),
                    (occS.firstOrNull() ?: live.firstOrNull() ?: sts.firstOrNull())?.first ?: room.ids[0])
            }.let { l ->
                val coll = java.text.Collator.getInstance(I18n.locale)
                fun rank(r: Row) = if (!r.avail) 0 else if (r.occ) 1 else 2
                if (card.optString("sort") == "last_active") l.sortedWith(compareBy<Row> { rank(it) }.thenByDescending { it.since ?: 0L })
                else l.sortedWith(compareBy<Row> { rank(it) }.thenComparator { a, b -> coll.compare(a.name, b.name) })
            }
            val occCount = rows.count { it.occ }
            val tint = M3.tint(accent, card.optDouble("accent_opacity", 18.0).toFloat())
            val fg = M3.ink(accent, tint, 3.0)
            fun dot(): View = M3Dot(ctx).apply { color = accent }.also { d -> pulses += ValueAnimator.ofFloat(0f, 1f).apply { duration = 2000; repeatCount = ValueAnimator.INFINITE
                addUpdateListener { d.alpha = 1f - 0.65f * Math.sin(Math.PI * (it.animatedValue as Float)).toFloat() }; start() } }
            val header = M3Header(ctx)
            header.bind(M3.str(card, "icon") ?: "mdi:motion-sensor", accent, card.optDouble("accent_opacity", 18.0).toFloat(), M3.str(card, "name") ?: M3.t(ctx, "occupancy_default_name"),
                M3.t(ctx, "occupancy_subtitle", "belegt" to occCount, "gesamt" to rows.size))
            header.sub.alpha = 0.6f
            if (occCount > 0) header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(tint, 15f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                addView(dot(), LinearLayout.LayoutParams(ctx.dpi(9), ctx.dpi(9)))
                addView(M3.text(ctx, 13f, 700, fg).apply { text = "$occCount" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(7) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            f.add(header)
            if (rows.isEmpty()) { f.add(M3.text(ctx, 12f, 400, sec, 0).apply { text = M3.t(ctx, "occupancy_none_found"); alpha = 0.5f; setPadding(ctx.dpi(2), ctx.dpi(8), ctx.dpi(2), ctx.dpi(8)) }); return@render }
            val maxV = card.optInt("max_visible", 0)
            val vis = if (maxV > 0 && !expanded) rows.take(maxV) else rows
            val hidden = if (maxV > 0) Math.max(0, rows.size - maxV) else 0
            val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            // group_by_floor (m3-cards 2.18): Überschrift je Etage, Räume darunter in Kartenreihenfolge
            val byFloor = if (M3.bool(card, "group_by_floor", false)) M3AreaFloor.groupByFloor(vis) { r -> r.r.ids.firstOrNull()?.let { Registry.areaIdOf(it) } } else null
            val heads = HashMap<Int, String?>()
            if (byFloor != null && byFloor.size > 1) { var k = 0; for ((n, l) in byFloor) { heads[k] = n; k += l.size } }
            (byFloor?.flatMap { it.second } ?: vis).forEachIndexed { i, r ->
                if (heads.containsKey(i)) list.addView(M3AreaFloor.heading(ctx, heads[i], sec), M3.lp().apply { if (i > 0) topMargin = ctx.dpi(10); bottomMargin = ctx.dpi(4) })
                val rowBg = if (r.occ) M3.mix(M3.surface, accent, 0.09f) else M3.tint(C.TEXT, 5f)
                val onRow = M3.mix(rowBg, C.TEXT, 0.12f)
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(rowBg, 18f, ctx)
                    setPadding(ctx.dpi(12), ctx.dpi(11), ctx.dpi(12), ctx.dpi(11)); alpha = if (r.avail) 1f else 0.5f
                    setOnClickListener { M3DetailSheet.open(p, card, r.primary) } }
                val wellBg = if (r.occ) M3.mix(M3.surface, accent, 0.2f) else onRow
                val icon = FrameLayout(ctx).apply { clipChildren = false
                    addView(FrameLayout(ctx).apply { background = M3.rounded(wellBg, 13f, ctx)
                        addView(IconView(ctx, 19, false).apply { gravity = Gravity.CENTER; set(r.icon, if (r.occ) M3.ink(accent, wellBg, 3.0) else sec, false) }, FrameLayout.LayoutParams(-1, -1)) }, FrameLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36), Gravity.CENTER))
                    if (r.occ) addView(dot(), FrameLayout.LayoutParams(ctx.dpi(9), ctx.dpi(9), Gravity.TOP or Gravity.END).apply { topMargin = -ctx.dpi(2); marginEnd = -ctx.dpi(2) }) }
                row.clipChildren = false
                row.addView(icon, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                val status = when { !r.avail -> M3.t(ctx, "occupancy_unavailable")
                    r.since == null -> if (r.occ) M3.t(ctx, "occupancy_occupied") else M3.t(ctx, "occupancy_never")
                    r.occ -> "${M3.t(ctx, "occupancy_occupied")} · ${M3.t(ctx, "occupancy_since", "dauer" to dur(r.since))}"
                    else -> M3.t(ctx, "occupancy_free_since", "dauer" to dur(r.since)) }
                val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                body.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
                    addView(M3.text(ctx, 13f, 600).apply { text = r.name })
                    addView(M3.text(ctx, 10f, 400, if (r.occ) M3.ink(accent, rowBg, 3.0) else sec).apply { text = status; alpha = if (r.occ) 1f else 0.7f }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8); bottomMargin = ctx.dpi(1) }) })
                if (showTl) {
                    val merged = BooleanArray(segs); val known = r.r.ids.any { segments.containsKey(it) }
                    for (id in r.r.ids) segments[id]?.let { s -> for (k in 0 until Math.min(segs, s.size)) if (s[k]) merged[k] = true }
                    body.addView(Timeline(ctx).apply { slots = merged; occupied = r.occ; on = accent; off = onRow; alpha = if (known) 1f else 0.4f }, M3.lp(-1, ctx.dpi(14)).apply { topMargin = ctx.dpi(6) })
                }
                row.addView(body, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                list.addView(row, M3.lp().apply { if (i > 0) topMargin = ctx.dpi(6) })
            }
            f.add(list)
            if (hidden > 0) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(M3.tint(C.TEXT, 7f), if (expanded) 11f else 18f, ctx)
                addView(M3.text(ctx, 13f, 400, sec).apply { text = if (expanded) M3.t(ctx, "occupancy_collapse") else M3.t(ctx, "occupancy_expand", "n" to hidden) })
                addView(IconView(ctx, 18, false).apply { set("mdi:chevron-down", sec, false); rotation = if (expanded) 180f else 0f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                setOnClickListener { expanded = !expanded; render() } }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
            if (showTl) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                for (k in 0..3) { val ago = Math.round(hours * (3 - k) / 3.0)
                    addView(M3.text(ctx, 9f, 400, sec).apply { text = if (ago == 0L) M3.t(ctx, "occupancy_axis_now") else M3.t(ctx, "occupancy_axis_ago", "n" to ago); alpha = 0.5f
                        gravity = when (k) { 0 -> Gravity.START; 3 -> Gravity.END; else -> Gravity.CENTER } }, LinearLayout.LayoutParams(0, -2, 1f)) } })
        }
        val bound = HashSet<String>()
        fun bindAll() { for (r in rooms()) for (id in r.ids) if (bound.add(id)) p.bind(id) { render(); fetch() } }
        if (manual.isEmpty() && card.optBoolean("auto_discover", true)) M3.discoverByClass(p, f, setOf("binary_sensor"), setOf("occupancy", "motion", "presence")) { ids ->
            val af = M3AreaFloor.of(card)
            val exc = card.optJSONArray("exclude_entities")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.toSet() ?: emptySet()
            val map = LinkedHashMap<String, Room>()
            val lab = M3.labelFilter(card)
            for (id in ids) {
                if (id in exc || Registry.isHidden(id) || !lab(id)) continue
                val area = Registry.areaIdOf(id)
                if (!af.passes(area)) continue
                val dev = Registry.deviceOf(id)
                val key = area ?: dev ?: id
                map[key]?.let { it.ids += id; continue }
                val areaName = area?.let { Registry.areaName(it) }
                val raw = areaName ?: dev?.let { Registry.deviceName(it) } ?: p.state(id)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id
                var nm = raw
                if (areaName == null) { for (pt in strip) nm = try { nm.replace(Regex(pt, RegexOption.IGNORE_CASE), "") } catch (_: Exception) { nm }; nm = nm.trim().ifEmpty { raw } }
                map[key] = Room(key, mutableListOf(id), nm, area?.let { Registry.areaEntry(it)?.optString("icon")?.takeIf { s -> s.isNotEmpty() && s != "null" } })
            }
            discovered = map.values.toList()
            bindAll(); render(); fetch()
        }
        bindAll(); render(); fetch()
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow) { histKey = ""; fetch(); render() }; f.postDelayed(this, 60_000) } }
        f.postDelayed(tick, 60_000)
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { pulses.forEach { it.cancel() } } })
        return f
    }
}
