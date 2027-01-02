package io.github.chochb.hapanel

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File

/**
 * Hardware simulation for emulator tests (ab 2.38, emulator test environment stage 2).
 *
 * Only active in the Android emulator (ranchu/goldfish, generic/sdk build); real devices never use it.
 * - Profile: `am start … --es hwsim Pegasus` stores the device profile (Pegasus, Blake, Jenna, Cally, NSPanelPro, NSPanelPro120, NSPanelProGen2, …,
 *   "off" = none) and needs an app restart, because [Hardware.model] is fixed per process.
 * - Relays: plain files in the app's files dir instead of sysfs, so HA can switch them and tests can read them back.
 * - Buttons/input: `--es hwsim_key button_1:short|double|triple|long`, `--ez hwsim_input true|false`.
 * - Climate (profiles with sht3x, X2): `--es hwsim_climate 21.5:45` (temperature °C : humidity %).
 * - Screen (ab 2.50b3): `--ez hwsim_screen true` simulates a locked backlight (on by default for NSPanel profiles).
 * - Lux and proximity use the emulator's virtual sensors (`adb emu sensor set light 120`, `… proximity 0`).
 * - mDNS (ab 3.4.13b2, Testumgebung): im Emulator keine ESPHome-Ankündigung, außer `--ez hwsim_mdns true` (siehe [mdns]).
 */
object HwSim {
    private var app: Context? = null

    /** Running in the Android emulator (never true on Shelly/Sonoff hardware or real tablets). */
    val emulator: Boolean by lazy {
        Build.HARDWARE in setOf("ranchu", "goldfish") || Build.PRODUCT.startsWith("sdk") ||
            Build.FINGERPRINT.startsWith("generic") || Build.MODEL.startsWith("Android SDK built for")
    }

    fun init(ctx: Context) { if (emulator && app == null) app = ctx.applicationContext }

    private fun prefs() = app?.getSharedPreferences("hwsim", Context.MODE_PRIVATE)

    /** Simulated profile name, null = no simulation. */
    val profile: String? by lazy { if (!emulator) null else prefs()?.getString("profile", null)?.takeIf { it.isNotEmpty() && it != "off" } }

    val active: Boolean get() = profile != null

    /**
     * ab 2.50b3: Bildschirmsteuerung wie auf einem Gerät mit gesperrtem Backlight (NSPanel Pro, X2i): Fenster-Helligkeit,
     * schwarze Abdeckung und Abschalten über goToSleep/lockNow/Timeout. Emulatoren haben keine Backlight-Datei, ohne das
     * lief Bildschirm aus/an dort gar nicht. Standard bei den NSPanel-Profilen, sonst `--ez hwsim_screen true`.
     */
    val screen: Boolean by lazy {
        active && (prefs()?.getBoolean("screen", false) == true || profile?.startsWith("NSPanelPro") == true)
    }

    /**
     * ab 3.4.13b2: ESPHome-Ankündigung (_esphomelib._tcp) im Emulator nur auf ausdrücklichen Wunsch (`--ez hwsim_mdns true`,
     * wirkt nach Neustart). Das Emulator-Netz (SLIRP) gibt Multicast über den Host ins Heimnetz weiter – das echte HA fand
     * so den Emulator als „Shelly Wall Display X2i (Android)“. Gilt für jedes Emulator-Gerät, nicht nur mit HwSim-Profil.
     */
    val mdns: Boolean by lazy { !emulator || prefs()?.getBoolean("mdns", false) == true }

    fun relayPath(i: Int): String? {
        val dir = File(app?.filesDir ?: return null, "hwsim").apply { mkdirs() }
        val f = File(dir, "relay${i + 1}")
        if (!f.exists()) f.writeText("0")
        return f.path
    }

    /** ab 3.4b1: simulated button LED node (XL profile). */
    fun ledPath(i: Int): String? {
        val dir = File(app?.filesDir ?: return null, "hwsim").apply { mkdirs() }
        val f = File(dir, "led${i + 1}")
        if (!f.exists()) f.writeText("0")
        return f.path
    }

    /** "temperature:humidity" as set by hwsim_climate (default 21 °C / 45 %). */
    fun climate(): Pair<Double, Double>? {
        val s = prefs()?.getString("climate", null) ?: "21.0:45"   // start value, so HA creates the sensors
        val p = s.split(":")
        return try { p[0].trim().toDouble() to p[1].trim().toDouble() } catch (_: Exception) { null }
    }

    /** Test commands from the intent; true if the intent was a hwsim command. */
    fun handle(i: Intent?): Boolean {
        if (i == null || !emulator) return false
        var hit = false
        i.getStringExtra("hwsim")?.let { prefs()?.edit()?.putString("profile", it.trim())?.commit(); AppLog.add("HwSim: Profil $it (wirkt nach Neustart)"); hit = true }
        i.getStringExtra("hwsim_climate")?.let { prefs()?.edit()?.putString("climate", it.trim())?.commit(); Hardware.poll(); Hardware.notifyChanged(); hit = true }
        if (i.hasExtra("hwsim_screen")) { prefs()?.edit()?.putBoolean("screen", i.getBooleanExtra("hwsim_screen", false))?.commit(); AppLog.add("HwSim: Bildschirm (wirkt nach Neustart)"); hit = true }
        if (i.hasExtra("hwsim_mdns")) { prefs()?.edit()?.putBoolean("mdns", i.getBooleanExtra("hwsim_mdns", false))?.commit(); AppLog.add("HwSim: mDNS (wirkt nach Neustart)"); hit = true }
        if (i.hasExtra("hwsim_input")) { Hardware.simInput(i.getBooleanExtra("hwsim_input", false)); hit = true }
        i.getStringExtra("hwsim_key")?.let { k ->
            val p = k.split(":")
            Hardware.simPress(p[0].trim(), p.getOrNull(1)?.trim() ?: "short"); hit = true
        }
        for (k in listOf("hwsim", "hwsim_climate", "hwsim_input", "hwsim_key", "hwsim_screen", "hwsim_mdns")) i.removeExtra(k)
        return hit
    }
}
