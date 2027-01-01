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
    // ab 3.1b5 (Int#38): real screen size – displayMetrics leaves out a (hidden) navigation bar, so the bottom/right
    // edge strip lay above the real edge and swipes up from the bottom were only recognised now and then
    val real = android.util.DisplayMetrics().also { @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(it) }
    Gestures.screenW = real.widthPixels.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    Gestures.screenH = real.heightPixels.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    // ab 2.01: ohne passende Kombination Tippgesten (Doppel-/Dreifachtippen, lang, mehrere Finger) als „Tippen“ an HA
    Gestures.onSequence = { seq ->
        val c = Gestures.match(seq, Gestures.combos)
        if (c != null) runGesture(c) else Gestures.tapEvent(seq)?.let { sendGesture("tap", it) }
    }
    // ab 2.29 (HP-108): Änderungen in der App an den Gesten-Builder der Integration
    Gestures.onLocalSave = { list ->
        val c = client
        if (c != null && deviceId.isNotEmpty()) c.request(JSONObject().put("type", "hapanel/device/gestures").put("device_id", deviceId)
            .put("gestures", org.json.JSONArray(list.map { it.json() }))) { _, _ -> }
    }
    Gestures.onSwipe = { type -> sendGesture("swipe", type) }
    Gestures.ownsMultiTouch = { x, y -> hitMap(window.decorView, x.toInt(), y.toInt()) }
    // geänderte Kombinationen: Ereignistypen der Entität „Geste“ neu melden
    Gestures.onChange = { handler.post { Screen.onChange?.invoke() } }
}

private val hitLoc = IntArray(2)

/** ab 3.4.9b2 (#99): Ansicht mit eigenem Zwei-Finger-Zoom – zwei Finger darauf sind keine Geste. */
internal interface OwnsMultiTouch { val ownsMultiTouch: Boolean }

/** Karte (Karte mit Zwei-Finger-Zoom, ab 3.4.9b2 auch [OwnsMultiTouch]) unter dem Punkt? */
private fun hitMap(v: View, x: Int, y: Int): Boolean {
    if (v.visibility != View.VISIBLE) return false
    v.getLocationOnScreen(hitLoc)
    if (x < hitLoc[0] || y < hitLoc[1] || x >= hitLoc[0] + v.width || y >= hitLoc[1] + v.height) return false
    if (v is MapCardView) return true
    if (v is OwnsMultiTouch && v.ownsMultiTouch) return true
    if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) if (hitMap(v.getChildAt(i), x, y)) return true
    return false
}

internal fun MainActivity.runGesture(c: Gestures.Combo) {
    AppLog.add("Geste „${c.name}“ (${GestureText.label(c.seq)}): ${GestureText.action(c.action)}")
    if (c.action == "ha") { sendGesture("combo", c.name); return }
    runAction(c.action, c.target, c.data, "Geste")
}

/** ab 2.34: Hardware-Taste mit Belegung (das Ereignis an HA ist schon gemeldet). */
internal fun MainActivity.runKey(src: String, press: String) {
    val k = Gestures.keyFor(src, press) ?: return
    AppLog.add("Taste $src $press: ${GestureText.action(k.action)}")
    runAction(k.action, k.target, "", "Taste")
}

