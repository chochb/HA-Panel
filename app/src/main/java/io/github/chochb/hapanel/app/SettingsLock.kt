package io.github.chochb.hapanel

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.security.MessageDigest

/**
 * ab 3.3.2b6 (#56): access to the local settings (settings page and, from there, the Android settings) per display.
 *
 * The integration sends the policy with set_screen (also on every connect): `settings_access` = always | always_pin |
 * offline | offline_pin | never, plus `settings_pin_hash`/`settings_pin_salt` (SHA-256 of salt + PIN, the PIN itself never
 * reaches the display). Stored on the device, so it also holds after a restart without Home Assistant.
 * - always: unrestricted (default, as before)
 * - always_pin: always, after entering the PIN (ab 3.3.3b2, Int#54; without a stored PIN like always)
 * - offline: only while Home Assistant is not connected
 * - offline_pin: only while not connected, after entering the PIN (without a stored PIN like offline)
 * - never: no local entry at all
 * Every entry point goes through [MainActivity.openSettingsPage]; remote administration through Home Assistant is
 * not affected. An open settings page closes (and the Android settings are left) as soon as the policy no longer
 * allows it ([MainActivity.enforceSettingsLock]).
 */
internal object SettingsLock {
    val MODES = listOf("always", "always_pin", "offline", "offline_pin", "never")
    private val PIN_MODES = setOf("always_pin", "offline_pin")
    var mode = "always"; private set
    private var pinHash = ""
    private var salt = ""
    /** PIN entered; holds until the settings page is left. */
    var unlocked = false
    /** Android settings were opened from the settings page (left again when the policy forbids it). */
    var androidOpen = false
    var onChange: (() -> Unit)? = null
    private var prefs: android.content.SharedPreferences? = null

    val hasPin: Boolean get() = pinHash.isNotEmpty()

    fun attach(ctx: Context) {
        val p = ctx.getSharedPreferences("settings_lock", Context.MODE_PRIVATE).also { prefs = it }
        mode = p.getString("mode", "always")?.takeIf { it in MODES } ?: "always"
        pinHash = p.getString("pin_hash", "") ?: ""
        salt = p.getString("pin_salt", "") ?: ""
    }

    /** Part of set_screen from the integration (keys missing = unchanged). */
    fun configure(c: JSONObject) {
        var changed = false
        if (c.has("settings_access")) c.optString("settings_access").takeIf { it in MODES && it != mode }?.let { mode = it; changed = true }
        if (c.has("settings_pin_hash")) {
            val h = c.optString("settings_pin_hash"); val s = c.optString("settings_pin_salt")
            if (h != pinHash || s != salt) { pinHash = h; salt = s; changed = true }
        }
        if (!changed) return
        unlocked = false
        prefs?.edit()?.putString("mode", mode)?.putString("pin_hash", pinHash)?.putString("pin_salt", salt)?.apply()
        AppLog.add("Zugriff Einstellungen: $mode" + if (hasPin) " (PIN)" else "")
        onChange?.invoke()
    }

    /** For the screen report (no hash). */
    fun state(o: JSONObject): JSONObject = o.put("settings_access", mode).put("settings_pin", hasPin)

    /** Settings reachable at all in this situation (possibly after the PIN). */
    fun reachable(connected: Boolean): Boolean = when (mode) {
        "never" -> false
        "offline", "offline_pin" -> !connected
        else -> true
    }

    /** Settings may be shown now without asking. */
    fun open(connected: Boolean): Boolean = reachable(connected) && (mode !in PIN_MODES || !hasPin || unlocked)

    /** PIN needed before the settings may be shown. */
    fun pinNeeded(connected: Boolean): Boolean = reachable(connected) && !open(connected)

    fun check(pin: String): Boolean = hasPin && hash(salt + pin).equals(pinHash, ignoreCase = true)

