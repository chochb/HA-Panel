package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-supply-card (src/m3-supply-card.ts): Verbrauchsmaterial. Held (Symbol 46 R17, Name 15/700, Reichweite 12, Zahl 30/700 + „/ Pack“),
 * Punktreihe (12 hoch, R4, Lücke 3; über 40 als Balken), Schaltflächen 52 (−/+ 56 R26/11, „Packung aufgefüllt“ R11), weitere als
 * Zeilen 48 R16 mit Anteilsbalken. Reichweite aus Verlauf (kleine Abnahmen ≤2 je Schritt, mind. 3 Ereignisse, 2 Tage).
 */
object M3SupplyCard : CardType {
    override val types = setOf("custom:m3-supply-card")
    override val specs = mapOf("custom:m3-supply-card" to """{"keys": ["accent_opacity", "animation", "auto_add_to_list", "card_background", "card_version", "color", "corners", "critical_color", "critical_threshold", "detail_mode", "detail_options", "entity", "glass_background", "hero", "icon", "items", "layout", "list_tap_action", "low_color", "low_threshold", "name", "notify_*", "notify_automation_id", "notify_enabled", "notify_items", "notify_level", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "ok_color", "pack_size", "radius", "rate_window", "refill_mode", "secondary_text_color", "shopping_item", "text_color", "todo_entity", "unavailable_color", "unit", "usage_per_week"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class E(val cfg: JSONObject, val id: String, val name: String, val icon: String, val value: Double, val pack: Int, val min: Double, val max: Double?,
                    val step: Double, val unit: String?, val stage: String, val color: Int, val available: Boolean)

    @SuppressLint("ClickableViewAccessibility")
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val items = M3.objs(card.optJSONArray("items")).filter { it.optString("entity").isNotEmpty() }
        val f = M3Frame(p, card)
        val layout = card.optString("layout", "hero_and_list")
        val rates = HashMap<String, Double>()
        var heroOverride: String? = null
        val added = HashSet<String>()
        fun count(v: Double) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (v == Math.floor(v)) 0 else 1 }.format(v)
        fun t(k: String, vararg a: Pair<String, Any>): String { var s = M3.t(ctx, k); a.forEach { (n, v) -> s = s.replace("{$n}", v.toString()) }; return s }

        fun entries(): List<E> = items.map { it0 ->
            val id = it0.optString("entity"); val st = p.state(id); val a = st?.attrs
            val avail = st != null && st.state != "unavailable" && st.state != "unknown"
            val v = if (avail) st!!.state.toDoubleOrNull() ?: Double.NaN else Double.NaN
            val max = a?.let { if (it.has("maximum") && !it.isNull("maximum")) it.optDouble("maximum") else if (it.has("max")) it.optDouble("max") else null }?.takeIf { !it.isNaN() }
            val min = a?.let { if (it.has("minimum")) it.optDouble("minimum") else it.optDouble("min", 0.0) }?.takeIf { !it.isNaN() } ?: 0.0
            val step = a?.optDouble("step", 1.0)?.takeIf { !it.isNaN() && it != 0.0 } ?: 1.0
            val ceil = max?.takeIf { it > 0 }?.toInt()
            val ps = it0.optInt("pack_size", 0).let { ps -> if (ps <= 0) ceil ?: 24 else if (ceil != null && ps > ceil) ceil else ps }
            val low = if (it0.has("low_threshold")) it0.optDouble("low_threshold") else Math.round(ps * 0.25).toDouble()
            val crit = if (it0.has("critical_threshold")) it0.optDouble("critical_threshold") else Math.max(1.0, Math.round(ps * 0.1).toDouble())
            val stage = if (!avail || v.isNaN()) "unavailable" else if (v <= crit) "critical" else if (v <= low) "low" else "ok"
            val col = when (stage) { "unavailable" -> M3.color(card.opt("unavailable_color")) ?: M3.OFF; "critical" -> M3.color(card.opt("critical_color")) ?: M3.HEAT
                "low" -> M3.color(card.opt("low_color")) ?: M3.SOLAR; else -> M3.color(it0.opt("color")) ?: M3.color(card.opt("ok_color")) ?: M3.HOME }
            E(it0, id, M3.str(it0, "name") ?: st?.let { s -> M3.name(JSONObject(), id, s) } ?: id, M3.str(it0, "icon") ?: a?.optString("icon")?.ifEmpty { null } ?: "mdi:package-variant-closed",
                v, ps, min, max, step, M3.str(it0, "unit"), stage, col, avail)
        }
        fun perDay(e: E): Double? { val w = e.cfg.optDouble("usage_per_week", card.optDouble("usage_per_week", 0.0)); return if (w > 0) w / 7 else rates[e.id] }
        fun subtitle(e: E): String {
            if (!e.available) return M3.t(ctx, "unavailable")
            if (e.value <= 0) return t("supply_empty")
            if (e.stage == "critical") return t("supply_critical", "n" to count(e.value))
            val pd = perDay(e)
            if (pd != null && pd > 0) { val d = e.value / pd
                return when { d < 1.5 -> t("supply_range_day"); d < 14 -> t("supply_range_days", "n" to Math.round(d)); d < 21 -> t("supply_range_week")
                    d < 60 -> t("supply_range_weeks", "n" to Math.round(d / 7)); d < 75 -> t("supply_range_month"); else -> t("supply_range_months", "n" to Math.round(d / 30)) } }
            return t("supply_of", "n" to count(e.value), "max" to count(e.pack.toDouble()))
        }
        fun step(e: E, dir: Int) { if (!e.available) return; val n = e.value + dir * e.step; if (n < e.min || (e.max != null && n > e.max)) return
            p.client?.call(M3.domain(e.id), if (dir > 0) "increment" else "decrement", e.id) }
        fun refill(e: E) { if (!e.available) return
            var tg = if (card.optString("refill_mode") == "add") e.value + e.pack else e.pack.toDouble()
            e.max?.let { tg = Math.min(tg, it) }; tg = Math.max(tg, e.min)
            p.client?.call(M3.domain(e.id), "set_value", e.id, JSONObject().put("value", tg)) }
        val repeat = android.os.Handler(android.os.Looper.getMainLooper())
        var lastEntries: List<E> = emptyList()

        fun render() {
            val es = entries(); lastEntries = es
            f.removeAllViews()
            if (es.isEmpty()) { f.add(M3.text(ctx, 13f, 400).apply { alpha = 0.6f; gravity = Gravity.CENTER; text = t("supply_no_items") }); return }
            val hi = heroOverride?.let { h -> es.indexOfFirst { it.id == h }.takeIf { it >= 0 } } ?: when (val c = card.opt("hero")) {
                is Number -> c.toInt().takeIf { it in es.indices }; is String -> es.indexOfFirst { it.id == c }.takeIf { it >= 0 }; else -> null }
                ?: es.withIndex().filter { it.value.available }.minByOrNull { if (it.value.pack > 0) it.value.value / it.value.pack else Double.MAX_VALUE }?.index ?: 0
            val hero = es[hi]
            if (layout != "list_only") {
                val e = hero
                val hv = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; if (!e.available) alpha = 0.55f }
                val well = M3.tint(e.color, 18f)
                hv.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(FrameLayout(ctx).apply { background = M3.rounded(well, 17f, ctx); addView(IconView(ctx, 24, false).apply { gravity = Gravity.CENTER; set(e.icon, M3.ink(e.color, well, 3.0), false) }, FrameLayout.LayoutParams(-1, -1)) },
                        LinearLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46)))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 15f, 700).apply { text = e.name })
                        addView(M3.text(ctx, 12f, 400, if (e.stage == "critical" || e.value <= 0) M3.ink(e.color, M3.surface, 4.5) else C.TEXT).apply { alpha = if (e.stage == "critical" || e.value <= 0) 1f else 0.65f; text = subtitle(e) })
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                        addView(M3.text(ctx, 30f, 700, M3.ink(e.color, M3.surface, 3.0)).apply { includeFontPadding = false
                            text = android.text.SpannableStringBuilder(if (e.available) count(e.value) else "–").apply { val s0 = length; append(" / ${count(e.pack.toDouble())}")
                                setSpan(android.text.style.AbsoluteSizeSpan(13, true), s0, length, 0); setSpan(android.text.style.ForegroundColorSpan(HaUi.alpha(C.TEXT, 0.55f)), s0, length, 0) } })
                        e.unit?.let { u -> addView(M3.text(ctx, 10f, 400).apply { alpha = 0.5f; text = "$u ${t("supply_left")}" }) } })
                })
                val v = if (e.available) Math.max(0.0, e.value) else 0.0
                if (e.pack > 40) {
                    val fr = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 9f), 6f, ctx); clipToOutline = true }
                    val fill = View(ctx).apply { background = M3.rounded(e.color, 6f, ctx) }
                    fr.addView(fill, FrameLayout.LayoutParams(0, -1)); fr.post { fill.layoutParams.width = (fr.width * Math.min(1.0, v / e.pack)).toInt(); fill.requestLayout() }
                    hv.addView(fr, LinearLayout.LayoutParams(-1, ctx.dpi(12)).apply { topMargin = ctx.dpi(10) })
                } else {
                    val filled = Math.min(e.pack, Math.floor(v).toInt()); val over = Math.max(0, Math.floor(v).toInt() - e.pack)
                    hv.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        for (i in 0 until e.pack) addView(View(ctx).apply { background = M3.rounded(if (i < filled) e.color else M3.tint(C.TEXT, 9f), 4f, ctx) }, LinearLayout.LayoutParams(0, ctx.dpi(12), 1f).apply { if (i > 0) marginStart = ctx.dpi(3) })
                        if (over > 0) addView(M3.text(ctx, 11f, 700, M3.ink(e.color, M3.surface, 3.0)).apply { text = "+$over" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(3) })
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(10) })
                }
                val todo = M3.str(card, "todo_entity")
                if (todo != null && e.available && (e.stage == "critical" || e.value <= 0)) {
                    val done = e.id in added
                    hv.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(M3.tint(e.color, 16f), 16f, ctx)
                        setPadding(ctx.dpi(12), ctx.dpi(6), ctx.dpi(12), ctx.dpi(6))
                        addView(IconView(ctx, 16, false).apply { set(if (done) "mdi:check" else "mdi:cart-plus", M3.ink(e.color, M3.tint(e.color, 16f), 4.5), false) })
                        addView(M3.text(ctx, 13f, 600, M3.ink(e.color, M3.tint(e.color, 16f), 4.5)).apply { text = t(if (done) "supply_added_to_list" else "supply_add_to_list") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                        if (!done) setOnClickListener { p.client?.call("todo", "add_item", todo, JSONObject().put("item", M3.str(e.cfg, "shopping_item")?.trim() ?: e.name)); added += e.id; render() }
                    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(10) })
                }
                fun stepBtn(ic: String, dir: Int): View { val o = ctx.dpf(26f); val i = ctx.dpf(11f)
                    return FrameLayout(ctx).apply {
                        background = GradientDrawable().apply { setColor(M3.tint(C.TEXT, 6f)); cornerRadii = if (dir < 0) floatArrayOf(o, o, i, i, i, i, o, o) else floatArrayOf(i, i, o, o, o, o, i, i) }
                        val dis = !e.available || (dir < 0 && e.value <= e.min) || (dir > 0 && e.max != null && e.value >= e.max)
                        alpha = if (dis) 0.38f else 1f
                        addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(ic, C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                        val r = object : Runnable { override fun run() { lastEntries.firstOrNull { it.id == e.id }?.let { step(it, dir) }; repeat.postDelayed(this, 300) } }
                        setOnTouchListener { _, ev -> when (ev.action) { MotionEvent.ACTION_DOWN -> { step(e, dir); repeat.postDelayed(r, 300) }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> repeat.removeCallbacks(r) }; true } } }
                val rbg = M3.tint(e.color, card.optDouble("accent_opacity", 18.0).toFloat()); val rfg = M3.ink(e.color, rbg, 4.5)
                hv.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    addView(stepBtn("mdi:minus", -1), LinearLayout.LayoutParams(ctx.dpi(56), -1))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(rbg, 11f, ctx)
                        addView(IconView(ctx, 20, false).apply { set("mdi:package-variant", rfg, false) }); addView(M3.text(ctx, 14f, 600, rfg).apply { text = t("supply_refill") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                        setOnClickListener { refill(e) } }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                    addView(stepBtn("mdi:plus", 1), LinearLayout.LayoutParams(ctx.dpi(56), -1))
                }, LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { topMargin = ctx.dpi(10) })
                f.add(hv)
            }
            val rest = if (layout == "list_only") es else es.filterIndexed { i, _ -> i != hi }
            if (rest.isNotEmpty() && layout != "hero_only") {
                f.add(M3.text(ctx, 11f, 400).apply { alpha = 0.5f; text = t("supply_more") })
                val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                rest.forEach { e ->
                    val frac = if (e.pack > 0 && e.available) (e.value / e.pack).coerceIn(0.0, 1.0) else 0.0
                    list.addView(M3Row(ctx, 48, 16f, 30, 11f).apply { if (!e.available) alpha = 0.55f; bindBg(); bindIcon(e.icon, e.color, 18f); bindBar(frac.toFloat(), e.color)
                        middle.addView(M3.text(ctx, 13f, 500).apply { text = e.name })
                        right.addView(M3.text(ctx, 14f, 700, M3.ink(e.color, M3.wash, 4.5)).apply { text = android.text.SpannableStringBuilder(if (e.available) count(e.value) else "–").apply {
                            val s0 = length; append(" / ${count(e.pack.toDouble())}"); setSpan(android.text.style.AbsoluteSizeSpan(11, true), s0, length, 0); setSpan(android.text.style.ForegroundColorSpan(HaUi.alpha(C.TEXT, 0.55f)), s0, length, 0) } })
                        setOnClickListener { if (card.optString("list_tap_action") == "more-info") M3DetailSheet.open(p, card, e.id) else { heroOverride = e.id; render() } }
                    }, LinearLayout.LayoutParams(-1, ctx.dpi(48)).apply { if (list.childCount > 0) topMargin = ctx.dpi(6) })
                }
                f.add(list)
            }
        }
        fun fetchRates() {
            val ids = items.filter { !(it.optDouble("usage_per_week", 0.0) > 0 || card.optDouble("usage_per_week", 0.0) > 0) }.map { it.optString("entity") }
            if (ids.isEmpty()) return
            val win = card.optInt("rate_window", 30); val now = System.currentTimeMillis(); val start = now - win * 86_400_000L
            p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(now))
                .put("entity_ids", JSONArray(ids)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                if (!ok) return@request
                val res = msg.optJSONObject("result") ?: return@request
                f.post {
                    for (id in ids) {
                        val a = res.optJSONArray(id) ?: continue
                        val pts = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o -> val s = o.optString("s").toDoubleOrNull(); if (s == null || !o.has("lu")) null else (o.optDouble("lu") * 1000).toLong() to s }.sortedBy { it.first }
                        if (pts.size < 2) { rates.remove(id); continue }
                        var used = 0.0; var ev = 0
                        for (i in 1 until pts.size) { val d = pts[i].second - pts[i - 1].second; if (d < 0 && -d <= 2) { used += -d; ev++ } }
                        val span = (now - Math.max(pts[0].first, start)) / 86_400_000.0
                        if (span >= 2 && ev >= 3 && used > 0) rates[id] = used / span else rates.remove(id)
                    }
                    render()
                }
            }
        }
        render(); fetchRates()
        items.forEach { p.bind(it.optString("entity")) { render() } }
        val ticker = object : Runnable { override fun run() { if (f.isAttachedToWindow) fetchRates(); f.postDelayed(this, 30 * 60_000L) } }
        f.postDelayed(ticker, 30 * 60_000L)
        return f
    }
}
