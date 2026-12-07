package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.max

/**
 * hui-home-summary-card (Kachel wie tile: Symbol 36 auf Farbe 0,2, Name, Zusammenfassung). Zusammenfassungen wie
 * _computeSummaryState: light (eingeschaltete Lichter), climate (Spanne der Bereichs-Temperaturfühler), security
 * (Schlösser/Alarmanlagen), media_players (spielende), persons (zu Hause), energy (Tagesverbrauch), alerts (aktive
 * alert_entities, Fläche in Alarmfarbe 0,3). Filter wie generateEntityFilter: Bereich, ohne entity_category, nicht versteckt.
 * Offen: maintenance (Batterie-/Problemfilter), Warnstufen der alert_entities, Kameras/Öffnungen in security.
 */
object HomeSummaryCardType : CardType {
    override val types = setOf("home-summary")
    override val specs = mapOf("home-summary" to """{"keys": ["summary", "vertical", "alert_entities", "hp", "tap_action", "hold_action", "double_tap_action"],
        "values": {"summary": {"allowed": ["alerts", "light", "climate", "security", "media_players", "maintenance", "energy", "persons"]}},
        "partial": {"summary": {"en": "maintenance shows no status; security counts locks and alarms only", "de": "maintenance ohne Status; security zählt nur Schlösser und Alarmanlagen"},
          "alert_entities": {"en": "Active means on/open/unlocked/triggered; no severity", "de": "Aktiv = an/offen/entriegelt/ausgelöst; ohne Warnstufe"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, if (card.optBoolean("vertical")) 2 else 1)
    override fun minSize(card: JSONObject) = SectionGrid.LP(if (card.optBoolean("vertical")) 3 else 6, if (card.optBoolean("vertical")) 2 else 1)

    private val ICON = mapOf("alerts" to "mdi:alarm-plus", "light" to "mdi:lamps", "climate" to "mdi:home-thermometer", "security" to "mdi:security",
        "media_players" to "mdi:multimedia", "maintenance" to "mdi:wrench", "energy" to "mdi:lightning-bolt", "persons" to "mdi:account-multiple")
    private val COLOR = mapOf("alerts" to "red", "light" to "amber", "climate" to "deep-orange", "security" to "blue-grey",
        "media_players" to "blue", "maintenance" to "grey", "energy" to "amber", "persons" to "green")

    private fun filtered(domains: Set<String>): List<String> =
        Registry.idsIn(domains).filter { Registry.categoryOf(it) == null && !Registry.isHidden(it) }

    /** Entitäten, deren Zustände die Zusammenfassung braucht (für das Abo). */
    fun ids(summary: String): List<String> = when (summary) {
        "light" -> filtered(setOf("light"))
        "media_players" -> filtered(setOf("media_player"))
        "persons" -> Registry.idsIn(setOf("person")).filter { !Registry.isHidden(it) }
        "security" -> filtered(setOf("lock", "alarm_control_panel"))
        "climate" -> Registry.areaEntries().mapNotNull { it.optString("temperature_entity_id").ifEmpty { null }?.takeIf { v -> v != "null" } }
        else -> emptyList()
    }

    // Texte wie HA (de: Vergleich X2 22.11.2026)
    private fun label(summary: String): String = when (summary) {
        "light" -> I18n.s(R.string.sum_light); "climate" -> I18n.s(R.string.sum_climate); "security" -> I18n.s(R.string.sum_security)
        "maintenance" -> I18n.s(R.string.sum_maintenance); "alerts" -> I18n.s(R.string.sum_alerts); "media_players" -> I18n.s(R.string.sum_media_players)
        "energy" -> I18n.s(R.string.sum_energy); "persons" -> I18n.s(R.string.sum_persons); else -> summary
    }

    private fun alertActive(st: EntityState?): Boolean = st != null && st.state in setOf("on", "open", "unlocked", "triggered", "jammed", "problem", "opening")


    /** Kachel wie ha-tile-container/-icon/-info (ohne Funktionen): Wurzel und Zeile für den Zustand. */
    internal fun tileShell(ctx: MainActivity, card: JSONObject, iconName: String, col: Int, label: String): Pair<LinearLayout, TextView> {
        val vertical = card.optBoolean("vertical")
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val content = LinearLayout(ctx).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dpi(56)
            if (vertical) setPadding(ctx.space(2), ctx.dpi(10), ctx.space(2), ctx.dpi(10)) else setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
        }
        val icon = IconView(ctx, 36, false).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24f)
            // ohne Fläche (ha-tile-icon ohne Aktion; HA-Vergleich)
            set(iconName, col, false)
        }
        val name = TextView(ctx).apply {
            haFont("var(--ha-tile-info-primary-font-size, var(--ha-font-size-m))", 14f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            typeface = Theme.typeface(Theme.fw("var(--ha-tile-info-primary-font-weight, var(--ha-font-weight-medium))", 500)); letterSpacing = 0.1f / 14f
            includeFontPadding = false; haLine("var(--ha-tile-info-primary-line-height, var(--ha-line-height-normal))")
            gravity = if (vertical) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
            text = label
        }
        val sec = TextView(ctx).apply {
            haFont("var(--ha-tile-info-secondary-font-size, var(--ha-font-size-s))", 12f, "var(--ha-tile-info-secondary-font-weight, var(--ha-font-weight-normal))")
            setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; letterSpacing = 0.4f / 12f; includeFontPadding = false
            haLine("var(--ha-tile-info-secondary-line-height, var(--ha-line-height-condensed))")
            gravity = if (vertical) Gravity.CENTER else Gravity.START
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(sec, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        content.addView(icon, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
        if (vertical) content.addView(texts, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dpi(10) })
        else content.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(10) })
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        return root to sec
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val summary = card.optString("summary").ifEmpty { return null }
        val vertical = card.optBoolean("vertical")
        val de = I18n.de
        val col = StateColor.named(COLOR[summary] ?: "grey") ?: C.DIM
        val (root, sec) = tileShell(ctx, card, ICON[summary] ?: "mdi:home", col, label(summary))
        fun set(t: String) { sec.text = t; sec.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }
        fun count(n: Int, one: String, other: String = one) = "$n ${if (n == 1) one else other}"
        val alertIds = card.optJSONArray("alert_entities")?.let { a -> (0 until a.length()).mapNotNull { i -> a.opt(i).let { o -> if (o is JSONObject) o.optString("entity") else o?.toString() }?.ifEmpty { null } } }.orEmpty()
        val maintIds = card.optJSONObject("hp")?.optJSONArray("entities")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        fun update() {
            when (summary) {
                "light" -> { val n = ids("light").count { p.state(it)?.state == "on" }
                    set(if (n > 0) count(n, I18n.s(R.string.txt_on)) else I18n.s(R.string.txt_all_off)) }
                "media_players" -> { val n = ids("media_players").count { p.state(it)?.state == "playing" }
                    set(if (n > 0) count(n, I18n.s(R.string.txt_playing), I18n.s(R.string.txt_playing_2)) else I18n.s(R.string.txt_no_media_playing)) }
                "persons" -> { val n = ids("persons").count { p.state(it)?.state == "home" }
                    set(if (n > 0) I18n.s(if (n == 1) R.string.sum_persons_home_one else R.string.sum_persons_home, n) else I18n.s(R.string.txt_no_one_home)) }
                "climate" -> {
                    val v = ids("climate").mapNotNull { p.state(it)?.state?.toDoubleOrNull() }
                    if (v.isEmpty()) set("") else {
                        val a = Energy.fmt1(v.min()); val b = Energy.fmt1(v.max())
                        set(if (a == b) "$a°" else "$a - $b°")
                    }
                }
                "security" -> {
                    val all = ids("security")
                    val locks = all.filter { Ha.domain(it) == "lock" }; val alarms = all.filter { Ha.domain(it) == "alarm_control_panel" }
                    val warn = alertIds.count { alertActive(p.state(it)) }
                    val warnText = if (warn > 0) count(warn, I18n.s(R.string.txt_warning), I18n.s(R.string.txt_warnings)) else null
                    if (locks.isEmpty() && alarms.isEmpty()) { set(warnText ?: ""); return }
                    val unlocked = locks.count { p.state(it)?.state in setOf("unlocked", "jammed", "open") }
                    val disarmed = alarms.count { p.state(it)?.state == "disarmed" }
                    val status = when {
                        unlocked > 0 -> count(unlocked, I18n.s(R.string.txt_unlocked))
                        disarmed > 0 -> count(disarmed, I18n.s(R.string.txt_disarmed))
                        warnText != null -> null
                        else -> I18n.s(R.string.txt_all_secure)
                    }
                    set(listOfNotNull(warnText, status).joinToString(", "))
                }
                "alerts" -> {
                    val n = alertIds.count { alertActive(p.state(it)) }
                    set(if (n > 0) count(n, I18n.s(R.string.txt_active)) else "")
                    // ha-card.alert: Fläche in Alarmfarbe (0,3)
                    root.background = android.graphics.drawable.LayerDrawable(arrayOf(cardBg(ctx), GradientDrawable().apply {
                        cornerRadius = ctx.dpf(Theme.cardRadius()); setColor(HaUi.alpha(col, 0.3f)) }))
                }
                "maintenance" -> {
                    // wie HA (maintenance-view-strategy): Batterie ≤ 20 % bzw. binary_sensor battery an, Probleme an,
                    // nicht verfügbar; Liste der Entitäten rechnet die Integration (hp.entities)
                    val sts = maintIds.map { it to p.state(it) }
                    val low = sts.count { (id, st) -> st != null && if (Ha.domain(id) == "binary_sensor") st.state == "on" && st.attrs.optString("device_class") == "battery"
                        else (st.state.toDoubleOrNull()?.let { it <= 20 } ?: false) }
                    val prob = sts.count { (_, st) -> st?.state == "on" && st.attrs.optString("device_class") == "problem" }
                    val unav = sts.count { (_, st) -> st?.state == "unavailable" }
                    fun pl(n: Int, one: Int, few: Int, many: Int): String {
                        val m10 = n % 10; val m100 = n % 100
                        val r = when { n == 1 -> one; m10 in 2..4 && m100 !in 12..14 -> few; else -> many }
                        return "$n ${I18n.s(r)}"
                    }
                    val parts = listOfNotNull(
                        low.takeIf { it > 0 }?.let { pl(it, R.string.sum_maint_lowbat_one, R.string.sum_maint_lowbat_few, R.string.sum_maint_lowbat_many) },
                        prob.takeIf { it > 0 }?.let { pl(it, R.string.sum_maint_problem_one, R.string.sum_maint_problem_few, R.string.sum_maint_problem_many) },
                        unav.takeIf { it > 0 }?.let { pl(it, R.string.sum_maint_unavail_one, R.string.sum_maint_unavail_few, R.string.sum_maint_unavail_many) })
                    set(if (parts.isEmpty()) (if (maintIds.isEmpty()) "" else I18n.s(R.string.sum_maint_good)) else parts.joinToString(", "))
                }
                "energy" -> {}
                else -> set("")
            }
        }
        val watch = (ids(summary) + alertIds + maintIds).distinct()
        // Wartungs-Entitäten stehen nicht im Abo des Dashboards: zusätzlich abonnieren
        for (id in maintIds) AreaCard.ensure(p, id) { root.post { update() } }
        if (watch.isEmpty()) update() else watch.forEach { id -> p.bind(id) { update() } }
        if (summary == "energy") {
            var tries = 0
            fun load() {
                EnergyData.load(p) { d ->
                    if (d == null) { if (++tries < 15) root.postDelayed({ load() }, 2000); return@load }
                    // formatConsumptionShort: kWh, unter 1 als Wh
                    val kwh = max(0.0, EnergyData.consumption(d).total.getValue("used_total"))
                    set(if (kwh < 1) Energy.fmt(kwh * 1000, "Wh", 2) else Energy.fmt(kwh, "kWh", 2))
                }
            }
            load()
        }
        attachActions(root, p, card, null, "none", defHold = "none")
        return root
    }
}

/**
 * hui-discovered-devices-card: nur für Administratoren sichtbar (sonst ausgeblendet); Anzahl der Integrationsflüsse aus
 * Erkennungsquellen (config_entries/flow/subscribe), Farbe --info-color, Symbol mdi:devices; hide_empty.
 * Tippen ohne tap_action öffnet in HA den Dialog „Integration hinzufügen“ – hier ohne Wirkung.
 */
object DiscoveredDevicesCardType : CardType {
    override val types = setOf("discovered-devices")
    override val specs = mapOf("discovered-devices" to """{"keys": ["vertical", "hide_empty", "tap_action", "hold_action", "double_tap_action"],
        "partial": {"tap_action": {"en": "Without tap_action no 'add integration' dialog", "de": "Ohne tap_action kein Dialog „Integration hinzufügen“"}}}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(6, if (card.optBoolean("vertical")) 2 else 1)
    override fun minSize(card: JSONObject) = SectionGrid.LP(if (card.optBoolean("vertical")) 3 else 6, if (card.optBoolean("vertical")) 2 else 1)
    private val SOURCES = setOf("bluetooth", "dhcp", "discovery", "esphome", "hardware", "hassio", "homekit", "integration_discovery",
        "mqtt", "ssdp", "unignore", "usb", "zeroconf")

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val de = I18n.de
        val (root, sec) = HomeSummaryCardType.tileShell(ctx, card, "mdi:devices", Theme.color("info-color", 0xFF039BE5.toInt()),
            I18n.s(R.string.txt_devices_discovered))
        root.visibility = View.GONE
        val flows = LinkedHashMap<String, Boolean>()
        fun show() {
            val n = flows.values.count { it }
            sec.text = if (n > 0) I18n.s(if (n == 1) R.string.disc_one else R.string.disc_many, n)
                else I18n.s(R.string.txt_no_devices_to_add)
            root.visibility = if (card.optBoolean("hide_empty") && n == 0) View.GONE else View.VISIBLE
        }
        p.client?.request(JSONObject().put("type", "auth/current_user")) { ok, msg ->
            val admin = ok && msg.optJSONObject("result")?.optBoolean("is_admin") == true
            if (!admin) return@request
            root.post {
                p.subscription { c -> c.subscribe(JSONObject().put("type", "config_entries/flow/subscribe")) { ev ->
                    val arr = ev.optJSONArray("list") ?: return@subscribe
                    root.post {
                        for (i in 0 until arr.length()) {
                            val m = arr.optJSONObject(i) ?: continue
                            val type = if (m.isNull("type")) null else m.optString("type")
                            if (type == null && i == 0) flows.clear()
                            if (type == "removed") { flows.remove(m.optString("flow_id")); continue }
                            val f = m.optJSONObject("flow") ?: continue
                            flows[f.optString("flow_id")] = f.optJSONObject("context")?.optString("source") in SOURCES
                        }
                        show()
                    }
                } }
            }
        }
        attachActions(root, p, card, null, "none", defHold = "none")
        return root
    }
}
