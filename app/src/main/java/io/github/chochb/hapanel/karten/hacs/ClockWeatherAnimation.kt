package io.github.chochb.hapanel

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * weather_animation der clock-weather-card v3.2.0 (utils/weather-scene.ts + components/clock-weather-card-weather-animation.ts):
 * Partikel hinter dem Karteninhalt – Regen mit Spritzern, Schnee, Hagel, Wolken, Nebel, Sterne, Sonne, Blitze, Böen;
 * Wind aus wind_speed/wind_speed_unit. Einheiten dp und Sekunden, Anzahl je 400 dp Breite, Zufall mit festem Startwert.
 * Zeichnet höchstens 30 Bilder/s (HA: requestAnimationFrame) und nur, solange die Karte sichtbar ist; bei
 * abgeschalteten Systemanimationen (prefers-reduced-motion) gar nicht.
 */
internal class CwWeatherScene(private val view: View) {
    class Effects(val rain: Int = 0, val terminal: Float = 0f, val snow: Int = 0, val hail: Int = 0, val clouds: Int = 0, val fog: Int = 0,
                  val stars: Int = 0, val sun: Boolean = false, val lightning: Boolean = false, val gusts: Int = 0)

    companion object {
        private val CLEAR_DAY = Effects(sun = true)
        private val CLEAR_NIGHT = Effects(stars = 60)
        private val PARTLY_DAY = Effects(sun = true, clouds = 4)
        private val PARTLY_NIGHT = Effects(stars = 40, clouds = 4)
        private val EFFECTS = mapOf(
            "cloudy" to Effects(clouds = 10), "fog" to Effects(fog = 14), "hail" to Effects(hail = 30),
            "lightning" to Effects(lightning = true), "lightning-rainy" to Effects(rain = 55, terminal = 800f, lightning = true),
            "pouring" to Effects(rain = 90, terminal = 950f), "rainy" to Effects(rain = 40, terminal = 700f), "snowy" to Effects(snow = 60),
            "snowy-rainy" to Effects(rain = 20, terminal = 650f, snow = 35), "windy" to Effects(gusts = 10),
            "windy-variant" to Effects(gusts = 10), "windy-exceptional" to Effects(gusts = 22))

        fun effectsFor(state: String?, night: Boolean): Effects? = when (state) {
            "sunny", "clear", "clear-night" -> if (night) CLEAR_NIGHT else CLEAR_DAY
            "partlycloudy" -> if (night) PARTLY_NIGHT else PARTLY_DAY
            null -> null
            else -> EFFECTS[state]
        }

        private val WIND_TO_MS = mapOf("m/s" to 1.0, "km/h" to 1 / 3.6, "mph" to 0.44704, "kn" to 0.514444, "ft/s" to 0.3048)
        /** Seitliche Drift in dp/s; 0 ohne bekannte Einheit. */
        fun windDrift(speed: Any?, unit: Any?): Float {
            val f = (unit as? String)?.let { WIND_TO_MS[it] } ?: return 0f
            val v = (speed as? Number)?.toDouble() ?: (speed as? String)?.toDoubleOrNull() ?: return 0f
            if (v.isNaN() || v.isInfinite()) return 0f
            return (v * f * 25).coerceIn(-400.0, 400.0).toFloat()
        }

        const val GRAVITY = 1800f; const val DROP_LENGTH = 18f; const val SPLASH_SHARE = 0.6f; const val BOUNCE = 0.35f
        const val DROPLET_LIFE = 0.6f; const val HAIL_TERMINAL = 850f; const val HAIL_BOUNCE = 0.45f; const val HAIL_BOUNCES = 2
        const val BOLT_LIFE = 0.3f; const val FLASH_DECAY = 4f; const val SNOW_SWAY = 12f; const val SUN_SPIN = 0.08f
        const val PREWARM = 2f; const val SOFT_CELL = 6; const val SUN_OFFSET = 30f
    }

    private class Drop(var x: Float, var y: Float, var vy: Float)
    private class Droplet(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, var bounced: Boolean = false)
    private class Flake(var x: Float, var y: Float, val vy: Float, val r: Float, val phase: Float)
    private class Stone(var x: Float, var y: Float, var vx: Float, var vy: Float, val r: Float, var bounces: Int = 0)
    private class Cloud(var x: Float, val y: Float, val r: Float, val speed: Float)
    private class Fog(var x: Float, val y: Float, val w: Float, val h: Float, val speed: Float)
    private class Star(val x: Float, val y: Float, val r: Float, val phase: Float, val speed: Float)
    private class Gust(var x: Float, var y: Float, val len: Float, val speed: Float, val phase: Float)

