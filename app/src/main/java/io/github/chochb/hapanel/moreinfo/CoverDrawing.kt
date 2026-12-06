package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * HA 2026.12 ha-state-control-cover: gezeichnete Abdeckung je Geräteklasse (Rollo, Rollladen, Jalousie, Vorhang,
 * Markise, Garagentor, Schiebetor, sonst schlichte Fläche; Lamellenmodus = Lamellen mit Pegel rechts).
 * Zeichnung im 200er-Raster wie das SVG des Frontends, Himmel dahinter, Federn für weiche Bewegung,
 * Antippen = Position setzen, Ziehen = ab aktueller Position, nur Auf/Zu = Wischen über die Hälfte.
 * Kein Canvas.clipPath (Android 8.1 lässt Zeilen frei): außen View-Outline, die Öffnung deckt ein Rahmen-Ring ab.
 */
@SuppressLint("ViewConstructor")
class CoverDrawing(ctx: Context) : View(ctx) {

    // ---------------------------------------------------------------- Daten von außen

    data class Drag(val value: Int, val swipeAction: String? = null, val passedHalfway: Boolean = false)
    data class Request(val mode: String, val value: Int)

    var deviceClass: String = ""
    var mode: String = "position"
        set(v) { if (field != v) { field = v; invalidate(); startLoop() } }
    var state: String = "unavailable"
    var attrs: JSONObject = JSONObject()
    var request: Request? = null
        set(v) { field = v; startLoop() }
    var dark = true
    /** Befehl: mode, action (open/close/set), value (bei set). */
    var onCommand: (String, String, Int?) -> Unit = { _, _, _ -> }
    var onDrag: (Drag?) -> Unit = {}

    private val sf get() = attrs.optInt("supported_features", 0)
    private fun has(f: Int) = sf and f != 0

    /** Zustand übernehmen (vom bind der Detailansicht). */
    fun update(deviceClass: String, state: String, attrs: JSONObject) {
        val first = this.attrs.length() == 0
        this.deviceClass = deviceClass; this.state = state; this.attrs = attrs
        if (first) resetMotion()
        startLoop(); invalidate()
    }

    // ---------------------------------------------------------------- Logik aus data/cover.ts

    private fun hasPositionControls() = has(OPEN) || has(CLOSE) || has(STOP) || has(SET_POS)
    fun canSetValue(m: String = mode) = if (m == "tilt") has(SET_TILT) else has(SET_POS)

    private fun valueFromState(): Float? = when (state) {
        "unknown", "unavailable" -> null
        "closed", "opening" -> 0f
        else -> 100f
    }

    fun currentValue(m: String): Float? {
        if (m == "tilt") {
            val tilt = if (attrs.has("current_tilt_position") && !attrs.isNull("current_tilt_position")) attrs.optDouble("current_tilt_position").toFloat() else null
            if (tilt != null || has(SET_TILT) || hasPositionControls()) return tilt
            return valueFromState()
        }
        val pos = if (attrs.has("current_position") && !attrs.isNull("current_position")) attrs.optDouble("current_position").toFloat() else null
        if (pos != null || has(SET_POS)) return pos
        return valueFromState()
    }

    private fun openTilt() = if (attrs.has("open_tilt_position")) attrs.optDouble("open_tilt_position").toFloat() else 100f

    private fun tiltAngle(tilt: Float): Float {
        if (attrs.has("tilt_start_angle") && attrs.has("tilt_end_angle") && !attrs.isNull("tilt_start_angle") && !attrs.isNull("tilt_end_angle")) {
            val s = attrs.optDouble("tilt_start_angle").toFloat(); val e = attrs.optDouble("tilt_end_angle").toFloat()
            return s + (e - s) * tilt / 100f
        }
        val open = openTilt()
        if (tilt <= open) return if (open == 0f) 0f else -90f * (open - tilt) / open
        return 90f * (tilt - open) / (100f - open)
    }

    private fun tiltOpenness(tilt: Float) = 100f * (1f - min(1f, abs(tiltAngle(tilt)) / 90f))
    private fun hasTiltControls() = has(OPEN_TILT) || has(CLOSE_TILT) || has(STOP_TILT) || has(SET_TILT)
    private val moving get() = state == "opening" || state == "closing"

    private val openCloseOnly: Boolean get() {
        val (o, c) = if (mode == "tilt") OPEN_TILT to CLOSE_TILT else OPEN to CLOSE
        return !canSetValue() && (has(o) || has(c))
    }

    private val valueUnknown: Boolean get() {
        if (mode == "tilt" && !canSetValue()) return false
        return currentValue(mode) == null
    }

