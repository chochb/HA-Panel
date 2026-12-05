package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** HA-Wettersymbole (ha-weather-icon, viewBox 17x17) als native Pfade. */
class WeatherIcon(ctx: Context) : View(ctx) {
    private var layers: List<Pair<Int, Path>> = emptyList()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = CLOUD_BACK }

    /** false, wenn HA fuer diesen Zustand kein eigenes Symbol hat (dann MDI verwenden). */
    fun set(condition: String, night: Boolean = false): Boolean {
        layers = build(condition, night)
        scaledFor = -1
        invalidate()
        return layers.isNotEmpty()
    }

    private var scaled: List<Pair<Int, Path>> = emptyList()
    private var scaledFor = -1

    override fun onDraw(c: Canvas) {
        if (layers.isEmpty()) return
        val size = minOf(width, height)
        if (scaledFor != size || scaled.size != layers.size) {
            val k = size / 17f
            val m = android.graphics.Matrix().apply { setScale(k, k); postTranslate((width - 17f * k) / 2f, (height - 17f * k) / 2f) }
            scaled = layers.map { (col, p) -> col to Path(p).apply { transform(m) } }
            stroke.strokeWidth = k
            scaledFor = size
        }
        stroke.color = Theme.color("weather-icon-snow-stroke-color", CLOUD_BACK)
        for ((col, p) in scaled) {
            if (col == SNOW) c.drawPath(p, stroke)   // paint-order: Kontur unter der Fuellung
            fill.color = themed(col)
            c.drawPath(p, fill)
        }
    }

    private class L(val color: Int, val d: String) { val path: Path by lazy { SvgPath.parse(d) } }

    companion object {
        const val SUN = 0xFFFDD93C.toInt()
        const val MOON = 0xFFFCF497.toInt()
        const val CLOUD_BACK = 0xFFD4D4D4.toInt()
        const val CLOUD_FRONT = 0xFFF9F9F9.toInt()
        const val RAIN = 0xFF30B3FF.toInt()
        const val SNOW = 0x01000000   // Marker: Fuellung CLOUD_FRONT, Kontur CLOUD_BACK

        /** Farben wie ha-weather-icon: var(--weather-icon-*-color, Standard). */
        fun themed(col: Int): Int = when (col) {
            SUN -> Theme.color("weather-icon-sun-color", SUN)
            MOON -> Theme.color("weather-icon-moon-color", MOON)
            CLOUD_BACK -> Theme.color("weather-icon-cloud-back-color", CLOUD_BACK)
            CLOUD_FRONT -> Theme.color("weather-icon-cloud-front-color", CLOUD_FRONT)
            RAIN -> Theme.color("weather-icon-rain-color", RAIN)
            SNOW -> Theme.color("weather-icon-snow-color", CLOUD_FRONT)
            else -> col
        }

        private val CLOUDY = setOf("partlycloudy", "cloudy", "fog", "windy", "windy-variant", "hail", "rainy",
            "snowy", "snowy-rainy", "pouring", "lightning", "lightning-rainy")
        private val RAINY = setOf("hail", "rainy", "pouring", "lightning-rainy")
        private val WINDY_SET = setOf("windy", "windy-variant")
        /** weatherAttrIcons (HA data/weather.ts). */
        internal val ATTR_ICONS = mapOf("apparent_temperature" to "mdi:thermometer", "cloud_coverage" to "mdi:weather-cloudy",
            "dew_point" to "mdi:thermometer-water", "humidity" to "mdi:water-percent", "wind_bearing" to "mdi:weather-windy",
            "wind_speed" to "mdi:weather-windy", "wind_gust_speed" to "mdi:weather-windy", "pressure" to "mdi:gauge",
            "temperature" to "mdi:thermometer", "uv_index" to "mdi:sun-wireless", "visibility" to "mdi:weather-fog", "precipitation" to "mdi:weather-rainy")
        private val SNOWY = setOf("snowy", "snowy-rainy")
        private val LIGHT = setOf("lightning", "lightning-rainy")

        private fun build(t: String, night: Boolean): List<Pair<Int, Path>> {
            val out = mutableListOf<L>()
            when {
                t == "sunny" -> out += SUNNY
                t == "clear-night" -> out += NIGHT
                t == "partlycloudy" && night -> out += PC_NIGHT
                t == "partlycloudy" -> out += PC_DAY
            }
            if (t in CLOUDY) out += CLOUDS
            if (t in RAINY) out += RAIN_P
            if (t == "pouring") out += POURING
            if (t in WINDY_SET) out += WINDY
            if (t in SNOWY) out += SNOW_P
            if (t in LIGHT) out += LIGHTNING
            return out.map { it.color to it.path }
        }

        private val SUNNY = listOf(
            L(SUN, "m 14.39303,8.4033507 c 0,3.3114723 -2.684145,5.9956173 -5.9956169,5.9956173 -3.3114716,0 -5.9956168,-2.684145 -5.9956168,-5.9956173 0,-3.311471 2.6841452,-5.995617 5.9956168,-5.995617 3.3114719,0 5.9956169,2.684146 5.9956169,5.995617")
        )
        private val NIGHT = listOf(
            L(MOON, "m 13.502891,11.382935 c -1.011285,1.859223 -2.976664,3.121381 -5.2405751,3.121381 -3.289929,0 -5.953329,-2.663833 -5.953329,-5.9537625 0,-2.263911 1.261724,-4.228856 3.120948,-5.240575 -0.452782,0.842738 -0.712753,1.806363 -0.712753,2.832381 0,3.289928 2.663833,5.9533275 5.9533291,5.9533275 1.026017,0 1.989641,-0.259969 2.83238,-0.712752")
        )
        private val PC_NIGHT = listOf(
            L(MOON, "m14.981 4.2112c0 1.9244-1.56 3.4844-3.484 3.4844-1.9244 0-3.4844-1.56-3.4844-3.4844s1.56-3.484 3.4844-3.484c1.924 0 3.484 1.5596 3.484 3.484")
        )
        private val PC_DAY = listOf(
            L(SUN, "m14.981 4.2112c0 1.9244-1.56 3.4844-3.484 3.4844-1.9244 0-3.4844-1.56-3.4844-3.4844s1.56-3.484 3.4844-3.484c1.924 0 3.484 1.5596 3.484 3.484")
        )
        private val CLOUDS = listOf(
            L(CLOUD_BACK, "m3.8863 5.035c-0.54892 0.16898-1.04 0.46637-1.4372 0.8636-0.63077 0.63041-1.0206 1.4933-1.0206 2.455 0 1.9251 1.5589 3.4682 3.4837 3.4682h6.9688c1.9251 0 3.484-1.5981 3.484-3.5232 0-1.9251-1.5589-3.5232-3.484-3.5232h-1.0834c-0.25294-1.6916-1.6986-2.9083-3.4463-2.9083-1.7995 0-3.2805 1.4153-3.465 3.1679"),
            L(CLOUD_FRONT, "m4.1996 7.6995c-0.33902 0.10407-0.64276 0.28787-0.88794 0.5334-0.39017 0.38982-0.63147 0.92322-0.63147 1.5176 0 1.1896 0.96414 2.1431 2.1537 2.1431h4.3071c1.1896 0 2.153-0.98742 2.153-2.1777 0-1.1896-0.96344-2.1777-2.153-2.1777h-0.66992c-0.15593-1.0449-1.0499-1.7974-2.1297-1.7974-1.112 0-2.0274 0.87524-2.1417 1.9586")
        )
        private val RAIN_P = listOf(
            L(RAIN, "m5.2852 14.734c-0.22401 0.24765-0.57115 0.2988-0.77505 0.11395-0.20391-0.1845-0.18732-0.53481 0.036689-0.78281 0.14817-0.16298 0.59126-0.32914 0.87559-0.42369 0.12453-0.04092 0.22684 0.05186 0.19791 0.17956-0.065617 0.2921-0.18732 0.74965-0.33514 0.91299"),
            L(RAIN, "m11.257 14.163c-0.22437 0.24765-0.57115 0.2988-0.77505 0.11395-0.2039-0.1845-0.18768-0.53481 0.03669-0.78281 0.14817-0.16298 0.59126-0.32914 0.8756-0.42369 0.12453-0.04092 0.22684 0.05186 0.19791 0.17956-0.06562 0.2921-0.18732 0.74965-0.33514 0.91299"),
            L(RAIN, "m8.432 15.878c-0.15452 0.17039-0.3937 0.20567-0.53446 0.07867-0.14041-0.12735-0.12876-0.36865 0.025753-0.53975 0.10195-0.11218 0.40711-0.22684 0.60325-0.29175 0.085725-0.02858 0.15628 0.03563 0.13652 0.12382-0.045508 0.20108-0.12912 0.51647-0.23107 0.629"),
            L(RAIN, "m7.9991 14.118c-0.19226 0.21237-0.49001 0.25612-0.66499 0.09737-0.17462-0.15804-0.16051-0.45861 0.03175-0.67098 0.12665-0.14005 0.50729-0.28293 0.75071-0.36336 0.10689-0.03563 0.19473 0.0441 0.17004 0.15346-0.056092 0.25082-0.16051 0.64347-0.28751 0.78352")
        )
        private val POURING = listOf(
            L(RAIN, "m10.648 16.448c-0.19226 0.21449-0.49001 0.25894-0.66499 0.09878-0.17498-0.16016-0.16087-0.4639 0.03175-0.67874 0.12665-0.14146 0.50694-0.2854 0.75071-0.36724 0.10689-0.03563 0.19473 0.0448 0.17004 0.15558-0.05645 0.25365-0.16051 0.65017-0.28751 0.79163"),
            L(RAIN, "m5.9383 16.658c-0.22437 0.25012-0.5715 0.30162-0.77505 0.11501-0.20391-0.18627-0.18768-0.54046 0.036689-0.79093 0.14817-0.1651 0.59126-0.33267 0.87559-0.42827 0.12418-0.04127 0.22648 0.05221 0.19791 0.18168-0.065617 0.29528-0.18732 0.75741-0.33514 0.92251")
        )
        private val WINDY = listOf(
            L(CLOUD_BACK, "m 13.59616,15.30968 c 0,0 -0.09137,-0.0071 -0.250472,-0.0187 -0.158045,-0.01235 -0.381353,-0.02893 -0.64382,-0.05715 -0.262466,-0.02716 -0.564444,-0.06385 -0.877358,-0.124531 -0.156986,-0.03034 -0.315383,-0.06844 -0.473781,-0.111478 -0.157691,-0.04551 -0.313266,-0.09842 -0.463902,-0.161219 l -0.267406,-0.0949 c -0.09984,-0.02646 -0.205669,-0.04904 -0.305153,-0.06738 -0.193322,-0.02716 -0.3838218,-0.03316 -0.5640912,-0.02011 -0.3626556,0.02611 -0.6847417,0.119239 -0.94615,0.226483 -0.2617611,0.108656 -0.4642556,0.230364 -0.600075,0.324203 -0.1358195,0.09419 -0.2049639,0.160514 -0.2049639,0.160514 0,0 0.089958,-0.01623 0.24765,-0.04445 0.1559278,-0.02575 0.3764139,-0.06174 0.6367639,-0.08714 0.2596444,-0.02646 0.5591527,-0.0441 0.8678333,-0.02328 0.076905,0.0035 0.1538111,0.01658 0.2321278,0.02293 0.077611,0.01058 0.1534581,0.02893 0.2314221,0.04022 0.07267,0.01834 0.1397,0.03986 0.213078,0.05644 l 0.238125,0.08925 c 0.09207,0.03281 0.183444,0.07055 0.275872,0.09878 0.09243,0.0261 0.185208,0.05327 0.277636,0.07161 0.184856,0.0388 0.367947,0.06174 0.543983,0.0702 0.353131,0.01905 0.678745,-0.01341 0.951442,-0.06456 0.27305,-0.05292 0.494595,-0.123119 0.646642,-0.181681 0.152047,-0.05785 0.234597,-0.104069 0.234597,-0.104069"),
            L(CLOUD_BACK, "m 4.7519154,13.905801 c 0,0 0.091369,-0.0032 0.2511778,-0.0092 0.1580444,-0.0064 0.3820583,-0.01446 0.6455833,-0.03281 0.2631722,-0.01729 0.5662083,-0.04269 0.8812389,-0.09137 0.1576916,-0.02434 0.3175,-0.05609 0.4776611,-0.09384 0.1591027,-0.03951 0.3167944,-0.08643 0.4699,-0.14358 l 0.2702277,-0.08467 c 0.1008945,-0.02222 0.2074334,-0.04127 0.3072695,-0.05574 0.1943805,-0.01976 0.3848805,-0.0187 0.5651499,0.0014 0.3608917,0.03951 0.67945,0.144639 0.936625,0.261761 0.2575278,0.118534 0.4554364,0.247297 0.5873754,0.346781 0.132291,0.09913 0.198966,0.168275 0.198966,0.168275 0,0 -0.08925,-0.01976 -0.245886,-0.05397 C 9.9423347,14.087088 9.7232597,14.042988 9.4639681,14.00736 9.2057347,13.97173 8.9072848,13.94245 8.5978986,13.95162 c -0.077258,7.06e-4 -0.1541638,0.01058 -0.2328333,0.01411 -0.077964,0.0078 -0.1545166,0.02328 -0.2331861,0.03175 -0.073025,0.01588 -0.1404055,0.03422 -0.2141361,0.04798 l -0.2420055,0.08008 c -0.093486,0.02963 -0.1859139,0.06421 -0.2794,0.0889 C 7.3028516,14.23666 7.2093653,14.2603 7.116232,14.27512 6.9303181,14.30722 6.7465209,14.3231 6.5697792,14.32486 6.2166487,14.33046 5.8924459,14.28605 5.6218654,14.224318 5.3505793,14.161565 5.1318571,14.082895 4.9822793,14.01869 4.8327015,13.95519 4.7519154,13.905801 4.7519154,13.905801")
        )
        private val SNOW_P = listOf(
            L(SNOW, "m 8.4319893,15.348341 c 0,0.257881 -0.209197,0.467079 -0.467078,0.467079 -0.258586,0 -0.46743,-0.209198 -0.46743,-0.467079 0,-0.258233 0.208844,-0.467431 0.46743,-0.467431 0.257881,0 0.467078,0.209198 0.467078,0.467431"),
            L(SNOW, "m 11.263878,14.358553 c 0,0.364067 -0.295275,0.659694 -0.659695,0.659694 -0.364419,0 -0.6596937,-0.295627 -0.6596937,-0.659694 0,-0.364419 0.2952747,-0.659694 0.6596937,-0.659694 0.36442,0 0.659695,0.295275 0.659695,0.659694"),
            L(SNOW, "m 5.3252173,13.69847 c 0,0.364419 -0.295275,0.660047 -0.659695,0.660047 -0.364067,0 -0.659694,-0.295628 -0.659694,-0.660047 0,-0.364067 0.295627,-0.659694 0.659694,-0.659694 0.36442,0 0.659695,0.295627 0.659695,0.659694")
        )
        private val LIGHTNING = listOf(
            L(SUN, "m 9.9252695,10.935875 -1.6483986,2.341014 1.1170184,0.05929 -1.2169864,2.02141 3.0450261,-2.616159 H 9.8864918 L 10.97937,11.294651 10.700323,10.79794 h -0.508706 l -0.2663475,0.137936")
        )
    }
}

