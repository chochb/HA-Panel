package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * M3 Cards (j0sp0r/m3-cards v2.15.0, MIT) nativ, ab 2.41: gemeinsame Bausteine.
 * Nach src/shared (glass-card.ts, card-header.ts, list-row.ts, tokens.ts, color-config.ts) und const.ts.
 * Rahmen: Innenabstand 12, Abstand 12, Rand 1 px rgba(100,100,100,.25), Radius 28 (Karte), Fläche Glas
 * (Kartenfarbe 55 %, Unschärfe) oder fest. Kopf: Symbolfeld 44 (Radius 16, Symbol 22), Name 15/700, Unterzeile 12 (65 %).
 * Tönungen (tintOn): Farbe x % über der Kartenfläche; Schrift darauf mit Mindestkontrast 3 (foregroundOn).
 */
object M3 {
    /** >0 während m3-group-card ihre Kinder baut: M3-Rahmen der Kinder ohne Fläche/Rand/Innenabstand. */
    var groupDepth = 0
    /** 12-hour display like HA (uses12Hour): card time_format, else profile time_format, else locale pattern. */
    fun use12h(card: JSONObject, ctx: Context): Boolean = when (card.optString("time_format").takeIf { it.isNotEmpty() && it != "auto" } ?: I18n.timeFormat) {
        "12" -> true
        "24" -> false
        "system" -> !I18n.is24(ctx)
        else -> ((android.icu.text.DateFormat.getTimeInstance(android.icu.text.DateFormat.SHORT, I18n.locale) as? java.text.SimpleDateFormat)?.toPattern().orEmpty()).let { it.contains('h') || it.contains('K') }
    }
    /** Intl.DateTimeFormat(language, options) like upstream: device zone (browser-local), "j" = hour in the card/profile cycle. */
    fun fmt(ms: Long, skeleton: String, card: JSONObject, ctx: Context): String =
        HaTime.format(ms, skeleton, java.time.ZoneId.systemDefault(), amPm = use12h(card, ctx))
    /** { hour: "2-digit", minute: "2-digit", hour12 } */
    fun hm(ms: Long, card: JSONObject, ctx: Context) = fmt(ms, "jjmm", card, ctx)
    /** shared/formatting.ts formatClock: today only the time, otherwise "{ day, month: short }, time". */
    fun clock(ms: Long, card: JSONObject, ctx: Context, now: Long = System.currentTimeMillis()): String {
        val z = java.time.ZoneId.systemDefault(); val time = hm(ms, card, ctx)
        if (java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalDate() == java.time.Instant.ofEpochMilli(now).atZone(z).toLocalDate()) return time
        return fmt(ms, "MMMd", card, ctx) + ", " + time
    }
    /** Reusable Intl formatter ([fmt]) with a SimpleDateFormat-like format(Date). */
    class F(private val skeleton: String, private val card: JSONObject, private val ctx: Context) {
        fun format(d: java.util.Date): String = fmt(d.time, skeleton, card, ctx)
        fun format(ms: Long): String = fmt(ms, skeleton, card, ctx)
    }
    /** Date-only Intl formatter in the device zone (hours follow the profile cycle). */
    class D(private val skeleton: String) {
        fun format(d: java.util.Date): String = HaTime.format(d.time, skeleton, java.time.ZoneId.systemDefault())
        fun format(ms: Long): String = HaTime.format(ms, skeleton, java.time.ZoneId.systemDefault())
    }
    /** Intl.RelativeTimeFormat(numeric: "auto") with the upstream thresholds: minutes < 60, hours < 24, else days. */
    fun rel(ms: Long, now: Long = System.currentTimeMillis(), maxUnit: HaTime.Unit = HaTime.Unit.DAY): String {
        val diff = ms - now; val min = Math.round(diff / 60000.0)
        val d = when {
            Math.abs(min) < 60 -> HaTime.Diff(min, HaTime.Unit.MINUTE)
            maxUnit == HaTime.Unit.HOUR || Math.abs(Math.round(diff / 3600000.0)) < 24 -> HaTime.Diff(Math.round(diff / 3600000.0), HaTime.Unit.HOUR)
            else -> HaTime.Diff(Math.round(diff / 86400000.0), HaTime.Unit.DAY) }
        return HaTime.formatRelative(d)
    }
    /** shared/formatting.ts formatDayMonth: { day, month: numeric }, order from the profile date format. */
    fun dayMonth(ms: Long): String {
        val z = java.time.ZoneId.systemDefault(); val df = HaTime.dateFormat
        val loc = if (df == "system") java.util.Locale.getDefault() else I18n.locale
        val parts = HaTime.formatParts(ms, "Md", z, loc)
        if (df != "DMY" && df != "MDY" && df != "YMD") return parts.joinToString("") { it.second }
        val day = parts.firstOrNull { it.first == "day" }?.second.orEmpty(); val month = parts.firstOrNull { it.first == "month" }?.second.orEmpty()
        val sep = parts.withIndex().firstOrNull { (i, p) -> p.first == "literal" && i > 0 && i < parts.size - 1 }?.value?.second ?: "/"
        val trailing = parts.lastOrNull()?.takeIf { it.first == "literal" }?.second.orEmpty()
        return if (df == "DMY") "$day$sep$month$trailing" else "$month$sep$day$trailing"
    }

