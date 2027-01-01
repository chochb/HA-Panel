package io.github.chochb.hapanel

import android.graphics.Color
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

// Anmeldung bei der Integration und Aufträge von dort (Theme, Kopfzeile, Modus, Nacht, Dashboard, Hardware-Ereignisse), aus MainActivity ausgelagert (HP-061).

internal fun MainActivity.registerDevice(c: HaClient, withCaps: Boolean = true, level: Int = if (withCaps) 5 else 0) {
    val dm = resources.displayMetrics
    val id = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "unbekannt"
    // ab 2.32: profile name instead of the Android model (NSPanel Pro reports the board name „px30_evb“)
    val name = prefs.getString("name", "")?.ifEmpty { null } ?: "${Hardware.modelId} · $dashboard"
    val payload = JSONObject().put("type", "hapanel/device/subscribe").put("device_id", id).put("name", name)
        .put("model", Hardware.modelId).put("width", dm.widthPixels).put("height", dm.heightPixels)
        .put("density", dm.density.toDouble()).put("app_version", BuildConfigLite.VERSION).put("dashboard", homeDashboard)
    deviceId = id
    if (withCaps) payload.put("theme", Theme.stateJson())   // ab Integration 0.7.0; aeltere lehnt ab -> ohne erneut
    if (level >= 2) payload.put("network", Stats.network()).put("takes_over", org.json.JSONArray(Stats.takesOver(this)))   // ab Integration 0.9.0
    if (level >= 5) payload.put("hardware", Stats.hardware(this))   // ab Integration 0.26.0 (ältere lehnt ab -> Stufe tiefer)
    hardwareOk = false
    // ab Integration 0.15.0: Schlüssel des Displays ("" = noch keiner; die Integration gibt ihn bei Freigabe aus)
    if (level >= 3) payload.put("key", prefs.getString(PANEL_KEY, "") ?: "")
    // ab Integration 0.18: Zugangsart, damit die Integration einen Refresh-Token ausstellt bzw. prüft
    if (level >= 4) payload.put("login", JSONObject().put("type", when { !auth.usesRefresh -> "token"; auth.broken -> "broken"; else -> "refresh" })
        .put("client_id", auth.clientId).put("hash", auth.refreshHash()))
    if (withCaps) try { payload.put("capabilities", Capabilities.build(this)) } catch (e: Exception) { AppLog.add("Faehigkeiten nicht lesbar: ${e.message}") }
    c.subscribe(payload, onResult = { ok, msg ->
        // aeltere Integration kennt "capabilities" nicht: ohne erneut anmelden
        if (!ok && withCaps && msg.optJSONObject("error")?.optString("code") == "invalid_format") {
            AppLog.add(when { level >= 5 -> "Integration kennt Geraeteangaben nicht - Anmeldung ohne"; level >= 4 -> "Integration kennt Zugangsart nicht - Anmeldung ohne"; level >= 3 -> "Integration kennt Schluessel nicht - Anmeldung ohne"; level >= 2 -> "Integration kennt Netz/Uebernahmen nicht - Anmeldung ohne"; else -> "Integration kennt Faehigkeiten nicht - Anmeldung ohne" })
            handler.post { if (client === c && connected) { if (level >= 2) registerDevice(c, true, level - 1) else registerDevice(c, false) } }
            return@subscribe
        }
        // ab 1.72: vorgemerkte Änderungen der Einstellungsseite gelten vor den gespeicherten Werten der Integration
        val result = overlayPending(msg.optJSONObject("result"))
        // Schlüssel beim Übergang eines bekannten Displays (Integration 0.15.0)
        result?.optString("key")?.ifEmpty { null }?.let { k -> prefs.edit().putString(PANEL_KEY, k).commit(); AppLog.add("Schluessel von der Integration erhalten") }
        // noch nicht freigegeben: kein Gerät, keine Aufträge – auf das Ereignis „approved“ warten
        if (ok && result?.optBoolean("pending") == true) {
            val text = if (result.optString("reason") == "key") I18n.s(R.string.approve_key)
                else I18n.s(R.string.approve_wait)
            runOnUiThread { notify(text, 120_000, error = false) }
            return@subscribe
        }
        if (ok && level >= 5) { hardwareOk = true; handler.postDelayed(reportHw, 1000) }
        if (ok) handler.post { if (client === c) { registered = true; sendPendingSettings(); sendThermoPending(); thermoWatchSensor(); checkUpdate(false); lastHealth = null; handler.postDelayed({ reportHealth() }, 2000) } }
        AppLog.add(if (ok) "bei der Integration angemeldet" else "Integration nicht verfuegbar: ${msg.optJSONObject("error")?.optString("message")}")
        if (ok) loadCustomIcons(c)
        // Hell/Dunkel je Display (ab Integration 0.18)
        result?.optString("mode")?.ifEmpty { null }?.let { m -> applyMode(m) }
        // Grundtheme je Display (ab Integration 0.23)
        result?.takeIf { it.has("theme") }?.let { r -> applyProfileTheme(r.optString("theme")) }
        // Titelleiste je Display (ab Integration 0.22)
        result?.takeIf { it.has("header") }?.let { r -> applyHeader(r.optBoolean("header", true)) }
        // Schalter „Dunkelmodus“ der Integration (ab 0.8.2) steht in der Anmeldeantwort
        result?.takeIf { it.has("night") }?.let { applyNight(c, it.optBoolean("night"), null) }
        // Bildschirm: gespeicherte Einstellungen der Integration übernehmen, dann Zustand melden (ab Integration 0.10)
        result?.takeIf { it.has("screen") }?.let { r -> runOnUiThread { (r.optJSONObject("screen") ?: JSONObject()).let { Screen.configure(it); SettingsLock.configure(it) } } }
        // ab 3.1b9: Modus des Displays (Integration ab 3.0.1b9)
        result?.optJSONObject("op_mode")?.let { m ->
            OpMode.sender = { mode, minutes -> sendOpMode(mode, minutes) }
            OpMode.personSender = { id -> sendPerson(id) }
            OpMode.onChange = { if (viewIndex == SETTINGS_INDEX) refreshSettingsPage() }
            SettingsLock.onChange = { runOnUiThread { enforceSettingsLock(); if (viewIndex != SETTINGS_INDEX) render() } }
            runOnUiThread { OpMode.apply(m) }
        }
        // ab 2.13 (HP-095): Bluetooth-Proxy laut Integration (ab 0.54.0), danach Zustand melden
        result?.optJSONObject("bt_proxy")?.let { b -> BtProxy.configure(this, b); handler.postDelayed({ reportBtProxy() }, 1500) }
        // ab 3.4.11b2: Sendspin-Player laut Integration (ab 3.3.3b2); ältere Integration schickt nichts → bleibt wie gespeichert
        result?.optJSONObject("sendspin")?.let { s -> runOnUiThread { sendspin.configure(s) } }
        // ab 3.4.12b3: WebRTC laut Integration (ab 3.3.4b3); fehlt es, meldet das Display seinen Stand (want) –
        // so bleibt WebRTC an, wo es schon unter 3.4.11b3 genutzt wird
        if (ok) {
            val w = result?.optJSONObject("webrtc")
            handler.post {
                if (w != null && w.has("enabled")) { if (!WebRtcLibrary.setEnabled(this, w.optBoolean("enabled"))) reportWebRtc() }
                else reportWebRtc(want = WebRtcLibrary.enabled(this))
            }
        }
        // HA laedt eigene Integrationen nach dem Start verzoegert: spaeter erneut versuchen
        if (!ok) handler.postDelayed({ if (client === c && connected) registerDevice(c) }, 30_000)
    }) { ev ->
        when (ev.optString("type")) {
            // Freigabe in HA: Schlüssel speichern und damit neu anmelden
            "approved" -> {
                prefs.edit().putString(PANEL_KEY, ev.optString("key")).commit()
                AppLog.add("In Home Assistant freigegeben")
                handler.post { if (client === c && connected) { runOnUiThread { notify("In Home Assistant freigegeben", 4000, error = false) }; registerDevice(c) } }
            }
            "rejected" -> runOnUiThread { notify("In Home Assistant abgelehnt") }
            "set_mode" -> applyMode(ev.optString("mode"))
            // ab 3.1b9: Modus gewechselt (Integration ab 3.0.1b9)
            "op_mode" -> runOnUiThread { OpMode.apply(ev) }
            "set_header" -> applyHeader(ev.optBoolean("show", true))
            "set_theme" -> applyProfileTheme(ev.optString("theme"))
            // neuer Zugang (Refresh-Token) von der Integration; die laufende Verbindung bleibt, die nächste nutzt ihn
            "set_login" -> {
                val rt = ev.optString("refresh_token"); val cid = ev.optString("client_id")
                val ok = rt.isNotEmpty() && cid.isNotEmpty()
                if (ok) { auth.setLogin(rt, cid); AppLog.add("Neuer Zugang von der Integration") }
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
            }
            "set_dashboard" -> setDashboard(ev)
            "set_night" -> setNight(ev)
            "icons_updated" -> loadCustomIcons(c)
            // ab 1.54 (HP-047): adb ein/aus auf Auftrag der Integration, danach Zustand melden
            "set_adb" -> {
                val ok = AdbCtl.set(this, ev.optBoolean("enabled"))
                AppLog.add("adb " + (if (ev.optBoolean("enabled")) "ein" else "aus") + (if (ok) "" else " – nicht erlaubt"))
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
                handler.postDelayed({ reportAdb() }, 500)
            }
            // ab 1.89 (HP-080): Taste „App neu starten“ der Integration (ab 0.43.0)
            "restart_app" -> {
                AppLog.add("Neustart (Integration)")
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
                handler.postDelayed({ runOnUiThread { restartApp(log = false) } }, 500)
            }
            // ab 2.43 (#28): Taste „Android-Einstellungen“ der Integration (ab 2.2.3)
            "open_android_settings" -> {
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
                runOnUiThread { openAndroidSettings() }
            }
            // ab 1.57 (HP-040): Relais schalten (relay ab 0), danach Zustand melden
            "set_relay" -> {
                val ok = Hardware.setRelay(ev.optInt("relay", -1), ev.optBoolean("on"))
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
            }
            // ab 3.4b1: Tasten-LED schalten (led ab 0), danach Zustand melden (Integration ab 3.2.0b1)
            "set_led" -> {
                val ok = Hardware.setLed(ev.optInt("led", -1), ev.optBoolean("on"))
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
            }
            // ab 1.93 (HP-083): Thermostat auf dem Display (Integration ab 0.45.0)
            "set_thermostat_config" -> runOnUiThread { ev.optJSONObject("config")?.let { LocalThermostat.setConfig(it) }; thermoWatchSensor() }
            "set_thermostat" -> runOnUiThread {
                val ok = LocalThermostat.set(ev.optString("mode").ifEmpty { null }, ev.optString("preset").ifEmpty { null },
                    if (ev.has("target")) ev.optDouble("target") else null, "ha")
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
            }
            // ab 2.13 (HP-095): Bluetooth-Proxy (ESPHome-API) ein/aus, Name (Integration ab 0.54.0)
            "set_bt_proxy" -> {
                BtProxy.configure(this, ev)
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
                handler.postDelayed({ reportBtProxy() }, 1500)
            }
            // ab 3.4.11b2: Sendspin-Player ein/aus, Kopplung, Server (Integration ab 3.3.3b2)
            "set_sendspin" -> runOnUiThread { sendspin.configure(ev) }
            // ab 3.4.12b3: WebRTC ein/aus, Modul laden/löschen (Integration ab 3.3.4b3)
            "set_webrtc" -> runOnUiThread {
                val changed = ev.has("enabled") && WebRtcLibrary.setEnabled(this, ev.optBoolean("enabled"))
                when (ev.optString("action")) {
                    "download" -> if (WebRtcLibrary.enabled(this)) WebRtcLibrary.prepare(this, force = true) {}
                    "delete" -> WebRtcLibrary.delete(this)
                    else -> if (!changed) reportWebRtc()
                }
            }
            // ab 1.94 (HP-085): Sprachassistent (Integration ab 0.46.0)
            "voice_config" -> runOnUiThread { ev.optJSONObject("config")?.let { Voice.configure(it) }; VoiceTimers.resend() }
            // ab 3.2b1 (HA-Panel#48): Ton vorhören aus der Konfigseite
            "voice_preview" -> runOnUiThread { Voice.preview(ev.optString("tone", "blip"), ev.optInt("volume", 70)) }
            // ab 2.16 (HP-043): Bildschirmschoner (Integration ab 0.55.0)
            "saver_config" -> runOnUiThread { ev.optJSONObject("config")?.let { Saver.configure(this, it) } }
            // ab 2.29b10: Konfigseite „Neues Bild“ / „Passt nicht“ (Integration ab 0.61.0b9)
            "saver_next" -> runOnUiThread { Saver.next(ev.optBoolean("ban")) }
            // ab 2.30b6: Wetter testen (Integration ab 0.63.0b7)
            // ab 2.32b3: Tageszeit testen (Integration ab 1.1.0b3, Schlüssel phase)
            // ab 3.3.8b1: Vorschau des Schoners für die Konfigseite (Integration ab 3.1.7b1), Antwort als Bild
            "saver_preview" -> runOnUiThread {
                val rid = ev.optString("request_id")
                Saver.preview(this, ev.optJSONObject("config"), ev.optString("weather").ifEmpty { null }, ev.optString("phase").ifEmpty { null }) { img, note ->
                    val m = JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", img != null)
                    img?.let { m.put("image", it) }
                    note?.let { m.put("error_key", it) }
                    c.request(m) { _, _ -> }
                }
            }
            "saver_test" -> runOnUiThread { if (ev.has("phase")) Saver.testTimeOfDay(ev.optString("phase")) else Saver.testWeather(ev.optString("weather")) }
            // ab 2.35: automatisches Dashboard neu berechnet (Integration ab 1.4.0)
            // ab 2.35b3: nur Live-Karten (Grafit) eines Dashboards neu (Integration ab 1.4.0b4)
            "dashboard_live" -> runOnUiThread { ev.optJSONObject("cards")?.let { Grafit.update(ev.optString("url_path"), it) } }
            "dashboard_updated" -> runOnUiThread {
                val a = ev.optJSONArray("url_paths") ?: org.json.JSONArray()
                (0 until a.length()).forEach { onLayoutChanged(a.optString(it)) }
            }
            // ab 2.29 (HP-108): Gesten-Builder der Integration (ab 0.61.0)
            "set_gestures" -> runOnUiThread {
                val a = ev.optJSONArray("gestures") ?: org.json.JSONArray()
                Gestures.save((0 until a.length()).mapNotNull { Gestures.Combo.of(a.optJSONObject(it)) }, remote = true)
                // ab 2.34: Tastenbelegung (Integration ab 1.3.0)
                ev.optJSONArray("keys")?.let { k -> Gestures.saveKeys((0 until k.length()).mapNotNull { Gestures.KeyBind.of(k.optJSONObject(it)) }) }
                // ab 3.4.8a1: Gesten im Schoner aus derselben Liste (Integration ab 3.2.9a12; fehlt der Schlüssel, gilt die alte Belegung)
                Gestures.saveSaver(ev.optJSONArray("saver_gestures")?.let { s -> (0 until s.length()).mapNotNull { Gestures.Combo.of(s.optJSONObject(it)) } })
                if (viewIndex == SETTINGS_INDEX) refreshSettingsPage()
            }
            "voice_event" -> runOnUiThread { onVoiceEvent(ev) }
            // ab 2.29 (HP-106): Spracheingabe für Textfelder (Integration ab 0.61.0)
            "dictate_event" -> runOnUiThread { Dictate.onEvent(ev) }
            "voice_announce" -> runOnUiThread { onVoiceAnnounce(ev) }
            // ab 3.4b1: Sprach-Timer (Integration ab 3.2.0b1)
            "voice_timer" -> runOnUiThread { VoiceTimers.onEvent(this, ev) }
            // ab 3.4.6rc4: lokaler Timer per Aktion hapanel.start_timer bzw. Taste an einem gespiegelten Timer (Integration ab 3.2.7b3)
            "timer_start" -> runOnUiThread { VoiceTimers.startLocal(ev.optInt("duration", 300), ev.optString("name")) }
            // ab 3.4.8b3: Aktionen hapanel.navigate (Int#72) und hapanel.show_camera (Int#73), Integration ab 3.2.9b1
            "navigate" -> runOnUiThread { RemoteNav.go(this, ev.optString("path"), ev.optInt("return_after", 0)) }
            "show_camera" -> runOnUiThread {
                val cam = ev.optString("entity_id")
                if (cam.startsWith("camera.") && panelReady) CameraFull.showRemote(panel, cam, ev.optInt("duration", 0), ev.optString("tag"))
            }
            "timer_action" -> runOnUiThread {
                VoiceTimers.localAction(ev.optString("id"), ev.optString("action"), if (ev.has("duration")) ev.optInt("duration") else null)
            }
            // ab 1.93 (HP-086): in HA abgewählte Funktionen (Integration ab 0.45.0)
            // ab 2.32: threshold of a reflectance proximity sensor (NSPanel Pro; Integration ab 1.1.0)
            "set_proximity" -> {
                Hardware.setProximityDelta(ev.optInt("delta", Reflectance.DEFAULT_DELTA))
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
            }
            // ab 2.37b1: camera as motion sensor (Integration ab 2.1.0)
            "set_camera" -> {
                MotionCam.configure(ev)
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
            }
            // ab 2.47b2 (HP-117): Android-eigenes Laden stoppen/starten (Integration ab 2.4.0b3, braucht Kernel-Schalter/root)
            "set_charging" -> {
                val on = ev.optBoolean("enabled", true)
                Thread({
                    val ok = ChargeCtl.set(on)
                    Hardware.onChange?.invoke()
                    Handler(Looper.getMainLooper()).post {
                        ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
                    }
                }, "ChargeCtl").start()
            }
            // ab 2.32: hardware report for new devices (Integration ab 1.1.0: diagnostics download)
            "hw_report" -> {
                val rep = try { HwReport.build(this) } catch (e: Exception) { JSONObject().put("error", e.toString()) }
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true).put("report", rep)) { _, _ -> } }
            }
            // ab 3.1b6: Diagnose-Bericht (App-Log, Abstürze, Zustand) für den HA-Diagnose-Download (Integration ab 3.0.1b6)
            "diag_report" -> {
                val rep = try { DiagReport.build(this) } catch (e: Exception) { JSONObject().put("error", e.toString()) }
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true).put("report", rep)) { _, _ -> } }
            }
            // ab 3.1b7: Protokoll „ausführlich“ (Integration ab 3.0.1b8, folgt HAs „Debug-Protokollierung aktivieren“)
            "set_debug" -> AppLog.setVerbose(ev.optBoolean("enabled"))
            "set_features" -> {
                Hardware.setOff((0 until (ev.optJSONArray("off")?.length() ?: 0)).map { ev.getJSONArray("off").optString(it) })
                // ab 3.4.12a1: Relais der Lokalen Steuerung (Integration ab 3.3.4a1)
                LocalRelays.apply(ev.optJSONObject("local"))
            }
            // ab 1.76 (HP-074/HP-075): Mitteilungen und Live-Aktivitäten (Integration ab 0.41.0)
            "notify" -> runOnUiThread { Notifications.add(ev.optJSONObject("notification")) }
            "notify_clear" -> runOnUiThread { Notifications.clear(ev.optString("tag")); CameraFull.clearRemote(ev.optString("tag")) }
            "notify_sync" -> runOnUiThread {
                // ab 2.28: Dynamic-Badge-Einstellungen aus der Integration (0.59.0); ältere senden keine
                Notifications.applyDyn(ev.optJSONObject("badges"))
                Notifications.sync(ev.optJSONArray("notifications"), if (ev.has("mute")) ev.optLong("mute") else null)
            }
            "notify_badges" -> runOnUiThread { Notifications.applyDyn(ev.optJSONObject("badges")) }
            // ab 2.47 (HP-118): Anwesenheit (Integration ab 2.4.0)
            "presence" -> runOnUiThread { Presence.apply(ev) }
            // ab 1.82: Schalter „Mitteilungen stumm“ (Integration ab 0.42.0)
            "notify_mute" -> runOnUiThread { Notifications.setMute(ev.optLong("mute"), report = false) }
            "set_screen" -> runOnUiThread {
                Screen.configure(ev)
                SettingsLock.configure(ev)  // ab 3.3.2b6 (#56)
                Hardware.configure(ev)  // ab 3.3.2b7 (#53): Temperaturkorrektur
                ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
            }
        }
    }
}

