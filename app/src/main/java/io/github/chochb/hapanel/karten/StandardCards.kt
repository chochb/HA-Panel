package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/** Gemeinsames für die einfachen HA-Standardkarten (entity, glance, gauge, sensor). */
object StdUtil {
    /** Wert und Einheit getrennt (HA formatEntityStateToParts / computeEntityUnitDisplay). */
    fun valueUnit(id: String, st: EntityState?, card: JSONObject): Pair<String, String> {
        val attr = card.optString("attribute").ifEmpty { null }
        val unit = card.optString("unit").ifEmpty { null }
            ?: if (attr == null) st?.attrs?.optString("unit_of_measurement").orEmpty() else ""
        if (attr != null) {
            val v = st?.attrs?.opt(attr)
            val s = when (v) {
                null, JSONObject.NULL -> I18n.s(R.string.unknown)
                is Number -> Ha.fmtNum(v.toString())
                else -> v.toString()
            }
            return s to unit
        }
        var t = Ha.stateText(id, st)
        val u = st?.attrs?.optString("unit_of_measurement").orEmpty()
        if (u.isNotEmpty() && t.endsWith(" $u")) t = t.removeSuffix(" $u")
        val num = st?.state?.toDoubleOrNull() != null
        return t to (if (num || card.has("unit")) unit else "")
    }

    /** Symbolfarbe wie state-badge/ha-state-icon: Zustandsfarbe nur mit stateColor und aktiv, sonst --state-icon-color. */
    fun iconColor(id: String, st: EntityState?, stateColor: Boolean, cfgColor: String? = null): Int {
        if (!stateColor) return StateColor.ICON
        val active = StateColor.isActive(id, st)
        if (cfgColor != null && cfgColor != "state") return if (active) StateColor.named(cfgColor) ?: Theme.parse(cfgColor) ?: StateColor.ICON else StateColor.ICON
        st?.attrs?.optJSONArray("rgb_color")?.let { a -> if (a.length() == 3 && active) return StateColor.lightColor(a.optInt(0), a.optInt(1), a.optInt(2)) }
        // stateColorCss: Farbe je Domäne/Zustand, auch inaktiv (z. B. Schloss verriegelt grün);
        // nur die allgemeine Inaktiv-Farbe gibt es am Symbol nicht (bleibt --state-icon-color)
        val c = StateColor.stateColor(id, st) ?: return StateColor.ICON
        return if (!active && c == StateColor.INACTIVE) StateColor.ICON else c
    }

