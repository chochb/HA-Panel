package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * m3-status-card (src/m3-status-card.ts): Werte groß mit Bedeutung. Regel-Liste (value/regex/above/below, Presets
 * yes_no/on_off/ok_problem/open_closed/traffic). Layout hero (ein Wert 40/34/26, Karte 12 % getönt, Kopf 34/12 oder
 * Abzeichen 52/19), grid (Kacheln min 96, Abstand 7, 16/10, Symbol 24/9, Wert 18, Name 9), row (48/16, Symbol 30/11).
 * Trend gegen Wert vor trend_hours (History), Chip 24/9.
 */
object M3StatusCard : CardType {
    override val types = setOf("custom:m3-status-card")
    override val specs = mapOf("custom:m3-status-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "attribute", "card_background", "card_version", "color", "columns", "corners", "decimals", "detail_mode", "detail_options", "entity", "glass_background", "hero_style", "icon", "items", "layout", "name", "prefix", "preset", "radius", "secondary", "secondary_text_color", "states", "suffix", "tap_action", "text_color", "title", "trend", "trend_hours", "trend_inverted", "unavailable_style", "unit", "value_size"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 0)

    private const val GOOD = 0xFF81C784.toInt()
    private const val BAD = 0xFFE57368.toInt()
    private const val WARN = 0xFFF0C46E.toInt()

    private fun r(value: String? = null, label: String? = null, icon: String? = null, color: Int? = null, below: Double? = null) =
        JSONObject().apply { value?.let { put("value", it) }; label?.let { put("label", it) }; icon?.let { put("icon", it) }
            color?.let { put("color", String.format("#%06X", it and 0xFFFFFF)) }; below?.let { put("below", it) } }

    private val PRESETS = mapOf(
        "yes_no" to listOf(r("on", "@status_yes", "mdi:check", GOOD), r("true", "@status_yes", "mdi:check", GOOD), r("off", "@status_no", "mdi:close", BAD), r("false", "@status_no", "mdi:close", BAD)),
        "on_off" to listOf(r("on", "@status_on", "mdi:power", GOOD), r("off", "@status_off", "mdi:power-off", 0xFF888780.toInt())),
        "ok_problem" to listOf(r("off", "@status_ok", "mdi:check-circle", GOOD), r("ok", "@status_ok", "mdi:check-circle", GOOD),
            r("on", "@status_problem", "mdi:alert-circle", BAD), r("problem", "@status_problem", "mdi:alert-circle", BAD)),
        "open_closed" to listOf(r("on", "@status_open", "mdi:door-open", WARN), r("open", "@status_open", "mdi:door-open", WARN),
            r("off", "@status_closed", "mdi:door-closed", GOOD), r("closed", "@status_closed", "mdi:door-closed", GOOD)),
        "traffic" to listOf(r(color = BAD, below = 33.0), r(color = WARN, below = 66.0), r(color = GOOD)),
    )
    private val UNAV = setOf("unavailable", "unknown", "none", "")

    fun numeric(raw: String): Double? = raw.trim().takeIf { Regex("^-?[\\d.,]+$").matches(it) }?.replace(",", ".")?.toDoubleOrNull()

    /** matchesStateRule (shared/state-rules.ts). */
    fun matches(rule: JSONObject, raw: String, n: Double?): Boolean = when {
        rule.has("value") -> raw.equals(rule.opt("value").toString(), true)
        rule.has("regex") -> try { Regex(rule.optString("regex")).containsMatchIn(raw) } catch (_: Exception) { false }
        rule.has("above") -> n != null && n > rule.optDouble("above")
        rule.has("below") -> n != null && n < rule.optDouble("below")
        else -> true
    }

    private class Item(val id: String?, val name: String, val icon: String, val color: Int, val value: String, val unit: String,
                       val secondary: String?, val available: Boolean, val numeric: Double?, val tap: JSONObject?, val cfg: JSONObject)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val items = M3.objs(card.optJSONArray("items"))
        val layout = card.optString("layout", "auto").let { if (it == "auto" || it.isEmpty()) (if (items.size <= 1) "hero" else "grid") else it }
        val accentDef = M3.color(card.opt("accent_color")) ?: C.PRIMARY
        val accPct = card.optDouble("accent_opacity", Double.NaN).toFloat()
        val optimistic = HashMap<String, String>()
        val trends = HashMap<String, Double>()
        fun label(s: String) = if (s.startsWith("@")) M3.t(ctx, s.substring(1)) else s

        fun resolve(it: JSONObject, i: Int): Item {
            val id = M3.str(it, "entity")
            val st = id?.let { p.state(it) }
            val rawAny: Any? = optimistic[id ?: ""] ?: if (M3.str(it, "attribute") != null) st?.attrs?.opt(it.optString("attribute")) else st?.state
            val raw = if (rawAny == null || rawAny == JSONObject.NULL) "" else rawAny.toString()
            val available = st != null && raw.lowercase() !in UNAV
            val name = M3.str(it, "name") ?: st?.let { s -> Ha.cardName(JSONObject(), "name", s, id) } ?: id ?: M3.t(ctx, "status_default_name")
            val tap = it.optJSONObject("tap_action") ?: card.optJSONObject("tap_action")
            val sec = M3.str(it, "secondary")?.let { s -> p.state(s)?.let { o -> M3.unit(o).let { u -> if (u.isNotEmpty()) "${o.state} $u" else o.state } } ?: s }
            if (!available) return Item(id, name, M3.str(it, "icon") ?: "mdi:information-outline", C.TEXT, "—", "", sec, false, null, tap, it)
            val n = numeric(raw)
            val rules = M3.objs(it.optJSONArray("states")) + (PRESETS[it.optString("preset")] ?: emptyList())
            val rule = rules.firstOrNull { r -> matches(r, raw, n) }
            val unitSrc = M3.str(it, "unit") ?: if (M3.str(it, "attribute") != null) null else M3.unit(st).ifEmpty { null }
            val value = M3.str(rule ?: JSONObject(), "label")?.let { l -> label(l) } ?: if (n == null) raw else {
                val dec = if (it.has("decimals")) it.optInt("decimals") else minOf(2, raw.substringAfter('.', "").length)
                java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = dec; maximumFractionDigits = dec }.format(n) }
            val col = M3.color(rule?.opt("color")) ?: M3.color(it.opt("color")) ?: accentDef
            val unit = ((if (rule?.has("label") == true) "" else unitSrc ?: "") + (M3.str(it, "suffix")?.let { s -> " $s" } ?: "")).trim()
            return Item(id, name, M3.str(rule ?: JSONObject(), "icon") ?: M3.str(it, "icon") ?: "mdi:information-outline", col,
                (M3.str(it, "prefix") ?: "") + value, unit, sec, true, n, tap, it)
        }

