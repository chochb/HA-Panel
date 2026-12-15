package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * Codefeld (shared/alarm-keypad.ts): Kopf 36 mit Titel 14/700 und Schließen 36/18, Feld 52/16 mit Punkten 12,
 * Raster 3×4 Tasten 56 (Pille, gedrückt 14), Abstand 8, letzte Reihe Löschen/0/Bestätigen (gefüllt), höchstens 420 breit.
 * format text: Passwortfeld + Bestätigen.
 */
class M3Keypad(ctx: Context, private val text: Boolean, private val keyBg: Int, private val confirmFill: Int, private val errorFg: Int,
               title: String, private val labels: Map<String, String>, private val onSubmit: (String) -> Unit, private val onCancel: () -> Unit) : LinearLayout(ctx) {
    var code = ""
    private val dots = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
    private val fieldBg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f); setColor(keyBg) }
    private val err = M3.text(ctx, 13f, 600, errorFg).apply { visibility = GONE; gravity = Gravity.CENTER }
    private val edit = EditText(ctx)
    private val keys = ArrayList<M3Button>()
    var busy = false; set(v) { field = v; refresh() }

    init {
        orientation = VERTICAL
        val head = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(36)
            addView(M3.text(ctx, 14f, 700).apply { this.text = title }, LayoutParams(0, -2, 1f))
            addView(M3Button(ctx, 18f, 10f) { onCancel() }.apply { bind(keyBg, C.TEXT, "mdi:close", iconDp = 20f) }, LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(8) }) }
        addView(head, M3.lp())
        if (!text) {
            val field = FrameLayout(ctx).apply { background = fieldBg; addView(dots, FrameLayout.LayoutParams(-1, -1)) }
            addView(field, M3.lp(-1, ctx.dpi(52)).apply { topMargin = ctx.dpi(10) })
            addView(err, M3.lp().apply { topMargin = ctx.dpi(10) })
            val grid = LinearLayout(ctx).apply { orientation = VERTICAL }
            val labelsRow = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("del", "0", "ok"))
            for ((ri, r) in labelsRow.withIndex()) {
                val row = M3Segments(ctx, 56, 8)
                for (k in r) {
                    val b = M3Button(ctx, 28f, 14f) { press(k) }
                    b.tag = k; keys += b; row.add(b)
                }
                grid.addView(row, M3.lp().apply { if (ri > 0) topMargin = ctx.dpi(8) })
            }
            addView(grid, M3.lp().apply { topMargin = ctx.dpi(10) })
        } else {
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            edit.hint = labels["code"]; edit.background = fieldBg; edit.setPadding(ctx.dpi(16), 0, ctx.dpi(16), 0); edit.setTextColor(C.TEXT)
            edit.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { code = s?.toString() ?: ""; err.visibility = GONE }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
            row.addView(edit, LayoutParams(0, ctx.dpi(52), 1f))
            val ok = M3Button(ctx, 28f, 14f) { press("ok") }.apply { tag = "ok" }; keys += ok
            row.addView(ok, LayoutParams(ctx.dpi(84), ctx.dpi(56)).apply { marginStart = ctx.dpi(8) })
            addView(row, M3.lp().apply { topMargin = ctx.dpi(10) })
            addView(err, M3.lp().apply { topMargin = ctx.dpi(10) })
        }
        refresh()
    }

    override fun onMeasure(w: Int, h: Int) {
        val max = context.dpi(420); val s = MeasureSpec.getSize(w)
        super.onMeasure(if (s > max) MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY) else w, h)
    }

    private fun press(k: String) {
        if (busy) return
        when (k) { "del" -> if (code.isNotEmpty()) code = code.dropLast(1)
            "ok" -> { if (code.isEmpty() && !text) return; val c = code; code = ""; if (text) edit.setText(""); onSubmit(c) }
            else -> code += k }
        err.visibility = GONE; refresh()
    }

    fun error(msg: String) {
        code = ""; if (text) edit.setText("")
        err.text = msg; err.visibility = VISIBLE; fieldBg.setStroke(context.dpi(2), errorFg); refresh()
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 420; interpolator = LinearInterpolator()
            addUpdateListener { val t = it.animatedValue as Float; translationX = (Math.sin(t * Math.PI * 6) * (1 - t) * context.dpf(8f)).toFloat() }; start() }
    }

    private fun refresh() {
        if (!text) {
            dots.removeAllViews()
            if (code.isEmpty()) dots.addView(M3.text(context, 14f, 400, HaUi.alpha(C.TEXT, 0.7f)).apply { this.text = labels["code"] })
            else repeat(code.length) { dots.addView(M3Dot(context).apply { color = C.TEXT }, LayoutParams(context.dpi(12), context.dpi(12)).apply { if (it > 0) marginStart = context.dpi(10) }) }
            if (err.visibility == GONE) fieldBg.setStroke(context.dpi(2), Color.TRANSPARENT)
        }
        for (b in keys) {
            when (val k = b.tag as String) {
                "del" -> { b.bind(keyBg, C.TEXT, "mdi:backspace-outline", iconDp = 22f); b.isEnabled = !busy && code.isNotEmpty(); b.alpha = if (b.isEnabled) 1f else 0.45f }
                "ok" -> { b.bind(confirmFill, M3.on(confirmFill), "mdi:check", iconDp = 22f); b.isEnabled = !busy && (text || code.isNotEmpty()); b.alpha = if (b.isEnabled) 1f else 0.45f }
                else -> { b.bind(keyBg, C.TEXT, text = k); b.label.textSize = 22f; b.label.typeface = Theme.typeface(600); b.isEnabled = !busy }
            }
        }
    }
}

