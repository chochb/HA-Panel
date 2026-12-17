package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * custom:m3-heading-card (ohne Kartenrahmen): Innenabstand 4 2 12; Symbol 30/11 (Glyphe 16, Tönung 20 %), Titel 15/700
 * (12–22, letter-spacing −0,2), Abstand 10. status: Zähler-Chip 24/9 (10/700, Tönung 18 %) und Aktionsknopf 30/15
 * (gedrückt 9, 11/600, Tönung 8 %); divider: Strich 2 (Stummel 14), Beschriftung in Versalien (1,2 Sperrung, 65 %);
 * collapsible: Pfeil 26/9 (zu 13, Tönung 7 %), blendet die Karten bis zur nächsten Überschrift aus.
 */
object M3HeadingCard : CardType {
    override val types = setOf("custom:m3-heading-card")
    override val specs = mapOf("custom:m3-heading-card" to """{"keys": ["action", "animation", "badge", "card_version", "collapse_memory", "collapse_state_entity", "color", "count_entities", "default_collapsed", "icon", "label", "scroll_duration", "scroll_on_expand", "show_icon", "style", "subtitle", "tap_action", "title", "title_size"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    const val TAG = "m3-heading"

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val style = card.optString("style", "simple")
        val color = M3.color(card.opt("color")) ?: C.PRIMARY
        if (style == "divider") {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(2), ctx.dpi(6), ctx.dpi(2), ctx.dpi(14)); tag = TAG }
            val tinted = if (card.has("color")) color else C.TEXT
            val rule = M3.tint(tinted, 52f)
            fun line() = View(ctx).apply { background = M3.rounded(rule, 1f, ctx) }
            val label = M3.str(card, "label")
            if (label == null) row.addView(line(), LinearLayout.LayoutParams(0, ctx.dpi(2), 1f))
            else {
                row.addView(line(), LinearLayout.LayoutParams(ctx.dpi(14), ctx.dpi(2)))
                row.addView(M3.text(ctx, card.optDouble("title_size", 15.0).toFloat().coerceIn(12f, 22f), 700, if (card.has("color")) M3.ink(color, M3.surface) else C.TEXT).apply {
                    text = label.uppercase(); letterSpacing = 1.2f / textSize * resources.displayMetrics.scaledDensity; alpha = if (card.has("color")) 1f else 0.65f },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10); marginEnd = ctx.dpi(10) })
                row.addView(line(), LinearLayout.LayoutParams(0, ctx.dpi(2), 1f))
            }
            return row
        }
        if (style == "card") return cardStyle(card, p, color)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(2), ctx.dpi(4), ctx.dpi(2), ctx.dpi(12)); tag = TAG }
        if (card.optBoolean("show_icon", true)) {
            val well = M3.tint(color, 20f)
            val ic = IconView(ctx, 16, false).apply { background = M3.rounded(well, 11f, ctx); set(M3.str(card, "icon") ?: "mdi:format-title", M3.ink(color, well), false) }
            root.addView(ic, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginEnd = ctx.dpi(10) })
        }
        val title = M3.text(ctx, card.optDouble("title_size", 15.0).toFloat().coerceIn(12f, 22f), 700).apply { text = M3.str(card, "title") ?: ""
            letterSpacing = -0.2f / textSize * resources.displayMetrics.scaledDensity }
        root.addView(title, LinearLayout.LayoutParams(-2, -2))
        if (style == "status") {
            val badgeCfg = M3.str(card, "badge")
            val counts = M3.list(card.optJSONArray("count_entities")).map { it.toString() }
            if (badgeCfg != null || counts.isNotEmpty()) {
                val bwell = M3.tint(color, 18f)
                val badge = M3.text(ctx, 10f, 700, M3.ink(color, bwell, 4.5)).apply { background = M3.rounded(bwell, 9f, ctx); gravity = Gravity.CENTER
                    setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0) }
                root.addView(badge, LinearLayout.LayoutParams(-2, ctx.dpi(24)).apply { marginStart = ctx.dpi(10) })
                val ids = if (counts.isNotEmpty()) counts else listOfNotNull(badgeCfg?.takeIf { it.contains('.') && p.state(it) != null })
                fun upd() {
                    badge.text = when {
                        counts.isNotEmpty() -> { val n = counts.count { p.state(it)?.state == "on" }
                            M3.t(ctx, "heading_badge_active", "n" to n) }
                        badgeCfg != null && p.state(badgeCfg) != null -> M3.stateWithUnit(badgeCfg, p.state(badgeCfg))
                        else -> badgeCfg ?: ""
                    }
                }
                if (ids.isEmpty()) upd() else ids.forEach { p.bind(it) { upd() } }
            }
            root.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            card.optJSONObject("action")?.let { a ->
                val awell = M3.tint(color, 8f)
                val btn = M3Button(ctx, 15f, 9f)
                btn.setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                btn.bind(awell, M3.ink(color, awell, 4.5), M3.str(a, "icon"), M3.str(a, "name"), 16f)
                btn.label.textSize = 11f; btn.label.typeface = Theme.typeface(600)
                attachActions(btn, p, a, null, "none", defHold = "none")
                root.addView(btn, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            }
        } else root.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        if (style == "collapsible") {
            val awell = M3.tint(color, 7f)
            val bg = GradientDrawable().apply { setColor(awell); cornerRadius = ctx.dpf(9f) }
            val arrow = IconView(ctx, 18, false).apply { background = bg; set("mdi:chevron-down", M3.ink(color, awell), false) }
            root.addView(arrow, LinearLayout.LayoutParams(ctx.dpi(26), ctx.dpi(26)))
            val key = "m3fold:" + (M3.str(card, "title") ?: "")
            val ent = M3.str(card, "collapse_state_entity")
            val prefs = ctx.getSharedPreferences("m3", Context.MODE_PRIVATE)
            var collapsed = if (ent != null) p.state(ent)?.state == "on" else prefs.getBoolean(key, card.optBoolean("default_collapsed", false))
            fun apply() {
                arrow.rotation = if (collapsed) -90f else 0f; bg.cornerRadius = ctx.dpf(if (collapsed) 13f else 9f)
                root.post { fold(root, collapsed) }
            }
            root.setOnClickListener {
                collapsed = !collapsed
                if (ent != null) p.callEntity(if (collapsed) "input_boolean.turn_on" else "input_boolean.turn_off", ent)
                else if (card.optString("collapse_memory", "device") == "device") prefs.edit().putBoolean(key, collapsed).apply()
                arrow.animate().rotation(if (collapsed) -90f else 0f).setDuration(350).start()
                bg.cornerRadius = ctx.dpf(if (collapsed) 13f else 9f)
                fold(root, collapsed)
            }
            if (ent != null) p.bind(ent) { val c = p.state(ent)?.state == "on"; if (c != collapsed) { collapsed = c; apply() } }
            root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { apply() }
                override fun onViewDetachedFromWindow(v: View) {}
            })
        } else attachActions(root, p, card, null, "none", defHold = "none")
        return root
    }

    /** Text des Zähler-Chips (status) bzw. Untertitel-Rückfall (card): count_entities „n an“, sonst badge (Entität oder Text). */
    private fun badgeText(card: JSONObject, p: Panel): String? {
        val counts = M3.list(card.optJSONArray("count_entities")).map { it.toString() }
        if (counts.isNotEmpty()) return M3.t(p.act, "heading_badge_active", "n" to counts.count { p.state(it)?.state == "on" })
        val b = M3.str(card, "badge") ?: return null
        return if (p.state(b) != null) M3.stateWithUnit(b, p.state(b)) else b
    }

    /**
     * style: card (2.16.0, #99): Kopf wie die anderen M3-Karten (Feld 44/16, Titel über subtitle, Aktion rechts),
     * ohne eigenen Innenabstand. subtitle darf eine Vorlage sein; fehlt er, der Text des Zähler-Chips.
     */
    private fun cardStyle(card: JSONObject, p: Panel, color: Int): View {
        val ctx = p.act
        val h = M3Header(ctx).apply { tag = TAG }
        val title = M3.str(card, "title") ?: M3.t(ctx, "heading_default_title")
        val icon = M3.str(card, "icon") ?: "mdi:format-title"
        val sub = M3.str(card, "subtitle")
        fun bind(text: String) { h.bind(icon, color, 20f, title, text); h.sub.alpha = 1f }
        when {
            sub != null && TemplateText.isTemplate(sub) -> { bind(""); Templates.render(p, sub) { bind(it.trim()) } }
            sub != null -> bind(sub)
            else -> {
                val ids = M3.list(card.optJSONArray("count_entities")).map { it.toString() } +
                    listOfNotNull(M3.str(card, "badge")?.takeIf { it.contains('.') })
                bind(badgeText(card, p) ?: "")
                ids.forEach { id -> p.bind(id) { bind(badgeText(card, p) ?: "") } }
            }
        }
        card.optJSONObject("action")?.let { a ->
            val awell = M3.tint(color, 8f)
            val btn = M3Button(ctx, 15f, 9f)
            btn.setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            btn.bind(awell, M3.ink(color, awell, 4.5), M3.str(a, "icon"), M3.str(a, "name"), 16f)
            btn.label.textSize = 11f; btn.label.typeface = Theme.typeface(600)
            attachActions(btn, p, a, null, "none", defHold = "none")
            h.right.addView(btn, LinearLayout.LayoutParams(-2, ctx.dpi(30)))
        }
        if (card.optJSONObject("tap_action") != null) attachActions(h, p, card, null, "none", defHold = "none")
        return h
    }

    /** Geschwister nach der Überschrift bis zur nächsten M3-Überschrift aus-/einblenden. */
    private fun fold(v: View, collapsed: Boolean) {
        var item: View = v
        while (true) { val par = item.parent as? ViewGroup ?: return; if (par.childCount > 1) break; item = par }
        val par = item.parent as ViewGroup
        var i = par.indexOfChild(item) + 1
        while (i < par.childCount) {
            val c = par.getChildAt(i)
            if (c.findViewWithTag<View>(TAG) != null) break
            c.visibility = if (collapsed) View.GONE else View.VISIBLE
            i++
        }
        par.requestLayout()
    }
}

/**
 * custom:m3-badge (Badge-Leiste): Glaspille mit Rand, Symbol im runden Tönungsfeld, Name klein über dem Wert (stacked)
 * oder in einer Zeile (inline). An: Feld eckiger und in Farbe gefüllt, Pille etwas eckiger. states: Beschriftung/Symbol/Farbe je Zustand.
 */
object M3Badge {
    private val BADGE_ONOFF = setOf("light", "switch", "fan", "input_boolean", "binary_sensor", "siren", "automation", "script", "media_player", "climate")
    private val BADGE_OFF = setOf("off", "false", "closed", "unlocked", "idle", "standby")
    const val TYPE = "custom:m3-badge"
    const val SPEC = """{"keys": ["color", "detail_mode", "detail_options", "double_tap_action", "entity", "hold_action", "icon", "layout", "name", "show_icon", "show_name", "show_state", "states", "tap_action"]}"""

    /** Entitäts-Badge von HA als m3-badge (Stil „M3“ des Displays, ab 2.47): gemeinsame Schlüssel bleiben, Farbe „state“ entfällt. */
    fun fromEntityBadge(c: JSONObject): JSONObject {
        val b = JSONObject().put("type", TYPE)
        for (k in listOf("entity", "icon", "show_name", "show_state", "show_icon", "tap_action", "hold_action", "double_tap_action", "visibility")) c.opt(k)?.let { b.put(k, it) }
        (c.opt("name") as? String)?.let { b.put("name", it) }
        c.optString("color").takeIf { it.isNotEmpty() && it != "state" && it != "none" }?.let { b.put("color", it) }
        return b
    }

    fun create(b: JSONObject, p: Panel): View? {
        val id = M3.str(b, "entity") ?: return null
        val ctx = p.act
        val layoutInline = b.optString("layout", "stacked") == "inline"
        val pillBg = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setStroke(1, 0x40646464) }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = pillBg
            setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(12), ctx.dpi(4)) }
        val wellBg = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = ctx.dpf(14f) }
        val icon = IconView(ctx, 16, false).apply { background = wellBg }
        val name = M3.text(ctx, if (layoutInline) 12f else 10f, 500).apply { alpha = 0.7f }
        val value = M3.text(ctx, 12f, 700)
        val texts = LinearLayout(ctx).apply { orientation = if (layoutInline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(-2, -2)); addView(value, LinearLayout.LayoutParams(-2, -2).apply { if (layoutInline) marginStart = ctx.dpi(6) }) }
        if (b.optBoolean("show_icon", true)) root.addView(icon, LinearLayout.LayoutParams(ctx.dpi(28), ctx.dpi(28)))
        root.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
        if (!b.optBoolean("show_icon", true)) root.setPadding(ctx.dpi(12), ctx.dpi(4), ctx.dpi(12), ctx.dpi(4))
        attachActions(root, p, b, id, "more-info", defHold = "none")
        p.bind(id) {
            val st = p.state(id)
            val rule = M3.objs(b.optJSONArray("states")).firstOrNull { r ->
                val raw = st?.state ?: ""
                when {
                    r.has("value") -> r.opt("value").toString() == raw
                    r.has("regex") -> Regex(r.optString("regex")).containsMatchIn(raw)
                    r.has("above") || r.has("below") -> { val n = raw.toDoubleOrNull(); n != null && (!r.has("above") || n > r.optDouble("above")) && (!r.has("below") || n < r.optDouble("below")) }
                    else -> true
                }
            }
            // m3-badge: „an“ nur für Ein/Aus-Domains, deren Zustand nicht off/closed/idle … ist
            val on = st != null && M3.domain(id) in BADGE_ONOFF && st.state.lowercase() !in BADGE_OFF && st.state !in setOf("unavailable", "unknown", "none", "")
            val col = M3.color(rule?.opt("color")) ?: M3.color(b.opt("color")) ?: C.PRIMARY
            val well = if (on) col else M3.tint(col, 20f)
            wellBg.setColor(well); wellBg.cornerRadius = ctx.dpf(if (on) 9f else 14f)
            pillBg.cornerRadius = ctx.dpf(if (on) 14f else 18f)
            pillBg.setColor(HaUi.alpha(M3.surface, 0.75f))
            icon.set(M3.str(rule ?: JSONObject(), "icon") ?: M3.str(b, "icon") ?: st?.attrs?.optString("icon")?.ifEmpty { null } ?: Icons.forEntity(id, st),
                if (on) (if (M3.lum(col) > 0.4) 0xFF1C1B1F.toInt() else 0xFFFFFFFF.toInt()) else M3.ink(col, well), false)
            name.text = M3.name(b, id, st); name.visibility = if (b.optBoolean("show_name", true)) View.VISIBLE else View.GONE
            value.text = M3.str(rule ?: JSONObject(), "label") ?: M3.stateWithUnit(id, st); value.visibility = if (b.optBoolean("show_state", true)) View.VISIBLE else View.GONE
            name.setTextColor(C.TEXT); value.setTextColor(C.TEXT)
        }
        return root
    }
}
