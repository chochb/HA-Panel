package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Überschrift (heading) wie `hui-heading-card` (HA 2026.11.1):
 * Inhalt (Symbol 18, Abstand 8, Titel 16 px normal bzw. Untertitel 14 px medium, Pfeil bei tap_action) links,
 * Badges rechts. Farben aus `ha-heading-card-title-color` bzw. `-subtitle-color`.
 */
object HeadingCard : CardType {
    override val types = setOf("heading")
    // hui-heading-card getGridOptions: columns "full", rows "auto", min_columns 3
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(1000, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 0)

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "heading" to """
            {
              "keys": [
                "heading",
                "heading_style",
                "icon",
                "tap_action",
                "badges",
                "entities"
              ],
              "values": {
                "heading_style": {"allowed": ["title", "subtitle"]}
              },
              "superfluous": [
                "hold_action",
                "double_tap_action"
              ],
              "badges": ${HeadingBadges.SPEC}
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? {
        // ab 3.2.1b5 (Card Style Studio, Heading-Stil): `.container { --ha-heading-card-*; justify-content }` und
        // `.content ha-icon { --mdc-icon-size; color }` aus card_mod
        val cm = CardMod.static(card) ?: return heading(card, p, null, null)
        val cont = cm.sub("container")
        val ic = cm.sub("ha-icon", ThemeCss.Host("div", setOf("content")))
        Theme.pushScope(cont.vars)
        try { return heading(card, p, cont.props["justify-content"], ic) } finally { Theme.popScope() }
    }

    private fun heading(card: JSONObject, p: Panel, justify: String?, iconSt: ThemeCss.Style?): View {
        val ctx = p.act
        val title = card.optString("heading_style", "title") != "subtitle"
        val color = if (title) Theme.color(arrayOf("ha-heading-card-title-color", "primary-text-color"), C.TEXT)
        else Theme.color(arrayOf("ha-heading-card-subtitle-color", "secondary-text-color"), C.DIM)
        val tap = card.optJSONObject("tap_action")
        val hasTap = p.actionOf(tap, "none") != "none"

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            // line-height: Titel 1.6 × 16, Untertitel 1.2 × 14
            minimumHeight = Math.round(ctx.dpf(if (title) 25.6f else 16.8f))
        }
        val icColor = (iconSt?.props?.get("color") ?: iconSt?.vars?.get("card-mod-icon-color"))?.let { Theme.parse(Theme.expand(it, 0)) }
        val icSize = (iconSt?.vars?.get("mdc-icon-size"))?.let { Theme.len(it) }?.coerceIn(8f, 200f)
        card.optString("icon").takeIf { it.isNotEmpty() }?.let {
            content.addView(IconView(ctx, 18, false).apply { icSize?.let { s -> setTextSize(TypedValue.COMPLEX_UNIT_DIP, s) }; set(it, icColor ?: color, false) },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.space(2) })
        }
        val text = card.optString("heading")
        if (text.isNotEmpty()) content.addView(TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (title) Theme.fs("var(--ha-heading-card-title-font-size, var(--ha-font-size-l))", 16f) else Theme.fs("var(--ha-heading-card-subtitle-font-size, var(--ha-font-size-m))", 14f))
            setTextColor(color)
            letterSpacing = 0.1f / (if (title) 16f else 14f)
            includeFontPadding = false
            typeface = Theme.typeface(if (title) Theme.fw("var(--ha-heading-card-title-font-weight, var(--ha-font-weight-normal))", 400) else Theme.fw("var(--ha-heading-card-subtitle-font-weight, var(--ha-font-weight-medium))", 500))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            haLine(if (title) "var(--ha-heading-card-title-line-height, var(--ha-line-height-normal))" else "var(--ha-heading-card-subtitle-line-height, var(--ha-line-height-condensed))")
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { width = WRAP })
        if (hasTap) {
            content.addView(IconView(ctx, 18, false).apply { set("mdi:chevron-right", color, false) },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.space(2) })
            // HA: nur tap_action (actionHandler ohne hold/double_tap)
            attachActions(content, p, JSONObject().put("tap_action", tap), null, "none", defHold = "none")
        }
        return HeadingRow(ctx, content, HeadingBadges.row(card, p), when (justify?.trim()) {
            "center" -> Gravity.CENTER_HORIZONTAL
            "flex-end", "end", "right" -> Gravity.END
            else -> Gravity.START
        })
    }

    /**
     * `.container` der Überschrift: Inhalt links (flex 1 0 150px, höchstens so breit wie nötig),
     * Badges rechts (flex 0 auto, schrumpfen), Abstand 8, Innenabstand 0 4, senkrecht mittig, mindestens 24 hoch.
     */
    class HeadingRow(ctx: Context, private val content: View, private val badges: View?, private val align: Int = Gravity.START) : ViewGroup(ctx) {
        private val gap = ctx.space(2)
        private val minContent = ctx.dpi(150)

        init {
            setPadding(ctx.space(1), 0, ctx.space(1), 0)
            minimumHeight = ctx.dpi(24)
            addView(content)
            if (badges != null) addView(badges)
        }

        private fun badgesShown() = badges != null && badges.visibility != View.GONE

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            content.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), unspec)
            var cw = content.measuredWidth
            if (badgesShown()) {
                val b = badges!!
                b.measure(unspec, unspec)
                val bNat = b.measuredWidth
                cw = minOf(cw, maxOf(minOf(minContent, w), w - gap - bNat))
                content.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), unspec)
                val bw = maxOf(0, minOf(bNat, w - gap - cw))
                b.measure(MeasureSpec.makeMeasureSpec(bw, MeasureSpec.EXACTLY), unspec)
            }
            val h = maxOf(content.measuredHeight, if (badgesShown()) badges!!.measuredHeight else 0, suggestedMinimumHeight)
            val hh = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else h
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), hh)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            // ha-card: justify-content flex-end → bei fester Höhe unten, Inhalt und Badges senkrecht mittig zueinander
            val rowH = maxOf(content.measuredHeight, if (badgesShown()) badges!!.measuredHeight else 0, suggestedMinimumHeight)
            val top = (b - t) - rowH
            val ct = top + (rowH - content.measuredHeight) / 2
            // ab 3.2.1b5: justify-content der .container (Card Style Studio „Ausrichtung“); Badges bleiben rechts
            val free = (r - l) - paddingLeft - paddingRight - content.measuredWidth - (if (badgesShown()) badges!!.measuredWidth + gap else 0)
            val cl = paddingLeft + when (align) { Gravity.CENTER_HORIZONTAL -> maxOf(0, free) / 2; Gravity.END -> maxOf(0, free); else -> 0 }
            content.layout(cl, ct, cl + content.measuredWidth, ct + content.measuredHeight)
            if (badgesShown()) {
                val bv = badges!!
                val bt = top + (rowH - bv.measuredHeight) / 2
                val right = (r - l) - paddingRight
                bv.layout(right - bv.measuredWidth, bt, right, bt + bv.measuredHeight)
            }
        }
    }
}
