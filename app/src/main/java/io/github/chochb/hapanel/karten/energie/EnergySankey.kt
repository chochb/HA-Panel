package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * hui-energy-sankey-card (Tageswerte): Knoten wie HA – Quellen (Netz, PV, Batterie), Zuhause, Bereiche, Geräte (mit
 * included_in_stat als weitere Ebenen), „Andere“ für Kleinverbraucher je Elternteil (< 0,1 % des Verbrauchs) und
 * „Nicht erfasster Verbrauch“; Darstellung wie ha-sankey-chart (ECharts sankey, layoutIterations 0): Knotendicke 15,
 * Abstand 6, Bänder mit Verlauf (0,4), Beschriftung unten (senkrecht) bzw. rechts. Senkrecht bei layout vertical oder
 * schmaler Ansicht (< 870 dp). Etagen per config/floor_registry/list. Offen: max_devices-Grenze nur grob,
 * show_values, Tippen auf Knoten.
 */
object EnergySankeyCardType : CardType {
    override val types = setOf("energy-sankey")
    override val specs = mapOf("energy-sankey" to """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values"],
        "superfluous": ["collection_key"],
        "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}}}""")
    // getGridOptions: 12 Spalten, 6 Zeilen (mind. 6 × 2); im Raster füllt die Karte die Zeilen (is-grid: height 100 %)
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 6)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    /**
     * Geräte-, Bereichs- und Etagenknoten (buildSankeyDeviceNodes + buildSankeyLayout). devs: device_consumption,
     * statKey: stat_consumption bzw. stat_rate, values: Wert je Statistik/Entität, home: Wert des Wurzelknotens.
     */
    internal fun layoutDevices(p: Panel, card: JSONObject, nodes: ArrayList<SankeyView.Node>, links: ArrayList<SankeyView.Link>,
                               devs0: List<JSONObject>, statKey: String, values0: Map<String, Double>, home: Double,
                               floors: Map<String, JSONObject>?, primary: Int, unavailable: Int, de: Boolean) {
        val devs = devs0.filter { it.optString(statKey).isNotEmpty() }
        val values = devs.associate { it.optString(statKey) to (values0[it.optString(statKey)] ?: 0.0) }
        // Geräte (buildSankeyDeviceNodes, vereinfacht)
        val minT = home * 0.001
        val byStat = devs.associateBy { it.optString(statKey) }
        val rendered = values.filter { it.value >= minT }.keys.toMutableSet()
        val maxDev = card.optInt("max_devices", 20)
        // über der Grenze: kleinste zuerst zu „Andere“
        if (rendered.size > maxDev) rendered.sortedBy { values[it] }.take(rendered.size - maxDev).forEach { rendered -= it }
        fun effParent(inc: String?): String? { var cur = inc; var hops = 0
            while (cur != null && hops++ < devs.size) { if (cur in rendered) return cur; cur = byStat[cur]?.optString("included_in_stat")?.ifEmpty { null }?.let { inc -> devs0.firstOrNull { it.optString("stat_consumption") == inc }?.optString(statKey)?.ifEmpty { null } ?: inc } }
            return null }
        val devNodes = ArrayList<SankeyView.Node>(); val parentOf = LinkedHashMap<String, String>()
        var untracked = home
        val small = LinkedHashMap<String, MutableList<Pair<String, Int>>>()
        devs.forEachIndexed { i, dvc ->
            val id = dvc.optString(statKey); val v = values[id] ?: 0.0
            val par = effParent(dvc.optString("included_in_stat").ifEmpty { null }?.let { inc -> devs0.firstOrNull { it.optString("stat_consumption") == inc }?.optString(statKey)?.ifEmpty { null } ?: inc })
            if (id !in rendered) { small.getOrPut(par ?: "home") { mutableListOf() } += id to i; return@forEachIndexed }
            val name = Energy.label(p, id, dvc.optString("name"))
            devNodes += SankeyView.Node(id, name, v, StatsUtil.color(i), 4)
            if (par != null) { parentOf[id] = par; links += SankeyView.Link(par, id, null) } else untracked -= v
        }
        small.forEach { (par, list) ->
            val tot = list.sumOf { values[it.first] ?: 0.0 }; if (tot <= 0) return@forEach
            if (list.size == 1) { val (id, i) = list[0]; val dvc = byStat[id]!!
                val name = Energy.label(p, id, dvc.optString("name"))
                devNodes += SankeyView.Node(id, name, tot, StatsUtil.color(i), 4)
                if (par != "home") { parentOf[id] = par; links += SankeyView.Link(par, id, null) } else untracked -= tot
            } else {
                val oid = "other_$par"
                devNodes += SankeyView.Node(oid, if (de) "Andere" else "Other", tot, unavailable, 4)
                if (par != "home") { parentOf[oid] = par; links += SankeyView.Link(par, oid, null) } else untracked -= tot
            }
        }
        // nicht erfasst je Elterngerät
        parentOf.values.toSet().forEach { pid -> val pn = devNodes.firstOrNull { it.id == pid } ?: return@forEach
            val rest = pn.value - devNodes.filter { parentOf[it.id] == pid }.sumOf { it.value }
            if (rest > 0) { val uid = "untracked_$pid"; devNodes += SankeyView.Node(uid, if (de) "Nicht erfasster Verbrauch" else "Untracked consumption", rest, unavailable, 4)
                parentOf[uid] = pid; links += SankeyView.Link(pid, uid, rest) } }
        // Bereiche (ohne Etagen): Reihenfolge wie HA (Bereiche ohne Etage vorn eingefügt)
        val top = devNodes.filter { it.id !in parentOf }
        val byArea = card.optBoolean("group_by_area", true); val byFloor = card.optBoolean("group_by_floor", true)
        if (byArea || byFloor) {
            val areaDevs = LinkedHashMap<String, MutableList<SankeyView.Node>>().apply { put("no_area", mutableListOf()) }
            val floorAreas = LinkedHashMap<String, MutableList<String>>().apply { put("no_floor", mutableListOf("no_area")) }
            val floorVal = HashMap<String, Double>()
            top.forEach { n -> val aid = if (n.id.contains('.')) Registry.areaIdOf(n.id) else null
                if (aid == null) { areaDevs["no_area"]!! += n; return@forEach }
                areaDevs.getOrPut(aid) { mutableListOf() } += n
                val fid = Registry.areaEntry(aid)?.optString("floor_id")?.takeIf { it.isNotEmpty() && it != "null" && floors?.containsKey(it) == true }
                if (fid != null) { floorVal[fid] = (floorVal[fid] ?: 0.0) + n.value; val l = floorAreas.getOrPut(fid) { mutableListOf() }; if (aid !in l) l += aid }
                else { val l = floorAreas["no_floor"]!!; if (aid !in l) l.add(0, aid) } }
            floorAreas.keys.sortedByDescending { floors?.get(it)?.let { f -> if (f.isNull("level")) Int.MIN_VALUE else f.optInt("level") } ?: Int.MIN_VALUE }.forEach { fid ->
                var fnode = "home"
                if (fid != "no_floor" && byFloor) { fnode = "floor_$fid"
                    nodes += SankeyView.Node(fnode, floors?.get(fid)?.optString("name") ?: fid, floorVal[fid] ?: 0.0, primary, 2)
                    links += SankeyView.Link("home", fnode, null) }
                floorAreas[fid]!!.forEach { aid -> val list = areaDevs[aid] ?: return@forEach
                    var target = fnode
                    if (aid != "no_area" && byArea) { target = "area_$aid"; val v = list.sumOf { it.value }
                        nodes += SankeyView.Node(target, Registry.areaName(aid) ?: aid, v, primary, 3)
                        links += SankeyView.Link(fnode, target, v) }
                    list.forEach { links += SankeyView.Link(target, it.id, it.value) } }
            }
        } else top.forEach { links += SankeyView.Link("home", it.id, it.value) }
        // Geräteebenen: Eltern zuerst (getSankeyDeviceSections)
        var remaining = devNodes.toList(); var links2 = parentOf.toMap(); var level = 4
        while (true) {
            val parents = links2.values.toSet()
            val parentSec = remaining.filter { it.id in parents && it.id !in links2 }
            if (parentSec.isEmpty()) { remaining.forEach { nodes += it.copy(index = level) }; break }
            parentSec.forEach { nodes += it.copy(index = level) }
            level++
            remaining = remaining.filter { it !in parentSec }
            links2 = links2.filter { (_, par) -> parentSec.none { it.id == par } }
        }
        if (untracked > 0) { nodes += SankeyView.Node("untracked", if (de) "Nicht erfasster Verbrauch" else "Untracked consumption", untracked, unavailable, level)
            links += SankeyView.Link("home", "untracked", untracked) }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val wDp = ctx.resources.displayMetrics.let { it.widthPixels / it.density }
        val vertical = card.optString("layout") == "vertical" || (card.optString("layout") != "horizontal" && wDp < 870)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        title?.let { root.addView(cardHeader(ctx, it)) }
        val chart = SankeyView(ctx, vertical)
        // ha-card 500 (senkrecht) bzw. 400 hoch, .card-content padding 16 (unter dem Kopf oben 0)
        val headerH = if (title != null) 76 else 0
        chart.autoH = ctx.dpi((if (vertical) 500 else 400) - headerH - (if (title != null) 16 else 32))
        root.addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(ctx.dpi(16), if (title != null) -ctx.dpi(9) else ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) })
        val primary = Theme.color(arrayOf("primary-color"), C.PRIMARY)
        val unavailable = Theme.color("state-unavailable-color", 0xFF696969.toInt())
        var tries = 0
        var cfgTried = false
        var floors: Map<String, JSONObject>? = null
        fun load() {
            EnergyData.load(p) { d ->
                if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                Energy.prefs(p) { prefs ->
                    val c = p.client ?: return@prefs
                    if (floors == null) { c.request(JSONObject().put("type", "config/floor_registry/list")) { ok, m ->
                        floors = if (ok) m.optJSONArray("result")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.associateBy { it.optString("floor_id") } } ?: emptyMap() else emptyMap()
                        root.post { load() } }; return@prefs }
                    if (Registry.locationName() == null && !cfgTried) { cfgTried = true; Registry.ensureConfig(c) { root.post { load() } }; return@prefs }
                    val src = Energy.sources(prefs ?: return@prefs)
                    val devs = prefs.optJSONArray("device_consumption")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                    val start = EnergyData.dayStart()
                    c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                        .put("end_time", StatsUtil.iso(EnergyData.periodEnd())).put("statistic_ids", JSONArray(devs.map { it.optString("stat_consumption") }))
                        .put("period", EnergyData.statPeriod()).put("units", JSONObject().put("energy", "kWh")).put("types", JSONArray().put("change"))) { ok, msg ->
                        val res = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                        fun dv(id: String): Double { val a = res.optJSONArray(id) ?: return 0.0
                            return (0 until a.length()).sumOf { a.optJSONObject(it)?.optDouble("change", 0.0)?.takeIf { v -> !v.isNaN() } ?: 0.0 } }
                        val cons = EnergyData.consumption(d).total
                        val nodes = ArrayList<SankeyView.Node>(); val links = ArrayList<SankeyView.Link>()
                        val home = max(0.0, cons.getValue("used_total"))
                        val homeName = src.firstOrNull { it.optString("type") == "home" }?.optString("name")?.ifEmpty { null }
                            ?: Registry.locationName() ?: (if (de) "Zuhause" else "Home")
                        nodes += SankeyView.Node("home", homeName, home, primary, 1)
                        val has = { t: String -> src.any { it.optString("type") == t } }
                        if (has("battery")) {
                            nodes += SankeyView.Node("battery", if (de) "Batterie" else "Battery", d.total["from_battery"] ?: 0.0, Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt()), 0)
                            links += SankeyView.Link("battery", "home", cons.getValue("used_battery"))
                            nodes += SankeyView.Node("battery_in", if (de) "Batterie" else "Battery", d.total["to_battery"] ?: 0.0, Theme.color("energy-battery-in-color", 0xFFF06292.toInt()), 1)
                            if (cons.getValue("grid_to_battery") > 0) links += SankeyView.Link("grid", "battery_in", cons.getValue("grid_to_battery"))
                            if (cons.getValue("solar_to_battery") > 0) links += SankeyView.Link("solar", "battery_in", cons.getValue("solar_to_battery"))
                        }
                        if (has("grid")) {
                            nodes += SankeyView.Node("grid", if (de) "Netz" else "Grid", d.total["from_grid"] ?: 0.0, Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt()), 0)
                            links += SankeyView.Link("grid", "home", cons.getValue("used_grid"))
                        }
                        if (has("solar")) {
                            nodes += SankeyView.Node("solar", if (de) "PV" else "Solar", d.total["solar"] ?: 0.0, Theme.color("energy-solar-color", 0xFFFF9800.toInt()), 0)
                            links += SankeyView.Link("solar", "home", cons.getValue("used_solar"))
                        }
                        if (src.any { it.optString("type") == "grid" && it.optString("stat_energy_to").isNotEmpty() }) {
                            nodes += SankeyView.Node("grid_return", if (de) "Netz" else "Grid", d.total["to_grid"] ?: 0.0,
                                Theme.color("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt()), 1)
                            if (cons.getValue("battery_to_grid") > 0) links += SankeyView.Link("battery", "grid_return", cons.getValue("battery_to_grid"))
                            if (cons.getValue("solar_to_grid") > 0) links += SankeyView.Link("solar", "grid_return", cons.getValue("solar_to_grid"))
                        }
                        layoutDevices(p, card, nodes, links, devs, "stat_consumption", devs.associate { it.optString("stat_consumption") to dv(it.optString("stat_consumption")) },
                            home, floors, primary, unavailable, de)
                        chart.post { chart.set(nodes, links) }
                    }
                }
            }
        }
        StatsUtil.every(root, 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}

