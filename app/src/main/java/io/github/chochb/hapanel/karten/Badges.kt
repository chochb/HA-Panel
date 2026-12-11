package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** View-Badges: entity, shortcut und custom:mushroom-template-badge. */
object Badges {
    fun row(badges: JSONArray, p: Panel): FlowRow {
        val flow = FlowRow(p.act)
        for (i in 0 until badges.length()) {
            var card = when (val b = badges.opt(i)) {
                is String -> JSONObject().put("type", "entity").put("entity", b)
                is JSONObject -> b
                else -> null
            } ?: continue
            // hui-state-label-badge: wie entity mit show_name (Standard an)
            // ab 2.27 (HP-029): auch name, icon, image und Aktionen (tap/hold/double_tap) übernehmen
            if (card.optString("type") == "state-label") { val src = card; card = JSONObject().put("type", "entity").put("entity", src.optString("entity"))
                .apply {
                    for (k in listOf("visibility", "name", "icon", "image", "tap_action", "hold_action", "double_tap_action", "show_icon", "show_state"))
                        src.opt(k)?.takeIf { it != JSONObject.NULL }?.let { put(k, it) }
                }
                .put("show_name", src.opt("show_name") ?: true).apply { src.optString("color").ifEmpty { null }?.let { put("color", it) } } }
            // hui-entity-filter-badge: passende Entitäten als eigene Badges (Bedingungen wie entity-filter-Karte)
            if (card.optString("type") == "entity-filter") { filterBadges(card, p, flow); continue }
            val v = styled(card, p) ?: continue
            flow.addView(v)
            p.visibility(v, card.optJSONArray("visibility"), card.optString("entity").ifEmpty { null })
        }
        return flow
    }

    /**
     * Badge mit Theme-Stilen und eigenem card_mod (ab 3.0b9, #25): Symbolfarbe/-größe über `ha-icon`/`ha-state-icon`,
     * Jinja live wie bei Karten (Variablen config/entity); scheitert die Vorlage, erscheint das Badge ohne Stil.
     * Das Mushroom-Vorlagen-Badge wertet card_mod selbst aus.
     */
    private fun styled(card: JSONObject, p: Panel): View? {
        val host = ThemeCss.Host("hui-" + card.optString("type").ifEmpty { "entity" } + "-badge")
        fun build(c: JSONObject): View? = ThemeCss.build("card-mod-badge", host, listOf("badge")) {
            CardMod.withIcon(CardMod.static(c)?.css?.let { CardMod.iconStyleOf(it, host) }) { badge(c, p) }
        }
        if (card.optString("type") == MUSH_BADGE || !CardMod.hasTemplate(card)) return build(card)
        val box = android.widget.FrameLayout(p.act)
        var last: String? = null
        fun show(c: JSONObject) { val v = build(c) ?: return; box.removeAllViews(); box.addView(v) }
        Templates.renderIds(p, CardMod.raw(card)!!, Templates.mushVars(card), null, {
            if (last == null) { last = ""; AppLog.add("card_mod: Vorlage fehlerhaft (Badge), ohne Stil"); show(JSONObject(card.toString()).apply { remove("card_mod") }) }
        }) { css ->
            if (css == last) return@renderIds
            last = css
            show(JSONObject(card.toString()).put("card_mod", JSONObject().put("style", css)))
        }
        return box
    }

    private const val MUSH_BADGE = "custom:mushroom-template-badge"

