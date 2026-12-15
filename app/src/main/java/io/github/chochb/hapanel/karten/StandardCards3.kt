package io.github.chochb.hapanel

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Kachelform (ha-tile-container) für Karten ohne eigene Entität: Symbolkreis 36, Haupt- und Nebentext. */
class MiniTile(p: Panel, vertical: Boolean, withBg: Boolean) {
    val ctx = p.act
    /** ha-tile-icon ohne Fläche (repairs/updates in HA ohne Kreis hinter dem Symbol) */
    var iconFill = true
    val iconBg = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
    val icon = IconView(ctx, 36, false).apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f); background = iconBg }
    val primary = TextView(ctx).apply {
        haFont("var(--ha-tile-info-primary-font-size, var(--ha-font-size-m))", 14f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        typeface = Theme.typeface(Theme.fw("var(--ha-tile-info-primary-font-weight, var(--ha-font-weight-medium))", 500)); letterSpacing = 0.1f / 14f
        includeFontPadding = false; haLine("var(--ha-tile-info-primary-line-height, var(--ha-line-height-normal))")
        gravity = if (vertical) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
    }
    val secondary = TextView(ctx).apply {
        haFont("var(--ha-tile-info-secondary-font-size, var(--ha-font-size-s))", 12f, "var(--ha-tile-info-secondary-font-weight, var(--ha-font-weight-normal))"); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        letterSpacing = 0.4f / 12f; includeFontPadding = false; haLine("var(--ha-tile-info-secondary-line-height, var(--ha-line-height-condensed))")
        gravity = if (vertical) Gravity.CENTER else Gravity.START
    }
    val root = LinearLayout(ctx).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
        minimumHeight = ctx.dpi(56)
        if (vertical) setPadding(ctx.space(2), ctx.dpi(10), ctx.space(2), ctx.dpi(10)) else setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
        if (withBg) this.background = cardBg(ctx)
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            addView(primary, LinearLayout.LayoutParams(MATCH, WRAP)); addView(secondary, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        addView(icon, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        if (vertical) addView(texts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(10) })
        else addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(10) })
    }

    fun set(iconName: String, color: Int, prim: String, sec: String?) {
        icon.set(iconName, color, false); iconBg.setColor(if (iconFill) HaUi.alpha(color, 0.2f) else android.graphics.Color.TRANSPARENT)
        primary.text = prim; secondary.text = sec.orEmpty(); secondary.visibility = if (sec.isNullOrEmpty()) View.GONE else View.VISIBLE
    }
}

private fun tileGrid(card: JSONObject) = if (card.optBoolean("vertical")) SectionGrid.LP(6, 2) else SectionGrid.LP(6, 1)
private fun de(deText: String, en: String) = if (I18n.de) deText else en

/** toggle-group wie hui-toggle-group-card: Ein-/Aus-Schalter für mehrere Entitäten, ohne Kartenfläche. */
object ToggleGroupCardType : CardType {
    override val types = setOf("toggle-group")
    override val specs = mapOf("toggle-group" to """{"keys": ["entities", "title", "color", "vertical"]}""")
    override fun defaultSize(card: JSONObject) = tileGrid(card)

    override fun create(card: JSONObject, p: Panel): View? {
        val arr = card.optJSONArray("entities") ?: return null
        val ids = (0 until arr.length()).map { arr.opt(it).let { o -> if (o is JSONObject) o.optString("entity") else o.toString() } }
        if (ids.isEmpty()) return null
        val t = MiniTile(p, card.optBoolean("vertical"), false)
        val title = card.optString("title").ifEmpty { null }
        fun update() {
            val on = ids.filter { StateColor.isActive(it, p.state(it)) }
            val label = when (on.size) {
                0 -> I18n.s(R.string.txt_all_off); ids.size -> I18n.s(R.string.txt_all_on)
                else -> I18n.s(R.string.n_of_m_on, on.size, ids.size)
            }
            val col = if (on.isEmpty()) StateColor.INACTIVE else card.optString("color").ifEmpty { null }?.let { StateColor.named(it) ?: Theme.parse(it) }
                ?: StateColor.stateColor(on[0], p.state(on[0])) ?: C.PRIMARY
            t.set("mdi:power", col, title ?: label, if (title != null) label else null)
        }
        for (id in ids) p.bind(id) { update() }
        update()
        t.icon.isClickable = true
        t.icon.setOnClickListener {
            val anyOn = ids.any { StateColor.isActive(it, p.state(it)) }
            val d = Ha.domain(ids[0])
            val svc = when (d) { "lock" -> if (anyOn) "lock" else "unlock"; "cover" -> if (anyOn) "close_cover" else "open_cover"; else -> if (anyOn) "turn_off" else "turn_on" }
            p.call("$d.$svc", JSONObject().put("entity_id", JSONArray(ids)))
        }
        return t.root
    }
}

