package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.icu.text.SimpleDateFormat
import android.view.View
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * Analoguhr wie hui-clock-card-analog: Zifferblatt (Striche, Zahlen, römisch, aufrecht),
 * Rand, Teilung (keine/Viertel/Stunden/Minuten), Sekundenzeiger fließend oder springend,
 * Datum im Zifferblatt. Maße als Anteil der Uhrgröße (100/160/220 dp) wie die CSS-Vorlage.
 */
@SuppressLint("ViewConstructor")
class AnalogClock(ctx: Context, card: JSONObject, private val tz: String?, private val datePattern: String?) : View(ctx) {
    private val sizeKey = card.optString("clock_size")
    private val sizeDp = when (sizeKey) { "medium" -> 160; "large" -> 220; else -> 100 }
    private val face = card.optString("face_style")
    private val numbers = face.split('_').contains("numbers")
    private val roman = face.split('_').contains("roman")
    private val upright = face.split('_').contains("upright")
    private val showNumbers = (numbers || roman) && face != "markers"
    private val border = card.optBoolean("border")
    private val ticks = card.optString("ticks").ifEmpty { "hour" }
    private val seconds = card.optBoolean("show_seconds")
    private val tick = card.optString("seconds_motion") == "tick"
    private val longDate = (card.opt("date_format") as? String)?.let { it == "long" || it == "full" }
        ?: card.optJSONArray("date_format").toList().any { it == "month-long" || it == "weekday-long" }
    private val zone: TimeZone = tz?.let { TimeZone.getTimeZone(it) } ?: TimeZone.getDefault()
    private val dateFmt = datePattern?.let { SimpleDateFormat(it, I18n.locale).apply { timeZone = android.icu.util.TimeZone.getTimeZone(zone.id) } }

