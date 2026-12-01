package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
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
 * HP-102: bewegtes Wetter im Bildschirmschoner.
 * scene = false: nur Effekte über dem Foto (Regen, Schnee, Hagel, Blitz, Nebel, Sterne, Sonnenschein).
 * scene = true: gezeichnetes Bild ohne Foto (Himmelsverlauf, Sonne/Mond, ziehende Wolken) plus Effekte.
 */
class WeatherFx(ctx: Context, var scene: Boolean, private val effects: Boolean = true) : View(ctx) {
    var cond: String? = null
        set(v) { if (field != v) { field = v; seed() }; invalidate() }
    var night = false
        set(v) { field = v; invalidate() }
    /** Tageszeit (ab 2.27b3): day, dawn, dusk, night; aus der Sonnenhöhe (sun.sun) */
    var phase = "day"
        set(v) { field = v; invalidate() }
    /** Sonnenhöhe in Grad (sun.sun elevation), steuert die Sonnenposition in der Szene */
    var elevation = 45.0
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
    private val cloudCount get() = when (c) {
        "partlycloudy" -> 3; "cloudy", "rainy", "snowy", "snowy-rainy", "hail", "fog" -> 6
        "pouring", "lightning", "lightning-rainy", "exceptional" -> 8; "windy", "windy-variant" -> 4; else -> 0
    }

