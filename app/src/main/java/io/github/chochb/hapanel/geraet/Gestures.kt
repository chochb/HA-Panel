package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Gesten über dem ganzen Bildschirm (ab 1.99, HP-068, ex HP-041).
 *
 * Grundgesten (Token): `tap`, `long`, `left`, `right`, `up`, `down`, dahinter die Fingerzahl (`tap1`, `right2` …).
 * Folgen mit höchstens [GAP_MS] Pause bilden eine Kombination (z. B. `tap1,tap1,tap1,tap1,tap1,down1`).
 * Gespeicherte Kombinationen lösen eine Systemfunktion aus oder gehen als Ereignis „Geste“ an HA.
 * Wischen mit 2 oder 3 Fingern geht zusätzlich sofort als Ereignis „Wischen“ an HA (`right_2` wie bei ShellyElevate).
 *
 * Mehrere Finger gehören der Gestenerkennung (Karten bekommen einen Abbruch), außer auf einer Karte mit eigener
 * Zwei-Finger-Bedienung (Karte). Einzelne Finger laufen normal durch; ist eine Folge aus mindestens [CAPTURE_AFTER]
 * Gesten der Anfang einer gespeicherten Kombination, gehören die nächsten Berührungen bis zum Ende der Folge der Erkennung.
 */
object Gestures {
    const val GAP_MS = 700L
    const val CAPTURE_AFTER = 3
    const val RECORD_END_MS = 1500L

    /** Systemfunktionen (Wert von action); "ha" = als Ereignis „Geste“ an HA senden. */
    val ACTIONS = listOf("ha", "restart", "settings", "home", "reconnect")
    fun actionLabel(a: String) = when (a) {
        "ha" -> "An HA senden"; "restart" -> "App neu starten"; "settings" -> "Einstellungen öffnen"
        "home" -> "Startansicht"; "reconnect" -> "Neu verbinden"; else -> a
    }

    /** Werkseinstellung: Notfall-Neustart wie im Auftrag (5× Tippen, dann nach unten wischen). */
    val DEFAULTS = listOf(Combo("Notfall-Neustart", listOf("tap1", "tap1", "tap1", "tap1", "tap1", "down1"), "restart"))

    data class Combo(val name: String, val seq: List<String>, val action: String) {
        fun json(): JSONObject = JSONObject().put("name", name).put("seq", seq.joinToString(",")).put("action", action)
        companion object {
            fun of(o: JSONObject?): Combo? {
                o ?: return null
                val seq = parse(o.optString("seq"))
                val name = o.optString("name").trim()
                if (seq.isEmpty() || name.isEmpty()) return null
                return Combo(name, seq, o.optString("action").ifEmpty { "ha" })
            }
        }
    }

    // --- reine Logik (Unit-Tests) ---

    fun parse(s: String): List<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Eine Berührung (erster Finger ab DOWN bis letzter Finger UP) als Token; null = keine Geste (Ziehen, Scrollen).
     * dp = Pixel je dp.
     */
    fun classify(fingers: Int, dtMs: Long, dx: Float, dy: Float, dp: Float): String? {
        val n = fingers.coerceIn(1, 3)
        val dist = hypot(dx, dy)
        if (dist < 16 * dp) return when {
            dtMs < 450 -> "tap$n"
            dtMs >= 600 && n == 1 -> "long$n"
            else -> null
        }
        if (dist < 60 * dp || dtMs > 900) return null
        val dir = if (abs(dx) > abs(dy)) (if (dx > 0) "right" else "left") else (if (dy > 0) "down" else "up")
        // klar in eine Richtung (doppelt so weit wie quer)
        if (minOf(abs(dx), abs(dy)) * 2 > maxOf(abs(dx), abs(dy))) return null
        return "$dir$n"
    }

    /** Lesbar: „5× Tippen + Wischen ↓ (2 Finger)“. */
    fun label(seq: List<String>): String {
        if (seq.isEmpty()) return "–"
        val parts = ArrayList<Pair<String, Int>>()
        for (t in seq) if (parts.isNotEmpty() && parts.last().first == t) parts[parts.size - 1] = t to parts.last().second + 1 else parts += t to 1
        return parts.joinToString(" + ") { (t, k) -> (if (k > 1) "$k× " else "") + tokenLabel(t) }
    }

    fun tokenLabel(t: String): String {
        val n = t.takeLastWhile { it.isDigit() }.toIntOrNull() ?: 1
        val base = when (t.dropLastWhile { it.isDigit() }) {
            "tap" -> "Tippen"; "long" -> "Lang drücken"; "left" -> "Wischen ←"; "right" -> "Wischen →"
            "up" -> "Wischen ↑"; "down" -> "Wischen ↓"; else -> t
        }
        return if (n > 1) "$base ($n Finger)" else base
    }

    /** Ereignistyp für „Wischen“ (mehrere Finger): right2 → right_2; sonst null. */
    fun swipeEvent(t: String): String? {
        val n = t.takeLastWhile { it.isDigit() }.toIntOrNull() ?: return null
        val d = t.dropLastWhile { it.isDigit() }
        return if (n >= 2 && d in setOf("left", "right", "up", "down")) "${d}_$n" else null
    }

