package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView

/**
 * CSS box-shadow (außen und inset), allgemein aus Theme-Variablen wie `ha-card-box-shadow`.
 * Die Unschärfe wird ohne Bitmaps angenähert: N übereinanderliegende Flächen mit linear wachsendem
 * Abstand ergeben einen weichen Verlauf über ±blur/2 (CSS: Gauß mit sigma = blur/2).
 * Außenschatten wie CSS nur außerhalb der Fläche (unter durchscheinenden Karten unsichtbar).
 */
object Shadows {
    class Shadow(val x: Float, val y: Float, val blur: Float, val spread: Float, val color: Int, val inset: Boolean)

    private val cache = HashMap<String, List<Shadow>>()

    /** Wert wie in CSS: Liste, je Eintrag [inset] x y [blur [spread]] farbe; Längen in px (= dp). */
    fun parse(value: String?): List<Shadow> {
        if (value.isNullOrBlank()) return emptyList()
        val v = Theme.expand(value, 0).trim()
        if (v == "none" || v.isEmpty()) return emptyList()
        synchronized(cache) { cache[v] }?.let { return it }
        val out = ArrayList<Shadow>()
        for (part in Theme.splitTop(v, ',')) {
            val toks = Theme.splitTop(part, ' ').filter { it.isNotEmpty() }
            var inset = false
            val lens = ArrayList<Float>()
            var color: Int? = null
            for (t in toks) {
                when {
                    t == "inset" -> inset = true
                    Regex("^-?[0-9.]+(px)?$").matches(t) -> lens += t.removeSuffix("px").toFloat()
                    else -> color = Theme.parse(t) ?: color
                }
            }
            if (lens.size < 2) continue
            out += Shadow(lens[0], lens[1], lens.getOrElse(2) { 0f }.coerceAtLeast(0f), lens.getOrElse(3) { 0f },
                color ?: Theme.color("primary-text-color", Color.BLACK), inset)
        }
        synchronized(cache) { if (cache.size > 32) cache.clear(); cache[v] = out }
        return out
    }

    /** Schatten der Karten (ha-card-box-shadow). */
    fun card(): List<Shadow> = parse(Theme.raw("ha-card-box-shadow"))

    private fun layers(blurPx: Float): Int = (blurPx / 2f).toInt().coerceIn(1, 10)

    private fun alphaOf(c: Int, f: Float) = (c and 0x00FFFFFF) or (((Color.alpha(c) * f).toInt().coerceIn(0, 255)) shl 24)

    /** Außenschatten um rect (Radius r), außerhalb der Fläche. */
    fun drawOuter(c: Canvas, rect: RectF, r: Float, list: List<Shadow>, density: Float, paint: Paint, shape: Path) {
        val outer = list.filter { !it.inset }
        if (outer.isEmpty()) return
        c.save()
        @Suppress("DEPRECATION") c.clipPath(shape, Region.Op.DIFFERENCE)
        val tmp = RectF()
        paint.style = Paint.Style.FILL
        for (s in outer) {
            val b = s.blur * density
            val n = layers(b)
            paint.color = alphaOf(s.color, 1f / n)
            for (i in 0 until n) {
                // von +b/2 (außen, eine Lage) bis -b/2 (innen, alle Lagen)
                val e = s.spread * density + b / 2f - b * i / n
                tmp.set(rect.left + s.x * density - e, rect.top + s.y * density - e, rect.right + s.x * density + e, rect.bottom + s.y * density + e)
                if (tmp.width() <= 0 || tmp.height() <= 0) continue
                val rr = (r + e).coerceAtLeast(0f)
                c.drawRoundRect(tmp, rr, rr, paint)
            }
        }
        c.restore()
    }

    /** Innenschatten in rect (Radius r), innerhalb der Fläche. */
    fun drawInset(c: Canvas, rect: RectF, r: Float, list: List<Shadow>, density: Float, paint: Paint, shape: Path) {
        val inner = list.filter { it.inset }
        if (inner.isEmpty()) return
        c.save()
        c.clipPath(shape)
        val tmp = RectF()
        val hole = Path()
        val ring = Path()
        paint.style = Paint.Style.FILL
        for (s in inner) {
            val b = s.blur * density
            val n = layers(b)
            paint.color = alphaOf(s.color, 1f / n)
            for (i in 0 until n) {
                // Loch = Fläche verschoben und um spread verkleinert (negativ: vergrößert), Kante weich über ±b/2.
                // Vorzeichen war bis 0.33 vertauscht: negative spread ergaben breite helle Ringe (doppelter Rahmen).
                val e = s.spread * density - b / 2f + b * i / n
                tmp.set(rect.left + s.x * density + e, rect.top + s.y * density + e, rect.right + s.x * density - e, rect.bottom + s.y * density - e)
                ring.reset(); ring.addRoundRect(rect, r, r, Path.Direction.CW)
                if (tmp.width() > 0 && tmp.height() > 0) {
                    val rr = (r - e).coerceAtLeast(0f)
                    hole.reset(); hole.addRoundRect(tmp, rr, rr, Path.Direction.CW)
                    ring.op(hole, Path.Op.DIFFERENCE)
                }
                c.drawPath(ring, paint)
            }
        }
        c.restore()
    }

    /** Eltern bis zur nächsten ScrollView dürfen über ihre Grenzen zeichnen (Außenschatten). */
    fun unclip(v: View) {
        var p = v.parent
        while (p is ViewGroup && p !is ScrollView) {
            if (p.clipChildren) p.clipChildren = false
            p = p.parent
        }
    }
}

/**
 * Kartenfläche wie ha-card: Außenschatten, Glas (weichgezeichneter Hintergrund, falls aktiv), Füllung,
 * Innenschatten, Rahmen. Wird nur genutzt, wenn Schatten oder Glas im Spiel sind.
 */
class CardSurface(
    private val fill: Int, private val radius: Float, private val strokePx: Int, private val stroke: Int,
    private val shadows: List<Shadows.Shadow>, private val density: Float, private val glass: Boolean
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var unclipped = false

    override fun draw(c: Canvas) {
        rect.set(bounds)
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        val v = Backdrop.viewOf(this)
        if (!unclipped && v != null && shadows.any { !it.inset }) { Shadows.unclip(v); unclipped = true }
        Shadows.drawOuter(c, rect, radius, shadows, density, paint, path)
        if (glass && v != null) Backdrop.drawGlass(c, v, path, bounds, paint)
        paint.style = Paint.Style.FILL; paint.color = fill
        if (Color.alpha(fill) > 0) c.drawPath(path, paint)
        Shadows.drawInset(c, rect, radius, shadows, density, paint, path)
        if (strokePx > 0) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = strokePx.toFloat(); paint.color = stroke
            val r2 = RectF(rect); r2.inset(strokePx / 2f, strokePx / 2f)
            c.drawRoundRect(r2, radius, radius, paint)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getOutline(outline: android.graphics.Outline) { outline.setRoundRect(bounds, radius) }
}
