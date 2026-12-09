package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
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
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Steuerung im Detail-Dialog je Domäne (HA 2026.11.1 more-info-light, ha-state-control-toggle).
 * Großer Regler/Schalter: 130 breit, 45 % der Höhe (200…320), Radius 36 (ha-border-radius-6xl).
 */
object MoreInfoControls {
    /** ab 2.52b4 (#39): kleiner Bildschirm (echte Höhe < 600 dp, z. B. NSPanel Pro 480 × 480) – Detailfenster kompakter. */
    fun smallScreen(ctx: Context): Boolean {
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(m)
        return m.heightPixels / m.density < 600f
    }

    fun bigHeight(ctx: Context): Float {
        val h = ctx.resources.displayMetrics.heightPixels / ctx.resources.displayMetrics.density
        // ab 2.52b5 (#39): kleine Bildschirme (NSPanel Pro 120 quer, 86) – große Regler bis 120 dp statt min. 200 dp
        return if (smallScreen(ctx)) (h * 0.45f).coerceIn(120f, 200f) else (h * 0.45f).coerceIn(200f, 320f)
    }

    fun centered(ctx: Context, v: View, wDp: Int, hDp: Float): FrameLayout = FrameLayout(ctx).apply {
        addView(v, FrameLayout.LayoutParams(ctx.dpi(wDp), (hDp * ctx.resources.displayMetrics.density).roundToInt(), Gravity.CENTER_HORIZONTAL))
    }

    // ------------------------------------------------------------------ Schalter

    /** ha-state-control-toggle: senkrechter Schalter (oben = an), bei assumed_state zwei Tasten. */
    fun toggle(p: Panel, id: String, into: LinearLayout, iconOn: String = "mdi:flash", iconOff: String = "mdi:flash-off") {
        val ctx = p.act
        val sw = VSwitch(ctx, iconOn, iconOff) { on -> p.callEntity(if (on) "homeassistant.turn_on" else "homeassistant.turn_off", id) }
        into.addView(centered(ctx, sw, 130, bigHeight(ctx)), LinearLayout.LayoutParams(MATCH, WRAP))
        p.bind(id) {
            val st = p.state(id)
            sw.colorOn = StateColor.tileColor(id, st?.let { EntityState("on", it.attrs) }, null)
            sw.colorOff = StateColor.INACTIVE
            sw.checked = st?.state == "on"
            sw.isEnabled = st?.state != "unavailable"
            sw.invalidate()
        }
    }

