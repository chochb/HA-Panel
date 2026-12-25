package io.github.chochb.hapanel

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import org.json.JSONObject
import java.util.UUID

// Sprachassistent (ab 1.94, HP-085): Anbindung von voice/Voice.kt an HA (Integration ab 0.46.0, „hapanel/device/voice“)
// und Wiedergabe der Antworten (TTS-Adresse aus „voice_event“ tts-end, ab 3.3.9b2 bei Streaming schon aus intent-progress) und Ansagen („voice_announce“).

private var session = ""
private var player: MediaPlayer? = null
private var keepTalking = false
private var answered = false
/** ab 3.3.9b2 (Int#62): Antwort läuft schon als Stream (intent-progress), tts-end wird übersprungen. */
private var streaming = false
private var intentDone = false
private var streamDone = false
private var endUrl: String? = null
private var runEnded = false
/** ab 3.2b5: Aktivwort der laufenden Unterhaltung (Rückfragen bleiben beim selben Assistenten, Ton und Farbe). */
private var sessionWake: String? = null
/** ab 3.4.2b2: laufende Sitzung geht über die ESPHome-API (HA-Satellit des ESPHome-Geräts) statt über die Integration. */
private var viaEsp = false

internal fun MainActivity.setupVoice() {
    Voice.onWake = { ww -> AppLog.add("Sprachassistent: Aktivwort $ww erkannt"); voiceStart(ww) }
    Voice.onAudio = { b -> if (viaEsp) EspVoice.audio(b) else sendVoice("audio", JSONObject().put("data", Base64.encodeToString(b, Base64.NO_WRAP))) }
    Voice.onStreamTimeout = {
        AppLog.add("Sprachassistent: 15 s ohne Sprechende von HA, beende Zuhören")
        sendVoice("end")
        // ab 3.4.4b9: meldet HA danach nichts mehr, Sitzung nach 10 s selbst beenden (sonst Leuchtrand bis 70 s)
        val s = session
        handler.postDelayed({ if (session == s && s.isNotEmpty() && !answered) voiceGiveUp("keine Antwort von HA") }, 10_000)
    }
    // ab 3.4.2b2: Sprache über die ESPHome-API (Ereignisse im selben Format wie voice_event/voice_announce/voice_timer)
    EspVoice.onEvent = { name, data ->
        if (viaEsp && session.isNotEmpty()) {
            if (name == "disconnected") onVoiceEvent(JSONObject().put("session", session).put("event", "error")
                .put("data", JSONObject().put("code", "disconnected").put("message", "Home Assistant disconnected")))
            else onVoiceEvent(JSONObject().put("session", session).put("event", name).put("data", data))
        }
    }
    EspVoice.onAnnounce = { ev -> onVoiceAnnounce(ev) }
    EspVoice.onTimer = { ev -> VoiceTimers.onEvent(this, ev) }
    EspVoice.onChange = { reportBtProxy() }
    // ab 3.3.9b3 (Int#59): Ladestand des eigenen Aktivworts an die Integration (Name in der Auswahl, Reparatur)
    CustomWakeWord.onStatus = { st -> reportVoiceCustom(st) }
    Voice.start(applicationContext)
    // ab 2.29 (HP-106): Spracheingabe für Textfelder
    Dictate.send = { m ->
        val c = client
        if (c == null || !connected || deviceId.isEmpty()) false
        else { c.request(m.put("device_id", deviceId)) { _, _ -> }; true }
    }
    Dictate.notify = { notify(it, 5000) }
    VoiceIme.enable(applicationContext)  // ab 2.29b9: Mikro-Taste der Tastatur
}

/** Eigene Meldung: ältere Integration (vor 3.1.8b2) lehnt „voice_custom“ ab, ohne andere Werte zu verlieren. */
private fun MainActivity.reportVoiceCustom(st: CustomWakeWord.Status) {
    val c = client ?: return
    if (!connected || deviceId.isEmpty()) return
    c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("voice_custom",
        JSONObject().put("url", st.url).put("ok", st.ok).put("name", st.name).put("error", st.error))) { _, _ -> }
}

private fun MainActivity.sendVoice(op: String, extra: JSONObject = JSONObject()): Boolean {
    if (viaEsp) return when (op) {
        "start" -> EspVoice.start(sessionWake, extra.optBoolean("follow_up"), Voice.espAudio)
        "end" -> { EspVoice.end(); true }
        "done" -> { EspVoice.finished(); true }
        else -> false
    }
    val c = client ?: return false
    if (!connected || deviceId.isEmpty()) return false
    extra.put("type", "hapanel/device/voice").put("device_id", deviceId).put("op", op)
    if (session.isNotEmpty()) extra.put("session", session)
    c.request(extra) { _, _ -> }
    return true
}

