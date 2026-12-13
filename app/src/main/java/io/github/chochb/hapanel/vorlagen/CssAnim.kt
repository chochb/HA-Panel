package io.github.chochb.hapanel

/**
 * ab 3.2bX (Int#40): CSS-Animationen aus card_mod (`@keyframes`, `animation`, `animation-*`) – reiner Teil ohne
 * Android-Typen (Parser, Zeitfunktionen, Interpolation), damit er in Unit-Tests läuft. Abgespielt von [CardAnims].
 *
 * Unterstützt: Eigenschaften opacity, transform (scale/scaleX/scaleY, rotate, translate/translateX/translateY),
 * box-shadow (erster äußerer Schatten) bzw. filter: drop-shadow(…), border-color (auch Farbe aus `border`),
 * background-color/background (nur Farbe), color/--icon-color/--tile-color/--card-mod-icon-color/--tile-icon-color.
 * Zeitfunktionen linear, ease, ease-in, ease-out, ease-in-out, cubic-bezier(), steps(n[, start|end]), step-start/-end,
 * auch je Keyframe (`animation-timing-function` im Keyframe). Fehlt 0 % bzw. 100 %, gilt dort der Grundwert (wie CSS).
 * Werte werden je Eigenschaft als Kanäle (FloatArray) interpoliert, Farben vormultipliziert (wie Browser).
 */
object CssAnim {
    // ------------------------------------------------------------ Eigenschaften (Kanäle)

    const val OPACITY = 0      // [a]
    const val TRANSFORM = 1    // [scaleX, scaleY, rotateDeg, translateX, translateY] (px = dp)
    const val SHADOW = 2       // [x, y, blur, spread, r·a, g·a, b·a, a]
    const val BORDER = 3       // [r·a, g·a, b·a, a]
    const val BACKGROUND = 4   // dto.
    const val COLOR = 5        // dto. (Symbolfarbe)
    const val PROPS = 6
    val CHANNELS = intArrayOf(1, 5, 8, 4, 4, 4)

    /** CSS-Eigenschaft → Kanalgruppe (null = nicht animierbar hier). */
    fun propOf(name: String): Int? = when (name.trim().lowercase()) {
        "opacity" -> OPACITY
        "transform" -> TRANSFORM
        "box-shadow", "filter" -> SHADOW
        "border-color", "border" -> BORDER
        "background-color", "background", "--ha-card-background", "--card-background-color" -> BACKGROUND
        "color", "--icon-color", "--tile-color", "--card-mod-icon-color", "--tile-icon-color", "--state-icon-color", "--icon-primary-color" -> COLOR
        else -> null
    }

    /** Grundwerte ohne Stil: opacity 1, transform none, kein Schatten, transparente Farben. */
    fun identity(prop: Int, out: FloatArray) {
        java.util.Arrays.fill(out, 0f)
        when (prop) {
            OPACITY -> out[0] = 1f
            TRANSFORM -> { out[0] = 1f; out[1] = 1f }
        }
    }

    // ------------------------------------------------------------ Zeitfunktionen

    class Timing internal constructor(val steps: Int, val jumpStart: Boolean, val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
        val linear: Boolean get() = steps == 0 && x1 == y1 && x2 == y2
        override fun equals(other: Any?) = other is Timing && other.steps == steps && other.jumpStart == jumpStart &&
            other.x1 == x1 && other.y1 == y1 && other.x2 == x2 && other.y2 == y2
        override fun hashCode() = steps * 31 + x1.hashCode() * 7 + y2.hashCode()
    }

    fun bezier(x1: Float, y1: Float, x2: Float, y2: Float) = Timing(0, false, x1.coerceIn(0f, 1f), y1, x2.coerceIn(0f, 1f), y2)
    val LINEAR = bezier(0f, 0f, 1f, 1f)
    val EASE = bezier(0.25f, 0.1f, 0.25f, 1f)
    val EASE_IN = bezier(0.42f, 0f, 1f, 1f)
    val EASE_OUT = bezier(0f, 0f, 0.58f, 1f)
    val EASE_IN_OUT = bezier(0.42f, 0f, 0.58f, 1f)

