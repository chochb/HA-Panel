package io.github.chochb.hapanel

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * ab 2.29b9 (HP-106): Spracheingabe als Eingabemethode mit Untertyp „voice“. Die Mikro-Taste der Tastatur (AOSP)
 * schaltet hierher; die Aufnahme läuft wie bei der Spracheingabe im Feld (Android-Erkennung oder HA-STT), der Text
 * wird an der Schreibmarke eingefügt, danach geht es zurück zur Tastatur. Aktiviert wird sie von der App selbst
 * (enabled_input_methods, Recht WRITE_SECURE_SETTINGS), siehe [enable].
 */
class VoiceIme : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private var label: TextView? = null
    private val guard = Runnable { back() }

    override fun onCreateInputView(): View {
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.TILE); setPadding((16 * d).toInt(), 0, (8 * d).toInt(), 0)
            minimumHeight = (88 * d).toInt()
        }
        val mic = IconView(this, 32, false).apply { set("mdi:microphone", C.PRIMARY, false) }
        root.addView(mic, LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt()))
        label = TextView(this).apply {
            setTextColor(C.TEXT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding((12 * d).toInt(), 0, 0, 0)
        }
        root.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        val kb = IconView(this, 28, false).apply {
            set("mdi:keyboard-outline", C.DIM, false); isClickable = true
            background = pressBg(this@VoiceIme, android.graphics.Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 24f)
            setOnClickListener { Dictate.cancelIme(); back() }
        }
        root.addView(kb, LinearLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt()))
        return root
    }

    /** ab 2.54 (HP-125): nie Vollbild-Eingabe (Querformat zeigte sonst einen weißen Textkasten statt des Feldes). */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (restarting && Dictate.imeActive()) return
        label?.text = I18n.s(R.string.txt_speak_now)
        main.removeCallbacks(guard); main.postDelayed(guard, 30_000L)
        Dictate.startIme(this, { text -> commit(text) }, { back() })
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        main.removeCallbacks(guard)
        Dictate.cancelIme()
        super.onFinishInputView(finishingInput)
    }

    private fun commit(text: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)
        val sp = if (!before.isNullOrEmpty() && !before.last().isWhitespace()) " " else ""
        ic.commitText(sp + text, 1)
    }

    /** Zurück zur vorherigen Tastatur. */
    @Suppress("DEPRECATION")
    private fun back() {
        main.removeCallbacks(guard)
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 28) switchToPreviousInputMethod()
            else (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).switchToLastInputMethod(window?.window?.attributes?.token)
        }.getOrDefault(false)
        if (!ok) requestHideSelf(0)
    }

    companion object {
        /** In der Liste aktiver Eingabemethoden eintragen (damit die Mikro-Taste der Tastatur sie findet). */
        fun enable(ctx: android.content.Context) {
            runCatching {
                val me = android.content.ComponentName(ctx, VoiceIme::class.java).flattenToShortString()
                val cr = ctx.contentResolver
                val cur = android.provider.Settings.Secure.getString(cr, android.provider.Settings.Secure.ENABLED_INPUT_METHODS).orEmpty()
                if (cur.split(':').any { it.substringBefore(';') == me }) return
                android.provider.Settings.Secure.putString(cr, android.provider.Settings.Secure.ENABLED_INPUT_METHODS, if (cur.isEmpty()) me else "$cur:$me")
                AppLog.add("Spracheingabe: als Eingabemethode aktiviert")
            }.onFailure { AppLog.add("Spracheingabe: Eingabemethode nicht aktivierbar (${it.javaClass.simpleName})") }
        }
    }
}
