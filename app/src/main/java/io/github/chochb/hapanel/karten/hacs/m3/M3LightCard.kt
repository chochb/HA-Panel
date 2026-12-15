package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Farbumrechnungen (color-picker.ts). */
object M3Color {
    fun kelvin(k: Double): Int {
        val t = k / 100.0
        val r = if (t <= 66) 255.0 else 329.698727446 * (t - 60).pow(-0.1332047592)
        val g = if (t <= 66) 99.4708025861 * ln(t) - 161.1195681661 else 288.1221695283 * (t - 60).pow(-0.0755148492)
        val b = if (t >= 66) 255.0 else if (t <= 19) 0.0 else 138.5177312231 * ln(t - 10) - 305.0447927307
        return Color.rgb(r.coerceIn(0.0, 255.0).toInt(), g.coerceIn(0.0, 255.0).toInt(), b.coerceIn(0.0, 255.0).toInt())
    }

    fun hs(h: Double, s: Double): Int = Color.HSVToColor(floatArrayOf(h.toFloat(), (s / 100).toFloat().coerceIn(0f, 1f), 1f))

    /** lightColorHex: rgb_color, sonst hs_color, sonst Farbtemperatur. */
    fun of(st: EntityState?): Int? {
        val a = st?.attrs ?: return null
        a.optJSONArray("rgb_color")?.takeIf { it.length() == 3 }?.let { return Color.rgb(it.optInt(0), it.optInt(1), it.optInt(2)) }
        a.optJSONArray("hs_color")?.takeIf { it.length() == 2 }?.let { return hs(it.optDouble(0), it.optDouble(1)) }
        val k = a.optDouble("color_temp_kelvin", Double.NaN)
        if (!k.isNaN() && k > 0) return kelvin(k)
        return null
    }
}

/**
 * custom:m3-light-card: Kopf (Symbol, Name, %), Einschaltknopf, Wellen-Regler Helligkeit, Farbtemperatur (3 Voreinstellungen
 * oder Verlaufsregler), Farbrad (160) mit Palette, Szenen-Chips (34), Mitglieder einer Gruppe (Zeilen 44).
 */
object M3LightCard : CardType {
    override val types = setOf("custom:m3-light-card")
    override val specs = mapOf("custom:m3-light-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "card_background", "card_version", "color_palette", "color_temp_presets", "color_temp_style", "compact", "corners", "detail_mode", "detail_options", "entity", "glass_background", "handle_color", "hide_handle_when_off", "hold_action", "icon", "icon_tap_action", "name", "radius", "scenes", "secondary_text_color", "shape_by_state", "show_color_temp", "show_color_wheel", "show_members", "tap_action", "text_color", "track_color", "transition", "update_on_release", "use_light_color", "wave_style"]}""")

