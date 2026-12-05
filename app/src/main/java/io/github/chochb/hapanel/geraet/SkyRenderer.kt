package io.github.chochb.hapanel

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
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
    private class Layer(val bmp: Bitmap, val scale: Float, val top: Float, val speed: Float, val alpha: Int, var off: Float, val full: Boolean) {
        val shader = BitmapShader(bmp, Shader.TileMode.REPEAT, if (full) Shader.TileMode.REPEAT else Shader.TileMode.CLAMP)
    }
    private val mat = Matrix()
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
        val fogC = lerp(Color.rgb(150, 158, 170), lit(el), 0.45f)
        val oc = overcastSky(el)
        val ock = ((cover - 0.2f) / 0.65f).coerceIn(0f, 1f)
        val sky = IntArray(4) { i -> if (cond == "fog") lerp(clear[i], lerp(fogC, Color.rgb(200, 205, 212), i / 4f * (if (el > 0) 1f else 0.3f)), 0.82f)
            else lerp(clear[i], oc[i], ock) }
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
        for (l in layers) drawLayer(cv, l, w, h, dt)
        if (cover >= 0.8f) {
            // unten dunkler, wie unter einer schweren Decke
            paint.shader = LinearGradient(0f, h * 0.3f, 0f, h, Color.TRANSPARENT, Color.argb(120, 10, 12, 16), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w, h, paint); paint.shader = null
        }
        // 5) Nebelbänke unten
        if (cond == "fog") {
            for (l in fogLayers) drawLayer(cv, l, w, h, dt)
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

    private fun drawLayer(cv: Canvas, l: Layer, w: Float, h: Float, dt: Float) {
        l.off = (l.off + dt * l.speed) % 1f
        val tw = l.bmp.width * l.scale
        mat.setScale(l.scale, l.scale); mat.postTranslate(-l.off * tw, l.top)
        l.shader.setLocalMatrix(mat)
        paint.shader = l.shader; paint.alpha = l.alpha
        if (l.full) cv.drawRect(0f, 0f, w, h, paint)
        else cv.drawRect(0f, max(0f, l.top), w, min(h, l.top + l.bmp.height * l.scale), paint)
        paint.shader = null; paint.alpha = 255
    }

    /** 0 = Nacht, 1 = Tag (weicher Übergang über die Dämmerung). */
    private fun daylight(el: Double): Float { val k = ((el + 6) / 16).coerceIn(0.0, 1.0).toFloat(); return k * k * (3 - 2 * k) }

    /** Helligkeitsfaktor der Wolkendecke je Wetterlage. */
    private fun deckK(): Float = if (storm) 0.6f else if (wet) 0.84f else if (cond == "snowy") 1.12f else 1f

    /** Himmel unter geschlossener Decke: dunkles, kaum blaues Grau, unten dunkler (Vorbild Apple Wetter „Bewölkt“). */
    private fun overcastSky(el: Double): IntArray {
        val d = daylight(el); val k = deckK()
        val top = mul(lerp(Color.rgb(30, 33, 40), Color.rgb(96, 103, 112), d), k)
        val bot = mul(lerp(Color.rgb(18, 20, 25), Color.rgb(58, 63, 70), d), k)
        return intArrayOf(top, lerp(top, bot, 0.3f), lerp(top, bot, 0.65f), bot)
    }

    private fun ensureLayers(w: Float, h: Float) {
        val key = "$cond|${(elevation / 2).roundToInt()}|${w.toInt()}x${h.toInt()}"
        if (key == builtKey) return
        builtKey = key
        val cover = cover()
        val old = layers
        val big = max(w, h)
        val stratus = cover >= 0.8f
        val speedK = if (cond.startsWith("windy")) 3.5f else 1f
        fun off(i: Int) = old.getOrNull(i)?.off ?: Random(i).nextFloat()
        layers = when {
            cover <= 0.01f || cond == "fog" -> emptyList()
            stratus -> {
                // geschlossene Decke: großflächig gesprenkelt + feine helle Schlieren, in x und y kachelbar
                val d = daylight(elevation); val k = deckK()
                val tint = lit(elevation)
                val light = mul(lerp(lerp(Color.rgb(50, 54, 62), Color.rgb(136, 143, 152), d), tint, 0.08f), k)
                val shade = lerp(mul(lerp(Color.rgb(22, 25, 30), Color.rgb(70, 76, 85), d), k), light, 0.3f)
                val seed = cond.hashCode() * 31
                listOf(
                    Layer(noiseBitmap(seed, 384, 192, 3, 4, 5, 0.25f, light, shade,
                        { dd, _ -> 0.8f + 0.2f * ss(0.3f, 0.7f, dd) }, { dd, _ -> ss(0.1f, 0.95f, dd) }), big * 1.5f / 384, 0f, 0.004f * speedK, 255, off(0), true),
                    Layer(noiseBitmap(seed + 7, 384, 192, 3, 7, 5, 0.35f, lerp(light, Color.WHITE, 0.08f), shade,
                        { dd, _ -> 0.6f * ss(0.5f, 0.9f, dd) }, { dd, _ -> 0.55f + 0.45f * dd }), big * 1.1f / 384, 0f, 0.009f * speedK, 210, off(1), true),
                )
            }
            else -> {
                // Haufenwolken: drei Bänder, flache Unterseite, oben angeleuchtet; gleichmäßig skaliert (kein Verzerren im Hochformat)
                val base = lerp(lit(elevation), grey(lit(elevation), 1f), ((cover - 0.4f) * 1.4f).coerceIn(0f, 0.6f))
                val light = mul(base, 1f)
                val shade = mul(base, if (cover > 0.5f) 0.58f else 0.68f)
                val th = 0.64f - cover * 0.3f
                val spec = listOf(Triple(0.18f, 0.8f, 0.004f), Triple(0.3f, 1.0f, 0.008f), Triple(0.46f, 1.3f, 0.014f))
                spec.mapIndexed { i, (cy, sc, sp) ->
                    val s = big * 1.1f * sc / 512
                    val bmp = noiseBitmap(cond.hashCode() * 31 + i, 512, 192, 5, 2, 5, 0.2f, light, shade,
                        { dd, y -> ss(th - 0.06f, th + 0.3f, dd - (1f - cumProfile(y)) * 1.1f) },
                        { dd, y -> (0.25f + (1f - y) * 0.9f + (dd - th) * 1.4f).coerceIn(0f, 1f) })
                    Layer(bmp, s, cy * h - 96 * s, sp * speedK, intArrayOf(190, 230, 250)[i], off(i), false)
                }
            }
        }
        fogLayers = if (cond == "fog") listOf(0.62f to 0.006f, 0.8f to 0.011f).mapIndexed { i, (cy, sp) ->
            val s = big * 1.3f / 512
            val light = lerp(lit(elevation), Color.rgb(225, 228, 232), 0.5f)
            val shade = lerp(lit(elevation), Color.rgb(165, 170, 180), 0.5f)
            Layer(noiseBitmap(99 + i, 512, 192, 3, 2, 4, 0.3f, light, shade,
                { dd, y -> 0.85f * ss(0.3f, 0.65f, dd - (1f - ss(0.05f, 0.5f, y) * (1f - ss(0.8f, 1f, y))) * 0.8f) }, { dd, _ -> dd }),
                s, cy * h - 96 * s, sp, 190, i * 0.37f, false)
        } else emptyList()
    }

    /** Höhenprofil einer Haufenwolke im Band (0 oben … 1 unten): oben weich, unten flach abgeschnitten. */
    private fun cumProfile(y: Float) = ss(0.05f, 0.5f, y) * (1f - ss(0.58f, 0.76f, y))

    private fun ss(a: Float, b: Float, x: Float): Float { val k = ((x - a) / (b - a)).coerceIn(0f, 1f); return k * k * (3 - 2 * k) }

    /** Kachelbares Wertrauschen (Periode px × py Zellen). */
    private class VNoise(seed: Int, val px: Int, val py: Int) {
        private val g = Random(seed).let { r -> FloatArray(px * py) { r.nextFloat() } }
        fun at(x: Float, y: Float): Float {
            val xf = floor(x); val yf = floor(y)
            val fx = x - xf; val fy = y - yf
            val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
            val x0 = xf.toInt().mod(px); val y0 = yf.toInt().mod(py)
            val x1 = (x0 + 1) % px; val y1 = (y0 + 1) % py
            val a = g[y0 * px + x0]; val b = g[y0 * px + x1]; val c = g[y1 * px + x0]; val d = g[y1 * px + x1]
            val top = a + (b - a) * sx; val bot = c + (d - c) * sx
            return top + (bot - top) * sy
        }
    }

    /**
     * Wolkentextur aus fraktalem Rauschen mit Verwirbelung (weich, schlierig, in x und y kachelbar).
     * alphaOf/colOf bekommen Dichte 0 … 1 und Höhe im Bild 0 … 1; colOf mischt shade → light.
     */
    private fun noiseBitmap(seed: Int, bw: Int, bh: Int, px: Int, py: Int, oct: Int, warp: Float, light: Int, shade: Int,
                            alphaOf: (Float, Float) -> Float, colOf: (Float, Float) -> Float): Bitmap {
        val ns = List(oct) { VNoise(seed + it * 101, px shl it, py shl it) }
        val w1 = VNoise(seed + 977, px * 2, py * 2); val w2 = VNoise(seed + 991, px * 2, py * 2)
        val pix = IntArray(bw * bh)
        val lr = Color.red(light); val lg = Color.green(light); val lb = Color.blue(light)
        val sr = Color.red(shade); val sg = Color.green(shade); val sb = Color.blue(shade)
        for (j in 0 until bh) {
            val v = j / bh.toFloat()
            for (i in 0 until bw) {
                val u = i / bw.toFloat()
                val wu = u + warp * (w1.at(u * w1.px, v * w1.py) - 0.5f) / px
                val wv = v + warp * (w2.at(u * w2.px, v * w2.py) - 0.5f) / py
                var s = 0f; var a = 1f; var tot = 0f
                for (n in ns) { s += a * n.at(wu * n.px, wv * n.py); tot += a; a *= 0.5f }
                val d = ((s / tot - 0.5f) * 2.4f + 0.5f).coerceIn(0f, 1f)
                val al = alphaOf(d, v).coerceIn(0f, 1f)
                if (al <= 0.003f) continue
                val c = colOf(d, v).coerceIn(0f, 1f)
                pix[j * bw + i] = Color.argb((al * 255).toInt(), (sr + (lr - sr) * c).toInt(), (sg + (lg - sg) * c).toInt(), (sb + (lb - sb) * c).toInt())
            }
        }
        return Bitmap.createBitmap(pix, bw, bh, Bitmap.Config.ARGB_8888)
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
