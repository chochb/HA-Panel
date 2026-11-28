package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Kachelquelle wie HA (common/map/base-layer.ts, Raster-Rückfall): Proxy /api/map_tiles/raster/{z}/{x}/{y}.png
 * mit Kopf X-Map-Tiles-Token; Token per WS map_tiles/access_token (Core wechselt alle 30 min, hier alle 20 min neu).
 */
object MapTiles {
    private const val TAG = "HaPanelMap"
    private val http = OkHttpClient()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** ab 2.06 (HP-049): bei Speichermangel leeren. */
    fun trim() = cache.evictAll()
    private val pending = HashSet<String>()
    private val failed = HashMap<String, Long>()
    private var token: String? = null
    val hasToken get() = token != null
    private var tokenAt = 0L
    private var fetching = false
    private var fetchAt = 0L
    private val waiting = ArrayList<() -> Unit>()

    fun ensureToken(p: Panel, cb: () -> Unit) {
        if (token != null && System.currentTimeMillis() - tokenAt < 20 * 60 * 1000) { cb(); return }
        waiting += cb
        // Anfrage ohne Antwort (z. B. vor der Anmeldung gesendet): nach 10 s neu
        if (fetching && System.currentTimeMillis() - fetchAt < 10_000) return
        fetching = true; fetchAt = System.currentTimeMillis()
        val id = p.client?.request(JSONObject().put("type", "map_tiles/access_token")) { ok, msg ->
            Log.i(TAG, "Kachel-Token Antwort ok=$ok")
            main.post {
                fetching = false
                if (ok) { token = msg.optJSONObject("result")?.optString("token")?.ifEmpty { null }; tokenAt = System.currentTimeMillis() }
                else Log.w(TAG, "Kachel-Token: ${msg.optJSONObject("error")?.optString("message")}")
                val w = waiting.toList(); waiting.clear(); w.forEach { it() }
            }
        } ?: -1
        if (id < 0) { fetching = false; waiting.clear() }
        Log.i(TAG, "Kachel-Token angefragt ($id)")
    }

    /** Kachel aus dem Speicher oder null (dann wird geladen und onLoaded gerufen). */
    fun get(z: Int, x: Int, y: Int, onLoaded: () -> Unit): Bitmap? {
        val key = "$z/$x/$y"
        cache.get(key)?.let { return it }
        val t = token ?: return null
        if (key in pending) return null
        failed[key]?.let { if (System.currentTimeMillis() - it < 30_000) return null }
        pending += key
        val req = try {
            Request.Builder().url(Images.abs("/api/map_tiles/raster/$key.png")).header("X-Map-Tiles-Token", t).build()
        } catch (e: IllegalArgumentException) { pending -= key; return null }
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { Log.w(TAG, "Kachel $key: ${e.message}"); main.post { pending -= key; failed[key] = System.currentTimeMillis() } }
            override fun onResponse(call: Call, response: Response) {
                val code = response.code
                val bytes = try { response.use { if (it.isSuccessful) it.body.bytes() else null } } catch (e: Exception) { null }
                val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                main.post {
                    pending -= key
                    if (bmp != null) { cache.put(key, bmp); onLoaded() }
                    else {
                        failed[key] = System.currentTimeMillis()
                        Log.w(TAG, "Kachel $key: HTTP $code")
                        // abgelaufener Token: beim nächsten Mal neu holen
                        if (code == 401 || code == 403) token = null
                    }
                }
            }
        })
        return null
    }
}

/**
 * hui-map-card (HA 2026.11) als eigene Kachelkarte ohne WebView: Rasterkacheln (OSM über den HA-Proxy),
 * Zonen (Kreis mit Radius, Füllung 0.2, Rand 3; Zonen-Marker 36 mit Symbol), Entitäten als schwebende Marker
 * (Rahmen 48, Rand 3 in Kartenfarbe, Bild oder Initialen, Spitze und Punkt), auto_fit/fit_zones/default_zoom
 * (fitBounds mit pad 0.5 und maxZoom default_zoom), theme_mode/dark_mode (Rasterfilter wie --map-filter),
 * Zoomknöpfe wie Leaflet, Knopf „Fokus zurücksetzen“, Verschieben/Zoomen mit Fingern, Doppeltipp.
 * Offen: hours_to_show (Verläufe), cluster, map_style (Vektor), scale_ruler, Übersichtsliste der Panel-Ansicht,
 * Personen in Zonen am Zonen-Marker, Farbreihenfolge nach Entitäts-ID statt Anlagezeit.
 */