/** ab 3.1b9: Modus umschalten (Schnellwahl, Einstellungsseite); minutes = vorübergehend. */
internal fun MainActivity.sendOpMode(mode: String, minutes: Int?) {
    val c = client ?: return
    if (deviceId.isEmpty() || !registered) return
    val p = JSONObject().put("type", "hapanel/device/mode").put("device_id", deviceId).put("mode_id", mode)
    if (minutes != null) p.put("minutes", minutes)
    c.request(p) { ok, msg -> if (!ok) AppLog.add("Modus nicht gesetzt: ${msg.optJSONObject("error")?.optString("message")}") }
}

/** ab 3.1b9: Schnellwahl – Modus wählen, danach Dauer (dauerhaft, 1 h, 3 h, 8 h). */
internal fun MainActivity.pickOpMode() {
    if (!OpMode.known) { notify(I18n.s(R.string.mode_unavailable), 4000, error = false); return }
    val ms = OpMode.modes
    HaUi.choose(this, I18n.s(R.string.mode_title), ms.map { it.name }, ms.map { it.icon }, ms.indexOfFirst { it.id == OpMode.id }) { i ->
        val m = ms.getOrNull(i) ?: return@choose
        if (m.id == "standard") { OpMode.set(m.id); return@choose }
        val durations = listOf<Int?>(null, 60, 180, 480)
        val labels = listOf(I18n.s(R.string.mode_until_changed), I18n.s(R.string.mode_1h), I18n.s(R.string.mode_3h), I18n.s(R.string.mode_8h))
        HaUi.choose(this, m.name, labels, labels.map { "mdi:timer-outline" }, 0) { j -> OpMode.set(m.id, durations.getOrNull(j)) }
    }
}

