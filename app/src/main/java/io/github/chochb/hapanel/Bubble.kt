package io.github.chochb.hapanel

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** custom:bubble-card (button + pop-up) und Bild-Karten. */
object Bubble {
    /** Pop-ups der aktuellen Ansicht (hash -> Konfiguration). */
    val popups = HashMap<String, JSONObject>()

    fun card(card: JSONObject, p: Panel): View? = when (card.optString("card_type")) {
        "pop-up" -> { popups[card.optString("hash")] = card; null }
        "button", "" -> button(card, p)
        "separator" -> separator(card, p)
        "media-player" -> media(card, p)
        "horizontal-buttons-stack" -> buttonsStack(card, p)
        "calendar" -> BubbleCalendar.create(card, p)
        else -> null
    }

    // Farben wie bubble-card (Variablenketten aus bubble-card.js)
    private val BG_BUTTON get() = Theme.color(arrayOf("bubble-button-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
    private val BG_ICON get() = Theme.color(arrayOf("bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
    private val BG_SUB get() = Theme.color(arrayOf("bubble-sub-button-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
    private val BG_POPUP get() = Theme.color(arrayOf("bubble-pop-up-main-background-color", "bubble-pop-up-background-color", "bubble-secondary-background-color", "background-color", "secondary-background-color"), C.DIALOG)

    /**
     * bubble-card horizontal-buttons-stack: Reihe von Tasten (n_link, n_name, n_icon, n_entity), Höhe 51, Abstand 8,
     * Radius/Fläche über --bubble-horizontal-buttons-stack-border-radius/-background-color (Ketten wie bubble-card.js).
     * Abweichung: steht im Abschnitt statt fest am unteren Rand.
     */
    private fun buttonsStack(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val radius = Theme.len("var(--bubble-horizontal-buttons-stack-border-radius, var(--bubble-border-radius, 32px))") ?: 32f
        val bg = Theme.parse("var(--bubble-horizontal-buttons-stack-background-color, var(--bubble-secondary-background-color, var(--background-color, var(--secondary-background-color))))") ?: C.BTN
        var n = 1
        while (card.has("${n}_link") || card.has("${n}_name")) {
            val link = card.optString("${n}_link")
            val id = card.optString("${n}_entity").ifEmpty { null }
            val iconCfg = card.optString("${n}_icon").ifEmpty { null }
            val btn = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = pressBg(ctx, HaUi.alpha(bg, Color.alpha(bg) / 255f * 0.8f), over(bg, C.TEXT, 0.12f), radius)
                setPadding(ctx.dpi(16), 0, ctx.dpi(16), 0)
                isClickable = true
                setOnClickListener { if (link.isNotEmpty()) p.act.navigate(link) }
            }
            val ic = IconView(ctx, 24, false)
            val tv = TextView(ctx).apply { textSize = 14f; setTextColor(C.TEXT); maxLines = 1 }
            btn.addView(ic, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)))
            btn.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
            val nameCfg = card.optString("${n}_name").ifEmpty { null }
            p.bind(id) {
                val st = id?.let { p.state(it) }
                ic.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:checkbox-blank-circle-outline", C.TEXT, false)
                tv.text = nameCfg ?: id?.let { Ha.friendly(st, it) } ?: ""
            }
            row.addView(btn, LinearLayout.LayoutParams(WRAP, ctx.dpi(51)).apply { if (row.childCount > 0) marginStart = ctx.dpi(8) })
            n++
        }
        return android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    /** Auswahlliste wie bubble-card (ha-dropdown): Variablenketten aus bubble-card.js, damit jedes Theme andocken kann. */
    private fun selectListStyle(): HaUi.ListStyle = HaUi.ListStyle(
        background = Theme.parse("var(--bubble-select-list-background-color, var(--bubble-select-main-background-color, var(--bubble-main-background-color, var(--card-background-color, var(--secondary-background-color)))))")
            ?.takeIf { Color.alpha(it) > 0 } ?: C.DIALOG,
        radiusDp = Theme.len("var(--bubble-select-list-border-radius, var(--bubble-border-radius, 32px))") ?: 32f,
        itemRadiusDp = Theme.len("var(--bubble-select-list-border-radius, var(--bubble-border-radius, 24px))") ?: 24f,
        selected = Theme.parse("var(--bubble-select-list-item-accent-color, var(--bubble-list-item-accent-color, var(--bubble-accent-color, var(--accent-color))))"),
    )

    /**
     * Fläche wie .bubble-container: Hintergrund, Rand --bubble-border, Schatten --bubble-box-shadow; bei durchscheinender
     * Fläche das Glas nach ha-card-backdrop-filter (HA legt es auf die ha-card der Karte); gedrückt 12 % Textfarbe.
     */
    internal fun surface(ctx: android.content.Context, fill: Int, radiusDp: Float): android.graphics.drawable.Drawable {
        var bw = 0f; var bc = 0
        Theme.raw("bubble-border")?.let { b ->
            val v = Theme.expand(b, 0).trim()
            if (v != "none") {
                Regex("(-?[0-9.]+)px").find(v)?.groupValues?.get(1)?.toFloatOrNull()?.let { bw = it }
                val col = v.replace(Regex("(-?[0-9.]+)px"), "").replace(Regex("\\b(solid|dashed|dotted)\\b"), "").trim()
                bc = Theme.parse(col) ?: 0
            }
        }
        val sh0 = Shadows.parse(Theme.raw("bubble-box-shadow"))
        val dm = ctx.resources.displayMetrics
        fun one(f0: Int): android.graphics.drawable.Drawable {
            // card-mod des Themes an .bubble-container (Fläche, Schatten, ::before mit Glas/Innenschatten)
            val cm = cardMod("bubble-container", f0, true, sh0)
            val f = cm.fill; val sh = cm.shadows
            val glass = cm.glass
            if (!glass && sh.isEmpty() && bw <= 0f) return GradientDrawable().apply { setColor(f); cornerRadius = ctx.dpf(radiusDp) }
            return CardSurface(f, ctx.dpf(radiusDp), if (bw > 0f) Math.max(1, (bw * dm.density + 0.5f).toInt()) else 0, bc, sh, dm.density, glass)
        }
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), one(over(fill, C.TEXT, 0.12f)))
            addState(intArrayOf(), one(fill))
        }
    }

    private fun separator(card: JSONObject, p: Panel): View {
        val ctx = p.act
        return TextView(ctx).apply {
            text = card.optString("name"); textSize = 15f; setTextColor(C.TEXT)
            setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(2))
        }
    }

