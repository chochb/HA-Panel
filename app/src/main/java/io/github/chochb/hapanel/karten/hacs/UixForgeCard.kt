package io.github.chochb.hapanel

import android.view.View
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * ab 3.4.4b4 (HA-Panel#82): `custom:uix-forge` (UIX, Lint-Free-Technology/uix) mit `forge.mold: card`.
 * Das geschmiedete Element wird nativ gezeichnet: Foundry (aus der UIX-Integration, WS `uix/get_foundries`, samt
 * `global`/`global_card`) und Karte zusammengeführt wie `_resolveFoundryConfig`/`_mergeFoundryConfig`
 * (Karte gewinnt, Listen ersetzen), dann `element_base` mit `element` darüber. Jinja in `element` (außer `uix`)
 * rendert HA mit `config` = Forge-Karte; die `uix`-Stile im Element wertet die App wie card_mod aus (#83).
 * Nicht nachgebildet: Sparks, Macros, verschachtelte Vorlagen (`<< >>`), andere Molds.
 */
object UixForgeCard : CardType {
    const val TYPE = "custom:uix-forge"
    override val types = setOf(TYPE)

    override val specs = mapOf(
        TYPE to """
            {
              "keys": ["forge", "foundry", "element", "element_base", "element_disabled_paths", "entity", "entities",
                       "disabled", "row_span", "column_span", "background", "state_color", "color"],
              "values": {},
              "partial": {
                "forge.sparks": {"en": "Sparks are not applied", "de": "Sparks werden nicht angewandt"},
                "forge.macros": {"en": "Macros are not applied", "de": "Macros werden nicht angewandt"}
              }
            }
        """.trimIndent(),
    )

    /** UIX_FORGE_DEFAULT_GRID_OPTIONS bzw. die Größe des Elements, soweit es ohne Foundry bekannt ist. */
    override fun defaultSize(card: JSONObject): SectionGrid.LP {
        card.optJSONObject("forge")?.optJSONObject("grid_options")?.let { return Cards.lp(JSONObject().put("type", "tile").put("grid_options", it)) }
        val el = card.optJSONObject("element_base")?.takeIf { it.has("type") } ?: card.optJSONObject("element")?.takeIf { it.has("type") }
        return el?.let { Cards.lp(it) } ?: SectionGrid.LP(6, 2)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val mold = card.optJSONObject("forge")?.optString("mold")?.ifEmpty { null } ?: "card"
        if (mold != "card") return null
        val box = FrameLayout(p.act)
        val snap = Theme.snapshot()
        fun show(el: JSONObject) {
            val v = Theme.withScopes(snap) { Cards.create(el, p) } ?: return
            box.removeAllViews()
            box.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        fun build(foundries: JSONObject?) {
            // Foundry fehlt (UIX nicht erreichbar): wenigstens das Element der Karte selbst zeigen
            val el = try { resolve(card, foundries) } catch (e: IllegalStateException) {
                AppLog.add("uix-forge: ${e.message}, Element ohne Foundry")
                resolve(JSONObject(card.toString()).apply { remove("foundry") }, null)
            } ?: return
            CardMod.normalizeUix(el)
            render(p, card, el) { show(it) }
        }
        // Foundries immer lesen: global/global_card gelten auch ohne `foundry`
        Foundries.get(p, box) { f -> box.post { build(f) } }
        return box
    }

    // ------------------------------------------------------------ Foundries

    /** Foundries der UIX-Integration; 60 s zwischengespeichert, ohne UIX leer. */
    object Foundries {
        @Volatile private var cache: JSONObject? = null
        @Volatile private var at = 0L
        private const val TTL = 60_000L

        fun get(p: Panel, v: View, cb: (JSONObject?) -> Unit) {
            val now = android.os.SystemClock.uptimeMillis()
            cache?.takeIf { now - at < TTL }?.let { cb(it); return }
            val c = p.client?.takeIf { it.ready } ?: run { v.postDelayed({ get(p, v, cb) }, 2000); return }
            c.request(JSONObject().put("type", "uix/get_foundries")) { ok, msg ->
                val f = if (ok) msg.optJSONObject("result")?.optJSONObject("foundries") ?: JSONObject() else JSONObject()
                if (!ok) AppLog.add("uix-forge: Foundries nicht lesbar (UIX nicht installiert?)")
                cache = f; at = android.os.SystemClock.uptimeMillis()
                cb(f)
            }
        }
    }

    // ------------------------------------------------------------ Zusammenführen (wie uix-forge.ts)

    /** `_mergeFoundryConfig`: Objekte tief, sonst gewinnt [local]; Listen ersetzen (leere Liste löscht). */
    internal fun merge(foundry: Any?, local: Any?): Any? {
        if (foundry == null || foundry == JSONObject.NULL) return local ?: JSONObject()
        if (local == null || local == JSONObject.NULL) return foundry
        if (foundry is JSONObject && local is JSONObject) {
            val out = JSONObject(foundry.toString())
            for (k in local.keys()) {
                val lv = local.opt(k); val fv = out.opt(k)
                out.put(k, if (lv is JSONObject && fv is JSONObject) merge(fv, lv) else copy(lv))
            }
            return out
        }
        return copy(local)
    }

    private fun copy(v: Any?): Any? = when (v) {
        is JSONObject -> JSONObject(v.toString())
        is JSONArray -> JSONArray(v.toString())
        else -> v
    }

    private class Resolved(val forge: Any?, val element: Any?, val base: Any?)

    private fun resolveOne(cfg: JSONObject, foundries: JSONObject?, visited: Set<String>): Resolved {
        val name = cfg.optString("foundry").ifEmpty { null } ?: return Resolved(cfg.opt("forge"), cfg.opt("element"), cfg.opt("element_base"))
        val data = foundries?.optJSONObject(name) ?: error("Foundry '$name' nicht gefunden")
        if (name in visited) error("Foundry '$name' verweist auf sich selbst")
        val base = data.optString("foundry").ifEmpty { null }?.let { resolveOne(JSONObject().put("foundry", it), foundries, visited + name) }
        val fForge = merge(base?.forge, data.opt("forge")); val fEl = merge(base?.element, data.opt("element")); val fBase = merge(base?.base, data.opt("element_base"))
        return Resolved(merge(fForge, cfg.opt("forge")), merge(fEl, cfg.opt("element")), merge(fBase, cfg.opt("element_base")))
    }

    /** Element der Forge-Karte (ohne Vorlagen auszuwerten); null = kein Element. */
    internal fun resolve(card: JSONObject, foundries: JSONObject?): JSONObject? {
        var r = resolveOne(card, foundries, emptySet())
        val mold = (r.forge as? JSONObject)?.optString("mold")?.ifEmpty { null } ?: "card"
        val name = card.optString("foundry")
        for (g in listOf("global_$mold", "global")) {
            if (g == name) continue
            if (foundries?.optJSONObject(g) == null) continue
            val gr = resolveOne(JSONObject().put("foundry", g), foundries, setOf(name))
            r = Resolved(merge(gr.forge, r.forge), merge(gr.element, r.element), merge(gr.base, r.base))
        }
        val base = r.base as? JSONObject
        val el = r.element as? JSONObject
        val out = when {
            base != null && base.has("type") -> layered(base, el ?: JSONObject())
            el != null -> JSONObject(el.toString())
            else -> return null
        }
        return out.takeIf { it.optString("type").isNotEmpty() }
    }

    /** `composeLayeredElementConfig`: Werte aus [over] über [base], Objekte tief. */
    internal fun layered(base: JSONObject, over: JSONObject): JSONObject {
        val out = JSONObject(base.toString())
        for (k in over.keys()) {
            val ov = over.opt(k); val bv = out.opt(k)
            out.put(k, if (ov is JSONObject && bv is JSONObject && ov.length() > 0) layered(bv, ov) else copy(ov))
        }
        return out
    }

    // ------------------------------------------------------------ Vorlagen

    /** Pfade der Jinja-Texte im Element (ohne `uix`/`card_mod`, die wertet die Karte selbst aus). */
    internal fun templatePaths(node: Any?, path: List<Any> = emptyList(), out: MutableList<List<Any>> = ArrayList()): List<List<Any>> {
        when (node) {
            is JSONObject -> for (k in node.keys()) { if (k == "uix" || k == "card_mod") continue; templatePaths(node.opt(k), path + k, out) }
            is JSONArray -> for (i in 0 until node.length()) templatePaths(node.opt(i), path + i, out)
            is String -> if (node.contains("{{") || node.contains("{%")) out += path
        }
        return out
    }

    internal fun setAt(root: JSONObject, path: List<Any>, value: Any) {
        var cur: Any = root
        for ((i, seg) in path.withIndex()) {
            val last = i == path.size - 1
            when {
                cur is JSONObject && seg is String -> if (last) cur.put(seg, value) else cur = cur.opt(seg) ?: return
                cur is JSONArray && seg is Int -> if (last) cur.put(seg, value) else cur = cur.opt(seg) ?: return
                else -> return
            }
        }
    }

    private fun getAt(root: JSONObject, path: List<Any>): String? {
        var cur: Any? = root
        for (seg in path) cur = when { cur is JSONObject && seg is String -> cur.opt(seg); cur is JSONArray && seg is Int -> cur.opt(seg); else -> null }
        return cur as? String
    }

    /** Vorlagen im Element von HA rendern lassen (Variablen `config` = Forge-Karte), bei jeder Änderung neu bauen. */
    private fun render(p: Panel, card: JSONObject, el: JSONObject, show: (JSONObject) -> Unit) {
        val paths = templatePaths(el)
        if (paths.isEmpty()) { show(el); return }
        val vars = Templates.mushVars(card)
        val results = arrayOfNulls<String>(paths.size)
        var last: String? = null
        paths.forEachIndexed { i, path ->
            val tpl = getAt(el, path) ?: return@forEachIndexed
            Templates.renderIds(p, tpl, vars, null, { if (results[i] == null) { results[i] = ""; AppLog.add("uix-forge: Vorlage fehlerhaft") } }) { r ->
                results[i] = r
                if (results.any { it == null }) return@renderIds
                val out = JSONObject(el.toString())
                paths.forEachIndexed { j, pj -> setAt(out, pj, results[j]!!.trim()) }
                val s = out.toString()
                if (s == last) return@renderIds
                last = s
                show(out)
            }
        }
    }
}