    fun text(ctx: android.content.Context, sp: Float, col: Int, weight: Int = 400) = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp); setTextColor(col); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
        if (weight >= 500) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** ha-relative-time format short: „vor 37 Sek.“, „vor 5 Min.“, „vor 2 Std.“, „vor 3 Tg.“ */
    /** hui-timestamp-display: time_format relative|date|time|datetime für Zeitstempel-Sensoren (Standard relative). */
    /** HA state-display: Zustand dieser Domänen ist der Zeitstempel der letzten Auslösung, Anzeige wie Zeitstempel-Sensor (#41). */
    val TIMESTAMP_DOMAINS = setOf("button", "input_button", "scene", "event")

    fun timestamp(st: EntityState?, fmt: String?, id: String? = null): String? {
        if (st == null) return null
        if (st.attrs.optString("device_class") != "timestamp" && (id == null || Ha.domain(id) !in TIMESTAMP_DOMAINS)) return null
        val d = WeatherMoreInfo.parseIso(st.state) ?: return null
        val loc = java.util.Locale.getDefault()
        // HA-Format (de): Datum „22. November 2026“, Zeit „7:00“, beides „22. November 2026 um 07:00“
        val de = I18n.de
        return when (fmt) {
            "date" -> java.text.SimpleDateFormat(I18n.s(R.string.txt_mmmm_d_yyyy), I18n.locale).format(d)
            "time" -> java.text.SimpleDateFormat(I18n.s(R.string.txt_h_mm_a), I18n.locale).format(d)
            "datetime" -> java.text.SimpleDateFormat(I18n.s(R.string.txt_mmmm_d_yyyy_at_h_mm_a), I18n.locale).format(d)
            else -> relFuture(d.time / 1000.0)
        }
    }

    /** ha-relative-time mit Zukunft: „In 4 Stunden“ bzw. Vergangenheit wie WeatherMoreInfo.relative. */
    fun relFuture(epochSec: Double): String {
        val s = (epochSec - System.currentTimeMillis() / 1000.0).toLong()
        // ab 3.3.2b8 (Int#50): ab einem Tag Abstand wie ha-relative-time (numeric auto): „Morgen“, „Übermorgen“, „Nächste Woche“ …
        if (s >= 22 * 3600) return TodoListCard.relative(java.time.Instant.ofEpochMilli((epochSec * 1000).toLong()).atZone(java.time.ZoneId.systemDefault()))
        // ab 2.52b1 (#41): Vergangenheit wie ha-relative-time mit Wochen/Monaten/Jahren („vor 3 Monaten“) statt nur Tagen
        if (s <= 0) return TodoListCard.relative(java.time.Instant.ofEpochMilli((epochSec * 1000).toLong()).atZone(java.time.ZoneId.systemDefault()))
        fun f(n: Long, one: Int, many: Int) = I18n.s(if (n == 1L) one else many, n)
        return when {
            s < 60 -> f(s, R.string.in_second, R.string.in_seconds)
            s < 3600 -> f(Math.round(s / 60.0), R.string.in_minute, R.string.in_minutes)
            s < 86400 -> f(Math.round(s / 3600.0), R.string.in_hour, R.string.in_hours)
            s < 2 * 86400 -> I18n.s(R.string.txt_tomorrow)
            else -> f(Math.round(s / 86400.0), R.string.in_day, R.string.in_days)
        }
    }

    fun relShort(epochSec: Double): String {
        val s = ((System.currentTimeMillis() / 1000.0) - epochSec).toLong().coerceAtLeast(0)
        val (n, id) = when {
            s < 60 -> s to R.string.ago_sec
            s < 3600 -> s / 60 to R.string.ago_min
            s < 86400 -> s / 3600 to R.string.ago_hr
            else -> s / 86400 to R.string.ago_days
        }
        return I18n.s(id, n)
    }

    /** Textzeile auf CSS-line-height (px) bringen: Rand oben/unten. */
    fun lh(tv: TextView, px: Float): LinearLayout.LayoutParams {
        val fm = tv.paint.fontMetricsInt
        val m = Math.round((px - (fm.descent - fm.ascent)) / 2f)
        return LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = m; bottomMargin = m }
    }
}

