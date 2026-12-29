package io.github.chochb.hapanel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject

// Sprachassistent (ab 1.94, HP-085): Mikrofon dauerhaft, Aktivwort auf dem Display (WakeWord), danach Sprache an HA
// (Integration ab 0.46.0, Assist-Satellit). Zustände: LISTEN (Aktivwort), STREAM (Sprache an HA), WAIT (Antwort läuft).
// Anbindung an HA und Wiedergabe: app/VoiceUi.kt.
object Voice {
    enum class State { OFF, LISTEN, STREAM, WAIT }

    /** Aktivwort-Treffer inkl. optionalem Pre-wake-PCM für HA-Verifikation (WAKE_WORD_AUDIO). */
    data class WakeHit(val id: String, val score: Float = 0f, val cutoff: Float = 0f, val preWakePcm: ByteArray? = null)

    private const val RATE = 16000
    /** Samples je Nachricht an HA (100 ms bei 16 kHz). */
    const val CHUNK = 1600
    private const val CHUNK_BYTES = CHUNK * 2
    private const val MAX_STREAM_MS = 15_000L // Rückfall, falls HA das Sprechende nicht meldet
    private const val MAX_WAIT_MS = 60_000L
    private const val COOLDOWN_MS = 2_000L

    @Volatile var state = State.OFF
        private set
    var enabled = false; private set
    @Volatile var wakeWordId = WakeWord.IDS[0]; private set
    /** ab 3.2b5 (HA-Panel#48): zweites Aktivwort („off“ = keines) mit eigener Empfindlichkeit, Ton und Farbe. */
    @Volatile var wakeWord2 = "off"; private set
    var sensitivity2 = 50; private set
    var tone2 = "chime"; private set
    var toneVolume2 = 100; private set
    var color2 = 0xFFA46BFF.toInt(); private set
    var sensitivity = 50; private set
    /** ab 3.4.2b2: Mikrofon-Aufbereitung aus voice_config für VoiceAssistantRequest.audio_settings. */
    @Volatile var espAudio = EspVoice.Audio(0, 0, 1f); private set
    /** ab 3.3.9b3 (Int#59): Manifest-URL des eigenen Aktivworts („custom“), leer = keins. */
    @Volatile var customUrl = ""; private set
    // ab 3.4.6rc4: Ablauf lokaler Timer (Einstellungen der Konfigseite „Timer & Live-Aktivitäten“, voice_config timer_*)
    var timerEnd = true; private set
    var timerSound = "default"; private set
    var timerRing = "short"; private set
    var timerEdge = false; private set
    /** ab 3.4.7rc1: eigene Tondatei (timer_sound „custom“), relativ zu HA. */
    var timerSoundUrl = ""; private set
    /** ab 3.4.7b5: Timer-Liste des Displays in HA (Integration 3.2.8b3+, voice_config timer_entity); leer = keine. */
    var timerEntity = ""; private set
    /** ab 3.4.7b8: Lautsprecher des Displays (Integration 3.2.8b8+, voice_config speaker*): Antworten/Ansagen und
     *  Timer-Ende auf display|speaker|both. Ohne Lautsprecher immer „display“. */
    @Volatile var speakerVoice = "display"; private set
    @Volatile var speakerTimer = "display"; private set
    /** ab 3.4.7b9: media_player des Lautsprechers (leer = keiner) – der Schoner wertet seine Ansagen nicht als Musik. */
    @Volatile var speakerEntity = ""; private set
    var sound = true; private set
    /** ab 3.4.4b6 („Sprache pausiert“, z. B. Modus „Nicht stören“): kein Zuhören, kein Ton, kein Leuchtrand. Anders als
     *  enabled=false bleibt der ESPHome-Server (Satellit in HA) an – beim Fortsetzen startet keine Einrichtung. */
    var dnd = false; private set
    /** ab 3.2b1 (HA-Panel#48): Ton beim Aktivwort (ToneSynth.IDS) und seine Lautstärke 0–100. */
    var tone = "blip"; private set
    var displayGainDb = 0; private set
    var toneVolume = 100; private set
    /** ab 3.4.7rc3: Ton nach dem Sprechen („off“ oder ToneSynth.IDS) und seine Lautstärke – spielt am Display, sobald HA
     *  das Satzende erkennt (Integration ab 3.2.8rc4; ältere schicken nichts → aus). */
    var thinkTone = "off"; private set
    var thinkVolume = 70; private set
    /** ab 3.2b1 (HA-Panel#48, Messmodus): Modelle gleichzeitig (1–4), 0 = aus. Nur per adb, nicht gespeichert. */
    @Volatile var benchModels = 0; private set
    @Volatile var problem: String? = null; private set
    @Volatile var lastScore = 0f; private set
    /** ab 3.2b3: Mikrofon-Pegel 0–1 der laufenden Sitzung (für VoiceOverlay). */
    @Volatile var level = 0f; private set

