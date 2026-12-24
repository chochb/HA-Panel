package io.github.chochb.hapanel

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bereichskarte wie hui-area-card (HA 2026.11): display_type picture (Standard) / icon / camera / compact;
 * Bild bzw. großes Symbol oben, darunter Kachelzeile (Bereichssymbol, Name, Sensoren nach sensor_classes),
 * Warnsymbole nach alert_classes (an = Symbol), Funktionen (u. a. area-controls), tap_action/navigation_path.
 * Größe wie getGridOptions: 6 Spalten, 1 + Funktionszeilen + (nicht compact: 2) Reihen.
 */
object AreaCard : CardType {
    override val types = setOf("area")
    override val specs = mapOf("area" to """
        {"keys": ["area", "name", "display_type", "show_camera", "sensor_classes", "alert_classes", "exclude_entities",
                  "navigation_path", "tap_action", "image_tap_action", "features", "features_position", "vertical", "color", "aspect_ratio", "hp"],
         "values": {"display_type": {"allowed": ["picture", "icon", "camera", "compact"]}},
         "partial": {"camera_view": {"en": "Camera shown as still image (no live stream)", "de": "Kamera als Standbild (kein Live-Stream)"}}}
    """.trimIndent())

    private fun displayType(c: JSONObject) = c.optString("display_type").ifEmpty { if (c.optBoolean("show_camera")) "camera" else "picture" }
    /** computeCardFeatureRows: inline steht die erste Funktion in der Zeile, weitere darunter (bis 2 je Zeile). */
    private fun featureRows(c: JSONObject): Int { val n = c.optJSONArray("features")?.length() ?: 0
        return if (inline(c)) (n - 1).coerceAtLeast(0).let { b -> if (b == 0) 0 else Math.ceil(b / minOf(b, 2).toDouble()).toInt() } else n }

    /** vertical gilt nur bei display_type compact (hui-area-card setConfig); dann Funktionen immer unten. */
    private fun vertical(c: JSONObject) = displayType(c) == "compact" && c.optBoolean("vertical")
    private fun inline(c: JSONObject) = !vertical(c) && c.optString("features_position") == "inline"
    private fun featureCount(c: JSONObject) = c.optJSONArray("features")?.length() ?: 0
    private fun rows(c: JSONObject) = 1 + featureRows(c) + (if (vertical(c)) 1 else 0) +
        (if (displayType(c) != "compact") (if (inline(c) && featureCount(c) > 0) 3 else 2) else 0)

    // getGridOptions: inline mit Funktionen 12 Spalten, vertical min 3
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(if (inline(card) && featureCount(card) > 0) 12 else 6, rows(card))
    override fun minSize(card: JSONObject) = SectionGrid.LP(if (inline(card) && featureCount(card) > 0) 12 else if (vertical(card)) 3 else 6, rows(card))

    /** Entitäten des Bereichs (eigener Bereich oder der des Geräts), ohne ausgeblendete und ohne exclude_entities. */
    fun areaEntities(p: Panel, area: String, exclude: Set<String>): List<String> =
        (Registry.entitiesInArea(area) + (p.client?.states?.keys ?: emptySet<String>()).filter { Registry.areaIdOf(it) == area })
            .distinct().filter { !Registry.isHidden(it) && it !in exclude }

    /** Entität abonnieren, falls sie noch nicht im Abo des Dashboards ist (Bereichs-Entitäten stehen nicht in der Konfiguration). */
    fun ensure(p: Panel, id: String, onFirst: () -> Unit) {
        if (p.state(id) == null) p.subscription { c -> c.watch(id) { onFirst() } }
    }

