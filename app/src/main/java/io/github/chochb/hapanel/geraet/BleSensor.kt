package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.os.SystemClock

/**
 * Bluetooth-Temperatursensor fürs Thermostat (ab 1.93, HP-083): liest die BLE-Werbung eines Geräts direkt, ohne
 * Kopplung. Unterstützt BTHome v2 unverschlüsselt (Shelly BLU H&T u. a., Dienst 0xFCD2) und SwitchBot Meter
 * (Dienstdaten 0xFD3D/0x0D00, sonst Herstellerdaten 0x0969). Die Suche läuft mit Filter auf die MAC.
 * 1.95–1.97: Suchfenster (20 s alle 2 min, LOW_POWER). Verpasste am XL (Android 11) jedes Paket des BLU H&T, weil
 * LOW_POWER nur ~10 % der Zeit hört und der Sensor selten sendet. Der Verdacht, die Suche störe das WLAN am X2,
 * ist per A/B-Test (28.11.) widerlegt. Ab 1.98 wieder Dauersuche, Modus BALANCED (wie ShellyElevate: Dauersuche).
 * Ab 2.27 (HP-100): Am XL kam über die MAC-gefilterte Suche nie ein Wert an, obwohl HA den Sensor über den
 * BT-Proxy desselben Displays sah (Filter in der Bluetooth-Hardware unzuverlässig). Deshalb: Werte auch aus der
 * Proxy-Suche ([offer]); Wächter startet die Suche neu, wenn [SILENT_MS] nichts kommt, und wechselt dabei zwischen
 * gefilterter und ungefilterter Suche (Filter dann in der App); Bluetooth wieder an → Suche neu.
 */
object BleSensor {
    data class Reading(val temperature: Double?, val humidity: Double?, val battery: Int?)

    private val BTHOME = ParcelUuid.fromString("0000fcd2-0000-1000-8000-00805f9b34fb")
    private val SWITCHBOT = ParcelUuid.fromString("0000fd3d-0000-1000-8000-00805f9b34fb")
    private val SWITCHBOT_OLD = ParcelUuid.fromString("00000d00-0000-1000-8000-00805f9b34fb")
    private const val SWITCHBOT_COMPANY = 0x0969

    @Volatile var temperature: Double? = null; private set
    @Volatile var humidity: Double? = null; private set
    @Volatile var battery: Int? = null; private set
    /** elapsedRealtime des letzten Messwerts, 0 = noch keiner */
    @Volatile var at: Long = 0; private set
    /** Grund, warum nicht gesucht wird (Recht, Bluetooth aus …), sonst null */
    @Volatile var problem: String? = null; private set
    var onReading: (() -> Unit)? = null

    /** Android stuft Suchen nach 30 min auf „opportunistisch“ herab (liefert dann kaum noch): vorher neu starten. */
    private const val RESTART_MS = 15 * 60_000L
    /** Ohne Messwert so lange: Suche neu, abwechselnd mit/ohne Hardware-Filter (BTHome sendet ca. alle 1 min). */
    private const val SILENT_MS = 4 * 60_000L
    private const val WATCH_MS = 60_000L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val restart = Runnable { if (mac.isNotEmpty()) { stopScan(); start() } }
    /** true: ungefilterte Suche, MAC-Prüfung in [handle] */
    @Volatile private var unfiltered = false
    private var scanStart = 0L
    private var silentRestarts = 0
    private val watch = object : Runnable {
        override fun run() {
            if (mac.isEmpty()) return
            val now = SystemClock.elapsedRealtime()
            val last = maxOf(at, scanStart)
            if (callback == null) start()
            else if (now - last > SILENT_MS) {
                silentRestarts++
                unfiltered = !unfiltered
                AppLog.add("BLE: ${(now - maxOf(at, scanStart)) / 60_000} min kein Wert von $mac, Suche neu (${if (unfiltered) "ohne" else "mit"} Filter)")
                stopScan(); start()
            }
            main.postDelayed(this, WATCH_MS)
        }
    }
    private var btReceiver: android.content.BroadcastReceiver? = null

    private var loggedUnknown = false
    private var mac = ""
    private var kind = ""
    private var callback: ScanCallback? = null
    private var app: Context? = null

    fun ageSeconds(): Long? = if (at == 0L) null else (SystemClock.elapsedRealtime() - at) / 1000