    private fun filterBadges(cfg: JSONObject, p: Panel, flow: FlowRow) {
        val arr = cfg.optJSONArray("entities") ?: return
        val ents = (0 until arr.length()).mapNotNull { i -> arr.opt(i).let { if (it is String) JSONObject().put("entity", it) else it as? JSONObject } }
        val views = ents.map { e ->
            val c = JSONObject(e.toString()).put("type", "entity"); c.remove("conditions"); c.remove("state_filter")
            badge(c, p)?.also { flow.addView(it) }
        }
        fun ok(e: JSONObject): Boolean {
            val id = e.optString("entity")
            val conds = e.optJSONArray("conditions") ?: cfg.optJSONArray("conditions")
            if (conds != null) return Visibility.eval(JSONArray().apply {
                for (k in 0 until conds.length()) conds.optJSONObject(k)?.let { c -> put(JSONObject(c.toString()).apply { if (!has("entity")) put("entity", id) }) }
            }, p, id)
            val sf = e.optJSONArray("state_filter") ?: cfg.optJSONArray("state_filter") ?: return true
            val s = p.state(id)?.state
            return (0 until sf.length()).any { k -> sf.opt(k).let { f -> (f is String && f == s) || (f is JSONObject && f.optString("value") == s && f.optString("operator", "==") == "==") } }
        }
        ents.forEachIndexed { i, e -> p.bind(e.optString("entity")) { views[i]?.visibility = if (ok(e)) View.VISIBLE else View.GONE } }
    }

    private fun truthy(o: Any?, def: Boolean): Boolean = when (o) {
        null, JSONObject.NULL -> def
        is Boolean -> o
        is String -> o.isNotEmpty() && o != "false"
        else -> def
    }