    private fun button(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val type = card.optString("button_type", "switch")
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = surface(ctx, BG_BUTTON, Theme.px("bubble-button-border-radius") ?: Theme.px("bubble-border-radius") ?: 28f)
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
            minimumHeight = ctx.dpi(56)
        }
        val icon = IconView(ctx, 40, true).apply { neutralBg = BG_ICON; bgRadius(Theme.px("bubble-icon-border-radius")) }
        val name = TextView(ctx).apply { textSize = 14f; setTextColor(C.TEXT); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); maxLines = 1 }
        val state = TextView(ctx).apply { textSize = 12f; setTextColor(C.DIM); maxLines = 1 }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(state) }
        root.addView(icon, icon.lp())
        root.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        if (type == "slider" && id != null) {
            Features.create(JSONObject().put("type", if (Ha.domain(id) == "cover") "cover-position" else "light-brightness"), id, p)?.let {
                root.addView(it, LinearLayout.LayoutParams(0, ctx.dpi(40), 1.2f).apply { marginStart = ctx.dpi(8) })
            }
        }
        subButtons(card, p)?.let { root.addView(it) }
        val showState = card.optBoolean("show_state", false) || type == "state"
        if (!showState) state.visibility = View.GONE
        val iconCfg = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = id?.let { p.state(it) }
            name.text = card.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) } ?: ""
            val active = id != null && (type == "switch" || type == "slider") && Ha.isActive(st)
            icon.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap",
                if (active) Ha.activeColor(Ha.domain(id!!), st) else C.TEXT, active)
            if (showState && id != null) state.text = Ha.stateText(id, st)
        }
        // bubble-card: tap_action fuer die Karte, button_action fuer den Hintergrund; hier zusammengefasst
        val actions = card.optJSONObject("button_action")?.let { ba ->
            JSONObject(card.toString()).also { c -> for (k in ba.keys()) if (!card.has(k)) c.put(k, ba.get(k)) }
        } ?: card
        val defTap = if (id != null && type == "switch") "toggle" else if (id != null) "more-info" else "none"
        attachActions(root, p, actions, id, defTap, defHold = if (id != null) "more-info" else "none")
        attachActions(icon, p, actions, id, if (id != null) "more-info" else defTap, defHold = "none")
        return root
    }

    // ------------------------------------------------------------------ media-player

    private const val F_PAUSE = 1; private const val F_VOLUME_SET = 4; private const val F_PREV = 16; private const val F_NEXT = 32
    private const val F_ON = 128; private const val F_OFF = 256; private const val F_PLAY = 16384

    /**
     * bubble-card media-player: Kopfzeile (Symbol bzw. Cover, Titel/Interpret bzw. Name/Zustand, Haupt-Unterknöpfe),
     * Tasten Ein/Aus, Zurück, Wiedergabe, Weiter, Lautstärke (hide.*), wahlweise unten (main_buttons_position: bottom,
     * main_buttons_full_width), Unterknöpfe unten (sub_button.bottom, Gruppen, select), Cover als Hintergrund (cover_background).
     */
    private fun media(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val hide = card.optJSONObject("hide") ?: JSONObject()
        val bottom = card.optString("main_buttons_position") == "bottom"
        val full = card.optBoolean("main_buttons_full_width")
        val radius = Theme.px("bubble-media-player-border-radius") ?: Theme.px("bubble-border-radius") ?: 32f
        val root = object : FrameLayout(ctx) {}.apply {
            background = surface(ctx, BG_BUTTON, radius)
            clipToOutline = true
        }
        val coverBg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        val shade = View(ctx).apply { setBackgroundColor(Color.argb(150, 0, 0, 0)); visibility = View.GONE }
        root.addView(coverBg, FrameLayout.LayoutParams(MATCH, MATCH)); root.addView(shade, FrameLayout.LayoutParams(MATCH, MATCH))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8)) }
        root.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_VERTICAL))

        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(40) }
        val icon = IconView(ctx, 40, true).apply { neutralBg = BG_ICON; bgRadius(Theme.px("bubble-icon-border-radius")) }
        val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } } }
        val iconBox = FrameLayout(ctx).apply { addView(icon, FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))); addView(art, FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40))) }
        val name = TextView(ctx).apply { textSize = 13f; setTextColor(C.TEXT); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val sub = TextView(ctx).apply { textSize = 12f; setTextColor(C.DIM); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name); addView(sub) }
        top.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        top.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10); marginEnd = ctx.dpi(6) })
        subButtons(card, p)?.let { top.addView(it) }
        col.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

        // Haupttasten
        val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val volRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        val btns = ArrayList<Pair<String, IconView>>()
        fun mb(kind: String, ic: String, fn: () -> Unit) {
            val v = IconView(ctx, 36, true).apply { neutralBg = BG_SUB; bgRadius(Theme.px("bubble-sub-button-border-radius")); set(ic, C.TEXT, true); setOnClickListener { fn() } }
            btns += kind to v
            val lp = if (bottom && full) LinearLayout.LayoutParams(0, ctx.dpi(36), 1f) else LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36))
            if (btnRow.childCount > 0) lp.marginStart = ctx.dpi(6)
            btnRow.addView(v, lp)
        }
        val sf = { id?.let { p.state(it)?.attrs?.optInt("supported_features", 0) } ?: 0 }
        if (id != null) {
            if (!hide.optBoolean("power_button")) mb("power", "mdi:power") { p.toggle(id) }
            if (!hide.optBoolean("previous_button")) mb("prev", "mdi:skip-previous") { p.callEntity("media_player.media_previous_track", id) }
            if (!hide.optBoolean("play_pause_button")) mb("play", "mdi:play") { p.callEntity("media_player.media_play_pause", id) }
            if (!hide.optBoolean("next_button")) mb("next", "mdi:skip-next") { p.callEntity("media_player.media_next_track", id) }
            if (!hide.optBoolean("volume_button")) mb("vol", "mdi:volume-high") { btnRow.visibility = View.GONE; volRow.visibility = View.VISIBLE }
            val slider = HaSlider(ctx) { fr -> p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", fr.toDouble())) }
            volRow.addView(slider, LinearLayout.LayoutParams(0, ctx.dpi(36), 1f))
            volRow.addView(IconView(ctx, 36, true).apply { neutralBg = BG_SUB; set("mdi:close", C.TEXT, true)
                setOnClickListener { volRow.visibility = View.GONE; btnRow.visibility = View.VISIBLE } },
                LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(6) })
            p.bind(id) { val st = p.state(id); slider.color = StateColor.tileColor(id, st, null); slider.set(st?.attrs?.optDouble("volume_level", 0.0)?.toFloat() ?: 0f) }
        }
        val ctrl = FrameLayout(ctx).apply { addView(btnRow, FrameLayout.LayoutParams(if (bottom && full) MATCH else WRAP, WRAP)); addView(volRow, FrameLayout.LayoutParams(if (bottom) MATCH else ctx.dpi(200), WRAP)) }
        // Unterknöpfe unten
        val bottomSubs = bottomSubButtons(card, p)
        if (bottom) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(ctrl, LinearLayout.LayoutParams(0, WRAP, 1f))
            bottomSubs?.let { row.addView(it, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(6) }) }
            col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) })
        } else {
            top.addView(ctrl, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(6) })
            bottomSubs?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) }) }
        }

        val iconCfg = card.optString("icon").ifEmpty { null }
        val coverOn = card.optBoolean("cover_background")
        val showState = card.optString("state_content").isNotEmpty() || card.optBoolean("show_state", true)
        p.bind(id) {
            val st = id?.let { p.state(it) }
            val a = st?.attrs ?: JSONObject()
            val s = st?.state ?: "unavailable"
            val title = a.optString("media_title").ifEmpty { null }
            val artist = a.optString("media_artist").ifEmpty { null }
            val playing = s in setOf("playing", "paused") && title != null
            name.text = if (playing) title else card.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) } ?: ""
            sub.text = if (playing) (artist ?: Ha.stateText(id!!, st)) else if (showState && id != null) Ha.stateText(id, st) else ""
            sub.visibility = if (sub.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            val active = id != null && Ha.isActive(st)
            icon.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:speaker", if (active) Ha.activeColor("media_player", st) else C.TEXT, active)
            val pic = a.optString("entity_picture_local").ifEmpty { a.optString("entity_picture") }.ifEmpty { null }
            if (pic != null && s != "off") {
                art.visibility = View.VISIBLE; Images.load(pic, art, ctx.dpi(80))
                if (coverOn) { coverBg.visibility = View.VISIBLE; shade.visibility = View.VISIBLE; Images.load(pic, coverBg, ctx.dpi(240)) }
            } else { art.visibility = View.GONE; coverBg.visibility = View.GONE; shade.visibility = View.GONE }
            val f = sf()
            for ((k, b) in btns) {
                val on = s != "unavailable" && when (k) {
                    "prev" -> f and F_PREV != 0 && s != "off"
                    "next" -> f and F_NEXT != 0 && s != "off"
                    "play" -> (f and (F_PLAY or F_PAUSE) != 0) && s != "off"
                    "vol" -> f and F_VOLUME_SET != 0 && s != "off"
                    "power" -> f and (F_ON or F_OFF) != 0
                    else -> true
                }
                b.isEnabled = on; b.alpha = if (on) 1f else 0.4f
                if (k == "play") b.set(if (s == "playing") "mdi:pause" else "mdi:play", C.TEXT, true)
            }
        }
        val actions = card.optJSONObject("button_action")?.let { ba ->
            JSONObject(card.toString()).also { c -> for (k in ba.keys()) if (!card.has(k)) c.put(k, ba.get(k)) }
        } ?: card
        attachActions(root, p, actions, id, if (id != null) "more-info" else "none", defHold = if (id != null) "more-info" else "none")
        attachActions(iconBox, p, actions, id, if (id != null) "more-info" else "none", defHold = "none")
        return root
    }

    /** sub_button.bottom: Knöpfe und Gruppen (justify_content), Typ select als Auswahl-Pille. */
    private fun bottomSubButtons(card: JSONObject, p: Panel): View? {
        val list = (card.opt("sub_button") as? JSONObject)?.optJSONArray("bottom") ?: return null
        if (list.length() == 0) return null
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        fun one(b: JSONObject, into: LinearLayout) {
            val id = b.optString("entity").ifEmpty { null }
            val iconCfg = b.optString("icon").ifEmpty { null }
            if (b.optString("sub_button_type") == "select" && id != null) {
                val pill = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = pressBg(ctx, BG_SUB, over(BG_SUB, C.TEXT, 0.12f), 18f); setPadding(ctx.dpi(10), 0, ctx.dpi(8), 0)
                }
                val ic = IconView(ctx, 20, false)
                val tv = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                pill.addView(ic, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)))
                pill.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(6) })
                pill.addView(IconView(ctx, 20, false).apply { set("mdi:menu-down", C.DIM, false) })
                p.bind(id) {
                    val st = p.state(id)
                    ic.set(iconCfg ?: Icons.forEntity(id, st), C.TEXT, false)
                    tv.text = st?.let { Ha.stateText(id, it) } ?: ""
                }
                pill.setOnClickListener {
                    val st = p.state(id) ?: return@setOnClickListener
                    val opts = st.attrs.optJSONArray("options")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: return@setOnClickListener
                    HaUi.choose(ctx, b.optString("name").ifEmpty { Ha.friendly(st, id) }, opts.map { Registry.translateState(id, it, "") ?: it }, opts.map { null }, opts.indexOf(st.state), selectListStyle()) { i ->
                        p.callEntity("${Ha.domain(id)}.select_option", id, JSONObject().put("option", opts[i]))
                    }
                }
                val fill = b.optBoolean("fill_width")
                into.addView(pill, LinearLayout.LayoutParams(if (fill) 0 else WRAP, ctx.dpi(36), if (fill) 1f else 0f).apply { if (into.childCount > 0) marginStart = ctx.dpi(6) })
                p.visibility(pill, b.optJSONArray("visibility"), id)
                return
            }
            val ic = IconView(ctx, 36, true).apply { neutralBg = if (b.optBoolean("show_background", true)) BG_SUB else Color.TRANSPARENT
                bgRadius(Theme.px("bubble-sub-button-border-radius")) }
            into.addView(ic, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { if (into.childCount > 0) marginStart = ctx.dpi(6) })
            p.bind(id) {
                val st = id?.let { p.state(it) }
                val active = id != null && Ha.isActive(st) && Ha.domain(id) != "button"
                ic.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:circle", if (active) Ha.activeColor(Ha.domain(id!!), st) else C.TEXT, active && b.optBoolean("state_background", true))
            }
            val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
            attachActions(ic, p, b, id, defTap, defHold = if (id != null) "more-info" else "none")
            p.visibility(ic, b.optJSONArray("visibility"), id)
        }
        for (i in 0 until list.length()) {
            val e = list.optJSONObject(i) ?: continue
            val grp = e.optJSONArray("group")
            if (grp != null) {
                val g = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL or when (e.optString("justify_content")) { "flex-start", "start" -> Gravity.START; "center" -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END } }
                for (j in 0 until grp.length()) grp.optJSONObject(j)?.let { one(it, g) }
                row.addView(g, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (row.childCount > 0) marginStart = ctx.dpi(6) })
            } else one(e, row)
        }
        return row
    }

    internal fun subButtons(card: JSONObject, p: Panel): View? {
        val sb = card.opt("sub_button")
        val list: JSONArray = when (sb) {
            is JSONArray -> sb
            is JSONObject -> sb.optJSONArray("main") ?: return null
            else -> return null
        }
        if (list.length() == 0) return null
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (i in 0 until list.length()) {
            val b = list.optJSONObject(i) ?: continue
            val id = b.optString("entity").ifEmpty { null }
            val ic = IconView(ctx, 36, true).apply { neutralBg = BG_SUB; bgRadius(Theme.px("bubble-sub-button-border-radius")) }
            row.addView(ic, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(6) })
            val iconCfg = b.optString("icon").ifEmpty { null }
            p.bind(id) {
                val st = id?.let { p.state(it) }
                ic.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:circle", if (id != null && Ha.isActive(st) && Ha.domain(id) != "button") Ha.activeColor(Ha.domain(id), st) else C.TEXT, true)
            }
            val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
            attachActions(ic, p, b, id, defTap, defHold = if (id != null) "more-info" else "none")
            p.visibility(ic, b.optJSONArray("visibility"), id)
        }
        return row
    }

    /** Inhalt eines Pop-ups (Kopf, Karten); auch fuer das Echtbild im Builder. */
    fun popupView(card: JSONObject, p: Panel, own: MutableList<() -> Unit>, onClose: () -> Unit): LinearLayout {
        val ctx = p.act
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(BG_POPUP, ctx.dpf(Theme.px("bubble-pop-up-border-radius") ?: 20f))
            setPadding(ctx.dpi(14), ctx.dpi(14), ctx.dpi(14), ctx.dpi(18))
        }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = IconView(ctx, 36, true).apply { set(card.optString("icon").ifEmpty { "mdi:dots-horizontal" }, C.TEXT) }
        head.addView(icon, icon.lp())
        head.addView(TextView(ctx).apply { text = card.optString("name"); textSize = 17f; setTextColor(C.TEXT) },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        head.addView(iconButton(ctx, "mdi:close") { onClose() }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
        col.addView(head)
        val grid = SectionGrid(ctx)
        val prev = p.scope
        p.scope = own
        try {
            Cards.addAll(grid, card.optJSONArray("cards"), p)
        } finally {
            p.scope = prev
        }
        // Außenschatten der Karten zeichnet wie auf der Ansichtsseite eine ShadowHost-Spalte unter ihnen
        val host = ShadowHost(ctx).apply { orientation = LinearLayout.VERTICAL; addView(grid, LinearLayout.LayoutParams(MATCH, WRAP)) }
        val scroll = ScrollView(ctx).apply { addView(host) }
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(12) })
        return col
    }

    /** Gerade offenes Pop-up (für Screenshot und Fernsteuerung durch den Panel-Builder). */
    var current: Dialog? = null

    fun closePopup() { current?.dismiss(); current = null }

    fun openPopup(hash: String, p: Panel): Boolean {
        val card = popups[hash] ?: return false
        closePopup()
        val ctx = p.act
        val own = ArrayList<() -> Unit>()
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val closeOnClick = card.optBoolean("close_on_click")
        if (closeOnClick) p.afterAction = { d.dismiss() }
        val col = popupView(card, p, own) { d.dismiss() }
        d.setContentView(col)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((ctx.resources.displayMetrics.widthPixels * 0.94).toInt(), WRAP)
        d.window?.setGravity(Gravity.BOTTOM)
        // Abdunklung wie .bubble-backdrop: Farbe --bubble-backdrop-background-color, Filter --bubble-backdrop-filter
        // bzw. blur(backdrop_blur) aus der Karte; gezeichnet über der Momentaufnahme der Seite (Backdrop.scrim)
        d.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val bb = card.optDouble("backdrop_blur", 0.0)
        own += Backdrop.scrim(ctx, Theme.colorOrNull("bubble-backdrop-background-color"),
            "var(--bubble-backdrop-filter, ${if (bb > 0) "blur(${bb}px)" else "none"})")
        d.setCanceledOnTouchOutside(true)
        d.setOnShowListener { if (closeOnClick) p.afterAction = { d.dismiss() } }
        d.setOnDismissListener {
            own.forEach { it() }
            p.afterAction = null
            if (current === d) current = null
        }
        current = d
        d.show()
        return true
    }

    /** picture-Karte: image (URL oder media-source) oder image_entity. */
    fun picture(card: JSONObject, p: Panel, fixedRows: Boolean): View {
        val ctx = p.act
        val iv = ImageView(ctx).apply {
            scaleType = if (fixedRows) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = !fixedRows
            background = roundBg(C.TILE, ctx.dpf(12f)); clipToOutline = true
            minimumHeight = ctx.dpi(56)
        }
        val size = ctx.resources.displayMetrics.widthPixels
        val imgEntity = card.optString("image_entity").ifEmpty { null }
        val img = card.opt("image")
        when {
            imgEntity != null -> p.bind(imgEntity) {
                Images.load(p.state(imgEntity)?.attrs?.optString("entity_picture"), iv, size)
            }
            img is String && img.startsWith("media-source://") -> resolve(img, iv, size, p)
            img is String -> Images.load(img, iv, size)
            img is JSONObject -> img.optString("media_content_id").takeIf { it.isNotEmpty() }?.let { resolve(it, iv, size, p) }
        }
        attachActions(iv, p, card, card.optString("entity").ifEmpty { null } ?: imgEntity,
            if (imgEntity != null) "more-info" else "none", defHold = "none")
        return iv
    }

    private fun resolve(mediaId: String, iv: ImageView, size: Int, p: Panel) {
        p.subscription { c ->
            c.request(JSONObject().put("type", "media_source/resolve_media").put("media_content_id", mediaId)) { ok, msg ->
                if (ok) Images.load(msg.optJSONObject("result")?.optString("url"), iv, size)
            }
        }
    }
}