/** Sitzung in HA starten: nach dem Aktivwort (wakeWord) oder für eine Rückfrage/Ansage mit Antwort (null). */
private fun MainActivity.voiceStart(wakeWord: String?, followUp: Boolean = false) {
    // ab 3.4.4b7: in der Pause keine Rückfrage/kein Gespräch aus HA (start_conversation, Ansage mit Antwort, keepTalking) –
    // sonst erschiene „Ich höre zu“ und HA startete einen Lauf ohne Ton. Im ESPHome-Weg ist announce_finished schon gemeldet,
    // HA wartet danach auf keine Sitzung.
    if (Voice.dnd) { AppLog.add("Sprachassistent: pausiert, kein Zuhören"); keepTalking = false; session = ""; Voice.idle(); VoiceOverlay.hide(); return }
    stopPlayer()
    sessionWake = if (followUp) sessionWake else wakeWord
    viaEsp = EspVoice.active
    if (!connected && !viaEsp) { notify(I18n.s(R.string.voice_no_connection), 4000); Voice.idle(); VoiceOverlay.hide(); return }
    session = UUID.randomUUID().toString()
    AppLog.add("Sprachassistent: Sitzung startet über ${if (viaEsp) "ESPHome" else "Integration"}" +
        (if (followUp) " (Rückfrage)" else if (wakeWord == null) " (Gespräch aus HA)" else ""))
    keepTalking = false
    answered = false
    streaming = false; intentDone = false; streamDone = false; endUrl = null; runEnded = false
    Screen.setOn(true, "voice")
    Voice.beep(sessionWake)
    if (!sendVoice("start", JSONObject().apply { sessionWake?.let { put("wake_word", it) }; if (followUp) put("follow_up", true) })) {
        AppLog.add("Sprachassistent: Sitzung konnte nicht starten"); session = ""; Voice.idle(); return
    }
    Voice.beginStream()
    // ab 3.2b3 (HA-Panel#48): optischer Hinweis (Leuchtrand/Blase), die Blase ersetzt die Hinweiszeile
    VoiceOverlay.show(this, VoiceOverlay.Phase.LISTEN, I18n.s(R.string.voice_listening), color = Voice.colorFor(sessionWake))
    if (!VoiceOverlay.bubbleOn) notify(I18n.s(R.string.voice_listening), 15_000, false)
}

/** „voice_event“ der Integration (Ereignisse der Assist-Pipeline). */
internal fun MainActivity.onVoiceEvent(ev: JSONObject) {
    if (ev.optString("session") != session) return
    val data = ev.optJSONObject("data") ?: JSONObject()
    val text = data.optString("text").takeIf { it.isNotEmpty() && it != "null" }
    when (ev.optString("event")) {
        "stt-vad-end" -> { Voice.endStream(); VoiceOverlay.show(this, VoiceOverlay.Phase.THINK) }
        "stt-end" -> {
            Voice.endStream()
            VoiceOverlay.show(this, VoiceOverlay.Phase.THINK, null, text?.let { "„$it“" })
            if (!VoiceOverlay.bubbleOn) text?.let { notify("„$it“", 10_000, false) }
        }
        // ab 3.3.9b2 (Int#62): Streaming-TTS – die Antwort spielt, während der Assistent noch schreibt
        "intent-progress" -> data.optString("url").takeIf { it.isNotEmpty() && it != "null" && !streaming }?.let { url ->
            streaming = true; answered = true
            VoiceOverlay.show(this, VoiceOverlay.Phase.ANSWER)
            play(listOf(url), failed = {
                // Stream nicht abspielbar (z. B. altes Android): auf die fertige Adresse aus tts-end warten
                AppLog.add("Sprachassistent: Stream nicht abspielbar, warte auf tts-end")
                streaming = false; answered = false
                val u = endUrl
                if (u != null) { answered = true; play(listOf(u)) { voiceAfter() } } else if (runEnded) voiceAfter()
            }) {
                streamDone = true
                if (intentDone) voiceAfter()
            }
        }
        "intent-end" -> {
            keepTalking = data.optBoolean("continue")
            intentDone = true
            VoiceOverlay.show(this, VoiceOverlay.Phase.ANSWER, null, text)
            if (!VoiceOverlay.bubbleOn) text?.let { notify(it, 15_000, false) }
            if (streaming && streamDone) voiceAfter()
        }
        "tts-end" -> data.optString("url").takeIf { it.isNotEmpty() && it != "null" }?.let { url ->
            endUrl = url
            if (streaming) return@let  // läuft schon als Stream
            answered = true
            play(listOf(url)) { voiceAfter() }
        }
        "run-end" -> { runEnded = true; if (!answered) voiceAfter() }
        "error" -> {
            AppLog.add("Sprachassistent: ${data.optString("code")} ${data.optString("message")}")
            val msg = I18n.s(R.string.voice_error, data.optString("message").ifEmpty { I18n.s(R.string.err_generic) })
            // Blase zeigt den Fehler selbst, sonst stünde er doppelt da (Emulator-Test 3.2b5)
            if (VoiceOverlay.bubbleOn) AppLog.add("Fehler: $msg") else notify(msg, 6000)
            Voice.endStream(); answered = true; keepTalking = false; voiceAfter()
            VoiceOverlay.show(this, VoiceOverlay.Phase.ERROR, null, msg)
            VoiceOverlay.hide(4000)
        }
    }
}

