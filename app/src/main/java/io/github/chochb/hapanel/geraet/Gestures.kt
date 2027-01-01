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

    /** Systemfunktionen (Wert von action); "ha" = als Ereignis „Geste“ an HA senden. Ab 2.29 (HP-108) auch Schoner,
     *  Bildschirm aus und – nur über den Gesten-Builder der Integration – Skript, Dienst, Entität öffnen. */
    val ACTIONS = listOf("ha", "restart", "reboot", "settings", "local", "home", "reconnect", "saver", "screen_off", "mode", "person", "timer",
        // ab 3.4.8a1: Aktionen nur im Bildschirmschoner (Gesten mit where = saver)
        "saver_next", "saver_prev", "saver_pause", "saver_close")
    /** ab 3.4.8a1: wo eine Geste gilt (Integration ab 3.2.9a12); im Schoner nur einzelnes Wischen (1–3 Finger) oder Doppeltippen. */
    val WHERE = listOf("dashboard", "saver", "both")
    val HA_ACTIONS = listOf("script", "service", "entity", "toggle", "view", "dashboard", "screen")
    fun actionLabel(a: String) = when (a) {
        "ha" -> "An HA senden"; "restart" -> "App neu starten"; "reboot" -> "Display neu starten"; "settings" -> "Einstellungen öffnen"; "local" -> "Lokale Steuerung öffnen"
        "home" -> "Startansicht"; "reconnect" -> "Neu verbinden"; "saver" -> "Bildschirmschoner"; "screen_off" -> "Bildschirm aus"; "mode" -> "Modus wählen"; "person" -> "Benutzer wechseln"; "timer" -> "Timer starten"
        "script" -> "Skript ausführen"; "service" -> "Dienst ausführen"; "entity" -> "Entität öffnen"
        "toggle" -> "Entität umschalten"; "view" -> "Ansicht öffnen"; "dashboard" -> "Dashboard öffnen"; "screen" -> "Bildschirm an/aus"; else -> a
    }

    /** Werkseinstellung: Notfall-Neustart wie im Auftrag (5× Tippen, dann nach unten wischen). */
    val DEFAULTS = listOf(Combo("Notfall-Neustart", listOf("tap1", "tap1", "tap1", "tap1", "tap1", "down1"), "restart"),
        // ab 2.54b5 (HP-115): mit 2 Fingern nach unten wischen startet den Schoner
        Combo("Bildschirmschoner", listOf("down2"), "saver"))

    data class Combo(val name: String, val seq: List<String>, val action: String, val target: String = "", val data: String = "", val where: String = "dashboard") {
        fun json(): JSONObject = JSONObject().put("name", name).put("seq", seq.joinToString(",")).put("action", action).apply {
            if (target.isNotEmpty()) put("target", target)
            if (data.isNotEmpty()) runCatching { put("data", JSONObject(data)) }
            if (where != "dashboard") put("where", where)
        }
        companion object {
            fun of(o: JSONObject?): Combo? {
                o ?: return null
                val seq = parse(o.optString("seq"))
                val name = o.optString("name").trim()
                if (seq.isEmpty() || name.isEmpty()) return null
                return Combo(name, seq, o.optString("action").ifEmpty { "ha" }, o.optString("target"), o.optJSONObject("data")?.toString().orEmpty(),
                    o.optString("where").takeIf { it in WHERE } ?: "dashboard")
            }
        }
    }

    /**
     * ab 2.34: Belegung einer Hardware-Taste (Quelle button_1…button_4, power, input_1; Druck short, double, triple, long).
     * Aktionen wie bei Gesten; das Ereignis „Taste“ an HA geht immer zusätzlich.
     */
    data class KeyBind(val src: String, val press: String, val action: String, val target: String = "") {
        fun json(): JSONObject = JSONObject().put("source", src).put("press", press).put("action", action).apply {
            if (target.isNotEmpty()) put("target", target)
        }
        companion object {
            fun of(o: JSONObject?): KeyBind? {
                o ?: return null
                val src = o.optString("source"); val press = o.optString("press"); val action = o.optString("action")
                if (src.isEmpty() || press !in PRESSES || action.isEmpty() || action == "ha") return null
                return KeyBind(src, press, action, o.optString("target"))
            }
        }
    }
    val PRESSES = listOf("short", "double", "triple", "long")

    // --- reine Logik (Unit-Tests) ---

    fun parse(s: String): List<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Eine Berührung (erster Finger ab DOWN bis letzter Finger UP) als Token; null = keine Geste (Ziehen, Scrollen).
     * dp = Pixel je dp.
     */
    fun classify(fingers: Int, dtMs: Long, dx: Float, dy: Float, dp: Float, edge: String? = null): String? {
        val n = fingers.coerceIn(1, 3)
        val dist = hypot(dx, dy)
        if (dist < 16 * dp) return when {
            dtMs < 450 -> "tap$n"
            dtMs >= 600 -> "long$n"
            else -> null
        }
        if (dist < 60 * dp || dtMs > 900) return null
        val dir = if (abs(dx) > abs(dy)) (if (dx > 0) "right" else "left") else (if (dy > 0) "down" else "up")
        // klar in eine Richtung (doppelt so weit wie quer)
        if (minOf(abs(dx), abs(dy)) * 2 > maxOf(abs(dx), abs(dy))) return null
        // ab 2.01: vom Rand (Start im Randstreifen, Bewegung weg vom Rand), nur mit einem Finger
        if (n == 1 && edge != null && FROM[edge] == dir) return "from$edge$n"
        return "$dir$n"
    }

    /** Lesbar: „5× Tippen + Wischen ↓ (2 Finger)“. */
    fun label(seq: List<String>, tokenText: (String) -> String = ::tokenLabel): String {
        if (seq.isEmpty()) return "–"
        val parts = ArrayList<Pair<String, Int>>()
        for (t in seq) if (parts.isNotEmpty() && parts.last().first == t) parts[parts.size - 1] = t to parts.last().second + 1 else parts += t to 1
        return parts.joinToString(" + ") { (t, k) -> (if (k > 1) "$k× " else "") + tokenText(t) }
    }

    fun tokenLabel(t: String): String {
        val n = t.takeLastWhile { it.isDigit() }.toIntOrNull() ?: 1
        val base = when (t.dropLastWhile { it.isDigit() }) {
            "tap" -> "Tippen"; "long" -> "Lang drücken"; "left" -> "Wischen ←"; "right" -> "Wischen →"
            "up" -> "Wischen ↑"; "down" -> "Wischen ↓"
            "fromleft" -> "Vom linken Rand"; "fromright" -> "Vom rechten Rand"; "fromtop" -> "Vom oberen Rand"; "frombottom" -> "Vom unteren Rand"
            else -> t
        }
        return if (n > 1) "$base ($n Finger)" else base
    }

    /** Ereignistyp für „Wischen“ (mehrere Finger): right2 → right_2; sonst null. */
    fun swipeEvent(t: String): String? {
        val n = t.takeLastWhile { it.isDigit() }.toIntOrNull() ?: return null
        val d = t.dropLastWhile { it.isDigit() }
        if (d.startsWith("from")) return "from_${d.removePrefix("from")}"
        return if (n >= 2 && d in setOf("left", "right", "up", "down")) "${d}_$n" else null
    }

    /** Randstreifen → Richtung, in die vom Rand weg gewischt wird. */
    private val FROM = mapOf("left" to "right", "right" to "left", "top" to "down", "bottom" to "up")

    /**
     * Ereignistyp für „Tippen“ (ab 2.01) aus einer fertigen Folge: gleiche Tipps 1–3× (tap_N, double_N, triple_N;
     * einfaches Tippen mit einem Finger nicht, das ist normale Bedienung) oder einmal lang drücken (long_N).
     */
    fun tapEvent(seq: List<String>): String? {
        val t = seq.firstOrNull() ?: return null
        if (seq.any { it != t }) return null
        val n = t.takeLastWhile { it.isDigit() }.toIntOrNull() ?: return null
        return when (t.dropLastWhile { it.isDigit() }) {
            "tap" -> if (seq.size > 3 || (seq.size == 1 && n == 1)) null else "${listOf("tap", "double", "triple")[seq.size - 1]}_$n"
            "long" -> if (seq.size == 1) "long_$n" else null
            else -> null
        }
    }

    val TAP_TYPES = listOf("double_1", "triple_1", "long_1") + listOf(2, 3).flatMap { n -> listOf("tap_$n", "double_$n", "triple_$n", "long_$n") }

    /** Gespeicherte Kombination, deren Folge genau passt. */
    fun match(seq: List<String>, combos: List<Combo>): Combo? = combos.firstOrNull { it.seq == seq }

    /** Ist seq echter Anfang einer gespeicherten Kombination (dann weitere Berührungen abfangen)? */
    fun isPrefix(seq: List<String>, combos: List<Combo>): Boolean =
        seq.isNotEmpty() && combos.any { it.seq.size > seq.size && it.seq.subList(0, seq.size) == seq }

    val SWIPE_TYPES = listOf(2, 3).flatMap { n -> listOf("left", "right", "up", "down").map { "${it}_$n" } } +
        listOf("from_left", "from_right", "from_top", "from_bottom")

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
        keys = try {
            val a = JSONArray(p.getString("keys", "[]")); (0 until a.length()).mapNotNull { KeyBind.of(a.optJSONObject(it)) }
        } catch (e: Exception) { emptyList() }
        saverCombos = p.getString("saver_gestures", null)?.let { raw ->
            runCatching { val a = JSONArray(raw); (0 until a.length()).mapNotNull { Combo.of(a.optJSONObject(it)) } }.getOrNull()
        }
    }

    /** ab 2.34: Tastenbelegung (nur aus der Integration, Prefs „keys“). */
    var keys: List<KeyBind> = emptyList()
        private set

    fun saveKeys(list: List<KeyBind>) {
        keys = list
        prefs?.edit()?.putString("keys", JSONArray(list.map { it.json() }).toString())?.apply()
    }

    /** ab 3.4.8a1: Gesten im Schoner aus der gemeinsamen Liste (Auftrag set_gestures, Schlüssel saver_gestures);
     *  null = ältere Integration, dann gilt die feste Belegung des Schoners (saver.gesture_actions). */
    var saverCombos: List<Combo>? = null
        private set

    fun saveSaver(list: List<Combo>?) {
        saverCombos = list
        prefs?.edit()?.apply { if (list == null) remove("saver_gestures") else putString("saver_gestures", JSONArray(list.map { it.json() }).toString()) }?.apply()
    }

    /** Token im Schoner: left1 … down3 oder double (= zweimal tippen). */
    fun saverMatch(token: String): Combo? {
        val seq = if (token == "double") listOf("tap1", "tap1") else listOf(token)
        return saverCombos?.firstOrNull { it.seq == seq }
    }

    /** Gibt es im Schoner Gesten mit mehreren Fingern (dann beendet ein zweiter Finger den Schoner nicht sofort)? */
    fun saverMulti(): Boolean = saverCombos?.any { c -> c.seq.size == 1 && (c.seq[0].lastOrNull() ?: '1') > '1' } == true

    fun keyFor(src: String, press: String): KeyBind? = keys.firstOrNull { it.src == src && it.press == press }

    /** ab 2.29: in der App geänderte Liste an die Integration (setzt MainActivity). */
    var onLocalSave: ((List<Combo>) -> Unit)? = null

    /** remote = von der Integration (Gesten-Builder), nicht zurückmelden. */
    fun save(list: List<Combo>, remote: Boolean = false) {
        combos = list
        prefs?.edit()?.putString("gestures", JSONArray(list.map { it.json() }).toString())?.apply()
        onChange?.invoke()
        if (!remote) onLocalSave?.invoke(list)
    }

    fun json(): JSONArray = JSONArray(combos.map { it.json() })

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
    private var edge: String? = null
    var dp = 1f
    var screenW = 0
    var screenH = 0

    /** Randstreifen des Startpunkts (ab 3.1b5 28 dp statt 20 dp: auf kleinen Panels wie dem NSPanel Pro schwer zu treffen). */
    private fun edgeOf(x: Float, y: Float): String? {
        val m = 28 * dp
        return when {
            screenW <= 0 -> null
            x < m -> "left"; x > screenW - m -> "right"; y < m -> "top"; y > screenH - m -> "bottom"
            else -> null
        }
    }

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
                multiFree = false; edge = edgeOf(x0, y0)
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
                val t = if (multiFree) null else classify(fingers, SystemClock.uptimeMillis() - downAt, lastX - x0, lastY - y0, dp, edge)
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
