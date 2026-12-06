package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** shared/router.ts + router-sparkline.ts: Signalstufen, Einheiten, Erkennung der Router-Entitäten. */
object M3Router {
    val GRADES = listOf("bad", "weak", "fair", "good", "excellent")
    val GRADE_BARS = mapOf("excellent" to 5, "good" to 4, "fair" to 3, "weak" to 2, "bad" to 1)
    val GRADE_COLORS = mapOf("excellent" to M3.OK, "good" to M3.DRY_AUTO, "fair" to M3.SOLAR, "weak" to M3.HEAT, "bad" to M3.HEAT)
    const val OFFLINE = 0xFF8FA3B8.toInt()
    val RSRP = listOf(-80.0 to "excellent", -90.0 to "good", -100.0 to "fair", -110.0 to "weak")
    val NR_RSRP = listOf(-75.0 to "excellent", -85.0 to "good", -95.0 to "fair", -105.0 to "weak")
    val SNR = listOf(20.0 to "excellent", 13.0 to "good", 0.0 to "fair", -5.0 to "weak")
    val RSRQ = listOf(-10.0 to "excellent", -15.0 to "good", -20.0 to "fair", -25.0 to "weak")
    val OPTICAL = listOf(-20.0 to "excellent", -24.0 to "good", -27.0 to "fair", -28.0 to "weak")

