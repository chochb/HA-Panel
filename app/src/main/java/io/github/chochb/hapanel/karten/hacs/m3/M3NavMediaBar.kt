package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

/**
 * Mini-Player der m3-nav-card (m3-cards 2.19, shared/nav-media-bar.ts), ohne Android (testbar): welche Player der Streifen
 * verfolgt (players, sonst alle media_player ohne exclude; Spotifys Spiegel fällt bei der automatischen Liste weg), welche
 * laufen (spielt/puffert; pausiert nur mit show_paused und höchstens paused_timeout Minuten, Standard 30; ein Fernseher mit
 * nur „on“ läuft, solange eine App außer dem Startbildschirm vorn ist), welcher gezeigt wird (von Hand gewählt, sonst der erste
 * spielende, sonst der erste), seine zwei Zeilen, der Fortschritt und die Fernbedienung eines Fernsehers.
 */
object M3NavMediaBar {
    /** Zustand eines Players; lastChanged in ms (wann er pausiert hat). */
    class St(val state: String, val attrs: JSONObject, val lastChanged: Long? = null)

    /** Was die Logik aus der Entitäten-/Geräteregistrierung braucht. */
    interface Reg {
        fun platform(id: String): String?
        fun device(id: String): String?
        fun deviceName(deviceId: String): String?
        /** Bereich der Entität, sonst ihres Geräts. */
        fun area(id: String): String?
    }

    class Config(val players: List<String>, val exclude: Set<String>, val showPaused: Boolean, val pausedTimeout: Any?,
                 val showProgress: Boolean, val swipeTracks: Boolean, val align: String, val remote: Boolean, val remotes: Map<String, String>)

    class TvApp(val id: String, val name: String, val icon: String)

    private val PLAYING = setOf("playing", "buffering")
    private val IDLE_APPS = setOf("com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher", "com.google.android.leanbacklauncher",
        "com.spocky.projengmenu", "com.google.android.apps.tv.dreamx", "com.google.android.backdrop", "com.google.android.katniss",
        "com.android.tv.settings", "com.google.android.apps.mediashell")
    private val OPAQUE_APPS = setOf("com.google.android.tv.remote.service")
    private val KNOWN_APPS = listOf(
        Triple(Regex("smarttube"), "SmartTube", "mdi:youtube"),
        Triple(Regex("^com\\.google\\.android\\.youtube"), "YouTube", "mdi:youtube"),
        Triple(Regex("^com\\.netflix\\."), "Netflix", "mdi:netflix"),
        Triple(Regex("^com\\.amazon\\.amazonvideo"), "Prime Video", "mdi:filmstrip"),
        Triple(Regex("^com\\.disney\\."), "Disney+", "mdi:filmstrip"),
        Triple(Regex("^com\\.crunchyroll\\."), "Crunchyroll", "mdi:filmstrip"),
        Triple(Regex("^com\\.spotify\\."), "Spotify", "mdi:spotify"),
        Triple(Regex("^com\\.plexapp\\."), "Plex", "mdi:plex"),
        Triple(Regex("^org\\.xbmc\\.kodi"), "Kodi", "mdi:kodi"),
        Triple(Regex("^tv\\.twitch\\."), "Twitch", "mdi:twitch"),
        Triple(Regex("^com\\.apple\\.atve\\."), "Apple TV", "mdi:apple"),
        Triple(Regex("^de\\.zdf\\."), "ZDF", "mdi:television-classic"),
        Triple(Regex("^de\\.swr\\.|ardmediathek"), "ARD", "mdi:television-classic"),
        Triple(Regex("^com\\.wbd\\.stream|^com\\.hbo\\."), "Max", "mdi:filmstrip"))
    private val PACKAGE_NOISE = setOf("com", "org", "net", "de", "tv", "android", "app", "apps", "google", "stable", "beta", "mobile", "leanback", "atv", "androidtv")
    const val DEFAULT_PAUSED_TIMEOUT = 30.0

    private fun s(v: Any?): String = if (v is String && v.trim().isNotEmpty()) v.trim() else ""

