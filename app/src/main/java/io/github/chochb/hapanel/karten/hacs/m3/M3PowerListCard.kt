package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-power-list-card (src/m3-power-list-card.ts): Leistungssensoren als sortierte Liste mit Anteilsbalken. Kopf mit
 * Summe (20/700 + „W gesamt“ 11), Erzeuger oben (Solar-Ton), aktive Verbraucher (Zeile 52/18, Symbol 32/12, Balken
 * relativ zum größten), Rest (über max_visible / unter threshold) hinter Umschalter (44, 18→14) als Leerlaufzeilen 40/14 (50 %).
 */
object M3PowerListCard : CardType {
    override val types = setOf("custom:m3-power-list-card")
    override val specs = mapOf("custom:m3-power-list-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "auto_discover", "bar_tint_color", "card_background", "card_version", "corners", "detail_mode", "detail_options", "energy_untracked", "entities", "exclude_area", "exclude_entities", "exclude_floor", "exclude_label", "glass_background", "icon", "include_area", "include_floor", "include_label", "max_visible", "name", "notify_automation_id", "notify_duration_hours", "notify_enabled", "notify_exclude_entities", "notify_message", "notify_mode", "notify_power_threshold", "notify_service", "notify_time", "notify_title", "notify_weekday", "producer_color", "producer_opacity", "radius", "secondary_text_color", "show_idle", "show_idle_toggle", "sort", "source", "subtitle", "text_color", "threshold"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class Row(val id: String, val name: String, val icon: String, val producer: Boolean, val power: Double, val active: Boolean, val order: Int)

    /** Leistungssensor je Eltern-Gerät → die seiner direkten Kinder (Triple: stat_consumption, stat_rate, included_in_stat). */
    fun childPowerSensors(devs: List<Triple<String, String?, String?>>): Map<String, List<String>> {
        val byStat = devs.associate { it.first to it.second }
        val out = LinkedHashMap<String, MutableList<String>>()
        for ((_, power, parent) in devs) { if (parent == null || power == null) continue
            val pp = byStat[parent] ?: continue; if (pp == power) continue
            out.getOrPut(pp) { mutableListOf() } += power }
        return out
    }
    /** Was das Eltern-Gerät zieht und kein Kind erfasst; nie unter 0 (Zähler driften). */
    fun untracked(parent: Double, kids: List<Double>) = Math.max(0.0, parent - kids.filter { !it.isNaN() }.sum())

    fun nf(v: Double, dec: Int = 0) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = dec }.format(v)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("accent_color")) ?: M3.HOME
        val prodCol = M3.color(card.opt("producer_color")) ?: M3.SOLAR
        val barCol = M3.color(card.opt("bar_tint_color")) ?: accent
        val threshold = card.optDouble("threshold", 1.0)
        val header = M3Header(ctx)
        val totalN = M3.text(ctx, 20f, 700, M3.ink(accent, M3.surface, 4.5)).apply { gravity = Gravity.END; includeFontPadding = false }
        val totalU = M3.text(ctx, 11f, 400).apply { alpha = 0.6f; gravity = Gravity.END; text = M3.t(ctx, "power_list_total_suffix") }
        header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; addView(totalN); addView(totalU) })
        f.add(header)
        val empty = M3.text(ctx, 13f, 400).apply { alpha = 0.6f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)); text = M3.t(ctx, "power_list_empty") }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val toggleBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(M3.tint(C.TEXT, 8f)) }
        val tLabel = M3.text(ctx, 13f, 400)
        val chev = IconView(ctx, 18, false).apply { set("mdi:chevron-down", C.TEXT, false) }
        val toggle = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = toggleBg
            addView(tLabel); addView(chev, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
        val more = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        f.add(empty); f.add(list); f.add(toggle, LinearLayout.LayoutParams(-1, ctx.dpi(44))); f.add(more)
        var expanded = false
        val cfgEnts = M3.objs(card.optJSONArray("entities")).associateBy { it.optString("entity") }.toMutableMap()
        // source: energy (2.16.0): Leistungssensoren (stat_rate) der Geräte im Energie-Dashboard, mit deren Namen
        val fromEnergy = card.optString("source") == "energy"
        val auto = M3.bool(card, "auto_discover", false)
        var ids: List<String> = if (auto || fromEnergy) emptyList() else M3.objs(card.optJSONArray("entities")).map { it.optString("entity") }.filter { it.isNotEmpty() } +
            M3.list(card.optJSONArray("entities")).filterIsInstance<String>()

        // energy_untracked (2.20.0, #185): Eltern-Gerät (included_in_stat) zeigt nur, was seine Kinder nicht erfassen
        var children: Map<String, List<String>> = emptyMap()
        fun read(id: String) = p.state(id)?.state?.toDoubleOrNull() ?: 0.0
        fun rows() = ids.mapIndexed { i, id ->
            val st = p.state(id); val o = cfgEnts[id]
            val kids = children[id]
            val pw = if (kids != null) untracked(read(id), kids.map { read(it) }) else st?.state?.toDoubleOrNull() ?: 0.0
            val base = o?.optString("name")?.takeIf { it.isNotEmpty() } ?: st?.let { Ha.cardName(JSONObject(), "name", it, id) } ?: id
            Row(id, if (kids != null) "$base · ${M3.t(ctx, "power_list_untracked")}" else base,
                o?.optString("icon")?.takeIf { it.isNotEmpty() } ?: st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() } ?: "mdi:power-plug",
                o?.optString("type") == "producer", pw, pw > threshold, i)
        }
        fun row(r: Row, kind: String, maxP: Double): View {
            return when (kind) {
                "idle" -> M3Row(ctx, 40, 14f, 32, 12f).apply { alpha = 0.5f; bindBg(M3.tint(C.TEXT, 4f))
                    bindIcon("mdi:power-plug-off", C.TEXT, 10f); icon.alpha = 0.65f
                    middle.addView(M3.text(ctx, 12f, 500).apply { text = r.name })
                    right.addView(M3.text(ctx, 14f, 700).apply { alpha = 0.65f; text = "${nf(r.power)} W" }) }
                "producer" -> M3Row(ctx, 52, 18f, 32, 12f).apply { bindBg(M3.tint(prodCol, 14f)); bindIcon(r.icon, prodCol, 24f)
                    middle.addView(M3.text(ctx, 13f, 500).apply { text = r.name })
                    right.addView(M3.text(ctx, 14f, 700, M3.ink(prodCol, M3.tint(prodCol, 14f), 4.5)).apply { text = "${nf(r.power)} W" }) }
                else -> M3Row(ctx, 52, 18f, 32, 12f).apply { bindBg(); bindIcon(r.icon, accent, 20f); bindBar((r.power / maxP).toFloat(), barCol)
                    middle.addView(M3.text(ctx, 13f, 500).apply { text = r.name })
                    right.addView(M3.text(ctx, 14f, 700, M3.ink(accent, M3.wash, 4.5)).apply { text = "${nf(r.power)} W" }) }
            }.apply { setOnClickListener { M3DetailSheet.open(p, card, r.id) } }
        }
        var lastKey = ""
        fun render() {
            val all = rows()
            val key = all.joinToString("|") { "${it.id}:${nf(it.power)}" } + expanded
            if (key == lastKey) return
            lastKey = key
            val producers = all.filter { it.producer }; val consumers = all.filter { !it.producer }
            val sort = card.optString("sort", "power_desc")
            val act = consumers.filter { it.active }.let { a -> when (sort) { "power_asc" -> a.sortedBy { it.power }; "name" -> a.sortedBy { it.name.lowercase() }
                "config" -> a; else -> a.sortedByDescending { it.power } } }
            val idle = consumers.filter { !it.active }
            val maxV = card.optInt("max_visible", 0)
            val vis = if (maxV > 0) act.take(maxV) else act; val over = if (maxV > 0) act.drop(maxV) else emptyList()
            val hidden = over.size + idle.size
            val total = consumers.sumOf { it.power }
            val maxP = maxOf(act.maxOfOrNull { it.power } ?: 1.0, 1.0)
            header.bind(M3.str(card, "icon") ?: "mdi:power-socket-de", accent, card.optDouble("accent_opacity", 18.0).toFloat(),
                M3.str(card, "name") ?: M3.t(ctx, "power_list_default_name"),
                M3.str(card, "subtitle") ?: M3.t(ctx, "power_list_subtitle").replace("{active}", "${act.size}").replace("{total}", "${consumers.size}"))
            totalN.text = nf(total)
            empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
            list.removeAllViews()
            (producers.map { it to "producer" } + vis.map { it to "active" }).forEach { (r, k) ->
                list.addView(row(r, k, maxP), LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { if (list.childCount > 0) topMargin = ctx.dpi(6) }) }
            list.visibility = if (list.childCount > 0) View.VISIBLE else View.GONE
            // show_idle (2.16.0): alle Geräte immer sichtbar, ohne Umschalter
            val showIdle = card.optBoolean("show_idle", false)
            val showT = !showIdle && M3.bool(card, "show_idle_toggle", true) && hidden > 0
            toggle.visibility = if (showT) View.VISIBLE else View.GONE
            tLabel.text = "$hidden " + M3.t(ctx, if (over.isNotEmpty()) (if (expanded) "power_list_hide_more" else "power_list_show_more") else (if (expanded) "power_list_hide_idle" else "power_list_show_idle"))
            chev.rotation = if (expanded) 180f else 0f; toggleBg.cornerRadius = ctx.dpf(if (expanded) 14f else 18f)
            more.removeAllViews()
            if ((showT && expanded) || (showIdle && hidden > 0)) {
                over.forEach { more.addView(row(it, "active", maxP), LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { topMargin = ctx.dpi(6) }) }
                idle.forEach { more.addView(row(it, "idle", maxP), LinearLayout.LayoutParams(-1, ctx.dpi(40)).apply { topMargin = ctx.dpi(6) }) }
            }
            more.visibility = if (more.childCount > 0) View.VISIBLE else View.GONE
        }
        toggle.setOnClickListener { expanded = !expanded; render() }
        val bound = HashSet<String>()
        // ab 3.3.9b7: Sensoren aus dem Energie-Dashboard (und auto_discover) stehen meist nicht in der Dashboard-Konfiguration
        // und kamen nie im Abo an (Zeile fehlte bzw. 0 W) – zusätzlich abonnieren, über p.subscription auch nach einem Reconnect
        fun bindAll() { for (id in ids + children.values.flatten()) if (bound.add(id)) {
            p.bind(id) { render() }
            if (p.state(id) == null) p.subscription { c -> c.watch(id) { f.post { lastKey = ""; render() } } }
        } }
        render(); bindAll()
        if (fromEnergy) Energy.prefs(p) { prefs ->
            val excl = M3.list(card.optJSONArray("exclude_entities")).map { it.toString() }.toSet()
            val devs = prefs?.optJSONArray("device_consumption")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
            val list = devs.mapNotNull { d -> d.optString("stat_rate").ifEmpty { null }?.takeIf { it !in excl }?.let { it to d.optString("name").ifEmpty { null } } }
            list.forEach { (id, n) -> if (n != null && id !in cfgEnts) cfgEnts[id] = JSONObject().put("entity", id).put("name", n) }
            if (M3.bool(card, "energy_untracked", false)) children = childPowerSensors(devs.map { Triple(it.optString("stat_consumption"), it.optString("stat_rate").ifEmpty { null }, it.optString("included_in_stat").ifEmpty { null }) })
            ids = list.map { it.first }; bindAll(); render()
        }
        else if (auto) M3.discoverByClass(p, f, setOf("sensor"), setOf("power")) { found -> ids = M3BatteryCard.filterIds(card, found); bindAll(); render() }
        return f
    }
}
