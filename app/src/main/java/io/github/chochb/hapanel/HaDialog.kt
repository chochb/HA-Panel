package io.github.chochb.hapanel

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Dialog im HA-Standardstil (ha-dialog mit ha-dialog-header / ha-dialog-footer), über Theme-Variablen:
 * Fläche --ha-dialog-surface-background mit Glas, Radius --ha-dialog-border-radius, Abdunklung wie ha-dialog,
 * Kopf mit Schließen, Titel (xl, medium, --ha-dialog-header-title-color), Aktionen rechts, Trennlinie
 * (--mdc-dialog-scroll-divider-color); Inhalt scrollbar; Fuß mit ha-button (plain / gefüllt, Höhe
 * --ha-button-height, Radius --ha-button-border-radius). Vorlage für alle eigenen Dialoge der App.
 */
class HaDialog(private val p: Panel, title: String, subtitle: String? = null, heightFraction: Float = 0f) {
    private val ctx = p.act
    val dialog = Dialog(ctx)
    /** Inhalt (senkrecht); Abstände wie .content der HA-Dialoge selbst setzen. */
    val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val footer = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    val titleView: TextView
    var onDismiss: (() -> Unit)? = null

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = ctx.dpf(Theme.len("var(--ha-dialog-border-radius, var(--ha-border-radius-3xl))") ?: 24f)
        val bg = Theme.color(arrayOf("ha-dialog-surface-background", "mdc-theme-surface", "card-background-color", "ha-color-surface-default"), C.DIALOG)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = Backdrop.dialogSurface(bg, FloatArray(8) { r }) }
        // Kopf
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.space(2), 0, ctx.space(2), 0) }
        head.addView(iconButton(ctx, "mdi:close") { dialog.dismiss() }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.space(1), ctx.dpi(10), ctx.space(1), ctx.dpi(10)); minimumHeight = ctx.space(12); gravity = Gravity.CENTER_VERTICAL }
        titleView = TextView(ctx).apply {
            text = title; haFont("xl", 20f, "medium"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setTextColor(Theme.parse("var(--ha-dialog-header-title-color, var(--primary-text-color))") ?: C.TEXT)
            haLine("var(--ha-line-height-condensed)")
        }
        texts.addView(titleView)
        if (subtitle != null) texts.addView(TextView(ctx).apply { text = subtitle; haFont("m", 14f); setTextColor(Theme.parse("var(--ha-dialog-header-subtitle-color, var(--secondary-text-color))") ?: C.DIM) })
        head.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(actions)
        root.addView(head)
        root.addView(View(ctx).apply { setBackgroundColor(Theme.parse("var(--mdc-dialog-scroll-divider-color, var(--divider-color))") ?: HaUi.alpha(C.TEXT, 0.12f)) },
            LinearLayout.LayoutParams(MATCH, ctx.dpi(1)))
        val scroll = ScrollView(ctx).apply { addView(content); isVerticalScrollBarEnabled = false }
        root.addView(scroll, if (heightFraction > 0f) LinearLayout.LayoutParams(MATCH, 0, 1f) else LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footer.setPadding(ctx.space(6), ctx.space(4), ctx.space(6), ctx.space(6))
        root.addView(footer)
        footer.visibility = View.GONE
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val dm = ctx.resources.displayMetrics
        val w = (dm.widthPixels * 0.94).toInt().coerceAtMost(ctx.dpi(560))
        dialog.window?.setLayout(w, if (heightFraction > 0f) (dm.heightPixels * heightFraction).toInt() else LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    /** Taste in der Kopfzeile (ha-button appearance=plain). */
    fun headerAction(text: String, onClick: () -> Unit) { actions.addView(button(text, false, onClick), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6)) }) }

    /** Taste im Fuß: primary = gefüllt (Primärfarbe), sonst plain. */
    fun footerAction(text: String, primary: Boolean, onClick: () -> Unit) {
        footer.visibility = View.VISIBLE
        footer.addView(button(text, primary, onClick), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.space(3) })
    }

    /** ha-button: Höhe --ha-button-height (40), Radius --ha-button-border-radius (Pille), Innenabstand space-4, Schrift m medium. */
    fun button(text: String, filled: Boolean, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text; haFont("m", 14f, "var(--ha-font-weight-action, var(--ha-font-weight-medium))"); gravity = Gravity.CENTER
        val h = ctx.dpf(Theme.len("var(--ha-button-height, 40px)") ?: 40f)
        minHeight = h.toInt(); setPadding(ctx.space(4), 0, ctx.space(4), 0)
        val rad = ctx.dpf(Theme.len("var(--ha-button-border-radius, var(--ha-border-radius-pill))", h / ctx.resources.displayMetrics.density) ?: 20f).coerceAtMost(h / 2)
        val fill = if (filled) Theme.parse("var(--ha-color-fill-primary-loud-resting, var(--primary-color))") ?: C.PRIMARY else Color.TRANSPARENT
        setTextColor(if (filled) Theme.parse("var(--ha-color-on-primary-loud, #ffffff)") ?: Color.WHITE
            else Theme.parse("var(--ha-color-on-primary-normal, var(--primary-color))") ?: C.PRIMARY)
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)),
            GradientDrawable().apply { setColor(fill); cornerRadius = rad }, GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = rad })
        setOnClickListener { onClick() }
    }

    fun show() {
        val unscrim = Backdrop.scrim(ctx, Theme.parse("var(--mdc-dialog-scrim-color, rgba(0, 0, 0, 0.32))"),
            "var(--ha-dialog-scrim-backdrop-filter, var(--dialog-backdrop-filter, none))")
        dialog.setOnDismissListener { unscrim(); onDismiss?.invoke() }
        dialog.show()
    }

    fun dismiss() = dialog.dismiss()
}
