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
import kotlin.math.roundToInt

/** custom:bubble-card (button + pop-up) und Bild-Karten. */
object Bubble {
    /** Pop-ups der aktuellen Ansicht (hash -> Konfiguration). */
    val popups = HashMap<String, JSONObject>()

    fun card(card: JSONObject, p: Panel): View? = when (card.optString("card_type")) {
        "pop-up" -> { popups[card.optString("hash")] = card; popupTrigger(card, p); null }
        "button", "" -> BubbleButton.create(card, p)
        "separator" -> separator(card, p)
        "media-player" -> BubbleMedia.create(card, p)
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
        val blur = if (!card.optBoolean("hide_backdrop") && bd) 0f else card.optString("bg_blur").toFloatOrNull() ?: if (haStyle(card)) 0f else 10f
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
    /** popup_style: bubble (Standard), classic (Kopf wie HA-Detaildialog), home-assistant (ganzer Dialog). */
    internal fun popupStyle(card: JSONObject) = card.optString("popup_style").takeIf { it == "classic" || it == "home-assistant" } ?: "bubble"
    internal fun haStyle(card: JSONObject) = popupStyle(card) == "home-assistant"

    private fun popupColor(card: JSONObject): Int? {
        val base = card.optString("bg_color").ifEmpty { null }?.let { Theme.parse(it) } ?: cardBase() ?: return null
        // popup_style home-assistant: deckend, ohne Aufhellung (HOME_ASSISTANT_STYLE_DEFAULTS)
        val ha = haStyle(card)
        val op = (card.optString("bg_opacity").toFloatOrNull() ?: if (ha) 100f else 88f) / 100f
        return rgba(base, op, card.optString("bg_lightness").toFloatOrNull() ?: if (ha) 1f else 1.02f)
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
     * Fest am unteren Rand wie das Original (position: fixed, bottom 16, Seiten 8, Breite höchstens width_desktop
     * (500px) − 8, Verlauf dahinter außer hide_gradient, rise_animation, Spalte bekommt unten 80 Platz). Angedockt wird
     * wie m3-nav-card an den Seitenrahmen (Elter der ScrollView); ohne ScrollView (Fußzeile/Panel) bleibt sie im Fluss.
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
        val scroll = android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        return dockBottom(card, p, scroll)
    }

    /** Leiste (Höhe 51) unten über der Seite andocken; Platzhalter im Fluss bleibt leer, solange angedockt. */
    private fun dockBottom(card: JSONObject, p: Panel, bar: View): View {
        val ctx = p.act
        val f = FrameLayout(ctx)
        f.addView(bar, FrameLayout.LayoutParams(-1, ctx.dpi(51)))
        val maxW = card.optString("width_desktop").let { Regex("^(\\d+(?:\\.\\d+)?)px$").find(it.trim())?.groupValues?.get(1)?.toFloatOrNull() } ?: 500f
        val overlay = FrameLayout(ctx)
        if (!card.optBoolean("hide_gradient", false)) {
            val c = Theme.parse("var(--bubble-horizontal-buttons-stack-background-color, var(--bubble-secondary-background-color, var(--background-color, var(--primary-background-color))))") ?: C.BG
            overlay.addView(View(ctx).apply {
                background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(c, c, HaUi.alpha(c, 0f)))
            }, FrameLayout.LayoutParams(-1, ctx.dpi(100), Gravity.BOTTOM))
        }
        val slot = FrameLayout(ctx)
        overlay.addView(slot, FrameLayout.LayoutParams(-1, ctx.dpi(51), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ctx.dpi(16) })
        var dock: Triple<FrameLayout, View, Int>? = null       // Seitenrahmen, Spalte, ursprünglicher Abstand unten
        fun fitSlot() { val w = overlay.width; if (w <= 0) return
            val want = Math.min(w - ctx.dpi(16), ctx.dpi((maxW - 8f).toInt()))
            val lp = slot.layoutParams as FrameLayout.LayoutParams
            if (lp.width != want) { lp.width = want; slot.layoutParams = lp } }
        overlay.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) overlay.post { fitSlot() } }
        fun undock() { val d = dock ?: return; dock = null
            (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
            (bar.parent as? android.view.ViewGroup)?.removeView(bar); f.addView(bar, FrameLayout.LayoutParams(-1, ctx.dpi(51)))
            d.second.setPadding(d.second.paddingLeft, d.second.paddingTop, d.second.paddingRight, d.third) }
        fun tryDock() {
            if (dock != null) return
            var v: android.view.ViewParent? = f.parent
            while (v != null && v !is android.widget.ScrollView) v = v.parent
            val sv = v as? android.widget.ScrollView ?: return
            val holder = sv.parent as? FrameLayout ?: return
            val col = sv.getChildAt(0) ?: return
            dock = Triple(holder, col, col.paddingBottom)
            (bar.parent as? android.view.ViewGroup)?.removeView(bar); slot.addView(bar, FrameLayout.LayoutParams(-1, -1))
            (overlay.parent as? android.view.ViewGroup)?.removeView(overlay)
            holder.addView(overlay, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            // bubble-card: padding 0 0 80px an der Spalte, damit die letzten Karten nicht verdeckt sind
            col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, col.paddingBottom + ctx.dpi(80))
            if (card.optBoolean("rise_animation", true)) {
                slot.translationY = ctx.dpf(100f)
                slot.animate().translationY(0f).setDuration(600).setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
            }
        }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.post { if (f.isAttachedToWindow) tryDock() } }
            // wie m3-nav-card: nicht mitten im Abhängen umhängen (XL-Absturzschleife 2.42b2), danach lösen
            override fun onViewDetachedFromWindow(v: View) { f.post { if (!f.isAttachedToWindow) undock() } }
        })
        return f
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
            // ab 3.2.1b1 (Int#41): leere Liste (Editor nach Abwählen aller Einträge) = keine Zustandszeile, nicht Standard
            return l.map { it.trim() }.filter { it.isNotEmpty() }.map { TIME_ALIAS[it] ?: it }.ifEmpty { null }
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

    /**
     * bubble-card separator (HA-Messung 22.11.2026): Höhe large 43,2 (normal 40, rows n: n × 56 + (n − 1) × 8), Inhalt mittig;
     * Symbol 24 (Rand 8 | 22), Name 16 px (Rand rechts 30; ohne Symbol Einzug 16), Linie 6 hoch, Radius 6, Deckkraft 0,6
     * (--bubble-line-background-color → --ha-card-background-color → --secondary-background-color), Rand rechts 14;
     * Unterknöpfe rechts (Rand links 8, rechts 8).
     */
    private fun separator(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val rows = card.optDouble("rows", Double.NaN)
        val hDp = when {
            !rows.isNaN() && rows > 0 -> rows * 56 + (rows - 1) * 8
            BubbleButton.layoutOf(card) == "normal" -> 40.0
            else -> 43.2
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val iconName = card.optString("icon").ifEmpty { null }
        if (iconName != null) row.addView(IconView(ctx, 24, false).apply { set(iconName, C.TEXT, false) },
            LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(22) })
        val name = card.optString("name")
        if (name.isNotEmpty()) row.addView(TextView(ctx).apply { text = name; textSize = 16f; setTextColor(C.TEXT); typeface = Theme.typeface(700); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { if (iconName == null) marginStart = ctx.dpi(16); marginEnd = ctx.dpi(30) })
        val lineCol = Theme.color(arrayOf("bubble-line-background-color", "ha-card-background-color", "secondary-background-color"), C.BTN)
        row.addView(View(ctx).apply { background = GradientDrawable().apply { setColor(lineCol); cornerRadius = ctx.dpf(6f) }; alpha = 0.6f },
            LinearLayout.LayoutParams(0, ctx.dpi(6), 1f).apply { if (iconName == null && name.isEmpty()) marginStart = ctx.dpi(16); marginEnd = ctx.dpi(14) })
        subButtons(card, p)?.let { row.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) }) }
        return FrameLayout(ctx).apply { addView(row, FrameLayout.LayoutParams(MATCH, ctx.dpi(hDp.toFloat().roundToInt()))) }
    }

    // ------------------------------------------------------------------ media-player

    internal const val F_PAUSE = 1; internal const val F_VOLUME_SET = 4; internal const val F_PREV = 16; internal const val F_NEXT = 32
    internal const val F_ON = 128; internal const val F_OFF = 256; internal const val F_PLAY = 16384


    /** sub_button.bottom: Knöpfe und Gruppen (justify_content), Typ select als Auswahl-Pille. */
    internal fun bottomSubButtons(card: JSONObject, p: Panel): View? {
        val list = (card.opt("sub_button") as? JSONObject)?.optJSONArray("bottom") ?: return null
        if (list.length() == 0) return null
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        fun one(b0: JSONObject, into: LinearLayout) {
            // untere Gruppe: fill_width Standard an (bubble-card sub-button/changes.js)
            val b = if (b0.has("fill_width")) b0 else JSONObject(b0.toString()).put("fill_width", true)
            val id = b.optString("entity").ifEmpty { null }
            val iconCfg = b.optString("icon").ifEmpty { null }
            if (isSelect(b, id) && id != null) {
                val pill = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = pressBg(ctx, BG_SUB, over(BG_SUB, C.TEXT, 0.12f), 18f); setPadding(ctx.dpi(10), 0, ctx.dpi(8), 0)
                }
                val ic = IconView(ctx, 20, false)
                val tv = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                pill.addView(ic, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)))
                pill.addView(tv, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(6) })
                // show_arrow: false blendet den Pfeil aus
                if (b.optBoolean("show_arrow", true)) pill.addView(IconView(ctx, 20, false).apply { set("mdi:chevron-down", C.TEXT, false) })
                // Text nur mit show_state (Zustand) bzw. show_name (Name), sonst nur Symbol und Pfeil (bubble-card)
                val showSt = b.optBoolean("show_state", false); val showNm = b.optBoolean("show_name", false)
                if (!showSt && !showNm) tv.text = ""
                p.bind(id) {
                    val st = p.state(id)
                    ic.set(iconCfg ?: Icons.forEntity(id, st), C.TEXT, false)
                    if (showSt || showNm) tv.text = listOfNotNull(if (showNm) b.optString("name").ifEmpty { null } ?: st?.let { Ha.friendly(it, id) } else null,
                        if (showSt) st?.let { Ha.stateText(id, it) } else null).joinToString(" · ")
                }
                pill.setOnClickListener { openSelect(b, id, p) }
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
    /** Auswahl-Unterknopf (bubble-card dropdown): Typ select ausdrücklich oder implizit (input_select/select, select_attribute). */
    internal fun isSelect(b: JSONObject, id: String?): Boolean {
        val explicit = b.optString("sub_button_type").ifEmpty { null }
        if (explicit != null) return explicit == "select"
        return id != null && (Ha.domain(id) in setOf("input_select", "select") || b.has("select_attribute"))
    }

    /** Optionen, gewählter Wert und Dienst je select_attribute (bubble-card dropdown/helpers.js). */
    private val SEL_CUR = mapOf("fan_modes" to "fan_mode", "swing_modes" to "swing_mode", "swing_horizontal_modes" to "swing_horizontal_mode",
        "preset_modes" to "preset_mode", "available_modes" to "mode", "effect_list" to "effect", "source_list" to "source",
        "sound_mode_list" to "sound_mode", "fan_speed_list" to "fan_speed", "activity_list" to "current_activity", "direction" to "direction")
    private val SEL_CALL = mapOf(
        "climate/hvac_modes" to ("climate.set_hvac_mode" to "hvac_mode"), "climate/fan_modes" to ("climate.set_fan_mode" to "fan_mode"),
        "climate/swing_modes" to ("climate.set_swing_mode" to "swing_mode"), "climate/swing_horizontal_modes" to ("climate.set_swing_horizontal_mode" to "swing_horizontal_mode"),
        "climate/preset_modes" to ("climate.set_preset_mode" to "preset_mode"), "humidifier/available_modes" to ("humidifier.set_mode" to "mode"),
        "water_heater/operation_list" to ("water_heater.set_operation_mode" to "operation_mode"), "fan/preset_modes" to ("fan.set_preset_mode" to "preset_mode"),
        "fan/direction" to ("fan.set_direction" to "direction"), "vacuum/fan_speed_list" to ("vacuum.set_fan_speed" to "fan_speed"),
        "remote/activity_list" to ("remote.turn_on" to "activity"), "light/effect_list" to ("light.turn_on" to "effect"),
        "media_player/source_list" to ("media_player.select_source" to "source"), "media_player/sound_mode_list" to ("media_player.select_sound_mode" to "sound_mode"))

    internal fun openSelect(b: JSONObject, id: String, p: Panel) {
        val st = p.state(id) ?: return
        val attr = b.optString("select_attribute").ifEmpty { null }
        val opts = (if (attr == "direction") JSONArray().put("forward").put("reverse") else st.attrs.optJSONArray(attr ?: "options"))
            ?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: return
        val cur = if (attr == null) st.state else st.attrs.optString(SEL_CUR[attr] ?: "", st.state)
        HaUi.choose(p.act, b.optString("name").ifEmpty { Ha.friendly(st, id) },
            opts.map { if (attr == null) Registry.translateState(id, it, "") ?: it else Registry.translateAttr(id, SEL_CUR[attr] ?: attr, it) ?: it },
            opts.map { null }, opts.indexOf(cur), selectListStyle()) { i ->
            val d = Ha.domain(id)
            if (attr == null) p.callEntity("$d.select_option", id, JSONObject().put("option", opts[i]))
            else SEL_CALL["$d/$attr"]?.let { (svc, key) -> p.callEntity(svc, id, JSONObject().put(key, opts[i])) }
        }
    }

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
        // sub_button_type slider mit always_visible: Schieber direkt in der Zeile (.bubble-sub-slider-wrapper.inline),
        // Höhe --bubble-sub-slider-height (36), mindestens 96 breit, Ecken wie Unterknöpfe
        if (b.optString("sub_button_type") == "slider" && b.optBoolean("always_visible") && id != null) {
            val box = android.widget.FrameLayout(ctx).apply {
                minimumWidth = ctx.dpi(96); clipToOutline = true
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(radius)
                    setColor(BG_SUB) }
            }
            val range = BubbleRange(ctx, b, id, p).apply { showValue = true; subSlider = true }
            box.addView(range, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
            p.bind(id) { range.refresh() }
            // show_button_info: Symbol und Name links im Schieber
            if (b.optBoolean("show_button_info")) {
                val info = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(8), 0, 0, 0)
                    isClickable = false; isFocusable = false }
                val ic2 = IconView(ctx, 20, false).apply { visibility = if (b.optBoolean("show_icon", true)) View.VISIBLE else View.GONE }; val tv2 = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); maxLines = 1 }
                info.addView(ic2); info.addView(tv2, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(4) })
                box.addView(info, android.widget.FrameLayout.LayoutParams(WRAP, MATCH, Gravity.START))
                p.bind(id) { val st = p.state(id)
                    ic2.set(b.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st), StateColor.tileColor(id, st, null), false)
                    tv2.text = b.optString("name").ifEmpty { null } ?: Ha.friendly(st, id)
                    tv2.visibility = if (b.optBoolean("show_name")) View.VISIBLE else View.GONE }
            }
            val w = b.optDouble("width", Double.NaN).takeIf { !it.isNaN() }
            box.layoutParams = LinearLayout.LayoutParams(w?.let { ctx.dpi(it.toFloat().toInt()) } ?: ctx.dpi(96), ctx.dpi(h.toInt()))
            return box
        }
        val v = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            minimumWidth = ctx.dpi(36); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
        }
        val ic = IconView(ctx, 20, false)
        val tv = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); maxLines = 1 }
        val showIcon = b.optBoolean("show_icon", true)
        // Bild der Entität (20, rund) statt Symbol, außer icon gesetzt oder force_icon (getSubButtonImage)
        val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(vv: View, o: android.graphics.Outline) { o.setOval(0, 0, vv.width, vv.height) } } }
        // content_layout: icon-top/-bottom (senkrecht), icon-right (Symbol rechts), sonst Symbol links
        val cl = b.optString("content_layout")
        if (cl == "icon-top" || cl == "icon-bottom") v.orientation = LinearLayout.VERTICAL
        val iconFirst = cl != "icon-bottom" && cl != "icon-right"
        fun addIcon() { if (showIcon) { v.addView(ic); v.addView(img, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20))) } }
        if (iconFirst) addIcon()
        v.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            if (showIcon && v.orientation == LinearLayout.HORIZONTAL) { if (iconFirst) marginStart = ctx.dpi(4) else marginEnd = ctx.dpi(4) } })
        if (!iconFirst) addIcon()
        val showName = b.optBoolean("show_name", false)
        val content = content(b, "sub_button", id)
        val showBg = b.optBoolean("show_background", true)
        val stateBg = b.optBoolean("state_background", true)
        val lightBg = b.optBoolean("light_background", true)
        p.bind(id) {
            val st = id?.let { p.state(it) }
            // Auswahl-Unterknöpfe ohne Zustandsfläche (bubble-card dropdown)
            val on = id != null && Ha.isActive(st) && Ha.domain(id) != "button" && !isSelect(b, id)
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
            val picUrl = if (iconCfg == null && !b.optBoolean("force_icon")) st?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() && it != "null" } else null
            if (picUrl != null && showIcon) { img.visibility = View.VISIBLE; ic.visibility = View.GONE; Images.load(picUrl, img, ctx.dpi(40)) }
            else { img.visibility = View.GONE; if (showIcon) ic.visibility = View.VISIBLE }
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
        val sel = isSelect(b, id)
        if (sel && b.optBoolean("show_arrow", true)) v.addView(IconView(ctx, 20, false).apply { set("mdi:chevron-down", C.TEXT, false) })
        val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
        // Auswahl: Tippen öffnet die Liste (bubble-card dropdown), sofern keine tap_action gesetzt ist
        attachActions(v, p, b, id, defTap, defHold = if (id != null) "more-info" else "none",
            onTap = if (sel && id != null) ({ openSelect(b, id, p) }) else null)
        p.visibility(v, b.optJSONArray("visibility"), id)
        // hide_when_parent_unavailable: ausblenden, solange die Entität der Karte nicht verfügbar ist
        if (b.optBoolean("hide_when_parent_unavailable") && parentId != null) p.bind(parentId) {
            if (p.state(parentId)?.state == "unavailable") v.visibility = View.GONE
            else if (b.optJSONArray("visibility") == null) v.visibility = View.VISIBLE
        }
        v.tag = if (b.optBoolean("fill_width")) "fill" else null
        // width: feste Breite in % der Zeile (bubble-card: width-Option) – hier als Gewicht; fill_width füllt
        val wPct = b.optString("width").removeSuffix("%").toFloatOrNull()
        v.layoutParams = when {
            b.optBoolean("fill_width") -> LinearLayout.LayoutParams(0, ctx.dpf(h).toInt(), 1f)
            wPct != null && wPct > 0 -> LinearLayout.LayoutParams(0, ctx.dpf(h).toInt(), wPct / 100f).also { v.tag = "fill" }
            else -> LinearLayout.LayoutParams(WRAP, ctx.dpf(h).toInt(), 0f)
        }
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
        val col = SlideCol(ctx).apply {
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
        hc.put("card_type", "button").put("_popup_header", true)
        // classic/home-assistant: Kopf wie ha-more-info-dialog – Taste ohne Fläche, Name 20/500, Symbol ohne Kreis 36,
        // als Schalter (effectiveButtonType), Aktionsknöpfe 36 mit Unterknopf-Fläche, Zeile mind. 56, padding 0 18 12
        val classic = popupStyle(card) != "bubble"
        val haSt = haStyle(card)
        // home-assistant: kein Symbol im Kopf (--bubble-pop-up-home-assistant-icon-display, Standard none)
        if (haSt && Theme.colorOrNull("bubble-pop-up-home-assistant-icon-display") == null) hc.put("show_icon", false)
        if (classic) {
            hc.put("button_type", "switch")
            hc.put("styles", card.optString("styles") + "\n.bubble-button-card-container { background-color: transparent; }\n.bubble-background { display: none; }" +
                "\n.bubble-name { font-size: 20px; font-weight: 500; }\n.bubble-icon-container { background-color: transparent; }")
        }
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
        // .bubble-header-actions: Zurück (show_previous_button) und Schließen (show_close_button), Abstand 14;
        // buttons_position: left stellt sie vor die Kopf-Taste (close-button-left)
        // classic (HP-011): .bubble-header-action-button wie bubble-card 3.2 – Unterknopf-Fläche, Radius --bubble-sub-button-border-radius
        val actBg = if (classic) Theme.color(arrayOf("bubble-sub-button-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
            else Theme.color(arrayOf("bubble-pop-up-main-background-color", "bubble-secondary-background-color", "background-color", "secondary-background-color"), C.BTN)
        // home-assistant: ha-icon-button 48, ohne Fläche, Abstand 0
        val actRad = if (classic) (Theme.len("var(--bubble-sub-button-border-radius, var(--bubble-border-radius, 18px))") ?: 18f).coerceAtMost(18f) else 25f
        val actSize = if (haSt) 48 else if (classic) 36 else 56; val actGap = if (haSt) 0 else if (classic) 8 else 14
        val acts = ArrayList<View>()
        if (card.optBoolean("show_previous_button", false)) acts += iconButton(ctx, "mdi:arrow-left") {
            val prev = popupPrev[card.optString("hash")]
            if (prev != null && popups.containsKey(prev)) p.act.window.decorView.post { goingBack = true; openPopup(prev, p); goingBack = false } else onClose()
        }.apply { background = roundBg(actBg, ctx.dpf(actRad)) }
        if (card.optBoolean("show_close_button", true)) acts += iconButton(ctx, "mdi:close") { onClose() }.apply { background = roundBg(actBg, ctx.dpf(actRad)) }
        // classic: Schließen-Symbol 20
        if (classic) acts.forEach { (it as? android.widget.TextView)?.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, if (haSt) 24f else 20f) }
        if (haSt) acts.forEach { it.background = null }
        // home-assistant erzwingt Schließen links (close-button-left)
        val left = card.optString("buttons_position") == "left" || haStyle(card)
        fun addActs() = acts.forEachIndexed { i, a -> head.addView(a, LinearLayout.LayoutParams(ctx.dpi(actSize), ctx.dpi(actSize)).apply { if (i > 0) marginStart = ctx.dpi(actGap) }) }
        if (left) addActs()
        head.addView(title, LinearLayout.LayoutParams(0, ctx.dpi(if (classic) 48 else 56), 1f).apply {
            if (acts.isNotEmpty()) { if (left) marginStart = ctx.dpi(actGap) else marginEnd = ctx.dpi(actGap) } })
        if (classic) { head.minimumHeight = ctx.dpi(56); head.setPadding(ctx.dpi(4), 0, ctx.dpi(4), ctx.dpi(12) - ctx.dpi(12)) }
        if (!left) addActs()
        // show_header: false blendet die Kopfzeile samt Schließen aus (Schließen per Zurück bzw. außerhalb tippen)
        // classic: Griff 40 × 4 (--divider-color) oben mittig, außer mittiger Dialog
        if (classic) col.clipToPadding = false
        if (classic && card.optString("popup_mode") != "centered") col.addView(View(ctx).apply {
            background = roundBg(Theme.color("divider-color", HaUi.alpha(C.DIM, 0.3f)), ctx.dpf(2f)) },
            LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = -ctx.dpi(8); bottomMargin = ctx.dpi(4) })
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
        // home-assistant: Inhalt seitlich 24 (Spalte 14 + 10), oben ohne Abstand
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = if (haStyle(card)) 0 else ctx.dpi(12)
            if (haStyle(card)) { marginStart = ctx.dpi(10); marginEnd = ctx.dpi(10) } })
        return col
    }

    /** Gerade offenes Pop-up (für Screenshot und Fernsteuerung durch den Panel-Builder). */
    var current: Dialog? = null
    var currentHash: String? = null
    /** Vorgänger je Pop-up (aus einem anderen Pop-up geöffnet) für show_previous_button. */
    private val popupPrev = HashMap<String, String>()
    private var goingBack = false

    /** Letzter Trigger-Wert je hash, über Neuaufbau der Ansicht hinweg (bubble-card recallTrigger). */
    private val lastTrigger = HashMap<String, Boolean>()

    /**
     * bubble-card Pop-up-Trigger: trigger (Bedingungen wie visibility) öffnet beim Wechsel auf erfüllt, schließt mit
     * trigger_close (Standard an) beim Wechsel auf nicht erfüllt; alt: trigger_entity + trigger_state (trigger_close Standard aus).
     * Erste Auswertung nach Laden schließt nie.
     */
    private fun popupTrigger(card: JSONObject, p: Panel) {
        val hash = card.optString("hash").ifEmpty { return }
        val conds = when (val t = card.opt("trigger")) { is JSONArray -> t; is JSONObject -> JSONArray().put(t); else -> null }
        val legEnt = card.optString("trigger_entity").ifEmpty { null }; val legState = card.optString("trigger_state").ifEmpty { null }
        if (conds == null && (legEnt == null || legState == null)) return
        val close = card.optBoolean("trigger_close", conds != null)
        val ents = LinkedHashSet<String>()
        fun collect(a: JSONArray) { for (i in 0 until a.length()) a.optJSONObject(i)?.let { c ->
            c.optString("entity").ifEmpty { null }?.let { ents += it }; c.optJSONArray("conditions")?.let { collect(it) } } }
        conds?.let { collect(it) }; legEnt?.let { ents += it }
        var initial = !lastTrigger.containsKey(hash)
        fun eval() {
            val t = if (conds != null) conds.length() > 0 && Visibility.eval(conds, p, null) else p.state(legEnt!!)?.state == legState
            if (lastTrigger[hash] == t) { initial = false; return }
            lastTrigger[hash] = t
            val first = initial; initial = false
            p.act.window.decorView.post {
                if (currentHash == hash) { if (!t && close && !first) closePopup() }
                else if (t) openPopup(hash, p)
            }
        }
        if (ents.isEmpty()) eval() else ents.forEach { e -> p.bind(e) { eval() } }
    }

    fun closePopup() { current?.dismiss(); current = null; currentHash = null }

    fun openPopup(hash: String, p: Panel): Boolean {
        val card = popups[hash] ?: return false
        // Zurück (history.back in bubble-card) legt keinen neuen Vorgänger an
        if (!goingBack) { val cur = currentHash; if (cur != null && cur != hash) popupPrev[hash] = cur else if (cur == null) popupPrev.remove(hash) }
        closePopup()
        if (card.optBoolean("_m3_sheet")) return openM3Popup(hash, card, p)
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
        val cfgW = ctx.resources.displayMetrics.let { (it.widthPixels / it.density).toInt() }
        val cfgH = ctx.resources.displayMetrics.let { (it.heightPixels / it.density).toInt() }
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
            dialog -> minOf(screenW - ctx.dpi(32), ctx.dpf(Theme.len(card.optString("width_desktop").ifEmpty { if (haStyle(card)) "var(--ha-dialog-width-md, 580px)" else "540px" }, cfgW.toFloat()) ?: 540f).toInt())
            top || sheet -> screenW
            // ab 600 CSS-px: min-/max-width var(--desktop-width, 540px), mittig (bubble-card 3.2)
            cfgW >= 600 -> ctx.dpf(Theme.len(card.optString("width_desktop").ifEmpty { "540px" }, cfgW.toFloat()) ?: 540f).toInt().coerceAtMost(screenW)
            // full_width_on_mobile: zentrierter Dialog auf Mobilgeräten über die ganze Breite
            dialog && !desktop && card.optBoolean("full_width_on_mobile") -> screenW
            else -> null
        } ?: if (desktop) (screenW * 0.94).toInt() else screenW
        // Standard-Modus wie bubble-card: von 56 dp (+ margin_top_mobile, ab 768 dp margin_top_desktop) unter dem oberen Rand bis unten,
        // oben gerundet (--bubble-pop-up-border-radius, Standard 42), Inhalt scrollt (HP-006)
        val full = !top && !sheet && !dialog && (!desktop || mode == "default")
        if (full) {
            val screenH = (ctx as? android.app.Activity)?.window?.decorView?.height?.takeIf { it > 0 } ?: ctx.resources.displayMetrics.heightPixels
            val off = 56f + (Theme.len(card.optString(if (desktop) "margin_top_desktop" else "margin_top_mobile").ifEmpty { "0px" }) ?: 0f)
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
            // HA-Messung 22.11.2026 (X2, #radio): letzte Karte bis Blattende 98 px
            col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, ctx.dpi(98))
        if (dialog) { d.window?.setGravity(Gravity.CENTER) } else
        d.window?.setGravity(if (top) Gravity.TOP else Gravity.BOTTOM)
        // margin (Standard 7px): .bubble-pop-up inset-inline-start 7px + margin-inline-start −margin → Versatz 7 − margin
        if (!dialog && card.has("margin")) Theme.len(card.optString("margin"))?.let { m ->
            d.window?.attributes = d.window?.attributes?.apply { x = ctx.dpf(7f - m).toInt() } }
        if (top) {
            BubbleStyles.radii(ctx, BubbleStyles.props(card, "bubble-pop-up")["border-radius"]
                ?: BubbleStyles.props(card, "bubble-pop-up-background")["border-radius"])?.let { col.background = popupSurface(card, it) }
            d.window?.setWindowAnimations(0)
            col.alpha = 0f
            col.post { col.translationY = -col.height.toFloat(); col.alpha = 1f; col.animate().translationY(0f).setDuration(280).start() }
        }
        // shadow_opacity (0–100, Standard 0; Stil home-assistant 100): Schatten 0 0 50 rgba(0,0,0,o) – als Höhe angenähert
        val shOp = card.optDouble("shadow_opacity", if (card.optString("popup_style") == "home-assistant") 100.0 else 0.0).coerceIn(0.0, 100.0)
        if (shOp > 0) col.elevation = ctx.dpf((24 * shOp / 100).toFloat())
        // slide_to_close (bubble-card slide-to-close.js): true/fehlend = überall auf dem Pop-up nach unten ziehen,
        // „header“ nur am Kopf, false aus (HA-Panel#78: bis 3.4b3 nur am Kopf und nur mit show_header).
        // Abgefangen in der Spalte (SlideCol): Kinder (Schieber, Wischkarten) behalten ihre Gesten per
        // requestDisallowInterceptTouchEvent, im Inhalt erst ab Scroll-Anfang, sonst scrollt die ScrollView.
        val slide = card.opt("slide_to_close")
        val headerOnly = slide == "header"
        val head = if (card.optBoolean("show_header", true) && col.childCount > 1) (0 until col.childCount).map { col.getChildAt(it) }.firstOrNull { it is LinearLayout } else null
        if (slide != false && slide != "false" && (!headerOnly || head != null) && col is SlideCol) {
            val scroll = (0 until col.childCount).map { col.getChildAt(it) }.filterIsInstance<ScrollView>().lastOrNull()
            val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
            var x0 = 0f; var y0 = 0f; var dragging = false; var allowed = false
            fun start(e: android.view.MotionEvent) {
                x0 = e.rawX; y0 = e.rawY; dragging = false
                allowed = if (headerOnly) head != null && e.y < head.bottom else true
                // Im Inhalt nur, wenn er ganz oben steht (sonst scrollt der Zug den Inhalt zurück)
                if (allowed && !headerOnly && scroll != null && e.y >= scroll.top && scroll.canScrollVertically(-1)) allowed = false
            }
            fun move(e: android.view.MotionEvent) {
                val dy = e.rawY - y0
                if (!dragging && allowed && dy > slop && dy > kotlin.math.abs(e.rawX - x0)) dragging = true
                if (dragging && !top && !dialog) col.translationY = (e.rawY - y0).coerceAtLeast(0f)
            }
            fun end(e: android.view.MotionEvent) {
                val dy = e.rawY - y0
                if (dragging && e.actionMasked == android.view.MotionEvent.ACTION_UP && dy > ctx.dpf(80f)) d.dismiss()
                else if (col.translationY != 0f) col.animate().translationY(0f).setDuration(150).start()
                dragging = false
            }
            col.drag = { e, intercept ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { start(e); !intercept && allowed }
                    android.view.MotionEvent.ACTION_MOVE -> { move(e); dragging || (!intercept && allowed) }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { val was = dragging; end(e); was }
                    else -> dragging
                }
            }
        }
        // Abdunklung wie .bubble-backdrop: Farbe --bubble-backdrop-background-color, Filter --bubble-backdrop-filter
        // bzw. blur(backdrop_blur) aus der Karte; gezeichnet über der Momentaufnahme der Seite (Backdrop.scrim)
        d.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val bb = card.optDouble("backdrop_blur", 0.0)
        // hide_backdrop: keine Abdunklung (bubble-card blendet .bubble-backdrop aus)
        if (!card.optBoolean("hide_backdrop")) own += Backdrop.scrim(ctx, if (haStyle(card)) (Theme.colorOrNull("bubble-backdrop-background-color") ?: Color.argb(64, 0, 0, 0)) else backdropColor(),
            "var(--bubble-backdrop-filter, ${if (bb > 0) "blur(${bb}px)" else "none"})")
        // close_by_clicking_outside (Standard an): Tippen neben das Pop-up schließt
        d.setCanceledOnTouchOutside(card.optBoolean("close_by_clicking_outside", true))
        // auto_close: nach so vielen ms ohne Berührung schließen (bubble-card: Zeit läuft bei jeder Berührung neu)
        val autoClose = card.optString("auto_close").toLongOrNull()?.takeIf { it > 0 }
        val closer = Runnable { if (d.isShowing) d.dismiss() }
        if (autoClose != null) col.setOnTouchListener { v, _ -> v.removeCallbacks(closer); v.postDelayed(closer, autoClose); false }
        d.setOnShowListener {
            if (closeOnClick) p.afterAction = { d.dismiss() }
            if (autoClose != null) col.postDelayed(closer, autoClose)
            // open_action: Aktion beim Öffnen
            card.optJSONObject("open_action")?.let { p.run(it, card.optString("entity").ifEmpty { null }, "none") }
        }
        d.setOnDismissListener {
            col.removeCallbacks(closer)
            own.forEach { it() }
            p.afterAction = null
            if (current === d) { current = null; currentHash = null }
            // close_action: Aktion beim Schließen
            card.optJSONObject("close_action")?.let { p.run(it, card.optString("entity").ifEmpty { null }, "none") }
        }
        current = d; currentHash = hash
        d.show()
        return true
    }

    /** m3-popup-card (popup-sheet.ts): Karten (12 Spalten) im M3-Blatt mit Kopf Symbol · Titel · Schließen. */
    private fun openM3Popup(hash: String, card: JSONObject, p: Panel): Boolean {
        val ctx = p.act
        val own = ArrayList<() -> Unit>()
        var handle: M3Sheet.Handle? = null
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(M3Sheet.header(p, card.optString("name"), card.optString("icon").ifEmpty { null }, C.PRIMARY) { handle?.close?.invoke(null) })
        val grid = SectionGrid(ctx)
        val prev = p.scope
        p.scope = own
        try { Cards.addAll(grid, card.optJSONArray("cards"), p) } finally { p.scope = prev }
        col.addView(ShadowHost(ctx).apply { orientation = LinearLayout.VERTICAL; addView(grid, LinearLayout.LayoutParams(MATCH, WRAP)) }, LinearLayout.LayoutParams(MATCH, WRAP))
        val dm = ctx.resources.displayMetrics
        val wide = dm.widthPixels / dm.density >= 600f && dm.heightPixels / dm.density >= 600f
        val wPx = card.optString(if (wide) "width_desktop" else "m3_mobile_width").ifEmpty { null }?.let { Theme.len(it, dm.widthPixels / dm.density) }?.let { ctx.dpi(it.toInt()) }
        val opener = JSONObject().put("glass_background", card.optBoolean("m3_glass", true)).put("animation", if (card.opt("animation") == false) "off" else "auto")
        val fill = if (card.has("bg_color")) Theme.parse(card.optString("bg_color")) else null
        val h = M3Sheet.present(p, opener, col, own, wPx, fill, onDismiss = {
            if (current === handle?.dialog) { current = null; currentHash = null }
            card.optJSONObject("close_action")?.let { p.run(it, card.optString("entity").ifEmpty { null }, "none") }
        })
        handle = h
        current = h.dialog; currentHash = hash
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
                Images.load(p.state(imgEntity)?.attrs?.optString("entity_picture"), iv, size, animate = true)
            }
            img is String && img.startsWith("media-source://") -> resolve(img, iv, size, p)
            img is String -> Images.load(img, iv, size, animate = true)  // ab 3.2b6 (Int#40): GIF/WebP animiert, data:-URI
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

/**
 * Spalte des Bubble-Pop-ups mit Zieh-zum-Schließen (slide_to_close): [drag] bekommt Ereignisse beim Abfangen
 * (intercept = true; true übernimmt die Geste, Kinder bekommen CANCEL) und als eigenes Touch-Ereignis.
 */
class SlideCol(ctx: android.content.Context) : LinearLayout(ctx) {
    var drag: ((android.view.MotionEvent, Boolean) -> Boolean)? = null
    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean = drag?.invoke(ev, true) ?: false
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: android.view.MotionEvent): Boolean = drag?.invoke(ev, false) ?: super.onTouchEvent(ev)
}
