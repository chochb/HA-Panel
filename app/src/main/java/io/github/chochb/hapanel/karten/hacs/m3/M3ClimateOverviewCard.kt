package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * m3-climate-overview-card (src/m3-climate-overview-card.ts): Raumklima je Raum. Kacheln auto-fit ≥104 (Lücke 8, Polster
 * 11/9, Radius 18, Tönung 12 % der Stufenfarbe kalt/kühl/behaglich/warm/heiß 19/20,5/23,5/25), Temperatur 21/700, Feuchte
 * 10 (Warnfarbe außerhalb 35–65 %). Kopf: Ausreißer-Chip 30. Vergleichsskala (Verlauf 8, Punkte 14/5, Namen 9 oben/unten).
 * Auto wie discoverClimateRooms: Bereich > Gerät > einzeln, Temperatur nach Stufe, Thermostat (mode), erste Feuchte.
 */
object M3ClimateOverviewCard : CardType {
    override val types = setOf("custom:m3-climate-overview-card")
    override val specs = mapOf("custom:m3-climate-overview-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "auto_discover", "card_background", "card_version", "cold_color", "collapse_memory", "collapse_state_entity", "collapsible", "comfortable_color", "cool_color", "corners", "default_collapsed", "detail_mode", "detail_options", "double_tap_action", "exclude_area", "exclude_entities", "exclude_floor", "exclude_labels", "exclude_state", "glass_background", "group_by_floor", "hold_action", "hot_color", "humidity_range", "humidity_tap_action", "humidity_warn_color", "icon", "include_area", "include_entities", "include_floor", "include_labels", "include_state", "max_visible", "mode", "name", "name_strip", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "popup", "radius", "rooms", "scale_max", "scale_min", "secondary_text_color", "show_header", "show_humidity_trend", "show_mold_warning", "show_outlier_chip", "show_scale", "show_scale_labels", "show_trend", "sort", "tap_action", "temp_thresholds", "text_color", "tile_tap_action", "tile_tint_opacity", "warm_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val COOL = 0xFF7FC4D6.toInt()
    private val GRAD = intArrayOf(M3.COOL, COOL, M3.DRY_AUTO, M3.LIGHT, M3.HEAT)
    private val STRIP = listOf(" Temperature$", " Temperatur$", "^Thermometer\\s*\\d*\\s*-?\\s*", "^Thermostat\\s+")

    class Disc(val key: String, val areaId: String?, val deviceId: String?, val name: String, val icon: String?, val temp: String?, val hum: String?, val climate: String?, val climateTier: String?)
    private class Tile(val key: String, val name: String, val icon: String, val entity: String, val tap: String, val humEntity: String?, val humOwn: Boolean,
        val temp: Double?, val tempUnavail: Boolean, val hum: Double?, val humUnavail: Boolean, val hasHum: Boolean, val color: Int, val climate: String?)

    /** Vergleichsskala: Verlauf, ein Punkt je Raum, Namen abwechselnd oben/unten ohne Überlappung. */
    private class Scale(ctx: Context) : View(ctx) {
        val d = ctx.resources.displayMetrics.density
        var pts: List<Triple<Float, String, Int>> = emptyList(); var labels = true; var text = C.TEXT; var ring = M3.surface
        var onTap: (Int) -> Unit = {}
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9 * d; typeface = Theme.typeface(400) }
        private val r = RectF()
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (56 * d).toInt())
        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            p.shader = LinearGradient(0f, 0f, w, 0f, GRAD, null, Shader.TileMode.CLAMP); p.alpha = (0.35f * 255).toInt()
            r.set(0f, 24 * d, w, 32 * d); c.drawRoundRect(r, 4 * d, 4 * d, p); p.shader = null; p.alpha = 255
            // Namen platzieren (Ränder zuerst)
            val rows = mapOf("above" to ArrayList<Pair<Float, Float>>(), "below" to ArrayList())
            if (labels && w > 0) {
                val order = pts.indices.sortedWith(compareBy({ if (it == 0 || it == pts.size - 1) 0 else 1 }, { it }))
                tp.color = HaUi.alpha(text, 0.7f)
                for (i in order) {
                    val (pct, name, _) = pts[i]
                    val half = min(name.length * 5f, 70f) * d / 2; val centre = pct * w
                    val shift = max(0f, half - centre) - max(0f, centre + half - w)
                    val from = centre + shift - half - 4 * d; val to = centre + shift + half + 4 * d
                    val row = listOf("above", "below").firstOrNull { k -> rows[k]!!.all { to <= it.first || from >= it.second } } ?: continue
                    rows[row]!!.add(from to to)
                    var s = name; val maxW = 70 * d
                    while (s.length > 1 && tp.measureText(s) > maxW) s = s.dropLast(1)
                    if (s != name) s = s.dropLast(1) + "…"
                    val tw = tp.measureText(s)
                    c.drawText(s, centre + shift - tw / 2, if (row == "above") 10 * d else 50 * d, tp)
                }
            }
            for ((pct, _, col) in pts) {
                val x = pct * w; val ds = 14 * d
                r.set(x - ds / 2, 28 * d - ds / 2, x + ds / 2, 28 * d + ds / 2)
                p.color = ring; c.drawRoundRect(r, 5 * d, 5 * d, p)
                r.inset(2 * d, 2 * d); p.color = col; c.drawRoundRect(r, 3 * d, 3 * d, p)
            }
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) return true
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val i = pts.indices.minByOrNull { abs(pts[it].first * width - e.x) } ?: return true
                if (abs(pts[i].first * width - e.x) < 16 * d) onTap(i)
            }
            return true
        }
    }

    /** Wie discoverClimateRooms (shared/ha-registry.ts) über get_states in Zustandsreihenfolge. */
    fun discover(p: Panel, view: View, card: JSONObject, onRooms: (List<Disc>) -> Unit) {
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val af = M3AreaFloor.of(card); val incA = af.incA; val excA = af.excA; val incE = strs("include_entities").toSet(); val excE = strs("exclude_entities").toSet()
        val incL = strs("include_labels"); val excL = strs("exclude_labels")
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: STRIP
        fun stripName(n: String): String { var o = n; for (pt in strip) o = try { o.replace(Regex(pt, RegexOption.IGNORE_CASE), "") } catch (_: Exception) { o }; return o.trim().ifEmpty { n } }
        val tokens = HashMap<String, Int>()
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        lateinit var go: () -> Unit
        go = { M3MultiGraphCard.allStates(p) { arr ->
            if (arr == null) { view.postDelayed({ go() }, 3000); return@allStates }
            class B(val key: String, val area: String?, val dev: String?, val fallback: String) { val temps = LinkedHashMap<String, String>(); val clim = LinkedHashMap<String, String>(); var hum: String? = null }
            val buckets = LinkedHashMap<String, B>()
            fun add(id: String, friendly: String, kind: Int) {
                if (id !in incE && Registry.isHidden(id)) return
                if (id in excE) return
                if (incE.isNotEmpty() && id !in incE && incA.isEmpty() && incL.isEmpty()) return
                val area = Registry.areaIdOf(id); val dev = Registry.deviceOf(id)
                if (incA.isNotEmpty() && area !in incA && id !in incE) return
                if (area != null && area in excA) return
                if (id !in incE && !af.passesFloor(area)) return   // include/exclude_floor (m3-cards 2.18)
                val labels = Registry.labelsOf(id)  // Entität + Gerät (ab 3.1b1)
                if (incL.isNotEmpty() && labels.none { it in incL } && id !in incE) return
                if (labels.any { it in excL }) return
                val key = if (area != null) "area:$area" else if (dev != null) "device:$dev" else "solo:$id"
                val b = buckets.getOrPut(key) { B(key, area, dev, stripName(friendly)) }
                val hay = listOf(Registry.device(id) ?: "", Registry.platformOf(id) ?: "", id, friendly).joinToString(" ")
                val tier = M3MultiGraphCard.TIER.firstOrNull { it.second.containsMatchIn(hay) }?.first ?: "plain"
                when (kind) { 0 -> if (tier !in b.temps) b.temps[tier] = id; 1 -> if (tier !in b.clim) b.clim[tier] = id; else -> if (b.hum == null) b.hum = id }
            }
            val objs = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            fun cls(o: JSONObject) = o.optJSONObject("attributes")?.optString("device_class")
            fun fr(o: JSONObject) = o.optJSONObject("attributes")?.optString("friendly_name")?.ifEmpty { null } ?: o.optString("entity_id")
            for (o in objs) { val id = o.optString("entity_id"); if (id.startsWith("sensor.") && cls(o) == "temperature") add(id, fr(o), 0) }
            for (o in objs) { val id = o.optString("entity_id"); if (id.startsWith("climate.")) add(id, fr(o), 1) }
            for (o in objs) { val id = o.optString("entity_id"); if (id.startsWith("sensor.") && cls(o) == "humidity") add(id, fr(o), 2) }
            val rooms = buckets.values.filter { it.temps.isNotEmpty() || it.clim.isNotEmpty() }.map { b ->
                val areaName = b.area?.let { Registry.areaName(it) }
                val raw = areaName ?: b.dev?.let { Registry.deviceName(it) } ?: b.fallback
                val t = listOf("group", "plain", "wall", "valve").firstNotNullOfOrNull { k -> b.temps[k] }
                val ct = listOf("group", "wall", "valve", "plain").firstOrNull { k -> b.clim.containsKey(k) }
                Disc(b.key, b.area, b.dev, if (areaName != null) raw else stripName(raw), b.area?.let { Registry.areaEntry(it)?.optString("icon")?.takeIf { s -> s.isNotEmpty() && s != "null" } },
                    t, b.hum, ct?.let { b.clim[it] }, ct)
            }
            view.post {
                val ids = rooms.flatMap { listOfNotNull(it.temp, it.hum, it.climate) }
                for (id in ids) if (id !in tokens && p.state(id) == null) p.client?.watch(id) { view.post { onRooms(rooms) } }?.takeIf { it >= 0 }?.let { tokens[id] = it }
                onRooms(rooms)
            }
        } }
        go()
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        val manual = M3.objs(card.optJSONArray("rooms"))
        val auto = manual.isEmpty() && M3.bool(card, "auto_discover", true)
        var discovered: List<Disc> = emptyList()
        // ab 3.3.6b8 (HA-Panel#70): Suche läuft noch – leer statt „Keine Temperatursensoren gefunden“
        var searching = auto
        var showAll = false
        val trend = HashMap<String, Double>()   // Wert vor 1 Std.
        var trendAt = 0L; var trendKey = ""
        val th = card.optJSONObject("temp_thresholds")
        val tCold = th?.optDouble("cold", 19.0) ?: 19.0; val tCool = th?.optDouble("cool", 20.5) ?: 20.5
        val tComf = th?.optDouble("comfortable", 23.5) ?: 23.5; val tWarm = th?.optDouble("warm", 25.0) ?: 25.0
        val humR = card.optJSONArray("humidity_range")?.let { it.optDouble(0, 35.0) to it.optDouble(1, 65.0) } ?: (35.0 to 65.0)
        val warnC = M3.color(card.opt("humidity_warn_color")) ?: M3.SOLAR
        fun stageColor(v: Double): Int = when { v < tCold -> M3.color(card.opt("cold_color")) ?: M3.COOL; v < tCool -> M3.color(card.opt("cool_color")) ?: COOL
            v < tComf -> M3.color(card.opt("comfortable_color")) ?: M3.DRY_AUTO; v < tWarm -> M3.color(card.opt("warm_color")) ?: M3.LIGHT; else -> M3.color(card.opt("hot_color")) ?: M3.HEAT }
        fun read(id: String?, attr: String? = null): Double? { val s = id?.let { p.state(it) } ?: return null
            if (s.state == "unavailable" || s.state == "unknown") return null
            val raw = if (attr != null) s.attrs.opt(attr) else s.state
            return (raw as? Number)?.toDouble() ?: raw?.toString()?.toDoubleOrNull() }
        val unit = "°C"
        fun f1(v: Double) = M3.fmt(v, 1)
        fun climateFor(areaId: String?, explicit: String?): String? = explicit ?: areaId?.let { a -> discovered.firstOrNull { it.areaId == a }?.climate }

        fun tiles(): List<Tile> {
            val mode = card.optString("mode", "temperature")
            class Src(val key: String, val name: String, val icon: String?, val areaId: String?, val color: Int?, val tempE: String?, val tempA: String?, val humE: String?, val humA: String?, val tapE: String?, val clim: String?)
            val src = if (manual.isNotEmpty()) manual.mapIndexed { i, r -> Src("manual:$i", M3.str(r, "name") ?: "", M3.str(r, "icon"), null, M3.color(r.opt("color")),
                M3.str(r, "temperature_entity"), null, M3.str(r, "humidity_entity"), null, M3.str(r, "climate_entity"), M3.str(r, "climate_entity")) }
            else discovered.mapNotNull { r ->
                if (mode == "thermostat_only" && r.climate == null) return@mapNotNull null
                if (mode == "temperature" && r.temp == null) return@mapNotNull null
                if (r.climate == null && r.temp == null) return@mapNotNull null
                val useC = if (mode == "thermostat_only") r.climate != null else r.temp == null || r.climateTier == "group"
                Src(r.key, r.name, r.icon, r.areaId, null, if (useC) r.climate else r.temp, if (useC) "current_temperature" else null, r.hum ?: r.climate,
                    if (r.hum != null) null else "current_humidity", if (mode == "temperature") r.temp else r.climate ?: r.temp, r.climate)
            }
            // leere Liste = kein Filter (Karteneditor schreibt include_state: [], HA-Panel#70)
            val incS = card.optJSONArray("include_state")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.takeIf { it.isNotEmpty() }
            val excS = card.optJSONArray("exclude_state")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            return src.filter { s -> val st = p.state(s.tempE ?: s.tapE ?: "")?.state; (incS == null || st in incS) && st !in excS }.mapNotNull { r ->
                val entity = r.tempE ?: r.tapE ?: return@mapNotNull null
                val tapC = r.tapE ?: r.tempE ?: return@mapNotNull null
                val t = read(r.tempE, r.tempA); val h = read(r.humE, r.humA)
                Tile(r.key, r.name, r.icon ?: M3RoomIcons.guess(r.name), entity, if (p.state(tapC) != null) tapC else entity, r.humE, r.humE != null && r.humA == null,
                    t, r.tempE != null && t == null, h, r.humE != null && h == null, h != null || (r.humE != null && r.humA == null),
                    r.color ?: stageColor(t ?: 22.0), climateFor(r.areaId, r.clim))
            }.let { l -> when (card.optString("sort", "area")) {
                "name" -> l.sortedBy { it.name.lowercase() }; "temp_desc" -> l.sortedByDescending { it.temp ?: Double.NEGATIVE_INFINITY }
                "temp_asc" -> l.sortedBy { it.temp ?: Double.POSITIVE_INFINITY }
                // area (Standard): Etagen und Bereiche in HA-Reihenfolge, dann Name (m3-cards #141)
                else -> { val ord = M3AreaFloor.areaOrder(); val nc = java.text.Collator.getInstance()
                    l.sortedWith { a, b -> ord.compare(a.key.removePrefix("area:").takeIf { a.key.startsWith("area:") }, b.key.removePrefix("area:").takeIf { b.key.startsWith("area:") }).takeIf { it != 0 } ?: nc.compare(a.name, b.name) } } } }
        }
        lateinit var render: () -> Unit
        fun fetchTrend(ts: List<Tile>) {
            if (!card.optBoolean("show_trend") && !card.optBoolean("show_humidity_trend")) return
            val ids = ts.flatMap { listOfNotNull(it.entity.takeIf { e -> e.startsWith("sensor.") }, it.humEntity?.takeIf { _ -> it.humOwn }) }.distinct()
            val key = ids.joinToString(",")
            if (ids.isEmpty() || (key == trendKey && System.currentTimeMillis() - trendAt < 15 * 60_000L)) return
            trendKey = key; trendAt = System.currentTimeMillis()
            val start = System.currentTimeMillis() - 3600_000L
            p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(start + 60_000L))
                .put("entity_ids", JSONArray(ids)).put("minimal_response", true).put("no_attributes", true).put("include_start_time_state", true)) { ok, msg ->
                val res = if (ok) msg.optJSONObject("result") else null
                f.post { for (id in ids) res?.optJSONArray(id)?.optJSONObject(0)?.let { o -> (o.optString("s").ifEmpty { o.optString("state") }).toDoubleOrNull()?.let { trend[id] = it } }; render() }
            }
        }

        // collapsible (#46, upstream #126): zugeklappt ist der Kopf mit Ausreißer-Chip die Karte; ohne Kopf kein Pfeil.
        val collapsible = card.optBoolean("collapsible", false) && card.optBoolean("show_header", true)
        val foldEntity = M3.str(card, "collapse_state_entity")
        val foldKey = "m3fold:climate-overview:" + (M3.str(card, "name") ?: "")
        val prefs = ctx.getSharedPreferences("m3", Context.MODE_PRIVATE)
        var folded = collapsible && (foldEntity?.let { p.state(it)?.state == "on" }
            ?: prefs.getBoolean(foldKey, card.optBoolean("default_collapsed", false)))
        render = render@{
            f.removeAllViews()
            val ts = tiles()
            fetchTrend(ts)
            val valid = ts.mapNotNull { it.temp }
            val avg = if (valid.isEmpty()) null else valid.average()
            val avgT = avg?.let { "${f1(it)} $unit" } ?: "—"
            val sub = if (ts.isEmpty() && searching) "" else if (ts.isEmpty()) M3.t(ctx, "climate_overview_empty") else if (ts.size == 1) M3.t(ctx, "climate_overview_subtitle_one", "temp" to avgT)
                else M3.t(ctx, "climate_overview_subtitle", "n" to ts.size, "temp" to avgT)
            if (card.optBoolean("show_header", true)) {
                val header = M3Header(ctx)
                val accent = M3.color(card.opt("accent_color")) ?: C.TEXT
                header.bind(M3.str(card, "icon") ?: "mdi:thermometer", accent, 12f, M3.str(card, "name") ?: M3.t(ctx, "climate_overview_default_name"), sub)
                if (card.optBoolean("show_outlier_chip", true)) {
                    var best: Pair<Tile, Boolean>? = null; var dev = -1.0
                    for (t in ts) { val v = t.temp ?: continue
                        if (v < tCool && tCool - v > dev) { dev = tCool - v; best = t to true } else if (v >= tComf && v - tComf > dev) { dev = v - tComf; best = t to false } }
                    best?.let { (t, cold) ->
                        val bg = M3.tint(t.color, 18f); val fg = M3.ink(t.color, bg, 4.5)
                        header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                            addView(IconView(ctx, 16, false).apply { set(if (cold) "mdi:snowflake" else "mdi:fire", fg, false) })
                            addView(M3.text(ctx, 13f, 700, fg).apply { text = "${t.name} ${f1(t.temp!!)}°"; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = ctx.dpi(124) },
                                LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
                            setOnClickListener { M3DetailSheet.open(p, card, t.tap) } }, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
                    }
                }
                if (collapsible) header.right.addView(M3Button(ctx, 22f, 14f) {
                    folded = !folded
                    if (foldEntity != null) p.callEntity("input_boolean.turn_${if (folded) "on" else "off"}", foldEntity)
                    else if (card.optString("collapse_memory", "device") == "device") prefs.edit().putBoolean(foldKey, folded).apply()
                    render() }.apply { bind(M3.tint(accent, 7f), accent, "mdi:chevron-down"); icon.rotation = if (folded) 0f else 180f
                        contentDescription = M3.str(card, "name") ?: "" },
                    LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(8) })
                f.add(header)
            }
            if (folded) return@render
            if (ts.isEmpty() && searching) { f.add(android.view.View(ctx), M3.lp(h = ctx.dpi(56))); return@render }
            if (ts.isEmpty()) { f.add(M3.text(ctx, 13f, 400, sec).apply { text = M3.t(ctx, "climate_overview_empty"); gravity = Gravity.CENTER; alpha = 0.6f; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)) }); return@render }
            val maxV = card.optInt("max_visible", 0)
            val vis = if (maxV > 0 && !showAll) ts.take(maxV) else ts
            val hidden = if (maxV > 0) max(0, ts.size - maxV) else 0
            val grid = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(104))
            val tapA = card.optJSONObject("tap_action") ?: if (card.optString("tile_tap_action") == "thermostat") null else null
            // group_by_floor (m3-cards 2.18): Überschrift je Etage, Räume darunter in Kartenreihenfolge
            val groups = if (M3.bool(card, "group_by_floor", false)) M3AreaFloor.groupByFloor(vis) { t -> if (t.key.startsWith("area:")) t.key.removePrefix("area:") else Registry.areaIdOf(t.entity) } else listOf(null to vis)
            for ((gName, gItems) in groups) { if (groups.size > 1) grid.addView(M3AreaFloor.heading(ctx, gName, sec).apply { tag = M3Flow.FULL })
            for (t in gItems) {
                val bg = M3.tint(t.color, 12f); val ink = M3.ink(t.color, bg, 3.0)
                val tile = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = M3.rounded(bg, 18f, ctx); setPadding(ctx.dpi(9), ctx.dpi(11), ctx.dpi(9), ctx.dpi(11))
                    alpha = if (t.tempUnavail) 0.4f else 1f }
                tile.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(20)
                    addView(IconView(ctx, 13, false).apply { set(t.icon, ink, false) })
                    addView(M3.text(ctx, 10f, 400).apply { text = t.name; alpha = 0.7f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(4) })
                    if (card.optBoolean("show_mold_warning") && t.hum != null && t.temp != null && t.hum > 65 && t.temp < 18)
                        addView(IconView(ctx, 11, false).apply { set("mdi:water-alert-outline", M3.SOLAR, false) }) })
                tile.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(0, ctx.dpi(8), 0, ctx.dpi(8))
                    if (t.tempUnavail || t.temp == null) addView(M3.text(ctx, 21f, 700, ink).apply { text = M3.t(ctx, "climate_overview_unavailable") })
                    else {
                        addView(M3.text(ctx, 21f, 700, ink).apply { text = f1(t.temp) })
                        addView(M3.text(ctx, 11f, 500, ink).apply { text = unit }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(1); bottomMargin = ctx.dpi(3) })
                        if (card.optBoolean("show_trend")) trend[t.entity]?.let { old -> val dlt = t.temp - old
                            if (abs(dlt) > 0.5) addView(IconView(ctx, 12, false).apply { set(if (dlt > 0) "mdi:arrow-up-thin" else "mdi:arrow-down-thin", ink, false); alpha = 0.8f },
                                LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2); bottomMargin = ctx.dpi(5) }) }
                    } }, M3.lp().apply { topMargin = ctx.dpi(4) })
                tile.addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
                if (t.hasHum) {
                    val out = t.hum != null && (t.hum < humR.first || t.hum > humR.second)
                    val hc = if (out) warnC else C.TEXT
                    val hr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; alpha = if (out) 1f else 0.55f
                        addView(IconView(ctx, 11, false).apply { set("mdi:water-outline", hc, false) })
                        addView(M3.text(ctx, 10f, 500, hc).apply { text = if (t.humUnavail || t.hum == null) M3.t(ctx, "climate_overview_unavailable") else "${t.hum.roundToInt()} %" },
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(3) })
                        if (card.optBoolean("show_humidity_trend") && t.hum != null) t.humEntity?.let { trend[it] }?.let { old -> val dlt = t.hum - old
                            if (abs(dlt) > 5) addView(IconView(ctx, 11, false).apply { set(if (dlt > 0) "mdi:arrow-up-thin" else "mdi:arrow-down-thin", hc, false) }) } }
                    val humTap = card.optJSONObject("humidity_tap_action")
                    if (t.humOwn && humTap?.optString("action") != "none") {
                        hr.setPadding(ctx.dpi(9), ctx.dpi(7), ctx.dpi(9), ctx.dpi(11))
                        hr.setOnClickListener { M3.run(p, humTap, t.humEntity, JSONObject().put("action", "more-info"), card = card) }
                        tile.setPadding(ctx.dpi(9), ctx.dpi(11), ctx.dpi(9), 0)
                        tile.addView(hr, M3.lp().apply { topMargin = ctx.dpi(-3); marginStart = -ctx.dpi(9); marginEnd = -ctx.dpi(9) })
                    } else tile.addView(hr, M3.lp().apply { topMargin = ctx.dpi(4) })
                }
                // Halten: hold_action, Standard popup (climate-overview _popupConfig: dieselbe Karte auf den Raum eingeschränkt)
                tile.setOnLongClickListener {
                    val holdA = card.optJSONObject("hold_action")
                    if (holdA != null && holdA.optString("action") != "popup") M3.run(p, holdA, t.tap, null, card = card)
                    else {
                        val pop = card.optJSONObject("popup") ?: JSONObject()
                        val sc = JSONObject(card.toString())
                        for (k in listOf("double_tap_action", "popup", "include_area", "exclude_area", "include_floor", "exclude_floor", "group_by_floor", "rooms", "include_entities")) sc.remove(k)
                        val room = JSONObject().put("name", t.name).put("temperature_entity", t.entity)
                        t.humEntity?.let { room.put("humidity_entity", it) }; t.climate?.let { room.put("climate_entity", it) }
                        sc.put("rooms", JSONArray().put(room)).put("auto_discover", false).put("sort", pop.optString("sort").ifEmpty { "name" })
                            .put("show_header", pop.optBoolean("show_header", true)).put("hold_action", JSONObject().put("action", "more-info"))
                            .put("glass_background", false).put("type", "custom:m3-climate-overview-card")
                        M3CardPopup.openScoped(p, card, t.name, sc, t.tap, mapOf("entity_id" to t.tap, "temperature_entity" to t.entity,
                            "humidity_entity" to t.humEntity, "name" to t.name, "area_id" to null, "device_id" to null))
                    }
                    true
                }
                tile.setOnClickListener {
                    if (tapA == null && card.optString("tile_tap_action") == "thermostat" && t.climate != null) M3DetailSheet.open(p, card, t.climate)
                    else M3.run(p, tapA, t.tap, JSONObject().put("action", "more-info"), card = card)
                }
                grid.addView(tile)
            } }
            f.add(grid)
            if (hidden > 0) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                background = M3.rounded(M3.tint(C.TEXT, 6f), 14f, ctx)
                addView(M3.text(ctx, 13f, 400, sec).apply { text = if (showAll) M3.t(ctx, "climate_overview_show_less") else M3.t(ctx, "climate_overview_show_more", "n" to hidden) })
                addView(IconView(ctx, 18, false).apply { set(if (showAll) "mdi:chevron-up" else "mdi:chevron-down", sec, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                setOnClickListener { showAll = !showAll; render() }
                }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
            // Vergleichsskala
            val withV = ts.filter { it.temp != null }
            if (card.optBoolean("show_scale", true) && withV.size >= 2) {
                val vals = withV.map { it.temp!! }
                var lo = floor(vals.min()); var hi = ceil(vals.max())
                if (hi - lo < 8) { val mid = (lo + hi) / 2; lo = floor(mid - 4); hi = ceil(mid + 4) }
                if (card.has("scale_min")) lo = card.optDouble("scale_min"); if (card.has("scale_max")) hi = card.optDouble("scale_max")
                if (hi <= lo) hi = lo + 8
                val sorted = withV.sortedBy { it.temp }
                val sec2 = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                sec2.addView(M3.text(ctx, 13f, 500).apply { text = M3.t(ctx, "climate_overview_compare") })
                sec2.addView(Scale(ctx).apply { pts = sorted.map { Triple(((it.temp!! - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f), it.name, it.color) }
                    labels = card.optBoolean("show_scale_labels", true); text = C.TEXT; ring = M3.surface
                    onTap = { i -> M3DetailSheet.open(p, card, sorted[i].tap) } }, M3.lp().apply { topMargin = ctx.dpi(8) })
                sec2.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; alpha = 0.55f
                    addView(M3.text(ctx, 11f, 400, sec).apply { text = "${f1(lo)} $unit" }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(M3.text(ctx, 11f, 400, sec).apply { text = "${f1(hi)} $unit" }) }, M3.lp().apply { topMargin = ctx.dpi(2) })
                f.add(sec2, M3.lp().apply { topMargin = ctx.dpi(4) })
            }
        }
        val myRender = { render() }
        val bound = HashSet<String>()
        fun ids(): List<String> = if (manual.isNotEmpty()) manual.flatMap { listOfNotNull(M3.str(it, "temperature_entity"), M3.str(it, "humidity_entity"), M3.str(it, "climate_entity")) }
            else discovered.flatMap { listOfNotNull(it.temp, it.hum, it.climate) }
        fun bindAll() { for (id in ids()) if (bound.add(id)) p.bind(id) { myRender() } }
        if (auto || card.optString("tile_tap_action") == "thermostat") discover(p, f, card) { r -> discovered = r; searching = false; bindAll(); myRender() }
        if (collapsible && foldEntity != null) p.bind(foldEntity) { val c = p.state(foldEntity)?.state == "on"; if (c != folded) { folded = c; myRender() } }
        bindAll(); render()
        return f
    }
}