    // tokens.ts PALETTE
    const val OFF = 0xFF888780.toInt()
    const val HEAT = 0xFFE57368.toInt()
    const val COOL = 0xFF6BA7DC.toInt()
    const val DRY_AUTO = 0xFF5DCAA5.toInt()
    const val FAN = 0xFFB8C4C9.toInt()
    const val SOLAR = 0xFFF0A24A.toInt()
    const val GRID = 0xFF8F79E0.toInt()
    const val HOME = 0xFF85B7EB.toInt()
    const val OK = 0xFF81C784.toInt()
    const val LIGHT = 0xFFF0C46E.toInt()
    const val MEDIA = 0xFFA58FE8.toInt()
    const val COVER = 0xFF9FD6BF.toInt()
    const val HEAT_COOL = 0xFFE5A768.toInt()
    const val WARN = 0xFFFFB74D.toInt()
    const val ALERT = 0xFFE57373.toInt()

    // tokens.ts RADIUS
    const val R_CARD = 28f
    const val R_HERO = 32f
    const val R_ROW = 18f
    const val R_ROW_ACTIVE = 11f
    const val R_CHIP = 15f

    val RADIUS_PRESETS = mapOf("eckig" to 8f, "leicht_rund" to 16f, "rund" to 28f)

    /** Kartenfläche deckend (Glas-Themes haben Alpha): Grundlage aller Tönungen. */
    val surface: Int get() = over(Color.BLACK, over(C.BG, C.TILE, 1f), 1f)

