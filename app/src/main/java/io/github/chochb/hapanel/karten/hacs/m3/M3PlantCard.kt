package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-plant-card (m3-cards 2.20, src/m3-plant-card.ts, shared/plants.ts, #165): Bodenfeuchte je Pflanze, die durstigste oben.
 * Kopf mit Zähler-Chip „überfällig“ (32), Zeilen min 64/18 mit Feuchte-Mulde 42 (Form je Zustand, Welle bis zur Feuchte,
 * gestrichelte Mindestlinie), Name 15/700, Status 13, Prozent 20/700 + „min“, Ventil-Knopf 44 (Kreis → R14 beim Gießen).
 * Gruppen je Bereich/Etage mit Temperatur/Feuchte des Bereichs und „Alle gießen“. Kompakt: row, tile, pill; expand_on_tap.
 */
object M3PlantCard : CardType {
    override val types = setOf("custom:m3-plant-card")
    override val specs = mapOf("custom:m3-plant-card" to """{"keys": ["animation", "areas", "auto_discover", "card_background", "card_version", "confirm_watering", "corners", "detail_mode", "detail_options", "dry_color", "exclude_area", "exclude_entities", "exclude_floor", "exclude_label", "expand_on_tap", "glass_background", "group_by", "icon", "include_area", "include_floor", "include_label", "layout", "max_visible", "moisture_max", "moisture_threshold", "name", "notify_automation_id", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_time", "notify_title", "notify_weekday", "ok_color", "overdue_after", "overdue_color", "plants", "radius", "secondary_text_color", "show_environment", "sort", "tap_action", "text_color", "wet_color"]}""")
    override fun defaultSize(card: JSONObject) = when (card.optString("layout")) { "tile", "pill" -> SectionGrid.LP(6, 0); else -> SectionGrid.LP(12, 0) }
    override fun minSize(card: JSONObject) = when (card.optString("layout")) { "tile" -> SectionGrid.LP(4, 0); "pill" -> SectionGrid.LP(3, 0); else -> SectionGrid.LP(6, 0) }

    private const val DASH = "–"
    private const val HOUR = 3_600_000L
    private const val HISTORY_DAYS = 14
    private val SHAPE = mapOf("ok" to "squircle", "dry" to "cookie", "overdue" to "flower", "wet" to "scallop", "unknown" to "squircle")

    // ---- Logik (shared/plants.ts) --------------------------------------------------------------------------------

    /** Bodenfeuchte in %: Zustand eines Feuchtesensors oder Attribut moisture einer plant.*-Entität. */
    fun moistureOf(id: String, state: String?, attrs: JSONObject?): Double? {
        val raw: Any? = if (id.startsWith("plant.")) attrs?.opt("moisture") else state
        val v = when (raw) { is Number -> raw.toDouble(); is String -> raw.trim().toDoubleOrNull(); else -> null }
        return v?.takeIf { it.isFinite() }
    }

    /** Seit wann unter [threshold] (Verlaufszeilen älteste zuerst: s, lc/lu in Sekunden); nie darüber im Fenster → Fensterbeginn. */
    fun drySince(rows: List<Pair<String?, Double?>>, threshold: Double, windowStart: Long): Long {
        var since: Long? = null
        for (i in rows.indices.reversed()) {
            val v = rows[i].first?.trim()?.toDoubleOrNull() ?: continue
            val at = rows[i].second?.let { (it * 1000).toLong() }
            if (v >= threshold) return since ?: at ?: windowStart
            if (at != null) since = at
        }
        return since ?: windowStart
    }

    fun state(moisture: Double?, threshold: Double, max: Double?, drySince: Long?, overdueMs: Long, now: Long): String = when {
        moisture == null -> "unknown"
        moisture < threshold -> if (drySince != null && now - drySince >= overdueMs) "overdue" else "dry"
        max != null && moisture > max -> "wet"
        else -> "ok"
    }

    class Row(val entity: String, val name: String, val icon: String, val areaId: String?, val moisture: Double?, val threshold: Double,
              val ownThreshold: Boolean, val state: String, val drySince: Long?, val valve: String?)

    private val URGENCY = mapOf("overdue" to 0, "dry" to 1, "wet" to 2, "ok" to 3, "unknown" to 4)

    /** thirst: überfällig (am längsten trocken oben), trocken (am weitesten unter Minimum), zu nass, gut (am nächsten am Minimum), unbekannt. */
    fun sort(rows: List<Row>, mode: String, areaOrder: Comparator<String?>? = null): List<Row> {
        val byName = Comparator<Row> { a, b -> a.name.compareTo(b.name, true) }
        fun margin(r: Row) = (r.moisture ?: Double.POSITIVE_INFINITY) - r.threshold
        return when (mode) {
            "name" -> rows.sortedWith(byName)
            "moisture" -> rows.sortedWith(compareBy<Row> { it.moisture ?: Double.POSITIVE_INFINITY }.then(byName))
            "area" -> rows.sortedWith(Comparator<Row> { a, b -> areaOrder?.compare(a.areaId, b.areaId) ?: (Registry.areaName(a.areaId ?: "") ?: "").compareTo(Registry.areaName(b.areaId ?: "") ?: "") }.then(byName))
            else -> rows.sortedWith(Comparator { a, b ->
                val u = URGENCY.getValue(a.state) - URGENCY.getValue(b.state)
                if (u != 0) return@Comparator u
                val c = when (a.state) { "overdue" -> (a.drySince ?: 0L).compareTo(b.drySince ?: 0L); "wet" -> margin(b).compareTo(margin(a)); else -> margin(a).compareTo(margin(b)) }
                if (c != 0) c else byName.compare(a, b) })
        }
    }

    fun isWatering(state: String?) = state == "on" || state == "open" || state == "opening"

    /** Dienst zum Starten/Stoppen: valve open/close_valve, script/scene turn_on, button press, sonst turn_on/off. */
    fun waterService(entity: String, start: Boolean): String {
        val d = entity.substringBefore('.')
        return when (d) { "valve" -> "valve.${if (start) "open_valve" else "close_valve"}"; "button" -> "button.press"; "script", "scene" -> "$d.turn_on"
            else -> "$d.${if (start) "turn_on" else "turn_off"}" }
    }

    /** Minuten bis Gießende, wo das Gerät es sagt: Dauer „0:04:30“ oder Endzeit. Nackte Zahlen bleiben unbeachtet. */
    fun wateringMinutesLeft(attrs: JSONObject?, now: Long): Int? {
        if (attrs == null) return null
        for (k in listOf("remaining_time", "remaining", "time_remaining")) { val v = attrs.opt(k)
            if (v is String && Regex("""^\d+:\d{2}:\d{2}$""").matches(v)) { val (h, m, s) = v.split(":").map { it.toInt() }; return Math.ceil((h * 3600 + m * 60 + s) / 60.0).toInt() } }
        val end = (attrs.opt("end_time") ?: attrs.opt("finishes_at"))?.toString()?.let { HaTime.parseMs(it) } ?: return null
        return if (end > now) Math.ceil((end - now) / 60000.0).toInt() else null
    }

    /** Entitäten, die die Karte über die gewöhnlichen Schlüssel hinaus braucht (Ventile je Pflanze und Bereich). */
    fun watched(card: JSONObject): List<String> {
        val plants = M3.objs(card.optJSONArray("plants"))
        val env = if (card.optString("group_by") in setOf("area", "floor")) plants.mapNotNull { M3.str(it, "area") ?: M3.str(it, "entity")?.let { e -> Registry.areaIdOf(e) } }.distinct()
            .flatMap { a -> Registry.areaEntry(a)?.let { e -> listOf("temperature_entity_id", "humidity_entity_id").mapNotNull { k -> e.optString(k).takeIf { it.isNotEmpty() && it != "null" } } } ?: emptyList() } else emptyList()
        return (plants.mapNotNull { M3.str(it, "valve") } + M3.objs(card.optJSONArray("areas")).mapNotNull { M3.str(it, "valve") } + env).distinct()
    }

    // ---- Ansicht -----------------------------------------------------------------------------------------------

    /** Feuchte-Mulde: Form je Zustand, von unten bis zur Feuchte gefüllt (Welle), gestrichelte Mindestlinie, Symbol darauf. */
    private class Well(ctx: Context, val sizeDp: Int, val compact: Boolean) : FrameLayout(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val clip = Path(); private val wave = Path()
        private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val icon = IconView(ctx, Math.round(sizeDp * 0.5f), false).apply { gravity = Gravity.CENTER }
        private var shape = "squircle"; private var level = 0f; private var thr = 0f; private var color = 0; private var bg = 0; private var overdue = false
        init { setWillNotDraw(false); addView(icon, LayoutParams(-1, -1)) }
        fun set(r: Row, c: Int) {
            shape = SHAPE[r.state] ?: "squircle"; color = c; overdue = r.state == "overdue"
            level = ((r.moisture ?: 0.0).coerceIn(0.0, 100.0) / 100).toFloat(); thr = (r.threshold / 100).toFloat()
            val solid = M3.fill(c)
            bg = if (overdue) solid else M3.tint(c, 18f)
            val ink = if (overdue) (if (M3.contrast(solid, 0xFF1C1C1C.toInt()) >= M3.contrast(solid, 0xFFFFFFFF.toInt())) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()) else M3.ink(c, bg, 3.0)
            icon.set(if (overdue) "mdi:water-alert" else r.icon, ink, false); invalidate()
        }
        override fun onDraw(c: Canvas) {
            val s = width.toFloat(); if (s <= 0) return
            clip.reset()
            if (shape == "squircle") { val r = s * 0.36f; clip.addRoundRect(RectF(0f, 0f, s, s), r, r, Path.Direction.CW) }
            else M3Shapes.path(shape, s / 2, s / 2, M3Shapes.fitted(s, shape, 1f), 0f, clip)
            c.save(); c.clipPath(clip)
            p.color = bg; c.drawRect(0f, 0f, s, s, p)
            if (!overdue) {
                val y = s * (1 - level); val amp = if (level > 0.02f && level < 0.98f) 1.6f * s / 42 else 0f
                wave.reset(); wave.moveTo(0f, y); var x = 0f
                while (x <= s) { wave.lineTo(x, y + Math.sin(x / s * Math.PI * 3).toFloat() * amp); x += s / 21 }
                wave.lineTo(s, s); wave.lineTo(0f, s); wave.close()
                p.color = color; p.alpha = (255 * 0.55f).toInt(); c.drawPath(wave, p); p.alpha = 255
                if (!compact) { val d = s / 42; dash.color = color; dash.strokeWidth = 1.2f * d; dash.pathEffect = DashPathEffect(floatArrayOf(3 * d, 2.5f * d), 0f)
                    val ty = s * (1 - thr); c.drawLine(0f, ty, s, ty, dash) }
            }
            c.restore()
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val layout = card.optString("layout").takeIf { it in setOf("row", "tile", "pill") } ?: "full"
        val colors = mapOf("ok" to (M3.color(card.opt("ok_color")) ?: M3.OK), "dry" to (M3.color(card.opt("dry_color")) ?: M3.SOLAR),
            "overdue" to (M3.color(card.opt("overdue_color")) ?: M3.HEAT), "wet" to (M3.color(card.opt("wet_color")) ?: M3.COOL), "unknown" to M3.OFF)
        val entries = M3.objs(card.optJSONArray("plants")).filter { it.optString("entity").isNotEmpty() }.associateBy { it.optString("entity") }
        val areaCfg = M3.objs(card.optJSONArray("areas")).associateBy { it.optString("area") }
        val auto = M3.bool(card, "auto_discover", false)
        val groupBy = card.optString("group_by").takeIf { it == "area" || it == "floor" }
        var discovered: List<String> = emptyList()
        val drySinceMap = HashMap<String, Long>()
        var expanded = false; var showFull = false
        val fullRadius = f.radii[0]; val pad0 = f.paddingTop
        var pillShape = false
        val wetC = colors.getValue("wet")

        fun ids(): List<String> {
            val own = entries.keys.toList()
            if (!auto) return own
            val excl = M3.list(card.optJSONArray("exclude_entities")).map { it.toString() }.toSet()
            return (own + discovered.filter { it !in excl }).distinct()
        }
        fun threshold(id: String) = entries[id]?.optDouble("threshold")?.takeIf { !it.isNaN() } ?: card.optDouble("moisture_threshold").takeIf { !it.isNaN() } ?: 30.0
        fun areaOf(id: String) = M3.str(entries[id] ?: JSONObject(), "area") ?: Registry.areaIdOf(id)
        fun rows(now: Long): List<Row> {
            val overdueDef = card.optDouble("overdue_after").takeIf { !it.isNaN() } ?: 24.0
            val list = ids().map { id ->
                val st = p.state(id); val e = entries[id] ?: JSONObject()
                val m = moistureOf(id, st?.state, st?.attrs); val thr = threshold(id)
                val since = drySinceMap[id]
                val s = state(m, thr, e.optDouble("max").takeIf { !it.isNaN() } ?: card.optDouble("moisture_max").takeIf { !it.isNaN() },
                    if (m != null && m < thr) since else null, ((e.optDouble("overdue_after").takeIf { !it.isNaN() } ?: overdueDef) * HOUR).toLong(), now)
                Row(id, M3.str(e, "name") ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id,
                    M3.str(e, "icon") ?: st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() } ?: "mdi:sprout-outline",
                    areaOf(id), m, thr, e.has("threshold"), s, if (s == "dry" || s == "overdue") since else null, M3.str(e, "valve"))
            }
            return sort(list, card.optString("sort", "thirst"), M3AreaFloor.areaOrder())
        }
        fun pct(v: Double?) = if (v == null) DASH else java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 0 }.format(v)
        fun status(r: Row, now: Long) = when (r.state) {
            "overdue" -> M3.t(ctx, "plant_overdue").replace("{t}", r.drySince?.let { M3Held.heldFor(ctx, it, now) } ?: DASH)
            "dry" -> r.drySince?.let { M3.t(ctx, "plant_dry_since").replace("{t}", M3Held.heldFor(ctx, it, now)) } ?: M3.t(ctx, "plant_dry")
            "wet" -> M3.t(ctx, "plant_wet"); "ok" -> M3.t(ctx, "plant_ok"); else -> M3.t(ctx, "plant_unknown") }
        fun act() { card.optJSONObject("tap_action")?.let { M3.run(p, it, null, card = card) } }
        fun water(valve: String, label: String) {
            val running = isWatering(p.state(valve)?.state)
            val go = { p.callEntity(waterService(valve, !running), valve) }
            if (running || !M3.bool(card, "confirm_watering", true)) { go(); return }
            val d = M3SheetDialog(p, card, M3.t(ctx, "plant_water_confirm").replace("{name}", label), "mdi:watering-can-outline", wetC)
            d.footerAction(M3.t(ctx, "plant_cancel"), false) { d.dismiss() }; d.footerAction(M3.t(ctx, "plant_water"), true) { d.dismiss(); go() }; d.show()
        }
        fun ink(bg: Int) = if (M3.contrast(bg, 0xFF1C1C1C.toInt()) >= M3.contrast(bg, 0xFFFFFFFF.toInt())) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()
        fun well(r: Row, sz: Int, compact: Boolean) = Well(ctx, sz, compact).apply { set(r, colors.getValue(r.state)) }

        fun rowView(r: Row, showArea: Boolean, now: Long): View {
            val color = colors.getValue(r.state)
            val vst = r.valve?.let { p.state(it) }; val running = isWatering(vst?.state)
            val left = if (running) wateringMinutesLeft(vst?.attrs, now) else null
            val rowBg = if (r.state == "overdue") M3.tint(color, 14f) else M3.tint(C.TEXT, 6f)
            val rInk = M3.ink(color, rowBg, 4.5)
            val stText = if (running) M3.t(ctx, "plant_watering") else status(r, now)
            return LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(64)
                setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(10), ctx.dpi(8)); background = M3.rounded(rowBg, 18f, ctx)
                addView(well(r, 42, false), LinearLayout.LayoutParams(ctx.dpi(42), ctx.dpi(42)))
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 15f, 700).apply { text = r.name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    val sub = SpannableStringBuilder()
                    if (showArea) r.areaId?.let { Registry.areaName(it) }?.let { sub.append("$it · ") }
                    val s0 = sub.length; sub.append(stText)
                    if (running || r.state in setOf("dry", "overdue", "wet")) { sub.setSpan(android.text.style.ForegroundColorSpan(if (running) M3.ink(wetC, rowBg, 3.0) else rInk), s0, sub.length, 0)
                        sub.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), s0, sub.length, 0) }
                    addView(M3.text(ctx, 13f, 400).apply { text = sub; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(HaUi.alpha(C.TEXT, 0.75f)) }) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12); marginEnd = ctx.dpi(12) })
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                    addView(M3.text(ctx, 20f, 700, if (r.state == "ok" || r.state == "unknown") C.TEXT else rInk).apply { includeFontPadding = false
                        text = SpannableStringBuilder(pct(r.moisture)).apply { val a = length; append("%"); setSpan(AbsoluteSizeSpan(13, true), a, length, 0) } })
                    addView(M3.text(ctx, 12f, if (r.ownThreshold) 700 else 400).apply { alpha = 0.7f; text = "min ${pct(r.threshold)} %" }) })
                r.valve?.let { v ->
                    val vbg = if (running) M3.fill(wetC) else M3.tint(wetC, 22f); val vfg = if (running) ink(vbg) else M3.ink(wetC, vbg, 3.0)
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; minimumWidth = ctx.dpi(44)
                        background = M3.rounded(vbg, if (running) 14f else 22f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                        contentDescription = M3.t(ctx, if (running) "plant_stop" else "plant_water")
                        addView(IconView(ctx, 22, false).apply { set(if (running) "mdi:water" else "mdi:watering-can-outline", vfg, false) })
                        if (left != null) addView(M3.text(ctx, 14f, 700, vfg).apply { text = "$left min" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                        setOnClickListener { water(v, r.name) } }, LinearLayout.LayoutParams(-2, ctx.dpi(44)).apply { marginStart = ctx.dpi(8) })
                }
                setOnClickListener { M3DetailSheet.open(p, card, r.entity) } }
        }

        fun groupHead(areaId: String?, floorId: String?, name: String, icon: String?): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(2))
            addView(IconView(ctx, 18, false).apply { set(icon ?: "mdi:texture-box", C.TEXT, false) })
            addView(M3.text(ctx, 14f, 700).apply { text = name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(8) })
            val info = areaId?.let { Registry.areaEntry(it) }
            if (info != null && M3.bool(card, "show_environment", true)) {
                fun env(icon: String, txt: String) = addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(M3.tint(C.TEXT, 8f), 13f, ctx); setPadding(ctx.dpi(9), 0, ctx.dpi(9), 0)
                    addView(IconView(ctx, 14, false).apply { set(icon, HaUi.alpha(C.TEXT, 0.75f), false) })
                    addView(M3.text(ctx, 12f, 600).apply { alpha = 0.75f; text = txt }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(3) }) },
                    LinearLayout.LayoutParams(-2, ctx.dpi(26)).apply { marginStart = ctx.dpi(8) })
                fun numOf(k: String, d: Int) = info.optString(k).takeIf { it.isNotEmpty() && it != "null" }?.let { p.state(it) }?.let { s -> s.state.toDoubleOrNull()?.let { v ->
                    java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = d; maximumFractionDigits = d }.format(v) to s } }
                numOf("temperature_entity_id", 1)?.let { (t, s) -> env("mdi:thermometer", "$t ${M3.unit(s).ifEmpty { "°C" }}") }
                numOf("humidity_entity_id", 0)?.let { (h, _) -> env("mdi:water-percent", "$h %") }
            }
            areaId?.let { areaCfg[it] }?.let { M3.str(it, "valve") }?.let { v ->
                val running = isWatering(p.state(v)?.state)
                val vbg = if (running) M3.fill(wetC) else M3.tint(wetC, 22f); val vfg = if (running) ink(vbg) else M3.ink(wetC, vbg, 3.0)
                addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(vbg, 14f, ctx); setPadding(ctx.dpi(11), 0, ctx.dpi(11), 0)
                    addView(IconView(ctx, 15, false).apply { set(if (running) "mdi:water" else "mdi:sprinkler-variant", vfg, false) })
                    addView(M3.text(ctx, 12f, 700, vfg).apply { text = M3.t(ctx, if (running) "plant_watering" else "plant_water_all") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
                    setOnClickListener { water(v, name) } }, LinearLayout.LayoutParams(-2, ctx.dpi(28)).apply { marginStart = ctx.dpi(8) })
            }
        }

        lateinit var render: () -> Unit
        render = render@{
            val now = System.currentTimeMillis()
            val rows = rows(now)
            val thirsty = rows.filter { it.state == "dry" || it.state == "overdue" }
            val overdue = rows.filter { it.state == "overdue" }
            val name = M3.str(card, "name") ?: M3.t(ctx, "plant_title")
            f.removeAllViews()
            val small = layout != "full" && !showFull
            val wantPill = small && layout == "pill"
            if (wantPill != pillShape) { pillShape = wantPill; f.setCorner(if (wantPill) ctx.dpf(999f) else fullRadius)
                if (!f.grouped) { if (wantPill) f.setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(18), ctx.dpi(6)) else f.setPadding(pad0, pad0, pad0, pad0) } }
            f.gravity = if (wantPill) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
            if (small) {
                val single = rows.singleOrNull()
                val worst = if (overdue.isNotEmpty()) "overdue" else if (thirsty.isNotEmpty()) "dry" else "ok"
                val color = colors.getValue(worst)
                f.bindSurface(if (worst == "ok") null else M3.tint(color, if (worst == "overdue") 14f else 10f), null)
                val chipBg = if (worst == "overdue") M3.fill(color) else M3.tint(color, 22f)
                val chipFg = if (worst == "overdue") ink(chipBg) else M3.ink(color, chipBg, 3.0)
                val names = thirsty.joinToString(" · ") { if (it.state == "overdue") "${it.name} ${status(it, now)}" else it.name }
                val driest = rows.filter { it.moisture != null }.minByOrNull { it.moisture!! - it.threshold }
                fun wells(n: Int, sz: Int) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    (if (thirsty.isNotEmpty()) thirsty else rows).take(n).forEachIndexed { i, r -> addView(well(r, sz, true), LinearLayout.LayoutParams(ctx.dpi(sz), ctx.dpi(sz)).apply { if (i > 0) marginStart = -ctx.dpi(sz / 4) }) } }
                val box = LinearLayout(ctx)
                when (layout) {
                    "row" -> { box.orientation = LinearLayout.HORIZONTAL; box.gravity = Gravity.CENTER_VERTICAL
                        val title = single?.name ?: if (thirsty.isNotEmpty()) (if (thirsty.size == 1) M3.t(ctx, "plant_one_needs_water") else M3.t(ctx, "plant_n_need_water").replace("{n}", "${thirsty.size}")) else name
                        val sub = single?.let { status(it, now) } ?: if (thirsty.isNotEmpty()) names else driest?.let {
                            M3.t(ctx, "plant_all_moist_driest").replace("{total}", "${rows.size}").replace("{name}", it.name).replace("{p}", pct(it.moisture)) } ?: M3.t(ctx, "plant_none")
                        if (single != null) box.addView(well(single, 40, true), LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))) else box.addView(wells(3, 40))
                        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 16f, 700).apply { text = title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                            addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; text = sub; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14); marginEnd = ctx.dpi(14) })
                        box.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(chipBg, 18f, ctx); setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                            addView(IconView(ctx, 18, false).apply { set(when (worst) { "ok" -> "mdi:check"; "overdue" -> "mdi:water-alert"; else -> "mdi:water-outline" }, chipFg, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(4) })
                            addView(M3.text(ctx, 14f, 700, chipFg).apply { text = single?.let { "${pct(it.moisture)} %" } ?: "${if (worst == "ok") rows.size else thirsty.size}" }) },
                            LinearLayout.LayoutParams(-2, ctx.dpi(36)))
                    }
                    "tile" -> { box.orientation = LinearLayout.VERTICAL; box.minimumHeight = ctx.dpi(160) - 2 * pad0
                        if (single != null) box.addView(well(single, 40, true), LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))) else box.addView(wells(3, 40))
                        box.addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
                        val allOk = worst == "ok" && single == null
                        val big = single?.let { pct(it.moisture) } ?: "${thirsty.size}"
                        val unit = if (single != null) "%" else M3.t(ctx, "plant_need_water_short")
                        val bc = if (allOk) C.TEXT else M3.ink(single?.let { colors.getValue(it.state) } ?: color, M3.surface, 3.0)
                        box.addView(M3.text(ctx, 40f, 700, bc).apply { includeFontPadding = false
                            text = SpannableStringBuilder(if (allOk) "✓" else big).apply { val a = length; append(" " + if (allOk) M3.t(ctx, "plant_all_fine_short") else unit); setSpan(AbsoluteSizeSpan(18, true), a, length, 0) } })
                        box.addView(M3.text(ctx, 13f, 400).apply { alpha = 0.7f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                            text = single?.let { status(it, now) } ?: overdue.firstOrNull()?.let { "${it.name} · ${status(it, now)}" } ?: if (thirsty.isNotEmpty()) names else M3.t(ctx, "plant_all_moist").replace("{total}", "${rows.size}") })
                    }
                    else -> { box.orientation = LinearLayout.HORIZONTAL; box.gravity = Gravity.CENTER_VERTICAL
                        if (single != null) box.addView(well(single, 34, true), LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34))) else box.addView(wells(1, 34))
                        box.addView(M3.text(ctx, 15f, 700, if (worst == "ok") C.TEXT else M3.ink(color, M3.surface, 3.0)).apply { maxLines = 1
                            text = single?.let { "${it.name} ${pct(it.moisture)} %" } ?: if (thirsty.isNotEmpty()) M3.t(ctx, "plant_n_dry").replace("{n}", "${thirsty.size}") else M3.t(ctx, "plant_all_fine_short") },
                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) })
                    }
                }
                box.setOnClickListener {
                    val tap = card.optJSONObject("tap_action")
                    if (M3.bool(card, "expand_on_tap", false) || (tap == null && single == null)) f.morph { showFull = true; render() }
                    else if (tap != null) act() else single?.let { M3DetailSheet.open(p, card, it.entity) } }
                f.addView(box, LinearLayout.LayoutParams(if (layout == "pill") -2 else -1, -2))
                return@render
            }
            f.bindSurface(null, null)
            // Kopf
            val header = M3Header(ctx)
            val sub = if (rows.isEmpty()) M3.t(ctx, "plant_none") else if (thirsty.isNotEmpty())
                M3.t(ctx, "plant_need_water").replace("{n}", "${thirsty.size}").replace("{total}", "${rows.size}") else M3.t(ctx, "plant_all_fine").replace("{total}", "${rows.size}")
            header.bind(M3.str(card, "icon") ?: "mdi:flower-outline", colors.getValue("ok"), 18f, name, sub)
            if (thirsty.isNotEmpty()) header.sub.setTextColor(M3.ink(colors.getValue(if (overdue.isNotEmpty()) "overdue" else "dry"), M3.surface, 3.0))
            if (overdue.isNotEmpty()) { val oc = colors.getValue("overdue"); val cb = M3.tint(oc, 20f); val cf = M3.ink(oc, cb, 3.0)
                header.right.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = M3.rounded(cb, 16f, ctx); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                    addView(IconView(ctx, 18, false).apply { set("mdi:water-alert", cf, false) })
                    addView(M3.text(ctx, 14f, 700, cf).apply { text = M3.t(ctx, "plant_overdue_count").replace("{n}", "${overdue.size}"); maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) }) },
                    LinearLayout.LayoutParams(-2, ctx.dpi(32))) }
            if (card.has("tap_action") || showFull) header.setOnClickListener { if (showFull) f.morph { showFull = false; render() } else act() }
            f.add(header)
            if (rows.isNotEmpty()) {
                val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                val max = card.optInt("max_visible", 0)
                val limit = if (max > 0 && !expanded) max else Int.MAX_VALUE
                var shown = 0
                fun addRow(v: View) { list.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (list.childCount > 0) topMargin = ctx.dpi(6) }) }
                if (groupBy == null) rows.forEach { if (shown++ < limit) addRow(rowView(it, true, now)) }
                else {
                    val groups = LinkedHashMap<String, MutableList<Row>>()
                    for (r in rows) groups.getOrPut(if (groupBy == "area") r.areaId ?: "" else Registry.floorOf(r.areaId) ?: "") { mutableListOf() } += r
                    var keys = groups.keys.toList()
                    if (card.optString("sort") in setOf("area", "name")) keys = if (groupBy == "area") keys.sortedWith { a, b -> M3AreaFloor.areaOrder().compare(a.ifEmpty { null }, b.ifEmpty { null }) }
                        else keys.sortedBy { k -> Registry.floorEntries().firstOrNull { it.optString("floor_id") == k }?.optString("name") ?: "\uFFFF" }
                    for (k in keys) { val g = groups.getValue(k); val vis = g.filter { shown++ < limit }; if (vis.isEmpty()) continue
                        val area = if (groupBy == "area") k.ifEmpty { null } else null
                        val gname = if (groupBy == "area") area?.let { Registry.areaName(it) } ?: M3.t(ctx, "plant_no_area")
                            else Registry.floorEntries().firstOrNull { it.optString("floor_id") == k }?.optString("name")?.ifEmpty { null } ?: M3.t(ctx, "plant_no_floor")
                        val gicon = if (groupBy == "area") area?.let { Registry.areaEntry(it)?.optString("icon")?.takeIf { s -> s.isNotEmpty() && s != "null" } } else "mdi:home-floor-1"
                        addRow(groupHead(area, k, gname, gicon))
                        vis.forEach { addRow(rowView(it, false, now)) } }
                }
                f.add(list)
                if (max > 0 && rows.size > max) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = M3.rounded(M3.tint(C.TEXT, 6f), 20f, ctx)
                    addView(IconView(ctx, 20, false).apply { set("mdi:chevron-down", C.TEXT, false); rotation = if (expanded) 180f else 0f })
                    addView(M3.text(ctx, 14f, 600).apply { text = if (expanded) M3.t(ctx, "plant_show_less") else M3.t(ctx, "plant_show_more").replace("{n}", "${rows.size - max}") }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                    setOnClickListener { f.morph { expanded = !expanded; render() } } }, LinearLayout.LayoutParams(-1, ctx.dpi(40)))
            }
        }

        // „trocken seit“ für die Pflanzen unter ihrem Minimum, in einem Verlaufsaufruf; neu, wenn eine trocken wird/sich erholt, und alle 30 min
        var histKey = ""; var histAt = 0L
        fun history() {
            val now = System.currentTimeMillis()
            val dry = ids().filter { id -> val st = p.state(id); moistureOf(id, st?.state, st?.attrs)?.let { it < threshold(id) } ?: false }
            val key = dry.joinToString("|") { "$it:${threshold(it)}" }
            if (key == histKey && now - histAt < 30 * 60_000L) return
            val c = p.client?.takeIf { it.ready } ?: return
            histKey = key; histAt = now
            if (dry.isEmpty()) { drySinceMap.clear(); return }
            val ws = now - HISTORY_DAYS * 86_400_000L
            val attrs = dry.any { it.startsWith("plant.") }
            c.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(ws)).put("entity_ids", JSONArray(dry))
                .put("minimal_response", !attrs).put("no_attributes", !attrs).put("significant_changes_only", false)) { ok, msg ->
                val res = msg.optJSONObject("result"); if (!ok || res == null) return@request
                f.post {
                    drySinceMap.clear()
                    for (id in dry) { val a = res.optJSONArray(id) ?: JSONArray()
                        val rows = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
                            val s = if (id.startsWith("plant.")) o.optJSONObject("a")?.opt("moisture")?.toString() else if (o.isNull("s")) null else o.optString("s")
                            s to (if (o.has("lc")) o.optDouble("lc") else o.optDouble("lu", Double.NaN)).takeIf { !it.isNaN() } }
                        drySinceMap[id] = drySince(rows, threshold(id), ws) }
                    render() }
            }
        }
        val bound = HashSet<String>()
        fun bindAll() {
            val env = if (groupBy != null) ids().mapNotNull { areaOf(it) }.distinct().flatMap { a -> Registry.areaEntry(a)?.let { e ->
                listOf("temperature_entity_id", "humidity_entity_id").mapNotNull { k -> e.optString(k).takeIf { it.isNotEmpty() && it != "null" } } } ?: emptyList() } else emptyList()
            for (id in ids() + watched(card) + env) if (bound.add(id)) p.bind(id) { if (f.isAttachedToWindow) { history(); render() } }
        }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; history(); render(); f.postDelayed(this, 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000); history() }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        render(); bindAll()
        if (auto) M3.discoverByClass(p, f, setOf("sensor"), setOf("moisture")) { found -> discovered = M3BatteryCard.filterIds(card, found); bindAll(); history(); render() }
        return f
    }
}
