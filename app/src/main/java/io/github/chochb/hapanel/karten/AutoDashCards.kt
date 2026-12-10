package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Eigene Karten automatischer Dashboards (ab 2.35, Integration ab 1.4.0).
 *
 * Die Integration führt den Code der Strategie aus und legt in `hp` ab, was die Karte selbst berechnen würde:
 * berücksichtigte Entitäten, fertige Kachel-/Überschrift-Konfigurationen und Texte in der Benutzersprache.
 * Die App wendet darauf nur noch die Live-Zustände an und baut daraus Standardkarten. Ohne `hp`
 * (ältere Integration) bleibt der Platzhalter.
 */
object AutoDash {
    /** Platzhalter der Integration für „die gerade passenden Entitäten“ (cards.js). */
    const val PH = "__HP__"

    fun ids(hp: JSONObject): List<String> = hp.optJSONArray("entities")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()

    /** Kopie von o, in der PH-Listen durch ids ersetzt und Bedingungen mit entity=PH je Entität vervielfacht sind. */
    fun expand(o: Any?, ids: List<String>): Any? = when (o) {
        is JSONObject -> JSONObject().also { n -> for (k in o.keys()) n.put(k, expand(o.get(k), ids)) }
        is JSONArray -> JSONArray().also { n ->
            for (i in 0 until o.length()) {
                val v = o.get(i)
                when {
                    v == PH -> ids.forEach { n.put(it) }
                    v is JSONObject && v.optString("entity") == PH -> ids.forEach { id -> n.put((expand(v, ids) as JSONObject).put("entity", id)) }
                    else -> n.put(expand(v, ids))
                }
            }
        }
        else -> o
    }

    /** Überschrift mit Anzahl: der Text der Integration endet auf „(1)“. */
    fun heading(hp: JSONObject, ids: List<String>): JSONObject? {
        val h = hp.optJSONObject("heading") ?: return null
        val n = expand(h, ids) as JSONObject
        n.optString("heading").takeIf { it.endsWith("(1)") }?.let { n.put("heading", it.dropLast(3) + "(${ids.size})") }
        return n
    }

    fun unavailable(s: String?) = s == null || s == "unavailable" || s == "unknown"

    /** simon42: hide_unavailable_entities der Strategie (Karte oder eingebettete Strategie-Konfiguration). */
    fun hideUnavailable(card: JSONObject): Boolean =
        card.optBoolean("hide_unavailable_entities", card.optJSONObject("config")?.optBoolean("hide_unavailable_entities", false) ?: false)

    /** Neueste Änderung zuerst (simon42 _sortByLastChanged). */
    fun byLastChanged(p: Panel, ids: List<String>): List<String> = ids.sortedByDescending { p.state(it)?.lc ?: 0.0 }

    fun gridColumns(p: Panel): Int = maxOf(1, p.screenWidthDp / 300)

    /** Überschrift + Kachelraster; leer = Karte ausgeblendet (wie :host([hidden])). */
    fun groupView(card: JSONObject, p: Panel, relevant: (String) -> Boolean): View? {
        val hp = card.optJSONObject("hp") ?: return null
        val all = ids(hp)
        val tiles = hp.optJSONObject("tiles") ?: JSONObject()
        val box = FrameLayout(p.act)
        var shown: List<String>? = null
        fun rebuild() {
            val now = byLastChanged(p, all.filter(relevant))
            if (now == shown) return
            shown = now
            box.removeAllViews()
            box.visibility = if (now.isEmpty()) View.GONE else View.VISIBLE
            if (now.isEmpty()) return
            val col = LinearLayout(p.act).apply { orientation = LinearLayout.VERTICAL }
            heading(hp, now)?.let { h -> Cards.create(h, p)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) } }
            val grid = JSONObject().put("type", "grid").put("square", false).put("columns", gridColumns(p))
                .put("cards", JSONArray().apply { now.forEach { id -> put(tiles.optJSONObject(id) ?: JSONObject().put("type", "tile").put("entity", id)) } })
            Cards.create(grid, p)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = p.act.dpi(8) }) }
            box.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        for (id in all) p.bind(id) { box.post { rebuild() } }
        rebuild()
        return box
    }
}

/** simon42: Lichter-Gruppe (an / aus / alle). */
object Simon42LightsGroupCard : CardType {
    override val types = setOf("custom:simon42-lights-group-card")
    override val specs = mapOf("custom:simon42-lights-group-card" to """{"keys": ["hp", "config", "entities", "group_type", "group_by_floors", "group_by_areas", "nested_groups", "hidden_areas", "sort_by", "heading_label", "heading_icon", "area", "default_expanded", "hide_unavailable_entities", "grid_options", "visibility"]}""")
    override fun create(card: JSONObject, p: Panel): View? {
        val type = card.optString("group_type", "on")
        val hide = AutoDash.hideUnavailable(card)
        return AutoDash.groupView(card, p) { id ->
            val s = p.state(id)?.state
            when {
                type == "all" -> true
                hide && AutoDash.unavailable(s) -> false
                else -> s == type
            }
        }
    }
}

