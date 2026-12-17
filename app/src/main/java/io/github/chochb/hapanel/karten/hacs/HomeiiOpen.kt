package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * ab 3.3.5b2: Tippen auf Musik (Live-Badge/-Aktivität mit media_player, Medienzeile im Bildschirmschoner) öffnet nach
 * Einstellung „Tippen auf Musik“ (Integration › Live-Badges, Prefs „music_tap“/„music_path“):
 *  - homeii (Standard): HOMEii Music Flow als Pop-up, Konfiguration von der ersten HOMEii-Karte des Dashboards
 *    (gleiche card_id/Engine-Instanz/Profil → gleiche Radio-Schnellwahl, shortcut_scope), der angetippte Player vorgewählt.
 *    Ohne HOMEii Flow Engine (homeii_flow/players/get schlägt fehl) wie bisher Mehr-Infos.
 *  - page: Seite des Dashboards (Pfad wie navigation_path), Player egal.
 *  - more_info: Mehr-Infos wie bis 3.3.5b1.
 */
object HomeiiOpen {
    const val TYPE = "custom:homeii-music-flow"
    val MODES = listOf("homeii", "page", "more_info")

    fun mode(a: MainActivity): String = a.prefs.getString("music_tap", "homeii")?.takeIf { it in MODES } ?: "homeii"
    fun path(a: MainActivity): String = a.prefs.getString("music_path", "") ?: ""

    /** Übernimmt das Tippen auf [id]? false = nicht zuständig (kein media_player, Mehr-Infos gewählt, Seite ohne Pfad). */
    fun open(a: MainActivity, id: String): Boolean {
        if (!id.startsWith("media_player.") || !a.panelReady) return false
        return when (mode(a)) {
            "page" -> path(a).trim().takeIf { it.isNotEmpty() }?.let { p -> a.navigate(p); AppLog.add("Musik: $id → Seite $p"); true } ?: false
            "homeii" -> { popup(a, id); true }
            else -> false
        }
    }

    private fun popup(a: MainActivity, id: String) {
        val base = findCard(a.config) ?: JSONObject().put("type", TYPE)
        val c = a.client
        if (c == null) { MoreInfo.show(a.panel, id); return }
        // Engine da? Sonst Mehr-Infos (die Karte selbst zeigte nur ihre Fehlermeldung)
        val probe = JSONObject().put("type", "homeii_flow/players/get")
        base.optString("card_id").takeIf { it.isNotEmpty() }?.let { probe.put("card_id", it) }
        base.optString("homeii_engine_instance_id").takeIf { it.isNotEmpty() }?.let { probe.put("instance_id", it) }
        base.optString("homeii_engine_profile_id").takeIf { it.isNotEmpty() }?.let { probe.put("profile_id", it) }
        val rid = c.request(probe) { ok, r ->
            val engine = ok && r.optBoolean("success", true) && r.optJSONObject("result") != null
            a.runOnUiThread {
                if (!engine) { AppLog.add("Musik: HOMEii Flow Engine nicht erreichbar → Mehr-Infos"); MoreInfo.show(a.panel, id); return@runOnUiThread }
                val pid = enginePlayer(id, HomeiiFlow.parsePlayers(r.optJSONObject("result")).map { it.id }) { Registry.area(it) }
                runCatching { M3CardPopup.show(a.panel, JSONObject(), null, "fullscreen", popupConfig(base, pid, a)) }
                    .onFailure { AppLog.add("Musik: HOMEii-Pop-up nicht darstellbar (${it.message})"); MoreInfo.show(a.panel, id) }
            }
        }
        if (rid < 0) MoreInfo.show(a.panel, id)
    }

    /**
     * Player der Engine zum angetippten Mediaplayer: derselbe, sonst (z. B. HomePod direkt statt über Music Assistant)
     * der erste Engine-Player im selben Bereich, sonst der angetippte (die Karte wählt dann ihren Vorgabe-Player).
     */
    internal fun enginePlayer(id: String, players: List<String>, area: (String) -> String?): String {
        if (id in players) return id
        val ar = area(id) ?: return id
        return players.firstOrNull { area(it) == ar } ?: id
    }

    /** Kopie der Dashboard-Karte mit vorgewähltem Player; Höhe passend zum Vollbild-Pop-up (Kopfzeile abgezogen). */
    internal fun popupConfig(base: JSONObject, id: String, a: MainActivity?): JSONObject {
        val c = JSONObject(base.toString())
        c.put("type", TYPE)
        c.put("pinned_player_master", id)
        // Player nur aus angehefteten Playern? Dann den angetippten dazunehmen, sonst fiele die Vorwahl weg
        if (c.optBoolean("pinned_players_exclusive")) {
            val l = c.optJSONArray("pinned_player_entities") ?: JSONArray().also { c.put("pinned_player_entities", it) }
            if ((0 until l.length()).none { l.optString(it) == id }) l.put(id)
        }
        c.optJSONArray("excluded_player_entities")?.let { ex ->
            c.put("excluded_player_entities", JSONArray((0 until ex.length()).map { ex.optString(it) }.filter { it != id }))
        }
        if (a != null) {
            val dm = a.resources.displayMetrics
            c.put("height", ((dm.heightPixels / dm.density) - 72).toInt().coerceIn(280, 1800))
        }
        return c
    }

    /** Erste HOMEii-Karte im Dashboard (Ansichten, Sections, Stapel, Pop-ups), null = keine. */
    internal fun findCard(cfg: Any?): JSONObject? {
        when (cfg) {
            is JSONObject -> {
                if (cfg.optString("type") == TYPE) return cfg
                val keys = cfg.keys()
                while (keys.hasNext()) findCard(cfg.opt(keys.next()))?.let { return it }
            }
            is JSONArray -> for (i in 0 until cfg.length()) findCard(cfg.opt(i))?.let { return it }
        }
        return null
    }
}
