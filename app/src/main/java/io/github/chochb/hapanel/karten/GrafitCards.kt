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
private const val CAM_REFRESH_MS = 10_000L

object Grafit {
    /** Live-Karten nach Dashboard und Schlüssel (schwach gehalten: ein neu gebautes Dashboard ersetzt sie). */
    private val live = HashMap<String, WeakReference<GrafitView>>()

    /** Zeitpunkt des letzten Tastendrucks (Messung Tipp → Live-Antwort im Perf-Log). */
    @Volatile var lastTap = 0L
    private var idleRuns = 0
    private var idleLogged = 0L

    fun register(dashboard: String, key: String, v: GrafitView) { live["$dashboard|$key"] = WeakReference(v) }

    /** dashboard_live der Integration: neue hp je Karte. */
    fun update(dashboard: String, cards: JSONObject) {
        val t0 = android.os.SystemClock.uptimeMillis()
        val tap = lastTap.takeIf { it > 0 }?.let { t0 - it }
        var n = 0
        for (k in cards.keys()) {
            val v = live["$dashboard|$k"]?.get() ?: continue
            cards.optJSONObject(k)?.let { v.bind(it); n++ }
        }
        // ab 3.4.7b3: leere Läufe (keine Grafit-Karte sichtbar) nur gesammelt einmal je Minute – sonst flutet die Zeile
        // logcat (~1/s) und ältere Einträge (Sprache, Verbindung) sind nach wenigen Minuten weg
        val ms = android.os.SystemClock.uptimeMillis() - t0
        val sinceTap = tap?.takeIf { it < 30_000 }
        if (n > 0 || sinceTap != null || ms >= 16) {
            Perf.log("grafit", "live cards=$n ms=$ms" + (sinceTap?.let { " seitTipp=$it" } ?: ""))
        } else {
            idleRuns++
            if (t0 - idleLogged >= 60_000) { Perf.log("grafit", "live leer ×$idleRuns (1 min)"); idleRuns = 0; idleLogged = t0 }
        }
        live.entries.removeAll { it.value.get() == null }
    }

    /**
     * Palette grafit-dark / grafit-day (theme.css), je nach Hell/Dunkel des HA-Themes. Mit `palette: ha` (Strategie oder
     * Karte) die Farben des Themes wie 86-theme.js themeTokens('ha'): HA-Variablen je Token, Textfarben ab 4.5:1,
     * Zeichen/LEDs ab 3:1 auf dem Kartengrund, sonst Grafit-Wert (oder Schwarz/Weiß); reicht auch das nicht, ganz Grafit.
     */
    class Pal(val cap: Int, val line: Int, val lineS: Int, val tick: Int, val gr: Int, val ink: Int, val signal: Int, val alarm: Int, val warn: Int) {
        constructor(dark: Boolean) : this(
            cap = if (dark) 0xFF1A1A19.toInt() else 0xFFFFFFFF.toInt(),
            line = if (dark) 0xFF3A3A38.toInt() else 0xFFBDBDBD.toInt(),
            lineS = if (dark) 0xFF2A2A29.toInt() else 0xFFDCDCDC.toInt(),
            tick = if (dark) 0xFF5A5956.toInt() else 0xFF9A9A9A.toInt(),
            gr = if (dark) 0xFFB3AEA7.toInt() else 0xFF4A4A4A.toInt(),
            ink = if (dark) 0xFFE8E5E0.toInt() else 0xFF141414.toInt(),
            signal = if (dark) 0xFFF0703A.toInt() else 0xFFE5531A.toInt(),
            alarm = if (dark) 0xFFF0675F.toInt() else 0xFFC4261D.toInt(),
            warn = if (dark) 0xFFE0A04A.toInt() else 0xFFB35A00.toInt(),
        )
    }

    /** Palette einer Karte: `palette: ha` → Theme-Farben, sonst Grafit hell/dunkel nach Theme. */
    fun palFor(card: JSONObject): Pal = if (card.optString("palette") == "ha") haPal() else Pal(Theme.dark)

