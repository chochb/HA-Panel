package io.github.chochb.hapanel

import android.app.AlertDialog
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** Laufzeit-Kontext einer gerenderten Ansicht: Zustaende, Bindungen, Sichtbarkeit, Aktionen. */
class Panel(val act: MainActivity) : StateSource {
    val client: HaClient? get() = act.client
    override var userId: String? = null
    /** Name des HA-Benutzers (auth/current_user), Variable `user` der Markdown-Vorlagen wie hui-markdown-card. */
    val userName: String? get() = act.userName
    override val screenWidthDp: Int get() = act.resources.displayMetrics.let { (it.widthPixels / it.density).toInt() }
    override var viewColumns: Int? = null
    var unsupported = 0

    private val binders = HashMap<String, MutableList<() -> Unit>>()
    private class Vis(val view: View, val conds: JSONArray, val entity: String?, val cols: Int?)
    /** Sichtbarkeitsbedingungen je View (ab 3.3.5rc2, #68: gruppiert statt Liste – vorher O(n²) je Zustandswechsel). */
    private val visibles = LinkedHashMap<View, ArrayList<Vis>>()
    private val subMakers = ArrayList<(HaClient) -> Int>()
    private val subIds = ArrayList<Int>()
    /** Abo-ID → Erzeuger und Zahl der Versuche (für die Wiederholung abgelehnter Abos). */
    private val subOrigin = HashMap<Int, Pair<(HaClient) -> Int, Int>>()

    /** Aktiver Geltungsbereich (Pop-up): Registrierungen werden beim Schliessen entfernt. */
    var scope: MutableList<() -> Unit>? = null
    /** Wird nach ausgefuehrten Aktionen aufgerufen (Pop-up mit close_on_click). */
    var afterAction: (() -> Unit)? = null
    /** Aufbau einer Ansicht: nimmt schwebende Fußleisten (Bubble sub-buttons footer_mode) entgegen; null in Pop-ups. */
    var footerHost: ((View, JSONObject) -> Unit)? = null

    // ab 1.93 (HP-083): Thermostat des Displays kommt lokal (auch ohne HA)
    override fun state(id: String): EntityState? =
        (if (LocalThermostat.isEntity(id)) LocalThermostat.entityState() else null) ?: client?.states?.get(id)

    /** ab 3.3.6b5 (HA-Panel#69): Entität ist HA unbekannt (Karten zeigen dann „Entität nicht gefunden“ wie hui-warning). */
    fun missing(id: String): Boolean = !LocalThermostat.isEntity(id) && client?.missing(id) == true

    /** Diagnose (HP-059): angemeldete Rückrufe; wächst die Zahl bei gleicher Ansicht, wird nicht abgemeldet. */
    val binderCount: Int get() = binders.values.sumOf { it.size }
    /** ab 3.4.5b6 (HA-Panel#88): Sichtbarkeitsregeln und Abo-Erzeuger für den Speicherbericht. */
    val visibilityCount: Int get() = visibles.values.sumOf { it.size }
    val subMakerCount: Int get() = subMakers.size

    /** Bindet f an die Entitaet (sofort + bei jeder Aenderung). own sammelt Abmeldungen (Dialoge). */
    fun bind(id: String?, own: MutableList<() -> Unit>? = null, f: () -> Unit) {
        f()
        if (id.isNullOrEmpty()) return
        val list = binders.getOrPut(id) { mutableListOf() }
        // Variablen des Elements (Karten-Theme, card-mod) gelten auch bei späteren Zustandswechseln
        val sn = Theme.snapshot()
        val g: () -> Unit = if (sn.empty) f else ({ Theme.withScopes(sn, f) })
        list += g
        (own ?: scope)?.add { list.remove(g) }
    }

    fun visibility(view: View, conds: JSONArray?, entity: String?) {
        if (conds == null || conds.length() == 0) return
        val v = Vis(view, conds, entity, viewColumns)
        val list = visibles.getOrPut(view) { ArrayList(1) }
        list += v
        scope?.add { list.remove(v); if (list.isEmpty() && visibles[view] === list) visibles.remove(view) }
        apply(view, list)
    }

