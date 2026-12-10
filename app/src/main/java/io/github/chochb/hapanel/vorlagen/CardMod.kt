package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * card_mod nach dem Stil-Standard (assets/style-standard.json): `card_mod.style` wird mit demselben Regelleser wie
 * die Theme-Stile ausgewertet ([ThemeCss.styleOf]); Ziele `:host`, `ha-card`, `ha-state-icon`. Jinja wertet HA aus
 * (render_template), danach wird gelesen. Ohne Selektor gilt der Text als `ha-card { … }`.
 * Genutzt werden: background/background-color, border none/0, border-radius, opacity, color, font-size, font-weight
 * (nur ererbender Text), CSS-Variablen (--ha-card-background,
 * --card-background-color, --primary-text-color, --secondary-text-color, --card-mod-icon-color, --mush-rgb-<farbe>).
 */
object CardMod {
    class Style(val css: String, host: ThemeCss.Host = ThemeCss.Host("")) {
        private val src = if (css.contains('{')) css else "ha-card { $css }"
        private val card = ThemeCss.styleOf(src, host, "ha-card")
        private val iconSt = ThemeCss.styleOf(src, host, "ha-state-icon")
        /** Variablen von `:host`, `ha-card` und `ha-state-icon` (spätere Ziele überschreiben). */
        val vars: Map<String, String> = LinkedHashMap<String, String>().also { it.putAll(card.vars); it.putAll(iconSt.vars) }
        val noBorder: Boolean = card.props["border"]?.let { it == "none" || it.startsWith("0") } == true
        private val backgroundRaw: String? = card.props["background"] ?: card.props["background-color"]

        /** Farbe eines CSS-Werts; var(--x) zuerst aus diesem Stil, dann aus dem Theme. */
        fun color(value: String?): Int? {
            if (value.isNullOrBlank()) return null
            return Theme.parse(local(value, 0))
        }

        private fun local(s: String, depth: Int): String {
            if (depth > 8 || !s.contains("var(")) return s
            return LOCAL_VAR.replace(s) { m ->
                vars[m.groupValues[1]]?.let { local(it, depth + 1) } ?: m.value
            }
        }

        fun varColor(name: String): Int? = color(vars[name])

        val background: Int? get() = color(backgroundRaw) ?: varColor("ha-card-background") ?: varColor("card-background-color")
        /** Textfarbe über Variable (wirkt auch dort, wo die Karte eigene Textfarben setzt, z. B. Mushroom). */
        val text: Int? get() = varColor("primary-text-color")
        /** `color` an `ha-card`: erbt nur Text ohne eigene Farbe (z. B. Markdown). */
        val color: Int? get() = color(card.props["color"])
        /** `border-radius` an `ha-card` in dp (erster Wert). */
        val radius: Float? get() = card.props["border-radius"]?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.let { Theme.len(it) }
        /** `opacity` an `ha-card` (0..1, auch Prozent). */
        val opacity: Float? get() = card.props["opacity"]?.let { opacity(it) }

        /** `font-size`/`font-weight` an `ha-card` auf ererbenden Text anwenden (z. B. Markdown). */
        fun applyFont(tv: android.widget.TextView) {
            card.props["font-size"]?.let { tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, Theme.fs(it, tv.textSize / tv.resources.displayMetrics.density)) }
            card.props["font-weight"]?.let { tv.typeface = Theme.typeface(Theme.fw(it, 400)) }
        }
        val secondary: Int? get() = varColor("secondary-text-color")
        val icon: Int? get() = varColor("card-mod-icon-color") ?: color(iconSt.props["color"])

        /** Mushroom-Farbname mit überschriebenem --mush-rgb-<name> ("r, g, b"). */
        fun mushColor(name: String): Int? = vars["mush-rgb-$name"]?.let { color("rgb($it)") }
    }

    /** CSS-opacity (0..1, auch Prozent). */
    fun opacity(v: String): Float? = v.trim().let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100f) else it.toFloatOrNull() }?.coerceIn(0f, 1f)

    private val LOCAL_VAR = Regex("var\\(\\s*--([a-zA-Z0-9_-]+)\\s*\\)")

    fun raw(card: JSONObject): String? = when (val cm = card.opt("card_mod")) {
        is JSONObject -> when (val s = cm.opt("style")) {
            is String -> s
            is JSONObject -> s.optString(".", "").ifEmpty { s.optString("ha-card", "") }.ifEmpty { null }
            else -> null
        }
        else -> null
    }

    /** Stil sofort (ohne Vorlage) bzw. bei jeder Änderung der Vorlage; ohne card_mod nie. */
    fun watch(card: JSONObject, p: Panel, onStyle: (Style) -> Unit) {
        val css = raw(card) ?: return
        val host = ThemeCss.cardHost(card)
        Templates.render(p, css) { onStyle(Style(it, host)) }
    }

    /** Statischer Stil (ohne Jinja) für Stellen, die nicht abonnieren; Vorlagen werden übergangen. */
    fun static(card: JSONObject): Style? = raw(card)?.takeUnless { it.contains("{{") || it.contains("{%") }?.let { Style(it, ThemeCss.cardHost(card)) }
}
