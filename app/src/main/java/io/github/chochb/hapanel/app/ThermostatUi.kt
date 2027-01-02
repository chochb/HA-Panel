package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

// Thermostat des Displays (ab 1.93, HP-083): Anbindung an MainActivity, Ansicht „Thermostat“ (Dialog mit der
// Thermostat-Karte der lokalen Entität) und Zeitplan-Editor. Regelung selbst: geraet/LocalThermostat.kt.

private const val OFFLINE_FRONT_MS = 60_000L
private var thermoDialog: HaDialog? = null
private var thermoAuto = false
private var sensorWatch = -1
private var sensorWatched = ""

internal fun MainActivity.setupThermostat() {
    LocalThermostat.start(applicationContext)
    // ab 2.13 (HP-095): Bluetooth-Proxy mit gespeicherter Einstellung starten; Zustandswechsel an die Integration
    BtProxy.onStatus = { handler.post { reportBtProxy() } }
    // ab 3.4.2b2: Schalter „Bluetooth proxy“ am ESPHome-Gerät → Integration übernimmt ihn als Einstellung
    BtProxy.onSwitch = { on -> handler.post { reportBtProxy(want = on) } }
    BtProxy.start(applicationContext)
    // ab 3.4.12b3: WebRTC-Modul geladen/gelöscht/Fehler → Integration + Einstellungsseite
    WebRtcLibrary.onChange = { reportWebRtc(); SettingsUi.update() }
    LocalThermostat.haTemp = { haValue(LocalThermostat.sensorEntity) }
    LocalThermostat.haHumidity = { haHumidity() }
    LocalThermostat.addListener { handler.post { thermoChanged() } }
    LocalThermostat.onLocalEdit = { handler.post { sendThermoPending() } }
}

private fun MainActivity.haValue(id: String): Double? {
    if (id.isEmpty() || !connected) return null
    val st = client?.states?.get(id) ?: return null
    return st.state.toDoubleOrNull()
}

/** Feuchte vom selben Gerät wie der Temperatursensor (Name …_temperature → …_humidity), sonst null. */
private fun MainActivity.haHumidity(): Double? {
    val t = LocalThermostat.sensorEntity
    if (!t.endsWith("_temperature")) return null
    return haValue(t.removeSuffix("_temperature") + "_humidity")
}

private var lastThermoIds: Set<String> = emptySet()

private fun MainActivity.thermoChanged() {
    val ids = setOfNotNull(LocalThermostat.LOCAL_ID, LocalThermostat.haEntity.ifEmpty { null })
    lastThermoIds = ids
    panels().forEach { it.changed(ids) }
    thermoPanel?.changed(ids)
    LocalUi.panel?.changed(ids)
    SettingsUi.update()
    if (!LocalThermostat.enabled) { thermoDialog?.dismiss(); leaveStandalone() }
}

internal var thermoPanel: Panel? = null

/** Nach „set_thermostat_config“ und beim Verbinden: Sensor in HA beobachten (Rückfall ohne Funkwert). */
internal fun MainActivity.thermoWatchSensor() {
    val c = client
    val id = if (LocalThermostat.enabled && !LocalThermostat.useDisplaySensor) LocalThermostat.sensorEntity else ""
    if (sensorWatched == id && sensorWatch >= 0) return
    if (sensorWatch >= 0) c?.unsubscribe(sensorWatch)
    sensorWatch = -1; sensorWatched = ""
    if (c == null || id.isEmpty()) return
    sensorWatch = c.watch(id) { handler.post { LocalThermostat.regulate(null) } }
    if (sensorWatch >= 0) sensorWatched = id
}

/**
 * Verbindung geändert: ohne HA nach 60 s eigenständig (abschaltbar, ab 2.03): Dashboard aus, nur die Seite
 * „Thermostat“ (Startseite) und die Einstellungsseite. Mit HA wieder das Dashboard.
 */
internal fun MainActivity.thermoConnection(ok: Boolean) {
    // ab 3.4.13: jeder fehlgeschlagene Verbindungsversuch (alle ≤30 s) meldet ok=false – früher setzte das den
    // 60-s-Wecker jedes Mal neu, sodass „Bei HA-Ausfall“ nie auslöste. Jetzt nur beim ersten Ausfall planen.
    if (ok || !LocalRelays.offlineLocal()) { handler.removeCallbacks(offlineFront()); offlinePending = false }
    if (ok) {
        sensorWatch = -1; sensorWatched = ""
        if (thermoAuto) { thermoAuto = false; thermoDialog?.dismiss() }
        if (LocalUi.auto) closeLocal()
        leaveStandalone()
    } else if (LocalRelays.offlineLocal() && !offlinePending) {
        offlinePending = true
        handler.postDelayed(offlineFront(), OFFLINE_FRONT_MS)
    }
}

