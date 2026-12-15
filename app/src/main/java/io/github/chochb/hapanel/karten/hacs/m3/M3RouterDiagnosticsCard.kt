package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-router-diagnostics-card (src/m3-router-diagnostics-card.ts): Befunde (Temperatur heiß, Drosselung, Prüfungen,
 * Warnwerte). Kopf (Symbol 44/16 Akzent 10 %, Urteil-Chip 28/14), Zusatz-Chips, Temperaturzeilen min 44/18
 * (Symbol 26/9, Balken 4), Drossel-Chip, Zelle & Band (2 Spalten, Polster 9/11, Radius 15), Prüfkacheln
 * (4 Spalten, Symbol 26/9), Neustart-Knopf 52/26 (scharf 16, 4 s, Taste *_reboot/_restart).
 */
object M3RouterDiagnosticsCard : CardType {
    override val types = setOf("custom:m3-router-diagnostics-card")
    override val specs = mapOf("custom:m3-router-diagnostics-card" to """{"keys": ["accent_color", "animation", "auto_discover", "band_entity", "card_background", "card_version", "carrier_aggregation_entity", "cell_id_entity", "check_entities", "confirm_reboot", "confirm_timeout", "connected_devices_entity", "corners", "data_down_entity", "data_total_entity", "data_up_entity", "detail_mode", "detail_options", "download_entity", "entity", "entity_prefix", "firmware_entity", "glass_background", "hot_color", "icon", "info_entities", "name", "network_type_entity", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "nr_band_entity", "nr_pci_entity", "nr_rsrp_entity", "nr_snr_entity", "ok_color", "operator_entity", "optical_rx_entity", "optical_tx_entity", "pci_entity", "radius", "reboot_action", "rsrp_entity", "rsrq_entity", "rssi_entity", "secondary_text_color", "show_checks", "show_clients", "show_firmware", "show_info", "show_reboot", "show_temperatures", "show_throttle", "show_uptime", "sim_entity", "snr_entity", "temp_hot", "temp_max", "temp_warn", "temperature_entities", "text_color", "throttle_entities", "upload_entity", "uptime_entity", "value_map", "warn_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val TEMP_COLORS = mapOf("ok" to 0xFF85B7EB.toInt(), "warn" to M3.SOLAR, "hot" to M3.HEAT)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        var found: Map<String, String> = emptyMap(); var prefix: String? = M3.str(card, "entity_prefix")
        var allIds: List<String> = emptyList()
        var phase = "idle"
        fun num(id: String?) = id?.let { p.state(it) }?.takeIf { it.state != "unknown" && it.state != "unavailable" }?.state?.toDoubleOrNull()?.takeIf { it.isFinite() }
        fun str(id: String?) = id?.let { p.state(it) }?.state?.takeIf { it != "unknown" && it != "unavailable" && it.isNotEmpty() }
        fun friendly(id: String) = p.state(id)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id
        fun objs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it)?.let { o -> if (o is JSONObject) o else JSONObject().put("entity", o.toString()) } } } ?: emptyList()
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        fun slot(s: String, k: String) = M3.str(card, k) ?: found[s]
        val pre = { id: String -> prefix?.let { id.substringAfter('.').startsWith("${it}_") } ?: true }
        fun temps(): List<JSONObject> = objs("temperature_entities").ifEmpty { allIds.filter { it.startsWith("sensor.") && pre(it) && p.state(it)?.attrs?.let { a ->
            a.optString("device_class") == "temperature" || Regex("^°?[CF]$", RegexOption.IGNORE_CASE).matches(a.optString("unit_of_measurement").trim()) } == true }.map { JSONObject().put("entity", it) } }
        fun throttles(): List<String> = strs("throttle_entities").ifEmpty { allIds.filter { it.startsWith("sensor.") && pre(it) && Regex("(?:^|_)(?:therm|throttle)[a-z0-9_]*_level$", RegexOption.IGNORE_CASE).containsMatchIn(it.substring(7)) } }
        fun infos(): List<JSONObject> = objs("info_entities").ifEmpty { listOf(slot("pci", "pci_entity") to "LTE PCI", slot("nr_pci", "nr_pci_entity") to "5G PCI", slot("band", "band_entity") to "Band",
            slot("nr_band", "nr_band_entity") to "5G Band", slot("carrier_aggregation", "carrier_aggregation_entity") to "Carrier Agg.", slot("cell_id", "cell_id_entity") to "Cell-ID")
            .filter { it.first != null }.map { JSONObject().put("entity", it.first).put("label", it.second) } }
        fun shortThrottle(id: String) = id.substringAfter('.').let { o -> Regex("(?:therm|throttle)_(.+?)_level$", RegexOption.IGNORE_CASE).find(o)?.groupValues?.get(1) ?: o }.replace('_', ' ').uppercase()
        fun checkState(c: JSONObject): String { val raw = str(c.optString("entity")) ?: return "unknown"; val ok = M3.str(c, "ok_state") ?: "on"
            if (raw == ok) return "ok"; if (M3.str(c, "ok_state") == null && M3Router.linkState(raw, null) == "online") return "ok"; return "bad" }
        val warnAt = card.optDouble("temp_warn", 60.0); val hotAt = card.optDouble("temp_hot", 70.0)
        fun gradeT(v: Double) = if (v >= hotAt) "hot" else if (v >= warnAt) "warn" else "ok"

        lateinit var render: () -> Unit
        fun rebootTap() {
            if (phase == "running") return
            if (M3.bool(card, "confirm_reboot", true) && phase == "idle") { phase = "armed"; render()
                f.postDelayed({ if (phase == "armed") { phase = "idle"; render() } }, card.optLong("confirm_timeout", 4000)); return }
            phase = "running"; render()
            val act = card.optJSONObject("reboot_action") ?: allIds.firstOrNull { it.startsWith("button.") && (prefix == null || it.substring(7).startsWith("${prefix}_")) &&
                Regex("(?:^|_)(?:reboot|restart)(?:_[a-z0-9_]+)?$", RegexOption.IGNORE_CASE).containsMatchIn(it.substring(7)) }?.let {
                JSONObject().put("action", "call-service").put("service", "button.press").put("target", JSONObject().put("entity_id", it)) }
            act?.let { M3.run(p, it, null, card = card) }
            f.postDelayed({ if (phase == "running") { phase = "idle"; render() } }, 180_000)
        }
        fun chipView(icon: String?, label: String, color: Int?) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(11), 0, ctx.dpi(11), 0)
            background = M3.rounded(HaUi.alpha(0xFF808080.toInt(), 0.16f), 14f, ctx)
            icon?.let { addView(IconView(ctx, 14, false).apply { set(it, color ?: sec, false) }, LinearLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14)).apply { marginEnd = ctx.dpi(6) }) }
            addView(M3.text(ctx, 12f, 700, color?.let { M3.fill(it, 3.0) } ?: C.TEXT).apply { text = label })
            layoutParams = android.view.ViewGroup.LayoutParams(-2, ctx.dpi(28)) }
        fun label(t: String) = M3.text(ctx, 12f, 400, sec).apply { text = t; alpha = 0.6f }

        render = render@{
            f.removeAllViews()
            if (phase == "running") { val c = slot("connection", "entity")
                if (c != null && M3Router.linkState(p.state(c)?.state, p.state(c)?.attrs?.optString("device_class")) == "online" && phase == "running") { /* wartet auf Neustart */ } }
            val okC = M3.color(card.opt("ok_color")) ?: M3.OK; val warnC = M3.color(card.opt("warn_color")) ?: M3.SOLAR; val hotC = M3.color(card.opt("hot_color")) ?: M3.HEAT
            val accent = M3.color(card.opt("accent_color")) ?: C.PRIMARY
            val tRows = temps(); val thr = throttles(); val offenders = thr.filter { (num(it) ?: 0.0) > 0 }.map { shortThrottle(it) }
            var findings = tRows.count { num(it.optString("entity"))?.let { v -> gradeT(v) == "hot" } == true } + (if (offenders.isNotEmpty()) 1 else 0)
            findings += objs("check_entities").count { checkState(it) == "bad" }
            findings += infos().count { i -> M3.str(i, "warn_value")?.let { w -> str(i.optString("entity")) == w } == true }
            val verdict = if (findings == 0) okC else if (findings > 1) hotC else warnC
            val head = M3Header(ctx, 44, 16f, 22)
            head.bind(M3.str(card, "icon") ?: "mdi:stethoscope", accent, 10f, M3.str(card, "name") ?: M3.t(ctx, "router_diagnostics"),
                when (findings) { 0 -> M3.t(ctx, "router_diag_all_clear"); 1 -> M3.t(ctx, "router_diag_finding_one"); else -> M3.t(ctx, "router_diag_findings", "n" to findings) })
            head.icon.set(M3.str(card, "icon") ?: "mdi:stethoscope", accent, false)
            val vt = M3.tint(verdict, 12f); val vi = M3.ink(verdict, vt, 3.0)
            head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(vt, 14f, ctx)
                addView(IconView(ctx, 15, false).apply { set(if (findings == 0) "mdi:shield-check-outline" else "mdi:alert-outline", vi, false) })
                addView(M3.text(ctx, 12f, 700, vi).apply { text = if (findings == 0) M3.t(ctx, "router_diag_ok") else findings.toString() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) }) },
                LinearLayout.LayoutParams(-2, ctx.dpi(28)))
            f.add(head)
            val extras = M3Flow(ctx, ctx.dpi(6), ctx.dpi(6))
            if (M3.bool(card, "show_uptime", false)) str(slot("uptime", "uptime_entity"))?.let { extras.addView(chipView("mdi:clock-outline", it, null)) }
            if (M3.bool(card, "show_firmware", false)) str(slot("firmware", "firmware_entity"))?.let { extras.addView(chipView("mdi:chip", it, null)) }
            if (M3.bool(card, "show_clients", false)) str(slot("connected_devices", "connected_devices_entity"))?.let { extras.addView(chipView("mdi:devices", it, null)) }
            if (extras.childCount > 0) f.add(extras)
            // Temperaturen
            val readable = tRows.filter { num(it.optString("entity")) != null }
            if (M3.bool(card, "show_temperatures", true) && readable.isNotEmpty()) {
                f.add(label(M3.t(ctx, "router_temperatures")), M3.lp().apply { topMargin = ctx.dpi(2) })
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    readable.forEachIndexed { i, r -> val id = r.optString("entity"); val v = num(id)!!; val c = TEMP_COLORS.getValue(gradeT(v))
                        val max = r.optDouble("max", card.optDouble("temp_max", 85.0)); val share = (v / max).coerceIn(0.0, 1.0)
                        val tint = M3.tint(c, 15f)
                        val unit = p.state(id)?.attrs?.optString("unit_of_measurement")?.trim().orEmpty().let { u -> when { u.isEmpty() -> "°C"; Regex("^°?C$", RegexOption.IGNORE_CASE).matches(u) -> "°C"; Regex("^°?F$", RegexOption.IGNORE_CASE).matches(u) -> "°F"; else -> u } }
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(44); setPadding(ctx.dpi(9), 0, ctx.dpi(12), 0); background = M3.rounded(tint, 18f, ctx)
                            addView(FrameLayout(ctx).apply { background = M3.rounded(tint, 9f, ctx)
                                addView(IconView(ctx, 16, false).apply { set("mdi:thermometer", M3.ink(c, tint, 3.0), false) }, FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.CENTER)) },
                                LinearLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26)))
                            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                                addView(M3.text(ctx, 11f, 600).apply { text = M3.str(r, "name") ?: friendly(id); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                                addView(object : View(ctx) { val pt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                                    override fun onDraw(cv: android.graphics.Canvas) { val r2 = height / 2f; pt.color = HaUi.alpha(0xFF808080.toInt(), 0.22f)
                                        cv.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r2, r2, pt); pt.color = c
                                        cv.drawRoundRect(0f, 0f, (width * share).toFloat(), height.toFloat(), r2, r2, pt) } }, LinearLayout.LayoutParams(-1, ctx.dpi(4)).apply { topMargin = ctx.dpi(6) }) },
                                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                            addView(M3.text(ctx, 13f, 700, M3.ink(c, tint, 3.0)).apply { text = "${Math.round(v)} $unit"; fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                            setOnClickListener { M3DetailSheet.open(p, card, id) } }, M3.lp().apply { if (i > 0) topMargin = ctx.dpi(6) }) } })
            }
            // Drosselung
            if (M3.bool(card, "show_throttle", true) && thr.isNotEmpty()) f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply {
                addView(chipView(if (offenders.isNotEmpty()) "mdi:speedometer-slow" else "mdi:engine-outline",
                    if (offenders.isNotEmpty()) M3.t(ctx, "router_throttle_active", "names" to offenders.joinToString(", ")) else M3.t(ctx, "router_throttle_none", "names" to thr.joinToString("/") { shortThrottle(it) }),
                    if (offenders.isNotEmpty()) hotC else okC)) })
            // Zelle & Band
            val iRows = infos().filter { str(it.optString("entity")) != null }
            if (M3.bool(card, "show_info", true) && iRows.isNotEmpty()) {
                f.add(label(M3.t(ctx, "router_cell_and_band")), M3.lp().apply { topMargin = ctx.dpi(2) })
                f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), 0, if (ctx.resources.configuration.screenWidthDp < 380) 1 else 2, true).apply {
                    for (r in iRows) { val id = r.optString("entity"); val raw = str(id)!!; val warn = M3.str(r, "warn_value")?.let { raw == it } ?: M3Router.isWarn(raw)
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(11), ctx.dpi(9), ctx.dpi(11), ctx.dpi(9)); background = M3.rounded(HaUi.alpha(0xFF808080.toInt(), 0.13f), 15f, ctx)
                            addView(M3.text(ctx, 10f, 400, sec).apply { text = M3.str(r, "label") ?: friendly(id); alpha = 0.55f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(M3.text(ctx, 11f, 700, if (warn) M3.fill(warnC, 3.0) else C.TEXT).apply { text = M3Router.tidy(raw, card.optJSONObject("value_map")) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                            setOnClickListener { M3DetailSheet.open(p, card, id) } }) } })
            }
            // Prüfungen
            val checks = objs("check_entities")
            if (M3.bool(card, "show_checks", true) && checks.isNotEmpty()) {
                f.add(label(M3.t(ctx, "router_checks")), M3.lp().apply { topMargin = ctx.dpi(2) })
                f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), 0, if (ctx.resources.configuration.screenWidthDp < 380) 2 else 4, true).apply {
                    for (c in checks) { val s = checkState(c); val col = when (s) { "ok" -> okC; "bad" -> hotC; else -> M3Router.OFFLINE }; val id = c.optString("entity")
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(6), ctx.dpi(10), ctx.dpi(6), ctx.dpi(10))
                            background = M3.rounded(HaUi.alpha(0xFF808080.toInt(), 0.14f), 16f, ctx)
                            addView(FrameLayout(ctx).apply { background = M3.rounded(col, 9f, ctx)
                                addView(IconView(ctx, 16, false).apply { set(when (s) { "ok" -> "mdi:check"; "bad" -> "mdi:close"; else -> "mdi:help" }, 0xFF1C1C1C.toInt(), false) }, FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.CENTER)) },
                                LinearLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26)))
                            addView(M3.text(ctx, 10f, 600).apply { text = M3.str(c, "name") ?: friendly(id); gravity = Gravity.CENTER; maxLines = 2 }, M3.lp().apply { topMargin = ctx.dpi(6) })
                            setOnClickListener { M3DetailSheet.open(p, card, id) } }) } })
            }
            // Neustart
            if (M3.bool(card, "show_reboot", true)) {
                val armed = phase == "armed"; val bg = if (armed) hotC else M3.tint(hotC, 16f); val fg = if (armed) M3.on(hotC) else M3.ink(hotC, bg, 3.0)
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER; background = M3.rounded(bg, if (armed) 16f else 26f, ctx); if (phase == "running") alpha = 0.7f
                    addView(IconView(ctx, 20, false).apply { set("mdi:restart", fg, false) })
                    addView(M3.text(ctx, 15f, 700, fg).apply { text = M3.t(ctx, when (phase) { "running" -> "router_rebooting"; "armed" -> "router_reboot_confirm"; else -> "router_reboot" }) },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                    setOnClickListener { rebootTap() } }, LinearLayout.LayoutParams(-1, ctx.dpi(52)))
            }
        }

        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        val bound = HashSet<String>()
        fun bindAll() { val ids = temps().map { it.optString("entity") } + throttles() + infos().map { it.optString("entity") } + objs("check_entities").map { it.optString("entity") } +
            listOfNotNull(slot("connection", "entity"), slot("uptime", "uptime_entity"), slot("firmware", "firmware_entity"), slot("connected_devices", "connected_devices_entity"))
            for (id in ids.toSet()) { if (bound.add(id)) p.bind(id) { if (phase == "running") { val c = slot("connection", "entity")
                    if (c != null && M3Router.linkState(p.state(c)?.state, p.state(c)?.attrs?.optString("device_class")) == "online") phase = "idle" }; render() }
                if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } } }
        bindAll(); render()
        M3Router.ids(p) { ids -> if (M3.bool(card, "auto_discover", true)) allIds = ids
            if (M3.bool(card, "auto_discover", true)) { if (prefix == null) prefix = M3Router.guessPrefix(ids); found = M3Router.discover(ids, prefix) }
            bindAll(); render() }
        return f
    }
}