/** updates wie hui-updates-card: Anzahl verfügbarer Updates (update-Entitäten an). */
object UpdatesCardType : CardType {
    override val types = setOf("updates")
    override val specs = mapOf("updates" to """{"keys": ["vertical", "hide_empty", "tap_action", "hold_action", "double_tap_action"]}""")
    override fun defaultSize(card: JSONObject) = tileGrid(card)

    override fun create(card: JSONObject, p: Panel): View? {
        val t = MiniTile(p, card.optBoolean("vertical"), true)
        val col = Theme.color("info-color", 0xFF039BE5.toInt())
        t.iconFill = false
        // update-Entitäten gehören nicht zu den abonnierten Dashboard-Entitäten: Zustände über get_states zählen (alle 10 min)
        val hideEmpty = card.optBoolean("hide_empty")
        fun show(n: Int) = t.also { it.root.visibility = if (hideEmpty && n == 0) View.GONE else View.VISIBLE }.set("mdi:package-up", col, I18n.s(R.string.txt_updates),
            if (n > 0) (if (n == 1) I18n.s(R.string.txt_1_update_available) else I18n.s(R.string.n_updates, n)) else I18n.s(R.string.txt_no_updates))
        show(0)
        fun load() {
            val c = p.client?.takeIf { it.ready } ?: run { t.root.postDelayed({ load() }, 2000); return }
            c.request(JSONObject().put("type", "get_states")) { ok, msg ->
                val arr = msg.optJSONArray("result") ?: return@request
                var n = 0
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (!o.optString("entity_id").startsWith("update.") || o.optString("state") != "on") continue
                    val a = o.optJSONObject("attributes")
                    if (a == null || a.isNull("skipped_version") || a.optString("skipped_version") != a.optString("latest_version")) n++
                }
                t.root.post { show(n) }
            }
        }
        StatsUtil.every(t.root, 600_000L) { load() }
        // ab 2.38: HA opens /config/updates; the display shows the list as a popup
        if (MaintenanceSheets.wantsPopup(card, "updates"))
            attachActions(t.root, p, MaintenanceSheets.withoutTap(card), null, "none", defHold = "none", onTap = { MaintenanceSheets.showUpdates(p) })
        else attachActions(t.root, p, card, null, "none", defHold = "none")
        return t.root
    }
}

/** repairs wie hui-repairs-card: Anzahl offener Reparaturen (nur für Administratoren, sonst ausgeblendet). */
object RepairsCardType : CardType {
    override val types = setOf("repairs")
    override val specs = mapOf("repairs" to """{"keys": ["vertical", "hide_empty", "tap_action", "hold_action", "double_tap_action"]}""")
    override fun defaultSize(card: JSONObject) = tileGrid(card)

    override fun create(card: JSONObject, p: Panel): View? {
        val t = MiniTile(p, card.optBoolean("vertical"), true)
        val col = Theme.color("warning-color", 0xFFFFA600.toInt())
        t.iconFill = false
        t.set("mdi:wrench", col, I18n.s(R.string.txt_repairs), "…")
        // wie subscribeRepairsIssueRegistry im Frontend: Liste laden, bei repairs_issue_registry_updated neu laden (ab 1.50)
        fun load(c: HaClient) {
            c.request(JSONObject().put("type", "repairs/list_issues")) { ok, msg ->
                val list = msg.optJSONObject("result")?.optJSONArray("issues")
                val n = list?.let { a -> (0 until a.length()).count { a.optJSONObject(it)?.optBoolean("ignored") != true } } ?: 0
                t.root.post {
                    if (!ok || (n == 0 && card.optBoolean("hide_empty"))) { t.root.visibility = View.GONE; return@post }
                    t.root.visibility = View.VISIBLE
                    t.set("mdi:wrench", col, I18n.s(R.string.txt_repairs), if (n > 0) (if (n == 1) I18n.s(R.string.txt_1_issue) else I18n.s(R.string.n_issues, n)) else I18n.s(R.string.txt_no_issues))
                }
            }
        }
        val reload = Runnable { p.client?.takeIf { it.ready }?.let { load(it) } }
        p.subscription { c ->
            load(c)
            c.subscribe(JSONObject().put("type", "subscribe_events").put("event_type", "repairs_issue_registry_updated")) {
                // mehrere Änderungen kurz hintereinander zusammenfassen
                t.root.removeCallbacks(reload); t.root.postDelayed(reload, 500)
            }
        }
        // ab 2.38: HA opens /config/repairs; the display shows the open issues as a popup
        if (MaintenanceSheets.wantsPopup(card, "repairs"))
            attachActions(t.root, p, MaintenanceSheets.withoutTap(card), null, "none", defHold = "none", onTap = { MaintenanceSheets.showRepairs(p) })
        else attachActions(t.root, p, card, null, "none", defHold = "none")
        return t.root
    }
}