@SuppressLint("ViewConstructor")
class SankeyView(ctx: Context, private val vertical: Boolean) : View(ctx) {
    data class Node(val id: String, val label: String, val value: Double, val color: Int, val index: Int)
    class Link(val source: String, val target: String, val value: Double?)
    private class PLink(val s: Node, val t: Node, val v: Double)

    private var nodes = listOf<Node>()
    private var links = listOf<PLink>()
    private var depthOf = mapOf<Int, Int>()
    /** Höhe ohne feste Vorgabe (Masonry): ha-card 500 bzw. 400. */
    var autoH = 0
    override fun onMeasure(w: Int, h: Int) {
        val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else autoH
        setMeasuredDimension(MeasureSpec.getSize(w), hh)
    }
    private val dp = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)

    fun set(n: List<Node>, l: List<Link>) {
        val f = n.filter { it.value > 0 }
        // _processLinks: fehlende Werte aus der Restkapazität, höchstens Rest von Quelle und Ziel
        val inA = HashMap<String, Double>(); val outA = HashMap<String, Double>(); val out = ArrayList<PLink>()
        for (lk in l) {
            val s = f.firstOrNull { it.id == lk.source } ?: continue; val t = f.firstOrNull { it.id == lk.target } ?: continue
            val sr = s.value - (outA[s.id] ?: 0.0); val tr = t.value - (inA[t.id] ?: 0.0)
            val v = min(lk.value ?: sr, min(sr, tr))
            inA[t.id] = (inA[t.id] ?: 0.0) + v; outA[s.id] = (outA[s.id] ?: 0.0) + v
            if (v > 0) out += PLink(s, t, v)
        }
        // Reihen nach index; innerhalb nach Position der Eltern in der vorigen Reihe, Waisen ans Ende
        val idx = f.map { it.index }.distinct().sorted()
        val sections = ArrayList<List<Node>>()
        idx.forEach { i ->
            val row = f.filter { it.index == i }
            sections += if (sections.isEmpty()) row else {
                val prev = sections.flatten()
                row.sortedBy { nd -> val ps = out.filter { it.t.id == nd.id }.map { pl -> prev.indexOfFirst { it.id == pl.s.id } }.filter { it >= 0 }
                    if (ps.isEmpty()) Int.MAX_VALUE else ps.average().toInt() }
            }
        }
        message = if (f.isEmpty()) emptyText ?: (if (I18n.de) "Für diesen Zeitraum liegen keine Daten vor." else "There is no data for this period.") else null
        nodes = sections.flatten(); links = out; depthOf = idx.withIndex().associate { it.value to it.index }
        invalidate()
    }

    /** Hinweis ohne Daten (no_data_period), 14 links oben wie Karteninhalt. */
    var message: String? = null; set(v) { field = v; invalidate() }
    /** eigener Hinweis ohne Daten (water-flow-sankey: no_data) */
    var emptyText: String? = null

    override fun onDraw(c: Canvas) {
        message?.let { m -> txt.color = C.TEXT; txt.textSize = 14 * dp
            @Suppress("DEPRECATION")
            val l = android.text.StaticLayout(m, txt, width.coerceAtLeast(1), android.text.Layout.Alignment.ALIGN_NORMAL, 1f, 22 * dp - txt.fontSpacing, false)
            c.save(); c.translate(0f, 1 * dp); l.draw(c); c.restore(); return }
        if (nodes.isEmpty()) return
        val gap = 6 * dp; val thick = 15 * dp; val m = 5 * dp
        val depths = depthOf.size
        val sectionW = width.toFloat() / depths
        val labelSpace = sectionW - 30 * dp - 5 * dp
        val breadth = if (vertical) width - 2 * m else height - 2 * m
        // senkrecht: unten 25 für Beschriftungen + ~27 (HA-Messung X2 22.11.2026, Zeilenabstand der Knoten)
        val depthLen = if (vertical) height - 52 * dp else width - (labelSpace + 5 * dp)
        val rows = nodes.groupBy { depthOf[it.index]!! }
        val ky = rows.values.minOf { r -> ((breadth - (r.size - 1) * gap) / r.sumOf { it.value }).toFloat() }
        val pos = HashMap<String, RectF>()
        rows.forEach { (dep, r) ->
            val total = r.sumOf { it.value }.toFloat() * ky + (r.size - 1) * gap
            var b = (breadth - total) / 2 + m
            val d0 = if (depths > 1) dep * (depthLen - thick) / (depths - 1) else 0f
            r.forEach { nd -> val size = (nd.value * ky).toFloat()
                pos[nd.id] = if (vertical) RectF(b, d0, b + size, d0 + thick) else RectF(d0, b, d0 + thick, b + size)
                b += size + gap }
        }
        // Bänder: Abgänge nach Zielposition, Zugänge nach Quellposition gestapelt
        val outOff = HashMap<String, Float>(); val inOff = HashMap<String, Float>()
        val ordered = links.sortedWith(compareBy({ if (vertical) pos[it.s.id]!!.left else pos[it.s.id]!!.top }, { if (vertical) pos[it.t.id]!!.left else pos[it.t.id]!!.top }))
        for (lk in ordered) {
            val sr = pos[lk.s.id]!!; val tr = pos[lk.t.id]!!; val w = (lk.v * ky).toFloat()
            val so = outOff[lk.s.id] ?: 0f; val to = inOff[lk.t.id] ?: 0f
            outOff[lk.s.id] = so + w; inOff[lk.t.id] = to + w
            val path = Path()
            if (vertical) {
                val x0 = sr.left + so; val y0 = sr.bottom; val x1 = tr.left + to; val y1 = tr.top; val my = (y0 + y1) / 2
                path.moveTo(x0, y0); path.cubicTo(x0, my, x1, my, x1, y1); path.lineTo(x1 + w, y1); path.cubicTo(x1 + w, my, x0 + w, my, x0 + w, y0); path.close()
                fill.shader = LinearGradient(0f, y0, 0f, y1, HaUi.alpha(lk.s.color, 0.4f), HaUi.alpha(lk.t.color, 0.4f), Shader.TileMode.CLAMP)
            } else {
                val y0 = sr.top + so; val x0 = sr.right; val y1 = tr.top + to; val x1 = tr.left; val mx = (x0 + x1) / 2
                path.moveTo(x0, y0); path.cubicTo(mx, y0, mx, y1, x1, y1); path.lineTo(x1, y1 + w); path.cubicTo(mx, y1 + w, mx, y0 + w, x0, y0 + w); path.close()
                fill.shader = LinearGradient(x0, 0f, x1, 0f, HaUi.alpha(lk.s.color, 0.4f), HaUi.alpha(lk.t.color, 0.4f), Shader.TileMode.CLAMP)
            }
            c.drawPath(path, fill)
        }
        fill.shader = null
        for (nd in nodes) { val r = pos[nd.id] ?: continue; fill.color = nd.color; c.drawRect(r, fill) }
        // Beschriftungen: senkrecht unter dem Knoten, Schrift ≤ 12 so, dass das längste Wort passt; waagerecht rechts daneben
        txt.color = C.TEXT
        for (nd in nodes) {
            val r = pos[nd.id] ?: continue
            if (vertical) {
                val avail = r.width() + 6 * dp
                txt.textSize = 12 * dp
                val longest = nd.label.split(' ', '\n').filter { it.isNotEmpty() }.maxByOrNull { txt.measureText(it) } ?: continue
                val fs = min(12 * dp, (avail - 5 * dp).coerceAtLeast(1f) / txt.measureText(longest).coerceAtLeast(1f) * 12 * dp)
                if (fs < 1.5f * dp) continue
                txt.textSize = fs
                @Suppress("DEPRECATION")
                val layout = android.text.StaticLayout(nd.label, txt, (avail - 5 * dp).toInt().coerceAtLeast(1), android.text.Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
                c.save(); c.translate(r.centerX() - layout.width / 2f, r.bottom + 3 * dp)
                c.clipRect(0f, 0f, layout.width.toFloat(), (height - r.bottom - 3 * dp))
                layout.draw(c); c.restore()
            } else {
                txt.textSize = 12 * dp
                val availH = r.height() + 8 * dp
                var fs = 12 * dp
                if (txt.fontSpacing > availH) fs = max(1f, 12 * dp * availH / txt.fontSpacing)
                if (fs < 1.5f * dp) continue
                txt.textSize = fs
                val t = android.text.TextUtils.ellipsize(nd.label, txt, labelSpace, android.text.TextUtils.TruncateAt.END).toString()
                c.drawText(t, r.right + 5 * dp, r.centerY() - (txt.descent() + txt.ascent()) / 2, txt)
            }
        }
    }
}