    /** resolveThemeColor: CSS-Farbe, var(--x), Name (red, amber …), "primary"; sonst null. */
    fun color(v: Any?): Int? {
        val s = (v as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        when (s) { "primary" -> return C.PRIMARY; "accent" -> return Theme.parse("var(--accent-color)") ?: C.PRIMARY
            "none", "disabled" -> return C.DISABLED }
        val css = if (s.startsWith("--")) "var($s)" else s
        return Theme.parse(css) ?: Templates.parseColor(s) ?: Theme.parse("var(--$s-color)") ?: EXTRA_NAMES[s]
    }

    /** HA-Farbnamen, die Templates.NAMED nicht kennt (ha-style.ts). */
    private val EXTRA_NAMES = mapOf("dark-grey" to 0xFF606060.toInt(), "light-grey" to 0xFFBDBDBD.toInt(), "deep-orange" to 0xFFFF6F22.toInt())

    val STATELESS = setOf("button", "script", "scene", "input_button")
    val ACTIVE_STATES = setOf("on", "open", "opening", "home", "playing", "true", "heat", "cool", "auto", "dry", "fan_only", "heat_cool",
        "unlocked", "active", "detected", "wet")

    fun domain(id: String?): String = id?.substringBefore('.') ?: ""

    fun isActive(id: String?, st: EntityState?): Boolean = domain(id) in STATELESS || (st?.state in ACTIVE_STATES)

    /** defaultEntityAction (entity-actions.ts). */
    fun defaultTap(id: String?): JSONObject = when (val d = domain(id)) {
        "automation" -> JSONObject().put("action", "perform-action").put("perform_action", "automation.trigger")
        "script" -> JSONObject().put("action", "perform-action").put("perform_action", "script.turn_on")
        "scene" -> JSONObject().put("action", "perform-action").put("perform_action", "scene.turn_on")
        "button", "input_button" -> JSONObject().put("action", "perform-action").put("perform_action", "$d.press")
        "light", "switch", "fan", "input_boolean", "lock", "cover", "siren" -> JSONObject().put("action", "toggle")
        else -> JSONObject().put("action", "more-info")
    }

    /** remainingMinutes (shared/appliance.ts): Zahl (min/s/h), Uhr "h:mm[:ss]" oder Fertig-Zeitstempel. */
    fun remainingMinutes(raw: String?, attrs: JSONObject?, now: Long = System.currentTimeMillis()): Double? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() && it != "unavailable" && it != "unknown" } ?: return null
        Regex("^(\\d+):([0-5]\\d)(?::([0-5]\\d))?$").find(s)?.let { m ->
            return m.groupValues[1].toDouble() * 60 + m.groupValues[2].toDouble() + (m.groupValues[3].toDoubleOrNull() ?: 0.0) / 60 }
        if (Regex("^-?[\\d.]+$").matches(s)) s.toDoubleOrNull()?.let { n ->
            val u = attrs?.optString("unit_of_measurement")?.lowercase() ?: ""
            return max(0.0, if (u.startsWith("s")) n / 60 else if (u.startsWith("h")) n * 60 else n) }
        if (attrs?.optString("device_class") == "timestamp" || Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(s))
            WeatherMoreInfo.parseIso(s)?.let { return max(0.0, (it.time - now) / 60000.0) }
        return null
    }

    /** Vorlage im Hintergrund rendern (render_template-Abo); Ergebnis als JSON-Liste (oder null). */
    fun templateList(p: Panel, tpl: String, onResult: (JSONArray) -> kotlin.Unit) {
        p.subscription { c ->
            c.subscribe(JSONObject().put("type", "render_template").put("template", tpl).put("report_errors", false)) { ev ->
                val r = ev.opt("result")
                val a = r as? JSONArray ?: (r as? String)?.let { try { JSONArray(it) } catch (_: Exception) { null } }
                if (a != null) onResult(a)
            }
        }
    }

    /**
     * Entitäten nach device_class finden: lokal liegen nur abonnierte Zustände, daher per Vorlage in HA suchen
     * und die Treffer zusätzlich abonnieren (watch, frei beim Ablösen der Ansicht). onIds bei jeder neuen Liste.
     */
    fun discoverByClass(p: Panel, view: View, domains: Set<String>, classes: Set<String>, onIds: (List<String>) -> kotlin.Unit) {
        val doms = domains.joinToString(" + ") { "states.$it|list" }
        val cls = classes.joinToString(",") { "'$it'" }
        val tokens = HashMap<String, Int>()
        val tpl = "{{ ($doms) | selectattr('attributes.device_class','defined') | selectattr('attributes.device_class','in',[$cls]) | map(attribute='entity_id') | list | tojson }}"
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        templateList(p, tpl) { a ->
            val ids = (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.sorted()
            for (id in ids) if (id !in tokens && p.state(id) == null) p.client?.watch(id) { view.post { onIds(ids) } }?.takeIf { it >= 0 }?.let { tokens[id] = it }
            onIds(ids)
        }
    }

    /** Aktion ausführen; perform-action ohne target bekommt die Entität. */
    fun run(p: Panel, action: JSONObject?, id: String?, fallback: JSONObject? = null, card: JSONObject? = null) {
        val a = action ?: fallback ?: return
        if (a.optString("action") == "popup") { M3CardPopup.openOwn(p, card); return }
        if (a.optString("action") in setOf("perform-action", "call-service") && !a.has("target") && !a.has("data") && id != null) {
            p.call(a.optString("perform_action").ifEmpty { a.optString("service") }, JSONObject().put("entity_id", id)); return
        }
        p.run(a, id, "none", card)
    }

    /** tintOn: Farbe pct % über der Kartenfläche; auf heller Fläche abgedunkelt wie im Dunkeln sichtbar. */
    fun tint(c: Int, pct: Float, surf: Int = surface): Int {
        val mixed = over(surf, c, pct / 100f)
        if (lum(surf) <= 0.5) return mixed
        val ref = 0xFF1C1C1C.toInt()
        val want = contrast(over(ref, c, pct / 100f), ref)
        if (contrast(mixed, surf) >= want) return mixed
        return toneAt(c, surf, want, 1.25f)
    }

    /** toneAt (shared/contrast.ts): Farbton, Sättigung ×boost, Helligkeit (HSL) per Bisektion bis zum Zielkontrast. */
    fun toneAt(c: Int, surf: Int, target: Double, boost: Float = 1f): Int {
        val hsl = FloatArray(3); toHsl(c, hsl)
        val s = (hsl[1] * boost).coerceIn(0f, 1f)
        val sl = FloatArray(3).also { toHsl(surf, it) }[2]
        val lighten = lum(surf) <= 0.5
        fun at(l: Float) = contrast(fromHsl(floatArrayOf(hsl[0], s, l)), surf)
        var lo = if (lighten) sl else 0f; var hi = if (lighten) 1f else sl
        repeat(18) { val mid = (lo + hi) / 2; val ok = at(mid) >= target
            if (lighten) { if (ok) hi = mid else lo = mid } else { if (ok) lo = mid else hi = mid } }
        return fromHsl(floatArrayOf(hsl[0], s, if (lighten) hi else lo))
    }

    private fun toHsl(c: Int, out: FloatArray) {
        val r = Color.red(c) / 255f; val g = Color.green(c) / 255f; val b = Color.blue(c) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val l = (mx + mn) / 2; val d = mx - mn
        var h = 0f; var s = 0f
        if (d > 0f) {
            s = if (l > 0.5f) d / (2 - mx - mn) else d / (mx + mn)
            h = when (mx) { r -> ((g - b) / d + (if (g < b) 6 else 0)); g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60f
        }
        out[0] = h; out[1] = s; out[2] = l
    }
    private fun fromHsl(hsl: FloatArray): Int {
        val h = hsl[0] / 360f; val s = hsl[1]; val l = hsl[2]
        if (s == 0f) { val v = (l * 255).roundToInt(); return Color.rgb(v, v, v) }
        val q = if (l < 0.5f) l * (1 + s) else l + s - l * s; val p = 2 * l - q
        fun hue(t0: Float): Float { var t = t0; if (t < 0) t += 1; if (t > 1) t -= 1
            return when { t < 1f / 6 -> p + (q - p) * 6 * t; t < 0.5f -> q; t < 2f / 3 -> p + (q - p) * (2f / 3 - t) * 6; else -> p } }
        return Color.rgb((hue(h + 1f / 3) * 255).roundToInt(), (hue(h) * 255).roundToInt(), (hue(h - 1f / 3) * 255).roundToInt())
    }

    /** foregroundOn: fg auf bg mindestens target lesbar; sonst Richtung Schwarz/Weiß verschoben. */
    fun ink(fg: Int, bg: Int, target: Double = 3.0): Int {
        // vividOn (shared/contrast.ts): Farbton behalten, Sättigung ×1,25, Helligkeit (HSL) minimal ändern
        val c = fg or 0xFF000000.toInt()
        if (contrast(c, bg) >= target) return c
        val hsl = FloatArray(3); toHsl(c, hsl)
        val s = (hsl[1] * 1.25f).coerceIn(0f, 1f); val l0 = hsl[2]
        val lighten = lum(bg) <= 0.5
        fun passes(l: Float) = contrast(fromHsl(floatArrayOf(hsl[0], s, l)), bg) >= target
        if (!passes(if (lighten) 1f else 0f)) return if (lighten) Color.WHITE else Color.BLACK
        var lo = if (lighten) l0 else 0f; var hi = if (lighten) 1f else l0
        repeat(14) { val mid = (lo + hi) / 2
            if (lighten) { if (passes(mid)) hi = mid else lo = mid } else { if (passes(mid)) lo = mid else hi = mid } }
        return fromHsl(floatArrayOf(hsl[0], s, if (lighten) hi else lo))
    }

    /** fillColor: volle Fläche auf hellem Grund auf 3:1 abgedunkelt, auf dunklem unverändert. */
    fun fill(c: Int, target: Double = 3.0): Int = if (lum(surface) <= 0.5) c else ink(c, surface, target)

    /** inkOn: Schrift auf gefüllter Fläche (dunkel oder weiß, was mehr Kontrast hat). */
    fun on(fill: Int): Int = if (contrast(0xFF1C1B1F.toInt(), fill) >= contrast(Color.WHITE, fill)) 0xFF1C1B1F.toInt() else Color.WHITE

    fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch(Color.red(c)) + 0.7152 * ch(Color.green(c)) + 0.0722 * ch(Color.blue(c))
    }

    fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (max(x, y) + 0.05) / (min(x, y) + 0.05) }

    fun mix(a: Int, b: Int, fb: Float): Int = over(a, b, fb)

    /** radius (Zahl oder Preset) und corners {top_left …} → 8 Werte in px. */
    fun radii(ctx: Context, card: JSONObject, def: Float): FloatArray {
        val r0 = card.opt("radius")
        val base = when (r0) { is Number -> r0.toFloat(); is String -> RADIUS_PRESETS[r0] ?: r0.removeSuffix("px").toFloatOrNull() ?: def; else -> def }
        val co = card.optJSONObject("corners")
        fun c(k: String) = ctx.dpf(co?.optDouble(k, base.toDouble())?.toFloat() ?: base)
        val tl = c("top_left"); val tr = c("top_right"); val br = c("bottom_right"); val bl = c("bottom_left")
        return floatArrayOf(tl, tl, tr, tr, br, br, bl, bl)
    }

    // --- Texte (localize.ts, de/en; andere Sprachen fallen auf Englisch) ---
    private var i18n: JSONObject? = null

    fun t(ctx: Context, key: String, vararg args: Pair<String, Any>): String {
        val all = i18n ?: (try { JSONObject(ctx.assets.open("m3-i18n.json").bufferedReader().use { it.readText() }) } catch (e: Exception) { JSONObject() }).also { i18n = it }
        val l = I18n.lang.substringBefore('-').lowercase()
        var s = all.optJSONObject(l)?.optString(key)?.takeIf { it.isNotEmpty() } ?: all.optJSONObject("en")?.optString(key)?.takeIf { it.isNotEmpty() } ?: key
        for ((k, v) in args) s = s.replace("{$k}", v.toString())
        return s
    }

    fun str(card: JSONObject, k: String): String? = card.opt(k).let { if (it is String && it.isNotEmpty()) it else null }

    fun bool(card: JSONObject, k: String, def: Boolean): Boolean = when (val v = card.opt(k)) { is Boolean -> v; is String -> v == "true"; else -> def }

    fun name(card: JSONObject, id: String, st: EntityState?): String = Ha.cardName(card, "name", st, id) ?: id

    fun icon(card: JSONObject, id: String, st: EntityState?, def: String? = null): String =
        str(card, "icon") ?: st?.attrs?.optString("icon")?.takeIf { it.isNotEmpty() } ?: def ?: Icons.forEntity(id, st)

    fun list(a: JSONArray?): List<Any> = if (a == null) emptyList() else (0 until a.length()).map { a.get(it) }

    /** Text oder Liste (z. B. include_label: "x" bzw. ["x", "y"]) als Menge. */
    fun strSet(card: JSONObject, vararg keys: String): Set<String> {
        val out = HashSet<String>()
        for (k in keys) when (val v = card.opt(k)) {
            is String -> v.trim().takeIf { it.isNotEmpty() }?.let { out += it }
            is JSONArray -> for (i in 0 until v.length()) v.optString(i).trim().takeIf { it.isNotEmpty() }?.let { out += it }
        }
        return out
    }

    /**
     * Label-Filter wie m3-cards labelFilter (2.17, #118): Labels der Entität und ihres Geräts; ein
     * ausgeschlossenes Label gewinnt immer, include_* behält nur, was eines der Labels trägt. Nur auf gefundene
     * Entitäten anwenden (eine von Hand genannte Liste gilt wie sie ist). Ab 3.1b1 (#46).
     */
    fun labelFilter(card: JSONObject): (String) -> Boolean {
        val inc = strSet(card, "include_label", "include_labels")
        val exc = strSet(card, "exclude_label", "exclude_labels")
        if (inc.isEmpty() && exc.isEmpty()) return { true }
        return { id -> val l = Registry.labelsOf(id); l.none { it in exc } && (inc.isEmpty() || l.any { it in inc }) }
    }

    fun objs(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    /** Einträge als Strings oder {entity: …}. */
    fun entities(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull {
        when (val v = a.get(it)) { is String -> JSONObject().put("entity", v); is JSONObject -> v; else -> null }
    }

    fun num(st: EntityState?): Double = st?.state?.toDoubleOrNull() ?: Double.NaN

    fun fmt(v: Double, dec: Int = -1): String {
        if (v.isNaN()) return "–"
        val d = if (dec >= 0) dec else if (abs(v) >= 100 || v == Math.floor(v)) 0 else 1
        val s = String.format(java.util.Locale.ROOT, "%.${d}f", v)
        return if (I18n.lang.startsWith("en")) s else s.replace('.', ',')
    }

    fun unit(st: EntityState?): String = st?.attrs?.optString("unit_of_measurement")?.takeIf { it.isNotEmpty() && it != "null" } ?: ""

    /** Zustand + Einheit wie HA (formatEntityState). */
    fun stateWithUnit(id: String, st: EntityState?): String {
        val n = num(st)
        if (!n.isNaN()) { val u = unit(st); return fmt(n, st?.attrs?.optInt("display_precision", -1) ?: -1) + if (u.isEmpty()) "" else " $u" }
        return Ha.stateText(id, st)
    }

    fun unavailable(st: EntityState?): Boolean = st == null || st.state == "unavailable"

    fun TextView.m3(size: Float, weight: Int, color: Int = C.TEXT, lines: Int = 1) {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size); typeface = Theme.typeface(weight); setTextColor(color)
        includeFontPadding = false; maxLines = lines; ellipsize = TextUtils.TruncateAt.END
    }

    fun text(ctx: Context, size: Float, weight: Int, color: Int = C.TEXT, lines: Int = 1): TextView = TextView(ctx).apply { m3(size, weight, color, lines) }

    fun rounded(c: Int, rDp: Float, ctx: Context): GradientDrawable = GradientDrawable().apply { setColor(c); cornerRadius = ctx.dpf(rDp) }

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) = LinearLayout.LayoutParams(w, h)

    /** Neutrale Fläche (Zeilen, Knöpfe): Textfarbe 6 % über der Karte. */
    val wash: Int get() = tint(C.TEXT, 6f)
}