    private val ATTR_SOURCES = mapOf("temperature" to listOf("climate" to "current_temperature"),
        "humidity" to listOf("climate" to "current_humidity", "humidifier" to "current_humidity"))
    private val SUM_CLASSES = setOf("power", "apparent_power", "reactive_power", "energy", "reactive_energy", "current", "gas", "monetary", "volume", "water")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val area = card.optString("area").ifEmpty { return null }
        val type = displayType(card)
        val exclude = card.optJSONArray("exclude_entities").toList().toSet()
        val entry = Registry.areaEntry(area)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx); clipToOutline = true }
        val r = ctx.dpf(Theme.len("var(--ha-card-border-radius, var(--ha-border-radius-lg))") ?: 12f)
        root.outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, r) } }
        // Kopfbereich: Bild, Kamera oder großes Symbol
        val alertsTop = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.space(2), ctx.space(2), ctx.space(2), 0) }
        if (type != "compact") {
            val media = FrameLayout(ctx)
            val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val cam = if (type == "camera") areaEntities(p, area, exclude).firstOrNull { Ha.domain(it) == "camera" } else null
            when (type) {
                "icon" -> media.addView(IconView(ctx, 64, false).apply {
                    set(entry?.optString("icon")?.takeIf { it.isNotEmpty() && it != "null" } ?: "mdi:texture-box", C.DIM, false); gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(MATCH, MATCH))
                "camera" -> {
                    media.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
                    p.bind(cam) { cam?.let { p.state(it)?.attrs?.optString("entity_picture") }?.takeIf { it.isNotEmpty() }?.let { Images.load(it, img, ctx.dpi(400)) } }
                }
                else -> {
                    media.setBackgroundColor(HaUi.alpha(C.TEXT, 0.06f))
                    media.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
                    entry?.optString("picture")?.takeIf { it.isNotEmpty() && it != "null" }?.let { Images.load(it, img, ctx.dpi(400)) }
                        ?: media.addView(IconView(ctx, 48, false).apply { set(entry?.optString("icon")?.takeIf { it.isNotEmpty() && it != "null" } ?: "mdi:texture-box", HaUi.alpha(C.TEXT, 0.3f), false); gravity = Gravity.CENTER },
                            FrameLayout.LayoutParams(MATCH, MATCH))
                }
            }
            media.addView(alertsTop, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START))
            root.addView(media, LinearLayout.LayoutParams(MATCH, 0, 1f))
            // ab 3.4.2b6 (HA frontend #57117): image_tap_action mit Kamera-Entität (display_type camera); more-info ohne Entität und
            // ohne Kamera fällt auf die Kartenaktion zurück statt nichts zu tun
            val imgAct = card.optJSONObject("image_tap_action")?.takeIf { it.optString("action", "none") != "none" }
                ?.takeIf { it.optString("action") != "more-info" || it.optString("entity").isNotEmpty() || cam != null }
            if (imgAct != null || card.has("tap_action") || card.has("navigation_path")) attachActions(media, p,
                if (imgAct != null) JSONObject().put("tap_action", imgAct).apply { cam?.let { put("entity", it) } } else actions(card), if (imgAct != null) cam else null, "none", defHold = "none")
        }
        // Kachelzeile
        val vert = vertical(card)
        // vertical (ha-tile-container): Symbol über Name und Sensoren, mittig, Kachel füllt die Kartenhöhe
        val row = LinearLayout(ctx).apply {
            orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (vert) Gravity.CENTER else Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(56)
            if (vert) setPadding(ctx.space(2), ctx.dpi(10), ctx.space(2), ctx.dpi(10)) else setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
        }
        // --tile-color: color der Karte, sonst --state-icon-color; ha-tile-icon ohne „interactive“ → kein Kreis dahinter
        val color = card.optString("color").takeIf { it.isNotEmpty() }?.let { StateColor.named(it) ?: Theme.parse(it) }
            ?: Theme.parse("var(--state-icon-color)") ?: C.PRIMARY
        val iconBox = FrameLayout(ctx)
        iconBox.addView(IconView(ctx, 24, false).apply {
            set(entry?.optString("icon")?.takeIf { it.isNotEmpty() && it != "null" } ?: "mdi:texture-box", color, false); gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        val badge = IconView(ctx, 10, false).apply { visibility = View.GONE; gravity = Gravity.CENTER; translationX = ctx.dpf(3f); translationY = -ctx.dpf(3f)
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(8f); setColor(Theme.parse("var(--warning-color)") ?: C.WARNING) } }
        iconBox.addView(badge, FrameLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16), Gravity.TOP or Gravity.END))
        iconBox.clipChildren = false; row.clipChildren = false
        row.addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        val name = TextView(ctx).apply {
            text = card.optString("name").ifEmpty { null } ?: Registry.areaName(area) ?: area
            haFont("var(--ha-tile-info-primary-font-size, var(--ha-font-size-m))", 14f); typeface = Theme.typeface(500); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val sensors = TextView(ctx).apply { haFont("var(--ha-tile-info-secondary-font-size, var(--ha-font-size-s))", 12f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        if (vert) { name.gravity = Gravity.CENTER; sensors.gravity = Gravity.CENTER }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; addView(name, LinearLayout.LayoutParams(MATCH, WRAP)); addView(sensors, LinearLayout.LayoutParams(MATCH, WRAP)) }
        if (vert) row.addView(texts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10) })
        else row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
        val bottom = LinearLayout(ctx).apply { orientation = if (inline(card)) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        bottom.addView(row, if (inline(card)) LinearLayout.LayoutParams(0, WRAP, 1f) else LinearLayout.LayoutParams(MATCH, if (vert) 0 else WRAP, if (vert) 1f else 0f))
        attachActions(row, p, actions(card), null, "none", pressTarget = root)
        // Funktionen (area-controls u. a.) mit Bereich als „Entität“ area.<id>
        card.optJSONArray("features")?.let { fs ->
            // inline (ha-tile-container features-inline): rechts in der Kachelzeile, senkrecht mittig, Rand nur rechts
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; if (inline(card)) setPadding(0, 0, ctx.dpi(10), 0) else setPadding(ctx.dpi(12), 0, ctx.dpi(12), ctx.dpi(12)) }
            for (i in 0 until fs.length()) {
                val f = fs.optJSONObject(i) ?: continue
                // ab 3.3.7b3 (#73): Spook-Aktionsknöpfe auch hier (ohne Karten-Entität)
                val fv = (when (f.optString("type")) {
                    "area-controls" -> AreaControlsFeature.build(f, area, exclude, p, inline(card), card.optJSONObject("hp")?.optJSONObject("controls"))
                    SpookActionButtonsFeature.TYPE -> SpookActionButtonsFeature.create(FeatureCtx(f, "", p, null, null))
                    else -> null
                }) ?: continue
                col.addView(fv, LinearLayout.LayoutParams(MATCH, ctx.dpi(42)).apply { if (col.childCount > 0) topMargin = ctx.dpi(12) })
            }
            if (col.childCount > 0) bottom.addView(col, if (inline(card)) LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_VERTICAL } else LinearLayout.LayoutParams(MATCH, WRAP))
        }
        // compact: Kachelzeile füllt die Karte (Inhalt senkrecht mittig wie ha-tile-container)
        val fill = vert || type == "compact"
        if (fill && !vert) bottom.gravity = Gravity.CENTER_VERTICAL
        root.addView(bottom, LinearLayout.LayoutParams(MATCH, if (fill) 0 else WRAP, if (fill) 1f else 0f))

        // Sensoren und Warnungen – über alle Entitäten des Bereichs (wie HA _computeSensorsDisplay/_computeActiveAlertStates)
        val sensorClasses = card.optJSONArray("sensor_classes").toList()
        val alertClasses = card.optJSONArray("alert_classes").toList()
        val ents = areaEntities(p, area, exclude)
        val watch = ents.filter { Ha.domain(it) in setOf("sensor", "binary_sensor", "climate", "humidifier") }
        val update = {
            // wie hui-area-card _computeSensorsDisplay (HA 2026.12): Bereichsfühler (temperature/humidity_entity_id) mit
            // formatEntityState, sonst Sensoren gleicher Einheit im Bereich (+ Klima-/Befeuchter-Attribute von Geräten ohne
            // eigenen Sensor), Summe bei Leistung/Energie …, sonst Median; höchstens eine Nachkommastelle
            val parts = ArrayList<String>()
            for (cls in sensorClasses) {
                val fixed = entry?.optString("${cls}_entity_id")?.takeIf { cls in setOf("temperature", "humidity") && it.isNotEmpty() && it != "null" }
                if (fixed != null) {
                    val st = p.state(fixed)
                    if (st != null && st.state != "unavailable" && st.state != "unknown") parts += Ha.stateText(fixed, st)
                    continue
                }
                val vals = ArrayList<Double>(); var uom: String? = null; val devs = HashSet<String>()
                for (e in ents) {
                    if (Ha.domain(e) != "sensor" || Registry.categoryOf(e) != null) continue
                    val st = p.state(e) ?: continue
                    if (st.attrs.optString("device_class") != cls) continue
                    val v = st.state.toDoubleOrNull() ?: continue
                    val u = st.attrs.optString("unit_of_measurement")
                    if (uom == null) uom = u
                    if (u == uom) { vals += v; Registry.deviceOf(e)?.let { devs += it } }
                }
                ATTR_SOURCES[cls]?.let { srcs ->
                    for (e in ents) {
                        val src = srcs.firstOrNull { it.first == Ha.domain(e) } ?: continue
                        if (Registry.categoryOf(e) != null) continue
                        if (Registry.deviceOf(e)?.let { it in devs } == true) continue
                        val v = p.state(e)?.attrs?.opt(src.second)?.toString()?.toDoubleOrNull() ?: continue
                        if (uom == null) uom = if (cls == "humidity") "%" else if (cls == "temperature") "°C" else ""
                        vals += v
                    }
                }
                if (vals.isEmpty()) continue
                val v = if (cls in SUM_CLASSES) vals.sum() else vals.sorted().let { l -> if (l.size % 2 == 0) (l[l.size / 2] + l[l.size / 2 - 1]) / 2 else l[l.size / 2] }
                val num = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = 1; minimumFractionDigits = 0 }.format(v)
                val u = uom.orEmpty()
                parts += when {
                    u.isEmpty() -> num
                    u == "°" -> num + u
                    u == "%" -> if (I18n.locale.language in setOf("cs", "de", "fi", "fr", "sk", "sv")) "$num\u00A0%" else "$num%"
                    else -> "$num\u00A0$u"
                }
            }
            sensors.text = parts.joinToString(" · ")
            sensors.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
            // Warnungen: je Klasse die erste eingeschaltete
            val alerts = alertClasses.mapNotNull { cls -> ents.firstOrNull { Ha.domain(it) == "binary_sensor" && p.state(it)?.state == "on" && p.state(it)?.attrs?.optString("device_class") == cls } }
            if (type == "compact") {
                badge.visibility = if (alerts.isEmpty()) View.GONE else View.VISIBLE
                alerts.firstOrNull()?.let { badge.set(Icons.forEntity(it, p.state(it)), Color.WHITE, false) }
            } else {
                alertsTop.removeAllViews()
                for (a in alerts) alertsTop.addView(IconView(ctx, 20, false).apply {
                    set(Icons.forEntity(a, p.state(a)), C.TEXT, false); gravity = Gravity.CENTER
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(HaUi.alpha(C.TILE, 0.8f)) }
                }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { marginEnd = ctx.space(2) })
            }
        }
        // Bereichsfühler aus dem Bereich (temperature_entity_id …) zählen mit, auch wenn sie woanders zugeordnet sind
        val fixedIds = sensorClasses.mapNotNull { cls -> entry?.optString("${cls}_entity_id")?.takeIf { it.isNotEmpty() && it != "null" } }
        val hpIds = card.optJSONObject("hp")?.optJSONArray("entities")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            .filter { Ha.domain(it) in setOf("sensor", "binary_sensor", "climate", "humidifier") }
        val all = (if (hpIds.isNotEmpty()) hpIds + fixedIds else watch + fixedIds).distinct()
        val refresh = { root.post { update() } }
        for (w in all) ensure(p, w) { refresh() }
        if (all.isEmpty()) update() else for (w in all) p.bind(w) { update() }
        return root
    }

    /** tap_action bzw. navigation_path (HA: navigation_path ohne tap_action → navigate). */
    private fun actions(card: JSONObject): JSONObject = JSONObject().apply {
        card.optJSONObject("tap_action")?.let { put("tap_action", it) }
            ?: card.optString("navigation_path").takeIf { it.isNotEmpty() }?.let { put("tap_action", JSONObject().put("action", "navigate").put("navigation_path", it)) }
        card.optJSONObject("hold_action")?.let { put("hold_action", it) }
    }
}

