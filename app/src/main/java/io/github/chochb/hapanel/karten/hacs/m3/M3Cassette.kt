package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.View
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * m3-media-card style: cassette (m3-cards 2.16.0, shared/cassette/cassette.ts + geometry.ts + label-aging.ts):
 * Kassette 300×190 (Gehäuse r20), Etikett = Cover (sonst Webmuster in Akzentfarbe), Papierstreifen mit Titel,
 * „Interpret · Album · Jahr“ und Seite (rot); Fenster mit zwei Bandwickeln, deren Radien dem Fortschritt folgen
 * (Fläche konstant), Naben drehen mit ω = v / r und laufen an/aus (0,28 s). Das Etikett altert mit dem Erscheinungsjahr
 * (Papier vergilbt, Flecken, Kanten) – Muster aus Interpret|Album als Seed, überall gleich.
 */
@SuppressLint("ViewConstructor")
class M3CassetteView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    var trackTitle = ""; var artist = ""; var album = ""; var year: Int? = null; var side = "A"
    var aging = true; var state = "idle"; var position: Double? = null; var duration: Double? = null; var updatedAt: Long? = null
    var spinning = true; var notice = ""; var accent = 0xFF9F86FF.toInt()
    var picture: Bitmap? = null
        set(v) { field = v; shader = null; invalidate() }

    private var shader: BitmapShader? = null
    private var speed = 0f; private var angleL = 0f; private var angleR = 0f; private var last = 0L; private var running = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Theme.typeface(400) }

    fun update() { invalidate(); sync() }

    private val playing get() = state == "playing"
    private val blank get() = state !in setOf("playing", "paused", "buffering")

    private fun progress(now: Long = System.currentTimeMillis()): Float {
        val d = duration ?: return 0f; val pos = position ?: return 0f
        if (d <= 0) return 0f
        var x = pos
        if (playing) updatedAt?.let { x += max(0.0, (now - it) / 1000.0) }
        return (min(x, d) / d).toFloat().coerceIn(0f, 1f)
    }

    override fun onMeasure(w: Int, h: Int) { val ww = MeasureSpec.getSize(w); setMeasuredDimension(ww, (ww * H / W).roundToInt()) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); sync() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop() }
    override fun onVisibilityChanged(changedView: View, visibility: Int) { super.onVisibilityChanged(changedView, visibility); sync() }

    private fun sync() {
        val wants = spinning && isAttachedToWindow && isShown && (playing || speed > 0.01f)
        if (wants && !running) { running = true; last = System.nanoTime(); Choreographer.getInstance().postFrameCallback(this) }
        else if (!wants) { stop(); if (!playing) speed = 0f }
    }
    private fun stop() { if (running) Choreographer.getInstance().removeFrameCallback(this); running = false }

    override fun doFrame(frameTimeNanos: Long) {
        running = false
        val dt = ((frameTimeNanos - last) / 1e9).coerceIn(0.0, 0.1).toFloat(); last = frameTimeNanos
        val target = if (playing) 1f else 0f
        speed += (target - speed) * (1 - exp(-dt / COAST_S))
        val (l, r) = radii(progress())
        val deg = (180 / Math.PI).toFloat()
        angleL = (angleL - TAPE / l * speed * dt * deg) % 360
        angleR = (angleR - TAPE / r * speed * dt * deg) % 360
        invalidate()
        sync()
    }

    override fun onDraw(c: Canvas) {
        val s = width / W
        c.save(); c.scale(s, s)
        val blankNow = blank
        val age = if (aging && !blankNow) ageOf(year) else 0f
        val seed = seedOf("$artist|${album.ifEmpty { trackTitle }}")
        // Gehäuse
        p.style = Paint.Style.FILL
        p.color = M3.mix(0xFF1B1A1F.toInt(), accent, 0.10f); c.drawRoundRect(RectF(0f, 0f, W, H), 20f, 20f, p)
        // Etikett: Cover bzw. Webmuster
        val label = RectF(14f, 12f, W - 14f, 136f)
        val pic = if (!blankNow) picture else null
        c.save(); val clip = Path().apply { addRoundRect(label, 12f, 12f, Path.Direction.CW) }; c.clipPath(clip)
        if (pic != null) {
            val sh = shader ?: BitmapShader(pic, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { shader = it }
            val sc = max(label.width() / pic.width, label.height() / pic.height)
            sh.setLocalMatrix(Matrix().apply { setScale(sc, sc); postTranslate(label.centerX() - pic.width * sc / 2, label.centerY() - pic.height * sc / 2) })
            p.shader = sh
            p.colorFilter = if (age > 0) ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1 - age * 0.35f)
                postConcat(ColorMatrix().apply { val k = age * 0.45f; set(floatArrayOf(1 - 0.607f * k, 0.769f * k, 0.189f * k, 0f, 0f, 0.349f * k, 1 - 0.314f * k, 0.168f * k, 0f, 0f,
                    0.272f * k, 0.534f * k, 1 - 0.869f * k, 0f, 0f, 0f, 0f, 0f, 1f, 0f)) }) }) else null
            c.drawRect(label, p); p.shader = null; p.colorFilter = null
        } else {
            p.color = if (blankNow) 0xFF2A292E.toInt() else M3.mix(0xFF26242B.toInt(), accent, 0.30f); c.drawRect(label, p)
            p.color = if (blankNow) 0xFF2A292E.toInt() else M3.mix(0xFF2C2A31.toInt(), accent, 0.38f)
            c.save(); c.rotate(35f); var x = -300f; while (x < 400f) { c.drawRect(x, -400f, x + 3f, 400f, p); x += 8f }; c.restore()
        }
        c.restore()
        // Papierstreifen
        val px = 20f; val py = 18f; val pw = W - 40f; val ph = 36f
        p.color = paperColor(age); c.drawPath(paperPath(seed, age, px, py, pw, ph), p)
        p.color = 0xFF9A6A2C.toInt()
        for (st in stains(seed, age, pw, ph)) { p.alpha = (st[3] * 255).roundToInt(); c.drawCircle(px + st[0], py + st[1], st[2], p) }
        p.alpha = 255
        tp.textAlign = Paint.Align.LEFT
        if (blankNow) {
            if (state == "unavailable" && notice.isNotEmpty()) { tp.textSize = 8.5f; tp.color = 0xFF4D463C.toInt(); tp.typeface = Theme.typeface(400); c.drawText(cut(notice, 50), px + 10, py + 22, tp) }
        } else {
            val ink = (inkOpacity(age) * 255).roundToInt()
            tp.textSize = 13f; tp.typeface = Theme.typeface(600); tp.color = 0xFF24211C.toInt(); tp.alpha = ink
            c.drawText(cut(trackTitle, 34), px + 10, py + 16, tp)
            val sub = listOf(artist, album, year?.toString() ?: "").filter { it.isNotEmpty() }.joinToString(" · ")
            if (sub.isNotEmpty()) { tp.textSize = 8.5f; tp.typeface = Theme.typeface(400); tp.color = 0xFF4D463C.toInt(); tp.alpha = ink; c.drawText(cut(sub, 50), px + 10, py + 29, tp) }
            tp.textSize = 24f; tp.typeface = Theme.typeface(500); tp.color = 0xFFC3352C.toInt(); tp.textAlign = Paint.Align.RIGHT
            c.drawText(side, px + pw - 10, py + 28, tp); tp.textAlign = Paint.Align.LEFT
        }
        // Fenster mit Bandwickeln
        val win = RectF(70f, 62f, 230f, 112f)
        p.color = 0xFF141317.toInt(); c.drawRoundRect(win, 25f, 25f, p)
        val (l, r) = radii(if (blankNow) 0f else progress())
        c.save(); c.clipPath(Path().apply { addRoundRect(win, 25f, 25f, Path.Direction.CW) })
        p.color = 0xFF4A3328.toInt(); c.drawCircle(LX, RY, l, p); c.drawCircle(RX, RY, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.6f; p.color = 0xFF5C4134.toInt(); c.drawCircle(LX, RY, l, p); c.drawCircle(RX, RY, r, p)
        c.restore()
        p.strokeWidth = 3f; p.color = M3.mix(0xFF3A383F.toInt(), accent, 0.18f); c.drawRoundRect(win, 25f, 25f, p)
        p.style = Paint.Style.FILL
        hub(c, LX, angleL); hub(c, RX, angleR)
        // Kopföffnung, Löcher, Schrauben
        p.color = M3.mix(0xFF151418.toInt(), accent, 0.06f)
        c.drawPath(Path().apply { moveTo(66f, H); lineTo(84f, 148f); lineTo(216f, 148f); lineTo(234f, H); close() }, p)
        p.color = 0xFF050506.toInt()
        c.drawCircle(104f, 172f, 4f, p); c.drawCircle(196f, 172f, 4f, p)
        c.drawRoundRect(RectF(124f, 167f, 132f, 175f), 2f, 2f, p); c.drawRoundRect(RectF(168f, 167f, 176f, 175f), 2f, 2f, p)
        for ((x, y) in listOf(9f to 9f, W - 9f to 9f, 9f to H - 9f, W - 9f to H - 9f, W / 2 to 156f)) {
            p.style = Paint.Style.FILL; p.color = 0xFF2C2B31.toInt(); c.drawCircle(x, y, 4f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 0.8f; p.color = 0xFF3D3C43.toInt(); c.drawCircle(x, y, 4f, p)
            p.strokeWidth = 0.9f; p.color = 0xFF6D6B74.toInt(); p.strokeCap = Paint.Cap.ROUND
            c.drawLine(x - 2.2f, y, x + 2.2f, y, p); c.drawLine(x, y - 2.2f, x, y + 2.2f, p)
        }
        p.style = Paint.Style.FILL
        c.restore()
    }

    private fun hub(c: Canvas, cx: Float, angle: Float) {
        c.save(); c.rotate(angle, cx, RY)
        p.color = 0xFFECE8E1.toInt(); c.drawCircle(cx, RY, R0, p)
        p.color = 0xFF141317.toInt(); c.drawCircle(cx, RY, R0 - 3.4f, p)
        p.color = 0xFFECE8E1.toInt()
        for (a in 0 until 360 step 60) { c.save(); c.rotate(a.toFloat(), cx, RY); c.drawRoundRect(RectF(cx - 1.3f, RY - R0 + 1.2f, cx + 1.3f, RY - R0 + 4.4f), 0.6f, 0.6f, p); c.restore() }
        c.restore()
    }

    companion object {
        const val W = 300f; const val H = 190f
        private const val R0 = 9f; private const val R1 = 30f
        private const val LX = 110f; private const val RX = 190f; private const val RY = 87f
        private const val TAPE = 60f; private const val COAST_S = 0.28f

        fun radii(pr: Float): Pair<Float, Float> { val q = pr.coerceIn(0f, 1f); val span = R1 * R1 - R0 * R0
            return sqrt(R0 * R0 + (1 - q) * span) to sqrt(R0 * R0 + q * span) }
        private fun cut(s: String, n: Int) = if (s.length > n) s.substring(0, n - 1).trimEnd() + "…" else s

        // ---- label-aging.ts ----
        fun ageOf(year: Int?, now: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): Float =
            if (year == null) 0f else ((now - year) / 60f).coerceIn(0f, 1f)
        fun seedOf(text: String): Int { var h = 0x811c9dc5.toInt(); for (ch in text) { h = h xor ch.code; h *= 0x01000193 }; return h }
        /** mulberry32 */
        private fun rng(seed: Int): () -> Float { var a = seed
            return { a += 0x6d2b79f5; var t = a; t = (t xor (t ushr 15)) * (t or 1); t = t xor (t + (t xor (t ushr 7)) * (t or 61))
                ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f } }
        fun paperColor(age: Float): Int { val a = age.coerceIn(0f, 1f)
            return Color.rgb((247 + (226 - 247) * a).roundToInt(), (243 + (205 - 243) * a).roundToInt(), (234 + (152 - 234) * a).roundToInt()) }
        fun inkOpacity(age: Float) = 1 - 0.15f * age.coerceIn(0f, 1f)
        /** [x, y, r, opacity] */
        fun stains(seed: Int, age: Float, w: Float, h: Float): List<FloatArray> { val a = age.coerceIn(0f, 1f); val next = rng(seed xor 0x5bd1e995)
            return (0 until (a * 7).roundToInt()).map { floatArrayOf(next() * w, next() * h, 1.5f + next() * 5, 0.06f + a * 0.22f * next()) } }
        fun paperPath(seed: Int, age: Float, x: Float, y: Float, w: Float, h: Float): Path {
            val a = age.coerceIn(0f, 1f); val next = rng(seed xor 0x9e3779b9.toInt()); val amp = a * 1.1f; val steps = 12
            val path = Path()
            for (i in 0..steps) { val px = x + w * i / steps; val py = y + (next() - 0.5f) * 2 * amp; if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
            for (i in steps downTo 0) path.lineTo(x + w * i / steps, y + h + (next() - 0.5f) * 2 * amp)
            path.close(); return path
        }

        /** year-source.ts localYear: Zahl, Vorlage-freier Text, Entität, „attribute:<name>“, sonst eigene Attribute des Players. */
        fun parseYear(v: Any?): Int? {
            val now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            if (v is Number) { val d = v.toDouble(); return if (d >= 1900 && d <= now + 1) d.toInt() else null }
            val s = v as? String ?: return null
            val m = Regex("(?:^|\\D)(19\\d\\d|20\\d\\d)(?!\\d)").find(s) ?: return null
            return m.groupValues[1].toInt().takeIf { it <= now + 1 }
        }
        fun localYear(setting: Any?, attrs: org.json.JSONObject, p: Panel): Int? {
            if (setting != null && setting != org.json.JSONObject.NULL && setting.toString().isNotEmpty()) {
                if (setting is Number) return parseYear(setting)
                val s = setting.toString().trim()
                if (s.startsWith("attribute:")) return parseYear(attrs.opt(s.removePrefix("attribute:").trim()))
                if (Regex("^[a-z_]+\\.[a-z0-9_]+$").matches(s)) return parseYear(p.state(s)?.state)
                return parseYear(s)
            }
            for (k in listOf("media_year", "media_album_release_date", "media_release_date", "release_date", "year")) parseYear(attrs.opt(k))?.let { return it }
            return null
        }
    }
}
