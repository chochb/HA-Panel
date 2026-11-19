package io.github.chochb.hapanel

import org.json.JSONObject

/**
 * Namen aus den HA-Registern fuer Kartennamen als Objekt (HA 2025.x: name: {type: entity|device|area|text}).
 * Wird nach dem Verbinden einmal geladen; danach baut die App die Seite neu auf.
 */
object Registry {
    private val entityName = HashMap<String, String?>()   // entity_id -> Entitaetsname (null = Hauptentitaet)
    private val entityDevice = HashMap<String, String>()
    private val entityArea = HashMap<String, String>()
    private val deviceName = HashMap<String, String>()
    private val deviceArea = HashMap<String, String>()
    private val areaName = HashMap<String, String>()
    private val areaInfo = HashMap<String, JSONObject>()   // area_id -> Eintrag der Bereichsregistry (icon, picture, temperature_entity_id …)
    private val hidden = HashSet<String>()                  // entity_id ausgeblendet (hb)
    private val category = HashMap<String, Int>()           // entity_id -> entity_category (ec: 0 config, 1 diagnostic)
    private val platform = HashMap<String, String>()      // entity_id -> Integration (pl)
    private val transKey = HashMap<String, String>()      // entity_id -> translation_key (tk)
    private val precision = HashMap<String, Int>()        // entity_id -> Anzeigegenauigkeit (dp)
    private val tr = HashMap<String, String>()            // Übersetzungen (component.….state.…)
    @Volatile var loaded = false; private set

    /** Sprache aus HA ermitteln (Profil des Display-Benutzers, sonst Systemsprache), dann Register und Übersetzungen laden. */
    fun load(c: HaClient, done: () -> Unit) {
        c.request(JSONObject().put("type", "frontend/get_user_data").put("key", "language")) { ok, msg ->
            val v = if (ok) msg.optJSONObject("result")?.optJSONObject("value") else null
            val l = v?.optString("language").orEmpty()
            I18n.timeFormat = v?.optString("time_format").orEmpty().ifEmpty { "language" }
            I18n.timeZoneMode = v?.optString("time_zone").orEmpty().ifEmpty { "local" }
            c.request(JSONObject().put("type", "get_config")) { ok2, m2 ->
                val cfg = if (ok2) m2.optJSONObject("result") else null
                I18n.serverTimeZone = cfg?.optString("time_zone").orEmpty().ifEmpty { null }
                I18n.setLanguage(l.ifEmpty { cfg?.optString("language").orEmpty() })
                loadAll(c, done)
            }
        }
    }

    private fun loadAll(c: HaClient, done: () -> Unit) {
        tr.clear()
        var pending = 4
        fun step() { if (--pending == 0) { loaded = true; done() } }
        c.request(JSONObject().put("type", "config/entity_registry/list_for_display")) { ok, msg ->
            if (ok) msg.optJSONObject("result")?.optJSONArray("entities")?.let { a ->
                for (i in 0 until a.length()) {
                    val e = a.optJSONObject(i) ?: continue
                    val id = e.optString("ei")
                    entityName[id] = if (e.has("en")) e.optString("en") else null
                    e.optString("di").takeIf { it.isNotEmpty() }?.let { entityDevice[id] = it }
                    e.optString("ai").takeIf { it.isNotEmpty() }?.let { entityArea[id] = it }
                    e.optString("pl").takeIf { it.isNotEmpty() }?.let { platform[id] = it }
                    e.optString("tk").takeIf { it.isNotEmpty() }?.let { transKey[id] = it }
                    if (e.has("dp")) precision[id] = e.optInt("dp")
                    if (e.optBoolean("hb")) hidden += id
                    if (e.has("ec")) category[id] = e.optInt("ec")
                }
            }
            // Zustandsübersetzungen der beteiligten Integrationen (wie HA formatEntityState)
            val pls = org.json.JSONArray(platform.values.toSortedSet().toList())
            pending++
            c.request(JSONObject().put("type", "frontend/get_translations").put("language", I18n.lang).put("category", "entity")
                .put("integration", pls)) { ok2, m2 -> if (ok2) addTr(m2); step() }
            step()
        }
        c.request(JSONObject().put("type", "frontend/get_translations").put("language", I18n.lang).put("category", "entity_component")) { ok, msg ->
            if (ok) addTr(msg)
            step()
        }
        c.request(JSONObject().put("type", "config/device_registry/list")) { ok, msg ->
            if (ok) msg.optJSONArray("result")?.let { a ->
                for (i in 0 until a.length()) {
                    val d = a.optJSONObject(i) ?: continue
                    val id = d.optString("id")
                    val n = d.optString("name_by_user").takeIf { it.isNotEmpty() && it != "null" } ?: d.optString("name")
                    if (n.isNotEmpty() && n != "null") deviceName[id] = n
                    d.optString("area_id").takeIf { it.isNotEmpty() && it != "null" }?.let { deviceArea[id] = it }
                }
            }
            step()
        }
        c.request(JSONObject().put("type", "config/area_registry/list")) { ok, msg ->
            if (ok) msg.optJSONArray("result")?.let { a ->
                for (i in 0 until a.length()) {
                    val ar = a.optJSONObject(i) ?: continue
                    areaName[ar.optString("area_id")] = ar.optString("name")
                    areaInfo[ar.optString("area_id")] = ar
                }
            }
            step()
        }
    }