/** Kartenrahmen (.card-inner): senkrecht, Innenabstand 12, Abstand 12 zwischen Blöcken. */
private const val MORPH_MS = 420L

class M3Frame(val p: Panel, val card: JSONObject, defRadius: Float = M3.R_CARD, gapDp: Int = 12, padDp: Int = 12) : LinearLayout(p.act) {
    private val gap = context.dpi(gapDp)
    val radii = M3.radii(context, card, defRadius)
    private val fillColor: Int
    private val glassOn: Boolean
    val grouped = M3.groupDepth > 0

    init {
        orientation = VERTICAL
        val pad = if (grouped) 0 else context.dpi(padDp)
        setPadding(pad, pad, pad, pad)
        val custom = M3.color(card.opt("card_background"))
        val glass = M3.bool(card, "glass_background", true)
        val fill = custom ?: if (glass) HaUi.alpha(M3.surface, 0.55f) else C.TILE
        fillColor = fill; glassOn = glass && custom == null && Backdrop.glass(fill)
        val uniform = radii.all { it == radii[0] }
        background = if (uniform) CardSurface(fill, radii[0], 1, 0x40646464, emptyList(), resources.displayMetrics.density, glass && custom == null && Backdrop.glass(fill))
        else GradientDrawable().apply { setColor(if (glass) M3.surface else fill); cornerRadii = radii; setStroke(1, 0x40646464) }
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, radii[0]) }
        }
        if (grouped) { background = null; clipToOutline = false }
    }

    /** Block anhängen (Abstand davor, wenn schon etwas sichtbar ist). */
    fun add(v: View, lp: LayoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)): View {
        if (childCount > 0) lp.topMargin = gap
        addView(v, lp)
        return v
    }

    fun unavailableLook(on: Boolean) { alpha = if (on) 0.4f else 1f }

    /**
     * expand_on_tap (m3-cards 2.20, shared/expand-morph.ts): Wechsel kompakt ↔ voll als eine Fläche, die ihre Form ändert.
     * Die Höhe gleitet 420 ms (M3 emphasized decelerate) von der alten zur neuen, die wachsende Kante deckt den Inhalt auf,
     * die Blöcke kommen nacheinander herein (30 ms versetzt, beim Wachsen von 10 dp oberhalb, beim Schrumpfen aus 96 %).
     * Ohne Bewegung bei animation: off/false oder systemweit ausgeschalteten Animationen.
     */
    private var morphH = -1
    private var morphAnim: ValueAnimator? = null
    fun morph(change: () -> Unit) {
        val still = card.opt("animation") == false || card.optString("animation") == "off" ||
            android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val h0 = height
        morphAnim?.cancel(); morphH = -1
        change()
        if (still || h0 <= 0 || width <= 0 || !isAttachedToWindow) return
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h1 = measuredHeight
        if (h1 <= 0 || abs(h1 - h0) < context.dpi(2)) return
        val growing = h1 > h0
        val ease = android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        morphH = h0
        morphAnim = ValueAnimator.ofInt(h0, h1).setDuration(MORPH_MS).apply {
            interpolator = ease
            addUpdateListener { morphH = it.animatedValue as Int; requestLayout(); invalidateOutline() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { morphH = -1; requestLayout(); invalidateOutline() }
                override fun onAnimationCancel(a: android.animation.Animator) { morphH = -1 } })
            start()
        }
        var step = 0
        for (i in 0 until childCount) { val v = getChildAt(i); if (v.visibility != VISIBLE) continue
            v.animate().cancel(); v.alpha = 0f
            if (growing) v.translationY = -context.dpf(10f) else { v.scaleX = 0.96f; v.scaleY = 0.96f }
            v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration((MORPH_MS * 0.7).toLong())
                .setStartDelay(min(step++, 6) * 30L).setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (morphH >= 0) setMeasuredDimension(measuredWidth, morphH)
    }

    /** Radius ändern (shape_by_state): Fläche neu, Umriss mit, 300 ms. */
    private var cornerAnim: ValueAnimator? = null
    fun setCorner(px: Float) {
        val from = radii[0]
        cornerAnim?.cancel()
        cornerAnim = ValueAnimator.ofFloat(from, px).setDuration(300).apply {
            addUpdateListener { v -> val r = v.animatedValue as Float; for (i in radii.indices) radii[i] = r; applyBg(); invalidateOutline() }
            start()
        }
    }

    private var surfFill: Int? = null
    private var surfBorder: Int? = null
    private fun applyBg() {
        if (grouped) return
        val fc = surfFill?.let { if (glassOn) HaUi.alpha(it, 0.55f) else it } ?: fillColor
        background = CardSurface(fc, radii[0], 1, surfBorder ?: 0x40646464, emptyList(), resources.displayMetrics.density, glassOn)
    }

    /** Fläche/Rand umfärben (z. B. Raumkarte belegt), null = Standard. */
    fun bindSurface(fill: Int?, border: Int?) {
        if (fill == surfFill && border == surfBorder) return
        surfFill = fill; surfBorder = border; applyBg()
    }
}

