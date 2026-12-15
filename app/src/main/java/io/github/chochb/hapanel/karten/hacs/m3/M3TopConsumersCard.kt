package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * m3-top-consumers-card (src/m3-top-consumers-card.ts): größte Verbraucher im Zeitraum (Energie-Dashboard device_consumption
 * oder entities), Rangliste mit Balken (22 %), Zeile 52/18, Symbol 32/12, Prozent 10; Rest hinter Zeile 44 (18→12) mit
 * Summe, Kompaktzeilen 38/14 (65 %). unit_mode cost: Wert = kWh × Preis. Alle 15 min neu.
 */
object M3TopConsumersCard : CardType {
    override val types = setOf("custom:m3-top-consumers-card")
    override val specs = mapOf("custom:m3-top-consumers-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "base_fee", "card_background", "card_version", "collection_key", "corners", "currency", "daily_fee", "detail_mode", "detail_options", "entities", "exclude_label", "glass_background", "icon", "include_label", "name", "name_strip", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "palette", "period", "price", "price_entity", "price_quantity_factor", "price_source", "price_unit", "price_unit_label", "radius", "rest_mode", "secondary_text_color", "source", "subtitle", "text_color", "top_count", "unit_mode"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val PALETTE = listOf(0xFF85B7EB, 0xFFE57368, 0xFF5DCAA5, 0xFF8F79E0, 0xFFF0A24A, 0xFFE5A768, 0xFFB8C4C9, 0xFFDCE775).map { it.toInt() }
    private val STRIP = listOf("^Steckdose \\d+ - ", " Energie$")
    private class Row(val id: String, val name: String, val icon: String, val color: Int, val kwh: Double, val cost: Double?)

    fun k2(v: Double) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = 2; maximumFractionDigits = 2 }.format(v)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("accent_color")) ?: M3.HOME
        val period = card.optString("period", "today")
        // collection_key (2.16.0, #111): Zeitraum folgt einer Datumsauswahl (M3-Verbrauchskarte bzw. HA), period = Rückfall
        val key = M3.str(card, "collection_key")
        var linked: M3EnergyUsageCard.Period? = null
        fun periodLabel() = linked?.let { M3EnergyUsageCard.label(it, M3.t(ctx, "top_consumers_period_today"), M3.t(ctx, "top_consumers_period_yesterday")) }
            ?: M3.t(ctx, "top_consumers_period_$period")
        val dashNames = HashMap<String, String>()
        val costMode = card.optString("unit_mode") == "cost"
        val cur = M3.str(card, "currency") ?: "EUR"
        val header = M3Header(ctx)
        val totalN = M3.text(ctx, 20f, 700, M3.ink(accent, M3.surface, 4.5)).apply { gravity = Gravity.END; includeFontPadding = false }
        val totalU = M3.text(ctx, 11f, 400).apply { alpha = 0.6f; gravity = Gravity.END; text = M3.t(ctx, "top_consumers_total_suffix"); visibility = if (costMode) View.GONE else View.VISIBLE }
        header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; addView(totalN); addView(totalU) })
        f.add(header)
        val empty = M3.text(ctx, 13f, 400, lines = 0).apply { alpha = 0.6f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)) }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val restBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(M3.tint(C.TEXT, 5f)) }
        val restLabel = M3.text(ctx, 13f, 400); val restSum = M3.text(ctx, 13f, 700)
        val chev = IconView(ctx, 18, false).apply { set("mdi:chevron-down", C.TEXT, false) }
        val rest = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = restBg; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
            addView(IconView(ctx, 18, false).apply { set("mdi:dots-horizontal", C.TEXT, false) })
            addView(restLabel, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
            addView(restSum, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
            addView(chev, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) }
        val compact = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        f.add(empty); f.add(list); f.add(rest, LinearLayout.LayoutParams(-1, ctx.dpi(44))); f.add(compact)
        var expanded = false
        var data: Map<String, Double> = emptyMap(); var price: Double? = null; var noDevices = false; var noPrice = false
        val cfg = M3.objs(card.optJSONArray("entities"))
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: STRIP
        val palette = card.optJSONArray("palette")?.let { a -> (0 until a.length()).mapNotNull { M3.color(a.opt(it)) } }?.takeIf { it.isNotEmpty() } ?: PALETTE
        val rowSurf = M3.wash

        fun clean(raw: String): String { var r = raw; for (pt in strip) r = try { r.replace(Regex(pt), "") } catch (_: Exception) { r.replace(pt, "") }; return r.trim().ifEmpty { raw } }
        fun rows(): List<Row> {
            val src = if (card.optString("source") == "entities") cfg.map { it.optString("entity") to it } else data.keys.map { it to null }
            return src.mapIndexedNotNull { i, (id, o) ->
                val kwh = data[id] ?: 0.0; if (kwh <= 0) return@mapIndexedNotNull null
                val st = p.state(id)
                val nm = o?.optString("name")?.takeIf { it.isNotEmpty() } ?: dashNames[id] ?: clean(st?.let { Ha.cardName(JSONObject(), "name", it, id) } ?: Registry.registryName(id) ?: id)
                Row(id, nm, o?.optString("icon")?.takeIf { it.isNotEmpty() } ?: st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() } ?: "mdi:power-plug",
                    M3.color(o?.opt("color")) ?: palette[i % palette.size], kwh, if (costMode && price != null) kwh * price!! else null)
            }.sortedByDescending { if (costMode) it.cost ?: 0.0 else it.kwh }
        }
        fun value(r: Row) = if (costMode) r.cost ?: 0.0 else r.kwh
        fun fmtV(v: Double) = if (costMode) M3Energy.currency(v, cur) else k2(v)
        fun iconBox(r: Row, size: Int, rad: Float, icDp: Int): View { val bg = M3.tint(r.color, 20f)
            return FrameLayout(ctx).apply { background = M3.rounded(bg, rad, ctx)
                addView(IconView(ctx, icDp, false).apply { gravity = Gravity.CENTER; set(r.icon, M3.ink(r.color, bg, 3.0), false) }, FrameLayout.LayoutParams(-1, -1))
                layoutParams = LinearLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size)) } }
        fun render() {
            header.bind(M3.str(card, "icon") ?: "mdi:trophy-outline", accent, card.optDouble("accent_opacity", 18.0).toFloat(), M3.str(card, "name") ?: M3.t(ctx, "top_consumers_default_name"), periodLabel())
            if (noDevices || (costMode && noPrice)) {
                empty.text = if (noDevices) M3.t(ctx, "top_consumers_no_device_section") else M3.t(ctx, "cost_no_price_configured")
                empty.visibility = View.VISIBLE; list.visibility = View.GONE; rest.visibility = View.GONE; compact.visibility = View.GONE; totalN.text = ""; return
            }
            val all = rows()
            val top = card.optInt("top_count", 3); val mode = card.optString("rest_mode", "collapse")
            val vis = if (mode == "show_all") all else all.take(top); val rs = if (mode == "show_all") emptyList() else all.drop(top)
            val total = all.sumOf { value(it) }
            val maxV = maxOf(vis.maxOfOrNull { value(it) } ?: 0.0, if (costMode) 0.01 else 1.0)
            header.sub.text = M3.str(card, "subtitle") ?: "${periodLabel()} · ${M3.t(ctx, "top_consumers_device_count").replace("{n}", "${all.size}")}"
            totalN.text = fmtV(total)
            empty.text = M3.t(ctx, "top_consumers_empty").replace("{period}", periodLabel())
            empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            list.removeAllViews()
            for (r in vis) {
                val v = value(r); val pct = if (total > 0) (v / total * 100).roundToInt() else 0
                val frac = (v / maxV).toFloat().coerceIn(0f, 1f)
                val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(rowSurf) }
                val fill = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(M3.tint(r.color, 22f, rowSurf)) }
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                    background = object : android.graphics.drawable.Drawable() {
                        override fun draw(c: Canvas) { bg.bounds = bounds; bg.draw(c); fill.setBounds(bounds.left, bounds.top, bounds.left + (bounds.width() * frac).roundToInt(), bounds.bottom); fill.draw(c) }
                        override fun setAlpha(a: Int) {}; override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
                        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT }
                    addView(iconBox(r, 32, 12f, 17))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 13f, 500).apply { text = r.name })
                        addView(M3.text(ctx, 10f, 400).apply { alpha = 0.5f; text = if (costMode) "${k2(r.kwh)} kWh · $pct % ${M3.t(ctx, "top_consumers_of_total_cost")}" else "$pct % ${M3.t(ctx, "top_consumers_of_total")}" }) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                    addView(M3.text(ctx, 14f, 700, M3.ink(r.color, rowSurf, 4.5)).apply { text = fmtV(v); fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                    setOnClickListener { M3DetailSheet.open(p, card, r.id) } }
                list.addView(row, LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { if (list.childCount > 0) topMargin = ctx.dpi(6) })
            }
            list.visibility = if (vis.isEmpty()) View.GONE else View.VISIBLE
            val showRest = mode == "collapse" && rs.isNotEmpty()
            rest.visibility = if (showRest) View.VISIBLE else View.GONE
            restLabel.text = M3.t(ctx, "top_consumers_more_devices").replace("{n}", "${rs.size}")
            restSum.text = if (costMode) fmtV(rs.sumOf { value(it) }) else "${k2(rs.sumOf { value(it) })} kWh"
            chev.rotation = if (expanded) 180f else 0f; restBg.cornerRadius = ctx.dpf(if (expanded) 12f else 18f)
            compact.removeAllViews()
            if (showRest && expanded) for (r in rs) compact.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; alpha = 0.65f
                setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(rowSurf, 14f, ctx)
                addView(iconBox(r, 22, 8f, 13))
                addView(M3.text(ctx, 13f, 500).apply { text = r.name }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                addView(M3.text(ctx, 14f, 700, M3.ink(r.color, rowSurf, 4.5)).apply { text = fmtV(value(r)) })
                setOnClickListener { M3DetailSheet.open(p, card, r.id) } }, LinearLayout.LayoutParams(-1, ctx.dpi(38)).apply { topMargin = ctx.dpi(6) })
            compact.visibility = if (compact.childCount > 0) View.VISIBLE else View.GONE
        }
        rest.setOnClickListener { expanded = !expanded; render() }
        fun load() {
            val (start, end, gran) = linked?.let { l -> Triple(l.start, minOf(l.end, System.currentTimeMillis()), if (l.kind == "day") "hour" else "day") } ?: M3Energy.window(period)
            fun withIds(ids: List<String>) {
                M3Energy.change(p, ids, start, end, gran) { m ->
                    if (m != null) data = m
                    if (costMode) M3Energy.effectivePrice(p, card, start, end) { pr -> price = pr; noPrice = pr == null; render() } else render()
                }
            }
            if (card.optString("source") == "entities") withIds(cfg.map { it.optString("entity") }.filter { it.isNotEmpty() })
            // Labels (2.17, #118) grenzen die Geräte des Energie-Dashboards ein; eine Liste von Hand gilt wie sie ist
            else M3Energy.sources(p) { s -> val lab = M3.labelFilter(card); val d = s?.devices?.map { it.first }?.filter(lab) ?: emptyList(); noDevices = s != null && d.isEmpty()
                s?.devices?.forEach { (id, n) -> if (n != null) dashNames[id] = n }
                if (d.isEmpty()) render() else withIds(d) }
        }
        if (key != null) linked = M3EnergyUsageCard.follow(f, key, {
            val now = System.currentTimeMillis()
            if (period == "yesterday") M3EnergyUsageCard.periodFor("day", now - 86_400_000L)
            else M3EnergyUsageCard.periodFor(if (period == "week") "week" else if (period == "month") "month" else "day", now) }) { np -> linked = np; render(); load() }
        render()
        val tick = object : Runnable { override fun run() { load(); f.postDelayed(this, 15 * 60_000L) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        return f
    }
}