    /** Zeitfunktion aus CSS; null = kein solcher Wert. */
    fun timing(s: String): Timing? {
        val v = s.trim().lowercase()
        when (v) {
            "linear" -> return LINEAR
            "ease" -> return EASE
            "ease-in" -> return EASE_IN
            "ease-out" -> return EASE_OUT
            "ease-in-out" -> return EASE_IN_OUT
            "step-start" -> return Timing(1, true, 0f, 0f, 0f, 0f)
            "step-end" -> return Timing(1, false, 0f, 0f, 0f, 0f)
        }
        if (v.startsWith("cubic-bezier(") && v.endsWith(")")) {
            val n = v.substring(13, v.length - 1).split(',').map { it.trim().toFloatOrNull() ?: return null }
            if (n.size != 4) return null
            return bezier(n[0], n[1], n[2], n[3])
        }
        if (v.startsWith("steps(") && v.endsWith(")")) {
            val a = v.substring(6, v.length - 1).split(',').map { it.trim() }
            val n = a[0].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val start = a.getOrNull(1).let { it == "start" || it == "jump-start" }
            return Timing(n, start, 0f, 0f, 0f, 0f)
        }
        return null
    }

    /** Zeitfunktion auf Fortschritt t (0..1) anwenden. */
    fun ease(t: Float, tm: Timing): Float {
        if (tm.steps > 0) {
            val n = tm.steps
            var k = Math.floor((t * n).toDouble()).toInt()
            if (tm.jumpStart) k++
            if (t >= 1f && !tm.jumpStart) k = n
            return (k.toFloat() / n).coerceIn(0f, 1f)
        }
        if (tm.linear || t <= 0f || t >= 1f) return t
        // x(s) = t nach s auflösen (Newton, dann Halbierung), Ergebnis y(s)
        var s = t
        for (i in 0 until 8) {
            val x = bez(s, tm.x1, tm.x2) - t
            if (Math.abs(x) < 1e-5f) return bez(s, tm.y1, tm.y2)
            val d = bezD(s, tm.x1, tm.x2)
            if (Math.abs(d) < 1e-6f) break
            s -= x / d
        }
        var lo = 0f; var hi = 1f; s = t
        for (i in 0 until 30) {
            val x = bez(s, tm.x1, tm.x2)
            if (Math.abs(x - t) < 1e-5f) break
            if (x < t) lo = s else hi = s
            s = (lo + hi) / 2f
        }
        return bez(s, tm.y1, tm.y2)
    }

    private fun bez(s: Float, p1: Float, p2: Float): Float { val u = 1f - s; return 3f * u * u * s * p1 + 3f * u * s * s * p2 + s * s * s }
    private fun bezD(s: Float, p1: Float, p2: Float): Float { val u = 1f - s; return 3f * u * u * p1 + 6f * u * s * (p2 - p1) + 3f * s * s * (1f - p2) }

    // ------------------------------------------------------------ animation / animation-*

    const val NORMAL = 0; const val REVERSE = 1; const val ALTERNATE = 2; const val ALTERNATE_REVERSE = 3

    /** Eine Animation (Zeiten in ms, [iterations] = POSITIVE_INFINITY für infinite). */
    class Spec(val name: String, val duration: Float, val timing: Timing, val delay: Float, val iterations: Float,
               val direction: Int, val fillForwards: Boolean, val fillBackwards: Boolean, val paused: Boolean) {
        val infinite: Boolean get() = iterations.isInfinite()
    }

    private val DIRECTIONS = mapOf("normal" to NORMAL, "reverse" to REVERSE, "alternate" to ALTERNATE, "alternate-reverse" to ALTERNATE_REVERSE)

    /** Zeit in ms (`1.6s`, `200ms`); null = keine Zeit. */
    fun time(s: String): Float? {
        val v = s.trim().lowercase()
        return when {
            v.endsWith("ms") -> v.dropLast(2).toFloatOrNull()
            v.endsWith("s") -> v.dropLast(1).toFloatOrNull()?.times(1000f)
            else -> null
        }
    }

