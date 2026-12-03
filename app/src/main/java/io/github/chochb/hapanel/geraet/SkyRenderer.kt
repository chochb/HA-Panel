package io.github.chochb.hapanel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * ab 2.29b11: gerenderter Wetterhimmel für den Stil „Animiert“ (Vorbild: Wetter-Apps mit live berechneter Szene).
 * Himmelsverlauf nach Sonnenhöhe, zur Bewölkung hin entsättigt; Wolken als weiche, vorab gerechnete Texturen in drei
 * Ebenen (fern/mittel/nah) mit eigener Geschwindigkeit, beleuchtet nach Tageszeit; Sonne mit Hof, Mond mit echter
 * Phase, Sterne, Nebelbänke, Blitz mit Einschlag. Zeichnet nur auf ein Canvas (ohne View), damit es testbar bleibt.
 */
class SkyRenderer(private val density: Float) {
    var cond = ""
    var elevation = 45.0
    var rising = true
    /** Uhrzeit für die Mondphase (ms). */
    var now = System.currentTimeMillis()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private class Layer(val bmp: Bitmap, val top: Float, val height: Float, val speed: Float, val alpha: Int, var off: Float)
    private var layers: List<Layer> = emptyList()
    private var fogLayers: List<Layer> = emptyList()
    private var builtKey = ""
    private var flash = 0f
    private var bolt: Path? = null
    private val path = Path()
    private val rect = RectF()
    private val stars: List<FloatArray> = Random(7).let { r -> List(110) { floatArrayOf(r.nextFloat(), r.nextFloat() * 0.65f, 0.4f + r.nextFloat(), r.nextFloat() * 6.28f) } }

    private val storm get() = cond == "lightning" || cond == "lightning-rainy" || cond == "exceptional"
    private val wet get() = cond in setOf("rainy", "pouring", "lightning-rainy", "snowy-rainy", "hail", "exceptional")

    /** Bewölkung 0 … 1 je Wetterlage. */
    fun cover(): Float = when (cond) {
        "sunny", "clear-night" -> 0f; "partlycloudy" -> 0.35f; "windy" -> 0.3f; "windy-variant" -> 0.6f
        "fog" -> 0.55f; "cloudy" -> 0.85f; "snowy" -> 0.85f; "rainy" -> 0.9f; "snowy-rainy" -> 0.9f; "hail" -> 0.95f
        "lightning" -> 0.95f; "pouring", "lightning-rainy", "exceptional" -> 1f; else -> 0.5f
    }

