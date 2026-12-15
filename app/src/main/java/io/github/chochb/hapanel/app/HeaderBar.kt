package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kopfzeile wie hui-root im HA-Frontend (2026.11), schmale Darstellung:
 * Höhe --header-height (56), Rand 4; links Zurück (nur Unteransicht), dann Reiter der Ansichten
 * (bei mehr als einer Hauptansicht) oder Titel (Unteransicht: deren Titel; sonst Titel der ersten Ansicht bzw. des
 * Dashboards, 20/400, Abstand 8). Reiter: Symbol (icon), Symbol und Titel (show_icon_and_title)
 * oder Titel; Unteransichten und für den Benutzer ausgeblendete Ansichten nur, wenn sie gerade offen sind.
 *
 * Farben und Rand aus dem HA-Grundtheme ([Theme.base]): HA wendet das Theme einer Ansicht nicht auf die Kopfzeile an
 * (HA-Vergleich 21.11.2026: Liquid Glass am Dashboard, Kopfzeile #1c1c1c wie Standard dunkel).
 * Menü und Überlauf von HA fehlen bewusst (keine Seitenleiste, keine Bearbeitung).
 */
class HeaderBar(
    ctx: Context,
    views: JSONArray,
    current: Int,
    visible: (JSONObject?) -> Boolean,
    dashboardTitle: String?,
    onSelect: (Int) -> Unit,
    onBack: () -> Unit,
    showSettings: Boolean = true,  // ab 3.3.2b6 (#56): Zahnrad nur, wenn die Zugriffsregel die Einstellungen zulässt
) : FrameLayout(ctx) {

    private val fg = Theme.baseColor("app-header-text-color") ?: Color.WHITE
    private val bg = Theme.baseColor("app-header-background-color") ?: Color.rgb(0x1c, 0x1c, 0x1c)
    private val bar = Theme.baseColor("app-header-selection-bar-color") ?: fg
    private val linePaint = Paint().apply { style = Paint.Style.FILL }
    private val lineW: Float

    /** --bar-box-shadow (Grundtheme), wie hui-root nur bei gescrollter Seite (`:host([scrolled]) .header`). */
    private val barShadow: List<Shadows.Shadow> = Theme.base { Shadows.parse(Theme.raw("bar-box-shadow")) }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowRect = android.graphics.RectF()
    private val shadowPath = android.graphics.Path()

    /** Seite gescrollt: Schatten/Tönung der Kopfzeile an. */
    var scrolled = false
        set(v) { if (field != v) { field = v; invalidate(); outerView?.invalidate() } }

    /** Außenschatten unter der Kopfzeile (eigene Ebene darunter, weil Android außerhalb der View-Grenzen nicht zeichnet). */
    private var outerView: View? = null

    /** Ebene für den Außenschatten; vor der Kopfzeile in denselben Rahmen legen (Höhe: Kopfzeile + [shadowExtraDp]). */
    fun shadowLayer(): View? {
        if (barShadow.none { !it.inset }) return null
        val d = resources.displayMetrics.density
        return object : View(context) {
            override fun onDraw(c: Canvas) {
                if (!scrolled || this@HeaderBar.height <= 0) return
                shadowRect.set(0f, 0f, width.toFloat(), this@HeaderBar.height.toFloat())
                shadowPath.reset(); shadowPath.addRect(shadowRect, android.graphics.Path.Direction.CW)
                Shadows.drawOuter(c, shadowRect, 0f, barShadow, d, shadowPaint, shadowPath)
            }
        }.also { outerView = it }
    }

    /** Raum unter der Kopfzeile für den Außenschatten (dp). */
    fun shadowExtraDp(): Float = barShadow.filter { !it.inset }.maxOfOrNull { maxOf(it.y, 0f) + it.blur * 1.5f + maxOf(it.spread, 0f) + 1f } ?: 0f

    init {
        setWillNotDraw(false)
        setBackgroundColor(bg)
        // --app-header-border-bottom, Standard „1px solid var(--divider-color)“
        val border = Theme.base { Theme.raw("app-header-border-bottom")?.let { Theme.expand(it, 0) } }?.trim().orEmpty()
        val m = Regex("^([\\d.]+)px\\s+solid\\s+(.+)$").find(border)
        lineW = m?.groupValues?.get(1)?.toFloatOrNull()?.let { ctx.dpf(it) } ?: 0f
        linePaint.color = m?.groupValues?.get(2)?.let { Theme.parse(it) } ?: Color.TRANSPARENT

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0)
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val cur = views.optJSONObject(current) ?: JSONObject()
        val sub = cur.optBoolean("subview")
        val temp = (ctx as? MainActivity)?.tempDashboard != null
        // Menü und Überlauf hat die App nicht (Entscheidung Maintainer, 21.11.2026); Zurück nur in Unteransichten
        if (sub || temp) row.addView(button(ctx, "mdi:arrow-left", onBack), LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        val tabViews = (0 until views.length()).filter { views.optJSONObject(it)?.optBoolean("subview") != true }
        when {
            sub -> row.addView(title(ctx, cur.optString("title")), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(8) })
            tabViews.size > 1 -> {
                val tabs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                // ab 1.72: Reiter der Einstellungsseite (Zahnrad) vor der ersten Ansicht, wie ihre Lage beim Wischen
                val onSettings = current == SETTINGS_INDEX
                if (showSettings || onSettings) tabs.addView(tab(ctx, JSONObject().put("icon", "mdi:cog").put("title", I18n.s(R.string.settings_settings)), onSettings) { if (!onSettings) onSelect(SETTINGS_INDEX) },
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
                for (i in 0 until views.length()) {
                    val v = views.optJSONObject(i) ?: continue
                    val isCur = i == current
                    if (!isCur && (v.optBoolean("subview") || !visible(v))) continue
                    tabs.addView(tab(ctx, v, isCur) { if (!isCur) onSelect(i) }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
                }
                val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(tabs, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)) }
                row.addView(scroll, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
                // aktiven Reiter sichtbar machen
                scroll.post { (0 until tabs.childCount).map { tabs.getChildAt(it) }.firstOrNull { it.tag == "active" }?.let { a ->
                    if (a.right > scroll.width) scroll.scrollTo(a.right - scroll.width, 0) } }
            }
            else -> {
                val onSettings = current == SETTINGS_INDEX
                row.addView(title(ctx, if (onSettings) I18n.s(R.string.settings_settings) else views.optJSONObject(0)?.optString("title")?.ifEmpty { null } ?: dashboardTitle ?: "Home Assistant"),
                    LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(8) })
                if (showSettings || onSettings) row.addView(button(ctx, if (onSettings) "mdi:view-dashboard" else "mdi:cog") { onSelect(if (onSettings) 0 else SETTINGS_INDEX) },
                    LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
            }
        }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (scrolled && barShadow.any { it.inset }) {
            shadowRect.set(0f, 0f, width.toFloat(), height.toFloat())
            shadowPath.reset(); shadowPath.addRect(shadowRect, android.graphics.Path.Direction.CW)
            Shadows.drawInset(c, shadowRect, 0f, barShadow, resources.displayMetrics.density, shadowPaint, shadowPath)
        }
        if (lineW > 0f) c.drawRect(0f, height - lineW, width.toFloat(), height.toFloat(), linePaint)
    }

    private fun button(ctx: Context, icon: String, onClick: (() -> Unit)?): View = IconView(ctx, 24, false).apply {
        set(icon, fg, false)
        if (onClick != null) { isClickable = true; setOnClickListener { onClick() } }
    }

    private fun title(ctx: Context, t: String): TextView = TextView(ctx).apply {
        text = t; setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, Theme.fs("var(--ha-font-size-xl, 20px)", 20f))
        typeface = Theme.typeface(400)
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }

    /** Reiter wie ha-tab-group-tab: Abstand 16, Schrift 14/500, aktiv Textfarbe mit Strich 2 unten, sonst 80 %. */
    private fun tab(ctx: Context, v: JSONObject, active: Boolean, onClick: () -> Unit): View {
        val icon = v.optString("icon").ifEmpty { null }
        val t = v.optString("title").ifEmpty { null }
        val both = icon != null && t != null && v.optBoolean("show_icon_and_title")
        val col = if (active) fg else (fg and 0x00FFFFFF) or (0xCC shl 24)
        val box = object : LinearLayout(ctx) {
            override fun dispatchDraw(c: Canvas) {
                super.dispatchDraw(c)
                if (active) { val p = Paint().apply { color = bar }; c.drawRect(0f, height - ctx.dpf(2f), width.toFloat(), height.toFloat(), p) }
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(ctx.dpi(16), 0, ctx.dpi(16), 0)
            setWillNotDraw(false)
            isClickable = true; setOnClickListener { onClick() }
            tag = if (active) "active" else null
        }
        if (icon != null) box.addView(IconView(ctx, 24, false).apply { set(icon, col, false) })
        if (icon == null || both) box.addView(TextView(ctx).apply {
            text = t ?: "Unbenannte Ansicht"; setTextColor(col)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); typeface = Theme.typeface(500); maxLines = 1
        }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { if (both) marginStart = ctx.dpi(8) })
        return box
    }

    companion object {
        /** Kopfzeile zeigen: Schalter „Titelleiste“ der Integration an und Dashboard ohne kiosk_mode.hide_header. */
        fun wanted(cfg: JSONObject, enabled: Boolean): Boolean =
            enabled && cfg.optJSONObject("kiosk_mode")?.optBoolean("hide_header") != true

        fun heightDp(): Float = Theme.base { Theme.len("var(--header-height, 56px)") } ?: 56f
    }
}
