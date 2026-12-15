package io.github.chochb.hapanel

import android.content.Context
import android.content.Intent
import android.text.InputType
import android.widget.LinearLayout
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

/** PIN dialog for always_pin/offline_pin; [onOk] after the right PIN. */
internal fun MainActivity.askSettingsPin(onOk: () -> Unit) {
    val d = HaDialog(this, I18n.s(R.string.settings_pin_title))
    d.content.setPadding(space(6), space(4), space(6), 0)
    d.content.addView(d.text(I18n.s(R.string.settings_pin_message)))
    val f = d.field(I18n.s(R.string.settings_pin_hint)).apply {
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }
    d.content.addView(f, LinearLayout.LayoutParams(-1, -2).apply { topMargin = space(4) })
    fun submit() {
        if (!SettingsLock.pinNeeded(connected)) { d.dismiss(); return }   // reconnected meanwhile
        if (SettingsLock.check(f.text.toString().trim())) {
            SettingsLock.unlocked = true; d.dismiss(); AppLog.add("Einstellungen mit PIN geöffnet"); onOk()
        } else {
            AppLog.add("Einstellungen: falsche PIN")
            f.setText(""); f.error = I18n.s(R.string.settings_pin_wrong)
        }
    }
    f.setOnEditorActionListener { _, _, _ -> submit(); true }
    d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
    d.footerAction(I18n.s(R.string.ok), true) { submit() }
    d.show()
    f.requestFocus()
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
