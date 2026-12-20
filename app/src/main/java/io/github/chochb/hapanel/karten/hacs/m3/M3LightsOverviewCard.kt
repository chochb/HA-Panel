package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * m3-lights-overview-card (src/m3-lights-overview-card.ts): Licht je Raum (view rooms) oder je Lampe (view entities).
 * Kacheln auto-fit ≥104 (Lampen ≥140), Lücke 8, Polster 11/9, Radius 18; an: Tönung 20 % Lichtfarbe, aus 10 % grau.
 * Kopf-Zeile Symbol 13 + Name 10, Zustand Glühbirne 18 + „An/Aus“ 17/500, Zähler 10. Tippen schaltet den Raum (eine an →
 * alle aus, homeassistant.turn_on/off), Halten = Mehr-Infos. brightness_slider: Kachel als Dimmer (waagerecht).
 * Auto: light.* (include_domains) mit Bereich, je Bereich, group_handling.
 */
object M3LightsOverviewCard : CardType {
    override val types = setOf("custom:m3-lights-overview-card")
    override val specs = mapOf("custom:m3-lights-overview-card" to """{"keys": ["accent_color", "accent_opacity", "animation", "auto_discover", "brightness_slider", "card_background", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "columns", "corners", "default_collapsed", "detail_mode", "detail_options", "double_tap_action", "exclude_area", "exclude_entities", "exclude_floor", "exclude_labels", "exclude_state", "exclude_toggle_entities", "glass_background", "group_by_floor", "group_handling", "hide_device_name", "hide_empty_rooms", "hold_action", "icon", "include_area", "include_domains", "include_entities", "include_floor", "include_labels", "include_state", "name", "off_color", "on_color", "popup", "radius", "rooms", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_area", "show_count", "show_header", "slider_direction", "sort", "tap_action", "text_color", "tile_height", "tile_size", "tile_tint_opacity", "toggle_filter", "toggle_group_handling", "toggle_inherit_filters", "update_on_release", "view"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class Room(val key: String, val name: String, val icon: String?, val areaId: String?, val entities: List<String>, val toggle: List<String>)
    private class T(val key: String, val name: String, val icon: String, val entities: List<String>, val switchable: List<String>, val on: Int, val total: Int,
        val unavailable: Boolean, val secondary: String?, val areaName: String?, val brightness: Int?)

    @SuppressLint("ClickableViewAccessibility")
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = HaUi.alpha(C.TEXT, 0.7f)
        fun strs(o: JSONObject, k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }
        val manual = M3.objs(card.optJSONArray("rooms"))
        val auto = manual.isEmpty() && M3.bool(card, "auto_discover", true)
        var discovered: List<Room> = emptyList()
        val view = card.optString("view", "rooms")
        val onColor = M3.color(card.opt("on_color")) ?: M3.LIGHT
        val offColor = M3.color(card.opt("off_color")) ?: M3.OFF
        val accent = M3.color(card.opt("accent_color")) ?: onColor
        val drag = HashMap<String, Int>()
        val incS = strs(card, "include_state")?.takeIf { it.isNotEmpty() };  // leer = kein Filter (HA-Panel#70)
        val excS = strs(card, "exclude_state") ?: emptyList()
        val tf = card.optJSONObject("toggle_filter")
        fun showState(id: String) = p.state(id)?.state.let { (incS == null || it in incS) && it !in excS }
        fun toggleState(id: String): Boolean { val st = p.state(id)?.state; val i = tf?.let { strs(it, "include_state") }?.takeIf { it.isNotEmpty() }; val e = tf?.let { strs(it, "exclude_state") } ?: emptyList()
            return (i == null || st in i) && st !in e }

        fun discover(onDone: () -> Unit) {
            val domains = strs(card, "include_domains")?.takeIf { it.isNotEmpty() } ?: listOf("light")
            val af = M3AreaFloor.of(card); val incA = af.incA
            val incE = (strs(card, "include_entities") ?: emptyList()).toSet(); val excE = (strs(card, "exclude_entities") ?: emptyList()).toSet()
            val excT = (strs(card, "exclude_toggle_entities") ?: emptyList()).toSet()
            val tInc = tf?.let { strs(it, "include_area") } ?: emptyList(); val tExcE = (tf?.let { strs(it, "exclude_entities") } ?: emptyList()).toSet()
            val gh = card.optString("group_handling", "all"); val tgh = card.optString("toggle_group_handling", gh)
            val ids = Registry.idsIn(domains.toSet()).sorted()
            val groups = HashSet<String>(); val members = HashSet<String>()
            for (id in ids) p.state(id)?.attrs?.optJSONArray("entity_id")?.let { a -> if (a.length() > 0) { groups += id; for (i in 0 until a.length()) members += a.optString(i) } }
            fun grouping(id: String, h: String) = when (h) { "prefer_groups" -> id !in members; "prefer_members" -> id !in groups; else -> true }
            val buckets = LinkedHashMap<String, Pair<ArrayList<String>, ArrayList<String>>>()
            for (id in ids) {
                val area = Registry.areaIdOf(id) ?: continue
                val hidden = id !in incE && Registry.isHidden(id)
                val passes = af.passes(area) && id !in excE && (incE.isEmpty() || id in incE || incA.isNotEmpty())
                val shown = !hidden && grouping(id, gh) && passes
                val sw = grouping(id, tgh) && passes && id !in excT && id !in tExcE && (tInc.isEmpty() || area in tInc)
                if (!shown && !sw) continue
                val b = buckets.getOrPut(area) { ArrayList<String>() to ArrayList() }
                if (shown) b.first += id; if (sw) b.second += id
            }
            discovered = buckets.filter { it.value.first.isNotEmpty() }.map { (a, b) ->
                Room("area:$a", Registry.areaName(a) ?: a, Registry.areaEntry(a)?.optString("icon")?.takeIf { it.isNotEmpty() && it != "null" }, a, b.first.sorted(), b.second.sorted()) }
            onDone()
        }

        /** popup-Aktion (lights-overview _popupConfig): dieselbe Karte, auf den Raum eingeschränkt, oder popup.card. */
        fun popup(t: T) {
            val pop = card.optJSONObject("popup") ?: JSONObject()
            val sc = JSONObject(card.toString())
            for (k in listOf("double_tap_action", "popup", "include_area", "exclude_area", "include_floor", "exclude_floor", "group_by_floor", "rooms")) sc.remove(k)
            sc.put("rooms", JSONArray().put(JSONObject().put("name", t.name).put("entities", JSONArray(t.entities)).put("toggle_entities", JSONArray(t.switchable))))
                .put("auto_discover", false).put("view", pop.optString("view").ifEmpty { "entities" }).put("sort", pop.optString("sort").ifEmpty { "name" })
                .put("show_area", pop.optBoolean("show_area", false)).put("show_header", pop.optBoolean("show_header", true))
                .put("tap_action", JSONObject().put("action", "toggle")).put("hold_action", JSONObject().put("action", "more-info"))
                .put("collapsible", false).put("glass_background", false).put("type", "custom:m3-lights-overview-card")
            M3CardPopup.openScoped(p, card, t.name, sc, t.entities.firstOrNull(), mapOf("entity_id" to t.entities.firstOrNull(), "name" to t.name,
                "area_id" to (if (t.key.startsWith("manual:") || t.key.startsWith("entity:")) null else t.key)))
        }

        fun tiles(): List<T> {
            val excG = (strs(card, "exclude_toggle_entities") ?: emptyList()).toSet()
            val rooms = if (manual.isNotEmpty()) manual.mapIndexed { i, r -> val exc = (strs(r, "exclude_toggle_entities") ?: emptyList()).toSet() + excG
                val ents = strs(r, "entities") ?: emptyList()
                Room("manual:$i", M3.str(r, "name") ?: "", M3.str(r, "icon"), null, ents.filter { showState(it) }, (strs(r, "toggle_entities") ?: ents).filter { it !in exc && toggleState(it) }) }
                else discovered.map { Room(it.key, it.name, it.icon, it.areaId, it.entities.filter { e -> showState(e) }, it.toggle.filter { e -> toggleState(e) }) }
            val out = if (view == "entities") rooms.flatMap { r -> r.entities.filter { p.state(it) != null }.map { id ->
                val st = p.state(id)!!; val on = st.state == "on"
                val dimmable = st.attrs.optJSONArray("supported_color_modes")?.let { a -> (0 until a.length()).any { a.optString(it) !in setOf("onoff", "unknown") } } ?: st.attrs.has("brightness")
                T("entity:$id", if (card.optBoolean("hide_device_name")) (Registry.registryName(id) ?: st.attrs.optString("friendly_name").ifEmpty { id }) else st.attrs.optString("friendly_name").ifEmpty { id },
                    st.attrs.optString("icon").takeIf { it.isNotEmpty() } ?: if (on) "mdi:lightbulb" else "mdi:lightbulb-outline", listOf(id),
                    if (id in r.toggle) listOf(id) else emptyList(), if (on) 1 else 0, 1, st.state == "unavailable" || st.state == "unknown",
                    if (card.optBoolean("show_area", true)) r.name else null, r.name,
                    if (card.optBoolean("brightness_slider") && id.startsWith("light.") && id in r.toggle && dimmable) (if (on) max(1, ((st.attrs.optDouble("brightness", 255.0)) / 2.55).roundToInt()) else 0) else null) } }
            else {
                val forceHide = incS != null || excS.isNotEmpty()
                rooms.map { r -> val ents = r.entities.filter { p.state(it) != null }
                    T(r.key, r.name, r.icon ?: M3RoomIcons.guess(r.name), ents, r.toggle.filter { p.state(it) != null }, ents.count { p.state(it)?.state == "on" }, ents.size,
                        ents.isEmpty(), null, r.name, null) }
                    .filter { !((card.optBoolean("hide_empty_rooms") || forceHide) && it.total == 0) }
            }
            return when (card.optString("sort", "name")) {
                "on_first" -> out.sortedWith(compareBy({ if (it.on > 0) 0 else 1 }, { it.name.lowercase() }))
                "area" -> { val ord = M3AreaFloor.areaOrder(); val nc = java.text.Collator.getInstance()   // HA-Reihenfolge wie areaOrder (#141)
                    fun aid(t: T) = if (t.key.startsWith("area:")) t.key.removePrefix("area:") else t.entities.firstOrNull()?.let { Registry.areaIdOf(it) }
                    out.sortedWith { a, b -> ord.compare(aid(a), aid(b)).takeIf { it != 0 } ?: nc.compare(a.areaName ?: "", b.areaName ?: "").takeIf { it != 0 } ?: nc.compare(a.name, b.name) } }
                else -> out.sortedBy { it.name.lowercase() }
            }
        }

        lateinit var render: () -> Unit
        fun toggleRoom(t: T) {
            if (t.switchable.isEmpty()) return
            val anyOn = t.switchable.any { p.state(it)?.state == "on" }
            p.call(if (anyOn) "homeassistant.turn_off" else "homeassistant.turn_on", JSONObject().put("entity_id", JSONArray(t.switchable)))
        }
        fun setBri(id: String, pct: Int) { if (pct <= 0) p.call("light.turn_off", JSONObject().put("entity_id", id))
            else p.call("light.turn_on", JSONObject().put("entity_id", id), JSONObject().put("brightness_pct", pct)) }

        render = render@{
            f.removeAllViews()
            val ts = tiles()
            val onRooms = ts.count { it.on > 0 }; val onLights = ts.sumOf { it.on }
            val emptyKey = if (view == "entities") "lights_overview_empty_entities" else "lights_overview_empty"
            if (card.optBoolean("show_header", true)) {
                val header = M3Header(ctx)
                header.bind(M3.str(card, "icon") ?: if (view == "entities") "mdi:lightbulb-multiple" else "mdi:lightbulb-group", accent, 12f,
                    M3.str(card, "name") ?: M3.t(ctx, "lights_overview_default_name"),
                    if (ts.isEmpty()) M3.t(ctx, emptyKey) else if (view == "entities") M3.t(ctx, "lights_overview_subtitle_entities", "on" to onLights, "total" to ts.size)
                    else M3.t(ctx, "lights_overview_subtitle", "rooms" to onRooms, "lights" to onLights))
                f.add(header)
            }
            if (ts.isEmpty()) { f.add(M3.text(ctx, 13f, 400, sec).apply { text = M3.t(ctx, emptyKey); gravity = Gravity.CENTER; alpha = 0.6f; setPadding(0, ctx.dpi(16), 0, ctx.dpi(16)) }); return@render }
            val cols = card.optInt("columns", 0).let { if (it > 0) it.coerceIn(1, 6) else 0 }
            val grid = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(if (view == "entities") 140 else 104), cols)
            val shaped = card.optBoolean("shape_by_state")
            // group_by_floor (m3-cards 2.18): Überschrift je Etage, Kacheln darunter in Kartenreihenfolge
            val groups = if (M3.bool(card, "group_by_floor", false)) M3AreaFloor.groupByFloor(ts) { t ->
                if (t.key.startsWith("area:")) t.key.removePrefix("area:") else t.entities.firstOrNull()?.let { Registry.areaIdOf(it) } } else listOf(null to ts)
            for ((gName, gItems) in groups) { if (groups.size > 1) grid.addView(M3AreaFloor.heading(ctx, gName, sec).apply { tag = M3Flow.FULL })
            for (t in gItems) {
                val slider = t.brightness != null
                val pct = if (slider) drag[t.key] ?: t.brightness!! else 0
                val on = if (slider) pct > 0 else t.on > 0
                val color = if (on) onColor else offColor
                val bg = M3.tint(color, if (on && !slider) 20f else 10f)
                val r = ctx.dpf(if (shaped && !on) 28f else 18f)
                val tile = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(9), ctx.dpi(11), ctx.dpi(9), ctx.dpi(11))
                    alpha = if (t.unavailable) 0.4f else 1f }
                if (slider) {
                    val base = GradientDrawable().apply { cornerRadius = r; setColor(bg) }
                    val fill = ClipDrawable(GradientDrawable().apply { cornerRadius = r; setColor(M3.tint(color, 34f)) }, Gravity.START, ClipDrawable.HORIZONTAL).apply { level = pct * 100 }
                    tile.background = LayerDrawable(arrayOf(base, fill))
                } else tile.background = GradientDrawable().apply { cornerRadius = r; setColor(bg) }
                tile.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(20)
                    addView(IconView(ctx, 13, false).apply { set(t.icon, color, false) })
                    addView(M3.text(ctx, 10f, 400).apply { text = t.name; alpha = 0.7f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(4) }) })
                val stateLabel = if (slider && on) "$pct %" else if (on) M3.t(ctx, "lights_overview_on") else M3.t(ctx, "lights_overview_off")
                val stTv = M3.text(ctx, 17f, 500).apply { text = stateLabel; includeFontPadding = false }
                tile.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(28)
                    if (!slider) addView(IconView(ctx, 18, false).apply { set(if (on) "mdi:lightbulb-on" else "mdi:lightbulb-outline", color, false) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(4) })
                    addView(stTv) }, M3.lp().apply { topMargin = ctx.dpi(4) })
                val secondary = t.secondary ?: if (card.optBoolean("show_count", true) && t.total > 1) M3.t(ctx, "lights_overview_count", "on" to t.on, "total" to t.total) else null
                secondary?.let { s -> tile.addView(M3.text(ctx, 10f, 400, sec).apply { text = s; alpha = 0.55f; maxLines = 1; minHeight = ctx.dpi(15); gravity = Gravity.CENTER_VERTICAL }, M3.lp().apply { topMargin = ctx.dpi(4) }) }
                // Gesten
                val tapA = card.optJSONObject("tap_action"); val holdA = card.optJSONObject("hold_action")
                fun runTap() { if (tapA == null || tapA.optString("action") == "toggle") toggleRoom(t) else M3.run(p, tapA, t.entities.firstOrNull(), null, card = card) }
                fun runHold() { if (holdA != null && holdA.optString("action") != "popup") M3.run(p, holdA, t.entities.firstOrNull(), null, card = card) else if (view == "entities") t.entities.firstOrNull()?.let { M3DetailSheet.open(p, card, it) } else popup(t) }
                if (slider) {
                    val id = t.entities[0]; val slop = ViewConfiguration.get(ctx).scaledTouchSlop
                    var dx0 = 0f; var dy0 = 0f; var dragging = false; var decided = false; var held = false
                    val hold = Runnable { held = true; tile.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); runHold() }
                    fun pctAt(x: Float) = ((x / max(1, tile.width)) * 100).roundToInt().coerceIn(0, 100)
                    tile.setOnTouchListener { _, e -> when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { dx0 = e.x; dy0 = e.y; dragging = false; decided = false; held = false; tile.postDelayed(hold, 500); true }
                        MotionEvent.ACTION_MOVE -> {
                            if (!decided && (abs(e.x - dx0) > slop || abs(e.y - dy0) > slop)) { decided = true; tile.removeCallbacks(hold)
                                if (abs(e.y - dy0) > abs(e.x - dx0)) { tile.parent?.requestDisallowInterceptTouchEvent(false); return@setOnTouchListener false }
                                dragging = true; tile.parent?.requestDisallowInterceptTouchEvent(true) }
                            if (dragging) { val v = pctAt(e.x); drag[t.key] = v; ((tile.background as LayerDrawable).getDrawable(1)).level = v * 100; stTv.text = if (v > 0) "$v %" else M3.t(ctx, "lights_overview_off") }
                            true }
                        MotionEvent.ACTION_UP -> { tile.removeCallbacks(hold)
                            if (held) {} else if (dragging) { val v = drag[t.key] ?: 0; setBri(id, v); f.postDelayed({ drag.remove(t.key); render() }, 2000) }
                            else { val headH = (tile.getChildAt(0).bottom + ctx.dpi(4)); if (e.y <= headH) runTap() else { val v = max(1, pctAt(e.x)); drag[t.key] = v; setBri(id, v); render(); f.postDelayed({ drag.remove(t.key); render() }, 2000) } }
                            true }
                        MotionEvent.ACTION_CANCEL -> { tile.removeCallbacks(hold); true }
                        else -> false } }
                } else {
                    tile.setOnClickListener { if (!t.unavailable) runTap() }
                    tile.setOnLongClickListener { runHold(); true }
                }
                grid.addView(tile)
            } }
            f.add(grid)
        }
        val bound = HashSet<String>()
        fun ids() = if (manual.isNotEmpty()) manual.flatMap { (strs(it, "entities") ?: emptyList()) + (strs(it, "toggle_entities") ?: emptyList()) } else discovered.flatMap { it.entities + it.toggle }
        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        fun bindAll() { for (id in ids().toSet()) {
            if (bound.add(id)) p.bind(id) { if (drag.isEmpty()) render() }
            if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } } }
        if (auto) { discover { bindAll() }; f.postDelayed({ if (f.isAttachedToWindow) { discover { bindAll(); render() } } }, 4000) }
        bindAll(); render()
        return f
    }
}