/** Eigenständig ohne HA (ab 2.03): Ersatz-Dashboard mit einer Ansicht „Thermostat“ statt des Dashboards. */
internal var standalone = false; private set

internal fun MainActivity.enterStandalone() {
    if (standalone) return
    standalone = true
    thermoDialog?.dismiss()
    MoreInfo.current?.dismiss()
    AppLog.add("Thermostat: ohne HA eigenständig (Dashboard aus)")
    config = standaloneConfig(config)
    viewIndex = 0; viewExplicit = false; lastSwipeDir = 0; navPending = true
    render(true)
}

internal fun MainActivity.leaveStandalone() {
    if (!standalone) return
    standalone = false
    AppLog.add("Thermostat: HA wieder da, Dashboard an")
    config = try { if (configJson.isEmpty()) null else JSONObject(configJson) } catch (_: Exception) { null }
    viewIndex = firstMain() ?: 0; viewExplicit = false; lastSwipeDir = 0; navPending = true
    render(true)
}

/** Eine Ansicht mit der Thermostat-Karte der lokalen Entität; Theme der ersten Dashboard-Ansicht bleibt. */
internal fun standaloneConfig(real: JSONObject?): JSONObject {
    val vs = real?.optJSONArray("views")
    val theme = vs?.let { a -> (0 until a.length()).asSequence().mapNotNull { a.optJSONObject(it)?.optString("theme")?.ifEmpty { null } }.firstOrNull() }
    val card = JSONObject().put("type", "thermostat").put("entity", LocalThermostat.LOCAL_ID)
        .put("features", JSONArray()
            .put(JSONObject().put("type", "climate-hvac-modes").put("hvac_modes", JSONArray(listOf("heat", "off"))))
            .put(JSONObject().put("type", "climate-preset-modes").put("style", "icons").put("preset_modes", JSONArray(LocalThermostat.MODES))))
    val view = JSONObject().put("title", I18n.s(R.string.settings_thermostat)).put("path", "thermostat").put("icon", "mdi:thermostat")
        .put("cards", JSONArray().put(card))
    theme?.let { view.put("theme", it) }
    return JSONObject().put("title", I18n.s(R.string.settings_thermostat)).put("views", JSONArray().put(view))
}

private var offlineRunnable: Runnable? = null
private var offlinePending = false

private fun MainActivity.offlineFront(): Runnable = offlineRunnable ?: Runnable {
    offlinePending = false
    // ab 3.4.12a1: statt des Ersatz-Dashboards die Lokale Steuerung (Thermostat, Relais, Timer)
    // ab 3.4.12b1: eigene Einstellung „Bei HA-Ausfall“ (nicht mehr ans Thermostat gebunden); Bildschirm nur auf Wunsch an
    if (!connected && LocalRelays.offlineLocal() && (LocalRelays.offlineOwn() || localHasControls())) {
        if (LocalRelays.offlineWakes()) Screen.setOn(true, I18n.s(R.string.local_title))
        showLocal("ohne HA", auto = true)
    }
}.also { offlineRunnable = it }

/** Am Display geänderter Zeitplan / Voreinstellungen an die Integration (vorgemerkt bis zur Verbindung). */
internal fun MainActivity.sendThermoPending() {
    val c = client ?: return
    if (!registered || deviceId.isEmpty()) return
    val p = LocalThermostat.pending()
    if (p.length() == 0) return
    c.request(JSONObject(p.toString()).put("type", "hapanel/device/thermostat").put("device_id", deviceId)) { ok, msg ->
        if (ok) LocalThermostat.clearPending()
        else AppLog.add("Thermostat: Zeitplan nicht übernommen: ${msg.optJSONObject("error")?.optString("message")}")
    }
}

private fun preset(p: String) = when (p) {
    "comfort" -> I18n.s(R.string.settings_comfort)
    "eco" -> I18n.s(R.string.settings_eco)
    "sleep" -> I18n.s(R.string.settings_sleep)
    "away" -> I18n.s(R.string.settings_away)
    "none" -> I18n.s(R.string.settings_nothing)
    else -> p
}

