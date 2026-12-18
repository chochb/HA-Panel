package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/**
 * power-flow-card-plus (flixlix, ab 3.3.5b6, HA-Panel#67): Live-Leistung in W aus beliebigen Sensoren wie das Original
 * 0.6.x. Kreise 80 (Rand 2) in Zeilen: oben Kohlenstoffarm | Solar | Gerät links-oben | rechts-oben, Mitte Netz | Knoten |
 * Zuhause, unten Hilfskreis | Akku | Gerät links-unten | rechts-unten; Inhalt höchstens 470 breit, mittig. Linien 1 px
 * (Bögen aus flows/geometry.ts, an den Kreisrand gekürzt), wandernde Punkte mit Dauer nach flow_rate_model, Zuhause mit
 * Anteilsring (Netz ab 3 Uhr, dann kohlenstoffarm, Akku, Solar). Flüsse in der Reihenfolge des HA-Energie-Dashboards
 * ([PowerFlow.solve]), Topologie standard/battery_hub/isolated_battery, bis zu 4 Geräte (sortiert, unter 359 dp zwei),
 * Zusatzinfos (Entität oder Vorlage), Tippen/Halten/Doppeltippen je Kreis und Wert, Knöpfe und Dashboard-Links unten.
 * Nicht: style_ha_card/style_card_content (CSS), full_size (doppelte Größe), dot_animation (Punkte zeichnet die App).
 */
object PowerFlowCardPlus : CardType {
    override val types = setOf("custom:power-flow-card-plus")
    override val specs = mapOf("custom:power-flow-card-plus" to """
        {"keys": ["entities", "title", "dashboard_link", "dashboard_link_label", "second_dashboard_link", "second_dashboard_link_label",
                  "buttons", "min_flow_rate", "max_flow_rate", "clickable_entities", "max_expected_power", "min_expected_power",
                  "flow_rate_model", "use_new_flow_rate_model", "base_decimals", "kilo_decimals", "kilo_threshold", "mega_decimals",
                  "mega_threshold", "keep_trailing_zeros", "disable_dots", "no_labels", "display_zero_lines", "sort_individual_devices",
                  "allow_layout_break", "topology", "full_size", "style_ha_card", "style_card_content"],
         "superfluous": ["dot_animation", "w_threshold", "watt_threshold", "w_decimals", "kw_decimals", "wh_threshold", "wh_kwh_threshold", "wh_decimals",
                  "kwh_decimals", "mwh_decimals"],
         "partial": {"full_size": {"en": "Shown in normal size", "de": "Wird in normaler Größe gezeigt"},
                     "style_ha_card": {"en": "CSS styles are not applied", "de": "CSS-Stile werden nicht angewendet"},
                     "style_card_content": {"en": "CSS styles are not applied", "de": "CSS-Stile werden nicht angewendet"}},
         "values": {"topology": {"allowed": ["standard", "battery_hub", "isolated_battery"]},
                    "flow_rate_model": {"allowed": ["duration", "speed", "relative"]}}}
    """.trimIndent())

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        title?.let { root.addView(cardHeader(ctx, it)) }
        val e = card.optJSONObject("entities")
        val err = when {
            e == null -> I18n.s(R.string.pf_need_source)
            e.has("individual1") || e.has("individual2") -> I18n.s(R.string.pf_outdated)
            !(has(e.optJSONObject("battery")) || has(e.optJSONObject("grid")) || has(e.optJSONObject("solar"))) -> I18n.s(R.string.pf_need_source)
            else -> null
        }
        if (err != null) {
            root.addView(TextView(ctx).apply { text = err; textSize = 14f; setTextColor(C.DIM); setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) })
            return root
        }
        val view = PowerFlowView(ctx, p, card).apply { topPad = if (title != null) 0f else 16f }
        root.addView(view, LinearLayout.LayoutParams(-1, -2))
        actions(ctx, p, card)?.let { root.addView(it) }
        PowerFlow.watched(card).forEach { p.bind(it) { view.update() } }
        // Zusatzinfos als Vorlage (secondary_info.template): HA rendert, Ergebnis ersetzt den Wert
        fun tpl(key: String, o: JSONObject?) {
            val t = o?.optJSONObject("secondary_info")?.optString("template")?.ifEmpty { null } ?: return
            Templates.render(p, t) { r -> view.templates[key] = r; view.update() }
        }
        for (k in listOf("grid", "solar", "home", "fossil_fuel_percentage", "auxiliary")) tpl(k, e!!.optJSONObject(k))
        e!!.optJSONArray("individual")?.let { a -> for (i in 0 until a.length()) tpl("individual$i", a.optJSONObject(i)) }
        view.update()
        return root
    }

    private fun has(o: JSONObject?): Boolean = when (val v = o?.opt("entity")) {
        is String -> v.isNotEmpty()
        is JSONObject -> v.optString("consumption").isNotEmpty() || v.optString("production").isNotEmpty()
        else -> false
    }

    /** card-actions: Dashboard-Links, dann buttons (Name/Symbol, Aktionen; ohne Aktion Mehr-Infos der Entität). */
    private fun actions(ctx: Context, p: Panel, card: JSONObject): View? {
        val btns = card.optJSONArray("buttons") ?: JSONArray()
        val links = listOf("dashboard_link" to "dashboard_link_label", "second_dashboard_link" to "second_dashboard_link_label")
            .mapNotNull { (k, l) -> card.optString(k).ifEmpty { null }?.let { it to card.optString(l).ifEmpty { null } } }
        if (links.isEmpty() && btns.length() == 0) return null
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        box.addView(View(ctx).apply { setBackgroundColor(Theme.color("divider-color", HaUi.alpha(C.DIM, 0.2f))) }, LinearLayout.LayoutParams(-1, ctx.dpi(1)))
        val row = FlowRow(ctx).apply { align = -1 } // FlowRow kennt kein Padding: Abstand über die Ränder unten
        fun button(label: String?, icon: String?, onClick: (View) -> Unit) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(32)
            setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0); // mwc-button (Text): durchsichtig, getönt nur beim Drücken
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), HaUi.rounded(ctx, HaUi.alpha(C.PRIMARY, 0.12f), 4f))
                addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0))
            }; isClickable = true
            if (icon != null) addView(IconView(ctx, 18, false).apply { set(icon, C.PRIMARY, false) }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)))
            if (label != null) addView(TextView(ctx).apply { text = label; textSize = 14f; setTextColor(C.PRIMARY); typeface = Theme.typeface(500)
                if (icon != null) setPadding(ctx.dpi(6), 0, 0, 0) })
            setOnClickListener { onClick(it) }
        }
        for ((href, label) in links) row.addView(button(label ?: I18n.s(R.string.pf_energy_dashboard), null) {
            p.run(JSONObject().put("action", "navigate").put("navigation_path", href), null, "navigate", card) })
        for (i in 0 until btns.length()) {
            val b = btns.optJSONObject(i) ?: continue
            val ent = b.optString("entity").ifEmpty { null }
            val label = b.optString("name").ifEmpty { null }
                ?: if (b.optString("icon").isNotEmpty()) null else ent?.let { Ha.friendly(p.state(it), it) }
            val v = button(label, b.optString("icon").ifEmpty { null }) {}
            attachActions(v, p, b, ent, if (ent != null) "more-info" else "none", defHold = "none")
            row.addView(v)
        }
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6)) })
        return box
    }
}

