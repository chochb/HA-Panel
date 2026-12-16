package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Wann ein Dashboard über die Integration (hapanel/dashboard/resolve) statt direkt aus lovelace/config kommt.
 *
 * Strategien (Dashboard, Ansicht, Abschnitt) rechnet die Integration aus (ab 2.35b2). Ab 3.3.4b3 auch normale Dashboards
 * mit von Hand eingefügten Grafit-Karten (Int#55): deren Inhalt (hp) entsteht nur in der Integration. Ältere Integrationen
 * liefern solche Dashboards unverändert zurück; bei einem Fehler zeigt die App die gespeicherte Konfiguration.
 */
object DashResolve {
    private val GRAFIT = Regex("^custom:grafit-(room|card|glance|media|key|cameras)$")

    fun needs(cfg: JSONObject): Boolean = strategy(cfg) || grafit(cfg)

    fun strategy(cfg: JSONObject): Boolean {
        if (cfg.has("strategy") && !cfg.has("views")) return true
        val views = cfg.optJSONArray("views") ?: return false
        for (i in 0 until views.length()) {
            val v = views.optJSONObject(i) ?: continue
            if (v.has("strategy")) return true
            val secs = v.optJSONArray("sections") ?: continue
            for (j in 0 until secs.length()) if (secs.optJSONObject(j)?.has("strategy") == true) return true
        }
        return false
    }

    /** Grafit-Karte in beliebiger Tiefe (Abschnitte, Stapel, grafit-columns, Pop-ups). */
    fun grafit(cfg: JSONObject): Boolean = walk(cfg.optJSONArray("views"))

    private fun walk(o: Any?): Boolean = when (o) {
        is JSONObject -> GRAFIT.matches(o.optString("type")) || o.keys().asSequence().any { walk(o.opt(it)) }
        is JSONArray -> (0 until o.length()).any { walk(o.opt(it)) }
        else -> false
    }
}
