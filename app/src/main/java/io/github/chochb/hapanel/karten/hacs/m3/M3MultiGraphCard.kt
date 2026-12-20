package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * m3-multi-graph-card (src/m3-multi-graph-card.ts): mehrere Sensoren einer Art als ein Graph. Kopf mit Mittelwert/Summe
 * (40/500), Chips 34 als Legende + Fokuswahl (Fokus Radius 10, Tönung 16 %), Kurven auf gemeinsamer Skala (andere 2 dp
 * 60 %, Fokus 3,5 dp mit Verlaufsfläche 18 % und Punkt r5), Hoch/Tief-Pillen, Wischen = Zeitpunkt lesen, Zeitachse,
 * Fußzeile Fokus-Spanne + Zeitraum-Segmente 32. Daten: Verlauf ≤ 48 h, darüber Stundenmittel (Statistik), alle 10 min neu.
 * Ohne Liste: je Bereich ein Sensor der device_class (Vorlage in HA).
 */
object M3MultiGraphCard : CardType {
    override val types = setOf("custom:m3-multi-graph-card")
    override val specs = mapOf("custom:m3-multi-graph-card" to """{"keys": ["accent_color", "animation", "auto_discover", "card_background", "card_version", "chip_unit", "corners", "decimals", "default_focus", "default_range", "detail_mode", "device_class", "entities", "exclude_area", "exclude_entities", "exclude_floor", "exclude_labels", "exclude_state", "glass_background", "grid_lines", "haptics", "height", "icon", "include_area", "include_entities", "include_floor", "include_labels", "include_state", "name", "name_strip", "palette", "radius", "ranges", "rooms", "secondary_text_color", "show_axis", "show_chip_values", "show_chips", "show_extremes", "show_focus_range", "show_header", "show_now_marker", "show_ranges", "show_subtitle", "show_y_labels", "sort", "summary", "summary_entity", "summary_name", "text_color", "y_ticks"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    val PALETTE = listOf(0xFFE3E8DF, 0xFFA9C7F5, 0xFFF5B3A3, 0xFFD0BCF2, 0xFFF2CD7E, 0xFFA6DCC6, 0xFFF6C49B, 0xFFEFB1CF).map { it.toInt() }
    val RANGE_MS = linkedMapOf("6h" to 6 * 3_600_000L, "12h" to 12 * 3_600_000L, "24h" to 24 * 3_600_000L, "48h" to 48 * 3_600_000L,
        "7d" to 7 * 86_400_000L, "30d" to 30 * 86_400_000L)
    private const val HISTORY_MAX = 48 * 3_600_000L
    private const val HOUR = 3_600_000L
    private val NAME_STRIP = listOf(" Temperatur$", " Temperature$", " Luftfeuchtigkeit$", " Humidity$")

    class Profile(val icon: String, val decimals: Int, val sum: Boolean)
    private val PROFILES = mapOf(
        "temperature" to Profile("mdi:thermometer", 1, false), "humidity" to Profile("mdi:water-percent", 0, false),
        "moisture" to Profile("mdi:water-percent", 0, false), "carbon_dioxide" to Profile("mdi:molecule-co2", 0, false),
        "volatile_organic_compounds" to Profile("mdi:air-filter", 0, false), "pm25" to Profile("mdi:blur", 0, false),
        "pm10" to Profile("mdi:blur", 0, false), "illuminance" to Profile("mdi:brightness-5", 0, false),
        "power" to Profile("mdi:flash", 0, true), "pressure" to Profile("mdi:gauge", 0, false),
        "atmospheric_pressure" to Profile("mdi:gauge", 0, false), "sound_pressure" to Profile("mdi:volume-high", 0, false),
        "battery" to Profile("mdi:battery", 0, false), "voltage" to Profile("mdi:sine-wave", 1, false), "current" to Profile("mdi:current-ac", 1, false))
    fun profile(cls: String) = PROFILES[cls] ?: Profile("mdi:chart-line", 1, false)

    /** Stufenreihe: (Zeit, Wert|null). */
    class Series(val t: LongArray, val v: Array<Double?>, val min: Double?, val max: Double?)
    class Entry(val id: String, val name: String?, val color: Int?)
    class Row(val e: Entry, val name: String, val color: Int, val live: Double?, val unit: String, val foreign: Boolean, val series: Series?, var values: Array<Double?>)

    fun numeric(s: String?): Double? = s?.toDoubleOrNull()?.takeIf { it.isFinite() }

    fun stepMeans(s: Series, t0: Long, t1: Long, n: Int): Array<Double?> {
        val out = arrayOfNulls<Double>(n)
        if (n <= 0 || t1 <= t0 || s.t.isEmpty()) return out
        val w = (t1 - t0).toDouble() / n
        val sum = DoubleArray(n); val cov = DoubleArray(n)
        for (k in s.t.indices) {
            val v = s.v[k] ?: continue
            val a = max(t0, s.t[k]).toDouble(); val b = min(t1, if (k + 1 < s.t.size) s.t[k + 1] else t1).toDouble()
            if (b <= a) continue
            var i = min(n - 1, floor((a - t0) / w).toInt())
            while (i < n) {
                val bs = t0 + i * w; val be = bs + w
                val ov = min(b, be) - max(a, bs)
                if (ov > 0) { sum[i] += v * ov; cov[i] += ov }
                if (be >= b) break
                i++
            }
        }
        for (i in 0 until n) if (cov[i] > 0) out[i] = sum[i] / cov[i]
        return out
    }

    fun smooth(values: Array<Double?>, radius: Int): Array<Double?> {
        if (radius < 1) return values.copyOf()
        val out = arrayOfNulls<Double>(values.size)
        for (i in values.indices) {
            if (values[i] == null) continue
            var sum = 0.0; var wt = 0.0
            for (d in -radius..radius) {
                val j = i + d; if (j < 0 || j >= values.size) continue
                val range = if (d < 0) j until i else (i + 1)..j
                if (range.any { values[it] == null }) continue
                val w = (radius + 1 - abs(d)).toDouble()
                sum += values[j]!! * w; wt += w
            }
            out[i] = sum / wt
        }
        return out
    }

    fun niceTicks(lo: Double, hi: Double, count: Int): List<Double> {
        val span = hi - lo; if (!(span > 0) || !span.isFinite()) return emptyList()
        val raw = span / count; val mag = 10.0.pow(floor(log10(raw))); val norm = raw / mag
        val step = (if (norm < 1.5) 1.0 else if (norm < 3) 2.0 else if (norm < 7) 5.0 else 10.0) * mag
        val first = ceil(lo / step) * step
        if (!(first + step > first)) return emptyList()
        val n = min(floor((hi - first) / step + 1e-6).toInt() + 1, count * 4)
        return (0 until n).map { first + it * step }
    }

    /** Monotone Kubik (d3 curveMonotoneX) durch die Punkte. */
    fun monotone(path: Path, xs: FloatArray, ys: FloatArray, start: Boolean = true) {
        val n = xs.size; if (n == 0) return
        if (start) path.moveTo(xs[0], ys[0]) else path.lineTo(xs[0], ys[0])
        if (n == 1) return
        if (n == 2) { path.lineTo(xs[1], ys[1]); return }
        val s = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / max(1e-6f, xs[it + 1] - xs[it]) }
        val m = FloatArray(n)
        m[0] = s[0]; m[n - 1] = s[n - 2]
        for (i in 1 until n - 1) m[i] = if (s[i - 1] * s[i] <= 0) 0f else {
            val h0 = xs[i] - xs[i - 1]; val h1 = xs[i + 1] - xs[i]
            val p = (s[i - 1] * h1 + s[i] * h0) / (h0 + h1)
            (Math.signum(s[i - 1]) + Math.signum(s[i])) * min(abs(s[i - 1]), min(abs(s[i]), 0.5f * abs(p)))
        }
        for (i in 0 until n - 1) {
            val dx = (xs[i + 1] - xs[i]) / 3f
            path.cubicTo(xs[i] + dx, ys[i] + dx * m[i], xs[i + 1] - dx, ys[i + 1] - dx * m[i + 1], xs[i + 1], ys[i + 1])
        }
    }

    fun historySeries(a: JSONArray?, start: Long): Series {
        val t = ArrayList<Long>(); val v = ArrayList<Double?>()
        var lo: Double? = null; var hi: Double? = null
        if (a != null) for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val ts = max(start, ((if (o.has("lu")) o.optDouble("lu") else o.optDouble("lc", 0.0)) * 1000).toLong())
            val x = numeric(o.optString("s"))
            if (t.isNotEmpty() && t.last() == ts) { v[v.size - 1] = x } else { t += ts; v += x }
            if (x != null) { lo = min(lo ?: x, x); hi = max(hi ?: x, x) }
        }
        return Series(t.toLongArray(), v.toTypedArray(), lo, hi)
    }

    fun statSeries(a: JSONArray?, start: Long): Series? {
        if (a == null || a.length() == 0) return null
        val t = ArrayList<Long>(); val v = ArrayList<Double?>()
        var end: Long? = null; var lo: Double? = null; var hi: Double? = null
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val ts = M3Energy.rowStart(o).takeIf { it > 0 } ?: continue
            if (end != null && ts > end) { t += end; v += null }
            val m = if (o.isNull("mean")) null else o.optDouble("mean").takeIf { it.isFinite() }
            t += ts; v += m; end = ts + HOUR
            if (ts + HOUR > start) {
                val l = if (o.isNull("min")) m else o.optDouble("min").takeIf { it.isFinite() } ?: m
                val h = if (o.isNull("max")) m else o.optDouble("max").takeIf { it.isFinite() } ?: m
                if (l != null) lo = min(lo ?: l, l); if (h != null) hi = max(hi ?: h, h)
            }
        }
        if (end != null) { t += end; v += null }
        if (lo == null) return null
        return Series(t.toLongArray(), v.toTypedArray(), lo, hi)
    }

    fun appendLive(s: Series, now: Long, x: Double?): Series {
        if (s.v.isNotEmpty() && s.v.last() == x) return s
        if (s.t.isNotEmpty() && now < s.t.last()) return s
        return Series(s.t + now, s.v + x, if (x != null) min(s.min ?: x, x) else s.min, if (x != null) max(s.max ?: x, x) else s.max)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val cls = M3.str(card, "device_class") ?: "temperature"
        val prof = profile(cls)
        val accent = M3.color(card.opt("accent_color")) ?: C.PRIMARY
        val heroColor = M3.ink(accent, M3.surface, 3.0)
        val segFill = M3.fill(accent)
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        val decimals = card.opt("decimals").let { if (it is Number && it.toDouble() in 0.0..3.0) it.toDouble().roundToInt() else prof.decimals }
        val ranges = card.optJSONArray("ranges")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in RANGE_MS }.distinct() }?.takeIf { it.isNotEmpty() } ?: listOf("24h", "7d")
        var range = card.optString("default_range").takeIf { it in ranges } ?: ranges[0]
        val height = card.optInt("height", 130).coerceIn(60, 400)
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: NAME_STRIP
        val fmt = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = decimals; maximumFractionDigits = decimals }
        fun num(v: Double): String = fmt.format(if (abs(v) < 0.5 * 10.0.pow(-decimals)) 0.0 else v)
        var unit = ""
        // shared/multi-graph.ts shortValue (2.20, #180): jeder Chip in der Einheit seines Sensors, Grad nur bei °-Einheit
        // (ohne Einheit nach device_class); chip_unit: full schreibt „21,4 °C“, Achse und Hoch/Tief bleiben kurz
        val fullUnit = card.optString("chip_unit") == "full"
        fun short(v: Double, u: String = unit, axis: Boolean = false): String {
            val deg = if (u.isNotEmpty()) u.startsWith("°") else cls == "temperature"
            if (deg && (axis || !fullUnit || u.isEmpty())) return "${num(v)}°"
            return if (u.isNotEmpty()) "${num(v)} $u" else num(v)
        }
        fun classText(kind: String): String {
            val own = mapOf("temperature" to mapOf("title" to "multigraph_title", "highest" to "multigraph_warmest"),
                "humidity" to mapOf("title" to "multigraph_title_humidity", "highest" to "multigraph_most_humid"),
                "carbon_dioxide" to mapOf("title" to "multigraph_title_co2"), "power" to mapOf("title" to "multigraph_title_power"),
                "illuminance" to mapOf("title" to "multigraph_title_illuminance"), "pm25" to mapOf("title" to "multigraph_title_pm25"),
                "pressure" to mapOf("title" to "multigraph_title_pressure"), "atmospheric_pressure" to mapOf("title" to "multigraph_title_pressure"))
            return M3.t(ctx, own[cls]?.get(kind) ?: if (kind == "title") "multigraph_title_generic" else "multigraph_highest")
        }

        // ---- Einträge ----
        val manual = card.optJSONArray("entities")?.let { a -> (0 until a.length()).mapNotNull { i ->
            when (val o = a.opt(i)) { is String -> o.takeIf { it.isNotBlank() }?.let { Entry(it, null, null) }
                is JSONObject -> o.optString("entity").takeIf { it.isNotBlank() }?.let { Entry(it, M3.str(o, "name"), M3.color(o.opt("color"))) }
                else -> null } } }?.takeIf { it.isNotEmpty() }
            ?: M3.objs(card.optJSONArray("rooms")).mapNotNull { r ->
                val id = M3.str(r, if (cls == "humidity") "humidity_entity" else "temperature_entity") ?: M3.str(r, "entity") ?: return@mapNotNull null
                Entry(id, M3.str(r, "name"), M3.color(r.opt("color"))) }.takeIf { it.isNotEmpty() }
        var discovered: List<Entry> = emptyList()
        var searching = manual == null  // ab 3.3.6b8 (HA-Panel#70): bis die Suche fertig ist kein „keine Entitäten“
        fun entries(): List<Entry> = manual ?: discovered

        fun nameOf(e: Entry): String {
            e.name?.let { return it }
            Registry.area(e.id)?.let { return it }
            val friendly = p.state(e.id)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: e.id
            var n = friendly
            for (pt in strip) n = try { n.replace(Regex(pt, RegexOption.IGNORE_CASE), "") } catch (_: Exception) { n }
            return n.trim().ifEmpty { friendly }
        }

        // ---- Daten ----
        class Loaded(val key: String, val at: Long, val series: MutableMap<String, Series>)
        val loaded = HashMap<String, Loaded>()
        val fetching = HashSet<String>()
        var shown: String? = null
        var focusId: String? = null

        val header = M3Header(ctx)
        val heroN = M3.text(ctx, 40f, 500, heroColor).apply { includeFontPadding = false; gravity = Gravity.END }
        val heroL = M3.text(ctx, 12f, 400, sec).apply { gravity = Gravity.END; includeFontPadding = false }
        header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(heroN, M3.lp(-2)); addView(heroL, M3.lp(-2).apply { topMargin = ctx.dpi(4); gravity = Gravity.END }) })
        val chips = FlowRow(ctx).apply { align = -1 }
        val chart = Chart(ctx, height)
        val footer = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val focusRange = M3.text(ctx, 13f, 400, sec)
        val segs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(20f); setColor(M3.tint(C.TEXT, 6f)) } }
        footer.addView(focusRange, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(segs, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
        if (card.optBoolean("show_header", true)) f.add(header)
        f.add(chips); f.add(chart, LinearLayout.LayoutParams(-1, chart.totalH()))
        f.add(footer)

        lateinit var render: () -> Unit
        fun dataKey() = entries().joinToString(",") { it.id }
        fun ensure() {
            val c = p.client?.takeIf { it.ready } ?: return
            val key = dataKey(); if (key.isEmpty()) return
            val r = range; val have = loaded[r]; val now = System.currentTimeMillis()
            if (have != null && have.key == key && now - have.at < 10 * 60_000L) return
            val token = "$r|$key"; if (!fetching.add(token)) return
            val ids = entries().map { it.id }.distinct()
            val win = RANGE_MS[r]!!; val start = now - win
            val out = HashMap<String, Series>()
            fun finish(rest: List<String>) {
                fun done() { f.post {
                    fetching.remove(token)
                    if (key != dataKey()) return@post
                    for (id in ids) out[id] = appendLive(out[id] ?: Series(LongArray(0), emptyArray(), null, null), System.currentTimeMillis(), numeric(p.state(id)?.state))
                    loaded[r] = Loaded(key, now, out); render() } }
                if (rest.isEmpty()) { done(); return }
                val rid = c.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(now))
                    .put("entity_ids", JSONArray(rest)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                    val res = if (ok) msg.optJSONObject("result") else null
                    for (id in rest) out[id] = historySeries(res?.optJSONArray(id), start)
                    done()
                }
                if (rid < 0) f.post { fetching.remove(token) }
            }
            if (win > HISTORY_MAX) {
                val withStats = ids.filter { p.state(it)?.attrs?.optString("state_class")?.isNotEmpty() == true }
                if (withStats.isEmpty()) finish(ids)
                else M3Energy.stats(p, withStats, (start / HOUR) * HOUR, ((now + HOUR - 1) / HOUR) * HOUR, "hour", listOf("mean", "min", "max")) { res ->
                    for (id in withStats) statSeries(res?.optJSONArray(id), start)?.let { out[id] = it }
                    finish(ids.filter { it !in out })
                }
            } else finish(ids)
        }
        fun appendLiveAll() {
            val t = System.currentTimeMillis()
            for (l in loaded.values) for ((id, s) in l.series.entries.toList()) l.series[id] = appendLive(s, t, numeric(p.state(id)?.state))
        }

        fun rows(t0: Long, t1: Long, n: Int): List<Row> {
            val es = entries()
            val units = es.map { p.state(it.id)?.attrs?.optString("unit_of_measurement") ?: "" }
            unit = units.firstOrNull { it.isNotEmpty() } ?: if (cls == "temperature") "°C" else if (cls == "humidity") "%" else ""
            val key = dataKey()
            fun ready(r: String?) = r != null && loaded[r]?.key == key
            val sh = if (ready(range)) range else if (ready(shown)) shown else null
            if (sh != null) shown = sh
            val l = sh?.let { loaded[it] }
            val list = es.mapIndexed { i, e ->
                val foreign = units[i].isNotEmpty() && units[i] != unit
                val s = l?.series?.get(e.id)
                Row(e, nameOf(e), e.color ?: PALETTE[i % PALETTE.size], numeric(p.state(e.id)?.state), units[i].ifEmpty { unit }, foreign, s,
                    if (s != null && !foreign) stepMeans(s, t0, t1, n) else arrayOfNulls(n))
            }
            return when (card.optString("sort")) {
                "name" -> list.sortedWith(compareBy(java.text.Collator.getInstance(I18n.locale)) { it.name })
                "value_desc", "temp_desc" -> list.sortedByDescending { it.live ?: Double.NEGATIVE_INFINITY }
                "value_asc", "temp_asc" -> list.sortedBy { it.live ?: Double.POSITIVE_INFINITY }
                else -> list
            }
        }

        fun timeLabel(t: Long): String {
            val shortR = RANGE_MS[range]!! <= HISTORY_MAX / 2
            val h12 = M3.use12h(card, ctx)
            val pat = (if (shortR) "" else "EEE ") + (if (h12) "h:mm a" else "HH:mm")
            return java.text.SimpleDateFormat(pat, I18n.locale).format(java.util.Date(t)).replace(".", "")
        }

        fun axisLabels(t0: Long, t1: Long): List<Triple<Float, String, Int>> {
            val span = (t1 - t0).toDouble()
            val step = mapOf("6h" to 2, "12h" to 3, "24h" to 6, "48h" to 12)[range]
            val times = ArrayList<Long>()
            val cal = Calendar.getInstance()
            if (step != null) {
                cal.timeInMillis = t0; cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                while (cal.timeInMillis <= t0 || cal.get(Calendar.HOUR_OF_DAY) % step != 0) cal.add(Calendar.HOUR_OF_DAY, 1)
                while (cal.timeInMillis < t1) { times += cal.timeInMillis; cal.add(Calendar.HOUR_OF_DAY, step) }
            } else {
                cal.timeInMillis = t0; cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                cal.add(Calendar.DAY_OF_MONTH, 1)
                while (cal.timeInMillis < t1) { if (range != "30d" || cal.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY) times += cal.timeInMillis; cal.add(Calendar.DAY_OF_MONTH, 1) }
            }
            val h12 = M3.use12h(card, ctx)
            val de = I18n.locale.language == "de"
            val out = ArrayList<Triple<Float, String, Int>>()
            for (t in times) {
                val at = ((t - t0) / span).toFloat()
                if (at > 1 - 0.13f) continue
                if (out.isNotEmpty() && at - out.last().first < 0.11f) continue
                cal.timeInMillis = t
                val label = if (step != null) {
                    val h = cal.get(Calendar.HOUR_OF_DAY)
                    if (h12) { val hh = if (h % 12 == 0) 12 else h % 12; "$hh ${if (h < 12) "AM" else "PM"}" }
                    else if (out.isEmpty() && de) "$h Uhr" else "$h"
                } else if (range == "30d") java.text.SimpleDateFormat(if (de) "d.M." else "M/d", I18n.locale).format(cal.time)
                else java.text.SimpleDateFormat("EEE", I18n.locale).format(cal.time).removeSuffix(".")
                out += Triple(at, label, if (at < 0.05f) -1 else 0)
            }
            out += Triple(1f, M3.t(ctx, "multigraph_now"), 1)
            return out
        }

        render = render@{
            val now = System.currentTimeMillis()
            val n = chart.buckets()
            val t1 = now; val t0 = t1 - RANGE_MS[range]!!
            val rs = rows(t0, t1, n)
            val picked = rs.indexOfFirst { it.e.id == focusId }
            val df = card.opt("default_focus")
            val focus = if (picked >= 0) picked else when (df) {
                is Number -> df.toInt().takeIf { it in rs.indices } ?: 0
                is String -> rs.indexOfFirst { it.e.id == df }.takeIf { it >= 0 } ?: df.toIntOrNull()?.takeIf { it in rs.indices } ?: 0
                else -> 0 }
            // Kopf
            val lives = rs.filter { !it.foreign && it.live != null }.map { it.live!! }
            val summaryMode = M3.str(card, "summary") ?: if (prof.sum) "sum" else "mean"
            var heroUnit = unit
            val (value, label) = when {
                // focus (2.16.0): Wert des Chips im Fokus groß, sein Name darunter
                summaryMode == "focus" -> (rs.getOrNull(focus) ?: rs.firstOrNull()).let { r ->
                    if (r != null && r.unit.isNotEmpty()) heroUnit = r.unit
                    (if (r != null && !r.foreign) r.live else null) to (r?.name ?: "") }
                summaryMode == "entity" && M3.str(card, "summary_entity") != null -> {
                    val sid = card.optString("summary_entity"); val st = p.state(sid)
                    heroUnit = st?.attrs?.optString("unit_of_measurement") ?: unit
                    numeric(st?.state) to (M3.str(card, "summary_name") ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: sid) }
                summaryMode == "median" -> (if (lives.isEmpty()) null else lives.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }) to M3.t(ctx, "multigraph_summary_median")
                summaryMode == "sum" -> (if (lives.isEmpty()) null else lives.sum()) to M3.t(ctx, "multigraph_summary_sum")
                else -> (if (lives.isEmpty()) null else lives.average()) to M3.t(ctx, "multigraph_summary_mean")
            }
            heroN.text = SpannableStringBuilder(value?.let { num(it) } ?: "–").apply {
                val s0 = length; append(" $heroUnit"); setSpan(AbsoluteSizeSpan(15, true), s0, length, 0) }
            heroL.text = label
            var hi = -1
            rs.forEachIndexed { i, r -> if (!r.foreign && r.live != null && (hi < 0 || r.live > rs[hi].live!!)) hi = i }
            val subtitle = when { card.optBoolean("show_subtitle", true).not() -> ""
                rs.isEmpty() && searching -> ""
                rs.isEmpty() -> M3.t(ctx, "multigraph_no_entities")
                hi >= 0 -> classText("highest").replace("{name}", rs[hi].name)
                else -> M3.t(ctx, "multigraph_no_data") }
            header.bind(M3.str(card, "icon") ?: prof.icon, accent, 20f, M3.str(card, "name") ?: classText("title"), subtitle)
            header.name.setTextColor(C.TEXT)

            val scrub = chart.scrub?.takeIf { it < n }
            // Chips
            chips.removeAllViews()
            chips.visibility = if (rs.isNotEmpty() && card.optBoolean("show_chips", true)) View.VISIBLE else View.GONE
            if (chips.visibility == View.VISIBLE) rs.forEachIndexed { i, r ->
                val v = if (scrub != null) r.values[scrub] else r.live
                val hasData = r.live != null || r.values.any { it != null }
                val sel = i == focus
                chips.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.dpi(11), 0, ctx.dpi(13), 0)
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(if (sel) 10f else 17f)
                        if (sel) setColor(M3.tint(r.color, 16f)) else setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.16f)) }
                    alpha = if (hasData && !r.foreign) 1f else 0.5f
                    addView(M3Dot(ctx).apply { color = M3.fill(r.color) }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)))
                    addView(M3.text(ctx, 14f, 400).apply { text = r.name }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(7) })
                    if (card.optBoolean("show_chip_values", true))
                        addView(M3.text(ctx, 14f, 600).apply { text = v?.let { short(it, r.unit) } ?: "–" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(7) })
                    minimumHeight = ctx.dpi(34)
                    setOnClickListener { if (focusId != r.e.id) { focusId = r.e.id; render() } }
                })
            }
            // Graph
            chart.visibility = if (rs.isEmpty()) View.GONE else View.VISIBLE
            chart.set(rs, focus, scrub, shown != range, axisLabels(t0, t1), card, { v -> short(v, unit, true) },
                scrub?.let { s -> val t = t0 + ((s + 0.5) / n * (t1 - t0)).toLong(); val fv = rs.getOrNull(focus)?.takeIf { !it.foreign }?.values?.get(s)
                    "${timeLabel(t)} · ${fv?.let { short(it) } ?: "–"}" }, segFill, M3.ink(C.TEXT, segFill, 4.5))
            chart.onScrub = { render() }
            chart.onWidth = { render() }
            // Fußzeile
            val showRanges = card.optBoolean("show_ranges", true) && ranges.size > 1
            val showFocus = card.optBoolean("show_focus_range", true)
            footer.visibility = if (rs.isNotEmpty() && (showRanges || showFocus)) View.VISIBLE else View.GONE
            rs.getOrNull(focus)?.let { r ->
                val s = if (r.foreign) null else r.series
                val lo = s?.min?.let { m -> r.live?.let { min(m, it) } ?: m }; val hh = s?.max?.let { m -> r.live?.let { max(m, it) } ?: m }
                focusRange.visibility = if (showFocus) View.VISIBLE else View.INVISIBLE
                focusRange.text = SpannableStringBuilder(r.name).apply {
                    setSpan(android.text.style.ForegroundColorSpan(M3.ink(r.color, M3.surface, 4.5)), 0, length, 0)
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
                    if (lo != null && hh != null) append(" · ${num(lo)} – ${num(hh)} ${if (r.foreign) r.unit else unit}") }
            }
            segs.removeAllViews(); segs.visibility = if (showRanges) View.VISIBLE else View.GONE
            if (showRanges) ranges.forEach { r ->
                val act = r == range
                segs.addView(M3.text(ctx, 13f, 600, if (act) M3.ink(C.TEXT, segFill, 4.5) else C.TEXT).apply { gravity = Gravity.CENTER
                    text = M3.t(ctx, "multigraph_range_$r"); alpha = if (act) 1f else 0.75f; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                    background = if (act) GradientDrawable().apply { cornerRadius = ctx.dpf(16f); setColor(segFill) } else null
                    setOnClickListener { if (range != r) { range = r; chart.scrub = null; ensure(); render() } }
                }, LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { if (segs.childCount > 0) marginStart = ctx.dpi(2) })
            }
        }

        // ---- Bindung ----
        val bound = HashSet<String>()
        fun bindAll() { for (e in entries()) if (bound.add(e.id)) p.bind(e.id) { appendLiveAll(); render(); ensure() } }
        M3.str(card, "summary_entity")?.let { p.bind(it) { render() } }
        if (manual == null) discover(p, f, cls, card) { list ->
            discovered = list.map { Entry(it.first, it.second, null) }; searching = false
            bindAll(); ensure(); render()
        }
        bindAll()
        render(); ensure()
        val ticker = object : Runnable { override fun run() { if (f.isAttachedToWindow) { ensure(); render() }; f.postDelayed(this, 60_000L) } }
        f.postDelayed(ticker, 60_000L)
        return f
    }

    /** Sensoren in Zustandsreihenfolge (get_states), je Klasse; 10 min geteilt. Lokal liegen nur abonnierte Zustände. */
    class Cand(val id: String, val state: String, val measurement: Boolean, val friendly: String)
    private var statesCache: Pair<Long, JSONArray>? = null
    /** ab HA-Panel#70: eine laufende get_states-Anfrage für alle Karten; nach STATES_TIMEOUT_MS ohne Antwort wieder frei. */
    internal val statesWaiters = SharedRequest<JSONArray?>()
    const val STATES_TIMEOUT_MS = 15_000L
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun allStates(p: Panel, cb: (JSONArray?) -> Unit) {
        statesCache?.takeIf { System.currentTimeMillis() - it.first < 10 * 60_000L }?.let { cb(it.second); return }
        val c = p.client?.takeIf { it.ready } ?: run { cb(null); return }
        val gen = statesWaiters.join(cb) ?: return
        val rid = c.request(JSONObject().put("type", "get_states")) { ok, msg ->
            val a = if (ok) msg.optJSONArray("result") else null
            if (a != null) statesCache = System.currentTimeMillis() to a
            statesWaiters.finish(gen, a)
        }
        if (rid < 0) statesWaiters.finish(gen, null)
        // Antwort bleibt aus (Verbindung weg, Anfrage verloren): Warteliste mit null freigeben, Karten versuchen es erneut
        else mainHandler.postDelayed({ statesWaiters.finish(gen, null) }, STATES_TIMEOUT_MS)
    }

    val TIER = listOf(
        "group" to Regex("HmIP-HEATING|heizgruppe|heating[ _-]?group|versatile_thermostat|better_thermostat|generic_thermostat|climate[ _-]?group", RegexOption.IGNORE_CASE),
        "wall" to Regex("HmIP-STHD|HmIP-WTH|wandthermostat|wall[ _-]?thermostat", RegexOption.IGNORE_CASE),
        "valve" to Regex("HmIP-eTRV|eTRV|TRV|ventil|radiator[ _-]?valve", RegexOption.IGNORE_CASE))

    /**
     * Wie discoverClimateRooms (Temperatur/Feuchte: je Bereich der erste Sensor in Zustandsreihenfolge, Temperatur nach
     * Stufe Gruppe > frei > Wand > Ventil) bzw. discoverAreaSensors (sonst: Zahlwert + measurement bevorzugt, ohne
     * Kategorie). Nur Sensoren mit Bereich (außer include_entities); Filter include/exclude_area/_floor/_entities.
     */
    private fun discover(p: Panel, view: View, cls: String, card: JSONObject, onList: (List<Pair<String, String>>) -> Unit) {
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val af = M3AreaFloor.of(card); val incE = strs("include_entities").toSet(); val excE = strs("exclude_entities").toSet()
        val tokens = HashMap<String, Int>()
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        lateinit var go: () -> Unit
        go = { allStates(p) { arr ->
            if (arr == null) { view.postDelayed({ if (view.isAttachedToWindow || view.parent == null) go() }, 3000); return@allStates }
            val cands = ArrayList<Cand>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("entity_id"); if (!id.startsWith("sensor.")) continue
                val at = o.optJSONObject("attributes") ?: continue
                if (at.optString("device_class") != cls) continue
                cands += Cand(id, o.optString("state"), at.optString("state_class") == "measurement", at.optString("friendly_name").ifEmpty { id })
            }
            val climate = cls == "temperature" || cls == "humidity"
            val byKey = LinkedHashMap<String, Pair<String, String>>()   // Bereich -> (id, Name)
            val tiers = HashMap<String, HashMap<String, String>>()
            val score = HashMap<String, Int>()
            for (cd in cands) {
                val named = cd.id in incE
                if (!named && Registry.isHidden(cd.id)) continue
                if (cd.id in excE) continue
                if (!climate && Registry.categoryOf(cd.id) != null) continue
                val area = Registry.areaIdOf(cd.id)
                if (area != null && !af.passes(area)) continue
                if (area == null && !named) continue
                val key = area ?: "solo:${cd.id}"
                val name = area?.let { Registry.areaName(it) } ?: cd.friendly
                if (climate && cls == "temperature") {
                    val hay = listOf(Registry.device(cd.id) ?: "", Registry.platformOf(cd.id) ?: "", cd.id, cd.friendly).joinToString(" ")
                    val tier = TIER.firstOrNull { it.second.containsMatchIn(hay) }?.first ?: "plain"
                    val m = tiers.getOrPut(key) { HashMap() }; if (tier !in m) m[tier] = cd.id
                    if (key !in byKey) byKey[key] = "" to name
                } else if (climate) {
                    if (key !in byKey) byKey[key] = cd.id to name
                } else {
                    val sc = (if (numeric(cd.state) != null) 2 else 0) + (if (cd.measurement) 1 else 0)
                    if (key !in byKey || sc > (score[key] ?: -1)) { byKey[key] = cd.id to name; score[key] = sc }
                }
            }
            if (cls == "temperature") for ((k, v) in byKey.entries.toList()) {
                val m = tiers[k] ?: continue
                byKey[k] = (listOf("group", "plain", "wall", "valve").firstNotNullOfOrNull { m[it] } ?: "") to v.second
            }
            val list = byKey.values.filter { it.first.isNotEmpty() }
            view.post {
                for ((id, _) in list) if (id !in tokens && p.state(id) == null) p.client?.watch(id) { view.post { onList(list) } }?.takeIf { it >= 0 }?.let { tokens[id] = it }
                onList(list)
            }
        } }
        go()
    }

    /** Kurvenfläche mit Achse; Wischen liest einen Zeitpunkt. */
    class Chart(ctx: Context, private val hDp: Int) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val padR = 7 * d; private val padY = 10 * d; private val axisGap = 12 * d; private val axisH = 16 * d
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; typeface = Theme.typeface(400) }
        private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d; typeface = Theme.typeface(600) }
        private var rows: List<Row> = emptyList(); private var focus = 0; private var stale = false
        private var labels: List<Triple<Float, String, Int>> = emptyList()
        private var card = JSONObject(); private var short: (Double) -> String = { it.toString() }
        private var tip: String? = null; private var tipFill = 0; private var tipInk = 0
        var scrub: Int? = null
        var onScrub: () -> Unit = {}
        var onWidth: () -> Unit = {}
        private var lastW = 0
        private val linger = Runnable { scrub = null; onScrub() }

        fun totalH() = ((hDp + 12 + 16) * d).toInt()
        fun buckets(): Int { val w = width - padR; return if (w <= 0) 24 else (w / (4 * d)).roundToInt().coerceIn(24, 240) }

        fun set(rows: List<Row>, focus: Int, scrub: Int?, stale: Boolean, labels: List<Triple<Float, String, Int>>, card: JSONObject,
                short: (Double) -> String, tip: String?, tipFill: Int, tipInk: Int) {
            this.rows = rows; this.focus = focus; this.stale = stale; this.labels = labels; this.card = card; this.short = short
            this.tip = tip; this.tipFill = tipFill; this.tipInk = tipInk
            alpha = if (stale) 0.4f else 1f
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (w != lastW) { lastW = w; post { onWidth() } } }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val n = buckets()
            fun at() = (min(0.9999f, max(0f, e.x / max(1f, width - padR))) * n).toInt()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); removeCallbacks(linger); scrub = at(); onScrub() }
                MotionEvent.ACTION_MOVE -> { val b = at(); if (b != scrub) { scrub = b; onScrub() } }
                MotionEvent.ACTION_UP -> { postDelayed(linger, 2000) }
                MotionEvent.ACTION_CANCEL -> { scrub = null; onScrub() }
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            if (rows.isEmpty()) return
            val h = hDp * d; val plotW = max(1f, width - padR)
            val drawn = rows.filter { !it.foreign }
            val n = rows[0].values.size; if (n == 0) return
            var lo = Double.POSITIVE_INFINITY; var hi = Double.NEGATIVE_INFINITY
            for (r in drawn) { for (v in r.values) if (v != null) { lo = min(lo, v); hi = max(hi, v) }; r.live?.let { lo = min(lo, it); hi = max(hi, it) } }
            val sec = HaUi.alpha(C.TEXT, 0.7f)
            if (lo <= hi) {
                val span = (hi - lo).takeIf { it > 0 } ?: 1.0
                val a = if (hi == lo) lo - span / 2 else lo; val b = if (hi == lo) hi + span / 2 else hi
                val inner = max(1f, h - 2 * padY)
                fun y(v: Double) = (padY + (b - v) / (b - a) * inner).toFloat()
                fun x(i: Int) = (i + 0.5f) / n * plotW
                // Raster
                val grid = card.optString("grid_lines", "horizontal")
                pen.strokeWidth = d; pen.color = HaUi.alpha(C.TEXT, 0.12f); pen.pathEffect = DashPathEffect(floatArrayOf(3 * d, 5 * d), 0f)
                val ticks = if (grid == "horizontal" || grid == "both") niceTicks(lo, hi, card.optInt("y_ticks", 3).coerceIn(1, 10)).filter { it > lo && it < hi } else emptyList()
                for (v in ticks) c.drawLine(0f, y(v), plotW, y(v), pen)
                if (grid == "vertical" || grid == "both") for (l in labels) if (l.first > 0 && l.first < 1) c.drawLine(l.first * plotW, 0f, l.first * plotW, h, pen)
                if (card.optBoolean("show_now_marker") && !stale) { pen.color = HaUi.alpha(C.PRIMARY, 0.6f); pen.strokeWidth = 1.5f * d
                    pen.pathEffect = DashPathEffect(floatArrayOf(4 * d, 3 * d), 0f); c.drawLine(plotW, 0f, plotW, h, pen) }
                pen.pathEffect = null
                val radius = max(1, (n / 32.0).roundToInt())
                fun runs(r: Row): Pair<List<Pair<FloatArray, FloatArray>>, Pair<Float, Float>?> {
                    val sm = smooth(r.values, radius)
                    val out = ArrayList<Pair<ArrayList<Float>, ArrayList<Float>>>()
                    var cur: Pair<ArrayList<Float>, ArrayList<Float>>? = null
                    for (i in 0 until n) { val v = sm[i]; if (v == null) { cur = null; continue }
                        if (cur == null) { cur = ArrayList<Float>() to ArrayList(); out += cur }
                        cur.first += x(i); cur.second += y(v) }
                    val end = if (r.live != null && !r.foreign && !stale) plotW to y(r.live) else null
                    if (end != null && out.isNotEmpty() && r.values[n - 1] != null) { out.last().first += end.first; out.last().second += end.second }
                    return out.map { it.first.toFloatArray() to it.second.toFloatArray() } to end
                }
                rows.forEachIndexed { i, r ->
                    if (r.foreign || i == focus) return@forEachIndexed
                    val path = Path(); runs(r).first.forEach { (xs, ys) -> monotone(path, xs, ys) }
                    pen.strokeWidth = 2 * d; pen.color = HaUi.alpha(M3.fill(r.color), 0.6f); c.drawPath(path, pen)
                }
                val fr = rows.getOrNull(focus)
                if (fr != null && !fr.foreign) {
                    val stroke = M3.fill(fr.color)
                    val (rr, end) = runs(fr)
                    fillP.shader = LinearGradient(0f, 0f, 0f, h, HaUi.alpha(stroke, 0.18f), HaUi.alpha(stroke, 0f), Shader.TileMode.CLAMP)
                    for ((xs, ys) in rr) { val ar = Path(); monotone(ar, xs, ys); ar.lineTo(xs.last(), h); ar.lineTo(xs[0], h); ar.close(); c.drawPath(ar, fillP) }
                    fillP.shader = null
                    val path = Path(); rr.forEach { (xs, ys) -> monotone(path, xs, ys) }
                    pen.strokeWidth = 3.5f * d; pen.color = stroke; c.drawPath(path, pen)
                    fun dot(cx: Float, cy: Float) { fillP.color = stroke; c.drawCircle(cx, cy, 5 * d, fillP)
                        pen.strokeWidth = 2.5f * d; pen.color = M3.surface; c.drawCircle(cx, cy, 5 * d, pen) }
                    val s = scrub
                    if (s == null) end?.let { dot(it.first, it.second) }
                    else { pen.strokeWidth = d; pen.color = HaUi.alpha(C.TEXT, 0.35f); c.drawLine(x(s), 0f, x(s), h, pen)
                        fr.values.getOrNull(s)?.let { dot(x(s), y(it)) } }
                }
                // Hoch/Tief
                if (card.optBoolean("show_extremes", true) && scrub == null) for (v in listOf(hi, lo)) {
                    val t = short(v); val tw = pill.measureText(t); val cy = y(v)
                    fillP.color = HaUi.alpha(M3.surface, 0.8f)
                    c.drawRoundRect(RectF(0f, cy - 9 * d, tw + 14 * d, cy + 9 * d), 10 * d, 10 * d, fillP)
                    pill.color = sec; c.drawText(t, 7 * d, cy + 4 * d, pill)
                }
                if (card.optBoolean("show_y_labels")) for (v in ticks) {
                    if (card.optBoolean("show_extremes", true) && scrub == null && !(y(v) - y(hi) > 28 * d && y(lo) - y(v) > 12 * d)) continue
                    txt.textSize = 10 * d; txt.color = HaUi.alpha(sec, 0.8f); c.drawText(short(v), 2 * d, y(v) - 3 * d, txt); txt.textSize = 12 * d
                }
                // Zeitpunkt-Pille
                val tp = tip; val s = scrub
                if (tp != null && s != null) {
                    pill.textSize = 12 * d; val tw = pill.measureText(tp) + 20 * d
                    val cx = min(max(x(s), 56 * d), max(56 * d, plotW - 56 * d)).coerceIn(tw / 2, width - tw / 2)
                    fillP.color = tipFill
                    c.drawRoundRect(RectF(cx - tw / 2, 0f, cx + tw / 2, 24 * d), 12 * d, 12 * d, fillP)
                    pill.color = tipInk; c.drawText(tp, cx - tw / 2 + 10 * d, 16.5f * d, pill); pill.textSize = 11 * d
                }
            }
            // Achse
            if (card.optBoolean("show_axis", true)) {
                txt.color = sec
                val base = h + axisGap - txt.ascent()
                for ((at, l, al) in labels) {
                    val tw = txt.measureText(l); val px = at * plotW
                    val x0 = when (al) { -1 -> px; 1 -> px - tw; else -> px - tw / 2 }
                    c.drawText(l, x0, base, txt)
                }
            }
        }
    }
}
