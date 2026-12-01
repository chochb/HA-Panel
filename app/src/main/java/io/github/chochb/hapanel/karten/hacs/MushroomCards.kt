package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.roundToInt

/** custom:mushroom-empty-card: leerer Platzhalter; rendert nichts, belegt aber wie getGridOptions 6 Spalten × 1 Zeile. */
object MushroomEmptyCard : CardType {
    override val types = setOf("custom:mushroom-empty-card")
    override val specs = mapOf("custom:mushroom-empty-card" to """{"keys": []}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, 1)
    override fun create(card: JSONObject, p: Panel): View? = View(p.act).apply { minimumHeight = 0 }
}

/**
 * custom:mushroom-chips-card (Mushroom, /config/www/community/lovelace-mushroom): Reihe von Chips ohne Kartenrahmen.
 * Chip: Höhe 36 (--chip-height), Radius 19, Rand 1 (ha-card-border), Fläche ha-card-background, Innenabstand 0 9,
 * Symbol 18 (0.5em), Text 10.8 fett (0.3em), Abstand 5.4 (0.15em); Chips mit 8 Abstand, umbrechend, alignment.
 */
object MushroomChipsCard : CardType {
    override val types = setOf("custom:mushroom-chips-card")

    private const val ACT = "\"tap_action\", \"hold_action\", \"double_tap_action\""

    override val specs = mapOf(
        "custom:mushroom-chips-card" to """
            {
              "keys": ["chips", "alignment"],
              "values": {"alignment": {"allowed": ["start", "end", "center", "justify"]}},
              "badges": {
                "keys": ["chips"],
                "types": {
                  "action": {"keys": ["icon", "icon_color", $ACT]},
                  "back": {"keys": ["icon", "icon_color", $ACT]},
                  "entity": {"keys": ["entity", "name", "icon", "icon_color", "content_info", "use_entity_picture", $ACT]},
                  "light": {"keys": ["entity", "name", "icon", "content_info", "use_light_color", $ACT]},
                  "alarm-control-panel": {"keys": ["entity", "name", "icon", "icon_color", "content_info", $ACT]},
                  "template": {"keys": ["entity", "icon", "icon_color", "content", "picture", "entity_id", $ACT]},
                  "weather": {"keys": ["entity", "show_conditions", "show_temperature", $ACT]},
                  "spacer": {"keys": []},
                  "menu": {"keys": ["icon"], "partial": {"tap": {"en": "No sidebar on the display", "de": "Keine Seitenleiste am Display"}}},
                  "quickbar": {"keys": ["icon", "mode"], "partial": {"mode": {"en": "Command mode searches entities on the display", "de": "Befehle: am Display Suche nach Entitäten"}}},
                  "conditional": {"keys": ["chip", "conditions"]}
                }
              }
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val chips = card.optJSONArray("chips") ?: return null
        val row = ChipRow(ctx, card.optString("alignment", "start"))
        for (i in 0 until chips.length()) chips.optJSONObject(i)?.let { c -> chip(c, p)?.let { row.addView(it) } }
        return row
    }

    private fun chip(c: JSONObject, p: Panel): View? {
        val ctx = p.act
        when (c.optString("type")) {
            "spacer" -> return View(ctx).apply { tag = SPACER }
            "conditional" -> {
                val inner = c.optJSONObject("chip") ?: return null
                val v = chip(inner, p) ?: return null
                p.visibility(v, c.optJSONArray("conditions"), inner.optString("entity").ifEmpty { null })
                return v
            }
        }
        val type = c.optString("type")
        val id = c.optString("entity").ifEmpty { null }
        val hDp = chipHeight()
        val h = ctx.dpf(hDp).roundToInt()
        val padH = Theme.splitTop(Theme.expand("var(--mush-chip-padding, 0 0.25em)", 0).trim(), ' ').filter { it.isNotBlank() }
            .let { it.getOrNull(1) ?: it.getOrNull(0) }?.let { Theme.len(it, 0f, hDp) } ?: (0.25f * hDp)
        val iconDp = (Theme.len("var(--mush-chip-icon-size, 0.5em)", 0f, hDp) ?: (0.5f * hDp)).roundToInt()
        val picDp = hDp - 2f * (Theme.len("var(--mush-chip-avatar-padding, 0.1em)", 0f, hDp) ?: (0.1f * hDp))
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            minimumWidth = h
            setPadding(ctx.dpf(padH).roundToInt(), 0, ctx.dpf(padH).roundToInt(), 0)
            val fill = GradientDrawable().apply {
                cornerRadius = ctx.dpf(Theme.len("var(--mush-chip-border-radius, 19px)", hDp) ?: 19f); setColor(Theme.color(arrayOf("ha-card-background", "card-background-color"), C.TILE))
                setStroke(ctx.dpi(1), Theme.color(arrayOf("ha-card-border-color", "divider-color"), HaUi.alpha(C.DIM, 0.3f)))
            }
            background = RippleDrawable(ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), fill, null)
        }
        val icon = IconView(ctx, iconDp, false)
        val pic = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } } }
        val text = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, Theme.fs("var(--mush-chip-font-size, 0.3em)", 0.3f * hDp, hDp)); setTextColor(C.TEXT)
            typeface = Theme.typeface(Theme.fw("var(--mush-chip-font-weight, bold)", 700)); maxLines = 1
        }
        box.addView(icon, LinearLayout.LayoutParams(ctx.dpi(iconDp), ctx.dpi(iconDp)))
        box.addView(pic, LinearLayout.LayoutParams(ctx.dpf(picDp).roundToInt(), ctx.dpf(picDp).roundToInt()))
        box.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.dpf(0.15f * hDp).roundToInt() })
        fun showText(s: String?) { text.text = s ?: ""; text.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE }
        val named = { n: String? -> n?.ifEmpty { null }?.let { Templates.parseColor(it) } }
        when (type) {
            // menu/quickbar: Symbol wie Mushroom (mdi:menu, mdi:magnify); Seitenleiste/Schnellsuche gibt es am Display nicht
            "menu", "quickbar" -> {
                icon.set(c.optString("icon").ifEmpty { if (type == "menu") "mdi:menu" else "mdi:magnify" }, C.TEXT, false)
                showText(null)
                // ab 2.27 (HP-029): quickbar öffnet eine Suche am Display (mode entity/device; command → Entitäten)
                if (type == "quickbar") box.setOnClickListener { QuickBar.show(p, c.optString("mode", "entity")) }
            }
            "action", "back" -> {
                icon.set(c.optString("icon").ifEmpty { if (type == "back") "mdi:arrow-left" else "mdi:flash" }, named(c.optString("icon_color")) ?: C.TEXT, false)
                showText(null)
                if (type == "back") box.setOnClickListener { p.act.onBackPressed() }
                else attachActions(box, p, c, null, "none", defHold = "none")
            }
            "template" -> {
                var iconName = "mdi:information-outline"; var col = C.TEXT
                icon.set(iconName, col, false); showText(null)
                c.optString("icon").takeIf { it.isNotEmpty() }?.let { Templates.render(p, it, Templates.mushVars(c)) { r -> iconName = r.trim().ifEmpty { iconName }; icon.set(iconName, col, false) } }
                c.optString("icon_color").takeIf { it.isNotEmpty() }?.let { Templates.render(p, it, Templates.mushVars(c)) { r -> col = Templates.parseColor(r.trim()) ?: C.TEXT; icon.set(iconName, col, false) } }
                c.optString("content").takeIf { it.isNotEmpty() }?.let { Templates.render(p, it, Templates.mushVars(c)) { r -> showText(r.trim()) } }
                c.optString("picture").takeIf { it.isNotEmpty() }?.let { Templates.render(p, it, Templates.mushVars(c)) { r ->
                    val u = r.trim(); if (u.isNotEmpty()) { pic.visibility = View.VISIBLE; icon.visibility = View.GONE; Images.load(u, pic, ctx.dpi(58)) } } }
                attachActions(box, p, c, id, if (id != null) "more-info" else "none", defHold = if (id != null) "more-info" else "none")
            }
            "weather" -> {
                p.bind(id) {
                    val st = id?.let { p.state(it) }
                    icon.set(id?.let { Icons.forEntity(it, st) } ?: "mdi:weather-partly-cloudy", C.TEXT, false)
                    val parts = ArrayList<String>()
                    if (c.optBoolean("show_conditions") && id != null) parts += Ha.stateText(id, st)
                    if (c.optBoolean("show_temperature")) st?.attrs?.optDouble("temperature", Double.NaN)?.takeUnless { it.isNaN() }?.let {
                        parts += "${fmt1(it)} ${st.attrs.optString("temperature_unit").ifEmpty { "°C" }}" }
                    showText(parts.joinToString(" / ").ifEmpty { null })
                }
                attachActions(box, p, c, id, "more-info")
            }
            else -> { // entity, light, alarm-control-panel
                p.bind(id) {
                    val st = id?.let { p.state(it) }
                    val active = Ha.isActive(st)
                    val col = when {
                        type == "light" && active && c.optBoolean("use_light_color") -> StateColor.tileColor(id!!, st, null)
                        type != "light" && named(c.optString("icon_color")) != null -> named(c.optString("icon_color"))!!
                        active && id != null -> Ha.activeColor(Ha.domain(id), st)
                        else -> C.TEXT
                    }
                    icon.set(c.optString("icon").ifEmpty { null } ?: id?.let { Icons.forEntity(it, st) } ?: "mdi:help", col, false)
                    val picture = if (c.optBoolean("use_entity_picture")) st?.attrs?.optString("entity_picture")?.ifEmpty { null } else null
                    if (picture != null) { pic.visibility = View.VISIBLE; icon.visibility = View.GONE; Images.load(picture, pic, ctx.dpi(58)) }
                    else { pic.visibility = View.GONE; icon.visibility = View.VISIBLE }
                    val name = c.optString("name").ifEmpty { null } ?: id?.let { Ha.friendly(st, it) }
                    showText(when (c.optString("content_info", "state")) {
                        "none" -> null
                        "name" -> name
                        "last-changed", "last-updated" -> st?.lc?.takeIf { it > 0 }?.let {
                            TodoListCard.relative(java.time.Instant.ofEpochMilli((it * 1000).toLong()).atZone(java.time.ZoneId.systemDefault())) }
                        else -> id?.let { Ha.stateText(it, st) }
                    })
                }
                attachActions(box, p, c, id, if (type == "light") "toggle" else "more-info")
            }
        }
        return box
    }

    private const val SPACER = "spacer"

    /** --chip-height (mushroom): Bezug für die em-Maße des Chips. */
    private fun chipHeight(): Float = Theme.len("var(--mush-chip-height, 36px)") ?: 36f

    /** Umbrechende Reihe (Abstand 8): start/end/center, justify = Zwischenraum verteilt; Spacer-Chips nehmen den Rest. */
    private class ChipRow(ctx: Context, private val align: String) : ViewGroup(ctx) {
        private val gap = ctx.dpf(Theme.len("var(--mush-chip-spacing, 8px)") ?: 8f).roundToInt()
        private val h = ctx.dpf(chipHeight()).roundToInt()
        private val lines = ArrayList<List<View>>()

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            lines.clear()
            var line = ArrayList<View>(); var used = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == GONE) continue
                val cw = if (c.tag == SPACER) 0 else {
                    c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)); c.measuredWidth }
                val need = if (line.isEmpty()) cw else used + gap + cw
                if (line.isNotEmpty() && need > w) { lines += line; line = ArrayList(); used = cw } else used = need
                line += c
            }
            if (line.isNotEmpty()) lines += line
            val total = if (lines.isEmpty()) 0 else lines.size * h + (lines.size - 1) * gap
            setMeasuredDimension(w, total)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            var y = 0
            for (line in lines) {
                val fixed = line.filter { it.tag != SPACER }
                val spacers = line.size - fixed.size
                val content = fixed.sumOf { it.measuredWidth } + gap * (line.size - 1).coerceAtLeast(0)
                val free = (w - content).coerceAtLeast(0)
                var x = when {
                    spacers > 0 -> 0
                    align == "end" -> free
                    align == "center" -> free / 2
                    else -> 0
                }
                val extraGap = if (spacers == 0 && align == "justify" && line.size > 1) free / (line.size - 1) else 0
                for (c in line) {
                    val cw = if (c.tag == SPACER) free / spacers else c.measuredWidth
                    if (c.tag == SPACER) c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
                    c.layout(x, y, x + cw, y + h)
                    x += cw + gap + extraGap
                }
                y += h + gap
            }
        }
    }
}
