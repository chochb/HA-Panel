package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

// Kachelfunktionen (HA 2026.11), Ergänzung: bar-gauge, date-set, light-color, temperature-forecast, precipitation-forecast

/** Farbe der Funktion: Option color (Farbname, #hex), sonst Kachelfarbe. */
private fun FeatureCtx.featureColor(): Int = f.optString("color").takeIf { it.isNotEmpty() }?.let { StateColor.named(it) ?: Theme.parse(it) } ?: col()

/** hui-bar-gauge-card-feature: Füllung (Breite = Wert zwischen min und max) in Funktionsfarbe, Rest 20 %; nur Zahlen-Sensoren. */
object BarGaugeFeature : FeatureType {
    override val types = setOf("bar-gauge")
    override val specs = mapOf("bar-gauge" to """["min", "max", "severity", "segments"]""")

    /** HA 2026.12: Farbe nach segments (höchstes from ≤ Wert) bzw. severity (green/yellow/red), sonst Kachelfarbe. */
    internal fun levelColor(f: JSONObject, x: Double): Int? {
        f.optJSONArray("segments")?.let { a ->
            val c = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.has("from") && x >= it.optDouble("from") }
                .maxByOrNull { it.optDouble("from") }?.optString("color")?.ifEmpty { null } ?: return null
            return StateColor.named(c) ?: Theme.parse(c)
        }
        val sev = f.optJSONObject("severity") ?: return null
        val vars = mapOf("green" to ("success-color" to 0xFF43A047.toInt()), "yellow" to ("warning-color" to 0xFFFFA600.toInt()), "red" to ("error-color" to 0xFFDB4437.toInt()))
        val best = vars.keys.filter { sev.has(it) && !sev.optDouble(it).isNaN() && x >= sev.optDouble(it) }.maxByOrNull { sev.optDouble(it) } ?: return null
        return vars.getValue(best).let { Theme.color(it.first, it.second) }
    }

    override fun create(c: FeatureCtx): View? = with(c) {
        if (d != "sensor") return null
        val v = BarGauge(ctx)
        p.bind(id, own) {
            val mn = f.optDouble("min", 0.0); val mx = f.optDouble("max", 100.0)
            val x = st()?.state?.toDoubleOrNull()
            v.frac = if (x == null || mn >= mx) -1f else ((x - mn) / (mx - mn)).toFloat().coerceIn(0f, 1f)
            v.color = x?.let { levelColor(f, it) } ?: col(); v.invalidate()
        }
        v
    }
}

@SuppressLint("ViewConstructor")
class BarGauge(ctx: Context) : View(ctx) {
    var frac = 0f; var color = C.PRIMARY
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF()
    init { HaUi.clipRound(this) { context.dpf(HaUi.RADIUS) } }
    override fun onDraw(c: Canvas) {
        if (frac < 0) return
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        c.save()
        paint.color = color; paint.alpha = 51; c.drawRect(r, paint)
        paint.alpha = 255; c.drawRect(0f, 0f, width * frac, height.toFloat(), paint)
        c.restore()
    }
}

/** hui-date-set-card-feature: Taste „Datum festlegen“ öffnet die Datumsauswahl (input_datetime, date, datetime). */
object DateSetFeature : FeatureType {
    override val types = setOf("date-set")
    override fun create(c: FeatureCtx): View? = with(c) {
        val ok = d in setOf("date", "datetime") || (d == "input_datetime" && a().optBoolean("has_date"))
        if (!ok) return null
        val b = HaUi.button(ctx, null, I18n.s(R.string.date_set)) {
            val s = st() ?: return@button
            val cur = runCatching { java.time.LocalDate.parse(s.state.take(10)) }.getOrNull()
            HaPickers.date(ctx, cur, false) { date ->
                if (date == null) return@date
                when (d) {
                    "input_datetime" -> call("input_datetime.set_datetime", JSONObject().put("date", date.toString()))
                    "date" -> call("date.set_value", JSONObject().put("date", date.toString()))
                    else -> {
                        // datetime: Uhrzeit beibehalten, nur das Datum tauschen (wie HA)
                        val old = runCatching { java.time.OffsetDateTime.parse(s.state) }.getOrNull() ?: java.time.OffsetDateTime.now()
                        val nw = old.atZoneSameInstant(java.time.ZoneId.systemDefault()).withYear(date.year).withMonth(date.monthValue).withDayOfMonth(date.dayOfMonth)
                        call("datetime.set_value", JSONObject().put("datetime", nw.toOffsetDateTime().toString()))
                    }
                }
            }
        }
        p.bind(id, own) { val un = st()?.state in setOf("unavailable", "unknown", null); b.isEnabled = !un; b.alpha = if (un) 0.5f else 1f }
        HaUi.group(ctx, listOf(b))
    }
}