    /** Deckende Theme-Farbe der ersten gesetzten Variable; durchscheinende zählen wie in 86-theme.js als fehlend. */
    private fun opaque(vararg names: String): Int? {
        for (n in names) { val c = Theme.colorOrNull(n) ?: continue; return if (c ushr 24 == 0xFF) c else null }
        return null
    }

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }

    private fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    /** Grelle Textfarbe (Chroma über 25 %) wird wie in 86-theme.js durch Grafit ersetzt. */
    private fun loud(c: Int): Boolean {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return (maxOf(r, g, b) - minOf(r, g, b)) / 255.0 > 0.25
    }

    fun haPal(): Pal {
        val bg = opaque("ha-card-background", "card-background-color") ?: return Pal(Theme.dark)
        val base = Pal(lum(bg) < 0.18)
        fun pick(theme: Int?, fallback: Int, min: Double, text: Boolean): Int {
            if (theme != null && contrast(theme, bg) >= min && !(text && loud(theme))) return theme
            if (contrast(fallback, bg) >= min) return fallback
            return if (contrast(0xFF000000.toInt(), bg) >= contrast(0xFFFFFFFF.toInt(), bg)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val ink = pick(opaque("ha-color-text-primary", "primary-text-color"), base.ink, 4.5, true)
        val gr = pick(opaque("ha-color-text-secondary", "secondary-text-color"), base.gr, 4.5, true)
        val signal = pick(opaque("state-active-color"), base.signal, 3.0, false)
        val alarm = pick(null, base.alarm, 3.0, false)
        val warn = pick(null, base.warn, 3.0, false)
        val line = opaque("ha-color-border-neutral-quiet", "divider-color") ?: base.line
        val ok = listOf(ink, gr).all { contrast(it, bg) >= 4.5 } && listOf(signal, alarm, warn).all { contrast(it, bg) >= 3.0 }
        if (!ok) return base
        return Pal(cap = bg, line = line, lineS = base.lineS, tick = base.tick, gr = gr, ink = ink, signal = signal, alarm = alarm, warn = warn)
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
    override val types = setOf("custom:grafit-room", "custom:grafit-card", "custom:grafit-glance", "custom:grafit-media", "custom:grafit-key", "custom:grafit-cameras")

    // ab 2.44: der Integration melden (sonst prüft sie die Karten als „geht nicht“). Gezeichnet wird nur aus hp (die
    // Integration rechnet die Regionen mit dem Original-Code der Karte, auch von Hand gesetzte Karten ab Int 3.1.3) –
    // daher gelten alle Optionen, die die Karte selbst liest (ab 3.3.5b3 Grafit 0.2.0, card/src/02-config.js:
    // CONFIG_KEYS, CFG_LOOK_KEYS, CFG_PLAN_KEYS und die Schlüssel je normalize*).
    private val common = listOf("hp", "_grafit_origin", "_grafit_setup", "_grafit_preview", "_grafit_phase", "screen", "language", "palette", "font")
    private val plan = listOf("include", "exclude", "switches", "cameras", "areas", "layout", "favorites_auto", "plan_favorites", "plan_views")
    private val keys = mapOf(
        "custom:grafit-room" to listOf("area", "show", "kinds", "hide", "sentence", "climate", "more") + plan,
        "custom:grafit-card" to listOf("weather", "temperature_outside", "temperature_inside", "door", "door_name", "calendars",
            "holiday_calendar", "scenes", "lights", "cover", "media_player", "media_name", "favorites", "volume_start", "volume_step",
            "phase_entity", "phase_times", "night_entity", "alarm", "wake_time", "night", "warnings", "energy", "aspect", "display",
            "demo", "auto", "view", "views", "motion", "parts") + plan,
        "custom:grafit-glance" to listOf("topic", "floor", "area") + plan,
        // entity/entities: ältere Strategie-Stände
        "custom:grafit-media" to listOf("entity", "entities", "players", "favorites", "volume_start", "volume_step"),
        "custom:grafit-key" to listOf("entity", "name", "icon", "tap", "hold", "confirm"),
        // Grafit 0.1.2 (#45): Kamerabilder je Raum
        "custom:grafit-cameras" to listOf("area", "floor", "hide") + plan,
    )
    override val specs = keys.mapValues { (_, k) -> org.json.JSONObject().put("keys", org.json.JSONArray(common + k)).toString() }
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
 * Spalte in Lesereihenfolge (88-columns.js colAssign mit exakter Suche; `flow: true` = colFlow).
 */
object GrafitColumnsType : CardType {
    override val types = setOf("custom:grafit-columns")
    override val specs = mapOf("custom:grafit-columns" to """{"keys": ["cards", "max_columns", "flow", "_grafit_origin"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun create(card: JSONObject, p: Panel): View? {
        val a = card.optJSONArray("cards") ?: return null
        val maxCols = card.optInt("max_columns", 4).coerceAtLeast(1)
        val box = GrafitColumns(p.act, maxCols, card.optBoolean("flow"))
        for (i in 0 until a.length()) {
            val c = a.optJSONObject(i) ?: continue
            val v = Cards.create(c, p) ?: continue
            v.tag = c.optString("type")
            box.addView(v)
        }
        return box
    }
}

class GrafitColumns(ctx: Context, private val maxCols: Int, private val flow: Boolean = false) : ViewGroup(ctx) {
    private val gapV = ctx.dpi(24)
    private val minW = ctx.dpi(320)
    private val nowGap = ctx.dpi(8)
    private val colKey = ctx.dpi(72)
    private var gapH = ctx.dpi(32)
    private var cols = 1
    private var assign = IntArray(0)
    private var assignKey = ""

    /** Glance unter der Home-Karte (Index 1) oder -1, wie _glance(). */
    private fun glance() = if (childCount > 1 && getChildAt(0).tag == "custom:grafit-card" && getChildAt(1).tag == "custom:grafit-glance") 1 else -1

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        // HA: schmale Ansicht (≤ 600 CSS-px) 8 statt 32 Abstand
        gapH = context.dpi(if (w <= context.dpi(600)) 8 else 32)
        val fit = ((w + gapH) / (minW + gapH)).coerceIn(1, maxCols)
        // eine Raumliste (keine Home-Karte vorn) hat nie mehr Spalten als Karten
        cols = if (childCount > 0 && getChildAt(0).tag == "custom:grafit-card") fit else fit.coerceAtMost(maxOf(1, childCount))
        val cw = (w - gapH * (cols - 1)) / cols
        val hsC = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), hsC)
        val key = "$cols|$childCount"
        if (key != assignKey || assign.size != childCount) { assign = place(); assignKey = key }
        setMeasuredDimension(w, layoutOf(IntArray(childCount) { getChildAt(it).measuredHeight }, assign, glance()).second.maxOrNull() ?: 0)
    }

    /** Oberkanten und Spaltenenden einer Zuordnung (colLayout). */
    private fun layoutOf(hs: IntArray, col: IntArray, g: Int): Pair<IntArray, IntArray> {
        val ends = IntArray(cols); val last = IntArray(cols) { -1 }; val tops = IntArray(hs.size)
        for (i in hs.indices) {
            val k = col[i].coerceIn(0, cols - 1)
            val gap = if (last[k] < 0) 0 else if (last[k] == 0 && i == g) nowGap else gapV
            tops[i] = ends[k] + gap; ends[k] = tops[i] + hs[i]; last[k] = i
        }
        return tops to ends
    }

    private fun spread(e: IntArray) = (e.maxOrNull() ?: 0) - (e.minOrNull() ?: 0)

    private fun place(): IntArray {
        val n = childCount
        if (cols <= 1 || n == 0) return IntArray(n)
        val hs = IntArray(n) { getChildAt(it).measuredHeight }
        val g = glance()
        return if (flow) colFlow(hs, g) else colAssign(hs, g)
    }

    /** colFlow: Listenreihenfolge, jede Karte in die Spalte, die zuerst endet. */
    private fun colFlow(hs: IntArray, g: Int): IntArray {
        val col = IntArray(hs.size); val ends = IntArray(cols); val used = IntArray(cols)
        for (i in hs.indices) {
            val k = if (i == 0 || i == g) 0 else ends.indices.minByOrNull { ends[it] } ?: 0
            ends[k] += (if (used[k] > 0) (if (i == g && k == 0) nowGap else gapV) else 0) + hs[i]; used[k]++; col[i] = k
        }
        return col
    }

    /** colAssign aus 88-columns.js: LPT, bei wenigen Karten alle Aufteilungen (≤ 20000), sonst Verschieben/Tauschen. */
    private fun colAssign(hs: IntArray, g: Int): IntArray {
        val c = cols
        fun pass(pin: Boolean): IntArray {
            val col = IntArray(hs.size); val ends = IntArray(c); val used = IntArray(c)
            fun put(i: Int, k: Int) { ends[k] += (if (used[k] > 0) (if (i == g && k == 0) nowGap else gapV) else 0) + hs[i]; used[k]++; col[i] = k }
            put(0, 0)
            if (pin && g > 0) put(g, 0)
            val rest = hs.indices.filter { !(it == 0 || (pin && it == g)) }.sortedWith(compareBy({ -hs[it] }, { it }))
            for (i in rest) put(i, ends.indices.minByOrNull { ends[it] } ?: 0)
            fun cost(): Pair<Int, Int> { val e = layoutOf(hs, col, g).second; return spread(e) to (e.maxOrNull() ?: 0) }
            fun better(a: Pair<Int, Int>, b: Pair<Int, Int>) = a.first < b.first || (a.first == b.first && a.second < b.second)
            var best = cost()
            var again = c > 1
            var all = 1L
            for (x in rest) { all *= c; if (all > 20000) break }
            if (c > 1 && all <= 20000) {
                var top = col.copyOf()
                for (code in 0 until all.toInt()) {
                    var x = code
                    for (j in rest.indices) { col[rest[j]] = x % c; x /= c }
                    val now = cost()
                    if (better(now, best)) { best = now; top = col.copyOf() }
                }
                top.copyInto(col)
                again = false
            }
            var rounds = 0
            while (again && rounds++ < 50) {
                again = false
                for (i in rest) {
                    val from = col[i]
                    for (k in 0 until c) {
                        if (k == from) continue
                        col[i] = k; val now = cost()
                        if (better(now, best)) { best = now; again = true; break }
                        col[i] = from
                    }
                    for (j in rest) {
                        if (j <= i || col[j] == col[i]) continue
                        val a = col[i]; col[i] = col[j]; col[j] = a
                        val now = cost()
                        if (better(now, best)) { best = now; again = true } else { col[j] = col[i]; col[i] = a }
                    }
                    for (j in rest) for (l in rest) {
                        if (l <= j || col[j] != col[l] || col[j] == col[i]) continue
                        val k = col[j]; val ci = col[i]
                        col[i] = k; col[j] = ci; col[l] = ci
                        val now = cost()
                        if (better(now, best)) { best = now; again = true } else { col[i] = ci; col[j] = k; col[l] = k }
                    }
                }
            }
            return col
        }
        val pinned = pass(true)
        if (c > 1 && g > 0) {
            val free = pass(false)
            if (spread(layoutOf(hs, pinned, g).second) - spread(layoutOf(hs, free, g).second) > colKey) return free
        }
        return pinned
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (r - l - gapH * (cols - 1)) / cols
        val tops = layoutOf(IntArray(childCount) { getChildAt(it).measuredHeight }, assign, glance()).first
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val x = assign.getOrElse(i) { 0 }.coerceIn(0, cols - 1) * (cw + gapH)
            v.layout(x, tops[i], x + cw, tops[i] + v.measuredHeight)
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

/** So lange zeigt eine Taste nach dem Tippen den erwarteten Zustand, wenn keine Live-Antwort kommt. */
private const val PENDING_MS = 5000L

/** Eine Grafit-Karte. */
class GrafitView(private val p: Panel, private val card: JSONObject, private var hp: JSONObject) : LinearLayout(p.act) {
    private val ctx = p.act
    private val pal = Grafit.palFor(card)
    private val type = hp.optString("grafit")
    private var armed: String? = null
    private var mediaSel: String? = null
    private var clock: TextView? = null
    private var clockRegion: String? = null
    /** Gezeichnete Regionen: HTML + Ansicht, damit eine Live-Antwort nur geänderte Regionen neu aufbaut. */
    private val drawn = LinkedHashMap<String, Pair<String, View>>()
    private var drawnShell = ""
    private var drawnBody = 0
    /** Sofortige Rückmeldung je Taste: erwarteter Zustand bis die Live-Antwort ihn bestätigt (höchstens PENDING_MS). */
    private val pending = HashMap<String, Pair<Boolean, Long>>()
    private val keyOn = HashMap<String, (Boolean) -> Unit>()
    private val keyState = HashMap<String, Boolean>()
    // grafit-cameras (0.1.2, #45): Standbild je Kamera, alle 10 s neu, solange die Karte zu sehen ist (vor init: rebuild nutzt sie)
    private val camPics = LinkedHashMap<String, ImageView>()
    private val camSrc = HashMap<String, String>()
    private var camN = 0L
    private val camTick = object : Runnable {
        override fun run() {
            val r = android.graphics.Rect()
            if (isShown && getGlobalVisibleRect(r) && p.act.hasWindowFocus()) { camN++; for ((id, iv) in camPics) camLoad(id, iv) }
            postDelayed(this, CAM_REFRESH_MS)
        }
    }

    // Schriftgröße nach Kartenbreite wie 84-layout.js SIZE (xs < 360 body 15, s < 600 16, m < 900 17, l < 1440 19, sonst 22);
    // die Stile unten sind für body 16 (s) angegeben und werden mit body/16 skaliert, die Uhr hat eigene Stufen.
    private var body = 16
    private var inCols = false
    private fun bodyFor(wDp: Int) = when { wDp < 360 -> 15; wDp < 600 -> 16; wDp < 900 -> 17; wDp < 1440 -> 19; else -> 22 }
    private fun clockSp() = when (body) { 15 -> 44f; 16 -> 56f; 17 -> 80f; 19 -> 112f; else -> 144f }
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

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        if (w > 0) {
            val b = bodyFor((w / resources.displayMetrics.density).toInt())
            if (b != body) { body = b; try { rebuild() } catch (e: Exception) { AppLog.add("Grafit size: $e") } }
        }
        super.onMeasure(ws, hs)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (clock != null) { removeCallbacks(tick); post(tick) }
        if (camPics.isNotEmpty()) { removeCallbacks(camTick); postDelayed(camTick, CAM_REFRESH_MS) } }
    override fun onDetachedFromWindow() { removeCallbacks(tick); removeCallbacks(camTick); super.onDetachedFromWindow() }

    /** Bild-URL wie camPic (73-cameras.js): src aus der Region (Token kommt mit jeder Live-Antwort der Integration neu), Breite in
     *  160er-Stufen, Zähler gegen den Cache. Kameras stehen nicht im Zustands-Abo der App, daher nicht aus p.state. */
    private fun camUrl(id: String, wPx: Int): String? {
        val pic = camSrc[id]?.substringBefore("&grafit_t=")?.substringBefore("?grafit_t=")?.takeIf { it.startsWith("/") && !it.startsWith("//") } ?: return null
        var base = pic.replace(Regex("([?&])width=\\d+&?"), "$1").trimEnd('&', '?')
        val extra = ArrayList<String>()
        if (wPx > 0 && base.startsWith("/api/camera_proxy/")) extra += "width=${minOf(1280, (wPx + 159) / 160 * 160)}"
        if (camN > 0) extra += "grafit_t=$camN"
        return if (extra.isEmpty()) base else base + (if ('?' in base) "&" else "?") + extra.joinToString("&")
    }

    private fun camLoad(id: String, iv: ImageView) {
        val w = iv.width.takeIf { it > 0 } ?: ctx.dpi(320)
        val url = camUrl(id, w)
        if (url == null) { iv.setImageDrawable(null); return }
        Images.load(url, iv, w, false) {}
    }

    /** section.cams: Überschrift, Gruppen je Raum (h3.cam-gh) oder eine Liste, Kacheln ab 240 dp (cameras.css). */
    private fun cams(n: GHtml.N): View {
        camPics.clear()
        val box = LinearLayout(ctx).apply { orientation = VERTICAL }
        n.find { it.has("cam-h") }?.let { box.addView(tv(Style(sp = 19f, weight = 650, color = pal.ink)).apply { text = it.txt().trim() }, lp(0)) }
        n.find { it.has("cam-e") }?.let { box.addView(tv(Style(color = pal.gr)).apply { text = it.txt().trim() }, lp(ctx.dpi(8))) }
        fun list(ul: GHtml.N): View {
            val g = GAutoFill(ctx, ctx.dpi(240), ctx.dpi(12))
            ul.all({ it.tag == "button" && it.has("cam") }).forEach { g.addView(camTile(it)) }
            return g
        }
        val groups = n.all({ it.has("cam-g") })
        if (groups.isEmpty()) n.find { it.has("cam-l") }?.let { box.addView(list(it), lp(ctx.dpi(8))) }
        else groups.forEachIndexed { i, g ->
            g.find { it.has("cam-gh") }?.let { box.addView(tv(Style(sp = 14.7f, weight = 600, color = pal.gr)).apply { text = it.txt().trim() }, lp(ctx.dpi(if (i == 0) 8 else 20))) }
            g.find { it.has("cam-l") }?.let { box.addView(list(it), lp(ctx.dpi(8))) }
        }
        if (camPics.isNotEmpty() && isAttachedToWindow) { removeCallbacks(camTick); postDelayed(camTick, CAM_REFRESH_MS) }
        return box
    }

    private fun camTile(b: GHtml.N): View {
        val id = b.a["data-p"] ?: ""
        val tile = LinearLayout(ctx).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply { setColor(pal.cap); cornerRadius = ctx.dpf(8f); setStroke(ctx.dpi(1), pal.line) }
            clipToOutline = true
            b.a["aria-label"]?.let { contentDescription = it }
            setOnClickListener { if (id.isNotEmpty()) CameraFull.show(p, id) }
        }
        b.find { it.has("cam-pic") }?.let { picN ->
            val pic = object : FrameLayout(ctx) {
                override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 9 / 16, MeasureSpec.EXACTLY)) }
            }.apply { setBackgroundColor(pal.lineS) }
            pic.addView(IconView(ctx, 28, false).apply { gravity = Gravity.CENTER; set("mdi:cctv", pal.tick, false) }, FrameLayout.LayoutParams(-1, -1))
            picN.find { it.tag == "img" }?.a?.get("src")?.let { src ->
                camSrc[id] = src.replace("&amp;", "&")
                val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                pic.addView(iv, FrameLayout.LayoutParams(-1, -1))
                camPics[id] = iv
                iv.post { camLoad(id, iv) }
            }
            tile.addView(pic, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        val cap = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(ctx.dpi(12), ctx.dpi(10), ctx.dpi(12), ctx.dpi(10)) }
        cap.addView(tv(Style(weight = 600, color = pal.ink, lines = 2)).apply { text = b.find { it.has("cam-n") }?.txt()?.trim() ?: "" }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        cap.addView(tv(Style(sp = 14.7f, color = pal.gr)).apply { text = b.find { it.has("cam-s") }?.txt()?.trim() ?: ""; maxLines = 1 }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = ctx.dpi(12) })
        if (tile.childCount > 0) tile.addView(View(ctx).apply { setBackgroundColor(pal.lineS) }, LayoutParams(LayoutParams.MATCH_PARENT, ctx.dpi(1)))
        tile.addView(cap, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return tile
    }

    fun bind(n: JSONObject) {
        hp = n
        try { update() } catch (e: Exception) { AppLog.add("Grafit live: $e"); try { rebuild() } catch (_: Exception) {} }
    }

    /** Live-Antwort: nur Regionen mit geändertem HTML neu bauen; Reihenfolge, Schriftstufe oder Schale anders → alles. */
    private fun update() {
        val regs = hp.optJSONObject("regions") ?: return rebuild()
        val order = regionOrder().filter { regs.optString(it).trim().isNotEmpty() }
        if (hp.optString("shell") != drawnShell || body != drawnBody || order != drawn.keys.toList() || armed != null) return rebuild()
        for (r in order) {
            val html = regs.optString(r).trim()
            val (old, view) = drawn[r] ?: return rebuild()
            if (old == html) continue
            val idx = indexOfChild(view)
            if (idx < 0) return rebuild()
            if (clockRegion == r) clock = null
            val box = region(r, html)
            if (box.childCount == 0) return rebuild()
            val lp = view.layoutParams
            removeViewAt(idx)
            addView(box, idx, lp)
            drawn[r] = html to box
        }
        if (clock != null && isAttachedToWindow) { removeCallbacks(tick); post(tick) }
    }

    private fun region(r: String, html: String): LinearLayout {
        val root = GHtml.parse(html)
        val box = LinearLayout(ctx).apply { orientation = VERTICAL }
        val hadClock = clock
        if (r == "head" && root.find { it.has("rm-title") } != null) head(root, box) else render(root, box, Style(color = pal.ink))
        if (clock != null && clock !== hadClock) clockRegion = r
        return box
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
        clockRegion = null
        drawn.clear()
        keyOn.clear()
        drawnShell = hp.optString("shell")
        drawnBody = body
        val regs = hp.optJSONObject("regions") ?: return
        var first = true
        for (r in regionOrder()) {
            val html = regs.optString(r).trim()
            if (html.isEmpty()) continue
            val box = region(r, html)
            if (box.childCount == 0) { drawnShell = "\u0000"; continue }   // leere Region: nächste Live-Antwort baut alles neu
            addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { if (!first) topMargin = ctx.dpi(if (type == "grafit-card") 16 else 8) })
            drawn[r] = html to box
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
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, s.sp * body / 16f)
        setTextColor(if (s.color == 0) pal.ink else s.color)
        // Grafit setzt 600/650 als Fett; Roboto hat dazwischen keinen Schnitt (650 fiel auf Normal zurück)
        typeface = Theme.typeface(if (s.weight >= 600) 700 else s.weight)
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
                sb.setSpan(TypefaceSpanCompat(Theme.typeface(ks.weight)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
            n.tag == "main" && n.has("mu") -> parent.addView(media(n), lp(top))
            n.has("cams") -> parent.addView(cams(n), lp(top))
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
                val c = tv(Style(sp = clockSp() * 16f / body, weight = 290, color = pal.ink))
                c.letterSpacing = -0.035f
                clock = c
                c.text = n.txt().trim()
                parent.addView(c, lp(top))
            }
            n.has("date") -> parent.addView(row(n, s, endCap = true), lp(ctx.dpi(10)))
            n.has("wx") -> parent.addView(row(n, s, endCap = false), lp(ctx.dpi(14)))
            n.has("attn") -> parent.addView(attn(n), lp(top))
            n.has("gi") -> parent.addView(glanceRow(n, s), lp(0))
            n.tag == "ul" && n.has("gr") && type == "grafit-glance" -> parent.addView(glanceList(n, s), lp(top))
            n.has("gcols") && type == "grafit-glance" -> {
                // glance.css .gcols: ab 600 dp Blöcke nebeneinander (Quellen | Verbraucher), jede Liste einspaltig
                val g = GCols(ctx)
                inCols = true
                try {
                    for (k in n.kids) {
                        if (k.tag == "#t") continue
                        val box = LinearLayout(ctx).apply { orientation = VERTICAL }
                        render(GHtml.N("#root", emptyMap()).also { it.kids += k }, box, s)
                        if (box.childCount > 0) g.addView(box)
                    }
                } finally { inCols = false }
                parent.addView(g, lp(top))
            }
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
        // Grafit 0.1.2 (#5): Name und Messwert führen in den Raum (Link zur Raumansicht bzw. Blatt), Pfeil hinter dem Namen
        val open = n.find { it.has("rm-open") }
        val name = (title?.txt()?.trim() ?: "") + if (open != null) " ›" else ""
        row.addView(tv(Style(sp = 19f, weight = 650, color = pal.ink)).apply { text = name }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (open != null) row.setOnClickListener { action(open.a["data-a"], open.a["data-p"]) }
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

    /** Liste einer Glance (ul.gr): ab 600 dp Kartenbreite Spalten wie glance.css (je min. 260, Tage 120), sonst eine Spalte mit Haarlinien. */
    private fun glanceList(n: GHtml.N, s: Style): View {
        val body = hp.optJSONObject("regions")?.optString("body") ?: ""
        val lights = body.contains("g-lights")
        val now = body.contains("g-now")
        val days = n.has("gdays")
        val g = GList(ctx, pal.lineS, when {
            days -> GList.Mode.DAYS
            inCols || (n.has("gshort") && !lights) -> GList.Mode.SINGLE
            now -> GList.Mode.NOW
            else -> GList.Mode.GRID
        }, lines = !(lights || (now && !n.has("gshort"))))
        for (li in n.kids) {
            if (li.tag != "li") continue
            val box = LinearLayout(ctx).apply { orientation = VERTICAL; if (!li.has("gmore")) setPadding(0, ctx.dpi(4), 0, ctx.dpi(4)) }
            box.tag = if (li.has("gmore")) "gmore" else null
            val gi = li.find { it.has("gi") }
            if (gi != null && !gi.has("gm")) box.addView(glanceRow(gi, s, tight = lights, center = days), lp(0)) else render(li, box, s)
            if (box.childCount > 0) g.addView(box)
        }
        return g
    }

    /** Glance-Zeile: Name links, Wert rechts (g-now: untereinander; tight = Licht breit: Wert direkt hinter dem Namen; center = Tage). */
    private fun glanceRow(n: GHtml.N, s: Style, tight: Boolean = false, center: Boolean = false): View {
        if (center) {
            val col = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; minimumHeight = ctx.dpi(48); setPadding(0, ctx.dpi(10), 0, ctx.dpi(10)) }
            n.find { it.has("gn") }?.let { col.addView(tv(Style(sp = 16f, weight = 600, color = pal.ink, gravity = Gravity.CENTER)).apply { text = it.txt().trim() }) }
            n.find { it.has("gv") }?.let { v ->
                val parts = v.kids.filter { it.has("gdc") || it.has("gdt") }
                if (parts.isEmpty()) col.addView(tv(Style(sp = 14.7f, color = pal.gr, gravity = Gravity.CENTER)).apply { text = v.txt().trim() }, lp(ctx.dpi(2)))
                else parts.forEach { p -> col.addView(tv(Style(sp = 14.7f, color = pal.gr, gravity = Gravity.CENTER)).apply { text = p.txt().trim() }, lp(ctx.dpi(2))) }
            }
            return col
        }
        val stacked = hp.optJSONObject("regions")?.optString("body")?.contains("g-now") == true
        val row = LinearLayout(ctx).apply { orientation = if (stacked) VERTICAL else HORIZONTAL; gravity = if (stacked) Gravity.START else Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48); setPadding(0, ctx.dpi(10), 0, ctx.dpi(10)) }
        val gn = n.find { it.has("gn") }
        val gv = n.find { it.has("gv") }
        val dot = n.find { it.has("gd") }
        val inGv = dot != null && gv?.find { it.has("gd") } != null
        fun dotView() = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dot!!.has("gd-alarm")) pal.alarm else if (dot.has("gd-warn")) pal.warn else pal.signal) } }
        if (dot != null && !stacked && !inGv) row.addView(dotView(), LayoutParams(ctx.dpi(8), ctx.dpi(8)).apply { rightMargin = ctx.dpi(8) })
        row.addView(tv(Style(sp = 16f, weight = 600, color = pal.ink)).apply { text = gn?.txt()?.trim() ?: n.txt().trim() }, if (stacked) lp() else if (tight) LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT) else LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        // glance.css .gd: der Punkt steht im Wert, 8 px vor dessen Text
        if (inGv && !stacked) row.addView(dotView(), LayoutParams(ctx.dpi(8), ctx.dpi(8)).apply { leftMargin = ctx.dpi(16); rightMargin = ctx.dpi(8) })
        if (gv != null) row.addView(tv(Style(sp = 14.7f, color = if (gv.has("gv-alarm")) pal.alarm else pal.gr, weight = if (gv.has("gv-alarm")) 650 else 400)).apply {
            text = gv.txt().trim(); gravity = if (stacked) Gravity.START else Gravity.END
        }, if (stacked) lp(ctx.dpi(2)) else LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = if (inGv) 0 else ctx.dpi(16) })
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
        val real = n.has("on")
        val now = android.os.SystemClock.uptimeMillis()
        pending[id]?.let { (want, at) -> if (want == real || now - at > PENDING_MS) pending.remove(id) }
        var on = pending[id]?.first ?: real
        if (id.isNotEmpty()) keyState[id] = real
        val offline = n.has("off-line")
        var led: Led? = null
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
        if (n.find { it.has("led") } != null) v.addView(Led(ctx, pal, on).also { led = it }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)))
        if (id.isNotEmpty()) {
            keyOn[id] = { b -> on = b; led?.let { it.on = b; it.invalidate() }; v.invalidate() }
            v.setOnClickListener { tap(id) }
            n.a["data-hold"]?.let { h -> v.setOnLongClickListener { MoreInfo.show(p, h); true } }
        }
        return v
    }

    /** LED: Taste (keys.css: Ring mit Punkt / grauer Punkt) oder Liste (base.css .led: 12 px Ring, an = Signalfarbe mit Hof). */
    private class Led(ctx: Context, val pal: Grafit.Pal, var on: Boolean, val plain: Boolean = false) : View(ctx) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val d = context.resources.displayMetrics.density
            if (plain) {
                if (on) {
                    paint.style = Paint.Style.FILL
                    paint.color = (pal.signal and 0x00FFFFFF) or (0x29 shl 24); c.drawCircle(cx, cy, 10 * d, paint)
                    paint.color = pal.signal; c.drawCircle(cx, cy, 6 * d, paint)
                } else {
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * d; paint.color = pal.tick
                    c.drawCircle(cx, cy, 6 * d - 0.75f * d, paint)
                }
                return
            }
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

    // ---------- grafit-media (musik.css .v-media) ----------

    private fun player(): String? = mediaSel
    private fun mState(id: String?) = id?.let { p.state(it) }
    private fun pname(id: String) = p.state(id)?.let { Ha.friendly(it, id) } ?: Registry.registryName(id) ?: id

    /** Musikkarte: Gerade (Titel, Transport, Modi), Musik-Player (Liste), Lautstärke (Zahl, Regler, Stufen, Aus). Breit ab 600 dp: zwei Spalten. */
    private fun media(n: GHtml.N): View {
        val np = n.find { it.has("np") }
        val pcol = n.find { it.has("pcol") }
        val vcol = n.find { it.has("vcol") }
        val htmlSel = pcol?.find { it.has("it") && it.has("on") }?.a?.get("data-p") ?: vcol?.find { it.has("slider") }?.a?.get("data-slider")
        if (mediaSel == null) mediaSel = htmlSel
        val left = LinearLayout(ctx).apply { orientation = VERTICAL }
        val right = LinearLayout(ctx).apply { orientation = VERTICAL }
        if (np != null) left.addView(mNow(np, htmlSel), lp(0))
        val vBox = vcol?.let { mVol(it) }
        val pBox = pcol?.let { mPlayers(it) }
        return object : ViewGroup(ctx) {
            val gap = ctx.dpi(32)
            var wide = false
            init { addView(left); addView(right) }
            fun place(w: Boolean) {
                if (w == wide && (left.childCount + right.childCount) > 1) return
                wide = w
                listOfNotNull(vBox, pBox).forEach { (it.parent as? ViewGroup)?.removeView(it) }
                if (wide) { vBox?.let { left.addView(it, lp(ctx.dpi(12))) }; pBox?.let { right.addView(it, lp(0)) } }
                else { pBox?.let { left.addView(it, lp(ctx.dpi(12))) }; vBox?.let { left.addView(it, lp(ctx.dpi(12))) } }
                (pBox?.getChildAt(0) as? View)?.visibility = View.VISIBLE
            }
            init { place(false); wide = false; place(false) }
            override fun onMeasure(ws: Int, hs: Int) {
                val w = MeasureSpec.getSize(ws)
                place(w >= ctx.dpi(600))
                val cw = if (wide) (w - gap) / 2 else w
                val un = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                left.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), un)
                right.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), un)
                val h = if (wide) maxOf(left.measuredHeight, right.measuredHeight) else left.measuredHeight
                if (!wide) right.visibility = View.GONE else right.visibility = View.VISIBLE
                setMeasuredDimension(w, h)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                left.layout(0, 0, left.measuredWidth, left.measuredHeight)
                if (wide) { val x = left.measuredWidth + gap; right.layout(x, 0, x + right.measuredWidth, right.measuredHeight) }
            }
        }
    }

    private fun mHead(n: GHtml.N?): View? {
        val caps = n?.all({ it.has("cap") })?.map { it.txt().trim() }?.filter { it.isNotEmpty() } ?: return null
        if (caps.isEmpty()) return null
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        caps.forEachIndexed { i, c ->
            val t = if (i == 0) tv(Style(sp = 12f, weight = 560, caps = true, color = pal.gr)) else tv(Style(sp = 14f, weight = 500, color = pal.ink, lines = 1))
            t.text = c
            row.addView(t, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { if (i > 0) leftMargin = ctx.dpi(8) })
        }
        return row
    }

    private fun mNow(np: GHtml.N, htmlSel: String?): View {
        val box = LinearLayout(ctx).apply { orientation = VERTICAL }
        val sel = player()
        val st = if (sel != null && sel != htmlSel) mState(sel) else null
        mHead(np.find { it.has("hd") })?.let { box.addView(it, lp(0)) }
        // Cover (musik.css .stage .art: quadratisch, höchstens 290 dp, mittig); bei anderem gewähltem Player dessen Bild
        val art = if (st != null) st.attrs.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" }
                  else np.find { it.has("art") }?.find { it.tag == "img" }?.a?.get("src")
        if (art != null) {
            val iv = object : ImageView(ctx) {
                override fun onMeasure(ws: Int, hs: Int) {
                    val side = minOf(MeasureSpec.getSize(ws), ctx.dpi(290))
                    setMeasuredDimension(side, side)
                }
            }.apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            Images.load(art, iv, ctx.dpi(290))
            box.addView(iv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpi(12); gravity = Gravity.CENTER_HORIZONTAL })
        }
        val title: String
        val by: String
        if (st != null) {
            val playing = st.state == "playing" || st.state == "paused"
            title = if (playing) st.attrs.optString("media_title").ifEmpty { pname(sel!!) } else pname(sel!!)
            by = if (playing) st.attrs.optString("media_artist") else ""
        } else {
            title = np.find { it.tag == "h2" }?.txt()?.trim() ?: ""
            by = np.find { it.has("by") || it.has("calm") }?.txt()?.trim() ?: ""
        }
        if (title.isNotEmpty()) box.addView(tv(Style(sp = 24f, weight = 650, color = pal.ink)).apply { text = title }, lp(ctx.dpi(12)))
        if (by.isNotEmpty()) box.addView(tv(Style(sp = 15.5f, color = pal.gr)).apply { text = by }, lp(ctx.dpi(4)))
        val keys = np.all({ it.tag == "button" && it.has("key") })
        if (keys.isNotEmpty()) {
            val g = GEqualRow(ctx, if (keys.size >= 4) 4 else keys.size)
            keys.forEach { k -> g.addView(mKey(k, st)) }
            box.addView(g, lp(ctx.dpi(16)))
        }
        return box
    }

    private fun mPlayers(pc: GHtml.N): LinearLayout {
        val box = LinearLayout(ctx).apply { orientation = VERTICAL }
        mHead(pc.find { it.has("hd") })?.let { box.addView(it, lp(0)) }
        val sel = player()
        pc.all({ it.has("it") }).forEach { it ->
            val id = it.a["data-p"] ?: return@forEach
            val on = id == sel
            val row = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48)
                setPadding(0, ctx.dpi(6), 0, ctx.dpi(6))
                setOnClickListener { mediaSel = id; rebuild() }
                setOnLongClickListener { MoreInfo.show(p, id); true }
            }
            row.addView(Led(ctx, pal, on, plain = true), LayoutParams(ctx.dpi(20), ctx.dpi(20)))
            row.addView(tv(Style(sp = 16f, weight = if (on) 680 else 520, color = pal.ink)).apply { text = it.find { c -> c.tag == "b" }?.txt()?.trim() ?: "" },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = ctx.dpi(8); rightMargin = ctx.dpi(12) })
            row.addView(tv(Style(sp = 14.7f, color = if (on) pal.ink else pal.gr)).apply { text = it.byClass("lv")?.txt()?.trim() ?: "" })
            box.addView(row, lp(if (box.childCount > 1) ctx.dpi(8) else ctx.dpi(4)))
            box.addView(View(ctx).apply { setBackgroundColor(pal.lineS) }, LayoutParams(LayoutParams.MATCH_PARENT, ctx.dpi(1)).apply { topMargin = ctx.dpi(4) })
        }
        pc.find { it.has("pmore") }?.let { m -> box.addView(tv(Style(sp = 16f, weight = 600, color = pal.gr)).apply { text = m.txt().trim(); minHeight = ctx.dpi(48); gravity = Gravity.CENTER_VERTICAL }, lp(ctx.dpi(4))) }
        return box
    }

    private fun mVol(vc: GHtml.N): LinearLayout {
        val box = LinearLayout(ctx).apply { orientation = VERTICAL }
        val sel = player()
        val st = mState(sel)
        val head = vc.find { it.has("hd") }
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(tv(Style(sp = 12f, weight = 560, caps = true, color = pal.gr)).apply { text = head?.all({ it.has("cap") })?.firstOrNull()?.txt()?.trim() ?: "" })
        row.addView(tv(Style(sp = 14f, weight = 500, color = pal.ink, lines = 1)).apply { text = sel?.let { pname(it) } ?: "" }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = ctx.dpi(8) })
        box.addView(row, lp(0))
        val vol0 = st?.attrs?.optDouble("volume_level", Double.NaN)?.takeIf { !it.isNaN() }
            ?: vc.find { it.has("slider") }?.a?.get("aria-valuenow")?.toDoubleOrNull()?.div(100) ?: 0.0
        val vrow = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48) }
        val num = tv(Style(sp = 16f, weight = 600, color = pal.ink)).apply { text = "${Math.round(vol0 * 100)} %" }
        vrow.addView(num, LayoutParams(ctx.dpi(52), LayoutParams.WRAP_CONTENT))
        vrow.addView(GSlider(ctx, pal, vol0.toFloat(), { v -> num.text = "${Math.round(v * 100)} %" }) { v ->
            sel?.let { p.call("media_player.volume_set", JSONObject().put("entity_id", it), JSONObject().put("volume_level", Math.round(v * 100) / 100.0)) }
        }, LayoutParams(0, ctx.dpi(48), 1f).apply { leftMargin = ctx.dpi(12) })
        box.addView(vrow, lp(ctx.dpi(12)))
        box.addView(View(ctx).apply { setBackgroundColor(pal.lineS) }, LayoutParams(LayoutParams.MATCH_PARENT, ctx.dpi(1)).apply { topMargin = ctx.dpi(12) })
        val both = vc.find { it.has("both") }
        if (both != null) {
            both.find { it.has("stp") }?.find { it.has("cap") }?.let { box.addView(tv(Style(sp = 12f, weight = 560, caps = true, color = pal.gr)).apply { text = it.txt().trim() }, lp(ctx.dpi(12))) }
            val g = GEqualRow(ctx, 3)
            both.all({ it.tag == "button" && it.has("key") }).forEach { k -> g.addView(mKey(k, st)) }
            box.addView(g, lp(ctx.dpi(12)))
        }
        return box
    }

    /** Taste der Musikkarte: Glyphe über Beschriftung, 1-dp-Rand; pri = Tintenfläche, busy = grau, Modus an = Signalrand. */
    private fun mKey(k: GHtml.N, stOverride: EntityState?): View {
        val sel = player()
        val st = stOverride ?: mState(sel)
        val a = k.a["data-a"] ?: k.a["data-k"]?.removePrefix("tr-") ?: ""
        val pri = k.has("pri")
        var busy = k.has("busy")
        var label = k.find { it.tag == "span" }?.txt()?.trim() ?: k.a["aria-label"] ?: ""
        var svgSrc = k.find { it.tag == "svg" }?.text
        var modeOn = k.a["aria-pressed"] == "true"
        if (stOverride != null) {
            // another player than the card's: state from the display's own copy
            busy = st == null || st.state in setOf("off", "unavailable", "unknown")
            if (a == "play") {
                val playing = st?.state == "playing"
                label = if (playing) I18n.s(R.string.mi_vac_pause) else label
                if (playing) svgSrc = "<svg viewBox=\"0 0 24 24\"><path d=\"M14,19H18V5H14M6,19H10V5H6V19Z\"/></svg>"
            }
            if (a == "shuffle") modeOn = st?.attrs?.optBoolean("shuffle") == true
            if (a == "repeat") modeOn = (st?.attrs?.optString("repeat") ?: "off") != "off"
        }
        val fg = when { pri && !busy -> pal.cap; busy -> pal.gr; else -> pal.ink }
        val v = LinearLayout(ctx).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER
            minimumHeight = ctx.dpi(56)
            setPadding(ctx.dpi(4), ctx.dpi(6), ctx.dpi(4), ctx.dpi(6))
            background = GradientDrawable().apply {
                cornerRadius = ctx.dpf(8f)
                setColor(if (pri && !busy) pal.ink else pal.cap)
                setStroke(ctx.dpi(if (modeOn) 2 else 1), if (modeOn) pal.signal else pal.line)
            }
        }
        val src = svgSrc?.let {
            when {
                Regex("^<svg[^>]*\\sfill=").containsMatchIn(it) -> it
                it.contains("class=\"pw\"") -> it.replaceFirst("<svg ", "<svg fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" ")   // musik.css .pw: a stroked power glyph
                else -> it.replaceFirst("<svg ", "<svg fill=\"currentColor\" ")
            }
        }
        val iv = ImageView(ctx)
        src?.let { SvgLite.bitmapSrc(it, ctx.dpi(24), fg)?.let { b -> iv.setImageBitmap(b) } }
        v.addView(iv, LayoutParams(ctx.dpi(24), ctx.dpi(24)))
        if (label.isNotEmpty()) v.addView(tv(Style(sp = 13.5f, weight = 600, color = fg, lines = 1, gravity = Gravity.CENTER)).apply { text = label; tag = "lb" },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpi(2) })
        v.setOnClickListener {
            val id = sel ?: return@setOnClickListener
            val t = JSONObject().put("entity_id", id)
            when (a) {
                "play" -> p.call("media_player.media_play_pause", t)
                "next" -> p.call("media_player.media_next_track", t)
                "prev" -> p.call("media_player.media_previous_track", t)
                "shuffle" -> p.call("media_player.shuffle_set", t, JSONObject().put("shuffle", !modeOn))
                "repeat" -> {
                    val cur = st?.attrs?.optString("repeat") ?: "off"
                    p.call("media_player.repeat_set", t, JSONObject().put("repeat", when (cur) { "off" -> "all"; "all" -> "one"; else -> "off" }))
                }
                "vol" -> {
                    val step = (k.a["data-p"]?.toIntOrNull() ?: 1) * 0.03
                    val cur = st?.attrs?.optDouble("volume_level", 0.0) ?: 0.0
                    p.call("media_player.volume_set", t, JSONObject().put("volume_level", Math.round((cur + step).coerceIn(0.0, 1.0) * 100) / 100.0))
                }
                "music-off" -> p.call("media_player.turn_off", t)
                else -> MoreInfo.show(p, id)
            }
        }
        return v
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
            Grafit.lastTap = android.os.SystemClock.uptimeMillis()
            // sofort umschalten wie eine HA-Kachel; die Live-Antwort bestätigt oder korrigiert (spätestens nach PENDING_MS)
            val cur = pending[id]?.first ?: keyState[id]
            val want = when (c.optString("service")) { "toggle" -> cur?.not(); "turn_on" -> true; "turn_off" -> false; else -> null }
            if (want != null && confirm == null) {
                pending[id] = want to Grafit.lastTap
                keyOn[id]?.invoke(want)
                postDelayed({ pending[id]?.let { (_, at) -> if (android.os.SystemClock.uptimeMillis() - at >= PENDING_MS) { pending.remove(id); keyState[id]?.let { r -> keyOn[id]?.invoke(r) } } } }, PENDING_MS + 50)
            }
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
            "batteries" -> batteries()
            "cam-open" -> param?.let { CameraFull.show(p, it) }
        }
    }

    /** Grafit 0.1.2: „N Batterien schwach“ öffnet die Liste je Gerät (batterySheet, von der Integration als hp.batteries mitgerechnet). */
    private fun batteries() {
        val b = hp.optJSONObject("batteries") ?: return
        val dlg = M3SheetDialog(p, card, b.optString("title"), "mdi:battery-alert-variant-outline", pal.warn)
        val cap = b.optString("cap")
        if (cap.isNotEmpty()) dlg.content.addView(dlg.text(cap))
        val root = GHtml.parse(b.optString("html"))
        root.find { it.has("bt-empty") }?.let { dlg.content.addView(dlg.text(it.txt().trim())) }
        for (r in root.all({ it.has("bt-row") })) {
            val id = r.a["data-p"] ?: continue
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(56)
                setPadding(0, ctx.dpi(6), 0, ctx.dpi(6)); r.a["aria-label"]?.let { contentDescription = it }
                setOnClickListener { dlg.dismiss(); MoreInfo.show(p, id) } }
            val tx = LinearLayout(ctx).apply { orientation = VERTICAL }
            tx.addView(M3.text(ctx, 15f, 600, C.TEXT).apply { text = r.find { it.has("bt-n") }?.txt()?.trim() ?: id })
            val sub = listOfNotNull(r.find { it.has("bt-a") }?.txt()?.trim(), r.find { it.has("bt-ty") }?.txt()?.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
            if (sub.isNotEmpty()) tx.addView(M3.text(ctx, 13f, 400, C.TEXT).apply { text = sub; alpha = 0.65f })
            row.addView(tx, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(M3.text(ctx, 15f, 600, pal.warn).apply { text = r.find { it.has("bt-v") }?.txt()?.trim() ?: "" }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = ctx.dpi(12) })
            if (dlg.content.childCount > 0) dlg.content.addView(View(ctx).apply { setBackgroundColor(M3.tint(C.TEXT, 10f)) }, LayoutParams(LayoutParams.MATCH_PARENT, ctx.dpi(1)))
            dlg.content.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        dlg.show()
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

/** Gleich breite Spalten (Musikkarte: Transport/Modi, Stufen + Aus); Beschriftungen alle oder keine (Grafit: 6em je Taste). */
/** Raster einer Glance-Liste (glance.css @container ≥ 600): Spaltenzahl aus der Breite, Haarlinie oben an jeder Zelle außer der ersten Reihe. */
class GList(ctx: Context, lineColor: Int, private val mode: Mode, private val lines: Boolean) : ViewGroup(ctx) {
    enum class Mode { GRID, NOW, SINGLE, DAYS }
    private val line = Paint().apply { color = lineColor }
    private var cols = 1
    private val rowsTop = ArrayList<Int>()
    init { setWillNotDraw(false) }

    private fun gap() = context.dpi(if (mode == Mode.DAYS) 8 else 24)

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val wide = w + context.dpi(32) >= context.dpi(600)
        val gap = gap()
        val cells = (0 until childCount).count { getChildAt(it).tag != "gmore" }
        cols = if (!wide) 1 else when (mode) {
            Mode.SINGLE -> 1
            Mode.GRID -> maxOf(1, (w + gap) / (context.dpi(260) + gap))
            Mode.NOW -> maxOf(1, (w + gap) / (maxOf(context.dpi(260), (w - context.dpi(48)) / 3) + gap))
            Mode.DAYS -> maxOf(1, minOf(cells, (w + gap) / (context.dpi(120) + gap)))
        }
        val cw = (w - gap * (cols - 1)) / cols
        var h = 0; var c = 0; var rh = 0
        rowsTop.clear()
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.tag == "gmore") {
                if (c > 0) { h += rh; c = 0; rh = 0 }
                v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                rowsTop.add(h); h += v.measuredHeight
                continue
            }
            v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (c == 0) rowsTop.add(h)
            rh = maxOf(rh, v.measuredHeight)
            if (++c == cols) { h += rh; c = 0; rh = 0 }
        }
        if (c > 0) h += rh
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val gap = gap()
        val cw = (r - l - gap * (cols - 1)) / cols
        var row = -1; var c = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.tag == "gmore") { row++; c = 0; v.layout(0, rowsTop[row], v.measuredWidth, rowsTop[row] + v.measuredHeight); continue }
            if (c == 0) row++
            val x = c * (cw + gap); val y = rowsTop[row]
            v.layout(x, y, x + cw, y + v.measuredHeight)
            if (++c == cols) c = 0
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!lines) return
        val px = maxOf(1, context.dpi(1)).toFloat()
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.top <= 0 || v.tag == "gmore") continue
            canvas.drawRect(v.left.toFloat(), v.top.toFloat(), v.right.toFloat(), v.top + px, line)
        }
    }
}

/** glance.css .gcols: ab 600 dp Kartenbreite Blöcke nebeneinander (gleich breit, Abstand 24), sonst untereinander (Abstand 16). */
class GCols(ctx: Context) : ViewGroup(ctx) {
    private var side = false
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        side = childCount > 1 && w + context.dpi(32) >= context.dpi(600)
        val gap = context.dpi(24)
        val cw = if (side) (w - gap * (childCount - 1)) / childCount else w
        var h = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            h = if (side) maxOf(h, v.measuredHeight) else h + (if (i > 0) context.dpi(16) else 0) + v.measuredHeight
        }
        setMeasuredDimension(w, h)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val gap = context.dpi(24)
        var x = 0; var y = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            if (side) x += v.measuredWidth + gap else y += v.measuredHeight + context.dpi(16)
        }
    }
}

class GEqualRow(ctx: Context, private val cols: Int) : ViewGroup(ctx) {
    private val gap = ctx.dpi(8)
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val n = childCount
        val c = if (cols >= 4 && w < ctx().dpi(250)) 2 else cols
        val cw = (w - gap * (c - 1)) / c
        val labels = cw >= ctx().dpi(84)
        for (i in 0 until n) (getChildAt(i) as? ViewGroup)?.findViewWithTag<View>("lb")?.visibility = if (labels) View.VISIBLE else View.GONE
        var h = 0; var rh = 0
        for (i in 0 until n) {
            val v = getChildAt(i)
            v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            rh = maxOf(rh, v.measuredHeight)
        }
        for (i in 0 until n) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rh, MeasureSpec.EXACTLY))
        val rows = (n + c - 1) / c
        h = rows * rh + (rows - 1).coerceAtLeast(0) * gap
        tagCols = c
        setMeasuredDimension(w, h)
    }
    private var tagCols = cols
    private fun ctx() = context
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val c = tagCols
        val cw = (r - l - gap * (c - 1)) / c
        // a lone Aus in the step row: the steps fill the first tracks, Aus the last
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val col = i % c; val row = i / c
            val x = col * (cw + gap); val y = row * (v.measuredHeight + gap)
            v.layout(x, y, x + cw, y + v.measuredHeight)
        }
    }
}

/** Lautstärkeregler (musik.css .slider): 6-dp-Spur, Tintenfüllung, 20-dp-Knopf; ziehen zeigt, loslassen setzt. */
class GSlider(ctx: Context, private val pal: Grafit.Pal, private var value: Float, private val onMove: (Float) -> Unit, private val onSet: (Float) -> Unit) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density
    override fun onDraw(c: Canvas) {
        val r = 10 * d; val cy = height / 2f
        val x0 = r; val x1 = width - r
        val x = x0 + (x1 - x0) * value.coerceIn(0f, 1f)
        paint.color = pal.gr; paint.alpha = 153
        c.drawRoundRect(x0, cy - 3 * d, x1, cy + 3 * d, 3 * d, 3 * d, paint)
        paint.color = pal.ink; paint.alpha = 255
        c.drawRoundRect(x0, cy - 3 * d, x, cy + 3 * d, 3 * d, 3 * d, paint)
        c.drawCircle(x, cy, r, paint)
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val r = 10 * d
        value = ((e.x - r) / (width - 2 * r)).coerceIn(0f, 1f)
        parent?.requestDisallowInterceptTouchEvent(true)
        onMove(value); invalidate()
        if (e.actionMasked == android.view.MotionEvent.ACTION_UP) onSet(value)
        return true
    }
}

/** CSS grid repeat(auto-fill, minmax(min(100%, min), 1fr)) mit gap (cameras.css): Spalten aus der Breite, auch bei wenigen Kacheln. */
class GAutoFill(ctx: Context, private val min: Int, private val gap: Int) : ViewGroup(ctx) {
    private var cols = 1
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        cols = maxOf(1, (w + gap) / (min + gap))
        val cw = (w - (cols - 1) * gap) / cols
        var h = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            rowH = maxOf(rowH, c.measuredHeight)
            if (i % cols == cols - 1 || i == childCount - 1) { h += rowH + if (h > 0 || i >= cols) 0 else 0; if (i != childCount - 1) h += gap; rowH = 0 }
        }
        setMeasuredDimension(w, h)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = (width - (cols - 1) * gap) / cols
        var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); val col = i % cols
            if (col == 0 && i > 0) { y += rowH + gap; rowH = 0 }
            val x = col * (cw + gap)
            c.layout(x, y, x + cw, y + c.measuredHeight)
            rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}