/** Gezeichnete Fläche der power-flow-card-plus (alle Maße in dp, Leinwand mit der Dichte skaliert). */
@SuppressLint("ViewConstructor")
class PowerFlowView(ctx: Context, private val p: Panel, private val card: JSONObject) : View(ctx) {
    private val cfg = PowerFlow.Cfg(card)
    private val ent: JSONObject = card.optJSONObject("entities") ?: JSONObject()
    private val dens = ctx.resources.displayMetrics.density
    val templates = HashMap<String, String>()
    var topPad = 16f

    /** Tippziel: Aktionen aus [conf] (tap/hold/double_tap), Entität [entity]. */
    class Tap(val conf: JSONObject?, val entity: String?)
    class Item(val text: String, val color: Int, val icon: String? = null, val size: Float = 12f, val tap: Tap? = null, val maxW: Float = 76f)
    class Node(val key: String) {
        var cx = 0f; var cy = 0f
        var border: Int? = null
        var label: String? = null; var labelAbove = false
        val items = ArrayList<Item>()
        var tap: Tap? = null
        var ring: FloatArray? = null // Netz, kohlenstoffarm, Akku, Solar (Bogenlängen)
        val hits = ArrayList<Pair<RectF, Tap>>()
    }
    class Dot(val color: Int, val seconds: Double, val reverse: Boolean)
    class Line(val path: Path, val color: Int, val alpha: Float, val dots: List<Dot>) {
        val len: Float = PathMeasure(path, false).length
    }

