package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date

/**
 * m3-network-card (src/m3-network-card.ts, shared/network*.ts): Geräte im Netz aus device_tracker (Liste/Integrationen)
 * und Client-Listen-Attributen. Kopf (Symbol 44/16, Held „n Geräte online“ 36/700), Router-Kacheln, Hinweis neu/Probleme
 * (min 56/22), Suche 44/22, Filter-Chips 36/18, Zeilen min 60 (Gruppe, Radius 18/5, Symbol 40/14, Abzeichen 14),
 * „Bekannt“/„Benennen“ 40/20, mehr 44/22. Bekannte Geräte per frontend user data (m3_network_known), Detailblatt.
 */
object M3NetworkCard : CardType {
    override val types = setOf("custom:m3-network-card")
    override val specs = mapOf("custom:m3-network-card" to """{"keys": ["accent_color", "animation", "card_background", "card_version", "clients_attribute", "clients_entity", "corners", "detail_mode", "detail_options", "device_trackers", "glass_background", "icon", "integrations", "ip_conflict", "max_items", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_new", "notify_service", "notify_time", "notify_title", "notify_weekday", "overrides", "problem_template", "radius", "random_mac_handling", "reconnect_threshold", "reconnects", "router", "secondary_text_color", "show_filters", "show_offline", "show_search", "text_color", "title", "weak_signal_below"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val NEW = 0xFF6BA7DC.toInt(); private const val WARN = 0xFFF0C46E.toInt(); private const val BAD = 0xFFE57368.toInt(); private const val OK = 0xFF81C784.toInt()
    private const val KEY = "m3_network_known"

    class Dev(val key: String, var mac: String?, var ip: String?, var host: String?, var haName: String?, var maker: String?, var entity: String?, var online: Boolean,
        var conn: String?, var band: String?, var ssid: String?, var signal: Double?, var lastSeen: Long?, val randomMac: Boolean)
    class Known(var first: Long, var last: Long?, var known: Boolean, var name: String?, var icon: String?, var ignored: Boolean, var notified: Boolean, var ip: String?, var host: String?) {
        fun json(): JSONObject = JSONObject().put("first", first).put("known", known).apply { last?.let { put("last", it) }; name?.let { put("name", it) }; icon?.let { put("icon", it) }
            if (ignored) put("ignored", true); if (notified) put("notified", true); ip?.let { put("ip", it) }; host?.let { put("host", it) } }
        fun copy() = Known(first, last, known, name, icon, ignored, notified, ip, host)
    }
    private class Row(val d: Dev, val name: String?, val icon: String, val isNew: Boolean, val first: Long?, val last: Long?, val problems: List<Pair<String, String?>>, val fixedIp: Boolean)

    private fun s(v: Any?): String? = v?.takeIf { it != JSONObject.NULL }?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "--" && it.lowercase() != "unknown" && it.lowercase() != "unavailable" }
    private fun n(v: Any?): Double? = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull()
    fun mac(raw: Any?): String? { val h = (raw as? String)?.replace(Regex("[^0-9a-fA-F]"), "") ?: return null; if (h.length != 12) return null; return h.uppercase().chunked(2).joinToString(":") }
    private fun randomMac(m: String?) = m?.substring(0, 2)?.toIntOrNull(16)?.let { it and 2 != 0 } ?: false
    private fun connOf(a: JSONObject): String? {
        if (a.opt("is_wired") == true || a.opt("wired") == true) return "wired"; if (a.opt("is_wired") == false || a.opt("wired") == false) return "wireless"
        val c = (a.optString("connection").ifEmpty { a.optString("connection_type").ifEmpty { a.optString("interface") } }).lowercase()
        if (Regex("wired|lan|ethernet|eth").containsMatchIn(c) && !c.contains("wlan")) return "wired"
        if (Regex("wireless|wlan|wifi|wi-fi|802\\.11").containsMatchIn(c)) return "wireless"
        if (s(a.opt("ssid")) != null || s(a.opt("essid")) != null || n(a.opt("rssi") ?: a.opt("signal") ?: a.opt("signal_strength")) != null) return "wireless"
        return null }
    private fun bandOf(a: JSONObject): String? { val b = s(a.opt("band") ?: a.opt("radio") ?: a.opt("radio_proto") ?: a.opt("channel_band"))
        if (b == null) { val ch = n(a.opt("channel")) ?: return null; return if (ch > 14) "5 GHz" else "2,4 GHz" }
        val l = b.lowercase().replace(",", ".")
        return when { l.contains("2.4") || l in setOf("ng", "2g", "b", "g") -> "2,4 GHz"; l.contains("6g") || l.contains("6 ghz") || l == "6e" -> "6 GHz"; l.contains("5") || l in setOf("na", "ac", "ax") -> "5 GHz"; else -> b } }
    private fun sigOf(a: JSONObject) = n(a.opt("signal_strength") ?: a.opt("rssi") ?: a.opt("signal"))?.takeIf { it < 0 }
    private fun seenOf(a: JSONObject, fb: Long?): Long? { for (k in listOf("last_time_reachable", "last_seen", "last_activity")) { val v = a.opt(k) ?: continue; if (v == JSONObject.NULL) continue
        val t = if (v is Number) v.toDouble().let { if (it < 1e12) (it * 1000).toLong() else it.toLong() } else try { java.time.OffsetDateTime.parse(v.toString()).toInstant().toEpochMilli() } catch (e: Exception) { null }
        if (t != null) return t }; return fb }
    private val ICONS = listOf(
        "iphone|android|galaxy|pixel|phone|handy|smartphone|oneplus|xiaomi|redmi|oppo|huawei|s2\\d|note\\d" to "mdi:cellphone", "ipad|tablet|tab[\\s-]|kindle|surface" to "mdi:tablet",
        "watch|uhr" to "mdi:watch", "macbook|laptop|notebook|thinkpad|mbp" to "mdi:laptop", "desktop|imac|\\bpc\\b|computer|workstation" to "mdi:monitor",
        "\\btv\\b|fernseher|bravia|webos|tizen|roku|chromecast|fire[\\s-]?tv|apple[\\s-]?tv|shield" to "mdi:television", "nest|echo|alexa|sonos|homepod|speaker|lautsprecher" to "mdi:speaker",
        "cam|kamera|camera|doorbell|ring|intercom|frigate|reolink|tapo[\\s_-]?c" to "mdi:cctv", "printer|drucker|bambu|prusa|epson|brother|canon|hp[\\s-]?[a-z]*jet" to "mdi:printer",
        "plug|steckdose|shelly|tasmota|sonoff|socket|switch" to "mdi:power-socket-eu", "bulb|lamp|lampe|light|hue|wled|licht" to "mdi:lightbulb",
        "nas|server|openmediavault|synology|qnap|unraid|proxmox|raspberry|homeassistant|home[\\s-]?assistant" to "mdi:server", "repeater|router|access[\\s-]?point|mesh|re\\d{3}|fritz" to "mdi:router-wireless",
        "vacuum|roborock|roomba|saug" to "mdi:robot-vacuum", "wash|wasch|dryer|trockner|dishwasher|spül" to "mdi:washing-machine", "console|playstation|xbox|nintendo|switch" to "mdi:gamepad-variant",
        "car|auto|tesla|leapmotor" to "mdi:car", "esp|tuya|zigbee|sensor|ecoflow|petkit" to "mdi:chip").map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }
    private fun bars(dbm: Double?) = dbm?.let { if (it >= -55) 4 else if (it >= -65) 3 else if (it >= -75) 2 else 1 }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.DIM
        var filter = "all"; var query = ""; var showAll = false
        val knownMap = LinkedHashMap<String, Known>(); var knownReady = false
        val createdAt = System.currentTimeMillis()
        lateinit var syncLater: Runnable
        var reconnects = HashMap<String, Int>(); var histAt = 0L; var histKey = ""
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val overrides = card.optJSONArray("overrides")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        fun findOv(d: Dev) = overrides.firstOrNull { o -> (M3.str(o, "mac")?.let { mac(it) == d.mac } == true) || (M3.str(o, "entity")?.let { it == d.entity } == true) }
        fun trackerIds(): List<String> { val ids = strs("device_trackers").toMutableList(); val integ = strs("integrations").toSet()
            if (integ.isNotEmpty()) for (id in Registry.idsIn(setOf("device_tracker"))) if (Registry.platformOf(id) in integ && id !in ids) ids += id
            return ids }
        fun trackers() = trackerIds().filter { p.state(it) != null }
        fun sources() = card.opt("clients_entity").let { r -> when (r) { is JSONArray -> (0 until r.length()).map { r.opt(it) }; null, JSONObject.NULL -> emptyList(); else -> listOf(r) } }
            .mapNotNull { x -> if (x is JSONObject) x.takeIf { it.optString("entity").isNotEmpty() } else x?.toString()?.takeIf { it.isNotEmpty() }?.let { JSONObject().put("entity", it) } }
        fun collect(): List<Dev> {
            val list = ArrayList<List<Dev>>()
            list += trackers().map { id -> val st = p.state(id)!!; val a = st.attrs; val m = mac(a.opt("mac"))
                val dn = Registry.deviceOf(id)?.let { Registry.deviceName(it) }
                Dev(m ?: "entity:$id", m, s(a.opt("ip")), s(a.opt("host_name") ?: a.opt("hostname")), dn ?: s(a.opt("friendly_name")), s(a.opt("manufacturer") ?: a.opt("oui")), id,
                    st.state == "home", connOf(a), bandOf(a), s(a.opt("ssid") ?: a.opt("essid")), sigOf(a),
                    seenOf(a, if (st.state == "home") null else (System.currentTimeMillis() - (st.lc * 1000).toLong()).takeIf { st.lc > 0 }), randomMac(m)) }
            for (src in sources()) { val arr = p.state(src.optString("entity"))?.attrs?.optJSONArray(src.optString("attribute").ifEmpty { card.optString("clients_attribute").ifEmpty { "clients" } }) ?: continue
                list += (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { a -> val m = mac(a.opt("mac") ?: a.opt("mac_addr") ?: a.opt("mac_address"))
                    val ip = s(a.opt("ip") ?: a.opt("ip_addr") ?: a.opt("ip_address")); val k = m ?: ip?.let { "ip:$it" } ?: return@mapNotNull null
                    Dev(k, m, ip, s(a.opt("host_name") ?: a.opt("hostname") ?: a.opt("name")), null, s(a.opt("manufacturer") ?: a.opt("vendor")), null, a.opt("online") != false,
                        connOf(a) ?: M3.str(src, "connection"), bandOf(a), s(a.opt("ssid")), sigOf(a), seenOf(a, null), randomMac(m)) } }
            val by = LinkedHashMap<String, Dev>()
            for (l in list) for (d in l) { val h = by[d.key]; if (h == null) { by[d.key] = d; continue }
                if (h.mac == null) h.mac = d.mac; if (h.ip == null) h.ip = d.ip; if (h.host == null) h.host = d.host; if (h.haName == null) h.haName = d.haName; if (h.maker == null) h.maker = d.maker
                if (h.entity == null) h.entity = d.entity; if (h.conn == null) h.conn = d.conn; if (h.band == null) h.band = d.band; if (h.ssid == null) h.ssid = d.ssid; if (h.signal == null) h.signal = d.signal
                if (h.lastSeen == null) h.lastSeen = d.lastSeen }
            var devs = by.values.toList()
            when (card.optString("random_mac_handling").ifEmpty { "flag" }) {
                "ignore" -> devs = devs.filter { !it.randomMac }
                "merge_by_name" -> { val out = ArrayList<Dev>(); val byName = HashMap<String, Dev>()
                    for (d in devs.sortedBy { if (it.randomMac) 1 else 0 }) { val nm = (d.host ?: d.haName)?.lowercase(); val into = nm?.let { byName[it] }
                        if (d.randomMac && into != null) { into.online = into.online || d.online; if (into.ip == null) into.ip = d.ip; continue }
                        out += d; if (nm != null && !byName.containsKey(nm)) byName[nm] = d }
                    devs = out }
            }
            for (d in devs) findOv(d)?.let { o -> M3.str(o, "signal")?.let { sid -> p.state(sid)?.state?.toDoubleOrNull()?.let { d.signal = it } } }
            return devs
        }
        fun saveKnown() { val o = JSONObject(); for ((k, v) in knownMap) o.put(k, v.json())
            p.client?.request(JSONObject().put("type", "frontend/set_user_data").put("key", KEY).put("value", o)) { _, _ -> } }
        fun override(d: Dev): Triple<String?, String?, Boolean>? { val c = findOv(d); val st = knownMap[d.key]
            if (c == null && st?.name == null && st?.icon == null) return null
            return Triple(st?.name ?: c?.let { M3.str(it, "name") }, st?.icon ?: c?.let { M3.str(it, "icon") }, c?.optBoolean("fixed_ip") == true) }
        fun devName(d: Dev, o: Triple<String?, String?, Boolean>?) = o?.first ?: d.haName ?: d.host
        fun devIcon(d: Dev, o: Triple<String?, String?, Boolean>?): String { o?.second?.let { return it }
            val t = listOfNotNull(d.haName, d.host, d.maker).joinToString(" "); return ICONS.firstOrNull { it.first.containsMatchIn(t) }?.second ?: "mdi:help-network-outline" }
        var devices = listOf<Dev>()
        fun syncKnown() { if (!knownReady) return
            // Erst wenn alle gefundenen Tracker da sind (oder 15 s vergangen): sonst gälten Nachzügler beim ersten Lauf als neu.
            if (System.currentTimeMillis() - createdAt < 15_000 && trackerIds().any { p.state(it) == null }) { f.removeCallbacks(syncLater); f.postDelayed(syncLater, 2_000); return }; val now = System.currentTimeMillis(); val online = devices.filter { it.online }; if (online.isEmpty()) return
            val firstRun = knownMap.isEmpty(); var changed = false
            for (d in online) { val h = knownMap[d.key]
                if (h == null) { knownMap[d.key] = Known(now, now, firstRun, null, null, false, false, d.ip, d.host); changed = true }
                else if (h.last == null || now - h.last!! >= 600_000 || (d.ip != null && d.ip != h.ip) || (d.host != null && d.host != h.host)) { h.last = now; h.ip = d.ip ?: h.ip; h.host = d.host ?: h.host; changed = true } }
            val targets = strs("notify_service")
            if (M3.bool(card, "notify_new", false) && targets.isNotEmpty()) for (d in devices) { val e = knownMap[d.key] ?: continue
                if (!d.online || e.known || e.ignored || e.notified || d.randomMac) continue
                val nm = devName(d, override(d)) ?: M3.t(ctx, "net_unknown")
                for (t in targets) p.call("notify.$t", JSONObject(), JSONObject().put("title", M3.str(card, "title") ?: M3.t(ctx, "net_title")).put("message", M3.t(ctx, "net_notify_new").replace("{name}", nm).replace("{ip}", d.ip ?: "–")))
                e.notified = true; changed = true }
            if (changed) saveKnown() }
        lateinit var render: () -> Unit
        fun fetchReconnects() { if (!M3.bool(card, "reconnects", false)) return
            val pairs = devices.filter { it.entity != null }.map { it.entity!! to it.key }; val k = pairs.joinToString(",") { it.first }
            if (pairs.isEmpty() || (k == histKey && System.currentTimeMillis() - histAt < 600_000)) return; histKey = k; histAt = System.currentTimeMillis()
            p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(System.currentTimeMillis() - 86_400_000))
                .put("entity_ids", JSONArray(pairs.map { it.first })).put("minimal_response", true).put("no_attributes", true).put("significant_changes_only", false)) { ok, msg -> f.post {
                if (!ok) return@post; val res = msg.optJSONObject("result") ?: return@post; val next = HashMap<String, Int>()
                for ((e, key) in pairs) { val arr = res.optJSONArray(e); var c = 0; var prev: String? = null
                    if (arr != null) for (i in 0 until arr.length()) { val st = arr.optJSONObject(i)?.optString("s"); val v = if (st == "home") "home" else if (st == "not_home") "away" else null
                        if (v == null) continue; if (prev != null && v != prev) c++; prev = v }
                    next[key] = c }
                reconnects = next; render() } }
        }
        fun dur(since: Long): String { val m = maxOf(0L, (System.currentTimeMillis() - since) / 60_000).toInt()
            if (m < 60) return M3.t(ctx, "net_dur_minutes", "n" to maxOf(1, m)); val h = m / 60; if (h < 24) return M3.t(ctx, "net_dur_hours", "n" to h)
            val d = h / 24; return if (d == 1) M3.t(ctx, "net_dur_day") else M3.t(ctx, "net_dur_days", "n" to d) }
        fun dateTime(ms: Long) = SimpleDateFormat(if (I18n.locale.language == "de") "d. MMM, HH:mm" else "MMM d, HH:mm", I18n.locale).format(Date(ms))
        fun rows(): List<Row> {
            val byIp = devices.filter { it.online && it.ip != null }.groupBy { it.ip!! }
            val conflicts = HashSet<String>(); for (l in byIp.values) if (l.filter { !it.randomMac }.map { it.mac ?: it.key }.toSet().size > 1) l.forEach { conflicts += it.key }
            val weak = card.optDouble("weak_signal_below", -75.0); val rth = if (M3.bool(card, "reconnects", false)) card.optInt("reconnect_threshold", 10) else null
            val out = ArrayList<Row>(); val seen = HashSet<String>()
            for (d in devices) { seen += d.key; val e = knownMap[d.key]; if (e?.ignored == true) continue; val o = override(d)
                val pr = ArrayList<Pair<String, String?>>()
                if (d.online && d.signal != null && d.signal!! < weak) pr += "weak" to null
                reconnects[d.key]?.let { if (rth != null && it >= rth) pr += "reconnects" to it.toString() }
                if (card.optBoolean("ip_conflict", true) && d.key in conflicts) pr += "ip_conflict" to null
                out += Row(d, devName(d, o), devIcon(d, o), d.online && e != null && !e.known && !e.ignored, e?.first, d.lastSeen ?: e?.last, pr, o?.third == true) }
            for ((k, e) in knownMap) { if (k in seen || e.ignored || !e.known) continue
                val d = Dev(k, if (k.contains(':') && !k.startsWith("ip:") && !k.startsWith("entity:")) k else null, e.ip, e.host, null, null, null, false, null, null, null, null, e.last, false)
                val o = override(d); out += Row(d, devName(d, o), devIcon(d, o), false, e.first, e.last, emptyList(), o?.third == true) }
            val col = java.text.Collator.getInstance(I18n.locale).apply { strength = java.text.Collator.PRIMARY }
            fun rank(r: Row) = if (r.isNew) 0 else if (r.problems.isNotEmpty()) 1 else if (r.d.online) 2 else 3
            return out.sortedWith { a, b -> val c = rank(a) - rank(b); if (c != 0) c else col.compare(a.name ?: a.d.host ?: a.d.ip ?: "~", b.name ?: b.d.host ?: b.d.ip ?: "~") }
        }
        fun matches(r: Row, fl: String) = when (fl) { "new" -> r.isNew; "problems" -> r.problems.isNotEmpty(); "wifi" -> r.d.online && r.d.conn == "wireless"; "lan" -> r.d.online && r.d.conn == "wired"; "offline" -> !r.d.online; else -> true }
        fun search(r: Row, q: String): Boolean { val s0 = q.trim().lowercase(); if (s0.isEmpty()) return true; val m = r.d.mac?.lowercase() ?: ""
            return listOfNotNull(r.name, r.d.host, r.d.ip).any { it.lowercase().contains(s0) } || (s0.length >= 2 && (m.contains(s0) || m.replace(":", "").contains(s0.replace(Regex("[:-]"), "")))) }
        fun connText(r: Row): String { val d = r.d
            if (!d.online) return r.last?.let { M3.t(ctx, "net_offline_since", "t" to dur(it)) } ?: M3.t(ctx, "net_f_offline")
            if (d.conn == "wired") return M3.t(ctx, "net_lan")
            if (d.conn == "wireless") return listOfNotNull(M3.t(ctx, "net_wireless"), d.band, d.ssid, d.signal?.let { "${Math.round(it)} dBm" }).joinToString(" · ")
            return "" }
        fun problemText(pr: Pair<String, String?>) = when (pr.first) { "weak" -> M3.t(ctx, "net_p_weak"); "reconnects" -> M3.t(ctx, "net_p_reconnects", "n" to (pr.second ?: "")); "ip_conflict" -> M3.t(ctx, "net_p_ip_conflict"); else -> pr.second ?: "" }
        val okC = M3.color(card.opt("accent_color")?.takeIf { it != "primary" }) ?: OK
        fun tone(r: Row) = if (r.isNew) NEW else if (r.problems.isNotEmpty()) WARN else if (!r.d.online) sec else okC
        fun entryFor(r: Row) = knownMap[r.d.key]?.copy() ?: Known(System.currentTimeMillis(), if (r.d.online) System.currentTimeMillis() else null, false, null, null, false, false, r.d.ip, r.d.host)
        fun setEntry(r: Row, e: Known, msg: String) { knownMap[r.d.key] = e; saveKnown(); render(); android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show() }
        fun label(r: Row) = r.name ?: M3.t(ctx, "net_unknown")
        fun markKnown(r: Row) = setEntry(r, entryFor(r).apply { known = true }, M3.t(ctx, "net_marked_known").replace("{name}", label(r)))

        fun openSheet(r: Row, rename: Boolean) {
            if (!rename && r.d.entity != null && card.optString("detail_mode") == "more_info") { M3DetailSheet.open(p, card, r.d.entity!!); return }
            val d = r.d; val e = knownMap[d.key]
            val dlg = M3SheetDialog(p, card, label(r))
            fun fact(l: String, v: String) = dlg.content.addView(LinearLayout(ctx).apply { setPadding(0, ctx.dpi(6), 0, ctx.dpi(6))
                addView(M3.text(ctx, 13f, 400, sec).apply { text = l }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(M3.text(ctx, 13f, 600).apply { text = v; gravity = Gravity.END; maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1.6f)) })
            d.ip?.let { fact(M3.t(ctx, "net_d_ip"), it) }
            d.mac?.let { fact(M3.t(ctx, "net_d_mac"), it + if (d.randomMac) " · ${M3.t(ctx, "net_private")}" else "") }
            d.maker?.let { fact(M3.t(ctx, "net_d_maker"), it) }
            fact(M3.t(ctx, "net_d_connection"), connText(r).ifEmpty { "–" })
            e?.first?.let { fact(M3.t(ctx, "net_d_first"), dateTime(it)) }
            fact(M3.t(ctx, "net_d_last"), if (d.online) M3.t(ctx, "net_d_now") else r.last?.let { dateTime(it) } ?: "–")
            fun field(hint: String, v: String) = EditText(ctx).apply { setText(v); this.hint = hint; setSingleLine(); setTextColor(C.TEXT); textSize = 14f
                background = M3.rounded(M3.tint(C.TEXT, 7f), 14f, ctx); setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(14), ctx.dpi(10)) }
            val nameF = field(M3.t(ctx, "net_d_name"), e?.name ?: r.name ?: ""); val iconF = field(M3.t(ctx, "net_d_icon"), e?.icon ?: "")
            dlg.content.addView(nameF, M3.lp().apply { topMargin = ctx.dpi(12) }); dlg.content.addView(iconF, M3.lp().apply { topMargin = ctx.dpi(8) })
            if (rename) nameF.post { nameF.requestFocus() }
            if (e?.known == true) dlg.footerAction(M3.t(ctx, "net_d_forget"), false) { dlg.dismiss(); setEntry(r, entryFor(r).apply { known = false; notified = true }, M3.t(ctx, "net_unknown_again").replace("{name}", label(r))) }
            else if (r.isNew) dlg.footerAction(M3.t(ctx, "net_known"), false) { dlg.dismiss(); markKnown(r) }
            dlg.footerAction(M3.t(ctx, if (e?.ignored == true) "net_d_unignore" else "net_d_ignore"), false) { dlg.dismiss()
                setEntry(r, entryFor(r).apply { ignored = !ignored }, M3.t(ctx, "net_ignored").replace("{name}", label(r))) }
            dlg.footerAction(M3.t(ctx, "net_d_save"), true) { dlg.dismiss(); val nm = nameF.text.toString().trim(); val ic = iconF.text.toString().trim()
                setEntry(r, entryFor(r).apply { known = true; name = nm.ifEmpty { null }; icon = ic.ifEmpty { null } }, M3.t(ctx, "net_renamed").replace("{name}", nm.ifEmpty { label(r) })) }
            dlg.show()
        }

        val searchF = EditText(ctx).apply { setSingleLine(); background = null; setTextColor(C.TEXT); textSize = 15f; hint = M3.t(ctx, "net_search"); setHintTextColor(HaUi.alpha(sec, 0.8f)); setPadding(0, 0, 0, 0) }
        var searchDebounce: Runnable? = null
        searchF.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: Editable?) { val q = e?.toString() ?: ""; if (q == query) return; query = q; searchDebounce?.let { f.removeCallbacks(it) }
                searchDebounce = Runnable { render() }.also { f.postDelayed(it, 250) } } })

        render = render@{
            val hadFocus = searchF.hasFocus()
            f.removeAllViews()
            val rs = rows()
            val counts = LinkedHashMap<String, Int>(); for (fl in listOf("all", "new", "problems", "wifi", "lan", "offline")) counts[fl] = rs.count { matches(it, fl) }
            counts["all"] = rs.count { it.d.online }
            val fl = if (filter != "all" && counts[filter] == 0) "all" else filter
            val searching = query.trim().isNotEmpty(); val showOff = M3.bool(card, "show_offline", false)
            val listed = rs.filter { search(it, query) && (if (fl == "all") it.d.online || showOff || searching else matches(it, fl)) }
            val maxItems = card.optInt("max_items", 6); val limited = fl == "all" && !searching && !showAll && maxItems > 0
            val shown = if (limited) listed.take(maxItems) else listed; val hidden = listed.size - shown.size
            // Router
            val r = card.optJSONObject("router")
            fun st(k: String) = r?.let { M3.str(it, k) }?.let { p.state(it) }?.takeIf { it.state != "unavailable" && it.state != "unknown" }
            var rOnline: Boolean? = null; var since: Long? = null
            st("status")?.let { val v = it.state.lowercase(); rOnline = v in setOf("on", "online", "connected", "up", "home", "true", "ipv4_ipv6_connected", "ipv4_connected", "ipv6_connected") || (v.contains("connected") && !v.contains("disconnected")) }
            st("uptime")?.let { u -> val nv = u.state.toDoubleOrNull()
                val ts = try { java.time.OffsetDateTime.parse(u.state).toInstant().toEpochMilli() } catch (e: Exception) { null }
                if (u.attrs.optString("device_class") == "timestamp" || (nv == null && ts != null)) since = ts
                else if (nv != null) { val unit = u.attrs.optString("unit_of_measurement").ifEmpty { "s" }; since = System.currentTimeMillis() - (nv * when (unit) { "d" -> 86_400_000.0; "h" -> 3_600_000.0; "min" -> 60_000.0; else -> 1000.0 }).toLong() } }
            fun rate(k: String): Pair<String, String>? { val x = st(k) ?: return null; val v = x.state.toDoubleOrNull(); val unit = x.attrs.optString("unit_of_measurement").trim()
                val tbl = mapOf("bit/s" to 1e-6, "b/s" to 1e-6, "bps" to 1e-6, "kbit/s" to 1e-3, "Kbit/s" to 1e-3, "kbps" to 1e-3, "Mbit/s" to 1.0, "Mbps" to 1.0, "MBit/s" to 1.0, "Gbit/s" to 1e3, "Gbps" to 1e3,
                    "B/s" to 8e-6, "kB/s" to 8e-3, "KB/s" to 8e-3, "KiB/s" to 8 * 1.024e-3, "MB/s" to 8.0, "MiB/s" to 8 * 1.048576)
                val mb = v?.let { vv -> tbl[unit]?.let { vv * it } }
                return if (mb != null) M3Router.fmt(mb, if (mb < 100) 1 else 0).replace(Regex("[.,]0$"), "") to "Mbit/s" else v?.let { M3Router.fmt(it, 1).replace(Regex("[.,]0$"), "") to unit } }
            val noSource = strs("device_trackers").isEmpty() && strs("integrations").isEmpty() && sources().isEmpty()
            val routerOff = rOnline == false
            val headC = if (routerOff) BAD else okC; val headBg = M3.tint(headC, 22f)
            // Kopf
            f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(44)
                addView(FrameLayout(ctx).apply { background = M3.rounded(headBg, 16f, ctx)
                    addView(IconView(ctx, 24, false).apply { set(if (routerOff) "mdi:router-wireless-off" else M3.str(card, "icon") ?: "mdi:router-wireless", M3.ink(headC, headBg, 3.0), false) }, FrameLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24), Gravity.CENTER)) },
                    LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 16f, 700).apply { text = r?.let { M3.str(it, "name") } ?: M3.str(card, "title") ?: M3.t(ctx, "net_title"); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    val sub = if (routerOff) M3.t(ctx, "net_router_offline") else listOfNotNull(st("connection_type")?.state, since?.let { M3.t(ctx, "net_online_since", "t" to dur(it)) }).joinToString(" · ")
                    if (sub.isNotEmpty()) addView(M3.text(ctx, 13f, 400, sec).apply { text = sub; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                if (!noSource) addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    val hero = M3.fill(okC, 3.0)
                    addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                        addView(M3.text(ctx, 36f, 700, hero).apply { text = counts["all"].toString(); includeFontPadding = false; letterSpacing = -0.02f })
                        addView(M3.text(ctx, 15f, 600, hero).apply { text = M3.t(ctx, "net_devices") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4); bottomMargin = ctx.dpi(3) }) })
                    addView(M3.text(ctx, 12f, 400, sec).apply { text = M3.t(ctx, "net_online") }) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
            })
            // Kacheln
            val tiles = ArrayList<View>()
            fun tile(icon: String, lbl: String, value: String, unit: String, vc: Int = C.TEXT) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                setPadding(ctx.dpi(12), ctx.dpi(10), ctx.dpi(12), ctx.dpi(10)); background = M3.rounded(M3.tint(C.TEXT, 6f), 16f, ctx)
                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; addView(IconView(ctx, 14, false).apply { set(icon, sec, false) })
                    addView(M3.text(ctx, 12f, 400, sec).apply { text = lbl }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) })
                addView(M3.text(ctx, 18f, 700, vc).apply { text = android.text.SpannableStringBuilder(value).apply { val s0 = length; append(" $unit")
                    setSpan(android.text.style.AbsoluteSizeSpan(12, true), s0, length, 0); setSpan(android.text.style.ForegroundColorSpan(sec), s0, length, 0) }; maxLines = 1 }, M3.lp().apply { topMargin = ctx.dpi(2) }) }
            rate("download")?.let { tiles += tile("mdi:arrow-down", M3.t(ctx, "net_download"), it.first, it.second) }
            rate("upload")?.let { tiles += tile("mdi:arrow-up", M3.t(ctx, "net_upload"), it.first, it.second) }
            st("signal")?.state?.toDoubleOrNull()?.let { v -> val th = r?.optJSONObject("signal_thresholds"); val g = th?.optDouble("good", -90.0) ?: -90.0; val fa = th?.optDouble("fair", -105.0) ?: -105.0
                val q = if (v >= g) "good" else if (v >= fa) "fair" else "weak"
                tiles += tile("mdi:signal", M3.t(ctx, "net_signal"), M3.t(ctx, "net_q_$q"), "${Math.round(v)} dBm", when (q) { "good" -> M3.fill(okC, 3.0); "fair" -> M3.fill(WARN, 3.0); else -> BAD }) }
            st("latency")?.takeIf { it.state != "unavailable" && it.state != "unknown" }?.let { ls -> ls.state.toDoubleOrNull()?.takeIf { !it.isNaN() }?.let { raw ->
                val u = (ls.attrs.optString("unit_of_measurement").ifEmpty { "ms" }).trim().lowercase()
                val ms = if (u == "s") raw * 1000 else if (u == "µs" || u == "us") raw / 1000 else raw
                val th = r?.optJSONObject("latency_thresholds"); val g = th?.optDouble("good", 30.0) ?: 30.0; val fa = th?.optDouble("fair", 80.0) ?: 80.0
                val q = if (ms <= g) "good" else if (ms <= fa) "fair" else "weak"
                val msTx = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (ms < 10) 1 else 0 }.format(ms)
                tiles += tile("mdi:timer-outline", M3.t(ctx, "net_latency"), M3.t(ctx, "net_q_$q"), "$msTx ms", when (q) { "good" -> M3.fill(okC, 3.0); "fair" -> M3.fill(WARN, 3.0); else -> BAD }) } }
            if (tiles.isNotEmpty()) f.add(M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), 0, if (tiles.size == 4) 2 else tiles.size, true).apply { tiles.forEach { addView(it) } })
            st("data_used")?.let { du -> val v = du.state.toDoubleOrNull(); val txt = if (v != null) "${M3Router.fmt(v, 1).replace(Regex("[.,]0$"), "")} ${du.attrs.optString("unit_of_measurement")}".trim() else du.state
                f.add(LinearLayout(ctx).apply { addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(M3.tint(C.TEXT, 6f), 15f, ctx)
                    addView(IconView(ctx, 16, false).apply { set("mdi:chart-donut", sec, false) })
                    addView(M3.text(ctx, 13f, 600, sec).apply { text = "${M3.t(ctx, "net_data_used")} $txt" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(30))) }) }
            // Hinweis
            val nNew = counts["new"] ?: 0; val nPr = counts["problems"] ?: 0
            if (nNew > 0 || nPr > 0) { val isN = nNew > 0; val c = if (isN) NEW else WARN; val bg = M3.tint(c, 20f); val fg = M3.ink(c, bg, 4.5)
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(56); setPadding(ctx.dpi(14), ctx.dpi(8), ctx.dpi(14), ctx.dpi(8)); background = M3.rounded(bg, 22f, ctx)
                    addView(IconView(ctx, 22, false).apply { set(if (isN) "mdi:creation-outline" else "mdi:alert-outline", fg, false) })
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 15f, 700, fg).apply { text = if (isN) (if (nNew == 1) M3.t(ctx, "net_new_title_one") else M3.t(ctx, "net_new_title_many", "n" to nNew)) else (if (nPr == 1) M3.t(ctx, "net_problem_title_one") else M3.t(ctx, "net_problem_title_many", "n" to nPr)) })
                        addView(M3.text(ctx, 13f, 400, fg).apply { text = M3.t(ctx, if (isN) "net_new_sub" else "net_problem_sub"); alpha = 0.85f }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    addView(IconView(ctx, 22, false).apply { set("mdi:chevron-right", fg, false) })
                    setOnClickListener { filter = if (isN) "new" else "problems"; showAll = false; render() } }) }
            if (noSource) { f.add(M3.text(ctx, 13f, 400, sec).apply { text = M3.t(ctx, "net_no_source"); gravity = Gravity.CENTER; setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12)); maxLines = 4 }); return@render }
            if (M3.bool(card, "show_search", true)) f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(6), 0); background = M3.rounded(M3.tint(C.TEXT, 6f), 22f, ctx)
                addView(IconView(ctx, 20, false).apply { set("mdi:magnify", sec, false) })
                (searchF.parent as? android.view.ViewGroup)?.removeView(searchF)
                addView(searchF, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
                if (query.isNotEmpty()) addView(FrameLayout(ctx).apply { addView(IconView(ctx, 18, false).apply { set("mdi:close", sec, false) }, FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18), Gravity.CENTER))
                    setOnClickListener { query = ""; searchF.setText(""); render() } }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32))) }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
            if (hadFocus) searchF.post { searchF.requestFocus(); searchF.setSelection(searchF.text.length) }
            if (M3.bool(card, "show_filters", true)) f.add(M3Flow(ctx, ctx.dpi(8), ctx.dpi(8)).apply {
                for (k in listOf("all", "new", "problems", "wifi", "lan", "offline")) { if (k != "all" && (counts[k] ?: 0) == 0) continue; val act = fl == k
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                        background = GradientDrawable().apply { cornerRadius = ctx.dpf(if (act) 10f else 18f); if (act) setColor(M3.tint(C.PRIMARY, 22f)) else setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.18f)) }
                        addView(M3.text(ctx, 14f, 600).apply { text = M3.t(ctx, "net_f_$k") })
                        addView(M3.text(ctx, 14f, 600).apply { text = counts[k].toString(); alpha = 0.6f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                        layoutParams = android.view.ViewGroup.LayoutParams(-2, ctx.dpi(36))
                        setOnClickListener { filter = k; showAll = false; render() } }) } })
            if (shown.isEmpty()) f.add(M3.text(ctx, 13f, 400, sec).apply { text = M3.t(ctx, "net_none"); gravity = Gravity.CENTER; setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12)) })
            else f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                shown.forEachIndexed { i, row -> val d = row.d; val state = if (row.isNew) "new" else if (row.problems.isNotEmpty()) "problem" else if (d.online) "online" else "offline"
                    val first = i == 0; val last = i == shown.size - 1; val big = ctx.dpf(18f); val small = ctx.dpf(5f)
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(60); setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
                        background = GradientDrawable().apply { setColor(M3.tint(C.TEXT, 6f)); val t = if (first) big else small; val b = if (last) big else small; cornerRadii = floatArrayOf(t, t, t, t, b, b, b, b) }
                        if (state == "offline") alpha = 0.6f
                        val ic = when (state) { "new" -> NEW; "problem" -> WARN; else -> null }; val icBg = ic?.let { M3.tint(it, 20f) } ?: M3.tint(C.TEXT, 9f)
                        addView(FrameLayout(ctx).apply { clipChildren = false
                            addView(FrameLayout(ctx).apply { background = M3.rounded(icBg, 14f, ctx)
                                addView(IconView(ctx, 22, false).apply { set(row.icon, ic?.let { M3.ink(it, icBg, 4.5) } ?: C.TEXT, false) }, FrameLayout.LayoutParams(ctx.dpi(22), ctx.dpi(22), Gravity.CENTER)) }, FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                            if (state != "online") addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ic ?: sec); setStroke(ctx.dpi(2), M3.surface) } },
                                FrameLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14)).apply { leftMargin = ctx.dpi(29); topMargin = ctx.dpi(29) }) },
                            LinearLayout.LayoutParams(ctx.dpi(43), ctx.dpi(43)))
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 15f, 600).apply { text = label(row); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                            val sb = android.text.SpannableStringBuilder()
                            fun part(t: CharSequence, color: Int? = null, bold: Boolean = false) { if (sb.isNotEmpty()) sb.append("  ·  "); val s0 = sb.length; sb.append(t)
                                color?.let { sb.setSpan(android.text.style.ForegroundColorSpan(it), s0, sb.length, 0) }; if (bold) sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), s0, sb.length, 0) }
                            d.ip?.let { part(it); val e0 = sb.length; val b0 = e0 - it.length; sb.setSpan(android.text.style.TypefaceSpan("monospace"), b0, e0, 0); sb.setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpf(12.5f).toInt()), b0, e0, 0) }
                            if (row.isNew && row.first != null) part(M3.t(ctx, "net_new_ago", "t" to dur(row.first)), M3.fill(NEW, 4.5), true)
                            else { if (row.problems.isNotEmpty()) part(problemText(row.problems[0]) + if (row.problems.size > 1) " ${M3.t(ctx, "net_p_more", "n" to row.problems.size - 1)}" else "", M3.fill(WARN, 4.5))
                                if (!d.online) part(connText(row)) else if (d.conn == "wired") part(M3.t(ctx, "net_lan"))
                                else if (d.conn == "wireless") { val b = bars(d.signal); part((b?.let { "▂▄▆█".take(it) + " " } ?: "") + (d.band ?: M3.t(ctx, "net_wireless"))) } }
                            if (d.randomMac && !row.isNew) part(M3.t(ctx, "net_private"))
                            addView(M3.text(ctx, 13f, 400, sec).apply { text = sb; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                        if (row.isNew) { val bg = M3.tint(NEW, 20f)
                            addView(M3.text(ctx, 13f, 700, M3.ink(NEW, bg, 4.5)).apply { text = M3.t(ctx, if (row.name != null) "net_known" else "net_name_it"); gravity = Gravity.CENTER
                                setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(bg, 20f, ctx)
                                setOnClickListener { if (row.name != null) markKnown(row) else openSheet(row, true) } }, LinearLayout.LayoutParams(-2, ctx.dpi(40)).apply { marginStart = ctx.dpi(8) }) }
                        else if (row.fixedIp) addView(IconView(ctx, 18, false).apply { set("mdi:pin-outline", sec, false) }, LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginEnd = ctx.dpi(8) })
                        setOnClickListener { openSheet(row, false) } }, M3.lp().apply { if (i > 0) topMargin = ctx.dpi(3) }) } })
            if (hidden > 0 || (showAll && fl == "all" && !searching && listed.size > maxItems && maxItems > 0))
                f.add(M3.text(ctx, 14f, 700, M3.fill(okC, 3.0)).apply { text = if (showAll) M3.t(ctx, "net_less") else M3.t(ctx, "net_more", "n" to hidden); gravity = Gravity.CENTER
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(22f); setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.18f)) }
                    setOnClickListener { showAll = !showAll; render() } }, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
        }

        val bound = HashSet<String>()
        lateinit var bindAll: () -> Unit
        fun refresh() { bindAll(); devices = collect(); syncKnown(); fetchReconnects(); render() }
        val refreshR = Runnable { refresh() }
        syncLater = Runnable { syncKnown(); render() }
        bindAll = { val ids = trackerIds() + sources().map { it.optString("entity") } + overrides.mapNotNull { M3.str(it, "signal") } +
            (card.optJSONObject("router")?.let { r -> listOf("status", "uptime", "connection_type", "download", "upload", "signal", "latency", "data_used").mapNotNull { M3.str(r, it) } } ?: emptyList())
            for (id in ids.toSet()) if (bound.add(id)) { p.bind(id) { f.removeCallbacks(refreshR); f.postDelayed(refreshR, 300) }
                if (p.state(id) == null) p.client?.watch(id) { f.post { f.removeCallbacks(refreshR); f.postDelayed(refreshR, 300) } } } }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; refresh(); f.postDelayed(this, 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        p.client?.request(JSONObject().put("type", "frontend/get_user_data").put("key", KEY)) { ok, msg -> f.post {
            val v = if (ok) msg.optJSONObject("result")?.optJSONObject("value") else null
            if (v != null) for (k in v.keys()) { val e = v.optJSONObject(k) ?: continue; if (!e.has("first")) continue
                knownMap[k] = Known(e.optLong("first"), if (e.has("last")) e.optLong("last") else null, e.optBoolean("known"), M3.str(e, "name"), M3.str(e, "icon"), e.optBoolean("ignored"), e.optBoolean("notified"), M3.str(e, "ip"), M3.str(e, "host")) }
            knownReady = true; refresh() } }
        refresh()
        return f
    }
}