    fun thresholds(card: JSONObject, key: String, def: List<Pair<Double, String>>): List<Pair<Double, String>> =
        card.optJSONArray(key)?.takeIf { it.length() > 0 }?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optDouble("min") to it.optString("grade") } } ?: def

    fun gradeBy(v: Double, t: List<Pair<Double, String>>): String { if (!v.isFinite()) return "bad"
        for ((min, g) in t.sortedByDescending { it.first }) if (v >= min) return g; return "bad" }
    fun gradeOptical(v: Double, t: List<Pair<Double, String>>, max: Double) = if (!v.isFinite() || v > max) "bad" else gradeBy(v, t)
    fun negDb(v: Double?) = v?.takeIf { it.isFinite() }?.let { if (it > 0) -it else it }
    fun minus(s: String) = s.replace('-', '−')

    fun toBps(v: Double, unit: String?): Double { val u = (unit ?: "").trim().lowercase().replace(Regex("\\s+"), "")
        val t = mapOf("bit/s" to 1.0, "bps" to 1.0, "b/s" to 8.0, "byte/s" to 8.0, "kbit/s" to 1e3, "kbps" to 1e3, "kb/s" to 8e3, "kib/s" to 8192.0,
            "mbit/s" to 1e6, "mbps" to 1e6, "mb/s" to 8e6, "mib/s" to 8.0 * 1024 * 1024, "gbit/s" to 1e9, "gbps" to 1e9, "gb/s" to 8e9, "gib/s" to 8.0 * 1024 * 1024 * 1024)
        return v * (t[u] ?: 1.0) }
    fun scale(bps: Double): Pair<Double, String> { val a = Math.abs(bps)
        val s = listOf(1e9 to "Gbit/s", 1e6 to "Mbit/s", 1e3 to "kbit/s", 1.0 to "bit/s").firstOrNull { a >= it.first } ?: (1.0 to "bit/s")
        return bps / s.first to s.second }
    fun decimals(v: Double) = Math.abs(v).let { if (it >= 100) 0 else if (it >= 1) 1 else 2 }
    fun fmt(v: Double, d: Int) = String.format(I18n.locale, "%.${d}f", v)
    fun toGb(v: Double, unit: String?): Double { val t = mapOf("b" to 1e-9, "byte" to 1e-9, "bytes" to 1e-9, "kb" to 1e-6, "mb" to 1e-3, "gb" to 1.0, "tb" to 1e3, "pb" to 1e6,
        "kib" to 1024 / 1e9, "mib" to 1024.0 * 1024 / 1e9, "gib" to 1024.0 * 1024 * 1024 / 1e9, "tib" to 1024.0 * 1024 * 1024 * 1024 / 1e9)
        return v * (t[(unit ?: "").trim().lowercase()] ?: 1.0) }
    fun gbText(gb: Double, dec: Int = 1): String = if (!gb.isFinite()) "–" else if (Math.abs(gb) >= 1000) "${fmt(gb / 1000, 2)} TB" else "${fmt(gb, dec)} GB"

    private val VALUE_MAP = mapOf("ca_activated" to "An", "ca_deactivated" to "Aus", "ipv4_ipv6_connected" to "IPv4 + IPv6", "ipv4_connected" to "IPv4",
        "ipv6_connected" to "IPv6", "ppp_disconnected" to "Getrennt", "modem_init_complete" to "Bereit", "modem_offline" to "Offline")
    fun tidy(raw: String, map: JSONObject?): String { val t = raw.trim()
        return map?.optString(t)?.takeIf { it.isNotEmpty() } ?: VALUE_MAP[t] ?: t.replace(Regex("\\b(LTE|NR|GSM|WCDMA)\\s+BAND\\s*(\\d+)\\b", RegexOption.IGNORE_CASE)) { "${it.groupValues[1].uppercase()} B${it.groupValues[2]}" } }
    fun isWarn(raw: String) = raw.trim().lowercase() in setOf("ca_deactivated", "ppp_disconnected", "modem_offline", "aus")

    fun linkState(state: String?, dc: String?): String { val s = state?.trim() ?: return "unknown"
        if (s.isEmpty() || Regex("^(unknown|unavailable)$", RegexOption.IGNORE_CASE).matches(s)) return "unknown"
        if (Regex("^(on|true|connected|ipv4_ipv6_connected|ipv4_connected|ipv6_connected|up)$", RegexOption.IGNORE_CASE).matches(s)) return "online"
        if (Regex("^(off|false|disconnected|ppp_disconnected|modem_offline|unavailable|unknown|none|0)$", RegexOption.IGNORE_CASE).matches(s)) return "offline"
        return if (dc == "connectivity") "offline" else "online" }

    private class Slot(val key: String, val pats: List<Regex>, val exclude: Regex? = null)
    private fun r(s: String) = Regex(s)
    private val SLOTS = listOf(
        Slot("nr_rsrp", listOf(r("(?:^|_)(?:5g|nr5?g?)_rsrp$"), r("(?:^|_)nr_rsrp$"))), Slot("nr_snr", listOf(r("(?:^|_)(?:5g|nr5?g?)_(?:sinr|snr)$"))),
        Slot("nr_band", listOf(r("(?:^|_)nr5?g?_(?:action_)?band$"), r("(?:^|_)5g_band$"))), Slot("nr_pci", listOf(r("(?:^|_)(?:5g|nr5?g?)_pci$"))),
        Slot("rsrp", listOf(r("(?:^|_)(?:lte_)?rsrp$"))), Slot("rsrq", listOf(r("(?:^|_)(?:lte_)?rsrq$"))), Slot("snr", listOf(r("(?:^|_)(?:lte_)?(?:sinr|snr)$"))),
        Slot("rssi", listOf(r("(?:^|_)(?:lte_)?rssi$"))), Slot("pci", listOf(r("(?:^|_)(?:lte_)?pci$"))),
        Slot("optical_rx", listOf(r("(?:^|_)(?:optical_|ont_|gpon_|sfp_)?rx_power$"), r("(?:^|_)optical_(?:signal_level|rx)$"), r("(?:^|_)receive(?:d)?_power$"))),
        Slot("optical_tx", listOf(r("(?:^|_)(?:optical_|ont_|gpon_|sfp_)?tx_power$"), r("(?:^|_)optical_tx$"), r("(?:^|_)transmit_power$"))),
        Slot("cell_id", listOf(r("(?:^|_)cell_?id$"), r("(?:^|_)enb_?id$"))), Slot("carrier_aggregation", listOf(r("(?:^|_)(?:wan_)?lte_ca$"), r("(?:^|_)carrier_aggregation$"))),
        Slot("band", listOf(r("(?:^|_)(?:wan_)?(?:active_)?band$"), r("(?:^|_)lte_band$"))),
        Slot("network_type", listOf(r("(?:^|_)network_type$"), r("(?:^|_)(?:ppp|modem(?:_main)?)_(?:status|state)$"))),
        Slot("data_total", listOf(r("(?:^|_)monthly_total(?:_gb)?$"), r("(?:^|_)(?:data|month(?:ly)?)_total$"), r("(?:^|_)total_(?:traffic|data|usage)$"))),
        Slot("data_down", listOf(r("(?:^|_)monthly_rx(?:_gb)?$"), r("(?:^|_)data_(?:down|rx)$"), r("(?:^|_)(?:current_)?month(?:ly)?_(?:download|rx|received)$"), r("(?:^|_)gb_received$"), r("(?:^|_)total_(?:download|rx|received)$"))),
        Slot("data_up", listOf(r("(?:^|_)monthly_tx(?:_gb)?$"), r("(?:^|_)data_(?:up|tx)$"), r("(?:^|_)(?:current_)?month(?:ly)?_(?:upload|tx|sent)$"), r("(?:^|_)gb_sent$"), r("(?:^|_)total_(?:upload|tx|sent)$"))),
        Slot("download", listOf(r("(?:^|_)(?:download|rx|downstream)_(?:bps|bits|throughput|thrpt|rate|speed)$"), r("(?:^|_)(?:downstream|download)_current$"), r("(?:^|_)current_download(?:_rate)?$"), r("(?:^|_)download$")), r("(?:^|_)max_")),
        Slot("upload", listOf(r("(?:^|_)(?:upload|tx|upstream)_(?:bps|bits|throughput|thrpt|rate|speed)$"), r("(?:^|_)(?:upstream|upload)_current$"), r("(?:^|_)current_upload(?:_rate)?$"), r("(?:^|_)upload$")), r("(?:^|_)max_")),
        Slot("operator", listOf(r("(?:^|_)(?:operator|provider|network_name)$"))), Slot("sim", listOf(r("(?:^|_)sim(?:_status|_state)?$"))),
        Slot("uptime", listOf(r("(?:^|_)uptime$"))), Slot("firmware", listOf(r("(?:^|_)(?:firmware|sw_version)$"))),
        Slot("connected_devices", listOf(r("(?:^|_)(?:connected_)?devices?(?:_connected|_count)?$"))),
        Slot("connection", listOf(r("(?:^|_)(?:reachable|connection|online|connected)$"))))

    fun guessPrefix(ids: List<String>): String? {
        val counts = LinkedHashMap<String, Int>()
        for (id in ids) { val obj = id.substringAfter('.'); val pre = obj.split('_')[0]; if (pre.length < 2) continue
            val tail = obj.substring(pre.length); if (SLOTS.none { s -> s.pats.any { it.containsMatchIn(tail) } }) continue
            counts[pre] = (counts[pre] ?: 0) + 1 }
        var best: String? = null; var bc = 1
        for ((k, n) in counts) if (n > bc) { best = k; bc = n }
        return best
    }
    fun discover(ids: List<String>, prefix: String?): Map<String, String> {
        val out = LinkedHashMap<String, String>(); val claimed = HashSet<String>()
        val cand = if (prefix != null) ids.filter { it.substringAfter('.').startsWith("${prefix}_") } else ids
        for (slot in SLOTS) { if (out.containsKey(slot.key)) continue
            for (pat in slot.pats) {
                val hit = cand.firstOrNull { id -> if (id in claimed) return@firstOrNull false; val obj = id.substringAfter('.')
                    val tail = if (prefix != null && obj.startsWith("${prefix}_")) obj.substring(prefix.length) else obj
                    if (slot.exclude?.containsMatchIn(tail) == true || slot.exclude?.containsMatchIn(obj) == true) return@firstOrNull false
                    pat.containsMatchIn(tail) || pat.containsMatchIn(obj) }
                if (hit != null) { out[slot.key] = hit; claimed += hit; break } } }
        return out
    }
    /** Alle Entitäts-IDs in HA-Reihenfolge (get_states, 10 min Cache). */
    fun ids(p: Panel, cb: (List<String>) -> Unit) = M3MultiGraphCard.allStates(p) { a ->
        cb(if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("entity_id") }) }

    /** Verlauf (history_during_period) gleichmäßig ausgedünnt, in bit/s. */
    fun prefill(p: Panel, id: String, points: Int, minutes: Int, cb: (List<Double>) -> Unit) {
        val end = System.currentTimeMillis(); val start = end - minutes * 60_000L
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(end))
            .put("entity_ids", JSONArray().put(id)).put("minimal_response", true).put("no_attributes", true)) { ok, msg -> main.post {
            if (!ok) { cb(emptyList()); return@post }
            val arr = msg.optJSONObject("result")?.optJSONArray(id) ?: JSONArray(); val unit = p.state(id)?.attrs?.optString("unit_of_measurement")
            val raw = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("s")?.toDoubleOrNull() }.map { toBps(it, unit) }
            cb(if (raw.size <= points || points <= 0) raw else (0 until points).map { raw[Math.round(it * (raw.size - 1).toDouble() / (points - 1)).toInt()] }) } }
    }
}