    private class Builder {
        var name = "none"; var duration = 0f; var timing = EASE; var delay = 0f; var iterations = 1f
        var direction = NORMAL; var fwd = false; var bwd = false; var paused = false
        fun build() = Spec(name, duration, timing, delay, iterations, direction, fwd, bwd, paused)
    }

    /**
     * Animationen aus den Eigenschaften eines Ziels: Kurzform `animation` (Liste mit Kommas), danach die Einzelangaben
     * (`animation-name`, `-duration`, `-timing-function`, `-delay`, `-iteration-count`, `-direction`, `-fill-mode`,
     * `-play-state`; Listen wiederholen sich wie in CSS). Ohne Namen, mit `none` oder Dauer 0: keine.
     */
    fun animations(props: Map<String, String>): List<Spec> {
        val bs = ArrayList<Builder>()
        props["animation"]?.let { a -> for (part in splitTop(a, ',')) bs += shorthand(part) }
        props["animation-name"]?.let { n ->
            val names = splitTop(n, ',')
            if (bs.isEmpty()) names.forEach { _ -> bs += Builder() }
            while (bs.size < names.size) bs += Builder()
            bs.forEachIndexed { i, b -> b.name = names.getOrNull(i) ?: "none" }
        }
        if (bs.isEmpty()) return emptyList()
        fun <T> each(key: String, f: (String) -> T?, set: (Builder, T) -> Unit) {
            val l = props[key]?.let { splitTop(it, ',') } ?: return
            if (l.isEmpty()) return
            bs.forEachIndexed { i, b -> f(l[i % l.size])?.let { set(b, it) } }
        }
        each("animation-duration", { time(it) }) { b, v -> b.duration = v }
        each("animation-delay", { time(it) }) { b, v -> b.delay = v }
        each("animation-timing-function", { timing(it) }) { b, v -> b.timing = v }
        each("animation-iteration-count", { iterations(it) }) { b, v -> b.iterations = v }
        each("animation-direction", { DIRECTIONS[it.trim().lowercase()] }) { b, v -> b.direction = v }
        each("animation-fill-mode", { it.trim().lowercase() }) { b, v -> b.fwd = v == "forwards" || v == "both"; b.bwd = v == "backwards" || v == "both" }
        each("animation-play-state", { it.trim().lowercase() }) { b, v -> b.paused = v == "paused" }
        return bs.map { it.build() }.filter { it.name != "none" && it.name.isNotEmpty() && it.duration > 0f && it.iterations > 0f }
    }

    private fun iterations(s: String): Float? = s.trim().lowercase().let { if (it == "infinite") Float.POSITIVE_INFINITY else it.toFloatOrNull()?.takeIf { n -> n >= 0f } }

    private fun shorthand(part: String): Builder {
        val b = Builder()
        var times = 0
        var named = false
        for (tok in splitTop(part, ' ')) {
            val t = tok.lowercase()
            val tm = time(t)
            when {
                tm != null -> { if (times == 0) b.duration = tm else if (times == 1) b.delay = tm; times++ }
                timing(t) != null -> b.timing = timing(t)!!
                t == "infinite" || t.toFloatOrNull() != null -> b.iterations = iterations(t) ?: 1f
                t in DIRECTIONS -> b.direction = DIRECTIONS.getValue(t)
                t == "forwards" -> b.fwd = true
                t == "backwards" -> b.bwd = true
                t == "both" -> { b.fwd = true; b.bwd = true }
                t == "none" && !named -> { b.name = "none"; named = true }
                t == "running" -> {}
                t == "paused" -> b.paused = true
                !named -> { b.name = tok.trim('"', '\''); named = true }
            }
        }
        return b
    }

