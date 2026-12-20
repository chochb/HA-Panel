package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * m3-room-card (src/m3-room-card.ts): area overview. Header (well 56/r20, presence dot, name 15/700,
 * subtitle 12), sensor chips (30, r15, tint 10), category tiles (grid min 74, gap 7, r16, well 36/r13)
 * from the area's devices, nested cards (cards_columns), collapsible with a pill.
 * Tap on a tile with several devices opens a list to switch them one by one (category_tap list).
 */
object M3RoomCard : CardType {
    override val types = setOf("custom:m3-room-card")
    override val specs = mapOf("custom:m3-room-card" to """{"keys": ["accent_color", "animation", "area", "area_picture", "card_background", "card_version", "cards", "cards_columns", "categories", "categories[].active_color", "categories[].active_entity", "categories[].active_icon", "categories[].active_style", "categories[].add_entities", "category_order", "category_picker_mode", "category_tap", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "detail_path", "door_entities", "exclude_labels", "excluded_entities", "extra_domains", "extra_sensors", "folded_sensors", "glass_background", "hidden_categories", "humidity_entity", "icon", "icon_tap_action", "include_labels", "mode", "name", "power_entities", "power_entity", "power_threshold", "presence_entity", "presence_style", "radius", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_active_names", "show_sensors", "show_windows", "strip_area_name", "tap_action", "temperature_entity", "text_color", "window_entities"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class Def(val domain: String, val icon: String, val color: Int, val toggle: String)
    private val DEFS = listOf(
        Def("light", "mdi:lightbulb", M3.LIGHT, "homeassistant"), Def("fan", "mdi:fan", M3.COOL, "homeassistant"),
        Def("humidifier", "mdi:air-humidifier", M3.DRY_AUTO, "homeassistant"), Def("climate", "mdi:thermostat", M3.HOME, "homeassistant"),
        Def("media_player", "mdi:speaker", M3.MEDIA, "homeassistant"), Def("cover", "mdi:window-shutter", M3.COVER, "cover"),
        Def("switch", "mdi:power-plug", 0xFFD6A86F.toInt(), "homeassistant"), Def("vacuum", "mdi:robot-vacuum", M3.FAN, "none"),
        Def("lock", "mdi:lock", M3.HEAT, "none"))
    private val PRESENCE = setOf("occupancy", "motion", "presence")
    private val OPENING = setOf("window", "door", "garage_door", "opening")
    private val DEAD = setOf("unavailable", "unknown")
    private const val WARN = 0xFFF0A24A.toInt()

    /** Entities a room card watches: the area's plus the configured sensors (for the subscription). */
    fun watched(card: JSONObject): List<String> {
        val out = mutableListOf<String>()
        M3.str(card, "area")?.let { out += Registry.entitiesInArea(it) }
        // active_entity je Kategorie (2.17, #131)
        M3.objs(card.optJSONArray("categories")).mapNotNullTo(out) { M3.str(it, "active_entity") }
        // add_entities (2.20, #171): Geräte jeder Art, auch aus anderen Räumen
        M3.objs(card.optJSONArray("categories")).flatMapTo(out) { c -> M3.list(c.optJSONArray("add_entities")).map { it.toString() } }
        return out
    }

    private fun guessIcon(name: String): String {
        val n = name.lowercase()
        return when {
            Regex("wohn|living|lounge").containsMatchIn(n) -> "mdi:sofa"
            Regex("schlaf|bed").containsMatchIn(n) -> "mdi:bed"
            Regex("küche|kueche|kitchen").containsMatchIn(n) -> "mdi:countertop"
            Regex("bad|bath|wc|toilet").containsMatchIn(n) -> "mdi:shower"
            Regex("büro|buero|arbeit|office|study").containsMatchIn(n) -> "mdi:desk"
            Regex("kind|kid|nursery").containsMatchIn(n) -> "mdi:teddy-bear"
            Regex("flur|diele|hall|corridor|entr").containsMatchIn(n) -> "mdi:door"
            Regex("garten|garden|terrasse|balkon|balcony|patio").containsMatchIn(n) -> "mdi:flower"
            Regex("garage").containsMatchIn(n) -> "mdi:garage"
            Regex("keller|basement").containsMatchIn(n) -> "mdi:stairs-down"
            Regex("ess|dining").containsMatchIn(n) -> "mdi:silverware-fork-knife"
            else -> "mdi:home-outline"
        }
    }

    private class Cat(val def: Def, val name: String, val icon: String, val color: Int, val entities: List<String>, val live: List<String>,
                      val active: Int, val badge: String, val tap: JSONObject?, val activeStyle: String = "tint", val markIcon: String = icon)

    /**
     * Entitäten je Kachel (2.20, #171, shared/room-categories.ts): jede geht zu ihrer Domäne, außer eine Kategorie holt sie per
     * add_entities – dann dorthin (auch aus anderen Räumen) und nicht mehr in die eigene. Die erste Kategorie, die sie nennt, gewinnt.
     */
    fun groupByCategory(areaEntities: List<String>, categories: List<JSONObject>, excluded: Set<String>): Map<String, List<String>> {
        val gathered = LinkedHashMap<String, String>()
        for (c in categories) for (id in M3.list(c.optJSONArray("add_entities"))) {
            val e = id as? String ?: continue
            if (e.indexOf('.') > 0 && e !in excluded && e !in gathered) gathered[e] = c.optString("domain") }
        val out = LinkedHashMap<String, MutableList<String>>()
        for (id in areaEntities) if (id !in gathered) out.getOrPut(id.substringBefore('.')) { mutableListOf() } += id
        for ((id, key) in gathered) out.getOrPut(key) { mutableListOf() } += id
        return out
    }

    /** Was ein active_entity im aktiven Zustand meldet (2.17, #131): an, offen, heizt, spielt … oder eine Zahl > 0. */
    private val ACTIVE_ENTITY_STATES = setOf("on", "open", "opening", "heat", "heating", "cool", "cooling", "playing", "home", "active", "true")
    private fun activeEntityOn(state: String?): Boolean {
        if (state == null) return false
        if (state in ACTIVE_ENTITY_STATES) return true
        return state.trim().isNotEmpty() && (state.toDoubleOrNull()?.let { it.isFinite() && it > 0 } ?: false)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val area = M3.str(card, "area")
        val ctx = p.act
        val f = M3Frame(p, card, gapDp = 0)
        if (area == null) { f.add(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; text = M3.t(ctx, "room_no_area") }); return f }
        val surf = M3.surface
        val accent = M3.color(card.opt("accent_color")) ?: C.PRIMARY
        val manual = card.optString("mode", "auto") == "manual"
        val excluded = M3.list(card.optJSONArray("excluded_entities")).map { it.toString() }.toSet()
        val overrides = M3.objs(card.optJSONArray("categories")).associateBy { it.optString("domain") }
        val only = overrides.mapNotNull { (d, o) -> o.optJSONArray("entities")?.let { a -> d to M3.list(a).map { it.toString() }.toSet() } }.toMap()
        val hiddenCats = M3.list(card.optJSONArray("hidden_categories")).map { it.toString() }.toSet()
        val presenceColor = M3.DRY_AUTO
        fun isDark() = M3.lum(surf) <= 0.5
        fun fill(c: Int) = if (isDark()) c else M3.ink(c, surf, 3.0)
        fun inkOn(bg: Int) = if (M3.contrast(bg, 0xFF1C1C1C.toInt()) >= M3.contrast(bg, 0xFFFFFFFF.toInt())) 0xFF1C1C1C.toInt() else 0xFFFFFFFF.toInt()
        fun st(id: String?) = id?.let { p.state(it) }

        // areaEntityIds: no entity_category, not hidden, with a state, sorted
        val labelled = M3.labelFilter(card)  // include_labels/exclude_labels (2.17, #118)
        fun areaEntities(): List<String> = Registry.entitiesInArea(area).sorted().filter { id ->
            if (id in excluded || Registry.isHidden(id) || Registry.categoryOf(id) != null || p.state(id) == null || !labelled(id)) return@filter false
            val keep = only[id.substringBefore('.')]
            keep == null || id in keep
        }
        fun domainOrder(): List<String> {
            val known = DEFS.map { it.domain }
            val extra = M3.list(card.optJSONArray("extra_domains")).map { it.toString() }.filter { it.isNotEmpty() && it !in known }
            // Kategorie mit add_entities erscheint auch ohne eigene Entität der Domäne im Raum (#171)
            val gathering = M3.objs(card.optJSONArray("categories")).filter { (it.optJSONArray("add_entities")?.length() ?: 0) > 0 }.map { it.optString("domain") }
            val all = known + (extra + gathering).filter { it.isNotEmpty() && it !in known }.distinct()
            val pref = M3.list(card.optJSONArray("category_order")).map { it.toString() }.filter { it in all }
            return pref + all.filter { it !in pref }
        }
        fun isActive(domain: String, s: EntityState?): Boolean {
            val state = s?.state ?: return false
            if (state in DEAD) return false
            return when (domain) {
                "climate" -> state != "off"
                "media_player" -> state in setOf("playing", "paused", "buffering", "on")
                "cover" -> state == "open" || s.attrs.optDouble("current_position", 0.0) > 0
                "vacuum" -> state == "cleaning" || state == "returning"
                "lock" -> state == "unlocked" || state == "open"
                "valve" -> state == "open" || state == "opening"
                else -> state == "on"
            }
        }
        fun singleBadge(domain: String, s: EntityState, eid: String): String {
            val state = s.state; val a = s.attrs; val off = M3.t(ctx, "room_state_off")
            return when (domain) {
                "fan" -> if (state != "on") off else a.optString("preset_mode").takeIf { it.isNotEmpty() && it != "null" } ?: run {
                    val pct = a.optDouble("percentage", Double.NaN); val step = a.optDouble("percentage_step", Double.NaN)
                    when { pct.isNaN() -> M3.t(ctx, "room_state_on"); !step.isNaN() && step > 0 && step < 100 -> M3.t(ctx, "room_fan_step").replace("{n}", (pct / step).roundToInt().toString()); else -> "${pct.roundToInt()} %" } }
                "humidifier" -> if (state != "on") off else a.optDouble("humidity", Double.NaN).let { if (it.isNaN()) M3.t(ctx, "room_state_on") else "${it.roundToInt()} %" }
                "climate" -> if (state == "off") off else a.optDouble("temperature", Double.NaN).let { if (it.isNaN()) Ha.stateText(eid, s) else "${M3.fmt(it)}°" }
                "media_player" -> when (state) {
                    "off", "standby" -> off
                    "idle" -> M3.t(ctx, "room_state_idle")
                    else -> (a.optString("media_title").takeIf { it.isNotEmpty() && it != "null" } ?: a.optString("source").takeIf { it.isNotEmpty() && it != "null" })
                        ?.let { if (it.length > 16) it.take(15) + "…" else it } ?: M3.t(ctx, "room_state_on")
                }
                "cover" -> { val pos = a.optDouble("current_position", Double.NaN)
                    if (state == "closed" || pos == 0.0) M3.t(ctx, "room_state_closed") else if (!pos.isNaN() && pos < 100) "${pos.roundToInt()} %" else M3.t(ctx, "open") }
                "vacuum" -> Ha.stateText(eid, s)
                "lock" -> M3.t(ctx, if (state == "locked") "room_state_locked" else "room_state_unlocked")
                "valve" -> M3.t(ctx, if (state == "open" || state == "opening") "open" else "room_state_closed")
                else -> if (state == "on") M3.t(ctx, "room_state_on") else off
            }
        }
        fun categories(): List<Cat> {
            val by = groupByCategory(areaEntities(), M3.objs(card.optJSONArray("categories")), excluded)
            val out = mutableListOf<Cat>()
            val areaName = Registry.areaName(area) ?: ""
            for (domain in domainOrder()) {
                val ents = by[domain] ?: continue
                val o = overrides[domain]
                if (domain in hiddenCats || o?.optBoolean("hidden") == true) continue
                val def = DEFS.firstOrNull { it.domain == domain } ?: Def(domain, "mdi:shape-outline", M3.HOME, "homeassistant")
                val live = ents.filter { st(it)?.state !in DEAD && st(it) != null }
                // jedes Gerät nach seiner eigenen Art: ein Stecker unter Klima ist an, wenn er an ist
                val deviceActive = live.count { isActive(it.substringBefore('.'), st(it)) }
                // eigene Entität entscheidet, wo gesetzt (2.17, #131): z. B. Relais der Fußbodenheizung statt Thermostat
                val own = o?.let { M3.str(it, "active_entity") }
                val isOn = if (own != null) activeEntityOn(st(own)?.state) else deviceActive > 0
                val active = if (own != null) (if (isOn) maxOf(1, deviceActive) else 0) else deviceActive
                val activeStyle = o?.optString("active_style")?.ifEmpty { null } ?: "tint"
                val dehum = domain == "humidifier" && ents.all { st(it)?.attrs?.optString("device_class") == "dehumidifier" }
                val name = M3.str(o ?: JSONObject(), "name") ?: run {
                    if (ents.size == 1) st(ents[0])?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() }?.let { own ->
                        if (M3.bool(card, "strip_area_name", false) && areaName.isNotEmpty())
                            own.replace(Regex(Regex.escape(areaName), RegexOption.IGNORE_CASE), " ").replace(Regex("\\s+"), " ").trim(' ', '-', '–', '—', '_', ':', '.').ifEmpty { null }
                        else own
                    } else null
                } ?: if (dehum) M3.t(ctx, "room_cat_dehumidifier") else M3.t(ctx, "room_cat_$domain").let { if (it == "room_cat_$domain") domain else it }
                val baseIcon = M3.str(o ?: JSONObject(), "icon") ?: if (dehum) "mdi:water-percent" else def.icon
                val activeIcon = o?.let { M3.str(it, "active_icon") }
                val icon = if (isOn && activeIcon != null && activeStyle != "badge") activeIcon else baseIcon
                val color = (if (isOn) M3.color(o?.opt("active_color")) else null) ?: M3.color(o?.opt("color")) ?: def.color
                val mode = o?.optString("badge")?.ifEmpty { null } ?: "auto"
                val badge = when {
                    mode == "none" -> ""
                    live.isEmpty() -> "—"
                    mode == "count" || (mode == "auto" && ents.size > 1) -> "$deviceActive/${ents.size}"
                    else -> st(live[0])?.let { singleBadge(live[0].substringBefore('.'), it, live[0]) } ?: "—"
                }
                out += Cat(def, name, icon, color, ents, live, active, badge, o?.optJSONObject("tap_action"), activeStyle, activeIcon ?: baseIcon)
            }
            return out
        }
        fun presenceEntity(): String? = M3.str(card, "presence_entity") ?: areaEntities().firstOrNull {
            it.startsWith("binary_sensor.") && st(it)?.attrs?.optString("device_class") in PRESENCE }
        fun findSensor(dc: String) = areaEntities().firstOrNull { it.startsWith("sensor.") && st(it)?.attrs?.optString("device_class") == dc }

        class Chip(val entity: String?, val icon: String, val text: String, val color: Int?)
        fun chipFor(id: String?, icon: String, color: Int? = null): Chip? {
            val s = st(id) ?: return null
            if (s.state in DEAD) return null
            val u = M3.unit(s); val n = s.state.toDoubleOrNull()
            val v = if (n != null) java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 1 }.format(n) else s.state
            return Chip(id, icon, if (u.isNotEmpty()) "$v $u" else v, color)
        }
        fun openingChip(ids: List<String>, windows: Boolean): Chip? {
            val live = ids.filter { st(it) != null && st(it)?.state !in DEAD }
            if (live.isEmpty()) return null
            val open = live.count { st(it)?.state == "on" }
            val single = if (live.size == 1) live[0] else null
            return if (open == 0) Chip(single, if (windows) "mdi:window-closed-variant" else "mdi:door-closed", M3.t(ctx, if (windows) "room_windows_closed" else "room_doors_closed"), null)
            else Chip(single, if (windows) "mdi:window-open-variant" else "mdi:door-open",
                if (live.size == 1) M3.t(ctx, if (windows) "room_window_open" else "room_door_open") else M3.t(ctx, if (windows) "room_windows_open" else "room_doors_open").replace("{n}", open.toString()), WARN)
        }
        fun chips(): List<Chip> {
            if (!M3.bool(card, "show_sensors", true)) return emptyList()
            val out = mutableListOf<Chip>()
            val ae = Registry.areaEntry(area)
            chipFor(M3.str(card, "temperature_entity") ?: ae?.optString("temperature_entity_id")?.takeIf { it.contains('.') } ?: findSensor("temperature"), "mdi:thermometer")?.let { out += it }
            chipFor(M3.str(card, "humidity_entity") ?: ae?.optString("humidity_entity_id")?.takeIf { it.contains('.') } ?: findSensor("humidity"), "mdi:water-percent")?.let { out += it }
            val thr = card.optDouble("power_threshold", 5.0)
            val pl = M3.list(card.optJSONArray("power_entities")).map { it.toString() }
            if (pl.isNotEmpty()) {
                val vals = pl.mapNotNull { st(it)?.state?.toDoubleOrNull() }
                val sum = vals.sum()
                if (vals.isNotEmpty() && sum > thr) out += Chip(null, "mdi:flash", "${java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = if (sum >= 100) 0 else 1 }.format(sum)} W", WARN)
            } else {
                val pw = M3.str(card, "power_entity") ?: findSensor("power")
                val w = st(pw)?.state?.toDoubleOrNull()
                if (w != null && w > thr) chipFor(pw, "mdi:flash", WARN)?.let { out += it }
            }
            if (M3.bool(card, "show_windows", true)) {
                val doors = M3.list(card.optJSONArray("door_entities")).map { it.toString() }
                val win = M3.list(card.optJSONArray("window_entities")).map { it.toString() }.filter { it !in doors }.ifEmpty {
                    areaEntities().filter { it.startsWith("binary_sensor.") && it !in doors && st(it)?.attrs?.optString("device_class") in OPENING } }
                openingChip(win, true)?.let { out += it }
                openingChip(doors, false)?.let { out += it }
            }
            for (id in M3.list(card.optJSONArray("extra_sensors"))) chipFor(id.toString(), "mdi:gauge")?.let { out += it }
            return out
        }

        // --- header
        val wellBg = GradientDrawable().apply { cornerRadius = ctx.dpf(20f) }
        val wellIcon = IconView(ctx, 28, false).apply { gravity = Gravity.CENTER }
        val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill(presenceColor)) } }
        val well = FrameLayout(ctx).apply {
            clipChildren = false; background = wellBg
            addView(wellIcon, FrameLayout.LayoutParams(-1, -1))
            addView(dot, FrameLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10), Gravity.TOP or Gravity.END).apply { topMargin = -ctx.dpi(2); rightMargin = -ctx.dpi(2) })
        }
        val name = M3.text(ctx, 15f, 700)
        val sub = M3.text(ctx, 12f, 400)
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(sub, M3.lp().apply { topMargin = ctx.dpi(2) }) }
        val pillTxt = M3.text(ctx, 12f, 600)
        val pillChevron = IconView(ctx, 18, false)
        val pillBg = GradientDrawable().apply { cornerRadius = ctx.dpf(15f) }
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = pillBg
            setPadding(ctx.dpi(12), 0, ctx.dpi(8), 0); addView(pillTxt); addView(pillChevron, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(2) })
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false
            addView(well, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
        }
        val collapsible = M3.bool(card, "collapsible", false)
        if (collapsible) header.addView(pill, LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginStart = ctx.dpi(12) })
        f.clipChildren = false
        f.add(header)

        // --- body
        val chipRow = M3Flow(ctx, ctx.dpi(6), ctx.dpi(6))
        val grid = M3Flow(ctx, ctx.dpi(7), ctx.dpi(7), minItem = ctx.dpi(74), fill = true)
        val empty = M3.text(ctx, 12f, 400, lines = 3).apply { alpha = 0.6f }
        val cardsGrid = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), columns = max(1, card.optInt("cards_columns", 2)), fill = true)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dpi(12), 0, 0) }
        body.addView(chipRow, M3.lp())
        body.addView(grid, M3.lp().apply { topMargin = ctx.dpi(12) })
        body.addView(empty, M3.lp().apply { topMargin = ctx.dpi(12) })
        body.addView(cardsGrid, M3.lp().apply { topMargin = ctx.dpi(12) })
        f.add(body)
        // 2.16.0 (room-cards.ts): verschachtelte Karten mit hidden / visible (Bedingungen wie Fahrzeugkarte, Rückfall: entity der Karte)
        val nested = ArrayList<Pair<JSONObject, View>>()
        for (c in M3.objs(card.optJSONArray("cards"))) Cards.create(c, p)?.let { v ->
            val full = c.optJSONObject("grid_options")?.let { g -> g.opt("columns").let { it == "full" || (it as? Number)?.toInt() == 12 } } == true
            v.tag = if (full) M3Flow.FULL else null
            // 2.17.0 (#116): Jinja in hidden / visible[].template rendert die Raumkarte (Kopie mit Ergebnis statt Vorlage)
            cardsGrid.addView(v); nested += JSONObject(c.toString()) to v
        }
        lateinit var applyNestedRef: () -> Unit
        for ((rc, _) in nested) {
            (rc.opt("hidden") as? String)?.takeIf { TemplateText.isTemplate(it) }?.let { tpl ->
                rc.put("hidden", false)
                Templates.render(p, tpl, Templates.mushVars(card)) { r -> rc.put("hidden", r.trim()); applyNestedRef() } }
            val vis = rc.opt("visible")
            val conds = when (vis) { is JSONObject -> listOf(vis); is org.json.JSONArray -> (0 until vis.length()).mapNotNull { vis.optJSONObject(it) }; else -> emptyList() }
            for (cond in conds) (cond.opt("template") as? String)?.takeIf { TemplateText.isTemplate(it) }?.let { tpl ->
                Templates.render(p, tpl, Templates.mushVars(card)) { r -> cond.put("template", r.trim().ifEmpty { "false" }); applyNestedRef() } }
        }
        fun applyNested() {
            nested.forEach { (c, v) -> v.visibility = if (M3Cond.cardVisible(p, c)) View.VISIBLE else View.GONE }
            cardsGrid.visibility = if (nested.any { it.second.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
        }
        applyNestedRef = { applyNested() }
        applyNested()
        nested.flatMap { (c, _) -> M3Cond.entities(c) }.distinct().forEach { p.bind(it) { applyNested() } }

        var folded = M3.bool(card, "default_collapsed", false)
        val foldEntity = M3.str(card, "collapse_state_entity")
        fun applyFold() { body.visibility = if (collapsible && folded) View.GONE else View.VISIBLE }
        pill.setOnClickListener {
            folded = !folded
            if (foldEntity != null) p.callEntity("input_boolean.turn_${if (folded) "on" else "off"}", foldEntity)
            applyFold(); pillChevron.rotation = if (folded) 0f else 180f
        }

        val tapAction = card.optJSONObject("tap_action")
        header.setOnClickListener {
            if (tapAction != null) M3.run(p, tapAction, null, card = card) else if (collapsible) pill.performClick()
        }
        // icon_tap_action (2.16.0, #113): eigene Aktion am Raumsymbol, Kopf (z. B. Zuklappen) bleibt
        card.optJSONObject("icon_tap_action")?.let { a ->
            if (a.optString("action", "none") != "none") well.setOnClickListener { M3.run(p, a, null, card = card) }
        }
        M3.str(card, "detail_path")?.let { path -> header.setOnLongClickListener { p.run(JSONObject().put("action", "navigate").put("navigation_path", path), null, "none"); true } }

        /** cover nur, solange jedes Gerät der Kachel ein Rollo ist; ein geholter Stecker braucht homeassistant (#171). */
        fun toggleSvc(cat: Cat) = if (cat.def.toggle == "cover" && cat.entities.all { it.startsWith("cover.") }) "cover.toggle" else "homeassistant.toggle"
        fun sheet(cat: Cat) {
            val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val svc = toggleSvc(cat)
            // category_picker_mode (m3-cards 2.18): inline (Standard) = Blatt steigt in der Karte auf; dialog = eigenes Blatt
            val dialog = (overrides[cat.def.domain]?.let { M3.str(it, "category_picker_mode") } ?: M3.str(card, "category_picker_mode")) == "dialog"
            for (id in cat.entities) {
                val s = st(id); val dom = id.substringBefore('.'); val on = isActive(dom, s)
                val rowBg = if (on) M3.tint(cat.color, 14f) else M3.mix(surf, C.TEXT, 0.06f)
                list.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(rowBg, 18f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(14), 0)
                    val wb = if (on) fill(cat.color) else M3.tint(C.TEXT, 12f)
                    addView(FrameLayout(ctx).apply { background = M3.rounded(wb, 12f, ctx)
                        addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set(M3.icon(JSONObject(), id, s, cat.icon), if (on) inkOn(wb) else M3.ink(C.TEXT, wb), false) }, FrameLayout.LayoutParams(-1, -1)) },
                        LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)))
                    addView(M3.text(ctx, 13f, 600).apply { text = s?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                    addView(M3.text(ctx, 12f, if (on) 600 else 400, if (on) M3.ink(cat.color, rowBg, 4.5) else C.TEXT).apply { alpha = if (on) 1f else 0.6f; text = s?.let { singleBadge(dom, it, id) } ?: "—" })
                    setOnClickListener { if (s != null && s.state !in DEAD) p.callEntity(svc, id) }
                }, LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { if (list.childCount > 0) topMargin = ctx.dpi(6) })
            }
            if (dialog) {
                val dlg = M3SheetDialog(p, card, cat.name)
                dlg.content.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(16))
                    addView(M3.text(ctx, 12f, 400).apply { alpha = 0.6f; text = M3.t(ctx, "room_pick_hint") }, M3.lp().apply { bottomMargin = ctx.dpi(8) })
                    addView(list, M3.lp()) }, M3.lp())
                dlg.footerAction(M3.t(ctx, "room_close"), primary = false) { dlg.dismiss() }
                dlg.show(); return
            }
            // inline: Abdunklung 45 % über der Karte, Blatt unten (Rand 8, Radius 28, Innenabstand 14, höchstens Kartenhöhe / 60 % Bildschirm)
            val w = f.width; val h = f.height
            if (w <= 0 || h <= 0) return
            val loc = IntArray(2); f.getLocationInWindow(loc)
            val scrim = FrameLayout(ctx).apply { setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8))
                background = M3.rounded(0x73000000, M3.R_CARD, ctx); clipToOutline = true }
            val pop = android.widget.PopupWindow(scrim, w, h, true).apply { isOutsideTouchable = true; setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)) }
            fun close() { scrim.animate().alpha(0f).setDuration(240).withEndAction { pop.dismiss() }.start() }
            val maxH = minOf(h - ctx.dpi(16), (ctx.resources.displayMetrics.heightPixels * 0.6).toInt())
            val sheetBg = surf
            val sheetV = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(14), ctx.dpi(14), ctx.dpi(14), ctx.dpi(14)); background = M3.rounded(sheetBg, 28f, ctx)
                isClickable = true
                addView(View(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.25f), 2f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    addView(M3.text(ctx, 14f, 700).apply { text = cat.name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                    val cb = M3.tint(C.TEXT, 12f)
                    addView(FrameLayout(ctx).apply { background = M3.rounded(cb, 15f, ctx); contentDescription = M3.t(ctx, "room_close")
                        addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:close", M3.ink(C.TEXT, cb), false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener { close() } }, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = ctx.dpi(8) }) },
                    M3.lp().apply { topMargin = ctx.dpi(8) })
                addView(android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(list) }, LinearLayout.LayoutParams(-1, -2, 1f).apply { topMargin = ctx.dpi(8) }) }
            scrim.addView(object : FrameLayout(ctx) {
                override fun onMeasure(ws: Int, hs: Int) = super.onMeasure(ws, MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(hs), maxH), MeasureSpec.AT_MOST))
            }.apply { addView(sheetV, FrameLayout.LayoutParams(-1, -2)) }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            scrim.setOnClickListener { close() }
            val anim = M3.bool(card, "animation", true) && card.optString("animation") != "off"
            if (anim) { scrim.alpha = 0f; sheetV.translationY = ctx.dpf(24f); scrim.animate().alpha(1f).setDuration(240).start(); sheetV.animate().translationY(0f).setDuration(240).start() }
            pop.showAtLocation(f, Gravity.NO_GRAVITY, loc[0], loc[1])
        }

        fun tileTap(cat: Cat) {
            if (cat.tap != null) { M3.run(p, cat.tap, cat.live.firstOrNull(), card = card); return }
            if (cat.def.toggle != "none" && cat.live.size > 1 && card.optString("category_tap", "list") == "list") { sheet(cat); return }
            if (cat.def.toggle == "none" || cat.live.isEmpty()) { M3DetailSheet.open(p, card, cat.live.firstOrNull() ?: cat.entities.first()); return }
            val svc = toggleSvc(cat)
            p.call(svc, JSONObject().put("entity_id", org.json.JSONArray(cat.live)), track = cat.live.first())
        }

        fun render() {
            val cats = if (manual) emptyList() else categories()
            val pres = presenceEntity()
            val presStyle = card.optString("presence_style", "tint")
            val showPres = presStyle != "none" && pres != null
            val occupied = showPres && st(pres)?.state == "on"
            val tinted = occupied && presStyle == "tint"
            val active = cats.sumOf { it.active }
            val nm = M3.str(card, "name") ?: Registry.areaName(area) ?: area
            val ae = Registry.areaEntry(area)
            name.text = nm
            val count = when (active) { 0 -> M3.t(ctx, "room_all_off"); 1 -> M3.t(ctx, "room_device_active"); else -> M3.t(ctx, "room_devices_active").replace("{n}", active.toString()) }
            sub.text = if (occupied) "${M3.t(ctx, "room_occupied")} · $count" else count
            val cardSurf = if (tinted) M3.tint(presenceColor, 7f) else surf
            f.bindSurface(if (tinted) cardSurf else null, if (tinted) M3.tint(presenceColor, 25f) else null)
            sub.setTextColor(if (occupied) M3.ink(presenceColor, cardSurf, 4.5) else C.TEXT)
            sub.alpha = if (occupied) 1f else 0.7f
            val hc = if (occupied) presenceColor else accent
            val hb = M3.tint(hc, 20f)
            wellBg.setColor(hb)
            wellIcon.set(M3.str(card, "icon") ?: ae?.optString("icon")?.takeIf { it.startsWith("mdi:") } ?: guessIcon(nm), M3.ink(hc, hb, 3.0), false)
            dot.visibility = if (occupied) View.VISIBLE else View.GONE
            val pb = M3.tint(accent, 14f)
            pillBg.setColor(pb); pillTxt.setTextColor(M3.ink(accent, pb)); pillChevron.set("mdi:chevron-down", M3.ink(accent, pb), false)
            pillTxt.text = if (active == 0) M3.t(ctx, "room_pill_off") else M3.t(ctx, "room_pill_on").replace("{n}", active.toString())
            pillChevron.rotation = if (folded) 0f else 180f
            // chips
            chipRow.removeAllViews()
            for (c in chips()) {
                val col = c.color ?: C.TEXT
                val bg = M3.tint(col, 10f)
                val ink = M3.ink(col, bg, 4.5)
                chipRow.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = M3.rounded(bg, 15f, ctx); setPadding(ctx.dpi(11), 0, ctx.dpi(11), 0)
                    addView(IconView(ctx, 15, false).apply { set(c.icon, ink, false) })
                    addView(M3.text(ctx, 12f, 600, ink).apply { text = c.text; fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) })
                    if (c.entity != null) setOnClickListener { M3DetailSheet.open(p, card, c.entity) }
                }, ViewGroup.LayoutParams(-2, ctx.dpi(30)))
            }
            chipRow.visibility = if (chipRow.childCount > 0) View.VISIBLE else View.GONE
            // tiles
            grid.removeAllViews()
            val shaped = M3.bool(card, "shape_by_state", false)
            for (c in cats) {
                // nur `tint` färbt die ganze Kachel; badge/dot markieren eine neutrale (2.17, #131)
                val on = c.active > 0 && c.activeStyle == "tint"; val dead = c.live.isEmpty()
                val mark = if (c.active > 0 && (c.activeStyle == "badge" || c.activeStyle == "dot")) c.activeStyle else null
                val bg = if (on) M3.tint(c.color, 14f) else M3.tint(C.TEXT, 6f)
                val wb = if (on) fill(c.color) else M3.tint(C.TEXT, 12f)
                val wInk = if (on) inkOn(wb) else M3.ink(C.TEXT, wb, 3.0)
                val tile = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(9), ctx.dpi(10), ctx.dpi(9), ctx.dpi(10))
                    background = M3.rounded(bg, if (shaped && !on) 28f else 16f, ctx); alpha = if (dead) 0.4f else 1f
                    addView(FrameLayout(ctx).apply {
                        background = GradientDrawable().apply { setColor(wb); if (shaped && !on) shape = GradientDrawable.OVAL else cornerRadius = ctx.dpf(13f) }
                        addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(c.icon, wInk, false) }, FrameLayout.LayoutParams(-1, -1))
                    }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                    addView(M3.text(ctx, 11f, 700).apply { text = c.name }, M3.lp().apply { topMargin = ctx.dpi(6) })
                    if (c.badge.isNotEmpty()) addView(M3.text(ctx, 11f, if (on) 600 else 400, if (on) M3.ink(c.color, bg, 4.5) else C.TEXT).apply { text = c.badge; alpha = if (on) 1f else 0.6f }, M3.lp().apply { topMargin = ctx.dpi(6) })
                    if (!dead) {
                        setOnClickListener { tileTap(c) }
                        setOnLongClickListener {
                            val path = M3.str(card, "detail_path")
                            if (path != null) p.run(JSONObject().put("action", "navigate").put("navigation_path", path), null, "none") else M3DetailSheet.open(p, card, c.live.firstOrNull() ?: c.entities.first())
                            true
                        }
                    }
                }
                if (mark == null) grid.addView(tile) else grid.addView(FrameLayout(ctx).apply {
                    addView(tile, FrameLayout.LayoutParams(-1, -1))
                    val mc = fill(c.color)
                    val m = if (mark == "badge") FrameLayout(ctx).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(mc) }
                        addView(IconView(ctx, 14, false).apply { gravity = Gravity.CENTER; set(c.markIcon, inkOn(mc), false) }, FrameLayout.LayoutParams(-1, -1))
                    } else View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(mc) } }
                    val sz = ctx.dpi(if (mark == "badge") 22 else 10)
                    addView(m, FrameLayout.LayoutParams(sz, sz, Gravity.TOP or Gravity.END).apply { topMargin = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                })
            }
            grid.visibility = if (!manual && cats.isNotEmpty()) View.VISIBLE else View.GONE
            empty.visibility = if (!manual && cats.isEmpty()) View.VISIBLE else if (manual && cardsGrid.childCount == 0) View.VISIBLE else View.GONE
            empty.text = M3.t(ctx, if (manual) "room_manual_empty" else "room_empty")
            (grid.layoutParams as LinearLayout.LayoutParams).topMargin = if (chipRow.visibility == View.VISIBLE) ctx.dpi(12) else 0
            (empty.layoutParams as LinearLayout.LayoutParams).topMargin = if (chipRow.visibility == View.VISIBLE) ctx.dpi(12) else 0
            (cardsGrid.layoutParams as LinearLayout.LayoutParams).topMargin = if (grid.visibility == View.VISIBLE || chipRow.visibility == View.VISIBLE) ctx.dpi(8) else 0
            applyFold()
        }

        val ids = (watched(card) + listOfNotNull(M3.str(card, "temperature_entity"), M3.str(card, "humidity_entity"), M3.str(card, "power_entity"),
            M3.str(card, "presence_entity")) + listOf("power_entities", "extra_sensors", "window_entities", "door_entities").flatMap { k -> M3.list(card.optJSONArray(k)).map { it.toString() } }).toSet()
        var pending = false
        val again = Runnable { pending = false; render() }
        for (id in ids) p.bind(id) { if (!pending) { pending = true; f.post(again) } }
        foldEntity?.let { fe -> p.bind(fe) { st(fe)?.state?.let { s -> folded = s == "on"; applyFold() } } }
        render()
        return f
    }
}

/**
 * Wrapping flow layout. minItem: grid repeat(auto-fit, minmax(minItem, 1fr)); columns: fixed column count;
 * otherwise plain wrap (chips). fill stretches items to the column width. Tag FULL = whole row.
 */
class M3Flow(ctx: android.content.Context, val hGap: Int, val vGap: Int, val minItem: Int = 0, val columns: Int = 0, val fill: Boolean = false) : ViewGroup(ctx) {
    companion object { const val FULL = "m3flow_full" }
    private fun cols(w: Int): Int = when {
        columns > 0 -> columns
        minItem > 0 -> max(1, (w + hGap) / (minItem + hGap)).let { c -> minOf(c, max(1, childCount)) }
        else -> 0
    }
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val n = cols(w)
        var y = 0
        if (n > 0) {
            val cw = (w - hGap * (n - 1)) / n
            var col = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i); if (c.visibility == GONE) continue
                val full = c.tag == FULL
                if (full && col > 0) { y += rowH + vGap; col = 0; rowH = 0 }
                val cwI = if (full) w else cw
                c.measure(MeasureSpec.makeMeasureSpec(cwI, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                rowH = max(rowH, c.measuredHeight)
                col = if (full) n else col + 1
                if (col >= n) { y += rowH + vGap; col = 0; rowH = 0 }
            }
            y += if (col > 0) rowH else -vGap
            // equal row heights for tiles
            if (fill) for (i in 0 until childCount) { /* heights settled in layout */ }
        } else {
            var x = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i); if (c.visibility == GONE) continue
                val lp = c.layoutParams
                c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), if (lp.height > 0) MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + vGap; rowH = 0 }
                x += c.measuredWidth + hGap; rowH = max(rowH, c.measuredHeight)
            }
            y += rowH
        }
        setMeasuredDimension(w, max(0, y))
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val n = cols(w)
        if (n > 0) {
            val cw = (w - hGap * (n - 1)) / n
            var col = 0; var y = 0
            val row = mutableListOf<View>()
            fun flush() {
                val h = row.maxOfOrNull { it.measuredHeight } ?: 0
                for (v in row) {
                    if (fill && v.measuredHeight != h && v.tag != FULL) v.measure(MeasureSpec.makeMeasureSpec(v.measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
                }
                var x = 0
                for (v in row) { v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight); x += v.measuredWidth + hGap }
                y += h + vGap; row.clear(); col = 0
            }
            for (i in 0 until childCount) {
                val c = getChildAt(i); if (c.visibility == GONE) continue
                val full = c.tag == FULL
                if (full && col > 0) flush()
                row += c; col = if (full) n else col + 1
                if (col >= n) flush()
            }
            if (row.isNotEmpty()) flush()
        } else {
            var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i); if (c.visibility == GONE) continue
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + vGap; rowH = 0 }
                c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + hGap; rowH = max(rowH, c.measuredHeight)
            }
        }
    }
}

/**
 * Sichtbarkeit verschachtelter Karten (m3-cards shared/room-cards.ts + vehicle.ts allMet): hidden: true bzw. wahrer
 * Klartext blendet aus; visible = Bedingung(en) {entity, attribute, value|above|below|regex, for_minutes}, Rückfall entity der Karte.
 */
object M3Cond {
    private val MISSING = setOf("unavailable", "unknown", "none", "")
    private val ON_LIKE = setOf("on", "true", "yes", "1", "connected", "plugged", "plugged_in", "charging", "open", "unlocked")
    private val FALSY = setOf("", "false", "0", "off", "no", "none")

    fun cardVisible(p: Panel, c: JSONObject): Boolean {
        when (val h = c.opt("hidden")) {
            true -> return false
            is String -> if (!TemplateText.isTemplate(h) && h.trim().lowercase() !in FALSY) return false
        }
        return allMet(p, c.opt("visible"), M3.str(c, "entity"), System.currentTimeMillis())
    }

    fun entities(c: JSONObject): List<String> {
        val w = c.opt("visible") ?: return emptyList()
        val list = when (w) { is JSONObject -> listOf(w); is org.json.JSONArray -> (0 until w.length()).mapNotNull { w.optJSONObject(it) }; else -> emptyList() }
        val fb = M3.str(c, "entity")
        return list.mapNotNull { M3.str(it, "entity") ?: fb }
    }

    fun allMet(p: Panel, w: Any?, fb: String?, now: Long): Boolean = when (w) {
        null -> true
        is JSONObject -> met(p, w, fb, now)
        is org.json.JSONArray -> (0 until w.length()).all { i -> w.optJSONObject(i)?.let { met(p, it, fb, now) } ?: true }
        else -> true
    }

    private fun met(p: Panel, c: JSONObject, fb: String?, now: Long): Boolean {
        if (c.has("template")) { val tp = c.optString("template"); if (TemplateText.isTemplate(tp)) return false
            if (tp.trim().lowercase() in FALSY) return false
            if (!c.has("entity") && !c.has("value") && !c.has("above") && !c.has("below") && !c.has("regex")) return true }
        val id = M3.str(c, "entity") ?: fb ?: return false; val st = p.state(id) ?: return false
        val raw = if (c.has("attribute")) st.attrs.opt(c.optString("attribute"))?.takeIf { it != JSONObject.NULL }?.toString() ?: return false else st.state
        val lower = raw.lowercase()
        val ok = when {
            c.has("value") -> { val v = c.opt("value"); (if (v is org.json.JSONArray) (0 until v.length()).map { v.opt(it).toString() } else listOf(v.toString())).any { it.lowercase() == lower } }
            lower in MISSING -> return false
            c.has("regex") || c.has("above") || c.has("below") -> { val n = raw.replace(',', '.').toDoubleOrNull()
                (!c.has("regex") || Regex(c.optString("regex")).containsMatchIn(raw)) && (!c.has("above") || (n != null && n > c.optDouble("above"))) && (!c.has("below") || (n != null && n < c.optDouble("below"))) }
            else -> lower in ON_LIKE
        }
        if (!ok) return false
        val fm = c.optDouble("for_minutes", 0.0); if (fm > 0 && now - (st.lc * 1000).toLong() < fm * 60_000) return false
        return true
    }
}