/** hui-light-color-card-feature: Farbton (Regenbogen) und Sättigung als Regler (HA: aufklappbare Achsen, hier nebeneinander). */
object LightColorFeature : FeatureType {
    override val types = setOf("light-color")
    override val specs = mapOf("light-color" to """["controls"]""")
    override fun create(c: FeatureCtx): View? = with(c) {
        if (d != "light") return null
        val modes = a().optJSONArray("supported_color_modes")?.toList() ?: emptyList()
        if (modes.none { it in setOf("hs", "xy", "rgb", "rgbw", "rgbww") }) return null
        val hsOf = { a().optJSONArray("hs_color") }
        val hue = HaSlider(ctx) { fr -> call("light.turn_on", JSONObject().put("hs_color", JSONArray().put((fr * 360).toDouble()).put(hsOf()?.optDouble(1)?.takeIf { it > 10 } ?: 100.0))) }
        hue.gradient = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        val sat = HaSlider(ctx) { fr -> call("light.turn_on", JSONObject().put("hs_color", JSONArray().put(hsOf()?.optDouble(0) ?: 0.0).put((fr * 100).toDouble()))) }
        p.bind(id, own) {
            val hs = hsOf()
            val h = hs?.optDouble(0)?.toFloat() ?: 0f; val s = hs?.optDouble(1)?.toFloat() ?: 0f
            hue.set(h / 360f); sat.set(s / 100f)
            sat.gradient = intArrayOf(Color.WHITE, Color.HSVToColor(floatArrayOf(h, 1f, 1f)))
            val on = Ha.isActive(st()); hue.alpha = if (on) 1f else 0.6f; sat.alpha = hue.alpha
        }
        // controls: hue (Standard), saturation, hue_saturation (beide nebeneinander)
        val ctl = f.optString("controls", "hue")
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            if (ctl != "saturation") addView(hue, LinearLayout.LayoutParams(0, MATCH, 1f))
            if (ctl != "hue") addView(sat, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (ctl == "hue_saturation") marginStart = ctx.dpi(HaUi.GAP) })
        }
    }
}

/**
 * hui-temperature-forecast-card-feature / hui-precipitation-forecast-card-feature (2026.6): Vorhersage über
 * weather/subscribe_forecast; täglich/zweimal täglich als Balken (Temperatur: Tief–Hoch mit Farbverlauf nach Temperatur,
 * Niederschlag: Menge bzw. Wahrscheinlichkeit), stündlich als Linie bzw. Balken; show_labels: Tag/Stunde darunter.
 */
object ForecastFeature : FeatureType {
    override val types = setOf("temperature-forecast", "precipitation-forecast")
    override val specs = mapOf(
        "temperature-forecast" to """["forecast_type", "days_to_show", "hours_to_show", "show_labels", "color"]""",
        "precipitation-forecast" to """["forecast_type", "days_to_show", "hours_to_show", "show_labels", "color", "precipitation_type"]""",
    )
    override fun create(c: FeatureCtx): View? = with(c) {
        if (d != "weather") return null
        val type = f.optString("type")
        val sf = a().optInt("supported_features", 0)
        // WeatherEntityFeature: DAILY 1, HOURLY 2, TWICE_DAILY 4
        val ft = f.optString("forecast_type").ifEmpty { when { sf and 1 != 0 -> "daily"; sf and 2 != 0 -> "hourly"; else -> "twice_daily" } }
        val v = ForecastChart(ctx, type == "temperature-forecast", ft, f) { featureColor() }
        p.subscription { cl ->
            cl.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", ft).put("entity_id", id)) { ev ->
                v.data = ev.optJSONArray("forecast"); v.current = a().optDouble("temperature", Double.NaN); v.postInvalidate()
            }
        }
        v
    }
}

