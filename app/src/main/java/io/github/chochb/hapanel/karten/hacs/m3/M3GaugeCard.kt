package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * m3-gauge-card (src/m3-gauge-card.ts). Default: semicircle (box 240x140, stroke 18, gap 7°) splitting two
 * quantities (energy grid import/export today, or two entities), net value 26/700 in the middle, legend below.
 * style needle: 270° dial (300x250, r112, stroke 18) with coloured segments, ticks, needle and range pill.
 */
object M3GaugeCard : CardType {
    override val types = setOf("custom:m3-gauge-card")
    override val specs = mapOf("custom:m3-gauge-card" to """{"keys": ["animation", "card_background", "card_version", "corners", "detail_mode", "entity", "glass_background", "icon", "label_a", "label_b", "label_negative", "label_positive", "max", "min", "name", "radius", "secondary", "secondary_text_color", "segment_a_color", "segment_a_opacity", "segment_b_color", "segments", "show_needle", "show_ticks", "show_unit", "show_value", "source", "style", "subtitle", "text_color", "tick_count", "track_color", "unit", "value_a_entity", "value_b_entity"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private fun nf(v: Double, maxFrac: Int = 1) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = maxFrac }.format(v)

    override fun create(card: JSONObject, p: Panel): View? = if (card.optString("style") == "needle") needle(card, p) else split(card, p)

    private fun split(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val f = M3Frame(p, card)
        val colA = M3.color(card.opt("segment_a_color")) ?: M3.GRID
        val colB = M3.color(card.opt("segment_b_color")) ?: M3.OK
        val track = M3.color(card.opt("track_color")) ?: M3.tint(C.TEXT, 12f)
        val header = M3Header(ctx)
        header.bind(M3.str(card, "icon") ?: "mdi:transmission-tower", colA, 18f, M3.str(card, "name") ?: "Netzbilanz", M3.str(card, "subtitle") ?: M3.t(ctx, "gauge_subtitle_today"))
        f.add(header)
        val arc = SplitArc(ctx)
        val value = M3.text(ctx, 26f, 700).apply { gravity = Gravity.CENTER; includeFontPadding = false }
        val label = M3.text(ctx, 12f, 400).apply { alpha = 0.6f; gravity = Gravity.CENTER }
        val center = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(value); addView(label) }
        val wrap = FrameLayout(ctx).apply {
            addView(arc, FrameLayout.LayoutParams(-1, -2))
            addView(center, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ctx.dpi(6) })
        }
        val wrapBox = FrameLayout(ctx).apply { addView(wrap, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL)) }
        wrapBox.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l != or_ - ol) wrapBox.post { (wrap.layoutParams as FrameLayout.LayoutParams).width = min(((r - l) * 0.6f).roundToInt(), ctx.dpi(260)); wrap.requestLayout() } }
        f.add(wrapBox)
        fun chip(col: Int) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(View(ctx).apply { background = M3.rounded(col, 4f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
            addView(M3.text(ctx, 12f, 400), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
        val chipA = chip(colA); val chipB = chip(colB)
        val legend = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(chipA); addView(chipB, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(16) }) }
        f.add(legend)

        val source = card.optString("source", "energy")
        var eA = 0.0; var eB = 0.0; var noDash = false
        fun render() {
            var a: Double; var b: Double; var unit = "kWh"
            if (source == "entities") {
                val sa = M3.str(card, "value_a_entity")?.let { p.state(it) }; val sb = M3.str(card, "value_b_entity")?.let { p.state(it) }
                a = sa?.state?.toDoubleOrNull() ?: 0.0; b = sb?.state?.toDoubleOrNull() ?: 0.0
                unit = M3.unit(sa).ifEmpty { M3.unit(sb) }.ifEmpty { "kWh" }
            } else { a = eA; b = eB }
            val total = a + b; val net = a - b
            arc.set(a, b, colA, colB, track)
            if (total <= 0) {
                value.visibility = View.GONE
                label.text = M3.t(ctx, if (source == "energy" && noDash) "gauge_no_energy_dashboard" else "gauge_no_data"); label.textSize = 13f
            } else {
                value.visibility = View.VISIBLE
                value.text = android.text.SpannableString("${nf(abs(net), 2)} $unit").apply {
                    val s = length - unit.length; setSpan(android.text.style.RelativeSizeSpan(14f / 26f), s, length, 0)
                    setSpan(android.text.style.ForegroundColorSpan(M3.mix(M3.surface, C.TEXT, 0.7f)), s, length, 0) }
                label.textSize = 12f
                label.text = if (net >= 0) M3.str(card, "label_positive") ?: M3.t(ctx, "gauge_net_grid") else M3.str(card, "label_negative") ?: M3.t(ctx, "gauge_net_feed_in")
            }
            legend.visibility = if (total > 0) View.VISIBLE else View.GONE
            if (total > 0) {
                (chipA.getChildAt(1) as android.widget.TextView).text = "${M3.str(card, "label_a") ?: M3.t(ctx, "gauge_label_a")} ${(a / total * 100).roundToInt()}%"
                (chipB.getChildAt(1) as android.widget.TextView).text = "${M3.str(card, "label_b") ?: M3.t(ctx, "gauge_label_b")} ${(b / total * 100).roundToInt()}%"
            }
        }
        if (source == "entities") {
            for (k in listOf("value_a_entity", "value_b_entity")) M3.str(card, k)?.let { p.bind(it) { render() } }
        } else {
            fun load() = EnergyData.load(p) { s ->
                if (s == null) { noDash = true } else { eA = s.total["from_grid"] ?: 0.0; eB = s.total["to_grid"] ?: 0.0; noDash = s.total.isEmpty() && s.timestamps.isEmpty() }
                render()
            }
            val tick = object : Runnable { override fun run() { load(); f.postDelayed(this, 5 * 60_000L) } }
            f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); tick.run() }
                override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) }
            })
        }
        render()
        return f
    }

    @SuppressLint("ViewConstructor")
    private class SplitArc(ctx: Context) : View(ctx) {
        private var a = 0.0; private var b = 0.0; private var ca = 0; private var cb = 0; private var tr = 0
        private var shown = 0f
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val oval = RectF()
        fun set(a: Double, b: Double, ca: Int, cb: Int, tr: Int) { this.a = a; this.b = b; this.ca = ca; this.cb = cb; this.tr = tr; invalidate() }
        override fun onMeasure(w: Int, h: Int) { val ww = MeasureSpec.getSize(w); setMeasuredDimension(ww, (ww * 140f / 240f).roundToInt()) }
        override fun onDraw(c: Canvas) {
            val s = width / 240f
            val r = (240f - 18f) / 2 * s; val cx = 120f * s; val cy = (140f - 9f - 4f) * s
            pnt.strokeWidth = 18f * s
            oval.set(cx - r, cy - r, cx + r, cy + r)
            val total = a + b
            // t (0..180) from the left end, clockwise over the top
            fun seg(t0: Float, t1: Float, col: Int) { if (t1 <= t0) return; pnt.color = col; c.drawArc(oval, 180f + t0, t1 - t0, false, pnt) }
            when {
                total <= 0 -> seg(0f, 180f, tr)
                a <= 0 || b <= 0 -> seg(0f, 180f, if (a > 0) ca else cb)
                else -> {
                    val target = (a / total).toFloat()
                    shown += (target - shown) * 0.12f
                    if (abs(target - shown) < 0.001f) shown = target else postInvalidateOnAnimation()
                    seg(0f, max(0f, shown * 180f - 3.5f), ca); seg(min(180f, shown * 180f + 3.5f), 180f, cb)
                }
            }
        }
    }

    private class Seg(val from: Double, val to: Double, val color: Int, val label: String?)

    private fun needle(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val f = M3Frame(p, card)
        val id = M3.str(card, "entity")
        val header = M3Header(ctx)
        val pill = M3.text(ctx, 14f, 700).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0) }
        header.right.addView(pill, LinearLayout.LayoutParams(-2, ctx.dpi(32)))
        f.add(header)
        val dial = Dial(ctx)
        val value = M3.text(ctx, 34f, 700).apply { gravity = Gravity.CENTER; includeFontPadding = false; fontFeatureSettings = "tnum" }
        val secondary = M3.text(ctx, 13f, 400).apply { gravity = Gravity.CENTER }
        val readout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(value); addView(secondary, M3.lp(-2, -2).apply { topMargin = ctx.dpi(2) }) }
        val box = FrameLayout(ctx).apply {
            addView(dial, FrameLayout.LayoutParams(-1, -2))
            addView(readout, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        val outer = FrameLayout(ctx).apply { addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL)) }
        outer.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l != or_ - ol) outer.post {
                val w = min(r - l, ctx.dpi(340)); (box.layoutParams as FrameLayout.LayoutParams).width = w; box.requestLayout()
                val wDp = w / ctx.resources.displayMetrics.density
                value.textSize = (wDp * 0.11f).coerceIn(18f, 34f); secondary.textSize = (wDp * 0.044f).coerceIn(11f, 13f)
            } }
        f.add(outer)
        val mn = card.optDouble("min", 0.0); val mx = card.optDouble("max", 100.0)
        val segsCfg = M3.objs(card.optJSONArray("segments")).filter { it.has("from") }.sortedBy { it.optDouble("from") }
        val segs = if (segsCfg.isEmpty()) listOf(Seg(mn, mx, C.PRIMARY, null)) else segsCfg.mapIndexedNotNull { i, s ->
            val from = if (i == 0) mn else max(mn, s.optDouble("from")); val to = if (i + 1 < segsCfg.size) min(mx, segsCfg[i + 1].optDouble("from")) else mx
            if (to <= from) null else Seg(from, to, M3.color(s.opt("color")) ?: C.PRIMARY, M3.str(s, "label"))
        }
        fun frac(v: Double) = if (mx > mn) ((v - mn) / (mx - mn)).coerceIn(0.0, 1.0).toFloat() else 0f
        fun render() {
            val st = id?.let { p.state(it) }
            val raw = st?.state?.toDoubleOrNull()
            val avail = raw != null && raw.isFinite()
            val cur = if (avail) segs.firstOrNull { raw!! < it.to } ?: segs.last() else null
            val head = cur?.color ?: M3.mix(M3.surface, C.TEXT, 0.6f)
            val unit = M3.str(card, "unit") ?: M3.unit(st)
            header.bind(M3.str(card, "icon") ?: st?.attrs?.optString("icon")?.takeIf { it.startsWith("mdi:") } ?: "mdi:gauge", head, 18f,
                M3.str(card, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id ?: "", M3.str(card, "subtitle") ?: "")
            val pb = if (cur?.label != null) M3.tint(head, 20f) else M3.mix(M3.surface, C.TEXT, 0.08f)
            pill.background = M3.rounded(pb, 16f, ctx)
            pill.text = cur?.label ?: if (!avail) "–" else ""
            pill.setTextColor(if (cur?.label != null) M3.ink(head, pb, 4.5) else C.TEXT)
            pill.visibility = if (cur?.label != null || !avail) View.VISIBLE else View.GONE
            val ticks = if (card.optBoolean("show_ticks", true)) { val n = max(2, card.optInt("tick_count", 5)); (0 until n).map { mn + (mx - mn) * it / (n - 1) } } else emptyList()
            dial.set(segs.map { Triple(frac(it.from), frac(it.to), it.color) }, if (avail) frac(raw!!) else null, ticks.map { frac(it) to compact(it) }, card.optBoolean("show_needle", true))
            val vt = if (avail) nf(raw!!, if (abs(raw) >= 100) 0 else 1) else "–"
            value.visibility = if (card.optBoolean("show_value", true)) View.VISIBLE else View.GONE
            value.text = if (card.optBoolean("show_unit", true) && unit.isNotEmpty() && avail) android.text.SpannableString("$vt $unit").apply {
                setSpan(android.text.style.RelativeSizeSpan(0.47f), vt.length, length, 0) } else vt
            val sec = card.opt("secondary")
            secondary.text = when (sec) {
                is String -> sec
                is JSONObject -> M3.str(sec, "entity")?.let { sid -> val s2 = p.state(sid); val v2 = s2?.state?.toDoubleOrNull()
                    "${M3.str(sec, "name") ?: s2?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: sid} ${if (v2 != null) nf(v2, if (abs(v2) >= 100) 0 else 1) else "–"}${M3.unit(s2).let { if (it.isNotEmpty()) " $it" else "" }}" }
                else -> null
            } ?: ""
            secondary.visibility = if (secondary.text.isNotEmpty()) View.VISIBLE else View.GONE
        }
        id?.let { p.bind(it) { render() } }
        (card.optJSONObject("secondary"))?.let { s -> M3.str(s, "entity")?.let { p.bind(it) { render() } } }
        render()
        return f
    }

    private fun compact(v: Double): String = when {
        abs(v) >= 1_000_000 -> nf(v / 1_000_000) + "M"
        abs(v) >= 1000 -> nf(v / 1000) + "k"
        else -> nf(v)
    }

    /** 270° dial, viewBox 300x250, centre (150,132), r 112, stroke 18; spring-moved needle. */
    @SuppressLint("ViewConstructor")
    private class Dial(ctx: Context) : View(ctx) {
        private var segs: List<Triple<Float, Float, Int>> = emptyList()
        private var target: Float? = null; private var pos = 0f; private var vel = 0f; private var init = false
        private var ticks: List<Pair<Float, String>> = emptyList(); private var showNeedle = true
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Theme.typeface(500) }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val oval = RectF()
        fun set(s: List<Triple<Float, Float, Int>>, t: Float?, tk: List<Pair<Float, String>>, needle: Boolean) {
            segs = s; ticks = tk; showNeedle = needle
            if (t != null) { if (!init) { pos = t; init = true }; target = t } else target = null
            invalidate()
        }
        override fun onMeasure(w: Int, h: Int) { val ww = MeasureSpec.getSize(w); setMeasuredDimension(ww, (ww * 250f / 300f).roundToInt()) }
        private fun ang(fr: Float) = -135f + 270f * fr
        override fun onDraw(c: Canvas) {
            val s = width / 300f
            val cx = 150f * s; val cy = 132f * s; val r = 112f * s
            pnt.strokeWidth = 18f * s
            oval.set(cx - r, cy - r, cx + r, cy + r)
            val capDeg = Math.toDegrees((9.0 / 112.0)).toFloat()
            val fillDeg = ang(if (target != null) pos else 0f)
            for ((i, sg) in segs.withIndex()) {
                val a0 = ang(sg.first); val a1 = ang(sg.second)
                val inset = 1f + capDeg
                val from = if (i == 0) a0 + capDeg else a0 + inset
                val to = if (i == segs.size - 1) a1 - capDeg else a1 - inset
                if (to - from < 0.5f) continue
                // our degrees: 0 = up, clockwise; Android: 0 = right, clockwise → -90
                pnt.color = sg.third; pnt.alpha = (255 * 0.28f).toInt()
                c.drawArc(oval, from - 90f, to - from, false, pnt)
                if (target != null && fillDeg > from) { pnt.alpha = 255; c.drawArc(oval, from - 90f, min(to, fillDeg) - from, false, pnt) }
            }
            txt.textSize = 15f * s; txt.color = C.TEXT; txt.alpha = (255 * 0.8f).toInt()
            val tr = (112f - 18f - 22f) * s
            for ((fr, label) in ticks) {
                val rad = Math.toRadians(ang(fr).toDouble())
                val x = cx + tr * sin(rad).toFloat(); val y = cy - tr * cos(rad).toFloat()
                c.drawText(label, x, y - (txt.descent() + txt.ascent()) / 2, txt)
            }
            if (showNeedle && target != null) {
                val rad = Math.toRadians(ang(pos).toDouble())
                val tipR = (112f - 9f - 10f) * s
                pnt.color = C.TEXT; pnt.alpha = 255; pnt.strokeWidth = 5f * s
                c.drawLine(cx - 16f * s * sin(rad).toFloat(), cy + 16f * s * cos(rad).toFloat(), cx + tipR * sin(rad).toFloat(), cy - tipR * cos(rad).toFloat(), pnt)
                fill.color = C.TEXT; c.drawCircle(cx, cy, 13f * s, fill)
                fill.color = M3.surface; c.drawCircle(cx, cy, 6f * s, fill)
            }
            val t = target
            if (t != null && (abs(t - pos) > 0.0005f || abs(vel) > 0.0005f)) {
                val acc = (t - pos) * 0.012f; vel = (vel + acc) * 0.82f; pos += vel
                postInvalidateOnAnimation()
            } else if (t != null) { pos = t; vel = 0f }
        }
    }
}