    /** Suche auf mac (AA:BB:…) mit Art bthome|switchbot starten; leer stoppt. */
    fun follow(ctx: Context, mac: String, kind: String) {
        val m = mac.uppercase()
        if (m == this.mac && kind == this.kind && (callback != null || m.isEmpty())) return
        stop()
        this.mac = m; this.kind = kind; app = ctx.applicationContext
        temperature = null; humidity = null; battery = null; at = 0; unfiltered = false; silentRestarts = 0
        if (m.isNotEmpty()) { start(); registerBt(); main.removeCallbacks(watch); main.postDelayed(watch, WATCH_MS) }
    }

    /** Bluetooth wieder an: Suche neu (Android beendet laufende Suchen beim Ausschalten ohne Rückmeldung). */
    private fun registerBt() {
        val ctx = app ?: return
        if (btReceiver != null) return
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) {
                when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_ON -> main.post { if (mac.isNotEmpty()) { AppLog.add("BLE: Bluetooth an, Suche neu"); stopScan(); start() } }
                    BluetoothAdapter.STATE_OFF -> main.post { callback = null; setProblem("Bluetooth aus") }
                }
            }
        }
        try { ctx.registerReceiver(r, android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)); btReceiver = r } catch (_: Exception) {}
    }

    private var switchedAt = 0L

    /**
     * Ab 2.27b2 (HP-100): Bluetooth einschalten, wenn es gebraucht wird (am XL war es ab Werk aus, „never enabled“).
     * Bis Android 12 ohne Rückfrage erlaubt (BLUETOOTH_ADMIN); höchstens einmal je Minute. Die Suche startet über STATE_ON.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun switchOn(adapter: BluetoothAdapter, why: String) {
        if (adapter.isEnabled || android.os.Build.VERSION.SDK_INT >= 33) return
        val now = System.currentTimeMillis()
        if (now - switchedAt < 60_000L) return
        switchedAt = now
        val ok = runCatching { adapter.enable() }.getOrDefault(false)
        AppLog.add("BLE: Bluetooth einschalten für $why: ${if (ok) "angefordert" else "abgelehnt"}")
    }

    private val regFails = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var resetAt = 0L

    /**
     * Ab 2.27b5 (HP-100): Android 8.1 (X2) nimmt nach Tagen keine Suche mehr an (Anmeldung status=133,
     * onScanFailed 2), obwohl Bluetooth an ist. Nach 3 solchen Fehlern ohne Treffer dazwischen Bluetooth
     * aus- und wieder einschalten, höchstens einmal je Stunde. Die Suchen starten danach über STATE_ON neu.
     */
    fun scanFailed(code: Int, why: String, ctx: Context? = null) {
        if (code != ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED) return
        if (regFails.incrementAndGet() < 3) return
        regFails.set(0)
        resetBluetooth(why, ctx)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun resetBluetooth(why: String, from: Context?) {
        if (android.os.Build.VERSION.SDK_INT >= 33) return
        val ctx = app ?: from ?: return
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        val now = System.currentTimeMillis()
        if (now - resetAt < 3_600_000L) return
        resetAt = now
        val ok = runCatching { adapter.disable() }.getOrDefault(false)
        AppLog.add("BLE: Suche wird nicht angenommen ($why), Bluetooth neu starten: ${if (ok) "angefordert" else "abgelehnt"}")
        if (!ok) return
        // Einschalten unabhängig vom Empfänger (BT-Proxy ohne Thermostat hat keinen); zweiter Versuch, falls das Ausschalten dauert
        for (delay in longArrayOf(4_000L, 15_000L)) main.postDelayed({
            if (!adapter.isEnabled && adapter.state != BluetoothAdapter.STATE_TURNING_ON) {
                val on = runCatching { adapter.enable() }.getOrDefault(false)
                AppLog.add("BLE: Bluetooth wieder einschalten: ${if (on) "angefordert" else "abgelehnt"}")
            }
        }, delay)
    }

    /** Paket aus einer anderen Suche (BT-Proxy); nur die eigene MAC zählt. */
    fun offer(r: ScanResult) { regFails.set(0); if (mac.isNotEmpty()) handle(r) }

    /** Zustand für Diagnose/Integration. */
    fun status(): String = when {
        mac.isEmpty() -> "aus"
        problem != null -> problem!!
        at == 0L -> "sucht (${if (unfiltered) "ohne" else "mit"} Filter, ${silentRestarts} Neustarts)"
        else -> "ok (${ageSeconds()} s)"
    }

    /**
     * Erneut versuchen, nur wenn die Suche nicht starten konnte (z. B. nach Vergabe des Rechts).
     * Bis 1.95 startete der 30-s-Takt des Thermostats hier auch in der Pause neu: Suche 20 von 30 s statt 20 von 120 s.
     */
    fun retry() { if (mac.isNotEmpty() && callback == null && problem != null) start() }

    @SuppressLint("MissingPermission")
    private fun start() {
        val ctx = app ?: return
        val perm = if (android.os.Build.VERSION.SDK_INT >= 31) "android.permission.BLUETOOTH_SCAN" else "android.permission.ACCESS_FINE_LOCATION"
        if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) { setProblem("Recht fehlt ($perm)"); return }
        val adapter: BluetoothAdapter? = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null) { setProblem("kein Bluetooth"); return }
        if (!adapter.isEnabled) { setProblem("Bluetooth aus"); switchOn(adapter, "Thermostat-Sensor"); return }
        val scanner = adapter.bluetoothLeScanner ?: run { setProblem("BLE-Suche nicht verfügbar"); return }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { handle(it) } }
            override fun onScanFailed(errorCode: Int) { callback = null; setProblem("Suche fehlgeschlagen ($errorCode)"); scanFailed(errorCode, "Thermostat-Sensor") }
        }
        try {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
            // ohne Filter liefert Android bei ausgeschaltetem Bildschirm nichts (ab 8.1): dort leerer Filter statt null
            val filters = if (unfiltered) listOf(ScanFilter.Builder().build()) else listOf(ScanFilter.Builder().setDeviceAddress(mac).build())
            scanner.startScan(filters, settings, cb)
            callback = cb
            scanStart = SystemClock.elapsedRealtime()
            problem = null
            if (at == 0L) AppLog.add("BLE: suche $mac ($kind), Dauersuche")
            main.removeCallbacks(restart)
            main.postDelayed(restart, RESTART_MS)
        } catch (e: Exception) { setProblem("Suche: ${e.message}") }
    }

    private fun setProblem(p: String) { if (problem != p) AppLog.add("BLE: $p"); problem = p }

    fun stop() {
        main.removeCallbacks(restart)
        main.removeCallbacks(watch)
        stopScan()
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        val cb = callback ?: return
        callback = null
        try {
            (app?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {}
    }

    private fun handle(r: ScanResult) {
        regFails.set(0)
        if (!r.device.address.equals(mac, ignoreCase = true)) return
        val rec = r.scanRecord ?: return
        val reading = when {
            rec.getServiceData(BTHOME) != null -> parseBtHome(rec.getServiceData(BTHOME)!!)
            rec.getServiceData(SWITCHBOT) != null || rec.getServiceData(SWITCHBOT_OLD) != null ->
                parseSwitchBotService(rec.getServiceData(SWITCHBOT) ?: rec.getServiceData(SWITCHBOT_OLD)!!)
                    ?: rec.getManufacturerSpecificData(SWITCHBOT_COMPANY)?.let { parseSwitchBotMfr(it) }
            rec.getManufacturerSpecificData(SWITCHBOT_COMPANY) != null -> parseSwitchBotMfr(rec.getManufacturerSpecificData(SWITCHBOT_COMPANY)!!)
            else -> null
        } ?: run { if (!loggedUnknown) { loggedUnknown = true; AppLog.add("BLE: Paket von $mac nicht lesbar (verschlüsselt oder unbekannt)") }; return }
        if (at == 0L) AppLog.add("BLE: erster Messwert von $mac: ${reading.temperature} °C, ${reading.humidity} %")
        if (reading.temperature == null && reading.humidity == null) {
            reading.battery?.let { battery = it }
            return
        }
        reading.temperature?.let { temperature = it }
        reading.humidity?.let { humidity = it }
        reading.battery?.let { battery = it }
        at = SystemClock.elapsedRealtime()
        onReading?.invoke()
    }

    // Länge der BTHome-v2-Objekte nach ID (Byte ohne die ID); nur feste Längen, sonst Abbruch
    private val BTHOME_LEN: Map<Int, Int> = mapOf(
        0x00 to 1, 0x01 to 1, 0x02 to 2, 0x03 to 2, 0x04 to 3, 0x05 to 3, 0x06 to 2, 0x07 to 2, 0x08 to 2, 0x09 to 1,
        0x0A to 3, 0x0B to 3, 0x0C to 2, 0x0D to 2, 0x0E to 2, 0x0F to 1, 0x10 to 1, 0x11 to 1, 0x12 to 2, 0x13 to 2,
        0x14 to 2, 0x15 to 1, 0x16 to 1, 0x17 to 1, 0x18 to 1, 0x19 to 1, 0x1A to 1, 0x1B to 1, 0x1C to 1, 0x1D to 1,
        0x1E to 1, 0x1F to 1, 0x20 to 1, 0x21 to 1, 0x22 to 1, 0x23 to 1, 0x24 to 1, 0x25 to 1, 0x26 to 1, 0x27 to 1,
        0x28 to 1, 0x29 to 1, 0x2A to 1, 0x2B to 1, 0x2C to 1, 0x2D to 1, 0x2E to 1, 0x2F to 1, 0x3A to 1, 0x3C to 2,
        0x3D to 2, 0x3E to 4, 0x3F to 2, 0x40 to 2, 0x41 to 2, 0x42 to 3, 0x43 to 2, 0x44 to 2, 0x45 to 2, 0x46 to 1,
        0x47 to 2, 0x48 to 2, 0x49 to 2, 0x4A to 2, 0x4B to 3, 0x4C to 4, 0x4D to 4, 0x4E to 4, 0x4F to 4, 0x50 to 4,
        0x51 to 2, 0x52 to 2, 0x55 to 4, 0x56 to 2, 0x57 to 1, 0x58 to 1, 0x59 to 1, 0x5A to 2, 0x5B to 2, 0x5C to 4,
        0x5D to 2, 0x5E to 2, 0x5F to 2, 0x60 to 1, 0xF0 to 2, 0xF1 to 4, 0xF2 to 3,
    )

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun s16(b: ByteArray, i: Int) = u16(b, i).toShort().toInt()

    /** BTHome v2 (unverschlüsselt). Byte 0: Geräteinfo (Bit 0 Verschlüsselung, Bits 5–7 Version 2). */
    internal fun parseBtHome(b: ByteArray): Reading? {
        if (b.isEmpty()) return null
        val info = u8(b, 0)
        if (info and 0x01 != 0 || (info shr 5) != 2) return null
        var t: Double? = null; var h: Double? = null; var bat: Int? = null
        var i = 1
        while (i < b.size) {
            val id = u8(b, i)
            val len = BTHOME_LEN[id] ?: break
            if (i + 1 + len > b.size) break
            val p = i + 1
            when (id) {
                0x01 -> bat = u8(b, p)
                0x02 -> t = s16(b, p) / 100.0
                0x45 -> t = s16(b, p) / 10.0
                0x03 -> h = u16(b, p) / 100.0
                0x2E -> h = u8(b, p).toDouble()
            }
            i = p + len
        }
        return Reading(t, h, bat)
    }

    /** SwitchBot Meter (T/i): Dienstdaten [Typ, Status, Akku, T-Zehntel, T-ganz|Vorzeichen, Feuchte]. */
    internal fun parseSwitchBotService(b: ByteArray): Reading? {
        if (b.size < 6) return null
        val t = temp(u8(b, 3), u8(b, 4))
        return Reading(t, (u8(b, 5) and 0x7F).toDouble(), u8(b, 2) and 0x7F)
    }

    /** Neuere SwitchBot-Firmware/Meter Pro: Herstellerdaten [MAC×6, Zähler, ?, T-Zehntel, T-ganz|Vorzeichen, Feuchte]. */
    internal fun parseSwitchBotMfr(b: ByteArray): Reading? {
        if (b.size < 11) return null
        return Reading(temp(u8(b, 8), u8(b, 9)), (u8(b, 10) and 0x7F).toDouble(), null)
    }

    private fun temp(dec: Int, whole: Int): Double {
        val v = (whole and 0x7F) + (dec and 0x0F) / 10.0
        return if (whole and 0x80 != 0) v else -v
    }
}
