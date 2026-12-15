package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * m3-weather-card (src/m3-weather-card.ts): optional clock, header (swatch 56/r20, temperature 34, condition,
 * chips 30 high), hourly strip (icons/temps, curve 130 high with gradient, rain bars max 28, hour labels; one
 * stride for all columns) and daily rows (44, r18, temperature bar coloured by an outdoor scale), collapsible
 * from 4 days. Forecasts via weather/subscribe_forecast (hourly always, daily when days > 0).
 */
object M3WeatherCard : CardType {
    override val types = setOf("custom:m3-weather-card")
    override val specs = mapOf("custom:m3-weather-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "card_background", "card_version", "chips", "condition_colors", "corners", "days", "decimals", "detail_mode", "detail_options", "entity", "glass_background", "gradient_color", "hours", "name", "precipitation_color", "radius", "secondary_text_color", "sensors", "show_chart", "show_clock", "show_current", "show_date", "show_days_toggle", "show_hour_labels", "show_hourly_icons", "show_hourly_temperatures", "show_sun", "show_temp_axis", "tap_action", "text_color", "time_format"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val ICONS = mapOf(
        "clear-night" to "mdi:weather-night", "cloudy" to "mdi:weather-cloudy", "exceptional" to "mdi:alert-circle-outline",
        "fog" to "mdi:weather-fog", "hail" to "mdi:weather-hail", "lightning" to "mdi:weather-lightning",
        "lightning-rainy" to "mdi:weather-lightning-rainy", "partlycloudy" to "mdi:weather-partly-cloudy",
        "pouring" to "mdi:weather-pouring", "rainy" to "mdi:weather-rainy", "snowy" to "mdi:weather-snowy",
        "snowy-rainy" to "mdi:weather-snowy-rainy", "sunny" to "mdi:weather-sunny", "windy" to "mdi:weather-windy",
        "windy-variant" to "mdi:weather-windy-variant")
    private val NIGHT = mapOf("sunny" to "mdi:weather-night", "partlycloudy" to "mdi:weather-night-partly-cloudy")
    private const val NIGHT_COLOR = 0xFF7D8FB8.toInt()
    private val COND_COLORS = mapOf(
        "sunny" to M3.SOLAR, "partlycloudy" to M3.LIGHT, "cloudy" to 0xFFA9C1D9.toInt(), "fog" to M3.FAN, "windy" to M3.FAN,
        "windy-variant" to M3.FAN, "rainy" to M3.COOL, "pouring" to M3.COOL, "lightning" to M3.GRID, "lightning-rainy" to M3.GRID,
        "snowy" to 0xFFE4ECF2.toInt(), "snowy-rainy" to 0xFFCFDDE8.toInt(), "hail" to 0xFFDFE7EE.toInt(),
        "exceptional" to M3.HEAT, "clear-night" to NIGHT_COLOR)
    /** Outdoor scale in °C: cold, cool, comfortable, warm, hot. */
    private val SCALE = listOf(0.0 to M3.COOL, 10.0 to 0xFF7FC4D6.toInt(), 17.0 to M3.DRY_AUTO, 24.0 to M3.LIGHT, 30.0 to M3.HEAT)
    private val CHIPS = mapOf(
        "apparent_temperature" to Triple("mdi:thermometer", "apparent_temperature", "temperature_unit"),
        "wind_speed" to Triple("mdi:weather-windy", "wind_speed", "wind_speed_unit"),
        "humidity" to Triple("mdi:water-percent", "humidity", "%"),
        "pressure" to Triple("mdi:gauge", "pressure", "pressure_unit"),
        "uv_index" to Triple("mdi:sun-wireless-outline", "uv_index", ""),
        "visibility" to Triple("mdi:eye-outline", "visibility", "visibility_unit"))
    private val STRIDES = listOf(1, 2, 3, 4, 6, 8, 12, 24)

    fun icon(cond: String?, day: Boolean): String {
        if (cond == null) return "mdi:weather-cloudy"
        if (!day) NIGHT[cond]?.let { return it }
        return ICONS[cond] ?: "mdi:weather-cloudy"
    }
    private fun condColor(cond: String?, day: Boolean): Int? = if (cond == null) null else if (!day && NIGHT.containsKey(cond)) NIGHT_COLOR else COND_COLORS[cond]

