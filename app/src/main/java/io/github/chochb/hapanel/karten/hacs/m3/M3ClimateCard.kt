package io.github.chochb.hapanel

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * m3-climate-card (Stil tiles; expressive vorerst wie tiles) und m3-climate-card-mini (src/m3-climate-card*.ts).
 * tiles: Kopf 44/18 px, Modus-Pillen 52 (aktiv Radius 16 in Modusfarbe), Sensor-Chips 36, Preset-Chip 48,
 * Stepper 60 (− 8 % Text, + 20 % Modusfarbe, Anzeige 4 %). Mini: Symbol 48, Ein/Aus 40, Stepper 40.
 * Zieltemperatur-Schritte werden gesammelt (Entwurf) und nach 800 ms gesendet.
 */
object M3ClimateCard : CardType {
    override val types = setOf("custom:m3-climate-card", "custom:m3-climate-card-mini")
    override val specs = mapOf(
        "custom:m3-climate-card" to """{"keys": ["active_fill", "animation", "animations", "battery_sensor", "battery_threshold", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "entity", "fan_modes_when", "fold_when_idle", "glass_background", "height", "hidden_modes", "humidity_sensor", "icon", "icon_active_color", "icon_inactive_color", "icon_opacity", "minus_active_color", "minus_inactive_color", "minus_opacity", "mode_colors", "name", "plus_active_color", "plus_inactive_color", "plus_opacity", "preset_style", "radius", "scroll_duration", "scroll_on_expand", "shape_by_state", "show_action_glow", "show_control_labels", "show_fan_modes", "show_header_status", "show_presets", "show_sensors", "show_swing_horizontal_modes", "show_swing_modes", "style", "target_tap_action", "temperature_chip_placement", "temperature_sensor", "unavailable_style", "window_sensor"]}""",
        "custom:m3-climate-card-mini" to """{"keys": ["active_fill", "animation", "animations", "card_version", "corners", "detail_mode", "detail_options", "entity", "glass_background", "humidity_sensor", "icon", "icon_active_color", "icon_active_opacity", "icon_inactive_color", "icon_inactive_opacity", "minus_active_color", "minus_inactive_color", "minus_opacity", "mode_colors", "name", "plus_active_color", "plus_inactive_color", "plus_opacity", "power_active_color", "power_active_opacity", "power_fill", "power_inactive_color", "power_inactive_opacity", "radius", "shape_by_state", "show_humidity", "target_tap_action", "unavailable_style"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val MODE_COLORS = mapOf("off" to 0xFF9E9E9E.toInt(), "heat" to M3.HEAT, "cool" to M3.COOL, "dry" to M3.DRY_AUTO,
        "auto" to M3.DRY_AUTO, "fan_only" to M3.FAN, "heat_cool" to M3.HEAT_COOL)
    private val MODE_ICONS = mapOf("off" to "mdi:power", "heat" to "mdi:fire", "cool" to "mdi:snowflake", "dry" to "mdi:water-percent",
        "fan_only" to "mdi:fan", "auto" to "mdi:refresh-auto", "heat_cool" to "mdi:sun-snowflake-variant")
    private val PRESET_ICONS = mapOf("eco" to "mdi:leaf", "sleep" to "mdi:sleep", "boost" to "mdi:rocket-launch", "away" to "mdi:bag-suitcase-outline",
        "home" to "mdi:home", "comfort" to "mdi:sofa", "activity" to "mdi:run", "none" to "mdi:tune-variant")

    private fun fmt(v: Double, digits: Int = 1): String {
        val loc = java.util.Locale.forLanguageTag(I18n.lang.ifEmpty { "de" })
        return java.text.NumberFormat.getNumberInstance(loc).apply { minimumFractionDigits = digits; maximumFractionDigits = digits }.format(v)
    }
    private fun presetName(p: String) = p.replaceFirstChar { it.uppercase() }.replace('_', ' ')

    /** Stepper − Anzeige +; Entwurf: Schritte addieren, nach 800 ms senden. */
    private class Stepper(val p: Panel, mini: Boolean, val onSend: (Double) -> Unit) : LinearLayout(p.act) {
        val minus = TextView(context); val plus = TextView(context)
        val value = M3.text(context, if (mini) 16f else 21f, 700).apply { gravity = Gravity.CENTER }
        val caption = M3.text(context, 11f, 400).apply { alpha = 0.7f; gravity = Gravity.CENTER; visibility = GONE }
        val minusBg = GradientDrawable(); val plusBg = GradientDrawable()
        var draft: Double? = null
        private var cur: Double? = null; private var step = 0.5; private var lo = 7.0; private var hi = 35.0
        private var unit = "°C"; private val mini = mini
        private val send = Runnable { draft?.let { onSend(it) }; postDelayed({ draft = null; show() }, 1500) }
        init {
            orientation = HORIZONTAL
            val big = if (mini) 20f else 30f; val small = if (mini) 8f else 12f
            fun r(a: Float, b: Float, c: Float, d: Float) = floatArrayOf(a, a, b, b, c, c, d, d).map { context.dpf(it) }.toFloatArray()
            minusBg.cornerRadii = r(big, small, small, big); plusBg.cornerRadii = r(small, big, big, small)
            for ((t, bg, s) in listOf(Triple(minus, minusBg, "−"), Triple(plus, plusBg, "+"))) {
                t.text = s; t.gravity = Gravity.CENTER; t.background = bg; t.textSize = if (mini) 18f else 24f
                t.typeface = Theme.typeface(500); t.includeFontPadding = false
            }
            val disp = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER
                background = M3.rounded(M3.mix(M3.surface, C.TEXT, 0.04f), small, context); setPadding(context.dpi(8), 0, context.dpi(8), 0)
                addView(value, M3.lp(-1, if (mini) -2 else context.dpi(30))); addView(caption, M3.lp(-1, -2)) }
            addView(minus, LayoutParams(0, -1, 1f))
            addView(disp, LayoutParams(0, -1, if (mini) 1.3f else 1f).apply { marginStart = context.dpi(2); marginEnd = context.dpi(2) })
            addView(plus, LayoutParams(0, -1, 1f))
            if (!mini && android.os.Build.VERSION.SDK_INT >= 26) {
                value.ellipsize = null
                value.setAutoSizeTextTypeUniformWithConfiguration(14, 21, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            } else value.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) post { fit() } }
            minus.setOnClickListener { stepBy(-1) }; plus.setOnClickListener { stepBy(1) }
        }
        fun stepBy(dir: Int) {
            val base = draft ?: cur ?: return
            var n = (base + dir * step).coerceIn(lo, hi)
            n = Math.round(n / step) * step
            draft = n; show()
            removeCallbacks(send); postDelayed(send, 800)
        }
        fun bind(v: Double?, step: Double, lo: Double, hi: Double, unit: String, blank: Boolean, disabled: Boolean,
                 minusFill: Int, plusFill: Int, accent: Int?) {
            cur = v; this.step = step; this.lo = lo; this.hi = hi; this.unit = unit
            minusBg.setColor(minusFill); plusBg.setColor(plusFill)
            minus.setTextColor(M3.ink(C.TEXT, minusFill)); plus.setTextColor(M3.ink(C.TEXT, plusFill))
            minus.isEnabled = !disabled; plus.isEnabled = !disabled
            alpha = if (disabled) 0.4f else 1f
            value.setTextColor(accent ?: C.TEXT)
            this.blank = blank; show()
        }
        private var blank = false
        fun show() {
            val v = draft ?: cur
            if (blank || v == null) { value.text = "–"; return }
            if (mini) { value.text = "${fmt(v)}°"; return }
            val sb = SpannableStringBuilder(fmt(v)); val st = sb.length
            sb.append(" ").append(unit); sb.setSpan(RelativeSizeSpan(0.62f), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            value.text = sb
            fit()
        }
        /** Schrift wie clamp(14px, 28cqi, 21px): kleiner, bis der Wert in die Anzeige passt. */
        private fun fit() {
            val w = value.width - value.paddingLeft - value.paddingRight
            if (w <= 0 || mini || android.os.Build.VERSION.SDK_INT >= 26) return
            val d = resources.displayMetrics.scaledDensity
            var sz = 21f
            value.paint.textSize = sz * d
            while (sz > 14f && value.paint.measureText(value.text.toString()) > w) { sz -= 0.5f; value.paint.textSize = sz * d }
            value.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sz)
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val id = M3.str(card, "entity") ?: return null
        val ctx = p.act
        val mini = card.optString("type").endsWith("-mini")
        val f = M3Frame(p, card, defRadius = if (mini) 28f else 32f, gapDp = if (mini) 10 else 12)
        if (mini) f.setPadding(ctx.dpi(10), ctx.dpi(12), ctx.dpi(10), ctx.dpi(12))
        val modeColors = card.optJSONObject("mode_colors")
        fun modeColor(m: String) = M3.color(modeColors?.opt(m)) ?: MODE_COLORS[m] ?: MODE_COLORS.getValue("off")
        fun col(k: String) = M3.color(card.opt(k))
        val tempUnit = "°C"

        fun setTarget(data: JSONObject) = p.callEntity("climate.set_temperature", id, data)

        // Kopf
        val swatchBg = GradientDrawable().apply { cornerRadius = ctx.dpf(16f) }
        val icon = IconView(ctx, 24, false).apply { gravity = Gravity.CENTER }
        val swatch = FrameLayout(ctx).apply { background = swatchBg; addView(icon, FrameLayout.LayoutParams(-1, -1)) }
        val name = M3.text(ctx, if (mini) 16f else 18f, 700)
        val status = M3.text(ctx, 13f, 400).apply { alpha = 0.7f }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(status) }
        val headChips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val powerBg = GradientDrawable()
        val powerIcon = IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set("mdi:power", C.TEXT, false) }
        val power = FrameLayout(ctx).apply { background = powerBg; addView(powerIcon, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { if (!M3.unavailable(p.state(id))) p.callEntity("homeassistant.toggle", id) } }
        var setMiniLayout: (Boolean, Boolean) -> Unit = { _, _ -> }
        if (mini) {
            // Kopf je nach Kartenhöhe (Container-Query ≤150: Symbol 32 rund in einer Zeile; zusätzlich ≤230 breit: ohne Symbol)
            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val spacer = View(ctx)
            top.addView(swatch); top.addView(spacer); top.addView(power, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
            f.add(top)
            var mode = ""
            setMiniLayout = { compact, narrow ->
                val m = "$compact/$narrow"
                if (m != mode) {
                    mode = m
                    (texts.parent as? android.view.ViewGroup)?.removeView(texts)
                    if (compact) {
                        swatch.visibility = if (narrow) View.GONE else View.VISIBLE
                        swatch.layoutParams = LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32))
                        icon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16f)
                        spacer.layoutParams = LinearLayout.LayoutParams(0, 1, 0f)
                        top.addView(texts, 1, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = if (narrow) 0 else ctx.dpi(10); marginEnd = ctx.dpi(10) })
                    } else {
                        swatch.visibility = View.VISIBLE
                        swatch.layoutParams = LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48))
                        icon.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f)
                        spacer.layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        f.addView(texts, 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
                    }
                    swatchBg.cornerRadius = ctx.dpf(16f)
                }
            }
            setMiniLayout(true, false)
        } else {
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(swatch, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
            head.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
            head.addView(headChips, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
            f.add(head)
            head.setOnClickListener { M3DetailSheet.open(p, card, id) }
        }
        swatch.setOnClickListener { M3DetailSheet.open(p, card, id) }
        texts.setOnClickListener { M3DetailSheet.open(p, card, id) }
        if (!card.optBoolean("show_header_status", true) && !mini) status.visibility = View.GONE

        val chipFill = M3.mix(M3.surface, C.TEXT, 0.08f)
        fun chip(iconName: String, text: String, h: Int = 36): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(chipFill, h / 2f, ctx)
            setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); minimumHeight = ctx.dpi(h)
            addView(IconView(ctx, 16, false).apply { set(iconName, C.TEXT, false); alpha = 0.8f })
            addView(M3.text(ctx, 13f, 500).apply { this.text = text }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
        }

        // tiles: Modus-Pillen, Sensoren, Preset
        val modeRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val infoRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        val presetChip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            background = M3.rounded(chipFill, 24f, ctx) }
        val presetIcon = IconView(ctx, 20, false); val presetText = M3.text(ctx, 14f, 600)
        presetChip.addView(presetIcon); presetChip.addView(presetText, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
        if (!mini) {
            f.add(modeRow, LinearLayout.LayoutParams(-1, ctx.dpi(52)))
            f.add(infoRow)
            f.add(presetChip, LinearLayout.LayoutParams(-1, ctx.dpi(48)))
        }
        fun cyclePreset() {
            val st = p.state(id) ?: return
            val modes = M3.list(st.attrs.optJSONArray("preset_modes")).map { it.toString() }
            if (modes.isEmpty() || M3.unavailable(st)) return
            val i = modes.indexOf(st.attrs.optString("preset_mode"))
            p.callEntity("climate.set_preset_mode", id, JSONObject().put("preset_mode", modes[(i + 1) % modes.size]))
        }
        presetChip.setOnClickListener { cyclePreset() }

        // Stepper (einzeln oder Band low/high)
        val single = Stepper(p, mini) { v -> setTarget(JSONObject().put("temperature", v)) }
        var lastLow: Double? = null; var lastHigh: Double? = null
        lateinit var lowS: Stepper; lateinit var highS: Stepper
        lowS = Stepper(p, mini) { v -> setTarget(JSONObject().put("target_temp_low", v).put("target_temp_high", highS.draft ?: lastHigh ?: v + 1)) }
        highS = Stepper(p, mini) { v -> setTarget(JSONObject().put("target_temp_low", lowS.draft ?: lastLow ?: v - 1).put("target_temp_high", v)) }
        val stepH = ctx.dpi(if (mini) 40 else 60)
        f.addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
        f.add(single, LinearLayout.LayoutParams(-1, stepH))
        val band = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(lowS, LinearLayout.LayoutParams(-1, stepH)); addView(highS, LinearLayout.LayoutParams(-1, stepH).apply { topMargin = ctx.dpi(6) }) }
        f.add(band)

        if (mini) f.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if (r - l == or_ - ol && b - t == ob - ot) return@addOnLayoutChangeListener
            val d = ctx.resources.displayMetrics.density
            val hDp = (b - t) / d; val wDp = (r - l) / d
            // volle Höhe (Symbol 48 + Text + Stepper) ≈ 172 dp: erst wenn die Zeile die Karte so hoch zieht, groß
            val compact = hDp < 172f
            f.post { setMiniLayout(compact, compact && wDp <= 230f) }
        }
        val pills = HashMap<String, Pair<FrameLayout, IconView>>()
        var lastModes = ""

        p.bind(id) {
            val st = p.state(id)
            if (st == null) { name.text = id; status.text = M3.t(ctx, "unavailable"); return@bind }
            val un = st.state == "unavailable" || st.state == "unknown"
            val style = card.optString("unavailable_style", "dimmed")
            f.visibility = if (un && style == "hidden") View.GONE else View.VISIBLE
            val dim = un && style != "normal"
            val mode = st.state
            val active = !un && mode != "off"
            val mc = modeColor(if (un) "off" else mode); val off = modeColor("off")
            val a = st.attrs
            val hvac = M3.list(a.optJSONArray("hvac_modes")).map { it.toString() }
            val canHeat = "heat" in hvac; val canCool = "cool" in hvac || "heat_cool" in hvac
            val iconName = M3.str(card, "icon") ?: if (canHeat && !canCool) "mdi:radiator" else "mdi:air-conditioner"
            name.text = M3.name(card, id, st)
            val modeLabel = if (un) M3.t(ctx, "unavailable") else M3.t(ctx, mode).takeIf { it != mode } ?: mode
            val tSensor = M3.str(card, "temperature_sensor")?.let { p.state(it)?.state?.toDoubleOrNull() }
            val curT = tSensor ?: a.optDouble("current_temperature", Double.NaN).takeIf { !it.isNaN() }
            val hSensor = M3.str(card, "humidity_sensor")?.let { p.state(it)?.state?.toDoubleOrNull() }
            val curH = hSensor ?: a.optDouble("current_humidity", Double.NaN).takeIf { !it.isNaN() }
            val corner = when {
                M3.bool(card, "shape_by_state", false) && active -> ctx.dpf(16f)
                else -> null
            }
            corner?.let { f.setCorner(it) }

            if (mini) {
                val iconC = (if (active) col("icon_active_color") ?: mc else col("icon_inactive_color") ?: off)
                val well = M3.tint(iconC, if (active) 22f else 14f)
                swatchBg.setColor(well); icon.set(iconName, M3.ink(iconC, well), false)
                val showH = M3.bool(card, "show_humidity", false) || M3.str(card, "humidity_sensor") != null
                val readings = listOfNotNull(curT?.let { "${fmt(it)} $tempUnit" }, if (showH) curH?.let { "${it.roundToInt()} %" } else null)
                status.text = if (!un && readings.isNotEmpty()) (readings + modeLabel).joinToString(" · ") else modeLabel
                val pc = if (active) col("power_active_color") ?: mc else col("power_inactive_color") ?: off
                val pfill = if (active) (if (card.optString("power_fill") == "solid") pc else M3.tint(pc, 30f)) else M3.tint(pc, 14f)
                powerBg.setColor(pfill)
                powerBg.cornerRadius = if (active || M3.bool(card, "shape_by_state", false)) ctx.dpf(20f) else ctx.dpf(14f)
                powerIcon.set("mdi:power", M3.ink(pc, pfill), false)
                power.isEnabled = !dim
            } else {
                val iconC = if (active) col("icon_active_color") ?: C.PRIMARY else col("icon_inactive_color") ?: C.PRIMARY
                val well = M3.tint(iconC, 18f)
                swatchBg.setColor(well); icon.set(iconName, M3.ink(iconC, well), false)
                status.text = modeLabel
                // Kopf-Chips: Fenster offen, Temperatur (header), Akku schwach
                headChips.removeAllViews()
                if (M3.str(card, "window_sensor")?.let { p.state(it)?.state } == "on") headChips.addView(chip("mdi:window-open-variant", M3.t(ctx, "open"), 30))
                val tempInHeader = card.optString("temperature_chip_placement") == "header"
                if (tempInHeader && curT != null) headChips.addView(chip("mdi:thermometer", if (un) "–" else "${fmt(curT)} $tempUnit", 30))
                M3.str(card, "battery_sensor")?.let { p.state(it)?.state?.toDoubleOrNull() }?.let { b ->
                    if (b <= card.optDouble("battery_threshold", 20.0)) headChips.addView(chip("mdi:battery-alert", "${b.roundToInt()}%", 30)) }
                for (i in 1 until headChips.childCount) (headChips.getChildAt(i).layoutParams as LinearLayout.LayoutParams).marginStart = ctx.dpi(6)
                // Pillen
                val hidden = M3.list(card.optJSONArray("hidden_modes")).map { it.toString() }.toSet()
                val modes = (hvac.filter { it == "off" } + hvac.filter { it != "off" }).filter { it !in hidden }
                val presets = M3.list(a.optJSONArray("preset_modes")).map { it.toString() }
                val showPresets = card.optBoolean("show_presets", true) && presets.isNotEmpty()
                val presetPill = showPresets && card.optString("preset_style", "chip") == "pill"
                val key = modes.joinToString() + presetPill
                if (key != lastModes) {
                    lastModes = key; modeRow.removeAllViews(); pills.clear()
                    for (m in modes + (if (presetPill) listOf("__preset") else emptyList())) {
                        val ic = IconView(ctx, 24, false).apply { gravity = Gravity.CENTER }
                        val pill = FrameLayout(ctx).apply { addView(ic, FrameLayout.LayoutParams(-1, -1))
                            setOnClickListener { if (m == "__preset") cyclePreset() else if (!M3.unavailable(p.state(id))) p.callEntity("climate.set_hvac_mode", id, JSONObject().put("hvac_mode", m)) } }
                        modeRow.addView(pill, LinearLayout.LayoutParams(0, -1, 1f).apply { if (modeRow.childCount > 0) marginStart = ctx.dpi(8) })
                        pills[m] = pill to ic
                    }
                }
                for ((m, pv) in pills) {
                    val (pill, ic) = pv
                    val on = m == mode && !un
                    val pc = modeColor(m)
                    pill.background = M3.rounded(if (on) pc else chipFill, if (on) 16f else 26f, ctx)
                    val iname = if (m == "__preset") (PRESET_ICONS[a.optString("preset_mode")] ?: "mdi:tune-variant") else MODE_ICONS[m] ?: "mdi:thermostat"
                    ic.set(iname, if (on) M3.mix(pc, Color.BLACK, 0.35f) else C.TEXT, false)
                    pill.isEnabled = !dim
                }
                // Sensoren
                infoRow.removeAllViews()
                if (card.optBoolean("show_sensors", true)) {
                    if (curT != null && !tempInHeader) infoRow.addView(chip("mdi:thermometer", if (un) "–" else "${fmt(curT)} $tempUnit"))
                    if (curH != null) infoRow.addView(chip("mdi:water-percent", if (un) "–" else "${fmt(curH, 0)} %"),
                        LinearLayout.LayoutParams(-2, -2).apply { if (infoRow.childCount > 0) marginStart = ctx.dpi(8) })
                }
                infoRow.visibility = if (infoRow.childCount > 0) View.VISIBLE else View.GONE
                presetChip.visibility = if (showPresets && !presetPill) View.VISIBLE else View.GONE
                val pm = a.optString("preset_mode")
                if (pm.isEmpty() || pm == "none") { presetIcon.set("mdi:tune-variant", C.TEXT, false); presetText.text = M3.t(ctx, "select_preset") }
                else { presetIcon.set(PRESET_ICONS[pm] ?: "mdi:tune-variant", C.TEXT, false); presetText.text = presetName(pm) }
            }
            // Stepper-Farben
            val plusC = if (active) col("plus_active_color") ?: mc else col("plus_inactive_color") ?: off
            val minusC = if (active) col("minus_active_color") ?: C.TEXT else col("minus_inactive_color") ?: C.TEXT
            val plusFill = M3.tint(plusC, 20f); val minusFill = M3.tint(minusC, 8f)
            val step = a.optDouble("target_temp_step", 0.5).takeIf { !it.isNaN() && it > 0 } ?: 0.5
            val lo = a.optDouble("min_temp", 7.0); val hi = a.optDouble("max_temp", 35.0)
            val t = a.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() }
            val tl = a.optDouble("target_temp_low", Double.NaN).takeIf { !it.isNaN() }
            val th = a.optDouble("target_temp_high", Double.NaN).takeIf { !it.isNaN() }
            val range = t == null && (tl != null || th != null)
            single.visibility = if (range) View.GONE else View.VISIBLE
            band.visibility = if (range) View.VISIBLE else View.GONE
            if (range) {
                lastLow = tl; lastHigh = th
                val inc = tl == null || th == null
                lowS.caption.text = M3.t(ctx, "target_temp_low"); lowS.caption.visibility = View.VISIBLE
                highS.caption.text = M3.t(ctx, "target_temp_high"); highS.caption.visibility = View.VISIBLE
                lowS.bind(tl, step, lo, hi, tempUnit, un, dim || inc, minusFill, plusFill, M3.ink(modeColor("heat"), M3.surface))
                highS.bind(th, step, lo, hi, tempUnit, un, dim || inc, minusFill, plusFill, M3.ink(modeColor("cool"), M3.surface))
            } else single.bind(t, step, lo, hi, tempUnit, un, dim || t == null, minusFill, plusFill, null)
        }
        return f
    }
}
