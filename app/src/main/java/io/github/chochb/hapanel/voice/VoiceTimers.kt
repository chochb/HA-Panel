package io.github.chochb.hapanel

import android.app.Activity
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject

// ab 3.4b1: voice timers on the display ("set a timer for 10 minutes"). The integration (3.2.0b1+) registers the
// display as a timer device in HA and forwards every change as "voice_timer" {event: started|updated|cancelled|finished,
// timer: {id, name, total, left, active}}. Shown as pills top right below the header, over everything (also a screen saver that starts later, there in a free spot);
// at the end the screen wakes, a chime plays three times and a caption stays until tapped (or 60 s).
object VoiceTimers {
    private class T(val id: String, var name: String, var total: Int, var left: Int, var active: Boolean, var at: Long)

    private val timers = LinkedHashMap<String, T>()
    private var root: FrameLayout? = null
    private var list: LinearLayout? = null
    private var done: TextView? = null
    private var ticking = false
    private var doneHide: Runnable? = null

    fun onEvent(a: Activity, ev: JSONObject) {
        val t = ev.optJSONObject("timer") ?: return
        val id = t.optString("id").ifEmpty { return }
        val name = t.optString("name")
        when (ev.optString("event")) {
            "cancelled" -> timers.remove(id)
            "finished" -> { timers.remove(id); finished(a, name) }
            else -> {
                val x = timers.getOrPut(id) { T(id, name, 0, 0, true, 0) }
                x.name = name; x.total = t.optInt("total"); x.left = t.optInt("left"); x.active = t.optBoolean("active", true)
                x.at = SystemClock.elapsedRealtime()
            }
        }
        AppLog.add("Timer ${ev.optString("event")}: ${name.ifEmpty { id.take(6) }} (${t.optInt("left")} s)")
        render(a)
    }

    private fun left(t: T): Int =
        if (!t.active) t.left else (t.left - ((SystemClock.elapsedRealtime() - t.at) / 1000).toInt()).coerceAtLeast(0)

    private fun fmt(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    private fun label(name: String) = name.ifEmpty { I18n.s(R.string.timer_default) }

    private fun ensure(a: Activity): FrameLayout {
        root?.let { if (it.context === a) return it }
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val d = a.resources.displayMetrics.density
        val r = FrameLayout(a).apply { isClickable = false; isFocusable = false; translationZ = 64 * d }
        val l = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        r.addView(l, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = (68 * d).toInt(); rightMargin = (16 * d).toInt() })
        val t = TextView(a).apply {
            setTextColor(Color.WHITE); textSize = 30f; gravity = Gravity.CENTER; visibility = View.GONE
            setPadding((44 * d).toInt(), (32 * d).toInt(), (44 * d).toInt(), (32 * d).toInt())
            background = GradientDrawable().apply { cornerRadius = 28 * d; setColor(0xFA141416.toInt()); setStroke((3 * d).toInt(), 0xFFFF9F1A.toInt()) }
            setOnClickListener { dismissDone() }
        }
        r.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        (a.window.decorView as ViewGroup).addView(r, FrameLayout.LayoutParams(-1, -1))
        root = r; list = l; done = t
        Probe.mark(l, "timer.list"); Probe.mark(t, "timer.done")
        return r
    }

