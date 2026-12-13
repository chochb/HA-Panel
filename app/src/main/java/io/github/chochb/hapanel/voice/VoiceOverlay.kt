package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ab 3.2b3 (HA-Panel#48): optional visual cue for the voice assistant, over everything (also the screen saver).
// Edge glow: pulses while listening, a light arc runs round while processing, green/red briefly for the answer.
// Bubble: orb bottom centre (bars follow the microphone level, sweeps while processing, check mark for the answer)
// with the recognised sentence and the answer as text. Mode and colour come from voice_config (visual, color).
object VoiceOverlay {
    enum class Phase { LISTEN, THINK, ANSWER, ERROR }

    private var root: FrameLayout? = null
    private var edge: EdgeView? = null
    private var orb: OrbView? = null
    private var text: TextView? = null
    private var anim: ValueAnimator? = null
    private var hideAt: Runnable? = null

    /** off | edge | bubble | both */
    var mode = "off"
    var color = 0xFF4FA3FF.toInt()
    /** ab 3.2b5: Farbe der laufenden Sitzung (Aktivwort 1 oder 2), gesetzt beim Zuhören. */
    private var current = 0
    val edgeOn get() = mode == "edge" || mode == "both"
    val bubbleOn get() = mode == "bubble" || mode == "both"

    fun parseColor(s: String?): Int = runCatching { Color.parseColor(s) }.getOrDefault(0xFF4FA3FF.toInt())

    fun show(a: Activity, phase: Phase, label: String? = null, body: String? = null, color: Int? = null) {
        if (mode == "off") return
        if (color != null) current = color else if (current == 0) current = this.color
        val r = ensure(a)
        hideAt?.let { r.removeCallbacks(it) }; hideAt = null
        (r.parent as? ViewGroup)?.let { p -> if (p.indexOfChild(r) != p.childCount - 1) r.bringToFront() }
        r.visibility = View.VISIBLE
        r.animate().cancel(); r.alpha = 1f
        val c = when (phase) { Phase.ANSWER -> 0xFF43C463.toInt(); Phase.ERROR -> 0xFFE5484D.toInt(); else -> current }
        edge?.apply { visibility = if (edgeOn) View.VISIBLE else View.GONE; set(phase, c) }
        orb?.apply { visibility = if (bubbleOn) View.VISIBLE else View.GONE; set(phase, c) }
        text?.apply {
            val t = when {
                body.isNullOrEmpty() -> label.orEmpty()
                label.isNullOrEmpty() -> body
                else -> "$label\n$body"
            }
            this.text = t
            visibility = if (bubbleOn && t.isNotEmpty()) View.VISIBLE else View.GONE
        }
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (phase == Phase.THINK) 1400 else 1200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { v -> val f = v.animatedValue as Float; edge?.tick(f); orb?.tick(f) }
            start()
        }
        // safety net: the voice loop can fall back to listening without a UI event (MAX_WAIT_MS)
        hide(70_000)
    }

    /** Hide after [delayMs] (fades out). */
    fun hide(delayMs: Long = 0) {
        val r = root ?: return
        hideAt?.let { r.removeCallbacks(it) }
        val run = Runnable {
            r.animate().alpha(0f).setDuration(250).withEndAction { r.visibility = View.GONE; anim?.cancel(); anim = null }.start()
        }
        hideAt = run
        if (delayMs > 0) r.postDelayed(run, delayMs) else run.run()
    }

    private fun ensure(a: Activity): FrameLayout {
        root?.let { if (it.context === a) return it }
        val decor = a.window.decorView as ViewGroup
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val d = a.resources.displayMetrics.density
        val r = FrameLayout(a).apply { isClickable = false; isFocusable = false; visibility = View.GONE }
        val e = EdgeView(a)
        r.addView(e, FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val o = OrbView(a)
        col.addView(o, LinearLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt()))
        val t = TextView(a).apply {
            setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; maxLines = 4
            maxWidth = (460 * d).toInt()
            setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply { cornerRadius = 16 * d; setColor(0xE0141416.toInt()) }
        }
        col.addView(t, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (8 * d).toInt() })
        r.addView(col, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (24 * d).toInt() })
        decor.addView(r, FrameLayout.LayoutParams(-1, -1))
        root = r; edge = e; orb = o; text = t
        return r
    }

    /** Edge glow: 4 dp line plus a soft inner gradient; THINK draws a bright segment running round the frame. */
    private class EdgeView(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d }
        private val glow = Paint()
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5 * d; strokeCap = Paint.Cap.ROUND }
        private var phase = Phase.LISTEN
        private var color = 0
        private var f = 0f
        private val path = Path()
        private var measure: PathMeasure? = null
        private val seg = Path()

        fun set(p: Phase, c: Int) { phase = p; color = c; invalidate() }
        fun tick(v: Float) { f = v; invalidate() }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            path.reset()
            val i = 2.5f * d
            path.addRoundRect(RectF(i, i, w - i, h - i), 10 * d, 10 * d, Path.Direction.CW)
            measure = PathMeasure(path, true)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // pulsing strength while listening, steady otherwise
            val k = if (phase == Phase.LISTEN) 0.55f + 0.45f * (0.5f + 0.5f * sin(f * 2 * Math.PI).toFloat()) else 1f
            if (phase != Phase.THINK) {
                val g = 34 * d
                val a = (0.55f * k * 255).toInt()
                val inner = (color and 0xFFFFFF) or (a shl 24)
                val clear = color and 0xFFFFFF
                glow.shader = LinearGradient(0f, 0f, 0f, g, inner, clear, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, g, glow)
                glow.shader = LinearGradient(0f, h, 0f, h - g, inner, clear, Shader.TileMode.CLAMP); c.drawRect(0f, h - g, w, h, glow)
                glow.shader = LinearGradient(0f, 0f, g, 0f, inner, clear, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, g, h, glow)
                glow.shader = LinearGradient(w, 0f, w - g, 0f, inner, clear, Shader.TileMode.CLAMP); c.drawRect(w - g, 0f, w, h, glow)
                line.color = color; line.alpha = (k * 255).toInt()
                c.drawPath(path, line)
            } else {
                line.color = color; line.alpha = 60
                c.drawPath(path, line)
                val m = measure ?: return
                val len = m.length
                val l = len * 0.18f
                val start = f * len
                arc.color = color
                seg.reset()
                if (start + l <= len) m.getSegment(start, start + l, seg, true)
                else { m.getSegment(start, len, seg, true); m.getSegment(0f, start + l - len, seg, true) }
                c.drawPath(seg, arc)
            }
        }
    }

    /** Orb: 4 bars on the microphone level (LISTEN), sweeping colours (THINK), check mark / cross (ANSWER / ERROR). */
    private class OrbView(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeWidth = 5 * d }
        private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4 * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private var phase = Phase.LISTEN
        private var color = 0
        private var f = 0f
        private val lv = FloatArray(4)

        fun set(p: Phase, c: Int) { phase = p; color = c; invalidate() }
        fun tick(v: Float) { f = v; invalidate() }

        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f
            val cx = width / 2f; val cy = height / 2f
            if (phase == Phase.THINK) {
                fill.shader = SweepGradient(cx, cy, intArrayOf(color, 0xFFA46BFF.toInt(), color), null)
                c.save(); c.rotate(f * 360, cx, cy); c.drawCircle(cx, cy, r, fill); c.restore()
                return
            }
            fill.shader = null; fill.color = color
            c.drawCircle(cx, cy, r, fill)
            when (phase) {
                Phase.LISTEN -> {
                    val level = Voice.level
                    val shape = floatArrayOf(0.5f, 1f, 0.75f, 0.4f)
                    for (i in 0 until 4) {
                        val target = 0.25f + 0.75f * min(1f, level * 3f) * shape[(i + (f * 8).toInt()) % 4]
                        lv[i] = lv[i] + (target - lv[i]) * 0.35f
                        val x = cx + (i - 1.5f) * 9 * d
                        val hh = max(3 * d, lv[i] * r * 0.55f)
                        c.drawLine(x, cy - hh, x, cy + hh, bar)
                    }
                }
                Phase.ANSWER -> {
                    val p = Path(); p.moveTo(cx - r * 0.35f, cy); p.lineTo(cx - r * 0.08f, cy + r * 0.28f); p.lineTo(cx + r * 0.38f, cy - r * 0.25f)
                    c.drawPath(p, mark)
                }
                Phase.ERROR -> {
                    val s = r * 0.3f
                    c.drawLine(cx - s, cy - s, cx + s, cy + s, mark); c.drawLine(cx + s, cy - s, cx - s, cy + s, mark)
                }
                else -> {}
            }
        }
    }
}
