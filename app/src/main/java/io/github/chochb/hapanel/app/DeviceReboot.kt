package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * ab 3.2b6: restart the whole display from the app (settings › maintenance, gesture, key) – also without HA.
 *
 * Order: device owner (DevicePolicyManager.reboot, tablets set up as kiosk) → local adb to the own adbd (switches adb on
 * briefly if the integration granted WRITE_SECURE_SETTINGS and turns it off again after the boot) → integration over
 * the HA connection (hapanel/device/reboot, Integration ab 3.0.2b6) as last resort.
 */
internal object DeviceReboot {
    private const val ADB_OFF = "adb_off_after_boot"

    /** After the boot: switch adb off again if only the reboot had switched it on (MainActivity.onCreate). */
    fun afterBoot(ctx: Context) {
        val f = File(ctx.filesDir, ADB_OFF)
        if (!f.exists()) return
        f.delete()
        if (AdbCtl.enabled(ctx) && AdbCtl.set(ctx, false)) AppLog.add("adb nach Display-Neustart wieder aus")
    }

    fun markAdbOff(ctx: Context, on: Boolean) {
        val f = File(ctx.filesDir, ADB_OFF)
        runCatching { if (on) f.createNewFile() else f.delete() }
    }
}

internal fun MainActivity.confirmReboot() {
    HaDialog.confirm(this, I18n.s(R.string.settings_reboot_question), I18n.s(R.string.settings_reboot_message), I18n.s(R.string.settings_restart), danger = true) {
        rebootDevice("Einstellungen")
    }
}

internal fun MainActivity.rebootDevice(why: String) {
    AppLog.add("Display-Neustart ($why)")
    val ctx = applicationContext
    // 1) device owner (no Shelly: there Stargate is the owner)
    try {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        if (dpm.isDeviceOwnerApp(packageName)) { dpm.reboot(AdminReceiver.component(ctx)); return }
    } catch (e: Exception) {
        AppLog.add("Neustart als Geräteeigentümer fehlgeschlagen: ${e.message}")
    }
    notify(I18n.s(R.string.reboot_running), 4000, error = false)
    Thread {
        // 2) local adb
        val wasOn = AdbCtl.enabled(ctx)
        var switched = false
        if (!wasOn && AdbCtl.control(ctx)) switched = AdbCtl.set(ctx, true)
        // adbd needs a moment after switching on before it listens on 5555
        if (switched) for (i in 0 until 16) { if (LocalAdb.portOpen()) break; Thread.sleep(500) }
        var why2 = ""
        val ok = try {
            if (!LocalAdb.portOpen()) { why2 = "adb-Port 5555 zu"; false } else {
                if (switched) DeviceReboot.markAdbOff(ctx, true)
                LocalAdb.shell(ctx, "reboot", onPrompt = { runOnUiThread { notify(I18n.s(R.string.reboot_allow_prompt), 30_000, error = false) } })
                true
            }
        } catch (e: Exception) {
            why2 = e.message ?: e.javaClass.simpleName; false
        }
        if (ok) { AppLog.add("Display-Neustart per lokalem adb gesendet"); return@Thread }
        if (switched) { DeviceReboot.markAdbOff(ctx, false); AdbCtl.set(ctx, false) }
        AppLog.add("Display-Neustart per lokalem adb nicht möglich: $why2")
        // 3) integration
        runOnUiThread { rebootViaHa(why2) }
    }.start()
}

private fun MainActivity.rebootViaHa(localWhy: String) {
    val c = client
    if (c == null || !connected || deviceId.isEmpty()) { notify(I18n.s(R.string.reboot_failed, localWhy)); return }
    c.request(JSONObject().put("type", "hapanel/device/reboot").put("device_id", deviceId)) { ok, msg ->
        runOnUiThread {
            if (ok) AppLog.add("Display-Neustart über die Integration")
            else {
                val m = msg.optJSONObject("error")?.optString("message") ?: "Fehler"
                AppLog.add("Display-Neustart über die Integration fehlgeschlagen: $m")
                notify(I18n.s(R.string.reboot_failed, m))
            }
        }
    }
}
