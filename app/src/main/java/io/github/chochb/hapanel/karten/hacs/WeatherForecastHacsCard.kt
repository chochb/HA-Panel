package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Weather Forecast Card (custom:weather-forecast-card, troinine/ha-weather-forecast-card v1.1.0, ab 3.3b3, HA-Panel#54).
 * Aufbau wie die Karte: oben das Ist-Wetter (Symbol 64 px, Zustand und Name, rechts Temperatur – auf Wunsch aus
 * `current.temperature_entity` – mit Nebenwert: `secondary_info_attribute`, sonst Hoch/Tief von heute, Niederschlag
 * oder Feuchte; darunter `current.show_attributes`), darunter die waagerecht scrollende Vorhersage, Tippen wechselt
 * Tage/Stunden (`forecast_action`, `toggle-forecast`, `scroll_to_selected`). `forecast.mode: simple` zeigt je Spalte
 * Zeit, Symbol, Hoch/Tief, Niederschlagsbalken und `extra_attribute`; `chart` zeichnet Temperaturlinien (Farbverlauf
 * nach Temperatur mit `use_color_thresholds`) und Niederschlagsbalken bzw. das gewählte Attribut (Luftfeuchte,
 * Luftdruck, gefühlte Temperatur, UV-Index; Auswahl per Halten oder `show_attribute_selector`). Stunden mit
 * Tageskennung, die am linken Rand stehen bleibt, Sonnenauf-/-untergang in der Stundenliste (`show_sun_times`).
 * Spaltenbreite wie das Original: mindestens 65 px (Liste) bzw. 55 px (Diagramm), Rest gleichmäßig verteilt.
 * `show_condition_effects` nutzt die Partikel-Szene der clock-weather-card ([CwWeatherScene]).
 *
 * Teilweise: Sonnenzeiten aus sun.sun (Uhrzeit von heute gilt auch für die Folgetage, das Original rechnet sie aus der
 * Position), kein Mond mit Phase, `icons_path` lädt keine eigenen Symbole.
 */
object WeatherForecastHacsCard : CardType {
    override val types = setOf("custom:weather-forecast-card")

    override val specs = mapOf(
        "custom:weather-forecast-card" to """
            {
              "keys": ["entity", "name", "temperature_entity", "show_current", "show_forecast", "default_forecast",
                       "forecast_types", "icons_path", "show_condition_effects", "show_moon_phase", "current", "forecast",
                       "forecast_action", "tap_action", "hold_action", "double_tap_action"],
              "partial": {
                "show_condition_effects": {"en": "Native particle effects (rain, snow, lightning, clouds, sun, stars) instead of the original scene", "de": "Native Partikel-Effekte (Regen, Schnee, Blitze, Wolken, Sonne, Sterne) statt der Szene des Originals"},
                "show_moon_phase": {"en": "No moon is drawn, clear nights show stars", "de": "Kein Mond, klare Nächte zeigen Sterne"},
                "icons_path": {"en": "Own icons are not loaded, Home Assistant's weather icons are shown", "de": "Eigene Symbole werden nicht geladen, es erscheinen die Wettersymbole von Home Assistant"},
                "forecast.show_sun_times": {"en": "Sunrise and sunset come from sun.sun (today's times also for the following days)", "de": "Sonnenauf- und -untergang aus sun.sun (heutige Zeiten auch für die Folgetage)"}
              }
            }
        """.trimIndent(),
    )

    /** computeRowSizing des Originals: feste Zeilen je Block, Inhalt senkrecht mittig (zu viel wird wie dort abgeschnitten). */
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, WfcMath.rows(card).first)
    override fun minSize(card: JSONObject) = WfcMath.rows(card).let { SectionGrid.LP(it.third, it.second) }

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").takeIf { it.startsWith("weather.") } ?: return null
        // Original: show_current und show_forecast beide false ist ein Konfigurationsfehler
        if (!card.optBoolean("show_current", true) && !card.optBoolean("show_forecast", true)) return null
        return WfcView(p, card, id)
    }
}

/** Reine Rechnungen der Karte (data/weather.ts, helpers.ts, wfc-forecast-chart.ts), ohne Android – für Tests. */
internal object WfcMath {
    class Fc(
        val dt: Long, val end: Long?, val cond: String, val t: Double?, val tl: Double?, val pr: Double?, val pp: Double?,
        val hum: Double?, val press: Double?, val ws: Double?, val wb: Double?, val uv: Double?, val at: Double?, val day: Boolean?,
    ) {
        fun attr(name: String): Double? = when (name) {
            "humidity" -> hum; "pressure" -> press; "uv_index" -> uv; "apparent_temperature" -> at
            "temperature" -> t; "precipitation" -> pr; "precipitation_probability" -> pp; else -> null
        }
    }

    private fun d(o: JSONObject, k: String): Double? =
        if (!o.has(k) || o.isNull(k)) null else o.optDouble(k, Double.NaN).takeIf { !it.isNaN() }

    fun time(s: String): Long? = try {
        java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
    } catch (e: Exception) {
        try { java.time.LocalDateTime.parse(s).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (e2: Exception) { null }
    }

    fun parse(a: JSONArray?): List<Fc> {
        if (a == null) return emptyList()
        val out = ArrayList<Fc>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val dt = time(o.optString("datetime")) ?: continue
            out += Fc(dt, null, o.optString("condition"), d(o, "temperature"), d(o, "templow"), d(o, "precipitation"),
                d(o, "precipitation_probability"), d(o, "humidity"), d(o, "pressure"), d(o, "wind_speed"), d(o, "wind_bearing"),
                d(o, "uv_index"), d(o, "apparent_temperature"), if (o.has("is_daytime") && !o.isNull("is_daytime")) o.optBoolean("is_daytime") else null)
        }
        return out
    }

    /** getWorstCondition: unbekannte Bedingungen zählen wie exceptional. */
    val SEVERITY = listOf("exceptional", "hail", "lightning-rainy", "lightning", "snowy-rainy", "pouring", "snowy", "rainy",
        "windy-variant", "windy", "fog", "cloudy", "partlycloudy", "clear-night", "sunny")

    fun worst(conds: List<String>): String =
        conds.minByOrNull { c -> SEVERITY.indexOf(c.ifEmpty { "exceptional" }).let { if (it < 0) 0 else it } }?.ifEmpty { null } ?: "exceptional"

    /** computeAverageBearing: Vektormittel der Richtungen, 0–359. */
    fun avgBearing(b: List<Double>): Double {
        var s = 0.0; var c = 0.0
        for (x in b) { s += sin(Math.toRadians(x)); c += cos(Math.toRadians(x)) }
        val deg = Math.toDegrees(atan2(s / b.size, c / b.size))
        return (Math.round((deg + 360) % 360) % 360).toDouble()
    }

    private fun avg(xs: List<Double>) = xs.sum() / xs.size
    private fun r1(v: Double) = Math.round(v * 10) / 10.0

