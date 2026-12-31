package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.icu.text.SimpleDateFormat
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/**
 * Bildschirmschoner (ab 2.16, HP-043; Integration ab 0.55.0, Auftrag saver_config).
 * Zeitsteuerung und Zustand liegen in [Screen] (saverShown); hier nur die Ansicht über allem (decorView):
 * - content „clock“: Uhr (digital/analog), Datum, Wetter, Info-Entitäten auf dem Theme-Hintergrund
 * - „photos“: Diashow aus genau einer Quelle (ab 2.30, photo_source): weather (Wetterfotos HA-Panel/Pixabay, bewegtes
 *   Wetter), motif (Pixabay nach Thema über die Integration), own (media-source://… und Bild-URLs), entities (image./camera.,
 *   im Wechsel oder als Raster); Uhr unten links
 * - „dashboard“: keine Ansicht, sondern Wechsel zur Seite [view]; beim Beenden zurück zur vorigen Seite
 * Gegen Einbrennen verschiebt sich der Inhalt jede Minute um wenige Pixel.
 */
/** ab 3.3.8b3: der Schoner als Klasse – [Saver] ist der echte, die Vorschau baut eine eigene, unsichtbare Instanz,
 *  damit die Auswahl auch bei laufendem Schoner wirkt und der laufende unberührt bleibt. */
object Saver : SaverCore(false)

open class SaverCore internal constructor(private val isPreview: Boolean) {
    /** ab 2.29 (HP-110): Stellen im Raster (oben/mitte/unten × links/mitte/rechts) */
    val SLOTS = setOf("tl", "tc", "tr", "ml", "c", "mr", "bl", "bc", "br")
    private val handler = Handler(Looper.getMainLooper())
    private var cfg = JSONObject()
    /** ab 3.4.9a7 („wie Live-Aktivitäten“): Symbol „Am Display“ im Schoner bzw. in der großen Wiedergabe-Ansicht */
    fun whoOn() = cfg.optBoolean("who", true)
    fun musicWhoOn() = cfg.optBoolean("music_who", false)
    fun musicBadgesBottom() = cfg.optString("music_badges_pos", "top") == "bottom"
    /** Feld „who“ im Raster (Kreis „Am Display“), Größe in dp */
    private var whoBox: FrameLayout? = null
    private var whoDp = 52
    fun whoChanged() { if (isPreview) return; val a = act ?: return; whoBox?.let { WhoBadge.fillCell(a, it, whoDp) } }
    fun whoView(): View? = whoBox?.takeIf { it.childCount > 0 }?.getChildAt(0)
    /** ab 3.4.10a1: Feld des Kreises „Am Display“ als Index 0–8 (für die Lage „Auf dem Rand“). */
    fun whoSlot(): Int = WHO_ORDER.indexOf(cfg.optJSONObject("positions")?.optString("who")?.takeIf { it in SLOTS } ?: "tr").coerceAtLeast(0)
    /** ab 3.4.10a1: Größe des Kreises im Schoner (sizes.who) in dp. */
    fun whoSizeDp(): Int = when (cfg.optJSONObject("sizes")?.optString("who")) { "s" -> 36; "l" -> 72; else -> 52 }
    private val WHO_ORDER = listOf("tl", "tc", "tr", "ml", "c", "mr", "bl", "bc", "br")
    private var act: MainActivity? = null
    private var root: FrameLayout? = null
    private var content: View? = null
    private var clockText: SaverFitLine? = null
    private var clockView: View? = null
    private var dateText: TextView? = null
    private var clockDateText: TextView? = null
    private var weatherText: SaverFitLine? = null
    private var weatherIcon: TextView? = null
    private val infoRows = mutableListOf<Pair<String, TextView>>()
    /** ab 2.22: Wiedergabe (nur sichtbar, solange etwas spielt): Zeile, Cover, Text */
    private class MediaRow(val id: String, val row: View, val cover: ImageView?, val text: TextView)
    private val mediaRows = mutableListOf<MediaRow>()
    /** ab 2.22: antippbare Bereiche (Wetter, Wiedergabe) → Entität für die Details */
    private val targets = mutableListOf<Pair<View, String>>()
    /** ab 2.27 (HP-102): bewegtes Wetter über dem Foto */
    private var fx: WeatherFx? = null
    /** ab 3.4.6b7: Glas-Wetter über der Dashboard-Seite (Schoner-Inhalt „dashboard“, page_weather) */
    private var pageFx: WeatherFx? = null
    private val pageFxTick = object : Runnable {
        override fun run() { act?.let { updatePageFx(it) }; handler.postDelayed(this, 60_000L) }
    }
    /** ab 2.30: Bildentitäten als Raster (Entität → Bildfeld) */
    private val gridViews = mutableListOf<Pair<String, ImageView>>()
    private val gridTick = object : Runnable {
        override fun run() { refreshGrid(); handler.postDelayed(this, refreshMs()) }
    }
    /** ab 2.30: Bildentität im Wechsel – gezeigt seit (für „Wechsel nach“, dazwischen nur neues Standbild) */
    private var entItem: String? = null
    private var entShownAt = 0L

    /** Schlüsselwörter der alten gemischten Quellenliste (bis 2.29); werden nicht mehr als Bild-URL gelesen */
    private val LEGACY = setOf("zufall", "random", "picsum", "wetter", "weather")

    /** ab 2.30: Fotoquelle; ohne photo_source (Integration vor 0.63.0) aus der alten Liste abgeleitet */
    private fun source(): String = cfg.optString("photo_source").takeIf { it in setOf("weather", "motif", "own", "entities", "ambient") } ?: run {
        val l = cfg.optString("photos").lines().map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        when {
            l.any { it == "wetter" || it == "weather" } -> "weather"
            l.any { it == "zufall" || it == "random" || it == "picsum" } -> "motif"
            l.isNotEmpty() && l.all { it.startsWith("image.") || it.startsWith("camera.") } -> "entities"
            else -> "own"
        }
    }

