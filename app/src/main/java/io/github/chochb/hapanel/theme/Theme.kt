package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Color
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * HA-Themes wie im Browser.
 *
 * Ebenen (oberste zuerst), wie `applyThemesOnElement` + `themes-mixin` im HA-Frontend:
 *  1. `modes.dark` bzw. `modes.light` des gewählten Themes
 *  2. Variablen des Themes (ohne `modes`)
 *  3. Primär-/Akzentfarbe aus dem Profil (nur beim Standard-Theme)
 *  4. Dunkel-Variablen des HA-Standard-Themes (nur im Dunkelmodus)
 *  5. Hell-Variablen des HA-Standard-Themes (immer)
 * Für Ebenen 1–4 werden `rgb-<name>` aus Hex-Werten abgeleitet, wie HA es tut.
 * Standardwerte: `assets/theme-default.json`, erzeugt mit `tools/extract_theme_defaults.py`.
 */
object Theme {
    private class State(
        val layers: List<Map<String, String>>,
        /** Grundtheme des Displays (Auswahl „Theme“ der Integration bzw. Profil) ohne Theme der Ansicht, für [base]. */
        val baseLayers: List<Map<String, String>>,
        val dark: Boolean,
        val name: String,
        /** Variablen, die das gewählte Theme selbst setzt (Theme + Modus), für die Prüfung. */
        val themeKeys: Set<String> = emptySet()
    ) {
        val colors = ConcurrentHashMap<String, Int>()
        val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }

    private var light: Map<String, String> = emptyMap()
    private var darkBase: Map<String, String> = emptyMap()
    @Volatile private var themes: JSONObject? = null
    @Volatile private var selection: JSONObject? = null
    @Volatile private var state = State(emptyList(), emptyList(), true, "default")

    /** Für die Prüfung: welche Variablen die App liest, welche Werte sie nicht lesen kann. */
    private val used: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val unparsed = ConcurrentHashMap<String, String>()
    /** Muster (Glob mit *) für Variablen, die nur die HA-Oberfläche betreffen (aus capabilities-base.json). */
    private var ignored: List<Regex> = emptyList()
    /** Variablen, die die App auswerten kann (assets/theme-reads.json, erzeugt mit tools/extract_theme_reads.py). */
    private var readNames: Set<String> = emptySet()
    private var readPatterns: List<Regex> = emptyList()

    val dark get() = state.dark
    val name get() = state.name

    /**
     * Dunkelmodus "des Systems" für Profile auf Automatisch – im Browser prefers-color-scheme: dark.
     * Quelle: Schalter „Dunkelmodus“ der Integration (night); solange keiner bekannt ist, der Android-Nachtmodus.
     */
    private var androidNight = false
    @Volatile private var night: Boolean? = null
    val systemDark: Boolean get() = night ?: androidNight

    fun init(ctx: Context, cachedThemes: String?, cachedSelection: String?, cachedNight: Boolean? = null) {
        androidNight = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        night = cachedNight
        try {
            val j = JSONObject(ctx.assets.open("theme-default.json").bufferedReader().use { it.readText() })
            light = toMap(j.optJSONObject("light"))
            darkBase = toMap(j.optJSONObject("dark"))
        } catch (e: Exception) {
            AppLog.add("Theme-Standardwerte fehlen: ${e.message}")
        }
        try {
            val caps = JSONObject(ctx.assets.open("capabilities-base.json").bufferedReader().use { it.readText() })
            val arr = caps.optJSONObject("theme")?.optJSONArray("ignored")
            ignored = (0 until (arr?.length() ?: 0)).map { glob(arr!!.optString(it)) }
        } catch (_: Exception) {}
        try {
            val r = JSONObject(ctx.assets.open("theme-reads.json").bufferedReader().use { it.readText() })
            readNames = r.optJSONArray("names").toList().toSet()
            readPatterns = r.optJSONArray("patterns").toList().map { glob(it) }
        } catch (e: Exception) { AppLog.add("theme-reads.json fehlt: ${e.message}") }
        themes = cachedThemes?.let { runCatching { JSONObject(it) }.getOrNull() }
        selection = cachedSelection?.let { runCatching { JSONObject(it) }.getOrNull() }
        rebuild()
    }

    /** Antwort von `frontend/get_themes`. true = Darstellung hat sich geändert. */
    fun setThemes(j: JSONObject?): Boolean { themes = j; return rebuild() }

    /** Wert von `frontend/get_user_data` Schlüssel `theme` (`{theme, dark, primaryColor, accentColor}`). */
    fun setSelection(j: JSONObject?): Boolean { selection = j; return rebuild() }

    /** Schalter „Dunkelmodus“ aus der Integration; true = Darstellung hat sich geändert. */
    fun setNight(dark: Boolean): Boolean { night = dark; return rebuild() }