@SuppressLint("ViewConstructor")
class ForecastChart(ctx: Context, private val temp: Boolean, private val ft: String, private val f: JSONObject, private val colorOf: () -> Int) : View(ctx) {
    var data: JSONArray? = null
    var current = Double.NaN
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(10f); textAlign = Paint.Align.CENTER }
    private val labels get() = f.optBoolean("show_labels", false)
    private val prob get() = f.optString("precipitation_type") == "probability"

    /** Temperaturfarbe (°C) – blau kalt, grün mild, orange/rot warm (Annäherung an HA computeTemperatureColor). */
    private fun tempColor(t: Double): Int {
        val stops = listOf(-10.0 to 0xFF3F51B5.toInt(), 0.0 to 0xFF2196F3.toInt(), 10.0 to 0xFF4CAF50.toInt(), 20.0 to 0xFFFFC107.toInt(), 30.0 to 0xFFFF5722.toInt(), 40.0 to 0xFFB71C1C.toInt())
        if (t <= stops.first().first) return stops.first().second
        for (i in 1 until stops.size) if (t <= stops[i].first) {
            val (a0, c0) = stops[i - 1]; val (a1, c1) = stops[i]; val q = ((t - a0) / (a1 - a0)).toFloat()
            return android.animation.ArgbEvaluator().evaluate(q, c0, c1) as Int
        }
        return stops.last().second
    }

    private fun parse(s: String): Long = HaTime.parseMs(s) ?: 0L

    override fun onDraw(c: Canvas) {
        val all = data ?: return
        val hourly = ft == "hourly"
        val n = if (hourly) f.optInt("hours_to_show", 24) else f.optInt("days_to_show", 7) * (if (ft == "twice_daily") 2 else 1)
        val items = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.take(n)
        if (items.isEmpty()) return
        val lh = if (labels) context.dpf(14f) else 0f
        val w = width.toFloat(); val h = height - lh; val top = context.dpf(4f); val ch = h - 2 * top
        val slot = w / items.size
        val bw = (slot - context.dpf(4f)).coerceIn(1f, context.dpf(12f))
        label.color = C.DIM
        if (temp) {
            if (!hourly) {
                var lo = items.minOf { it.optDouble("templow", it.optDouble("temperature")) }; var hi = items.maxOf { it.optDouble("temperature") }
                if (lo == hi) { lo -= 1; hi += 1 }
                fun y(t: Double) = (top + ch - (t - lo) / (hi - lo) * ch).toFloat()
                items.forEachIndexed { i, it ->
                    val t = it.optDouble("temperature"); val tl = it.optDouble("templow", t)
                    val x = slot * i + (slot - bw) / 2; val y1 = y(t); val y2 = maxOf(y(tl), y1 + 1)
                    paint.shader = f.optString("color").takeIf { s -> s.isNotEmpty() }?.let { null } ?: LinearGradient(0f, y1, 0f, y2, tempColor(t), tempColor(tl), Shader.TileMode.CLAMP)
                    if (paint.shader == null) paint.color = colorOf()
                    val r = minOf(bw / 2, (y2 - y1) / 2)
                    c.drawRoundRect(x, y1, x + bw, y2, r, r, paint)
                }
                paint.shader = null
            } else {
                val pts = items.map { it.optDouble("temperature") }
                var lo = pts.min(); var hi = pts.max(); if (lo == hi) { lo -= 1; hi += 1 }
                val path = Path()
                pts.forEachIndexed { i, t -> val x = slot * i + slot / 2; val y = (top + ch - (t - lo) / (hi - lo) * ch).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dpf(2f)
                if (f.optString("color").isNotEmpty()) paint.color = colorOf() else paint.shader = LinearGradient(0f, top, 0f, top + ch, tempColor(hi), tempColor(lo), Shader.TileMode.CLAMP)
                c.drawPath(path, paint); paint.shader = null; paint.style = Paint.Style.FILL
            }
        } else {
            val vals = items.map { if (prob) it.optDouble("precipitation_probability", 0.0) else it.optDouble("precipitation", 0.0) }
            val mx = if (prob) 100.0 else maxOf(vals.max(), 1.0)
            paint.color = f.optString("color").takeIf { it.isNotEmpty() }?.let { colorOf() } ?: (Theme.parse("var(--state-weather-rainy-color, var(--blue-color, #2196f3))") ?: 0xFF2196F3.toInt())
            vals.forEachIndexed { i, v ->
                if (v <= 0) return@forEachIndexed
                val x = slot * i + (slot - bw) / 2; val y = (top + ch - v / mx * ch).toFloat()
                c.drawRoundRect(x, y, x + bw, top + ch, minOf(bw / 2, (top + ch - y) / 2), minOf(bw / 2, (top + ch - y) / 2), paint)
            }
        }
        if (labels) {
            // graph-labels.ts: Stunde { hour numeric, hourCycle Profil }, Tag { weekday narrow }, Ortszeit des Geräts (ab 3.3.2b9)
            val local = java.time.ZoneId.systemDefault()
            val every = if (hourly) maxOf(1, Math.round(items.size / 4.0).toInt()) else 1
            items.forEachIndexed { i, it ->
                if (i % every != 0) return@forEachIndexed
                val t = parse(it.optString("datetime")); if (t == 0L) return@forEachIndexed
                c.drawText(HaTime.format(t, if (hourly) "j" else "EEEEE", local), slot * i + slot / 2, height - context.dpf(3f), label)
            }
        }
    }
}