    fun draw(cv: Canvas, w: Float, h: Float, t: Double, dt: Float) {
        val cover = cover()
        val el = elevation
        // 1) Himmel: klarer Verlauf nach Sonnenhöhe, mit der Bewölkung zu Grau (Gewitter dunkler)
        val clear = skyByElevation(el, rising)
        val snow = cond == "snowy"
        val darkK = if (storm) 0.55f else if (wet) 0.8f else if (snow) 1.08f else 0.95f
        val fogC = lerp(Color.rgb(150, 158, 170), lit(el), 0.45f)
        val sky = IntArray(4) { i -> if (cond == "fog") lerp(clear[i], lerp(fogC, Color.rgb(200, 205, 212), i / 4f * (if (el > 0) 1f else 0.3f)), 0.82f)
            else lerp(clear[i], grey(clear[i], darkK), (cover * 0.92f).coerceIn(0f, 1f)) }
        paint.shader = LinearGradient(0f, 0f, 0f, h, sky, floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        // 2) Sterne (ab bürgerlicher Dämmerung, nur bei Lücken)
        val starK = (((-el - 4.0) / 10.0).coerceIn(0.0, 1.0) * (1f - cover * 1.1f).coerceAtLeast(0f)).toFloat()
        if (starK > 0.02f) for (s in stars) {
            val a = (0.55 + 0.45 * sin(t * 1.3 * s[2] + s[3])).toFloat() * starK
            paint.color = Color.argb((a * 230).toInt(), 255, 255, 255)
            cv.drawCircle(s[0] * w, s[1] * h, density * (0.5f + s[2] * 0.8f), paint)
        }
        // 3) Sonne bzw. Mond (hinter den Wolken)
        val r = min(w, h) * 0.075f
        if (el > -3) drawSun(cv, w, h, r, el, cover, t)
        else drawMoon(cv, w, h, r, cover, sky[0])
        // 4) Wolken
        ensureLayers(w, h)
        for (l in layers) drawLayer(cv, l, w, dt)
        // 5) Nebelbänke unten
        if (cond == "fog") {
            for (l in fogLayers) drawLayer(cv, l, w, dt)
            paint.shader = LinearGradient(0f, h * 0.3f, 0f, h, Color.TRANSPARENT, Color.argb(170, Color.red(fogC), Color.green(fogC), Color.blue(fogC)), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
        // 6) Blitz: kurzer Einschlag und Aufhellen
        if (storm) {
            if (flash <= 0f && Random.nextFloat() < dt / 5f) { flash = 1f; bolt = makeBolt(w, h) }
            if (flash > 0f) {
                cv.drawColor(Color.argb((flash * flash * 150).toInt(), 230, 235, 255))
                bolt?.takeIf { flash > 0.45f }?.let { b ->
                    paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
                    paint.color = Color.argb(90, 190, 200, 255); paint.strokeWidth = density * 7f; cv.drawPath(b, paint)
                    paint.color = Color.argb(255, 250, 250, 255); paint.strokeWidth = density * 2f; cv.drawPath(b, paint)
                    paint.style = Paint.Style.FILL
                }
                flash -= dt * 3.5f
            }
        }
    }

    private fun drawLayer(cv: Canvas, l: Layer, w: Float, dt: Float) {
        l.off = (l.off + dt * l.speed) % 1f
        val bw = w * 1.6f
        val x0 = -l.off * bw
        paint.alpha = l.alpha
        rect.set(x0, l.top, x0 + bw, l.top + l.height); cv.drawBitmap(l.bmp, null, rect, paint)
        rect.set(x0 + bw, l.top, x0 + 2 * bw, l.top + l.height); cv.drawBitmap(l.bmp, null, rect, paint)
        paint.alpha = 255
    }

    private fun drawSun(cv: Canvas, w: Float, h: Float, r: Float, el: Double, cover: Float, t: Double) {
        val e = el.coerceIn(-3.0, 60.0).toFloat()
        val cx = w * 0.76f; val cy = h * (0.78f - 0.62f * (e.coerceAtLeast(0f) / 60f))
        val vis = (1f - cover * 0.95f).coerceIn(0f, 1f)
        if (vis < 0.03f) {
            // nur ein heller Fleck in der Wolkendecke
            paint.shader = RadialGradient(cx, cy, r * 5f, Color.argb((70 * (1f - cover * 0.6f)).toInt(), 255, 250, 235), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, r * 5f, paint); paint.shader = null; return
        }
        val low = e < 8f
        val glow = if (low) intArrayOf(Color.argb(255, 255, 245, 210), Color.argb(220, 255, 190, 90), Color.argb(150, 255, 110, 50), Color.argb(60, 200, 80, 90), Color.TRANSPARENT)
            else intArrayOf(Color.argb(255, 255, 255, 245), Color.argb(200, 255, 250, 215), Color.argb(110, 255, 240, 200), Color.argb(40, 220, 235, 255), Color.TRANSPARENT)
        val gr = r * (if (low) 6f else 5f)
        paint.shader = RadialGradient(cx, cy, gr, glow, floatArrayOf(0f, 0.09f, 0.22f, 0.5f, 1f), Shader.TileMode.CLAMP)
        paint.alpha = (255 * vis).toInt(); cv.drawCircle(cx, cy, gr, paint); paint.shader = null
        paint.color = glow[0]; paint.alpha = (255 * vis).toInt()
        cv.drawCircle(cx, cy, r * 0.5f * (1f + 0.02f * sin(t * 1.1).toFloat()), paint); paint.alpha = 255
    }

    /** Mondphase 0 … 1 (0 = Neumond, 0,5 = Vollmond), Bezug Neumond 6.1.2000 18:14 UTC. */
    fun moonPhase(ms: Long = now): Double {
        val days = (ms - 947182440000L) / 86_400_000.0
        val p = days / 29.530588853
        return p - floor(p)
    }

    private fun drawMoon(cv: Canvas, w: Float, h: Float, r: Float, cover: Float, skyTop: Int) {
        val vis = (1f - cover * 1.05f).coerceIn(0f, 1f)
        val cx = w * 0.74f; val cy = h * 0.2f
        val p = moonPhase()
        val glowA = (60 * vis * (1 - abs(p - 0.5) * 1.6)).toFloat().coerceAtLeast(0f)
        if (glowA > 1f) {
            paint.shader = RadialGradient(cx, cy, r * 5f, Color.argb(glowA.toInt(), 230, 235, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            cv.drawCircle(cx, cy, r * 5f, paint); paint.shader = null
        }
        if (vis < 0.05f) return
        val mr = r * 0.62f
        // Erdschein: ganze Scheibe ganz schwach
        paint.color = lerp(skyTop, Color.rgb(200, 205, 220), 0.18f); paint.alpha = (255 * vis).toInt()
        cv.drawCircle(cx, cy, mr, paint)
        val k = cos(2 * PI * p).toFloat()  // 1 = Neumond, -1 = Vollmond
        val waxing = p < 0.5
        rect.set(cx - mr, cy - mr, cx + mr, cy + mr)
        path.reset(); path.moveTo(cx, cy - mr)
        path.arcTo(rect, -90f, if (waxing) 180f else -180f)
        val ex = mr * abs(k)
        val er = RectF(cx - ex, cy - mr, cx + ex, cy + mr)
        // Terminator: Sichel wölbt sich zur beleuchteten Seite, Dreiviertel zur dunklen
        val sweep = if (waxing) (if (k > 0) -180f else 180f) else (if (k > 0) 180f else -180f)
        path.arcTo(er, 90f, sweep)
        path.close()
        paint.color = Color.rgb(242, 238, 222); paint.alpha = (255 * vis).toInt()
        cv.drawPath(path, paint); paint.alpha = 255
    }

    private fun makeBolt(w: Float, h: Float): Path {
        val p = Path(); var x = w * (0.2f + Random.nextFloat() * 0.6f); var y = h * 0.12f
        p.moveTo(x, y)
        while (y < h * 0.72f) { x += (Random.nextFloat() - 0.5f) * w * 0.06f; y += h * (0.03f + Random.nextFloat() * 0.05f); p.lineTo(x, y) }
        return p
    }

    // ---- Wolken-Texturen ----

    /** Licht auf den Wolken nach Sonnenhöhe: Tag weiß, tief warm, Dämmerung rosa, Nacht blaugrau. */
    private fun lit(el: Double): Int = when {
        el > 15 -> Color.rgb(250, 251, 253)
        el > 4 -> lerp(Color.rgb(255, 214, 170), Color.rgb(250, 251, 253), ((el - 4) / 11).toFloat())
        el > -2 -> lerp(Color.rgb(236, 150, 140), Color.rgb(255, 214, 170), ((el + 2) / 6).toFloat())
        el > -8 -> lerp(Color.rgb(70, 78, 110), Color.rgb(236, 150, 140), ((el + 8) / 6).toFloat())
        else -> Color.rgb(58, 66, 92)
    }

    private fun ensureLayers(w: Float, h: Float) {
        val key = "$cond|${(elevation / 2).roundToInt()}|${w.toInt()}x${h.toInt()}"
        if (key == builtKey) return
        builtKey = key
        val cover = cover()
        val base = lerp(lit(elevation), grey(lit(elevation), 1f), ((cover - 0.5f) * 1.6f).coerceIn(0f, 0.85f))
        val snow = cond == "snowy"
        val light = mul(base, if (storm) 0.5f else if (wet) 0.72f else if (snow) 0.97f else if (cover >= 0.8f) 0.86f else 1f)
        val shade = mul(base, if (storm) 0.28f else if (wet) 0.45f else if (snow) 0.74f else if (cover >= 0.8f) 0.55f else 0.68f)
        val stratus = cover >= 0.8f
        if (cover <= 0.01f || cond == "fog") { layers = emptyList() } else {
            val spec = if (stratus) listOf(
                Triple(0.0f, 0.42f, 0.005f), Triple(0.18f, 0.5f, 0.009f), Triple(0.42f, 0.55f, 0.016f))
            else listOf(Triple(0.04f, 0.3f, 0.004f), Triple(0.16f, 0.38f, 0.008f), Triple(0.34f, 0.42f, 0.014f))
            val old = layers
            layers = spec.mapIndexed { i, (top, hh, sp) ->
                val n = if (stratus) 46 else (8 + (cover * 22).toInt())
                Layer(cloudBitmap(Random(cond.hashCode() * 31 + i), n, stratus, light, shade, cover), top * h, hh * h,
                    sp * (if (cond.startsWith("windy")) 3.5f else 1f), (if (stratus) intArrayOf(235, 230, 245) else intArrayOf(170, 220, 250))[i], old.getOrNull(i)?.off ?: Random(i).nextFloat())
            }
        }
        fogLayers = if (cond == "fog") listOf(0.55f to 0.006f, 0.72f to 0.011f).mapIndexed { i, (top, sp) ->
            Layer(cloudBitmap(Random(99 + i), 40, true, lerp(lit(elevation), Color.rgb(225, 228, 232), 0.5f), lerp(lit(elevation), Color.rgb(170, 175, 185), 0.5f), 1f), top * h, 0.45f * h, sp, 170, i * 0.37f)
        } else emptyList()
    }

    /**
     * Weiche Wolkentextur (horizontal kachelbar): viele Kugeln mit radialem Verlauf, oben Licht, unten Schatten.
     * stratus = geschlossene Decke, sonst einzelne Haufenwolken mit Lücken.
     */
    private fun cloudBitmap(r: Random, n: Int, stratus: Boolean, light: Int, shade: Int, cover: Float): Bitmap {
        val bw = 640; val bh = 200
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun blob(x: Float, y: Float, rad: Float, a: Int) {
            for (dx in floatArrayOf(-bw.toFloat(), 0f, bw.toFloat())) {
                val cx = x + dx
                if (cx + rad < 0 || cx - rad > bw) continue
                // Schatten unten, Licht oben (leicht versetzt)
                p.shader = RadialGradient(cx, y + rad * 0.18f, rad, intArrayOf(Color.argb(a, Color.red(shade), Color.green(shade), Color.blue(shade)), Color.argb(a * 6 / 10, Color.red(shade), Color.green(shade), Color.blue(shade)), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(cx, y + rad * 0.18f, rad, p)
                p.shader = RadialGradient(cx, y - rad * 0.12f, rad * 0.85f, intArrayOf(Color.argb(a, Color.red(light), Color.green(light), Color.blue(light)), Color.argb(a / 2, Color.red(light), Color.green(light), Color.blue(light)), Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(cx, y - rad * 0.12f, rad * 0.85f, p)
            }
        }
        if (stratus) {
            repeat(n) {
                val rad = bh * (0.2f + r.nextFloat() * 0.18f)
                blob(r.nextFloat() * bw, rad * 1.05f + r.nextFloat() * (bh - rad * 2.3f), rad, 150 + r.nextInt(80))
            }
        } else {
            // Haufenwolken: Gruppen aus 5–9 Kugeln, Grundlinie flach
            val groups = max(2, (n / 7f).roundToInt())
            repeat(groups) {
                val gx = r.nextFloat() * bw; val base = bh * (0.6f + r.nextFloat() * 0.15f)
                val gw = bw * (0.1f + r.nextFloat() * 0.12f * (0.6f + cover))
                repeat(5 + r.nextInt(5)) {
                    val ox = (r.nextFloat() - 0.5f) * gw
                    val rad = bh * (0.12f + r.nextFloat() * 0.16f) * (1f - abs(ox) / gw * 0.8f)
                    blob(gx + ox, (base - rad * (0.3f + r.nextFloat() * 0.5f)).coerceAtLeast(rad * 1.05f), rad, 200 + r.nextInt(55))
                }
            }
        }
        // Ränder oben/unten ausblenden, damit keine Kanten entstehen
        val m = Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            shader = LinearGradient(0f, 0f, 0f, bh.toFloat(), intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, 0.22f, 0.78f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), m)
        return bmp
    }

    // ---- Farben ----

    private fun grey(c: Int, k: Float): Int {
        val l = (0.3f * Color.red(c) + 0.59f * Color.green(c) + 0.11f * Color.blue(c)) * k
        return Color.rgb((l * 0.96f).toInt().coerceIn(0, 255), (l * 0.99f).toInt().coerceIn(0, 255), (l * 1.06f + 6).toInt().coerceIn(0, 255))
    }

    private fun mul(c: Int, k: Float) = Color.rgb((Color.red(c) * k).toInt(), (Color.green(c) * k).toInt(), (Color.blue(c) * k).toInt())

    private fun lerp(a: Int, b: Int, k: Float): Int {
        val q = k.coerceIn(0f, 1f)
        return Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * q).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * q).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * q).toInt())
    }

    private companion object {
        // Sonnenhöhe → 4 Farbstopps (0/35/70/100 %), Werte aus nimbus-weather-card.js (_skyGradient), MIT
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
}
