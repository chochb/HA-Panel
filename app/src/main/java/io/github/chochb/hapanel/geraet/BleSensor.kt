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
 * Ab 1.95: keine Dauersuche mehr, sondern Suchfenster (bis zum ersten Messwert, höchstens [WINDOW_MS]) alle [PERIOD_MS].
 * Dauersuche störte am X2 (.120) das WLAN (Bluetooth und WLAN teilen sich den Funkchip).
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

    private const val WINDOW_MS = 20_000L
    private const val PERIOD_MS = 120_000L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val nextWindow = Runnable { if (mac.isNotEmpty() && callback == null) start() }
    private val endWindow = Runnable { pause() }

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
        temperature = null; humidity = null; battery = null; at = 0
        if (m.isNotEmpty()) start()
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
        if (!adapter.isEnabled) { setProblem("Bluetooth aus"); return }
        val scanner = adapter.bluetoothLeScanner ?: run { setProblem("BLE-Suche nicht verfügbar"); return }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { handle(it) } }
            override fun onScanFailed(errorCode: Int) { callback = null; setProblem("Suche fehlgeschlagen ($errorCode)") }
        }
        try {
            val filter = ScanFilter.Builder().setDeviceAddress(mac).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
            scanner.startScan(listOf(filter), settings, cb)
            callback = cb
            problem = null
            if (at == 0L) AppLog.add("BLE: suche $mac ($kind), Fenster ${WINDOW_MS / 1000} s alle ${PERIOD_MS / 1000} s")
            main.removeCallbacks(endWindow)
            main.postDelayed(endWindow, WINDOW_MS)
        } catch (e: Exception) { setProblem("Suche: ${e.message}") }
    }

    private fun setProblem(p: String) { if (problem != p) AppLog.add("BLE: $p"); problem = p }

    /** Suchfenster beenden, nächstes planen. */
    private fun pause() {
        stopScan()
        main.removeCallbacks(nextWindow)
        if (mac.isNotEmpty()) main.postDelayed(nextWindow, PERIOD_MS)
    }

    fun stop() {
        main.removeCallbacks(nextWindow)
        main.removeCallbacks(endWindow)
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
        if (!r.device.address.equals(mac, ignoreCase = true)) return
        val rec = r.scanRecord ?: return
        val reading = when {
            rec.getServiceData(BTHOME) != null -> parseBtHome(rec.getServiceData(BTHOME)!!)
            rec.getServiceData(SWITCHBOT) != null || rec.getServiceData(SWITCHBOT_OLD) != null ->
                parseSwitchBotService(rec.getServiceData(SWITCHBOT) ?: rec.getServiceData(SWITCHBOT_OLD)!!)
                    ?: rec.getManufacturerSpecificData(SWITCHBOT_COMPANY)?.let { parseSwitchBotMfr(it) }
            rec.getManufacturerSpecificData(SWITCHBOT_COMPANY) != null -> parseSwitchBotMfr(rec.getManufacturerSpecificData(SWITCHBOT_COMPANY)!!)
            else -> null
        } ?: return
        if (reading.temperature == null && reading.humidity == null) {
            reading.battery?.let { battery = it }
            return
        }
        reading.temperature?.let { temperature = it }
        reading.humidity?.let { humidity = it }
        reading.battery?.let { battery = it }
        at = SystemClock.elapsedRealtime()
        onReading?.invoke()
        // Messwert da: Fenster gleich schließen (Rückruf kommt im Bluetooth-Thread)
        main.post { if (callback != null) { main.removeCallbacks(endWindow); pause() } }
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