/** Signalbalken (5 Balken 6 breit, Lücke 3, Höhen 12–40, Radius 3). */
class M3SignalBars(ctx: Context, private val scale: Float) : View(ctx) {
    var filled = 0; var color = 0
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hs = floatArrayOf(12f, 19f, 26f, 33f, 40f)
    override fun onMeasure(w: Int, h: Int) { val d = resources.displayMetrics.density * scale; setMeasuredDimension((42 * d).toInt(), (40 * d).toInt()) }
    override fun onDraw(c: Canvas) { val d = resources.displayMetrics.density * scale
        for (i in 0 until 5) { pt.color = if (i < filled) color else M3.tint(C.TEXT, 14f); val x = i * 9 * d
            c.drawRoundRect(x, (40 - hs[i]) * d, x + 6 * d, 40 * d, 3 * d, 3 * d, pt) } }
}

/** Sparkline über eigene Serie, auf das eigene Maximum skaliert (Strich 1,6). */
class M3Spark(ctx: Context) : View(ctx) {
    var series: List<Double> = emptyList(); var color = 0
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    override fun onDraw(c: Canvas) {
        if (series.size < 2) return; val d = resources.displayMetrics.density; pt.strokeWidth = 1.6f * d; pt.color = color
        val max = series.maxOrNull() ?: 0.0; val w = width.toFloat(); val h = height.toFloat(); val path = Path()
        if (max <= 0) { path.moveTo(0f, h); path.lineTo(w, h) } else series.forEachIndexed { i, v ->
            val x = i * w / (series.size - 1); val y = (h - (Math.max(0.0, v) / max) * (h - d) - 0.5f * d).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        c.drawPath(path, pt)
    }
}