/** entity wie hui-entity-card: Kopf (Name 16 medium, Symbol), Wert 28 + Einheit 16, optional Fußzeile. */
object EntityCardType : CardType {
    override val types = setOf("entity")
    override val specs = mapOf("entity" to """
        {
          "keys": ["entity", "name", "icon", "attribute", "unit", "state_color", "color", "tap_action", "hold_action",
                   "double_tap_action", "theme", "footer"],
          "superfluous": ["icon_height"]
        }
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 2)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        return build(card, p, id, null)
    }

    /** Auch für sensor (footer = Verlauf). */
    fun build(card: JSONObject, p: Panel, id: String, graph: View?): View {
        val ctx = p.act
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), 0) }
        val name = StdUtil.text(ctx, 16f, C.DIM, 500).apply { gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(ctx, 24, false)
        header.addView(name, LinearLayout.LayoutParams(0, ctx.dpi(40), 1f))
        // ab 3.2.1b5 (Card Style Studio): --mdc-icon-size aus card_mod (Kopfzeile wächst mit)
        val iconDp = icon.cmSizeDp?.coerceIn(8f, 200f)?.let { Math.round(it) } ?: 24
        header.addView(icon, LinearLayout.LayoutParams(ctx.dpi(iconDp), ctx.dpi(maxOf(40, iconDp))))
        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ctx.dpi(16), 0, ctx.dpi(16), ctx.dpi(16))
            isBaselineAligned = true
        }
        val value = StdUtil.text(ctx, 28f, C.TEXT)
        val unit = StdUtil.text(ctx, 16f, C.DIM)
        info.addView(value, LinearLayout.LayoutParams(WRAP, WRAP))
        info.addView(unit, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(4); leftMargin = ctx.dpi(4) })
        root.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        // ha-card justify-content: space-between → Abstand zwischen Kopf und Wert; mit festem Verlauf (Sensor) flex-start
        if (graph == null) root.addView(View(ctx), LinearLayout.LayoutParams(MATCH, 0, 1f))
        // .info margin-top −4; HA: Kopf, Wert, Fußzeile mit space-between → Wert mittig im Rest
        root.addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = -ctx.dpi(4) })
        if (graph == null) root.addView(View(ctx), LinearLayout.LayoutParams(MATCH, 0, 1f))
        val footerCfg = card.optJSONObject("footer")
        if (graph != null) {
            // Sensor: Verlauf unten über die ganze Breite (with-fixed-footer)
            val frame = FrameLayout(ctx)
            root.background = null
            frame.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
            frame.addView(graph, FrameLayout.LayoutParams(MATCH, ctx.dpi(40), Gravity.BOTTOM))
            frame.background = cardBg(ctx)
            frame.clipToOutline = true
            bind(card, p, id, name, icon, value, unit)
            attachActions(frame, p, card, id, "more-info")
            return frame
        }
        if (footerCfg != null && footerCfg.optString("type") == "buttons") root.addView(buttonsRow(footerCfg, p), LinearLayout.LayoutParams(MATCH, WRAP))
        bind(card, p, id, name, icon, value, unit)
        attachActions(root, p, card, id, "more-info")
        return root
    }

    private fun bind(card: JSONObject, p: Panel, id: String, name: TextView, icon: IconView, value: TextView, unit: TextView) {
        val stateColor = card.optBoolean("state_color", Ha.domain(id) == "light") || card.has("color")
        val cfgIcon = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = p.state(id)
            name.text = Ha.cardName(card, "name", st, id) ?: id
            icon.set(cfgIcon ?: Icons.forEntity(id, st), StdUtil.iconColor(id, st, stateColor, card.optString("color").ifEmpty { null }), false)
            val (v, u) = StdUtil.valueUnit(id, st, card)
            value.text = v; unit.text = u
            unit.visibility = if (u.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** footer type buttons (hui-buttons-header-footer): Symbole der Entitäten, je 40 dp Taste. */
    fun buttonsRow(cfg: JSONObject, p: Panel): View {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(8), 0, ctx.dpi(8), ctx.dpi(4)) }
        val arr = cfg.optJSONArray("entities") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.opt(i).let { if (it is String) JSONObject().put("entity", it) else it as? JSONObject } ?: continue
            val eid = o.optString("entity")
            val ic = IconView(ctx, 24, false)
            row.addView(ic, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(32)))
            p.bind(eid) {
                val st = p.state(eid)
                ic.set(o.optString("icon").ifEmpty { null } ?: Icons.forEntity(eid, st), StdUtil.iconColor(eid, st, true), false)
            }
            attachActions(ic, p, o, eid, if (Ha.domain(eid) in Ha.TOGGLEABLE) "toggle" else "more-info")
        }
        return row
    }
}

/** sensor wie hui-sensor-card: Entitätskarte mit Verlauf unten (graph: line), Standard 24 h. */
object SensorCardType : CardType {
    override val types = setOf("sensor")
    override val specs = mapOf("sensor" to """
        {
          "keys": ["entity", "name", "icon", "graph", "unit", "hours_to_show", "detail", "limits", "theme", "color",
                   "tap_action", "hold_action", "double_tap_action"],
          "values": {"graph": {"allowed": ["line", "none"]}}
        }
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 2)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").ifEmpty { return null }
        val graph = if (card.optString("graph") == "line") {
            val cfg = JSONObject().put("hours_to_show", card.optDouble("hours_to_show", 24.0)).put("detail", card.optInt("detail", 1) == 2)
            TrendGraph(p, id, cfg) { Theme.color("accent-color", 0xFFFF9800.toInt()) }
        } else null
        return EntityCardType.build(card, p, id, graph)
    }
}

