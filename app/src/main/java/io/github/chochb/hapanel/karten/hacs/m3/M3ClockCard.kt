package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Lobed shapes (shared/shapes.ts): radius R·(1 + amp·cos(lobes·t + rot)). */
object M3Shapes {
    val PRESETS = mapOf("cookie" to (7 to 0.09f), "clover" to (4 to 0.16f), "flower" to (5 to 0.2f), "scallop" to (8 to 0.055f), "squircle" to (0 to 0f))
    fun path(name: String, cx: Float, cy: Float, r: Float, rot: Float = 0f, out: Path = Path()): Path {
        val (lobes, amp) = PRESETS[name] ?: PRESETS.getValue("cookie")
        return lobed(cx, cy, r, lobes, amp, rot, out)
    }
    fun lobed(cx: Float, cy: Float, r: Float, lobes: Int, amp: Float, rot: Float = 0f, out: Path = Path()): Path {
        out.reset()
        if (r <= 0f) return out
        for (i in 0 until 160) {
            val t = i / 160f * 2 * PI.toFloat()
            val rr = r + r * amp * cos(lobes * t + rot)
            val x = cx + rr * cos(t); val y = cy + rr * sin(t)
            if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
        }
        out.close(); return out
    }
    fun fitted(box: Float, name: String, margin: Float = 0f): Float = max(0f, (box / 2 - margin) / (1 + (PRESETS[name] ?: PRESETS.getValue("cookie")).second))
    fun amp(name: String) = (PRESETS[name] ?: PRESETS.getValue("cookie")).second
    fun lobes(name: String) = (PRESETS[name] ?: PRESETS.getValue("cookie")).first
}

/**
 * m3-clock-card (src/m3-clock-card.ts): styles tiles, shapes, lockscreen, scallop, ring, all drawn on one canvas.
 * Size factor size (0.7–1.5), narrow below 240 px card width. Extras: date, alarm/sun chips, day progress, extra zones.
 */
