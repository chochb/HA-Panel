package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.View
import android.widget.EditText
import android.widget.PopupWindow
import org.json.JSONObject
import java.util.UUID

/**
 * ab 2.29 (HP-106): Spracheingabe für Textfelder. Hat ein Feld den Fokus, erscheint rechts darin ein Mikrofon;
 * Tippen nimmt auf (16 kHz mono) und schickt das Audio über „hapanel/device/dictate“ an HA (Integration ab 0.61.0),
 * die nur die Spracherkennung der Assist-Pipeline laufen lässt. Der erkannte Text wird an der Schreibmarke eingefügt.
 * Ein laufender Sprachassistent (Aktivwort) gibt das Mikrofon dafür kurz ab.
 * 2.29b2: Hat das Gerät eine Android-Spracherkennung (z. B. nachinstalliert), wird diese genutzt; sonst HA.
 */
object Dictate {
    private const val RATE = 16000
    private const val CHUNK = 1600
    private const val MAX_MS = 15_000L

    /** Nachricht an HA (setzt MainActivity); false = keine Verbindung. */
    var send: ((JSONObject) -> Boolean)? = null
    var notify: ((String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var popup: PopupWindow? = null
    private var mic: IconView? = null
    private var target: EditText? = null
    private var session = ""
    @Volatile private var recording = false
    private var thread: Thread? = null
    /** Laufende Android-Erkennung (null = HA-Weg). */
    private var sr: SpeechRecognizer? = null
    /** ab 2.29b9: Ziel ist die Tastatur-Spracheingabe (VoiceIme) statt eines eigenen Textfelds. */
    private var sink: ((String) -> Unit)? = null
    private var imeEnd: (() -> Unit)? = null
    private var imeCtx: Context? = null
    private val hideLater = Runnable { if (!recording) dismiss() }
    private val timeout = Runnable { if (recording) finish(false) }

    private fun secret(e: EditText): Boolean {
        val v = e.inputType and InputType.TYPE_MASK_VARIATION
        return v == InputType.TYPE_TEXT_VARIATION_PASSWORD || v == InputType.TYPE_NUMBER_VARIATION_PASSWORD ||
            v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            (e.inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
    }

    /** Aus dem Fokus-Listener eines Textfelds. */
    fun focus(e: EditText, has: Boolean) {
        if (has) {
            if (secret(e) || (send == null && !android(e.context)) || !e.isAttachedToWindow) return
            main.removeCallbacks(hideLater)
            if (recording && target !== e) finish(true)
            target = e
            show(e)
        } else if (target === e) main.postDelayed(hideLater, 200)
    }

    private fun show(e: EditText) {
        val ctx = e.context
        val size = ctx.dpi(40)
        val icon = mic ?: IconView(ctx, 24, false).also { mic = it }
        icon.set("mdi:microphone", if (recording) C.PRIMARY else C.DIM, false)
        icon.isClickable = true
        icon.background = pressBg(ctx, Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 20f)
        icon.setOnClickListener { if (recording) finish(false) else start() }
        val p = popup ?: PopupWindow(icon, size, size, false).also { it.isTouchable = true; it.isOutsideTouchable = false; popup = it }
        val x = e.width - size - ctx.dpi(4)
        val y = -(e.height + size) / 2
        runCatching { if (p.isShowing) p.update(e, x, y, size, size) else p.showAsDropDown(e, x, y) }
    }

    fun dismiss() {
        runCatching { popup?.dismiss() }
        popup = null; mic = null
        if (recording) finish(true)
        target = null
    }

    private fun android(ctx: Context) = runCatching { SpeechRecognizer.isRecognitionAvailable(ctx) }.getOrDefault(false)

    private fun start() {
        if (!Voice.permitted()) { notify?.invoke(I18n.s(R.string.txt_microphone_permission_missing)); imeDone(); return }
        val ctx = (if (sink != null) imeCtx else target?.context) ?: target?.context ?: return
        if (android(ctx) && startAndroid(ctx)) return
        startHa()
    }

    private fun busy() {
        recording = true
        mic?.set("mdi:microphone", C.PRIMARY, false)
        mic?.animate()?.alpha(0.4f)?.setDuration(600)?.withEndAction(pulse)?.start()
        main.postDelayed(timeout, MAX_MS)
    }

    /** Android-eigene Spracherkennung; false = nicht startbar. */
    private fun startAndroid(ctx: Context): Boolean {
        val r = runCatching { SpeechRecognizer.createSpeechRecognizer(ctx) }.getOrNull() ?: return false
        session = ""
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) {
                val text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                endAndroid()
                if (text.isNotEmpty()) insert(text)
                imeDone()
            }
            override fun onError(code: Int) {
                if (sr !== r) return
                endAndroid()
                when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> imeDone()
                    else -> {
                        AppLog.add("Spracheingabe Android: Fehler $code")
                        if (send != null) startHa() else { notify?.invoke(I18n.s(R.string.txt_dictation_failed)); imeDone() }
                    }
                }
            }
            override fun onEndOfSpeech() { if (recording && sr === r) stopUi() }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, I18n.s(R.string.txt_en_us))
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        Voice.pause(true)
        sr = r
        if (runCatching { r.startListening(i) }.isFailure) { sr = null; runCatching { r.destroy() }; Voice.pause(false); return false }
        busy()
        return true
    }

    private fun endAndroid() {
        val r = sr ?: return
        sr = null
        runCatching { r.destroy() }
        stopUi()
    }

