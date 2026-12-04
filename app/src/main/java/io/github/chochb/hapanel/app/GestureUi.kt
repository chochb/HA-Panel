package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

// Gesten (ab 1.99, HP-068): Anbindung an Aktivität und HA, Aufnahme und Bearbeiten in den Einstellungen.

internal fun MainActivity.setupGestures() {
    Gestures.dp = resources.displayMetrics.density
    Gestures.init(prefs)
    Gestures.screenW = resources.displayMetrics.widthPixels; Gestures.screenH = resources.displayMetrics.heightPixels
    // ab 2.01: ohne passende Kombination Tippgesten (Doppel-/Dreifachtippen, lang, mehrere Finger) als „Tippen“ an HA
    Gestures.onSequence = { seq ->
        val c = Gestures.match(seq, Gestures.combos)
        if (c != null) runGesture(c) else Gestures.tapEvent(seq)?.let { sendGesture("tap", it) }
    }
    Gestures.onSwipe = { type -> sendGesture("swipe", type) }
    Gestures.ownsMultiTouch = { x, y -> hitMap(window.decorView, x.toInt(), y.toInt()) }
    // geänderte Kombinationen: Ereignistypen der Entität „Geste“ neu melden
    Gestures.onChange = { handler.post { Screen.onChange?.invoke() } }
}

private val hitLoc = IntArray(2)

/** Karte (Karte mit Zwei-Finger-Zoom) unter dem Punkt? */
private fun hitMap(v: View, x: Int, y: Int): Boolean {
    if (v.visibility != View.VISIBLE) return false
    v.getLocationOnScreen(hitLoc)
    if (x < hitLoc[0] || y < hitLoc[1] || x >= hitLoc[0] + v.width || y >= hitLoc[1] + v.height) return false
    if (v is MapCardView) return true
    if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) if (hitMap(v.getChildAt(i), x, y)) return true
    return false
}

internal fun MainActivity.runGesture(c: Gestures.Combo) {
    AppLog.add("Geste „${c.name}“ (${GestureText.label(c.seq)}): ${GestureText.action(c.action)}")
    when (c.action) {
        "restart" -> restartApp(log = false)
        "settings" -> { lastSwipeDir = 0; viewIndex = SETTINGS_INDEX; navPending = true; render() }
        "home" -> firstMain()?.let { lastSwipeDir = 0; viewIndex = it; viewExplicit = false; navPending = true; render() }
        "reconnect" -> reconnect()
        else -> sendGesture("combo", c.name)
    }
}

/** Ereignis an die Integration (ab 0.49.0 „hapanel/device/gesture“; ältere lehnt ab, dann bleibt es beim Protokoll). */
internal fun MainActivity.sendGesture(kind: String, name: String) {
    val c = client ?: return
    if (deviceId.isEmpty()) return
    c.request(JSONObject().put("type", "hapanel/device/gesture").put("device_id", deviceId).put("kind", kind).put("gesture", name)) { ok, msg ->
        if (!ok) AppLog.add("Geste nicht gemeldet: ${msg.optJSONObject("error")?.optString("message") ?: "Fehler"}")
    }
}

/** Einstellungsseite nach Änderung der Gesten neu bauen (Zeilen je Kombination). */
internal fun MainActivity.refreshSettingsPage() {
    pages.remove(SETTINGS_INDEX)?.panel?.clear()
    if (viewIndex == SETTINGS_INDEX) render()
}