    private val interactive: Boolean get() =
        state != "unavailable" && (canSetValue() || (openCloseOnly && currentValue(mode) != null))

    private val valueChanging get() = drag != null || request?.mode == mode

    // ---------------------------------------------------------------- Bewegung (spring.ts, wave.ts)

    class Spring {
        var value = 0f; var velocity = 0f
        fun jumpTo(v: Float): Boolean { velocity = 0f; if (value == v) return false; value = v; return true }
        fun moveTo(goal: Float, dt: Float, stiffness: Float = 7f, damping: Float = 1f): Boolean {
            if (abs(goal - value) < 0.05f && abs(velocity) < 0.5f) return jumpTo(goal)
            var left = dt
            while (left > 0f) {
                val step = min(0.016f, left)
                velocity += (stiffness * stiffness * (goal - value) - 2f * damping * stiffness * velocity) * step
                value += velocity * step
                if (value < 0f || value > 100f) { value = value.coerceIn(0f, 100f); velocity = 0f }
                left -= 0.016f
            }
            return true
        }
    }

    class Wave {
        var velocity = 0f; var phase = 0f; private var pos = 0f
        fun reset(p: Float) { jumpTo(p); phase = 0f }
        fun jumpTo(p: Float) { pos = p; velocity = 0f }
        fun moveTo(p: Float, dt: Float): Boolean {
            val frames = max(0.01f, dt * 1000f / 16.7f)
            val keep = 0.9f.pow(frames)
            val instant = (p - pos) / frames
            velocity = velocity * keep + instant * (1 - keep)
            if (abs(velocity) < 0.015f && abs(instant) < 0.001f) velocity = 0f
            pos = p
            if (velocity == 0f) return false
            phase += (0.06f + abs(velocity) * 0.03f) * frames
            return true
        }
    }

    private val coverSprings = mapOf("position" to Spring(), "tilt" to Spring())
    private val handleSprings = mapOf("position" to Spring(), "tilt" to Spring())
    private val handleMotions = mutableMapOf("position" to "follow", "tilt" to "follow")
    private val drawn = Spring()
    private var drawnMotion = "follow"
    private val wave = Wave()
    private var drag: Drag? = null
    private var looping = false
    private var lastFrame = 0L

    private fun drawingGoal(m: String): Float {
        currentValue(m)?.let { return it.coerceIn(0f, 100f) }
        if (m == "tilt" && !has(SET_TILT)) return 50f
        return coverSprings.getValue(m).value
    }

    private fun handleGoal(m: String): Float {
        val r = request
        if (r != null && r.mode == m) return r.value.toFloat()
        return drawingGoal(m).roundToInt().toFloat()
    }

    private fun resetMotion() {
        for (m in MODES) { val v = drawingGoal(m); coverSprings.getValue(m).jumpTo(v); handleSprings.getValue(m).jumpTo(v) }
        drawn.jumpTo(coverSprings.getValue("position").value)
        drawnMotion = "follow"; handleMotions["position"] = "follow"; handleMotions["tilt"] = "follow"
        wave.reset(coverSprings.getValue("position").value)
    }