/** ab 3.4.9a2: Benutzer wechseln (Integration ab 3.2.9a18, „hapanel/device/person“). */
internal fun MainActivity.sendPerson(id: String) {
    val c = client ?: return
    if (deviceId.isEmpty() || !registered) return
    c.request(JSONObject().put("type", "hapanel/device/person").put("device_id", deviceId).put("person_id", id)) { ok, msg ->
        if (!ok) AppLog.add("Benutzer nicht gesetzt: ${msg.optJSONObject("error")?.optString("message")}")
    }
}

/** ab 3.4.9a2: zu einem Benutzer wechseln; mehr Rechte (Einstellungszugang) als jetzt nur mit der Einstellungs-PIN. */
internal fun MainActivity.switchPerson(p: OpMode.Person) {
    if (p.id == OpMode.person?.id) return
    val now = OpMode.rank(OpMode.person?.access ?: OpMode.persons.firstOrNull()?.access ?: "always")
    if (OpMode.rank(p.access) > now && SettingsLock.hasPin) askSettingsPin(force = true) { OpMode.setPerson(p.id) } else OpMode.setPerson(p.id)
}

internal fun MainActivity.pickPerson() {
    val ps = OpMode.persons
    if (ps.size < 2) { notify(I18n.s(R.string.mode_unavailable), 4000, error = false); return }
    HaUi.choose(this, I18n.s(R.string.person_title), ps.map { it.name }, ps.map { it.icon }, ps.indexOfFirst { it.id == OpMode.person?.id }) { i ->
        ps.getOrNull(i)?.let { switchPerson(it) }
    }
}

