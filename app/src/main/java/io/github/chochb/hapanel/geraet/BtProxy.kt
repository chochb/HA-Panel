package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Bluetooth-Proxy wie ESPHome `bluetooth_proxy` (ab 2.13, HP-095): das Display meldet sich per mDNS
 * (_esphomelib._tcp, Port 6053) als ESPHome-Gerät; die ESPHome-Integration von HA verbindet sich über die native API
 * (unverschlüsselt, ohne Passwort) und bekommt alle BLE-Werbepakete der Umgebung (passiv, auch als Rohdaten).
 * Damit sieht HA Bluetooth-Geräte (BTHome, SwitchBot, Xiaomi …) über das Display, ohne eigenen ESP32.
 * Aktive Verbindungen (GATT) werden nicht angeboten (Merkmal ACTIVE_CONNECTIONS fehlt).
 *
 * Protokoll und Ablauf nach ShellyElevate `BluetoothProxyManager` (Apache-2.0, RapierXbox), für HA Panel in Kotlin
 * neu geschrieben: Rahmen [0x00][varint Länge][varint Typ][Protobuf], ein HA-Client zugleich, Ping-Überwachung,
 * Suche bleibt bei kurzem Neuverbinden an (Android drosselt ab 5 Suchstarts in 30 s), Neustart der Suche bei
 * Stille (45 s) bzw. alle 15 min (Android stuft lange Suchen auf „opportunistisch“ herab).
 * Ein/aus und Name kommen von der Integration (Auftrag set_bt_proxy), gespeichert in Prefs „btproxy“.
 */
object BtProxy {
    private const val TAG = "HaPanelBtProxy"
    const val PORT = 6053

    private const val MSG_HELLO_REQUEST = 1
    private const val MSG_HELLO_RESPONSE = 2
    private const val MSG_CONNECT_REQUEST = 3
    private const val MSG_CONNECT_RESPONSE = 4
    private const val MSG_DISCONNECT_REQUEST = 5
    private const val MSG_DISCONNECT_RESPONSE = 6
    private const val MSG_PING_REQUEST = 7
    private const val MSG_PING_RESPONSE = 8
    private const val MSG_DEVICE_INFO_REQUEST = 9
    private const val MSG_DEVICE_INFO_RESPONSE = 10
    private const val MSG_LIST_ENTITIES_REQUEST = 11
    private const val MSG_LIST_ENTITIES_DONE = 19
    private const val MSG_SUBSCRIBE_BLE = 66
    private const val MSG_BLE_AD_RESPONSE = 67
    private const val MSG_BLUETOOTH_DEVICE_REQUEST = 68
    private const val MSG_BLUETOOTH_DEVICE_CONNECTION_RSP = 69
    private const val MSG_SUBSCRIBE_BT_CONNECTIONS_FREE = 80
    private const val MSG_BT_CONNECTIONS_FREE_RESPONSE = 81
    private const val MSG_UNSUBSCRIBE_BLE = 87
    private const val MSG_BLE_RAW_AD_RESPONSE = 93
    // ab 3.4.2b1: Entitäten (Schalter Bluetooth-Proxy), Fähigkeiten, Einrichtungs-Assistent, Sprache
    private const val MSG_LIST_SWITCH = 17
    private const val MSG_SUBSCRIBE_STATES = 20
    private const val MSG_SWITCH_STATE = 26
    private const val MSG_SWITCH_COMMAND = 33
    private const val MSG_CAPABILITIES_REQUEST = 149
    private const val MSG_CAPABILITIES_RESPONSE = 150
    private const val MSG_WIZARD_REQUEST = 156
    private const val MSG_WIZARD_RESPONSE = 157
    /** Schlüssel des Schalters „Bluetooth proxy“ (fixed32, beliebig aber fest). */
    internal const val KEY_BT_SWITCH = 0x48504254  // "HPBT"

    /** BluetoothProxyFeature: PASSIVE_SCAN (1) | RAW_ADVERTISEMENTS (32). */
    private const val FEATURES = 1 or 32
    private const val SUBSCRIPTION_RAW = 1
    /** ältere HA lesen statt der Merkmale nur diese Version (1 = passiv) */
    private const val LEGACY_VERSION = 1
    private const val ESPHOME_VERSION = "2026.5.1"
    private const val API_MINOR = 15

    private const val WATCHDOG_MS = 15_000L
    private const val SILENT_RESTART_MS = 45_000L
    private const val PREEMPTIVE_RESTART_MS = 15 * 60_000L
    private const val PING_IDLE_MS = 60_000L
    private const val PING_DEAD_MS = 95_000L
    /** HA abonniert die Zustände als letzten Schritt seiner Einrichtung. Bleibt das aus, hängt HA
     *  (z. B. Rennen beim HA-Start: Plattform-Weiterleitung schlägt fehl, Verbindung bleibt halb offen,
     *  Timer-Liste/Satellit nicht verfügbar). Dann schließen, HA verbindet sich selbst neu. */
    internal const val SETUP_TIMEOUT_MS = 120_000L
    /** ab 3.4.7b3: HA abonniert die Sprache sonst gleich beim Verbinden (< 1 s). Bleibt das nach der Einrichtung aus
     *  (HA-Rennen „esphome.assist_satellite has already been setup“ kurz nach einem HA-Start, 27.12. X2 AZ), legt HA den
     *  Satelliten nicht an und hört nie zu. Dann neu verbinden lassen, mit wachsendem Abstand (30 s … 8 min). */
    internal const val VOICE_SUB_TIMEOUT_MS = 30_000L
    internal const val VOICE_SUB_MAX_STEP = 4
    private const val SCAN_BUDGET = 4
    private const val SCAN_WINDOW_MS = 30_000L
    private const val IDLE_STOP_MS = 120_000L
    private const val RAW_BATCH_MAX = 16
    private const val RAW_FLUSH_MS = 100L
    private const val MAX_FRAME = 256 * 1024
    private val SENTINEL = ByteArray(0)

