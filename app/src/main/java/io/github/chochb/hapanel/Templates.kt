package io.github.chochb.hapanel

import kotlin.math.roundToInt
import android.graphics.Color
import android.graphics.Typeface
import android.text.Html
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/** Jinja-Vorlagen (live von HA gerendert), Markdown-Darstellung, card_mod-Hintergrund. */
object Templates {
    /** Liefert das Ergebnis sofort (ohne {{ }}/{% %}) oder per render_template-Abo bei jeder Aenderung. */
    fun render(p: Panel, tpl: String, onResult: (String) -> Unit) {
        if (!tpl.contains("{{") && !tpl.contains("{%")) { onResult(tpl); return }
        val sn = Theme.snapshot()
        p.subscription { c ->
            c.subscribe(JSONObject().put("type", "render_template").put("template", tpl).put("strict", false)) { ev ->
                if (ev.has("result")) Theme.withScopes(sn) { onResult(ev.opt("result")?.let { if (it == JSONObject.NULL) "" else it.toString() } ?: "") }
            }
        }
    }

    private class TypefaceSpan2(private val tf: Typeface) : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { tp.typeface = tf }
        override fun updateMeasureState(tp: TextPaint) { tp.typeface = tf }
    }

    private val ICON_TAG = Regex("<ha-icon[^>]*icon=\\\"([^\\\"]+)\\\"[^>]*>\\s*(</ha-icon>)?")

    /** Einfaches Markdown + HTML (b, i, br) + <ha-icon>. */
    fun markdown(src: String): CharSequence {
        val out = SpannableStringBuilder()
        var last = 0
        for (m in ICON_TAG.findAll(src)) {
            out.append(md(src.substring(last, m.range.first)))
            Mdi.glyph(m.groupValues[1])?.let { g ->
                val s = out.length
                out.append(g)
                out.setSpan(TypefaceSpan2(Mdi.typeface), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                // ha-icon: --mdc-icon-size 24px, unabhängig von der Schriftgröße
                out.setSpan(android.text.style.AbsoluteSizeSpan(24, true), s, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            last = m.range.last + 1
        }
        out.append(md(src.substring(last)))
        while (out.isNotEmpty() && out[out.length - 1] == '\n') out.delete(out.length - 1, out.length)
        return out
    }

    @Suppress("DEPRECATION")
    private fun md(s: String): CharSequence {
        if (s.isEmpty()) return ""
        val html = s.lines().joinToString("<br>") { line ->
            var l = line
            val h = Regex("^(#{1,6})\\s+(.*)").find(l)
            if (h != null) l = "<b>${h.groupValues[2]}</b>"
            if (l.trimStart().startsWith("- ") || l.trimStart().startsWith("* ")) l = "• " + l.trimStart().substring(2)
            // Links [Text](Adresse) wie HA als Link (Primärfarbe); auf dem Display nicht antippbar
            l.replace(Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)\\)"), "<a href=\"$2\">$1</a>")
                .replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>").replace(Regex("(?<![*\\w])\\*(?!\\s)(.+?)\\*"), "<i>$1</i>")
        }
        val sp = Html.fromHtml(html)
        return if (s.endsWith(" ") && !sp.endsWith(" ")) SpannableStringBuilder(sp).append(" ") else sp
    }

    /** card_mod: "background: rgba(...)" / "#rrggbb" aus dem Style lesen. */
    fun cardModBackground(card: JSONObject): Int? = CardMod.static(card)?.background

    /** card_mod: "border: none" (bzw. 0) am ha-card nimmt den Rahmen weg. */
    fun cardModNoBorder(card: JSONObject): Boolean = CardMod.static(card)?.noBorder == true

    fun parseColor(s: String): Int? {
        val t = s.trim()
        return try {
            if (t.startsWith("#")) Color.parseColor(t)
            else if (t.startsWith("rgb")) {
                val n = t.substringAfter("(").substringBefore(")").split(",").map { it.trim() }
                val a = if (n.size > 3) (n[3].toFloat() * 255).toInt() else 255
                Color.argb(a, n[0].toInt(), n[1].toInt(), n[2].toInt())
            } else NAMED[t]?.let { def -> Theme.parse("rgb(var(--mush-rgb-$t, var(--rgb-$t-color)))") ?: def }
        } catch (e: Exception) { null }
    }

    val NAMED = mapOf(
        "red" to 0xFFF44336, "pink" to 0xFFE91E63, "purple" to 0xFF9C27B0, "deep-purple" to 0xFF673AB7,
        "indigo" to 0xFF3F51B5, "blue" to 0xFF2196F3, "light-blue" to 0xFF03A9F4, "cyan" to 0xFF00BCD4,
        "teal" to 0xFF009688, "green" to 0xFF4CAF50, "light-green" to 0xFF8BC34A, "lime" to 0xFFCDDC39,
        "yellow" to 0xFFFFEB3B, "amber" to 0xFFFFC107, "orange" to 0xFFFF9800, "deep-orange" to 0xFFFF5722,
        "brown" to 0xFF795548, "grey" to 0xFF9E9E9E, "blue-grey" to 0xFF607D8B, "black" to 0xFF000000,
        "white" to 0xFFFFFFFF, "accent" to 0xFF64B5F6, "primary" to 0xFF03A9F4, "disabled" to 0xFF6F6F6F,
    ).mapValues { it.value.toInt() }

    fun markdownCard(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val tv = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); setLineSpacing(0f, 1.15f); setLinkTextColor(C.PRIMARY)
            setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(14), ctx.dpi(10))
            if (!card.optBoolean("text_only")) background = cardShape(ctx, cardModBackground(card) ?: C.TILE, !cardModNoBorder(card), CardMod.static(card)?.radius)
            // text-align: var(--card-text-align, inherit), z. B. Kopfkarte einer Ansicht mit Layout „center“
            if (Theme.raw("card-text-align")?.trim() == "center") gravity = Gravity.CENTER_HORIZONTAL
        }
        render(p, card.optString("content")) { r -> tv.text = markdown(r) }
        if (!card.optBoolean("text_only")) CardMod.watch(card, p) { s ->
            tv.background = cardShape(ctx, s.background ?: C.TILE, !s.noBorder, s.radius)
            (s.color ?: s.text)?.let { tv.setTextColor(it) }
            s.applyFont(tv)
        }
        return tv
    }

    fun mushroomTemplate(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        // layout: vertical (alte Form) bzw. vertical: true (Mushroom 5) = Symbol oben, Text darunter zentriert
        val vertical = card.optBoolean("vertical") || card.optString("layout") == "vertical"
        val root = LinearLayout(ctx).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            background = cardBg(ctx, cardModBackground(card) ?: C.TILE, !cardModNoBorder(card), CardMod.static(card)?.radius)
            setPadding(ctx.dpi(10), ctx.dpi(8), ctx.dpi(10), ctx.dpi(8))
        }
        val icon = IconView(ctx, (Theme.len("var(--mush-icon-size, 36px)") ?: 36f).roundToInt(), true)
        val primary = TextView(ctx).apply { haFont("var(--mush-card-primary-font-size, 14px)", 14f, "var(--mush-card-primary-font-weight, 500)"); setTextColor(C.TEXT)
            if (vertical) gravity = Gravity.CENTER_HORIZONTAL
            // wie Mushroom (.primary): eine Zeile, Auslassungspunkte
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val secondary = TextView(ctx).apply { haFont("var(--mush-card-secondary-font-size, 12px)", 12f, "var(--mush-card-secondary-font-weight, 400)"); setTextColor(C.DIM); if (vertical) gravity = Gravity.CENTER_HORIZONTAL
            // .secondary: eine Zeile, außer multiline_secondary
            if (!card.optBoolean("multiline_secondary")) { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END } }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(primary); addView(secondary)
            if (vertical) gravity = Gravity.CENTER_HORIZONTAL }
        root.addView(icon, icon.lp())
        if (vertical) root.addView(texts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) })
        else root.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        var iconName = "mdi:information-outline"
        var color = C.DIM
        fun paintIcon() = icon.set(iconName, color)
        paintIcon()
        card.optString("icon").takeIf { it.isNotEmpty() }?.let { render(p, it) { r -> iconName = r.trim(); paintIcon() } }
        // icon_color (alte Form) bzw. color (Mushroom 5), beide als Vorlage
        (card.optString("icon_color").ifEmpty { card.optString("color") }).takeIf { it.isNotEmpty() }?.let { render(p, it) { r -> color = parseColor(r) ?: C.DIM; paintIcon() } }
        fun textsVis() { texts.visibility = if (primary.visibility == View.GONE && secondary.visibility == View.GONE) View.GONE else View.VISIBLE }
        primary.visibility = View.GONE; secondary.visibility = View.GONE; textsVis()
        render(p, card.optString("primary")) { r -> primary.text = r.trim(); primary.visibility = if (r.isBlank()) View.GONE else View.VISIBLE; textsVis() }
        render(p, card.optString("secondary")) { r -> secondary.text = r.trim(); secondary.visibility = if (r.isBlank()) View.GONE else View.VISIBLE; textsVis() }
        CardMod.watch(card, p) { s ->
            root.background = cardBg(ctx, s.background ?: C.TILE, !s.noBorder, s.radius)
            s.text?.let { primary.setTextColor(it) }
            s.secondary?.let { secondary.setTextColor(it) }
        }
        attachActions(root, p, card, id, if (id != null) "more-info" else "none", defHold = if (id != null) "more-info" else "none")
        return root
    }
}
