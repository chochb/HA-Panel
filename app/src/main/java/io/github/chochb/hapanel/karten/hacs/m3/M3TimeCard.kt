package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * m3-time-card (src/m3-time-card.ts): time picker for an input_datetime helper.
 * Styles stepper (fields 62x62 r20, step buttons 30 r15/8, digits 30), wheel (box 132 r20, item 40, band r14)
 * and compact (row with −/value/+ 44 high). Optional presets (34, r17/11) and apply row (46, r23).
 * The draft is only written on apply (apply_mode button) or 800 ms after the last change (instant).
 */
object M3TimeCard : CardType {
    override val types = setOf("custom:m3-time-card")
    override val specs = mapOf("custom:m3-time-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "apply_mode", "apply_visibility", "card_background", "card_version", "corners", "detail_mode", "entity", "glass_background", "icon", "keep_seconds", "minute_step", "name", "presets", "radius", "secondary_text_color", "show_date", "show_revert", "style", "subtitle", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private fun pad2(n: Int) = if (n < 10) "0$n" else n.toString()
    private fun fmt(h: Int, m: Int, twelve: Boolean): String =
        if (twelve) "${(h + 11) % 12 + 1}:${pad2(m)} ${if (h < 12) "AM" else "PM"}" else "${pad2(h)}:${pad2(m)}"

    private class Draft(var h: Int, var m: Int) { fun key() = h * 60 + m }

    private fun step(d: Draft, field: Char, delta: Int): Draft =
        if (field == 'h') Draft(((d.h + delta) % 24 + 24) % 24, d.m)
        else { val t = (((d.h * 60 + d.m + delta) % 1440) + 1440) % 1440; Draft(t / 60, t % 60) }

    /** Pointer-down repeat like _startRepeat: 300 ms, after 1 s 120 ms. */
    @SuppressLint("ClickableViewAccessibility")
    private fun repeat(v: View, act: () -> Unit) {
        val fast = Runnable { act(); }
        var start = 0L
        val tick = object : Runnable { override fun run() { act(); v.postDelayed(this, if (System.currentTimeMillis() - start > 1000) 120 else 300) } }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.isPressed = true; start = System.currentTimeMillis(); act(); v.postDelayed(tick, 300); v.parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; v.removeCallbacks(tick); v.removeCallbacks(fast) }
            }
            true
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val id = M3.str(card, "entity") ?: return null
        val ctx = p.act
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("accent_color")) ?: M3.HOME
        val twelve = M3.use12h(card, ctx)
        val style = card.optString("style", "stepper")
        val instant = card.optString("apply_mode", "button") == "instant"
        val minuteStep = card.optInt("minute_step", 0).takeIf { it > 0 } ?: if (style == "compact") 15 else 5
        val keepSeconds = M3.bool(card, "keep_seconds", true)
        val showRevert = M3.bool(card, "show_revert", true)
        val applyVis = M3.str(card, "apply_visibility") ?: if (style == "compact") "when_changed" else "always"
        val surf = M3.surface
        val well8 = M3.mix(surf, C.TEXT, 0.08f)
        val tint = M3.tint(accent, 18f); val tintInk = M3.ink(accent, tint)
        val accentFg = M3.ink(accent, surf)
        val active20 = M3.mix(surf, accent, 0.20f)
        val presets = M3.list(card.optJSONArray("presets")).mapNotNull { raw ->
            Regex("^\\s*(\\d{1,2}):(\\d{2})\\s*$").find(raw.toString())?.let { m ->
                val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
                if (h > 23 || mi > 59) null else Triple(raw.toString().trim(), h, mi)
            }
        }

        var draft: Draft? = null
        var seed: Int? = null
        var stale: Int? = null
        var external = false
        fun entity(): Triple<Int, Int, Int>? {
            val a = p.state(id)?.attrs ?: return null
            if (!a.has("hour") || !a.has("minute")) return null
            return Triple(a.optInt("hour"), a.optInt("minute"), a.optInt("second", 0))
        }
        fun available() = p.state(id)?.state.let { it != null && it != "unavailable" && it != "unknown" }
        fun dirty(): Boolean { val e = entity() ?: return false; val d = draft ?: return false; return e.first != d.h || e.second != d.m }

        // --- header
        val header = M3Header(ctx, swatchDp = 42, swatchRadius = 15f).apply {
            name.textSize = 14f; sub.textSize = 11f; sub.alpha = 0.6f
        }
        val dateChip = M3.text(ctx, 11f, 600, tintInk).apply {
            background = M3.rounded(tint, 12f, ctx); setPadding(ctx.dpi(9), ctx.dpi(4), ctx.dpi(9), ctx.dpi(4)); visibility = View.GONE }
        header.right.addView(dateChip)
        val warn = 0xFFF0A24A.toInt()
        val externalRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            background = M3.rounded(M3.mix(surf, warn, 0.15f), 13f, ctx); setPadding(ctx.dpi(10), ctx.dpi(7), ctx.dpi(10), ctx.dpi(7))
            addView(IconView(ctx, 15, false).apply { set("mdi:refresh", warn, false) })
            addView(M3.text(ctx, 11f, 600, warn).apply { text = M3.t(ctx, "time_changed_externally") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(7) })
        }

        lateinit var render: () -> Unit
        fun apply() {
            val e = entity() ?: return; val d = draft ?: return
            if (!dirty()) return
            val sec = if (keepSeconds) e.third else 0
            val time = "${pad2(d.h)}:${pad2(d.m)}:${pad2(sec)}"
            val date = p.state(id)?.state?.split(" ")?.firstOrNull()?.takeIf { p.state(id)?.attrs?.optBoolean("has_date") == true && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it) }
            p.callEntity("input_datetime.set_datetime", id, JSONObject().apply { if (date != null) put("datetime", "$date $time") else put("time", time) })
            seed = d.key(); external = false; stale = e.first * 60 + e.second
            render()
        }
        val instantSend = Runnable { apply() }
        fun setDraft(n: Draft) {
            if (!available()) return
            draft = n; render()
            if (instant) { f.removeCallbacks(instantSend); f.postDelayed(instantSend, 800) }
        }
        fun reload() { val e = entity() ?: return; draft = Draft(e.first, e.second); seed = draft!!.key(); stale = null; external = false; render() }
        externalRow.setOnClickListener { reload() }

        // --- stepper
        var focus: Char? = null
        val fieldW = ctx.dpi(62); val fieldWNarrow = ctx.dpi(52)
        fun stepBtn(up: Boolean, field: Char) = FrameLayout(ctx).apply {
            val o = ctx.dpf(15f); val i = ctx.dpf(8f)
            background = GradientDrawable().apply { setColor(well8); cornerRadii = if (up) floatArrayOf(o, o, o, o, i, i, i, i) else floatArrayOf(i, i, i, i, o, o, o, o) }
            addView(IconView(ctx, 20, false).apply { set(if (up) "mdi:menu-up" else "mdi:menu-down", C.TEXT, false) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            repeat(this) { focus = field; draft?.let { setDraft(step(it, field, (if (up) 1 else -1) * (if (field == 'm') minuteStep else 1))) } }
        }
        fun field() = M3.text(ctx, 30f, 700).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum" }
        val hField = field(); val mField = field()
        val hBg = GradientDrawable().apply { cornerRadius = ctx.dpf(20f) }; val mBg = GradientDrawable().apply { cornerRadius = ctx.dpf(20f) }
        hField.background = hBg; mField.background = mBg
        val columns = mutableListOf<LinearLayout>()
        fun column(fld: TextView, k: Char) = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(stepBtn(true, k), LinearLayout.LayoutParams(fieldW, ctx.dpi(30)))
            addView(fld, LinearLayout.LayoutParams(fieldW, ctx.dpi(62)).apply { topMargin = ctx.dpi(4); bottomMargin = ctx.dpi(4) })
            addView(stepBtn(false, k), LinearLayout.LayoutParams(fieldW, ctx.dpi(30)))
            columns += this
        }
        fun sep(size: Float = 26f) = M3.text(ctx, size, 700).apply { text = ":"; alpha = 0.35f; gravity = Gravity.CENTER }
        val stepper = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            addView(column(hField, 'h'))
            addView(sep(), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
            addView(column(mField, 'm'))
        }

        // --- wheel
        val hValues = if (twelve) listOf(12) + (1..11).toList() else (0..23).toList()
        val mValues = (0..59).toList()
        val hWheel = Wheel(ctx, hValues, accentFg) { v -> draft?.let { d -> setDraft(Draft(if (twelve) (v % 12) + (if (d.h >= 12) 12 else 0) else v, d.m)) } }
        val mWheel = Wheel(ctx, mValues, accentFg) { v -> draft?.let { d -> setDraft(Draft(d.h, v)) } }
        val wheelBox = FrameLayout(ctx).apply {
            background = M3.rounded(M3.mix(surf, C.TEXT, 0.05f), 20f, ctx); clipToOutline = true
            addView(View(ctx).apply { background = M3.rounded(tint, 14f, ctx) }, FrameLayout.LayoutParams(-1, ctx.dpi(40), Gravity.TOP).apply { topMargin = ctx.dpi(46); leftMargin = ctx.dpi(8); rightMargin = ctx.dpi(8) })
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                addView(hWheel, LinearLayout.LayoutParams(ctx.dpi(92), -1))
                addView(sep(), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) })
                addView(mWheel, LinearLayout.LayoutParams(ctx.dpi(92), -1))
            }, FrameLayout.LayoutParams(-1, -1))
        }

        // --- AM/PM
        val halves = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val halfViews = listOf(false, true).map { pm ->
            M3.text(ctx, 12f, 700).apply {
                text = if (pm) "PM" else "AM"; gravity = Gravity.CENTER
                setOnClickListener { draft?.let { d -> val h12 = d.h % 12; setDraft(Draft(h12 + if (pm) 12 else 0, d.m)) } }
                halves.addView(this, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(30)).apply { if (pm) marginStart = ctx.dpi(8) })
            }
        }

        // --- compact
        val nudgeValue = M3.text(ctx, 20f, 700, accentFg).apply {
            gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; background = M3.rounded(active20, 9f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0) }
        fun nudge(plus: Boolean) = FrameLayout(ctx).apply {
            val o = ctx.dpf(22f); val i = ctx.dpf(9f)
            background = GradientDrawable().apply { setColor(well8); cornerRadii = if (plus) floatArrayOf(i, i, o, o, o, o, i, i) else floatArrayOf(o, o, i, i, i, i, o, o) }
            addView(IconView(ctx, 20, false).apply { set(if (plus) "mdi:plus" else "mdi:minus", C.TEXT, false) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            repeat(this) { draft?.let { setDraft(step(it, 'm', (if (plus) 1 else -1) * minuteStep)) } }
        }
        val nudgeGroup = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(nudge(false), LinearLayout.LayoutParams(ctx.dpi(38), ctx.dpi(44)))
            addView(nudgeValue, LinearLayout.LayoutParams(-2, ctx.dpi(44)).apply { marginStart = ctx.dpi(3); marginEnd = ctx.dpi(3) })
            addView(nudge(true), LinearLayout.LayoutParams(ctx.dpi(38), ctx.dpi(44)))
        }
        if (style == "compact") header.right.addView(nudgeGroup, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })

        // --- presets
        val presetRow = FlowRow(ctx, ctx.dpi(6))
        val presetViews = presets.map { (label, h, m) ->
            M3.text(ctx, 13f, 600).apply {
                text = label; gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; minWidth = ctx.dpi(64)
                setOnClickListener { setDraft(Draft(h, m)) }
                presetRow.addView(this, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(34)))
            }
        }

        // --- apply row
        val applyBtn = M3.text(ctx, 12f, 600).apply { gravity = Gravity.CENTER; setOnClickListener { apply() } }
        val applyBg = GradientDrawable().apply { cornerRadius = ctx.dpf(23f) }
        applyBtn.background = applyBg
        val revert = FrameLayout(ctx).apply {
            background = M3.rounded(well8, 23f, ctx)
            addView(IconView(ctx, 20, false).apply { set("mdi:undo-variant", C.TEXT, false) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { reload() }
        }
        val applyRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(applyBtn, LinearLayout.LayoutParams(0, ctx.dpi(46), 1f))
            addView(revert, LinearLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46)).apply { marginStart = ctx.dpi(8) })
        }

        val notice = M3.text(ctx, 13f, 400, lines = 4).apply { alpha = 0.7f; text = M3.t(ctx, "time_needs_time_helper"); visibility = View.GONE }
        f.add(notice)
        f.add(header)
        f.add(externalRow)
        when (style) {
            "wheel" -> f.add(wheelBox, LinearLayout.LayoutParams(-1, ctx.dpi(132)))
            "compact" -> {}
            else -> f.add(stepper)
        }
        if (style != "compact") f.add(halves)
        if (presets.isNotEmpty()) f.add(presetRow)
        f.add(applyRow)

        f.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l == or_ - ol) return@addOnLayoutChangeListener
            val w = if ((r - l) / ctx.resources.displayMetrics.density < 280f) fieldWNarrow else fieldW
            f.post { for (c in columns) for (i in 0 until c.childCount) c.getChildAt(i).layoutParams.width = w; stepper.requestLayout() }
        }

        render = render@{
            val st = p.state(id)
            val avail = available()
            val e = entity()
            val hasTime = st == null || st.attrs.optBoolean("has_time", true)
            notice.visibility = if (hasTime) View.GONE else View.VISIBLE
            for (i in 1 until f.childCount) if (f.getChildAt(i) !== notice && !hasTime) f.getChildAt(i).visibility = View.GONE
            if (!hasTime) return@render
            f.unavailableLook(!avail)
            val d = draft ?: Draft(0, 0)
            val title = M3.str(card, "name") ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id
            val sub = if (!avail) M3.t(ctx, "unavailable") else M3.str(card, "subtitle") ?: M3.t(ctx, "time_current", "zeit" to (e?.let { fmt(it.first, it.second, twelve) } ?: "–"))
            header.bind(M3.str(card, "icon") ?: "mdi:clock-outline", accent, 18f, title, sub)
            header.name.textSize = 14f
            val date = st?.state?.split(" ")?.firstOrNull()?.takeIf { st.attrs.optBoolean("has_date") && Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(it) }
            dateChip.visibility = if (M3.bool(card, "show_date", false) && date != null && style != "compact") View.VISIBLE else View.GONE
            dateChip.text = date ?: ""
            externalRow.visibility = if (external) View.VISIBLE else View.GONE
            // stepper
            val hv = if (twelve) (d.h + 11) % 12 + 1 else d.h
            hField.text = pad2(hv); mField.text = pad2(d.m)
            hBg.setColor(if (focus == 'h') active20 else well8); mBg.setColor(if (focus == 'm') active20 else well8)
            hField.setTextColor(if (focus == 'h') accentFg else C.TEXT); mField.setTextColor(if (focus == 'm') accentFg else C.TEXT)
            // wheel
            hWheel.set(hValues.indexOf(if (twelve) (d.h + 11) % 12 + 1 else d.h).coerceAtLeast(0)); mWheel.set(d.m)
            // halves
            halves.visibility = if (twelve && style != "compact") View.VISIBLE else View.GONE
            for ((i, v) in halfViews.withIndex()) {
                val on = (d.h >= 12) == (i == 1)
                v.background = M3.rounded(if (on) active20 else well8, if (on) 9f else 15f, ctx)
                v.setTextColor(if (on) accentFg else C.TEXT); v.alpha = if (on) 1f else 0.8f
            }
            nudgeValue.text = fmt(d.h, d.m, twelve)
            for ((i, v) in presetViews.withIndex()) {
                val (_, h, m) = presets[i]; val on = draft != null && d.h == h && d.m == m
                v.background = M3.rounded(if (on) accent else well8, if (on) 11f else 17f, ctx)
                v.setTextColor(if (on) 0xFF1C1C1C.toInt() else C.TEXT)
            }
            val dirty = dirty() && avail
            val buttonMode = card.optString("apply_mode", "button") == "button"
            applyRow.visibility = if (buttonMode && (applyVis == "always" || dirty)) View.VISIBLE else View.GONE
            applyBtn.text = M3.t(ctx, if (dirty) "time_apply" else "time_unchanged")
            applyBtn.textSize = if (dirty) 14f else 12f
            applyBtn.typeface = Theme.typeface(if (dirty) 700 else 600)
            applyBtn.setTextColor(if (dirty) 0xFF1C1C1C.toInt() else M3.mix(surf, C.TEXT, 0.4f))
            applyBg.setColor(if (dirty) accent else well8)
            applyBtn.isEnabled = dirty
            revert.visibility = if (showRevert && dirty) View.VISIBLE else View.GONE
        }

        p.bind(id) {
            val e = entity()
            if (e != null) {
                val key = e.first * 60 + e.second
                val d = draft
                when {
                    d == null -> { draft = Draft(e.first, e.second); seed = key }
                    key == stale -> {}
                    else -> {
                        stale = null
                        if (key != seed) {
                            if (d.key() == key) { seed = key; external = false }
                            else if (d.key() != seed) external = true
                            else { draft = Draft(e.first, e.second); seed = key; external = false }
                        }
                    }
                }
            }
            render()
        }
        render()
        return f
    }

    /** Scroll wheel: item 40 dp, pad 46 dp; drag/fling snaps to an entry, value reported once settled. */
    @SuppressLint("ViewConstructor")
    private class Wheel(ctx: Context, val values: List<Int>, val activeInk: Int, val onPick: (Int) -> Unit) : View(ctx) {
        private val item = ctx.dpf(40f)
        private var offset = 0f
        private var index = 0
        private var lastY = 0f; private var downY = 0f
        private var tracker: android.view.VelocityTracker? = null
        private var anim: ValueAnimator? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Theme.typeface(600) }
        private val d = ctx.resources.displayMetrics.density

        fun set(i: Int) {
            if (anim?.isRunning == true || tracker != null) return
            if (i == index && offset == i * item) return
            index = i; offset = i * item; invalidate()
        }

        override fun onDraw(c: Canvas) {
            val cy = ctx().dpf(46f) + item / 2
            val first = ((offset - cy) / item).toInt() - 1
            val last = ((offset + height - cy) / item).toInt() + 1
            for (i in first.coerceAtLeast(0)..last.coerceAtMost(values.size - 1)) {
                val y = cy + i * item - offset
                val on = abs(y - cy) < item / 2
                paint.textSize = (if (on) 22f else 20f) * d
                paint.typeface = Theme.typeface(if (on) 700 else 600)
                paint.color = if (on) activeInk else C.TEXT
                paint.alpha = if (on) 255 else (255 * 0.55f).toInt()
                c.drawText(pad(values[i]), width / 2f, y - (paint.descent() + paint.ascent()) / 2, paint)
            }
        }
        private fun ctx() = context
        private fun pad(n: Int) = if (n < 10) "0$n" else n.toString()

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anim?.cancel(); parent?.requestDisallowInterceptTouchEvent(true)
                    tracker = android.view.VelocityTracker.obtain(); lastY = e.y; downY = e.y
                }
                MotionEvent.ACTION_MOVE -> {
                    offset = (offset + lastY - e.y).coerceIn(-item / 2, (values.size - 1) * item + item / 2); lastY = e.y; invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(e); tracker?.computeCurrentVelocity(1000)
                    val v = tracker?.yVelocity ?: 0f
                    tracker?.recycle(); tracker = null
                    var target = if (abs(e.y - downY) < 8 * d) {
                        // tap above/below the band steps one entry
                        val cy = context.dpf(46f) + item / 2
                        index + ((e.y - cy) / item).roundToInt()
                    } else ((offset - v * 0.25f) / item).roundToInt()
                    target = target.coerceIn(0, values.size - 1)
                    anim = ValueAnimator.ofFloat(offset, target * item).apply {
                        duration = 220
                        addUpdateListener { offset = it.animatedValue as Float; invalidate() }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(a: android.animation.Animator) { if (target != index) { index = target; onPick(this@Wheel.values[target]) } }
                        })
                        start()
                    }
                }
            }
            tracker?.addMovement(e)
            return true
        }
    }

    /** Wrapping row with equal gaps; children grow to fill each line (flex: 1 1 auto). */
    @SuppressLint("ViewConstructor")
    private class FlowRow(ctx: Context, val gap: Int) : android.view.ViewGroup(ctx) {
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            var x = 0; var y = 0; var lineH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(c.layoutParams.height, MeasureSpec.EXACTLY))
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += lineH + gap; lineH = 0 }
                x += c.measuredWidth + gap; lineH = maxOf(lineH, c.measuredHeight)
            }
            setMeasuredDimension(w, y + lineH)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            var i = 0; var y = 0
            while (i < childCount) {
                var j = i; var used = 0
                while (j < childCount) { val cw = getChildAt(j).measuredWidth; if (j > i && used + gap + cw > w) break; used += (if (j > i) gap else 0) + cw; j++ }
                val extra = (w - used) / (j - i).coerceAtLeast(1)
                var x = 0; var lineH = 0
                for (k in i until j) {
                    val c = getChildAt(k); val cw = c.measuredWidth + extra
                    c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(c.measuredHeight, MeasureSpec.EXACTLY))
                    c.layout(x, y, x + cw, y + c.measuredHeight); x += cw + gap; lineH = maxOf(lineH, c.measuredHeight)
                }
                y += lineH + gap; i = j
            }
        }
    }
}