/** Aktion einer Geste oder Taste (ab 2.34 gemeinsam). */
internal fun MainActivity.runAction(action: String, target: String, data: String, why: String) {
    when (action) {
        "restart" -> restartApp(log = false)
        // ab 3.2b6
        "reboot" -> rebootDevice(why)
        "settings" -> openSettingsPage(why)  // ab 3.3.2b6 (#56): Zugriffsregel
        "local" -> showLocal(why)  // ab 3.4.12a1
        "home" -> { if (!leaveTempDashboard()) firstMain()?.let { lastSwipeDir = 0; viewIndex = it; viewExplicit = false; navPending = true; render() } }
        "reconnect" -> reconnect()
        // ab 2.29 (HP-108)
        "saver" -> Screen.showSaver(why)
        // ab 3.1b9: Modus wählen (Schnellwahl)
        // ab 3.4.9a2: Ziel = Modus-ID (direkt setzen) oder „cycle“ (nächster); leer = Auswahl
        "mode" -> when { target == "cycle" -> cycleOpMode(); target.isNotEmpty() -> OpMode.set(target); else -> pickOpMode() }
        "person" -> when { target == "cycle" -> cyclePerson(); target.isNotEmpty() -> OpMode.persons.firstOrNull { it.id == target }?.let { switchPerson(it) }; else -> pickPerson() }
        // ab 3.4.6rc4: lokaler Timer (Dauer wählen, läuft ohne HA)
        "timer" -> VoiceTimers.pickLocal()
        "screen_off" -> Screen.setOn(false, why)
        "script" -> if (target.startsWith("script.")) panel.callEntity("script.turn_on", target)
        "service" -> panel.call(target, null, runCatching { JSONObject(data) }.getOrElse { JSONObject() })
        "entity" -> if (target.isNotEmpty()) openEntity(target)
        // ab 2.34
        "screen" -> Screen.setOn(!Screen.on, why)
        "toggle" -> if (target.contains('.')) panel.toggle(target)
        "view" -> if (target.isNotEmpty()) { leaveTempDashboard(); navigate("/$dashboard/$target") }
        "dashboard" -> if (target.isNotEmpty()) openDashboard(target)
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
    val acts = Gestures.ACTIONS + listOfNotNull(old?.action?.takeIf { it !in Gestures.ACTIONS })
    fun setSel() { sel.set(I18n.s(R.string.settings_function), act, acts, { GestureText.action(it) }) { a -> act = a; setSel() } }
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
                // Ziel (Skript, Dienst, Entität) aus dem Gesten-Builder behalten, solange die Funktion gleich bleibt
                val c = if (old != null && act == old.action) old.copy(name = n, seq = seq) else Gestures.Combo(n, seq, act)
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
        "reboot" -> I18n.s(R.string.settings_reboot_display)
        "settings" -> I18n.s(R.string.settings_open_settings)
        "local" -> I18n.s(R.string.local_action)
        "home" -> I18n.s(R.string.settings_home_view)
        "reconnect" -> I18n.s(R.string.settings_reconnect)
        "saver" -> I18n.s(R.string.settings_action_saver)
        "mode" -> I18n.s(R.string.mode_action)
        "person" -> I18n.s(R.string.person_action)
        "timer" -> I18n.s(R.string.timer_start_title)
        "screen_off" -> I18n.s(R.string.settings_action_screen_off)
        "script" -> I18n.s(R.string.settings_action_script)
        "service" -> I18n.s(R.string.settings_action_service)
        "entity" -> I18n.s(R.string.settings_action_entity)
        "toggle" -> I18n.s(R.string.settings_action_toggle)
        "view" -> I18n.s(R.string.settings_action_view)
        "dashboard" -> I18n.s(R.string.settings_action_dashboard)
        "screen" -> I18n.s(R.string.settings_action_screen)
        // ab 3.4.8a1: nur im Schoner (Bezeichnung kommt aus der Integration, hier nur fürs Protokoll)
        "saver_next" -> "Nächstes Foto"; "saver_prev" -> "Voriges Foto"; "saver_pause" -> "Diashow anhalten"; "saver_close" -> "Zum Dashboard"
        else -> id
    }
    fun label(seq: List<String>) = Gestures.label(seq, ::token)
    /** ab 2.34: „Taste 1 · kurz“ */
    fun key(src: String, press: String): String {
        val s = when {
            src == "power" -> I18n.s(R.string.settings_key_power)
            src.startsWith("input_") -> I18n.s(R.string.settings_key_input)
            else -> I18n.s(R.string.settings_key_button, src.removePrefix("button_").toIntOrNull() ?: 1)
        }
        val p = when (press) {
            "short" -> R.string.settings_press_short; "double" -> R.string.settings_press_double
            "triple" -> R.string.settings_press_triple; else -> R.string.settings_press_long
        }
        return "$s · ${I18n.s(p)}"
    }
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