    /** media_bar: true und ein Objekt schalten ein; false, enabled: false oder nichts lassen aus. */
    fun config(raw: Any?): Config? {
        val o: JSONObject = when (raw) { true -> JSONObject(); is JSONObject -> raw; else -> return null }
        if (o.opt("enabled") == false) return null
        fun strs(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } } ?: emptyList()
        val remotes = HashMap<String, String>()
        o.optJSONObject("remotes")?.let { r -> for (k in r.keys()) (r.opt(k) as? String)?.let { remotes[k] = it } }
        return Config(strs("players").filter { it.startsWith("media_player.") }, strs("exclude").toSet(), o.opt("show_paused") != false,
            if (o.has("paused_timeout") && !o.isNull("paused_timeout")) o.opt("paused_timeout") else null,
            o.opt("show_progress") != false, o.opt("swipe_tracks") != false,
            (o.opt("align") as? String)?.takeIf { it == "left" || it == "right" } ?: "center", o.opt("remote") != false, remotes)
    }

    /** Ein Fernseher (Android TV Remote meldet die App als Paket in app_id); null für Startbildschirm & Co. und ohne Paket. */
    fun tvApp(st: St?): TvApp? {
        val id = st?.attrs?.opt("app_id") as? String ?: return null
        if (!id.contains(".") || id in IDLE_APPS) return null
        if (st.state in setOf("off", "unavailable", "unknown", "standby")) return null
        if (id in OPAQUE_APPS) return TvApp(id, s(st.attrs.opt("friendly_name")).ifEmpty { "TV" }, "mdi:television")
        KNOWN_APPS.firstOrNull { it.first.containsMatchIn(id) }?.let { return TvApp(id, it.second, it.third) }
        val reported = s(st.attrs.opt("app_name"))
        if (reported.isNotEmpty() && reported != id) return TvApp(id, reported, "mdi:television-play")
        val word = id.split(".").firstOrNull { it.isNotEmpty() && it.lowercase() !in PACKAGE_NOISE } ?: id
        return TvApp(id, word.replaceFirstChar { it.uppercaseChar() }, "mdi:television-play")
    }

    /** Die verfolgten Player: die genannten, sonst alle bekannten media_player, ohne exclude; gefundene ohne Spotifys Spiegel. */
    fun candidates(cfg: Config, known: Collection<String>, states: (String) -> St?, reg: Reg?): List<String> {
        val listed = cfg.players
        val pool = listed.ifEmpty { known.filter { it.startsWith("media_player.") && states(it) != null } }
        val out = pool.distinct().filter { it !in cfg.exclude }
        return if (listed.isNotEmpty()) out else out.filter { !spotifyMirror(it, out, states, reg) }
    }

    /** Spotifys Player: auf einem Lautsprecher der Liste derselbe ein zweites Mal, im Leerlauf ein ausgeschalteter. */
    fun spotifyMirror(id: String, list: List<String>, states: (String) -> St?, reg: Reg?): Boolean {
        val platform = reg?.platform(id)
        if (if (platform != null) platform != "spotify" else !id.startsWith("media_player.spotify")) return false
        val st = states(id)
        if (st == null || (st.state !in PLAYING && st.state != "paused")) return true
        val source = st.attrs.opt("source") as? String ?: return false
        return list.any { it != id && states(it)?.attrs?.opt("friendly_name") == source }
    }

    class PausedRule(val show: Boolean, val minutes: Double)
    fun pausedRule(cfg: Config): PausedRule {
        val raw = cfg.pausedTimeout
        val minutes = when (raw) { null -> DEFAULT_PAUSED_TIMEOUT; is Number -> raw.toDouble(); is Boolean -> if (raw) 1.0 else 0.0
            else -> raw.toString().trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: Double.NaN } }
        return PausedRule(cfg.showPaused, if (minutes.isFinite() && minutes > 0) minutes else 0.0)
    }

    /** Wann ein pausierter Player nicht mehr zählt (ms); null: für immer. */
    fun pausedUntil(st: St?, rule: PausedRule): Long? {
        if (rule.minutes == 0.0) return null
        val since = st?.lastChanged ?: return null
        return since + (rule.minutes * 60_000).toLong()
    }

    fun isRunning(id: String, states: (String) -> St?, rule: PausedRule, now: Long): Boolean {
        val st = states(id); val s = st?.state ?: ""
        if (s in PLAYING) return true
        if (s == "on") return tvApp(st) != null
        if (s != "paused" || !rule.show) return false
        val until = pausedUntil(st, rule)
        return until == null || now < until
    }

    /** Die laufenden Player, jede Gruppe einmal (ein Mitglied unter einem laufenden Gruppenkopf fällt weg). */
    fun runningPlayers(list: List<String>, states: (String) -> St?, rule: PausedRule, now: Long, reg: Reg?): List<String> {
        val running = list.filter { isRunning(it, states, rule, now) }
        return running.filter { id ->
            val group = states(id)?.attrs?.opt("group_members") as? JSONArray
            if (group != null && group.length() >= 2 && group.opt(0).let { g -> g is String && g != id && g in running }) return@filter false
            !(reg != null && (staleBesideTv(id, list, states, reg) || opaqueBesidePlaying(id, list, states, reg)))
        }
    }

    private fun opaqueBesidePlaying(id: String, list: List<String>, states: (String) -> St?, reg: Reg): Boolean {
        val app = states(id)?.attrs?.opt("app_id") as? String ?: return false
        if (app !in OPAQUE_APPS) return false
        val key = twinKey(id, reg) ?: return false
        return list.any { it != id && twinKey(it, reg) == key && (states(it)?.state ?: "") in PLAYING }
    }

    private fun staleBesideTv(id: String, list: List<String>, states: (String) -> St?, reg: Reg): Boolean {
        if ((states(id)?.state ?: "") in PLAYING) return false
        val own = states(id)?.attrs?.opt("app_id")
        if (own is String && own.contains(".")) return false
        val key = twinKey(id, reg) ?: return false
        return list.any { other ->
            if (other == id || twinKey(other, reg) != key) return@any false
            val st = states(other); val app = st?.attrs?.opt("app_id")
            st?.state == "on" && app is String && app.contains(".") && app != "com.google.android.apps.mediashell"
        }
    }

    /** Gerätename und Raum: das Einzige, was Cast- und Android-TV-Hälfte eines Fernsehers verbindet. */
    private fun twinKey(id: String, reg: Reg): String? {
        val name = reg.device(id)?.let { reg.deviceName(it) }?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return null
        return "$name|${reg.area(id) ?: ""}"
    }

    /** Der gezeigte Player: der von Hand gewählte, solange er läuft, sonst der erste spielende, sonst der erste. */
    fun player(running: List<String>, states: (String) -> St?, picked: String?): String? {
        if (picked != null && picked in running) return picked
        return running.firstOrNull { (states(it)?.state ?: "") in PLAYING } ?: running.firstOrNull()
    }

    /** Titel, dann wer spielt – die zwei Zeilen des Streifens. */
    fun text(st: St?): Pair<String, String> {
        val a = st?.attrs ?: JSONObject()
        val app = tvApp(st)
        if (app != null && s(a.opt("media_title")).isEmpty()) return app.name to ""
        val title = s(a.opt("media_title")).ifEmpty { s(a.opt("app_name")) }.ifEmpty { s(a.opt("friendly_name")) }
        val sub = s(a.opt("media_artist")).ifEmpty { s(a.opt("media_album_artist")) }.ifEmpty { s(a.opt("media_series_title")) }
            .ifEmpty { s(a.opt("media_album_name")) }.ifEmpty { if (s(a.opt("media_title")).isNotEmpty()) s(a.opt("app_name")) else "" }
        return title to sub
    }

    private fun num(v: Any?): Double = when (v) { is Number -> v.toDouble(); is String -> v.trim().toDoubleOrNull() ?: Double.NaN; else -> Double.NaN }

    /** Fortschritt 0…1, null ohne Angabe (Radio, TV-App); läuft beim Spielen mit der Uhr weiter. */
    fun progress(st: St?, now: Long): Double? {
        val a = st?.attrs ?: return null
        val duration = num(a.opt("media_duration")); val position = num(a.opt("media_position"))
        if (!duration.isFinite() || duration <= 0 || !position.isFinite()) return null
        var at = position
        if (st.state == "playing") HaTime.parseMs(a.opt("media_position_updated_at") as? String)?.let { at += maxOf(0.0, (now - it) / 1000.0) }
        return (at / duration).coerceIn(0.0, 1.0)
    }

    /**
     * Die Fernbedienung eines Fernsehers: ein Eintrag in remotes, sonst ein remote.* am eigenen Gerät, sonst an einem Gerät
     * gleichen Namens im selben Raum (Google TV: Cast und Android TV Remote). Mehr als eine: keine.
     */
    fun remote(cfg: Config, player: String, known: Collection<String>, reg: Reg): String? {
        if (!cfg.remote) return null
        cfg.remotes[player]?.takeIf { it.startsWith("remote.") }?.let { return it }
        val remotes = known.filter { it.startsWith("remote.") }.distinct()
        val deviceId = reg.device(player) ?: return null
        val own = remotes.filter { reg.device(it) == deviceId }
        if (own.isNotEmpty()) return if (own.size == 1) own[0] else null
        val name = reg.deviceName(deviceId)?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return null
        val area = reg.area(player)
        val twins = remotes.filter { id ->
            val dev = reg.device(id)
            if ((dev?.let { reg.deviceName(it) } ?: "").trim().lowercase() != name) return@filter false
            val other = reg.area(id)
            area == null || other == null || other == area
        }
        return if (twins.size == 1) twins[0] else null
    }
}
