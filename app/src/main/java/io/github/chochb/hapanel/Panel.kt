package io.github.chochb.hapanel

import android.app.AlertDialog
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** Laufzeit-Kontext einer gerenderten Ansicht: Zustaende, Bindungen, Sichtbarkeit, Aktionen. */
class Panel(val act: MainActivity) {
    val client: HaClient? get() = act.client
    var userId: String? = null
    val screenWidthDp: Int get() = act.resources.configuration.screenWidthDp
    var unsupported = 0

    private val binders = HashMap<String, MutableList<() -> Unit>>()
    private class Vis(val view: View, val conds: JSONArray, val entity: String?)
    private val visibles = ArrayList<Vis>()
    private val subMakers = ArrayList<(HaClient) -> Int>()
    private val subIds = ArrayList<Int>()

    /** Aktiver Geltungsbereich (Pop-up): Registrierungen werden beim Schliessen entfernt. */
    var scope: MutableList<() -> Unit>? = null
    /** Wird nach ausgefuehrten Aktionen aufgerufen (Pop-up mit close_on_click). */
    var afterAction: (() -> Unit)? = null

    fun state(id: String): EntityState? = client?.states?.get(id)

    /** Bindet f an die Entitaet (sofort + bei jeder Aenderung). own sammelt Abmeldungen (Dialoge). */
    fun bind(id: String?, own: MutableList<() -> Unit>? = null, f: () -> Unit) {
        f()
        if (id.isNullOrEmpty()) return
        val list = binders.getOrPut(id) { mutableListOf() }
        list += f
        (own ?: scope)?.add { list.remove(f) }
    }

    fun visibility(view: View, conds: JSONArray?, entity: String?) {
        if (conds == null || conds.length() == 0) return
        val v = Vis(view, conds, entity)
        visibles += v
        scope?.add { visibles.remove(v) }
        apply(v)
    }

    private fun apply(v: Vis) {
        val ok = visibles.filter { it.view === v.view }.all { Visibility.eval(it.conds, this, it.entity) }
        val vis = if (ok) View.VISIBLE else View.GONE
        if (v.view.visibility != vis) v.view.visibility = vis
    }

    /** Abo, das bei jedem (Neu-)Verbinden neu angelegt wird. */
    fun subscription(make: (HaClient) -> Int) {
        val sc = scope
        if (sc != null) {
            // Pop-up: nur solange offen, ohne Neuanlage nach Reconnect
            val id = client?.let { make(it) } ?: -1
            if (id >= 0) sc.add { client?.unsubscribe(id) }
            return
        }
        subMakers += make
        client?.let { c -> make(c).takeIf { it >= 0 }?.let { subIds += it } }
    }

    fun resubscribe() {
        val c = client ?: return
        subIds.clear()
        for (m in subMakers) m(c).takeIf { it >= 0 }?.let { subIds += it }
    }

    fun clear() {
        client?.let { c -> subIds.forEach { c.unsubscribe(it) } }
        subIds.clear(); subMakers.clear()
        binders.clear(); visibles.clear(); unsupported = 0
    }

    fun changed(ids: Set<String>) {
        for (id in ids) binders[id]?.toList()?.forEach { it() }
        visibles.forEach { apply(it) }
    }

    fun refreshAll() {
        binders.values.flatten().forEach { it() }
        visibles.forEach { apply(it) }
    }

    fun tick() = visibles.forEach { apply(it) }

    // --- Aktionen ---

    fun call(svc: String, target: JSONObject?, data: JSONObject = JSONObject(), track: String? = null) {
        val parts = svc.split('.', limit = 2)
        if (parts.size != 2) return
        val tr = track ?: target?.opt("entity_id")?.let { it as? String }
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

    fun run(action: JSONObject?, entity: String?, fallback: String) {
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
            "navigate" -> action?.optString("navigation_path")?.let { path -> confirm(action) { act.navigate(path) } }
            // HA: more-info darf eine eigene Entität nennen (action.entity)
            "more-info" -> (action?.optString("entity")?.ifEmpty { null } ?: entity)?.let { MoreInfo.show(this, it) }
            else -> {}
        }
    }

    private fun confirm(action: JSONObject?, f: () -> Unit) {
        val c = action?.opt("confirmation")
        if (c == null || c == false || c == JSONObject.NULL) { f(); return }
        val o = c as? JSONObject
        AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(o?.optString("title")?.ifEmpty { null })
            .setMessage(o?.optString("text")?.ifEmpty { null } ?: I18n.s(R.string.confirm_action))
            .setPositiveButton(I18n.s(R.string.yes)) { _, _ -> f() }
            .setNegativeButton(I18n.s(R.string.cancel), null)
            .show()
    }
}