    /**
     * Fortschritt im aktuellen Durchlauf (0..1, Richtung angewandt) [t] ms nach dem Start; NaN = ohne Wirkung
     * (Verzögerung ohne backwards, Ende ohne forwards).
     */
    fun progress(s: Spec, t: Float): Float {
        val local = t - s.delay
        val iter: Long; val frac: Float
        if (local < 0f) {
            if (!s.fillBackwards) return Float.NaN
            iter = 0; frac = 0f
        } else if (!s.infinite && local >= s.duration * s.iterations) {
            if (!s.fillForwards) return Float.NaN
            val whole = Math.floor(s.iterations.toDouble())
            if (s.iterations - whole.toFloat() == 0f && whole > 0) { iter = whole.toLong() - 1; frac = 1f } else { iter = whole.toLong(); frac = s.iterations - whole.toFloat() }
        } else {
            iter = (local / s.duration).toLong()
            frac = (local - iter * s.duration) / s.duration
        }
        val rev = when (s.direction) { REVERSE -> true; ALTERNATE -> iter % 2 == 1L; ALTERNATE_REVERSE -> iter % 2 == 0L; else -> false }
        return if (rev) 1f - frac else frac
    }

    /** Ist die Animation [t] ms nach dem Start vorbei (endliche Anzahl)? */
    fun finished(s: Spec, t: Float): Boolean = !s.infinite && t >= s.delay + s.duration * s.iterations

    // ------------------------------------------------------------ @keyframes

    class Keyframe(val offset: Float, val decls: Map<String, String>, val timing: Timing?)

    private val COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
    private val KF_HEAD = Regex("@(?:-webkit-)?keyframes\\s+([A-Za-z0-9_\"'-]+)\\s*\\{")

    /** `@keyframes`-Blöcke aus CSS (später definierte gewinnen wie in CSS); Keyframes nach Versatz sortiert. */
    fun keyframes(css: String): Map<String, List<Keyframe>> {
        val s = COMMENT.replace(css, " ")
        val out = LinkedHashMap<String, List<Keyframe>>()
        var from = 0
        while (true) {
            val m = KF_HEAD.find(s, from) ?: break
            val open = m.range.last
            val close = closing(s, open)
            val body = s.substring(open + 1, minOf(close, s.length))
            from = close + 1
            val frames = ArrayList<Keyframe>()
            var i = 0
            while (i < body.length) {
                val o = body.indexOf('{', i); if (o < 0) break
                val c = body.indexOf('}', o); if (c < 0) break
                val head = body.substring(i, o).trim()
                val decls = decls(body.substring(o + 1, c))
                i = c + 1
                val tm = decls["animation-timing-function"]?.let { timing(it) }
                for (sel in head.split(',')) {
                    val off = when (val x = sel.trim().lowercase()) {
                        "from" -> 0f
                        "to" -> 1f
                        else -> if (x.endsWith("%")) x.dropLast(1).trim().toFloatOrNull()?.div(100f) else null
                    } ?: continue
                    if (off < 0f || off > 1f) continue
                    frames += Keyframe(off, decls, tm)
                }
            }
            frames.sortBy { it.offset }  // stabil: gleiche Versätze in Reihenfolge
            out[m.groupValues[1].trim('"', '\'')] = frames
        }
        return out
    }

    /** Index der passenden schließenden Klammer zu s[open] == '{' (oder s.length). */
    private fun closing(s: String, open: Int): Int {
        var lvl = 0; var k = open
        while (k < s.length) { if (s[k] == '{') lvl++ else if (s[k] == '}') { lvl--; if (lvl == 0) return k }; k++ }
        return s.length
    }

    private fun decls(body: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for (d in body.split(';')) {
            val c = d.indexOf(':'); if (c <= 0) continue
            val v = d.substring(c + 1).trim().removeSuffix("!important").trim()
            if (v.isNotEmpty()) m[d.substring(0, c).trim().lowercase()] = v
        }
        return m
    }