internal fun MainActivity.cyclePerson() {
    val ps = OpMode.persons
    if (ps.size < 2) return
    val i = ps.indexOfFirst { it.id == OpMode.person?.id }
    switchPerson(ps[(i + 1).mod(ps.size)])
}

internal fun MainActivity.cycleOpMode() {
    val ms = OpMode.modes
    if (ms.isEmpty()) return
    val i = ms.indexOfFirst { it.id == OpMode.id }
    OpMode.set(ms[(i + 1).mod(ms.size)].id)
}

/** ab 3.4.9a2: Antippen des Symbols am Display – Modi und Benutzer in einer Liste. */
internal fun MainActivity.pickWho() {
    val withUser = OpMode.indicator.optBoolean("user", true) && OpMode.persons.size > 1
    val withMode = OpMode.indicator.optBoolean("mode", true) && OpMode.known
    if (withMode && !withUser) { pickOpMode(); return }
    if (withUser && !withMode) { pickPerson(); return }
    val ms = OpMode.modes; val ps = OpMode.persons
    val labels = ms.map { "${I18n.s(R.string.mode_title)}: ${it.name}" } + ps.map { "${I18n.s(R.string.person_title)}: ${it.name}" }
    val icons = ms.map { it.icon } + ps.map { it.icon }
    val sel = ms.indexOfFirst { it.id == OpMode.id }
    HaUi.choose(this, I18n.s(R.string.who_title), labels, icons, sel) { i ->
        if (i < ms.size) OpMode.set(ms[i].id) else ps.getOrNull(i - ms.size)?.let { switchPerson(it) }
    }
}

