package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-solar-battery-card (src/m3-solar-battery-card.ts, shared/solar-battery.ts): Balkonspeicher. Kopf 44 + Phasen-Pille 30,
 * Ladestand 32/700 + gespeicherte kWh, Prognose „voll um/reicht bis“, Balken 14 (Reserve/Limit-Marker), Fluss Solar → Akku → Haus
 * (Kacheln R18, Symbol 28, Wert 17/700), MPPT-Säulen 44, weitere Akkus, Chips 28.
 * 2.20 (#176): layout row | tile (min 160) | pill wie die Müllkarte, expand_on_tap öffnet die volle Karte, Tipp auf den Kopf faltet zurück.
 */
object M3SolarBatteryCard : CardType {
    override val types = setOf("custom:m3-solar-battery-card")
    override val specs = mapOf("custom:m3-solar-battery-card" to """{"keys": ["animation", "batteries", "battery_color", "battery_power", "battery_tap_action", "capacity_kwh", "card_background", "card_version", "charge_limit", "charge_power", "chips", "corners", "detail_mode", "detail_options", "discharge_power", "expand_on_tap", "flow_tint_opacity", "glass_background", "hide_mppt_without_sun", "house_color", "icon", "idle_threshold_w", "invert", "kw_threshold", "layout", "mode", "mppt", "name", "output_power", "output_tap_action", "radius", "reserve", "secondary_text_color", "show_bar", "show_flow", "show_forecast", "show_mppt", "soc", "solar_color", "solar_power", "solar_tap_action", "subtitle", "tap_action", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = when (card.optString("layout")) { "tile" -> SectionGrid.LP(6, 0); "pill" -> SectionGrid.LP(4, 0); else -> SectionGrid.LP(12, 0) }
    override fun minSize(card: JSONObject) = when (card.optString("layout")) { "tile", "pill" -> SectionGrid.LP(3, 0); else -> SectionGrid.LP(6, 0) }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val socId = M3.str(card, "soc") ?: return null
        val f = M3Frame(p, card)
        val solarC = M3.color(card.opt("solar_color")) ?: M3.SOLAR; val batC = M3.color(card.opt("battery_color")) ?: M3.OK; val houseC = M3.color(card.opt("house_color")) ?: M3.GRID
        val idle = card.optDouble("idle_threshold_w", 10.0).let { if (it >= 0) it else 10.0 }
        val kwT = card.optDouble("kw_threshold", 1000.0).let { if (it > 0) it else 1000.0 }
        fun readNum(v: Any?): Double? = when (v) { is Number -> v.toDouble(); is String -> v.trim().toDoubleOrNull() ?: p.state(v)?.state?.toDoubleOrNull(); else -> null }
        fun readPower(id: String?): Double? { val st = id?.let { p.state(it) } ?: return null; val v = st.state.toDoubleOrNull() ?: return null
            return v * when (M3.unit(st).lowercase()) { "kw" -> 1000.0; "mw" -> 1e6; else -> 1.0 } }
        fun power(w: Double, signed: Boolean = false): String { val sign = if (signed && w > 0.5) "+" else if (signed && w < -0.5) "−" else ""; val a = Math.abs(w)
            return if (a >= kwT) sign + java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = 2; maximumFractionDigits = 2 }.format(a / 1000) + " kW"
            else sign + java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 0 }.format(Math.round(a)) + " W" }
        fun nf(v: Double, d: Int) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = d; maximumFractionDigits = d }.format(v)
        fun act(a: JSONObject?, id: String?) { if (a != null) M3.run(p, a, id, card = card) else id?.let { M3DetailSheet.open(p, card, it) } }
        val mppt = M3.objs(card.optJSONArray("mppt")).filter { it.optString("entity").isNotEmpty() }
        val extras = M3.objs(card.optJSONArray("batteries")).filter { it.optString("soc").isNotEmpty() }
        val chips = M3.objs(card.optJSONArray("chips"))

        val header = M3Header(ctx, 44, 16f, 24)
        header.name.textSize = 15f; header.name.typeface = Theme.typeface(500)
        val pillTxt = M3.text(ctx, 14f, 600); val pillIcon = IconView(ctx, 16, false)
        val pill = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            addView(pillIcon); addView(pillTxt, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }
        header.right.addView(pill, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
        header.setOnClickListener { act(card.optJSONObject("tap_action"), socId) }
        f.add(header)
        val socTxt = M3.text(ctx, 32f, 700).apply { includeFontPadding = false }
        val stored = M3.text(ctx, 12f, 400).apply { alpha = 0.7f }
        val fcMain = M3.text(ctx, 14f, 700).apply { gravity = Gravity.END }; val fcRate = M3.text(ctx, 12f, 400).apply { alpha = 0.7f; gravity = Gravity.END }
        f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(socTxt); addView(stored, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(4) }) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; addView(fcMain); addView(fcRate) }) })
        val barFill = View(ctx); val barFillBg = GradientDrawable().apply { cornerRadius = ctx.dpf(7f) }; barFill.background = barFillBg
        val mk1 = View(ctx).apply { background = M3.rounded(0xFFFFFFFF.toInt(), 2f, ctx) }; val mk2 = View(ctx).apply { background = M3.rounded(0xFFFFFFFF.toInt(), 2f, ctx) }
        val bar = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 8f), 7f, ctx); clipToOutline = true
            addView(barFill, FrameLayout.LayoutParams(0, -1)); addView(mk1, FrameLayout.LayoutParams(ctx.dpi(2), -1).apply { topMargin = ctx.dpi(2); bottomMargin = ctx.dpi(2) })
            addView(mk2, FrameLayout.LayoutParams(ctx.dpi(2), -1).apply { topMargin = ctx.dpi(2); bottomMargin = ctx.dpi(2) }) }
        val bl = M3.text(ctx, 11f, 400).apply { alpha = 0.7f }; val br = M3.text(ctx, 11f, 400).apply { alpha = 0.7f; gravity = Gravity.END }
        val barBlock = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(bar, LinearLayout.LayoutParams(-1, ctx.dpi(14)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; addView(bl, LinearLayout.LayoutParams(0, -2, 1f)); addView(br) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4) }) }
        if (M3.bool(card, "show_bar", true)) f.add(barBlock)
        val flow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        if (M3.bool(card, "show_flow", true)) f.add(flow)
        val mpptBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (M3.bool(card, "show_mppt", true)) f.add(mpptBox)
        val extrasBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }; f.add(extrasBox)
        val chipsBox = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8)); f.add(chipsBox)
        val layout = card.optString("layout").takeIf { it in setOf("row", "tile", "pill") } ?: "full"
        var showFull = false
        val statics = (0 until f.childCount).map { f.getChildAt(it) }.filter { it !== flow && it !== mpptBox && it !== extrasBox && it !== chipsBox }
        val fullKids = (0 until f.childCount).map { f.getChildAt(it) }
        val compact = LinearLayout(ctx)
        f.add(compact); (compact.layoutParams as LinearLayout.LayoutParams).topMargin = 0
        val fullRadius = f.radii[0]; val pad0 = f.paddingTop
        var pillShape = false

        fun render() {
            val reserve = (readNum(card.opt("reserve")) ?: 0.0).coerceIn(0.0, 100.0)
            val limit = (readNum(card.opt("charge_limit")) ?: 100.0).coerceIn(0.0, 100.0)
            val mainSoc = readNum(socId)
            var cap: Double? = card.optDouble("capacity_kwh").takeIf { !it.isNaN() && it > 0 }
            var soc = mainSoc
            if (extras.isNotEmpty()) {
                val all = (listOf(mainSoc to cap) + extras.map { readNum(it.optString("soc")) to it.optDouble("capacity_kwh").takeIf { c -> !c.isNaN() && c > 0 } }).filter { it.first != null && it.second != null }
                if (mainSoc == null) { soc = null; cap = null } else if (all.isNotEmpty()) { val c = all.sumOf { it.second!! }; soc = all.sumOf { it.first!! * it.second!! } / c; cap = c }
            }
            soc = soc?.coerceIn(0.0, 100.0)
            val net: Double? = M3.str(card, "battery_power")?.let { readPower(it)?.let { v -> if (M3.bool(card, "invert", false)) -v else v } }
                ?: run { val ch = readPower(M3.str(card, "charge_power")); val di = readPower(M3.str(card, "discharge_power")); if (ch == null && di == null) null else Math.abs(ch ?: 0.0) - Math.abs(di ?: 0.0) }
            val dis = net != null && net < -idle
            val phase = when { !dis && soc != null && soc >= limit -> "full"; net == null -> "idle"; net > idle -> "charging"; dis -> "discharging"; else -> "idle" }
            val statusC = when (phase) { "charging", "full" -> batC; "discharging" -> houseC; else -> C.TEXT }
            // Kopf
            val modeSt = M3.str(card, "mode")?.let { p.state(it) }
            val modeTxt = modeSt?.takeIf { it.state != "unavailable" && it.state != "unknown" }?.let { Ha.stateText(M3.str(card, "mode")!!, it) }
            val capC = card.optDouble("capacity_kwh").takeIf { !it.isNaN() && it > 0 }?.let { c -> if (extras.isNotEmpty()) c + extras.sumOf { it.optDouble("capacity_kwh", 0.0) } else c }
            val sub = listOfNotNull(modeTxt ?: M3.str(card, "subtitle"), capC?.let { "${nf(it, 2)} kWh" }).joinToString(" · ")
            val icon = M3.str(card, "icon") ?: if (soc == null) (if (phase == "charging") "mdi:battery-charging" else "mdi:home-battery-outline") else {
                val st = (Math.round(soc / 10) * 10).toInt()
                if (phase == "charging") (if (st >= 100) "mdi:battery-charging-100" else if (st <= 0) "mdi:battery-charging-outline" else "mdi:battery-charging-$st")
                else if (st >= 100) "mdi:battery" else if (st <= 0) "mdi:battery-outline" else "mdi:battery-$st" }
            header.bind(icon, batC, 18f, M3.str(card, "name") ?: M3.t(ctx, "sb_default_name"), sub)
            header.sub.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
            val pbg = M3.tint(statusC, 20f); pill.background = M3.rounded(pbg, 15f, ctx)
            pillIcon.set(when (phase) { "charging" -> "mdi:lightning-bolt"; "discharging" -> "mdi:home-lightning-bolt-outline"; "full" -> "mdi:check"; else -> "mdi:pause" }, M3.ink(statusC, pbg, 4.5), false)
            pillTxt.setTextColor(M3.ink(statusC, pbg, 4.5)); pillTxt.text = M3.t(ctx, when (phase) { "charging" -> "sb_charging"; "discharging" -> "sb_supplying"; "full" -> "sb_full"; else -> "sb_ready" })
            // Hero
            socTxt.setTextColor(M3.ink(batC, M3.surface, 3.0))
            socTxt.text = if (soc == null) "–" else android.text.SpannableStringBuilder("${Math.round(soc)}").apply { val s0 = length; append(" %"); setSpan(android.text.style.AbsoluteSizeSpan(16, true), s0, length, 0) }
            val st = if (soc != null && cap != null) soc / 100 * cap else null
            stored.visibility = if (st != null) View.VISIBLE else View.GONE; stored.text = M3.t(ctx, "sb_stored").replace("{kwh}", nf(st ?: 0.0, 2))
            var fc: String? = null
            if (M3.bool(card, "show_forecast", true) && soc != null && net != null && cap != null && (phase == "charging" || phase == "discharging")) {
                val full = phase == "charging"; val pc = if (full) limit - soc else soc - reserve; val w = Math.abs(net)
                if (pc > 0 && w > 0) { val h = pc / 100 * cap * 1000 / w
                    fc = if (h > 24) M3.t(ctx, if (full) "sb_full_beyond" else "sb_lasts_beyond") else {
                        val step = 5 * 60_000L; val at = Math.round((System.currentTimeMillis() + h * 3_600_000) / step) * step
                        M3.t(ctx, if (full) "sb_full_at" else "sb_lasts_until").replace("{time}", java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, I18n.locale).format(java.util.Date(at))) } }
            }
            val moving = net != null && Math.abs(net) > idle && (phase == "charging" || phase == "discharging")
            fcMain.text = fc ?: ""; fcMain.visibility = if (fc != null) View.VISIBLE else View.GONE
            fcRate.text = if (moving) M3.t(ctx, if (phase == "charging") "sb_charging_with" else "sb_discharging_with").replace("{power}", power(Math.abs(net!!))) else ""
            fcRate.visibility = if (moving) View.VISIBLE else View.GONE
            // Balken
            barFillBg.setColor(M3.fill(batC))
            bar.post { val w = bar.width
                barFill.layoutParams = (barFill.layoutParams as FrameLayout.LayoutParams).apply { width = ((soc ?: 0.0) / 100 * w).toInt() }
                mk1.visibility = if (reserve > 0) View.VISIBLE else View.GONE; mk2.visibility = if (limit < 100) View.VISIBLE else View.GONE
                (mk1.layoutParams as FrameLayout.LayoutParams).leftMargin = (reserve / 100 * w).toInt() - ctx.dpi(1)
                (mk2.layoutParams as FrameLayout.LayoutParams).leftMargin = (limit / 100 * w).toInt() - ctx.dpi(1); bar.requestLayout() }
            bl.text = if (reserve > 0) M3.t(ctx, "sb_reserve").replace("{n}", nf(reserve, 0)) else "0 %"
            br.text = if (limit < 100) M3.t(ctx, "sb_limit").replace("{n}", nf(limit, 0)) else "100 %"
            // Fluss
            val readings = mppt.mapIndexed { i, m -> val w = readPower(m.optString("entity")); val max = m.optDouble("max_watts", 500.0).let { if (it > 0) it else 500.0 }
                Triple(m, M3.str(m, "name") ?: "PV${i + 1}", w) to (if (w == null) 0.0 else (w / max).coerceIn(0.0, 1.0)) }
            flow.removeAllViews()
            class T(val key: String, val icon: String, val c: Int, val w: Double?, val signed: Boolean, val lbl: String, val dim: Boolean, val ent: String?, val a: JSONObject?)
            val tiles = ArrayList<T>()
            val hasSolar = M3.str(card, "solar_power") != null || readings.isNotEmpty()
            val solar = if (M3.str(card, "solar_power") != null) readPower(M3.str(card, "solar_power")) else readings.mapNotNull { it.first.third }.takeIf { it.isNotEmpty() }?.sum()
            if (hasSolar) tiles += T("solar", "mdi:solar-power-variant", solarC, solar, false, M3.t(ctx, "sb_solar"), solar == null || solar <= idle, M3.str(card, "solar_power") ?: mppt.firstOrNull()?.optString("entity"), card.optJSONObject("solar_tap_action"))
            if (M3.str(card, "battery_power") != null || M3.str(card, "charge_power") != null || M3.str(card, "discharge_power") != null)
                tiles += T("battery", if (phase == "charging") "mdi:battery-charging" else "mdi:battery", batC, net, phase == "charging" || phase == "discharging",
                    M3.t(ctx, when (phase) { "charging" -> "sb_charge"; "discharging" -> "sb_discharge"; else -> "sb_idle" }), false,
                    M3.str(card, "battery_power") ?: (if (phase == "discharging") M3.str(card, "discharge_power") else M3.str(card, "charge_power")) ?: M3.str(card, "charge_power") ?: M3.str(card, "discharge_power"), card.optJSONObject("battery_tap_action"))
            val out = readPower(M3.str(card, "output_power"))
            if (M3.str(card, "output_power") != null) tiles += T("house", "mdi:home-lightning-bolt-outline", houseC, out, false, M3.t(ctx, if (out != null && out < -idle) "sb_from_house" else "sb_house"), false, M3.str(card, "output_power"), card.optJSONObject("output_tap_action"))
            tiles.forEachIndexed { i, t ->
                if (i > 0) {
                    val prev = tiles[i - 1]
                    val dir = if (t.key == "house") (if (out == null) 0 else if (out > idle) 1 else if (out < -idle) -1 else 0) else if (prev.key == "solar" && t.key == "battery" && solar != null && solar > idle) 1 else 0
                    val dc = if (t.key == "house") houseC else solarC
                    flow.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                        if (dir == 0) addView(View(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 25f), 1f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(8), ctx.dpi(2)))
                        else addView(IconView(ctx, 14, false).apply { set(if (dir > 0) "mdi:chevron-right" else "mdi:chevron-left", M3.ink(dc, M3.surface, 3.0), false) })
                    }, LinearLayout.LayoutParams(ctx.dpi(14), -1))
                }
                val bg = M3.tint(t.c, card.optDouble("flow_tint_opacity", 14.0).toFloat()); val ibg = M3.tint(t.c, 24f)
                flow.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = M3.rounded(bg, 18f, ctx); setPadding(ctx.dpi(10), ctx.dpi(12), ctx.dpi(10), ctx.dpi(12)); if (t.dim) alpha = 0.55f
                    addView(FrameLayout(ctx).apply { background = M3.rounded(ibg, 10f, ctx); addView(IconView(ctx, 15, false).apply { gravity = Gravity.CENTER; set(t.icon, M3.ink(t.c, ibg, 3.0), false) }, FrameLayout.LayoutParams(-1, -1)) },
                        LinearLayout.LayoutParams(ctx.dpi(28), ctx.dpi(28)).apply { bottomMargin = ctx.dpi(8) })
                    val txt = t.w?.let { power(if (t.signed) it else Math.abs(it), t.signed) }
                    addView(M3.text(ctx, 17f, 700, M3.ink(t.c, bg, 4.5)).apply { text = if (txt == null) "–" else android.text.SpannableStringBuilder(txt.substringBeforeLast(' ')).apply { val s0 = length; append(" " + txt.substringAfterLast(' ')); setSpan(android.text.style.AbsoluteSizeSpan(11, true), s0, length, 0) } })
                    addView(M3.text(ctx, 10f, 400).apply { alpha = 0.7f; text = t.lbl }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) })
                    setOnClickListener { act(t.a, t.ent) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            flow.visibility = if (tiles.isEmpty()) View.GONE else View.VISIBLE
            // MPPT
            mpptBox.removeAllViews()
            val noSun = readings.all { (it.first.third ?: 0.0) <= 0 }
            if (readings.isNotEmpty() && !(noSun && M3.bool(card, "hide_mppt_without_sun", false))) {
                val peak = readings.filter { (it.first.third ?: 0.0) > 0 }.maxByOrNull { it.first.third!! }
                mpptBox.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(M3.text(ctx, 13f, 500).apply { text = M3.t(ctx, "sb_inputs") }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(M3.text(ctx, 11f, 400).apply { alpha = 0.7f; text = peak?.let { M3.t(ctx, "sb_peak").replace("{name}", it.first.second).replace("{power}", power(it.first.third!!)) } ?: M3.t(ctx, "sb_no_sun") }) })
                mpptBox.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    readings.forEachIndexed { i, (r, fill) -> addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        val fv = View(ctx).apply { background = M3.rounded(solarC, 0f, ctx) }
                        addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 8f), 12f, ctx); clipToOutline = true
                            addView(fv, FrameLayout.LayoutParams(-1, (ctx.dpi(44) * fill).toInt(), Gravity.BOTTOM)) }, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { bottomMargin = ctx.dpi(4) })
                        addView(M3.text(ctx, 12f, 600).apply { text = r.third?.let { power(it) } ?: "–" })
                        addView(M3.text(ctx, 10f, 400).apply { alpha = 0.7f; text = r.second })
                        setOnClickListener { act(r.first.optJSONObject("tap_action"), r.first.optString("entity")) }
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(8) }) } }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
            }
            mpptBox.visibility = if (mpptBox.childCount > 0) View.VISIBLE else View.GONE
            // Weitere Akkus
            extrasBox.removeAllViews()
            if (extras.isNotEmpty()) {
                extrasBox.addView(M3.text(ctx, 13f, 500).apply { text = M3.t(ctx, "sb_batteries") })
                extras.forEachIndexed { i, b -> val s = readNum(b.optString("soc"))
                    val nm = M3.str(b, "name") ?: p.state(b.optString("soc"))?.let { M3.name(JSONObject(), b.optString("soc"), it) } ?: "${M3.t(ctx, "sb_battery")} ${i + 2}"
                    extrasBox.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(M3.text(ctx, 13f, 400).apply { text = nm }, LinearLayout.LayoutParams(ctx.dpi(110), -2))
                        addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 8f), 4f, ctx); clipToOutline = true
                            addView(View(ctx).apply { background = M3.rounded(batC, 4f, ctx) }, FrameLayout.LayoutParams(0, -1)) }.also { fr -> fr.post { fr.getChildAt(0).layoutParams.width = ((s ?: 0.0).coerceIn(0.0, 100.0) / 100 * fr.width).toInt(); fr.requestLayout() } },
                            LinearLayout.LayoutParams(0, ctx.dpi(8), 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                        addView(M3.text(ctx, 13f, 600).apply { text = s?.let { "${Math.round(it)} %" } ?: "–" })
                        setOnClickListener { act(b.optJSONObject("tap_action"), b.optString("soc")) }
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
                }
            }
            extrasBox.visibility = if (extrasBox.childCount > 0) View.VISIBLE else View.GONE
            // Chips
            chipsBox.removeAllViews()
            chips.forEach { ch ->
                val e = M3.str(ch, "entity")
                val txt = if (ch.has("template")) listOfNotNull(M3.str(ch, "name"), ch.optString("template")).joinToString(" ") else if (e == null) null else {
                    val st0 = p.state(e); val nm = M3.str(ch, "name") ?: st0?.let { M3.name(JSONObject(), e, it) }
                    val v = if (st0 == null || st0.state == "unavailable" || st0.state == "unknown") "–" else st0.state.toDoubleOrNull()?.let { n ->
                        val dec = Math.min(2, st0.state.substringAfter('.', "").length); val u = M3.str(ch, "unit") ?: M3.unit(st0)
                        nf(n, dec) + (if (u.isNotEmpty()) " $u" else "") } ?: Ha.stateText(e, st0)
                    listOfNotNull(nm, v).joinToString(" ") }
                if (txt == null) return@forEach
                chipsBox.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(M3.tint(C.TEXT, 7f), 14f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                    minimumHeight = ctx.dpi(28)
                    M3.str(ch, "icon")?.let { addView(IconView(ctx, 16, false).apply { set(it, M3.color(ch.opt("color"))?.let { c -> M3.ink(c, M3.surface, 3.0) } ?: C.TEXT, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) }) }
                    addView(M3.text(ctx, 13f, 400).apply { text = txt })
                    if (e != null || ch.has("tap_action")) setOnClickListener { act(ch.optJSONObject("tap_action"), e) } })
            }
            chipsBox.visibility = if (chipsBox.childCount > 0) View.VISIBLE else View.GONE
            // Kompakt (#176)
            val small = layout != "full" && !showFull
            if (layout != "full") { if (small) fullKids.forEach { it.visibility = View.GONE } else statics.forEach { it.visibility = View.VISIBLE } }
            compact.visibility = if (small) View.VISIBLE else View.GONE
            val wantPill = small && layout == "pill"
            if (wantPill != pillShape) { pillShape = wantPill; f.setCorner(if (wantPill) ctx.dpf(999f) else fullRadius)
                if (!f.grouped) { if (wantPill) f.setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(18), ctx.dpi(6)) else f.setPadding(pad0, pad0, pad0, pad0) } }
            if (small) {
                compact.removeAllViews()
                val socT = if (soc == null) "–" else "${Math.round(soc)} %"
                val status = if (moving) fcRate.text.toString() else pillTxt.text.toString()
                val pIcon = when (phase) { "charging" -> "mdi:lightning-bolt"; "discharging" -> "mdi:home-lightning-bolt-outline"; "full" -> "mdi:check"; else -> "mdi:pause" }
                val well = M3.tint(batC, 20f); val socC = M3.ink(batC, M3.surface, 3.0)
                fun squircle(sz: Int, r: Float, isz: Int) = FrameLayout(ctx).apply { background = M3.rounded(well, r, ctx)
                    addView(IconView(ctx, isz, false).apply { gravity = Gravity.CENTER; set(icon, M3.ink(batC, well, 3.0), false) }, FrameLayout.LayoutParams(-1, -1)) }
                when (layout) {
                    "row" -> { compact.orientation = LinearLayout.HORIZONTAL; compact.gravity = Gravity.CENTER_VERTICAL
                        compact.addView(squircle(44, 16f, 24), LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                        compact.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 16f, 700).apply { text = M3.str(card, "name") ?: M3.t(ctx, "sb_default_name"); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                            addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = if (st != null) "$socT · ${nf(st, 2)} kWh" else socT; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14); marginEnd = ctx.dpi(14) })
                        val pb = M3.tint(statusC, 20f); val pf = M3.ink(statusC, pb, 4.5)
                        compact.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(pb, 15f, ctx)
                            addView(IconView(ctx, 16, false).apply { set(pIcon, pf, false) })
                            addView(M3.text(ctx, 14f, 600, pf).apply { text = status; maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
                    }
                    "tile" -> { compact.orientation = LinearLayout.VERTICAL; compact.gravity = Gravity.NO_GRAVITY; compact.minimumHeight = ctx.dpi(160) - 2 * pad0
                        compact.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                            addView(squircle(44, 16f, 24), LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44))); addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f))
                            addView(IconView(ctx, 22, false).apply { set(pIcon, M3.ink(statusC, M3.surface, 3.0), false) }) })
                        compact.addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
                        compact.addView(M3.text(ctx, 40f, 700, socC).apply { includeFontPadding = false
                            text = if (soc == null) "–" else android.text.SpannableStringBuilder("${Math.round(soc)}").apply { val s0 = length; append(" %"); setSpan(android.text.style.AbsoluteSizeSpan(18, true), s0, length, 0) } })
                        compact.addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = status; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    }
                    else -> { compact.orientation = LinearLayout.HORIZONTAL; compact.gravity = Gravity.CENTER_VERTICAL
                        compact.addView(squircle(36, 18f, 20), LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                        compact.addView(M3.text(ctx, 15f, 700, socC).apply { text = socT; maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                    }
                }
            }
        }
        compact.setOnClickListener { if (M3.bool(card, "expand_on_tap", false)) { f.morph { showFull = true; render() } } else act(card.optJSONObject("tap_action"), socId) }
        header.setOnClickListener { if (showFull) { f.morph { showFull = false; render() } } else act(card.optJSONObject("tap_action"), socId) }
        render()
        val ids = (listOf(socId) + listOf("reserve", "charge_limit", "battery_power", "charge_power", "discharge_power", "output_power", "solar_power", "mode").mapNotNull { (card.opt(it) as? String)?.takeIf { s -> s.contains('.') } } +
            mppt.map { it.optString("entity") } + extras.map { it.optString("soc") } + chips.mapNotNull { M3.str(it, "entity") }).distinct()
        ids.forEach { p.bind(it) { render() } }
        return f
    }
}