    private fun apply(view: View, list: List<Vis>) {
        val ok = list.all { x ->
            // Spaltenzahl der Ansicht, in der die Karte steht (view_columns)
            val src = if (x.cols == viewColumns) this else object : StateSource by this { override val viewColumns = x.cols }
            Visibility.eval(x.conds, src, x.entity) }
        val vis = if (ok) View.VISIBLE else View.GONE
        if (view.visibility != vis) view.visibility = vis
    }

    private fun applyAll() { for ((view, list) in visibles) apply(view, list) }

    /** Abo, das bei jedem (Neu-)Verbinden neu angelegt wird. */
    fun subscription(make0: (HaClient) -> Int) {
        // Theme-Ebenen der Karte merken: Neuanlage nach Reconnect läuft sonst ohne Karten-/Ansichts-Theme
        val sn = Theme.snapshot()
        val make: (HaClient) -> Int = if (sn.empty) make0 else ({ c -> Theme.withScopes(sn) { make0(c) } })
        val sc = scope
        if (sc != null) {
            // Pop-up: nur solange offen, ohne Neuanlage nach Reconnect
            val id = client?.let { make(it) } ?: -1
            if (id >= 0) sc.add { client?.unsubscribe(id) }
            return
        }
        subMakers += make
        client?.let { c -> start(c, make, 0) }
    }

    private fun start(c: HaClient, make: (HaClient) -> Int, attempt: Int) {
        val id = make(c)
        if (id >= 0) { subIds += id; subOrigin[id] = make to attempt }
    }

    fun resubscribe() {
        val c = client ?: return
        // ab 3.3.9b7: watch-Marken bleiben über einen Reconnect gültig – erst freigeben, sonst zählten sie doppelt
        // (Abos der alten Verbindung kennt der Client nicht mehr, unsubscribe sendet dafür nichts)
        subIds.forEach { c.unsubscribe(it) }
        subIds.clear(); subOrigin.clear()
        for (m in subMakers) start(c, m, 0)
    }

    /** Abos ruhen lassen (Bildschirm aus, HP-048); [resubscribe] legt sie wieder an. */
    fun pause() {
        client?.let { c -> subIds.forEach { c.unsubscribe(it) } }
        subIds.clear(); subOrigin.clear()
    }

    /**
     * HA hat ein Abo abgelehnt. Typisch direkt nach einem HA-Neustart, wenn die Integration der Entität
     * (z. B. Wetter) noch lädt: still bis zu 6-mal alle 10 s wiederholen, erst dann als Fehler melden.
     */
    /** Abgelehntes Abo dieses Panels (true) wiederholen; fremde Abo-IDs → false. */
    fun subscriptionFailed(id: Int, error: JSONObject): Boolean {
        val text = error.optString("message").ifEmpty { error.optString("code", "?") }
        if (id !in subIds && id !in subOrigin) return false
        val origin = subOrigin.remove(id)
        subIds.remove(id)
        if (origin == null) { AppLog.add("Abo abgelehnt: $text"); return true }
        // fehlerhafte Vorlage (ab 3.0b9, #25): Wiederholen bringt nichts, kein Hinweis am Display
        if (error.optString("code") == "template_error") { AppLog.add("Vorlage abgelehnt: $text"); return true }
        // keine Berechtigung (ab 3.3.4b2, HA-Panel#62): Wiederholen ändert nichts, kein Hinweis am Display
        if (error.optString("code") == "unauthorized") { AppLog.add("Abo ohne Berechtigung: $text"); return true }
        val (make, attempt) = origin
        if (attempt >= 6) { act.notify(text); return true }
        AppLog.add("Abo abgelehnt, neuer Versuch in 10 s: $text")
        val c = client
        act.later(10_000) {
            if (client === c && c != null && subMakers.any { it === make }) start(c, make, attempt + 1)
        }
        return true
    }

    fun clear() {
        client?.let { c -> subIds.forEach { c.unsubscribe(it) } }
        subIds.clear(); subMakers.clear(); subOrigin.clear()
        binders.clear(); visibles.clear(); unsupported = 0
    }

    fun changed(ids: Set<String>) {
        for (id in ids) binders[id]?.toList()?.forEach { it() }
        applyAll()
    }

