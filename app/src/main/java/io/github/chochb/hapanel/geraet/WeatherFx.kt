package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * HP-102: bewegtes Wetter über dem Schoner-Foto und Tageszeit-Tönung.
 *
 * Ab 2.51b1 „Glas-Wetter“ (Vorbild Apple Wetter): Ebenen Foto → Wetter in der Tiefe → klare Glasscheibe → Widgets.
 * - Tiefe: Regen als feine Schlieren in drei Tiefen mit Windneigung und Regenschleiern, Schnee in drei Tiefen (nah unscharf),
 *   Hagelkörner, Blitz mit Verästelung, Nebelschwaden, Sonnenstrahlen, funkelnde Sterne (nur in dunklen Bildstellen),
 *   Windböen mit Blättern, ziehende Wolkenschatten.
 * - Scheibe: Tropfen, die wachsen, ruckelnd herunterrutschen, sich vereinigen und eine Spur lassen; Brechung = gespiegeltes,
 *   verkleinertes Foto (BitmapShader, geht ab Android 8.1 ohne RenderEffect). Schneekristalle landen und schmelzen,
 *   Raureif in den Ecken, Hagel prallt ab, bei Nebel ist die Scheibe beschlagen und Rinnsale wischen frei,
 *   bei Sonne Staub und Linsenreflexe.
 * - Schwache Geräte (Android < 9, z. B. X2/NSPanel): halbe Anzahl und 20 statt 30 Bilder je Sekunde.
 */
class WeatherFx(ctx: Context, private val effects: Boolean = true) : View(ctx) {
    var cond: String? = null
        set(v) { if (field != v) { field = v; onFilter?.invoke(filter()); prepPhoto(); seed() }; invalidate() }
    var night = false
        set(v) { if (field != v) { field = v; seed() }; invalidate() }
    /** Tageszeit (ab 2.27b3): day, dawn, dusk, night; aus der Sonnenhöhe (sun.sun) */
    var phase = "day"
        set(v) { field = v; invalidate() }
    /** Foto passt schon zur Tageszeit (eigenes Nacht-/Dämmerungsfoto): keine Tönung */
    var photoMatchesPhase = false
        set(v) { field = v; invalidate() }
    /** ab 2.51b1: aktuelles Foto – Quelle für die Brechung in den Tropfen, Sternenmaske, Sonnenstand, beschlagene Scheibe */
    var photo: Bitmap? = null
        set(v) { if (field !== v) { field = v; prepPhoto() } }
    /** ab 2.51b1: Farbfilter fürs Foto je Wetter (Regen entsättigt und dunkler usw.), setzt der Schoner auf die Bildebenen */
    var onFilter: ((ColorFilter?) -> Unit)? = null

    private val weak = Build.VERSION.SDK_INT < 28
    private val q = if (weak) 0.5f else 1f
    private val frameMs = if (weak) 50L else 33L
    private val rnd = Random(11)
    private fun r() = rnd.nextFloat()

    private val c get() = cond ?: ""
    private val stars get() = c == "clear-night" || (night && (c == "partlycloudy" || c == "sunny"))
    private val sunny get() = !night && phase != "night" && (c == "sunny" || c == "partlycloudy")
    private val rainK get() = when (c) {
        "rainy" -> 1f; "pouring" -> 1.7f; "lightning-rainy" -> 1.2f; "exceptional" -> 1.5f; "lightning" -> 0.5f; "snowy-rainy" -> 0.7f
        else -> 0f
    }
    private val snow get() = c == "snowy" || c == "snowy-rainy"
    private val hail get() = c == "hail"
    private val storm get() = c == "lightning" || c == "lightning-rainy" || c == "exceptional"
    private val fog get() = c == "fog"
    private val windy get() = c == "windy" || c == "windy-variant"
    private val wind get() = (if (c == "pouring" || c == "exceptional") 0.2f else 0.12f) * (1f + 0.35f * gw)
    /** ab 3.3.6b7 (HP-143): Böen statt festem Wind – Regen neigt sich mal mehr, mal weniger, Schnee treibt und pendelt */
    private var gw = 0f

    // Maßstab wie im Mockup (1280 × 800 → 1)
    private var dens = 1f
    private var W = 0f
    private var H = 0f

    private class Streak(var x: Float, var y: Float, var l: Float, var v: Float)
    private class Layer(val w: Float, val a: Float, val p: ArrayList<Streak>)
    private class Curtain(var x: Float, val w: Float, val v: Float, val a: Float, val ph: Float)
    private class Bead(var x: Float, var y: Float, var r: Float, var a: Float, val sq: Float, val trail: Boolean = false) { var dead = false }
    private class Drop { var x = 0f; var y = 0f; var r = 0f; var vy = 0f; var slide = false; var wob = 0f; var acc = 0f; var born = 0f
        val path = FloatArray(PATH * 3); var pn = 0; var ph = 0 }
    private class Flake(var x: Float, var y: Float, val r: Float, val v: Float, val a: Float, val z: Int, val ph: Float, val sw: Float)
    private class Stuck { var x = 0f; var y = 0f; var r = 0f; var age = 0f; var life = 0f; var rot = 0f }
    private class Hit(var x: Float, var y: Float, val x0: Float, val y0: Float, val r: Float, var vx: Float, var vy: Float) { var t = 0f; var left = false }
    private class Star(val x: Float, val y: Float, val r: Float, val f: Float, val ph: Float)
    private class Speck(val x: Float, val y: Float, val r: Float, val smear: Boolean)
    /** ab 2.51b5 (Windig neu): Staub/Samen in drei Tiefen, zarte Dunstschleier */
    private class Mote(var x: Float, var y: Float, val r: Float, val v: Float, val a: Float, val z: Int, val ph: Float)
    private class Veil { var x = 0f; var y = 0f; var w = 0f; var h = 0f; var v = 0f; var a = 0f; var ph = 0f }
    private class Shadow(var x: Float, val y: Float, val w: Float, val v: Float)
    private class Bolt(val pts: FloatArray, val br: List<FloatArray>) { var t = 0f }
    /** ab 3.3.6b7 (HP-143): Spritzer am Boden (Ring + kleine Krone) */
    private class Splash(val x: Float, val y: Float, val z: Float, val k: Float) { var a = 0f }

    private val layers = ArrayList<Layer>()
    private val curtains = ArrayList<Curtain>()
    private val beads = ArrayList<Bead>()
    private val drops = ArrayList<Drop>()
    private val flakes = ArrayList<Flake>()
    private val stuck = ArrayList<Stuck>()
    private val hits = ArrayList<Hit>()
    private val splashes = ArrayList<Splash>()
    private val starList = ArrayList<Star>()
    private val specks = ArrayList<Speck>()
    private val motes = ArrayList<Mote>()
    private val veils = ArrayList<Veil>()
    private var gust = 0.5f
    private val windX = FloatArray(2)
    private var wisps: List<Bitmap>? = null
    private val shadows = ArrayList<Shadow>()
    private var bolt: Bolt? = null
    private var flash = 0f
    private var shootX = 0f; private var shootY = 0f; private var shootT = -1f; private var shootA = 0f
    private var sunX = 0.82f; private var sunY = 0.1f

