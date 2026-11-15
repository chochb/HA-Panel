package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** Licht: Tippen = toggle, waagerecht ziehen = Helligkeit (gesendet beim Loslassen). Selbst gezeichnet. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class LightTile(ctx: Context, private val def: LightDef, private val client: ClientRef) : View(ctx) {
    private var on = false
    private var available = false
    private var dimmable = true
    private var fraction = 1f
    private var title = def.title(null)
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val rect = RectF()
    private val clip = Path()
    private val radius = ctx.dpf(14f)
    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT; alpha = 110 }
    private val pName = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(20f) }
    private val pVal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = C.DIM; textSize = ctx.dpf(17f); textAlign = Paint.Align.RIGHT
    }

    fun update(st: EntityState?) {
        if (dragging) return
        available = st != null && st.state != "unavailable"
        on = st?.state == "on"
        title = def.title(st)
        if (st != null) {
            val modes = st.attrs.optJSONArray("supported_color_modes")
            if (modes != null) dimmable = (0 until modes.length()).any { modes.optString(it) != "onoff" }
            if (on && st.attrs.has("brightness") && !st.attrs.isNull("brightness")) {
                fraction = (st.attrs.optDouble("brightness", 255.0) / 255.0).toFloat().coerceIn(0.01f, 1f)
            }
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dpi(76))
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        pBg.color = if (on) C.TILE_ON else C.TILE
        c.drawRoundRect(rect, radius, radius, pBg)
        if (on && dimmable) {
            clip.reset(); clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            c.drawRect(0f, 0f, w * fraction, h, pFill)
            c.restore()
        }
        val pad = context.dpf(18f)
        val base = h / 2f + pName.textSize * 0.35f
        pName.color = if (available) C.TEXT else C.DIM
        c.drawText(title, pad, base, pName)
        val v = when {
            !available -> "nicht verfügbar"
            on && dimmable -> "${(fraction * 100).roundToInt()} %"
            on -> "an"
            else -> "aus"
        }
        c.drawText(v, w - pad, base, pVal)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(e.x - downX)
                if (!dragging && dimmable && dx > slop && dx > abs(e.y - downY)) {
                    dragging = true
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    on = true
                    fraction = (e.x / width).coerceIn(0.01f, 1f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    val pct = (fraction * 100).roundToInt().coerceIn(1, 100)
                    client()?.call("light", "turn_on", def.entity, JSONObject().put("brightness_pct", pct))
                } else if (abs(e.x - downX) < slop && abs(e.y - downY) < slop) {
                    on = !on
                    invalidate()
                    client()?.call("light", "toggle", def.entity)
                }
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }
}

/** Rollladen: Tippen auf Namen = Skript (wie im Dashboard), Tasten auf/stopp/zu. */
@SuppressLint("ViewConstructor")
class CoverTile(ctx: Context, private val def: CoverDef, private val client: ClientRef) : LinearLayout(ctx) {
    private val label = TextView(ctx)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundBg(C.TILE, ctx.dpf(14f))
        minimumHeight = ctx.dpi(76)
        setPadding(ctx.dpi(18), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
        label.setTextColor(C.TEXT)
        label.textSize = 18f
        label.gravity = Gravity.CENTER_VERTICAL
        label.text = def.title(null)
        addView(label, LayoutParams(0, MATCH, 1f))
        def.tapScript?.let { script ->
            label.setOnClickListener {
                val parts = script.split(".", limit = 2)
                client()?.call(parts[0], parts[1], null, track = def.entity)
            }
        }
        add("▲") { client()?.call("cover", "open_cover", def.entity) }
        add("■") { client()?.call("cover", "stop_cover", def.entity) }
        add("▼") { client()?.call("cover", "close_cover", def.entity) }
    }

    private fun add(t: String, f: () -> Unit) {
        addView(makeButton(context, t, f), LayoutParams(WRAP, WRAP).apply { marginStart = context.dpi(8) })
    }