    private fun scaleColor(c: Double): Int {
        if (c <= SCALE[0].first) return SCALE[0].second
        for (i in 1 until SCALE.size) if (c <= SCALE[i].first) {
            val (t0, c0) = SCALE[i - 1]; val (t1, c1) = SCALE[i]
            return M3.mix(c0, c1, ((c - t0) / (t1 - t0)).toFloat())
        }
        return SCALE.last().second
    }

    private val loc get() = Locale.forLanguageTag(I18n.lang.ifEmpty { "de" })
    private fun num(v: Double, dec: Int = 0): String =
        java.text.NumberFormat.getNumberInstance(loc).apply { minimumFractionDigits = dec; maximumFractionDigits = dec }.format(v)
    private fun parse(s: String?): Date? = s?.let { WeatherMoreInfo.parseIso(it) }

    private class Item(val ms: Long, val cond: String?, val temp: Double?, val low: Double?, val precip: Double, val pop: Double?, val day: Boolean?)
    private fun items(a: JSONArray?): List<Item> = M3.objs(a).mapNotNull { o ->
        val t = parse(o.optString("datetime"))?.time ?: return@mapNotNull null
        fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k).takeIf { !it.isNaN() } else null
        Item(t, o.optString("condition").ifEmpty { null }, d("temperature"), d("templow"), d("precipitation") ?: 0.0,
            d("precipitation_probability"), if (o.has("is_daytime")) o.optBoolean("is_daytime") else null)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val id = M3.str(card, "entity") ?: return null
        val ctx = p.act
        val f = M3Frame(p, card).apply { gravity = Gravity.CENTER_VERTICAL }
        val accent = M3.color(card.opt("accent_color")) ?: M3.SOLAR
        val precipColor = M3.color(card.opt("precipitation_color")) ?: 0xFF6BA7DC.toInt()
        val gradColor = M3.color(card.opt("gradient_color")) ?: accent
        val condColors = M3.bool(card, "condition_colors", false)
        val hours = max(0, card.optInt("hours", 12))
        val days = card.optInt("days", 0)
        val chipKeys = card.optJSONArray("chips")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("apparent_temperature", "wind_speed", "humidity")
        val showCurrent = M3.bool(card, "show_current", true)
        val decimals = card.optInt("decimals", 0).coerceIn(0, 2)
        val twelve = M3.use12h(card, ctx)
        val sensors = card.optJSONObject("sensors")
        val surf = M3.surface
        val toggleBg = M3.tint(accent, 14f); val toggleInk = M3.ink(accent, toggleBg)
        val accentFg = M3.ink(accent, surf)
        val d = ctx.resources.displayMetrics.density

