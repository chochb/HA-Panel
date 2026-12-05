package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * Grafit (dnlbbrg/grafit-cards, MIT) nativ, ab 2.36 (Integration ab 1.4.0b4).
 *
 * Grafit-Karten rendern ihre Inhalte als HTML-Regionen aus einem eigenen Modell (Raum, Satz, Tasten …). Die Integration
 * führt den Kartencode aus und legt in `hp` ab: `shell` (Reihenfolge der Regionen), `regions` (HTML je Region),
 * `taps` (Aktion je Taste: Dienst, Bestätigung, Navigation, Blatt) und `key`. Ändern sich beobachtete Zustände, schickt
 * sie nur die geänderten Karten (dashboard_live). Die App zeichnet das HTML mit dem kleinen Vokabular von Grafit
 * nativ nach (Farben und Maße aus base.css, room.css, keys.css, glance.css). Ohne `hp` bleibt der Platzhalter.
 */
object Grafit {
    /** Live-Karten nach Dashboard und Schlüssel (schwach gehalten: ein neu gebautes Dashboard ersetzt sie). */
    private val live = HashMap<String, WeakReference<GrafitView>>()

    fun register(dashboard: String, key: String, v: GrafitView) { live["$dashboard|$key"] = WeakReference(v) }

    /** dashboard_live der Integration: neue hp je Karte. */
    fun update(dashboard: String, cards: JSONObject) {
        for (k in cards.keys()) {
            val v = live["$dashboard|$k"]?.get() ?: continue
            cards.optJSONObject(k)?.let { v.bind(it) }
        }
        live.entries.removeAll { it.value.get() == null }
    }

    /** Palette grafit-dark / grafit-day (theme.css), je nach Hell/Dunkel des HA-Themes. */
    class Pal(dark: Boolean) {
        val cap = if (dark) 0xFF1A1A19.toInt() else 0xFFFFFFFF.toInt()
        val line = if (dark) 0xFF3A3A38.toInt() else 0xFFBDBDBD.toInt()
        val lineS = if (dark) 0xFF2A2A29.toInt() else 0xFFDCDCDC.toInt()
        val tick = if (dark) 0xFF5A5956.toInt() else 0xFF9A9A9A.toInt()
        val gr = if (dark) 0xFFB3AEA7.toInt() else 0xFF4A4A4A.toInt()
        val ink = if (dark) 0xFFE8E5E0.toInt() else 0xFF141414.toInt()
        val signal = if (dark) 0xFFF0703A.toInt() else 0xFFE5531A.toInt()
        val alarm = if (dark) 0xFFF0675F.toInt() else 0xFFC4261D.toInt()
        val warn = if (dark) 0xFFE0A04A.toInt() else 0xFFB35A00.toInt()
    }
}

/** Kleiner HTML-Leser für die Regionen von Grafit: Elemente, Attribute, Text, Entitäten; svg bleibt Quelltext. */
object GHtml {
    class N(val tag: String, val a: Map<String, String>, val text: String? = null) {
        val kids = ArrayList<N>()
        val cls: List<String> by lazy { a["class"]?.split(' ')?.filter { it.isNotEmpty() } ?: emptyList() }
        fun has(c: String) = c in cls
        fun find(pred: (N) -> Boolean): N? { for (k in kids) { if (pred(k)) return k; k.find(pred)?.let { return it } }; return null }
        fun all(pred: (N) -> Boolean, out: MutableList<N> = ArrayList()): List<N> { for (k in kids) { if (pred(k)) out += k; k.all(pred, out) }; return out }
        fun byClass(c: String) = find { it.has(c) }
        /** Sichtbarer Text ohne svg. */
        fun txt(): String = if (tag == "#t") text ?: "" else if (tag == "svg") "" else kids.joinToString("") { it.txt() }
    }

    private val VOID = setOf("br", "img", "hr", "input", "meta", "link", "source", "wbr")

