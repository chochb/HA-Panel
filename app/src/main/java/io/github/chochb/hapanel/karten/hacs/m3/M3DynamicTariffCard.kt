package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import io.github.chochb.hapanel.M3DynamicPrices.Slot
import io.github.chochb.hapanel.M3DynamicPrices.Window

/**
 * m3-dynamic-tariff-card (m3-cards 2.20, src/m3-dynamic-tariff-card.ts, #170): stündliche Strompreise (Tibber, Nord Pool,
 * EPEX Spot, aWATTar) aus Sensor-Attributen oder einem Dienst. Kopf 44/16 + Preis jetzt 34/700 in der Farbe der Stufe,
 * Stufen-Zeile (Abzeichen 40 in Form je Stufe, R18), Umschalter Heute/Morgen/24 h (40, verbundene Knöpfe), Säulen 132
 * (Fenster günstigst + Spitze, Ø-Linie, Nulllinie, jetzt umrandet, vorbei 35 %), Legende, Chips 32.
 * Kompakt: row, tile (min 160, 12 Stunden-Streifen), pill; expand_on_tap öffnet die volle Karte, Tipp auf den Kopf faltet zurück.
 */
object M3DynamicTariffCard : CardType {
    override val types = setOf("custom:m3-dynamic-tariff-card")
    override val specs = mapOf("custom:m3-dynamic-tariff-card" to """{"keys": ["accent_color", "animation", "average_color", "card_background", "card_version", "cheap_below", "cheap_color", "cheapest_window", "corners", "decimals", "default_view", "detail_mode", "detail_options", "entity", "expand_on_tap", "expensive_above", "expensive_color", "glass_background", "icon", "layout", "level_percent", "levels", "name", "negative_color", "notify_advance", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "price_factor", "price_key", "radius", "secondary_text_color", "service", "service_data", "show_average", "show_legend", "show_peak", "start_key", "tap_action", "text_color", "today_attribute", "tomorrow_attribute", "unit"]}""")
    override fun defaultSize(card: JSONObject) = when (card.optString("layout")) { "tile", "pill" -> SectionGrid.LP(6, 0); else -> SectionGrid.LP(12, 0) }
    override fun minSize(card: JSONObject) = when (card.optString("layout")) { "tile" -> SectionGrid.LP(4, 0); "pill" -> SectionGrid.LP(3, 0); else -> SectionGrid.LP(6, 0) }

    private val SHAPE = mapOf("cheap" to "cookie", "average" to "squircle", "expensive" to "flower", "negative" to "scallop")
    private val ICON = mapOf("cheap" to "mdi:arrow-down", "average" to "mdi:minus", "expensive" to "mdi:arrow-up", "negative" to "mdi:arrow-collapse-down")
    private const val DASH = "–"
    private const val CHART_DP = 132

    /** Stufen-Abzeichen: Form je Stufe (Keks/Squircle/Blume/Muschel), voll, Pfeil darauf. */
    private class Badge(ctx: Context, val sizeDp: Int) : FrameLayout(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path()
        private val icon = IconView(ctx, Math.round(sizeDp * 0.5f), false).apply { gravity = Gravity.CENTER }
        private var shape = "squircle"
        init { setWillNotDraw(false); addView(icon, LayoutParams(-1, -1)) }
        fun set(level: String, fill: Int) {
            shape = SHAPE[level] ?: "squircle"; paint.color = fill
            val ink = if (M3.contrast(fill, 0xFF1C1C1C.toInt()) >= M3.contrast(fill, 0xFFFFFFFF.toInt())) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()
            icon.set(ICON[level] ?: "mdi:minus", ink, false); invalidate()
        }
        override fun onDraw(c: Canvas) {
            val s = width.toFloat()
            if (shape == "squircle") { val r = s * 0.32f; c.drawRoundRect(RectF(0f, 0f, s, s), r, r, paint) }
            else c.drawPath(M3Shapes.path(shape, s / 2, s / 2, M3Shapes.fitted(s, shape, 1f), 0f, path), paint)
        }
    }

