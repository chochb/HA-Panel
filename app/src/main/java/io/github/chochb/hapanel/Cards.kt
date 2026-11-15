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

/** Baut native Views aus Lovelace-Kartenkonfigurationen. Unbekannte Karten: null (gezaehlt). */
object Cards {
    private val KNOWN = setOf("tile", "heading", "clock", "weather-forecast", "button", "shortcut", "thermostat",
        "vertical-stack", "horizontal-stack", "grid", "markdown", "custom:mushroom-template-card", "custom:bubble-card", "picture")

    fun lp(card: JSONObject): SectionGrid.LP {
        val type = card.optString("type")
        val go = card.optJSONObject("grid_options")
        val colsDef = when (type) { "tile" -> 6; "button", "shortcut" -> 3; else -> 12 }
        // bubble-card ohne grid_options: volle Breite
        val cols = when (val c = go?.opt("columns")) { is Number -> c.toInt(); "full" -> 12; else -> colsDef }
        val bottomFeatures = card.optJSONArray("features")?.length() ?: 0
        val rowsDef = when {
            type == "tile" && (bottomFeatures == 0 || card.optString("features_position") == "inline") -> 1
            type == "thermostat" -> Thermostat.defaultRows(card)
            type == "weather-forecast" -> weatherRows(card)
            else -> 0
        }
        val rows = when (val r = go?.opt("rows")) { is Number -> r.toInt(); "auto" -> 0; else -> rowsDef }
        return SectionGrid.LP(cols, rows)
    }

    /** HA getGridOptions der Wetterkarte. */
    private fun weatherRows(card: JSONObject): Int {
        var r = 1
        if (card.optBoolean("show_current", true)) r += 1
        if (card.optBoolean("show_forecast", true)) { r += 1; if (card.optString("forecast_type", "daily") == "daily") r += 1 }
        return r
    }

    fun create(card: JSONObject, p: Panel): View? {
        val type = card.optString("type")
        if (type !in KNOWN) {
            p.unsupported++
            Log.i(HaClient.TAG, "Karte nicht unterstuetzt: $type")
            return null
        }
        val v: View = when (type) {
            "tile" -> tile(card, p)
            "heading" -> heading(card, p)
            "clock" -> clock(card, p)
            "weather-forecast" -> WeatherCard(p, card, card.optJSONObject("grid_options")?.opt("rows") == "auto").also {
                attachActions(it, p, card, card.optString("entity"), "more-info") }
            "button", "shortcut" -> button(card, p)
            "thermostat" -> Thermostat.card(card, p)
            "vertical-stack", "horizontal-stack" -> stack(card, p)
            "grid" -> gridCard(card, p)
            "markdown" -> Templates.markdownCard(card, p)
            "custom:mushroom-template-card" -> Templates.mushroomTemplate(card, p)
            "custom:bubble-card" -> Bubble.card(card, p)
            "picture" -> Bubble.picture(card, p, lp(card).rows > 0)
            else -> null
        } ?: return null
        p.visibility(v, card.optJSONArray("visibility"), card.optString("entity").ifEmpty { null })
        return v
    }