/** Wettervorhersage-Karte nach HA-Vorlage (hui-weather-forecast-card). */
@SuppressLint("ViewConstructor")
class WeatherCard(private val p: Panel, private val card: JSONObject, private val autoHeight: Boolean) : LinearLayout(p.act) {
    private val id = card.optString("entity")
    private val showCurrent = card.optBoolean("show_current", true)
    private val showForecast = card.optBoolean("show_forecast", true)
    private val type = card.optString("forecast_type", "daily")
    private val slotsCfg = card.optInt("forecast_slots", 5).coerceIn(1, 12)
    private val round = card.optBoolean("round_temperature", false)
    private val secondary = card.optString("secondary_info_attribute").ifEmpty { null }

    private val content = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val iconBox = FrameLayout(context)
    private val icon = WeatherIcon(context)
    private val mdiIcon = IconView(context, 64, false)
    private val info = LinearLayout(context).apply { orientation = HORIZONTAL }
    private val nameState = LinearLayout(context).apply { orientation = VERTICAL }
    private val state = text(28f, C.TEXT)
    private val name = text(14f, C.DIM)
    private val tempAttr = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.END }
    private val temp = TempView(context)
    private val attr = text(14f, C.DIM)
    private val forecast = SpaceAroundRow(context)
    private val forecastScroll = android.widget.HorizontalScrollView(context).apply {
        isFillViewport = true
        // HA 2026.11: scrollbar-width none, Ränder über mask-image (16 px) ausgeblendet
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(context.dpi(16))
        overScrollMode = OVER_SCROLL_NEVER
        scrollBarStyle = SCROLLBARS_OUTSIDE_OVERLAY
        isScrollbarFadingEnabled = false
        addView(forecast, android.widget.FrameLayout.LayoutParams(WRAP, WRAP))
    }
    private var fc: JSONArray? = null
    private var nameBlank = false
    private var widthCls = ""; private var short = false

    /** CSS line-height als Faktor der Schriftgröße: Textzeile (ohne Font-Padding) per Rand auf die Zeilenhöhe bringen. */
    private fun lh(tv: TextView, factor: Float): LayoutParams {
        val fm = tv.paint.fontMetricsInt
        val m = Math.round((tv.textSize * factor - (fm.descent - fm.ascent)) / 2f)
        return LayoutParams(WRAP, WRAP).apply { topMargin = m; bottomMargin = m }
    }

    private fun text(sp: Float, col: Int) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp); setTextColor(col); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false; setLineSpacing(0f, 1f)
    }

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL
        background = cardBg(context)
        setPadding(0, context.dpi(16), 0, context.dpi(16))
        iconBox.addView(icon, FrameLayout.LayoutParams(MATCH, MATCH))
        iconBox.addView(mdiIcon, FrameLayout.LayoutParams(MATCH, MATCH))
        nameState.addView(state); nameState.addView(name)
        tempAttr.addView(temp, LayoutParams(WRAP, WRAP))
        tempAttr.addView(attr, LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END })
        info.addView(nameState, LayoutParams(0, WRAP, 1f))
        info.addView(tempAttr, LayoutParams(WRAP, WRAP))
        content.addView(iconBox, LayoutParams(context.dpi(64), context.dpi(64)))
        content.addView(info, LayoutParams(0, WRAP, 1f))
        content.setPadding(context.dpi(16), 0, context.dpi(16), 0)
        if (showCurrent) addView(content, LayoutParams(MATCH, WRAP))
        forecast.setPadding(context.dpi(16), 0, context.dpi(16), context.dpi(6))
        if (showForecast) addView(forecastScroll, LayoutParams(MATCH, WRAP))
        p.bind(id) { bindCurrent() }
        if (showForecast || secondary == null) {
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", type).put("entity_id", id)) { ev ->
                    fc = ev.optJSONArray("forecast")
                    bindCurrent(); bindForecast()
                }
            }
        }

    }

    private fun num(v: Double, maxDec: Int = 1): String {
        if (round) return Math.round(v).toString()
        val s = String.format(I18n.locale, "%.${maxDec}f", v)
        return if (s.contains(',')) s.trimEnd('0').trimEnd(',') else s
    }

    private fun unit() = p.state(id)?.attrs?.optString("temperature_unit")?.ifEmpty { null } ?: "°C"

    private fun bindCurrent() {
        if (!showCurrent) return
        val st = p.state(id)
        val cond = st?.state ?: ""
        val hasSvg = icon.set(cond)
        icon.visibility = if (hasSvg) VISIBLE else GONE
        mdiIcon.visibility = if (hasSvg) GONE else VISIBLE
        if (!hasSvg) mdiIcon.set(Icons.forEntity(id, st), C.TEXT, false)
        state.text = Ha.stateText(id, st)
        // HA formatEntityName: ein gesetzter Name gilt auch leer (" " blendet die Zeile aus)
        val nm = Ha.cardName(card, "name", st, id) ?: id
        name.text = nm.trim()
        nameBlank = nm.isBlank()
        name.visibility = if (nameBlank || widthCls.startsWith("very")) GONE else VISIBLE
        val t = st?.attrs?.optDouble("temperature", Double.NaN) ?: Double.NaN
        temp.set(if (t.isNaN()) "" else num(t), if (t.isNaN()) "" else unit())
        attr.text = attribute(st)
    }

    /** getWindBearingText mit deutschen Richtungen wie HA (ui.card.weather.cardinal_direction). */
    private fun bearing(b: Any): String {
        val d = (b as? Number)?.toDouble() ?: b.toString().toDoubleOrNull() ?: return b.toString()
        val en = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW", "N")[((d + 11.25) / 22.5).toInt() % 16]
        return when { I18n.de -> en.replace('E', 'O'); I18n.lang.startsWith("fr") -> en.replace('W', 'O'); else -> en }
    }

    /** Wie HA: secondary_info_attribute, sonst Hoch/Tief von heute, sonst Niederschlag oder Feuchte. */
    private fun attribute(st: EntityState?): CharSequence {
        val a = st?.attrs ?: return ""
        if (secondary != null) {
            val v = a.opt(secondary) ?: return ""
            val u = when (secondary) {
                "humidity", "cloud_coverage" -> "%"
                "temperature", "apparent_temperature", "dew_point" -> unit()
                "wind_gust_speed" -> a.optString("wind_speed_unit").ifEmpty { null }
                else -> a.optString(secondary + "_unit").ifEmpty { null }
            }
            var txt = if (v is Number) num(v.toDouble()) + (u?.let { " $it" } ?: "") else v.toString()
            // wie getWind: Geschwindigkeit mit Himmelsrichtung aus wind_bearing
            if (secondary == "wind_speed") a.opt("wind_bearing")?.takeIf { it != JSONObject.NULL }?.let { b -> txt += " (" + bearing(b) + ")" }
            // weatherAttrIcons: Symbol vor dem Wert
            return WeatherIcon.ATTR_ICONS[secondary]?.let { iconText(it, txt) } ?: txt
        }
        // HA nO/H: Hoch/Tief und Niederschlag nur aus der angezeigten Vorhersage (show_forecast, forecast_slots)
        val f = fc?.takeIf { showForecast }?.let { all -> org.json.JSONArray().apply { for (i in 0 until minOf(slotsCfg, all.length())) put(all.opt(i)) } }
        if (f != null && f.length() > 0) {
            val today = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
            var hi: Double? = null; var lo: Double? = null
            for (i in 0 until f.length()) {
                val o = f.optJSONObject(i) ?: continue
                val d = parse(o.optString("datetime")) ?: continue
                if (Calendar.getInstance().apply { time = d }.get(Calendar.DAY_OF_MONTH) != today) break
                val t = o.optDouble("temperature", Double.NaN)
                if (!t.isNaN() && (hi == null || t > hi)) hi = t
                val tl = o.optDouble("templow", Double.NaN)
                if (!tl.isNaN() && (lo == null || tl < lo)) lo = tl
                if (tl.isNaN() && !t.isNaN() && (lo == null || t < lo)) lo = t
            }
            if (hi != null || lo != null) {
                val u = unit()
                return listOfNotNull(hi?.let { num(it) + " " + u }, lo?.let { num(it) + " " + u }).joinToString(" / ")
            }
            val pr = f.optJSONObject(0)?.optDouble("precipitation", Double.NaN) ?: Double.NaN
            if (!pr.isNaN()) return iconText("mdi:weather-rainy", num(pr) + " " + (a.optString("precipitation_unit").ifEmpty { "mm" }))
        }
        if (a.has("humidity")) return iconText("mdi:water-percent", num(a.optDouble("humidity")) + " %")
        return ""
    }

    private fun iconText(icon: String, s: String): CharSequence {
        val g = Mdi.glyph(icon) ?: return s
        return android.text.SpannableStringBuilder().apply {
            append(g, MdiSpan(context, 20f), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" "); append(s)
        }
    }

    private fun parse(s: String) = try {
        if (s.length > 19) SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(s.replace(Regex("\\.\\d+"), ""))
        else SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(s)
    } catch (e: Exception) { null }

    private fun dayKey(d: java.util.Date) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)

    /** HA 2026.x: scrollbare Vorhersage, Stunden/Halbtage nach Tagen gruppiert (hoch) bzw. mit Tageslabel (kurz). */
    private fun bindForecast() {
        if (!showForecast) return
        forecast.removeAllViews()
        val f = fc ?: return
        val hourly = type == "hourly"; val twice = type == "twice_daily"
        val grouped = !short && (hourly || twice)
        val inline = short && (hourly || twice)
        // formatTime wie HA (Intl, hour: numeric): „0:00“ statt „00:00“; 12-h-Sprachen mit am/pm
        val tf = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a", I18n.locale)
        // Wochentag kurz ohne Punkt („Do“ wie HA)
        val wf = object : SimpleDateFormat("EEE", I18n.locale) {
            override fun format(d: java.util.Date, sb: StringBuffer, fp: java.text.FieldPosition): StringBuffer {
                val r = super.format(d, StringBuffer(), fp).toString().removeSuffix(".")
                return sb.append(r)
            }
        }
        val iconDp = if (short) 32 else 40
        val iconPad = if (short) 4 else 6
        val today = dayKey(java.util.Date())
        var prevKey: String? = null
        var lastHeaderKey: String? = null
        for (i in 0 until minOf(slotsCfg, f.length())) {
            val o = f.optJSONObject(i) ?: continue
            val d = parse(o.optString("datetime"))
            val key = d?.let { dayKey(it) }
            val t = o.optDouble("temperature", Double.NaN); val tl = o.optDouble("templow", Double.NaN)
            // HA _renderInlineDayGroupLabel: beim ersten Eintrag und bei Tageswechsel, nur nicht für heute
            if (inline && d != null && key != prevKey && key != today) {
                forecast.addView(item().apply {
                    val tv = text(12f, C.DIM).apply { text = wf.format(d); setTypeface(typeface, android.graphics.Typeface.BOLD) }
                    addView(tv, lh(tv, 1f))
                })
            }
            prevKey = key
            if (t.isNaN() && tl.isNaN()) continue
            val slot = item()
            if (grouped) {
                val h = text(12f, C.DIM).apply {
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    minHeight = context.dpi(16)
                    if (d != null && key != lastHeaderKey) { text = wf.format(d); lastHeaderKey = key }
                }
                slot.addView(h, LayoutParams(WRAP, context.dpi(16)))
            }
            val label = when {
                twice -> if (o.optBoolean("is_daytime", true)) I18n.s(R.string.day) else I18n.s(R.string.night)
                hourly -> d?.let { tf.format(it) } ?: ""
                else -> d?.let { wf.format(it) } ?: ""
            }
            text(12f, C.DIM).apply { text = label }.let { slot.addView(it, lh(it, 1f)) }
            val cond = o.optString("condition")
            if (cond.isNotEmpty()) {
                val box = android.widget.FrameLayout(context).apply { setPadding(0, context.dpi(iconPad), 0, context.dpi(iconPad)) }
                val wi = WeatherIcon(context)
                val night = o.has("is_daytime") && !o.optBoolean("is_daytime")
                if (wi.set(cond, night)) box.addView(wi, android.widget.FrameLayout.LayoutParams(context.dpi(iconDp), context.dpi(iconDp)))
                else box.addView(IconView(context, iconDp, false).apply {
                    set("mdi:" + (Ha.WEATHER_ICON[cond] ?: "weather-partly-cloudy"), C.TEXT, false) },
                    android.widget.FrameLayout.LayoutParams(context.dpi(iconDp), context.dpi(iconDp)))
                slot.addView(box)
            }
            // .forecast .temp: line-height 1 (Zeilen 12 + 4 + Symbol + 4 + 16 wie HA)
            text(16f, C.TEXT).apply { text = if (t.isNaN()) "—" else num(t) + "°" }.let { slot.addView(it, lh(it, 1f)) }
            val lowTxt = if (!tl.isNaN()) num(tl) + "°" else if (hourly) "" else "—"
            if (lowTxt.isNotEmpty()) text(16f, C.DIM).apply { text = lowTxt }.let { slot.addView(it, lh(it, 1f)) }
            forecast.addView(slot)
        }
    }

    /** forecast-item: Spalte, min. 48 dp breit, 8 dp Innenabstand seitlich, 4 dp Abstand zwischen den Zeilen. */
    private fun item() = LinearLayout(context).apply {
        orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        // CSS: min-width 48 + padding 0 8 (content-box) = mindestens 64 breit
        minimumWidth = context.dpi(64)
        setPadding(context.dpi(8), 0, context.dpi(8), 0)
        showDividers = SHOW_DIVIDER_MIDDLE
        dividerDrawable = android.graphics.drawable.GradientDrawable().apply { setSize(1, context.dpi(4)); setColor(0) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec) / resources.displayMetrics.density
        val h = MeasureSpec.getSize(heightMeasureSpec) / resources.displayMetrics.density
        val wc = when { w < 180 -> "very-very-narrow"; w < 300 -> "very-narrow"; w < 375 -> "narrow"; else -> "" }
        val sh = autoHeight || MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY || h < 235
        if (wc != widthCls || sh != short) { widthCls = wc; short = sh; applyClasses(); bindForecast() }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun applyClasses() {
        val narrow = widthCls.isNotEmpty()
        val vn = widthCls.startsWith("very")
        val vvn = widthCls == "very-very-narrow"
        val iconDp = when { vvn || short -> 48; narrow -> 52; else -> 64 }
        (iconBox.layoutParams as LayoutParams).apply {
            width = context.dpi(iconDp); height = context.dpi(iconDp)
            // margin-right 16 (marginEnd allein wird hier vor dem Messen nicht aufgelöst)
            marginEnd = if (vvn) 0 else context.dpi(16); rightMargin = marginEnd
        }
        mdiIcon.setTextSize(TypedValue.COMPLEX_UNIT_DIP, iconDp.toFloat())
        val big = when { narrow -> 20f; short -> 24f; else -> 28f }
        state.setTextSize(TypedValue.COMPLEX_UNIT_DIP, big)
        // --ha-line-height-condensed (1.2) für Zustand und Name
        state.layoutParams = lh(state, 1.2f); name.layoutParams = lh(name, 1.2f); attr.layoutParams = lh(attr, 1.2f).apply { gravity = Gravity.END }
        temp.configure(big, if (narrow) 16f else 24f, if (narrow) 16 else 24)
        name.visibility = if (vn || nameBlank) GONE else VISIBLE
        attr.visibility = if (vn) GONE else VISIBLE
        info.orientation = if (vn) VERTICAL else HORIZONTAL
        (nameState.layoutParams as LayoutParams).apply {
            if (vn) { width = WRAP; weight = 0f } else { width = 0; weight = 1f }
        }
        nameState.setPadding(0, 0, if (vn) 0 else context.dpi(12), 0)
        info.gravity = if (vvn) Gravity.CENTER_HORIZONTAL else Gravity.START
        info.setPadding(0, if (vvn) context.dpi(4) else 0, 0, 0)
        content.orientation = if (vvn) VERTICAL else HORIZONTAL
        content.gravity = if (vvn) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        (info.layoutParams as LayoutParams).apply { if (vvn) { width = WRAP; weight = 0f } else { width = 0; weight = 1f } }
        (forecastScroll.layoutParams as? LayoutParams)?.topMargin =
            if (!showCurrent) 0 else context.dpi(if (vvn) 8 else if (short) 12 else 16)
    }

    /** Temperatur mit hochgestellter Einheit (HA: span absolut, top 1px, rechter Rand reserviert). */
    private class TempView(ctx: Context) : View(ctx) {
        private val pv = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT }
        private val pu = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT }
        private var value = ""; private var unit = ""; private var marginDp = 24
        fun set(v: String, u: String) { value = v; unit = u; requestLayout(); invalidate() }
        fun configure(sp: Float, unitSp: Float, margin: Int) {
            val d = resources.displayMetrics.density
            pv.textSize = sp * d; pu.textSize = unitSp * d; marginDp = margin; requestLayout(); invalidate()
        }
        override fun onMeasure(w: Int, h: Int) {
            val d = resources.displayMetrics.density
            // Breite: Zahl + Leerzeichen + rechter Rand wie HA; Hoehe: line-height condensed (1.2)
            val width = pv.measureText("$value ") + marginDp * d
            setMeasuredDimension(width.toInt(), (pv.textSize * 1.2f).toInt())
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val fm = pv.fontMetrics
            val lh = pv.textSize * 1.2f
            val base = (lh - (fm.descent - fm.ascent)) / 2f - fm.ascent
            c.drawText(value, 0f, base, pv)
            val x = pv.measureText("$value ")
            val fu = pu.fontMetrics
            c.drawText(unit, x, 1f * d + (pu.textSize * 1.2f - (fu.descent - fu.ascent)) / 2f - fu.ascent, pu)
        }
    }
}

