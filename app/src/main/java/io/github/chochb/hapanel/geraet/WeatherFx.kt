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
    /** ab 2.29b11: gerenderter Himmel für scene = true */
    private val sky by lazy { SkyRenderer(resources.displayMetrics.density) }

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
        if (scene) {
            sky.cond = c; sky.elevation = elevation; sky.rising = rising; sky.now = System.currentTimeMillis()
            sky.draw(cv, w, h, t, dt)
        } else if (!photoMatchesPhase) tint(cv, w, h)
        if (!effects) return  // Stil „photo“: nur Tageszeit-Tönung, keine Bewegung
        if (!scene) drawClouds(cv, w, h, dt)
        if (sun && !scene) {
            // sanftes Licht oben rechts
            paint.shader = RadialGradient(w * 0.85f, h * 0.1f, w * 0.5f, Color.argb((40 + 20 * sin(t * 0.8)).toInt(), 255, 230, 160), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
        paint.style = Paint.Style.FILL
        val dens = resources.displayMetrics.density
        for (p in parts) {
            when {
                stars && scene -> {}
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
        if (fog) {
            paint.shader = LinearGradient(0f, h * 0.4f, 0f, h, Color.TRANSPARENT, Color.argb(120, 220, 220, 225), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
        if (storm && !scene) {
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

    /** Himmel nach Wetter und Tageszeit. Farbverläufe aus der Nimbus Weather Card (MIT, (c) 2024 Gerasimos Fokaefs):
     *  klarer Himmel nach Sonnenhöhe (Morgen- und Abendreihe getrennt), sonst je Wetterlage Tag/Nacht, in der Dämmerung gemischt. */
    private fun drawSky(cv: Canvas, w: Float, h: Float, t: Double) {
        val clear = c == "sunny" || c == "clear-night" || c == "partlycloudy" || c == "windy" || c == "windy-variant"
        val el = elevation
        val cols: IntArray = if (clear && c != "partlycloudy") skyByElevation(el, rising) else {
            val (day, nightCols) = conditionSky()
            // Dämmerung: -6° … +6° zwischen Nacht- und Tagfarben
            val k = ((el + 6.0) / 12.0).coerceIn(0.0, 1.0).toFloat()
            if (c == "partlycloudy" && el > 6) skyByElevation(el, rising)
            else IntArray(2) { lerp(nightCols[it], day[it], k) }
        }
        paint.shader = LinearGradient(0f, 0f, w * 0.09f, h, cols, if (cols.size == 4) floatArrayOf(0f, 0.35f, 0.65f, 1f) else null, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        val r = min(w, h) * 0.09f
        // Sonne wandert mit der Höhe: Horizont (0°) bei 80 % der Höhe, 60° und mehr oben
        val e = el.coerceIn(-8.0, 60.0).toFloat()
        val cx = w * 0.78f; val cy = h * (0.8f - 0.65f * (e.coerceAtLeast(0f) / 60f))
        val grey = !clear
        if (el > -1 && (clear || el < 12) && !(storm || c == "pouring")) {
            // Sonnenhof wie Nimbus: Aufgang golden-rot, Untergang rosa-violett, tagsüber weiß-gelb
            val glow = when {
                el < 5 && rising -> intArrayOf(Color.argb(255, 255, 255, 200), Color.argb(235, 255, 180, 40), Color.argb(190, 255, 80, 20), Color.argb(140, 140, 60, 100), Color.TRANSPARENT)
                el < 5 -> intArrayOf(Color.argb(255, 255, 248, 205), Color.argb(235, 255, 190, 66), Color.argb(184, 255, 102, 48), Color.argb(107, 174, 72, 124), Color.TRANSPARENT)
                el < 20 -> intArrayOf(Color.argb(255, 255, 255, 210), Color.argb(235, 255, 210, 80), Color.argb(166, 255, 180, 60), Color.argb(102, 180, 170, 140), Color.TRANSPARENT)
                else -> intArrayOf(Color.argb(255, 255, 255, 250), Color.argb(217, 255, 250, 200), Color.argb(140, 220, 235, 255), Color.argb(64, 150, 200, 240), Color.TRANSPARENT)
            }
            val gr = r * 4f * (if (grey) 0.6f else 1f)
            paint.shader = RadialGradient(cx, cy, gr, glow, floatArrayOf(0f, 0.08f, 0.21f, 0.46f, 0.72f), Shader.TileMode.CLAMP)
            paint.alpha = if (grey) 120 else 255
            cv.drawCircle(cx, cy, gr, paint); paint.shader = null; paint.alpha = 255
            if (!grey) { paint.color = glow[0]; cv.drawCircle(cx, cy, r * 0.55f * (1f + 0.03f * sin(t * 1.2).toFloat()), paint) }
        }
        if (el < -4 && clear) {
            paint.color = 0xFFF1EBD0.toInt(); cv.drawCircle(w * 0.78f, h * 0.18f, r * 0.8f, paint)
            paint.color = cols[0]; cv.drawCircle(w * 0.78f + r * 0.35f, h * 0.18f - r * 0.2f, r * 0.7f, paint)
        }
    }

    /** Sonne steigt (Vormittag) – sonst Nachmittag/Abend (Farbreihe der Nimbus Weather Card). */
    var rising = true
        set(v) { field = v; invalidate() }

    private fun lerp(a: Int, b: Int, k: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt())

    private fun conditionSky(): Pair<IntArray, IntArray> = when {
        storm -> intArrayOf(0xFF121226.toInt(), 0xFF34346E.toInt()) to intArrayOf(0xFF080812.toInt(), 0xFF1A1A40.toInt())
        rain || hail -> intArrayOf(0xFF243445.toInt(), 0xFF435D6F.toInt()) to intArrayOf(0xFF0F1A24.toInt(), 0xFF1E3040.toInt())
        snow -> intArrayOf(0xFF8AACCA.toInt(), 0xFF6A92B5.toInt()) to intArrayOf(0xFF1A2540.toInt(), 0xFF384868.toInt())
        fog -> intArrayOf(0xFF4A5A6A.toInt(), 0xFF6A7A8A.toInt()) to intArrayOf(0xFF1A2030.toInt(), 0xFF3A4560.toInt())
        c == "partlycloudy" -> intArrayOf(0xFF5AAAF5.toInt(), 0xFFB7D8F8.toInt()) to intArrayOf(0xFF1A2540.toInt(), 0xFF2E4060.toInt())
        c == "exceptional" -> intArrayOf(0xFF39424C.toInt(), 0xFF596572.toInt()) to intArrayOf(0xFF151924.toInt(), 0xFF2B3040.toInt())
        else -> intArrayOf(0xFF5C7EA8.toInt(), 0xFFA8C0D8.toInt()) to intArrayOf(0xFF1A2540.toInt(), 0xFF2E4060.toInt())  // cloudy
    }

    private companion object {
        // Sonnenhöhe → 4 Farbstopps (0/35/65/100 %), Werte aus nimbus-weather-card.js (_skyGradient), MIT
        val ANCH = doubleArrayOf(-30.0, -18.0, -12.0, -6.0, -0.5, 2.0, 5.0, 12.0, 20.0, 35.0, 55.0)
        val SET = arrayOf(
            "041026 091831 091831 141d3c", "031025 09142b 09142b 151634", "050b20 111331 111331 2d183a", "09152c 24194a 24194a 553060",
            "111f40 56305e a4545a 5b315a", "172042 7e375d e1783d 705070", "264f88 c45d36 78a3d6 6aa6d4", "2269b5 e09454 72b4e4 9bc9ec",
            "1a72c8 b8a0c8 75b9e8 92cff0", "1476d0 2a90d8 5ab0e8 88c8f5", "1070cc 1888e8 28a0f0 60c0ff")
        val RISE = arrayOf(
            "041026 091831 091831 141d3c", "031025 07172f 07172f 101a39", "041029 0a1938 0a1938 131e3f", "071428 0d1f45 0d1f45 162040",
            "1a2845 c75020 f08030 e06828", "0f1d3d c95b28 dc7838 553a78", "1a3868 cd5824 689ad8 4378b0", "1a5090 d46828 6090d0 4a80c0",
            "1a68b0 9090c0 5ba0d8 80b8e0", "1476d0 2a90d8 5ab0e8 88c8f5", "1070cc 1888e8 28a0f0 60c0ff")
        fun parse(row: String) = row.split(' ').map { (0xFF000000 or it.toLong(16)).toInt() }.toIntArray()
        val SETC = SET.map(::parse); val RISEC = RISE.map(::parse)
    }

    private fun skyByElevation(el: Double, rising: Boolean): IntArray {
        val rows = if (rising) RISEC else SETC
        val e = el.coerceIn(ANCH.first(), ANCH.last())
        var i = 0
        while (i < ANCH.size - 2 && e > ANCH[i + 1]) i++
        val k = ((e - ANCH[i]) / (ANCH[i + 1] - ANCH[i])).coerceIn(0.0, 1.0).toFloat()
        return IntArray(4) { lerp(rows[i][it], rows[i + 1][it], k) }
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
