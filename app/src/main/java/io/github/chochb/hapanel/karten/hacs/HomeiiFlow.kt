package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject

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

    /** Aktionen im Fächer (mobile_quick_actions bestimmt nur, ob „like“/„queue“ vorne stehen; Welle 1 baut diese). */
    val ACTIONS = listOf("shuffle", "repeat", "like", "queue", "players", "group", "transfer")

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
        "radio_mode" to mapOf("en" to "Start radio", "de" to "Radio starten", "fr" to "Lancer la radio", "nl" to "Radio starten", "es" to "Iniciar radio", "it" to "Avvia radio", "pl" to "Uruchom radio", "sk" to "Spustiť rádio"),
        "fav_add" to mapOf("en" to "Add to favorites", "de" to "Zu Favoriten", "fr" to "Ajouter aux favoris", "nl" to "Aan favorieten toevoegen", "es" to "Añadir a favoritos", "it" to "Aggiungi ai preferiti", "pl" to "Dodaj do ulubionych", "sk" to "Pridať k obľúbeným"),
        "fav_remove" to mapOf("en" to "Remove from favorites", "de" to "Aus Favoriten entfernen", "fr" to "Retirer des favoris", "nl" to "Uit favorieten verwijderen", "es" to "Quitar de favoritos", "it" to "Rimuovi dai preferiti", "pl" to "Usuń z ulubionych", "sk" to "Odstrániť z obľúbených"),
        "loading" to mapOf("en" to "Loading…", "de" to "Lädt …", "fr" to "Chargement…", "nl" to "Laden…", "es" to "Cargando…", "it" to "Caricamento…", "pl" to "Ładowanie…", "sk" to "Načítava sa…"),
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
