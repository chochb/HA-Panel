package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * ab 3.3.6b1: Tippen auf Musik bzw. Wetter im Bildschirmschoner (Medien-/Wetterzeile) öffnet je Art nach Einstellung
 * (Integration › Bildschirmschoner-Karte, Prefs „<art>_tap“, „<art>_card“, „<art>_path“):
 *  - card: Karte als Pop-up – erste Karte des gewählten Typs im aktuellen Dashboard (sonst nur Typ), mit der
 *    angetippten Entität. HOMEii Music Flow wie bis 3.3.5 über [HomeiiOpen] (Engine-Probe, Player-Vorwahl).
 *    Kennt die App die Karte nicht oder kann sie nicht dargestellt werden: Mehr-Infos.
 *  - page: Seite des Dashboards (Pfad wie navigation_path), Entität egal.
 *  - more_info: Mehr-Infos.
 * Live-Badges/-Aktivitäten nutzen das nicht: sie öffnen die mit der Mitteilung gesendete Karte, sonst Mehr-Infos.
 * Musik: „homeii“ (Einstellung bis 3.3.5) = card mit HOMEii. Standard Musik = HOMEii, Wetter = Mehr-Infos.
 * ab 3.4.7b5: Art „timer“ – Tippen auf die Live-Aktivität/das Badge eines Timers mit Timer-Liste ([openTimer]):
 * live (Standard) = Tasten wie bisher, card (Standard timer-list), page, more_info = Timer-Liste.
 */
object TapOpen {
    val MODES = listOf("card", "page", "more_info", "homeii", "live")

    /** Art der Entität: music (media_player), weather (weather), sonst null (immer Mehr-Infos). */
    fun kind(id: String): String? = when {
        id.startsWith("media_player.") -> "music"
        id.startsWith("weather.") -> "weather"
        else -> null
    }

    /** Wirksame Einstellung (Modus, Kartentyp, Pfad) aus den Prefs-Werten; unbekannt = Standard der Art. */
    internal fun resolve(kind: String, tap: String?, card: String?, path: String?): Triple<String, String, String> {
        val p = path?.trim().orEmpty()
        val c = card?.trim().orEmpty()
        return when {
            kind == "timer" && (tap == null || tap !in MODES || tap == "homeii") -> Triple("live", c, p)
            tap == "live" -> if (kind == "timer") Triple("live", c, p) else resolve(kind, null, c, p)
            tap == "homeii" || (kind == "music" && tap !in MODES) -> Triple("card", HomeiiOpen.TYPE, p)
            tap == "card" -> Triple("card", c.ifEmpty { if (kind == "music") HomeiiOpen.TYPE else if (kind == "timer") TIMER_CARD else "" }, p)
            tap == "page" || tap == "more_info" -> Triple(tap, c, p)
            else -> Triple("more_info", c, p)
        }
    }

    fun setting(a: MainActivity, kind: String): Triple<String, String, String> =
        resolve(kind, a.prefs.getString("${kind}_tap", null), a.prefs.getString("${kind}_card", ""), a.prefs.getString("${kind}_path", ""))

    /** Wert für die Integration: Musik mit HOMEii weiter als „homeii“ (versteht auch Integration 3.1.4). */
    fun report(a: MainActivity, kind: String): JSONObject {
        val (m, c, p) = setting(a, kind)
        val tap = if (kind == "music" && m == "card" && c == HomeiiOpen.TYPE) "homeii" else m
        return JSONObject().put("tap", tap).put("card", if (m == "card" && tap != "homeii") c else "").put("path", p)
    }

    /** Übernimmt das Tippen auf [id]? false = nicht zuständig (andere Art, Mehr-Infos gewählt, Seite ohne Pfad). */
    fun open(a: MainActivity, id: String): Boolean {
        val kind = kind(id) ?: return false
        if (!a.panelReady) return false
        val (mode, type, path) = setting(a, kind)
        return when (mode) {
            "page" -> path.takeIf { it.isNotEmpty() }?.let { a.navigate(it); AppLog.add("Tippen: $id → Seite $it"); true } ?: false
            "card" -> when {
                type.isEmpty() -> false
                type == HomeiiOpen.TYPE -> { HomeiiOpen.popup(a, id); true }
                else -> { popup(a, id, type); true }
            }
            else -> false
        }
    }

    const val TIMER_CARD = "timer-list"

    /** ab 3.4.7b5: Tippen auf einen Timer mit Timer-Liste [entity]. false = Tasten zeigen (Standard, wie bisher). */
    fun openTimer(a: MainActivity, entity: String): Boolean {
        if (!entity.startsWith("timer_list.") || !a.panelReady) return false
        val (mode, type, path) = setting(a, "timer")
        return when (mode) {
            "page" -> path.takeIf { it.isNotEmpty() }?.let { a.navigate(it); AppLog.add("Tippen: Timer → Seite $it"); true } ?: false
            "card" -> { popup(a, entity, type.ifEmpty { TIMER_CARD }); true }
            "more_info" -> { MoreInfo.show(a.panel, entity); true }
            else -> false
        }
    }

    private fun popup(a: MainActivity, id: String, type: String) {
        if (CardRegistry.of(type) == null) { AppLog.add("Tippen: Karte $type kennt die App nicht → Mehr-Infos"); MoreInfo.show(a.panel, id); return }
        val cfg = cardConfig(findCard(a.config, type, id.substringBefore('.') + "."), type, id)
        runCatching { M3CardPopup.show(a.panel, JSONObject(), Ha.friendly(a.panel.state(id), id), null, cfg, style = PopupStyle.of(cfg)) }
            .onFailure { AppLog.add("Tippen: Karte $type nicht darstellbar (${it.message}) → Mehr-Infos"); MoreInfo.show(a.panel, id) }
    }

    /** Kopie der Dashboard-Karte (oder nur Typ) mit der angetippten Entität. */
    internal fun cardConfig(base: JSONObject?, type: String, id: String): JSONObject {
        val c = base?.let { JSONObject(it.toString()) } ?: JSONObject()
        c.put("type", type)
        c.put("entity", id)
        c.remove("view_layout"); c.remove("grid_options"); c.remove("visibility")
        return c
    }

    /** Erste Karte vom Typ [type] im Dashboard, bevorzugt eine mit Entität der Domäne [prefix]; null = keine. */
    internal fun findCard(cfg: Any?, type: String, prefix: String): JSONObject? {
        val all = ArrayList<JSONObject>()
        collect(cfg, type, all)
        return all.firstOrNull { it.optString("entity").startsWith(prefix) } ?: all.firstOrNull()
    }

    private fun collect(cfg: Any?, type: String, out: MutableList<JSONObject>) {
        when (cfg) {
            is JSONObject -> {
                if (cfg.optString("type") == type) out.add(cfg)
                val keys = cfg.keys()
                while (keys.hasNext()) collect(cfg.opt(keys.next()), type, out)
            }
            is JSONArray -> for (i in 0 until cfg.length()) collect(cfg.opt(i), type, out)
        }
    }
}