        fun sensor(k: String): Pair<Double, String>? {
            val sid = sensors?.optString(k)?.ifEmpty { null } ?: return null
            val st = p.state(sid) ?: return null
            val v = st.state.toDoubleOrNull() ?: return null
            return v to M3.unit(st)
        }
        fun sun() = p.state("sun.sun")
        fun sunWindow(): Pair<Int, Int>? {
            val a = sun()?.attrs ?: return null
            fun m(k: String) = parse(a.optString(k))?.let { Calendar.getInstance().apply { time = it }.let { c -> c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) } }
            val r = m("next_rising"); val s = m("next_setting")
            return if (r != null && s != null && r < s) r to s else null
        }
        fun isDay(it: Item, w: Pair<Int, Int>?): Boolean {
            it.day?.let { b -> return b }
            val c = Calendar.getInstance().apply { timeInMillis = it.ms }
            val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
            return if (w != null) m >= w.first && m < w.second else c.get(Calendar.HOUR_OF_DAY) in 6..19
        }

        // --- clock
        val clockTime = M3.text(ctx, 44f, 600).apply { includeFontPadding = false; letterSpacing = -0.02f; fontFeatureSettings = "tnum" }
        val clockDate = M3.text(ctx, 14f, 400)
        val clock = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(clockTime); addView(clockDate, M3.lp().apply { topMargin = ctx.dpi(4) }) }
        val showClock = M3.bool(card, "show_clock", false)
        if (showClock) f.add(clock)
        fun tickClock() {
            val now = Date()
            val tf = SimpleDateFormat(if (twelve) "h:mm" else "HH:mm", loc).format(now)
            clockTime.text = if (twelve) android.text.SpannableString("$tf ${if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 12) "AM" else "PM"}").apply {
                setSpan(android.text.style.RelativeSizeSpan(0.32f), tf.length, length, 0) } else tf
            clockDate.text = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, "EEEEdMMMM"), loc).format(now)
            clockDate.visibility = if (M3.bool(card, "show_date", true)) View.VISIBLE else View.GONE
        }
        val clockTick = object : Runnable { override fun run() { tickClock(); clock.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50) } }
        if (showClock) {
            clock.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { clock.removeCallbacks(clockTick); clockTick.run() }
                override fun onViewDetachedFromWindow(v: View) { clock.removeCallbacks(clockTick) }
            })
        }

        // --- header
        val swatchBg = GradientDrawable().apply { cornerRadius = ctx.dpf(20f) }
        val swIcon = IconView(ctx, 30, false).apply { gravity = Gravity.CENTER }
        val swatch = FrameLayout(ctx).apply { background = swatchBg; addView(swIcon, FrameLayout.LayoutParams(-1, -1)) }
        val temp = M3.text(ctx, 34f, 700).apply { includeFontPadding = false }
        val cond = M3.text(ctx, 13f, 400).apply { alpha = 0.75f }
        val staleTv = M3.text(ctx, 11f, 400).apply { alpha = 0.55f; visibility = View.GONE }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(temp); addView(cond, M3.lp().apply { topMargin = ctx.dpi(2) }); addView(staleTv, M3.lp().apply { topMargin = ctx.dpi(2) }) }
        val chipsCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val row1 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            if (showCurrent) {
                addView(swatch, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
            } else addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f))
            addView(chipsCol, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
        }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(row1, M3.lp()) }
        // narrow cards (#46): below 340 dp the condition goes under icon and temperature, below 260 the chips too (as a row)
        var headerMode = 0
        fun layoutHeader(wDp: Float) {
            val mode = if (wDp < 260f) 2 else if (wDp < 340f) 1 else 0
            if (mode == headerMode || !showCurrent) return
            headerMode = mode
            (cond.parent as? ViewGroup)?.removeView(cond); (chipsCol.parent as? ViewGroup)?.removeView(chipsCol)
            cond.maxLines = if (mode == 0) 1 else 2; cond.isSingleLine = mode == 0
            if (mode == 0) texts.addView(cond, 1, M3.lp().apply { topMargin = ctx.dpi(2) })
            else header.addView(cond, M3.lp().apply { topMargin = ctx.dpi(8) })
            chipsCol.orientation = if (mode == 2) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            for (i in 0 until chipsCol.childCount) (chipsCol.getChildAt(i).layoutParams as LinearLayout.LayoutParams).apply {
                topMargin = if (mode != 2 && i > 0) ctx.dpi(4) else 0; marginStart = if (mode == 2 && i > 0) ctx.dpi(4) else 0 }
            if (mode == 2) header.addView(chipsCol, M3.lp(-2, -2).apply { topMargin = ctx.dpi(8) })
            else row1.addView(chipsCol, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
        }
        if (showCurrent || chipKeys.isNotEmpty()) f.add(header)
        attachActions(header, p, card, id, "more-info")
        val chipBg = M3.mix(surf, C.TEXT, 0.06f)

        // --- hourly
        var hourly: List<Item>? = null
        var daily: List<Item>? = null
        val hint = M3.text(ctx, 12f, 400, lines = 3).apply { alpha = 0.6f; text = M3.t(ctx, "weather_no_hourly_forecast"); visibility = View.GONE }
        val strip = Strip(ctx)
        if (hours > 0) { f.add(hint); f.add(strip) }

        // --- daily
        val dailyList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var expanded = false
        val toggleTxt = M3.text(ctx, 13f, 400, toggleInk)
        val chevron = IconView(ctx, 18, false).apply { set("mdi:chevron-down", toggleInk, false) }
        val toggleBgD = GradientDrawable().apply { setColor(toggleBg); cornerRadius = ctx.dpf(M3.R_ROW) }
        val toggle = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = toggleBgD
            addView(toggleTxt); addView(chevron, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
        }
        val dailyWrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(dailyList, M3.lp()); addView(toggle, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { topMargin = ctx.dpi(6) }) }
        if (days > 0) f.add(dailyWrap)

        var lastKnown: EntityState? = null
        var lastKnownAt = 0L

        fun bindHeader() {
            val st0 = p.state(id)
            val unavailable = st0 == null || st0.state == "unavailable"
            if (!unavailable) { lastKnown = st0; lastKnownAt = System.currentTimeMillis() }
            val stale = unavailable && lastKnown != null
            val st = if (stale) lastKnown else st0
            val a = st?.attrs ?: JSONObject()
            val dayNow = sun()?.state?.let { it == "above_horizon" } ?: (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 6..19)
            val headerColor = (if (condColors) condColor(st?.state, dayNow) else null) ?: accent
            val well = M3.tint(headerColor, 18f)
            swatchBg.setColor(well)
            swIcon.set(icon(st?.state, dayNow), M3.ink(headerColor, well), false)
            val t = sensor("temperature")?.first ?: a.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() }
            temp.text = if (t != null) "${num(t, decimals)}°" else "–"
            cond.text = if (unavailable && !stale) M3.t(ctx, "unavailable") else Ha.stateText(id, st)
            staleTv.visibility = if (stale) View.VISIBLE else View.GONE
            if (stale) {
                val mins = ((System.currentTimeMillis() - lastKnownAt) / 60000).toInt()
                staleTv.text = "${M3.t(ctx, "weather_last_known")} · ${android.text.format.DateUtils.getRelativeTimeSpanString(lastKnownAt, System.currentTimeMillis(), 60000)}".takeIf { mins >= 0 } ?: ""
            }
            chipsCol.removeAllViews()
            val tempUnit = a.optString("temperature_unit").ifEmpty { "°C" }
            for (k in chipKeys) {
                val meta = CHIPS[k] ?: continue
                val own = sensor(k)
                val raw: Any = own?.first ?: a.opt(meta.second)?.takeIf { it != JSONObject.NULL } ?: continue
                val unit = when {
                    own != null -> if (k == "uv_index") "" else own.second
                    k == "apparent_temperature" -> tempUnit
                    meta.third.endsWith("_unit") -> a.optString(meta.third)
                    else -> meta.third
                }
                val v = (raw as? Number)?.toDouble()?.let { num(it) } ?: raw.toString()
                chipsCol.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(chipBg, M3.R_CHIP, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                    addView(IconView(ctx, 14, false).apply { set(meta.first, C.TEXT, false); alpha = 0.75f })
                    addView(M3.text(ctx, 11f, 600).apply { text = if (unit.isNotEmpty()) "$v $unit" else v }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) })
                }, LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { if (chipsCol.childCount > 0) { if (headerMode == 2) marginStart = ctx.dpi(4) else topMargin = ctx.dpi(4) } })
            }
            chipsCol.visibility = if (chipsCol.childCount > 0) View.VISIBLE else View.GONE
        }

        fun bindHourly() {
            val h = hourly
            hint.visibility = if (h != null && h.isEmpty()) View.VISIBLE else View.GONE
            strip.visibility = if (h != null && h.isNotEmpty()) View.VISIBLE else View.GONE
            if (h == null || h.isEmpty()) return
            val w = sunWindow()
            val sunA = sun()?.attrs
            strip.bind(h.take(hours), card, accent, precipColor, gradColor, twelve,
                { it2 -> isDay(it2, w) }, { c, day -> if (condColors) condColor(c, day)?.let { M3.ink(it, surf) } else null },
                listOfNotNull(parse(sunA?.optString("next_rising"))?.time, parse(sunA?.optString("next_setting"))?.time).takeIf { M3.bool(card, "show_sun", true) } ?: emptyList())
        }

        fun bindDaily() {
            dailyList.removeAllViews()
            val all = daily ?: run { dailyWrap.visibility = View.GONE; return }
            if (all.isEmpty()) { dailyWrap.visibility = View.GONE; return }
            dailyWrap.visibility = View.VISIBLE
            val showToggle = M3.bool(card, "show_days_toggle", true)
            val total = min(days, all.size)
            val collapsed = if (showToggle) min(3, total) else total
            val visible = if (expanded) total else collapsed
            val its = all.take(visible)
            val weekMin = its.minOf { it.low ?: it.temp ?: 0.0 }
            val weekMax = its.maxOf { it.temp ?: 0.0 }
            val range = max(1.0, weekMax - weekMin)
            val rowBg = M3.mix(surf, C.TEXT, 0.05f)
            val trackBg = M3.mix(surf, C.TEXT, 0.10f)
            val unit = p.state(id)?.attrs?.optString("temperature_unit")?.ifEmpty { null } ?: "°C"
            fun toC(v: Double) = if (unit.contains("F")) (v - 32) * 5 / 9 else v
            for ((i, it) in its.withIndex()) {
                val high = it.temp ?: weekMax; val low = it.low ?: weekMin
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(rowBg, M3.R_ROW, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                }
                val dayName = if (i == 0) M3.t(ctx, "weather_today") else SimpleDateFormat("EEE", loc).format(Date(it.ms)).trimEnd('.')
                row.addView(M3.text(ctx, 13f, 600).apply { text = dayName }, LinearLayout.LayoutParams(ctx.dpi(34), -2))
                val ic = (if (condColors) condColor(it.cond, true) else null) ?: accent
                row.addView(IconView(ctx, 20, false).apply { set(icon(it.cond, true), M3.ink(ic, surf), false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                row.addView(M3.text(ctx, 11f, 400, accentFg).apply { alpha = 0.8f; text = it.pop?.takeIf { p2 -> p2 > 0 }?.let { p2 -> "${p2.roundToInt()} %" } ?: "" },
                    LinearLayout.LayoutParams(ctx.dpi(34), -2).apply { marginStart = ctx.dpi(10) })
                row.addView(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; gravity = Gravity.END; text = "${num(low)}°" }, LinearLayout.LayoutParams(ctx.dpi(26), -2).apply { marginStart = ctx.dpi(10) })
                val s = ((low - weekMin) / range).toFloat(); val e = ((high - weekMin) / range).toFloat()
                row.addView(DayBar(ctx, trackBg, s, max(0.04f, e - s), toC(min(low, high)), toC(max(low, high))), LinearLayout.LayoutParams(0, ctx.dpi(4), 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                row.addView(M3.text(ctx, 12f, 700).apply { text = "${num(high)}°" }, LinearLayout.LayoutParams(ctx.dpi(26), -2))
                dailyList.addView(row, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { if (i > 0) topMargin = ctx.dpi(6) })
            }
            val canExpand = showToggle && total > collapsed
            toggle.visibility = if (canExpand) View.VISIBLE else View.GONE
            toggleTxt.text = if (expanded) M3.t(ctx, "weather_days_collapse") else M3.t(ctx, "weather_days_expand").replace("{n}", (total - collapsed).toString())
            chevron.rotation = if (expanded) 180f else 0f
            toggleBgD.cornerRadius = ctx.dpf(if (expanded) 14f else M3.R_ROW)
        }
        toggle.setOnClickListener { expanded = !expanded; bindDaily() }

        p.bind(id) { bindHeader(); bindHourly() }
        p.bind("sun.sun") { bindHeader(); bindHourly() }
        sensors?.keys()?.forEach { k -> sensors.optString(k).ifEmpty { null }?.let { sid -> p.bind(sid) { bindHeader() } } }
        if (hours > 0) p.subscription { c ->
            c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", "hourly").put("entity_id", id)) { ev ->
                hourly = items(ev.optJSONArray("forecast")); bindHourly()
            }
        }
        if (days > 0) p.subscription { c ->
            c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", "daily").put("entity_id", id)) { ev ->
                daily = items(ev.optJSONArray("forecast")); bindDaily()
            }
        }
        // clock scales with the card: clamp(44, 19 % width, 128) / clamp(14, 4.4 %, 24)
        f.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l == or_ - ol) return@addOnLayoutChangeListener
            val wDp = (r - l - f.paddingLeft - f.paddingRight) / d
            f.post {
                layoutHeader(wDp)
                clockTime.textSize = (wDp * 0.19f).coerceIn(44f, 128f)
                clockDate.textSize = (wDp * 0.044f).coerceIn(14f, 24f)
            }
        }
        bindHeader(); bindDaily()
        return f
    }

    /** Day bar: track with a fill from low to high, gradient over the outdoor scale. */
    @SuppressLint("ViewConstructor")
    private class DayBar(ctx: Context, val track: Int, val start: Float, val width: Float, val lo: Double, val hi: Double) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val h = height.toFloat(); val rad = h / 2
            paint.shader = null; paint.color = track
            r.set(0f, 0f, getWidth().toFloat(), h); c.drawRoundRect(r, rad, rad, paint)
            val x0 = start * getWidth(); val x1 = min(getWidth().toFloat(), x0 + width * getWidth())
            r.set(x0, 0f, x1, h)
            if (hi - lo > 0) {
                val stops = mutableListOf(0f to scaleColor(lo))
                for ((t, _) in SCALE) if (t > lo && t < hi) stops += ((t - lo) / (hi - lo)).toFloat() to scaleColor(t)
                stops += 1f to scaleColor(hi)
                paint.shader = LinearGradient(x0, 0f, x1, 0f, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
            } else paint.color = scaleColor(lo)
            c.drawRoundRect(r, rad, rad, paint)
        }
    }

    /** Hourly strip: icon/temperature row, curve, rain bars and hour labels share one column rhythm. */
    @SuppressLint("ViewConstructor")
    private class Strip(ctx: Context) : LinearLayout(ctx) {
        private val iconRow = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        private val chart = Chart(ctx)
        private val rainRow = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
        private val labelRow = FrameLayout(ctx).apply { clipChildren = false }
        private var args: (() -> Unit)? = null
        private var lastW = 0
        init {
            orientation = VERTICAL; clipChildren = false
            addView(iconRow, M3.lp()); addView(chart, LayoutParams(-1, ctx.dpi(130)).apply { topMargin = ctx.dpi(4) })
            addView(rainRow, M3.lp().apply { topMargin = ctx.dpi(4) }); addView(labelRow, M3.lp().apply { topMargin = ctx.dpi(4) })
        }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            if (w != lastW) { lastW = w; post { args?.invoke() } }
        }

        fun bind(req: List<Item>, card: JSONObject, accent: Int, precip: Int, grad: Int, twelve: Boolean,
                 isDay: (Item) -> Boolean, ink: (String?, Boolean) -> Int?, sunTimes: List<Long>) {
            args = { bind(req, card, accent, precip, grad, twelve, isDay, ink, sunTimes) }
            val ctx = context; val dens = ctx.resources.displayMetrics.density
            val w = if (width > 0) width / dens else 300f
            val showLabels = M3.bool(card, "show_hour_labels", true)
            val showIcons = M3.bool(card, "show_hourly_icons", true)
            val showTemps = M3.bool(card, "show_hourly_temperatures", true)
            val showChart = M3.bool(card, "show_chart", true)
            val minSlot = if (showLabels) 44f else 28f
            val n0 = req.size
            var stride = 1
            if (n0 > 1) {
                val maxEntries = max(1, floor(w / minSlot).toInt())
                if (maxEntries < n0) { val raw = ceil(n0.toDouble() / maxEntries).toInt(); stride = STRIDES.firstOrNull { it >= raw } ?: raw }
            }
            val its = if (stride > 1) req.take(((req.size - 1) / stride) * stride + 1) else req
            fun visible(i: Int) = i % stride == 0
            iconRow.removeAllViews(); rainRow.removeAllViews(); labelRow.removeAllViews()
            iconRow.visibility = if (showIcons || showTemps) VISIBLE else GONE
            for ((i, it) in its.withIndex()) {
                val slot = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                if (visible(i)) {
                    val day = isDay(it); val tint = ink(it.cond, day)
                    if (showIcons) slot.addView(IconView(ctx, 14, false).apply { set(icon(it.cond, day), tint ?: C.TEXT, false); alpha = if (tint != null) 0.9f else 0.6f })
                    if (showTemps) slot.addView(M3.text(ctx, 10f, 700).apply { gravity = Gravity.CENTER; text = it.temp?.let { t -> "${num(t)}°" } ?: "–" }, LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) })
                }
                iconRow.addView(slot, LayoutParams(0, -2, 1f))
            }
            chart.visibility = if (showChart) VISIBLE else GONE
            rainRow.visibility = chart.visibility
            if (showChart) {
                val temps = its.map { it.temp ?: 0.0 }
                chart.set(temps, accent, grad, if (its.size > 1) sunTimes.mapNotNull { t ->
                    val a = its.first().ms; val b = its.last().ms
                    if (t < a || t > b) null else ((t - a).toFloat() / max(1L, b - a))
                } else emptyList())
                val vals = its.map { it.precip }
                val mx = max(1.0, vals.maxOrNull() ?: 0.0)
                for (v in vals) {
                    val slot = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM }
                    if (v > 0) {
                        slot.addView(M3.text(ctx, 9f, 400).apply { alpha = 0.65f; text = num(v, 1) })
                        val hPx = max(2f, (v / mx * 28).toFloat())
                        slot.addView(View(ctx).apply {
                            background = GradientDrawable().apply { setColor(precip); val r6 = ctx.dpf(6f); cornerRadii = floatArrayOf(r6, r6, r6, r6, 0f, 0f, 0f, 0f) }
                        }, LayoutParams(ctx.dpi(18), (hPx * dens).roundToInt()).apply { topMargin = ctx.dpi(2) })
                    }
                    rainRow.addView(slot, LayoutParams(0, -2, 1f))
                }
            }
            labelRow.visibility = if (showLabels) VISIBLE else GONE
            val pat = android.text.format.DateFormat.getBestDateTimePattern(loc, if (twelve) "h a" else "HH")
            val slotW = (if (width > 0) width else (300 * dens).toInt()).toFloat() / max(1, its.size)
            for ((i, it) in its.withIndex()) {
                if (!visible(i)) continue
                val tv = M3.text(ctx, 10f, if (i == 0) 700 else 400).apply { alpha = if (i == 0) 1f else 0.55f; ellipsize = null }
                tv.text = if (i == 0) M3.t(ctx, "weather_now") else SimpleDateFormat(pat, loc).format(Date(it.ms))
                val cx = slotW * (i + 0.5f)
                tv.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ -> v.translationX = (cx - (r - l) / 2f).coerceIn(0f, max(0f, labelRow.width - (r - l).toFloat())) }
                labelRow.addView(tv, FrameLayout.LayoutParams(-2, -2))
            }
        }
    }

    /** Temperature curve (Catmull-Rom, stroke 2.5, dot every 3rd hour) with a fading fill and sun markers. */
    private class Chart(ctx: Context) : View(ctx) {
        private var temps: List<Double> = emptyList()
        private var accent = 0; private var grad = 0
        private var suns: List<Float> = emptyList()
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val marker = Paint(Paint.ANTI_ALIAS_FLAG)
        fun set(t: List<Double>, a: Int, g: Int, s: List<Float>) { temps = t; accent = a; grad = g; suns = s; invalidate() }
        override fun onDraw(c: Canvas) {
            if (temps.isEmpty()) return
            val d = resources.displayMetrics.density
            val w = width.toFloat(); val h = height.toFloat()
            val lo = temps.min(); val hi = temps.max(); val range = max(1.0, hi - lo)
            val n = temps.size
            val pts = temps.mapIndexed { i, t -> (if (n > 1) i.toFloat() / (n - 1) * w else w / 2) to (h - 8 * d - ((t - lo) / range).toFloat() * (h - 16 * d)) }
            marker.color = C.TEXT; marker.alpha = (255 * 0.4f).toInt(); marker.strokeWidth = d
            for (s in suns) c.drawLine(s * w, 0f, s * w, h, marker)
            val path = Path(); path.moveTo(pts[0].first, pts[0].second)
            for (i in 0 until n - 1) {
                val p0 = pts[max(0, i - 1)]; val p1 = pts[i]; val p2 = pts[i + 1]; val p3 = pts[min(n - 1, i + 2)]
                path.cubicTo(p1.first + (p2.first - p0.first) / 6, p1.second + (p2.second - p0.second) / 6,
                    p2.first - (p3.first - p1.first) / 6, p2.second - (p3.second - p1.second) / 6, p2.first, p2.second)
            }
            val fp = Path(path); fp.lineTo(pts.last().first, h); fp.lineTo(pts[0].first, h); fp.close()
            fill.shader = LinearGradient(0f, 0f, 0f, h, (grad and 0xFFFFFF) or (0x2E shl 24), grad and 0xFFFFFF, Shader.TileMode.CLAMP)
            c.drawPath(fp, fill)
            stroke.color = accent; stroke.strokeWidth = 2.5f * d
            c.drawPath(path, stroke)
            dot.color = accent; dot.alpha = (255 * 0.9f).toInt()
            for (i in pts.indices step 3) c.drawCircle(pts[i].first, pts[i].second, 2.5f * d, dot)
        }
    }
}
