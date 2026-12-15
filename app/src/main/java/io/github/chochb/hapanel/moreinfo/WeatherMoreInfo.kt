package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Detailansicht Wetter nach HA-Vorlage (more-info-weather). */
object WeatherMoreInfo {
    private val ICON_COLOR: Int get() = StateColor.ICON   // --state-icon-color
    private val TYPE_LABEL: Map<String, String> get() = mapOf("daily" to I18n.s(R.string.daily), "hourly" to I18n.s(R.string.hourly), "twice_daily" to I18n.s(R.string.twice_daily))
    private val DIRS = arrayOf("N", "NNO", "NO", "ONO", "O", "OSO", "SO", "SSO", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")

    fun build(p: Panel, id: String, own: MutableList<() -> Unit>): View {
        val ctx = p.act
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Kopf: Symbol, Zustand + "vor x", Temperatur + Hoch/Tief
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val iconBox = FrameLayout(ctx)
        val wIcon = WeatherIcon(ctx)
        val mIcon = IconView(ctx, 64, false)
        iconBox.addView(wIcon, FrameLayout.LayoutParams(MATCH, MATCH)); iconBox.addView(mIcon, FrameLayout.LayoutParams(MATCH, MATCH))
        content.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(64), ctx.dpi(64)).apply { marginEnd = ctx.dpi(16) })
        val nameState = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, ctx.dpi(12), 0) }
        val state = text(ctx, 28f, C.TEXT)
        val ago = text(ctx, 14f, C.DIM)
        nameState.addView(state); nameState.addView(ago)
        content.addView(nameState, LinearLayout.LayoutParams(0, WRAP, 1f))
        val tempAttr = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val temp = text(ctx, 28f, C.TEXT)
        val attr = text(ctx, 14f, C.DIM)
        tempAttr.addView(temp, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END })
        tempAttr.addView(attr, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END })
        content.addView(tempAttr)
        root.addView(content, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.dpi(16) })

        // Attributzeilen (32 dp hoch)
        val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(rows)

        // Vorhersage: Ueberschrift, Reiter, scrollbare Liste
        val section = text(ctx, 16.8f, C.TEXT).apply { text = "Vorhersage:" }
        root.addView(section, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(16); bottomMargin = ctx.dpi(8) })
        val tabs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(tabs, LinearLayout.LayoutParams(MATCH, ctx.dpi(48)))
        val list = SpaceAroundRow(ctx).apply { setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(6)) }
        val scroll = HorizontalScrollView(ctx).apply {
            isFillViewport = true; isHorizontalScrollBarEnabled = true; isScrollbarFadingEnabled = false
            isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(ctx.dpi(20)); overScrollMode = View.OVER_SCROLL_NEVER
            addView(list, FrameLayout.LayoutParams(WRAP, WRAP))
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP))
        val attribution = text(ctx, 14f, C.DIM).apply { gravity = Gravity.CENTER; maxLines = 3 }
        root.addView(attribution, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(16) })

        var forecast: JSONArray? = null
        var fcType: String? = null
        var subId = -1
        var supported = emptyList<String>()

        fun bindHeader() {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            val cond = st?.state ?: ""
            val svg = wIcon.set(cond)
            wIcon.visibility = if (svg) View.VISIBLE else View.GONE
            mIcon.visibility = if (svg) View.GONE else View.VISIBLE
            if (!svg) mIcon.set(Icons.forEntity(id, st), C.TEXT, false)
            state.text = Ha.stateText(id, st)
            ago.text = relative(st?.lc ?: 0.0)
            val unit = a.optString("temperature_unit").ifEmpty { "°C" }
            val t = a.optDouble("temperature", Double.NaN)
            temp.text = if (t.isNaN()) "" else android.text.SpannableStringBuilder(num(t) + " ").apply {
                val s = length
                append(unit)
                setSpan(android.text.style.AbsoluteSizeSpan(24, true), s, length, 0)
                setSpan(android.text.style.SuperscriptSpan(), s, length, 0)
            }
            attr.text = highLow(forecast, unit) ?: when {
                forecast?.optJSONObject(0)?.has("precipitation") == true ->
                    "☔ " + num(forecast!!.optJSONObject(0).optDouble("precipitation")) + " " + a.optString("precipitation_unit").ifEmpty { "mm" }
                a.has("humidity") -> num(a.optDouble("humidity")) + " %"
                else -> ""
            }
            rows.removeAllViews()
            fun row(icon: String, label: String, value: String) {
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(IconView(ctx, 24, false).apply { set(icon, ICON_COLOR, false) },
                    LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginStart = ctx.dpi(8) })
                r.addView(text(ctx, 14f, C.TEXT).apply { text = label }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(24) })
                r.addView(text(ctx, 14f, C.TEXT).apply { text = value })
                rows.addView(r, LinearLayout.LayoutParams(MATCH, ctx.dpi(32)))
            }
            fun withUnit(k: String, u: String?) = num(a.optDouble(k)) + (u?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: "")
            if (a.has("pressure") && !a.isNull("pressure")) row("mdi:gauge", I18n.s(R.string.pressure), withUnit("pressure", a.optString("pressure_unit")))
            if (a.has("humidity") && !a.isNull("humidity")) row("mdi:water-percent", I18n.s(R.string.humidity), withUnit("humidity", "%"))
            if (a.has("wind_speed") && !a.isNull("wind_speed")) {
                val dir = wind(a.opt("wind_bearing"))
                row("mdi:weather-windy", I18n.s(R.string.wind_speed), withUnit("wind_speed", a.optString("wind_speed_unit")) + (dir?.let { " ($it)" } ?: ""))
            }
            if (a.has("visibility") && !a.isNull("visibility")) row("mdi:eye", I18n.s(R.string.visibility), withUnit("visibility", a.optString("visibility_unit")))
            attribution.text = a.optString("attribution")
            attribution.visibility = if (attribution.text.isEmpty()) View.GONE else View.VISIBLE
        }

        fun bindForecast() {
            list.removeAllViews()
            val f = forecast ?: return
            val hourly = fcType == "hourly"; val twice = fcType == "twice_daily"
            val withHeader = hourly || twice
            val tf = SimpleDateFormat("HH:mm", I18n.locale)
            val wf = SimpleDateFormat("EEE", I18n.locale)
            var lastDay: String? = null
            for (i in 0 until f.length()) {
                val o = f.optJSONObject(i) ?: continue
                val t = o.optDouble("temperature", Double.NaN); val tl = o.optDouble("templow", Double.NaN)
                if (t.isNaN() && tl.isNaN()) continue
                val d = parse(o.optString("datetime"))
                val day = d?.let { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it) }
                val item = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                }
                if (withHeader) {
                    // Tageskopf ueber dem ersten Eintrag eines Tages (HA: forecast-day-header)
                    item.addView(text(ctx, 14f, C.TEXT).apply {
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        text = if (day != null && day != lastDay) wf.format(d!!) else ""
                    }, LinearLayout.LayoutParams(WRAP, ctx.dpi(22)))
                }
                lastDay = day
                val label = when {
                    twice -> if (o.optBoolean("is_daytime", true)) I18n.s(R.string.day) else I18n.s(R.string.night)
                    hourly -> d?.let { tf.format(it) } ?: ""
                    else -> d?.let { wf.format(it) } ?: ""
                }
                item.addView(text(ctx, 14f, if (withHeader) C.DIM else C.TEXT).apply { text = label }, wrap())
                val cond = o.optString("condition")
                if (cond.isNotEmpty()) {
                    val box = FrameLayout(ctx).apply { setPadding(0, ctx.dpi(4), 0, ctx.dpi(4)) }
                    val wi = WeatherIcon(ctx)
                    val night = o.has("is_daytime") && !o.optBoolean("is_daytime")
                    if (wi.set(cond, night)) box.addView(wi, FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                    else box.addView(IconView(ctx, 40, false).apply { set("mdi:" + (Ha.WEATHER_ICON[cond] ?: "weather-partly-cloudy"), C.TEXT, false) },
                        FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                    item.addView(box, wrap())
                }
                item.addView(text(ctx, 16f, C.TEXT).apply { text = if (t.isNaN()) "—" else num(t) + "°" },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(4); bottomMargin = ctx.dpi(4) })
                if (!tl.isNaN()) item.addView(text(ctx, 14f, C.DIM).apply { text = num(tl) + "°" }, wrap())
                list.addView(item)
            }
        }

        fun subscribe(type: String) {
            val c = p.client ?: return
            if (subId >= 0) c.unsubscribe(subId)
            fcType = type; forecast = null
            bindForecast()
            subId = c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", type).put("entity_id", id)) { ev ->
                forecast = ev.optJSONArray("forecast")
                bindHeader(); bindForecast()
            }
        }

        fun bindTabs() {
            tabs.removeAllViews()
            tabs.visibility = if (supported.size > 1) View.VISIBLE else View.GONE
            for (t in supported) {
                val active = t == fcType
                val tab = text(ctx, 14f, if (active) C.PRIMARY else C.DIM).apply {
                    text = TYPE_LABEL[t] ?: t; gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    background = if (active) underline(ctx) else null
                    isClickable = true
                    setOnClickListener { if (t != fcType) { subscribe(t); bindTabs() } }
                }
                tabs.addView(tab, LinearLayout.LayoutParams(0, MATCH, 1f))
            }
        }

        p.bind(id, own) {
            val sf = p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0
            val sup = listOfNotNull(if (sf and 1 != 0) "daily" else null, if (sf and 2 != 0) "hourly" else null, if (sf and 4 != 0) "twice_daily" else null)
            if (sup != supported) {
                supported = sup
                section.visibility = if (sup.isEmpty()) View.GONE else View.VISIBLE
                scroll.visibility = section.visibility
                if (sup.isNotEmpty() && fcType !in sup) subscribe(sup[0])
                bindTabs()
            }
            bindHeader()
        }
        own += { if (subId >= 0) p.client?.unsubscribe(subId) }
        return root
    }

    private fun underline(ctx: Context) = android.graphics.drawable.LayerDrawable(arrayOf(
        GradientDrawable().apply { setColor(C.PRIMARY) })).apply {
        setLayerInset(0, 0, 0, 0, 0)
        setLayerGravity(0, Gravity.BOTTOM)
        setLayerHeight(0, ctx.dpi(2))
    }

    private fun iconText(ctx: Context, icon: String, s: String): CharSequence {
        val g = Mdi.glyph(icon) ?: return s
        return android.text.SpannableStringBuilder().apply {
            append(g, MdiSpan(ctx, 20f), android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE); append(" "); append(s)
        }
    }

    // Spalten der Vorhersage: Kinder ausdruecklich WRAP. LinearLayout(VERTICAL) gibt sonst MATCH_PARENT vor;
    // bei WRAP-Breite zaehlt dann nur die Temperatur (eigene WRAP-Params) und Tag, Symbol, Tiefstwert werden
    // auf deren Breite gezwungen ("…", halbe Symbole, "-0,…").
    private fun wrap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { gravity = Gravity.CENTER_HORIZONTAL }

    private fun text(ctx: Context, sp: Float, col: Int) = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp); setTextColor(col); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }

    private fun num(v: Double): String = NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 2 }.format(v)

    private fun wind(b: Any?): String? = when (b) {
        is Number -> DIRS[((b.toDouble() % 360 + 360) % 360 / 22.5 + 0.5).toInt() % 16]
        is String -> b.ifEmpty { null }
        else -> null
    }

    /** Wie HA: Hoch/Tief aller Eintraege von heute. */
    private fun highLow(f: JSONArray?, unit: String): String? {
        if (f == null || f.length() == 0) return null
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        var hi: Double? = null; var lo: Double? = null
        for (i in 0 until f.length()) {
            val o = f.optJSONObject(i) ?: continue
            val d = parse(o.optString("datetime")) ?: continue
            if (SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d) != today) break
            val t = o.optDouble("temperature", Double.NaN); val tl = o.optDouble("templow", Double.NaN)
            if (!t.isNaN() && (hi == null || t > hi)) hi = t
            if (!tl.isNaN() && (lo == null || tl < lo)) lo = tl
            if (tl.isNaN() && !t.isNaN() && (lo == null || t < lo)) lo = t
        }
        if (hi == null && lo == null) return null
        return listOfNotNull(hi?.let { num(it) + " " + unit }, lo?.let { num(it) + " " + unit }).joinToString(" / ")
    }

    fun parseIso(s: String): Date? = parse(s)

    // ab 3.3.2b8 (Int#50): wie new Date() im Frontend auch „2026-12-16 00:00:00“ (Leerzeichen statt T, ohne Zone = Ortszeit),
    // z. B. Waste Collection Schedule mit device_class timestamp per customize
    private fun parse(s0: String): Date? = try {
        val s = if (s0.length >= 19 && s0[10] == ' ' && s0[4] == '-') s0.substring(0, 10) + "T" + s0.substring(11) else s0
        if (s.length > 19) SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(s.replace(Regex("\\.\\d+"), ""))
        else SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).parse(s)
    } catch (e: Exception) { null }

    /** HA ha-relative-time (de), grosser Anfangsbuchstabe. */
    fun relative(epochSec: Double): String {
        if (epochSec <= 0) return ""
        val s = (System.currentTimeMillis() / 1000.0 - epochSec).toLong().coerceAtLeast(0)
        return when {
            s < 60 -> I18n.plural(R.plurals.ago_seconds, s.toInt())
            s < 3600 -> I18n.plural(R.plurals.ago_minutes, (s / 60).toInt())
            s < 86400 -> I18n.plural(R.plurals.ago_hours, (s / 3600).toInt())
            s < 2 * 86400 -> I18n.s(R.string.yesterday)
            else -> I18n.plural(R.plurals.ago_days, (s / 86400).toInt())
        }
    }
}