    /** Hauptthread: Aktivwort erkannt – VoiceUi startet die Sitzung in HA. */
    var onWake: ((WakeHit) -> Unit)? = null
    /** ab 3.4.7rc1: Solange ein Timer klingelt (Notifications), hört das Mikrofon zusätzlich auf „Stopp“ (internes
     *  microWakeWord-Modell wie beim Voice PE); „Stopp“ oder das Aktivwort rufen dann [onStop] statt einer Sitzung. */
    @Volatile var stopWanted = false
    var onStop: (() -> Unit)? = null
    /** Hauptthread: 100 ms PCM (16 Bit LE) der laufenden Sitzung. */
    var onAudio: ((ByteArray) -> Unit)? = null
    /** Hauptthread: Sitzung lokal beendet (Höchstdauer). */
    var onStreamTimeout: (() -> Unit)? = null
    var onChange: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var thread: Thread? = null
    /** ab 3.4.4b9: Generation des Mikrofon-Threads. Ein beendeter Thread räumt nur noch seine eigenen Modelle auf und
     *  setzt den gemeinsamen Zustand nur zurück, solange kein neuer läuft (Pause → Fortsetzen auf dem X2: der alte Thread
     *  gab das Mikrofon später frei als der neue startete und setzte dessen Zustand auf OFF – Leuchtrand ohne Reaktion). */
    @Volatile private var gen = 0
    /** Zuletzt gestoppter Thread: der neue wartet, bis er das Mikrofon freigegeben hat. */
    private var stopping: Thread? = null
    @Volatile private var running = false
    @Volatile private var reload = false
    private var streamSince = 0L
    private var waitSince = 0L
    private var lastWake = 0L

    private fun prefs() = app?.getSharedPreferences("voice", Context.MODE_PRIVATE)

    /** Einstellungen geladen (vorher stehen die Aktivwörter auf dem Standard). */
    val started: Boolean get() = app != null

    fun start(ctx: Context) {
        app = ctx.applicationContext
        prefs()?.let { p ->
            enabled = p.getBoolean("enabled", false)
            wakeWordId = p.getString("wake_word", wakeWordId) ?: wakeWordId
            sensitivity = p.getInt("sensitivity", 50)
            sound = p.getBoolean("sound", true)
            dnd = p.getBoolean("paused", false)
            tone = p.getString("tone", tone) ?: tone
            displayGainDb = p.getInt("display_gain_db", 0).coerceIn(0, 15)
            toneVolume = p.getInt("tone_volume", toneVolume)
            thinkTone = p.getString("think_tone", thinkTone) ?: thinkTone
            thinkVolume = p.getInt("think_tone_volume", thinkVolume)
            VoiceOverlay.mode = p.getString("visual", "off") ?: "off"
            wakeWord2 = p.getString("wake_word_2", "off") ?: "off"
            sensitivity2 = p.getInt("sensitivity_2", 50)
            tone2 = p.getString("tone_2", tone2) ?: tone2
            toneVolume2 = p.getInt("tone_volume_2", toneVolume2)
            color2 = VoiceOverlay.parseColor(p.getString("color_2", "#a46bff"))
            VoiceOverlay.color = VoiceOverlay.parseColor(p.getString("color", "#4fa3ff"))
            customUrl = p.getString("custom_url", "") ?: ""
            timerEnd = p.getBoolean("timer_end", true)
            timerSound = p.getString("timer_sound", "default") ?: "default"
            timerRing = p.getString("timer_ring", "short") ?: "short"
            timerEdge = p.getBoolean("timer_edge", false)
            timerSoundUrl = p.getString("timer_sound_url", "") ?: ""
        }
        CustomWakeWord.init(ctx.applicationContext)
        ensureCustom()
        apply()
    }

    /** ab 3.3.9b3: eigenes Modell laden, falls gewählt und noch nicht da; danach Detektoren neu aufbauen. */
    private fun ensureCustom() {
        val ctx = app ?: return
        if (customUrl.isNotEmpty()) CustomWakeWord.ensure(ctx, customUrl) { reload = true }
    }