    /**
     * CSS ohne `@keyframes`-Blöcke und diese Blöcke für sich (für card_mod-Text ohne Selektor:
     * `animation: x 1s; @keyframes x {…}` ist trotzdem „ha-card { … }“).
     */
    fun splitKeyframes(css: String): Pair<String, String> {
        val rest = StringBuilder(); val kf = StringBuilder()
        var from = 0
        while (true) {
            val m = KF_HEAD.find(css, from) ?: break
            val close = closing(css, m.range.last)
            rest.append(css, from, m.range.first)
            kf.append(css, m.range.first, minOf(close + 1, css.length)).append('\n')
            from = minOf(close + 1, css.length)
        }
        rest.append(css, from, css.length)
        return rest.toString() to kf.toString()
    }

    // ------------------------------------------------------------ Werte

    /** Wert einer Eigenschaft in Kanäle; false = nicht lesbar. [color] liest CSS-Farben (ARGB). */
    fun value(prop: Int, name: String, v0: String, color: (String) -> Int?, out: FloatArray): Boolean {
        val v = v0.trim()
        return when (prop) {
            OPACITY -> { val o = number(v) ?: return false; out[0] = o.coerceIn(0f, 1f); true }
            TRANSFORM -> transform(v, out)
            SHADOW -> shadow(v, name == "filter", color, out)
            BORDER, BACKGROUND, COLOR -> {
                val c = if (name == "border") splitTop(v, ' ').asReversed().firstNotNullOfOrNull { t -> if (t.first().isDigit() || t.first() == '.' || t in BORDER_STYLES) null else color(t) }
                    else if (v.equals("none", true) || v.equals("transparent", true)) 0 else color(v)
                c ?: return false
                premul(c, out, 0); true
            }
            else -> false
        }
    }

    private val BORDER_STYLES = setOf("none", "solid", "dashed", "dotted", "double", "groove", "ridge", "inset", "outset", "hidden")