/** glance wie hui-glance-card: Spalten (columns oder min(Anzahl, 5)), je Name, Symbol, Zustand. */
object GlanceCardType : CardType {
    override val types = setOf("glance")
    override val specs = mapOf("glance" to """
        {
          "keys": ["entities", "title", "show_name", "show_icon", "show_state", "columns", "state_color", "theme",
                   "color", "show_last_changed", "image", "time_format", "tap_action", "hold_action", "double_tap_action"]
        }
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val arr = card.optJSONArray("entities") ?: return null
        val ents = (0 until arr.length()).mapNotNull { i -> arr.opt(i).let { if (it is String) JSONObject().put("entity", it) else it as? JSONObject } }
        if (ents.isEmpty()) return null
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        if (title != null) root.addView(cardHeader(ctx, title))
        val cols = card.optInt("columns", 0).takeIf { it > 0 } ?: min(ents.size, 5)
        val showName = card.optBoolean("show_name", true); val showIcon = card.optBoolean("show_icon", true)
        val showState = card.optBoolean("show_state", true); val stateColor = card.optBoolean("state_color", true)
        val grid = android.widget.GridLayout(ctx).apply {
            columnCount = cols
            setPadding(ctx.dpi(16), if (title == null) ctx.dpi(16) else 0, ctx.dpi(16), ctx.dpi(4))
        }
        for (e in ents) {
            val id = e.optString("entity")
            val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0) }
            val name = StdUtil.text(ctx, 14f, C.TEXT).apply { gravity = Gravity.CENTER }
            val icon = IconView(ctx, 24, false)
            val state = StdUtil.text(ctx, 14f, C.TEXT).apply { gravity = Gravity.CENTER }
            // .name min-height line-height-normal (1.6 → 22,4); state-badge 40 + margin 8 0
            if (showName) cell.addView(name, LinearLayout.LayoutParams(MATCH, ctx.dpi(22)))
            if (showIcon) cell.addView(icon, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { topMargin = ctx.dpi(8); bottomMargin = ctx.dpi(8) })
            if (showState && e.optBoolean("show_state", true)) cell.addView(state, LinearLayout.LayoutParams(MATCH, ctx.dpi(22)))
            grid.addView(cell, android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)).apply { width = 0; bottomMargin = ctx.dpi(12) })
            val cfgIcon = e.optString("icon").ifEmpty { null }
            p.bind(id) {
                val st = p.state(id)
                name.text = Ha.cardName(e, "name", st, id) ?: id
                icon.set(cfgIcon ?: Icons.forEntity(id, st), StdUtil.iconColor(id, st, stateColor, e.optString("color").ifEmpty { null }), false)
                state.text = when {
                    e.optBoolean("show_last_changed") && st != null && st.lc > 0 -> WeatherMoreInfo.relative(st.lc)
                    else -> StdUtil.timestamp(st, e.optString("time_format").ifEmpty { null }, id) ?: Ha.stateText(id, st)
                }
            }
            attachActions(cell, p, e, id, "more-info")
        }
        root.addView(grid, LinearLayout.LayoutParams(MATCH, WRAP))
        return root
    }
}

/** gauge wie hui-gauge-card + ha-gauge: Halbkreis (Radius 40, Strich 15 von 100), Wert skaliert, Name darunter. */
object GaugeCardType : CardType {
    override val types = setOf("gauge")
    override val specs = mapOf("gauge" to """
        {
          "keys": ["entity", "name", "unit", "min", "max", "severity", "needle", "segments", "attribute", "theme", "color",
                   "tap_action", "hold_action", "double_tap_action"]
        }
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(0, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { return null }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = cardBg(ctx); setPadding(ctx.space(3), ctx.space(3), ctx.space(3), ctx.space(3))
        }
        val gauge = GaugeView(ctx, card)
        val name = StdUtil.text(ctx, 14f, C.TEXT).apply { gravity = Gravity.CENTER }
        root.addView(gauge, LinearLayout.LayoutParams(MATCH, WRAP))
        // .title: line-height expanded (2 → 28)
        root.addView(name, StdUtil.lh(name, ctx.dpf(28f)).apply { width = MATCH })
        p.bind(id) {
            val st = p.state(id)
            name.text = Ha.cardName(card, "name", st, id) ?: id
            val raw = card.optString("attribute").ifEmpty { null }?.let { st?.attrs?.opt(it)?.toString() } ?: st?.state
            val v = raw?.toDoubleOrNull()
            val unit = card.optString("unit").ifEmpty { null } ?: st?.attrs?.optString("unit_of_measurement").orEmpty()
            gauge.set(v, if (v == null) Ha.stateText(id, st) else StdUtil.valueUnit(id, st, card).first, unit)
        }
        attachActions(root, p, card, id, "more-info")
        return root
    }
}

@SuppressLint("ViewConstructor")
class GaugeView(ctx: android.content.Context, card: JSONObject) : View(ctx) {
    private val min = card.optDouble("min", 0.0)
    private val max = card.optDouble("max", 100.0)
    private val needle = card.optBoolean("needle")
    private val severity = card.optJSONObject("severity")
    private val segments = card.optJSONArray("segments")
    /** HA 2026.12: eine Farbe für den Bogen ohne segments/severity (computeCssColor). */
    private val color = card.optString("color").ifEmpty { null }?.let { StateColor.named(it) ?: Theme.parse(it) }
    /** ab 3.2.1b5 (Card Style Studio, Akzentfarbe): `ha-gauge { --gauge-color: … !important }` aus card_mod schlägt die Stufen. */
    private val cmColor = CardMod.static(card)?.let { s -> s.color(s.sub("ha-gauge").vars["gauge-color"]) }
    private var value: Double? = null
    private var text = ""
    private var unit = ""
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun set(v: Double?, t: String, u: String) { value = v; text = t; unit = u; invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        // ha-gauge (gemessen): Breite 100 %, höchstens 250; Behälter 0,5855 × Breite hoch (SVG 0,55 + Text darunter)
        val avail = MeasureSpec.getSize(w)
        val gw = min(avail, (250 * resources.displayMetrics.density).toInt())
        setMeasuredDimension(avail, Math.round(gw * 0.5855f))
    }