    /** ha-control-switch senkrecht, umgekehrt: an = obere Hälfte gefüllt. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    class VSwitch(ctx: Context, private val iconOn: String, private val iconOff: String, private val onSet: (Boolean) -> Unit) : View(ctx) {
        var checked = false
        var colorOn = StateColor.ICON
        var colorOff = StateColor.INACTIVE
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Mdi.typeface; textAlign = Paint.Align.CENTER; color = Color.WHITE }
        private val r = RectF(); private val clip = Path()

        override fun onDraw(c: Canvas) {
            val rad = context.dpf(Theme.px("ha-border-radius-6xl") ?: 36f)
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            clip.reset(); clip.addRoundRect(r, rad, rad, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            val col = if (checked) colorOn else colorOff
            p.color = HaUi.alpha(col, 0.2f); c.drawRect(r, p)
            val half = height / 2f
            if (checked) r.set(0f, 0f, width.toFloat(), half) else r.set(0f, half, width.toFloat(), height.toFloat())
            p.color = col; c.drawRoundRect(r, rad, rad, p)
            c.restore()
            tp.textSize = context.dpf(24f)
            val fm = tp.fontMetrics
            c.drawText(Mdi.glyph(if (checked) iconOn else iconOff) ?: "", r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, tp)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!isEnabled) return false
            if (e.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                val on = e.y < height / 2f
                if (on != checked) { checked = on; invalidate(); onSet(on) }
            }
            return true
        }
    }

    // ------------------------------------------------------------------ Zusatz im Zustandskopf

    /** Zusatz hinter dem Zustand (HA stateOverride), z. B. Position der Abdeckung „37 %“. */
    fun stateSuffix(id: String, st: EntityState?): String? {
        st ?: return null
        return when (Ha.domain(id)) {
            "cover", "valve" -> {
                // computeCoverPositionStateDisplay: nur wenn aktiv (nicht geschlossen) und Position nicht 0/100
                if (st.state == "closed" || st.state == "unavailable") return null
                val a = st.attrs
                val pos = when { a.has("current_position") -> a.optDouble("current_position"); a.has("current_tilt_position") -> a.optDouble("current_tilt_position"); else -> return null }
                val r = Math.round(pos).toInt()
                if (r == 0 || r == 100) null else "$r %"
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------ Abdeckung

    private const val C_OPEN = 1; private const val C_CLOSE = 2; private const val C_SET_POS = 4; private const val C_STOP = 8
    private const val C_OPEN_TILT = 16; private const val C_CLOSE_TILT = 32; private const val C_STOP_TILT = 64; private const val C_SET_TILT = 128

    /**
     * more-info-cover: Modus Position (senkrechter Regler, ggf. Lamellen) oder Tasten (Auf/Stopp/Ab bzw. Kreuz mit Lamellen,
     * nur Auf+Zu ohne Stopp: Schalter). Umschalter darunter, wenn beides geht.
     */
    fun cover(p: Panel, id: String, into: LinearLayout) {
        if (Ha.domain(id) == "cover") { CoverMoreInfo.build(p, id, into); return }
        val ctx = p.act
        // more-info-valve: gleiche Merkmal-Bits wie cover (ohne Lamellen), Dienste valve.*_valve
        val valve = Ha.domain(id) == "valve"
        fun svc(k: String) = if (valve) "valve.${k}_valve" else "cover.${k}_cover"
        val sf = p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0
        fun has(f: Int) = sf and f != 0
        val pos = has(C_SET_POS); val tiltPos = has(C_SET_TILT)
        val btns = has(C_OPEN) || has(C_CLOSE) || has(C_STOP)
        val tiltBtns = has(C_OPEN_TILT) || has(C_CLOSE_TILT) || has(C_STOP_TILT)
        val onlyToggle = has(C_OPEN) && has(C_CLOSE) && !has(C_STOP) && !tiltBtns && !pos && !tiltPos
        val h = bigHeight(ctx)
        val hPx = (h * ctx.resources.displayMetrics.density).roundToInt()

        // Positionsmodus
        val posRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        var posSlider: HaSlider? = null; var tiltSlider: HaSlider? = null
        if (pos) posSlider = HaSlider(ctx) { fr -> p.callEntity(if (valve) "valve.set_valve_position" else "cover.set_cover_position", id, JSONObject().put("position", (fr * 100).roundToInt())) }
            .apply { vertical = true; radiusDp = Theme.px("ha-border-radius-6xl") ?: 36f }.also { posRow.addView(it, LinearLayout.LayoutParams(ctx.dpi(130), MATCH).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) }) }
        if (tiltPos) tiltSlider = HaSlider(ctx) { fr -> p.callEntity("cover.set_cover_tilt_position", id, JSONObject().put("tilt_position", (fr * 100).roundToInt())) }
            .apply { vertical = true; radiusDp = Theme.px("ha-border-radius-6xl") ?: 36f }.also { posRow.addView(it, LinearLayout.LayoutParams(ctx.dpi(130), MATCH).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) }) }

