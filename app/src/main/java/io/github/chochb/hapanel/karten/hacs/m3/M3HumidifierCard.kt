package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * m3-humidifier-card (src/m3-humidifier-card.ts): (Ent-)Feuchter. Kopf mit Ist-Wert 26/700 rechts („aktuell“ 10),
 * Blöcke slider/modes/fan/chips (layout). Wellen-Schieber 44 (Strich 11, Amplitude 3,2 nur beim Arbeiten, Lücke 12,
 * Griff 5×26). Modus-Pillen 50/25 (aktiv 15, Tönung 8), Aus-Pille vorn; ohne Modi Aus/An. Lüfter-Pillen 44/22 (aktiv 13,
 * Balken 8/11/14). Chips 32 (Tank, Schalter, Sensoren). Auch switch/number/select-Geräte (target_entity, mode_entity …).
 */
object M3HumidifierCard : CardType {
    override val types = setOf("custom:m3-humidifier-card")
    override val specs = mapOf("custom:m3-humidifier-card" to """{"keys": ["accent_color", "action_entity", "active_fill", "animation", "card_background", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "controls", "corners", "current_entity", "default_collapsed", "detail_mode", "device_kind", "entity", "fan_entity", "fan_steps", "fold_when_idle", "glass_background", "humidity_step", "icon", "layout", "max_humidity", "min_humidity", "mode_entity", "mode_style", "modes", "name", "radius", "scroll_duration", "scroll_on_expand", "secondary_text_color", "sensors", "shape_by_state", "tank_entity", "tank_full", "tank_style", "tank_warn", "target_entity", "text_color", "wave_style"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val MODE_COLORS = mapOf("off" to M3.OFF, "normal" to M3.COOL, "comfort" to M3.COOL, "auto" to M3.DRY_AUTO, "boost" to M3.SOLAR,
        "turbo" to M3.SOLAR, "max" to M3.SOLAR, "sleep" to M3.GRID, "night" to M3.GRID, "baby" to M3.LIGHT, "eco" to M3.OK, "home" to M3.HOME, "away" to M3.FAN)
    private val PALETTE = listOf(M3.COOL, M3.DRY_AUTO, M3.SOLAR, M3.GRID, M3.LIGHT, M3.MEDIA, M3.COVER)

    fun prettify(s: String): String = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** Wellen-Schieber: aktive Welle bis zum Wert, Lücke, Spur, Griff 5×26. */
    @SuppressLint("ViewConstructor")
    class WaveSlider(ctx: Context, val onValue: (Float, Boolean) -> Unit) : View(ctx) {
        var accent = M3.COOL; var track = 0x38888888; var handle = C.TEXT; var enabled2 = true
        var frac = 0f; private var amp = 0f; private var targetAmp = 0f; private var phase = 0f
        private var dragging = false; private var decided = false; private var downX = 0f; private var downY = 0f
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path(); private val rect = RectF()
        fun set(f: Float, working: Boolean) { if (!dragging) frac = f.coerceIn(0f, 1f); targetAmp = if (working) 3.2f else 0f; invalidate() }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dpi(44))
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val w = width.toFloat(); val mid = height / 2f
            pnt.strokeWidth = 11 * d
            val hw = 5 * d
            val hx = hw / 2 + frac * max(0f, w - hw)
            val activeEnd = max(0f, hx - 6 * d - hw / 2); val trackStart = min(w, hx + 6 * d + hw / 2)
            if (activeEnd > d) {
                pnt.color = accent; path.reset()
                val a = amp * d; val wl = 24 * d
                var x = 0f; path.moveTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase))
                while (x < activeEnd) { x = min(activeEnd, x + 2f); path.lineTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase)) }
                c.drawPath(path, pnt)
            }
            if (trackStart < w - d) { pnt.color = track; c.drawLine(trackStart, mid, w, mid, pnt) }
            fillP.color = handle; rect.set(hx - hw / 2, mid - 13 * d, hx + hw / 2, mid + 13 * d); c.drawRoundRect(rect, 2.5f * d, 2.5f * d, fillP)
            val easing = abs(amp - targetAmp) > 0.01f
            if (easing) amp += (targetAmp - amp) * 0.12f else amp = targetAmp
            val waving = targetAmp > 0f && isShown
            if (waving) phase = IdleAnim.wavePhase(0.1f)
            // ab 3.4.12b5: laufende Welle im Takt statt jedes vsync
            if (easing) IdleAnim.redraw(this) else if (waving) IdleAnim.loop(this)
        }
        private fun move(x: Float) { frac = (x / max(1, width)).coerceIn(0f, 1f); onValue(frac, false); invalidate() }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!enabled2) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; decided = false; return true }
                MotionEvent.ACTION_MOVE -> {
                    if (!decided) {
                        val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                        if (dx < slop && dy < slop) return true
                        decided = true
                        if (dy > dx) { parent?.requestDisallowInterceptTouchEvent(false); return false }
                        dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) move(e.x)
                }
                MotionEvent.ACTION_UP -> { if (!decided || dragging) { move(e.x); onValue(frac, true) }; dragging = false; invalidate() }
                MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate() }
            }
            return true
        }
    }

    private class Mode(val mode: String, val name: String, val icon: String, val color: Int, val isOff: Boolean, val isOn: Boolean, val active: Boolean)
    private class Step(val name: String, val bars: Int, val active: Boolean, val apply: () -> Unit)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val eid = M3.str(card, "entity") ?: return f
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        var dragValue: Double? = null
        var lastSent = 0L
        val settle = Runnable { dragValue = null }

        fun st(id: String?) = id?.let { p.state(it) }
        fun num(id: String?, attr: String? = null): Double? { val s = st(id) ?: return null
            val raw = if (attr != null) s.attrs.opt(attr) else s.state
            return (raw as? Number)?.toDouble() ?: raw?.toString()?.toDoubleOrNull() }
        fun call(domain: String, svc: String, data: JSONObject, id: String) = p.call("$domain.$svc", JSONObject().put("entity_id", id), data)

        lateinit var render: () -> Unit
        render = render@{
            f.removeAllViews()
            val main = st(eid)
            if (main == null) { f.add(M3.text(ctx, 13f, 400, sec).apply { text = eid }); return@render }
            val unavailable = main.state == "unavailable" || main.state == "unknown"
            val isOn = main.state != "off" && !unavailable
            val kind = M3.str(card, "device_kind") ?: if (main.attrs.optString("device_class") == "dehumidifier") "dehumidifier" else "humidifier"
            val current = M3.str(card, "current_entity")?.let { num(it) } ?: num(eid, "current_humidity")
            val targetRaw = M3.str(card, "target_entity")?.let { num(it) } ?: num(eid, "humidity")
            val src = M3.str(card, "target_entity")?.let { st(it) } ?: main
            var lo = if (card.has("min_humidity")) card.optDouble("min_humidity") else (src.attrs.opt("min_humidity") as? Number ?: src.attrs.opt("min") as? Number)?.toDouble() ?: 30.0
            var hi = if (card.has("max_humidity")) card.optDouble("max_humidity") else (src.attrs.opt("max_humidity") as? Number ?: src.attrs.opt("max") as? Number)?.toDouble() ?: 80.0
            if (hi <= lo) { lo = 30.0; hi = 80.0 }
            val actRaw = (M3.str(card, "action_entity")?.let { st(it)?.state } ?: main.attrs.optString("action")).lowercase()
            val action = when {
                actRaw in setOf("drying", "humidifying", "idle", "off") -> actRaw
                !isOn -> "off"
                current == null || targetRaw == null -> "idle"
                abs(current - targetRaw) < 1 -> "idle"
                current > targetRaw -> "drying"; else -> "humidifying" }
            // Modi
            val selectSt = M3.str(card, "mode_entity")?.let { st(it) }
            val declared = M3.objs(card.optJSONArray("modes")).filter { !it.optBoolean("hidden") }
            val available: List<String> = declared.takeIf { card.has("modes") }?.mapNotNull { M3.str(it, "mode") }
                ?: selectSt?.attrs?.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                ?: main.attrs.optJSONArray("available_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            fun modeIcon(k: String) = when { "auto" in k -> "mdi:auto-mode"; "boost" in k || "turbo" in k || "max" in k -> "mdi:rocket-launch-outline"
                "sleep" in k || "night" in k -> "mdi:weather-night"; "baby" in k -> "mdi:baby-carriage"; "eco" in k -> "mdi:leaf"; "away" in k -> "mdi:home-export-outline"
                else -> if (kind == "dehumidifier") "mdi:water-off-outline" else "mdi:water-outline" }
            val offMode = Mode("__off__", M3.t(ctx, "humidifier_off"), "mdi:power", M3.OFF, true, false, !isOn)
            val modes: List<Mode> = if (available.isEmpty()) listOf(offMode, Mode("__on__", M3.t(ctx, "humidifier_on"), "mdi:water-percent", M3.COOL, false, true, isOn))
            else {
                val cur = selectSt?.state ?: main.attrs.optString("mode")
                val byMode = declared.associateBy { M3.str(it, "mode") }
                var pi = 0
                listOf(offMode) + available.map { raw -> val c = byMode[raw]; val k = raw.lowercase()
                    Mode(raw, c?.let { M3.str(it, "name") } ?: prettify(raw), c?.let { M3.str(it, "icon") } ?: modeIcon(k),
                        c?.let { M3.color(it.opt("color")) } ?: MODE_COLORS[k] ?: PALETTE[pi++ % PALETTE.size], false, false, isOn && cur == raw) }
            }
            val accent = M3.color(card.opt("accent_color")) ?: modes.firstOrNull { it.active && !it.isOff }?.color ?: M3.COOL
            val target = dragValue ?: targetRaw
            val narrow = f.width in 1 until ctx.dpi(320)

            // Kopf
            val header = M3Header(ctx)
            val sub = if (unavailable) M3.t(ctx, "humidifier_unavailable") else {
                val a = M3.t(ctx, "humidifier_action_$action")
                if (target == null) a else "$a · ${M3.t(ctx, "humidifier_target_short", "n" to target.roundToInt())}" }
            header.bind(M3.str(card, "icon") ?: if (kind == "dehumidifier") "mdi:air-humidifier-off" else "mdi:air-humidifier", accent, 20f,
                M3.str(card, "name") ?: main.attrs.optString("friendly_name").ifEmpty { eid }, sub)
            if (current != null) header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                addView(M3.text(ctx, 26f, 700, accent).apply { includeFontPadding = false
                    text = SpannableStringBuilder("${current.roundToInt()}").apply { val s = length; append("%"); setSpan(AbsoluteSizeSpan(13, true), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } })
                addView(M3.text(ctx, 10f, 400, sec).apply { text = M3.t(ctx, "humidifier_current"); alpha = 0.5f }) })
            f.add(header)
            val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; alpha = if (unavailable) 0.4f else 1f }
            fun gapLp() = M3.lp().apply { if (body.childCount > 0) topMargin = ctx.dpi(12) }
            fun label(t: String) = M3.text(ctx, 11f, 400, sec).apply { text = t; alpha = 0.5f }

            // Tank
            val tankId = M3.str(card, "tank_entity"); val tankSt = st(tankId)
            val tank: Pair<Double?, Boolean>? = if (tankId == null || tankSt == null || tankSt.state == "unavailable" || tankSt.state == "unknown") null
                else if (tankId.startsWith("binary_sensor.") || tankSt.state == "on" || tankSt.state == "off") null to (tankSt.state == "on")
                else num(tankId)?.let { it to (it >= card.optDouble("tank_full", 95.0)) }
            if (tank?.second == true) body.addView(M3.text(ctx, 11f, 400, sec).apply { text = M3.t(ctx, "humidifier_tank_hint"); alpha = 0.7f }, gapLp())

            val layout = card.optJSONArray("layout")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.takeIf { it.isNotEmpty() } ?: listOf("slider", "modes", "fan", "chips")
            for (block in layout) when (block) {
                "slider" -> if (target != null) {
                    val blk = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    val valueTv = M3.text(ctx, 13f, 700, accent).apply { text = "${target.roundToInt()} %" }
                    blk.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
                        addView(label(M3.t(ctx, "humidifier_target")), LinearLayout.LayoutParams(0, -2, 1f)); addView(valueTv) })
                    val step = if (card.has("humidity_step")) card.optDouble("humidity_step") else 1.0
                    fun valOf(fr: Float) = min(hi, max(lo, Math.round((lo + fr * (hi - lo)) / step) * step))
                    fun send(v: Double) { val tId = M3.str(card, "target_entity")
                        if (tId != null) { val dm = tId.substringBefore('.'); if (dm == "number" || dm == "input_number") call(dm, "set_value", JSONObject().put("value", v), tId) else call("humidifier", "set_humidity", JSONObject().put("humidity", v), tId) }
                        else call("humidifier", "set_humidity", JSONObject().put("humidity", v), eid) }
                    val ws = WaveSlider(ctx) { fr, done -> val v = valOf(fr); dragValue = v; valueTv.text = "${v.roundToInt()} %"
                        val now = System.currentTimeMillis()
                        if (done || now - lastSent > 200) { lastSent = now; send(v) }
                        if (done) { f.removeCallbacks(settle); f.postDelayed(settle, 500) } }
                    ws.accent = accent; ws.track = HaUi.alpha(sec, 0.22f); ws.handle = C.TEXT; ws.enabled2 = !unavailable
                    val working = !unavailable && (action == "drying" || action == "humidifying") && card.optString("animation") != "off" &&
                        card.optString("wave_style", "wavy") != "flat" // wave_style (m3-cards 2.19): flat = gerade Linie wie bei der Lichtkarte
                    ws.set(((target - lo) / (hi - lo)).toFloat(), working)
                    blk.addView(ws, M3.lp().apply { topMargin = ctx.dpi(8) })
                    body.addView(blk, gapLp())
                }
                "modes" -> if (modes.size > 1) {
                    val blk = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    blk.addView(label(M3.t(ctx, "humidifier_mode")))
                    val style = if (card.optString("mode_style") == "dropdown" || modes.size > 5) "dropdown" else if (narrow) "icon_only" else card.optString("mode_style", "icon_label")
                    fun select(m: Mode) {
                        if (unavailable) return
                        val dm = eid.substringBefore('.')
                        if (m.isOff) { call(dm, "turn_off", JSONObject(), eid); return }
                        if (!isOn) call(dm, "turn_on", JSONObject(), eid)
                        if (m.isOn) return
                        val me = M3.str(card, "mode_entity")
                        if (me != null) call(me.substringBefore('.'), "select_option", JSONObject().put("option", m.mode), me)
                        else call("humidifier", "set_mode", JSONObject().put("mode", m.mode), eid)
                    }
                    if (style == "dropdown") {
                        val act = modes.firstOrNull { it.active }
                        blk.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            background = M3.rounded(HaUi.alpha(sec, 0.08f), 14f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                            addView(M3.text(ctx, 13f, 400).apply { text = act?.name ?: "" }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(IconView(ctx, 18, false).apply { set("mdi:menu-down", sec, false) })
                            setOnClickListener { v -> android.widget.PopupMenu(ctx, v).apply { modes.forEachIndexed { i, m -> menu.add(0, i, i, m.name) }
                                setOnMenuItemClickListener { select(modes[it.itemId]); true } }.show() } },
                            LinearLayout.LayoutParams(-1, ctx.dpi(40)).apply { topMargin = ctx.dpi(8) })
                    } else {
                        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                        modes.forEachIndexed { i, m ->
                            val bg = if (m.active) M3.fill(m.color) else M3.tint(m.color, 8f)
                            val fg = if (m.active) M3.on(M3.fill(m.color)) else C.TEXT
                            row.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                                background = M3.rounded(bg, if (m.active) 15f else 25f, ctx)
                                addView(IconView(ctx, 16, false).apply { set(m.icon, fg, false) })
                                if (style != "icon_only") addView(M3.text(ctx, 9f, 600, fg).apply { text = m.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0) },
                                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(2) })
                                setOnClickListener { select(m) } }, LinearLayout.LayoutParams(0, ctx.dpi(50), 1f).apply { if (i > 0) marginStart = ctx.dpi(6) })
                        }
                        blk.addView(row, M3.lp().apply { topMargin = ctx.dpi(8) })
                    }
                    body.addView(blk, gapLp())
                }
                "fan" -> {
                    val fanId = M3.str(card, "fan_entity"); val fs = st(fanId)
                    if (fanId != null && fs != null) {
                        val dm = fanId.substringBefore('.')
                        val isSel = dm == "select" || dm == "input_select"
                        val presets = fs.attrs.optJSONArray("preset_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                        val options = fs.attrs.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                        val curPreset = fs.attrs.optString("preset_mode"); val curPct = (fs.attrs.opt("percentage") as? Number)?.toInt()
                        val fanOn = fs.state == "on"
                        fun bars(i: Int, total: Int) = if (i == 0) 0 else min(3, max(1, (i.toDouble() / max(1, total - 1) * 3).roundToInt()))
                        fun applyStep(s: JSONObject) { when {
                            s.has("option") -> call(if (isSel) dm else "select", "select_option", JSONObject().put("option", s.optString("option")), fanId)
                            s.has("preset") -> call(dm, "turn_on", JSONObject().put("preset_mode", s.optString("preset")), fanId)
                            s.has("percentage") -> call(dm, "set_percentage", JSONObject().put("percentage", s.optInt("percentage")), fanId)
                            else -> call(dm, "turn_off", JSONObject(), fanId) } }
                        val decl = M3.objs(card.optJSONArray("fan_steps"))
                        val steps: List<Step> = when {
                            decl.isNotEmpty() -> decl.mapIndexed { i, s -> Step(M3.str(s, "name") ?: prettify(M3.str(s, "preset") ?: M3.str(s, "option") ?: s.opt("percentage")?.toString() ?: "$i"), bars(i, decl.size),
                                when { s.has("option") -> fs.state == s.optString("option"); s.has("preset") -> fanOn && curPreset == s.optString("preset")
                                    s.has("percentage") -> if (s.optInt("percentage") == 0) !fanOn || curPct == 0 else fanOn && curPct == s.optInt("percentage"); else -> !fanOn }) { applyStep(s) } }
                            isSel && options.isNotEmpty() -> options.mapIndexed { i, o -> Step(prettify(o), bars(i, options.size), fs.state == o) { call(dm, "select_option", JSONObject().put("option", o), fanId) } }
                            presets.isNotEmpty() -> listOf(Step(M3.t(ctx, "humidifier_off"), 0, !fanOn) { applyStep(JSONObject()) }) +
                                presets.mapIndexed { i, pr -> Step(prettify(pr), bars(i + 1, presets.size + 1), fanOn && curPreset == pr) { applyStep(JSONObject().put("preset", pr)) } }
                            else -> { val pcts = listOf(0, 33, 66, 100); val keys = listOf("humidifier_off", "humidifier_fan_low", "humidifier_fan_medium", "humidifier_fan_high")
                                val near = curPct?.let { c -> pcts.minByOrNull { abs(it - c) } }
                                pcts.mapIndexed { i, pc -> Step(M3.t(ctx, keys[i]), i, if (i == 0) !fanOn || curPct == 0 else fanOn && near == pc) { applyStep(JSONObject().put("percentage", pc)) } } }
                        }
                        if (steps.isNotEmpty()) {
                            val blk = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                            blk.addView(label(M3.t(ctx, "humidifier_fan")))
                            val row: ViewGroup = if (narrow) FlowRow(ctx).apply { align = -1 } else LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                            steps.forEachIndexed { i, s ->
                                val bg = if (s.active) M3.tint(accent, 28f) else HaUi.alpha(sec, 0.08f)
                                val fg = if (s.active) accent else C.TEXT
                                val pill = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                                    background = M3.rounded(bg, if (s.active) 13f else 22f, ctx); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
                                    val bl = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
                                    listOf(8, 11, 14).forEachIndexed { bi, h -> bl.addView(View(ctx).apply {
                                        background = M3.rounded(if (bi < s.bars) (if (s.active) accent else HaUi.alpha(sec, 0.65f)) else HaUi.alpha(sec, 0.3f), 1.5f, ctx) },
                                        LinearLayout.LayoutParams(ctx.dpi(3), ctx.dpi(h)).apply { if (bi > 0) marginStart = ctx.dpi(2) }) }
                                    addView(bl, LinearLayout.LayoutParams(-2, ctx.dpi(14)))
                                    addView(M3.text(ctx, 10f, 600, fg).apply { text = s.name; maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                                    setOnClickListener { if (!unavailable) s.apply() } }
                                if (row is LinearLayout) row.addView(pill, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f).apply { if (i > 0) marginStart = ctx.dpi(6) })
                                else row.addView(pill, ViewGroup.LayoutParams(-2, ctx.dpi(44)))
                            }
                            blk.addView(row, M3.lp().apply { topMargin = ctx.dpi(8) })
                            body.addView(blk, gapLp())
                        }
                    }
                }
                "chips" -> {
                    val row = FlowRow(ctx).apply { align = -1 }
                    fun chip(icon: String?, text: String, bg: Int, fg: Int, r: Float, tap: (() -> Unit)?) = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(bg, r, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                        icon?.let { addView(IconView(ctx, 16, false).apply { set(it, fg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(6) }) }
                        addView(M3.text(ctx, 12f, 600, fg).apply { this.text = text; maxLines = 1 })
                        tap?.let { t -> setOnClickListener { if (!unavailable) t() } } }
                    if (tank != null && card.optString("tank_style") != "bar" && (tank.first != null || tank.second)) {
                        val warn = card.optDouble("tank_warn", 70.0)
                        val col = if (tank.second) 0xFFE57368.toInt() else if ((tank.first ?: -1.0) >= warn) 0xFFF0A24A.toInt() else null
                        val bg = col?.let { M3.tint(it, 16f) } ?: HaUi.alpha(sec, 0.08f)
                        row.addView(chip("mdi:cup-water", if (tank.second) M3.t(ctx, "humidifier_tank_full") else M3.t(ctx, "humidifier_tank", "n" to (tank.first ?: 0.0).roundToInt()),
                            bg, col?.let { M3.ink(it, bg, 3.0) } ?: sec, 16f, null), ViewGroup.LayoutParams(-2, ctx.dpi(32)))
                    }
                    for (c in M3.objs(card.optJSONArray("controls"))) { val id = M3.str(c, "entity") ?: continue; val cs = st(id) ?: continue
                        val on = cs.state == "on" || cs.state == "true"; val col = M3.color(c.opt("color")) ?: accent
                        val tint = M3.tint(col, 10f); val bg = if (on) M3.fill(col) else tint; val fg = if (on) M3.on(bg) else M3.ink(col, tint, 3.0)
                        row.addView(chip(M3.str(c, "icon"), M3.str(c, "name") ?: cs.attrs.optString("friendly_name").ifEmpty { id }, bg, fg, if (on) 10f else 16f) {
                            val dm = id.substringBefore('.')
                            when (dm) { "switch", "input_boolean", "fan", "light" -> call(dm, "toggle", JSONObject(), id); "button", "input_button" -> call(dm, "press", JSONObject(), id)
                                "select", "input_select" -> call(dm, "select_next", JSONObject().put("cycle", true), id) } }, ViewGroup.LayoutParams(-2, ctx.dpi(32))) }
                    for (s in M3.objs(card.optJSONArray("sensors"))) { val id = M3.str(s, "entity") ?: continue; val ss = st(id) ?: continue
                        if (ss.state == "unavailable" || ss.state == "unknown") continue
                        val col = M3.color(s.opt("color")) ?: accent; val tint = M3.tint(col, 10f)
                        val unit = M3.unit(ss)
                        val txt = M3.str(s, "label") ?: "${M3.str(s, "name")?.let { "$it " } ?: ""}${ss.state}${if (unit.isNotEmpty()) " $unit" else ""}"
                        row.addView(chip(M3.str(s, "icon"), txt, tint, M3.ink(col, tint, 3.0), 16f, null), ViewGroup.LayoutParams(-2, ctx.dpi(32))) }
                    if (row.childCount > 0) body.addView(row, gapLp())
                }
            }
            if (body.childCount > 0) f.add(body)
        }
        val ids = listOfNotNull(eid, M3.str(card, "current_entity"), M3.str(card, "target_entity"), M3.str(card, "mode_entity"), M3.str(card, "fan_entity"),
            M3.str(card, "tank_entity"), M3.str(card, "action_entity")) + M3.objs(card.optJSONArray("controls")).mapNotNull { M3.str(it, "entity") } +
            M3.objs(card.optJSONArray("sensors")).mapNotNull { M3.str(it, "entity") }
        for (id in ids.toSet()) p.bind(id) { if (dragValue == null) render() }
        f.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or2, _ -> if ((r - l < ctx.dpi(320)) != (or2 - ol < ctx.dpi(320)) && or2 - ol > 0) f.post { render() } }
        render()
        return f
    }
}
