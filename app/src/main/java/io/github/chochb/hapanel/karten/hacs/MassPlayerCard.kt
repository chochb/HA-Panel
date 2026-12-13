package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * ab 3.2.1b2: Music Assistant Player Card (custom:mass-player-card, droans/mass-player-card v2.9.1), Nachbau nach
 * sections/music-player.ts, player-queue.ts, players.ts, components/player-controls*, volume-row, media-row, player-row,
 * navigation-bar*, controller/active-player.ts, queue.ts und den actions-Dateien. Braucht wie das Original die Integration
 * mass_queue (Warteschlange, Favorit entfernen, Gruppierbarkeit).
 *
 * Aufbau: Karte 40em hoch (640 dp, höchstens 90 % der Bildschirmhöhe), Reiter unten (Musik, Warteschlange, Medienbrowser,
 * Player). Medienbrowser: Favoriten/Zuletzt/Empfehlungen je Medientyp als Collage, Suche, Sammlungen (Titelliste); Musik: Cover als Hintergrund (artwork_size large) bzw. mittig (medium 22em / small 14em), oben
 * Kopf mit Playerwahl, Titel „Media Player“, Gruppen-Menü; darunter Playername, Künstler, Titel – Album (Laufschrift),
 * Zeit und Fortschritt; unten Zurück / Play-Pause / Weiter, Leiste Ein/Aus, Zufall, Wiederholen, Favorit, Lautstärke mit
 * Punkten + Stumm. Warteschlange über mass_queue.get_queue_items (gespielte Titel blass, aktueller hervorgehoben, danach
 * Knöpfe Als nächstes / Hoch / Runter / Entfernen, Tippen spielt), Kopfknopf leert die Liste. Player: Bild, Name,
 * Pegelbalken beim Spielen, Verbinden (media_player.join/unjoin, nur mit mass_queue/get_info can_group_with) und
 * Übertragen (music_assistant.transfer_queue). expressive (Standard an): Farben aus dem Cover (MassColors,
 * expressive_scheme), sonst Theme-Farben.
 */
object MassPlayerCard : CardType {
    override val types = setOf("custom:mass-player-card")