    private fun photoEntities(): List<String> {
        val arr = cfg.optJSONArray("photo_entities")
        if (arr != null && cfg.has("photo_source")) return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotEmpty() }
        return cfg.optString("photos").lines().map { it.trim() }.filter { it.startsWith("image.") || it.startsWith("camera.") }
    }

    private fun weatherFx(): Boolean = if (cfg.has("weather_fx")) cfg.optBoolean("weather_fx", true) else cfg.optString("weather_style", "photo_fx") != "photo"
    private fun gridMode(): Boolean = source() == "entities" && cfg.optString("entity_layout") == "grid"
    private fun refreshMs(): Long = cfg.optInt("entity_refresh", 10).coerceIn(2, 3600) * 1000L
    private fun scaleType() = if (cfg.optString("photo_fit") == "contain") ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP

    /** Entität unter dem Finger (Bildschirmkoordinaten), sonst null. */
    fun targetAt(x: Float, y: Float): String? {
        music?.takeIf { it.isShown }?.let { m -> m.buttonAt(x, y)?.let { return "music:$it" }; m.sourceAt(x, y)?.let { return "$SOURCE$it" }; m.entityAt(x, y)?.let { return it } }
        val loc = IntArray(2)
        for ((v, id) in targets) {
            if (!v.isShown) continue
            v.getLocationOnScreen(loc)
            if (x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height) return id
        }
        if (agendaTap() != "none") agendaTargets.forEachIndexed { i, (v, _) ->
            if (!v.isShown) return@forEachIndexed
            v.getLocationOnScreen(loc)
            // Eintrag gleich merken: der Schoner (und damit die Liste) ist beim Öffnen schon weg
            if (x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height) { agendaHit = agendaTargets[i].second to agendaTap(); return "agenda:$i" }
        }
        return null
    }

    private var agendaHit: Pair<Agenda.Item, String>? = null
    private fun agendaTap() = cfg.optString("agenda_tap", "details").takeIf { it in listOf("details", "card", "none") } ?: "details"

    /**
     * ab 3.4.4b1: Antippen eines Eintrags (Ziel „agenda:<n>“): details = eigenes Pop-up (Zeit, Kalender, Ort, Beschreibung,
     * bei To-dos „Erledigt“), card = Kalender- bzw. To-do-Listen-Karte als Pop-up. Schließt wie andere Pop-ups (auto_close).
     */
    fun agendaTap(a: MainActivity, id: String): Boolean {
        val (it, mode) = agendaHit ?: return false
        agendaHit = null
        val p = a.panel
        val zone = HaTime.zone()
        val name = p.state(it.entity)?.let { s -> Ha.friendly(s, it.entity) } ?: Registry.registryName(it.entity) ?: it.entity
        if (mode == "card") {
            val card = if (it.kind == "todo") JSONObject().put("type", "todo-list").put("entity", it.entity)
                else JSONObject().put("type", "calendar").put("entities", JSONArray().put(it.entity)).put("initial_view", "listWeek")
            runCatching { M3CardPopup.show(p, JSONObject(), name, null, card, style = PopupStyle.of(card)) }
                .onFailure { e -> AppLog.add("Schoner-Termin: Karte nicht darstellbar (${e.message}) → Mehr-Infos"); MoreInfo.show(p, it.entity) }
            return true
        }
        val d = M3SheetDialog(p, JSONObject(), it.title.ifEmpty { name },
            if (it.kind == "todo") "checkbox-blank-outline" else "calendar", if (it.kind == "event" && it.color != 0) it.color else C.PRIMARY)
        Agenda.fullTime(it, zone).ifEmpty { null }?.let { t -> d.content.addView(d.text(t).apply { if (it.overdue) setTextColor(C.WARNING) }) }
        d.content.addView(d.text(name).apply { setTextColor(C.DIM) })
        if (it.location.isNotEmpty()) d.content.addView(d.text(it.location))
        it.shownDesc.ifEmpty { null }?.let { t -> d.content.addView(d.text(t).apply { setTextColor(C.DIM); maxLines = 12 }) }
        if (it.kind == "todo") d.footerAction(Agenda.t(9), true) {
            p.client?.request(JSONObject().put("type", "call_service").put("domain", "todo").put("service", "update_item")
                .put("service_data", JSONObject().put("item", it.uid).put("status", "completed"))
                .put("target", JSONObject().put("entity_id", it.entity))) { ok, _ -> if (!ok) AppLog.add("Schoner-To-do: Erledigt fehlgeschlagen (${it.entity})") }
            d.dismiss()
        }
        d.footerAction(Agenda.t(10), it.kind != "todo") { d.dismiss() }
        d.show(PopupStyle.of(null))
        return true
    }
    private val watches = mutableListOf<Int>()
    // ab 3.4.2b6: Termine & To-dos im Schoner (agenda_*), Regeln und Daten wie die Karte (Agenda)
    private var agendaBox: LinearLayout? = null
    private var agendaC: Agenda.Cfg? = null
    // ab 3.4.4b1: Darstellung list|tiles|timeline (agenda_style), Antippen details|card|none (agenda_tap)
    private var agendaLook: SaverAgenda.Look? = null
    private var agendaStyle = "list"
    private val agendaTargets = mutableListOf<Pair<View, Agenda.Item>>()
    private val agendaEvents = HashMap<String, List<Agenda.Item>>()
    private val agendaTodos = HashMap<String, List<Agenda.Item>>()
    private val agendaSubs = mutableListOf<Int>()
    /** Abo-ID → (Entität, Versuch), für neue Versuche nach Ablehnung (ab 3.4.6b2) */
    private val agendaTry = HashMap<Int, Pair<String, Int>>()
    private val AGENDA_RETRY_MS = longArrayOf(10_000, 10_000, 20_000, 30_000, 60_000, 120_000, 300_000)
    private var agendaSig: String? = null
    private var agendaDay = 0L
    private val agendaTick = Runnable { renderAgenda() }
    /** ab 3.3.6b9 (HP-149): Ansicht „Musik läuft“ über dem Schoner (cfg music_view), null = nicht gezeigt */
    private var music: SaverMusic? = null
    /** ab 3.4.9a7: große Wiedergabe-Ansicht gerade zu sehen (für den Kreis „Am Display“). */
    val musicShown: Boolean get() = music != null
    /** Tasten der Ansicht „Musik läuft“ bedienen sich selbst, statt den Schoner zu beenden. */
    fun passThrough(id: String?): Boolean = id?.startsWith("music:") == true
    private fun mediaIds(): List<String> = cfg.optJSONArray("media")?.let { m -> (0 until m.length()).map { m.optString(it) } }.orEmpty().filter { it.contains('.') }
    /** ab 3.3.6rc4: Wiedergabe-Entitäten, die „Musik läuft“ (und Auto-Ein) auslösen dürfen (cfg music_entities, leer = alle). */
    private fun musicIds(): List<String> {
        val all = mediaIds()
        val sel = cfg.optJSONArray("music_entities")?.let { m -> (0 until m.length()).map { m.optString(it) } }.orEmpty().filter { it in all }
        return sel.ifEmpty { all }
    }
    /** ab 3.3.8b2: nur bei bestimmten Apps (cfg music_apps; app_name, source oder app_id des Players; leer = jede Wiedergabe). */
    private fun musicApp(st: EntityState?): Boolean {
        val apps = cfg.optJSONArray("music_apps")?.let { m -> (0 until m.length()).map { m.optString(it) } }.orEmpty()
        return st != null && SaverMusic.appMatches(apps, st.attrs)
    }
    /** ab 3.3.6rc4: Datum ganz aus (cfg date=false) gilt auch für das Datum in der Uhr und in den gezeichneten Uhren. */
    private fun dateOn(): Boolean = cfg.optBoolean("date", true)
    // Automatisch ein (cfg music_auto): Wiedergabe-Entitäten des Schoners beobachten, beim Start der Wiedergabe den Schoner zeigen
    private val autoWatched = HashMap<String, Int>()
    private var autoClient: Any? = null
    private var autoPlaying = false
    private val auto = object : Runnable { override fun run() { autoCheck(); handler.postDelayed(this, 3000L) } }
    private fun autoCheck() {
        val a = act ?: return
        val c = a.client
        if (c !== autoClient) { autoClient = c; autoWatched.clear() }
        val want = if (cfg.optBoolean("enabled") && cfg.optBoolean("music_auto")) musicIds() else emptyList()
        for ((id, tok) in autoWatched.entries.toList()) if (id !in want) { c?.unsubscribe(tok); autoWatched.remove(id) }
        if (c == null || want.isEmpty()) { autoPlaying = false; return }
        for (id in want) if (id !in autoWatched) c.watch(id) {}.takeIf { it >= 0 }?.let { autoWatched[id] = it }
        // ab 3.4.7b9: Ansagen (kurzes „playing“ mit altem Titel) zählen nicht als Wiedergabe (AnnounceGuard)
        val playing = a.panelReady && want.map { id -> a.panel.state(id).let { st -> AnnounceGuard.playing(id, st) && musicApp(st) } }.any { it }
        // nur beim Start der Wiedergabe, bei eingeschaltetem Bildschirm und ohne Berührung in den letzten 10 s
        if (playing && !autoPlaying && Screen.on && !Screen.saverShown && Screen.idleMs() > 10_000L) Screen.showSaver("Musik")
        autoPlaying = playing
    }
    private var photo: ImageView? = null
    /** ab 3.4.6 (HP-153): Video-Ebene der Quelle „Ambient“ (über den Bildebenen, unter Wetter und Inhalten) */
    private var video: AmbientVideo? = null
    /** ab 2.20: zweite Ebene zum Überblenden; die Bilder wechseln zwischen [photo] (sichtbar) und [photoNext] */
    private var photoNext: ImageView? = null
    private var caption: TextView? = null
    /** ab 2.29b3: Abdunklung hinter den Inhalten, Stärke nach Bildhelligkeit */
    private var scrim: Scrim? = null
    private var cellViews: List<View> = emptyList()
    /** ab 3.4.1b3: zuletzt gemeldete Badge-Fläche – für „Musik läuft“, das erst nach den Badges erscheint */
    private var lastBadges: android.graphics.Rect? = null
    private var lastWho: android.graphics.Rect? = null

    /** ab 3.4.10a1: Kreis „Am Display“ im Musikschoner (Bildschirmfläche, null = keiner) – Uhr, Wetter und Inhalt weichen aus. */
    fun whoRect(r: android.graphics.Rect?) { lastWho = r; music?.avoidWho(r) }

    /**
     * ab 2.54b8: Live-Badges oben im Schoner – Felder, die sie verdecken würden, gleiten kurz darunter;
     * sonst bleiben sie stehen (bzw. gleiten zurück, wenn die Badges weg sind). badges = Bildschirmfläche, null = keine.
     */
    /** ab 3.4.9a5: wie weit ein Kreis „Am Display“ (Bildschirm-Rechteck) nach oben muss, damit er kein Feld verdeckt (z. B. Datum/Termine unten). */
    fun liftFor(r: android.graphics.Rect): Int {
        val a = act ?: return 0
        val loc = IntArray(2); var need = 0
        for (v in cellViews) {
            if (v.width == 0 || !v.isShown) continue
            v.getLocationOnScreen(loc)
            if (loc[0] < r.right && loc[0] + v.width > r.left && loc[1] < r.bottom && loc[1] + v.height > r.top) need = maxOf(need, r.bottom - loc[1] + a.dpi(8))
        }
        return need
    }

    fun avoid(badges: android.graphics.Rect?) {
        val a = act ?: return
        if (root == null) return
        val gap = a.dpi(8)
        // ab 3.4.1b3: „Musik läuft“ weicht genauso aus (Uhr/Wetter oben + Cover lagen unter den Badges)
        lastBadges = badges
        music?.avoid(badges, gap)
        val loc = IntArray(2)
        // ab 3.4.1b7: Einbrennschutz verschiebt den Inhalt jede Minute um bis zu ±shift, ohne neu auszuweichen –
        // Lage ohne Verschiebung rechnen und den größten Weg nach oben mit freihalten (Badge lag sonst teils über der Uhr)
        val shift = burnShift(a)
        val sx = content?.translationX?.toInt() ?: 0
        val sy = content?.translationY?.toInt() ?: 0
        val gapY = gap + shift.toInt()
        for (v in cellViews) {
            if (v.width == 0 || !v.isShown) continue
            // ab 3.3.6rc3: im Raster rückt das Feld nicht mehr aus seinem Platz (wurde unten abgeschnitten, z. B. große
            // Uhr oben links hochkant), sondern bekommt oben Abstand und wird bei Bedarf kleiner
            val fit = v.parent as? SlotGrid.Fit
            if (fit != null) {
                fit.getLocationOnScreen(loc)
                val fy = loc[1] - sy
                val top0 = fy + fit.top0()
                val x = loc[0] - sx + v.left
                val hit = badges != null && x - shift < badges.right && x + v.width + shift > badges.left && top0 < badges.bottom + gapY && fy + fit.height > badges.top
                val dy = if (hit) (badges!!.bottom + gapY - fy).coerceIn(0, fit.height / 2) else 0
                if (fit.inset != dy) { fit.inset = dy; fit.requestLayout(); scrim?.invalidate() }
                continue
            }
            v.getLocationOnScreen(loc)
            val top = loc[1] - v.translationY.toInt() - sy
            val x = loc[0] - v.translationX.toInt() - sx
            val hit = badges != null && x - shift < badges.right && x + v.width + shift > badges.left && top < badges.bottom + gapY && top + v.height > badges.top
            val dy = if (hit) (badges!!.bottom + gapY - top).toFloat().coerceAtLeast(0f) else 0f
            if (Math.abs(v.translationY - dy) < 1f) continue
            v.animate().translationY(dy).setDuration(260).setInterpolator(android.view.animation.DecelerateInterpolator())
                .setUpdateListener { scrim?.invalidate() }.start()
        }
    }
    /**
     * größte Verschiebung des Einbrennschutzes je Richtung (Inhalt wandert in ±shift/2-Schritten bis ±shift).
     * ab 3.4.5 (HP-154): nur noch mit cfg burn_shift (Standard aus) – Uhr und Infos sprangen sonst jede Minute.
     */
    private fun burnShift(a: android.content.Context): Float = if (cfg.optBoolean("burn_shift", false)) a.resources.displayMetrics.density * 12 else 0f
    /** ab 3.4.5 (HP-155): Ziel „Quelle“ (Radio/Playlist an der Musik-Ansicht) – öffnet Medien durchsuchen des Players. */
    val SOURCE = "music-source:"
    private var photos: MutableList<String> = mutableListOf()
    private var photoIdx = 0
    private var prevView: Int? = null
    private var lastShift = -1L

    private val tick = object : Runnable {
        override fun run() { update(); handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L + 5) }
    }
    private val nextPhoto = Runnable { if (!paused) showPhoto() }

    /** Gespeicherte Einstellungen laden (MainActivity.onCreate, nach Screen.attach). */
    fun attach(a: MainActivity) {
        act = a
        val s = a.getSharedPreferences("screen", Context.MODE_PRIVATE).getString("saver", null)
        cfg = s?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        Screen.configureSaver(cfg)
        handler.removeCallbacks(auto); handler.postDelayed(auto, 3000L)
    }

    fun detach() { removeView(); handler.removeCallbacks(auto); autoWatched.clear(); autoClient = null; act = null }

    fun configure(a: MainActivity, c: JSONObject) {
        act = a
        finishPreview("cancelled")
        cfg = c
        a.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putString("saver", c.toString()).apply()
        photos.clear(); shownUrl = null; kenBurns?.cancel(); kenBurns = null; lastKey = ""; lastChange = 0L
        pxCache.clear(); wxChosen.clear(); amCache.clear()  // ab 2.29b10: neue Einstellungen (z. B. Motiv) sofort wirksam
        val shown = root != null || prevView != null || pageFx != null
        if (shown) hide(a, restore = false)
        Screen.configureSaver(c)
        if (shown && Screen.saverShown) show(a)
        AppLog.add("Bildschirmschoner: ${if (c.optBoolean("enabled")) "nach ${c.optInt("after")} s, ${c.optString("content")}" else "aus"}")
    }

    fun show(a: MainActivity) {
        act = a
        // ab 3.3.8b1: der echte Schoner hat Vorrang vor einer unsichtbaren Vorschau
        finishPreview("cancelled")
        if (cfg.optString("content") == "dashboard") {
            val v = cfg.optString("view")
            if (v.isNotEmpty() && prevView == null) { prevView = a.viewIndex; a.navigate("/${a.dashboardId()}/$v") }
            showPageFx(a)
            return
        }
        if (root != null) return
        val photosMode = cfg.optString("content") == "photos"
        // ab 2.29b9: Hinterlegung auf Fotos: tiles (getönte Kacheln, Standard) | scrim (weicher Verlauf) | none
        val backdrop = cfg.optString("backdrop", "tiles").takeIf { it in setOf("tiles", "scrim", "none") } ?: "tiles"
        val clockBackdrop = cfg.optBoolean("clock_backdrop", false)
        // ab 2.54 (HP-120): Deckkraft der Hinterlegung fest einstellbar (0–100 %), fehlt/-1 = automatisch nach Bildhelligkeit
        val opacity = cfg.optInt("backdrop_opacity", -1).takeIf { it in 0..100 }?.let { it / 100f }
        fun hasElement(e: String) = when (e) {
            "weather" -> cfg.optString("weather").isNotEmpty()
            "entities" -> (cfg.optJSONArray("entities")?.length() ?: 0) > 0
            "media" -> (cfg.optJSONArray("media")?.length() ?: 0) > 0
            "agenda" -> agendaCfg() != null
            else -> true
        }
        val dm = a.resources.displayMetrics
        val minDim = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val fg = if (photosMode) Color.WHITE else C.TEXT
        val dim = if (photosMode) 0xDDFFFFFF.toInt() else C.DIM
        val r = FrameLayout(a).apply { setBackgroundColor(if (photosMode) Color.BLACK else C.BG); isClickable = true }
        if (photosMode && gridMode()) {
            // ab 2.30: alle Bildentitäten gleichzeitig, Spalten nach Anzahl und Ausrichtung
            val ids = photoEntities()
            val land = dm.widthPixels >= dm.heightPixels
            val cols = if (ids.size <= 1) 1 else if (land) Math.ceil(Math.sqrt(ids.size.toDouble())).toInt() else Math.floor(Math.sqrt(ids.size.toDouble())).toInt().coerceAtLeast(1)
            val gap = (2 * dm.density).toInt()
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            for (rowIds in ids.chunked(cols)) {
                val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                for (id in rowIds) {
                    val iv = ImageView(a).apply { scaleType = scaleType(); setBackgroundColor(0xFF111111.toInt()) }
                    row.addView(iv, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(gap, gap, gap, gap) })
                    gridViews += id to iv
                }
                repeat(cols - rowIds.size) { row.addView(View(a), LinearLayout.LayoutParams(0, -1, 1f)) }
                box.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            r.addView(box, FrameLayout.LayoutParams(-1, -1))
        } else if (photosMode) {
            photo = ImageView(a).apply { scaleType = scaleType(); alpha = 0f }
            photoNext = ImageView(a).apply { scaleType = scaleType(); alpha = 0f }
            r.addView(photo, FrameLayout.LayoutParams(-1, -1))
            r.addView(photoNext, FrameLayout.LayoutParams(-1, -1))
            // ab 2.27 (HP-102): Ebene für Wetterfotos – Tageszeit-Tönung, mit „Bewegtes Wetter“ auch Regen, Schnee usw.
            // ab 3.4.6 (HP-153): Ambient – Videos über den Bildebenen; Standbilder nutzen weiter photo/photoNext
            if (source() == "ambient") video = AmbientVideo(a).also { it.hiddenBy = { music?.opaque == true }; r.addView(it, FrameLayout.LayoutParams(-1, -1)) }
            if (source() == "weather" || ambientWeather()) fx = WeatherFx(a, weatherFx()).also {
                // ab 2.51b1: Foto je Wetter einfärben (Regen entsättigt/dunkler, Sonne kräftiger), gilt für beide Bildebenen
                it.onFilter = { f -> photo?.colorFilter = f; photoNext?.colorFilter = f }
                it.hiddenBy = { music?.opaque == true }
                r.addView(it, FrameLayout.LayoutParams(-1, -1))
            }
        }
        // ab 2.29 (HP-110): Inhalte im Raster 3×3 (positions), Größe je Inhalt (sizes); gleiche Stelle = untereinander
        val pos = cfg.optJSONObject("positions") ?: JSONObject()
        val sizes = cfg.optJSONObject("sizes") ?: JSONObject()
        val defSlot = if (photosMode) "bl" else "c"
        fun slot(e: String) = pos.optString(e).takeIf { it in SLOTS } ?: if (e == "who") "tr" else defSlot
        fun k(e: String) = when (sizes.optString(e)) { "s" -> 0.7f; "l" -> 1.4f; else -> 1f }
        fun hg(sl: String) = when (sl.last()) { 'l' -> Gravity.START; 'r' -> Gravity.END; else -> Gravity.CENTER_HORIZONTAL }
        val cells = HashMap<String, LinearLayout>()
        val pad = (minDim * 0.04f).toInt()
        fun cell(e: String): LinearLayout = cells.getOrPut(slot(e)) {
            LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = hg(slot(e)) }
        }
        fun text(sizePx: Float, color: Int, e: String, bold: Boolean = false, v: TextView = TextView(a)) = v.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx); setTextColor(color); includeFontPadding = false
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif-light", Typeface.NORMAL)
            if (photosMode) setShadowLayer(sizePx * 0.08f, 0f, sizePx * 0.03f, 0xAA000000.toInt())
            gravity = hg(slot(e))
        }
        fun add(e: String, v: View, top: Float, w: Int = -2, h: Int = -2) {
            val c = cell(e)
            if (!isPreview) Probe.mark(v, "saver.$e")
            c.addView(v, LinearLayout.LayoutParams(w, h).apply { if (c.childCount > 0) topMargin = top.toInt(); gravity = hg(slot(e)) })
        }
        val big = minDim * (if (photosMode) 0.16f else 0.26f)
        val small = minDim * (if (photosMode) 0.045f else 0.055f)
        // ab 2.33b3: Datum in der Uhr wie bei der Uhr-Karte (Wochentag, Tag, Monat, Jahr; clock_date)
        val cdParts = if (!dateOn()) emptyList() else cfg.optJSONArray("clock_date")?.let { j -> (0 until j.length()).map { j.optString(it) } }.orEmpty()
        val clockDate = ClockCard.partsPattern(cdParts)
        val analog = cfg.optString("clock") == "analog"
        // ab 3.3.6rc2 (HP-152): gezeichnete Uhren (Klappuhr, Wanduhr, Wortuhr, M3, Clock-Weather, groß fett, gestapelt)
        val clockStyle = cfg.optString("clock").takeIf { it in SaverClock.STYLES }
        val clockColor = cfg.optString("clock_color").takeIf { it.startsWith("#") }?.let { runCatching { Color.parseColor(it) }.getOrNull() }
        val clockFont = cfg.optString("clock_font", "system")
        if (clockStyle != null) {
            val secs = cfg.optBoolean("seconds") && clockStyle != "word"
            val asp = SaverClock.aspect(clockStyle, secs)
            var hh = minDim * (if (photosMode) 0.34f else 0.5f) * k("clock") * (if (clockStyle == "wall" || clockStyle == "word") 1.2f else 1f)
            var ww = hh * asp
            val maxW = dm.widthPixels * 0.92f
            if (ww > maxW) { ww = maxW; hh = ww / asp }
            val clock = SaverClock(a, clockStyle, clockFont, clockColor, photosMode, { use12h() }, secs,
                weather = { weatherIcon?.text?.toString()?.ifEmpty { null }?.let { it to (weatherText?.line ?: "") } },
                photo = { (photo?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap }, themeInk = fg, showDate = dateOn())
            add("clock", clock, 0f, ww.toInt(), hh.toInt())
            clockView = clock
        } else if (analog) {
            val clock = AnalogClock(a, JSONObject().put("clock_size", "large").put("face_style", cfg.optString("face_style", "numbers_upright"))
                .put("border", cfg.optBoolean("border", true)).put("ticks", cfg.optString("ticks", "minute"))
                .put("seconds_motion", cfg.optString("seconds_motion", "continuous")).put("show_seconds", cfg.optBoolean("seconds"))
                .put("date_format", org.json.JSONArray(cdParts)), null, clockDate)
            val box = FrameLayout(a)
            val want = minDim * (if (photosMode) 0.32f else 0.55f) * k("clock")
            val scale = want / (220 * dm.density)
            clock.scaleX = scale; clock.scaleY = scale
            box.addView(clock, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            // auf Fotos: Zifferblatt auf heller bzw. dunkler Scheibe (Theme-Farben der Uhr), damit es lesbar bleibt;
            // ab 2.33b3 immer rund (auch bei Kacheln), ohne eckigen Rahmen
            if (photosMode && clockBackdrop) box.background = android.graphics.drawable.GradientDrawable().apply {
                // ab 2.54 (HP-120): dunkle Scheibe, Deckkraft fest oder nach Bildhelligkeit (adapt)
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.argb(((opacity ?: 0.6f) * 255).toInt(), 0, 0, 0))
            }
            // ab 2.54: auf Fotos helle Zeiger/Zahlen mit Schatten statt Theme-Textfarbe (helles Theme = dunkle Zeiger)
            if (photosMode) { clock.ink = Color.WHITE; clock.halo = 0x99000000.toInt() }
            add("clock", box, 0f, want.toInt(), want.toInt())
            clockView = clock
        } else {
            clockText = (text(big * k("clock"), clockColor ?: fg, "clock", v = SaverFitLine(a, big * k("clock"))) as SaverFitLine).also { v ->
                if (clockFont != "system") v.typeface = SaverClock.typeface(clockFont, false)
                // ab 3.3.6rc3: Uhrzeit (mit Sekunden) bleibt einzeilig – zu breit hochkant: Schrift kleiner statt Umbruch
                val sample = (if (cfg.optBoolean("seconds")) "00:00:00" else "00:00") + (if (use12h()) " PM" else "")
                val tw = v.paint.measureText(sample); val maxW = dm.widthPixels - 2 * pad.toFloat()
                if (tw > maxW) v.baseSize = v.textSize * maxW / tw * 0.97f
                // ab 3.3.7: in schmaler Spalte (z. B. Wetter daneben) zusätzlich verkleinert statt abgeschnitten (SaverFitLine)
                v.maxLines = 1
                add("clock", v, 0f) }
            clockDate?.let { pat -> clockDateText = text(small * 1.2f * k("clock"), fg, "clock").also { it.tag = pat; add("clock", it, 0f) } }
        }
        // M3-Uhr und gestapelte Uhr zeigen das Datum selbst
        if (dateOn() && clockStyle != "m3" && clockStyle != "stacked") dateText = text(small * 1.2f * k("date"), fg, "date").also { add("date", it, small * 0.3f) }
        if (cfg.optString("weather").isNotEmpty()) {
            val kw = k("weather")
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            weatherIcon = text(small * 1.5f * kw, fg, "weather").apply { typeface = Mdi.typeface; setPadding(0, 0, (small * 0.4f * kw).toInt(), 0) }
            // ab 3.3.7: Umbruch nur an den Trennern, zu breite Werte werden kleiner (Int#58, X1 mit großer Schrift)
            weatherText = text(small * 1.2f * kw, fg, "weather", v = SaverFitLine(a, small * 1.2f * kw)) as SaverFitLine
            row.addView(weatherIcon); row.addView(weatherText)
            // Clock-Weather zeigt das Wetter in der Uhr (Zeile bleibt für die Werte unsichtbar)
            if (clockStyle != "clock_weather") add("weather", row, small * 0.6f)
            targets += row to cfg.optString("weather")
        }
        val ents = cfg.optJSONArray("entities")
        for (i in 0 until (ents?.length() ?: 0)) {
            val id = ents!!.optString(i)
            val t = text(small * k("entities"), dim, "entities")
            add("entities", t, if (i == 0) small * 0.9f else small * (if (multiline()) 0.5f else 0.25f))
            infoRows += id to t
        }
        // ab 2.22: Wiedergabe – Cover klein links, Titel/Künstler; ohne Tasten
        val media = cfg.optJSONArray("media")
        val showCover = cfg.optBoolean("media_cover", true)
        val km = k("media")
        for (i in 0 until (media?.length() ?: 0)) {
            val id = media!!.optString(i)
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
            val cv = if (showCover) ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, small * 0.25f * km) }
                }
            } else null
            val t = text(small * km, fg, "media").apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = (minDim * 0.7f).toInt() }
            cv?.let { row.addView(it, LinearLayout.LayoutParams((small * 2.6f * km).toInt(), (small * 2.6f * km).toInt()).apply { marginEnd = (small * 0.5f).toInt() }) }
            row.addView(t)
            // ab 3.4.7b7 (Forum 1037274): unter Uhr/Datum/Wetter in derselben Stelle mehr Luft vor der ersten Wiedergabe
            add("media", row, mediaGap(small, first = i == 0, sharesClockCell = slot("media") == slot("clock") && hasElement("clock")))
            mediaRows += MediaRow(id, row, cv, t)
            if (!isPreview) { Probe.mark(t, "saver.media.text"); cv?.let { Probe.mark(it, "saver.media.cover") } }
            targets += row to id
        }
        // ab 3.4.2b6: Termine & To-dos – je Eintrag Symbol, Titel und Zeit; leer = ausgeblendet
        agendaCfg()?.let { ac ->
            val ka = k("agenda")
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; gravity = hg(slot("agenda")) }
            agendaStyle = SaverAgenda.style(cfg.optString("agenda_style"))
            agendaLook = SaverAgenda.Look(small, ka, fg, dim, C.WARNING, photosMode, minDim.toInt()) { size, color -> text(size, color, "agenda") }
            add("agenda", box, small * 0.9f)
            agendaBox = box; agendaC = ac; agendaSig = null; agendaDay = 0L
            if (!isPreview) Probe.mark(box, "saver.agenda")
        }
        // ab 3.4.9a7 („wie Live-Aktivitäten“): Kreis „Am Display“ als Feld der Anordnung (überdeckt nichts)
        whoBox = null
        if (!isPreview && whoOn() && WhoBadge.circleMode("saver")) {
            val wb = FrameLayout(a)
            whoDp = when (sizes.optString("who")) { "s" -> 36; "l" -> 72; else -> 52 }
            add("who", wb, small * 0.6f)
            whoBox = wb
            WhoBadge.fillCell(a, wb, whoDp)
        }
        val whoCell = cells[slot("who")]?.takeIf { whoBox != null &&
            listOf("clock", "weather", "entities", "media", "agenda").none { e -> slot(e) == slot("who") && hasElement(e) } }
        // ab 2.30b5: die Uhr steht frei auf dem Foto (Schatten); Hinterlegung nur mit „Hintergrund“ der Uhr (clock_backdrop)
        val clockCell = cells[slot("clock")]
        // Feld der Uhr ohne Hinterlegung, solange dort nur Uhr und Datum stehen
        val onlyClock = clockCell != null && listOf("weather", "entities", "media", "agenda").none { slot(it) == slot("clock") && hasElement(it) }
        // ab 3.4.4b1: Kacheln (agenda_style tiles) bringen ihre eigene Hinterlegung mit – Feld nur mit Terminen ohne Kachel
        val agendaCell = cells[slot("agenda")]?.takeIf { hasElement("agenda") && agendaStyle == "tiles" &&
            listOf("clock", "weather", "entities", "media").none { e -> slot(e) == slot("agenda") && hasElement(e) } }
        // ab 2.54 (HP-119/120): immer messen (auch ohne Hinterlegung), Schrift/Schatten/Uhr folgen der Helligkeit
        if (photosMode) scrim = Scrim(a, backdrop, small * 0.6f, opacity).also {
            // ab 2.33b3: Analoguhr mit Hintergrund bekommt nur die runde Scheibe, keine Kachel;
            // ab 2.54: beim weichen Schein bekommt auch die freie Uhr einen (sonst auf hellen Fotos unlesbar)
            it.targets = cells.values.filter { c -> c !== agendaCell && c !== whoCell && (!onlyClock || c !== clockCell || (clockBackdrop && !analog) ||
                (backdrop == "scrim" && !(clockBackdrop && analog))) }
            it.probes = cells.values.toList()
            it.onLum = { v, l -> adapt(v, l, backdrop, clockBackdrop, it) }
            r.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        cellViews = cells.values.toList()
        val grid = SlotGrid(a, cells, slot("clock").takeIf { hasElement("clock") }).apply { setPadding(pad, pad, pad, pad) }
        content = grid
        r.addView(grid, FrameLayout.LayoutParams(-1, -1))
        if (photosMode) caption = TextView(a).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, small); setTextColor(fg); includeFontPadding = false
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); setShadowLayer(small * 0.08f, 0f, small * 0.03f, 0xAA000000.toInt())
            visibility = View.GONE
        }.also {
            val pad = (minDim * 0.04f).toInt()
            // ab 2.29b2: Bildbeschriftung in eine freie Ecke (oben rechts kann z. B. das Wetter stehen)
            val corner = listOf("tr", "br", "tl", "bl").firstOrNull { it !in cells.keys } ?: "tr"
            val g = (if (corner[0] == 't') Gravity.TOP else Gravity.BOTTOM) or (if (corner[1] == 'r') Gravity.END else Gravity.START)
            r.addView(it, FrameLayout.LayoutParams(-2, -2, g).apply { setMargins(pad, pad, pad, pad) })
        }
        (a.window.decorView as? ViewGroup)?.addView(r, ViewGroup.LayoutParams(-1, -1)) ?: return
        root = r
        // ab 2.47 (HP-116): Live-Badges oben im Schoner (Einstellung „Im Bildschirmschoner“)
        if (!isPreview) Notifications.attachSaver(r)
        // Entitäten außerhalb des Dashboards beobachten (gemeinsames Zusatz-Abo)
        // ab 2.33b2: sun.sun für die Tageszeit mit beobachten – ohne Sonnen-Entität im Dashboard war die Phase immer „Tag“
        val ids = infoRows.map { it.first } + mediaRows.map { it.id } + listOfNotNull(cfg.optString("weather").ifEmpty { null }) +
            (if (cfg.optString("weather").isNotEmpty()) STATION_KEYS.mapNotNull { station(it) } else emptyList()) +
            listOfNotNull(if (photosMode) "sun.sun" else null)
        for (id in ids) a.client?.watch(id) { handler.post { update() } }?.takeIf { it >= 0 }?.let { watches += it }
        lastShift = -1L
        tick.run()
        if (agendaC != null) { subscribeAgenda(); renderAgenda() }
        // ab 2.48b1: neue Sitzung zeigt immer sofort ein Bild – ein verspäteter Ladevorgang der vorigen Sitzung konnte
        // shownUrl setzen, dann hielt showPhoto das (nie geladene) Bild für sichtbar und der Schoner blieb bis zu 15 min schwarz
        shownUrl = null; lastChange = 0L; lastKey = ""; lastCond = null
        if (photosMode) startPhotos(a, maxOf(dm.widthPixels, dm.heightPixels))
    }

    private fun lp(top: Float) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = top.toInt() }

    /** Schoner beenden; restore: bei „dashboard“ zur vorigen Seite zurück. */
    /** ab 3.3.9b6: Schoner deckt das Dashboard ganz ab (deckend, sichtbar) – Leerlauf-Animationen darunter ruhen. */
    val covering: Boolean
        get() = root?.let { it.isAttachedToWindow && it.visibility == View.VISIBLE && it.alpha >= 0.99f &&
            ((it.background as? android.graphics.drawable.ColorDrawable)?.alpha ?: 0) == 255 } ?: false

    /** ab 3.3.9b6: v liegt unter dem deckenden Schoner (gehört nicht zu ihm) und ist damit unsichtbar. */
    fun covers(v: View): Boolean {
        val r = root ?: return false
        if (!covering) return false
        var p: Any? = v
        while (p is View) { if (p === r) return false; p = p.parent }
        return true
    }

    fun hide(a: MainActivity, restore: Boolean = true) {
        if (previewRestore != null) { finishPreview("cancelled"); return }
        hidePageFx()
        removeView()
        val pv = prevView
        prevView = null
        // ab 2.30b5: mit „Startseite beim Einschalten“ nicht zur vorigen Seite zurück, sondern zur Startseite
        if (restore && Screen.homedBehindSaver) { a.wakeView()?.let { a.showView(it) }; return }
        if (restore && pv != null && !(Screen.homeOnWake && !Screen.on)) a.showView(pv)
    }

    private fun removeView() {
        handler.removeCallbacks(tick); handler.removeCallbacks(nextPhoto); handler.removeCallbacks(gridTick)
        val c = act?.client
        watches.forEach { c?.unsubscribe(it) }; watches.clear()
        handler.removeCallbacks(agendaTick); agendaSubs.forEach { c?.unsubscribe(it) }; agendaSubs.clear(); agendaTry.clear()
        agendaBox = null; agendaC = null; agendaLook = null; agendaTargets.clear(); agendaEvents.clear(); agendaTodos.clear()
        val had = root != null
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        music = null; lastBadges = null
        root = null; content = null; whoBox = null; clockText = null; clockView = null; dateText = null; clockDateText = null; weatherText = null; weatherIcon = null; photo = null; photoNext = null; caption = null; scrim = null; fx = null; cellViews = emptyList()
        video?.release(); video = null
        infoRows.clear(); mediaRows.clear(); targets.clear(); kenBurns?.cancel(); kenBurns = null; shownUrl = null
        gridViews.clear(); entItem = null; paused = false; pauseMark = null; history.clear(); pinUrl = null
        if (had && !isPreview) Notifications.detachSaver()
    }

    /**
     * ab 3.4.6b7: Glas-Wetter (Regen, Schnee, Nebel … an der Scheibe) über der gedimmten Dashboard-Seite.
     * Nimmt keine Berührung an (Tippen geht an die Seite bzw. an Screen.onTouch), Tönung nur leicht.
     */
    private fun showPageFx(a: MainActivity) {
        if (pageFx != null || !cfg.optBoolean("page_weather") || cfg.optString("weather").isEmpty()) return
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        val f = WeatherFx(a, true).apply { isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; photoMatchesPhase = true }
        host.addView(f, FrameLayout.LayoutParams(-1, -1))
        pageFx = f
        updatePageFx(a)
        handler.removeCallbacks(pageFxTick); handler.postDelayed(pageFxTick, 60_000L)
    }

    /** Nach setContentView (Seitenwechsel, Neuaufbau) wieder obenauf legen – setContentView nimmt alle Kinder weg. */
    fun reattachPageFx(a: MainActivity) {
        val f = pageFx ?: return
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (f.parent === host && host.indexOfChild(f) == host.childCount - 1) return
        (f.parent as? ViewGroup)?.removeView(f)
        host.addView(f, FrameLayout.LayoutParams(-1, -1))
    }

    private fun updatePageFx(a: MainActivity) {
        val f = pageFx ?: return
        val cond = testNow() ?: condNow(a)
        val coarse = PhotoPhase.coarse(phaseNow(a, cond))
        val night = coarse == "night" || cond == "clear-night"
        f.night = night; f.phase = if (night) "night" else coarse; f.cond = cond
    }

    private fun hidePageFx() {
        handler.removeCallbacks(pageFxTick)
        pageFx?.let { (it.parent as? ViewGroup)?.removeView(it) }
        pageFx = null
    }

    /** Schoner-Einstellungen agenda_* im Format der Karte. null = keine Kalender/To-do-Listen gewählt. */
    private fun agendaCfg(): Agenda.Cfg? {
        val cal = cfg.optJSONArray("agenda_calendars") ?: JSONArray()
        val td = cfg.optJSONArray("agenda_todos") ?: JSONArray()
        if (cal.length() + td.length() == 0) return null
        return Agenda.cfg(JSONObject().put("calendars", cal).put("todos", td)
            .put("show_before", cfg.opt("agenda_before") ?: 60).put("show_after", cfg.opt("agenda_after") ?: 0)
            .put("until", cfg.optString("agenda_until", "end")).put("todo_without_due", cfg.optString("agenda_todo_without_due", "hide"))
            .put("keep_overdue", cfg.optBoolean("agenda_keep_overdue", true)).put("max_items", cfg.optInt("agenda_max", 5))
            .put("days_ahead", cfg.optInt("agenda_days_ahead", 7))
            // ab 3.4.4b3: eigene Werte je Kalender/To-do-Liste
            .put("sources", cfg.optJSONObject("agenda_sources") ?: JSONObject()))
    }

    private fun subscribeAgenda() {
        val c = agendaC ?: return
        val cl = act?.client ?: return
        agendaSubs.forEach { cl.unsubscribe(it) }; agendaSubs.clear(); agendaTry.clear()
        c.calendars.forEach { (ent, _) -> subscribeAgendaSource(ent, 0) }
        for (ent in c.todos) subscribeAgendaSource(ent, 0)
    }

    /** Ein Kalender- oder To-do-Abo anlegen; [attempt] zählt die Wiederholungen nach Ablehnung. */
    private fun subscribeAgendaSource(ent: String, attempt: Int) {
        val c = agendaC ?: return
        val cl = act?.client ?: return
        val zone = HaTime.zone()
        val ci = c.calendars.indexOfFirst { it.first == ent }
        val id = if (ci >= 0) {
            val col = Agenda.calendarColor(ci, c.calendars[ci].second)
            cl.subscribe(Agenda.calendarPayload(ent, c, zone)) { ev ->
                val l = Agenda.parseEvents(ev, ent, col, zone)
                handler.post { if (agendaC != null) { agendaEvents[ent] = l; renderAgenda() } }
            }
        } else cl.subscribe(Agenda.todoPayload(ent)) { ev ->
            val l = Agenda.parseTodos(ev, ent, zone)
            handler.post { if (agendaC != null) { agendaTodos[ent] = l; renderAgenda() } }
        }
        if (id >= 0) { agendaSubs += id; agendaTry[id] = ent to attempt }
    }

    /**
     * ab 3.4.6b2: HA hat ein Kalender-/To-do-Abo abgelehnt. Typisch direkt nach einem HA-Neustart, solange
     * die Kalender-Integration (z. B. CalDAV/iCloud) noch lädt („entity not found“). Bis 3.4.6b1 blieb die
     * Liste dann leer, bis der Schoner neu aufgebaut wurde. Jetzt: neuer Versuch nach 10 s, dann länger
     * werdend bis 5 min, solange der Schoner diese Quelle zeigt. false = kein Agenda-Abo.
     */
    fun agendaSubscriptionFailed(id: Int, error: JSONObject): Boolean {
        val (ent, attempt) = agendaTry.remove(id) ?: return false
        agendaSubs.remove(id)
        val text = error.optString("message").ifEmpty { error.optString("code", "?") }
        if (error.optString("code") == "unauthorized") { AppLog.add("Termine: Abo ohne Berechtigung ($ent): $text"); return true }
        val delay = AGENDA_RETRY_MS.getOrElse(attempt) { AGENDA_RETRY_MS.last() }
        AppLog.add("Termine: Abo abgelehnt ($ent), neuer Versuch in ${delay / 1000} s: $text")
        val cfgNow = agendaC
        val cl = act?.client
        handler.postDelayed({
            val c = agendaC
            if (c === cfgNow && c != null && act?.client === cl && (c.todos.contains(ent) || c.calendars.any { it.first == ent }))
                subscribeAgendaSource(ent, attempt + 1)
        }, delay)
        return true
    }

    /** Nach Neuverbinden: Abos der alten Verbindung sind weg (HaClient leert die Handler). */
    fun reconnected() {
        if (agendaC == null) return
        agendaSubs.clear(); agendaTry.clear(); subscribeAgenda()
    }

    /** Neu zeichnen nur bei neuen Daten und zum nächsten Wechselzeitpunkt (kein Minutentakt), Tageswechsel holt neu. */
    private fun renderAgenda() {
        val box = agendaBox ?: return
        val c = agendaC ?: return
        val zone = HaTime.zone()
        val now = System.currentTimeMillis()
        val day = Agenda.dayStart(now, zone)
        if (agendaDay != 0L && day != agendaDay) subscribeAgenda()
        agendaDay = day
        val evs = agendaEvents.values.flatten(); val tds = agendaTodos.values.flatten()
        val shown = Agenda.visible(evs, tds, c, now)
        handler.removeCallbacks(agendaTick)
        val next = minOf(Agenda.nextChange(evs + tds, c, now), day + Agenda.DAY)
        handler.postDelayed(agendaTick, (next - now + 500).coerceIn(1000, 6 * 3_600_000L))
        val sig = "$agendaStyle:$day:" + shown.joinToString("|") { "${it.uid}:${it.title}:${it.overdue}:${Agenda.secondary(it, now, zone)}" } +
            if (agendaStyle == "timeline") ":" + SaverAgenda.nowIndex(shown, now) else ""
        if (sig == agendaSig) return
        agendaSig = sig
        val look = agendaLook ?: return
        agendaTargets.clear()
        agendaTargets += SaverAgenda.build(box.context, box, shown, now, zone, agendaStyle, look)
        box.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        content?.post { scrim?.invalidate() }
    }

    private fun update() {
        val a = act ?: return
        val now = Date()
        // ab 3.3.2b9: Zeitzone und Datum wie HA (Profil: resolveTimeZone, formatDateWeekdayDay)
        val tz = android.icu.util.TimeZone.getTimeZone(HaTime.zone().id)
        clockText?.parts = listOf(SimpleDateFormat((if (use12h()) "h:mm" else "HH:mm") + (if (cfg.optBoolean("seconds")) ":ss" else ""), I18n.locale).apply { timeZone = tz }.format(now))
        clockView?.invalidate(); scrim?.invalidate()
        dateText?.text = HaTime.dateWeekdayDay(now.time)
        clockDateText?.let { v -> v.text = SimpleDateFormat(v.tag as String, I18n.locale).apply { timeZone = tz }.format(now) }
        if (!a.panelReady) return
        val p = a.panel
        cfg.optString("weather").ifEmpty { null }?.let { id ->
            val st = p.state(id)
            // ab 2.51b1: „Wetter testen“ auch in der Wetterzeile (vorher echtes Wetter neben Testfoto → wirkte wirkungslos)
            // ab 3.3.5b6 (Int#58): Regen der Wetterstation gleicht den Zustand ab, Temperatur/Feuchte der Station haben Vorrang
            val cond = testNow() ?: condNow(a)
            // ab 3.3.5b9: Wetterwechsel (auch durch die Station) sofort zeigen statt erst bei der Prüfung je Minute:
            // mit „Bei Wetterwechsel“ gleich neues Foto, sonst wenigstens die Animation umstellen
            if (cond != lastCond) {
                val first = lastCond == null
                lastCond = cond
                if (!first && cond != null && (source() == "weather" || ambientWeather()) && photo != null && testNow() == null) {
                    if (changeWeather()) handler.post { showPhoto() } else fx?.cond = cond
                }
            }
            weatherIcon?.text = Mdi.glyph(Ha.WEATHER_ICON[cond] ?: "weather-partly-cloudy") ?: ""
            val tSt = station("station_temperature")?.let { p.state(it) }?.takeIf { WeatherStation.number(it.state) != null }
            val t = tSt?.state ?: st?.attrs?.opt("temperature")?.takeIf { it != JSONObject.NULL }?.toString()
            val unit = (if (tSt != null) tSt.attrs.optString("unit_of_measurement") else st?.attrs?.optString("temperature_unit"))?.ifEmpty { "°C" } ?: "°C"
            val hum = station("station_humidity")?.let { p.state(it) }?.let { WeatherStation.number(it.state) }
            val condText = if (cond != null && cond != st?.state) (Registry.translateState(id, cond, "") ?: condName(cond)) else st?.let { Ha.stateText(id, it) }
            weatherText?.parts = listOfNotNull(t?.let { "${Ha.fmtNum(it)} $unit" }, hum?.let { "${Ha.fmtNum(it)} %" }, condText)
        }
        for ((id, t) in infoRows) t.text = infoLine(id, p.state(id))
        for (m in mediaRows) {
            val st = p.state(m.id)
            val playing = AnnounceGuard.playing(m.id, st)
            val vis = if (playing) View.VISIBLE else View.GONE
            // ab 2.54 (HP-119): Kachel unter der Wiedergabe nach dem Layout neu zeichnen (blieb nach Ende stehen)
            if (m.row.visibility != vis) { m.row.visibility = vis; content?.post { scrim?.invalidate() } }
            if (!playing || st == null) continue
            val title = st.attrs.optString("media_title")
            val artist = st.attrs.optString("media_artist").ifEmpty { st.attrs.optString("media_album_name") }
            // ab 2.29 (HP-110): Inhalte nach media_content (title, artist, album, app)
            val md = listOf("title", "artist")
            m.text.text = listOfNotNull(
                if (has("media_content", "title", md)) title.ifEmpty { Ha.friendly(st, m.id) } else null,
                if (has("media_content", "artist", md)) st.attrs.optString("media_artist") else null,
                if (has("media_content", "album", md)) st.attrs.optString("media_album_name") else null,
                if (has("media_content", "app", md)) st.attrs.optString("app_name").ifEmpty { st.attrs.optString("source") } else null,
            ).filter { it.isNotEmpty() && it != "null" }.joinToString("\n").ifEmpty { Ha.friendly(st, m.id) }
            m.cover?.let { cv ->
                val pic = picture(st.attrs).takeIf { it.isNotEmpty() }
                if (pic == null) { cv.visibility = View.GONE } else { cv.visibility = View.VISIBLE; Images.load(pic, cv, (cv.layoutParams.width).coerceAtLeast(64)) }
            }
        }
        updateMusic(a)
        // Einbrennschutz: jede Minute leicht verschieben
        val minute = System.currentTimeMillis() / 60_000L
        if (minute != lastShift) {
            lastShift = minute
            val d = burnShift(a)
            content?.translationX = ((minute * 7) % 5 - 2) * d / 2
            content?.translationY = ((minute * 3) % 5 - 2) * d / 2
            if (d == 0f) lastShift = Long.MAX_VALUE  // aus: einmal auf 0, dann nicht mehr anfassen
        }
    }

    /**
     * ab 3.3.6b9 (HP-149): „Musik läuft“ – spielt eine Wiedergabe-Entität des Schoners, liegt die Ansicht über Foto und Uhr.
     * Pausiert die gezeigte Entität, bleibt sie stehen (Taste Weiter); aus/idle oder eine andere spielt → wechseln/weg.
     */
    private fun updateMusic(a: MainActivity) {
        val r = root ?: return
        val ids = if (cfg.optBoolean("music_view")) musicIds() else emptyList()
        val cur = music?.entity
        val id = ids.firstOrNull { a.panel.state(it).let { st -> AnnounceGuard.playing(it, st) && musicApp(st) } }
            ?: cur?.takeIf { it in ids && a.panel.state(it)?.let { st -> st.state == "paused" && musicApp(st) } == true }
        if (id == null) {
            music?.let { r.removeView(it); music = null; content?.visibility = View.VISIBLE; scrim?.visibility = View.VISIBLE
                Notifications.placeSaverRow(false, null); WhoBadge.musicChanged() }
            return
        }
        val st = a.panel.state(id) ?: return
        val m = music ?: run {
            val dm = a.resources.displayMetrics
            SaverMusic(a, minOf(dm.widthPixels, dm.heightPixels).toFloat(), dm.widthPixels >= dm.heightPixels).also {
                // unter Live-Badges und Bildbeschriftung einsortieren
                val at = (r.indexOfChild(content) + 1).coerceIn(0, r.childCount)
                r.addView(it, at, FrameLayout.LayoutParams(-1, -1))
                music = it
                it.avoid(lastBadges, a.dpi(8))
                it.avoidWho(lastWho)
                // ab 3.4.5 (HP-155): Live-Badges oben (Standard), unten oder unter der Uhr-/Wetterzeile
                it.onHeader = { hb -> musicBadges(hb) }
                content?.visibility = View.INVISIBLE
                r.post { WhoBadge.musicChanged() }
                // ab 3.3.7b2: Kachel-Hinterlegung der verdeckten Felder würde beim Foto-Hintergrund durchscheinen
                scrim?.visibility = View.INVISIBLE
            }
        }
        // ab 3.3.6rc4: Inhalt (Titel/Künstler/Album/App) und Cover wie in der Schoner-Karte „Wiedergabe“
        val mc = cfg.optJSONArray("media_content")?.let { j -> (0 until j.length()).map { j.optString(it) } }?.toSet() ?: setOf("title", "artist")
        m.background(cfg.optString("music_bg", "cover"), cfg.optInt("music_glass", 40), cfg.optBoolean("music_no_cover_photo"), cfg.optInt("music_photo_tint", 0))
        m.sourceStyle(cfg.optString("music_source_pos", "bottom_start"), cfg.optBoolean("music_source_edge", false), cfg.optString("music_source_style", "badge"))
        m.bind(id, st, mc, cfg.optBoolean("media_cover", true), cfg.optBoolean("music_source", false)) { eid, key -> a.panel.call(SaverMusic.service(key), JSONObject().put("entity_id", eid)) }
        // ab 3.4.5b7: Album oder Playlist? Einmal je Titel die Warteschlange fragen, danach Pille neu
        if (cfg.optBoolean("music_source", false)) SaverMusic.checkQueue(a.panel.client, id, st.attrs) { root?.post { if (music === m) updateMusic(a) } }
        // ab 3.3.6rc4: eigene Uhrzeit für jede Uhr-Art (analog/gezeichnet hatten keinen Text → Kopf ohne Uhr)
        val tz = android.icu.util.TimeZone.getTimeZone(HaTime.zone().id)
        val h12 = use12h()
        val time = SimpleDateFormat(if (h12) "h:mm" else "HH:mm", I18n.locale).apply { timeZone = tz }.format(Date())
        // ab 3.3.7b5: deutsch mit 24 h „11:15 Uhr“; Uhr und Wetter je an eigener Position
        m.place(cfg.optString("music_clock_pos", "top_center"), cfg.optString("music_weather_pos", "top_center"))
        m.header(if (I18n.de && !h12) "$time Uhr" else time, weatherText?.line?.ifEmpty { null })
    }

    /** ab 3.4.5 (HP-155): Lage der Live-Badges, solange „Musik läuft“ zu sehen ist ([headerBottom] = Unterkante Uhr/Wetter oben). */
    private fun musicBadges(headerBottom: Int?) {
        if (isPreview) return
        when (cfg.optString("music_badges_pos", "top")) {
            "bottom" -> Notifications.placeSaverRow(true, null)
            "below_clock" -> Notifications.placeSaverRow(false, headerBottom?.plus(act?.dpi(8) ?: 0))
            else -> Notifications.placeSaverRow(false, null)
        }
    }

    /** Zeile einer Info-Entität: Kalender = nächster Termin, To-do = offene Einträge, Wiedergabe = Titel, sonst Zustand. */
    /**
     * ab 2.54 (HP-119/120): Lesbarkeit nach Helligkeit l (0..1) unter dem Feld. Mit Hinterlegung bleibt die Schrift weiß,
     * der Schatten wird mit der Helligkeit kräftiger. Ohne Hinterlegung kippt sie auf sehr hellen Fotos in dunkles Grau
     * mit hellem Schein. Die Scheibe der Analoguhr dunkelt auf hellen Fotos stärker ab.
     */
    private val inkOrig = java.util.WeakHashMap<TextView, Int>()
    private fun adapt(cell: View, l: Float, backdrop: String, clockBackdrop: Boolean, sc: Scrim) {
        val darkInk = backdrop == "none" && l > 0.62f
        val ink = if (darkInk) 0xFF1E1E1E.toInt() else Color.WHITE
        val halo = if (darkInk) Color.argb(150, 255, 255, 255) else Color.argb((150 + 100 * l).toInt().coerceAtMost(255), 0, 0, 0)
        fun walk(v: View) {
            when (v) {
                is TextView -> { val sz = v.textSize; val orig = inkOrig.getOrPut(v) { v.currentTextColor }; v.setTextColor(if (darkInk) ink else orig)
                    v.setShadowLayer(sz * (0.08f + 0.10f * l), 0f, sz * 0.03f, halo) }
                is AnalogClock -> { v.ink = ink; v.halo = halo
                    if (clockBackdrop) (v.parent as? View)?.background?.let { bg -> (bg as? android.graphics.drawable.GradientDrawable)?.setColor(Color.argb((sc.alphaFor(l).coerceAtLeast(0.45f) * 255).toInt(), 0, 0, 0)) } }
                is ViewGroup -> for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(cell)
    }

    /** ab 2.29 (HP-110): 12-Stunden-Uhr nach time_format (wie die HA-Uhrkarte; „language“ = Sprache des Displays). */
    /** ab 3.3.2b9: ohne eigene Einstellung das HA-Profil (time_format), wie die Uhrkarte. */
    private fun use12h(): Boolean = !I18n.is24(cfg.optString("time_format").ifEmpty { I18n.timeFormat }, I18n.locale) {
        act?.let { android.text.format.DateFormat.is24HourFormat(it) } ?: true }

    private fun has(key: String, item: String, def: List<String>): Boolean {
        val a = cfg.optJSONArray(key) ?: return item in def
        return (0 until a.length()).any { a.optString(it) == item }
    }

    /** ab 2.29 (HP-110): Zeile nach entity_content (icon, name, state, last_changed) wie die Inhalte der Kachelkarte. */
    private fun infoLine(id: String, st: EntityState?): CharSequence {
        val def = listOf("name", "state")
        val parts = ArrayList<String>()
        val full = info(id, st)
        val name = nameOf(id, st)
        val value = if (full.startsWith("$name: ")) full.removePrefix("$name: ") else if (st == null) "" else full
        if (has("entity_content", "name", def)) parts += name
        if (has("entity_content", "state", def) && value.isNotEmpty()) parts += value
        if (has("entity_content", "last_changed", def) && st != null && st.lc > 0) parts += WeatherMoreInfo.relative(st.lc)
        // ab 2.54b5 (HP-121): mehrzeilig – Name oben, Wert (etwas kleiner) darunter
        val two = multiline() && parts.size >= 2 && has("entity_content", "name", def)
        val txt: CharSequence = if (two) android.text.SpannableStringBuilder(parts.first()).apply {
            append("\n"); val st0 = length; append(parts.drop(1).joinToString(" · "))
            setSpan(android.text.style.RelativeSizeSpan(0.85f), st0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else parts.joinToString(if (parts.size == 2 && has("entity_content", "name", def)) ": " else " · ")
        if (!has("entity_content", "icon", def)) return txt
        val g = Mdi.glyph(Ha.icon(id, st)) ?: return txt
        return android.text.SpannableStringBuilder().apply {
            append(g, TypefaceSpanCompat(Mdi.typeface), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append("  "); append(txt)
        }
    }

    /** ab 2.54b5 (HP-121): Name je Entität – eigener Text oder wie bei der Kachelkarte (Entität, Gerät, Bereich, Etage). */
    private fun nameOf(id: String, st: EntityState?): String =
        cfg.optJSONObject("entity_names")?.takeIf { it.has(id) }?.let { Ha.cardName(it, id, st, id) } ?: Ha.friendly(st, id)
    private fun multiline(): Boolean = cfg.optBoolean("entity_multiline", false)

    private fun info(id: String, st: EntityState?): String {
        val name = nameOf(id, st)
        if (st == null) return name
        val a = st.attrs
        val value = when (Ha.domain(id)) {
            "calendar" -> a.optString("message").ifEmpty { null }?.let { msg ->
                val start = a.optString("start_time")
                // start_time = Ortszeit ohne Zone (new Date wie in HA); Formate über HaTime (ab 3.3.2b9)
                val whenTxt = HaTime.parseMs(start)?.let { ms ->
                    val local = java.time.ZoneId.systemDefault()
                    val same = java.time.Instant.ofEpochMilli(ms).atZone(local).toLocalDate() == java.time.LocalDate.now(local)
                    if (a.optBoolean("all_day")) (if (same) I18n.s(R.string.txt_today) else HaTime.dateWeekdayVeryShortDate(ms, local))
                    else if (same) HaTime.time(ms, local) else HaTime.format(ms, "EEEMMMdjmm", local)
                }
                listOfNotNull(whenTxt, msg).joinToString("  ")
            } ?: I18n.s(R.string.txt_no_events)
            "todo" -> st.state.toIntOrNull()?.let { I18n.s(R.string.todo_open, it) } ?: st.state
            "media_player" -> if (st.state == "playing" || st.state == "paused")
                listOf(a.optString("media_title"), a.optString("media_artist")).filter { it.isNotEmpty() }.joinToString(" – ").ifEmpty { Ha.stateText(id, st) }
                else Ha.stateText(id, st)
            else -> Ha.stateText(id, st)
        }
        return "$name: $value"
    }

    // --- Fotos ---

    /** ab 2.30: Bildliste je Quelle (photo_source); Medienordner werden erst durchsucht. */
    private fun startPhotos(a: MainActivity, size: Int) {
        if (gridViews.isNotEmpty()) { gridTick.run(); return }
        if (photos.isNotEmpty()) { showPhoto(); return }
        when (source()) {
            // ab 3.4.6b3 (HP-156): nur noch das Wetterfoto zum jetzigen Wetter, das Vorhersage-Bild (forecast_photo) ist entfallen
            "weather" -> { photos += "wx:now"; showPhoto(); return }
            "motif" -> { photos += "mo:"; showPhoto(); return }
            "ambient" -> { photos += "am:"; showPhoto(); return }
            "entities" -> { photos.addAll(photoEntities().map { "ent:$it" }); showPhoto(); return }
        }
        val src = cfg.optString("photos").lines().map { it.trim() }
            .filter { it.isNotEmpty() && it.lowercase() !in LEGACY && !it.startsWith("image.") && !it.startsWith("camera.") }
        photos.addAll(src.filter { !it.startsWith("media-source://") })
        val media = src.filter { it.startsWith("media-source://") }
        if (media.isEmpty()) { photos.shuffle(); showPhoto(); return }
        var open = media.size
        fun done() { open--; if (open == 0) handler.post { photos.shuffle(); photoIdx = 0; showPhoto() } }
        for (m in media) browse(a, m, 1) { list -> handler.post { photos.addAll(list.map { "ms:$it" }); done() } }
    }

    /**
     * Bildadresse wie im HA-Frontend: entity_picture_local (HA-Proxy) vor entity_picture. Sonst lädt z. B. ein WiiM-Player
     * sein Cover direkt vom Gerät mit selbstsigniertem Zertifikat und es bleibt leer (GitHub Integration#11).
     */
    private fun picture(a: JSONObject): String = Ha.str(a, "entity_picture_local").ifEmpty { Ha.str(a, "entity_picture") }

    /** ab 2.30: Raster – jedes Feld holt das aktuelle Bild seiner Entität (Kamera: neues Standbild). */
    private fun refreshGrid() {
        val a = act ?: return
        if (!a.panelReady) return
        for ((id, iv) in gridViews) {
            val pic = a.panel.state(id)?.attrs?.let { picture(it) }.orEmpty()
            if (pic.isEmpty() || pic == "null") continue
            val u = pic + (if (pic.contains('?')) "&" else "?") + "_t=${System.currentTimeMillis() / 1000}"
            Images.load(u, iv, maxOf(iv.width, iv.height, 320), useCache = false)
        }
    }

    /** ab 2.27 (HP-102): freie Wetterfotos aus dem Repository (weather/index.json), je Zustand; Openverse nur als Ersatz */
    private val WX_REPO = "https://raw.githubusercontent.com/chochb/HA-Panel/main/weather/"
    private val GLASS_PHOTOS = listOf("rainy-3.jpg", "rainy-4.jpg")
    private val TEST_MS = 120_000L
    private var wxIndex: JSONObject? = null
    private var wxIndexAt = 0L

    /** Erster Schlüssel aus [keys] mit Fotos; cb(schlüssel, urls). */
    private fun repoPhotos(keys: List<String>, cb: (String?, List<String>) -> Unit) {
        // ab 2.51b1: mit Glas-Effekt keine Fotos, die selbst Tropfen auf Glas zeigen (sonst doppelt)
        fun list(ix: JSONObject?, k: String) = ix?.optJSONObject("photo")?.optJSONArray(k)?.let { a -> (0 until a.length()).map { WX_REPO + a.optString(it) } }.orEmpty()
            .filterNot { weatherFx() && GLASS_PHOTOS.any { g -> it.endsWith(g) } }
        fun pick(ix: JSONObject?) { for (k in keys) { val l = list(ix, k); if (l.isNotEmpty()) { cb(k, l); return } }; cb(null, emptyList()) }
        if (wxIndex != null && System.currentTimeMillis() - wxIndexAt < 12 * 3600_000L) { pick(wxIndex); return }
        Thread {
            val ix = runCatching {
                val c = java.net.URL(WX_REPO + "index.json").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
                JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            }.onFailure { AppLog.add("Wetterbilder: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()
            handler.post { if (ix != null) { wxIndex = ix; wxIndexAt = System.currentTimeMillis() }; pick(ix ?: wxIndex) }
        }.start()
    }

    /** ab 2.29b5: Pixabay-Treffer je Suche (Integration speichert 24 h); ab 2.29b7 ohne Fotografen-Angabe (privat genutzt). */
    private val pxCache = HashMap<String, Pair<Long, List<String>>>()

    private fun orientation(a: MainActivity): String = a.resources.displayMetrics.let { if (it.widthPixels >= it.heightPixels) "landscape" else "portrait" }

    private fun onlinePhotos(a: MainActivity, cond: String, phase: String, cb: (List<String>) -> Unit) {
        val orient = orientation(a)
        // ab 2.30b4: mehrere Motive (Integration 0.63.0b3: photo_motifs), sonst das eine aus photo_motif
        val arr = cfg.optJSONArray("photo_motifs")
        val motifs = (0 until (arr?.length() ?: 0)).map { arr!!.optString(it) }.filter { it.isNotEmpty() }.ifEmpty { listOf(cfg.optString("photo_motif", "landscape")) }
        pixabay(a, "$cond|$phase|$orient|${motifs.joinToString(",")}", "Wetterfotos Pixabay", JSONObject().put("type", "hapanel/device/weather_photos")
            .put("condition", cond).put("phase", phase).put("orientation", orient).put("motif", motifs.first()).put("motifs", org.json.JSONArray(motifs)), cb)
    }

    /** ab 2.30: Quelle „Motiv“ – Pixabay-Fotos zu einem Thema (ersetzt die Zufallsfotos von picsum.photos). */
    private fun motifPhotos(a: MainActivity, cb: (List<String>) -> Unit) {
        val orient = orientation(a)
        // ab 2.30b3: mehrere Themen; mit Auslöser Tageszeit passende Fotos zu Morgen, Tag, Abend, Nacht
        val arr = cfg.optJSONArray("motif_topics")
        val topics = (0 until (arr?.length() ?: 0)).map { arr!!.optString(it) }.filter { it.isNotEmpty() }.ifEmpty { listOf(cfg.optString("motif_topic", "nature")) }
        val phase = if (changePhase() || testPhaseNow() != null) phaseNow(a, null) else null
        val req = JSONObject().put("type", "hapanel/device/motif_photos").put("topics", org.json.JSONArray(topics)).put("orientation", orient)
        phase?.let { req.put("phase", it) }
        pixabay(a, "topic|${topics.joinToString(",")}|$orient|$phase", "Motiv-Fotos Pixabay", req, cb)
    }

    /** ab 3.4.6 (HP-153): Ambient folgt dem Wetter (Schalter, braucht Wetter-Entität). */
    private fun ambientWeather(): Boolean = source() == "ambient" && cfg.optBoolean("ambient_weather", true) && cfg.optString("weather").isNotEmpty()

    /** Videobreite: 720p auf schwachen Displays (Android < 9, ≤ 1440 px, wenig RAM), sonst 1080p; fest wählbar. */
    private fun ambientWidth(a: MainActivity): Int = when (cfg.optString("ambient_quality")) {
        "720" -> 1280
        "1080" -> 1920
        else -> {
            val dm = a.resources.displayMetrics
            val low = (a.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
            if (android.os.Build.VERSION.SDK_INT < 28 || maxOf(dm.widthPixels, dm.heightPixels) <= 1440 || low) 1280 else 1920
        }
    }

    private val amCache = HashMap<String, Pair<Long, List<JSONObject>>>()

    /** ab 3.4.6 (HP-153): Ambient-Liste (Videos/Standbilder) über die Integration, 3 h zwischengespeichert. */
    private fun ambientMedia(a: MainActivity, cond: String?, cb: (List<JSONObject>) -> Unit) {
        val orient = orientation(a)
        val width = ambientWidth(a)
        val kind = if (cfg.optString("ambient_quality") == "photo") "photo" else cfg.optString("ambient_kind", "mix")
        val phase = if (changePhase() || ambientWeather() || testPhaseNow() != null) phaseNow(a, cond) else null
        val k = "$cond|$phase|$orient|$width|$kind"
        amCache[k]?.let { if (System.currentTimeMillis() - it.first < 3 * 3600_000L && it.second.isNotEmpty()) { cb(it.second); return } }
        val c = a.client
        val req = JSONObject().put("type", "hapanel/device/ambient_media").put("device_id", a.deviceId).put("max_width", width)
            .put("kind", kind).put("orientation", orient)
        cond?.let { req.put("condition", it) }
        phase?.let { req.put("phase", it) }
        if (c == null || a.deviceId.isEmpty() || c.request(req) { ok, msg ->
                val arr = if (ok) msg.optJSONObject("result")?.optJSONArray("media") else null
                if (!ok) AppLog.add("Ambient Pixabay: ${msg.optJSONObject("error")?.optString("message")}")
                val list = (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr!!.optJSONObject(i)?.takeIf { it.optString("url").startsWith("/api/hapanel/") } }
                handler.post { if (list.isNotEmpty()) amCache[k] = System.currentTimeMillis() to list.shuffled(); cb(amCache[k]?.second ?: emptyList()) }
            } < 0) cb(emptyList())
    }

    /** Pixabay-Treffer über die Integration (Schlüssel bleibt in HA, Bilder liefert HA aus), 3 h zwischengespeichert. */
    private fun pixabay(a: MainActivity, k: String, label: String, req: JSONObject, cb: (List<String>) -> Unit) {
        pxCache[k]?.let { if (System.currentTimeMillis() - it.first < 3 * 3600_000L && it.second.isNotEmpty()) { cb(it.second); return } }
        val c = a.client
        req.put("device_id", a.deviceId)
        if (c == null || a.deviceId.isEmpty() || c.request(req) { ok, msg ->
                val arr = if (ok) msg.optJSONObject("result")?.optJSONArray("photos") else null
                if (!ok) AppLog.add("$label: ${msg.optJSONObject("error")?.optString("message")}")
                val list = (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr!!.optJSONObject(i)?.let { o ->
                    o.optString("url").takeIf { it.startsWith("/api/hapanel/") } } }
                handler.post { if (list.isNotEmpty()) pxCache[k] = System.currentTimeMillis() to list.shuffled(); cb(pxCache[k]?.second ?: emptyList()) }
            } < 0) cb(emptyList())
    }

    /** ab 2.29b10: nächstes Bild auf Wunsch (Konfigseite); ban = aktuelles Pixabay-Bild der Integration als unpassend melden. */
    private var forceNew = false

    // --- ab 3.3.8b1: Vorschau für die Konfigseite (Integration ab 3.1.7b1) ---
    private var previewStep: Runnable? = null
    private var previewRestore: (() -> Unit)? = null
    private var previewCb: ((String?, String?) -> Unit)? = null

    /**
     * Schoner unsichtbar mit den Werten dieses Displays aufbauen (plus Abweichungen over, Wetter/Tageszeit zum Testen),
     * nach dem ersten Bild als JPEG (Base64) zeichnen und wieder abbauen. cb(bild, hinweis): hinweis "running" = der
     * Schoner läuft gerade und wurde so gezeichnet, wie er ist; "dashboard" = Dashboard-Seite, kein eigenes Bild.
     */
    /** Vorschau für die Konfigseite (Bild, kein Anzeigen). ab 3.3.8b3 immer in einer eigenen, unsichtbaren Instanz:
     *  vorher bekam man bei laufendem Schoner nur ein Bildschirmfoto, die Auswahl (Inhalt, Wetter, Tageszeit …) wirkte nicht. */
    fun preview(a: MainActivity, over: JSONObject?, weather: String?, phase: String?, cb: (String?, String?) -> Unit) {
        if (isPreview) { cb(null, "failed"); return }
        val merged = JSONObject(cfg.toString())
        over?.keys()?.forEach { k -> merged.put(k, over.get(k)) }
        if (merged.optString("content") == "dashboard") { cb(null, "dashboard"); return }
        previewInst?.finishPreview("cancelled")
        val p = SaverCore(true)
        previewInst = p
        p.runPreview(a, merged, weather, phase) { img, note -> if (previewInst === p) previewInst = null; cb(img, note) }
    }

    private var previewInst: SaverCore? = null

    private fun runPreview(a: MainActivity, merged: JSONObject, weather: String?, phase: String?, cb: (String?, String?) -> Unit) {
        act = a
        cfg = merged
        if (!weather.isNullOrEmpty()) { testCond = weather; testUntil = Long.MAX_VALUE }
        if (!phase.isNullOrEmpty()) { testPhase = when (phase) { "dawn" -> "sunrise"; "dusk" -> "sunset"; else -> phase.takeIf { it in PhotoPhase.PHASES } }; testPhaseUntil = Long.MAX_VALUE }
        show(a)
        val r = root ?: run { cb(null, "failed"); return }
        r.visibility = View.INVISIBLE
        // erst nach show(): show() beendet eine laufende Vorschau
        previewRestore = {}
        previewCb = cb
        val photosMode = merged.optString("content") == "photos"
        val start = System.currentTimeMillis()
        val step = object : Runnable {
            override fun run() {
                val rr = root ?: run { finishPreview("cancelled"); return }
                val waited = System.currentTimeMillis() - start
                val ready = !photosMode || (gridViews.isNotEmpty() && waited > 2500) || (shownUrl != null && waited > transitionMs() + 500)
                if (!ready && waited < 15_000) { handler.postDelayed(this, 300); return }
                val img = snap(rr)
                finishPreview(if (ready) null else "timeout", img)
            }
        }
        previewStep = step
        handler.postDelayed(step, 700)
    }

    private fun finishPreview(note: String?, img: String? = null) {
        previewStep?.let { handler.removeCallbacks(it) }; previewStep = null
        val restore = previewRestore ?: return
        val cb = previewCb
        previewRestore = null; previewCb = null
        removeView(); restore()
        cb?.invoke(img, note)
    }

    private fun encode(src: android.graphics.Bitmap): String? = runCatching {
        val sc = (1024f / maxOf(src.width, src.height)).coerceAtMost(1f)
        val bmp = if (sc < 1f) android.graphics.Bitmap.createScaledBitmap(src, (src.width * sc).toInt().coerceAtLeast(1), (src.height * sc).toInt().coerceAtLeast(1), true).also { src.recycle() } else src
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out); bmp.recycle()
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }.getOrNull()

    /** Hardware-Bitmaps (Cover, Fotos) lassen sich nicht in eine Software-Leinwand zeichnen – für das Vorschaubild kopieren. */
    private fun softBitmaps(v: View) {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        if (v is ImageView) (v.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf { it.config == android.graphics.Bitmap.Config.HARDWARE }
            ?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)?.let { v.setImageBitmap(it) }
        (v.background as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf { it.config == android.graphics.Bitmap.Config.HARDWARE }
            ?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)?.let { v.background = android.graphics.drawable.BitmapDrawable(v.resources, it) }
        if (v is ViewGroup) for (i in 0 until v.childCount) softBitmaps(v.getChildAt(i))
    }

    private fun snap(v: View): String? = runCatching {
        val w = v.width; val h = v.height
        if (w <= 0 || h <= 0) return@runCatching null
        softBitmaps(v)
        val sc = (1024f / maxOf(w, h)).coerceAtMost(1f)
        val bmp = android.graphics.Bitmap.createBitmap((w * sc).toInt().coerceAtLeast(1), (h * sc).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp); c.scale(sc, sc); v.draw(c)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out); bmp.recycle()
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }.getOrNull()

    fun next(ban: Boolean) {
        val a = act ?: return
        if (root == null) return
        val cur = shownUrl
        if (ban && cur != null && cur.contains("/api/hapanel/pixabay/")) {
            val path = cur.substring(cur.indexOf("/api/hapanel/"))
            for ((k, v) in pxCache.toList()) pxCache[k] = v.first to v.second.filter { !cur.endsWith(it) }
            a.client?.request(JSONObject().put("type", "hapanel/device/photo_ban").put("device_id", a.deviceId).put("url", path)) { _, _ -> }
            AppLog.add("Bildschirmschoner: Bild aussortiert")
        }
        forceNew = true
        showPhoto()
    }

    // --- ab 2.54b5 (HP-115): Gesten im Schoner ---

    /** Belegbare Gesten und Aktionen; Werkseinstellung wie im Vorschlag (links = nächstes Bild …). */
    val GESTURE_KINDS = listOf("left", "right", "up", "down", "double")
    val GESTURE_ACTIONS = listOf("none", "next", "prev", "pause", "close", "screen_off", "ha")
    private val GESTURE_DEFAULTS = mapOf("left" to "next", "right" to "prev", "up" to "close", "down" to "screen_off", "double" to "pause")
    private var paused = false
    private var pauseMark: TextView? = null
    private val history = mutableListOf<String>()
    private var pinUrl: String? = null

    fun gesturesOn(): Boolean = cfg.optBoolean("gestures", true)
    fun gestureAction(kind: String): String =
        cfg.optJSONObject("gesture_actions")?.optString(kind)?.takeIf { it in GESTURE_ACTIONS } ?: GESTURE_DEFAULTS[kind] ?: "none"
    fun doubleOn(): Boolean = gesturesOn() && (Gestures.saverCombos?.let { Gestures.saverMatch("double") != null } ?: (gestureAction("double") != "none"))

    /** ab 3.4.8a1: andere Aktionen als die des Schoners führt die Aktivität aus (wie im Dashboard). */
    var runCombo: ((Gestures.Combo) -> Unit)? = null

    /** Screen: Geste im Schoner ausführen; false = nicht belegt (dann beendet die Berührung den Schoner wie bisher). */
    fun gesture(kind: String): Boolean {
        val a = act ?: return false
        // ab 3.4.8a1: gemeinsame Gestenliste (kind = left1 … down3 oder double)
        if (Gestures.saverCombos != null) {
            val c = Gestures.saverMatch(kind) ?: return false
            AppLog.add("Bildschirmschoner: Geste „${c.name}“ ($kind) → ${c.action}")
            when (c.action) {
                "saver_next" -> if (root != null) next(false)
                "saver_prev" -> prev()
                "saver_pause" -> togglePause()
                "saver_close" -> Screen.hideSaver("Geste")
                else -> runCombo?.invoke(c) ?: return false
            }
            return true
        }
        // alte feste Belegung: nur ein Finger
        if (kind != "double" && !kind.endsWith("1")) return false
        val base = kind.trimEnd('1')
        val action = gestureAction(base)
        AppLog.add("Bildschirmschoner: Geste $base → $action")
        when (action) {
            "next" -> if (root != null) next(false)
            "prev" -> prev()
            "pause" -> togglePause()
            "close" -> Screen.hideSaver("Geste")
            "screen_off" -> Screen.setOn(false, "Geste")
            "ha" -> a.sendGesture(if (base == "double") "tap" else "swipe", "saver_$base")
            else -> return false
        }
        return true
    }

    /** Voriges Bild (Verlauf der gezeigten Bilder); ohne Verlauf ein neues. */
    fun prev() {
        if (root == null) return
        if (history.size >= 2) { history.removeAt(history.size - 1); pinUrl = history.removeAt(history.size - 1) }
        forceNew = true
        showPhoto()
    }

    /** Diashow anhalten/fortsetzen; angehalten zeigt ein kleines Pause-Zeichen. */
    fun togglePause() {
        val r = root ?: return
        val a = act ?: return
        paused = !paused
        if (paused) {
            handler.removeCallbacks(nextPhoto); kenBurns?.pause(); video?.pause()
            val t = TextView(a).apply {
                typeface = Mdi.typeface; text = Mdi.glyph("mdi:pause-circle-outline") ?: "II"
                textSize = 28f; setTextColor(0xE6FFFFFF.toInt()); setShadowLayer(8f, 0f, 1f, 0x99000000.toInt())
            }
            val m = a.dpi(16)
            r.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(m, m, m, m) })
            pauseMark = t
        } else {
            pauseMark?.let { r.removeView(it) }; pauseMark = null
            kenBurns?.resume(); video?.resume()
            showPhoto()
        }
    }

    /** ab 2.30b6: Wetter testen (Konfigseite): Zustand für 2 Minuten statt des echten Wetters, leer = Ende */
    private var testCond: String? = null
    private var testUntil = 0L
    private val testEnd = Runnable { testCond = null; act?.let { updatePageFx(it) }; if (root != null) { forceNew = true; showPhoto() } }

    fun testWeather(cond: String?) {
        handler.removeCallbacks(testEnd)
        testCond = cond?.ifEmpty { null }
        testUntil = System.currentTimeMillis() + TEST_MS
        if (testCond != null) handler.postDelayed(testEnd, TEST_MS)
        AppLog.add("Bildschirmschoner: Wetter testen ${testCond ?: "aus"}")
        act?.let { updatePageFx(it) }
        if (root == null) return
        forceNew = true
        showPhoto()
    }

    private fun testNow(): String? = testCond?.takeIf { System.currentTimeMillis() < testUntil }

    /** ab 3.3.5b6 (Int#58): Sensoren der Wetterstation; leer = Wert der Wetter-Entität */
    private val STATION_KEYS = listOf("station_temperature", "station_humidity", "station_rain")
    private fun station(key: String): String? = cfg.optString(key).takeIf { it.contains('.') }

    /** Zustand jetzt: Wetter-Entität, mit dem Regen der Wetterstation abgeglichen (meldet sie trocken, kein Regenbild). */
    private fun condNow(a: MainActivity): String? {
        val raw = cfg.optString("weather").ifEmpty { null }?.let { if (a.panelReady) a.panel.state(it)?.state else null }
        val rid = station("station_rain") ?: return raw
        return WeatherStation.condition(raw, WeatherStation.rain(rid, if (a.panelReady) a.panel.state(rid)?.state else null))
    }

    /** ab 2.32b3: Tageszeit testen (Konfigseite): dawn|day|dusk|night für 2 Minuten statt des Sonnenstands, leer = Ende */
    private var testPhase: String? = null
    private var testPhaseUntil = 0L
    private val testPhaseEnd = Runnable { testPhase = null; if (root != null) { forceNew = true; showPhoto() } }

    fun testTimeOfDay(phase: String?) {
        handler.removeCallbacks(testPhaseEnd)
        testPhase = when (phase) { "dawn" -> "sunrise"; "dusk" -> "sunset"; else -> phase?.takeIf { it in PhotoPhase.PHASES } }
        testPhaseUntil = System.currentTimeMillis() + TEST_MS
        if (testPhase != null) handler.postDelayed(testPhaseEnd, TEST_MS)
        AppLog.add("Bildschirmschoner: Tageszeit testen ${testPhase ?: "aus"}")
        if (root == null) return
        forceNew = true
        showPhoto()
    }

    private fun testPhaseNow(): String? = testPhase?.takeIf { System.currentTimeMillis() < testPhaseUntil }

    /** gewähltes Foto je Platz und Suchbegriff: bleibt, bis sich das Wetter ändert */
    private val wxChosen = HashMap<String, Pair<String, String>>()
    private fun condName(c: String?) = if (c == null) "" else if (I18n.de) Ha.COND[c] ?: c else c

    /** Bilder eines Medienordners (eine Unterordner-Ebene). */
    private fun browse(a: MainActivity, id: String, depth: Int, cb: (List<String>) -> Unit) {
        val c = a.client
        if (c == null || c.request(JSONObject().put("type", "media_source/browse_media").put("media_content_id", id)) { ok, msg ->
                val kids = if (ok) msg.optJSONObject("result")?.optJSONArray("children") else null
                if (kids == null) { AppLog.add("Bildschirmschoner: Ordner $id nicht lesbar"); cb(emptyList()); return@request }
                val imgs = mutableListOf<String>()
                val dirs = mutableListOf<String>()
                for (i in 0 until kids.length()) {
                    val k = kids.optJSONObject(i) ?: continue
                    val cid = k.optString("media_content_id")
                    if (k.optString("media_class") == "image" || k.optString("media_content_type").startsWith("image/")) imgs += cid
                    else if (k.optBoolean("can_expand") && depth > 0) dirs += cid
                }
                if (dirs.isEmpty()) { cb(imgs); return@request }
                var open = dirs.size
                for (d in dirs) browse(a, d, depth - 1) { sub -> synchronized(imgs) { imgs += sub; open-- ; if (open == 0) cb(imgs) } }
            } < 0) cb(emptyList())
    }

    /** ab 2.27b8: Bildwechsel interval (alle N s) | weather (nur bei Wetter-/Tageszeitwechsel) | off (erstes Bild bleibt). */
    private fun changeMode(): String = cfg.optString("photo_change", "interval").takeIf { it in setOf("interval", "weather", "off") } ?: "interval"
    /** ab 2.30b3: Auslöser kombinierbar (Integration 0.63.0b2); ohne die Schlüssel aus photo_change abgeleitet */
    private fun changeTimer(): Boolean = if (cfg.has("change_timer")) cfg.optBoolean("change_timer", true) else changeMode() == "interval"
    private fun changePhase(): Boolean = if (cfg.has("change_phase")) cfg.optBoolean("change_phase") else changeMode() == "weather"
    private fun changeWeather(): Boolean = if (cfg.has("change_weather")) cfg.optBoolean("change_weather") else changeMode() == "weather"
    private var lastChange = 0L
    private var lastKey = ""
    /** ab 3.3.5b9: zuletzt gezeigter Zustand (Wetter-Entität mit Station), für sofortigen Wechsel in [update] */
    private var lastCond: String? = null

    /**
     * ab 2.27b3: Tageszeit aus der Sonnenhöhe; ab 2.32b4 in 6 Stufen ([PhotoPhase.fromSun]):
     * twilight_am | sunrise | day | sunset | twilight_pm | night. Grob (Wetterfotos/-animation) über [PhotoPhase.coarse].
     */
    private fun phaseNow(a: MainActivity, cond: String?): String {
        testPhaseNow()?.let { return it }
        val sun = if (a.panelReady) a.panel.state("sun.sun") else null
        val elev = sun?.attrs?.optDouble("elevation", Double.NaN)?.takeUnless { it.isNaN() }
        return if (elev == null) (if (sun?.state == "below_horizon" || cond == "clear-night") "night" else "day")
            else PhotoPhase.fromSun(elev, sun.attrs.optBoolean("rising"))
    }

    /** Was die Auslöser Tageszeit/Wetter beobachten; ändert sich der Wert, kommt ein neues Bild. */
    private fun triggerKey(a: MainActivity): String {
        val cond = condNow(a)
        return listOf(if (changePhase()) phaseNow(a, cond) else "", if (changeWeather()) cond.orEmpty() else "").joinToString("|")
    }
    /** Übergang fade | kenburns (überblenden + langsamer Zoom) | cut, Dauer in ms. */
    private fun transition(): String = cfg.optString("photo_transition", "fade").takeIf { it in setOf("fade", "kenburns", "cut") } ?: "fade"
    private fun transitionMs(): Long = cfg.optInt("transition_ms", 1500).coerceIn(200, 5000).toLong()
    /** zuletzt gezeigte Bild-URL (Wechsel nur bei neuem Bild) */
    private var shownUrl: String? = null
    private var kenBurns: android.animation.Animator? = null

    /** ab 3.4.2b2: Fehlversuche des aktuellen Bildes in Folge; die ersten [PHOTO_RETRIES] werden nach 5 s wiederholt. */
    private var photoFails = 0
    private val PHOTO_RETRIES = 3
    /** ab 3.4.2b2: nächster Aufruf soll nach Ladefehler sofort ein Bild laden (nicht auf Auslöser warten). */
    private var photoRetry = false

    private fun showPhoto() {
        handler.removeCallbacks(nextPhoto)
        val retry = photoRetry; photoRetry = false
        val a = act ?: return
        val iv = photo ?: return
        if (photos.isEmpty()) return
        // ab 2.30: Bildentitäten im Wechsel – bis „Wechsel nach“ abgelaufen ist, nur ein neues Standbild derselben Entität
        val ents = source() == "entities"
        val now = System.currentTimeMillis()
        val every = cfg.optInt("photo_interval", 30).coerceAtLeast(5) * 1000L
        // ab 2.30b3: Auslöser Zeit, Tageszeit, Wetter (kombinierbar); ohne fälligen Auslöser bleibt das Bild
        val timer = ents || changeTimer()
        val watch = !ents && (changePhase() || changeWeather())
        val key = if (watch) triggerKey(a) else ""
        if (!ents && shownUrl != null && !forceNew && !retry) {
            val due = timer && now - lastChange >= every - 500
            val fired = watch && key != lastKey
            if (!due && !fired) {
                val wait = listOfNotNull(if (timer) (every - (now - lastChange)).coerceAtLeast(1000L) else null, if (watch) 60_000L else null).minOrNull()
                if (wait != null) handler.postDelayed(nextPhoto, wait)
                return
            }
        }
        if (!ents) { lastChange = now; lastKey = key }
        val stay = ents && !forceNew && entItem != null && entItem in photos && now - entShownAt < every
        // ab 2.32b2: eigene Fotos mit Auslöser Tageszeit nur aus dem passenden Ordner/Namen (PhotoPhase)
        if (!stay && source() == "own" && (changePhase() || testPhaseNow() != null)) photoIdx = PhotoPhase.next(photos, phaseNow(a, null), photoIdx)
        val item = if (stay) entItem!! else photos[photoIdx % photos.size].also { photoIdx = (photoIdx + 1) % photos.size }
        if (ents) { if (!stay) { entItem = item; entShownAt = now }; forceNew = false }
        val dm = a.resources.displayMetrics
        val size = maxOf(dm.widthPixels, dm.heightPixels)
        val mode = if (timer) "interval" else if (watch) "weather" else "off"
        // Auslöser Tageszeit/Wetter: jede Minute prüfen; off: kein Wechsel
        val interval = if (ents) minOf(every, refreshMs(), every - (now - entShownAt)).coerceAtLeast(2000L)
            else if (timer && watch) minOf(every, 60_000L) else if (timer) every else 60_000L
        val dynamic = item.startsWith("ent:")
        fun load(url: String) {
            val next = photoNext ?: return
            next.tag = null
            // gleiche URL (z. B. Webcam-Bild) bei jedem Wechsel neu laden
            val u = if ((photos.size == 1 || dynamic) && !url.contains("authSig")) url + (if (url.contains('?')) "&" else "?") + "_t=${System.currentTimeMillis() / 1000}" else url
            // ab 2.27b8: gleiches Bild (Wetter unverändert) nicht neu laden
            if (url == shownUrl && !dynamic && photos.size > 0 && (photo?.alpha ?: 0f) > 0f) { if (mode != "off") handler.postDelayed(nextPhoto, interval); return }
            Images.load(u, next, size, useCache = false) { ok ->
                // ab 2.48b1: Schoner inzwischen geschlossen/neu aufgebaut – Ergebnis gehört zu alten Bildebenen, verwerfen
                if (next !== photo && next !== photoNext) return@load
                // ab 3.4.2b2: nach dem Aufwecken hängt das WLAN am X2i oft 10–60 s – bisher blieb der Schoner dann ohne Bild,
                // bis der nächste Auslöser kam (bei Wechsel nach Zeit/Tageszeit/Wetter gar kein neuer Versuch). Jetzt erneut versuchen.
                if (!ok) {
                    photoFails++
                    AppLog.add("Bildschirmschoner: Bild nicht ladbar (Versuch $photoFails)")
                    photoRetry = true
                    handler.postDelayed(nextPhoto, if (photoFails <= PHOTO_RETRIES) 5_000L else 30_000L)
                    return@load
                }
                photoFails = 0
                shownUrl = url
                if (history.lastOrNull() != url) { history.add(url); if (history.size > 20) history.removeAt(0) }
                scrim?.measure(next)
                // ab 2.51b1: Foto als Quelle für die Brechung in den Glastropfen
                fx?.photo = (next.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                // ab 2.20: weich überblenden, danach tauschen die Ebenen die Rollen; ab 2.27b8 Übergang und Dauer wählbar
                val old = photo
                val tr = if (stay) "cut" else transition()
                val dur = if (tr == "cut") 0L else transitionMs()
                next.animate().cancel(); old?.animate()?.cancel()
                next.scaleX = 1f; next.scaleY = 1f; next.translationX = 0f; next.translationY = 0f
                if (dur == 0L) { next.alpha = 1f; old?.alpha = 0f; if (photoNext === old) old?.setImageDrawable(null) }
                else {
                    next.animate().alpha(1f).setDuration(dur).start()
                    old?.animate()?.alpha(0f)?.setDuration(dur)?.withEndAction { if (photoNext === old) old.setImageDrawable(null) }?.start()
                }
                if (tr == "kenburns") {
                    // langsamer Zoom mit leichter Verschiebung über die Standzeit (ohne festen Wechsel: 2 min, dann hin und zurück)
                    val span = if (mode == "interval") interval + dur else 120_000L
                    val dx = next.width * 0.04f * (if (photoIdx % 2 == 0) 1 else -1); val dy = next.height * 0.03f
                    kenBurns?.cancel()
                    kenBurns = android.animation.ObjectAnimator.ofPropertyValuesHolder(next,
                        android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f),
                        android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f),
                        android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_X, 0f, dx),
                        android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0f, -dy)).apply {
                        duration = span; interpolator = android.view.animation.LinearInterpolator()
                        if (mode != "interval") { repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE }
                        start()
                    }
                }
                photo = next; photoNext = old
            }
            if (mode != "off") handler.postDelayed(nextPhoto, interval)
        }
        // ab 2.54b5 (HP-115): voriges Bild per Geste
        pinUrl?.let { u -> pinUrl = null; forceNew = false; load(u); return }
        // ab 3.4.6 (HP-153): Ambient – Video-Loops und/oder Standbilder; beim Wechsel liegt das letzte Videobild als
        // Standbild darunter, so blendet auch Video → Video oder Video → Foto weich über
        fun videoOff() {
            val v = video ?: return
            if (v.alpha <= 0f) { v.stop(); return }
            v.snapshot()?.let { b -> photo?.apply { animate().cancel(); setImageBitmap(b); alpha = 1f; scaleX = 1f; scaleY = 1f; translationX = 0f; translationY = 0f } }
            kenBurns?.cancel(); kenBurns = null
            v.animate().cancel(); v.alpha = 0f; v.stop()
        }
        fun playVideo(url: String) {
            val v = video ?: return load(url)
            if (url == shownUrl && v.alpha > 0f) { if (mode != "off") handler.postDelayed(nextPhoto, interval); return }
            videoOff()
            fx?.photo = null  // keine Lichtbrechung über Videos (bräuchte ein Standbild)
            v.onReady = {
                handler.post {
                    if (video !== v) return@post
                    photoFails = 0
                    shownUrl = url
                    if (history.lastOrNull() != url) { history.add(url); if (history.size > 20) history.removeAt(0) }
                    v.animate().alpha(1f).setDuration(if (transition() == "cut") 0L else transitionMs().coerceAtLeast(600L)).start()
                }
            }
            v.onError = {
                handler.post {
                    if (video !== v) return@post
                    photoFails++
                    photoRetry = true
                    handler.removeCallbacks(nextPhoto)
                    handler.postDelayed(nextPhoto, if (photoFails <= PHOTO_RETRIES) 5_000L else 30_000L)
                }
            }
            v.play(url)
            if (mode != "off") handler.postDelayed(nextPhoto, interval)
        }
        if (item == "am:") {
            caption?.visibility = View.GONE
            val cond = if (ambientWeather()) testNow() ?: condNow(a) else null
            fx?.let { f ->
                val coarse = PhotoPhase.coarse(phaseNow(a, cond))
                val night = coarse == "night" || cond == "clear-night"
                f.night = night; f.phase = if (night) "night" else coarse; f.cond = cond
            }
            ambientMedia(a, cond) { list ->
                if (photo !== iv && photoNext !== iv) return@ambientMedia
                if (list.isEmpty()) { handler.postDelayed(nextPhoto, 60_000L); return@ambientMedia }
                forceNew = false
                val o = list.filter { it.optString("url") != shownUrl }.randomOrNull() ?: list.first()
                val url = o.optString("url")
                if (o.optString("type") == "video") playVideo(url) else { videoOff(); load(url) }
            }
            return
        }
        if (item == "mo:") {
            caption?.visibility = View.GONE
            motifPhotos(a) { list ->
                if (photo !== iv && photoNext !== iv) return@motifPhotos
                if (list.isEmpty()) { handler.postDelayed(nextPhoto, 60_000L); return@motifPhotos }
                forceNew = false
                load(list.filter { it != shownUrl }.randomOrNull() ?: list.first())
            }
            return
        }
        if (item.startsWith("wx:")) {
            fun pick(slot: String, real: String?, label: String) {
                val cond = testNow() ?: real
                val query = cond ?: "any"
                val fine = phaseNow(a, cond)
                val phase = PhotoPhase.coarse(fine)
                val night = phase == "night" || cond == "clear-night"
                // ab 2.32b4: Pixabay und Bildwahl nach feiner Stufe, HA-Panel-Fotos und Animation grob
                val fp = if (night) "night" else fine
                caption?.text = listOf(label, condName(cond)).filter { it.isNotEmpty() }.joinToString(" · ")
                // ab 2.29b7: „Jetzt · Bewölkt“ nicht doppelt, wenn das Wetter ohnehin angezeigt wird (Vorhersage-Bild behält es)
                // ab 2.31b2: Bildunterschrift („Heute · Bewölkt“) nur ohne Wetteranzeige im Schoner, sonst doppelt
                caption?.visibility = if (weatherText != null) View.GONE else View.VISIBLE
                fx?.let { f -> f.night = night; f.phase = if (night) "night" else phase; f.cond = cond ?: "cloudy" }
                // Fotos je Tageszeit: zuerst „zustand@phase“ (z. B. rainy@night), nachts sunny/partlycloudy → clear-night; sonst Tagfoto mit Tönung
                val ph = if (night) "night" else phase
                val keys = buildList {
                    if (ph != "day") add("$cond@$ph")
                    if (ph == "night" && (cond == "sunny" || cond == "partlycloudy")) add("clear-night")
                    if (ph != "day" && cond != "clear-night") add("any@$ph")
                }
                fun repoList(cb: (List<String>) -> Unit) = repoPhotos(keys + listOfNotNull(cond)) { k, rl ->
                    fx?.photoMatchesPhase = ph == "day" || (k != null && (k != cond || cond == "clear-night"))
                    cb(rl.shuffled())
                }
                // ab 2.29b5: Pixabay über die Integration (Schlüssel bleibt in HA, Bilder liefert HA aus); ohne Treffer HA-Panel-Fotos
                fun wxList(cb: (List<String>) -> Unit) {
                    if (cfg.optString("weather_source") !in setOf("pixabay", "pexels")) { repoList(cb); return }
                    onlinePhotos(a, cond ?: "cloudy", fp) { list -> if (list.isNotEmpty()) { fx?.photoMatchesPhase = true; cb(list) } else repoList(cb) }
                }
                wxList { list ->
                    if (photo !== iv && photoNext !== iv) return@wxList
                    if (list.isEmpty()) { handler.postDelayed(nextPhoto, 60_000L); return@wxList }
                    val prev = wxChosen[slot]
                    // gleiches Wetter → gleiches Foto; jetzt und Vorhersage mit gleichem Wetter → verschiedene Fotos
                    val url = if (forceNew) list.filter { u -> u != prev?.second && wxChosen.values.none { it.second == u } }.randomOrNull() ?: list.random()
                        else if (prev != null && prev.first == "$query@$fp" && list.contains(prev.second)) prev.second
                        else list.firstOrNull { u -> wxChosen.values.none { it.second == u } } ?: list.first()
                    forceNew = false
                    wxChosen[slot] = "$query@$fp" to url
                    load(url)
                }
            }
            pick("now", condNow(a), I18n.s(R.string.txt_now))
            return
        }
        caption?.visibility = View.GONE
        fx?.cond = null
        if (item.startsWith("ent:")) {
            val st = if (a.panelReady) a.panel.state(item.removePrefix("ent:")) else null
            val pic = st?.attrs?.let { picture(it) }.orEmpty()
            if (pic.isEmpty()) { a.client?.watch(item.removePrefix("ent:")) {}?.takeIf { it >= 0 }?.let { watches += it }; handler.postDelayed(nextPhoto, 3000); return }
            load(pic); return
        }
        if (item.startsWith("ms:")) {
            val id = item.removePrefix("ms:")
            if (a.client?.request(JSONObject().put("type", "media_source/resolve_media").put("media_content_id", id)) { ok, msg ->
                    val url = if (ok) msg.optJSONObject("result")?.optString("url") else null
                    handler.post { if (photo === iv || photoNext === iv) { if (url.isNullOrEmpty()) handler.postDelayed(nextPhoto, 2000) else load(url) } }
                }?.let { it >= 0 } != true) handler.postDelayed(nextPhoto, interval)
        } else load(item)
    }
}