/** Tastendruck an die Integration (Ereignis-Entitäten); ältere Integration kennt den Befehl nicht. */
internal fun MainActivity.sendHwEvent(source: String, press: String) {
    val c = client ?: return
    if (deviceId.isEmpty()) return
    c.request(JSONObject().put("type", "hapanel/device/event").put("device_id", deviceId).put("source", source).put("press", press)) { _, _ -> }
}

/** Zustand des Bluetooth-Proxys an die Integration (eigene Meldung wie adb; ältere Integration lehnt sie ab). */
internal fun MainActivity.reportBtProxy(want: Boolean? = null) {
    val c = client ?: return
    if (deviceId.isEmpty() || !registered) return
    val st = BtProxy.state().put("esphome_voice", EspVoice.state())
    want?.let { st.put("want", it) }
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("bt_proxy", st)) { _, _ -> }
}

/** ab 3.4.11b2: Zustand des Sendspin-Players an die Integration {status, server, token}; false = nicht gesendet. */
internal fun MainActivity.reportSendspin(st: JSONObject): Boolean {
    val c = client ?: return false
    if (deviceId.isEmpty() || !registered) return false
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("sendspin", st)) { _, _ -> }
    return true
}

/** ab 3.4.12b3: WebRTC-Modul an die Integration {module, size_mb, error}; want = am Display umgeschaltet. */
internal fun MainActivity.reportWebRtc(want: Boolean? = null) {
    val c = client ?: return
    if (deviceId.isEmpty() || !registered) return
    val st = WebRtcLibrary.state(this)
    want?.let { st.put("want", it) }
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("webrtc", st)) { _, _ -> }
}

