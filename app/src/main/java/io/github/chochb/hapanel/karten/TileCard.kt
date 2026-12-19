package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Kachel (tile). */
object TileCard : CardType {
    override val types = setOf("tile")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "tile" to """
            {
              "keys": [
                "time_format",
                "entity",
                "name",
                "icon",
                "color",
                "vertical",
                "features",
                "features_position",
                "show_entity_picture",
                "hide_state",
                "state_content",
                "tap_action",
                "hold_action",
                "double_tap_action",
                "icon_tap_action",
                "icon_hold_action",
                "icon_double_tap_action"
              ],
              "values": {
                "features_position": {
                  "allowed": [
                    "inline",
                    "bottom"
                  ]
                }
              }
            }
        """.trimIndent(),
    )

    /** Stellung der Funktionen wie HA `_featurePosition`: senkrecht immer unten. */
    private fun inlinePos(card: JSONObject) = !card.optBoolean("vertical", false) && card.optString("features_position") == "inline"

    /** HA `_featureRows`: inline = übrige Funktionen in bis zu 2 Spalten, sonst eine Zeile je Funktion. */
    private fun featureRows(card: JSONObject): Int {
        val n = card.optJSONArray("features")?.length() ?: 0
        if (!inlinePos(card)) return n
        val below = maxOf(0, n - 1)
        return (below + maxOf(minOf(below, 2), 1) - 1) / maxOf(minOf(below, 2), 1)
    }

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, if ((card.optJSONArray("features")?.length() ?: 0) == 0 || inlinePos(card)) 1 + featureRows(card) else 0)

    /** HA getGridOptions: min_rows = 1 + Funktionszeilen (+1 senkrecht), min_columns 3 (senkrecht) / 12 (inline) / 6. */
    override fun minSize(card: JSONObject): SectionGrid.LP {
        val vertical = card.optBoolean("vertical", false)
        val n = card.optJSONArray("features")?.length() ?: 0
        val cols = if (vertical) 3 else if (n > 0 && inlinePos(card)) 12 else 6
        return SectionGrid.LP(cols, 1 + featureRows(card) + (if (vertical) 1 else 0))
    }

    override fun create(card: JSONObject, p: Panel): View? = NotFoundWarning.wrap(tile(card, p), card.optString("entity"), p, false)

    /**
     * Kachel nach HA (hui-tile-card / ha-tile-container): Inhaltszeile min. 56 dp, Innenabstand 10 dp, Abstand 10 dp;
     * Symbol 36 dp rund (Kachelfarbe 20 %), Symbol 24 dp in Kachelfarbe; Name 14 sp medium, Zustand 12 sp;
     * Funktionen 42 dp hoch, 12 dp Abstand, Rand 0 12 12. Kachelfarbe nach HA-Zustandsfarben (StateColor).
     */
    private fun tile(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity")
        val vertical = card.optBoolean("vertical", false)
        val cfgColor = card.optString("color").ifEmpty { null }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx)
        }
        val content = LinearLayout(ctx).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            if (!vertical) gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dpi(56)
            if (vertical) setPadding(ctx.space(2), ctx.dpi(10), ctx.space(2), ctx.dpi(10)) else setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
        }
        val iconInteractive = card.optJSONObject("icon_tap_action")?.optString("action")?.let { it.isNotEmpty() && it != "none" }
            ?: (Ha.domain(id) in setOf("fan", "input_boolean", "light", "switch", "group", "automation", "humidifier", "valve"))
        val iconBg = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        val icon = IconView(ctx, 36, false).apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, cmSizeDp ?: 24f); background = iconBg }
        // ab 3.2.1b5 (Card Style Studio): --tile-icon-size (Kreis) und --mdc-icon-size (Zeichen) aus card_mod
        val boxDp = icon.cmBoxDp?.coerceIn(16f, 200f) ?: 36f
        val boxPx = ctx.dpi(kotlin.math.round(boxDp).toInt())
        val name = TextView(ctx).apply {
            haFont("var(--ha-tile-info-primary-font-size, var(--ha-font-size-m))", 14f); setTextColor(Theme.color("tile-info-primary-color", C.TEXT)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            typeface = Theme.typeface(Theme.fw("var(--ha-tile-info-primary-font-weight, var(--ha-font-weight-medium))", 500)); letterSpacing = 0.1f / 14f
            includeFontPadding = false; setLineSpacing(0f, 1f)
            haLine("var(--ha-tile-info-primary-line-height, var(--ha-line-height-normal))")
            gravity = if (vertical) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
        }
        val state = TextView(ctx).apply {
            haFont("var(--ha-tile-info-secondary-font-size, var(--ha-font-size-s))", 12f, "var(--ha-tile-info-secondary-font-weight, var(--ha-font-weight-normal))"); setTextColor(Theme.color("tile-info-secondary-color", C.TEXT)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            letterSpacing = 0.4f / 12f; includeFontPadding = false
            haLine("var(--ha-tile-info-secondary-line-height, var(--ha-line-height-condensed))")
            gravity = if (vertical) Gravity.CENTER else Gravity.START
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(MATCH, WRAP)); addView(state, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val iconBox = android.widget.FrameLayout(ctx)
        iconBox.addView(icon, android.widget.FrameLayout.LayoutParams(boxPx, boxPx))
        val pic = android.widget.ImageView(ctx).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            // hui-tile-card: ha-tile-icon.image – media_player min(--ha-tile-icon-border-radius, sm), update square, sonst Pille
            val picR = when (Ha.domain(id)) {
                "media_player" -> Theme.len("min(var(--ha-tile-icon-border-radius,var(--ha-border-radius-sm)), var(--ha-border-radius-sm))")
                "update" -> Theme.len("var(--ha-border-radius-square)")
                else -> Theme.len("var(--ha-tile-icon-border-radius,var(--ha-border-radius-pill))")
            }?.let { ctx.dpf(it).coerceAtMost(ctx.dpf(18f)) } ?: ctx.dpf(18f)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = picR; setColor(C.BTN) }
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, picR) } }
            clipToOutline = true; visibility = View.GONE
        }
        iconBox.addView(pic, android.widget.FrameLayout.LayoutParams(boxPx, boxPx))
        // Abzeichen (ha-tile-badge): 16 dp, oben rechts 3 dp ueber den Symbolkreis hinaus
        val badgeBg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(8f) }
        val badge = HaUi.iconText(ctx, "mdi:circle", 12f, android.graphics.Color.WHITE).apply {
            background = badgeBg; visibility = View.GONE; translationX = ctx.dpf(3f); translationY = -ctx.dpf(3f)
        }
        iconBox.addView(badge, android.widget.FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.TOP or Gravity.END))
        iconBox.clipChildren = false; content.clipChildren = false; content.clipToPadding = false
        content.addView(iconBox, LinearLayout.LayoutParams(boxPx, boxPx))
        if (vertical) content.addView(texts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10) })
        else content.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })

        val feats = card.optJSONArray("features")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { f -> Features.create(f, id, p, null, cfgColor) } }
        } ?: emptyList()
        val inline = !vertical && card.optString("features_position") == "inline" && feats.isNotEmpty()
        val below = if (inline) feats.drop(1) else feats
        val fixedRows = (card.optJSONObject("grid_options")?.opt("rows") as? Number)?.toInt()
        if (inline) {
            // HA 2026.12: Inline-Funktion auf der 6-Spalten-Spur: width calc(50% - column-gap/2 - space-3), border-box mit padding-end space-3
            val f0 = feats[0]
            val row = object : LinearLayout(ctx) {
                override fun onMeasure(w: Int, h: Int) {
                    val fw = (MeasureSpec.getSize(w) / 2 - ctx.dpi(4) - 2 * ctx.space(3)).coerceAtLeast(0)
                    (f0.layoutParams as? LinearLayout.LayoutParams)?.let { if (it.width != fw) it.width = fw }
                    super.onMeasure(w, h)
                }
            }.apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(content, LinearLayout.LayoutParams(0, MATCH, 1f))
            val h = if (below.isEmpty() || fixedRows == null) 36 else HaUi.HEIGHT
            row.addView(f0, LinearLayout.LayoutParams(0, ctx.dpi(h)).apply { marginEnd = ctx.space(3) })
            root.addView(row, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { height = 0 })
            row.minimumHeight = ctx.dpi(56)
        } else {
            root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        if (below.isNotEmpty()) {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.space(3), 0, ctx.space(3), ctx.space(3))
            }
            // inline: übrige Funktionen in bis zu 2 Spalten (hui-card-features columns), letzte ungerade über beide
            val cols = if (inline) minOf(below.size, 2).coerceAtLeast(1) else 1
            below.chunked(cols).forEachIndexed { r, chunk ->
                val lp = LinearLayout.LayoutParams(MATCH, ctx.dpi(HaUi.HEIGHT)).apply { if (r > 0) topMargin = ctx.dpi(HaUi.GAP) }
                if (chunk.size == 1) box.addView(chunk[0], lp)
                else box.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    chunk.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (i > 0) marginStart = ctx.dpi(HaUi.GAP) }) }
                }, lp)
            }
            root.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        // hui-tile-card: Timer abgelaufen → Symbol pulsiert zweimal 0,5 s nach --error-color (timer-finished-pulse).
        // ab 3.3.4b2 aus dem Zustand des Timers statt subscribe_events timer.finished: das darf der Display-Benutzer
        // (kein Admin) nicht abonnieren, HA antwortete „Unauthorized“ (HA-Panel#62)
        if (Ha.domain(id) == "timer") {
            val fin = TimerFinish()
            p.bind(id) {
                val st = p.state(id) ?: return@bind
                val until = if (st.state == "active") HaTime.parseMs(st.attrs.optString("finishes_at").takeIf { it.isNotEmpty() && it != "null" }) else null
                if (!fin.update(st.state, until, (st.lc * 1000).toLong())) return@bind
                // nach der Zustandsbindung unten (Farbe für idle) starten
                icon.post {
                    val base = icon.currentTextColor
                    val err = Theme.color("error-color", 0xFFDB4437.toInt())
                    android.animation.ValueAnimator.ofArgb(base, err, base).apply {
                        duration = 500; repeatCount = 1; interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                        addUpdateListener { a -> val c2 = a.animatedValue as Int; icon.setTextColor(c2); if (iconInteractive) iconBg.setColor(HaUi.mul(c2, 0.2f)); icon.invalidate() }
                        start()
                    }
                }
            }
        }

        val showPic = card.optBoolean("show_entity_picture", false)
        val hideState = card.optBoolean("hide_state", false)
        if (hideState) state.visibility = View.GONE
        val iconCfg = card.optString("icon").ifEmpty { null }
        // ab 3.2.1b5 (Card Style Studio, Akzentfarbe): --tile-color aus card_mod gilt in jedem Zustand (Studio schreibt !important)
        val cmTile = CardMod.static(card)?.varColor("tile-color")
        p.bind(id) {
            val st = p.state(id)
            name.text = Ha.cardName(card, "name", st, id)
            val col = cmTile ?: StateColor.tileColor(id, st, cfgColor)
            icon.set(iconCfg ?: Icons.forEntity(id, st), col, false)
            // ha-tile-icon: Hintergrund nur bei interaktivem Symbol (Standard: toggle-fähige Domänen wie HA DOMAINS_TOGGLE), HP-105
            iconBg.setColor(if (iconInteractive) HaUi.mul(icon.currentTextColor, 0.2f) else android.graphics.Color.TRANSPARENT)  // inkl. card_mod-Farbe (#25)
            val b = TileBadge.of(id, st)
            if (b == null) badge.visibility = View.GONE
            else { badge.visibility = View.VISIBLE; badge.text = Mdi.glyph(b.first); badgeBg.setColor(b.second) }
            // time_format (state-display): Zeitstempel-Sensoren ohne state_content relativ/Datum/Zeit
            if (!hideState) state.text = (if (!card.has("state_content")) StdUtil.timestamp(st, card.optString("time_format").ifEmpty { null }, id) else null)
                ?: (if (card.has("state_content")) Ha.stateContent(id, st, card.opt("state_content")) else Ha.tileDefault(id, st))
            if (showPic) {
                val u = st?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() }
                if (u == null) { pic.visibility = View.GONE; pic.tag = null }
                else Images.load(u, pic, ctx.dpi(72)) { ok -> pic.visibility = if (ok) View.VISIBLE else View.GONE }
            }
        }
        attachActions(root, p, card, id, "more-info")
        attachActions(iconBox, p, card, id, if (Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else "more-info", "icon_")
        return root
    }
}
