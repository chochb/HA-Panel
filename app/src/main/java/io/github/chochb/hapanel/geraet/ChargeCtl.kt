package io.github.chochb.hapanel

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * ab 2.47b2 (HP-117): Android-eigenes Laden stoppen/starten, ohne Steckdose.
 *
 * Android hat dafür keine öffentliche Schnittstelle. Geht nur über Kernel-Schalter unter /sys/class/power_supply,
 * die meist nur root schreiben darf. Reihenfolge: direkt schreiben (manche Panels erlauben es), sonst `su -c`.
 * Ohne root meldet die App charge_ctl=false und die Integration nimmt die optionale Steckdose.
 *
 * Knoten nach Verbreitung (Liste wie Advanced Charging Controller): `inv` = 1 heißt „nicht laden“.
 */
object ChargeCtl {
    private class Node(val path: String, val inv: Boolean)

    private val NODES = listOf(
        Node("/sys/class/power_supply/battery/charging_enabled", false),
        Node("/sys/class/power_supply/battery/battery_charging_enabled", false),
        Node("/sys/class/power_supply/battery/input_suspend", true),
        Node("/sys/class/power_supply/battery/charge_disable", true),
        Node("/sys/class/power_supply/battery/store_mode", true),
        Node("/sys/class/power_supply/battery/batt_slate_mode", true),
        Node("/sys/class/power_supply/battery/charging_enable", false),
        Node("/sys/class/power_supply/ac/charging_enabled", false),
        Node("/sys/class/power_supply/usb/charging_enabled", false),
        Node("/sys/devices/platform/charger/bypass_charger", true),
    )

    /** Schutzgrenze: darunter lädt die App immer, egal was die Integration will. */
    const val FLOOR = 10

    @Volatile private var node: Node? = null
    @Volatile private var viaSu = false
    @Volatile private var probed = false
    /** Zuletzt gesetzter Wunsch (null = nie gesetzt, Gerät lädt wie es will). */
    @Volatile var wanted: Boolean? = null; private set

    /** Kann die App das Laden selbst schalten? (einmal prüfen, blockiert bei su – im Hintergrund aufrufen) */
    fun supported(): Boolean { probe(); return node != null }
    /** Stand ohne zu prüfen (für info()). */
    val can: Boolean get() = node != null

    /** Einmal im Hintergrund prüfen, danach [done] (z. B. neue Ausstattung melden). */
    fun probeAsync(done: () -> Unit) { if (probed) return; Thread({ probe(); if (node != null) done() }, "ChargeCtl").start() }

    private fun probe() {
        if (probed) return
        probed = true
        val found = NODES.firstOrNull { File(it.path).exists() } ?: run { AppLog.add("Laden schalten: kein Kernel-Schalter"); return }
        if (File(found.path).canWrite()) { node = found; return }
        if (su("test -w ${found.path} && echo ok").trim() == "ok") { node = found; viaSu = true; AppLog.add("Laden schalten: ${found.path} (root)") }
        else AppLog.add("Laden schalten: ${found.path} ohne root nicht schreibbar")
    }

    /** true = laden, false = Laden stoppen. Liefert Erfolg. */
    fun set(on: Boolean): Boolean {
        if (!supported()) return false
        val n = node ?: return false
        val v = if (on != n.inv) "1" else "0"
        val ok = try {
            if (viaSu) su("echo $v > ${n.path} && cat ${n.path}").trim() == v
            else { File(n.path).writeText(v); File(n.path).readText().trim() == v }
        } catch (e: Exception) { AppLog.add("Laden schalten: ${e.message}"); false }
        if (ok) wanted = on
        AppLog.add("Laden ${if (on) "an" else "aus"}: ${if (ok) "ok" else "fehlgeschlagen"}")
        return ok
    }

    private fun su(cmd: String): String = try {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        // waitFor(timeout) erst ab API 26 – auf Android 7 NoSuchMethodError (Lint NewApi)
        val done = if (android.os.Build.VERSION.SDK_INT >= 26) p.waitFor(5, TimeUnit.SECONDS) else { p.waitFor(); true }
        if (!done) { p.destroy(); "" } else out
    } catch (_: Exception) { "" }
}