    fun parse(html: String): N {
        val root = N("#root", emptyMap())
        val stack = ArrayList<N>().apply { add(root) }
        var i = 0
        val sb = StringBuilder()
        fun flush() { if (sb.isNotEmpty()) { stack.last().kids += N("#t", emptyMap(), decode(sb.toString())); sb.setLength(0) } }
        while (i < html.length) {
            val c = html[i]
            if (c != '<') { sb.append(c); i++; continue }
            if (html.startsWith("<!--", i)) { i = html.indexOf("-->", i).let { if (it < 0) html.length else it + 3 }; continue }
            if (html.startsWith("</", i)) {
                flush()
                val end = html.indexOf('>', i).let { if (it < 0) html.length else it }
                val name = html.substring(i + 2, end).trim().lowercase()
                val at = stack.indexOfLast { it.tag == name }
                if (at > 0) while (stack.size > at) stack.removeAt(stack.size - 1)
                i = end + 1; continue
            }
            if (html.startsWith("<svg", i)) {
                flush()
                val end = html.indexOf("</svg>", i).let { if (it < 0) html.length else it + 6 }
                stack.last().kids += N("svg", emptyMap(), html.substring(i, end))
                i = end; continue
            }
            flush()
            var j = i + 1
            while (j < html.length && !html[j].isWhitespace() && html[j] != '>' && html[j] != '/') j++
            val name = html.substring(i + 1, j).lowercase()
            val attrs = LinkedHashMap<String, String>()
            var selfClose = false
            while (j < html.length && html[j] != '>') {
                val ch = html[j]
                if (ch == '/') { selfClose = true; j++; continue }
                if (ch.isWhitespace()) { j++; continue }
                var k = j
                while (k < html.length && !html[k].isWhitespace() && html[k] != '=' && html[k] != '>' && html[k] != '/') k++
                val an = html.substring(j, k).lowercase()
                j = k
                if (j < html.length && html[j] == '=') {
                    j++
                    val q = html.getOrNull(j)
                    if (q == '"' || q == '\'') {
                        val e = html.indexOf(q, j + 1).let { if (it < 0) html.length else it }
                        attrs[an] = decode(html.substring(j + 1, e)); j = e + 1
                    } else {
                        var e = j
                        while (e < html.length && !html[e].isWhitespace() && html[e] != '>') e++
                        attrs[an] = decode(html.substring(j, e)); j = e
                    }
                } else if (an.isNotEmpty()) attrs[an] = ""
            }
            i = j + 1
            val n = N(name, attrs)
            stack.last().kids += n
            if (!selfClose && name !in VOID) stack += n
        }
        flush()
        return root
    }

    fun decode(s: String): String {
        if ('&' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val e = s.indexOf(';', i)
                if (e in (i + 2)..(i + 10)) {
                    val ent = s.substring(i + 1, e)
                    val r = when {
                        ent == "amp" -> "&"; ent == "lt" -> "<"; ent == "gt" -> ">"; ent == "quot" -> "\""; ent == "apos" -> "'"
                        ent == "nbsp" -> " "
                        ent.startsWith("#x") -> ent.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                    if (r != null) { out.append(r); i = e + 1; continue }
                }
            }
            out.append(c); i++
        }
        return out.toString()
    }
}

/** Kartentypen grafit-room/-card/-glance/-media/-key: eine native Ansicht je Karte, aus hp. */
object GrafitCardType : CardType {
    override val types = setOf("custom:grafit-room", "custom:grafit-card", "custom:grafit-glance", "custom:grafit-media", "custom:grafit-key")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun create(card: JSONObject, p: Panel): View? {
        val hp = card.optJSONObject("hp")?.takeIf { it.has("regions") } ?: return null
        // a region the reader does not know must never take the app down: the card stays a placeholder then
        return try { GrafitView(p, card, hp) } catch (e: Exception) { AppLog.add("Grafit ${card.optString("type")}: $e"); null }
    }
}

/**
 * grafit-columns: Karten in so viele Spalten, wie HA für die Breite rechnet (min. 320, Abstand 32), Karte 0 in Spalte 0,
 * die Glance darunter, die übrigen nach Höhe (die höchste zuerst in die Spalte, die am frühesten endet), in jeder
 * Spalte in Lesereihenfolge (88-columns.js colAssign, ohne die exakte Suche).
 */
object GrafitColumnsType : CardType {
    override val types = setOf("custom:grafit-columns")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun create(card: JSONObject, p: Panel): View? {
        val a = card.optJSONArray("cards") ?: return null
        val maxCols = card.optInt("max_columns", 4).coerceAtLeast(1)
        val box = GrafitColumns(p.act, maxCols)
        for (i in 0 until a.length()) {
            val c = a.optJSONObject(i) ?: continue
            val v = Cards.create(c, p) ?: continue
            v.tag = c.optString("type")
            box.addView(v)
        }
        return box
    }
}

