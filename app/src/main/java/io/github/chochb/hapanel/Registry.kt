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
    @Volatile var loaded = false; private set

    fun load(c: HaClient, done: () -> Unit) {
        var pending = 3
        fun step() { if (--pending == 0) { loaded = true; done() } }
        c.request(JSONObject().put("type", "config/entity_registry/list_for_display")) { ok, msg ->
            if (ok) msg.optJSONObject("result")?.optJSONArray("entities")?.let { a ->
                for (i in 0 until a.length()) {
                    val e = a.optJSONObject(i) ?: continue
                    val id = e.optString("ei")
                    entityName[id] = if (e.has("en")) e.optString("en") else null
                    e.optString("di").takeIf { it.isNotEmpty() }?.let { entityDevice[id] = it }
                    e.optString("ai").takeIf { it.isNotEmpty() }?.let { entityArea[id] = it }
                }
            }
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
                }
            }
            step()
        }
    }

    private fun device(id: String) = entityDevice[id]?.let { deviceName[it] }
    private fun area(id: String) = (entityArea[id] ?: entityDevice[id]?.let { deviceArea[it] })?.let { areaName[it] }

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
