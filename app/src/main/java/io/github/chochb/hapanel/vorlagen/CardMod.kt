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
    class Style(raw: String, private val host: ThemeCss.Host = ThemeCss.Host("")) {
        /** Gerenderter Stil mit aufgelöstem `ha-tile-info$`-Teil (immer mit Selektoren). */
        val css: String = expand(raw)
        private val src = css
        private val card = ThemeCss.styleOf(src, host, "ha-card")
        private val iconSt = ICON_TARGETS.map { ThemeCss.styleOf(src, host, it) }.let { l -> ThemeCss.Style(l.fold(emptyMap()) { a, b -> a + b.vars }, l.fold(emptyMap()) { a, b -> a + b.props }) }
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
        val icon: Int? get() = varColor("card-mod-icon-color") ?: color(iconSt.vars["tile-icon-color"]) ?: color(iconSt.props["color"])

        /** Mushroom-Farbname mit überschriebenem --mush-rgb-<name> ("r, g, b"). */
        fun mushColor(name: String): Int? = vars["mush-rgb-$name"]?.let { color("rgb($it)") }

        /** ab 3.2.1b5 (Card Style Studio): Stil eines weiteren Ziels (`ha-gauge`, `container`, …) dieser Karte. */
        fun sub(target: String, h: ThemeCss.Host = host): ThemeCss.Style = ThemeCss.styleOf(src, h, target)

        /**
         * ab 3.4.4b4 (#83): Variablen für eine Kachelfunktion dieser Karte, wie sie ha-control-button/ha-control-select lesen
         * (--control-button-background-color …). `background`/`color` an der Taste werden zu diesen Variablen; der
         * deaktivierte Zustand steht unter `hp-disabled-…`, `color` an ha-control-select unter `hp-control-select-color`.
         */
        fun feature(type: String): Map<String, String> {
            if (!css.contains("hpfeat-")) return emptyMap()
            val out = LinkedHashMap<String, String>()
            fun button(st: ThemeCss.Style, pre: String) {
                for (k in BUTTON_VARS) st.vars[k]?.let { out[pre + k] = it }
                (st.props["background"] ?: st.props["background-color"])?.let { bg ->
                    out[pre + "control-button-background-color"] = bg
                    out[pre + "control-button-background-opacity"] = cssAlpha(local(bg, 0)).toString()
                }
                st.props["color"]?.let { out[pre + "control-button-icon-color"] = it }
            }
            button(sub(featTarget(type, "button")), "")
            button(sub(featTarget(type, "button-disabled")), "hp-disabled-")
            val sel = sub(featTarget(type, "select"))
            for (k in SELECT_VARS) sel.vars[k]?.let { out[k] = it }
            (sel.props["background"] ?: sel.props["background-color"])?.let { bg ->
                out["control-select-background"] = bg
                out["control-select-background-opacity"] = cssAlpha(local(bg, 0)).toString()
            }
            sel.props["color"]?.let { out["hp-control-select-color"] = it }
            return out
        }

        /** ab 3.2b6 (Int#40): `animation` an ha-card mit den `@keyframes` des Stils; null = keine (lesbare). */
        val animation: CssAnim.Program? by lazy { CssAnim.program(css, card.props) { color(it) } }
    }

    /** CSS-opacity (0..1, auch Prozent). */
    fun opacity(v: String): Float? = v.trim().let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100f) else it.toFloatOrNull() }?.coerceIn(0f, 1f)

    /** Deckkraft einer CSS-Farbe (rgba/hsla, `/ a`, #rgba/#rrggbbaa, transparent); sonst 1. */
    internal fun cssAlpha(v: String): Float {
        val t = v.trim().lowercase()
        if (t == "transparent") return 0f
        if (t.startsWith("#")) {
            val h = t.removePrefix("#")
            return when (h.length) { 4 -> (h.substring(3).repeat(2).toIntOrNull(16) ?: 255) / 255f; 8 -> (h.substring(6).toIntOrNull(16) ?: 255) / 255f; else -> 1f }
        }
        val m = Regex("^(rgba?|hsla?)\\((.*)\\)$").find(t) ?: return 1f
        val args = m.groupValues[2]
        val a = if (args.contains('/')) args.substringAfter('/').trim() else args.split(',').map { it.trim() }.getOrNull(3) ?: return 1f
        return (if (a.endsWith("%")) a.dropLast(1).toFloatOrNull()?.div(100f) else a.toFloatOrNull())?.coerceIn(0f, 1f) ?: 1f
    }

    private val BUTTON_VARS = listOf("control-button-background-color", "control-button-background-opacity", "control-button-icon-color")
    private val SELECT_VARS = listOf("control-select-background", "control-select-background-opacity", "control-select-color")

    private val featTl = ThreadLocal<Style?>()

    /** ab 3.4.4b4 (#83): [block] mit dem card_mod-Stil dieser Karte für ihre Kachelfunktionen bauen. */
    fun <T> withFeatures(style: Style?, block: () -> T): T {
        val old = featTl.get(); featTl.set(style)
        try { return block() } finally { featTl.set(old) }
    }

    /** Variablen für eine Kachelfunktion der gerade gebauten Karte (leer ohne passende Stile). */
    fun featureVars(type: String): Map<String, String> = featTl.get()?.feature(type) ?: emptyMap()

    private val LOCAL_VAR = Regex("var\\(\\s*--([a-zA-Z0-9_-]+)\\s*\\)")

    /** Symbol-Ziele in card_mod (ab 3.0b9, #25: ha-icon, ha-tile-icon; ab 3.2b6, Int#40: mushroom-shape-icon); spätere überschreiben frühere. */
    val ICON_TARGETS = listOf("mushroom-shape-icon", "ha-icon", "ha-state-icon", "ha-tile-icon")

    /** ab 3.2b6 (Int#40): Shadow-Teile der Symbole in card_mod-Stilkarten (`ha-tile-icon$: .container {…}`) → Ziel. */
    private val ICON_SHADOW = linkedMapOf("mushroom-shape-icon$" to "mushroom-shape-icon", "ha-state-icon$" to "ha-state-icon", "ha-tile-icon$" to "ha-tile-icon")

    fun raw(card: JSONObject): String? = when (val cm = card.opt("card_mod")) {
        is JSONObject -> when (val s = cm.opt("style")) {
            is String -> s
            is JSONObject -> {
                val main = s.optString(".", "").ifEmpty { s.optString("ha-card", "") }
                // Shadow-Teil erst nach dem Rendern auflösen (Jinja darin enthält geschweifte Klammern)
                val info = s.optString("ha-tile-info$", "").trim()
                // ab 3.2b6 (Int#40): auch die Shadow-Teile der Symbole (Animationen wie `.shape { animation: … }`)
                val icons = ICON_SHADOW.keys.joinToString("") { k -> s.optString(k, "").trim().let { v -> if (v.isEmpty()) "" else "\n/*icon$:$k*/\n$v" } }
                // ab 3.4.4b4 (#83): Shadow-Pfade der Kachelfunktionen (`hui-card-features $` → … → Funktion $)
                val feats = StringBuilder().also { featParts(s, it) }
                (main + (if (info.isEmpty()) "" else "\n$TILE_INFO_MARK\n$info") + icons + feats).trim().ifEmpty { null }
            }
            else -> null
        }
        else -> null
    }

    private const val TILE_INFO_MARK = "/*ha-tile-info$*/"

    private val MARK = Regex("/\\*(ha-tile-info\\$|icon\\$:[a-z-]+\\$|feat\\$:[a-z0-9:_-]+\\|[a-z-]*)\\*/")

    /**
     * Stil (gerendert) → CSS mit Selektoren; `ha-tile-info$`-Teil als Variablen an `ha-card`.
     * ab 3.2b6 (Int#40): Text ohne Selektor darf `@keyframes` enthalten (Rest gilt als `ha-card { … }`); Shadow-Teile der
     * Symbole (`ha-tile-icon$` …) werden zu Regeln am Symbol-Ziel, ihre `@keyframes` bleiben erhalten.
     */
    internal fun expand(css: String): String {
        val marks = MARK.findAll(css).toList()
        val main = (if (marks.isEmpty()) css else css.substring(0, marks[0].range.first)).trim()
        var info = ""
        val extra = StringBuilder()
        marks.forEachIndexed { n, m ->
            val part = css.substring(m.range.last + 1, if (n + 1 < marks.size) marks[n + 1].range.first else css.length)
            val tag = m.groupValues[1]
            if (tag == "ha-tile-info$") info = tileInfo(part)
            else if (tag.startsWith("feat$:")) tag.removePrefix("feat$:").split('|').let { extra.append(featRules(it[0], it.getOrElse(1) { "" }, part)) }
            else ICON_SHADOW[tag.removePrefix("icon$:")]?.let { extra.append(iconShadow(it, part)) }
        }
        val (rest, kf) = if (main.contains("keyframes")) CssAnim.splitKeyframes(main) else main to ""
        val r = rest.trim()
        val mainSrc = if (r.isEmpty() || r.contains('{')) main else if (kf.isEmpty()) "ha-card { $main }" else "ha-card { $r }\n${kf.trim()}"
        val out = if (info.isEmpty()) mainSrc else "$mainSrc\nha-card { $info }".trim()
        return if (extra.isEmpty()) out else (out + "\n" + extra.toString().trim()).trim()
    }

    /** ab 3.2b6 (Int#40): Regeln eines Symbol-Shadow-Teils → `ziel { … }` (Selektoren darin vereinfacht), `@keyframes` bleiben. */
    internal fun iconShadow(target: String, css: String): String {
        val (rest, kf) = CssAnim.splitKeyframes(css)
        val out = StringBuilder()
        var i = 0
        while (i < rest.length) {
            val o = rest.indexOf('{', i); if (o < 0) break
            val c = rest.indexOf('}', o); if (c < 0) break
            val body = rest.substring(o + 1, c).trim()
            if (body.isNotEmpty() && !rest.substring(i, o).trim().startsWith("@")) out.append(target).append(" { ").append(body).append(" }\n")
            i = c + 1
        }
        return out.append(kf).toString()
    }

    /**
     * ab 3.4.4b4 (#83): Stile der Kachelfunktionen in UIX/card_mod. Unterstützt wird der Weg durch das Shadow-DOM wie im
     * Browser: `hui-card-features $` → `hui-card-feature $` → Funktion `$` (z. B. `hui-cover-open-close-card-feature $`,
     * `spook-action-buttons-feature $`), darin Text oder `ha-control-button $`/`ha-control-select $`. Jeder Teil wird
     * mit Marke an den Stil gehängt (Jinja darin rendert HA mit), andere Pfade bleiben unbeachtet (Hinweis der Prüfung).
     */
    internal fun featParts(style: JSONObject, out: StringBuilder) {
        val l1 = shadowChild(style, "hui-card-features") ?: return
        val l2 = shadowChild(l1, "hui-card-feature") ?: return
        for (k in l2.keys()) {
            val type = featureType(shadowName(k) ?: continue) ?: continue
            when (val v = l2.opt(k)) {
                is String -> if (v.isNotBlank()) out.append("\n/*feat$:").append(type).append("|*/\n").append(v.trim())
                is JSONObject -> for (ik in v.keys()) {
                    val inner = shadowName(ik) ?: continue
                    if (inner !in FEAT_INNER) continue
                    (v.opt(ik) as? String)?.takeIf { it.isNotBlank() }?.let { out.append("\n/*feat$:").append(type).append('|').append(inner).append("*/\n").append(it.trim()) }
                }
            }
        }
    }

    /** Innere Elemente einer Funktion, deren Shadow-Teil gelesen wird. */
    private val FEAT_INNER = setOf("ha-control-button", "ha-control-select")

    /** `name $` → name (nur Shadow-Schlüssel), sonst null. */
    private fun shadowName(k: String): String? = k.trim().takeIf { it.endsWith("$") }?.removeSuffix("$")?.trim()?.takeIf { it.isNotEmpty() }

    private fun shadowChild(o: JSONObject, name: String): JSONObject? {
        for (k in o.keys()) if (shadowName(k) == name) return o.optJSONObject(k)
        return null
    }

    /** Element der Funktion → Lovelace-Typ: `hui-x-card-feature` → `x`, Fremdelemente `…-feature` → `custom:…`. */
    internal fun featureType(elem: String): String? {
        if (elem == "hui-card-feature" || elem == "hui-card-features") return null
        Regex("^hui-([a-z0-9-]+)-card-feature$").find(elem)?.let { return it.groupValues[1] }
        return if (elem.endsWith("-feature") && Regex("^[a-z0-9-]+$").matches(elem)) "custom:$elem" else null
    }

    /** Ziel-Präfix der Stile einer Funktion (`hpfeat-<typ>-button` …). */
    internal fun featTarget(type: String, part: String) = "hpfeat-" + type.replace(':', '-') + "-" + part

    /** Teil einer Funktion → Regeln an `hpfeat-<typ>-button`, `-button-disabled`, `-select`. */
    internal fun featRules(type: String, inner: String, css: String): String {
        val (rest, _) = CssAnim.splitKeyframes(css)
        val out = StringBuilder()
        var i = 0
        while (i < rest.length) {
            val o = rest.indexOf('{', i); if (o < 0) break
            val c = rest.indexOf('}', o); if (c < 0) break
            val head = rest.substring(i, o).trim(); val body = rest.substring(o + 1, c).trim()
            i = c + 1
            if (body.isEmpty() || head.startsWith("@")) continue
            val parts = Theme.splitTop(head, ',').mapNotNull { featPart(inner, it) }.distinct()
            for (pt in parts) out.append(featTarget(type, pt)).append(" { ").append(body).append(" }\n")
        }
        return out.toString()
    }

    /** Selektor im Shadow-Teil → Teil der Funktion; null = ohne Wirkung in der App (z. B. `::before`, `> *`). */
    internal fun featPart(inner: String, sel: String): String? {
        val s = sel.trim().replace(Regex("\\s+"), " ")
        if (s.contains("::") || s.contains('>')) return null
        val dis = s.contains(":disabled") || s.contains("[disabled]")
        val base = s.replace(":disabled", "").replace("[disabled]", "").trim()
        val kind = when (inner) {
            "ha-control-button" -> if (base == ".button" || base == ":host" || base == "button") "button" else null
            "ha-control-select" -> if (base == ".container" || base == ":host") "select" else null
            else -> when (base) {
                "ha-control-button", "ha-control-button-group ha-control-button", ".buttons button", "button", ".buttons ha-control-button" -> "button"
                "ha-control-select" -> "select"
                else -> null
            }
        } ?: return null
        return if (dis && kind == "button") "button-disabled" else kind
    }

    private val INFO_RULE = Regex("\\.(primary|secondary)\\s*\\{([^}]*)\\}")

    /**
     * `ha-tile-info$` (Shadow-DOM der Tile-Beschriftung, ab 3.0b9, #25): `.primary`/`.secondary` mit color,
     * font-size, font-weight als Variablen wie in ha-tile-info (--tile-info-primary-color …). Jinja bleibt erhalten.
     */
    internal fun tileInfo(css: String): String {
        if (css.isBlank()) return ""
        val out = StringBuilder()
        for (m in INFO_RULE.findAll(css)) {
            val part = m.groupValues[1]
            for (d in m.groupValues[2].split(';')) {
                val i = d.indexOf(':'); if (i < 0) continue
                val k = d.substring(0, i).trim(); val v = d.substring(i + 1).trim()
                if (v.isEmpty()) continue
                when (k) {
                    "color" -> out.append("--tile-info-$part-color: $v; ")
                    "font-size", "font-weight", "line-height" -> out.append("--ha-tile-info-$part-$k: $v; ")
                }
            }
        }
        return out.toString().trim()
    }

    /** Stil sofort (ohne Vorlage) bzw. bei jeder Änderung der Vorlage; ohne card_mod nie. */
    fun watch(card: JSONObject, p: Panel, onStyle: (Style) -> Unit) {
        val css = raw(card) ?: return
        val host = ThemeCss.cardHost(card)
        // ab 3.0b9 (#25): Variablen wie card-mod im Browser (config = Kartenkonfiguration, entity)
        Templates.render(p, css, Templates.mushVars(card)) { onStyle(Style(it, host)) }
    }

    /** Enthält der card_mod-Stil eine Jinja-Vorlage? */
    /**
     * ab 3.3.1 (Int#45): UIX (Nachfolger von card-mod) liest `uix:` statt `card_mod:`; `uix:` geht vor, wie bei UIX selbst.
     * Wird einmal je Dashboard-Konfiguration angewandt (alle Ebenen: Ansichten, Abschnitte, Karten, Badges, Zeilen),
     * danach sieht die App nur `card_mod`.
     */
    fun normalizeUix(node: Any?) {
        when (node) {
            is JSONObject -> {
                node.opt("uix")?.let { if (it is JSONObject) { node.put("card_mod", it); node.remove("uix") } }
                val keys = node.keys().asSequence().toList()
                for (k in keys) normalizeUix(node.opt(k))
            }
            is org.json.JSONArray -> for (i in 0 until node.length()) normalizeUix(node.opt(i))
        }
    }

    fun hasTemplate(card: JSONObject): Boolean = raw(card)?.let { it.contains("{{") || it.contains("{%") } == true

    /**
     * Symbol-Stil `ha-state-icon` aus card_mod (ab 3.0b6, Issue #25): Farbe, Deckkraft, Größe (`--mdc-icon-size`,
     * auch vw/vh) und Leuchten (`filter: drop-shadow(x y blur farbe)`). Gilt für die Symbole ([IconView]) der Karte,
     * die gerade gebaut wird – nicht für enthaltene Karten (wie im Browser: eigenes Shadow-DOM).
     */
    class IconStyle(val color: Int?, val opacity: Float?, val size: String?, val glowBlur: Float?, val glowColor: Int?,
                    /** ab 3.2b6 (Int#40): `animation` an einem Symbol-Ziel. */
                    val anim: CssAnim.Program? = null,
                    /** ab 3.2.1b5 (Card Style Studio): Kreis der Tile (`--tile-icon-size` an ha-tile-icon). */
                    val box: String? = null)

    private val iconTl = ThreadLocal<IconStyle?>()
    val icon: IconStyle? get() = iconTl.get()

    fun iconStyleOf(css: String, host: ThemeCss.Host): IconStyle? {
        val src = if (css.contains('{')) css else "ha-card { $css }"
        // ab 3.0b9 (#25): auch `ha-icon` (Badges, Buttons) und `ha-tile-icon` (Tile, --tile-icon-color); spätere gewinnen
        val vars = HashMap<String, String>(); val props = HashMap<String, String>()
        for (t in ICON_TARGETS) ThemeCss.styleOf(src, host, t).let { vars.putAll(it.vars); props.putAll(it.props) }
        val st = ThemeCss.Style(vars, props)
        val color = (st.vars["card-mod-icon-color"] ?: st.vars["tile-icon-color"] ?: st.props["color"])?.let { Theme.parse(it) }
        val opacity = st.props["opacity"]?.let { opacity(it) }
        // ab 3.2.1b5 (Card Style Studio): --mdc-icon-size/--ha-icon-size an ha-card erbt wie im Browser bis zum Symbol
        val inh = ThemeCss.styleOf(src, host, "ha-card").vars
        val size = st.vars["mdc-icon-size"] ?: st.props["--mdc-icon-size"] ?: inh["mdc-icon-size"] ?: inh["ha-icon-size"]
        val box = st.vars["tile-icon-size"]
        var blur: Float? = null; var glow: Int? = null
        st.props["filter"]?.let { f ->
            Regex("drop-shadow\\((.*)\\)").find(f)?.groupValues?.get(1)?.let { a ->
                val parts = Theme.splitTop(a, ' ').filter { it.isNotEmpty() }
                val lens = parts.mapNotNull { p -> if (p.first().isDigit() || p.first() == '-' || p.first() == '.') Theme.len(p) else null }
                blur = lens.getOrNull(2) ?: lens.getOrNull(0)
                glow = parts.firstNotNullOfOrNull { p -> if (p.first().isDigit() || p.first() == '-' || p.first() == '.') null else Theme.parse(p) }
            }
        }
        // ab 3.2b6 (Int#40): Animation am Symbol; Farben mit den Variablen dieses Stils
        val anim = if (st.props.keys.any { it.startsWith("animation") })
            CssAnim.program(src, st.props) { v -> Theme.parse(LOCAL_VAR.replace(v) { m -> st.vars[m.groupValues[1]] ?: m.value }) } else null
        if (color == null && opacity == null && size == null && blur == null && anim == null && box == null) return null
        return IconStyle(color, opacity, size, blur, glow, anim, box)
    }

    /** [block] mit dem Symbol-Stil dieser Karte bauen (vorheriger Stil danach zurück). */
    fun <T> withIcon(style: IconStyle?, block: () -> T): T {
        val old = iconTl.get(); iconTl.set(style)
        try { return block() } finally { iconTl.set(old) }
    }

    /** Statischer Stil (ohne Jinja) für Stellen, die nicht abonnieren; Vorlagen werden übergangen. */
    fun static(card: JSONObject): Style? = raw(card)?.takeUnless { it.contains("{{") || it.contains("{%") }?.let { Style(it, ThemeCss.cardHost(card)) }
}