    /** Auftrag voice_config der Integration. */
    fun configure(c: JSONObject) {
        enabled = c.optBoolean("enabled", false)
        wakeWordId = c.optString("wake_word", wakeWordId).ifEmpty { wakeWordId }
        sensitivity = c.optInt("sensitivity", 50)
        sound = c.optBoolean("sound", true)
        val wasDnd = dnd
        dnd = c.optBoolean("paused", false)  // ältere Integration schickt nichts → nicht pausiert
        if (dnd != wasDnd) AppLog.add("Sprachassistent: ${if (dnd) "pausiert" else "fortgesetzt"}")
        tone = c.optString("tone", tone).takeIf { it in ToneSynth.IDS } ?: "blip"
        toneVolume = c.optInt("tone_volume", toneVolume).coerceIn(0, 100)
        thinkTone = c.optString("think_tone", "off").takeIf { it in ToneSynth.IDS } ?: "off"
        displayGainDb = c.optInt("display_gain_db", 0).coerceIn(0, 15)
        thinkVolume = c.optInt("think_tone_volume", 70).coerceIn(0, 100)
        prefs()?.edit()?.putInt("display_gain_db", displayGainDb)
            ?.putString("think_tone", thinkTone)?.putInt("think_tone_volume", thinkVolume)?.apply()
        // ab 3.2b3 (HA-Panel#48): optischer Hinweis off|edge|bubble|both und Farbe des Aktivworts
        VoiceOverlay.mode = c.optString("visual", "off").takeIf { it in listOf("off", "edge", "bubble", "both") } ?: "off"
        VoiceOverlay.color = VoiceOverlay.parseColor(c.optString("color", "#4fa3ff"))
        prefs()?.edit()?.putString("visual", VoiceOverlay.mode)?.putString("color", c.optString("color", "#4fa3ff"))?.apply()
        // ab 3.2b5: zweites Aktivwort (ältere Integration schickt nichts → bleibt aus)
        // ab 3.4.2b2: im ESPHome-Modus schickt die Integration keine Wörter (Auswahl am ESPHome-Gerät) → bleiben
        if (c.has("wake_word_2")) wakeWord2 = c.optString("wake_word_2", "off").takeIf { (it in WakeWord.IDS || it == CustomWakeWord.ID) && it != wakeWordId } ?: "off"
        // ab 3.3.9b3 (Int#59): eigenes Aktivwort (ältere Integration schickt keine URL → „custom“ fällt auf eingebaut zurück)
        customUrl = c.optString("custom_url", "").trim().takeIf { it != "null" } ?: ""
        prefs()?.edit()?.putString("custom_url", customUrl)?.apply()
        ensureCustom()
        sensitivity2 = c.optInt("sensitivity_2", 50).coerceIn(0, 100)
        tone2 = c.optString("tone_2", tone2).takeIf { it in ToneSynth.IDS } ?: "chime"
        toneVolume2 = c.optInt("tone_volume_2", toneVolume2).coerceIn(0, 100)
        color2 = VoiceOverlay.parseColor(c.optString("color_2", "#a46bff"))
        prefs()?.edit()?.putString("wake_word_2", wakeWord2)?.putInt("sensitivity_2", sensitivity2)?.putString("tone_2", tone2)
            ?.putInt("tone_volume_2", toneVolume2)?.putString("color_2", c.optString("color_2", "#a46bff"))?.apply()
        val targets = listOf("display", "speaker", "both")
        val hasSpeaker = c.optString("speaker").startsWith("media_player.")
        speakerVoice = c.optString("speaker_voice", "display").takeIf { hasSpeaker && it in targets } ?: "display"
        speakerTimer = c.optString("speaker_timer", "display").takeIf { hasSpeaker && it in targets } ?: "display"
        speakerEntity = if (hasSpeaker) c.optString("speaker") else ""
        if (c.has("timer_entity")) timerEntity = c.optString("timer_entity").takeIf { it.startsWith("timer_list.") }.orEmpty()
        if (c.has("timer_end")) {
            timerEnd = c.optBoolean("timer_end", true); timerSound = c.optString("timer_sound", "default").ifEmpty { "default" }
            timerRing = c.optString("timer_ring", "short").ifEmpty { "short" }; timerEdge = c.optBoolean("timer_edge", false)
            timerSoundUrl = c.optString("timer_sound_url", "")
            prefs()?.edit()?.putBoolean("timer_end", timerEnd)?.putString("timer_sound", timerSound)?.putString("timer_ring", timerRing)
                ?.putBoolean("timer_edge", timerEdge)?.putString("timer_sound_url", timerSoundUrl)?.apply()
        }
        prefs()?.edit()?.putBoolean("enabled", enabled)?.putString("wake_word", wakeWordId)?.putInt("sensitivity", sensitivity)
            ?.putBoolean("sound", sound)?.putBoolean("paused", dnd)?.putString("tone", tone)?.putInt("tone_volume", toneVolume)?.apply()
        // ab 3.4.2b2: Mikrofon-Aufbereitung für die ESPHome-Sitzung (HA wendet sie an, wie bei Voice PE)
        espAudio = EspVoice.Audio(listOf("off", "low", "medium", "high", "max").indexOf(c.optString("noise_suppression", "off")).coerceAtLeast(0),
            c.optInt("auto_gain", 0).coerceIn(0, 31), c.optInt("mic_volume", 100).coerceIn(100, 1000) / 100f)
        reload = true
        apply()
    }