/** simon42: Rollo-Gruppe (offen / geschlossen / teilweise offen), Regeln wie isCoverRelevantForGroup. */
object Simon42CoversGroupCard : CardType {
    override val types = setOf("custom:simon42-covers-group-card")
    override val specs = mapOf("custom:simon42-covers-group-card" to """{"keys": ["hp", "config", "group_type", "show_partially_open", "group_by_floors", "group_by_areas", "device_classes", "hidden_areas", "heading_open", "heading_closed", "heading_partial", "batch_open_text", "batch_close_text", "icon_open", "icon_closed", "icon_partial", "area", "entities", "hide_unavailable_entities", "grid_options", "visibility"]}""")
    private val KNOWN = setOf("open", "opening", "closing", "closed")

    fun relevant(state: String, position: Double?, groupType: String, partial: Boolean): Boolean {
        val moving = state == "opening" || state == "closing"
        if (groupType == "partially_open") {
            if (state != "open" && !moving) return false
            val pos = position ?: return false
            return (pos > 0 && pos < 100) || (state == "opening" && pos == 0.0) || (state == "closing" && pos == 100.0)
        }
        if (groupType == "open") {
            // unbekannte Zustände (Rollos ohne Rückmeldung) zählen als offen
            val indeterminate = state != "unavailable" && state !in KNOWN
            if (state != "open" && state != "opening" && !indeterminate) return false
            if (!partial) return true
            return position == null || position >= 100
        }
        if (state == "closed") return true
        if (state != "closing") return false
        return !(partial && position != null && position > 0)
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val type = card.optString("group_type", "open")
        val partial = card.optBoolean("show_partially_open", false)
        val hide = AutoDash.hideUnavailable(card)
        return AutoDash.groupView(card, p) { id ->
            val st = p.state(id) ?: return@groupView false
            if (hide && AutoDash.unavailable(st.state)) return@groupView false
            val pos = st.attrs.opt("current_position") as? Number
            relevant(st.state, pos?.toDouble(), type, partial)
        }
    }
}

/**
 * simon42 (ab Strategie 1.5.1, #577): Klima-Gruppe (heizen / kühlen / Leerlauf / aus). hp.cards = Kacheln aller Thermostate,
 * bei group_by_areas mit Bereichs-Überschriften davor; die App behält live die Thermostate dieser Gruppe
 * (getClimateGroup) und lässt Bereichs-Überschriften ohne Kachel weg. Reihenfolge wie die Strategie, nicht nach Änderung.
 */
object Simon42ClimateGroupCard : CardType {
    override val types = setOf("custom:simon42-climate-group-card")
    override val specs = mapOf("custom:simon42-climate-group-card" to """{"keys": ["hp", "config", "group_type", "group_by_areas", "hidden_areas", "grid_options", "visibility"]}""")

    /** simon42 getClimateGroup: hvac_action entscheidet, ohne Aktion der Modus (heat/cool). */
    fun group(state: String?, action: String?): String = when {
        state == null || state == "off" || state == "unavailable" || state == "unknown" -> "off"
        action == "heating" || (action.isNullOrEmpty() && state == "heat") -> "heating"
        action == "cooling" || (action.isNullOrEmpty() && state == "cool") -> "cooling"
        else -> "idle"
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val hp = card.optJSONObject("hp") ?: return null
        val type = card.optString("group_type", "heating")
        val all = AutoDash.ids(hp)
        val cards = hp.optJSONArray("cards") ?: JSONArray()
        val box = FrameLayout(p.act)
        var shown: List<String>? = null
        fun member(id: String): Boolean {
            val st = p.state(id) ?: return type == "off"
            return group(st.state, st.attrs.opt("hvac_action") as? String) == type
        }
        fun rebuild() {
            val now = all.filter(::member)
            if (now == shown) return
            shown = now
            box.removeAllViews()
            box.visibility = if (now.isEmpty()) View.GONE else View.VISIBLE
            if (now.isEmpty()) return
            val keep = now.toSet()
            val col = LinearLayout(p.act).apply { orientation = LinearLayout.VERTICAL }
            AutoDash.heading(hp, now)?.let { h -> Cards.create(h, p)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) } }
            // Blöcke: Bereichs-Überschrift (optional) + Kacheln bis zur nächsten Überschrift
            var head: JSONObject? = null
            var tiles = JSONArray()
            fun flush() {
                if (tiles.length() == 0) return
                head?.let { h -> Cards.create(h, p)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = p.act.dpi(8) }) } }
                // wie HA: Kachel in der Abschnittsspalte = 6 von 12 Rasterspalten → 2 nebeneinander
                val grid = JSONObject().put("type", "grid").put("square", false).put("columns", 2).put("cards", tiles)
                Cards.create(grid, p)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = p.act.dpi(8) }) }
                tiles = JSONArray()
            }
            for (i in 0 until cards.length()) {
                val c = cards.optJSONObject(i) ?: continue
                if (c.optString("type") == "heading") { flush(); head = c; continue }
                if (c.optString("entity") in keep) tiles.put(c)
            }
            flush()
            box.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        for (id in all) p.bind(id) { box.post { rebuild() } }
        rebuild()
        return box
    }
}

