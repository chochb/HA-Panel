package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Sprache über die ESPHome-API (ab 3.4.2b1), wie ein ESPHome-Satellit (Voice PE): HA verbindet sich über den
 * ESPHome-Server der App (BtProxy, Port 6053) und legt am ESPHome-Gerät des Displays Satellit, Aktivierungswort 1/2,
 * Assistent 1/2, Sprechpausen-Erkennung und Timer-Liste selbst an. Aktivworterkennung, Mikrofon, Wiedergabe und Anzeige
 * bleiben in der App (Voice, VoiceUi, VoiceTimers); nur der Weg zu HA ist ein anderer.
 *
 * Ablauf (api.proto): HA abonniert (SubscribeVoiceAssistantRequest, Ton über die API; ab HA 2026.12 optional
 * WAKE_WORD_AUDIO), fragt die Aktivwörter ab (VoiceAssistantConfigurationRequest, mit den eigenen Wörtern aus
 * /config/custom_wake_words), die App startet nach dem Aktivwort eine Sitzung (VoiceAssistantRequest, ggf. mit
 * Pre-wake-PCM-Metadaten), schickt 16-kHz-PCM (VoiceAssistantAudio; zuerst den Ringpuffer) und bekommt die Ereignisse
 * der Pipeline (VoiceAssistantEventResponse, inkl. wake-word-end / wake-word-rejected). Ansagen kommen als
 * VoiceAssistantAnnounceRequest, Timer als VoiceAssistantTimerEventResponse. Ohne ESPHome-Verbindung bleibt der alte
 * Weg über die HA-Panel-Integration.
 */
object EspVoice {
    /**
     * VoiceAssistantFeature (aioesphomeapi): VOICE_ASSISTANT 1 | API_AUDIO 4 | TIMERS 8 | ANNOUNCE 16 |
     * START_CONVERSATION 32 | WAKE_WORD_AUDIO 128 (1<<7, HA 2026.12 Zwei-Stufen-Verifikation).
     */
    const val FEATURE_WAKE_WORD_AUDIO = 1 shl 7
    const val FEATURES = 1 or 4 or 8 or 16 or 32 or FEATURE_WAKE_WORD_AUDIO
    const val MAX_ACTIVE = 2
    /** VoiceAssistantSubscriptionFlag.API_AUDIO = 1<<2 (aioesphomeapi; Proto-Enum-Wert 1 wird so nicht genutzt). */
    private const val SUBSCRIBE_API_AUDIO = 4L
    /** VoiceAssistantSubscriptionFlag.WAKE_WORD_AUDIO = 1<<3 (auch Proto VoiceAssistantSubscribeFlag = 8). */
    const val SUBSCRIBE_WAKE_WORD_AUDIO = 8L
    /**
     * Wartezeit auf wake-word-end/-rejected. HA entscheidet nach spätestens 2,0 s selbst (WAKE_WORD_VERDICT_SECONDS) und
     * nimmt das Wort dann an – die App wartet länger, damit sie nicht vor HAs Annahme abbricht (ESPHome: 2 s).
     */
    const val WAKE_VERIFY_TIMEOUT_MS = 3_000L

    private const val MSG_SUBSCRIBE = 89
    private const val MSG_REQUEST = 90
    private const val MSG_RESPONSE = 91
    private const val MSG_EVENT = 92
    private const val MSG_AUDIO = 106
    private const val MSG_TIMER = 115
    private const val MSG_ANNOUNCE = 119
    private const val MSG_ANNOUNCE_FINISHED = 120
    private const val MSG_CONFIG_REQUEST = 121
    private const val MSG_CONFIG_RESPONSE = 122
    private const val MSG_SET_CONFIG = 123

    /** Interne Kennung eines eigenen Worts aus HA („x:“ + ESPHome-Kennung), damit es nie mit einem eingebauten kollidiert. */
    const val EXT = "x:"
    /** Namen der eingebauten Wörter wie bei ESPHome (die Auswahl „Aktivierungswort“ in HA zeigt diese Namen). */
    val NAMES = linkedMapOf("okay_nabu" to "Okay Nabu", "hey_jarvis" to "Hey Jarvis", "alexa" to "Alexa", "hey_mycroft" to "Hey Mycroft")