/** Geste aufnehmen bzw. bearbeiten (index -1 = neu): Feld zum Ausführen, Name, Funktion. */
internal fun MainActivity.editGesture(index: Int) {
    val old = Gestures.combos.getOrNull(index)
    val d = HaDialog(this, if (old == null) I18n.s(R.string.settings_new_gesture) else I18n.s(R.string.settings_gesture_edit))
    var seq: List<String> = old?.seq ?: emptyList()
    var act = old?.action ?: "ha"
    val shown = TextView(this).apply { haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.CENTER; setPadding(dpi(8), dpi(8), dpi(8), dpi(8)) }
    fun showSeq(s: List<String>, live: Boolean) {
        shown.text = if (s.isEmpty()) I18n.s(R.string.settings_gesture_instruction)
            else GestureText.label(s) + if (live) " …" else ""
    }
    val pad = object : LinearLayout(this) {
        override fun onTouchEvent(e: MotionEvent): Boolean { Gestures.onTouch(e); return true }
        override fun onInterceptTouchEvent(e: MotionEvent) = true
    }.apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { cornerRadius = dpf(12f); setStroke(dpi(1), C.DIM); setColor(over(C.DIALOG, C.TEXT, 0.04f)) }
        addView(shown, LinearLayout.LayoutParams(-1, -2))
    }
    fun record() {
        showSeq(emptyList(), false)
        Gestures.startRecording({ s -> showSeq(s, true) }) { s -> seq = s; showSeq(s, false) }
    }
    d.content.addView(pad, LinearLayout.LayoutParams(-1, dpi(220)).apply { setMargins(dpi(24), dpi(8), dpi(24), dpi(8)) })
    val name = HaDialog.fieldOf(this, I18n.s(R.string.settings_name)).apply { isSingleLine = true; haFont("m", 14f); setText(old?.name.orEmpty()) }
    d.content.addView(name, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dpi(24), dpi(8), dpi(24), 0) })
    val sel = RowSelect(this)
    fun setSel() { sel.set(I18n.s(R.string.settings_function), act, Gestures.ACTIONS, { GestureText.action(it) }) { a -> act = a; setSel() } }
    setSel()
    d.content.addView(sel, LinearLayout.LayoutParams(-1, dpi(56)).apply { setMargins(dpi(24), dpi(8), dpi(24), dpi(8)) })
    if (old == null) record() else showSeq(seq, false)
    d.onDismiss = { Gestures.stopRecording() }
    if (old != null) d.footerAction(I18n.s(R.string.settings_delete), false, danger = true, start = true) {
        Gestures.save(Gestures.combos.filterIndexed { i, _ -> i != index }); d.dismiss(); refreshSettingsPage()
    }
    d.footerAction(I18n.s(R.string.settings_record_again), false) { record() }
    d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
    d.footerAction(I18n.s(R.string.settings_save), true) {
        val n = name.text.toString().trim()
        when {
            seq.isEmpty() -> notify(I18n.s(R.string.settings_gesture_first))
            n.isEmpty() -> notify(I18n.s(R.string.settings_name_required))
            seq.all { it == "tap1" } && seq.size < 3 -> notify(I18n.s(R.string.settings_gesture_simple))
            Gestures.combos.withIndex().any { (i, c) -> i != index && c.seq == seq } -> notify(I18n.s(R.string.settings_gesture_taken))
            else -> {
                val c = Gestures.Combo(n, seq, act)
                val l = Gestures.combos.toMutableList()
                if (index in l.indices) l[index] = c else l += c
                Gestures.save(l); d.dismiss(); refreshSettingsPage()
            }
        }
    }
    d.show()
}

/** Localized labels; stored gesture tokens, names and action IDs stay unchanged. */
internal object GestureText {
    fun action(id: String): String = when (id) {
        "ha" -> I18n.s(R.string.settings_send_ha)
        "restart" -> I18n.s(R.string.settings_restart)
        "settings" -> I18n.s(R.string.settings_open_settings)
        "home" -> I18n.s(R.string.settings_home_view)
        "reconnect" -> I18n.s(R.string.settings_reconnect)
        else -> id
    }
    fun label(seq: List<String>) = Gestures.label(seq, ::token)
    private fun token(value: String): String {
        val n = value.takeLastWhile { it.isDigit() }.toIntOrNull() ?: 1
        val resource = when (value.dropLastWhile { it.isDigit() }) {
            "tap" -> R.string.settings_tap; "long" -> R.string.settings_hold
            "left" -> R.string.settings_swipe_left; "right" -> R.string.settings_swipe_right
            "up" -> R.string.settings_swipe_up; "down" -> R.string.settings_swipe_down
            "fromleft" -> R.string.settings_from_left; "fromright" -> R.string.settings_from_right
            "fromtop" -> R.string.settings_from_top; "frombottom" -> R.string.settings_from_bottom
            else -> return value
        }
        val label = I18n.s(resource)
        return if (n > 1) I18n.s(R.string.settings_fingers, label, n) else label
    }
}
