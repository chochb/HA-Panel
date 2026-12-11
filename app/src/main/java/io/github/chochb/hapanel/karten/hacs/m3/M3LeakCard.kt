package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-leak-card (src/m3-leak-card.ts): Wassermelder. Banner (Polster 13, Radius 22, Tönung 14 %, Symbol 48/17) mit „Alles
 * trocken“ / „Sensor meldet sich nicht“ / Alarm (Fläche 20 %, Puls, Titel 17). Alarm: Knopf Absperren 56 (+ Quittieren 56).
 * Zeilen 52/18 (Abstand 6, Symbol 32/12) mit Name 12/600, „gemeldet vor …“ 10, Akku 13/700, Status 11/700.
 * Auto: binary_sensor moisture + Akku-Geschwister am Gerät (Vorlage). Zuletzt gesehen = letzte Änderung (last_reported fehlt lokal).
 */
object M3LeakCard : CardType {
    override val types = setOf("custom:m3-leak-card")
    override val specs = mapOf("custom:m3-leak-card" to """{"keys": ["accent_color", "ack_entity", "alarm_color", "animation", "auto_discover", "battery_critical", "battery_warn", "card_background", "card_version", "collapse_ok", "confirm_shutoff", "corners", "detail_mode", "exclude_entities", "exclude_label", "glass_background", "icon", "include_area", "include_label", "last_test_entity", "max_visible", "name", "name_strip", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "radius", "secondary_text_color", "sensors", "siren_entity", "stale_check", "stale_color", "stale_hours", "test_interval_days", "text_color", "valve_entity"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val STRIP = listOf(" Feuchte$", " Water Leak$", " Moisture$", " Wassermelder$", " Leak$")
    private val RULES = listOf(Regex("sp(ü|ue)le|k(ü|ue)che|kitchen|sink", RegexOption.IGNORE_CASE) to "mdi:silverware-fork-knife",
        Regex("wasch|washing|laundry", RegexOption.IGNORE_CASE) to "mdi:washing-machine", Regex("heiz|boiler|heating|furnace", RegexOption.IGNORE_CASE) to "mdi:fire",
        Regex("dusche|shower|bad|bath", RegexOption.IGNORE_CASE) to "mdi:shower", Regex("toilette|wc|toilet", RegexOption.IGNORE_CASE) to "mdi:toilet",
        Regex("keller|basement", RegexOption.IGNORE_CASE) to "mdi:home-floor-b", Regex("sp(ü|ue)lmaschine|dishwasher", RegexOption.IGNORE_CASE) to "mdi:dishwasher")
    class Sensor(val id: String, val name: String?, val icon: String?, val battery: String?)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("accent_color")) ?: M3.OK
        val alarmC = M3.HEAT; val staleC = M3.SOLAR
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        val manual = M3.objs(card.optJSONArray("sensors")).mapNotNull { o -> M3.str(o, "entity")?.let { Sensor(it, M3.str(o, "name"), M3.str(o, "icon"), M3.str(o, "battery_entity")) } }
        var discovered: List<Sensor> = emptyList()
        var expanded = false; var showAll = false; var armShutoff = false; var shutoffDone = false
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: STRIP
        fun stripName(n: String): String { var o = n; for (pt in strip) o = try { o.replace(Regex(pt, RegexOption.IGNORE_CASE), "") } catch (_: Exception) { o }; return o.trim().ifEmpty { n } }
        fun sensors() = if (manual.isNotEmpty()) manual else discovered
        fun since(t: Long?, kind: String): String { if (t == null || t <= 0) return "—"
            val m = Math.max(0L, (System.currentTimeMillis() - t) / 60000)
            return if (m < 60) M3.t(ctx, "leak_${kind}_minutes", "n" to m) else if (m / 60 < 24) M3.t(ctx, "leak_${kind}_hours", "n" to m / 60) else M3.t(ctx, "leak_${kind}_days", "n" to m / 1440) }
        val pulses = ArrayList<ValueAnimator>()

        lateinit var render: () -> Unit
        render = {
            pulses.forEach { it.cancel() }; pulses.clear()
            f.removeAllViews()
            val now = System.currentTimeMillis()
            val staleMs = card.optDouble("stale_hours", 24.0) * 3600_000
            val check = card.optString("stale_check", "proof")
            class R(val s: Sensor, val name: String, val icon: String, val state: String, val seen: Long?, val changed: Long?, val bat: Int?)
            val rows = sensors().map { s ->
                val st = p.state(s.id)
                val name = s.name ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: s.id
                val icon = s.icon ?: RULES.firstOrNull { it.first.containsMatchIn(name) }?.second ?: "mdi:water-outline"
                val seen = listOfNotNull(st?.lc, s.battery?.let { p.state(it) }?.takeIf { it.state != "unavailable" && it.state != "unknown" }?.lc).maxOrNull()?.let { (it * 1000).toLong() }?.takeIf { it > 0 }
                val state = when { st == null || st.state == "unavailable" -> "unavailable"; st.state == "on" -> "wet"
                    else -> { val quiet = seen != null && now - seen > staleMs; if (check == "activity" && quiet) "stale" else "dry" } }
                R(s, name, icon, state, seen, st?.let { (it.lc * 1000).toLong() }, s.battery?.let { p.state(it)?.state?.toDoubleOrNull()?.let { v -> Math.round(v).toInt() } })
            }.sortedBy { when (it.state) { "wet" -> 0; "dry" -> 2; else -> 1 } }
            val state = when { rows.any { it.state == "wet" } -> "alarm"; rows.any { it.state == "stale" || it.state == "unavailable" } -> "stale"; else -> "ok" }
            val bannerC = when (state) { "alarm" -> alarmC; "stale" -> staleC; else -> accent }
            val wet = rows.filter { it.state == "wet" }; val staleRows = rows.filter { it.state == "stale" || it.state == "unavailable" }
            val (bIcon, title, sub) = when (state) {
                "alarm" -> Triple("mdi:water-alert", M3.t(ctx, "leak_alarm_title"),
                    if (wet.size == 1) "${wet[0].name} — ${M3.t(ctx, "leak_alarm_since", "t" to since(wet[0].changed, "dur"))}" else M3.t(ctx, "leak_alarm_multi", "n" to wet.size))
                "stale" -> { val s = staleRows.firstOrNull()
                    Triple("mdi:shield-alert", M3.t(ctx, "leak_stale_title"), s?.let { M3.t(ctx, "leak_stale_sub", "name" to it.name, "t" to since(if (it.state == "stale") it.seen else it.changed, "dur")) } ?: "") }
                else -> Triple(M3.str(card, "icon") ?: "mdi:shield-check", M3.t(ctx, "leak_ok_title"),
                    M3.t(ctx, "leak_ok_sub", "n" to rows.size, "t" to (rows.mapNotNull { it.seen }.maxOrNull()?.let { since(it, "since") } ?: "—")))
            }
            val surf = M3.surface
            val bannerBg = M3.mix(surf, bannerC, if (state == "alarm") 0.20f else 0.14f)
            val iconBg = M3.mix(surf, bannerC, 0.22f)
            val bIconV = FrameLayout(ctx).apply { background = M3.rounded(iconBg, 17f, ctx)
                addView(IconView(ctx, 26, false).apply { gravity = Gravity.CENTER; set(bIcon, M3.ink(bannerC, iconBg, 3.0), false) }, FrameLayout.LayoutParams(-1, -1)) }
            if (state == "alarm") pulses += ValueAnimator.ofFloat(0f, 1f).apply { duration = 1400; repeatCount = ValueAnimator.INFINITE
                addUpdateListener { val k = Math.sin(Math.PI * (it.animatedValue as Float)).toFloat(); bIconV.scaleX = 1f + 0.12f * k; bIconV.scaleY = 1f + 0.12f * k; bIconV.alpha = 1f - 0.3f * k }; start() }
            val banner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(bannerBg, 22f, ctx)
                setPadding(ctx.dpi(13), ctx.dpi(13), ctx.dpi(13), ctx.dpi(13))
                addView(bIconV, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, if (state == "alarm") 17f else 15f, 700, if (state == "alarm") M3.ink(alarmC, bannerBg, 4.5) else C.TEXT).apply { text = title })
                    addView(M3.text(ctx, 12f, 400, C.TEXT).apply { text = sub; alpha = 0.7f }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) }) }
            if (state == "ok") {
                val right = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val days = card.optInt("test_interval_days", 0); val lt = M3.str(card, "last_test_entity")
                if (days > 0 && lt != null) p.state(lt)?.state?.let { WeatherMoreInfo.parseIso(it.replace(' ', 'T'))?.time }?.let { ts ->
                    if (now - ts > days * 86_400_000L) { val bg = M3.mix(surf, staleC, 0.18f)
                        right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                            addView(IconView(ctx, 16, false).apply { set("mdi:test-tube", M3.ink(staleC, bg, 4.5), false) })
                            addView(M3.text(ctx, 12f, 600, M3.ink(staleC, bg, 4.5)).apply { text = M3.t(ctx, "leak_test_due") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
                            setOnClickListener { p.call("input_datetime.set_datetime", JSONObject().put("entity_id", lt), JSONObject().put("datetime", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()))) } },
                            LinearLayout.LayoutParams(-2, ctx.dpi(30))) } }
                M3.str(card, "valve_entity")?.let { v -> p.state(v)?.let { vs -> val open = vs.state == "open" || vs.state == "on"
                    val c = if (open) 0xFF6BA7DC.toInt() else staleC; val bg = M3.mix(surf, c, 0.2f)
                    right.addView(M3.text(ctx, 13f, 600, if (open) c else M3.ink(c, bg, 4.5)).apply { text = M3.t(ctx, if (open) "leak_valve_open" else "leak_valve_closed"); gravity = Gravity.CENTER
                        background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); setOnClickListener { M3DetailSheet.open(p, card, v) } },
                        LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { if (right.childCount > 0) marginStart = ctx.dpi(6) }) } }
                if (right.childCount > 0) banner.addView(right, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
            }
            f.add(banner)
            if (state == "alarm") {
                val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                val valve = M3.str(card, "valve_entity")
                if (valve != null) {
                    val vs = p.state(valve)?.state
                    val done = shutoffDone || vs == "closed" || vs == "off"
                    val fill = if (done) 0xFF81C784.toInt() else if (armShutoff) M3.mix(alarmC, 0xFF000000.toInt(), 0.3f) else alarmC
                    bar.addView(M3Button(ctx, if (done) 16f else 28f) {
                        if (card.optBoolean("confirm_shutoff") && !armShutoff) { armShutoff = true; render(); f.postDelayed({ armShutoff = false; render() }, 4000) }
                        else { val d = valve.substringBefore('.')
                            val svc = when (d) { "valve" -> "valve.close_valve"; "cover" -> "cover.close_cover"; else -> "switch.turn_off" }
                            p.call(svc, JSONObject().put("entity_id", valve)); shutoffDone = true; armShutoff = false; render() } }.apply {
                        bind(fill, if (armShutoff) android.graphics.Color.WHITE else 0xFF1C1210.toInt(), if (done) "mdi:check" else "mdi:water-off",
                            M3.t(ctx, if (done) "leak_shutoff_done" else if (armShutoff) "leak_shutoff_confirm" else "leak_shutoff"), 22f)
                        label.textSize = 15f; label.typeface = Theme.typeface(700); label.setTextColor(if (armShutoff) android.graphics.Color.WHITE else 0xFF1C1210.toInt()) },
                        LinearLayout.LayoutParams(0, ctx.dpi(56), 1f))
                }
                bar.addView(M3Button(ctx, 28f) {
                    M3.str(card, "siren_entity")?.let { s -> p.call(if (s.startsWith("siren.")) "siren.turn_off" else "switch.turn_off", JSONObject().put("entity_id", s)) }
                    M3.str(card, "ack_entity")?.let { a -> p.call("input_boolean.turn_on", JSONObject().put("entity_id", a)) } }.apply { bind(M3.tint(C.TEXT, 10f), C.TEXT, "mdi:bell-off", iconDp = 22f) },
                    LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)).apply { if (bar.childCount > 0) marginStart = ctx.dpi(8) })
                f.add(bar)
            }
            fun toggle(icon: String?, text: String, open: Boolean, click: () -> Unit) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                background = M3.rounded(M3.tint(C.TEXT, 6f), 14f, ctx)
                icon?.let { addView(IconView(ctx, 18, false).apply { set(it, sec, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) }) }
                addView(M3.text(ctx, 13f, 400, sec).apply { this.text = text })
                addView(IconView(ctx, 18, false).apply { set("mdi:chevron-down", sec, false); rotation = if (open) 180f else 0f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                setOnClickListener { click() } }
            val collapseOk = card.optBoolean("collapse_ok") && state == "ok"
            if (collapseOk) f.add(toggle("mdi:water-check-outline", if (expanded) M3.t(ctx, "leak_collapse") else M3.t(ctx, "leak_expand", "n" to rows.size), expanded) { expanded = !expanded; render() }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
            if (!collapseOk || expanded) {
                val maxV = if (state == "alarm") 0 else card.optInt("max_visible", 0)
                val vis = if (maxV > 0 && !showAll) rows.take(maxV) else rows
                val hidden = if (maxV > 0) Math.max(0, rows.size - maxV) else 0
                val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                vis.forEachIndexed { i, r ->
                    val ic = when (r.state) { "wet" -> alarmC; "stale", "unavailable" -> staleC; else -> null }
                    val row = M3Row(ctx, 52, 18f, 32, 12f)
                    row.bindBg(when (r.state) { "wet" -> M3.mix(surf, alarmC, 0.16f); "stale", "unavailable" -> M3.mix(surf, staleC, 0.12f); else -> null })
                    row.bindIcon(r.icon, ic ?: C.TEXT, 14f)
                    if (ic == null) row.icon.set(r.icon, sec, false)
                    val subT = if (r.state == "unavailable") M3.t(ctx, "leak_unreachable") else r.seen?.let { M3.t(ctx, "leak_active_since", "t" to since(it, "since")) } ?: ""
                    row.middle.addView(M3.text(ctx, 12f, 600).apply { text = r.name })
                    row.middle.addView(M3.text(ctx, 10f, 400, if (r.state == "stale") M3.ink(staleC, surf, 4.5) else C.TEXT).apply { text = subT; alpha = if (r.state == "stale") 0.9f else 0.55f })
                    r.bat?.let { b -> val c = if (b <= card.optInt("battery_critical", 20)) M3.ink(alarmC, surf, 4.5) else if (b <= card.optInt("battery_warn", 40)) M3.ink(staleC, surf, 4.5) else sec
                        row.right.addView(IconView(ctx, 16, false).apply { set("mdi:battery", c, false) })
                        row.right.addView(M3.text(ctx, 13f, 700, c).apply { text = "$b" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2); marginEnd = ctx.dpi(12) }) }
                    row.right.addView(M3.text(ctx, 11f, 700, if (r.state == "wet") M3.ink(alarmC, surf, 4.5) else sec).apply {
                        text = M3.t(ctx, when (r.state) { "wet" -> "leak_status_wet"; "unavailable" -> "leak_status_unavailable"; else -> "leak_status_dry" }); alpha = if (r.state == "wet") 1f else 0.7f })
                    row.setOnClickListener { M3DetailSheet.open(p, card, r.s.id) }
                    list.addView(row, M3.lp(-1, ctx.dpi(52)).apply { if (i > 0) topMargin = ctx.dpi(6) })
                }
                f.add(list)
                if (hidden > 0) f.add(toggle(null, if (showAll) M3.t(ctx, "leak_show_less") else M3.t(ctx, "leak_show_more", "n" to hidden), showAll) { showAll = !showAll; render() }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
            }
        }
        val bound = HashSet<String>()
        fun bindAll() { for (s in sensors()) for (id in listOfNotNull(s.id, s.battery)) if (bound.add(id)) p.bind(id) { render() }
            listOfNotNull(M3.str(card, "valve_entity"), M3.str(card, "last_test_entity")).forEach { if (bound.add(it)) p.bind(it) { render() } } }
        if (manual.isEmpty() && card.optBoolean("auto_discover", true)) {
            val inc = card.optJSONArray("include_area")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            val exc = card.optJSONArray("exclude_entities")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.toSet() ?: emptySet()
            val tpl = "{% set ns=namespace(o=[]) %}{% for s in states.binary_sensor | selectattr('attributes.device_class','defined') | selectattr('attributes.device_class','eq','moisture') %}" +
                "{% set d = device_id(s.entity_id) %}{% set b = (device_entities(d) | select('match','sensor[.]') | select('is_state_attr','device_class','battery') | list | first) if d else none %}" +
                "{% set ns.o = ns.o + [[s.entity_id, s.name, area_name(s.entity_id) or '', area_id(s.entity_id) or '', b or '']] %}{% endfor %}{{ ns.o | tojson }}"
            val tokens = HashMap<String, Int>()
            f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
            M3.templateList(p, tpl) { a -> f.post {
                val lab = M3.labelFilter(card)
                discovered = (0 until a.length()).mapNotNull { a.optJSONArray(it) }.filter { it.optString(0) !in exc && !Registry.isHidden(it.optString(0)) && (inc.isEmpty() || it.optString(3) in inc) && lab(it.optString(0)) }.map {
                    val area = it.optString(2); val nm = stripName(it.optString(1))
                    Sensor(it.optString(0), if (area.isNotEmpty()) "$area · $nm" else nm, null, it.optString(4).ifEmpty { null }) }
                for (s in discovered) for (id in listOfNotNull(s.id, s.battery)) if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it }
                bindAll(); render() } }
        }
        bindAll(); render()
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow) render(); f.postDelayed(this, 60_000) } }
        f.postDelayed(tick, 60_000)
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { pulses.forEach { it.cancel() } } })
        return f
    }
}
