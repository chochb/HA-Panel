package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-appliance-card (src/m3-appliance-card.ts + shared/appliance.ts + shared/info-chips.ts): Kopf mit Phase
 * (läuft: Restzeit 34/700 + „fertig um“, fertig: Pille „Fertig“, bereit: Pille mit Zustand), Blöcke nach `layout`:
 * Fortschritt (Welle, 20 hoch), Schieber (M3Wave 44, Strich 11), Auswahlen (Pillen 50/25, aktiv 15, ab 7 Optionen Liste),
 * Knöpfe (44/22, aktiv 13, Fläche 28 %), Chips (Pille 32 mit Rand bzw. Kachel). Zustandsregeln `states` (Text/Symbol/Farbe).
 */
object M3ApplianceCard : CardType {
    override val types = setOf("custom:m3-appliance-card")
    override val specs = mapOf("custom:m3-appliance-card" to """{"keys": ["accent_color", "accent_opacity", "active_fill", "animation", "attribute", "buttons", "buttons[]", "card_background", "card_version", "cards", "chip_style", "chips", "chips[]", "collapse_blocks", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "done_states", "entity", "finish_action", "finish_label", "fold_when_idle", "glass_background", "icon", "idle_states", "layout", "name", "name_wrap", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_on_start", "notify_service", "notify_start_message", "notify_time", "notify_title", "notify_weekday", "popup", "progress", "progress.color", "progress.done_at_full", "progress.label", "progress.percentage_entity", "progress.remaining_entity", "radius", "scroll_duration", "scroll_on_expand", "secondary_text_color", "selects", "selects[]", "shape_by_state", "show_end_time", "show_status_chip", "show_status_line", "sliders", "sliders[]", "states", "status_chip", "status_line", "tap_action", "text_color", "tile_appearance", "unavailable_style", "wave_style"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val DONE = listOf("end", "beenden", "finish", "finished")
    private val IDLE = listOf("none", "ready", "inactive", "off", "stop", "standby", "idle")
    private val PALETTE = listOf(M3.COOL, M3.DRY_AUTO, M3.SOLAR, M3.GRID, M3.LIGHT, M3.MEDIA, M3.COVER)
    private val TOGGLE = setOf("switch", "input_boolean", "light", "fan", "climate", "humidifier", "siren", "automation")
    private val STATELESS = setOf("button", "input_button", "script", "scene")

    fun remainingMinutes(raw: String?, attrs: JSONObject?, now: Long): Double? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val unit = attrs?.optString("unit_of_measurement")?.lowercase() ?: ""
        Regex("^(\\d+):([0-5]\\d)(?::([0-5]\\d))?$").find(s)?.let { m -> return m.groupValues[1].toDouble() * 60 + m.groupValues[2].toDouble() + (m.groupValues[3].toDoubleOrNull() ?: 0.0) / 60 }
        if (Regex("^-?[\\d.]+$").matches(s)) { val n = s.toDoubleOrNull() ?: return null; return Math.max(0.0, if (unit.startsWith("s")) n / 60 else if (unit.startsWith("h")) n * 60 else n) }
        if (attrs?.optString("device_class") == "timestamp" || Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(s))
            HaTime.parseMs(s)?.let { return Math.max(0.0, (it - now) / 60000.0) }
        return null
    }
    fun pretty(raw: String) = raw.replace(Regex("[_-]+"), " ").replace(Regex("\\s+"), " ").trim().replaceFirstChar { it.uppercase() }
    fun missing(s: String?) = s == null || s == "unavailable" || s == "unknown" || s == ""

    /** Info-Chips (shared/info-chips.ts): Pille 32 mit Rand in eigener Farbe bzw. Kachel (chip_style: tile). */
    fun infoChips(p: Panel, card: JSONObject, cs: List<JSONObject>, accent: Int? = null): View? { if (cs.isEmpty()) return null; val ctx = p.act
        val tiles = card.optString("chip_style") == "tile"
                    val flow = if (tiles) M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(140), 0, true) else M3Flow(ctx, ctx.dpi(8), ctx.dpi(8))
                    for (cc in cs) { if (cc.has("heading")) { flow.addView(M3.text(ctx, 12f, 600).apply { text = cc.optString("heading"); alpha = 0.7f; tag = M3Flow.FULL }); continue }
                        val id = M3.str(cc, "entity") ?: continue; val s = p.state(id) ?: continue; if (missing(s.state)) continue
                        val cr = cc.optJSONArray("states")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.opt("value")?.toString().equals(s.state, true) } }
                        val nm = M3.str(cc, "name") ?: s.attrs.optString("friendly_name")
                        val vt = if (cc.optBoolean("show_state", true)) cr?.let { M3.str(it, "label") } ?: (s.state.toDoubleOrNull()?.let { n -> val dec = s.state.substringAfter('.', "").length.coerceAtMost(2); java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = dec; maximumFractionDigits = dec }.format(n) + (s.attrs.optString("unit_of_measurement").ifEmpty { null }?.let { " $it" } ?: "") } ?: Ha.stateText(id, s)) else null
                        val text = M3.str(cc, "label") ?: listOfNotNull(nm.ifEmpty { null }, vt).joinToString(" ").ifEmpty { id }
                        val col = cr?.let { M3.color(it.opt("color")) } ?: M3.color(cc.opt("color")) ?: M3.color(card.opt("accent_color")) ?: accent ?: C.PRIMARY
                        val icon = cr?.let { M3.str(it, "icon") } ?: M3.str(cc, "icon") ?: Ha.icon(id, s)
                        val tap = cc.optJSONObject("tap_action")
                        if (tiles) flow.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(8), ctx.dpi(4), ctx.dpi(14), ctx.dpi(4)); minimumHeight = ctx.dpi(56)
                            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(HaUi.alpha(M3.surface, 0.55f)); setStroke(1, 0x40646464) }
                            val well = M3.tint(col, 20f); addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; background = M3.rounded(well, 20f, ctx); set(icon, M3.ink(col, well), false) }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginEnd = ctx.dpi(14) })
                            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(M3.text(ctx, 15f, 700).apply { this.text = nm.ifEmpty { id }; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); vt?.let { addView(M3.text(ctx, 13f, 400).apply { this.text = it; alpha = 0.7f; maxLines = 1 }) } })
                            setOnClickListener { M3.run(p, tap ?: JSONObject().put("action", "more-info"), id, card = card) } }, android.view.ViewGroup.LayoutParams(-1, -2))
                        else flow.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                            val bg = if (tap != null) M3.tint(col, 10f) else 0
                            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(15f); setColor(bg); if (tap == null) setStroke(ctx.dpi(1), HaUi.alpha(col, 0.4f)) }
                            (cr?.let { M3.str(it, "icon") } ?: M3.str(cc, "icon"))?.let { ic -> addView(IconView(ctx, 16, false).apply { set(ic, M3.fill(col), false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) }) }
                            addView(M3.text(ctx, 12f, 500).apply { this.text = text; maxLines = 1; setTextColor(M3.fill(col)) })
                            setOnClickListener { M3.run(p, tap ?: JSONObject().put("action", "more-info"), id, card = card) } }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(32)))
                    }
                    return if (flow.childCount > 0) flow else null }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val main = M3.str(card, "entity")
        val f = M3Frame(p, card)
        fun t(k: String) = M3.t(ctx, k)
        val tokens = HashMap<String, Int>()
        val layout = card.optJSONArray("layout")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("progress", "sliders", "selects", "buttons", "chips")
        fun objs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        val drag = HashMap<String, Double>()

        fun rule(raw: String): JSONObject? { val a = card.optJSONArray("states") ?: return null; val n = raw.toDoubleOrNull()
            for (i in 0 until a.length()) { val r = a.optJSONObject(i) ?: continue
                val v = r.opt("value"); if (v != null && v.toString().equals(raw, true)) return r
                if (n != null) { val above = r.optDouble("above", Double.NaN); val below = r.optDouble("below", Double.NaN)
                    if ((!above.isNaN() || !below.isNaN()) && (above.isNaN() || n > above) && (below.isNaN() || n < below)) return r } }
            return null }
        fun stateText(id: String?, raw: String): String { val st = id?.let { p.state(it) }
            raw.toDoubleOrNull()?.let { n -> val unit = st?.attrs?.optString("unit_of_measurement") ?: ""; val dec = Math.min(2, raw.split('.', ',').getOrNull(1)?.length ?: 0)
                val v = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = dec; maximumFractionDigits = dec }.format(n); return if (unit.isNotEmpty()) "$v $unit" else v }
            if (id != null && st != null && st.state == raw) { val tx = Ha.stateText(id, st); if (tx != raw) return tx }
            return pretty(raw) }
        fun progress(): Triple<Double?, Double?, Boolean>? { val pc = card.optJSONObject("progress") ?: return null
            val pct = M3.str(pc, "percentage_entity")?.let { p.state(it)?.state }?.takeIf { !missing(it) }?.toDoubleOrNull()?.coerceIn(0.0, 100.0)
            val rem = M3.str(pc, "remaining_entity")?.let { id -> p.state(id)?.takeIf { !missing(it.state) }?.let { remainingMinutes(it.state, it.attrs, System.currentTimeMillis()) } }
            return if (pct == null && rem == null) null else Triple(pct, rem, pct == null) }
        fun since(ms: Long, mk: String, hk: String): String { val m = Math.max(0, (System.currentTimeMillis() - ms) / 60000)
            return if (m < 60) t(mk).replace("{m}", m.toString()) else t(hk).replace("{h}", (m / 60).toString()) }
        fun dur(mins: Double): CharSequence { val r = Math.max(0, Math.round(mins).toInt()); val h = r / 60; val m = r % 60
            val tpl = if (h > 0) t("appliance_duration_hm") else t("appliance_duration_m"); val sb = android.text.SpannableStringBuilder()
            for (part in tpl.split(Regex("(?=\\{[hm]\\})|(?<=\\{[hm]\\})")).filter { it.isNotEmpty() }) when (part) {
                "{h}" -> sb.append(h.toString()); "{m}" -> sb.append(m.toString())
                else -> { val s0 = sb.length; sb.append(part); sb.setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpi(14)), s0, sb.length, 0); sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), s0, sb.length, 0) } }
            return sb }
        fun callSel(id: String, opt: String) { val dom = if (id.startsWith("input_select.")) "input_select" else "select"; p.call("$dom.select_option", JSONObject().put("entity_id", id), JSONObject().put("option", opt)) }
        fun defaultAction(dom: String) = when (dom) { "button", "input_button" -> JSONObject().put("action", "perform-action").put("perform_action", "$dom.press")
            "script", "scene" -> JSONObject().put("action", "perform-action").put("perform_action", "$dom.turn_on"); in TOGGLE -> JSONObject().put("action", "toggle"); else -> JSONObject().put("action", "more-info") }
        fun blockLabel(icon: String?, text: String, value: String? = null) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
            icon?.let { addView(IconView(ctx, 16, false).apply { set(it, HaUi.alpha(C.TEXT, 0.7f), false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) }) }
            addView(M3.text(ctx, 11f, 500).apply { this.text = text; alpha = 0.7f; maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
            value?.let { addView(M3.text(ctx, 13f, 700).apply { this.text = it }) } }

        lateinit var render: () -> Unit
        val wave = M3VacuumCard.WaveBar(ctx)
        val noChip = card.optBoolean("show_status_chip", true) == false
        val own = HashMap<String, String>()
        var ready = false
        render = render@{
            f.removeAllViews()
            val st = main?.let { p.state(it) }
            if (main != null && st == null) { f.add(M3.text(ctx, 13f, 400).apply { text = main; alpha = 0.6f }); return@render }
            val tile = main == null
            val raw = (M3.str(card, "attribute")?.let { st?.attrs?.opt(it)?.toString() } ?: st?.state ?: "")
            val unavailable = !tile && (raw == "unavailable" || raw == "unknown") && System.currentTimeMillis() - (st!!.lc * 1000).toLong() > 90_000
            // unavailable_style (m3-cards 2.19): dimmed (Standard), normal = volle Farbe, hidden = Karte weg
            val unStyle = card.optString("unavailable_style", "dimmed")
            f.visibility = if (unavailable && unStyle == "hidden") View.GONE else View.VISIBLE
            if (unavailable && unStyle == "hidden") return@render
            val idle = (card.optJSONArray("idle_states")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: IDLE).any { it.equals(raw, true) }
            val pr = if (idle) null else progress()
            // progress.done_at_full: false = bei 100 % entscheidet der Zustand (m3-cards 2.18, WashData-Schätzung)
            val doneByPr = card.optJSONObject("progress")?.optBoolean("done_at_full", true) != false && pr != null && (pr.first ?: 0.0) >= 100 && (pr.second == null || pr.second!! <= 2)
            var r = rule(raw)
            if (doneByPr) card.optJSONArray("states")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("value").lowercase() in DONE } }?.let { r = it }
            val done = (card.optJSONArray("done_states")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: DONE).any { it.equals(raw, true) }
            val phase = when { tile -> "running"; unavailable || idle -> "ready"; done || doneByPr -> "done"; else -> "running" }
            val accent = M3.color(card.opt("accent_color")) ?: r?.let { M3.color(it.opt("color")) } ?: C.PRIMARY
            val name = M3.str(card, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: t("appliance_default_name")
            val subtitle = if (tile) "" else if (unavailable) t("appliance_unavailable") else r?.let { M3.str(it, "label") } ?: if (raw == "none") t("appliance_idle") else stateText(main, raw)
            val head = M3Header(ctx)
            val sub = when { phase == "done" && !unavailable -> since(((st?.attrs?.optString("finished_at")?.let { HaTime.parseMs(it) }) ?: (st!!.lc * 1000).toLong()), "appliance_done_since_m", "appliance_done_since_h")
                phase == "ready" -> st?.let { since((it.lc * 1000).toLong(), "appliance_since_m", "appliance_since_h") } ?: ""; else -> subtitle }
            // show_status_line / status_line (2.20, #183): Zeile weglassen oder eigener Text (auch Vorlage), in jeder Phase
            val line = if (card.optBoolean("show_status_line", true) == false) "" else own["status_line"]?.ifEmpty { null } ?: sub
            head.bind(r?.let { M3.str(it, "icon") } ?: M3.str(card, "icon") ?: "mdi:washing-machine", accent, 20f, name, line, wrap = M3.bool(card, "name_wrap", false))
            val pillBg = M3.tint(accent, 20f)
            fun pill(icon: String, text: String, neutral: Boolean = false) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(8), 0, ctx.dpi(10), 0)
                val bg = if (neutral) M3.tint(C.TEXT, 10f) else pillBg; val fg = if (neutral) C.TEXT else M3.ink(accent, pillBg); background = M3.rounded(bg, 15f, ctx)
                addView(IconView(ctx, 15, false).apply { set(icon, fg, false) }, LinearLayout.LayoutParams(ctx.dpi(15), ctx.dpi(15)).apply { marginEnd = ctx.dpi(4) })
                addView(M3.text(ctx, 12f, 700, fg).apply { this.text = text; maxLines = 1 }) }
            when (phase) {
                "running" -> pr?.second?.let { rem -> head.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    addView(M3.text(ctx, 34f, 700).apply { text = dur(rem); includeFontPadding = false })
                    val remSt = card.optJSONObject("progress")?.let { M3.str(it, "remaining_entity") }?.let { p.state(it) }
                    val end = if (card.optBoolean("show_end_time", true)) remSt?.let { remainingMinutes(it.state, it.attrs, System.currentTimeMillis()) }?.let { System.currentTimeMillis() + (it * 60000).toLong() } else null
                    addView(M3.text(ctx, 10f, 400).apply { alpha = 0.7f; text = end?.let { e -> t("appliance_done_at").replace("{time}", M3.hm(e, card, ctx)) } ?: t("appliance_remaining") }) }) }
                // show_status_chip / status_chip (2.20, #184): Pille weglassen oder eigener Text (auch Vorlage)
                "done" -> if (noChip) Unit else head.right.addView(pill("mdi:check", own["status_chip"]?.ifEmpty { null } ?: t("appliance_done")), LinearLayout.LayoutParams(-2, ctx.dpi(30)))
                else -> if (noChip) Unit else head.right.addView(pill(if (unavailable) "mdi:lan-disconnect" else "mdi:power-standby", own["status_chip"]?.ifEmpty { null } ?: subtitle, unavailable), LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            }
            // ohne tap_action: eigenes popup, falls konfiguriert, sonst Details
            val ta = card.optJSONObject("tap_action") ?: if (card.optJSONObject("popup")?.has("content") == true) JSONObject().put("action", "popup") else if (tile) null else JSONObject().put("action", "more-info")
            if (ta != null) head.setOnClickListener { M3.run(p, ta, main, card = card) }
            f.add(head)
            if (phase == "done") card.optJSONObject("finish_action")?.let { fa ->
                val bg = M3.tint(accent, 18f)
                f.add(M3Button(ctx, 11f, 22f) { M3.run(p, fa, main, card = card) }.apply { bind(bg, M3.ink(accent, bg), "mdi:basket-check-outline", M3.str(card, "finish_label") ?: t("appliance_emptied")); label.textSize = 15f; label.typeface = Theme.typeface(600) },
                    LinearLayout.LayoutParams(-1, ctx.dpi(52))) }
            for (block in layout) when (block) {
                "progress" -> if (pr != null && phase == "running") { val pc = card.optJSONObject("progress")!!
                    val col = M3.color(pc.opt("color")) ?: accent
                    (wave.parent as? android.view.ViewGroup)?.removeView(wave)
                    wave.value = ((pr.first ?: 35.0) / 100).toFloat(); wave.color = col; wave.amp = if (card.optString("wave_style", "wavy") == "flat") 0f else 2.4f
                    wave.stroke = 10f; wave.running = card.optString("animation", "auto") != "off" && (pr.first ?: 0.0) < 100; wave.invalidate()
                    val pctTxt = pr.first?.let { "${Math.round(it)} %" }
                    if (pc.has("label") || pc.has("icon")) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(blockLabel(M3.str(pc, "icon"), M3.str(pc, "label") ?: t("appliance_progress"), pctTxt)); addView(wave, LinearLayout.LayoutParams(-1, ctx.dpi(20)).apply { topMargin = ctx.dpi(6) }) })
                    else f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; addView(wave, LinearLayout.LayoutParams(0, ctx.dpi(20), 1f))
                        pctTxt?.let { addView(M3.text(ctx, 15f, 700).apply { text = it }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) }) } })
                }
                "sliders" -> for (sc in objs("sliders")) { val id = M3.str(sc, "entity") ?: continue; val s = p.state(id) ?: continue; if (missing(s.state)) continue
                    val min = sc.optDouble("min", s.attrs.optDouble("min", 0.0)); val max = sc.optDouble("max", s.attrs.optDouble("max", 100.0)); val step = sc.optDouble("step", s.attrs.optDouble("step", 1.0))
                    if (max <= min) continue
                    val v = drag[id] ?: s.state.toDoubleOrNull() ?: min
                    val unit = M3.str(sc, "unit") ?: s.attrs.optString("unit_of_measurement")
                    fun fmt(x: Double) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (step < 1) 1 else 0 }.format(x) + if (unit.isNotEmpty()) " $unit" else ""
                    val lbl = blockLabel(M3.str(sc, "icon"), M3.str(sc, "label") ?: s.attrs.optString("friendly_name").ifEmpty { id }, fmt(v))
                    val col = M3.color(sc.opt("color")) ?: accent
                    val sl = M3Wave(ctx) { fr -> val nv = (Math.round((min + fr * (max - min)) / step) * step).coerceIn(min, max); drag[id] = nv
                        val dom = id.substringBefore('.'); p.call("$dom.set_value", JSONObject().put("entity_id", id), JSONObject().put("value", nv)); f.postDelayed({ drag.remove(id) }, 2500) }.apply {
                        this.accent = col; track = HaUi.alpha(C.TEXT, 0.12f); heightDp = 44f; stroke = 11f; handleH = 26f; wavy = card.optString("wave_style", "wavy") != "flat"
                        animate = card.optString("animation", "auto") != "off"; set(((v - min) / (max - min)).toFloat(), true) }
                    sl.onMove = { fr -> ((lbl.getChildAt(lbl.childCount - 1)) as? android.widget.TextView)?.text = fmt((Math.round((min + fr * (max - min)) / step) * step).coerceIn(min, max)) }
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(lbl); addView(sl, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(4) }) })
                }
                "selects" -> objs("selects").forEachIndexed { i, sc -> val id = M3.str(sc, "entity") ?: return@forEachIndexed; val s = p.state(id) ?: return@forEachIndexed
                    val all = s.attrs.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                    val only = sc.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                    val opts = if (only != null) all.filter { it in only } else all; if (opts.isEmpty()) return@forEachIndexed
                    val label = M3.str(sc, "label") ?: s.attrs.optString("friendly_name").ifEmpty { id }
                    val col = M3.color(sc.opt("color")) ?: PALETTE[i % PALETTE.size]
                    val dis = missing(s.state)
                    fun nameFor(o: String) = sc.optJSONObject("names")?.let { M3.str(it, o) } ?: stateText(id, o).takeIf { s.state == o } ?: pretty(o)
                    val style = if (sc.optString("style") == "dropdown" || opts.size > 6) "dropdown" else sc.optString("style", "icon_label")
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(blockLabel(M3.str(sc, "icon"), label))
                        if (style == "dropdown") addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), 0, ctx.dpi(12), 0); background = M3.rounded(M3.tint(C.TEXT, 7f), 25f, ctx)
                            addView(M3.text(ctx, 14f, 600).apply { text = if (dis) "—" else nameFor(s.state); maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(IconView(ctx, 20, false).apply { set("mdi:chevron-down", C.TEXT, false) })
                            setOnClickListener { if (dis) return@setOnClickListener; val d = M3SheetDialog(p, card, label)
                                for (o in opts) d.content.addView(M3.text(ctx, 15f, if (o == s.state) 700 else 400).apply { text = nameFor(o); gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), 0, ctx.dpi(16), 0)
                                    background = M3.rounded(if (o == s.state) M3.tint(col, 20f) else M3.tint(C.TEXT, 5f), 14f, ctx); setOnClickListener { d.dismiss(); callSel(id, o) } }, LinearLayout.LayoutParams(-1, ctx.dpi(48)).apply { topMargin = ctx.dpi(6) })
                                d.footerAction(t("vacuum_reset_cancel"), false) { d.dismiss() }; d.show() } }, LinearLayout.LayoutParams(-1, ctx.dpi(50)).apply { topMargin = ctx.dpi(6) })
                        else addView(M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(72), 0, true).apply { for (o in opts) { val on = s.state == o; val bg = if (on) col else M3.tint(col, 8f)
                            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(bg, if (on) 15f else 25f, ctx)
                                val ic = sc.optJSONObject("icons")?.let { M3.str(it, o) }; val fg = if (on) M3.on(col) else C.TEXT
                                if (ic != null && style == "icon_label") addView(IconView(ctx, 16, false).apply { set(ic, fg, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { bottomMargin = ctx.dpi(2) })
                                addView(M3.text(ctx, 12f, if (on) 700 else 500, fg).apply { text = nameFor(o); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                                alpha = if (dis) 0.4f else 1f; minimumHeight = ctx.dpi(50)
                                setOnClickListener { if (!dis) callSel(id, o) } }, android.view.ViewGroup.LayoutParams(-1, ctx.dpi(50))) } }, M3.lp().apply { topMargin = ctx.dpi(6) }) })
                }
                "buttons" -> { val bs = objs("buttons"); if (bs.isNotEmpty()) f.add(LinearLayout(ctx).apply { bs.forEachIndexed { i, bc ->
                    val id = M3.str(bc, "entity"); val action = bc.optJSONObject("tap_action"); if (id == null && action == null) return@forEachIndexed
                    val dom = id?.substringBefore('.') ?: ""; val s = id?.let { p.state(it) }
                    val miss = id != null && (s == null || (if (dom in STATELESS) s.state == "unavailable" else missing(s.state)))
                    val on = dom in TOGGLE && s?.state in setOf("on", "open", "heat", "cool", "auto", "playing")
                    val col = M3.color(bc.opt("color")) ?: PALETTE[i % PALETTE.size]; val tint = M3.tint(col, 28f)
                    val nm = M3.str(bc, "name") ?: s?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id?.let { pretty(it.substringAfter('.')) } ?: ""
                    addView(M3Button(ctx, if (on) 13f else 22f, 13f) { if (!miss) M3.run(p, action ?: defaultAction(dom), id, card = card) }.apply {
                        bind(if (on) col else tint, if (on) M3.on(col) else M3.ink(col, tint, 4.5), M3.str(bc, "icon"), nm.ifEmpty { null }, 18f); label.textSize = 13f; label.typeface = Theme.typeface(600)
                        setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); alpha = if (miss) 0.4f else 1f }, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f).apply { if (childCount > 0) marginStart = ctx.dpi(6) }) } }) }
                "chips" -> infoChips(p, card, objs("chips"))?.let { f.add(it) }
            }
            f.alpha = if (unavailable && unStyle != "normal") 0.5f else 1f
        }
        val ids = (listOfNotNull(main) + listOfNotNull(card.optJSONObject("progress")?.let { M3.str(it, "percentage_entity") }, card.optJSONObject("progress")?.let { M3.str(it, "remaining_entity") }) +
            listOf("sliders", "selects", "buttons", "chips").flatMap { k -> objs(k).mapNotNull { M3.str(it, "entity") } }).toSet()
        for (id in ids) { p.bind(id) { f.post { render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; render(); f.postDelayed(this, 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        for (k in listOf("status_line", "status_chip")) M3.str(card, k)?.let { tpl ->
            if (!TemplateText.isTemplate(tpl)) own[k] = tpl
            else Templates.render(p, tpl, Templates.mushVars(card, main)) { r -> own[k] = r.trim(); if (ready) f.post { render() } } }
        ready = true
        render()
        return f
    }
}