/** simon42: Zusammenfassung (Lichter, Rollos, Sicherheit, Batterien, Klima): Symbol + Text, Tippen öffnet die Ansicht. */
object Simon42SummaryCard : CardType {
    override val types = setOf("custom:simon42-summary-card")
    override val specs = mapOf("custom:simon42-summary-card" to """{"keys": ["hp", "summary_type", "areas_options", "hidden_areas", "battery_critical_threshold", "hide_unavailable_entities", "config", "grid_options", "visibility"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(3, 0)

    fun count(card: JSONObject, p: Panel, ids: List<String>): Int {
        val hide = AutoDash.hideUnavailable(card)
        fun avail(id: String) = !hide || !AutoDash.unavailable(p.state(id)?.state)
        return when (card.optString("summary_type")) {
            "lights" -> ids.count { avail(it) && p.state(it)?.state == "on" }
            "covers" -> ids.count { id ->
                val s = p.state(id)?.state
                avail(id) && s != null && (s == "open" || s == "opening" || (s != "unavailable" && s !in setOf("closed", "closing")))
            }
            "security" -> ids.count { id ->
                val s = p.state(id)?.state ?: return@count false
                avail(id) && when (id.substringBefore('.')) {
                    "lock" -> s == "unlocked"; "cover" -> s == "open"; "binary_sensor" -> s == "on"; else -> false
                }
            }
            "batteries" -> {
                val crit = card.optDouble("battery_critical_threshold", 20.0)
                ids.count { id ->
                    val st = p.state(id) ?: return@count false
                    if (id.startsWith("binary_sensor.")) return@count st.state == "on"
                    val unit = st.attrs.optString("unit_of_measurement")
                    if (unit.isNotEmpty() && unit != "%") return@count false
                    if (AutoDash.unavailable(st.state)) return@count !card.optBoolean("hide_unavailable_entities", false)
                    (st.state.toDoubleOrNull() ?: return@count false) < crit
                }
            }
            "climate" -> ids.count { id ->
                val st = p.state(id) ?: return@count false
                val a = st.attrs.optString("hvac_action")
                avail(id) && st.state != "off" && !AutoDash.unavailable(st.state) && a != "idle" && a != "off"
            }
            // Wartung: Updates verfügbar
            else -> ids.count { id -> id.startsWith("update.") && p.state(id)?.state == "on" }
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val hp = card.optJSONObject("hp") ?: return null
        val disp = hp.optJSONArray("display") ?: return null
        val ids = AutoDash.ids(hp)
        val ctx = p.act
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = cardBg(ctx); setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12))
        }
        val icon = IconView(ctx, 28, false)
        val label = TextView(ctx).apply {
            textSize = 13f; setTextColor(C.TEXT); gravity = Gravity.CENTER; maxLines = 2
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        col.addView(icon, LinearLayout.LayoutParams(WRAP, WRAP))
        col.addView(label, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dpi(8) })
        var path = ""
        fun update() {
            val n = count(card, p, ids)
            val d = disp.optJSONObject(minOf(n, 2)) ?: return
            // Text der Integration für 2 („2 Lichter an“): Zahl ersetzen
            label.text = if (n >= 2) d.optString("name").replaceFirst(Regex("^2(?=\\D)"), n.toString()) else d.optString("name")
            val c = d.optString("color")
            icon.set(d.optString("icon"), if (c == "grey") (StateColor.named("disabled") ?: C.DIM) else (StateColor.named(c) ?: C.TEXT), false)
            path = d.optString("path")
        }
        for (id in ids) p.bind(id) { col.post { update() } }
        update()
        col.setOnClickListener { if (path.isNotEmpty()) p.run(JSONObject().put("action", "navigate").put("navigation_path", path), null, "none") }
        return col
    }
}
