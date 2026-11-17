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

    // Verlauf ≈ Gauß-Kante (erfc): Deckkraft über die Breite blur (von innen nach außen)
    private val STOPS = floatArrayOf(0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f)
    private val FALL = floatArrayOf(1f, 0.92f, 0.66f, 0.34f, 0.08f, 0f)

    private fun ramp(c: Int): IntArray = IntArray(FALL.size) { alphaOf(c, FALL[it]) }

    /**
     * Außenschatten um rect (Radius r), außerhalb der Fläche. Ohne Bitmaps und ohne Stufen:
     * Kanten als LinearGradient, Ecken als RadialGradient (wie CardView vor Android 5), Mitte voll.
     * Bis 0.34 übereinanderliegende Flächen – deren Kanten waren als „zweite Karte“ zu sehen.
     */
    fun drawOuter(c: Canvas, rect: RectF, r: Float, list: List<Shadow>, density: Float, paint: Paint, shape: Path) {
        val outer = list.filter { !it.inset }
        if (outer.isEmpty()) return
        c.save()
        @Suppress("DEPRECATION") c.clipPath(shape, Region.Op.DIFFERENCE)
        paint.style = Paint.Style.FILL
        for (s in outer) {
            val b = (s.blur * density).coerceAtLeast(0.5f)
            val sp = s.spread * density
            // Schattenfläche (verschoben, um spread vergrößert), weiche Kante von -b/2 bis +b/2
            val l = rect.left + s.x * density - sp; val t = rect.top + s.y * density - sp
            val rr = rect.right + s.x * density + sp; val bb = rect.bottom + s.y * density + sp
            val rad = (r + sp).coerceAtLeast(0f)
            val inR = (rad - b / 2f).coerceAtLeast(0f)      // Radius der vollen Fläche an den Ecken
            val outR = rad + b / 2f
            // Eckmittelpunkte der (um Radius) eingerückten Fläche
            val cx0 = l + rad; val cx1 = rr - rad; val cy0 = t + rad; val cy1 = bb - rad
            if (cx1 < cx0 || cy1 < cy0) continue
            val colors = ramp(s.color)
            // Mitte voll
            paint.shader = null; paint.color = s.color
            c.drawRect(cx0, cy0 - inR, cx1, cy1 + inR, paint)
            c.drawRect(cx0 - inR, cy0, cx0, cy1, paint)
            c.drawRect(cx1, cy0, cx1 + inR, cy1, paint)
            // Kanten
            val w = outR - inR
            fun edge(x0: Float, y0: Float, x1: Float, y1: Float, gx0: Float, gy0: Float, gx1: Float, gy1: Float) {
                paint.shader = android.graphics.LinearGradient(gx0, gy0, gx1, gy1, colors, STOPS, android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(x0, y0, x1, y1, paint)
            }
            edge(cx0, cy0 - outR, cx1, cy0 - inR, 0f, cy0 - inR, 0f, cy0 - outR)
            edge(cx0, cy1 + inR, cx1, cy1 + outR, 0f, cy1 + inR, 0f, cy1 + outR)
            edge(cx0 - outR, cy0, cx0 - inR, cy1, cx0 - inR, 0f, cx0 - outR, 0f)
            edge(cx1 + inR, cy0, cx1 + outR, cy1, cx1 + inR, 0f, cx1 + outR, 0f)
            // Ecken
            if (w > 0f) {
                val pos = FloatArray(STOPS.size + 1); val col = IntArray(STOPS.size + 1)
                pos[0] = 0f; col[0] = s.color
                for (k in STOPS.indices) { pos[k + 1] = (inR + STOPS[k] * w) / outR; col[k + 1] = colors[k] }
                for ((cx, cy) in listOf(cx0 to cy0, cx1 to cy0, cx0 to cy1, cx1 to cy1)) {
                    paint.shader = android.graphics.RadialGradient(cx, cy, outR, col, pos, android.graphics.Shader.TileMode.CLAMP)
                    val qx0 = if (cx == cx0) cx - outR else cx; val qy0 = if (cy == cy0) cy - outR else cy
                    c.drawRect(qx0, qy0, qx0 + outR, qy0 + outR, paint)
                }
            }
            paint.shader = null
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