    /**
     * Ab Integration 0.18 (gemeinsamer Benutzer aller Displays): Theme kommt aus dem Dashboard (`theme` der Ansichten,
     * erstes gesetztes), Hell/Dunkel je Display aus der Integration (auto/light/dark). Beides geht vor dem Profil.
     */
    @Volatile private var dashTheme = ""
    @Volatile private var modeOverride: String? = null
    fun dashboardTheme(): String = dashTheme
    fun setDashboardTheme(name: String): Boolean { if (name == dashTheme) return false; dashTheme = name; return rebuild() }
    /**
     * Grundtheme je Display aus der Integration (ab 0.23): „system“ = Standard aus HA (default_theme/default_dark_theme),
     * „default“ = Home Assistant, sonst Name; null = nicht gesetzt (Profil des Benutzers). Entspricht dem Profil-Theme
     * im Browser: gilt für Kopfzeile, Dialoge und als Grundlage unter dem Theme der Ansicht.
     */
    @Volatile private var profileTheme: String? = null
    fun setProfileTheme(name: String?): Boolean { val n = name?.ifEmpty { null }; if (n == profileTheme) return false; profileTheme = n; return rebuild() }
    fun profileTheme(): String? = profileTheme

    fun setMode(mode: String?): Boolean { val m = mode?.takeIf { it in setOf("auto", "light", "dark") }; if (m == modeOverride) return false; modeOverride = m; return rebuild() }

    fun themesJson(): String? = themes?.toString()
    /** Namen der Themes aus HA (zwischengespeichert, auch ohne Verbindung), sortiert. */
    fun names(): List<String> = themes?.optJSONObject("themes")?.keys()?.asSequence()?.toList()?.sortedBy { it.lowercase() } ?: emptyList()
    fun selectionJson(): String? = selection?.toString()

    /** Auswahl wie HA `_applyTheme`. */
    private fun rebuild(): Boolean {
        val before = signature()
        val sel = selection
        val all = themes?.optJSONObject("themes")
        val defDark = themes?.optString("default_dark_theme").orEmpty().takeUnless { it == "null" }.orEmpty()
        // Profil ohne Modus ("automatisch") wie HA (themes-mixin _applyTheme): Dunkelmodus des Systems,
        // im Browser prefers-color-scheme, hier der Nachtmodus von Android. Bis 0.36 fälschlich:
        // dunkel, sobald in HA ein Standard-Dunkel-Theme gesetzt war.
        var d = when (modeOverride) {
            "dark" -> true
            "light" -> false
            "auto" -> systemDark
            else -> if (sel != null && sel.has("dark") && !sel.isNull("dark")) sel.optBoolean("dark") else systemDark
        }
        val defTheme = themes?.optString("default_theme").orEmpty().ifEmpty { "default" }
        // Grundtheme wie das Profil im Browser: Auswahl der Integration, sonst Profil, sonst HA-Standard (default_theme)
        val pSel = profileTheme ?: sel?.optString("theme").orEmpty().takeUnless { it == "null" }.orEmpty()
        val pn = pSel.takeUnless { it.isEmpty() || it == "system" } ?: if (d && defDark.isNotEmpty()) defDark else defTheme
        val pt = if (pn != "default") all?.optJSONObject(pn) else null
        // Hell/Dunkel richtet sich wie in HA nach dem Grundtheme: nur dunkel → dunkel, ohne Modi → hell
        if (pt != null) {
            val modes = pt.optJSONObject("modes")
            if (modes != null && modes.has("dark")) { if (!modes.has("light")) d = true } else d = false
        }
        fun themeLayers(t: JSONObject?): List<Map<String, String>> {
            if (t == null) return emptyList()
            val out = ArrayList<Map<String, String>>()
            t.optJSONObject("modes")?.optJSONObject(if (d) "dark" else "light")?.let { out += withRgb(toMap(it)) }
            out += withRgb(toMap(t))
            return out
        }
        val base = ArrayList<Map<String, String>>()
        base += themeLayers(pt)
        if (pn == "default" && sel != null) {
            val m = HashMap<String, String>()
            sel.optString("primaryColor").takeIf { it.isNotEmpty() && it != "null" }?.let { m["primary-color"] = it }
            sel.optString("accentColor").takeIf { it.isNotEmpty() && it != "null" }?.let { m["accent-color"] = it }
            if (m.isNotEmpty()) base += withRgb(m)
        }
        if (d) base += withRgb(darkBase)
        base += light
        // Theme des Dashboards (Ansicht) liegt über dem Grundtheme, wie applyThemesOnElement an hui-view
        val tn = dashTheme.ifEmpty { pn }
        val t = if (tn != "default") all?.optJSONObject(tn) else null
        val layers = ArrayList<Map<String, String>>()
        if (dashTheme.isNotEmpty() && dashTheme != pn) layers += themeLayers(t)
        layers += base
        // card-mod-root bzw. uix-root (ab 3.3.1) (`:host { --x: … }` an hui-root) gilt im ganzen Dashboard vor dem Theme
        ThemeCss.rootVars(layers.firstNotNullOfOrNull { it["uix-root"] ?: it["card-mod-root"] }).takeIf { it.isNotEmpty() }?.let { layers.add(0, it) }
        val keys = if (t != null) (toMap(t).keys + (t.optJSONObject("modes")?.optJSONObject(if (d) "dark" else "light")?.let { toMap(it).keys } ?: emptySet())) else emptySet()
        unparsed.clear()
        state = State(layers, base, d, if (t != null) tn else "default", keys)
        if (pn != lastBase) { lastBase = pn; AppLog.add("Grundtheme: $pn") }
        val changed = signature() != before
        if (changed) AppLog.add("Theme: ${state.name}, ${if (d) "dunkel" else "hell"}")
        return changed
    }


