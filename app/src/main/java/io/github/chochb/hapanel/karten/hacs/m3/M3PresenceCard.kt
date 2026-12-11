package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-presence-card (src/m3-presence-card.ts): Personen als Avatar-Raster (Spalte ≥ 84, Lücke 10): Avatar 56/20 mit Ring 2,5
 * in Zustandsfarbe, Initialen 20/700 oder Bild, Statuspunkt 14/5 mit Symbol 9, Name 12/600, Status 10, „seit …“ 9.
 * layout compact: Pillen 56 (min 150) mit rundem Avatar 44, zu Hause gefüllt. Kopf-Chip 24 „n“ bzw. „Niemand da“.
 * Auto: alle person.*. Karte (show_map) nicht nativ.
 */
object M3PresenceCard : CardType {
    override val types = setOf("custom:m3-presence-card")
    override val specs = mapOf("custom:m3-presence-card" to """{"keys": ["animation", "auto_discover", "card_background", "card_version", "corners", "detail_mode", "entities", "exclude_entities", "exclude_label", "frameless", "glass_background", "hold_action", "home_color", "home_zone", "icon", "include_area", "include_label", "layout", "map_height", "map_max_zoom", "map_zoom", "name", "not_home_color", "person_actions", "person_popups", "presence_tint_opacity", "radius", "secondary_text_color", "shape_by_state", "show_distance", "show_map", "show_since", "sort", "tap_action", "text_color", "unknown_color", "zone_color", "zone_colors"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        if (card.optBoolean("frameless")) { f.background = null; f.setPadding(0, 0, 0, 0) }
        val compact = card.optString("layout") == "compact"
        val sec = C.TEXT
        val auto = card.optBoolean("auto_discover", true)
        val configured = card.optJSONArray("entities")?.let { a -> (0 until a.length()).mapNotNull { i -> when (val o = a.opt(i)) { is String -> o; is JSONObject -> M3.str(o, "entity"); else -> null } } } ?: emptyList()
        var discovered: List<String> = emptyList()
        fun ids() = if (auto) discovered else configured
        val colHome = M3.color(card.opt("home_color")) ?: M3.OK
        val colAway = M3.color(card.opt("not_home_color")) ?: 0xFF85B7EB.toInt()
        val colUnknown = M3.color(card.opt("unknown_color")) ?: 0xFF8F8B86.toInt()
        val colZone = M3.color(card.opt("zone_color")) ?: 0xFFA58FE8.toInt()
        val tintPct = card.optDouble("presence_tint_opacity", 18.0).toFloat()
        fun initials(n: String): String { val parts = n.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return when (parts.size) { 0 -> "?"; 1 -> parts[0].take(2).uppercase(); else -> "${parts[0][0]}${parts[1][0]}".uppercase() } }

        lateinit var render: () -> Unit
        render = render@{
            f.removeAllViews()
            val homeZoneCfg = M3.str(card, "home_zone")
            val homeZone = if (homeZoneCfg == null || homeZoneCfg == "zone.home") null else if (!homeZoneCfg.startsWith("zone.")) homeZoneCfg else p.state(homeZoneCfg)?.attrs?.optString("friendly_name")
            val mainHome = p.state("zone.home")?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: "Home"
            class Row(val id: String, val name: String, val st: EntityState, val status: String, val zone: String?, val color: Int, val icon: String)
            val rows = ids().mapNotNull { id ->
                val st = p.state(id) ?: return@mapNotNull null
                val name = st.attrs.optString("friendly_name").ifEmpty { id }
                val s = if (homeZone == null) st.state else if (st.state == homeZone) "home" else if (st.state == "home") mainHome else st.state
                when (s) {
                    "home" -> Row(id, name, st, "home", null, colHome, "mdi:home")
                    "not_home" -> Row(id, name, st, "not_home", null, colAway, "mdi:map-marker-outline")
                    "unknown", "unavailable" -> Row(id, name, st, "unknown", null, colUnknown, "mdi:help-circle-outline")
                    else -> Row(id, name, st, "zone", s, card.optJSONObject("zone_colors")?.opt(s)?.let { M3.color(it) } ?: colZone, "mdi:map-marker")
                }
            }.let { l ->
                val coll = java.text.Collator.getInstance(I18n.locale)
                val homeFirst = card.optString("sort", "home_first") == "home_first"
                fun rank(r: Row) = if (!homeFirst) 0 else when (r.status) { "home" -> 0; "zone" -> 1; "not_home" -> 2; else -> 3 }
                l.sortedWith(compareBy<Row> { rank(it) }.thenComparator { a, b -> coll.compare(a.name, b.name) })
            }
            val home = rows.count { it.status == "home" }
            fun statusText(r: Row) = when (r.status) { "home" -> M3.t(ctx, "presence_home"); "zone" -> r.zone!!; "not_home" -> M3.t(ctx, "presence_not_home"); else -> M3.t(ctx, "unavailable") }
            fun since(r: Row, short: Boolean): String? {
                if (!card.optBoolean("show_since") || r.status == "home") return null
                val m = Math.max(0L, Math.round((System.currentTimeMillis() - r.st.lc * 1000) / 60000.0)); if (m < 1) return null
                fun t(long: String, brief: String, n: Long) = M3.t(ctx, if (short) brief else long, "n" to n)
                if (m < 60) return t("since_minutes", "presence_for_minutes", m)
                val h = Math.round(m / 60.0); if (h < 24) return t("since_hours", "presence_for_hours", h)
                return t("since_days", "presence_for_days", Math.round(h / 24.0))
            }
            fun distance(r: Row): String? = if (card.optBoolean("show_distance") && r.status == "not_home" && r.st.attrs.opt("distance") is Number)
                "${java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 1 }.format(r.st.attrs.optDouble("distance"))} km" else null
            fun avatar(r: Row, sizeDp: Int, radiusDp: Float, ringDp: Float, home: Boolean, initDp: Float): FrameLayout {
                val tint = M3.tint(r.color, tintPct)
                val fill = if (home) M3.fill(r.color) else tint
                val av = FrameLayout(ctx).apply {
                    background = GradientDrawable().apply { cornerRadius = ctx.dpf(radiusDp); setColor(fill); setStroke(ctx.dpf(ringDp).toInt(), if (home) fill else r.color) }
                    clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(radiusDp)) } } }
                val pic = r.st.attrs.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" }
                if (pic != null) {
                    val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    av.addView(iv, FrameLayout.LayoutParams(-1, -1).apply { val m = ctx.dpf(ringDp).toInt(); setMargins(m, m, m, m) })
                    Images.load(pic, iv, ctx.dpi(sizeDp))
                } else av.addView(M3.text(ctx, initDp, 700, if (home) M3.on(fill) else M3.ink(r.color, tint, 4.5)).apply { text = initials(r.name); gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                return av
            }
            if (!compact) {
                val header = M3Header(ctx)
                header.bind(M3.str(card, "icon") ?: "mdi:account-group", C.PRIMARY, 14f, M3.str(card, "name") ?: M3.t(ctx, "presence_default_name"),
                    M3.t(ctx, "presence_subtitle", "home" to home, "total" to rows.size))
                if (rows.isNotEmpty()) {
                    val bg = if (home > 0) M3.tint(colHome, 20f) else M3.tint(C.TEXT, 8f)
                    val narrow = f.width in 1..ctx.dpi(300)
                    header.right.addView(M3.text(ctx, 12f, 700, if (home > 0) M3.ink(colHome, bg, 4.5) else HaUi.alpha(C.TEXT, 0.7f)).apply {
                        text = if (home > 0) "$home" else if (narrow) "0" else M3.t(ctx, "presence_nobody_home"); gravity = Gravity.CENTER
                        background = M3.rounded(bg, 12f, ctx); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0) }, LinearLayout.LayoutParams(-2, ctx.dpi(24)))
                }
                f.add(header)
            }
            if (rows.isEmpty()) { f.add(M3.text(ctx, 13f, 400).apply { text = M3.t(ctx, "presence_empty"); alpha = 0.6f; setPadding(0, ctx.dpi(12), 0, ctx.dpi(12)) }); return@render }
            if (!compact) {
                val grid = M3Flow(ctx, ctx.dpi(10), ctx.dpi(10), ctx.dpi(84))
                for (r in rows) {
                    val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4)) }
                    val wrap = FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false }
                    wrap.addView(avatar(r, 56, 20f, 2.5f, false, 20f), FrameLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                    wrap.addView(FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = ctx.dpf(5f); setColor(r.color); setStroke(ctx.dpi(2), M3.surface) }
                        addView(IconView(ctx, 9, false).apply { gravity = Gravity.CENTER; set(r.icon, android.graphics.Color.WHITE, false) }, FrameLayout.LayoutParams(-1, -1)) },
                        FrameLayout.LayoutParams(ctx.dpi(14), ctx.dpi(14), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, -ctx.dpi(2), -ctx.dpi(2)) })
                    cell.clipChildren = false
                    cell.addView(wrap, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                    cell.addView(M3.text(ctx, 12f, 600).apply { text = r.name; gravity = Gravity.CENTER }, M3.lp().apply { topMargin = ctx.dpi(6) })
                    cell.addView(M3.text(ctx, 10f, 400).apply { text = statusText(r) + (distance(r)?.let { " · $it" } ?: ""); alpha = 0.55f; gravity = Gravity.CENTER }, M3.lp().apply { topMargin = ctx.dpi(6) })
                    since(r, false)?.let { s -> cell.addView(M3.text(ctx, 9f, 400).apply { text = s; alpha = 0.45f; gravity = Gravity.CENTER }, M3.lp().apply { topMargin = ctx.dpi(6) }) }
                    attachActions(cell, p, card, r.id, "more-info", onTap = if (card.optJSONObject("person_popups")?.has(r.id) == true) ({ M3CardPopup.openPerson(p, card, r.id); Unit }) else null)
                    grid.addView(cell)
                }
                f.add(grid)
            } else {
                val grid = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), ctx.dpi(150))
                for (r in rows) {
                    val isHome = r.status == "home"
                    val pill = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        background = M3.rounded(M3.wash, if (isHome && card.optBoolean("shape_by_state")) 16f else 28f, ctx); setPadding(ctx.dpi(6), 0, ctx.dpi(16), 0); minimumHeight = ctx.dpi(56) }
                    pill.addView(avatar(r, 44, if (isHome && card.optBoolean("shape_by_state")) 14f else 22f, 2f, isHome, 15f), LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                    val extra = since(r, true) ?: distance(r)
                    pill.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 14f, 600).apply { text = r.name })
                        addView(M3.text(ctx, 12f, 400).apply { text = statusText(r) + (extra?.let { " · $it" } ?: ""); alpha = 0.65f }) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
                    attachActions(pill, p, card, r.id, "more-info", onTap = if (card.optJSONObject("person_popups")?.has(r.id) == true) ({ M3CardPopup.openPerson(p, card, r.id); Unit }) else null)
                    pill.layoutParams = android.view.ViewGroup.LayoutParams(-1, ctx.dpi(56))
                    grid.addView(pill)
                }
                f.add(grid)
            }
        }
        val bound = HashSet<String>()
        fun bindAll() { for (id in ids()) if (bound.add(id)) p.bind(id) { render() } }
        if (auto) {
            val tokens = HashMap<String, Int>()
            f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
            M3.templateList(p, "{{ states.person | map(attribute='entity_id') | list | tojson }}") { a -> f.post {
                val exc = card.optJSONArray("exclude_entities")?.let { x -> (0 until x.length()).map { x.optString(it) } }?.toSet() ?: emptySet()
                val inc = card.optJSONArray("include_area")?.let { x -> (0 until x.length()).map { x.optString(it) } }?.takeIf { it.isNotEmpty() }
                val lab = M3.labelFilter(card)
                discovered = (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() && it !in exc && !Registry.isHidden(it) && (inc == null || Registry.areaIdOf(it) in inc) && lab(it) }
                for (id in discovered) if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it }
                bindAll(); render() } }
        }
        bindAll(); render()
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow && card.optBoolean("show_since")) render(); f.postDelayed(this, 60_000) } }
        f.postDelayed(tick, 60_000)
        return f
    }
}
