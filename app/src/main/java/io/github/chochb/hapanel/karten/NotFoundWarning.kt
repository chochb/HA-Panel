package io.github.chochb.hapanel

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * ab 3.3.6b5 (HA-Panel#69): Hinweis „Entität nicht gefunden“ wie hui-warning/hui-error-card (severity warning):
 * Warnfarbe 12 % als Fläche, mdi:alert-outline in Warnfarbe, Text fett, Innenabstand 16. Karten und Zeilen
 * wechseln dorthin, sobald HA die Entität nicht kennt, und zurück, wenn sie auftaucht.
 */
object NotFoundWarning {
    fun view(ctx: android.content.Context, row: Boolean): View {
        val warn = Theme.color("warning-color", 0xFFFFA600.toInt())
        val r = ctx.dpf(Theme.len("var(--ha-card-border-radius, var(--ha-border-radius-lg))") ?: 12f)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16))
            val base = if (row) GradientDrawable().apply { setColor(0); cornerRadius = r } else cardBg(ctx)
            background = LayerDrawable(arrayOf(base, GradientDrawable().apply { setColor(HaUi.alpha(warn, 0.12f)); cornerRadius = r }))
            addView(IconView(ctx, 24, false).apply { set("mdi:alert-outline", warn, false) }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.space(2) })
            addView(TextView(ctx).apply {
                text = I18n.s(R.string.unavail_not_found_title); haFont("m", 14f); setTextColor(C.TEXT)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    /** Karte/Zeile v mit dem Hinweis umschließen; ohne Entität unverändert. */
    fun wrap(v: View, id: String?, p: Panel, row: Boolean): View {
        // Zustand schon da: HA kennt die Entität, Karte bleibt unverändert (keine zusätzliche Hülle)
        if (id.isNullOrEmpty() || id.contains("{") || p.state(id) != null) return v
        val box = FrameLayout(p.act)
        val w = view(p.act, row)
        box.addView(v, FrameLayout.LayoutParams(-1, -1))
        box.addView(w, FrameLayout.LayoutParams(-1, if (row) -2 else -1))
        p.bind(id) {
            val miss = p.missing(id)
            w.visibility = if (miss) View.VISIBLE else View.GONE
            v.visibility = if (miss) View.INVISIBLE else View.VISIBLE
        }
        return box
    }
}