    private val dp = ctx.resources.displayMetrics.density
    private val sp = ctx.resources.displayMetrics.scaledDensity
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C.TEXT; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = (sizeDp * dp).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); postInvalidate() }

    // Zifferblatt (Rand, Teilung, Zahlen, Datum) als Bild zwischenspeichern; je Bild nur noch die Zeiger zeichnen.
    private var dial: Bitmap? = null
    /** ab 2.54 (HP-119/120): Farbe von Zeigern, Teilung und Zahlen (Schoner auf Fotos), null = Theme-Text; mit Schatten. */
    var ink: Int? = null
        set(v) { if (field != v) { field = v; dial?.recycle(); dial = null; invalidate() } }
    var halo: Int = 0
        set(v) { if (field != v) { field = v; dial?.recycle(); dial = null; invalidate() } }
    private fun ink() = ink ?: C.TEXT
    private fun shade(pt: Paint) { if (halo != 0) pt.setShadowLayer(3 * dp, 0f, dp, halo) else pt.clearShadowLayer() }
    private var dialDate: String? = null
    private var dateMinute = -1
    private var dateText: String? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { dial?.recycle(); dial = null }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); dial?.recycle(); dial = null }

    override fun onDraw(c: Canvas) {
        // Zifferblatt immer in fester Größe (HA --clock-size), mittig; ist die Karte schmaler, wird es wie in HA beschnitten
        val s = sizeDp * dp
        if (width <= 0) return
        c.save(); c.translate((width - s) / 2f, (height - s) / 2f)
        drawFace(c, s)
        c.restore()
    }

    private fun drawFace(c: Canvas, s: Float) {
        val cx = s / 2; val cy = s / 2
        val cal = Calendar.getInstance(zone)
        val ms = cal.get(Calendar.MILLISECOND)
        val sec = cal.get(Calendar.SECOND) + ms / 1000f
        val min = cal.get(Calendar.MINUTE) + sec / 60f
        val hour = cal.get(Calendar.HOUR) + min / 60f

        val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        if (m != dateMinute) { dateMinute = m; dateText = dateFmt?.format(cal.time) }
        if (dial == null || dialDate != dateText) {
            dial?.recycle()
            dial = Bitmap.createBitmap(s.toInt().coerceAtLeast(1), s.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { drawDial(Canvas(it), s) }
            dialDate = dateText
        }
        dial?.let { c.drawBitmap(it, 0f, 0f, null) }

        // Reihenfolge wie HA: Stunde, Sekunde, Minute, Mittelpunkt.
        shade(p)
        hand(c, cx, cy, hour * 30f, s * 0.25f, 4 * dp, ink())
        if (seconds) {
            val sv = if (tick) cal.get(Calendar.SECOND).toFloat() else sec
            hand(c, cx, cy, sv * 6f, s * 0.42f, 2 * dp, SECOND_COLOR)
        }
        hand(c, cx, cy, min * 6f, s * 0.35f, 3 * dp, (ink() and 0x00FFFFFF) or (230 shl 24))
        p.color = ink()
        c.drawCircle(cx, cy, 4 * dp, p)
        p.clearShadowLayer()

        // Nächstes Bild: fließend 10 Bilder/s, sonst zur nächsten vollen Sekunde. Auf feste Zeitpunkte
        // gerastert, damit mehrere Uhren in dasselbe Bild fallen; außerhalb des Bildschirms nur jede Sekunde prüfen.
        // ab 3.3.9b6: fließend auf das Raster von IdleAnim (fällt mit Wettersymbolen/Wellen/Schoner-Wetter ins selbe
        // Bild), unter dem Schoner nur jede Sekunde
        if (isAttachedToWindow) {
            val now = System.currentTimeMillis()
            val visible = getGlobalVisibleRect(android.graphics.Rect()) && !IdleAnim.covered(this)
            if (seconds && !tick && visible) postInvalidateDelayed(IdleAnim.delayToGrid(100.0))
            else postInvalidateDelayed((1000L - now % 1000L).coerceAtLeast(16))
        }
    }

    private fun drawDial(c: Canvas, s: Float) {
        val cx = s / 2; val cy = s / 2
        if (border) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dp; p.color = Theme.color("divider-color", 0x33FFFFFF)
            c.drawCircle(cx, cy, cx - dp, p)
        }
        p.style = Paint.Style.FILL
        text.color = ink(); shade(text); shade(p)

        // Teilung: Striche ab Rand nach innen, Zahlen darunter.
        val count = when (ticks) { "quarter" -> 4; "minute" -> 60; "none" -> 0; else -> 12 }
        text.textSize = when (sizeKey) { "medium" -> 14f; "large" -> 16f; else -> 12f } * sp
        for (i in 0 until count) {
            val deg = i * 360f / count
            val isHour = count != 60 || i % 5 == 0
            val len = s * if (isHour) (if (showNumbers) 0.03f else 0.07f) else (if (showNumbers) 0.015f else 0.04f)
            val w = if (isHour) 2 * dp else 1 * dp
            p.color = ink(); p.alpha = if (isHour) 204 else 128
            c.save(); c.rotate(deg, cx, cy)
            // mit Rand (border 2px) beginnen die Striche wie in HA innerhalb des Rings (Bezug: Innenkante)
            val y0 = if (border) 2 * dp else 0f
            c.drawRoundRect(cx - w / 2, y0, cx + w / 2, y0 + len, dp, dp, p)
            if (isHour && showNumbers) {
                val n = when (count) { 4 -> listOf(12, 3, 6, 9)[i]; 60 -> ((i / 5 + 11) % 12) + 1; else -> ((i + 11) % 12) + 1 }
                val label = if (roman) ROMAN[n] else n.toString()
                val fm = text.fontMetrics
                val th = fm.descent - fm.ascent
                val ny = (if (border) 2 * dp else 0f) + th * 0.35f + th / 2           // translate(-50%, 35%): Mitte der Zahl
                if (upright) { c.save(); c.rotate(-deg, cx, ny) }
                c.drawText(label, cx, ny - (fm.ascent + fm.descent) / 2, text)
                if (upright) c.restore()
            }
            c.restore()
        }
        p.alpha = 255
        p.clearShadowLayer()

        // Datum im Zifferblatt (68 % Höhe).
        dateText?.let { d ->
            val base = when (sizeKey) { "medium" -> 16f; "large" -> 20f; else -> if (longDate) 10f else 12f } * sp
            val maxW = s * if (longDate && sizeKey != "medium" && sizeKey != "large") 0.45f else 1f
            text.alpha = 204
            val lines = d.split('\n')
            val sizes = lines.map { l -> text.textSize = base; val tw = text.measureText(l); if (tw > maxW) base * maxW / tw else base }
            val lh = base * 1.1f
            var y = s * 0.68f - (lines.size - 1) * lh / 2
            lines.forEachIndexed { idx, l ->
                text.textSize = sizes[idx]
                c.drawText(l, cx, y - (text.fontMetrics.ascent + text.fontMetrics.descent) / 2, text)
                y += lh
            }
            text.alpha = 255
        }
    }

    private fun hand(c: Canvas, cx: Float, cy: Float, deg: Float, len: Float, w: Float, color: Int) {
        p.color = color
        c.save(); c.rotate(deg, cx, cy)
        c.drawRoundRect(cx - w / 2, cy - len, cx + w / 2, cy, 2 * dp, 2 * dp, p)
        c.restore()
    }

    companion object {
        private val ROMAN = arrayOf("", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI", "XII")
        /** .second: var(--ha-color-border-danger-normal), opacity .8 */
        private val SECOND_COLOR: Int get() = HaUi.alpha(Theme.color("ha-color-border-danger-normal", 0xFFDB4437.toInt()), 0.8f)
    }
}
