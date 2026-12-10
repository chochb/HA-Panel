package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Eingebaute Kartenvorlagen (ab 3.0, HP-136; vorher „Kartenpakete“ HP-034 mit Katalog-Download und lokalen Paketen,
 * die entfallen sind): Kartentypen, die aus vorhandenen Karten zusammengesetzt werden, z. B. Home Connect.
 * Dateien liegen in assets/card-templates/ (Format {"id", "name", "version", "cards": {"custom:typ": {"defaults", "template"}}}).
 * Im template ersetzt "${schlüssel}" den Wert aus der Kartenkonfiguration (ganzer String: JSON-Typ bleibt), sonst aus defaults;
 * "${schlüssel}" mitten im Text wird als Text eingesetzt; Listeneinträge mit leerer oder weggefallener "entity" entfallen.
 */
object CardTemplates {
    private const val DIR = "card-templates"
    @Volatile private var defs: Map<String, JSONObject> = emptyMap()

    val types: Set<String> get() = defs.keys

    /** Vorlagen aus den Assets laden (vor dem ersten Aufbau). */
    fun init(ctx: Context) {
        val d = LinkedHashMap<String, JSONObject>()
        val files = runCatching { ctx.assets.list(DIR)?.toList() }.getOrNull().orEmpty()
        for (f in files.filter { it.endsWith(".json") }.sorted()) runCatching {
            val cards = JSONObject(ctx.assets.open("$DIR/$f").bufferedReader().use { it.readText() }).optJSONObject("cards") ?: return@runCatching
            for (type in cards.keys()) {
                if (CardRegistry.of(type) != null) continue   // native Karten haben Vorrang
                val def = cards.optJSONObject(type) ?: continue
                if (def.optJSONObject("template") != null) d[type] = def
            }
        }.onFailure { AppLog.add("Kartenvorlage $f: ${it.message}") }
        defs = d
    }

    /** Kartenkonfiguration der Vorlage für [card] oder null (keine Vorlage für den Typ). */
    fun resolve(card: JSONObject): JSONObject? {
        val def = defs[card.optString("type")] ?: return null
        val defaults = def.optJSONObject("defaults") ?: JSONObject()
        fun value(k: String): Any? = if (card.has(k) && !card.isNull(k)) card.opt(k) else defaults.opt(k)
        val whole = Regex("^\\$\\{([A-Za-z0-9_.-]+)\\}$"); val inner = Regex("\\$\\{([A-Za-z0-9_.-]+)\\}")
        fun sub(x: Any?): Any? = when (x) {
            is JSONObject -> JSONObject().also { o -> for (k in x.keys()) sub(x.opt(k))?.let { o.put(k, it) } }
            // Listeneinträge mit leerer Entität (Platzhalter ohne Wert) fallen weg
            is JSONArray -> JSONArray().also { a ->
                for (i in 0 until x.length()) {
                    val raw = x.opt(i)
                    val v = sub(raw) ?: continue
                    // ab 2.52: ganzer Platzhalter mit einer Liste als Wert fügt deren Einträge ein (z. B. eigene Zeilen)
                    if (v is JSONArray && raw is String && whole.matches(raw)) {
                        for (j in 0 until v.length()) spliced(v.opt(j))?.let { a.put(it) }
                        continue
                    }
                    // auch wenn der Platzhalter der Entität ohne Wert ganz wegfiel (z. B. Knopf ohne pause_entity)
                    val noEntity = v is JSONObject && v.optString("entity").isEmpty() && (v.has("entity") || (raw is JSONObject && raw.has("entity")))
                    if (!noEntity) a.put(v)
                }
            }
            is String -> whole.find(x)?.let { value(it.groupValues[1]) }
                ?: if (whole.matches(x)) null else x.replace(inner) { m -> value(m.groupValues[1])?.toString() ?: "" }
            else -> x
        }
        val out = sub(def.getJSONObject("template")) as JSONObject
        // Sichtbarkeit, Rastergröße und card_mod der Vorlagenkarte gelten für die erzeugte Karte
        for (k in listOf("visibility", "grid_options", "view_layout", "card_mod")) if (card.has(k)) out.put(k, card.opt(k))
        return out
    }

    /**
     * Eingefügter Listeneintrag: Objekt mit "conditions" (Liste wie bei HA-Bedingungszeilen, {entity, state|state_not})
     * wird zur Bedingungszeile (type conditional); ohne "entity" zeigt sie eine Textzeile (Name, Symbol, Text).
     */
    private fun spliced(item: Any?): Any? {
        if (item !is JSONObject) return item
        val conds = item.optJSONArray("conditions")
        if (conds == null || item.has("type")) return item
        val row = JSONObject(item.toString()).apply { remove("conditions") }
        if (row.optString("entity").isEmpty()) row.put("type", "text").put("text", row.optString("text"))
        return JSONObject().put("type", "conditional").put("conditions", conds).put("row", row)
    }

    /** Für die Fähigkeitsliste an die Integration: Vorlagen-Typen mit ihren Schlüsseln (defaults). */
    fun specs(): Map<String, JSONObject> = defs.mapValues { (_, d) ->
        val keys = LinkedHashSet<String>()
        d.optJSONObject("defaults")?.keys()?.forEach { keys += it }
        Regex("\\$\\{([A-Za-z0-9_.-]+)\\}").findAll(d.optJSONObject("template").toString()).forEach { keys += it.groupValues[1] }
        JSONObject().put("keys", JSONArray(keys.toList()))
    }
}
