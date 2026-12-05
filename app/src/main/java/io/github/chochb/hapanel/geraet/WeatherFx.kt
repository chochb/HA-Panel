package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * HP-102: bewegtes Wetter über dem Schoner-Foto (Regen, Schnee, Hagel, Blitz, Nebel, Sterne, Sonnenschein) und
 * Tageszeit-Tönung. Ab 2.30 nur noch über Fotos: das gezeichnete Wetterbild (Stil „Animiert“, SkyRenderer) ist entfernt.
 */
class WeatherFx(ctx: Context, private val effects: Boolean = true) : View(ctx) {
    var cond: String? = null
        set(v) { if (field != v) { field = v; seed() }; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    /** Tageszeit (ab 2.27b3): day, dawn, dusk, night; aus der Sonnenhöhe (sun.sun) */
    var phase = "day"
        set(v) { field = v; invalidate() }
    /** Foto passt schon zur Tageszeit (eigenes Nacht-/Dämmerungsfoto): keine Tönung */
    var photoMatchesPhase = false
        set(v) { field = v; invalidate() }

    private class P(var x: Float, var y: Float, var v: Float, var s: Float, var ph: Float)
    private val parts = ArrayList<P>()
    private val clouds = ArrayList<P>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var last = 0L
    private var flash = 0f

    private val c get() = cond ?: ""
    private val rain get() = c == "rainy" || c == "pouring" || c == "lightning-rainy" || c == "snowy-rainy" || c == "exceptional"
    private val snow get() = c == "snowy" || c == "snowy-rainy"
    private val hail get() = c == "hail"
    private val storm get() = c == "lightning" || c == "lightning-rainy" || c == "exceptional"
    private val fog get() = c == "fog"
    private val stars get() = c == "clear-night" || (night && (c == "partlycloudy" || c == "sunny"))
    private val sun get() = !night && (c == "sunny" || c == "partlycloudy")
    private val windy get() = c == "windy" || c == "windy-variant"

    private fun seed() {
        parts.clear(); clouds.clear()
        val r = Random(c.hashCode())
        val n = when { c == "pouring" -> 220; rain -> 130; snow -> 110; hail -> 90; stars -> 90; windy -> 40; else -> 0 }
        repeat(n) { parts += P(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 0.8f, 0.5f + r.nextFloat(), r.nextFloat() * 6.28f) }
        last = 0L
    }

    override fun onDraw(cv: Canvas) {
        if (cond == null) return
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else min(0.1f, (now - last) / 1000f)
        last = now
        val t = now / 1000.0
        // ab 2.33b1: passende Nacht-/Dämmerungsfotos (Pixabay) auch leicht abdunkeln – viele sind hell belichtet
        tint(cv, w, h, light = photoMatchesPhase)
        if (!effects) return  // Stil „photo“: nur Tageszeit-Tönung, keine Bewegung
        drawClouds(cv, w, h, dt)
        if (sun) {
            // sanftes Licht oben rechts
            paint.shader = RadialGradient(w * 0.85f, h * 0.1f, w * 0.5f, Color.argb((40 + 20 * sin(t * 0.8)).toInt(), 255, 230, 160), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
        paint.style = Paint.Style.FILL
        val dens = resources.displayMetrics.density
        for (p in parts) {
            when {
                stars -> {
                    val a = (0.5 + 0.5 * sin(t * 1.5 * p.v + p.ph)).toFloat()
                    paint.color = Color.argb((a * 220).toInt(), 255, 255, 255)
                    cv.drawCircle(p.x * w, p.y * h * 0.6f, dens * (0.6f + p.s), paint)
                }
                snow && (!rain || p.ph < 3.14f) -> {
                    p.y += dt * 0.08f * p.v * p.s; p.x += dt * 0.02f * p.s * sin(t + p.ph).toFloat()
                    if (p.y > 1.02f) { p.y = -0.02f; p.x = Random.nextFloat() }
                    paint.color = Color.argb((120 + 100 * (p.s - 0.5f)).toInt().coerceIn(90, 235), 255, 255, 255)
                    cv.drawCircle(p.x * w, p.y * h, dens * (1.2f + p.s * 1.6f), paint)
                }
                hail -> {
                    p.y += dt * 0.9f * p.v
                    if (p.y > 1.02f) { p.y = -0.02f; p.x = Random.nextFloat() }
                    paint.color = Color.argb(230, 235, 245, 255)
                    cv.drawCircle(p.x * w, p.y * h, dens * (1.5f + p.s), paint)
                }
                rain -> {
                    val sp = if (c == "pouring") 1.6f else 1.1f
                    p.y += dt * sp * p.v * p.s; p.x += dt * 0.08f * p.v * p.s
                    if (p.y > 1.02f) { p.y = -0.05f; p.x = Random.nextFloat() - 0.05f }
                    paint.color = Color.argb((60 + 110 * (p.s - 0.5f)).toInt().coerceIn(40, 190), 200, 220, 255); paint.strokeWidth = dens * (0.5f + p.s * 0.8f)
                    val len = h * 0.035f * p.v * p.s
                    cv.drawLine(p.x * w, p.y * h, p.x * w + len * 0.08f, p.y * h + len, paint)
                }
                windy -> {
                    p.x += dt * 0.35f * p.v
                    if (p.x > 1.1f) { p.x = -0.1f; p.y = Random.nextFloat() }
                    paint.color = Color.argb(90, 255, 255, 255); paint.strokeWidth = dens * 1.2f
                    val yy = p.y * h + sin(t * 2 + p.ph).toFloat() * dens * 6
                    cv.drawLine(p.x * w, yy, p.x * w + w * 0.08f * p.s, yy, paint)
                }
            }
        }
        if (fog) drawFog(cv, w, h, t)
        if (storm) {
            if (flash <= 0f && Random.nextFloat() < dt / 6f) flash = 1f
            if (flash > 0f) {
                cv.drawColor(Color.argb((flash * flash * 170).toInt(), 255, 255, 255))
                flash -= dt * 4f
            }
        }
        if (isShown) postInvalidateDelayed(33)
    }

    /** Tageszeit über dem Foto: Nacht dunkelblau, Morgen/Abend warmer Horizont (Fotos sind meist bei Tag aufgenommen). */
    private fun tint(cv: Canvas, w: Float, h: Float, light: Boolean = false) {
        when (phase) {
            "night" -> { paint.shader = if (light) LinearGradient(0f, 0f, 0f, h, Color.argb(120, 4, 6, 20), Color.argb(90, 6, 10, 28), Shader.TileMode.CLAMP)
                else LinearGradient(0f, 0f, 0f, h, Color.argb(170, 6, 10, 32), Color.argb(130, 12, 18, 45), Shader.TileMode.CLAMP) }
            "dawn" -> { paint.shader = if (light) LinearGradient(0f, 0f, 0f, h, Color.argb(50, 10, 14, 40), Color.argb(30, 20, 16, 30), Shader.TileMode.CLAMP)
                else LinearGradient(0f, 0f, 0f, h, Color.argb(90, 40, 50, 110), Color.argb(110, 255, 160, 110), Shader.TileMode.CLAMP) }
            "dusk" -> { paint.shader = if (light) LinearGradient(0f, 0f, 0f, h, Color.argb(60, 10, 10, 36), Color.argb(40, 20, 12, 28), Shader.TileMode.CLAMP)
                else LinearGradient(0f, 0f, 0f, h, Color.argb(110, 40, 30, 90), Color.argb(130, 255, 115, 70), Shader.TileMode.CLAMP) }
            else -> return
        }
        cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
    }

    // ---- Nebel (2.31b1): weiche Schwaden aus kachelbarem fBm-Rauschen statt Ellipsen ----

    private var fogLayers: List<Bitmap>? = null
    private val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fogM = Matrix()

    /** Zwei Schwaden-Ebenen (fern/nah) mit eigener Drift, darüber ein gleichmäßiger Schleier, unten dichter. */
    private fun drawFog(cv: Canvas, w: Float, h: Float, t: Double) {
        val layers = fogLayers ?: listOf(
            fogBitmap(11, 256, 192, 3, 4, 0.30f, 0.85f),
            fogBitmap(23, 256, 192, 2, 3, 0.05f, 1.0f)).also { fogLayers = it }
        val dark = night || phase == "night"
        // Schleier: Grundtrübung, Richtung Boden dichter
        paint.shader = LinearGradient(0f, 0f, 0f, h,
            // ab 2.33b1: nachts dunkler Dunst statt grauem Schleier (hellte dunkle Fotos auf)
            if (dark) Color.argb(70, 30, 34, 46) else Color.argb(80, 205, 208, 212),
            if (dark) Color.argb(110, 40, 46, 60) else Color.argb(140, 220, 222, 225), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        val speeds = floatArrayOf(0.006f, 0.014f)   // Bildbreiten pro Sekunde
        val alphas = intArrayOf(if (dark) 120 else 170, if (dark) 140 else 200)
        for ((i, bm) in layers.withIndex()) {
            // gleichmäßig auf 1,6 × längere Seite vergrößern (Schwaden flach, auch im Hochformat), unten bündig,
            // waagerecht wiederholen und driften, senkrecht leicht wiegen
            val k = maxOf(w, h) * 1.6f / bm.width
            val dx = ((t * speeds[i] * w * (if (i == 0) 1 else -1)) % (bm.width * k)).toFloat()
            val dy = h - bm.height * k + (sin(t * 0.05 + i * 2.0) * h * 0.015).toFloat()
            fogM.setScale(k, k); fogM.postTranslate(dx, dy)
            val sh = BitmapShader(bm, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(fogM)
            fogPaint.shader = sh
            fogPaint.alpha = alphas[i]
            fogPaint.colorFilter = if (dark) android.graphics.PorterDuffColorFilter(Color.rgb(64, 70, 86), android.graphics.PorterDuff.Mode.MULTIPLY) else null
            cv.drawRect(0f, 0f, w, h, fogPaint)
        }
        fogPaint.shader = null
    }

    /**
     * Weißes Rauschbild mit Deckkraft aus fBm (waagerecht nahtlos kachelbar), sanft weichgezeichnet durch die
     * Vergrößerung. [top]/[bottom]: Dichte oben/unten.
     */
    private fun fogBitmap(seed: Int, bw: Int, bh: Int, px: Int, py: Int, top: Float, bottom: Float): Bitmap {
        val oct = 5
        val pix = IntArray(bw * bh)
        val r = Random(seed)
        val grids = List(oct) { o -> val gx = px shl o; val gy = py shl o; Triple(gx, gy, FloatArray(gx * (gy + 1)) { r.nextFloat() }) }
        for (j in 0 until bh) {
            val v = j / (bh - 1f)
            val dens = top + (bottom - top) * v * v * (3 - 2 * v)
            for (i in 0 until bw) {
                val u = i / bw.toFloat()
                var sum = 0f; var amp = 1f; var tot = 0f
                for ((gx, gy, g) in grids) {
                    val x = u * gx; val y = v * gy
                    val x0 = x.toInt(); val y0 = y.toInt().coerceAtMost(gy - 1)
                    val fx = x - x0; val fy = y - y0
                    val ax = fx * fx * (3 - 2 * fx); val ay = fy * fy * (3 - 2 * fy)
                    val x1 = (x0 + 1) % gx; val xa = x0 % gx
                    val a = g[y0 * gx + xa]; val b = g[y0 * gx + x1]
                    val c = g[(y0 + 1) * gx + xa]; val d = g[(y0 + 1) * gx + x1]
                    sum += amp * ((a + (b - a) * ax) + ((c + (d - c) * ax) - (a + (b - a) * ax)) * ay)
                    tot += amp; amp *= 0.5f
                }
                // Kontrast anheben, dann weich auslaufen lassen: Schwaden mit Lücken
                val n = ((sum / tot - 0.5f) * 2.2f + 0.5f).coerceIn(0f, 1f)
                val s = n * n * (3 - 2 * n)
                val al = (s * dens).coerceIn(0f, 1f)
                pix[j * bw + i] = Color.argb((al * 255).toInt(), 255, 255, 255)
            }
        }
        return Bitmap.createBitmap(pix, bw, bh, Bitmap.Config.ARGB_8888)
    }

    private fun drawClouds(cv: Canvas, w: Float, h: Float, dt: Float) {
        if (clouds.isEmpty()) return
        val dark = storm || c == "pouring"
        for (k in clouds) {
            k.x += dt * 0.01f * k.v * (if (windy) 4f else 1f)
            if (k.x > 1.3f) k.x = -0.4f
            val cw = w * 0.28f * k.s; val ch = cw * 0.38f
            val x = k.x * w; val y = k.y * h
            // ab 2.33b1: nachts dunkle Wolken (vorher fast weiß), in der Dämmerung gedämpft
            val col = when {
                night || phase == "night" -> Color.argb(100, 38, 42, 56)
                dark -> Color.argb(110, 90, 95, 110)
                phase == "dawn" || phase == "dusk" -> Color.argb(85, 170, 165, 175)
                else -> Color.argb(90, 245, 247, 250)
            }
            paint.color = col
            cv.drawOval(x, y, x + cw, y + ch, paint)
            cv.drawCircle(x + cw * 0.35f, y + ch * 0.25f, ch * 0.55f, paint)
            cv.drawCircle(x + cw * 0.62f, y + ch * 0.15f, ch * 0.7f, paint)
        }
    }
}
