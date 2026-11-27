package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Uhr und Wetter (custom:clock-weather-card, pkissling/clock-weather-card v3.1.0), Nachbau nach src/ (utils/config.ts,
 * components/…, styles.ts). Kopf: Wettersymbol (Meteocons, Kasten = Symbolgröße·96/98, standardmäßig
 * min(35 % · 98/96 der Kopfbreite, max(Zeilenhöhe, 9rem))) neben Zeilen aus Segmenten (time, date, weather, entity, badge,
 * icon, weather_icon, text, template, spacer; Abstände 8/4/16 wie die CSS-Regeln). Streifen: stündliche Vorhersage
 * (Abstand 4 7, Symbol 40, Zeit 0.8em, Wert 1em/500, Attribut 0.72em), waagerecht scrollbar. Liste: tägliche
 * Vorhersage als Raster (Tag, Symbol, Tief, Balken mit Farbverlauf und Punkt für jetzt, Hoch; Zeile 28, Abstand 8).
 * 1rem = 14 px (wie in HA gemessen). Symbole statisch aus assets/meteocons (MIT, Bas Milius) über [SvgLite];
 * animated_icons zeigt das statische Symbol.
 */
object ClockWeatherCard : CardType {
    override val types = setOf("custom:clock-weather-card")

    override val specs = mapOf(
        "custom:clock-weather-card" to """
            {
              "keys": [
                "entity",
                "title",
                "sun_entity",
                "weather_icon_type",
                "time_zone",
                "locale",
                "temperature_unit",
                "round_temperatures",
                "tap_action",
                "additional_sensors",
                "sections"
              ]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").takeIf { it.isNotEmpty() && !card.isNull("entity") } ?: return null
        return V(p, card, id)
    }

    const val REM = 14f
    const val ICON_LINE = 15.3f / 14f
    private val DEFAULT_GRADIENT = linkedMapOf(-10.0 to "#78A2CC", 0.0 to "#A4C3D2", 10.0 to "#79D2B3", 20.0 to "#FCF570", 30.0 to "#FF964F", 40.0 to "#FFC09F")
    private val MISSING = "–"

    // --- Übersetzungen (locales/*.json der Karte, Auszug) ---
    private val TR = mapOf(
        "de" to mapOf("clear-night" to "Klar", "cloudy" to "Bewölkt", "fog" to "Nebel", "hail" to "Hagel", "lightning" to "Gewitter",
            "lightning-rainy" to "Gewitterregen", "partlycloudy" to "Teils bewölkt", "pouring" to "Starkregen", "rainy" to "Regen",
            "snowy" to "Schneefall", "snowy-rainy" to "Schneeregen", "sunny" to "Sonnig", "windy" to "Windig", "windy-variant" to "Stürmisch",
            "exceptional" to "Unwetter", "now" to "Jetzt", "today" to "Heute", "sunrise" to "Sonnenaufgang", "sunset" to "Sonnenuntergang"),
        "en" to mapOf("clear-night" to "Clear", "cloudy" to "Cloudy", "fog" to "Fog", "hail" to "Hail", "lightning" to "Thunderstorm",
            "lightning-rainy" to "Thunderstorm", "partlycloudy" to "Partly cloudy", "pouring" to "Pouring", "rainy" to "Rain",
            "snowy" to "Snow", "snowy-rainy" to "Sleet", "sunny" to "Sunny", "windy" to "Windy", "windy-variant" to "Windy",
            "exceptional" to "Exceptional", "now" to "Now", "today" to "Today", "sunrise" to "Sunrise", "sunset" to "Sunset"),
    )

    private fun t(lang: String, key: String): String =
        TR[lang.substringBefore('-').lowercase()]?.get(key) ?: TR["en"]!![key] ?: key

    /** Dateiname wie icons-service.ts mapWeatherStateToIconFileName. */
    fun iconFile(state: String, night: Boolean): String {
        val dn = if (night) "night" else "day"
        return when (state.lowercase()) {
            "clear-night", "clear", "sunny" -> "clear-$dn"
            "partlycloudy" -> "partly-cloudy-$dn"
            "cloudy" -> "cloudy"
            "fog" -> "fog-$dn"
            "hail" -> "hail"
            "lightning" -> "thunderstorms-$dn"
            "lightning-rainy" -> "thunderstorms-$dn-rain"
            "pouring" -> "extreme-rain"
            "rainy" -> "rain"
            "snowy" -> "snow"
            "snowy-rainy" -> "sleet"
            "windy", "windy-variant" -> "wind"
            "windy-exceptional" -> "wind-alert"
            "exceptional" -> "weather-alert"
            "sunrise", "sunset" -> state.lowercase()
            else -> "not-available"
        }
    }

    fun mdiIcon(state: String, night: Boolean): String {
        val s = state.lowercase()
        return when {
            s == "sunny" || s == "clear" || s == "clear-night" -> if (night) "mdi:weather-night" else "mdi:weather-sunny"
            s == "partlycloudy" -> if (night) "mdi:weather-night-partly-cloudy" else "mdi:weather-partly-cloudy"
            s == "windy-exceptional" -> "mdi:weather-windy"
            s == "exceptional" -> "mdi:alert-circle-outline"
            s in setOf("cloudy", "fog", "hail", "lightning", "lightning-rainy", "pouring", "rainy", "snowy", "snowy-rainy", "windy", "windy-variant") -> "mdi:weather-$s"
            else -> "mdi:weather-cloudy-alert"
        }
    }

    /** CSS-Länge in dp (px, rem = 14, em relativ zu [em]); null = ungültig. */
    fun len(s: String?, em: Float): Float? {
        val m = Regex("^(\\d+(?:\\.\\d+)?)(px|rem|em|vh|vw|%)$", RegexOption.IGNORE_CASE).find(s?.trim() ?: return null) ?: return null
        val v = m.groupValues[1].toFloat()
        return when (m.groupValues[2].lowercase()) { "px" -> v; "rem" -> v * REM; "em" -> v * em; "%" -> v / 100f * em; else -> v * 8f }
    }

    // --- Luxon-Formate (Auszug der Token) ---
    fun luxon(fmt: String, at: ZonedDateTime, loc: Locale, h12: Boolean?): String {
        val sb = StringBuilder()
        var i = 0
        fun run(c: Char): Int { var n = 0; while (i + n < fmt.length && fmt[i + n] == c) n++; return n }
        val use12 = h12 ?: (DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(loc).format(at).let { it.contains("AM") || it.contains("PM") || it.contains("am") || it.contains("pm") })
        while (i < fmt.length) {
            val c = fmt[i]
            if (c == '\'') { val e = fmt.indexOf('\'', i + 1); sb.append(if (e < 0) fmt.substring(i + 1) else fmt.substring(i + 1, e)); i = if (e < 0) fmt.length else e + 1; continue }
            val n = run(c)
            val out: String? = when (c) {
                't' -> if (n == 1) DateTimeFormatter.ofPattern(if (use12) "h:mm a" else "HH:mm", loc).format(at) else null
                'T' -> if (n == 1) DateTimeFormatter.ofPattern(if (use12) "h:mm:ss a" else "HH:mm:ss", loc).format(at) else null
                'D' -> when (n) {
                    1 -> DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(loc).format(at)
                    2 -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(loc).format(at)
                    3 -> DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(loc).format(at)
                    else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(loc).format(at)
                }
                'd' -> if (n == 1) at.dayOfMonth.toString() else "%02d".format(at.dayOfMonth)
                'c', 'E' -> when (n) {
                    1 -> at.dayOfWeek.value.toString()
                    3 -> at.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, loc).trimEnd('.')
                    4 -> at.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, loc)
                    else -> at.dayOfWeek.getDisplayName(TextStyle.NARROW_STANDALONE, loc)
                }
                'M', 'L' -> when (n) {
                    1 -> at.monthValue.toString(); 2 -> "%02d".format(at.monthValue)
                    3 -> at.month.getDisplayName(if (c == 'L') TextStyle.SHORT_STANDALONE else TextStyle.SHORT, loc)
                    4 -> at.month.getDisplayName(if (c == 'L') TextStyle.FULL_STANDALONE else TextStyle.FULL, loc)
                    else -> at.month.getDisplayName(TextStyle.NARROW, loc)
                }
                'y' -> if (n == 2) "%02d".format(at.year % 100) else at.year.toString()
                'H' -> if (n == 1) at.hour.toString() else "%02d".format(at.hour)
                'h' -> ((at.hour + 11) % 12 + 1).let { if (n == 1) it.toString() else "%02d".format(it) }
                'm' -> if (n == 1) at.minute.toString() else "%02d".format(at.minute)
                's' -> if (n == 1) at.second.toString() else "%02d".format(at.second)
                'a' -> DateTimeFormatter.ofPattern("a", loc).format(at)
                'Z' -> at.offset.toString()
                else -> null
            }
            if (out == null) sb.append(fmt, i, i + n) else sb.append(out)
            i += n
        }
        return sb.toString()
    }

    fun needsSeconds(fmt: String?): Boolean = fmt != null && Regex("(^|[^'])[sT]").containsMatchIn(fmt.replace(Regex("'[^']*'"), ""))

    @SuppressLint("ViewConstructor")
    private class V(private val p: Panel, private val cfg: JSONObject, private val eid: String) : LinearLayout(p.act) {
        private val ctx = p.act
        private val sec = cfg.optJSONObject("sections") ?: JSONObject()
        private val hdr = sec.optJSONObject("header") ?: JSONObject()
        private val strip = sec.optJSONObject("forecast_strip") ?: JSONObject()
        private val list = sec.optJSONObject("forecast_list") ?: JSONObject()
        private fun s(o: JSONObject, k: String): String? = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
        private fun b(o: JSONObject, k: String, def: Boolean) = if (o.has(k) && !o.isNull(k)) o.optBoolean(k, def) else def
        private fun i(o: JSONObject, k: String, def: Int) = if (o.has(k) && !o.isNull(k)) o.optInt(k, def) else def

        private val iconType = s(cfg, "weather_icon_type") ?: "line"
        private val roundAll = b(cfg, "round_temperatures", true)
        private val sun = s(cfg, "sun_entity") ?: "sun.sun"
        private val sensor = cfg.optJSONObject("additional_sensors")?.let { s(it, "temperature") }
        private val tempUnit = when (s(cfg, "temperature_unit")) { "fahrenheit" -> "°F"; "celsius" -> "°C"; else -> "°C" }
        private val lang = s(cfg, "locale") ?: I18n.lang
        private val loc: Locale = Locale.forLanguageTag(lang)
        private val zone: ZoneId = (s(cfg, "time_zone") ?: if (I18n.timeZoneMode == "server") I18n.serverTimeZone else null)
            ?.let { try { ZoneId.of(it) } catch (e: Exception) { null } } ?: ZoneId.systemDefault()
        private val h12: Boolean? = when (I18n.timeFormat) { "12" -> true; "24" -> false; else -> null }

        // Abschnitte
        private val hdrHide = b(hdr, "hide", false)
        private val stripHide = b(strip, "hide", false)
        private val listHide = b(list, "hide", false)
        private val stripEntity = s(strip, "weather_entity") ?: eid
        private val listEntity = s(list, "weather_entity") ?: eid
        private val stripType = s(strip, "forecast_type") ?: "hourly"
        private val listType = s(list, "forecast_type") ?: "daily"

        private val content = LinearLayout(ctx).apply { orientation = VERTICAL; clipChildren = false; clipToPadding = false }
        private val header = HeaderLayout(ctx)
        private val rowsBox = LinearLayout(ctx).apply { orientation = VERTICAL }
        private val stripBox = LinearLayout(ctx).apply { orientation = VERTICAL }
        private val listBox = LinearLayout(ctx).apply { orientation = VERTICAL }
        private var stripData: JSONArray? = null
        private var listData: JSONArray? = null
        private var stripLoaded = false
        private var listLoaded = false
        private val tick = Runnable { renderAll(); schedule() }
        private val seconds: Boolean

        init {
            orientation = VERTICAL
            clipChildren = false
            background = cardShape(ctx)
            clipToOutline = true
            Math.round(ctx.dpf(Theme.cardBorderWidth())).let { setPadding(it, it, it, it) }
            val title = s(cfg, "title")
            val pad = ctx.dpi(16)
            if (!title.isNullOrEmpty()) {
                addView(cardHeader(ctx, title).apply { setPadding(paddingLeft, paddingTop, paddingRight, 0) }, LayoutParams(MATCH, WRAP))
                content.setPadding(pad, 0, pad, pad)
                addView(content, LayoutParams(MATCH, WRAP).apply { topMargin = -ctx.dpi(8) })
            } else {
                content.setPadding(pad, pad, pad, pad)
                addView(content, LayoutParams(MATCH, WRAP))
            }
            if (!hdrHide) { header.addView(rowsBox); content.addView(header, LayoutParams(MATCH, WRAP)) }
            if (!stripHide) content.addView(stripBox, LayoutParams(MATCH, WRAP))
            if (!listHide) content.addView(listBox, LayoutParams(MATCH, WRAP))

            // tap_action (Standard more-info) auf der ganzen Karte
            val tap = cfg.optJSONObject("tap_action")
            if (p.actionOf(tap, "more-info") != "none") {
                isClickable = true
                setOnClickListener { p.run(tap, eid, "more-info") }
            }

            val rows = rowsCfg()
            seconds = !hdrHide && (0 until rows.length()).any { r ->
                val segs = rows.optJSONObject(r)?.optJSONArray("segments") ?: JSONArray()
                (0 until segs.length()).any { j -> segs.optJSONObject(j)?.let { it.optString("type") == "time" && needsSeconds(s(it, "time_pattern")) } == true }
            }
            val watch = mutableSetOf(eid, sun, stripEntity, listEntity)
            sensor?.let { watch += it }
            for (r in 0 until rows.length()) {
                val segs = rows.optJSONObject(r)?.optJSONArray("segments") ?: continue
                for (j in 0 until segs.length()) segs.optJSONObject(j)?.let { sg -> s(sg, "entity_id")?.let { watch += it } }
            }
            for (w in watch) p.bind(w) { renderAll() }
            subscribe()
            renderAll()
        }

        private fun subscribe() {
            fun sub(entity: String, type: String, onData: (JSONArray?) -> Unit) {
                val src = sourceType(entity, type) ?: return
                p.subscription { c ->
                    c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", src).put("entity_id", entity)) { ev ->
                        val f = ev.optJSONArray("forecast")
                        onData(if (f == null || src == type) f else mergeDaily(f, src))
                    }
                }
            }
            if (!stripHide) sub(stripEntity, stripType) { stripData = it; stripLoaded = true; renderStrip() }
            if (!listHide) {
                if (!stripHide && listEntity == stripEntity && listType == stripType) Unit
                sub(listEntity, listType) { listData = it; listLoaded = true; renderList() }
            }
        }

        private fun supports(entity: String, type: String): Boolean {
            val sf = p.state(entity)?.attrs?.optInt("supported_features", 0) ?: 0
            return sf and (when (type) { "daily" -> 1; "hourly" -> 2; else -> 4 }) != 0
        }

        private fun sourceType(entity: String, type: String): String? = when {
            supports(entity, type) -> type
            type != "daily" -> null
            supports(entity, "twice_daily") -> "twice_daily"
            supports(entity, "hourly") -> "hourly"
            else -> null
        }

        /** forecast-aggregation.ts: Einträge je Tag zusammenfassen (Hoch/Tief, häufigste Tages-Bedingung, max. Wahrscheinlichkeit, Summe Niederschlag). */
        private fun mergeDaily(f: JSONArray, src: String): JSONArray {
            val days = LinkedHashMap<String, MutableList<JSONObject>>()
            for (k in 0 until f.length()) {
                val e = f.optJSONObject(k) ?: continue
                val dt = parse(e.optString("datetime")) ?: continue
                val key = if (src == "twice_daily") dt.withHour(12).withMinute(0).withSecond(0).withNano(0).toOffsetDateTime().toString()
                    else dt.withZoneSameInstant(zone).toLocalDate().atStartOfDay(zone).toOffsetDateTime().toString()
                days.getOrPut(key) { ArrayList() } += e
            }
            val out = JSONArray()
            for ((dt, es) in days) {
                val day = es.filter { it.opt("is_daytime") != false }
                val m = JSONObject()
                for (e in es.reversed() + day.reversed()) for (k in e.keys()) m.put(k, e.opt(k))
                m.remove("is_daytime")
                fun nums(k: String, from: List<JSONObject> = es) = from.mapNotNull { (it.opt(k) as? Number)?.toDouble() }
                m.put("datetime", dt)
                nums("temperature").maxOrNull()?.let { m.put("temperature", it) }
                val lows = es.mapNotNull { ((it.opt("templow") ?: it.opt("temperature")) as? Number)?.toDouble() }
                if (es.size > 1 && lows.isNotEmpty()) m.put("templow", lows.min()) else m.remove("templow")
                fun freq(l: List<JSONObject>) = l.mapNotNull { it.opt("condition") as? String }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                (freq(day) ?: freq(es))?.let { m.put("condition", it) }
                nums("precipitation_probability").maxOrNull()?.let { m.put("precipitation_probability", it) }
                nums("precipitation").takeIf { it.isNotEmpty() }?.let { m.put("precipitation", it.sum()) }
                out.put(m)
            }
            return out
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); schedule() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }

        private fun schedule() {
            removeCallbacks(tick)
            val period = if (seconds) 1000L else 60_000L
            postDelayed(tick, period - System.currentTimeMillis() % period + 50)
        }

        private fun now(): ZonedDateTime = ZonedDateTime.now(zone)

        private fun parse(s: String?): ZonedDateTime? = try { OffsetDateTime.parse(s).atZoneSameInstant(zone) } catch (e: Exception) {
            try { Instant.parse(s).atZone(zone) } catch (e2: Exception) { null }
        }

        // --- Zahlen und Temperaturen ---
        private fun fmtNum(v: Double, precision: Int? = null): String {
            val nf = java.text.NumberFormat.getNumberInstance(loc)
            if (precision != null) { nf.minimumFractionDigits = precision; nf.maximumFractionDigits = precision } else nf.maximumFractionDigits = 3
            val x = if (Math.abs(v) < 0.0005 && precision == null) 0.0 else v
            return nf.format(if (x == -0.0) 0.0 else x).replace('−', '-')
        }

        private fun withUnit(v: String, unit: String?): String = if (unit.isNullOrEmpty()) v else if (unit[0].isLetter()) "$v $unit" else "$v$unit"

        private fun isTempUnit(u: String?) = u == "°C" || u == "°F"
        private fun toC(v: Double, u: String) = if (u == "°F") (v - 32) * 5 / 9 else v
        private fun convert(v: Double, from: String?): Double {
            if (!isTempUnit(from) || from == tempUnit) return v
            val c = toC(v, from!!)
            return if (tempUnit == "°F") c * 9 / 5 + 32 else c
        }

        private fun attr(entity: String, k: String): Any? = p.state(entity)?.attrs?.let { if (it.has(k) && !it.isNull(k)) it.opt(k) else null }
        private fun weatherTemp(entity: String, k: String): Double? =
            (attr(entity, k) as? Number)?.toDouble()?.let { convert(it, attr(entity, "temperature_unit") as? String) }
        private fun sensorTemp(): Double? {
            val id = sensor ?: return null
            val st = p.state(id) ?: return null
            val v = st.state.toDoubleOrNull() ?: return null
            val u = st.attrs.optString("unit_of_measurement")
            if (!isTempUnit(u)) return null
            return Math.round(convert(v, u) * 10) / 10.0
        }
        private fun currentTemp(entity: String): Double? = if (sensor == null) weatherTemp(entity, "temperature") else sensorTemp()

        private fun isNight(at: ZonedDateTime? = null): Boolean {
            val st = p.state(sun) ?: return false
            if (at == null) return st.state == "below_horizon"
            val rise = parse(st.attrs.optString("next_rising")) ?: return false
            val set = parse(st.attrs.optString("next_setting")) ?: return false
            fun lastBefore(e: ZonedDateTime): ZonedDateTime {
                val days = ceil((e.toInstant().toEpochMilli() - at.toInstant().toEpochMilli()) / 86_400_000.0).toLong()
                return e.minusDays(days)
            }
            return lastBefore(set).isAfter(lastBefore(rise))
        }

        private fun iconPath(state: String, night: Boolean, type: String) = "meteocons/${if (type in setOf("fill", "flat", "line", "monochrome")) type else "line"}/${iconFile(state, night)}.svg"

        // --- Darstellung ---
        fun renderAll() {
            if (!hdrHide) renderHeader()
            renderStrip(); renderList()
        }

        private fun rowsCfg(): JSONArray = hdr.optJSONArray("rows") ?: JSONArray().apply {
            put(JSONObject().put("segments", JSONArray()
                .put(JSONObject().put("type", "icon").put("icon", "mdi:thermometer"))
                .put(JSONObject().put("type", "weather").put("attribute", "temperature"))
                .put(JSONObject().put("type", "spacer"))
                .put(JSONObject().put("type", "weather"))))
            put(JSONObject().put("font_size", "4rem").put("alignment", "center").put("default", true)
                .put("segments", JSONArray().put(JSONObject().put("type", "time"))))
            put(JSONObject().put("alignment", "center").put("segments", JSONArray()
                .put(JSONObject().put("type", "icon").put("icon", "mdi:calendar"))
                .put(JSONObject().put("type", "date"))))
        }

        private fun txt(s: String, emDp: Float, color: Int = C.TEXT, weight500: Boolean = false, alpha: Float = 1f) = TextView(ctx).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_DIP, emDp); setTextColor(color); includeFontPadding = false
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
            if (weight500) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            this.alpha = alpha
        }

        private fun renderHeader() {
            rowsBox.removeAllViews()
            val rows = rowsCfg()
            val headerW = (width - paddingLeft - paddingRight - content.paddingLeft - content.paddingRight).takeIf { it > 0 }?.let { it / ctx.resources.displayMetrics.density }
            val st = p.state(eid)
            val icon = hdr.optString("weather_icon_type").ifEmpty { iconType }
            header.iconPath = st?.let { iconPath(it.state, isNight(), icon) }
            header.iconSizeDp = len(s(hdr, "weather_icon_size"), REM)
            for (r in 0 until rows.length()) {
                val rc = rows.optJSONObject(r) ?: continue
                var em = len(s(rc, "font_size"), REM) ?: REM
                if (rc.optBoolean("default") && headerW != null) em = min(em, headerW * 0.24f)
                val row = LinearLayout(ctx).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL or when (s(rc, "alignment")) { "center" -> Gravity.CENTER_HORIZONTAL; "right" -> Gravity.END; else -> Gravity.START }
                }
                val segs = rc.optJSONArray("segments") ?: JSONArray()
                var prevType: String? = null
                var seenNonSpacer = false
                for (j in 0 until segs.length()) {
                    val sg = segs.optJSONObject(j) ?: continue
                    val type = sg.optString("type")
                    if (type == "spacer") {
                        row.addView(View(ctx), LayoutParams(0, 1, 1f)); prevType = type; continue
                    }
                    val v = segment(sg, type, em) ?: View(ctx)
                    val iconish = type == "icon" || type == "weather_icon"
                    val gap = when {
                        !seenNonSpacer -> 0
                        prevType == "spacer" -> 16
                        iconish || prevType == "icon" || prevType == "weather_icon" -> 4
                        else -> 8
                    }
                    // time/date/weather/entity/badge: line-height 1; text/template erben 1.6
                    val lh = when (type) { "text", "template" -> 1.6f * em; "badge" -> 0f; else -> em }
                    // ha-icon mit --mdc-icon-size 1em ergibt in HA eine Zeile von 1,093em (gemessen 15,3 bei 14 px)
                    val lp = if (iconish) LayoutParams(Math.round(ctx.dpf(em)), Math.round(ctx.dpf(ICON_LINE * em)))
                        else if (v is TextView && lh > 0f) LayoutParams(WRAP, Math.round(ctx.dpf(lh))) else LayoutParams(WRAP, WRAP)
                    lp.marginStart = ctx.dpi(gap)
                    // Werte kürzen nicht, der Bedingungstext weicht (flex-shrink)
                    row.addView(v, lp)
                    seenNonSpacer = true; prevType = type
                }
                rowsBox.addView(row, LayoutParams(MATCH, WRAP).apply { if (r > 0) topMargin = ctx.dpi(2) })
            }
            header.requestLayout(); header.invalidate()
        }

        private fun segment(sg: JSONObject, type: String, em: Float): View? {
            val n = now()
            return when (type) {
                "time" -> txt(luxon(s(sg, "time_pattern") ?: "t", n, loc, h12), em)
                "date" -> txt(luxon(s(sg, "date_pattern") ?: "DDD", n, loc, h12), em)
                "text" -> txt(s(sg, "text") ?: "", em)
                "icon" -> {
                    val ent = s(sg, "entity_id")
                    val name = if (ent != null) Ha.icon(ent, p.state(ent)) else s(sg, "icon") ?: ""
                    IconView(ctx, Math.round(em), false).apply { set(name, C.TEXT, false) }
                }
                "weather_icon" -> {
                    val st = p.state(s(sg, "entity_id") ?: eid)?.state ?: return null
                    IconView(ctx, Math.round(em), false).apply { set(mdiIcon(st, isNight()), C.TEXT, false) }
                }
                "weather" -> txt(weatherText(sg) ?: return null, em)
                "entity" -> txt(entityText(sg) ?: return null, em)
                "badge" -> badge(sg, em)
                "template" -> {
                    val tv = txt("", em)
                    Templates.render(p, s(sg, "template") ?: "") { r -> tv.text = r }
                    tv
                }
                else -> null
            }
        }

        private fun hRound(v: Double) = if (b(hdr, "round_temperatures", roundAll)) Math.round(v).toDouble() else v

        private fun weatherText(sg: JSONObject): String? {
            val show = b(sg, "show_unit", true)
            val unitOpt = s(sg, "unit")
            val a = s(sg, "attribute")
            if (a != null) {
                val ua = s(sg, "unit_attribute")
                val tempAttrs = setOf("temperature", "apparent_temperature", "dew_point")
                if (ua == null && a in tempAttrs) {
                    val v = if (a == "temperature") currentTemp(eid) else weatherTemp(eid, a)
                    v ?: return null
                    val prec = if (a == "temperature" && sensor != null) null else null
                    return fmtNum(hRound(v), prec) + if (show) unitOpt ?: tempUnit else ""
                }
                val v = attr(eid, a) ?: return null
                val unit = if (ua != null) attr(eid, ua) as? String else attrUnit(eid, a, true)
                if (isTempUnit(unit) && v is Number) return fmtNum(hRound(convert(v.toDouble(), unit))) + if (show) unitOpt ?: tempUnit else ""
                val text = if (v is Number) fmtNum(v.toDouble()) else v.toString()
                return if (!show) text else if (unitOpt == null) withUnit(text, unit) else text + unitOpt
            }
            val st = p.state(eid)?.state ?: return null
            val cond = if (st == "sunny" || st == "clear-night") (if (isNight()) "clear-night" else "sunny") else st
            return t(lang, cond)
        }

        private fun attrUnit(entity: String, a: String, current: Boolean): String? {
            val fixed = mapOf("precipitation_probability" to "%", "humidity" to "%", "cloud_coverage" to "%", "wind_bearing" to "°")
            val unitAttr = mapOf("temperature" to "temperature_unit", "apparent_temperature" to "temperature_unit", "dew_point" to "temperature_unit",
                "pressure" to "pressure_unit", "wind_speed" to "wind_speed_unit", "wind_gust_speed" to "wind_speed_unit",
                "visibility" to "visibility_unit", "precipitation" to "precipitation_unit")
            fixed[a]?.let { f -> return if (current && attr(entity, a) !is Number) null else f }
            return attr(entity, unitAttr[a] ?: "${a}_unit") as? String
        }

        private fun entityValue(sg: JSONObject): Any? {
            val ent = s(sg, "entity_id") ?: return null
            val a = s(sg, "attribute")
            return if (a != null) attr(ent, a) else p.state(ent)?.state
        }

        private fun entityText(sg: JSONObject): String? {
            val ent = s(sg, "entity_id") ?: return null
            val value = entityValue(sg) ?: return null
            val ua = s(sg, "unit_attribute")
            val unit = (if (ua != null) attr(ent, ua)?.toString() else attr(ent, "unit_of_measurement")?.toString())?.takeIf { it.isNotEmpty() }
            val show = b(sg, "show_unit", true)
            val unitOpt = s(sg, "unit")
            val num = (value as? Number)?.toDouble() ?: value.toString().takeIf { it.isNotBlank() }?.toDoubleOrNull()
            if (isTempUnit(unit) && num != null) {
                val t = fmtNum(convert(num, unit))
                return if (!show) t else if (unitOpt == null) withUnit(t, tempUnit) else t + unitOpt
            }
            val numeric = value is Number || (num != null && (unit != null || attr(ent, "state_class") != null))
            val text = if (numeric && num != null) fmtNum(num) else value.toString()
            return if (!show) text else if (unitOpt == null) withUnit(text, unit) else text + unitOpt
        }

        private fun badge(sg: JSONObject, em: Float): View? {
            val text = entityText(sg) ?: return null
            val v = entityValue(sg)
            val num = (v as? Number)?.toDouble() ?: v?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
            val bands = sg.optJSONObject("background_color")
            val bg = if (num == null || bands == null) null else bands.keys().asSequence()
                .mapNotNull { k -> k.toDoubleOrNull()?.let { it to bands.optString(k) } }.sortedBy { it.first }
                .filter { num >= it.first }.lastOrNull()?.second?.let { Templates.parseColor(it) }
            val tv = txt(text, em)
            if (bg == null) return tv
            val fg = s(sg, "text_color")?.let { Templates.parseColor(it) } ?: run {
                fun lin(c: Int): Double { val x = c / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
                val l = 0.2126 * lin(Color.red(bg)) + 0.7152 * lin(Color.green(bg)) + 0.0722 * lin(Color.blue(bg))
                if ((l + 0.05) / 0.05 >= 1.05 / (l + 0.05)) Color.BLACK else Color.WHITE
            }
            tv.setTextColor(fg)
            tv.background = roundBg(bg, ctx.dpf(0.375f * REM))
            tv.setPadding(ctx.dpi(Math.round(0.375f * REM)), ctx.dpi(Math.round(0.125f * REM)), ctx.dpi(Math.round(0.375f * REM)), ctx.dpi(Math.round(0.125f * REM)))
            tv.height = Math.round(ctx.dpf(em + 0.25f * REM))
            return tv
        }

        private fun divider(box: LinearLayout) {
            // erster Trenner im Inhalt entfällt (.card-content > :first-child > divider:first-child)
            if (box === content.getChildAt(0)) return
            box.addView(View(ctx).apply { setBackgroundColor(Theme.color("divider-color", 0x337F7F7F)) },
                LayoutParams(MATCH, Math.max(1, Math.round(ctx.dpf(1f)))).apply { topMargin = ctx.dpi(2); bottomMargin = ctx.dpi(2) })
        }

        private fun warning(box: LinearLayout, msg: String) {
            divider(box)
            box.addView(TextView(ctx).apply {
                text = msg; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(C.WARNING)
                setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
            })
        }

        private class Row(val f: JSONObject, val at: ZonedDateTime, val current: Boolean, val label: String, val night: Boolean)

        /** abstract-forecast-section.ts visibleRows: stündlich ab dem laufenden Eintrag, täglich ab heute; Temperaturen umgerechnet. */
        private fun visible(data: JSONArray?, entity: String, type: String, count: Int, pattern: String): List<Row> {
            val d = data ?: return emptyList()
            val src = attr(entity, "temperature_unit") as? String
            val n = now()
            val timed = (0 until d.length()).mapNotNull { k ->
                val f0 = d.optJSONObject(k) ?: return@mapNotNull null
                val at = parse(f0.optString("datetime")) ?: return@mapNotNull null
                val f = JSONObject(f0.toString())
                for (key in listOf("temperature", "templow", "apparent_temperature", "dew_point")) (f.opt(key) as? Number)?.let { f.put(key, convert(it.toDouble(), src)) }
                f to at
            }
            if (type == "hourly") {
                val first = timed.indexOfFirst { it.second.isAfter(n) }
                if (first < 0) return emptyList()
                val start = max(0, first - 1)
                return timed.drop(start).take(count).map { (f, at) ->
                    val cur = !at.isAfter(n)
                    Row(f, at, cur, if (cur) t(lang, "now") else luxon(pattern, at, loc, h12), isNight(if (cur) null else at))
                }
            }
            val today = n.toLocalDate()
            return timed.filter { !it.second.toLocalDate().isBefore(today) }.take(count).map { (f, at) ->
                val cur = at.toLocalDate() == today
                Row(f, at, cur, if (cur) t(lang, "today") else luxon("ccc", at, loc, h12), cur && isNight())
            }
        }

        private fun num(f: JSONObject, k: String): Double? = (f.opt(k) as? Number)?.toDouble()?.takeIf { !it.isNaN() && !it.isInfinite() }

        private fun renderStrip() {
            if (stripHide) return
            stripBox.removeAllViews()
            val type = stripType
            if (sourceType(stripEntity, type) == null) { warning(stripBox, "$stripEntity: $type forecast not supported"); return }
            if (!stripLoaded) return
            val em = len(s(strip, "font_size"), REM) ?: REM
            val iconDp = if (s(strip, "font_size") != null) 2.5f * em else 40f
            val count = i(strip, "count", 24)
            val pattern = s(strip, "time_pattern") ?: "t"
            val icType = s(strip, "weather_icon_type") ?: iconType
            val round = b(strip, "round_temperatures", roundAll)
            val attribute = s(strip, "attribute") ?: "precipitation_probability"
            val hideAttr = b(strip, "hide_attribute", false)
            val attrIcon = if (strip.has("attribute_icon")) s(strip, "attribute_icon") else if (strip.has("attribute")) null else "mdi:water"
            val attrColor = s(strip, "attribute_color")?.let { Templates.parseColor(it) }
                ?: if (strip.has("attribute") || icType == "monochrome") null else 0xFF3988EF.toInt()
            val unit = s(strip, "attribute_unit") ?: if (attribute in setOf("temperature", "apparent_temperature", "dew_point")) tempUnit else attrUnit(stripEntity, attribute, false)
            val rows = visible(stripData, stripEntity, type, count, pattern)
            if (rows.isEmpty()) return
            if (strip.has("attribute") && !hideAttr && rows.none { it.f.has(attribute) }) { warning(stripBox, "$stripEntity: forecast attribute \"$attribute\" not found"); return }
            val hideZero = attribute == "precipitation" || attribute == "precipitation_probability"
            fun rt(v: Double?) = v?.let { fmtNum(if (round) Math.round(it).toDouble() else it) }
            val sensorT = if (type == "hourly") sensorTemp() else null
            class Item(val at: ZonedDateTime, val label: String, val cond: String, val night: Boolean, val temp: String?, val low: String?, val sunKind: String?, val attr: String?)
            val items = ArrayList<Item>()
            for (r in rows) {
                var av = num(r.f, attribute)
                if (av != null && attribute == "precipitation_probability") av = Math.round(av / 10) * 10.0
                if (hideZero && av == 0.0) av = null
                val templow = if (type == "daily") num(r.f, "templow") else null
                val temp = if (r.current && sensorT != null) sensorT else num(r.f, "temperature")
                items += Item(r.at, r.label, r.f.optString("condition"), r.night,
                    rt(if (templow == null || temp == null) temp else max(temp, templow)),
                    if (templow == null) null else rt(if (temp == null) templow else min(temp, templow)), null,
                    av?.let { withUnit(fmtNum(it), unit) })
            }
            if (!b(strip, "hide_sunrise_sunset", false) && type == "hourly") {
                val last = rows.last().at
                val n = now().withSecond(0).withNano(0)
                val st = p.state(sun)
                for ((kind, k) in listOf("sunrise" to "next_rising", "sunset" to "next_setting")) {
                    val at = parse(st?.attrs?.optString(k)) ?: continue
                    if (at.withSecond(0).withNano(0).isBefore(n) || at.isAfter(last)) continue
                    items += Item(at, luxon(pattern, at, loc, h12), kind, false, null, null, kind, null)
                }
            }
            items.sortBy { it.at.toInstant().toEpochMilli() }
            val shown = items.take(count)

            divider(stripBox)
            val rowView = StripRow(ctx)
            shown.forEachIndexed { idx, it ->
                val col = LinearLayout(ctx).apply {
                    orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(if (idx == 0) 0 else ctx.dpi(7), ctx.dpi(4), if (idx == shown.size - 1) 0 else ctx.dpi(7), ctx.dpi(4))
                    minimumWidth = ctx.dpi(Math.round(iconDp))
                }
                col.addView(txt(it.label, 0.8f * em, C.TEXT, alpha = 0.7f).apply { maxWidth = ctx.dpi(Math.round(4f * em)) },
                    LayoutParams(WRAP, Math.round(ctx.dpf(0.8f * em))))
                col.addView(WeatherIcon(ctx, iconPath(it.cond, it.night, icType)), LayoutParams(Math.round(ctx.dpf(iconDp)), Math.round(ctx.dpf(iconDp))))
                if (it.sunKind != null) col.addView(IconView(ctx, Math.round(em), false).apply {
                    set(if (it.sunKind == "sunrise") "mdi:arrow-up" else "mdi:arrow-down", C.TEXT, false)
                }, LayoutParams(Math.round(ctx.dpf(em)), Math.round(ctx.dpf(ICON_LINE * em))))
                else col.addView(txt(if (it.temp == null) MISSING else it.temp + tempUnit, em, weight500 = true), LayoutParams(WRAP, Math.round(ctx.dpf(em))))
                if (it.low != null) col.addView(txt(it.low + tempUnit, 0.8f * em, alpha = 0.6f), LayoutParams(WRAP, Math.round(ctx.dpf(0.8f * em))).apply { topMargin = ctx.dpi(2) })
                if (!hideAttr) {
                    val aEm = 0.72f * em
                    val ab = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; alpha = 0.65f; minimumHeight = Math.round(ctx.dpf(aEm)) }
                    val ac = attrColor ?: if (icType == "monochrome") C.TEXT else Theme.color("info-color", 0xFF4A90D9.toInt())
                    if (it.attr != null) {
                        attrIcon?.let { ic -> ab.addView(IconView(ctx, Math.round(aEm), false).apply { set(ic, ac, false) }, LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(2) }) }
                        ab.addView(txt(it.attr, aEm, ac).apply { maxWidth = ctx.dpi(Math.round(5f * em)) }, LayoutParams(WRAP, Math.round(ctx.dpf(aEm))))
                    }
                    col.addView(ab, LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(2) })
                }
                rowView.addView(col)
            }
            stripBox.addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false; isFillViewport = true; overScrollMode = OVER_SCROLL_NEVER
                addView(rowView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }, LayoutParams(MATCH, WRAP))
        }

        private fun renderList() {
            if (listHide) return
            listBox.removeAllViews()
            val type = listType
            if (sourceType(listEntity, type) == null) { warning(listBox, "$listEntity: $type forecast not supported"); return }
            if (!listLoaded) return
            val em = len(s(list, "font_size"), REM) ?: REM
            val rowH = len(s(list, "row_height") ?: "28px", em) ?: 28f
            val iconDp = if (s(list, "font_size") != null) max(rowH, 2f * em) else rowH
            val thick = (s(list, "bar_thickness") ?: "60%").let { tk ->
                Regex("^(\\d+(?:\\.\\d+)?)%$").find(tk.trim())?.let { rowH * it.groupValues[1].toFloat() / 100f } ?: len(tk, em) ?: rowH * 0.6f
            }
            val count = i(list, "count", 5)
            val pattern = s(list, "time_pattern") ?: "t"
            val icType = s(list, "weather_icon_type") ?: iconType
            val round = b(list, "round_temperatures", roundAll)
            val attribute = s(list, "attribute") ?: "temperature"
            val hideCur = b(list, "hide_current_temp_indicator", false)
            val unitOpt = s(list, "attribute_unit")
            val rows = visible(listData, listEntity, type, count, pattern)
            if (rows.isEmpty()) return
            if (rows.none { it.f.has(attribute) }) { warning(listBox, "$listEntity: forecast attribute \"$attribute\" not found"); return }
            class Bar(val r: Row, val low: String?, val high: String?, val from: Double?, val to: Double?, val cur: Double?)
            val bars = ArrayList<Bar>()
            if (attribute == "temperature") {
                val curRaw = currentTemp(listEntity)
                val hourly = type == "hourly"
                fun fmt(t: Double) = withUnit(fmtNum(if (round) Math.round(t).toDouble() else t), unitOpt ?: tempUnit)
                rows.forEachIndexed { k, r ->
                    val vals = ArrayList<Double>()
                    if (hourly) {
                        num(r.f, "temperature")?.let { vals += it }
                        (if (k == 0) curRaw ?: num(r.f, "temperature") else num(rows[k - 1].f, "temperature"))?.let { vals += it }
                    } else {
                        (num(r.f, "templow") ?: num(r.f, "temperature"))?.let { vals += it }
                        num(r.f, "temperature")?.let { vals += it }
                        if (r.current && curRaw != null) vals += curRaw
                    }
                    if (vals.isEmpty()) bars += Bar(r, MISSING, MISSING, null, null, null)
                    else bars += Bar(r, fmt(vals.min()), fmt(vals.max()), toC(vals.min(), tempUnit), toC(vals.max(), tempUnit),
                        if (r.current && !hideCur && curRaw != null) toC(curRaw, tempUnit) else null)
                }
            } else {
                val unit = unitOpt ?: attrUnit(listEntity, attribute, false)
                for (r in rows) {
                    val v = num(r.f, attribute)
                    bars += Bar(r, null, v?.let { withUnit(fmtNum(it), unit) }, v?.let { min(0.0, it) }, v?.let { max(0.0, it) }, null)
                }
            }
            val stops = (list.optJSONObject("gradient")?.let { g -> g.keys().asSequence().mapNotNull { k -> k.toDoubleOrNull()?.let { it to g.optString(k) } }.toList() }
                ?: DEFAULT_GRADIENT.toList()).sortedBy { it.first }.mapNotNull { (k, v) -> Templates.parseColor(v)?.let { k to it } }
            val ext = bars.flatMap { listOfNotNull(it.from, it.to) }
            val lo = ext.minOrNull() ?: 0.0
            val range = (ext.maxOrNull() ?: 0.0) - lo
            fun pct(v: Double) = if (range == 0.0) 50.0 else ((v - lo) / range * 100).coerceIn(0.0, 100.0)

            divider(listBox)
            val grid = ListGrid(ctx, rowH, 8f)
            for (b in bars) {
                grid.addView(txt(b.r.label, em, weight500 = true).apply { maxWidth = ctx.dpi(Math.round(5f * em)) })
                grid.addView(WeatherIcon(ctx, iconPath(b.r.f.optString("condition"), b.r.night, icType)).apply { tag = iconDp })
                grid.addView(txt(b.low ?: "", em, weight500 = true).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL })
                val bar = BarView(ctx, thick, max(14f, thick + 8f))
                if (b.from != null && b.to != null) {
                    bar.left = pct(b.from).toFloat(); bar.right = pct(b.to).toFloat()
                    bar.stops = gradientFor(stops, b.from, b.to)
                }
                bar.dot = b.cur?.let { pct(it).toFloat() }
                grid.addView(bar)
                grid.addView(txt(b.high ?: "", em, weight500 = true))
            }
            listBox.addView(grid, LayoutParams(MATCH, WRAP))
        }

        private fun interp(stops: List<Pair<Double, Int>>, t: Double): Int {
            if (stops.isEmpty()) return 0xFF888888.toInt()
            if (!(t > stops[0].first)) return stops[0].second
            if (t >= stops.last().first) return stops.last().second
            val k = stops.indexOfFirst { t <= it.first }
            val a = stops[k - 1]; val b = stops[k]
            val f = (t - a.first) / (b.first - a.first)
            fun ch(x: Int, y: Int) = (x + (y - x) * f).roundToInt().coerceIn(0, 255)
            return Color.rgb(ch(Color.red(a.second), Color.red(b.second)), ch(Color.green(a.second), Color.green(b.second)), ch(Color.blue(a.second), Color.blue(b.second)))
        }

        private fun gradientFor(stops: List<Pair<Double, Int>>, low: Double, high: Double): List<Pair<Float, Int>> {
            val out = arrayListOf(0f to interp(stops, low))
            for (s in stops) if (s.first > low && s.first < high) out += ((s.first - low) / (high - low)).toFloat() to s.second
            out += 1f to interp(stops, high)
            return out
        }
    }

    /** Kopf: Symbol-Kasten und Zeilen nebeneinander, Restbreite gleichmäßig verteilt (space-evenly), Abstand 8. */
    @SuppressLint("ViewConstructor")
    private class HeaderLayout(ctx: Context) : ViewGroup(ctx) {
        var iconPath: String? = null
        var iconSizeDp: Float? = null
        private var box = 0; private var bx = 0; private var by = 0
        private val dens = ctx.resources.displayMetrics.density
        init { setWillNotDraw(false) }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val details = getChildAt(0)
            details?.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val rowsH = details?.measuredHeight ?: 0
            val s = iconSizeDp?.let { it * dens } ?: min(0.35f * w * 98f / 96f, max(rowsH.toFloat(), 9f * REM * dens))
            box = (s * 96f / 98f).roundToInt()
            val boxH = (box * 98f / 96f).roundToInt()
            val gap = (8 * dens).roundToInt()
            val dw = min(details?.measuredWidth ?: 0, max(0, w - box - gap))
            details?.measure(MeasureSpec.makeMeasureSpec(dw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(w, max(boxH, details?.measuredHeight ?: 0))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; val h = b - t
            val details = getChildAt(0)
            val gap = (8 * dens).roundToInt()
            val dw = details?.measuredWidth ?: 0
            val free = max(0, w - box - gap - dw) / 3
            bx = free; by = (h - (box * 98f / 96f).roundToInt()) / 2
            details?.let { val x = free + box + gap + free; val y = (h - it.measuredHeight) / 2; it.layout(x, y, x + dw, y + it.measuredHeight) }
        }

        override fun onDraw(c: Canvas) {
            val path = iconPath ?: return
            val img = (box * 128f / 96f).roundToInt()
            val bmp = SvgLite.bitmap(context, path, img, C.TEXT) ?: return
            c.drawBitmap(bmp, bx - box * 16f / 96f, by - box * 16f / 96f, null)
        }
    }

    /** Wettersymbol (Meteocons) als Bitmap in Viewgröße. */
    @SuppressLint("ViewConstructor")
    private class WeatherIcon(ctx: Context, private val path: String) : View(ctx) {
        override fun onDraw(c: Canvas) {
            val s = min(width, height)
            val bmp = SvgLite.bitmap(context, path, s, C.TEXT) ?: return
            c.drawBitmap(bmp, (width - s) / 2f, (height - s) / 2f, null)
        }
    }

    /** Streifen: Einträge nebeneinander; passt alles, verteilt der Rest den Raum dazwischen (space-between). */
    private class StripRow(ctx: Context) : ViewGroup(ctx) {
        private var avail = 0
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            var sum = 0; var h = 0
            for (k in 0 until childCount) {
                val v = getChildAt(k); v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                sum += v.measuredWidth; h = max(h, v.measuredHeight)
            }
            avail = (parent as? View)?.width?.takeIf { it > 0 } ?: MeasureSpec.getSize(wSpec)
            setMeasuredDimension(max(sum, avail), h)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val sum = (0 until childCount).sumOf { getChildAt(it).measuredWidth }
            val extra = if (childCount > 1) max(0, (r - l) - sum).toFloat() / (childCount - 1) else 0f
            var x = 0f
            for (k in 0 until childCount) {
                val v = getChildAt(k)
                v.layout(x.roundToInt(), 0, x.roundToInt() + v.measuredWidth, v.measuredHeight)
                x += v.measuredWidth + extra
            }
        }
    }

    /** Liste als Raster: Tag | Symbol | Tief | Balken (Rest) | Hoch, Spalten nach breitestem Eintrag, Abstand [gapDp]. */
    private class ListGrid(ctx: Context, private val rowDp: Float, private val gapDp: Float) : ViewGroup(ctx) {
        private val dens = ctx.resources.displayMetrics.density
        private val cols = IntArray(5)
        private val rowsH = ArrayList<Int>()
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val gap = (gapDp * dens).roundToInt()
            val rowMin = (rowDp * dens).roundToInt()
            java.util.Arrays.fill(cols, 0)
            val n = childCount / 5
            for (k in 0 until childCount) {
                val v = getChildAt(k); val c = k % 5
                when (c) {
                    1 -> { val s = (((v.tag as? Float) ?: rowDp) * dens).roundToInt(); v.measure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY)) }
                    3 -> {}
                    else -> v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                }
                if (c != 3) cols[c] = max(cols[c], v.measuredWidth)
            }
            cols[3] = max(0, w - cols[0] - cols[1] - cols[2] - cols[4] - 4 * gap)
            rowsH.clear()
            var total = 0
            for (r in 0 until n) {
                var h = rowMin
                for (c in 0 until 5) {
                    val v = getChildAt(r * 5 + c)
                    if (c == 3) v.measure(MeasureSpec.makeMeasureSpec(cols[3], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowMin, MeasureSpec.EXACTLY))
                    else if (c != 1) v.measure(MeasureSpec.makeMeasureSpec(cols[c], MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    h = max(h, v.measuredHeight)
                }
                rowsH += h; total += h
            }
            setMeasuredDimension(w, total)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val gap = (gapDp * dens).roundToInt()
            var y = 0
            for (row in rowsH.indices) {
                val h = rowsH[row]
                var x = 0
                for (c in 0 until 5) {
                    val v = getChildAt(row * 5 + c)
                    val vy = y + (h - v.measuredHeight) / 2
                    v.layout(x, vy, x + v.measuredWidth, vy + v.measuredHeight)
                    x += cols[c] + gap
                }
                y += h
            }
        }
    }

    /** Temperaturbalken: Spur (Sekundärfarbe 10 %), Füllung mit Farbverlauf von [left] bis [right] (%), Punkt für jetzt. */
    private class BarView(ctx: Context, private val thickDp: Float, private val dotDp: Float) : View(ctx) {
        var left = 0f; var right = 0f
        var stops: List<Pair<Float, Int>> = emptyList()
        var dot: Float? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dens = ctx.resources.displayMetrics.density
        override fun onDraw(c: Canvas) {
            val th = max(8f, thickDp) * dens
            val top = (height - th) / 2f
            val w = width.toFloat()
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = Theme.parse("var(--clock-weather-card-bar-track-color)") ?: HaUi.alpha(C.DIM, 0.1f * Color.alpha(C.DIM) / 255f)
            c.drawRoundRect(RectF(0f, top, w, top + th), th / 2, th / 2, paint)
            if (stops.isNotEmpty() && right > left) {
                val x0 = w * left / 100f; val x1 = w * right / 100f
                paint.color = Color.BLACK  // volle Deckkraft, sonst wirkt das Alpha der Spur auf den Verlauf
                paint.shader = LinearGradient(x0, 0f, x1, 0f, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
                c.drawRoundRect(RectF(x0, top, x1, top + th), th / 2, th / 2, paint)
                paint.shader = null
            }
            dot?.let { d ->
                val ds = dotDp * dens
                val cx = (w * d / 100f).coerceIn(ds / 2, w - ds / 2)
                val cy = height / 2f
                paint.color = Theme.color(arrayOf("card-background-color", "ha-card-background"), Color.WHITE)
                c.drawCircle(cx, cy, ds / 2, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * dens; paint.color = C.TEXT
                c.drawCircle(cx, cy, ds / 2 - dens, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }
}
