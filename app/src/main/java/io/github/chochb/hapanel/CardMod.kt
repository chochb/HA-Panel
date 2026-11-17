package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * card_mod (Teilmenge): Hintergrund, "border: none" und CSS-Variablen aus `card_mod.style`,
 * auch mit Jinja (wird wie bei card_mod über render_template ausgewertet).
 * Ausgewertet werden: background/background-color, --ha-card-background, --card-background-color,
 * --primary-text-color, --secondary-text-color, --card-mod-icon-color, --mush-rgb-<farbe>, border: none.
 * Übriges CSS (Schrift, Abstände, Selektoren) bleibt unbeachtet.
 */
object CardMod {
    class Style(val css: String) {
        val vars: Map<String, String> = LinkedHashMap<String, String>().also { m ->
            for (r in VAR.findAll(css)) m[r.groupValues[1]] = r.groupValues[2].trim().removeSuffix("!important").trim()
        }
        val noBorder: Boolean = NO_BORDER.containsMatchIn(css)
        private val backgroundRaw: String? = BACKGROUND.find(css)?.groupValues?.get(1)?.trim()?.removeSuffix("!important")?.trim()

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
        val text: Int? get() = varColor("primary-text-color")
        val secondary: Int? get() = varColor("secondary-text-color")
        val icon: Int? get() = varColor("card-mod-icon-color")

        /** Mushroom-Farbname mit überschriebenem --mush-rgb-<name> ("r, g, b"). */
        fun mushColor(name: String): Int? = vars["mush-rgb-$name"]?.let { color("rgb($it)") }
    }

    private val VAR = Regex("--([a-zA-Z0-9_-]+)\\s*:\\s*([^;}]+)")
    private val LOCAL_VAR = Regex("var\\(\\s*--([a-zA-Z0-9_-]+)\\s*\\)")
    private val NO_BORDER = Regex("(^|[;{\\s])border\\s*:\\s*(none|0(px)?)\\s*(!important)?\\s*[;}]")
    private val BACKGROUND = Regex("(?<![-\\w])background(?:-color)?\\s*:\\s*([^;}]+)")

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
        Templates.render(p, css) { onStyle(Style(it)) }
    }

    /** Statischer Stil (ohne Jinja) für Stellen, die nicht abonnieren; Vorlagen werden übergangen. */
    fun static(card: JSONObject): Style? = raw(card)?.takeUnless { it.contains("{{") || it.contains("{%") }?.let { Style(it) }
}
