package io.github.chochb.hapanel

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * custom:button-card (custom-cards/button-card v7.0.1), Teilnachbau nach src/button-card.ts und styles.ts.
 * Karte: Innenabstand 4 % der Breite oben/unten, Schrift 1.2rem (16,8), Zeilen „normal“; Raster je layout
 * (vertical, icon_name_state, name_state, icon_name, icon_state, icon_label, icon_name_state2nd, icon_state_name2nd)
 * mit Spalten 40 % / 1fr und Zeilen 1fr/min-content wie die CSS-Regeln (inkl. no-icon/no-name/no-state/no-label).
 * Symbol: Breite size (Standard 40 %) der Symbolzelle, quadratisch bzw. auf die Zellhöhe begrenzt.
 * Farben wie _cardHtml/_buildCssColorAttribute (color, auto/auto-no-temperature für Licht, Zustandsfarben, color_type
 * icon/card/label-card/blank-card mit Schriftfarbe nach Hintergrund). Vorlagen button_card_templates (template, auch
 * Liste) aus dem Dashboard. JavaScript-Vorlagen [[[ … ]]] nur einfache Ausdrücke (Literale, entity/states/variables,
 * Vergleich mit ?:, Verkettung mit +); sonst leer. styles: card/icon/name/state/label/img_cell mit einer Auswahl an
 * Eigenschaften (Farben, Größen, Schrift, Innenabstand, Radius, justify-self). Nicht umgesetzt: custom_fields, lock,
 * protect, tooltip, spinner, live_stream, extra_styles, grid-Stile, press/release-Aktionen.
 */
object ButtonCustomCard : CardType {
    override val types = setOf("custom:button-card")

