package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * m3-heating-card (src/m3-heating-card.ts): Heizung je Raum als Kacheln (auto-fill ≥150, Lücke 10, quadratisch, min. 120,
 * Radius 24, Polster 12/14/14). Füllung steigt bis zum Sollwert (Tönung 62 % heizt / 22 % bereit), optional Ist-Linie.
 * Napf 32 (rund aus, Radius 12 an) schaltet heat/off; Wert 40/700 mit ° 22; Status 12. Halten 320 ms + Ziehen = Sollwert,
 * Tippen = Mehr-Infos, Pfeile (show_arrows) senden nach 700 ms. Auto: alle climate.* (Vorlage + Abo).
 */
object M3HeatingCard : CardType {
    override val types = setOf("custom:m3-heating-card")
    override val specs = mapOf("custom:m3-heating-card" to """{"keys": ["animation", "card_background", "card_version", "chips", "collapse_memory", "collapse_state_entity", "collapsible", "color", "color_by_temperature", "columns", "corners", "default_collapsed", "detail_mode", "detail_options", "entities", "entity", "glass_background", "humidity_entity", "icon", "name", "off_style", "radius", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_arrows", "show_header", "show_humidity", "show_now_line", "step", "text_color", "tile_height", "tile_size"]}""")
    override fun defaultSize(card: JSONObject) = if (card.has("entity")) SectionGrid.LP(6, 0) else SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val HEAT = 0xFFEF8A5A.toInt()