        // Tastenmodus
        val btnBox = FrameLayout(ctx)
        val buttons = ArrayList<Pair<String, ControlButton>>()
        fun mk(kind: String): ControlButton {
            val icon = when (kind) {
                "open" -> coverIcon(p, id, true); "close" -> coverIcon(p, id, false); "stop" -> "mdi:stop"
                "open-tilt" -> "mdi:arrow-top-right"; else -> "mdi:arrow-bottom-left"
            }
            val b = ControlButton(ctx, icon) {
                when (kind) {
                    "open" -> p.callEntity(svc("open"), id)
                    "close" -> p.callEntity(svc("close"), id)
                    "open-tilt" -> p.callEntity("cover.open_cover_tilt", id)
                    "close-tilt" -> p.callEntity("cover.close_cover_tilt", id)
                    "stop" -> { if (has(C_STOP)) p.callEntity(svc("stop"), id); if (has(C_STOP_TILT)) p.callEntity("cover.stop_cover_tilt", id) }
                }
            }
            buttons += kind to b
            return b
        }
        var toggleSw: VSwitch? = null
        if (onlyToggle) {
            toggleSw = VSwitch(ctx, coverIcon(p, id, true), coverIcon(p, id, false)) { on -> p.callEntity(svc(if (on) "open" else "close"), id) }
            btnBox.addView(toggleSw, FrameLayout.LayoutParams(ctx.dpi(130), MATCH, Gravity.CENTER_HORIZONTAL))
        } else if ((btns) && (tiltBtns)) {
            // Kreuz: 3×3, Zelle min(100, 25 % Breite, 15 % Höhe), Abstand 10
            val dm = ctx.resources.displayMetrics
            val cell = minOf(100f, dm.widthPixels / dm.density * 0.25f, dm.heightPixels / dm.density * 0.15f)
            val grid = android.widget.GridLayout(ctx).apply { rowCount = 3; columnCount = 3 }
            val layout = listOf(null, if (has(C_OPEN)) "open" else null, null,
                if (has(C_CLOSE_TILT)) "close-tilt" else null, if (has(C_STOP) || has(C_STOP_TILT)) "stop" else null, if (has(C_OPEN_TILT)) "open-tilt" else null,
                null, if (has(C_CLOSE)) "close" else null, null)
            val c = (cell * dm.density).roundToInt(); val g = ctx.dpi(5)
            for (k in layout) {
                val v: View = k?.let { mk(it) } ?: View(ctx)
                grid.addView(v, android.widget.GridLayout.LayoutParams().apply { width = c; height = c; setMargins(g, g, g, g) })
            }
            btnBox.addView(grid, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        } else if (btns || tiltBtns) {
            // Senkrechte Gruppe 100 breit, Abstand 10
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val kinds = if (btns) listOfNotNull("open".takeIf { has(C_OPEN) }, "stop".takeIf { has(C_STOP) }, "close".takeIf { has(C_CLOSE) })
            else listOfNotNull("open-tilt".takeIf { has(C_OPEN_TILT) }, "stop".takeIf { has(C_STOP_TILT) }, "close-tilt".takeIf { has(C_CLOSE_TILT) })
            kinds.forEachIndexed { i, k -> col.addView(mk(k), LinearLayout.LayoutParams(MATCH, 0, 1f).apply { if (i > 0) topMargin = ctx.dpi(10) }) }
            btnBox.addView(col, FrameLayout.LayoutParams(ctx.dpi(100), MATCH, Gravity.CENTER_HORIZONTAL))
        }

        val stack = FrameLayout(ctx)
        stack.addView(posRow, FrameLayout.LayoutParams(MATCH, MATCH))
        stack.addView(btnBox, FrameLayout.LayoutParams(MATCH, MATCH))
        into.addView(stack, LinearLayout.LayoutParams(MATCH, hPx))
        var mode = if (pos) "position" else "button"
        fun show() {
            posRow.visibility = if (mode == "position") View.VISIBLE else View.GONE
            btnBox.visibility = if (mode == "button") View.VISIBLE else View.GONE
        }
        show()

        // Umschalter Position/Tasten (ha-icon-button-group mit ha-icon-button-toggle)
        if ((pos || tiltPos) && (btns || tiltBtns)) {
            val group = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(HaUi.alpha(C.DISABLED, 0.2f)); cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-4xl)") ?: 28f) }
                setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
            }
            val cells = ArrayList<Pair<View, String>>()
            fun mark() { for ((v, m) in cells) v.background = if (m == mode) GradientDrawable().apply { cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-2xl)") ?: 20f); setColor(HaUi.alpha(C.TEXT, 0.15f)) } else null }
            for ((icon, m) in listOf("mdi:menu" to "position", "mdi:swap-vertical" to "button")) {
                val cell = FrameLayout(ctx).apply {
                    addView(IconView(ctx, 24, false).apply { set(icon, C.TEXT, false) }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    setOnClickListener { mode = m; show(); mark() }
                }
                group.addView(cell, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                cells += cell to m
            }
            mark()
            into.addView(FrameLayout(ctx).apply { addView(group, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_HORIZONTAL)) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(24) })
        }

        p.bind(id) {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            val s = st?.state ?: "unavailable"
            val off = s == "unavailable"
            val col = StateColor.tileColor(id, st, null)
            posSlider?.apply { color = col; set((a.optDouble("current_position", 0.0) / 100.0).toFloat()); isEnabled = !off }
            tiltSlider?.apply { color = col; set((a.optDouble("current_tilt_position", 0.0) / 100.0).toFloat()); isEnabled = !off }
            val posV = if (a.has("current_position")) a.optInt("current_position") else null
            val tiltV = if (a.has("current_tilt_position")) a.optInt("current_tilt_position") else null
            for ((k, b) in buttons) {
                // HA canOpen/canClose/canStop: nicht bei Endlage bzw. gleicher Fahrtrichtung, Stopp nur während Fahrt (bzw. immer bei assumed_state)
                val assumed = a.optBoolean("assumed_state")
                b.isEnabled = !off && when (k) {
                    "open" -> assumed || (s != "opening" && (posV?.let { it < 100 } ?: (s != "open")))
                    "close" -> assumed || (s != "closing" && (posV?.let { it > 0 } ?: (s != "closed")))
                    "open-tilt" -> assumed || (tiltV?.let { it < 100 } ?: true)
                    "close-tilt" -> assumed || (tiltV?.let { it > 0 } ?: true)
                    else -> true
                }
                b.alpha = if (b.isEnabled) 1f else 0.5f
            }
            toggleSw?.apply {
                colorOn = col; colorOff = StateColor.INACTIVE
                checked = s in setOf("open", "opening", "closing"); isEnabled = !off; invalidate()
            }
        }
    }