/** Kopf (renderCardHeader): Symbolfeld 44/16, Name 15/700, Unterzeile 12 (Deckkraft 65 %), rechter Teil frei. */
class M3Header(ctx: Context, swatchDp: Int = 44, swatchRadius: Float = 16f, iconDp: Int = 22) : LinearLayout(ctx) {
    val swatchBg = GradientDrawable().apply { cornerRadius = ctx.dpf(swatchRadius) }
    private val swatchR = ctx.dpf(swatchRadius)
    val icon = IconView(ctx, iconDp, false).apply { gravity = Gravity.CENTER }
    val swatch = FrameLayout(ctx).apply { background = swatchBg; addView(icon, FrameLayout.LayoutParams(-1, -1)) }
    val name = M3.text(ctx, 15f, 700)
    val sub = M3.text(ctx, 12f, 400).apply { alpha = 0.65f }
    val texts = LinearLayout(ctx).apply { orientation = VERTICAL
        addView(name, M3.lp()); addView(sub, M3.lp().apply { topMargin = ctx.dpi(2) }) }
    val right = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(swatch, LayoutParams(ctx.dpi(swatchDp), ctx.dpi(swatchDp)))
        addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(12) })
        addView(right, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.dpi(12) })
    }

    /** shape: null = Rechteck, true = an (Rechteck), false = Kreis (shape_by_state). */
    fun bind(iconName: String, accent: Int, wellPct: Float, title: String, subtitle: CharSequence, shape: Boolean? = null, wrap: Boolean = false) {
        val well = M3.tint(accent, wellPct)
        swatchBg.setColor(well)
        swatchBg.cornerRadius = if (shape == false) 999f else swatchR
        icon.set(iconName, M3.ink(accent, well), false)
        name.text = title; name.maxLines = if (wrap) 2 else 1
        sub.text = subtitle; sub.visibility = if (subtitle.isEmpty()) GONE else VISIBLE
        name.setTextColor(C.TEXT); sub.setTextColor(C.TEXT)
    }
}

