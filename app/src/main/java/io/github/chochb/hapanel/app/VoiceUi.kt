package io.github.chochb.hapanel

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// Sprachassistent (ab 1.94, HP-085): Anbindung von voice/Voice.kt an HA (Integration ab 0.46.0, „hapanel/device/voice“)
// und Wiedergabe der Antworten (TTS-Adresse aus „voice_event“ tts-end, ab 3.3.9b2 bei Streaming schon aus intent-progress) und Ansagen („voice_announce“).

private var session = ""
private var player: MediaPlayer? = null
internal fun voicePlaybackActive() = player != null
private var speechGain: android.media.audiofx.LoudnessEnhancer? = null

private fun MainActivity.releasePlayer(mp: MediaPlayer) {
    if (player !== mp) return
    player = null
    if (android.os.Build.VERSION.SDK_INT >= 26) sendspin.updateVoice()
    runCatching { speechGain?.release() }
    speechGain = null
    runCatching { mp.release() }
}

private var keepTalking = false
private var answered = false
/** ab 3.3.9b2 (Int#62): Antwort läuft schon als Stream (intent-progress), tts-end wird übersprungen. */
private var streaming = false
private var intentDone = false
private var streamDone = false
private var endUrl: String? = null
private var runEnded = false
/** ab 3.4.7b8: Text der Antwort (für die Wartezeit des Lautsprechers). */
private var answerText: String? = null
/** ab 3.4.7b8: zählt Wiedergaben hoch – eine spätere Antwort des Lautsprechers zu einer abgelösten Wiedergabe zählt nicht. */
private var speakGen = 0
/** ab 3.2b5: Aktivwort der laufenden Unterhaltung (Rückfragen bleiben beim selben Assistenten, Ton und Farbe). */
private var sessionWake: String? = null
/** ab 3.4.2b2: laufende Sitzung geht über die ESPHome-API (HA-Satellit des ESPHome-Geräts) statt über die Integration. */
private var viaEsp = false
/** ab 3.4.5: HA prüft das Aktivwort (WAKE_WORD_AUDIO) – Ton/Overlay erst nach wake-word-end. */
private var verifying = false
private var verifyGen = 0
/** ab 3.4.7rc3: Ton nach dem Sprechen in diesem Durchgang schon gespielt (stt-vad-end, sonst stt-end). */
private var thinkPlayed = false