/** adb-Zustand an die Integration (eigene Meldung: ältere Integration lehnt „adb“ ab, ohne andere Werte zu verlieren). */
internal fun MainActivity.reportAdb() {
    val c = client ?: return
    if (deviceId.isEmpty()) return
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("adb", AdbCtl.state(this))) { _, _ -> }
}

/**
 * ab 3.3.4b7 (Int#56): sicherer Modus, letzter Absturz und fehlerhafte Karten an die Integration (Reparaturen in HA).
 * Eigene Meldung: ältere Integration (vor 3.1.3b6) lehnt „health“ ab, ohne andere Werte zu verlieren.
 */
internal fun MainActivity.reportHealth() {
    val c = client ?: return
    if (deviceId.isEmpty() || !registered) return
    val h = SafeMode.health(this)
    if (h.toString() == lastHealth) return
    lastHealth = h.toString()
    // Nur senden, wenn es etwas zu melden gibt – oder einmal zum Aufräumen nach einer Meldung. Integrationen vor
    // 3.1.3b6 kennen „health“ nicht und protokollierten sonst bei jedem Verbinden einen Fehler.
    val issue = SafeMode.hasIssue(h)
    if (!issue && !SafeMode.reported(this)) return
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("health", h)) { ok, _ ->
        if (!ok) return@request
        SafeMode.setReported(applicationContext, issue)
        if (h.has("crash")) SafeMode.crashReported(applicationContext)
    }
}