/** Runder Einschaltknopf (power-btn): 44, Radius 15 aus / 22 an, Fläche Akzent 14 / 20 %. */
class M3Power(ctx: Context, sizeDp: Int = 44, private val rOff: Float = 15f, private val rOn: Float = 22f, iconDp: Int = 20, onClick: () -> Unit) : FrameLayout(ctx) {
    private val bg = GradientDrawable()
    val icon = IconView(ctx, iconDp, false)
    private var on: Boolean? = null
    private var anim: ValueAnimator? = null

    init {
        background = bg; bg.cornerRadius = ctx.dpf(rOff)
        addView(icon, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp))
        setOnClickListener { onClick() }
        icon.set("mdi:power", C.TEXT, false)
    }

    fun bind(active: Boolean, accent: Int, iconName: String = "mdi:power") {
        val fill = M3.tint(accent, if (active) 20f else 14f)
        bg.setColor(fill); icon.set(iconName, M3.ink(accent, fill), false)
        if (on == active) return
        val from = bg.cornerRadius; val to = context.dpf(if (active) rOn else rOff)
        anim?.cancel()
        if (on == null) bg.cornerRadius = to
        else anim = ValueAnimator.ofFloat(from, to).setDuration(350).apply { addUpdateListener { bg.cornerRadius = it.animatedValue as Float; invalidate() }; start() }
        on = active
    }
}

/**
 * Wellen-Regler (Licht, Lautstärke, Fortschritt): Höhe 56, Strich 6, Amplitude 3,5, Wellenlänge 24, Phase 0,09 je Bild,
 * Lücke 12 um den Griff 6 × 34 (Radius 3), Spur gerade. Ziehen seitwärts stellt ein, senkrecht bleibt für die Seite;
 * Tippen setzt beim Loslassen. onCommit gedrosselt (200 ms) während des Ziehens und beim Loslassen.
 */
class M3Wave(ctx: Context, private val onCommit: (Float) -> Unit) : View(ctx) {
    var accent = M3.LIGHT; set(v) { field = v; invalidate() }
    var track = 0x21FFFFFF; set(v) { field = v; invalidate() }
    var handle: Int? = null
    var wavy = true
    var animate = true
    var bare = false; set(v) { field = v; invalidate() }
    var enabledSlider = true
    var heightDp = 56f
    var stroke = 6f
    var handleH = 34f
    var flatWhenOff = true
    var onMove: ((Float) -> Unit)? = null
    var throttleMs = 200L
    private var frac = 0f
    private var dragging = false
    private var decided = false
    private var downX = 0f; private var downY = 0f
    private var amp = 0f
    private var targetAmp = 0f
    private var phase = 0f
    private var lastSent = 0L
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val pnt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    val value: Float get() = frac
    val isDragging: Boolean get() = dragging

