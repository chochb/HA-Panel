package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-energy-flow-card (src/m3-energy-flow-card.ts): Rauten-Diagramm (Ansicht 320×250, mit Akku 330) Solar oben, Netz links,
 * Haus rechts, Akku unten; Knoten 72 R26 (Füllung 18 %, Rand 2), Wert 13/700 + Name 11; Linien 4–20 dick (35 %), wandernde
 * Punkte; Autarkie-Balken 10. layout: compact = Kacheln nebeneinander. Verbraucher (devices) als Anteilsbalken + Zeilen.
 */
object M3EnergyFlowCard : CardType {
    override val types = setOf("custom:m3-energy-flow-card")
    override val specs = mapOf("custom:m3-energy-flow-card" to """{"keys": ["animation", "battery_charge_entity", "battery_color", "battery_entity", "battery_invert", "battery_name", "battery_soc_entity", "card_background", "card_version", "corners", "detail_mode", "devices", "flow_speed", "glass_background", "grid_color", "grid_entity", "grid_export_entity", "grid_import_entity", "grid_invert", "grid_name", "home_color", "home_entity", "home_name", "icon", "layout", "name", "node_tint_opacity", "pv_color", "pv_name", "radius", "secondary_text_color", "self_sufficiency_color", "show_battery", "show_header", "show_other", "show_self_sufficiency", "solar_entity", "source", "subtitle", "tap_action", "text_color", "text_opacity", "unit"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)
    private val PALETTE = intArrayOf(0xFF7FD1C0.toInt(), 0xFFF2A48C.toInt(), 0xFFB9A2EF.toInt(), 0xFFE9C46A.toInt())
    private const val OTHER = 0xFFC5CCC3.toInt()
    private val POWER = mapOf("w" to 1.0, "kw" to 1000.0, "mw" to 1e6)
    private val ENERGY = mapOf("wh" to 0.001, "kwh" to 1.0, "mwh" to 1000.0)

    class Node(val x: Float, val y: Float, val color: Int, val icon: String, val value: Double, val label: String, val sub: String? = null)
    class Line(val path: Path, val color: Int, val value: Double)

    class Diagram(ctx: Context) : View(ctx) {
        var nodes: List<Node> = emptyList(); var lines: List<Line> = emptyList(); var viewH = 250f; var junction = false
        var fmt: (Double) -> String = { it.toString() }; var animate = true; var dotMs = 2400L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val d = resources.displayMetrics.density; private val r = RectF()
        override fun onMeasure(w: Int, h: Int) { val W = MeasureSpec.getSize(w); setMeasuredDimension(W, (W * viewH / 320f).toInt()) }
        override fun onDraw(c: Canvas) {
            val s = width / 320f
            c.save(); c.scale(s, s)
            val mx = maxOf(1.0, lines.maxOfOrNull { it.value } ?: 1.0)
            val phase = if (animate) (System.nanoTime() / 1_000_000L % dotMs).toFloat() / dotMs * 40f else 0f
            for (l in lines) {
                val sw = minOf(20f, maxOf(4f, 4f + 16f * (l.value / mx).toFloat()))
                p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.pathEffect = null
                p.color = l.color; p.alpha = 89; p.strokeWidth = sw; c.drawPath(l.path, p)
                if (animate) { p.alpha = 255; p.strokeWidth = maxOf(2f, sw * 0.4f); p.pathEffect = DashPathEffect(floatArrayOf(0.1f, 20f), -phase); c.drawPath(l.path, p); p.pathEffect = null }
            }
            if (junction) { p.style = Paint.Style.FILL; p.color = C.TEXT; p.alpha = 128; c.drawCircle(160f, 145f, 3f, p) }
            for (n in nodes) {
                val fill = M3.tint(n.color, 18f)
                r.set(n.x - 36, n.y - 36, n.x + 36, n.y + 36)
                p.style = Paint.Style.FILL; p.alpha = 255; p.color = fill; c.drawRoundRect(r, 26f, 26f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = n.color; c.drawRoundRect(r, 26f, 26f, p)
                p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
                Mdi.glyph(n.icon)?.let { g -> p.typeface = Mdi.typeface; p.textSize = 22f; p.color = M3.ink(n.color, fill); c.drawText(g, n.x, n.y - 36 * 0.39f + 8f, p) }
                p.typeface = Theme.typeface(700); p.textSize = 13f; p.color = C.TEXT; c.drawText(fmt(n.value), n.x, n.y + 36 - 14, p)
                p.typeface = Theme.typeface(400); p.textSize = 11f; p.color = C.TEXT; p.alpha = 153; c.drawText(n.label, n.x, n.y + 36 + 16, p)
                n.sub?.let { c.drawText(it, n.x, n.y + 36 + 30, p) }
                p.alpha = 255
            }
            c.restore()
            if (animate && lines.isNotEmpty() && isAttachedToWindow) postInvalidateDelayed(33)
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val entities = card.optString("source") == "entities"
        val pvC = M3.color(card.opt("pv_color")) ?: M3.SOLAR; val gridC = M3.color(card.opt("grid_color")) ?: M3.GRID
        val homeC = M3.color(card.opt("home_color")) ?: M3.HOME; val batC = M3.color(card.opt("battery_color")) ?: M3.OK
        val ssC = M3.color(card.opt("self_sufficiency_color")) ?: M3.OK
        val compact = card.optString("layout") == "compact"
        val devices = M3.objs(card.optJSONArray("devices")).filter { it.optString("entity").isNotEmpty() }.take(4)
        val header = M3Header(ctx)
        if (M3.bool(card, "show_header", !compact)) f.add(header)
        val diagram = Diagram(ctx).apply { animate = card.optString("animation") != "off"; dotMs = when (card.optString("flow_speed")) { "slow" -> 3600L; "fast" -> 1200L; else -> 2400L } }
        val crow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val consumers = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val ssLabel = M3.text(ctx, 13f, 400).apply { alpha = 0.7f }; val ssVal = M3.text(ctx, 15f, 700, M3.ink(ssC, M3.surface, 3.0))
        val ssFill = View(ctx).apply { background = M3.rounded(M3.fill(ssC), 5f, ctx) }
        val ssTrack = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 10f), 5f, ctx); addView(ssFill, FrameLayout.LayoutParams(0, -1)) }
        val ss = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; addView(ssLabel, LinearLayout.LayoutParams(0, -2, 1f)); addView(ssVal) })
            addView(ssTrack, LinearLayout.LayoutParams(-1, ctx.dpi(10)).apply { topMargin = ctx.dpi(6) }) }
        if (compact) f.add(crow) else { f.add(diagram); f.add(consumers) }
        if (M3.bool(card, "show_self_sufficiency", true) && !compact) f.add(ss)
        card.optJSONObject("tap_action")?.let { a -> f.setOnClickListener { M3.run(p, a, null, card = card) } }

        var measure = "energy"; var divisor = 1.0; var unitLbl = "kWh"
        var solar = 0.0; var gImp = 0.0; var gExp = 0.0; var bCh = 0.0; var bDis = 0.0; var homeRead: Double? = null
        var hasSolar = false; var hasBat = false; var devVals = DoubleArray(devices.size); var noDash = false
        fun nf(v: Double): String = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (measure == "power" && divisor == 1.0) 0 else 2 }.format(v / divisor)
        fun home() = homeRead ?: (solar + gImp - gExp - bCh + bDis)
        fun soc(): Double? = M3.str(card, "battery_soc_entity")?.let { p.state(it)?.state?.toDoubleOrNull() }

        fun render() {
            val power = measure == "power"
            val largest = maxOf(solar, gImp, gExp, bCh, bDis, devVals.maxOrNull() ?: 0.0)
            val cu = M3.str(card, "unit")
            if (cu != null) { unitLbl = cu; divisor = (if (power) POWER else ENERGY)[cu.lowercase()]?.let { if (power) it else it } ?: 1.0 }
            else if (power) { if (largest >= 1000) { unitLbl = "kW"; divisor = 1000.0 } else { unitLbl = "W"; divisor = 1.0 } } else { unitLbl = "kWh"; divisor = 1.0 }
            header.bind(M3.str(card, "icon") ?: "mdi:home-lightning-bolt-outline", C.TEXT, card.optDouble("text_opacity", 12.0).toFloat(),
                M3.str(card, "name") ?: M3.t(ctx, "flow_default_name"),
                if (noDash) M3.t(ctx, "gauge_no_energy_dashboard") else M3.str(card, "subtitle") ?: M3.t(ctx, if (power) "flow_subtitle_now" else "flow_subtitle_today"))
            fun lbl(key: String, own: String?, socV: Double? = null): String { var n = own ?: M3.t(ctx, "flow_node_$key")
                if (socV != null) n = "$n ${Math.round(socV)} %"; return if (unitLbl.isNotEmpty()) "$n · $unitLbl" else n }
            val showBat = when (card.optString("show_battery")) { "always" -> true; "never" -> false; else -> hasBat }
            val exporting = gExp > gImp
            val gVal = if (exporting) gExp else gImp; val other = if (exporting) gImp else gExp
            val gIcon = if (exporting) "mdi:transmission-tower-export" else if (gImp > 0) "mdi:transmission-tower-import" else "mdi:transmission-tower"
            val gName = if (exporting) M3.t(ctx, "flow_node_export") else M3.str(card, "grid_name") ?: M3.t(ctx, "flow_node_grid")
            val gSub = if (other > 0) M3.t(ctx, if (exporting) "flow_import_short" else "flow_export_short").replace("{v}", nf(other)) else null
            val h = home()
            val sSelf = if (h > 0) ((h - gImp) / h * 100).coerceIn(0.0, 100.0) else 0.0
            if (compact) {
                crow.removeAllViews()
                class T(val color: Int, val icon: String, val v: Double, val name: String, val dir: String?, val side: String, val note: String? = null)
                val ts = ArrayList<T>()
                if (hasSolar) ts += T(pvC, "mdi:white-balance-sunny", solar, M3.str(card, "pv_name") ?: M3.t(ctx, "flow_node_pv"), if (solar > 0) "to" else null, "left")
                ts += T(gridC, gIcon, gVal, M3.str(card, "grid_name") ?: M3.t(ctx, "flow_node_grid"), if (exporting) "from" else if (gImp > 0) "to" else null, "left")
                ts += T(homeC, "mdi:home", Math.max(0.0, h), M3.str(card, "home_name") ?: M3.t(ctx, "flow_node_home"), null, "home",
                    if (M3.bool(card, "show_self_sufficiency", true)) M3.t(ctx, "flow_compact_self").replace("{p}", "${Math.round(sSelf)}") else null)
                if (showBat) { val ch = bCh > bDis; val sc = soc()
                    val lv = sc?.let { Math.max(10, Math.min(100, (Math.round(it / 10) * 10).toInt())) }
                    val ic = if (lv == null) (if (ch) "mdi:battery-charging" else "mdi:battery-arrow-down-outline") else if (ch) "mdi:battery-charging-$lv" else if (lv == 100) "mdi:battery" else "mdi:battery-$lv"
                    ts += T(batC, ic, if (ch) bCh else bDis, sc?.let { "${Math.round(it)} %" } ?: (M3.str(card, "battery_name") ?: M3.t(ctx, "flow_node_battery")), if (bDis > bCh) "to" else if (ch) "from" else null, "right") }
                ts.forEach { t ->
                    val fill = M3.tint(t.color, if (t.v > 0) 18f else 8f)
                    val arrow = t.dir?.let { if ((t.side == "left") == (it == "to")) "mdi:chevron-double-right" else "mdi:chevron-double-left" }
                    crow.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(2), ctx.dpi(8), ctx.dpi(2), ctx.dpi(6))
                        if (t.side == "home") background = M3.rounded(M3.tint(homeC, 8f), 18f, ctx)
                        addView(FrameLayout(ctx).apply { background = M3.rounded(fill, 13f, ctx); if (t.v <= 0) alpha = 0.6f
                            addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(t.icon, M3.ink(t.color, fill), false) }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { bottomMargin = ctx.dpi(2) })
                        addView(M3.text(ctx, 15f, 700).apply { text = android.text.SpannableStringBuilder(nf(t.v)).apply { val s0 = length; append(unitLbl); setSpan(android.text.style.AbsoluteSizeSpan(10, true), s0, length, 0) } })
                        addView(M3.text(ctx, 11f, 400).apply { alpha = 0.6f; text = t.name; gravity = Gravity.CENTER })
                        if (arrow != null) addView(IconView(ctx, 16, false).apply { set(arrow, M3.ink(t.color, M3.surface, 3.0), false) })
                        else if (t.note != null) addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            addView(IconView(ctx, 12, false).apply { set("mdi:leaf", M3.ink(ssC, M3.surface, 3.0), false) }); addView(M3.text(ctx, 10f, 600, M3.ink(ssC, M3.surface, 3.0)).apply { text = t.note }) })
                        else addView(View(ctx), LinearLayout.LayoutParams(1, ctx.dpi(16)))
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (crow.childCount > 0) marginStart = ctx.dpi(4) })
                }
                return
            }
            // Raute
            val spare = Math.max(0.0, solar - gExp)
            val chFromSolar = if (hasSolar) Math.min(bCh, spare) else 0.0
            val toHome = Math.max(0.0, spare - chFromSolar); val toGrid = Math.min(gExp, solar)
            val nodes = ArrayList<Node>()
            if (hasSolar) nodes += Node(160f, 46f, pvC, "mdi:white-balance-sunny", solar, lbl("pv", M3.str(card, "pv_name")))
            nodes += Node(52f, 160f, gridC, gIcon, gVal, if (unitLbl.isNotEmpty()) "$gName · $unitLbl" else gName, gSub)
            nodes += Node(268f, 160f, homeC, "mdi:home", Math.max(0.0, h), lbl("home", M3.str(card, "home_name")))
            fun elbow(x1: Float, y1: Float, bend: Float, x2: Float) = Path().apply { val hd = if (x2 > x1) 1 else -1
                moveTo(x1, y1); lineTo(x1, bend - 20); quadTo(x1, bend, x1 + hd * 20, bend); lineTo(x2, bend) }
            val lines = ArrayList<Line>()
            if (hasSolar && toHome > 0) lines += Line(elbow(160f, 82f, 145f, 232f), pvC, toHome)
            if (hasSolar && toGrid > 0) lines += Line(elbow(160f, 82f, 145f, 88f), pvC, toGrid)
            if (gImp > 0) lines += Line(Path().apply { moveTo(88f, 160f); lineTo(232f, 160f) }, gridC, gImp)
            if (showBat) {
                val ch = bCh >= bDis
                nodes += Node(160f, 262f, batC, if (ch) "mdi:battery-charging" else "mdi:battery-arrow-down-outline", if (ch) bCh else bDis, lbl("battery", M3.str(card, "battery_name"), soc()))
                if (chFromSolar > 0) lines += Line(Path().apply { moveTo(160f, 82f); lineTo(160f, 226f) }, pvC, chFromSolar)
                if (bDis > 0) lines += Line(Path().apply { val r = 12f; val x1 = 196f; val y1 = 262f; val xUp = 268f - 36 - 16; val yIn = 160f + 36 - 14
                    moveTo(x1, y1); lineTo(xUp - r, y1); quadTo(xUp, y1, xUp, y1 - r); lineTo(xUp, yIn + r); quadTo(xUp, yIn, xUp + r, yIn); lineTo(232f, yIn) }, batC, bDis)
            }
            diagram.viewH = if (showBat) 330f else 250f; diagram.junction = lines.size > 1; diagram.fmt = { nf(it) }
            diagram.nodes = nodes; diagram.lines = lines; diagram.requestLayout(); diagram.invalidate()
            ssLabel.text = M3.t(ctx, if (power) "flow_self_sufficiency_now" else "flow_self_sufficiency"); ssVal.text = "${Math.round(sSelf)}%"
            ssFill.post { ssFill.layoutParams = (ssFill.layoutParams as FrameLayout.LayoutParams).apply { width = if (sSelf < 0.5) 0 else (ssTrack.width * Math.max(4.0, sSelf) / 100).toInt() }; ssFill.requestLayout() }
            // Verbraucher
            consumers.removeAllViews()
            if (devices.isNotEmpty()) {
                val v = devVals.map { Math.max(0.0, it) }; val sum = v.sum(); val whole = Math.max(h, sum)
                val shares = ArrayList<Triple<Int, Double, Double>>(); v.forEachIndexed { i, x -> shares += Triple(i, x, if (whole > 0) x / whole else 0.0) }
                val oth = whole - sum
                if (M3.bool(card, "show_other", true) && oth > whole * 0.005 && oth > 0) shares += Triple(-1, oth, oth / whole)
                fun colOf(i: Int) = if (i < 0) OTHER else M3.color(devices[i].opt("color")) ?: PALETTE[i % PALETTE.size]
                consumers.addView(M3.text(ctx, 12f, 400).apply { alpha = 0.8f; text = M3.t(ctx, "flow_in_home") })
                consumers.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    shares.filter { it.third > 0.004 }.forEach { s -> addView(View(ctx).apply { background = M3.rounded(colOf(s.first), 5f, ctx) }, LinearLayout.LayoutParams(0, -1, s.third.toFloat()).apply { if (childCount > 0) marginStart = ctx.dpi(4) }) } },
                    LinearLayout.LayoutParams(-1, ctx.dpi(10)).apply { topMargin = ctx.dpi(8) })
                shares.forEach { (i, value, share) ->
                    val c = colOf(i); val d = devices.getOrNull(i)
                    val nm = if (d == null) M3.t(ctx, "flow_other") else M3.str(d, "name") ?: p.state(d.optString("entity"))?.let { M3.name(JSONObject(), d.optString("entity"), it) } ?: d.optString("entity")
                    val ic = if (d == null) "mdi:dots-horizontal-circle-outline" else M3.str(d, "icon") ?: p.state(d.optString("entity"))?.attrs?.optString("icon")?.ifEmpty { null } ?: "mdi:power-plug"
                    val sec = if (d == null) M3.t(ctx, "flow_other_hint") else M3.str(d, "secondary")?.let { s -> if (s.contains('.') && p.state(s) != null) M3.stateWithUnit(s, p.state(s)) else s }
                    consumers.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        background = M3.rounded(M3.tint(C.TEXT, 5f), 16f, ctx); setPadding(ctx.dpi(12), ctx.dpi(10), ctx.dpi(12), ctx.dpi(10))
                        addView(FrameLayout(ctx).apply { background = M3.rounded(HaUi.alpha(c, 0.22f), 14f, ctx)
                            addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(ic, c, false) }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(M3.text(ctx, 14f, 500).apply { text = nm })
                            if (sec != null) addView(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; text = sec }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                            addView(M3.text(ctx, 14f, 700).apply { text = "${nf(value)} $unitLbl" }); addView(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; text = "${Math.round(share * 100)} %" }) })
                        if (d != null) setOnClickListener { M3DetailSheet.open(p, card, d.optString("entity")) }
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
                }
            }
            consumers.visibility = if (consumers.childCount > 0) View.VISIBLE else View.GONE
        }

        fun readEntities() {
            val ids = listOfNotNull(M3.str(card, "solar_entity"), M3.str(card, "grid_entity"), M3.str(card, "grid_import_entity"), M3.str(card, "grid_export_entity"),
                M3.str(card, "battery_entity"), M3.str(card, "battery_charge_entity"), M3.str(card, "home_entity")).mapNotNull { p.state(it) }
            measure = if (ids.isNotEmpty() && ids.all { st -> val u = M3.unit(st).lowercase(); u in POWER || (st.attrs.optString("device_class") == "power" && u !in ENERGY) }) "power" else "energy"
            fun signed(id: String?): Double? { val st = id?.let { p.state(it) } ?: return null; val v = st.state.toDoubleOrNull() ?: return null
                return v * ((if (measure == "power") POWER else ENERGY)[M3.unit(st).lowercase()] ?: 1.0) }
            fun read(id: String?) = Math.max(0.0, signed(id) ?: 0.0)
            hasSolar = M3.str(card, "solar_entity") != null; hasBat = M3.str(card, "battery_entity") != null || M3.str(card, "battery_charge_entity") != null
            solar = read(M3.str(card, "solar_entity"))
            M3.str(card, "grid_entity")?.let { val g = (signed(it) ?: 0.0) * (if (M3.bool(card, "grid_invert", false)) -1 else 1); gImp = Math.max(0.0, g); gExp = Math.max(0.0, -g) }
                ?: run { gImp = read(M3.str(card, "grid_import_entity")); gExp = read(M3.str(card, "grid_export_entity")) }
            if (M3.str(card, "battery_charge_entity") != null) { bDis = read(M3.str(card, "battery_entity")); bCh = read(M3.str(card, "battery_charge_entity")) }
            else { val b = (signed(M3.str(card, "battery_entity")) ?: 0.0) * (if (M3.bool(card, "battery_invert", false)) -1 else 1); bDis = Math.max(0.0, b); bCh = Math.max(0.0, -b) }
            homeRead = M3.str(card, "home_entity")?.let { signed(it) }?.let { Math.max(0.0, it) }
            devVals = devices.map { read(it.optString("entity")) }.toDoubleArray()
            render()
        }
        fun fetch() {
            if (entities) { readEntities(); return }
            measure = "energy"
            M3Energy.sources(p) { s ->
                if (s == null) { noDash = true; render(); return@sources }
                noDash = false; hasSolar = s.solar.isNotEmpty(); hasBat = s.batteryFrom.isNotEmpty() || s.batteryTo.isNotEmpty()
                val all = (s.solar + s.gridFrom + s.gridTo + s.batteryFrom + s.batteryTo + devices.map { it.optString("entity") }).distinct()
                M3Energy.todayChange(p, all) { m ->
                    if (m == null) return@todayChange
                    fun sum(l: List<String>) = l.sumOf { m[it] ?: 0.0 }
                    solar = sum(s.solar); gImp = sum(s.gridFrom); gExp = sum(s.gridTo); bCh = sum(s.batteryTo); bDis = sum(s.batteryFrom)
                    devVals = devices.map { m[it.optString("entity")] ?: 0.0 }.toDoubleArray()
                    render()
                }
            }
        }
        render(); fetch()
        if (entities) (listOfNotNull(M3.str(card, "solar_entity"), M3.str(card, "grid_entity"), M3.str(card, "grid_import_entity"), M3.str(card, "grid_export_entity"),
            M3.str(card, "battery_entity"), M3.str(card, "battery_charge_entity"), M3.str(card, "home_entity"), M3.str(card, "battery_soc_entity")) + devices.map { it.optString("entity") })
            .distinct().forEach { p.bind(it) { readEntities() } }
        else {
            M3.str(card, "battery_soc_entity")?.let { p.bind(it) { render() } }
            val ticker = object : Runnable { override fun run() { if (f.isAttachedToWindow) fetch(); f.postDelayed(this, 5 * 60_000L) } }
            f.postDelayed(ticker, 5 * 60_000L)
        }
        diagram.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.invalidate() }; override fun onViewDetachedFromWindow(v: View) {} })
        return f
    }
}