    private var nodes = listOf<Node>()
    private var lines = listOf<Line>()
    private var hDp = 200f

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; strokeCap = Paint.Cap.BUTT }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val pm = PathMeasure()
    private val pos = FloatArray(2)

    // Farben (Theme-Variablen wie im Original, eigene Farben aus der Konfiguration)
    private fun col(v: Any?): Int? = PowerFlow.color(v) { s -> StateColor.named(s) ?: Theme.parse(s) ?: Templates.parseColor(s) }
    private val txt get() = C.TEXT
    private val gridIn get() = col(ent.optJSONObject("grid")?.optJSONObject("color")?.opt("consumption")) ?: Theme.color("energy-grid-consumption-color", 0xFF488FC2.toInt())
    private val gridOut get() = col(ent.optJSONObject("grid")?.optJSONObject("color")?.opt("production")) ?: Theme.color("energy-grid-return-color", if (Theme.dark) 0xFFA280DB.toInt() else 0xFF8353D1.toInt())
    private val solarC get() = col(ent.optJSONObject("solar")?.opt("color")) ?: Theme.color("energy-solar-color", 0xFFFF9800.toInt())
    private val batIn get() = col(ent.optJSONObject("battery")?.optJSONObject("color")?.opt("production")) ?: Theme.color("energy-battery-in-color", 0xFFF06292.toInt())
    private val batOut get() = col(ent.optJSONObject("battery")?.optJSONObject("color")?.opt("consumption")) ?: Theme.color("energy-battery-out-color", 0xFF4DB6AC.toInt())
    private val nonFossilC get() = col(ent.optJSONObject("fossil_fuel_percentage")?.opt("color")) ?: Theme.color("energy-non-fossil-color", 0xFF0F9D58.toInt())
    private val greyC get() = if (cfg.zeroMode == "grey_out" || cfg.zeroMode == "custom") col(cfg.zeroLines.opt("grey_color")) ?: 0xFFBDBDBD.toInt() else 0xFFBDBDBD.toInt()

    init {
        val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = cfg.clickable && hit(e) != null
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { hit(e)?.let { run(it, "tap") }; return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { hit(e)?.let { run(it, "double_tap") }; return true }
            override fun onLongPress(e: MotionEvent) { hit(e)?.let { run(it, "hold") } }
        })
        setOnTouchListener { _, ev -> cfg.clickable && gd.onTouchEvent(ev) }
    }

    private fun hit(e: MotionEvent): Tap? {
        val x = e.x / dens; val y = e.y / dens
        for (n in nodes) {
            n.hits.firstOrNull { it.first.contains(x, y) }?.let { return it.second }
            if (hypot(x - n.cx, y - n.cy) <= 40f) return n.tap
        }
        return null
    }

    private fun run(t: Tap, kind: String) {
        val c = t.conf
        val any = c != null && (c.has("tap_action") || c.has("hold_action") || c.has("double_tap_action"))
        if (!any) {
            // ohne Aktion: Tippen öffnet Mehr-Infos der Entität (wenn es sie gibt)
            if (kind == "tap" && t.entity != null && PowerFlow.ids(t.entity).all { p.state(it) != null }) p.run(null, PowerFlow.ids(t.entity).first(), "more-info", card)
            return
        }
        val a = c!!.optJSONObject("${kind}_action")
        p.run(a, t.entity?.let { PowerFlow.ids(it).firstOrNull() }, if (kind == "tap") "more-info" else "none", card)
    }

    // ------------------------------------------------------------------ Rechnung und Aufbau

    private fun o(k: String): JSONObject? = ent.optJSONObject(k)
    private fun has(n: JSONObject?): Boolean = when (val v = n?.opt("entity")) {
        is String -> v.isNotEmpty(); is JSONObject -> v.optString("consumption").isNotEmpty() || v.optString("production").isNotEmpty(); else -> false }
    private fun dbl(n: JSONObject?, k: String): Double = when (val v = n?.opt(k)) { is Number -> v.toDouble(); is String -> PowerFlow.num(v) ?: 0.0; else -> 0.0 }
    private fun mainId(n: JSONObject?, dir: String): String? = when (val v = n?.opt("entity")) {
        is String -> v.ifEmpty { null }; is JSONObject -> v.optString(dir).ifEmpty { null }; else -> null }

    /** Zwei Richtungen aus einer Entität (Vorzeichen) oder zwei Entitäten (consumption/production). */
    private fun twoWay(n: JSONObject?, primaryOut: Boolean): Pair<Double, Double> { // into, outOf
        val v = n?.opt("entity")
        if (v is JSONObject) return max(0.0, PowerFlow.watts(p, v.optString("production").ifEmpty { null }) ?: 0.0) to
            max(0.0, PowerFlow.watts(p, v.optString("consumption").ifEmpty { null }) ?: 0.0)
        val raw = PowerFlow.watts(p, v as? String) ?: 0.0
        val s = if (n?.optBoolean("invert_state") == true) -raw else raw
        val fwd = max(0.0, s); val back = max(0.0, -s)
        return if (primaryOut) back to fwd else fwd to back
    }

    private fun name(n: JSONObject?, fallback: String): String {
        val id = mainId(n, "consumption") ?: mainId(n, "production")
        val st = id?.let { p.state(PowerFlow.ids(it).firstOrNull() ?: it) }
        if (n?.has("name") == true && n.opt("name") != JSONObject.NULL) {
            val v = n.opt("name")
            if (v is String) return v.ifEmpty { fallback }
            return (if (id != null) Ha.cardName(n, "name", st, PowerFlow.ids(id).first()) else null) ?: fallback
        }
        if (n?.optBoolean("use_metadata") == true && st != null) return st.attrs.optString("friendly_name").ifEmpty { fallback }
        return fallback
    }

    private fun icon(n: JSONObject?, fallback: String): String {
        n?.optString("icon")?.ifEmpty { null }?.let { return it }
        if (n?.optBoolean("use_metadata") == true) {
            val id = mainId(n, "consumption") ?: mainId(n, "production")
            id?.let { p.state(PowerFlow.ids(it).first())?.attrs?.optString("icon")?.ifEmpty { null } }?.let { return it }
        }
        return fallback
    }

    private fun fmt(v: Any?, n: JSONObject?, extra: PowerFlow.Fmt? = null): String = PowerFlow.format(cfg, v, extra ?: PowerFlow.Fmt(
        unit = n?.optString("unit_of_measurement")?.takeIf { n.has("unit_of_measurement") },
        whiteSpace = if (n?.has("unit_white_space") == true) n.optBoolean("unit_white_space", true) else null,
        decimals = n?.opt("decimals")?.let { (it as? Number)?.toInt() ?: PowerFlow.num(it.toString())?.toInt() },
        reading = true), I18n.locale)

    /** Zusatzinfo (secondary_info): Wert der Entität (Zahl formatiert) oder Vorlage; null = nicht zeigen. */
    private fun secondary(info: JSONObject?, key: String, individual: Boolean, color: Int): Item? {
        info ?: return null
        val tpl = templates[key]?.ifEmpty { null }
        val id = info.optString("entity").ifEmpty { null }
        val raw = id?.let { p.state(PowerFlow.ids(it).first())?.state }
        if (tpl == null && id == null) return null
        if (raw == "unavailable" || raw == "unknown") return null
        val state: Any? = raw?.let { PowerFlow.num(it) ?: it }
        val dz = info.optBoolean("display_zero", false)
        val tol = dbl(info, "display_zero_tolerance")
        val neg = info.optBoolean("accept_negative", false)
        if (individual || key == "solar") {
            val shown = tpl != null || dz || (state != null && state != 0.0 && state != "" && (state !is Double || state >= tol || neg))
            if (!shown) return null
        }
        val text = tpl ?: (if (individual && (state == null || state == 0.0)) PowerFlow.format(cfg, null, PowerFlow.Fmt(unit = info.optString("unit_of_measurement").ifEmpty { null }))
            else PowerFlow.format(cfg, state, PowerFlow.Fmt(unit = info.optString("unit_of_measurement").takeIf { info.has("unit_of_measurement") }?.let { if (individual) it.ifEmpty { null } else it },
                whiteSpace = if (individual) info.optBoolean("unit_white_space", true) else (if (info.has("unit_white_space")) info.optBoolean("unit_white_space") else null),
                decimals = if (info.has("decimals")) info.optInt("decimals") else if (individual) 0 else null, negative = neg), I18n.locale))
        if (text.isEmpty()) return null
        return Item(text, color, info.optString("icon").ifEmpty { null }, tap = Tap(info, id), maxW = 60f)
    }

    private class Ind(val i: Int, val conf: JSONObject, val value: Double, val feeding: Boolean)

    fun update() {
        compute()
        val old = height
        if (old != (hDp * dens).toInt()) requestLayout()
        invalidate()
    }

    @Suppress("LongMethod")
    private fun compute() {
        val grid = o("grid"); val solar = o("solar"); val bat = o("battery"); val home = o("home"); val fossil = o("fossil_fuel_percentage"); val aux = o("auxiliary")
        val labels = !card.optBoolean("no_labels", false)
        val lh = if (labels) 20f else 0f
        // Messwerte (power.ts + normalize.ts)
        var g = twoWay(grid, true) // into = Export, outOf = Import
        g = PowerFlow.tolerate(g.first, dbl(grid, "display_zero_tolerance")) to PowerFlow.tolerate(g.second, dbl(grid, "display_zero_tolerance"))
        var b = twoWay(bat, true) // into = Laden, outOf = Entladen
        b = PowerFlow.tolerate(b.first, dbl(bat, "display_zero_tolerance")) to PowerFlow.tolerate(b.second, dbl(bat, "display_zero_tolerance"))
        val solarSec = solar?.optJSONObject("secondary_info")?.let { si -> if (si.optBoolean("sum_total") && si.optString("entity").isNotEmpty())
            max(PowerFlow.watts(p, si.optString("entity")) ?: 0.0, 0.0) else 0.0 } ?: 0.0
        val solarProd = mainId(solar, "x")?.let { PowerFlow.watts(p, it) }
        val solarTotalRaw = if (solarProd == null && solarSec == 0.0) 0.0 else (solarProd ?: 0.0) + solarSec
        val solarRaw = max(0.0, if (solar?.optBoolean("invert_state") == true) -solarTotalRaw else solarTotalRaw)
        val solarTol = PowerFlow.tolerate(solarRaw, dbl(solar, "display_zero_tolerance"))
        val outageCfg = grid?.optJSONObject("power_outage")
        val outage = grid != null && outageCfg?.optString("entity")?.ifEmpty { null }?.let { p.state(it)?.state == outageCfg.optString("state_alert", "on").ifEmpty { "on" } } == true
        fun shownTotals(n: JSONObject?, t: Pair<Double, Double>) = !(n?.opt("display_zero") == false && t.first == 0.0 && t.second == 0.0)
        val hasGrid = has(grid) && shownTotals(grid, g)
        val hasSolar = has(solar) && (solar?.opt("display_zero") != false || solarTol > 0)
        val hasBat = has(bat) && shownTotals(bat, b)
        // Geräte (individual) mit Sichtbarkeit
        val indArr = ent.optJSONArray("individual") ?: JSONArray()
        val inds = ArrayList<Ind>()
        for (i in 0 until indArr.length()) {
            val c = indArr.optJSONObject(i) ?: continue
            val id = c.optString("entity").ifEmpty { null } ?: continue
            val main = PowerFlow.watts(p, id)
            val secId = c.optJSONObject("secondary_info")?.takeIf { it.optBoolean("sum_total") }?.optString("entity")?.ifEmpty { null }
            val reading = if (secId == null) main else { val s = PowerFlow.watts(p, secId); if (main == null && s == null) null else (main ?: 0.0) + (s ?: 0.0) }
            val total = PowerFlow.tolerate(abs(reading ?: 0.0), dbl(c, "display_zero_tolerance"))
            val shown = (c.optBoolean("display_zero", false) || total > 0) && Visibility.eval(c.optJSONArray("visibility"), p, id)
            if (shown) inds += Ind(i, c, total, c.optBoolean("accept_negative") && (reading ?: 0.0) < 0)
        }
        val auxRead = aux?.optString("entity")?.ifEmpty { null }?.let { id ->
            val main = PowerFlow.watts(p, id)
            val secId = aux.optJSONObject("secondary_info")?.takeIf { it.optBoolean("sum_total") }?.optString("entity")?.ifEmpty { null }
            if (secId == null) main else { val s = PowerFlow.watts(p, secId); if (main == null && s == null) null else (main ?: 0.0) + (s ?: 0.0) } }
        val auxTotal = PowerFlow.tolerate(abs(auxRead ?: 0.0), dbl(aux, "display_zero_tolerance"))
        val hasAux = aux?.optString("entity")?.isNotEmpty() == true && (aux.optBoolean("display_zero", false) || auxTotal > 0)
        // kohlenstoffarm
        val fossilPct = fossil?.optString("entity")?.ifEmpty { null }?.let { PowerFlow.state(p, it) } ?: 0.0
        val fraction = (1 - (if (fossil?.optBoolean("invert_state") == true) 100 - fossilPct else fossilPct) / 100).coerceIn(0.0, 1.0)
        val hasNonFossil = fossil?.optString("entity")?.isNotEmpty() == true && hasGrid && !outage && (fossil.optBoolean("display_zero", false) || g.second * fraction > 0)
        val gridDir = if (outage) 0.0 to PowerFlow.tolerate(abs(outageCfg?.optString("entity_generator")?.ifEmpty { null }?.let { PowerFlow.watts(p, it) } ?: 0.0), dbl(grid, "display_zero_tolerance")) else g
        val measured = if (home?.optBoolean("override_state") == true && home.optString("entity").isNotEmpty()) abs(PowerFlow.watts(p, home.optString("entity")) ?: 0.0) else null
        val totals = PowerFlow.Totals(if (hasGrid) gridDir.second else 0.0, if (hasGrid) gridDir.first else 0.0, if (hasSolar) solarTol else 0.0,
            if (hasBat) b.first else 0.0, if (hasBat) b.second else 0.0, measured, if (hasNonFossil) fraction else 0.0)
        val topology = if (cfg.topology == "battery_hub" && !hasBat) "standard" else cfg.topology
        val f = PowerFlow.solve(totals, topology)
        val nonFossilToHome = f.gridToHome * totals.nonFossilFraction
        val total = f.total
        fun rate(v: Double, tot: Double = total) = PowerFlow.flowRate(cfg, v, tot)

        // Anordnung (flow-card.ts): Spalten Netz | Knoten | Zuhause | rechts
        val sorted = if (card.opt("sort_individual_devices") == false) inds else inds.sortedWith(compareByDescending<Ind> { it.value }.thenBy { it.conf.optString("entity") })
        val w = width / dens
        val maxVis = if (card.optBoolean("allow_layout_break") || w >= 359f || w == 0f) 4 else 2
        val vis = sorted.take(maxVis)
        val slots = arrayOfNulls<Ind>(4); vis.forEachIndexed { i, d -> slots[i] = d } // links-oben, links-unten, rechts-oben, rechts-unten
        val homeHidden = home?.optBoolean("hide") == true
        val hasGridCol = has(grid) || aux?.optString("entity")?.isNotEmpty() == true
        val hasRight = slots[2] != null || slots[3] != null
        val showTop = hasSolar || vis.isNotEmpty() || hasNonFossil
        val showBottom = hasBat || hasAux || slots[1] != null || slots[3] != null
        val inner = if (w > 0) min(w - 32f, 470f) else 468f
        val x0 = (w - inner) / 2f
        val cols = (if (hasGridCol) 1 else 0) + 2 + (if (hasRight) 1 else 0)
        val xs = FloatArray(4) // Netz, Knoten, Zuhause, rechts
        if (cols == 2) {
            val hubC = (if (hasSolar) 1 else 0) + (if (hasBat) 1 else 0); val homeC = (if (!homeHidden) 1 else 0) + (if (slots[0] != null) 1 else 0) + (if (slots[1] != null) 1 else 0)
            val shift = if (hubC + homeC == 0) 0f else (0.5f - homeC.toFloat() / (hubC + homeC)) * (2f / 3f)
            val rw = (inner + 80f) / 2f
            val left = x0 + (inner - rw) / 2f + (rw - 80f) * shift
            xs[1] = left + 40f; xs[2] = left + rw - 40f
        } else {
            val step = (inner - 80f) / (cols - 1)
            var i = 0
            if (hasGridCol) xs[0] = x0 + 40f + step * i++
            xs[1] = x0 + 40f + step * i++; xs[2] = x0 + 40f + step * i++
            if (hasRight) xs[3] = x0 + 40f + step * i
        }
        val topH = if (showTop) (if (labels) 130f else 110f) else 0f
        val yTop = topPad + lh + 40f
        val yMid = topPad + topH + 40f
        val rowB = topPad + topH + 80f + lh
        val yBat = rowB + 110f - 80f - lh + 40f
        val yIndB = rowB + 10f + 40f
        hDp = rowB + (if (showBottom) 110f else 0f) + 16f

        val list = ArrayList<Node>()
        val txtC = txt
        val greyIdle = cfg.zeroLines.optBoolean("grey_out_circles", false) && (cfg.zeroMode == "grey_out" || cfg.zeroMode == "custom")
        fun idle(own: Any?) = col(own) ?: if (greyIdle) greyC else null
        fun dir(type: Any?, cons: Int, prod: Int, dynamic: Int?, fallback: Int) = when (type) { "consumption" -> cons; "production" -> prod; else -> dynamic ?: fallback }

        // Netz
        var gridNode: Node? = null
        if (hasGrid) gridNode = Node("grid").apply {
            cx = xs[0]; cy = yMid
            val importing = totals.gridImport >= totals.gridExport
            val dyn = if (importing) gridIn else gridOut
            val ct = grid!!.opt("color_circle")
            border = (if (totals.gridImport == 0.0 && totals.gridExport == 0.0) idle(grid.optJSONObject("color")?.opt("idle")) else null)
                ?: dir(ct, gridIn, gridOut, if (ct == "no_color") null else dyn, gridIn)
            val it0 = grid.opt("color_icon")
            val alertC = if (outage) col(outageCfg?.opt("color_alert")) else null
            val iconC = alertC ?: dir(it0, gridIn, gridOut, if (it0 == "color_dynamically") dyn else null, txtC)
            val cv = grid.opt("color_value") != false
            val st = grid.optJSONObject("secondary_info")
            val secT = st?.opt("color_value")
            secondary(st, "grid", false, dir(secT, gridIn, gridOut, if (secT == true) dyn else null, txtC))?.let { items += it }
            val ic = if (outage) outageCfg?.optString("icon_alert")?.ifEmpty { null } ?: "mdi:transmission-tower-off" else icon(grid, "mdi:transmission-tower")
            if (ic != " ") items += Item(ic, iconC, size = 24f)
            val ds = grid.optString("display_state").ifEmpty { null }
            fun shown(nonZero: Boolean, oneWay: Boolean) = when (ds) { "one_way_no_zero" -> nonZero; "one_way" -> oneWay; null, "two_way" -> true; else -> false }
            val gen = outageCfg?.optString("entity_generator")?.ifEmpty { null }
            if (!outage && shown(totals.gridExport > 0, totals.gridImport == 0.0 && totals.gridExport != 0.0))
                items += Item(fmt(totals.gridExport, grid), if (cv) gridOut else txtC, "mdi:arrow-left", tap = Tap(grid, mainId(grid, "production")))
            if (if (outage) gen != null else shown(totals.gridImport > 0, totals.gridExport == 0.0))
                items += Item(fmt(totals.gridImport, grid), if (cv) gridIn else txtC, "mdi:arrow-right", tap = Tap(grid, mainId(grid, "consumption")))
            if (outage && gen == null) (outageCfg?.optString("label_alert")?.ifEmpty { null } ?: I18n.s(R.string.pf_power_outage)).split("\n").forEach { l -> items += Item(l, alertC ?: txtC) }
            val auxToGrid = hasAux && aux?.optString("connect_to", "grid")?.ifEmpty { "grid" } == "grid"
            label = if (labels && !(auxToGrid)) name(grid, I18n.s(R.string.txt_grid)) else null
            tap = Tap(grid, if (outage) gen ?: outageCfg?.optString("entity") else mainId(grid, "consumption"))
        }
        gridNode?.let { list += it }
        // Solar
        var solarNode: Node? = null
        if (hasSolar) solarNode = Node("solar").apply {
            cx = xs[1]; cy = yTop; labelAbove = true; border = solarC
            secondary(solar!!.optJSONObject("secondary_info"), "solar", false, if (solar.optJSONObject("secondary_info")?.optBoolean("color_value") == true) solarC else txtC)?.let { items += it }
            val ic = icon(solar, "mdi:solar-power"); if (ic != " ") items += Item(ic, if (solar.optBoolean("color_icon")) solarC else txtC, size = 24f)
            val own = if (solar.optJSONObject("secondary_info")?.optBoolean("sum_total") == true) totals.solar - solarSec else totals.solar
            if (solar.opt("display_zero_state") != false || own > 0) items += Item(fmt(own, solar), if (solar.optBoolean("color_value")) solarC else txtC)
            label = if (labels) name(solar, I18n.s(R.string.txt_solar)) else null
            tap = Tap(solar, mainId(solar, "x"))
        }
        solarNode?.let { list += it }
        // Akku
        var batNode: Node? = null
        if (hasBat) batNode = Node("battery").apply {
            cx = xs[1]; cy = yBat
            val b0 = bat!!
            val dyn = if (totals.batteryDischarge >= totals.batteryCharge) batOut else batIn
            val ct = b0.opt("color_circle")
            border = (if (totals.batteryCharge == 0.0 && totals.batteryDischarge == 0.0) idle(b0.optJSONObject("color")?.opt("idle")) else null)
                ?: dir(ct, batIn, batOut, if (ct == "no_color") null else dyn, batIn)
            val socId = b0.optString("state_of_charge").ifEmpty { null }
            val soc = socId?.let { PowerFlow.state(p, it) }
            if (soc != null && b0.opt("show_state_of_charge") != false) {
                val sct = b0.opt("color_state_of_charge_value")
                items += Item(PowerFlow.format(cfg, soc, PowerFlow.Fmt(unit = b0.optString("state_of_charge_unit", "%"), whiteSpace = b0.optBoolean("state_of_charge_unit_white_space", true),
                    decimals = b0.optInt("state_of_charge_decimals", 0), negative = true), I18n.locale),
                    dir(sct, batIn, batOut, if (sct == "color_dynamically") dyn else null, txtC), tap = Tap(b0, socId))
            }
            val ic = run {
                if (b0.optBoolean("use_metadata")) mainId(b0, "consumption")?.let { p.state(PowerFlow.ids(it).first())?.attrs?.optString("icon")?.ifEmpty { null } }?.let { return@run it }
                b0.optString("icon").takeIf { b0.has("icon") } ?: when {
                    soc == null -> "mdi:battery"; soc > 72 -> "mdi:battery-high"; soc > 44 -> "mdi:battery-medium"; soc > 16 -> "mdi:battery-low"; else -> "mdi:battery-outline" }
            }
            val it0 = b0.opt("color_icon")
            if (ic != " ") items += Item(ic, dir(it0, batIn, batOut, if (it0 == "color_dynamically") dyn else null, txtC), size = 24f, tap = Tap(b0, socId))
            val cv = b0.opt("color_value") != false
            val ds = b0.optString("display_state").ifEmpty { null }
            fun shown(nonZero: Boolean, oneWay: Boolean) = when (ds) { "one_way_no_zero" -> nonZero; "one_way" -> oneWay; null, "two_way" -> true; else -> false }
            if (shown(totals.batteryCharge > 0, totals.batteryCharge != 0.0)) items += Item(fmt(totals.batteryCharge, b0), if (cv) batIn else txtC, "mdi:arrow-down", tap = Tap(b0, mainId(b0, "production")))
            if (shown(totals.batteryDischarge > 0, totals.batteryCharge == 0.0 || totals.batteryDischarge != 0.0))
                items += Item(fmt(totals.batteryDischarge, b0), if (cv) batOut else txtC, "mdi:arrow-up", tap = Tap(b0, mainId(b0, "consumption")))
            label = if (labels) name(b0, I18n.s(R.string.txt_battery)) else null
            tap = Tap(b0, socId ?: mainId(b0, "production"))
        }
        batNode?.let { list += it }
        // kohlenstoffarm (über dem Netz)
        var nfNode: Node? = null
        if (hasNonFossil && hasGridCol) nfNode = Node("low-carbon").apply {
            cx = xs[0]; cy = yTop; labelAbove = true; border = nonFossilC
            val fc = fossil!!
            secondary(fc.optJSONObject("secondary_info"), "fossil_fuel_percentage", false, if (fc.optJSONObject("secondary_info")?.optBoolean("color_value") == true) nonFossilC else txtC)?.let { items += it }
            val ic = icon(fc, "mdi:leaf"); if (ic != " ") items += Item(ic, if (fc.optBoolean("color_icon")) nonFossilC else txtC, size = 24f)
            val tol = dbl(fc, "display_zero_tolerance")
            fun tolerated(v: Double) = if (tol > 0 && v < tol) 0.0 else v
            val ws = fc.optBoolean("unit_white_space", true)
            val d = if (fc.optString("state_type") == "percentage") PowerFlow.format(cfg, tolerated(fraction * 100), PowerFlow.Fmt(unit = "%", whiteSpace = ws, decimals = 0), I18n.locale)
                else PowerFlow.format(cfg, tolerated(totals.gridImport * fraction), PowerFlow.Fmt(whiteSpace = ws, reading = true), I18n.locale)
            if (fc.opt("display_zero_state") != false || nonFossilToHome > tol) items += Item(d, if (fc.optBoolean("color_value")) nonFossilC else txtC)
            label = if (labels) name(fc, I18n.s(R.string.pf_low_carbon)) else null
            tap = Tap(fc, fc.optString("entity"))
        }
        nfNode?.let { list += it }
        // Zuhause
        val indSum = inds.sumOf { it.value }
        var homeNode: Node? = null
        if (!homeHidden) homeNode = Node("home").apply {
            cx = xs[2]; cy = yMid
            val c = 2f * PI.toFloat() * 38f
            val h = f.home
            ring = if (h <= 0) floatArrayOf(c, 0f, 0f, 0f) else {
                val bat0 = (c * f.batteryToHome / h).toFloat(); val so = (c * f.solarToHome / h).toFloat(); val nf = (c * nonFossilToHome / h).toFloat()
                floatArrayOf(max(c - bat0 - so - nf, 0f), nf, bat0, so)
            }
            val largest = listOf("battery" to ring!![2], "solar" to ring!![3], "grid" to ring!![0], "nonfossil" to ring!![1]).reduce { a, x -> if (a.second > x.second) a else x }.first
            fun hc(type: Any?): Int = when (type) {
                true -> when (largest) { "battery" -> batOut; "solar" -> solarC; "nonfossil" -> nonFossilC; else -> gridIn }
                "solar" -> solarC; "grid" -> gridIn; "battery" -> batOut; else -> txtC }
            val valueC = hc(home?.opt("color_value"))
            secondary(home?.optJSONObject("secondary_info"), "home", false, if (home?.optJSONObject("secondary_info")?.optBoolean("color_value") == true) valueC else txtC)?.let { items += it }
            val ic = icon(home, "mdi:home"); if (ic != " ") items += Item(ic, hc(home?.opt("color_icon")), size = 24f)
            val consumption = measured ?: f.home
            items += Item(PowerFlow.format(cfg, if (home?.optBoolean("subtract_individual") == true) consumption - indSum else consumption,
                PowerFlow.Fmt(unit = home?.optString("unit_of_measurement")?.takeIf { home.has("unit_of_measurement") },
                    whiteSpace = if (home?.has("unit_white_space") == true) home.optBoolean("unit_white_space") else null, reading = true), I18n.locale), valueC)
            label = if (labels && vis.size <= 1) name(home, I18n.s(R.string.txt_home)) else null
            val entity = home?.optString("entity")?.ifEmpty { null }
            val static = listOf("tap_action", "hold_action", "double_tap_action").any { k -> home?.optJSONObject(k)?.optString("action")?.let { it.isNotEmpty() && it != "none" } == true }
            tap = if (entity != null || static) Tap(home, entity) else null
        }
        homeNode?.let { list += it }

        // Geräte: Farbe je Platz in sortierter Reihenfolge
        val slotColors = intArrayOf(0xFFD0CC5B.toInt(), 0xFF964CB5.toInt(), 0xFFB54C9D.toInt(), 0xFF5BD0CC.toInt())
        fun device(d: Ind, key: String, cxv: Float, cyv: Float, above: Boolean, arrows: Pair<String, String>, base: Int, fallbackName: String, tplKey: String): Node = Node(key).apply {
            val c = d.conf
            val color = col(c.opt("color")) ?: base
            cx = cxv; cy = cyv; labelAbove = above
            border = (if (d.value == 0.0) idle(c.opt("color_idle")) else null) ?: color
            secondary(c.optJSONObject("secondary_info"), tplKey, true, if (c.optJSONObject("secondary_info")?.optBoolean("color_value") == true) color else txtC)?.let { items += it }
            val ic = icon(c, "mdi:flash"); if (ic != " ") items += Item(ic, if (c.opt("color_icon") != false) color else txtC, size = 24f)
            val invert = c.optBoolean("inverted_animation", false) != d.feeding
            if (c.opt("display_zero_state") != false || d.value > dbl(c, "display_zero_tolerance")) {
                val v = PowerFlow.format(cfg, if (d.feeding) -d.value else d.value, PowerFlow.Fmt(unit = c.optString("unit_of_measurement").takeIf { c.has("unit_of_measurement") },
                    whiteSpace = if (c.has("unit_white_space")) c.optBoolean("unit_white_space") else null, decimals = if (c.has("decimals")) c.optInt("decimals") else null,
                    negative = d.feeding, reading = true), I18n.locale)
                items += Item(v, if (c.optBoolean("color_value")) color else txtC, if (c.optBoolean("show_direction")) (if (invert) arrows.second else arrows.first) else null)
            }
            label = if (labels) name(c, fallbackName) else null
            tap = Tap(c, c.optString("entity"))
        }
        val upArrows = "mdi:arrow-up" to "mdi:arrow-down"; val downArrows = "mdi:arrow-down" to "mdi:arrow-up"
        val devNodes = arrayOfNulls<Node>(4)
        vis.forEachIndexed { i, d ->
            val (x, y, above) = when (i) { 0 -> Triple(xs[2], yTop, true); 1 -> Triple(xs[2], yIndB, false); 2 -> Triple(xs[3], yTop, true); else -> Triple(xs[3], yIndB, false) }
            devNodes[i] = device(d, "individual$i", x, y, above, if (i % 2 == 0) upArrows else downArrows, slotColors[i], "Individual", "individual${d.i}")
            list += devNodes[i]!!
        }
        val auxConnect = aux?.optString("connect_to", "grid")?.ifEmpty { "grid" } ?: "grid"
        var auxNode: Node? = null
        if (hasAux) {
            val feeding = aux!!.optBoolean("accept_negative") && (auxRead ?: 0.0) < 0
            auxNode = device(Ind(-1, aux, auxTotal, feeding), "auxiliary", xs[0], yBat, false,
                if (auxConnect == "battery") "mdi:arrow-left" to "mdi:arrow-right" else "mdi:arrow-down" to "mdi:arrow-up", 0xFFA1887F.toInt(), "Auxiliary", "auxiliary")
            list += auxNode
        }
        nodes = list

        // Linien
        val ls = ArrayList<Line>()
        val animate = !card.optBoolean("disable_dots", false)
        fun zero(v: Double, visible: Boolean): Pair<Boolean, Pair<Boolean, Boolean>> { // sichtbar, (blass, grau)
            val m = cfg.zeroMode
            if (v > 0 || m == "show") return visible to (false to false)
            val fades = (m == "transparency" || m == "custom") && cfg.transparency > 0
            return (visible && m != "hide") to (fades to (m == "grey_out" || m == "custom"))
        }
        fun add(path: Path?, value: Double, visible: Boolean, color: Int, dots: List<Dot>, styleBy: Double = value) {
            path ?: return
            val (vis0, cls) = zero(value, visible)
            val z = zero(styleBy, true).second
            if (!vis0) return
            val alpha = if (z.first && cfg.zeroMode == "transparency") ((100 - cfg.transparency) / 100).toFloat().coerceIn(0f, 1f) else 1f
            ls += Line(path, if (z.second) greyC else color, alpha, if (animate) dots else emptyList())
        }
        val hub = PointF(xs[1], yMid)
        val R = 40f
        val ringOf = { n: Node? -> n?.let { Ring(it.cx, it.cy, R) } }
        val geo = Geometry(hub, Ring(xs[2], yMid, R), ringOf(gridNode), ringOf(solarNode), ringOf(batNode), ringOf(devNodes[2]), ringOf(devNodes[3]), ringOf(auxNode))
        val sc = geo.scale()
        fun w(fl: String) = PowerFlow.hasWire(topology, fl)
        val toHome = !homeHidden
        val returnable = grid?.opt("entity") is String || mainId(grid, "production") != null
        if (hasSolar) {
            add(geo.solarToHome(sc), f.solarToHome, toHome && w("solarToHome"), solarC, if (f.solarToHome > 0) listOf(Dot(solarC, rate(f.solarToHome), false)) else emptyList())
            add(geo.solarToGrid(sc), f.solarToGrid, hasGrid && returnable && w("solarToGrid"), gridOut, if (f.solarToGrid > 0) listOf(Dot(gridOut, rate(f.solarToGrid), false)) else emptyList())
            add(geo.solarToBattery(), f.solarToBattery, hasBat && w("solarToBattery"), batIn, if (f.solarToBattery > 0) listOf(Dot(batIn, rate(f.solarToBattery), false)) else emptyList())
        }
        if (gridNode != null) {
            val (gv, _) = zero(totals.gridImport, hasGrid && toHome && w("gridToHome"))
            if (gv) { val path = geo.gridToHome(sc); if (path != null) ls += Line(path, if (zero(f.gridToHome, true).second.second) greyC else gridIn,
                if (zero(f.gridToHome, true).second.first && cfg.zeroMode == "transparency") ((100 - cfg.transparency) / 100).toFloat() else 1f,
                if (animate && f.gridToHome > 0) listOf(Dot(gridIn, rate(f.gridToHome), false)) else emptyList()) }
        }
        if (hasBat) {
            add(geo.batteryToHome(sc), f.batteryToHome, toHome && w("batteryToHome"), batOut, if (f.batteryToHome > 0) listOf(Dot(batOut, rate(f.batteryToHome), false)) else emptyList())
            val bgv = max(f.gridToBattery, f.batteryToGrid)
            val dots = ArrayList<Dot>()
            val r = rate(bgv)
            if (f.gridToBattery > 0) dots += Dot(gridIn, r, true)
            if (f.batteryToGrid > 0) dots += Dot(gridOut, r, false)
            add(geo.batteryToGrid(sc), bgv, hasGrid && (w("gridToBattery") || w("batteryToGrid")), if (f.gridToBattery > 0) gridIn else gridOut, dots,
                if (f.batteryToGrid == 0.0) f.gridToBattery else f.batteryToGrid)
        }
        val indTotal = inds.sumOf { it.value }
        vis.forEachIndexed { i, d ->
            val n = devNodes[i] ?: return@forEachIndexed
            val c = d.conf
            val color = col(c.opt("color")) ?: slotColors[i]
            val invert = c.optBoolean("inverted_animation", false) != d.feeding
            val dur = PowerFlow.configured(c.opt("calculate_flow_rate"), PowerFlow.flowRate(cfg, d.value, indTotal))
            val flowing = d.value != 0.0 && d.value >= dbl(c, "display_zero_tolerance")
            val dots = if (flowing) listOf(Dot(color, dur, !invert)) else emptyList()
            val path = when (i) {
                0 -> Path().apply { moveTo(n.cx, n.cy + R); lineTo(n.cx, n.cy + R + 30f) }
                1 -> Path().apply { moveTo(n.cx, n.cy - R); lineTo(n.cx, max(n.cy - R - 30f, yMid + R)) }
                2 -> geo.rightTop(sc, showBottom)
                else -> geo.rightBottom(sc)
            }
            add(path, d.value, toHome, color, dots)
        }
        if (nfNode != null) {
            val v = nonFossilToHome
            val dur = PowerFlow.configured(fossil?.opt("calculate_flow_rate"), rate(v))
            add(Path().apply { moveTo(nfNode.cx, nfNode.cy + R); lineTo(nfNode.cx, nfNode.cy + R + 30f) }, v, w("gridToHome"), nonFossilC,
                if (v > 0) listOf(Dot(nonFossilC, dur, false)) else emptyList())
        }
        if (auxNode != null) {
            val connected = (auxConnect == "grid" && hasGrid) || (auxConnect == "battery" && hasBat)
            val feeding = aux!!.optBoolean("accept_negative") && (auxRead ?: 0.0) < 0
            val invert = aux.optBoolean("inverted_animation", false) != feeding
            val color = col(aux.opt("color")) ?: 0xFFA1887F.toInt()
            val dur = PowerFlow.configured(aux.opt("calculate_flow_rate"), PowerFlow.flowRate(cfg, auxTotal, max(total, auxTotal)))
            val flowing = auxTotal != 0.0 && auxTotal >= dbl(aux, "display_zero_tolerance")
            add(geo.auxiliary(auxConnect), auxTotal, connected, color, if (flowing) listOf(Dot(color, dur, !invert)) else emptyList())
        }
        lines = ls
    }

    // ------------------------------------------------------------------ Geometrie (flows/geometry.ts)

    class PointF(val x: Float, val y: Float)
    class Ring(val cx: Float, val cy: Float, val r: Float)
    private class Seg(val to: PointF, val c1: PointF? = null, val c2: PointF? = null)
    private class P(val start: PointF, val segs: List<Seg>)

    private class Geometry(val hub: PointF, val home: Ring, val grid: Ring?, val solar: Ring?, val battery: Ring?, val rightTop: Ring?, val rightBottom: Ring?, val aux: Ring?) {
        fun scale(): Float {
            val across = 2 * (home.cx - home.r - hub.x) * 1.03f
            val top = solar?.let { hub.y - it.cy - it.r }
            val bottom = battery?.let { it.cy - it.r - hub.y }
            val down = 2 * (top ?: bottom ?: 70f) * 1.06f
            val verticals = listOfNotNull(solar, battery, rightTop).map { abs(home.cy - it.cy) / 35f }
            return max(0f, (listOf(max(across, down) / 100f) + verticals).minOrNull() ?: 0f)
        }
        private fun lerp(a: PointF, b: PointF, t: Float) = PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        private fun split(from: PointF, s: Seg, t: Float): Triple<Seg, Seg, PointF> {
            if (s.c1 == null || s.c2 == null) { val at = lerp(from, s.to, t); return Triple(Seg(at), Seg(s.to), at) }
            val a = lerp(from, s.c1, t); val b = lerp(s.c1, s.c2, t); val c = lerp(s.c2, s.to, t)
            val ab = lerp(a, b, t); val bc = lerp(b, c, t); val at = lerp(ab, bc, t)
            return Triple(Seg(at, a, ab), Seg(s.to, bc, c), at)
        }
        private fun inside(pt: PointF, r: Ring) = hypot(pt.x - r.cx, pt.y - r.cy) < r.r - r.r / 80f
        private fun trimStart(path: P, ring: Ring): P {
            var from = path.start
            for ((i, s) in path.segs.withIndex()) {
                if (!inside(from, ring)) return P(from, path.segs.drop(i))
                if (!inside(s.to, ring)) {
                    var lo = 0f; var hi = 1f
                    repeat(40) { val m = (lo + hi) / 2; if (inside(split(from, s, m).third, ring)) lo = m else hi = m }
                    val (_, rest, at) = split(from, s, hi)
                    return P(at, listOf(rest) + path.segs.drop(i + 1))
                }
                from = s.to
            }
            return P(from, emptyList())
        }
        private fun reverse(path: P): P {
            var from = path.start
            val out = ArrayList<Seg>()
            for (s in path.segs) {
                out.add(0, Seg(from, s.c2, s.c1))
                from = s.to
            }
            return P(from, out)
        }
        private fun between(path: P, a: Ring, b: Ring) = reverse(trimStart(reverse(trimStart(path, a)), b))
        private fun toPath(p: P): Path = Path().apply {
            moveTo(p.start.x, p.start.y)
            for (s in p.segs) if (s.c1 != null && s.c2 != null) cubicTo(s.c1.x, s.c1.y, s.c2.x, s.c2.y, s.to.x, s.to.y) else lineTo(s.to.x, s.to.y)
        }
        private fun straight(a: Ring, b: Ring, x: Float? = null, y: Float? = null) =
            toPath(between(P(PointF(x ?: a.cx, y ?: a.cy), listOf(Seg(PointF(x ?: b.cx, y ?: b.cy)))), a, b))
        private fun elbow(from: Ring, to: Ring, x: Float, y: Float, curve: Float, scale: Float): Path {
            val room = abs(to.cx - x) - to.r - 3f
            val size = max(0f, min(scale, room / 30f))
            val across = sign(to.cx - x); val down = sign(y - from.cy)
            val h = curve * size
            val p = P(PointF(x, from.cy), listOf(Seg(PointF(x, y - down * h)), Seg(PointF(x + across * 30f * size, y), PointF(x, y), PointF(x + across * 10f * size, y)), Seg(PointF(to.cx, y))))
            return toPath(between(p, from, to))
        }
        fun solarToHome(s: Float): Path? { val so = solar ?: return null; val off = (if (battery != null) 5 else 3) * s; val curve = if (battery != null) 30f else 35f
            val turn = (if (grid != null) 15f else 17f) - 50f; return elbow(so, home, hub.x + off, hub.y + (turn + curve) * s, curve, s) }
        fun solarToGrid(s: Float): Path? { val so = solar ?: return null; val g = grid ?: return null; val off = (if (battery != null) 5 else 3) * s
            val curve = if (battery != null) 30f else 35f; return elbow(so, g, hub.x - off, hub.y + (curve - 35f) * s, curve, s) }
        fun solarToBattery(): Path? { val so = solar ?: return null; val b = battery ?: return null; return straight(so, b, x = hub.x) }
        fun gridToHome(s: Float): Path? { val g = grid ?: return null; val below = if (solar != null && battery == null) 6f else 0f; return straight(g, home, y = hub.y + below * s) }
        fun batteryToHome(s: Float): Path? { val b = battery ?: return null; val turn = 50f - (if (grid != null) 15f else 17f)
            return elbow(b, home, hub.x + 5 * s, hub.y + (turn - 30f) * s, 30f, s) }
        fun batteryToGrid(s: Float): Path? { val b = battery ?: return null; val g = grid ?: return null; return elbow(b, g, hub.x - 5 * s, hub.y + 5 * s, 30f, s) }
        fun rightTop(s: Float, bottomRow: Boolean): Path? { val r = rightTop ?: return null; val curve = if (bottomRow) 30f else 35f
            return elbow(r, home, r.cx, home.cy + (curve - 35f) * s, curve, s) }
        fun rightBottom(s: Float): Path? { val r = rightBottom ?: return null; return elbow(r, home, r.cx, home.cy + 5 * s, 30f, s) }
        fun auxiliary(connect: String): Path? {
            val a = aux ?: return null
            val t = when (connect) { "grid" -> grid; "battery" -> battery; else -> null } ?: return null
            if (hypot(a.cx - t.cx, a.cy - t.cy) - a.r - t.r < 6f) return null
            return if (connect == "grid") straight(a, t, x = a.cx) else straight(a, t, y = a.cy)
        }
    }

    // ------------------------------------------------------------------ Zeichnen

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w != ow) { compute(); post { requestLayout(); invalidate() } } }

    override fun onMeasure(w: Int, h: Int) {
        val wd = MeasureSpec.getSize(w)
        setMeasuredDimension(wd, (hDp * dens).toInt())
    }

    override fun onDraw(c: Canvas) {
        c.save(); c.scale(dens, dens)
        val now = System.nanoTime() / 1e9
        var moving = false
        for (l in lines) {
            stroke.color = l.color; stroke.alpha = (255 * l.alpha).toInt(); stroke.strokeWidth = 1f
            c.drawPath(l.path, stroke)
            if (l.dots.isEmpty() || l.len <= 0f) continue
            pm.setPath(l.path, false)
            val px = l.len.toDouble()
            for (d in l.dots) {
                val dur = PowerFlow.lineDuration(d.seconds, px).coerceAtLeast(0.05)
                var t = ((now % dur) / dur).toFloat()
                if (d.reverse) t = 1f - t
                if (pm.getPosTan(l.len * t, pos, null)) { fill.color = d.color; c.drawCircle(pos[0], pos[1], 3f, fill) }
                moving = true
            }
        }
        for (n in nodes) drawNode(c, n)
        c.restore()
        if (moving && isShown && windowVisibility == VISIBLE) postInvalidateDelayed(33)
    }

    private fun drawNode(c: Canvas, n: Node) {
        n.hits.clear()
        val r = RectF(n.cx - 40f, n.cy - 40f, n.cx + 40f, n.cy + 40f)
        val ring = n.ring
        if (ring != null) {
            // Zuhause: Ring r 38, Breite 4; Netz ab 3 Uhr im Uhrzeigersinn, dann kohlenstoffarm, Akku, Solar bis 3 Uhr
            val circ = 2f * PI.toFloat() * 38f
            val o = RectF(n.cx - 38f, n.cy - 38f, n.cx + 38f, n.cy + 38f)
            stroke.strokeWidth = 4f; stroke.alpha = 255
            var start = 0f
            val colors = intArrayOf(gridIn, nonFossilC, batOut, solarC)
            for (i in 0 until 4) {
                val len = ring[i]
                if (len <= 0f) continue
                stroke.color = colors[i]
                c.drawArc(o, start / circ * 360f, len / circ * 360f, false, stroke)
                start += len
            }
            stroke.strokeWidth = 1f
        } else n.border?.let { b ->
            stroke.color = b; stroke.alpha = 255; stroke.strokeWidth = 2f
            c.drawCircle(n.cx, n.cy, 39f, stroke); stroke.strokeWidth = 1f
        }
        // Inhalt: Zeilen mittig, Abstand 2, Symbol 24 (+2 unten), Text 12
        val heights = n.items.map { if (it.size >= 24f) 26f else 12f }
        var y = n.cy - (heights.sum() + 2f * (n.items.size - 1).coerceAtLeast(0)) / 2f
        c.save(); c.clipPath(Path().apply { addCircle(n.cx, n.cy, 40f, Path.Direction.CW) })
        n.items.forEachIndexed { i, it ->
            val h = heights[i]
            if (it.size >= 24f) {
                text.typeface = Mdi.typeface; text.textSize = 24f; text.color = it.color
                val g = Mdi.glyph(it.text) ?: Mdi.glyph("mdi:circle-outline") ?: ""
                val fm = text.fontMetrics
                c.drawText(g, n.cx, y + 12f - (fm.ascent + fm.descent) / 2f, text)
                it.tap?.let { t -> n.hits += RectF(n.cx - 12f, y, n.cx + 12f, y + 24f) to t }
            } else {
                text.typeface = Theme.typeface(400); text.textSize = 12f; text.color = it.color
                val ig = it.icon?.let { ic -> Mdi.glyph(ic) }
                val iconW = if (ig != null) 12f else 0f
                val s = TextUtils.ellipsize(it.text, text, it.maxW - iconW, TextUtils.TruncateAt.END).toString()
                val tw = text.measureText(s) + iconW
                val left = n.cx - tw / 2f
                val fm = text.fontMetrics
                val base = y + 6f - (fm.ascent + fm.descent) / 2f
                if (ig != null) { text.typeface = Mdi.typeface; text.textAlign = Paint.Align.LEFT; c.drawText(ig, left, base, text) }
                text.typeface = Theme.typeface(400); text.textAlign = Paint.Align.LEFT
                c.drawText(s, left + iconW, base, text)
                text.textAlign = Paint.Align.CENTER
                it.tap?.let { t -> n.hits += RectF(left - 2f, y - 1f, left + tw + 2f, y + h + 1f) to t }
            }
            y += h + 2f
        }
        c.restore()
        n.label?.let { l ->
            text.typeface = Theme.typeface(400); text.textSize = 12f; text.color = C.DIM
            val s = TextUtils.ellipsize(l, text, 80f, TextUtils.TruncateAt.END).toString()
            val top = if (n.labelAbove) r.top - 20f else r.bottom
            val fm = text.fontMetrics
            c.drawText(s, n.cx, top + 10f - (fm.ascent + fm.descent) / 2f, text)
        }
    }
}