object M3ClockCard : CardType {
    override val types = setOf("custom:m3-clock-card")
    override val specs = mapOf("custom:m3-clock-card" to """{"keys": ["accent_color", "alarm_entity", "animation", "card_background", "card_version", "colon_blink", "corners", "date_custom", "date_format", "detail_mode", "digit_color", "digit_overlap", "glass_background", "layout", "outline_target", "progress_end", "progress_range", "progress_start", "radius", "ring_animation", "secondary_color", "secondary_text_color", "secondary_zones", "seconds_style", "shape_hours", "shape_minutes", "shape_motion", "shape_speed", "show_date", "show_day_progress", "show_decor", "show_seconds", "show_seconds_tile", "size", "style", "sun_entity", "tap_action", "text_color", "tick_style", "tile_color_mode", "time_format", "time_zone"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val accent = M3.color(card.opt("accent_color")) ?: M3.HOME
        val secondary = M3.color(card.opt("secondary_color")) ?: M3.LIGHT
        val zone = M3.str(card, "time_zone")?.let { z -> TimeZone.getTimeZone(z).takeIf { it.id == z } } ?: TimeZone.getDefault()
        val twelve = M3.use12h(card, ctx)
        val loc = java.util.Locale.forLanguageTag(I18n.lang.ifEmpty { "de" })
        fun hm(ms: Long, z: TimeZone = zone): String = java.text.SimpleDateFormat(if (twelve) "h:mm" else "HH:mm", loc).apply { timeZone = z }.format(java.util.Date(ms))

        val face = Face(ctx, card, accent, secondary, zone, twelve)
        f.add(face, LinearLayout.LayoutParams(-1, -2))
        val style = face.style
        val date = M3.text(ctx, 14f, 600).apply { gravity = Gravity.CENTER }
        if (card.optBoolean("show_date", true) && style != "ring") f.add(date)

        // Extras
        val extras = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val progTrack = View(ctx); val progFill = View(ctx)
        val prog = android.widget.FrameLayout(ctx).apply { addView(progTrack, android.widget.FrameLayout.LayoutParams(-1, -1)); addView(progFill, android.widget.FrameLayout.LayoutParams(0, -1)) }
        val progLabel = M3.text(ctx, 11f, 600).apply { gravity = Gravity.CENTER }
        val zonesRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        extras.addView(chips, LinearLayout.LayoutParams(-2, -2))
        extras.addView(prog, LinearLayout.LayoutParams(-1, ctx.dpi(5)).apply { topMargin = ctx.dpi(6) })
        extras.addView(progLabel, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(4) })
        extras.addView(zonesRow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
        f.add(extras)
        extras.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            val w = min(r - l, ctx.dpi(240)); val lp = prog.layoutParams
            if (w > 0 && lp.width != w) { lp.width = w; prog.post { prog.requestLayout() } }
        }
        val chipBg = M3.tint(accent, 12f); val chipInk = M3.ink(accent, chipBg, 4.5)
        progTrack.background = M3.rounded(M3.tint(C.TEXT, 9f), 3f, ctx)
        progFill.background = M3.rounded(M3.ink(secondary, M3.surface), 3f, ctx)

        fun chip(icon: String, label: String) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = M3.rounded(chipBg, 13f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); minimumHeight = ctx.dpi(26)
            addView(IconView(ctx, 15, false).apply { set(icon, chipInk, false) })
            addView(M3.text(ctx, 12f, 600, chipInk).apply { text = label }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) })
        }
        fun stateMs(id: String?): Long? {
            val s = id?.let { p.state(it)?.state } ?: return null
            if (s == "unknown" || s == "unavailable") return null
            return WeatherMoreInfo.parseIso(s)?.time
        }
        fun hmToMin(v: String?, fb: Int): Int = Regex("^(\\d{1,2}):(\\d{2})$").find(v ?: "")?.let { min(1440, it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt()) } ?: fb

        fun updateExtras() {
            val now = System.currentTimeMillis()
            val c = Calendar.getInstance(zone).apply { timeInMillis = now }
            val dm = card.optString("date_format", "auto")
            val pat = when (dm) { "short" -> "EEE, d. MMM"; "long" -> "EEEE, d. MMMM yyyy"; else -> "EEEE, d. MMM" }
            date.text = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, pat.replace(",", "").replace(".", "")), loc).apply { timeZone = zone }.format(c.time)
            chips.removeAllViews()
            stateMs(M3.str(card, "alarm_entity"))?.let { at -> val away = at - now
                if (away in 0..24 * 3600_000L) chips.addView(chip("mdi:alarm", "${M3.t(ctx, "clock_alarm")} ${hm(at)}")) }
            M3.str(card, "sun_entity")?.let { sid -> p.state(sid) }?.let { st ->
                val up = st.state == "above_horizon"
                val raw = st.attrs.optString(if (up) "next_setting" else "next_rising")
                WeatherMoreInfo.parseIso(raw)?.time?.let { at -> chips.addView(chip(if (up) "mdi:weather-sunset-down" else "mdi:weather-sunset-up", "${M3.t(ctx, if (up) "clock_sunset" else "clock_sunrise")} ${hm(at)}")
                    .also { v -> if (chips.childCount > 0) (v.layoutParams as? LinearLayout.LayoutParams)?.marginStart = ctx.dpi(6) }) }
            }
            for (i in 1 until chips.childCount) (chips.getChildAt(i).layoutParams as LinearLayout.LayoutParams).marginStart = ctx.dpi(6)
            chips.visibility = if (chips.childCount > 0) View.VISIBLE else View.GONE
            val showProg = card.optBoolean("show_day_progress", false)
            prog.visibility = if (showProg) View.VISIBLE else View.GONE; progLabel.visibility = prog.visibility
            if (showProg) {
                val custom = card.optString("progress_range") == "custom"
                val start = if (custom) hmToMin(M3.str(card, "progress_start"), 0) else 0
                val end = if (custom) hmToMin(M3.str(card, "progress_end"), 1440) else 1440
                val nowMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) + c.get(Calendar.SECOND) / 60f
                val done = ((nowMin - start) / max(1, end - start)).coerceIn(0f, 1f)
                val left = max(0f, end - nowMin); val lh = (left / 60f).roundToInt()
                progLabel.text = if (left <= 0) M3.t(ctx, "clock_day_done") else if (lh <= 1) M3.t(ctx, "clock_day_left_one") else M3.t(ctx, "clock_day_left", "n" to lh)
                prog.post { (progFill.layoutParams as android.widget.FrameLayout.LayoutParams).width = (prog.width * done).roundToInt(); progFill.requestLayout() }
            }
            zonesRow.removeAllViews()
            M3.objs(card.optJSONArray("secondary_zones")).forEach { z ->
                val id = M3.str(z, "time_zone") ?: return@forEach
                val tz = TimeZone.getTimeZone(id); if (tz.id != id) return@forEach
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    addView(M3.text(ctx, 11f, 400).apply { text = M3.str(z, "label") ?: id; alpha = 0.7f })
                    addView(M3.text(ctx, 11f, 700).apply { text = hm(now, tz) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(5) }) }
                zonesRow.addView(row, LinearLayout.LayoutParams(-2, -2).apply { if (zonesRow.childCount > 0) marginStart = ctx.dpi(10) })
            }
            zonesRow.visibility = if (zonesRow.childCount > 0) View.VISIBLE else View.GONE
            extras.visibility = if (chips.visibility == View.VISIBLE || showProg || zonesRow.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        }
        face.onMinute = { updateExtras() }
        updateExtras()
        listOfNotNull(M3.str(card, "alarm_entity"), M3.str(card, "sun_entity")).forEach { p.bind(it) { updateExtras() } }
        return f
    }

    /** Clock face; redraws only while attached (and per second / per frame while shapes move). */
    class Face(ctx: Context, val card: JSONObject, val accent: Int, val secondary: Int, val zone: TimeZone, val twelve: Boolean) : View(ctx) {
        val style = card.optString("style", "tiles").takeIf { it in setOf("tiles", "shapes", "lockscreen", "scallop", "ring") } ?: "tiles"
        private val size = card.optDouble("size", 1.0).toFloat().coerceIn(0.7f, 1.5f)
        private val d = resources.displayMetrics.density
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val path = Path(); private val rr = RectF()
        private val motion = card.optBoolean("shape_motion", true) && card.optString("animation", "auto") != "off"
        private val speed = when (card.optString("shape_speed", "normal")) { "slow" -> 0.12f; "fast" -> 0.5f; else -> 0.24f }
        private var rot = 0f; private var lastFrame = 0L
        private var lastMinute = -1
        var onMinute: (() -> Unit)? = null
        private val showSeconds = card.optBoolean("show_seconds", true)
        private val narrow get() = width > 0 && width / d < 240f
        private val tick = object : Runnable { override fun run() { invalidate()
            val anim = motion && (style == "shapes" || style == "scallop" || style == "lockscreen")
            val ms = System.currentTimeMillis()
            // ab 3.4.12b5: Bewegung im gemeinsamen Takt (IdleAnim, 20 bzw. 10 Bilder/s, unter dem Schoner 1/s) statt eigener 66 ms –
            // der eigene Takt fiel neben Welle/Regler auf eigene Bilder (X2 Leerlauf 26 statt ~10 Bilder/s)
            if (anim || (style == "tiles" && showSeconds && card.optString("seconds_style", "bar") == "bar"))
                postDelayed(this, if (IdleAnim.covered(this@Face)) 1000L else IdleAnim.delayToGrid(IdleAnim.PERIOD_MS.toDouble()))
            else postDelayed(this, 1000 - ms % 1000) } }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); removeCallbacks(tick); post(tick) }
        override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

        private fun nat(): Float = when (style) {
            "tiles" -> ((if (narrow) 88f else 108f) * size + (if (showSeconds && card.optString("seconds_style", "bar") != "none") 16f else 0f)) * d
            "shapes" -> (if (narrow) 56f else 72f) * size * d
            "lockscreen" -> ((if (narrow) 56f else 78f) * size * (if (card.optString("layout") == "inline") 0.95f else 1.9f)) * d
            "scallop" -> 200f * size * d
            else -> (88f * 2 + 8) * size * d
        }
        override fun onMeasure(wm: Int, hm: Int) {
            val w = MeasureSpec.getSize(wm)
            val dpW = w / d
            val n = dpW in 1f..239f
            val h = when (style) {
                "tiles" -> ((if (n) 88f else 108f) * size + (if (showSeconds && card.optString("seconds_style", "bar") != "none") 16f else 0f)) * d
                "shapes" -> (if (n) 56f else 72f) * size * d
                "lockscreen" -> ((if (n) 56f else 78f) * size * (if (card.optString("layout") == "inline") 0.95f else 1.9f)) * d
                "scallop" -> min(200f * size * d, w.toFloat())
                else -> min((88f * 2 + 8) * size * d, w.toFloat())
            }
            setMeasuredDimension(w, h.roundToInt())
        }

        override fun onDraw(c: Canvas) {
            val now = System.currentTimeMillis()
            if (lastFrame > 0 && motion) rot += speed * ((now - lastFrame).coerceAtMost(500L) / 1000f)
            lastFrame = now
            val cal = Calendar.getInstance(zone).apply { timeInMillis = now }
            val h24 = cal.get(Calendar.HOUR_OF_DAY); val mi = cal.get(Calendar.MINUTE); val se = cal.get(Calendar.SECOND)
            if (mi != lastMinute) { lastMinute = mi; post { onMinute?.invoke() } }
            val hh = if (twelve) ((h24 + 11) % 12 + 1).toString() else "%02d".format(h24)
            val mm = "%02d".format(mi)
            val ampm = if (h24 < 12) "AM" else "PM"
            val text = card.optString("text_color").let { M3.color(it) } ?: C.TEXT
            when (style) {
                "tiles" -> drawTiles(c, hh, mm, "%02d".format(se), se, now % 60000 / 60000f, ampm, text)
                "shapes" -> drawShapes(c, hh, mm, ampm, text)
                "lockscreen" -> drawLock(c, hh, mm, text)
                "scallop" -> drawScallop(c, h24, mi, se, text)
                else -> drawRing(c, hh, mm, se, mi, ampm, text)
            }
        }

        private fun colon(c: Canvas, cx: Float, cy: Float, text: Int) {
            val s = 7f * d; val g = 7f * d
            val blink = card.optBoolean("colon_blink", true) && System.currentTimeMillis() % 1000 >= 500
            pnt.color = HaUi.alpha(text, 0.55f * (if (blink) 0.25f else 1f) * 0.7f)
            rr.set(cx - s / 2, cy - g / 2 - s, cx + s / 2, cy - g / 2); c.drawRoundRect(rr, 2 * d, 2 * d, pnt)
            rr.set(cx - s / 2, cy + g / 2, cx + s / 2, cy + g / 2 + s); c.drawRoundRect(rr, 2 * d, 2 * d, pnt)
        }

        private fun drawTiles(c: Canvas, hh: String, mm: String, ss: String, se: Int, frac: Float, ampm: String, text: Int) {
            val n = narrow
            val tw = (if (n) 84f else 104f) * size * d; val th = (if (n) 88f else 108f) * size * d; val r = 30f * size * d
            val third = card.optBoolean("show_seconds_tile", false)
            val gap = 10f * d; val colW = 7f * d
            val count = if (third) 3 else 2
            val total = count * tw + (count - 1) * (2 * gap + colW)
            var x = (width - total) / 2
            val mode = card.optString("tile_color_mode", "accent_hours")
            val hourBg = M3.tint(accent, 18f)
            val minBg = if (mode == "both_accent") M3.tint(secondary, 18f) else M3.tint(C.TEXT, 8f)
            val hourInk = if (mode == "neutral") text else M3.ink(accent, hourBg, 3.0)
            val minInk = if (mode == "both_accent") M3.ink(secondary, minBg, 3.0) else text
            txt.typeface = Theme.typeface(800); txt.textSize = 54f * size * d; txt.letterSpacing = -3f / 54f
            fun tile(label: String, bg: Int, ink: Int) {
                pnt.color = bg; rr.set(x, 0f, x + tw, th); c.drawRoundRect(rr, r, r, pnt)
                txt.color = ink; c.drawText(label, x + tw / 2, th / 2 - (txt.descent() + txt.ascent()) / 2, txt)
                x += tw
            }
            tile(hh, hourBg, hourInk); x += gap; colon(c, x + colW / 2, th / 2, text); x += colW + gap
            tile(mm, minBg, minInk)
            if (third) { x += gap; colon(c, x + colW / 2, th / 2, text); x += colW + gap; tile(ss, minBg, minInk) }
            if (twelve) { txt.textSize = 12f * d; txt.typeface = Theme.typeface(700); txt.color = M3.ink(accent, M3.surface); txt.letterSpacing = 0.06f
                c.drawText(ampm, x + 18 * d, 16 * d, txt) }
            if (!showSeconds) return
            val left = (width - total) / 2; val y = th + 10 * d
            when (card.optString("seconds_style", "bar")) {
                "bar" -> {
                    pnt.color = M3.tint(C.TEXT, 9f); rr.set(left, y, left + total, y + 6 * d); c.drawRoundRect(rr, 3 * d, 3 * d, pnt)
                    pnt.color = M3.ink(secondary, M3.surface); rr.set(left, y, left + total * frac, y + 6 * d); c.drawRoundRect(rr, 3 * d, 3 * d, pnt)
                }
                "dots" -> {
                    val g = 2 * d; val w = (total - 59 * g) / 60
                    for (i in 0 until 60) { pnt.color = if (i <= se) M3.ink(secondary, M3.surface) else M3.tint(C.TEXT, 9f)
                        val xx = left + i * (w + g); rr.set(xx, y, xx + w, y + 4 * d); c.drawRoundRect(rr, 2 * d, 2 * d, pnt) }
                }
            }
        }

        private fun drawShapes(c: Canvas, hh: String, mm: String, ampm: String, text: Int) {
            val cell = (if (narrow) 56f else 72f) * size * d
            val overlap = card.optDouble("digit_overlap", -12.0).toFloat().coerceIn(-20f, 0f) * d
            val hs = card.optString("shape_hours", "cookie"); val ms = card.optString("shape_minutes", "clover")
            val r = max(0f, (cell / 2 - 3 * d) / (1 + max(M3Shapes.amp(hs), M3Shapes.amp(ms))))
            val minuteTint = M3.tint(secondary, 22f)
            val hourInk = if (M3.lum(accent) > 0.4) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()
            val minuteInk = M3.ink(secondary, minuteTint, 4.5)
            val hd = if (hh.length == 1) listOf(hh) else hh.map { it.toString() }
            val pairW = { k: Int -> k * cell + (k - 1) * overlap }
            val total = pairW(hd.size) + 7 * d * 2 + 7 * d + pairW(2)
            var x = (width - total) / 2
            txt.typeface = Theme.typeface(800); txt.textSize = cell * 46f / 72f; txt.letterSpacing = -2f / 46f
            fun digit(s: String, shape: String, fill: Int, ink: Int) {
                val cx = x + cell / 2; val cy = cell / 2
                val sp = if (motion && M3Shapes.lobes(shape) > 0) rot else 0f
                pnt.color = fill; c.drawPath(M3Shapes.path(shape, cx, cy, r, sp, path), pnt)
                txt.color = ink; c.drawText(s, cx, cy - (txt.descent() + txt.ascent()) / 2, txt)
                x += cell + overlap
            }
            hd.forEach { digit(it, hs, accent, hourInk) }; x -= overlap
            x += 7 * d; colon(c, x + 3.5f * d, cell / 2, text); x += 7 * d + 7 * d
            mm.forEach { digit(it.toString(), ms, minuteTint, minuteInk) }
            if (twelve) { txt.textSize = 12f * d; txt.color = M3.ink(accent, M3.surface); c.drawText(ampm, x + 12 * d, 16 * d, txt) }
        }

        private fun drawLock(c: Canvas, hh: String, mm: String, text: Int) {
            val sz = (if (narrow) 56f else 78f) * size * d
            val target = card.optString("outline_target", "minutes")
            val inline = card.optString("layout") == "inline"
            if (card.optBoolean("show_decor", true)) {
                val dec = 86f * size * d
                val cx = width + 26 * d - dec / 2; val cy = -30 * d + dec / 2
                pnt.color = HaUi.alpha(accent, 0.5f)
                c.drawPath(M3Shapes.path("cookie", cx, cy, M3Shapes.fitted(dec, "cookie", 1 * d), if (motion) rot else 0f, path), pnt)
            }
            txt.textAlign = Paint.Align.LEFT; txt.textSize = sz; txt.letterSpacing = -5f / 78f
            var x = 16f * size * d
            fun line(s: String, outlined: Boolean, base: Float) {
                if (outlined) { txt.typeface = Theme.typeface(200); txt.style = Paint.Style.STROKE; txt.strokeWidth = 2 * d; txt.color = M3.ink(accent, M3.surface, 4.5) }
                else { txt.typeface = Theme.typeface(900); txt.style = Paint.Style.FILL; txt.color = text }
                c.drawText(s, x, base, txt)
                if (inline) x += txt.measureText(s) + 12 * d
                txt.style = Paint.Style.FILL
            }
            val lh = sz * 0.95f
            if (inline) { line(hh, target == "hours", lh * 0.85f); line(mm, target == "minutes", lh * 0.85f) }
            else { line(hh, target == "hours", lh * 0.85f); line(mm, target == "minutes", lh * 1.85f) }
            txt.textAlign = Paint.Align.CENTER
        }

        private fun drawScallop(c: Canvas, h24: Int, mi: Int, se: Int, text: Int) {
            val D = min(200f * size * d, width.toFloat()); val cx = width / 2f; val cy = D / 2; val ce = D / 2
            pnt.color = M3.tint(accent, 16f); c.drawPath(M3Shapes.path("scallop", cx, cy, M3Shapes.fitted(D, "scallop", 2 * d), if (motion) rot else 0f, path), pnt)
            pnt.color = M3.tint(secondary, 10f); c.drawPath(M3Shapes.path("clover", cx, cy, M3Shapes.fitted(D * 0.78f, "clover", 0f), if (motion) -rot else 0f, path), pnt)
            val ts = card.optString("tick_style", "dots")
            if (ts != "none") for (i in 0 until 12) {
                val a = ((i * 30 - 90) * PI / 180).toFloat(); val major = i % 3 == 0; val rr0 = ce * 0.72f
                val x = cx + rr0 * cos(a); val y = cy + rr0 * sin(a)
                pnt.color = HaUi.alpha(text, if (major) 0.7f else 0.25f)
                if (ts == "dots") c.drawCircle(x, y, (if (major) 4.5f else 2.2f) * d, pnt)
                else { pnt.strokeWidth = (if (major) 3f else 1.5f) * d; pnt.strokeCap = Paint.Cap.ROUND; c.drawLine(cx + rr0 * 0.9f * cos(a), cy + rr0 * 0.9f * sin(a), x, y, pnt) }
            }
            fun hand(angle: Float, len: Float, w: Float) {
                val a = ((angle - 90) * PI / 180).toFloat()
                pnt.color = text; pnt.strokeWidth = w; pnt.strokeCap = Paint.Cap.ROUND
                c.drawLine(cx, cy, cx + len * cos(a), cy + len * sin(a), pnt)
            }
            hand(((h24 % 12) + mi / 60f) * 30, ce * 0.42f, 11f * size * d)
            hand((mi + se / 60f) * 6, ce * 0.6f, 7f * size * d)
            if (showSeconds) {
                c.save(); c.rotate(se * 6f, cx, cy)
                pnt.color = secondary; c.drawPath(M3Shapes.lobed(cx, cy - ce * 0.66f, 9f * size * d, 5, 0.2f, 0f, path), pnt)
                c.restore()
            }
            pnt.color = accent; c.drawCircle(cx, cy, 8f * size * d, pnt)
        }

        private fun drawRing(c: Canvas, hh: String, mm: String, se: Int, mi: Int, ampm: String, text: Int) {
            val outer = 88f * size * d; val inner = 78f * size * d; val sw = 4f * size * d
            val D = outer * 2 + sw * 2; val sc = min(1f, width / D); val cx = width / 2f; val cy = D * sc / 2
            val filled = if (showSeconds) se else mi
            val track = M3.tint(C.TEXT, 9f); val lit = M3.ink(accent, M3.surface)
            pnt.strokeWidth = sw * sc; pnt.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 60) {
                val a = ((i * 6 - 90) * PI / 180).toFloat(); val on = i <= filled
                pnt.color = if (on) (if (i != filled) HaUi.alpha(lit, 0.75f) else lit) else track
                c.drawLine(cx + outer * sc * cos(a), cy + outer * sc * sin(a), cx + inner * sc * cos(a), cy + inner * sc * sin(a), pnt)
            }
            txt.typeface = Theme.typeface(700); txt.textSize = 34f * d; txt.color = text; txt.letterSpacing = 0f
            c.drawText("$hh:$mm" + if (twelve) " $ampm" else "", cx, cy + 6 * d, txt)
            txt.typeface = Theme.typeface(600); txt.textSize = 13f * d; txt.color = lit
            val sub = if (showSeconds) "%02d".format(se) else if (card.optBoolean("show_date", true))
                java.text.SimpleDateFormat("EEE d. MMM", java.util.Locale.forLanguageTag(I18n.lang.ifEmpty { "de" })).apply { timeZone = zone }.format(java.util.Date()) else ""
            c.drawText(sub, cx, cy + 26 * d, txt)
        }
    }
}
