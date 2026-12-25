package io.github.chochb.hapanel

/**
 * card-mod-Stile des Themes (`card-mod-card`, `card-mod-badge`, `card-mod-root`) als Teilmenge von CSS.
 *
 * Regeln `selektoren { deklarationen }` (Kommentare und @-Blöcke werden übersprungen). Selektoren:
 * `:host(…)` mit Element, `.klasse`, `:not(…)`, `:where(…)`/`:is(…)` (auch außen um `:host(…)`-Listen),
 * dahinter das Ziel `ha-card`, `ha-card::before`, `ha-card.klasse`, `.bubble-container[::before]`, `ha-badge`, `.badge`.
 * Andere Formen (`:has`, Attributselektoren, tiefere Nachfahren) passen nie – lieber nichts als Falsches.
 * Ausgewertet: CSS-Variablen (vererbt wie im Browser) sowie `background`, `box-shadow`, `border`, `backdrop-filter`,
 * `content` (::before). Kaskade: Reihenfolge, `!important` vor normal; Spezifität wird nicht gewertet.
 */
object ThemeCss {
    /** Zusammengesetzter Selektor eines Elements: alle Teile müssen passen. */
    private sealed class Simple {
        class Tag(val name: String) : Simple()
        class Cls(val name: String) : Simple()
        class Not(val list: List<List<Simple>>) : Simple()
        class Any(val list: List<List<Simple>>) : Simple()
        object Never : Simple()
    }

    private class Sel(val host: List<List<Simple>>?, val target: String, val targetClasses: Set<String>)
    private class Decl(val prop: String, val value: String, val important: Boolean)
    private class Rule(val sels: List<Sel>, val decls: List<Decl>)

    /** Element, auf das Regeln passen sollen: Host (Kartenelement) mit Klassen, Ziel mit Klassen. */
    class Host(val tag: String, val classes: Set<String> = emptySet(), val targetClasses: Set<String> = emptySet())

    /** Ergebnis für ein Ziel: Variablen und Eigenschaften (Name ohne Ziel). */
    class Style(val vars: Map<String, String>, val props: Map<String, String>)

    private val cache = HashMap<String, List<Rule>>()

    private fun rules(css: String): List<Rule> = synchronized(cache) { cache.getOrPut(css) { parse(css) } }

    // ------------------------------------------------------------ Parser

    private fun parse(src: String): List<Rule> {
        val s = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(src, " ")
        val out = ArrayList<Rule>()
        var i = 0
        while (i < s.length) {
            val open = s.indexOf('{', i)
            if (open < 0) break
            val head = s.substring(i, open).trim()
            // passende schließende Klammer (verschachtelte Blöcke wie @media überspringen)
            var lvl = 0; var k = open
            while (k < s.length) { if (s[k] == '{') lvl++ else if (s[k] == '}') { lvl--; if (lvl == 0) break }; k++ }
            val body = s.substring(open + 1, minOf(k, s.length))
            i = k + 1
            if (head.startsWith("@") || body.contains('{')) continue
            val sels = Theme.splitTop(head, ',').map { it.trim() }.filter { it.isNotEmpty() }.flatMap { selector(it) }
            val decls = body.split(';').mapNotNull { d ->
                val c = d.indexOf(':'); if (c <= 0) return@mapNotNull null
                var v = d.substring(c + 1).trim()
                val imp = v.endsWith("!important"); if (imp) v = v.removeSuffix("!important").trim()
                Decl(d.substring(0, c).trim().lowercase(), v, imp)
            }
            if (sels.isNotEmpty() && decls.isNotEmpty()) out += Rule(sels, decls)
        }
        return out
    }

    /** Ein Selektor → 0..n Sel (eine :where-Liste um :host(…) ergibt mehrere). */
    private fun selector(sel: String): List<Sel> {
        val parts = splitSpaces(sel)
        // ab 3.2.1b5 (Card Style Studio, Heading-Stil): Symbol der Überschrift `.content ha-icon` als eigenes Ziel
        if (parts == listOf(".content", "ha-icon")) return listOf(Sel(null, "content-ha-icon", emptySet()))
        val (hostPart, targetPart) = when (parts.size) {
            1 -> if (parts[0].startsWith(":host") || parts[0].startsWith(":where(:host") || parts[0].startsWith(":is(:host")) parts[0] to "host" else null to parts[0]
            2 -> parts[0] to parts[1]
            else -> return emptyList()
        }
        val target = target(targetPart) ?: return emptyList()
        if (hostPart == null) return listOf(Sel(null, target.first, target.second))
        val hosts = hostList(hostPart) ?: return emptyList()
        return hosts.map { Sel(listOf(it), target.first, target.second) }
    }