    /** Bluetooth-Proxy gewünscht (Einstellung der Integration bzw. Schalter am ESPHome-Gerät). */
    @Volatile var enabled = false; private set
    /** ab 3.4.2b1: Sprache über die ESPHome-API (Sprachassistent an) – der Server läuft dann auch ohne Bluetooth-Proxy. */
    @Volatile var voice = false; private set
    @Volatile private var running = false
    // erst mit Name und MAC von der Integration: sonst meldet sich das Gerät als „hapanel“ ohne MAC und HA lehnt es ab
    private val serverWanted get() = enabled || (voice && mac.isNotEmpty())
    /** ab 3.4.2b1: Schalter am ESPHome-Gerät umgelegt (beliebiger Thread) – App meldet den Wunsch an die Integration. */
    @Volatile var onSwitch: ((Boolean) -> Unit)? = null
    @Volatile var name = "hapanel"; private set
    @Volatile private var friendly = "HA Panel"
    @Volatile private var mac = ""
    /** Zustand für Diagnose und Integration: aus | wartet | verbunden | Problem */
    @Volatile var status = "aus"
        private set(v) { if (field != v) { field = v; onStatus?.invoke() } }
    /** Rückruf bei Zustandswechsel (beliebiger Thread): App meldet den Zustand an die Integration. */
    @Volatile var onStatus: (() -> Unit)? = null
    val adCount = AtomicLong(0)
    @Volatile var clientAddr: String? = null; private set

    private var app: Context? = null
    private val executor = Executors.newCachedThreadPool()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var server: ServerSocket? = null
    private val session = AtomicReference<Session?>()
    private val scanTarget = AtomicReference<Session?>()
    @Volatile private var scanner: BluetoothLeScanner? = null
    @Volatile private var scanCb: ScanCallback? = null
    private val lastResult = AtomicLong(0)
    private val scanStarted = AtomicLong(0)
    private val starts = LongArray(SCAN_BUDGET + 1)
    private var startIdx = 0
    private var watchdog: ScheduledFuture<*>? = null
    private var idleStop: ScheduledFuture<*>? = null
    private var nsd: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var btReceiver: BroadcastReceiver? = null

    private fun prefs() = app?.getSharedPreferences("btproxy", Context.MODE_PRIVATE)