    private fun seed() {
        parts.clear(); clouds.clear()
        val r = Random(c.hashCode())
        val n = when { c == "pouring" -> 220; rain -> 130; snow -> 110; hail -> 90; stars -> 90; windy -> 40; else -> 0 }
        repeat(n) { parts += P(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 0.8f, 0.5f + r.nextFloat(), r.nextFloat() * 6.28f) }
        if (scene || fog) repeat(if (fog) 5 else cloudCount) { clouds += P(r.nextFloat(), 0.05f + r.nextFloat() * 0.35f, 0.4f + r.nextFloat() * 0.6f, 0.7f + r.nextFloat() * 0.8f, 0f) }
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
        if (scene) drawSky(cv, w, h, t) else if (!photoMatchesPhase) tint(cv, w, h)
        if (!effects) return  // Stil „photo“: nur Tageszeit-Tönung, keine Bewegung
        drawClouds(cv, w, h, dt)
        if (sun && !scene) {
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
                    p.y += dt * 0.08f * p.v; p.x += dt * 0.02f * sin(t + p.ph).toFloat()
                    if (p.y > 1.02f) { p.y = -0.02f; p.x = Random.nextFloat() }
                    paint.color = Color.argb(220, 255, 255, 255)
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
                    p.y += dt * sp * p.v; p.x += dt * 0.08f * p.v
                    if (p.y > 1.02f) { p.y = -0.05f; p.x = Random.nextFloat() - 0.05f }
                    paint.color = Color.argb(150, 200, 220, 255); paint.strokeWidth = dens * (0.8f + p.s * 0.6f)
                    val len = h * 0.03f * p.v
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
        if (fog) {
            paint.shader = LinearGradient(0f, h * 0.4f, 0f, h, Color.TRANSPARENT, Color.argb(120, 220, 220, 225), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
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
    private fun tint(cv: Canvas, w: Float, h: Float) {
        when (phase) {
            "night" -> { paint.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(170, 6, 10, 32), Color.argb(130, 12, 18, 45), Shader.TileMode.CLAMP) }
            "dawn" -> { paint.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(90, 40, 50, 110), Color.argb(110, 255, 160, 110), Shader.TileMode.CLAMP) }
            "dusk" -> { paint.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(110, 40, 30, 90), Color.argb(130, 255, 115, 70), Shader.TileMode.CLAMP) }
            else -> return
        }
        cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
    }

    /** Himmel nach Wetter und Tageszeit (Farbverläufe angelehnt an Wetter-Apps: Blau am Tag, Rosa-Orange am Horizont in der Dämmerung). */
    private fun drawSky(cv: Canvas, w: Float, h: Float, t: Double) {
        val grey = storm || c == "pouring" || rain || hail || c == "cloudy" || fog || snow
        val cols: IntArray = when (phase) {
            "night" -> if (grey) intArrayOf(0xFF14171F.toInt(), 0xFF262B36.toInt()) else intArrayOf(0xFF050A1F.toInt(), 0xFF0E1A3D.toInt(), 0xFF1F2E5C.toInt())
            "dawn" -> if (grey) intArrayOf(0xFF4A5063.toInt(), 0xFF8C7F86.toInt()) else intArrayOf(0xFF27396B.toInt(), 0xFF8A6FA6.toInt(), 0xFFF2A07B.toInt(), 0xFFFFD29A.toInt())
            "dusk" -> if (grey) intArrayOf(0xFF3C3F52.toInt(), 0xFF7E6A6E.toInt()) else intArrayOf(0xFF1C2350.toInt(), 0xFF6B4A8C.toInt(), 0xFFE8735A.toInt(), 0xFFFFB067.toInt())
            else -> when {
                storm || c == "pouring" -> intArrayOf(0xFF2B3140.toInt(), 0xFF4A5263.toInt())
                rain || hail || c == "cloudy" || fog -> intArrayOf(0xFF59657A.toInt(), 0xFF8D97A8.toInt())
                snow -> intArrayOf(0xFF8E9BB0.toInt(), 0xFFD5DCE6.toInt())
                else -> intArrayOf(0xFF1F6FD1.toInt(), 0xFF4C97E6.toInt(), 0xFFA8D4F7.toInt())
            }
        }
        paint.shader = LinearGradient(0f, 0f, 0f, h, cols, null, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        val r = min(w, h) * 0.09f
        // Sonne wandert mit der Höhe: Horizont (0°) bei 80 % der Höhe, 60° und mehr oben
        val e = elevation.coerceIn(-8.0, 60.0).toFloat()
        val cx = w * 0.72f; val cy = h * (0.8f - 0.65f * (e.coerceAtLeast(0f) / 60f))
        val showSun = phase != "night" && (sun || c == "windy" || c == "windy-variant" || c == "clear-night" || (phase != "day" && !grey))
        if (showSun) {
            val warm = phase == "dawn" || phase == "dusk"
            val glow = if (warm) Color.argb(150, 255, 170, 90) else Color.argb(110, 255, 220, 120)
            paint.shader = RadialGradient(cx, cy, r * (if (warm) 4.5f else 3.2f), glow, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, r * 4.5f, paint); paint.shader = null
            paint.color = if (warm) 0xFFFFB45A.toInt() else 0xFFFFD45A.toInt()
            cv.drawCircle(cx, cy, r * (1f + 0.03f * sin(t * 1.2).toFloat()), paint)
        }
        if (phase == "night" && !grey) {
            paint.color = 0xFFF1EBD0.toInt(); cv.drawCircle(w * 0.78f, h * 0.22f, r * 0.8f, paint)
            paint.color = cols[0]; cv.drawCircle(w * 0.78f + r * 0.35f, h * 0.22f - r * 0.2f, r * 0.7f, paint)
        }
    }

    private fun drawClouds(cv: Canvas, w: Float, h: Float, dt: Float) {
        if (clouds.isEmpty()) return
        val dark = storm || c == "pouring"
        for (k in clouds) {
            k.x += dt * 0.01f * k.v * (if (windy) 4f else 1f)
            if (k.x > 1.3f) k.x = -0.4f
            val cw = w * 0.28f * k.s; val ch = cw * 0.38f
            val x = k.x * w; val y = k.y * h
            val col = when { fog -> Color.argb(70, 230, 230, 235); dark -> Color.argb(scene.alpha(235, 110), 90, 95, 110); else -> Color.argb(scene.alpha(240, 90), 245, 247, 250) }
            paint.color = col
            cv.drawOval(x, y, x + cw, y + ch, paint)
            cv.drawCircle(x + cw * 0.35f, y + ch * 0.25f, ch * 0.55f, paint)
            cv.drawCircle(x + cw * 0.62f, y + ch * 0.15f, ch * 0.7f, paint)
        }
    }

    private fun Boolean.alpha(on: Int, off: Int) = if (this) on else off
}