internal fun MainActivity.reportTheme() {
    val c = client ?: return
    if (deviceId.isEmpty()) return
    val st = Theme.stateJson()
    if (st.toString() == lastThemeState) return
    lastThemeState = st.toString()
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("theme", st)) { _, _ -> }
}

/** Zurück aus einer Unteransicht: back_path, sonst die zuletzt besuchte Hauptansicht. */
internal fun MainActivity.goBack(view: JSONObject) {
    val bp = view.optString("back_path").ifEmpty { null }
    if (bp != null) { navigate(bp); return }
    // a dashboard shown for now (panel from the Overview, key/gesture): back to the own one when there is no main view to go to
    if (tempDashboard != null && (!view.optBoolean("subview") || lastMain == viewIndex || firstMain() == null)) { leaveTempDashboard(); return }
    lastSwipeDir = 0; viewIndex = lastMain; viewExplicit = false; navPending = true; render()
}

/** Auswahl „Theme“ je Display aus der Integration (ab 0.23): Grundtheme wie das Profil-Theme im Browser. */
internal fun MainActivity.applyProfileTheme(name: String) {
    val n = name.ifEmpty { null }
    prefs.edit().putString("profile_theme", n).apply()
    runOnUiThread { if (Theme.setProfileTheme(n)) { AppLog.add("Theme von der Integration: ${n ?: "Profil"}"); reportTheme(); requestRender("grundtheme") } }
}

