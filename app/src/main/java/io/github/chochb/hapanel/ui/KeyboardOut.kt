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

    /**
     * ab 2.54 (HP-125): Fenster im Vollbild (FLAG_FULLSCREEN/LAYOUT_NO_LIMITS) bekommen von Android kein adjustResize –
     * die Tastatur legt sich über das Popup. Hier wird die Tastaturhöhe aus dem sichtbaren Fensterbereich gemessen und
     * als Abstand unten gesetzt; Inhalte mit Gravity CENTER/BOTTOM rücken dadurch über die Tastatur.
     */
    fun avoid(root: android.view.ViewGroup) {
        val vis = Rect()
        val base = root.paddingBottom
        fun apply(ime: Int) {
            val want = base + ime
            if (root.paddingBottom != want) {
                root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, want)
                root.post { Dictate.reposition() }
            }
        }
        // Android 11+: Tastaturhöhe aus den Fenster-Insets (der sichtbare Bereich schrumpft bei LAYOUT_NO_LIMITS nicht)
        if (android.os.Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, ins ->
            apply(ins.getInsets(android.view.WindowInsets.Type.ime()).bottom)
            v.onApplyWindowInsets(ins)
        }
        // älter: sichtbarer Fensterbereich
        root.viewTreeObserver.addOnGlobalLayoutListener {
            if (!root.isAttachedToWindow || android.os.Build.VERSION.SDK_INT >= 30) return@addOnGlobalLayoutListener
            root.getWindowVisibleDisplayFrame(vis)
            val full = root.rootView.height
            apply((full - vis.bottom).takeIf { it > root.context.dpi(80) } ?: 0)
        }
    }

    /** IME-Aktion „Fertig“ (ohne eigene Behandlung): Tastatur schließen. true = verbraucht. */
    fun done(f: EditText, actionId: Int): Boolean {
        if (actionId != EditorInfo.IME_ACTION_DONE) return false
        hide(f); return true
    }
}