    /** aggregateHourlyForecastData: Gruppen an Vielfachen von [size] Stunden ausgerichtet. [hourOf] liefert die Ortsstunde. */
    fun aggregate(list: List<Fc>, size: Int, hourOf: (Long) -> Int): List<Fc> {
        if (size <= 1) return list
        val out = ArrayList<Fc>()
        var i = 0
        while (i < list.size) {
            val rem = hourOf(list[i].dt) % size
            val steps = if (rem == 0) size else size - rem
            val g = list.subList(i, min(list.size, i + steps))
            i += g.size
            if (g.isEmpty()) continue
            val last = g.last().dt
            val end = last - Math.floorMod(last, 3_600_000L) + 3_599_000L
            fun vals(f: (Fc) -> Double?) = g.mapNotNull(f)
            val temps = vals { it.t }
            out += Fc(
                g.first().dt, end, worst(g.map { it.cond }),
                temps.takeIf { it.isNotEmpty() }?.let { r1(avg(it)) },
                vals { it.tl }.minOrNull(),
                if (g.any { it.pr != null }) g.sumOf { it.pr ?: 0.0 } else null,
                vals { it.pp }.maxOrNull(),
                vals { it.hum }.takeIf { it.isNotEmpty() }?.let { Math.round(avg(it)).toDouble() },
                vals { it.press }.takeIf { it.isNotEmpty() }?.let { Math.round(avg(it)).toDouble() },
                vals { it.ws }.takeIf { it.isNotEmpty() }?.let { avg(it) },
                vals { it.wb }.takeIf { it.isNotEmpty() }?.let { avgBearing(it) },
                vals { it.uv }.maxOrNull(),
                vals { it.at }.takeIf { it.isNotEmpty() }?.let { r1(avg(it)) },
                null,
            )
        }
        return out
    }

    /** computeRowSizing: (rows, min_rows, min_columns) */
    fun rows(card: JSONObject): Triple<Int, Int, Int> {
        val cur = card.optBoolean("show_current", true)
        val fc = card.optBoolean("show_forecast", true)
        val chart = card.optJSONObject("forecast")?.optString("mode") == "chart"
        var rows = 1; var min = 1
        if (cur) {
            rows += 2; min += 2
            val a = card.optJSONObject("current")?.opt("show_attributes")
            if (a != null && a != JSONObject.NULL && a != false && !(a is JSONArray && a.length() == 0) && a != "") rows += 1
        }
        if (fc) { val n = if (chart) 3 else 2; rows += n; min += n }
        return Triple(rows, min, if (cur && fc) 6 else 4)
    }

    /** getMaxPrecipitationForUnit */
    fun maxPrecip(unit: String, hourly: Boolean): Double {
        val mm = if (hourly) 8.0 else 20.0
        return if (unit == "in") r1(mm / 25.4) else mm
    }

    /** wfc-forecast-details computePrecipitationBarHeight, Prozent 0–100. */
    fun barPct(pr: Double, max: Double): Int = when {
        pr < 0.1 -> 0
        pr < 0.2 -> 10
        else -> Math.round(min(pr / (if (max > 0) max else 10.0) * 100, 100.0)).toInt()
    }

    /** hasPrecipitation */
    fun hasPrecip(f: Fc): Boolean = (f.pr ?: 0.0) > 0 || (f.pp ?: 0.0) > 0

    /** formatPrecipitation (toFixed: Punkt als Trenner wie das Original) */
    fun precipText(v: Double, unit: String): String {
        val mm = if (unit == "mm") v else v * 25.4
        if (mm < 0.05) return ""
        return String.format(java.util.Locale.US, if (unit == "in") "%.2f" else "%.1f", v) + " " + unit
    }

    /** computeScaleLimits: Mindestspanne 10°, unten mehr Luft für die Tieflinie und die Balken. */
    fun scaleLimits(temps: List<Double>, lows: List<Double>, hasLow: Boolean): Pair<Int, Int> {
        if (temps.isEmpty()) return 0 to 10
        val dataMin = (if (lows.isEmpty()) temps else lows).minOrNull()!!
        val dataMax = temps.maxOrNull()!!
        val spread = max(dataMax - dataMin, 10.0)
        val top = max(spread * 0.2, 2.0)
        val bottom = max(spread * (if (hasLow) 0.35 else 0.1), if (hasLow) 5.0 else 1.0)
        val lo = floor(dataMin - bottom).toInt()
        var hi = ceil(dataMax + top).toInt()
        if (lo >= hi) hi = lo + 1
        return lo to hi
    }

    /** layoutForecastItems: Spaltenbreite, Abstand, scrollbar. */
    fun layout(width: Float, minItem: Float, n: Int): Triple<Float, Float, Boolean> {
        if (width <= 0 || n <= 0 || minItem <= 0) return Triple(minItem, 0f, false)
        val perView = max(1, floor(width / minItem).toInt())
        val item = floor(width / perView)
        val free = width - n * item
        val gap = if (free > 0 && n > 1) free / (n - 1) else 0f
        return Triple(item, gap, n > perView)
    }

    /** Farbstufen der Temperatur (°C) wie --wfc-temp-*: Position 0..1 zwischen min und max. */
    val TEMP_STOPS = listOf(-10.0 to 0xFF2196F3.toInt(), 0.0 to 0xFF4FB3FF.toInt(), 8.0 to 0xFFFFEB3B.toInt(),
        18.0 to 0xFF4CAF50.toInt(), 26.0 to 0xFFFF9800.toInt(), 34.0 to 0xFFF44336.toInt())

    fun tempStops(min: Double, max: Double, fahrenheit: Boolean): List<Pair<Float, Int>> =
        TEMP_STOPS.map { (c, col) ->
            val v = if (fahrenheit) c * 9 / 5 + 32 else c
            ((v - min) / (max - min)).coerceIn(0.0, 1.0).toFloat() to col
        }.sortedBy { it.first }

    /** getUvIndexColor (gerundeter Wert) */
    fun uvColor(v: Double?): Int {
        if (v == null) return 0xFFFFC107.toInt()
        val i = Math.round(v)
        return when {
            i >= 11 -> 0xFF6B49C8.toInt(); i >= 8 -> 0xFFD8001D.toInt(); i >= 6 -> 0xFFF85900.toInt()
            i >= 3 -> 0xFFF7E400.toInt(); else -> 0xFF289500.toInt()
        }
    }

    /** normalizeWindSpeed → m/s */
    fun windMs(speed: Double, unit: String): Double = speed * when (unit) {
        "km/h", "kmh" -> 1 / 3.6; "mph" -> 0.44704; "kn", "kt", "knot", "knots" -> 0.514444; else -> 1.0
    }

    /** 0 = schwach (≤ 3 m/s), 1 = mittel (≤ 8 m/s), 2 = stark */
    fun windLevel(ms: Double?): Int = when { ms == null || ms <= 3 -> 0; ms <= 8 -> 1; else -> 2 }

    /** Eintrag aus current.show_attributes / secondary_info_attribute */
    class Attr(val name: String?, val entity: String?, val label: String?, val icon: String?)

    val CURRENT_ATTRS = listOf("humidity", "pressure", "wind_speed", "wind_gust_speed", "visibility", "ozone", "uv_index",
        "dew_point", "apparent_temperature", "cloud_coverage")

    private fun attrOf(o: Any?): Attr? = when (o) {
        is String -> o.takeIf { it.isNotEmpty() }?.let { Attr(it, null, null, null) }
        is JSONObject -> {
            fun s(k: String) = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
            Attr(s("name"), s("entity"), s("label"), s("icon")).takeIf { it.name != null || it.entity != null }
        }
        else -> null
    }

    /** getConfiguredAttributes: true = alle, String, Objekt oder Liste aus beidem. */
    fun attributes(v: Any?): List<Attr> = when (v) {
        null, JSONObject.NULL -> emptyList()
        is Boolean -> if (v) CURRENT_ATTRS.map { Attr(it, null, null, null) } else emptyList()
        is JSONArray -> (0 until v.length()).mapNotNull { attrOf(v.opt(it)) }
        else -> listOfNotNull(attrOf(v))
    }

    /** getTemperatureExtrema: Tief/Hoch des ersten Tages, erweitert um die Stunden von heute; null ohne beide Listen. */
    fun extrema(daily: List<Fc>, hourly: List<Fc>, isToday: (Long) -> Boolean): Pair<Double, Double>? {
        if (daily.isEmpty() || hourly.isEmpty()) return null
        var lo = daily[0].tl ?: daily[0].t ?: Double.POSITIVE_INFINITY
        var hi = daily[0].t ?: Double.NEGATIVE_INFINITY
        for (h in hourly) if (isToday(h.dt)) {
            (h.tl ?: h.t)?.let { if (it < lo) lo = it }
            h.t?.let { if (it > hi) hi = it }
        }
        if (lo.isInfinite() || hi.isInfinite()) return null
        return hi to lo
    }