internal fun MainActivity.setupVoice() {
    Voice.onWake = { hit ->
        // ab 3.4.7rc1: klingelt ein Timer, beendet das Aktivwort das Klingeln statt ein Gespräch zu starten
        if (Notifications.timerRinging()) Notifications.stopTimerRinging()
        else { AppLog.add("Sprachassistent: Aktivwort ${hit.id} erkannt"); voiceStart(hit) }
    }
    Voice.onStop = { Notifications.stopTimerRinging() }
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
    // ab 3.4.6rc4: lokale Timer (ohne HA) wiederherstellen; Ablauf an die Integration melden (Ereignis hapanel_timer_finished)
    VoiceTimers.onReport = { op, id, name, total, left, active ->
        val c = client
        if (c != null && connected && deviceId.isNotEmpty())
            c.request(JSONObject().put("type", "hapanel/device/timer").put("device_id", deviceId).put("op", op).put("timer_id", id)
                .put("name", name).put("duration", total).put("left", left)
                // ab 3.4.7b7: angehalten (Integration ab 3.2.8b5; nur dann mitschicken, ältere lehnen das Feld ab)
                .apply { if (!active) put("active", false) }) { ok, _ -> if (!ok && op == "finished") AppLog.add("Timer-Ablauf nicht gemeldet (Integration zu alt?)") }
    }
    // ab 3.4.7b8: Timer-Ende auf dem Lautsprecher (Integration 3.2.8b8+) – dann klingelt ein lokaler Timer nicht selbst
    VoiceTimers.speakerRings = { Voice.speakerTimer == "speaker" && client != null && connected && deviceId.isNotEmpty() }
    // ab 3.4.7b5: „Timer starten“ legt den Timer in der Timer-Liste des Displays an (Integration 3.2.8b3+);
    // ohne Verbindung oder bei Fehler (keine Liste, ältere Integration) startet VoiceTimers ihn lokal
    VoiceTimers.onCreate = { seconds, name, done ->
        val c = client
        if (c != null && connected && deviceId.isNotEmpty())
            c.request(JSONObject().put("type", "hapanel/device/timer").put("device_id", deviceId).put("op", "create")
                .put("duration", seconds).put("name", name)) { ok, _ -> done(ok) }
        else done(false)
    }
    // Wiederherstellen erst nach dem ersten Aufbau (Symbolschrift, Mitteilungsfläche), sonst Absturz beim Start
    handler.post { VoiceTimers.restore(applicationContext) }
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

private fun MainActivity.sendVoice(op: String, extra: JSONObject = JSONObject(), wake: EspVoice.WakeAudio? = null): Boolean {
    if (viaEsp) return when (op) {
        "start" -> EspVoice.start(sessionWake, extra.optBoolean("follow_up"), Voice.espAudio, wake)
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

/** Sitzung in HA starten: nach dem Aktivwort ([hit]) oder für eine Rückfrage/Ansage mit Antwort (null). */
private fun MainActivity.voiceStart(hit: Voice.WakeHit?, followUp: Boolean = false) {
    val wakeWord = hit?.id
    // ab 3.4.4b7: in der Pause keine Rückfrage/kein Gespräch aus HA (start_conversation, Ansage mit Antwort, keepTalking) –
    // sonst erschiene „Ich höre zu“ und HA startete einen Lauf ohne Ton. Im ESPHome-Weg ist announce_finished schon gemeldet,
    // HA wartet danach auf keine Sitzung.
    if (Voice.dnd) { AppLog.add("Sprachassistent: pausiert, kein Zuhören"); keepTalking = false; session = ""; verifying = false; Voice.idle(); VoiceOverlay.hide(); return }
    stopPlayer()
    sessionWake = if (followUp) sessionWake else wakeWord
    viaEsp = EspVoice.active
    // ab 3.4.7b3: HA ist über ESPHome eingerichtet, hat die Sprache aber nicht abonniert (Satellit fehlt) – kein stiller
    // Rückfall auf die Integration (dort antwortet für dieses Display niemand, 27.12. X2 AZ). Hinweis statt Ton, neu verbinden.
    if (!viaEsp && BtProxy.voiceMissing()) {
        AppLog.add("Sprachassistent: Sprache nicht bereit (HA hat ESPHome-Sprache nicht abonniert)")
        BtProxy.kickVoice("Aktivwort")
        notify(I18n.s(R.string.voice_not_ready), 6000)
        keepTalking = false; session = ""; verifying = false
        Voice.idle(); VoiceOverlay.hide()
        return
    }
    if (!connected && !viaEsp) { notify(I18n.s(R.string.voice_no_connection), 4000); Voice.idle(); VoiceOverlay.hide(); return }
    session = UUID.randomUUID().toString()
    val pre = if (!followUp && viaEsp && EspVoice.wakeWordAudio) hit?.preWakePcm?.takeIf { it.isNotEmpty() } else null
    verifying = pre != null
    AppLog.add("Sprachassistent: Sitzung startet über ${if (viaEsp) "ESPHome" else "Integration"}" +
        (when {
            followUp -> " (Rückfrage)"
            wakeWord == null -> " (Gespräch aus HA)"
            verifying -> " (Wake-Wort-Verifikation)"
            else -> ""
        }))
    keepTalking = false
    answered = false
    streaming = false; intentDone = false; streamDone = false; endUrl = null; runEnded = false; answerText = null
    thinkPlayed = false
    Screen.setOn(true, "voice")
    // Ton und Overlay erst nach wake-word-end, solange HA verifiziert (sonst sofort wie bisher)
    if (!verifying) Voice.beep(sessionWake)
    val wakeMeta = pre?.let {
        val espId = EspVoice.toEsp(hit!!.id) ?: hit.id.removePrefix(EspVoice.EXT)
        EspVoice.WakeAudio(espId, it.size, hit.score, hit.cutoff)
    }
    if (!sendVoice("start", JSONObject().apply { sessionWake?.let { put("wake_word", it) }; if (followUp) put("follow_up", true) }, wakeMeta)) {
        AppLog.add("Sprachassistent: Sitzung konnte nicht starten"); session = ""; verifying = false; Voice.idle(); return
    }
    // Pre-wake-PCM unmittelbar nach dem Start, dann Live-Ton (sonst überschreibt Live den Puffer auf HA-Seite)
    if (pre != null) for (chunk in PcmRing.chunks(pre, Voice.CHUNK * 2)) EspVoice.audio(chunk)
    Voice.beginStream()
    if (verifying) {
        val s = session
        val g = ++verifyGen
        handler.postDelayed({
            if (verifying && session == s && g == verifyGen) voiceRejectWake("keine Verifikation von HA")
        }, EspVoice.WAKE_VERIFY_TIMEOUT_MS)
    } else {
        // ab 3.2b3 (HA-Panel#48): optischer Hinweis (Leuchtrand/Blase), die Blase ersetzt die Hinweiszeile
        voiceShowListening()
    }
}

/** Aktivwort akzeptiert bzw. keine Verifikation: Ton + Leuchtrand/Hinweis. */
private fun MainActivity.voiceShowListening() {
    VoiceOverlay.show(this, VoiceOverlay.Phase.LISTEN, I18n.s(R.string.voice_listening), color = Voice.colorFor(sessionWake))
    if (!VoiceOverlay.bubbleOn) notify(I18n.s(R.string.voice_listening), 15_000, false)
}

/** HA hat das Aktivwort als Fehlalarm verworfen – still zurück zum Zuhören. */
private fun MainActivity.voiceRejectWake(why: String) {
    if (!verifying && session.isEmpty()) return
    AppLog.add("Sprachassistent: Aktivwort verworfen ($why)")
    verifying = false
    verifyGen++
    if (viaEsp) EspVoice.abort()
    session = ""; keepTalking = false
    Voice.idle(); VoiceOverlay.hide()
}

/** „voice_event“ der Integration (Ereignisse der Assist-Pipeline). */
internal fun MainActivity.onVoiceEvent(ev: JSONObject) {
    if (ev.optString("session") != session) return
    val data = ev.optJSONObject("data") ?: JSONObject()
    val text = data.optString("text").takeIf { it.isNotEmpty() && it != "null" }
    when (ev.optString("event")) {
        // HA 2026.12: Zwei-Stufen-Verifikation – akzeptiert / Fehlalarm
        "wake-word-end" -> if (verifying) {
            verifying = false; verifyGen++
            Voice.beep(sessionWake)
            voiceShowListening()
        }
        "wake-word-rejected" -> voiceRejectWake("von HA abgelehnt")
        "stt-vad-end" -> { Voice.endStream(); voiceThinking(); VoiceOverlay.show(this, VoiceOverlay.Phase.THINK) }
        "stt-end" -> {
            Voice.endStream()
            voiceThinking()
            VoiceOverlay.show(this, VoiceOverlay.Phase.THINK, null, text?.let { "„$it“" })
            if (!VoiceOverlay.bubbleOn) text?.let { notify("„$it“", 10_000, false) }
        }
        // ab 3.3.9b2 (Int#62): Streaming-TTS – die Antwort spielt, während der Assistent noch schreibt
        "intent-progress" -> data.optString("url").takeIf { it.isNotEmpty() && it != "null" && !streaming }?.let { url ->
            streaming = true; answered = true
            VoiceOverlay.show(this, VoiceOverlay.Phase.ANSWER)
            speak(listOf(url), answerText, failed = {
                // Stream nicht abspielbar (z. B. altes Android): auf die fertige Adresse aus tts-end warten
                AppLog.add("Sprachassistent: Stream nicht abspielbar, warte auf tts-end")
                streaming = false; answered = false
                val u = endUrl
                if (u != null) { answered = true; speak(listOf(u), answerText) { voiceAfter() } } else if (runEnded) voiceAfter()
            }) {
                streamDone = true
                if (intentDone) voiceAfter()
            }
        }
        "intent-end" -> {
            keepTalking = data.optBoolean("continue")
            intentDone = true
            answerText = text
            VoiceOverlay.show(this, VoiceOverlay.Phase.ANSWER, null, text)
            if (!VoiceOverlay.bubbleOn) text?.let { notify(it, 15_000, false) }
            if (streaming && streamDone) voiceAfter()
        }
        "tts-end" -> data.optString("url").takeIf { it.isNotEmpty() && it != "null" }?.let { url ->
            endUrl = url
            if (streaming) return@let  // läuft schon als Stream
            answered = true
            speak(listOf(url), answerText) { voiceAfter() }
        }
        "run-end" -> { runEnded = true; if (!answered) voiceAfter() }
        "error" -> {
            // Während der Verifikation: still verwerfen (Timeout / Duplikat), kein Fehler-Overlay
            if (verifying) {
                voiceRejectWake(data.optString("code").ifEmpty { data.optString("message").ifEmpty { "Fehler" } })
                return
            }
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

/** ab 3.4.7rc3: Satz ist angekommen – einmal je Durchgang der Ton nach dem Sprechen (erst nach endStream, das Mikrofon
 *  sendet dann nicht mehr; ein Fehler-Ereignis ohne Satzende spielt keinen). */
private fun voiceThinking() {
    if (thinkPlayed || verifying) return
    thinkPlayed = true
    Voice.thinkBeep()
}

private fun MainActivity.voiceAfter() {
    verifying = false
    // ESPHome: Antwort fertig gespielt (HA: tts_response_finished, wie Voice PE nach der Wiedergabe)
    if (viaEsp && answered) EspVoice.finished()
    if (keepTalking) { keepTalking = false; voiceStart(null, followUp = true) } else {
        AppLog.add("Sprachassistent: Sitzung beendet"); session = ""; Voice.idle(); VoiceOverlay.hide(1200)
    }
}

/** ab 3.4.4b9: Sitzung ohne Antwort aufgeben – ESPHome-Lauf abbrechen, wieder auf das Aktivwort hören, Leuchtrand weg. */
private fun MainActivity.voiceGiveUp(why: String) {
    AppLog.add("Sprachassistent: Sitzung abgebrochen ($why)")
    verifying = false; verifyGen++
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
    speak(urls, ev.optString("text").takeIf { it.isNotEmpty() && it != "null" }, onError = { ok = false }) {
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
    if (android.os.Build.VERSION.SDK_INT >= 26) sendspin.updateVoice()
    var finished = false
    val next = {
        if (!finished) {
            finished = true
            releasePlayer(mp)
            handler.post { play(urls.drop(1), onError = onError, done = done) }
        }
    }
    var prepared = false
    val fail = {
        if (failed != null && !finished) { finished = true; releasePlayer(mp); handler.post { failed() } }
        else if (!finished) { onError?.invoke(); next() }
    }
    try {
        mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        mp.setDataSource(absolute(urls[0]))
        mp.setOnPreparedListener {
            if (player !== mp || finished) return@setOnPreparedListener
            prepared = true
            speechGain = speechEnhancer(mp, Voice.displayGainDb)
            it.start()
        }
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
/** Länger als die Integration auf den Lautsprecher wartet (300 s + Puffer): danach gilt die Wiedergabe als fertig. */
private const val SPEAKER_TIMEOUT_MS = 330_000L

/**
 * ab 3.4.7b8: Antwort oder Ansage nach Einstellung „Sprachantworten und Ansagen“ (Integration 3.2.8b8+): auf dem Display
 * ([play]), auf dem Lautsprecher (hapanel/device/speaker, die Antwort kommt erst nach der Wiedergabe – danach geht es
 * mit Rückfrage/„fertig“ weiter) oder auf beiden. Lehnt die Integration ab (kein/nicht erreichbarer Lautsprecher, ältere
 * Integration), spielt das Display selbst.
 */
private fun MainActivity.speak(urls: List<String>, text: String?, failed: (() -> Unit)? = null, onError: (() -> Unit)? = null,
                               done: () -> Unit) {
    val target = Voice.speakerVoice
    val c = client
    if (target == "display" || urls.isEmpty() || c == null || !connected || deviceId.isEmpty()) { play(urls, failed, onError, done); return }
    val both = target == "both"
    if (both) play(urls, failed, onError, done) else { stopPlayer(); Voice.hold() }
    val gen = ++speakGen
    var settled = false
    // ab 3.4.7b9: während der eigenen Ausgabe zählt der Lautsprecher im Schoner nicht als Wiedergabe
    val speaker = Voice.speakerEntity
    AnnounceGuard.hold(speaker, SPEAKER_TIMEOUT_MS)
    var released = false
    val release = { if (!released) { released = true; AnnounceGuard.release(speaker) } }
    val finish = { ok: Boolean ->
        release()
        if (!settled && gen == speakGen && !both) {
            settled = true
            if (ok) done() else { AppLog.add("Sprachassistent: Lautsprecher spielt nicht, Display spielt selbst"); play(urls, failed, onError, done) }
        }
    }
    c.request(JSONObject().put("type", "hapanel/device/speaker").put("device_id", deviceId).put("urls", JSONArray(urls))
        .put("text", text.orEmpty())) { ok, _ -> handler.post { if (both && !ok) AppLog.add("Sprachassistent: Lautsprecher spielt nicht"); finish(ok) } }
    handler.postDelayed({ release() }, SPEAKER_TIMEOUT_MS)
    if (!both) handler.postDelayed({ if (!settled && gen == speakGen) { AppLog.add("Sprachassistent: Lautsprecher meldet kein Ende"); settled = true; done() } }, SPEAKER_TIMEOUT_MS)
}

private fun MainActivity.stopPlayer() {
    speakGen++
    player?.let { runCatching { it.stop() }; releasePlayer(it) }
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
