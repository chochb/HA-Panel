package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * m3-cover-card / m3-cover-card-mini (src/m3-cover-card.ts): Kopf mit Positions-Chip, Fenster-Vorschau 96 (Mini 72),
 * Tasten auf/stopp/zu (gestapelt oder nebeneinander), Positionsregler 46 (Mini 36), Lamellen; Gruppenmodus mit
 * Haupttasten und Zeilen; switch_pair (Schalter hoch/runter/stopp, optimistische Rückmeldung).
 */
object M3CoverCard : CardType {
    override val types = setOf("custom:m3-cover-card", "custom:m3-cover-card-mini")
    override val specs = mapOf(
        "custom:m3-cover-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "button_layout", "card_background", "card_version", "chip_style", "chips", "corners", "detail_mode", "detail_options", "device_class", "down_entity", "entities", "entity", "entity_type", "glass_background", "icon", "icon_attribute", "icon_entity", "icon_states", "invert_position", "mode", "name", "preview_style", "radius", "row_tap_action", "secondary_text_color", "set_on_release", "shape_by_state", "show_master", "show_preview", "show_since", "slider_style", "stop_entity", "text_color", "tile_appearance", "tilt_step", "travel_time", "up_entity"], "partial": {"tile_appearance": {"en": "Chip tiles always use the automatic look", "de": "Chip-Kacheln immer im automatischen Aussehen"}}}""",
        "custom:m3-cover-card-mini" to """{"keys": ["button_layout", "card_version", "chip_style", "chips", "detail_mode", "device_class", "down_entity", "entities", "entity", "entity_type", "icon_attribute", "icon_entity", "icon_states", "invert_position", "mode", "name", "preview_style", "row_tap_action", "set_on_release", "shape_by_state", "show_master", "show_preview", "show_since", "slider_style", "stop_entity", "tile_appearance", "tilt_step", "travel_time", "up_entity"], "partial": {"tile_appearance": {"en": "Chip tiles always use the automatic look", "de": "Chip-Kacheln immer im automatischen Aussehen"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val OPEN = 1; private const val CLOSE = 2; private const val SET_POS = 4; private const val STOP = 8
    private const val OPEN_TILT = 16; private const val CLOSE_TILT = 32; private const val SET_TILT = 128
    private val ICONS = mapOf("shutter" to "mdi:window-shutter", "blind" to "mdi:blinds-horizontal", "curtain" to "mdi:curtains",
        "awning" to "mdi:awning-outline", "shade" to "mdi:roller-shade", "garage" to "mdi:garage", "gate" to "mdi:gate",
        "door" to "mdi:door", "window" to "mdi:window-closed-variant")

    /** Zustand einer Zeile (Rollo oder Schalterpaar). */
    class Model(val entity: String, val name: String, val icon: String, val available: Boolean, val known: Boolean, val state: String,
                val position: Int?, val tilt: Int?, val features: Int, val pair: Boolean, val up: String?, val down: String?, val stop: String?)

    private class Feedback(val dir: String, val until: Long)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val mini = card.optString("type").endsWith("-mini")
        val group = card.optString("mode") == "group"
        val accent = M3.color(card.opt("accent_color")) ?: M3.COVER
        val invert = M3.bool(card, "invert_position", false)
        val feedback = HashMap<String, Feedback>()
        val f = M3Frame(p, card)

        fun deviceClass(id: String?): String = M3.str(card, "device_class") ?: id?.let { p.state(it)?.attrs?.optString("device_class") } ?: ""
        fun previewStyle(): String = card.optString("preview_style").takeIf { it in setOf("shutter", "curtain", "curtain_split") }
            ?: if (deviceClass(M3.str(card, "entity")) == "curtain") "curtain" else "shutter"
        fun iconClass(dc: String): String {
            if (group) return dc
            val s = card.optString("preview_style")
            return if (s == "curtain" || s == "curtain_split") "curtain" else if (s == "shutter" && dc == "curtain") "shutter" else dc
        }

        fun model(c: JSONObject): Model? {
            val pair = c.optString("entity_type") == "switch_pair" || (M3.str(c, "entity") == null && (M3.str(c, "up_entity") != null || M3.str(c, "down_entity") != null))
            if (pair) {
                val up = M3.str(c, "up_entity"); val down = M3.str(c, "down_entity"); val stop = M3.str(c, "stop_entity")
                val ref = (up ?: down)?.let { p.state(it) }
                return Model(up ?: down ?: M3.str(c, "entity") ?: "", M3.str(c, "name") ?: M3.str(card, "name") ?: M3.t(ctx, "cover_default_name"),
                    M3.str(c, "icon") ?: M3.str(card, "icon") ?: ICONS[iconClass(deviceClass(null))] ?: "mdi:window-shutter",
                    ref != null && ref.state != "unavailable", false, "unknown", null, null,
                    (if (up != null) OPEN else 0) or (if (down != null) CLOSE else 0) or (if (stop != null) STOP else 0), true, up, down, stop)
            }
            val id = M3.str(c, "entity") ?: return null
            val st = p.state(id) ?: return null
            var pos = st.attrs.optDouble("current_position", Double.NaN).takeIf { !it.isNaN() }?.roundToInt()
            if (pos != null && invert) pos = 100 - pos
            val tilt = st.attrs.optDouble("current_tilt_position", Double.NaN).takeIf { !it.isNaN() }?.roundToInt()
            val dc = M3.str(card, "device_class") ?: st.attrs.optString("device_class")
            return Model(id, M3.str(c, "name") ?: M3.str(card, "name") ?: st.attrs.optString("friendly_name").ifEmpty { id },
                M3.str(c, "icon") ?: M3.str(card, "icon") ?: ICONS[iconClass(dc)] ?: "mdi:window-shutter",
                st.state != "unavailable", st.state in setOf("open", "closed", "opening", "closing"), st.state, pos, tilt,
                st.attrs.optInt("supported_features", 0), false, null, null, null)
        }

        fun fb(m: Model): String? = feedback[m.entity]?.takeIf { it.until > System.currentTimeMillis() }?.dir
        fun status(m: Model): String {
            when (fb(m)) { "up" -> return M3.t(ctx, "cover_status_opening"); "down" -> return M3.t(ctx, "cover_status_closing"); "stop" -> return M3.t(ctx, "cover_status_stopped") }
            if (!m.available) return M3.t(ctx, "cover_status_unavailable")
            if (m.state == "opening") return M3.t(ctx, "cover_status_opening")
            if (m.state == "closing") return M3.t(ctx, "cover_status_closing")
            if (!m.known) return ""
            m.position?.let { return when { it <= 0 -> M3.t(ctx, "cover_status_closed"); it >= 100 -> M3.t(ctx, "cover_status_open"); else -> "${M3.t(ctx, "cover_status_open")} · $it %" } }
            return if (m.state == "closed") M3.t(ctx, "cover_status_closed") else M3.t(ctx, "cover_status_open")
        }
        fun isOpen(m: Model) = m.position?.let { it > 0 } ?: (m.state == "open" || m.state == "opening")

        var rebind: () -> Unit = {}
        fun pulse(m: Model, dir: String) {
            val travel = (card.optDouble("travel_time", 0.0) * 1000).toLong()
            val dur = if (dir == "stop") 1400L else maxOf(1400L, travel)
            feedback[m.entity] = Feedback(dir, System.currentTimeMillis() + dur)
            rebind(); f.postDelayed({ rebind() }, dur + 30)
        }
        fun callDir(m: Model, dir: String) {
            if (m.pair) {
                val t = when (dir) { "up" -> m.up; "down" -> m.down; else -> m.stop } ?: return
                p.callEntity("${M3.domain(t)}.turn_on", t); pulse(m, dir); return
            }
            p.callEntity(when (dir) { "up" -> "cover.open_cover"; "down" -> "cover.close_cover"; else -> "cover.stop_cover" }, m.entity)
            if (m.position == null) pulse(m, dir)
        }
        fun setPos(m: Model, v: Int) = p.callEntity("cover.set_cover_position", m.entity, JSONObject().put("position", if (invert) 100 - v else v))

        val textInk = M3.color(card.opt("text_color")) ?: C.TEXT
        val btnFill = M3.mix(M3.surface, C.TEXT, 0.08f)

        /** Tastenreihe; kind: stacked | side | compact. */
        class Buttons(val kind: String) : LinearLayout(ctx) {
            val open = CBtn(ctx); val stop = CBtn(ctx); val close = CBtn(ctx)
            var m: Model? = null
            init {
                orientation = if (kind == "stacked") VERTICAL else HORIZONTAL
                val all = listOf(open to "up", stop to "stop", close to "down")
                all.forEachIndexed { i, (b, dir) ->
                    val lp = if (kind == "compact") LayoutParams(ctx.dpi(40), ctx.dpi(42)) else if (kind == "stacked") LayoutParams(-1, ctx.dpi(30))
                        else LayoutParams(0, -1, 1f)
                    if (i > 0) { if (kind == "stacked") lp.topMargin = ctx.dpi(6) else lp.marginStart = ctx.dpi(6) }
                    if (kind == "stacked") b.minimumHeight = ctx.dpi(30) else if (kind == "side") b.minimumHeight = ctx.dpi(if (mini) 44 else 48)
                    addView(b, lp)
                    b.setOnClickListener { m?.let { callDir(it, dir) } }
                }
                val big = if (kind == "compact") 20f else 18f; val small = if (kind == "compact") 7f else 9f
                when (kind) {
                    "stacked" -> { open.radii(big, big, small, small); stop.radii(small, small, small, small); close.radii(small, small, big, big) }
                    else -> { open.radii(big, small, small, big); stop.radii(small, small, small, small); close.radii(small, big, big, small) }
                }
            }
            fun bind(m: Model, icons: Pair<String, String>) {
                this.m = m
                val atOpen = m.position?.let { it >= 100 } == true; val atClosed = m.position?.let { it <= 0 } == true
                val d = fb(m)
                open.visibility = if (m.features and OPEN != 0) VISIBLE else GONE
                stop.visibility = if (m.features and STOP != 0) VISIBLE else GONE
                close.visibility = if (m.features and CLOSE != 0) VISIBLE else GONE
                open.bind(icons.first, d == "up", m.available && !atOpen, btnFill, accent, textInk)
                stop.bind("mdi:stop", d == "stop", m.available, btnFill, accent, textInk)
                close.bind(icons.second, d == "down", m.available && !atClosed, btnFill, accent, textInk)
            }
        }
        fun dirIcons(m: Model): Triple<String, String, Boolean> {
            val style = if (group) (if (p.state(m.entity)?.attrs?.optString("device_class") == "curtain") "curtain" else "shutter") else previewStyle()
            return when (style) {
                "curtain" -> Triple("mdi:chevron-left", "mdi:chevron-right", true)
                "curtain_split" -> Triple("mdi:arrow-split-vertical", "mdi:arrow-collapse-horizontal", true)
                else -> Triple("mdi:chevron-up", "mdi:chevron-down", false)
            }
        }

        if (group) {
            val h = M3Header(ctx)
            f.add(h)
            val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            fun models() = M3.list(card.optJSONArray("entities")).mapNotNull { e -> model(if (e is JSONObject) e else JSONObject().put("entity", e.toString())) }
            fun callAll(dir: String) {
                val ms = models()
                val covers = ms.filter { !it.pair }.map { it.entity }
                if (covers.isNotEmpty()) p.call(when (dir) { "up" -> "cover.open_cover"; "down" -> "cover.close_cover"; else -> "cover.stop_cover" },
                    JSONObject().put("entity_id", org.json.JSONArray(covers)))
                ms.filter { it.pair && it.features and (when (dir) { "up" -> OPEN; "down" -> CLOSE; else -> STOP }) != 0 }.forEach { callDir(it, dir) }
            }
            if (card.optBoolean("show_master", true)) {
                val master = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                fun mb(icon: String?, text: String?, iconFirst: Boolean, r: FloatArray, dir: String, w: Int?): View {
                    val b = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                        background = GradientDrawable().apply { setColor(btnFill); cornerRadii = r.flatMap { listOf(ctx.dpf(it), ctx.dpf(it)) }.toFloatArray() }
                        setOnClickListener { callAll(dir) } }
                    val ic = icon?.let { IconView(ctx, 20, false).apply { set(it, textInk, false) } }
                    val t = text?.let { M3.text(ctx, 14f, 600, textInk) }?.apply { this.text = text }
                    val parts = if (iconFirst) listOfNotNull(ic, t) else listOfNotNull(t, ic)
                    parts.forEachIndexed { i, v -> b.addView(v, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = ctx.dpi(6) }) }
                    master.addView(b, (if (w != null) LinearLayout.LayoutParams(ctx.dpi(w), ctx.dpi(54)) else LinearLayout.LayoutParams(0, ctx.dpi(54), 1f))
                        .apply { if (master.childCount > 0) marginStart = ctx.dpi(6) })
                    return b
                }
                mb("mdi:chevron-up", M3.t(ctx, "cover_all"), true, floatArrayOf(27f, 12f, 12f, 27f), "up", null)
                mb("mdi:stop", null, true, floatArrayOf(12f, 12f, 12f, 12f), "stop", 62)
                mb("mdi:chevron-down", M3.t(ctx, "cover_all"), false, floatArrayOf(12f, 27f, 27f, 12f), "down", null)
                f.add(master)
            }
            f.add(rows)
            class GRow : FrameLayout(ctx) {
                val bar = View(ctx)
                val name = M3.text(ctx, 13f, 600, textInk)
                val stat = M3.text(ctx, 10f, 400, textInk).apply { alpha = 0.5f }
                val btns = Buttons("compact")
                var m: Model? = null
                init {
                    background = GradientDrawable().apply { setColor(M3.mix(M3.surface, C.TEXT, 0.06f)); cornerRadius = ctx.dpf(18f) }
                    clipToOutline = true
                    minimumHeight = ctx.dpi(54)
                    addView(bar, LayoutParams(0, -1))
                    val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(ctx.dpi(10), ctx.dpi(14), ctx.dpi(10), ctx.dpi(14)) } // gemessen: HA-Zeile 70 bei Tasten 42
                    val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(stat)
                        setOnClickListener { val mm = m ?: return@setOnClickListener
                            if (card.optString("row_tap_action") == "toggle") p.callEntity("cover.toggle", mm.entity) else M3DetailSheet.open(p, card, mm.entity) } }
                    line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                    line.addView(btns, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
                    addView(line, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                }
                fun bind(m: Model) {
                    this.m = m
                    alpha = if (m.available) 1f else 0.4f
                    name.text = m.name
                    val s = status(m); stat.text = s; stat.visibility = if (s.isEmpty()) GONE else VISIBLE
                    bar.setBackgroundColor(M3.mix(M3.surface, accent, 0.14f))
                    val pos = m.position
                    bar.visibility = if (pos != null) VISIBLE else GONE
                    post { (bar.layoutParams as LayoutParams).width = ((pos ?: 0) / 100f * width).roundToInt(); bar.requestLayout() }
                    val ic = dirIcons(m); btns.bind(m, ic.first to ic.second)
                }
            }
            val rowViews = ArrayList<GRow>()
            rebind = {
                val ms = models()
                while (rowViews.size < ms.size) { val r = GRow(); rowViews += r
                    rows.addView(r, LinearLayout.LayoutParams(-1, -2).apply { if (rows.childCount > 0) topMargin = ctx.dpi(6) }) }
                rowViews.forEachIndexed { i, r -> if (i < ms.size) { r.visibility = View.VISIBLE; r.bind(ms[i]) } else r.visibility = View.GONE }
                val openN = ms.count { isOpen(it) }
                // icon_states im Gruppenmodus (m3-cards 2.18, #156): ohne eigene Abdeckung nur über icon_entity
                val rule = card.optJSONArray("icon_states")?.takeIf { it.length() > 0 }?.let { rules -> M3.str(card, "icon_entity")?.let { p.state(it) }?.let { st ->
                    val attr = M3.str(card, "icon_attribute")
                    val raw = if (attr != null) st.attrs.opt(attr)?.takeIf { it != JSONObject.NULL }?.toString() else st.state
                    raw?.let { M3StateRules.find(rules, it) } } }
                val icon = rule?.let { M3.str(it, "icon") } ?: M3.str(card, "icon") ?: ICONS[iconClass(deviceClass(null))] ?: "mdi:window-shutter"
                h.bind(icon, rule?.let { M3.color(it.opt("color")) } ?: accent, 20f, M3.str(card, "name") ?: M3.t(ctx, "cover_group_default_name"),
                    M3.t(ctx, "cover_group_subtitle", "n" to ms.size, "m" to openN), if (M3.bool(card, "shape_by_state", false)) openN > 0 else null)
            }
            val ids = M3.list(card.optJSONArray("entities")).flatMap { e -> if (e is JSONObject) listOfNotNull(M3.str(e, "entity"), M3.str(e, "up_entity"), M3.str(e, "down_entity")) else listOf(e.toString()) }
            val ids2 = ids + listOfNotNull(M3.str(card, "icon_entity"))
            if (ids2.isEmpty()) rebind() else ids2.distinct().forEach { p.bind(it) { rebind() } }
            return f
        }

        // Einzelmodus
        val pair = card.optString("entity_type") == "switch_pair"
        val mainId = M3.str(card, "entity") ?: M3.str(card, "up_entity") ?: M3.str(card, "down_entity") ?: return null
        val h = M3Header(ctx)
        val chip = M3.text(ctx, 14f, 700).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); visibility = View.GONE }
        h.right.addView(chip, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
        f.add(h)
        h.setOnClickListener { M3DetailSheet.open(p, card, mainId) }
        val showPreview = card.optBoolean("show_preview", true) && !pair
        val preview = Preview(ctx, accent).also { it.mini = mini }
        val layout = card.optString("button_layout", "auto")
        val side = mini || layout == "side" || (layout != "stacked" && previewStyle() != "shutter")
        val btns = Buttons(if (side) "side" else "stacked")
        val slider = CoverSlider(ctx, accent, if (mini) 36 else 46, card.optString("slider_style") == "wavy")
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        if (mini) {
            val pv = (ctx.dpi(72))
            if (showPreview) body.addView(preview, LinearLayout.LayoutParams(pv, pv))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                addView(btns, LinearLayout.LayoutParams(-1, ctx.dpi(44))); addView(slider, LinearLayout.LayoutParams(-1, ctx.dpi(36))) }
            body.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { if (showPreview) marginStart = ctx.dpi(8) })
            f.add(body)
        } else {
            if (showPreview) body.addView(preview, LinearLayout.LayoutParams(ctx.dpi(96), ctx.dpi(96)))
            body.addView(btns, LinearLayout.LayoutParams(0, if (side) ctx.dpi(48) else -2, 1f).apply { if (showPreview) marginStart = ctx.dpi(12); gravity = Gravity.CENTER_VERTICAL })
            f.add(body)
            f.add(slider, LinearLayout.LayoutParams(-1, ctx.dpi(46)))
        }
        // Lamellen
        val tiltRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        val tiltLabel = M3.text(ctx, 13f, 400, textInk).apply { alpha = 0.8f; text = M3.t(ctx, "cover_tilt") }
        val tiltVal = M3.text(ctx, 15f, 700, accent).apply { gravity = Gravity.CENTER }
        val tA = CBtn(ctx).apply { radii(8f, 8f, 8f, 8f) }; val tB = CBtn(ctx).apply { radii(8f, 8f, 8f, 8f) }
        tiltRow.addView(tiltLabel, LinearLayout.LayoutParams(0, -2, 1f))
        tiltRow.addView(tA, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(40)))
        tiltRow.addView(tiltVal, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6); marginEnd = ctx.dpi(6) })
        tiltRow.addView(tB, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(40)))
        f.add(tiltRow)
        var cur: Model? = null
        val step = card.optInt("tilt_step", 15)
        tA.setOnClickListener { val m = cur ?: return@setOnClickListener
            if (m.features and SET_TILT != 0) p.callEntity("cover.set_cover_tilt_position", m.entity, JSONObject().put("tilt_position", ((m.tilt ?: 0) - step).coerceIn(0, 100)))
            else p.callEntity("cover.close_cover_tilt", m.entity) }
        tB.setOnClickListener { val m = cur ?: return@setOnClickListener
            if (m.features and SET_TILT != 0) p.callEntity("cover.set_cover_tilt_position", m.entity, JSONObject().put("tilt_position", ((m.tilt ?: 0) + step).coerceIn(0, 100)))
            else p.callEntity("cover.open_cover_tilt", m.entity) }
        slider.onMove = { v -> cur?.let { m -> h.sub.text = "${M3.t(ctx, "cover_status_open")} · $v %"; chip.text = "$v %"; preview.set(100 - v, false, previewStyle()) } }
        slider.onCommit = { v -> cur?.let { setPos(it, v) } }
        slider.onRelease = M3.bool(card, "set_on_release", false)

        // icon_states / icon_entity / icon_attribute (m3-cards 2.18, #156): Kopf-Icon und seine Farbe nach Zustand; die
        // Bedienelemente behalten den Akzent. Ohne eigene Entität (Schalterpaar) nur mit icon_entity.
        fun iconRule(): JSONObject? {
            val rules = card.optJSONArray("icon_states")?.takeIf { it.length() > 0 } ?: return null
            val own = if (!pair) M3.str(card, "entity") else null
            val eid = M3.str(card, "icon_entity") ?: own ?: return null
            val st = p.state(eid) ?: return null
            val attr = M3.str(card, "icon_attribute")
            var raw = if (attr != null) st.attrs.opt(attr)?.takeIf { it != JSONObject.NULL }?.toString() ?: return null else st.state
            if (attr == "current_position" && eid == own && M3.bool(card, "invert_position", false)) raw.toDoubleOrNull()?.let { raw = (100 - Math.round(it)).toString() }
            return M3StateRules.find(rules, raw)
        }
        // show_since (#139): „Geschlossen · seit 12:00“ – heute Uhrzeit, innerhalb einer Woche Wochentag, sonst Datum
        fun since(m: Model): String? {
            if (!M3.bool(card, "show_since", false) || !m.available || !m.known || m.state == "opening" || m.state == "closing") return null
            val lc = p.state(m.entity)?.lc?.takeIf { it > 0 } ?: return null
            val then = (lc * 1000).toLong()
            val day = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
            val sk = when { then >= day -> "jjmm"; then >= day - 6 * 86_400_000L -> "EEEjjmm"; else -> "MMMd" }
            return M3.t(ctx, "lock_since", "time" to M3.fmt(then, sk, card, ctx))
        }
        // chips (#155): Werte und Tasten am Fuß der Karte wie bei der Gerätekarte
        val chipBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val chipCfg = M3.objs(card.optJSONArray("chips"))
        rebind = {
            val m = model(card)
            if (m == null) { h.bind("mdi:alert-circle", M3.ALERT, 20f, mainId, M3.t(ctx, "cover_status_unavailable")) }
            else {
                cur = m
                val rule = iconRule()
                val iconAccent = rule?.let { M3.color(it.opt("color")) } ?: accent
                h.bind(M3.str(rule ?: JSONObject(), "icon") ?: m.icon, iconAccent, 20f, m.name, listOfNotNull(status(m), since(m)).joinToString(" · "),
                    if (M3.bool(card, "shape_by_state", false)) m.available && isOpen(m) else null)
                val ink = M3.ink(iconAccent, M3.tint(iconAccent, 20f))
                val pos = if (slider.isDragging) slider.value else m.position
                chip.visibility = if (m.position != null) View.VISIBLE else View.GONE
                chip.text = "$pos %"; chip.background = M3.rounded(M3.mix(M3.surface, ink, 0.2f), 15f, ctx); chip.setTextColor(ink)
                body.alpha = if (m.available) 1f else 0.4f
                body.isEnabled = m.available
                val ic = dirIcons(m); btns.bind(m, ic.first to ic.second)
                if (showPreview) {
                    val covered = m.position?.let { 100 - it } ?: if (!m.known) 50 else if (m.state == "closed") 100 else 0
                    if (!slider.isDragging) preview.set(covered, m.position == null && !m.known, previewStyle())
                }
                slider.visibility = if (m.features and SET_POS != 0) View.VISIBLE else View.GONE
                if (!slider.isDragging) slider.set(m.position ?: 0)
                slider.isEnabled = m.available
                val hasSet = m.features and SET_TILT != 0; val hasBtns = m.features and (OPEN_TILT or CLOSE_TILT) != 0
                tiltRow.visibility = if (hasSet || hasBtns) View.VISIBLE else View.GONE
                tiltVal.visibility = if (hasSet) View.VISIBLE else View.GONE
                tiltVal.text = "${m.tilt ?: 0}°"
                tA.bind(if (hasSet) "mdi:minus" else "mdi:menu-down", false, true, btnFill, accent, textInk)
                tB.bind(if (hasSet) "mdi:plus" else "mdi:menu-up", false, true, btnFill, accent, textInk)
            }
        }
        if (chipCfg.isNotEmpty()) { f.add(chipBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(10) })
            val inner = rebind
            rebind = { inner(); chipBox.removeAllViews(); M3ApplianceCard.infoChips(p, card, chipCfg, accent)?.let { chipBox.addView(it) }; chipBox.visibility = if (chipBox.childCount > 0) View.VISIBLE else View.GONE } }
        val ids = listOfNotNull(M3.str(card, "entity"), M3.str(card, "up_entity"), M3.str(card, "down_entity"), M3.str(card, "icon_entity")) + chipCfg.mapNotNull { M3.str(it, "entity") }
        ids.distinct().forEach { p.bind(it) { rebind() } }
        return f
    }

    /** Taste mit eigenen Eckradien; aktiv = Akzentfläche, deaktiviert 35 %. */
    class CBtn(ctx: Context) : FrameLayout(ctx) {
        private val bg = GradientDrawable()
        val icon = IconView(ctx, 22, false).apply { gravity = Gravity.CENTER }
        init { background = bg; addView(icon, LayoutParams(-1, -1)) }
        fun radii(tl: Float, tr: Float, br: Float, bl: Float) {
            bg.cornerRadii = floatArrayOf(tl, tl, tr, tr, br, br, bl, bl).map { context.dpf(it) }.toFloatArray()
        }
        fun bind(iconName: String, active: Boolean, enabled: Boolean, fill: Int, accent: Int, ink: Int) {
            bg.setColor(if (active) accent else fill)
            icon.set(iconName, if (active) 0xFF14201B.toInt() else ink, false)
            isEnabled = enabled; alpha = if (enabled) 1f else 0.35f
        }
    }

    /** Fenster-Vorschau: Rahmen Akzent 35 %, Verlauf, Behang mit Streifen (oben oder seitlich, geteilt). */
    class Preview(ctx: Context, private val accent: Int) : View(ctx) {
        var mini = false
        private var covered = 0f; private var neutral = false; private var style = "shutter"
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val clip = Path(); private val rect = RectF()
        private var anim: android.animation.ValueAnimator? = null
        fun set(c: Int, neutral: Boolean, style: String) {
            this.neutral = neutral; this.style = style
            val to = c.coerceIn(0, 100).toFloat()
            if (to == covered) { invalidate(); return }
            anim?.cancel()
            anim = android.animation.ValueAnimator.ofFloat(covered, to).apply { duration = 400
                interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener { covered = it.animatedValue as Float; invalidate() }; start() }
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val r = (if (mini) 16f else 20f) * d; val bw = 2f * d
            val w = width.toFloat(); val h = height.toFloat()
            rect.set(bw / 2, bw / 2, w - bw / 2, h - bw / 2)
            clip.reset(); clip.addRoundRect(rect, r, r, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            // Verlauf 160°
            val a = Math.toRadians(160.0 - 90.0)
            val cx = w / 2; val cy = h / 2; val len = (abs(w * sin(a)) + abs(h * cos(a))).toFloat() / 2
            pnt.shader = LinearGradient(cx - (cos(a) * len).toFloat(), cy - (sin(a) * len).toFloat(), cx + (cos(a) * len).toFloat(), cy + (sin(a) * len).toFloat(),
                HaUi.alpha(accent, 0.12f), HaUi.alpha(C.TEXT, 0.04f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, pnt); pnt.shader = null
            val curtain = style != "shutter"
            fun panel(l: Float, t: Float, rr: Float, b: Float) {
                if (rr <= l || b <= t) return
                if (neutral) {
                    pnt.color = HaUi.alpha(C.TEXT, 0.14f); pnt.strokeWidth = 6f * d / 1.414f * 1.414f; pnt.style = Paint.Style.STROKE
                    c.save(); c.clipRect(l, t, rr, b)
                    var x = -h; while (x < w + h) { c.drawLine(x, h, x + h, 0f, pnt); x += 12f * d * 1.414f }
                    c.restore(); pnt.style = Paint.Style.FILL; return
                }
                pnt.color = M3.mix(M3.surface, C.TEXT, 0.22f); c.drawRect(l, t, rr, b, pnt)
                pnt.color = HaUi.alpha(C.TEXT, 0.34f)
                if (curtain) { var x = l; while (x < rr) { c.drawRect(x, t, min(rr, x + 4f * d), b, pnt); x += 7f * d } }
                else { var y = t; while (y < b) { c.drawRect(l, y, rr, min(b, y + 4f * d), pnt); y += 7f * d } }
            }
            val k = covered / 100f
            when (style) {
                "curtain_split" -> { panel(0f, 0f, w * k / 2, h); panel(w - w * k / 2, 0f, w, h) }
                "curtain" -> panel(0f, 0f, w * k, h)
                else -> panel(0f, 0f, w, h * k)
            }
            c.restore()
            pnt.style = Paint.Style.STROKE; pnt.strokeWidth = bw; pnt.color = M3.mix(M3.surface, accent, 0.35f)
            c.drawRoundRect(rect, r, r, pnt); pnt.style = Paint.Style.FILL
        }
    }

    /** Positionsregler: Spur 12 (Text 12 %), Füllung Akzent (wavy: Welle 50 %), Griff 5×28 in Textfarbe. */
    class CoverSlider(ctx: Context, private val accent: Int, hDp: Int, private val wavy: Boolean) : View(ctx) {
        var onMove: ((Int) -> Unit)? = null
        var onCommit: ((Int) -> Unit)? = null
        /** set_on_release (2.20, #169): beim Ziehen folgen nur Griff und Vorschau, gesendet wird einmal beim Loslassen. */
        var onRelease = false
        private var pos = 0
        private var drag: Int? = null
        private var settle = 0L
        private var lastSent = 0L
        private var downX = 0f; private var downY = 0f; private var decided = false; private var horiz = false
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rr = RectF()
        val isDragging: Boolean get() = drag != null || System.currentTimeMillis() < settle
        val value: Int get() = drag ?: pos
        init { minimumHeight = ctx.dpi(hDp) }
        fun set(v: Int) { pos = v.coerceIn(0, 100); invalidate() }
        private fun at(x: Float) = (x / width * 100).roundToInt().coerceIn(0, 100)
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!isEnabled) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; decided = false; horiz = false; parent?.requestDisallowInterceptTouchEvent(true); return true }
                MotionEvent.ACTION_MOVE -> {
                    if (!decided) {
                        val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                        if (dx < slop && dy < slop) return true
                        decided = true; horiz = dx >= dy
                        if (!horiz) { parent?.requestDisallowInterceptTouchEvent(false); return false }
                    }
                    if (!horiz) return false
                    val v = at(e.x); drag = v; onMove?.invoke(v); invalidate()
                    val now = System.currentTimeMillis()
                    if (!onRelease && now - lastSent >= 200) { lastSent = now; onCommit?.invoke(v) }
                }
                MotionEvent.ACTION_UP -> {
                    if (!decided || horiz) { val v = at(e.x); drag = null; pos = v; settle = System.currentTimeMillis() + 600; onMove?.invoke(v); onCommit?.invoke(v); invalidate() }
                }
                MotionEvent.ACTION_CANCEL -> { drag = null; invalidate() }
            }
            return true
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val w = width.toFloat(); val mid = height / 2f; val th = 12f * d
            val v = (drag ?: pos) / 100f
            pnt.style = Paint.Style.FILL
            pnt.color = M3.mix(M3.surface, C.TEXT, 0.12f); rr.set(0f, mid - th / 2, w, mid + th / 2); c.drawRoundRect(rr, th / 2, th / 2, pnt)
            if (v > 0f) {
                pnt.color = accent; rr.set(0f, mid - th / 2, w * v, mid + th / 2); c.drawRoundRect(rr, th / 2, th / 2, pnt)
                if (wavy) {
                    c.save(); c.clipRect(rr)
                    pnt.style = Paint.Style.STROKE; pnt.strokeWidth = 2f * d * (th / (12f * d)); pnt.strokeCap = Paint.Cap.ROUND
                    pnt.color = HaUi.alpha(M3.ink(accent, accent), 0.5f)
                    val path = Path(); val wl = w / 200f * 22f; val amp = 4f / 12f * th / 2
                    var x = 0f; path.moveTo(0f, mid)
                    while (x <= w) { path.lineTo(x, mid + amp * sin(x / wl * 2 * Math.PI).toFloat()); x += 2f }
                    c.drawPath(path, pnt); c.restore(); pnt.style = Paint.Style.FILL
                }
            }
            val hw = 5f * d; val hh = 28f * d; val hx = (w * v).coerceIn(hw / 2, w - hw / 2)
            pnt.color = C.TEXT; rr.set(hx - hw / 2, mid - hh / 2, hx + hw / 2, mid + hh / 2); c.drawRoundRect(rr, 2.5f * d, 2.5f * d, pnt)
        }
    }
}
