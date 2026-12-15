package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * m3-availability-card (src/m3-availability-card.ts + shared/availability.ts): nicht erreichbare Geräte, eine Zeile je Gerät.
 * Ein Gerät ist offline, wenn alle entscheidenden Entitäten unavailable sind (ohne Knöpfe/Updates/Events, Diagnose/Config,
 * Helfer-Plattformen; nur die häufigste eigene Integration). Gruppen „Gerade ausgefallen“ (< recent_minutes) / „Länger offline“,
 * ab critical_hours rot. Kopf 44 mit Zahl 36/700 bzw. „Alle online“-Pille, Integrations-Chips (36/18), Zeilen 60 (18/5),
 * Symbol 40/14 mit Abzeichen, Glocke 44/12 (Stummschalten, lang: Dauer wählen), „+N weitere“, Stumm-Chip mit Liste.
 */
object M3AvailabilityCard : CardType {
    override val types = setOf("custom:m3-availability-card")
    override val specs = mapOf("custom:m3-availability-card" to """{"keys": ["accent_color", "animation", "card_background", "card_version", "corners", "critical_color", "critical_hours", "detail_mode", "detail_options", "exclude", "glass_background", "icon", "ignore_diagnostic", "include", "include_orphan_entities", "max_items", "mute_default", "notify_automation_id", "notify_back", "notify_enabled", "notify_message", "notify_minutes", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "radius", "recent_minutes", "secondary_text_color", "show_filters", "stale_hours", "stale_integrations", "text_color", "title", "warn_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val IGNORED = setOf("button", "event", "update", "scene", "image", "notify", "tts", "stt", "conversation", "automation", "script", "zone", "person",
        "sun", "input_boolean", "input_number", "input_select", "input_text", "input_datetime", "input_button", "counter", "timer", "schedule", "tag")
    private val HELPERS = setOf("utility_meter", "template", "derivative", "integration", "statistics", "min_max", "group", "threshold", "filter", "trend",
        "switch_as_x", "history_stats", "counter", "compensation")
    private val PRIMARY = listOf("light", "switch", "climate", "cover", "media_player", "lock", "fan", "vacuum", "camera", "sensor", "binary_sensor")

    private val NAMES = mapOf("zigbee2mqtt" to "Zigbee2MQTT", "mqtt" to "MQTT", "zha" to "ZHA", "zwave_js" to "Z-Wave", "shelly" to "Shelly", "frigate" to "Frigate",
        "esphome" to "ESPHome", "tapo_control" to "Tapo", "tapo" to "Tapo", "tplink" to "TP-Link", "hue" to "Hue", "tradfri" to "IKEA", "matter" to "Matter",
        "homekit_controller" to "HomeKit", "sonos" to "Sonos", "cast" to "Google Cast", "tuya" to "Tuya", "xiaomi_miio" to "Xiaomi", "roborock" to "Roborock",
        "ecoflow_cloud" to "EcoFlow", "better_thermostat" to "Better Thermostat", "fritz" to "FRITZ!Box", "unifi" to "UniFi", "remote_homeassistant" to "Remote HA",
        "mobile_app" to "Companion", "bambu_lab" to "Bambu Lab", "motioneye" to "motionEye", "tasmota" to "Tasmota", "tuya_local" to "Tuya Local",
        "midea_ac_lan" to "Midea AC LAN", "smartthings" to "SmartThings", "home_connect" to "Home Connect", "petkit" to "PetKit", "glances" to "Glances", "wled" to "WLED",
        "reolink" to "Reolink", "octoprint" to "OctoPrint", "google_cast" to "Google Cast", "androidtv_remote" to "Android TV", "samsungtv" to "Samsung TV",
        "spotify" to "Spotify", "synology_dsm" to "Synology", "ipp" to "IPP")

    private class Dev(val key: String, val name: String, val area: String?, val integration: String?, val entities: List<String>, val primary: String)
    private class Flag(val unit: Dev, val since: Long)

    private fun glob(p: String, s: String) = Regex("^" + Regex.escape(p).replace("\\*", "\\E.*\\Q").replace("\\?", "\\E.\\Q") + "$").matches(s)
    private fun strs(o: JSONObject?, k: String) = M3.list(o?.optJSONArray(k)).map { it.toString() }

    private fun index(p: Panel, card: JSONObject): List<Dev> {
        val ignoreDiag = M3.bool(card, "ignore_diagnostic", true)
        val inc = card.optJSONObject("include"); val exc = card.optJSONObject("exclude")
        fun entOk(id: String): Boolean {
            if (M3.domain(id) in IGNORED) return false
            if (ignoreDiag && Registry.categoryOf(id) != null) return false
            if (strs(exc, "entities").any { glob(it, id) }) return false
            return true
        }
        val out = ArrayList<Dev>()
        for ((dev, ents) in Registry.deviceEntities()) {
            if (Registry.isServiceDevice(dev)) continue
            val all = ents.filter { entOk(it) }
            if (all.isEmpty()) continue
            val own = all.filter { Registry.platformOf(it)?.let { pl -> pl !in HELPERS } ?: true }
            val integ = own.mapNotNull { Registry.platformOf(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val list = if (integ != null) own.filter { Registry.platformOf(it) == integ } else own
            if (list.isEmpty()) continue
            val areaId = list.firstNotNullOfOrNull { Registry.areaIdOf(it) }
            if (integ != null && integ in strs(exc, "integrations")) continue
            if (areaId != null && areaId in strs(exc, "areas")) continue
            if (dev in strs(exc, "devices")) continue
            if (inc != null) {
                val ok = dev in strs(inc, "devices") || (integ != null && integ in strs(inc, "integrations")) || (areaId != null && areaId in strs(inc, "areas")) ||
                    list.any { id -> strs(inc, "entities").any { glob(it, id) } }
                if (!ok) continue
            }
            val primary = PRIMARY.firstNotNullOfOrNull { d -> list.firstOrNull { M3.domain(it) == d } } ?: list.first()
            out += Dev(dev, Registry.deviceName(dev) ?: primary, Registry.deviceAreaName(dev) ?: Registry.area(primary), integ, list, primary)
        }
        return out
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val prefs = ctx.getSharedPreferences("m3cards", 0)
        val f = M3Frame(p, card)
        val warn = M3.color(card.opt("warn_color")) ?: M3.LIGHT
        val crit = M3.color(card.opt("critical_color")) ?: M3.HEAT
        val ok = M3.color(card.opt("accent_color")) ?: M3.OK
        val recentMs = card.optDouble("recent_minutes", 60.0) * 60_000
        val critH = card.optDouble("critical_hours", 24.0)
        val critMs = critH * 3_600_000
        val maxItems = card.optInt("max_items", 10)
        var filter = "all"; var showAll = false; var mutedOpen = false
        var units: List<Dev> = emptyList(); var lastIndex = 0L
        val realSince = HashMap<String, Long>(); val asked = HashSet<String>()
        var unav: Map<String, Long>? = null   // unavailable-Entitäten → last_changed (ms), aus HA-Vorlage

        fun mutes(): JSONObject = try { JSONObject(prefs.getString("avail_mutes", "{}")!!) } catch (_: Exception) { JSONObject() }
        fun saveMutes(m: JSONObject) = prefs.edit().putString("avail_mutes", m.toString()).apply()
        fun isMuted(m: JSONObject, k: String, now: Long): Boolean = m.optJSONObject(k)?.let { e -> e.isNull("until") || e.optLong("until") > now } ?: false
        fun dur(ms: Long): String { val m = (ms / 60_000).toInt()
            return when { m < 60 -> M3.t(ctx, "avail_dur_minutes").replace("{n}", "${maxOf(1, m)}"); m < 1440 -> M3.t(ctx, "avail_dur_hours").replace("{n}", "${m / 60}")
                m < 2880 -> M3.t(ctx, "avail_dur_day"); else -> M3.t(ctx, "avail_dur_days").replace("{n}", "${m / 1440}") } }
        fun integName(i: String?) = i?.let { NAMES[it] ?: it.replaceFirstChar { c -> c.uppercase() }.replace('_', ' ') } ?: ""

        // Kopf
        val headBg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f) }
        val headIcon = IconView(ctx, 24, false).apply { gravity = Gravity.CENTER }
        val title = M3.text(ctx, 16f, 700); val sub = M3.text(ctx, 13f, 400).apply { alpha = 0.65f }
        val heroN = M3.text(ctx, 36f, 700).apply { includeFontPadding = false; letterSpacing = -0.02f }
        val heroU = M3.text(ctx, 15f, 600)
        val heroOf = M3.text(ctx, 12f, 400).apply { alpha = 0.65f; gravity = Gravity.END }
        val hero = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM or Gravity.END
                addView(heroN); addView(heroU, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4); bottomMargin = ctx.dpi(3) }) })
            addView(heroOf) }
        val okPill = M3.text(ctx, 13f, 700).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); text = M3.t(ctx, "avail_ok_pill") }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(FrameLayout(ctx).apply { background = headBg; addView(headIcon, FrameLayout.LayoutParams(-1, -1)) }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(sub) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
            addView(hero, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
            addView(okPill, LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginStart = ctx.dpi(12) }) }
        f.add(header)
        val chips = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8))
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val mutedBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        f.add(chips); f.add(body); f.add(mutedBox)

        lateinit var render: () -> Unit
        fun mute(u: Dev, kind: String) {
            val m = mutes(); val now = System.currentTimeMillis()
            val until: Long? = when (kind) { "1h" -> now + 3_600_000; "7d" -> now + 604_800_000; "forever", "permanent" -> null; else -> now + 86_400_000 }
            m.put(u.key, JSONObject().put("until", until ?: JSONObject.NULL).put("permanent", kind == "permanent").put("since", now))
            saveMutes(m)
            val msg = when (kind) { "permanent" -> M3.t(ctx, "avail_muted_permanent"); "forever" -> M3.t(ctx, "avail_muted_forever")
                else -> M3.t(ctx, "avail_muted_for").replace("{t}", M3.t(ctx, "avail_mute_$kind")) }.replace("{name}", u.name)
            android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
            render()
        }
        fun row(fl: Flag, now: Long, first: Boolean, last: Boolean): View {
            val critical = now - fl.since >= critMs
            val col = if (critical) crit else warn
            val rowBg = M3.tint(col, if (critical) 14f else 12f)
            val R = ctx.dpf(18f); val r = ctx.dpf(5f)
            val bg = GradientDrawable().apply { setColor(rowBg); cornerRadii = floatArrayOf(if (first) R else r, if (first) R else r, if (first) R else r, if (first) R else r,
                if (last) R else r, if (last) R else r, if (last) R else r, if (last) R else r) }
            val ink = M3.ink(col, rowBg, 4.5)
            val iconBg = M3.tint(col, if (critical) 24f else 22f)
            val ic = FrameLayout(ctx).apply { clipChildren = false
                addView(FrameLayout(ctx).apply { background = M3.rounded(iconBg, 14f, ctx)
                    addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(M3.icon(JSONObject(), fl.unit.primary, p.state(fl.unit.primary)), ink, false) }, FrameLayout.LayoutParams(-1, -1)) },
                    FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                addView(FrameLayout(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col); setStroke(ctx.dpi(2), M3.surface) }
                    addView(IconView(ctx, 12, false).apply { gravity = Gravity.CENTER; set("mdi:close", 0xFF1C1C1C.toInt(), false) }, FrameLayout.LayoutParams(-1, -1)) },
                    FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { leftMargin = ctx.dpi(26); topMargin = ctx.dpi(26) }) }
            val parts = listOfNotNull(fl.unit.area, integName(fl.unit.integration).ifEmpty { null }).joinToString(" · ")
            val subRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                if (parts.isNotEmpty()) { addView(M3.text(ctx, 13f, 400).apply { alpha = 0.65f; text = parts }, LinearLayout.LayoutParams(0, -2, 1f).apply { weight = 0f; width = -2 })
                    addView(M3.text(ctx, 13f, 400).apply { alpha = 0.65f; text = "·" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5); marginEnd = ctx.dpi(5) }) }
                addView(M3.text(ctx, 13f, 600, ink).apply { text = M3.t(ctx, "avail_since").replace("{t}", dur(now - fl.since)) }) }
            val bellBg = GradientDrawable().apply { cornerRadius = ctx.dpf(12f); setStroke(ctx.dpi(1), M3.tint(C.TEXT, 18f)) }
            val bell = FrameLayout(ctx).apply { background = bellBg
                addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set("mdi:bell-off-outline", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener { mute(fl.unit, card.optString("mute_default", "24h")) }
                setOnLongClickListener { v ->
                    PopupMenu(ctx, v).apply { val ks = listOf("1h", "24h", "7d", "forever", "permanent")
                        ks.forEachIndexed { i, k -> menu.add(0, i, i, M3.t(ctx, "avail_mute_$k")) }
                        setOnMenuItemClickListener { mi -> mute(fl.unit, ks[mi.itemId]); true } }.show(); true } }
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = bg; minimumHeight = ctx.dpi(60)
                setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
                addView(ic, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(M3.text(ctx, 15f, 600).apply { text = fl.unit.name }); addView(subRow) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
                addView(bell, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(12) })
                setOnClickListener { M3DetailSheet.open(p, card, fl.unit.primary) } }
        }
        fun pillBtn(text: String, chevOpen: Boolean?, icon: String?, onClick: () -> Unit) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(M3.tint(C.TEXT, 8f), 18f, ctx)
            icon?.let { addView(IconView(ctx, 18, false).apply { set(it, C.TEXT, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) }) }
            addView(M3.text(ctx, 13f, 600).apply { this.text = text })
            chevOpen?.let { addView(IconView(ctx, 18, false).apply { set("mdi:chevron-down", C.TEXT, false); rotation = if (it) 180f else 0f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }
            setOnClickListener { onClick() } }

        var lastSig = ""
        render = r@{
            val now = System.currentTimeMillis()
            if (units.isEmpty() || now - lastIndex > 300_000) { units = index(p, card); lastIndex = now }
            val m = mutes()
            // Stummschaltungen „bis wieder online“ verfallen, wenn das Gerät zurück ist
            val ua = unav ?: return@r
            val flagged = units.mapNotNull { u ->
                if (u.entities.any { it !in ua }) null
                else Flag(u, u.entities.maxOf { ua[it] ?: 0L }.takeIf { it > 0 } ?: now)
            }
            val off = flagged.map { it.unit.key }.toSet()
            asked.retainAll(off); realSince.keys.retainAll(off)
            val ask = flagged.filter { it.unit.key !in asked }
            if (ask.isNotEmpty()) p.client?.takeIf { it.ready }?.let { c ->
                ask.forEach { asked += it.unit.key }
                val ws = now - 30L * 86_400_000
                c.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(ws))
                    .put("entity_ids", org.json.JSONArray(ask.map { it.unit.primary })).put("minimal_response", true).put("no_attributes", true)
                    .put("significant_changes_only", false)) { okR, msg ->
                    val res = msg.optJSONObject("result")
                    if (okR && res != null) f.post {
                        for (fl in ask) {
                            val rows = res.optJSONArray(fl.unit.primary) ?: continue
                            var start: Long? = null
                            for (i in rows.length() - 1 downTo 0) {
                                val o = rows.optJSONObject(i) ?: continue
                                val at = ((if (o.has("lc")) o.optDouble("lc") else o.optDouble("lu", Double.NaN)) * 1000)
                                val st = if (o.isNull("s")) null else o.optString("s")
                                if (st == null || st == "unavailable" || st == "unknown" || st.isEmpty()) { if (!at.isNaN()) start = at.toLong(); continue }
                                break
                            }
                            start?.let { realSince[fl.unit.key] = if (it <= ws + 60_000) ws else it }
                        }
                        lastSig = ""; render()
                    }
                }
            }
            val flagged2 = flagged.map { fl -> realSince[fl.unit.key]?.let { Flag(fl.unit, minOf(it, fl.since)) } ?: fl }
            var changed = false
            m.keys().asSequence().toList().forEach { k -> val e = m.optJSONObject(k); if (k !in off && e?.optBoolean("permanent") != true) { m.remove(k); changed = true } }
            if (changed) saveMutes(m)
            val visible = flagged2.filter { !isMuted(m, it.unit.key, now) }
            val muted = flagged2.filter { isMuted(m, it.unit.key, now) }
            val sig = visible.joinToString { it.unit.key + (now - it.since) / 60_000 } + "|" + muted.size + filter + showAll + mutedOpen + units.size
            if (sig == lastSig) return@r
            lastSig = sig
            val counts = visible.groupingBy { it.unit.integration ?: "" }.eachCount()
            if (filter != "all" && filter !in counts) filter = "all"
            val shown = if (filter == "all") visible else visible.filter { (it.unit.integration ?: "") == filter }
            val sorted = shown.sortedByDescending { it.since }
            val recent = sorted.filter { now - it.since < recentMs }; val longer = sorted.filter { now - it.since >= recentMs }
            val ordered = recent + longer
            val limit = if (maxItems > 0 && !showAll) maxItems else Int.MAX_VALUE
            val keep = ordered.take(limit).map { it.unit.key }.toSet()
            val hidden = maxOf(0, ordered.size - keep.size)
            val critCount = visible.count { now - it.since >= critMs }
            val allOk = visible.isEmpty()
            val hc = if (allOk) ok else if (critCount > 0) crit else warn
            val hbg = M3.tint(hc, 22f)
            headBg.setColor(hbg); headIcon.set(if (allOk) "mdi:wifi" else M3.str(card, "icon") ?: "mdi:wifi-off", M3.ink(hc, hbg, 3.0), false)
            title.text = M3.str(card, "title") ?: M3.t(ctx, "avail_title")
            sub.text = when {
                allOk -> M3.t(ctx, "avail_ok_watched").replace("{n}", "${units.size}")
                critCount > 0 -> if (critH == 24.0) (if (critCount == 1) M3.t(ctx, "avail_sub_critical_one") else M3.t(ctx, "avail_sub_critical_many").replace("{n}", "$critCount"))
                    else M3.t(ctx, "avail_sub_critical_hours").replace("{n}", "$critCount").replace("{h}", M3.fmt(critH))
                longer.isNotEmpty() -> M3.t(ctx, "avail_sub_mixed").replace("{n}", "${visible.count { now - it.since >= recentMs }}")
                else -> M3.t(ctx, "avail_sub_recent")
            }
            hero.visibility = if (allOk) View.GONE else View.VISIBLE; okPill.visibility = if (allOk) View.VISIBLE else View.GONE
            val okBg = M3.tint(ok, 20f); okPill.background = M3.rounded(okBg, 15f, ctx); okPill.setTextColor(M3.ink(ok, okBg, 4.5))
            heroN.text = "${visible.size}"; heroN.setTextColor(hc); heroU.text = M3.t(ctx, "avail_offline"); heroU.setTextColor(hc)
            heroOf.text = M3.t(ctx, "avail_of").replace("{n}", "${units.size}")
            // Chips
            chips.removeAllViews()
            val showChips = M3.bool(card, "show_filters", true) && counts.size > 1
            chips.visibility = if (showChips) View.VISIBLE else View.GONE
            if (showChips) (listOf("all" to visible.size) + counts.entries.sortedByDescending { it.value }.map { it.key to it.value }).forEach { (k, n) ->
                val act = filter == k
                chips.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(if (act) 10f else 18f); if (act) setColor(M3.tint(C.PRIMARY, 22f)) else setStroke(ctx.dpi(1), M3.tint(C.TEXT, 18f)) }
                    addView(M3.text(ctx, 14f, 600).apply { text = if (k == "all") M3.t(ctx, "avail_all") else integName(k.ifEmpty { null }) })
                    addView(M3.text(ctx, 14f, 600).apply { alpha = 0.6f; text = "$n" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                    layoutParams = android.view.ViewGroup.LayoutParams(-2, ctx.dpi(36))
                    setOnClickListener { filter = k; showAll = false; render() } })
            }
            body.removeAllViews()
            body.visibility = if (allOk) View.GONE else View.VISIBLE
            fun group(titleKey: String, rows: List<Flag>) {
                val rs = rows.filter { it.unit.key in keep }; if (rs.isEmpty()) return
                body.addView(M3.text(ctx, 13f, 600).apply { alpha = 0.65f; text = M3.t(ctx, titleKey); setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0) },
                    M3.lp().apply { if (body.childCount > 0) topMargin = ctx.dpi(12) })
                rs.forEachIndexed { i, fl -> body.addView(row(fl, now, i == 0, i == rs.size - 1), M3.lp().apply { topMargin = ctx.dpi(if (i == 0) 6 else 3) }) }
            }
            group("avail_group_recent", recent); group("avail_group_longer", longer)
            if (hidden > 0 || (showAll && maxItems > 0 && ordered.size > maxItems))
                body.addView(pillBtn(if (showAll) M3.t(ctx, "avail_less") else M3.t(ctx, "avail_more").replace("{n}", "$hidden"), showAll, null) { showAll = !showAll; render() },
                    LinearLayout.LayoutParams(-2, ctx.dpi(36)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ctx.dpi(12) })
            mutedBox.removeAllViews()
            mutedBox.visibility = if (muted.isEmpty()) View.GONE else View.VISIBLE
            if (muted.isNotEmpty()) {
                mutedBox.addView(pillBtn(M3.t(ctx, "avail_muted_chip").replace("{n}", "${muted.size}"), mutedOpen, "mdi:bell-off-outline") { mutedOpen = !mutedOpen; render() },
                    LinearLayout.LayoutParams(-2, ctx.dpi(36)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                if (mutedOpen) for (fl in muted) mutedBox.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.dpi(10), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
                    addView(IconView(ctx, 18, false).apply { set(M3.icon(JSONObject(), fl.unit.primary, p.state(fl.unit.primary)), C.TEXT, false); alpha = 0.7f })
                    addView(M3.text(ctx, 13f, 500).apply { text = fl.unit.name }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                    addView(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; text = if (m.optJSONObject(fl.unit.key)?.optBoolean("permanent") == true) M3.t(ctx, "avail_muted_tag_permanent") else dur(now - fl.since) })
                    addView(FrameLayout(ctx).apply { addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:bell-ring-outline", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener { val mm = mutes(); mm.remove(fl.unit.key); saveMutes(mm)
                            android.widget.Toast.makeText(ctx, M3.t(ctx, "avail_unmuted").replace("{name}", fl.unit.name), android.widget.Toast.LENGTH_SHORT).show(); render() } },
                        LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = ctx.dpi(6) }) }, M3.lp().apply { topMargin = ctx.dpi(6) })
            }
        }
        // lokal liegen nur abonnierte Zustände: unavailable-Entitäten samt Zeit per Vorlage aus HA (HA drosselt auf 1/min)
        M3.templateList(p, "{% set ns = namespace(o=[]) %}{% for s in states if s.state == 'unavailable' %}{% set ns.o = ns.o + [[s.entity_id, (as_timestamp(s.last_changed) * 1000) | int]] %}{% endfor %}{{ ns.o | tojson }}") { a ->
            unav = (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { e -> e.optString(0) to e.optLong(1) } }.toMap()
            lastSig = ""; render()
        }
        val tick = object : Runnable { override fun run() { render(); f.postDelayed(this, if (units.isEmpty()) 3000 else 15_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        return f
    }
}