    fun set(f: Float, active: Boolean) {
        if (!dragging) frac = f.coerceIn(0f, 1f)
        targetAmp = if (active && wavy) 3.5f else 0f
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dpi(heightDp.toInt()))

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val mid = height / 2f
        val hw = 6f * d; val gapHalf = 6f * d
        val hx = hw / 2 + frac * max(0f, w - hw)
        val activeEnd = max(0f, hx - gapHalf - hw / 2)
        val trackStart = if (bare) 0f else min(w, hx + gapHalf + hw / 2)
        pnt.strokeWidth = stroke * d
        val inset = pnt.strokeWidth / 2
        if (activeEnd > d) {
            pnt.color = accent; path.reset()
            val a = amp * d; val wl = 24f * d
            var x = inset; path.moveTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase))
            while (x < activeEnd) { x = min(activeEnd, x + 2f); path.lineTo(x, mid + a * sin((x / wl) * 2 * Math.PI.toFloat() + phase)) }
            c.drawPath(path, pnt)
        }
        if (trackStart < w - d) { pnt.color = track; c.drawLine(max(trackStart, inset), mid, w - inset, mid, pnt) }
        if (!bare) {
            fill.color = handle ?: M3.mix(accent, Color.WHITE, 0.4f)
            rect.set(hx - hw / 2, mid - handleH / 2 * d, hx + hw / 2, mid + handleH / 2 * d)
            c.drawRoundRect(rect, 3 * d, 3 * d, fill)
        }
        // Amplitude gleitet (lerp 0,12) in jedem Bild; Phase läuft, solange aktiv – ab 3.3.9b6 aus der Zeit
        // (0,09 je Bild bei 60 Bildern/s = 5,4 je s) im gemeinsamen Leerlauf-Takt statt in jedem Bild
        if (abs(amp - targetAmp) > 0.01f) { amp += (targetAmp - amp) * 0.12f; postInvalidateOnAnimation() } else amp = targetAmp
        if (animate && targetAmp > 0f && isShown) {
            phase = ((IdleAnim.now() * 0.0054) % (2 * Math.PI)).toFloat()
            IdleAnim.schedule(this)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!enabledSlider) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; decided = false; return true }
            MotionEvent.ACTION_MOVE -> {
                if (!decided) {
                    val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                    if (dx < slop && dy < slop) return true
                    decided = true
                    if (dy > dx) { parent?.requestDisallowInterceptTouchEvent(false); return false }
                    dragging = true; parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) { move(e.x); val now = System.currentTimeMillis(); if (now - lastSent >= throttleMs) { lastSent = now; onCommit(frac) } }
            }
            MotionEvent.ACTION_UP -> {
                if (!decided || dragging) { move(e.x); onCommit(frac) }
                dragging = false; parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false }
        }
        return true
    }

    private fun move(x: Float) {
        val hw = 6f * resources.displayMetrics.density
        frac = ((x - hw / 2) / max(1f, width - hw)).coerceIn(0f, 1f); invalidate(); onMove?.invoke(frac)
    }
}

/**
 * Listenzeile (renderListRow): Höhe 48 (je Karte), Radius 16 (gedrückt 10), Innenabstand 0 12, Abstand 10,
 * Fläche Text 6 %, Symbol 30/11 (Symbol 16), optionale Füllung (barFraction) in Farbe 16 %.
 */
class M3Row(ctx: Context, heightDp: Int = 48, private val radiusDp: Float = 16f, iconBox: Int = 30, iconRadius: Float = 11f) : LinearLayout(ctx) {
    private val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(radiusDp) }
    private val bar = GradientDrawable().apply { cornerRadius = ctx.dpf(radiusDp) }
    private var barFrac: Float? = null
    private val iconBg = GradientDrawable().apply { cornerRadius = ctx.dpf(iconRadius) }
    val icon = IconView(ctx, 16, false)
    val iconBoxView = FrameLayout(ctx).apply { background = iconBg; addView(icon, FrameLayout.LayoutParams(-1, -1)) }
    val middle = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL }
    val right = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val h = heightDp

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
        background = object : android.graphics.drawable.Drawable() {
            override fun draw(c: Canvas) {
                bg.bounds = bounds; bg.draw(c)
                val f = barFrac ?: return
                bar.setBounds(bounds.left, bounds.top, bounds.left + (bounds.width() * f).roundToInt(), bounds.bottom); bar.draw(c)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
            @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
        addView(iconBoxView, LayoutParams(ctx.dpi(iconBox), ctx.dpi(iconBox)))
        addView(middle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(10) })
        addView(right, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ctx.dpi(10) })
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, ctx.dpi(heightDp))
        setOnTouchListener { _, e ->
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { bg.cornerRadius = ctx.dpf(radiusDp * 10f / 16f); bar.cornerRadius = bg.cornerRadius; invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { bg.cornerRadius = ctx.dpf(radiusDp); bar.cornerRadius = bg.cornerRadius; invalidate() } }
            false
        }
    }

    fun bindIcon(name: String, color: Int, wellPct: Float = 14f) {
        val well = M3.tint(color, wellPct)
        iconBg.setColor(well); icon.set(name, M3.ink(color, well), false)
    }

    fun bindBg(c: Int? = null) { bg.setColor(c ?: M3.wash); invalidate() }

    /** Ecken einzeln (oben links, oben rechts, unten rechts, unten links) in dp, für verbundene Gruppen. */
    fun setCorners(tl: Float, tr: Float, br: Float, bl: Float) { val d = context.resources.displayMetrics.density
        bg.cornerRadii = floatArrayOf(tl * d, tl * d, tr * d, tr * d, br * d, br * d, bl * d, bl * d); bar.cornerRadii = bg.cornerRadii; invalidate() }

    fun bindBar(frac: Float?, color: Int) { barFrac = frac?.coerceIn(0f, 1f); bar.setColor(M3.tint(color, 16f)); invalidate() }

    fun hideIcon() { iconBoxView.visibility = GONE; (middle.layoutParams as LayoutParams).marginStart = 0 }
}

