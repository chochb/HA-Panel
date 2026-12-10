package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kartenpakete (ab 2.27, HP-034): weitere Kartentypen ohne neuen App-Code, aus vorhandenen Karten zusammengesetzt.
 *
 * Quellen (beide mit index.json = Liste von Paketdateien):
 *  1. Katalog im HA-Panel-Repository (cards/, per Pull Request erweitert, von uns geprüft),
 *  2. eigene Pakete in Home Assistant unter /config/www/hapanel/cards/ (URL /local/hapanel/cards/).
 * Paket: {"id", "name", "version", "min_app", "cards": {"custom:typ": {"defaults": {…}, "template": {Kartenkonfiguration}}}}.
 * Im template ersetzt "${schlüssel}" den Wert aus der Kartenkonfiguration (ganzer String: JSON-Typ bleibt), sonst aus defaults;
 * "${schlüssel}" mitten im Text wird als Text eingesetzt; Listeneinträge mit leerer oder weggefallener "entity" entfallen. Lokale Pakete überschreiben Katalog-Pakete gleichen Typs.
 * Letzter Stand liegt in den Einstellungen und gilt sofort beim nächsten Start; neu geladene Pakete wirken beim nächsten Aufbau.
 */
object CardPackages {
    private const val CATALOG = "https://raw.githubusercontent.com/chochb/HA-Panel/main/cards/"
    private const val LOCAL = "/local/hapanel/cards/"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var defs: Map<String, JSONObject> = emptyMap()
    @Volatile private var sources: Map<String, String> = emptyMap()
    private var loadedAt = 0L

    val types: Set<String> get() = defs.keys

    /** Gespeicherten Stand laden (vor dem ersten Aufbau). */
    fun init(ctx: Context) {
        val raw = ctx.getSharedPreferences("cardpkg", Context.MODE_PRIVATE).getString("defs", null) ?: return
        runCatching { parseAll(JSONArray(raw)) }.onSuccess { (d, s) -> defs = d; sources = s }
    }

    /** Katalog und lokale Pakete neu holen (höchstens alle 6 h, nach Verbindung). */
    fun refresh(ctx: Context, force: Boolean = false) {
        if (!force && System.currentTimeMillis() - loadedAt < 6 * 3600_000L) return
        loadedAt = System.currentTimeMillis()
        val app = ctx.applicationContext
        Thread {
            val pkgs = JSONArray()
            for ((base, origin) in listOf(CATALOG to "catalog", Images.abs(LOCAL) to "local")) {
                val index = fetch(base + "index.json")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
                val files = index.optJSONArray("packages") ?: continue
                for (i in 0 until files.length()) {
                    val name = files.optString(i).takeIf { it.endsWith(".json") && !it.contains("..") } ?: continue
                    val pkg = fetch(base + name)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
                    if (!compatible(pkg.optString("min_app"))) { AppLog.add("Kartenpaket ${pkg.optString("id")}: braucht App ${pkg.optString("min_app")}"); continue }
                    pkgs.put(pkg.put("_origin", origin))
                }
            }
            if (pkgs.length() == 0 && defs.isNotEmpty()) return@Thread
            val (d, s) = parseAll(pkgs)
            main.post {
                val changed = d.keys != defs.keys
                defs = d; sources = s
                app.getSharedPreferences("cardpkg", Context.MODE_PRIVATE).edit().putString("defs", pkgs.toString()).apply()
                if (changed) AppLog.add("Kartenpakete: ${d.keys.joinToString()} (${s.values.toSet().joinToString()})")
            }
        }.start()
    }

    private fun parseAll(pkgs: JSONArray): Pair<Map<String, JSONObject>, Map<String, String>> {
        val d = LinkedHashMap<String, JSONObject>(); val s = HashMap<String, String>(); val ver = HashMap<String, String>()
        // Katalog zuerst, lokale Pakete danach (überschreiben) – ab 3.0b5 aber nur, wenn sie nicht älter sind:
        // eine vergessene lokale Kopie (z. B. home-connect 1.0.0) verdeckte sonst den neueren Katalog (1.1.0)
        val list = (0 until pkgs.length()).mapNotNull { pkgs.optJSONObject(it) }.sortedBy { if (it.optString("_origin") == "local") 1 else 0 }
        for (p in list) {
            val cards = p.optJSONObject("cards") ?: continue
            for (type in cards.keys()) {
                if (CardRegistry.of(type) != null) continue   // eingebaute Karten haben Vorrang
                val def = cards.optJSONObject(type) ?: continue
                if (def.optJSONObject("template") == null) continue
                val v = p.optString("version")
                if (ver[type]?.let { newer(it, v) } == true) {
                    AppLog.add("Kartenpaket ${p.optString("id")} $v (${p.optString("_origin")}) älter als ${ver[type]} – übersprungen für $type")
                    continue
                }
                d[type] = def; s[type] = "${p.optString("id")} $v (${p.optString("_origin")})"; ver[type] = v
            }
        }
        return d to s
    }

    /** true, wenn Paketversion [a] neuer ist als [b] (Zahlenteile, fehlende = 0). */
    private fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }

    private fun compatible(min: String): Boolean {
        if (min.isEmpty()) return true
        fun parts(v: String) = v.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(BuildConfigLite.VERSION); val b = parts(min)
        for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
        return true
    }

    private fun fetch(url: String): String? = runCatching {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText() }
    }.getOrNull()

    /** Kartenkonfiguration des Pakets für [card] oder null (kein Paket für den Typ). */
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
        // Sichtbarkeit, Rastergröße und card_mod der Paketkarte gelten für die erzeugte Karte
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

    /** Für die Fähigkeitsliste an die Integration: Paket-Typen mit ihren Schlüsseln (defaults). */
    fun specs(): Map<String, JSONObject> = defs.mapValues { (t, d) ->
        val keys = LinkedHashSet<String>()
        d.optJSONObject("defaults")?.keys()?.forEach { keys += it }
        Regex("\\$\\{([A-Za-z0-9_.-]+)\\}").findAll(d.optJSONObject("template").toString()).forEach { keys += it.groupValues[1] }
        JSONObject().put("keys", JSONArray(keys.toList())).put("package", sources[t] ?: "")
    }
}