    private fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Show the settings page if the policy allows it (asks for the PIN with always_pin/offline_pin). [why] for the log. */
internal fun MainActivity.openSettingsPage(why: String) {
    fun show() { lastSwipeDir = 0; viewIndex = SETTINGS_INDEX; navPending = true; render() }
    when {
        SettingsLock.open(connected) -> show()
        SettingsLock.pinNeeded(connected) -> askSettingsPin { show() }
        else -> {
            AppLog.add("Einstellungen gesperrt ($why)")
            notify(I18n.s(R.string.settings_locked), 3000, false)
        }
    }
}

/**
 * PIN dialog for always_pin/offline_pin; [onOk] after the right PIN.
 * ab 3.3.4b1 (Int#54): one entry only – the dialog brings its own number pad (like the Alarmo code dialog) and never
 * opens the Android keyboard; before, the field opened the keyboard, which on small landscape displays (NSPanel Pro)
 * showed its own full-screen box (extract UI) – two boxes for one PIN. Keys shrink on low displays (480 px).
 */
internal fun MainActivity.askSettingsPin(force: Boolean = false, onOk: () -> Unit) {
    val d = HaDialog(this, I18n.s(R.string.settings_pin_title))
    val hDp = resources.configuration.screenHeightDp
    val small = hDp in 1 until 560
    d.content.setPadding(space(6), if (small) space(1) else space(4), space(6), space(4))
    if (!small) d.content.addView(d.text(I18n.s(R.string.settings_pin_message)))
    val f = d.field(I18n.s(R.string.settings_pin_hint)).apply {
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_DONE
        showSoftInputOnFocus = false
        isCursorVisible = false
        gravity = Gravity.CENTER
        filters = arrayOf(InputFilter.LengthFilter(8))
        if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }
    d.content.addView(f, LinearLayout.LayoutParams(dpi(240), -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = if (small) 0 else space(4) })
    // Fehler als Zeile unter dem Feld (die EditText-Fehlerblase verdeckte auf 480² eine Taste, Emulator 3.3.4b1)
    val err = TextView(this).apply { gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        setTextColor(Theme.color("error-color", 0xFFDB4437.toInt())); visibility = View.GONE; text = I18n.s(R.string.settings_pin_wrong) }
    d.content.addView(err, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(2) })
    fun submit() {
        if (!force && !SettingsLock.pinNeeded(connected)) { d.dismiss(); return }   // reconnected meanwhile
        if (SettingsLock.check(f.text.toString().trim())) {
            if (!force) SettingsLock.unlocked = true; d.dismiss(); AppLog.add(if (force) "PIN für Benutzerwechsel ok" else "Einstellungen mit PIN geöffnet"); onOk()
        } else {
            AppLog.add("Einstellungen: falsche PIN")
            f.setText(""); err.visibility = View.VISIBLE
        }
    }
    f.setOnEditorActionListener { _, _, _ -> submit(); true }
    // number pad: 1–9, delete / 0 / OK; key 56 dp (HA alarm keypad), smaller when the display is low
    val key = if (small) ((hDp - 200) / 5).coerceIn(36, 56) else 56
    val gap = if (small) key / 5 else 20
    val green = Theme.color("green-color", 0xFF4CAF50.toInt())
    fun bg(fill: Int): RippleDrawable {
        val r = dpf(key / 2f)
        return RippleDrawable(ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)),
            GradientDrawable().apply { setColor(fill); cornerRadius = r }, GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = r })
    }
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    for ((ri, r) in listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("del", "0", "ok")).withIndex()) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        for ((ci, k) in r.withIndex()) {
            val b = TextView(this).apply {
                gravity = Gravity.CENTER; includeFontPadding = false; setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (key < 50) 20f else 24f)
                when (k) {
                    "del" -> { typeface = Mdi.typeface; text = Mdi.glyph("mdi:backspace-outline"); setTextColor(C.TEXT); background = bg(C.BTN)
                        contentDescription = I18n.s(R.string.delete); setOnLongClickListener { f.setText(""); true } }
                    "ok" -> { typeface = Mdi.typeface; text = Mdi.glyph("mdi:check"); setTextColor(green); background = bg(HaUi.alpha(green, 0.2f))
                        contentDescription = I18n.s(R.string.ok) }
                    else -> { text = k; typeface = Theme.typeface(500); setTextColor(C.TEXT); background = bg(C.BTN) }
                }
                setOnClickListener {
                    err.visibility = View.GONE
                    when (k) {
                        "del" -> f.text.let { t -> if (t.isNotEmpty()) t.delete(t.length - 1, t.length) }
                        "ok" -> submit()
                        else -> f.append(k)
                    }
                }
            }
            row.addView(b, LinearLayout.LayoutParams(dpi(key), dpi(key)).apply { if (ci > 0) marginStart = dpi(gap) })
        }
        grid.addView(row, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; if (ri > 0) topMargin = dpi(gap) })
    }
    d.content.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = space(3) })
    d.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    d.show()
}

/** Policy or connection changed: close the settings page or leave the Android settings if no longer allowed. */
internal fun MainActivity.enforceSettingsLock() {
    if (SettingsLock.open(connected)) return
    SettingsLock.unlocked = false
    if (SettingsLock.androidOpen) {
        SettingsLock.androidOpen = false
        AppLog.add("Android-Einstellungen verlassen (Zugriff gesperrt)")
        try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }
    if (viewIndex == SETTINGS_INDEX) {
        AppLog.add("Einstellungen geschlossen (Zugriff gesperrt)")
        lastSwipeDir = 0; viewIndex = firstMain() ?: 0; navPending = true; render()
    }
}

/**
 * ab 3.3.4b1 (Int#54): while the settings are locked, other apps are locked too. NSPanel Pro: a hidden floating button of
 * the Sonoff system goes back and starts the Sonoff app – a way out past the lock. If HA Panel is fully hidden
 * (onStop) with the screen on, not because of the (unlocked) Android settings and not in Stargate mode, it comes back
 * to the front after [OTHER_APP_MS]. The other app keeps running in the background; switching to the original
 * interface from HA (Stargate mode) ends the process before this check.
 */
private const val OTHER_APP_MS = 1_000L
private const val OTHER_APP_TRIES = 10
private var guardRun = 0

internal fun MainActivity.guardOtherApps() {
    if (SettingsLock.open(connected) || SettingsLock.androidOpen || AdbCtl.stargate(this)) return
    val run = ++guardRun
    fun attempt(n: Int) {
        handler.postDelayed({
            if (run != guardRun) return@postDelayed
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (Autostart.visible || !pm.isInteractive || isFinishing || SettingsLock.open(connected) || SettingsLock.androidOpen || AdbCtl.stargate(this)) return@postDelayed
            if (n == 0) AppLog.add("Andere App vorn, Einstellungen gesperrt: HA Panel zurück")
            // Emulator 3.3.4b1: startActivity(REORDER_TO_FRONT) holt den Task nicht nach vorn, wenn die andere App schon lief
            // (nur nach vorn gebracht) → moveTaskToFront (REORDER_TASKS), danach prüfen und wiederholen
            try { (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(taskId, 0) }
            catch (e: Exception) { if (n == 0) AppLog.add("Nach vorn holen: ${e.message}") }
            if (n == 0) Autostart.launch(this, "Einstellungen gesperrt")
            if (n + 1 < OTHER_APP_TRIES) attempt(n + 1)
        }, OTHER_APP_MS)
    }
    attempt(0)
}
