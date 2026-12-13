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

/**
 * bubble-card media-player wie 3.2 (HA-Messung 21.11.2026, Liquid Glass, 435 px):
 * - Karte: Höhe aus `rows` (rows × 56 + (rows − 1) × 8), sonst nach Inhalt; Fläche --bubble-media-player-main-background-color
 *   → --bubble-main-background-color, Radius 28 (--bubble-media-player-border-radius → --bubble-border-radius).
 * - cover_background: Cover über die ganze Karte, blur(50px), Deckkraft 0,5 (.bubble-background).
 * - oben (Höhe 54): Symbol/Cover 42 rund (Rand 8/6), Titel und Interpret (12 px, Titel 600) bzw. Name (und Zustand nur mit
 *   show_state/state_content), Haupt-Unterknöpfe (36, Abstand 8), Tasten: Ein/Aus, Zurück, Weiter, Lautstärke 36,
 *   Wiedergabe 42 (Akzentfläche); Rand rechts 8.
 * - main_buttons_position: bottom: Tasten als Reihe unten (Abstand unten 8, Höhe 36, Abstand 8), full_width: gleich breit.
 * - sub_button.bottom: Reihe unten (8 vom Rand, über den unteren Tasten 52), Knöpfe gleich breit.
 * - Sichtbarkeit wie bubble-card: Ein/Aus bei turn_on/off, Zurück/Weiter nur bei playing/paused/on/unknown,
 *   Lautstärke bei volume_set/step/mute und nicht aus, Wiedergabe außer bei aus; hide.* blendet aus.
 */