    /** Uhrzeit (Minuten seit Mitternacht) zwischen Aufgang und Untergang? */
    fun isNight(minuteOfDay: Int, rise: Int, set: Int): Boolean = minuteOfDay < rise || minuteOfDay > set

    /** Chart.js splineCurve (tension 0.3): Kontrollpunkte vor und nach dem mittleren Punkt. */
    fun spline(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, t: Float = 0.3f): FloatArray {
        val d01 = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
        val d12 = sqrt((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1))
        var s01 = d01 / (d01 + d12); var s12 = d12 / (d01 + d12)
        if (s01.isNaN()) s01 = 0f; if (s12.isNaN()) s12 = 0f
        val fa = t * s01; val fb = t * s12
        return floatArrayOf(x1 - fa * (x2 - x0), y1 - fa * (y2 - y0), x1 + fb * (x2 - x0), y1 + fb * (y2 - y0))
    }
}

@SuppressLint("ViewConstructor")
internal class WfcView(private val p: Panel, private val card: JSONObject, private val eid: String) : LinearLayout(p.act) {
    private companion object {
        private val ATTR_ICON = mapOf("humidity" to "mdi:water-percent", "pressure" to "mdi:gauge", "wind_speed" to "mdi:weather-windy-variant",
            "wind_gust_speed" to "mdi:weather-windy", "visibility" to "mdi:eye", "ozone" to "mdi:molecule", "uv_index" to "mdi:weather-sunny-alert",
            "dew_point" to "mdi:water-thermometer-outline", "apparent_temperature" to "mdi:thermometer", "cloud_coverage" to "mdi:cloud-outline",
            "precipitation" to "mdi:weather-rainy")

        private val NAMES_EN = mapOf("humidity" to "Humidity", "pressure" to "Pressure", "wind_speed" to "Wind speed",
            "wind_gust_speed" to "Wind gust speed", "visibility" to "Visibility", "ozone" to "Ozone", "uv_index" to "UV index",
            "dew_point" to "Dew point", "apparent_temperature" to "Apparent temperature", "cloud_coverage" to "Cloud coverage",
            "temperature_and_precipitation" to "Forecast")
        private val NAMES_DE = mapOf("humidity" to "Luftfeuchtigkeit", "pressure" to "Druck", "wind_speed" to "Windgeschwindigkeit",
            "wind_gust_speed" to "Windböen", "visibility" to "Sichtweite", "ozone" to "Ozon", "uv_index" to "UV-Index",
            "dew_point" to "Taupunkt", "apparent_temperature" to "Gefühlte Temperatur", "cloud_coverage" to "Bewölkung",
            "temperature_and_precipitation" to "Vorhersage")
    }

    private val ctx: Context = context
    private val cur = card.optJSONObject("current") ?: JSONObject()
    private val fcfg = card.optJSONObject("forecast") ?: JSONObject()
    private val showCurrent = card.optBoolean("show_current", true)
    private val showForecast = card.optBoolean("show_forecast", true)
    private val chart = fcfg.optString("mode") == "chart"
    private val sunTimes = fcfg.optBoolean("show_sun_times", true)
    private val thresholds = fcfg.optBoolean("use_color_thresholds", true)
    private val scrollToSel = fcfg.optBoolean("scroll_to_selected", true)
    private val groupSize = fcfg.optInt("hourly_group_size", 1)
    private val hourlySlots = fcfg.optInt("hourly_slots", 0)
    private val dailySlots = fcfg.optInt("daily_slots", 0)
    private val extra = fcfg.optString("extra_attribute").ifEmpty { null }
    private val showSelector = fcfg.optBoolean("show_attribute_selector", false)
    private val tempEntity = (if (cur.isNull("temperature_entity")) null else cur.optString("temperature_entity").ifEmpty { null })
        ?: card.optString("temperature_entity").ifEmpty { null }
    private val curPrecision = prec(cur, "temperature_precision")
    private val chartPrecision = prec(fcfg, "temperature_precision")
    private val types = card.optString("forecast_types", "both").ifEmpty { "both" }
    private val fa = card.optJSONObject("forecast_action") ?: JSONObject()
    private val fTap = fa.optJSONObject("tap_action") ?: JSONObject().put("action", "toggle-forecast")
    private val fHold = fa.optJSONObject("hold_action") ?: JSONObject().put("action", "select-forecast-attribute")
    private val fDouble = fa.optJSONObject("double_tap_action")
    private val sunId = "sun.sun"

    private var view = if (card.optString("default_forecast") == "hourly") "hourly" else "daily"
    private var dailyType = "daily"
    private var daily: List<WfcMath.Fc> = emptyList()
    private var hourly: List<WfcMath.Fc> = emptyList()
    private var dailyIn = false; private var hourlyIn = false
    private var dailySub = false; private var hourlySub = false
    private var chartAttr = fcfg.optString("default_chart_attribute").ifEmpty { "temperature_and_precipitation" }

    // ------------------------------------------------------------------ Effekte
    private val effects: Set<String>? = when (val e = card.opt("show_condition_effects")) {
        true -> null
        is JSONArray -> (0 until e.length()).map { e.optString(it) }.toSet()
        else -> emptySet()
    }
    private val scene = if (effects == null || effects.isNotEmpty()) CwWeatherScene(this) else null

    override fun dispatchDraw(c: Canvas) {
        scene?.draw(c, C.TEXT)
        super.dispatchDraw(c)
    }

    private fun updateScene() {
        val sc = scene ?: return
        val st = p.state(eid)
        sc.wind = CwWeatherScene.windDrift(st?.attrs?.opt("wind_speed"), st?.attrs?.opt("wind_speed_unit"))
        val e = CwWeatherScene.effectsFor(st?.state, p.state(sunId)?.state == "below_horizon")
        val allow = effects
        sc.effects = if (e == null || allow == null) e else CwWeatherScene.Effects(
            rain = if ("rain" in allow) e.rain else 0, terminal = e.terminal, snow = if ("snow" in allow) e.snow else 0,
            hail = if ("rain" in allow || "snow" in allow) e.hail else 0, clouds = if ("cloud" in allow) e.clouds else 0,
            fog = if ("cloud" in allow) e.fog else 0, stars = if ("moon" in allow || "sky" in allow) e.stars else 0,
            sun = "sun" in allow && e.sun, lightning = "lightning" in allow && e.lightning, gusts = if ("cloud" in allow) e.gusts else 0)
        invalidate()
    }

    // ------------------------------------------------------------------ Ist-Wetter
    private val curBox = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val icon = WeatherIcon(ctx)
    private val mdiIcon = IconView(ctx, 64, false)
    private val iconBox = android.widget.FrameLayout(ctx)
    private val stateTv = text("3xl", 28f, C.TEXT)
    private val nameTv = text("m", 14f, C.DIM)
    private val tempTv = text("3xl", 28f, C.TEXT)
    private val secIcon = IconView(ctx, 20, false)
    private val secTv = text("m", 14f, C.DIM)
    private val attrBox = LinearLayout(ctx).apply { orientation = VERTICAL }
    private var narrow = false

    private fun text(size: String, def: Float, col: Int) = TextView(ctx).apply {
        haFont(size, def); setTextColor(col); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }

    // ------------------------------------------------------------------ Vorhersage
    private val settings = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val settingsLabel = text("xl", 20f, C.TEXT)
    private val settingsBtn = IconView(ctx, 20, false)
    private val strip = Strip()
    private val scroll = object : HorizontalScrollView(ctx) {
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            if (w != ow) post { strip.requestLayout() }
        }
        override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); strip.invalidate() }
    }.apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        setFadingEdgeLength(ctx.dpi(15))
        addView(strip, LayoutParams(WRAP, WRAP))
    }

    init {
        orientation = VERTICAL
        background = cardBg(ctx)
        clipToOutline = true
        val pad = ctx.dpi(16)
        setPadding(pad, pad, pad, pad)
        gravity = Gravity.CENTER_VERTICAL

        if (showCurrent) {
            iconBox.addView(icon, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            iconBox.addView(mdiIcon, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            val ns = LinearLayout(ctx).apply { orientation = VERTICAL; addView(stateTv); addView(nameTv) }
            val sec = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(secIcon, LayoutParams(ctx.dpi(20), ctx.dpi(20)))
                addView(secTv, LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(4) })
            }
            val right = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.END; addView(tempTv, LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END }); addView(sec, LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END }) }
            row.addView(iconBox, LayoutParams(ctx.dpi(64), ctx.dpi(64)).apply { marginEnd = pad })
            row.addView(ns, LayoutParams(0, WRAP, 1f))
            row.addView(right, LayoutParams(WRAP, WRAP))
            curBox.addView(row, LayoutParams(MATCH, WRAP))
            curBox.addView(attrBox, LayoutParams(MATCH, WRAP))
            addView(curBox, LayoutParams(MATCH, WRAP))
            // Aktionen der Karte (Standard more-info) auf dem Ist-Wetter; die Temperatur zeigt auf temperature_entity
            attachActions(curBox, p, card, tempEntity ?: eid, "more-info", defHold = "none")
        }
        if (showForecast) {
            if (chart && showSelector) {
                settings.addView(settingsLabel, LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(8) })
                settingsBtn.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(20f); setColor(over(C.TILE, C.PRIMARY, 0.3f)) }
                settingsBtn.setPadding(ctx.dpi(18), ctx.dpi(9), ctx.dpi(18), ctx.dpi(9))
                settingsBtn.setOnClickListener { pickAttribute(settingsBtn) }
                settings.addView(settingsBtn, LayoutParams(WRAP, WRAP))
                addView(settings, LayoutParams(MATCH, WRAP).apply { if (showCurrent) topMargin = ctx.dpi(12) })
            }
            // Diagramm: der (ggf. leere) Einstellungsblock des Originals bringt einen eigenen Abstand mit
            val top = (if (showCurrent || (chart && showSelector)) 12 else 0) + (if (chart && !showSelector) 12 else 0)
            addView(scroll, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(top) })
        }

        val watch = linkedSetOf(eid, sunId)
        tempEntity?.let { watch += it }
        WfcMath.attributes(cur.opt("show_attributes")).mapNotNullTo(watch) { it.entity }
        secondary()?.entity?.let { watch += it }
        for (w in watch) p.bind(w) {
            if (w == eid) subscribe()
            bindCurrent(); if (w == eid) updateScene()
            if (w == sunId) strip.invalidate()
        }
        bindSettings()
    }

    /** Feste Höhe aus dem Raster: Inhalt in voller Höhe messen und mittig setzen, Überstand oben und unten abschneiden (wie das Original, flex + justify-content: center). */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(measuredWidth, MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        // Container-Abfrage ≤ 375 px: Zustand und Temperatur kleiner
        val n = (w - paddingLeft - paddingRight) / resources.displayMetrics.density <= 375f
        if (n != narrow) { narrow = n; post { applyNarrow() } }
    }

    private fun applyNarrow() {
        for (tv in listOf(stateTv, tempTv)) if (narrow) tv.haFont("xl", 20f) else tv.haFont("3xl", 28f)
    }

    // ------------------------------------------------------------------ Abos
    private fun supports(type: String): Boolean {
        val sf = p.state(eid)?.attrs?.optInt("supported_features", 0) ?: 0
        return sf and (when (type) { "daily" -> 1; "hourly" -> 2; else -> 4 }) != 0
    }

    private fun subscribe() {
        if (!showForecast) return
        val st = p.state(eid) ?: return
        if (st.attrs.optInt("supported_features", 0) and 7 == 0) return
        val wantDaily = types != "hourly"
        val wantHourly = types != "daily"
        dailyType = if (supports("daily")) "daily" else if (supports("twice_daily")) "twice_daily" else ""
        if (!wantDaily && view != "hourly") view = "hourly"
        if (!wantHourly && view == "hourly") view = "daily"
        if (wantDaily && dailyType.isNotEmpty() && !dailySub) {
            dailySub = true
            val t = dailyType
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", t).put("entity_id", eid)) { ev ->
                    var l = WfcMath.parse(ev.optJSONArray("forecast"))
                    if (dailySlots > 0) l = l.take(dailySlots)
                    daily = l; dailyIn = true; dataChanged()
                }
            }
        }
        if (wantHourly && supports("hourly") && !hourlySub) {
            hourlySub = true
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", "hourly").put("entity_id", eid)) { ev ->
                    var l = WfcMath.parse(ev.optJSONArray("forecast"))
                    if (groupSize > 1) l = WfcMath.aggregate(l, groupSize) { t -> Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.HOUR_OF_DAY) }
                    if (hourlySlots > 0) l = l.take(hourlySlots)
                    hourly = l; hourlyIn = true; dataChanged()
                }
            }
        }
    }

    private fun dataChanged() {
        // Ansicht ohne Daten: erst wechseln, wenn beide Abos geantwortet haben
        val both = (!dailySub || dailyIn) && (!hourlySub || hourlyIn)
        if (both) {
            if (view == "hourly" && hourly.isEmpty() && daily.isNotEmpty()) view = "daily"
            else if (view != "hourly" && daily.isEmpty() && hourly.isNotEmpty()) view = "hourly"
        }
        bindCurrent()
        strip.requestLayout(); strip.invalidate()
    }

    private fun current(): List<WfcMath.Fc> = if (view == "hourly") hourly else daily
    private fun curType(): String = if (view == "hourly") "hourly" else dailyType.ifEmpty { "daily" }

    // ------------------------------------------------------------------ Formate
    private fun prec(o: JSONObject, k: String): Int? = if (!o.has(k) || o.isNull(k)) null else o.optInt(k, -1).takeIf { it in 0..2 }

    private fun num(v: Double, precision: Int?): String {
        val nf = NumberFormat.getNumberInstance(I18n.locale)
        if (precision != null) { nf.minimumFractionDigits = precision; nf.maximumFractionDigits = precision } else nf.maximumFractionDigits = 3
        return nf.format(v)
    }

    private fun unit(k: String): String {
        val a = p.state(eid)?.attrs ?: return ""
        return when (k) {
            "temperature", "apparent_temperature", "dew_point" -> a.optString("temperature_unit").ifEmpty { "°C" }
            "precipitation" -> a.optString("precipitation_unit").ifEmpty { "mm" }
            "pressure" -> a.optString("pressure_unit")
            "wind_speed", "wind_gust_speed" -> a.optString("wind_speed_unit")
            "visibility" -> a.optString("visibility_unit")
            "humidity", "cloud_coverage", "precipitation_probability" -> "%"
            "ozone" -> a.optString("ozone_unit")
            else -> ""
        }
    }

    private fun temp(v: Double, precision: Int?, withUnit: Boolean = true) = num(v, precision) + if (withUnit) unit("temperature") else ""

    private fun bearing(d: Double): String {
        val en = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW", "N")[((d + 11.25) / 22.5).toInt() % 16]
        return when { I18n.de -> en.replace('E', 'O'); I18n.lang.startsWith("fr") -> en.replace('W', 'O'); else -> en }
    }

    /** formatEntityAttributeValue des Wetterobjekts (Wind mit Himmelsrichtung, Temperaturen mit Genauigkeit). */
    private fun attrValue(name: String): String? {
        val a = p.state(eid)?.attrs ?: return null
        if (!a.has(name) || a.isNull(name)) return null
        val v = a.optDouble(name, Double.NaN)
        if (v.isNaN()) return a.optString(name)
        return when (name) {
            "apparent_temperature", "dew_point" -> temp(v, curPrecision)
            "wind_speed" -> {
                val s = num(v, null) + " " + unit(name)
                val b = a.optDouble("wind_bearing", Double.NaN)
                if (b.isNaN()) s else "$s (${bearing(b)})"
            }
            "ozone" -> a.optString(name) + " " + unit(name)
            else -> num(v, null).let { n -> when (val u = unit(name)) { "" -> n; "%" -> "$n %"; else -> "$n $u" } }
        }
    }

    /** Wert aus eigener Entität (formatCustomEntityAttributeValue). */
    private fun entityValue(name: String?, id: String): String? {
        val st = p.state(id) ?: return null
        if (name == "apparent_temperature" || name == "dew_point") st.state.toDoubleOrNull()?.let { return temp(it, curPrecision) }
        return Ha.stateText(id, st)
    }

    private fun attrName(name: String): String =
        (if (I18n.de) NAMES_DE[name] else NAMES_EN[name]) ?: name.replaceFirstChar { it.uppercase() }.replace('_', ' ')

    private fun secondary(): WfcMath.Attr? = WfcMath.attributes(cur.opt("secondary_info_attribute")).firstOrNull()

    private fun isToday(t: Long): Boolean {
        val a = Calendar.getInstance(); val b = Calendar.getInstance().apply { timeInMillis = t }
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }

    /** Sonnenauf-/-untergang als Minuten des Tages aus sun.sun (next_rising/next_setting). */
    private fun sunMinutes(): Pair<Int, Int>? {
        val a = p.state(sunId)?.attrs ?: return null
        fun m(k: String) = WfcMath.time(a.optString(k))?.let { t -> Calendar.getInstance().apply { timeInMillis = t + 30_000L }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) } }
        val r = m("next_rising") ?: return null
        val s = m("next_setting") ?: return null
        return r to s
    }

    private fun minuteOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

    private fun nightAt(t: Long): Boolean {
        if (!sunTimes) return false
        val (r, s) = sunMinutes() ?: return false
        return WfcMath.isNight(minuteOf(t), r, s)
    }

    // ------------------------------------------------------------------ Ist-Wetter binden
    private fun bindCurrent() {
        if (!showCurrent) return
        val st = p.state(eid)
        val cond = st?.state ?: ""
        val hasSvg = icon.set(cond, nightAt(System.currentTimeMillis()))
        icon.visibility = if (hasSvg) VISIBLE else GONE
        mdiIcon.visibility = if (hasSvg) GONE else VISIBLE
        if (!hasSvg) mdiIcon.set(Icons.forEntity(eid, st), C.TEXT, false)
        stateTv.text = Ha.stateText(eid, st)
        val nm = card.optString("name").ifEmpty { null } ?: st?.let { Ha.friendly(it, eid) } ?: ""
        nameTv.text = nm
        nameTv.visibility = if (nm.isEmpty()) GONE else VISIBLE
        // Temperatur: eigene Entität vor dem Attribut
        val t = tempEntity?.let { p.state(it)?.state?.toDoubleOrNull() } ?: st?.attrs?.optDouble("temperature", Double.NaN)?.takeIf { !it.isNaN() }
        tempTv.text = t?.let { temp(it, curPrecision) } ?: ""
        tempTv.visibility = if (t == null) GONE else VISIBLE
        val (si, sv) = secondaryInfo()
        secIcon.visibility = if (si == null) GONE else VISIBLE
        si?.let { secIcon.set(it, C.DIM, false) }
        secTv.text = sv ?: ""
        (secTv.parent as View).visibility = if (sv == null) GONE else VISIBLE
        bindAttributes()
    }

    private fun secondaryInfo(): Pair<String?, String?> {
        secondary()?.let { a ->
            if (a.entity != null) {
                entityValue(a.name, a.entity)?.let { v ->
                    val ic = a.icon ?: (if (a.name == null) Icons.forEntity(a.entity, p.state(a.entity)) else null)
                        ?: p.state(a.entity)?.attrs?.optString("icon")?.ifEmpty { null } ?: ATTR_ICON[a.name]
                    return ic to v
                }
            } else if (a.name != null) attrValue(a.name)?.let { return (a.icon ?: ATTR_ICON[a.name]) to it }
        }
        WfcMath.extrema(daily, hourly, ::isToday)?.let { (hi, lo) -> return null to "${temp(hi, curPrecision)} / ${temp(lo, curPrecision)}" }
        hourly.firstOrNull()?.pr?.let { pr -> return ATTR_ICON["precipitation"] to (num(pr, null) + " " + unit("precipitation")) }
        attrValue("humidity")?.let { return ATTR_ICON["humidity"] to it }
        return null to null
    }

    private fun bindAttributes() {
        attrBox.removeAllViews()
        val list = WfcMath.attributes(cur.opt("show_attributes"))
        var first = true
        for (a in list) {
            val value = if (a.entity != null) entityValue(a.name, a.entity) else a.name?.let { attrValue(it) }
            if (value.isNullOrEmpty()) continue
            val ent = a.entity?.let { p.state(it) }
            val ic = a.icon ?: (if (a.entity != null && a.name == null) Icons.forEntity(a.entity, ent) else null) ?: ent?.attrs?.optString("icon")?.ifEmpty { null } ?: ATTR_ICON[a.name]
            val label = a.label ?: a.name?.takeIf { it in WfcMath.CURRENT_ATTRS }?.let { attrName(it) }
                ?: ent?.let { Ha.friendly(it, a.entity!!) } ?: a.name?.let { attrName(it) } ?: ""
            val r = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            r.addView(IconView(ctx, 24, false).apply { set(ic, Theme.color("state-icon-color", 0xFF44739E.toInt()), false) },
                LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginStart = ctx.dpi(8) })
            r.addView(text("m", 14f, C.TEXT).apply { this.text = label }, LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(16) })
            r.addView(text("m", 14f, C.TEXT).apply { this.text = value }, LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(4) })
            attrBox.addView(r, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(if (first) 12 else 4) })
            first = false
        }
    }

    // ------------------------------------------------------------------ Diagramm-Attribut
    private fun chartOptions(): List<String> {
        val l = current()
        return listOf("temperature_and_precipitation") + listOf("apparent_temperature", "humidity", "pressure", "uv_index").filter { k -> l.any { it.attr(k) != null } }
    }

    private fun bindSettings() {
        if (!(chart && showSelector)) return
        settingsLabel.text = attrName(chartAttr)
        settingsBtn.set(if (chartAttr == "temperature_and_precipitation") "mdi:water-thermometer" else ATTR_ICON[chartAttr] ?: "mdi:chart-line",
            C.PRIMARY, false)
    }

    private fun pickAttribute(anchor: View) {
        if (!chart) return
        val opts = chartOptions()
        android.widget.PopupMenu(ctx, anchor).apply {
            opts.forEachIndexed { i, o -> menu.add(0, i, i, attrName(o)).apply { isCheckable = true; isChecked = o == chartAttr } }
            setOnMenuItemClickListener { mi -> chartAttr = opts[mi.itemId]; bindSettings(); strip.invalidate(); true }
            show()
        }
    }

    // ------------------------------------------------------------------ Aktionen der Vorhersage
    private fun forecastAction(a: JSONObject?, fallback: String, index: Int) {
        when (p.actionOf(a, fallback)) {
            "toggle-forecast" -> toggle(current().getOrNull(index))
            "select-forecast-attribute" -> pickAttribute(strip)
            "none" -> {}
            else -> p.run(a, eid, fallback, card)
        }
    }

    private fun toggle(sel: WfcMath.Fc?) {
        val toHourly = view != "hourly"
        if (toHourly && hourly.isEmpty()) return
        if (!toHourly && daily.isEmpty()) return
        view = if (toHourly) "hourly" else "daily"
        strip.requestLayout(); strip.invalidate()
        if (!scrollToSel) return
        scroll.post {
            if (toHourly && sel != null) {
                val day = Calendar.getInstance().apply { timeInMillis = sel.dt }
                val idx = hourly.indexOfFirst { h -> Calendar.getInstance().apply { timeInMillis = h.dt }.let { it.get(Calendar.YEAR) == day.get(Calendar.YEAR) && it.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR) } }
                val i = if (idx >= 0) idx else hourly.size - 1
                scroll.smoothScrollTo((i * strip.step()).roundToInt(), 0)
            } else scroll.scrollTo(0, 0)
        }
    }

    // ------------------------------------------------------------------ Vorhersage zeichnen
    @SuppressLint("ClickableViewAccessibility")
    private inner class Strip : View(ctx) {
        private val dp = resources.displayMetrics.density
        private val TICK = 8f
        private var item = 65 * dp
        private var gap = 0f
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Theme.typeface(400); textAlign = Paint.Align.CENTER }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val icons = HashMap<String, WeatherIcon>()
        private var pressed = -1

        fun step() = item + gap

        private val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { pressed = (e.x / step()).toInt(); return true }
            override fun onSingleTapUp(e: MotionEvent): Boolean { if (p.actionOf(fDouble, "none") == "none") forecastAction(fTap, "toggle-forecast", pressed); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (p.actionOf(fDouble, "none") != "none") forecastAction(fTap, "toggle-forecast", pressed); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { if (p.actionOf(fDouble, "none") != "none") forecastAction(fDouble, "none", pressed); return true }
            override fun onLongPress(e: MotionEvent) { forecastAction(fHold, "select-forecast-attribute", pressed) }
        })

        init { setOnTouchListener { _, e -> gd.onTouchEvent(e); true } }

        private fun fs(name: String, def: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, Theme.fs(name, def), resources.displayMetrics)

        private fun hourlyView() = view == "hourly"
        private fun twoRows(): Boolean = !I18n.is24(ctx) || curType() == "twice_daily"
        private fun timeH() = if (twoRows()) 20 * dp + 2 * dp + fs("s", 12f) * 1.2f else 20 * dp
        private val iconH: Float get() = 40 * dp
        /** Fußzeile nur mit sichtbarem Inhalt (im Original sind leere Einträge ausgeblendet und nehmen keinen Platz). */
        private fun infoH(): Float = if (!current().any { f -> when (extra) {
            "precipitation_probability" -> Math.round(f.pp ?: 0.0) > 0
            "uv_index" -> f.uv != null
            "wind_bearing", "wind_direction" -> f.ws != null || f.wb != null
            else -> false } }) 0f else when (extra) {
            "precipitation_probability" -> fs("s", 12f) * 1.2f
            "uv_index" -> fs("m", 14f) * 1.2f
            "wind_bearing", "wind_direction" -> 35 * dp
            else -> 0f
        }
        private val chartH: Float get() = (130 + max(0f, fs("s", 12f) / dp - 12f)) * dp

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val avail = (scroll.width - scroll.paddingLeft - scroll.paddingRight).toFloat()
            val n = current().size
            val (iw, g, sc) = WfcMath.layout(avail, (if (chart) 55 else 65) * dp, n)
            item = iw; gap = g
            scroll.isHorizontalFadingEdgeEnabled = sc
            val w = if (n == 0) avail.toInt() else ceil(n * item + (n - 1) * gap).toInt()
            val gap4 = 4 * dp
            val h = if (n == 0) 0f else if (chart) timeH() + gap4 + iconH + chartH + infoH().let { if (it > 0) 12 * dp + it else 0f }
            else timeH() + gap4 + iconH + gap4 + 20 * dp + gap4 + 15 * dp + gap4 + infoH()
            setMeasuredDimension(max(w, 0), ceil(h).toInt())
        }

        private fun icon(c: Canvas, cond: String, night: Boolean, cx: Float, top: Float) {
            val size = (36 * dp).toInt()
            val key = "$cond|$night"
            val wi = icons.getOrPut(key) { WeatherIcon(ctx).also { if (!it.set(cond, night)) it.tag = "mdi" } }
            if (wi.tag == "mdi") {
                text.typeface = Mdi.typeface; text.textSize = 36 * dp; text.color = C.TEXT
                c.drawText(Mdi.glyph(Ha.WEATHER_ICON[cond] ?: "weather-cloudy") ?: "", cx, top + 2 * dp + 33 * dp, text)
                text.typeface = Theme.typeface(400)
                return
            }
            if (wi.width != size) wi.layout(0, 0, size, size)
            c.save(); c.translate(cx - size / 2f, top + 2 * dp); wi.draw(c); c.restore()
        }

        private fun hourFmt(t: Long): Pair<String, String?> {
            val d = Date(t)
            return if (I18n.is24(ctx)) SimpleDateFormat("HH", I18n.locale).format(d) to null
            else SimpleDateFormat("h", I18n.locale).format(d) to SimpleDateFormat("a", I18n.locale).format(d)
        }

        private fun timeFmt(t: Long): Pair<String, String?> {
            val d = Date(t)
            return if (I18n.is24(ctx)) SimpleDateFormat("H:mm", I18n.locale).format(d) to null
            else SimpleDateFormat("h:mm", I18n.locale).format(d) to SimpleDateFormat("a", I18n.locale).format(d)
        }

        private fun day(t: Long) = SimpleDateFormat("EEE", I18n.locale).format(Date(t)).let { if (I18n.de) it.removeSuffix(".") else it }

        /** Kopf einer Spalte: Zeit (ggf. zweizeilig) und Symbol; Rückgabe Unterkante. */
        private fun header(c: Canvas, f: WfcMath.Fc, cx: Float, top: Float): Float {
            val type = curType()
            var label: String; var second: String? = null; var col = C.TEXT
            var night = false
            when {
                type == "twice_daily" && f.day != null -> {
                    label = day(f.dt); second = if (f.day) I18n.s(R.string.day) else I18n.s(R.string.night)
                }
                type != "hourly" -> { label = day(f.dt); if (!I18n.is24(ctx)) second = SimpleDateFormat("d", I18n.locale).format(Date(f.dt)) }
                else -> {
                    val sun = if (sunTimes) sunMinutes() else null
                    night = sun != null && WfcMath.isNight(minuteOf(f.dt), sun.first, sun.second)
                    val start = minuteOf(f.dt)
                    val endMin = f.end?.let { minuteOf(it) + (if (it - f.dt >= 86_400_000L) 1440 else 0) } ?: (start - start % 60 + 59)
                    val ev = sun?.let { (r, s) -> when { r in start..endMin -> r to Theme.color("orange-color", 0xFFFF9800.toInt()); s in start..endMin -> s to Theme.color("purple-color", 0xFF926BC7.toInt()); else -> null } }
                    if (ev != null) {
                        val cal = Calendar.getInstance().apply { timeInMillis = f.dt; set(Calendar.HOUR_OF_DAY, ev.first / 60); set(Calendar.MINUTE, ev.first % 60) }
                        val (a, b) = timeFmt(cal.timeInMillis); label = a; second = b; col = ev.second
                    } else { val (a, b) = hourFmt(f.dt); label = a; second = b }
                }
            }
            text.textSize = fs("m", 14f); text.color = col
            val fm = text.fontMetrics
            c.drawText(label, cx, top + 10 * dp - (fm.ascent + fm.descent) / 2, text)
            var y = top + 20 * dp
            if (twoRows()) {
                if (second != null) {
                    text.textSize = fs("s", 12f); text.color = if (col == C.TEXT) C.DIM else col
                    val f2 = text.fontMetrics
                    c.drawText(second, cx, y + 2 * dp + fs("s", 12f) * 0.6f - (f2.ascent + f2.descent) / 2, text)
                }
                y += 2 * dp + fs("s", 12f) * 1.2f
            }
            y += 4 * dp
            icon(c, f.cond, night, cx, y)
            return y + iconH
        }

        /** Tageskennung der Stunden: bleibt am linken Rand stehen, bis die nächste sie wegschiebt. */
        private fun dayPills(c: Canvas, list: List<WfcMath.Fc>) {
            if (!hourlyView()) return
            val starts = ArrayList<Int>()
            var last: String? = null
            list.forEachIndexed { i, f -> val d = day(f.dt); if (d != last) { starts += i; last = d } }
            val sx = scroll.scrollX.toFloat()
            text.textSize = fs("m", 14f)
            for ((k, i) in starts.withIndex()) {
                val x0 = i * step()
                val nextX = if (k + 1 < starts.size) starts[k + 1] * step() - step() else Float.MAX_VALUE
                val x = min(max(x0, sx), max(x0, nextX))
                val label = day(list[i].dt)
                val w = max(20 * dp, text.measureText(label)) + 16 * dp
                val cx = x + item / 2
                fill.color = Theme.color("weather-forecast-card-day-indicator-color", 0xFF056BB8.toInt())
                c.drawRoundRect(RectF(cx - w / 2, 0f, cx + w / 2, 20 * dp), 12 * dp, 12 * dp, fill)
                text.color = Theme.color("weather-forecast-card-day-indicator-text-color", 0xFFFFFFFF.toInt())
                val fm = text.fontMetrics
                c.drawText(label, cx, 10 * dp - (fm.ascent + fm.descent) / 2, text)
            }
        }

        private fun info(c: Canvas, f: WfcMath.Fc, cx: Float, top: Float) {
            when (extra) {
                "precipitation_probability" -> {
                    val pp = Math.round(f.pp ?: 0.0).toInt()
                    if (pp <= 0) return
                    text.textSize = fs("s", 12f); text.color = C.DIM
                    val fm = text.fontMetrics
                    c.drawText(if (pp < 10) "<10%" else "$pp%", cx, top + fs("s", 12f) * 0.6f - (fm.ascent + fm.descent) / 2, text)
                }
                "uv_index" -> {
                    val uv = f.uv ?: return
                    text.textSize = fs("m", 14f); text.color = WfcMath.uvColor(uv)
                    val fm = text.fontMetrics
                    c.drawText(Math.round(uv).toString(), cx, top + fs("m", 14f) * 0.6f - (fm.ascent + fm.descent) / 2, text)
                }
                "wind_bearing", "wind_direction" -> {
                    val k = 35 * dp / 60f
                    val ocx = cx; val ocy = top + 30 * k
                    val ms = f.ws?.let { WfcMath.windMs(it, unit("wind_speed")) }
                    val col = when (WfcMath.windLevel(ms)) {
                        0 -> Theme.color("success-color", 0xFF43A047.toInt()); 1 -> Theme.color("warning-color", 0xFFFFA600.toInt())
                        else -> Theme.color("error-color", 0xFFDB4437.toInt())
                    }
                    line.color = col; line.strokeWidth = 4 * k; line.pathEffect = null
                    c.drawCircle(ocx, ocy, 20 * k, line)
                    f.wb?.let { b0 ->
                        val b = if (extra == "wind_direction") (b0 + 180) % 360 else b0
                        c.save(); c.rotate(b.toFloat(), ocx, ocy)
                        val base = ocy - 20 * k; val tip = base - 20 * k * 0.55f; val sp = 20 * k * 0.45f
                        fill.color = col
                        c.drawPath(Path().apply { moveTo(ocx - sp, base); lineTo(ocx + sp, base); lineTo(ocx, tip); close() }, fill)
                        c.restore()
                    }
                    text.textSize = 16f * 1.4f * k; text.color = C.TEXT; text.typeface = Theme.typeface(600)
                    val fm = text.fontMetrics
                    c.drawText(Math.round(f.ws ?: 0.0).toString(), ocx, ocy - (fm.ascent + fm.descent) / 2, text)
                    text.typeface = Theme.typeface(400)
                }
            }
        }

        override fun onDraw(c: Canvas) {
            val list = current()
            if (list.isEmpty()) return
            if (chart) drawChart(c, list) else drawSimple(c, list)
            dayPills(c, list)
        }

        private fun drawSimple(c: Canvas, list: List<WfcMath.Fc>) {
            val maxP = WfcMath.maxPrecip(unit("precipitation"), hourlyView())
            list.forEachIndexed { i, f ->
                val cx = i * step() + item / 2
                var y = header(c, f, cx, 0f) + 4 * dp
                // Hoch / Tief
                text.textSize = fs("m", 14f)
                val hi = (f.t?.let { "${Math.round(it)}°" } ?: "")
                val lo = f.tl?.let { "/${Math.round(it)}°" } ?: ""
                val wHi = text.measureText(hi); val wLo = text.measureText(lo)
                val fm = text.fontMetrics
                val base = y + 10 * dp - (fm.ascent + fm.descent) / 2
                text.textAlign = Paint.Align.LEFT
                text.color = C.TEXT; c.drawText(hi, cx - (wHi + wLo) / 2, base, text)
                text.color = C.DIM; c.drawText(lo, cx - (wHi + wLo) / 2 + wHi, base, text)
                text.textAlign = Paint.Align.CENTER
                y += 20 * dp + 4 * dp
                // Niederschlag
                if (WfcMath.hasPrecip(f)) {
                    val pr = f.pr ?: 0.0
                    val h = 15 * dp * WfcMath.barPct(pr, maxP) / 100f
                    if (h > 0) {
                        fill.color = 0x662196F3
                        c.drawRoundRect(RectF(cx - 15 * dp, y + 15 * dp - h, cx + 15 * dp, y + 15 * dp), 4 * dp, 4 * dp, fill)
                    }
                    text.textSize = fs("s", 12f); text.typeface = Theme.typeface(500)
                    text.color = Theme.color("blue-color", 0xFF2196F3.toInt())
                    val f2 = text.fontMetrics
                    c.drawText(String.format(java.util.Locale.US, "%.1f", pr), cx, y + 15 * dp - 7 * dp - (f2.ascent + f2.descent) / 2, text)
                    text.typeface = Theme.typeface(400)
                }
                y += 15 * dp + 4 * dp
                info(c, f, cx, y)
            }
        }

        private fun drawChart(c: Canvas, list: List<WfcMath.Fc>) {
            val n = list.size
            var y = 0f
            list.forEachIndexed { i, f -> y = header(c, f, i * step() + item / 2, 0f) }
            val top = y; val bottom = top + chartH
            val fsz = fs("s", 12f)
            val aTop = top + fsz + 10 * dp; val aBot = bottom - (10 * dp + max(0f, fsz - 12 * dp))
            val xs = FloatArray(n) { it * step() + item / 2 }
            // Raster: Linien zwischen den Spalten, gestrichelte Grundlinie
            val grid = (C.TEXT and 0x00FFFFFF) or (0x26 shl 24)
            line.color = grid; line.strokeWidth = 1 * dp; line.shader = null
            line.pathEffect = DashPathEffect(floatArrayOf(4 * dp, 4 * dp), 0f)
            // drawLine kennt mit Hardwarebeschleunigung keine Strichelung, daher als Pfad
            val gp = Path()
            for (k in 1 until n) { val x = k * step() - gap / 2; gp.moveTo(x, aTop); gp.lineTo(x, aBot + TICK * dp) }
            c.drawPath(gp, line)
            line.pathEffect = null
            c.drawLine(0f, aBot, n * step() - gap, aBot, line)
            when (chartAttr) {
                "uv_index" -> bars(c, list.map { Math.round(it.uv ?: 0.0).toDouble() }, xs, aTop, aBot, max(11.0, list.maxOf { Math.round(it.uv ?: 0.0).toDouble() }),
                    list.map { WfcMath.uvColor(it.uv) }, 5 * dp, false) { v -> Math.round(v).toString() }
                "humidity", "pressure", "apparent_temperature" -> attrLine(c, list, xs, aTop, aBot)
                else -> tempChart(c, list, xs, aTop, aBot)
            }
            if (infoH() > 0) list.forEachIndexed { i, f -> info(c, f, xs[i], bottom + 12 * dp) }
        }

        private fun bars(c: Canvas, v: List<Double>, xs: FloatArray, aTop: Float, aBot: Float, maxV: Double, cols: List<Int>, r: Float, below: Boolean, label: (Double) -> String?) {
            val bw = (item + gap) * 0.6f * 0.8f
            text.textSize = fs("s", 12f); text.color = Theme.color("primary-text-color", C.TEXT)
            for (i in v.indices) {
                val x = xs[i]; val value = v[i]
                if (value <= 0) continue
                val h = ((value / maxV) * (aBot - aTop)).toFloat()
                fill.color = cols[i]
                val rect = RectF(x - bw / 2, aBot - h, x + bw / 2, aBot)
                c.drawRoundRect(rect, r, r, fill)
                c.drawRect(rect.left, aBot - min(h, r), rect.right, aBot, fill)
                label(value)?.takeIf { it.isNotEmpty() }?.let { s ->
                    val fm = text.fontMetrics
                    if (below) c.drawText(s, x, aBot + 11 * dp - (fm.ascent + fm.descent) / 2, text)
                    else c.drawText(s, x, aBot - 4 * dp - fm.descent, text)
                }
            }
        }

        private fun path(xs: FloatArray, ys: List<Float?>): Path {
            val p = Path()
            var started = false
            for (i in xs.indices) {
                val y = ys[i] ?: continue
                if (!started) { p.moveTo(xs[i], y); started = true; continue }
                val prevI = (i - 1 downTo 0).firstOrNull { ys[it] != null } ?: continue
                val pp = (prevI - 1 downTo 0).firstOrNull { ys[it] != null }
                val nx = (i + 1 until xs.size).firstOrNull { ys[it] != null }
                val a = WfcMath.spline(pp?.let { xs[it] } ?: xs[prevI], pp?.let { ys[it]!! } ?: ys[prevI]!!, xs[prevI], ys[prevI]!!, xs[i], y)
                val b = WfcMath.spline(xs[prevI], ys[prevI]!!, xs[i], y, nx?.let { xs[it] } ?: xs[i], nx?.let { ys[it]!! } ?: y)
                p.cubicTo(a[2], a[3], b[0], b[1], xs[i], y)
            }
            return p
        }

        private fun series(c: Canvas, xs: FloatArray, ys: List<Float?>, shader: Shader?, color: Int, dashed: Boolean) {
            line.shader = shader; line.color = color; line.strokeWidth = 3 * dp
            line.pathEffect = if (dashed) DashPathEffect(floatArrayOf(4 * dp, 4 * dp), 0f) else null
            c.drawPath(path(xs, ys), line)
            line.pathEffect = null
            fill.shader = shader; fill.color = color
            for (i in xs.indices) ys[i]?.let { c.drawCircle(xs[i], it, 3 * dp, fill) }
            line.shader = null; fill.shader = null
        }

        private fun tempChart(c: Canvas, list: List<WfcMath.Fc>, xs: FloatArray, aTop: Float, aBot: Float) {
            val temps = list.mapNotNull { it.t }
            val hasLow = list.any { it.tl != null }
            val lows = list.mapNotNull { it.tl ?: it.t }
            val (lo, hi) = WfcMath.scaleLimits(temps, lows, hasLow)
            fun y(v: Double) = (aBot - (v - lo) / (hi - lo) * (aBot - aTop)).toFloat()
            // Niederschlag hinter den Linien
            val unitP = unit("precipitation")
            val maxP = max(WfcMath.maxPrecip(unitP, hourlyView()), list.maxOf { it.pr ?: 0.0 })
            bars(c, list.map { it.pr ?: 0.0 }, xs, aTop, aBot, maxP, list.map { 0x662196F3 }, 3 * dp, true) { v -> WfcMath.precipText(v, unitP) }
            val fahrenheit = unit("temperature") == "°F"
            val shader = if (thresholds) {
                val stops = WfcMath.tempStops(lo.toDouble(), hi.toDouble(), fahrenheit)
                LinearGradient(0f, aBot, 0f, aTop, stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
            } else null
            val hiCol = Theme.color("weather-forecast-card-chart-temp-high-line-color", 0xFFFF9800.toInt())
            val loCol = Theme.color("weather-forecast-card-chart-temp-low-line-color", 0xFF2196F3.toInt())
            if (hasLow) series(c, xs, list.map { f -> f.tl?.let { y(it) } }, shader, loCol, thresholds)
            series(c, xs, list.map { f -> f.t?.let { y(it) } }, shader, hiCol, false)
            text.textSize = fs("s", 12f)
            val fm = text.fontMetrics
            list.forEachIndexed { i, f ->
                f.t?.let { v -> text.color = C.TEXT; c.drawText(temp(v, chartPrecision, false) + "°", xs[i], y(v) - 3 * dp - 4 * dp - fm.descent, text) }
                if (hasLow) f.tl?.let { v -> text.color = C.DIM; c.drawText(temp(v, chartPrecision, false) + "°", xs[i], y(v) + 3 * dp + 4 * dp - fm.ascent, text) }
            }
        }

        private fun attrLine(c: Canvas, list: List<WfcMath.Fc>, xs: FloatArray, aTop: Float, aBot: Float) {
            val k = chartAttr
            val vals = list.map { it.attr(k) ?: 0.0 }
            val mx = vals.maxOrNull() ?: 0.0; val mn = vals.minOrNull() ?: 0.0
            val range = (mx - mn).takeIf { it != 0.0 } ?: 1.0
            val top = mx + range * 0.2; val bot = mn - range * 0.1
            fun y(v: Double) = (aBot - (v - bot) / (top - bot) * (aBot - aTop)).toFloat()
            val col = when (k) {
                "humidity" -> Theme.color("blue-color", 0xFF2196F3.toInt())
                "pressure" -> Theme.color("cyan-color", 0xFF00BCD4.toInt())
                else -> 0xFFFF9800.toInt()
            }
            series(c, xs, list.map { f -> f.attr(k)?.let { y(it) } }, null, col, false)
            text.textSize = fs("s", 12f); text.color = C.TEXT
            val fm = text.fontMetrics
            val u = unit(k)
            list.forEachIndexed { i, f ->
                val v = f.attr(k) ?: return@forEachIndexed
                val s = "${if (v == Math.floor(v)) v.toLong().toString() else v.toString()} $u".trim()
                if (s.length > 6 && i % 2 != 0) return@forEachIndexed
                c.drawText(s, xs[i], y(v) - 7 * dp - fm.descent, text)
            }
        }
    }
}