    /** ab 3.4.2b2: Aktivwörter aus HA (Auswahl „Aktivierungswort“ am ESPHome-Gerät). Bisherige Plätze bleiben, wenn möglich.
     *  Ab 3.4.6b3 aus dem ESPHome-Lesethread aufgerufen (vor der nächsten Konfigurationsabfrage). */
    @Synchronized fun setActive(w1: String, w2: String) {
        var a = w1; var b = w2
        if (b == wakeWordId || a == wakeWord2 && a != "off") { a = w2; b = w1 }  // nur Reihenfolge getauscht → Plätze (Ton, Farbe) halten
        if (a == "off") { a = b; b = "off" }
        if (a == "off" || (a == wakeWordId && b == wakeWord2)) return
        wakeWordId = a; wakeWord2 = if (b == a) "off" else b
        prefs()?.edit()?.putString("wake_word", wakeWordId)?.putString("wake_word_2", wakeWord2)?.apply()
        externalsChanged()
        reload = true
        main.post { onChange?.invoke() }
    }

    /** ab 3.4.2b2: HA hat eigene Wörter angeboten – gewählte laden (Hintergrund), danach Detektoren neu aufbauen. */
    fun externalsChanged() {
        val ctx = app ?: return
        for (id in listOf(wakeWordId, wakeWord2)) {
            if (!id.startsWith(EspVoice.EXT)) continue
            val e = EspVoice.externals[id.removePrefix(EspVoice.EXT)] ?: continue
            CustomWakeWord.ensureExternal(ctx, e) { reload = true }
        }
    }

    fun permitted(): Boolean = app?.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Mikrofon an/aus nach Einstellung und Recht (auch nach nachträglich erteiltem Recht aufrufen). */
    /** ab 2.29: Mikrofon kurz für die Spracheingabe (Dictate) abgeben. */
    @Volatile var paused = false; private set
    fun pause(on: Boolean) { if (paused != on) { paused = on; apply() } }

    fun apply() {
        // ab 3.4.2b2: Sprache über die ESPHome-API – Server des Displays läuft, solange der Sprachassistent an ist
        app?.let { BtProxy.setVoice(it, enabled) }
        val want = enabled && !paused && !dnd && MelFrontend.loaded && permitted()
        problem = when {
            !enabled -> null
            !MelFrontend.loaded -> "Mel-Bibliothek fehlt"
            !permitted() -> "Mikrofon-Recht fehlt"
            else -> problem
        }
        if (want && thread == null) {
            running = true
            val g = ++gen
            val prev = stopping
            thread = Thread({ loop(g, prev) }, "hapanel-voice").also { it.isDaemon = true; it.start() }
        } else if (!want && thread != null) {
            running = false
            gen++
            stopping = thread
            thread?.interrupt(); thread = null
            setState(State.OFF)
        }
        main.post { onChange?.invoke() }
    }

    /** Sprache an HA schicken (nach Aktivwort, bei Rückfrage oder Ansage mit Antwort). */
    fun beginStream() {
        if (thread == null) return
        streamSince = System.currentTimeMillis()
        setState(State.STREAM)
    }