    /** Säulen mit Fenstern, Ø- und Nulllinie; Tippen/Ziehen wählt eine Säule. */
    private class Chart(ctx: Context) : View(ctx) {
        var slots: List<Slot> = emptyList(); var levels: List<String> = emptyList(); var colors: Map<String, Int> = emptyMap()
        var lo = 0.0; var hi = 1.0; var avg: Double? = null; var avgLabel = ""
        var nowIdx = -1; var past: (Slot) -> Boolean = { false }; var sel: Int? = null
        var cheap: Window? = null; var peak: Window? = null; var cheapLabel = ""; var peakLabel = ""
        var nowTag = ""; var bandFill = 0; var bandInk = 0; var peakInk = 0; var surf = 0
        var onPick: (Int?) -> Unit = {}
        private var growT = -1f; private var growN = 0
        private val dp = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * dp; typeface = Theme.typeface(700) }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * dp; typeface = Theme.typeface(400) }
        private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp; pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * dp }
        private val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * dp / 1.4142f }
        private val top = 18 * dp
        private var dragging = false
        private var anim: ValueAnimator? = null

        fun growIn(motion: Boolean) {
            anim?.cancel(); growN = slots.size
            if (!motion || slots.isEmpty()) { growT = -1f; invalidate(); return }
            val total = 80 + slots.size * Math.min(18f, 360f / slots.size) + 520
            growT = 0f
            anim = ValueAnimator.ofFloat(0f, total).setDuration(total.toLong()).apply {
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { growT = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { growT = -1f; invalidate() } })
                start() }
        }
        /** Höhenanteil der Säule i beim Hereinwachsen (links nach rechts, 520 ms je Säule). */
        private fun growOf(i: Int): Float {
            if (growT < 0f) return 1f
            val step = Math.min(18f, 360f / Math.max(1, growN))
            val t = growT - (80 + i * step)
            if (t <= 0) return 0f
            val x = (t / 520f).coerceAtMost(1f)
            return EMPH.getInterpolation(x)
        }

        override fun onDraw(c: Canvas) {
            val n = slots.size; if (n == 0) return
            val w = width.toFloat(); val h = height.toFloat() - top
            val range = hi - lo
            fun y(v: Double) = top + h - ((v - lo) / range * h).toFloat()
            val base = y(0.0)
            val cw = w / n; val dense = n > 30
            // Fenster
            fun band(win: Window?, cheapBand: Boolean, label: String) { val wi = win ?: return
                val l = wi.index * cw; val r = (wi.index + wi.count) * cw; val rr = 12 * dp
                if (cheapBand) { p.style = Paint.Style.FILL; p.color = bandFill; c.drawRoundRect(RectF(l, 0f, r, top + h), rr, rr, p) }
                else { dash.color = peakInk; c.drawRoundRect(RectF(l + dash.strokeWidth / 2, dash.strokeWidth / 2, r - dash.strokeWidth / 2, top + h), rr, rr, dash) }
                txt.color = if (cheapBand) bandInk else peakInk
                val tw = txt.measureText(label); if (tw < r - l + 8 * dp) c.drawText(label, (l + r) / 2 - tw / 2, 2 * dp - txt.ascent(), txt) }
            band(cheap, true, cheapLabel); band(peak, false, peakLabel)
            // Nulllinie
            if (lo < 0) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * dp; p.color = M3.tint(C.TEXT, 40f, surf); c.drawLine(0f, base, w, base, p) }
            // Säulen
            for (i in 0 until n) { val s = slots[i]; val lv = levels.getOrElse(i) { "average" }
                val inset = cw * (if (dense) 0.08f else 0.12f)
                val g = growOf(i)
                val hh = Math.max(if (dense) 1.5f * h / 100 else 3f * h / 100, Math.abs((s.price / range * h).toFloat())) * g
                if (hh <= 0f) continue
                val rect = if (s.price < 0) RectF(i * cw + inset, base, (i + 1) * cw - inset, base + hh) else RectF(i * cw + inset, base - hh, (i + 1) * cw - inset, base)
                val col = colors[lv] ?: C.TEXT
                val a = if (sel != null && sel != i) 0.3f else if (past(s)) 0.35f else 1f
                val rad = if (dense) 2 * dp else rect.width() / 2
                p.style = Paint.Style.FILL
                p.color = if (lv == "average") M3.mix(surf, col, 0.72f) else if (lv == "expensive") M3.mix(surf, col, 0.45f) else col
                p.alpha = (255 * a).toInt()
                c.drawRoundRect(rect, rad, rad, p)
                if (lv == "expensive") { // Schraffur 135°: volle Streifen auf halbtransparentem Grund
                    c.save(); val clip = Path().apply { addRoundRect(rect, rad, rad, Path.Direction.CW) }; c.clipPath(clip)
                    stripe.color = col; stripe.alpha = (255 * a).toInt()
                    val step = 6 * dp / 1.4142f * 1.4142f
                    var x = rect.left - rect.height(); while (x < rect.right) { c.drawLine(x, rect.bottom, x + rect.height(), rect.top, stripe); x += step }
                    c.restore() }
                if ((i == nowIdx && sel == null) || i == sel) { ring.color = C.TEXT; val o = 2 * dp + ring.strokeWidth / 2
                    c.drawRoundRect(RectF(rect.left - o, rect.top - o, rect.right + o, rect.bottom + o), rad + o, rad + o, ring) }
                if (i == nowIdx && sel == null && nowTag.isNotEmpty() && g >= 1f) {
                    val tw = txt.measureText(nowTag); val ph = 16 * dp; val cx = (i + 0.5f) * cw
                    val by = (if (s.price < 0) base else rect.top) - 4 * dp - 2 * dp
                    val l = (cx - tw / 2 - 7 * dp).coerceIn(0f, w - tw - 14 * dp)
                    p.color = C.TEXT; p.alpha = 255; c.drawRoundRect(RectF(l, by - ph, l + tw + 14 * dp, by), 8 * dp, 8 * dp, p)
                    txt.color = surf; c.drawText(nowTag, l + 7 * dp, by - ph / 2 - (txt.ascent() + txt.descent()) / 2, txt) }
            }
            // Ø-Linie
            avg?.let { a -> val ay = y(a); dash.color = M3.tint(C.TEXT, 40f, surf); c.drawLine(0f, ay, w, ay, dash)
                val tw = small.measureText(avgLabel); p.style = Paint.Style.FILL; p.color = M3.mix(0, surf, 0.7f)
                c.drawRoundRect(RectF(w - tw - 8 * dp, ay - 2 * dp - 14 * dp, w, ay - 2 * dp), 6 * dp, 6 * dp, p)
                small.color = HaUi.alpha(C.TEXT, 0.7f); c.drawText(avgLabel, w - tw - 4 * dp, ay - 2 * dp - 14 * dp / 2 - (small.ascent() + small.descent()) / 2, small) }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val n = slots.size; if (n == 0 || width == 0) return false
            fun at() = (e.x / width * n).toInt().coerceIn(0, n - 1)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); dragging = true
                    val i = at(); val next = if (sel == i) null else i; sel = next; onPick(next); invalidate() }
                MotionEvent.ACTION_MOVE -> if (dragging) { val i = at(); if (i != sel) { sel = i; onPick(i); invalidate() } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; parent?.requestDisallowInterceptTouchEvent(false) }
            }
            return true
        }
    }

    private val EMPH = android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val entity = M3.str(card, "entity"); val service = M3.str(card, "service")
        if (entity == null && service == null) return null
        val f = M3Frame(p, card)
        val layout = card.optString("layout").takeIf { it in setOf("row", "tile", "pill") } ?: "full"
        val motion = card.opt("animation") != false && card.optString("animation") != "off" &&
            android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        val colors = mapOf("cheap" to (M3.color(card.opt("cheap_color")) ?: M3.DRY_AUTO), "average" to (M3.color(card.opt("average_color")) ?: M3.LIGHT),
            "expensive" to (M3.color(card.opt("expensive_color")) ?: M3.HEAT), "negative" to (M3.color(card.opt("negative_color")) ?: M3.COOL))
        val base = M3.color(card.opt("accent_color")) ?: M3.HOME
        val hours = card.optDouble("cheapest_window", 3.0).let { if (it.isNaN()) 3.0 else it }
        val twelve = M3.use12h(card, ctx)
        val clockF = java.text.SimpleDateFormat(if (twelve) "hh:mm a" else "HH:mm", I18n.locale)
        fun clock(t: Long) = clockF.format(java.util.Date(t))
        fun span(a: Long, b: Long) = "${clock(a)} – ${clock(b)}"
        var view = card.optString("default_view").takeIf { it in setOf("today", "tomorrow", "next_24h") } ?: "today"
        var sel: Int? = null
        var showFull = false
        var serviceSlots: List<Slot>? = null
        var lastAppear = ""

        fun slots(now: Long): List<Slot> {
            val st = entity?.let { p.state(it) }
            val a = M3DynamicPrices.fromAttributes(st?.attrs, now, M3.str(card, "today_attribute"), M3.str(card, "tomorrow_attribute"), M3.str(card, "price_key"), M3.str(card, "start_key"))
            val s = serviceSlots
            return if (!s.isNullOrEmpty()) (a + s).sortedBy { it.start } else a
        }
        fun rule(factor: Double) = if (card.optString("levels") == "fixed") M3DynamicPrices.Rule(true,
            cheapBelow = card.optDouble("cheap_below").takeIf { !it.isNaN() }?.div(factor), expensiveAbove = card.optDouble("expensive_above").takeIf { !it.isNaN() }?.div(factor))
            else M3DynamicPrices.Rule(false, percent = card.optDouble("level_percent").takeIf { !it.isNaN() })
        class Model(val slots: List<Slot>, val levels: List<String>, val avg: Double?, val now: Int, val cheapest: Window?, val peak: Window?, val lo: Double, val hi: Double)
        fun model(all: List<Slot>, v: String, factor: Double, now: Long): Model {
            val raw = M3DynamicPrices.view(all, v, now)
            val s = if (v != "next_24h" && M3DynamicPrices.isSubHourly(raw)) M3DynamicPrices.toHourly(raw) else raw
            val avg = M3DynamicPrices.average(s); val r = rule(factor)
            val from = if (v == "tomorrow") 0L else now
            val lo = Math.min(0.0, s.minOfOrNull { it.price } ?: 0.0); val hi = Math.max(0.0, s.maxOfOrNull { it.price } ?: 0.0)
            return Model(s, s.map { M3DynamicPrices.level(it.price, avg, r) }, avg, M3DynamicPrices.slotAt(s, now),
                M3DynamicPrices.bestWindow(s, hours, from, true), if (M3.bool(card, "show_peak", true)) M3DynamicPrices.bestWindow(s, hours, from, false) else null,
                lo, if (hi == lo) lo + 1 else hi)
        }
        fun act() { val a = card.optJSONObject("tap_action"); if (a != null) M3.run(p, a, entity, card = card) else entity?.let { M3DetailSheet.open(p, card, it) } }

        val chart = Chart(ctx)
        val tip = M3.text(ctx, 12f, 400, 0xFF313033.toInt(), 6).apply { background = M3.rounded(0xFFE6E1E5.toInt(), 14f, ctx)
            setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(10), ctx.dpi(8)); visibility = View.GONE; elevation = ctx.dpf(6f) }
        val chartBox = FrameLayout(ctx).apply { clipChildren = false
            addView(chart, FrameLayout.LayoutParams(-1, ctx.dpi(CHART_DP + 18)))
            addView(tip, FrameLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) }) }
        val axis = FrameLayout(ctx)
        val chartWrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false
            addView(chartBox); addView(axis, LinearLayout.LayoutParams(-1, ctx.dpi(18)).apply { topMargin = ctx.dpi(6) }) }
        val fullRadius = f.radii[0]; val pad0 = f.paddingTop
        var pillShape = false

        lateinit var render: () -> Unit
        render = render@{
            val now = System.currentTimeMillis()
            val all = slots(now)
            val st = entity?.let { p.state(it) }
            val (factor, unit) = M3DynamicPrices.displayUnit(st?.attrs?.optString("unit_of_measurement")?.takeIf { it.isNotEmpty() && it != "null" },
                card.optDouble("price_factor").takeIf { !it.isNaN() }, M3.str(card, "unit"), all)
            val dec = if (card.has("decimals")) card.optInt("decimals", 1) else M3DynamicPrices.defaultDecimals(all, factor)
            fun num(raw: Double?): String = if (raw == null || !raw.isFinite()) DASH else java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = dec; maximumFractionDigits = dec }.format(raw * factor)
            val today = model(all, "today", factor, now)
            val hasTomorrow = M3DynamicPrices.view(all, "tomorrow", now).isNotEmpty()
            val v = if (view == "tomorrow" && !hasTomorrow) "today" else view
            val m = if (v == "today") today else model(all, v, factor, now)
            val stateNum = st?.state?.toDoubleOrNull()
            val nowIdx = today.now
            val current = stateNum ?: if (nowIdx >= 0) today.slots[nowIdx].price else null
            val level = current?.let { M3DynamicPrices.level(it, today.avg, rule(factor)) }
            val levelColor = level?.let { colors[it] } ?: base
            val name = M3.str(card, "name") ?: M3.t(ctx, "dt_title")
            val runEnd = if (nowIdx >= 0) M3DynamicPrices.levelRunEnd(today.slots, today.levels, nowIdx) else null
            val nextFrom = if (nowIdx >= 0) today.slots[nowIdx].end else now
            val allNext = all.filter { it.start >= nextFrom }
            val nextPrice = allNext.firstOrNull()?.price
            val afterRun = runEnd?.let { re -> all.firstOrNull { it.start >= re }?.price }
            val diff = if (current != null && today.avg != null && today.avg != 0.0) Math.round((current - today.avg) / Math.abs(today.avg) * 100).toInt() else null
            fun signed(d: Int) = (if (d > 0) "+" else if (d < 0) "−" else "±") + Math.abs(d) + " %"
            val word = level?.let { M3.t(ctx, "dt_level_$it") } ?: DASH

            f.removeAllViews()
            val small = layout != "full" && !showFull
            val wantPill = small && layout == "pill"
            if (wantPill != pillShape) { pillShape = wantPill; f.setCorner(if (wantPill) ctx.dpf(999f) else fullRadius)
                if (!f.grouped) { if (wantPill) f.setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(18), ctx.dpi(6)) else f.setPadding(pad0, pad0, pad0, pad0) } }
            f.gravity = if (wantPill) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
            if (small) {
                val lvl = level ?: "average"
                val price = "${num(current)} $unit"
                val until = if (runEnd != null) M3.t(ctx, "dt_level_until").replace("{level}", word).replace("{t}", clock(runEnd)) else word
                val then = afterRun?.let { " · " + M3.t(ctx, "dt_then").replace("{p}", "${num(it)} $unit") } ?: ""
                val cfill = M3.fill(colors.getValue(lvl)); val ctint = M3.tint(colors.getValue(lvl), 22f)
                val filled = lvl == "cheap" || lvl == "negative"
                val chipBg = if (filled) cfill else ctint
                val chipFg = if (filled) (if (M3.contrast(cfill, 0xFF1C1C1C.toInt()) >= M3.contrast(cfill, 0xFFFFFFFF.toInt())) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()) else M3.ink(colors.getValue(lvl), ctint, 3.0)
                if (lvl == "expensive") f.bindSurface(M3.tint(colors.getValue("expensive"), 12f), null) else f.bindSurface(null, null)
                fun chip(sm: Boolean, withIcon: Boolean) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(chipBg, if (sm) 14f else 18f, ctx); setPadding(ctx.dpi(if (sm) 12 else 14), 0, ctx.dpi(if (sm) 12 else 14), 0)
                    if (withIcon) addView(IconView(ctx, 18, false).apply { set(ICON.getValue(lvl), chipFg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(4) })
                    addView(M3.text(ctx, if (sm) 13f else 14f, 700, chipFg).apply { text = word }) }
                val badge = Badge(ctx, if (layout == "pill") 34 else 44).apply { set(lvl, M3.fill(colors.getValue(lvl))) }
                val bsz = ctx.dpi(badge.sizeDp)
                val box = LinearLayout(ctx)
                when (layout) {
                    "row" -> { box.orientation = LinearLayout.HORIZONTAL; box.gravity = Gravity.CENTER_VERTICAL
                        box.addView(badge, LinearLayout.LayoutParams(bsz, bsz))
                        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 16f, 700).apply { text = "$price/kWh"; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                            addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = until + then; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14); marginEnd = ctx.dpi(14) })
                        val ch = chip(false, true); box.addView(ch, LinearLayout.LayoutParams(-2, ctx.dpi(36)))
                        // halbe Spalte: Text bleibt, Chip fällt weg
                        box.addOnLayoutChangeListener { vv, _, _, _, _, _, _, _, _ -> val hide = vv.width in 1 until ctx.dpi(240); if ((ch.visibility == View.GONE) != hide) vv.post { ch.visibility = if (hide) View.GONE else View.VISIBLE } }
                    }
                    "tile" -> { box.orientation = LinearLayout.VERTICAL; box.minimumHeight = ctx.dpi(160) - 2 * pad0
                        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                            addView(badge, LinearLayout.LayoutParams(bsz, bsz)); addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f))
                            addView(chip(true, false), LinearLayout.LayoutParams(-2, ctx.dpi(28))) })
                        box.addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
                        val hero = M3.ink(levelColor, M3.surface, 3.0)
                        box.addView(M3.text(ctx, 40f, 700, hero).apply { includeFontPadding = false
                            text = SpannableStringBuilder(num(current)).apply { val s0 = length; append(" $unit"); setSpan(AbsoluteSizeSpan(18, true), s0, length, 0) } })
                        box.addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = runEnd?.let { M3.t(ctx, "dt_until").replace("{t}", clock(it)) } ?: name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        val upcoming = all.filter { it.end > now }
                        val strip = (if (M3DynamicPrices.isSubHourly(upcoming)) M3DynamicPrices.toHourly(upcoming) else upcoming).take(12)
                        val avg = M3DynamicPrices.average(M3DynamicPrices.view(all, "today", now)); val r = rule(factor)
                        val mx = Math.max(0.0001, strip.maxOfOrNull { Math.abs(it.price) } ?: 0.0)
                        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
                            strip.forEachIndexed { i, s -> val l = M3DynamicPrices.level(s.price, avg, r); val c = colors.getValue(l)
                                val col = if (l == "average") M3.mix(M3.surface, c, 0.72f) else if (l == "expensive") M3.mix(M3.surface, c, 0.7f) else c
                                addView(View(ctx).apply { background = M3.rounded(col, 4f, ctx).apply { if (i == 0) setStroke(ctx.dpi(2), C.TEXT) } },
                                    LinearLayout.LayoutParams(0, Math.round(ctx.dpi(26) * Math.max(0.18, Math.abs(s.price) / mx)).toInt(), 1f).apply { if (i > 0) marginStart = ctx.dpi(3) }) } },
                            LinearLayout.LayoutParams(-1, ctx.dpi(26)).apply { topMargin = ctx.dpi(10) })
                    }
                    else -> { box.orientation = LinearLayout.HORIZONTAL; box.gravity = Gravity.CENTER_VERTICAL
                        box.addView(badge, LinearLayout.LayoutParams(bsz, bsz))
                        box.addView(M3.text(ctx, 15f, 700, M3.ink(levelColor, M3.surface, 3.0)).apply { text = price; maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                    }
                }
                box.setOnClickListener { if (M3.bool(card, "expand_on_tap", false)) f.morph { showFull = true; render() } else act() }
                f.addView(box, LinearLayout.LayoutParams(if (layout == "pill") -2 else -1, -2))
                lastAppear = ""
                return@render
            }
            f.bindSurface(null, null)
            // Kopf
            val header = M3Header(ctx, 44, 16f, 24)
            header.bind(M3.str(card, "icon") ?: "mdi:chart-timeline-variant-shimmer", base, 20f, name,
                M3.t(ctx, when (v) { "tomorrow" -> "dt_tomorrow"; "next_24h" -> "dt_next_24h"; else -> "dt_today" }) + (m.avg?.let { " · Ø ${num(it)} $unit/kWh" } ?: ""))
            header.name.textSize = 16f; header.sub.textSize = 13f; header.sub.alpha = 0.7f
            header.right.addView(M3.text(ctx, 34f, 700, M3.ink(levelColor, M3.surface, 3.0)).apply { includeFontPadding = false
                text = SpannableStringBuilder(num(current)).apply { val s0 = length; append(unit); setSpan(AbsoluteSizeSpan(16, true), s0, length, 0) } })
            header.setOnClickListener { if (showFull) f.morph { showFull = false; render() } else act() }
            f.add(header)
            // Stufe jetzt
            if (level != null) {
                val abg = M3.tint(levelColor, 14f)
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(abg, 18f, ctx)
                    setPadding(ctx.dpi(10), ctx.dpi(10), ctx.dpi(12), ctx.dpi(10))
                    addView(Badge(ctx, 40).apply { set(level, M3.fill(levelColor)) }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 15f, 700, C.TEXT, 2).apply {
                            text = M3.t(ctx, "dt_now_$level") + (runEnd?.let { " · " + M3.t(ctx, "dt_until").replace("{t}", clock(it)) } ?: "") })
                        if (nextPrice != null) addView(M3.text(ctx, 13f, 400, C.TEXT, 2).apply { alpha = 0.7f
                            text = M3.t(ctx, "dt_next").replace("{p}", "${num(nextPrice)} $unit") +
                                (if (afterRun != null && runEnd != null && runEnd > (allNext.firstOrNull()?.end ?: 0L)) " · " + M3.t(ctx, "dt_then").replace("{p}", "${num(afterRun)} $unit") else "") }) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    if (diff != null) { val pb = M3.tint(levelColor, 26f)
                        addView(M3.text(ctx, 14f, 700, M3.ink(levelColor, pb, 3.0)).apply { gravity = Gravity.CENTER; text = signed(diff); background = M3.rounded(pb, 15f, ctx)
                            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0) }, LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginStart = ctx.dpi(8) }) }
                    setOnClickListener { act() } })
            }
            // Umschalter (verbundene Knöpfe)
            val iconBg = M3.tint(base, 20f)
            f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                val vs = listOf("today", "tomorrow", "next_24h")
                vs.forEachIndexed { i, key ->
                    val on = key == v; val disabled = key == "tomorrow" && !hasTomorrow
                    val r8 = ctx.dpf(8f); val r20 = ctx.dpf(20f)
                    val (l, r) = if (on) r20 to r20 else (if (i == 0) r20 else r8) to (if (i == vs.size - 1) r20 else r8)
                    val bg = android.graphics.drawable.GradientDrawable().apply { setColor(if (on) iconBg else M3.tint(C.TEXT, 7f)); cornerRadii = floatArrayOf(l, l, r, r, r, r, l, l) }
                    val fg = if (on) M3.ink(base, iconBg) else C.TEXT
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = bg; setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
                        if (disabled) alpha = 0.55f
                        if (on) addView(IconView(ctx, 18, false).apply { set("mdi:check", fg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) })
                        addView(M3.text(ctx, 14f, 600, fg).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                            text = M3.t(ctx, when (key) { "tomorrow" -> "dt_tomorrow"; "next_24h" -> "dt_next_24h_short"; else -> "dt_today" }) })
                        if (disabled) addView(M3.text(ctx, 11f, 400, fg).apply { text = M3.t(ctx, "dt_from_13"); maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                        if (!disabled) setOnClickListener { if (view != key) { view = key; sel = null; render() } }
                    }, LinearLayout.LayoutParams(0, ctx.dpi(40), 1f).apply { if (i > 0) marginStart = ctx.dpi(2) })
                } })
            if (m.slots.isEmpty()) {
                f.add(M3.text(ctx, 14f, 400).apply { alpha = 0.7f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(24), 0, ctx.dpi(24)); text = M3.t(ctx, "dt_no_data") })
                return@render
            }
            // Säulen
            val n = m.slots.size
            if (sel != null && sel!! >= n) sel = null
            chart.slots = m.slots; chart.levels = m.levels; chart.colors = colors; chart.surf = M3.surface
            chart.lo = m.lo; chart.hi = m.hi; chart.nowIdx = if (v != "tomorrow") m.now else -1
            chart.past = { s -> v != "tomorrow" && s.end <= now }
            chart.avg = if (M3.bool(card, "show_average", true)) m.avg else null; chart.avgLabel = "Ø ${num(m.avg)}"
            chart.cheap = if (hours > 0) m.cheapest else null; chart.cheapLabel = "${M3.fmt(hours)} h"
            chart.peak = m.peak; chart.peakLabel = M3.t(ctx, "dt_peak"); chart.nowTag = M3.t(ctx, "dt_now_tag")
            chart.bandFill = M3.tint(colors.getValue("cheap"), 14f); chart.bandInk = M3.ink(colors.getValue("cheap"), M3.surface, 3.0)
            chart.peakInk = M3.ink(colors.getValue("expensive"), M3.surface, 3.0)
            chart.sel = sel
            fun showTip(i: Int?) {
                sel = i
                if (i == null) { tip.visibility = View.GONE; return }
                val s = m.slots[i]; val lv = m.levels[i]
                val d = m.avg?.takeIf { it != 0.0 }?.let { Math.round((s.price - it) / Math.abs(it) * 100).toInt() }
                val ext = when (s.price) { m.slots.maxOf { it.price } -> "dt_tip_dearest"; m.slots.minOf { it.price } -> "dt_tip_cheapest"; else -> null }
                tip.text = SpannableStringBuilder().apply {
                    append(span(s.start, s.end)); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0); append("\n")
                    val p0 = length; append("${num(s.price)} $unit/kWh"); setSpan(AbsoluteSizeSpan(18, true), p0, length, 0); setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), p0, length, 0)
                    append("\n"); val c0 = length; append("● "); setSpan(android.text.style.ForegroundColorSpan(colors.getValue(lv)), c0, length, 0)
                    append(M3.t(ctx, "dt_level_$lv")); d?.let { append(" · ${signed(it)} ${M3.t(ctx, "dt_vs_avg")}") }
                    ext?.let { append("\n\u2605 ${M3.t(ctx, it)}") } }
                tip.visibility = View.VISIBLE
                tip.post { val w = chartBox.width; val left = (i + 0.5f) / n
                    val x = if (left > 0.5f) ((i + 1f) / n * w - tip.width) else (i.toFloat() / n * w)
                    tip.translationX = x.coerceIn(0f, Math.max(0f, (w - tip.width).toFloat())) }
            }
            chart.onPick = { showTip(it) }
            showTip(sel)
            axis.removeAllViews()
            var lastHour = -1
            val dayF = M3.D("EEE")
            m.slots.forEachIndexed { i, s ->
                val c = java.util.Calendar.getInstance().apply { timeInMillis = s.start }
                val h = c.get(java.util.Calendar.HOUR_OF_DAY)
                if (c.get(java.util.Calendar.MINUTE) != 0 || h == lastHour) return@forEachIndexed
                lastHour = h
                val edge = i == 0 || i == n - 1
                val every = if (v == "next_24h") h % 5 == 0 || h == 0 else h % 6 == 0
                if (!every && !(v != "next_24h" && h == 23)) return@forEachIndexed
                if (v == "next_24h" && edge && h % 5 != 0 && h != 0) return@forEachIndexed
                val midnight = v == "next_24h" && h == 0
                val lbl = M3.text(ctx, 12f, if (midnight) 700 else 400).apply { if (!midnight) alpha = 0.7f
                    text = if (midnight) "${dayF.format(java.util.Date(s.start))} ${"%02d".format(h)}" else "%02d".format(h) }
                axis.addView(lbl, FrameLayout.LayoutParams(-2, -2))
                lbl.post { lbl.translationX = ((i + 0.5f) / n * axis.width - lbl.width / 2f).coerceIn(0f, Math.max(0f, axis.width - lbl.width.toFloat())) }
            }
            (chartWrap.parent as? android.view.ViewGroup)?.removeView(chartWrap)
            f.add(chartWrap)
            val appear = "$v|$showFull"
            if (appear != lastAppear) { lastAppear = appear; chart.growIn(motion) } else chart.invalidate()
            // Legende
            if (M3.bool(card, "show_legend", true)) {
                val used = listOf("cheap", "average", "expensive", "negative").filter { it != "negative" || "negative" in m.levels }
                f.add(M3Flow(ctx, ctx.dpi(16), ctx.dpi(6)).apply { used.forEach { l -> val c = colors.getValue(l)
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(View(ctx).apply { background = M3.rounded(if (l == "average") M3.mix(M3.surface, c, 0.72f) else if (l == "expensive") M3.mix(M3.surface, c, 0.6f) else c, 3f, ctx) },
                            LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(10)).apply { marginEnd = ctx.dpi(6) })
                        addView(IconView(ctx, 14, false).apply { set(ICON.getValue(l), HaUi.alpha(C.TEXT, 0.7f), false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(4) })
                        addView(M3.text(ctx, 12f, 400).apply { alpha = 0.7f; text = M3.t(ctx, "dt_level_$l") }) }) } })
            }
            // Chips
            val chips = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8))
            fun chipV(icon: String, lvl: String, bold: String, rest: String) { val c = colors.getValue(lvl); val bg = M3.tint(c, 16f); val fg = M3.ink(c, bg, 3.0)
                chips.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(bg, 16f, ctx)
                    minimumHeight = ctx.dpi(32); setPadding(ctx.dpi(12), ctx.dpi(4), ctx.dpi(12), ctx.dpi(4))
                    addView(IconView(ctx, 18, false).apply { set(icon, fg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) })
                    addView(M3.text(ctx, 13f, 400, fg, 2).apply { text = SpannableStringBuilder(bold).apply { setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0); append(" $rest") } }) }) }
            val cw = m.cheapest
            if (hours > 0 && cw != null) {
                val tomorrowWin = v == "next_24h" && java.util.Calendar.getInstance().apply { timeInMillis = cw.start }.get(java.util.Calendar.DAY_OF_YEAR) != java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
                chipV("mdi:piggy-bank-outline", "cheap", M3.t(ctx, "dt_cheapest").replace("{n}", M3.fmt(hours)),
                    (if (tomorrowWin) M3.t(ctx, "dt_tomorrow_short") + " " else "") + (if (cw.start <= now) M3.t(ctx, "dt_now_word") else clock(cw.start)) + " – " + clock(cw.end) + " · Ø " + num(cw.average))
            }
            m.peak?.let { pk -> chipV("mdi:flash-alert-outline", "expensive", M3.t(ctx, "dt_peak"), span(pk.start, pk.end)) }
            if (chips.childCount > 0) f.add(chips)
        }

        // Dienst: beim Laden und alle 30 min
        var fetching = false
        fun fetchService() {
            val svc = service ?: return
            val (dom, name) = svc.split(".", limit = 2).let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
            if (dom.isEmpty() || name.isEmpty() || fetching) return
            val c = p.client?.takeIf { it.ready } ?: run { f.postDelayed({ fetchService() }, 2000); return }
            fetching = true
            c.request(JSONObject().put("type", "call_service").put("domain", dom).put("service", name)
                .put("service_data", card.optJSONObject("service_data") ?: JSONObject()).put("return_response", true)) { ok, msg ->
                f.post { fetching = false
                    serviceSlots = if (ok) M3DynamicPrices.fromResponse(msg.optJSONObject("result")?.opt("response"), System.currentTimeMillis(), M3.str(card, "price_key"), M3.str(card, "start_key"))
                        else serviceSlots ?: emptyList()
                    render() } }
        }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; if (sel == null) render(); f.postDelayed(this, 60_000) } }
        val refresh = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; fetchService(); f.postDelayed(this, 30 * 60_000L) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000); if (service != null) { f.removeCallbacks(refresh); f.postDelayed(refresh, 30 * 60_000L) } }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick); f.removeCallbacks(refresh) } })
        entity?.let { p.bind(it) { render() } }
        render(); fetchService()
        return f
    }
}