    /** Symbol für Auf/Zu je Geräteklasse (HA computeOpenIcon/computeCloseIcon, vereinfacht). */
    fun coverIcon(p: Panel, id: String, open: Boolean): String {
        if (Ha.domain(id) == "valve") return if (open) "mdi:valve-open" else "mdi:valve-closed"
        // HA 2026.12 computeOpenIcon/computeCloseIcon
        return when (p.state(id)?.attrs?.optString("device_class")) {
            "door" -> if (open) "mdi:door-open" else "mdi:door-closed"
            "gate" -> if (open) "mdi:gate-open" else "mdi:gate"
            "curtain" -> if (open) "mdi:arrow-expand-horizontal" else "mdi:arrow-collapse-horizontal"
            "awning" -> if (open) "mdi:arrow-down" else "mdi:arrow-up"
            else -> if (open) "mdi:arrow-up" else "mdi:arrow-down"
        }
    }

    /** ha-control-button: Fläche disabled-color 20 %, Radius 36, Symbol 24 in Textfarbe, gedrückt heller. */
    @SuppressLint("ViewConstructor")
    class ControlButton(ctx: Context, icon: String?, text: String? = null, radiusDp: Float = Theme.px("ha-border-radius-6xl") ?: 36f, onClick: () -> Unit) : FrameLayout(ctx) {
        private val fill = GradientDrawable().apply { cornerRadius = ctx.dpf(radiusDp) }
        val label: android.widget.TextView? = text?.let { t -> android.widget.TextView(ctx).apply {
            this.text = t; haFont("m", 14f); setTextColor(Theme.color("control-button-icon-color", C.TEXT))
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); gravity = Gravity.CENTER } }
        init {
            setFill(null)
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), fill, null)
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            if (icon != null) row.addView(IconView(ctx, 24, false).apply { set(icon, Theme.color("control-button-icon-color", C.TEXT), false) })
            label?.let { row.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (icon != null) marginStart = ctx.dpi(8) }) }
            addView(row, LayoutParams(WRAP, WRAP, Gravity.CENTER))
            setOnClickListener { onClick() }
        }
        /** Hintergrund: null = control-button-background-color (disabled-color 20 %), sonst deckende Farbe. */
        fun setFill(color: Int?) {
            fill.setColor(color ?: Theme.color("control-button-background-color", HaUi.alpha(C.DISABLED, 0.2f)).let { c -> if (Color.alpha(c) == 255) HaUi.alpha(c, 0.2f) else c })
        }
    }

    // ------------------------------------------------------------------ Licht

    private enum class Main { BRIGHTNESS, COLOR_TEMP, COLOR }

    /** more-info-light: Hauptregler (Helligkeit / Farbtemperatur / Farbe), Tastengruppe, Effekt-Auswahl. */
    fun light(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val modes = p.state(id)?.attrs?.optJSONArray("supported_color_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val hasBrightness = modes.any { it != "onoff" } && modes.isNotEmpty()
        val hasTemp = "color_temp" in modes
        val hasColor = modes.any { it in setOf("hs", "xy", "rgb", "rgbw", "rgbww") }
        val hasWhite = "white" in modes
        if (!hasBrightness) { toggle(p, id, into, "mdi:lightbulb", "mdi:lightbulb-off"); effect(p, id, into); return }

        val h = bigHeight(ctx)
        val box = FrameLayout(ctx)
        into.addView(box, LinearLayout.LayoutParams(MATCH, (h * ctx.resources.displayMetrics.density).roundToInt()))
        var main = Main.BRIGHTNESS

        val bright = HaSlider(ctx) { fr -> p.callEntity("light.turn_on", id, JSONObject().put("brightness_pct", (fr * 100).roundToInt().coerceIn(1, 100))) }
            .apply { vertical = true; radiusDp = Theme.px("ha-border-radius-6xl") ?: 36f }
        val temp = HaSlider(ctx) { fr ->
            val a = p.state(id)?.attrs ?: JSONObject()
            val lo = a.optInt("min_color_temp_kelvin", 2000); val hi = a.optInt("max_color_temp_kelvin", 6500)
            p.callEntity("light.turn_on", id, JSONObject().put("color_temp_kelvin", (lo + fr * (hi - lo)).roundToInt()))
        }.apply { vertical = true; radiusDp = Theme.px("ha-border-radius-6xl") ?: 36f; gradient = intArrayOf(0xFFFFA757.toInt(), 0xFFFFE4CE.toInt(), 0xFFE6EBFF.toInt()) }
        val wheel = HsWheel(ctx) { hue, sat -> p.callEntity("light.turn_on", id, JSONObject().put("hs_color", JSONArray().put(hue).put(sat))) }
        val lp = { w: Int -> FrameLayout.LayoutParams(ctx.dpi(w), MATCH, Gravity.CENTER_HORIZONTAL) }
        box.addView(bright, lp(130)); box.addView(temp, lp(130))
        box.addView(wheel, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
        fun show() {
            bright.visibility = if (main == Main.BRIGHTNESS) View.VISIBLE else View.GONE
            temp.visibility = if (main == Main.COLOR_TEMP) View.VISIBLE else View.GONE
            wheel.visibility = if (main == Main.COLOR) View.VISIBLE else View.GONE
        }
        show()

        // ha-icon-button-group: Ein/Aus | Helligkeit, Farbe, Farbtemperatur | Weiß
        val group = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(HaUi.alpha(C.DISABLED, 0.2f)); cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-4xl)") ?: 28f) }
            setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4))
        }
        val toggles = ArrayList<Pair<View, Main>>()
        fun btn(icon: String?, swatch: IntArray?, onClick: () -> Unit): View {
            val v: View = if (icon != null) IconView(ctx, 24, false).apply { set(icon, C.TEXT, false) }
            else View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.TL_BR, swatch).apply { shape = GradientDrawable.OVAL } }
            val cell = FrameLayout(ctx).apply {
                addView(v, FrameLayout.LayoutParams(if (icon != null) WRAP else ctx.dpi(24), if (icon != null) WRAP else ctx.dpi(24), Gravity.CENTER))
                setOnClickListener { onClick() }
            }
            group.addView(cell, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
            return cell
        }
        fun sep() = group.addView(View(ctx).apply { setBackgroundColor(Theme.color("divider-color", HaUi.alpha(C.DIM, 0.3f))) },
            LinearLayout.LayoutParams(ctx.dpi(1), ctx.dpi(24)).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) })
        fun mark() { for ((v, m) in toggles) v.background = if (m == main) GradientDrawable().apply { cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-2xl)") ?: 20f); setColor(HaUi.alpha(C.TEXT, 0.15f)) } else null }
        btn("mdi:power", null) { p.toggle(id) }
        if (hasColor || hasTemp) {
            sep()
            toggles += btn("mdi:brightness-6", null) { main = Main.BRIGHTNESS; show(); mark() } to Main.BRIGHTNESS
            if (hasColor) toggles += btn(null, intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt())) { main = Main.COLOR; show(); mark() } to Main.COLOR
            if (hasTemp) toggles += btn(null, intArrayOf(0xFFFFA757.toInt(), 0xFFE6EBFF.toInt())) { main = Main.COLOR_TEMP; show(); mark() } to Main.COLOR_TEMP
        }
        if (hasWhite) { sep(); btn("mdi:file-word-box", null) { p.callEntity("light.turn_on", id, JSONObject().put("white", true)) } }
        mark()
        into.addView(FrameLayout(ctx).apply { addView(group, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_HORIZONTAL)) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(24) })

        p.bind(id) {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            bright.color = StateColor.tileColor(id, st, null)
            bright.set(if (st?.state == "on") (a.optDouble("brightness", 0.0) / 255.0).toFloat() else 0f)
            val lo = a.optDouble("min_color_temp_kelvin", 2000.0); val hi = a.optDouble("max_color_temp_kelvin", 6500.0)
            val k = a.optDouble("color_temp_kelvin", Double.NaN)
            temp.set(if (k.isNaN() || hi <= lo) 0f else ((k - lo) / (hi - lo)).toFloat())
            a.optJSONArray("hs_color")?.let { wheel.set(it.optDouble(0).toFloat(), it.optDouble(1).toFloat()) }
            val off = st?.state == "unavailable"
            bright.isEnabled = !off; temp.isEnabled = !off; wheel.isEnabled = !off
        }
        effect(p, id, into)
    }


    // ------------------------------------------------------------------ Medien

    private const val F_PAUSE = 1; private const val F_SEEK = 2; private const val F_VOLUME_SET = 4; private const val F_VOLUME_MUTE = 8
    private const val F_PREV = 16; private const val F_NEXT = 32; private const val F_ON = 128; private const val F_OFF = 256
    private const val F_VOLUME_STEP = 1024; private const val F_SOURCE = 2048; private const val F_STOP = 4096; private const val F_PLAY = 16384
    private const val F_SHUFFLE = 32768; private const val F_SOUND_MODE = 65536; private const val F_REPEAT = 262144

    /**
     * more-info-media_player: Cover (240, spielt 320; Höhe 320), Titel 20 fett / Interpret 16, Fortschritt mit Zeiten,
     * Steuerung (Wiederholen, Zurück, Wiedergabe 56 hoch, Weiter, Zufall), Lautstärke mit Stumm, runde Tasten
     * (Quelle, Klangmodus, Ein/Aus). Abstand 24.
     */
    fun media(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        MediaExtras.prefetch(p, id)   // Medienbrowser und Lautsprecher-Liste vorladen
        // ab 2.52b5 (#39): kleine Bildschirme – Albumcover und Abstände kleiner (Box 320 → bis 45 % der Höhe)
        val small = smallScreen(ctx)
        val artScale = if (small) (ctx.resources.displayMetrics.heightPixels / ctx.resources.displayMetrics.density * 0.45f / 320f).coerceIn(0.4f, 1f) else 1f
        fun art(dp: Int) = ctx.dpi((dp * artScale).roundToInt())
        val gap = ctx.dpi(if (small) 12 else 24)
        val lp = { LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap } }
        val cover = android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(Theme.len("var(--ha-border-radius-sm)") ?: 4f)) } } }
        val empty = IconView(ctx, 64, false)
        val coverBox = FrameLayout(ctx).apply {
            addView(cover, FrameLayout.LayoutParams(art(240), art(240), Gravity.CENTER))
            addView(empty, FrameLayout.LayoutParams(art(240), art(240), Gravity.CENTER).apply { })
        }
        into.addView(coverBox, LinearLayout.LayoutParams(MATCH, art(320)))
        val title = android.widget.TextView(ctx).apply { haFont("xl", 20f); setTextColor(C.TEXT); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        val artist = android.widget.TextView(ctx).apply { haFont("l", 16f); setTextColor(C.DIM); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END }
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(8), ctx.dpi(8), 0, ctx.dpi(8)); addView(title); addView(artist) }
        into.addView(info, LinearLayout.LayoutParams(MATCH, WRAP))
        // Fortschritt
        val pos = HaSlider(ctx) { fr -> val d = p.state(id)?.attrs?.optDouble("media_duration", 0.0) ?: 0.0
            if (d > 0) p.callEntity("media_player.media_seek", id, JSONObject().put("seek_position", (fr * d).roundToInt())) }.apply { radiusDp = 4f }
        val tStart = android.widget.TextView(ctx).apply { setTextColor(C.DIM); haFont("s", 12f) }
        val tEnd = android.widget.TextView(ctx).apply { setTextColor(C.DIM); haFont("s", 12f) }
        val posBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(pos, LinearLayout.LayoutParams(MATCH, ctx.dpi(8)).apply { topMargin = ctx.dpi(8) })
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; addView(tStart, LinearLayout.LayoutParams(0, WRAP, 1f)); addView(tEnd) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) }) }
        into.addView(posBox, lp())
        // Steuerung
        val controls = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun iconBtn(sizeDp: Int, iconDp: Int, onClick: () -> Unit) = IconView(ctx, iconDp, false).apply {
            gravity = Gravity.CENTER; setOnClickListener { onClick() }; layoutParams = LinearLayout.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp)) }
        val repeat = iconBtn(48, 24) { val r = p.state(id)?.attrs?.optString("repeat") ?: "off"
            p.callEntity("media_player.repeat_set", id, JSONObject().put("repeat", when (r) { "off" -> "all"; "all" -> "one"; else -> "off" })) }
        val prev = iconBtn(48, 24) { p.callEntity("media_player.media_previous_track", id) }
        val play = IconView(ctx, 24, false).apply { gravity = Gravity.CENTER
            setOnClickListener { p.callEntity("media_player.media_play_pause", id) } }
        val next = iconBtn(48, 24) { p.callEntity("media_player.media_next_track", id) }
        val shuffle = iconBtn(48, 24) { p.callEntity("media_player.shuffle_set", id, JSONObject().put("shuffle", !(p.state(id)?.attrs?.optBoolean("shuffle") ?: false))) }
        controls.addView(repeat); controls.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)); controls.addView(prev)
        controls.addView(play, LinearLayout.LayoutParams(ctx.dpi(96), ctx.dpi(56)).apply { marginStart = ctx.dpi(16); marginEnd = ctx.dpi(16) })
        controls.addView(next); controls.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)); controls.addView(shuffle)
        into.addView(controls, lp())
        // Lautstärke
        val mute = iconBtn(32, 16) { p.callEntity("media_player.volume_mute", id, JSONObject().put("is_volume_muted", !(p.state(id)?.attrs?.optBoolean("is_volume_muted") ?: false))) }
        val vol = HaSlider(ctx) { fr -> p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", (fr * 100).roundToInt() / 100.0)) }.apply { radiusDp = 4f }
        val volRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
            addView(mute); addView(vol, LinearLayout.LayoutParams(0, ctx.dpi(8), 1f).apply { marginStart = ctx.dpi(12) }) }
        into.addView(volRow, lp())
        // runde Tasten
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun round(icon: String, onClick: () -> Unit) = IconView(ctx, 24, false).apply {
            set(icon, Theme.color("ha-color-on-neutral-quiet", C.DIM), false); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Theme.color("ha-color-fill-neutral-quiet-resting", HaUi.alpha(C.DISABLED, 0.2f))) }
            setOnClickListener { onClick() } }
        fun pick(title: String, listAttr: String, curAttr: String, svc: String, key: String) {
            val a = p.state(id)?.attrs ?: return
            val list = a.optJSONArray(listAttr)?.let { j -> (0 until j.length()).map { j.optString(it) } } ?: return
            val cur = list.indexOf(a.optString(curAttr))
            HaUi.choose(ctx, title, list.map { Registry.translateAttr(id, curAttr, it) ?: it }, list.map { null }, cur) { i ->
                p.callEntity("media_player.$svc", id, JSONObject().put(key, list[i])) }
        }
        val sf0 = p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0
        val roundLp = { LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) } }
        // wie more-info-media_player: Medien durchsuchen, Lautsprecher (Gruppieren), Quelle, Klangmodus, Ein, Aus
        if (sf0 and MediaExtras.F_BROWSE_MEDIA != 0) row.addView(round("mdi:play-box-multiple") { MediaExtras.browse(p, id) }, roundLp())
        if (sf0 and MediaExtras.F_GROUPING != 0 && p.state(id)?.state != "unavailable") row.addView(round("mdi:speaker-multiple") { MediaExtras.group(p, id) }, roundLp())
        if (sf0 and F_SOURCE != 0) row.addView(round("mdi:login-variant") { pick(I18n.s(R.string.source), "source_list", "source", "select_source", "source") }, roundLp())
        if (sf0 and F_SOUND_MODE != 0) row.addView(round("mdi:music-note") { pick(I18n.s(R.string.sound_mode), "sound_mode_list", "sound_mode", "select_sound_mode", "sound_mode") }, roundLp())
        if (sf0 and F_ON != 0) row.addView(round("mdi:power-on") { p.callEntity("media_player.turn_on", id) }, roundLp())
        if (sf0 and F_OFF != 0) row.addView(round("mdi:power-off") { p.callEntity("media_player.turn_off", id) }, roundLp())
        if (row.childCount > 0) into.addView(row, lp())

        val tick = object : Runnable { override fun run() { update(); if (posBox.isAttachedToWindow) posBox.postDelayed(this, 1000) } 
            fun update() {
                val st = p.state(id) ?: return
                val a = st.attrs
                val d = a.optDouble("media_duration", 0.0)
                var at = a.optDouble("media_position", 0.0)
                if (st.state == "playing") a.optString("media_position_updated_at").takeIf { it.isNotEmpty() }?.let { u ->
                    try { at += (System.currentTimeMillis() - java.time.OffsetDateTime.parse(u).toInstant().toEpochMilli()) / 1000.0 } catch (e: Exception) {} }
                at = at.coerceIn(0.0, if (d > 0) d else 0.0)
                pos.set(if (d > 0) (at / d).toFloat() else 0f)
                tStart.text = fmtTime(at); tEnd.text = fmtTime(d)
            } }
        posBox.post(tick)
        p.bind(id) {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            val sf = a.optInt("supported_features", 0)
            val playing = st?.state == "playing"
            val pic = Ha.str(a, "entity_picture_local").ifEmpty { Ha.str(a, "entity_picture") }
            val sz = art(if (playing) 320 else 240).coerceAtMost(ctx.resources.displayMetrics.widthPixels - ctx.dpi(48))
            (cover.layoutParams as FrameLayout.LayoutParams).apply { width = sz; height = sz }; cover.requestLayout()
            if (pic.isNotEmpty() && st?.state != "unavailable") { cover.visibility = View.VISIBLE; empty.visibility = View.GONE; Images.load(pic, cover, sz) }
            else { cover.visibility = View.GONE; empty.visibility = View.VISIBLE; empty.set("mdi:music", C.DIM, false)
                empty.background = GradientDrawable().apply { setColor(Theme.color("secondary-background-color", HaUi.alpha(C.DIM, 0.2f))); cornerRadius = ctx.dpf(4f) } }
            val t = a.optString("media_title").takeUnless { a.isNull("media_title") }.orEmpty()
            val ar = listOf("media_artist", "media_album_artist", "media_series_title").firstNotNullOfOrNull { k -> a.optString(k).takeIf { it.isNotEmpty() && !a.isNull(k) } }.orEmpty()
            title.text = t; title.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
            artist.text = ar; artist.visibility = if (ar.isEmpty()) View.GONE else View.VISIBLE
            info.visibility = if (t.isEmpty() && ar.isEmpty()) View.GONE else View.VISIBLE
            posBox.visibility = if (a.optDouble("media_duration", 0.0) > 0) View.VISIBLE else View.GONE
            pos.isEnabled = sf and F_SEEK != 0
            val c = C.TEXT
            repeat.visibility = if (sf and F_REPEAT != 0) View.VISIBLE else View.INVISIBLE
            repeat.set(when (a.optString("repeat")) { "one" -> "mdi:repeat-once"; "all" -> "mdi:repeat"; else -> "mdi:repeat-off" }, c, false)
            prev.visibility = if (sf and F_PREV != 0) View.VISIBLE else View.INVISIBLE; prev.set("mdi:skip-previous", c, false)
            next.visibility = if (sf and F_NEXT != 0) View.VISIBLE else View.INVISIBLE; next.set("mdi:skip-next", c, false)
            shuffle.visibility = if (sf and F_SHUFFLE != 0) View.VISIBLE else View.INVISIBLE
            shuffle.set(if (a.optBoolean("shuffle")) "mdi:shuffle" else "mdi:shuffle-disabled", c, false)
            val canPlay = sf and (F_PLAY or F_PAUSE or F_STOP) != 0
            play.visibility = if (canPlay) View.VISIBLE else View.GONE
            play.set(if (playing) (if (sf and F_PAUSE != 0) "mdi:pause" else "mdi:stop") else "mdi:play", Theme.color("text-primary-color", Color.WHITE), false)
            play.background = GradientDrawable().apply { cornerRadius = ctx.dpf(28f); setColor(C.PRIMARY) }
            val volOk = (sf and (F_VOLUME_SET or F_VOLUME_STEP) != 0) && st?.state !in setOf("off", "unavailable", "standby")
            volRow.visibility = if (volOk) View.VISIBLE else View.GONE
            mute.visibility = if (sf and F_VOLUME_MUTE != 0) View.VISIBLE else View.GONE
            mute.set(if (a.optBoolean("is_volume_muted")) "mdi:volume-off" else "mdi:volume-high", c, false)
            vol.color = C.PRIMARY; vol.set(a.optDouble("volume_level", 0.0).toFloat())
            tick.update()
        }
    }

    private fun fmtTime(s: Double): String {
        val t = s.toLong(); val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
    }

    /** Effekt-Auswahl (ha-control-select-menu, 120…160 breit). */
    private fun effect(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        if (p.state(id)?.attrs?.optJSONArray("effect_list") == null) return
        val v = Features.create(JSONObject().put("type", "light-effect"), id, p, p.scope) ?: return
        into.addView(FrameLayout(ctx).apply { addView(v, FrameLayout.LayoutParams(ctx.dpi(160), ctx.dpi(56), Gravity.CENTER_HORIZONTAL)) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(16) })
    }

    /** Farbkreis wie ha-hs-color-picker: Farbton im Kreis, Sättigung nach außen, Griff als Ring. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    class HsWheel(ctx: Context, private val onPick: (Float, Float) -> Unit) : View(ctx) {
        private var hue = 0f; private var sat = 0f
        private var dragging = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        fun set(h: Float, s: Float) { if (!dragging) { hue = h; sat = s; invalidate() } }

        private fun radius() = minOf(width, height) / 2f - context.dpf(8f)

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = radius()
            val hues = IntArray(13) { Color.HSVToColor(floatArrayOf((it * 30f) % 360f, 1f, 1f)) }
            p.shader = SweepGradient(cx, cy, hues, null); c.drawCircle(cx, cy, r, p)
            p.shader = RadialGradient(cx, cy, r, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP); c.drawCircle(cx, cy, r, p)
            p.shader = null
            val a = Math.toRadians(hue.toDouble()); val d = r * sat / 100f
            val x = cx + (cos(a) * d).toFloat(); val y = cy + (sin(a) * d).toFloat()
            p.style = Paint.Style.FILL; p.color = Color.HSVToColor(floatArrayOf(hue, sat / 100f, 1f)); c.drawCircle(x, y, context.dpf(14f), p)
            p.style = Paint.Style.STROKE; p.strokeWidth = context.dpf(3f); p.color = Color.WHITE; c.drawCircle(x, y, context.dpf(14f), p)
            p.style = Paint.Style.FILL
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!isEnabled) return false
            val dx = e.x - width / 2f; val dy = e.y - height / 2f
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dragging = true; parent.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_UP -> { dragging = false; onPick(hue, sat) ; return true }
                MotionEvent.ACTION_CANCEL -> { dragging = false; return true }
            }
            hue = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 360) % 360).toFloat()
            sat = (hypot(dx, dy) / radius() * 100f).coerceIn(0f, 100f)
            invalidate()
            return true
        }
    }
}
