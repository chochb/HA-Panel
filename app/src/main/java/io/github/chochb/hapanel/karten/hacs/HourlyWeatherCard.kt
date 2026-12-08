package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Stundenleiste (custom:hourly-weather, decompil3d/lovelace-hourly-weather, ab 2.48b6, HA-Panel#15).
 * Aufbau wie die Karte: Titel, darunter ein Farbband aus `num_segments` Stunden (gleiche Bedingungen hintereinander
 * zu einem Block mit Beschriftung bzw. Symbol zusammengefasst), darunter Achse alle `label_spacing` Stunden mit
 * Uhrzeit, Temperatur und optional Wind / Niederschlag. Farben wie die Vorgaben der Karte, `colors` überschreibt.
 */
object HourlyWeatherCard : CardType {
    override val types = setOf("custom:hourly-weather")

    override val specs = mapOf(
        "custom:hourly-weather" to """
            {
              "keys": ["entity", "name", "num_segments", "offset", "label_spacing", "icons", "colors", "hide_hours",
                       "hide_temperatures", "hide_bar", "show_wind", "show_precipitation_amounts",
                       "show_precipitation_probability", "show_date", "round_temperatures", "forecast_type", "tap_action"],
              "partial": {
                "show_wind": {"en": "Wind is shown as speed and direction text, without barbs", "de": "Wind als Geschwindigkeit und Richtung als Text, ohne Pfeile"}
              },
              "superfluous": ["language", "hold_action", "double_tap_action", "dark_mode", "segment_width"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").takeIf { it.startsWith("weather.") } ?: return null
        return HourlyView(p, card, id)
    }

    /** Vorgaben der Karte (DEFAULTS in hourly-weather.ts). */
    private val COLORS = mapOf(
        "clear-night" to "#111111", "cloudy" to "#777777", "fog" to "#777777", "hail" to "#2b5174",
        "lightning" to "#44739d", "lightning-rainy" to "#47546b", "partlycloudy" to "#b3dbff", "pouring" to "#44739d",
        "rainy" to "#6e99c3", "snowy" to "#ffffff", "snowy-rainy" to "#cccccc", "sunny" to "#90cbff",
        "windy" to "#90cbff", "windy-variant" to "#90cbff", "exceptional" to "#ff9d00",
    )

    internal fun color(card: JSONObject, cond: String): Int {
        val own = card.optJSONObject("colors")?.optString(cond)?.takeIf { it.isNotEmpty() }
        return own?.let { Theme.parse(it) } ?: Color.parseColor(COLORS[cond] ?: "#777777")
    }

    /** Helligkeit der Blockfarbe → Schrift schwarz/weiß wie die Karte (YIQ). */
    internal fun onColor(c: Int): Int {
        val yiq = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
        return if (yiq >= 128) Color.BLACK else Color.WHITE
    }

    @SuppressLint("ViewConstructor")
    private class HourlyView(private val p: Panel, private val card: JSONObject, private val eid: String) : LinearLayout(p.act) {
        private val segs = card.optInt("num_segments", 12).coerceIn(1, 48)
        private val offset = card.optInt("offset", 0).coerceAtLeast(0)
        private val spacing = card.optInt("label_spacing", 2).coerceIn(1, 24)
        private val title = TextView(context).apply { setTextColor(C.TEXT); haFont("l", 18f, "medium", 500) }
        private val bar = BarView()
        private var fc: JSONArray? = null

        init {
            orientation = VERTICAL
            background = cardBg(context)
            val pad = context.dpi(16)
            setPadding(pad, pad, pad, pad)
            addView(title, LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dpi(8) })
            addView(bar, LayoutParams(MATCH, WRAP))
            val tap = card.optJSONObject("tap_action")
            if (p.actionOf(tap, "more-info") != "none") { isClickable = true; setOnClickListener { p.run(tap, eid, "more-info") } }
            p.bind(eid) { bindTitle() }
            val type = card.optString("forecast_type", "hourly").ifEmpty { "hourly" }
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", type).put("entity_id", eid)) { ev ->
                    fc = ev.optJSONArray("forecast"); bar.rebuild()
                }
            }
        }

        private fun bindTitle() {
            val st = p.state(eid)
            val name = if (card.has("name")) card.optString("name") else st?.let { Ha.friendly(it, eid) } ?: eid
            title.text = name
            title.visibility = if (name.isEmpty()) GONE else VISIBLE
        }

        private fun label(cond: String): String = Registry.translateState(eid, cond, "") ?: if (I18n.de) Ha.COND[cond] ?: cond else cond

        private fun parse(s: String): Date? = try {
            java.time.OffsetDateTime.parse(s).toInstant().let { Date.from(it) }
        } catch (e: Exception) { null }

        /** Windrichtung als Himmelsrichtung wie die Wetterkarte (Weather.kt). */
        private fun bearing(b: Any): String {
            val d = (b as? Number)?.toDouble() ?: b.toString().toDoubleOrNull() ?: return b.toString()
            val en = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW", "N")[((d + 11.25) / 22.5).toInt() % 16]
            return when { I18n.de -> en.replace('E', 'O'); I18n.lang.startsWith("fr") -> en.replace('W', 'O'); else -> en }
        }

        /** Ein Block gleicher Bedingung: Start, Länge in Segmenten. */
        private data class Block(val cond: String, val start: Int, val len: Int)

        private inner class BarView : View(context) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.dpi(14).toFloat() }
            private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.dpi(12).toFloat() }
            private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Mdi.typeface; textSize = context.dpi(20).toFloat() }
            private val line = Paint().apply { strokeWidth = context.dpi(1).toFloat() }
            private var hours: List<JSONObject> = emptyList()
            private var blocks: List<Block> = emptyList()
            private val hideBar = card.optBoolean("hide_bar")
            private val hideHours = card.optBoolean("hide_hours")
            private val hideTemps = card.optBoolean("hide_temperatures")
            private val wind = card.optBoolean("show_wind")
            private val amount = card.optBoolean("show_precipitation_amounts")
            private val prob = card.optBoolean("show_precipitation_probability")
            private val showDate = card.optBoolean("show_date")
            private val roundT = card.optBoolean("round_temperatures")
            private val icons = card.optBoolean("icons")
            private val barH = context.dpi(30)
            private val lineH = context.dpi(18)

            /** ab 2.49b2: no forecast after 15 s (e.g. entity without hourly forecast) → "no data" instead of loading. */
            private var gaveUp = false
            init { postDelayed({ gaveUp = true; invalidate() }, 15_000) }

            fun rebuild() {
                gaveUp = true
                val a = fc ?: JSONArray()
                hours = (offset until minOf(a.length(), offset + segs)).mapNotNull { a.optJSONObject(it) }
                val out = ArrayList<Block>()
                hours.forEachIndexed { i, h ->
                    val c = h.optString("condition")
                    val last = out.lastOrNull()
                    if (last != null && last.cond == c) out[out.size - 1] = last.copy(len = last.len + 1) else out += Block(c, i, 1)
                }
                blocks = out
                requestLayout(); invalidate()
            }

            private fun axisLines(): Int = (if (hideHours) 0 else 1) + (if (showDate) 1 else 0) + (if (hideTemps) 0 else 1) +
                (if (wind) 1 else 0) + (if (amount || prob) 1 else 0)

            override fun onMeasure(w: Int, h: Int) {
                val height = (if (hideBar) 0 else barH + context.dpi(6)) + axisLines() * lineH + context.dpi(4)
                setMeasuredDimension(MeasureSpec.getSize(w), if (hours.isEmpty()) context.dpi(40) else height)
            }

            private fun fmtTemp(v: Double): String = if (roundT) "${v.roundToInt()}°" else String.format(I18n.locale, "%.1f°", v).replace(Regex("[.,]0°$"), "°")

            override fun onDraw(c: Canvas) {
                val w = width.toFloat()
                if (hours.isEmpty()) {
                    txt.color = C.DIM
                    c.drawText(I18n.s(if (gaveUp) R.string.history_none else R.string.history_loading), 0f, context.dpi(24).toFloat(), txt); return
                }
                val seg = w / hours.size
                val r = context.dpi(6).toFloat()
                var y = 0f
                if (!hideBar) {
                    for (b in blocks) {
                        val col = color(card, b.cond)
                        fill.color = col
                        val rect = RectF(b.start * seg, 0f, (b.start + b.len) * seg, barH.toFloat())
                        c.drawRect(rect, fill)
                        val lbl = if (icons) (Mdi.glyph("mdi:" + (Ha.WEATHER_ICON[b.cond] ?: "weather-cloudy")) ?: label(b.cond)) else label(b.cond)
                        val pt = if (icons && lbl != label(b.cond)) icon else txt
                        pt.color = onColor(col)
                        val tw = pt.measureText(lbl)
                        if (tw <= rect.width() - context.dpi(4)) {
                            val fm = pt.fontMetrics
                            c.drawText(lbl, rect.centerX() - tw / 2, rect.centerY() - (fm.ascent + fm.descent) / 2, pt)
                        }
                    }
                    // abgerundete Enden des Bands wie border-radius der Karte
                    fill.color = C.TILE; fill.style = Paint.Style.STROKE; fill.strokeWidth = r
                    c.drawRoundRect(RectF(-r / 2, -r / 2, w + r / 2, barH + r / 2), r * 1.5f, r * 1.5f, fill)
                    fill.style = Paint.Style.FILL
                    y = barH + context.dpi(6).toFloat()
                }
                val hf = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h a", I18n.locale)
                val df = SimpleDateFormat("EEE", I18n.locale)
                line.color = C.DIM
                for (i in hours.indices step spacing) {
                    val h = hours[i]
                    val x = i * seg + seg / 2
                    var ly = y
                    fun row(s: String, pt: Paint, col: Int) {
                        ly += lineH
                        if (s.isEmpty()) return
                        pt.color = col
                        val tw = pt.measureText(s)
                        c.drawText(s, (x - tw / 2).coerceIn(0f, w - tw), ly - context.dpi(4), pt)
                    }
                    if (!hideBar) c.drawLine(x, y - context.dpi(6), x, y - context.dpi(1), line)
                    val d = parse(h.optString("datetime"))
                    if (!hideHours) row(d?.let { hf.format(it) } ?: "", small, C.DIM)
                    if (showDate) row(d?.let { df.format(it) } ?: "", small, C.DIM)
                    if (!hideTemps) row(h.optDouble("temperature").takeIf { !it.isNaN() }?.let { fmtTemp(it) } ?: "", txt, C.TEXT)
                    if (wind) row(h.optDouble("wind_speed").takeIf { !it.isNaN() }?.let { ws ->
                        val unit = p.state(eid)?.attrs?.optString("wind_speed_unit").orEmpty()
                        val dir = h.opt("wind_bearing")?.let { bearing(it) }.orEmpty()
                        "${ws.roundToInt()} $unit $dir".trim()
                    } ?: "", small, C.DIM)
                    if (amount || prob) {
                        val parts = ArrayList<String>()
                        if (amount) h.optDouble("precipitation").takeIf { !it.isNaN() && it > 0 }?.let { mm ->
                            parts += "${String.format(I18n.locale, "%.1f", mm)} ${p.state(eid)?.attrs?.optString("precipitation_unit").orEmpty()}".trim()
                        }
                        if (prob) h.optDouble("precipitation_probability").takeIf { !it.isNaN() }?.let { parts += "${it.roundToInt()} %" }
                        row(parts.joinToString(" "), small, C.DIM)
                    }
                }
            }
        }
    }
}
