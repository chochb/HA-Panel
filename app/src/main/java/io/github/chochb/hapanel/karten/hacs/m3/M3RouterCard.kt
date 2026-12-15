package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date

/**
 * m3-router-card (src/m3-router-card.ts): LTE/5G/Glasfaser-Router. Kopf (Symbol 44/16, Status-Chip 28/14),
 * Signal-Fläche (Polster 13, Radius 21, Balken, Stufe 19/700, dBm 18/700; kompakt 0,68), Signal-Chips 28/14,
 * Durchsatz-Kacheln (Polster 11/12, Radius 18, Wert 20/700, Sparkline 26), Datenvolumen (Balken 12/6, Legende).
 * Erkennung per Präfix (guessRouterPrefix) über alle Zustände in HA-Reihenfolge.
 */
object M3RouterCard : CardType {
    override val types = setOf("custom:m3-router-card")
    override val specs = mapOf("custom:m3-router-card" to """{"keys": ["accent_color", "auto_discover", "band_entity", "card_background", "card_version", "carrier_aggregation_entity", "cell_id_entity", "connected_devices_entity", "corners", "data_down_entity", "data_limit", "data_total_entity", "data_up_entity", "detail_mode", "detail_options", "double_tap_action", "download_color", "download_entity", "entity", "entity_prefix", "firmware_entity", "glass_background", "hold_action", "icon", "name", "network_type_entity", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "nr_band_entity", "nr_pci_entity", "nr_rsrp_entity", "nr_rsrp_thresholds", "nr_snr_entity", "offline_color", "online_color", "operator_entity", "optical_rx_entity", "optical_rx_max", "optical_rx_thresholds", "optical_tx_entity", "pci_entity", "peak_chip", "radius", "rsrp_entity", "rsrp_thresholds", "rsrq_entity", "rsrq_thresholds", "rssi_entity", "secondary_text_color", "show_data", "show_nr_signal", "show_signal", "show_signal_details", "show_sparkline", "show_throughput", "sim_entity", "snr_entity", "snr_thresholds", "spark_history_minutes", "spark_points", "tap_action", "text_color", "upload_color", "upload_entity", "uptime_entity", "value_map"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        var found: Map<String, String> = emptyMap(); var prefix: String? = M3.str(card, "entity_prefix")
        val down = ArrayList<Double>(); val up = ArrayList<Double>(); var peakDown = 0.0; var peakUp = 0.0
        var lastDown: Double? = null; var lastUp: Double? = null; var prefilled = false
        val points = card.optInt("spark_points", 40)
        val overrides = mapOf("connection" to "entity", "rsrp" to "rsrp_entity", "rsrq" to "rsrq_entity", "snr" to "snr_entity", "nr_rsrp" to "nr_rsrp_entity",
            "nr_snr" to "nr_snr_entity", "optical_rx" to "optical_rx_entity", "optical_tx" to "optical_tx_entity", "band" to "band_entity", "nr_band" to "nr_band_entity",
            "cell_id" to "cell_id_entity", "network_type" to "network_type_entity", "download" to "download_entity", "upload" to "upload_entity",
            "data_down" to "data_down_entity", "data_up" to "data_up_entity", "data_total" to "data_total_entity")
        fun e(slot: String) = overrides[slot]?.let { M3.str(card, it) } ?: if (M3.bool(card, "auto_discover", true)) found[slot] else null
        fun num(id: String?) = id?.let { p.state(it) }?.takeIf { it.state != "unknown" && it.state != "unavailable" }?.state?.toDoubleOrNull()?.takeIf { it.isFinite() }
        fun str(id: String?) = id?.let { p.state(it) }?.state?.takeIf { it != "unknown" && it != "unavailable" && it.isNotEmpty() }
        fun unit(id: String?) = id?.let { p.state(it)?.attrs?.optString("unit_of_measurement") }
        fun bps(id: String?) = num(id)?.let { M3Router.toBps(it, unit(id)) }
        fun gb(id: String?) = num(id)?.let { M3Router.toGb(it, unit(id)) }
        val vmap = card.optJSONObject("value_map")

        lateinit var render: () -> Unit
        fun sample() {
            bps(e("download"))?.let { if (it != lastDown) { lastDown = it; down += it; while (down.size > points) down.removeAt(0); peakDown = maxOf(peakDown, it) } }
            bps(e("upload"))?.let { if (it != lastUp) { lastUp = it; up += it; while (up.size > points) up.removeAt(0); peakUp = maxOf(peakUp, it) } }
        }
        fun prefill() {
            if (prefilled || !M3.bool(card, "show_sparkline", true) || !M3.bool(card, "show_throughput", true)) return
            val d = e("download"); val u = e("upload"); if (d == null && u == null) return; prefilled = true
            val mins = card.optInt("spark_history_minutes", 60)
            d?.let { M3Router.prefill(p, it, points, mins) { s -> if (s.isNotEmpty()) { val m = (s + down).takeLast(points); down.clear(); down += m; peakDown = maxOf(peakDown, s.maxOrNull() ?: 0.0); render() } } }
            u?.let { M3Router.prefill(p, it, points, mins) { s -> if (s.isNotEmpty()) { val m = (s + up).takeLast(points); up.clear(); up += m; peakUp = maxOf(peakUp, s.maxOrNull() ?: 0.0); render() } } }
        }

        fun chip(label: String, value: String, color: Int?) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(11), 0, ctx.dpi(11), 0)
            background = M3.rounded(HaUi.alpha(0xFF808080.toInt(), 0.16f), 14f, ctx)
            addView(M3.text(ctx, 11f, 400, sec).apply { text = label; alpha = 0.6f })
            addView(M3.text(ctx, 12f, 700, color?.let { M3.fill(it, 3.0) } ?: C.TEXT).apply { text = value; fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
            layoutParams = android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28)) }
        fun well(value: Double, grade: String, tech: String, compact: Boolean, caption: String? = null): View {
            val c = M3Router.GRADE_COLORS.getValue(grade); val tint = M3.tint(c, 12f); val fg = M3.ink(c, tint, 3.0)
            return LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(13), ctx.dpi(if (compact) 8 else 13), ctx.dpi(13), ctx.dpi(if (compact) 8 else 13))
                background = M3.rounded(tint, 21f, ctx)
                addView(M3SignalBars(ctx, if (compact) 0.68f else 1f).apply { filled = M3Router.GRADE_BARS.getValue(grade); color = c })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 11f, 400, sec).apply { text = M3.t(ctx, "router_signal_quality") + if (compact) " · $tech" else ""; alpha = 0.6f })
                    addView(M3.text(ctx, if (compact) 15f else 19f, 700, fg).apply { text = M3.t(ctx, "router_grade_$grade") }) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    addView(M3.text(ctx, if (compact) 15f else 18f, 700, fg).apply { text = M3Router.minus(Math.round(value).toString()); fontFeatureSettings = "tnum" })
                    addView(M3.text(ctx, 9f, 400, sec).apply { text = caption ?: "dBm ${if (compact) "" else "$tech "}RSRP"; alpha = 0.6f }) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(14) }) }
        }
        fun rate(bpsV: Double?, color: Int, icon: String, label: String, series: List<Double>, peak: Double): View {
            val tint = M3.tint(color, 12f); val fg = M3.ink(color, tint, 3.0)
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(12), ctx.dpi(11), ctx.dpi(12), ctx.dpi(11)); background = M3.rounded(tint, 18f, ctx)
                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    addView(IconView(ctx, 13, false).apply { set(icon, fg, false) })
                    addView(M3.text(ctx, 10f, 600, fg).apply { text = label }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(5) })
                    if (M3.bool(card, "peak_chip", false) && peak > 0) { val (v, u) = M3Router.scale(peak)
                        addView(M3.text(ctx, 10f, 500, fg).apply { text = "${M3.t(ctx, "router_peak")} ${M3Router.fmt(v, M3Router.decimals(v))} $u"; alpha = 0.75f }) } })
                addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                    if (bpsV != null) { val (v, u) = M3Router.scale(bpsV)
                        addView(M3.text(ctx, 20f, 700, fg).apply { text = M3Router.fmt(v, M3Router.decimals(v)); fontFeatureSettings = "tnum"; includeFontPadding = false })
                        addView(M3.text(ctx, 11f, 400).apply { text = u; alpha = 0.75f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(3) }) }
                    else addView(M3.text(ctx, 20f, 700, fg).apply { text = "–"; alpha = 0.5f }) }, M3.lp().apply { topMargin = ctx.dpi(2) })
                if (M3.bool(card, "show_sparkline", true) && series.size >= 2) addView(M3Spark(ctx).apply { this.series = series.toList(); this.color = color },
                    LinearLayout.LayoutParams(-1, ctx.dpi(26)).apply { topMargin = ctx.dpi(4) }) }
        }

        render = render@{
            f.removeAllViews()
            val conn = e("connection")
            val link = M3Router.linkState(conn?.let { p.state(it)?.state }, conn?.let { p.state(it)?.attrs?.optString("device_class") })
            val onlineC = M3.color(card.opt("online_color")) ?: M3.OK; val offlineC = M3.color(card.opt("offline_color")) ?: M3.HEAT
            val status = when (link) { "online" -> onlineC; "offline" -> offlineC; else -> M3Router.OFFLINE }
            val accent = M3.color(card.opt("accent_color")) ?: C.PRIMARY
            val offline = link == "offline"
            // Kopf
            val name = M3.str(card, "name") ?: prefix?.let { "${it.uppercase()} Router" } ?: conn?.let { p.state(it)?.attrs?.optString("friendly_name")?.takeIf { s -> s.isNotEmpty() } } ?: "Router"
            val sub = when (link) { "offline" -> M3.t(ctx, "router_disconnected"); "unknown" -> M3.t(ctx, "router_unknown"); else -> {
                val bands = listOfNotNull(str(e("band")), str(e("nr_band"))).map { M3Router.tidy(it, vmap) }
                (listOf(M3.t(ctx, "router_connected")) + if (bands.isNotEmpty()) listOf(bands.joinToString(" + ")) else listOfNotNull(str(e("network_type"))?.let { M3Router.tidy(it, vmap) })).joinToString(" · ") } }
            val head = M3Header(ctx)
            head.bind(if (offline) "mdi:router-wireless-off" else M3.str(card, "icon") ?: "mdi:router-wireless", status, 12f, name, sub)
            head.icon.set(if (offline) "mdi:router-wireless-off" else M3.str(card, "icon") ?: "mdi:router-wireless", status, false)
            head.sub.setTextColor(M3.fill(status, 3.0)); head.sub.alpha = 1f; head.sub.typeface = Theme.typeface(500)
            val st = M3.tint(status, 12f); val sInk = M3.ink(status, st, 3.0)
            head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(st, 14f, ctx)
                addView(IconView(ctx, 15, false).apply { set(if (link == "online") "mdi:check" else "mdi:close", sInk, false) })
                addView(M3.text(ctx, 12f, 700, sInk).apply { text = M3.t(ctx, "router_$link") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) }) },
                LinearLayout.LayoutParams(-2, ctx.dpi(28)))
            head.setOnClickListener { M3.run(p, card.optJSONObject("tap_action"), conn, JSONObject().put("action", "more-info"), card = card) }
            f.add(head)
            // Signal
            if (M3.bool(card, "show_signal", true)) {
                val lte = M3Router.negDb(num(e("rsrp"))); val nr = M3Router.negDb(num(e("nr_rsrp")))
                val dim = { v: View -> if (offline) v.alpha = 0.45f; v }
                if (lte == null && nr == null) {
                    num(e("optical_rx"))?.let { rx -> val g = M3Router.gradeOptical(rx, M3Router.thresholds(card, "optical_rx_thresholds", M3Router.OPTICAL), card.optDouble("optical_rx_max", -8.0))
                        f.add(dim(well(rx, g, "RX", true, "dBm RX")))
                        val tx = num(e("optical_tx"))
                        if (M3.bool(card, "show_signal_details", true) && tx != null) f.add(dim(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply { addView(chip("TX", M3Router.minus("${M3Router.fmt(tx, 1)} dBm"), null)) })) }
                } else {
                    val primNr = lte == null; val v = if (primNr) nr!! else lte!!
                    val g = M3Router.gradeBy(v, if (primNr) M3Router.thresholds(card, "nr_rsrp_thresholds", M3Router.NR_RSRP) else M3Router.thresholds(card, "rsrp_thresholds", M3Router.RSRP))
                    val second = M3.bool(card, "show_nr_signal", true) && !primNr && nr != null
                    f.add(dim(well(v, g, if (primNr) "5G" else "LTE", !second)))
                    if (second) f.add(dim(well(nr!!, M3Router.gradeBy(nr, M3Router.thresholds(card, "nr_rsrp_thresholds", M3Router.NR_RSRP)), "5G", true)))
                    if (M3.bool(card, "show_signal_details", true)) {
                        val chips = M3Flow(ctx, ctx.dpi(6), ctx.dpi(6))
                        M3Router.negDb(num(e("rsrq")))?.let { chips.addView(chip("RSRQ", M3Router.minus("${Math.round(it)} dB"), M3Router.GRADE_COLORS[M3Router.gradeBy(it, M3Router.thresholds(card, "rsrq_thresholds", M3Router.RSRQ))])) }
                        val snr = num(e("snr")); snr?.let { chips.addView(chip("SNR", M3Router.minus("${M3Router.fmt(it, 1)} dB"), M3Router.GRADE_COLORS[M3Router.gradeBy(it, M3Router.thresholds(card, "snr_thresholds", M3Router.SNR))])) }
                        if (e("nr_snr") != e("snr")) num(e("nr_snr"))?.let { chips.addView(chip("SINR 5G", M3Router.minus("${M3Router.fmt(it, 1)} dB"), M3Router.GRADE_COLORS[M3Router.gradeBy(it, M3Router.thresholds(card, "snr_thresholds", M3Router.SNR))])) }
                        str(e("cell_id"))?.let { chips.addView(chip(M3.t(ctx, "router_cell"), it, null)) }
                        if (chips.childCount > 0) f.add(dim(chips))
                    }
                }
            }
            // Durchsatz
            val dE = e("download"); val uE = e("upload")
            if (M3.bool(card, "show_throughput", true) && (dE != null || uE != null)) {
                f.add(M3.text(ctx, 12f, 400, sec).apply { text = M3.t(ctx, "router_throughput"); alpha = 0.6f }, M3.lp().apply { topMargin = ctx.dpi(2) })
                val dc = M3.color(card.opt("download_color")) ?: M3.HOME; val uc = M3.color(card.opt("upload_color")) ?: M3.LIGHT
                f.add(M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), 0, if (ctx.resources.configuration.screenWidthDp < 380) 1 else 2, true).apply { if (offline) alpha = 0.45f
                    if (dE != null) addView(rate(bps(dE), dc, "mdi:arrow-down", M3.t(ctx, "router_download"), down, peakDown))
                    if (uE != null) addView(rate(bps(uE), uc, "mdi:arrow-up", M3.t(ctx, "router_upload"), up, peakUp)) })
            }
            // Datenvolumen
            if (M3.bool(card, "show_data", true)) {
                val dv = gb(e("data_down")); val uv = gb(e("data_up")); val tot0 = gb(e("data_total"))
                val split = if (dv == null && uv == null) null else (dv ?: 0.0) to (uv ?: 0.0)
                val total = tot0 ?: split?.let { it.first + it.second }
                if (total != null) {
                    val dc = M3.color(card.opt("download_color")) ?: M3.HOME; val uc = M3.color(card.opt("upload_color")) ?: M3.LIGHT
                    val limit = card.optDouble("data_limit", 0.0).let { if (it.isNaN()) 0.0 else it }
                    val share = if (limit > 0) total / limit else 0.0
                    val acc = if (limit > 0 && share >= 0.95) M3.HEAT else if (limit > 0 && share >= 0.8) M3.SOLAR else accent
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                            addView(M3.text(ctx, 12f, 400, sec).apply { text = M3.t(ctx, "router_data_volume", "month" to SimpleDateFormat("LLLL", I18n.locale).format(Date())); alpha = 0.6f }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(M3.text(ctx, 13f, 700, M3.fill(acc, 3.0)).apply { text = M3Router.gbText(total); fontFeatureSettings = "tnum" }) })
                        if (limit > 0) {
                            addView(FrameLayout(ctx).apply { background = M3.rounded(HaUi.alpha(0xFF808080.toInt(), 0.09f), 6f, ctx)
                                addView(View(ctx).apply { background = M3.rounded(acc, 6f, ctx) }, FrameLayout.LayoutParams(0, -1).also { lp -> post { lp.width = (width * minOf(1.0, share)).toInt(); requestLayout() } }) },
                                LinearLayout.LayoutParams(-1, ctx.dpi(12)).apply { topMargin = ctx.dpi(6) })
                            val rem = limit - total
                            addView(LinearLayout(ctx).apply { addView(M3.text(ctx, 11f, 400, sec).apply { text = M3Router.gbText(limit, 0); alpha = 0.85f }, LinearLayout.LayoutParams(0, -2, 1f))
                                addView(M3.text(ctx, 11f, 400, acc).apply { text = if (rem >= 0) M3.t(ctx, "router_data_remaining", "value" to M3Router.gbText(rem)) else M3.t(ctx, "router_data_over_limit", "value" to M3Router.gbText(-rem)) }) },
                                M3.lp().apply { topMargin = ctx.dpi(6) })
                        } else if (split != null) {
                            val t = split.first + split.second; val ds = if (t > 0) split.first / t else 0.5; val us = if (t > 0) split.second / t else 0.5
                            addView(LinearLayout(ctx).apply {
                                addView(View(ctx).apply { background = M3.rounded(dc, 6f, ctx); minimumWidth = ctx.dpi(4) }, LinearLayout.LayoutParams(0, -1, ds.toFloat()))
                                addView(View(ctx).apply { background = M3.rounded(uc, 6f, ctx); minimumWidth = ctx.dpi(4) }, LinearLayout.LayoutParams(0, -1, us.toFloat()).apply { marginStart = ctx.dpi(3) }) },
                                LinearLayout.LayoutParams(-1, ctx.dpi(12)).apply { topMargin = ctx.dpi(6) })
                            fun leg(c: Int, txt: String) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                                addView(View(ctx).apply { background = M3.rounded(c, 4f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(8), ctx.dpi(8)))
                                addView(M3.text(ctx, 11f, 400, sec).apply { text = txt; alpha = 0.85f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
                            addView(LinearLayout(ctx).apply {
                                addView(leg(dc, M3.t(ctx, "router_data_down", "value" to M3Router.gbText(split.first))), LinearLayout.LayoutParams(0, -2, 1f))
                                addView(leg(uc, M3.t(ctx, "router_data_up", "value" to M3Router.gbText(split.second)))) }, M3.lp().apply { topMargin = ctx.dpi(6) })
                        }
                    })
                }
            }
        }

        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        val bound = HashSet<String>()
        fun bindAll() { for (slot in overrides.keys) { val id = e(slot) ?: continue
            if (bound.add(id)) p.bind(id) { sample(); render() }
            if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { sample(); render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } } }
        bindAll(); sample(); render()
        if (M3.bool(card, "auto_discover", true)) M3Router.ids(p) { ids ->
            if (prefix == null) prefix = M3Router.guessPrefix(ids)
            found = M3Router.discover(ids, prefix); bindAll(); sample(); prefill(); render() }
        else prefill()
        return f
    }
}