/** date wie hui-date-card: Datum (Standard „Wochentag, Tag Monat“ bzw. date_format), Titel, Größen, ohne Hintergrund. */
object DateCardType : CardType {
    override val types = setOf("date")
    override val specs = mapOf("date" to """
        {"keys": ["title", "date_size", "date_format", "time_zone", "no_background"],
         "values": {"date_size": {"allowed": ["small", "medium", "large"]}}}
    """.trimIndent())
    override fun defaultSize(card: JSONObject) = when (card.optString("date_size")) { "medium", "large" -> SectionGrid.LP(6, 2); else -> SectionGrid.LP(6, 1) }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val size = card.optString("date_size", "small")
        val big = size == "medium" || size == "large"
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            if (!card.optBoolean("no_background")) background = cardBg(ctx)
            if (big) setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) else setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
        }
        val gap = if (big) ctx.space(3) else ctx.dpi(6)
        card.optString("title").takeIf { card.has("title") }?.let { t ->
            val tv = StdUtil.text(ctx, when (size) { "medium" -> 16f; "large" -> 24f; else -> 14f }, C.TEXT).apply { text = t; gravity = Gravity.CENTER }
            root.addView(tv, StdUtil.lh(tv, tv.textSize * 1.2f).apply { width = MATCH; bottomMargin += gap })
        }
        val date = TextView(ctx).apply {
            setTextColor(C.TEXT); gravity = Gravity.CENTER; includeFontPadding = false
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, when (size) { "medium" -> 28f; "large" -> 40f; else -> 20f })
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setLineSpacing(0f, 1.2f / 1.17f)
        }
        root.addView(date, LinearLayout.LayoutParams(MATCH, WRAP))
        // computeResolvedTimeZone: Karte, sonst Profil (resolveTimeZone); ohne date_format { weekday long, day, month long } (ab 3.3.2b9)
        val zoneId = card.optString("time_zone").ifEmpty { null }?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() } ?: HaTime.zone()
        val tz = java.util.TimeZone.getTimeZone(zoneId.id)
        val pattern = ClockCard.datePattern(card.opt("date_format"))
        fun update() {
            date.text = if (card.has("date_format") && pattern != null)
                java.text.SimpleDateFormat(pattern, I18n.locale).apply { timeZone = tz }.format(java.util.Date())
            else HaTime.format(System.currentTimeMillis(), "EEEEMMMMd", zoneId)
            // Mitternacht: neu setzen
            val cal = java.util.Calendar.getInstance(tz).apply {
                add(java.util.Calendar.DAY_OF_MONTH, 1); set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 1)
            }
            date.removeCallbacks(null); date.postDelayed({ update() }, cal.timeInMillis - System.currentTimeMillis())
        }
        update()
        return root
    }
}

/**
 * shortcut wie hui-shortcut-card (HA 2026.11): Kachel (ha-tile-container) mit Symbol und Text, --tile-color aus color
 * (Standard --primary-color); label/icon ohne Angabe aus der Aktion: navigate → Titel/Symbol der Ansicht bzw. des
 * Dashboards, assist → „Assist“/mdi:microphone, perform-action → Dienst, url → Adresse/mdi:open-in-new, sonst mdi:link.
 * description als zweite Zeile; vertical. Standard-Tippen: keine Aktion.
 */
object ShortcutCardType : CardType {
    override val types = setOf("shortcut")
    override val specs = mapOf("shortcut" to """{"keys": ["label", "description", "icon", "color", "vertical", "tap_action", "hold_action", "double_tap_action"]}""")
    override fun defaultSize(card: JSONObject) = if (card.optBoolean("vertical")) SectionGrid.LP(6, 2) else SectionGrid.LP(6, 1)

    override fun create(card: JSONObject, p: Panel): View? {
        val t = MiniTile(p, card.optBoolean("vertical"), true)
        t.iconFill = false
        val ta = card.optJSONObject("tap_action")
        val (defLabel, defIcon) = when (ta?.optString("action")) {
            "navigate" -> NavInfo.of(ta.optString("navigation_path"), p.act.dashboardId(), p.act.dashboardConfig()) ?: ("" to "mdi:link")
            "assist" -> "Assist" to "mdi:microphone"
            "perform-action", "call-service" -> (ta.optString("perform_action").ifEmpty { ta.optString("service") }.let { s ->
                s.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() } }) to "mdi:gesture-tap-button"
            "url" -> ta.optString("url_path") to "mdi:open-in-new"
            else -> "" to "mdi:link"
        }
        val col = card.optString("color").ifEmpty { null }?.let { StateColor.named(it) } ?: Theme.color("primary-color", C.PRIMARY)
        t.set(card.optString("icon").ifEmpty { null } ?: defIcon, col, card.optString("label").ifEmpty { defLabel },
            card.optString("description").ifEmpty { null })
        attachActions(t.root, p, card, null, "none", defHold = "none")
        return t.root
    }
}