    /** HA hat das Sprechende erkannt (stt-vad-end) bzw. die Sitzung ist aus: auf die Antwort warten. */
    fun endStream() {
        if (state == State.STREAM) { waitSince = System.currentTimeMillis(); setState(State.WAIT) }
    }

    /** Antwort fertig: wieder auf das Aktivwort hören. */
    fun idle() { if (thread != null) setState(State.LISTEN) }

    /** Ansage oder Antwort spielt: Aktivwort aus (sonst erkennt es sich selbst). */
    fun hold() { if (thread != null && state == State.LISTEN) { waitSince = System.currentTimeMillis(); setState(State.WAIT) } }

    private fun setState(s: State) {
        if (state == s) return
        state = s
        main.post { onChange?.invoke() }
    }

    fun beep(wakeWord: String? = null) {
        if (!sound || dnd) return
        // ab 3.1b10 Medien-Pfad (Stargate stellt den Mitteilungs-Stream bei jedem Start auf 0), ab 3.2b1 Ton + Lautstärke wählbar,
        // ab 3.2b5 je Aktivwort
        if (isSecond(wakeWord)) Tones.play(tone2, toneVolume2) else Tones.play(tone, toneVolume)
    }

    /** ab 3.4.7rc3: Ton nach dem Sprechen – HA hat das Satzende erkannt, das Mikrofon sendet nicht mehr (State WAIT).
     *  Immer am Display, auch wenn die Antwort auf einem Lautsprecher läuft. Pausiert („Nicht stören“) still. */
    fun thinkBeep() {
        if (thinkTone == "off" || dnd || state == State.STREAM) return
        Tones.play(thinkTone, thinkVolume)
    }

    /** ab 3.2b5: gehört das erkannte Wort zum zweiten Platz? */
    fun isSecond(wakeWord: String?) = wakeWord != null && wakeWord == wakeWord2 && wakeWord2 != wakeWordId

    /** Farbe des optischen Hinweises für das erkannte Wort. */
    fun colorFor(wakeWord: String?) = if (isSecond(wakeWord)) color2 else VoiceOverlay.color

    /** ab 3.2b1: Ton vorhören (Auftrag voice_preview der Integration bzw. adb --es voice_tone <id>). */
    // ab 3.4.6rc3: auch der Timer-Ton (Systemton „default“ bzw. Weckton „alarm“) über den Mitteilungsweg
    // ab 3.4.7rc1: Klingeltöne und eigene Tondatei (timer_sound_url)
    fun preview(id: String, volume: Int) = if (id == "default" || id == "alarm" || TimerTones.isFile(id)) Notifications.playSound(id, timerSoundUrl)
        else Tones.play(id, volume)

    /** Messmodus (adb --ei voice_bench 1..4): so viele Modelle laufen gleichzeitig, Zusatzmodelle lösen nichts aus.
     *  Jede Minute eine Zeile im App-Log mit Rechenzeit je Modell und CPU des Mikrofon-Threads. */
    fun bench(models: Int) {
        benchModels = models.coerceIn(0, WakeWord.IDS.size)
        reload = true
        AppLog.add("Sprachassistent: Messmodus ${if (benchModels == 0) "aus" else "$benchModels Modelle"}")
    }

    // --- Messmodus (ab 3.2b1, HA-Panel#48) ---
    private var extraOpen: List<WakeWord> = emptyList()
    private var stopOpen: WakeWord? = null
    private var benchSince = 0L
    private var benchCpu = 0L
    private var benchMaxUs = 0L

    /** Zusatzmodelle des Messmodus: die anderen Aktivwörter, Treffer werden verworfen. */
    private fun extras(ctx: Context, main: String, second: WakeWord?): List<WakeWord> {
        val n = (benchModels - 1 - (if (second != null) 1 else 0)).coerceAtLeast(0)
        extraOpen = WakeWord.IDS.filter { it != main && it != second?.id }.take(n).map { WakeWord.load(ctx, it, 0) }
        return extraOpen
    }

