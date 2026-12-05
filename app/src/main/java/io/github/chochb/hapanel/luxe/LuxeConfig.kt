package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Versioned presentation metadata. Entity actions and live state still come from HA. */
data class LuxeConfig(val mode: String = "classic", val dashboard: String = "", val rooms: Map<String, JSONObject> = emptyMap()) {
    fun room(view: JSONObject, dashboardId: String): JSONObject? =
        if (mode == "luxe" && (dashboard.isEmpty() || dashboard == dashboardId)) rooms[view.optString("path")] else null

    /** Luxe uses a room rail: keep at most three native rooms warm, never preload Settings. */
    fun preloadNeighbours(views: JSONArray, index: Int, dashboardId: String, visible: (JSONObject) -> Boolean): List<Int>? {
        val current = views.optJSONObject(index) ?: return null
        if (current.optBoolean("subview") || room(current, dashboardId) == null) return null
        return (0 until views.length()).filter { i ->
            val view = views.optJSONObject(i)
            i != index && view != null && !view.optBoolean("subview") && visible(view) && room(view, dashboardId) != null
        }.sortedBy { kotlin.math.abs(it - index) }.take(2)
    }

    fun entities(): Set<String> = buildSet {
        rooms.values.forEach { room ->
            room.optString("light").takeIf(::entityId)?.let(::add)
            objects(room.optJSONArray("tiles")).forEach { add(it.getString("entity")) }
            strings(room.optJSONArray("shortcuts")).forEach(::add)
        }
        if (rooms.isNotEmpty()) add("sun.sun")
    }

    companion object {
        private val entityPattern = Regex("[a-z_][a-z0-9_]*\\.[a-z0-9_]+")
        fun entityId(s: String) = entityPattern.matches(s)
        fun strings(a: JSONArray?): List<String> = (0 until (a?.length() ?: 0)).mapNotNull { a?.opt(it) as? String }
        fun objects(a: JSONArray?): List<JSONObject> = (0 until (a?.length() ?: 0)).mapNotNull { a?.optJSONObject(it) }
        fun imageUrl(s: String): Boolean {
            if (s.isEmpty()) return true
            if (s.length > 2048 || s.any { it.isISOControl() } || s.contains('\\')) return false
            return runCatching {
                val u = URI(s)
                if (s.startsWith("/")) !s.startsWith("//") && u.rawAuthority == null
                else u.scheme in setOf("http", "https") && !u.host.isNullOrEmpty() && u.userInfo == null
            }.getOrDefault(false)
        }

        private fun text(o: JSONObject, key: String, limit: Int = 2048): String {
            if (!o.has(key)) return ""
            val value = o.get(key)
            require(value is String && value.length <= limit && value.none { it.isISOControl() }) { "Invalid $key" }
            return value
        }
        private fun keys(o: JSONObject, allowed: Set<String>) {
            require(o.keys().asSequence().all { it in allowed }) { "Unknown Luxe option" }
        }
        private fun array(o: JSONObject, key: String, limit: Int): JSONArray {
            if (!o.has(key)) return JSONArray()
            val a = o.get(key)
            require(a is JSONArray && a.length() <= limit) { "Invalid $key" }
            return a
        }
        fun parse(json: JSONObject): LuxeConfig {
            keys(json, setOf("version", "mode", "dashboard", "rooms"))
            require(!json.has("version") || json.get("version") == 1) { "Unsupported Luxe configuration version" }
            val mode = if (json.has("mode")) text(json, "mode", 16) else "classic"
            require(mode in setOf("classic", "luxe")) { "Invalid presentation mode" }
            val rooms = if (json.has("rooms")) json.get("rooms") else JSONObject()
            require(rooms is JSONObject && rooms.length() <= 24) { "Invalid rooms" }
            val out = linkedMapOf<String, JSONObject>()
            rooms.keys().forEach { path ->
                require(path.isNotBlank() && path.length <= 100 && '/' !in path && path.none { it.isISOControl() }) { "Invalid room path" }
                val r = JSONObject(rooms.getJSONObject(path).toString())
                keys(r, setOf("image", "image_on", "image_night", "light", "shortcuts", "tiles"))
                for (k in listOf("image", "image_on", "image_night")) require(imageUrl(text(r, k))) { "Invalid image URL" }
                require(text(r, "light", 255).let { it.isEmpty() || entityId(it) }) { "Invalid lighting entity" }
                val shortcuts = array(r, "shortcuts", 4)
                for (i in 0 until shortcuts.length()) require(shortcuts.get(i) is String && entityId(shortcuts.getString(i))) { "Invalid shortcut" }
                val tiles = array(r, "tiles", 48)
                for (i in 0 until tiles.length()) {
                    val t = tiles.getJSONObject(i)
                    keys(t, setOf("entity", "name", "icon", "image", "image_on", "brightness"))
                    require(entityId(text(t, "entity", 255))) { "Invalid tile entity" }
                    for (k in listOf("image", "image_on")) require(imageUrl(text(t, k))) { "Invalid tile image URL" }
                    text(t, "name", 120); text(t, "icon", 120)
                    require(!t.has("brightness") || t.get("brightness") is Boolean) { "Invalid brightness" }
                }
                out[path] = r
            }
            val dashboard = text(json, "dashboard", 100)
            require('/' !in dashboard) { "Invalid dashboard path" }
            return LuxeConfig(mode, dashboard, out)
        }

        /** Traverse standard cards, maintaining order and ignoring non-entity template strings. */
        fun tiles(view: JSONObject, room: JSONObject): List<JSONObject> {
            room.optJSONArray("tiles")?.let { return objects(it) }
            val found = linkedMapOf<String, JSONObject>()
            fun visit(v: Any?, depth: Int) {
                if (depth > 12 || found.size >= 48) return
                when (v) {
                    is JSONObject -> {
                        // Conditional cards need their original renderer to preserve visibility rules.
                        if (v.has("conditions") || v.has("visibility")) return
                        val id = v.optString("entity")
                        if (entityId(id)) found.putIfAbsent(id, JSONObject().put("entity", id).apply {
                            (v.opt("name") as? String)?.let { put("name", it) }
                            (v.opt("icon") as? String)?.let { put("icon", it) }
                            for (key in listOf("tap_action", "hold_action", "double_tap_action")) v.optJSONObject(key)?.let { put(key, it) }
                        })
                        listOf("cards", "sections", "entities").forEach { visit(v.opt(it), depth + 1) }
                    }
                    is JSONArray -> for (i in 0 until v.length()) visit(v.opt(i), depth + 1)
                    is String -> if (entityId(v)) found.putIfAbsent(v, JSONObject().put("entity", v))
                }
            }
            visit(view, 0)
            return found.values.toList()
        }

        fun artwork(room: JSONObject, active: Boolean, night: Boolean): String =
            (if (active) room.optString("image_on") else if (night) room.optString("image_night") else "")
                .ifEmpty { room.optString("image") }
    }
}
