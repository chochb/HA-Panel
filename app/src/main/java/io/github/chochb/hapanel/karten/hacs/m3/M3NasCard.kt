package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-nas-card / m3-system-card (src/m3-nas-card.ts, m3-system-card.ts): Glances, System Monitor oder Synology DSM aus
 * der Entitätsregistrierung (translation_key/unique_id). Kopf mit Füllstand-Chip 30/15, Datenträgerzeilen 52/18
 * (Symbol 34/12, Füllung), Aufklapper 44/18, Kacheln CPU/RAM/Temperatur/Netz (min 72, Polster 10/6, Radius 16),
 * Syncthing-Ordner (Zeilen 36/14). system = Quelle systemmonitor.
 */
object M3NasCard : CardType {
    override val types = setOf("custom:m3-nas-card", "custom:m3-system-card")
    override val specs = mapOf("custom:m3-nas-card" to """{"keys": ["accent_opacity", "animation", "auto_discover", "card_background", "card_version", "config_entry_id", "corners", "critical_color", "detail_mode", "detail_options", "disk_critical", "disk_warn", "disks", "exclude_mounts", "glass_background", "icon", "max_visible", "mount_names", "name", "notify_automation_id", "notify_disk_full", "notify_disk_threshold", "notify_enabled", "notify_message", "notify_mode", "notify_offline", "notify_offline_minutes", "notify_service", "notify_sync_errors", "notify_time", "notify_title", "notify_weekday", "offline_color", "ok_color", "radius", "secondary_text_color", "show_cpu", "show_memory", "show_network", "show_sync", "show_temperature", "show_uptime", "source", "sync_entities", "temp_critical", "temp_warn", "temperature_labels", "text_color", "warn_color"]}""", "custom:m3-system-card" to """{"keys": ["accent_opacity", "animation", "auto_discover", "card_background", "card_version", "config_entry_id", "corners", "critical_color", "detail_mode", "detail_options", "disk_critical", "disk_warn", "disks", "exclude_mounts", "glass_background", "icon", "max_visible", "mount_names", "name", "notify_automation_id", "notify_disk_full", "notify_disk_threshold", "notify_enabled", "notify_message", "notify_mode", "notify_offline", "notify_offline_minutes", "notify_service", "notify_sync_errors", "notify_time", "notify_title", "notify_weekday", "offline_color", "ok_color", "radius", "secondary_text_color", "show_cpu", "show_memory", "show_network", "show_sync", "show_temperature", "show_uptime", "source", "sync_entities", "temp_critical", "temp_warn", "temperature_labels", "text_color", "warn_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val OK = 0xFF81C784.toInt(); private const val WARN = 0xFFF0A24A.toInt(); private const val CRIT = 0xFFE57368.toInt()
    private const val OFFLINE = 0xFF8FA3B8.toInt(); private const val ACCENT = 0xFF85B7EB.toInt()
    private val DRIVE_TEMP = Regex("^(composite|sensor \\d|nvme|sd[a-z]|hdd|drive|disk)", RegexOption.IGNORE_CASE)
    private val KEYS = mapOf(
        "glances" to mapOf("disk_usage" to "disk_usage", "disk_used" to "disk_used", "disk_size" to "disk_size", "disk_free" to "disk_free", "temperature" to "temperature",
            "memory_usage" to "memory_usage", "cpu_usage" to "cpu_usage", "network_rx" to "network_rx", "network_tx" to "network_tx", "uptime" to "uptime"),
        "systemmonitor" to mapOf("disk_use_percent" to "disk_usage", "disk_use" to "disk_used", "disk_free" to "disk_free", "processor_temperature" to "temperature",
            "memory_use_percent" to "memory_usage", "processor_use" to "cpu_usage", "throughput_network_in" to "network_rx", "throughput_network_out" to "network_tx", "last_boot" to "uptime"),
        "synology_dsm" to mapOf("volume_percentage_used" to "disk_usage", "volume_size_used" to "disk_used", "volume_size_total" to "disk_size", "volume_status" to "volume_status",
            "disk_temp" to "temperature", "temperature" to "temperature", "memory_real_usage" to "memory_usage", "cpu_total_load" to "cpu_usage",
            "network_down" to "network_rx", "network_up" to "network_tx", "uptime" to "uptime"))

    /** Entitätsregistrierung (config/entity_registry/list), 10 min zwischengespeichert. */
    private var regCache: JSONArray? = null; private var regAt = 0L
    private val regWaiters = ArrayList<(JSONArray?) -> Unit>()
    fun registry(p: Panel, cb: (JSONArray?) -> Unit) {
        regCache?.takeIf { System.currentTimeMillis() - regAt < 600_000 }?.let { cb(it); return }
        regWaiters += cb; if (regWaiters.size > 1) return
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val id = p.client?.request(JSONObject().put("type", "config/entity_registry/list")) { ok, msg -> main.post {
            if (ok) { regCache = msg.optJSONArray("result"); regAt = System.currentTimeMillis() }
            val w = regWaiters.toList(); regWaiters.clear(); w.forEach { it(regCache) } } } ?: -1
        if (id < 0) { val w = regWaiters.toList(); regWaiters.clear(); w.forEach { it(null) } }
    }

    private fun fmtBytes(b: Double): String = when { b == 0.0 -> "0"; b >= 1e12 -> String.format(java.util.Locale.US, "%.2f TB", b / 1e12)
        b >= 1e9 -> String.format(java.util.Locale.US, "%.1f GB", b / 1e9); b >= 1e6 -> "${Math.round(b / 1e6)} MB"; else -> "${Math.round(b / 1e3)} kB" }
    private class HE(val id: String, val label: String)
    private class Disk(val mount: String, val name: String, var pct: Double, val pctEnt: String, var used: String? = null, var size: String? = null, val free: Double? = null, var health: String? = null)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        val source = card.optString("source").ifEmpty { if (card.optString("type").endsWith("system-card")) "systemmonitor" else "glances" }
        val byKey = HashMap<String, MutableList<HE>>(); val syncAuto = ArrayList<String>()
        var expanded = false
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        fun num(id: String?): Double? { val st = id?.let { p.state(it) } ?: return null; if (st.state == "unknown" || st.state == "unavailable") return null; return st.state.toDoubleOrNull() }
        fun unit(id: String?) = id?.let { p.state(it)?.attrs?.optString("unit_of_measurement") } ?: ""
        fun col(k: String, def: Int) = M3.color(card.opt(k)) ?: def
        fun pretty(l: String) = if (source == "synology_dsm") Regex("^volume_(\\d+)$", RegexOption.IGNORE_CASE).find(l)?.let { "Volume ${it.groupValues[1]}" } ?: l
            else (l.replace(Regex("^/rootfs"), "").ifEmpty { "/" }).let { s -> Regex("dev-disk-by-uuid-([0-9a-f]{8})", RegexOption.IGNORE_CASE).find(s)?.let { "Volume ${it.groupValues[1]}" } ?: s }
        fun diskColor(pc: Double) = when { pc >= card.optDouble("disk_critical", 90.0) -> col("critical_color", CRIT); pc >= card.optDouble("disk_warn", 80.0) -> col("warn_color", WARN); else -> col("ok_color", OK) }
        fun tempColor(t: Double) = when { t >= card.optDouble("temp_critical", 65.0) -> col("critical_color", CRIT); t >= card.optDouble("temp_warn", 55.0) -> col("warn_color", WARN); else -> ACCENT }

        fun disks(): List<Disk> {
            val exc = strs("exclude_mounts").toSet(); val names = card.optJSONObject("mount_names")
            val by = LinkedHashMap<String, Disk>()
            for (e in byKey["disk_usage"] ?: emptyList()) { if (e.label in exc) continue; val v = num(e.id) ?: continue
                by[e.label] = Disk(e.label, names?.optString(e.label)?.takeIf { it.isNotEmpty() } ?: pretty(e.label), v, e.id) }
            if (by.isEmpty()) { val free = (byKey["disk_free"] ?: emptyList()).associateBy { it.label }
                for (e in byKey["disk_used"] ?: emptyList()) { if (e.label in exc) continue; val u = num(e.id); val fr = num(free[e.label]?.id)
                    if (u == null || fr == null || u + fr <= 0) continue
                    by[e.label] = Disk(e.label, names?.optString(e.label)?.takeIf { it.isNotEmpty() } ?: pretty(e.label), u / (u + fr) * 100, e.id, e.id, null, fr) } }
            for (e in byKey["disk_used"] ?: emptyList()) by[e.label]?.used = e.id
            for (e in byKey["disk_size"] ?: emptyList()) by[e.label]?.size = e.id
            for (e in byKey["volume_status"] ?: emptyList()) by[e.label]?.health = p.state(e.id)?.state?.lowercase()?.let { s ->
                if (s in setOf("crashed", "degrade", "degraded", "danger")) "critical" else if (s == "attention") "warn" else null }
            val explicit = card.optJSONArray("disks")
            if (explicit != null && explicit.length() > 0) { val ordered = ArrayList<Disk>()
                for (i in 0 until explicit.length()) { val d = explicit.optJSONObject(i) ?: continue; val r = by.remove(d.optString("mount")) ?: continue
                    ordered += Disk(r.mount, M3.str(d, "name") ?: r.name, r.pct, r.pctEnt, r.used, r.size, r.free, r.health) }
                return ordered + by.values.sortedByDescending { it.pct } }
            return by.values.sortedByDescending { it.pct }
        }

        lateinit var render: () -> Unit
        render = render@{
            f.removeAllViews()
            val ds = disks()
            val probes = (byKey["cpu_usage"] ?: emptyList()) + (byKey["memory_usage"] ?: emptyList()) + (byKey["disk_usage"] ?: emptyList())
            val offline = probes.isNotEmpty() && probes.all { num(it.id) == null }
            val allT = byKey["temperature"] ?: emptyList(); val wanted = strs("temperature_labels")
            val drives = allT.filter { DRIVE_TEMP.containsMatchIn(it.label) }
            val temps = (if (wanted.isNotEmpty()) allT.filter { it.label in wanted } else if (drives.isNotEmpty()) drives else allT).mapNotNull { num(it.id) }
            val cpu = num(byKey["cpu_usage"]?.firstOrNull()?.id); val mem = num(byKey["memory_usage"]?.firstOrNull()?.id)
            val rx = num(byKey["network_rx"]?.firstOrNull()?.id); val tx = num(byKey["network_tx"]?.firstOrNull()?.id)
            val fullest = ds.maxOfOrNull { it.pct }
            val status = if (offline) col("offline_color", OFFLINE) else fullest?.let { diskColor(it) } ?: ACCENT
            val uptime = byKey["uptime"]?.firstOrNull()?.let { p.state(it.id) }?.takeIf { it.state != "unknown" && it.state != "unavailable" }?.let { st ->
                val boot = try { java.time.OffsetDateTime.parse(st.state).toInstant().toEpochMilli() } catch (e: Exception) { null }
                if (boot == null) st.state else { val m = ((System.currentTimeMillis() - boot) / 60000).toInt()
                    when { m < 60 -> M3.t(ctx, "nas_uptime_minutes", "n" to maxOf(0, m)); m / 60 < 48 -> M3.t(ctx, "nas_uptime_hours", "n" to m / 60); else -> M3.t(ctx, "nas_uptime_days", "n" to m / 60 / 24) } } }
            val sub = if (offline) M3.t(ctx, "nas_offline") else if (M3.bool(card, "show_uptime", true) && uptime != null) M3.t(ctx, "nas_uptime", "v" to uptime) else M3.t(ctx, "nas_online")
            val head = M3Header(ctx)
            val wellPct = card.optDouble("accent_opacity", 18.0).toFloat()
            head.bind(M3.str(card, "icon") ?: "mdi:nas", status, wellPct, M3.str(card, "name") ?: M3.t(ctx, "nas_default_name"), sub)
            if (fullest != null && !offline) { val well = M3.tint(status, wellPct); val fg = M3.ink(status, well)
                head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(well, 15f, ctx)
                    addView(IconView(ctx, 16, false).apply { set("mdi:harddisk", fg, false) })
                    addView(M3.text(ctx, 13f, 700, fg).apply { text = "${Math.round(fullest)} %" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) },
                    LinearLayout.LayoutParams(-2, ctx.dpi(30))) }
            f.add(head)
            if (ds.isEmpty() && cpu == null && mem == null && !offline) f.add(M3.text(ctx, 13f, 400, sec).apply { alpha = 0.7f; setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(8))
                text = M3.t(ctx, if (source == "synology_dsm") "nas_empty_synology" else "nas_empty"); maxLines = 4 })
            fun diskRow(d: Disk): View { val c = when (d.health) { "critical" -> col("critical_color", CRIT); "warn" -> col("warn_color", WARN); else -> diskColor(d.pct) }
                val used = num(d.used); val size = num(d.size) ?: if (used != null && d.free != null) used + d.free else null
                val u = unit(d.size).ifEmpty { unit(d.used) }
                return M3Row(ctx, 52, 18f, 34, 12f).apply { bindBg(M3.tint(C.TEXT, 6f)); bindIcon("mdi:harddisk", c, 20f); bindBar((d.pct / 100).toFloat(), c)
                    middle.addView(M3.text(ctx, 13f, 600).apply { text = d.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    if (used != null && size != null) middle.addView(M3.text(ctx, 11f, 400, sec).apply { text = "${Math.round(used)} / ${Math.round(size)} $u"; alpha = 0.55f })
                    right.addView(M3.text(ctx, 14f, 700, M3.ink(c, M3.tint(c, 16f), 3.0)).apply { text = "${Math.round(d.pct)} %" })
                    setOnClickListener { M3DetailSheet.open(p, card, d.pctEnt) } } }
            fun list(l: List<Disk>) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                l.forEachIndexed { i, d -> addView(diskRow(d), LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { if (i > 0) topMargin = ctx.dpi(6) }) } }
            val maxV = card.optInt("max_visible", 4)
            val vis = if (maxV > 0) ds.take(maxV) else ds; val over = if (maxV > 0) ds.drop(maxV) else emptyList()
            if (vis.isNotEmpty()) f.add(list(vis))
            if (over.isNotEmpty()) {
                val tb = M3.tint(status, 14f); val tf = M3.ink(status, tb, 3.0)
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER; background = M3.rounded(tb, if (expanded) 12f else 18f, ctx)
                    addView(IconView(ctx, 18, false).apply { set("mdi:harddisk", tf, false) })
                    addView(M3.text(ctx, 13f, 400, tf).apply { text = "${over.size} ${M3.t(ctx, if (expanded) "nas_hide_more" else "nas_show_more")}" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                    addView(IconView(ctx, 18, false).apply { set(if (expanded) "mdi:chevron-up" else "mdi:chevron-down", tf, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                    setOnClickListener { expanded = !expanded; render() } }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
                if (expanded) f.add(list(over))
            }
            if (!offline) {
                class Tile(val icon: String, val label: String, val value: String, val color: Int?, val ent: String?)
                val tiles = ArrayList<Tile>()
                if (M3.bool(card, "show_cpu", true) && cpu != null) tiles += Tile("mdi:cpu-64-bit", M3.t(ctx, "nas_cpu"), "${Math.round(cpu)} %", null, byKey["cpu_usage"]?.firstOrNull()?.id)
                if (M3.bool(card, "show_memory", true) && mem != null) tiles += Tile("mdi:memory", M3.t(ctx, "nas_memory"), "${Math.round(mem)} %", null, byKey["memory_usage"]?.firstOrNull()?.id)
                temps.maxOrNull()?.takeIf { M3.bool(card, "show_temperature", true) }?.let { t -> tiles += Tile("mdi:thermometer", M3.t(ctx, "nas_temperature"), "${Math.round(t)} °C", tempColor(t), null) }
                if (M3.bool(card, "show_network", true) && (rx != null || tx != null)) { val u = unit(byKey["network_rx"]?.firstOrNull()?.id).ifEmpty { unit(byKey["network_tx"]?.firstOrNull()?.id) }
                    val dg = if (u.startsWith("MB")) 2 else 1
                    tiles += Tile("mdi:swap-vertical", u.ifEmpty { M3.t(ctx, "nas_network") }, "${String.format(I18n.locale, "%.${dg}f", rx ?: 0.0)} / ${String.format(I18n.locale, "%.${dg}f", tx ?: 0.0)}", null, null) }
                if (tiles.isNotEmpty()) f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), ctx.dpi(72), 0, true).apply {
                    for (t in tiles) addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(ctx.dpi(6), ctx.dpi(10), ctx.dpi(6), ctx.dpi(10)); background = M3.rounded(M3.tint(C.TEXT, 6f), 16f, ctx)
                        addView(IconView(ctx, 18, false).apply { set(t.icon, t.color ?: sec, false); if (t.color == null) alpha = 0.7f })
                        addView(M3.text(ctx, 14f, 700, t.color?.let { M3.fill(it, 3.0) } ?: C.TEXT).apply { text = t.value; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, ctx.dpf(22.4f).toInt()).apply { topMargin = ctx.dpi(2) })
                        addView(M3.text(ctx, 10f, 400, sec).apply { text = t.label; alpha = 0.5f; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, ctx.dpi(16)).apply { topMargin = ctx.dpi(2) })
                        t.ent?.let { e -> setOnClickListener { M3DetailSheet.open(p, card, e) } } }) })
            }
            // Syncthing
            if (M3.bool(card, "show_sync", true)) {
                val ids = strs("sync_entities").ifEmpty { syncAuto }
                val rows = ids.mapNotNull { id -> p.state(id)?.takeIf { it.state != "unavailable" }?.let { id to it } }
                if (rows.isNotEmpty()) {
                    f.add(M3.text(ctx, 11f, 600, sec).apply { text = M3.t(ctx, "nas_sync"); alpha = 0.5f; letterSpacing = 0.03f; setPadding(ctx.dpi(2), ctx.dpi(2), ctx.dpi(2), 0) })
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        rows.forEachIndexed { i, (id, st) -> val a = st.attrs; val glob = a.optDouble("global_bytes", 0.0).let { if (it.isNaN()) 0.0 else it }
                            val need = a.optDouble("need_bytes", 0.0).let { if (it.isNaN()) 0.0 else it }; val errs = a.optInt("errors", 0)
                            val comp = if (glob > 0) ((glob - need) / glob).coerceIn(0.0, 1.0) else 1.0
                            val c = when { errs > 0 || st.state == "error" -> col("critical_color", CRIT); st.state == "paused" -> col("offline_color", OFFLINE); st.state == "idle" -> col("ok_color", OK); else -> ACCENT }
                            val icon = when { errs > 0 || st.state == "error" -> "mdi:alert-circle-outline"; st.state == "paused" -> "mdi:pause-circle-outline"; st.state == "idle" -> "mdi:check-circle-outline"; else -> "mdi:sync" }
                            val right = if (st.state == "idle" || st.state == "paused") fmtBytes(glob) else "${Math.round(comp * 100)} %"
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(M3.tint(C.TEXT, 5f), 14f, ctx)
                                addView(IconView(ctx, 16, false).apply { set(icon, M3.fill(c, 3.0), false) })
                                addView(M3.text(ctx, 12f, 400).apply { text = a.optString("label").ifEmpty { a.optString("id").ifEmpty { id } }; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
                                addView(M3.text(ctx, 10f, 400, sec).apply { text = M3.t(ctx, "nas_sync_state_${st.state}"); alpha = 0.45f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                                addView(M3.text(ctx, 11f, 700, M3.fill(c, 3.0)).apply { text = right; gravity = Gravity.END; minWidth = ctx.dpi(46) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                                setOnClickListener { M3DetailSheet.open(p, card, id) } }, LinearLayout.LayoutParams(-1, ctx.dpi(36)).apply { if (i > 0) topMargin = ctx.dpi(4) }) } })
                }
            }
        }

        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        val map = KEYS[source] ?: KEYS.getValue("glances"); val entry = M3.str(card, "config_entry_id")
        registry(p) { reg ->
            if (reg != null) for (i in 0 until reg.length()) { val e = reg.optJSONObject(i) ?: continue
                if (!e.isNull("disabled_by") && e.optString("disabled_by").isNotEmpty()) continue
                val plat = e.optString("platform"); val eid = e.optString("entity_id"); val uid = e.optString("unique_id")
                if (plat == "syncthing") syncAuto += eid
                if (plat != source) continue
                if (entry != null && e.optString("config_entry_id") != entry) continue
                val tk = e.optString("translation_key").takeIf { it.isNotEmpty() && it != "null" }
                val signal = tk ?: if (source == "synology_dsm") uid.substringAfterLast(':') else uid
                val metric = map[signal] ?: continue
                val label = when (source) {
                    "glances" -> e.optString("config_entry_id").takeIf { it.isNotEmpty() }?.let { ce -> if (uid.startsWith("$ce-")) uid.removePrefix("$ce-").let { r -> r.lastIndexOf('-').takeIf { it > 0 }?.let { r.substring(0, it) } } else null }
                    "synology_dsm" -> uid.substringAfterLast(':').takeIf { it.startsWith(signal) }?.removePrefix(signal)?.trimStart('_')?.takeIf { it.isNotEmpty() }
                    else -> if (uid.startsWith(signal)) uid.removePrefix(signal).trimStart('_').ifEmpty { "/" } else uid } ?: eid
                byKey.getOrPut(metric) { ArrayList() } += HE(eid, label)
            }
            val all = byKey.values.flatten().map { it.id } + strs("sync_entities").ifEmpty { syncAuto }
            for (id in all.toSet()) { p.bind(id) { render() }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
            render()
        }
        render()
        return f
    }
}
