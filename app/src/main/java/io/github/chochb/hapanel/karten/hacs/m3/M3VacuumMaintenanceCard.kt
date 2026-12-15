package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-vacuum-maintenance-card (src/m3-vacuum-maintenance-card.ts + shared/vacuum-reminders.ts): Kopf (Akzent Solar,
 * „N fällig“-Chip 30/15), Verschleißteile (Zeile 52/17, Fläche 5 %, Symbolfeld 30/11, Balken 5/3, Werte in h),
 * Erinnerungen (alle N Läufe/Stunden über input_number), Station (Kacheln 11/18, aktiv 11 %), Summen (Kacheln 11/16,
 * Wert 17/700, Bezeichnung 9) und optional Einstellungen (Pillen 34/17). Teile/Schalter/Summen per Gerätesuche.
 */
object M3VacuumMaintenanceCard : CardType {
    override val types = setOf("custom:m3-vacuum-maintenance-card")
    override val specs = mapOf("custom:m3-vacuum-maintenance-card" to """{"keys": ["accent_color", "accent_opacity", "alert_below", "animation", "card_background", "card_version", "collapse_blocks", "collapse_memory", "collapse_state_entity", "collapsible", "consumables", "corners", "default_collapsed", "detail_mode", "detail_options", "entity", "fold_when_idle", "glass_background", "icon", "name", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "radius", "reminders", "scroll_duration", "scroll_on_expand", "secondary_text_color", "show_reset", "show_settings", "show_station", "show_stats", "tap_action", "text_color", "warn_below"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val MAX_HOURS = mapOf("main_brush" to 300.0, "side_brush" to 200.0, "filter" to 150.0, "sensor" to 30.0, "strainer" to 150.0, "maintenance_brush" to 300.0)
    private val ICONS = mapOf("main_brush" to "mdi:brush", "side_brush" to "mdi:broom", "filter" to "mdi:air-filter", "sensor" to "mdi:eye-outline",
        "strainer" to "mdi:filter-outline", "maintenance_brush" to "mdi:spray-bottle")

    class Reminder(val cfg: JSONObject, val hours: Boolean, val meter: Double, val remaining: Double?, val progress: Double, val due: Boolean, val ack: Boolean)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val vac = M3.str(card, "entity") ?: return null
        val f = M3Frame(p, card)
        var found = M3VacuumCard.Found()
        val tokens = HashMap<String, Int>()
        fun t(k: String) = M3.t(ctx, k)
        fun num(id: String?) = id?.let { p.state(it)?.state?.toDoubleOrNull() }
        fun n0(v: Double) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 0 }.format(v)
        val accent = M3.color(card.opt("accent_color")) ?: M3.SOLAR
        fun tone(fr: Double?, h: Double) = when { h <= 0 -> "alert"; fr == null -> "ok"; fr <= card.optDouble("alert_below", 10.0) / 100 -> "alert"; fr <= card.optDouble("warn_below", 25.0) / 100 -> "warn"; else -> "ok" }
        fun toneColor(tn: String) = when (tn) { "alert" -> M3.HEAT; "warn" -> M3.SOLAR; else -> M3.OK }

        data class Part(val key: String, val entity: String, val cfg: JSONObject?)
        fun parts(): List<Part> {
            val conf = card.optJSONArray("consumables")
            if (conf != null && conf.length() > 0) return (0 until conf.length()).mapNotNull { conf.optJSONObject(it) }.mapNotNull { c ->
                val key = M3.str(c, "key") ?: M3.str(c, "entity") ?: ""; val e = M3.str(c, "entity") ?: M3.str(c, "key")?.let { found.consumables[it] }
                e?.takeIf { p.state(it) != null }?.let { Part(key, it, c) } }
            return found.consumables.map { (k, e) -> Part(k, e, null) }
        }
        fun frac(pt: Part, h: Double): Double? { val max = pt.cfg?.optDouble("max_hours", Double.NaN)?.takeIf { !it.isNaN() } ?: MAX_HOURS[pt.key]
            return if (max == null || max <= 0) null else (h / max).coerceIn(0.0, 1.0) }
        fun reminders(): List<Reminder> {
            val a = card.optJSONArray("reminders") ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { c ->
                val hours = c.optDouble("every_hours", 0.0) > 0; val every = if (hours) c.optDouble("every_hours") else c.optDouble("every_runs", 0.0)
                if (every <= 0) return@mapNotNull null
                val meter = num(if (hours) found.totals["total_time"] else found.totals["total_count"]) ?: return@mapNotNull null
                val mark = num(M3.str(c, "counter_entity"))
                if (mark == null) Reminder(c, hours, meter, null, Math.min(1.0, (meter % every) / every), !hours && Math.floor(meter) > 0 && Math.floor(meter) % every == 0.0, false)
                else { val since = meter - mark; Reminder(c, hours, meter, every - since, (since / every).coerceIn(0.0, 1.0), since >= every, true) } }
        }
        fun ack(r: Reminder) { M3.str(r.cfg, "counter_entity")?.let { p.call("input_number.set_value", JSONObject().put("entity_id", it), JSONObject().put("value", Math.floor(r.meter))) } }
        fun label(text: String) = M3.text(ctx, 11f, 600).apply { this.text = text; alpha = 0.55f }
        fun bar(fr: Double, col: Int) = object : View(ctx) {
            val pnt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: android.graphics.Canvas) { val r = ctx.dpf(3f); val h = height.toFloat()
                pnt.color = HaUi.alpha(C.TEXT, 0.10f); c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, pnt)
                pnt.color = col; c.drawRoundRect(0f, 0f, Math.max(ctx.dpf(5f), (fr * width).toFloat()), h, r, r, pnt) } }
        fun rowBtn(icon: String, enabled: Boolean, onClick: () -> Unit) = M3Button(ctx, 15f, null) { if (enabled) onClick() }.apply {
            bind(M3.tint(C.TEXT, 8f), C.TEXT, icon, null, 18f); alpha = if (enabled) 1f else 0.38f }
        fun row(icon: String, col: Int, name: String, fr: Double?, right: List<View>, onClick: (() -> Unit)?) = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); minimumHeight = ctx.dpi(52)
            background = M3.rounded(M3.tint(C.TEXT, 5f), 17f, ctx)
            val bg = M3.tint(col, 16f)
            addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; background = M3.rounded(bg, 11f, ctx); set(icon, M3.ink(col, bg), false) }, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(M3.text(ctx, 12f, 600).apply { text = name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                if (fr != null) addView(bar(fr, col), LinearLayout.LayoutParams(-1, ctx.dpi(5)).apply { topMargin = ctx.dpi(5) }) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10); marginEnd = ctx.dpi(10) })
            for ((i, v) in right.withIndex()) addView(v, (v.layoutParams as? LinearLayout.LayoutParams) ?: LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = ctx.dpi(10) })
            onClick?.let { c -> setOnClickListener { c() } } }

        lateinit var render: () -> Unit
        render = render@{
            f.removeAllViews()
            if (p.state(vac) == null) { f.add(M3.text(ctx, 13f, 400).apply { text = vac; alpha = 0.6f }); return@render }
            val ps = parts(); val rs = reminders()
            val due = ps.count { pt -> num(pt.entity)?.let { h -> tone(frac(pt, h), h) != "ok" } == true } + rs.count { it.due }
            val head = M3Header(ctx)
            head.bind(M3.str(card, "icon") ?: "mdi:robot-vacuum", accent, 14f, M3.str(card, "name") ?: t("vacuum_maint_title"),
                when (due) { 0 -> t("vacuum_maint_all_ok"); 1 -> t("vacuum_maint_due_one"); else -> t("vacuum_maint_due_many").replace("{n}", due.toString()) })
            if (due > 0) { val bg = M3.tint(accent, 16f)
                head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(bg, 15f, ctx)
                    addView(IconView(ctx, 16, false).apply { set("mdi:alert-outline", M3.ink(accent, bg), false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(4) })
                    addView(M3.text(ctx, 12f, 700, M3.ink(accent, bg)).apply { text = due.toString() }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30))) }
            head.setOnClickListener { M3DetailSheet.open(p, card, vac) }
            f.add(head)
            // Teile
            if (ps.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                for (pt in ps) { val h = num(pt.entity) ?: continue; val fr = frac(pt, h); val col = toneColor(tone(fr, h))
                    val nm = pt.cfg?.let { M3.str(it, "name") } ?: t("vacuum_part_${pt.key}").takeIf { it != "vacuum_part_${pt.key}" } ?: p.state(pt.entity)?.attrs?.optString("friendly_name") ?: pt.entity
                    val right = ArrayList<View>()
                    right += M3.text(ctx, 12f, 700, M3.ink(col, M3.tint(C.TEXT, 5f))).apply { text = if (h <= 0) t("vacuum_part_overdue") else "${n0(h)} h" }
                    if (M3.bool(card, "show_reset", false)) { val btn = found.resets[pt.key]
                        right += rowBtn("mdi:restart", btn != null) {
                            val dlg = M3SheetDialog(p, card, t("vacuum_reset_confirm").replace("{part}", nm)); dlg.content.addView(dlg.text(t("vacuum_reset_confirm_body")))
                            dlg.footerAction(t("vacuum_reset_cancel"), false) { dlg.dismiss() }
                            dlg.footerAction(t("vacuum_reset"), true) { dlg.dismiss(); p.call("button.press", JSONObject().put("entity_id", btn), JSONObject()) }; dlg.show()
                        }.apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = ctx.dpi(10) } } }
                    addView(row(pt.cfg?.let { M3.str(it, "icon") } ?: ICONS[pt.key] ?: "mdi:wrench-outline", col, nm, fr, right) { M3DetailSheet.open(p, card, pt.entity) },
                        LinearLayout.LayoutParams(-1, -2).apply { if (childCount > 0) topMargin = ctx.dpi(6) }) } })
            // Erinnerungen
            if (rs.isNotEmpty()) {
                f.add(label(t("vacuum_reminders")))
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    for (r in rs.sortedByDescending { it.due }) { val col = if (r.due) M3.HEAT else M3.OK; val right = ArrayList<View>()
                        if (r.ack && r.due) right += M3Button(ctx, 15f, null) { ack(r) }.apply { bind(accent, M3.on(accent), null, t("vacuum_reminder_done")); label.textSize = 11f; label.typeface = Theme.typeface(700)
                            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); layoutParams = LinearLayout.LayoutParams(-2, ctx.dpi(30)) }
                        else { val every = if (r.hours) r.cfg.optDouble("every_hours") else r.cfg.optDouble("every_runs")
                            val v = when { r.due -> t("vacuum_reminder_due"); r.remaining != null -> t(if (r.hours) "vacuum_reminder_in_hours" else "vacuum_reminder_in_runs").replace("{n}", n0(Math.abs(r.remaining)))
                                else -> t(if (r.hours) "vacuum_reminder_every_hours" else "vacuum_reminder_every_runs").replace("{n}", n0(every)) }
                            right += M3.text(ctx, 12f, 700, M3.ink(col, M3.tint(C.TEXT, 5f))).apply { text = v }
                            if (r.ack) right += rowBtn("mdi:restart", true) { ack(r) }.apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = ctx.dpi(10) } } }
                        addView(row(M3.str(r.cfg, "icon") ?: "mdi:calendar-refresh-outline", col, M3.str(r.cfg, "name") ?: "", r.progress, right, null),
                            LinearLayout.LayoutParams(-1, -2).apply { if (childCount > 0) topMargin = ctx.dpi(6) }) } })
            }
            // Station
            if (M3.bool(card, "show_station", true)) {
                val tiles = listOf(Triple("dust_emptying", "mdi:weather-windy", "vacuum_station_dust_emptying"), Triple("mop_washing", "mdi:washing-machine", "vacuum_station_mop_washing"),
                    Triple("mop_drying", "mdi:hair-dryer-outline", "vacuum_station_mop_drying")).mapNotNull { (k, ic, lb) -> found.switches[k]?.let { Triple(it, ic, lb) } }
                if (tiles.isNotEmpty()) { f.add(label(t("vacuum_station")))
                    f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), ctx.dpi(90), 0, true).apply { for ((e, ic, lb) in tiles) { val on = p.state(e)?.state == "on"
                        val bg = if (on) M3.tint(accent, 11f) else M3.tint(C.TEXT, 6f)
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(11), ctx.dpi(11), ctx.dpi(11), ctx.dpi(11))
                            background = M3.rounded(bg, if (on) 11f else 18f, ctx)
                            val ib = HaUi.alpha(if (on) M3.ink(accent, bg) else C.TEXT, 0.14f)
                            addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; background = M3.rounded(ib, if (on) 9f else 15f, ctx); set(ic, if (on) M3.ink(accent, bg) else C.TEXT, false) }, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)))
                            addView(M3.text(ctx, 10f, 600, if (on) M3.ink(accent, bg) else C.TEXT).apply { text = t(lb); gravity = Gravity.CENTER }, M3.lp().apply { topMargin = ctx.dpi(6) })
                            setOnClickListener { p.call("switch.${if (on) "turn_off" else "turn_on"}", JSONObject().put("entity_id", e), JSONObject()) } }) } }) }
            }
            // Summen
            if (M3.bool(card, "show_stats", true)) {
                val stats = listOfNotNull(num(found.totals["total_time"])?.let { Triple(n0(it), "h", "vacuum_total_time") }, num(found.totals["total_area"])?.let { Triple(n0(it), "m²", "vacuum_total_area") },
                    num(found.totals["total_count"])?.let { Triple(n0(it), "", "vacuum_total_count") })
                if (stats.isNotEmpty()) { f.add(label(t("vacuum_total")))
                    f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), ctx.dpi(80), 0, true).apply { for ((v, u, lb) in stats)
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(11), ctx.dpi(11), ctx.dpi(11), ctx.dpi(11)); background = M3.rounded(M3.tint(C.TEXT, 5f), 16f, ctx)
                            addView(M3.text(ctx, 17f, 700).apply { val sb = android.text.SpannableStringBuilder(v); if (u.isNotEmpty()) { val s0 = sb.length; sb.append(" $u")
                                sb.setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpi(11)), s0, sb.length, 0); sb.setSpan(android.text.style.ForegroundColorSpan(HaUi.alpha(C.TEXT, 0.55f)), s0, sb.length, 0) }; text = sb })
                            addView(M3.text(ctx, 9f, 400).apply { text = t(lb); alpha = 0.45f }) }) }) }
            }
            // Einstellungen
            if (M3.bool(card, "show_settings", false)) {
                val rows = listOfNotNull(found.childLock?.let { it to "vacuum_child_lock" }, found.dnd?.let { it to "vacuum_dnd" })
                if (rows.isNotEmpty() || found.volume != null) { f.add(label(t("vacuum_settings")))
                    f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply {
                        for ((e, lb) in rows) { val on = p.state(e)?.state == "on"
                            addView(M3Button(ctx, if (on) 11f else 17f, null) { p.call("switch.toggle", JSONObject().put("entity_id", e), JSONObject()) }.apply {
                                bind(if (on) M3.tint(accent, 16f) else M3.tint(C.TEXT, 7f), C.TEXT, null, t(lb)); label.textSize = 11f; label.typeface = Theme.typeface(600)
                                setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(34))) }
                        found.volume?.let { vol -> addView(M3Button(ctx, 17f, null) { M3DetailSheet.open(p, card, vol) }.apply {
                            bind(M3.tint(C.TEXT, 7f), C.TEXT, null, "${t("vacuum_volume")}: ${n0(num(vol) ?: 0.0)}"); label.textSize = 11f; label.typeface = Theme.typeface(600)
                            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0) }, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(34))) } }) }
            }
        }
        fun watchAll() {
            val ids = found.all() + vac + (card.optJSONArray("reminders")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> M3.str(o, "counter_entity") } } } ?: emptyList()) +
                (card.optJSONArray("consumables")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> M3.str(o, "entity") } } } ?: emptyList())
            for (id in ids.toSet()) if (id !in tokens) { tokens[id] = -1; p.bind(id) { f.post { render() } }
                if (p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
        }
        M3NasCard.registry(p) { reg -> if (reg != null) { found = M3VacuumCard.discover(reg, vac, p); watchAll(); render() } }
        watchAll(); render()
        return f
    }
}
