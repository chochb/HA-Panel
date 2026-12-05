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
                  "navigation_path", "tap_action", "image_tap_action", "features", "features_position", "vertical", "color", "aspect_ratio"],
         "values": {"display_type": {"allowed": ["picture", "icon", "camera", "compact"]}},
         "partial": {"camera_view": {"en": "Camera shown as still image (no live stream)", "de": "Kamera als Standbild (kein Live-Stream)"}}}
    """.trimIndent())

    private fun displayType(c: JSONObject) = c.optString("display_type").ifEmpty { if (c.optBoolean("show_camera")) "camera" else "picture" }
    private fun featureRows(c: JSONObject) = c.optJSONArray("features")?.length() ?: 0

    /** vertical gilt nur bei display_type compact (hui-area-card setConfig); dann Funktionen immer unten. */
    private fun vertical(c: JSONObject) = displayType(c) == "compact" && c.optBoolean("vertical")
    private fun inline(c: JSONObject) = !vertical(c) && c.optString("features_position") == "inline"
    private fun rows(c: JSONObject) = 1 + featureRows(c) + (if (vertical(c)) 1 else 0) +
        (if (displayType(c) != "compact") (if (inline(c) && featureRows(c) > 0) 3 else 2) else 0)

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(if (inline(card) && featureRows(card) > 0) 12 else 6, rows(card))
    override fun minSize(card: JSONObject) = SectionGrid.LP(if (vertical(card)) 3 else if (inline(card) && featureRows(card) > 0) 12 else 6, rows(card))

    /** Entitäten des Bereichs (eigener Bereich oder der des Geräts), ohne ausgeblendete und ohne exclude_entities. */
    fun areaEntities(p: Panel, area: String, exclude: Set<String>): List<String> =
        (Registry.entitiesInArea(area) + (p.client?.states?.keys ?: emptySet<String>()).filter { Registry.areaIdOf(it) == area })
            .distinct().filter { !Registry.isHidden(it) && it !in exclude }

    /** Entität abonnieren, falls sie noch nicht im Abo des Dashboards ist (Bereichs-Entitäten stehen nicht in der Konfiguration). */
    fun ensure(p: Panel, id: String, onFirst: () -> Unit) {
        if (p.state(id) == null) p.subscription { c -> c.watch(id) { onFirst() } }
    }

    private val SENSOR_UNIT_CLIMATE = mapOf("temperature" to "current_temperature", "humidity" to "current_humidity")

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
            when (type) {
                "icon" -> media.addView(IconView(ctx, 64, false).apply {
                    set(entry?.optString("icon")?.takeIf { it.isNotEmpty() && it != "null" } ?: "mdi:texture-box", C.DIM, false); gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(MATCH, MATCH))
                "camera" -> {
                    media.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
                    val cam = areaEntities(p, area, exclude).firstOrNull { Ha.domain(it) == "camera" }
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
            val imgAct = card.optJSONObject("image_tap_action")
            if (imgAct != null || card.has("tap_action") || card.has("navigation_path")) attachActions(media, p, if (imgAct != null) JSONObject().put("tap_action", imgAct) else actions(card), null, "none")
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
        attachActions(row, p, actions(card), null, "none")
        // Funktionen (area-controls u. a.) mit Bereich als „Entität“ area.<id>
        card.optJSONArray("features")?.let { fs ->
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), ctx.dpi(12)) }
            for (i in 0 until fs.length()) {
                val f = fs.optJSONObject(i) ?: continue
                val fv = (if (f.optString("type") == "area-controls") AreaControlsFeature.build(f, area, exclude, p, inline(card)) else null) ?: continue
                col.addView(fv, LinearLayout.LayoutParams(MATCH, ctx.dpi(42)).apply { if (col.childCount > 0) topMargin = ctx.dpi(12) })
            }
            if (col.childCount > 0) bottom.addView(col, if (inline(card)) LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_VERTICAL } else LinearLayout.LayoutParams(MATCH, WRAP))
        }
        root.addView(bottom, LinearLayout.LayoutParams(MATCH, if (vert) 0 else WRAP, if (vert) 1f else 0f))

        // Sensoren und Warnungen – über alle Entitäten des Bereichs (wie HA _computeSensorsDisplay/_computeActiveAlertStates)
        val sensorClasses = card.optJSONArray("sensor_classes").toList()
        val alertClasses = card.optJSONArray("alert_classes").toList()
        val ents = areaEntities(p, area, exclude)
        val watch = ents.filter { Ha.domain(it) in setOf("sensor", "binary_sensor", "climate", "humidifier") }
        val update = {
            // Sensoren: Bereichsfühler (temperature_entity_id/humidity_entity_id) zuerst, sonst Mittel gleicher Einheit
            val parts = ArrayList<String>()
            for (cls in sensorClasses) {
                val fixed = entry?.optString("${cls}_entity_id")?.takeIf { it.isNotEmpty() && it != "null" }
                val ids = if (fixed != null) listOf(fixed) else ents.filter { Ha.domain(it) == "sensor" && p.state(it)?.attrs?.optString("device_class") == cls && Registry.categoryOf(it) == null }
                val vals = ids.mapNotNull { e -> p.state(e)?.let { s -> s.state.toDoubleOrNull()?.let { it to s.attrs.optString("unit_of_measurement") } } }
                if (vals.isNotEmpty()) {
                    val unit = vals.first().second
                    val same = vals.filter { it.second == unit }
                    val avg = same.sumOf { it.first } / same.size
                    val dp = if (fixed != null) Registry.precision(fixed) ?: 1 else 1
                    parts += String.format(I18n.locale, "%.${dp}f", avg).let { if (dp > 0) it.trimEnd('0').trimEnd(',', '.') else it } + if (unit.isNotEmpty()) " $unit" else ""
                } else SENSOR_UNIT_CLIMATE[cls]?.let { attr ->
                    ents.firstOrNull { Ha.domain(it) in setOf("climate", "humidifier") && p.state(it)?.attrs?.has(attr) == true }?.let { e ->
                        p.state(e)?.attrs?.optDouble(attr)?.let { v -> parts += String.format(I18n.locale, "%.1f", v).trimEnd('0').trimEnd(',', '.') + if (cls == "temperature") " °C" else " %" }
                    }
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
        val all = (watch + fixedIds).distinct()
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
        "damper" to ("mdi:circle" to "mdi:circle-slice-8"), "awning" to ("mdi:awning-outline" to "mdi:awning-outline"),
        "door" to ("mdi:door-open" to "mdi:door-closed"), "garage" to ("mdi:garage-open" to "mdi:garage"),
        "gate" to ("mdi:gate-open" to "mdi:gate"), "shade" to ("mdi:roller-shade" to "mdi:roller-shade-closed"),
        "shutter" to ("mdi:window-shutter-open" to "mdi:window-shutter"), "window" to ("mdi:window-open" to "mdi:window-closed"))

    private fun icon(ctl: String, on: Boolean): String = when {
        ctl == "light" -> if (on) "mdi:lightbulb" else "mdi:lightbulb-off"
        ctl == "fan" -> if (on) "mdi:fan" else "mdi:fan-off"
        ctl == "switch" -> if (on) "mdi:toggle-switch-variant" else "mdi:toggle-switch-variant-off"
        else -> COVER_ICON[ctl.removePrefix("cover-")]?.let { if (on) it.first else it.second } ?: "mdi:window-shutter"
    }

    fun build(f: JSONObject, area: String, exclude: Set<String>, p: Panel, inline: Boolean): View? {
        val ctx = p.act
        val ents = AreaCard.areaEntities(p, area, exclude).filter { Registry.categoryOf(it) == null }
        fun members(ctl: String): List<String> = ents.filter { e ->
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
