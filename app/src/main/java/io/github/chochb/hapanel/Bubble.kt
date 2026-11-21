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
        "button", "" -> BubbleButton.create(card, p)
        "separator" -> separator(card, p)
        "media-player" -> media(card, p)
        "horizontal-buttons-stack" -> buttonsStack(card, p)
        "calendar" -> BubbleCalendar.create(card, p)
        "cover" -> BubbleTypes.cover(card, p)
        "climate" -> BubbleTypes.climate(card, p)
        "select" -> BubbleTypes.select(card, p) { selectListStyle() }
        "sub-buttons" -> BubbleTypes.subButtonsCard(card, p) { c, pp -> bottomSubButtons(c, pp) }
        "empty-column" -> BubbleTypes.emptyColumn(p)
        else -> null
    }

    // Farben wie bubble-card (Variablenketten aus bubble-card.js)
    private val BG_BUTTON get() = Theme.color(arrayOf("bubble-button-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
    private val BG_ICON get() = Theme.color(arrayOf("bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
    private val BG_SUB get() = Theme.color(arrayOf("bubble-sub-button-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
    /**
     * Fläche des Pop-ups wie bubble-card (.bubble-pop-up backdrop-filter: --custom-popup-filter): Füllfarbe über dem
     * weichgezeichneten Hintergrund, blur(bg_blur, Standard 10); keiner, wenn backdrop_blur gesetzt ist (außer hide_backdrop).
     */
    private fun popupSurface(card: JSONObject, radii: FloatArray): android.graphics.drawable.Drawable {
        val bd = card.optString("backdrop_blur").let { it.isNotEmpty() && it != "0" }
        val blur = if (!card.optBoolean("hide_backdrop") && bd) 0f else card.optString("bg_blur").toFloatOrNull() ?: 10f
        val f = if (blur > 0f) Backdrop.filterOf("blur(${blur}px)") else null
        return Backdrop.dialogSurface(popupBg(card), radii, f, useDialogFilter = false)
    }

    /** Pop-up-Hintergrund: Bubble-styles (.bubble-pop-up, .bubble-pop-up-background; nur einfache Farben) vor Theme. */
    private fun popupBg(card: JSONObject): Int = listOf("bubble-pop-up", "bubble-pop-up-background").firstNotNullOfOrNull { c ->
        BubbleStyles.props(card, c).let { it["background-color"] ?: it["background"] }?.takeIf { !it.contains("\${") }?.let { Theme.parse(it) } }
        // bubble-card: --bubble-pop-up-main-background-color (Theme) vor der berechneten --bubble-pop-up-background-color
        ?: Theme.colorOrNull("bubble-pop-up-main-background-color")
        ?: popupColor(card)
        ?: BG_POPUP

    /** Kartenfläche des Themes wie Bubbles Grundfarbe: --ha-card-background, sonst --card-background-color. */
    private fun cardBase(): Int? = Theme.colorOrNull("ha-card-background") ?: Theme.colorOrNull("card-background-color")

    /** bubble-card convertToRGBA: Kanäle × Helligkeit (höchstens 255), Deckkraft ersetzt. */
    private fun rgba(c: Int, alpha: Float, light: Float): Int = Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(),
        (Color.red(c) * light).toInt().coerceAtMost(255), (Color.green(c) * light).toInt().coerceAtMost(255), (Color.blue(c) * light).toInt().coerceAtMost(255))

    /** --bubble-pop-up-background-color wie bubble-card: bg_color (sonst Kartenfläche) mit bg_opacity (88) und Helligkeit 1,02. */
    private fun popupColor(card: JSONObject): Int? {
        val base = card.optString("bg_color").ifEmpty { null }?.let { Theme.parse(it) } ?: cardBase() ?: return null
        val op = (card.optString("bg_opacity").toFloatOrNull() ?: 88f) / 100f
        return rgba(base, op, 1.02f)
    }

    /**
     * Abdunklung: --bubble-backdrop-background-color, sonst Bubbles Standard --bubble-default-backdrop-background-color =
     * convertToRGBA(Kartenfläche, 0,8, 0,6). Bubble liest die Kartenfläche am Dokument, also aus dem HA-Grundtheme, nicht aus
     * dem Theme der Ansicht (HA-Vergleich 21.11.2026: hell #fff → rgba(153,153,153,0,8), dunkel #1c1c1c).
     */
    private fun backdropColor(): Int? = Theme.colorOrNull("bubble-backdrop-background-color")
        ?: rgba(Theme.baseColor("ha-card-background") ?: Theme.baseColor("card-background-color")
            ?: if (Theme.dark) Color.rgb(0x1c, 0x1c, 0x1c) else Color.WHITE, 0.8f, 0.6f)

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


    /** Domänen-Standard für button_type state (bubble-card: DEFAULT_STATE_CONTENT). */
    private val DEFAULT_CONTENT = mapOf("climate" to listOf("state", "current_temperature"), "cover" to listOf("state", "current_position"),
        "fan" to listOf("percentage"), "humidifier" to listOf("state", "current_humidity"), "light" to listOf("brightness"),
        "timer" to listOf("remaining_time"), "update" to listOf("install_status"), "valve" to listOf("state", "current_position"))
    private val TIME_ALIAS = mapOf("last-changed" to "last_changed", "last-updated" to "last_updated", "last-triggered" to "last_triggered")

    /**
     * Inhalt der Zustandszeile wie bubble-card (resolveStateContent): state_content (String/Liste, Bindestrich-Aliase),
     * sonst aus show_state/show_attribute+attribute/show_last_changed/show_last_updated (bei button_type state:
     * Zustand und Attribut standardmäßig an), sonst bei button_type state der Domänen-Standard. null = keine Zeile.
     */
    internal fun content(c: JSONObject, kind: String, id: String?): List<String>? {
        c.opt("state_content")?.takeIf { it != JSONObject.NULL }?.let { sc ->
            val l = if (sc is JSONArray) (0 until sc.length()).map { sc.optString(it) } else listOf(sc.toString())
            return l.map { it.trim() }.filter { it.isNotEmpty() }.map { TIME_ALIAS[it] ?: it }
        }
        val flags = listOf("show_state", "show_attribute", "attribute", "show_last_changed", "show_last_updated")
        val isState = kind == "card" && c.optString("button_type") == "state"
        if (flags.any { c.has(it) }) {
            val showState = if (c.has("show_state")) c.optBoolean("show_state") else isState
            val showAttr = if (c.has("show_attribute")) c.optBoolean("show_attribute") else isState
            val lc = c.optBoolean("show_last_changed"); val lu = c.optBoolean("show_last_updated")
            if (!(showState || showAttr || lc || lu)) return null
            val attr = c.optString("attribute").trim()
            val out = ArrayList<String>()
            if (showState) out += "state"
            if (kind == "card") { if (showAttr && attr.isNotEmpty()) out += attr; if (lc) out += "last_changed"; if (lu) out += "last_updated" }
            else { if (lc) out += "last_changed"; if (lu) out += "last_updated"; if (showAttr && attr.isNotEmpty()) out += attr }
            return out
        }
        if (!isState) return null
        return DEFAULT_CONTENT[id?.let { Ha.domain(it) } ?: ""] ?: listOf("state")
    }

    /** Text der Zustandszeile: Teile mit „ • “, erster Buchstabe groß (bubble-card). */
    internal fun contentText(id: String, st: EntityState?, content: List<String>): String =
        Ha.stateContent(id, st, JSONArray(content), " • ").replaceFirstChar { it.uppercase(I18n.locale) }

    private fun separator(card: JSONObject, p: Panel): View {
        val ctx = p.act
        return TextView(ctx).apply {
            text = card.optString("name"); textSize = 15f; setTextColor(C.TEXT)
            setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(2))
        }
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
        val showState = card.has("state_content") || card.optBoolean("show_state", true)
        val mediaContent = if (card.has("state_content")) content(card, "card", id) else null
        p.bind(id) {
            val st = id?.let { p.state(it) }
            val a = st?.attrs ?: JSONObject()
            val s = st?.state ?: "unavailable"
            val title = a.optString("media_title").ifEmpty { null }
            val artist = a.optString("media_artist").ifEmpty { null }
            val playing = s in setOf("playing", "paused") && title != null
            name.text = if (playing) title else card.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) } ?: ""
            sub.text = if (playing) (artist ?: Ha.stateText(id!!, st)) else if (mediaContent != null && id != null) contentText(id, st, mediaContent) else if (showState && id != null) Ha.stateText(id, st) else ""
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
            val sv = subButtonView(b, p, card.optString("entity").ifEmpty { null }, card)
            into.addView(sv, (sv.layoutParams as LinearLayout.LayoutParams).apply { if (into.childCount > 0) marginStart = ctx.dpi(8) })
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


    /**
     * Ein Unterknopf wie .bubble-sub-button (bubble-card 3.2.0): Höhe --bubble-sub-button-height (36), mind. 36 breit,
     * Innenabstand 0 8, Schrift 12, Radius --bubble-sub-button-border-radius …; Fläche show_background (Standard an):
     * an + state_background → Lichtfarbe (light_background) bzw. --bubble-sub-button-light-background-color/Akzent,
     * sonst --bubble-sub-button-background-color …; Inhalt Symbol (show_icon) und Text: Name (show_name, Standard aus)
     * · Zustandsteile (Bubble.content, kind sub_button), erster Buchstabe groß; fill_width.
     */
    internal fun subButtonView(b: JSONObject, p: Panel, parentId: String? = null, card: JSONObject? = null, index: Int = 0): View {
        val ctx = p.act
        val id = b.optString("entity").ifEmpty { null } ?: parentId
        val iconCfg = b.optString("icon").ifEmpty { null }
        val h = b.optDouble("custom_height", Double.NaN).takeIf { !it.isNaN() }?.toFloat() ?: (Theme.len("var(--bubble-sub-button-height, 36px)") ?: 36f)
        // Stil-Standard: styles der Karte an .bubble-sub-button-N (1-basiert, nur Hauptknöpfe) vor .bubble-sub-button
        val styled = card != null && BubbleStyles.has(card)
        val sCls = listOf("bubble-sub-button-$index", "bubble-sub-button")
        val radius = ((if (styled) sCls.firstNotNullOfOrNull { BubbleStyles.props(card!!, it)["border-radius"]?.let { r -> BubbleStyles.firstLen(r) } } else null)
            ?: Theme.len("var(--bubble-sub-button-border-radius, var(--bubble-border-radius, 18px))", h) ?: 18f).coerceAtMost(h / 2)
        val v = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            minimumWidth = ctx.dpi(36); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
        }
        val ic = IconView(ctx, 20, false)
        val tv = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); maxLines = 1 }
        val showIcon = b.optBoolean("show_icon", true)
        if (showIcon) v.addView(ic)
        v.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (showIcon) marginStart = ctx.dpi(4) })
        val showName = b.optBoolean("show_name", false)
        val content = content(b, "sub_button", id)
        val showBg = b.optBoolean("show_background", true)
        val stateBg = b.optBoolean("state_background", true)
        val lightBg = b.optBoolean("light_background", true)
        p.bind(id) {
            val st = id?.let { p.state(it) }
            val on = id != null && Ha.isActive(st) && Ha.domain(id) != "button"
            val light = on && Ha.domain(id!!) == "light" && st?.attrs?.optJSONArray("rgb_color") != null
            val bg = when {
                !showBg -> Color.TRANSPARENT
                on && stateBg && light && lightBg -> Ha.activeColor("light", st)
                on && stateBg -> Theme.parse("var(--bubble-sub-button-light-background-color, var(--bubble-accent-color, var(--bubble-default-color, var(--accent-color))))") ?: C.PRIMARY
                else -> BG_SUB
            }
            val sBg = if (styled) BubbleStyles.colorOf(card!!, sCls, listOf("background-color", "background"), st, p) else null
            val sFg = if (styled) BubbleStyles.colorOf(card!!, sCls, listOf("color"), st, p) else null
            val bgF = sBg ?: bg
            v.background = pressBg(ctx, bgF, over(if (bgF == Color.TRANSPARENT) C.BTN else bgF, C.TEXT, 0.12f), radius)
            val fg = sFg ?: if (showBg && on && stateBg) (Theme.parse("var(--bubble-sub-button-light-text-color)") ?: C.TEXT) else C.TEXT
            ic.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:circle", if (sFg == null && on && !(showBg && stateBg)) Ha.activeColor(Ha.domain(id!!), st) else fg, false)
            if (styled) {
                BubbleStyles.value(card!!, sCls, "opacity", st, p)?.let { BubbleStyles.alpha(it) }?.let { v.alpha = it }
                BubbleStyles.value(card, sCls, "font-size", st, p)?.let { tv.textSize = Theme.fs(it, 12f) }
                BubbleStyles.value(card, sCls, "font-weight", st, p)?.let { tv.typeface = Theme.typeface(Theme.fw(it, 400)) }
            }
            val parts = ArrayList<String>()
            if (showName) (b.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) })?.let { parts += it }
            if (content != null && id != null && content.isNotEmpty()) Ha.stateContent(id, st, JSONArray(content), " · ").takeIf { it.isNotEmpty() }?.let { parts += it }
            tv.text = parts.joinToString(" · ").replaceFirstChar { it.uppercase(I18n.locale) }
            tv.setTextColor(fg)
            tv.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
        }
        val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
        attachActions(v, p, b, id, defTap, defHold = if (id != null) "more-info" else "none")
        p.visibility(v, b.optJSONArray("visibility"), id)
        v.tag = if (b.optBoolean("fill_width")) "fill" else null
        v.layoutParams = LinearLayout.LayoutParams(if (b.optBoolean("fill_width")) 0 else WRAP, ctx.dpf(h).toInt(), if (b.optBoolean("fill_width")) 1f else 0f)
        return v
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
        var n = 0
        for (i in 0 until list.length()) {
            val b = list.optJSONObject(i) ?: continue
            val grp = b.optJSONArray("group")
            val items = if (grp != null) (0 until grp.length()).mapNotNull { grp.optJSONObject(it) } else listOf(b)
            for (it in items) {
                val sv = subButtonView(it, p, card.optString("entity").ifEmpty { null }, card, ++n)
                row.addView(sv, (sv.layoutParams as LinearLayout.LayoutParams).apply { if (row.childCount > 0) marginStart = ctx.dpi(8) })
            }
        }
        return row
    }

    /** Inhalt eines Pop-ups (Kopf, Karten); auch fuer das Echtbild im Builder. */
    fun popupView(card: JSONObject, p: Panel, own: MutableList<() -> Unit>, onClose: () -> Unit): LinearLayout {
        val ctx = p.act
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = popupSurface(card, FloatArray(8) { ctx.dpf(Theme.px("bubble-pop-up-border-radius") ?: 20f) })
            setPadding(ctx.dpi(14), ctx.dpi(14), ctx.dpi(14), ctx.dpi(18))
        }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            // .bubble-header-container: padding 18 18 22 (Spalte hat 14 → 4 seitlich/oben)
            setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), 0) }
        // Kopf wie bubble-card 3.2 (Stil „bubble“): eine Bubble-Taste (.bubble-button-container) mit den Angaben des
        // Pop-ups (entity, name, icon, button_type, show_state …), rechts daneben runde Aktionsknöpfe 50 × 50
        // (.bubble-header-action-button, Abstand 14, Hintergrund --bubble-pop-up-main-background-color)
        val hc = JSONObject()
        for (k in listOf("entity", "name", "icon", "button_type", "show_state", "show_name", "show_icon", "show_attribute", "attribute",
                "show_last_changed", "show_last_updated", "scrolling_effect", "force_icon", "use_accent_color", "sub_button",
                "tap_action", "double_tap_action", "hold_action", "button_action", "styles", "card_layout"))
            if (card.has(k)) hc.put(k, card.get(k))
        if (!hc.has("name") && !hc.has("entity")) hc.put("name", "")
        if (!hc.has("card_layout")) hc.put("card_layout", "normal")
        hc.put("card_type", "button")
        // Stil-Standard: .bubble-header (Fläche, Radius, opacity; color/Schrift für Name und Symbol) auf die Kopf-Taste übertragen
        val hp = BubbleStyles.props(card, "bubble-header").filterValues { !it.contains("\${") }
        if (hp.isNotEmpty()) {
            val surf = listOf("background", "background-color", "border-radius", "opacity").mapNotNull { k -> hp[k]?.let { "$k: $it;" } }.joinToString(" ")
            val text = listOf("color", "font-size", "font-weight").mapNotNull { k -> hp[k]?.let { "$k: $it;" } }.joinToString(" ")
            val extra = buildString {
                if (surf.isNotEmpty()) append("\n.bubble-button-card-container { $surf }")
                if (text.isNotEmpty()) append("\n.bubble-name { $text }")
                hp["color"]?.let { append("\n.bubble-icon { color: $it; }") }
            }
            hc.put("styles", card.optString("styles") + extra)
        }
        val title = BubbleButton.create(hc, p, "button")
        head.addView(title, LinearLayout.LayoutParams(0, ctx.dpi(50), 1f).apply { marginEnd = ctx.dpi(14) })
        if (card.optBoolean("show_close_button", true)) {
            val actBg = Theme.color(arrayOf("bubble-pop-up-main-background-color", "bubble-secondary-background-color", "background-color", "secondary-background-color"), C.BTN)
            val close = iconButton(ctx, "mdi:close") { onClose() }.apply { background = roundBg(actBg, ctx.dpf(25f)) }
            head.addView(close, LinearLayout.LayoutParams(ctx.dpi(50), ctx.dpi(50)))
        }
        // show_header: false blendet die Kopfzeile samt Schließen aus (Schließen per Zurück bzw. außerhalb tippen)
        if (card.optBoolean("show_header", true)) col.addView(head)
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
        // Breite: Desktop (ab 768 dp wie Bubbles @media min-width: 768px) width_desktop, sonst wie bisher;
        // Muster „Pop-up von oben“ (styles: .bubble-pop-up { top: 0 }) volle Breite oben, Ecken aus border-radius, Einblenden von oben
        val screenW = ctx.resources.displayMetrics.widthPixels
        val cfgW = ctx.resources.configuration.screenWidthDp
        val cfgH = ctx.resources.configuration.screenHeightDp
        val desktop = cfgW >= 768
        val top = BubbleStyles.popupTop(card)
        // popup_mode (bubble-card 3.2): default = volle Höhe; fit-content = Blatt unten in Inhaltshöhe;
        // adaptive-dialog = mobil wie fit-content, ab 871 × 501 (CSS) mittiger Dialog; centered = immer mittiger Dialog.
        // with_bottom_offset (fit-content, adaptive-dialog als Blatt): Innenabstand unten 84 statt 18 (Platz für Fußzeilen-Karten).
        val mode = card.optString("popup_mode").takeIf { it in setOf("fit-content", "centered", "adaptive-dialog") } ?: "default"
        val dialog = !top && (mode == "centered" || (mode == "adaptive-dialog" && cfgW >= 871 && cfgH >= 501))
        val sheet = !top && !dialog && !desktop && (mode == "fit-content" || mode == "adaptive-dialog")
        val radius = ctx.dpf(Theme.len("var(--bubble-pop-up-border-radius, var(--bubble-border-radius, 42px))") ?: 42f)
        val w = when {
            // Dialog: width calc(100vw - 32px), höchstens --desktop-width (width_desktop, sonst 540px)
            dialog -> minOf(screenW - ctx.dpi(32), ctx.dpf(Theme.len(card.optString("width_desktop").ifEmpty { "540px" }, cfgW.toFloat()) ?: 540f).toInt())
            desktop && card.optString("width_desktop").isNotEmpty() ->
                Theme.len(card.optString("width_desktop"), cfgW.toFloat())?.let { ctx.dpf(it).toInt().coerceAtMost(screenW) }
            top || sheet -> screenW
            else -> null
        } ?: if (desktop) (screenW * 0.94).toInt() else screenW
        // Mobil wie bubble-card (unter 768 dp): volle Breite, von 56 dp (+ margin_top_mobile) unter dem oberen Rand bis unten,
        // oben gerundet (--bubble-pop-up-border-radius, Standard 42), Inhalt scrollt
        val full = !desktop && !top && !sheet && !dialog
        if (full) {
            val screenH = (ctx as? android.app.Activity)?.window?.decorView?.height?.takeIf { it > 0 } ?: ctx.resources.displayMetrics.heightPixels
            val off = 56f + (Theme.len(card.optString("margin_top_mobile").ifEmpty { "0px" }) ?: 0f)
            d.window?.setLayout(w, (screenH - ctx.dpf(off)).toInt().coerceAtLeast(ctx.dpi(200)))
            col.background = popupSurface(card, floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f))
            (col.getChildAt(col.childCount - 1).layoutParams as? LinearLayout.LayoutParams)?.let { it.height = 0; it.weight = 1f }
        } else {
            d.window?.setLayout(w, WRAP)
            // Blatt unten: oben gerundet, unten eckig; Dialog: rundum gerundet
            if (sheet) col.background = popupSurface(card, floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f))
            if (dialog) col.background = popupSurface(card, FloatArray(8) { radius })
        }
        // with_bottom_offset nur als Blatt unten (mobil), im Dialog gilt der normale Abstand (18); nach dem Setzen der Fläche
        if (sheet && card.optBoolean("with_bottom_offset"))
            col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, ctx.dpi(84))
        if (dialog) { d.window?.setGravity(Gravity.CENTER) } else
        d.window?.setGravity(if (top) Gravity.TOP else Gravity.BOTTOM)
        if (top) {
            BubbleStyles.radii(ctx, BubbleStyles.props(card, "bubble-pop-up")["border-radius"]
                ?: BubbleStyles.props(card, "bubble-pop-up-background")["border-radius"])?.let { col.background = popupSurface(card, it) }
            d.window?.setWindowAnimations(0)
            col.alpha = 0f
            col.post { col.translationY = -col.height.toFloat(); col.alpha = 1f; col.animate().translationY(0f).setDuration(280).start() }
        }
        // Abdunklung wie .bubble-backdrop: Farbe --bubble-backdrop-background-color, Filter --bubble-backdrop-filter
        // bzw. blur(backdrop_blur) aus der Karte; gezeichnet über der Momentaufnahme der Seite (Backdrop.scrim)
        d.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val bb = card.optDouble("backdrop_blur", 0.0)
        // hide_backdrop: keine Abdunklung (bubble-card blendet .bubble-backdrop aus)
        if (!card.optBoolean("hide_backdrop")) own += Backdrop.scrim(ctx, backdropColor(),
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

    /**
     * Bild in voller Breite, oben ausgerichtet, Höhe nach Seitenverhältnis (wie img width 100 %, height auto in
     * hui-picture-card); bei fester Kartenhöhe (grid rows) bleibt unten die Kartenfläche frei bzw. wird abgeschnitten.
     */
    private class TopWidthImageView(ctx: android.content.Context) : ImageView(ctx) {
        init { scaleType = ScaleType.MATRIX }
        private fun fit() {
            val d = drawable ?: return
            if (width <= 0 || d.intrinsicWidth <= 0) return
            val s = width.toFloat() / d.intrinsicWidth
            imageMatrix = android.graphics.Matrix().apply { setScale(s, s) }
        }
        override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) { super.setImageDrawable(drawable); fit() }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); fit() }
    }

    /** picture-Karte: image (URL oder media-source) oder image_entity; Fläche und Radius wie ha-card im Theme. */
    fun picture(card: JSONObject, p: Panel, fixedRows: Boolean): View {
        val ctx = p.act
        val radius = ctx.dpf(ThemeCss.prop("ha-card", "border-radius")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.let { Theme.len(it) } ?: Theme.cardRadius())
        val frame = FrameLayout(ctx).apply {
            background = cardShape(ctx)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, radius) }
            }
            minimumHeight = ctx.dpi(56)
        }
        val iv: ImageView = if (fixedRows) TopWidthImageView(ctx) else ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true }
        frame.addView(iv, FrameLayout.LayoutParams(MATCH, if (fixedRows) MATCH else WRAP))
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
        attachActions(frame, p, card, card.optString("entity").ifEmpty { null } ?: imgEntity,
            if (imgEntity != null) "more-info" else "none", defHold = "none")
        return frame
    }

    private fun resolve(mediaId: String, iv: ImageView, size: Int, p: Panel) {
        p.subscription { c ->
            c.request(JSONObject().put("type", "media_source/resolve_media").put("media_content_id", mediaId)) { ok, msg ->
                if (ok) Images.load(msg.optJSONObject("result")?.optString("url"), iv, size)
            }
        }
    }
}