/**
 * hui-area-controls-card-feature: Schalttasten je Domäne im Bereich (light, fan, switch, cover-<Geräteklasse>) bzw. je
 * Entität (controls); ohne controls die ersten vier Domänen mit Entitäten. Aktiv = mind. eine an → Fläche/Symbol in der
 * Zustandsfarbe; Tippen schaltet alle aus bzw. ein (Abdeckungen zu/auf). Nur Entitäten ohne entity_category.
 */
object AreaControlsFeature : FeatureType {
    override val types = setOf("area-controls")
    override val specs = mapOf("area-controls" to """["controls"]""")
    override fun create(c: FeatureCtx): View? = null   // nur in der Bereichskarte (AreaCard)

    private val DOMAINS = listOf("light", "fan", "switch", "cover-blind", "cover-curtain", "cover-damper", "cover-awning", "cover-door",
        "cover-garage", "cover-gate", "cover-shade", "cover-shutter", "cover-window")
    private val COVER_ICON = mapOf(
        "blind" to ("mdi:blinds-horizontal" to "mdi:blinds-horizontal-closed"), "curtain" to ("mdi:curtains" to "mdi:curtains-closed"),
        "damper" to ("mdi:circle" to "mdi:circle-slice-8"), "awning" to ("mdi:awning" to "mdi:awning-outline"),
        "door" to ("mdi:door-open" to "mdi:door-closed"), "garage" to ("mdi:garage-open" to "mdi:garage"),
        "gate" to ("mdi:gate-open" to "mdi:gate"), "shade" to ("mdi:roller-shade" to "mdi:roller-shade-closed"),
        "shutter" to ("mdi:window-shutter-open" to "mdi:window-shutter"), "window" to ("mdi:window-open-variant" to "mdi:window-closed-variant"))