    private fun levels(): List<Pair<Double, Int>> {
        segments?.let { a ->
            return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
                val c = o.optString("color"); o.optDouble("from") to (StateColor.named(c) ?: Theme.parse(c) ?: StateColor.ICON) } }.sortedBy { it.first }
        }
        val s = severity ?: return color?.let { listOf(min to it) } ?: emptyList()
        val out = ArrayList<Pair<Double, Int>>()
        out += min to Theme.color("info-color", 0xFF039BE5.toInt())
        if (s.has("green")) out += s.optDouble("green") to Theme.color("success-color", 0xFF43A047.toInt())
        if (s.has("yellow")) out += s.optDouble("yellow") to Theme.color("warning-color", 0xFFFFA600.toInt())
        if (s.has("red")) out += s.optDouble("red") to Theme.color("error-color", 0xFFDB4437.toInt())
        return out.sortedBy { it.first }
    }

    private fun valueColor(v: Double): Int {
        cmColor?.let { return it }
        val lv = levels()
        // hui-gauge-card _computeSeverity: ohne Abschnitte normal = --info-color
        if (lv.isEmpty()) return Theme.color("info-color", 0xFF039BE5.toInt())
        return lv.lastOrNull { v >= it.first }?.second ?: lv.first().second
    }

    override fun onDraw(c: Canvas) {
        val gw = min(width.toFloat(), 250 * resources.displayMetrics.density)
        val s = gw / 100f                       // px je viewBox-Einheit
        val cx = width / 2f; val cy = gw / 2f    // Mittelpunkt unten
        val r = 40 * s
        stroke.strokeWidth = 15 * s
        val oval = RectF(cx - r, cy - r, cx + r, cy + r)
        fun frac(v: Double) = ((v - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()
        val lv = levels()
        if (!needle || lv.isEmpty()) {
            // .dial: --primary-background-color
            stroke.color = Theme.color("primary-background-color", 0xFF111111.toInt())
            c.drawArc(oval, 180f, 180f, false, stroke)
        }
        if (needle && lv.isNotEmpty()) {
            lv.forEachIndexed { i, (from, col) ->
                val a0 = 180f + 180f * frac(from)
                val a1 = 180f + 180f * (lv.getOrNull(i + 1)?.let { frac(it.first) } ?: 1f)
                stroke.color = col; c.drawArc(oval, a0, a1 - a0, false, stroke)
            }
        }
        val v = value
        if (v != null) {
            val ang = 180f * frac(v)
            if (needle) {
                // .needle: M -25 -2.5 L -47.5 0 L -25 2.5 z, gedreht
                c.save(); c.rotate(ang, cx, cy)
                val path = Path().apply { moveTo(cx - 25 * s, cy - 2.5f * s); lineTo(cx - 47.5f * s, cy); lineTo(cx - 25 * s, cy + 2.5f * s); close() }
                fill.color = C.TEXT; c.drawPath(path, fill)
                stroke.strokeWidth = 1 * s; stroke.color = C.TILE; c.drawPath(path, stroke)
                c.restore()
            } else {
                stroke.color = valueColor(v)
                c.drawArc(oval, 180f, ang, false, stroke)
            }
        }
        // .text (gemessen): Rahmen höchstens 55 % breit und 40 % des Behälters hoch, Unterkante bei 0,527 × Breite;
        // Rahmen = Textbox (Ascent + Descent)
        val label = if (unit.isNotEmpty() && v != null) "$text $unit" else text
        txt.color = C.TEXT; txt.textSize = 100f
        val tw = txt.measureText(label).coerceAtLeast(1f)
        val fm0 = txt.fontMetrics
        val th = fm0.descent - fm0.ascent
        val k = min(0.55f * gw / tw, 0.40f * 0.5855f * gw / th)
        txt.textSize = 100f * k
        val base = 0.527f * gw - txt.fontMetrics.descent
        c.drawText(label, cx, base, txt)
    }
}