    @Volatile private var lastBase = ""

    private fun signature(): String {
        val s = state
        return s.name + "|" + s.dark + "|" + s.layers.dropLast(1).joinToString("|") { it.hashCode().toString() } + "#" + s.baseLayers.dropLast(1).joinToString("|") { it.hashCode().toString() }
    }

    private fun toMap(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val m = LinkedHashMap<String, String>()
        for (k in o.keys()) {
            val v = o.opt(k)
            if (v == null || v == JSONObject.NULL || v is JSONObject || v is org.json.JSONArray) continue
            m[k.removePrefix("--")] = v.toString()
        }
        return m
    }

    /** HA ergänzt zu jedem Hex-Wert `rgb-<name>` = "r,g,b", sofern nicht gesetzt. */
    private fun withRgb(m: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap(m)
        for ((k, v) in m) {
            if (!v.trim().startsWith("#")) continue
            val key = "rgb-$k"
            if (out.containsKey(key)) continue
            val c = parseHex(v.trim()) ?: continue
            out[key] = "${Color.red(c)},${Color.green(c)},${Color.blue(c)}"
        }
        return out
    }

    // --- Abfrage ---

    /** Rohwert einer Variablen (ohne "--"), oberste Ebene gewinnt. */
    /** Nur Grundtheme des Displays (ohne Theme der Ansicht), z. B. für Kopfzeile und Bubble-Abdunklung; siehe [base]. */
    private val baseOnly = ThreadLocal.withInitial { false }

    /**
     * Block mit Variablen nur aus dem Grundtheme des Displays (dunkel/hell wie gewählt), ohne Theme des Dashboards:
     * HA wendet das Theme einer Ansicht nur auf die Ansicht an; Kopfzeile und Dokument behalten das Grundtheme.
     */
    fun <T> base(block: () -> T): T {
        val before = baseOnly.get()!!
        baseOnly.set(true)
        try { return block() } finally { baseOnly.set(before) }
    }

    /** Farbe einer Variablen aus dem Grundtheme des Displays. */
    fun baseColor(name: String): Int? = base { raw(name)?.let { parse(it) } }

    fun raw(name: String): String? {
        // ab 3.3.1 (Int#45): UIX-Themes nennen die Stile uix-card, uix-badge, uix-root … – gehen vor card-mod-*
        if (name.startsWith("card-mod-")) raw("uix-" + name.removePrefix("card-mod-"))?.let { return it }
        if (baseOnly.get()!!) { for (l in state.baseLayers) l[name]?.let { return it }; return null }
        used += name
        if (scopes.isNotEmpty()) for (i in scopes.indices.reversed()) scopes[i][name]?.let { return it }
        for (l in state.layers) l[name]?.let { return it }
        return null
    }

    /**
     * Variablen an einem Element (card-mod des Themes, `theme` an Ansicht/Abschnitt/Karte) während des Aufbaus –
     * wie CSS-Variablen am Element, vererbt. Je Thread; Rückrufe (Zustandswechsel, Vorlagen) stellen den beim
     * Aufbau gültigen Stand mit [snapshot]/[withScopes] wieder her.
     */
    private val scopesTl = ThreadLocal.withInitial { ArrayList<Map<String, String>>() }
    private val scopes: ArrayList<Map<String, String>> get() = scopesTl.get()!!
    fun pushScope(vars: Map<String, String>) { scopes += vars }
    fun popScope() { val s = scopes; if (s.isNotEmpty()) s.removeAt(s.size - 1) }

    /** Block mit zusätzlichen Element-Variablen (leer: unverändert). */
    fun <T> withVars(vars: Map<String, String>, f: () -> T): T {
        if (vars.isEmpty()) return f()
        pushScope(vars)
        try { return f() } finally { popScope() }
    }