    /** Kachelraster wie CSS grid auto-fill (Spaltenzahl aus Mindestbreite, ohne Aufblähen einzelner Kacheln). */
    private class Grid(ctx: Context, val gap: Int, val minItem: Int, val columns: Int) : ViewGroup(ctx) {
        private fun cols(w: Int) = if (columns > 0) columns else max(1, (w + gap) / (minItem + gap))
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec); val n = cols(w); val cw = (w - gap * (n - 1)) / n
            var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                rowH = max(rowH, c.measuredHeight)
                if (i % n == n - 1 || i == childCount - 1) { y += rowH + (if (i == childCount - 1) 0 else gap); rowH = 0 }
            }
            setMeasuredDimension(w, y)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; val n = cols(w); val cw = (w - gap * (n - 1)) / n
            var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i); val col = i % n
                val x = col * (cw + gap)
                c.layout(x, y, x + cw, y + c.measuredHeight)
                rowH = max(rowH, c.measuredHeight)
                if (col == n - 1) { y += rowH + gap; rowH = 0 }
            }
        }
    }

    /** Kachel: quadratisch (oder tile_height), Füllung von unten, gestrichelte Ist-Linie. */
    private class Tile(ctx: Context, val ratio: Float, val fixedH: Int, val minH: Int) : FrameLayout(ctx) {
        var fill = 0f; var fillColor = 0; var now: Float? = null; var nowColor = 0
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        init { setWillNotDraw(false); clipToOutline = true }
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val h = if (fixedH > 0) fixedH else max(minH, (w / ratio).roundToInt())
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (fill > 0f) { paint.color = fillColor; c.drawRect(0f, height * (1f - fill), width.toFloat(), height.toFloat(), paint) }
            now?.let { n ->
                val d = resources.displayMetrics.density
                dash.color = nowColor; dash.strokeWidth = 2 * d; dash.pathEffect = DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f)
                val y = height * (1f - n) - d
                c.drawLine(14 * d, y, width - 46 * d, y, dash)
            }
        }
    }

    private class Room(val id: String, val name: String, val icon: String?, val st: EntityState?, val min: Double, val max: Double, val step: Double,
        val target: Double?, val current: Double?, val humidity: Double?, val range: Pair<Double, Double>?, val off: Boolean, val missing: Boolean,
        val heating: Boolean, val reached: Boolean)

    private class Pending(var value: Double, var until: Long = 0L, var commit: Runnable? = null)

    @SuppressLint("ClickableViewAccessibility")
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val single = M3.str(card, "entity") != null
        val f = M3Frame(p, card)
        val heatCfg = M3.color(card.opt("color")) ?: HEAT
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        val configured: List<String> = M3.str(card, "entity")?.let { listOf(it) }
            ?: card.optJSONArray("entities")?.let { a -> (0 until a.length()).mapNotNull { i -> when (val o = a.opt(i)) { is String -> o; is JSONObject -> M3.str(o, "entity"); else -> null } } } ?: emptyList()
        val own = HashMap<String, JSONObject>()
        card.optJSONArray("entities")?.let { a -> for (i in 0 until a.length()) (a.opt(i) as? JSONObject)?.let { o -> M3.str(o, "entity")?.let { own[it] = o } } }
        val auto = configured.isEmpty()
        var discovered: List<String> = emptyList()
        fun ids() = if (auto) discovered else configured
        val pending = HashMap<String, Pending>()
        var dragging: String? = null
        val stepCfg = if (card.has("step")) card.optDouble("step") else Double.NaN

        fun num(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { !it.isNaN() && !it.isInfinite() }
        fun rooms(): List<Room> = ids().map { id ->
            val st = p.state(id); val a = st?.attrs ?: JSONObject()
            val target = num(a.opt("temperature")); val low = num(a.opt("target_temp_low")); val high = num(a.opt("target_temp_high"))
            val cur = num(a.opt("current_temperature"))
            val missing = st == null || st.state == "unavailable" || st.state == "unknown"
            val off = !missing && st!!.state == "off"
            val action = a.optString("hvac_action").takeIf { it.isNotEmpty() && it != "null" }
            val reached = target != null && cur != null && cur >= target - 0.2
            val heating = !missing && !off && (if (action != null) action == "heating" else target != null && cur != null && !reached)
            val o = if (single) card else own[id]
            val humId = o?.let { M3.str(it, "humidity_entity") }
            val hum = if (humId != null) p.state(humId)?.state?.toDoubleOrNull() else num(a.opt("current_humidity"))
            Room(id, o?.let { M3.str(it, "name") } ?: a.optString("friendly_name").takeIf { it.isNotEmpty() } ?: id, o?.let { M3.str(it, "icon") }, st,
                num(a.opt("min_temp")) ?: 7.0, num(a.opt("max_temp")) ?: 30.0, if (!stepCfg.isNaN()) stepCfg else num(a.opt("target_temp_step")) ?: 0.5,
                target, cur, hum, if (target == null && low != null && high != null) low to high else null, off, missing, heating, reached)
        }
        fun shown(r: Room) = pending[r.id]?.value ?: r.target
        fun clampStep(r: Room, v: Double): Double { val s = Math.round(v / r.step) * r.step; return min(r.max, max(r.min, Math.round(s * 100) / 100.0)) }
        fun fmt1(v: Double) = M3.fmt(v, 1)
        fun commit(r: Room, v: Double) {
            p.call("climate.set_temperature", JSONObject().put("entity_id", r.id), JSONObject().put("temperature", v))
            pending[r.id] = Pending(v, System.currentTimeMillis() + 8000)
        }

        lateinit var render: () -> Unit
        fun tile(r: Room): View {
            val active = !r.missing && !r.off
            val v = shown(r)
            val span = (r.max - r.min).takeIf { it != 0.0 } ?: 1.0
            fun level(x: Double) = (((x - r.min) / span).coerceIn(0.0, 1.0)).toFloat()
            val heat = heatCfg
            val ratio = card.optDouble("tile_ratio", 1.0).toFloat().takeIf { it > 0f } ?: 1f
            val t = Tile(ctx, ratio, if (card.has("tile_height")) ctx.dpi(card.optInt("tile_height")) else 0, ctx.dpi(120))
            // off_style: plain (2.16.0) = aus wie eine ausgeschaltete Knopf-Karte: bloßes Glas
            val bg = if (active) M3.tint(heat, 6f) else if (card.optString("off_style") == "plain") HaUi.alpha(M3.surface, 0.55f) else M3.tint(sec, 14f)
            t.background = GradientDrawable().apply { cornerRadius = ctx.dpf(24f); setColor(bg); if (single) setStroke(1, 0x40646464) }
            t.fill = if (active && v != null) level(v) else 0f
            t.fillColor = M3.tint(heat, if (r.heating) 62f else 22f)
            if (card.optBoolean("show_now_line") && active && r.current != null) { t.now = level(r.current); t.nowColor = HaUi.alpha(C.TEXT, 0.45f) }
            if (dragging == r.id) { t.scaleX = 1.02f; t.scaleY = 1.02f }
            t.setPadding(ctx.dpi(14), ctx.dpi(12), ctx.dpi(14), ctx.dpi(14))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            // oben: Napf + Name
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val wellBg = when { r.heating -> heat; active -> M3.tint(heat, 20f); else -> HaUi.alpha(sec, 0.12f) }
            val glyph = when { r.heating -> M3.on(heat); active -> M3.ink(heat, wellBg, 3.0); else -> sec }
            val shaped = card.optBoolean("shape_by_state", true)
            val well = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { setColor(wellBg); cornerRadius = if (shaped && !active) ctx.dpf(16f) else ctx.dpf(12f) }
                addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set(r.icon ?: if (r.off || r.missing) "mdi:power" else "mdi:fire", glyph, false) }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener {
                    val modes = r.st?.attrs?.optJSONArray("hvac_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                    val on = if ("heat" in modes) "heat" else modes.firstOrNull { it != "off" } ?: "heat"
                    p.call("climate.set_hvac_mode", JSONObject().put("entity_id", r.id), JSONObject().put("hvac_mode", if (r.off) on else "off"))
                }
            }
            top.addView(well, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
            top.addView(M3.text(ctx, 15f, 600).apply { text = r.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
            col.addView(top, M3.lp())
            col.addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
            // unten: Wert + Status
            val big = M3.text(ctx, 40f, 700, C.TEXT).apply { includeFontPadding = false; maxLines = 1; letterSpacing = -0.025f; if (!(active && (v != null || r.range != null))) alpha = 0.55f }
            fun withDeg(s: String): CharSequence = SpannableStringBuilder(s).apply { val st = length; append("°"); setSpan(AbsoluteSizeSpan(22, true), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); setSpan(android.text.style.SuperscriptSpan(), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            big.text = when {
                r.missing -> "–"
                r.off -> M3.t(ctx, "heating_off")
                r.range != null -> withDeg("${fmt1(r.range.first)}–${fmt1(r.range.second)}")
                v != null -> withDeg(fmt1(v))
                else -> "–"
            }
            col.addView(big, M3.lp())
            val status = when { r.missing -> M3.t(ctx, "unavailable"); r.off -> M3.t(ctx, "heating_off"); r.heating -> M3.t(ctx, "heating_heating")
                r.reached -> M3.t(ctx, "heating_reached"); else -> M3.t(ctx, "heating_ready") }
            val nowText = listOfNotNull(r.current?.let { "${M3.t(ctx, "heating_now")} ${fmt1(it)} °C" },
                if (card.optBoolean("show_humidity")) r.humidity?.let { "${it.roundToInt()} %" } else null).joinToString(" · ")
            col.addView(M3.text(ctx, 12f, 400, sec).apply { text = listOf(if (r.off) "" else status, nowText).filter { it.isNotEmpty() }.joinToString(" · "); maxLines = 2 },
                M3.lp().apply { topMargin = ctx.dpi(2) })
            t.addView(col, FrameLayout.LayoutParams(-1, -1))
            // Pfeile
            val steppable = card.optBoolean("show_arrows") && active && v != null && r.range == null
            if (steppable) {
                val arrows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                for ((icon, dir) in listOf("mdi:chevron-up" to 1, "mdi:chevron-down" to -1)) {
                    arrows.addView(FrameLayout(ctx).apply {
                        addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(icon, sec, false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener {
                            val base = shown(r) ?: return@setOnClickListener
                            val nv = clampStep(r, base + dir * r.step)
                            val old = pending[r.id]; old?.commit?.let { f.removeCallbacks(it) }
                            val pe = Pending(nv); val run = Runnable { pe.commit = null; commit(r, nv); render() }
                            pe.commit = run; pending[r.id] = pe; f.postDelayed(run, 700); render()
                        }
                    }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(28)))
                }
                t.addView(arrows, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.TOP).apply { topMargin = ctx.dpi(50) - ctx.dpi(12); marginEnd = ctx.dpi(6) - ctx.dpi(14) })
                t.clipChildren = false
            }
            // Gesten: Halten 320 ms, dann senkrecht ziehen; Tippen = Mehr-Infos
            var downY = 0f; var downX = 0f; var startV = 0.0; var held = false; var moved = false
            val hold = Runnable {
                if (!active || r.target == null || r.range != null) return@Runnable
                held = true; dragging = r.id; startV = shown(r) ?: r.target
                t.parent?.requestDisallowInterceptTouchEvent(true)
                t.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                t.animate().scaleX(1.02f).scaleY(1.02f).setDuration(200).start()
            }
            t.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; held = false; moved = false; t.postDelayed(hold, 320); true }
                    MotionEvent.ACTION_MOVE -> {
                        if (held) {
                            val nv = clampStep(r, startV + (downY - e.y) / max(1, t.height) * span)
                            if (pending[r.id]?.value != nv) {
                                pending[r.id] = Pending(nv)
                                t.fill = level(nv); t.invalidate(); big.text = withDeg(fmt1(nv))
                                t.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        } else if (abs(e.y - downY) > ctx.dpf(8f) || abs(e.x - downX) > ctx.dpf(8f)) { moved = true; t.removeCallbacks(hold) }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        t.removeCallbacks(hold)
                        if (held) { dragging = null; val nv = pending[r.id]?.value; if (nv != null && nv != r.target) commit(r, nv) else pending.remove(r.id); render() }
                        else if (!moved) M3.run(p, card.optJSONObject("tap_action"), r.id, JSONObject().put("action", "more-info"), card = card)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> { t.removeCallbacks(hold); if (held) { dragging = null; pending.remove(r.id); render() }; true }
                    else -> false
                }
            }
            return t
        }

        val header = M3Header(ctx)
        render = render@{
            if (dragging != null) return@render
            // Wartewert fallen lassen, sobald gemeldet oder abgelaufen
            val nowMs = System.currentTimeMillis()
            pending.entries.removeAll { (id, pe) -> pe.commit == null && (num(p.state(id)?.attrs?.opt("temperature")) == pe.value || (pe.until in 1 until nowMs)) }
            f.removeAllViews()
            val rs = rooms()
            if (single) { rs.firstOrNull()?.let { f.add(tile(it)) }; return@render }
            val heatingCount = rs.count { it.heating }; val onCount = rs.count { !it.off && !it.missing }
            if (card.optBoolean("show_header", true)) {
                header.bind(M3.str(card, "icon") ?: "mdi:fire", heatCfg, if (heatingCount > 0) 24f else 14f, M3.str(card, "name") ?: M3.t(ctx, "heating_default_name"),
                    if (onCount == 0) M3.t(ctx, "heating_all_off") else M3.t(ctx, "heating_summary", "n" to heatingCount, "m" to rs.size))
                f.add(header)
            }
            if (rs.isEmpty()) { f.add(M3.text(ctx, 13f, 400, sec).apply { text = M3.t(ctx, "heating_empty"); setPadding(0, ctx.dpi(8), 0, ctx.dpi(8)) }); return@render }
            val cols = card.optInt("columns", 0).let { if (it > 0) it.coerceIn(1, 6) else 0 }
            val g = Grid(ctx, ctx.dpi(10), ctx.dpi(card.optInt("tile_size", 150)), cols)
            for (r in rs) g.addView(tile(r))
            f.add(g)
            M3.objs(card.optJSONArray("chips")).takeIf { it.isNotEmpty() }?.let { chips ->
                val row = FlowRow(ctx).apply { align = -1 }
                for (c in chips) row.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(M3.tint(C.TEXT, 8f), 16f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                    M3.str(c, "icon")?.let { addView(IconView(ctx, 16, false).apply { set(it, C.TEXT, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) }) }
                    addView(M3.text(ctx, 13f, 600).apply { text = M3.str(c, "name") ?: "" })
                    setOnClickListener { M3.run(p, c.optJSONObject("tap_action"), M3.str(c, "entity"), JSONObject().put("action", "more-info"), card = card) } }, ViewGroup.LayoutParams(-2, ctx.dpi(32)))
                f.add(row)
            }
        }
        val bound = HashSet<String>()
        fun bindAll() {
            for (id in ids()) if (bound.add(id)) p.bind(id) { render() }
            val hums = (if (single) listOfNotNull(M3.str(card, "humidity_entity")) else own.values.mapNotNull { M3.str(it, "humidity_entity") })
            for (h in hums) if (bound.add(h)) p.bind(h) { render() }
        }
        if (auto) {
            val tokens = HashMap<String, Int>()
            f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
            M3.templateList(p, "{{ states.climate | map(attribute='entity_id') | list | tojson }}") { a -> f.post {
                discovered = (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.sorted()
                for (id in discovered) if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it }
                bindAll(); render() } }
        }
        bindAll(); render()
        return f
    }
}