    /** Eigenes Aktivwort, das HA anbietet (VoiceAssistantExternalWakeWord). */
    data class External(val id: String, val name: String, val langs: List<String>, val type: String,
                        val size: Long, val hash: String, val url: String)

    /** Pre-wake-Metadaten für VoiceAssistantRequest (Felder 6–9), wenn HA WAKE_WORD_AUDIO abonniert hat. */
    data class WakeAudio(val id: String, val bytes: Int, val probability: Float, val cutoff: Float)

    /** HA hat die Sprache abonniert (Ton über die API) – dann läuft jede Sitzung über ESPHome. */
    @Volatile var subscribed = false; private set
    /** HA will Pre-wake-PCM zur Verifikation (Subscribe-Flag WAKE_WORD_AUDIO). */
    @Volatile var wakeWordAudio = false; private set
    @Volatile private var owner: BtProxy.Session? = null
    @Volatile var externals: Map<String, External> = emptyMap(); private set
    /** Unterhaltung der letzten Antwort (für Rückfragen). */
    @Volatile var conversationId = ""; private set
    @Volatile private var runStartUrl: String? = null

    /** Hauptthread: Ereignis der Pipeline als Name + Daten im Format von „voice_event“ (VoiceUi). */
    var onEvent: ((String, JSONObject) -> Unit)? = null
    /** Hauptthread: Ansage {url, text, preannounce, listen}. */
    var onAnnounce: ((JSONObject) -> Unit)? = null
    /** Hauptthread: Timer im Format von „voice_timer“ {event, timer{id, name, total, left, active}}. */
    var onTimer: ((JSONObject) -> Unit)? = null
    /** Hauptthread: Verbindung oder Aktivwörter geändert (App meldet es der Integration). */
    var onChange: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())

    val active: Boolean get() = subscribed && owner?.closed?.get() == false

    /** Ob SubscribeVoiceAssistantRequest.flags die Pre-wake-Verifikation verlangt. */
    internal fun subscribeWantsWakeWordAudio(on: Boolean, flags: Long): Boolean =
        on && (flags and SUBSCRIBE_WAKE_WORD_AUDIO) != 0L

    // ---------------------------------------------------------------- von HA

    /** Nachricht der ESPHome-Verbindung (Lesethread); false = keine Sprachnachricht. */
    internal fun handle(s: BtProxy.Session, type: Int, p: ByteArray): Boolean {
        when (type) {
            MSG_SUBSCRIBE -> {
                val f = Proto.fields(p)
                val on = f.firstOrNull { it.field == 1 }?.bool ?: false
                val flags = f.firstOrNull { it.field == 2 }?.num ?: 0L
                owner = s
                subscribed = on && (flags and SUBSCRIBE_API_AUDIO) != 0L
                wakeWordAudio = subscribeWantsWakeWordAudio(on, flags)
                if (subscribed) BtProxy.voiceSubscribed()
                AppLog.add("ESPHome-Sprache: ${when {
                    subscribed && wakeWordAudio -> "von HA abonniert (mit Wake-Wort-Verifikation)"
                    subscribed -> "von HA abonniert"
                    else -> "abbestellt"
                }}")
                main.post { onChange?.invoke() }
            }
            MSG_RESPONSE -> if (Proto.fields(p).firstOrNull { it.field == 2 }?.bool == true)
                post("error", JSONObject().put("code", "pipeline-start").put("message", "Home Assistant could not start the pipeline"))
            MSG_EVENT -> event(p)
            MSG_TIMER -> timer(p)
            MSG_ANNOUNCE -> {
                val f = Proto.fields(p)
                fun str(n: Int) = f.firstOrNull { it.field == n }?.str ?: ""
                val ev = JSONObject().put("url", str(1)).put("text", str(2)).put("preannounce", str(3))
                    .put("listen", f.firstOrNull { it.field == 4 }?.bool ?: false).put("esphome", true)
                main.post { onAnnounce?.invoke(ev) }
            }
            MSG_CONFIG_REQUEST -> {
                externals = Proto.fields(p).filter { it.field == 1 && it.data != null }.mapNotNull { external(it.data!!) }
                    .associateBy { it.id }
                s.send(MSG_CONFIG_RESPONSE, configResponse())
                main.post { Voice.externalsChanged(); onChange?.invoke() }
            }
            MSG_SET_CONFIG -> setConfig(p)
            MSG_AUDIO -> {}  // Antwort als Ton nur mit SPEAKER (nicht gemeldet): Wiedergabe per Adresse
            else -> return false
        }
        return true
    }

    internal fun disconnected(s: BtProxy.Session) {
        if (owner !== s) return
        owner = null
        val was = subscribed
        subscribed = false
        wakeWordAudio = false
        if (was) main.post { onEvent?.invoke("disconnected", JSONObject()); onChange?.invoke() }
    }

    private fun post(name: String, data: JSONObject) = main.post { onEvent?.invoke(name, data) }

    private fun event(p: ByteArray) { mapEvent(p)?.let { (n, d) -> post(n, d) } }

    /** VoiceAssistantEventResponse: event_type 1, data 2 (repeated {name 1, value 2}) → Name + Daten wie „voice_event“. */
    internal fun mapEvent(p: ByteArray): Pair<String, JSONObject>? {
        val f = Proto.fields(p)
        val t = f.firstOrNull { it.field == 1 }?.num?.toInt() ?: return null
        val d = HashMap<String, String>()
        f.filter { it.field == 2 && it.data != null }.forEach { e ->
            val kv = Proto.fields(e.data!!)
            d[kv.firstOrNull { it.field == 1 }?.str ?: return@forEach] = kv.firstOrNull { it.field == 2 }?.str ?: ""
        }
        val out = JSONObject()
        val name = when (t) {
            0 -> { out.put("code", d["code"] ?: "").put("message", d["message"] ?: ""); "error" }
            1 -> { runStartUrl = d["url"]?.takeIf { it.isNotEmpty() }; "run-start" }
            2 -> "run-end"
            3 -> "stt-start"
            4 -> { d["text"]?.let { out.put("text", it) }; "stt-end" }
            5 -> "intent-start"
            6 -> {
                d["conversation_id"]?.let { conversationId = it }
                out.put("continue", d["continue_conversation"] == "1")
                d["speech"]?.takeIf { it.isNotEmpty() }?.let { out.put("text", it) }
                "intent-end"
            }
            7 -> "tts-start"
            8 -> { d["url"]?.let { out.put("url", it) }; "tts-end" }
            11 -> "stt-vad-start"
            12 -> "stt-vad-end"
            // VoiceAssistantEvent.WAKE_WORD_END / WAKE_WORD_REJECTED (aioesphomeapi, HA 2026.12)
            10 -> "wake-word-end"
            13 -> "wake-word-rejected"
            // Antwort-Stream: HA meldet nur, dass er läuft; die Adresse kam mit run-start
            100 -> {
                if (d["tts_start_streaming"] != "1") return null
                out.put("url", runStartUrl ?: return null); "intent-progress"
            }
            else -> return null
        }
        return name to out
    }

    /** VoiceAssistantTimerEventResponse: event_type 1, timer_id 2, name 3, total_seconds 4, seconds_left 5, is_active 6. */
    private fun timer(p: ByteArray) { mapTimer(p)?.let { j -> main.post { onTimer?.invoke(j) } } }

    internal fun mapTimer(p: ByteArray): JSONObject? {
        val f = Proto.fields(p)
        fun num(n: Int) = f.firstOrNull { it.field == n }?.num ?: 0L
        val ev = when (num(1).toInt()) { 0 -> "started"; 1 -> "updated"; 2 -> "cancelled"; 3 -> "finished"; else -> return null }
        val t = JSONObject().put("id", f.firstOrNull { it.field == 2 }?.str ?: "").put("name", f.firstOrNull { it.field == 3 }?.str ?: "")
            .put("total", num(4)).put("left", num(5)).put("active", f.firstOrNull { it.field == 6 }?.bool ?: false)
        return JSONObject().put("event", ev).put("timer", t)
    }

    /** VoiceAssistantExternalWakeWord: id 1, wake_word 2, trained_languages 3, model_type 4, model_size 5, model_hash 6, url 7. */
    internal fun external(b: ByteArray): External? {
        val f = Proto.fields(b)
        fun str(n: Int) = f.firstOrNull { it.field == n }?.str ?: ""
        val id = str(1).ifEmpty { return null }
        return External(id, str(2).ifEmpty { id }, f.filter { it.field == 3 }.map { it.str }, str(4),
            f.firstOrNull { it.field == 5 }?.num ?: 0L, str(6).lowercase(), str(7))
    }

    /** VoiceAssistantConfigurationResponse: available_wake_words 1 {id 1, wake_word 2, trained_languages 3},
     *  active_wake_words 2, max_active_wake_words 3. */
    internal fun configResponse(): ByteArray = ByteArrayOutputStream().also { o ->
        for ((id, name) in NAMES) Proto.message(o, 1) { b -> Proto.string(b, 1, id); Proto.string(b, 2, name); Proto.string(b, 3, "en") }
        for (e in externals.values) if (e.type == "micro") Proto.message(o, 1) { b ->
            Proto.string(b, 1, e.id); Proto.string(b, 2, e.name); e.langs.forEach { Proto.string(b, 3, it) }
        }
        for (id in activeIds()) Proto.string(o, 2, id)
        Proto.varint(o, 3, MAX_ACTIVE.toLong())
    }.toByteArray()

    /** Aktive Wörter als ESPHome-Kennungen (eingebaut wie sie sind, eigene ohne „x:“). */
    fun activeIds(): List<String> = listOf(Voice.wakeWordId, Voice.wakeWord2).filter { it != "off" }.mapNotNull { toEsp(it) }.distinct()

    fun toEsp(id: String): String? = when {
        id in NAMES -> id
        id.startsWith(EXT) -> id.removePrefix(EXT)
        // URL-Wort von früher: dasselbe Wort aus /config/custom_wake_words (die Integration kopiert es dorthin)
        id == CustomWakeWord.ID -> CustomWakeWord.status?.takeIf { it.ok }?.name?.let { n ->
            externals.values.firstOrNull { it.name.equals(n, ignoreCase = true) }?.id }
        else -> null
    }

    fun fromEsp(id: String): String? = when {
        id in NAMES -> id
        externals.containsKey(id) -> EXT + id
        else -> null
    }

    /** Name eines Worts (für die Auswahl in HA bzw. die Konfigseite). */
    fun nameOf(id: String): String = NAMES[id] ?: externals[id.removePrefix(EXT)]?.name ?: id

    /**
     * Auswahl „Aktivierungswort 1/2“ in HA geändert (VoiceAssistantSetConfiguration, active_wake_words 1).
     * Sofort im Lesethread übernehmen: HA fragt gleich danach die Konfiguration ab und setzt jede Auswahl,
     * deren Wort nicht unter active_wake_words steht, auf „kein Aktivwort“. Über main.post kam die Antwort
     * mit den alten Wörtern zuvor (Wort 2 sprang auf „kein Aktivwort“, die Verifikation blieb beim alten Abo).
     */
    internal fun setConfig(p: ByteArray) {
        val ids = Proto.fields(p).filter { it.field == 1 }.map { it.str }
        val words = ids.mapNotNull { fromEsp(it) }.distinct().take(MAX_ACTIVE)
        if (words.isEmpty()) { AppLog.add("ESPHome-Sprache: keine gültigen Aktivwörter in $ids"); return }
        Voice.setActive(words[0], words.getOrNull(1) ?: "off")
        AppLog.add("ESPHome-Sprache: Aktivwörter ${words.joinToString { nameOf(it) }}")
        main.post { onChange?.invoke() }
    }

    // ---------------------------------------------------------------- an HA

    /** Mikrofon-Aufbereitung wie VoiceAssistantAudioSettings (noise_suppression_level 0–4, auto_gain dBFS, Faktor). */
    data class Audio(val noise: Int, val gain: Int, val volume: Float)

    /**
     * Sitzung starten (VoiceAssistantRequest: start 1, conversation_id 2, flags 3, audio_settings 4,
     * wake_word_phrase 5, optional wake_word_id 6 / wake_word_audio_bytes 7 / probability 8 / cutoff 9).
     * Rückfragen schicken dasselbe Wort, damit HA beim selben Assistenten bleibt.
     * Mit [wake] sofort danach das gepufferte Pre-wake-PCM und den Live-Strom schicken (nicht auf die Antwort warten).
     */
    fun start(wakeWord: String?, followUp: Boolean, audio: Audio, wake: WakeAudio? = null): Boolean {
        if (!active) return false
        runStartUrl = null
        if (!followUp) conversationId = ""
        return BtProxy.sendToHa(MSG_REQUEST, request(wakeWord, audio, wake))
    }

    internal fun request(wakeWord: String?, audio: Audio, wake: WakeAudio? = null): ByteArray = ByteArrayOutputStream().also { o ->
        Proto.bool(o, 1, true)
        if (conversationId.isNotEmpty()) Proto.string(o, 2, conversationId)
        // flags 0: Aktivwort schon erkannt, HA startet bei der Spracherkennung
        Proto.message(o, 4) { b ->
            if (audio.noise > 0) Proto.varint(b, 1, audio.noise.toLong())
            if (audio.gain > 0) Proto.varint(b, 2, audio.gain.toLong())
            if (audio.volume != 0f) Proto.float32(b, 3, audio.volume)
        }
        wakeWord?.let { Proto.string(o, 5, nameOf(it)) }
        if (wake != null && wake.bytes > 0) {
            Proto.string(o, 6, wake.id)
            Proto.varint(o, 7, wake.bytes.toLong())
            Proto.float32(o, 8, wake.probability)
            Proto.float32(o, 9, wake.cutoff)
        }
    }.toByteArray()

    fun audio(pcm: ByteArray) { BtProxy.sendToHa(MSG_AUDIO, ByteArrayOutputStream().also { o -> Proto.bytes(o, 1, pcm) }.toByteArray()) }

    /** Sprechende (Höchstdauer erreicht): Ton zu Ende, Pipeline läuft weiter. */
    fun end() { BtProxy.sendToHa(MSG_AUDIO, ByteArrayOutputStream().also { o -> Proto.bool(o, 2, true) }.toByteArray()) }

    /** Sitzung abbrechen (VoiceAssistantRequest start=false). */
    fun abort() { BtProxy.sendToHa(MSG_REQUEST, ByteArray(0)) }

    /** Ansage bzw. Antwort fertig abgespielt (VoiceAssistantAnnounceFinished success 1). */
    fun finished(ok: Boolean = true) { BtProxy.sendToHa(MSG_ANNOUNCE_FINISHED, ByteArrayOutputStream().also { o -> Proto.bool(o, 1, ok) }.toByteArray()) }

    /** Stand für die Integration (Konfigseite): verbunden, aktive Wörter, angebotene Wörter. */
    fun state(): JSONObject = JSONObject().put("connected", active)
        // erst nach dem Laden der Einstellungen – sonst hielte die Integration den Standard für das gehörte Wort
        .put("active", JSONArray(if (Voice.started) activeIds() else emptyList()))
        .put("words", JSONObject().also { w -> NAMES.forEach { (k, v) -> w.put(k, v) }; externals.values.forEach { w.put(it.id, it.name) } })
}