/**
 * ab 2.29 (HP-110): Raster 3×3 für die Schoner-Inhalte. Zeilen und Spalten ohne Inhalt geben ihren Platz ab; ist die
 * Mitte belegt und daneben etwas, teilen sich alle drei gleich (die Mitte bleibt mittig). Jede Stelle bekommt ein
 * eigenes Feld; was nicht hineinpasst, wird verkleinert – Inhalte überlappen nie.
 */
@android.annotation.SuppressLint("ViewConstructor")
/** shrink: Feld (Slot), dessen Inhalt fester Größe (Uhr) bei zu wenig Breite verkleinert statt abgeschnitten wird (ab 3.4.4b5). */
class SlotGrid(ctx: Context, cells: Map<String, View>, shrink: String? = null) : LinearLayout(ctx) {
    init {
        orientation = VERTICAL
        val rows = listOf("t", "m", "b")
        val cols = listOf("l", "c", "r")
        fun key(r: String, c: String) = if (r == "m" && c == "c") "c" else if (r == "m") "m$c" else "$r$c"
        val usedRow = rows.map { r -> cols.any { c -> cells.containsKey(key(r, c)) } }
        val evenRows = usedRow[1] && (usedRow[0] || usedRow[2])
        for ((ri, r) in rows.withIndex()) {
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL }
            val usedCol = cols.map { c -> cells.containsKey(key(r, c)) }
            val evenCols = usedCol[1] && (usedCol[0] || usedCol[2])
            for ((ci, c) in cols.withIndex()) {
                val v = cells[key(r, c)]
                val vg = when (r) { "t" -> Gravity.TOP; "b" -> Gravity.BOTTOM; else -> Gravity.CENTER_VERTICAL }
                val hg = when (c) { "l" -> Gravity.START; "r" -> Gravity.END; else -> Gravity.CENTER_HORIZONTAL }
                val f = Fit(ctx, vg or hg, key(r, c) == shrink)
                v?.let { f.addView(it) }
                val w = if (evenCols || usedCol[ci]) 1f else 0f
                row.addView(f, LayoutParams(0, LayoutParams.MATCH_PARENT, w))
            }
            if (usedCol.none { it }) row.weightSum = 1f
            val h = if (evenRows || usedRow[ri]) 1f else 0f
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, 0, h))
        }
    }

    /** Ein Feld: Inhalt in natürlicher Größe, bei Bedarf verkleinert, nach Schwerkraft ausgerichtet. */
    class Fit(ctx: Context, private val g: Int, private val shrinkWide: Boolean = false) : FrameLayout(ctx) {
        /** ab 3.3.6rc3: oben frei lassen (Live-Badges), der Inhalt passt sich in den Rest ein */
        var inset = 0
        private fun k(avail: Int): Float { val c = getChildAt(0) ?: return 1f
            return if (c.measuredWidth <= 0 || c.measuredHeight <= 0) 1f else minOf(1f, width.toFloat() / c.measuredWidth, avail.toFloat() / c.measuredHeight) }
        /** Oberkante des (verkleinerten) Inhalts ohne Abstand, relativ zum Feld */
        fun top0(): Int { val c = getChildAt(0) ?: return 0; val sh = (c.measuredHeight * k(height)).toInt()
            return when (g and Gravity.VERTICAL_GRAVITY_MASK) { Gravity.TOP -> 0; Gravity.BOTTOM -> height - sh; else -> (height - sh) / 2 } }
        override fun onMeasure(w: Int, h: Int) {
            val wd = MeasureSpec.getSize(w); val ht = MeasureSpec.getSize(h)
            val c = getChildAt(0)
            c?.measure(MeasureSpec.makeMeasureSpec(wd, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            // ab 3.4.4b5: Uhr fester Größe breiter als ihr Feld (teilt sich die Reihe, z. B. mit Terminen) – in natürlicher
            // Größe messen, onLayout verkleinert sie dann; vorher wurde sie an der Feldkante abgeschnitten
            if (shrinkWide && c != null && c.measuredWidthAndState and MEASURED_STATE_TOO_SMALL != 0)
                c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(wd, ht)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val c = getChildAt(0) ?: return
            val wd = r - l; val ht = b - t
            val cw = c.measuredWidth; val ch = c.measuredHeight
            // ab 3.4.1b5: auch leeren Inhalt (alle Zeilen GONE) auslegen – sonst bleibt sein Layout-Wunsch hängen und spätere
            // Änderungen (Wiedergabe startet, Titel wechselt) kommen nie an: Zeile fehlte oder behielt die alte Größe
            if (cw <= 0 || ch <= 0) { c.layout(0, 0, cw.coerceAtLeast(0), ch.coerceAtLeast(0)); return }
            val avail = (ht - inset).coerceAtLeast(1)
            val k = minOf(1f, wd.toFloat() / cw, avail.toFloat() / ch)
            val x = when (g and Gravity.HORIZONTAL_GRAVITY_MASK) { Gravity.START, Gravity.LEFT -> 0; Gravity.END, Gravity.RIGHT -> wd - cw; else -> (wd - cw) / 2 }
            val y = when (g and Gravity.VERTICAL_GRAVITY_MASK) { Gravity.TOP -> inset; Gravity.BOTTOM -> ht - ch; else -> inset + (avail - ch) / 2 }
            c.layout(x, y, x + cw, y + ch)
            c.pivotX = when (g and Gravity.HORIZONTAL_GRAVITY_MASK) { Gravity.START, Gravity.LEFT -> 0f; Gravity.END, Gravity.RIGHT -> cw.toFloat(); else -> cw / 2f }
            c.pivotY = when (g and Gravity.VERTICAL_GRAVITY_MASK) { Gravity.TOP -> 0f; Gravity.BOTTOM -> ch.toFloat(); else -> ch / 2f }
            c.scaleX = k; c.scaleY = k
        }
    }
}

/**
 * Hinterlegung auf Fotos. ab 2.54 (HP-119/120): misst die Helligkeit unter jedem Feld (auch Uhr) und meldet sie über
 * [onLum], damit Schrift, Schatten und Uhr sich anpassen. Zeichnen: tiles = getönte Kachel, scrim = weicher Schein
 * in Form des Felds (abgestufte Ränder statt Kreis), none = nichts. Deckkraft fest ([opacity]) oder nach Helligkeit.
 */
private class Scrim(ctx: Context, private val mode: String, private val inset: Float = 24f, private val opacity: Float? = null) : View(ctx) {
    private val rect = android.graphics.RectF()
    /** Felder mit Hinterlegung */
    var targets: List<View> = emptyList()
    /** Felder, deren Helligkeit gemessen wird (alle) */
    var probes: List<View> = emptyList()
    var onLum: ((View, Float) -> Unit)? = null
    private val lum = HashMap<View, Float>()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val me = IntArray(2); private val loc = IntArray(2)

    /** Helligkeit 0..1 unter dem Feld (null = noch nicht gemessen). */
    fun lumOf(v: View): Float? = lum[v]

    /** Helligkeit unter jedem Feld aus dem Bild der Ebene (centerCrop) messen; helle Stellen zählen stärker. */
    fun measure(iv: ImageView) {
        val bmp = (iv.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        if ((android.os.Build.VERSION.SDK_INT >= 26 && bmp.config == android.graphics.Bitmap.Config.HARDWARE) || width == 0 || height == 0) return
        val sc = maxOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val ox = (width - bmp.width * sc) / 2f; val oy = (height - bmp.height * sc) / 2f
        getLocationOnScreen(me)
        lum.clear()
        for (t in probes) {
            if (t.width == 0) continue
            t.getLocationOnScreen(loc)
            val x0 = loc[0] - me[0]; val y0 = loc[1] - me[1]
            val vals = ArrayList<Float>(48)
            for (i in 0..7) for (j in 0..5) {
                val bx = ((x0 + t.width * (i + 0.5f) / 8f - ox) / sc).toInt().coerceIn(0, bmp.width - 1)
                val by = ((y0 + t.height * (j + 0.5f) / 6f - oy) / sc).toInt().coerceIn(0, bmp.height - 1)
                val c = runCatching { bmp.getPixel(bx, by) }.getOrNull() ?: continue
                vals += (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
            }
            if (vals.isEmpty()) continue
            // Mittel aus Durchschnitt und hellem Viertel: einzelne helle Lichter/Wolken stören die Lesbarkeit auch
            vals.sort()
            val avg = vals.average().toFloat(); val hi = vals[(vals.size * 3) / 4]
            lum[t] = (avg * 0.5f + hi * 0.5f).coerceIn(0f, 1f)
        }
        for ((v, l) in lum) onLum?.invoke(v, l)
        invalidate()
    }

    /** Deckkraft der Hinterlegung für Helligkeit l: dunkles Foto leicht, helles kräftig. */
    fun alphaFor(l: Float?): Float = opacity ?: (0.28f + ((l ?: 0.35f) - 0.15f).coerceIn(0f, 0.6f) / 0.6f * 0.5f)

    /** ab 2.54 (HP-119): Feld ohne sichtbaren Inhalt (z. B. Wiedergabe beendet) bekommt keine Hinterlegung. */
    private fun shows(t: View): Boolean = t.visibility == View.VISIBLE &&
        (t !is android.view.ViewGroup || (0 until t.childCount).any { t.getChildAt(it).visibility == View.VISIBLE })

    init { if (mode == "scrim") setLayerType(LAYER_TYPE_SOFTWARE, null) }
    private var blurR = -1f
    private fun blur(r: Float) { if (r != blurR) { blurR = r; paint.maskFilter = android.graphics.BlurMaskFilter(r.coerceAtLeast(1f), android.graphics.BlurMaskFilter.Blur.NORMAL) } }

    override fun onDraw(c: android.graphics.Canvas) {
        if (mode == "none") return
        getLocationOnScreen(me)
        paint.shader = null
        for (t in targets) {
            if (t.width == 0 || !shows(t)) continue
            val a = alphaFor(lum[t])
            t.getLocationOnScreen(loc)
            val sx = t.scaleX.takeIf { it > 0f } ?: 1f
            val w = t.width * sx; val h = t.height * sx
            val x = (loc[0] - me[0]).toFloat(); val y = (loc[1] - me[1]).toFloat(); val p = inset * sx
            if (mode == "tiles") {
                rect.set(x - p, y - p * 0.8f, x + w + p, y + h + p * 0.8f)
                paint.color = Color.argb((a * 255).toInt(), 0, 0, 0)
                c.drawRoundRect(rect, p * 1.2f, p * 1.2f, paint)
                continue
            }
            // weicher Schein in Feldform: weichgezeichnete Fläche (Software-Ebene, nur bei Bild-/Inhaltswechsel neu)
            blur(p * 1.6f)
            rect.set(x - p * 0.3f, y - p * 0.2f, x + w + p * 0.3f, y + h + p * 0.2f)
            paint.color = Color.argb((a * 255).toInt(), 0, 0, 0)
            c.drawRoundRect(rect, p, p, paint)
        }
    }
}

/**
 * ab 3.4.7b7 (Forum 1037274, Cyzor): Abstand vor einer Wiedergabe-Zeile im Schoner. Die erste Zeile unter der Uhr
 * (gleiche Stelle, z. B. beide mittig) bekommt mehr Luft, weitere Zeilen und Wiedergaben an eigener Stelle bleiben eng.
 */
internal fun mediaGap(small: Float, first: Boolean, sharesClockCell: Boolean): Float =
    small * (if (first && sharesClockCell) 1.4f else 0.6f)