/** Schalter „Titelleiste“ je Display aus der Integration (ab Integration 0.22). */
internal fun MainActivity.applyHeader(show: Boolean) {
    if (prefs.getBoolean("header", true) == show && prefs.contains("header")) return
    prefs.edit().putBoolean("header", show).apply()
    AppLog.add("Titelleiste von der Integration: ${if (show) "an" else "aus"}")
    requestRender("titelleiste", rebuild = false)
}

/** Hell/Dunkel/Automatisch je Display aus der Integration (ab 0.18). */
internal fun MainActivity.applyMode(mode: String) {
    // speichern: beim nächsten Start gleich im richtigen Modus bauen (sonst Neuaufbau nach dem Anmelden)
    prefs.edit().putString("mode", mode).apply()
    runOnUiThread {
        if (Theme.setMode(mode)) { AppLog.add("Modus von der Integration: $mode"); reportTheme(); requestRender("modus") }
    }
}

/** Auftrag: Schalter „Dunkelmodus“ der Integration (gilt bei Theme-Modus Automatisch). */
internal fun MainActivity.setNight(ev: JSONObject) {
    val c = client ?: return
    applyNight(c, ev.optBoolean("dark"), ev.optString("request_id"))
}

internal fun MainActivity.applyNight(c: HaClient, dark: Boolean, requestId: String?) {
    prefs.edit().putBoolean("night", dark).apply()
    val visual = Theme.setNight(dark)
    if (visual) AppLog.add("Dunkelmodus von der Integration: ${if (dark) "an" else "aus"}")
    if (requestId != null) c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", requestId).put("ok", true)) { _, _ -> }
    reportTheme()
    if (visual) requestRender("nacht")
}

/** Fremdsymbole aus der Integration holen; bei Aenderung zwischenspeichern und neu aufbauen. */
internal fun MainActivity.loadCustomIcons(c: HaClient) {
    CustomIcons.load(c) { changed, json ->
        if (!changed) return@load
        prefs.edit().putString("custom_icons", json).apply()
        requestRender("fremdsymbole")
    }
}

/** Fehlerantwort: englischer Text (aeltere Integration zeigt ihn roh), dazu error_key und ggf. error_detail. */
internal fun MainActivity.errorReply(key: String, text: String, detail: String? = null): JSONObject =
    JSONObject().put("error", text).put("error_key", key).apply { if (!detail.isNullOrEmpty()) put("error_detail", detail) }

/** render_result schicken; lehnt eine aeltere Integration error_key/error_detail ab (invalid_format), ohne sie erneut. */
internal fun MainActivity.sendResult(c: HaClient, res: JSONObject) {
    c.request(res) { ok, msg ->
        if (!ok && res.has("error_key") && msg.optJSONObject("error")?.optString("code") == "invalid_format") {
            res.remove("error_key"); res.remove("error_detail"); res.remove("id")
            c.request(res) { _, _ -> }
        }
    }
}

/** Auftrag der Integration (Auswahl „Dashboard“): anderes Dashboard anzeigen (wie per adb --es dashboard). */
internal fun MainActivity.setDashboard(ev: JSONObject) {
    val c = client ?: return
    val path = ev.optString("url_path").trim()
    val res = JSONObject().put("type", "hapanel/device/render_result").put("request_id", ev.optString("request_id"))
    if (path.isEmpty()) {
        val e = errorReply("url_path_missing", "Dashboard path is missing")
        for (k in e.keys()) res.put(k, e.get(k))
        sendResult(c, res); return
    }
    c.request(res.put("ok", true).put("dashboard", path)) { _, _ -> }
    AppLog.add("Dashboard von der Integration: $path")
    handler.postDelayed({
        SafeMode.leave(this, "Dashboard von der Integration: $path")
        tempDashboard = null
        homeStash?.pages?.values?.forEach { it.panel.clear() }; homeStash = null
        prefs.edit().putString("dashboard", path).remove("layout").apply()
        stopClient()
        subscribedIds = emptySet()
        viewIndex = 0; viewExplicit = false
        loadCache()
        render(true)
        startClient()
    }, 300)
}
