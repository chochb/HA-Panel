package io.github.chochb.hapanel

import android.icu.text.DateFormat
import android.icu.text.NumberFormat
import android.icu.util.Currency
import android.icu.util.TimeZone
import android.icu.util.ULocale
import android.os.Looper
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.JSFunction
import com.whl.quickjs.wrapper.QuickJSContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * JavaScript-Vorlagen der button-card `[[[ … ]]]` mit echter Engine (ab 3.3.4b8, App#64).
 *
 * Bisher wertete ein Mini-Auswerter nur einfache Ausdrücke aus; alles andere (const, if, map/filter, `${…}`, Intl)
 * erschien roh auf der Karte. Jetzt läuft der Rumpf wie in button-card als Funktion mit
 * `entity, variables, hass, states, user, html` in QuickJS. Ein Kontext für die ganze App, nur auf dem Hauptthread.
 * `states` ist ein Proxy: jede gelesene Entität wird gemerkt ([Res.used]), damit die Karte bei deren Änderung neu zeichnet.
 * Intl gibt es in QuickJS nicht: DateTimeFormat/NumberFormat über Android-ICU, der Rest als kleiner Ersatz.
 * Fehler im Benutzer-JS → Ergebnis null (wie button-card: leer), die Karte bleibt stehen.
 */
object JsTemplates {
    class Res(val value: Any?, val used: Set<String>)

    private var ctx: QuickJSContext? = null
    private var failed = false
    private val fns = object : LinkedHashMap<String, JSFunction>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, JSFunction>?): Boolean =
            (size > 400).also { if (it) try { e?.value?.release() } catch (_: Exception) {} }
    }
    private var cur: Panel? = null
    private var used = HashSet<String>()
    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

    /** null = Engine nicht verfügbar (dann Mini-Auswerter); sonst Ergebnis (value kann null sein). */
    fun eval(body: String, p: Panel, entityId: String?, variables: JSONObject?): Res? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        val c = context() ?: return null
        val f = fns[body] ?: try {
            (c.evaluate(WRAP_HEAD + body + WRAP_TAIL, "button-card") as JSFunction).also { fns[body] = it }
        } catch (e: Exception) {
            AppLog.add("button-card JS: ${e.message?.lineSequence()?.firstOrNull()}")
            return Res(null, emptySet())
        }
        cur = p; used = HashSet()
        return try {
            val out = f.call(entityId ?: "", (variables ?: JSONObject()).toString(), p.userName ?: "", I18n.lang)
            Res(if (out is String) JSONObject(out).opt("v")?.takeIf { it != JSONObject.NULL } else null, used)
        } catch (e: Exception) {
            Res(null, used)
        } finally { cur = null }
    }

    private fun context(): QuickJSContext? {
        ctx?.let { return it }
        if (failed) return null
        return try {
            QuickJSLoader.init()
            val c = QuickJSContext.create()
            c.setMemoryLimit(32 * 1024 * 1024)
            c.setMaxStackSize(512 * 1024)
            val g = c.globalObject
            g.setProperty("__st", JSCallFunction { a -> stateJson(a.getOrNull(0)?.toString()) })
            g.setProperty("__ids", JSCallFunction { _ -> org.json.JSONArray(cur?.client?.states?.keys?.toList() ?: emptyList<String>()).toString() })
            g.setProperty("__fmtDate", JSCallFunction { a -> fmtDate(a[0]?.toString(), a[1]?.toString(), (a[2] as? Number)?.toDouble()) })
            g.setProperty("__fmtNum", JSCallFunction { a -> fmtNum(a[0]?.toString(), a[1]?.toString(), (a[2] as? Number)?.toDouble()) })
            c.evaluate(PRELUDE, "prelude")
            ctx = c
            c
        } catch (e: Throwable) {
            failed = true
            AppLog.add("JavaScript-Engine nicht verfügbar: ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    private fun stateJson(id: String?): String? {
        if (id.isNullOrEmpty()) return null
        val s = cur?.state(id) ?: return null
        used += id
        val t = if (s.lc > 0) iso.format(Date((s.lc * 1000).toLong())) else null
        return JSONObject().put("entity_id", id).put("state", s.state).put("attributes", s.attrs)
            .put("last_changed", t).put("last_updated", t).toString()
    }

    // --- Intl über ICU ---
    private fun loc(l: String?) = ULocale.forLanguageTag(l?.takeIf { it.isNotBlank() } ?: Locale.getDefault().toLanguageTag())

    private fun fmtDate(l: String?, opts: String?, ms: Double?): String {
        val o = try { JSONObject(opts ?: "{}") } catch (_: Exception) { JSONObject() }
        val sk = StringBuilder()
        fun f(k: String, map: Map<String, String>) { map[o.optString(k)]?.let { sk.append(it) } }
        if (o.has("dateStyle") || o.has("timeStyle")) {
            fun st(v: String) = when (v) { "full" -> DateFormat.FULL; "long" -> DateFormat.LONG; "medium" -> DateFormat.MEDIUM; else -> DateFormat.SHORT }
            val df = when {
                o.has("dateStyle") && o.has("timeStyle") -> DateFormat.getDateTimeInstance(st(o.optString("dateStyle")), st(o.optString("timeStyle")), loc(l))
                o.has("dateStyle") -> DateFormat.getDateInstance(st(o.optString("dateStyle")), loc(l))
                else -> DateFormat.getTimeInstance(st(o.optString("timeStyle")), loc(l))
            }
            o.optString("timeZone").takeIf { it.isNotEmpty() }?.let { df.timeZone = TimeZone.getTimeZone(it) }
            return df.format(Date((ms ?: System.currentTimeMillis().toDouble()).toLong()))
        }
        f("era", mapOf("short" to "G", "long" to "GGGG", "narrow" to "GGGGG"))
        f("year", mapOf("numeric" to "y", "2-digit" to "yy"))
        f("month", mapOf("numeric" to "M", "2-digit" to "MM", "short" to "MMM", "long" to "MMMM", "narrow" to "MMMMM"))
        f("weekday", mapOf("short" to "EEE", "long" to "EEEE", "narrow" to "EEEEE"))
        f("day", mapOf("numeric" to "d", "2-digit" to "dd"))
        val h12 = if (o.has("hour12")) o.optBoolean("hour12") else null
        val hc = o.optString("hourCycle")
        val hour = when { h12 == true || hc == "h12" || hc == "h11" -> "h"; h12 == false || hc == "h23" || hc == "h24" -> "H"; else -> "j" }
        f("hour", mapOf("numeric" to hour, "2-digit" to hour + hour))
        f("minute", mapOf("numeric" to "m", "2-digit" to "mm"))
        f("second", mapOf("numeric" to "s", "2-digit" to "ss"))
        f("timeZoneName", mapOf("short" to "z", "long" to "zzzz"))
        if (sk.isEmpty()) sk.append("yMd")
        val df = DateFormat.getInstanceForSkeleton(sk.toString(), loc(l))
        o.optString("timeZone").takeIf { it.isNotEmpty() }?.let { df.timeZone = TimeZone.getTimeZone(it) }
        return df.format(Date((ms ?: System.currentTimeMillis().toDouble()).toLong()))
    }

    private fun fmtNum(l: String?, opts: String?, n: Double?): String {
        val o = try { JSONObject(opts ?: "{}") } catch (_: Exception) { JSONObject() }
        val v = n ?: return "NaN"
        val nf = when (o.optString("style")) {
            "percent" -> NumberFormat.getPercentInstance(loc(l))
            "currency" -> NumberFormat.getCurrencyInstance(loc(l)).also { f ->
                o.optString("currency").takeIf { it.isNotEmpty() }?.let { try { f.currency = Currency.getInstance(it) } catch (_: Exception) {} } }
            else -> NumberFormat.getInstance(loc(l))
        }
        if (o.has("minimumFractionDigits")) nf.minimumFractionDigits = o.optInt("minimumFractionDigits")
        if (o.has("maximumFractionDigits")) nf.maximumFractionDigits = o.optInt("maximumFractionDigits")
        else if (o.has("minimumFractionDigits")) nf.maximumFractionDigits = maxOf(nf.maximumFractionDigits, o.optInt("minimumFractionDigits"))
        if (o.has("minimumIntegerDigits")) nf.minimumIntegerDigits = o.optInt("minimumIntegerDigits")
        if (o.has("useGrouping")) nf.isGroupingUsed = o.optBoolean("useGrouping", true)
        var s = nf.format(v)
        if (o.optString("style") == "unit" && o.optString("unit").isNotEmpty()) s += " " + o.optString("unit")
        return s
    }

    // Rumpf wie button-card: new Function('states','entity','user','hass','variables','html', body)
    private const val WRAP_HEAD = "(function(__e, __v, __u, __l){" +
        "var entity = __e ? __getState(__e) : undefined;" +
        "var variables = JSON.parse(__v);" +
        "var hass = __hass(__u, __l); var user = hass.user;" +
        "var __r = (function(states, entity, user, hass, variables, html){\n"
    private const val WRAP_TAIL = "\n}).call(undefined, states, entity, user, hass, variables, html);" +
        "if (__r === undefined || typeof __r === 'function') return JSON.stringify({});" +
        "return JSON.stringify({ v: (__r !== null && typeof __r === 'object' && __r.__html !== undefined) ? __r.__html : __r }); })"

    private val PRELUDE = """
        function __getState(id) { var j = __st(String(id)); return j == null ? undefined : JSON.parse(j); }
        var states = new Proxy({}, {
          get: function (t, k) { return typeof k === 'string' ? __getState(k) : undefined; },
          has: function (t, k) { return typeof k === 'string' && __st(k) != null; },
          // Object.keys(states) / for…in / Object.entries: alle Entitäten (ohne sie als „benutzt“ zu zählen)
          ownKeys: function () { return JSON.parse(__ids()); },
          getOwnPropertyDescriptor: function (t, k) { return { enumerable: true, configurable: true, get: function () { return __getState(k); } }; }
        });
        function __hass(u, l) {
          return { states: states, user: { name: u, is_admin: false, is_owner: false }, language: l, locale: { language: l },
                   themes: { darkMode: false } };
        }
        // lit html`…` → Text (die App zeigt HTML in custom_fields als formatierten Text)
        function html(strings) {
          var out = strings[0];
          for (var i = 1; i < strings.length; i++) {
            var v = arguments[i];
            if (Array.isArray(v)) v = v.map(function (x) { return x && x.__html !== undefined ? x.__html : x; }).join('');
            else if (v && v.__html !== undefined) v = v.__html;
            out += (v == null ? '' : v) + strings[i];
          }
          return { __html: out, toString: function () { return out; } };
        }
        var console = globalThis.console || { log: function () {}, warn: function () {}, error: function () {}, info: function () {} };
        globalThis.console = console;
        if (typeof globalThis.Intl === 'undefined') (function () {
          function lang(l) { l = Array.isArray(l) ? l[0] : l; return l == null ? '' : String(l); }
          function NumberFormat(l, o) { if (!(this instanceof NumberFormat)) return new NumberFormat(l, o); this._l = lang(l); this._o = o || {}; }
          NumberFormat.prototype.format = function (n) { return __fmtNum(this._l, JSON.stringify(this._o), Number(n)); };
          NumberFormat.prototype.formatToParts = function (n) { return [{ type: 'literal', value: this.format(n) }]; };
          NumberFormat.prototype.resolvedOptions = function () { return Object.assign({ locale: this._l, numberingSystem: 'latn' }, this._o); };
          function DateTimeFormat(l, o) { if (!(this instanceof DateTimeFormat)) return new DateTimeFormat(l, o); this._l = lang(l); this._o = o || {}; }
          DateTimeFormat.prototype.format = function (d) { d = d == null ? new Date() : new Date(d); return __fmtDate(this._l, JSON.stringify(this._o), d.getTime()); };
          DateTimeFormat.prototype.formatToParts = function (d) { return [{ type: 'literal', value: this.format(d) }]; };
          DateTimeFormat.prototype.formatRange = function (a, b) { return this.format(a) + ' – ' + this.format(b); };
          DateTimeFormat.prototype.resolvedOptions = function () { return Object.assign({ locale: this._l, calendar: 'gregory', numberingSystem: 'latn' }, this._o); };
          function PluralRules(l, o) { if (!(this instanceof PluralRules)) return new PluralRules(l, o); this._o = o || {}; }
          PluralRules.prototype.select = function (n) { return Math.abs(Number(n)) === 1 ? 'one' : 'other'; };
          function RelativeTimeFormat(l, o) { if (!(this instanceof RelativeTimeFormat)) return new RelativeTimeFormat(l, o); this._o = o || {}; }
          RelativeTimeFormat.prototype.format = function (v, u) { u = String(u).replace(/s$/, ''); var a = Math.abs(v); var t = a + ' ' + u + (a === 1 ? '' : 's'); return v < 0 ? t + ' ago' : 'in ' + t; };
          function ListFormat(l, o) { if (!(this instanceof ListFormat)) return new ListFormat(l, o); this._o = o || {}; }
          ListFormat.prototype.format = function (list) { list = Array.from(list || []); if (list.length < 2) return list.join('');
            return list.slice(0, -1).join(', ') + (this._o.type === 'disjunction' ? ' or ' : ' and ') + list[list.length - 1]; };
          function Collator(l, o) { if (!(this instanceof Collator)) return new Collator(l, o); this.compare = function (a, b) { a = String(a).toLowerCase(); b = String(b).toLowerCase(); return a < b ? -1 : a > b ? 1 : 0; }; }
          globalThis.Intl = { NumberFormat: NumberFormat, DateTimeFormat: DateTimeFormat, PluralRules: PluralRules,
            RelativeTimeFormat: RelativeTimeFormat, ListFormat: ListFormat, Collator: Collator,
            getCanonicalLocales: function (l) { return l == null ? [] : (Array.isArray(l) ? l : [l]).map(String); } };
          Number.prototype.toLocaleString = function (l, o) { return new NumberFormat(l, o).format(this); };
          Date.prototype.toLocaleDateString = function (l, o) { return new DateTimeFormat(l, Object.assign({ year: 'numeric', month: 'numeric', day: 'numeric' }, o || {})).format(this); };
          Date.prototype.toLocaleTimeString = function (l, o) { return new DateTimeFormat(l, Object.assign({ hour: 'numeric', minute: '2-digit', second: '2-digit' }, o || {})).format(this); };
          Date.prototype.toLocaleString = function (l, o) { return new DateTimeFormat(l, o && Object.keys(o).length ? o : { year: 'numeric', month: 'numeric', day: 'numeric', hour: 'numeric', minute: '2-digit', second: '2-digit' }).format(this); };
        })();
    """.trimIndent()
}