    /** Aufnahme-Anzeige zurücksetzen, Aktivwort wieder frei. */
    private fun stopUi() {
        if (!recording) return
        recording = false
        main.removeCallbacks(timeout)
        mic?.animate()?.cancel(); mic?.alpha = 1f
        mic?.set("mdi:microphone", C.DIM, false)
        main.postDelayed({ Voice.pause(false) }, 300)
    }

    @SuppressLint("MissingPermission")
    private fun startHa() {
        session = UUID.randomUUID().toString()
        if (send?.invoke(msg("start")) != true) { notify?.invoke(I18n.s(R.string.txt_no_connection_to_ha)); imeDone(); return }
        Voice.pause(true)
        busy()
        val sid = session
        thread = Thread({ record(sid) }, "hapanel-dictate").also { it.isDaemon = true; it.start() }
    }

    private val pulse: Runnable = object : Runnable {
        override fun run() {
            val m = mic ?: return
            if (!recording) { m.alpha = 1f; return }
            m.animate().alpha(if (m.alpha < 0.7f) 1f else 0.4f).setDuration(600).withEndAction(this).start()
        }
    }

    @SuppressLint("MissingPermission")
    private fun record(sid: String) {
        var rec: AudioRecord? = null
        try {
            // Sprachassistent gibt das Mikrofon frei (Thread endet asynchron)
            Thread.sleep(150)
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { main.post { fail(I18n.s(R.string.txt_microphone_not_available)) }; return }
            rec.startRecording()
            val buf = ShortArray(CHUNK)
            val out = ByteArray(CHUNK * 2)
            while (recording && sid == session) {
                var got = 0
                while (got < CHUNK && recording) { val n = rec.read(buf, got, CHUNK - got); if (n <= 0) break; got += n }
                if (got <= 0) break
                for (i in 0 until got) { out[2 * i] = (buf[i].toInt() and 0xFF).toByte(); out[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }
                val data = Base64.encodeToString(out, 0, got * 2, Base64.NO_WRAP)
                main.post { if (sid == session) send?.invoke(msg("audio").put("data", data)) }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            AppLog.add("Spracheingabe: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { rec?.stop() }; runCatching { rec?.release() }
        }
    }

    private fun t(de: String, en: String) = if (I18n.de) de else en

    private fun msg(op: String) = JSONObject().put("type", "hapanel/device/dictate").put("op", op).put("session", session)

    /** Aufnahme beenden; abort = ohne Ergebnis. */
    private fun finish(abort: Boolean) {
        sr?.let { r ->
            if (abort) { runCatching { r.cancel() }; endAndroid() } else { runCatching { r.stopListening() }; stopUi() }
            return
        }
        if (!recording) return
        thread?.interrupt(); thread = null
        send?.invoke(msg(if (abort) "stop" else "end"))
        if (abort) session = ""
        stopUi()
    }

    private fun fail(text: String) {
        finish(true)
        notify?.invoke(text)
        imeDone()
    }

    /** ab 2.29b9: Aufnahme für die Tastatur-Spracheingabe (Mikro-Taste der Tastatur); end = zurück zur Tastatur. */
    fun startIme(ctx: Context, commit: (String) -> Unit, end: () -> Unit) {
        if (recording) finish(true)
        sink = commit; imeEnd = end; imeCtx = ctx
        start()
    }

    /** Tastatur-Spracheingabe abbrechen (Fenster geschlossen oder „Tastatur“ getippt). */
    fun cancelIme() {
        if (sink == null) return
        if (recording) finish(true)
        session = ""
        sink = null; imeEnd = null; imeCtx = null
    }

    fun imeActive() = sink != null && recording

    private fun imeDone() {
        val e = imeEnd ?: return
        sink = null; imeEnd = null; imeCtx = null
        main.post(e)
    }

    /** „dictate_event“ der Integration. */
    fun onEvent(ev: JSONObject) {
        if (ev.optString("session") != session || session.isEmpty()) return
        when (ev.optString("event")) {
            "listening_end" -> finish(false)
            "text" -> {
                finish(false)
                val t = ev.optString("text").trim()
                if (t.isNotEmpty()) insert(t)
                session = ""
                imeDone()
            }
            "error" -> {
                AppLog.add("Spracheingabe: ${ev.optString("code")} ${ev.optString("message")}")
                fail(I18n.s(R.string.txt_dictation) + ev.optString("message").ifEmpty { I18n.s(R.string.err_generic) })
                session = ""
            }
        }
    }

    private fun insert(text: String) {
        sink?.let { it(text); return }
        val e = target ?: return
        val ed = e.text ?: return
        val s = maxOf(0, minOf(e.selectionStart, e.selectionEnd)).coerceAtMost(ed.length)
        val en = maxOf(e.selectionStart, e.selectionEnd).coerceIn(s, ed.length)
        val before = if (s > 0 && !ed[s - 1].isWhitespace()) " " else ""
        ed.replace(s, en, before + text)
        e.setSelection((s + before.length + text.length).coerceAtMost(e.text.length))
    }

    /** Ab 2.29: Felder ohne fieldOf (z. B. To-do-Eingabe) einbinden; vorhandenen Listener behalten. */
    fun attach(e: EditText, other: View.OnFocusChangeListener? = null) {
        e.setOnFocusChangeListener { v, f -> other?.onFocusChange(v, f); focus(e, f) }
    }

    /** ab 2.54 (HP-125): Feld ist verrutscht (Tastatur, KeyboardOut.avoid) → Mikro neu an das Feld setzen. */
    fun reposition() { val e = target ?: return; if (popup?.isShowing == true && e.isAttachedToWindow) show(e) }
}
