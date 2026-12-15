package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * m3-updates-card (src/m3-updates-card.ts): alle update.*-Entitäten. Kopf mit Status, Backup-Chip und Zähler 30/15.
 * Core/OS/Supervisor als Kästen (Polster 13, Radius 20, Symbol 38/14, Version alt → neu, MAJOR, Knopf 38 mit Bestätigung
 * 5 s, Fortschrittsbalken 3). Übrige Zeilen 48/16 (Symbol 30/11), max_visible + Aufklapper 44/18, Übersprungene,
 * „n Komponenten aktuell“ (Zeilen 36/14), nicht erreichbare Komponenten. Gruppe nach Plattform (Registry).
 */
object M3UpdatesCard : CardType {
    override val types = setOf("custom:m3-updates-card")
    override val specs = mapOf("custom:m3-updates-card" to """{"keys": ["accent_opacity", "addon_color", "animation", "auto_discover", "backup_entity", "backup_warn_days", "card_background", "card_version", "corners", "detail_mode", "detail_options", "entities", "exclude_entities", "exclude_label", "firmware_color", "glass_background", "group_order", "hacs_color", "icon", "include_label", "include_types", "inline_install", "max_visible", "name", "no_install_types", "notify_automation_id", "notify_enabled", "notify_exclude_entities", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "ok_color", "progress_color", "radius", "remote_color", "require_confirm", "secondary_text_color", "show_release_notes", "show_skipped", "show_uptodate", "text_color", "type_patterns", "update_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val OK = 0xFF81C784.toInt(); private const val AVAIL = 0xFF85B7EB.toInt(); private const val ADDON = 0xFFA58FE8.toInt()
    private const val HACS = 0xFF5DCAA5.toInt(); private const val FW = 0xFFF0A24A.toInt(); private const val REMOTE = 0xFF8FA3B8.toInt()
    private const val B_WARN = 0xFFF0A24A.toInt(); private const val B_MISS = 0xFFE57368.toInt()
    private val ORDER = listOf("core", "os", "supervisor", "addon", "hacs", "firmware", "remote", "other")
    private val ICONS = mapOf("core" to "mdi:home-assistant", "os" to "mdi:harddisk", "supervisor" to "mdi:server-network", "addon" to "mdi:puzzle-outline",
        "hacs" to "mdi:storefront-outline", "firmware" to "mdi:chip", "remote" to "mdi:lan-connect", "other" to "mdi:package-variant")
    private val CORE = setOf("core", "os", "supervisor")

    private class Row(val id: String, val name: String, val group: String, val installed: String?, val latest: String?, val pending: Boolean,
        val inProgress: Boolean, val pct: Double?, val auto: Boolean, val picture: String?, val skipped: Boolean)

    fun major(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        fun parts(v: String) = v.split(Regex("[.\\-+_]")).mapNotNull { it.takeWhile { c -> c.isDigit() }.toIntOrNull() }
        val x = parts(a); val y = parts(b); if (x.isEmpty() || y.isEmpty()) return false
        val cal = x[0] in 2000..2100 && y[0] in 2000..2100
        return if (cal) x[0] != y[0] || x.getOrElse(1) { 0 } != y.getOrElse(1) { 0 } else x[0] != y[0]
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }
        val auto = M3.bool(card, "auto_discover", !card.has("entities"))
        var expanded = false; var expandedOk = false; var expandedOff = false
        var confirming: String? = null
        val disarm = Runnable { confirming = null }
        val updColor = M3.color(card.opt("update_color")) ?: AVAIL
        val okColor = M3.color(card.opt("ok_color")) ?: OK
        fun groupFor(id: String, st: EntityState): String {
            card.optJSONObject("type_patterns")?.let { tp -> for (k in tp.keys()) if (id.contains(k)) return tp.optString(k) }
            val plat = Registry.platformOf(id)
            when (plat) { "hacs" -> return "hacs"; "remote_homeassistant" -> return "remote" }
            if (plat == "hassio" || plat == null) {
                if (Regex("home_?assistant_core").containsMatchIn(id)) return "core"
                if (id.contains("operating_system")) return "os"
                if (id.contains("supervisor")) return "supervisor"
                if (plat == "hassio") return "addon"
            }
            if (plat != null) return "firmware"
            return if (st.attrs.optString("device_class") == "firmware") "firmware" else "other"
        }
        fun groupColor(g: String) = when (g) { "addon" -> M3.color(card.opt("addon_color")) ?: ADDON; "hacs" -> M3.color(card.opt("hacs_color")) ?: HACS
            "firmware" -> M3.color(card.opt("firmware_color")) ?: FW; "remote" -> M3.color(card.opt("remote_color")) ?: REMOTE; else -> updColor }
        fun nameOf(a: JSONObject, id: String): String { val fr = a.optString("friendly_name").takeIf { it.isNotEmpty() }
            return a.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: fr?.replace(Regex(" Update$"), "") ?: id }
        val noInstall = strs("no_install_types") ?: listOf("firmware")
        fun ids(): List<String> { val exc = (strs("exclude_entities") ?: emptyList()).toSet()
            val lab = M3.labelFilter(card)
            return if (auto) Registry.idsIn(setOf("update")).filter { it !in exc && !Registry.isHidden(it) && lab(it) } else (strs("entities") ?: emptyList()).filter { it !in exc } }

        lateinit var render: () -> Unit
        fun install(r: Row) {
            if (card.optBoolean("require_confirm", true) && confirming != r.id) { confirming = r.id; f.removeCallbacks(disarm); f.postDelayed({ confirming = null; render() }, 5000); render(); return }
            confirming = null; p.call("update.install", JSONObject().put("entity_id", r.id)); render()
        }
        fun pill(icon: String, text: String, bg: Int, fg: Int, size: Float, onClick: (() -> Unit)?) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
            addView(IconView(ctx, if (size > 12f) 16 else 15, false).apply { set(icon, fg, false) })
            addView(M3.text(ctx, size, if (size > 12f) 700 else 600, fg).apply { this.text = text; maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(if (size > 12f) 4 else 5) })
            onClick?.let { c -> setOnClickListener { c() } } }
        fun toggle(icon: String, text: String, bg: Int, fg: Int, open: Boolean, h: Int, size: Float, onClick: () -> Unit) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(bg, if (open) 12f else 18f, ctx)
            addView(IconView(ctx, if (h > 40) 18 else 16, false).apply { set(icon, fg, false) })
            addView(M3.text(ctx, size, 400, fg).apply { this.text = text; maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6); marginEnd = ctx.dpi(6) })
            addView(IconView(ctx, 18, false).apply { set("mdi:chevron-down", fg, false); rotation = if (open) 180f else 0f })
            setOnClickListener { onClick() } }

        render = render@{
            f.removeAllViews()
            val include = strs("include_types")?.takeIf { it.isNotEmpty() }?.toSet()
            val rows = ArrayList<Row>(); val off = ArrayList<Row>()
            for (id in ids()) {
                val st = p.state(id) ?: continue; val a = st.attrs
                if (a.optBoolean("restored") || st.state == "unavailable" || st.state == "unknown") { off += Row(id, nameOf(a, id), groupFor(id, st), null, null, false, false, null, false, null, false); continue }
                val g = groupFor(id, st); if (include != null && g !in include) continue
                rows += Row(id, nameOf(a, id), g, a.optString("installed_version").takeIf { it.isNotEmpty() && it != "null" }, a.optString("latest_version").takeIf { it.isNotEmpty() && it != "null" },
                    st.state == "on", a.optBoolean("in_progress"), (a.opt("update_percentage") as? Number)?.toDouble(), a.optBoolean("auto_update"),
                    a.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" }, st.state == "off" && a.optString("skipped_version").let { it.isNotEmpty() && it != "null" })
            }
            val order = (strs("group_order") ?: emptyList()).let { it + ORDER.filter { g -> g !in it } }
            rows.sortWith(compareBy({ order.indexOf(it.group) }, { it.name.lowercase() }))
            val pending = rows.filter { it.pending && !it.skipped }; val running = pending.firstOrNull { it.inProgress }
            val skipped = rows.filter { it.skipped }; val upToDate = rows.filter { !it.pending && !it.skipped }
            val statusColor = if (pending.isNotEmpty()) updColor else okColor
            val title = when { running != null -> M3.t(ctx, "updates_status_running", "name" to running.name)
                pending.isNotEmpty() -> M3.t(ctx, if (pending.size == 1) "updates_status_one" else "updates_status_many", "n" to pending.size); else -> M3.t(ctx, "updates_status_ok") }
            val statusIcon = when { running != null -> "mdi:progress-download"; pending.isNotEmpty() -> "mdi:package-up"; else -> "mdi:check-circle-outline" }
            val header = M3Header(ctx)
            header.bind(M3.str(card, "icon") ?: statusIcon, statusColor, 18f, M3.str(card, "name") ?: M3.t(ctx, "updates_default_name"), title)
            M3.str(card, "backup_entity")?.let { be ->
                val bs = p.state(be)
                val at = bs?.state?.takeIf { it != "unknown" && it != "unavailable" }?.let { s -> try { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (_: Exception) { null } }
                val days = at?.let { ((System.currentTimeMillis() - it) / 86_400_000L).toInt() }
                val col = if (days == null) B_MISS else if (days > card.optInt("backup_warn_days", 7)) B_WARN else OK
                val bg = M3.tint(col, 20f)
                val txt = if (days == null) M3.t(ctx, "updates_backup_missing") else M3.t(ctx, "updates_backup", "age" to when { days <= 0 -> M3.t(ctx, "updates_backup_today"); days == 1 -> M3.t(ctx, "updates_backup_yesterday"); else -> M3.t(ctx, "updates_backup_days_ago", "n" to days) })
                header.right.addView(pill("mdi:backup-restore", txt, bg, M3.ink(col, bg, 4.5), 11f) { M3DetailSheet.open(p, card, be) }, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            }
            if (pending.isNotEmpty()) { val bg = M3.tint(statusColor, 18f)
                header.right.addView(pill("mdi:package-up", "${pending.size}", bg, M3.ink(statusColor, bg, 3.0), 13f, null), LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginStart = ctx.dpi(6) }) }
            f.add(header)
            if (rows.isEmpty() && off.isEmpty()) f.add(M3.text(ctx, 13f, 400, sec).apply { text = M3.t(ctx, "updates_empty"); alpha = 0.7f; setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(8)) })
            // Kerne
            val corePending = pending.filter { it.group in CORE }; val rest = pending.filter { it.group !in CORE }
            if (corePending.isNotEmpty()) {
                val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                val accentInk = M3.ink(updColor, M3.tint(updColor, 9f), 3.0)
                for (r in corePending) {
                    val box = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(updColor, 9f), 20f, ctx); clipToOutline = true }
                    val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(13), ctx.dpi(13), ctx.dpi(13), ctx.dpi(13)) }
                    line.addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(updColor, 20f), 14f, ctx)
                        addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(ICONS[r.group], accentInk, false) }, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(38), ctx.dpi(38)))
                    val txt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    txt.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(M3.text(ctx, 13f, 700).apply { text = M3.t(ctx, "updates_group_${r.group}"); maxLines = 1 })
                        if (r.auto) addView(IconView(ctx, 13, false).apply { set("mdi:autorenew", C.TEXT, false); alpha = 0.55f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                        if (major(r.installed, r.latest)) addView(M3.text(ctx, 9f, 700, accentInk).apply { text = M3.t(ctx, "updates_major"); letterSpacing = 0.04f
                            background = M3.rounded(M3.tint(updColor, 20f), 8f, ctx); setPadding(ctx.dpi(6), ctx.dpi(1), ctx.dpi(6), ctx.dpi(1)) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) })
                    txt.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        addView(M3.text(ctx, 11f, 400, sec).apply { text = r.installed ?: "?"; alpha = 0.55f })
                        addView(IconView(ctx, 13, false).apply { set("mdi:arrow-right", accentInk, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) })
                        addView(M3.text(ctx, 11f, 700, accentInk).apply { text = r.latest ?: "?" })
                        if (card.optBoolean("show_release_notes", true)) setOnClickListener { M3DetailSheet.open(p, card, r.id) } })
                    line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12); marginEnd = ctx.dpi(12) })
                    if (!r.auto && r.group !in noInstall) {
                        val armed = confirming == r.id
                        val btn = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                            background = M3.rounded(updColor, if (armed || r.inProgress) 12f else 19f, ctx); minimumWidth = ctx.dpi(38)
                            setPadding(ctx.dpi(if (armed || r.inProgress) 12 else 0), 0, ctx.dpi(if (armed || r.inProgress) 12 else 0), 0); alpha = if (r.inProgress) 0.75f else 1f
                            val ink = 0xFF14181C.toInt()
                            if (r.inProgress) addView(M3.text(ctx, 12f, 700, ink).apply { text = r.pct?.let { "${it.roundToInt()} %" } ?: M3.t(ctx, "updates_installing") })
                            else if (armed) addView(M3.text(ctx, 12f, 700, ink).apply { text = M3.t(ctx, "updates_confirm") })
                            else addView(IconView(ctx, 20, false).apply { set("mdi:tray-arrow-down", ink, false) })
                            if (!r.inProgress) setOnClickListener { install(r) } }
                        line.addView(btn, LinearLayout.LayoutParams(-2, ctx.dpi(38)))
                    }
                    box.addView(line, FrameLayout.LayoutParams(-1, -2))
                    if (r.inProgress) {
                        box.addView(View(ctx).apply { setBackgroundColor(M3.tint(updColor, 20f)) }, FrameLayout.LayoutParams(-1, ctx.dpi(3), Gravity.BOTTOM))
                        val fill = View(ctx).apply { setBackgroundColor(updColor) }
                        box.addView(fill, FrameLayout.LayoutParams(0, ctx.dpi(3), Gravity.BOTTOM))
                        box.post { fill.layoutParams = (fill.layoutParams as FrameLayout.LayoutParams).apply { width = (box.width * ((r.pct ?: 0.0) / 100)).toInt() }; fill.requestLayout() }
                    }
                    list.addView(box, M3.lp().apply { if (list.childCount > 0) topMargin = ctx.dpi(8) })
                }
                f.add(list)
            }
            fun row(r: Row, isSkipped: Boolean): View {
                val col = groupColor(r.group); val wb = M3.tint(col, 20f)
                val readOnly = r.group in noInstall
                return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(M3.tint(C.TEXT, 6f), 16f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); alpha = if (isSkipped) 0.45f else 1f
                    addView(FrameLayout(ctx).apply { background = M3.rounded(wb, 11f, ctx); clipToOutline = true
                        if (r.picture != null) { val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }; addView(iv, FrameLayout.LayoutParams(-1, -1)); Images.load(r.picture, iv, ctx.dpi(30)) }
                        else addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set(ICONS[r.group], M3.ink(col, wb, 3.0), false) }, FrameLayout.LayoutParams(-1, -1)) },
                        LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 12f, 600).apply { text = r.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                        addView(M3.text(ctx, 10f, 400, sec).apply { alpha = 0.5f; maxLines = 1
                            text = listOfNotNull(M3.t(ctx, "updates_group_${r.group}"), if (r.auto) "⟳" else null, if (readOnly) M3.t(ctx, "updates_readonly") else null, if (isSkipped) M3.t(ctx, "updates_skipped") else null).joinToString(" · ") }) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10); marginEnd = ctx.dpi(10) })
                    addView(M3.text(ctx, 11f, 700, M3.ink(col, M3.tint(C.TEXT, 6f), 3.0)).apply { text = r.latest ?: "" })
                    if (isSkipped) addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 10f), 11f, ctx)
                        addView(IconView(ctx, 16, false).apply { gravity = Gravity.CENTER; set("mdi:undo-variant", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener { p.call("update.clear_skipped", JSONObject().put("entity_id", r.id)) } }, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = ctx.dpi(10) })
                    if (card.optBoolean("inline_install") && !readOnly && !r.auto && !isSkipped) { val bb = M3.tint(col, 22f); val ink = M3.ink(col, bb, 4.5)
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER; background = M3.rounded(bb, 11f, ctx); minimumWidth = ctx.dpi(30); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
                            if (r.inProgress) addView(M3.text(ctx, 10f, 700, ink).apply { text = r.pct?.let { "${it.roundToInt()} %" } ?: M3.t(ctx, "updates_installing") })
                            else if (confirming == r.id) addView(M3.text(ctx, 10f, 700, ink).apply { text = M3.t(ctx, "updates_confirm") })
                            else addView(IconView(ctx, 16, false).apply { set("mdi:tray-arrow-down", ink, false) })
                            if (!r.inProgress) setOnClickListener { install(r) } }, LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginStart = ctx.dpi(10) }) }
                    setOnClickListener { M3DetailSheet.open(p, card, r.id) } }
            }
            fun list(rs: List<Row>, skippedList: Boolean) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                for (r in rs) addView(row(r, skippedList), LinearLayout.LayoutParams(-1, ctx.dpi(48)).apply { if (childCount > 0) topMargin = ctx.dpi(6) }) }
            val maxV = card.optInt("max_visible", 5)
            val visible = if (maxV > 0) rest.take(maxV) else rest; val overflow = if (maxV > 0) rest.drop(maxV) else emptyList()
            if (visible.isNotEmpty()) f.add(list(visible, false))
            if (overflow.isNotEmpty()) {
                val bg = M3.tint(updColor, 14f)
                f.add(toggle("mdi:package-up", "${overflow.size} " + M3.t(ctx, if (expanded) (if (overflow.size == 1) "updates_hide_more_one" else "updates_hide_more") else (if (overflow.size == 1) "updates_show_more_one" else "updates_show_more")),
                    bg, M3.ink(updColor, bg, 4.5), expanded, 44, 13f) { expanded = !expanded; render() }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
                if (expanded) f.add(list(overflow, false))
            }
            if (card.optBoolean("show_skipped", true) && skipped.isNotEmpty()) f.add(list(skipped, true))
            fun compact(rs: List<Row>, unreachable: Boolean) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; alpha = 0.7f
                for (r in rs) addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(M3.tint(C.TEXT, 4f), 14f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); if (unreachable) alpha = 0.75f
                    addView(IconView(ctx, 15, false).apply { if (unreachable) { set("mdi:cloud-off-outline", sec, false); alpha = 0.5f } else set("mdi:check", OK, false) })
                    addView(M3.text(ctx, 11f, 400).apply { text = r.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                    addView(M3.text(ctx, 10f, 400, sec).apply { text = if (unreachable) M3.t(ctx, "updates_group_${r.group}") else r.installed ?: ""; alpha = 0.6f })
                    setOnClickListener { M3DetailSheet.open(p, card, r.id) } }, LinearLayout.LayoutParams(-1, ctx.dpi(36)).apply { if (childCount > 0) topMargin = ctx.dpi(4) }) }
            if (card.optBoolean("show_uptodate", true) && upToDate.isNotEmpty()) {
                val bg = M3.tint(OK, 14f)
                f.add(toggle("mdi:check-circle-outline", M3.t(ctx, "updates_uptodate", "n" to upToDate.size), bg, M3.ink(OK, bg, 3.0), expandedOk, 44, 13f) { expandedOk = !expandedOk; render() },
                    LinearLayout.LayoutParams(-1, ctx.dpi(44)))
                if (expandedOk) f.add(compact(upToDate, false))
            }
            if (off.isNotEmpty()) {
                f.add(toggle("mdi:cloud-off-outline", M3.t(ctx, "updates_unavailable", "n" to off.size), M3.tint(C.TEXT, 5f), sec, expandedOff, 36, 12f) { expandedOff = !expandedOff; render() }.apply { alpha = 0.6f },
                    LinearLayout.LayoutParams(-1, ctx.dpi(36)))
                if (expandedOff) f.add(compact(off, true))
            }
        }
        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        val bound = HashSet<String>()
        fun bindAll() { for (id in ids() + listOfNotNull(M3.str(card, "backup_entity"))) {
            if (bound.add(id)) p.bind(id) { render() }
            if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } } }
        bindAll(); render()
        if (auto) f.postDelayed({ if (f.isAttachedToWindow) { bindAll(); render() } }, 4000)
        return f
    }
}
