package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

/**
 * m3-counter-card (src/m3-counter-card.ts): Zählerstand als Ziffernzellen (34x52/12, schmal <340: 26x42, Ziffer 24/18),
 * Nachkommazellen in Akzent-Tönung, Rollanimation 180 ms versetzt. Kopf mit Leistungs-Chip (28/14) und Korrektur-Knopf (30 rund),
 * Ticker „+x heute“, Korrekturzeile (44/14) für input_number/number, Versatz-Helfer oder utility_meter.calibrate.
 */
object M3CounterCard : CardType {
    override val types = setOf("custom:m3-counter-card")
    override val specs = mapOf("custom:m3-counter-card" to """{"keys": ["accent_color", "accent_opacity", "adjust_entity", "adjustable", "animation", "card_background", "card_version", "cell_background", "corners", "daily_entity", "decimals", "detail_mode", "detail_options", "digits", "entity", "glass_background", "icon", "name", "power_chip_color", "power_chip_opacity", "power_entities", "power_entity", "power_thresholds", "radius", "secondary_text_color", "show_ticker", "subtitle", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class Cell(val v: FrameLayout, var cur: TextView, var old: TextView, var ch: String = "")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = M3.str(card, "entity") ?: return null
        val f = M3Frame(p, card)
        val header = M3Header(ctx)
        f.add(header)
        val accent = M3.color(card.opt("accent_color")) ?: M3.HOME
        val accPct = card.optDouble("accent_opacity", 18.0).toFloat()
        val cellBg = M3.color(card.opt("cell_background")) ?: M3.tint(C.TEXT, 8f)
        val fracBg = M3.tint(accent, accPct)
        val fracFg = M3.ink(accent, fracBg)
        val decimals = card.optInt("decimals", 2)
        var minDigits = (card.opt("digits") as? Number)?.toInt()?.let { max(1, it) } ?: 5
        val animate = card.optString("animation", "auto") != "off"
        val sep = java.text.DecimalFormatSymbols.getInstance(I18n.locale).decimalSeparator.toString()

        // Kopf rechts: Leistung + Korrektur
        val powerIcon = IconView(ctx, 14, false)
        val powerTxt = M3.text(ctx, 13f, 700)
        val powerChip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
            addView(powerIcon); addView(powerTxt, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) }
        header.right.addView(powerChip, LinearLayout.LayoutParams(-2, ctx.dpi(28)))
        val adjIcon = IconView(ctx, 15, false)
        val adjBtn = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 8f), 15f, ctx); alpha = 0.7f; addView(adjIcon, FrameLayout.LayoutParams(-1, -1)) }
        header.right.addView(adjBtn, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = ctx.dpi(8) })

        val digitRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER or Gravity.BOTTOM }
        f.add(digitRow)
        val ticker = M3.text(ctx, 12f, 400).apply { alpha = 0.6f; gravity = Gravity.CENTER }
        f.add(ticker)
        val input = EditText(ctx).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(C.TEXT); textSize = 16f; typeface = Theme.typeface(700); background = M3.rounded(M3.tint(C.TEXT, 8f), 14f, ctx)
            setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); hint = M3.t(ctx, "counter_adjust_placeholder"); imeOptions = EditorInfo.IME_ACTION_DONE; setSingleLine() }
        fun btn(label: String, save: Boolean) = M3.text(ctx, 12f, 600, if (save) 0xFF1C1C1C.toInt() else C.TEXT).apply { text = label; gravity = Gravity.CENTER
            setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(if (save) accent else M3.tint(C.TEXT, 8f), 14f, ctx) }
        val save = btn(M3.t(ctx, "counter_adjust_save"), true)
        val cancel = btn(M3.t(ctx, "counter_adjust_cancel"), false)
        val adjRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(input, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f))
            addView(save, LinearLayout.LayoutParams(-2, ctx.dpi(44)).apply { marginStart = ctx.dpi(6) })
            addView(cancel, LinearLayout.LayoutParams(-2, ctx.dpi(44)).apply { marginStart = ctx.dpi(6) }) }
        val caution = M3.text(ctx, 11f, 400, lines = 0).apply { alpha = 0.6f; text = M3.t(ctx, "counter_adjust_caution") }
        val err = M3.text(ctx, 12f, 500, M3.ALERT, lines = 0)
        val adjBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(adjRow); addView(caution, M3.lp().apply { topMargin = ctx.dpi(6) }); addView(err, M3.lp().apply { topMargin = ctx.dpi(4) }) }
        f.add(adjBox)

        val moreInfo = View.OnClickListener { M3DetailSheet.open(p, card, id) }
        header.setOnClickListener(moreInfo); digitRow.setOnClickListener(moreInfo)

        // Korrekturziel
        val adjustable = M3.bool(card, "adjustable", false)
        val target = M3.str(card, "adjust_entity") ?: id
        val mode: String? = if (!adjustable) null else when {
            Registry.platformOf(target) == "utility_meter" -> "calibrate"
            target != id -> "offset"
            M3.domain(target) in setOf("input_number", "number") -> "value"
            else -> null
        }
        adjBtn.visibility = if (adjustable) View.VISIBLE else View.GONE
        adjIcon.set(if (mode == null) "mdi:pencil-off-outline" else "mdi:pencil-outline", C.TEXT, false)
        if (adjustable && mode == null) adjBtn.alpha = 0.32f
        adjBtn.setOnClickListener {
            if (mode == null) { android.widget.Toast.makeText(ctx, M3.t(ctx, "counter_adjust_unwritable"), android.widget.Toast.LENGTH_LONG).show(); return@setOnClickListener }
            err.visibility = View.GONE; adjBox.visibility = View.VISIBLE; adjBtn.visibility = View.GONE
            input.setText(p.state(id)?.state?.takeIf { it.toDoubleOrNull() != null } ?: "")
        }
        fun closeAdj() { adjBox.visibility = View.GONE; adjBtn.visibility = View.VISIBLE }
        cancel.setOnClickListener { closeAdj() }
        fun doSave() {
            val wanted = input.text.toString().replace(",", ".").trim().toDoubleOrNull() ?: return
            when (mode) {
                "calibrate" -> {
                    val shown = p.state(id)?.state ?: ""
                    val to = M3.fmt(wanted)
                    val dlg = M3SheetDialog(p, card, M3.t(ctx, "counter_calibrate_confirm", "to" to to))
                    dlg.content.addView(dlg.text(M3.t(ctx, "counter_calibrate_confirm_body", "from" to shown, "to" to to)))
                    dlg.footerAction(M3.t(ctx, "counter_adjust_cancel"), false) { dlg.dismiss() }
                    dlg.footerAction(M3.t(ctx, "counter_calibrate"), true) {
                        p.call("utility_meter.calibrate", JSONObject().put("entity_id", target), JSONObject().put("value", wanted.toString()))
                        dlg.dismiss(); closeAdj() }
                    dlg.show()
                }
                "offset", "value" -> {
                    var v = wanted
                    if (mode == "offset") {
                        val shown = p.state(id)?.state?.toDoubleOrNull(); val cur = p.state(target)?.state?.toDoubleOrNull()
                        if (shown == null || cur == null) return
                        v = cur + (wanted - shown)
                    }
                    p.call("${M3.domain(target)}.set_value", JSONObject().put("entity_id", target), JSONObject().put("value", v))
                    closeAdj()
                }
            }
        }
        save.setOnClickListener { doSave() }
        input.setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { doSave(); true } else false }

        val cells = HashMap<String, Cell>()
        var narrow = false
        var lastSig = ""
        fun digitText() = TextView(ctx).apply { gravity = Gravity.CENTER; includeFontPadding = false; typeface = Theme.typeface(700)
            fontFeatureSettings = "tnum" }
        fun render() {
            val st = p.state(id)
            val raw = st?.state?.toDoubleOrNull()
            val un = raw == null
            header.bind(M3.str(card, "icon") ?: "mdi:counter", accent, accPct, M3.str(card, "name") ?: st?.let { M3.name(card, id, it) } ?: "",
                M3.str(card, "subtitle") ?: M3.t(ctx, "counter_subtitle_default"))
            val unit = M3.unit(st)
            val keys = ArrayList<Pair<String, String>>() // key -> char
            if (un) {
                repeat(minDigits) { keys += "int-${minDigits - 1 - it}" to "–" }
                if (decimals > 0) { keys += "sep" to sep; repeat(decimals) { keys += "frac-$it" to "–" } }
            } else {
                val fixed = String.format(java.util.Locale.ROOT, "%.${decimals}f", abs(raw!!))
                val ip = fixed.substringBefore('.'); val fp = if (decimals > 0) fixed.substringAfter('.') else ""
                if (ip.length > minDigits) minDigits = ip.length
                val istr = ip.padStart(minDigits, '0')
                if (raw < 0) keys += "sign" to "−"
                for (i in 0 until minDigits) keys += "int-${minDigits - 1 - i}" to istr[i].toString()
                if (decimals > 0) { keys += "sep" to sep; for (i in 0 until decimals) keys += "frac-$i" to fp.getOrElse(i) { '0' }.toString() }
            }
            val sig = keys.joinToString(",") { it.first } + "|$narrow|$unit"
            val w = ctx.dpi(if (narrow) 26 else 34); val h = ctx.dpi(if (narrow) 42 else 52); val ds = if (narrow) 18f else 24f
            if (sig != lastSig) {
                lastSig = sig
                digitRow.removeAllViews(); cells.clear()
                for ((k, c) in keys) {
                    val lp = LinearLayout.LayoutParams(w, h).apply { if (digitRow.childCount > 0) marginStart = ctx.dpi(3) }
                    when {
                        k == "sep" -> digitRow.addView(TextView(ctx).apply { text = c; textSize = 22f; alpha = 0.5f; setTextColor(C.TEXT); gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                            setPadding(0, 0, 0, ctx.dpi(8)) }, LinearLayout.LayoutParams(ctx.dpi(10), h).apply { marginStart = ctx.dpi(3) })
                        k == "sign" -> digitRow.addView(TextView(ctx).apply { text = c; textSize = ds * 0.8f; setTextColor(C.TEXT); gravity = Gravity.CENTER; typeface = Theme.typeface(700) },
                            LinearLayout.LayoutParams(ctx.dpi(12), h).apply { if (digitRow.childCount > 0) marginStart = ctx.dpi(3) })
                        else -> {
                            val frac = k.startsWith("frac")
                            val fg = if (frac) fracFg else C.TEXT
                            val a = digitText().apply { textSize = ds; setTextColor(fg) }
                            val b = digitText().apply { textSize = ds; setTextColor(fg); visibility = View.INVISIBLE }
                            val box = FrameLayout(ctx).apply { background = M3.rounded(if (frac) fracBg else cellBg, 12f, ctx); clipToOutline = true
                                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                                addView(a, FrameLayout.LayoutParams(-1, -1)); addView(b, FrameLayout.LayoutParams(-1, -1)) }
                            a.text = c
                            cells[k] = Cell(box, a, b, c)
                            digitRow.addView(box, lp)
                        }
                    }
                }
                if (unit.isNotEmpty()) digitRow.addView(M3.text(ctx, 14f, 500).apply { text = unit; alpha = 0.55f },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8); gravity = Gravity.CENTER_VERTICAL })
            } else {
                for ((k, c) in keys) {
                    val cell = cells[k] ?: continue
                    if (cell.ch == c) continue
                    if (animate && !un && cell.ch != "–") {
                        val old = cell.cur; val nw = cell.old
                        nw.text = c; nw.visibility = View.VISIBLE
                        val hh = h.toFloat()
                        old.animate().translationY(-hh).alpha(0f).setDuration(450).setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
                        nw.translationY = hh; nw.alpha = 0f
                        nw.animate().translationY(0f).alpha(1f).setStartDelay(180).setDuration(450).setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                            .withEndAction { old.visibility = View.INVISIBLE; old.translationY = 0f; old.alpha = 1f }.start()
                        cell.cur = nw; cell.old = old
                    } else cell.cur.text = c
                    cell.ch = c
                }
            }
            digitRow.alpha = if (un) 0.4f else 1f
            // Leistung
            val pw = M3.str(card, "power_entity")?.let { p.state(it)?.state?.toDoubleOrNull() }
            if (pw != null && !un) {
                var col = M3.color(card.opt("power_chip_color")) ?: M3.OK
                M3.objs(card.optJSONArray("power_thresholds")).sortedBy { it.optDouble("above") }.forEach { t -> if (pw > t.optDouble("above")) M3.color(t.opt("color"))?.let { col = it } }
                val bg = M3.tint(col, card.optDouble("power_chip_opacity", 18.0).toFloat())
                powerChip.background = M3.rounded(bg, 14f, ctx)
                val ink = M3.ink(col, bg)
                powerIcon.set("mdi:lightning-bolt", ink, false); powerTxt.setTextColor(ink)
                powerTxt.text = "${M3.fmt(pw, 0)} W"; powerChip.visibility = View.VISIBLE
            } else powerChip.visibility = View.GONE
            val dSt = M3.str(card, "daily_entity")?.let { p.state(it) }
            val dv = dSt?.state?.toDoubleOrNull()
            if (M3.bool(card, "show_ticker", false) && dv != null) {
                ticker.text = "+${M3.fmt(dv)} ${M3.unit(dSt).ifEmpty { unit }} ${M3.t(ctx, "counter_ticker_today")}"; ticker.visibility = View.VISIBLE
            } else ticker.visibility = View.GONE
        }
        f.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l != or_ - ol) { val n = (r - l) / ctx.resources.displayMetrics.density < 340; if (n != narrow) { narrow = n; f.post { render() } } } }
        p.bind(id) { render() }
        listOf("power_entity", "daily_entity").mapNotNull { M3.str(card, it) }.forEach { p.bind(it) { render() } }
        return f
    }
}
