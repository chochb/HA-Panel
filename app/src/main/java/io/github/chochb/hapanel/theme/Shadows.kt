package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Shader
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
 * Außen: Gauß-Unschärfe (sigma = blur/2) als zwischengespeicherte Bitmap, nur außerhalb der Fläche.
 * Innen: N übereinanderliegende Ringe mit linear wachsendem Abstand (weicher Verlauf über ±blur/2).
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
                    // Bildschirmeinheiten (z. B. Liquid Glass: „inset 0 0 0 100vmax …“ als Tönung der ganzen Fläche)
                    Regex("^-?[0-9.]+(vw|vh|vmin|vmax)$").matches(t) -> lens += viewport(t)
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

    /** vw/vh/vmin/vmax in dp (Bildschirm in dp der Systemdichte; reicht für Füll-Tricks wie 100vmax). */
    private fun viewport(t: String): Float {
        val m = android.content.res.Resources.getSystem().displayMetrics
        val w = m.widthPixels / m.density; val h = m.heightPixels / m.density
        val unit = Regex("[a-z]+$").find(t)!!.value
        val n = t.removeSuffix(unit).toFloat() / 100f
        return n * when (unit) { "vw" -> w; "vh" -> h; "vmin" -> minOf(w, h); else -> maxOf(w, h) }
    }

    /** Schatten der Karten (ha-card-box-shadow). */
    fun card(): List<Shadow> = parse(Theme.raw("ha-card-box-shadow"))

    private fun layers(blurPx: Float): Int = (blurPx / 2f).toInt().coerceIn(1, 10)

    private fun alphaOf(c: Int, f: Float) = (c and 0x00FFFFFF) or (((Color.alpha(c) * f).toInt().coerceIn(0, 255)) shl 24)

    // Fertig weichgezeichnete Außenschatten je Kartengröße (halbe Auflösung, Gauß wie CSS)
    // ab 2.06 (HP-049): nach Bytes begrenzt (vorher 24 Stück – große Karten am XL je bis ~1 MB)
    private val bitmaps = object : android.util.LruCache<String, android.graphics.Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
    }

    /** ab 2.06 (HP-049): bei Speichermangel leeren. */
    fun trim() { bitmaps.evictAll(); insetRings.evictAll() }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private const val SCALE = 0.5f

    /** Rand, den die Außenschatten um die Fläche brauchen (px). */
    private fun extent(list: List<Shadow>, density: Float): Float =
        list.maxOf { (maxOf(Math.abs(it.x), Math.abs(it.y)) + it.blur * 1.5f + maxOf(it.spread, 0f)) * density } + 2f

    /**
     * Außenschatten um rect (Radius r), nur außerhalb der Fläche (wie CSS). Gauß-Unschärfe per
     * BlurMaskFilter in eine kleine Bitmap (Software-Canvas), dann skaliert gezeichnet.
     * Bis 0.35 Verläufe – zu schwach (Deckkraft doppelt) und bei Pillen (Badges) mit Kastenresten.
     */
    fun drawOuter(c: Canvas, rect: RectF, r: Float, list: List<Shadow>, density: Float, paint: Paint, shape: Path) {
        val outer = list.filter { !it.inset }
        if (outer.isEmpty() || rect.width() <= 0f || rect.height() <= 0f) return
        val ext = Math.ceil(extent(outer, density).toDouble()).toFloat()
        val rr = minOf(r, rect.width() / 2f, rect.height() / 2f)
        val key = "${rect.width().toInt()}x${rect.height().toInt()}r${rr.toInt()}|" + outer.joinToString(";") { "${it.x},${it.y},${it.blur},${it.spread},${it.color}" }
        val bmp = bitmaps.get(key) ?: render(rect.width(), rect.height(), rr, outer, density, ext).also { bitmaps.put(key, it) }
        // ab 2.35b10: the card area is cut out of the bitmap itself (render) – a clipPath per card and frame made the GPU of
        // the X2/X2i stutter on long pages
        c.drawBitmap(bmp, null, RectF(rect.left - ext, rect.top - ext, rect.right + ext, rect.bottom + ext), bmpPaint)
    }

    private fun render(w: Float, h: Float, r: Float, outer: List<Shadow>, density: Float, ext: Float): android.graphics.Bitmap {
        val bw = Math.ceil(((w + 2 * ext) * SCALE).toDouble()).toInt().coerceAtLeast(1)
        val bh = Math.ceil(((h + 2 * ext) * SCALE).toDouble()).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
        val sc = Canvas(bmp)
        sc.scale(SCALE, SCALE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val box = RectF()
        for (s in outer) {
            val sp = s.spread * density
            box.set(ext + s.x * density - sp, ext + s.y * density - sp, ext + w + s.x * density + sp, ext + h + s.y * density + sp)
            if (box.width() <= 0f || box.height() <= 0f) continue
            val sigma = s.blur * density / 2f                       // CSS: sigma = blur / 2
            p.maskFilter = if (sigma > 0.5f) android.graphics.BlurMaskFilter((sigma - 0.5f) / 0.57735f, android.graphics.BlurMaskFilter.Blur.NORMAL) else null
            p.color = s.color
            val rad = (r + sp).coerceAtLeast(0f)
            sc.drawRoundRect(box, rad, rad, p)
        }
        p.maskFilter = null
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        box.set(ext, ext, ext + w, ext + h)
        sc.drawRoundRect(box, r, r, p)
        return bmp
    }

    /**
     * ab 3.2b6 (Int#40): Maske eines Außenschattens (ALPHA_8, voll deckend) für animierte Schatten; gezeichnet mit der
     * Farbe des Paint (Deckkraft der Farbe = Deckkraft des Schattens), Fläche ausgespart wie [render].
     */
    fun renderMask(w: Float, h: Float, r: Float, x: Float, y: Float, blur: Float, spread: Float, density: Float, ext: Float): android.graphics.Bitmap {
        val bw = Math.ceil(((w + 2 * ext) * SCALE).toDouble()).toInt().coerceAtLeast(1)
        val bh = Math.ceil(((h + 2 * ext) * SCALE).toDouble()).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ALPHA_8)
        val sc = Canvas(bmp)
        sc.scale(SCALE, SCALE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val sp = spread * density
        val box = RectF(ext + x * density - sp, ext + y * density - sp, ext + w + x * density + sp, ext + h + y * density + sp)
        if (box.width() > 0f && box.height() > 0f) {
            val sigma = blur * density / 2f
            p.maskFilter = if (sigma > 0.5f) android.graphics.BlurMaskFilter((sigma - 0.5f) / 0.57735f, android.graphics.BlurMaskFilter.Blur.NORMAL) else null
            p.color = Color.BLACK
            val rad = (r + sp).coerceAtLeast(0f)
            sc.drawRoundRect(box, rad, rad, p)
        }
        p.maskFilter = null
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        box.set(ext, ext, ext + w, ext + h)
        sc.drawRoundRect(box, r, r, p)
        return bmp
    }

    /**
     * Fertige Ringe der Innenschatten je Kartengröße (Koordinaten ab 0,0), ab 3.4b3: vorher Path.op je Ring in jedem
     * Bild – beim Scrollen mit Glas (jede Glaskarte wird je Bild neu aufgezeichnet) am XL ~180 ms je Bild. Gleiche
     * Path-Objekte lassen außerdem den Pfad-Cache der GPU greifen (vorher ~20 neue Texturen je Bild).
     */
    private class InsetRing(val path: Path, val color: Int)
    private val insetRings = android.util.LruCache<String, List<InsetRing>>(96)

    private fun insetRings(w: Float, h: Float, r: Float, inner: List<Shadow>, density: Float): List<InsetRing> {
        val key = "${w}x${h}r$r|" + inner.joinToString(";") { "${it.x},${it.y},${it.blur},${it.spread},${it.color}" }
        insetRings.get(key)?.let { return it }
        val rect = RectF(0f, 0f, w, h)
        val tmp = RectF()
        val out = ArrayList<InsetRing>()
        for (s in inner) {
            val b = s.blur * density
            val n = layers(b)
            val color = alphaOf(s.color, 1f / n)
            for (i in 0 until n) {
                // Loch = Fläche verschoben und um spread verkleinert (negativ: vergrößert), Kante weich über ±b/2.
                // Vorzeichen war bis 0.33 vertauscht: negative spread ergaben breite helle Ringe (doppelter Rahmen).
                val e = s.spread * density - b / 2f + b * i / n
                tmp.set(s.x * density + e, s.y * density + e, w + s.x * density - e, h + s.y * density - e)
                val ring = Path(); ring.addRoundRect(rect, r, r, Path.Direction.CW)
                if (tmp.width() > 0 && tmp.height() > 0) {
                    val rr = (r - e).coerceAtLeast(0f)
                    val hole = Path(); hole.addRoundRect(tmp, rr, rr, Path.Direction.CW)
                    ring.op(hole, Path.Op.DIFFERENCE)
                }
                out += InsetRing(ring, color)
            }
        }
        insetRings.put(key, out)
        return out
    }

    /** Innenschatten in rect (Radius r), innerhalb der Fläche (Ringe = Fläche minus Loch, daher ohne clipPath). */
    @Suppress("UNUSED_PARAMETER")
    fun drawInset(c: Canvas, rect: RectF, r: Float, list: List<Shadow>, density: Float, paint: Paint, shape: Path) {
        val inner = list.filter { it.inset }
        if (inner.isEmpty() || rect.width() <= 0f || rect.height() <= 0f) return
        val rings = insetRings(rect.width(), rect.height(), r, inner, density)
        c.save()
        c.translate(rect.left, rect.top)
        paint.style = Paint.Style.FILL
        for (ring in rings) { paint.color = ring.color; c.drawPath(ring.path, paint) }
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
    internal val fill: Int, private val radius: Float, internal val strokePx: Int, internal val stroke: Int,
    internal val shadows: List<Shadows.Shadow>, private val density: Float, private val glass: Boolean,
    private val grad: Backdrop.Grad? = null, private val dash: Int = 0
) : Drawable() {
    companion object {
        /** Kartenflächen je Zustandsliste (cardBg), da DrawableContainer ohne ConstantState keine Kinder liefert. */
        val children = java.util.WeakHashMap<Drawable, List<CardSurface>>()
    }

    /** ab 3.2b6 (Int#40): Werte einer laufenden card_mod-Animation (Schatten, Rahmen-, Flächenfarbe); null = statisch. */
    var anim: CardAnims.SurfaceAnim? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var unclipped = false

    override fun draw(c: Canvas) {
        android.os.Trace.beginSection("hp:cardSurface")
        try { drawSurface(c) } finally { android.os.Trace.endSection() }
    }

    private fun drawSurface(c: Canvas) {
        rect.set(bounds)
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        val v = Backdrop.viewOf(this)
        val a = anim
        val animShadow = a != null && a.shadow
        if (animShadow || shadows.any { !it.inset }) {
            // Außenschatten zeichnet die ShadowHost-Spalte unter allen Karten: mit Hardware-Beschleunigung
            // verwirft Android Zeichnungen außerhalb der eigenen View-Grenzen (bis 0.35 abgeschnitten).
            val host = v?.let { ShadowHost.of(it) }
            if (host != null) host.register(v, this)
            else {
                if (!unclipped && v != null) { Shadows.unclip(v); unclipped = true }
                if (animShadow) a!!.drawShadow(c, rect, radius, density) else Shadows.drawOuter(c, rect, radius, shadows, density, paint, path)
            }
        }
        if (glass && v != null) Backdrop.drawGlass(c, v, path, bounds, paint)
        val animBg = a != null && a.bg
        paint.style = Paint.Style.FILL; paint.color = if (animBg) a!!.bgColor else fill
        // ab 2.35b10: drawRoundRect statt drawPath – Skia tessellierte den Pfad sonst je Bild neu (X2/X2i: Ruckeln)
        if (grad != null && !animBg) {
            // card_mod `background: linear-gradient(...)` (CSS-Winkel: 0deg = nach oben, im Uhrzeigersinn)
            val a = Math.toRadians(grad.angle.toDouble())
            val dx = Math.sin(a).toFloat(); val dy = -Math.cos(a).toFloat()
            val w = rect.width(); val h = rect.height()
            val len = (Math.abs(w * dx) + Math.abs(h * dy)) / 2f
            val cx = rect.centerX(); val cy = rect.centerY()
            paint.color = Color.BLACK
            paint.shader = LinearGradient(cx - dx * len, cy - dy * len, cx + dx * len, cy + dy * len, grad.colors, grad.pos, Shader.TileMode.CLAMP)
            c.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
        } else if (Color.alpha(paint.color) > 0) c.drawRoundRect(rect, radius, radius, paint)
        Shadows.drawInset(c, rect, radius, shadows, density, paint, path)
        if (strokePx > 0) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = strokePx.toFloat(); paint.color = if (a != null && a.border) a.borderColor else stroke
            // border-style dashed/dotted wie im Browser: Strich 3×/Lücke 3× bzw. Punkt 1×/Lücke 1× Rahmenbreite
            if (dash == 1) paint.pathEffect = DashPathEffect(floatArrayOf(strokePx * 3f, strokePx * 3f), 0f)
            else if (dash == 2) { paint.pathEffect = DashPathEffect(floatArrayOf(0.01f, strokePx * 2f), 0f); paint.strokeCap = Paint.Cap.ROUND }
            val r2 = RectF(rect); r2.inset(strokePx / 2f, strokePx / 2f)
            c.drawRoundRect(r2, radius, radius, paint)
            paint.pathEffect = null; paint.strokeCap = Paint.Cap.BUTT
        }
    }

    /** Nur Außenschatten, in Koordinaten der Karte (für ShadowHost). */
    fun drawOuterOnly(c: Canvas, w: Int, h: Int) {
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        path.reset(); path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        val a = anim
        if (a != null && a.shadow) a.drawShadow(c, rect, radius, density) else Shadows.drawOuter(c, rect, radius, shadows, density, paint, path)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getOutline(outline: android.graphics.Outline) { outline.setRoundRect(bounds, radius) }
}

/**
 * Spalte einer Seite, die die Außenschatten aller Karten darin vor den Karten selbst zeichnet
 * (wie CSS: Schatten liegen unter den Karten, auch unter Nachbarkarten).
 */
class ShadowHost(ctx: android.content.Context) : android.widget.LinearLayout(ctx) {
    private val cards = java.util.WeakHashMap<View, CardSurface>()
    private val relayout = android.view.ViewTreeObserver.OnGlobalLayoutListener { invalidate() }

    init { setWillNotDraw(false) }

    fun register(v: View, s: CardSurface) {
        if (cards.put(v, s) !== s) postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalLayoutListener(relayout) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalLayoutListener(relayout); super.onDetachedFromWindow() }

    private val clip = android.graphics.Rect()

    override fun dispatchDraw(c: Canvas) {
        // ab 2.35b10: only shadows of cards in (or near) the visible part – long pages (Overview: 60+ cards) drew all of
        // them in every scroll frame, the X2 then stuttered
        val clipped = c.getClipBounds(clip)
        val m = (48 * resources.displayMetrics.density).toInt()
        val it = cards.entries.iterator()
        while (it.hasNext()) {
            val (v, s) = it.next()
            if (!v.isAttachedToWindow || Backdrop.viewOf(s) !== v) { it.remove(); continue }
            if (!v.isShown || v.width == 0) continue
            var x = 0f; var y = 0f; var cur: View = v; var ok = false
            while (true) {
                x += cur.left + cur.translationX; y += cur.top + cur.translationY
                val p = cur.parent as? View ?: break
                if (p === this) { ok = true; break }
                x -= p.scrollX; y -= p.scrollY
                cur = p
            }
            if (!ok) { it.remove(); continue }
            if (clipped && (y + v.height < clip.top - m || y > clip.bottom + m || x + v.width < clip.left - m || x > clip.right + m)) continue
            c.save(); c.translate(x, y); s.drawOuterOnly(c, v.width, v.height); c.restore()
        }
        super.dispatchDraw(c)
    }

    companion object {
        fun of(v: View): ShadowHost? {
            var p = v.parent
            while (p != null) { if (p is ShadowHost) return p; p = p.parent }
            return null
        }
    }
}
