package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-search-card (src/m3-search-card.ts): M3-Suchleiste (56 hoch, Pille 28), Lupe vorn, Platzhalter; Tipp öffnet die
 * Schnellsuche (Entitäten, mode command → Geräte-Suche der App). tap_action ersetzt das. Assist-Knopf nur, wo erreichbar
 * (in der App ohne Assist-Dialog: entfällt). Drücken: Radius 28 → 16.
 */
object M3SearchCard : CardType {
    override val types = setOf("custom:m3-search-card")
    override val specs = mapOf("custom:m3-search-card" to """{"keys": ["accent_color", "animation", "assist_icon", "card_background", "card_version", "corners", "glass_background", "icon", "label", "mode", "placeholder", "radius", "secondary_text_color", "show_assist", "tap_action", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 1)
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 1)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card, 28f, 0, 0)
        val accent = M3.color(card.opt("accent_color"))
        val cmd = card.optString("mode") == "command"
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), 0, ctx.dpi(16), 0) }
        row.addView(IconView(ctx, 24, false).apply { set(M3.str(card, "icon") ?: "mdi:magnify", accent ?: C.TEXT, false); alpha = if (accent != null) 1f else 0.8f })
        val ph = M3.str(card, "placeholder") ?: M3.str(card, "label") ?: M3.t(ctx, if (cmd) "search_placeholder_command" else "search_placeholder")
        row.addView(M3.text(ctx, 16f, 400, M3.color(card.opt("secondary_text_color")) ?: C.TEXT).apply { text = ph; alpha = 0.7f },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(16) })
        f.addView(row, LinearLayout.LayoutParams(-1, ctx.dpi(56)))
        f.setOnClickListener {
            val ta = card.optJSONObject("tap_action")
            if (ta != null) M3.run(p, ta, null, card = card) else QuickBar.show(p, if (cmd) "device" else "entity")
        }
        if (card.optString("animation") != "off") f.setOnTouchListener { _, e ->
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> f.setCorner(ctx.dpf(16f)); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> f.setCorner(ctx.dpf(28f)) }; false }
        return f
    }
}
