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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/** Jinja-Vorlagen (live von HA gerendert), Markdown-Darstellung, card_mod-Hintergrund. */
object Templates {
    /** Liefert das Ergebnis sofort (ohne {{ }}/{% %}) oder per render_template-Abo bei jeder Aenderung. */
    fun render(p: Panel, tpl: String, onResult: (String) -> Unit) = render(p, tpl, null, onResult)

    /** Variablen wie Mushroom (entity, config, area; user ohne Namen) für die Vorlage. */
    fun mushVars(card: JSONObject, entity: String? = card.optString("entity").ifEmpty { null }): JSONObject = TemplateText.mushVars(card, entity)

    /** entityIds (ab 2.27, HP-029): mushroom „entity_id“ (Text oder Liste) als entity_ids an render_template. */
    fun render(p: Panel, tpl: String, vars: JSONObject?, onResult: (String) -> Unit) = renderIds(p, tpl, vars, null, onResult)

    fun renderIds(p: Panel, tpl: String, vars: JSONObject?, entityIds: Any?, onResult: (String) -> Unit) = renderIds(p, tpl, vars, entityIds, null, onResult)

    /** [onError] (ab 3.0b9, #25): HA lehnt die Vorlage ab (template_error) oder meldet einen Fehler beim Neuberechnen. */
    fun renderIds(p: Panel, tpl: String, vars: JSONObject?, entityIds: Any?, onError: (() -> Unit)?, onResult: (String) -> Unit) {
        if (!TemplateText.isTemplate(tpl)) { onResult(tpl); return }
        val sn = Theme.snapshot()
        val ids = when (entityIds) { is String -> entityIds.ifEmpty { null }?.let { org.json.JSONArray().put(it) }; is org.json.JSONArray -> entityIds; else -> null }
        p.subscription { c ->
            val payload = JSONObject().put("type", "render_template").put("template", tpl).put("strict", false).apply { vars?.let { put("variables", it) }; ids?.let { put("entity_ids", it) } }
            // ohne report_errors schweigt HA bei einer Vorlage, die mit Fehler abbricht (kein Ergebnis, kein Fehler)
            if (onError != null) payload.put("report_errors", true)
            val onRes: ((Boolean, JSONObject) -> Unit)? = onError?.let { e -> { ok, _ -> if (!ok) Theme.withScopes(sn) { e() } } }
            c.subscribe(payload, onRes) { ev ->
                if (ev.has("result")) Theme.withScopes(sn) { onResult(ev.opt("result")?.let { jsText(it) } ?: "") }
                // Warnungen (z. B. unbekannte Variable, gerendert als leer) folgen mit Ergebnis: nur echte Fehler
                else if (ev.has("error") && ev.optString("level") != "WARNING") onError?.let { Theme.withScopes(sn) { it() } }
            }
        }
    }

