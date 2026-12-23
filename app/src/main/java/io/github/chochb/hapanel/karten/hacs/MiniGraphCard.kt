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
import kotlin.math.sqrt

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
 * Ab 3.4.1b9 Stand v0.14.0: Raster mit hours × pph + 1 Punkten (linker Rand aus dem Wert vor dem Fenster, sum/delta/diff
 * ab 0), Lücken bei unavailable/nicht numerisch, `smoothing` true/`cubic` = monotone kubische Bézierkurve mit `tension`
 * (Vorgabe 0,9), `quadratic` = bisherige Mittelpunkt-Kurve, Vorgabe aus isNumericEntity; `y_axis.primary/secondary`
 * (lower_bound, upper_bound, min_bound_range, decimals) mit Übernahme der alten Schlüssel, `state_map` als Objekt
 * (`map`, `keep_values` mit value/tolerance/min/max), `baseline` (Fläche und Balken), `bar_spacing_group`,
 * `line_style` (stroke-dasharray), `group_by` week/12h/30min/15min, Farbverlauf mit Rändern wie computeGradient.
 * Nicht umgesetzt: statische Linien (`static_value`/`static`), `y_axis.zero_position`/`invert`, `datetime_format`,
 * `time_zone`, `state_map` je Entität/Achse.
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
                       "min_bound_range_secondary", "smoothing", "state_map", "value_factor", "logarithmic", "show",
                       "y_axis", "tension", "baseline", "bar_spacing_group", "line_style", "decimals_primary_labels",
                       "decimals_secondary_labels"],
              "values": {
                "aggregate_func": {"allowed": ["avg", "median", "min", "max", "first", "last", "sum", "delta", "diff"]},
                "group_by": {"allowed": ["interval", "date", "hour", "week", "12h", "30min", "15min"]},
                "smoothing": {"allowed": [true, false, "cubic", "quadratic"]},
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
        val lineStyle: String? = o.optString("line_style").ifEmpty { null }
        val baseline: Double? = MiniGraphMath.num(o.opt("baseline"))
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
        private val groupBy = M.checkGroupBy(card.optString("group_by", "interval"), hours)
        private val pph = M.pointsPerHour(card.optDouble("points_per_hour", 0.5), groupBy, show.graph == "bar", hours, ents.size)
        private val aggregate = card.optString("aggregate_func", "avg")
        private val height = card.optDouble("height", 100.0).coerceAtLeast(0.0)
        private val lineWidth = card.optDouble("line_width", 5.0).coerceAtLeast(0.0)
        private val barSpacing = card.optDouble("bar_spacing", 4.0).let { if (it < 0) -1.0 else it }
        private val barSpacingGroup = M.num(card.opt("bar_spacing_group"))?.takeIf { it >= 0 } ?: if (barSpacing < 0) 4.0 else barSpacing
        private val tension = M.num(card.opt("tension"))?.takeIf { it in 0.1..1.2 } ?: 0.9
        private val baseline = M.num(card.opt("baseline"))
        private val yAxis = card.optJSONObject("y_axis")
        /** migrateYaxisConfig: neuer Schlüssel in y_axis.<achse> vor dem alten. */
        private fun axisOpt(axis: String, key: String, legacy: String): Any? =
            yAxis?.optJSONObject(axis)?.opt(key)?.takeIf { it != JSONObject.NULL } ?: card.opt(legacy)?.takeIf { it != JSONObject.NULL }
        private val labelDecimals: Int? = M.num(axisOpt("primary", "decimals", "decimals_primary_labels"))?.toInt()
        private val labelDecimals2: Int? = M.num(axisOpt("secondary", "decimals", "decimals_secondary_labels"))?.toInt()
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
        private val stateMapObj = card.optJSONObject("state_map")
        /** migrateStateMapConfig: Liste (kurz) oder Objekt mit `map`. */
        private val stateMapArr: JSONArray? = stateMapObj?.optJSONArray("map") ?: card.optJSONArray("state_map")
        /** keep_values: Werte bleiben, nur Beschriftungen für passende Zahlen. */
        private val keepValues = stateMapObj?.optBoolean("keep_values", false) == true
        private val stateMap: List<Pair<String, String>> = if (keepValues) emptyList() else stateMapArr?.let { a ->
            (0 until a.length()).mapNotNull { i -> when (val s = a.opt(i)) {
                is String -> s to s
                is JSONObject -> s.optString("value").let { v -> v to s.optString("label").ifEmpty { v } }
                else -> null } } } ?: emptyList()
        private val relaxedMap: List<JSONObject> = if (!keepValues) emptyList() else stateMapArr?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        private val lineColors: List<String> = when (val lc = card.opt("line_color")) {
            is String -> listOf(lc) + M.DEFAULT_COLORS
            is JSONArray -> (0 until lc.length()).map { lc.optString(it) }.ifEmpty { M.DEFAULT_COLORS }
            else -> M.DEFAULT_COLORS
        }
        private val thresholds: List<MiniGraphMath.Stop> = parseThresholds()
        private val lower = M.parseBound(axisOpt("primary", "lower_bound", "lower_bound"))
        private val upper = M.parseBound(axisOpt("primary", "upper_bound", "upper_bound"))
        private val lower2 = M.parseBound(axisOpt("secondary", "lower_bound", "lower_bound_secondary"))
        private val upper2 = M.parseBound(axisOpt("secondary", "upper_bound", "upper_bound_secondary"))
        private val minRange = M.num(axisOpt("primary", "min_bound_range", "min_bound_range"))
        private val minRange2 = M.num(axisOpt("secondary", "min_bound_range", "min_bound_range_secondary"))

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
            if (relaxedMap.isNotEmpty()) M.parseJsFloat(v.replace(',', '.'))?.let { n -> M.relaxedLabel(relaxedMap, n)?.let { return it } }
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
                val v = M.parseJsFloat(mapState(e.attribute?.let { attr(st.attrs, it)?.toString() } ?: st.state)) ?: Double.NaN
                h.lastOrNull()?.v?.let { last -> if (last == v || (last.isNaN() && v.isNaN())) return@forEachIndexed }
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

        /** Verlauf (komprimiertes Format: s, a, lu, lc) → Zahlenpunkte; nicht numerisch/unavailable/fehlendes Attribut = NaN (Lücke, v0.14). */
        private fun parse(a: JSONArray?, attribute: String?): MutableList<MiniGraphMath.Pt> {
            val out = ArrayList<MiniGraphMath.Pt>()
            if (a == null) return out
            for (j in 0 until a.length()) {
                val o = a.optJSONObject(j) ?: continue
                val s = if (attribute != null) attr(o.optJSONObject("a"), attribute)?.toString() else o.optString("s")
                val v = s?.let { M.parseJsFloat(mapState(it)) } ?: Double.NaN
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
                    M.calcValues(M.group(h, end, hours, pph), func).let { v -> if (show.graph == "bar") v.copyOfRange(1, v.size) else v }
                        .takeIf { v -> v.any { !it.isNaN() } }
                }
            }
            fun series(sec: Boolean) = ents.indices.filter { ents[it].showGraph && ents[it].secondary == sec }.mapNotNull { values[it] }
            val prim = series(false); val secd = series(true)
            bound = M.boundaries(prim.map { M.nanMin(it) }, prim.map { M.nanMax(it) }, lower, upper, bound, minRange)
            bound2 = M.boundaries(secd.map { M.nanMin(it) }, secd.map { M.nanMax(it) }, lower2, upper2, bound2, minRange2)
            if (graphOn) {
                buildGraph()
                fun lbl(b: DoubleArray, d: Int?) = if (d != null && d >= 0) M.formatState(b[1], d, valueFactor, I18n.locale) to M.formatState(b[0], d, valueFactor, I18n.locale)
                    else stateText(M.jsNumber(b[1])) to stateText(M.jsNumber(b[0]))
                graph.labels = if (show.labels && prim.isNotEmpty()) lbl(bound, labelDecimals) else null
                graph.labels2 = if (show.labelsSecondary && secd.isNotEmpty()) lbl(bound2, labelDecimals2) else null
                graph.invalidate()
            }
            renderTexts()
        }

        /** _getDefaultSmoothing: isNumericEntity (counter/input_number/number; sensor mit Einheit oder state_class). */
        private fun numericEntity(id: String): Boolean = when (id.substringBefore('.')) {
            "counter", "input_number", "number" -> true
            "sensor" -> p.state(id)?.attrs?.let { a -> a.optString("unit_of_measurement").isNotBlank() || a.optString("state_class").isNotBlank() } ?: true
            else -> false
        }

        /** 0 = gerade, 1 = quadratic, 2 = cubic (true). */
        private fun smoothingOf(e: Ent): Int {
            val v = e.o.opt("smoothing")?.takeIf { it != JSONObject.NULL } ?: card.opt("smoothing")?.takeIf { it != JSONObject.NULL } ?: numericEntity(e.id)
            return when (v) { true, "true", "cubic" -> 2; "quadratic" -> 1; else -> 0 }
        }

        private fun dash(s: String?): FloatArray? = s?.split(',', ' ')?.mapNotNull { it.trim().toFloatOrNull() }?.filter { it >= 0 }
            ?.let { l -> if (l.isEmpty() || l.all { it == 0f }) null else (if (l.size % 2 == 1) l + l else l).toFloatArray() }

        private fun buildGraph() {
            val allBars = show.graph == "bar"
            val mX = if (allBars) 5.0 else if (show.fill != 0) 0.0 else lineWidth
            val mY = if (allBars) 5.0 else lineWidth
            val gw = 500 - mX * 2
            val gh = height - mY * 4
            val buckets = ceil(hours * pph).coerceAtLeast(1.0)
            val lines = ArrayList<GraphView.Line>(); val bars = ArrayList<GraphView.Bar>()
            val visible = ents.count { it.showGraph }
            var graphPos = 0
            ents.forEachIndexed { i, e ->
                val v0 = values[i] ?: return@forEachIndexed
                val b = if (e.secondary) bound2 else bound
                val baseY = M.baselineY(e.baseline ?: baseline, b[0], b[1], gh, mY, logarithmic)
                val stateColor = colorOf(p.state(e.id)?.state, i)
                if (allBars) {
                    for (bar in M.bars(M.yCoords(v0, b[0], b[1], gh, mY, logarithmic), v0, graphPos, visible, barSpacing, barSpacingGroup, gw, mX, baseY))
                        bars += GraphView.Bar(bar[0].toFloat(), bar[1].toFloat(), bar[2].toFloat(), bar[3].toFloat(), colorOf(bar[4], i))
                    graphPos++
                    return@forEachIndexed
                }
                val mode = smoothingOf(e)
                val xs = M.xCoords(v0.size, gw, mX, buckets)
                val ys = M.yCoords(v0, b[0], b[1], gh, mY, logarithmic)
                val segs = M.lineSegments(xs, ys, mode, tension)
                fun toPath(fill: Boolean) = Path().apply {
                    for (sg in segs) {
                        for (cmd in sg.cmds) when (cmd.size) {
                            3 -> if (cmd[0] == 0.0) moveTo(cmd[1].toFloat(), cmd[2].toFloat()) else lineTo(cmd[1].toFloat(), cmd[2].toFloat())
                            5 -> quadTo(cmd[1].toFloat(), cmd[2].toFloat(), cmd[3].toFloat(), cmd[4].toFloat())
                            7 -> cubicTo(cmd[1].toFloat(), cmd[2].toFloat(), cmd[3].toFloat(), cmd[4].toFloat(), cmd[5].toFloat(), cmd[6].toFloat())
                        }
                        if (fill) { lineTo(sg.lastX.toFloat(), baseY.toFloat()); lineTo(sg.firstX.toFloat(), baseY.toFloat()); close() }
                    }
                }
                if (segs.isEmpty()) return@forEachIndexed
                val path = toPath(false)
                val fill = if (show.fill != 0 && e.showFill) toPath(true) else null
                val grad = if (thresholds.isNotEmpty() && e.color == null)
                    M.gradient(thresholds, b[0], b[1], logarithmic, gh, mY).let { g -> g.map { it.first }.toIntArray() to M.clampOffsets(g.map { it.second }) } else null
                val pts = if (show.points && e.showPoints) M.points(xs, ys, v0, mode == 1) else null
                val ptColors = pts?.let { list -> IntArray(list.size / 3) { k -> if (grad != null) colorOf(list[k * 3 + 2], i) else stateColor } }
                lines += GraphView.Line(if (e.showLine) path else null, fill, stateColor, grad, pts?.let { l -> FloatArray(l.size) { l[it].toFloat() } }, ptColors,
                    dash(e.lineStyle ?: card.optString("line_style").ifEmpty { null }))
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
            val ex = M.extrema(h) ?: run { info.visibility = GONE; return }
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
        class Line(val path: Path?, val fill: Path?, val color: Int, val grad: Pair<IntArray, FloatArray>?, val pts: FloatArray?, val ptColors: IntArray?,
                   val dash: FloatArray? = null)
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
                stroke.pathEffect = l.dash?.let { android.graphics.DashPathEffect(it, 0f) }
                c.drawPath(path, stroke)
                stroke.shader = null; stroke.pathEffect = null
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

    /** Zahl oder Zahl als Text (checkNumericOption allowString), sonst null. */
    fun num(o: Any?): Double? = when (o) { is Number -> o.toDouble().takeIf { it.isFinite() }; is String -> o.trim().toDoubleOrNull()?.takeIf { it.isFinite() }; else -> null }

    /** GROUP_BY_RULES: Stunden je Gruppe; null = interval. */
    fun groupHours(groupBy: String): Double? = when (groupBy) { "week" -> 168.0; "date" -> 24.0; "12h" -> 12.0; "hour" -> 1.0; "30min" -> 0.5; "15min" -> 0.25; else -> null }

    /** checkGroupBy: unbekannt oder hours_to_show kein Vielfaches der Gruppe → interval. */
    fun checkGroupBy(groupBy: String, hours: Double): String {
        val h = groupHours(groupBy) ?: return "interval"
        return if (hours < h || hours % h != 0.0) "interval" else groupBy
    }

    /** buildConfig: group_by legt points_per_hour fest (checkPointsPerHour); Balken höchstens MAX_BARS. */
    fun pointsPerHour(configured: Double, groupBy: String, bar: Boolean, hours: Double, entities: Int): Double {
        var pph = groupHours(groupBy)?.let { 1.0 / it } ?: (configured.takeIf { it > 0 } ?: 0.5)
        if (bar && hours * pph * entities > MAX_BARS) pph = MAX_BARS / (hours * entities)
        return pph
    }

    /** getIntervalEndDate: interval = jetzt, sonst Ende der laufenden Gruppe (Ortszeit), week = nächster Montag 0 Uhr. */
    fun endTime(now: Long, groupBy: String, tz: TimeZone): Long {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = now }
        when (groupBy) {
            "date" -> { cal.add(Calendar.DAY_OF_MONTH, 1); cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
            "hour" -> { cal.add(Calendar.HOUR_OF_DAY, 1); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
            "week" -> { val d = cal.get(Calendar.DAY_OF_WEEK) - 1; cal.add(Calendar.DAY_OF_MONTH, if (d == 0) 1 else 8 - d)
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
            "12h" -> { if (cal.get(Calendar.HOUR_OF_DAY) < 12) cal.set(Calendar.HOUR_OF_DAY, 12) else { cal.add(Calendar.DAY_OF_MONTH, 1); cal.set(Calendar.HOUR_OF_DAY, 0) }
                cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
            "30min", "15min" -> { val step = if (groupBy == "30min") 30 else 15; val m = cal.get(Calendar.MINUTE)
                cal.set(Calendar.MINUTE, 0); cal.add(Calendar.MINUTE, ceil((m + 1) / step.toDouble()).toInt() * step); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0) }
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

    /** aggregate.js (v0.14): NaN-Einträge zählen nicht; first/last nehmen den Eintrag wie er ist; ohne Zahl NaN. */
    fun aggregate(func: String, items: List<Double>): Double {
        if (items.isEmpty()) return Double.NaN
        val nums = items.filter { !it.isNaN() }
        return when (func) {
            "first" -> items.first()
            "last" -> items.last()
            "diff" -> items.last() - items.first()
            else -> if (nums.isEmpty()) Double.NaN else when (func) {
                "median" -> nums.sorted().let { s -> val mid = s.size / 2; if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2 }
                "max" -> nums.max()
                "min" -> nums.min()
                "sum" -> nums.sum()
                "delta" -> nums.max() - nums.min()
                else -> nums.sum() / nums.size
            }
        }
    }

    fun nanMin(a: DoubleArray): Double = a.filter { !it.isNaN() }.minOrNull() ?: Double.NaN
    fun nanMax(a: DoubleArray): Double = a.filter { !it.isNaN() }.maxOrNull() ?: Double.NaN

    /** state_map keep_values: Beschriftung zur Zahl (value ± tolerance oder [min, max)), sonst null. */
    fun relaxedLabel(map: List<JSONObject>, v: Double): String? {
        for (m in map) {
            val lo = num(m.opt("min")); val hi = num(m.opt("max")); val value = num(m.opt("value"))
            val hit = if (lo != null || hi != null) (lo == null || v >= lo) && (hi == null || v < hi)
                else value != null && abs(v - value) <= (num(m.opt("tolerance")) ?: 0.0)
            if (hit) return m.optString("label").ifEmpty { null } ?: value?.let { jsNumber(it) }
        }
        return null
    }

    /**
     * Graph._reducer: Eintrag in seinen Abschnitt (0 = ältester); Einträge vor dem Fenster ersetzen Abschnitt 0,
     * Schlüssel höchstens ceil(hours × pph) − 1 (v0.14: Einträge am Ende landen im letzten Abschnitt).
     */
    fun group(hist: List<Pt>, end: Long, hours: Double, pph: Double): List<List<Double>?> {
        val n = ceil(hours * pph).toInt().coerceAtLeast(1)
        val res = arrayOfNulls<MutableList<Double>>(n)
        for (p in hist) {
            val age = (end - p.t).toDouble()
            val interval = age / ONE_HOUR * pph - hours * pph
            if (interval < 0) {
                val key = floor(abs(interval)).toInt()
                val k = min(key, n - 1)
                (res[k] ?: ArrayList<Double>().also { res[k] = it }).add(p.v)
            } else res[0] = arrayListOf(p.v)
        }
        return res.toList()
    }

    /**
     * Graph._calcPoints (v0.14, nur Werte): groups.size + 1 Punkte; Punkt 0 = erster Eintrag von Abschnitt 0 (sum/delta/diff: 0),
     * danach je Abschnitt der Aggregatwert, leere Abschnitte übernehmen den letzten Wert; ohne Wert NaN (Lücke).
     */
    fun calcValues(groups: List<List<Double>?>, func: String): DoubleArray {
        val zeroStart = func == "sum" || func == "delta" || func == "diff"
        var last = Double.NaN
        return DoubleArray(groups.size + 1) { i ->
            if (i == 0) groups.firstOrNull()?.firstOrNull()?.let { f -> last = if (f.isNaN()) Double.NaN else if (zeroStart) 0.0 else f }
            else groups[i - 1]?.takeIf { it.isNotEmpty() }?.let { last = aggregate(func, it) }
            last
        }
    }

    /** x je Punkt: xRatio = Breite / Anzahl Abschnitte, nicht endlich → Breite. */
    fun xCoords(count: Int, width: Double, marginX: Double, buckets: Double): DoubleArray {
        val r = (width / buckets).let { if (it.isFinite()) it else width }
        return DoubleArray(count) { r * it + marginX }
    }

    /** baselineY: ohne baseline unten; sonst y des Werts, in den Randbereichen an die Kante geschoben. */
    fun baselineY(baseline: Double?, min: Double, max: Double, height: Double, marginY: Double, log: Boolean): Double {
        val bottom = height + marginY * 4
        if (baseline == null || min.isNaN() || max.isNaN()) return bottom
        val y = yCoords(doubleArrayOf(baseline), min, max, height, marginY, log)[0]
        return when { y.isNaN() -> bottom; y <= marginY * 2 -> 0.0; y >= height + marginY * 2 -> bottom; else -> y }
    }

    /** Graph._calcY (optional logarithmisch). */
    fun yCoords(values: DoubleArray, min: Double, max: Double, height: Double, marginY: Double, log: Boolean): DoubleArray {
        fun t(v: Double) = if (log) log10(max(1.0, v)) else v
        val lo = t(min); val hi = t(max)
        val ratio = ((hi - lo) / height).let { if (it == 0.0 || it.isNaN()) 1.0 else it }
        return DoubleArray(values.size) { height - (t(values[it]) - lo) / ratio + marginY * 2 }
    }

    /** Ein zusammenhängender Abschnitt: Befehle [0|1, x, y] moveTo/lineTo, [2, cx, cy, x, y] quadTo, [3, …6] cubicTo. */
    class Seg(val cmds: List<DoubleArray>, val firstX: Double, val lastX: Double)

    /** getMonotoneTangent: harmonische Tangente, 0 bei Spitze/flach/Rand. */
    fun monotoneTangent(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Double {
        val dx1 = bx - ax; val dx2 = cx - bx
        val d1 = if (dx1 > 0) (by - ay) / dx1 else 0.0
        val d2 = if (dx2 > 0) (cy - by) / dx2 else 0.0
        if (d1 * d2 <= 0) return 0.0
        val w1 = 2 * dx2 + dx1; val w2 = dx2 + 2 * dx1
        return (w1 + w2) / (w1 / d1 + w2 / d2)
    }

    /**
     * Graph.getLineAndFill (v0.14): NaN trennt Abschnitte; mode 0 gerade, 1 quadratic (Mittelpunkte, Kontrollpunkt =
     * Datenpunkt), 2 cubic (monotone Bézierkurve mit tension und Fritsch-Carlson-Begrenzung). Einzelpunkt: moveTo + lineTo.
     */
    fun lineSegments(xs: DoubleArray, ys: DoubleArray, mode: Int, tension: Double): List<Seg> {
        val out = ArrayList<Seg>()
        val n = xs.size
        var i = 0
        while (i < n) {
            if (ys[i].isNaN()) { i++; continue }
            var j = i
            while (j + 1 < n && !ys[j + 1].isNaN()) j++
            val cmds = ArrayList<DoubleArray>()
            cmds += doubleArrayOf(0.0, xs[i], ys[i])
            if (j == i) cmds += doubleArrayOf(1.0, xs[i], ys[i])
            else if (mode == 2) for (k in i + 1..j) {
                val p0 = if (k - 2 >= i) k - 2 else k - 1
                val p1 = k - 1; val p3 = if (k + 1 <= j) k + 1 else k
                val dx = xs[k] - xs[p1]
                val d = if (dx > 0) (ys[k] - ys[p1]) / dx else 0.0
                var m1 = monotoneTangent(xs[p0], ys[p0], xs[p1], ys[p1], xs[k], ys[k]) * tension
                var m2 = monotoneTangent(xs[p1], ys[p1], xs[k], ys[k], xs[p3], ys[p3]) * tension
                if (d != 0.0) {
                    val a = m1 / d; val b = m2 / d; val sq = a * a + b * b
                    if (sq > 9) { val tau = 3 / sqrt(sq); m1 *= tau; m2 *= tau }
                }
                cmds += doubleArrayOf(3.0, xs[p1] + dx / 3, ys[p1] + m1 * dx / 3, xs[k] - dx / 3, ys[k] - m2 * dx / 3, xs[k], ys[k])
            } else {
                // SVG: "M p0 Z1 Q p1 Z2 Q p2 … pn" → lineTo Z1, quadTo(p_k, Z_{k+1}), quadTo(pn, pn)
                fun z(k: Int) = if (mode == 1) doubleArrayOf((xs[k - 1] + xs[k]) / 2, (ys[k - 1] + ys[k]) / 2) else doubleArrayOf(xs[k], ys[k])
                val z1 = z(i + 1); cmds += doubleArrayOf(1.0, z1[0], z1[1])
                for (k in i + 1..j) {
                    val e = if (k < j) z(k + 1) else doubleArrayOf(xs[k], ys[k])
                    cmds += doubleArrayOf(2.0, xs[k], ys[k], e[0], e[1])
                }
            }
            out += Seg(cmds, xs[i], xs[j])
            i = j + 1
        }
        return out
    }

    /** Alte Pfadsegmente (bis v0.13, nur Tests/Vergleich). */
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

    /** Graph.getPoints (v0.14): [x, y, wert]… ohne Lücken; quadratic: Mittelpunkte zum gültigen Vorgänger, Einzelpunkt selbst. */
    fun points(xs: DoubleArray, ys: DoubleArray, vs: DoubleArray, quadratic: Boolean): DoubleArray {
        val out = ArrayList<Double>()
        for (i in xs.indices) {
            if (ys[i].isNaN()) continue
            if (!quadratic) { out += xs[i]; out += ys[i]; out += vs[i]; continue }
            val prev = i > 0 && !ys[i - 1].isNaN(); val next = i < xs.size - 1 && !ys[i + 1].isNaN()
            if (prev) { out += (xs[i - 1] + xs[i]) / 2; out += (ys[i - 1] + ys[i]) / 2; out += (vs[i - 1] + vs[i]) / 2 }
            else if (!next) { out += xs[i]; out += ys[i]; out += vs[i] }
        }
        return out.toDoubleArray()
    }

    /**
     * Graph.getBars (v0.14): je Wert [x, y, breite, höhe, wert]; Gruppenbreite aus bar_spacing_group, Balken ab baselineY,
     * bar_spacing −1 = übereinander.
     */
    fun bars(ys: DoubleArray, vs: DoubleArray, position: Int, total: Int, spacing: Double, spacingGroup: Double, width: Double, marginX: Double, baselineY: Double): List<DoubleArray> {
        val groups = ys.size
        if (groups == 0) return emptyList()
        val tot = total.coerceAtLeast(1)
        val gw = (width - spacingGroup * (groups - 1)) / groups
        val bw = if (spacing == -1.0) gw else ((gw - spacing * (tot - 1)) / tot).let { if (it <= 0) 1.0 else it }
        return ys.indices.map { i ->
            val y = ys[i]
            val top = if (y.isNaN()) baselineY else min(y, baselineY)
            val h = if (y.isNaN()) 0.0 else abs(baselineY - y)
            doubleArrayOf(marginX + (gw + spacingGroup) * i + (if (spacing == -1.0) 0.0 else (bw + spacing) * position), top, bw, h, vs[i])
        }
    }

    /** getBoundary: ohne Vorgabe aus den Daten (leer → bisherige Grenze), fest, oder weich (`~`) mit den Daten. */
    fun boundary(isMin: Boolean, data0: List<Double>, cfg: Bound?, fallback: Double): Double {
        val data = data0.filter { !it.isNaN() }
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

    /** updateExtrema: erster kleinster/größter Eintrag, einfacher Mittelwert; Lücken (NaN) zählen nicht, ohne Zahl null. */
    fun extrema(h0: List<Pt>): Extrema? {
        val h = h0.filter { !it.v.isNaN() }.ifEmpty { return null }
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

    /** computeGradient (v0.14): (Farbe, Versatz in %) je Schwelle; Versatz = y des (auf min/max begrenzten) Werts / Gesamthöhe. */
    fun gradient(th: List<Stop>, min: Double, max: Double, log: Boolean, height: Double, marginY: Double): List<Pair<Int, Double>> {
        fun l(v: Double) = log10(max(1.0, v))
        val scale = if (log) l(max) - l(min) else max - min
        return th.mapIndexed { i, st ->
            var color = st.color
            val next = th.getOrNull(i + 1); val prev = th.getOrNull(i - 1)
            if (st.value > max && next != null) color = lerpColor(next.color, st.color, (max - next.value) / (st.value - next.value))
            else if (st.value < min && prev != null) color = lerpColor(prev.color, st.color, (prev.value - min) / (prev.value - st.value))
            val offset = if (scale.isNaN() || scale <= 0) 0.0
                else yCoords(doubleArrayOf(st.value.coerceIn(min, max)), min, max, height, marginY, log)[0] / (height + marginY * 4) * 100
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