    private var last = 0L
    private var simT = 0.0
    private var seeded = false
    private var frame = 0

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Runnable { invalidate() }
    /** ab 3.4.1b6: true = eine deckende Ebene liegt darüber, die Animation ist nicht zu sehen. */
    var hiddenBy: (() -> Boolean)? = null
    /** ab 2.51b2: Verläufe mit voller Deckkraft zeichnen – die Farbe des letzten Sterns/Tropfens dimmte sonst die Tönung (Flackern) */
    private fun opaque(): Paint = paint.apply { color = Color.BLACK }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val rect = RectF()
    private val path = Path()
    private val mx = Matrix()
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val tints = HashMap<Int, ColorFilter>()
    private fun tint(col: Int) = tints.getOrPut(col) { PorterDuffColorFilter(col or 0xFF000000.toInt(), PorterDuff.Mode.SRC_IN) }

    // ---- Sprites (einmal erzeugt): weicher Punkt, Regenschliere, Schleier, Tropfen-Glanz ----
    private val dot: Bitmap by lazy { sprite(64) { cv, s -> opaque().shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(Color.WHITE, Color.argb(153, 255, 255, 255), Color.TRANSPARENT), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP); cv.drawCircle(s / 2f, s / 2f, s / 2f, paint); paint.shader = null } }
    private val streak: Bitmap by lazy { Bitmap.createBitmap(4, 64, Bitmap.Config.ARGB_8888).also { b ->
        val cv = Canvas(b); opaque().shader = LinearGradient(0f, 0f, 0f, 64f, Color.TRANSPARENT, Color.WHITE, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, 4f, 64f, paint); paint.shader = null } }
    /** Staubschliere: nach hinten auslaufend, oben/unten weich, vorn rund (wie lineCap round mit Verlauf) */
    private val hstreak: Bitmap by lazy {
        val w = 64; val h = 12
        val px = IntArray(w * h) { i ->
            val x = (i % w) / (w - 1f); val y = abs((i / w) - (h - 1) / 2f) / (h / 2f)
            val head = if (x > 0.85f) 1f - ((x - 0.85f) / 0.15f).pow(2) else 1f
            val a = x * x * (1f - y * y).coerceAtLeast(0f) * head.coerceAtLeast(0f)
            Color.argb((a * 255).toInt().coerceIn(0, 255), 255, 255, 255)
        }
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
    private val band: Bitmap by lazy { Bitmap.createBitmap(64, 1, Bitmap.Config.ARGB_8888).also { b ->
        val cv = Canvas(b); opaque().shader = LinearGradient(0f, 0f, 64f, 0f, intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.TRANSPARENT), null, Shader.TileMode.CLAMP); cv.drawRect(0f, 0f, 64f, 1f, paint); paint.shader = null } }
    /** Tropfen ohne Bild: Füllung, dunkle Sichel oben, heller Rand unten, Glanzpunkt (wie echte Glastropfen, rainy-4.jpg) */
    private val gloss: Bitmap by lazy { sprite(96) { cv, s ->
        val o = RectF(0f, 0f, s.toFloat(), s.toFloat()); val rr = s / 2f
        cv.save(); val clip = Path().apply { addOval(o, Path.Direction.CW) }; cv.clipPath(clip)
        paint.color = Color.argb(26, 255, 255, 255); cv.drawOval(o, paint)
        val p = Path().apply { fillType = Path.FillType.EVEN_ODD; addOval(o, Path.Direction.CW); addOval(RectF(rr - rr * 0.86f, rr + rr * 0.22f - rr * 0.82f, rr + rr * 0.86f, rr + rr * 0.22f + rr * 0.82f), Path.Direction.CW) }
        opaque().shader = LinearGradient(0f, 0f, 0f, s.toFloat(), intArrayOf(Color.argb(199, 0, 0, 0), Color.argb(90, 0, 0, 0), Color.TRANSPARENT, Color.TRANSPARENT), floatArrayOf(0f, 0.16f, 0.28f, 1f), Shader.TileMode.CLAMP)
        cv.drawPath(p, paint)
        val lo = Path().apply { fillType = Path.FillType.EVEN_ODD; addOval(o, Path.Direction.CW); addOval(RectF(rr - rr * 0.8f, rr - rr * 0.12f - rr * 0.8f, rr + rr * 0.8f, rr - rr * 0.12f + rr * 0.8f), Path.Direction.CW) }
        opaque().shader = LinearGradient(0f, rr, 0f, s.toFloat(), Color.TRANSPARENT, Color.argb(90, 255, 255, 255), Shader.TileMode.CLAMP)
        cv.drawPath(lo, paint); paint.shader = null
        cv.restore()
        paint.color = Color.argb(191, 255, 255, 255)
        cv.save(); cv.rotate(-28.6f, rr - rr * 0.38f, rr - rr * 0.5f)
        cv.drawOval(rr - rr * 0.38f - rr * 0.12f, rr - rr * 0.5f - rr * 0.08f, rr - rr * 0.38f + rr * 0.12f, rr - rr * 0.5f + rr * 0.08f, paint); cv.restore()
    } }

    private fun sprite(s: Int, draw: (Canvas, Int) -> Unit): Bitmap = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), s) }

    // ---- Foto-abhängig ----
    private var small: Bitmap? = null          // Foto in 1/4 Bildschirmgröße (centerCrop) für die Brechung
    private var smallShader: BitmapShader? = null
    private var frosted: Bitmap? = null        // Nebel: beschlagene Scheibe (unscharfes Foto + feinste Tröpfchen)
    private var condBmp: Bitmap? = null        // Nebel: aktueller Beschlag (Rinnsale wischen frei)
    private var condCv: Canvas? = null
    private var frost: Bitmap? = null          // Schnee: Raureif in den Ecken
    private var fogLayers: List<Bitmap>? = null

    private fun filter(): ColorFilter? {
        if (!effects) return null
        val (s, b) = when (c) {
            "rainy" -> 0.75f to 0.82f; "pouring", "exceptional" -> 0.7f to 0.8f; "lightning", "lightning-rainy" -> 0.8f to 0.75f
            "snowy", "snowy-rainy" -> 0.8f to 1.02f; "hail" -> 0.7f to 0.85f; "fog" -> 0.7f to 1.05f; "cloudy" -> 0.9f to 1f
            "sunny" -> if (night) 1f to 1f else 1.08f to 1.04f
            else -> return null
        }
        return ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(s); postConcat(ColorMatrix().apply { setScale(b, b, b, 1f) }) })
    }

    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) { prepPhoto(); seed() }
    }

    private fun prepPhoto() {
        val vw = width; val vh = height
        val src = photo ?: run { small = null; smallShader = null; return }
        if (vw <= 0 || vh <= 0 || !effects) return
        val sw = max(1, vw / 4); val sh = max(1, vh / 4)
        val sb = runCatching {
            val b = if (Build.VERSION.SDK_INT >= 26 && src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
            val out = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val k = max(sw.toFloat() / b.width, sh.toFloat() / b.height)
            val m = Matrix().apply { setScale(k, k); postTranslate((sw - b.width * k) / 2f, (sh - b.height * k) / 2f) }
            Canvas(out).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = filter() })
            out
        }.getOrNull() ?: return
        small = sb
        smallShader = BitmapShader(sb, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
        // Sonne: hellste Stelle im oberen Bilddrittel
        var best = -1f
        for (j in 0 until sh / 3) for (i in 0 until sw step 2) {
            val p = sb.getPixel(i, j); val l = Color.red(p) * 0.3f + Color.green(p) * 0.59f + Color.blue(p) * 0.11f
            if (l > best) { best = l; sunX = i / sw.toFloat(); sunY = j / sh.toFloat() }
        }
        if (best < 150f) { sunX = 0.82f; sunY = 0.1f }
        if (seeded && stars) seedStars()
        if (seeded && fog) seedFog()
    }

    // ---------- Aufbau je Wetter ----------
    private fun seed() {
        layers.clear(); curtains.clear(); beads.clear(); drops.clear(); flakes.clear(); stuck.clear(); hits.clear(); splashes.clear()
        starList.clear(); specks.clear(); motes.clear(); veils.clear(); shadows.clear(); bolt = null; flash = 0f; shootT = -1f
        condBmp = null; condCv = null; frosted = null; frost = null
        last = 0L; seeded = false
        W = width.toFloat(); H = height.toFloat()
        if (cond == null || W <= 0f || H <= 0f || !effects) return
        dens = min(W, H) / 800f
        val rk = rainK
        if (rk > 0f) {
            for ((n, l0, l1, w, a, v) in listOf(Spec(420, 7f, 14f, 0.7f, 0.24f, 700f), Spec(160, 22f, 40f, 1.2f, 0.34f, 1100f), Spec(26, 90f, 160f, 3.2f, 0.16f, 1900f))) {
                val arr = ArrayList<Streak>()
                repeat((n * rk * q).toInt()) { arr += Streak(r() * (W + 200) - 100, r() * H, (l0 + r() * (l1 - l0)) * dens, v * (0.85f + r() * 0.3f) * dens) }
                layers += Layer(w, a, arr)
            }
            repeat(5) { curtains += Curtain(r() * W, (180 + r() * 320) * dens, (8 + r() * 14) * dens, 0.035f + r() * 0.04f, r() * 6) }
            repeat((380 * rk * q).toInt()) { beads += bead(r() * W, r() * H, 1f) }
            repeat((22 * rk * q).toInt().coerceAtLeast(4)) { drops += newDrop(r() * H) }
        }
        if (snow) {
            for ((n, r0, r1, v, a, z) in listOf(Spec(340, 0.8f, 1.6f, 30f, 0.75f, 0f), Spec(120, 2.2f, 4.5f, 55f, 0.8f, 1f), Spec(18, 9f, 20f, 95f, 0.33f, 2f)))
                repeat((n * q * (if (rk > 0f) 0.6f else 1f)).toInt().coerceAtLeast(6)) { flakes += Flake(r() * W, r() * H, (r0 + r() * (r1 - r0)) * dens, v * (0.7f + r() * 0.6f) * dens, a, z.toInt(), r() * 6, (6 + r() * 18) * dens) }
            repeat((32 * q).toInt()) { stuck += Stuck().also { s -> resetStuck(s, r() * 8) } }
            frost = frostEdge()
        }
        if (hail) {
            for ((n, rr, v, a) in listOf(floatArrayOf(160f, 1.2f, 900f, 0.55f), floatArrayOf(60f, 2.4f, 1500f, 0.8f)).map { it.toList() })
                repeat((n * q).toInt()) { flakes += Flake(r() * W, r() * H, rr * (0.7f + r() * 0.6f) * dens, v * (0.85f + r() * 0.3f) * dens, a, 0, 0f, 0f) }
            repeat((140 * q).toInt()) { beads += bead(r() * W, r() * H, 1f) }
        }
        if (fog) {
            fogLayers = fogLayers ?: listOf(fogBitmap(11, 256, 192, 3, 4, 0.15f, 0.9f), fogBitmap(23, 256, 192, 2, 3, 0f, 1f))
            seedFog()
            // ab 3.4.1b8: nur zwei Tropfen, deren Spur wieder beschlägt (vorher drei mit Dauerspuren → Gitter am XL)
            repeat(2) { drops += newDrop(r() * H * 0.5f) }
        }
        // ab 2.51b3: Staub auf dem Glas bei jedem Wetter ohne Niederschlag (auch teilweise bewölkt und windig)
        val dust = sunny || stars || c == "cloudy" || windy
        if (dust) repeat((160 * q).toInt()) { specks += Speck(r() * W, r() * H, (0.6f + r() * r() * 2.6f) * dens, r() < 0.08f) }
        if (stars) seedStars()
        if (windy) {
            for ((n, r0, r1, v, a, z) in listOf(Spec(260, 0.6f, 1.1f, 260f, 0.3f, 0f), Spec(90, 1f, 2f, 520f, 0.42f, 1f), Spec(10, 3f, 6f, 950f, 0.18f, 2f)))
                repeat((n * q).toInt().coerceAtLeast(5)) { motes += Mote(r() * W, r() * H, (r0 + r() * (r1 - r0)) * dens, v * (0.7f + r() * 0.6f) * dens, a, z.toInt(), r() * 6) }
            repeat(7) { veils += Veil().also { u -> resetVeil(u, r() * W) } }
            // Wolkenfetzen: Rauschtextur oben dicht, nach unten weg
            wisps = wisps ?: listOf(fogBitmap(11, 256, 192, 3, 4, 0.9f, 0.1f), fogBitmap(23, 256, 192, 2, 3, 0.8f, 0f))
        }
        if (c == "cloudy" || windy || (c == "partlycloudy" && !night)) repeat(5) {
            shadows += Shadow(r() * W * 1.4f - W * 0.2f, H * (0.35f + r() * 0.6f), (300 + r() * 400) * dens, (10 + r() * 12) * dens * (if (windy) 4 else 1))
        }
        seeded = true
        // Vorlauf: Scheibe schon benetzt, Tropfen unterwegs (wie im Mockup warm=8)
        val wdt = 1f / 15f
        repeat(if (rk > 0f || fog || snow || hail) 120 else 0) { simT += wdt; step(wdt) }
    }

    private data class Ghost(val k: Float, val r: Float, val col: Int, val a: Float)
    private data class Spec(val n: Int, val a0: Float, val a1: Float, val w: Float, val a: Float, val v: Float)

    private fun seedStars() {
        starList.clear()
        val sb = small
        var i = 0
        while (i < 900 && starList.size < (220 * q).toInt()) {
            i++
            val x = r() * W; val y = r() * H * 0.8f
            if (sb != null) {
                val p = sb.getPixel((x / 4).toInt().coerceIn(0, sb.width - 1), (y / 4).toInt().coerceIn(0, sb.height - 1))
                if (Color.red(p) + Color.green(p) + Color.blue(p) >= 140) continue
            } else if (y > H * 0.5f) continue
            starList += Star(x, y, (0.5f + r().pow(3) * 1.6f) * dens, 0.6f + r() * 2.4f, r() * 6)
        }
    }

    /** Beschlagene Scheibe: Foto unscharf (über starke Verkleinerung), milchig aufgehellt. Ab 3.4.1b8 ohne Körnung (900 Pünktchen wirkten wie Rauschen). */
    private fun seedFog() {
        val w2 = max(1, (W / 2).toInt()); val h2 = max(1, (H / 2).toInt())
        val fr = Bitmap.createBitmap(w2, h2, Bitmap.Config.ARGB_8888)
        val cv = Canvas(fr)
        val sb = small
        val dark = night || phase == "night"
        if (sb != null) {
            val tiny = Bitmap.createScaledBitmap(sb, max(1, sb.width / 4), max(1, sb.height / 4), true)
            cv.drawBitmap(tiny, null, RectF(0f, 0f, w2.toFloat(), h2.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            cv.drawColor(if (dark) Color.argb(64, 150, 158, 170) else Color.argb(64, 225, 228, 232))
        } else cv.drawColor(if (dark) Color.argb(150, 90, 96, 108) else Color.argb(150, 200, 205, 210))
        frosted = fr
        val cb = Bitmap.createBitmap(w2, h2, Bitmap.Config.ARGB_8888)
        condCv = Canvas(cb).also { it.drawBitmap(fr, 0f, 0f, null) }
        condBmp = cb
    }

    private fun bead(x: Float, y: Float, a: Float) = Bead(x, y, (0.7f + r().pow(2.2f) * 4.2f) * dens, a, 0.85f + r() * 0.2f)
    private fun newDrop(y: Float) = Drop().also { resetDrop(it, y) }
    private fun resetDrop(d: Drop, y: Float) {
        d.x = r() * W; d.y = y; d.r = (3 + r() * r() * 7) * dens; d.vy = 0f; d.slide = false; d.wob = r() * 6; d.acc = 0f; d.born = 0f; d.pn = 0; d.ph = 0
    }
    private fun resetStuck(k: Stuck, age: Float) { k.x = r() * W; k.y = r() * H; k.r = (6 + r() * 9) * dens; k.age = age; k.life = 7 + r() * 6; k.rot = r() * 6 }
    private fun resetVeil(u: Veil, x: Float) { u.x = x; u.y = H * (0.15f + r() * 0.75f); u.w = (300 + r() * 500) * dens; u.h = (14 + r() * 40) * dens; u.v = (700 + r() * 500) * dens; u.a = 0.035f + r() * 0.05f; u.ph = r() * 6 }
    // ---------- Bewegung ----------
    private fun step(dt: Float) {
        val st = simT.toFloat()
        gw = 0.6f * sin(st * 0.21f) + 0.3f * sin(st * 0.53f + 1.3f) + 0.1f * sin(st * 1.7f)
        val rk = rainK; val wd = wind
        for (L in layers) for (p in L.p) {
            p.y += p.v * dt; p.x += p.v * dt * wd
            if (p.y - p.l > H) { p.y = -r() * 40; p.x = r() * (W + 200) - 100 - H * wd }
        }
        for (cu in curtains) { cu.x += cu.v * dt; if (cu.x - cu.w > W) cu.x = -cu.w }
        if (rk > 0f) {
            // Spritzer: Tropfen aus der mittleren Tiefe treffen den Boden (untere Bildhälfte, weiter unten = näher)
            var n = dt * 70 * rk * q
            while (n > 0f && splashes.size < (140 * q).toInt()) { if (n >= 1f || r() < n) { val z = r(); splashes += Splash(r() * W, H * (0.55f + z * 0.45f), z, r()) }; n -= 1f }
            for (s in splashes) s.a += dt * 3.2f
            splashes.removeAll { it.a >= 1f }
        }
        if (rk > 0f) { var n = dt * 26 * rk * q; while (n > 0f) { if (n >= 1f || r() < n) addBead(bead(r() * W, r() * H, 0f), 1.2f); n -= 1f } }
        if (snow) {
            // Böen: nahe Flocken treiben stärker (Parallaxe); links/rechts hinaus = auf der anderen Seite wieder herein
            val drift = (0.15f + 0.6f * gw) * dens
            for (f in flakes) {
                f.y += f.v * dt; f.x += drift * (40f + 65f * f.z) * dt
                if (f.y - f.r > H) { f.y = -f.r; f.x = r() * W }
                if (f.x - f.r - f.sw > W) f.x = -f.r - f.sw else if (f.x + f.r + f.sw < 0f) f.x = W + f.r + f.sw
            }
            for (k in stuck) { k.age += dt; if (k.age > k.life) { beads += Bead(k.x, k.y, k.r * 0.55f, 1f, 0.95f); resetStuck(k, 0f) } }
            trim((120 * q).toInt() + if (rk > 0f) (460 * rk * q).toInt() else 0)
        }
        if (hail) {
            for (f in flakes) { f.y += f.v * dt; f.x += f.v * dt * 0.08f; if (f.y > H) { f.y = -10f; f.x = r() * W - 60 } }
            if (r() < dt * 5) { val hx = r() * W; val hy = r() * H * 0.9f; hits += Hit(hx, hy, hx, hy, (3 + r() * 4.5f) * dens, (r() - 0.5f) * 120 * dens, -(40 + r() * 80) * dens) }
            for (h in hits) {
                h.t += dt
                if (h.t > 0.08f) { h.vy += 1400 * dens * dt; h.x += h.vx * dt; h.y += h.vy * dt }
                if (!h.left && h.t > 0.08f) { h.left = true; addBead(bead(h.x0, h.y0, 0f), 1f) }
            }
            hits.removeAll { it.t > 0.9f }
            trim((260 * q).toInt())
        }
        if (storm) {
            if (bolt == null && r() < dt / 5) bolt = makeBolt()
            bolt?.let { b -> b.t += dt; if (b.t > 0.7f) bolt = null }
            flash = bolt?.let { b -> if (b.t < 0.06f || (b.t > 0.14f && b.t < 0.2f)) 1f else max(0f, 1 - (b.t - 0.2f) * 3) * 0.45f } ?: 0f
        }
        if (stars) {
            if (shootT < 0f && r() < dt / 7) { shootX = W * (0.2f + r() * 0.6f); shootY = H * (0.05f + r() * 0.25f); shootT = 0f; shootA = 0.35f + r() * 0.3f }
            if (shootT >= 0f) { shootT += dt; if (shootT > 0.9f) shootT = -1f }
        }
        if (windy) {
            // Böen: langsames An- und Abschwellen, nie ganz still
            val tt = simT * 1000
            gust = (0.55 + 0.3 * sin(tt / 2900) * sin(tt / 1300 + 1.3) + 0.25 * sin(tt / 5100 + 2)).toFloat().coerceIn(0.15f, 1f)
            val k = 0.35f + gust * 0.9f
            for (m in motes) {
                m.x += m.v * k * dt; m.y += sin(tt / 700 + m.ph + m.x * 0.004f / dens).toFloat() * 30 * dens * dt
                if (m.x - 60 > W) { m.x = -r() * 80; m.y = r() * H }
            }
            for (u in veils) { u.x += u.v * k * dt; if (u.x - u.w > W) resetVeil(u, -u.w - r() * W * 0.4f) }
            wisps?.let { ws -> for (i in 0..1) { val kk = W * 1.4f / ws[i].width; windX[i] = (windX[i] + (if (i == 1) 1.6f else 1f) * k * 60 * dens * dt) % (ws[i].width * kk) } }
        }
        for (s in shadows) { s.x += s.v * dt; if (s.x - s.w > W) s.x = -s.w * 1.2f }
        // ab 3.4.1b8: bei Nebel verblassen die Perlen der Tropfenspur, während die Scheibe wieder beschlägt – vorher blieben sie
        // für immer liegen (senkrechte Perlenketten, die Liste wuchs stundenlang und mit ihr die CPU-Last)
        for (b in beads) if (fog && b.trail) { b.a -= dt / 6f; if (b.a <= 0f) b.dead = true } else b.a = min(1f, b.a + dt * 8)
        beads.removeAll { it.dead }
        if (rk > 0f && !snow) trim((460 * rk * q).toInt())
        if (fog) trim((80 * q).toInt())
        for (d in drops) slide(d, dt)
        if (fog) wipeFog()
    }

    private fun trim(n: Int) { if (beads.size > n) beads.subList(0, beads.size - n).clear() }

    private fun addBead(b: Bead, k: Float) {
        b.r *= k; beads += b
        for (d in drops) if (hypot(d.x - b.x, d.y - b.y) < d.r + b.r) { d.r = min(hypot(d.r, b.r * 1.6f), 16 * dens); b.dead = true; break }
    }

    private fun slide(d: Drop, dt: Float) {
        d.born = min(1f, d.born + dt * 4)
        if (!d.slide) {
            d.r = min(d.r + dt * (if (fog) 0.6f else 0.35f * max(rainK, 0.5f)) * dens, 15 * dens)
            if (d.r > 8.5f * dens && r() < dt * 0.08f * (d.r / (8.5f * dens)).pow(4)) d.slide = true
            return
        }
        // haftet kurz an unsichtbaren Unebenheiten, rutscht dann ruckartig weiter
        val stick = (sin(d.y * 0.045f / dens + d.wob) + sin(d.y * 0.13f / dens + d.wob * 2)) > 1.25f
        d.vy = if (stick) max(d.vy * 0.6f, 6 * dens) else min(d.vy + dt * 420 * dens, (60 + d.r / dens * 14) * dens * (if (fog) 0.5f else 1f))
        val ny = d.y + d.vy * dt
        val nx = d.x + (sin(ny * 0.015f / dens + d.wob) * 0.1f + (r() - 0.5f) * 0.25f) * (ny - d.y)
        val i = d.ph * 3; d.path[i] = d.x; d.path[i + 1] = d.y; d.path[i + 2] = d.r
        d.ph = (d.ph + 1) % PATH; d.pn = min(d.pn + 1, PATH)
        d.acc += ny - d.y; d.x = nx; d.y = ny
        if (d.acc > (10 + r() * 22) * dens) {
            d.acc = 0f; d.r -= (if (fog) 0.08f else 0.22f) * dens
            beads += Bead(d.x + (r() - 0.5f) * d.r * 0.6f, d.y - d.r * 1.3f, (0.8f + r() * 1.4f) * dens + d.r * 0.1f, 1f, 1f, trail = true)
        }
        for (b in beads) if (!b.trail && !b.dead && abs(b.x - d.x) < d.r * 1.1f && b.y > d.y - d.r && b.y < d.y + d.r * 1.2f) { b.dead = true; d.r = min(hypot(d.r, b.r * 0.7f), 16 * dens) }
        for (o in drops) if (o !== d && !o.slide && hypot(o.x - d.x, o.y - d.y) < d.r + o.r) { d.r = min(hypot(d.r, o.r), 17 * dens); resetDrop(o, r() * H) }
        if (d.y - d.r > H || d.r < 2.5f * dens) resetDrop(d, r() * H * (if (fog) 0.4f else 0.8f))
    }

    private val wipe = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val refog = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Nebel: Rinnsale wischen den Beschlag frei, die Scheibe beschlägt langsam wieder. */
    private fun wipeFog() {
        val cv = condCv ?: return; val fr = frosted ?: return
        frame++
        if (frame % 4 == 0) { refog.alpha = 20; cv.drawBitmap(fr, 0f, 0f, refog) }
        for (d in drops) if (d.slide && d.pn > 1) {
            val a = ((d.ph - 2 + PATH) % PATH) * 3; val b = ((d.ph - 1 + PATH) % PATH) * 3
            wipe.strokeWidth = d.r * 0.4f
            cv.drawLine(d.path[a] / 2, d.path[a + 1] / 2, d.path[b] / 2, d.path[b + 1] / 2, wipe)
        }
    }

    private fun makeBolt(): Bolt {
        val pts = ArrayList<Float>(); val br = ArrayList<FloatArray>()
        var x = W * (0.25f + r() * 0.5f); var y = -10f
        pts += x; pts += y
        val end = H * (0.55f + r() * 0.2f)
        while (y < end) {
            x += (r() - 0.5f) * 60 * dens; y += (18 + r() * 30) * dens; pts += x; pts += y
            if (r() < 0.18f) {
                val b = ArrayList<Float>(); var bx = x; var by = y; b += bx; b += by
                repeat((4 + r() * 5).toInt()) { bx += (r() - 0.3f) * 50 * dens * (if (r() < 0.5f) -1 else 1); by += (14 + r() * 22) * dens; b += bx; b += by }
                br += b.toFloatArray()
            }
        }
        return Bolt(pts.toFloatArray(), br)
    }

    // ---------- Zeichnen ----------
    override fun onDraw(cv: Canvas) {
        if (cond == null) return
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        // ab 2.33b1: passende Nacht-/Dämmerungsfotos (Pixabay) auch leicht abdunkeln – viele sind hell belichtet
        tintPhase(cv, w, h, light = photoMatchesPhase)
        if (!effects) return  // Stil „photo“: nur Tageszeit-Tönung, keine Bewegung
        if (!seeded || W != w || H != h) seed()
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else min(0.1f, (now - last) / 1000f)
        last = now
        simT += dt
        step(dt)
        drawDepth(cv)
        drawGlass(cv)
        // ab 2.51b2: genau eine Bildschleife (jedes invalidate() der Setter startete sonst eine weitere → immer mehr Bilder/s)
        removeCallbacks(tick)
        // ab 3.3.9b6: auf das gemeinsame Raster (IdleAnim), damit Uhr und Wetter ins selbe Bild fallen (30 Bilder/s = 100/3 ms)
        // ab 3.4.1b6: ganz verdeckt (z. B. Musik-Schoner mit deckendem Hintergrund) nur noch 1 Bild/s statt 30
        if (isShown) postDelayed(tick, if (hiddenBy?.invoke() == true) 1000L else IdleAnim.delayToGrid(if (weak) frameMs.toDouble() else 100.0 / 3))
    }

    private fun soft(cv: Canvas, x: Float, y: Float, rr: Float, col: Int, a: Float, mode: PorterDuffXfermode? = null) {
        if (a <= 0.004f || rr <= 0f) return
        bmpPaint.colorFilter = tint(col); bmpPaint.alpha = (a.coerceAtMost(1f) * 255).toInt(); bmpPaint.xfermode = mode
        rect.set(x - rr, y - rr, x + rr, y + rr); cv.drawBitmap(dot, null, rect, bmpPaint)
        bmpPaint.colorFilter = null; bmpPaint.xfermode = null; bmpPaint.alpha = 255
    }

    /** Ebene 2: Wetter in der Tiefe */
    private fun drawDepth(cv: Canvas) {
        val t = simT
        val rk = rainK
        if (rk > 0f || hail) { paint.color = Color.argb(31, 40, 55, 80); cv.drawRect(0f, 0f, W, H, paint) }
        for (s in shadows) soft(cv, s.x, s.y, s.w, Color.rgb(10, 15, 25), 0.2f)
        if (sunny) {
            val sx = sunX * W; val sy = sunY * H; val pul = 0.85f + 0.15f * sin(t / 2.3).toFloat()
            val k = if (c == "partlycloudy") 0.6f else 1f
            soft(cv, sx, sy, W * 0.45f, Color.rgb(255, 236, 200), 0.38f * pul * k)
            soft(cv, sx, sy, W * 0.08f, Color.rgb(255, 255, 245), 0.9f * k)
            // Strahlen, langsam drehend
            cv.save(); cv.translate(sx, sy); cv.rotate((t / 60.0 * 57.3).toFloat())
            val maxL = W * 0.9f
            opaque()
            paint.shader = RadialGradient(0f, 0f, maxL, Color.argb((26 * pul * k).toInt(), 255, 240, 210), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            paint.xfermode = add
            for (i in 0 until 14) {
                val a = i / 14f * 6.283f + sin(i * 7.3f) * 0.2f; val L = W * (0.5f + 0.4f * abs(sin(i * 3.1f))); val ww = 0.02f + 0.02f * abs(sin(i * 5.7f))
                rect.set(-L, -L, L, L)
                cv.drawArc(rect, Math.toDegrees((a - ww).toDouble()).toFloat(), Math.toDegrees((2 * ww).toDouble()).toFloat(), true, paint)
            }
            paint.shader = null; paint.xfermode = null
            cv.restore()
        }
        if (stars) {
            for (s in starList) {
                val a = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * s.f + s.ph).toFloat()).pow(2)
                soft(cv, s.x, s.y, s.r * 3, Color.WHITE, a * 0.5f)
                paint.color = Color.argb((a * 255).toInt(), 255, 255, 255); cv.drawCircle(s.x, s.y, s.r * 0.7f, paint)
            }
            if (shootT >= 0f) {
                val k = shootT / 0.9f; val x = shootX + k * 380 * dens; val y = shootY + k * 140 * dens; val a = shootA * sin(k * 3.14f)
                strokePaint.shader = LinearGradient(x - 120 * dens, y - 44 * dens, x, y, Color.TRANSPARENT, Color.argb((a * 255).toInt(), 255, 255, 255), Shader.TileMode.CLAMP)
                strokePaint.strokeWidth = 1.4f * dens; cv.drawLine(x - 120 * dens, y - 44 * dens, x, y, strokePaint); strokePaint.shader = null
            }
        }
        if (fog) drawFog(cv, W, H, t)
        if (rk > 0f) {
            for (cu in curtains) {
                val a = cu.a * (0.6f + 0.4f * sin(t / 1.7 + cu.ph).toFloat()) * rk
                bmpPaint.colorFilter = tint(Color.rgb(200, 210, 225)); bmpPaint.alpha = (a.coerceAtMost(1f) * 255).toInt()
                rect.set(cu.x - cu.w / 2, 0f, cu.x + cu.w / 2, H); cv.drawBitmap(band, null, rect, bmpPaint)
            }
            // Schlieren: schräg über Scherung (oben um l·Wind versetzt), Verlauf aus dem Sprite
            val wd = wind
            cv.save(); cv.skew(wd, 0f)
            bmpPaint.colorFilter = tint(Color.rgb(220, 230, 245))
            for (L in layers) {
                bmpPaint.alpha = (L.a * 255).toInt(); val hw = L.w * dens / 2
                for (p in L.p) { val X = p.x - wd * p.y; rect.set(X - hw, p.y - p.l, X + hw, p.y); cv.drawBitmap(streak, null, rect, bmpPaint) }
            }
            cv.restore()
            bmpPaint.colorFilter = null; bmpPaint.alpha = 255
            strokePaint.strokeWidth = dens; strokePaint.xfermode = null
            for (s in splashes) {
                val rr = (2f + 12f * s.a) * (0.5f + 0.9f * s.z) * dens
                strokePaint.color = Color.argb(((1 - s.a) * 0.35f * 255).toInt(), 230, 238, 248)
                rect.set(s.x - rr, s.y - rr * 0.28f, s.x + rr, s.y + rr * 0.28f); cv.drawOval(rect, strokePaint)
                if (s.a < 0.4f) {
                    paint.color = Color.argb(((0.4f - s.a) * 0.9f * 255).toInt(), 240, 245, 255)
                    val up = sin(s.a * 7.8f) * 6 * dens * (1 + s.k)
                    for (j in -1..1) cv.drawCircle(s.x + j * rr * 0.7f, s.y - up, 1.1f * dens, paint)
                }
            }
        }
        bolt?.let { b ->
            val a = if (b.t < 0.25f) 1f else max(0f, 1 - (b.t - 0.25f) * 2.5f)
            soft(cv, b.pts[0], H * 0.1f, W * 0.5f, Color.rgb(210, 200, 255), 0.35f * a)
            strokePaint.xfermode = add
            for ((wid, al) in listOf(16f to 0.10f, 7f to 0.25f, 3f to 1f)) {
                strokePaint.color = Color.argb((al * a * 255).toInt(), if (al < 1f) 190 else 230, if (al < 1f) 170 else 225, 255)
                strokePaint.strokeWidth = wid * dens; polyline(cv, b.pts)
                strokePaint.strokeWidth = wid * dens * 0.45f; for (br in b.br) polyline(cv, br)
            }
            strokePaint.xfermode = null
        }
        if (flash > 0f) { paint.color = Color.argb((flash * 0.35f * 255).toInt(), 225, 225, 255); cv.drawRect(0f, 0f, W, H, paint) }
        if (snow) for (f in flakes) {
            val x = f.x + sin(t * (0.6 + f.z * 0.2) + f.ph).toFloat() * f.sw
            if (f.z == 0) { paint.color = Color.argb((f.a * 255).toInt(), 255, 255, 255); cv.drawCircle(x, f.y, f.r, paint) }
            else soft(cv, x, f.y, f.r, Color.WHITE, f.a)
        }
        if (hail) {
            cv.save(); cv.skew(0.08f, 0f)
            bmpPaint.colorFilter = tint(Color.rgb(235, 245, 255))
            for (f in flakes) { bmpPaint.alpha = (f.a * 0.35f * 255).toInt(); val X = f.x - 0.08f * f.y; rect.set(X - f.r * 0.6f, f.y - f.r * 14, X + f.r * 0.6f, f.y); cv.drawBitmap(streak, null, rect, bmpPaint) }
            bmpPaint.colorFilter = null; bmpPaint.alpha = 255
            cv.restore()
            for (f in flakes) { paint.color = Color.argb((f.a * 255).toInt(), 240, 248, 255); cv.drawCircle(f.x, f.y, f.r, paint) }
        }
        if (windy) {
            val k = 0.35f + gust * 0.9f
            // Wolkenfetzen ziehen schnell durch den Himmel
            wisps?.let { ws ->
                for (i in 0..1) {
                    val bm = ws[i]; val kk = W * 1.4f / bm.width
                    fogM.setScale(kk, kk * 0.55f); fogM.postTranslate(windX[i] - bm.width * kk, -H * 0.05f)
                    val sh = BitmapShader(bm, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP); sh.setLocalMatrix(fogM)
                    fogPaint.shader = sh; fogPaint.colorFilter = if (night || phase == "night") PorterDuffColorFilter(Color.rgb(64, 70, 86), PorterDuff.Mode.MULTIPLY) else null
                    fogPaint.alpha = ((if (i == 0) 0.16f else 0.11f) * (0.55f + gust * 0.65f) * 255).toInt()
                    cv.drawRect(0f, 0f, W, H * 0.75f, fogPaint)
                }
                fogPaint.shader = null
            }
            // Dunstschleier: lange, sehr zarte Bänder
            for (u in veils) {
                val y = u.y + sin(t / 2.2 + u.ph).toFloat() * 18 * dens
                bmpPaint.colorFilter = tint(Color.rgb(235, 238, 242)); bmpPaint.alpha = (u.a * (0.5f + gust) * 255).toInt().coerceAtMost(255)
                rect.set(u.x - u.w, y - u.h, u.x + u.w, y + u.h); cv.drawBitmap(dot, null, rect, bmpPaint)
            }
            // Staub/Samen: Schliere = Weg in 1/30 s, nahe groß und unscharf
            bmpPaint.colorFilter = tint(Color.rgb(240, 235, 220))
            for (m in motes) {
                if (m.z == 2) continue
                val len = m.v * k / 30 + m.r
                bmpPaint.alpha = (m.a * 255).toInt(); rect.set(m.x - len, m.y - m.r * 1.6f, m.x + m.r, m.y + m.r * 1.6f); cv.drawBitmap(hstreak, null, rect, bmpPaint)
            }
            bmpPaint.colorFilter = null; bmpPaint.alpha = 255
            for (m in motes) if (m.z == 2) soft(cv, m.x, m.y, m.r * 1.6f, Color.rgb(240, 235, 220), m.a)
        }
    }

    private fun polyline(cv: Canvas, p: FloatArray) {
        path.reset(); path.moveTo(p[0], p[1]); var i = 2
        while (i < p.size) { path.lineTo(p[i], p[i + 1]); i += 2 }
        cv.drawPath(path, strokePaint)
    }

    /** Ebene 3: klare Scheibe mit Tropfen, Kristallen, Beschlag, Staub und Reflexen */
    private fun drawGlass(cv: Canvas) {
        val t = simT
        if (fog) condBmp?.let { b -> bmpPaint.alpha = 191; rect.set(0f, 0f, W, H); cv.drawBitmap(b, null, rect, bmpPaint); bmpPaint.alpha = 255 }
        // Spuren der rutschenden Tropfen
        if (!fog) for (d in drops) if (d.slide && d.pn > 2) {
            val n = d.pn
            for (seg in 0 until 4) {
                path.reset(); var first = true; var wsum = 0f; var cnt = 0
                val from = n * seg / 4; val to = min(n - 1, n * (seg + 1) / 4)
                for (k in from..to) { val i = ((d.ph - n + k + PATH * 2) % PATH) * 3; if (first) { path.moveTo(d.path[i], d.path[i + 1]); first = false } else path.lineTo(d.path[i], d.path[i + 1]); wsum += d.path[i + 2]; cnt++ }
                strokePaint.color = Color.argb((0.06f * (seg + 1) / 4f * 255).toInt().coerceAtLeast(2), 255, 255, 255)
                strokePaint.strokeWidth = wsum / max(1, cnt) * 0.8f
                cv.drawPath(path, strokePaint)
            }
        }
        for (b in beads) water(cv, b.x, b.y, b.r, b.r * b.sq, b.a)
        for (d in drops) water(cv, d.x, d.y, d.r * (if (d.slide) 0.9f else 1f), d.r * (if (d.slide) 1.15f else 0.92f), d.born)
        if (snow) {
            for (k in stuck) {
                val m = min(1f, k.age / 0.3f); val melt = max(0f, (k.age - k.life * 0.55f) / (k.life * 0.45f))
                if (melt > 0.1f) water(cv, k.x, k.y, k.r * 0.55f * melt, k.r * 0.5f * melt, melt)
                crystal(cv, k.x, k.y, k.r * (1 - melt * 0.5f), k.rot, m * (1 - melt))
            }
            frost?.let { f -> rect.set(0f, 0f, W, H); cv.drawBitmap(f, null, rect, bmpPaint) }
        }
        if (hail) for (h in hits) {
            val a = max(0f, 1 - h.t / 0.9f)
            if (h.t < 0.2f) { strokePaint.color = Color.argb(((0.2f - h.t) * 2.5f * 255).toInt(), 255, 255, 255); strokePaint.strokeWidth = 1.2f * dens; cv.drawCircle(h.x0, h.y0, h.r * (1 + h.t * 14), strokePaint) }
            opaque()
            paint.shader = RadialGradient(h.x - h.r * 0.3f, h.y - h.r * 0.3f, h.r * 1.3f, intArrayOf(Color.argb((a * 255).toInt(), 255, 255, 255), Color.argb((a * 0.9f * 255).toInt(), 215, 230, 245), Color.argb((a * 0.7f * 255).toInt(), 150, 170, 195)), floatArrayOf(0f, 0.55f, 0.8f), Shader.TileMode.CLAMP)
            cv.drawCircle(h.x, h.y, h.r, paint); paint.shader = null
        }
        if (specks.isNotEmpty()) dust(cv)
        if (sunny) flare(cv, t, if (c == "sunny") 1f else 0.5f)
        // die Scheibe selbst: hauchzarter Reflex
        opaque()
        paint.shader = LinearGradient(0f, 0f, W, H, intArrayOf(Color.argb(9, 255, 255, 255), Color.TRANSPARENT, Color.argb(5, 255, 255, 255)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, W, H, paint); paint.shader = null
    }

    private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Ein Wassertropfen auf dem Glas: Brechung (Foto gespiegelt und verkleinert), dunkle Sichel, heller Rand, Glanzpunkt. */
    private fun water(cv: Canvas, x: Float, y: Float, rx: Float, ry: Float, a: Float) {
        if (a <= 0.01f || rx <= 0.3f) return
        val sh = smallShader
        val al = (a * 255).toInt()
        if (sh != null && rx > 2.2f * dens) {
            val R = max(rx, ry) * 7
            mx.setScale(4f, 4f); mx.postTranslate(-x, -y); mx.postScale(-rx / R, -ry / R); mx.postTranslate(x, y)
            sh.setLocalMatrix(mx)
            dropPaint.shader = sh; dropPaint.alpha = al
            cv.drawOval(x - rx, y - ry, x + rx, y + ry, dropPaint)
            dropPaint.shader = null
        }
        if (flash > 0f) { paint.color = Color.argb((flash * 0.45f * a * 255).toInt(), 255, 255, 255); cv.drawOval(x - rx, y - ry, x + rx, y + ry, paint) }
        bmpPaint.alpha = al; rect.set(x - rx, y - ry, x + rx, y + ry); cv.drawBitmap(gloss, null, rect, bmpPaint); bmpPaint.alpha = 255
    }

    private val crystalPts = FloatArray(6 * 12)
    private fun crystal(cv: Canvas, x: Float, y: Float, rr: Float, rot: Float, a: Float) {
        if (a <= 0f) return
        var o = 0
        for (i in 0 until 6) {
            val ang = rot + i * Math.PI.toFloat() / 3; val dx = sin(ang); val dy = -cos(ang)
            val px = -dy; val py = dx  // senkrecht
            fun put(x0: Float, y0: Float, x1: Float, y1: Float) { crystalPts[o++] = x + x0; crystalPts[o++] = y + y0; crystalPts[o++] = x + x1; crystalPts[o++] = y + y1 }
            put(0f, 0f, dx * rr, dy * rr)
            put(dx * rr * 0.55f, dy * rr * 0.55f, dx * rr * 0.78f + px * rr * 0.25f, dy * rr * 0.78f + py * rr * 0.25f)
            put(dx * rr * 0.55f, dy * rr * 0.55f, dx * rr * 0.78f - px * rr * 0.25f, dy * rr * 0.78f - py * rr * 0.25f)
        }
        strokePaint.color = Color.argb((0.85f * a * 255).toInt(), 255, 255, 255); strokePaint.strokeWidth = max(0.8f, rr * 0.12f)
        cv.drawLines(crystalPts, 0, o, strokePaint)
        soft(cv, x, y, rr * 0.5f, Color.WHITE, 0.5f * a)
    }

    /** Staub und Schlieren auf dem Glas: nur sichtbar, wo Licht hinfällt */
    private fun dust(cv: Canvas) {
        val sun = sunny
        val lx = (if (sun) sunX else 0.5f) * W; val ly = (if (sun) sunY else 0.2f) * H
        val R = if (sun) W * 0.6f else W * 0.45f; val base = if (sun) (if (c == "sunny") 0.55f else 0.35f) else 0.12f
        for (p in specks) {
            val d = hypot(p.x - lx, p.y - ly) / R; if (d > 1f) continue
            val a = base * (1 - d) * (1 - d)
            if (p.smear) soft(cv, p.x, p.y, p.r * 12, Color.rgb(255, 250, 235), a * 0.18f) else soft(cv, p.x, p.y, p.r * 1.6f, Color.rgb(255, 250, 235), a)
        }
    }

    /** Linsenreflexe: Geisterbilder entlang der Linie Sonne → Bildmitte */
    private fun flare(cv: Canvas, t: Double, k: Float = 1f) {
        val sx = sunX * W; val sy = sunY * H; val cx = W / 2; val cy = H / 2; val pul = (0.8f + 0.2f * sin(t / 1.9).toFloat()) * k
        strokePaint.xfermode = add; strokePaint.strokeWidth = 1.5f * dens
        for ((k, rr, col, a) in FLARE) {
            val x = sx + (cx - sx) * k * 2; val y = sy + (cy - sy) * k * 2
            soft(cv, x, y, rr * dens, col, a * pul, add)
            strokePaint.color = (col and 0x00FFFFFF) or (((a * pul * 0.6f) * 255).toInt() shl 24)
            cv.drawCircle(x, y, rr * dens * 0.92f, strokePaint)
        }
        strokePaint.xfermode = null
    }

    /** Raureif in den Ecken (einmal vorberechnet, halbe Auflösung) */
    private fun frostEdge(): Bitmap {
        val w2 = max(1, (W / 2).toInt()); val h2 = max(1, (H / 2).toInt())
        val b = Bitmap.createBitmap(w2, h2, Bitmap.Config.ARGB_8888); val x = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.8f * dens / 2 }
        repeat(2600) {
            val ex = r(); val ey = r(); val e = minOf(ex, ey, 1 - ex, 1 - ey)
            val k = if (min(ex, 1 - ex) < 0.12f && min(ey, 1 - ey) < 0.2f) 1 else 0
            val pr = max(0f, 1 - e / 0.09f) + k * 0.3f; if (r() > pr) return@repeat
            val px = ex * w2; val py = ey * h2; val rr = (2 + r() * 9) * dens / 2
            p.color = Color.argb(((0.08f + r() * 0.22f) * 255).toInt(), 235, 245, 255)
            val a = r() * 6
            x.drawLine(px, py, px + cos(a) * rr, py + sin(a) * rr, p)
            x.drawLine(px + cos(a) * rr * 0.5f, py + sin(a) * rr * 0.5f, px + cos(a + 0.7f) * rr * 0.8f, py + sin(a + 0.7f) * rr * 0.8f, p)
        }
        val fill = Paint().apply { shader = RadialGradient(w2 / 2f, h2 / 2f, max(w2, h2) * 0.72f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(71, 230, 240, 250)),
            floatArrayOf(0f, min(w2, h2) * 0.45f / (max(w2, h2) * 0.72f), 1f), Shader.TileMode.CLAMP) }
        x.drawRect(0f, 0f, w2.toFloat(), h2.toFloat(), fill)
        return b
    }

    /** Tageszeit über dem Foto: Nacht dunkelblau, Morgen/Abend warmer Horizont (Fotos sind meist bei Tag aufgenommen). */
    private fun tintPhase(cv: Canvas, w: Float, h: Float, light: Boolean = false) {
        opaque()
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

    // ---- Nebel (2.31b1): weiche Schwaden aus kachelbarem fBm-Rauschen; ab 2.51b1 zarter (Foto bleibt sichtbar) ----

    private val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fogM = Matrix()
    private val fogNight = PorterDuffColorFilter(Color.rgb(140, 148, 162), PorterDuff.Mode.MULTIPLY)

    private fun drawFog(cv: Canvas, w: Float, h: Float, t: Double) {
        val layers = fogLayers ?: return
        val dark = night || phase == "night"
        val speeds = floatArrayOf(0.010f, 0.019f)   // Bildbreiten pro Sekunde; ab 3.4.1b8 etwas schneller und dichter (Schwaden hinter dem Beschlag)
        val alphas = intArrayOf(if (dark) 70 else 85, if (dark) 60 else 75)
        for ((i, bm) in layers.withIndex()) {
            val k = maxOf(w, h) * 1.6f / bm.width
            val dx = ((t * speeds[i] * w * (if (i == 0) 1 else -1)) % (bm.width * k)).toFloat()
            val dy = h - bm.height * k + (sin(t * 0.05 + i * 2.0) * h * 0.015).toFloat()
            fogM.setScale(k, k); fogM.postTranslate(dx, dy)
            val sh = BitmapShader(bm, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(fogM)
            fogPaint.shader = sh
            fogPaint.alpha = alphas[i]
            fogPaint.colorFilter = if (dark) fogNight else null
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
        val rr = Random(seed)
        val grids = List(oct) { o -> val gx = px shl o; val gy = py shl o; Triple(gx, gy, FloatArray(gx * (gy + 1)) { rr.nextFloat() }) }
        for (j in 0 until bh) {
            val v = j / (bh - 1f)
            val dn = top + (bottom - top) * v * v * (3 - 2 * v)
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
                    val cc = g[(y0 + 1) * gx + xa]; val d = g[(y0 + 1) * gx + x1]
                    sum += amp * ((a + (b - a) * ax) + ((cc + (d - cc) * ax) - (a + (b - a) * ax)) * ay)
                    tot += amp; amp *= 0.5f
                }
                val n = ((sum / tot - 0.5f) * 2.2f + 0.5f).coerceIn(0f, 1f)
                val s = n * n * (3 - 2 * n)
                val al = (s * dn).coerceIn(0f, 1f)
                pix[j * bw + i] = Color.argb((al * 255).toInt(), 255, 255, 255)
            }
        }
        return Bitmap.createBitmap(pix, bw, bh, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        const val PATH = 160
        /** Linsenreflexe: Abstand (Anteil Sonne → Mitte), Radius, Farbe, Deckkraft */
        val FLARE = listOf(Ghost(0.35f, 26f, 0xFFFFD296.toInt(), 0.10f), Ghost(0.62f, 60f, 0xFFA0C8FF.toInt(), 0.06f),
            Ghost(0.95f, 18f, 0xFFFFFFFF.toInt(), 0.12f), Ghost(1.25f, 90f, 0xFFC8FFD2.toInt(), 0.05f), Ghost(1.55f, 38f, 0xFFFFAA8C.toInt(), 0.08f))
    }
}
