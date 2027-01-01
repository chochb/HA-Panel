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
class HaDialog(private val ctx: android.app.Activity, title: String, subtitle: String? = null, heightFraction: Float = 0f, subtitleAbove: Boolean = false,
               /** ab 3.4.12a1: Vollbild ohne Rundung (Lokale Steuerung) */ full: Boolean = false) {
    val dialog = Dialog(ctx)
    /** Inhalt (senkrecht); Abstände wie .content der HA-Dialoge selbst setzen. */
    val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val footer = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val footerStart = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START or Gravity.CENTER_VERTICAL }
    private val footerEnd = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    val titleView: TextView
    var subtitleView: TextView? = null
    private lateinit var navView: TextView
    private var navAction: () -> Unit = { dialog.dismiss() }
    var onDismiss: (() -> Unit)? = null
    private val isFull = full

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = if (full) 0f else ctx.dpf(Theme.len("var(--ha-dialog-border-radius, var(--ha-border-radius-3xl))") ?: 24f)
        val bg = Theme.color(arrayOf("ha-dialog-surface-background", "mdc-theme-surface", "card-background-color", "ha-color-surface-default"), C.DIALOG)
        // ab 2.29b8: Tippen neben ein Textfeld schließt die Tastatur
        val root = object : LinearLayout(ctx) {
            override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
                KeyboardOut.onTouch(dialog.window, ev)
                TouchSound.onTouch(this, ev)  // ab 3.3.4b1 (HA-Panel#49): Tippton auch in Dialogen (eigenes Fenster, nicht über MainActivity)
                return false
            }
        }.apply { orientation = LinearLayout.VERTICAL; background = Backdrop.dialogSurface(bg, FloatArray(8) { r }) }
        // Kopf
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.space(2), 0, ctx.space(2), 0) }
        navView = plainIcon("mdi:close") { navAction() } as TextView
        head.addView(navView, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.space(1), ctx.dpi(10), ctx.space(1), ctx.dpi(10)); minimumHeight = ctx.space(12); gravity = Gravity.CENTER_VERTICAL }
        titleView = TextView(ctx).apply {
            text = title; haFont("xl", 20f, "medium"); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setTextColor(Theme.parse("var(--ha-dialog-header-title-color, var(--primary-text-color))") ?: C.TEXT)
            haLine("var(--ha-line-height-condensed)")
        }
        if (subtitle != null) subtitleView = TextView(ctx).apply { text = subtitle; haFont("m", 14f); setTextColor(Theme.parse("var(--ha-dialog-header-subtitle-color, var(--secondary-text-color))") ?: C.DIM) }
        if (subtitleAbove) subtitleView?.let { texts.addView(it) }
        texts.addView(titleView)
        if (!subtitleAbove) subtitleView?.let { texts.addView(it) }
        head.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(actions)
        root.addView(head)
        root.addView(View(ctx).apply { setBackgroundColor(Theme.parse("var(--mdc-dialog-scroll-divider-color, var(--divider-color))") ?: HaUi.alpha(C.TEXT, 0.12f)) },
            LinearLayout.LayoutParams(MATCH, ctx.dpi(1)))
        val scroll = ScrollView(ctx).apply { addView(content); isVerticalScrollBarEnabled = false }
        root.addView(scroll, if (heightFraction > 0f || full) LinearLayout.LayoutParams(MATCH, 0, 1f) else LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footer.setPadding(ctx.space(6), ctx.space(4), ctx.space(6), ctx.space(6))
        footer.addView(footerStart, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(footerEnd)
        root.addView(footer)
        footer.visibility = View.GONE
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val dm = ctx.resources.displayMetrics
        val w = (dm.widthPixels * 0.94).toInt().coerceAtMost(ctx.dpi(560))
        if (full) dialog.window?.apply {
            setLayout(MATCH, MATCH)
            // wie MoreInfo (2.52b3): Vollbild der App behalten – beim Zeigen nicht fokussierbar, Leisten-Flags übernehmen
            addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            @Suppress("DEPRECATION")
            ctx.window?.decorView?.systemUiVisibility?.let { decorView.systemUiVisibility = it }
        }
        else dialog.window?.setLayout(w, if (heightFraction > 0f) (dm.heightPixels * heightFraction).toInt() else LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    /** ha-icon-button: 48 × 48, Symbol 24, durchsichtig mit runder Welle. */
    fun plainIcon(icon: String, color: Int = C.TEXT, onClick: () -> Unit): View = TextView(ctx).apply {
        typeface = Mdi.typeface; text = Mdi.glyph(icon); setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f); setTextColor(color)
        gravity = Gravity.CENTER; includeFontPadding = false; isClickable = true
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), null,
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        setOnClickListener { onClick() }
    }

    /** slot navigationIcon: back = Zurück-Pfeil mit eigener Aktion, sonst Schließen. */
    fun navigation(back: Boolean, onBack: () -> Unit = {}) {
        navView.text = Mdi.glyph(if (back) "mdi:arrow-left" else "mdi:close")
        navAction = if (back) onBack else ({ dialog.dismiss() })
    }

    /** Symboltaste in der Kopfzeile (slot headerActionItems). */
    fun headerIcon(icon: String, onClick: () -> Unit) { actions.addView(plainIcon(icon) { onClick() }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48))) }

    /** Taste in der Kopfzeile (ha-button appearance=plain). */
    fun headerAction(text: String, onClick: () -> Unit) { actions.addView(button(text, false, false, onClick), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6)) }) }

    /** Taste im Fuß (ha-dialog-footer): primary = gefüllt, sonst plain; danger = Warnfarbe; start = links (slot secondaryAction). */
    fun footerAction(text: String, primary: Boolean, danger: Boolean = false, start: Boolean = false, onClick: () -> Unit): TextView {
        footer.visibility = View.VISIBLE
        val b = button(text, primary, danger, onClick)
        if (start) footerStart.addView(b) else footerEnd.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.space(3) })
        return b
    }

    /** ha-button: Höhe --ha-button-height (40), Radius --ha-button-border-radius (Pille), Innenabstand space-4, Schrift m medium. */
    fun button(text: String, filled: Boolean, danger: Boolean = false, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text; haFont("m", 14f, "var(--ha-font-weight-action, var(--ha-font-weight-medium))"); gravity = Gravity.CENTER
        val h = ctx.dpf(Theme.len("var(--ha-button-height, 40px)") ?: 40f)
        minHeight = h.toInt(); setPadding(ctx.space(4), 0, ctx.space(4), 0)
        val rad = ctx.dpf(Theme.len("var(--ha-button-border-radius, var(--ha-border-radius-pill))", h / ctx.resources.displayMetrics.density) ?: 20f).coerceAtMost(h / 2)
        val v = if (danger) "danger" else "primary"
        val base = if (danger) Theme.parse("var(--error-color)") ?: 0xFFDB4437.toInt() else C.PRIMARY
        val fill = if (filled) Theme.parse("var(--ha-color-fill-$v-loud-resting)") ?: base else Color.TRANSPARENT
        setTextColor(if (filled) Theme.parse("var(--ha-color-on-$v-loud, #ffffff)") ?: Color.WHITE
            else Theme.parse("var(--ha-color-on-$v-normal)") ?: base)
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)),
            GradientDrawable().apply { setColor(fill); cornerRadius = rad }, GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = rad })
        setOnClickListener { onClick() }
    }

    /** Fließtext im Inhalt (dialog-box: m, Sekundär-/Primärtext). */
    fun text(t: String): TextView = TextView(ctx).apply { text = t; haFont("m", 14f); setTextColor(C.TEXT); haLine("var(--ha-line-height-normal)") }

    /** Eingabefeld wie ha-textfield (gefüllt, Unterstrich in Primärfarbe beim Fokus). */
    fun field(hint: String? = null): android.widget.EditText = fieldOf(ctx, hint)



    fun show() {
        val unscrim = Backdrop.scrim(ctx, Theme.parse("var(--mdc-dialog-scrim-color, rgba(0, 0, 0, 0.32))"),
            "var(--ha-dialog-scrim-backdrop-filter, var(--dialog-backdrop-filter, none))")
        dialog.setOnDismissListener { unscrim(); onDismiss?.invoke() }
        dialog.show()
        if (isFull) dialog.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }

    fun dismiss() = dialog.dismiss()

    companion object {
        /** Eingabefeld wie ha-textfield (gefüllt, Unterstrich in Primärfarbe beim Fokus) – auch außerhalb von Dialogen. */
        fun fieldOf(ctx: android.content.Context, hint: String? = null): android.widget.EditText = android.widget.EditText(ctx).apply {
            this.hint = hint; setTextColor(C.TEXT); setHintTextColor(C.DIM); haFont("l", 16f)
            setPadding(ctx.space(4), ctx.space(3), ctx.space(4), ctx.space(3))
            val r = ctx.dpf(Theme.len("var(--ha-border-radius-sm)") ?: 4f)
            fun bg(line: Int, w: Int) = android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable().apply { setColor(Theme.parse("var(--input-fill-color, var(--mdc-text-field-fill-color))") ?: HaUi.alpha(C.TEXT, 0.06f)); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) },
                android.graphics.drawable.ColorDrawable(line))).apply { setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL); setLayerHeight(1, ctx.dpi(w)) }
            val idle = bg(Theme.parse("var(--input-idle-line-color, var(--secondary-text-color))") ?: C.DIM, 1)
            val focus = bg(C.PRIMARY, 2)
            background = idle
            setOnFocusChangeListener { _, f -> background = if (f) focus else idle; Dictate.focus(this, f) }  // ab 2.29: Spracheingabe
            // ab 2.29b8: „Fertig“ schließt die Tastatur (Aufrufer können einen eigenen Listener setzen)
            imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { v, id, _ -> KeyboardOut.done(v as android.widget.EditText, id) }
        }

        /** dialog-box (Bestätigung): Titel, Text, Abbrechen + Bestätigen (danger = Warnfarbe); dismissText = eigene Abbrechen-Beschriftung. */
        fun confirm(act: android.app.Activity, title: String?, text: String, confirmText: String, danger: Boolean = false, dismissText: String? = null, onConfirm: () -> Unit) {
            val d = HaDialog(act, title ?: "")
            d.content.setPadding(act.space(6), act.space(4), act.space(6), 0)
            d.content.addView(d.text(text))
            d.footerAction(dismissText ?: I18n.s(R.string.cancel), false) { d.dismiss() }
            d.footerAction(confirmText, true, danger) { d.dismiss(); onConfirm() }
            d.show()
        }
    }
}
