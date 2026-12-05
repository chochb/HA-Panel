package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject

/** Persisted presentation, independent of dashboard credentials and Classic's theme. */
object Luxe {
    var config = LuxeConfig(); private set
    private var raw = JSONObject().put("version", 1).put("mode", "classic")
    private var app: Context? = null
    private var artwork = emptySet<String>()
    fun isArtwork(url: String) = url in artwork
    val scroll = mutableMapOf<String, Int>()
    fun init(ctx: Context) {
        app = ctx.applicationContext
        val saved = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("luxe", null)
        if (saved != null) runCatching { configure(JSONObject(saved)) }.onFailure { config = LuxeConfig() }
    }
    fun configure(value: JSONObject): Boolean {
        val parsed = LuxeConfig.parse(value)
        if (raw.toString() == value.toString()) return false
        config = parsed; raw = JSONObject(value.toString())
        artwork = buildSet {
            parsed.rooms.values.forEach { room ->
                listOf("image", "image_on", "image_night").map { room.optString(it) }.filter { it.isNotEmpty() }.forEach(::add)
                LuxeConfig.objects(room.optJSONArray("tiles")).forEach { tile ->
                    listOf("image", "image_on").map { tile.optString(it) }.filter { it.isNotEmpty() }.forEach(::add)
                }
            }
        }
        app?.getSharedPreferences("cfg", Context.MODE_PRIVATE)?.edit()?.putString("luxe", raw.toString())?.apply()
        return true
    }
    fun withMode(mode: String) = JSONObject(raw.toString()).put("mode", mode)
    fun room(act: MainActivity, view: JSONObject) = config.room(view, act.dashboardId())
}

internal fun MainActivity.applyLuxe(value: JSONObject, fromServer: Boolean = false) {
    try {
        val merged = JSONObject(value.toString())
        if (fromServer) pendingSettings().optString("luxe_mode").takeIf { it in setOf("classic", "luxe") }?.let { merged.put("mode", it) }
        if (Luxe.configure(merged)) {
            subscribeEntities()
            requestRender("luxe")
        }
    } catch (e: Exception) {
        AppLog.add("Luxe: ${e.message}")
    }
}