/**
 * m3-alarm-card (src/m3-alarm-card.ts): Kopf mit Quadrat 56/20 (Symbol 28, Tönung 18 %, Puls beim Scharfschalten),
 * Titel 18/700 + Unterzeile 13, Pille 32 (Gesichert / Countdown), Countdown-Balken 4, Modus-Gruppe 64 (außen 24, innen 8,
 * aktiv = Pille), Codefeld, offene Sensoren 32. Ausgelöst: Fläche Fehlerfarbe 22 %, Knopf „Unscharf schalten“ 52.
 */
object M3AlarmCard : CardType {
    override val types = setOf("custom:m3-alarm-card")
    override val specs = mapOf("custom:m3-alarm-card" to """{"keys": ["accent_color", "active_fill", "animation", "card_background", "card_version", "compact", "corners", "detail_mode", "detail_options", "entity", "glass_background", "modes", "name", "radius", "secondary_text_color", "sensors", "shape_by_state", "show_sensors", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    val MODES = listOf("disarmed", "armed_home", "armed_away", "armed_night", "armed_vacation", "armed_custom_bypass")
    private val FEATURE = mapOf("armed_home" to 1, "armed_away" to 2, "armed_night" to 4, "armed_custom_bypass" to 16, "armed_vacation" to 32)
    val ICONS = mapOf("disarmed" to "mdi:shield-off-outline", "armed_home" to "mdi:shield-home", "armed_away" to "mdi:shield-lock",
        "armed_night" to "mdi:shield-moon", "armed_vacation" to "mdi:shield-airplane", "armed_custom_bypass" to "mdi:shield-star")
    const val WARN = 0xFFFFA600.toInt()
    const val ERROR = 0xFFDB4437.toInt()

    fun phase(s: String?): String = when (s) { "disarmed", "arming", "pending", "triggered", "disarming" -> s
        else -> if (s != null && s.startsWith("armed_")) "armed" else "unavailable" }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = M3.str(card, "entity") ?: return null
        val f = M3Frame(p, card)
        val accent = M3.color(card.opt("accent_color")) ?: C.PRIMARY
        val neutral = HaUi.alpha(C.TEXT, 0.7f)
        val compact = M3.bool(card, "compact", false)
        var expanded = false
        var entry: String? = null     // Zielmodus der Codeeingabe
        var busy = false
        var lastPhase: String? = null
        var keypad: M3Keypad? = null

        val sqBg = GradientDrawable().apply { cornerRadius = ctx.dpf(20f) }
        val sqIcon = IconView(ctx, 28, false).apply { gravity = Gravity.CENTER }
        val squircle = FrameLayout(ctx).apply { background = sqBg; addView(sqIcon, FrameLayout.LayoutParams(-1, -1)) }
        val title = M3.text(ctx, 18f, 700); val sub = M3.text(ctx, 13f, 400, neutral)
        val pillBg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f) }
        val pillIcon = IconView(ctx, 16, false); val pillText = M3.text(ctx, 13f, 700)
        val pill = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = pillBg; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
            minimumWidth = ctx.dpi(52); addView(pillIcon); addView(pillText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(squircle, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(sub, M3.lp().apply { topMargin = ctx.dpi(2) }) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
            addView(pill, LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { marginStart = ctx.dpi(14) }) }
        val bar = M3Bar(ctx)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        f.add(header); f.add(bar, LinearLayout.LayoutParams(-1, ctx.dpi(4))); f.add(body)
        val pulse = ValueAnimator.ofFloat(0f, 1f).apply { duration = 1400; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { val s = 1f - 0.08f * Math.sin(Math.PI * (it.animatedValue as Float)).toFloat(); squircle.scaleX = s; squircle.scaleY = s } }

        lateinit var render: () -> Unit
        fun st() = p.state(id)
        fun codeFormat(): String? = st()?.attrs?.optString("code_format")?.takeIf { it == "number" || it == "text" }
        fun codeNeeded(disarm: Boolean): Boolean = codeFormat() != null && (disarm || st()?.attrs?.opt("code_arm_required") != false)
        fun modes(): List<Pair<String, JSONObject?>> {
            val cfg = card.optJSONArray("modes")
            if (cfg != null && cfg.length() > 0) return (0 until cfg.length()).mapNotNull { i ->
                when (val o = cfg.opt(i)) { is String -> o.takeIf { it in MODES }?.let { it to null }
                    is JSONObject -> o.optString("mode").takeIf { it in MODES }?.let { it to o }; else -> null } }.distinctBy { it.first }
            val sf = st()?.attrs?.opt("supported_features") as? Number
            return MODES.filter { it == "disarmed" || sf == null || (sf.toInt() and FEATURE[it]!!) != 0 }.take(4).map { it to null }
        }
        fun modeName(m: String) = modes().firstOrNull { it.first == m }?.second?.let { M3.str(it, "name") } ?: M3.t(ctx, "alarm_mode_$m")
        fun mode(): String? { val s = st() ?: return null
            if (s.state == "disarmed") return "disarmed"; if (s.state in MODES) return s.state
            for (k in listOf("next_state", "arm_mode")) s.attrs.optString(k).takeIf { it in MODES && it != "disarmed" }?.let { return it }
            return null }
        fun time(ms: Long) = java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "hh:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))

        fun call(m: String, code: String?) {
            val c = p.client ?: return
            busy = true; keypad?.busy = true
            val data = JSONObject().put("entity_id", id); if (!code.isNullOrEmpty()) data.put("code", code)
            val rid = c.request(JSONObject().put("type", "call_service").put("domain", "alarm_control_panel")
                .put("service", if (m == "disarmed") "alarm_disarm" else "alarm_arm_${m.removePrefix("armed_")}").put("service_data", data)) { ok, _ ->
                f.post { busy = false; keypad?.busy = false
                    if (ok) { entry = null; render() } else keypad?.error(M3.t(ctx, "alarm_code_rejected")) } }
            if (rid < 0) { busy = false; keypad?.busy = false }
        }
        fun press(m: String) {
            val ph = phase(st()?.state)
            if (ph == "unavailable" || busy) return
            if (ph == "armed" && mode() == m) return
            if (ph == "disarmed" && m == "disarmed") return
            if (codeNeeded(m == "disarmed")) { entry = m; expanded = true; render(); return }
            call(m, null)
        }

        render = render@{
            val s = st()
            val ph = phase(s?.state)
            if (ph != lastPhase) {
                if (ph == "pending" && codeNeeded(true)) entry = "disarmed"
                if (ph == "pending" || ph == "triggered") expanded = true
                if (entry == "disarmed" && (ph == "disarmed" || ph == "disarming")) entry = null
                if (lastPhase != null && ph == "unavailable") entry = null
                lastPhase = ph
            }
            val m = mode()
            val color = when (ph) { "armed" -> accent; "arming", "pending" -> WARN; "triggered" -> ERROR; else -> neutral }
            val triggered = ph == "triggered"
            f.bindSurface(if (triggered) M3.tint(ERROR, 22f) else null, if (triggered) M3.tint(ERROR, 45f) else null)
            val surf = if (triggered) M3.tint(ERROR, 22f) else M3.surface
            val iconBg = M3.tint(color, 18f)
            sqBg.setColor(iconBg)
            val name = M3.str(card, "name") ?: s?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: M3.t(ctx, "alarm_default_name")
            val since = ((s?.lc ?: 0.0) * 1000).toLong()
            val sinceText = if (since > 0) M3.t(ctx, "alarm_since", "time" to time(since)) else null
            val (t, subT, icon) = when (ph) {
                "disarmed" -> Triple(M3.t(ctx, "alarm_disarmed"), sinceText ?: name, "mdi:shield-off-outline")
                "armed" -> Triple(M3.t(ctx, "alarm_armed", "mode" to (m?.let { modeName(it) } ?: "")), sinceText ?: "",
                    m?.let { mm -> modes().firstOrNull { it.first == mm }?.second?.let { M3.str(it, "icon") } ?: ICONS[mm] } ?: "mdi:shield-check")
                "arming" -> Triple(M3.t(ctx, "alarm_arming"), m?.let { M3.t(ctx, "alarm_to", "mode" to modeName(it)) } ?: name, "mdi:shield-sync-outline")
                "pending" -> Triple(M3.t(ctx, "alarm_pending"), name, "mdi:shield-alert-outline")
                "triggered" -> { val by = s?.attrs?.optString("changed_by")?.takeIf { it.isNotBlank() && it != "null" }
                    val at = if (since > 0) M3.t(ctx, "alarm_at", "time" to time(since)) else ""
                    Triple(M3.t(ctx, "alarm_triggered"), listOfNotNull(by, at.ifEmpty { null }).joinToString(" · ").ifEmpty { name }, "mdi:bell-ring") }
                "disarming" -> Triple(M3.t(ctx, "alarm_disarming"), name, "mdi:shield-sync-outline")
                else -> Triple(M3.t(ctx, "alarm_unavailable"), name, "mdi:shield-off")
            }
            sqIcon.set(icon, M3.ink(color, iconBg, 3.0), false)
            squircle.alpha = if (ph == "unavailable") 0.5f else 1f
            title.text = t; title.setTextColor(if (triggered) M3.ink(ERROR, surf, 4.5) else C.TEXT)
            sub.text = subT; sub.visibility = if (subT.isEmpty()) View.GONE else View.VISIBLE
            val pBg = M3.tint(color, 18f); pillBg.setColor(pBg)
            val delay = s?.attrs?.optDouble("delay", Double.NaN) ?: Double.NaN
            val countdown = if ((ph == "arming" || ph == "pending") && delay > 0 && since > 0) since + (delay * 1000).toLong() else null
            val left = countdown?.let { Math.max(0L, Math.ceil((it - System.currentTimeMillis()) / 1000.0).toLong()) }
            when {
                ph == "armed" -> { pill.visibility = View.VISIBLE; pillIcon.visibility = View.VISIBLE; pillIcon.set("mdi:lock", M3.ink(color, pBg, 4.5), false)
                    pillText.text = M3.t(ctx, "alarm_secured"); pillText.setTextColor(M3.ink(color, pBg, 4.5)) }
                left != null -> { pill.visibility = View.VISIBLE; pillIcon.visibility = View.GONE; pillText.text = M3.t(ctx, "alarm_seconds", "n" to left); pillText.setTextColor(M3.ink(color, pBg, 4.5)) }
                else -> pill.visibility = View.GONE
            }
            if (ph == "arming" || ph == "pending" || triggered) { if (!pulse.isStarted) pulse.start() } else if (pulse.isStarted) { pulse.cancel(); squircle.scaleX = 1f; squircle.scaleY = 1f }
            bar.visibility = if (ph == "arming" || ph == "pending") View.VISIBLE else View.GONE
            bar.bind(countdown?.let { ((it - System.currentTimeMillis()).toFloat() / (delay * 1000).toFloat()).coerceIn(0f, 1f) }, pBg, M3.fill(color))

            // Rumpf
            val open = !compact || expanded || ph == "pending" || triggered || entry != null
            body.removeAllViews(); keypad = null
            body.visibility = if (open) View.VISIBLE else View.GONE
            fun addB(v: View, h: Int = -2) = body.addView(v, LinearLayout.LayoutParams(-1, h).apply { if (body.childCount > 0) topMargin = ctx.dpi(12) })
            val accentFill = M3.fill(accent); val errFill = M3.fill(ERROR)
            if (triggered && entry == null) addB(M3Button(ctx, 26f) { press("disarmed") }.apply { bind(errFill, M3.on(errFill), "mdi:shield-off-outline", M3.t(ctx, "alarm_disarm_now"))
                label.textSize = 15f; label.typeface = Theme.typeface(700); alpha = if (busy) 0.55f else 1f }, ctx.dpi(52))
            if (!triggered && ph != "pending") {
                val ms = modes()
                if (ms.isNotEmpty()) {
                    val row = M3Flow(ctx, ctx.dpi(3), ctx.dpi(3), ctx.dpi(64), 0, true)
                    ms.forEachIndexed { i, (mm, o) ->
                        val active = (ph == "armed" && m == mm) || (ph == "disarmed" && mm == "disarmed")
                        val target = ph == "arming" && m == mm
                        val fill = when { target -> M3.fill(WARN); active && ph == "disarmed" -> iconBg; active -> accentFill; else -> M3.tint(C.TEXT, 6f) }
                        val fg = when { target || (active && ph != "disarmed") -> M3.on(fill); else -> C.TEXT }
                        val r = ctx.dpf(8f); val ro = ctx.dpf(24f)
                        val bg = GradientDrawable().apply { setColor(fill)
                            cornerRadii = if (active || target) FloatArray(8) { ctx.dpf(32f) } else floatArrayOf(
                                if (i == 0) ro else r, if (i == 0) ro else r, if (i == ms.size - 1) ro else r, if (i == ms.size - 1) ro else r,
                                if (i == ms.size - 1) ro else r, if (i == ms.size - 1) ro else r, if (i == 0) ro else r, if (i == 0) ro else r) }
                        val dis = ph == "unavailable" || busy || ph == "disarming"
                        row.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = bg; setPadding(ctx.dpi(6), 0, ctx.dpi(6), 0)
                            minimumHeight = ctx.dpi(64)
                            addView(IconView(ctx, 22, false).apply { set(o?.let { M3.str(it, "icon") } ?: ICONS[mm]!!, fg, false) })
                            addView(M3.text(ctx, 13f, 600, fg).apply { text = o?.let { M3.str(it, "name") } ?: M3.t(ctx, "alarm_mode_$mm"); gravity = Gravity.CENTER }, M3.lp().apply { topMargin = ctx.dpi(4) })
                            alpha = if (dis && !active && !target) 0.55f else 1f
                            if (!dis) setOnClickListener { press(mm) }
                            layoutParams = android.view.ViewGroup.LayoutParams(-1, ctx.dpi(64)) })
                    }
                    if (ph == "unavailable") row.alpha = 0.5f
                    addB(row)
                }
            }
            entry?.let { target ->
                val confirm = if (triggered || ph == "pending") errFill else accentFill
                val kp = M3Keypad(ctx, codeFormat() == "text", M3.tint(C.TEXT, 8f, surf), confirm, M3.ink(ERROR, surf, 4.5),
                    if (target == "disarmed") M3.t(ctx, "alarm_code_disarm") else M3.t(ctx, "alarm_code_arm", "mode" to modeName(target)),
                    mapOf("code" to M3.t(ctx, "alarm_code_label")), { code -> call(target, code) }, { entry = null; render() })
                kp.busy = busy; keypad = kp
                body.addView(FrameLayout(ctx).apply { addView(kp, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL)) },
                    LinearLayout.LayoutParams(-1, -2).apply { if (body.childCount > 0) topMargin = ctx.dpi(12) })
            }
            if (card.optBoolean("show_sensors", true) && (ph == "disarmed" || ph == "arming")) {
                val attr = s?.attrs?.opt("open_sensors")
                var open2 = when (attr) { is org.json.JSONArray -> (0 until attr.length()).mapNotNull { attr.opt(it) as? String }
                    is JSONObject -> attr.keys().asSequence().toList(); else -> emptyList() }
                var ok = 0
                if (open2.isEmpty()) { val l = ArrayList<String>()
                    card.optJSONArray("sensors")?.let { a -> for (i in 0 until a.length()) { val sid = a.optString(i); when (p.state(sid)?.state) { "on" -> l += sid; "off" -> ok++ } } }
                    open2 = l }
                if (open2.isNotEmpty() || ok > 0) {
                    val fl = FlowRow(ctx).apply { align = -1 }
                    val wBg = M3.tint(WARN, 18f)
                    for (sid in open2) fl.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(32)
                        background = M3.rounded(wBg, 16f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                        addView(IconView(ctx, 16, false).apply { set("mdi:alert-circle-outline", M3.ink(WARN, wBg, 4.5), false) })
                        addView(M3.text(ctx, 13f, 600, M3.ink(WARN, wBg, 4.5)).apply { text = p.state(sid)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: sid }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                        setOnClickListener { M3DetailSheet.open(p, card, sid) } })
                    if (ok > 0) fl.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(32)
                        background = M3.rounded(M3.tint(C.TEXT, 6f), 16f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                        addView(IconView(ctx, 16, false).apply { set("mdi:check-circle-outline", neutral, false) })
                        addView(M3.text(ctx, 13f, 600, neutral).apply { text = if (ok == 1) M3.t(ctx, "alarm_sensors_ok_one") else M3.t(ctx, "alarm_sensors_ok", "n" to ok) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) })
                    addB(fl)
                }
            }
            if (body.childCount == 0) body.visibility = View.GONE
        }
        header.setOnClickListener { if (compact) { expanded = !expanded; render() } else M3DetailSheet.open(p, card, id) }
        p.bind(id) { render() }
        card.optJSONArray("sensors")?.let { a -> for (i in 0 until a.length()) p.bind(a.optString(i)) { render() } }
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow) { val ph = phase(st()?.state); if (ph == "arming" || ph == "pending") render() }
            f.postDelayed(this, 1000) } }
        f.postDelayed(tick, 1000)
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { pulse.cancel() } })
        return f
    }
}

/** Dünner Fortschrittsbalken (Höhe = View), Rest = Spur; frac null = unbestimmt (wandert). */
class M3Bar(ctx: Context) : View(ctx) {
    private var frac: Float? = null; private var track = 0; private var fill = 0
    private val pnt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    fun bind(f: Float?, track: Int, fill: Int) { frac = f; this.track = track; this.fill = fill; invalidate() }
    override fun onDraw(c: android.graphics.Canvas) {
        val h = height.toFloat(); val r = h / 2
        pnt.color = track; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, pnt)
        pnt.color = fill
        val f = frac
        if (f != null) c.drawRoundRect(0f, 0f, width * f, h, r, r, pnt)
        else { phase = (phase + 0.012f) % 1.3f; val x = (phase - 0.3f) * width; c.drawRoundRect(x, 0f, x + width * 0.3f, h, r, r, pnt); if (isShown) postInvalidateDelayed(16) }
    }
}