/**
 * hui-power-sankey-card: wie energy-sankey mit aktueller Leistung (stat_rate der Quellen und Geräte, _computePowerData),
 * live über eigene Abos (höchstens alle 2 s neu gezeichnet).
 */
object PowerSankeyCardType : CardType {
    override val types = setOf("power-sankey")
    override val specs = mapOf("power-sankey" to """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values"],
        "superfluous": ["collection_key"], "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 6)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val wDp = ctx.resources.displayMetrics.let { it.widthPixels / it.density }
        val vertical = card.optString("layout") == "vertical" || (card.optString("layout") != "horizontal" && wDp < 870)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        title?.let { root.addView(cardHeader(ctx, it)) }
        val chart = SankeyView(ctx, vertical)
        chart.autoH = ctx.dpi((if (vertical) 500 else 400) - (if (title != null) 76 else 0) - (if (title != null) 16 else 32))
        root.addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(ctx.dpi(16), if (title != null) -ctx.dpi(9) else ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) })
        val primary = Theme.color(arrayOf("primary-color"), C.PRIMARY)
        val unavailable = Theme.color("state-unavailable-color", 0xFF696969.toInt())
        var floors: Map<String, JSONObject>? = null
        var bound = false
        var pending = false
        fun build(prefs: JSONObject) {
            pending = false
            val src = Energy.sources(prefs)
            val devs = prefs.optJSONArray("device_consumption")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
            fun pw(id: String?) = id?.let { Energy.power(p, it) } ?: 0.0
            val solar = src.filter { it.optString("type") == "solar" }.sumOf { max(0.0, pw(it.optString("stat_rate").ifEmpty { null })) }
            var fromGrid = 0.0; var toGrid = 0.0
            src.filter { it.optString("type") == "grid" }.forEach { val v = pw(it.optString("stat_rate").ifEmpty { null }); if (v > 0) fromGrid += v else if (v < 0) toGrid -= v }
            val netBat = src.filter { it.optString("type") == "battery" }.sumOf { pw(it.optString("stat_rate").ifEmpty { null }) }
            val fromBat = max(0.0, netBat); val toBat = max(0.0, -netBat)
            val homeRate = src.firstOrNull { it.optString("type") == "home" && it.optString("stat_rate").isNotEmpty() }?.optString("stat_rate")
            val r = EnergyData.single(fromGrid, toGrid, solar, toBat, fromBat)
            val used = max(0.0, homeRate?.let { Energy.power(p, it) } ?: r.getValue("used_total"))
            val nodes = ArrayList<SankeyView.Node>(); val links = ArrayList<SankeyView.Link>()
            nodes += SankeyView.Node("home", src.firstOrNull { it.optString("type") == "home" }?.optString("name")?.ifEmpty { null } ?: Registry.locationName() ?: "Home", used, primary, 1)
            nodes += SankeyView.Node("battery", if (de) "Batterie" else "Battery", fromBat, Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt()), 0)
            links += SankeyView.Link("battery", "home", r.getValue("used_battery"))
            nodes += SankeyView.Node("battery_in", if (de) "Batterie" else "Battery", toBat, Theme.color("energy-battery-in-color", 0xFFF06292.toInt()), 1)
            links += SankeyView.Link("grid", "battery_in", r.getValue("grid_to_battery")); links += SankeyView.Link("solar", "battery_in", r.getValue("solar_to_battery"))
            nodes += SankeyView.Node("grid", if (de) "Netz" else "Grid", fromGrid, Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt()), 0)
            links += SankeyView.Link("grid", "home", r.getValue("used_grid"))
            nodes += SankeyView.Node("solar", if (de) "PV" else "Solar", solar, Theme.color("energy-solar-color", 0xFFFF9800.toInt()), 0)
            links += SankeyView.Link("solar", "home", r.getValue("used_solar"))
            nodes += SankeyView.Node("grid_return", if (de) "Netz" else "Grid", toGrid, Theme.color("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt()), 1)
            links += SankeyView.Link("battery", "grid_return", r.getValue("battery_to_grid")); links += SankeyView.Link("solar", "grid_return", r.getValue("solar_to_grid"))
            EnergySankeyCardType.layoutDevices(p, card, nodes, links, devs, "stat_rate",
                devs.mapNotNull { it.optString("stat_rate").ifEmpty { null } }.associateWith { max(0.0, pw(it)) }, used, floors, primary, unavailable, de)
            chart.set(nodes, links)
        }
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                if (prefs == null) { root.postDelayed({ load() }, 2000); return@prefs }
                if (floors == null) { c.request(JSONObject().put("type", "config/floor_registry/list")) { ok, m ->
                    floors = if (ok) m.optJSONArray("result")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.associateBy { it.optString("floor_id") } } ?: emptyMap() else emptyMap()
                    root.post { load() } }; return@prefs }
                if (!bound) {
                    bound = true
                    val ids = (Energy.sources(prefs).mapNotNull { it.optString("stat_rate").ifEmpty { null } } +
                        (prefs.optJSONArray("device_consumption")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("stat_rate")?.ifEmpty { null } } } ?: emptyList())).distinct()
                    // Leistungsentitäten stehen nicht im Dashboard: eigene Abos; Neuzeichnen gebündelt
                    ids.forEach { id -> if (p.state(id) == null) p.subscription { cl -> cl.watch(id) {} }
                        p.bind(id) { if (!pending) { pending = true; root.postDelayed({ build(prefs) }, 2000) } } }
                }
                build(prefs)
            }
        }
        load()
        return root
    }
}

/**
 * hui-water-sankey-card (Tagesverbrauch aus Statistik) und hui-water-flow-sankey-card (aktueller Durchfluss, stat_rate):
 * Wasserquellen → Zuhause (Wert = max(Quellen, Geräte)) → Etagen/Bereiche → device_consumption_water.
 * Ohne Daten der Hinweis „keine Daten für diesen Zeitraum“. Hier ohne Wasserquellen geprüft (nur Hinweis).
 */
object WaterSankeyCardType : CardType {
    override val types = setOf("water-sankey", "water-flow-sankey")
    override val specs = mapOf("water-sankey" to """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values"], "superfluous": ["collection_key"], "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}}}""",
        "water-flow-sankey" to """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values"], "superfluous": ["collection_key"], "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 6)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val flow = card.optString("type") == "water-flow-sankey"
        val wDp = ctx.resources.displayMetrics.let { it.widthPixels / it.density }
        val vertical = card.optString("layout") == "vertical" || (card.optString("layout") != "horizontal" && wDp < 870)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        title?.let { root.addView(cardHeader(ctx, it)) }
        val chart = SankeyView(ctx, vertical)
        if (flow) chart.emptyText = if (de) "Es sind keine Daten zum Anzeigen vorhanden. Es kann bis zu 2 Stunden dauern, bis neue Daten eintreffen, nachdem du dein Energie-Dashboard konfiguriert hast."
            else "There is no data to show. It can take up to 2 hours for new data to arrive after you configure your energy dashboard."
        chart.autoH = ctx.dpi((if (vertical) 500 else 400) - (if (title != null) 76 else 0) - (if (title != null) 16 else 32))
        root.addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(ctx.dpi(16), if (title != null) -ctx.dpi(9) else ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) })
        val primary = Theme.color(arrayOf("primary-color"), C.PRIMARY)
        val unavailable = Theme.color("state-unavailable-color", 0xFF696969.toInt())
        val water = Theme.color("energy-water-color", 0xFF00BCD4.toInt())
        var floors: Map<String, JSONObject>? = null
        fun build(prefs: JSONObject, values: Map<String, Double>) {
            val srcs = Energy.sources(prefs).filter { it.optString("type") == "water" }
            val devs = prefs.optJSONArray("device_consumption_water")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
            val key = if (flow) "stat_rate" else "stat_consumption"
            val skey = if (flow) "stat_rate" else "stat_energy_from"
            val supply = srcs.sumOf { values[it.optString(skey)] ?: 0.0 }
            val down = devs.filter { it.optString("included_in_stat").isEmpty() }.sumOf { values[it.optString(key)] ?: 0.0 }
            val home = max(down, supply)
            val nodes = ArrayList<SankeyView.Node>(); val links = ArrayList<SankeyView.Link>()
            nodes += SankeyView.Node("home", Registry.locationName() ?: "Home", home, primary, 1)
            srcs.forEach { s -> val id = s.optString(skey); val v = values[id] ?: 0.0; if (v <= 0) return@forEach
                nodes += SankeyView.Node("source-$id", Energy.label(p, id, s.optString("name")), v, water, 0); links += SankeyView.Link("source-$id", "home", v) }
            EnergySankeyCardType.layoutDevices(p, card, nodes, links, devs, key, values, home, floors, primary, unavailable, de)
            chart.post { chart.set(nodes, links) }
        }
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                if (prefs == null) { root.postDelayed({ load() }, 2000); return@prefs }
                if (floors == null) { c.request(JSONObject().put("type", "config/floor_registry/list")) { ok, m ->
                    floors = if (ok) m.optJSONArray("result")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.associateBy { it.optString("floor_id") } } ?: emptyMap() else emptyMap()
                    root.post { load() } }; return@prefs }
                val srcIds = Energy.sources(prefs).filter { it.optString("type") == "water" }.mapNotNull { it.optString(if (flow) "stat_rate" else "stat_energy_from").ifEmpty { null } }
                val devIds = prefs.optJSONArray("device_consumption_water")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString(if (flow) "stat_rate" else "stat_consumption")?.ifEmpty { null } } } ?: emptyList()
                val ids = (srcIds + devIds).distinct()
                if (ids.isEmpty()) { build(prefs, emptyMap()); return@prefs }
                if (flow) { build(prefs, ids.associateWith { id -> max(0.0, p.state(id)?.state?.toDoubleOrNull() ?: 0.0) }); return@prefs }
                val start = EnergyData.dayStart()
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("end_time", StatsUtil.iso(EnergyData.periodEnd())).put("statistic_ids", JSONArray(ids)).put("period", EnergyData.statPeriod()).put("types", JSONArray().put("change"))) { ok, msg ->
                    val res = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                    build(prefs, ids.associateWith { id -> res.optJSONArray(id)?.let { a -> (0 until a.length()).sumOf { a.optJSONObject(it)?.optDouble("change", 0.0)?.takeIf { v -> !v.isNaN() } ?: 0.0 } } ?: 0.0 })
                }
            }
        }
        StatsUtil.every(root, if (flow) 10_000L else 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}