class GrafitColumns(ctx: Context, private val maxCols: Int) : ViewGroup(ctx) {
    private val gapH = ctx.dpi(32)
    private val gapV = ctx.dpi(24)
    private val minW = ctx.dpi(320)
    private var cols = 1
    private var assign = IntArray(0)
    private var assignKey = ""

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        cols = ((w + gapH) / (minW + gapH)).coerceIn(1, maxCols).coerceAtMost(maxOf(1, childCount))
        val cw = (w - gapH * (cols - 1)) / cols
        val hsC = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), hsC)
        val key = "$cols|$childCount"
        if (key != assignKey) { assign = place(); assignKey = key }
        val ends = IntArray(cols)
        val used = IntArray(cols)
        for (i in 0 until childCount) {
            val k = assign.getOrElse(i) { 0 }.coerceIn(0, cols - 1)
            ends[k] += (if (used[k] > 0) gapV else 0) + getChildAt(i).measuredHeight
            used[k]++
        }
        setMeasuredDimension(w, ends.maxOrNull() ?: 0)
    }

    private fun place(): IntArray {
        val n = childCount
        val col = IntArray(n)
        if (cols <= 1 || n == 0) return col
        val hs = IntArray(n) { getChildAt(it).measuredHeight }
        val glance = (1 until n).firstOrNull { getChildAt(it).tag == "custom:grafit-glance" } ?: -1
        val ends = IntArray(cols)
        val used = IntArray(cols)
        fun put(i: Int, k: Int) { ends[k] += (if (used[k] > 0) gapV else 0) + hs[i]; used[k]++; col[i] = k }
        put(0, 0)
        if (glance > 0) put(glance, 0)
        (1 until n).filter { it != glance }.sortedWith(compareBy({ -hs[it] }, { it })).forEach { i -> put(i, ends.indices.minByOrNull { ends[it] } ?: 0) }
        return col
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l - gapH * (cols - 1)) / cols
        val ends = IntArray(cols)
        val used = IntArray(cols)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val k = assign.getOrElse(i) { 0 }.coerceIn(0, cols - 1)
            val top = ends[k] + if (used[k] > 0) gapV else 0
            val x = k * (cw + gapH)
            v.layout(x, top, x + cw, top + v.measuredHeight)
            ends[k] = top + v.measuredHeight; used[k]++
        }
    }
}

/**
 * Raster der Tasten: Spalten nach Breite (Taste min. 182 dp ab 260 dp Karte, sonst 120), ausgeglichen (7 = 4 + 3).
 * Mit [more] wie roomGrid ohne bekannte Höhe: höchstens 4 Reihen, sonst volle Breite und „+N“ (eine übrige Taste zeigt sich selbst).
 */
class GKeyGrid(ctx: Context, private val cardPad: Int, private val fixedMin: Int? = null, private val more: TextView? = null, private val moreText: String = "+{n}") : ViewGroup(ctx) {
    private val gap = ctx.dpi(8)
    private var cols = 1
    private var shown = 0
    init { more?.let { addView(it) } }
    private fun keyCount() = childCount - (if (more != null) 1 else 0)
    private fun keyAt(i: Int) = getChildAt(if (more != null) i + 1 else i)
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val all = keyCount()
        val cardW = w + 2 * cardPad
        val min = fixedMin ?: context.dpi(if (cardW >= context.dpi(260)) 182 else 120)
        val maxCols = maxOf(1, (w + gap) / (min + gap))
        cols = if (all > maxCols) Math.ceil(all / Math.ceil(all / maxCols.toDouble())).toInt() else maxOf(1, minOf(maxCols, all))
        shown = all
        if (more != null) {
            if (Math.ceil(all / cols.toDouble()) > 4) cols = maxCols
            val cap = cols * 4
            shown = if (all - cap > 1) cap else all
            more.visibility = if (shown < all) View.VISIBLE else View.GONE
            more.text = moreText.replace("{n}", (all - shown).toString())
        }
        // home keys: a name must not break inside a word nor need more than two lines; take one column off at a time (Grafit homeRowKeys)
        if (fixedMin != null) while (cols > 1 && !namesFit((w - gap * (cols - 1)) / cols, all)) cols--
        for (i in shown until all) keyAt(i).visibility = View.GONE
        for (i in 0 until shown) keyAt(i).visibility = View.VISIBLE
        val n = shown
        val cw = (w - gap * (cols - 1)) / cols
        var h = 0
        var row = 0
        while (row * cols < n) {
            var rh = 0
            for (c in 0 until cols) {
                val i = row * cols + c
                if (i >= n) break
                val v = keyAt(i)
                v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                rh = maxOf(rh, v.measuredHeight)
            }
            // keys of a row as high as the tallest
            for (c in 0 until cols) {
                val i = row * cols + c
                if (i >= n) break
                val v = keyAt(i)
                if (v.measuredHeight != rh) v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rh, MeasureSpec.EXACTLY))
            }
            h += (if (row > 0) gap else 0) + rh
            row++
        }
        if (more != null && more.visibility == View.VISIBLE) {
            more.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            h += gap * 2 + more.measuredHeight
        }
        setMeasuredDimension(w, h)
    }
    private fun namesFit(cw: Int, n: Int): Boolean {
        for (i in 0 until n) {
            val v = keyAt(i)
            v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val tv = v.findViewWithTag<TextView>("kn") ?: continue
            val lay = tv.layout ?: continue
            if (lay.lineCount > 2) return false
            val t = tv.text
            for (l in 0 until lay.lineCount - 1) {
                val e = lay.getLineEnd(l)
                if (e in 1..t.length && !t[e - 1].isWhitespace() && t[e - 1] != '-') return false
            }
            if (lay.getEllipsisCount(lay.lineCount - 1) > 0) return false
        }
        return true
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l - gap * (cols - 1)) / cols
        var y = 0
        var row = 0
        while (row * cols < shown) {
            var rh = 0
            for (c in 0 until cols) {
                val i = row * cols + c
                if (i >= shown) break
                val v = keyAt(i)
                val x = c * (cw + gap)
                v.layout(x, y, x + cw, y + v.measuredHeight)
                rh = maxOf(rh, v.measuredHeight)
            }
            y += rh + gap
            row++
        }
        if (more != null && more.visibility == View.VISIBLE) { y += gap; more.layout(0, y, r - l, y + more.measuredHeight) }
    }
}