    /** Beim App-Start: gespeicherte Einstellung anwenden. */
    fun start(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        val p = prefs()?.getString("config", null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        apply(p, save = false)
    }

    /** Auftrag set_bt_proxy der Integration: {enabled, name, friendly_name, mac}. */
    fun configure(ctx: Context, c: JSONObject) {
        if (app == null) app = ctx.applicationContext
        apply(c, save = true)
    }

    /** Aufeinanderfolgende Neuverbindungen, weil HA die Sprache nicht abonniert hat (0 nach erfolgreichem Abo). */
    @Volatile internal var voiceKicks = 0
    @Volatile private var lastKick = 0L

    /** Wartezeit auf das Sprach-Abo nach der Einrichtung, je Fehlversuch verdoppelt. */
    internal fun voiceSubTimeout(kicks: Int): Long = VOICE_SUB_TIMEOUT_MS shl minOf(kicks, VOICE_SUB_MAX_STEP)

    /** HA ist über ESPHome verbunden und eingerichtet (Zustände abonniert) – dann gehört die Sprache auf diesen Weg. */
    fun espReady(): Boolean = session.get()?.let { !it.closed.get() && it.statesWanted } == true

    /** Sprache gewünscht, HA über ESPHome eingerichtet, aber kein Sprach-Abo: HA-Satellit fehlt. */
    fun voiceMissing(): Boolean = voice && espReady() && !EspVoice.active

    /** ab 3.4.7b3: HA hat die Sprache abonniert – Zähler zurücksetzen (EspVoice, Lesethread). */
    internal fun voiceSubscribed() { voiceKicks = 0 }

    /**
     * ab 3.4.7b3: Verbindung schließen, damit HA neu verbindet und den Satelliten neu anlegt (Aktivwort ohne Abo oder
     * Wächter). Höchstens alle 20 s; [why] fürs Protokoll.
     */
    fun kickVoice(why: String): Boolean {
        val s = session.get() ?: return false
        val now = System.currentTimeMillis()
        if (!voiceMissing() || now - lastKick < 20_000) return false
        lastKick = now
        voiceKicks++
        AppLog.add("ESPHome: HA hat die Sprache nicht abonniert ($why), Verbindung neu (Versuch $voiceKicks)")
        s.close("Sprache nicht abonniert")
        return true
    }

    fun state(): JSONObject = JSONObject().put("enabled", enabled).put("status", status).put("port", PORT)
        .put("ads", adCount.get()).put("client", clientAddr ?: JSONObject.NULL).put("name", name)
        .put("server", running).put("voice", voice).put("voice_client", EspVoice.subscribed)

    /** ab 3.4.2b1: Sprachassistent an/aus – ESPHome-Server danach starten bzw. (ohne Bluetooth-Proxy) beenden. */
    fun setVoice(ctx: Context, on: Boolean) {
        start(ctx)  // gespeicherten Namen/MAC zuerst laden (Voice startet vor dem Thermostat-Teil)
        if (voice == on) return
        voice = on
        synchronized(this) { reconcile(false) }
        // HA liest die Sprachfunktionen beim Verbinden: neu verbinden lassen
        session.get()?.close("Sprache ${if (on) "an" else "aus"}")
    }

    /** Schalter „Bluetooth proxy“ am ESPHome-Gerät (HA): lokal sofort, Integration übernimmt es als Einstellung. */
    private fun switchFromHa(on: Boolean) {
        synchronized(this) {
            if (enabled == on) return@synchronized
            val p = prefs()?.getString("config", null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
            p.put("enabled", on)
            prefs()?.edit()?.putString("config", p.toString())?.apply()
            setBt(on)
        }
        AppLog.add("BT-Proxy: Schalter in HA ${if (on) "an" else "aus"}")
        onSwitch?.invoke(on)
    }

    @Synchronized private fun apply(c: JSONObject, save: Boolean) {
        val want = c.optBoolean("enabled")
        val newName = slug(c.optString("name").ifEmpty { c.optString("friendly_name") }).ifEmpty { "hapanel" }
        val newFriendly = c.optString("friendly_name").ifEmpty { newName }
        val newMac = c.optString("mac").uppercase()
        if (save) prefs()?.edit()?.putString("config", c.toString())?.apply()
        val renamed = newName != name || newFriendly != friendly || newMac != mac
        name = newName; friendly = newFriendly; mac = newMac
        if (renamed && running) AppLog.add("ESPHome: neuer Name $name")
        setBt(want, restart = renamed)
    }

    /** Bluetooth-Proxy an/aus; Server nach Bedarf (Bluetooth-Proxy oder Sprache). Aufruf mit Sperre. */
    private fun setBt(want: Boolean, restart: Boolean = false) {
        if (want && !enabled) {
            enabled = true
            AppLog.add("BT-Proxy: ein ($name, Port $PORT)")
            registerBtReceiver()
            if (watchdog == null) watchdog = scheduler.scheduleWithFixedDelay({ runWatchdog() }, WATCHDOG_MS, WATCHDOG_MS, TimeUnit.MILLISECONDS)
            // HA hatte die Werbepakete schon abonniert (Schalter am ESPHome-Gerät): gleich suchen
            session.get()?.takeIf { it.bleWanted }?.let { startScan(it) }
            status = if (session.get() != null) "verbunden" else "wartet"
        } else if (!want && enabled) {
            enabled = false
            AppLog.add("BT-Proxy: aus")
            watchdog?.cancel(false); watchdog = null
            idleStop?.cancel(false); idleStop = null
            stopScan()
            btReceiver?.let { r -> runCatching { app?.unregisterReceiver(r) } }; btReceiver = null
            status = "aus"
        }
        reconcile(restart)
        // Schalterstand an HA (ESPHome-Gerät)
        session.get()?.sendSwitchState()
    }

    /** Server starten/beenden je nach Bedarf. Aufruf mit Sperre. */
    private fun reconcile(restart: Boolean) {
        if (running && (restart || !serverWanted)) stopServer()
        if (serverWanted && !running) { running = true; startServer() }
    }

    private fun stopServer() {
        running = false
        session.getAndSet(null)?.close("aus")
        try { server?.close() } catch (_: IOException) {}
        server = null
        unregisterNsd()
        clientAddr = null
        if (!enabled) status = "aus"
    }

    /** ESPHome-Gerätename: Kleinbuchstaben, Ziffern, Bindestrich (wie hostname), höchstens 31 Zeichen. */
    internal fun slug(s: String): String {
        val t = s.lowercase()
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return t.take(31).trimEnd('-')
    }

    private fun registerBtReceiver() {
        val ctx = app ?: return
        if (btReceiver != null) return
        // BT-Dienst startet mitunter neu, ohne onScanFailed: bei STATE_ON neu suchen
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> { scanCb = null; scanner = null }
                    BluetoothAdapter.STATE_ON -> scanTarget.get()?.let { startScan(it) }
                }
            }
        }
        btReceiver = r
        runCatching { ctx.registerReceiver(r, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)) }
    }

    private fun startServer() {
        executor.execute {
            var ss: ServerSocket? = null
            try {
                // reuseAddress vor bind (sonst wirkungslos: Port nach Neustart der App noch in TIME_WAIT)
                ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), PORT), 1) }
                server = ss
                bindFails = 0
                if (enabled) status = "wartet"
                registerNsd()
                while (running && !ss.isClosed) {
                    val client = try { ss.accept() } catch (e: IOException) { if (!running || ss.isClosed) break; continue }
                    runCatching { client.keepAlive = true; client.tcpNoDelay = true }
                    Log.i(TAG, "HA verbunden von ${client.inetAddress}")
                    session.getAndSet(null)?.close("neue Verbindung")
                    val s = Session(client)
                    session.set(s)
                    synchronized(this) { idleStop?.cancel(false); idleStop = null }
                    executor.execute { s.run() }
                }
            } catch (e: IOException) {
                if (running) { if (enabled) status = "Port $PORT belegt (${e.message})"; AppLog.add("ESPHome: Server-Fehler ${e.message}") }
            } finally {
                if (server === ss) { server = null; unregisterNsd() }
                runCatching { ss?.close() }
            }
            // Port belegt (z. B. von einer anderen App) oder Server abgebrochen: später erneut, solange gewünscht
            if (running) retryServer()
        }
    }

    @Volatile private var bindFails = 0

    /** Server erneut starten (10 s, dann bis 60 s Abstand), solange er gewünscht ist und keiner läuft. */
    private fun retryServer() {
        val delay = minOf(60L, 10L * (1 shl minOf(bindFails, 3)))
        bindFails++
        runCatching {
            scheduler.schedule({
                synchronized(this) { if (running && server == null) startServer() }
            }, delay, TimeUnit.SECONDS)
        }
    }

    private fun registerNsd() {
        val ctx = app ?: return
        // ab 3.4.13b2: im Emulator keine Ankündigung ins Heimnetz (SLIRP leitet Multicast weiter), außer hwsim_mdns
        if (!HwSim.mdns) { AppLog.add("BT-Proxy: mDNS im Emulator aus (hwsim_mdns)"); return }
        try {
            val info = NsdServiceInfo().apply {
                serviceName = name; serviceType = "_esphomelib._tcp"; port = PORT
                setAttribute("version", ESPHOME_VERSION)
                setAttribute("friendly_name", friendly)
                setAttribute("platform", "Android")
                setAttribute("board", "hapanel")
                setAttribute("project_name", "HA Panel.Display")
                setAttribute("network", "wifi")
                macPlain()?.let { setAttribute("mac", it) }
            }
            val m = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            val l = object : NsdManager.RegistrationListener {
                override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) { AppLog.add("BT-Proxy: mDNS fehlgeschlagen ($e)") }
                override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
                override fun onServiceRegistered(i: NsdServiceInfo) { Log.i(TAG, "mDNS als ${i.serviceName}") }
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
            }
            m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = m; nsdListener = l
        } catch (e: Exception) { AppLog.add("BT-Proxy: mDNS ${e.message}") }
    }

    private fun unregisterNsd() {
        val l = nsdListener ?: return
        runCatching { nsd?.unregisterService(l) }
        nsdListener = null
    }

    /** MAC in Großbuchstaben mit Doppelpunkt (Integration, sonst WLAN-Schnittstelle), sonst leer. */
    private fun macColon(): String {
        if (mac.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}"))) return mac
        return Stats.network().optString("mac").uppercase()
    }
    private fun macPlain(): String? = macColon().replace(":", "").lowercase().ifEmpty { null }

    // ---------------------------------------------------------------- Suche

    private fun runWatchdog() {
        val s = scanTarget.get() ?: return
        if (s.closed.get()) return
        if (scanCb == null) { startScan(s); return }
        val now = System.currentTimeMillis()
        val silent = lastResult.get() > 0 && now - lastResult.get() > SILENT_RESTART_MS
        val stale = scanStarted.get() > 0 && now - scanStarted.get() > PREEMPTIVE_RESTART_MS
        if (silent || stale) { Log.i(TAG, if (silent) "Suche still, Neustart" else "Suche läuft lange, Neustart"); restartScan(s) }
    }

    @SuppressLint("MissingPermission")
    private fun restartScan(s: Session) {
        scanCb?.let { cb -> runCatching { scanner?.stopScan(cb) } }
        scanCb = null
        startScan(s)
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        scanTarget.set(null)
        val cb = scanCb ?: return
        runCatching { scanner?.stopScan(cb) }
        scanCb = null
    }

    private fun canStart(): Boolean = synchronized(starts) {
        val now = System.currentTimeMillis()
        starts.count { it > now - SCAN_WINDOW_MS } < SCAN_BUDGET
    }

    private fun recordStart() = synchronized(starts) { starts[startIdx] = System.currentTimeMillis(); startIdx = (startIdx + 1) % starts.size }

    @SuppressLint("MissingPermission")
    private fun startScan(s: Session) {
        scanTarget.set(s)
        if (scanCb != null) return
        if (!canStart()) return
        val ctx = app ?: return
        val perm = if (android.os.Build.VERSION.SDK_INT >= 31) "android.permission.BLUETOOTH_SCAN" else "android.permission.ACCESS_FINE_LOCATION"
        if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) { status = "Recht fehlt ($perm)"; return }
        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) { status = "Bluetooth aus"; adapter?.let { BleSensor.switchOn(it, "BT-Proxy") }; return }
        val sc = adapter.bluetoothLeScanner ?: run { status = "BLE-Suche nicht verfügbar"; return }
        scanner = sc
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = onResult(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { onResult(it) } }
            override fun onScanFailed(errorCode: Int) {
                AppLog.add("BT-Proxy: Suche fehlgeschlagen ($errorCode)")
                if (scanCb === this) scanCb = null
                BleSensor.scanFailed(errorCode, "BT-Proxy", app)
            }
        }
        try {
            recordStart()
            sc.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(), cb)
            scanCb = cb
            scanStarted.set(System.currentTimeMillis()); lastResult.set(System.currentTimeMillis())
        } catch (e: Exception) { status = "Suche: ${e.message}"; scanCb = null }
    }

    private fun onResult(r: ScanResult) {
        lastResult.set(System.currentTimeMillis())
        BleSensor.offer(r)  // ab 2.27 (HP-100): Thermostat-Sensor auch aus der Proxy-Suche (eine Suche reicht)
        val t = scanTarget.get() ?: return
        adCount.incrementAndGet()
        if (t.raw) rawAd(r)?.let { t.addRaw(it) } else ad(r)?.let { t.send(MSG_BLE_AD_RESPONSE, it) }
    }

    // ---------------------------------------------------------------- Sitzung

    internal class Session(val socket: Socket) {
        val out = LinkedBlockingQueue<ByteArray>(2000)
        val closed = AtomicBoolean(false)
        @Volatile var raw = false
        /** HA hat Werbepakete abonniert (auch bei ausgeschaltetem Bluetooth-Proxy, dann ohne Suche). */
        @Volatile var bleWanted = false
        @Volatile var statesWanted = false
        @Volatile var lastActivity = System.currentTimeMillis()
        @Volatile var pingSent = 0L
        private var pingTask: ScheduledFuture<*>? = null
        private var flushTask: ScheduledFuture<*>? = null
        private var setupTask: ScheduledFuture<*>? = null
        private var voiceTask: ScheduledFuture<*>? = null
        private val batch = ArrayList<ByteArray>()
        private var dropped = 0L
        private var lastDropLog = 0L

        fun run() {
            executor.execute { writeLoop() }
            pingTask = scheduler.scheduleWithFixedDelay({ ping() }, 30, 30, TimeUnit.SECONDS)
            setupTask = scheduler.schedule({ checkSetup() }, SETUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (closed.get()) { pingTask?.cancel(false); setupTask?.cancel(false) }
            clientAddr = socket.inetAddress?.hostAddress
            if (enabled) status = "verbunden"
            try {
                val inp = socket.getInputStream()
                while (!closed.get() && running) {
                    val (type, payload) = readFrame(inp) ?: break
                    lastActivity = System.currentTimeMillis(); pingSent = 0
                    handle(type, payload)
                }
            } catch (e: IOException) {
                if (!closed.get()) Log.i(TAG, "HA getrennt: ${e.message}")
            } finally {
                close("Ende")
                EspVoice.disconnected(this)
                if (session.compareAndSet(this, null)) {
                    clientAddr = null
                    if (enabled) status = "wartet"
                    // Suche läuft für das nächste Verbinden weiter, endet aber ohne HA nach 2 min
                    scanTarget.compareAndSet(this, null)
                    synchronized(BtProxy) {
                        idleStop?.cancel(false)
                        idleStop = scheduler.schedule({ if (session.get() == null) stopScan() }, IDLE_STOP_MS, TimeUnit.MILLISECONDS)
                    }
                }
            }
        }

        /** Einrichtung nicht abgeschlossen (keine Zustands-Anmeldung): Sitzung schließen. */
        internal fun checkSetup() {
            if (closed.get() || statesWanted) return
            AppLog.add("ESPHome: HA-Einrichtung nach ${SETUP_TIMEOUT_MS / 1000} s nicht abgeschlossen, Verbindung neu")
            close("Einrichtung unvollständig")
        }

        /** Wächter: nach der Einrichtung kein Sprach-Abo von HA – neu verbinden lassen. */
        internal fun checkVoice(waited: Long) {
            if (closed.get() || session.get() !== this) return
            kickVoice("nach ${waited / 1000} s")
        }

        private fun ping() {
            if (closed.get()) return
            val idle = System.currentTimeMillis() - lastActivity
            if (idle > PING_IDLE_MS && pingSent == 0L) { pingSent = System.currentTimeMillis(); send(MSG_PING_REQUEST, ByteArray(0)) }
            if (idle > PING_DEAD_MS) close("Ping-Zeitüberschreitung")
        }

        private fun writeLoop() {
            try {
                val o = socket.getOutputStream()
                while (!closed.get()) {
                    val f = out.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    if (f === SENTINEL) break
                    o.write(f); o.flush()
                }
            } catch (e: Exception) { if (!closed.get()) Log.w(TAG, "Schreibfehler: ${e.message}") }
        }

        private fun handle(type: Int, payload: ByteArray) {
            when (type) {
                MSG_HELLO_REQUEST -> send(MSG_HELLO_RESPONSE, hello())
                MSG_CONNECT_REQUEST -> send(MSG_CONNECT_RESPONSE, ByteArray(0))
                MSG_LIST_ENTITIES_REQUEST -> { send(MSG_LIST_SWITCH, btSwitchInfo()); send(MSG_LIST_ENTITIES_DONE, ByteArray(0)) }
                MSG_DEVICE_INFO_REQUEST -> send(MSG_DEVICE_INFO_RESPONSE, deviceInfo())
                MSG_CAPABILITIES_REQUEST -> send(MSG_CAPABILITIES_RESPONSE, capabilities())
                MSG_WIZARD_REQUEST -> send(MSG_WIZARD_RESPONSE, ByteArrayOutputStream().also { o -> Proto.bytes(o, 1, Proto.zstdRaw(wizardJson())) }.toByteArray())
                MSG_SUBSCRIBE_STATES -> {
                    statesWanted = true; setupTask?.cancel(false); sendSwitchState()
                    // ab 3.4.7b3: Sprach-Abo prüfen (HA abonniert sonst sofort beim Verbinden)
                    if (voice && voiceTask == null) {
                        val wait = voiceSubTimeout(voiceKicks)
                        voiceTask = scheduler.schedule({ checkVoice(wait) }, wait, TimeUnit.MILLISECONDS)
                    }
                }
                MSG_SWITCH_COMMAND -> {
                    val f = Proto.fields(payload)
                    if (f.firstOrNull { it.field == 1 }?.num?.toInt() == KEY_BT_SWITCH) switchFromHa(f.firstOrNull { it.field == 2 }?.bool ?: false)
                }
                MSG_SUBSCRIBE_BLE -> {
                    if (Proto.varintField(payload, 1) and SUBSCRIPTION_RAW.toLong() != 0L) enableRaw()
                    bleWanted = true
                    if (enabled) startScan(this)
                }
                MSG_UNSUBSCRIBE_BLE -> { bleWanted = false; stopScan() }
                MSG_PING_REQUEST -> send(MSG_PING_RESPONSE, ByteArray(0))
                MSG_PING_RESPONSE -> pingSent = 0
                MSG_DISCONNECT_REQUEST -> { send(MSG_DISCONNECT_RESPONSE, ByteArray(0)); close("HA trennt") }
                // ohne ACTIVE_CONNECTIONS fragt HA nicht; sicherheitshalber ablehnen
                MSG_BLUETOOTH_DEVICE_REQUEST -> {
                    val addr = Proto.varintField(payload, 1)
                    send(MSG_BLUETOOTH_DEVICE_CONNECTION_RSP, ByteArrayOutputStream().also { o ->
                        Proto.varint(o, 1, addr); Proto.varint(o, 2, 0); Proto.varint(o, 3, 0); Proto.varint(o, 4, -1L) }.toByteArray())
                }
                MSG_SUBSCRIBE_BT_CONNECTIONS_FREE -> send(MSG_BT_CONNECTIONS_FREE_RESPONSE,
                    ByteArrayOutputStream().also { o -> Proto.varint(o, 1, 0); Proto.varint(o, 2, 0) }.toByteArray())
                else -> if (!EspVoice.handle(this, type, payload)) {}  // Zeit u. a.: nichts zu tun
            }
        }

        fun sendSwitchState() {
            if (!statesWanted) return
            send(MSG_SWITCH_STATE, ByteArrayOutputStream().also { o -> Proto.fixed32(o, 1, KEY_BT_SWITCH); Proto.bool(o, 2, enabled) }.toByteArray())
        }

        private fun enableRaw() {
            raw = true
            if (flushTask == null) flushTask = scheduler.scheduleWithFixedDelay({ flush() }, RAW_FLUSH_MS, RAW_FLUSH_MS, TimeUnit.MILLISECONDS)
        }

        fun addRaw(e: ByteArray) {
            var all: List<ByteArray>? = null
            synchronized(batch) { batch += e; if (batch.size >= RAW_BATCH_MAX) { all = ArrayList(batch); batch.clear() } }
            all?.let { sendBatch(it) }
        }

        private fun flush() {
            if (closed.get()) return
            val all = synchronized(batch) { if (batch.isEmpty()) return; ArrayList(batch).also { batch.clear() } }
            sendBatch(all)
        }

        private fun sendBatch(all: List<ByteArray>) {
            val o = ByteArrayOutputStream()
            for (e in all) Proto.bytes(o, 1, e)
            send(MSG_BLE_RAW_AD_RESPONSE, o.toByteArray())
        }

        fun send(type: Int, payload: ByteArray) {
            if (closed.get()) return
            if (!out.offer(Proto.frame(type, payload))) {
                dropped++
                val now = System.currentTimeMillis()
                if (now - lastDropLog > 10_000) { Log.w(TAG, "Warteschlange voll, $dropped verworfen"); dropped = 0; lastDropLog = now }
            }
        }

        fun close(why: String) {
            if (closed.getAndSet(true)) return
            out.offer(SENTINEL)
            runCatching { socket.close() }
            pingTask?.cancel(false); flushTask?.cancel(false); setupTask?.cancel(false); voiceTask?.cancel(false)
            Log.i(TAG, "Sitzung zu: $why")
        }
    }

    // ab 3.4.2b1 API 1.15: HA fragt die Fähigkeiten (DeviceCapabilitiesRequest) und den Einrichtungs-Assistenten ab
    internal fun hello(): ByteArray = ByteArrayOutputStream().also { o ->
        Proto.varint(o, 1, 1); Proto.varint(o, 2, API_MINOR)
        Proto.string(o, 3, "HA Panel ${BuildConfigLite.VERSION}")
        Proto.string(o, 4, name)
    }.toByteArray()

    /** DeviceInfoResponse (api.proto): name 2, mac 3, esphome_version 4, model 6, legacy_bluetooth_proxy_version 11,
     *  manufacturer 12, friendly_name 13, bluetooth_proxy_feature_flags 15, bluetooth_mac_address 18. */
    internal fun deviceInfo(): ByteArray = ByteArrayOutputStream().also { o ->
        val m = macColon()
        Proto.string(o, 2, name)
        if (m.isNotEmpty()) Proto.string(o, 3, m)
        Proto.string(o, 4, ESPHOME_VERSION)
        // Modell = Gerätename in HA (nicht das Android-Modell wie „Jenna“), 2.14
        Proto.string(o, 6, friendly)
        Proto.varint(o, 11, LEGACY_VERSION.toLong())
        Proto.string(o, 12, "HA Panel")
        Proto.string(o, 13, friendly)
        Proto.varint(o, 15, FEATURES.toLong())
        // ab 3.4.2b1: Sprachfunktionen (voice_assistant_feature_flags 17), nur mit eingeschaltetem Sprachassistenten
        if (voice) Proto.varint(o, 17, EspVoice.FEATURES.toLong())
        if (m.isNotEmpty()) Proto.string(o, 18, m)
    }.toByteArray()

    /** DeviceCapabilitiesResponse: bluetooth_proxy 1 {feature_flags 1, mac_address 2}, voice_assistant 2 {feature_flags 1},
     *  wizard 5 {configured 1}. Bluetooth-Proxy immer als vorhanden (der Schalter in der Karte „Einrichten“ schaltet ihn). */
    internal fun capabilities(): ByteArray = ByteArrayOutputStream().also { o ->
        Proto.message(o, 1) { b -> Proto.varint(b, 1, FEATURES.toLong()); Proto.string(b, 2, macColon()) }
        if (voice) Proto.message(o, 2) { b -> Proto.varint(b, 1, EspVoice.FEATURES.toLong()) }
        Proto.message(o, 5) { b -> Proto.bool(b, 1, true) }
    }.toByteArray()

    /** ListEntitiesSwitchResponse: object_id 1, key 2, name 3, icon 5, entity_category 8 (1 = Konfiguration). */
    internal fun btSwitchInfo(): ByteArray = ByteArrayOutputStream().also { o ->
        Proto.string(o, 1, "bluetooth_proxy")
        Proto.fixed32(o, 2, KEY_BT_SWITCH)
        Proto.string(o, 3, "Bluetooth proxy")
        Proto.string(o, 5, "mdi:bluetooth")
        Proto.varint(o, 8, 1)
    }.toByteArray()

    /** Einrichtungs-Assistent (Version 1): eine Seite mit dem Schalter in der Rolle „ble.enabled“ – damit zeigt HA am
     *  ESPHome-Gerät die Karte „Einrichten“ mit dem Bluetooth-Proxy. */
    internal fun wizardJson(): ByteArray = JSONObject()
        .put("version", 1)
        .put("pages", org.json.JSONArray().put(JSONObject()
            .put("title", "Bluetooth proxy")
            .put("description", "Forward Bluetooth advertisements around the display to Home Assistant.")
            .put("entities", org.json.JSONArray().put(JSONObject()
                .put("key", KEY_BT_SWITCH.toLong() and 0xFFFFFFFFL)
                .put("platform", "switch")
                .put("description", "Bluetooth proxy")
                .put("role", "ble.enabled")))))
        .toString().toByteArray(Charsets.UTF_8)

    /** Nachricht an den verbundenen HA (Sprache); false = keine Verbindung. */
    internal fun sendToHa(type: Int, payload: ByteArray): Boolean {
        val s = session.get() ?: return false
        if (s.closed.get()) return false
        s.send(type, payload); return true
    }

    /** BluetoothLEAdvertisementResponse: address 1, name 2, rssi 3 (sint32), service_uuids 4, service_data 5, manufacturer_data 6, address_type 7. */
    private fun ad(r: ScanResult): ByteArray? = try {
        val rec = r.scanRecord
        ByteArrayOutputStream().also { o ->
            Proto.varint(o, 1, Proto.mac(r.device.address))
            rec?.deviceName?.takeIf { it.isNotEmpty() }?.let { Proto.string(o, 2, it) }
            Proto.zigzag(o, 3, r.rssi)
            if (rec != null) {
                rec.serviceUuids?.forEach { Proto.string(o, 4, it.uuid.toString()) }
                rec.serviceData?.forEach { (u, d) -> Proto.bytes(o, 5, Proto.serviceData(u.uuid.toString(), d)) }
                val mf = rec.manufacturerSpecificData
                if (mf != null) for (i in 0 until mf.size()) Proto.bytes(o, 6, Proto.serviceData("0x%04X".format(mf.keyAt(i)), mf.valueAt(i)))
            }
        }.toByteArray()
    } catch (e: Exception) { null }

    /** BluetoothLERawAdvertisement: address 1, rssi 2 (sint32), address_type 3, data 4 (Werbedaten wie empfangen). */
    private fun rawAd(r: ScanResult): ByteArray? = try {
        val data = r.scanRecord?.bytes
        if (data == null) null else ByteArrayOutputStream().also { o ->
            Proto.varint(o, 1, Proto.mac(r.device.address))
            Proto.zigzag(o, 2, r.rssi)
            Proto.varint(o, 3, 0)
            Proto.bytes(o, 4, Proto.trimAd(data))
        }.toByteArray()
    } catch (e: Exception) { null }

    private fun readFrame(inp: InputStream): Pair<Int, ByteArray>? {
        val b = inp.read()
        if (b == -1) return null
        if (b != 0) throw IOException("Präambel 0x" + Integer.toHexString(b) + " (Verschlüsselung nicht unterstützt)")
        val len = Proto.readVarint(inp)
        if (len < 0 || len > MAX_FRAME) throw IOException("Rahmen zu groß: $len")
        val type = Proto.readVarint(inp)
        val payload = ByteArray(len)
        var off = 0
        while (off < len) { val n = inp.read(payload, off, len - off); if (n == -1) return null; off += n }
        return type to payload
    }
}