    private fun render(a: Activity) {
        val r = ensure(a)
        (r.parent as? ViewGroup)?.let { p -> if (p.indexOfChild(r) != p.childCount - 1) r.bringToFront() }
        val l = list ?: return
        val d = a.resources.displayMetrics.density
        l.removeAllViews()
        // up to 3 pills, soonest first
        timers.values.sortedBy { left(it) }.take(3).forEach { t ->
            val pill = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((20 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), (12 * d).toInt())
                background = GradientDrawable().apply { cornerRadius = 22 * d; setColor(0xFA141416.toInt()) }
                tag = t.id
            }
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(a).apply { text = label(t.name); setTextColor(0xCCFFFFFF.toInt()); textSize = 20f; maxLines = 1; maxWidth = (240 * d).toInt(); ellipsize = android.text.TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = (12 * d).toInt() })
            row.addView(TextView(a).apply {
                setTextColor(if (t.active) Color.WHITE else 0x99FFFFFF.toInt()); textSize = 30f; typeface = Typeface.DEFAULT_BOLD; fontFeatureSettings = "tnum"
            })
            pill.addView(row)
            pill.addView(ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; alpha = if (t.active) 1f else 0.5f
            }, LinearLayout.LayoutParams(-1, (5 * d).toInt()).apply { topMargin = (6 * d).toInt() })
            l.addView(pill, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = (6 * d).toInt() })
        }
        if (timers.size > 3) l.addView(TextView(a).apply { text = "+${timers.size - 3}"; setTextColor(0xCCFFFFFF.toInt()); textSize = 13f })
        update(); place()
        if (timers.isNotEmpty() && !ticking) { ticking = true; r.postDelayed(::tick, 1000) }
    }

    private fun update() {
        val l = list ?: return
        for (i in 0 until l.childCount) {
            val pill = l.getChildAt(i) as? LinearLayout ?: continue
            val t = timers[pill.tag as? String ?: continue] ?: continue
            val s = left(t)
            ((pill.getChildAt(0) as? LinearLayout)?.getChildAt(1) as? TextView)?.text = fmt(s)
            (pill.getChildAt(1) as? ProgressBar)?.progress = if (t.total > 0) (s * 1000 / t.total) else 0
        }
    }

    /** ab 3.4b3: on the dashboard top right below the header; on a screen saver the first free spot (right edge from the top
     *  down, then left, then centre) so clock, weather and badges stay readable. A spot is kept while it stays free. */
    fun place() {
        val r = root ?: return
        val l = list ?: return
        if (l.childCount == 0) { spot = null; return }
        val d = r.resources.displayMetrics.density
        val side = (16 * d).toInt(); val top = (68 * d).toInt(); val home = (Gravity.TOP or Gravity.END) to top
        val busy = Saver.occupied()
        if (busy == null || r.width == 0) { spot = null; move(l, home, side); return }
        val all = done?.takeIf { it.visibility == View.VISIBLE && it.width > 0 }?.let { t -> busy + Rect(t.left, t.top, t.right, t.bottom) } ?: busy
        l.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val w = l.measuredWidth; val h = l.measuredHeight
        fun overlap(s: Pair<Int, Int>): Long {
            val x = when (s.first) { RIGHT -> r.width - side - w; LEFT -> side; else -> (r.width - w) / 2 }
            val me = Rect(x, s.second, x + w, s.second + h)
            return all.sumOf { q -> Rect(me).let { if (it.intersect(q)) it.width().toLong() * it.height() else 0L } }
        }
        spot?.let { if (it.second + h <= r.height && overlap(it) == 0L) { move(l, it, side); return } }
        var best = home; var least = Long.MAX_VALUE
        search@ for (g in listOf(RIGHT, LEFT, CENTER)) {
            var y = side
            while (y + h <= r.height - side) {
                val o = overlap(g to y)
                if (o < least) { least = o; best = g to y }
                if (o == 0L) break@search
                y += (8 * d).toInt().coerceAtLeast(1)
            }
        }
        spot = best
        move(l, best, side)
    }

    private const val RIGHT = Gravity.TOP or Gravity.END
    private const val LEFT = Gravity.TOP or Gravity.START
    private const val CENTER = Gravity.TOP or Gravity.CENTER_HORIZONTAL
    private var spot: Pair<Int, Int>? = null

    private fun move(l: LinearLayout, s: Pair<Int, Int>, side: Int) {
        val p = l.layoutParams as FrameLayout.LayoutParams
        if (p.gravity == s.first && p.topMargin == s.second) return
        p.gravity = s.first; p.topMargin = s.second; p.leftMargin = side; p.rightMargin = side
        if (s.first == CENTER) { p.leftMargin = 0; p.rightMargin = 0 }
        l.gravity = s.first and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
        l.layoutParams = p
    }

    private fun tick() {
        val r = root ?: run { ticking = false; return }
        if (timers.isEmpty()) { ticking = false; return }
        update(); place()
        r.postDelayed(::tick, 1000)
    }

    private fun finished(a: Activity, name: String) {
        ensure(a)
        Screen.setOn(true, "timer")
        val t = done ?: return
        t.text = I18n.s(R.string.timer_done, label(name)) + "\n" + I18n.s(R.string.timer_tap_close)
        t.visibility = View.VISIBLE
        t.isClickable = true
        root?.isClickable = false
        // chime three times, about 3 s apart; tapping stops the rest
        repeat(3) { i -> t.postDelayed({ if (t.visibility == View.VISIBLE) Tones.play("chime", 100) }, i * 3000L) }
        doneHide?.let { t.removeCallbacks(it) }
        doneHide = Runnable { dismissDone() }.also { t.postDelayed(it, 60_000) }
    }

    private fun dismissDone() {
        val t = done ?: return
        doneHide?.let { t.removeCallbacks(it) }; doneHide = null
        t.visibility = View.GONE
    }

    /** Test without HA (adb --es voice_timer "90:Nudeln" starts, "done:Nudeln" finishes, "clear" removes all). */
    fun test(a: Activity, arg: String) {
        val p = arg.split(":", limit = 2)
        val name = p.getOrNull(1).orEmpty()
        when {
            p[0] == "clear" -> { timers.clear(); dismissDone(); render(a) }
            p[0] == "done" -> onEvent(a, JSONObject().put("event", "finished").put("timer", JSONObject().put("id", "test-$name").put("name", name)))
            else -> p[0].toIntOrNull()?.let { s ->
                onEvent(a, JSONObject().put("event", "started").put("timer",
                    JSONObject().put("id", "test-$name").put("name", name).put("total", s).put("left", s).put("active", true)))
            }
        }
    }
}
