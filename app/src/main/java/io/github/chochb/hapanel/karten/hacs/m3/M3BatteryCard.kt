package io.github.chochb.hapanel

import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * m3-battery-card (src/m3-battery-card.ts): Batterien (auto_discover device_class battery oder entities), sortiert
 * (nicht verfügbar zuerst, dann aufsteigend). Kopf + Kritisch-Chip (30/15), Zeilen 56/18 (Symbol 32/12, Füllung),
 * max_visible (3), Rest hinter Umschalter (44, 18→14) als Kompaktzeilen 38/14 (Deckkraft 70 %).
 */
object M3BatteryCard : CardType {
    override val types = setOf("custom:m3-battery-card")
    override val specs = mapOf("custom:m3-battery-card" to """{"keys": ["animation", "auto_discover", "card_background", "card_version", "charging_color", "charging_entity", "corners", "critical_color", "detail_mode", "detail_options", "entities", "exclude_area", "exclude_entities", "exclude_floor", "exclude_label", "glass_background", "icon", "include_area", "include_floor", "include_label", "low_color", "max_visible", "medium_color", "name", "name_strip", "notify_automation_id", "notify_enabled", "notify_exclude_entities", "notify_message", "notify_mode", "notify_service", "notify_threshold", "notify_time", "notify_title", "notify_weekday", "ok_color", "radius", "secondary_text_color", "show_charging", "show_healthy_toggle", "show_trend", "stage_tint_opacity", "text_color", "thresholds", "unavailable_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val STRIP = listOf(" Battery Level$", " Batteriestand$", " Battery$", " Batterie$")
    private val ORDER = mapOf("unavailable" to 0, "critical" to 1, "low" to 2, "medium" to 3, "ok" to 4)

    private class Row(val id: String, val name: String, val icon: String, val value: Double, val un: Boolean, val stage: String, val charging: Boolean = false)
    private val CHARGING_STATES = setOf("charging", "fast_charging", "wireless_charging")

    /** Treffer der Suche nach Bereich/Etage (include/exclude_area, include/exclude_floor)/exclude_entities/ausgeblendet und Labels (ab 3.1b1) filtern. */
    fun filterIds(card: JSONObject, ids: List<String>): List<String> {
        val excl = M3.list(card.optJSONArray("exclude_entities")).map { it.toString() }.toSet()
        val af = M3AreaFloor.of(card)   // include/exclude_area, include/exclude_floor (m3-cards 2.18)
        val lab = M3.labelFilter(card)
        return ids.filter { id -> id !in excl && !Registry.isHidden(id) && af.passes(Registry.areaIdOf(id)) && lab(id) }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val header = M3Header(ctx)
        f.add(header)
        val th = card.optJSONObject("thresholds")
        val tCrit = th?.optDouble("critical", 10.0) ?: 10.0
        val tLow = th?.optDouble("low", 20.0) ?: 20.0
        val tMed = th?.optDouble("medium", 40.0) ?: 40.0
        fun stageColor(s: String) = when (s) {
            "critical" -> M3.color(card.opt("critical_color")) ?: M3.HEAT
            "low" -> M3.color(card.opt("low_color")) ?: M3.SOLAR
            "medium" -> M3.color(card.opt("medium_color")) ?: M3.LIGHT
            "ok" -> M3.color(card.opt("ok_color")) ?: M3.OK
            else -> M3.color(card.opt("unavailable_color")) ?: M3.OFF
        }
        val tintPct = card.optDouble("stage_tint_opacity", 18.0).toFloat()
        val strip = card.optJSONArray("name_strip")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: STRIP
        val overrides = M3.objs(card.optJSONArray("entities")).associateBy { it.optString("entity") }
        val auto = M3.bool(card, "auto_discover", !card.has("entities"))
        var ids = if (auto) emptyList() else overrides.keys.filter { it.isNotEmpty() }

        val critChip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0); background = M3.rounded(M3.tint(M3.HEAT, 18f), 15f, ctx) }
        val critIcon = IconView(ctx, 16, false).apply { set("mdi:battery-alert-variant-outline", M3.HEAT, false) }
        val critN = M3.text(ctx, 13f, 700, M3.HEAT)
        critChip.addView(critIcon); critChip.addView(critN, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
        header.right.addView(critChip, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
        val empty = M3.text(ctx, 13f, 400, lines = 0).apply { alpha = 0.6f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)); text = M3.t(ctx, "battery_empty") }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val toggleBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(M3.tint(M3.OK, 14f)) }
        val toggleInk = M3.ink(M3.OK, M3.tint(M3.OK, 14f), 4.5)
        val tIcon = IconView(ctx, 18, false).apply { set("mdi:battery-check-outline", toggleInk, false) }
        val tLabel = M3.text(ctx, 13f, 400, toggleInk)
        val chev = IconView(ctx, 18, false).apply { set("mdi:chevron-down", toggleInk, false) }
        val toggle = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = toggleBg
            addView(tIcon); addView(tLabel, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }); addView(chev, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) }
        val compact = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        f.add(empty); f.add(list)
        f.add(toggle, LinearLayout.LayoutParams(-1, ctx.dpi(44)))
        f.add(compact)
        var expanded = false

        // show_charging (2.16.0, #112): Blitz + Chip beim Laden. Quelle charging_entity, sonst Lade-Sensor am selben Gerät
        // (binary_sensor device_class battery_charging bzw. sensor.*battery_state).
        val showCharging = card.optBoolean("show_charging", false)
        val chargeCol = M3.color(card.opt("charging_color")) ?: M3.OK
        val chargeCache = HashMap<String, String?>()
        fun chargingEntityFor(id: String): String? {
            M3.str(overrides[id] ?: JSONObject(), "charging_entity")?.let { return it }
            return chargeCache.getOrPut(id) {
                val dev = Registry.deviceOf(id) ?: return@getOrPut null
                val sib = Registry.deviceEntities()[dev].orEmpty().filter { it != id }
                sib.firstOrNull { it.startsWith("binary_sensor.") && p.state(it)?.attrs?.optString("device_class") == "battery_charging" }
                    ?: sib.firstOrNull { it.startsWith("binary_sensor.") && p.state(it) == null && it.endsWith("charging") }
                    ?: sib.firstOrNull { it.startsWith("sensor.") && it.endsWith("battery_state") }
            }
        }
        fun isCharging(cid: String): Boolean { val s = p.state(cid)?.state ?: return false
            return if (cid.startsWith("binary_sensor.")) s == "on" else s.lowercase() in CHARGING_STATES }
        fun rows(): List<Row> = ids.map { id ->
            val st = p.state(id); val o = overrides[id]
            val un = st == null || st.state == "unavailable" || st.state == "unknown"
            val v = if (un) 0.0 else if (id.startsWith("binary_sensor.")) (if (st!!.state == "on") 0.0 else 100.0) else st!!.state.toDoubleOrNull() ?: 0.0
            val stage = when { un -> "unavailable"; v < tCrit -> "critical"; v < tLow -> "low"; v < tMed -> "medium"; else -> "ok" }
            val raw = o?.optString("name")?.takeIf { it.isNotEmpty() }
            var nm = raw ?: Ha.cardName(JSONObject(), "name", st, id) ?: id
            if (raw == null) { for (pat in strip) try { nm = nm.replace(Regex(pat, RegexOption.IGNORE_CASE), "") } catch (_: Exception) {}; nm = nm.trim().ifEmpty { raw ?: id } }
            val icon = o?.optString("icon")?.takeIf { it.isNotEmpty() } ?: st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() }
                ?: if (stage == "critical") "mdi:battery-alert-variant-outline" else "mdi:battery-70"
            val ch = showCharging && !un && chargingEntityFor(id)?.let { isCharging(it) } == true
            Row(id, nm, if (ch && o?.optString("icon").isNullOrEmpty()) "mdi:battery-charging" else icon, v, un, stage, ch)
        }.sortedWith(compareBy<Row>({ !it.un }, { it.value }))

        val animate = M3.bool(card, "animation", true)
        /** Blitz vor dem Wert, „atmet“ (1,6 s, Deckkraft 1→0,55, Größe 1→0,85). */
        fun bolt(dp: Int, color: Int): View = IconView(ctx, dp, false).apply { set("mdi:lightning-bolt", color, false)
            if (animate) addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                var a: android.animation.ValueAnimator? = null
                override fun onViewAttachedToWindow(v: View) { a = android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = 1600; repeatCount = android.animation.ValueAnimator.INFINITE
                    addUpdateListener { val k = (1 - kotlin.math.cos(it.animatedFraction * 2 * Math.PI)).toFloat() / 2; v.alpha = 1f - 0.45f * k; v.scaleX = 1f - 0.15f * k; v.scaleY = v.scaleX }; start() } }
                override fun onViewDetachedFromWindow(v: View) { a?.cancel(); a = null }
            }) }
        fun fullRow(r: Row): View {
            val c = stageColor(r.stage)
            val row = M3Row(ctx, 56, 18f, 32, 12f)
            row.bindBg(); row.bindIcon(r.icon, c, tintPct)
            row.bindBar(if (r.un) null else (min(100.0, max(0.0, r.value)) / 100).toFloat(), c)
            row.middle.addView(M3.text(ctx, 13f, 500).apply { text = r.name })
            if (r.charging) {
                val cbg = M3.tint(chargeCol, 22f); val ink = M3.ink(chargeCol, cbg, 4.5)
                row.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.dpi(6), 0, ctx.dpi(10), 0); background = M3.rounded(cbg, 14f, ctx)
                    addView(bolt(16, ink)); addView(M3.text(ctx, 14f, 700, ink).apply { text = "${r.value.roundToInt()} %" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2) })
                }, LinearLayout.LayoutParams(-2, ctx.dpi(28)))
            } else row.right.addView(M3.text(ctx, 14f, 700, M3.ink(c, M3.wash, 4.5)).apply { gravity = Gravity.END; minWidth = ctx.dpi(42)
                text = if (r.un) M3.t(ctx, "battery_value_unavailable") else "${r.value.roundToInt()} %" })
            row.setOnClickListener { M3DetailSheet.open(p, card, r.id) }
            return row
        }
        fun compactRow(r: Row): View {
            val c = stageColor(r.stage)
            val pct = if (r.un) 0f else (min(100.0, max(0.0, r.value)) / 100).toFloat()
            val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(14f); setColor(M3.tint(C.TEXT, 4f)) }
            val fill = GradientDrawable().apply { cornerRadius = ctx.dpf(14f); setColor(M3.tint(c, 16f)) }
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; alpha = 0.7f
                setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                background = object : android.graphics.drawable.Drawable() {
                    override fun draw(cv: Canvas) { bg.bounds = bounds; bg.draw(cv)
                        if (pct > 0) { fill.setBounds(bounds.left, bounds.top, bounds.left + (bounds.width() * pct).roundToInt(), bounds.bottom); fill.draw(cv) } }
                    override fun setAlpha(a: Int) {}
                    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
                    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT }
                addView(M3.text(ctx, 12f, 400).apply { text = r.name }, LinearLayout.LayoutParams(0, -2, 1f))
                if (r.charging) addView(bolt(14, M3.ink(chargeCol, M3.surface, 4.5)))
                addView(M3.text(ctx, 12f, 700, if (r.charging) M3.ink(chargeCol, M3.surface, 4.5) else c).apply { gravity = Gravity.END; minWidth = ctx.dpi(34)
                    text = if (r.un) M3.t(ctx, "battery_value_unavailable") else "${r.value.roundToInt()} %" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                setOnClickListener { M3DetailSheet.open(p, card, r.id) } }
        }
        var lastKey = ""
        fun render() {
            val rs = rows()
            val key = rs.joinToString("|") { "${it.id}:${it.value}:${it.un}:${it.name}:${it.charging}" } + expanded
            if (key == lastKey) return
            lastKey = key
            val attention = rs.count { it.stage != "ok" }
            val crit = rs.count { it.stage == "critical" }
            val worst = rs.minByOrNull { ORDER[it.stage] ?: 4 }?.stage?.takeIf { (ORDER[it] ?: 4) < 4 } ?: "ok"
            val hc = stageColor(worst)
            header.bind(M3.str(card, "icon") ?: if (worst == "critical") "mdi:battery-alert-variant-outline" else "mdi:battery-70", hc, tintPct,
                M3.str(card, "name") ?: M3.t(ctx, "battery_default_name"),
                if (attention > 0) M3.t(ctx, "battery_subtitle_attention").replace("{n}", "$attention") else M3.t(ctx, "battery_subtitle_ok"))
            critChip.visibility = if (crit > 0) View.VISIBLE else View.GONE; critN.text = "$crit"
            empty.visibility = if (rs.isEmpty()) View.VISIBLE else View.GONE
            val maxV = card.optInt("max_visible", 3)
            val vis = if (maxV > 0) rs.take(maxV) else rs
            val hid = if (maxV > 0) rs.drop(maxV) else emptyList()
            list.removeAllViews()
            vis.forEachIndexed { i, r -> list.addView(fullRow(r), LinearLayout.LayoutParams(-1, ctx.dpi(56)).apply { if (i > 0) topMargin = ctx.dpi(6) }) }
            val showToggle = hid.isNotEmpty() && M3.bool(card, "show_healthy_toggle", true)
            toggle.visibility = if (showToggle) View.VISIBLE else View.GONE
            tLabel.text = if (expanded) M3.t(ctx, "battery_collapse") else M3.t(ctx, "battery_expand").replace("{n}", "${hid.size}")
            chev.rotation = if (expanded) 180f else 0f
            toggleBg.cornerRadius = ctx.dpf(if (expanded) 14f else 18f)
            compact.removeAllViews()
            if (showToggle && expanded) hid.forEachIndexed { i, r -> compact.addView(compactRow(r), LinearLayout.LayoutParams(-1, ctx.dpi(38)).apply { topMargin = ctx.dpi(if (i == 0) 2 else 6) }) }
            compact.visibility = if (compact.childCount > 0) View.VISIBLE else View.GONE
        }
        toggle.setOnClickListener { expanded = !expanded; render() }
        val bound = HashSet<String>()
        val watched = HashSet<String>()
        fun bindAll() { for (id in ids) if (bound.add(id)) p.bind(id) { render() }
            // Lade-Entitäten sind meist nicht abonniert: zusätzlich beobachten
            if (showCharging) for (id in ids) chargingEntityFor(id)?.let { cid -> if (bound.add(cid)) { p.bind(cid) { render() }
                if (p.state(cid) == null && watched.add(cid)) p.client?.watch(cid) { f.post { lastKey = ""; render() } } } } }
        render(); bindAll()
        if (auto) M3.discoverByClass(p, f, setOf("sensor", "binary_sensor"), setOf("battery")) { found ->
            val n = filterIds(card, found)
            ids = n; bindAll(); render()
        }
        return f
    }
}