    fun refreshAll() {
        binders.values.flatten().forEach { it() }
        applyAll()
    }

    fun tick() = applyAll()

    // --- Aktionen ---

    fun call(svc: String, target: JSONObject?, data: JSONObject = JSONObject(), track: String? = null) {
        val parts = svc.split('.', limit = 2)
        if (parts.size != 2) return
        val tr = track ?: target?.opt("entity_id")?.let { it as? String }
        if (parts[0] == "climate" && LocalThermostat.enabled && LocalThermostat.isEntity(tr)) { LocalThermostat.handleService(parts[1], data); return }
        client?.callObj(parts[0], parts[1], target, data, tr)
    }

    fun callEntity(svc: String, id: String, data: JSONObject = JSONObject()) =
        call(svc, JSONObject().put("entity_id", id), data, id)

    fun toggle(id: String) {
        val (d, s) = Ha.toggleCall(id, state(id))
        callEntity("$d.$s", id)
    }

    fun actionOf(action: JSONObject?, fallback: String): String =
        action?.optString("action")?.takeIf { it.isNotEmpty() } ?: fallback

    fun run(action: JSONObject?, entity: String?, fallback: String, card: JSONObject? = null) {
        val a0 = actionOf(action, fallback)
        if (a0 in setOf("toggle", "perform-action", "call-service")) afterAction?.invoke()
        when (a0) {
            "toggle" -> entity?.let { e ->
                if (Ha.canToggle(e, state(e))) confirm(action) { toggle(e) } else MoreInfo.show(this, e)
            }
            "perform-action", "call-service" -> {
                val a = action ?: return
                val svc = a.optString("perform_action").ifEmpty { a.optString("service") }
                if (svc.isEmpty()) return
                val data = a.optJSONObject("data") ?: a.optJSONObject("service_data") ?: JSONObject()
                val target = a.optJSONObject("target")
                confirm(a) { call(svc, target, data, entity) }
            }
            // ab 3.3.6b5 (HA-Panel#69): navigation_replace ersetzt den Ort im Verlauf statt einen neuen anzulegen
            "navigate" -> action?.optString("navigation_path")?.let { path -> confirm(action) { act.navigate(path, action.optBoolean("navigation_replace", false)) } }
            // ab 3.3.6b5: url_path im Browser des Geräts, assist mit pipeline_id/start_listening (Sprachassistent der App bzw. Textdialog)
            "url" -> action?.optString("url_path")?.takeIf { it.isNotEmpty() }?.let { u -> confirm(action) { act.openUrl(u) } }
            "assist" -> confirm(action) { act.assistAction(action?.optString("pipeline_id")?.ifEmpty { null }, action?.optBoolean("start_listening", false) == true) }
            // HA: more-info darf eine eigene Entität nennen (action.entity)
            // M3-Karten mit detail_mode: sheet öffnen ihr Detail-Blatt (entity-detail.ts)
            "popup" -> M3CardPopup.openOwn(this, card)
            "more-info" -> (action?.optString("entity")?.ifEmpty { null } ?: entity)?.let { M3DetailSheet.open(this, card, it) }
            else -> {}
        }
    }

    private fun confirm(action: JSONObject?, f: () -> Unit) {
        val c = action?.opt("confirmation")
        if (c == null || c == false || c == JSONObject.NULL) { f(); return }
        val o = c as? JSONObject
        // HA ConfirmationRestrictionConfig.exemptions: Benutzer ohne Rückfrage (hui-action-handler: exemptions.some(e => e.user === hass.user.id))
        val ex = o?.optJSONArray("exemptions")
        if (ex != null && userId != null && (0 until ex.length()).any { ex.optJSONObject(it)?.optString("user") == userId }) { f(); return }
        // HA ConfirmationRestrictionConfig: title, text, confirm_text, dismiss_text (#66)
        HaDialog.confirm(act, o?.optString("title")?.ifEmpty { null },
            o?.optString("text")?.ifEmpty { null } ?: I18n.s(R.string.confirm_action),
            o?.optString("confirm_text")?.ifEmpty { null } ?: I18n.s(R.string.yes),
            dismissText = o?.optString("dismiss_text")?.ifEmpty { null }) { f() }
    }
}