private fun MainActivity.voiceAfter() {
    // ESPHome: Antwort fertig gespielt (HA: tts_response_finished, wie Voice PE nach der Wiedergabe)
    if (viaEsp && answered) EspVoice.finished()
    if (keepTalking) { keepTalking = false; voiceStart(null, followUp = true) } else {
        AppLog.add("Sprachassistent: Sitzung beendet"); session = ""; Voice.idle(); VoiceOverlay.hide(1200)
    }
}

/** ab 3.4.4b9: Sitzung ohne Antwort aufgeben – ESPHome-Lauf abbrechen, wieder auf das Aktivwort hören, Leuchtrand weg. */
private fun MainActivity.voiceGiveUp(why: String) {
    AppLog.add("Sprachassistent: Sitzung abgebrochen ($why)")
    if (viaEsp) EspVoice.abort() else sendVoice("end")
    session = ""; keepTalking = false
    Voice.idle(); VoiceOverlay.hide()
}

/** „voice_announce“: Ansage abspielen (assist_satellite.announce / start_conversation), danach „done“. */
internal fun MainActivity.onVoiceAnnounce(ev: JSONObject) {
    val urls = listOf(ev.optString("preannounce"), ev.optString("url")).filter { it.isNotEmpty() && it != "null" }
    val listen = ev.optBoolean("listen")
    Voice.hold()
    Screen.setOn(true, "voice")
    ev.optString("text").takeIf { it.isNotEmpty() && it != "null" }?.let { notify(it, 15_000, false) }
    // ab 3.4.2b3: nicht erreichbare Ansage meldet ESPHome „nicht erfolgreich“ statt nach Minuten „fertig“
    var ok = true
    play(urls, onError = { ok = false }) {
        if (ev.optBoolean("esphome")) EspVoice.finished(ok) else sendVoice("done")
        if (listen) voiceStart(null) else Voice.idle()
    }
}

private fun absolute(url: String): String = if (url.startsWith("http")) url else Images.baseUrl.trimEnd('/') + "/" + url.trimStart('/')

/** failed (ab 3.3.9b2): bei Fehler statt done aufrufen (nur eine Adresse, Streaming-Rückfall).
 *  onError (ab 3.4.2b3): je Adresse, die nicht spielt; Laden länger als 15 s gilt als Fehler. */
private fun MainActivity.play(urls: List<String>, failed: (() -> Unit)? = null, onError: (() -> Unit)? = null, done: () -> Unit) {
    stopPlayer()
    if (urls.isEmpty()) { done(); return }
    Voice.hold()
    val mp = MediaPlayer()
    player = mp
    var finished = false
    val next = {
        if (!finished) {
            finished = true
            if (player === mp) { player = null; runCatching { mp.release() } }
            handler.post { play(urls.drop(1), onError = onError, done = done) }
        }
    }
    var prepared = false
    val fail = {
        if (failed != null && !finished) { finished = true; if (player === mp) { player = null; runCatching { mp.release() } }; handler.post { failed() } }
        else if (!finished) { onError?.invoke(); next() }
    }
    try {
        mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        mp.setDataSource(absolute(urls[0]))
        mp.setOnPreparedListener { prepared = true; it.start() }
        mp.setOnCompletionListener { next() }
        mp.setOnErrorListener { _, what, extra ->
            AppLog.add("Sprachassistent: Wiedergabe $what/$extra")
            fail()
            true
        }
        mp.prepareAsync()
        handler.postDelayed({
            if (!prepared && !finished && player === mp) { AppLog.add("Sprachassistent: Wiedergabe lädt nicht (15 s)"); fail() }
        }, PREPARE_TIMEOUT_MS)
    } catch (e: Exception) {
        AppLog.add("Sprachassistent: Wiedergabe ${e.message}")
        if (failed != null) { finished = true; handler.post { failed() } } else { onError?.invoke(); next() }
    }
}

private const val PREPARE_TIMEOUT_MS = 15_000L

private fun stopPlayer() {
    player?.let { runCatching { it.stop() }; runCatching { it.release() } }
    player = null
}

/**
 * ab 3.3.6b5 (HA-Panel#69): Aktion „assist“. Mit start_listening und laufendem Sprachassistenten startet sofort eine
 * Sprachsitzung über die Pipeline des Displays (wie nach dem Aktivwort); sonst öffnet sich der Assist-Dialog zum Tippen,
 * der die Pipeline pipeline_id nutzt (ohne bzw. „preferred“/„last_used“: bevorzugte Pipeline von HA).
 */
internal fun MainActivity.assistAction(pipelineId: String?, listen: Boolean) {
    if (listen && Voice.enabled && Voice.permitted() && Voice.state == Voice.State.LISTEN) { voiceStart(null); return }
    AssistDialog.show(this, pipelineId, if (listen) I18n.s(R.string.assist_voice_off) else null)
}