    override val specs = mapOf(
        "custom:mass-player-card" to """
            {
              "keys": ["entities", "expressive", "expressive_scheme", "panel", "default_section", "sync_player_across_dashboard",
                       "player", "queue", "players", "media_browser", "download_local", "proxy_all_artwork", "user"],
              "values": {"default_section": ["music_player", "queue", "media_browser", "players"],
                         "expressive_scheme": ["content", "expressive", "fidelity", "fruit_salad", "monochrome", "neutral", "rainbow", "tonal_spot", "vibrant"]},
              "superfluous": ["download_local", "proxy_all_artwork", "user"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val ents = MassPlayer.entities(card)
        if (ents.isEmpty()) return null
        return MassView(p, card, ents)
    }

    // --- Übersetzungen der Karte (translations/*.ts) ---
    private var i18n: JSONObject? = null

    private fun all(ctx: Context): JSONObject = i18n ?: (try {
        JSONObject(ctx.assets.open("mass-player-card-i18n.json").bufferedReader().use { it.readText() })
    } catch (e: Exception) { JSONObject() }).also { i18n = it }

    private fun lookup(ctx: Context, key: String): Any? {
        val a = all(ctx)
        fun get(l: String): Any? {
            val k = a.keys().asSequence().firstOrNull { it.equals(l, true) } ?: return null
            return a.optJSONObject(k)?.opt(key)
        }
        val lang = I18n.lang
        return get(lang) ?: get(lang.substringBefore('-')) ?: get("en")
    }

    fun tr(ctx: Context, key: String): String = (lookup(ctx, key) as? String)?.takeIf { it.isNotEmpty() } ?: key

    fun trList(ctx: Context, key: String): List<String> =
        (lookup(ctx, key) as? JSONArray)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()

    /** sync_player_across_dashboard: gewählter Player je Kartenliste (alle Karten mit denselben Playern teilen ihn). */
    val synced = HashMap<String, String>()
}

/** Reine Logik der Karte (ohne Android), getestet in MassPlayerCardTest. */
object MassPlayer {
    const val DEFAULT_MAX_VOLUME = 100
    const val MAX_ACTIVE_LAST_ACTIVE_MS = 7_200_000L
    const val MASS_APP = "music_assistant"
    val SECTIONS = listOf("music_player", "queue", "media_browser", "players")

    /** Abschnitte, die diese Version baut. */
    val BUILT = setOf("music_player", "queue", "media_browser", "players")

    /** Abschnittsname im Kartenschlüssel (music_player → player). */
    fun key(section: String) = if (section == "music_player") "player" else section

    data class Ent(
        val id: String, val volumeId: String, val name: String?, val maxVolume: Int, val hide: JSONObject?,
        val inactiveWhenIdle: Boolean, val inactiveWhenNotUpdated: Boolean,
    )

    /** config.ts processEntityConfig: Text = nur entity_id, sonst Objekt mit Vorgaben. */
    fun entities(card: JSONObject): List<Ent> {
        val a = card.optJSONArray("entities") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            when (val e = a.opt(i)) {
                is String -> e.takeIf { it.startsWith("media_player.") }?.let { Ent(it, it, null, DEFAULT_MAX_VOLUME, null, false, true) }
                is JSONObject -> e.optString("entity_id").takeIf { it.startsWith("media_player.") }?.let { id ->
                    Ent(id, e.optString("volume_entity_id").takeIf { it.startsWith("media_player.") } ?: id,
                        e.optString("name").takeIf { it.isNotEmpty() && !e.isNull("name") },
                        e.optInt("max_volume", DEFAULT_MAX_VOLUME).coerceIn(1, 100), e.optJSONObject("hide"),
                        e.optBoolean("inactive_when_idle", false), e.optBoolean("inactive_when_not_updated", true))
                }
                else -> null
            }
        }
    }

    fun sectionCfg(card: JSONObject, section: String): JSONObject = card.optJSONObject(key(section)) ?: JSONObject()

    fun enabled(card: JSONObject, section: String): Boolean = sectionCfg(card, section).optBoolean("enabled", true)

    /** Reiter in fester Reihenfolge (navigation-bar.ts), nur aktivierte und gebaute. */
    fun sections(card: JSONObject): List<String> = SECTIONS.filter { it in BUILT && enabled(card, it) }

    /** default_section, sonst erster Reiter. */
    fun startSection(card: JSONObject, sections: List<String>): String? =
        card.optString("default_section").takeIf { it in sections } ?: sections.firstOrNull()

    /** utils/config.ts getHiddenElements: Player ODER Abschnitt (Vorgabe false). */
    fun hidden(card: JSONObject, ent: Ent?, section: String, item: String): Boolean {
        val k = key(section)
        val e = ent?.hide?.optJSONObject(k)?.let { if (it.has(item)) it.optBoolean(item) else null }
        val s = sectionCfg(card, section).optJSONObject("hide")?.let { if (it.has(item)) it.optBoolean(item) else null }
        return e == true || s == true
    }

    /** utils/utility.ts isActive: nicht aus (bzw. idle), Music-Assistant-Warteschlange mit Titel, kürzlich aktualisiert. */
    fun isActive(state: String?, attrs: JSONObject?, updatedMs: Long, ent: Ent, now: Long, connected: Boolean = true): Boolean {
        if (state == null || attrs == null) return false
        val inactive = if (ent.inactiveWhenIdle) setOf("off", "idle") else setOf("off")
        if (state in inactive || state == "unavailable" || state == "unknown") return false
        val hasItem = attrs.optString("media_content_id").let { it.isNotEmpty() && it != "null" }
        val isMass = attrs.optString("app_id") == MASS_APP
        val hasQueue = attrs.optString("active_queue").let { it.isNotEmpty() && it != "null" }
        val recent = !ent.inactiveWhenNotUpdated || now - updatedMs <= MAX_ACTIVE_LAST_ACTIVE_MS
        return hasItem && isMass && hasQueue && connected && recent
    }

    /** utils/music-player.ts getIteratedRepeatMode: all → one → off → all. */
    fun nextRepeat(r: String): String = when (r) { "all" -> "one"; "one" -> "off"; else -> "all" }

    fun repeatIcon(r: String): String = when (r) { "all" -> "mdi:repeat"; "one" -> "mdi:repeat-once"; else -> "mdi:repeat-off" }

    /** Zeit wie media-progress (m:ss, ab 1 h h:mm:ss). */
    fun time(sec: Double): String {
        val s = sec.coerceAtLeast(0.0).toLong()
        val h = s / 3600; val m = (s % 3600) / 60; val r = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
    }

    /** Lautstärke-Punkte (renderTicks): 19 Punkte, Wert in % von max_volume, innen = bis zur aktuellen Lautstärke. */
    fun ticks(volPct: Double, maxVol: Int, n: Int = 19): List<Boolean> = (0 until n).map { i -> (i + 1) * maxVol.toDouble() / (n + 1) <= volPct }

    class QItem(val id: String, val title: String, val artist: String, val album: String, val image: String?, val contentId: String, var favorite: Boolean)

    /** Antwort von mass_queue.get_queue_items (response.<entity> = Liste). */
    fun parseQueue(resp: JSONObject?, entity: String): List<QItem> {
        val a = resp?.optJSONArray(entity) ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("queue_item_id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            fun s(k: String) = o.optString(k).takeIf { !o.isNull(k) && it != "null" }.orEmpty()
            QItem(id, s("media_title"), s("media_artist"), s("media_album_name"), s("media_image").ifEmpty { null }, s("media_content_id"), o.optBoolean("favorite"))
        }
    }

    /** queue.ts setActiveTrack: Index des Titels, der gerade läuft (media_content_id des Players), sonst -1. */
    fun playingIndex(items: List<QItem>, contentId: String?): Int =
        if (contentId.isNullOrEmpty()) -1 else items.indexOfFirst { it.contentId == contentId }

    /** player-queue.ts: Knöpfe nur nach dem laufenden Titel, „Als nächstes“/„Hoch“ erst ab dem übernächsten. */
    fun rowButtons(idx: Int, playing: Int): Pair<Boolean, Boolean> = (idx > playing) to (idx > playing + 1)

    /** Titelzeile: „Titel - Album“ (ohne track_album nur Titel, leeres Album weglassen). */
    fun titleLine(title: String, album: String?, hideAlbum: Boolean): String =
        if (hideAlbum || album.isNullOrEmpty()) title else "$title - $album"

    // --- Medienbrowser ---
    val BROWSER_MODES = listOf("favorites", "recents", "recommendations", "search")
    val MEDIA_TYPES = listOf("album", "artist", "audiobook", "playlist", "podcast", "radio", "track")
    val COLLECTIONS = setOf("album", "artist", "playlist", "podcast")
    val TYPE_ICONS = mapOf("album" to "mdi:album", "artist" to "mdi:account-music", "audiobook" to "mdi:book", "playlist" to "mdi:playlist-music",
        "podcast" to "mdi:podcast", "radio" to "mdi:radio", "track" to "mdi:music")

    /** Enqueue-Menü: Option, Text, hide-Schlüssel (HIDDEN_BUTTON_VALUE). */
    val ENQUEUE = listOf(
        Triple("play", "browser.enqueue.play", "play_now_button"),
        Triple("replace", "browser.enqueue.play_clear", "play_now_clear_queue_button"),
        Triple("next", "browser.enqueue.next", "play_next_button"),
        Triple("replace_next", "browser.enqueue.next_clear", "play_next_clear_queue_button"),
        Triple("add", "browser.enqueue.queue", "add_to_queue_button"),
        Triple<String, String, String?>("radio", "browser.enqueue.radio", null),
    )

    /** default_enqueue_option (EnqueueConfigMap). */
    fun enqueueOption(o: String): String = when (o) {
        "add_to_queue" -> "add"; "play_next" -> "next"; "play_next_clear_queue" -> "replace_next"; "play_now_clear_queue" -> "replace"; "radio" -> "radio"; else -> "play"
    }

    fun plural(t: String) = if (t == "radio") "radios" else "${t}s"

    /** Antwortschlüssel von music_assistant.search. */
    fun searchKey(t: String) = if (t == "radio") "radio" else "${t}s"

    data class BItem(val name: String, val uri: String, val mediaType: String, val image: String?, val subtitle: String?)
    data class Cat(val key: String, val labelKey: String, val items: List<BItem>)

    private fun str(o: JSONObject, k: String): String? = o.optString(k).takeIf { !o.isNull(k) && it.isNotEmpty() && it != "null" }

    /** Einträge aus get_library / search (name, uri, media_type, image, artists[].name). */
    fun parseItems(a: JSONArray?): List<BItem> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val uri = str(o, "uri") ?: return@mapNotNull null
        val img = when (val im = o.opt("image")) { is String -> im.takeIf { it.isNotEmpty() && it != "null" }; is JSONObject -> str(im, "path"); else -> null }
        val artists = o.optJSONArray("artists")?.let { ar -> (0 until ar.length()).mapNotNull { j -> ar.optJSONObject(j)?.let { str(it, "name") } ?: ar.optString(j).takeIf { it.isNotEmpty() && ar.opt(j) is String } } }
        BItem(str(o, "name") ?: uri, uri, str(o, "media_type") ?: "track", img, artists?.joinToString(", ")?.ifEmpty { null } ?: str(o, "owner"))
    }

    /** mass_queue.get_recommendations: Liste von Ordnern mit items. */
    fun parseRecommendations(r: JSONObject?): List<Cat> {
        val a = r?.optJSONArray("response") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val items = parseItems(o.optJSONArray("items")).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Cat(str(o, "item_id") ?: "rec$i", str(o, "name") ?: "", items)
        }
    }

    /** Titel einer Sammlung (get_*_tracks / get_podcast_episodes). */
    fun parseTracks(a: JSONArray?): List<BItem> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val id = str(o, "media_content_id") ?: return@mapNotNull null
        BItem(str(o, "media_title") ?: id, id, "track", str(o, "media_image"), str(o, "media_artist"))
    }

    /** Dienst und Antwortschlüssel je Sammlungstyp. */
    fun collectionService(t: String): Pair<String, String>? = when (t) {
        "album" -> "get_album_tracks" to "tracks"; "artist" -> "get_artist_tracks" to "tracks"; "playlist" -> "get_playlist_tracks" to "tracks"
        "podcast" -> "get_podcast_episodes" to "episodes"; else -> null
    }
}

// ------------------------------------------------------------------------------------------------------------------

@SuppressLint("ViewConstructor")
private class MassView(private val p: Panel, private val card: JSONObject, private val ents: List<MassPlayer.Ent>) : FrameLayout(p.act) {
    private val ctx = p.act
    private val expressive = card.optBoolean("expressive", true)
    private val variant = card.optString("expressive_scheme", "expressive").takeIf { it in MassColors.SCHEMES } ?: "expressive"
    private val sections = MassPlayer.sections(card)
    private var section = MassPlayer.startSection(card, sections) ?: "music_player"
    private val syncKey = ents.joinToString(",") { it.id }
    private val sync = card.optBoolean("sync_player_across_dashboard", false)
    private var activeId: String = ents.first().id
    private var userPicked = false
    private var scheme: MassColors.Scheme = themeScheme()
    private var schemeFor: String? = null
    private val heightPx = minOf(ctx.dpi(640), (ctx.resources.displayMetrics.heightPixels * 0.9f).toInt())
    private val navH = ctx.dpi(64)
    private val RAD = ctx.dpf(28f)

    private val content = FrameLayout(ctx)
    private val nav = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val music = MusicSection()
    private val queue = QueueSection()
    private val players = PlayersSection()
    private val browser = BrowserSection()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(heightPx, MeasureSpec.EXACTLY))
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); music.tick(); if (section == "queue") queue.refresh() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); music.stopTicker(); queue.stopTimer() }

    // ---------------- Zustand ----------------
    val ent: MassPlayer.Ent get() = ents.firstOrNull { it.id == activeId } ?: ents.first()
    fun st(id: String = activeId): EntityState? = p.state(id)
    fun attrs(): JSONObject = st()?.attrs ?: JSONObject()
    fun feats(id: String = activeId): Int = st(id)?.attrs?.optInt("supported_features", 0) ?: 0
    fun has(bit: Int, id: String = activeId) = feats(id) and bit != 0

    fun updatedMs(s: EntityState?): Long {
        val lc = ((s?.lc ?: 0.0) * 1000).toLong()
        val pos = WeatherMoreInfo.parseIso(s?.attrs?.optString("media_position_updated_at").orEmpty())?.time ?: 0L
        return maxOf(lc, pos)
    }

    fun active(e: MassPlayer.Ent = ent): Boolean {
        val s = st(e.id)
        return MassPlayer.isActive(s?.state, s?.attrs, updatedMs(s), e, System.currentTimeMillis(), p.client?.ready == true)
    }

    fun available(id: String): Boolean = st(id)?.state.let { it != null && it != "unavailable" }

    fun name(e: MassPlayer.Ent): String = e.name ?: st(e.id)?.let { Ha.friendly(it, e.id) } ?: Registry.registryName(e.id) ?: e.id

    /** active-player.ts setDefaultActivePlayer: erster aktive, sonst erster verfügbare, sonst erster. */
    private fun pickDefault() {
        if (userPicked) return
        activeId = (ents.firstOrNull { active(it) } ?: ents.firstOrNull { available(it.id) } ?: ents.first()).id
    }

    fun select(id: String) {
        if (id == activeId) return
        activeId = id; userPicked = true
        if (sync) MassPlayerCard.synced[syncKey] = id
        browser.reset(); queue.items = emptyList(); players.canGroup = emptyList(); music.favFor = null; music.favorite = false
        applyAll()
        queue.refresh(); players.loadGroupable()
    }

    private var lastContent: String? = null
    /** 3.2.1b4: Zustandsänderungen ohne sichtbare Folge (z. B. andere Attribute gleich) bauen die Karte nicht neu. */
    private var lastSig: String? = null

    private fun onState() {
        pickDefault()
        val sig = buildString {
            append(activeId); append('|'); append(st()?.state); append(attrs().toString()); append('|')
            append(st(ent.volumeId)?.attrs?.let { "${it.opt("volume_level")}${it.opt("is_volume_muted")}" })
            for (e in ents) { append('|'); append(p.state(e.id)?.state); append(p.state(e.id)?.attrs?.optString("media_title")) }
        }
        if (sig == lastSig) return
        lastSig = sig
        val cid = attrs().optString("media_content_id")
        val changed = cid != lastContent
        lastContent = cid
        if (changed) music.loadFavorite()
        music.render()
        if (section == "queue") { if (changed) queue.refresh() else queue.notifyRows() }
        if (section == "players") players.render()
        updateScheme()
    }

    private fun applyAll() {
        updateScheme(force = true)
        showSection()
    }

    // ---------------- Farben ----------------
    private fun themeScheme(): MassColors.Scheme {
        val tile = C.TILE; val text = C.TEXT; val pri = C.PRIMARY
        return MassColors.Scheme(
            primary = pri, onPrimary = M3.on(pri), primaryContainer = over(tile, pri, 0.25f), onPrimaryContainer = text,
            secondary = pri, secondaryContainer = over(tile, pri, 0.18f), onSecondaryContainer = text,
            tertiary = Theme.color("accent-color", pri), tertiaryContainer = over(tile, pri, 0.12f), onTertiaryContainer = text,
            background = tile, surface = tile, surfaceContainerLow = over(tile, text, 0.03f), surfaceContainer = over(tile, text, 0.05f),
            surfaceContainerHigh = over(tile, text, 0.08f), surfaceContainerHighest = over(tile, text, 0.12f),
            onSurface = text, onSurfaceVariant = C.DIM, outline = over(tile, text, 0.4f), outlineVariant = over(tile, text, 0.12f),
        )
    }

    /** Vorgabe ohne Cover: --primary-color wie generateDefaultExpressiveSchemeColor. */
    private fun defaultScheme() = MassColors.scheme(C.PRIMARY, variant, Theme.dark)

    private fun updateScheme(force: Boolean = false) {
        if (!expressive) { if (force) { scheme = themeScheme(); paint() }; return }
        val pic = artUrl()
        if (!force && pic == schemeFor) return
        schemeFor = pic
        if (pic == null) { scheme = defaultScheme(); paint(); return }
        val probe = ImageView(ctx)
        Images.load(pic, probe, ctx.dpi(96)) { ok ->
            val bmp = (probe.drawable as? BitmapDrawable)?.bitmap
            val src = if (ok && bmp != null) sourceOf(bmp) else null
            post { if (schemeFor == pic) { scheme = src?.let { MassColors.scheme(it, variant, Theme.dark) } ?: defaultScheme(); paint() } }
        }
        if (force) { scheme = defaultScheme(); paint() }
    }

    private fun sourceOf(b: Bitmap): Int? = try {
        val s = Bitmap.createScaledBitmap(b, 48, 48, true)
        val px = IntArray(48 * 48); s.getPixels(px, 0, 48, 0, 0, 48, 48)
        if (s !== b) s.recycle()
        MassColors.source(px)
    } catch (e: Exception) { null }

    fun artUrl(): String? {
        val a = attrs()
        if (!active()) return null
        return a.optString("entity_picture_local").takeIf { it.isNotEmpty() && it != "null" }
            ?: a.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" }
    }

    private fun paint() {
        background = GradientDrawable().apply { setColor(if (expressive) scheme.background else C.TILE); cornerRadius = RAD }
        nav.background = GradientDrawable().apply { setColor(if (expressive) scheme.surfaceContainer else over(C.TILE, C.TEXT, 0.04f)) }
        buildNav()
        music.paint(); queue.paint(); players.paint(); if (section == "media_browser") browser.paint()
    }

    // ---------------- Reiter ----------------
    private val navIcons get() = mapOf("music_player" to "mdi:music", "queue" to "mdi:playlist-music", "media_browser" to "mdi:album", "players" to "mdi:speaker-multiple")

    private fun buildNav() {
        nav.removeAllViews()
        if (sections.size < 2) return
        nav.setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6))
        for (s in sections) {
            val sel = s == section
            val icon = IconView(ctx, 24, false).apply { set(navIcons[s], if (sel) scheme.onSecondaryContainer else scheme.onSurfaceVariant, false) }
            val tab = FrameLayout(ctx).apply {
                background = ripple(if (sel) scheme.secondaryContainer else Color.TRANSPARENT, RAD, scheme.onSurface)
                contentDescription = MassPlayerCard.tr(ctx, when (s) { "music_player" -> "player.header"; "queue" -> "queue.header"; "players" -> "players.header"; else -> "browser.card.favorites" })
                addView(icon, LayoutParams(-2, -2, Gravity.CENTER))
                setOnClickListener { if (section != s) { section = s; showSection(); buildNav() } }
            }
            nav.addView(tab, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = ctx.dpi(2); marginEnd = ctx.dpi(2) })
        }
    }

    private fun showSection() {
        music.root.visibility = if (section == "music_player") VISIBLE else GONE
        queue.root.visibility = if (section == "queue") VISIBLE else GONE
        players.root.visibility = if (section == "players") VISIBLE else GONE
        browser.root.visibility = if (section == "media_browser") VISIBLE else GONE
        when (section) {
            "music_player" -> music.render()
            "queue" -> { queue.render(); queue.refresh() }
            "players" -> { players.render(); players.loadGroupable() }
            "media_browser" -> browser.render()
        }
    }

    // ---------------- Bausteine ----------------
    fun ripple(fill: Int, radius: Float, on: Int): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(fill); cornerRadius = radius }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radius }
        return RippleDrawable(ColorStateList.valueOf(HaUi.alpha(on, 0.12f)), shape, mask)
    }

    fun ripple(fill: Int, radii: FloatArray, on: Int): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(fill); cornerRadii = radii }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadii = radii }
        return RippleDrawable(ColorStateList.valueOf(HaUi.alpha(on, 0.12f)), shape, mask)
    }

    fun radii(tl: Float, tr: Float, br: Float, bl: Float): FloatArray =
        floatArrayOf(ctx.dpf(tl), ctx.dpf(tl), ctx.dpf(tr), ctx.dpf(tr), ctx.dpf(br), ctx.dpf(br), ctx.dpf(bl), ctx.dpf(bl))

    fun text(size: Float, weight: Int, color: Int, lines: Int = 1): TextView = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size); typeface = Theme.typeface(weight); setTextColor(color); includeFontPadding = false
        maxLines = lines; ellipsize = TextUtils.TruncateAt.END
    }

    /** Runder Symbolknopf (mpc-button small/tonal). */
    fun iconButton(icon: String, sizeDp: Int, iconDp: Int, fill: Int, fg: Int, desc: String? = null, onClick: () -> Unit): FrameLayout =
        FrameLayout(ctx).apply {
            background = ripple(fill, ctx.dpf(sizeDp / 2f), fg)
            contentDescription = desc
            addView(IconView(ctx, iconDp, false).apply { set(icon, fg, false) }, LayoutParams(-2, -2, Gravity.CENTER))
            setOnClickListener { onClick() }
            layoutParams = ViewGroup.LayoutParams(ctx.dpi(sizeDp), ctx.dpi(sizeDp))
        }

    /** Kopf eines Abschnitts (section-header: 3.5em, primary-container, Titel groß). */
    fun header(title: String, start: View?, end: View?): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
        val slot = ctx.dpi(40)
        addView(FrameLayout(ctx).apply { minimumWidth = slot; start?.let { addView(it, LayoutParams(-2, -2, Gravity.CENTER)) } }, LinearLayout.LayoutParams(-2, slot))
        addView(text(if (expressive) 26f else 22f, 600, scheme.onPrimaryContainer).apply { gravity = Gravity.CENTER; this.text = title; tag = "title" },
            LinearLayout.LayoutParams(0, -2, 1f))
        addView(FrameLayout(ctx).apply { minimumWidth = slot; end?.let { addView(it, LayoutParams(-2, -2, Gravity.CENTER)) } }, LinearLayout.LayoutParams(-2, slot))
    }

    /**
     * 3.2.1b4/b6: Listen in der Karte scrollen selbst – die Seite (ScrollView) fing die senkrechte Geste sonst ab, weil
     * die Zeilen (anklickbar) das DOWN bekommen und die Seite beim ersten MOVE übernahm. Darum schon in
     * dispatchTouchEvent (vor den Kindern): solange die Liste in die Wischrichtung scrollen kann, behält sie die Geste.
     */
    private class TouchGuard {
        var lastY = 0f
        fun on(v: View, e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastY = e.rawY; v.parent?.requestDisallowInterceptTouchEvent(v.canScrollVertically(1) || v.canScrollVertically(-1)) }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - lastY; lastY = e.rawY
                    if (dy != 0f) v.parent?.requestDisallowInterceptTouchEvent(v.canScrollVertically(if (dy < 0) 1 else -1))
                }
            }
        }
    }

    fun innerScroll(): android.widget.ScrollView = object : android.widget.ScrollView(ctx) {
        val g = TouchGuard()
        override fun dispatchTouchEvent(e: MotionEvent): Boolean { g.on(this, e); return super.dispatchTouchEvent(e) }
    }.apply { isVerticalScrollBarEnabled = false }

    fun innerList(): ListView = object : ListView(ctx) {
        val g = TouchGuard()
        override fun dispatchTouchEvent(e: MotionEvent): Boolean { g.on(this, e); return super.dispatchTouchEvent(e) }
    }

    fun <V : View> V.detached(): V { (parent as? ViewGroup)?.removeView(this); return this }

    fun call(svc: String, data: JSONObject = JSONObject(), id: String = activeId) = p.callEntity(svc, id, data)

    fun massCall(svc: String, data: JSONObject, after: (() -> Unit)? = null) {
        val c = p.client ?: return
        val (d, s) = svc.split('.', limit = 2).let { it[0] to it[1] }
        c.request(JSONObject().put("type", "call_service").put("domain", d).put("service", s).put("service_data", data)) { _, _ -> after?.let { post(it) } }
    }

    // =================================================================================================================
    // Musik (sections/music-player.ts)
    // =================================================================================================================
    private inner class MusicSection {
        val root = FrameLayout(ctx)
        val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val artBox = FrameLayout(ctx)
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val bottom = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val size = MassPlayer.sectionCfg(card, "music_player").optJSONObject("layout")?.optString("artwork_size").takeIf { it in setOf("large", "medium", "small") } ?: "large"
        val spacious = MassPlayer.sectionCfg(card, "music_player").optJSONObject("layout")?.optString("controls_layout") == "spacious"
        val hideLabels = MassPlayer.sectionCfg(card, "music_player").optJSONObject("layout")?.optBoolean("hide_labels", false) ?: false
        val iconsCfg = MassPlayer.sectionCfg(card, "music_player").optJSONObject("layout")?.optJSONObject("icons")

        var posBase = 0.0; var posAt = 0L; var duration = 0.0; var playing = false
        val ticker = object : Runnable { override fun run() { tick(); if (playing) root.postDelayed(this, 1000) } }
        var lastArt: String? = "-"
        val progress = ProgressBar(ctx) { frac -> if (duration > 0 && has(2)) call("media_player.media_seek", JSONObject().put("seek_position", frac * duration)) }
        val volume = VolumeSlider(ctx) { pct -> call("media_player.volume_set", JSONObject().put("volume_level", (pct / 100.0 * 100).roundToInt() / 100.0), ent.volumeId) }
        val timeView = text(13f, 400, Color.WHITE)
        val nameView = text(13f, 700, Color.WHITE)
        val artistView = text(15f, 700, Color.WHITE)
        val titleView = text(20f, 500, Color.WHITE).apply { ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; isSingleLine = true; isSelected = true; setHorizontallyScrolling(true) }
        var inactiveMsg: String? = null

        init {
            root.addView(artBox, LayoutParams(-1, -1))
            artBox.addView(art, LayoutParams(-1, -1))
            root.addView(top, LayoutParams(-1, -2, Gravity.TOP))
            root.addView(bottom, LayoutParams(-1, -2, Gravity.BOTTOM))
            art.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, if (size == "large") 0f else RAD) } }
            art.clipToOutline = true
        }

        fun hid(item: String) = MassPlayer.hidden(card, ent, "music_player", item)

        fun paint() = render()

        fun stopTicker() { root.removeCallbacks(ticker) }

        fun tick() {
            if (duration <= 0) { progress.set(0f); timeView.text = ""; return }
            val pos = (posBase + if (playing) (System.currentTimeMillis() - posAt) / 1000.0 else 0.0).coerceIn(0.0, duration)
            progress.set((pos / duration).toFloat())
            timeView.text = "${MassPlayer.time(pos)} - ${MassPlayer.time(duration)}"
        }

        fun render() {
            if (section != "music_player") return
            val a = attrs(); val s = st(); val act = active()
            // Cover
            val pic = artUrl()
            if (pic != lastArt) {
                lastArt = pic
                if (pic == null) { art.setImageDrawable(null) } else Images.load(pic, art, ctx.dpi(640))
            }
            val artSize = when (size) { "medium" -> ctx.dpi(352); "small" -> ctx.dpi(224); else -> -1 }
            (art.layoutParams as LayoutParams).let { lp ->
                if (size == "large") { lp.width = -1; lp.height = -1; lp.gravity = Gravity.NO_GRAVITY; lp.topMargin = 0 }
                else { lp.width = artSize; lp.height = artSize; lp.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; lp.topMargin = ctx.dpi(if (size == "medium") 150 else 170) }
                art.layoutParams = lp
            }
            art.setBackgroundColor(if (pic == null) (if (expressive) scheme.surfaceContainerHigh else over(C.TILE, C.TEXT, 0.06f)) else Color.TRANSPARENT)
            if (pic == null) {
                // Platzhalter (Thumbnail.CLEFT): Notensymbol
                if (art.drawable == null) art.setImageDrawable(null)
            }
            renderTop(a, act)
            renderBottom(a, act, s)
            // Fortschritt
            duration = a.optDouble("media_duration", 0.0).takeIf { !it.isNaN() } ?: 0.0
            posBase = a.optDouble("media_position", 0.0).takeIf { !it.isNaN() } ?: 0.0
            posAt = WeatherMoreInfo.parseIso(a.optString("media_position_updated_at"))?.time ?: System.currentTimeMillis()
            playing = s?.state == "playing"
            root.removeCallbacks(ticker); tick(); if (playing && isAttachedToWindow) root.postDelayed(ticker, 1000)
        }

        /** Kopf mit Verlauf (#player-card-header::before): Playerwahl, Titel, Gruppen; Name, Künstler, Titel, Zeit, Fortschritt. */
        fun renderTop(a: JSONObject, act: Boolean) {
            top.removeAllViews()
            val blur = if (expressive) scheme.primaryContainer else C.TILE
            top.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(HaUi.alpha(blur, 0.78f), HaUi.alpha(blur, 0.62f), HaUi.alpha(blur, 0.36f), HaUi.alpha(blur, 0f)))
            val fg = if (expressive) scheme.onPrimaryContainer else C.TEXT
            if (!hid("header")) {
                val sel = if (hid("player_selector") || ents.size < 2) null else iconButton("mdi:speaker", 36, 20, if (expressive) scheme.primaryContainer else over(C.TILE, C.TEXT, 0.08f), fg) { pickPlayer(it0()) }
                val members = a.optJSONArray("group_members")?.let { g -> (0 until g.length()).map { g.optString(it) } } ?: emptyList()
                val grp = if (!hid("group_selector") && members.size > 1) iconButton("mdi:speaker-multiple", 36, 20, if (expressive) scheme.primaryContainer else over(C.TILE, C.TEXT, 0.08f), fg) { groupMenu(it0(), members) } else null
                top.addView(header(if (hid("header_title")) "" else MassPlayerCard.tr(ctx, "player.header"), sel, grp).apply {
                    (findViewWithTag<TextView>("title"))?.setTextColor(if (expressive) scheme.primary else C.TEXT)
                }, LinearLayout.LayoutParams(-1, ctx.dpi(56)))
            } else top.addView(View(ctx), LinearLayout.LayoutParams(-1, ctx.dpi(8)))
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(28), 0, ctx.dpi(28), ctx.dpi(12)) }
            if (!hid("player_name")) box.addView(nameView.detached().apply { setTextColor(fg); text = name(ent); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2))
            if (!hid("track_artist")) {
                val artist = if (act) a.optString("media_artist").takeIf { it != "null" }.orEmpty()
                    else inactiveMsg ?: MassPlayerCard.trList(ctx, "player.messages.inactive").randomOrNull().also { inactiveMsg = it }.orEmpty()
                if (act) inactiveMsg = null
                box.addView(artistView.detached().apply { setTextColor(fg); text = artist; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(4) })
            }
            if (!hid("track_title")) {
                val t = if (act) MassPlayer.titleLine(a.optString("media_title").takeIf { it != "null" }.orEmpty(),
                    a.optString("media_album_name").takeIf { it != "null" }, hid("track_album")) else MassPlayerCard.tr(ctx, "player.title.inactive")
                box.addView(titleView.detached().apply { setTextColor(if (expressive) scheme.primary else C.TEXT); if (text.toString() != t) text = t; gravity = Gravity.CENTER; isSelected = true },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(2) })
            }
            val showBar = !hid("track_progress_bar"); val showTime = !hid("track_progress_time")
            if (showTime) box.addView(timeView.detached().apply { setTextColor(fg); gravity = Gravity.CENTER; alpha = if (act) 1f else 0f }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(4) })
            if (showBar) box.addView(progress.detached().apply {
                track = HaUi.alpha(if (expressive) scheme.onPrimaryContainer else C.TEXT, 0.25f); fill = if (expressive) scheme.primary else C.PRIMARY
                alpha = if (act) 1f else 0f; isEnabled = act
            }, LinearLayout.LayoutParams(-1, ctx.dpi(20)).apply { topMargin = ctx.dpi(4) })
            // Lesbarkeit auf hellen Covern: das Original legt einen Weichzeichner (backdrop-filter) unter den Kopf;
            // hier ein weicher Schatten in der Kopffarbe hinter den Texten
            for (v in listOf(nameView, artistView, titleView, timeView)) v.setShadowLayer(ctx.dpf(6f), 0f, 0f, HaUi.alpha(blur, 0.9f))
            top.addView(box, LinearLayout.LayoutParams(-1, -2))
        }

        fun it0(): View = top

        /** Unten (.media-controls): Steuerung und Lautstärke über Verlauf. */
        fun renderBottom(a: JSONObject, act: Boolean, s: EntityState?) {
            bottom.removeAllViews()
            val blur = if (expressive) scheme.primaryContainer else C.TILE
            bottom.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(HaUi.alpha(blur, 0.78f), HaUi.alpha(blur, 0.62f), HaUi.alpha(blur, 0.36f), HaUi.alpha(blur, 0f)))
            bottom.setPadding(ctx.dpi(12), ctx.dpi(24), ctx.dpi(12), ctx.dpi(10))
            val playingNow = s?.state == "playing"
            val f = feats()
            val upperFill = if (expressive) scheme.secondaryContainer else over(C.TILE, C.TEXT, 0.08f)
            val upperFg = if (expressive) scheme.onSecondaryContainer else C.TEXT
            // --- obere Reihe: Zurück, Play/Pause, Weiter (expressive) bzw. mit Zufall/Wiederholen (normal)
            val upper = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            fun big(icon: String, w: Int, rad: FloatArray, fill: Int, fg: Int, desc: String, enabled: Boolean, onClick: () -> Unit) = FrameLayout(ctx).apply {
                background = ripple(fill, rad, fg); contentDescription = desc; isEnabled = enabled; alpha = if (enabled) 1f else 0.5f
                elevation = ctx.dpf(1f)
                addView(IconView(ctx, if (w > 60) 52 else 40, false).apply { set(icon, fg, false) }, LayoutParams(-2, -2, Gravity.CENTER))
                setOnClickListener { onClick() }
                layoutParams = LinearLayout.LayoutParams(ctx.dpi(w), ctx.dpi(64)).apply { marginStart = ctx.dpi(2); marginEnd = ctx.dpi(2) }
            }
            val prev = big("mdi:skip-previous", 48, radii(36f, 18f, 18f, 36f), upperFill, upperFg, MassPlayerCard.tr(ctx, "player.controls.previous"), act) { call("media_player.media_previous_track") }
            val ppFill = if (expressive) (if (playingNow) scheme.primary else scheme.primaryContainer) else C.PRIMARY
            val ppFg = if (expressive) (if (playingNow) scheme.onPrimary else scheme.onPrimaryContainer) else M3.on(C.PRIMARY)
            val pp = big(if (playingNow) "mdi:pause" else "mdi:play", if (playingNow) 96 else 110, radii(18f, 18f, 18f, 18f), ppFill, ppFg,
                MassPlayerCard.tr(ctx, "player.controls.play_pause"), act) { call("media_player.media_play_pause") }.apply { elevation = ctx.dpf(2f) }
            val next = big("mdi:skip-next", 48, radii(18f, 36f, 36f, 18f), upperFill, upperFg, MassPlayerCard.tr(ctx, "player.controls.next"), act) { call("media_player.media_next_track") }
            val shuffleOn = a.optBoolean("shuffle"); val rep = a.optString("repeat", "off")
            if (!expressive) {
                fun small(icon: String, on: Boolean, desc: String, click: () -> Unit) = iconButton(icon, 44, 24, if (on) over(C.TILE, C.PRIMARY, 0.25f) else Color.TRANSPARENT, if (on) C.PRIMARY else C.TEXT, desc, click)
                    .apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) }; isEnabled = act; alpha = if (act) 1f else 0.5f }
                val sh = if (!hid("shuffle_button")) small(if (shuffleOn) "mdi:shuffle" else "mdi:shuffle-disabled", shuffleOn, MassPlayerCard.tr(ctx, "player.controls.shuffle")) { call("media_player.shuffle_set", JSONObject().put("shuffle", !shuffleOn)) } else null
                val rp = if (!hid("repeat_button")) small(MassPlayer.repeatIcon(rep), rep != "off", MassPlayerCard.tr(ctx, "player.controls.repeat")) { call("media_player.repeat_set", JSONObject().put("repeat", MassPlayer.nextRepeat(rep))) } else null
                if (spacious) { sh?.let { upper.addView(it) }; upper.addView(prev) } else { upper.addView(prev); sh?.let { upper.addView(it) } }
                upper.addView(pp); upper.addView(next); rp?.let { upper.addView(it) }
                bottom.addView(upper, LinearLayout.LayoutParams(-2, -2))
            } else {
                upper.addView(prev); upper.addView(pp); upper.addView(next)
                bottom.addView(upper, LinearLayout.LayoutParams(-2, -2))
                // --- untere Leiste (#player-controls-lower): Ein/Aus, Zufall, Wiederholen, Favorit
                val lower = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(6), ctx.dpi(6), ctx.dpi(6), ctx.dpi(6))
                    background = GradientDrawable().apply { setColor(HaUi.alpha(scheme.background, 0.4f)); cornerRadius = ctx.dpf(24f) }
                }
                val showLabel = !hideLabels && (iconsCfg?.optJSONObject("power")?.optBoolean("label", true) ?: true)
                val narrow = width in 1 until ctx.dpi(480)
                data class Low(val icon: String, val label: String, val on: Boolean, val click: () -> Unit)
                val items = ArrayList<Low>()
                if (!hid("power_button") && has(128) && has(256)) items += Low("mdi:power", "player.controls.power", false) { call("media_player.toggle") }
                if (!hid("shuffle_button")) items += Low(if (shuffleOn) "mdi:shuffle" else "mdi:shuffle-disabled", "player.controls.shuffle", shuffleOn) { call("media_player.shuffle_set", JSONObject().put("shuffle", !shuffleOn)) }
                if (!hid("repeat_button")) items += Low(MassPlayer.repeatIcon(rep), "player.controls.repeat", rep != "off") { call("media_player.repeat_set", JSONObject().put("repeat", MassPlayer.nextRepeat(rep))) }
                if (!hid("favorite_button")) items += Low(if (favorite) "mdi:heart" else "mdi:heart-plus-outline", "player.controls.favorite", favorite) { toggleFavorite() }
                items.forEachIndexed { i, it ->
                    val first = i == 0; val last = i == items.size - 1
                    val r = if (it.on) radii(20f, 20f, 20f, 20f) else radii(if (first) 24f else 8f, if (last) 24f else 8f, if (last) 24f else 8f, if (first) 24f else 8f)
                    val fill = if (it.on) scheme.secondaryContainer else scheme.surfaceContainerHighest
                    val fg = if (it.label == "player.controls.favorite" && it.on) scheme.tertiary else if (it.on) scheme.onSecondaryContainer else scheme.onSurfaceVariant
                    val b = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                        background = ripple(fill, r, fg); elevation = ctx.dpf(if (it.on) 2f else 1f)
                        setPadding(ctx.dpi(if (showLabel) 8 else 12), 0, ctx.dpi(12), 0)
                        contentDescription = MassPlayerCard.tr(ctx, it.label)
                        addView(IconView(ctx, if (narrow) 16 else 24, false).apply { set(it.icon, fg, false) })
                        if (showLabel) addView(text(if (narrow) 10f else 14f, 500, fg).apply { text = MassPlayerCard.tr(ctx, it.label) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(4) })
                        setOnClickListener { _ -> it.click() }
                        isEnabled = act || it.icon == "mdi:power"; alpha = if (isEnabled) 1f else 0.5f
                    }
                    lower.addView(b, LinearLayout.LayoutParams(-2, ctx.dpi(40)).apply { if (i > 0) marginStart = ctx.dpi(2) })
                }
                if (items.isNotEmpty()) bottom.addView(lower, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) })
            }
            // --- Lautstärke (volume-row)
            val volSt = st(ent.volumeId)
            val canVol = has(4, ent.volumeId)
            if (canVol && !hid("volume") || (!expressive && (!hid("power_button") || !hid("favorite_button")))) {
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val plainFg = if (expressive) scheme.onPrimaryContainer else C.PRIMARY
                fun plain(icon: String, desc: String, click: () -> Unit) = iconButton(icon, 44, 26, Color.TRANSPARENT, plainFg, desc, click)
                if (!expressive && !hid("power_button")) row.addView(plain("mdi:power", MassPlayerCard.tr(ctx, "player.controls.power")) { call("media_player.toggle") })
                if (canVol && !hid("volume")) {
                    val vol = (volSt?.attrs?.optDouble("volume_level", 0.0)?.takeIf { !it.isNaN() } ?: 0.0) * 100
                    volume.max = ent.maxVolume; volume.dots = expressive
                    volume.track = if (expressive) scheme.secondaryContainer else over(C.TILE, C.TEXT, 0.12f)
                    volume.fill = if (expressive) scheme.primary else C.PRIMARY
                    volume.dotIn = if (expressive) scheme.onPrimary else 0; volume.dotOut = if (expressive) scheme.onSecondaryContainer else 0
                    volume.set(vol)
                    row.addView(volume.detached(), LinearLayout.LayoutParams(0, ctx.dpi(40), 1f).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) })
                } else row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                val muted = volSt?.attrs?.optBoolean("is_volume_muted") == true
                if (!hid("mute_button") && has(8, ent.volumeId)) row.addView(plain(if (muted) "mdi:volume-mute" else "mdi:volume-high", "mute") {
                    call("media_player.volume_mute", JSONObject().put("is_volume_muted", !muted), ent.volumeId)
                })
                if (!expressive && !hid("favorite_button")) row.addView(plain(if (favorite) "mdi:heart" else "mdi:heart-plus-outline", MassPlayerCard.tr(ctx, "player.controls.favorite")) { toggleFavorite() })
                bottom.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(8) })
            }
        }

        // Favorit: aktueller Eintrag der Warteschlange (actionGetCurrentItem)
        var favorite = false
        var favFor: String? = null
        fun loadFavorite() {
            val cid = attrs().optString("media_content_id")
            if (cid == favFor || !active()) return
            favFor = cid
            val id = activeId
            p.client?.request(JSONObject().put("type", "call_service").put("domain", "mass_queue").put("service", "get_queue_items")
                .put("service_data", JSONObject().put("entity", id).put("limit_before", 1).put("limit_after", 1)).put("return_response", true)) { ok, msg ->
                if (!ok) return@request
                val items = MassPlayer.parseQueue(msg.optJSONObject("result")?.optJSONObject("response"), id)
                val cur = items.firstOrNull { it.contentId == cid }
                post { if (id == activeId) { val f = cur?.favorite ?: false; if (f != favorite) { favorite = f; render() } } }
            }
        }

        /** actionAddFavorite: Taste „Favorit“ des Geräts (Music Assistant), actionRemoveFavorite: mass_queue.unfavorite_current_item. */
        fun toggleFavorite() {
            if (favorite) {
                massCall("mass_queue.unfavorite_current_item", JSONObject().put("entity", activeId))
            } else {
                val dev = Registry.deviceOf(activeId)
                val btn = dev?.let { d -> Registry.deviceEntities()[d]?.firstOrNull { it.startsWith("button.") && Registry.platformOf(it) == "music_assistant" } }
                if (btn != null) p.callEntity("button.press", btn)
            }
            favorite = !favorite; render()
        }

        /** player-selector-menu: Liste der Player. */
        fun pickPlayer(anchor: View) {
            val menu = PopupMenu(ctx, anchor, Gravity.START)
            ents.forEachIndexed { i, e -> menu.menu.add(0, i, i, (if (e.id == activeId) "• " else "") + name(e)).isEnabled = available(e.id) }
            menu.setOnMenuItemClickListener { mi -> ents.getOrNull(mi.itemId)?.let { select(it.id) }; true }
            menu.show()
        }

        /** grouped-player-menu: gruppierte Player mit Lautstärke – hier als Liste mit Trennen. */
        fun groupMenu(anchor: View, members: List<String>) {
            val menu = PopupMenu(ctx, anchor, Gravity.END)
            members.forEachIndexed { i, id ->
                val n = st(id)?.let { Ha.friendly(it, id) } ?: id
                val v = st(id)?.attrs?.optDouble("volume_level", Double.NaN)?.takeIf { !it.isNaN() }?.let { " · ${(it * 100).roundToInt()} %" }.orEmpty()
                menu.menu.add(0, i, i, n + v)
            }
            menu.setOnMenuItemClickListener { mi -> members.getOrNull(mi.itemId)?.takeIf { it != activeId }?.let { p.callEntity("media_player.unjoin", it) }; true }
            menu.show()
        }
    }

    // =================================================================================================================
    // Warteschlange (sections/player-queue.ts, components/media-row)
    // =================================================================================================================
    private inner class QueueSection {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val list = innerList().apply { divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT); dividerHeight = ctx.dpi(4); selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT); isVerticalScrollBarEnabled = false }
        val listBox = FrameLayout(ctx)
        var items: List<MassPlayer.QItem> = emptyList()
        var loading = false
        var scrolled: String? = null
        var playingIdx = -1
        val timer = object : Runnable { override fun run() { if (section == "queue" && isAttachedToWindow) { refresh(); root.postDelayed(this, 30_000) } } }
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(i: Int) = items[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convert: View?, parent: ViewGroup?): View = row(i, convert as? LinearLayout)
        }

        init { list.adapter = adapter; listBox.addView(list, FrameLayout.LayoutParams(-1, -1)) }

        fun hid(item: String) = MassPlayer.hidden(card, ent, "queue", item)

        fun stopTimer() { root.removeCallbacks(timer) }

        fun paint() = render()

        fun render() {
            root.removeAllViews()
            root.setBackgroundColor(if (expressive) scheme.primaryContainer else Color.TRANSPARENT)
            if (!hid("header")) {
                val clear = if (!hid("clear_queue_button")) iconButton("mdi:playlist-remove", 36, 20, if (expressive) scheme.secondaryContainer else over(C.TILE, C.TEXT, 0.08f),
                    if (expressive) scheme.onSecondaryContainer else C.TEXT, "clear") { call("media_player.clear_playlist"); items = emptyList(); notifyRows(); root.postDelayed({ refresh() }, 800) } else null
                root.addView(header(if (hid("header_title")) "" else MassPlayerCard.tr(ctx, "queue.header"), null, clear), LinearLayout.LayoutParams(-1, ctx.dpi(56)))
            }
            listBox.background = GradientDrawable().apply { setColor(if (expressive) scheme.background else C.TILE); cornerRadii = floatArrayOf(RAD, RAD, RAD, RAD, 0f, 0f, 0f, 0f) }
            listBox.setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), 0)
            (listBox.parent as? ViewGroup)?.removeView(listBox)
            root.addView(listBox, LinearLayout.LayoutParams(-1, 0, 1f))
            notifyRows()
        }

        fun notifyRows() {
            playingIdx = MassPlayer.playingIndex(items, attrs().optString("media_content_id"))
            adapter.notifyDataSetChanged()
            val key = activeId + "|" + items.getOrNull(playingIdx)?.id
            if (playingIdx >= 0 && scrolled != key) { scrolled = key; list.post { list.setSelectionFromTop(playingIdx, 0) } }
        }

        fun refresh() {
            if (loading || section != "queue") return
            val c = p.client ?: return
            val id = activeId
            loading = true
            root.removeCallbacks(timer); root.postDelayed(timer, 30_000)
            c.request(JSONObject().put("type", "call_service").put("domain", "mass_queue").put("service", "get_queue_items")
                .put("service_data", JSONObject().put("entity", id).put("limit_before", 50).put("limit_after", 200)).put("return_response", true)) { ok, msg ->
                post {
                    loading = false
                    if (id != activeId) return@post
                    items = if (ok) MassPlayer.parseQueue(msg.optJSONObject("result")?.optJSONObject("response"), id) else emptyList()
                    notifyRows()
                }
            }
        }

        private fun act(svc: String, qid: String) {
            massCall("mass_queue.$svc", JSONObject().put("entity", activeId).put("queue_item_id", qid)) { root.postDelayed({ refresh() }, 300) }
        }

        fun row(i: Int, reuse: LinearLayout?): View {
            val it = items[i]
            val showCovers = MassPlayer.sectionCfg(card, "queue").optBoolean("show_album_covers", true) && !hid("album_covers")
            val showArtist = MassPlayer.sectionCfg(card, "queue").optBoolean("show_artist_names", true) && !hid("artist_names")
            val isPlaying = i == playingIdx
            val (buttons, moveUp) = MassPlayer.rowButtons(i, playingIdx)
            val past = !buttons && !isPlaying
            val fg = if (isPlaying) (if (expressive) scheme.onSecondaryContainer else C.TEXT) else (if (expressive) scheme.onSurface else C.TEXT)
            val r = reuse ?: LinearLayout(ctx)
            r.removeAllViews()
            r.orientation = LinearLayout.HORIZONTAL; r.gravity = Gravity.CENTER_VERTICAL
            r.setPadding(ctx.dpi(6), ctx.dpi(3), ctx.dpi(8), ctx.dpi(3))
            r.minimumHeight = ctx.dpi(56)
            val fill = when { isPlaying -> if (expressive) scheme.secondaryContainer else over(C.TILE, C.PRIMARY, 0.18f); expressive -> scheme.surface; else -> Color.TRANSPARENT }
            r.background = ripple(fill, if (expressive) RAD else ctx.dpf(11f), fg)
            r.alpha = if (past) 0.55f else 1f
            if (showCovers) {
                val img = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(8f)) } }
                    setBackgroundColor(if (expressive) scheme.surfaceContainerHigh else over(C.TILE, C.TEXT, 0.06f))
                }
                Images.load(it.image, img, ctx.dpi(50))
                r.addView(img, LinearLayout.LayoutParams(ctx.dpi(50), ctx.dpi(50)).apply { marginEnd = ctx.dpi(12) })
            }
            val tx = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(text(16f, if (isPlaying) 600 else 400, fg).apply { text = it.title.ifEmpty { it.contentId } })
            if (showArtist && it.artist.isNotEmpty()) tx.addView(text(14f, 400, if (isPlaying) fg else (if (expressive) scheme.onSurfaceVariant else C.DIM)).apply { text = it.artist })
            r.addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            if (buttons && !hid("action_buttons")) {
                val bFill = if (expressive) scheme.secondaryContainer else over(C.TILE, C.TEXT, 0.08f)
                val bFg = if (expressive) scheme.onSecondaryContainer else C.TEXT
                val group = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                data class B(val icon: String, val svc: String, val hide: String)
                val bs = buildList {
                    if (moveUp) { add(B("mdi:arrow-collapse-up", "move_queue_item_next", "move_next_button")); add(B("mdi:arrow-up", "move_queue_item_up", "move_up_button")) }
                    add(B("mdi:arrow-down", "move_queue_item_down", "move_down_button")); add(B("mdi:close", "remove_queue_item", "remove_button"))
                }.filter { b -> !hid(b.hide) }
                bs.forEachIndexed { k, b ->
                    val first = k == 0; val last = k == bs.size - 1
                    val rr = radii(if (first) 24f else 8f, if (last) 24f else 8f, if (last) 24f else 8f, if (first) 24f else 8f)
                    group.addView(FrameLayout(ctx).apply {
                        background = ripple(bFill, rr, bFg)
                        addView(IconView(ctx, 18, false).apply { set(b.icon, bFg, false) }, LayoutParams(-2, -2, Gravity.CENTER))
                        setOnClickListener { _ -> act(b.svc, it.id) }
                    }, LinearLayout.LayoutParams(ctx.dpi(38), ctx.dpi(38)).apply { if (k > 0) marginStart = ctx.dpi(2) })
                }
                r.addView(group, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) })
            }
            r.setOnClickListener { _ -> act("play_queue_item", it.id) }
            r.layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
            return r
        }
    }

    // =================================================================================================================
    // Player (sections/players.ts, components/player-row)
    // =================================================================================================================
    private inner class PlayersSection {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = innerScroll().apply { addView(listBox, ViewGroup.LayoutParams(-1, -2)) }
        var canGroup: List<String> = emptyList()
        var groupFor: String? = null
        val ids = HashMap<String, String>()

        fun hid(item: String) = MassPlayer.hidden(card, ent, "players", item)

        fun paint() = render()

        /** active-player.ts playerCanGroupWith: mass_queue/get_info can_group_with ∩ player_id der Karten-Player. */
        fun loadGroupable() {
            val c = p.client ?: return
            val id = activeId
            if (groupFor == id) return
            groupFor = id
            fun info(eid: String, cb: (JSONObject?) -> Unit) = c.request(JSONObject().put("type", "mass_queue/get_info").put("entity_id", eid)) { ok, msg -> cb(if (ok) msg.optJSONObject("result") else null) }
            info(id) { me ->
                val can = me?.optJSONArray("can_group_with")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
                if (can.isEmpty()) return@info
                val others = ents.map { it.id }.filter { it != id && available(it) }
                var left = others.size
                val res = ArrayList<String>()
                others.forEach { o ->
                    val known = ids[o]
                    if (known != null) { if (known in can) synchronized(res) { res += o }; if (--left == 0) done(id, res) }
                    else info(o) { oi -> oi?.optString("player_id")?.let { pid -> ids[o] = pid; if (pid in can) synchronized(res) { res += o } }; if (--left == 0) done(id, res) }
                }
            }
        }

        private fun done(id: String, res: List<String>) = post { if (id == activeId) { canGroup = res.toList(); render() } }

        fun render() {
            root.removeAllViews()
            root.setBackgroundColor(if (expressive) scheme.primaryContainer else Color.TRANSPARENT)
            if (!hid("header")) root.addView(header(if (hid("header_title")) "" else MassPlayerCard.tr(ctx, "players.header"), null, null), LinearLayout.LayoutParams(-1, ctx.dpi(56)))
            val box = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { setColor(if (expressive) scheme.background else C.TILE); cornerRadii = floatArrayOf(RAD, RAD, RAD, RAD, 0f, 0f, 0f, 0f) }
                setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), 0)
            }
            (scroll.parent as? ViewGroup)?.removeView(scroll)
            box.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            root.addView(box, LinearLayout.LayoutParams(-1, 0, 1f))
            listBox.removeAllViews()
            val members = attrs().optJSONArray("group_members")?.let { g -> (0 until g.length()).map { g.optString(it) } } ?: emptyList()
            val allowJoin = attrs().has("group_members")
            for (e in ents) listBox.addView(row(e, members, allowJoin), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(4) })
        }

        fun row(e: MassPlayer.Ent, members: List<String>, allowJoin: Boolean): View {
            val sel = e.id == activeId
            val s = st(e.id)
            val fg = if (sel) (if (expressive) scheme.onSecondaryContainer else C.TEXT) else (if (expressive) scheme.onSurface else C.TEXT)
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(60)
                setPadding(ctx.dpi(6), ctx.dpi(4), ctx.dpi(8), ctx.dpi(4))
                background = ripple(if (sel) (if (expressive) scheme.secondaryContainer else over(C.TILE, C.PRIMARY, 0.18f)) else (if (expressive) scheme.surface else Color.TRANSPARENT),
                    if (expressive) RAD else ctx.dpf(11f), fg)
                isEnabled = s != null && s.state != "unavailable"; alpha = if (isEnabled) 1f else 0.5f
                setOnClickListener { select(e.id) }
            }
            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(8f)) } }
            }
            val pic = s?.attrs?.let { a -> a.optString("entity_picture_local").takeIf { it.isNotEmpty() && it != "null" } ?: a.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" } }
            val iconBox = FrameLayout(ctx)
            if (pic != null) { Images.load(pic, img, ctx.dpi(56)); iconBox.addView(img, FrameLayout.LayoutParams(-1, -1)) }
            else iconBox.addView(IconView(ctx, 40, false).apply { set("mdi:headphones", if (expressive) scheme.primary else C.PRIMARY, false) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            r.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)).apply { marginEnd = ctx.dpi(16) })
            r.addView(text(16f, if (sel) 600 else 400, fg).apply { text = name(e) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (active(e) && s?.state == "playing") r.addView(AudioBars(ctx, listOf(scheme.tertiary, scheme.secondary, scheme.primary).let { if (expressive) it else List(3) { C.DIM } }),
                LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(22)).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
            if (!sel && !hid("action_buttons")) {
                val bFill = if (expressive) scheme.secondaryContainer else over(C.TILE, C.TEXT, 0.08f)
                val bFg = if (expressive) scheme.onSecondaryContainer else C.TEXT
                if (!hid("join_button") && e.id in canGroup && allowJoin && s?.attrs?.has("group_members") == true) {
                    val joined = e.id in members
                    r.addView(iconButton(if (joined) "mdi:link-off" else "mdi:link", 32, 18, bFill, bFg, "join") {
                        if (joined) p.callEntity("media_player.unjoin", e.id)
                        else p.callEntity("media_player.join", activeId, JSONObject().put("group_members", JSONArray().put(e.id)))
                    }.apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { marginStart = ctx.dpi(8) } })
                }
                if (!hid("transfer_button")) r.addView(iconButton("mdi:swap-horizontal", 32, 18, bFill, bFg, "transfer") {
                    p.callEntity("music_assistant.transfer_queue", e.id, JSONObject().put("source_player", activeId))
                    select(e.id)
                }.apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { marginStart = ctx.dpi(8) } })
            }
            return r
        }
    }


    // =================================================================================================================
    // Medienbrowser (sections/media-browser.ts, controller/browser.ts, media-browser-cards, browser-collection-view)
    // =================================================================================================================
    private inner class BrowserSection {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val cfg = MassPlayer.sectionCfg(card, "media_browser")
        val columns = cfg.optInt("columns", 2).coerceIn(1, 4)
        val defaultEnqueue = MassPlayer.enqueueOption(cfg.optString("default_enqueue_option", "play_now"))
        val showArtist = cfg.optBoolean("show_artist_subtitles", true)
        var mode = cfg.optString("default_section", "favorites").takeIf { it in MassPlayer.BROWSER_MODES } ?: "favorites"
        /** Ebenen: null = Übersicht der Kategorien, sonst Kategorie bzw. Sammlung. */
        val stack = ArrayList<Level>()
        val cats = HashMap<String, List<MassPlayer.Cat>>()
        val loadingModes = HashSet<String>()
        var loadedFor: String? = null
        var entries: JSONObject? = null
        var searchTerm = ""
        var searchType = "track"
        var searchResult: List<MassPlayer.BItem>? = null
        var searching = false
        val body = FrameLayout(ctx)

        inner class Level(val title: String, val items: List<MassPlayer.BItem>? = null, val collection: MassPlayer.BItem? = null)

        fun hid(item: String) = MassPlayer.hidden(card, ent, "media_browser", item)

        fun paint() = render()

        fun reset() { cats.clear(); loadingModes.clear(); entries = null; loadedFor = null; stack.clear(); searchResult = null }

        /** mass_queue/get_info: Konfigurationseinträge (music_assistant für get_library, mass_queue für Titel-Listen). */
        fun withEntries(cb: (JSONObject) -> Unit) {
            entries?.let { cb(it); return }
            val id = activeId
            p.client?.request(JSONObject().put("type", "mass_queue/get_info").put("entity_id", id)) { ok, msg ->
                val e = if (ok) msg.optJSONObject("result")?.optJSONObject("entries") else null
                post { if (id == activeId && e != null) { entries = e; cb(e) } }
            }
        }

        fun service(domain: String, svc: String, data: JSONObject, cb: (JSONObject?) -> Unit) {
            val id = activeId
            p.client?.request(JSONObject().put("type", "call_service").put("domain", domain).put("service", svc).put("service_data", data).put("return_response", true)) { ok, msg ->
                post { if (id == activeId) cb(if (ok) msg.optJSONObject("result")?.optJSONObject("response") else null) }
            }
        }

        /** generateAllFavorites / Recents / Recommendations: je Medientyp eine Kachel. */
        fun load(m: String) {
            if (loadedFor != activeId) { reset(); loadedFor = activeId }
            if (cats.containsKey(m) || !loadingModes.add(m)) return
            if (m == "recommendations") {
                service("mass_queue", "get_recommendations", JSONObject().put("entity", activeId)) { r ->
                    cats[m] = MassPlayer.parseRecommendations(r); loadingModes.remove(m); if (mode == m) render()
                }
                return
            }
            val sub = cfg.optJSONObject(m) ?: JSONObject()
            if (!sub.optBoolean("enabled", true)) { cats[m] = emptyList(); loadingModes.remove(m); return }
            withEntries { e ->
                val res = java.util.concurrent.ConcurrentHashMap<String, List<MassPlayer.BItem>>()
                val types = MassPlayer.MEDIA_TYPES.filter { t -> (sub.optJSONObject(MassPlayer.plural(t))?.optBoolean("enabled", true)) ?: true }
                var left = types.size
                if (left == 0) { cats[m] = emptyList(); loadingModes.remove(m); return@withEntries }
                for (t in types) {
                    val tc = sub.optJSONObject(MassPlayer.plural(t)) ?: JSONObject()
                    val data = JSONObject().put("config_entry_id", e.optString("music_assistant")).put("media_type", t).put("limit", tc.optInt("limit", 25))
                    if (m == "favorites") { if (tc.optBoolean("favorites_only", true)) data.put("favorite", true); sub.optString("sort_order").takeIf { it.isNotEmpty() && !sub.isNull("sort_order") }?.let { data.put("order_by", it) } }
                    else data.put("order_by", sub.optString("sort_order").takeIf { it.isNotEmpty() && !sub.isNull("sort_order") } ?: "last_played_desc")
                    service("music_assistant", "get_library", data) { r ->
                        res[t] = MassPlayer.parseItems(r?.optJSONArray("items"))
                        if (--left == 0) {
                            cats[m] = MassPlayer.MEDIA_TYPES.mapNotNull { k -> res[k]?.takeIf { it.isNotEmpty() }?.let { MassPlayer.Cat(k, "browser.sections.$k", it) } }
                            loadingModes.remove(m); if (mode == m) render()
                        }
                    }
                }
            }
        }

        fun title(): String = when {
            mode == "search" -> ""
            stack.isNotEmpty() -> stack.last().title
            else -> MassPlayerCard.tr(ctx, "browser.card.$mode")
        }

        fun render() {
            root.removeAllViews()
            root.setBackgroundColor(if (expressive) scheme.primaryContainer else Color.TRANSPARENT)
            val fill = if (expressive) scheme.secondaryContainer else over(C.TILE, C.TEXT, 0.08f)
            val fg = if (expressive) scheme.onSecondaryContainer else C.TEXT
            if (!hid("header")) {
                val back = if ((stack.isNotEmpty() || mode == "search") && !hid("back_button")) iconButton("mdi:arrow-left", 36, 20, fill, fg, "back") { back() } else null
                val end = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                if (!hid("filter_button") && mode != "search") end.addView(iconButton("mdi:filter-variant", 36, 20, fill, fg, "filter") { filterMenu(end) }
                    .apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)) })
                if (!hid("search_button") && mode != "search") end.addView(iconButton("mdi:magnify", 36, 20, fill, fg, "search") { openSearch() }
                    .apply { layoutParams = LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(6) } })
                val h = header(if (hid("header_title")) "" else title(), back, end)
                if (mode == "search") {
                    // Suchfeld statt Titel (renderSearchBar): Text, Medientyp, Bibliothek
                    val t = h.findViewWithTag<TextView>("title")
                    val idx = h.indexOfChild(t); h.removeView(t)
                    val edit = android.widget.EditText(ctx).apply {
                        setText(searchTerm); hint = MassPlayerCard.tr(ctx, "browser.search.placeholder"); isSingleLine = true
                        setTextColor(scheme.onSurface); setHintTextColor(scheme.onSurfaceVariant); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
                        background = GradientDrawable().apply { setColor(if (expressive) scheme.surfaceContainerHigh else over(C.TILE, C.TEXT, 0.06f)); cornerRadius = ctx.dpf(20f) }
                        setPadding(ctx.dpi(16), ctx.dpi(6), ctx.dpi(16), ctx.dpi(6))
                        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                        setOnEditorActionListener { v, _, _ -> searchTerm = v.text.toString(); search(); true }
                    }
                    h.addView(edit, idx, LinearLayout.LayoutParams(0, ctx.dpi(40), 1f).apply { marginStart = ctx.dpi(8); marginEnd = ctx.dpi(8) })
                    (h.getChildAt(h.childCount - 1) as? FrameLayout)?.let { slot ->
                        slot.removeAllViews()
                        slot.addView(iconButton(MassPlayer.TYPE_ICONS[searchType] ?: "mdi:music", 36, 20, fill, fg, "type") { typeMenu(slot) }, LayoutParams(ctx.dpi(36), ctx.dpi(36), Gravity.CENTER))
                    }
                    if (searchTerm.isEmpty()) edit.post { edit.requestFocus() }
                }
                root.addView(h, LinearLayout.LayoutParams(-1, ctx.dpi(56)))
            }
            body.removeAllViews()
            body.background = GradientDrawable().apply { setColor(if (expressive) scheme.background else C.TILE); cornerRadii = floatArrayOf(RAD, RAD, RAD, RAD, 0f, 0f, 0f, 0f) }
            body.setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), 0)
            (body.parent as? ViewGroup)?.removeView(body)
            root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
            val lvl = stack.lastOrNull()
            when {
                lvl?.collection != null -> collection(lvl.collection)
                lvl?.items != null -> grid(lvl.items.map { cardFor(it) })
                mode == "search" -> searchResult?.let { r -> if (r.isEmpty()) note("—") else grid(r.map { cardFor(it) }) } ?: note(if (searching) MassPlayerCard.tr(ctx, "browser.loading") else "")
                else -> {
                    load(mode)
                    val cs = cats[mode]
                    when {
                        cs == null -> note(MassPlayerCard.tr(ctx, "browser.loading"))
                        cs.isEmpty() -> note("—")
                        else -> grid(cs.map { c -> catCard(c) })
                    }
                }
            }
        }

        fun note(t: String) = body.addView(text(15f, 400, scheme.onSurfaceVariant).apply { text = t; gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))

        fun back() {
            when {
                stack.isNotEmpty() -> stack.removeAt(stack.size - 1)
                mode == "search" -> mode = prevMode
            }
            render()
        }

        var prevMode = "favorites"
        fun openSearch() { prevMode = mode; mode = "search"; stack.clear(); render() }

        fun filterMenu(anchor: View) {
            val menu = PopupMenu(ctx, anchor, Gravity.END)
            MassPlayer.BROWSER_MODES.filter { it != "search" && (cfg.optJSONObject(it)?.optBoolean("enabled", true) ?: true) }.forEachIndexed { i, m ->
                menu.menu.add(0, i, i, MassPlayerCard.tr(ctx, "browser.card.$m")).setOnMenuItemClickListener { mode = m; stack.clear(); render(); true }
            }
            menu.show()
        }

        fun typeMenu(anchor: View) {
            val menu = PopupMenu(ctx, anchor, Gravity.END)
            MassPlayer.MEDIA_TYPES.forEachIndexed { i, t ->
                menu.menu.add(0, i, i, MassPlayerCard.tr(ctx, "browser.sections.$t")).setOnMenuItemClickListener { searchType = t; if (searchTerm.isNotEmpty()) search() else render(); true }
            }
            menu.show()
        }

        /** actionSearchMedia: music_assistant.search, Antwortschlüssel im Plural (radio bleibt radio). */
        fun search() {
            val term = searchTerm.trim(); if (term.isEmpty()) return
            hideKeyboard()
            searchResult = null; searching = true; if (mode == "search") render()
            withEntries { e ->
                service("music_assistant", "search", JSONObject().put("config_entry_id", e.optString("music_assistant")).put("name", term)
                    .put("media_type", JSONArray().put(searchType)).put("limit", 20)) { r ->
                    searchResult = MassPlayer.parseItems(r?.optJSONArray(MassPlayer.searchKey(searchType))); searching = false; if (mode == "search") render()
                }
            }
        }

        fun hideKeyboard() {
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(windowToken, 0)
        }

        /** Raster mit `columns` Spalten (media-browser-cards). */
        fun grid(cells: List<View>) {
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, ctx.dpi(8)) }
            cells.chunked(columns).forEach { rowCells ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                rowCells.forEach { c -> row.addView(c, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) }) }
                repeat(columns - rowCells.size) { row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = ctx.dpi(4); marginEnd = ctx.dpi(4) }) }
                col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(8) })
            }
            body.addView(innerScroll().apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
        }

        /** Quadratisches Bild mit runden Ecken (browser-card-border-radius 28). */
        fun square(): FrameLayout = object : FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
        }.apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, RAD) } }
            setBackgroundColor(if (expressive) scheme.surfaceContainerHigh else over(C.TILE, C.TEXT, 0.06f))
        }

        fun img(url: String?, sizeDp: Int): ImageView = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (url.isNullOrEmpty()) { setImageDrawable(null) } else Images.load(url, this, ctx.dpi(sizeDp))
        }

        fun label(t: String, sub: String?): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), 0)
            addView(text(15f, 500, scheme.onSurface).apply { text = t; gravity = Gravity.CENTER })
            if (!sub.isNullOrEmpty()) addView(text(12f, 400, scheme.onSurfaceVariant).apply { text = sub; gravity = Gravity.CENTER })
        }

        /** Kategoriekachel: bis zu 4 Bilder als Collage, Name darunter. */
        fun catCard(c: MassPlayer.Cat): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val sq = square()
            val pics = c.items.mapNotNull { it.image }.distinct().take(4)
            if (pics.size >= 4) {
                val g = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                pics.chunked(2).forEach { two -> g.addView(LinearLayout(ctx).apply { two.forEach { u -> addView(img(u, 90), LinearLayout.LayoutParams(0, -1, 1f)) } }, LinearLayout.LayoutParams(-1, 0, 1f)) }
                sq.addView(g, FrameLayout.LayoutParams(-1, -1))
            } else if (pics.isNotEmpty()) sq.addView(img(pics.first(), 180), FrameLayout.LayoutParams(-1, -1))
            else sq.addView(IconView(ctx, 48, false).apply { set(MassPlayer.TYPE_ICONS[c.key] ?: "mdi:music-box-multiple", scheme.primary, false) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            addView(sq, LinearLayout.LayoutParams(-1, -2))
            if (!hid("titles")) addView(label(if (c.labelKey.startsWith("browser.")) MassPlayerCard.tr(ctx, c.labelKey) else c.labelKey, null))
            background = ripple(Color.TRANSPARENT, RAD, scheme.onSurface)
            setOnClickListener { stack += Level(if (c.labelKey.startsWith("browser.")) MassPlayerCard.tr(ctx, c.labelKey) else c.labelKey, items = c.items); render() }
        }

        /** Eintrag (media-card): Bild, Abspielknopf, Titel; Sammlungen öffnen, sonst abspielen; lange drücken = Menü. */
        fun cardFor(it: MassPlayer.BItem): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val sq = square()
            if (it.image != null) sq.addView(img(it.image, 180), FrameLayout.LayoutParams(-1, -1))
            else sq.addView(IconView(ctx, 48, false).apply { set(MassPlayer.TYPE_ICONS[it.mediaType] ?: "mdi:music", scheme.primary, false) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            sq.addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(scheme.primaryContainer); setStroke(ctx.dpi(3), scheme.onPrimaryContainer) }
                elevation = ctx.dpf(2f)
                addView(IconView(ctx, 28, false).apply { set("mdi:play", scheme.onPrimaryContainer, false) }, LayoutParams(-2, -2, Gravity.CENTER))
                setOnClickListener { _ -> play(it, defaultEnqueue) }
            }, FrameLayout.LayoutParams(ctx.dpi(52), ctx.dpi(52), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ctx.dpi(8), ctx.dpi(8)) })
            addView(sq, LinearLayout.LayoutParams(-1, -2))
            if (!hid("titles")) addView(label(it.name, if (showArtist && it.mediaType in setOf("album", "track")) it.subtitle else null))
            background = ripple(Color.TRANSPARENT, RAD, scheme.onSurface)
            val opens = it.mediaType in MassPlayer.COLLECTIONS && (cfg.optJSONObject("favorites")?.optBoolean("show_collection_view", true) ?: true)
            setOnClickListener { _ -> if (opens) { stack += Level(it.name, collection = it); render() } else play(it, defaultEnqueue) }
            setOnLongClickListener { v -> enqueueMenu(v, it); true }
        }

        /** Enqueue-Menü (browser.enqueue.*), ausgeblendete Knöpfe nach hide. */
        fun enqueueMenu(anchor: View, it: MassPlayer.BItem) {
            if (hid("enqueue_menu")) return
            val menu = PopupMenu(ctx, anchor)
            MassPlayer.ENQUEUE.filter { (opt, _, hide) -> hide == null || !hid(hide) }.forEachIndexed { i, (opt, key, _) ->
                menu.menu.add(0, i, i, MassPlayerCard.tr(ctx, key)).setOnMenuItemClickListener { _ -> play(it, opt); true }
            }
            menu.show()
        }

        /** actionEnqueueMedia: music_assistant.play_media (radio_mode statt enqueue bei Radio). */
        fun play(it: MassPlayer.BItem, enqueue: String) {
            val d = JSONObject().put("media_id", it.uri).put("media_type", it.mediaType)
            if (enqueue == "radio") d.put("radio_mode", true) else d.put("enqueue", enqueue)
            p.callEntity("music_assistant.play_media", activeId, d)
        }

        /** Sammlung (browser-*-view): Kopf mit Bild, Anzahl, Abspielen; Titel als Liste. */
        fun collection(c: MassPlayer.BItem) {
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(8), ctx.dpi(12))
                background = GradientDrawable().apply { setColor(if (expressive) scheme.primaryContainer else over(C.TILE, C.PRIMARY, 0.12f)); cornerRadius = RAD }
            }
            val sq = FrameLayout(ctx).apply {
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(16f)) } }
                setBackgroundColor(scheme.surfaceContainerHigh)
                addView(img(c.image, 120), LayoutParams(-1, -1))
            }
            head.addView(sq, LinearLayout.LayoutParams(ctx.dpi(110), ctx.dpi(110)))
            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(12), 0, 0, 0) }
            info.addView(text(22f, 700, scheme.onPrimaryContainer, 2).apply { text = c.name })
            if (!c.subtitle.isNullOrEmpty()) info.addView(text(14f, 400, scheme.onPrimaryContainer).apply { text = c.subtitle })
            val count = text(13f, 400, scheme.onPrimaryContainer)
            info.addView(count)
            head.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(FrameLayout(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(scheme.primary) }
                addView(IconView(ctx, 30, false).apply { set("mdi:play", scheme.onPrimary, false) }, LayoutParams(-2, -2, Gravity.CENTER))
                setOnClickListener { play(c, defaultEnqueue) }
                setOnLongClickListener { v -> enqueueMenu(v, c); true }
            }, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
            col.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(8) })
            val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(rows)
            rows.addView(text(14f, 400, scheme.onSurfaceVariant).apply { text = MassPlayerCard.tr(ctx, "browser.loading"); setPadding(ctx.dpi(12), ctx.dpi(8), 0, 0) })
            body.addView(innerScroll().apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
            val (svc, key) = MassPlayer.collectionService(c.mediaType) ?: return
            withEntries { e ->
                service("mass_queue", svc, JSONObject().put("uri", c.uri).put("config_entry_id", e.optString("mass_queue"))) { r ->
                    if (stack.lastOrNull()?.collection !== c) return@service
                    val tracks = MassPlayer.parseTracks(r?.optJSONArray(key))
                    count.text = "${tracks.size} " + MassPlayerCard.tr(ctx, if (key == "episodes") "browser.collections.podcast.episodes" else "browser.collections.track_count")
                    rows.removeAllViews()
                    // höchstens 200 Zeilen (Bilder werden je Zeile geladen)
                    tracks.take(200).forEach { t -> rows.addView(trackRow(t, c), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ctx.dpi(4) }) }
                }
            }
        }

        fun trackRow(t: MassPlayer.BItem, c: MassPlayer.BItem): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(56)
            setPadding(ctx.dpi(6), ctx.dpi(3), ctx.dpi(8), ctx.dpi(3))
            background = ripple(if (expressive) scheme.surface else Color.TRANSPARENT, if (expressive) RAD else ctx.dpf(11f), scheme.onSurface)
            val im = img(t.image ?: c.image, 50).apply {
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(8f)) } }
                setBackgroundColor(scheme.surfaceContainerHigh)
            }
            addView(im, LinearLayout.LayoutParams(ctx.dpi(50), ctx.dpi(50)).apply { marginEnd = ctx.dpi(12) })
            val tx = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            tx.addView(text(16f, 400, scheme.onSurface).apply { text = t.name })
            if (!t.subtitle.isNullOrEmpty()) tx.addView(text(14f, 400, scheme.onSurfaceVariant).apply { text = t.subtitle })
            addView(tx, LinearLayout.LayoutParams(0, -2, 1f))
            setOnClickListener { play(t, defaultEnqueue) }
            setOnLongClickListener { v -> enqueueMenu(v, t); true }
        }
    }


    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) post { music.render() }
    }

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, RAD) } }
        addView(content, LayoutParams(-1, -1).apply { bottomMargin = if (sections.size > 1) navH else 0 })
        if (sections.size > 1) addView(nav, LayoutParams(-1, navH, Gravity.BOTTOM))
        content.addView(music.root, LayoutParams(-1, -1))
        content.addView(queue.root, LayoutParams(-1, -1))
        content.addView(players.root, LayoutParams(-1, -1))
        content.addView(browser.root, LayoutParams(-1, -1))
        if (sync) MassPlayerCard.synced[syncKey]?.takeIf { id -> ents.any { it.id == id } }?.let { activeId = it; userPicked = true }
        ents.map { it.id }.plus(ents.map { it.volumeId }).distinct().forEach { id -> p.bind(id) { onState() } }
        pickDefault()
        applyAll()
    }
}

/** Fortschritt (mpc-progress-bar): Spur, Füllung, Griff; Tippen/Ziehen springt. */
private class ProgressBar(ctx: Context, val onSeek: (Float) -> Unit) : View(ctx) {
    var track = 0x40FFFFFF; var fill = Color.WHITE
    private var frac = 0f
    private var drag: Float? = null
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    fun set(f: Float) { if (drag == null) { frac = f.coerceIn(0f, 1f); invalidate() } }
    override fun onDraw(c: Canvas) {
        val h = context.dpf(5f); val cy = height / 2f; val f = drag ?: frac
        val x = paddingLeft + (width - paddingLeft - paddingRight) * f
        pt.color = track; c.drawRoundRect(RectF(paddingLeft.toFloat(), cy - h / 2, (width - paddingRight).toFloat(), cy + h / 2), h, h, pt)
        pt.color = fill; c.drawRoundRect(RectF(paddingLeft.toFloat(), cy - h / 2, x, cy + h / 2), h, h, pt)
        val gw = context.dpf(4f); val gh = context.dpf(18f)
        c.drawRoundRect(RectF(x - gw / 2, cy - gh / 2, x + gw / 2, cy + gh / 2), gw, gw, pt)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        val f = ((e.x - paddingLeft) / (width - paddingLeft - paddingRight).coerceAtLeast(1)).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); drag = f; invalidate() }
            MotionEvent.ACTION_MOVE -> { drag = f; invalidate() }
            MotionEvent.ACTION_UP -> { drag = null; frac = f; invalidate(); onSeek(f) }
            MotionEvent.ACTION_CANCEL -> { drag = null; invalidate() }
        }
        return true
    }
}

/** Lautstärke (ha-control-slider + #ticks): Pille, Füllung bis Wert, 19 Punkte (expressive), Wert 0–max_volume. */
private class VolumeSlider(ctx: Context, val onSet: (Double) -> Unit) : View(ctx) {
    var max = 100; var dots = true
    var track = 0x30FFFFFF; var fill = Color.WHITE; var dotIn = 0; var dotOut = 0
    private var value = 0.0
    private var drag: Double? = null
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    fun set(v: Double) { if (drag == null) { value = v.coerceIn(0.0, max.toDouble()); invalidate() } }
    override fun onDraw(c: Canvas) {
        val r = height / 2f; val v = drag ?: value
        val w = width.toFloat()
        pt.color = track; c.drawRoundRect(RectF(0f, 0f, w, height.toFloat()), r, r, pt)
        val x = (w * (v / max)).toFloat().coerceIn(0f, w)
        if (x > 0) { pt.color = fill; c.drawRoundRect(RectF(0f, 0f, maxOf(x, r * 2), height.toFloat()), r, r, pt) }
        if (dots) {
            val n = 19
            MassPlayer.ticks(v, max, n).forEachIndexed { i, inside ->
                val cx = w * (i + 1) / (n + 1)
                pt.color = if (inside) dotIn else dotOut
                c.drawCircle(cx, height / 2f, context.dpf(1.6f), pt)
            }
        }
        // Griff
        pt.color = if (dots) dotIn.takeIf { it != 0 } ?: fill else fill
        val gw = context.dpf(4f)
        c.drawRoundRect(RectF((x - gw / 2).coerceAtLeast(0f), height * 0.2f, (x + gw / 2).coerceAtMost(w), height * 0.8f), gw, gw, pt)
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val v = (e.x / width.coerceAtLeast(1) * max).toDouble().coerceIn(0.0, max.toDouble())
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); drag = v; invalidate() }
            MotionEvent.ACTION_MOVE -> { drag = v; invalidate() }
            MotionEvent.ACTION_UP -> { drag = null; value = v; invalidate(); onSet(v) }
            MotionEvent.ACTION_CANCEL -> { drag = null; invalidate() }
        }
        return true
    }
}

/** Pegelbalken (player-row .audio-bars): vier Balken, Farben tertiary → secondary → primary. */
private class AudioBars(ctx: Context, val colors: List<Int>) : View(ctx) {
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = System.currentTimeMillis()
    override fun onDraw(c: Canvas) {
        val n = 4; val gap = context.dpf(1.5f); val bw = (width - gap * (n - 1)) / n
        val t = (System.currentTimeMillis() - start) / 1000.0
        pt.shader = LinearGradient(0f, height.toFloat(), 0f, 0f, colors.toIntArray(), null, Shader.TileMode.CLAMP)
        for (i in 0 until n) {
            val f = 0.3 + 0.7 * (0.5 + 0.5 * kotlin.math.sin(t * (4.0 + i * 1.3) + i))
            val h = (height * f).toFloat()
            c.drawRoundRect(RectF(i * (bw + gap), height - h, i * (bw + gap) + bw, height.toFloat()), bw / 2, bw / 2, pt)
        }
        if (CardAnims.foreground && isAttachedToWindow) postInvalidateDelayed(80)
    }
}