    /** Leerzeichen-getrennt auf oberster Ebene (Nachfahren-Kombinator). */
    private fun splitSpaces(s: String): List<String> {
        val out = ArrayList<String>(); var lvl = 0; val cur = StringBuilder()
        for (ch in s) {
            when {
                ch == '(' -> { lvl++; cur.append(ch) }
                ch == ')' -> { lvl--; cur.append(ch) }
                ch.isWhitespace() && lvl == 0 -> { if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() } }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** Host-Ausdruck: `:host(C)` oder `:where(H, H …)`/`:is(…)` aus Host-Ausdrücken → Liste von Compounds (ODER). */
    private fun hostList(h: String): List<List<Simple>>? {
        val t = h.trim()
        if (t == ":host") return listOf(emptyList())
        fn(t, ":host")?.let { return listOf(compound(it)) }
        (fn(t, ":where") ?: fn(t, ":is"))?.let { inner ->
            val out = ArrayList<List<Simple>>()
            for (p in Theme.splitTop(inner, ',')) out += hostList(p) ?: return null
            return out
        }
        return null
    }

    /** `name(…)` über den ganzen Ausdruck → Inhalt, sonst null. */
    private fun fn(t: String, name: String): String? {
        if (!t.startsWith("$name(") || !t.endsWith(")")) return null
        var lvl = 0
        for (i in name.length until t.length) {
            if (t[i] == '(') lvl++ else if (t[i] == ')') { lvl--; if (lvl == 0 && i != t.length - 1) return null }
        }
        return t.substring(name.length + 1, t.length - 1)
    }

    /** Zusammengesetzter Selektor (Element, .klasse, :not(), :where()/:is()). */
    private fun compound(c: String): List<Simple> {
        val out = ArrayList<Simple>(); var i = 0; val s = c.trim()
        fun ident(): String { val st = i; while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '-' || s[i] == '_')) i++; return s.substring(st, i) }
        fun args(): String { var lvl = 0; val st = i; while (i < s.length) { if (s[i] == '(') lvl++ else if (s[i] == ')') { lvl--; if (lvl == 0) { i++; break } }; i++ }; return s.substring(st + 1, i - 1) }
        while (i < s.length) {
            when {
                s[i] == '.' -> { i++; out += Simple.Cls(ident()) }
                s.startsWith(":not(", i) -> { i += 4; out += Simple.Not(Theme.splitTop(args(), ',').map { compound(it) }) }
                s.startsWith(":where(", i) -> { i += 6; out += Simple.Any(Theme.splitTop(args(), ',').map { compound(it) }) }
                s.startsWith(":is(", i) -> { i += 3; out += Simple.Any(Theme.splitTop(args(), ',').map { compound(it) }) }
                s[i].isLetter() -> out += Simple.Tag(ident())
                else -> return listOf(Simple.Never)
            }
        }
        return out
    }

    /** Ziel: Name (`ha-card`, `ha-card::before`, `.bubble-container` …) und Klassen am Ziel; null = nicht unterstützt. */
    private fun target(t: String): Pair<String, Set<String>>? {
        if (t == "host") return "host" to emptySet()
        if (t == "ha-state-icon" || t == "ha-icon" || t == "ha-tile-icon") return t to emptySet()  // ha-icon/ha-tile-icon ab 3.0b9 (#25)
        if (t == "mushroom-shape-icon") return t to emptySet()  // ab 3.2b6 (Int#40)
        // ab 3.2.1b5 (Card Style Studio): Gauge-Element und `.container` der Überschrift
        if (t == "ha-gauge") return t to emptySet()
        if (t == ".container") return "container" to emptySet()
        // ab 3.4.4b4 (#83): Teile der Kachelfunktionen aus card_mod/UIX (CardMod.featRules)
        if (t.startsWith("hpfeat-") && Regex("^[a-z0-9-]+$").matches(t)) return t to emptySet()
        val before = t.endsWith("::before")
        val base = t.removeSuffix("::before")
        val m = Regex("^(ha-card|ha-badge)?((?:\\.[A-Za-z0-9_-]+)*)$").find(base) ?: return null
        val tag = m.groupValues[1]
        val classes = m.groupValues[2].split('.').filter { it.isNotEmpty() }.toSet()
        val name = when {
            tag == "ha-card" -> "ha-card"
            tag == "ha-badge" || (tag.isEmpty() && classes == setOf("badge")) -> "badge"
            tag.isEmpty() && classes == setOf("bubble-container") -> "bubble-container"
            else -> return null
        }
        return (if (before) "$name::before" else name) to (if (name == "ha-card") classes else emptySet())
    }

    // ------------------------------------------------------------ Abgleich

    private fun matches(c: List<Simple>, h: Host): Boolean = c.all { s ->
        when (s) {
            is Simple.Tag -> s.name == h.tag
            is Simple.Cls -> s.name in h.classes
            is Simple.Not -> s.list.none { matches(it, h) }
            is Simple.Any -> s.list.any { matches(it, h) }
            Simple.Never -> false
        }
    }