    var effects: Effects? = null
        set(v) { if (field?.let { it === v } != true) { field = v; reset() } }
    var wind = 0f

    private var w = 0f; private var h = 0f; private var terminal = 0f
    private val drops = ArrayList<Drop>(); private var droplets = ArrayList<Droplet>(); private val flakes = ArrayList<Flake>()
    private val hail = ArrayList<Stone>(); private val clouds = ArrayList<Cloud>(); private val fog = ArrayList<Fog>()
    private val stars = ArrayList<Star>(); private val gusts = ArrayList<Gust>()
    private var sun = false; private var sunAngle = 0f; private var lightning = false; private var nextStrike = 0f
    private var flash = 0f; private var bolt: FloatArray? = null; private var boltLife = 0f; private var time = 0f
    private var seed = 1
    private var last = 0L

    /** mulberry32 wie seededRandom(1) */
    private fun random(): Float {
        seed += 0x6D2B79F5
        var t = (seed xor (seed ushr 15)) * (1 or seed)
        t = (t + (t xor (t ushr 7)) * (61 or t)) xor t
        return (((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL) / 4294967296.0).toFloat()
    }
    private fun between(a: Float, b: Float) = a + random() * (b - a)
    private fun count(per: Int) = (per * w / 400f).roundToInt()
    private fun dir() = if (wind < 0) -1 else 1
    private fun spawnX(): Float { val drift = if (terminal != 0f) wind * h / terminal else 0f; return between(min(0f, -drift), w + max(0f, -drift)) }

    fun reset() {
        val e = effects
        drops.clear(); droplets.clear(); flakes.clear(); hail.clear(); clouds.clear(); fog.clear(); stars.clear(); gusts.clear()
        if (e == null || w <= 0 || h <= 0) { view.invalidate(); return }
        seed = 1; time = 0f; sunAngle = 0f; flash = 0f; bolt = null
        terminal = e.terminal; sun = e.sun; lightning = e.lightning; nextStrike = between(0.5f, 3f)
        repeat(count(e.rain)) { drops += Drop(spawnX(), between(-h, h), terminal) }
        repeat(count(e.snow)) { flakes += Flake(between(0f, w), between(0f, h), between(25f, 55f), between(1f, 2.5f), between(0f, (PI * 2).toFloat())) }
        repeat(count(e.hail)) { hail += Stone(between(0f, w), between(-h, h), 0f, HAIL_TERMINAL, between(1.5f, 2.5f)) }
        repeat(e.clouds) { val r = between(16f, 30f); clouds += Cloud(between(-r * 2.2f, w + r * 2.2f), between(0.05f, 0.9f) * h, r, between(6f, 14f)) }
        repeat(e.fog) { val fw = between(1.2f, 2f) * w; fog += Fog(between(-fw, w), between(0.2f, 1f) * h, fw, between(60f, 120f), between(8f, 18f)) }
        repeat(count(e.stars)) { stars += Star(between(0f, w), between(0f, 1f) * h, between(0.6f, 1.6f), between(0f, (PI * 2).toFloat()), between(0.8f, 2.5f)) }
        repeat(count(e.gusts)) { gusts += Gust(between(0f, w), between(0.1f, 0.9f) * h, between(40f, 110f), between(350f, 600f), between(0f, (PI * 2).toFloat())) }
        var t = 0f; while (t < PREWARM) { step(1 / 60f); t += 1 / 60f }
        last = 0L
        view.invalidate()
    }

    private fun wrap(x: Float, dx: Float, margin: Float): Float {
        val n = x + dx
        return when { n > w + margin -> n - w - 2 * margin; n < -margin -> n + w + 2 * margin; else -> n }
    }

    private fun step(dt: Float) {
        time += dt
        for (d in drops) {
            d.vy = min(terminal, d.vy + GRAVITY * dt); d.y += d.vy * dt; d.x += wind * dt
            if (d.y >= h) {
                if (random() < SPLASH_SHARE) { val n = 2 + floor(random() * 3).toInt()
                    repeat(n) { droplets += Droplet(d.x, h, between(-90f, 90f) + wind * 0.3f, -between(120f, 260f), DROPLET_LIFE) } }
                d.x = spawnX(); d.y = -between(0f, h * 0.3f)
            }
        }
        for (d in droplets) {
            d.vy += GRAVITY * dt; d.x += d.vx * dt; d.y += d.vy * dt; d.life -= dt
            if (d.y >= h && d.vy > 0) { if (d.bounced) d.life = 0f else { d.y = h; d.vy *= -BOUNCE; d.vx *= BOUNCE; d.bounced = true } }
        }
        if (droplets.isNotEmpty()) droplets = droplets.filterTo(ArrayList(droplets.size)) { it.life > 0 }
        for (s in hail) {
            s.vy = min(HAIL_TERMINAL, s.vy + GRAVITY * dt); s.x += (s.vx + wind) * dt; s.y += s.vy * dt
            if (s.y + s.r >= h && s.vy > 0) {
                if (s.bounces >= HAIL_BOUNCES) { s.x = between(0f, w); s.y = -between(0f, h * 0.3f); s.vx = 0f; s.vy = HAIL_TERMINAL; s.bounces = 0 }
                else { s.y = h - s.r; s.vy *= -HAIL_BOUNCE; s.vx = between(-60f, 60f); s.bounces++ }
            }
        }
        for (f in flakes) {
            f.y += f.vy * dt
            f.x = wrap(f.x, (wind * 0.5f + cos(time * 1.5f + f.phase) * SNOW_SWAY) * dt, f.r)
            if (f.y - f.r >= h) { f.y = -f.r; f.x = between(0f, w) }
        }
        val dr = dir()
        for (c in clouds) c.x = wrap(c.x, (dr * c.speed + wind * 0.2f) * dt, c.r * 2.2f)
        for (b in fog) b.x = wrap(b.x, (dr * b.speed + wind * 0.2f) * dt, b.w)
        for (g in gusts) {
            g.x += dr * (g.speed + abs(wind)) * dt
            if (if (dr > 0) g.x - g.len > w else g.x + g.len < 0) {
                g.x = if (dr > 0) -between(0f, w * 0.5f) else w + between(0f, w * 0.5f); g.y = between(0.1f, 0.9f) * h }
        }
        if (sun) sunAngle += SUN_SPIN * dt
        if (lightning) {
            flash = max(0f, flash - FLASH_DECAY * dt)
            if (bolt != null) { boltLife -= dt; if (boltLife <= 0) bolt = null }
            nextStrike -= dt
            if (nextStrike <= 0) strike()
        }
    }

    private fun strike() {
        val pts = ArrayList<Float>(); pts += between(0.15f, 0.85f) * w; pts += 0f
        val end = between(0.55f, 0.85f) * h
        while (pts[pts.size - 1] < end) { val x = pts[pts.size - 2]; val y = pts[pts.size - 1]; pts += x + between(-18f, 18f); pts += y + between(10f, 25f) }
        bolt = pts.toFloatArray(); boltLife = BOLT_LIFE; flash = 1f; nextStrike = between(3f, 8f)
    }

    // --- Zeichnen ---
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private var soft: Bitmap? = null
    private var softCanvas: Canvas? = null

    private fun reduced(): Boolean = try {
        android.provider.Settings.Global.getFloat(view.context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (e: Exception) { false }

    /** Im dispatchDraw der Karte vor den Kindern aufrufen (hinter dem Inhalt, im Kartenumriss). */
    fun draw(c: Canvas, color: Int) {
        val e = effects ?: return
        val dens = view.resources.displayMetrics.density
        val nw = view.width / dens; val nh = view.height / dens
        if (nw <= 0 || nh <= 0) return
        if (nw != w || nh != h) { w = nw; h = nh; reset() }
        if (reduced()) return
        val now = android.os.SystemClock.uptimeMillis()
        if (last != 0L) step(min((now - last) / 1000f, 0.05f))
        last = now
        c.save(); c.scale(dens, dens)
        if (sun) drawSun(c, dens)
        fill.color = color; line.color = color
        for (s in stars) { fill.alpha = ((0.25f + 0.6f * (0.5f + 0.5f * sin(time * s.speed + s.phase))) * 255).toInt(); c.drawCircle(s.x, s.y, s.r, fill) }
        if (clouds.isNotEmpty()) soften(c, dens, 0.14f) { sc, p ->
            p.color = color; path.reset()
            for (cl in clouds) for (o in PUFFS) path.addCircle(cl.x + o[0] * cl.r, cl.y + o[1] * cl.r, o[2] * cl.r, Path.Direction.CW)
            sc.drawPath(path, p)
        }
        for (b in fog) {
            c.save(); c.translate(b.x + b.w / 2, b.y); c.scale(b.w / b.h, 1f)
            fill.shader = RadialGradient(0f, 0f, b.h / 2, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP); fill.alpha = (0.3f * 255).toInt()
            c.drawRect(-b.h / 2, -b.h / 2, b.h / 2, b.h / 2, fill); fill.shader = null
            c.restore()
        }
        fill.color = color
        if (drops.isNotEmpty()) {
            line.alpha = (0.35f * 255).toInt(); line.strokeWidth = 1f
            val pts = FloatArray(drops.size * 4); var i = 0
            for (d in drops) { val sp = hypot(wind, d.vy).takeIf { it > 0 } ?: 1f
                pts[i++] = d.x; pts[i++] = d.y; pts[i++] = d.x - wind / sp * DROP_LENGTH; pts[i++] = d.y - d.vy / sp * DROP_LENGTH }
            c.drawLines(pts, line)
        }
        for (d in droplets) { fill.alpha = (0.5f * d.life / DROPLET_LIFE * 255).toInt().coerceIn(0, 255); c.drawRect(d.x - 0.75f, d.y - 1.5f, d.x + 0.75f, d.y, fill) }
        fill.alpha = (0.6f * 255).toInt()
        for (f in flakes) c.drawCircle(f.x, f.y, f.r, fill)
        for (s in hail) c.drawCircle(s.x, s.y, s.r, fill)
        if (gusts.isNotEmpty()) {
            line.alpha = (0.3f * 255).toInt(); line.strokeWidth = 1f; path.reset()
            for (g in gusts) { val tail = g.x - (if (wind == 0f) 1f else sign(wind)) * g.len; val sway = sin(time * 3 + g.phase) * 4
                path.moveTo(g.x, g.y); path.quadTo((g.x + tail) / 2, g.y + sway, tail, g.y) }
            c.drawPath(path, line)
        }
        bolt?.let { b ->
            line.alpha = (0.8f * boltLife / BOLT_LIFE * 255).toInt().coerceIn(0, 255); line.strokeWidth = 2f; path.reset()
            path.moveTo(b[0], b[1]); var k = 2; while (k < b.size) { path.lineTo(b[k], b[k + 1]); k += 2 }
            c.drawPath(path, line)
        }
        if (flash > 0) { fill.alpha = (0.18f * flash * 255).toInt(); c.drawRect(0f, 0f, w, h, fill) }
        c.restore()
        if (view.isShown) view.postInvalidateDelayed(33)
    }

    private val PUFFS = arrayOf(floatArrayOf(-1.3f, 0.25f, 0.65f), floatArrayOf(-0.5f, -0.15f, 0.85f), floatArrayOf(0.4f, -0.3f, 1f), floatArrayOf(1.3f, 0.2f, 0.7f), floatArrayOf(0f, 0.35f, 0.8f))
    private val softPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Weiche Kanten wie soften(): auf ein Bild mit einem Punkt je 6 dp malen und gestreckt (gefiltert) zeichnen. */
    private fun soften(c: Canvas, dens: Float, alpha: Float, paint: (Canvas, Paint) -> Unit) {
        val sw = ceil(w / SOFT_CELL).toInt().coerceAtLeast(1); val sh = ceil(h / SOFT_CELL).toInt().coerceAtLeast(1)
        if (soft?.width != sw || soft?.height != sh) { soft = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888); softCanvas = Canvas(soft!!) }
        val sc = softCanvas ?: return
        soft!!.eraseColor(Color.TRANSPARENT)
        sc.save(); sc.scale(1f / SOFT_CELL, 1f / SOFT_CELL)
        softPaint.shader = null; softPaint.alpha = 255; paint(sc, softPaint)
        sc.restore()
        bmpPaint.alpha = (alpha * 255).toInt()
        c.drawBitmap(soft!!, null, android.graphics.RectF(0f, 0f, sw * SOFT_CELL.toFloat(), sh * SOFT_CELL.toFloat()), bmpPaint)
    }

    /** Sonne außerhalb der linken oberen Ecke: Schein und Strahlen. */
    private fun drawSun(c: Canvas, dens: Float) {
        val cx = -SUN_OFFSET; val cy = -SUN_OFFSET
        val rayLen = hypot(w - cx, h - cy)
        fill.shader = RadialGradient(cx, cy, max(h * 0.7f, 160f), Color.argb(51, 253, 184, 19), Color.argb(0, 253, 184, 19), Shader.TileMode.CLAMP)
        fill.alpha = 255; c.drawRect(0f, 0f, w, h, fill); fill.shader = null
        soften(c, dens, 1f) { sc, p ->
            p.shader = RadialGradient(cx, cy, rayLen, intArrayOf(Color.argb(13, 253, 184, 19), Color.argb(8, 253, 184, 19), Color.argb(0, 253, 184, 19)),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            path.reset()
            for (i in 0 until 12) {
                val a = sunAngle + i * (PI * 2 / 12).toFloat()
                path.moveTo(cx, cy)
                path.lineTo(cx + cos(a - 0.09f) * rayLen, cy + sin(a - 0.09f) * rayLen)
                path.lineTo(cx + cos(a + 0.09f) * rayLen, cy + sin(a + 0.09f) * rayLen)
                path.close()
            }
            sc.drawPath(path, p)
        }
    }
}