    override fun create(card: JSONObject, p: Panel): View? {
        val id = M3.str(card, "entity") ?: return null
        val ctx = p.act
        val f = M3Frame(p, card)
        val compact = M3.bool(card, "compact", false)
        val tr = card.optDouble("transition", Double.NaN)
        val onRelease = M3.bool(card, "update_on_release", false)
        fun data(): JSONObject = JSONObject().apply { if (!tr.isNaN()) put("transition", tr) }
        fun toggle() { if (!M3.unavailable(p.state(id))) p.callEntity("light.toggle", id, data()) }

        val h = M3Header(ctx)
        val power = M3Power(ctx) { toggle() }
        if (!compact) h.right.addView(power)
        f.add(h)
        attachActions(h, p, card, id, "more-info", defHold = "none", onTap = null)
        val iconTap = card.optJSONObject("icon_tap_action")
        if (iconTap != null) attachActions(h.swatch, p, card, id, "none", prefix = "icon_", defHold = "none")
        else if (compact) h.swatch.setOnClickListener { toggle() }

        var dragPct: Int? = null
        val wave = M3Wave(ctx) { fr ->
            val pct = (fr * 100).roundToInt().coerceAtLeast(1); dragPct = pct
            p.callEntity("light.turn_on", id, data().put("brightness_pct", pct))
        }.apply {
            wavy = card.optString("wave_style", "wavy") != "flat"
            animate = card.optString("animation", "auto") != "off"
            if (onRelease) throttleMs = Long.MAX_VALUE
            M3.color(card.opt("track_color"))?.let { track = it }
            handle = M3.color(card.opt("handle_color"))
        }
        wave.onMove = { fr -> dragPct = (fr * 100).roundToInt(); h.sub.text = "${dragPct} %" }
        f.add(wave)

        // Farbtemperatur
        val tempStyle = card.optString("color_temp_style", "presets")
        val presetsCfg = card.optJSONObject("color_temp_presets")
        val presets = listOf(presetsCfg?.optInt("warm", 2700) ?: 2700, presetsCfg?.optInt("neutral", 4000) ?: 4000, presetsCfg?.optInt("cold", 6500) ?: 6500)
        fun preview(k: Int) = when { k <= 3000 -> 0xFFFFB877.toInt(); k <= 4500 -> 0xFFFFF1DE.toInt(); else -> 0xFFCFE3FF.toInt() }
        val tempRow = M3Segments(ctx, 36)
        val presetBtns = presets.map { k ->
            val b = FrameLayout(ctx).apply { background = M3.rounded(M3.wash, 12f, ctx)
                addView(M3Dot(ctx).apply { color = preview(k) }, FrameLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18), Gravity.CENTER))
                setOnClickListener { p.callEntity("light.turn_on", id, data().put("color_temp_kelvin", k)) } }
            tempRow.add(b); b
        }
        val tempSlider = TempSlider(ctx) { k -> p.callEntity("light.turn_on", id, data().put("color_temp_kelvin", k)) }
        val tempBox = FrameLayout(ctx).apply {
            if (tempStyle == "slider") addView(tempSlider, FrameLayout.LayoutParams(-1, ctx.dpi(40))) else addView(tempRow, FrameLayout.LayoutParams(-1, ctx.dpi(36)))
        }
        f.add(tempBox)

        // Farbrad + Palette
        val wheel = Wheel(ctx) { hh, ss -> p.callEntity("light.turn_on", id, data().put("hs_color", JSONArray().put(hh).put(ss))) }
        val palette = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        M3.list(card.optJSONArray("color_palette")).mapNotNull { M3.color(it) }.forEach { c ->
            palette.addView(M3Dot(ctx).apply { color = c; ring = 0x66FFFFFF
                setOnClickListener { val hsv = FloatArray(3); Color.colorToHSV(c, hsv)
                    p.callEntity("light.turn_on", id, data().put("hs_color", JSONArray().put(hsv[0].toDouble()).put(hsv[1] * 100.0))) } },
                LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { if (palette.childCount > 0) marginStart = ctx.dpi(8) })
        }
        val wheelBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(wheel, LinearLayout.LayoutParams(ctx.dpi(160), ctx.dpi(160)))
            if (palette.childCount > 0) addView(palette, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(12) }) }
        f.add(wheelBox)

        // Szenen
        val scenes = M3.objs(card.optJSONArray("scenes"))
        val sceneRow = M3Wrap(ctx, 8)
        for (sc in scenes) {
            val se = M3.str(sc, "entity")
            val chip = M3Button(ctx, 17f) {
                val svc = M3.str(sc, "service")
                if (svc != null) p.call(svc, null, sc.optJSONObject("service_data") ?: JSONObject())
                else if (se != null) p.callEntity("scene.turn_on", se)
            }
            chip.setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
            val st = se?.let { p.state(it) }
            chip.bind(M3.wash, C.TEXT, M3.str(sc, "icon") ?: st?.attrs?.optString("icon")?.ifEmpty { null } ?: "mdi:palette-swatch-outline",
                M3.str(sc, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: M3.t(ctx, "light_scene_unnamed"), 16f)
            chip.label.textSize = 13f
            sceneRow.addView(chip, android.view.ViewGroup.LayoutParams(-2, ctx.dpi(34)))
        }
        if (scenes.isNotEmpty()) f.add(sceneRow)

        // Mitglieder
        val members = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        f.add(members)
        var memberIds = emptyList<String>()
        val memberRows = HashMap<String, Pair<M3Row, M3Button>>()

        p.bind(id) {
            val st = p.state(id)
            val un = M3.unavailable(st)
            val on = st?.state == "on" || wave.isDragging
            val modes = M3.list(st?.attrs?.optJSONArray("supported_color_modes")).map { it.toString() }
            val hasBri = modes.any { it != "onoff" } || (modes.isEmpty() && st?.attrs?.has("brightness") == true)
            val ct = "color_temp" in modes
            val col = modes.any { it in setOf("hs", "rgb", "rgbw", "rgbww", "xy") }
            val accentCfg = M3.color(card.opt("accent_color")) ?: 0xFFFFC773.toInt()
            val own = if (M3.bool(card, "use_light_color", true)) M3Color.of(st) else null
            val accent = own ?: accentCfg
            val active = if (un || !on) M3.OFF else accent
            val bri = st?.attrs?.optDouble("brightness", Double.NaN) ?: Double.NaN
            val pct = if (bri.isNaN()) 0 else (bri / 255 * 100).roundToInt()
            if (!wave.isDragging) dragPct = null
            val sub = when { un -> M3.t(ctx, "unavailable"); !on -> M3.t(ctx, "off"); else -> "${dragPct ?: pct} %" }
            val shape = if (M3.bool(card, "shape_by_state", false)) !un && on else null
            h.bind(M3.icon(card, id, st, "mdi:lightbulb"), active, if (un || !on) 14f else 20f, M3.name(card, id, st), sub, shape, M3.bool(card, "name_wrap", false))
            M3.color(card.opt("text_color"))?.let { h.name.setTextColor(it) }
            M3.color(card.opt("secondary_text_color"))?.let { h.sub.setTextColor(it) }
            power.bind(on, active); power.isEnabled = !un
            wave.visibility = if (hasBri) View.VISIBLE else View.GONE
            wave.accent = active; wave.enabledSlider = !un
            wave.bare = M3.bool(card, "hide_handle_when_off", false) && (!on || un) && !wave.isDragging
            wave.set(if (on) pct / 100f else 0f, on && !un)
            tempBox.visibility = if (ct && M3.bool(card, "show_color_temp", true)) View.VISIBLE else View.GONE
            val k = st?.attrs?.optDouble("color_temp_kelvin", Double.NaN) ?: Double.NaN
            presets.forEachIndexed { i, pk -> (presetBtns[i].background as android.graphics.drawable.GradientDrawable)
                .setColor(if (!k.isNaN() && kotlin.math.abs(k - pk) < 100) M3.tint(active, 20f) else M3.wash) }
            tempSlider.bind(st?.attrs?.optInt("min_color_temp_kelvin", 2000) ?: 2000, st?.attrs?.optInt("max_color_temp_kelvin", 6500) ?: 6500, k)
            wheelBox.visibility = if (col && M3.bool(card, "show_color_wheel", false)) View.VISIBLE else View.GONE
            val hsArr = st?.attrs?.optJSONArray("hs_color")
            if (hsArr != null && hsArr.length() == 2) wheel.set(hsArr.optDouble(0), hsArr.optDouble(1))
            f.unavailableLook(un)
            // Mitglieder
            val ids = if (M3.bool(card, "show_members", false)) M3.list(st?.attrs?.optJSONArray("entity_id")).map { it.toString() } else emptyList()
            if (ids != memberIds) {
                memberIds = ids; members.removeAllViews(); memberRows.clear()
                for (m in ids) {
                    val row = M3Row(ctx, 44)
                    val nm = M3.text(ctx, 13f, 400); row.middle.addView(nm)
                    val tg = M3Button(ctx, 10f) { p.callEntity("light.toggle", m) }
                    row.right.addView(tg, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)))
                    members.addView(row, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { if (members.childCount > 0) topMargin = ctx.dpi(6) })
                    memberRows[m] = row to tg
                    row.setOnClickListener { M3DetailSheet.open(p, card, m) }
                    p.bind(m) {
                        val ms = p.state(m); val mon = ms?.state == "on"
                        row.bindBg(); row.bindIcon(ms?.attrs?.optString("icon")?.ifEmpty { null } ?: "mdi:lightbulb", if (mon) accent else M3.OFF, 14f)
                        nm.text = ms?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: m
                        tg.bind(if (mon) M3.tint(accent, 20f) else M3.tint(C.TEXT, 8f), if (mon) accent else C.TEXT, "mdi:power", null, 16f)
                        tg.isEnabled = ms?.state != "unavailable"
                    }
                }
            }
            members.visibility = if (memberIds.isEmpty()) View.GONE else View.VISIBLE
        }
        return f
    }

    /** Verlaufsregler Farbtemperatur: 24 hoch, Radius 12, Griff 18 weiß mit Rand, Wert oben rechts (11/700, 50 %). */
    private class TempSlider(ctx: Context, val onSet: (Int) -> Unit) : View(ctx) {
        private var lo = 2000; private var hi = 6500; private var k = 4250.0
        private var drag = false
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(11f); typeface = Theme.typeface(700); textAlign = Paint.Align.RIGHT }
        fun bind(lo: Int, hi: Int, k: Double) { this.lo = lo; this.hi = hi; if (!drag) this.k = if (k.isNaN()) ((lo + hi) / 2).toDouble() else k; invalidate() }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val top = 16 * d; val h = 24 * d
            pnt.color = Color.BLACK; pnt.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, intArrayOf(0xFFFF9C4A.toInt(), 0xFFFFF1DE.toInt(), 0xFFA8C9FF.toInt()), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(0f, top, width.toFloat(), top + h, 12 * d, 12 * d, pnt); pnt.shader = null
            txt.color = HaUi.alpha(C.TEXT, 0.5f); c.drawText("${k.roundToInt()} K", width.toFloat(), 11 * d, txt)
            val x = ((k - lo) / (hi - lo).coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) * width
            pnt.color = Color.WHITE; c.drawCircle(x, top + h / 2, 9 * d, pnt)
            pnt.style = Paint.Style.STROKE; pnt.strokeWidth = 2 * d; pnt.color = 0x33000000; c.drawCircle(x, top + h / 2, 9 * d, pnt); pnt.style = Paint.Style.FILL
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { drag = true; parent?.requestDisallowInterceptTouchEvent(true); at(e.x) }
                MotionEvent.ACTION_MOVE -> at(e.x)
                MotionEvent.ACTION_UP -> { at(e.x); drag = false; onSet(k.roundToInt()) }
                MotionEvent.ACTION_CANCEL -> drag = false
            }
            return true
        }
        private fun at(x: Float) { k = lo + (x / width.coerceAtLeast(1)).coerceIn(0f, 1f) * (hi - lo).toDouble(); invalidate() }
    }

    /** Farbrad: Kegelverlauf rot→rot ab 90°, Sättigung weiß nach außen bis 70 %, Griff 22 mit weißem Rand 3. */
    private class Wheel(ctx: Context, val onSet: (Double, Double) -> Unit) : View(ctx) {
        private var hue = 0.0; private var sat = 0.0
        private var drag = false
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
        fun set(h: Double, s: Double) { if (!drag) { hue = h; sat = s; invalidate() } }
        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f; val cx = width / 2f; val cy = height / 2f
            pnt.shader = SweepGradient(cx, cy, intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED), null)
            c.drawCircle(cx, cy, r, pnt)
            pnt.shader = RadialGradient(cx, cy, r, intArrayOf(Color.WHITE, 0x00FFFFFF), floatArrayOf(0f, 0.7f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, pnt); pnt.shader = null
            val a = Math.toRadians(hue); val rr = (sat / 100).coerceIn(0.0, 1.0) * r
            val hx = cx + (cos(a) * rr).toFloat(); val hy = cy + (sin(a) * rr).toFloat(); val d = resources.displayMetrics.density
            pnt.color = M3Color.hs(hue, sat); c.drawCircle(hx, hy, 11 * d, pnt)
            pnt.style = Paint.Style.STROKE; pnt.strokeWidth = 3 * d; pnt.color = Color.WHITE; c.drawCircle(hx, hy, 11 * d, pnt); pnt.style = Paint.Style.FILL
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { drag = true; parent?.requestDisallowInterceptTouchEvent(true); at(e.x, e.y) }
                MotionEvent.ACTION_MOVE -> at(e.x, e.y)
                MotionEvent.ACTION_UP -> { at(e.x, e.y); drag = false; onSet(hue, sat) }
                MotionEvent.ACTION_CANCEL -> drag = false
            }
            return true
        }
        private fun at(x: Float, y: Float) {
            val dx = x - width / 2f; val dy = y - height / 2f; val r = min(width, height) / 2f
            hue = (Math.toDegrees(atan2(dy, dx).toDouble()) + 360) % 360; sat = (hypot(dx, dy) / r * 100).toDouble().coerceIn(0.0, 100.0); invalidate()
        }
    }
}