    /** Stand der Element-Variablen und card-mod-Eigenschaften zum Wiederherstellen in Rückrufen. */
    class Snapshot(val scopes: List<Map<String, String>>, val props: List<Map<String, Map<String, String>>>) {
        val empty get() = scopes.isEmpty() && props.isEmpty()
    }
    fun snapshot(): Snapshot = Snapshot(ArrayList(scopes), ThemeCss.propsSnapshot())
    fun <T> withScopes(sn: Snapshot, f: () -> T): T {
        if (sn.empty) return f()
        val s = scopes; val n = s.size
        s.addAll(sn.scopes)
        ThemeCss.pushProps(sn.props)
        try { return f() } finally { while (s.size > n) s.removeAt(s.size - 1); ThemeCss.popProps(sn.props.size) }
    }

    /** Variablen eines installierten Themes (Modus wie das Display, wie HA applyThemesOnElement); leer, wenn unbekannt. */
    fun themeVars(name: String): Map<String, String> {
        if (name.isEmpty()) return emptyMap()
        val t = themes?.optJSONObject("themes")?.optJSONObject(name) ?: return emptyMap()
        val modes = t.optJSONObject("modes")
        val d = if (modes != null && modes.has("dark")) (if (!modes.has("light")) true else state.dark) else false
        val out = LinkedHashMap<String, String>()
        out.putAll(withRgb(toMap(t)))
        modes?.optJSONObject(if (d) "dark" else "light")?.let { out.putAll(withRgb(toMap(it))) }
        return out
    }

    /** Farbe einer Variablen oder null. */
    fun colorOrNull(name: String): Int? {
        val s = state
        if (scopes.any { it.isNotEmpty() }) return raw(name)?.let { parse(it) }  // Kartenvariablen: ohne Zwischenspeicher
        s.colors[name]?.let { return it }
        if (name in s.missing) return null
        val r = raw(name)
        val c = r?.let { parse(it) }
        if (c != null) s.colors[name] = c else s.missing += name
        if (r != null && c == null && name in s.themeKeys) unparsed[name] = r.take(200)
        return c
    }

    fun color(name: String, fallback: Int): Int = colorOrNull(name) ?: fallback

    /** Erste gesetzte Variable der Kette, z. B. `ha-card-background` → `card-background-color`. */
    fun color(names: Array<String>, fallback: Int): Int {
        for (n in names) colorOrNull(n)?.let { return it }
        return fallback
    }

    /** Länge in px (= dp in der App), z. B. `ha-card-border-radius`. */
    fun px(name: String): Float? {
        val r = raw(name) ?: return null
        val v = expand(r, 0).trim()
        val n = Regex("^(-?[0-9.]+)(px)?$").find(v)?.groupValues?.get(1)?.toFloatOrNull()
        if (n == null) noteUnparsed(name, r)
        return n
    }

    /** Wert einer Theme-Variablen, den die App nicht auswerten kann (für die Prüfung). */
    fun noteUnparsed(name: String, value: String) {
        if (name in state.themeKeys) unparsed[name] = value.take(200)
    }

