package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/**
 * Reine Logik der HOMEii Music Flow Karte (custom:homeii-music-flow, r11a/homeii-music-flow 6.x), ohne Android,
 * getestet in HomeiiFlowTest. Die Karte braucht wie das Original die Integration HOMEii Flow Engine (homeii_flow):
 * Player, Warteschlange und Befehle kommen über deren WebSocket-API `homeii_flow/…`.
 */
object HomeiiFlow {
    const val DEFAULT_HEIGHT_DP = 640

    class Player(
        val id: String, val name: String, val state: String, val available: Boolean, val powered: Boolean,
        val maId: String, val type: String, val art: String?, val title: String, val artist: String, val album: String,
        val duration: Double, val volume: Double, val muted: Boolean, val groupMembers: List<String>,
        val canGroupWith: List<String>, val features: Set<String>, val sourceName: String?, val queueActive: Boolean,
    ) {
        val playing get() = state == "playing"
        val active get() = state == "playing" || state == "paused" || state == "buffering"
        /** Anführer einer dynamischen Gruppe: mehr als nur er selbst in group_members, Typ nicht „group“ (feste Gruppe). */
        val leader get() = groupMembers.size > 1 && groupMembers.firstOrNull() == id
    }

    private fun str(o: JSONObject?, k: String): String = o?.optString(k)?.takeIf { !o.isNull(k) && it != "null" }.orEmpty()

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotEmpty() && s != "null" } }

    /** Antwort von homeii_flow/players/get (result.players). */
    fun parsePlayers(result: JSONObject?): List<Player> {
        val a = result?.optJSONArray("players") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = str(o, "entity_id").takeIf { it.startsWith("media_player.") } ?: return@mapNotNull null
            val attrs = o.optJSONObject("attributes")
            val name = str(o, "friendly_name").ifEmpty { str(attrs, "friendly_name") }.ifEmpty { id.substringAfter('.') }
            val active = str(o, "active_source")
            val src = o.optJSONArray("source_list")?.let { l ->
                (0 until l.length()).mapNotNull { l.optJSONObject(it) }.firstOrNull { str(it, "id") == active }?.let { str(it, "name") }
            }?.takeIf { it.isNotEmpty() && it != "Music Assistant Queue" }
            Player(
                id = id, name = name, state = str(o, "state").ifEmpty { "unknown" }, available = o.optBoolean("available", true),
                powered = o.optBoolean("powered", true), maId = str(o, "mass_player_id").ifEmpty { str(o, "raw_player_id") },
                type = str(o, "mass_player_type"),
                art = str(o, "homeii_artwork_url").ifEmpty { str(o, "media_image_url") }.ifEmpty { str(o, "entity_picture") }.ifEmpty { null },
                title = str(o, "media_title"), artist = str(o, "media_artist"), album = str(o, "media_album_name"),
                duration = o.optDouble("media_duration", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                volume = o.optDouble("volume_level", 0.0).takeIf { !it.isNaN() } ?: 0.0, muted = o.optBoolean("is_volume_muted"),
                groupMembers = strings(o.optJSONArray("group_members")), canGroupWith = strings(o.optJSONArray("can_group_with")),
                features = strings(o.optJSONArray("supported_features")).toSet(), sourceName = src, queueActive = o.optBoolean("queue_active"),
            )
        }
    }

    private fun list(card: JSONObject, k: String): List<String> = when (val v = card.opt(k)) {
        is JSONArray -> strings(v)
        is String -> v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    /** Player-Liste nach Kartenoptionen: excluded_player_entities, pinned_players_exclusive, player_order_entities/_N. */
    fun ordered(players: List<Player>, card: JSONObject): List<Player> {
        val excluded = list(card, "excluded_player_entities").toSet()
        val pinned = (list(card, "pinned_player_entities") + listOf(card.optString("pinned_player_entity"))).filter { it.startsWith("media_player.") }.distinct()
        var l = players.filter { it.id !in excluded }
        if (card.optBoolean("pinned_players_exclusive") && pinned.isNotEmpty()) l = l.filter { it.id in pinned }
        val order = (list(card, "player_order_entities") + (1..20).map { card.optString("player_order_entity_$it") }).filter { it.isNotEmpty() }.distinct()
        val mode = card.optString("player_sort_mode", "default")
        return when {
            order.isNotEmpty() && mode != "alphabetical" -> l.sortedBy { p -> order.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
            mode == "alphabetical" || mode == "name" -> l.sortedBy { it.name.lowercase() }
            mode == "active" || mode == "playing" -> l.sortedBy { if (it.playing) 0 else if (it.active) 1 else 2 }
            else -> l
        }
    }

    /** Vorgabe-Player: pinned_player_master/entity, sonst entity (wenn vorhanden), sonst erster spielende, sonst erster verfügbare. */
    fun pickDefault(players: List<Player>, card: JSONObject): String? {
        if (players.isEmpty()) return null
        val ids = players.map { it.id }.toSet()
        listOf(card.optString("pinned_player_master"), card.optString("pinned_player_entity"), card.optString("entity"))
            .firstOrNull { it in ids }?.let { return it }
        return (players.firstOrNull { it.playing } ?: players.firstOrNull { it.active } ?: players.firstOrNull { it.available } ?: players.first()).id
    }

    class QItem(val id: String, val title: String, val artist: String, val album: String, val image: String?, val uri: String, val duration: Double, val favorite: Boolean)

    class Queue(val queueId: String, val items: List<QItem>, val currentIndex: Int, val current: QItem?, val shuffle: Boolean, val repeat: String, val total: Int)

    private fun qitem(o: JSONObject?): QItem? {
        if (o == null) return null
        val id = str(o, "queue_item_id").ifEmpty { return null }
        val mi = o.optJSONObject("media_item")
        val sm = o.optJSONObject("streamdetails")?.optJSONObject("stream_metadata")
        // Radio: laufender Titel aus den Stream-Metadaten, Sendername als Album
        val radio = str(o, "media_type") == "radio" || str(mi, "media_type") == "radio"
        val title = if (radio && str(sm, "title").isNotEmpty()) str(sm, "title") else str(o, "title").ifEmpty { str(o, "name") }
        val artist = if (radio && str(sm, "artist").isNotEmpty()) str(sm, "artist") else str(o, "artist")
        val album = if (radio) str(o, "name") else str(o, "album_name")
        val img = str(o, "homeii_artwork_url").ifEmpty { str(o, "image_url") }.ifEmpty { str(o, "image") }.ifEmpty { null }
        return QItem(id, title.ifEmpty { str(o, "name") }, artist, album, img, str(o, "uri").ifEmpty { str(mi, "uri") },
            o.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0, o.optBoolean("favorite") || mi?.optBoolean("favorite") == true)
    }

    /** Antwort von homeii_flow/queue/get (result.normalized). */
    fun parseQueue(result: JSONObject?): Queue? {
        val n = result?.optJSONObject("normalized") ?: return null
        val a = n.optJSONArray("items") ?: JSONArray()
        val items = (0 until a.length()).mapNotNull { qitem(a.optJSONObject(it)) }
        val cur = qitem(n.optJSONObject("current_item"))
        val idx = cur?.let { c -> items.indexOfFirst { it.id == c.id } } ?: -1
        return Queue(str(n, "queue_id").ifEmpty { str(n, "active_queue") }, items, idx, cur, n.optBoolean("shuffle_enabled"),
            str(n, "repeat_mode").ifEmpty { "off" }, n.optInt("items_count", items.size))
    }

    // ---------------- Bibliothek / Suche (Welle 2) ----------------

    /** Medienobjekt aus library/get, search/get oder ma/command (Detail-Listen). */
    class MItem(val id: String, val provider: String, val name: String, val sub: String, val uri: String, val type: String,
                val image: String?, val favorite: Boolean, val duration: Double, val disc: Int, val track: Int)

    /** Reiter der Bibliothek (media_type wie Music Assistant), Standard-Reihenfolge des Originals. */
    val LIB_TABS = listOf("playlist", "artist", "album", "track", "radio", "podcast")

    /** mobile_library_tabs (library_playlists …) → Reiter + ob „Favoriten“ (library_liked) angeboten wird. */
    fun libTabs(card: JSONObject): Pair<List<String>, Boolean> {
        val raw = list(card, "mobile_library_tabs")
        if (raw.isEmpty()) return LIB_TABS to true
        val tabs = raw.mapNotNull { s ->
            when (s.removePrefix("library_")) {
                "playlists" -> "playlist"; "artists" -> "artist"; "albums" -> "album"; "tracks" -> "track"
                "radio" -> "radio"; "podcasts" -> "podcast"; "audiobooks" -> "audiobook"; else -> null
            }
        }.distinct()
        return tabs.ifEmpty { LIB_TABS } to ("library_liked" in raw)
    }

    /** Reihenfolge der Suchgruppen. */
    val SEARCH_GROUPS = listOf("tracks", "artists", "albums", "playlists", "radio", "podcasts", "audiobooks")

    fun mitem(o: JSONObject?): MItem? {
        if (o == null) return null
        val uri = str(o, "uri").ifEmpty { return null }
        val type = str(o, "media_type").ifEmpty { uri.substringAfter("://").substringBefore('/') }
        val md = o.optJSONObject("metadata")
        val img = str(md, "homeii_artwork_url").ifEmpty { str(o, "homeii_artwork_url") }.ifEmpty { str(o, "image") }
            .ifEmpty { md?.optJSONArray("images")?.optJSONObject(0)?.let { str(it, "homeii_artwork_url") }.orEmpty() }.ifEmpty { null }
        val artists = o.optJSONArray("artists")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { x -> str(x, "name") } } }
            .orEmpty().filter { it.isNotEmpty() }
        val sub = when (type) {
            "track" -> (artists + listOfNotNull(o.optJSONObject("album")?.let { str(it, "name") }?.takeIf { it.isNotEmpty() })).joinToString(" · ")
            "album" -> (artists + listOfNotNull(o.optInt("year", 0).takeIf { it > 0 }?.toString())).joinToString(" · ")
            "playlist" -> str(o, "owner")
            "podcast", "audiobook" -> str(o, "publisher").ifEmpty { artists.joinToString(", ") }
            else -> artists.joinToString(", ")
        }
        val name = str(o, "name") + str(o, "version").takeIf { it.isNotEmpty() && type == "album" }?.let { " ($it)" }.orEmpty()
        return MItem(str(o, "item_id"), str(o, "provider"), name, sub, uri, type, img, o.optBoolean("favorite"),
            o.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0, o.optInt("disc_number", 0), o.optInt("track_number", 0))
    }

    fun mitems(a: JSONArray?): List<MItem> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { mitem(a.optJSONObject(it)) }

    /** library/get → items. */
    fun parseLibrary(result: JSONObject?): List<MItem> = mitems(result?.optJSONArray("items"))

    /** search/get → Gruppen in fester Reihenfolge (leere weg). */
    fun parseSearch(result: JSONObject?): List<Pair<String, List<MItem>>> {
        val g = result?.optJSONObject("groups") ?: result?.optJSONObject("data") ?: return emptyList()
        return SEARCH_GROUPS.mapNotNull { k -> mitems(g.optJSONArray(k)).takeIf { it.isNotEmpty() }?.let { k to it } }
    }

    /** ma/command-Antwort (data = Liste); Titel eines Albums nach CD/Titelnummer. */
    fun parseDetail(result: JSONObject?, sortTracks: Boolean): List<MItem> {
        val l = mitems(result?.optJSONArray("data") ?: result?.optJSONArray("result"))
        if (!sortTracks) return l
        // MA liefert Titel teils doppelt (disc 0 = Bibliothekseintrag, disc 1 = Anbieter): CD 0 zählt als 1, Doppelte weg
        return l.sortedWith(compareBy({ it.disc.coerceAtLeast(1) }, { it.track }, { -it.disc }))
            .distinctBy { Triple(it.disc.coerceAtLeast(1), it.track, it.name.lowercase()) }
    }

    /** Befehl für die Detailliste eines Eintrags (null = direkt abspielen). */
    fun detailCommand(m: MItem): String? = when (m.type) {
        "album" -> "music/albums/album_tracks"
        "playlist" -> "music/playlists/playlist_tracks"
        "artist" -> "music/artists/artist_albums"
        else -> null
    }

    /** Wiederholen wie das Original: off → all → one → off. */
    fun nextRepeat(r: String): String = when (r) { "off" -> "all"; "all" -> "one"; else -> "off" }

    fun repeatIcon(r: String): String = when (r) { "all" -> "mdi:repeat"; "one" -> "mdi:repeat-once"; else -> "mdi:repeat-off" }

    /** Zeit m:ss, ab 1 h h:mm:ss wie das Original (91:12 bei Filmen = mm:ss über 60 min). */
    fun time(sec: Double): String {
        val s = sec.coerceAtLeast(0.0).toLong()
        return "%d:%02d".format(s / 60, s % 60)
    }

    /** Aktuelle Position aus media_position + media_position_updated_at (laufend nur bei „playing“). */
    fun position(pos: Double, updatedAtMs: Long, playing: Boolean, now: Long, duration: Double): Double {
        val p = if (playing && updatedAtMs > 0) pos + (now - updatedAtMs) / 1000.0 else pos
        return if (duration > 0) p.coerceIn(0.0, duration) else p.coerceAtLeast(0.0)
    }

    /** Aktionen im Fächer ohne mobile_quick_actions (Welle 1). */
    val ACTIONS = listOf("shuffle", "repeat", "like", "queue", "players", "group", "transfer")

    /** Schnellaktionen, die die App kennt (ab 3.3.4b5 auch Timer, Liedtexte, Queue Flow, Track-Radio, Verlauf). */
    val QUICK = setOf("shuffle", "repeat", "like", "queue", "players", "group", "transfer", "timer", "lyrics", "queue_flow", "radio", "history")

    /**
     * Fächer-Aktionen nach mobile_quick_actions (bzw. mobile_quick_action_1…10) in deren Reihenfolge; Zufall und
     * Wiederholen hängen hinten an, wenn sie fehlen. Unbekannte Einträge fallen weg, ohne Liste gilt [ACTIONS].
     */
    fun actions(card: JSONObject): List<String> {
        val raw = list(card, "mobile_quick_actions").ifEmpty { (1..10).map { card.optString("mobile_quick_action_$it") }.filter { it.isNotEmpty() } }
        val l = raw.filter { it in QUICK }.distinct()
        if (l.isEmpty()) return ACTIONS
        return l + listOf("shuffle", "repeat").filter { it !in l }
    }

    // ---------------- Schlaf-Timer ----------------

    /** Minuten der Timer-Auswahl wie im Original. */
    val TIMER_MINUTES = listOf(15, 30, 45, 60, 90)

    /** Radio-Schnellwahl: höchstens 5 Sender mit URI und Namen (wie das Original). */
    const val RADIO_SHORTCUTS = 5

    fun radioShortcuts(items: List<MItem>): List<MItem> =
        items.filter { it.uri.isNotEmpty() && it.name.isNotEmpty() }.take(RADIO_SHORTCUTS)

    /** Angeheftete Sender je Display (SharedPreferences, je card_id) – wie homeii_radio_shortcuts im Browser. */
    fun pinsFromJson(s: String?): List<MItem> = try {
        val a = JSONArray(s ?: "[]")
        radioShortcuts((0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            MItem("", "", str(o, "name"), "", str(o, "uri"), "radio", str(o, "image").ifEmpty { null }, false, 0.0, 0, 0) })
    } catch (e: Exception) { emptyList() }

    fun pinsToJson(l: List<MItem>): String = JSONArray().apply {
        l.forEach { m -> put(JSONObject().put("uri", m.uri).put("name", m.name).apply { m.image?.let { put("image", it) } }) }
    }.toString()

    /** Anheften/Lösen: vorhandener Sender (gleiche URI) fliegt raus, neuer kommt hinten dran; null = schon 5 angeheftet. */
    fun togglePin(pins: List<MItem>, m: MItem): List<MItem>? = when {
        pins.any { it.uri == m.uri } -> pins.filter { it.uri != m.uri }
        pins.size >= RADIO_SHORTCUTS -> null
        else -> pins + MItem("", "", m.name, "", m.uri, "radio", m.image, false, 0.0, 0, 0)
    }

    // ---------------- Quick play (ab 3.3.6b3, r11a/homeii-music-flow#115) ----------------

    /** Anheftbare Medienarten und Höchstzahl wie quick-picks.js im Original (homeii_quick_picks). */
    val PICK_TYPES = setOf("playlist", "album", "artist", "radio", "track")
    const val QUICK_PICKS = 5
    private val SIGNED = Regex("[?&](?:authSig|token|access_token)=", RegexOption.IGNORE_CASE)

    fun canPick(m: MItem): Boolean = m.uri.isNotEmpty() && m.type in PICK_TYPES

    /** Pins aus dem Display-Speicher oder aus shortcuts/get „picks“ ({uri, media_type, name, image}). */
    fun picksFromJson(s: String?): List<MItem> = try {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            val uri = str(o, "uri")
            MItem("", "", str(o, "name").ifEmpty { uri }, "", uri, str(o, "media_type"), str(o, "image").ifEmpty { null }, false, 0.0, 0, 0)
        }.filter { canPick(it) }.take(QUICK_PICKS)
    } catch (e: Exception) { emptyList() }

    /** Wie das Original: uri, media_type, name, image (ohne signierte Bild-URLs). */
    fun picksToJson(l: List<MItem>): String = JSONArray().apply {
        l.forEach { m -> put(JSONObject().put("uri", m.uri).put("media_type", m.type).put("name", m.name.ifEmpty { m.uri })
            .put("image", m.image?.takeIf { !SIGNED.containsMatchIn(it) } ?: "")) }
    }.toString()

    /** Anheften/Lösen: vorhandene URI fliegt raus, neuer Eintrag kommt nach vorn; null = schon 5 angeheftet oder nicht anheftbar. */
    fun togglePick(pins: List<MItem>, m: MItem): List<MItem>? = when {
        !canPick(m) -> null
        pins.any { it.uri == m.uri } -> pins.filter { it.uri != m.uri }
        pins.size >= QUICK_PICKS -> null
        else -> listOf(MItem("", "", m.name.ifEmpty { m.uri }, "", m.uri, m.type, m.image, false, 0.0, 0, 0)) + pins
    }

    /** Fächer „Quick play“: erst die Pins, dann angeheftete Sender, dann zuletzt Gespieltes – ohne Doppel, höchstens 5. */
    fun quickPicks(pins: List<MItem>, radios: List<MItem>, recent: List<MItem>): List<Pair<MItem, Boolean>> {
        val out = ArrayList<Pair<MItem, Boolean>>(); val seen = HashSet<String>()
        for (m in pins + radios.map { MItem(it.id, it.provider, it.name, it.sub, it.uri, "radio", it.image, false, 0.0, 0, 0) } + recent) {
            if (m.name.isEmpty() || !canPick(m) || !seen.add(m.uri)) continue
            out += m to pins.any { it.uri == m.uri }
            if (out.size == QUICK_PICKS) break
        }
        return out
    }

    /** Fähigkeit aus get_context: capabilities als Liste oder Objekt (normalizeHomeiiEngineCapabilities). */
    fun hasCapability(ctx: JSONObject?, cap: String): Boolean {
        val src = ctx?.opt("capabilities") ?: ctx?.optJSONObject("data")?.opt("capabilities") ?: return false
        return when (src) {
            is JSONArray -> (0 until src.length()).any { src.optString(it) == cap }
            is JSONObject -> src.optBoolean(cap, false)
            else -> false
        }
    }

    /** Laufender Music-Assistant-Schlaf-Timer aus timers/get: (aktiv, Ende in ms oder null, Modus). */
    class Sleep(val enabled: Boolean, val endsAt: Long?, val mode: String)

    fun parseSleep(result: JSONObject?, player: String?): Sleep {
        val n = result?.optJSONObject("native_timer")
            ?: result?.optJSONArray("timers")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { str(it, "player") == player } }
            ?: return Sleep(false, null, "duration")
        val ends = str(n, "ends_at").takeIf { it.isNotEmpty() }?.let { iso(it) }
        return Sleep(n.optBoolean("enabled", ends != null), ends, str(n, "mode").ifEmpty { "duration" })
    }

    /** ISO-Zeit mit Zone (2026-12-16T12:00:00.123+00:00) in ms. */
    fun iso(s: String): Long? = try {
        java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()
    } catch (e: Exception) { null }

    /** Restzeit h:mm:ss bzw. m:ss. */
    fun left(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    // ---------------- Liedtexte ----------------

    /** Liedtext: synchron (Zeit in s → Zeile) oder nur Text. */
    class Lyrics(val lines: List<Pair<Double, String>>, val plain: String) {
        val synced get() = lines.isNotEmpty()
        val empty get() = lines.isEmpty() && plain.isBlank()
    }

    private val LRC_TAG = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)]""")

    /** LRC ([mm:ss.xx]Zeile, auch mehrere Zeitmarken je Zeile) → nach Zeit sortiert; Metazeilen ([ar:…]) fallen weg. */
    fun parseLrc(lrc: String?): List<Pair<Double, String>> {
        if (lrc.isNullOrBlank()) return emptyList()
        val out = ArrayList<Pair<Double, String>>()
        for (line in lrc.lines()) {
            val tags = LRC_TAG.findAll(line).toList()
            if (tags.isEmpty()) continue
            val text = line.substring(tags.last().range.last + 1).trim()
            for (t in tags) {
                val sec = t.groupValues[2].replace(':', '.').toDoubleOrNull() ?: continue
                out += (t.groupValues[1].toInt() * 60 + sec) to text
            }
        }
        return out.sortedBy { it.first }
    }

    fun lyrics(lrc: String?, plain: String?): Lyrics? {
        val l = parseLrc(lrc)
        val p = plain?.takeIf { it.isNotBlank() && it != "null" } ?: l.joinToString("\n") { it.second }
        return Lyrics(l, p).takeIf { !it.empty }
    }

    /** Liedtext aus einem MA-Medienobjekt (metadata.lrc_lyrics / metadata.lyrics). */
    fun lyricsFromItem(item: JSONObject?): Lyrics? {
        val md = item?.optJSONObject("metadata") ?: return null
        return lyrics(str(md, "lrc_lyrics"), str(md, "lyrics"))
    }

    /** metadata/get_track_lyrics → data [lyrics, lrc] oder Text. */
    fun lyricsFromMa(result: JSONObject?): Lyrics? {
        val d = result?.opt("data") ?: result?.opt("result")
        return when (d) {
            is JSONArray -> lyrics(d.optString(1).takeIf { !d.isNull(1) }, d.optString(0).takeIf { !d.isNull(0) })
            is String -> lyrics(d.takeIf { it.contains('[') }, d)
            else -> null
        }
    }

    /** lrclib.net /api/get (Objekt) oder /api/search (Liste, erster mit synchronem Text bevorzugt). */
    fun lyricsFromLrclib(body: String?): Lyrics? {
        val b = body?.trim().orEmpty()
        val o = when {
            b.startsWith("[") -> JSONArray(b).let { a ->
                val l = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                l.firstOrNull { str(it, "syncedLyrics").isNotEmpty() } ?: l.firstOrNull { str(it, "plainLyrics").isNotEmpty() }
            }
            b.startsWith("{") -> JSONObject(b)
            else -> null
        } ?: return null
        if (o.optBoolean("instrumental")) return null
        return lyrics(str(o, "syncedLyrics"), str(o, "plainLyrics"))
    }

    /** Index der aktuellen Zeile (letzte mit Zeit ≤ Position), -1 vor der ersten. */
    fun lyricIndex(lines: List<Pair<Double, String>>, pos: Double): Int {
        var r = -1
        for (i in lines.indices) if (lines[i].first <= pos + 0.25) r = i else break
        return r
    }

    /** Abfrage für lrclib (Titel, Künstler, Album, Dauer in s). */
    fun lrclibQuery(title: String, artist: String, album: String, duration: Double): String {
        fun e(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        val q = StringBuilder("track_name=${e(title)}&artist_name=${e(artist)}")
        if (album.isNotEmpty()) q.append("&album_name=${e(album)}")
        if (duration > 0) q.append("&duration=${duration.roundToLong()}")
        return q.toString()
    }

    /** Fenster von [visible] Einträgen um den mittleren Index (im Kreis). */
    fun window(size: Int, center: Int, visible: Int = 5): List<Int> {
        if (size <= 0) return emptyList()
        val n = minOf(visible, size)
        val half = n / 2
        return (0 until n).map { ((center - half + it) % size + size) % size }
    }

    /** Einige MA-IDs → Entitäten (can_group_with nennt MA-IDs). */
    fun groupable(players: List<Player>, owner: Player): List<Player> {
        val ids = owner.canGroupWith.toSet()
        return players.filter { it.id != owner.id && (it.maId in ids || it.id in owner.groupMembers) }
    }

    // ---------------------------------------------------------------- Texte

    private val TEXTS: Map<String, Map<String, String>> = mapOf(
        "players" to mapOf("en" to "Players", "de" to "Player", "fr" to "Lecteurs", "nl" to "Spelers", "es" to "Reproductores", "it" to "Lettori", "pl" to "Odtwarzacze", "sk" to "Prehrávače"),
        "queue" to mapOf("en" to "Queue", "de" to "Warteschlange", "fr" to "File d'attente", "nl" to "Wachtrij", "es" to "Cola", "it" to "Coda", "pl" to "Kolejka", "sk" to "Poradie"),
        "queue_empty" to mapOf("en" to "Queue is empty", "de" to "Warteschlange ist leer", "fr" to "La file d'attente est vide", "nl" to "Wachtrij is leeg", "es" to "La cola está vacía", "it" to "La coda è vuota", "pl" to "Kolejka jest pusta", "sk" to "Poradie je prázdne"),
        "clear_queue" to mapOf("en" to "Clear queue", "de" to "Warteschlange leeren", "fr" to "Vider la file", "nl" to "Wachtrij wissen", "es" to "Vaciar cola", "it" to "Svuota coda", "pl" to "Wyczyść kolejkę", "sk" to "Vyprázdniť poradie"),
        "shuffle" to mapOf("en" to "Shuffle", "de" to "Zufall", "fr" to "Aléatoire", "nl" to "Shuffle", "es" to "Aleatorio", "it" to "Casuale", "pl" to "Losowo", "sk" to "Náhodne"),
        "shuffle_off" to mapOf("en" to "Shuffle off", "de" to "Zufall aus", "fr" to "Aléatoire désactivé", "nl" to "Shuffle uit", "es" to "Aleatorio desactivado", "it" to "Casuale disattivato", "pl" to "Losowo wył.", "sk" to "Náhodne vyp."),
        "repeat_off" to mapOf("en" to "Repeat off", "de" to "Wiederholen aus", "fr" to "Répétition désactivée", "nl" to "Herhalen uit", "es" to "Repetir desactivado", "it" to "Ripeti disattivato", "pl" to "Powtarzanie wył.", "sk" to "Opakovanie vyp."),
        "repeat_all" to mapOf("en" to "Repeat all", "de" to "Alle wiederholen", "fr" to "Tout répéter", "nl" to "Alles herhalen", "es" to "Repetir todo", "it" to "Ripeti tutto", "pl" to "Powtarzaj wszystko", "sk" to "Opakovať všetko"),
        "repeat_one" to mapOf("en" to "Repeat one", "de" to "Titel wiederholen", "fr" to "Répéter un titre", "nl" to "Eén herhalen", "es" to "Repetir una", "it" to "Ripeti uno", "pl" to "Powtarzaj jeden", "sk" to "Opakovať jednu"),
        "like" to mapOf("en" to "Like", "de" to "Favorit", "fr" to "J'aime", "nl" to "Favoriet", "es" to "Me gusta", "it" to "Mi piace", "pl" to "Ulubione", "sk" to "Obľúbené"),
        "group" to mapOf("en" to "Group", "de" to "Gruppe", "fr" to "Groupe", "nl" to "Groep", "es" to "Grupo", "it" to "Gruppo", "pl" to "Grupa", "sk" to "Skupina"),
        "transfer" to mapOf("en" to "Transfer", "de" to "Übertragen", "fr" to "Transférer", "nl" to "Overzetten", "es" to "Transferir", "it" to "Trasferisci", "pl" to "Przenieś", "sk" to "Presunúť"),
        "all_actions" to mapOf("en" to "All actions", "de" to "Alle Aktionen", "fr" to "Toutes les actions", "nl" to "Alle acties", "es" to "Todas las acciones", "it" to "Tutte le azioni", "pl" to "Wszystkie akcje", "sk" to "Všetky akcie"),
        "all_players" to mapOf("en" to "All players / Edit", "de" to "Alle Player / Bearbeiten", "fr" to "Tous les lecteurs", "nl" to "Alle spelers", "es" to "Todos los reproductores", "it" to "Tutti i lettori", "pl" to "Wszystkie odtwarzacze", "sk" to "Všetky prehrávače"),
        "available" to mapOf("en" to "Available:", "de" to "Verfügbar:", "fr" to "Disponibles :", "nl" to "Beschikbaar:", "es" to "Disponibles:", "it" to "Disponibili:", "pl" to "Dostępne:", "sk" to "Dostupné:"),
        "playing_now" to mapOf("en" to "Playing now:", "de" to "Spielt gerade:", "fr" to "En lecture :", "nl" to "Speelt nu:", "es" to "Reproduciendo:", "it" to "In riproduzione:", "pl" to "Odtwarzane:", "sk" to "Prehráva sa:"),
        "move_here" to mapOf("en" to "Move here", "de" to "Hierher verschieben", "fr" to "Déplacer ici", "nl" to "Hierheen", "es" to "Mover aquí", "it" to "Sposta qui", "pl" to "Przenieś tutaj", "sk" to "Presunúť sem"),
        "add_group" to mapOf("en" to "Add to group", "de" to "Zur Gruppe", "fr" to "Ajouter au groupe", "nl" to "Aan groep toevoegen", "es" to "Añadir al grupo", "it" to "Aggiungi al gruppo", "pl" to "Dodaj do grupy", "sk" to "Pridať do skupiny"),
        "remove_group" to mapOf("en" to "Remove from group", "de" to "Aus Gruppe entfernen", "fr" to "Retirer du groupe", "nl" to "Uit groep halen", "es" to "Quitar del grupo", "it" to "Rimuovi dal gruppo", "pl" to "Usuń z grupy", "sk" to "Odstrániť zo skupiny"),
        "ungroup" to mapOf("en" to "Ungroup", "de" to "Gruppe auflösen", "fr" to "Dissocier", "nl" to "Groep opheffen", "es" to "Desagrupar", "it" to "Separa", "pl" to "Rozgrupuj", "sk" to "Zrušiť skupinu"),
        "group_leader" to mapOf("en" to "Group leader", "de" to "Gruppenleiter", "fr" to "Chef de groupe", "nl" to "Groepsleider", "es" to "Líder del grupo", "it" to "Capogruppo", "pl" to "Lider grupy", "sk" to "Vedúci skupiny"),
        "playing" to mapOf("en" to "Playing", "de" to "Spielt", "fr" to "Lecture", "nl" to "Speelt", "es" to "Reproduciendo", "it" to "In riproduzione", "pl" to "Odtwarza", "sk" to "Prehráva"),
        "paused" to mapOf("en" to "Paused", "de" to "Pausiert", "fr" to "En pause", "nl" to "Gepauzeerd", "es" to "En pausa", "it" to "In pausa", "pl" to "Wstrzymane", "sk" to "Pozastavené"),
        "idle" to mapOf("en" to "Idle", "de" to "Bereit", "fr" to "Inactif", "nl" to "Inactief", "es" to "Inactivo", "it" to "Inattivo", "pl" to "Bezczynny", "sk" to "Nečinný"),
        "off" to mapOf("en" to "Off", "de" to "Aus", "fr" to "Éteint", "nl" to "Uit", "es" to "Apagado", "it" to "Spento", "pl" to "Wył.", "sk" to "Vyp."),
        "unavailable" to mapOf("en" to "Unavailable", "de" to "Nicht verfügbar", "fr" to "Indisponible", "nl" to "Niet beschikbaar", "es" to "No disponible", "it" to "Non disponibile", "pl" to "Niedostępny", "sk" to "Nedostupný"),
        "nothing" to mapOf("en" to "Nothing is playing", "de" to "Es läuft nichts", "fr" to "Rien en lecture", "nl" to "Er speelt niets", "es" to "No se reproduce nada", "it" to "Niente in riproduzione", "pl" to "Nic nie gra", "sk" to "Nič nehrá"),
        "play_now" to mapOf("en" to "Play now", "de" to "Jetzt abspielen", "fr" to "Lire maintenant", "nl" to "Nu afspelen", "es" to "Reproducir ahora", "it" to "Riproduci ora", "pl" to "Odtwórz teraz", "sk" to "Prehrať teraz"),
        "play_next" to mapOf("en" to "Play next", "de" to "Als Nächstes", "fr" to "Lire ensuite", "nl" to "Hierna afspelen", "es" to "Reproducir a continuación", "it" to "Riproduci dopo", "pl" to "Odtwórz następne", "sk" to "Prehrať ďalej"),
        "move_up" to mapOf("en" to "Move up", "de" to "Nach oben", "fr" to "Monter", "nl" to "Omhoog", "es" to "Subir", "it" to "Sposta su", "pl" to "W górę", "sk" to "Nahor"),
        "move_down" to mapOf("en" to "Move down", "de" to "Nach unten", "fr" to "Descendre", "nl" to "Omlaag", "es" to "Bajar", "it" to "Sposta giù", "pl" to "W dół", "sk" to "Nadol"),
        "remove" to mapOf("en" to "Remove", "de" to "Entfernen", "fr" to "Supprimer", "nl" to "Verwijderen", "es" to "Quitar", "it" to "Rimuovi", "pl" to "Usuń", "sk" to "Odstrániť"),
        "choose_player" to mapOf("en" to "Choose player", "de" to "Player wählen", "fr" to "Choisir le lecteur", "nl" to "Speler kiezen", "es" to "Elegir reproductor", "it" to "Scegli lettore", "pl" to "Wybierz odtwarzacz", "sk" to "Vybrať prehrávač"),
        "actions" to mapOf("en" to "Actions", "de" to "Aktionen", "fr" to "Actions", "nl" to "Acties", "es" to "Acciones", "it" to "Azioni", "pl" to "Akcje", "sk" to "Akcie"),
        "back" to mapOf("en" to "Back", "de" to "Zurück", "fr" to "Retour", "nl" to "Terug", "es" to "Atrás", "it" to "Indietro", "pl" to "Wstecz", "sk" to "Späť"),
        "mute" to mapOf("en" to "Mute", "de" to "Stumm", "fr" to "Muet", "nl" to "Dempen", "es" to "Silenciar", "it" to "Muto", "pl" to "Wycisz", "sk" to "Stlmiť"),
        "no_engine" to mapOf("en" to "HOMEii Flow Engine is not available. Install and configure the integration in Home Assistant.",
            "de" to "HOMEii Flow Engine ist nicht erreichbar. Integration in Home Assistant installieren und einrichten.",
            "fr" to "HOMEii Flow Engine n'est pas disponible. Installez et configurez l'intégration dans Home Assistant.",
            "nl" to "HOMEii Flow Engine is niet beschikbaar. Installeer en configureer de integratie in Home Assistant.",
            "es" to "HOMEii Flow Engine no está disponible. Instala y configura la integración en Home Assistant.",
            "it" to "HOMEii Flow Engine non è disponibile. Installa e configura l'integrazione in Home Assistant.",
            "pl" to "HOMEii Flow Engine jest niedostępny. Zainstaluj i skonfiguruj integrację w Home Assistant.",
            "sk" to "HOMEii Flow Engine nie je dostupný. Nainštalujte a nastavte integráciu v Home Assistant."),
        "library" to mapOf("en" to "Library", "de" to "Bibliothek", "fr" to "Bibliothèque", "nl" to "Bibliotheek", "es" to "Biblioteca", "it" to "Libreria", "pl" to "Biblioteka", "sk" to "Knižnica"),
        "search" to mapOf("en" to "Search", "de" to "Suche", "fr" to "Recherche", "nl" to "Zoeken", "es" to "Buscar", "it" to "Cerca", "pl" to "Szukaj", "sk" to "Hľadať"),
        "search_hint" to mapOf("en" to "Artists, albums, tracks …", "de" to "Künstler, Alben, Titel …", "fr" to "Artistes, albums, titres…", "nl" to "Artiesten, albums, nummers…", "es" to "Artistas, álbumes, canciones…", "it" to "Artisti, album, brani…", "pl" to "Wykonawcy, albumy, utwory…", "sk" to "Interpreti, albumy, skladby…"),
        "nothing_found" to mapOf("en" to "Nothing found", "de" to "Nichts gefunden", "fr" to "Aucun résultat", "nl" to "Niets gevonden", "es" to "Sin resultados", "it" to "Nessun risultato", "pl" to "Nic nie znaleziono", "sk" to "Nič sa nenašlo"),
        "favorites" to mapOf("en" to "Favorites", "de" to "Favoriten", "fr" to "Favoris", "nl" to "Favorieten", "es" to "Favoritos", "it" to "Preferiti", "pl" to "Ulubione", "sk" to "Obľúbené"),
        "t_playlist" to mapOf("en" to "Playlists", "de" to "Playlists", "fr" to "Playlists", "nl" to "Afspeellijsten", "es" to "Listas", "it" to "Playlist", "pl" to "Playlisty", "sk" to "Playlisty"),
        "t_album" to mapOf("en" to "Albums", "de" to "Alben", "fr" to "Albums", "nl" to "Albums", "es" to "Álbumes", "it" to "Album", "pl" to "Albumy", "sk" to "Albumy"),
        "t_artist" to mapOf("en" to "Artists", "de" to "Künstler", "fr" to "Artistes", "nl" to "Artiesten", "es" to "Artistas", "it" to "Artisti", "pl" to "Wykonawcy", "sk" to "Interpreti"),
        "t_track" to mapOf("en" to "Tracks", "de" to "Titel", "fr" to "Titres", "nl" to "Nummers", "es" to "Canciones", "it" to "Brani", "pl" to "Utwory", "sk" to "Skladby"),
        "t_radio" to mapOf("en" to "Radio", "de" to "Radio", "fr" to "Radio", "nl" to "Radio", "es" to "Radio", "it" to "Radio", "pl" to "Radio", "sk" to "Rádio"),
        "t_podcast" to mapOf("en" to "Podcasts", "de" to "Podcasts", "fr" to "Podcasts", "nl" to "Podcasts", "es" to "Podcasts", "it" to "Podcast", "pl" to "Podcasty", "sk" to "Podcasty"),
        "t_audiobook" to mapOf("en" to "Audiobooks", "de" to "Hörbücher", "fr" to "Livres audio", "nl" to "Luisterboeken", "es" to "Audiolibros", "it" to "Audiolibri", "pl" to "Audiobooki", "sk" to "Audioknihy"),
        "play_add" to mapOf("en" to "Add to queue", "de" to "Hinten anfügen", "fr" to "Ajouter à la file", "nl" to "Achteraan toevoegen", "es" to "Añadir a la cola", "it" to "Aggiungi alla coda", "pl" to "Dodaj do kolejki", "sk" to "Pridať na koniec"),
        "play_replace" to mapOf("en" to "Replace queue", "de" to "Warteschlange ersetzen", "fr" to "Remplacer la file", "nl" to "Wachtrij vervangen", "es" to "Reemplazar cola", "it" to "Sostituisci coda", "pl" to "Zastąp kolejkę", "sk" to "Nahradiť poradie"),
        "pin_radio" to mapOf("en" to "Pin to radio shortcuts", "de" to "An Radio-Schnellwahl anheften", "fr" to "Épingler aux raccourcis radio", "nl" to "Vastzetten in radiosnelkeuze", "es" to "Fijar en accesos rápidos de radio", "it" to "Fissa nelle scorciatoie radio", "pl" to "Przypnij do skrótów radia", "sk" to "Pripnúť do rýchlej voľby rádia"),
        "unpin_radio" to mapOf("en" to "Remove from radio shortcuts", "de" to "Von Radio-Schnellwahl lösen", "fr" to "Retirer des raccourcis radio", "nl" to "Losmaken uit radiosnelkeuze", "es" to "Quitar de accesos rápidos de radio", "it" to "Rimuovi dalle scorciatoie radio", "pl" to "Odepnij od skrótów radia", "sk" to "Odopnúť z rýchlej voľby rádia"),
        "pin_failed" to mapOf("en" to "Not saved – the list changed elsewhere. Please try again.", "de" to "Nicht gespeichert – die Liste wurde woanders geändert. Bitte erneut versuchen.", "fr" to "Non enregistré – la liste a changé ailleurs. Réessayez.", "nl" to "Niet opgeslagen – de lijst is elders gewijzigd. Probeer opnieuw.", "es" to "No guardado: la lista cambió en otro lugar. Inténtalo de nuevo.", "it" to "Non salvato: l'elenco è cambiato altrove. Riprova.", "pl" to "Nie zapisano – lista zmieniła się gdzie indziej. Spróbuj ponownie.", "sk" to "Neuložené – zoznam sa zmenil inde. Skúste znova."),
        "pin_failed_global" to mapOf("en" to "Not saved – shared pins need an administrator account.", "de" to "Nicht gespeichert – gemeinsame Sender brauchen ein Administratorkonto.", "fr" to "Non enregistré – les épingles partagées exigent un compte administrateur.", "nl" to "Niet opgeslagen – gedeelde zenders vereisen een beheerdersaccount.", "es" to "No guardado: las emisoras compartidas requieren una cuenta de administrador.", "it" to "Non salvato: le stazioni condivise richiedono un account amministratore.", "pl" to "Nie zapisano – wspólne stacje wymagają konta administratora.", "sk" to "Neuložené – zdieľané stanice vyžadujú účet správcu."),
        "pins_full" to mapOf("en" to "Radio shortcuts are full (5)", "de" to "Radio-Schnellwahl ist voll (5)", "fr" to "Raccourcis radio complets (5)", "nl" to "Radiosnelkeuze is vol (5)", "es" to "Accesos rápidos de radio llenos (5)", "it" to "Scorciatoie radio piene (5)", "pl" to "Skróty radia są pełne (5)", "sk" to "Rýchla voľba rádia je plná (5)"),
        "radio_mode" to mapOf("en" to "Start radio", "de" to "Radio starten", "fr" to "Lancer la radio", "nl" to "Radio starten", "es" to "Iniciar radio", "it" to "Avvia radio", "pl" to "Uruchom radio", "sk" to "Spustiť rádio"),
        "fav_add" to mapOf("en" to "Add to favorites", "de" to "Zu Favoriten", "fr" to "Ajouter aux favoris", "nl" to "Aan favorieten toevoegen", "es" to "Añadir a favoritos", "it" to "Aggiungi ai preferiti", "pl" to "Dodaj do ulubionych", "sk" to "Pridať k obľúbeným"),
        "fav_remove" to mapOf("en" to "Remove from favorites", "de" to "Aus Favoriten entfernen", "fr" to "Retirer des favoris", "nl" to "Uit favorieten verwijderen", "es" to "Quitar de favoritos", "it" to "Rimuovi dai preferiti", "pl" to "Usuń z ulubionych", "sk" to "Odstrániť z obľúbených"),
        "timer" to mapOf("en" to "Sleep timer", "de" to "Schlaf-Timer", "fr" to "Minuterie", "nl" to "Slaaptimer", "es" to "Temporizador", "it" to "Timer di spegnimento", "pl" to "Wyłącznik czasowy", "sk" to "Časovač spánku"),
        "timer_off" to mapOf("en" to "Cancel timer", "de" to "Timer beenden", "fr" to "Annuler la minuterie", "nl" to "Timer stoppen", "es" to "Cancelar temporizador", "it" to "Annulla timer", "pl" to "Anuluj wyłącznik", "sk" to "Zrušiť časovač"),
        "timer_end" to mapOf("en" to "End of track", "de" to "Ende des Titels", "fr" to "Fin du titre", "nl" to "Einde van nummer", "es" to "Final de la canción", "it" to "Fine del brano", "pl" to "Koniec utworu", "sk" to "Koniec skladby"),
        "timer_left" to mapOf("en" to "Stops in %s", "de" to "Stoppt in %s", "fr" to "Arrêt dans %s", "nl" to "Stopt over %s", "es" to "Se detiene en %s", "it" to "Si ferma tra %s", "pl" to "Zatrzyma za %s", "sk" to "Zastaví o %s"),
        "timer_none" to mapOf("en" to "No timer", "de" to "Kein Timer", "fr" to "Aucune minuterie", "nl" to "Geen timer", "es" to "Sin temporizador", "it" to "Nessun timer", "pl" to "Brak wyłącznika", "sk" to "Žiadny časovač"),
        "min" to mapOf("en" to "%d min", "de" to "%d min", "fr" to "%d min", "nl" to "%d min", "es" to "%d min", "it" to "%d min", "pl" to "%d min", "sk" to "%d min"),
        "lyrics" to mapOf("en" to "Lyrics", "de" to "Liedtext", "fr" to "Paroles", "nl" to "Songtekst", "es" to "Letra", "it" to "Testo", "pl" to "Tekst", "sk" to "Text"),
        "no_lyrics" to mapOf("en" to "No lyrics found", "de" to "Kein Liedtext gefunden", "fr" to "Aucune parole trouvée", "nl" to "Geen songtekst gevonden", "es" to "No se encontró la letra", "it" to "Nessun testo trovato", "pl" to "Nie znaleziono tekstu", "sk" to "Text sa nenašiel"),
        "queue_flow" to mapOf("en" to "Queue Flow", "de" to "Queue Flow", "fr" to "Queue Flow", "nl" to "Queue Flow", "es" to "Queue Flow", "it" to "Queue Flow", "pl" to "Queue Flow", "sk" to "Queue Flow"),
        "track_radio" to mapOf("en" to "Track radio", "de" to "Track-Radio", "fr" to "Radio du titre", "nl" to "Nummerradio", "es" to "Radio de la canción", "it" to "Radio del brano", "pl" to "Radio utworu", "sk" to "Rádio skladby"),
        "history" to mapOf("en" to "History", "de" to "Verlauf", "fr" to "Historique", "nl" to "Geschiedenis", "es" to "Historial", "it" to "Cronologia", "pl" to "Historia", "sk" to "História"),
        "up_next" to mapOf("en" to "Up next", "de" to "Als Nächstes", "fr" to "À suivre", "nl" to "Hierna", "es" to "A continuación", "it" to "Successivo", "pl" to "Następne", "sk" to "Ďalej"),
        "volume" to mapOf("en" to "Volume", "de" to "Lautstärke", "fr" to "Volume", "nl" to "Volume", "es" to "Volumen", "it" to "Volume", "pl" to "Głośność", "sk" to "Hlasitosť"),
        "close" to mapOf("en" to "Close", "de" to "Schließen", "fr" to "Fermer", "nl" to "Sluiten", "es" to "Cerrar", "it" to "Chiudi", "pl" to "Zamknij", "sk" to "Zavrieť"),
        "loading" to mapOf("en" to "Loading…", "de" to "Lädt …", "fr" to "Chargement…", "nl" to "Laden…", "es" to "Cargando…", "it" to "Caricamento…", "pl" to "Ładowanie…", "sk" to "Načítava sa…"),
        "quick_play" to mapOf("en" to "Quick play", "de" to "Schnellstart", "fr" to "Lecture rapide", "nl" to "Snel afspelen", "es" to "Reproducción rápida", "it" to "Riproduzione rapida", "pl" to "Szybkie odtwarzanie", "sk" to "Rýchle prehrávanie"),
        "pin_pick" to mapOf("en" to "Pin to Quick play", "de" to "An Schnellstart anheften", "fr" to "Épingler à la lecture rapide", "nl" to "Vastzetten in Snel afspelen", "es" to "Fijar en reproducción rápida", "it" to "Fissa in riproduzione rapida", "pl" to "Przypnij do szybkiego odtwarzania", "sk" to "Pripnúť do rýchleho prehrávania"),
        "unpin_pick" to mapOf("en" to "Remove from Quick play", "de" to "Von Schnellstart lösen", "fr" to "Retirer de la lecture rapide", "nl" to "Losmaken uit Snel afspelen", "es" to "Quitar de reproducción rápida", "it" to "Rimuovi da riproduzione rapida", "pl" to "Odepnij od szybkiego odtwarzania", "sk" to "Odopnúť z rýchleho prehrávania"),
        "picks_full" to mapOf("en" to "Five pins saved. Hold Library to remove one.", "de" to "Fünf Einträge angeheftet. Bibliothek gedrückt halten, um einen zu lösen.", "fr" to "Cinq épingles enregistrées. Maintenez Bibliothèque pour en retirer une.", "nl" to "Vijf items vastgezet. Houd Bibliotheek ingedrukt om er een te verwijderen.", "es" to "Cinco fijados. Mantén pulsada Biblioteca para quitar uno.", "it" to "Cinque elementi fissati. Tieni premuto Libreria per rimuoverne uno.", "pl" to "Zapisano pięć przypięć. Przytrzymaj Bibliotekę, aby jedno usunąć.", "sk" to "Uložených päť pripnutí. Podržte Knižnicu a jedno odstráňte."),
        "pick_pinned" to mapOf("en" to "Pinned · hold Library to play", "de" to "Angeheftet · Bibliothek gedrückt halten zum Abspielen", "fr" to "Épinglé · maintenez Bibliothèque pour lire", "nl" to "Vastgezet · houd Bibliotheek ingedrukt om af te spelen", "es" to "Fijado · mantén pulsada Biblioteca para reproducir", "it" to "Fissato · tieni premuto Libreria per riprodurre", "pl" to "Przypięto · przytrzymaj Bibliotekę, aby odtworzyć", "sk" to "Pripnuté · podržte Knižnicu a prehrajte"),
        "pick_unpinned" to mapOf("en" to "Unpinned", "de" to "Gelöst", "fr" to "Désépinglé", "nl" to "Losgemaakt", "es" to "Desfijado", "it" to "Rimosso", "pl" to "Odpięto", "sk" to "Odopnuté"),
        "pick_edit" to mapOf("en" to "Edit", "de" to "Bearbeiten", "fr" to "Modifier", "nl" to "Bewerken", "es" to "Editar", "it" to "Modifica", "pl" to "Edytuj", "sk" to "Upraviť"),
        "pick_done" to mapOf("en" to "Done", "de" to "Fertig", "fr" to "Terminé", "nl" to "Klaar", "es" to "Listo", "it" to "Fatto", "pl" to "Gotowe", "sk" to "Hotovo"),
        "pick_empty" to mapOf("en" to "Open the library and pin music from the ⋮ menu", "de" to "Bibliothek öffnen und Musik über das ⋮-Menü anheften", "fr" to "Ouvrez la bibliothèque et épinglez de la musique via le menu ⋮", "nl" to "Open de bibliotheek en zet muziek vast via het ⋮-menu", "es" to "Abre la biblioteca y fija música desde el menú ⋮", "it" to "Apri la libreria e fissa la musica dal menu ⋮", "pl" to "Otwórz bibliotekę i przypnij muzykę z menu ⋮", "sk" to "Otvorte knižnicu a pripnite hudbu z ponuky ⋮"),
        "pick_remove_hint" to mapOf("en" to "Select a pin to remove it", "de" to "Eintrag antippen, um ihn zu lösen", "fr" to "Sélectionnez une épingle pour la retirer", "nl" to "Kies een item om het te verwijderen", "es" to "Selecciona un fijado para quitarlo", "it" to "Seleziona un elemento per rimuoverlo", "pl" to "Wybierz przypięcie, aby je usunąć", "sk" to "Vyberte pripnutie na odstránenie"),
        "pick_sync_failed" to mapOf("en" to "Not saved. Check the latest pins and retry.", "de" to "Nicht gespeichert. Aktuelle Einträge prüfen und erneut versuchen.", "fr" to "Non enregistré. Vérifiez les épingles et réessayez.", "nl" to "Niet opgeslagen. Controleer de items en probeer opnieuw.", "es" to "No guardado. Revisa los fijados y vuelve a intentarlo.", "it" to "Non salvato. Controlla gli elementi e riprova.", "pl" to "Nie zapisano. Sprawdź przypięcia i spróbuj ponownie.", "sk" to "Neuložené. Skontrolujte pripnutia a skúste znova."),
        "no_players" to mapOf("en" to "No Music Assistant players", "de" to "Keine Music-Assistant-Player", "fr" to "Aucun lecteur Music Assistant", "nl" to "Geen Music Assistant-spelers", "es" to "Sin reproductores de Music Assistant", "it" to "Nessun lettore Music Assistant", "pl" to "Brak odtwarzaczy Music Assistant", "sk" to "Žiadne prehrávače Music Assistant"),
    )

    fun tr(key: String, lang: String = I18n.lang): String {
        val m = TEXTS[key] ?: return key
        return m[lang] ?: m[lang.substringBefore('-')] ?: m["en"] ?: key
    }

    fun stateText(p: Player): String = when {
        !p.available || p.state == "unavailable" -> tr("unavailable")
        p.state == "playing" -> tr("playing")
        p.state == "paused" -> tr("paused")
        p.state == "off" || !p.powered -> tr("off")
        else -> tr("idle")
    }
}