private val G_INLINE = setOf("#t", "span", "b", "strong", "i", "em", "u", "small", "sup", "sub", "time", "abbr", "bdi", "label")

/** Eine Grafit-Karte. */
class GrafitView(private val p: Panel, private val card: JSONObject, private var hp: JSONObject) : LinearLayout(p.act) {
    private val ctx = p.act
    private val pal = Grafit.Pal(Theme.dark)
    private val type = hp.optString("grafit")
    private var armed: String? = null
    private var clock: TextView? = null
    private val tick = object : Runnable {
        override fun run() {
            clock?.text = java.text.SimpleDateFormat("HH:mm", I18n.locale).format(java.util.Date())
            postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 50)
        }
    }

    init {
        orientation = VERTICAL
        background = cardBg(ctx)
        val pad = ctx.dpi(16)
        setPadding(pad, pad, pad, pad)
        hp.optString("key").ifEmpty { null }?.let { Grafit.register(p.act.dashboard, it, this) }
        rebuild()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (clock != null) { removeCallbacks(tick); post(tick) } }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    fun bind(n: JSONObject) {
        hp = n
        try { rebuild() } catch (e: Exception) { AppLog.add("Grafit live: $e") }
    }

    private fun regionOrder(): List<String> {
        val shell = hp.optString("shell")
        val order = Regex("data-r=\"([^\"]+)\"").findAll(shell).map { it.groupValues[1] }.toMutableList()
        val regs = hp.optJSONObject("regions") ?: JSONObject()
        for (k in regs.keys()) if (k !in order) order += k
        return order.filter { it !in setOf("ov", "dlg", "toast") }
    }

    private fun rebuild() {
        removeAllViews()
        clock = null
        val regs = hp.optJSONObject("regions") ?: return
        var first = true
        for (r in regionOrder()) {
            val html = regs.optString(r).trim()
            if (html.isEmpty()) continue
            val root = GHtml.parse(html)
            val box = LinearLayout(ctx).apply { orientation = VERTICAL }
            if (r == "head" && root.find { it.has("rm-title") } != null) head(root, box) else render(root, box, Style(color = pal.ink))
            if (box.childCount == 0) continue
            addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { if (!first) topMargin = ctx.dpi(if (type == "grafit-card") 16 else 8) })
            first = false
        }
        if (clock != null && isAttachedToWindow) { removeCallbacks(tick); post(tick) }
    }

    // ---------- rendering ----------

    /** Textstil, der an Kinder weitergeht (Größe dp, Stärke, Farbe, Großschrift, Zeilen). */
    private data class Style(val sp: Float = 16f, val weight: Int = 400, val color: Int = 0, val caps: Boolean = false, val lines: Int = 0, val gravity: Int = Gravity.START)

    private fun isInline(n: GHtml.N): Boolean = n.tag in G_INLINE && n.kids.all { isInline(it) } && !n.has("led") && !n.has("gd")

    private fun styleOf(n: GHtml.N, s: Style): Style {
        var st = if (s.color == 0) s.copy(color = pal.ink) else s
        when (n.tag) {
            "h2", "h3" -> st = st.copy(sp = 19f, weight = 650, color = pal.ink)
            "b", "strong" -> st = st.copy(weight = 650, color = pal.ink)
        }
        for (c in n.cls) st = when (c) {
            "cap" -> st.copy(sp = 12f, weight = 560, caps = true, color = pal.gr)
            "rm-title", "gh" -> st.copy(sp = 19f, weight = 650, color = pal.ink)
            "rm-read" -> st.copy(sp = 15f, weight = 600, color = pal.ink)
            "gl", "ge", "also" -> st.copy(sp = 15f, color = pal.gr)
            "gs" -> st.copy(sp = 14.5f, weight = 600, color = pal.gr)
            "gn" -> st.copy(weight = 600, color = pal.ink)
            "gv", "ks" -> st.copy(sp = st.sp * 0.92f, weight = 400, color = pal.gr)
            "gv-alarm" -> st.copy(color = pal.alarm, weight = 650)
            "mast" -> st.copy(sp = 17f, color = pal.gr)
            "dl" -> st.copy(sp = 21f, weight = 500, color = pal.ink)
            "t" -> st.copy(sp = 34f, weight = 300, color = pal.ink)
            "kn" -> st.copy(weight = 600, color = pal.ink, lines = 3)
            else -> st
        }
        return st
    }

    private fun tv(s: Style): TextView = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, s.sp)
        setTextColor(if (s.color == 0) pal.ink else s.color)
        typeface = Theme.typeface(s.weight)
        includeFontPadding = false
        setLineSpacing(0f, 1.2f)
        gravity = s.gravity
        if (s.caps) { isAllCaps = true; letterSpacing = 0.13f }
        if (s.lines > 0) { maxLines = s.lines; ellipsize = TextUtils.TruncateAt.END }
    }

    /** Inline-Inhalt als Text mit Farbspannen (sv/sg bleiben zusammen). */
    private fun spans(n: GHtml.N, s: Style, sb: SpannableStringBuilder) {
        for (k in n.kids) {
            if (k.tag == "#t") { sb.append(k.text ?: ""); continue }
            if (k.has("ds")) continue   // short date (narrow screens only)
            val ks = styleOf(k, s)
            val start = sb.length
            spans(k, ks, sb)
            if (ks.color != s.color && sb.length > start) sb.setSpan(ForegroundColorSpan(ks.color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (ks.weight >= 600 && s.weight < 600 && sb.length > start && android.os.Build.VERSION.SDK_INT >= 28)
                sb.setSpan(android.text.style.TypefaceSpan(Theme.typeface(ks.weight)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun lp(top: Int = 0) = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = top }

    private fun render(n: GHtml.N, parent: LinearLayout, s0: Style) {
        val inl = SpannableStringBuilder()
        var inlStyle = s0
        fun flush() {
            val txt = inl.toString()
            if (txt.isNotBlank()) parent.addView(tv(inlStyle).apply { text = SpannableStringBuilder(inl).let { trimSpans(it) } }, lp(if (parent.childCount > 0) ctx.dpi(4) else 0))
            inl.clear()
        }
        for (k in n.kids) {
            if (k.tag == "#t") { if (!k.text.isNullOrBlank() || inl.isNotEmpty()) { inlStyle = s0; inl.append(k.text) }; continue }
            if (isInline(k) && !k.has("rm-read") && !k.has("cap")) {
                val ks = styleOf(k, s0)
                if (inl.isEmpty()) inlStyle = s0
                val start = inl.length
                spans(k, ks, inl)
                if (ks.color != inlStyle.color && inl.length > start) inl.setSpan(ForegroundColorSpan(ks.color), start, inl.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                continue
            }
            flush()
            element(k, parent, styleOf(k, s0))
        }
        flush()
    }

    private fun trimSpans(sb: SpannableStringBuilder): CharSequence {
        while (sb.isNotEmpty() && sb[0].isWhitespace()) sb.delete(0, 1)
        while (sb.isNotEmpty() && sb[sb.length - 1].isWhitespace()) sb.delete(sb.length - 1, sb.length)
        return sb
    }

    private fun element(n: GHtml.N, parent: LinearLayout, s: Style) {
        val top = if (parent.childCount > 0) ctx.dpi(8) else 0
        when {
            n.tag == "svg" -> { if (n.text?.contains("class=\"wi") == true) parent.addView(svg(n.text, 40, pal.ink), LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { topMargin = top }) }
            n.tag == "button" && n.a["data-a"] == "key" -> parent.addView(key(n), lp(top))
            n.has("rm-grid") || n.has("homekeys") || n.has("gk") || (n.has("keys") && n.find { it.a["data-a"] == "key" } != null) -> {
                val room = n.has("rm-grid") && type == "grafit-room" && hp.has("more")
                val moreV = if (room) moreRow(hp.optString("more")) { action("room-more", card.optString("area")) } else null
                val g = GKeyGrid(ctx, ctx.dpi(16), if (n.has("homekeys")) ctx.dpi(80) else null, moreV, hp.optString("more", "+{n}"))
                n.all({ it.tag == "button" && it.a["data-a"] == "key" }).forEach { g.addView(key(it)) }
                parent.addView(g, lp(top))
            }
            n.has("rm-more") || n.has("gm") -> parent.addView(more(n), lp(ctx.dpi(8)))
            n.has("rm-title") || n.has("gh") -> parent.addView(tv(s).apply { text = n.txt().trim() }, lp(top))
            n.has("digits") -> {
                val c = tv(Style(sp = 56f, weight = 290, color = pal.ink))
                c.letterSpacing = -0.035f
                clock = c
                c.text = n.txt().trim()
                parent.addView(c, lp(top))
            }
            n.has("date") -> parent.addView(row(n, s, endCap = true), lp(ctx.dpi(10)))
            n.has("wx") -> parent.addView(row(n, s, endCap = false), lp(ctx.dpi(14)))
            n.has("attn") -> parent.addView(attn(n), lp(top))
            n.has("gi") -> parent.addView(glanceRow(n, s), lp(0))
            n.tag == "li" -> {
                val box = LinearLayout(ctx).apply { orientation = VERTICAL }
                render(n, box, s)
                if (box.childCount > 0) {
                    if (parent.childCount > 0) parent.addView(View(ctx).apply { setBackgroundColor(pal.lineS) }, LayoutParams(LayoutParams.MATCH_PARENT, ctx.dpi(1)))
                    parent.addView(box, lp(0))
                }
            }
            n.has("also") -> parent.addView(links(n), lp(top))
            n.tag == "a" || (n.tag == "button" && n.a.containsKey("data-a")) -> parent.addView(tv(s).apply {
                text = n.txt().trim(); setPadding(0, ctx.dpi(8), 0, ctx.dpi(8))
                setOnClickListener { action(n.a["data-a"], n.a["data-p"]) }
            }, lp(top))
            n.has("led") -> {}
            else -> {
                val box = LinearLayout(ctx).apply { orientation = VERTICAL }
                render(n, box, s)
                if (box.childCount == 1 && n.tag in setOf("p", "div", "span", "section", "main", "ul", "#root")) {
                    val only = box.getChildAt(0); box.removeView(only)
                    parent.addView(only, (only.layoutParams as? LayoutParams ?: lp()).apply { topMargin = top })
                } else if (box.childCount > 0) parent.addView(box, lp(top))
            }
        }
    }

    /** Kopfzeile eines Raums: Titel links, Messwerte rechts (umbricht nicht). */
    private fun head(n: GHtml.N, parent: LinearLayout) {
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(32) }
        val title = n.find { it.has("rm-title") }
        val read = n.find { it.has("rm-read") }
        row.addView(tv(Style(sp = 19f, weight = 650, color = pal.ink)).apply { text = title?.txt()?.trim() ?: "" }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (read != null) row.addView(tv(Style(sp = 14.5f, weight = 600, color = pal.ink)).apply { text = read.txt().trim(); maxLines = 1 }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = ctx.dpi(12) })
        parent.addView(row, lp(0))
    }

    /** Zeile aus zwei Teilen (Datum | KW, Temperatur | Text). */
    private fun row(n: GHtml.N, s: Style, endCap: Boolean): View {
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = if (endCap) Gravity.BOTTOM else Gravity.TOP }
        val parts = n.kids.filter { it.tag != "#t" || !it.text.isNullOrBlank() }
        parts.forEachIndexed { i, k ->
            val ks = styleOf(k, s)
            val v = LinearLayout(ctx).apply { orientation = VERTICAL }
            if (k.tag == "#t") v.addView(tv(ks).apply { text = k.text?.trim() }) else render(GHtml.N("#root", emptyMap()).also { it.kids += k }, v, s)
            if (v.childCount == 0) return@forEachIndexed
            val last = i == parts.size - 1
            row.addView(v, if (endCap && last) LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT) else if (!endCap && i > 0) LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = ctx.dpi(16) } else LayoutParams(if (endCap) 0 else LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, if (endCap) 1f else 0f))
        }
        return row
    }

    /** Hinweiszeile: Signalbalken links, Text halbfett, führt weiter. */
    private fun attn(n: GHtml.N): View {
        val box = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        box.addView(View(ctx).apply { setBackgroundColor(pal.signal) }, LayoutParams(ctx.dpi(3), LayoutParams.MATCH_PARENT))
        box.addView(tv(Style(sp = 16f, weight = 600, color = pal.ink)).apply { text = n.txt().trim(); setPadding(ctx.dpi(10), ctx.dpi(4), 0, ctx.dpi(4)) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        n.a["data-a"]?.let { a -> box.setOnClickListener { action(a, n.a["data-p"]) } }
        return box
    }

    /** Glance-Zeile: Name links, Wert rechts (g-now: untereinander). */
    private fun glanceRow(n: GHtml.N, s: Style): View {
        val stacked = hp.optJSONObject("regions")?.optString("body")?.contains("g-now") == true
        val row = LinearLayout(ctx).apply { orientation = if (stacked) VERTICAL else HORIZONTAL; gravity = if (stacked) Gravity.START else Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48); setPadding(0, ctx.dpi(10), 0, ctx.dpi(10)) }
        val gn = n.find { it.has("gn") }
        val gv = n.find { it.has("gv") }
        val dot = n.find { it.has("gd") }
        if (dot != null && !stacked) row.addView(View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dot.has("gd-alarm")) pal.alarm else if (dot.has("gd-warn")) pal.warn else pal.signal) } }, LayoutParams(ctx.dpi(8), ctx.dpi(8)).apply { rightMargin = ctx.dpi(8) })
        row.addView(tv(Style(sp = 16f, weight = 600, color = pal.ink)).apply { text = gn?.txt()?.trim() ?: n.txt().trim() }, if (stacked) lp() else LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (gv != null) row.addView(tv(Style(sp = 14.7f, color = if (gv.has("gv-alarm")) pal.alarm else pal.gr, weight = if (gv.has("gv-alarm")) 650 else 400)).apply {
            text = gv.txt().trim(); gravity = if (stacked) Gravity.START else Gravity.END
        }, if (stacked) lp(ctx.dpi(2)) else LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = ctx.dpi(16) })
        val a = n.a["data-a"] ?: n.find { it.a.containsKey("data-a") }?.a?.get("data-a")
        if (a != null) { val pth = n.a["data-p"] ?: n.find { it.a.containsKey("data-a") }?.a?.get("data-p"); row.setOnClickListener { action(a, pth) } }
        return row
    }

    /** „Auch: Wetter Termine Haus“ */
    private fun links(n: GHtml.N): View {
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (k in n.kids) {
            if (k.has("cap")) row.addView(tv(styleOf(k, Style())).apply { text = k.txt().trim() }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = ctx.dpi(12) })
            else if (k.tag == "a") row.addView(tv(Style(sp = 16f, weight = 600, color = pal.ink)).apply {
                text = k.txt().trim(); setPadding(0, ctx.dpi(10), ctx.dpi(16), ctx.dpi(10))
                setOnClickListener { action(k.a["data-a"], k.a["data-p"]) }
            })
        }
        return row
    }

    /** „+N weitere“ der Raumkarte (Text setzt das Raster). */
    private fun moreRow(text: String, onClick: () -> Unit): TextView = tv(Style(sp = 15f, weight = 600, color = pal.ink)).apply {
        this.text = text
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ctx.dpi(48); minHeight = ctx.dpi(48)
        setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
        background = GradientDrawable().apply { setColor(pal.cap); setStroke(ctx.dpi(1), pal.line); cornerRadius = ctx.dpf(8f) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron(), null)
        setOnClickListener { onClick() }
    }

    private fun chevron(): android.graphics.drawable.Drawable? =
        SvgLite.bitmapSrc("<svg viewBox=\"0 0 24 24\"><path fill=\"currentColor\" d=\"M8.59 16.58 13.17 12 8.59 7.41 10 6l6 6-6 6z\"/></svg>", ctx.dpi(20), pal.ink)
            ?.let { android.graphics.drawable.BitmapDrawable(ctx.resources, it) }

    /** „+6 weitere“: Zeile wie eine Taste mit Pfeil. */
    private fun more(n: GHtml.N): View {
        val row = LinearLayout(ctx).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
            background = GradientDrawable().apply { setColor(pal.cap); setStroke(ctx.dpi(1), pal.line); cornerRadius = ctx.dpf(8f) }
        }
        row.addView(tv(Style(sp = 15f, weight = 600, color = pal.ink)).apply { text = n.txt().trim() }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(IconView(ctx, 20, false).apply { set("mdi:chevron-right", pal.ink, false) })
        row.setOnClickListener { action(n.a["data-a"], n.a["data-p"]) }
        return row
    }

    private fun svg(src: String?, sizeDp: Int, color: Int): View {
        val iv = ImageView(ctx)
        if (src != null) {
            // keys.css: fill none, stroke currentColor 1.75, round caps and joins (only what the root does not set itself)
            val rootTag = src.substringBefore('>')
            val add = listOf("fill" to "none", "stroke" to "currentColor", "stroke-width" to "1.75", "stroke-linecap" to "round", "stroke-linejoin" to "round")
                .filter { (k, _) -> !Regex("\\s$k=").containsMatchIn(rootTag) }.joinToString("") { (k, v) -> "$k=\"$v\" " }
            val s = src.replaceFirst("<svg ", "<svg $add")
            SvgLite.bitmapSrc(s.replace(" aria-hidden=\"true\"", "").replace(" focusable=\"false\"", ""), ctx.dpi(sizeDp), color)?.let { iv.setImageBitmap(it) }
        }
        return iv
    }

    /** Taste (keys.css, Zeilenform der Raumkarte): Glyphe | Name über Zustand | LED; an = Signalrand, offline = gestrichelt. */
    private fun key(n: GHtml.N): View {
        val id = n.a["data-p"] ?: ""
        val on = n.has("on")
        val offline = n.has("off-line")
        val v = object : LinearLayout(ctx) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            val rect = RectF()
            init { setWillNotDraw(false) }
            override fun onDraw(c: Canvas) {
                val sw = ctx.dpf(if (on) 2f else 1f)
                paint.color = if (on) pal.signal else pal.line
                paint.strokeWidth = sw
                paint.pathEffect = if (offline) DashPathEffect(floatArrayOf(ctx.dpf(4f), ctx.dpf(3f)), 0f) else null
                rect.set(sw / 2, sw / 2, width - sw / 2, height - sw / 2)
                c.drawRoundRect(rect, ctx.dpf(8f), ctx.dpf(8f), paint)
                super.onDraw(c)
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dpi(48)
            setPadding(ctx.dpi(10), ctx.dpi(18), ctx.dpi(10), ctx.dpi(18))
            background = GradientDrawable().apply { setColor(pal.cap); cornerRadius = ctx.dpf(8f) }
            if (offline) alpha = 0.7f
        }
        val kg = n.byClass("kg")
        val icon = kg?.find { it.tag == "ha-icon" }?.a?.get("icon")
        val g: View = if (icon != null) IconView(ctx, 22, false).apply { set(icon, pal.ink, false) }
            else svg(kg?.find { it.tag == "svg" }?.text, 24, pal.ink)
        v.addView(g, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val name = n.byClass("kn")?.txt()?.trim() ?: ""
        val state = if (armed == id) hp.optJSONObject("taps")?.optJSONObject(id)?.optString("confirm") ?: "" else n.byClass("ks")?.txt()?.trim() ?: ""
        texts.addView(tv(Style(sp = 16f, weight = 600, color = pal.ink, lines = 3)).apply { text = name; tag = "kn" })
        if (state.isNotEmpty()) texts.addView(tv(Style(sp = 14.7f, color = if (on || armed == id) pal.ink else pal.gr, lines = 2)).apply { text = state }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpi(1) })
        v.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = ctx.dpi(6); rightMargin = ctx.dpi(7) })
        if (n.find { it.has("led") } != null) v.addView(Led(ctx, pal, on), LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)))
        if (id.isNotEmpty()) {
            v.setOnClickListener { tap(id) }
            n.a["data-hold"]?.let { h -> v.setOnLongClickListener { MoreInfo.show(p, h); true } }
        }
        return v
    }

    private class Led(ctx: Context, val pal: Grafit.Pal, val on: Boolean) : View(ctx) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val d = context.resources.displayMetrics.density
            if (on) {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d; paint.color = pal.ink
                c.drawCircle(cx, cy, minOf(cx, cy) - d, paint)
                paint.style = Paint.Style.FILL; paint.color = pal.signal
                c.drawCircle(cx, cy, 4 * d, paint)
            } else {
                paint.style = Paint.Style.FILL; paint.color = pal.gr
                c.drawCircle(cx, cy, 4 * d, paint)
            }
        }
    }

    // ---------- actions ----------

    /** Tippen wie die Karte: Bestätigung (zweimal tippen in 3 s), Dienst, Navigation oder Blatt (HA-Details). */
    private fun tap(id: String) {
        val t = hp.optJSONObject("taps")?.optJSONObject(id)
        if (t == null) { MoreInfo.show(p, id); return }
        val confirm = t.optString("confirm").takeIf { it.isNotEmpty() && it != "null" }
        if (confirm != null && armed != id) {
            armed = id
            rebuild()
            postDelayed({ if (armed == id) { armed = null; rebuild() } }, 3000)
            return
        }
        armed = null
        t.optJSONObject("call")?.let { c ->
            val data = JSONObject(c.optJSONObject("data")?.toString() ?: "{}")
            val ent = data.remove("entity_id")
            val target = if (ent != null) JSONObject().put("entity_id", ent) else null
            p.call("${c.optString("domain")}.${c.optString("service")}", target, data)
            if (confirm != null) rebuild()
            return
        }
        t.optString("nav").takeIf { it.isNotEmpty() && it != "null" }?.let { action("nav", it); return }
        MoreInfo.show(p, id)
    }

    /** data-a der Regionen: nav (Pfad der Ansicht), room-more (Raum-Ansicht), key. */
    private fun action(a: String?, param: String?) {
        when (a) {
            "nav" -> param?.let { navTo(it) }
            "room-more" -> param?.let { navTo("room-$it") }
            "key" -> param?.let { tap(it) }
        }
    }

    private fun navTo(path: String) {
        val dash = p.act.dashboard
        when {
            path.startsWith("/$dash/") || path == "/$dash" -> p.act.navigate(path)
            path.startsWith("/") -> {}   // HA pages (/config/…) do not exist on the display
            else -> p.act.navigate("/$dash/${path.substringAfterLast('/')}")
        }
    }
}