/** Protobuf-Grundbausteine für die ESPHome-API (ohne Bibliothek). */
internal object Proto {
    fun frame(type: Int, payload: ByteArray): ByteArray = ByteArrayOutputStream(8 + payload.size).also { f ->
        f.write(0); raw(f, payload.size.toLong()); raw(f, type.toLong()); f.write(payload, 0, payload.size)
    }.toByteArray()

    fun raw(o: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) { o.write(((v and 0x7F) or 0x80).toInt()); v = v ushr 7 }
        o.write(v.toInt())
    }

    fun varint(o: ByteArrayOutputStream, field: Int, value: Long) { raw(o, (field shl 3).toLong()); raw(o, value) }
    fun varint(o: ByteArrayOutputStream, field: Int, value: Int) = varint(o, field, value.toLong())
    fun zigzag(o: ByteArrayOutputStream, field: Int, value: Int) = varint(o, field, ((value shl 1) xor (value shr 31)).toLong() and 0xFFFFFFFFL)
    fun bytes(o: ByteArrayOutputStream, field: Int, data: ByteArray) { raw(o, ((field shl 3) or 2).toLong()); raw(o, data.size.toLong()); o.write(data, 0, data.size) }
    fun string(o: ByteArrayOutputStream, field: Int, s: String) = bytes(o, field, s.toByteArray(Charsets.UTF_8))

    /** fixed32 (Schlüssel der Entitäten, ab 3.4.2b1). */
    fun fixed32(o: ByteArrayOutputStream, field: Int, value: Int) {
        raw(o, ((field shl 3) or 5).toLong())
        for (i in 0 until 4) o.write((value ushr (8 * i)) and 0xFF)
    }
    fun float32(o: ByteArrayOutputStream, field: Int, value: Float) = fixed32(o, field, java.lang.Float.floatToIntBits(value))
    fun bool(o: ByteArrayOutputStream, field: Int, value: Boolean) { if (value) varint(o, field, 1L) }
    fun message(o: ByteArrayOutputStream, field: Int, build: (ByteArrayOutputStream) -> Unit) =
        bytes(o, field, ByteArrayOutputStream().also(build).toByteArray())

    /** Ein Feld einer Protobuf-Nachricht: Varint/fixed in [num], Länge-begrenzt in [data]. */
    class Field(val field: Int, val wire: Int, val num: Long, val data: ByteArray?) {
        val str: String get() = data?.toString(Charsets.UTF_8) ?: ""
        val bool: Boolean get() = num != 0L
        val float: Float get() = java.lang.Float.intBitsToFloat(num.toInt())
    }

    /** Alle Felder einer Nachricht in Reihenfolge (ab 3.4.2b1, Sprache über ESPHome). Kaputte Nachricht: bis dahin gelesene. */
    fun fields(p: ByteArray): List<Field> {
        val out = ArrayList<Field>()
        var pos = 0
        fun rv(): Long { var r = 0L; var sh = 0
            while (true) { if (pos >= p.size) throw IOException("eof"); val b = p[pos++].toInt() and 0xFF
                r = r or ((b and 0x7F).toLong() shl sh); if (b and 0x80 == 0) return r; sh += 7; if (sh >= 64) throw IOException("overflow") } }
        fun fixed(n: Int): Long { if (pos + n > p.size) throw IOException("eof"); var r = 0L
            for (i in 0 until n) r = r or ((p[pos + i].toLong() and 0xFF) shl (8 * i)); pos += n; return r }
        try {
            while (pos < p.size) {
                val tag = rv()
                val f = (tag ushr 3).toInt(); val w = (tag and 7).toInt()
                when (w) {
                    0 -> out += Field(f, w, rv(), null)
                    1 -> out += Field(f, w, fixed(8), null)
                    5 -> out += Field(f, w, fixed(4), null)
                    2 -> { val n = rv().toInt(); if (n < 0 || pos + n > p.size) throw IOException("eof")
                        out += Field(f, w, 0, p.copyOfRange(pos, pos + n)); pos += n }
                    else -> return out
                }
            }
        } catch (_: IOException) {}
        return out
    }

    /**
     * zstd-Rahmen mit einem unkomprimierten Block (RFC 8878, Raw_Block): genügt für den Einrichtungs-Assistenten
     * (DeviceWizardResponse), der „zstd-komprimiertes JSON“ verlangt – ohne zstd-Bibliothek in der App.
     */
    fun zstdRaw(data: ByteArray): ByteArray = ByteArrayOutputStream(data.size + 16).also { o ->
        o.write(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte()))
        o.write(0xA0)  // Frame_Content_Size 4 Byte, Single_Segment, ohne Prüfsumme/Wörterbuch
        for (i in 0 until 4) o.write((data.size ushr (8 * i)) and 0xFF)
        val header = (data.size shl 3) or 1  // Raw_Block (Typ 0), letzter Block
        for (i in 0 until 3) o.write((header ushr (8 * i)) and 0xFF)
        o.write(data, 0, data.size)
    }.toByteArray()

    /** BluetoothServiceData: uuid 1, data 3. */
    fun serviceData(uuid: String, data: ByteArray?): ByteArray = ByteArrayOutputStream().also { o ->
        string(o, 1, uuid); if (data != null && data.isNotEmpty()) bytes(o, 3, data)
    }.toByteArray()

    /** "AA:BB:CC:DD:EE:FF" → 0xAABBCCDDEEFF */
    fun mac(s: String): Long = s.split(":").fold(0L) { a, p -> (a shl 8) or p.toLong(16) }

    /**
     * Werbedaten ohne die Nullauffüllung, die Android an ScanRecord.getBytes() hängt (immer 62 Byte): HA/ESPHome
     * erwartet höchstens 62 Byte, abschneiden am ersten AD-Eintrag der Länge 0.
     */
    fun trimAd(b: ByteArray): ByteArray {
        var i = 0
        while (i < b.size) {
            val len = b[i].toInt() and 0xFF
            if (len == 0) break
            if (i + 1 + len > b.size) break
            i += 1 + len
        }
        return if (i >= b.size) b else b.copyOf(i)
    }

    /** Erstes Varint-Feld mit Nummer want (0 wenn fehlend). */
    fun varintField(p: ByteArray, want: Int): Long {
        var pos = 0
        fun rv(): Long { var r = 0L; var sh = 0
            while (true) { if (pos >= p.size) throw IOException("eof"); val b = p[pos++].toInt() and 0xFF
                r = r or ((b and 0x7F).toLong() shl sh); if (b and 0x80 == 0) return r; sh += 7; if (sh >= 64) throw IOException("overflow") } }
        return try {
            while (pos < p.size) {
                val tag = rv().toInt()
                val f = tag ushr 3; val w = tag and 7
                if (f == want && w == 0) return rv()
                // Länge erst lesen, dann addieren („pos += rv()“ nähme pos vor dem Lesen)
                when (w) { 0 -> rv(); 1 -> pos += 8; 2 -> { val n = rv().toInt(); pos += n }; 5 -> pos += 4; else -> return 0 }
            }
            0
        } catch (e: IOException) { 0 }
    }

    fun readVarint(inp: InputStream): Int {
        var r = 0; var sh = 0
        while (true) {
            val b = inp.read()
            if (b == -1) throw IOException("eof")
            r = r or ((b and 0x7F) shl sh)
            if (b and 0x80 == 0) return r
            sh += 7
            if (sh > 28) throw IOException("overflow")
        }
    }
}