/** Umbrechende Reihe (flex-wrap) mit Abstand gap. */
class M3Wrap(ctx: Context, private val gapDp: Int, private val center: Boolean = false) : android.view.ViewGroup(ctx) {
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val g = context.dpi(gapDp)
        var x = 0; var y = 0; var lh = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); if (c.visibility == GONE) continue
            val lp = c.layoutParams
            c.measure(if (lp.width > 0) MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST),
                if (lp.height > 0) MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > w) { x = 0; y += lh + g; lh = 0 }
            x += c.measuredWidth + g; lh = maxOf(lh, c.measuredHeight)
        }
        setMeasuredDimension(w, y + lh)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val g = context.dpi(gapDp)
        val lines = ArrayList<MutableList<View>>(); var cur = ArrayList<View>(); var x = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > w) { lines += cur; cur = ArrayList(); x = 0 }
            cur += c; x += c.measuredWidth + g
        }
        if (cur.isNotEmpty()) lines += cur
        var y = 0
        for (line in lines) {
            val lw = line.sumOf { it.measuredWidth } + g * (line.size - 1)
            var xx = if (center) (w - lw) / 2 else 0; val lh = line.maxOf { it.measuredHeight }
            for (c in line) { c.layout(xx, y, xx + c.measuredWidth, y + c.measuredHeight); xx += c.measuredWidth + g }
            y += lh + g
        }
    }
}