/** Span fuer ein MDI-Symbol im Fliesstext. */
class MdiSpan(ctx: Context, private val sizeDp: Float) : android.text.style.MetricAffectingSpan() {
    private val px = sizeDp * ctx.resources.displayMetrics.density
    override fun updateDrawState(tp: android.text.TextPaint) { tp.typeface = Mdi.typeface; tp.textSize = px }
    override fun updateMeasureState(tp: android.text.TextPaint) { tp.typeface = Mdi.typeface; tp.textSize = px }
}

/** Zeile wie CSS flex + justify-content: space-around; breiter als der Platz: scrollbar (HorizontalScrollView). */
class SpaceAroundRow(ctx: Context) : ViewGroup(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var total = 0; var h = 0
        val us = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(us, us)
            total += c.measuredWidth; h = maxOf(h, c.measuredHeight)
        }
        total += paddingLeft + paddingRight
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) maxOf(total, MeasureSpec.getSize(widthMeasureSpec)) else total
        setMeasuredDimension(w, h + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val n = childCount
        if (n == 0) return
        var used = 0
        for (i in 0 until n) used += getChildAt(i).measuredWidth
        val free = maxOf(0, (r - l) - paddingLeft - paddingRight - used)
        val gap = free.toFloat() / n
        var x = paddingLeft + gap / 2f
        for (i in 0 until n) {
            val c = getChildAt(i)
            val cx = x.toInt()
            c.layout(cx, paddingTop, cx + c.measuredWidth, paddingTop + c.measuredHeight)
            x += c.measuredWidth + gap
        }
    }
}