    private class TypefaceSpan2(private val tf: Typeface) : MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { tp.typeface = tf }
        override fun updateMeasureState(tp: TextPaint) { tp.typeface = tf }
    }

    private val ICON_TAG = Regex("<ha-icon[^>]*icon=\\\"([^\\\"]+)\\\"[^>]*>\\s*(</ha-icon>)?")

    /**
     * Markdown wie ha-markdown (HA-Frontend 2026.11, gemessen): Absätze mit 1em Abstand (14 px), Zeilenhöhe 1.6,
     * Listen eingerückt 40 px mit Nummer bzw. Punkt davor (verschachtelt je 2 Leerzeichen), einfacher Zeilenumbruch
     * im Absatz = Umbruch (breaks), Überschriften fett (h1 2em … h6 0.67em). Inline: **fett**, *kursiv*, Links,
     * einfache HTML-Tags (b, i, br) und <ha-icon>. dens = Dichte für Abstände in px.
     */
    fun markdown(src: String, dens: Float = 1f): CharSequence {
        data class Block(val kind: Char, val level: Int, val marker: String, val text: StringBuilder)  // kind: p, h, o, u
        val blocks = ArrayList<Block>()
        val counters = IntArray(8)
        var para: Block? = null
        for (raw in src.replace("\r\n", "\n").split('\n')) {
            val line = raw.trimEnd()
            if (line.isBlank()) { para = null; continue }
            val indent = raw.length - raw.trimStart().length
            val h = Regex("^\\s{0,3}(#{1,6})\\s+(.*)").find(line)
            val ol = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)").find(line)
            val ul = Regex("^(\\s*)[-*+]\\s+(.*)").find(line)
            when {
                h != null -> { blocks += Block('h', h.groupValues[1].length, "", StringBuilder(h.groupValues[2])); para = null }
                ol != null -> {
                    val lv = (ol.groupValues[1].length / 2).coerceAtMost(6)
                    val prev = blocks.lastOrNull()
                    val start = if (prev != null && prev.kind == 'o' && prev.level == lv) counters[lv] + 1
                        else if (prev != null && (prev.kind == 'o' || prev.kind == 'u') && prev.level > lv && counters[lv] > 0) counters[lv] + 1
                        else ol.groupValues[2].toIntOrNull() ?: 1
                    counters[lv] = start
                    blocks += Block('o', lv, "$start.", StringBuilder(ol.groupValues[3])); para = null
                }
                ul != null -> { blocks += Block('u', (ul.groupValues[1].length / 2).coerceAtMost(6), "", StringBuilder(ul.groupValues[2])); para = null }
                para == null && indent >= 2 && blocks.lastOrNull()?.kind.let { it == 'o' || it == 'u' } ->
                    blocks.last().text.append('\n').append(line.trim())   // Fortsetzung eines Listenpunkts
                para != null -> para.text.append('\n').append(line)
                else -> { para = Block('p', 0, "", StringBuilder(line)); blocks += para }
            }
        }
        val out = SpannableStringBuilder()
        val gapEnds = HashSet<Int>()
        val gap = 14 * dens
        for ((i, b) in blocks.withIndex()) {
            val st = out.length
            out.append(inline(b.text.toString()))
            val en = out.length
            if (b.kind == 'h') {
                out.setSpan(android.text.style.StyleSpan(Typeface.BOLD), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val f = floatArrayOf(2f, 1.5f, 1.17f, 1f, 0.83f, 0.67f)[(b.level - 1).coerceIn(0, 5)]
                out.setSpan(android.text.style.RelativeSizeSpan(f), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val next = blocks.getOrNull(i + 1)
            if (next != null) out.append('\n')
            // nur über den Text des Punkts (ohne Zeilenumbruch): ein Span bis zum Beginn des nächsten Absatzes
            // würde auf Android 8 auch dort als Einzug zählen (Einzüge summierten sich)
            if (b.kind == 'o' || b.kind == 'u')
                out.setSpan(ListItemSpan(((b.level + 1) * 40 * dens).roundToInt(), b.marker, dens), st, maxOf(en, st), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (next == null) break
            // Abstand wie Block-Ränder (1em): zwischen Absätzen, vor/nach Listen und Überschriften, nicht zwischen Listenpunkten
            val inList = (b.kind == 'o' || b.kind == 'u') && (next.kind == 'o' || next.kind == 'u')
            if (!inList) gapEnds += out.length
        }
        if (out.isNotEmpty()) out.setSpan(LinesSpan(1.6f, gapEnds, gap), 0, out.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        return out
    }

    /** Inline: Symbole (<ha-icon>), **fett**, *kursiv*, Links, einfache HTML-Tags. */
    private fun inline(src: String): CharSequence {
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
        val html = s.lines().joinToString("<br>") { l ->
            // Links [Text](Adresse) wie HA als Link (Primärfarbe); auf dem Display nicht antippbar
            l.replace(Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)\\)"), "<a href=\"$2\">$1</a>")
                .replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>").replace(Regex("(?<![*\\w])\\*(?!\\s)(.+?)\\*"), "<i>$1</i>")
        }
        val sp = Html.fromHtml(html)
        return if (s.endsWith(" ") && !sp.endsWith(" ")) SpannableStringBuilder(sp).append(" ") else sp
    }

    /**
     * Zeilenhöhe wie CSS line-height (Faktor auf die Schriftgröße, Halbabstand oben und unten) und Blockabstand
     * nach Zeilen, die an einer Blockgrenze enden. Die natürliche Höhe von Roboto ist ~1.17 em.
     * Ab 2.15 (HP-007): Zeilenhöhe und Abstand ungerundet aufsummiert und erst die Zeilenunterkante gerundet – wie der
     * Browser mit Bruchteil-Pixeln (14 px × 1.6 × 1.8 = 40,32 px je Zeile); vorher wuchs die Abweichung je Zeile um 0,3 px.
     */
    private class LinesSpan(private val factor: Float, private val gapEnds: Set<Int>, private val gap: Float) : android.text.style.LineHeightSpan.WithDensity {
        private val nat = android.graphics.Paint.FontMetricsInt()
        private var lastStart = -1
        private var exact = 0f      // ideale Unterkante der vorigen Zeile (seit Spanbeginn, ungerundet)
        private var placed = 0      // tatsächlich vergebene Höhe (ganze Pixel)
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: android.graphics.Paint.FontMetricsInt) {}
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int,
                                  fm: android.graphics.Paint.FontMetricsInt, paint: android.text.TextPaint) {
            // Absolut aus der Schrift setzen (nicht auf fm aufaddieren: Android reicht fm zeilenweise weiter, sonst wachsen die Abstände)
            var size = paint.textSize
            (text as? Spanned)?.let { sp ->
                for (a in sp.getSpans(start, end, android.text.style.AbsoluteSizeSpan::class.java))
                    size = maxOf(size, if (a.dip) a.size * paint.density else a.size.toFloat())
                for (r in sp.getSpans(start, end, android.text.style.RelativeSizeSpan::class.java))
                    size = maxOf(size, paint.textSize * r.sizeChange)
            }
            // neues Layout (erneutes Messen beginnt wieder vorn): Summen zurücksetzen
            if (start <= lastStart) { exact = 0f; placed = 0 }
            lastStart = start
            val p2 = android.text.TextPaint(paint).apply { textSize = size }
            p2.getFontMetricsInt(nat)
            val natural = nat.descent - nat.ascent
            exact += maxOf(size * factor, natural.toFloat())
            val bottom = Math.round(exact)
            val target = maxOf(bottom - placed, natural)
            placed += target
            val diff = target - natural
            fm.ascent = nat.ascent - diff / 2; fm.top = fm.ascent
            fm.descent = nat.descent + (diff - diff / 2); fm.bottom = fm.descent
            if (end in gapEnds) {
                exact += gap
                val g = Math.round(exact) - placed
                placed += g
                fm.descent += g; fm.bottom += g
            }
        }
    }

    /** Listenpunkt: Einzug (40 px je Ebene), Nummer rechtsbündig vor dem Text bzw. Punkt (disc/circle/square je Ebene). */
    private class ListItemSpan(private val indent: Int, private val marker: String, private val dens: Float) : android.text.style.LeadingMarginSpan {
        override fun getLeadingMargin(first: Boolean) = indent
        override fun drawLeadingMargin(c: android.graphics.Canvas, p: android.graphics.Paint, x: Int, dir: Int, top: Int, baseline: Int,
                                       bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: android.text.Layout?) {
            if (!first || (text as? Spanned)?.getSpanStart(this) != start) return
            val edge = x + dir * indent
            if (marker.isNotEmpty()) {
                val w = p.measureText("$marker ")
                c.drawText(marker, if (dir > 0) edge - w else edge + p.measureText(" "), baseline.toFloat(), p)
            } else {
                val r = 2.6f * dens
                val cx = edge - dir * (r + 8.4f * dens)
                val cy = baseline - p.textSize * 0.33f
                val st = p.style
                p.style = android.graphics.Paint.Style.FILL
                c.drawCircle(cx, cy, r, p)
                p.style = st
            }
        }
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
            // ha-markdown: 14 px, Zeilenhöhe 1.6 (LinesSpan), Innenabstand 16 px
            haFont("m", 14f); setTextColor(C.TEXT); setLinkTextColor(C.PRIMARY); includeFontPadding = false
            // text_only: ha-markdown padding 2px 4px (HA-Messung 21.11.2026), sonst 16px
            if (card.optBoolean("text_only")) setPadding(ctx.dpi(4), ctx.dpi(2), ctx.dpi(4), ctx.dpi(2))
            else setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16))
            if (!card.optBoolean("text_only")) background = cardShape(ctx, cardModBackground(card) ?: C.TILE, !cardModNoBorder(card), CardMod.static(card)?.radius)
            // text-align: var(--card-text-align, inherit), z. B. Kopfkarte einer Ansicht mit Layout „center“
            if (Theme.raw("card-text-align")?.trim() == "center") gravity = Gravity.CENTER_HORIZONTAL
        }
        // title: ha-card-Kopf über dem Inhalt (ha-markdown dann padding 0 16 16)
        val title = card.optString("title").ifEmpty { null }
        val root: View = if (title != null && !card.optBoolean("text_only")) LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = tv.background; tv.background = null
            tv.setPadding(ctx.dpi(16), 0, ctx.dpi(16), ctx.dpi(16))
            addView(cardHeader(ctx, title)); addView(tv, LinearLayout.LayoutParams(MATCH, WRAP))
        } else tv
        val showEmpty = card.optBoolean("show_empty", true)
        // Variablen wie hui-markdown-card: config und user (Name des angemeldeten Benutzers)
        render(p, card.optString("content"), JSONObject().put("config", card).apply { p.userName?.let { put("user", it) } }) { r ->
            tv.text = markdown(r, ctx.resources.displayMetrics.density)
            // show_empty: false → Karte ausblenden, solange der Inhalt leer ist
            if (!showEmpty) root.visibility = if (r.isBlank()) View.GONE else View.VISIBLE
        }
        if (!card.optBoolean("text_only")) CardMod.watch(card, p) { s ->
            root.background = cardShape(ctx, s.background ?: C.TILE, !s.noBorder, s.radius)
            (s.color ?: s.text)?.let { tv.setTextColor(it) }
            s.applyFont(tv)
        }
        if (card.has("tap_action") || card.has("hold_action") || card.has("double_tap_action"))
            attachActions(root, p, card, card.optString("entity").ifEmpty { null }, "none", defHold = "none")
        return root
    }

    fun mushroomTemplate(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val id = card.optString("entity").ifEmpty { null }
        val vars = mushVars(card, id)
        fun rv(t: String, cb: (String) -> Unit) = render(p, t, vars, cb)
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
        // Symbol mit Abzeichen (ha-tile-badge 16, oben rechts +3) und Bild (picture)
        val iconBox = FrameLayout(ctx).apply { clipChildren = false }
        iconBox.addView(icon, icon.lp())
        val pic = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } } }
        iconBox.addView(pic, FrameLayout.LayoutParams(icon.lp().width, icon.lp().height))
        val badgeBg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(8f) }
        val badgeIco = HaUi.iconText(ctx, "mdi:circle", 12f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val badgeTxt = TextView(ctx).apply { textSize = 10f; typeface = Theme.typeface(700); setTextColor(Color.WHITE); gravity = Gravity.CENTER; includeFontPadding = false; maxLines = 1 }
        val badge = FrameLayout(ctx).apply { background = badgeBg; visibility = View.GONE; translationX = ctx.dpf(3f); translationY = -ctx.dpf(3f)
            addView(badgeIco, FrameLayout.LayoutParams(MATCH, MATCH)); addView(badgeTxt, FrameLayout.LayoutParams(MATCH, MATCH)) }
        iconBox.addView(badge, FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.TOP or Gravity.END))
        root.clipChildren = false
        root.addView(iconBox, icon.lp())
        if (vertical) root.addView(texts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) })
        else root.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        var iconName = "mdi:information-outline"
        var color = C.DIM
        fun paintIcon() = icon.set(iconName, color)
        paintIcon()
        card.optString("icon").takeIf { it.isNotEmpty() }?.let { rv(it) { r -> iconName = r.trim(); paintIcon() } }
        // Mushroom 5: ohne icon und picture kein Symbol
        var hasIcon = card.optString("icon").isNotEmpty()
        if (!hasIcon && card.optString("picture").isEmpty()) iconBox.visibility = View.GONE
        // icon_color (alte Form) bzw. color (Mushroom 5), beide als Vorlage
        (card.optString("icon_color").ifEmpty { card.optString("color") }).takeIf { it.isNotEmpty() }?.let { rv(it) { r -> color = parseColor(r) ?: C.DIM; paintIcon() } }
        fun textsVis() { texts.visibility = if (primary.visibility == View.GONE && secondary.visibility == View.GONE) View.GONE else View.VISIBLE }
        primary.visibility = View.GONE; secondary.visibility = View.GONE; textsVis()
        rv(card.optString("primary")) { r -> primary.text = r.trim(); primary.visibility = if (r.isBlank()) View.GONE else View.VISIBLE; textsVis() }
        rv(card.optString("secondary")) { r -> secondary.text = r.trim(); secondary.visibility = if (r.isBlank()) View.GONE else View.VISIBLE; textsVis() }
        // badge_icon/badge_text/badge_color, picture (alle als Vorlage)
        var bIcon: String? = null; var bText: String? = null; var bColor: Int? = null
        fun paintBadge() {
            if (bIcon.isNullOrBlank() && bText.isNullOrBlank()) { badge.visibility = View.GONE; return }
            badge.visibility = View.VISIBLE; badgeBg.setColor(bColor ?: C.DIM)
            if (!bText.isNullOrBlank()) { badgeTxt.text = bText; badgeTxt.visibility = View.VISIBLE; badgeIco.visibility = View.GONE }
            else { badgeIco.set(bIcon, Color.WHITE, false); badgeIco.visibility = View.VISIBLE; badgeTxt.visibility = View.GONE }
        }
        card.optString("badge_icon").takeIf { it.isNotEmpty() }?.let { rv(it) { r -> bIcon = r.trim(); paintBadge() } }
        card.optString("badge_text").takeIf { it.isNotEmpty() }?.let { rv(it) { r -> bText = r.trim(); paintBadge() } }
        card.optString("badge_color").takeIf { it.isNotEmpty() }?.let { rv(it) { r -> bColor = parseColor(r); paintBadge() } }
        card.optString("picture").takeIf { it.isNotEmpty() }?.let { rv(it) { r -> val u = r.trim()
            if (u.isNotEmpty()) { iconBox.visibility = View.VISIBLE; pic.visibility = View.VISIBLE; icon.visibility = View.INVISIBLE; Images.load(u, pic, ctx.dpi(72)) }
            else { pic.visibility = View.GONE; icon.visibility = View.VISIBLE; if (!hasIcon) iconBox.visibility = View.GONE } } }
        CardMod.watch(card, p) { s ->
            root.background = cardBg(ctx, s.background ?: C.TILE, !s.noBorder, s.radius)
            s.text?.let { primary.setTextColor(it) }
            s.secondary?.let { secondary.setTextColor(it) }
        }
        attachActions(root, p, card, id, if (id != null) "more-info" else "none", defHold = if (id != null) "more-info" else "none")
        // icon_tap_action (Standard bei Entität: umschalten bzw. mehr Infos wie die Kachel)
        if (card.has("icon_tap_action") || card.has("icon_hold_action") || card.has("icon_double_tap_action") || id != null)
            attachActions(iconBox, p, card, id, if (id != null) (if (Ha.domain(id) in Ha.TOGGLEABLE) "toggle" else "more-info") else "none", prefix = "icon_", defHold = "none")
        // features unter dem Inhalt (features_position bottom; inline wie bottom)
        val feats = if (id != null) card.optJSONArray("features")?.let { a ->
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { f -> Features.create(f, id, p, null, card.optString("color").ifEmpty { "_inactive" }) } } } ?: emptyList() else emptyList()
        if (feats.isEmpty()) return root
        val outer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = root.background }
        root.background = null
        // features_position inline (nicht senkrecht): erste Funktion rechts neben dem Inhalt, gleiche Breite (Mushroom 5)
        val inline = card.optString("features_position") == "inline" && !card.optBoolean("vertical") && card.optString("layout") != "vertical"
        if (inline) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(root, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(feats[0], LinearLayout.LayoutParams(0, ctx.dpi(42), 1f).apply { marginEnd = ctx.dpi(12) })
            outer.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        } else outer.addView(root, LinearLayout.LayoutParams(MATCH, WRAP))
        (if (inline) feats.drop(1) else feats).forEach { f -> outer.addView(f, LinearLayout.LayoutParams(MATCH, ctx.dpi(42)).apply { setMargins(ctx.dpi(12), 0, ctx.dpi(12), ctx.dpi(12)) }) }
        // card_mod-Hintergrund gilt der äußeren Fläche
        CardMod.watch(card, p) { st -> outer.background = cardBg(ctx, st.background ?: C.TILE, !st.noBorder, st.radius); root.background = null }
        return outer
    }
}
