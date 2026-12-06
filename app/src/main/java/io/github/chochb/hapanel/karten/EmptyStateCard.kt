package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * ab 2.35b10: hui-empty-state-card (HA-Übersicht, leere Bereiche): Symbol, Titel und Text mittig; `content_only` ohne
 * Kartenhintergrund. Die Knöpfe („Gerät hinzufügen“ …) öffnen in HA Einstellungsdialoge und entfallen am Display.
 */
object EmptyStateCardType : CardType {
    override val types = setOf("empty-state")
    override val specs = mapOf("empty-state" to """{"keys": ["icon", "title", "content", "content_only", "grid_options"],
        "superfluous": ["buttons"]}""")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(ctx.dpi(16), ctx.dpi(24), ctx.dpi(16), ctx.dpi(24))
            if (!card.optBoolean("content_only")) background = cardBg(ctx)
        }
        card.optString("icon").ifEmpty { null }?.let { ic ->
            root.addView(IconView(ctx, 48, false).apply { set(ic, C.DIM) }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)).apply { bottomMargin = ctx.dpi(12) })
        }
        card.optString("title").ifEmpty { null }?.let { t ->
            root.addView(TextView(ctx).apply { text = t; setTextColor(C.TEXT); textSize = 18f; gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD) })
        }
        card.optString("content").ifEmpty { null }?.let { t ->
            root.addView(TextView(ctx).apply { text = t; setTextColor(C.DIM); textSize = 14f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(6), 0, 0) })
        }
        return root
    }
}
