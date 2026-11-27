package io.github.chochb.hapanel

import org.json.JSONObject

/** Ergebnis von render_template wie JavaScript-String(): ganze Zahlen ohne „.0“ (50.0 → „50“), null → „“. */
internal fun jsText(v: Any?): String = when (v) {
    null, JSONObject.NULL -> ""
    is Double -> if (v.isFinite() && v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
    is Float -> if (v.isFinite() && v == Math.floor(v.toDouble()).toFloat()) v.toLong().toString() else v.toString()
    else -> v.toString()
}

/** Reine Hilfen für Jinja-Vorlagen (ohne Android, testbar). */
object TemplateText {
    /** true, wenn HA die Zeichenkette rendern muss ({{ … }} oder {% … %}); sonst gilt sie wörtlich. */
    fun isTemplate(tpl: String): Boolean = tpl.contains("{{") || tpl.contains("{%")

    /** Variablen wie Mushroom (entity, config, area; user ohne Namen) für die Vorlage. */
    fun mushVars(card: JSONObject, entity: String? = card.optString("entity").ifEmpty { null }): JSONObject = JSONObject().apply {
        put("config", card); entity?.let { put("entity", it) }; card.optString("area").ifEmpty { null }?.let { put("area", it) }
    }
}