    private fun number(v: String): Float? = v.trim().let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100f) else it.toFloatOrNull() }

    /** Länge in px (= dp); em/rem ×16. */
    fun length(v: String): Float? {
        val t = v.trim().lowercase()
        return when {
            t.endsWith("px") -> t.dropLast(2).toFloatOrNull()
            t.endsWith("rem") -> t.dropLast(3).toFloatOrNull()?.times(16f)
            t.endsWith("em") -> t.dropLast(2).toFloatOrNull()?.times(16f)
            else -> t.toFloatOrNull()
        }
    }

    private fun angle(v: String): Float? {
        val t = v.trim().lowercase()
        return when {
            t.endsWith("deg") -> t.dropLast(3).toFloatOrNull()
            t.endsWith("grad") -> t.dropLast(4).toFloatOrNull()?.times(0.9f)
            t.endsWith("rad") -> t.dropLast(3).toFloatOrNull()?.let { Math.toDegrees(it.toDouble()).toFloat() }
            t.endsWith("turn") -> t.dropLast(4).toFloatOrNull()?.times(360f)
            else -> t.toFloatOrNull()?.takeIf { it == 0f }
        }
    }

    private val FN = Regex("([a-zA-Z0-9]+)\\(([^)]*)\\)")

    /** transform: Funktionen zusammengefasst (Skalen multipliziert, Drehung/Verschiebung addiert; Reihenfolge vereinfacht). */
    fun transform(v: String, out: FloatArray): Boolean {
        identity(TRANSFORM, out)
        if (v.equals("none", true)) return true
        var any = false
        for (m in FN.findAll(v)) {
            val args = m.groupValues[2].split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            if (args.isEmpty()) continue
            when (m.groupValues[1].lowercase()) {
                "scale", "scale3d" -> { val x = number(args[0]) ?: continue; val y = args.getOrNull(1)?.let { number(it) } ?: x; out[0] *= x; out[1] *= y }
                "scalex" -> { out[0] *= number(args[0]) ?: continue }
                "scaley" -> { out[1] *= number(args[0]) ?: continue }
                "rotate", "rotatez" -> { out[2] += angle(args[0]) ?: continue }
                "translate" -> { out[3] += length(args[0]) ?: 0f; out[4] += args.getOrNull(1)?.let { length(it) } ?: 0f }
                "translatex" -> { out[3] += length(args[0]) ?: continue }
                "translatey" -> { out[4] += length(args[0]) ?: continue }
                else -> continue
            }
            any = true
        }
        return any
    }

    /** box-shadow (erster äußerer) bzw. filter: drop-shadow(x y blur farbe); none = leer und durchsichtig. */
    fun shadow(v: String, filter: Boolean, color: (String) -> Int?, out: FloatArray): Boolean {
        java.util.Arrays.fill(out, 0f)
        if (v.equals("none", true)) return true
        val src = if (filter) {
            val i = v.indexOf("drop-shadow(")
            if (i < 0) return false
            v.substring(i + 12, closingParen(v, i + 11))
        } else splitTop(v, ',').firstOrNull { p -> splitTop(p, ' ').none { it.equals("inset", true) } } ?: return false
        val lens = ArrayList<Float>(4); var c: Int? = null
        for (t in splitTop(src, ' ')) {
            val f = t.first()
            if (f.isDigit() || f == '-' || f == '.' || f == '+') length(t)?.let { lens += it } ?: return false
            else c = color(t) ?: c
        }
        if (lens.size < 2) return false
        out[0] = lens[0]; out[1] = lens[1]; out[2] = lens.getOrElse(2) { 0f }.coerceAtLeast(0f)
        out[3] = if (filter) 0f else lens.getOrElse(3) { 0f }
        premul(c ?: 0xFF000000.toInt(), out, 4)
        return true
    }

    private fun closingParen(s: String, open: Int): Int {
        var lvl = 0; var k = open
        while (k < s.length) { if (s[k] == '(') lvl++ else if (s[k] == ')') { lvl--; if (lvl == 0) return k }; k++ }
        return s.length
    }

    /** ARGB → vormultipliziert [r·a, g·a, b·a, a] (0..1) ab [at]. */
    fun premul(c: Int, out: FloatArray, at: Int) {
        val a = (c ushr 24) / 255f
        out[at] = ((c shr 16) and 0xFF) / 255f * a
        out[at + 1] = ((c shr 8) and 0xFF) / 255f * a
        out[at + 2] = (c and 0xFF) / 255f * a
        out[at + 3] = a
    }

    /** Vormultipliziert (ab [at]) → ARGB. */
    fun argb(v: FloatArray, at: Int): Int {
        val a = v[at + 3].coerceIn(0f, 1f)
        if (a <= 0f) return 0
        fun ch(x: Float) = (x / a * 255f + 0.5f).toInt().coerceIn(0, 255)
        return ((a * 255f + 0.5f).toInt() shl 24) or (ch(v[at]) shl 16) or (ch(v[at + 1]) shl 8) or ch(v[at + 2])
    }

    /** Auf oberster Ebene trennen (nicht in Klammern/Anführungszeichen), leere Teile weg. */
    fun splitTop(s: String, sep: Char): List<String> {
        val out = ArrayList<String>(); var lvl = 0; var q: Char? = null; val cur = StringBuilder()
        fun flush() { val t = cur.toString().trim(); if (t.isNotEmpty()) out += t; cur.setLength(0) }
        for (ch in s) {
            when {
                q != null -> { if (ch == q) q = null; cur.append(ch) }
                ch == '\'' || ch == '"' -> { q = ch; cur.append(ch) }
                ch == '(' -> { lvl++; cur.append(ch) }
                ch == ')' -> { lvl--; cur.append(ch) }
                lvl == 0 && (ch == sep || (sep == ' ' && ch.isWhitespace())) -> flush()
                else -> cur.append(ch)
            }
        }
        flush()
        return out
    }

    // ------------------------------------------------------------ Spuren und Programm

    /** Keyframes einer Eigenschaft; values[i] == null = Grundwert (fehlendes 0 %/100 %). */
    class Track(val prop: Int, val offsets: FloatArray, val values: Array<FloatArray?>, val timings: Array<Timing?>)

    class Anim(val spec: Spec, val tracks: List<Track>)

    /** Alle Animationen eines Ziels; [props] = Bitmaske der animierten Kanalgruppen. */
    class Program(val anims: List<Anim>) {
        val props: Int = anims.fold(0) { m, a -> a.tracks.fold(m) { m2, t -> m2 or (1 shl t.prop) } }
        val infinite: Boolean get() = anims.any { it.spec.infinite }
        fun has(prop: Int) = (props and (1 shl prop)) != 0
    }

    /**
     * Programm aus den Eigenschaften eines Ziels ([props], mit `animation*`) und den `@keyframes` in [css].
     * Nur Animationen mit bekannten Keyframes und mindestens einer lesbaren Eigenschaft; sonst null.
     */
    fun program(css: String, props: Map<String, String>, color: (String) -> Int?): Program? {
        val specs = animations(props).filter { !it.paused }
        if (specs.isEmpty()) return null
        val kfs = keyframes(css)
        val anims = specs.mapNotNull { s -> kfs[s.name]?.let { tracks(it, color) }?.takeIf { it.isNotEmpty() }?.let { Anim(s, it) } }
        return if (anims.isEmpty()) null else Program(anims)
    }

    /** Je Eigenschaft eine Spur; fehlt 0 % oder 100 %, wird der Grundwert ergänzt. */
    fun tracks(frames: List<Keyframe>, color: (String) -> Int?): List<Track> {
        val out = ArrayList<Track>()
        for (prop in 0 until PROPS) {
            val offs = ArrayList<Float>(); val vals = ArrayList<FloatArray?>(); val tms = ArrayList<Timing?>()
            for (f in frames) {
                // spätere Angabe derselben Gruppe im Keyframe gewinnt (z. B. color nach --icon-color)
                var v: FloatArray? = null
                for ((k, raw) in f.decls) if (propOf(k) == prop) {
                    val a = FloatArray(CHANNELS[prop])
                    if (value(prop, k, raw, color, a)) v = a
                }
                if (v == null) continue
                offs += f.offset; vals += v; tms += f.timing
            }
            if (offs.isEmpty()) continue
            if (offs.first() > 0f) { offs.add(0, 0f); vals.add(0, null); tms.add(0, null) }
            if (offs.last() < 1f) { offs += 1f; vals += null; tms += null }
            out += Track(prop, offs.toFloatArray(), vals.toTypedArray(), tms.toTypedArray())
        }
        return out
    }

    /** Ausgabe eines Bildes: je Kanalgruppe gesetzt? und Werte. Einmal anlegen, je Bild wiederverwenden. */
    class Out {
        val has = BooleanArray(PROPS)
        val v: Array<FloatArray> = Array(PROPS) { FloatArray(CHANNELS[it]) }
    }

    /** Wert einer Spur bei Fortschritt [p] (0..1) in [out]; [base] = Grundwert der Eigenschaft. Ohne Zuweisungen. */
    fun sample(tr: Track, p: Float, def: Timing, base: FloatArray, out: FloatArray) {
        val o = tr.offsets
        var i = 0
        while (i < o.size - 2 && p >= o[i + 1]) i++
        val a = tr.values[i] ?: base
        val b = tr.values[i + 1] ?: base
        val span = o[i + 1] - o[i]
        val u = if (span <= 0f) 1f else ((p - o[i]) / span).coerceIn(0f, 1f)
        val e = ease(u, tr.timings[i] ?: def)
        for (k in out.indices) out[k] = a[k] + (b[k] - a[k]) * e
    }

    /**
     * Bild zur Zeit [t] (ms seit Start): Kanalgruppen aller laufenden Animationen in [out] (spätere Animationen
     * überschreiben frühere wie in CSS). Rückgabe: läuft noch etwas (sonst kann der Animator enden)?
     */
    fun frame(pg: Program, t: Float, base: Array<FloatArray>, out: Out): Boolean {
        java.util.Arrays.fill(out.has, false)
        var running = false
        for (an in pg.anims) {
            if (!finished(an.spec, t)) running = true
            val p = progress(an.spec, t)
            if (p.isNaN()) continue
            for (tr in an.tracks) { sample(tr, p, an.spec.timing, base[tr.prop], out.v[tr.prop]); out.has[tr.prop] = true }
        }
        return running
    }
}
