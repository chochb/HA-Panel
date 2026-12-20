package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * ab 3.3.6rc2 (HP-152): gezeichnete Uhren im Schoner – Klappuhr (wie flipclock-card), Wanduhr (wie ha-wall-clock-card),
 * Wortuhr (DE/EN), M3-Uhr (wie m3-cards), Clock-Weather (Symbol + Zustand), groß fett mit Farbverlauf aus dem Foto,
 * minimal gestapelt. Digital und Analog bleiben die bisherigen Uhren. Die Ansicht füllt die Größe, die der Schoner vorgibt;
 * [aspect] nennt das passende Seitenverhältnis.
 */
class SaverClock(ctx: Context, val style: String, font: String, private val color: Int?, private val onPhoto: Boolean,
                 private val use12h: () -> Boolean, private val seconds: Boolean,
                 private val weather: () -> Pair<String, String>? = { null }, private val photo: () -> Bitmap? = { null },
                 themeInk: Int = Color.WHITE, private val showDate: Boolean = true) : View(ctx) {

    companion object {
        val STYLES = listOf("flip", "wall", "word", "m3", "clock_weather", "bold", "stacked")

        /** Breite zu Höhe je Stil. */
        fun aspect(style: String, seconds: Boolean): Float = when (style) {
            "flip" -> if (seconds) 3.4f else 2.4f; "wall" -> 1f; "word" -> 1.15f; "m3" -> 1.8f
            "clock_weather" -> 2.6f; "bold" -> if (seconds) 3.4f else 2.6f; "stacked" -> 1.1f; else -> 2f
        }

        fun typeface(font: String, bold: Boolean): Typeface = when (font) {
            "light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            "serif" -> Typeface.create(Typeface.SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
            "mono" -> Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
            "condensed" -> Typeface.create("sans-serif-condensed", if (bold) Typeface.BOLD else Typeface.NORMAL)
            "rounded" -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> if (bold) Typeface.create("sans-serif-black", Typeface.NORMAL) else Typeface.create("sans-serif-light", Typeface.NORMAL)
        }

        // Wortuhr: Raster wie die bekannte 11×10-Wortuhr; Wörter als (Zeile, erste Spalte, letzte Spalte)
        private val DE = listOf("ESKISTAFÜNF", "ZEHNZWANZIG", "DREIVIERTEL", "VORFUNKNACH", "HALBAELFÜNF",
            "EINSXAMZWEI", "DREIPMJVIER", "SECHSNLACHT", "SIEBENZWÖLF", "ZEHNEUNKUHR")
        private val EN = listOf("ITLISASAMPM", "ACQUARTERDC", "TWENTYFIVEX", "HALFSTENFTO", "PASTERUNINE",
            "ONESIXTHREE", "FOURFIVETWO", "EIGHTELEVEN", "SEVENTWELVE", "TENSEOCLOCK")

        /** Leuchtende Felder (Zeile, Spalte) für Stunde [h] (0–23) und Minute [m]; [de] = deutsches Raster. */
        fun wordCells(h: Int, m: Int, de: Boolean): Set<Pair<Int, Int>> {
            val out = HashSet<Pair<Int, Int>>()
            fun w(r: Int, a: Int, b: Int) { for (c in a..b) out += r to c }
            val f = m / 5
            if (de) {
                w(0, 0, 1); w(0, 3, 5)
                val hour = (if (f >= 5) h + 1 else h) % 12
                when (f) {
                    1 -> { w(0, 7, 10); w(3, 7, 10) }; 2 -> { w(1, 0, 3); w(3, 7, 10) }; 3 -> { w(2, 4, 10); w(3, 7, 10) }
                    4 -> { w(1, 4, 10); w(3, 7, 10) }; 5 -> { w(0, 7, 10); w(3, 0, 2); w(4, 0, 3) }; 6 -> w(4, 0, 3)
                    7 -> { w(0, 7, 10); w(3, 7, 10); w(4, 0, 3) }; 8 -> { w(1, 4, 10); w(3, 0, 2) }; 9 -> { w(2, 4, 10); w(3, 0, 2) }
                    10 -> { w(1, 0, 3); w(3, 0, 2) }; 11 -> { w(0, 7, 10); w(3, 0, 2) }
                }
                when (hour) {
                    1 -> if (f == 0) w(5, 0, 2) else w(5, 0, 3); 2 -> w(5, 7, 10); 3 -> w(6, 0, 3); 4 -> w(6, 7, 10); 5 -> w(4, 7, 10)
                    6 -> w(7, 0, 4); 7 -> w(8, 0, 5); 8 -> w(7, 7, 10); 9 -> w(9, 3, 6); 10 -> w(9, 0, 3); 11 -> w(4, 5, 7); else -> w(8, 6, 10)
                }
                if (f == 0) w(9, 8, 10)
            } else {
                w(0, 0, 1); w(0, 3, 4)
                val hour = (if (f >= 7) h + 1 else h) % 12
                when (f) {
                    0 -> w(9, 5, 10); 1, 11 -> w(2, 6, 9); 2, 10 -> w(3, 5, 7); 3, 9 -> { w(1, 0, 0); w(1, 2, 8) }
                    4, 8 -> w(2, 0, 5); 5, 7 -> { w(2, 0, 5); w(2, 6, 9) }; 6 -> w(3, 0, 3)
                }
                if (f in 1..6) w(4, 0, 3) else if (f >= 7) w(3, 9, 10)
                when (hour) {
                    1 -> w(5, 0, 2); 2 -> w(6, 8, 10); 3 -> w(5, 6, 10); 4 -> w(6, 0, 3); 5 -> w(6, 4, 7); 6 -> w(5, 3, 5)
                    7 -> w(8, 0, 4); 8 -> w(7, 0, 4); 9 -> w(4, 7, 10); 10 -> w(9, 0, 2); 11 -> w(7, 5, 10); else -> w(8, 5, 10)
                }
            }
            return out
        }

        /** Zwei kräftige Farben aus dem Foto (oben links, unten rechts); null ohne Foto. */
        fun gradientOf(bmp: Bitmap?): Pair<Int, Int>? {
            if (bmp == null || bmp.isRecycled || bmp.width < 2 || bmp.height < 2) return null
            val s = runCatching { Bitmap.createScaledBitmap(bmp, 4, 4, true) }.getOrNull() ?: return null
            fun avg(xs: IntRange, ys: IntRange): Int {
                var r = 0; var g = 0; var b = 0; var n = 0
                for (x in xs) for (y in ys) { val c = s.getPixel(x, y); r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++ }
                val hsv = FloatArray(3); Color.RGBToHSV(r / n, g / n, b / n, hsv)
                hsv[1] = maxOf(hsv[1], 0.5f); hsv[2] = maxOf(hsv[2], 0.95f)
                return Color.HSVToColor(hsv)
            }
            return avg(0..1, 0..1) to avg(2..3, 2..3)
        }
    }

    // ab 3.3.6rc3: ohne eigene Farbe Textfarbe des Themes (helles Theme: weiße Schrift war unsichtbar)
    private val ink = color ?: themeInk
    private val tf = typeface(font, false)
    private val tfBold = typeface(font, true)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var gradBmp: Bitmap? = null
    private var grad: Pair<Int, Int>? = null

    private fun now(): Calendar = Calendar.getInstance(TimeZone.getTimeZone(HaTime.zone().id), I18n.locale)
    private fun hh(c: Calendar): String { val h = c.get(Calendar.HOUR_OF_DAY); return if (use12h()) ((h + 11) % 12 + 1).toString() else "%02d".format(h) }
    private fun mm(c: Calendar) = "%02d".format(c.get(Calendar.MINUTE))
    private fun ss(c: Calendar) = "%02d".format(c.get(Calendar.SECOND))
    private fun shadow(sz: Float) { if (onPhoto) p.setShadowLayer(sz * 0.06f, 0f, sz * 0.02f, 0x99000000.toInt()) else p.clearShadowLayer() }

    /** Größte Textgröße, bei der [t] in [w]×[h] passt. */
    private fun fit(t: String, w: Float, h: Float): Float { p.textSize = 100f; val tw = p.measureText(t).coerceAtLeast(1f); return minOf(100f * w / tw, h) }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w < 4 || h < 4) return
        val c = now()
        p.reset(); p.isAntiAlias = true
        when (style) {
            "flip" -> flip(cv, w, h, c); "wall" -> wall(cv, w, h, c); "word" -> word(cv, w, h, c); "m3" -> m3(cv, w, h, c)
            "clock_weather" -> clockWeather(cv, w, h, c); "bold" -> bold(cv, w, h, c); "stacked" -> stacked(cv, w, h, c)
        }
    }

    private fun flip(cv: Canvas, w: Float, h: Float, c: Calendar) {
        val digits = (hh(c).padStart(2, ' ') + mm(c) + if (seconds) ss(c) else "").toList()
        val groups = digits.size / 2
        val gap = w * 0.02f; val colon = w * 0.05f
        val cw = minOf((w - gap * (digits.size - groups) - colon * (groups - 1)) / digits.size, h / 1.35f)
        val ch = cw * 1.35f
        val total = cw * digits.size + gap * (digits.size - groups) + colon * (groups - 1)
        var x = (w - total) / 2; val y = (h - ch) / 2
        p.typeface = tfBold; p.textAlign = Paint.Align.CENTER
        digits.forEachIndexed { i, d ->
            r.set(x, y, x + cw, y + ch)
            p.color = 0xFF1C1C1E.toInt(); p.setShadowLayer(cw * 0.08f, 0f, cw * 0.04f, 0x88000000.toInt())
            cv.drawRoundRect(r, cw * 0.12f, cw * 0.12f, p); p.clearShadowLayer()
            p.color = 0x14FFFFFF; cv.drawRoundRect(RectF(x, y, x + cw, y + ch / 2), cw * 0.12f, cw * 0.12f, p)
            if (d != ' ') { p.color = color ?: Color.WHITE; p.textSize = ch * 0.78f
                cv.drawText(d.toString(), x + cw / 2, y + ch / 2 - (p.descent() + p.ascent()) / 2, p) }
            p.color = 0xFF000000.toInt(); p.strokeWidth = maxOf(2f, ch * 0.015f); cv.drawLine(x, y + ch / 2, x + cw, y + ch / 2, p)
            x += cw
            if (i % 2 == 1 && i < digits.size - 1) {
                p.color = ink; val cx = x + colon / 2; val rr = cw * 0.07f
                cv.drawCircle(cx, y + ch * 0.38f, rr, p); cv.drawCircle(cx, y + ch * 0.62f, rr, p); x += colon
            } else if (i < digits.size - 1) x += gap
        }
    }

    private fun wall(cv: Canvas, w: Float, h: Float, c: Calendar) {
        val rad = minOf(w, h) / 2 * 0.94f; val cx = w / 2; val cy = h / 2
        p.color = color ?: 0xFFF3F0E8.toInt(); p.setShadowLayer(rad * 0.08f, 0f, rad * 0.04f, 0x77000000)
        cv.drawCircle(cx, cy, rad, p); p.clearShadowLayer()
        val hand = 0xFF222222.toInt()
        p.color = 0x55222222; p.strokeWidth = rad * 0.012f
        for (i in 0 until 12) { val a = Math.toRadians(i * 30.0); val s = Math.sin(a).toFloat(); val co = -Math.cos(a).toFloat()
            cv.drawLine(cx + s * rad * 0.86f, cy + co * rad * 0.86f, cx + s * rad * 0.93f, cy + co * rad * 0.93f, p) }
        val sec = c.get(Calendar.SECOND) + (c.get(Calendar.MILLISECOND) / 1000f)
        val min = c.get(Calendar.MINUTE) + sec / 60f; val hr = (c.get(Calendar.HOUR_OF_DAY) % 12) + min / 60f
        fun hand(deg: Float, len: Float, wd: Float, col: Int) { p.color = col; p.strokeWidth = wd; p.strokeCap = Paint.Cap.ROUND
            val a = Math.toRadians(deg.toDouble()); cv.drawLine(cx, cy, cx + Math.sin(a).toFloat() * len, cy - Math.cos(a).toFloat() * len, p) }
        hand(hr * 30f, rad * 0.5f, rad * 0.045f, hand); hand(min * 6f, rad * 0.78f, rad * 0.03f, hand)
        if (seconds) hand(sec * 6f, rad * 0.85f, rad * 0.008f, 0xFFD32F2F.toInt())
        p.color = hand; cv.drawCircle(cx, cy, rad * 0.035f, p)
    }

    private fun word(cv: Canvas, w: Float, h: Float, c: Calendar) {
        val de = I18n.locale.language == Locale.GERMAN.language
        val grid = if (de) DE else EN
        val lit = wordCells(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), de)
        val cell = minOf(w / 11.5f, h / 10.6f)
        val x0 = (w - cell * 11) / 2 + cell / 2; val y0 = (h - cell * 10) / 2 + cell / 2
        p.typeface = tfBold; p.textAlign = Paint.Align.CENTER; p.textSize = cell * 0.62f
        val base = -(p.descent() + p.ascent()) / 2
        grid.forEachIndexed { row, line -> line.forEachIndexed { col, ch ->
            val on = (row to col) in lit
            p.color = if (on) ink else Color.argb(46, Color.red(ink), Color.green(ink), Color.blue(ink))
            if (on) p.setShadowLayer(cell * 0.25f, 0f, 0f, Color.argb(150, Color.red(ink), Color.green(ink), Color.blue(ink))) else p.clearShadowLayer()
            cv.drawText(ch.toString(), x0 + col * cell, y0 + row * cell + base, p)
        } }
        p.clearShadowLayer()
        // Minuten 1–4 als Punkte in den Ecken
        val dots = c.get(Calendar.MINUTE) % 5; val dr = cell * 0.08f
        val pts = listOf(x0 - cell * 0.5f to y0 - cell * 0.5f, x0 + cell * 10.5f to y0 - cell * 0.5f, x0 + cell * 10.5f to y0 + cell * 9.5f, x0 - cell * 0.5f to y0 + cell * 9.5f)
        pts.forEachIndexed { i, (px, py) -> p.color = if (i < dots) ink else Color.argb(40, Color.red(ink), Color.green(ink), Color.blue(ink)); cv.drawCircle(px, py, dr, p) }
    }

    private fun m3(cv: Canvas, w: Float, h: Float, c: Calendar) {
        val bg = color ?: 0xFFD8E2FF.toInt()
        val fg = if (M3Like.lum(bg) > 0.45) 0xFF0D1B3E.toInt() else Color.WHITE
        r.set(0f, 0f, w, h); p.color = bg; p.setShadowLayer(h * 0.06f, 0f, h * 0.03f, 0x55000000)
        cv.drawRoundRect(r, h * 0.28f, h * 0.28f, p); p.clearShadowLayer()
        p.typeface = if (tf == typeface("system", false)) Typeface.SERIF else tf; p.color = fg; p.textAlign = Paint.Align.CENTER
        val t = hh(c) + ":" + mm(c) + if (seconds) ":" + ss(c) else ""
        p.textSize = fit(t, w * 0.8f, h * 0.5f)
        // ab 3.3.6rc4: ohne Datum (cfg date=false) Uhrzeit mittig
        if (!showDate) { cv.drawText(t, w / 2, h / 2 - (p.descent() + p.ascent()) / 2, p); return }
        cv.drawText(t, w / 2, h * 0.56f, p)
        val sub = HaTime.dateWeekdayDay(c.timeInMillis)
        p.typeface = Typeface.DEFAULT; p.textSize = fit(sub, w * 0.8f, h * 0.11f)
        cv.drawText(sub, w / 2, h * 0.82f, p)
    }

    private fun clockWeather(cv: Canvas, w: Float, h: Float, c: Calendar) {
        val wx = weather()
        p.color = ink; shadow(h)
        val iconW = if (wx != null) h * 0.55f else 0f
        if (wx != null) { p.typeface = Mdi.typeface; p.textAlign = Paint.Align.CENTER; p.textSize = h * 0.42f
            cv.drawText(wx.first, iconW / 2 + w * 0.02f, h * 0.55f, p) }
        val t = hh(c) + ":" + mm(c) + if (seconds) ":" + ss(c) else ""
        p.typeface = tf; p.textAlign = Paint.Align.LEFT
        val x = iconW + w * 0.06f
        p.textSize = fit(t, w - x, h * 0.62f); cv.drawText(t, x, h * 0.6f, p)
        wx?.second?.let { s -> p.textSize = fit(s, w - x, h * 0.16f); p.typeface = Typeface.DEFAULT; cv.drawText(s, x + p.textSize * 0.05f, h * 0.86f, p) }
    }

    private fun bold(cv: Canvas, w: Float, h: Float, c: Calendar) {
        val bmp = photo()
        if (bmp !== gradBmp) { gradBmp = bmp; grad = gradientOf(bmp) }
        val (c1, c2) = if (color != null) color to color else grad ?: (0xFFFFD199.toInt() to 0xFFFF7E5F.toInt())
        val t = hh(c) + ":" + mm(c) + if (seconds) ":" + ss(c) else ""
        p.typeface = tfBold; p.textAlign = Paint.Align.CENTER; p.textSize = fit(t, w * 0.96f, h * 0.95f)
        val y = h / 2 - (p.descent() + p.ascent()) / 2
        if (onPhoto) { p.color = 0x66000000; cv.drawText(t, w / 2, y + p.textSize * 0.02f, p) }
        p.shader = LinearGradient(0f, 0f, w, h, c1, c2, Shader.TileMode.CLAMP)
        cv.drawText(t, w / 2, y, p); p.shader = null
    }

    private fun stacked(cv: Canvas, w: Float, h: Float, c: Calendar) {
        p.color = ink; p.typeface = tfBold; p.textAlign = Paint.Align.LEFT; shadow(h)
        val line = h * 0.4f
        p.textSize = line * 1.12f
        val x = w * 0.04f
        cv.drawText(hh(c), x, line, p); cv.drawText(mm(c), x, line * 2f, p)
        if (!showDate) return
        val day = java.text.SimpleDateFormat("EEEE d", I18n.locale).apply { timeZone = TimeZone.getTimeZone(HaTime.zone().id) }.format(c.time).uppercase(I18n.locale)
        p.typeface = Typeface.DEFAULT; p.textSize = fit(day, w * 0.92f, h * 0.1f); cv.drawText(day, x + p.textSize * 0.05f, h * 0.95f, p)
    }
}

/** Helligkeit einer Farbe (0..1) für die Schriftfarbe auf Flächen. */
internal object M3Like {
    fun lum(c: Int): Double = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0
}
