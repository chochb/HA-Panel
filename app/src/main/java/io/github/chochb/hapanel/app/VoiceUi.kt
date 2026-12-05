package io.github.chochb.hapanel

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import org.json.JSONObject
import java.util.UUID

// Sprachassistent (ab 1.94, HP-085): Anbindung von voice/Voice.kt an HA (Integration ab 0.46.0, „hapanel/device/voice“)
// und Wiedergabe der Antworten (TTS-Adresse aus „voice_event“ tts-end) und Ansagen („voice_announce“).

private var session = ""
private var player: MediaPlayer? = null
private var keepTalking = false
private var answered = false
internal val MainActivity.luxeAnswering: Boolean get() = player != null

internal fun MainActivity.startLuxeVoice() {
    if (!Voice.enabled || !Voice.permitted() || Voice.state == Voice.State.OFF) {
        notify(I18n.s(R.string.luxe_voice_disabled)); return
    }
    if (Voice.state == Voice.State.LISTEN) voiceStart(null)
}

internal fun MainActivity.setupVoice() {
    Voice.onWake = { ww -> voiceStart(ww) }
    Voice.onAudio = { b -> sendVoice("audio", JSONObject().put("data", Base64.encodeToString(b, Base64.NO_WRAP))) }
    Voice.onStreamTimeout = { sendVoice("end") }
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

private fun MainActivity.sendVoice(op: String, extra: JSONObject = JSONObject()): Boolean {
    val c = client ?: return false
    if (!connected || deviceId.isEmpty()) return false
    extra.put("type", "hapanel/device/voice").put("device_id", deviceId).put("op", op)
    if (session.isNotEmpty()) extra.put("session", session)
    c.request(extra) { _, _ -> }
    return true
}

/** Sitzung in HA starten: nach dem Aktivwort (wakeWord) oder für eine Rückfrage/Ansage mit Antwort (null). */
private fun MainActivity.voiceStart(wakeWord: String?) {
    stopPlayer()
    if (!connected) { notify(I18n.s(R.string.voice_no_connection), 4000); Voice.idle(); return }
    session = UUID.randomUUID().toString()
    keepTalking = false
    answered = false
    Screen.setOn(true, "voice")
    Voice.beep()
    if (!sendVoice("start", JSONObject().apply { wakeWord?.let { put("wake_word", it) } })) { Voice.idle(); return }
    Voice.beginStream()
    notify(I18n.s(R.string.voice_listening), 15_000, false)
}

/** „voice_event“ der Integration (Ereignisse der Assist-Pipeline). */
internal fun MainActivity.onVoiceEvent(ev: JSONObject) {
    if (ev.optString("session") != session) return
    val data = ev.optJSONObject("data") ?: JSONObject()
    val text = data.optString("text").takeIf { it.isNotEmpty() && it != "null" }
    when (ev.optString("event")) {
        "stt-vad-end" -> { Voice.endStream(); notify(I18n.s(R.string.luxe_processing), 15_000, false) }
        "stt-end" -> { Voice.endStream(); text?.let { notify("„$it“", 10_000, false) } }
        "intent-end" -> { keepTalking = data.optBoolean("continue"); text?.let { notify(it, 15_000, false) } }
        "tts-end" -> data.optString("url").takeIf { it.isNotEmpty() && it != "null" }?.let { url ->
            answered = true
            notify(I18n.s(R.string.luxe_answering), 5000, false)
            play(listOf(url)) { voiceAfter() }
        }
        "run-end" -> if (!answered) voiceAfter()
        "error" -> {
            AppLog.add("Sprachassistent: ${data.optString("code")} ${data.optString("message")}")
            notify(I18n.s(R.string.voice_error, data.optString("message").ifEmpty { I18n.s(R.string.err_generic) }), 6000)
            Voice.endStream(); answered = true; voiceAfter()
        }
    }
}

private fun MainActivity.voiceAfter() {
    if (keepTalking) { keepTalking = false; voiceStart(null) } else { session = ""; Voice.idle() }
}

/** „voice_announce“: Ansage abspielen (assist_satellite.announce / start_conversation), danach „done“. */
internal fun MainActivity.onVoiceAnnounce(ev: JSONObject) {
    val urls = listOf(ev.optString("preannounce"), ev.optString("url")).filter { it.isNotEmpty() && it != "null" }
    val listen = ev.optBoolean("listen")
    Voice.hold()
    Screen.setOn(true, "voice")
    ev.optString("text").takeIf { it.isNotEmpty() && it != "null" }?.let { notify(it, 15_000, false) }
    play(urls) {
        sendVoice("done")
        if (listen) voiceStart(null) else Voice.idle()
    }
}

private fun absolute(url: String): String = if (url.startsWith("http")) url else Images.baseUrl.trimEnd('/') + "/" + url.trimStart('/')

private fun MainActivity.play(urls: List<String>, done: () -> Unit) {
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
            handler.post { play(urls.drop(1), done) }
        }
    }
    try {
        mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        mp.setDataSource(absolute(urls[0]))
        mp.setOnPreparedListener { it.start() }
        mp.setOnCompletionListener { next() }
        mp.setOnErrorListener { _, what, extra -> AppLog.add("Sprachassistent: Wiedergabe $what/$extra"); next(); true }
        mp.prepareAsync()
    } catch (e: Exception) {
        AppLog.add("Sprachassistent: Wiedergabe ${e.message}")
        next()
    }
}

private fun stopPlayer() {
    player?.let { runCatching { it.stop() }; runCatching { it.release() } }
    player = null
}