    private fun addTr(msg: JSONObject) {
        val r = msg.optJSONObject("result")?.optJSONObject("resources") ?: return
        val it = r.keys()
        var n = 0
        while (it.hasNext()) { val k = it.next(); if (k.contains(".state.")) { tr[k] = r.optString(k); n++ } }
        AppLog.add("Uebersetzungen: $n Zustaende (${transKey.size} Entitaeten mit Schluessel)")
    }

    /**
     * Übersetzter Zustand wie HA: zuerst die Entität selbst (Integration + translation_key),
     * dann die Domäne nach Geräteklasse bzw. allgemein. null = keine Übersetzung bekannt.
     */
    fun translateState(id: String, state: String, deviceClass: String): String? {
        val d = Ha.domain(id)
        val pl = platform[id]; val tk = transKey[id]
        if (pl != null && tk != null) tr["component.$pl.entity.$d.$tk.state.$state"]?.let { return it }
        if (deviceClass.isNotEmpty()) tr["component.$d.entity_component.$deviceClass.state.$state"]?.let { return it }
        return tr["component.$d.entity_component._.state.$state"]
    }

    /** Übersetzter Attributwert (z. B. preset_mode, hvac_action) wie HA; null = keine Übersetzung bekannt. */
    fun translateAttr(id: String, attr: String, value: String): String? {
        val d = Ha.domain(id)
        val pl = platform[id]; val tk = transKey[id]
        if (pl != null && tk != null) tr["component.$pl.entity.$d.$tk.state_attributes.$attr.state.$value"]?.let { return it }
        return tr["component.$d.entity_component._.state_attributes.$attr.state.$value"]
    }

    /** Anzeigegenauigkeit aus dem Entitätsregister (Nutzer- oder vorgeschlagene), sonst null. */
    fun precision(id: String): Int? = precision[id]
    fun platformOf(id: String): String? = platform[id]

    fun device(id: String) = entityDevice[id]?.let { deviceName[it] }
    fun area(id: String) = areaIdOf(id)?.let { areaName[it] }

    /** Bereich einer Entität: eigener, sonst der ihres Geräts (HA). */
    fun areaIdOf(id: String): String? = entityArea[id] ?: entityDevice[id]?.let { deviceArea[it] }
    fun areaName(areaId: String): String? = areaName[areaId]
    fun areaEntry(areaId: String): JSONObject? = areaInfo[areaId]
    fun isHidden(id: String) = id in hidden
    /** entity_category: null = keine (Steuer-/Messentität), sonst config/diagnostic. */
    fun categoryOf(id: String): Int? = category[id]

    /** HA formatEntityName fuer einen Teil {type: ...}; null = nichts beitragen. */
    fun part(o: JSONObject, id: String, friendly: String): String? = when (o.optString("type")) {
        "text" -> o.optString("text").ifEmpty { null }
        "entity" -> if (!loaded) friendly else entityName[id]?.takeIf { it.isNotEmpty() }
            ?: if (entityName.containsKey(id)) device(id) ?: friendly else friendly
        "device" -> device(id)
        "area" -> area(id)
        else -> null
    }
}
