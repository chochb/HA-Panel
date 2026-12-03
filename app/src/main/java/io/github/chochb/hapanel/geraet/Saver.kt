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
import org.json.JSONObject
import java.util.Date

/**
 * Bildschirmschoner (ab 2.16, HP-043; Integration ab 0.55.0, Auftrag saver_config).
 * Zeitsteuerung und Zustand liegen in [Screen] (saverShown); hier nur die Ansicht über allem (decorView):
 * - content „clock“: Uhr (digital/analog), Datum, Wetter, Info-Entitäten auf dem Theme-Hintergrund
 * - „photos“: Diashow (media-source://… über media_source/browse_media + resolve_media, Bild-URLs, ab 2.17 „zufall“,
 *   „wetter“ und image./camera.-Entitäten), Uhr unten links
 * - „dashboard“: keine Ansicht, sondern Wechsel zur Seite [view]; beim Beenden zurück zur vorigen Seite
 * Gegen Einbrennen verschiebt sich der Inhalt jede Minute um wenige Pixel.
 */
object Saver {
    /** ab 2.29 (HP-110): Stellen im Raster (oben/mitte/unten × links/mitte/rechts) */
    val SLOTS = setOf("tl", "tc", "tr", "ml", "c", "mr", "bl", "bc", "br")
    private val handler = Handler(Looper.getMainLooper())
    private var cfg = JSONObject()
    private var act: MainActivity? = null
    private var root: FrameLayout? = null
    private var content: View? = null
    private var clockText: TextView? = null
    private var clockView: View? = null
    private var dateText: TextView? = null
    private var weatherText: TextView? = null
    private var weatherIcon: TextView? = null
    private val infoRows = mutableListOf<Pair<String, TextView>>()
    /** ab 2.22: Wiedergabe (nur sichtbar, solange etwas spielt): Zeile, Cover, Text */
    private class MediaRow(val id: String, val row: View, val cover: ImageView?, val text: TextView)
    private val mediaRows = mutableListOf<MediaRow>()
    /** ab 2.22: antippbare Bereiche (Wetter, Wiedergabe) → Entität für die Details */
    private val targets = mutableListOf<Pair<View, String>>()
    /** ab 2.27 (HP-102): bewegtes Wetter über dem Foto bzw. gezeichnetes Wetterbild */
    private var fx: WeatherFx? = null

    /** Entität unter dem Finger (Bildschirmkoordinaten), sonst null. */
    fun targetAt(x: Float, y: Float): String? {
        val loc = IntArray(2)
        for ((v, id) in targets) {
            if (!v.isShown) continue
            v.getLocationOnScreen(loc)
            if (x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height) return id
        }
        return null
    }
    private val watches = mutableListOf<Int>()
    private var photo: ImageView? = null
    /** ab 2.20: zweite Ebene zum Überblenden; die Bilder wechseln zwischen [photo] (sichtbar) und [photoNext] */
    private var photoNext: ImageView? = null
    private var caption: TextView? = null
    /** ab 2.29b3: Abdunklung hinter den Inhalten, Stärke nach Bildhelligkeit */
    private var scrim: Scrim? = null
    private var photos: MutableList<String> = mutableListOf()
    private var photoIdx = 0
    private var prevView: Int? = null
    private var lastShift = -1L

