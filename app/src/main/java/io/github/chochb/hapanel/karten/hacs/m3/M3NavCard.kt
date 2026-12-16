package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * m3-nav-card (src/m3-nav-card.ts): Navigationsleiste. Varianten footer/header/floating/sheet (Leiste 62, Innenabstand 6, Lücke 2,
 * Kapsel; Einträge ≥56×50, Marker 56×32/16 über dem Symbol bei Beschriftung darunter, sonst ganzer Eintrag 17/11), segmented
 * (Pillengruppe 44/22, Einträge 18). Aktiv = Pfad/Match, Tönung 16 % oder solid; Beschriftung 11 (daneben 14), Sichtbarkeit
 * always/active_only/never. Badges (Vorlage/Entität/Zählung, count|dot), Untermenü (Tippen/Halten, Liste/Raster), runder
 * Aktionsknopf (nur floating; sonst Menüeinträge in der Leiste), Schublade (sheet_items/sheet_cards). Jinja2 in Name/Symbol/Farbe/hidden.
 * Andocken: footer/floating/sheet unten, header oben über der Seite (Platzreserve in der Spalte); in der Fußzeile der Ansicht oder mit inline: true im Fluss.
 */
object M3NavCard : CardType {
    override val types = setOf("custom:m3-nav-card")
    override val specs = mapOf("custom:m3-nav-card" to """{"keys": ["accent_color", "accent_opacity", "action_button", "active_style", "animation", "auto_hide_on_scroll", "bar_scroll", "blur", "breakpoint", "card_background", "card_version", "collapse_on_navigate", "config_from", "container_opacity", "container_style", "corners", "desktop", "detail_mode", "detail_options", "edge_distance", "glass_background", "haptics", "hidden", "icon", "icon_size", "icon_visibility", "item_background", "items", "label_position", "label_size", "label_visibility", "marker_motion", "max_width", "mobile", "name", "page_transition", "page_transition_ms", "pill_size", "position", "preload_views", "radius", "secondary_text_color", "sheet_action", "sheet_cards", "sheet_columns", "sheet_default", "sheet_item_style", "sheet_items", "sheet_max_height", "sheet_state_entity", "sheet_title", "show_icons", "size", "snap_points", "style", "styles", "submenu_columns", "submenu_style", "submenu_trigger", "swipe_direction", "swipe_navigation", "text_color"], "style": {"selectors": [".item", ".item:first-child", ".item:last-child", ".item:nth-child(N)"], "properties": ["background-image", "background-size", "background-position", "background-repeat"]}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val FALSY = setOf("", "0", "off", "false", "unavailable", "unknown", "none")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = FrameLayout(ctx)
        val tpl = HashMap<String, String>()          // Vorlage -> Ergebnis
        val tplSubs = HashSet<String>()
        lateinit var render: () -> Unit
        fun resolve(v: String?): String? {
            if (v == null) return null
            if (!v.contains("{{") && !v.contains("{%")) return v
            if (tplSubs.add(v)) p.subscription { c -> c.subscribe(JSONObject().put("type", "render_template").put("template", v).put("report_errors", false)) { ev ->
                val r = ev.opt("result"); val s = when (r) { null, JSONObject.NULL -> ""; else -> r.toString() }
                f.post { if (tpl[v] != s) { tpl[v] = s; render() } } } }
            return tpl[v]
        }
        fun resolveBool(v: Any?): Boolean = when (v) { null -> false; is Boolean -> v; is String -> resolve(v)?.trim()?.lowercase()?.let { it !in FALSY } ?: false; else -> true }
        fun str(o: JSONObject, k: String) = M3.str(o, k)

        // Breite: Kartenbreite unter breakpoint = mobile
        val dm = ctx.resources.displayMetrics
        fun layout(): JSONObject {
            val mobile = dm.widthPixels / dm.density < card.optDouble("breakpoint", 768.0)
            return card.optJSONObject(if (mobile) "mobile" else "desktop") ?: JSONObject()
        }
        fun currentPath(): String {
            val a = p.act; val views = a.config?.optJSONArray("views")
            val v = views?.optJSONObject(a.viewIndex)
            return "/${a.dashboard}/${v?.optString("path")?.ifEmpty { null } ?: a.viewIndex}"
        }
        fun abs(path: String) = if (path.startsWith("/")) path else "/${p.act.dashboard}/$path"
        fun isActive(item: JSONObject, cur: String): Boolean {
            str(item, "match")?.let { return try { Regex(it).containsMatchIn(cur) } catch (e: Exception) { false } }
            val target = str(item, "path")?.let { abs(it) }?.trimEnd('/') ?: return false
            val c = cur.trimEnd('/')
            if (c == target || c.startsWith("$target/")) return true
            // erste Ansicht ohne Pfad: /dash == /dash/<erste>
            val first = p.act.config?.optJSONArray("views")?.optJSONObject(0)
            return target == "/${p.act.dashboard}" && p.act.viewIndex == 0 && first != null
        }

        class Item(val cfg: JSONObject, val name: String, val icon: String, val color: Int, val active: Boolean, val disabled: Boolean, val badge: Triple<String, Boolean, Int>?, val picture: String?)

        fun badgeFor(o: JSONObject, color: Int): Triple<String, Boolean, Int>? {
            val b = o.optJSONObject("badge") ?: return null
            if (b.has("show_if") && !resolveBool(b.opt("show_if"))) return null
            val text = when {
                str(b, "template") != null -> resolve(str(b, "template")) ?: ""
                str(b, "entity") != null -> p.state(str(b, "entity")!!)?.state ?: ""
                b.optJSONArray("count_entities") != null -> { val a = b.optJSONArray("count_entities")!!; (0 until a.length()).count { p.state(a.optString(it))?.state == "on" }.toString() }
                else -> ""
            }.trim()
            if (text.lowercase() in FALSY) return null
            return Triple(text, (str(o, "badge_style") ?: "count") == "dot", M3.color(b.opt("color")) ?: color)
        }

        val accentDefault = M3.color(card.opt("accent_color")) ?: C.PRIMARY
        fun actionMenu(): List<JSONObject> = card.optJSONObject("action_button")?.optJSONArray("menu")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()

        fun run(o: JSONObject, kind: String) {
            val act = o.optJSONObject("${kind}_action")
            val fb = if (kind == "tap") str(o, "path")?.let { JSONObject().put("action", "navigate").put("navigation_path", it) } else null
            M3.run(p, act, str(o, "entity"), fb, card = card)
        }

        fun showMenu(title: String, entries: List<JSONObject>, grid: Boolean, cols: Int) {
            val d = M3SheetDialog(p, card, title)
            val cur = currentPath()
            val visible = entries.filter { !resolveBool(it.opt("hidden")) }
            if (grid) {
                val n = cols.coerceIn(2, 5).coerceAtMost(max(1, visible.size))
                visible.chunked(n).forEach { row -> d.content.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    row.forEachIndexed { i, e -> val col = M3.color(resolve(str(e, "color"))) ?: accentDefault; val well = M3.tint(col, 16f)
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(12), 0, ctx.dpi(12))
                            background = M3.rounded(M3.tint(C.TEXT, 5f), 16f, ctx)
                            addView(FrameLayout(ctx).apply { background = M3.rounded(well, 14f, ctx); addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(resolve(str(e, "icon")) ?: "mdi:circle-outline", M3.ink(col, well), false) }, FrameLayout.LayoutParams(-1, -1)) },
                                LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                            addView(M3.text(ctx, 12f, 600, C.TEXT, 2).apply { text = resolve(str(e, "name")) ?: ""; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) })
                            setOnClickListener { d.dismiss(); run(e, "tap") } }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(8) }) }
                    repeat(n - row.size) { addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = ctx.dpi(8) }) } },
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(8); marginStart = ctx.dpi(16); marginEnd = ctx.dpi(16) }) }
            } else for (e in visible) {
                val col = M3.color(resolve(str(e, "color"))) ?: accentDefault; val act = isActive(e, cur); val well = M3.tint(col, 16f)
                d.content.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), 0, ctx.dpi(16), 0)
                    if (act) background = M3.rounded(well, 16f, ctx)
                    addView(IconView(ctx, 22, false).apply { set(resolve(str(e, "icon")) ?: "mdi:circle-outline", if (act) M3.ink(col, well) else col, false) }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.dpi(16) })
                    addView(M3.text(ctx, 15f, if (act) 700 else 500).apply { text = resolve(str(e, "name")) ?: str(e, "path") ?: "" }, LinearLayout.LayoutParams(0, -2, 1f))
                    badgeFor(e, col)?.let { (t, dot, bc) -> addView(M3.text(ctx, 11f, 700, M3.on(M3.fill(bc))).apply { text = if (dot) "" else t; gravity = Gravity.CENTER; setPadding(ctx.dpi(6), 0, ctx.dpi(6), 0); background = M3.rounded(M3.fill(bc), 9f, ctx) },
                        LinearLayout.LayoutParams(if (dot) ctx.dpi(8) else -2, ctx.dpi(if (dot) 8 else 18))) }
                    setOnClickListener { d.dismiss(); run(e, "tap") } }, LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
            }
            d.show()
        }

        var sheetOpen = when (str(card, "sheet_default")) { "expanded" -> true; else -> false }
        var lastPath = ""

        // Andocken (footer/floating/sheet unten, header oben) wie das Original: Leiste liegt über der Seite im
        // Seitenrahmen (Elter der ScrollView), die Spalte bekommt unten/oben Platz in Leistenhöhe; in der
        // Fußzeile der Ansicht (keine ScrollView darüber) bleibt sie im Fluss.
        val overlay = FrameLayout(ctx)
        var dock: Triple<FrameLayout, View, Int>? = null      // Seitenrahmen, Spalte, ursprünglicher Abstand
        var dockTop = false
        fun variantNow(): String { val lay = layout(); return str(lay, "style") ?: str(card, "style") ?: "footer" }
        fun dockable() = M3.bool(card, "inline", false).not() && variantNow() in setOf("footer", "floating", "sheet", "header")
        fun reserve() { val d = dock ?: return; val col = d.second; val h = overlay.height
            if (dockTop) { if (col.paddingTop != d.third + h) col.setPadding(col.paddingLeft, d.third + h, col.paddingRight, col.paddingBottom) }
            else if (col.paddingBottom != d.third + h) col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, d.third + h) }
        overlay.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) overlay.post { reserve() } }
        fun undock() { val d = dock ?: return; dock = null
            (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
            if (dockTop) d.second.setPadding(d.second.paddingLeft, d.third, d.second.paddingRight, d.second.paddingBottom)
            else d.second.setPadding(d.second.paddingLeft, d.second.paddingTop, d.second.paddingRight, d.third) }
        fun tryDock() {
            if (dock != null || !dockable()) return
            var v: android.view.ViewParent? = f.parent
            while (v != null && v !is android.widget.ScrollView) v = v.parent
            val sv = v as? android.widget.ScrollView ?: return
            val holder = sv.parent as? FrameLayout ?: return
            val col = sv.getChildAt(0) ?: return
            dockTop = variantNow() == "header"
            dock = Triple(holder, col, if (dockTop) col.paddingTop else col.paddingBottom)
            (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
            holder.addView(overlay, FrameLayout.LayoutParams(-1, -2, if (dockTop) Gravity.TOP else Gravity.BOTTOM))
        }
        fun host(): FrameLayout = if (dock != null) overlay else f

        render = render@{
            f.removeAllViews(); overlay.removeAllViews()
            if (resolveBool(card.opt("hidden"))) return@render
            val lay = layout()
            if (M3.bool(lay, "hidden", false)) return@render
            val variant = str(lay, "style") ?: str(card, "style") ?: "footer"
            val cur = currentPath(); lastPath = cur
            val scale = card.optDouble("size", 1.0).toFloat().coerceIn(0.7f, 1.5f)
            fun s(dp: Float) = (ctx.dpf(dp) * scale).roundToInt()
            val bubble = variant == "floating" && card.optJSONObject("action_button")?.let { str(it, "icon") } != null
            val src = (card.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()) +
                (if (bubble || variant == "sheet") emptyList() else actionMenu())
            val items = src.filter { !resolveBool(it.opt("hidden")) }.map { o ->
                val col = M3.color(resolve(str(o, "color"))) ?: accentDefault
                val act = isActive(o, cur); val icon = resolve(str(o, "icon")) ?: "mdi:circle-outline"
                Item(o, resolve(str(o, "name")) ?: "", if (act) resolve(str(o, "active_icon")) ?: icon else icon, col, act, resolveBool(o.opt("disabled")), badgeFor(o, col), str(o, "picture"))
            }
            if (items.isEmpty()) { if (src.isEmpty()) host().addView(M3.text(ctx, 13f, 400).apply { text = M3.t(ctx, "nav_no_items"); alpha = 0.6f; setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) }); return@render }

            val labelPos = str(card, "label_position") ?: "below"
            val stacked = labelPos == "below" || labelPos == "above"
            val labelVis = str(lay, "label_visibility") ?: (if (lay.has("show_labels")) (if (M3.bool(lay, "show_labels", true)) "always" else "never") else null) ?: str(card, "label_visibility") ?: "always"
            val iconVis = str(card, "icon_visibility") ?: "always"
            fun vis(rule: String, active: Boolean) = rule == "always" || (rule == "active_only" && active) || (rule == "inactive_only" && !active)
            val solid = (str(card, "active_style") ?: "tint") == "solid"
            val plated = M3.bool(card, "item_background", false)
            val labelSize = card.optDouble("label_size", if (stacked) 11.0 else 14.0).toFloat() * scale
            val glyph = card.optDouble("icon_size", 22.0).toFloat()
            val pill = card.optDouble("pill_size", 1.0).toFloat()
            val segmented = variant == "segmented"
            // schwebend angedockt ohne max_width: so breit wie die Einträge (wie das Original), mittig
            val fit = str(card, "max_width") == "fit" || (!card.has("max_width") && dock != null && (variant == "floating" || variant == "sheet"))
            val container = str(card, "container_style") ?: (if (M3.bool(card, "glass_background", true)) "glass" else "solid")
            val opacity = card.optDouble("container_opacity", 100.0).toFloat() / 100f
            val barBg = M3.color(card.opt("card_background")) ?: when (container) { "transparent" -> 0; "solid" -> C.TILE; else -> HaUi.alpha(M3.surface, 0.72f) }
            val inkCol = M3.color(card.opt("text_color")) ?: C.TEXT

            fun badgeView(b: Triple<String, Boolean, Int>): View { val fill = M3.fill(b.third)
                return M3.text(ctx, 10f * scale, 700, M3.on(fill)).apply { text = if (b.second) "" else b.first.take(3); gravity = Gravity.CENTER; includeFontPadding = false
                    setPadding(if (b.second) 0 else s(4f), 0, if (b.second) 0 else s(4f), 0); minWidth = s(if (b.second) 8f else 16f)
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(99f); setColor(fill); setStroke(ctx.dpi(2), M3.surface) } } }

            fun itemView(it: Item): View {
                val fill = if (solid) M3.fill(it.color) else M3.tint(it.color, card.optDouble("accent_opacity", 16.0).toFloat())
                val activeInk = if (solid) M3.on(fill) else M3.ink(it.color, fill, 4.5)
                val ink = if (it.active) activeInk else inkCol
                val showLabel = it.name.isNotEmpty() && vis(labelVis, it.active)
                val showIcon = vis(iconVis, it.active)
                val glyphBox = FrameLayout(ctx).apply {
                    if (it.picture != null) addView(android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                        outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } }
                        Images.load(it.picture, this, s(24f), true) }, FrameLayout.LayoutParams(s(24f), s(24f), Gravity.CENTER))
                    else addView(IconView(ctx, (glyph * scale).roundToInt(), false).apply { gravity = Gravity.CENTER; set(it.icon, ink, false) }, FrameLayout.LayoutParams(-1, -1))
                    if (it.active && stacked && !segmented) background = M3.rounded(fill, 16f * scale * pill, ctx)
                    else if (plated && stacked && !segmented) background = M3.rounded(M3.tint(C.TEXT, 6f), 16f * scale, ctx)
                    it.badge?.let { b -> addView(badgeView(b), FrameLayout.LayoutParams(-2, s(if (b.second) 8f else 16f), Gravity.TOP or Gravity.END).apply { topMargin = s(if (b.second) 3f else 0f); marginEnd = s(if (b.second) 12f else 8f) }) }
                }
                val label = M3.text(ctx, labelSize, if (it.active) 700 else 500, ink).apply { text = it.name; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }
                val v = LinearLayout(ctx).apply {
                    orientation = if (stacked && !segmented) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                    alpha = if (it.disabled) 0.38f else if (it.active || segmented) 1f else 0.85f
                    val gW = if (stacked && !segmented) s(56f * pill) else s(28f); val gH = if (stacked && !segmented) s(32f * pill) else s(28f)
                    val withLabel = showLabel
                    if (labelPos == "above" && withLabel && stacked && !segmented) addView(label, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = s(2f) })
                    if (labelPos == "left" && withLabel && (!stacked || segmented)) addView(label, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = s(6f) })
                    if (showIcon) addView(glyphBox, LinearLayout.LayoutParams(gW, gH))
                    if (withLabel && (labelPos == "below" || (segmented && labelPos != "left") || labelPos == "right") && !(labelPos == "above" && stacked && !segmented))
                        addView(label, if (stacked && !segmented) LinearLayout.LayoutParams(-1, -2).apply { topMargin = s(2f) } else LinearLayout.LayoutParams(-2, -2).apply { if (showIcon) marginStart = s(if (segmented) 8f else 6f) })
                    if ((!stacked || segmented) && it.active) background = M3.rounded(fill, if (segmented) 18f * scale else 11f * scale, ctx)
                    else if ((!stacked || segmented) && plated) background = M3.rounded(M3.tint(C.TEXT, 6f), if (segmented) 18f * scale else 17f * scale, ctx)
                    if (!stacked || segmented) setPadding(s(if (segmented) 14f else 12f), 0, s(if (segmented) 14f else 12f), 0)
                }
                if (!it.disabled) {
                    val sub = it.cfg.optJSONArray("submenu")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                    val onHold = (str(card, "submenu_trigger") ?: "tap") == "hold"
                    fun openSub() = showMenu(it.name, sub, (str(card, "submenu_style") ?: "list") == "grid", card.optInt("submenu_columns", 3))
                    v.setOnClickListener { _ -> if (sub.isNotEmpty() && !onHold) openSub() else run(it.cfg, "tap") }
                    v.setOnLongClickListener { _ -> if (sub.isNotEmpty() && onHold) openSub() else if (it.cfg.has("hold_action")) run(it.cfg, "hold") else return@setOnLongClickListener false; true }
                }
                return v
            }

            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            // Leiste
            // ab 3.3.4b5: passt die Leiste mit max_width fit nicht in die Breite (z. B. in der Fußzeile der Ansicht),
            // rücken die Einträge erst enger zusammen und teilen sich sonst den Platz nach ihrer Breite – vorher bekam der
            // letzte nur den Rest und wurde zu „H…“ gekürzt
            val bar = object : LinearLayout(ctx) {
                fun need(): Int = paddingLeft + paddingRight + (0 until childCount).sumOf { i -> getChildAt(i).let { c ->
                    val lp = c.layoutParams as LinearLayout.LayoutParams
                    c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(lp.height.coerceAtLeast(0), MeasureSpec.EXACTLY))
                    c.measuredWidth + lp.marginStart + lp.marginEnd } }
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val avail = MeasureSpec.getSize(widthMeasureSpec)
                    if (!fit || segmented || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || childCount == 0 || need() <= avail) {
                        super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
                    if (!stacked) for (i in 0 until childCount) getChildAt(i).let { c -> c.setPadding(s(6f), c.paddingTop, s(6f), c.paddingBottom); c.minimumWidth = 0 }
                    if (need() > avail) for (i in 0 until childCount) getChildAt(i).let { c ->
                        (c.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = c.measuredWidth.toFloat().coerceAtLeast(1f) } }
                    super.onMeasure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.EXACTLY), heightMeasureSpec)
                }
            }.apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                val r = if (card.has("radius")) ctx.dpf(card.optDouble("radius").toFloat()) else ctx.dpf(999f)
                background = GradientDrawable().apply { cornerRadius = if (segmented) ctx.dpf(22f * scale) else r; setColor(barBg)
                    if (segmented && container != "transparent") setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.12f)) }
                alpha = opacity
                if (segmented) gravity = Gravity.CENTER
                val pad = if (segmented) s(4f) else s(6f); setPadding(pad, pad, pad, pad)
                items.forEachIndexed { i, it -> addView(itemView(it).apply { if (fit && !segmented) minimumWidth = s(64f); M3NavItemStyle.apply(card, this, i, items.size) }, if (segmented) LinearLayout.LayoutParams(-2, s(36f)).apply { if (i > 0) marginStart = s(4f) }
                    else LinearLayout.LayoutParams(if (fit) -2 else 0, s(50f), if (fit) 0f else 1f).apply { if (i > 0) marginStart = s(2f) }) }
            }
            val barH = if (segmented) s(44f) else s(62f)
            val maxW = when (val mw = card.opt("max_width")) { is Number -> ctx.dpi(mw.toInt()); is String -> mw.removeSuffix("px").toIntOrNull()?.let { ctx.dpi(it) } ?: -1; else -> -1 }

            // Schublade
            if (variant == "sheet") {
                val sheetItems = card.optJSONArray("sheet_items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                val sheetCards = card.optJSONArray("sheet_cards")
                val sheet = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(s(12f), s(8f), s(12f), s(8f))
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(30f); setColor(barBg) }
                    addView(FrameLayout(ctx).apply { addView(View(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.3f), 2f, ctx) }, FrameLayout.LayoutParams(ctx.dpi(42), ctx.dpi(4), Gravity.CENTER))
                        setOnClickListener { sheetOpen = !sheetOpen; render() } }, LinearLayout.LayoutParams(-1, ctx.dpi(20)))
                    if (sheetOpen) {
                        str(card, "sheet_title")?.let { tt -> addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            addView(M3.text(ctx, 16f, 700).apply { text = resolve(tt) ?: "" }, LinearLayout.LayoutParams(0, -2, 1f))
                            card.optJSONObject("sheet_action")?.let { sa -> addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(str(sa, "icon") ?: "mdi:cog", C.TEXT, false); setOnClickListener { M3.run(p, sa.optJSONObject("tap_action"), null, card = card) } }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))) } },
                            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(8) }) }
                        if (sheetItems.isNotEmpty()) {
                            val listStyle = str(card, "sheet_item_style") == "list"
                            val n = if (listStyle) 1 else card.optInt("sheet_columns", 4).coerceIn(1, 6)
                            sheetItems.filter { !resolveBool(it.opt("hidden")) }.chunked(n).forEach { row -> addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                                row.forEachIndexed { i, e -> val c = M3.color(resolve(str(e, "color"))) ?: accentDefault; val well = M3.tint(c, 16f)
                                    addView(LinearLayout(ctx).apply { orientation = if (listStyle) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL or (if (listStyle) Gravity.START else Gravity.CENTER_HORIZONTAL)
                                        setPadding(s(10f), s(10f), s(10f), s(10f)); background = M3.rounded(M3.tint(C.TEXT, 5f), 16f, ctx)
                                        addView(FrameLayout(ctx).apply { background = M3.rounded(well, 13f, ctx); addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(resolve(str(e, "icon")) ?: "mdi:circle-outline", M3.ink(c, well), false) }, FrameLayout.LayoutParams(-1, -1)) },
                                            LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                                        addView(M3.text(ctx, 12f, 600, C.TEXT, 2).apply { text = resolve(str(e, "name")) ?: ""; gravity = if (listStyle) Gravity.START else Gravity.CENTER },
                                            LinearLayout.LayoutParams(if (listStyle) 0 else -1, -2, if (listStyle) 1f else 0f).apply { if (listStyle) marginStart = ctx.dpi(12) else topMargin = ctx.dpi(6) })
                                        setOnClickListener { run(e, "tap"); if (M3.bool(card, "collapse_on_navigate", true)) { sheetOpen = false; render() } } },
                                        LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(8) }) }
                                repeat(n - row.size) { addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = ctx.dpi(8) }) } },
                                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(8) }) }
                        }
                        if (sheetCards != null) for (i in 0 until sheetCards.length()) sheetCards.optJSONObject(i)?.let { c -> Cards.create(c, p)?.let { v -> addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(8) }) } }
                    }
                    bar.background = null; bar.alpha = 1f
                    addView(bar, LinearLayout.LayoutParams(-1, barH))
                }
                col.addView(sheet, LinearLayout.LayoutParams(if (maxW > 0) maxW else -1, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            } else if (bubble) {
                val ab = card.optJSONObject("action_button")!!
                val c = M3.color(ab.opt("color")) ?: accentDefault; val tint = M3.tint(c, 16f)
                col.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(bar, if (fit) LinearLayout.LayoutParams(-2, barH) else LinearLayout.LayoutParams(0, barH, 1f))
                    addView(FrameLayout(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tint) }
                        addView(IconView(ctx, (24 * scale).roundToInt(), false).apply { gravity = Gravity.CENTER; set(str(ab, "icon")!!, M3.ink(c, tint, 3.0), false) }, FrameLayout.LayoutParams(-1, -1))
                        val menu = actionMenu()
                        (badgeFor(ab, c) ?: if (menu.any { badgeFor(it, c) != null }) Triple("", true, c) else null)?.let { b -> addView(badgeView(b), FrameLayout.LayoutParams(-2, s(if (b.second) 8f else 16f), Gravity.TOP or Gravity.END).apply { topMargin = s(6f); marginEnd = s(6f) }) }
                        setOnClickListener { if (menu.isNotEmpty()) showMenu(str(ab, "name") ?: "", menu, false, 3) else M3.run(p, ab.optJSONObject("tap_action"), null, card = card) } },
                        LinearLayout.LayoutParams(barH, barH).apply { marginStart = s(8f) }) }, LinearLayout.LayoutParams(if (maxW > 0) maxW else if (fit) -2 else -1, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
            } else {
                col.addView(bar, LinearLayout.LayoutParams(if (maxW > 0) maxW else if (fit) -2 else -1, barH).apply { gravity = Gravity.CENTER_HORIZONTAL })
            }
            val edge = if (segmented) 0 else ctx.dpi(card.optInt("edge_distance", if (variant == "floating" || variant == "sheet") 8 else 6))
            host().addView(col, FrameLayout.LayoutParams(-1, -2).apply { topMargin = edge; bottomMargin = edge; marginStart = if (variant == "floating" || variant == "sheet") ctx.dpi(8) else 0; marginEnd = if (variant == "floating" || variant == "sheet") ctx.dpi(8) else 0 })
        }

        // Badge-/hidden-Entitäten abonnieren
        val ids = HashSet<String>()
        fun collect(o: JSONObject?) { if (o == null) return
            o.optJSONObject("badge")?.let { b -> str(b, "entity")?.let { ids += it }; b.optJSONArray("count_entities")?.let { a -> for (i in 0 until a.length()) ids += a.optString(i) } } }
        card.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) { val o = a.optJSONObject(i); collect(o); o?.optJSONArray("submenu")?.let { s -> for (j in 0 until s.length()) collect(s.optJSONObject(j)) } } }
        card.optJSONObject("action_button")?.let { ab -> collect(ab); ab.optJSONArray("menu")?.let { a -> for (i in 0 until a.length()) collect(a.optJSONObject(i)) } }
        for (id in ids) { p.bind(id) { f.post { render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } } }
        val pre = ViewTreeObserver.OnPreDrawListener { if (currentPath() != lastPath) f.post { render() }; true }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.viewTreeObserver.addOnPreDrawListener(pre)
                val was = dock != null; tryDock(); if (currentPath() != lastPath || was != (dock != null)) render() }
            // 2.42b4: never change the view tree while Android detaches it (the overlay is a sibling in the page frame,
            // removing it mid-dispatch crashed the app in a loop on the XL) – undock afterwards, if still detached
            override fun onViewDetachedFromWindow(v: View) { f.viewTreeObserver.removeOnPreDrawListener(pre)
                f.post { if (!f.isAttachedToWindow && dock != null) { undock(); render() } } } })
        render()
        return f
    }
}
