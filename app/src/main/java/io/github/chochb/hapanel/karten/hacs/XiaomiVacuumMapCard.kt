package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * custom:xiaomi-vacuum-map-card (PiotrMachowski/lovelace-xiaomi-vacuum-map-card v2.x, MIT; ab 3.4.8b4, HA-Panel#99), Stufe 1.
 *
 * Wie das Original: Kartenbild aus `map_source` (camera: entity_picture, neu bei jeder Änderung der Kamera; image: Adresse;
 * `crop` in px), Kalibrierung aus `calibration_source` (camera/entity/attribute/calibration_points/identity/platform),
 * Presets (Karte + `additional_presets`, nur die mit erfüllten `conditions`; Wechsel mit Pfeilen, `preset_name`, Punkte),
 * Kartenmodi aus `map_modes` bzw. den Vorlagen der `vacuum_platform` (alle 20 Plattform-Vorlagen des Originals),
 * Raumauswahl (`selection_type: ROOM`, `predefined_selections` mit outline, icon, label) mit max_selections,
 * Wiederholungen (×N, repeats_type INTERNAL/EXTERNAL/REPEAT), Start-Knopf bzw. `run_immediately`, Dienstaufruf mit
 * Platzhaltern `[[…]]` (auch `evaluate_data_as_template` über HA), `clean_selection_on_start`, Zoomen/Verschieben
 * (`map_locked`, `two_finger_pan`, Schloss, +/−, Zurücksetzen). Farben/Maße aus den Standard-CSS-Variablen der Karte.
 * Ab 3.4.10b3 (Stufe 2): freie Zonen (MANUAL_RECTANGLE: „+“, verschieben, Größe ändern, löschen, Maße in m), freier Punkt bzw.
 * Hinfahren (MANUAL_POINT, auch `run_immediately`), vordefinierte Zonen/Punkte (PREDEFINED_RECTANGLE/POINT, auch aus Entitäten),
 * `coordinates_rounding`, `coordinates_to_meters_divider`. Noch nicht: Pfad (MANUAL_PATH), `tiles`, `icons`, `activate`.
 */
object XiaomiVacuumMapCard : CardType {
    const val TYPE = "custom:xiaomi-vacuum-map-card"
    override val types = setOf(TYPE)
    /** ab 3.4.9b2 (#99): Kamerabild höchstens so oft neu laden; nach Preset-/Etagenwechsel noch einmal nach dieser Zeit. */
    private const val MIN_FETCH_MS = 1500L
    private const val SWITCH_RELOAD_MS = 3000L

    override val specs = mapOf(
        TYPE to """
            {
              "keys": [
                "title", "language", "entity", "vacuum_platform", "preset_name", "map_source", "map_source.camera", "map_source.image",
                "map_source.crop", "calibration_source", "calibration_source.camera", "calibration_source.entity", "calibration_source.attribute",
                "calibration_source.calibration_points", "calibration_source.identity", "calibration_source.platform",
                "map_modes", "map_locked", "two_finger_pan", "conditions", "additional_presets", "internal_variables", "clean_selection_on_start",
                "tiles", "icons", "append_tiles", "append_icons", "activate", "activate_on_switch", "debug"
              ],
              "superfluous": ["debug"],
              "partial": {
                "map_modes": {"en": "Supported: rooms, zones, points and go to, also predefined zones/points (selection_type ROOM, MANUAL_RECTANGLE, MANUAL_POINT, PREDEFINED_RECTANGLE, PREDEFINED_POINT, also via templates). Not yet: path (MANUAL_PATH)",
                              "de": "Unterstützt: Räume, Zonen, Punkte und Hinfahren, auch vordefinierte Zonen/Punkte (selection_type ROOM, MANUAL_RECTANGLE, MANUAL_POINT, PREDEFINED_RECTANGLE, PREDEFINED_POINT, auch per Vorlage). Noch nicht: Pfad (MANUAL_PATH)"},
                "tiles": {"en": "Not shown yet", "de": "Werden noch nicht angezeigt"},
                "icons": {"en": "Not shown yet", "de": "Werden noch nicht angezeigt"},
                "activate": {"en": "Not supported yet", "de": "Noch nicht unterstützt"}
              }
            }
        """.trimIndent(),
    )

    fun watched(o: JSONObject): Set<String> = Xvmc.watched(o)

    override fun create(card: JSONObject, p: Panel): View? {
        if (Xvmc.presets(card).none { it.optString("entity").isNotEmpty() }) return null
        return V(p, card)
    }

    // --- Vorlagen und Übersetzungen (assets, einmal geladen) ---
    @Volatile private var platforms: JSONObject? = null
    @Volatile private var i18n: JSONObject? = null

    private fun asset(ctx: Context, name: String): JSONObject = try {
        JSONObject(ctx.assets.open(name).bufferedReader().use { it.readText() })
    } catch (e: Exception) { JSONObject() }

    internal fun platforms(ctx: Context) = platforms ?: asset(ctx, "xvmc-platforms.json").also { platforms = it }

    /** localize.ts: Sprache der Karte (`language`), sonst HA-Sprache, sonst Englisch, sonst der Schlüssel. */
    internal fun tr(ctx: Context, lang: String?, key: String): String {
        val all = i18n ?: asset(ctx, "xvmc-i18n.json").also { i18n = it }
        val parts = key.split('.', limit = 2)
        fun get(l: String) = all.optJSONObject(l)?.optJSONObject(parts[0])?.optString(parts.getOrElse(1) { "" })?.ifEmpty { null }
        val l = (lang ?: I18n.lang).replace('_', '-')
        return get(l) ?: get(l.substringBefore('-')) ?: get("en") ?: key
    }

    // --- Farben wie die --map-card-internal-* Standards ---
    private val primary get() = Theme.color(arrayOf("map-card-primary-color", "slider-color", "primary-color"), C.PRIMARY)
    private val primaryText get() = Theme.color(arrayOf("map-card-primary-text-color", "primary-text-color"), C.TEXT)
    private val secondary get() = Theme.color(arrayOf("map-card-secondary-color", "slider-secondary-color", "light-primary-color"), 0xFFB3E5FC.toInt())
    private val secondaryText get() = Theme.color(arrayOf("map-card-secondary-text-color", "text-light-primary-color"), 0xFF212121.toInt())
    private val disabledText get() = Theme.color(arrayOf("map-card-disabled-text-color", "disabled-text-color"), 0xFF6F6F6F.toInt())

    private fun pill(ctx: Context, color: Int, radiusDp: Float) = GradientDrawable().apply { setColor(color); cornerRadius = ctx.dpf(radiusDp) }

    /**
     * Wählbares Objekt auf der Karte: Raum (Umriss), ab 3.4.10b3 auch vordefinierte Zone (ein oder mehrere Rechtecke, [zones]) oder
     * vordefinierter Punkt ([point]). Umrisse in Sauger-Koordinaten, gezeichnet über die Kalibrierung (auch gedreht).
     */
    private class Room(val id: Any?, val outlines: List<List<DoubleArray>>, val icon: String?, val iconX: Double, val iconY: Double,
                       val label: String?, val labelX: Double, val labelY: Double, val offX: Float, val offY: Float, val variables: JSONObject,
                       val zones: List<DoubleArray> = emptyList(), val point: DoubleArray? = null)

    /** Rechteck [x1, y1, x2, y2] in Sauger-Koordinaten → vier Ecken (vacuumToMapRect). */
    private fun corners(r: DoubleArray) = listOf(doubleArrayOf(r[0], r[1]), doubleArrayOf(r[2], r[1]), doubleArrayOf(r[2], r[3]), doubleArrayOf(r[0], r[3]))

    /** Vordefinierte Zonen/Punkte als wählbare Objekte (wie PredefinedMultiRectangle / PredefinedPoint). */
    private fun predefined(list: List<Xvmc.Predefined>): List<Room> = list.map { d ->
        val ic = d.icon; val lb = d.label
        Room(d.id, d.zones.map { corners(it) }, ic?.optString("name")?.ifEmpty { null }, ic?.optDouble("x") ?: Double.NaN, ic?.optDouble("y") ?: Double.NaN,
            lb?.optString("text")?.ifEmpty { null }, lb?.optDouble("x") ?: Double.NaN, lb?.optDouble("y") ?: Double.NaN,
            lb?.optDouble("offset_x", 0.0)?.toFloat() ?: 0f, lb?.optDouble("offset_y", 0.0)?.toFloat() ?: 0f, d.variables, d.zones, d.position)
    }

    private fun rooms(mode: Xvmc.Mode): List<Room> = (0 until mode.predefined.length()).mapNotNull { i ->
        val r = mode.predefined.optJSONObject(i) ?: return@mapNotNull null
        val ol = r.optJSONArray("outline") ?: JSONArray()
        val pts = (0 until ol.length()).mapNotNull { k -> ol.optJSONArray(k)?.let { a -> doubleArrayOf(a.optDouble(0), a.optDouble(1)) } }
            .filter { !it[0].isNaN() && !it[1].isNaN() }
        val ic = r.optJSONObject("icon"); val lb = r.optJSONObject("label")
        Room(r.opt("id"), listOf(pts), ic?.optString("name")?.ifEmpty { null }, ic?.optDouble("x") ?: Double.NaN, ic?.optDouble("y") ?: Double.NaN,
            lb?.optString("text")?.ifEmpty { null }, lb?.optDouble("x") ?: Double.NaN, lb?.optDouble("y") ?: Double.NaN,
            lb?.optDouble("offset_x", 0.0)?.toFloat() ?: 0f, lb?.optDouble("offset_y", 0.0)?.toFloat() ?: 0f,
            r.optJSONObject("variables") ?: JSONObject())
    }

    @SuppressLint("ViewConstructor")
    private class V(private val p: Panel, private val cfg: JSONObject) : LinearLayout(p.act) {
        private val ctx = p.act
        private val lang = cfg.optString("language").ifEmpty { null }
        private fun t(k: String) = tr(ctx, lang, k)
        private val all = platforms(ctx)
        private val presets = Xvmc.presets(cfg)
        private var presetIdx = 0
        private var modes: List<Xvmc.Mode> = emptyList()
        private var modeIdx = 0
        private var repeats = 1
        private var locked = false
        private val selected = ArrayList<Room>()
        /** ab 3.4.10b3 (#99, Stufe 2): freie Zonen (Sauger-Koordinaten, geordnet) und freier Punkt. */
        private val manualRects = ArrayList<DoubleArray>()
        private var manualPoint: DoubleArray? = null
        private var rooms: List<Room> = emptyList()
        private var conv: Xvmc.Converter? = null
        private var calibKey: String? = null
        private val stage = Stage()
        private val presetRow = LinearLayout(ctx)
        private val warning = TextView(ctx)
        private val controls = LinearLayout(ctx)
        private val ui = Handler(Looper.getMainLooper())
        private var imgKey: String? = null
        private var lastFetch = 0L
        private var fetchSeq = 0
        private val reload = Runnable { loadImage() }
        private val switchReload = Runnable { loadImage(force = true) }

        private fun preset() = presets.getOrElse(presetIdx) { cfg }
        private fun st(id: String) = p.state(id)
        private fun internal() = Xvmc.internalVariables(preset(), all)
        private fun available(): List<Int> = presets.indices.filter { Xvmc.conditionsMet(presets[it], Xvmc.internalVariables(presets[it], all), ::st) }
        private fun mode(): Xvmc.Mode? = modes.getOrNull(modeIdx)

        init {
            orientation = VERTICAL
            background = cardShape(ctx)
            clipToOutline = true
            Math.round(ctx.dpf(Theme.cardBorderWidth())).let { setPadding(it, it, it, it) }
            cfg.optString("title").ifEmpty { null }?.let { addView(cardHeader(ctx, it)) }
            presetRow.gravity = Gravity.CENTER_VERTICAL
            addView(presetRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(stage, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            warning.setTextColor(C.WARNING); warning.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            warning.setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(8)); warning.visibility = GONE
            addView(warning)
            controls.gravity = Gravity.CENTER_VERTICAL
            addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { val m = ctx.dpi(15); setMargins(m, m, m, m) })
            for (id in Xvmc.watched(cfg)) p.bind(id) { update() }
            setPreset(available().firstOrNull() ?: 0)
        }

        /** _setPreset: Modi, Sperre und Auswahl neu; erster nachgebauter Modus. */
        private fun setPreset(i: Int) {
            presetIdx = i
            modes = Xvmc.modes(preset(), all) { t(it) }
            locked = preset().optBoolean("map_locked", false)
            // ab 3.4.10b2 (#99): Schloss-Symbol und Zoom-Knöpfe sofort nach map_locked, nicht erst nach dem ersten Tippen
            stage.syncOverlay()
            stage.resetView()
            calibKey = null; imgKey = null; lastFetch = 0L
            setMode(modes.indexOfFirst { it.supported }.coerceAtLeast(0))
            update()
            ui.removeCallbacks(switchReload); ui.postDelayed(switchReload, SWITCH_RELOAD_MS)
        }

        private fun setMode(i: Int) {
            modeIdx = i
            selected.clear(); repeats = 1
            manualRects.clear(); manualPoint = null
            val m = mode()?.takeIf { it.supported }
            rooms = when (m?.selection) {
                "ROOM" -> rooms(m)
                "PREDEFINED_RECTANGLE" -> predefined(Xvmc.predefinedZones(m, ::st))
                "PREDEFINED_POINT" -> predefined(Xvmc.predefinedPoints(m, ::st))
                else -> emptyList()
            }
            renderControls(); stage.invalidate()
        }

        /** Bei jeder Änderung beobachteter Entitäten: Preset nach Bedingungen, Kalibrierung, Bild. */
        private fun update() {
            val av = available()
            if (av.isNotEmpty() && presetIdx !in av) { setPreset(av.first()); return }
            renderPresets(av)
            val pts = Xvmc.calibrationPoints(preset(), all, ::st)
            val key = pts?.toString()
            if (key != calibKey) { calibKey = key; conv = Xvmc.Converter.of(pts); stage.invalidate() }
            warning.text = t("validation.invalid_calibration")
            warning.visibility = if (conv == null) VISIBLE else GONE
            loadImage()
            renderControls()
        }

        /**
         * Kartenbild laden. Kamera wie xvmc (`entity_picture` + `v=last_updated`): neu laden, sobald sich Bild-URL oder Attribute
         * der Kamera ändern – last_changed allein reicht nicht, Dreame & Co. tauschen beim Etagenwechsel nur Bild und Attribute (#99).
         * Höchstens alle [MIN_FETCH_MS] (nachgezogen), nach einem Preset-Wechsel zusätzlich nach [SWITCH_RELOAD_MS] noch einmal,
         * weil das Bild der neuen Etage oft erst nach der Auswahl kommt.
         */
        private fun loadImage(force: Boolean = false) {
            val ms = preset().optJSONObject("map_source") ?: JSONObject()
            val cam = ms.optString("camera").ifEmpty { null }
            val camSt = cam?.let { st(it) }
            val url = if (cam != null) camSt?.attrs?.optString("entity_picture")?.ifEmpty { null } else ms.optString("image").ifEmpty { null }
            if (url == null) return
            val key = if (camSt != null) Xvmc.imageKey(url, camSt.attrs) else url
            if (!force && key == imgKey) return
            val now = SystemClock.uptimeMillis()
            val wait = lastFetch + MIN_FETCH_MS - now
            if (cam != null && !force && wait > 0) { ui.removeCallbacks(reload); ui.postDelayed(reload, wait); return }
            imgKey = key; lastFetch = now
            val seq = ++fetchSeq
            val full = if (cam != null) url + (if (url.contains('?')) "&" else "?") + "v=${System.currentTimeMillis()}" else url
            Images.fetch(full) { bytes ->
                val bmp = bytes?.let { try { BitmapFactory.decodeByteArray(it, 0, it.size) } catch (e: Throwable) { null } }
                if (bmp != null) ui.post { if (seq == fetchSeq) stage.setBitmap(bmp) }
            }
        }

        // --- Preset-Wahl wie xvmc-preset-selector (nur bei ≥ 2 verfügbaren) ---
        private fun renderPresets(av: List<Int>) {
            presetRow.removeAllViews()
            if (av.size < 2) { presetRow.visibility = GONE; return }
            presetRow.visibility = VISIBLE
            val pos = av.indexOf(presetIdx)
            fun arrow(icon: String, target: Int?) = IconView(ctx, 24, false).apply {
                set(icon, if (target == null) disabledText else C.TEXT)
                gravity = Gravity.CENTER
                if (target != null) setOnClickListener { setPreset(target) }
            }
            presetRow.addView(arrow("mdi:chevron-left", av.getOrNull(pos - 1)), LayoutParams(ctx.dpi(44), ctx.dpi(44)))
            val mid = LinearLayout(ctx).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            mid.addView(TextView(ctx).apply { text = preset().optString("preset_name"); setTextColor(C.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f) })
            mid.addView(TextView(ctx).apply { text = av.indices.joinToString("") { if (it == pos) "●" else "○" }; setTextColor(C.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); includeFontPadding = false })
            presetRow.addView(mid, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            presetRow.addView(arrow("mdi:chevron-right", av.getOrNull(pos + 1)), LayoutParams(ctx.dpi(44), ctx.dpi(44)))
        }

        // --- Bedienzeile: Moduswahl links, ×N und Start rechts ---
        private fun renderControls() {
            controls.removeAllViews()
            val sup = modes.withIndex().filter { it.value.supported }
            val m = mode()
            if (conv == null || m == null || !m.supported) { controls.visibility = GONE; return }
            controls.visibility = VISIBLE
            if (sup.size > 1) {
                val dd = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL; background = pill(ctx, secondary, 25f); setPadding(ctx.dpi(12), 0, ctx.dpi(16), 0)
                    addView(IconView(ctx, 24, false).apply { set(m.icon, secondaryText) })
                    addView(TextView(ctx).apply { text = m.name; setTextColor(secondaryText); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setPadding(ctx.dpi(8), 0, 0, 0) })
                    setOnClickListener {
                        HaUi.choose(ctx, m.name, sup.map { it.value.name }, sup.map { it.value.icon },
                            sup.indexOfFirst { it.index == modeIdx }) { k -> setMode(sup[k].index) }
                    }
                }
                controls.addView(dd, LayoutParams(LayoutParams.WRAP_CONTENT, ctx.dpi(50)))
            }
            controls.addView(View(ctx), LayoutParams(0, 1, 1f))
            if (m.selection == "MANUAL_RECTANGLE") {
                controls.addView(IconView(ctx, 24, false).apply {
                    set("mdi:plus", C.TEXT); gravity = Gravity.CENTER
                    setOnClickListener { addRectangle() }
                }, LayoutParams(ctx.dpi(50), ctx.dpi(50)))
            }
            if (m.repeatsType != "NONE") {
                controls.addView(TextView(ctx).apply {
                    text = "×$repeats"; gravity = Gravity.CENTER; setTextColor(C.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
                    setOnClickListener { repeats = repeats % max(1, m.maxRepeats) + 1; performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); renderControls() }
                }, LayoutParams(ctx.dpi(50), ctx.dpi(50)))
            }
            if (!m.runImmediately) {
                val run = FrameLayout(ctx).apply {
                    background = pill(ctx, primary, 25f)
                    addView(IconView(ctx, 24, false).apply { set("mdi:play", primaryText); gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                    addView(IconView(ctx, 12, false).apply { set(m.icon, primaryText); gravity = Gravity.CENTER },
                        FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dpi(6), ctx.dpi(6), 0) })
                    setOnClickListener { run() }
                }
                controls.addView(run, LayoutParams(ctx.dpi(50), ctx.dpi(50)).apply { leftMargin = ctx.dpi(10) })
            }
        }

        private fun toast(key: String, extra: String? = null) =
            Toast.makeText(ctx, t(key) + (extra?.let { ": $it" } ?: ""), Toast.LENGTH_SHORT).show()

        /** _run: Auswahl → Dienstaufruf mit Platzhaltern; danach Auswahl leeren (clean_selection_on_start). */
        private fun run() {
            val m = mode() ?: return
            val sel = when (m.selection) {
                "ROOM" -> Xvmc.roomSelection(selected.map { it.id }, m, repeats)
                "PREDEFINED_RECTANGLE" -> Xvmc.zoneSelection(selected.flatMap { it.zones }, m, repeats)
                "PREDEFINED_POINT" -> Xvmc.pointSelection(selected.firstOrNull()?.point, m, repeats)
                "MANUAL_RECTANGLE" -> Xvmc.zoneSelection(manualRects, m, repeats)
                "MANUAL_POINT" -> Xvmc.pointSelection(manualPoint, m, repeats)
                else -> JSONArray()
            }
            if (sel.length() == 0) { toast("popups.no_selection"); stage.performHapticFeedback(HapticFeedbackConstants.REJECT); return }
            // variablesExtractor: Variablen des ersten Objekts + Liste aller (freie Zonen/Punkte haben keine)
            val objVars = if (m.selection.startsWith("MANUAL")) List(max(1, if (m.selection == "MANUAL_RECTANGLE") manualRects.size else 1)) { JSONObject() } else selected.map { it.variables }
            val roomVars = Xvmc.toMap(objVars.firstOrNull()) + mapOf("variables" to JSONArray().also { a -> objVars.forEach { a.put(it) } })
            val vars = Xvmc.toMap(m.variables) + internal() + roomVars
            val call = Xvmc.serviceCall(m, preset().optString("entity"), sel, repeats, vars)
            if (call == null) { toast("popups.failed"); return }
            if (call.asTemplate && call.data != null) {
                val c = p.client
                if (c == null) { toast("popups.failed"); return }
                var sub = -1
                sub = c.subscribe(JSONObject().put("type", "render_template").put("template", call.data.toString()).put("strict", false)) { ev ->
                    if (sub >= 0) c.unsubscribe(sub)
                    sub = -2
                    val res = ev.opt("result")
                    val data = try { Xvmc.jsonifyJinja(if (res is String) org.json.JSONTokener(res).nextValue() else res) as? JSONObject } catch (e: Exception) { null }
                    send(call.domain, call.service, data ?: call.data, call.target)
                }
            } else send(call.domain, call.service, call.data ?: JSONObject(), call.target)
            if (preset().optBoolean("clean_selection_on_start", true)) setMode(modeIdx)
        }

        private fun send(domain: String, service: String, data: JSONObject, target: JSONObject?) {
            p.call("$domain.$service", target, data, preset().optString("entity").ifEmpty { null })
            toast("popups.success")
            stage.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        }

        private fun tapRoom(r: Room) {
            val m = mode() ?: return
            val count = if (m.selection == "PREDEFINED_RECTANGLE") selected.sumOf { it.zones.size } + r.zones.size else selected.size + 1
            if (m.selection == "PREDEFINED_POINT") { if (!selected.remove(r)) { selected.clear(); selected += r } }
            else {
                if (r !in selected && count > m.maxSelections) { stage.performHapticFeedback(HapticFeedbackConstants.REJECT); return }
                if (!selected.remove(r)) selected += r
            }
            if (m.runImmediately) { run(); selected.clear() }
            stage.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stage.invalidate()
        }

        /** _addRectangle: neue Zone im mittleren Drittel der sichtbaren Fläche (höchstens max_selections). */
        private fun addRectangle() {
            val m = mode() ?: return
            if (manualRects.size >= m.maxSelections || conv == null) { stage.performHapticFeedback(HapticFeedbackConstants.REJECT); return }
            val w = stage.width.toFloat(); val h = stage.height.toFloat()
            val a = stage.viewToVac(w / 3, h / 3) ?: return
            val b = stage.viewToVac(2 * w / 3, 2 * h / 3) ?: return
            val ra = Xvmc.round(a, m); val rb = Xvmc.round(b, m)
            manualRects += doubleArrayOf(minOf(ra[0], rb[0]), minOf(ra[1], rb[1]), maxOf(ra[0], rb[0]), maxOf(ra[1], rb[1]))
            stage.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stage.invalidate()
        }

        /** MANUAL_POINT: Tippen setzt den Punkt (gerundet), bei run_immediately sofort ausführen. */
        private fun setPoint(x: Float, y: Float) {
            val m = mode() ?: return
            manualPoint = Xvmc.round(stage.viewToVac(x, y) ?: return, m)
            stage.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (m.runImmediately) run()
            stage.invalidate()
        }

        /** Kartenfläche: Bild + Räume, Zoomen/Verschieben, Schloss und Zoom-Knöpfe (wie #map-zoomer-overlay). */
        @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
        private inner class Stage : FrameLayout(ctx), OwnsMultiTouch {
            /** ab 3.4.9b2 (#99): ohne Schloss gehören zwei Finger dem Pinch-Zoom, nicht den App-Gesten (die brachen ihn ab). */
            override val ownsMultiTouch get() = !locked
            private var bmp: Bitmap? = null
            private var zoom = 1f
            private var tx = 0f
            private var ty = 0f
            private val img = Matrix()
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
            private val iconP = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
            private val lock = IconView(ctx, 24, false)
            private val zoomBox = LinearLayout(ctx)
            private val dens = ctx.resources.displayMetrics.density

            init {
                setWillNotDraw(false)
                lock.gravity = Gravity.CENTER
                lock.setOnClickListener { locked = !locked; syncOverlay() }
                addView(lock, LayoutParams(ctx.dpi(36), ctx.dpi(36), Gravity.TOP or Gravity.END).apply { val m = ctx.dpi(5); setMargins(m, m, m, m) })
                zoomBox.gravity = Gravity.CENTER_VERTICAL
                fun btn(icon: String, color: Int, f: () -> Unit) = IconView(ctx, 24, false).apply { set(icon, color); gravity = Gravity.CENTER; setOnClickListener { f() } }
                zoomBox.addView(btn("mdi:image-filter-center-focus", secondaryText) { resetView() }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                val main = LinearLayout(ctx).apply { background = pill(ctx, primary, 18f) }
                main.addView(btn("mdi:magnify-minus", primaryText) { zoomAt(1 / 1.5f, width / 2f, height / 2f) }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                main.addView(btn("mdi:magnify-plus", primaryText) { zoomAt(1.5f, width / 2f, height / 2f) }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                zoomBox.addView(main)
                addView(zoomBox, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { val m = ctx.dpi(5); setMargins(m, m, m, m) })
                syncOverlay()
            }

            fun syncOverlay() {
                lock.set(if (locked) "mdi:lock" else "mdi:lock-open", secondaryText); lock.background = pill(ctx, secondary, 18f)
                zoomBox.background = pill(ctx, secondary, 18f)
                zoomBox.visibility = if (locked) INVISIBLE else VISIBLE
            }

            fun setBitmap(b: Bitmap) {
                val sizeChanged = bmp?.let { it.width != b.width || it.height != b.height } ?: true
                bmp = b
                if (sizeChanged) requestLayout()
                invalidate()
            }

            fun resetView() { zoom = 1f; tx = 0f; ty = 0f; invalidate() }

            private fun crop(k: String) = (preset().optJSONObject("map_source")?.optJSONObject("crop")?.optDouble(k, 0.0) ?: 0.0).toFloat() * dens

            /** Grundmaßstab: Bild auf volle Breite + crop links/rechts (negative Ränder wie im Original). */
            private fun base(w: Int): Float = bmp?.let { (w + crop("left") + crop("right")) / it.width } ?: 1f

            override fun onMeasure(ws: Int, hs: Int) {
                val w = MeasureSpec.getSize(ws)
                val b = bmp
                val h = if (b != null) (b.height * base(w) - crop("top") - crop("bottom")).toInt().coerceAtLeast(ctx.dpi(48)) else (w * 0.75f).toInt()
                super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            }

            /** Bildpunkt (natürliche px) → Ansicht. */
            private fun toView(x: Double, y: Double): FloatArray {
                val s = base(width) * zoom
                return floatArrayOf((x * s).toFloat() - crop("left") * zoom + tx, (y * s).toFloat() - crop("top") * zoom + ty)
            }

            private fun vac(x: Double, y: Double): FloatArray? = conv?.vacuumToMap(x, y)?.let { toView(it[0], it[1]) }

            /** Ansicht → Sauger-Koordinaten (ungerundet), Umkehrung von [toView]. */
            fun viewToVac(x: Float, y: Float): DoubleArray? {
                val s = base(width) * zoom
                if (s == 0f) return null
                return conv?.mapToVacuum(((x - tx + crop("left") * zoom) / s).toDouble(), ((y - ty + crop("top") * zoom) / s).toDouble())
            }

            private fun roomPath(r: Room): Path? {
                val path = Path()
                var any = false
                for (ol in r.outlines) {
                    if (ol.size < 2) continue
                    ol.forEachIndexed { i, pt -> val v = vac(pt[0], pt[1]) ?: return null; if (i == 0) path.moveTo(v[0], v[1]) else path.lineTo(v[0], v[1]) }
                    path.close(); any = true
                }
                return if (any) path else null
            }

            override fun onDraw(c: Canvas) {
                super.onDraw(c)
                val b = bmp ?: return
                val s = base(width) * zoom
                img.reset(); img.postScale(s, s); img.postTranslate(-crop("left") * zoom + tx, -crop("top") * zoom + ty)
                paint.isFilterBitmap = s <= 1f   // image-rendering: pixelated beim Vergrößern
                c.save(); c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
                c.drawBitmap(b, img, paint)
                if (conv != null) { drawRooms(c); drawManual(c) }
                c.restore()
            }

            private fun drawRooms(c: Canvas) {
                line.strokeWidth = dens
                line.pathEffect = DashPathEffect(floatArrayOf(10 * dens, 5 * dens), 0f)
                text.textSize = 12 * dens
                iconP.typeface = Mdi.typeface; iconP.textSize = 24 * dens
                for (r in rooms) {
                    val sel = r in selected
                    roomPath(r)?.let { path ->
                        if (sel) { fill.color = 0x4DFFFFFF; c.drawPath(path, fill) }
                        line.color = 0xFFFFFFFF.toInt(); c.drawPath(path, line)
                    }
                }
                for (r in rooms) {
                    val sel = r in selected
                    if (r.icon != null && !r.iconX.isNaN()) vac(r.iconX, r.iconY)?.let { v ->
                        fill.color = if (sel) primary else secondary
                        c.drawCircle(v[0], v[1], 18 * dens, fill)
                        Mdi.glyph(r.icon)?.let { g ->
                            iconP.color = if (sel) primaryText else secondaryText
                            val fm = iconP.fontMetrics
                            c.drawText(g, v[0], v[1] - (fm.ascent + fm.descent) / 2, iconP)
                        }
                    }
                    if (r.label != null && !r.labelX.isNaN()) vac(r.labelX, r.labelY)?.let { v ->
                        text.color = if (sel) primaryText else secondaryText
                        val fm = text.fontMetrics
                        c.drawText(r.label, v[0] + r.offX * dens, v[1] + r.offY * dens - (fm.ascent + fm.descent) / 2, text)
                    }
                }
            }

            // --- ab 3.4.10b3 (#99, Stufe 2): freie Zonen (ziehen, Größe, löschen) und freier Punkt ---
            private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val desc = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT; setShadowLayer(3 * ctx.resources.displayMetrics.density, 0f, 0f, 0xCC000000.toInt()) }
            private var dragIdx = -1
            private var dragResize = false
            private var dragStart: DoubleArray? = null
            private var dragSnap: DoubleArray? = null
            private var delIdx = -1

            /** Ecken einer Zone in der Ansicht ab der oberen linken (Beschriftung); [2] = Größe ändern, [3] = Löschen (wie vacuumToMapRect). */
            private fun rectView(r: DoubleArray): List<FloatArray>? {
                val pts = corners(r).map { vac(it[0], it[1]) ?: return null }
                val first = topLeft(pts)
                return List(4) { pts[(first + it) % 4] }
            }

            private fun topLeft(pts: List<FloatArray>) = pts.indices.minByOrNull { pts[it][0] + pts[it][1] } ?: 0

            private fun handle(c: Canvas, at: FloatArray, icon: String) {
                fill.color = secondary; c.drawCircle(at[0], at[1], 12 * dens, fill)
                Mdi.glyph(icon)?.let { g ->
                    iconP.color = secondaryText; iconP.textSize = 16 * dens
                    val fm = iconP.fontMetrics
                    c.drawText(g, at[0], at[1] - (fm.ascent + fm.descent) / 2, iconP)
                }
            }

            private fun drawManual(c: Canvas) {
                val m = mode() ?: return
                if (m.selection == "MANUAL_RECTANGLE") manualRects.forEachIndexed { i, r ->
                    val v = rectView(r) ?: return@forEachIndexed
                    val path = Path().apply { moveTo(v[0][0], v[0][1]); for (k in 1..3) lineTo(v[k][0], v[k][1]); close() }
                    fill.color = if (i == dragIdx) 0x4DFFFFFF else 0x26FFFFFF
                    c.drawPath(path, fill)
                    line.color = 0xFFFFFFFF.toInt(); c.drawPath(path, line)
                    desc.color = 0xFFFFFFFF.toInt(); desc.textSize = 12 * dens
                    c.drawText("${i + 1} ${Xvmc.dimensions(r, m, t("unit.meter_shortcut"))}".trim(), v[0][0] + 2 * dens, v[0][1] - 4 * dens, desc)
                    handle(c, v[3], "mdi:close")
                    handle(c, v[2], "mdi:arrow-top-left-bottom-right")
                }
                if (m.selection == "MANUAL_POINT") manualPoint?.let { p ->
                    vac(p[0], p[1])?.let { v ->
                        fill.color = primary; c.drawCircle(v[0], v[1], 6 * dens, fill)
                        solid.color = 0xFFFFFFFF.toInt(); solid.strokeWidth = 2 * dens; c.drawCircle(v[0], v[1], 6 * dens, solid)
                    }
                }
            }

            private fun inside(v: List<FloatArray>, x: Float, y: Float): Boolean {
                var odd = false
                var j = v.size - 1
                for (i in v.indices) {
                    if ((v[i][1] > y) != (v[j][1] > y) && x < (v[j][0] - v[i][0]) * (y - v[i][1]) / (v[j][1] - v[i][1]) + v[i][0]) odd = !odd
                    j = i
                }
                return odd
            }

            /** Treffer auf eine freie Zone: (Index, 0 = verschieben, 1 = Größe ändern, 2 = löschen); oberste zuerst. */
            private fun rectHit(x: Float, y: Float): Pair<Int, Int>? {
                if (mode()?.selection != "MANUAL_RECTANGLE" || conv == null) return null
                val r2 = (20 * dens) * (20 * dens)
                fun near(p: FloatArray) = (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) <= r2
                for (i in manualRects.indices.reversed()) {
                    val v = rectView(manualRects[i]) ?: continue
                    if (near(v[3])) return i to 2
                    if (near(v[2])) return i to 1
                    if (inside(v, x, y)) return i to 0
                }
                return null
            }

            private fun dragTo(x: Float, y: Float) {
                val m = mode() ?: return
                val cur = viewToVac(x, y) ?: return
                val st = dragStart ?: return
                val sn = dragSnap ?: return
                val r = if (!dragResize) {
                    val dx = cur[0] - st[0]; val dy = cur[1] - st[1]
                    doubleArrayOf(sn[0] + dx, sn[1] + dy, sn[2] + dx, sn[3] + dy)
                } else {
                    // Größe: die Ecke oben links (Beschriftung) bleibt, die gegenüberliegende folgt dem Finger
                    val cs = corners(sn)
                    val anchor = cs[topLeft(cs.map { vac(it[0], it[1]) ?: floatArrayOf(0f, 0f) })]
                    doubleArrayOf(anchor[0], anchor[1], cur[0], cur[1])
                }
                val a = Xvmc.round(doubleArrayOf(r[0], r[1]), m); val b = Xvmc.round(doubleArrayOf(r[2], r[3]), m)
                if (dragIdx in manualRects.indices) manualRects[dragIdx] = doubleArrayOf(minOf(a[0], b[0]), minOf(a[1], b[1]), maxOf(a[0], b[0]), maxOf(a[1], b[1]))
                invalidate()
            }

            private fun endDrag() {
                if (dragIdx >= 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                dragIdx = -1; delIdx = -1; dragStart = null; dragSnap = null
                invalidate()
            }

            /** Zonen-Griffe zuerst: ziehen/Größe/löschen auch bei gesperrter Karte. true = Berührung gehört der Zone. */
            private fun touchManual(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    val h = rectHit(e.x, e.y) ?: return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (h.second == 2) delIdx = h.first
                    else { dragIdx = h.first; dragResize = h.second == 1; dragStart = viewToVac(e.x, e.y); dragSnap = manualRects[h.first].copyOf(); invalidate() }
                    return true
                }
                if (dragIdx < 0 && delIdx < 0) return false
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> if (dragIdx >= 0 && e.pointerCount == 1) dragTo(e.x, e.y)
                    MotionEvent.ACTION_UP -> {
                        val d = delIdx
                        if (d in manualRects.indices && rectHit(e.x, e.y) == (d to 2)) { manualRects.removeAt(d); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
                        endDrag()
                    }
                    MotionEvent.ACTION_CANCEL -> endDrag()
                }
                return true
            }

            // --- Gesten: Tippen wählt Raum (Symbol vor Umriss), sonst Zoomen/Verschieben, falls nicht gesperrt ---
            private fun hit(x: Float, y: Float): Room? {
                if (conv == null) return null
                rooms.forEach { r -> if (r.icon != null && !r.iconX.isNaN()) vac(r.iconX, r.iconY)?.let { v -> if ((v[0] - x) * (v[0] - x) + (v[1] - y) * (v[1] - y) <= (18 * dens) * (18 * dens)) return r } }
                val rf = RectF(); val region = android.graphics.Region(); val clip = android.graphics.Region(0, 0, max(1, width), max(1, height))
                return rooms.lastOrNull { r -> roomPath(r)?.let { path -> path.computeBounds(rf, true); region.setPath(path, clip); region.contains(x.toInt(), y.toInt()) } ?: false }
            }

            private fun zoomAt(f: Float, fx: Float, fy: Float) {
                val nz = (zoom * f).coerceIn(0.5f, 10f)
                val k = nz / zoom
                tx = fx - (fx - tx) * k; ty = fy - (fy - ty) * k; zoom = nz
                invalidate()
            }

            private var pointers = 0
            private val scaleDet = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: ScaleGestureDetector): Boolean { if (!locked) zoomAt(d.scaleFactor, d.focusX, d.focusY); return true }
            })
            private val gestDet = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    val r = hit(e.x, e.y)
                    if (r != null) tapRoom(r) else if (mode()?.selection == "MANUAL_POINT" && conv != null) setPoint(e.x, e.y)
                    return true
                }
                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                    if (locked || scaleDet.isInProgress) return false
                    if (preset().optBoolean("two_finger_pan") && pointers < 2) return false
                    tx -= dx; ty -= dy; invalidate(); return true
                }
            })

            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (touchManual(e)) return true
                pointers = e.pointerCount
                // gesperrt bzw. two_finger_pan mit einem Finger: Seite darf scrollen (touch-action wie pinch-zoom no-default-pan)
                val own = !locked && (!preset().optBoolean("two_finger_pan") || e.pointerCount >= 2)
                if (own) parent?.requestDisallowInterceptTouchEvent(true)
                scaleDet.onTouchEvent(e)
                gestDet.onTouchEvent(e)
                return true
            }
        }
    }
}