    private fun benchStep(main: WakeWord, ex: List<WakeWord>, iterUs: Long) {
        val now = SystemClock.elapsedRealtime()
        val cpu = SystemClock.currentThreadTimeMillis()
        if (iterUs > benchMaxUs) benchMaxUs = iterUs
        if (benchSince == 0L) { benchSince = now; benchCpu = cpu; benchMaxUs = 0; main.takeStats(); ex.forEach { it.takeStats() }; return }
        if (now - benchSince < 60_000) return
        val pct = (cpu - benchCpu) * 100f / (now - benchSince)
        val models = (listOf(main) + ex).joinToString(", ") { m ->
            val (calls, avg, p95) = m.takeStats()
            "${m.id} Ø %.2f ms p95 %.2f ms (%d/min)".format(avg, p95, calls)
        }
        AppLog.add("Messung Aktivwort: ${1 + ex.size} Modelle, CPU %.1f %% eines Kerns, längster Durchlauf %.1f ms (Takt 10 ms); %s"
            .format(pct, benchMaxUs / 1000f, models))
        benchSince = now; benchCpu = cpu; benchMaxUs = 0
    }

    private var ww2: WakeWord? = null

    /** ab 3.2b5: Detektor des zweiten Aktivworts (null = aus). */
    private fun loadSecond(ctx: Context, main: String): WakeWord? =
        wakeWord2.takeIf { it != main && (it in WakeWord.IDS || (it == CustomWakeWord.ID && CustomWakeWord.ready(ctx, customUrl)) ||
            (it.startsWith(EspVoice.EXT) && CustomWakeWord.extReady(ctx, it))) }
            ?.let { WakeWord.load(ctx, it, sensitivity2) }?.let { w -> if (w.id == main) { w.close(); null } else w }