/** custom:bubble-card card_type: media-player (aus Bubble.kt ausgelagert, HP-061). */
object BubbleMedia {
    fun create(card: JSONObject, p: Panel): View {
        with(Bubble) {
            val ctx = p.act
            val id = card.optString("entity").ifEmpty { null }
            val hide = card.optJSONObject("hide") ?: JSONObject()
            val bottom = card.optString("main_buttons_position") == "bottom"
            // bubble-card setLayout: full_width Standard an bei Position bottom
            val full = card.optBoolean("main_buttons_full_width", card.optString("main_buttons_position") == "bottom")
            val radius = Theme.px("bubble-media-player-border-radius") ?: Theme.px("bubble-border-radius") ?: 28f
            val bg = Theme.color(arrayOf("bubble-media-player-main-background-color", "bubble-main-background-color", "background-color-2", "secondary-background-color"), C.BTN)
            // bubble-card: .bubble-media-button nur --bubble-media-player-button-background-color (sonst transparent);
            // die lange Ersatzkette gilt nur für volle Breite unten (.full-width > .bubble-media-button), HP-105
            val btnBg = Theme.colorOrNull("bubble-media-player-button-background-color")
                ?: if (!(bottom && full)) Color.TRANSPARENT else Theme.color(arrayOf("bubble-main-buttons-background-color", "bubble-sub-button-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)
            // --bubble-accent-color, sonst --bubble-default-color (bubble-card: 0,7 × rgb(0,145,255) + 0,3 × --primary-background-color);
            // im HA-Vergleich mit Deckkraft 0,5 gezeichnet (21.11.2026)
            val accent = Theme.colorOrNull("bubble-accent-color") ?: run {
                val pb = Theme.colorOrNull("primary-background-color") ?: if (Theme.dark) Color.rgb(17, 17, 17) else Color.WHITE
                Color.argb(128, (0.3 * Color.red(pb)).roundToInt(), (0.7 * 145 + 0.3 * Color.green(pb)).roundToInt(), (0.7 * 255 + 0.3 * Color.blue(pb)).roundToInt().coerceAtMost(255))
            }
            val playIconColor = Theme.colorOrNull("bubble-media-player-play-pause-icon-color") ?: Theme.colorOrNull("bubble-button-active-icon-color")
                ?: Theme.colorOrNull("primary-background-color") ?: Color.WHITE
            val rows = card.optDouble("rows", Double.NaN).takeIf { !it.isNaN() && it > 0 }
            val heightDp = rows?.let { (it * 56 + (it - 1) * 8).toFloat() }
            val root = FrameLayout(ctx).apply {
                background = surface(ctx, bg, radius)
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(radius)) }
                }
                minimumHeight = ctx.dpi(56)
            }
            // Cover-Hintergrund: Bildfläche ohne Einfluss auf die Kartenhöhe (Größe = Karte)
            val coverBg = object : ImageView(ctx) {
                override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h)) }
            }.apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; alpha = 0.5f }
            root.addView(coverBg, FrameLayout.LayoutParams(MATCH, MATCH))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            root.addView(col, FrameLayout.LayoutParams(MATCH, if (heightDp != null) MATCH else WRAP))

            val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(54) }
            val icon = IconView(ctx, 24, false)
            val iconBox = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Theme.color(arrayOf("bubble-media-player-icon-background-color", "bubble-icon-background-color", "bubble-secondary-background-color", "card-background-color", "ha-card-background"), C.BTN)) }
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } }
                addView(icon, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            }
            val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
            iconBox.addView(art, FrameLayout.LayoutParams(MATCH, MATCH))
            val name = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); typeface = Theme.typeface(600); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val sub = TextView(ctx).apply { textSize = 12f; setTextColor(C.TEXT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; addView(name); addView(sub) }
            // card_layout normal: Symbol 38 (Rand 6), Wiedergabe 36; large (Standard im Abschnittsraster): 42 (Rand 8 links), 42
            val largeL = BubbleButton.layoutOf(card).startsWith("large")
            top.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(if (largeL) 42 else 38), ctx.dpi(if (largeL) 42 else 38)).apply { setMargins(ctx.dpi(if (largeL) 8 else 6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6)) })
            top.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(8) })
            subButtons(card, p)?.let { top.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) }) }
            col.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

            // Haupttasten
            val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or if (bottom && !full) when (card.optString("main_buttons_alignment", "end")) { "start" -> Gravity.START; "center" -> Gravity.CENTER_HORIZONTAL; else -> Gravity.END } else Gravity.START }
            val volRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
            val btns = ArrayList<Pair<String, View>>()
            val btnRadius = Theme.px("bubble-media-player-buttons-border-radius") ?: Theme.px("bubble-border-radius") ?: 28f
            fun mb(kind: String, ic: String, fn: () -> Unit) {
                val play = kind == "play"
                val sz = if (play && !bottom && largeL) 42 else 36
                val v = FrameLayout(ctx).apply {
                    background = roundBg(if (play) accent else btnBg, ctx.dpf(minOf(btnRadius, sz / 2f).let { if (bottom && full) btnRadius else it }))
                    addView(IconView(ctx, 20, false).apply { set(ic, if (play) playIconColor else C.TEXT, false); tag = "icon" }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    setOnClickListener { fn() }
                }
                btns += kind to v
                val lp = if (bottom && full) LinearLayout.LayoutParams(0, ctx.dpi(36), 1f) else LinearLayout.LayoutParams(ctx.dpi(sz), ctx.dpi(sz))
                if (btnRow.childCount > 0) lp.marginStart = ctx.dpi(8)
                btnRow.addView(v, lp)
            }
            if (id != null) {
                mb("power", "mdi:power") { p.toggle(id) }
                mb("prev", "mdi:skip-previous") { p.callEntity("media_player.media_previous_track", id) }
                mb("next", "mdi:skip-next") { p.callEntity("media_player.media_next_track", id) }
                mb("vol", "mdi:volume-high") { btnRow.visibility = View.GONE; volRow.visibility = View.VISIBLE }
                mb("play", "mdi:play") { p.callEntity("media_player.media_play_pause", id) }
                // min_volume/max_volume (0–100): Reglerbereich der Lautstärke
                val vMin = card.optDouble("min_volume", 0.0).coerceIn(0.0, 100.0) / 100.0
                val vMax = card.optDouble("max_volume", 100.0).coerceIn(0.0, 100.0) / 100.0
                val slider = HaSlider(ctx) { fr -> p.callEntity("media_player.volume_set", id, JSONObject().put("volume_level", vMin + fr * (vMax - vMin))) }
                volRow.addView(slider, LinearLayout.LayoutParams(0, ctx.dpi(36), 1f))
                volRow.addView(FrameLayout(ctx).apply { background = roundBg(btnBg, ctx.dpf(18f))
                    addView(IconView(ctx, 20, false).apply { set("mdi:close", C.TEXT, false) }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
                    setOnClickListener { volRow.visibility = View.GONE; btnRow.visibility = View.VISIBLE } },
                    LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(8) })
                p.bind(id) { val st = p.state(id); slider.color = StateColor.tileColor(id, st, null); slider.set((((st?.attrs?.optDouble("volume_level", 0.0) ?: 0.0) - vMin) / (vMax - vMin).coerceAtLeast(0.01)).toFloat().coerceIn(0f, 1f)) }
            }
            val ctrl = FrameLayout(ctx).apply {
                addView(btnRow, FrameLayout.LayoutParams(if (bottom) MATCH else WRAP, WRAP, Gravity.CENTER_VERTICAL))
                addView(volRow, FrameLayout.LayoutParams(if (bottom) MATCH else ctx.dpi(200), WRAP, Gravity.CENTER_VERTICAL))
            }
            // Unterknöpfe unten: gleich breit (bubble-card: fill-width), Abstand 8
            val bottomSubs = bottomSubButtons(card, p)?.also { r ->
                fun fill(g: android.view.ViewGroup) {
                    for (i in 0 until g.childCount) {
                        val c = g.getChildAt(i)
                        (c.layoutParams as? LinearLayout.LayoutParams)?.let { lp -> lp.width = 0; lp.weight = 1f; if (i > 0) lp.marginStart = ctx.dpi(8) }
                        if (c is LinearLayout && c.tag == null && c.childCount > 0 && c.getChildAt(0) !is TextView && c.background == null) fill(c)
                    }
                }
                if (r is android.view.ViewGroup) fill(r)
            }
            if (heightDp != null) {
                root.layoutParams = android.view.ViewGroup.LayoutParams(MATCH, ctx.dpi(heightDp.roundToInt()))
                root.minimumHeight = ctx.dpi(heightDp.roundToInt())
            }
            if (bottom) {
                // untere Tasten fest unten (bottom 8), Unterknöpfe darüber (bottom 52)
                root.addView(ctrl, FrameLayout.LayoutParams(MATCH, ctx.dpi(36), Gravity.BOTTOM).apply { setMargins(ctx.dpi(8), 0, ctx.dpi(8), ctx.dpi(8)) })
                bottomSubs?.let { root.addView(it, FrameLayout.LayoutParams(MATCH, ctx.dpi(36), Gravity.BOTTOM).apply { setMargins(ctx.dpi(8), 0, ctx.dpi(8), ctx.dpi(52)) }) }
                if (heightDp == null) col.setPadding(0, 0, 0, ctx.dpi(if (bottomSubs != null) 96 else 52))
            } else {
                top.addView(ctrl, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
                bottomSubs?.let {
                    if (heightDp != null) root.addView(it, FrameLayout.LayoutParams(MATCH, ctx.dpi(36), Gravity.BOTTOM).apply { setMargins(ctx.dpi(8), 0, ctx.dpi(8), ctx.dpi(8)) })
                    else col.addView(it, LinearLayout.LayoutParams(MATCH, ctx.dpi(36)).apply { setMargins(ctx.dpi(8), 0, ctx.dpi(8), ctx.dpi(8)) })
                }
            }

            val iconCfg = card.optString("icon").ifEmpty { null }
            val coverOn = card.optBoolean("cover_background")
            val mediaContent = if (card.has("state_content")) content(card, "card", id) else null
            // ab 3.2.1b1 (Int#41): state_content: [] blendet die Zustandszeile aus
            val showState = if (card.has("state_content")) mediaContent != null else card.optBoolean("show_state", false)
            p.bind(id) {
                val st = id?.let { p.state(it) }
                val a = st?.attrs ?: JSONObject()
                val s = st?.state ?: "unavailable"
                val title = a.optString("media_title").ifEmpty { null }
                val artist = a.optString("media_artist").ifEmpty { null }
                val playing = s in setOf("playing", "paused") && title != null
                name.text = if (playing) title else card.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) } ?: ""
                // show_name: false blendet die Namenszeile aus (ohne laufenden Titel), show_icon: false das Symbol
                if (!card.optBoolean("show_name", true) && !playing) name.visibility = View.GONE else name.visibility = View.VISIBLE
                if (!card.optBoolean("show_icon", true)) iconBox.visibility = View.GONE
                sub.text = if (playing) (artist ?: "") else if (mediaContent != null && id != null) contentText(id, st, mediaContent) else if (showState && id != null) Ha.stateText(id, st) else ""
                sub.visibility = if (sub.text.isNullOrEmpty()) View.GONE else View.VISIBLE
                val active = id != null && Ha.isActive(st)
                icon.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:speaker", C.TEXT, false)
                icon.alpha = if (active) 1f else 0.6f
                val pic = Ha.str(a, "entity_picture_local").ifEmpty { Ha.str(a, "entity_picture") }.ifEmpty { null }
                if (pic != null && s != "off") {
                    art.visibility = View.VISIBLE; Images.load(pic, art, ctx.dpi(84))
                    // blur(50px) näherungsweise: sehr klein laden und gefiltert hochskalieren (Android 8 ohne RenderEffect)
                    if (coverOn) { coverBg.visibility = View.VISIBLE
                        Images.load(pic, coverBg, ctx.dpi(120)) { ok ->
                            val b = (coverBg.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                            if (ok && b != null && b.width > 16) coverBg.setImageBitmap(android.graphics.Bitmap.createScaledBitmap(b, 12, maxOf(1, 12 * b.height / b.width), true))
                        } }
                } else { art.visibility = View.GONE; coverBg.visibility = View.GONE }
                // Sichtbarkeit wie bubble-card (supported_features, Zustand)
                val f = id?.let { p.state(it)?.attrs?.optInt("supported_features", 0) } ?: 0
                val notOff = s != "off" && s != "unknown"
                val r = s in setOf("playing", "paused", "unknown", "on")
                val show = mapOf(
                    "power" to (!hide.optBoolean("power_button") && f and (F_ON or F_OFF) != 0),
                    "prev" to (!hide.optBoolean("previous_button") && f and F_PREV != 0 && r),
                    "next" to (!hide.optBoolean("next_button") && f and F_NEXT != 0 && r),
                    "vol" to (!hide.optBoolean("volume_button") && f and (F_VOLUME_SET or 1024 or 8) != 0 && (r || notOff)),
                    "play" to (!hide.optBoolean("play_pause_button") && (r || notOff || s == "idle")))
                var first = true
                for ((k, b) in btns) {
                    val vis = show[k] == true && s != "unavailable"
                    b.visibility = if (vis) View.VISIBLE else View.GONE
                    (b.layoutParams as? LinearLayout.LayoutParams)?.marginStart = if (vis && !first) ctx.dpi(8) else 0
                    if (vis) first = false
                    if (k == "play") (b as FrameLayout).findViewWithTag<IconView>("icon")?.set(if (s == "playing") "mdi:pause" else "mdi:play", playIconColor, false)
                    if (k == "power") (b as FrameLayout).findViewWithTag<IconView>("icon")?.set("mdi:power", if (notOff) Theme.colorOrNull("accent-color") ?: C.TEXT else C.TEXT, false)
                }
                ctrl.visibility = if (show.values.none { it } || (!notOff && hide.optBoolean("power_button") && !bottom)) View.GONE else View.VISIBLE
            }
            val actions = card.optJSONObject("button_action")?.let { ba ->
                JSONObject(card.toString()).also { c -> for (k in ba.keys()) if (!card.has(k)) c.put(k, ba.get(k)) }
            } ?: card
            attachActions(root, p, actions, id, if (id != null) "more-info" else "none", defHold = if (id != null) "more-info" else "none")
            attachActions(iconBox, p, actions, id, if (id != null) "more-info" else "none", defHold = "none")
            return root
        }
    }
}