    fun addAll(g: SectionGrid, cards: JSONArray?, p: Panel, full: Boolean = false) {
        if (cards == null) return
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            val v = create(c, p) ?: continue
            val lp = lp(c)
            g.addView(v, if (full) SectionGrid.LP(12, lp.rows) else lp)
        }
    }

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
            if (vertical) setPadding(ctx.dpi(8), ctx.dpi(10), ctx.dpi(8), ctx.dpi(10)) else setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
        }
        val iconBg = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        val icon = IconView(ctx, 36, false).apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f); background = iconBg }
        val name = TextView(ctx).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); letterSpacing = 0.1f / 14f
            includeFontPadding = false; setLineSpacing(0f, 1f); minHeight = ctx.dpi(21)
            gravity = if (vertical) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
        }
        val state = TextView(ctx).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            letterSpacing = 0.4f / 12f; includeFontPadding = false
            gravity = if (vertical) Gravity.CENTER else Gravity.START
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(MATCH, WRAP)); addView(state, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val iconBox = android.widget.FrameLayout(ctx)
        iconBox.addView(icon, android.widget.FrameLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        val pic = android.widget.ImageView(ctx).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(C.BTN) }
            clipToOutline = true; visibility = View.GONE
        }
        iconBox.addView(pic, android.widget.FrameLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        // Abzeichen (ha-tile-badge): 16 dp, oben rechts 3 dp ueber den Symbolkreis hinaus
        val badgeBg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(8f) }
        val badge = HaUi.iconText(ctx, "mdi:circle", 12f, android.graphics.Color.WHITE).apply {
            background = badgeBg; visibility = View.GONE; translationX = ctx.dpf(3f); translationY = -ctx.dpf(3f)
        }
        iconBox.addView(badge, android.widget.FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.TOP or Gravity.END))
        iconBox.clipChildren = false; content.clipChildren = false; content.clipToPadding = false
        content.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        if (vertical) content.addView(texts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10) })
        else content.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })

        val feats = card.optJSONArray("features")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { f -> Features.create(f, id, p, null, cfgColor) } }
        } ?: emptyList()
        val inline = !vertical && card.optString("features_position") == "inline" && feats.isNotEmpty()
        val below = if (inline) feats.drop(1) else feats
        val fixedRows = (card.optJSONObject("grid_options")?.opt("rows") as? Number)?.toInt()
        if (inline) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(content, LinearLayout.LayoutParams(0, MATCH, 1f))
            val h = if (below.isEmpty() || fixedRows == null) 36 else HaUi.HEIGHT
            row.addView(feats[0], LinearLayout.LayoutParams(0, ctx.dpi(h), 1f).apply { marginEnd = ctx.dpi(12) })
            root.addView(row, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { height = 0 })
            row.minimumHeight = ctx.dpi(56)
        } else {
            root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        if (below.isNotEmpty()) {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ctx.dpi(12), 0, ctx.dpi(12), ctx.dpi(12))
            }
            below.forEachIndexed { i, v -> box.addView(v, LinearLayout.LayoutParams(MATCH, ctx.dpi(HaUi.HEIGHT)).apply { if (i > 0) topMargin = ctx.dpi(HaUi.GAP) }) }
            root.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        val showPic = card.optBoolean("show_entity_picture", false)
        val hideState = card.optBoolean("hide_state", false)
        if (hideState) state.visibility = View.GONE
        val iconCfg = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = p.state(id)
            name.text = Ha.cardName(card, "name", st, id)
            val col = StateColor.tileColor(id, st, cfgColor)
            icon.set(iconCfg ?: Icons.forEntity(id, st), col, false)
            iconBg.setColor(HaUi.alpha(col, 0.2f))
            val b = TileBadge.of(id, st)
            if (b == null) badge.visibility = View.GONE
            else { badge.visibility = View.VISIBLE; badge.text = Mdi.glyph(b.first); badgeBg.setColor(b.second) }
            if (!hideState) state.text = Ha.stateContent(id, st, card.opt("state_content"))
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

    private fun heading(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val title = card.optString("heading_style", "title") == "title"
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(4), ctx.dpi(8), ctx.dpi(4), ctx.dpi(2))
        }
        card.optString("icon").takeIf { it.isNotEmpty() }?.let {
            val ic = IconView(ctx, if (title) 20 else 16, false)
            ic.set(it, if (title) C.TEXT else C.DIM, false)
            row.addView(ic, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(8) })
        }
        row.addView(TextView(ctx).apply {
            text = card.optString("heading")
            textSize = if (title) 17f else 13f
            setTextColor(if (title) C.TEXT else C.DIM)
            if (title) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        if (card.has("tap_action")) attachActions(row, p, card, null, "none", defHold = "none")
        return row
    }

    private val DATE_PART = mapOf(
        "weekday-short" to "EEE", "weekday-long" to "EEEE", "day-numeric" to "d.", "day-2-digit" to "dd.",
        "month-short" to "MMM", "month-long" to "MMMM", "month-numeric" to "M.", "month-2-digit" to "MM.",
        "year-numeric" to "yyyy", "year-2-digit" to "yy",
    )

    private fun clock(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val size = when (card.optString("clock_size")) { "medium" -> 36f; "large" -> 52f; else -> 26f }
        val fmt = if (card.optBoolean("show_seconds")) "HH:mm:ss" else "HH:mm"
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            if (!card.optBoolean("no_background")) background = cardBg(ctx)
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
        }
        col.addView(TextClock(ctx).apply {
            format24Hour = fmt; format12Hour = fmt; textSize = size; setTextColor(C.TEXT); includeFontPadding = false
        })
        val parts = card.optJSONArray("date_format").toList().mapNotNull { DATE_PART[it] }
        if (parts.isNotEmpty()) {
            val df = parts.joinToString(" ")
            col.addView(TextClock(ctx).apply { format24Hour = df; format12Hour = df; textSize = 12f; setTextColor(C.DIM) })
        }
        return col
    }

    private fun weather(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val id = card.optString("entity")
        val showCurrent = card.optBoolean("show_current", true)
        val showForecast = card.optBoolean("show_forecast", true)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx); setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8))
        }
        if (showCurrent) {
            val cur = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val icon = IconView(ctx, 44, false)
            val temp = TextView(ctx).apply { textSize = 28f; setTextColor(C.TEXT) }
            val cond = TextView(ctx).apply { textSize = 13f; setTextColor(C.DIM) }
            cur.addView(icon, icon.lp())
            cur.addView(temp, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(10) })
            cur.addView(cond, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(12) })
            root.addView(cur)
            p.bind(id) {
                val st = p.state(id)
                icon.set(Icons.forEntity(id, st), C.ACCENT, false)
                val t = st?.attrs?.optDouble("temperature", Double.NaN) ?: Double.NaN
                temp.text = if (t.isNaN()) "–" else "${fmt1(t)} ${st?.attrs?.optString("temperature_unit", "°C")}"
                val n = (card.opt("name") as? String)?.trim().orEmpty()
                cond.text = listOf(Ha.stateText(id, st), n).filter { it.isNotEmpty() }.joinToString("\n")
            }
        }
        if (showForecast) {
            val type = card.optString("forecast_type", "daily")
            val slots = card.optInt("forecast_slots", 5).coerceIn(1, 24)
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            root.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (showCurrent) topMargin = ctx.dpi(8) })
            val df = java.text.SimpleDateFormat(if (type == "hourly") "HH" else "EEE", java.util.Locale.GERMANY)
            val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("forecast_type", type).put("entity_id", id)) { ev ->
                    val fc = ev.optJSONArray("forecast") ?: return@subscribe
                    row.removeAllViews()
                    for (i in 0 until minOf(slots, fc.length())) {
                        val f = fc.optJSONObject(i) ?: continue
                        val time = try { iso.parse(f.optString("datetime").take(19))?.let { df.format(it) } } catch (e: Exception) { null } ?: ""
                        val slot = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                        slot.addView(TextView(ctx).apply { text = time; textSize = 11f; setTextColor(C.DIM) })
                        slot.addView(IconView(ctx, 20, false).apply { set("mdi:" + (Ha.WEATHER_ICON[f.optString("condition")] ?: "weather-partly-cloudy"), C.TEXT, false) })
                        val t = f.optDouble("temperature", Double.NaN)
                        slot.addView(TextView(ctx).apply { text = if (t.isNaN()) "" else "${Math.round(t)}°"; textSize = 12f; setTextColor(C.TEXT) })
                        row.addView(slot, LinearLayout.LayoutParams(0, WRAP, 1f))
                    }
                }
            }
        }
        attachActions(root, p, card, id, "more-info")
        return root
    }

    private fun button(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = cardBg(ctx); setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6))
        }
        val icon = IconView(ctx, 30, false)
        val label = TextView(ctx).apply { textSize = 13f; setTextColor(C.TEXT); gravity = Gravity.CENTER; maxLines = 2 }
        if (card.optBoolean("show_icon", true)) col.addView(icon, LinearLayout.LayoutParams(WRAP, WRAP))
        val showName = card.optBoolean("show_name", true)
        val showState = card.optBoolean("show_state", false)
        if (showName || showState) col.addView(label, LinearLayout.LayoutParams(WRAP, WRAP))
        val iconCfg = card.optString("icon").ifEmpty { null }
        p.bind(id) {
            val st = id?.let { p.state(it) }
            icon.set(iconCfg ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:gesture-tap",
                if (id != null && Ha.isActive(st)) Ha.activeColor(Ha.domain(id), st) else C.TEXT, false)
            val n = card.optString("label").ifEmpty { null } ?: Ha.cardName(card, "name", st, id)
            label.text = listOfNotNull(if (showName) n else null, if (showState && id != null) Ha.stateText(id, st) else null).joinToString("\n")
        }
        val defTap = if (id != null && Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else if (id != null) "more-info" else "none"
        attachActions(col, p, card, id, defTap, defHold = if (id != null) "more-info" else "none")
        return col
    }

    private fun stack(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val horizontal = card.optString("type") == "horizontal-stack"
        val box = LinearLayout(ctx).apply { orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val cards = card.optJSONArray("cards") ?: return null
        for (i in 0 until cards.length()) {
            val v = cards.optJSONObject(i)?.let { create(it, p) } ?: continue
            val lp = if (horizontal) LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (box.childCount > 0) marginStart = ctx.dpi(8) }
            else LinearLayout.LayoutParams(MATCH, WRAP).apply { if (box.childCount > 0) topMargin = ctx.dpi(8) }
            box.addView(v, lp)
        }
        return if (box.childCount == 0) null else box
    }

    private fun gridCard(card: JSONObject, p: Panel): View? {
        val n = card.optInt("columns", 3).coerceIn(1, 12)
        val g = SectionGrid(p.act, n)
        val cards = card.optJSONArray("cards") ?: return null
        for (i in 0 until cards.length()) {
            val c = cards.optJSONObject(i) ?: continue
            create(c, p)?.let { g.addView(it, SectionGrid.LP(1, 0)) }
        }
        return if (g.childCount == 0) null else g
    }
}
