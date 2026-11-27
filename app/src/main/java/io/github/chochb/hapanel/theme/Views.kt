package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.TextView
import android.util.TypedValue
import java.util.Locale

/** Grundfarben der App aus dem HA-Theme (Theme.kt); die Zahlen sind nur Ersatz (HA-Standard dunkel). */
object C {
    /** Grundfarbe der Seite; Bild/Verlauf aus lovelace-background zeichnet Backdrop darüber. */
    val BG: Int get() = Theme.color("primary-background-color", 0xFF111111.toInt())
    val TILE: Int get() = Theme.color(arrayOf("ha-card-background", "card-background-color"), 0xFF1C1C1C.toInt())
    const val TILE_ON = 0xFF3A3220.toInt()
    /** Nur noch Vorgabe fuer Ha.activeColor und Slider (wird vom Aufrufer gesetzt). */
    const val ACCENT = 0xFFFFB300.toInt()
    val TEXT: Int get() = Theme.color("primary-text-color", 0xFFE1E1E1.toInt())
    val DIM: Int get() = Theme.color("secondary-text-color", 0xFF9B9B9B.toInt())
    val PRIMARY: Int get() = Theme.color("primary-color", 0xFF009AC7.toInt())
    val DISABLED: Int get() = Theme.color("disabled-color", 0xFF464646.toInt())
    val WARNING: Int get() = Theme.color("warning-color", 0xFFFFA600.toInt())
    const val HEAT = 0xFFFF7043.toInt()
    /** Neutrale Bedienflaeche wie ha-control-button: disabled-color mit 20 % ueber der Karte. */
    val BTN: Int get() = over(TILE, DISABLED, 0.2f)
    /** Gedrueckt: Ripple wie HA (Textfarbe 12 %). */
    val BTN_ACTIVE: Int get() = over(BTN, TEXT, 0.12f)
    val PRESSED: Int get() = over(TILE, TEXT, 0.12f)
    /** Dialoge und Pop-ups (mdc-theme-surface). */
    val DIALOG: Int get() = Theme.color(arrayOf("ha-dialog-surface-background", "mdc-theme-surface", "card-background-color"), 0xFF1C1C1C.toInt())
}

/** Farbe top mit Deckkraft a (zusaetzlich zu ihrem eigenen Alpha) ueber base legen (source-over, auch bei durchscheinendem base). */
fun over(base: Int, top: Int, a: Float): Int {
    val ta = Color.alpha(top) / 255f * a
    val ba = Color.alpha(base) / 255f
    val oa = ta + ba * (1 - ta)
    if (oa <= 0f) return Color.TRANSPARENT
    fun ch(b: Int, t: Int) = ((t * ta + b * ba * (1 - ta)) / oa + 0.5f).toInt().coerceIn(0, 255)
    return Color.argb((oa * 255 + 0.5f).toInt(), ch(Color.red(base), Color.red(top)), ch(Color.green(base), Color.green(top)), ch(Color.blue(base), Color.blue(top)))
}

const val MATCH = -1
const val WRAP = -2

typealias ClientRef = () -> HaClient?

fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Int): Int = (v * resources.displayMetrics.density).toInt()
/** HA-Abstand `--ha-space-<n>` in Pixeln (Theme kann ihn ändern). */
fun Context.space(n: Int): Int = (Theme.space(n) * resources.displayMetrics.density).toInt()

fun roundBg(color: Int, radius: Float): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = radius }

fun pressBg(ctx: Context, normal: Int, pressed: Int, radiusDp: Float = 12f): StateListDrawable {
    val r = ctx.dpf(radiusDp)
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundBg(pressed, r))
        addState(intArrayOf(), roundBg(normal, r))
    }
}

fun makeButton(ctx: Context, label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
    text = label
    textSize = 20f
    setTextColor(C.TEXT)
    gravity = Gravity.CENTER
    background = pressBg(ctx, C.BTN, C.BTN_ACTIVE)
    minWidth = ctx.dpi(60)
    minHeight = ctx.dpi(56)
    setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
    isClickable = true
    setOnClickListener { onClick() }
}

fun fmt1(v: Double): String = String.format(I18n.locale, "%.1f", v)


/** Schrift wie im HA-Frontend: Größe (Token wie `m` oder CSS-Kette) und optional Stärke – jedes Theme kann andocken. */
fun TextView.haFont(size: String, def: Float, weight: String? = null, defWeight: Int = 400) {
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, Theme.fs(size, def))
    if (weight != null) typeface = Theme.typeface(Theme.fw(weight, defWeight))
}


/**
 * Zeilenhöhe wie CSS line-height (z. B. `var(--ha-line-height-condensed)`), nach haFont aufrufen.
 * Einzeilig: der Zuschlag (Zeilenhöhe − Schrifthöhe) kommt je zur Hälfte oben und unten dazu (wie CSS);
 * mehrzeilig: als Zeilenabstand. Kleinere Zeilenhöhen als die Schrift werden nicht gestaucht.
 */
fun TextView.haLine(expr: String) {
    val dm = resources.displayMetrics
    val lh = Theme.lineHeight(expr, textSize / dm.density) ?: return
    includeFontPadding = false
    val fm = paint.fontMetrics
    val extra = lh * dm.density - (fm.descent - fm.ascent)
    if (extra <= 0f) return
    if (maxLines == 1) {
        val half = (extra / 2f).toInt()
        setPadding(paddingLeft, paddingTop + half, paddingRight, paddingBottom + (extra - half).toInt())
    } else setLineSpacing(extra, 1f)
}