    /** Beliebigen CSS-Farbwert auswerten (auch `var(--x)` und `rgba(var(--rgb-x), .2)`). */
    fun parse(value: String): Int? {
        val v = expand(value, 0).trim().lowercase()
        if (v.isEmpty()) return null
        if (v.startsWith("#")) return parseHex(v)
        if (v == "transparent") return Color.TRANSPARENT
        if (v.startsWith("color-mix(") && v.endsWith(")")) return colorMix(v.substring(10, v.length - 1))
        Regex("^rgba?\\((.*)\\)$").find(v)?.let { m ->
            val p = m.groupValues[1].split(Regex("[,/\\s]+")).filter { it.isNotEmpty() }
            if (p.size < 3) return null
            val ch = p.take(3).map { num(it, 255f) ?: return null }
            val a = if (p.size >= 4) (num(p[3], 1f) ?: return null) else 1f
            return Color.argb((a.coerceIn(0f, 1f) * 255 + 0.5f).toInt(), ch[0].toInt().coerceIn(0, 255), ch[1].toInt().coerceIn(0, 255), ch[2].toInt().coerceIn(0, 255))
        }
        Regex("^hsla?\\((.*)\\)$").find(v)?.let { m ->
            val p = m.groupValues[1].split(Regex("[,/\\s]+")).filter { it.isNotEmpty() }
            if (p.size < 3) return null
            val h = p[0].removeSuffix("deg").toFloatOrNull() ?: return null
            val s = num(p[1], 1f) ?: return null
            val l = num(p[2], 1f) ?: return null
            val a = if (p.size >= 4) (num(p[3], 1f) ?: return null) else 1f
            val c = hsl(h, s, l)
            return (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255 + 0.5f).toInt() shl 24)
        }
        CssColors.of(v)?.let { return it }
        return try { Color.parseColor(v) } catch (e: Exception) { null }
    }

    /** Auf oberster Ebene trennen (nicht in Klammern oder Anführungszeichen). */
    fun splitTop(s: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        var lvl = 0; var q: Char? = null; val cur = StringBuilder()
        for (ch in s) {
            when {
                q != null -> { if (ch == q) q = null; cur.append(ch) }
                ch == '\'' || ch == '"' -> { q = ch; cur.append(ch) }
                ch == '(' -> { lvl++; cur.append(ch) }
                ch == ')' -> { lvl--; cur.append(ch) }
                ch == sep && lvl == 0 -> { if (cur.isNotBlank()) out += cur.toString().trim(); cur.clear() }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotBlank()) out += cur.toString().trim()
        return out
    }

    /** CSS color-mix(in srgb, A [p%], B [q%]) – gemischt mit vormultipliziertem Alpha wie CSS. */
    private fun colorMix(inner: String): Int? {
        val parts = splitTop(inner, ',')
        if (parts.size != 3 || !parts[0].trim().startsWith("in ")) return null
        fun side(s: String): Pair<Int, Float?>? {
            val t = splitTop(s, ' ')
            val pct = t.lastOrNull()?.takeIf { it.endsWith("%") }?.removeSuffix("%")?.toFloatOrNull()?.div(100f)
            val col = parse((if (pct != null) t.dropLast(1) else t).joinToString(" ")) ?: return null
            return col to pct
        }
        val (c1, p1o) = side(parts[1]) ?: return null
        val (c2, p2o) = side(parts[2]) ?: return null
        var p1 = p1o ?: (p2o?.let { 1f - it } ?: 0.5f)
        var p2 = p2o ?: (1f - p1)
        val sum = p1 + p2
        if (sum <= 0f) return null
        val mult = if (sum < 1f) sum else 1f
        p1 /= sum; p2 /= sum
        val a1 = Color.alpha(c1) / 255f; val a2 = Color.alpha(c2) / 255f
        val a = a1 * p1 + a2 * p2
        if (a <= 0f) return Color.TRANSPARENT
        fun ch(x: Int, y: Int) = ((x * a1 * p1 + y * a2 * p2) / a + 0.5f).toInt().coerceIn(0, 255)
        return Color.argb((a * mult * 255 + 0.5f).toInt().coerceIn(0, 255), ch(Color.red(c1), Color.red(c2)), ch(Color.green(c1), Color.green(c2)), ch(Color.blue(c1), Color.blue(c2)))
    }

    /** Zahl oder Prozent; `scale` = Wert bei 100 %. */
    private fun num(s: String, scale: Float): Float? =
        if (s.endsWith("%")) s.dropLast(1).toFloatOrNull()?.let { it / 100f * scale } else s.toFloatOrNull()

    private fun hsl(h: Float, s: Float, l: Float): Int {
        val c = (1 - Math.abs(2 * l - 1)) * s
        val hh = ((h % 360) + 360) % 360 / 60f
        val x = c * (1 - Math.abs(hh % 2 - 1))
        val (r, g, b) = when (hh.toInt()) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        val m = l - c / 2
        return Color.rgb(((r + m) * 255 + 0.5f).toInt(), ((g + m) * 255 + 0.5f).toInt(), ((b + m) * 255 + 0.5f).toInt())
    }

    /** #rgb, #rgba, #rrggbb, #rrggbbaa (CSS-Reihenfolge, Alpha zuletzt). */
    fun parseHex(v: String): Int? {
        val h = v.removePrefix("#")
        val full = when (h.length) {
            3, 4 -> h.map { "$it$it" }.joinToString("")
            6, 8 -> h
            else -> return null
        }
        val n = full.toLongOrNull(16) ?: return null
        return if (full.length == 6) (0xFF000000 or n).toInt()
        else (((n and 0xFF) shl 24) or (n shr 8)).toInt()
    }

    /** `var(--name, ersatz)` rekursiv einsetzen. */
    fun expand(s: String, depth: Int): String {
        if (depth > 12 || !s.contains("var(")) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val j = s.indexOf("var(", i)
            if (j < 0) { sb.append(s, i, s.length); break }
            sb.append(s, i, j)
            var lvl = 0; var k = j + 3; var comma = -1
            while (k < s.length) {
                when (s[k]) {
                    '(' -> lvl++
                    ')' -> { lvl--; if (lvl == 0) break }
                    ',' -> if (lvl == 1 && comma < 0) comma = k
                }
                k++
            }
            if (k >= s.length) { sb.append(s, j, s.length); break }
            val name = s.substring(j + 4, if (comma >= 0) comma else k).trim().removePrefix("--")
            val fb = if (comma >= 0) s.substring(comma + 1, k).trim() else null
            val v = raw(name) ?: fb
            if (v != null) sb.append(expand(v, depth + 1))
            i = k + 1
        }
        return sb.toString()
    }

    /**
     * CSS-Länge wie im HA-Frontend auswerten: var()-Ketten mit Ersatzwerten, min()/max(), px, % (bezogen auf [ref]).
     * Damit greifen dieselben Variablenketten wie in HA – jedes Theme kann an jeder Stelle der Kette andocken.
     */
    fun len(expr: String, ref: Float = 0f, em: Float = 16f): Float? = evalLen(expand(expr, 0).trim(), ref, em)

    private fun evalLen(t: String, ref: Float, em: Float = 16f): Float? {
        Regex("^(min|max)\\((.*)\\)$").find(t)?.let { m ->
            val vals = splitTop(m.groupValues[2]).mapNotNull { evalLen(it.trim(), ref, em) }
            if (vals.isEmpty()) return null
            return if (m.groupValues[1] == "min") vals.min() else vals.max()
        }
        // ab 3.4.4b3 (Int#70): clamp(MIN, VAL, MAX) = max(MIN, min(VAL, MAX))
        Regex("^clamp\\((.*)\\)$").find(t)?.let { m ->
            val v = splitTop(m.groupValues[1]).map { evalLen(it.trim(), ref, em) }
            if (v.size != 3 || v.any { it == null }) return null
            return maxOf(v[0]!!, minOf(v[1]!!, v[2]!!))
        }
        // ab 3.4.4b3 (Int#70): vw/vh/vmin/vmax relativ zum Bildschirm in dp (= CSS-px des Browsers)
        Regex("^(-?[0-9]*\\.?[0-9]+)(vw|vh|vmin|vmax)$").find(t)?.let { return it.groupValues[1].toFloat() / 100f * viewport(it.groupValues[2]) }
        Regex("^calc\\((.*)\\)$").find(t)?.let { return Calc(it.groupValues[1], ref, em).run() }
        Regex("^(-?[0-9]*\\.?[0-9]+)(px)?$").find(t)?.let { return it.groupValues[1].toFloatOrNull() }
        Regex("^(-?[0-9]*\\.?[0-9]+)%$").find(t)?.let { return it.groupValues[1].toFloat() / 100f * ref }
        Regex("^(-?[0-9]*\\.?[0-9]+)(em|rem)$").find(t)?.let { return it.groupValues[1].toFloat() * (if (it.groupValues[2] == "rem") 16f else em) }
        return null
    }

    /** Bildschirmgröße in dp für vw/vh/vmin/vmax (Tests: [viewportOverride]). */
    internal var viewportOverride: Pair<Float, Float>? = null
    private fun viewport(unit: String): Float {
        val (w, h) = viewportOverride ?: android.content.res.Resources.getSystem().displayMetrics.let { it.widthPixels / it.density to it.heightPixels / it.density }
        return when (unit) { "vw" -> w; "vh" -> h; "vmin" -> minOf(w, h); else -> maxOf(w, h) }
    }

    /** calc() wie CSS: + - * / und Klammern, Einheiten px, %, em, rem; min()/max() geschachtelt. */
    private class Calc(val s: String, val ref: Float, val em: Float) {
        var i = 0
        fun run(): Float? = try { val v = sum(); ws(); if (i == s.length) v else null } catch (e: Exception) { null }
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun sum(): Float { var v = prod(); while (true) { ws(); if (i >= s.length) return v
            when (s[i]) { '+' -> { i++; v += prod() }; '-' -> { i++; v -= prod() }; else -> return v } } }
        fun prod(): Float { var v = atom(); while (true) { ws(); if (i >= s.length) return v
            when (s[i]) { '*' -> { i++; v *= atom() }; '/' -> { i++; v /= atom() }; else -> return v } } }
        fun atom(): Float {
            ws()
            if (s[i] == '(') { i++; val v = sum(); ws(); i++; return v }
            val fn = Regex("^(calc|min|max|clamp)\\(").find(s.substring(i))
            if (fn != null) {
                var lvl = 0; val st = i
                while (i < s.length) { if (s[i] == '(') lvl++ else if (s[i] == ')') { lvl--; if (lvl == 0) { i++; break } }; i++ }
                return Theme.evalLen(s.substring(st, i), ref, em) ?: throw IllegalArgumentException()
            }
            val m = Regex("^-?[0-9]*\\.?[0-9]+(px|%|em|rem|vw|vh|vmin|vmax)?").find(s.substring(i)) ?: throw IllegalArgumentException()
            i += m.value.length
            return Theme.evalLen(m.value, ref, em) ?: m.value.toFloat()
        }
    }

    /**
     * CSS line-height in dp: Zahl = Vielfaches der Schriftgröße [fontDp] (HA: --ha-line-height-normal 1.6,
     * -condensed 1.2, -expanded 2), px/em wie Längen; `normal` → null (Schriftmetrik).
     */
    fun lineHeight(expr: String, fontDp: Float): Float? {
        val v = expand(expr, 0).trim()
        if (v.isEmpty() || v == "normal" || v == "initial" || v == "inherit") return null
        v.toFloatOrNull()?.let { return it * fontDp }
        return len(v, fontDp, fontDp)
    }

    /** Abstand wie HA `--ha-space-<n>` (Standard n × 4 px), in dp. */
    fun space(n: Int): Float = len("var(--ha-space-$n)") ?: (n * 4f)

    // --- Schrift wie HA (--ha-font-size-*, --ha-font-weight-*) ---

    /** Schriftgröße in dp: Token (`m`, `xl` …) → `var(--ha-font-size-<t>)`, sonst beliebiger CSS-Ausdruck (Kette). */
    fun fs(expr: String, def: Float, em: Float = 16f): Float =
        len(if (expr.contains("(") || expr.endsWith("px")) expr else "var(--ha-font-size-$expr)", 0f, em) ?: def

    /** Schriftstärke: Token (`medium`, `bold`, `body` …) → `var(--ha-font-weight-<t>)`, sonst CSS-Ausdruck. */
    fun fw(expr: String, def: Int): Int {
        val v = expand(if (expr.contains("(") || expr[0].isDigit()) expr else "var(--ha-font-weight-$expr)", 0).trim()
        return when (v) { "normal" -> 400; "bold" -> 700; "lighter" -> 300; "bolder" -> 700; else -> v.toFloatOrNull()?.toInt() ?: def }
    }

    /** Schriftfamilien, die Android mitbringt (fonts.xml samt Aliasen), wie der Browser sie auflöst. */
    private val FAMILIES = mapOf(
        "roboto" to "sans-serif", "noto" to "sans-serif", "noto sans" to "sans-serif", "sans-serif" to "sans-serif",
        "system-ui" to "sans-serif", "ui-sans-serif" to "sans-serif", "arial" to "sans-serif", "helvetica" to "sans-serif",
        "tahoma" to "sans-serif", "verdana" to "sans-serif",
        "serif" to "serif", "ui-serif" to "serif", "times" to "serif", "times new roman" to "serif", "georgia" to "serif",
        "palatino" to "serif", "baskerville" to "serif", "goudy" to "serif", "noto serif" to "serif",
        "monospace" to "monospace", "ui-monospace" to "monospace", "courier" to "monospace", "courier new" to "monospace",
        "monaco" to "monospace", "droid sans mono" to "monospace", "cutive mono" to "monospace")

    /** font-family-Liste wie der Browser auflösen: erste auf dem Gerät vorhandene Familie, sonst null. */
    fun family(expr: String): String? = splitTop(expand(expr, 0), ',')
        .map { it.trim().trim('"', '\'').lowercase() }.firstNotNullOfOrNull { FAMILIES[it] }

    /** Typeface zur CSS-Stärke in der Familie des Themes (Roboto: light/regular/medium/bold; ab Android 9 jede Stärke). */
    fun typeface(weight: Int, familyVar: String = "var(--ha-font-family-body)"): android.graphics.Typeface {
        val fam = family(familyVar) ?: "sans-serif"
        if (android.os.Build.VERSION.SDK_INT >= 28) return android.graphics.Typeface.create(android.graphics.Typeface.create(fam, android.graphics.Typeface.NORMAL), weight.coerceIn(1, 1000), false)
        if (fam != "sans-serif") return android.graphics.Typeface.create(fam, if (weight >= 600) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        return when {
            weight < 350 -> android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
            weight < 450 -> android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            weight < 600 -> android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            else -> android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
    }

    private fun splitTop(s: String): List<String> {
        val out = ArrayList<String>(); var lvl = 0; var start = 0
        for (i in s.indices) when (s[i]) {
            '(' -> lvl++
            ')' -> lvl--
            ',' -> if (lvl == 0) { out += s.substring(start, i); start = i + 1 }
        }
        out += s.substring(start); return out
    }

    // --- ha-card ---

    fun cardRadius(): Float = px("ha-card-border-radius") ?: px("ha-border-radius-lg") ?: 12f
    fun cardBorderWidth(): Float = px("ha-card-border-width") ?: 1f
    fun cardBorderColor(): Int = color(arrayOf("ha-card-border-color", "divider-color"), 0x1FE1E1E1)

    // --- Anbindung an HA ---

    /** Modus laut Profil: auto (kein Wert = HA-Systemstandard, siehe rebuild), dark, light. */
    fun mode(): String {
        modeOverride?.let { return it }
        val s = selection ?: return "auto"
        return if (!s.has("dark") || s.isNull("dark")) "auto" else if (s.optBoolean("dark")) "dark" else "light"
    }

    fun selectedTheme(): String = dashTheme.ifEmpty { selection?.optString("theme").orEmpty().takeUnless { it == "null" }.orEmpty() }

    /** Stand für die Integration: gewählt (Profil) und tatsächlich gezeigt. */
    fun stateJson(): JSONObject = JSONObject().put("theme", selectedTheme()).put("mode", mode()).put("effective", name).put("dark", dark)
        .put("system_dark", systemDark).put("base_theme", lastBase)
        .put("check", check())

    private fun glob(p: String) = Regex("^" + p.split("*").joinToString(".*") { Regex.escape(it) } + "$")

    /**
     * Grundlage der Theme-Prüfung in der Integration: Variablen des Themes (ohne reine Oberflächen-Variablen),
     * davon von der App gelesene, und Werte, die die App nicht lesen konnte.
     */
    fun check(): JSONObject {
        val all = state.themeKeys
        // Wert einer Theme-Variablen (oberste Ebene), ohne used zu verändern
        fun value(k: String): String? { for (l in state.layers) l[k]?.let { return it }; return null }
        fun refs(v: String?) = v?.let { Regex("var\\(\\s*--([A-Za-z0-9_-]+)").findAll(it).map { m -> m.groupValues[1] }.toList() } ?: emptyList()
        // Auswertbar: von der App gelesen (zur Laufzeit) oder lesbar (Quellen/Muster), dazu alles, worauf diese per var() verweisen
        val readable = all.filter { k -> k in used || k in readNames || readPatterns.any { it.matches(k) } }.toMutableSet()
        // Schriftfamilien: wirksam, wenn die Liste (wie im Browser) auf eine Familie des Geräts führt
        for (k in all) if (k.contains("font-family")) {
            val v = value(k) ?: continue
            if (family(v) != null) readable += k else unparsed[k] = v.take(200)
        }
        // Hintergrundfilter: nachgebildet werden blur, saturate, contrast, brightness – andere Funktionen melden
        for (k in all) if (k.endsWith("backdrop-filter")) {
            val v = value(k) ?: continue
            val fns = Regex("([a-z-]+)\\(").findAll(expand(v, 0)).map { it.groupValues[1] }.toSet() -
                setOf("blur", "saturate", "contrast", "brightness", "calc", "min", "max", "var")
            if (fns.isNotEmpty()) unparsed[k] = v.take(200)
        }
        // auch über Standardwerte: liest die App z. B. ha-color-fill-primary-normal-resting, wirkt das Theme über ha-color-primary-*
        val queue = ArrayDeque(readable + (readNames + used).filter { it !in all })
        while (queue.isNotEmpty()) for (r in refs(value(queue.removeFirst()))) if (r in all && readable.add(r)) queue.add(r)
        // Nur aus card-mod-Stilen verwendete Variablen: wirken über card-mod (eigener Hinweis), nicht einzeln melden
        val fromCardMod = all.filter { it.startsWith("card-mod-") || it.startsWith("uix-") }.flatMap { refs(value(it)) }.toMutableSet()
        val q2 = ArrayDeque(fromCardMod)
        while (q2.isNotEmpty()) for (r in refs(value(q2.removeFirst()))) if (fromCardMod.add(r)) q2.add(r)
        val keys = all.filter { k -> ignored.none { it.matches(k) } && !(k in fromCardMod && k !in readable) }.sorted()
        return JSONObject()
            .put("keys", org.json.JSONArray(keys))
            .put("used", org.json.JSONArray(keys.filter { it in readable }))
            .put("unparsed", JSONObject(unparsed.toMap()))
    }

    /**
     * Themes (inkl. HA-Standard-Themes) und Profilauswahl laden und abonnieren.
     * onChange(visual): bei jeder Änderung der Auswahl; visual = Darstellung hat sich geändert.
     */
    fun load(c: HaClient, onChange: (Boolean) -> Unit) {
        fun fetchThemes() = c.request(JSONObject().put("type", "frontend/get_themes")) { ok, msg ->
            if (ok) onChange(setThemes(msg.optJSONObject("result")))
        }
        fetchThemes()
        c.subscribe(JSONObject().put("type", "subscribe_events").put("event_type", "themes_updated")) { fetchThemes() }
        c.subscribe(JSONObject().put("type", "frontend/subscribe_user_data").put("key", "theme"), onResult = { ok, _ ->
            if (!ok) c.request(JSONObject().put("type", "frontend/get_user_data").put("key", "theme")) { ok2, m2 ->
                if (ok2) onChange(setSelection(m2.optJSONObject("result")?.optJSONObject("value")))
            }
        }) { ev ->
            onChange(setSelection(ev.optJSONObject("value")))
        }
    }
}