object MapCardType : CardType {
    override val types = setOf("map")
    override val specs = mapOf("map" to """{"keys": ["title", "entities", "show_all", "auto_fit", "fit_zones", "default_zoom",
        "aspect_ratio", "theme_mode", "dark_mode", "geo_location_sources", "hours_to_show", "cluster", "map_style", "scale_ruler"],
        "partial": {
          "hours_to_show": {"en": "No history paths", "de": "Keine Verlaufslinien"},
          "cluster": {"en": "Markers are never grouped", "de": "Marker werden nicht gruppiert"},
          "map_style": {"en": "Raster tiles only (no vector styles)", "de": "Nur Rasterkacheln (keine Vektorstile)"},
          "scale_ruler": {"en": "No scale ruler", "de": "Kein Maßstab"},
          "show_all": {"en": "Entities added later appear after a reload; no overview list in panel views", "de": "Später hinzugekommene Entitäten erst nach Neuladen; keine Übersichtsliste in der Panel-Ansicht"}
        }}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 4)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 2)

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").ifEmpty { null }
        if (title != null) root.addView(cardHeader(ctx, title))
        val map = MapCardView(ctx, p, card)
        val r = ctx.dpf(Theme.len("var(--ha-card-border-radius, 12px)") ?: 12f)
        map.clipToOutline = true
        map.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                if (title != null) o.setRoundRect(0, -r.toInt(), v.width, v.height, r) else o.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
        root.addView(map, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }
}

@SuppressLint("ViewConstructor")
class MapCardView(ctx: Context, private val p: Panel, private val card: JSONObject) : FrameLayout(ctx) {
    private val density = resources.displayMetrics.density
    private val tilePx = 256f * density
    private var zoom = card.optDouble("default_zoom", 14.0)
    private val maxFitZoom = card.optDouble("default_zoom", 14.0)
    // Mittelpunkt in Weltkoordinaten (0..1)
    private var cx = 0.5
    private var cy = 0.5
    private var fitted = false
    private var userMoved = false
    private val dark = when {
        card.optBoolean("dark_mode") || card.optString("theme_mode") == "dark" -> true
        card.optString("theme_mode") == "light" -> false
        else -> Theme.dark
    }
    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        if (dark) colorFilter = cssFilter("invert(0.9) hue-rotate(170deg) brightness(1.5) contrast(1.2) saturate(0.3)")
    }
    private val zoneFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val zoneStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f * density }
    private val bgColor = if (dark) 0xFF191B2C.toInt() else 0xFFDDDDDD.toInt()

    private data class Zone(val lat: Double, val lon: Double, val radius: Double, val color: Int, val view: View?)
    private data class Mark(val lat: Double, val lon: Double, val view: View, val ax: Float, val ay: Float)
    private var zones = listOf<Zone>()
    private var marks = listOf<Mark>()
    private val markLayer = FrameLayout(ctx)

    init {
        setWillNotDraw(false)
        setBackgroundColor(bgColor)
        addView(markLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addControls()
        addAttribution()
        // dieselbe Auswahl wie Visibility.collectEntities (Zustände sind beim Aufbau evtl. noch nicht da)
        val ids = HashSet<String>().also { Visibility.collectEntities(card, it) } + entityConfs().map { it.optString("entity") }
        ids.forEach { id -> p.bind(id) { rebuild() } }
        rebuild()
        MapTiles.ensureToken(p) { invalidate() }
    }

    // --- Konfiguration -------------------------------------------------------------------------------------------
    private fun entityConfs(): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        card.optJSONArray("entities")?.let { a -> for (i in 0 until a.length()) a.opt(i).let { if (it is String) out += JSONObject().put("entity", it) else if (it is JSONObject) out += it } }
        val states = p.client?.states ?: return out
        val known = out.map { it.optString("entity") }.toMutableSet()
        val sources = card.optJSONArray("geo_location_sources")?.let { a -> (0 until a.length()).map { i -> a.opt(i).let { s -> if (s is JSONObject) s.optString("source") else s.toString() } } }.orEmpty()
        for ((id, st) in states) {
            val d = Ha.domain(id)
            val add = (card.optBoolean("show_all") && d in setOf("person", "device_tracker", "zone")) ||
                (d == "geo_location" && ("all" in sources || st.attrs.optString("source") in sources))
            if (add && known.add(id)) out += JSONObject().put("entity", id)
        }
        return out
    }

    /** getColorByIndex: --color-N der Palette; Reihenfolge wie entity-map-colors (hier nach Entitäts-ID statt Anlagezeit). */
    private fun paletteColor(id: String): Int {
        val states = p.client?.states
        val seq = when (Ha.domain(id)) {
            "zone" -> states?.keys?.filter { Ha.domain(it) == "zone" && it != "zone.home" }?.sorted()
            "person", "device_tracker" -> states?.keys?.filter { Ha.domain(it) == "person" }?.sorted().orEmpty() +
                states?.keys?.filter { Ha.domain(it) == "device_tracker" }?.sorted().orEmpty()
            else -> null
        }
        val i = seq?.indexOf(id)?.takeIf { it >= 0 } ?: run {
            var h = 5381L; for (c in id) h = (h * 33 + c.code) % 2147483647L; h.toInt()
        }
        return Theme.color("color-${(i % 54) + 1}", StatsUtil.color(i))
    }

    private fun zoneColor(id: String, passive: Boolean): Int = when {
        id == "zone.home" -> Theme.color(arrayOf("primary-color"), C.ACCENT)
        passive -> C.DIM
        else -> paletteColor(id)
    }

    // --- Aufbau ----------------------------------------------------------------------------------------------------
    private fun rebuild() {
        markLayer.removeAllViews()
        val zs = ArrayList<Zone>(); val ms = ArrayList<Mark>()
        val c = context
        val cardBgColor = Theme.color(arrayOf("card-background-color"), Color.WHITE)
        for (e in entityConfs()) {
            val id = e.optString("entity"); val st = p.state(id) ?: continue
            val lat = st.attrs.optDouble("latitude", Double.NaN); val lon = st.attrs.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val name = e.optString("name").ifEmpty { null } ?: Ha.friendly(st, id)
            if (Ha.domain(id) == "zone") {
                // passive Zonen nur in der Panel-Ansicht (renderPassive); hier ausgelassen
                if (st.attrs.optBoolean("passive")) continue
                val col = e.optString("color").ifEmpty { null }?.let { StateColor.named(it) } ?: zoneColor(id, false)
                val size = c.dpi(36)
                val zv = FrameLayout(c).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col); setStroke(c.dpi(2), cardBgColor) }
                    elevation = c.dpf(1f)
                    val fg = contrasting(col)
                    val icon = st.attrs.optString("icon").ifEmpty { null }
                    if (icon != null) addView(IconView(c, 24, false).apply { set(icon, fg, false) }, LayoutParams(c.dpi(24), c.dpi(24), Gravity.CENTER))
                    else addView(TextView(c).apply { text = name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.joinToString("").take(2)
                        setTextColor(fg); haFont("m", 14f); gravity = Gravity.CENTER }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                    setOnClickListener { MoreInfo.show(p, id) }
                }
                markLayer.addView(zv, LayoutParams(size, size))
                val radius = if (e.optBoolean("hide_radius")) 0.0 else st.attrs.optDouble("radius", 0.0)
                zs += Zone(lat, lon, radius, col, zv)
                ms += Mark(lat, lon, zv, size / 2f, size / 2f)
                continue
            }
            val col = e.optString("color").ifEmpty { null }?.let { StateColor.named(it) } ?: paletteColor(id)
            val mode = e.optString("label_mode")
            val label = when (mode) {
                "state" -> Ha.stateText(id, st)
                "attribute" -> st.attrs.optString(e.optString("attribute")) + e.optString("unit").let { if (it.isNotEmpty()) " $it" else "" }
                else -> e.optString("name").ifEmpty { null } ?: name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.joinToString("").take(3)
            }
            val pic = st.attrs.optString("entity_picture").takeIf { it.isNotEmpty() && it != "null" && mode.isEmpty() }
            val v = floatingMarker(col, cardBgColor, label, pic, if (mode == "icon") (st.attrs.optString("icon").ifEmpty { null } ?: Icons.forEntity(id, st)) else null)
            v.setOnClickListener { MoreInfo.show(p, id) }
            markLayer.addView(v, LayoutParams(c.dpi(48), c.dpi(70)))
            // Ankerpunkt: Mitte des Punkts (floatingMarkerFootprint: Höhe 48 + 8 + 4 + 10, Anker 5 über dem Ende)
            ms += Mark(lat, lon, v, c.dpf(24f), c.dpf(65f))
        }
        zones = zs; marks = ms
        if (!fitted || (card.optBoolean("auto_fit") && !userMoved)) post { fit() } else place()
        invalidate()
    }

    private fun contrasting(col: Int): Int {
        fun lin(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
        val l = 0.2126 * lin(Color.red(col)) + 0.7152 * lin(Color.green(col)) + 0.0722 * lin(Color.blue(col))
        return if (1.05 / (l + 0.05) >= 3) Color.WHITE else Color.BLACK
    }

    /** ha-entity-marker floating: Rahmen 48 (Rand 3, Kartenfarbe), darunter gedrehtes Quadrat 12 und Punkt 10. */
    private fun floatingMarker(col: Int, bg: Int, label: String, pic: String?, icon: String?): View {
        val c = context
        val box = FrameLayout(c)
        val frame = FrameLayout(c).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg); setStroke(c.dpi(3), col) }
            elevation = c.dpf(2f)
        }
        when {
            pic != null -> frame.addView(ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) } }
                Images.load(pic, this, c.dpi(48))
            }, LayoutParams(c.dpi(42), c.dpi(42), Gravity.CENTER))
            icon != null -> frame.addView(IconView(c, 24, false).apply { set(icon, C.TEXT, false) }, LayoutParams(c.dpi(24), c.dpi(24), Gravity.CENTER))
            else -> frame.addView(TextView(c).apply { text = label; setTextColor(C.TEXT); haFont("m", 20f); gravity = Gravity.CENTER; maxLines = 1 },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        val tail = View(c).apply { background = GradientDrawable().apply { setColor(col); cornerRadius = c.dpf(2f) }; rotation = 45f; elevation = c.dpf(1f) }
        box.addView(tail, LayoutParams(c.dpi(12), c.dpi(12), Gravity.CENTER_HORIZONTAL).apply { topMargin = c.dpi(48 - 6 - 2) })
        box.addView(frame, LayoutParams(c.dpi(48), c.dpi(48)))
        box.addView(View(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col); setStroke(c.dpi(1), bg) } },
            LayoutParams(c.dpi(10), c.dpi(10), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
        return box
    }

    private fun addControls() {
        val c = context
        val btnBg = if (dark) 0xFF1C1C1C.toInt() else Color.WHITE
        val fg = if (dark) Color.WHITE else Color.BLACK
        // .leaflet-touch .leaflet-bar: Rand 2 rgba(0,0,0,.2), Radius 4; Knöpfe 30×30, Schrift 22 fett
        val bar = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(btnBg); cornerRadius = c.dpf(4f); setStroke(c.dpi(2), 0x33000000) }
            setPadding(c.dpi(2), c.dpi(2), c.dpi(2), c.dpi(2))
        }
        fun zb(t: String, dz: Double) = TextView(c).apply {
            text = t; setTextColor(fg); textSize = 22f; typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setOnClickListener { userMoved = true; zoomAt(dz, 0f, 0f, centre = true) }
        }
        bar.addView(zb("+", 1.0), LinearLayout.LayoutParams(c.dpi(30), c.dpi(30)))
        bar.addView(View(c).apply { setBackgroundColor(0xFFCCCCCC.toInt()) }, LinearLayout.LayoutParams(c.dpi(30), 1))
        bar.addView(zb("−", -1.0), LinearLayout.LayoutParams(c.dpi(30), c.dpi(30)))
        addView(bar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = c.dpi(10); topMargin = c.dpi(10) })
        // #buttons top 75 left 3: Fokus zurücksetzen (mdi:image-filter-center-focus)
        val focus = IconView(c, 24, false).apply {
            set("mdi:image-filter-center-focus", fg, false); gravity = Gravity.CENTER
            setOnClickListener { userMoved = false; fit() }
        }
        addView(focus, LayoutParams(c.dpi(48), c.dpi(48)).apply { leftMargin = c.dpi(3); topMargin = c.dpi(75) })
    }

    private fun addAttribution() {
        val c = context
        addView(TextView(c).apply {
            text = "© OpenStreetMap contributors"; textSize = 12f
            setTextColor(if (dark) 0xFFCCCCCC.toInt() else 0xFF333333.toInt())
            setBackgroundColor(if (dark) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
            setPadding(c.dpi(5), 0, c.dpi(5), 0)
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))
    }

    // --- Projektion -------------------------------------------------------------------------------------------------
    private fun wx(lon: Double) = (lon + 180.0) / 360.0
    private fun wy(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }
    private fun worldPx() = tilePx * 2.0.pow(zoom)
    private fun sx(x: Double) = ((x - cx) * worldPx() + width / 2.0).toFloat()
    private fun sy(y: Double) = ((y - cy) * worldPx() + height / 2.0).toFloat()

    /** fitBounds(pad 0.5, maxZoom default_zoom): Einträge, Zonen nur bei fit_zones oder wenn sonst nichts da ist. */
    private fun fit() {
        if (width == 0 || height == 0) { post { fit() }; return }
        val pts = ArrayList<Pair<Double, Double>>()
        marks.filter { m -> zones.none { it.view === m.view } }.forEach { pts += wx(it.lon) to wy(it.lat) }
        if (card.optBoolean("fit_zones") || pts.isEmpty()) zones.forEach { z ->
            val dLat = z.radius / 111_320.0; val dLon = z.radius / (111_320.0 * cos(Math.toRadians(z.lat))).coerceAtLeast(1.0)
            pts += wx(z.lon - dLon) to wy(z.lat + dLat); pts += wx(z.lon + dLon) to wy(z.lat - dLat)
        }
        if (pts.isEmpty()) {
            val hz = p.state("zone.home")
            if (hz != null) { cx = wx(hz.attrs.optDouble("longitude", 0.0)); cy = wy(hz.attrs.optDouble("latitude", 0.0)) }
            zoom = maxFitZoom
        } else {
            var x0 = pts.minOf { it.first }; var x1 = pts.maxOf { it.first }
            var y0 = pts.minOf { it.second }; var y1 = pts.maxOf { it.second }
            // L.LatLngBounds.pad(0.5): je Seite die halbe Ausdehnung dazu
            val px = (x1 - x0) * 0.5; val py = (y1 - y0) * 0.5
            x0 -= px; x1 += px; y0 -= py; y1 += py
            cx = (x0 + x1) / 2; cy = (y0 + y1) / 2
            val zx = if (x1 > x0) ln(width / (tilePx * (x1 - x0))) / ln(2.0) else 99.0
            val zy = if (y1 > y0) ln(height / (tilePx * (y1 - y0))) / ln(2.0) else 99.0
            // Leaflet rundet auf ganze Stufen ab (zoomSnap 1)
            zoom = floor(min(zx, zy)).coerceAtMost(maxFitZoom).coerceIn(1.0, 20.0)
        }
        // erst mit Inhalt als eingepasst merken (Zustände kommen beim Start später)
        fitted = marks.isNotEmpty()
        place(); invalidate()
    }

    private fun place() {
        for (m in marks) {
            m.view.translationX = sx(wx(m.lon)) - m.ax
            m.view.translationY = sy(wy(m.lat)) - m.ay
        }
    }

    private fun zoomAt(dz: Double, fx: Float, fy: Float, centre: Boolean = false) {
        val nz = (zoom + dz).coerceIn(1.0, 20.0)
        if (!centre) {
            // Punkt unter dem Finger bleibt stehen
            val wxF = cx + (fx - width / 2.0) / worldPx(); val wyF = cy + (fy - height / 2.0) / worldPx()
            zoom = nz
            cx = wxF - (fx - width / 2.0) / worldPx(); cy = wyF - (fy - height / 2.0) / worldPx()
        } else zoom = nz
        place(); invalidate()
    }

    // --- Zeichnen -----------------------------------------------------------------------------------------------------
    private val src = Rect()
    private val dst = RectF()

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (width == 0) return
        val tz = zoom.roundToInt().coerceIn(1, 19)
        val n = 1 shl tz
        val tileOnScreen = (tilePx * 2.0.pow(zoom - tz)).toFloat()
        val left = cx * n - width / 2.0 / tileOnScreen
        val top = cy * n - height / 2.0 / tileOnScreen
        val tx0 = floor(left).toInt(); val ty0 = floor(top).toInt()
        val tx1 = floor(left + width / tileOnScreen).toInt(); val ty1 = floor(top + height / tileOnScreen).toInt()
        for (ty in max(0, ty0)..min(n - 1, ty1)) for (txr in tx0..tx1) {
            val tx = ((txr % n) + n) % n
            val dx = ((txr - left) * tileOnScreen).toFloat(); val dy = ((ty - top) * tileOnScreen).toFloat()
            dst.set(dx, dy, dx + tileOnScreen, dy + tileOnScreen)
            val bmp = MapTiles.get(tz, tx, ty) { invalidate() }
            if (bmp != null) { src.set(0, 0, bmp.width, bmp.height); c.drawBitmap(bmp, src, dst, tilePaint) }
            else drawParent(c, tz, tx, ty)
        }
        // Zonenkreise (L.circle: Rand 3 deckend, Füllung 0.2)
        for (z in zones) {
            if (z.radius <= 0) continue
            val r = (z.radius / (40_075_016.686 * cos(Math.toRadians(z.lat))) * worldPx()).toFloat()
            val x = sx(wx(z.lon)); val y = sy(wy(z.lat))
            zoneFill.color = z.color; zoneFill.alpha = 51
            zoneStroke.color = z.color
            c.drawCircle(x, y, r, zoneFill); c.drawCircle(x, y, r, zoneStroke)
        }
    }

    /** Während eine Kachel lädt: vergrößerten Ausschnitt einer gröberen Stufe zeigen, falls im Speicher. */
    private fun drawParent(c: Canvas, tz: Int, tx: Int, ty: Int) {
        var z = tz; var x = tx; var y = ty; var sub = 0; var ox = 0; var oy = 0
        while (z > 1 && sub < 4) {
            ox += (x and 1) shl sub; oy += (y and 1) shl sub
            x = x shr 1; y = y shr 1; z--; sub++
            val bmp = MapTiles.get(z, x, y) {} ?: continue
            val part = bmp.width / (1 shl sub)
            src.set(ox * part, oy * part, (ox + 1) * part, (oy + 1) * part)
            c.drawBitmap(bmp, src, dst, tilePaint)
            return
        }
    }

    // Beim Kaltstart fehlen Verbindung (Token) und Zustände noch: alle 2 s erneut versuchen, höchstens 15-mal
    private var tries = 0
    private val retry = object : Runnable {
        override fun run() {
            if (!MapTiles.hasToken) MapTiles.ensureToken(p) { invalidate() }
            if (marks.isEmpty()) rebuild()
            if ((!MapTiles.hasToken || marks.isEmpty()) && ++tries < 15) postDelayed(this, 2000)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); tries = 0; removeCallbacks(retry); postDelayed(retry, 1000) }
    override fun onDetachedFromWindow() { removeCallbacks(retry); super.onDetachedFromWindow() }

    // --- Gesten -------------------------------------------------------------------------------------------------------
    private val scaleDet = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            userMoved = true
            zoomAt(ln(d.scaleFactor.toDouble()) / ln(2.0), d.focusX, d.focusY); return true
        }
        override fun onScaleEnd(d: ScaleGestureDetector) {
            // zoomSnap 1 wie Leaflet
            zoomAt(zoom.roundToInt() - zoom, d.focusX, d.focusY)
        }
    })
    private val gestDet = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleDet.isInProgress) return false
            userMoved = true
            cx += dx / worldPx(); cy = (cy + dy / worldPx()).coerceIn(0.0, 1.0)
            place(); invalidate(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { userMoved = true; zoomAt(1.0, e.x, e.y); return true }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        scaleDet.onTouchEvent(e)
        gestDet.onTouchEvent(e)
        return true
    }

    /** Ohne feste Höhe (Masonry): padding-bottom aus aspect_ratio, Standard 100 % (_computePadding). */
    override fun onMeasure(ws: Int, hs: Int) {
        if (MeasureSpec.getMode(hs) == MeasureSpec.EXACTLY) { super.onMeasure(ws, hs); return }
        val w = MeasureSpec.getSize(ws)
        val h = (w * PicUtil.ratio(card, 1f)).roundToInt()
        super.onMeasure(ws, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (!fitted || !userMoved) post { fit() } else place()
    }
}
