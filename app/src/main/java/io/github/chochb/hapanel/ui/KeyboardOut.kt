package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/**
 * ab 2.29b8: Tastatur einklappen ohne Zurück-Taste (Kiosk). Tippen außerhalb des fokussierten Textfelds schließt die
 * Tastatur und nimmt den Fokus weg; „Fertig“ auf der Tastatur schließt sie ebenfalls (siehe [done]).
 */
object KeyboardOut {
    private val r = Rect()

    fun onTouch(win: Window?, ev: MotionEvent) {
        if (ev.actionMasked != MotionEvent.ACTION_DOWN || win == null) return
        val f = win.currentFocus as? EditText ?: return
        f.getGlobalVisibleRect(r)
        // etwas Rand: Cursor-Griffe und Feldrand zählen zum Feld
        r.inset(-f.context.dpi(8), -f.context.dpi(8))
        if (r.contains(ev.rawX.toInt(), ev.rawY.toInt())) return
        hide(f)
    }

    fun hide(f: EditText) {
        (f.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(f.windowToken, 0)
        f.clearFocus()
    }

    /** IME-Aktion „Fertig“ (ohne eigene Behandlung): Tastatur schließen. true = verbraucht. */
    fun done(f: EditText, actionId: Int): Boolean {
        if (actionId != EditorInfo.IME_ACTION_DONE) return false
        hide(f); return true
    }
}
