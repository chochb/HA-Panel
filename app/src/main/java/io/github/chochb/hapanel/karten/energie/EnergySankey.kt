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
    override val specs = mapOf("energy-sankey" to """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values", "combine_sources"],
        "superfluous": ["collection_key"],
        "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}, "combine_sources": {"en": "Sources of one kind are always combined", "de": "Quellen einer Art immer zusammengefasst"}}}""")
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
                devNodes += SankeyView.Node(oid, I18n.s(R.string.txt_other), tot, unavailable, 4)
                if (par != "home") { parentOf[oid] = par; links += SankeyView.Link(par, oid, null) } else untracked -= tot
            }
        }
        // nicht erfasst je Elterngerät
        parentOf.values.toSet().forEach { pid -> val pn = devNodes.firstOrNull { it.id == pid } ?: return@forEach
            val rest = pn.value - devNodes.filter { parentOf[it.id] == pid }.sumOf { it.value }
            if (rest > 0) { val uid = "untracked_$pid"; devNodes += SankeyView.Node(uid, I18n.s(R.string.txt_untracked_consumption), rest, unavailable, 4)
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
        if (untracked > 0) { nodes += SankeyView.Node("untracked", I18n.s(R.string.txt_untracked_consumption), untracked, unavailable, level)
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
                            ?: Registry.locationName() ?: (I18n.s(R.string.txt_home))
                        nodes += SankeyView.Node("home", homeName, home, primary, 1)
                        val has = { t: String -> src.any { it.optString("type") == t } }
                        if (has("battery")) {
                            nodes += SankeyView.Node("battery", I18n.s(R.string.txt_battery), d.total["from_battery"] ?: 0.0, Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt()), 0)
                            links += SankeyView.Link("battery", "home", cons.getValue("used_battery"))
                            nodes += SankeyView.Node("battery_in", I18n.s(R.string.txt_battery), d.total["to_battery"] ?: 0.0, Theme.color("energy-battery-in-color", 0xFFF06292.toInt()), 1)
                            if (cons.getValue("grid_to_battery") > 0) links += SankeyView.Link("grid", "battery_in", cons.getValue("grid_to_battery"))
                            if (cons.getValue("solar_to_battery") > 0) links += SankeyView.Link("solar", "battery_in", cons.getValue("solar_to_battery"))
                        }
                        if (has("grid")) {
                            nodes += SankeyView.Node("grid", I18n.s(R.string.txt_grid), d.total["from_grid"] ?: 0.0, Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt()), 0)
                            links += SankeyView.Link("grid", "home", cons.getValue("used_grid"))
                        }
                        if (has("solar")) {
                            nodes += SankeyView.Node("solar", I18n.s(R.string.txt_solar), d.total["solar"] ?: 0.0, Theme.color("energy-solar-color", 0xFFFF9800.toInt()), 0)
                            links += SankeyView.Link("solar", "home", cons.getValue("used_solar"))
                        }
                        if (src.any { it.optString("type") == "grid" && it.optString("stat_energy_to").isNotEmpty() }) {
                            nodes += SankeyView.Node("grid_return", I18n.s(R.string.txt_grid), d.total["to_grid"] ?: 0.0,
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

/**
 * ha-sankey-chart mit HA-eigenem Layout (resources/echarts/components/sankey, ab 2.27 / HP-009 nachgebaut):
 * Durchgangsknoten für Verbindungen über mehrere Abschnitte, Sortierung nach Schwerpunkt mit Kreuzungszählung,
 * Knoten je Abschnitt wie align-items: space-around, gemeinsames Wert-zu-Größe-Verhältnis, Kurven mit curveness 0.5,
 * Beschriftung rechts (umbrechend, Schrift passend wie fitLabelFontSize) bzw. unten (längstes Wort passt).
 */
@SuppressLint("ViewConstructor")
class SankeyView(ctx: Context, private val vertical: Boolean) : View(ctx) {
    data class Node(val id: String, val label: String, val value: Double, val color: Int, val index: Int, val group: String? = null)
    class Link(val source: String, val target: String, val value: Double?)
    private class PLink(val s: Node, val t: Node, val v: Double, val sd: Int, val td: Int) {
        var size = 0f; var x = 0f; var y = 0f
        val pts = ArrayList<FloatArray>() // x, y, Typ (0 Kurve, 1 Linie)
    }
    /** Abschnittsknoten: echter Knoten oder Durchgangsknoten (ptS → ptT) */
    private class SN(val id: String, val value: Double, val real: Node?, val ptS: String? = null, val ptT: String? = null) {
        var x = 0f; var y = 0f; var size = 0f
    }

    private var sections = listOf<List<SN>>()
    private var links = listOf<PLink>()
    /** Höhe ohne feste Vorgabe (Masonry): ha-card 500 bzw. 400. */
    var autoH = 0
    override fun onMeasure(w: Int, h: Int) {
        val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else autoH
        setMeasuredDimension(MeasureSpec.getSize(w), hh)
    }
    private val dp = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)

    private fun ptId(s: String, t: String, d: Int) = "$s-$t-$d"

    fun set(n: List<Node>, l: List<Link>) {
        val f = n.filter { it.value > 0 }
        val idx = f.map { it.index }.distinct().sorted()
        val depthOf = idx.withIndex().associate { it.value to it.index }
        // _computeData: Reihen nach index; innerhalb nach Position der Eltern (nächster Abschnitt zuerst gezählt), Waisen ans Ende
        val secs = ArrayList<List<Node>>()
        idx.forEach { i ->
            val row = f.filter { it.index == i }
            secs += if (secs.isEmpty()) row else row.sortedWith { a, b ->
                val pa = parentIndex(a.id, l, secs); val pb = parentIndex(b.id, l, secs)
                when { pa == pb -> 0; pa < 0 -> 1; pb < 0 -> -1; else -> pa.compareTo(pb) }
            }
        }
        val ordered = secs.flatten()
        // fillSankeyLinkValues
        val inA = HashMap<String, Double>(); val outA = HashMap<String, Double>(); val out = ArrayList<PLink>()
        for (lk in l) {
            val s = ordered.firstOrNull { it.id == lk.source } ?: continue; val t = ordered.firstOrNull { it.id == lk.target } ?: continue
            val sr = s.value - (outA[s.id] ?: 0.0); val tr = t.value - (inA[t.id] ?: 0.0)
            val v = min(lk.value ?: sr, min(sr, tr))
            inA[t.id] = (inA[t.id] ?: 0.0) + v; outA[s.id] = (outA[s.id] ?: 0.0) + v
            if (v > 0) out += PLink(s, t, v, depthOf[s.index]!!, depthOf[t.index]!!)
        }
        // Abschnitte mit Durchgangsknoten
        val nSec = idx.size
        val raw = (0 until nSec).map { d -> ArrayList<SN>().apply { addAll(ordered.filter { depthOf[it.index] == d }.map { SN(it.id, it.value, it) }) } }
        for (e in out) for (d in e.sd + 1 until e.td) if (d in 0 until nSec) raw[d] += SN(ptId(e.s.id, e.t.id, d), e.v, null, e.s.id, e.t.id)
        links = out
        sections = sortSections(raw, out)
        message = if (f.isEmpty()) emptyText ?: (I18n.s(R.string.txt_there_is_no_data_for_this_period)) else null
        invalidate()
    }

    private fun parentIndex(id: String, l: List<Link>, secs: List<List<Node>>): Double {
        val parents = l.filter { it.target == id }.map { it.source }
        if (parents.isEmpty()) return -1.0
        val counted = HashSet<String>(); var sum = 0.0; var count = 0
        for (par in parents) {
            var offset = 0
            for (i in secs.indices.reversed()) {
                val positions = secs[i].map { it.group ?: it.id }.distinct()
                val node = secs[i].firstOrNull { it.id == par }
                if (node != null) {
                    if (node.group != null) { if (!counted.add(node.group)) break }
                    sum += offset + positions.indexOf(node.group ?: node.id); count++
                    break
                }
                offset += positions.size
            }
        }
        return if (count > 0) sum / count else -1.0
    }

    // --- sortNodesInSections ---
    private fun neighbors(n: SN, source: Boolean, ref: Int, edges: List<PLink>): List<Pair<String, Double>> {
        if (n.real == null) return listOf((if (source) n.ptS!! else n.ptT!!) to n.value, ptId(n.ptS!!, n.ptT!!, ref) to n.value)
        val res = ArrayList<Pair<String, Double>>()
        for (e in edges) {
            if (if (source) e.t.id != n.id else e.s.id != n.id) continue
            val nd = if (source) e.sd else e.td
            if (nd == ref) res += (if (source) e.s.id else e.t.id) to e.v
            else if (if (source) nd < ref else nd > ref) res += ptId(e.s.id, e.t.id, ref) to e.v
        }
        return res
    }

    private fun sortByBary(sec: List<SN>, ref: Map<String, Int>, nb: (SN) -> List<Pair<String, Double>>): List<SN> =
        sec.mapIndexed { i, n ->
            val ns = nb(n)
            var ws = 0.0; var tw = 0.0; var best = i.toDouble(); var bw = Double.NEGATIVE_INFINITY
            for ((id, w) in ns) { val k = ref[id] ?: continue; ws += k * w; tw += w; if (w > bw) { bw = w; best = k.toDouble() } }
            Triple(n, if (tw > 0) ws / tw else i.toDouble(), best to i)
        }.sortedWith(compareBy<Triple<SN, Double, Pair<Double, Int>>>({ it.second }, { it.third.first }, { it.third.second })).map { it.first }

    private fun crossings(i: Int, secs: List<List<SN>>, maps: List<Map<String, Int>>, edges: List<PLink>): Int {
        val seg = ArrayList<IntArray>()
        for (e in edges) {
            if (e.sd > i || e.td < i + 1) continue
            val s = maps[i][if (e.sd == i) e.s.id else ptId(e.s.id, e.t.id, i)] ?: continue
            val t = maps[i + 1][if (e.td == i + 1) e.t.id else ptId(e.s.id, e.t.id, i + 1)] ?: continue
            seg += intArrayOf(s, t)
        }
        var c = 0
        for (a in seg.indices) for (b in a + 1 until seg.size) if ((seg[a][0] - seg[b][0]) * (seg[a][1] - seg[b][1]) < 0) c++
        return c
    }

    private fun sortSections(raw: List<List<SN>>, edges: List<PLink>): List<List<SN>> {
        val secs = raw.map { it.toList() }.toMutableList()
        fun mapOf(s: List<SN>) = s.withIndex().associate { it.value.id to it.index }
        val maps = secs.map { mapOf(it) }.toMutableList()
        fun all() = (0 until secs.size - 1).sumOf { crossings(it, secs, maps, edges) }
        fun adj(i: Int) = (if (i > 0) crossings(i - 1, secs, maps, edges) else 0) + (if (i < secs.size - 1) crossings(i, secs, maps, edges) else 0)
        val multi = secs.indices.map { i -> i >= 1 && secs[i].any { n -> n.real != null && neighbors(n, true, i - 1, edges).map { it.first }.toSet().size > 1 } }
        var live = all(); var best = live; var bestSecs = secs.toList()
        fun tryReplace(i: Int, cand: List<SN>): Boolean {
            val before = adj(i); val s0 = secs[i]; val m0 = maps[i]
            secs[i] = cand; maps[i] = mapOf(cand)
            val after = adj(i)
            if (after <= before) { live += after - before; if (live < best) { best = live; bestSecs = secs.toList() }; return true }
            secs[i] = s0; maps[i] = m0; return false
        }
        if (multi.any { it }) for (iter in 0 until 4) {
            var changed = false
            for (i in 1 until secs.size) {
                if (!multi[i]) continue
                val r = sortByBary(secs[i], maps[i - 1]) { neighbors(it, true, i - 1, edges) }
                if (r != secs[i] && tryReplace(i, r)) changed = true
            }
            for (i in secs.size - 2 downTo 1) {
                if (!multi[i] || !multi[i + 1]) continue
                val r = sortByBary(secs[i], maps[i + 1]) { neighbors(it, false, i + 1, edges) }
                if (r != secs[i] && tryReplace(i, r)) changed = true
            }
            if (!changed || best == 0) break
        }
        val fin = bestSecs.toMutableList(); val fm = fin.map { mapOf(it) }.toMutableList()
        for (i in 1 until fin.size) {
            if (multi[i]) continue
            fin[i] = sortByBary(fin[i], fm[i - 1]) { neighbors(it, true, i - 1, edges) }; fm[i] = mapOf(fin[i])
        }
        val finCross = (0 until fin.size - 1).sumOf { crossings(it, fin, fm, edges) }
        return if (finCross <= best) fin else bestSecs
    }

    /** Hinweis ohne Daten (no_data_period), 14 links oben wie Karteninhalt. */
    var message: String? = null; set(v) { field = v; invalidate() }
    /** eigener Hinweis ohne Daten (water-flow-sankey: no_data) */
    var emptyText: String? = null

    // --- Layout (in CSS-Pixeln = dp) ---
    private fun layout(areaW: Float, areaH: Float) {
        val gap = 6f; val nodeW = 15f
        val n = sections.size
        val sectionSize = (if (vertical) areaW else areaH) - gap * 2
        val depthSize = (if (vertical) areaH else areaW) / n
        var global = 0.0
        val ratios = DoubleArray(n)
        sections.forEachIndexed { i, sec ->
            val avail = sectionSize - (sec.size + 1) * gap
            val total = sec.sumOf { it.value }
            sec.forEach { it.size = 0f }
            ratios[i] = setSizes(sec, avail.toDouble(), total, global)
            if (ratios[i] > global) global = ratios[i]
        }
        sections.forEachIndexed { i, sec ->
            var totalSize = 0f
            if (ratios[i] != global) sec.forEach { it.size = max(1f, kotlin.math.floor(it.value / global).toFloat()); totalSize += it.size }
            else totalSize = sec.sumOf { it.size.toDouble() }.toFloat()
            val empty = sectionSize - totalSize
            var off = empty / (sec.size + 1)
            sec.forEach { nd ->
                if (vertical) { nd.x = off; nd.y = i * depthSize } else { nd.x = i * depthSize; nd.y = off }
                off += nd.size + empty / (sec.size + 1)
            }
        }
        val byId = sections.flatten().associateBy { it.id }
        // Kanten: Breite nach Quellknoten, Abgänge nach Zielposition, Zugänge nach Quellposition
        for (e in links) { val s = byId[e.s.id] ?: continue; e.size = (e.v / s.value * s.size).toFloat() }
        fun bpos(id: String) = byId[id]?.let { if (vertical) it.x else it.y } ?: 0f
        for (nd in sections.flatten()) {
            if (nd.real == null) continue
            var off = 0f
            links.filter { it.s.id == nd.id }.sortedBy { bpos(it.t.id) }.forEach { e ->
                e.x = if (vertical) nd.x + off else nd.x + nodeW; e.y = if (vertical) nd.y + nodeW else nd.y + off
                off += e.size
            }
            off = 0f
            links.filter { it.t.id == nd.id }.sortedBy { bpos(it.s.id) }.forEach { e ->
                e.pts.clear()
                for (d in e.sd + 1 until e.td) byId[ptId(e.s.id, e.t.id, d)]?.let { pt ->
                    e.pts += floatArrayOf(pt.x, pt.y, 0f)
                    e.pts += if (vertical) floatArrayOf(pt.x, pt.y + nodeW, 1f) else floatArrayOf(pt.x + nodeW, pt.y, 1f)
                }
                e.pts += if (vertical) floatArrayOf(nd.x + off, nd.y, 0f) else floatArrayOf(nd.x, nd.y + off, 0f)
                off += e.size
            }
        }
    }

    private fun setSizes(sec: List<SN>, avail: Double, total: Double, prev: Double): Double {
        var ratio = total / avail
        if (ratio < prev) ratio = prev
        var deficit = 0.0
        for (nd in sec) {
            if (nd.size == 1f) continue
            var s = kotlin.math.floor(nd.value / ratio)
            if (s < 1) { deficit += 1 - s; s = 1.0 }
            nd.size = s.toFloat()
        }
        return if (deficit > 0) setSizes(sec, avail - deficit, total, ratio) else ratio
    }

    private fun bez(p: Path, ax: Float, ay: Float, bx: Float, by: Float, curve: Boolean) {
        val k = 0.5f
        if (!curve) p.lineTo(bx, by)
        else if (vertical) p.cubicTo(ax, ay * (1 - k) + by * k, bx, by * (1 - k) + ay * k, bx, by)
        else p.cubicTo(ax * (1 - k) + bx * k, ay, bx * (1 - k) + ax * k, by, bx, by)
    }

    private fun fitFont(label: String, width: Float, height: Float): Float {
        val words = label.split(' ', '\n', ',', '&', '?', '/', ';', ']').filter { it.isNotEmpty() }
        fun fits(fs: Float): Boolean {
            txt.textSize = fs * dp
            if (words.any { txt.measureText(it) > width * dp }) return false
            @Suppress("DEPRECATION")
            val lay = android.text.StaticLayout(label, txt, (width * dp).toInt().coerceAtLeast(1), android.text.Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
            return lay.height <= height * dp
        }
        var lo = 0f; var hi = 12f
        if (fits(hi)) return hi
        repeat(10) { val mid = (lo + hi) / 2; if (fits(mid)) lo = mid else hi = mid }
        return lo
    }

    override fun onDraw(c: Canvas) {
        message?.let { m -> txt.color = C.TEXT; txt.textSize = 14 * dp
            @Suppress("DEPRECATION")
            val l = android.text.StaticLayout(m, txt, width.coerceAtLeast(1), android.text.Layout.Alignment.ALIGN_NORMAL, 1f, 22 * dp - txt.fontSpacing, false)
            c.save(); c.translate(0f, 1 * dp); l.draw(c); c.restore(); return }
        if (sections.isEmpty()) return
        val wDp = width / dp; val hDp = height / dp
        val labelSpace = wDp / sections.size - 30f - 5f
        // Rand wie _computeData: waagerecht oben/unten 5, rechts Platz für Beschriftungen; senkrecht links/rechts 5, unten 25
        val ox = if (vertical) 5f else 0f; val oy = if (vertical) 0f else 5f
        val areaW = if (vertical) wDp - 10f else wDp - (labelSpace + 5f)
        val areaH = if (vertical) hDp - 25f else hDp - 10f
        layout(areaW, areaH)
        c.save(); c.scale(dp, dp); c.translate(ox, oy)
        for (e in links) {
            if (e.pts.isEmpty()) continue
            val p = Path(); p.moveTo(e.x, e.y)
            var px = e.x; var py = e.y
            for (pt in e.pts) { bez(p, px, py, pt[0], pt[1], pt[2] == 0f); px = pt[0]; py = pt[1] }
            val dx = if (vertical) e.size else 0f; val dy = if (vertical) 0f else e.size
            p.lineTo(px + dx, py + dy)
            val all = listOf(floatArrayOf(e.x, e.y, e.pts.last()[2])) + e.pts
            for (i in all.size - 2 downTo 0) {
                val a = all[i + 1]; val b = all[i]
                bez(p, a[0] + dx, a[1] + dy, b[0] + dx, b[1] + dy, a[2] == 0f)
            }
            p.close()
            fill.shader = if (vertical) LinearGradient(0f, e.y, 0f, py, HaUi.alpha(e.s.color, 0.4f), HaUi.alpha(e.t.color, 0.4f), Shader.TileMode.CLAMP)
                else LinearGradient(e.x, 0f, px, 0f, HaUi.alpha(e.s.color, 0.4f), HaUi.alpha(e.t.color, 0.4f), Shader.TileMode.CLAMP)
            c.drawPath(p, fill)
        }
        fill.shader = null
        val rects = HashMap<String, RectF>()
        for (nd in sections.flatten()) {
            val r = nd.real ?: continue
            val rect = if (vertical) RectF(nd.x, nd.y, nd.x + nd.size, nd.y + 15f) else RectF(nd.x, nd.y, nd.x + 15f, nd.y + nd.size)
            rects[r.id] = rect
            fill.color = r.color; c.drawRect(rect, fill)
        }
        c.restore()
        // Beschriftungen (Pixel)
        txt.color = C.TEXT
        for (nd in sections.flatten()) {
            val r = nd.real ?: continue
            val rr = rects[r.id] ?: continue
            val rect = RectF((rr.left + ox) * dp, (rr.top + oy) * dp, (rr.right + ox) * dp, (rr.bottom + oy) * dp)
            if (vertical) {
                val avail = rect.width() + 6 * dp
                txt.textSize = 12 * dp
                val longest = r.label.split(' ', '\n').filter { it.isNotEmpty() }.maxByOrNull { txt.measureText(it) } ?: continue
                val fs = min(12 * dp, (avail - 5 * dp).coerceAtLeast(1f) / txt.measureText(longest).coerceAtLeast(1f) * 12 * dp)
                if (fs < 1f * dp) continue
                txt.textSize = fs
                @Suppress("DEPRECATION")
                val lay = android.text.StaticLayout(r.label, txt, (avail - 5 * dp).toInt().coerceAtLeast(1), android.text.Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
                c.save(); c.translate(rect.centerX() - lay.width / 2f, rect.bottom + 3 * dp)
                c.clipRect(0f, 0f, lay.width.toFloat(), (height - rect.bottom - 3 * dp))
                lay.draw(c); c.restore()
            } else {
                if (labelSpace <= 1f) continue
                val fs = fitFont(r.label, labelSpace - 1f, rr.height() + 8f)
                if (fs < 1f) continue
                txt.textSize = fs * dp
                @Suppress("DEPRECATION")
                val lay = android.text.StaticLayout(r.label, txt, (labelSpace * dp).toInt().coerceAtLeast(1), android.text.Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
                c.save(); c.translate(rect.right + 5 * dp, rect.centerY() - lay.height / 2f)
                lay.draw(c); c.restore()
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
    override val specs = mapOf("power-sankey" to """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values", "combine_sources"],
        "superfluous": ["collection_key"], "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}, "combine_sources": {"en": "Sources of one kind are always combined", "de": "Quellen einer Art immer zusammengefasst"}}}""")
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
            nodes += SankeyView.Node("battery", I18n.s(R.string.txt_battery), fromBat, Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt()), 0)
            links += SankeyView.Link("battery", "home", r.getValue("used_battery"))
            nodes += SankeyView.Node("battery_in", I18n.s(R.string.txt_battery), toBat, Theme.color("energy-battery-in-color", 0xFFF06292.toInt()), 1)
            links += SankeyView.Link("grid", "battery_in", r.getValue("grid_to_battery")); links += SankeyView.Link("solar", "battery_in", r.getValue("solar_to_battery"))
            nodes += SankeyView.Node("grid", I18n.s(R.string.txt_grid), fromGrid, Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt()), 0)
            links += SankeyView.Link("grid", "home", r.getValue("used_grid"))
            nodes += SankeyView.Node("solar", I18n.s(R.string.txt_solar), solar, Theme.color("energy-solar-color", 0xFFFF9800.toInt()), 0)
            links += SankeyView.Link("solar", "home", r.getValue("used_solar"))
            nodes += SankeyView.Node("grid_return", I18n.s(R.string.txt_grid), toGrid, Theme.color("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt()), 1)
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
 * hui-water-sankey-card / hui-gas-sankey-card (Tagesverbrauch aus Statistik) und hui-water-flow-sankey-card /
 * hui-gas-flow-sankey-card (aktueller Durchfluss, stat_rate; ab HA 2026.12 auch Gas, Ordner water-gas):
 * Quellen → Zuhause (Wert = max(Quellen, Geräte)) → Etagen/Bereiche → device_consumption_water bzw. _gas.
 * combine_sources (Standard aus): mehrere Quellen als ein Knoten „Wasser“/„Gas“; beim Durchfluss ist er die Wurzel.
 * Ohne Daten der Hinweis „keine Daten für diesen Zeitraum“. Hier ohne Quellen geprüft (nur Hinweis).
 */
object WaterSankeyCardType : CardType {
    private const val SPEC = """{"keys": ["title", "layout", "group_by_area", "group_by_floor", "max_devices", "show_values", "combine_sources"], "superfluous": ["collection_key"], "partial": {"show_values": {"en": "No values", "de": "Ohne Werte"}}}"""
    override val types = setOf("water-sankey", "water-flow-sankey", "gas-sankey", "gas-flow-sankey")
    override val specs = types.associateWith { SPEC }
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 6)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val type = card.optString("type")
        val flow = type.endsWith("-flow-sankey")
        val res = if (type.startsWith("gas")) "gas" else "water"
        val wDp = ctx.resources.displayMetrics.let { it.widthPixels / it.density }
        val vertical = card.optString("layout") == "vertical" || (card.optString("layout") != "horizontal" && wDp < 870)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        title?.let { root.addView(cardHeader(ctx, it)) }
        val chart = SankeyView(ctx, vertical)
        if (flow) chart.emptyText = I18n.s(R.string.energy_no_data_yet)
        chart.autoH = ctx.dpi((if (vertical) 500 else 400) - (if (title != null) 76 else 0) - (if (title != null) 16 else 32))
        root.addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            setMargins(ctx.dpi(16), if (title != null) -ctx.dpi(9) else ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) })
        val primary = Theme.color(arrayOf("primary-color"), C.PRIMARY)
        val unavailable = Theme.color("state-unavailable-color", 0xFF696969.toInt())
        val resColor = if (res == "gas") Theme.color("energy-gas-color", 0xFF8E021B.toInt()) else Theme.color("energy-water-color", 0xFF00BCD4.toInt())
        val resName = I18n.s(if (res == "gas") R.string.txt_gas else R.string.txt_water)
        val devKey = "device_consumption_$res"
        var floors: Map<String, JSONObject>? = null
        fun build(prefs: JSONObject, values: Map<String, Double>) {
            val srcs = Energy.sources(prefs).filter { it.optString("type") == res }
            val devs = prefs.optJSONArray(devKey)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
            val key = if (flow) "stat_rate" else "stat_consumption"
            val skey = if (flow) "stat_rate" else "stat_energy_from"
            val supply = srcs.sumOf { max(0.0, values[it.optString(skey)] ?: 0.0) }
            val down = devs.filter { it.optString("included_in_stat").isEmpty() }.sumOf { values[it.optString(key)] ?: 0.0 }
            val home = max(down, supply)
            val combine = srcs.size > 1 && EnergyData.combine(ctx, card, prefs, false)
            val nodes = ArrayList<SankeyView.Node>(); val links = ArrayList<SankeyView.Link>()
            if (flow && combine) {
                // Durchfluss zusammengefasst: der Summenknoten ist die Wurzel (kein Zuhause-Knoten)
                nodes += SankeyView.Node("home", resName, supply, resColor, 0)
            } else {
                nodes += SankeyView.Node("home", Registry.locationName() ?: "Home", home, primary, 1)
                if (combine) { if (supply > 0) { nodes += SankeyView.Node("source-$res", resName, supply, resColor, 0); links += SankeyView.Link("source-$res", "home", supply) } }
                else srcs.forEach { s -> val id = s.optString(skey); val v = values[id] ?: 0.0; if (v <= 0) return@forEach
                    nodes += SankeyView.Node("source-$id", Energy.label(p, id, s.optString("name")), v, resColor, 0); links += SankeyView.Link("source-$id", "home", v) }
            }
            EnergySankeyCardType.layoutDevices(p, card, nodes, links, devs, key, values, if (flow && combine) supply else home, floors, primary, unavailable, de)
            chart.post { chart.set(nodes, links) }
        }
        fun load() {
            Energy.prefs(p) { prefs ->
                val c = p.client ?: run { root.postDelayed({ load() }, 2000); return@prefs }
                if (prefs == null) { root.postDelayed({ load() }, 2000); return@prefs }
                if (floors == null) { c.request(JSONObject().put("type", "config/floor_registry/list")) { ok, m ->
                    floors = if (ok) m.optJSONArray("result")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.associateBy { it.optString("floor_id") } } ?: emptyMap() else emptyMap()
                    root.post { load() } }; return@prefs }
                val srcIds = Energy.sources(prefs).filter { it.optString("type") == res }.mapNotNull { it.optString(if (flow) "stat_rate" else "stat_energy_from").ifEmpty { null } }
                val devIds = prefs.optJSONArray(devKey)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString(if (flow) "stat_rate" else "stat_consumption")?.ifEmpty { null } } } ?: emptyList()
                val ids = (srcIds + devIds).distinct()
                if (ids.isEmpty()) { build(prefs, emptyMap()); return@prefs }
                if (flow) { build(prefs, ids.associateWith { id -> max(0.0, p.state(id)?.state?.toDoubleOrNull() ?: 0.0) }); return@prefs }
                val start = EnergyData.dayStart()
                c.request(JSONObject().put("type", "recorder/statistics_during_period").put("start_time", StatsUtil.iso(start))
                    .put("end_time", StatsUtil.iso(EnergyData.periodEnd())).put("statistic_ids", JSONArray(ids)).put("period", EnergyData.statPeriod()).put("types", JSONArray().put("change"))) { ok, msg ->
                    val r = if (ok) msg.optJSONObject("result") ?: JSONObject() else JSONObject()
                    build(prefs, ids.associateWith { id -> r.optJSONArray(id)?.let { a -> (0 until a.length()).sumOf { a.optJSONObject(it)?.optDouble("change", 0.0)?.takeIf { v -> !v.isNaN() } ?: 0.0 } } ?: 0.0 })
                }
            }
        }
        StatsUtil.every(root, if (flow) 10_000L else 5 * 60 * 1000L) { load() }
        EnergyData.onPeriod(root) { load() }
        return root
    }
}