    private fun icon(ctl: String, on: Boolean): String = when {
        ctl == "light" -> if (on) "mdi:lightbulb" else "mdi:lightbulb-off"
        ctl == "fan" -> if (on) "mdi:fan" else "mdi:fan-off"
        ctl == "switch" -> if (on) "mdi:toggle-switch-variant" else "mdi:toggle-switch-variant-off"
        else -> COVER_ICON[ctl.removePrefix("cover-")]?.let { if (on) it.first else it.second } ?: "mdi:window-shutter"
    }

    fun build(f: JSONObject, area: String, exclude: Set<String>, p: Panel, inline: Boolean, hpControls: JSONObject? = null): View? {
        val ctx = p.act
        val ents = AreaCard.areaEntities(p, area, exclude).filter { Registry.categoryOf(it) == null }
        // automatische Dashboards: Mitglieder je Steuerung rechnet die Integration (Geräteklasse der Abdeckungen ohne Abo bekannt)
        fun members(ctl: String): List<String> = hpControls?.optJSONArray(ctl)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it !in exclude } } ?: ents.filter { e ->
            if (ctl.startsWith("cover-")) Ha.domain(e) == "cover" && p.state(e)?.attrs?.optString("device_class") == ctl.removePrefix("cover-")
            else Ha.domain(e) == ctl
        }
        val cfg = f.optJSONArray("controls")
        val controls: List<Pair<String, List<String>>> = if (cfg != null) (0 until cfg.length()).mapNotNull { i ->
            val o = cfg.opt(i)
            when {
                o is JSONObject && o.has("entity_id") -> o.optString("entity_id").let { "entity" to listOf(it) }
                o is String && o in DOMAINS -> o to members(o)
                o is String -> "entity" to listOf(o)
                else -> null
            }
        }.filter { it.second.isNotEmpty() && it.second.all { e -> e !in exclude } }
        else DOMAINS.map { it to members(it) }.filter { it.second.isNotEmpty() }.take(4)
        if (controls.isEmpty()) return null
        val buttons = controls.map { (ctl, ids) ->
            val b = HaUi.button(ctx, "mdi:circle") {
                val on = ids.any { Ha.isActive(p.state(it)) }
                val d = Ha.domain(ids.first())
                val svc = if (d == "cover") (if (on) "cover.close_cover" else "cover.open_cover") else if (ctl == "entity") "$d.toggle" else (if (on) "$d.turn_off" else "$d.turn_on")
                p.call(svc, JSONObject().put("entity_id", JSONArray(ids)))
            }
            val paint = {
                val on = ids.any { Ha.isActive(p.state(it)) }
                val first = ids.first()
                val col = Ha.activeColor(Ha.domain(first), p.state(ids.firstOrNull { Ha.isActive(p.state(it)) } ?: first))
                b.text = Mdi.glyph(if (ctl == "entity") Icons.forEntity(first, p.state(first)) else icon(ctl, on))
                b.setTextColor(if (on) col else C.TEXT)
                b.background = HaUi.pressable(ctx, if (on) col else HaUi.BUTTON, if (on) 0.2f else HaUi.BUTTON_A)
            }
            for (id in ids) { AreaCard.ensure(p, id) { b.post { paint() } }; p.bind(id) { paint() } }
            b
        }
        val g = HaUi.group(ctx, buttons)
        if (inline) for (i in 0 until g.childCount) (g.getChildAt(i).layoutParams as LinearLayout.LayoutParams).apply { width = ctx.dpi(48); weight = 0f }
        return g
    }
}