    /**
     * Mushroom-Template-Badge (lovelace-mushroom, template-badge): icon, color, content, label als Jinja,
     * Symbolfarbe nach Mushroom-Farbname; card_mod-Variablen (auch mit Jinja) für Hintergrund, Text, Symbol.
     */
    private fun mushroom(card: JSONObject, p: Panel, pill: LinearLayout, icon: IconView, text: TextView) {
        val ctx = p.act
        val label = TextView(ctx).apply { haFont("var(--ha-badge-font-size, var(--ha-font-size-s))", 10f); setTextColor(C.DIM); visibility = View.GONE }
        // eigene Spalte mit Label (Jinja) statt der des Entity-Badges
        (text.parent as? android.view.ViewGroup)?.let { pill.removeView(it as View); it.removeView(text) }
        // Spalte nach dem breitesten Text (beide WRAP; MATCH_PARENT in einer WRAP-Spalte schnitt das Label ab)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(label, LinearLayout.LayoutParams(WRAP, WRAP)); addView(text, LinearLayout.LayoutParams(WRAP, WRAP)) }
        pill.addView(col, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.space(2) })
        val id = card.optString("entity").ifEmpty { null }
        var style: CardMod.Style? = CardMod.static(card)
        var iconName = ""
        var colorName = ""
        fun apply() {
            val s = style
            pill.background = cardBg(ctx, s?.background ?: C.TILE, s?.noBorder != true, 18f)
            text.setTextColor(s?.text ?: C.TEXT)
            label.setTextColor(s?.secondary ?: C.DIM)
            val c = s?.icon ?: colorName.ifEmpty { null }?.let { s?.mushColor(it) ?: Templates.parseColor(it) } ?: C.TEXT
            val name = iconName.ifEmpty { null } ?: id?.let { Icons.forEntity(it, p.state(it)) }
            if (name == null) icon.visibility = View.GONE else { icon.visibility = View.VISIBLE; icon.set(name, c, false) }
        }
        Templates.renderIds(p, card.optString("icon"), Templates.mushVars(card), card.opt("entity_id")) { iconName = it.trim(); apply() }
        Templates.renderIds(p, card.optString("color"), Templates.mushVars(card), card.opt("entity_id")) { colorName = it.trim(); apply() }
        Templates.renderIds(p, card.optString("content"), Templates.mushVars(card), card.opt("entity_id")) { r -> text.text = r.trim(); text.visibility = if (r.isBlank()) View.GONE else View.VISIBLE }
        Templates.renderIds(p, card.optString("label"), Templates.mushVars(card), card.opt("entity_id")) { r -> label.text = r.trim(); label.visibility = if (r.isBlank()) View.GONE else View.VISIBLE }
        CardMod.watch(card, p) { style = it; apply() }
        if (id != null) p.bind(id) { apply() }
        apply()
        attachActions(pill, p, card, id, if (id != null) "more-info" else "none", defHold = if (id != null) "more-info" else "none")
    }

    private fun badge(card: JSONObject, p: Panel): View? {
        // ab 2.41: M3 Cards m3-badge
        if (card.optString("type") == M3Badge.TYPE) return M3Badge.create(card, p)
        // ab 2.47: Stil „M3“ des Displays → Entitäts-Badges im Look von m3-badge
        if (Screen.cardStyle == "m3" && card.optString("type", "entity") == "entity" && card.optString("entity").isNotEmpty())
            return M3Badge.create(M3Badge.fromEntityBadge(card), p)
        val ctx = p.act
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = cardBg(ctx, radiusDp = 18f)
            // ha-badge: Höhe 36, padding 0 12px, Abstand Symbol–Text 8 (ha-space-2), Text 12px medium
            setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            minimumHeight = ctx.dpi(36)
        }
        val icon = IconView(ctx, 18, false)
        val text = TextView(ctx).apply {
            haFont("var(--ha-badge-font-size, var(--ha-font-size-s))", 12f, "medium"); setTextColor(C.TEXT); letterSpacing = 0.1f / 12f
            maxLines = 1; haLine("var(--ha-line-height-condensed)")
        }
        // ha-badge mit label: Bezeichnung (10px, --secondary-text-color) über dem Inhalt
        val lab = TextView(ctx).apply {
            haFont("var(--ha-font-size-xs)", 10f, "medium"); setTextColor(C.DIM); maxLines = 1; includeFontPadding = false
            visibility = View.GONE
        }
        // Texte mit WRAP_CONTENT: ohne Angabe gibt ein senkrechtes LinearLayout MATCH_PARENT vor; dann fordert setText bei
        // kürzerem Text kein neues Layout an und die Breite vom ersten Text (z. B. Entitäts-ID vor den Zuständen) blieb
        // im Messcache stehen (Badge „Gute Nacht“ 222 statt ~95 px, 21.11.2026)
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(lab, LinearLayout.LayoutParams(WRAP, WRAP)); addView(text, LinearLayout.LayoutParams(WRAP, WRAP)) }
        pill.addView(icon, LinearLayout.LayoutParams(WRAP, WRAP))
        pill.addView(texts, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.space(2) })
        when (card.optString("type", "entity")) {
            "shortcut" -> {
                // color: benannte Farbe für das Symbol
                // ohne text/icon wie getShortcutCardDefaults: Bezeichnung und Symbol des Navigationsziels
                val ta = card.optJSONObject("tap_action")
                val nav = if (ta?.optString("action") == "navigate") NavInfo.of(ta.optString("navigation_path"), p.act.dashboardId(), p.act.dashboardConfig()) else null
                // --badge-color: color, sonst --primary-color (hui-shortcut-badge)
                icon.set(card.optString("icon").ifEmpty { null } ?: nav?.second ?: "mdi:gesture-tap", card.optString("color").ifEmpty { null }?.let { StateColor.named(it) } ?: C.PRIMARY, false)
                val t = card.optString("text").trim().ifEmpty { nav?.first.orEmpty() }
                text.text = t
                if (t.isEmpty()) { text.visibility = View.GONE; pill.setPadding(ctx.dpi(9), 0, ctx.dpi(9), 0) }
                attachActions(pill, p, card, null, "none", defHold = "none")
            }
            "entity" -> {
                val id = card.optString("entity")
                // display_type (ältere Form): minimal = nur Symbol, complete = Name + Zustand, standard = Zustand
                val dt = card.optString("display_type").ifEmpty { null }
                val showIcon = truthy(card.opt("show_icon"), true)
                val showName = truthy(card.opt("show_name"), dt == "complete")
                val showState = truthy(card.opt("show_state"), dt != "minimal")
                // show_entity_picture: Bild der Entität (rund 24) statt Symbol
                // image (state-label, ab 2.27): festes Bild statt Symbol
                val fixedImage = card.optString("image").ifEmpty { null }
                val pic = if (fixedImage != null || truthy(card.opt("show_entity_picture"), false)) android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
                    visibility = View.GONE
                }.also { pill.addView(it, 0, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginStart = -ctx.dpi(6) }) } else null
                var lastPic: String? = null
                if (!showIcon) icon.visibility = View.GONE
                val iconCfg = card.optString("icon").ifEmpty { null }
                p.bind(id) {
                    val st = p.state(id)
                    // color: none = ohne Farbe, Farbname = diese Farbe bei aktivem Zustand, sonst Zustandsfarbe
                    // wie hui-entity-badge: eigene Farbe nur aktiv, Licht in RGB, sonst Zustandsfarbe; ohne Farbe
                    // aktiv --primary-color, inaktiv --state-inactive-color (ha-badge.active)
                    val cfgCol = card.optString("color").ifEmpty { null }
                    val active = StateColor.isActive(id, st)
                    val rgb = st?.attrs?.optJSONArray("rgb_color")
                    val col = when {
                        cfgCol != null && cfgCol != "state" -> if (active) StateColor.named(cfgCol) else null
                        Ha.domain(id) == "light" && rgb != null -> StateColor.lightColor(rgb.optInt(0), rgb.optInt(1), rgb.optInt(2))
                        else -> StateColor.stateColor(id, st)
                    } ?: if (active) C.PRIMARY else StateColor.INACTIVE
                    icon.set(iconCfg ?: Icons.forEntity(id, st), col, false)
                    if (pic != null) {
                        val url = fixedImage ?: st?.attrs?.optString("entity_picture")?.ifEmpty { null }
                        pic.visibility = if (url != null && showIcon) View.VISIBLE else View.GONE
                        icon.visibility = if (url != null || !showIcon) View.GONE else View.VISIBLE
                        if (url != null && url != lastPic) { lastPic = url; Images.load(url, pic, ctx.dpi(48)) }
                    }
                    // wie hui-entity-badge: Name und Zustand → label = Name, Inhalt = Zustand (zwei Zeilen)
                    val name = if (showName) Ha.cardName(card, "name", st, id) else null
                    // state_content: eigene Zustandsangabe (Attribute, last_changed …) wie Kacheln
                    val state = if (showState) (if (card.has("state_content")) Ha.stateContent(id, st, card.opt("state_content")) else StdUtil.timestamp(st, card.optString("time_format").ifEmpty { null }, id) ?: Ha.stateText(id, st)) else null
                    lab.text = if (name != null && state != null) name else ""
                    lab.visibility = if (name != null && state != null) View.VISIBLE else View.GONE
                    val content = state ?: name
                    text.text = content ?: ""
                    text.visibility = if (content == null) View.GONE else View.VISIBLE
                    // ab 2.13 (HP-094) wie hui-entity-badge: unbekannte Entität = Fehler-Badge (Bezeichnung ID, rotes Symbol)
                    if (st == null && id.isNotEmpty()) {
                        lab.text = id; lab.visibility = View.VISIBLE
                        text.text = I18n.s(R.string.txt_entity_not_found); text.visibility = View.VISIBLE
                        icon.visibility = View.VISIBLE; pic?.visibility = View.GONE
                        icon.set("mdi:alert-circle", Theme.color("red-color", 0xFFF44336.toInt()), false)
                    } else if (!showIcon) icon.visibility = View.GONE
                    // ha-badge icon-only: ohne Inhalt quadratisch (36), ohne Innenabstand
                    val iconOnly = text.visibility == View.GONE
                    val pad = if (iconOnly) ctx.dpi(9) else ctx.dpi(12)
                    if (pill.paddingLeft != pad) pill.setPadding(pad, 0, pad, 0)
                }
                attachActions(pill, p, card, id, "more-info")
            }
            "custom:mushroom-template-badge" -> mushroom(card, p, pill, icon, text)
            // hui-alert-badge: Melder; aktiv Fläche in Alarmfarbe (0,3) bzw. pulsierend, sonst clear_color (Standard keine)
            "alert" -> {
                val id = card.optString("entity")
                val showIcon = truthy(card.opt("show_icon"), true); val showName = truthy(card.opt("show_name"), false); val showState = truthy(card.opt("show_state"), true)
                if (!showIcon) icon.visibility = View.GONE
                var anim: android.animation.ValueAnimator? = null
                p.bind(id) {
                    val st = p.state(id)
                    val active = StateColor.isActive(id, st)
                    val cfg = if (active) card.optString("alert_color", "state") else card.optString("clear_color", "none")
                    val color: Int? = when (cfg) { "none", "" -> null; "state" -> StateColor.stateColor(id, st); else -> StateColor.named(cfg) ?: Theme.parse(cfg) }
                    icon.set(card.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), color ?: C.DIM, false)
                    val name = Ha.cardName(card, "name", st, id) ?: id
                    val content = if (showState) Ha.stateText(id, st) else if (showName) name else null
                    lab.text = if (showState && showName) name else ""; lab.visibility = if (showState && showName) View.VISIBLE else View.GONE
                    text.text = content ?: ""; text.visibility = if (content == null) View.GONE else View.VISIBLE
                    anim?.cancel(); anim = null
                    val bg = pill.background
                    if (color != null) {
                        val tint = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(HaUi.alpha(color, 0.3f)) }
                        pill.background = android.graphics.drawable.LayerDrawable(arrayOf(cardBg(ctx, radiusDp = 18f), tint))
                        if (active && card.optBoolean("pulse")) anim = android.animation.ValueAnimator.ofInt(0, 77).apply {
                            duration = 1000; repeatMode = android.animation.ValueAnimator.REVERSE; repeatCount = android.animation.ValueAnimator.INFINITE
                            addUpdateListener { tint.alpha = it.animatedValue as Int * 255 / 77 }; start() }
                    } else if (bg is android.graphics.drawable.LayerDrawable) pill.background = cardBg(ctx, radiusDp = 18f)
                }
                attachActions(pill, p, card, id, "more-info")
            }
            // hui-power-total-badge / hui-gas-total-badge / hui-water-total-badge: Bezeichnung (title oder Standard) über
            // dem Wert; Leistung aus den stat_rate-Quellen der Energie-Einstellungen, Durchfluss in der Einheit der ersten Quelle
            "power-total", "gas-total", "water-total" -> {
                val type = card.optString("type")
                val (ic, col) = when (type) {
                    "power-total" -> "mdi:home-lightning-bolt" to C.PRIMARY
                    "gas-total" -> "mdi:fire" to Theme.color("energy-gas-color", 0xFF8E021B.toInt())
                    else -> "mdi:water" to Theme.color("energy-water-color", 0xFF00BCD4.toInt())
                }
                icon.set(ic, col, false)
                lab.text = card.optString("title").ifEmpty {
                    when (type) {
                        "power-total" -> I18n.s(R.string.txt_power_usage)
                        "gas-total" -> I18n.s(R.string.txt_gas_flow_rate)
                        else -> I18n.s(R.string.txt_water_flow_rate)
                    }
                }
                lab.visibility = View.VISIBLE
                // render() ohne Daten: nichts
                pill.visibility = View.GONE
                var watched = false; var tries = 0
                fun update(prefs: JSONObject) {
                    text.text = if (type == "power-total") {
                        val w = Energy.totalPower(p, prefs)
                        if (w >= 1000) Energy.fmt(w / 1000, "kW", 2) else Energy.fmt(w, "W", 0)
                    } else Energy.totalFlow(p, prefs, type.removeSuffix("-total")).let { (v, u) -> Energy.fmt(v, u, 1) }
                }
                fun load() {
                    Energy.prefs(p) { prefs ->
                        if (prefs == null) { if (++tries < 15) pill.postDelayed({ load() }, 2000); return@prefs }
                        pill.visibility = View.VISIBLE
                        if (!watched) {
                            watched = true
                            val ids = if (type == "power-total") Energy.rateIds(prefs, setOf("solar", "home", "grid", "battery"))
                                else Energy.rateIds(prefs, setOf(type.removeSuffix("-total")))
                            // stat_rate-Entitäten stehen nicht in der Konfiguration: eigenes Abo
                            ids.forEach { id -> if (p.state(id) == null) p.subscription { c -> c.watch(id) { update(prefs) } }; p.bind(id) { update(prefs) } }
                        }
                        update(prefs)
                    }
                }
                load()
            }
            else -> return null
        }
        return pill
    }
}