    /** Gespeicherte Kombination, deren Folge genau passt. */
    fun match(seq: List<String>, combos: List<Combo>): Combo? = combos.firstOrNull { it.seq == seq }

    /** Ist seq echter Anfang einer gespeicherten Kombination (dann weitere Berührungen abfangen)? */
    fun isPrefix(seq: List<String>, combos: List<Combo>): Boolean =
        seq.isNotEmpty() && combos.any { it.seq.size > seq.size && it.seq.subList(0, seq.size) == seq }

    val SWIPE_TYPES = listOf(2, 3).flatMap { n -> listOf("left", "right", "up", "down").map { "${it}_$n" } }

    // --- Speicher (Prefs „cfg“, Schlüssel „gestures“) ---

    private var prefs: android.content.SharedPreferences? = null
    var combos: List<Combo> = DEFAULTS
        private set

    fun init(p: android.content.SharedPreferences) {
        prefs = p
        val raw = p.getString("gestures", null)
        combos = if (raw == null) DEFAULTS else try {
            val a = JSONArray(raw); (0 until a.length()).mapNotNull { Combo.of(a.optJSONObject(it)) }
        } catch (e: Exception) { DEFAULTS }
    }

    fun save(list: List<Combo>) {
        combos = list
        prefs?.edit()?.putString("gestures", JSONArray(list.map { it.json() }).toString())?.apply()
        onChange?.invoke()
    }

    /** Namen der Kombinationen, die an HA gehen (Ereignistypen der Entität „Geste“). */
    fun haNames(): List<String> = combos.filter { it.action == "ha" }.map { it.name }.distinct()

    // --- Erkennung ---

    /** Rückgaben von onTouch (wie Screen.TOUCH_*). */
    const val PASS = 0
    const val SWALLOW = 1
    const val CANCEL = 2

    var onChange: (() -> Unit)? = null
    /** Fertige Folge (nach GAP_MS Pause); die Aktivität sucht die Kombination und führt sie aus. */
    var onSequence: ((List<String>) -> Unit)? = null
    /** Wischen mit mehreren Fingern (sofort, nur als erste Geste einer Folge). */
    var onSwipe: ((String) -> Unit)? = null
    /** Liegt der Punkt auf einer Ansicht mit eigener Zwei-Finger-Bedienung? */
    var ownsMultiTouch: ((Float, Float) -> Boolean)? = null
    /** Aufnahme (Einstellungen): alle Berührungen gehören der Erkennung, Ergebnis nach RECORD_END_MS Pause. */
    var recorder: ((List<String>) -> Unit)? = null
    var onRecordToken: ((List<String>) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val seq = ArrayList<String>()
    private var downAt = 0L
    private var x0 = 0f
    private var y0 = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var fingers = 0
    private var mode = PASS
    private var multiFree = false
    var dp = 1f

    private val finish = Runnable {
        val s = seq.toList(); seq.clear()
        val r = recorder
        if (r != null) { recorder = null; onRecordToken = null; if (s.isNotEmpty()) r(s) }
        else if (s.isNotEmpty()) onSequence?.invoke(s)
    }

    fun startRecording(onToken: (List<String>) -> Unit, done: (List<String>) -> Unit) {
        handler.removeCallbacks(finish); seq.clear()
        onRecordToken = onToken; recorder = done
    }

    fun stopRecording() { recorder = null; onRecordToken = null; handler.removeCallbacks(finish); seq.clear() }

    fun onTouch(e: MotionEvent): Int {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = SystemClock.uptimeMillis(); x0 = e.rawX; y0 = e.rawY; lastX = x0; lastY = y0; fingers = 1
                handler.removeCallbacks(finish)
                multiFree = false
                mode = if (recorder != null || (seq.size >= CAPTURE_AFTER && isPrefix(seq, combos))) SWALLOW else PASS
                return mode
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = maxOf(fingers, e.pointerCount)
                if (mode == PASS && fingers == 2) {
                    multiFree = ownsMultiTouch?.invoke(x0, y0) == true
                    if (!multiFree) { mode = SWALLOW; return CANCEL }
                }
            }
            MotionEvent.ACTION_MOVE -> { lastX = e.rawX; lastY = e.rawY }
            MotionEvent.ACTION_UP -> {
                lastX = e.rawX; lastY = e.rawY
                val t = if (multiFree) null else classify(fingers, SystemClock.uptimeMillis() - downAt, lastX - x0, lastY - y0, dp)
                val m = mode
                token(t)
                return m
            }
            MotionEvent.ACTION_CANCEL -> { val m = mode; mode = PASS; return m }
        }
        return mode
    }

    private fun token(t: String?) {
        if (t == null) {
            // Ziehen/Scrollen beendet die Folge (in der Aufnahme ignoriert)
            if (recorder == null) seq.clear() else handler.postDelayed(finish, RECORD_END_MS)
            return
        }
        if (recorder == null && seq.isEmpty()) swipeEvent(t)?.let { onSwipe?.invoke(it) }
        seq += t
        onRecordToken?.invoke(seq.toList())
        handler.postDelayed(finish, if (recorder != null) RECORD_END_MS else GAP_MS)
    }
}
