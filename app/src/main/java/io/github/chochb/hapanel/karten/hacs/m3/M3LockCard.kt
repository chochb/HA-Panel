package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-lock-card (src/m3-lock-card.ts): ein Schloss = Kopf (Quadrat 44/16, Titel 16/700, Unterzeile 13, Akku-Chip 24 bzw.
 * Pille „Blockiert“) + verbundene Knopfgruppe 56 (außen 20, innen 8, aktiv = Pille, Lücke 3); mehrere = Kopf mit Sammelstand
 * + Zeilen (Platte 20, Fläche 4 %, Symbolfeld 36/12, Knöpfe 40 nur Symbol). Öffnen fragt nach (5 s), Code per Tastenfeld.
 */
object M3LockCard : CardType {
    override val types = setOf("custom:m3-lock-card")
    override val specs = mapOf("custom:m3-lock-card" to """{"keys": ["accent_color", "active_fill", "animation", "battery", "card_background", "card_version", "confirm_open", "confirm_unlock", "corners", "detail_mode", "detail_options", "entities", "entity", "glass_background", "icon", "name", "radius", "secondary_text_color", "shape_by_state", "show_open", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val PHASE_ICONS = mapOf("locked" to "mdi:lock", "unlocked" to "mdi:lock-open-variant", "open" to "mdi:door-open",
        "locking" to "mdi:lock-clock", "unlocking" to "mdi:lock-clock", "opening" to "mdi:lock-clock", "jammed" to "mdi:lock-alert",
        "unavailable" to "mdi:lock-off-outline")
    private val ACTION_ICONS = mapOf("lock" to "mdi:lock", "unlock" to "mdi:lock-open-variant", "open" to "mdi:door-open")
    fun phase(s: String?) = if (s in PHASE_ICONS.keys && s != "unavailable") s!! else "unavailable"
    fun moving(ph: String) = ph == "locking" || ph == "unlocking" || ph == "opening"
    fun active(ph: String) = when (ph) { "locked", "locking" -> "lock"; "unlocked", "unlocking" -> "unlock"; "open", "opening" -> "open"; else -> null }
    fun worst(l: List<String>) = listOf("jammed", "open", "opening", "unlocked", "unlocking", "locking", "unavailable", "locked").firstOrNull { it in l } ?: "unavailable"
    fun codeFormat(raw: String?): String? {
        if (raw.isNullOrEmpty() || raw == "null") return null
        val rest = raw.replace(Regex("\\\\d|\\[0-9\\]"), "").replace(Regex("\\{\\d+(,\\d*)?\\}"), "").replace(Regex("[\\^$()+*?|]"), "")
        return if (rest.isEmpty()) "number" else "text"
    }

    class Entry(val id: String, val name: String?, val icon: String?, val battery: String?)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val list = ArrayList<Entry>()
        card.optJSONArray("entities")?.let { a -> for (i in 0 until a.length()) when (val o = a.opt(i)) {
            is String -> if (o.isNotBlank()) list += Entry(o, null, null, null)
            is JSONObject -> M3.str(o, "entity")?.let { list += Entry(it, M3.str(o, "name"), M3.str(o, "icon"), M3.str(o, "battery")) } } }
        M3.str(card, "entity")?.let { e -> if (list.none { it.id == e }) list.add(0, Entry(e, null, null, M3.str(card, "battery"))) }
        if (list.size == 1 && list[0].battery == null && M3.str(card, "battery") != null) list[0] = Entry(list[0].id, list[0].name, list[0].icon, M3.str(card, "battery"))
        if (list.isEmpty()) return null
        val accent = M3.color(card.opt("accent_color")) ?: M3.OK
        val neutral = HaUi.alpha(C.TEXT, 0.7f)
        val busy = HashSet<String>()
        var confirm: Pair<String, String>? = null
        var entry: Pair<String, String>? = null   // (entity, action)
        val errors = HashMap<String, String>()
        var keypad: M3Keypad? = null
        val pulses = ArrayList<ValueAnimator>()

        fun color(ph: String) = when (ph) { "locked" -> accent; "jammed" -> AlarmColors.ERROR; "unavailable" -> neutral; else -> AlarmColors.WARN }
        fun name(e: Entry) = e.name ?: p.state(e.id)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: e.id
        fun battery(e: Entry): Int? = e.battery?.let { p.state(it)?.state?.toDoubleOrNull()?.let { v -> Math.round(v).toInt() } }
        fun battIcon(l: Int) = if (l < 20) "mdi:battery-alert-variant-outline" else if (l >= 90) "mdi:battery" else "mdi:battery-${Math.max(10, l / 10 * 10)}"
        fun time(ms: Long) = java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "hh:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))
        fun pulse(v: View) { pulses += ValueAnimator.ofFloat(0f, 1f).apply { duration = 1400; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { val s = 1f - 0.1f * Math.sin(Math.PI * (it.animatedValue as Float)).toFloat(); v.scaleX = s; v.scaleY = s }; start() } }

        lateinit var render: () -> Unit
        fun call(id: String, action: String, code: String?) {
            val c = p.client ?: return
            busy += id; keypad?.busy = true; render()
            val data = JSONObject().put("entity_id", id); if (!code.isNullOrEmpty()) data.put("code", code)
            val rid = c.request(JSONObject().put("type", "call_service").put("domain", "lock").put("service", action).put("service_data", data)) { ok, _ ->
                f.post { busy -= id
                    if (ok) { if (entry?.first == id) entry = null; render() }
                    else if (entry?.first == id) { render(); keypad?.error(M3.t(ctx, "lock_code_rejected")) }
                    else { errors[id] = M3.t(ctx, "lock_failed"); render(); f.postDelayed({ errors.remove(id); render() }, 5000) } } }
            if (rid < 0) { busy -= id; render() }
        }
        val clearConfirm = Runnable { confirm = null; render() }
        fun press(id: String, action: String) {
            val st = p.state(id); val ph = phase(st?.state)
            if (st == null || ph == "unavailable" || moving(ph) || id in busy) return
            if (active(ph) == action && action != "open") return
            val wants = (action == "open" && card.optBoolean("confirm_open", true)) || (action == "unlock" && card.optBoolean("confirm_unlock", false))
            if (wants && confirm != (id to action)) { confirm = id to action; f.removeCallbacks(clearConfirm); f.postDelayed(clearConfirm, 5000); render(); return }
            confirm = null; f.removeCallbacks(clearConfirm)
            if (codeFormat(st.attrs.optString("code_format")) != null) { entry = id to action; render(); return }
            call(id, action, null)
        }

        fun buttons(id: String, ph: String, small: Boolean): View {
            val st = p.state(id)
            val actions = mutableListOf("lock", "unlock")
            if (card.optBoolean("show_open", true) && ((st?.attrs?.optInt("supported_features") ?: 0) and 1) != 0) actions += "open"
            val dis = ph == "unavailable" || moving(ph) || id in busy
            val cur = active(ph)
            val asking = confirm?.first == id
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val h = if (small) 40 else 56
            actions.forEachIndexed { i, a ->
                val act = cur == a && !moving(ph); val target = cur == a && moving(ph)
                val confirming = confirm == (id to a)
                val label = if (confirming) M3.t(ctx, if (a == "open") "lock_confirm_open" else "lock_confirm_unlock") else M3.t(ctx, "lock_action_$a")
                val fill = when { ph == "jammed" -> M3.tint(AlarmColors.ERROR, 18f)
                    act && a == "lock" -> M3.fill(accent)
                    act || target || confirming -> M3.fill(AlarmColors.WARN)
                    small -> M3.tint(C.TEXT, 9f, M3.tint(C.TEXT, 4f)); else -> M3.tint(C.TEXT, 6f) }
                val fg = when { ph == "jammed" -> M3.ink(AlarmColors.ERROR, fill, 4.5); act || target || confirming -> M3.on(fill); else -> C.TEXT }
                val ri = ctx.dpf(8f); val ro = ctx.dpf(20f); val pill = ctx.dpf(h / 2f)
                val first = i == 0; val last = i == actions.size - 1
                val bg = GradientDrawable().apply { setColor(fill)
                    cornerRadii = if (act || target || confirming) FloatArray(8) { pill } else floatArrayOf(
                        if (first) ro else ri, if (first) ro else ri, if (last) ro else ri, if (last) ro else ri, if (last) ro else ri, if (last) ro else ri, if (first) ro else ri, if (first) ro else ri) }
                val b = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = bg
                    setPadding(if (small) 0 else ctx.dpi(10), 0, if (small) 0 else ctx.dpi(10), 0)
                    addView(IconView(ctx, 20, false).apply { set(if (confirming) "mdi:help-circle-outline" else ACTION_ICONS[a]!!, fg, false) })
                    val showLabel = confirming || (!small && !asking)
                    if (showLabel) addView(M3.text(ctx, 14f, 600, fg).apply { text = label }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                    alpha = if (dis && !act && !target) 0.55f else 1f
                    if (!dis) setOnClickListener { press(id, a) } }
                val lp = when { small && !confirming -> LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(h))
                    !small && asking && !confirming -> LinearLayout.LayoutParams(ctx.dpi(h + 8), ctx.dpi(h))
                    small -> LinearLayout.LayoutParams(-2, ctx.dpi(h)).apply { }
                    else -> LinearLayout.LayoutParams(0, ctx.dpi(h), 1f) }
                if (small && confirming) b.setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                if (i > 0) lp.marginStart = ctx.dpi(3)
                row.addView(b, lp)
            }
            return row
        }
        fun keypadFor(id: String, action: String, title: String): View {
            val st = p.state(id)
            val kp = M3Keypad(ctx, codeFormat(st?.attrs?.optString("code_format")) == "text", M3.tint(C.TEXT, 8f), M3.fill(accent), M3.ink(AlarmColors.ERROR, M3.surface, 4.5),
                title, mapOf("code" to M3.t(ctx, "alarm_code_label")), { code ->
                    val raw = st?.attrs?.optString("code_format")
                    val fits = raw.isNullOrEmpty() || raw == "null" || try { Regex(raw).containsMatchIn(code) } catch (_: Exception) { true }
                    if (!fits) keypad?.error(M3.t(ctx, "lock_code_invalid")) else call(id, action, code) }, { entry = null; render() })
            kp.busy = id in busy; keypad = kp
            return FrameLayout(ctx).apply { addView(kp, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL)) }
        }
        fun errorText(id: String): View? = errors[id]?.let { M3.text(ctx, 13f, 600, M3.ink(AlarmColors.ERROR, M3.surface, 4.5)).apply { text = it } }

        render = {
            pulses.forEach { it.cancel() }; pulses.clear()
            f.removeAllViews(); keypad = null
            val phases = list.map { phase(p.state(it.id)?.state) }
            val single = list.size == 1
            val ph = if (single) phases[0] else worst(phases)
            val col = color(ph)
            val header = M3Header(ctx, 44, 16f, 24)
            val title: String; val sub: String
            if (single) {
                val e = list[0]; val st = p.state(e.id)
                title = M3.str(card, "name") ?: name(e)
                val since = ((st?.lc ?: 0.0) * 1000).toLong()
                sub = listOfNotNull(M3.t(ctx, "lock_$ph"), if (since > 0 && !moving(ph) && ph != "unavailable") M3.t(ctx, "lock_since", "time" to time(since)) else null).joinToString(" · ")
            } else {
                title = M3.str(card, "name") ?: M3.t(ctx, "lock_default_name")
                val notLocked = list.filterIndexed { i, _ -> phases[i] != "locked" }.map { name(it) }
                sub = if (notLocked.isEmpty()) M3.t(ctx, "lock_all_locked")
                    else if (ph == "jammed") "${M3.t(ctx, "lock_jammed")}: ${list.filterIndexed { i, _ -> phases[i] == "jammed" }.joinToString(", ") { name(it) }}"
                    else M3.t(ctx, "lock_some_open", "names" to notLocked.joinToString(", "))
            }
            header.bind(M3.str(card, "icon") ?: PHASE_ICONS[ph]!!, col, 18f, title, sub)
            header.name.textSize = 16f; header.sub.textSize = 13f; header.sub.setTextColor(neutral); header.sub.alpha = 1f
            header.texts.getChildAt(1)?.let { (it.layoutParams as LinearLayout.LayoutParams).topMargin = ctx.dpi(2) }
            if (moving(ph)) pulse(header.swatch)
            if (ph == "jammed") {
                val pb = M3.tint(col, 18f); val fg = M3.ink(col, pb, 4.5)
                header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(pb, 16f, ctx); setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                    addView(IconView(ctx, 16, false).apply { set("mdi:alert", fg, false) })
                    addView(M3.text(ctx, 13f, 700, fg).apply { text = M3.t(ctx, "lock_jammed") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(32)))
            } else if (single) battery(list[0])?.let { l ->
                val low = l < 20; val bg = if (low) M3.tint(AlarmColors.WARN, 18f) else M3.tint(C.TEXT, 6f); val fg = if (low) M3.ink(AlarmColors.WARN, bg, 4.5) else neutral
                header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(bg, 12f, ctx); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
                    addView(IconView(ctx, 14, false).apply { set(battIcon(l), fg, false) })
                    addView(M3.text(ctx, 12f, 600, fg).apply { text = "$l %" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(3) }) }, LinearLayout.LayoutParams(-2, ctx.dpi(24)))
            }
            if (single) header.setOnClickListener { M3DetailSheet.open(p, card, list[0].id) }
            f.add(header)
            if (single) {
                val e = list[0]
                f.add(buttons(e.id, ph, false))
                errorText(e.id)?.let { f.add(it) }
                entry?.takeIf { it.first == e.id }?.let { f.add(keypadFor(e.id, it.second, M3.t(ctx, "lock_code_${it.second}"))) }
            } else {
                val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                list.forEachIndexed { i, e ->
                    val rph = phases[i]; val rc = color(rph); val well = M3.tint(rc, 18f)
                    val plate = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = M3.rounded(M3.tint(C.TEXT, 4f), 20f, ctx); setPadding(ctx.dpi(10), ctx.dpi(10), ctx.dpi(10), ctx.dpi(10)) }
                    val main = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val w = FrameLayout(ctx).apply { background = M3.rounded(well, 12f, ctx)
                        addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(e.icon ?: PHASE_ICONS[rph]!!, M3.ink(rc, well, 3.0), false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener { M3DetailSheet.open(p, card, e.id) } }
                    if (moving(rph)) pulse(w)
                    main.addView(w, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                    val asking = confirm?.first == e.id
                    if (!asking) {
                        val stRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            addView(M3.text(ctx, 12f, 400, neutral).apply { text = M3.t(ctx, "lock_$rph") })
                            battery(e)?.let { l -> val low = l < 20; val fg = if (low) M3.ink(AlarmColors.WARN, M3.tint(C.TEXT, 4f), 4.5) else neutral
                                addView(M3.text(ctx, 12f, if (low) 600 else 400, fg).apply { text = " · " }, LinearLayout.LayoutParams(-2, -2))
                                addView(IconView(ctx, 14, false).apply { set(battIcon(l), fg, false) })
                                addView(M3.text(ctx, 12f, if (low) 600 else 400, fg).apply { text = "$l %" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2) }) } }
                        main.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 14f, 600).apply { text = name(e) })
                            addView(stRow, M3.lp().apply { topMargin = ctx.dpi(3) }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    } else main.addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f))
                    main.addView(buttons(e.id, rph, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) })
                    plate.addView(main)
                    errorText(e.id)?.let { plate.addView(it, M3.lp().apply { topMargin = ctx.dpi(10) }) }
                    entry?.takeIf { it.first == e.id }?.let { plate.addView(keypadFor(e.id, it.second, "${M3.t(ctx, "lock_code_${it.second}")} · ${name(e)}"), M3.lp().apply { topMargin = ctx.dpi(12) }) }
                    rows.addView(plate, M3.lp().apply { if (i > 0) topMargin = ctx.dpi(6) })
                }
                f.add(rows)
            }
        }
        for (e in list) { p.bind(e.id) { render() }; e.battery?.let { p.bind(it) { render() } } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { pulses.forEach { it.cancel() } } })
        return f
    }
}

object AlarmColors { const val WARN = 0xFFFFA600.toInt(); const val ERROR = 0xFFDB4437.toInt() }
