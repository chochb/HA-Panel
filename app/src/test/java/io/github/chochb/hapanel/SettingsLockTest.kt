package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** Int#54: „Immer, mit PIN“ (always_pin) fragt die PIN auch mit Verbindung. */
class SettingsLockTest {
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun policy(mode: String, pin: String?) {
        SettingsLock.configure(JSONObject().put("settings_access", mode)
            .put("settings_pin_hash", pin?.let { sha("ab$it") } ?: "").put("settings_pin_salt", if (pin == null) "" else "ab"))
    }

    @Test fun alwaysPinAsksConnectedAndOffline() {
        policy("always_pin", "4711")
        for (connected in listOf(true, false)) {
            assertFalse(SettingsLock.open(connected))
            assertTrue(SettingsLock.pinNeeded(connected))
        }
        assertFalse(SettingsLock.check("1234"))
        assertTrue(SettingsLock.check("4711"))
        SettingsLock.unlocked = true
        assertTrue(SettingsLock.open(true))
    }

    @Test fun alwaysPinWithoutPinIsAlways() {
        policy("always_pin", null)
        assertTrue(SettingsLock.open(true) && SettingsLock.open(false))
    }

    @Test fun offlinePinUnchanged() {
        policy("offline_pin", "4711")
        assertFalse(SettingsLock.reachable(true))
        assertTrue(SettingsLock.pinNeeded(false))
        policy("always", null)
        assertTrue(SettingsLock.open(true))
    }
}