        var rerender: () -> Unit = {}
        fun onTap(it: Item) {
            val a = it.tap ?: JSONObject().put("action", "more-info")
            if (a.optString("action") == "toggle" && it.id != null) {
                val cur = p.state(it.id)?.state
                optimistic[it.id] = if (cur == "on") "off" else "on"
                f.postDelayed({ optimistic.remove(it.id); rerender() }, 2500)
            }
            M3.run(p, a, it.id, card = card)
        }
        fun well(col: Int, size: Int, radius: Float, icon: String, iconDp: Int): View {
            val bg = M3.tint(col, if (accPct.isNaN()) 20f else accPct)
            return FrameLayout(ctx).apply { background = M3.rounded(bg, radius, ctx)
                addView(IconView(ctx, iconDp, false).apply { gravity = Gravity.CENTER; set(icon, M3.ink(col, bg), false) }, FrameLayout.LayoutParams(-1, -1))
                layoutParams = LinearLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size)) }
        }
        fun pressMorph(v: View, bg: GradientDrawable, rDp: Float) = v.setOnTouchListener { _, e ->
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> bg.cornerRadius = ctx.dpf(10f); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> bg.cornerRadius = ctx.dpf(rDp) }; false }

        val title = M3.text(ctx, 12f, 700).apply { text = M3.str(card, "title") ?: ""; visibility = if (layout != "hero" && M3.str(card, "title") != null) View.VISIBLE else View.GONE }
        f.add(title)
        val body = FrameLayout(ctx)
        f.add(body)
        var narrow = false
        val lastValues = HashMap<String, String>()

        fun trendRow(it: Item): View? {
            if (!it.cfg.optBoolean("trend") || it.id == null) return null
            val pc = trends[it.id] ?: return null
            val dir = if (abs(pc) < 1) "flat" else if (pc > 0) "up" else "down"
            val rising = dir == "up"
            val good = if (it.cfg.optBoolean("trend_inverted")) !rising else rising
            val col = if (dir == "flat") C.TEXT else if (good) GOOD else BAD
            val bg = M3.tint(col, 16f); val ink = M3.ink(col, bg, 4.5)
            val hours = it.cfg.optInt("trend_hours", 24)
            val chip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(bg, 9f, ctx)
                setPadding(ctx.dpi(9), 0, ctx.dpi(9), 0)
                addView(IconView(ctx, 14, false).apply { set(if (dir == "flat") "mdi:trending-neutral" else if (rising) "mdi:trending-up" else "mdi:trending-down", ink, false) })
                addView(M3.text(ctx, 11f, 700, ink).apply { text = if (dir == "flat") M3.t(ctx, "status_trend_unchanged") else
                    (if (pc > 0) "+" else "−") + java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 0 }.format(abs(pc)) + " %" },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(chip, LinearLayout.LayoutParams(-2, ctx.dpi(24)))
                addView(M3.text(ctx, 11f, 400).apply { alpha = 0.5f; text = if (hours == 24) M3.t(ctx, "status_trend_day") else M3.t(ctx, "status_trend_hours").replace("{n}", "$hours") },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) }
        }

        fun render() {
            val list = items.mapIndexed { i, it -> resolve(it, i) }
            body.removeAllViews()
            if (list.isEmpty()) { body.addView(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; text = M3.t(ctx, "status_empty") }); return }
            when (layout) {
                "hero" -> {
                    val it = list[0]
                    f.bindSurface(if (it.available && M3.color(card.opt("card_background")) == null) M3.tint(it.color, if (accPct.isNaN()) 12f else accPct) else null, null)
                    val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; alpha = if (it.available) 1f else 0.4f }
                    val badge = card.optString("hero_style") == "badge"
                    if (badge) {
                        val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(19f); setColor(it.color) }
                        val b = FrameLayout(ctx).apply { background = bg
                            addView(IconView(ctx, 28, false).apply { gravity = Gravity.CENTER; set(it.icon, if (M3.lum(it.color) > 0.4) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt(), false) }, FrameLayout.LayoutParams(-1, -1)) }
                        col.addView(b, LinearLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52)))
                        if (lastValues[it.cfg.toString()] != null && lastValues[it.cfg.toString()] != it.value && card.optString("animation") != "off")
                            b.animate().scaleX(1.06f).scaleY(1.06f).setDuration(190).withEndAction { b.animate().scaleX(1f).scaleY(1f).setDuration(230).start() }.start()
                    } else {
                        col.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            addView(well(it.color, 34, 12f, it.icon, 18))
                            addView(M3.text(ctx, 12f, 600).apply { alpha = 0.6f; text = it.name }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) }) })
                    }
                    lastValues[it.cfg.toString()] = it.value
                    val cs = card.opt("value_size")
                    var size = (cs as? Number)?.toFloat()?.takeIf { s -> s > 0 } ?: if (it.numeric != null) 40f else if (it.value.length >= 12) 26f else 34f
                    if (narrow && cs !is Number) size = if (size == 40f) 34f else 26f
                    val surf = if (it.available) M3.tint(it.color, 12f) else M3.surface
                    val ink = if (it.available) M3.ink(it.color, surf, 4.5) else C.TEXT
                    val sb = SpannableStringBuilder(it.value)
                    if (it.unit.isNotEmpty()) { val s0 = sb.length; sb.append("  ").append(it.unit)
                        sb.setSpan(AbsoluteSizeSpan((size * 0.4f).roundToInt(), true), s0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(ForegroundColorSpan(HaUi.alpha(ink, 0.6f)), s0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                    col.addView(M3.text(ctx, size, 700, ink).apply { text = sb; letterSpacing = -1.2f / size; includeFontPadding = false; fontFeatureSettings = "tnum" },
                        M3.lp().apply { topMargin = ctx.dpi(8) })
                    if (badge) col.addView(M3.text(ctx, 13f, 700).apply { text = it.name }, M3.lp().apply { topMargin = ctx.dpi(8) })
                    it.secondary?.let { s -> col.addView(M3.text(ctx, 11f, 400).apply { alpha = 0.4f; text = s }, M3.lp().apply { topMargin = ctx.dpi(8) }) }
                    trendRow(it)?.let { t -> col.addView(t, M3.lp().apply { topMargin = ctx.dpi(8) }) }
                    body.addView(col)
                    val tap = it.tap ?: JSONObject().put("action", "more-info")
                    if (it.available && tap.optString("action") != "none") f.setOnClickListener { _ -> onTap(it) } else f.setOnClickListener(null)
                }
                "row" -> {
                    val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    for (it in list) {
                        val bgc = M3.tint(C.TEXT, 6f)
                        val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f); setColor(bgc) }
                        val ink = if (it.available) M3.ink(it.color, bgc, 4.5) else C.TEXT
                        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = bg
                            setPadding(ctx.dpi(9), 0, ctx.dpi(12), 0); alpha = if (it.available) 1f else 0.4f
                            addView(well(it.color, 30, 11f, it.icon, 16))
                            addView(M3.text(ctx, 13f, 500).apply { text = it.name }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                            addView(M3.text(ctx, 14f, 700, ink).apply { text = if (it.unit.isNotEmpty()) "${it.value} ${it.unit}" else it.value }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) }) }
                        val tap = it.tap ?: JSONObject().put("action", "more-info")
                        if (it.available && tap.optString("action") != "none") { row.setOnClickListener { _ -> onTap(it) }; pressMorph(row, bg, 16f) }
                        rows.addView(row, LinearLayout.LayoutParams(-1, ctx.dpi(48)).apply { if (rows.childCount > 0) topMargin = ctx.dpi(6) })
                    }
                    body.addView(rows)
                }
                else -> {
                    val cols = card.optInt("columns", 0)
                    val grid = M3Flow(ctx, ctx.dpi(7), ctx.dpi(7), if (narrow) 0 else ctx.dpi(96), if (narrow) 1 else if (cols > 0) cols else 0)
                    for (it in list) {
                        val bgc = if (it.available) M3.tint(it.color, 9f) else M3.tint(C.TEXT, 6f)
                        val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f); setColor(bgc) }
                        val ink = if (it.available) M3.ink(it.color, bgc, 4.5) else C.TEXT
                        val sb = SpannableStringBuilder(it.value)
                        if (it.unit.isNotEmpty()) { val s0 = sb.length; sb.append(" ").append(it.unit)
                            sb.setSpan(AbsoluteSizeSpan(11, true), s0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(ForegroundColorSpan(HaUi.alpha(ink, 0.7f)), s0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                        val tile = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = bg; setPadding(ctx.dpi(9), ctx.dpi(10), ctx.dpi(9), ctx.dpi(10))
                            alpha = if (it.available) 1f else 0.4f
                            addView(well(it.color, 24, 9f, it.icon, 14))
                            addView(M3.text(ctx, 18f, 700, ink).apply { text = sb; fontFeatureSettings = "tnum" }, M3.lp().apply { topMargin = ctx.dpi(6) })
                            addView(M3.text(ctx, 9f, 600).apply { alpha = 0.5f; letterSpacing = 0.2f / 9f; text = it.name }, M3.lp().apply { topMargin = ctx.dpi(6) }) }
                        if (it.available && it.tap != null && it.tap.optString("action") !in setOf("none", "")) { tile.setOnClickListener { _ -> onTap(it) }; pressMorph(tile, bg, 16f) }
                        grid.addView(tile)
                    }
                    body.addView(grid)
                }
            }
        }
        rerender = { render() }
        // Trend: Wert vor trend_hours (±10 min) aus der History, alle 15 min
        fun fetchTrends() {
            val ti = items.filter { it.optBoolean("trend") && M3.str(it, "entity") != null }
            if (ti.isEmpty()) return
            val c = p.client?.takeIf { it.ready } ?: run { f.postDelayed({ fetchTrends() }, 3000); return }
            for ((hours, group) in ti.groupBy { it.optInt("trend_hours", 24) }) {
                val ids = group.map { it.optString("entity") }
                val t = System.currentTimeMillis() - hours * 3600_000L
                c.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(t - 600_000)).put("end_time", Prefetch.iso(t + 600_000))
                    .put("entity_ids", JSONArray(ids)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                    if (!ok) return@request
                    val res = msg.optJSONObject("result") ?: return@request
                    f.post {
                        for (id in ids) {
                            val pts = res.optJSONArray(id) ?: continue
                            var then: Double? = null
                            for (i in pts.length() - 1 downTo 0) { pts.optJSONObject(i)?.optString("s")?.toDoubleOrNull()?.let { then = it }; if (then != null) break }
                            val now = p.state(id)?.state?.toDoubleOrNull()
                            if (then == null || now == null || then == 0.0) continue
                            trends[id] = (now - then!!) / abs(then!!) * 100
                        }
                        render()
                    }
                }
            }
        }
        val trendTick = object : Runnable { override fun run() { fetchTrends(); f.postDelayed(this, 15 * 60_000L) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.post(trendTick) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(trendTick) } })
        f.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l != or_ - ol) { val n = (r - l) / ctx.resources.displayMetrics.density < 200; if (n != narrow) { narrow = n; f.post { render() } } } }
        val ids = items.flatMap { listOfNotNull(M3.str(it, "entity"), M3.str(it, "secondary")?.takeIf { s -> s.contains('.') && !s.contains(' ') }) }.distinct()
        if (ids.isEmpty()) render()
        for (id in ids) p.bind(id) {
            items.forEach { it -> M3.str(it, "entity")?.let { e -> if (optimistic[e] == p.state(e)?.state) optimistic.remove(e) } }
            render() }
        return f
    }
}
