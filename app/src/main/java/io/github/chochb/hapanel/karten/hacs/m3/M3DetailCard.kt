package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.DashPathEffect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * m3-detail-card (src/m3-detail-card.ts): Detailansicht einer Entität. Art nach Domäne (shared/detail-kind.ts):
 * numeric = Wert 52/700 (lang 40, Text 28) + Einheit 20/300, Trend-Pille 26/10 (±45°-Pfeil, Tönung 18 %), „seit“, Zeitraum-Segmente
 * (1h/24h/7d/30d, Pillen 32, aktiv Akzent), Kurve 170 (Linie 2,6, Verlauf 32→0 %, Min/Max-Ringe, Achse 9 @35 %), Kacheln Min/Ø/Max(/Summe);
 * binary/states = Zeitleiste 32/10 + letzte Wechsel, Paar-Kacheln bzw. Anteile; control = großer Schalter 128×208/40 (switch/input_boolean)
 * oder eingebettete M3-Karte; info = Wetterkacheln. Einklappbare „Weitere Details“ (40/20) mit Geräte-Geschwistern (Zeilen 44/15, Symbol 26/9).
 */
object M3DetailCard : CardType {
    override val types = setOf("custom:m3-detail-card")
    override val specs = mapOf("custom:m3-detail-card" to """{"keys": ["animation", "card_background", "card_version", "color", "control_card", "control_options", "corners", "detail_mode", "details", "entity", "glass_background", "icon", "max_related", "name", "radius", "range", "ranges", "secondary_color", "secondary_entity", "secondary_text_color", "secondary_y_min_span", "show_related", "show_tooltip", "smoothing", "stats", "text_color", "trend_inverted", "type_overrides", "y_axis", "y_min_span"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val HOUR = 3_600_000L
    val RANGE_MS = linkedMapOf("1h" to HOUR, "24h" to 24 * HOUR, "7d" to 7 * 24 * HOUR, "30d" to 30 * 24 * HOUR)
    private val MORE_INFO_ONLY = setOf("update", "button", "input_button", "script", "scene", "event", "image", "camera")
    private val CONTROL = setOf("light", "switch", "fan", "cover", "climate", "media_player", "humidifier", "vacuum", "lock", "input_boolean")
    private val INFO = setOf("weather", "person", "device_tracker", "sun")
    private val BINARY = setOf("binary_sensor", "automation", "schedule")
    private val NUMERIC = setOf("sensor", "number", "input_number", "counter")
    private val MISSING = setOf("unavailable", "unknown")
    private val ACTIVE = setOf("on", "open", "unlocked", "home", "playing", "heat", "cool", "cleaning")
    private const val CLASS_COOL2 = 0xFF7FC4D6.toInt()

    private val CLASS_COLORS = mapOf("temperature" to M3.HEAT, "humidity" to M3.COOL, "moisture" to M3.COOL, "precipitation" to M3.COOL, "battery" to M3.OK,
        "power" to M3.SOLAR, "energy" to M3.SOLAR, "current" to M3.SOLAR, "voltage" to M3.SOLAR, "illuminance" to M3.LIGHT, "irradiance" to M3.LIGHT,
        "carbon_dioxide" to M3.DRY_AUTO, "volatile_organic_compounds" to M3.DRY_AUTO, "pm25" to M3.DRY_AUTO, "signal_strength" to M3.OFF, "data_rate" to M3.GRID,
        "data_size" to M3.GRID, "water" to M3.COOL, "gas" to M3.HEAT, "pressure" to M3.GRID, "atmospheric_pressure" to M3.GRID)
    private val CLASS_ICONS = mapOf("temperature" to "mdi:thermometer", "humidity" to "mdi:water-percent", "moisture" to "mdi:water", "battery" to "mdi:battery",
        "power" to "mdi:flash", "energy" to "mdi:lightning-bolt", "current" to "mdi:current-ac", "voltage" to "mdi:sine-wave", "illuminance" to "mdi:brightness-5",
        "carbon_dioxide" to "mdi:molecule-co2", "pm25" to "mdi:blur", "signal_strength" to "mdi:wifi", "pressure" to "mdi:gauge", "atmospheric_pressure" to "mdi:gauge",
        "water" to "mdi:water", "gas" to "mdi:fire", "data_rate" to "mdi:transfer", "precipitation" to "mdi:weather-rainy")
    private val DOMAIN_COLORS = mapOf("light" to M3.LIGHT, "cover" to M3.COVER, "media_player" to M3.MEDIA, "climate" to M3.HEAT, "humidifier" to M3.COOL,
        "vacuum" to M3.DRY_AUTO, "switch" to M3.OK, "input_boolean" to M3.OK, "fan" to M3.FAN, "lock" to M3.OK, "weather" to M3.LIGHT, "person" to M3.HOME, "device_tracker" to M3.HOME)
    private val BINARY_COLORS = mapOf("door" to M3.COVER, "window" to M3.COVER, "opening" to M3.COVER, "garage_door" to M3.COVER, "motion" to M3.LIGHT,
        "occupancy" to M3.LIGHT, "presence" to M3.LIGHT, "moisture" to M3.COOL, "smoke" to M3.HEAT, "gas" to M3.HEAT, "problem" to M3.HEAT, "safety" to M3.HEAT,
        "connectivity" to M3.OK, "plug" to M3.OK, "power" to M3.SOLAR)
    private val BINARY_ICONS = mapOf("door" to ("mdi:door-open" to "mdi:door-closed"), "garage_door" to ("mdi:garage-open" to "mdi:garage"),
        "window" to ("mdi:window-open" to "mdi:window-closed"), "opening" to ("mdi:square-outline" to "mdi:square"), "motion" to ("mdi:motion-sensor" to "mdi:motion-sensor-off"),
        "occupancy" to ("mdi:home" to "mdi:home-outline"), "presence" to ("mdi:home" to "mdi:home-outline"), "moisture" to ("mdi:water-alert" to "mdi:water-off"),
        "smoke" to ("mdi:smoke-detector-alert" to "mdi:smoke-detector"), "connectivity" to ("mdi:check-network-outline" to "mdi:close-network-outline"),
        "plug" to ("mdi:power-plug" to "mdi:power-plug-off"), "battery" to ("mdi:battery-alert" to "mdi:battery"), "problem" to ("mdi:alert-circle" to "mdi:check-circle"))
    private val DOMAIN_ICONS = mapOf("light" to "mdi:lightbulb", "cover" to "mdi:window-shutter", "media_player" to "mdi:play-box", "climate" to "mdi:thermostat",
        "humidifier" to "mdi:air-humidifier", "vacuum" to "mdi:robot-vacuum", "switch" to "mdi:toggle-switch", "input_boolean" to "mdi:toggle-switch", "fan" to "mdi:fan",
        "lock" to "mdi:lock", "weather" to "mdi:weather-partly-cloudy", "person" to "mdi:account", "device_tracker" to "mdi:map-marker",
        "binary_sensor" to "mdi:checkbox-blank-circle-outline", "select" to "mdi:format-list-bulleted", "input_select" to "mdi:format-list-bulleted", "automation" to "mdi:robot")

    fun kind(id: String, st: EntityState?, overrides: JSONObject? = null): String? {
        if (st == null) return null
        val d = id.substringBefore('.')
        (overrides?.optString(id)?.ifEmpty { null } ?: overrides?.optString(d)?.ifEmpty { null })?.let { if (it in setOf("numeric", "binary", "states", "control", "info")) return it }
        if (d in MORE_INFO_ONLY) return null
        if (d in CONTROL) return "control"
        if (d in INFO) return "info"
        if (d in BINARY) return "binary"
        if (d in NUMERIC) {
            if (st.attrs.optString("device_class") == "timestamp") return "states"
            if (st.attrs.has("unit_of_measurement") || st.attrs.optString("state_class").isNotEmpty()) return "numeric"
            return if (st.state.trim().toDoubleOrNull()?.isFinite() == true) "numeric" else "states"
        }
        return "states"
    }

    private fun tempColor(v: Double, unit: String?): Int? {
        if (!v.isFinite()) return null
        val c = if (unit == "°F") (v - 32) * 5 / 9 else v
        return when { c < 19 -> M3.COOL; c < 21 -> CLASS_COOL2; c < 24 -> M3.DRY_AUTO; c < 26 -> M3.LIGHT; else -> M3.HEAT }
    }

    fun accentOf(card: JSONObject?, id: String, st: EntityState): Int {
        card?.let { M3.color(it.opt("color")) }?.let { return it }
        val d = id.substringBefore('.'); val cls = st.attrs.optString("device_class")
        if (cls == "temperature") tempColor(st.state.toDoubleOrNull() ?: Double.NaN, st.attrs.optString("unit_of_measurement"))?.let { return it }
        return (if (d == "binary_sensor") BINARY_COLORS[cls] else CLASS_COLORS[cls]) ?: DOMAIN_COLORS[d] ?: C.PRIMARY
    }

    fun iconOf(card: JSONObject?, id: String, st: EntityState): String {
        card?.let { M3.str(it, "icon") }?.let { return it }
        st.attrs.optString("icon").ifEmpty { null }?.let { return it }
        val cls = st.attrs.optString("device_class")
        if (id.startsWith("binary_sensor.")) BINARY_ICONS[cls]?.let { return if (st.state == "on") it.first else it.second }
        return CLASS_ICONS[cls] ?: DOMAIN_ICONS[id.substringBefore('.')] ?: "mdi:eye"
    }

    class Seg(val state: String, val from: Long, val to: Long)

    private fun defaultControl(id: String): JSONObject? {
        val o = JSONObject().put("entity", id)
        return when (id.substringBefore('.')) {
            "light" -> o.put("type", "custom:m3-light-card")
            "cover" -> o.put("type", "custom:m3-cover-card").put("mode", "single")
            "climate" -> o.put("type", "custom:m3-climate-card")
            "media_player" -> o.put("type", "custom:m3-media-card")
            "humidifier" -> o.put("type", "custom:m3-humidifier-card")
            "vacuum" -> o.put("type", "custom:m3-vacuum-card")
            "switch", "fan", "lock", "input_boolean" -> o.put("type", "custom:m3-button-card").put("show_state", true).put("show_icon_background", true)
            else -> null
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card, gapDp = 16, padDp = 16)
        // im Detail-Blatt (M3DetailSheet) ist das Blatt die Fläche: kein Rahmen, kein Innenabstand, dafür Schließen-Taste
        val inSheet = card.optBoolean("_in_sheet")
        if (inSheet) { f.background = null; f.clipToOutline = false; f.setPadding(0, 0, 0, 0) }
        val de = I18n.locale.language == "de"
        fun t(k: String) = M3.t(ctx, k)
        val overrides = card.optJSONObject("type_overrides")
        val ranges = (card.optJSONArray("ranges")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in RANGE_MS } } ?: emptyList()).ifEmpty { RANGE_MS.keys.toList() }
        var entity = M3.str(card, "entity") ?: return f.apply { add(M3.text(ctx, 14f, 400).apply { text = "entity?" }) }
        val own = { entity == M3.str(card, "entity") }
        var picked: String? = null
        fun range(): String { val w = picked ?: M3.str(card, "range") ?: "24h"; return if (w in ranges) w else if ("24h" in ranges) "24h" else ranges[0] }
        var series: M3MultiGraphCard.Series? = null; var seriesKey: String? = null; var seriesRange = ""
        var timeline: List<Seg>? = null; var timelineKey: String? = null; var timelineRange = ""
        var fetchKey: String? = null; var seq = 0
        val detailsMode = M3.str(card, "details")?.takeIf { it in setOf("expanded", "collapsed", "hidden") } ?: "collapsed"
        var detailsOpen = false
        var pendingToggle: Boolean? = null
        lateinit var render: () -> Unit
        lateinit var bindEntity: () -> Unit
        val watched = HashMap<String, Int>()

        fun decimals(id: String, st: EntityState): Int {
            Registry.precision(id)?.let { return it }
            val dot = st.state.indexOf('.'); return if (dot < 0) 0 else min(2, st.state.length - dot - 1)
        }
        fun fmt(v: Double, d: Int) = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = d; maximumFractionDigits = d }.format(v)
        fun stateText(id: String, st: EntityState): String = Ha.stateText(id, st)
        fun since(lc: Double): String {
            if (lc <= 0) return ""
            val s = ((System.currentTimeMillis() - lc * 1000) / 1000).toLong()
            return try {
                val r = android.icu.text.RelativeDateTimeFormatter.getInstance(android.icu.util.ULocale.forLocale(I18n.locale))
                when {
                    s < 3600 -> r.format((s / 60.0).roundToInt().toDouble(), android.icu.text.RelativeDateTimeFormatter.Direction.LAST, android.icu.text.RelativeDateTimeFormatter.RelativeUnit.MINUTES)
                    s < 86400 -> r.format((s / 3600.0).roundToInt().toDouble(), android.icu.text.RelativeDateTimeFormatter.Direction.LAST, android.icu.text.RelativeDateTimeFormatter.RelativeUnit.HOURS)
                    else -> r.format((s / 86400.0).roundToInt().toDouble(), android.icu.text.RelativeDateTimeFormatter.Direction.LAST, android.icu.text.RelativeDateTimeFormatter.RelativeUnit.DAYS)
                }
            } catch (e: Throwable) { "" }
        }
        fun span(ms: Long): String {
            val m = ms / 60_000; val h = m / 60; val d = h / 24
            return if (de) when { d > 0 -> "$d Tg. ${h % 24} Std."; h > 0 -> "$h Std. ${m % 60} Min."; else -> "${max(m, if (ms > 0) 1 else 0)} Min." }
            else when { d > 0 -> "${d}d ${h % 24}h"; h > 0 -> "${h}h ${m % 60}m"; else -> "${max(m, if (ms > 0) 1 else 0)}m" }
        }
        fun clock(ms: Long) = java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))
        fun when2(ms: Long): String {
            val z = java.time.ZoneId.systemDefault()
            val same = java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalDate() == java.time.LocalDate.now(z)
            return if (same) clock(ms) else java.text.SimpleDateFormat(if (de) "d. MMM, " else "MMM d, ", I18n.locale).format(java.util.Date(ms)) + clock(ms)
        }
        fun timeLabel(tm: Long, r: String): String = when (r) {
            "30d" -> java.text.SimpleDateFormat(if (de) "d.M." else "M/d", I18n.locale).format(java.util.Date(tm))
            "7d" -> java.text.SimpleDateFormat("EEE", I18n.locale).format(java.util.Date(tm)).replace(".", "")
            else -> clock(tm)
        }
        fun labels(t0: Long, r: String): List<Pair<Float, String>> {
            val sp = RANGE_MS[r]!!; val round = when (r) { "1h" -> 15 * 60_000L; "24h" -> HOUR; else -> 24 * HOUR }
            val tz = java.util.TimeZone.getDefault()
            val out = ArrayList<Pair<Float, String>>()
            for (i in 0 until 3) {
                val raw = t0 + sp * i / 3
                val off = tz.getOffset(raw).toLong()
                val tm = if (round >= 24 * HOUR) ((raw + off + round - 1) / round) * round - off else ((raw + round - 1) / round) * round
                out += ((tm - t0).toFloat() / sp) to timeLabel(tm, r)
            }
            out += 1f to t("detail_now")
            return out
        }

        fun fetch(force: Boolean = false) {
            val st = p.state(entity) ?: return
            val k = kind(entity, st, overrides) ?: return
            if (k == "info") return
            val c = p.client?.takeIf { it.ready } ?: return
            val r = range(); val key = "$entity|$r|$k"
            if (!force && key == fetchKey) return
            fetchKey = key; val my = ++seq; val id = entity
            val now = System.currentTimeMillis(); val win = RANGE_MS[r]!!; val start = now - win
            if (k == "numeric") {
                fun done(s: M3MultiGraphCard.Series) = f.post { if (my != seq) return@post; series = s; seriesKey = id; seriesRange = r; render() }
                fun hist() {
                    c.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(now))
                        .put("entity_ids", JSONArray().put(id)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                        val a = if (ok) msg.optJSONObject("result")?.optJSONArray(id) else null
                        done(M3MultiGraphCard.historySeries(a, start))
                    }
                }
                if (win > 2 * 24 * HOUR && st.attrs.optString("state_class").isNotEmpty())
                    M3Energy.stats(p, listOf(id), (start / HOUR) * HOUR, ((now + HOUR - 1) / HOUR) * HOUR, "hour", listOf("mean", "min", "max", "state")) { res ->
                        val s = M3MultiGraphCard.statSeries(res?.optJSONArray(id), start)
                        if (s != null) done(s) else hist()
                    }
                else hist()
            } else {
                c.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("end_time", Prefetch.iso(now))
                    .put("entity_ids", JSONArray().put(id)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                    val a = if (ok) msg.optJSONObject("result")?.optJSONArray(id) else null
                    val pts = ArrayList<Pair<Long, String>>()
                    if (a != null) for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue
                        val ts = ((if (o.has("lu")) o.optDouble("lu") else o.optDouble("lc", 0.0)) * 1000).toLong()
                        val s = o.optString("s"); if (pts.isNotEmpty() && pts.last().second == s) continue
                        pts += max(start, ts) to s }
                    val segs = pts.mapIndexed { i, (ts, s) -> Seg(s, ts, if (i + 1 < pts.size) pts[i + 1].first else now) }.filter { it.to > it.from }
                    f.post { if (my != seq) return@post; timeline = segs; timelineKey = id; timelineRange = r; render() }
                }
            }
        }

        // ---- Bausteine ----
        val btnBg = M3.tint(C.TEXT, 5f)
        fun tile(value: CharSequence, label: String, color: Int, dense: Boolean = false, twoLine: Boolean = false): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ctx.dpi(if (dense) 4 else 10), ctx.dpi(10), ctx.dpi(if (dense) 4 else 10), ctx.dpi(10)); background = M3.rounded(btnBg, 16f, ctx)
            addView(M3.text(ctx, if (twoLine) 15f else if (dense) 14f else 17f, 700, color, if (twoLine) 2 else 1).apply { text = value; gravity = Gravity.CENTER
                if (twoLine) minLines = 2 }, LinearLayout.LayoutParams(-1, -2))
            addView(M3.text(ctx, 9f, 500).apply { text = label.uppercase(I18n.locale); alpha = 0.6f; gravity = Gravity.CENTER; letterSpacing = 0.06f }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(2) })
        }
        fun withUnit(v: String, unit: String?, sz: Float): CharSequence {
            if (unit.isNullOrEmpty()) return v
            val s = android.text.SpannableString("$v$unit")
            s.setSpan(android.text.style.AbsoluteSizeSpan(sz.roundToInt(), true), v.length, s.length, 0)
            s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.NORMAL), v.length, s.length, 0)
            return s
        }
        fun tilesRow(views: List<View>): View = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
            views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(8) }) } }

        fun segments(accent: Int): View? {
            if (ranges.size < 2) return null
            val fill = M3.fill(accent); val cur = range()
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4)); background = M3.rounded(btnBg, 20f, ctx)
                ranges.forEachIndexed { i, r -> val act = r == cur
                    addView(M3.text(ctx, 13f, 600, if (act) M3.on(fill) else C.TEXT).apply { text = t("detail_range_$r"); gravity = Gravity.CENTER; alpha = if (act) 1f else 0.7f
                        background = if (act) M3.rounded(fill, 12f, ctx) else null
                        setOnClickListener { if (picked != r) { picked = r; render(); fetch() } } }, LinearLayout.LayoutParams(0, ctx.dpi(32), 1f).apply { if (i > 0) marginStart = ctx.dpi(2) }) } }
        }

        fun axis(lbls: List<Pair<Float, String>>): View = object : View(ctx) {
            val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(9f); color = HaUi.alpha(C.TEXT, 0.35f); typeface = Theme.typeface(400) }
            override fun onDraw(c: Canvas) {
                val y = ctx.dpf(11f)
                lbls.forEachIndexed { i, (x, s) -> val w = pt.measureText(s)
                    val px = when { i == lbls.size - 1 -> width - w; i == 0 && x < 0.08f -> x * width; else -> x * width - w / 2 }
                    c.drawText(s, px.coerceIn(0f, max(0f, width - w)), y, pt) }
            }
        }

        fun stateColors(states: List<String>, accent: Int, two: Boolean): Map<String, Int> {
            val neutral = M3.tint(C.TEXT, 22f)
            if (two) return states.associateWith { if (it in ACTIVE) accent else neutral }
            val pal = arrayListOf(accent)
            for (c in listOf(M3.DRY_AUTO, M3.MEDIA, M3.LIGHT, M3.HEAT, M3.GRID, M3.SOLAR, M3.COOL)) if (pal.all { dist(it, c) > 60 }) pal += c
            return states.mapIndexed { i, s -> s to (pal.getOrNull(i) ?: M3.OFF) }.toMap()
        }

        fun bar(segs: List<Seg>, t0: Long, t1: Long, colors: Map<String, Int>, stale: Boolean): View = object : View(ctx) {
            val pnt = Paint(Paint.ANTI_ALIAS_FLAG); val path = Path(); val rect = RectF()
            val hatch = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = M3.tint(C.TEXT, 14f); strokeWidth = ctx.dpf(2f) }
            override fun onDraw(c: Canvas) {
                val r = ctx.dpf(10f); rect.set(0f, 0f, width.toFloat(), height.toFloat())
                path.reset(); path.addRoundRect(rect, r, r, Path.Direction.CW); c.save(); c.clipPath(path)
                pnt.color = btnBg; c.drawRect(rect, pnt)
                val sp = (t1 - t0).toFloat()
                for (s in segs) { val a = max(t0, s.from); val b = min(t1, s.to); if (b <= a) continue
                    val x0 = (a - t0) / sp * width; val x1 = max(x0 + 1f, (b - t0) / sp * width)
                    if (s.state in MISSING) { c.save(); c.clipRect(x0, 0f, x1, height.toFloat()); var x = x0 - height; while (x < x1) { c.drawLine(x, height.toFloat(), x + height, 0f, hatch); x += ctx.dpf(6f) }; c.restore() }
                    else { pnt.color = colors[s.state] ?: M3.OFF; c.drawRect(x0, 0f, x1, height.toFloat(), pnt) } }
                c.restore()
            }
        }.apply { alpha = if (stale) 0.4f else 1f }

        fun events(segs: List<Seg>, t0: Long, txtOf: (String) -> String, color: (String) -> Int, durations: Boolean): View? {
            val ev = segs.filter { it.to > t0 }.reversed().take(6); if (ev.isEmpty()) return null
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                for (e in ev) addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL
                        if (e.state in MISSING) { setColor(Color.TRANSPARENT); setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.45f)) } else setColor(color(e.state)) } }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)).apply { marginEnd = ctx.dpi(10) })
                    addView(M3.text(ctx, 13f, 500).apply { text = txtOf(e.state) }, LinearLayout.LayoutParams(0, -2, 1f))
                    if (durations) addView(M3.text(ctx, 12f, 400).apply { text = span(e.to - e.from); alpha = 0.6f }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(12) })
                    addView(M3.text(ctx, 12f, 400).apply { text = when2(e.from); alpha = 0.6f })
                    setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(btnBg, 12f, ctx) }, LinearLayout.LayoutParams(-1, ctx.dpi(34)).apply { bottomMargin = ctx.dpi(6) })
            }
        }

        /** _switchTo: Schritt zur Nachbar-Entität (Zeitraum bleibt, Verlauf neu). */
        fun switchTo(id: String) { if (id == entity) return; entity = id; series = null; timeline = null; fetchKey = null; bindEntity(); render(); fetch() }

        fun relatedRows(st: EntityState): View? {
            if (!M3.bool(card, "show_related", true)) return null
            val dev = Registry.deviceOf(entity) ?: return null
            val all = (Registry.deviceEntities()[dev] ?: emptyList()).filter { it != entity && Registry.categoryOf(it) != 0 && !Registry.isHidden(it) }
            // lokal liegen nur abonnierte Zustände: Geschwister nachabonnieren
            for (id in all) if (p.state(id) == null && id !in watched) watched[id] = p.client?.watch(id) { f.post { render() } } ?: -1
            val ids = all.filter { p.state(it) != null && kind(it, p.state(it)) != null }
                .sortedWith(compareBy({ Registry.categoryOf(it) == 1 }, { it })).take(card.optInt("max_related", 5))
            if (ids.isEmpty()) return null
            return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(M3.text(ctx, 13f, 400).apply { text = t("detail_related"); alpha = 0.6f }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(4); bottomMargin = ctx.dpi(2) })
                for (id in ids) { val s = p.state(id)!!; val acc = accentOf(null, id, s)
                    val num = s.state !in MISSING && s.state.trim().toDoubleOrNull()?.isFinite() == true
                    val unit = s.attrs.optString("unit_of_measurement").ifEmpty { null }
                    val tsMs = if (s.attrs.optString("device_class") == "timestamp") try { java.time.OffsetDateTime.parse(s.state).toInstant().toEpochMilli() } catch (e: Exception) { null } else null
                    val value = if (s.state in MISSING) "—" else if (tsMs != null) when2(tsMs) else if (num) fmt(s.state.toDouble(), decimals(id, s)) + (unit?.let { " $it" } ?: "") else stateText(id, s)
                    val well = M3.tint(acc, 20f)
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                        background = M3.rounded(btnBg, 15f, ctx)
                        addView(FrameLayout(ctx).apply { background = M3.rounded(well, 9f, ctx); addView(IconView(ctx, 16, false).apply { gravity = Gravity.CENTER; set(iconOf(null, id, s), M3.ink(acc, well), false) }, FrameLayout.LayoutParams(-1, -1)) },
                            LinearLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26)).apply { marginEnd = ctx.dpi(12) })
                        val (en, dn, _) = Registry.nameParts(id)
                        addView(M3.text(ctx, 14f, 600).apply { text = en ?: Ha.friendly(s, id).let { fr -> dn?.let { d -> if (fr.startsWith("$d ")) fr.removePrefix("$d ").trim() else fr } ?: fr }; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(M3.text(ctx, 14f, 700, M3.ink(acc, M3.surface)).apply { text = value }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
                        addView(IconView(ctx, 18, false).apply { set("mdi:chevron-right", C.TEXT, false); alpha = 0.4f }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)).apply { marginStart = ctx.dpi(6) })
                        setOnClickListener { switchTo(id) } },
                        LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(6) }) }
            }
        }

        render = render@{
            f.removeAllViews()
            val st = p.state(entity)
            if (st == null) { f.add(M3.text(ctx, 14f, 400).apply { text = "$entity – ${t("detail_unavailable")}"; alpha = 0.6f }); return@render }
            val k = kind(entity, st, overrides) ?: "states"
            val accent = accentOf(if (own()) card else null, entity, st)
            val available = st.state !in MISSING
            val dom = entity.substringBefore('.')
            val bigToggle = k == "control" && (M3.str(card, "control_card") ?: "auto") == "auto" && dom in setOf("switch", "input_boolean")
            val ctrlCfg = if (k == "control" && !bigToggle && M3.str(card, "control_card") != "none") (if (own()) card.optJSONObject("control_card") else null) ?: defaultControl(entity) else null
            // control_options (m3-cards 2.18): Optionen je Bereich für die eingebettete Steuerkarte (withControlOptions)
            card.optJSONObject("control_options")?.optJSONObject(dom)?.let { o -> if (ctrlCfg != null) { val ty = ctrlCfg.opt("type"); val en = ctrlCfg.opt("entity")
                val ks = o.keys(); while (ks.hasNext()) { val k2 = ks.next(); ctrlCfg.put(k2, o.get(k2)) }; ctrlCfg.put("type", ty); ctrlCfg.put("entity", en) } }
            var embedded: View? = null
            if (ctrlCfg != null) { try { embedded = Cards.create(ctrlCfg, p) } catch (e: Exception) { } }

            // Kopf
            val (en, dn, an) = Registry.nameParts(entity)
            val friendly = Ha.friendly(st, entity)
            var title = friendly
            if (dn != null && friendly.lowercase().startsWith(dn.lowercase() + " ")) title = friendly.substring(dn.length).trim().ifEmpty { friendly }
            if (own()) M3.str(card, "name")?.let { title = it }
            val shownDev = dn?.takeIf { it.lowercase() != title.lowercase() }
            val crumb = listOfNotNull(shownDev, an).joinToString(" · ")
            f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (embedded == null) {
                    val well = M3.tint(accent, 20f)
                    addView(FrameLayout(ctx).apply { background = M3.rounded(well, 16f, ctx); addView(IconView(ctx, 24, false).apply { gravity = Gravity.CENTER; set(iconOf(if (own()) card else null, entity, st), M3.ink(accent, well), false) }, FrameLayout.LayoutParams(-1, -1)) },
                        LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginEnd = ctx.dpi(12) })
                }
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    if (crumb.isNotEmpty()) addView(M3.text(ctx, if (embedded != null) 13f else 10f, 500).apply { text = if (embedded != null) crumb else crumb.uppercase(I18n.locale); alpha = if (embedded != null) 0.6f else 0.45f; letterSpacing = if (embedded != null) 0f else 0.08f })
                    if (embedded == null) addView(M3.text(ctx, 18f, 700, C.TEXT, 2).apply { text = title }) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 5f), 13f, ctx)
                    addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:cog-outline", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                    setOnClickListener { val e = entity; if (inSheet) M3DetailSheet.close { MoreInfo.showStandard(p, e) } else MoreInfo.showStandard(p, e) } }, LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { marginStart = ctx.dpi(12) })
                if (inSheet) addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 5f), 17f, ctx); contentDescription = t("detail_close")
                    addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:close", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                    setOnClickListener { M3DetailSheet.close() } }, LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { marginStart = ctx.dpi(8) })
            })

            // Wertzeile
            fun valueRow() {
                val num = available && st.state.trim().isNotEmpty() && st.state.toDoubleOrNull()?.isFinite() == true
                val dec = if (num) decimals(entity, st) else 0
                val unit = if (num) st.attrs.optString("unit_of_measurement").ifEmpty { null } else null
                val txt = if (num) fmt(st.state.toDouble(), dec) else stateText(entity, st).ifEmpty { "—" }
                val size = if (!num) 28f else if (txt.length > 6) 40f else 52f
                val two = setOf(st.state).let { s -> listOf(setOf("on", "off"), setOf("open", "closed"), setOf("locked", "unlocked"), setOf("home", "not_home")).any { it.containsAll(s) } }
                val quiet = !num && two && st.state !in ACTIVE
                val color = if (quiet) C.TEXT else M3.ink(accent, M3.surface)
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    addView(M3.text(ctx, size, 700, color, if (num) 1 else 2).apply { includeFontPadding = false
                        letterSpacing = if (size >= 52f) -0.046f else if (size >= 40f) -0.04f else -0.02f
                        text = if (unit != null) withUnit(txt, " $unit", 20f) else txt }, LinearLayout.LayoutParams(-2, -2).apply { weight = 0f })
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dpi(4), 0, 0)
                        // Trend
                        val s = series
                        val live = st.state.toDoubleOrNull()
                        if (k == "numeric" && s != null && seriesKey == entity && live != null && live.isFinite() && available) {
                            val t0 = System.currentTimeMillis() - RANGE_MS[seriesRange]!!
                            var first: Double? = null
                            for (i in s.t.indices) { if (s.v[i] == null) continue; if (s.t[i] <= t0) first = s.v[i] else { if (first == null) first = s.v[i]; break } }
                            if (first != null) {
                                val diff = live - first; val step = 10.0.pow(-dec) / 2
                                val dir = if (diff > step) 1 else if (diff < -step) -1 else 0
                                val good = if (M3.bool(card, "trend_inverted", false)) -dir else dir
                                val col = if (good > 0) M3.OK else if (good < 0) M3.HEAT else C.TEXT
                                val bg = M3.tint(col, 18f); val ink = M3.ink(col, bg)
                                addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(7), 0, ctx.dpi(9), 0)
                                    background = M3.rounded(bg, 10f, ctx); alpha = if (seriesRange != range()) 0.5f else 1f
                                    addView(IconView(ctx, 15, false).apply { set("mdi:arrow-right", ink, false); rotation = if (dir > 0) -45f else if (dir < 0) 45f else 0f }, LinearLayout.LayoutParams(ctx.dpi(15), ctx.dpi(15)).apply { marginEnd = ctx.dpi(4) })
                                    addView(M3.text(ctx, 13f, 700, ink).apply { text = (if (dir > 0) "+" else if (dir < 0) "−" else "±") + fmt(abs(diff), dec) }) },
                                    LinearLayout.LayoutParams(-2, ctx.dpi(26)).apply { bottomMargin = ctx.dpi(6) })
                            }
                        }
                        addView(M3.text(ctx, 12f, 400).apply { text = since(st.lc); alpha = 0.6f }, LinearLayout.LayoutParams(-2, -2))
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
                })
            }

            fun chart(): View {
                val s = series?.takeIf { seriesKey == entity }
                val h = ctx.dpi(170)
                if (s == null) return View(ctx).apply { background = M3.rounded(btnBg, 16f, ctx); alpha = 0.5f; minimumHeight = h }.also { it.layoutParams = LinearLayout.LayoutParams(-1, h) }
                if (s.min == null) return M3.text(ctx, 13f, 400, C.TEXT, 3).apply { text = t("detail_no_history"); alpha = 0.6f }
                val ch = DetailChart(ctx, s, seriesRange, st.state.toDoubleOrNull()?.takeIf { available }, M3.fill(accent),
                    M3.fill(if (accent == M3.SOLAR) M3.COOL else M3.SOLAR), M3.bool(card, "y_axis", true), available,
                    { v, d -> fmt(v, d) }, decimals(entity, st), st.attrs.optString("unit_of_measurement"), { tm -> if (seriesRange == "1h" || seriesRange == "24h") clock(tm) else java.text.SimpleDateFormat(if (de) "EEE d.M. HH:mm" else "EEE M/d h:mm a", I18n.locale).format(java.util.Date(tm)) })
                ch.alpha = (if (seriesRange != range()) 0.4f else 1f) * (if (available) 1f else 0.45f)
                return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(ch, LinearLayout.LayoutParams(-1, h))
                    addView(axis(labels(System.currentTimeMillis() - RANGE_MS[seriesRange]!!, seriesRange)), LinearLayout.LayoutParams(-1, ctx.dpi(14)).apply { topMargin = ctx.dpi(2) }) }
            }

            fun stats(): View? {
                val s = series?.takeIf { seriesKey == entity && it.min != null } ?: return null
                val now = System.currentTimeMillis(); val t0 = now - RANGE_MS[seriesRange]!!
                val live = st.state.toDoubleOrNull()?.takeIf { available && it.isFinite() }
                val ss = M3MultiGraphCard.appendLive(s, now, live)
                val means = M3MultiGraphCard.stepMeans(ss, t0, now, 240).filterNotNull()
                if (means.isEmpty()) return null
                var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE; var first: Double? = null; var last: Double? = null
                for (i in ss.t.indices) { val v = ss.v[i] ?: continue; val end = if (i + 1 < ss.t.size) ss.t[i + 1] else now
                    if (end <= t0) { first = v; continue }; if (first == null) first = v; lo = min(lo, v); hi = max(hi, v); last = v }
                ss.min?.let { lo = min(lo, it) }; ss.max?.let { hi = max(hi, it) }
                val fv = first; val lv = last
                val dec = decimals(entity, st); val unit = st.attrs.optString("unit_of_measurement").ifEmpty { null }
                val meter = st.attrs.optString("state_class").let { it == "total" || it == "total_increasing" }
                val kinds = card.optJSONArray("stats")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.ifEmpty { null } ?: if (meter) listOf("min", "mean", "max", "sum") else listOf("min", "mean", "max")
                val dense = kinds.size > 3
                val views = kinds.mapNotNull { kd ->
                    val v = when (kd) { "min" -> lo; "max" -> hi; "mean" -> means.average(); "sum" -> if (fv != null && lv != null) max(0.0, lv - fv) else null; else -> null } ?: return@mapNotNull null
                    val col = when (kd) { "min" -> M3.ink(if (accent == M3.SOLAR) M3.COOL else M3.SOLAR, M3.surface); "max" -> M3.ink(accent, M3.surface); else -> C.TEXT }
                    val lbl = t(when (kd) { "min" -> "detail_minimum"; "max" -> "detail_maximum"; "sum" -> "detail_sum"; else -> "detail_mean" })
                    tile(withUnit(fmt(v, if (kd == "mean") min(dec + 1, 2) else dec), if (dense) null else unit, 10f), lbl, col, dense) }
                if (views.isEmpty()) return null
                return tilesRow(views).apply { alpha = if (seriesRange != range()) 0.4f else 1f }
            }

            fun statesPart(bar: Boolean): View? {
                val tl = timeline?.takeIf { timelineKey == entity }
                if (tl == null) return if (bar) View(ctx).apply { background = M3.rounded(btnBg, 10f, ctx); minimumHeight = ctx.dpi(32) } else null
                if (tl.isEmpty()) return if (bar) M3.text(ctx, 13f, 400, C.TEXT, 3).apply { text = t("detail_no_history"); alpha = 0.6f } else null
                val now = System.currentTimeMillis(); val t0 = now - RANGE_MS[timelineRange]!!; val stale = timelineRange != range()
                val segs = tl.toMutableList(); segs[segs.size - 1] = segs.last().let { Seg(it.state, it.from, max(it.to, now)) }
                val label = { s: String -> stateText(entity, EntityState(s, st.attrs, st.lc)) }
                if (st.attrs.optString("device_class") == "timestamp") {
                    if (!bar) return null
                    val fill = M3.fill(accent)
                    return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(bar(segs.map { if (it.state in MISSING) it else Seg("set", it.from, it.to) }, t0, now, mapOf("set" to fill), stale), LinearLayout.LayoutParams(-1, ctx.dpi(32)))
                        addView(axis(labels(t0, timelineRange)), LinearLayout.LayoutParams(-1, ctx.dpi(14)).apply { topMargin = ctx.dpi(2) })
                        events(segs, t0, { s -> if (s in MISSING) label(s) else (try { clock(java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()) } catch (e: Exception) { s }) }, { fill }, false)?.let { addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(12) }) } }
                }
                val shares = LinkedHashMap<String, Long>()
                for (sg in segs) { if (sg.state in MISSING) continue; val a = max(t0, sg.from); val b = min(now, sg.to); if (b > a) shares[sg.state] = (shares[sg.state] ?: 0L) + (b - a) }
                val ordered = shares.entries.sortedByDescending { it.value }
                val seen = (ordered.map { it.key } + st.state).filter { it !in MISSING }.toSet()
                val two = seen.size <= 2 && listOf(setOf("on", "off"), setOf("open", "closed"), setOf("locked", "unlocked"), setOf("home", "not_home")).any { it.containsAll(seen) }
                val colors = stateColors(ordered.map { it.key }, M3.fill(accent), two)
                if (bar) return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(bar(segs, t0, now, colors, stale), LinearLayout.LayoutParams(-1, ctx.dpi(32)))
                    addView(axis(labels(t0, timelineRange)), LinearLayout.LayoutParams(-1, ctx.dpi(14)).apply { topMargin = ctx.dpi(2) })
                    events(segs, t0, label, { s -> colors[s] ?: M3.tint(C.TEXT, 40f) }, true)?.let { it.alpha = if (stale) 0.4f else 1f; addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(12) }) } }
                val view: View = if (two) {
                    var changes = 0; var prev: String? = null
                    for (sg in segs) { if (sg.state in MISSING) continue; if (prev != null && sg.state != prev && sg.from >= t0 && sg.from <= now) changes++; prev = sg.state }
                    val pair = ordered.sortedByDescending { if (it.key in ACTIVE) 1 else 0 }
                    tilesRow(pair.map { e -> tile(span(e.value), label(e.key), M3.ink(colors[e.key] ?: M3.OFF, M3.surface), twoLine = true) } + tile(changes.toString(), t("detail_changes"), C.TEXT, twoLine = true))
                } else {
                    val total = ordered.sumOf { it.value }.toDouble()
                    LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        for (e in ordered.take(6)) addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colors[e.key] ?: M3.OFF) } }, LinearLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10)).apply { marginEnd = ctx.dpi(10) })
                            addView(M3.text(ctx, 13f, 500).apply { text = label(e.key) }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(M3.text(ctx, 12f, 400).apply { text = span(e.value); alpha = 0.6f }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(12) })
                            val r = if (total > 0) e.value / total else 0.0
                            addView(M3.text(ctx, 12f, 600).apply { text = if (r > 0 && r < 0.005) "< 1 %" else "${(r * 100).roundToInt()} %" })
                            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(btnBg, 12f, ctx) }, LinearLayout.LayoutParams(-1, ctx.dpi(34)).apply { bottomMargin = ctx.dpi(6) }) }
                }
                view.alpha = if (stale) 0.4f else 1f
                return view
            }

            fun info(): View? {
                if (dom != "weather") return null
                val a = st.attrs
                val rows = listOf(Triple("detail_temperature", "temperature", a.optString("temperature_unit")), Triple("detail_humidity", "humidity", "%"),
                    Triple("detail_wind", "wind_speed", a.optString("wind_speed_unit")), Triple("detail_pressure", "pressure", a.optString("pressure_unit")))
                    .filter { a.opt(it.second) is Number }
                if (rows.isEmpty()) return null
                return LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    rows.chunked(2).forEachIndexed { ri, ch -> addView(tilesRow(ch.map { (k2, key, unit) -> val v = a.optDouble(key)
                        tile(withUnit(fmt(v, if (v == Math.floor(v)) 0 else 1), unit.ifEmpty { null }, 10f), t(k2), C.TEXT) }), LinearLayout.LayoutParams(-1, -2).apply { if (ri > 0) topMargin = ctx.dpi(8) }) } }
            }

            fun bigToggleView() {
                val shown = pendingToggle ?: (st.state == "on")
                val fill = M3.fill(accent)
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    addView(object : FrameLayout(ctx) {}.apply {
                        background = M3.rounded(if (shown) M3.tint(accent, 30f) else btnBg, 40f, ctx); setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
                        alpha = if (available) 1f else 0.4f
                        val thumbBg = if (shown) fill else M3.tint(C.TEXT, 22f, M3.surface)
                        addView(FrameLayout(ctx).apply { background = M3.rounded(thumbBg, 32f, ctx); alpha = if (pendingToggle != null) 0.7f else 1f
                            addView(IconView(ctx, 28, false).apply { gravity = Gravity.CENTER; set("mdi:power", if (shown) M3.on(fill) else C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1)) },
                            FrameLayout.LayoutParams(-1, ctx.dpi(104 - 12), if (shown) Gravity.TOP else Gravity.BOTTOM))
                        setOnClickListener { if (!available) return@setOnClickListener
                            val to = !(pendingToggle ?: (st.state == "on")); pendingToggle = to; render()
                            p.call("$dom.turn_${if (to) "on" else "off"}", JSONObject().put("entity_id", entity))
                            f.postDelayed({ if (pendingToggle == to) { pendingToggle = null; render() } }, 5000) }
                    }, LinearLayout.LayoutParams(ctx.dpi(128), ctx.dpi(208)))
                    addView(M3.text(ctx, 22f, 700).apply { text = if (available) stateText(entity, st) else "—"; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(14) })
                    addView(M3.text(ctx, 12f, 400).apply { text = if (available) since(st.lc) else t("detail_unavailable"); alpha = 0.6f; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) })
                })
            }

            // Kopfteil
            when {
                k == "control" && bigToggle -> bigToggleView()
                k == "control" && embedded != null -> f.add(embedded)
                else -> valueRow()
            }
            // Primär
            when (k) {
                "numeric" -> { segments(accent)?.let { f.add(it) }; f.add(chart()) }
                "info" -> info()?.let { f.add(it) }
                "control" -> {}
                else -> { segments(accent)?.let { f.add(it) }; statesPart(true)?.let { f.add(it) } }
            }
            // Extra
            val extra = ArrayList<View>()
            when (k) {
                "numeric" -> stats()?.let { extra += it }
                "info" -> {}
                "control" -> { segments(accent)?.let { extra += it }; statesPart(true)?.let { extra += it }; statesPart(false)?.let { extra += it } }
                else -> statesPart(false)?.let { extra += it }
            }
            relatedRows(st)?.let { extra += it }
            val hasExtra = extra.isNotEmpty()
            if (detailsMode != "hidden" && hasExtra) {
                if (detailsMode == "collapsed") {
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(btnBg, 20f, ctx); minimumHeight = ctx.dpi(40)
                        addView(M3.text(ctx, 14f, 500).apply { text = t(if (k == "control") "detail_more" else "detail_extra") })
                        addView(IconView(ctx, 18, false).apply { set("mdi:chevron-down", C.TEXT, false); rotation = if (detailsOpen) 180f else 0f }, LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginStart = ctx.dpi(6) })
                        setOnClickListener { detailsOpen = !detailsOpen; render() } })
                }
                if (detailsMode == "expanded" || detailsOpen) for (v in extra) f.add(v)
            }
        }

        // Abo der aktuellen Entität (Geschwister-Wechsel bindet neu)
        val bound = HashSet<String>()
        fun bindEntityImpl() {
            if (bound.add(entity)) { val id = entity
                p.bind(id) { f.post { if (id == entity) { render(); fetch() } } }
                if (p.state(id) == null) p.client?.watch(id) { f.post { if (id == entity) { render(); fetch() } } } }
        }
        bindEntity = { bindEntityImpl() }
        if (inSheet) M3DetailSheet.host = M3DetailSheet.Host({ entity }, { id -> switchTo(id); M3DetailSheet.toTop() })
        bindEntityImpl()
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return
            val r = range(); val age = if (r == "1h") 60_000L else 10 * 60_000L
            if (System.currentTimeMillis() % age < 60_000L) fetch(true)
            render(); f.postDelayed(this, 60_000L) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000L); fetch() }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick); watched.values.filter { it >= 0 }.forEach { p.client?.unsubscribe(it) }; watched.clear() } })
        render(); fetch()
        return f
    }

    private fun dist(a: Int, b: Int): Double = Math.sqrt(((Color.red(a) - Color.red(b)).toDouble().pow(2) + (Color.green(a) - Color.green(b)).toDouble().pow(2) + (Color.blue(a) - Color.blue(b)).toDouble().pow(2)))

    /** Kurve 170: Mittel je ~4 px, leicht geglättet, Verlauf, Gitter, Min/Max-Ringe, Punkt „jetzt“ mit Halo, Antippen = Wert + Zeit. */
    class DetailChart(ctx: Context, private val s: M3MultiGraphCard.Series, private val range: String, private val live: Double?, private val line: Int, private val minCol: Int,
                      private val yAxis: Boolean, private val available: Boolean, private val fmt: (Double, Int) -> String, private val dec: Int, private val unit: String,
                      private val timeText: (Long) -> String) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val halo = 10 * d
        private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.6f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = line }
        private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pGrid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = HaUi.alpha(C.TEXT, 0.08f); pathEffect = DashPathEffect(floatArrayOf(2 * d, 4 * d), 0f) }
        private val pTick = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9 * d; color = HaUi.alpha(C.TEXT, 0.35f); typeface = Theme.typeface(400) }
        private val pTickHalo = Paint(pTick).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; strokeJoin = Paint.Join.ROUND; color = M3.surface }
        private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
        private val pRingBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = M3.surface }
        private val pDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = line }
        private val pTip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = M3.tint(C.TEXT, 12f) }
        private val pTipT = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d; color = C.TEXT; typeface = Theme.typeface(700) }
        private val pTipS = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d; color = HaUi.alpha(C.TEXT, 0.7f); typeface = Theme.typeface(400) }
        private val pGuide = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = d; color = HaUi.alpha(C.TEXT, 0.25f) }
        private var hover: Int? = null

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> { parent?.requestDisallowInterceptTouchEvent(true); hover = ((e.x / max(1f, width - halo)) * buckets()).toInt().coerceIn(0, buckets() - 1); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { postDelayed({ hover = null; invalidate() }, 2500) }
            }
            return true
        }
        private fun buckets() = ((width - halo) / (4 * d)).roundToInt().coerceIn(24, 240)

        override fun onDraw(c: Canvas) {
            val w = width - halo; if (w <= 0) return
            val now = System.currentTimeMillis(); val sp = M3DetailCard.RANGE_MS[range]!!; val t0 = now - sp
            val ss = M3MultiGraphCard.appendLive(s, now, live)
            val n = buckets()
            val vals = M3MultiGraphCard.smooth(M3MultiGraphCard.stepMeans(ss, t0, now, n), 2)
            if (live != null && n > 0) vals[n - 1] = live
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE; var loI = -1; var hiI = -1
            for (i in 0 until n) { val v = vals[i] ?: continue; if (v < lo) { lo = v; loI = i }; if (v > hi) { hi = v; hiI = i } }
            if (loI < 0) return
            val spread = if (hi - lo > abs(hi) * 1e-9) hi - lo else abs(hi) * 0.1 + (if (hi == 0.0) 1.0 else 0.0)
            val yLo = lo - spread * 0.18; val yHi = hi + spread * 0.18
            val top = halo; val bottom = height - halo
            fun x(i: Int) = (i + 0.5f) / n * w
            fun y(v: Double) = (bottom - (v - yLo) / (yHi - yLo) * (bottom - top)).toFloat()
            val ticks = if (yAxis) M3MultiGraphCard.niceTicks(yLo, yHi, 3) else emptyList()
            val tickDec = ticks.maxOfOrNull { v -> val str = java.math.BigDecimal(v).setScale(6, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); str.substringAfter('.', "").length }?.coerceAtMost(3) ?: 0
            for (v in ticks) c.drawLine(0f, y(v), w, y(v), pGrid)
            // Läufe
            var i = 0
            pFill.shader = LinearGradient(0f, top, 0f, height.toFloat(), HaUi.alpha(line, 0.32f), HaUi.alpha(line, 0f), Shader.TileMode.CLAMP)
            while (i < n) {
                if (vals[i] == null) { i++; continue }
                var j = i; while (j + 1 < n && vals[j + 1] != null) j++
                val xs = FloatArray(j - i + 1) { x(i + it) }; val ys = FloatArray(j - i + 1) { y(vals[i + it]!!) }
                val area = Path(); M3MultiGraphCard.monotone(area, xs, ys); area.lineTo(xs.last(), height.toFloat()); area.lineTo(xs[0], height.toFloat()); area.close()
                c.drawPath(area, pFill)
                val pth = Path(); M3MultiGraphCard.monotone(pth, xs, ys); c.drawPath(pth, pLine)
                i = j + 1
            }
            for (v in ticks) { val s2 = fmt(v, tickDec); c.drawText(s2, 0f, y(v) - 3 * d, pTickHalo); c.drawText(s2, 0f, y(v) - 3 * d, pTick) }
            if (lo != hi) {
                pRing.color = minCol; c.drawCircle(x(loI), y(lo), 4 * d, pRingBg); c.drawCircle(x(loI), y(lo), 4 * d, pRing)
                pRing.color = line; c.drawCircle(x(hiI), y(hi), 4 * d, pRingBg); c.drawCircle(x(hiI), y(hi), 4 * d, pRing)
            }
            val hv = hover?.let { h -> var b = h; var k = 0; while (k < n) { if (h - k >= 0 && vals[h - k] != null) { b = h - k; break }; if (h + k < n && vals[h + k] != null) { b = h + k; break }; k++ }; if (vals[b] != null) b else null }
            val dotI = hv ?: if (available) (n - 1 downTo 0).firstOrNull { vals[it] != null } else null
            if (hv != null) c.drawLine(x(hv), 0f, x(hv), height.toFloat(), pGuide)
            if (dotI != null) { val cx = x(dotI); val cy = y(vals[dotI]!!)
                pDot.alpha = 51; c.drawCircle(cx, cy, halo, pDot); pDot.alpha = 255; c.drawCircle(cx, cy, 5.5f * d, pDot) }
            if (hv != null) {
                val v = vals[hv]!!; val tm = t0 + ((hv + 0.5) / n * sp).toLong()
                val a = fmt(v, dec) + (if (unit.isNotEmpty()) " $unit" else ""); val b = timeText(tm)
                val tw = max(pTipT.measureText(a), pTipS.measureText(b)) + 20 * d; val th = 40 * d
                val cx = x(hv).coerceIn(tw / 2, width - tw / 2); val cy = y(v)
                val ty = if (cy < th + 14 * d) cy + 12 * d else cy - th - 12 * d
                c.drawRoundRect(cx - tw / 2, ty, cx + tw / 2, ty + th, 10 * d, 10 * d, pTip)
                c.drawText(a, cx - pTipT.measureText(a) / 2, ty + 17 * d, pTipT); c.drawText(b, cx - pTipS.measureText(b) / 2, ty + 32 * d, pTipS)
            }
        }
    }
}