/** Waagerechte Reihe gleich breiter Kästen (temp-presets, mode-Leisten): Abstand gap, Höhe h. */
class M3Segments(ctx: Context, private val hDp: Int, private val gapDp: Int = 8) : LinearLayout(ctx) {
    init { orientation = HORIZONTAL }
    fun add(v: View, weight: Float = 1f) {
        val lp = LayoutParams(0, context.dpi(hDp), weight); if (childCount > 0) lp.marginStart = context.dpi(gapDp)
        addView(v, lp)
    }
}

/** Knopf mit Fläche (Radius r, gedrückt kleiner), Symbol und/oder Text in der Mitte. */
class M3Button(ctx: Context, var radiusDp: Float = 12f, private val pressedDp: Float? = null, onClick: (() -> Unit)? = null) : LinearLayout(ctx) {
    val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(radiusDp) }
    val icon = IconView(ctx, 20, false).apply { visibility = GONE }
    val label = M3.text(ctx, 13f, 500).apply { visibility = GONE }

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER
        background = bg
        addView(icon, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        if (onClick != null) setOnClickListener { onClick() }
        setOnTouchListener { _, e ->
            val pr = pressedDp ?: return@setOnTouchListener false
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { bg.cornerRadius = ctx.dpf(pr); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { bg.cornerRadius = ctx.dpf(radiusDp); invalidate() } }
            false
        }
    }

    fun bind(fill: Int, fg: Int, iconName: String? = null, text: String? = null, iconDp: Float = 20f) {
        bg.setColor(fill)
        if (iconName != null) { icon.visibility = VISIBLE; icon.set(iconName, M3.ink(fg, fill), false); icon.setTextSize(TypedValue.COMPLEX_UNIT_DIP, iconDp) } else icon.visibility = GONE
        if (text != null) { label.visibility = VISIBLE; label.text = text; label.setTextColor(M3.ink(fg, fill))
            (label.layoutParams as LayoutParams).marginStart = if (iconName != null) context.dpi(6) else 0 } else label.visibility = GONE
    }

    fun setRadius(dp: Float) { radiusDp = dp; bg.cornerRadius = context.dpf(dp); invalidate() }
}

/** Kleiner Kreis (Farbmuster). */
class M3Dot(ctx: Context) : View(ctx) {
    private val pnt = Paint(Paint.ANTI_ALIAS_FLAG)
    var color = Color.WHITE; set(v) { field = v; invalidate() }
    var ring: Int? = null
    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f
        pnt.style = Paint.Style.FILL; pnt.color = color; c.drawCircle(width / 2f, height / 2f, r, pnt)
        ring?.let { pnt.style = Paint.Style.STROKE; pnt.strokeWidth = context.dpf(2f); pnt.color = it; c.drawCircle(width / 2f, height / 2f, r - context.dpf(1f), pnt) }
    }
}

/** Gemeinsame CardType-Hilfen: Größe nach Inhalt, Aktionen am Kopf. */
object M3Card {
    /** Optionen, die jede M3-Karte versteht (Basis der Specs). */
    val COMMON = listOf("entity", "name", "icon", "tap_action", "hold_action", "double_tap_action", "radius", "corners",
        "glass_background", "card_background", "text_color", "secondary_text_color", "animation", "animations", "accent_color",
        "accent_opacity", "shape_by_state", "name_wrap", "icon_tap_action", "icon_hold_action", "icon_double_tap_action")

    /** Spezifikation aus der Optionsliste des Pakets (alle Optionen gelten als verstanden, Teilweises mit Hinweis). */
    fun spec(keys: List<String>, partial: Map<String, String> = emptyMap()): String {
        val k = (COMMON + keys).distinct().joinToString(", ") { "\"$it\"" }
        if (partial.isEmpty()) return """{"keys": [$k]}"""
        val pa = partial.entries.joinToString(", ") { "\"${it.key}\": {\"en\": \"${it.value}\", \"de\": \"${it.value}\"}" }
        return """{"keys": [$k], "partial": {$pa}}"""
    }

    /** Kopf-Aktionen: tap/hold/double am Kopf, icon_*_action am Symbolfeld. */
    fun headerActions(h: M3Header, p: Panel, card: JSONObject, id: String?, defTap: String, defIconTap: String? = null) {
        attachActions(h, p, card, id, if (id != null) defTap else "none", defHold = if (id != null) "more-info" else "none")
        if (card.has("icon_tap_action") || defIconTap != null)
            attachActions(h.swatch, p, card, id, defIconTap ?: "none", prefix = "icon_", defHold = "none")
    }
}
