package io.github.chochb.hapanel

import android.view.View
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * ab 3.4.12b4 (HA-Panel#111): `custom:streamline-card` (brunosabot/streamline-card 0.2.2).
 *
 * Vorlagen aus `streamline_templates` des Dashboards (dazu die eingebaute `example_tile`), `template` wählt eine aus.
 * Variablen wie evaluateVariables: `default` und `variables` als Liste von Objekten oder als Objekt (formatVariables),
 * `[[name]]` im JSON-Text der Vorlage ersetzt – Zahlen und Wahrheitswerte samt umgebender Anführungszeichen,
 * Objekte/Listen in Anführungszeichen als JSON, sonst als Text. Schlüssel auf `_javascript` wie evaluateJavascript:
 * Rumpf einer Funktion mit `states`, `user`, `variables` (und `areas`, hier leer) in QuickJS, Ergebnis unter dem
 * Schlüssel ohne Endung. Mit JavaScript wertet die Karte bei jeder Änderung einer gelesenen Entität neu aus und
 * baut die erzeugte Karte nur bei geänderter Konfiguration neu. Größe und Sichtbarkeit wie HA: die der erzeugten
 * Karte, `grid_options` der streamline-card selbst gehen vor.
 * Nicht nachgebildet: Vorlagen aus der Datei streamline_templates.yaml (HACS- bzw. www-Ordner) und `element`-Vorlagen.
 */
object StreamlineCard : CardType {
    const val TYPE = "custom:streamline-card"
    override val types = setOf(TYPE)

    override val specs = mapOf(
        TYPE to """
            {
              "keys": ["template", "variables"],
              "values": {}
            }
        """.trimIndent(),
    )

    /** Vorlagen des gezeigten Dashboards (`streamline_templates`), gesetzt, wann immer die App ein Dashboard übernimmt. */
    @Volatile var inline: JSONObject? = null

    fun dashboard(config: JSONObject?) { inline = config?.optJSONObject("streamline_templates") }

    private val EXAMPLE = JSONObject("""{"example_tile": {"card": {"entity": "[[entity]]", "features_position": "bottom", "type": "tile", "vertical": false}}}""")

    internal fun template(name: String, inlineTemplates: JSONObject?): JSONObject? =
        inlineTemplates?.optJSONObject(name) ?: EXAMPLE.optJSONObject(name)

    /** formatVariables: Liste von Objekten → ein Objekt (spätere gewinnen), Objekt bleibt. */
    internal fun formatVariables(v: Any?, into: LinkedHashMap<String, Any?>) {
        when (v) {
            is JSONArray -> for (i in 0 until v.length()) v.optJSONObject(i)?.let { o -> for (k in o.keys()) into[k] = o.opt(k) }
            is JSONObject -> for (k in v.keys()) into[k] = v.opt(k)
        }
    }

    private fun num(n: Number): String = JSONObject.numberToString(n)

    /** replaceWithKeyValue (evaluateVariables-helper.js) auf dem JSON-Text der Vorlage. */
    internal fun replace(text: String, key: String, value: Any?): String {
        val k = Regex.escape(key)
        return when (value) {
            is Number, is Boolean -> {
                val s = if (value is Number) num(value) else value.toString()
                text.replace(Regex("[\"'`]?\\[\\[$k\\]\\][\"'`]?")) { s }
            }
            is JSONObject, is JSONArray, JSONObject.NULL, null -> {
                val s = if (value == null || value == JSONObject.NULL) "null" else value.toString()
                text.replace(Regex("\"\\[\\[$k\\]\\]\"")) { s }
                    .replace(Regex("['`]\\[\\[$k\\]\\]['`]")) { s.replace("\"", "\\\"") }
            }
            else -> text.replace(Regex("\\[\\[$k\\]\\]")) { value.toString() }
        }
    }

    /** evaluateVariables: die Karte der Vorlage mit eingesetzten Variablen (ohne Variablen und default unverändert). */
    internal fun evaluateVariables(tpl: JSONObject, variables: Any?): JSONObject? {
        val card = tpl.optJSONObject("card") ?: return null
        if ((variables == null || variables == JSONObject.NULL) && !tpl.has("default")) return JSONObject(card.toString())
        val vars = LinkedHashMap<String, Any?>()
        formatVariables(tpl.opt("default"), vars)
        formatVariables(variables, vars)
        var s = card.toString()
        for ((key, value) in vars) s = replace(s, key, value)
        return JSONObject(s)
    }

    /** Alle Variablen (default, dann variables) für JavaScript, Werte unverändert. */
    internal fun allVariables(tpl: JSONObject, variables: Any?): JSONObject {
        val vars = LinkedHashMap<String, Any?>()
        formatVariables(tpl.opt("default"), vars)
        formatVariables(variables, vars)
        return JSONObject().also { o -> for ((k, v) in vars) o.put(k, v ?: JSONObject.NULL) }
    }

    /** evaluateJavascript (processConfig): `_javascript`-Schlüssel auswerten und umbenennen; [eval] liefert den Wert. */
    internal fun evaluateJs(o: JSONObject, eval: (String) -> Any?) {
        for (key in o.keys().asSequence().toList()) {
            val value = o.opt(key)
            val js = key.endsWith("_javascript")
            val out = key.replace("_javascript", "")
            when (value) {
                is JSONArray -> {
                    val arr = JSONArray()
                    for (i in 0 until value.length()) {
                        val item = value.opt(i)
                        when {
                            item is JSONObject -> { evaluateJs(item, eval); arr.put(item) }
                            item is JSONArray -> arr.put(item)
                            js && item is String -> arr.put(eval(item) ?: JSONObject.NULL)
                            else -> arr.put(item)
                        }
                    }
                    if (js) { o.remove(key); o.put(out, arr) } else o.put(key, arr)
                }
                is JSONObject -> evaluateJs(value, eval)
                else -> if (js) {
                    o.remove(key)
                    val r = if (value is String) eval(value) else value
                    if (r != null && r != JSONObject.NULL) o.put(out, r)
                }
            }
        }
    }

    /** Erzeugte Kartenkonfiguration ohne JavaScript (für die Größe vor dem Aufbau). */
    private fun staticConfig(card: JSONObject): JSONObject? {
        val tpl = template(card.optString("template"), inline) ?: return null
        return try { evaluateVariables(tpl, card.opt("variables")) } catch (_: Exception) { null }
    }

    override fun defaultSize(card: JSONObject): SectionGrid.LP {
        // HA: getGridOptions der erzeugten Karte; deren eigene grid_options wertet hui-card nicht aus
        val inner = staticConfig(card)?.takeIf { it.optString("type").isNotEmpty() } ?: return SectionGrid.LP(12, 0)
        inner.remove("grid_options")
        return Cards.lp(inner)
    }

    override fun minSize(card: JSONObject): SectionGrid.LP {
        val inner = staticConfig(card)?.takeIf { it.optString("type").isNotEmpty() } ?: return SectionGrid.LP(0, 0)
        return CardRegistry.of(inner.optString("type"))?.minSize(inner) ?: SectionGrid.LP(0, 0)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val name = card.optString("template")
        val tpl = template(name, p.act.dashboardConfig()?.optJSONObject("streamline_templates") ?: inline)
        if (tpl == null || tpl.optJSONObject("card") == null) {
            AppLog.add("streamline-card: " + if (tpl == null) "Vorlage „$name“ fehlt in streamline_templates" else "Vorlage „$name“ ohne card")
            return CardGuard.errorView(p.act, TYPE)
        }
        val hasJs = tpl.toString().contains("_javascript")
        val box = FrameLayout(p.act)
        val snap = Theme.snapshot()
        var last: String? = null
        val bound = HashSet<String>()
        var busy = false
        var onChange: () -> Unit = {}
        fun config(): JSONObject? {
            val c = try { evaluateVariables(tpl, card.opt("variables")) } catch (e: Exception) {
                AppLog.add("streamline-card „$name“: ${e.message}"); null
            } ?: return null
            if (hasJs) {
                val vars = allVariables(tpl, card.opt("variables"))
                val used = HashSet<String>()
                evaluateJs(c) { code -> JsTemplates.eval("var areas = {};\n$code", p, null, vars)?.also { used += it.used }?.value }
                for (id in used) if (bound.add(id)) p.bind(id) { onChange() }
            }
            return c
        }
        fun show() {
            if (busy) return
            busy = true
            try {
                val c = config() ?: return
                val txt = c.toString()
                if (txt == last) return
                last = txt
                if (c.optString("type").isEmpty()) { AppLog.add("streamline-card „$name“: Karte ohne type"); return }
                val v = Theme.withScopes(snap) { Cards.create(c, p) } ?: return
                box.removeAllViews()
                box.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            } finally { busy = false }
        }
        onChange = { box.post { show() } }
        show()
        return box
    }
}
