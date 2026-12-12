package io.github.chochb.hapanel

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

// Sprachassistent (ab 1.94, HP-085): Mikrofon dauerhaft, Aktivwort auf dem Display (WakeWord), danach Sprache an HA
// (Integration ab 0.46.0, Assist-Satellit). Zustände: LISTEN (Aktivwort), STREAM (Sprache an HA), WAIT (Antwort läuft).
// Anbindung an HA und Wiedergabe: app/VoiceUi.kt.
object Voice {
    enum class State { OFF, LISTEN, STREAM, WAIT }

    private const val RATE = 16000
    private const val CHUNK = 1600            // 100 ms je Nachricht an HA
    private const val MAX_STREAM_MS = 15_000L // Rückfall, falls HA das Sprechende nicht meldet
    private const val MAX_WAIT_MS = 60_000L
    private const val COOLDOWN_MS = 2_000L

    @Volatile var state = State.OFF
        private set
    var enabled = false; private set
    var wakeWordId = WakeWord.IDS[0]; private set
    var sensitivity = 50; private set
    var sound = true; private set
    @Volatile var problem: String? = null; private set
    @Volatile var lastScore = 0f; private set

    /** Hauptthread: Aktivwort erkannt (Kennung) – VoiceUi startet die Sitzung in HA. */
    var onWake: ((String) -> Unit)? = null
    /** Hauptthread: 100 ms PCM (16 Bit LE) der laufenden Sitzung. */
    var onAudio: ((ByteArray) -> Unit)? = null
    /** Hauptthread: Sitzung lokal beendet (Höchstdauer). */
    var onStreamTimeout: (() -> Unit)? = null
    var onChange: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var reload = false
    private var streamSince = 0L
    private var waitSince = 0L
    private var lastWake = 0L

    private fun prefs() = app?.getSharedPreferences("voice", Context.MODE_PRIVATE)

    fun start(ctx: Context) {
        app = ctx.applicationContext
        prefs()?.let { p ->
            enabled = p.getBoolean("enabled", false)
            wakeWordId = p.getString("wake_word", wakeWordId) ?: wakeWordId
            sensitivity = p.getInt("sensitivity", 50)
            sound = p.getBoolean("sound", true)
        }
        apply()
    }

    /** Auftrag voice_config der Integration. */
    fun configure(c: JSONObject) {
        enabled = c.optBoolean("enabled", false)
        wakeWordId = c.optString("wake_word", wakeWordId).ifEmpty { wakeWordId }
        sensitivity = c.optInt("sensitivity", 50)
        sound = c.optBoolean("sound", true)
        prefs()?.edit()?.putBoolean("enabled", enabled)?.putString("wake_word", wakeWordId)?.putInt("sensitivity", sensitivity)
            ?.putBoolean("sound", sound)?.apply()
        reload = true
        apply()
    }

    fun permitted(): Boolean = app?.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Mikrofon an/aus nach Einstellung und Recht (auch nach nachträglich erteiltem Recht aufrufen). */
    /** ab 2.29: Mikrofon kurz für die Spracheingabe (Dictate) abgeben. */
    @Volatile var paused = false; private set
    fun pause(on: Boolean) { if (paused != on) { paused = on; apply() } }

    fun apply() {
        val want = enabled && !paused && MelFrontend.loaded && permitted()
        problem = when {
            !enabled -> null
            !MelFrontend.loaded -> "Mel-Bibliothek fehlt"
            !permitted() -> "Mikrofon-Recht fehlt"
            else -> problem
        }
        if (want && thread == null) {
            running = true
            thread = Thread({ loop() }, "hapanel-voice").also { it.isDaemon = true; it.start() }
        } else if (!want && thread != null) {
            running = false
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

    fun beep() {
        if (!sound) return
        runCatching {
            // ab 3.1b10 (HA-Panel#48): media stream like the touch sound – Shelly Stargate sets the notification
            // stream to 0 on every boot, the confirmation beep was silent on the XL
            val t = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            t.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            main.postDelayed({ t.release() }, 400)
        }
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val ctx = app ?: return
        var mel: MelFrontend? = null
        var ww: WakeWord? = null
        var rec: AudioRecord? = null
        try {
            mel = MelFrontend()
            if (!mel.ok) { problem = "Mel-Frontend nicht verfügbar"; return }
            var w = WakeWord.load(ctx, wakeWordId, sensitivity)
            ww = w
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { problem = "Mikrofon nicht verfügbar"; return }
            rec.startRecording()
            problem = null
            setState(State.LISTEN)
            AppLog.add("Sprachassistent: hört auf ${w.id} (Schwelle ${"%.2f".format(w.cutoff)})")
            val buf = ShortArray(160)
            val out = ByteArray(CHUNK * 2)
            var outPos = 0
            var lastState = State.LISTEN
            while (running && !Thread.currentThread().isInterrupted) {
                if (reload) {
                    reload = false
                    w.close(); w = WakeWord.load(ctx, wakeWordId, sensitivity); ww = w
                    AppLog.add("Sprachassistent: Aktivwort ${w.id} (Schwelle ${"%.2f".format(w.cutoff)})")
                }
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { if (n < 0) { problem = "Mikrofon liest nicht ($n)"; Thread.sleep(500) }; continue }
                val s = state
                if (s != lastState) {
                    if (s == State.LISTEN) { mel.reset(); w.reset() }
                    outPos = 0
                    lastState = s
                }
                val now = System.currentTimeMillis()
                when (s) {
                    State.LISTEN -> {
                        var hit = false
                        val cur = w
                        mel.feed(buf, n) { row, off -> if (!hit && cur.push(row, off)) hit = true }
                        lastScore = cur.lastScore
                        if (hit && now - lastWake > COOLDOWN_MS) {
                            lastWake = now
                            waitSince = now
                            setState(State.WAIT)  // VoiceUi schaltet nach dem Start in HA auf STREAM
                            lastState = State.WAIT
                            val id = cur.id
                            main.post { onWake?.invoke(id) }
                        }
                    }
                    State.STREAM -> {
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
                    State.OFF -> {}
                }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            problem = "Fehler: ${e.message ?: e.javaClass.simpleName}"
            AppLog.add("Sprachassistent: $problem")
        } finally {
            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            ww?.close(); mel?.close()
            if (thread === Thread.currentThread()) thread = null
            state = State.OFF
            main.post { onChange?.invoke() }
        }
    }
}