    private fun startLoop() {
        if (looping || !isAttachedToWindow) return
        looping = true; lastFrame = SystemClock.uptimeMillis()
        postOnAnimation(tick)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); startLoop() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); looping = false; removeCallbacks(tick) }

    private val tick = object : Runnable {
        override fun run() {
            if (!looping) return
            val now = SystemClock.uptimeMillis()
            val dt = min(100L, now - lastFrame) / 1000f
            lastFrame = now
            var changed = false
            for (m in MODES) {
                changed = coverSprings.getValue(m).moveTo(drawingGoal(m), dt) or changed
                changed = moveHandle(m, dt) or changed
            }
            changed = moveDrawn(dt) or changed
            if (shape.usesWave) changed = wave.moveTo(coverSprings.getValue("position").value, dt) or changed
            // Fahrhinweis läuft dauerhaft, solange die Abdeckung fährt
            val hint = movingHintAngle() != null
            invalidate()
            if (changed || hint) postOnAnimation(this) else looping = false
        }
    }

    private fun moveDrawn(dt: Float): Boolean {
        val cover = coverSprings.getValue("position").value
        drawnMotion = when {
            drag != null && mode == "position" -> "drag"
            drawnMotion != "follow" && abs(drawn.value - cover) > 0.5f -> "return"
            else -> "follow"
        }
        return when (drawnMotion) {
            "drag" -> drawn.jumpTo(handleSprings.getValue("position").value)
            "return" -> drawn.moveTo(cover, dt, 30f)
            else -> drawn.jumpTo(cover)
        }
    }

    private fun moveHandle(m: String, dt: Float): Boolean {
        val h = handleSprings.getValue(m)
        val d = drag
        val r = request
        val prev = handleMotions.getValue(m)
        val motion = when {
            d != null && mode == m -> if (d.swipeAction != null) "swipe" else "drag"
            r != null && r.mode == m -> "request"
            (prev == "request" || prev == "return") && abs(h.value - coverSprings.getValue(m).value) > 0.5f -> "return"
            else -> "follow"
        }
        handleMotions[m] = motion
        return when (motion) {
            "drag" -> h.jumpTo(d!!.value.toFloat())
            "swipe" -> h.moveTo(d!!.value.toFloat(), dt, 22f, 0.8f)
            "request" -> h.moveTo(r!!.value.toFloat(), dt)
            "return" -> h.moveTo(coverSprings.getValue(m).value, dt, 30f)
            else -> h.jumpTo(coverSprings.getValue(m).value)
        }
    }

    // ---------------------------------------------------------------- Formen (shapes/*.ts)

    private interface Shape {
        val opens: Char            // u = nach oben, d = nach unten, l = nach links
        val gauge: Boolean get() = false
        val usesWave: Boolean get() = false
        fun cover(c: Canvas, pos: Float, tilt: Float)
        fun front(c: Canvas, pos: Float) {}
        fun handleAt(v: Float): FloatArray
        fun valueAt(x: Float, y: Float): Float
        fun targetLine(v: Float): Path? = null
    }

    private class Axis(val atEmpty: Float, val atFull: Float) {
        fun coordAt(v: Float) = atEmpty + (atFull - atEmpty) * v / 100f
        fun valueAt(c: Float) = (c - atEmpty) / (atFull - atEmpty) * 100f
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    private fun fill(c: Canvas, color: Int, l: Float, t: Float, w: Float, h: Float, rx: Float = 0f, alpha: Float = 1f) {
        p.shader = null; p.style = Paint.Style.FILL; p.color = mulAlpha(color, alpha)
        rect.set(l, t, l + w, t + h)
        if (rx > 0f) c.drawRoundRect(rect, rx, rx, p) else c.drawRect(rect, p)
    }

    private fun headrail(c: Canvas, height: Float) {
        // feDropShadow dy 1.2, Unschärfe 1.2, 18 %: zwei weiche Streifen statt Filter (Hardware-Canvas kennt keinen Schatten)
        fill(c, 0xFF000000.toInt(), L, T + height, W, 1.2f, alpha = 0.10f)
        fill(c, 0xFF000000.toInt(), L, T + height + 1.2f, W, 1.2f, alpha = 0.05f)
        fill(c, col.fabric, L, T, W, height)
    }

    private fun slat(c: Canvas, top: Float, thickness: Float) {
        val face = max(0.4f, thickness * 0.114f)
        fill(c, col.fabric, L, top, W, max(1f, thickness))
        if (thickness > 2.2f) {
            fill(c, col.seam, L, top + thickness - face, W, face)
            fill(c, col.lift, L, top, W, face * 0.55f, alpha = 0.75f)
        }
    }

    private fun horizontalLine(y: Float) = Path().apply { moveTo(L, y); lineTo(R, y) }

    // Rollo / Rollladen / Garagentor / Fläche (roller.ts)
    private val coverBottom = Axis(B, T + 10f)
    private fun rollHandleY(v: Float) = coverBottom.coordAt(v) - 2f

    private open inner class Rolling(val headrailH: Float?, val barH: Float) : Shape {
        override val opens = 'u'
        override fun handleAt(v: Float) = floatArrayOf(CX, rollHandleY(v))
        override fun valueAt(x: Float, y: Float) = coverBottom.valueAt(y + 2f)
        override fun targetLine(v: Float) = horizontalLine(rollHandleY(v))
        open fun details(c: Canvas, bottom: Float, pos: Float) {}
        override fun cover(c: Canvas, pos: Float, tilt: Float) {
            val bottom = coverBottom.coordAt(pos)
            fill(c, col.fabric, L, T, W, bottom - T)
            details(c, bottom, pos)
            fill(c, col.fabricEdge, L, bottom - barH, W, barH)
        }
        override fun front(c: Canvas, pos: Float) { headrailH?.let { headrail(c, it) } }
    }

    private val roller = Rolling(10.4f, 4f)
    private val panel = Rolling(null, 2f)

    private val shutter = object : Rolling(10.4f, 4f) {
        override fun details(c: Canvas, bottom: Float, pos: Float) {
            var lineY = bottom - 4f - 12f
            while (lineY > T) {
                p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = 1f; p.color = col.fabricEdge
                c.drawLine(L, lineY, R, lineY, p)
                if (pos > 0f) {
                    var slotX = L + 8f
                    while (slotX < R - 8f) { fill(c, col.slot, slotX, lineY - 1.2f, 7f, 2.4f, 1.2f); slotX += 16f }
                }
                lineY -= 12f
            }
        }
    }

    private val garage = object : Rolling(10.4f, 4f) {
        override fun details(c: Canvas, bottom: Float, pos: Float) {
            val ph = H / 5f
            val firstTop = bottom - H
            val lintel = T + 10.4f
            for (i in 0 until 5) {
                val top = firstTop + i * ph
                val pb = top + ph
                if (pb <= lintel) continue
                if (top < lintel) fill(c, 0xFF000000.toInt(), L, lintel, W, pb - lintel, alpha = 0.22f * (lintel - top) / ph)
                else fill(c, col.seam, L, top - 0.8f, W, 1.6f)
            }
        }
    }

    // Jalousie (venetian.ts)
    private val venetian = object : Rolling(8.8f, 0f) {
        override fun cover(c: Canvas, pos: Float, tilt: Float) {
            val thickness = 9f - 7f * tilt.coerceIn(0f, 100f) / 100f
            val count = ceil(H / 10f).toInt() + 1
            val first = T + thickness / 2f
            val pitch = (T + H - thickness / 2f - first) / (count - 1)
            val rail = coverBottom.coordAt(pos)
            val centers = FloatArray(count) { i ->
                max(first + i * 0.6f, min(first + i * pitch, rail - thickness / 2f - (count - 1 - i) * 0.6f))
            }
            val openness = FloatArray(count)
            for (i in 0 until count - 1) openness[i] = ((centers[i + 1] - centers[i] - 0.6f) / (pitch - 0.6f)).coerceIn(0f, 1f)
            openness[count - 1] = openness[count - 2]
            for (i in 0 until count) {
                val sh = 0.8f + (thickness - 0.8f) * openness[i]
                slat(c, centers[i] - max(0.5f, sh / 2f), sh)
            }
            val last = centers[count - 1]
            for (f in floatArrayOf(0.22f, 0.78f)) fill(c, col.seam, L + W * f - 0.7f, T, 1.4f, last + 1f - T, alpha = 0.85f)
        }
        override fun front(c: Canvas, pos: Float) { headrail(c, 8.8f) }
    }

    // Lamellenmodus (slats.ts) mit Pegel rechts
    private val tiltAxis = Axis(B - 16f, T + 16f)
    private val slats = object : Shape {
        override val opens = 'u'
        override val gauge = true
        override fun handleAt(v: Float) = floatArrayOf(R - 14f, tiltAxis.coordAt(v))
        override fun valueAt(x: Float, y: Float) = tiltAxis.valueAt(y)
        override fun cover(c: Canvas, pos: Float, tilt: Float) {
            val count = floor(H / 12f).toInt()
            val th = max(1.2f, 11f * (1f - tilt / 100f))
            for (i in 0 until count) slat(c, T + i * 12f + (12f - th) / 2f, th)
        }
    }

    // Markise (awning.ts)
    private val hem = Axis(T, T + H * 0.9f)
    private fun hemY(v: Float) = max(T + 8f, hem.coordAt(v))
    private fun scallops(pa: Path, bottom: Float) {
        val sw = W / 8f
        for (i in 8 downTo 1) pa.quadTo(L + (i - 0.5f) * sw, bottom + 6f, L + (i - 1) * sw, bottom)
    }
    private val awning = object : Shape {
        override val opens = 'd'
        override fun handleAt(v: Float) = floatArrayOf(CX, hemY(v))
        override fun valueAt(x: Float, y: Float) = hem.valueAt(y)
        override fun targetLine(v: Float): Path { val b = hemY(v); return Path().apply { moveTo(R, b); scallops(this, b) } }
        override fun cover(c: Canvas, pos: Float, tilt: Float) {
            val bottom = hemY(pos)
            path.reset(); path.moveTo(L, T); path.lineTo(R, T); path.lineTo(R, bottom); scallops(path, bottom); path.close()
            p.shader = null; p.style = Paint.Style.FILL; p.color = col.fabric
            c.drawPath(path, p)
            val sw = W / 8f
            for (i in 0 until 7) fill(c, col.seam, L + (i + 1) * sw - 0.3f, T, 0.6f, bottom - T, alpha = 0.5f)
        }
        override fun front(c: Canvas, pos: Float) { headrail(c, 10.4f) }
    }

    // Vorhang (curtain.ts) mit Schwingen beim Fahren
    private val freeEdge = Axis(R, L + 22f)
    private val curtain = object : Shape {
        override val opens = 'l'
        override val usesWave = true
        override fun handleAt(v: Float) = floatArrayOf(freeEdge.coordAt(v), CY)
        override fun valueAt(x: Float, y: Float) = freeEdge.valueAt(x)
        override fun targetLine(v: Float) = Path().apply { val x = freeEdge.coordAt(v); moveTo(x, T); lineTo(x, B) }
        private fun hang(t: Float) = t.pow(1.3f)
        private fun swingWave(t: Float, ph: Float, delay: Float = 0f) = sin(t * PI.toFloat() * 1.2f + ph - delay) * hang(t) * 1.4f
        private fun restWave(t: Float, ph: Float, delay: Float = 0f) = sin(t * PI.toFloat() * 2f + ph * 0.6f - delay) * hang(t)
        private fun line(xAt: (Float) -> Float) = FloatArray(13) { r -> xAt(r / 12f) }
        private fun rowY(r: Int) = T + H * r / 12f
        override fun cover(c: Canvas, pos: Float, tilt: Float) {
            val open = pos / 100f
            val width = freeEdge.coordAt(pos) - L
            val velocity = (-wave.velocity).coerceIn(-1.5f, 1.5f)
            val ph = wave.phase
            val swing = min(4.8f, abs(velocity) * 2.6f) * (if (velocity == 0f) 1f else sign(velocity))
            val rest = open * 1.4f
            val lag = { t: Float -> -abs(velocity) * 4.6f * t.pow(1.5f) * sign(velocity) }
            val hemX = line { t -> L + width + lag(t) + swing * swingWave(t, ph) + rest * restWave(t, ph) }
            fun fold(index: Int): FloatArray {
                val distance = 1f - index / 13f
                val weight = (1f - distance).pow(1.3f)
                return line { t ->
                    L + width * index / 13f + lag(t) * weight +
                        swing * 1.35f * swingWave(t, ph, distance * 3.2f) * weight +
                        rest * 1.6f * restWave(t, ph, distance * 2.5f) * open * (0.4f + 0.6f * weight)
                }
            }
            path.reset(); path.moveTo(L, T)
            for (r in 0..12) path.lineTo(hemX[r], rowY(r))
            path.lineTo(L, B); path.close()
            p.shader = null; p.style = Paint.Style.FILL; p.color = col.fabric
            c.drawPath(path, p)
            val folds = Array(12) { fold(it + 1) }
            p.color = col.stripe
            var i = 0
            while (i < folds.size - 1) {
                path.reset()
                for (r in 0..12) if (r == 0) path.moveTo(folds[i][r], rowY(r)) else path.lineTo(folds[i][r], rowY(r))
                for (r in 12 downTo 0) path.lineTo(folds[i + 1][r], rowY(r))
                path.close(); c.drawPath(path, p)
                i += 2
            }
        }
        override fun front(c: Canvas, pos: Float) { headrail(c, 6.4f) }
    }

    // Schiebetor (slide.ts)
    private val gateTop = T + H * 0.36f
    private val ground = B - 20f
    private val gateH = ground - gateTop
    private val boardH = (gateH - 4f * 5) / 6f
    private val leadingEdge = Axis(R, R - (W - 28f))
    private val grass = Path().apply {
        moveTo(L, B); lineTo(L, ground)
        var x = L; var i = 0
        while (x < R) { quadTo(x + 4.5f, ground - (if (i % 3 == 1) 6f else 4f), x + 9f, ground); x += 9f; i++ }
        lineTo(x, B); close()
    }
    private val gate = object : Shape {
        override val opens = 'l'
        override fun handleAt(v: Float) = floatArrayOf(leadingEdge.coordAt(v), gateTop + gateH / 2f)
        override fun valueAt(x: Float, y: Float) = leadingEdge.valueAt(x)
        override fun targetLine(v: Float) = Path().apply { val x = leadingEdge.coordAt(v); moveTo(x, gateTop); lineTo(x, ground) }
        override fun cover(c: Canvas, pos: Float, tilt: Float) {
            val left = leadingEdge.coordAt(pos) - W
            for (i in 0 until 6) fill(c, col.metal, left, gateTop + i * (boardH + 4f), W, boardH, 2f)
            fill(c, col.metal, left, gateTop, 7f, gateH, 2f)
            fill(c, col.metal, left + W - 7f, gateTop, 7f, gateH, 2f)
        }
        override fun front(c: Canvas, pos: Float) {
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(0f, ground - 6f, 0f, B, col.grassTop, col.grassBottom, Shader.TileMode.CLAMP)
            c.drawPath(grass, p); p.shader = null
        }
    }

    private val shape: Shape get() = if (mode == "tilt") slats else when (deviceClass) {
        "awning" -> awning; "blind" -> venetian; "curtain" -> curtain; "garage" -> garage
        "gate" -> gate; "shade" -> roller; "shutter" -> shutter
        else -> panel   // door, window, damper, ohne Klasse: schlichte Fläche
    }

    // ---------------------------------------------------------------- Farben (cover-drawing-styles.ts)

    private class Colors(
        val skyTop: Int, val skyBottom: Int, val skyWarm: Int, val skyCool: Int, val fabric: Int, val fabricEdge: Int,
        val seam: Int, val lift: Int, val stripe: Int, val slot: Int, val metal: Int, val grassTop: Int, val grassBottom: Int,
        val handle: Int, val handleIcon: Int, val gauge: Int, val shadow: Int,
    )

    private val light = Colors(0xFF9ED3F6.toInt(), 0xFF3F97E6.toInt(), 0xFFFFFFFF.toInt(), 0xFF2B86D9.toInt(), 0xFFE1E1E1.toInt(),
        0xFFBDBDBD.toInt(), 0xFFBDBDBD.toInt(), 0xFFF5F5F5.toInt(), 0xFFFFFFFF.toInt(), 0xFFCFE8FB.toInt(), 0xFF6F7A84.toInt(),
        0xFFA8D49A.toInt(), 0xFF7FB071.toInt(), 0xFFFFFFFF.toInt(), 0xFF5F6A74.toInt(), 0x1F000000, 0x47000000)
    private val darkColors = Colors(0xFF1A2140.toInt(), 0xFF2C5490.toInt(), 0xFF3E59A6.toInt(), 0xFF0A1733.toInt(), 0xFF5A6069.toInt(),
        0xFF858E99.toInt(), 0xFF464B53.toInt(), 0xFF6E757E.toInt(), 0xFF676E78.toInt(), 0xFF3B5F96.toInt(), 0xFF9AA5B0.toInt(),
        0xFF3F6B45.toInt(), 0xFF2B4A31.toInt(), 0xFFF2F4F6.toInt(), 0xFF3A4149.toInt(), 0x47000000, 0x99000000.toInt())
    private val col get() = if (dark) darkColors else light

    /** Rahmen: disabled-color 20 % über der Dialogfläche. */
    var frameColor: Int = 0xFF2A2A2A.toInt()

    // ---------------------------------------------------------------- Zeichnen

    init {
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 22f * view.width / VB)
            }
        }
        clipToOutline = true
        isFocusable = true
        contentDescription = "cover"
    }

    private val ring = Path()
    private var skyShaders: Triple<Shader, Shader, Shader>? = null
    private var skyDark: Boolean? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); invalidateOutline() }

    private fun sky(): Triple<Shader, Shader, Shader> {
        skyShaders?.takeIf { skyDark == dark }?.let { return it }
        val k = col
        // radialGradient r in % des Rahmens (objectBoundingBox): Mittel 180 → r ≈ 0.58·180
        val s = Triple<Shader, Shader, Shader>(
            LinearGradient(0f, T, 0f, B, k.skyTop, k.skyBottom, Shader.TileMode.CLAMP),
            RadialGradient(L + W * 0.22f, T + H * 0.14f, W * 0.58f, intArrayOf(mulAlpha(k.skyWarm, 0.55f), mulAlpha(k.skyWarm, 0f)), null, Shader.TileMode.CLAMP),
            RadialGradient(L + W * 0.82f, T + H * 0.92f, W * 0.62f, intArrayOf(mulAlpha(k.skyCool, 0.45f), mulAlpha(k.skyCool, 0f)), null, Shader.TileMode.CLAMP),
        )
        skyShaders = s; skyDark = dark
        return s
    }

    private fun movingHintAngle(): Float? {
        if (mode != "position" || valueUnknown || !moving) return null
        val opening = when (shape.opens) { 'd' -> 180f; 'l' -> -90f; else -> 0f }
        return if (state == "opening") opening else opening + 180f
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        val s = width / VB
        c.save(); c.scale(s, s)
        val sh = shape
        val unknown = valueUnknown
        val changing = valueChanging
        val cover = coverSprings.getValue(mode).value
        val handle = handleSprings.getValue(mode).value
        val withHandle = interactive && (!unknown || changing)
        val withTarget = changing && (unknown || abs(handle - cover) > 1f)
        val tiltOpen = when {
            mode == "tilt" && drag != null -> tiltOpenness(drag!!.value.toFloat())
            hasTiltControls() -> tiltOpenness(coverSprings.getValue("tilt").value)
            else -> 0f
        }
        val pos = drawn.value

        // Rahmen
        p.shader = null; p.style = Paint.Style.FILL; p.color = frameColor
        c.drawRect(0f, 0f, VB, VB, p)
        // Himmel
        val (s1, s2, s3) = sky()
        for (shd in listOf(s1, s2, s3)) { p.shader = shd; c.drawRect(L, T, R, B, p) }
        p.shader = null
        // Abdeckung
        if (!(unknown && drawnMotion == "follow")) sh.cover(c, pos, if (mode == "tilt") tiltOpenness(if (drag != null) drag!!.value.toFloat() else coverSprings.getValue("tilt").value) else tiltOpen)
        sh.front(c, pos)
        if (withTarget) sh.targetLine(handle)?.let { line ->
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.strokeCap = Paint.Cap.ROUND; p.color = col.shadow
            c.save(); c.translate(0f, 1f); c.drawPath(line, p); c.restore()
            p.color = col.handle; c.drawPath(line, p)
        }
        // Öffnung abrunden: Ring (außen Rechteck, innen Rundung 12) in Rahmenfarbe, Rand 3 breit
        ring.reset(); ring.fillType = Path.FillType.EVEN_ODD
        ring.addRect(0f, 0f, VB, VB, Path.Direction.CW)
        rect.set(L, T, R, B); ring.addRoundRect(rect, 12f, 12f, Path.Direction.CW)
        p.style = Paint.Style.FILL; p.color = frameColor; c.drawPath(ring, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f
        rect.set(L - 0.5f, T - 0.5f, R + 0.5f, B + 0.5f); c.drawRoundRect(rect, 12.5f, 12.5f, p)

        movingHintAngle()?.let { drawMovingHint(c, sh, it) }
        if (withHandle) drawHandle(c, sh, handle)
        c.restore()
    }

    private fun drawMovingHint(c: Canvas, sh: Shape, angle: Float) {
        val r = request
        val anchor = if (r != null && r.mode == mode) r.value.toFloat() else coverSprings.getValue(mode).value
        val (x, y) = sh.handleAt(if (anchor >= 50f) anchor / 2f else (anchor + 100f) / 2f).let { it[0] to it[1] }
        // drift 1,4 s: 4 → −4 versetzt, Deckkraft 0 → 1 → 0
        val t = (SystemClock.uptimeMillis() % 1400L) / 1400f
        val dy = 4f - 8f * t
        val a = if (t < 0.5f) t * 2f else (1f - t) * 2f
        c.save(); c.translate(x, y); c.rotate(angle); c.translate(0f, dy)
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        fun chevron(y0: Float, op: Float) {
            path.reset(); path.moveTo(-6f, y0 + 6f); path.lineTo(0f, y0); path.lineTo(6f, y0 + 6f)
            p.color = mulAlpha(col.shadow, op * a); c.save(); c.translate(0f, 1f); c.drawPath(path, p); c.restore()
            p.color = mulAlpha(col.handle, op * a); c.drawPath(path, p)
        }
        chevron(0.5f, 0.8f * 0.45f)
        chevron(-6.5f, 0.8f)
        c.restore()
    }

    private fun drawHandle(c: Canvas, sh: Shape, v: Float) {
        val pt = sh.handleAt(v)
        p.shader = null
        if (!sh.gauge) {
            c.save(); c.translate(pt[0], pt[1]); if (sh.opens != 'l') c.rotate(90f)
            p.style = Paint.Style.FILL
            // drop-shadow 0 1 2: weicher Ring unter dem Knopf
            p.color = mulAlpha(col.shadow, 0.5f); c.drawCircle(0f, 1.5f, 12.8f, p)
            p.color = mulAlpha(col.shadow, 0.6f); c.drawCircle(0f, 1f, 12.2f, p)
            p.color = col.handle; c.drawCircle(0f, 0f, 12f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = col.handleIcon
            path.reset()
            path.moveTo(-2.5f, -3.5f); path.lineTo(-6f, 0f); path.lineTo(-2.5f, 3.5f)
            path.moveTo(2.5f, -3.5f); path.lineTo(6f, 0f); path.lineTo(2.5f, 3.5f)
            c.drawPath(path, p)
            c.restore()
            return
        }
        val railTop = sh.handleAt(100f)[1]; val railBottom = sh.handleAt(0f)[1]
        p.style = Paint.Style.FILL; p.color = col.gauge
        rect.set(pt[0] - 8f, railTop - 8f, pt[0] + 8f, railBottom + 8f); c.drawRoundRect(rect, 8f, 8f, p)
        p.color = mulAlpha(col.shadow, 0.6f); c.drawCircle(pt[0], pt[1] + 0.5f, 6.4f, p)
        p.color = col.handle; c.drawCircle(pt[0], pt[1], 6f, p)
    }

    // ---------------------------------------------------------------- Bedienung (Antippen, Ziehen, Wischen)

    private var downX = 0f; private var downY = 0f
    private var startPointer = 0f; private var startValue = 0f
    private var dragging = false
    private var swipeAction: String? = null
    private var gesture = false

    private fun pointerValue(e: MotionEvent): Float = shape.valueAt(e.x / width * VB, e.y / height * VB)

    private fun setDrag(d: Drag?) {
        val prev = drag
        drag = d
        startLoop()
        if (d == null && prev == null) return
        val changed = d == null || prev == null ||
            (if (d.swipeAction != null) d.passedHalfway != prev.passedHalfway else d.value != prev.value)
        if (changed) onDrag(d)
        invalidate()
    }

    private fun swipeResistance(distance: Float) = 20f * (1f - exp(-max(0f, distance) / 30f))

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture = false
                if (!interactive) return false
                downX = e.x; downY = e.y; dragging = false
                startPointer = pointerValue(e)
                swipeAction = null
                if (openCloseOnly) {
                    val action = if (handleGoal(mode) >= 50f) "close" else "open"
                    val f = when { mode == "tilt" && action == "open" -> OPEN_TILT; mode == "tilt" -> CLOSE_TILT; action == "open" -> OPEN; else -> CLOSE }
                    if (!has(f)) return false
                    swipeAction = action
                } else {
                    startValue = if (valueUnknown && request?.mode != mode) startPointer else handleGoal(mode)
                }
                gesture = true
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!gesture) return false
                if (!dragging && hypot(e.x - downX, e.y - downY) < 6f * resources.displayMetrics.density) return true
                dragging = true
                val pointer = pointerValue(e)
                val action = swipeAction
                if (action == null) {
                    setDrag(Drag((startValue + pointer - startPointer).roundToInt().coerceIn(0, 100)))
                } else {
                    val closing = action == "close"
                    val progress = (pointer - startPointer) * (if (closing) -1f else 1f)
                    val passed = progress > 50f
                    val d = drag
                    if (d?.swipeAction != null && d.passedHalfway != passed) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val travel = if (passed) 100f - swipeResistance(100f - progress) else swipeResistance(progress)
                    // Drag-Wert im Wischmodus ungerundet (für die Feder): auf Hundertstel genau halten
                    setDrag(Drag((if (closing) 100f - travel else travel).roundToInt(), action, passed))
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!gesture) return false
                gesture = false
                val action = swipeAction
                if (dragging) {
                    val d = drag
                    setDrag(null)
                    if (action == null) d?.let { onCommand(mode, "set", it.value) }
                    else if (d?.passedHalfway == true) onCommand(mode, action, null)
                } else {
                    val pointer = pointerValue(e)
                    if (action == null) onCommand(mode, "set", pointer.roundToInt().coerceIn(0, 100))
                    else if ((pointer >= 50f) != (action == "close")) onCommand(mode, action, null)
                    performClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> { if (gesture) { gesture = false; setDrag(null) }; return true }
        }
        return super.onTouchEvent(e)
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    companion object {
        const val OPEN = 1; const val CLOSE = 2; const val SET_POS = 4; const val STOP = 8
        const val OPEN_TILT = 16; const val CLOSE_TILT = 32; const val STOP_TILT = 64; const val SET_TILT = 128
        private val MODES = listOf("position", "tilt")
        private const val VB = 200f
        private const val L = 10f; private const val T = 10f; private const val R = 190f; private const val B = 190f
        private const val W = 180f; private const val H = 180f; private const val CX = 100f; private const val CY = 100f

        fun mulAlpha(c: Int, a: Float): Int = (c and 0x00FFFFFF) or (((c ushr 24) * a).roundToInt().coerceIn(0, 255) shl 24)
    }
}