    override val specs = mapOf(
        "custom:button-card" to """
            {
              "keys": [
                "template",
                "entity",
                "name",
                "icon",
                "color_type",
                "color",
                "size",
                "aspect_ratio",
                "tap_action",
                "hold_action",
                "double_tap_action",
                "icon_tap_action",
                "icon_hold_action",
                "icon_double_tap_action",
                "show_name",
                "show_state",
                "show_icon",
                "show_units",
                "show_entity_picture",
                "show_last_changed",
                "show_label",
                "label",
                "numeric_precision",
                "entity_picture",
                "units",
                "state_display",
                "state",
                "styles",
                "confirmation",
                "layout",
                "variables",
                "card_size",
                "section_mode",
                "hidden",
                "rotate",
                "update_timer",
                "triggers_update"
              ],
              "partial": ["styles", "state", "variables", "hidden"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject): SectionGrid.LP =
        if (card.optBoolean("section_mode")) SectionGrid.LP(6, 2) else SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject): SectionGrid.LP =
        if (card.optBoolean("section_mode")) SectionGrid.LP(1, 1) else SectionGrid.LP(0, 0)

    override fun create(card: JSONObject, p: Panel): View? = V(p, resolve(card, p.act.dashboardConfig()?.optJSONObject("button_card_templates")))

    private const val FONT = 16.8f  // 1.2rem

    // --- Vorlagen ---
    private fun mergeStyles(a: JSONObject?, b: JSONObject?): JSONObject? {
        if (a == null) return b; if (b == null) return a
        val out = JSONObject(a.toString())
        for (k in b.keys()) {
            val av = out.opt(k); val bv = b.opt(k)
            if (av is JSONArray && bv is JSONArray) { val n = JSONArray(av.toString()); for (i in 0 until bv.length()) n.put(bv.opt(i)); out.put(k, n) }
            else if (av is JSONObject && bv is JSONObject) out.put(k, mergeStyles(av, bv)) else out.put(k, bv)
        }
        return out
    }

    private fun mergeStates(a: JSONArray?, b: JSONArray?): JSONArray? {
        if (a == null) return b; if (b == null) return a
        val out = JSONArray()
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { JSONObject(it.toString()) }.toMutableList()
        for (i in 0 until b.length()) {
            val e = b.optJSONObject(i) ?: continue
            val key = e.opt("id") ?: e.opt("value")
            val hit = list.indexOfFirst { (it.opt("id") ?: it.opt("value")) == key && key != null }
            if (hit >= 0) list[hit] = deep(list[hit], e) else list += e
        }
        list.forEach { out.put(it) }
        return out
    }

    private fun deep(a: JSONObject, b: JSONObject): JSONObject {
        val out = JSONObject(a.toString())
        for (k in b.keys()) {
            val av = out.opt(k); val bv = b.opt(k)
            when {
                k == "styles" -> out.put(k, mergeStyles(av as? JSONObject, bv as? JSONObject))
                k == "state" -> out.put(k, mergeStates(av as? JSONArray, bv as? JSONArray))
                av is JSONObject && bv is JSONObject -> out.put(k, deep(av, bv))
                else -> out.put(k, bv)
            }
        }
        return out
    }

    fun resolve(card: JSONObject, tpls: JSONObject?, depth: Int = 0): JSONObject {
        val t = card.opt("template") ?: return card
        if (tpls == null || depth > 10) return card
        val names = when (t) { is JSONArray -> (0 until t.length()).map { t.optString(it) }; else -> listOf(t.toString()) }
        var base = JSONObject()
        for (n in names) tpls.optJSONObject(n)?.let { base = deep(base, resolve(it, tpls, depth + 1)) }
        val own = JSONObject(card.toString()).apply { remove("template") }
        return deep(base, own)
    }

    @SuppressLint("ViewConstructor")
    private class V(private val p: Panel, private val cfg: JSONObject) : ViewGroup(p.act) {
        private val ctx = p.act
        private val eid = cfg.optString("entity").takeIf { it.isNotEmpty() && !cfg.isNull("entity") }
        private val layout = cfg.optString("layout").ifEmpty { "vertical" }
        private val colorType = cfg.optString("color_type").ifEmpty { "icon" }
        private val section = cfg.optBoolean("section_mode", false)
        private var iconView: View? = null
        private var nameV: TextView? = null
        private var stateV: TextView? = null
        private var labelV: TextView? = null
        private var areas: List<String> = emptyList()
        private var cols: List<Float> = listOf(1f)  // >0 Anteil 0..1 fester Breite, 0 = 1fr
        private var rows: List<String> = emptyList()  // "fr" | "min"
        private val alignOf = HashMap<Char, Int>()
        private var iconFrac = 0.4f
        private var iconPx: Int? = null
        private var cardHeightDp: Float? = null
        private var anim: ObjectAnimator? = null
        private val tick = Runnable { render(); schedule() }

        init {
            clipChildren = true
            eid?.let { p.bind(it) { render() } }
            cfg.optJSONArray("triggers_update")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() && it != "all" }?.let { p.bind(it) { render() } } }
            render()
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); schedule(); anim?.start() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick); anim?.cancel() }
        private fun schedule() {
            removeCallbacks(tick)
            val t = cfg.optInt("update_timer", 0)
            if (t > 0) postDelayed(tick, t * 1000L) else if (cfg.optBoolean("show_last_changed")) postDelayed(tick, 60_000L)
        }

        private fun st(): EntityState? = eid?.let { p.state(it) }

        // --- Vorlagen [[[ … ]]] (einfache Ausdrücke) ---
        private fun tpl(v: Any?): Any? {
            if (v !is String) return v
            val s = v.trim()
            if (!(s.startsWith("[[[") && s.endsWith("]]]"))) return v
            var body = s.substring(3, s.length - 3).trim()
            body = body.removePrefix("return").trim().removeSuffix(";").trim()
            return expr(body)
        }

        private fun expr(e0: String): Any? {
            val e = e0.trim()
            // Bedingung ? a : b (oberste Ebene, ohne Klammern)
            topLevel(e, '?')?.let { q ->
                val c = topLevel(e.substring(q + 1), ':')?.let { it + q + 1 } ?: return null
                val cond = cond(e.substring(0, q))
                return expr(if (cond == true) e.substring(q + 1, c) else e.substring(c + 1))
            }
            // Verkettung a + b
            val parts = splitTop(e, '+')
            if (parts.size > 1) {
                val vals = parts.map { atom(it) }
                return if (vals.all { it is Number }) vals.sumOf { (it as Number).toDouble() } else vals.joinToString("") { jsText(it) }
            }
            return atom(e)
        }

        private fun cond(e: String): Boolean? {
            val m = Regex("^(.+?)\\s*(===|!==|==|!=|>=|<=|>|<)\\s*(.+)$").find(e.trim()) ?: return truthy(atom(e))
            val l = atom(m.groupValues[1]); val r = atom(m.groupValues[3])
            val ln = (l as? Number)?.toDouble() ?: l?.toString()?.toDoubleOrNull()
            val rn = (r as? Number)?.toDouble() ?: r?.toString()?.toDoubleOrNull()
            return when (m.groupValues[2]) {
                "===", "==" -> if (ln != null && rn != null) ln == rn else jsText(l) == jsText(r)
                "!==", "!=" -> if (ln != null && rn != null) ln != rn else jsText(l) != jsText(r)
                else -> if (ln == null || rn == null) null else when (m.groupValues[2]) { ">" -> ln > rn; "<" -> ln < rn; ">=" -> ln >= rn; else -> ln <= rn }
            }
        }

        private fun truthy(v: Any?) = !(v == null || v == false || v == "" || v == 0 || v == 0.0 || v == JSONObject.NULL)

        private fun topLevel(e: String, ch: Char): Int? {
            var d = 0; var q: Char? = null
            for (i in e.indices) {
                val c = e[i]
                if (q != null) { if (c == q) q = null; continue }
                when (c) { '\'', '"', '`' -> q = c; '(', '[' -> d++; ')', ']' -> d--; else -> if (c == ch && d == 0) return i }
            }
            return null
        }

        private fun splitTop(e: String, ch: Char): List<String> {
            val out = ArrayList<String>(); var start = 0; var rest = e
            while (true) { val i = topLevel(rest, ch) ?: break; out += rest.substring(0, i); rest = rest.substring(i + 1) }
            out += rest
            return out.map { it.trim() }.also { start = 0 }
        }

        private fun atom(a0: String): Any? {
            val a = a0.trim().removeSurrounding("(", ")").trim()
            if (a.length >= 2 && (a[0] == '\'' || a[0] == '"' || a[0] == '`') && a.last() == a[0]) return a.substring(1, a.length - 1)
            a.toDoubleOrNull()?.let { return it }
            if (a == "true") return true; if (a == "false") return false; if (a == "null" || a == "undefined") return null
            Regex("^(?:hass\\.)?states\\[['\"]([\\w.]+)['\"]\\]\\.(state|attributes\\.([\\w.]+))$").find(a)?.let { m ->
                val s = p.state(m.groupValues[1]) ?: return null
                return if (m.groupValues[2] == "state") s.state else path(s.attrs, m.groupValues[3])
            }
            Regex("^entity\\.(state|attributes\\.([\\w.]+)|entity_id)$").find(a)?.let { m ->
                val s = st() ?: return null
                return when (m.groupValues[1]) { "state" -> s.state; "entity_id" -> eid; else -> path(s.attrs, m.groupValues[2]) }
            }
            Regex("^variables\\.([\\w.]+)$").find(a)?.let { m -> return tpl(path(cfg.optJSONObject("variables"), m.groupValues[1])) }
            return null
        }

        private fun path(o: JSONObject?, k: String): Any? {
            var cur: Any? = o
            for (s in k.split('.')) cur = (cur as? JSONObject)?.let { if (it.has(s) && !it.isNull(s)) it.opt(s) else null }
            return cur
        }

        private fun str(v: Any?): String? = tpl(v)?.let { if (it == JSONObject.NULL) null else jsText(it) }

        // --- Zustand aus state[] ---
        private fun matching(): JSONObject? {
            val arr = cfg.optJSONArray("state") ?: return null
            val s = st()
            var def: JSONObject? = null
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val op = e.optString("operator")
                val v = tpl(e.opt("value"))
                val state = s?.state
                val hit = when (op) {
                    "" , "==" -> state != null && v != null && looseEq(state, v)
                    "!=" -> state != null && !looseEq(state, v)
                    "<", "<=", ">", ">=" -> {
                        val a = state?.toDoubleOrNull(); val b = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull()
                        if (a == null || b == null) false else when (op) { "<" -> a < b; "<=" -> a <= b; ">" -> a > b; else -> a >= b }
                    }
                    "regex" -> state != null && v != null && try { Regex(v.toString()).containsMatchIn(state) } catch (x: Exception) { false }
                    "template" -> truthy(v)
                    "default" -> { def = e; false }
                    else -> false
                }
                if (hit) return e
            }
            return def
        }

        private fun looseEq(state: String, v: Any?): Boolean {
            val n = (v as? Number)?.toDouble()
            return if (n != null) state.toDoubleOrNull() == n else state == jsText(v)
        }

        // --- Farben ---
        private fun cssColor(s: String?): Int? = s?.let { StateColor.named(it) ?: Theme.parse(it) ?: Templates.parseColor(it) }

        private fun lightColor(useTemp: Boolean): Int {
            val s = st() ?: return C.TEXT
            if (StateColor.isActive(eid!!, s)) {
                var c: Int = s.attrs.optJSONArray("rgb_color")?.let { Color.rgb(it.optInt(0), it.optInt(1), it.optInt(2)) }
                    ?: run {
                        val ct = s.attrs.optDouble("color_temp", Double.NaN); val mn = s.attrs.optDouble("min_mireds", Double.NaN); val mx = s.attrs.optDouble("max_mireds", Double.NaN)
                        if (useTemp && !ct.isNaN() && !mn.isNaN() && !mx.isNaN()) tempColor(ct, mn, mx) else StateColor.stateColor(eid!!, s) ?: C.TEXT
                    }
                val br = s.attrs.optDouble("brightness", Double.NaN)
                if (!br.isNaN() && br > 0) {
                    // applyBrightnessToColor: Helligkeit (brightness+245)/5 % auf HSV-V
                    val hsv = FloatArray(3); Color.colorToHSV(c, hsv); hsv[2] = (hsv[2] * ((br + 245) / 5 / 100)).toFloat().coerceIn(0f, 1f)
                    c = Color.HSVToColor(Color.alpha(c), hsv)
                }
                return c
            }
            return StateColor.stateColor(eid!!, s) ?: C.TEXT
        }

        private fun tempColor(cur: Double, mn: Double, mx: Double): Int {
            val mix = ((cur - mn) / (mx - mn) * 100)
            fun m(a: Int, b: Int, t: Double) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).roundToInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).roundToInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).roundToInt())
            val hi = Color.rgb(255, 160, 0); val lo = Color.rgb(166, 209, 255)
            return if (mix < 50) m(lo, Color.WHITE, mix / 50) else m(Color.WHITE, hi, (mix - 50) / 50)
        }

        private fun stateCss(): Int? {
            val s = st() ?: return null
            if (s.state == "unavailable") return StateColor.stateColor(eid!!, s)
            val active = StateColor.isActive(eid!!, s)
            if ((colorType == "card" || colorType == "label-card") && !active) return Theme.color(arrayOf("ha-card-background", "card-background-color"), C.TILE)
            // :host { --state-inactive-color: var(--state-icon-color) } der Karte
            if (!active && Ha.domain(eid) in StateColor.COLORED) {
                val d = Ha.domain(eid); val key = s.state.replace(Regex("[^a-z0-9]+"), "_")
                return Theme.colorOrNull("state-$d-$key-color") ?: Theme.colorOrNull("state-$d-inactive-color")
                    ?: Theme.color("state-icon-color", C.TEXT)
            }
            return StateColor.stateColor(eid!!, s)
                ?: if (colorType == "card" || colorType == "label-card") Theme.color(arrayOf("ha-card-background", "card-background-color"), C.TILE) else null
        }

        private fun color(cs: JSONObject?): Int {
            val auto = setOf("auto", "auto-no-temperature")
            // Wie button-card 7.0.1: color wird ungeprüft als CSS übernommen, eine [[[ … ]]]-Vorlage ist dort ungültiges CSS
            // (Symbol erbt die Schriftfarbe) – daher hier nicht auswerten.
            val csc = cs?.optString("color")?.takeIf { it.isNotEmpty() && !cs.isNull("color") }
            val cc = cfg.optString("color").takeIf { it.isNotEmpty() && !cfg.isNull("color") }
            if (csc != null && csc !in auto) return cssColor(csc) ?: C.TEXT
            if (cc != null && cc !in auto) {
                val s = st()
                return if (s != null) { if (StateColor.isActive(eid!!, s)) cssColor(cc) ?: C.TEXT else stateCss() ?: C.TEXT } else cssColor(cc) ?: C.TEXT
            }
            var v = csc ?: cc ?: ""
            if (v in auto && (eid == null || Ha.domain(eid) != "light")) v = ""
            return when {
                v in auto -> lightColor(v != "auto-no-temperature")
                st() != null -> stateCss() ?: C.TEXT
                else -> C.TEXT
            }
        }

        /** getFontColorBasedOnBackgroundColor: hell (225) oder dunkel (28) nach Kontrast. */
        private fun fontOn(bg: Int): Int {
            fun lin(c: Int): Double { val x = c / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            fun lum(c: Int) = 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))
            val b = lum(bg)
            val light = Color.rgb(225, 225, 225); val dark = Color.rgb(28, 28, 28)
            if (b == 0.0) return light
            val ll = lum(light); val dl = lum(dark)
            val wc = (max(b, ll) + 0.05) / min(b, ll + 0.05)
            val bc = (max(b, dl) + 0.05) / min(b, dl + 0.05)
            return if (wc > bc) light else dark
        }

        // --- Stile ---
        private fun style(cs: JSONObject?, part: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            fun add(a: JSONArray?) { if (a != null) for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> for (k in o.keys()) str(o.opt(k))?.let { out[k] = it } } }
            add(cfg.optJSONObject("styles")?.optJSONArray(part))
            add(cs?.optJSONObject("styles")?.optJSONArray(part))
            return out
        }

        private fun lenDp(v: String?, ref: Float): Float? {
            val m = Regex("^(-?\\d+(?:\\.\\d+)?)(px|%|rem|em)?$").find(v?.trim() ?: return null) ?: return null
            val n = m.groupValues[1].toFloat()
            return when (m.groupValues[2]) { "%" -> n / 100f * ref; "rem" -> n * 14f; "em" -> n * FONT; else -> n }
        }

        private fun applyText(tv: TextView, s: Map<String, String>) {
            s["color"]?.let { cssColor(it) }?.let { tv.setTextColor(it) }
            s["font-size"]?.let { lenDp(it, FONT) }?.let { tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, it) }
            s["font-weight"]?.let { w -> val n = w.toIntOrNull() ?: if (w == "bold") 700 else 400
                tv.typeface = when { n >= 700 -> Typeface.DEFAULT_BOLD; n >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL); else -> Typeface.DEFAULT } }
            s["opacity"]?.toFloatOrNull()?.let { tv.alpha = it }
            s["text-transform"]?.let { if (it == "uppercase") tv.isAllCaps = true }
            s["padding"]?.let { pd -> val v = pd.split(' ').mapNotNull { lenDp(it, 0f) }.map { ctx.dpi(it.roundToInt()) }
                when (v.size) { 1 -> tv.setPadding(v[0], v[0], v[0], v[0]); 2 -> tv.setPadding(v[1], v[0], v[1], v[0]); 4 -> tv.setPadding(v[3], v[0], v[1], v[2]) } }
            s["justify-self"]?.let { tv.tag = it }
        }

        private fun text(t: String) = TextView(ctx).apply {
            text = t; setTextSize(TypedValue.COMPLEX_UNIT_DIP, FONT); includeFontPadding = false
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }

        private fun stateString(): String? {
            val s = st() ?: return null
            if (!cfg.optBoolean("show_state", false)) return null
            val u = cfg.optString("units").ifEmpty { null }
            val showU = cfg.optBoolean("show_units", true)
            val num = s.state.toDoubleOrNull()
            val prec = if (cfg.has("numeric_precision")) cfg.optInt("numeric_precision") else null
            if (num != null && (prec != null || u != null || !showU)) {
                val nf = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { if (prec != null) { minimumFractionDigits = prec; maximumFractionDigits = prec } else maximumFractionDigits = 3 }
                val unit = if (!showU) null else u ?: s.attrs.optString("unit_of_measurement").ifEmpty { null }
                return nf.format(num) + (unit?.let { " $it" } ?: "")
            }
            val t = Ha.stateText(eid!!, s)
            if (!showU) s.attrs.optString("unit_of_measurement").takeIf { it.isNotEmpty() }?.let { return t.removeSuffix(it).trim() }
            return t
        }

        fun render() {
            removeAllViews(); anim?.cancel(); anim = null
            val s = st()
            // hidden (Wert oder Vorlage)
            val hidden = tpl(cfg.opt("hidden"))
            visibility = if (truthy(hidden)) GONE else VISIBLE
            val cs = matching()
            val col = color(cs)
            val cardStyle = style(cs, "card")

            // Hintergrund und Schriftfarbe
            var textColor = C.TEXT
            var iconColor = col
            val bgFill: Int
            when (colorType) {
                "card", "label-card" -> { bgFill = col; textColor = fontOn(col); iconColor = textColor }
                "blank-card" -> { bgFill = Color.TRANSPARENT }
                else -> bgFill = C.TILE
            }
            val bgCss = cardStyle["background-color"] ?: cardStyle["background"]
            val fill = bgCss?.let { cssColor(it) } ?: bgFill
            cardStyle["color"]?.let { cssColor(it) }?.let { textColor = it; if (colorType == "card" || colorType == "label-card") iconColor = it }
            val radius = cardStyle["border-radius"]?.let { lenDp(it, 0f) }
            background = if (colorType == "blank-card") null else cardBg(ctx, fill, cardStyle["border"] != "none", radius)
            clipToOutline = background != null
            cardHeightDp = cardStyle["height"]?.let { lenDp(it, 0f) }

            // Inhalt
            val showIcon = cfg.optBoolean("show_icon", true)
            val iconName = str(cs?.opt("icon")) ?: str(cfg.opt("icon"))
            val pic = if (cfg.optBoolean("show_entity_picture", false)) str(cs?.opt("entity_picture")) ?: str(cfg.opt("entity_picture")) ?: s?.attrs?.optString("entity_picture")?.ifEmpty { null } else null
            val iconStyle = style(cs, "icon")
            iconColor = iconStyle["color"]?.let { cssColor(it) } ?: iconColor
            iconFrac = (iconStyle["width"] ?: str(cfg.opt("size")) ?: "40%").let { w -> if (w.endsWith("%")) (w.dropLast(1).toFloatOrNull() ?: 40f) / 100f else -1f }
            iconPx = if (iconFrac < 0) lenDp(iconStyle["width"] ?: str(cfg.opt("size")), 0f)?.let { ctx.dpi(it.roundToInt()) } else null
            iconView = when {
                pic != null -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; Images.load(pic, this, ctx.dpi(200)) }
                showIcon && (iconName != null || s != null) -> IconGlyph(ctx).apply {
                    icon = iconName ?: eid?.let { e -> if (Ha.domain(e) == "input_select" && s?.attrs?.optString("icon").isNullOrEmpty()) "mdi:format-list-bulleted" else Ha.icon(e, s) } ?: ""
                    color = iconColor; bind()
                }
                else -> null
            }
            val rotate = cs?.optBoolean("spin", false) == true || cfg.optBoolean("rotate", false) && cs?.optBoolean("rotate", true) != false
            if (rotate) iconView?.let { v -> anim = ObjectAnimator.ofFloat(v, "rotation", 0f, 360f).apply { duration = 2000; repeatCount = ObjectAnimator.INFINITE; interpolator = LinearInterpolator(); if (isAttachedToWindow) start() } }

            val name = if (!cfg.optBoolean("show_name", true)) null else
                str(cs?.opt("name")) ?: str(cfg.opt("name")) ?: s?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: eid?.substringAfter('.')
            val stateDisplay = if (cfg.optBoolean("show_state", false)) str(cs?.opt("state_display")) ?: str(cfg.opt("state_display")) else null
            val stateStr = stateDisplay ?: stateString()
            val labelStr = if (cfg.optBoolean("show_last_changed") && s != null) {
                DateUtils.getRelativeTimeSpanString((s.lc * 1000).toLong(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            } else if (cfg.optBoolean("show_label", false)) str(cs?.opt("label")) ?: str(cfg.opt("label")) else null
            val (n, st2) = if (layout == "icon_name_state" || layout == "name_state")
                (if (stateStr != null) (if (name != null) "$name: $stateStr" else stateStr) else name) to null else name to stateStr

            nameV = n?.let { text(it).apply { setTextColor(textColor); applyText(this, style(cs, "name")) } }
            stateV = st2?.let { text(it).apply { setTextColor(textColor); applyText(this, style(cs, "state")) } }
            labelV = labelStr?.let { text(it).apply { setTextColor(textColor); applyText(this, style(cs, "label")) } }
            cardStyle["font-size"]?.let { lenDp(it, FONT) }?.let { fs -> listOfNotNull(nameV, stateV, labelV).forEach { tv -> if (style(cs, "name")["font-size"] == null) tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, fs) } }
            listOfNotNull(iconView, nameV, stateV, labelV).forEach { addView(it) }

            gridFor(iconView != null, nameV != null, stateV != null, labelV != null)
            setupActions(s)
            requestLayout(); invalidate()
        }

        private fun gridFor(icon: Boolean, name: Boolean, state: Boolean, label: Boolean) {
            alignOf.clear()
            when (layout) {
                "icon_name_state" -> { areas = listOf("in", "ll"); cols = listOf(0.4f, 0f); rows = listOf("fr", "min") }
                "icon_name" -> { areas = listOf("in", "ss", "ll"); cols = listOf(0.4f, 0f); rows = listOf("fr", "min", "min") }
                "icon_state" -> { areas = listOf("is", "nn", "ll"); cols = listOf(0.4f, 0f); rows = listOf("fr", "min", "min") }
                "icon_label" -> { areas = listOf("il", "nn", "ss"); cols = listOf(0.4f, 0f); rows = listOf("fr", "min", "min") }
                "icon_name_state2nd" -> if (!label) { areas = listOf("in", "is"); cols = listOf(0.4f, 0f); rows = listOf("fr", "fr"); alignOf['n'] = Gravity.BOTTOM; alignOf['s'] = Gravity.TOP }
                    else { areas = listOf("in", "is", "il"); cols = listOf(0.4f, 0f); rows = listOf("fr", "min", "fr"); alignOf['n'] = Gravity.BOTTOM; alignOf['l'] = Gravity.TOP }
                "icon_state_name2nd" -> if (!label) { areas = listOf("is", "in"); cols = listOf(0.4f, 0f); rows = listOf("fr", "fr"); alignOf['s'] = Gravity.BOTTOM; alignOf['n'] = Gravity.TOP }
                    else { areas = listOf("is", "in", "il"); cols = listOf(0.4f, 0f); rows = listOf("fr", "min", "fr"); alignOf['s'] = Gravity.BOTTOM; alignOf['l'] = Gravity.TOP }
                "name_state" -> if (icon) { areas = listOf("i", "n", "l"); cols = listOf(1f); rows = listOf("fr", "min", "min") }
                    else if (label) { areas = listOf("n", "l"); cols = listOf(1f); rows = listOf("fr", "fr"); alignOf['n'] = Gravity.BOTTOM; alignOf['l'] = Gravity.TOP }
                    else { areas = listOf("n"); cols = listOf(1f); rows = listOf("fr") }
                else -> if (icon) { areas = listOf("i", "n", "s", "l"); cols = listOf(1f); rows = listOf("fr", "min", "min", "min") }
                    else {
                        val present = listOf('n' to name, 's' to state, 'l' to label).filter { it.second }.map { it.first }
                        val full = listOf('n', 's', 'l').filter { it in present || present.size == 3 }
                        areas = full.map { it.toString() }; cols = listOf(1f)
                        rows = when (full.size) { 3 -> listOf("fr", "min", "fr"); 2 -> listOf("fr", "fr"); else -> listOf("fr") }
                        if (full.size == 3) { alignOf['n'] = Gravity.BOTTOM; alignOf['l'] = Gravity.TOP }
                        if (full.size == 2) { alignOf[full[0]] = Gravity.BOTTOM; alignOf[full[1]] = Gravity.TOP }
                    }
            }
            if (section && (layout == "vertical" || layout == "name_state") && icon) rows = listOf("auto") + rows.drop(1)
        }

        private fun setupActions(s: EntityState?) {
            val defTap = if (eid != null) "toggle" else "none"
            val tap = cfg.optJSONObject("tap_action")
            val conf = str(cfg.opt("confirmation"))
            val card = if (conf != null && tap != null && !tap.has("confirmation")) JSONObject(cfg.toString()).apply { put("tap_action", JSONObject(tap.toString()).put("confirmation", JSONObject().put("text", conf))) } else cfg
            val clickable = p.actionOf(tap, defTap) != "none" || p.actionOf(cfg.optJSONObject("hold_action"), "none") != "none" || p.actionOf(cfg.optJSONObject("double_tap_action"), "none") != "none"
            if (clickable) attachActions(this, p, card, eid, defTap, defHold = "none") else { setOnTouchListener(null); isClickable = false }
            val iv = iconView ?: return
            if (cfg.has("icon_tap_action") || cfg.has("icon_hold_action") || cfg.has("icon_double_tap_action")) attachActions(iv, p, cfg, eid, "none", prefix = "icon_", defHold = "none")
        }

        // --- Raster ---
        private val cellRect = HashMap<Char, IntArray>()

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val dens = resources.displayMetrics.density
            val padV = (w / dens * 0.04f * dens).roundToInt()  // padding 4 % 0
            val fixedH: Int? = cardHeightDp?.let { (it * dens).roundToInt() }
                ?: cfg.optString("aspect_ratio").takeIf { it.isNotEmpty() }?.let { ar ->
                    val r = ar.split('/', ':').mapNotNull { it.trim().toFloatOrNull() }
                    val q = if (r.size == 2 && r[1] != 0f) r[0] / r[1] else r.firstOrNull() ?: 1f
                    (w / q).roundToInt()
                }
                ?: if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY && section) MeasureSpec.getSize(hSpec) else null
            val bw = Math.round(ctx.dpf(Theme.cardBorderWidth()))
            val cw = w - 2 * bw
            val colW = cols.map { if (it > 0f && cols.size > 1) (cw * it).roundToInt() else 0 }.toMutableList()
            if (cols.size > 1) colW[1] = cw - colW[0] else colW[0] = cw
            // Inhalt messen
            fun views(c: Char): View? = when (c) { 'i' -> iconView; 'n' -> nameV; 's' -> stateV; 'l' -> labelV; else -> null }
            val nRows = areas.size
            val content = IntArray(nRows)
            val iconCellW = areas.indices.firstNotNullOfOrNull { r -> areas[r].indexOf('i').takeIf { it >= 0 } }?.let { colW[it] } ?: cw
            val iconW = iconPx ?: (iconCellW * (if (iconFrac > 0) iconFrac else 0.4f)).roundToInt()
            for (r in 0 until nRows) {
                val seen = HashSet<Char>()
                for ((ci, c) in areas[r].withIndex()) {
                    if (!seen.add(c)) continue
                    val v = views(c) ?: continue
                    val span = areas[r].count { it == c }
                    val width = (ci until ci + span).sumOf { colW.getOrElse(it) { 0 } }
                    if (c == 'i') { v.measure(MeasureSpec.makeMeasureSpec(iconW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(iconW, MeasureSpec.EXACTLY))
                        // über mehrere Zeilen: Höhe zählt nur einmal (erste Zeile)
                        if (r == 0 || areas[r - 1][ci] != 'i') { if (areas.getOrNull(r + 1)?.getOrNull(ci) != 'i') content[r] = max(content[r], iconW) }
                    } else {
                        v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                        content[r] = max(content[r], v.measuredHeight)
                    }
                }
            }
            val heights = IntArray(nRows)
            // im festen Kasten füllt auch eine auto-Zeile (Symbol in section_mode) den Rest
            val frRows = rows.indices.filter { rows[it] == "fr" || (rows[it] == "auto" && fixedH != null) }
            if (section && iconView != null && nameV != null && (layout == "vertical" || layout == "name_state")) {
                val ni = areas.indexOfFirst { it.contains('n') }; if (ni >= 0) content[ni] += (8 * dens).roundToInt()
            }
            for (r in 0 until nRows) if (r !in frRows) heights[r] = content[r]
            val innerFixed = fixedH?.let { it - 2 * padV - 2 * bw }
            if (innerFixed != null) {
                val rest = max(0, innerFixed - heights.sum())
                frRows.forEach { heights[it] = if (frRows.isEmpty()) 0 else rest / frRows.size }
            } else {
                val frSize = frRows.maxOfOrNull { content[it] } ?: 0
                frRows.forEach { heights[it] = frSize }
                // Symbol über mehrere fr-Zeilen
                val iconRows = (0 until nRows).filter { areas[it].contains('i') }
                if (iconRows.size > 1) { val need = iconW - iconRows.sumOf { heights[it] }; if (need > 0) iconRows.filter { rows[it] == "fr" }.let { fr -> fr.forEach { heights[it] += need / max(1, fr.size) } } }
            }
            // Lage der Zellen
            cellRect.clear()
            var y = bw + padV
            for (r in 0 until nRows) {
                var x = bw
                for ((ci, c) in areas[r].withIndex()) {
                    val rect = cellRect.getOrPut(c) { intArrayOf(x, y, x + colW.getOrElse(ci) { 0 }, y + heights[r]) }
                    rect[0] = min(rect[0], x); rect[1] = min(rect[1], y); rect[2] = max(rect[2], x + colW.getOrElse(ci) { 0 }); rect[3] = max(rect[3], y + heights[r])
                    x += colW.getOrElse(ci) { 0 }
                }
                y += heights[r]
            }
            // Symbol in die Zelle einpassen (Glyphe quadratisch, höchstens Zellhöhe)
            cellRect['i']?.let { rc -> iconView?.let { v -> val ih = min(iconW, rc[3] - rc[1]); v.measure(MeasureSpec.makeMeasureSpec(iconW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(0, ih), MeasureSpec.EXACTLY)) } }
            val total = fixedH ?: (y + padV + bw)
            setMeasuredDimension(w, total)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            fun place(v: View?, c: Char) {
                v ?: return
                val rc = cellRect[c] ?: return
                val cw = rc[2] - rc[0]; val ch = rc[3] - rc[1]
                val vw = min(v.measuredWidth, cw)
                val x = when ((v.tag as? String) ?: "center") { "start", "left" -> rc[0]; "end", "right" -> rc[2] - vw; else -> rc[0] + (cw - vw) / 2 }
                val top = if (c == 'n' && section && iconView != null && (layout == "vertical" || layout == "name_state")) (8 * resources.displayMetrics.density).roundToInt() else 0
                val y = when (alignOf[c]) { Gravity.BOTTOM -> rc[3] - v.measuredHeight; Gravity.TOP -> rc[1] + top; else -> rc[1] + top + (ch - top - v.measuredHeight) / 2 }
                v.layout(x, y, x + vw, y + v.measuredHeight)
            }
            place(iconView, 'i'); place(nameV, 'n'); place(stateV, 's'); place(labelV, 'l')
        }
    }

    /** ha-state-icon mit --mdc-icon-size 100 %: MDI-Glyphe so groß wie das kleinere Maß der View (Fremdsymbole ios:/phu: über IconView). */
    private class IconGlyph(ctx: Context) : android.widget.FrameLayout(ctx) {
        var icon: String = ""
        var color: Int = Color.WHITE
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Mdi.typeface; textAlign = android.graphics.Paint.Align.CENTER }
        private var custom: IconView? = null
        init { setWillNotDraw(false) }
        fun bind() {
            removeAllViews(); custom = null
            if (CustomIcons.shape(icon) != null) custom = IconView(context, 24, false).apply { set(icon, color, false) }.also { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
        }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            custom?.setTextSize(TypedValue.COMPLEX_UNIT_PX, min(w, h).toFloat())
        }
        override fun onDraw(c: android.graphics.Canvas) {
            if (custom != null) return
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val g = Mdi.glyph(icon) ?: Mdi.glyph("mdi:circle-outline") ?: return
            paint.textSize = s; paint.color = color
            val fm = paint.fontMetrics
            c.drawText(g, width / 2f, height / 2f - (fm.ascent + fm.descent) / 2f, paint)
        }
    }
}