/** Ansicht „Thermostat“: Karte der lokalen Entität, Messwert-Quelle, Zeitplan heute, Bearbeiten. */
internal fun MainActivity.showThermostat(auto: Boolean = false) {
    if (!LocalThermostat.enabled) { notify(I18n.s(R.string.settings_thermostat_disabled), 4000, error = false); return }
    thermoDialog?.let { thermoAuto = thermoAuto && auto; return }
    thermoAuto = auto
    val d = HaDialog(this, I18n.s(R.string.settings_thermostat), if (auto) I18n.s(R.string.settings_thermostat_offline) else null, heightFraction = 0.9f)
    val p = Panel(this).apply { userId = panel.userId }
    thermoPanel = p
    val card = JSONObject().put("type", "thermostat").put("entity", LocalThermostat.LOCAL_ID)
        .put("features", JSONArray()
            .put(JSONObject().put("type", "climate-hvac-modes").put("hvac_modes", JSONArray(listOf("heat", "off"))))
            .put(JSONObject().put("type", "climate-preset-modes").put("style", "icons").put("preset_modes", JSONArray(LocalThermostat.MODES))))
    d.content.setPadding(dpi(16), dpi(8), dpi(16), dpi(16))
    d.content.addView(ThermostatCard(p, card, bare = true), LinearLayout.LayoutParams(MATCH, WRAP))
    val info = TextView(this).apply { haFont("m", 14f); setTextColor(C.DIM); setPadding(0, dpi(12), 0, 0) }
    val today = TextView(this).apply { haFont("m", 14f); setTextColor(C.TEXT); setPadding(0, dpi(8), 0, 0) }
    d.content.addView(info); d.content.addView(today)
    val refresh = {
        val m = LocalThermostat.current()
        val src = when (m?.source) { "ble" -> m.ageS?.let { I18n.s(R.string.settings_sensor_age, I18n.s(R.string.settings_bluetooth_sensor), if (it < 120) "$it s" else "${it / 60} min") } ?: I18n.s(R.string.settings_bluetooth_sensor); "ha" -> I18n.s(R.string.settings_ha_sensor); "display" -> I18n.s(R.string.settings_display_sensor); else -> I18n.s(R.string.settings_no_measurement) }
        info.text = I18n.s(R.string.settings_measurement, src) + (BleSensor.problem?.let { " · Bluetooth: $it" } ?: "")
        val day = LocalThermostat.DAYS[(java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7]
        val blocks = LocalThermostat.blocks(day)
        today.text = I18n.s(R.string.settings_today_schedule, (if (blocks.isEmpty()) I18n.s(R.string.settings_all_day, preset(LocalThermostat.config().optString("default", "sleep")))
            else blocks.joinToString(" · ") { "${it.first}–${it.second} ${preset(it.third)}" })) +
            I18n.s(R.string.settings_otherwise, preset(LocalThermostat.config().optString("default", "sleep")))
    }
    refresh()
    val l: () -> Unit = { handler.post { refresh() } }
    LocalThermostat.addListener(l)
    d.footerAction(I18n.s(R.string.settings_schedule), false, start = true) { showScheduleEditor() }
    d.footerAction(I18n.s(R.string.close), true) { d.dismiss() }
    d.onDismiss = { LocalThermostat.removeListener(l); p.clear(); thermoPanel = null; thermoDialog = null; thermoAuto = false }
    thermoDialog = d
    d.show()
}

private fun times(): List<String> = (0..96).map { val m = it * 15; "%02d:%02d".format(m / 60, m % 60) }

/** Zeitplan und Voreinstellungen am Display bearbeiten (gilt sofort, geht an die Integration). */
internal fun MainActivity.showScheduleEditor() {
    val cfg = LocalThermostat.config()
    val editable = LocalThermostat.scheduleEditable
    val sched = JSONObject((cfg.optJSONObject("schedule") ?: JSONObject()).toString())
    val presets = JSONObject((cfg.optJSONObject("presets") ?: JSONObject().put("comfort", 22.0).put("eco", 19.0).put("sleep", 18.0).put("away", 16.0)).toString())
    var default = cfg.optString("default", "sleep")
    val dayNames = listOf(I18n.s(R.string.settings_monday), I18n.s(R.string.settings_tuesday), I18n.s(R.string.settings_wednesday), I18n.s(R.string.settings_thursday), I18n.s(R.string.settings_friday), I18n.s(R.string.settings_saturday), I18n.s(R.string.settings_sunday))
    var day = LocalThermostat.DAYS[(java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7]
    val d = HaDialog(this, I18n.s(R.string.settings_schedule), if (editable) null else I18n.s(R.string.settings_schedule_helper), heightFraction = 0.9f)
    d.content.setPadding(dpi(16), dpi(8), dpi(16), dpi(16))
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    d.content.addView(body)

    fun blocks(): JSONArray = sched.optJSONArray(day) ?: JSONArray().also { sched.put(day, it) }
    fun row(vararg v: View, weights: List<Float>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        v.forEachIndexed { i, x -> addView(x, LinearLayout.LayoutParams(if (weights[i] > 0) 0 else WRAP, WRAP, weights[i]).apply { if (i > 0) marginStart = dpi(8) }) }
    }
    fun textButton(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; haFont("m", 14f); setTextColor(C.PRIMARY); gravity = Gravity.CENTER; minHeight = dpi(40); setPadding(dpi(8), 0, dpi(8), 0)
        background = HaUi.pressable(this@showScheduleEditor, C.PRIMARY, 0f); isClickable = true; setOnClickListener { onClick() }
    }
    fun build() {
        body.removeAllViews()
        // Voreinstellungen
        for (p in LocalThermostat.TEMPS) {
            val v = presets.optDouble(p, if (p == LocalThermostat.AWAY) 16.0 else 20.0)
            val value = TextView(this).apply { text = "%.1f °C".format(v); haFont("l", 16f); setTextColor(C.TEXT); gravity = Gravity.CENTER }
            body.addView(row(TextView(this).apply { text = preset(p); haFont("m", 14f); setTextColor(C.TEXT) },
                textButton("−") { presets.put(p, (v - 0.5).coerceAtLeast(5.0)); build() }, value,
                textButton("+") { presets.put(p, (v + 0.5).coerceAtMost(30.0)); build() }, weights = listOf(1f, 0f, 0f, 0f)))
        }
        val defSel = RowSelect(this).apply { set(I18n.s(R.string.settings_outside_blocks), default, LocalThermostat.PRESETS, ::preset) { default = it; build() } }
        body.addView(defSel, LinearLayout.LayoutParams(MATCH, dpi(56)).apply { topMargin = dpi(8) })
        if (!editable) return
        val daySel = RowSelect(this).apply { set(I18n.s(R.string.settings_day), day, LocalThermostat.DAYS, { dayNames[LocalThermostat.DAYS.indexOf(it)] }) { day = it; build() } }
        body.addView(daySel, LinearLayout.LayoutParams(MATCH, dpi(56)).apply { topMargin = dpi(16) })
        val a = blocks()
        for (i in 0 until a.length()) {
            val b = a.optJSONArray(i) ?: continue
            val from = RowSelect(this).apply { set(I18n.s(R.string.settings_from), b.optString(0), times().dropLast(1), { it }) { b.put(0, it); build() } }
            val to = RowSelect(this).apply { set(I18n.s(R.string.settings_to), b.optString(1), times().drop(1), { it }) { b.put(1, it); build() } }
            val pr = RowSelect(this).apply { set(I18n.s(R.string.settings_preset), b.optString(2), LocalThermostat.PRESETS, ::preset) { b.put(2, it); build() } }
            val del = textButton("✕") { a.remove(i); build() }
            body.addView(row(from, to, pr, del, weights = listOf(1f, 1f, 1.4f, 0f)), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(8) })
        }
        body.addView(row(
            textButton(I18n.s(R.string.settings_add_block)) {
                val last = a.optJSONArray(a.length() - 1)
                val start = last?.optString(1) ?: "06:00"
                if (start < "24:00") {
                    val h = minOf(24, start.substring(0, 2).toInt() + 2)
                    a.put(JSONArray(listOf(start, if (h == 24) "24:00" else "%02d:%s".format(h, start.substring(3)), "comfort")))
                }
                build()
            },
            textButton(I18n.s(R.string.settings_weekdays)) { for (dd in LocalThermostat.DAYS.take(5)) if (dd != day) sched.put(dd, JSONArray(a.toString())); notify(I18n.s(R.string.settings_copied_weekdays), 2000, error = false) },
            textButton(I18n.s(R.string.settings_all_days)) { for (dd in LocalThermostat.DAYS) if (dd != day) sched.put(dd, JSONArray(a.toString())); notify(I18n.s(R.string.settings_copied_days), 2000, error = false) },
            weights = listOf(0f, 0f, 0f)), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(8) })
    }
    build()
    d.footerAction(I18n.s(R.string.close), false) { d.dismiss() }
    d.footerAction(I18n.s(R.string.settings_save), true) {
        val err = cleanSchedule(sched)
        if (err != null) { notify(err, 4000); return@footerAction }
        LocalThermostat.editLocal(if (editable) sched else null, presets, default)
        d.dismiss()
    }
    d.show()
}

/** Blöcke je Tag sortieren und prüfen (von < bis, keine Überlappung); Fehlertext oder null. */
internal fun cleanSchedule(sched: JSONObject): String? {
    for (day in LocalThermostat.DAYS) {
        val a = sched.optJSONArray(day) ?: JSONArray().also { sched.put(day, it) }
        val list = (0 until a.length()).mapNotNull { a.optJSONArray(it) }.map { Triple(it.optString(0), it.optString(1), it.optString(2)) }.sortedBy { it.first }
        for (b in list) if (b.first >= b.second) return I18n.s(R.string.settings_empty_block, day, b.first, b.second)
        for (i in 1 until list.size) if (list[i].first < list[i - 1].second) return I18n.s(R.string.settings_overlap, day, "${list[i - 1].first}–${list[i - 1].second}", "${list[i].first}–${list[i].second}")
        sched.put(day, JSONArray(list.map { JSONArray(listOf(it.first, it.second, it.third)) }))
    }
    return null
}