    private val tick = object : Runnable {
        override fun run() { update(); handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L + 5) }
    }
    private val nextPhoto = Runnable { showPhoto() }

    /** Gespeicherte Einstellungen laden (MainActivity.onCreate, nach Screen.attach). */
    fun attach(a: MainActivity) {
        act = a
        val s = a.getSharedPreferences("screen", Context.MODE_PRIVATE).getString("saver", null)
        cfg = s?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        Screen.configureSaver(cfg)
    }

    fun detach() { removeView(); act = null }

    fun configure(a: MainActivity, c: JSONObject) {
        act = a
        cfg = c
        a.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putString("saver", c.toString()).apply()
        photos.clear(); shownUrl = null; kenBurns?.cancel(); kenBurns = null
        pxCache.clear(); wxChosen.clear()  // ab 2.29b10: neue Einstellungen (z. B. Motiv) sofort wirksam
        val shown = root != null || prevView != null
        if (shown) hide(a, restore = false)
        Screen.configureSaver(c)
        if (shown && Screen.saverShown) show(a)
        AppLog.add("Bildschirmschoner: ${if (c.optBoolean("enabled")) "nach ${c.optInt("after")} s, ${c.optString("content")}" else "aus"}")
    }

    fun show(a: MainActivity) {
        act = a
        if (cfg.optString("content") == "dashboard") {
            val v = cfg.optString("view")
            if (v.isNotEmpty() && prevView == null) { prevView = a.viewIndex; a.navigate("/${a.dashboardId()}/$v") }
            return
        }
        if (root != null) return
        val photosMode = cfg.optString("content") == "photos"
        // ab 2.29b9: Hinterlegung auf Fotos: tiles (getönte Kacheln, Standard) | scrim (weicher Verlauf) | none
        val backdrop = cfg.optString("backdrop", "tiles").takeIf { it in setOf("tiles", "scrim", "none") } ?: "tiles"
        val dm = a.resources.displayMetrics
        val minDim = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val fg = if (photosMode) Color.WHITE else C.TEXT
        val dim = if (photosMode) 0xDDFFFFFF.toInt() else C.DIM
        val r = FrameLayout(a).apply { setBackgroundColor(if (photosMode) Color.BLACK else C.BG); isClickable = true }
        if (photosMode) {
            photo = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
            photoNext = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
            r.addView(photo, FrameLayout.LayoutParams(-1, -1))
            r.addView(photoNext, FrameLayout.LayoutParams(-1, -1))
            // ab 2.27 (HP-102): bewegtes Wetter – über dem Foto oder als gezeichnetes Bild
            val style = cfg.optString("weather_style", "photo_fx")
            // ab 2.27b3: auch Stil „photo“ bekommt die Ebene (nur Tageszeit-Tönung)
            if (cfg.optString("photos").lines().any { it.trim().lowercase() in setOf("wetter", "weather") })
                fx = WeatherFx(a, style == "animated", style != "photo").also { r.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        }
        // ab 2.29 (HP-110): Inhalte im Raster 3×3 (positions), Größe je Inhalt (sizes); gleiche Stelle = untereinander
        val pos = cfg.optJSONObject("positions") ?: JSONObject()
        val sizes = cfg.optJSONObject("sizes") ?: JSONObject()
        val defSlot = if (photosMode) "bl" else "c"
        fun slot(e: String) = pos.optString(e).takeIf { it in SLOTS } ?: defSlot
        fun k(e: String) = when (sizes.optString(e)) { "s" -> 0.7f; "l" -> 1.4f; else -> 1f }
        fun hg(sl: String) = when (sl.last()) { 'l' -> Gravity.START; 'r' -> Gravity.END; else -> Gravity.CENTER_HORIZONTAL }
        val cells = HashMap<String, LinearLayout>()
        val pad = (minDim * 0.04f).toInt()
        fun cell(e: String): LinearLayout = cells.getOrPut(slot(e)) {
            LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = hg(slot(e)) }
        }
        fun text(sizePx: Float, color: Int, e: String, bold: Boolean = false) = TextView(a).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx); setTextColor(color); includeFontPadding = false
            typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif-light", Typeface.NORMAL)
            if (photosMode) setShadowLayer(sizePx * 0.08f, 0f, sizePx * 0.03f, 0xAA000000.toInt())
            gravity = hg(slot(e))
        }
        fun add(e: String, v: View, top: Float, w: Int = -2, h: Int = -2) {
            val c = cell(e)
            c.addView(v, LinearLayout.LayoutParams(w, h).apply { if (c.childCount > 0) topMargin = top.toInt(); gravity = hg(slot(e)) })
        }
        val big = minDim * (if (photosMode) 0.16f else 0.26f)
        val small = minDim * (if (photosMode) 0.045f else 0.055f)
        if (cfg.optString("clock") == "analog") {
            val clock = AnalogClock(a, JSONObject().put("clock_size", "large").put("face_style", cfg.optString("face_style", "numbers_upright"))
                .put("border", cfg.optBoolean("border", true)).put("ticks", cfg.optString("ticks", "minute"))
                .put("seconds_motion", cfg.optString("seconds_motion", "continuous")).put("show_seconds", cfg.optBoolean("seconds")), null, null)
            val box = FrameLayout(a)
            val want = minDim * (if (photosMode) 0.32f else 0.55f) * k("clock")
            val scale = want / (220 * dm.density)
            clock.scaleX = scale; clock.scaleY = scale
            box.addView(clock, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            // auf Fotos: Zifferblatt auf heller bzw. dunkler Scheibe (Theme-Farben der Uhr), damit es lesbar bleibt
            if (photosMode && backdrop != "tiles") box.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor((C.BG and 0x00FFFFFF) or 0xCC000000.toInt())
            }
            add("clock", box, 0f, want.toInt(), want.toInt())
            clockView = clock
        } else {
            clockText = text(big * k("clock"), fg, "clock").also { add("clock", it, 0f) }
        }
        if (cfg.optBoolean("date", true)) dateText = text(small * 1.2f * k("date"), fg, "date").also { add("date", it, small * 0.3f) }
        if (cfg.optString("weather").isNotEmpty()) {
            val kw = k("weather")
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            weatherIcon = text(small * 1.5f * kw, fg, "weather").apply { typeface = Mdi.typeface; setPadding(0, 0, (small * 0.4f * kw).toInt(), 0) }
            weatherText = text(small * 1.2f * kw, fg, "weather")
            row.addView(weatherIcon); row.addView(weatherText)
            add("weather", row, small * 0.6f)
            targets += row to cfg.optString("weather")
        }
        val ents = cfg.optJSONArray("entities")
        for (i in 0 until (ents?.length() ?: 0)) {
            val id = ents!!.optString(i)
            val t = text(small * k("entities"), dim, "entities")
            add("entities", t, if (i == 0) small * 0.9f else small * 0.25f)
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
            add("media", row, small * 0.6f)
            mediaRows += MediaRow(id, row, cv, t)
            targets += row to id
        }
        if (photosMode && backdrop != "none") scrim = Scrim(a, backdrop == "tiles", small * 0.6f).also { it.targets = cells.values.toList(); r.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        val grid = SlotGrid(a, cells).apply { setPadding(pad, pad, pad, pad) }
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
        // Entitäten außerhalb des Dashboards beobachten (gemeinsames Zusatz-Abo)
        val ids = infoRows.map { it.first } + mediaRows.map { it.id } + listOfNotNull(cfg.optString("weather").ifEmpty { null })
        for (id in ids) a.client?.watch(id) { handler.post { update() } }?.takeIf { it >= 0 }?.let { watches += it }
        lastShift = -1L
        tick.run()
        if (photosMode) startPhotos(a, maxOf(dm.widthPixels, dm.heightPixels))
    }

    private fun lp(top: Float) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = top.toInt() }

    /** Schoner beenden; restore: bei „dashboard“ zur vorigen Seite zurück. */
    fun hide(a: MainActivity, restore: Boolean = true) {
        removeView()
        val pv = prevView
        prevView = null
        if (restore && pv != null && !(Screen.homeOnWake && !Screen.on)) a.showView(pv)
    }

    private fun removeView() {
        handler.removeCallbacks(tick); handler.removeCallbacks(nextPhoto)
        val c = act?.client
        watches.forEach { c?.unsubscribe(it) }; watches.clear()
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        root = null; content = null; clockText = null; clockView = null; dateText = null; weatherText = null; weatherIcon = null; photo = null; photoNext = null; caption = null; scrim = null; fx = null
        infoRows.clear(); mediaRows.clear(); targets.clear(); kenBurns?.cancel(); kenBurns = null; shownUrl = null
    }

    private fun update() {
        val a = act ?: return
        val now = Date()
        clockText?.text = SimpleDateFormat((if (use12h()) "h:mm" else "HH:mm") + (if (cfg.optBoolean("seconds")) ":ss" else ""), I18n.locale).format(now)
        clockView?.invalidate(); scrim?.invalidate()
        dateText?.text = SimpleDateFormat("EEEE, d. MMMM", I18n.locale).format(now)
        if (!a.panelReady) return
        val p = a.panel
        cfg.optString("weather").ifEmpty { null }?.let { id ->
            val st = p.state(id)
            weatherIcon?.text = Mdi.glyph(Ha.WEATHER_ICON[st?.state] ?: "weather-partly-cloudy") ?: ""
            val t = st?.attrs?.opt("temperature")?.takeIf { it != JSONObject.NULL }?.toString()
            val unit = st?.attrs?.optString("temperature_unit")?.ifEmpty { "°C" } ?: "°C"
            weatherText?.text = listOfNotNull(t?.let { "${Ha.fmtNum(it)} $unit" }, st?.let { Ha.stateText(id, it) }).joinToString(" · ")
        }
        for ((id, t) in infoRows) t.text = infoLine(id, p.state(id))
        for (m in mediaRows) {
            val st = p.state(m.id)
            val playing = st?.state == "playing"
            m.row.visibility = if (playing) View.VISIBLE else View.GONE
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
                val pic = st.attrs.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" }
                if (pic == null) { cv.visibility = View.GONE } else { cv.visibility = View.VISIBLE; Images.load(pic, cv, (cv.layoutParams.width).coerceAtLeast(64)) }
            }
        }
        // Einbrennschutz: jede Minute leicht verschieben
        val minute = System.currentTimeMillis() / 60_000L
        if (minute != lastShift) {
            lastShift = minute
            val d = a.resources.displayMetrics.density * 12
            content?.translationX = ((minute * 7) % 5 - 2) * d / 2
            content?.translationY = ((minute * 3) % 5 - 2) * d / 2
        }
    }

    /** Zeile einer Info-Entität: Kalender = nächster Termin, To-do = offene Einträge, Wiedergabe = Titel, sonst Zustand. */
    /** ab 2.29 (HP-110): 12-Stunden-Uhr nach time_format (wie die HA-Uhrkarte; „language“ = Sprache des Displays). */
    private fun use12h(): Boolean = when (cfg.optString("time_format", "language")) {
        "12" -> true
        "24" -> false
        else -> ((android.icu.text.DateFormat.getTimeInstance(android.icu.text.DateFormat.SHORT, I18n.locale) as? SimpleDateFormat)?.toPattern().orEmpty())
            .let { it.contains('h') || it.contains('K') }
    }

    private fun has(key: String, item: String, def: List<String>): Boolean {
        val a = cfg.optJSONArray(key) ?: return item in def
        return (0 until a.length()).any { a.optString(it) == item }
    }

    /** ab 2.29 (HP-110): Zeile nach entity_content (icon, name, state, last_changed) wie die Inhalte der Kachelkarte. */
    private fun infoLine(id: String, st: EntityState?): CharSequence {
        val def = listOf("name", "state")
        val parts = ArrayList<String>()
        val full = info(id, st)
        val name = Ha.friendly(st, id)
        val value = if (full.startsWith("$name: ")) full.removePrefix("$name: ") else if (st == null) "" else full
        if (has("entity_content", "name", def)) parts += name
        if (has("entity_content", "state", def) && value.isNotEmpty()) parts += value
        if (has("entity_content", "last_changed", def) && st != null && st.lc > 0) parts += WeatherMoreInfo.relative(st.lc)
        val txt = parts.joinToString(if (parts.size == 2 && has("entity_content", "name", def)) ": " else " · ")
        if (!has("entity_content", "icon", def)) return txt
        val g = Mdi.glyph(Ha.icon(id, st)) ?: return txt
        return android.text.SpannableStringBuilder().apply {
            append(g, android.text.style.TypefaceSpan(Mdi.typeface), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append("  "); append(txt)
        }
    }

    private fun info(id: String, st: EntityState?): String {
        val name = Ha.friendly(st, id)
        if (st == null) return name
        val a = st.attrs
        val value = when (Ha.domain(id)) {
            "calendar" -> a.optString("message").ifEmpty { null }?.let { msg ->
                val start = a.optString("start_time")
                val whenTxt = runCatching {
                    val d = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).parse(start)!!
                    val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT)
                    val same = today.format(d) == today.format(Date())
                    if (a.optBoolean("all_day")) (if (same) (if (I18n.de) "heute" else "today") else SimpleDateFormat("EEE d. MMM", I18n.locale).format(d))
                    else SimpleDateFormat(if (same) "HH:mm" else "EEE d. MMM, HH:mm", I18n.locale).format(d)
                }.getOrNull()
                listOfNotNull(whenTxt, msg).joinToString("  ")
            } ?: if (I18n.de) "keine Termine" else "no events"
            "todo" -> st.state.toIntOrNull()?.let { if (I18n.de) "$it offen" else "$it open" } ?: st.state
            "media_player" -> if (st.state == "playing" || st.state == "paused")
                listOf(a.optString("media_title"), a.optString("media_artist")).filter { it.isNotEmpty() }.joinToString(" – ").ifEmpty { Ha.stateText(id, st) }
                else Ha.stateText(id, st)
            else -> Ha.stateText(id, st)
        }
        return "$name: $value"
    }

    // --- Fotos ---

    /**
     * Quellen je Zeile (ab 2.17 auch online): media-source://… (Ordner, auch Immich/Google Fotos über HA),
     * „zufall“ (picsum.photos), „wetter“ (Fotos passend zum Wetter, Openverse-Suche nach Zustand der Wetter-Entität),
     * image.* / camera.* (Bild der Entität), sonst Bild-URL. Online-Bilder gehen ohne HA-Token raus (Images.load).
     */
    private fun startPhotos(a: MainActivity, size: Int) {
        if (photos.isNotEmpty()) { showPhoto(); return }
        val src = cfg.optString("photos").lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (line in src) {
            val l = line.lowercase()
            when {
                line.startsWith("media-source://") -> {}
                l == "zufall" || l == "random" || l == "picsum" -> photos += "rnd:"
                // ab 2.20: genau zwei Wetterfotos im Wechsel: jetzt und Tagesvorhersage (ab 18 Uhr: morgen)
                // ab 2.27b8: Wechsel „bei Wetteränderung“ zeigt nur das aktuelle Wetter
                l == "wetter" || l == "weather" -> { photos += "wx:now"; if (changeMode() != "weather") photos += "wx:day" }
                l.startsWith("image.") || l.startsWith("camera.") -> photos += "ent:$line"
                else -> photos += line
            }
        }
        val media = src.filter { it.startsWith("media-source://") }
        if (media.isEmpty()) { if (photos.any { !it.startsWith("wx:") }) photos.shuffle(); showPhoto(); return }
        var open = media.size
        fun done() { open--; if (open == 0) handler.post { photos.shuffle(); photoIdx = 0; showPhoto() } }
        for (m in media) browse(a, m, 1) { list -> handler.post { photos.addAll(list.map { "ms:$it" }); done() } }
    }

    /** Suchbegriffe für Wetterfotos je Zustand (HA weather); Quelle Openverse (freie Lizenzen, ohne Schlüssel). */
    private val WX_TAGS = mapOf(
        "sunny" to "sunny landscape", "clear-night" to "starry night sky", "partlycloudy" to "partly cloudy sky",
        "cloudy" to "overcast sky", "fog" to "fog landscape", "rainy" to "rain landscape", "pouring" to "heavy rain",
        "lightning" to "lightning", "lightning-rainy" to "thunderstorm", "snowy" to "snow landscape", "snowy-rainy" to "sleet",
        "hail" to "hail", "windy" to "windy trees", "windy-variant" to "windy trees", "exceptional" to "thunderstorm",
    )
    /** Treffer je Suchbegriff (eine Abfrage je Zustand und App-Lauf) */
    private val wxCache = HashMap<String, List<String>>()

    private fun weatherPhotos(query: String, cb: (List<String>) -> Unit) {
        wxCache[query]?.let { cb(it); return }
        Thread {
            val list = runCatching {
                val q = java.net.URLEncoder.encode(query, "UTF-8")
                val c = java.net.URL("https://api.openverse.org/v1/images/?q=$q&category=photograph&aspect_ratio=wide&page_size=20&page=${(1..3).random()}")
                    .openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", "HA-Panel")
                // ab 2.19: ohne Anmeldung höchstens page_size 20 (2.18 fragte 30 an → HTTP 401, keine Bilder)
                if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode} ${c.errorStream?.bufferedReader()?.use { it.readText() }?.take(120)}")
                val body = c.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONObject(body).optJSONArray("results")
                (0 until (arr?.length() ?: 0)).mapNotNull { arr!!.optJSONObject(it)?.optString("url")?.takeIf { u -> u.startsWith("https://") } }
            }.onFailure { AppLog.add("Wetterfotos: ${it.javaClass.simpleName} ${it.message}") }.getOrDefault(emptyList())
            handler.post { if (list.isNotEmpty()) wxCache[query] = list.shuffled(); cb(wxCache[query] ?: emptyList()) }
        }.start()
    }
    /** ab 2.27 (HP-102): freie Wetterfotos aus dem Repository (weather/index.json), je Zustand; Openverse nur als Ersatz */
    private const val WX_REPO = "https://raw.githubusercontent.com/chochb/HA-Panel/main/weather/"
    private var wxIndex: JSONObject? = null
    private var wxIndexAt = 0L

    /** Erster Schlüssel aus [keys] mit Fotos; cb(schlüssel, urls). */
    private fun repoPhotos(keys: List<String>, cb: (String?, List<String>) -> Unit) {
        fun list(ix: JSONObject?, k: String) = ix?.optJSONObject("photo")?.optJSONArray(k)?.let { a -> (0 until a.length()).map { WX_REPO + a.optString(it) } }.orEmpty()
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

    private fun onlinePhotos(a: MainActivity, cond: String, phase: String, cb: (List<String>) -> Unit) {
        val dm = a.resources.displayMetrics
        val orient = if (dm.widthPixels >= dm.heightPixels) "landscape" else "portrait"
        val motif = cfg.optString("photo_motif", "landscape")
        val k = "$cond|$phase|$orient|$motif"
        pxCache[k]?.let { if (System.currentTimeMillis() - it.first < 3 * 3600_000L) { cb(it.second); return } }
        val c = a.client
        val req = JSONObject().put("type", "hapanel/device/weather_photos").put("device_id", a.deviceId)
            .put("condition", cond).put("phase", phase).put("orientation", orient).put("motif", motif)
        if (c == null || a.deviceId.isEmpty() || c.request(req) { ok, msg ->
                val arr = if (ok) msg.optJSONObject("result")?.optJSONArray("photos") else null
                if (!ok) AppLog.add("Wetterfotos Pixabay: ${msg.optJSONObject("error")?.optString("message")}")
                val list = (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr!!.optJSONObject(i)?.let { o ->
                    o.optString("url").takeIf { it.startsWith("/api/hapanel/") } } }
                handler.post { if (list.isNotEmpty()) pxCache[k] = System.currentTimeMillis() to list.shuffled(); cb(pxCache[k]?.second ?: emptyList()) }
            } < 0) cb(emptyList())
    }

    /** ab 2.29b10: nächstes Bild auf Wunsch (Konfigseite); ban = aktuelles Pixabay-Bild der Integration als unpassend melden. */
    private var forceNew = false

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

    /** gewähltes Foto je Platz (now/day) und Suchbegriff: bleibt, bis sich das Wetter ändert */
    private val wxChosen = HashMap<String, Pair<String, String>>()
    private var forecast: Pair<Long, List<JSONObject>>? = null

    /** Tagesvorhersage (weather.get_forecasts, daily), 30 min zwischengespeichert. */
    private fun daily(a: MainActivity, id: String, cb: (List<JSONObject>) -> Unit) {
        forecast?.let { if (System.currentTimeMillis() - it.first < 30 * 60_000L) { cb(it.second); return } }
        val c = a.client ?: run { cb(emptyList()); return }
        val req = JSONObject().put("type", "call_service").put("domain", "weather").put("service", "get_forecasts")
            .put("service_data", JSONObject().put("type", "daily")).put("target", JSONObject().put("entity_id", id)).put("return_response", true)
        if (c.request(req) { ok, msg ->
                val arr = if (ok) msg.optJSONObject("result")?.optJSONObject("response")?.optJSONObject(id)?.optJSONArray("forecast") else null
                val list = (0 until (arr?.length() ?: 0)).mapNotNull { arr!!.optJSONObject(it) }
                if (!ok) AppLog.add("Wettervorhersage: ${msg.optJSONObject("error")?.optString("message")}")
                handler.post { if (list.isNotEmpty()) forecast = System.currentTimeMillis() to list; cb(list) }
            } < 0) cb(emptyList())
    }

    /** Vorhersage für heute bzw. ab 18 Uhr für morgen: (Zustand, „Heute“/„Morgen“). */
    private fun dayTarget(list: List<JSONObject>): Pair<String?, String> {
        val cal = java.util.Calendar.getInstance()
        val evening = cal.get(java.util.Calendar.HOUR_OF_DAY) >= 18
        if (evening) cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        val want = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(cal.time)
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
        val hit = list.firstOrNull { f ->
            runCatching { fmt.format(java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.ROOT).parse(f.optString("datetime"))!!) }.getOrNull() == want
                || f.optString("datetime").startsWith(want)
        } ?: list.getOrNull(if (evening) 1 else 0)
        val label = if (I18n.de) (if (evening) "Morgen" else "Heute") else (if (evening) "Tomorrow" else "Today")
        return hit?.optString("condition")?.ifEmpty { null } to label
    }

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
    /** Übergang fade | kenburns (überblenden + langsamer Zoom) | cut, Dauer in ms. */
    private fun transition(): String = cfg.optString("photo_transition", "fade").takeIf { it in setOf("fade", "kenburns", "cut") } ?: "fade"
    private fun transitionMs(): Long = cfg.optInt("transition_ms", 1500).coerceIn(200, 5000).toLong()
    /** zuletzt gezeigte Bild-URL (Wechsel nur bei neuem Bild) */
    private var shownUrl: String? = null
    private var kenBurns: android.animation.Animator? = null

    private fun showPhoto() {
        handler.removeCallbacks(nextPhoto)
        val a = act ?: return
        val iv = photo ?: return
        if (photos.isEmpty()) return
        val item = photos[photoIdx % photos.size]
        photoIdx = (photoIdx + 1) % photos.size
        val dm = a.resources.displayMetrics
        val size = maxOf(dm.widthPixels, dm.heightPixels)
        val mode = changeMode()
        // weather: jede Minute prüfen, ob Wetter oder Tageszeit ein anderes Bild ergeben; off: kein Wechsel
        val interval = if (mode == "weather") 60_000L else cfg.optInt("photo_interval", 30).coerceAtLeast(5) * 1000L
        val dynamic = item == "rnd:" || item.startsWith("ent:")
        fun load(url: String) {
            val next = photoNext ?: return
            next.tag = null
            // gleiche URL (z. B. Webcam-Bild) bei jedem Wechsel neu laden
            val u = if ((photos.size == 1 || dynamic) && !url.contains("authSig")) url + (if (url.contains('?')) "&" else "?") + "_t=${System.currentTimeMillis() / 1000}" else url
            // ab 2.27b8: gleiches Bild (Wetter unverändert) nicht neu laden
            if (url == shownUrl && !dynamic && photos.size > 0 && (photo?.alpha ?: 0f) > 0f) { if (mode != "off") handler.postDelayed(nextPhoto, interval); return }
            Images.load(u, next, size, useCache = false) { ok ->
                if (!ok) { AppLog.add("Bildschirmschoner: Bild nicht ladbar"); if (mode == "off") handler.postDelayed(nextPhoto, 30_000L); return@load }
                shownUrl = url
                scrim?.measure(next)
                // ab 2.20: weich überblenden, danach tauschen die Ebenen die Rollen; ab 2.27b8 Übergang und Dauer wählbar
                val old = photo
                val tr = transition()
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
        val w = dm.widthPixels; val h = dm.heightPixels
        if (item == "rnd:") { load("https://picsum.photos/$w/$h"); return }
        if (item.startsWith("wx:")) {
            val wid = cfg.optString("weather").ifEmpty { null }
            fun pick(slot: String, cond: String?, label: String) {
                val query = WX_TAGS[cond] ?: "landscape nature"
                // ab 2.27b3: Tageszeit aus der Sonnenhöhe (Morgen/Abend = -6° … 8°), Vorhersage-Tage immer Tag
                val sun = if (slot == "now" && a.panelReady) a.panel.state("sun.sun") else null
                val elev = sun?.attrs?.optDouble("elevation", Double.NaN)?.takeUnless { it.isNaN() }
                val phase = when {
                    slot != "now" -> "day"
                    elev == null -> if (sun?.state == "below_horizon" || cond == "clear-night") "night" else "day"
                    elev < -6 -> "night"
                    elev < 8 -> if (sun.attrs.optBoolean("rising")) "dawn" else "dusk"
                    else -> "day"
                }
                val night = phase == "night" || (slot == "now" && cond == "clear-night")
                caption?.text = listOf(label, condName(cond)).filter { it.isNotEmpty() }.joinToString(" · ")
                // ab 2.29b7: „Jetzt · Bewölkt“ nicht doppelt, wenn das Wetter ohnehin angezeigt wird (Vorhersage-Bild behält es)
                caption?.visibility = if (slot == "now" && weatherText != null) View.GONE else View.VISIBLE
                fx?.let { f -> f.night = night; f.phase = if (night) "night" else phase; f.elevation = elev ?: if (night) -20.0 else 45.0; f.rising = sun?.attrs?.optBoolean("rising", true) ?: true; f.cond = cond ?: "cloudy" }
                if (fx?.scene == true) {
                    // gezeichnetes Wetterbild: Fotoebenen ausblenden
                    photo?.animate()?.alpha(0f)?.setDuration(800)?.start(); photoNext?.animate()?.alpha(0f)?.setDuration(800)?.start()
                    handler.postDelayed(nextPhoto, cfg.optInt("photo_interval", 30).coerceAtLeast(5) * 1000L)
                    return
                }
                // Fotos je Tageszeit: zuerst „zustand@phase“ (z. B. rainy@night), nachts sunny/partlycloudy → clear-night; sonst Tagfoto mit Tönung
                val ph = if (night) "night" else phase
                val keys = buildList {
                    if (ph != "day") add("$cond@$ph")
                    if (ph == "night" && (cond == "sunny" || cond == "partlycloudy")) add("clear-night")
                    if (ph != "day" && cond != "clear-night") add("any@$ph")
                }
                fun repoList(cb: (List<String>) -> Unit) = repoPhotos(keys + listOfNotNull(cond)) { k, rl ->
                    fx?.photoMatchesPhase = ph == "day" || (k != null && (k != cond || cond == "clear-night"))
                    if (rl.isNotEmpty()) cb(rl.shuffled()) else weatherPhotos(query, cb)
                }
                // ab 2.29b5: Pixabay über die Integration (Schlüssel bleibt in HA, Bilder liefert HA aus); ohne Treffer HA-Panel-Fotos
                fun wxList(cb: (List<String>) -> Unit) {
                    if (cfg.optString("weather_source") !in setOf("pixabay", "pexels")) { repoList(cb); return }
                    onlinePhotos(a, cond ?: "cloudy", ph) { list -> if (list.isNotEmpty()) { fx?.photoMatchesPhase = true; cb(list) } else repoList(cb) }
                }
                wxList { list ->
                    if (photo !== iv && photoNext !== iv) return@wxList
                    if (list.isEmpty()) { handler.postDelayed(nextPhoto, 60_000L); return@wxList }
                    val prev = wxChosen[slot]
                    // gleiches Wetter → gleiches Foto; jetzt und Vorhersage mit gleichem Wetter → verschiedene Fotos
                    val url = if (forceNew) list.filter { u -> u != prev?.second && wxChosen.values.none { it.second == u } }.randomOrNull() ?: list.random()
                        else if (prev != null && prev.first == "$query@$ph" && list.contains(prev.second)) prev.second
                        else list.firstOrNull { u -> wxChosen.values.none { it.second == u } } ?: list.first()
                    forceNew = false
                    wxChosen[slot] = "$query@$ph" to url
                    load(url)
                }
            }
            if (item == "wx:now") {
                val cond = wid?.let { if (a.panelReady) a.panel.state(it)?.state else null }
                pick("now", cond, if (I18n.de) "Jetzt" else "Now")
            } else if (wid != null) daily(a, wid) { list -> val (cond, label) = dayTarget(list); pick("day", cond, label) }
            else handler.postDelayed(nextPhoto, 1000)
            return
        }
        caption?.visibility = View.GONE
        fx?.cond = null
        if (item.startsWith("ent:")) {
            val st = if (a.panelReady) a.panel.state(item.removePrefix("ent:")) else null
            val pic = st?.attrs?.optString("entity_picture").orEmpty()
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
private class SlotGrid(ctx: Context, cells: Map<String, View>) : LinearLayout(ctx) {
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
                val f = Fit(ctx, vg or hg)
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
    private class Fit(ctx: Context, private val g: Int) : FrameLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            val wd = MeasureSpec.getSize(w); val ht = MeasureSpec.getSize(h)
            getChildAt(0)?.measure(MeasureSpec.makeMeasureSpec(wd, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(wd, ht)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val c = getChildAt(0) ?: return
            val wd = r - l; val ht = b - t
            val cw = c.measuredWidth; val ch = c.measuredHeight
            if (cw <= 0 || ch <= 0) return
            val k = minOf(1f, wd.toFloat() / cw, ht.toFloat() / ch)
            val x = when (g and Gravity.HORIZONTAL_GRAVITY_MASK) { Gravity.START, Gravity.LEFT -> 0; Gravity.END, Gravity.RIGHT -> wd - cw; else -> (wd - cw) / 2 }
            val y = when (g and Gravity.VERTICAL_GRAVITY_MASK) { Gravity.TOP -> 0; Gravity.BOTTOM -> ht - ch; else -> (ht - ch) / 2 }
            c.layout(x, y, x + cw, y + ch)
            c.pivotX = when (g and Gravity.HORIZONTAL_GRAVITY_MASK) { Gravity.START, Gravity.LEFT -> 0f; Gravity.END, Gravity.RIGHT -> cw.toFloat(); else -> cw / 2f }
            c.pivotY = when (g and Gravity.VERTICAL_GRAVITY_MASK) { Gravity.TOP -> 0f; Gravity.BOTTOM -> ch.toFloat(); else -> ch / 2f }
            c.scaleX = k; c.scaleY = k
        }
    }
}

/**
 * ab 2.29b3: Lesbarkeit auf hellen Fotos. Hinter jedem belegten Feld ein weicher, runder Verlauf nach Schwarz;
 * die Stärke folgt der mittleren Helligkeit des Fotos unter dem Feld (dunkle Bilder: fast keine Abdunklung).
 */
private class Scrim(ctx: Context, private val tiles: Boolean = false, private val inset: Float = 24f) : View(ctx) {
    private val rect = android.graphics.RectF()
    var targets: List<View> = emptyList()
    private val strength = HashMap<View, Float>()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val me = IntArray(2); private val loc = IntArray(2)

    /** Helligkeit unter jedem Feld aus dem Bild der Ebene (centerCrop) messen. */
    fun measure(iv: ImageView) {
        val bmp = (iv.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        if (bmp.config == android.graphics.Bitmap.Config.HARDWARE || width == 0 || height == 0) return
        val sc = maxOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val ox = (width - bmp.width * sc) / 2f; val oy = (height - bmp.height * sc) / 2f
        getLocationOnScreen(me)
        strength.clear()
        for (t in targets) {
            if (t.width == 0) continue
            t.getLocationOnScreen(loc)
            val x0 = loc[0] - me[0]; val y0 = loc[1] - me[1]
            var sum = 0f; var n = 0
            for (i in 0..7) for (j in 0..5) {
                val bx = ((x0 + t.width * (i + 0.5f) / 8f - ox) / sc).toInt().coerceIn(0, bmp.width - 1)
                val by = ((y0 + t.height * (j + 0.5f) / 6f - oy) / sc).toInt().coerceIn(0, bmp.height - 1)
                val c = runCatching { bmp.getPixel(bx, by) }.getOrNull() ?: continue
                sum += (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f; n++
            }
            if (n > 0) strength[t] = ((sum / n - 0.25f) / 0.5f).coerceIn(0f, 1f) * 0.6f
        }
        invalidate()
    }

    override fun onDraw(c: android.graphics.Canvas) {
        getLocationOnScreen(me)
        for (t in targets) {
            if (t.width == 0) continue
            // ab 2.29b9: Kacheln immer (vor der Messung mittlere Tönung), Verlauf nur bei hellen Bildern
            val s = strength[t] ?: if (tiles) 0.2f else continue
            if (!tiles && s < 0.02f) continue
            t.getLocationOnScreen(loc)
            val sx = t.scaleX.takeIf { it > 0f } ?: 1f
            val w = t.width * sx; val h = t.height * sx
            if (tiles) {
                val x = (loc[0] - me[0]).toFloat(); val y = (loc[1] - me[1]).toFloat(); val p = inset * sx
                rect.set(x - p, y - p * 0.8f, x + w + p, y + h + p * 0.8f)
                paint.shader = null
                paint.color = Color.argb(((0.32f + s * 0.5f) * 255).toInt(), 0, 0, 0)
                c.drawRoundRect(rect, p * 1.2f, p * 1.2f, paint)
                continue
            }
            val cx = loc[0] - me[0] + w / 2f; val cy = loc[1] - me[1] + h / 2f
            val rad = maxOf(w, h) * 0.75f + 48f
            val a = (s * 255).toInt()
            paint.shader = android.graphics.RadialGradient(cx, cy, rad, intArrayOf(Color.argb(a, 0, 0, 0), Color.argb(a * 6 / 10, 0, 0, 0), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, rad, paint)
        }
    }
}