    fun update(st: EntityState?) {
        if (st == null || st.state == "unavailable") {
            label.text = "${def.title(st)}\nnicht verfügbar"; return
        }
        val pos = if (st.attrs.has("current_position")) " · ${st.attrs.optInt("current_position")} %" else ""
        val s = when (st.state) {
            "open" -> "offen"; "closed" -> "zu"; "opening" -> "öffnet"; "closing" -> "schließt"; else -> st.state
        }
        label.text = "${def.title(st)}\n$s$pos"
    }
}

/** Thermostat: Ist-Temperatur, Soll -/+ (entprellt 700 ms), Modi. */
@SuppressLint("ViewConstructor")
class ClimateTile(ctx: Context, private val def: ClimateDef, private val client: ClientRef) : LinearLayout(ctx) {
    private val current = TextView(ctx)
    private val nameView = TextView(ctx)
    private val targetView = TextView(ctx)
    private val modes = LinearLayout(ctx)
    private var target: Double? = null
    private var pendingLocal = false
    private var last: EntityState? = null
    private val sender = Runnable {
        pendingLocal = false
        target?.let { client()?.call("climate", "set_temperature", def.entity, JSONObject().put("temperature", it)) }
    }

    init {
        orientation = VERTICAL
        background = roundBg(C.TILE, ctx.dpf(14f))
        setPadding(ctx.dpi(18), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12))
        val wide = ctx.resources.configuration.screenWidthDp >= 600

        val top = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        nameView.text = def.title(null); nameView.textSize = 20f; nameView.setTextColor(C.TEXT)
        top.addView(nameView, LayoutParams(0, WRAP, 1f))
        current.textSize = 28f
        current.setTextColor(C.TEXT)
        top.addView(current)
        addView(top)

        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(makeButton(ctx, "−") { step(-1) })
        targetView.textSize = 20f
        targetView.setTextColor(C.TEXT)
        targetView.gravity = Gravity.CENTER
        row.addView(targetView, LayoutParams(ctx.dpi(120), WRAP))
        row.addView(makeButton(ctx, "+") { step(1) })
        modes.orientation = HORIZONTAL
        if (wide) {
            row.addView(View(ctx), LayoutParams(0, 1, 1f))
            row.addView(modes)
        }
        addView(row, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10) })
        if (!wide) addView(modes, LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(10) })
    }

    private fun step(dir: Int) {
        val st = last ?: return
        val t = target ?: return
        val inc = st.attrs.optDouble("target_temp_step", 0.5)
        val min = st.attrs.optDouble("min_temp", 5.0)
        val max = st.attrs.optDouble("max_temp", 30.0)
        target = (t + dir * inc).coerceIn(min, max)
        pendingLocal = true
        renderTarget()
        removeCallbacks(sender)
        postDelayed(sender, 700)
    }

    private fun renderTarget() {
        targetView.text = target?.let { "${fmt1(it)} °C" } ?: "–"
    }

    fun update(st: EntityState?) {
        last = st
        nameView.text = def.title(st)
        modes.removeAllViews()
        if (st == null || st.state == "unavailable") {
            current.text = "–"; targetView.text = "n. v."; return
        }
        val cur = st.attrs.optDouble("current_temperature", Double.NaN)
        current.text = if (cur.isNaN()) "–" else "${fmt1(cur)} °C"
        current.setTextColor(if (st.attrs.optString("hvac_action") == "heating") C.HEAT else C.TEXT)
        if (!pendingLocal) {
            val t = st.attrs.optDouble("temperature", Double.NaN)
            target = if (t.isNaN()) null else t
        }
        renderTarget()
        val avail = st.attrs.optJSONArray("hvac_modes")
        for (m in listOf("off", "heat", "auto")) {
            if (avail != null && (0 until avail.length()).none { avail.optString(it) == m }) continue
            val b = makeButton(context, MODE_LABEL[m] ?: m) {
                client()?.call("climate", "set_hvac_mode", def.entity, JSONObject().put("hvac_mode", m))
            }
            if (st.state == m) b.background = pressBg(context, C.BTN_ACTIVE, C.BTN_ACTIVE)
            modes.addView(b, LayoutParams(WRAP, WRAP).apply { marginStart = context.dpi(6) })
        }
    }

    companion object {
        val MODE_LABEL = mapOf("off" to "Aus", "heat" to "Heizen", "auto" to "Auto")
    }
}