/**
 * hui-timer-presets-card-feature: Voreinstellungen des Timers (Entitätsoptionen timer.presets, Sekunden) als Tasten
 * bzw. style dropdown als Menü; Tippen startet timer.start mit dieser Dauer. Die Optionen liefert die Integration
 * (hapanel/timer_presets, ab 0.8.14), weil der Display-Benutzer die Entitätsregistry nicht lesen darf.
 */
object TimerPresetsFeature : FeatureType {
    override val types = setOf("timer-presets")
    override val specs = mapOf("timer-presets" to """["style"]""")
    const val KEY = "timer_presets"

    /** Dauer wie HA formatDuration (Intl.DurationFormat, kurz): „5 Min.“, „1 Std., 30 Min.“. */
    fun fmt(sec: Int): String {
        val h = sec / 3600; val m = sec % 3600 / 60; val s = sec % 60
        val parts = ArrayList<android.icu.util.Measure>()
        if (h > 0) parts += android.icu.util.Measure(h, android.icu.util.MeasureUnit.HOUR)
        if (m > 0) parts += android.icu.util.Measure(m, android.icu.util.MeasureUnit.MINUTE)
        if (s > 0 || parts.isEmpty()) parts += android.icu.util.Measure(s, android.icu.util.MeasureUnit.SECOND)
        return android.icu.text.MeasureFormat.getInstance(I18n.locale, android.icu.text.MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.toTypedArray())
    }

    override fun create(c: FeatureCtx): View? = with(c) {
        if (d != "timer") return null
        val cl = p.client ?: return null
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        Prefetch.request(cl, KEY, Prefetch.TTL, { JSONObject().put("type", "hapanel/timer_presets") }) { ok, msg ->
            val arr = if (ok) msg.optJSONObject("result")?.optJSONObject("presets")?.optJSONArray(id) else null
            val presets = (0 until (arr?.length() ?: 0)).map { arr!!.optInt(it) }.filter { it > 0 }
            p.act.runOnUiThread {
                if (presets.isEmpty()) return@runOnUiThread
                box.removeAllViews()
                val start = { sec: Int -> call("timer.start", JSONObject().put("duration", sec)) }
                val v: View = if (f.optString("style") == "dropdown") HaSelectMenu(ctx, I18n.s(R.string.timer_presets)).also { m ->
                    m.set(presets.map { Triple(it.toString(), "mdi:timer-outline", fmt(it)) }, null, "mdi:timer-outline") { start(it.toInt()) }
                } else HaUi.group(ctx, presets.map { sec -> HaUi.button(ctx, null, fmt(sec)) { start(sec) } })
                box.addView(v, LinearLayout.LayoutParams(0, MATCH, 1f))
                box.visibility = View.VISIBLE
                p.bind(id, own) { val un = st()?.state == "unavailable"; v.isEnabled = !un; v.alpha = if (un) 0.5f else 1f }
            }
        }
        box
    }
}
