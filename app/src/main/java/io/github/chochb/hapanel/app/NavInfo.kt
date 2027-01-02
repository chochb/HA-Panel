package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Bezeichnung und Symbol eines Navigationsziels wie computeNavigationPathInfo (HA 2026.11), für Shortcut-Badges ohne
 * eigenen Text bzw. eigenes Symbol: Panel (Dashboard) aus get_panels, Ansicht des aktuellen Dashboards aus der Konfiguration.
 * Bereiche, Geräte und Einstellungsseiten fehlen.
 */
object NavInfo {
    @Volatile private var panels: JSONObject? = null
    var onLoaded: (() -> Unit)? = null

    /** Gespeicherter Stand (Start ohne Verbindung); onLoaded nur, wenn HA etwas anderes liefert. */
    var onSave: ((String) -> Unit)? = null

    fun restore(json: String?) {
        if (json.isNullOrEmpty()) return
        try { panels = JSONObject(json) } catch (_: Exception) {}
    }

    fun load(c: HaClient) {
        c.request(JSONObject().put("type", "get_panels")) { ok, msg ->
            if (!ok) return@request
            val r = msg.optJSONObject("result") ?: return@request
            val old = panels?.toString()
            panels = r
            val txt = r.toString()
            if (txt != old) { onSave?.invoke(txt); onLoaded?.invoke() }
        }
    }

    /**
     * ab 3.4.12b4 (HA-Panel#109): Dashboard laut get_panels (component_name lovelace) – auch ohne Bindestrich im Pfad,
     * z. B. das Standard-Dashboard „lovelace“ oder „map“. Ohne geladene Panels nur „lovelace“.
     */
    fun isDashboard(path: String): Boolean =
        path == "lovelace" || panels?.optJSONObject(path)?.optString("component_name") == "lovelace"

    /** Titel eines Dashboards aus get_panels (wie in der Seitenleiste); null, wenn unbekannt. */
    fun panelTitle(dashboard: String?): String? =
        dashboard?.let { panels?.optJSONObject(it)?.optString("title") }?.takeIf { it.isNotEmpty() && it != "null" }

    /** (Bezeichnung, Symbol) für einen Pfad wie „/db-bad/musik“; null, wenn nichts bekannt ist. */
    fun of(path: String, dashboard: String?, config: JSONObject?): Pair<String, String>? {
        val segs = path.substringBefore('?').substringBefore('#').trim('/').split('/').filter { it.isNotEmpty() }
        val first = segs.firstOrNull() ?: return null
        val panel = panels?.optJSONObject(first)
        val isDash = panel?.optString("component_name") == "lovelace"
        val pLabel = panel?.optString("title")?.takeIf { it.isNotEmpty() && it != "null" } ?: first
        val pIcon = panel?.optString("icon")?.takeIf { it.isNotEmpty() && it != "null" } ?: if (isDash) "mdi:view-dashboard" else "mdi:link"
        val sub = segs.getOrNull(1)
        if (sub != null && first == dashboard && config != null) {
            val views = config.optJSONArray("views")
            if (views != null) for (i in 0 until views.length()) {
                val v = views.optJSONObject(i) ?: continue
                if (v.optString("path") == sub || sub == i.toString()) {
                    // computeViewTitle: title, sonst path, sonst Nummer; computeViewIcon: icon
                    val t = v.optString("title").ifEmpty { v.optString("path").ifEmpty { "${i + 1}" } }
                    return t to (v.optString("icon").ifEmpty { null } ?: pIcon)
                }
            }
        }
        if (panel == null) return null
        return pLabel to pIcon
    }
}