    @SuppressLint("MissingPermission")
    private fun loop(g: Int, prev: Thread?) {
        val ctx = app ?: return
        var mel: MelFrontend? = null
        var ww: WakeWord? = null
        var own2: WakeWord? = null
        var ownExtra: List<WakeWord> = emptyList()
        var rec: AudioRecord? = null
        try {
            // ab 3.4.4b9: erst wenn der vorige Thread das Mikrofon freigegeben hat (Android 8 gibt es nur einem)
            if (prev != null && prev.isAlive) {
                prev.join(3000)
                if (prev.isAlive) AppLog.add("Sprachassistent: voriges Mikrofon nach 3 s noch nicht frei")
            }
            if (gen != g) return
            mel = MelFrontend()
            if (!mel.ok) { problem = "Mel-Frontend nicht verfügbar"; return }
            var w = WakeWord.load(ctx, wakeWordId, sensitivity)
            ww = w
            var w2 = loadSecond(ctx, w.id); ww2 = w2; own2 = w2
            var extra = extras(ctx, w.id, w2); ownExtra = extra
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { problem = "Mikrofon nicht verfügbar"; return }
            rec.startRecording()
            problem = null
            setState(State.LISTEN)
            AppLog.add("Sprachassistent: hört auf ${w.id} (Schwelle ${"%.2f".format(w.cutoff)})" +
                (w2?.let { " und ${it.id} (Schwelle ${"%.2f".format(it.cutoff)})" } ?: ""))
            val buf = ShortArray(160)
            val out = ByteArray(CHUNK_BYTES)
            var outPos = 0
            // Pre-wake-Ring nur solange HA WAKE_WORD_AUDIO will (kein Extraaufwand sonst)
            val preWake = PcmRing(PcmRing.PRE_WAKE_SAMPLES)
            var lastState = State.LISTEN
            var stopModel: WakeWord? = null
            var stopFailed = false
            while (running && gen == g && !Thread.currentThread().isInterrupted) {
                if (reload) {
                    reload = false
                    w.close(); w = WakeWord.load(ctx, wakeWordId, sensitivity); ww = w
                    w2?.close(); w2 = loadSecond(ctx, w.id); ww2 = w2; own2 = w2
                    extra.forEach { it.close() }; extra = extras(ctx, w.id, w2); ownExtra = extra
                    benchSince = 0L
                    AppLog.add("Sprachassistent: Aktivwort ${w.id} (Schwelle ${"%.2f".format(w.cutoff)})" +
                        (w2?.let { " und ${it.id} (Schwelle ${"%.2f".format(it.cutoff)})" } ?: ""))
                }
                // ab 3.4.7rc1: „Stopp“-Modell nur während ein Timer klingelt (spart Rechenzeit)
                if (stopWanted && stopModel == null && !stopFailed) {
                    stopModel = runCatching { WakeWord.loadStop(ctx) }.onFailure { stopFailed = true; AppLog.add("Stopp-Modell: ${it.message}") }.getOrNull()
                    stopOpen = stopModel
                } else if (!stopWanted && stopModel != null) {
                    stopModel.close(); stopModel = null; stopOpen = null
                }
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { if (n < 0) { problem = "Mikrofon liest nicht ($n)"; Thread.sleep(500) }; continue }
                val s = state
                if (s != lastState) {
                    if (s == State.LISTEN) {
                        mel.reset(); w.reset(); w2?.reset(); extra.forEach { it.reset() }; stopModel?.reset()
                        preWake.clear()
                    }
                    outPos = 0
                    lastState = s
                }
                val now = System.currentTimeMillis()
                when (s) {
                    State.LISTEN -> {
                        if (EspVoice.wakeWordAudio) preWake.write(buf, n)
                        var hit: WakeWord? = null
                        val cur = w
                        val cur2 = w2
                        val ex = extra
                        val stop = stopModel
                        var stopHit = false
                        val t0 = if (benchModels > 0) System.nanoTime() else 0L
                        mel.feed(buf, n) { row, off ->
                            // beide Modelle bekommen jede Zeile (Zustand im Modell), das erste erkannte gewinnt
                            if (cur.push(row, off) && hit == null) hit = cur
                            if (cur2 != null && cur2.push(row, off) && hit == null) hit = cur2
                            for (e in ex) if (e.push(row, off)) e.reset()
                            if (stop != null && stop.push(row, off)) stopHit = true
                        }
                        // ab 3.4.7rc1: beim Klingeln beenden „Stopp“ und das Aktivwort das Klingeln, keine Sitzung
                        if ((stopHit || hit != null) && stopWanted && now - lastWake > COOLDOWN_MS) {
                            lastWake = now
                            AppLog.add("Sprachassistent: ${if (stopHit) "„Stopp“" else "Aktivwort"} beim Klingeln")
                            mel.reset(); cur.reset(); cur2?.reset(); stop?.reset()
                            hit = null
                            main.post { onStop?.invoke() }
                        }
                        lastScore = maxOf(cur.lastScore, cur2?.lastScore ?: 0f)
                        if (benchModels > 0) benchStep(cur, listOfNotNull(cur2) + ex, (System.nanoTime() - t0) / 1000)
                        val got = hit
                        if (got != null && now - lastWake > COOLDOWN_MS) {
                            lastWake = now
                            waitSince = now
                            setState(State.WAIT)  // VoiceUi schaltet nach dem Start in HA auf STREAM
                            lastState = State.WAIT
                            val pcm = if (EspVoice.wakeWordAudio && preWake.size > 0) preWake.toPcmBytes() else null
                            preWake.clear()
                            val hitInfo = WakeHit(got.id, got.windowAverage(), got.cutoff, pcm)
                            main.post { onWake?.invoke(hitInfo) }
                        }
                    }
                    State.STREAM -> {
                        var sum = 0.0
                        for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                        level = (Math.sqrt(sum / n) / 8000.0).toFloat().coerceIn(0f, 1f)
                        for (i in 0 until n) {
                            out[outPos++] = (buf[i].toInt() and 0xFF).toByte()
                            out[outPos++] = (buf[i].toInt() shr 8).toByte()
                            if (outPos == out.size) {
                                val chunk = out.copyOf()
                                main.post { onAudio?.invoke(chunk) }
                                outPos = 0
                            }
                        }
                        if (now - streamSince > MAX_STREAM_MS) {
                            waitSince = now
                            setState(State.WAIT)
                            main.post { onStreamTimeout?.invoke() }
                        }
                    }
                    State.WAIT -> if (now - waitSince > MAX_WAIT_MS) setState(State.LISTEN)
                    // ab 3.4.4b9: läuft der Thread, ist OFF falsch (z. B. von außen gesetzt) – wieder zuhören statt stumm hängen
                    State.OFF -> if (running && gen == g) { AppLog.add("Sprachassistent: Zustand aus bei laufendem Mikrofon, höre wieder zu"); setState(State.LISTEN) }
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            problem = "Fehler: ${e.message ?: e.javaClass.simpleName}"
            AppLog.add("Sprachassistent: $problem")
        } finally {
            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            // nur die eigenen Modelle schließen – ww2/extraOpen können schon dem neuen Thread gehören
            ww?.close(); own2?.close(); mel?.close(); ownExtra.forEach { it.close() }; stopOpen?.close(); stopOpen = null
            if (gen == g) {
                ww2 = null; extraOpen = emptyList()
                if (thread === Thread.currentThread()) thread = null
                state = State.OFF
                main.post { onChange?.invoke() }
            }
        }
    }
}