    /**
     * Stil für ein Ziel eines Elements aus den card-mod-Stilen des Themes ([key] z. B. `card-mod-card`).
     * Variablen am Host gelten (vererbt) auch für das Ziel.
     */
    fun style(key: String, host: Host, target: String): Style {
        val css = Theme.raw(key) ?: return Style(emptyMap(), emptyMap())
        return styleOf(css, host, target)
    }

    /**
     * Stil für ein Ziel aus beliebigem CSS (Theme-Stile, card_mod): gleiche Regeln, gleiche Kaskade
     * (`!important` vor normal, sonst die spätere Angabe). Siehe assets/style-standard.json.
     */
    fun styleOf(css: String, host: Host, target: String): Style {
        val vars = HashMap<String, Pair<String, Boolean>>()
        val props = HashMap<String, Pair<String, Boolean>>()
        fun put(m: HashMap<String, Pair<String, Boolean>>, k: String, v: String, imp: Boolean) {
            val old = m[k]; if (old == null || imp || !old.second) m[k] = v to imp
        }
        val targets = if (target == "host") setOf("host") else setOf("host", target)
        for (r in rules(css)) {
            for (t in targets) {
                if (r.sels.none { s -> s.target == t && s.targetClasses.all { it in host.targetClasses } && (s.host == null || s.host.any { matches(it, host) }) }) continue
                for (d in r.decls) {
                    if (d.prop.startsWith("--")) { if (t == "host" || t == target) put(vars, d.prop.removePrefix("--"), d.value, d.important) }
                    else if (t == target) put(props, d.prop, d.value, d.important)
                }
            }
        }
        return Style(vars.mapValues { it.value.first }, props.mapValues { it.value.first })
    }

    /** Host einer Karte wie im HA-Frontend: hui-<typ>-card bzw. Element der Custom-Card, Klasse type-<typ>. */
    fun cardHost(card: org.json.JSONObject): Host {
        val type = card.optString("type")
        val tag = if (type.startsWith("custom:")) type.removePrefix("custom:") else "hui-$type-card"
        val cls = HashSet<String>(); cls += "type-" + type.replace(':', '-')
        val tcls = HashSet<String>()
        if (type == "markdown" && card.optBoolean("text_only")) { cls += "text-only"; tcls += "text-only" }
        return Host(tag, cls, tcls)
    }

    // ------------------------------------------------------------ Anwendung beim Aufbau

    /** Eigenschaften der gerade gebauten Karte (nicht vererbt): Ziel → Eigenschaften. Je Thread. */
    private val currentTl = ThreadLocal.withInitial { ArrayDeque<Map<String, Map<String, String>>>() }
    private val current: ArrayDeque<Map<String, Map<String, String>>> get() = currentTl.get()!!

    fun propsSnapshot(): List<Map<String, Map<String, String>>> = current.lastOrNull()?.let { listOf(it) } ?: emptyList()
    fun pushProps(p: List<Map<String, Map<String, String>>>) { for (m in p) current.addLast(m) }
    fun popProps(n: Int) { repeat(n) { if (current.isNotEmpty()) current.removeLast() } }

    /** Karte (oder Badge) mit den card-mod-Stilen des Themes bauen: Variablen als Theme-Ebene, Eigenschaften für die Fläche. */
    /**
     * [extra] = eigenes card_mod der Karte (ohne Jinja): kommt nach den Theme-Stilen und gewinnt wie in HA
     * (späteres &lt;style&gt;); seine Variablen gelten wie CSS-Variablen auch für enthaltene Karten.
     */
    fun <T> build(key: String, host: Host, targets: List<String>, extra: String? = null, block: () -> T): T {
        if (Theme.raw(key) == null && extra == null) return block()
        val vars = LinkedHashMap<String, String>()
        val props = HashMap<String, Map<String, String>>()
        for (t in targets) {
            val st = style(key, host, t)
            vars.putAll(st.vars)
            props[t] = st.props
        }
        if (extra != null) {
            val src = if (extra.contains('{')) extra else "ha-card { $extra }"
            for (t in targets) {
                val st = styleOf(src, host, t)
                vars.putAll(st.vars)
                if (st.props.isNotEmpty()) props[t] = (props[t] ?: emptyMap()) + st.props
            }
        }
        current.addLast(props)
        Theme.pushScope(vars)
        try { return block() } finally { Theme.popScope(); current.removeLast() }
    }

    /** Eigenschaft eines Ziels der gerade gebauten Karte (z. B. `ha-card`, `background`), ausgewertet. */
    fun prop(target: String, name: String): String? =
        current.lastOrNull()?.get(target)?.get(name)?.let { Theme.expand(it, 0).trim() }

    /** Theme-Variablen aus `card-mod-root` (`:host { --x: … }`): gelten für das ganze Dashboard. */
    fun rootVars(css: String?): Map<String, String> {
        if (css == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (r in rules(css)) if (r.sels.any { it.target == "host" && (it.host == null || it.host.any { c -> c.isEmpty() }) })
            for (d in r.decls) if (d.prop.startsWith("--")) out[d.prop.removePrefix("--")] = d.value
        return out
    }
}
