package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Mini Graph Card (custom:mini-graph-card, kalkih/mini-graph-card, ab 3.2b6 (#50)). Port von src/main.js, graph.js,
 * buildConfig.js und style.js: Kopf mit Name und Symbol (`align_header`/`align_icon`), aktueller Zustand der ersten
 * Entität (2,4 em, Einheit 1,4 em, Nebenzustände `show_state`), Kennzahlen (`show.extrema`/`show.average`), Legende über
 * dem Graphen und der Graph selbst im SVG-Koordinatensystem 500 × `height` (Höhe skaliert mit der Kartenbreite wie im
 * Browser). Verlauf je Entität aus history/history_during_period, gruppiert in `hours_to_show × points_per_hour` Punkte
 * (`aggregate_func`, `group_by`), geglättet über Mittelpunkte und quadratische Kurven wie graph.js, Fläche 15 % bzw.
 * `fade`, Farben aus `entities[].color` > `color_thresholds` > `line_color`. Ohne `update_interval` kommen neue Zustände
 * live dazu (p.bind), sonst wird im Intervall neu geladen. Gezeichnet wird alles in einer View (keine View je Punkt),
 * Punkte nur bei Datenänderung neu berechnet, keine Animation.
 *
 * Teilweise: `show.points`/`show.labels` = `hover` gelten als aus (kein Hover am Display); kein Tooltip beim Antippen;
 * `tap_action` url/fire-dom-event ohne Wirkung; Balken (`show.graph: bar`) wie graph.js getBars, ohne Hover-Wert.
 * Bewusst abweichend: `median` sortiert die Werte (upstream sortiert wegen eines Fehlers nicht), die Interpolation
 * von `color_thresholds` ohne `value` rechnet wie in der Doku beschrieben (upstream-Formel weicht im 2. Abschnitt ab).
 */
object MiniGraphCard : CardType {
    override val types = setOf("custom:mini-graph-card")

    override val specs = mapOf(
        "custom:mini-graph-card" to """
            {
              "keys": ["entities", "icon", "icon_image", "name", "unit", "group", "hours_to_show",
                       "points_per_hour", "aggregate_func", "group_by", "update_interval", "height", "bar_spacing",
                       "line_width", "line_color", "color_thresholds", "color_thresholds_transition", "decimals", "hour24",
                       "font_size", "font_size_header", "align_header", "align_icon", "align_state", "lower_bound",
                       "upper_bound", "min_bound_range", "lower_bound_secondary", "upper_bound_secondary",
                       "min_bound_range_secondary", "smoothing", "state_map", "value_factor", "logarithmic", "show"],
              "values": {
                "aggregate_func": {"allowed": ["avg", "median", "min", "max", "first", "last", "sum", "delta", "diff"]},
                "group_by": {"allowed": ["interval", "date", "hour"]},
                "color_thresholds_transition": {"allowed": ["smooth", "hard"]},
                "align_header": {"allowed": ["default", "left", "right", "center"]},
                "align_icon": {"allowed": ["left", "right", "center", "state"]},
                "align_state": {"allowed": ["left", "right", "center"]},
                "show.points": {"allowed": [true, false], "partial": ["hover"], "message": {"en": "no hover on the display: points stay hidden", "de": "kein Hover am Display: Punkte bleiben verborgen"}},
                "show.labels": {"allowed": [true, false], "partial": ["hover"], "message": {"en": "no hover on the display: labels stay hidden", "de": "kein Hover am Display: Beschriftungen bleiben verborgen"}},
                "show.labels_secondary": {"allowed": [true, false], "partial": ["hover"], "message": {"en": "no hover on the display: labels stay hidden", "de": "kein Hover am Display: Beschriftungen bleiben verborgen"}}
              },
              "partial": {
                "tap_action": {"en": "url and fire-dom-event have no effect", "de": "url und fire-dom-event ohne Wirkung"}
              },
              "superfluous": ["cache", "animate", "compress", "hold_action", "double_tap_action"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ents = entities(card).ifEmpty { return null }
        return MiniGraphView(p, card, ents)
    }

    /** Ein Eintrag aus `entities` (Zeichenkette oder Objekt). */
    internal class Ent(val id: String, val o: JSONObject) {
        val attribute: String? = o.optString("attribute").ifEmpty { null }
        val name: String? = o.optString("name").ifEmpty { null }
        val color: String? = o.optString("color").ifEmpty { null }
        val unit: String? = if (o.has("unit") && !o.isNull("unit")) o.optString("unit") else null
        val showGraph = o.optBoolean("show_graph", true)
        val showLine = o.optBoolean("show_line", true)
        val showFill = o.optBoolean("show_fill", true)
        val showPoints = o.optBoolean("show_points", true)
        val showLegend = o.optBoolean("show_legend", true)
        val showState = o.optBoolean("show_state", false)
        val showLegendState = o.optBoolean("show_legend_state", false)
        val showIndicator = o.optBoolean("show_indicator", false)
        val adaptive = o.optBoolean("state_adaptive_color", false)
        val secondary = o.optString("y_axis") == "secondary"
        val fixed = o.optBoolean("fixed_value", false)
    }

    internal fun entities(card: JSONObject): List<Ent> {
        val a = card.optJSONArray("entities") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            when (val e = a.opt(i)) {
                is String -> e.takeIf { it.isNotBlank() }?.let { Ent(it, JSONObject().put("entity", it)) }
                is JSONObject -> e.optString("entity").takeIf { it.isNotBlank() }?.let { Ent(it, e) }
                else -> null
            }
        }
    }

    /** `show` mit den Vorgaben aus const.js (DEFAULT_SHOW). */
    private class Show(private val o: JSONObject?) {
        private fun flag(k: String, def: Any): Any = o?.opt(k)?.takeIf { it != JSONObject.NULL } ?: def
        private fun on(v: Any) = v != false && v != "false"
        val name = on(flag("name", true))
        val icon = on(flag("icon", true))
        val stateLast = flag("state", true) == "last"
        val state = on(flag("state", true))
        val graph: String? = flag("graph", "line").let { if (!on(it)) null else if (it == "bar") "bar" else "line" }
        val fill: Int = flag("fill", true).let { if (it == "fade") 2 else if (on(it)) 1 else 0 }   // 0 aus, 1 an, 2 fade
        // hover → aus: am Display gibt es kein Überfahren mit der Maus
        val points = flag("points", "hover").let { it == true || it == "true" }
        val labels = flag("labels", "hover").let { it == true || it == "true" }
        val labelsSecondary = flag("labels_secondary", "hover").let { it == true || it == "true" }
        val legend = on(flag("legend", true))
        val extrema = flag("extrema", false).let { it == true || it == "true" }
        val average = flag("average", false).let { it == true || it == "true" }
        val nameAdaptive = flag("name_adaptive_color", false) == true
        val iconAdaptive = flag("icon_adaptive_color", false) == true
    }

    /** Wert einer (Unter-)Eigenschaft `a.b.c` wie getObjectAttr. */
    internal fun attr(o: JSONObject?, path: String): Any? {
        var cur: Any? = o
        for (k in path.split('.')) cur = (cur as? JSONObject)?.opt(k)?.takeIf { it != JSONObject.NULL } ?: return null
        return cur
    }

    @SuppressLint("ViewConstructor", "SetTextI18n")
    private class MiniGraphView(private val p: Panel, private val card: JSONObject, private val ents: List<Ent>) : LinearLayout(p.act) {
        private val ctx = p.act
        private val show = Show(card.optJSONObject("show"))
        private val M = MiniGraphMath
        private val hours = card.optDouble("hours_to_show", 24.0).takeIf { it > 0 } ?: 24.0
        private val groupBy = card.optString("group_by", "interval")
        private val pph = M.pointsPerHour(card.optDouble("points_per_hour", 0.5), groupBy, show.graph == "bar", hours, ents.size)
        private val aggregate = card.optString("aggregate_func", "avg")
        private val height = card.optDouble("height", 100.0).coerceAtLeast(0.0)
        private val lineWidth = card.optDouble("line_width", 5.0).coerceAtLeast(0.0)
        private val barSpacing = card.optDouble("bar_spacing", 4.0)
        private val logarithmic = card.optBoolean("logarithmic", false)
        private val decimals: Int? = card.opt("decimals").let { (it as? Number)?.toInt() ?: (it as? String)?.toIntOrNull() }
        private val valueFactor = card.optInt("value_factor", 0)
        private val hour24 = card.optBoolean("hour24", false)
        private val fontSize = card.optDouble("font_size", Double.NaN).let { if (it.isNaN() || it == 0.0) 14f else (it / 100 * 14).toFloat() }
        private val fontSizeHeader = card.optDouble("font_size_header", 14.0).toFloat().takeIf { it > 0 } ?: 14f
        private val alignHeader = card.optString("align_header", "default")
        private val alignIcon = card.optString("align_icon", "right")
        private val alignState = card.optString("align_state", "left")
        private val updateInterval = card.optDouble("update_interval", 0.0)
        private val tap = card.optJSONObject("tap_action")
        private val group = card.optBoolean("group", false)
        private val stateMap: List<Pair<String, String>> = card.optJSONArray("state_map")?.let { a ->
            (0 until a.length()).mapNotNull { i -> when (val s = a.opt(i)) {
                is String -> s to s
                is JSONObject -> s.optString("value").let { v -> v to s.optString("label").ifEmpty { v } }
                else -> null } } } ?: emptyList()
        private val lineColors: List<String> = when (val lc = card.opt("line_color")) {
            is String -> listOf(lc) + M.DEFAULT_COLORS
            is JSONArray -> (0 until lc.length()).map { lc.optString(it) }.ifEmpty { M.DEFAULT_COLORS }
            else -> M.DEFAULT_COLORS
        }
        private val thresholds: List<MiniGraphMath.Stop> = parseThresholds()
        private val lower = M.parseBound(card.opt("lower_bound")); private val upper = M.parseBound(card.opt("upper_bound"))
        private val lower2 = M.parseBound(card.opt("lower_bound_secondary")); private val upper2 = M.parseBound(card.opt("upper_bound_secondary"))
        private val minRange = card.optDouble("min_bound_range", Double.NaN).takeIf { !it.isNaN() }
        private val minRange2 = card.optDouble("min_bound_range_secondary", Double.NaN).takeIf { !it.isNaN() }

        /** Verlauf je Entität (null = noch nicht geladen). */
        private val hist = arrayOfNulls<MutableList<MiniGraphMath.Pt>>(ents.size)
        /** Gruppierte Werte je Entität (Ergebnis von Graph.update). */
        private val values = arrayOfNulls<DoubleArray>(ents.size)
        private var bound = doubleArrayOf(0.0, 0.0)
        private var bound2 = doubleArrayOf(0.0, 0.0)
        private var loading = false
        private var loadStarted = 0L
        private var changed = false
        private var loadedOnce = false

        private val header = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        private val nameView = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSizeHeader * 1.2f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            typeface = Theme.typeface(500); includeFontPadding = false
            minHeight = (fontSizeHeader * 1.2f * 1.4f * resources.displayMetrics.density).roundToInt(); gravity = Gravity.CENTER_VERTICAL
        }
        private val iconSize = (fontSizeHeader * 1.7f).roundToInt()
        private val iconView: View = card.optString("icon_image").ifEmpty { null }?.let { url ->
            android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; Images.load(url, this, ctx.dpi(25)) }
        } ?: IconView(ctx, iconSize, false)
        private val states = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        private val primary = stateRow(1f)
        private val secondaryBox = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.END }
        private val secondaryRows = HashMap<Int, StateRow>()
        private val info = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        private val legend = FlowRow(ctx).apply { align = 0 }
        private val legendBox = android.widget.FrameLayout(ctx)
        private val graph = GraphView(ctx, height.toFloat())
        private val renderTask = Runnable { scheduled = false; renderTexts() }
        private var scheduled = false

        init {
            orientation = VERTICAL
            val pad = ctx.dpi(16)
            if (!group) {
                background = cardBg(ctx)
                clipToOutline = true
                setPadding(0, pad, 0, 0)
            }
            val side = if (group) 0 else pad
            // Kopf
            if (show.name || (show.icon && alignIcon != "state")) {
                if (show.name) header.addView(nameView, LayoutParams(if (alignHeader == "default") 0 else WRAP, WRAP, if (alignHeader == "default") 1f else 0f))
                if (show.icon && alignIcon != "state") {
                    val lp = LayoutParams(ctx.dpi(iconSize), ctx.dpi(iconSize))
                    if (alignIcon == "left") { lp.marginEnd = (fontSizeHeader * 0.6f * resources.displayMetrics.density).roundToInt(); header.addView(iconView, 0, lp) }
                    else { if (alignHeader != "default") lp.marginStart = ctx.dpi(8); header.addView(iconView, lp) }
                }
                header.setPadding(side, 0, side, pad)
                addView(header, LayoutParams(if (alignHeader == "default") MATCH else WRAP, WRAP).apply {
                    gravity = when (alignHeader) { "right" -> Gravity.END; "center" -> Gravity.CENTER_HORIZONTAL; else -> Gravity.START } })
            }
            // Zustände
            if (show.state) {
                secondaryBox.setPadding((fontSize * 1.4f * resources.displayMetrics.density).roundToInt(), 0, 0, 0)
                // .state--small: 0,6 em, als einziger Nebenzustand 1 em
                val secScale = if (ents.drop(1).count { it.showState } == 1) 1f else 0.6f
                ents.forEachIndexed { i, e -> if (i > 0 && e.showState) secondaryRows[i] = stateRow(secScale).also { r ->
                    secondaryBox.addView(r.root, LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END; bottomMargin = ctx.dpi(6) })
                    r.root.setOnClickListener { p.run(tap, e.id, "more-info", card) }
                } }
                fun spacer() = View(ctx)
                when (alignState) {
                    "right" -> { states.addView(secondaryBox, LayoutParams(WRAP, WRAP)); states.addView(spacer(), LayoutParams(0, 1, 1f)); states.addView(primary.root, LayoutParams(WRAP, WRAP)) }
                    "center" -> { states.addView(spacer(), LayoutParams(0, 1, 1f)); states.addView(primary.root, LayoutParams(WRAP, WRAP)); states.addView(spacer(), LayoutParams(0, 1, 1f))
                        states.addView(secondaryBox, LayoutParams(WRAP, WRAP)); if (secondaryRows.isNotEmpty()) states.addView(spacer(), LayoutParams(0, 1, 1f)) }
                    else -> { states.addView(primary.root, LayoutParams(0, WRAP, 1f)); states.addView(secondaryBox, LayoutParams(WRAP, WRAP)) }
                }
                if (secondaryRows.isEmpty()) secondaryBox.visibility = GONE
                if (show.icon && alignIcon == "state") states.addView(iconView, LayoutParams(ctx.dpi((fontSize * 2).roundToInt()), ctx.dpi((fontSize * 2).roundToInt())).apply { gravity = Gravity.CENTER_VERTICAL; marginStart = ctx.dpi(8) })
                states.setPadding(side, 0, side, pad)
                addView(states, LayoutParams(MATCH, WRAP))
            }
            // Kennzahlen (style.js: .graph hat order 10, steht also nach .info)
            info.setPadding(side, 0, side, pad); info.visibility = GONE
            addView(info, LayoutParams(MATCH, WRAP))
            // Graph unten (margin-top: auto)
            addView(View(ctx), LayoutParams(MATCH, 0, 1f))
            if (show.graph != null) {
                // FlowRow beachtet kein Padding → Rahmen mit Abstand zum Graphen (Legende sonst direkt an den Pillen)
                legendBox.setPadding(side, 0, side, ctx.dpi(8)); legendBox.visibility = GONE
                legendBox.addView(legend, android.widget.FrameLayout.LayoutParams(MATCH, WRAP))
                addView(legendBox, LayoutParams(MATCH, WRAP))
                graph.lineWidth = lineWidth.toFloat()
                graph.roundCaps = show.fill == 0
                graph.labelFont = fontSize * 0.15f + 8.5f
                addView(graph, LayoutParams(MATCH, WRAP))
            }
            if (p.actionOf(tap, "more-info") != "none") { isClickable = true; setOnClickListener { p.run(tap, ents[0].id, "more-info", card) } }
            ents.map { it.id }.distinct().forEach { id -> p.bind(id) { onState(id) } }
            val every = if (updateInterval > 0) (updateInterval * 1000).toLong() else (ONE_HOUR / pph).toLong().coerceAtLeast(60_000L)
            StatsUtil.every(this, every) { if (updateInterval <= 0 || changed || !loadedOnce) load() }
            renderTexts()
        }

        private fun parseThresholds(): List<MiniGraphMath.Stop> {
            val a = card.optJSONArray("color_thresholds") ?: return emptyList()
            val raw = (0 until a.length()).mapNotNull { i ->
                when (val o = a.opt(i)) {
                    is JSONObject -> Theme.parse(o.optString("color"))?.let { c -> (if (o.has("value") && !o.isNull("value")) o.optDouble("value", Double.NaN).takeIf { !it.isNaN() } else null) to c }
                    is String -> Theme.parse(o)?.let { null to it }
                    else -> null
                }
            }
            val stops = M.interpolateStops(raw) ?: run { AppLog.add("mini-graph-card: color_thresholds need a value on the first and last entry"); return emptyList() }
            return M.computeThresholds(stops, card.optString("color_thresholds_transition", "smooth") == "hard")
        }

        // ---- Werte und Darstellung ----

        private fun parseColor(s: String): Int? = if (s == "var(--accent-color)") Theme.color("accent-color", 0xFFFF9800.toInt()) else Theme.parse(s)

        /** computeColor: Entitätsfarbe > Schwellenfarbe > line_color. */
        private fun colorOf(state: Any?, i: Int): Int {
            ents.getOrNull(i)?.color?.let { c -> parseColor(c)?.let { return it } }
            val v = M.parseJsFloat(state?.toString())?.takeIf { !it.isNaN() } ?: 0.0
            M.colorFor(thresholds, v)?.let { return it }
            return (lineColors.getOrNull(i) ?: lineColors[0]).let { parseColor(it) } ?: parseColor(lineColors[0]) ?: C.PRIMARY
        }

        private fun mapState(s: String): String = if (stateMap.isEmpty()) s else stateMap.indexOfFirst { it.first == s }.let { if (it >= 0) it.toString() else s }

        /** Aktueller Wert (Zustand oder Attribut) als Text, mit state_map in eine Position umgewandelt. */
        private fun rawValue(i: Int): String? {
            val e = ents[i]
            if (show.stateLast) values[i]?.lastOrNull()?.let { return M.jsNumber(it) }
            val st = p.state(e.id) ?: return null
            return e.attribute?.let { attr(st.attrs, it)?.toString() } ?: st.state
        }

        private fun stateText(v: String?): String {
            if (v == null) return "–"
            if (stateMap.isNotEmpty()) {
                val idx = v.toDoubleOrNull()?.takeIf { it == floor(it) }?.toInt()
                (if (idx != null) stateMap.getOrNull(idx)?.second else stateMap.firstOrNull { it.first == v }?.second)?.let { return it }
            }
            val n = M.parseJsFloat(v.replace(',', '.')) ?: return v
            return M.formatState(n, decimals, valueFactor, I18n.locale)
        }

        private fun uom(i: Int): String {
            val e = ents[i]
            e.unit?.let { return it }
            if (card.has("unit") && !card.isNull("unit")) return card.optString("unit")
            return if (e.attribute == null) p.state(e.id)?.attrs?.optString("unit_of_measurement").orEmpty() else ""
        }

        private fun nameOf(i: Int): String = ents[i].name ?: Ha.friendly(p.state(ents[i].id), ents[i].id)

        private fun onState(id: String) {
            val now = System.currentTimeMillis()
            var graphChanged = false
            ents.forEachIndexed { i, e ->
                if (e.id != id || !e.showGraph) return@forEachIndexed
                val h = hist[i] ?: return@forEachIndexed
                val st = p.state(id) ?: return@forEachIndexed
                val v = M.parseJsFloat(mapState(e.attribute?.let { attr(st.attrs, it)?.toString() } ?: st.state)) ?: return@forEachIndexed
                if (h.lastOrNull()?.v == v) return@forEachIndexed
                if (updateInterval > 0) { changed = true; return@forEachIndexed }
                h.add(MiniGraphMath.Pt(now, v))
                M.trim(h, M.endTime(now, groupBy, TimeZone.getDefault()) - (hours * ONE_HOUR).toLong())
                graphChanged = true
            }
            if (graphChanged) recompute() else scheduleTexts()
        }

        private fun scheduleTexts() { if (!scheduled) { scheduled = true; post(renderTask) } }

        private fun load() {
            // Antwort bleibt aus (Verbindung weg): nach 2 min erneut erlauben
            if (loading && System.currentTimeMillis() - loadStarted < 120_000L) return
            val c = p.client?.takeIf { it.ready } ?: run { if (!loadedOnce) p.act.later(2000) { load() }; return }
            val end = M.endTime(System.currentTimeMillis(), groupBy, TimeZone.getDefault())
            val start = end - (hours * ONE_HOUR).toLong()
            val idx = ents.indices.filter { ents[it].showGraph }
            if (idx.isEmpty()) { loadedOnce = true; return }
            loading = true; changed = false; loadStarted = System.currentTimeMillis()
            val result = HashMap<Int, MutableList<MiniGraphMath.Pt>>()
            val plain = idx.filter { ents[it].attribute == null }
            val withAttr = idx.filter { ents[it].attribute != null }
            var pending = (if (plain.isNotEmpty()) 1 else 0) + withAttr.size
            fun done() {
                if (--pending > 0) return
                loading = false; loadedOnce = true
                for (i in idx) {
                    val list = result[i] ?: ArrayList()
                    hist[i] = if (ents[i].fixed) list.lastOrNull()?.let { mutableListOf(it, it) } ?: ArrayList() else list
                }
                recompute()
            }
            fun base() = JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(end))
            if (plain.isNotEmpty()) {
                val ids = plain.map { ents[it].id }.distinct()
                val rid = c.request(base().put("entity_ids", JSONArray(ids)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                    val res = if (ok) msg.optJSONObject("result") else null
                    val parsed = plain.associateWith { parse(res?.optJSONArray(ents[it].id), null) }
                    post { result.putAll(parsed); done() }
                }
                if (rid < 0) post { done() }
            }
            for (i in withAttr) {
                val path = ents[i].attribute ?: continue
                val rid = c.request(base().put("entity_ids", JSONArray().put(ents[i].id)).put("minimal_response", false)
                    .put("no_attributes", false).put("significant_changes_only", false)) { ok, msg ->
                    val parsed = parse(if (ok) msg.optJSONObject("result")?.optJSONArray(ents[i].id) else null, path)
                    post { result[i] = parsed; done() }
                }
                if (rid < 0) post { done() }
            }
        }

        /** Verlauf (komprimiertes Format: s, a, lu, lc) → Zahlenpunkte; nicht numerische Zustände entfallen wie upstream. */
        private fun parse(a: JSONArray?, attribute: String?): MutableList<MiniGraphMath.Pt> {
            val out = ArrayList<MiniGraphMath.Pt>()
            if (a == null) return out
            for (j in 0 until a.length()) {
                val o = a.optJSONObject(j) ?: continue
                val s = if (attribute != null) attr(o.optJSONObject("a"), attribute)?.toString() ?: continue else o.optString("s")
                val v = M.parseJsFloat(mapState(s)) ?: continue
                val t = if (attribute == null && o.has("lc")) o.optDouble("lc") else o.optDouble("lu", o.optDouble("lc", 0.0))
                out += MiniGraphMath.Pt((t * 1000).toLong(), v)
            }
            return out
        }

        /** updateData ohne Abruf: gruppieren, Grenzen, Pfade; danach Texte. */
        private fun recompute() {
            val now = System.currentTimeMillis()
            val end = M.endTime(now, groupBy, TimeZone.getDefault())
            val graphOn = show.graph != null
            for (i in ents.indices) {
                val h = hist[i]
                values[i] = if (h.isNullOrEmpty() || !ents[i].showGraph) null else {
                    val func = ents[i].o.optString("aggregate_func").ifEmpty { aggregate }
                    M.calcValues(M.group(h, end, hours, pph), func).takeIf { it.isNotEmpty() }
                }
            }
            fun series(sec: Boolean) = ents.indices.filter { ents[it].showGraph && ents[it].secondary == sec }.mapNotNull { values[it] }
            val prim = series(false); val secd = series(true)
            bound = M.boundaries(prim.map { it.min() }, prim.map { it.max() }, lower, upper, bound, minRange)
            bound2 = M.boundaries(secd.map { it.min() }, secd.map { it.max() }, lower2, upper2, bound2, minRange2)
            if (graphOn) {
                buildGraph()
                fun lbl(b: DoubleArray) = stateText(M.jsNumber(b[1])) to stateText(M.jsNumber(b[0]))
                graph.labels = if (show.labels && prim.isNotEmpty()) lbl(bound) else null
                graph.labels2 = if (show.labelsSecondary && secd.isNotEmpty()) lbl(bound2) else null
                graph.invalidate()
            }
            renderTexts()
        }

        private fun buildGraph() {
            val mX = if (show.fill != 0) 0.0 else lineWidth
            val mY = lineWidth
            val gw = 500 - mX * 2
            val gh = height - mY * 4
            val n = hours * pph
            val lines = ArrayList<GraphView.Line>(); val bars = ArrayList<GraphView.Bar>()
            val visible = ents.count { it.showGraph }
            var graphPos = 0
            ents.forEachIndexed { i, e ->
                val v0 = values[i] ?: return@forEachIndexed
                val b = if (e.secondary) bound2 else bound
                val smoothing = when { e.o.has("smoothing") -> e.o.optBoolean("smoothing", true); card.has("smoothing") -> card.optBoolean("smoothing", true)
                    else -> !e.id.startsWith("binary_sensor.") }
                var xs = M.xCoords(v0.size, gw, mX, n)
                var vs = v0
                if (vs.size == 1) { xs = doubleArrayOf(xs[0], gw + mX); vs = doubleArrayOf(vs[0], vs[0]) }
                val ys = M.yCoords(vs, b[0], b[1], gh, mY, logarithmic)
                val stateColor = colorOf(p.state(e.id)?.state, i)
                if (show.graph == "bar") {
                    for (bar in M.bars(M.yCoords(v0, b[0], b[1], gh, mY, logarithmic), v0, graphPos, visible, barSpacing, gw, gh, mY, n))
                        bars += GraphView.Bar(bar[0].toFloat(), bar[1].toFloat(), bar[2].toFloat(), bar[3].toFloat(), colorOf(bar[4], i))
                    graphPos++
                    return@forEachIndexed
                }
                val seg = M.pathSegments(xs, ys, smoothing)
                val path = Path().apply {
                    moveTo(seg[0].toFloat(), seg[1].toFloat())
                    var k = 2
                    while (k + 3 < seg.size) { quadTo(seg[k].toFloat(), seg[k + 1].toFloat(), seg[k + 2].toFloat(), seg[k + 3].toFloat()); k += 4 }
                }
                val fill = if (show.fill != 0 && e.showFill) Path(path).apply {
                    val full = (gh + mY * 4).toFloat()
                    lineTo((gw - mX * 2).toFloat(), full); lineTo(xs[0].toFloat(), full); close()
                } else null
                val grad = if (thresholds.isNotEmpty() && e.color == null)
                    M.gradient(thresholds, b[0], b[1], logarithmic).let { g -> g.map { it.first }.toIntArray() to M.clampOffsets(g.map { it.second }) } else null
                val pts = if (show.points && e.showPoints) M.points(xs, ys, vs, smoothing) else null
                val ptColors = pts?.let { list -> IntArray(list.size / 3) { k -> if (grad != null) colorOf(list[k * 3 + 2], i) else stateColor } }
                lines += GraphView.Line(if (e.showLine) path else null, fill, stateColor, grad, pts?.let { l -> FloatArray(l.size) { l[it].toFloat() } }, ptColors)
            }
            graph.fillMode = show.fill
            graph.set(lines, bars)
        }

        private class StateRow(val root: LinearLayout, val indicator: View, val value: TextView, val unit: TextView)

        private fun stateRow(scale: Float): StateRow {
            val dens = resources.displayMetrics.density
            val root = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
            val ind = View(ctx).apply { visibility = GONE }
            val v = TextView(ctx).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize * 2.4f * scale); typeface = Theme.typeface(300)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false; setTextColor(C.TEXT) }
            val u = TextView(ctx).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize * 1.4f * scale); typeface = Theme.typeface(400)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false; setTextColor(C.TEXT); alpha = 0.6f }
            root.addView(ind, LayoutParams((10 * dens).roundToInt(), (10 * dens).roundToInt()).apply { gravity = Gravity.CENTER_VERTICAL; marginEnd = (6 * dens).roundToInt() })
            root.addView(v, LayoutParams(WRAP, WRAP).apply { marginEnd = (4 * dens).roundToInt() })
            root.addView(u, LayoutParams(WRAP, WRAP).apply { bottomMargin = (fontSize * 0.15f * scale * dens).roundToInt() })
            return StateRow(root, ind, v, u)
        }

        private fun bindState(r: StateRow, i: Int) {
            val raw = rawValue(i)
            r.value.text = stateText(raw)
            r.unit.text = uom(i)
            val e = ents[i]
            r.value.setTextColor(if (e.adaptive) colorOf(raw, i) else C.TEXT)
            r.indicator.visibility = if (e.showIndicator) VISIBLE else GONE
            if (e.showIndicator) r.indicator.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colorOf(raw, i)) }
        }

        private fun renderTexts() {
            val c0 = colorOf(rawValue(0), 0)
            if (show.name) {
                nameView.text = card.optString("name").ifEmpty { nameOf(0) }
                nameView.setTextColor(if (show.nameAdaptive) c0 else C.TEXT)
                nameView.alpha = if (show.nameAdaptive) 1f else 0.65f
            }
            (iconView as? IconView)?.set(card.optString("icon").ifEmpty { null }?.replace("hass:", "mdi:") ?: Ha.icon(ents[0].id, p.state(ents[0].id)),
                if (show.iconAdaptive) c0 else StateColor.ICON)
            if (show.state) {
                bindState(primary, 0)
                for ((i, r) in secondaryRows) bindState(r, i)
            }
            renderInfo()
            renderLegend()
        }

        private fun renderLegend() {
            if (show.graph == null) return
            val items = ents.indices.filter { ents[it].showGraph && ents[it].showLegend }
            if (items.size <= 1 || !show.legend) { legendBox.visibility = GONE; return }
            legendBox.visibility = VISIBLE
            val dens = resources.displayMetrics.density
            if (legend.childCount != items.size) {
                legend.removeAllViews()
                for (i in items) legend.addView(LinearLayout(ctx).apply {
                    orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding((fontSize * 0.4f * dens).roundToInt(), (fontSize * 0.4f * dens).roundToInt(), (fontSize * 0.4f * dens).roundToInt(), 0)
                    addView(View(ctx), LayoutParams((10 * dens).roundToInt(), (10 * dens).roundToInt()))
                    addView(TextView(ctx).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; alpha = 0.75f },
                        LayoutParams(WRAP, WRAP).apply { marginStart = (fontSize * 0.4f * dens).roundToInt() })
                    setOnClickListener { p.run(tap, ents[i].id, "more-info", card) }
                })
            }
            items.forEachIndexed { k, i ->
                val row = legend.getChildAt(k) as? LinearLayout ?: return@forEachIndexed
                val raw = rawValue(i)
                row.getChildAt(0).background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colorOf(raw, i)) }
                var text = nameOf(i)
                if (ents[i].showLegendState) {
                    text += " (${stateText(raw)}"
                    if (raw != "unavailable") { val u = uom(i); if (u != "%" && u.isNotEmpty()) text += " "; text += u }
                    text += ")"
                }
                (row.getChildAt(1) as? TextView)?.apply { this.text = text; setTextColor(C.TEXT) }
            }
        }

        private fun renderInfo() {
            val h = hist[0]
            if ((!show.extrema && !show.average) || h.isNullOrEmpty() || !ents[0].showGraph) { info.visibility = GONE; return }
            info.visibility = VISIBLE
            info.removeAllViews()
            val ex = M.extrema(h)
            val entries = ArrayList<Triple<String, Double, Long?>>()
            if (show.extrema) entries += Triple("Min", ex.min.v, ex.min.t)
            if (show.average) entries += Triple("Avg", ex.avg, null)
            if (show.extrema) entries += Triple("Max", ex.max.v, ex.max.t)
            val unit = uom(0)
            val fmt = timeFormat()
            entries.forEachIndexed { k, (type, v, t) ->
                val g = when (k) { 0 -> Gravity.START; entries.size - 1 -> Gravity.END; else -> Gravity.CENTER_HORIZONTAL }
                val col = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = g }
                fun tv(s: String, weight: Int, a: Float) = TextView(ctx).apply { text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, fontSize); typeface = Theme.typeface(weight)
                    setTextColor(C.TEXT); alpha = a; gravity = g; maxLines = 1 }
                col.addView(tv(type, 500, 0.9f))
                col.addView(tv("${stateText(M.jsNumber(v))} $unit".trim(), 400, 0.75f))
                col.addView(tv(t?.let { fmt.format(Date(it)) } ?: "", 400, 0.75f))
                info.addView(col, LayoutParams(0, WRAP, 1f))
            }
        }

        /** getTime: Stunde und Minute, ab 25 h mit Wochentag und Tag; hour24 sonst 12 h wie upstream. */
        private fun timeFormat(): SimpleDateFormat {
            val skel = (if (hours > 24) "EEEd" else "") + (if (hour24) "Hm" else "hm")
            return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(I18n.locale, skel), I18n.locale)
        }
    }

    private const val ONE_HOUR = MiniGraphMath.ONE_HOUR

    /** Zeichenfläche im SVG-Maßstab 500 × height (Breite skaliert), Beschriftungen in dp darüber. */
    @SuppressLint("ViewConstructor")
    private class GraphView(ctx: Context, private val vbH: Float) : View(ctx) {
        class Line(val path: Path?, val fill: Path?, val color: Int, val grad: Pair<IntArray, FloatArray>?, val pts: FloatArray?, val ptColors: IntArray?)
        class Bar(val x: Float, val y: Float, val w: Float, val h: Float, val color: Int)

        var lineWidth = 5f
        var roundCaps = false
        var fillMode = 1
        var labelFont = 10.6f
        /** Y-Beschriftungen (max, min) links bzw. rechts; null = keine. */
        var labels: Pair<String, String>? = null
        var labels2: Pair<String, String>? = null
        private var lines: List<Line> = emptyList()
        private var bars: List<Bar> = emptyList()
        private val dens = ctx.resources.displayMetrics.density
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        fun set(l: List<Line>, b: List<Bar>) { lines = l; bars = b; shaderCache.clear(); invalidate() }

        private val shaderCache = HashMap<Int, Shader>()

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else (width * vbH / 500f).roundToInt()
            setMeasuredDimension(width, hh)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); shaderCache.clear() }

        private fun gradShader(g: Pair<IntArray, FloatArray>): Shader =
            if (g.first.size == 1) LinearGradient(0f, 0f, 0f, vbH, g.first[0], g.first[0], Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, vbH, g.first, g.second, Shader.TileMode.CLAMP)

        override fun onDraw(c: Canvas) {
            if (width == 0 || vbH <= 0f) return
            val s = width / 500f
            c.save()
            c.scale(s, height / vbH)
            c.clipRect(0f, 0f, 500f, vbH)
            // Flächen (Maske mit 15 % bzw. fade 40 % → 15 % davon)
            lines.forEachIndexed { i, l ->
                val f = l.fill ?: return@forEachIndexed
                val base: Shader? = l.grad?.let { gradShader(it) }
                if (fillMode == 2) {
                    val fade = LinearGradient(0f, 0f, 0f, vbH, 0xFFFFFFFF.toInt(), 0x26FFFFFF, Shader.TileMode.CLAMP)
                    paint.shader = shaderCache.getOrPut(i) { if (base != null) ComposeShader(base, fade, PorterDuff.Mode.DST_IN)
                        else LinearGradient(0f, 0f, 0f, vbH, l.color or 0xFF000000.toInt(), (l.color and 0x00FFFFFF) or 0x26000000, Shader.TileMode.CLAMP) }
                    paint.color = if (base != null) 0xFF000000.toInt() else l.color; paint.alpha = (0.4f * 255).roundToInt()
                } else {
                    paint.shader = base
                    paint.color = l.color; paint.alpha = (0.15f * 255).roundToInt()
                }
                c.drawPath(f, paint)
                paint.shader = null
            }
            // Linien
            stroke.strokeWidth = lineWidth
            stroke.strokeCap = if (roundCaps) Paint.Cap.ROUND else Paint.Cap.BUTT
            stroke.strokeJoin = if (roundCaps) Paint.Join.ROUND else Paint.Join.MITER
            for (l in lines) {
                val path = l.path ?: continue
                stroke.shader = l.grad?.let { gradShader(it) }
                stroke.color = l.color
                if (l.grad != null) stroke.alpha = 255
                c.drawPath(path, stroke)
                stroke.shader = null
            }
            // Balken
            for (b in bars) { if (b.w <= 0f) continue; paint.color = b.color; c.drawRect(b.x, b.y, b.x + b.w, b.y + b.h, paint) }
            // Punkte: Hintergrundfarbe, Rand in Linienfarbe (line_width / 2), Radius line_width
            val bg = C.BG
            for (l in lines) {
                val pts = l.pts ?: continue
                var k = 0
                while (k + 2 < pts.size) {
                    paint.color = bg; c.drawCircle(pts[k], pts[k + 1], lineWidth, paint)
                    stroke.strokeWidth = lineWidth / 2; stroke.color = l.ptColors?.getOrNull(k / 3) ?: l.color
                    c.drawCircle(pts[k], pts[k + 1], lineWidth, stroke)
                    k += 3
                }
            }
            c.restore()
            labels?.let { drawLabels(c, it, false) }
            labels2?.let { drawLabels(c, it, true) }
        }

        /** .graph__labels: Pillen oben (max) und unten (min), 75 % Deckkraft, Hintergrund primary-background-color. */
        private fun drawLabels(c: Canvas, l: Pair<String, String>, right: Boolean) {
            val fs = labelFont * dens
            text.textSize = fs
            val pad = 0.6f * fs; val ph = 0.6f * fs; val pv = 0.2f * fs
            val fm = text.fontMetrics
            val boxH = (fm.descent - fm.ascent) + 2 * pv
            fun pill(s: String, top: Float) {
                val w = text.measureText(s) + 2 * ph
                val x = if (right) width - pad - w else pad
                rect.set(x, top, x + w, top + boxH)
                paint.color = HaUi.alpha(C.BG, 0.75f)
                c.drawRoundRect(rect, boxH / 2, boxH / 2, paint)
                text.color = HaUi.alpha(C.TEXT, 0.75f)
                c.drawText(s, x + ph, top + pv - fm.ascent, text)
            }
            pill(l.first, pad)
            pill(l.second, height - pad - boxH)
        }
    }
}

/** Reine Rechenlogik der Mini Graph Card (graph.js, buildConfig.js, main.js) ohne Android-Typen – testbar. Ab 3.2b6 (#50). */
internal object MiniGraphMath {
    const val ONE_HOUR = 3_600_000L
    const val MAX_BARS = 96
    val DEFAULT_COLORS = listOf("var(--accent-color)", "#3498db", "#e74c3c", "#9b59b6", "#f1c40f", "#2ecc71", "#1abc9c",
        "#34495e", "#e67e22", "#7f8c8d", "#27ae60", "#2980b9", "#8e44ad")

    /** Ein Verlaufseintrag: Zeit in ms, Zahlenwert. */
    class Pt(val t: Long, val v: Double)

    /** Grenze aus lower_bound/upper_bound: fest oder weich (`~50`). */
    class Bound(val v: Double, val soft: Boolean)

    class Stop(val value: Double, val color: Int)

    fun parseBound(o: Any?): Bound? = when (o) {
        is Number -> Bound(o.toDouble(), false)
        is String -> if (o.startsWith("~")) o.substring(1).trim().toDoubleOrNull()?.let { Bound(it, true) } else o.trim().toDoubleOrNull()?.let { Bound(it, false) }
        else -> null
    }

    /** buildConfig: group_by date/hour legt points_per_hour fest; Balken höchstens MAX_BARS. */
    fun pointsPerHour(configured: Double, groupBy: String, bar: Boolean, hours: Double, entities: Int): Double {
        var pph = when (groupBy) { "date" -> 1.0 / 24; "hour" -> 1.0; else -> configured.takeIf { it > 0 } ?: 0.5 }
        if (bar && hours * pph * entities > MAX_BARS) pph = MAX_BARS / (hours * entities)
        return pph
    }

    /** getEndDate: interval = jetzt, hour = nächste volle Stunde, date = nächste Mitternacht (Ortszeit). */
    fun endTime(now: Long, groupBy: String, tz: TimeZone): Long {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = now }
        when (groupBy) {
            "date" -> { cal.add(Calendar.DAY_OF_MONTH, 1); cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
            "hour" -> { cal.add(Calendar.HOUR_OF_DAY, 1); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
        }
        return cal.timeInMillis
    }

    /** parseFloat aus JavaScript: führende Zahl, sonst null. */
    fun parseJsFloat(s: String?): Double? {
        if (s == null) return null
        val m = Regex("^\\s*([-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?)").find(s) ?: return when (s.trim()) {
            "Infinity", "+Infinity" -> Double.POSITIVE_INFINITY; "-Infinity" -> Double.NEGATIVE_INFINITY; else -> null }
        return m.groupValues[1].toDoubleOrNull()
    }

    /** Zahl als Text wie JavaScript String(n) (ganze Zahlen ohne „.0“). */
    fun jsNumber(v: Double): String = if (v == floor(v) && abs(v) < 1e15) v.toLong().toString() else v.toString()

    /** Aggregatfunktionen aus graph.js. */
    fun aggregate(func: String, items: List<Double>): Double {
        if (items.isEmpty()) return Double.NaN
        return when (func) {
            "median" -> items.sorted().let { s -> val mid = (s.size - 1) / 2; if (s.size % 2 == 1) s[mid] else (s[mid] + s[mid + 1]) / 2 }
            "max" -> items.max()
            "min" -> items.min()
            "first" -> items.first()
            "last" -> items.last()
            "sum" -> items.sum()
            "delta" -> items.max() - items.min()
            "diff" -> items.last() - items.first()
            else -> items.sum() / items.size
        }
    }

    /**
     * Graph._reducer: Eintrag in seinen Abschnitt (0 = ältester); Einträge vor dem Fenster ersetzen Abschnitt 0,
     * Abschnitte ab ceil(hours × pph) entfallen (histGroups.length = …).
     */
    fun group(hist: List<Pt>, end: Long, hours: Double, pph: Double): List<List<Double>?> {
        val n = ceil(hours * pph).toInt().coerceAtLeast(1)
        val res = arrayOfNulls<MutableList<Double>>(n)
        for (p in hist) {
            val age = (end - p.t).toDouble()
            val interval = age / ONE_HOUR * pph - hours * pph
            if (interval < 0) {
                val key = floor(abs(interval)).toInt()
                if (key < n) (res[key] ?: ArrayList<Double>().also { res[key] = it }).add(p.v)
            } else res[0] = arrayListOf(p.v)
        }
        return res.toList()
    }

    /** Graph._calcPoints (nur Werte): leere Abschnitte übernehmen den letzten Wert (delta/diff: 0). */
    fun calcValues(groups: List<List<Double>?>, func: String): DoubleArray {
        var last: List<Double> = groups.firstOrNull { !it.isNullOrEmpty() } ?: return DoubleArray(0)
        val noCarry = func == "delta" || func == "diff"
        return DoubleArray(groups.size) { i ->
            val g = groups[i]
            if (!g.isNullOrEmpty()) { last = g; aggregate(func, g) }
            else if (noCarry) 0.0 else last.last().takeIf { !it.isNaN() } ?: 0.0
        }
    }

    /** x je Punkt: xRatio = Breite / (hours × pph − 1), nicht endlich → Breite. */
    fun xCoords(count: Int, width: Double, marginX: Double, n: Double): DoubleArray {
        val r = (width / (n - 1)).let { if (it.isFinite()) it else width }
        return DoubleArray(count) { r * it + marginX }
    }

    /** Graph._calcY (optional logarithmisch). */
    fun yCoords(values: DoubleArray, min: Double, max: Double, height: Double, marginY: Double, log: Boolean): DoubleArray {
        fun t(v: Double) = if (log) log10(max(1.0, v)) else v
        val lo = t(min); val hi = t(max)
        val ratio = ((hi - lo) / height).let { if (it == 0.0 || it.isNaN()) 1.0 else it }
        return DoubleArray(values.size) { height - (t(values[it]) - lo) / ratio + marginY * 2 }
    }

    /**
     * Graph.getPath als Segmente: [x0, y0, (cx, cy, x, y)…] für moveTo + quadTo. Geglättet endet jedes Segment auf dem
     * Mittelpunkt zum nächsten Punkt (Kontrollpunkt = Datenpunkt), zum Schluss bis zum letzten Punkt.
     */
    fun pathSegments(xs: DoubleArray, ys: DoubleArray, smoothing: Boolean): DoubleArray {
        val n = xs.size
        if (n == 0) return DoubleArray(0)
        val out = ArrayList<Double>(4 * n + 2)
        out += xs[0]; out += ys[0]
        for (i in 1 until n) {
            out += xs[i - 1]; out += ys[i - 1]
            if (smoothing) { out += (xs[i - 1] - xs[i]) / 2 + xs[i]; out += (ys[i - 1] - ys[i]) / 2 + ys[i] } else { out += xs[i]; out += ys[i] }
        }
        out += xs[n - 1]; out += ys[n - 1]; out += xs[n - 1]; out += ys[n - 1]
        return out.toDoubleArray()
    }

    /** Graph.getPoints: [x, y, wert]…; geglättet die Mittelpunkte (Wert = Mittel der Nachbarn). */
    fun points(xs: DoubleArray, ys: DoubleArray, vs: DoubleArray, smoothing: Boolean): DoubleArray {
        val out = ArrayList<Double>()
        if (smoothing) for (i in 1 until xs.size) {
            out += (xs[i - 1] - xs[i]) / 2 + xs[i]; out += (ys[i - 1] - ys[i]) / 2 + ys[i]; out += (vs[i - 1] + vs[i]) / 2
        } else for (i in xs.indices) { out += xs[i]; out += ys[i]; out += vs[i] }
        return out.toDoubleArray()
    }

    /** Graph.getBars: je Wert [x, y, breite, höhe, wert]. */
    fun bars(ys: DoubleArray, vs: DoubleArray, position: Int, total: Int, spacing: Double, width: Double, height: Double, marginY: Double, n: Double): List<DoubleArray> {
        val xRatio = ((width - spacing) / ceil(n)) / total.coerceAtLeast(1)
        return ys.indices.map { i -> doubleArrayOf(xRatio * i * total + xRatio * position + spacing, ys[i], xRatio - spacing, height - ys[i] + marginY * 4, vs[i]) }
    }

    /** getBoundary: ohne Vorgabe aus den Daten (leer → bisherige Grenze), fest, oder weich (`~`) mit den Daten. */
    fun boundary(isMin: Boolean, data: List<Double>, cfg: Bound?, fallback: Double): Double {
        val ext = if (data.isEmpty()) null else if (isMin) data.min() else data.max()
        if (cfg == null) return ext?.takeIf { !it.isNaN() } ?: fallback
        if (!cfg.soft) return cfg.v
        return if (ext == null) cfg.v else if (isMin) min(cfg.v, ext) else max(cfg.v, ext)
    }

    /** getBoundaries inkl. min_bound_range (Verteilung auf die nicht festen Seiten wie upstream). */
    fun boundaries(mins: List<Double>, maxs: List<Double>, lower: Bound?, upper: Bound?, fallback: DoubleArray, minRange: Double?): DoubleArray {
        var lo = boundary(true, mins, lower, fallback[0])
        var hi = boundary(false, maxs, upper, fallback[1])
        if (minRange != null) {
            val diff = minRange - abs(lo - hi)
            if (diff > 0) {
                val w0 = if ((lower != null && !lower.soft) || upper == null) 0 else 1
                val w1 = if ((upper != null && !upper.soft) || lower == null) 0 else 1
                val sum = w0 + w1
                if (sum > 0) { lo -= diff * w0 / sum; hi += diff * w1 / sum } else { lo -= diff / 2; hi += diff / 2 }
            }
        }
        return doubleArrayOf(lo, hi)
    }

    /** Älteste Einträge vor `start` abschneiden, den letzten davor aber behalten (Ausgangswert). */
    fun trim(h: MutableList<Pt>, start: Long) {
        val k = h.indexOfLast { it.t <= start }
        if (k > 0) h.subList(0, k).clear()
    }

    class Extrema(val min: Pt, val max: Pt, val avg: Double)

    /** updateExtrema: erster kleinster/größter Eintrag, einfacher Mittelwert. */
    fun extrema(h: List<Pt>): Extrema {
        var lo = h[0]; var hi = h[0]
        for (p in h) { if (p.v < lo.v) lo = p; if (p.v > hi.v) hi = p }
        return Extrema(lo, hi, h.sumOf { it.v } / h.size)
    }

    // ---- Farben ----

    /** d3 interpolateRgb (Gamma 1) auf ARGB. */
    fun lerpColor(a: Int, b: Int, t: Double): Int {
        fun ch(sh: Int): Int { val x = (a ushr sh) and 0xFF; val y = (b ushr sh) and 0xFF; return (x + (y - x) * t).roundToInt().coerceIn(0, 255) }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** interpolateStops: Schwellen ohne `value` linear zwischen den benachbarten Werten; erste und letzte brauchen einen Wert. */
    fun interpolateStops(raw: List<Pair<Double?, Int>>): List<Stop>? {
        if (raw.isEmpty()) return emptyList()
        val first = raw.first().first ?: return null
        raw.last().first ?: return null
        var left = 0; var leftV = first
        return raw.mapIndexed { i, (v, c) ->
            if (v != null) { left = i; leftV = v; Stop(v, c) }
            else {
                val right = (i until raw.size).first { raw[it].first != null }
                val rightV = raw[right].first ?: leftV
                Stop(leftV + (rightV - leftV) / (right - left) * (i - left), c)
            }
        }
    }

    /** computeThresholds: absteigend sortiert; `hard` mit Zwischenstufen knapp unter jedem Wert. */
    fun computeThresholds(stops: List<Stop>, hard: Boolean): List<Stop> {
        val s = stops.sortedByDescending { it.value }
        if (!hard) return s
        return s.flatMapIndexed { i, st -> listOf(st, Stop(st.value - 0.0001, s.getOrNull(i + 1)?.color ?: st.color)) }
    }

    /** computeColor (Schwellenteil): Farbe zum Wert, zwischen zwei Schwellen interpoliert; null ohne Schwellen. */
    fun colorFor(th: List<Stop>, state: Double): Int? {
        if (th.isEmpty()) return null
        val idx = th.indexOfFirst { it.value < state }
        return when {
            idx > 0 -> { val c1 = th[idx]; val c2 = th[idx - 1]; lerpColor(c2.color, c1.color, (c2.value - state) / (c2.value - c1.value)) }
            idx == 0 -> th[0].color
            else -> th.last().color
        }
    }

    /** computeGradient: (Farbe, Versatz in %) je Schwelle für die Grenzen min/max des Graphen. */
    fun gradient(th: List<Stop>, min: Double, max: Double, log: Boolean): List<Pair<Int, Double>> {
        fun l(v: Double) = log10(max(1.0, v))
        val scale = if (log) l(max) - l(min) else max - min
        return th.mapIndexed { i, st ->
            var color = st.color
            val next = th.getOrNull(i + 1); val prev = th.getOrNull(i - 1)
            if (st.value > max && next != null) color = lerpColor(next.color, st.color, (max - next.value) / (st.value - next.value))
            else if (st.value < min && prev != null) color = lerpColor(prev.color, st.color, (prev.value - min) / (prev.value - st.value))
            val offset = if (scale <= 0) 0.0 else if (log) (l(max) - l(st.value)) * (100 / scale) else (max - st.value) * (100 / scale)
            color to offset
        }
    }

    /** SVG-Verlaufsstopps: auf 0…1 begrenzt und nie fallend (wie der Browser sie auswertet). */
    fun clampOffsets(pct: List<Double>): FloatArray {
        var prev = 0f
        return FloatArray(pct.size) { i -> max(prev, (pct[i] / 100).toFloat().coerceIn(0f, 1f)).also { prev = it } }
    }

    // ---- Zahlen ----

    /** computeState: value_factor (Zehnerpotenz), `decimals` fest, sonst auf 2 Stellen gerundet; Tausendertrennung. */
    fun formatState(v: Double, decimals: Int?, valueFactor: Int, locale: Locale): String {
        if (v.isNaN()) return "NaN"
        val f = 10.0.pow(valueFactor)
        val nf = NumberFormat.getNumberInstance(locale)
        return if (decimals == null || decimals < 0) {
            nf.minimumFractionDigits = 0; nf.maximumFractionDigits = 3
            nf.format(Math.round(v * f * 100) / 100.0)
        } else {
            val x = 10.0.pow(decimals)
            nf.minimumFractionDigits = decimals; nf.maximumFractionDigits = decimals
            nf.format(Math.round(v * f * x) / x)
        }
    }
}
