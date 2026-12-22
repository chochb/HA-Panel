package io.github.chochb.hapanel

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Hardware des Displays (ab 1.57, HP-039/HP-040): Sensoren, Relais, Tasten und Eingang.
 *
 * Nachbau der Zugriffe von ShellyElevate (DeviceModel, DeviceHelper, ButtonHandler, SwInputHandler), ohne root:
 * - Lux und Näherung über Android-Sensoren (`TYPE_LIGHT`, `TYPE_PROXIMITY`), am X2i/XL zusätzlich gpio-Tasten F5/F6.
 *   Ab 2.07: Das XL (Blake) meldet Näherung nur über gpio_keys F5/F6 (der HAL-Näherungssensor ist ein Platzhalter ohne
 *   Werte). Ein Eingabeknoten mit F5/F6 in den Fähigkeiten gilt von Anfang an als Näherungssensor, nicht erst nach dem
 *   ersten Ereignis; sonst meldete die App nach jedem Start keine Näherung und die Integration entfernte die Entität.
 * - Temperatur/Feuchte aus `/sys/devices/platform/sht3x-user/sht3x_access` („Feuchte:Temperatur“ in Rohwerten) mit
 *   Versatz je Modell; den Sensor gibt es nur am X2 (Pegasus).
 * - Relais über sysfs (X2: `leds/red_enable|green_enable`, sonst `strelay/relay1|2`), Invertierung am XL (Blake).
 *   Die Init-Skripte (`ctl.start`) brauchen Systemrechte; ShellyElevate fällt dort selbst auf sysfs zurück.
 * - Tasten und Eingang direkt aus `/dev/input/eventN` (für alle lesbar, Befund 22.11.2026): F1–F4 = Tasten 1–4,
 *   F10 = Ein/Aus-Taste, F11/F12 = Eingang schließt/öffnet (Flanke), KEY_1 = Eingang geschlossen (Pegel).
 *   Ab 22.12. (Int#60): X2 mit Shelly-FW 2.8.7 meldet den Eingang als KEY_BOOKMARKS (156) auf sprd-gpio-keys,
 *   gedrückt = geschlossen, losgelassen = offen (Pegel wie KEY_1).
 *   Druckarten wie ShellyElevate: lang ab 1 s, sonst einfach/doppelt/dreifach nach 400 ms Pause.
 * Zustand an die Integration per device/state „hw“, Druck per device/event (MainActivity).
 *
 * Startwert (ab 1.69, HP-070): Lux und Näherung sind Änderungssensoren; die Treiber (X2 LTR/PB4023, X2i) melden nach
 * dem Anmelden oft erst bei einer Änderung. Ohne Wert nach [FIRST_MS] meldet sich HA Panel einmal neu an (manche
 * HALs liefern dann sofort einen Wert), nach [FALLBACK_MS] gilt der zuletzt gemessene Wert (gemerkt minütlich, sonst 0 lx ab 1.71),
 * Näherung sonst „frei“. Der nächste echte Messwert ersetzt ihn.
 */
object Hardware : SensorEventListener {
    /**
     * Device profile (codename or SKU in Build.MODEL/DEVICE/PRODUCT). Ab 2.32 not only Shelly: [vendor] and [title]
     * for the device name in HA, own relay nodes ([relayFiles], null = Shelly nodes), proximity as raw reflectance
     * ([reflectance]) and a world-readable touchscreen node ([touchNode]) that wakes a display switched off by Android.
     */
    data class Model(val name: String, val sku: String, val tempOffset: Double, val humOffset: Double,
                     val buttons: Int, val inputs: Int, val relays: Int, val invertRelay: Boolean = false,
                     val power: Boolean = false, val invertProximity: Boolean = false,
                     val vendor: String = "Shelly", val title: String = "",
                     val relayFiles: List<List<String>>? = null, val reflectance: Boolean = false,
                     val touchNode: String? = null, val relayExternal: Boolean = false,
                     val learnFar: Boolean = false, val proximity: Boolean = true,
                     val ledFiles: List<String> = emptyList())

    private val MODELS = listOf(
        // ab 3.3.2b8 (Int#46): X1 has no proximity sensor (ShellyElevate lists the Stargate as the only model without one);
        // the Android sensor it still announces only flickers, so it is neither registered nor reported to HA.
        Model("Stargate", "SAWD-0A1XX10EU1", -2.7, 7.0, 0, 1, 1, proximity = false),
        Model("Atlantis", "SAWD-1A1XX10EU1", -1.1, 3.0, 0, 1, 1),
        // ab 3.4b2 (Int#60): the X2 has a single relay; the second node (green_enable) switched the same relay, so HA
        // showed a relay 2 that turned relay 1 on and left its state stale
        Model("Pegasus", "SAWD-2A1XX10EU1", -2.6, 8.0, 0, 1, 1),
        // ab 3.4b1: button LEDs top to bottom = gpio147…150, active-high. The stock boot script (rootcmd.sh, "#add led")
        // exports them as outputs and makes value 0666, so the app writes them without root. Facts from the public
        // hardware research of the Glassworks project (frames/shelly-wall-display-xl, verified live there).
        Model("Blake", "SAWD-3A1XE10EU2", -1.2, 7.0, 4, 1, 2, invertRelay = true, power = true,
            ledFiles = (147..150).map { "/sys/class/gpio/gpio$it/value" }),
        Model("Maverick", "SAWD-4A1XE10US0", 0.0, 0.0, 0, 1, 1, power = true),
        Model("Jenna", "SAWD-5A1XX10EU0", 0.0, 0.0, 0, 1, 2, invertProximity = true),  // X2i ohne Ein/Aus-Taste (HP-082)
        // X1i: touch only, no buttons and no power button (datasheet, device report #16). Relay 2 only with the optional
        // 2-output power base (both relay nodes exist either way; unused relay 2 can be switched off in HA).
        Model("Cally", "SAWD-6A1XX10EU0", 0.0, 0.0, 0, 1, 2),
        Model("Dayna", "SAWD-6A0XX0EU0", 0.0, 0.0, 0, 0, 0, power = true),
        // ab 2.32: Sonoff NSPanel Pro 86 (Gen1, Rockchip PX30, Android 8.1, 480×480). Values from public reports of other
        // projects, not measured here: no buttons, no climate sensor, proximity = reflectance, backlight root-only
        // (Screen: system brightness + timeout), touchscreen event1 readable.
        // ab 2.40: no relays on Gen1 (tester report #15, Sonoff datasheet); only the Pro 86 Gen2 has two. Earlier betas
        // switched GPIO 114/115, which drive nothing on Gen1 – no GPIO is written any more.
        Model("NSPanelPro", "px30_evb", 0.0, 0.0, 0, 0, 0, vendor = "Sonoff", title = "NSPanel Pro 86",
            relayFiles = emptyList(), reflectance = true, touchNode = "/dev/input/event1"),
        // ab 2.40: NSPanel Pro 120 (Gen1, same PX30 board name, 4.7" 750×1334 portrait, no relays). Told apart from the 86
        // by the screen size ([PRO120_MIN_SHORT]); sensors and touch node like the 86 until a hardware report says otherwise.
        Model("NSPanelPro120", "px30_evb", 0.0, 0.0, 0, 0, 0, vendor = "Sonoff", title = "NSPanel Pro 120",
            relayFiles = emptyList(), reflectance = true, touchNode = "/dev/input/event1"),
        // ab 2.43: NSPanel Pro 86 Gen2 (RK3326-S, Android 11, 480×480, 2 relays). Hardware report #15: Build.MODEL
        // „PX30_Android11“, standard proximity sensor (no reflectance), touch event1 (chsc_cap_touch), backlight root-only.
        // ab 2.48b2: relays via the driver st_relay (gpio-114/115 claimed by it, tester report #15): 1 = on, 0 = off.
        // The nodes are root-only after boot; the integration (2.4.1) makes them writable via adb. Until then relayCount()
        // sees them as not writable and reports no relays.
        Model("NSPanelProGen2", "PX30_Android11", 0.0, 0.0, 0, 0, 2, vendor = "Sonoff", title = "NSPanel Pro 86 Gen2",
            relayFiles = listOf(listOf("/sys/class/st_relay/relay1"), listOf("/sys/class/st_relay/relay2")),
            touchNode = "/dev/input/event1", relayExternal = true,
            // ab 3.1b3 (Int#38): proximity always read "near" in HA (values stay below maximumRange) → far level learned
            learnFar = true),
    )

    val model: Model? by lazy {
        // ab 2.38: emulator tests simulate a profile (HwSim, never on real hardware)
        HwSim.profile?.let { p -> return@lazy MODELS.firstOrNull { it.name.equals(p, true) } }
        val f = listOf(Build.MODEL, Build.DEVICE, Build.PRODUCT).map { (it ?: "").trim().lowercase() }
        val m = MODELS.firstOrNull { m -> m.name.lowercase() == f[0] || f.any { it.isNotEmpty() && it == m.sku.lowercase() } }
        // ab 2.40: NSPanel Pro 86 and 120 (Gen1) share the board name px30_evb → screen size decides
        when {
            m?.name == "NSPanelPro" && shortSide() >= PRO120_MIN_SHORT -> MODELS.first { it.name == "NSPanelPro120" }
            // „PX30_Android11“ is a generic Rockchip name: only the 480×480 panel counts as Gen2, larger screens stay generic
            m?.name == "NSPanelProGen2" && shortSide() >= PRO120_MIN_SHORT -> null
            else -> m
        }
    }

    /** Shorter screen side in px (real size, independent of orientation); 120 = 750, 86 = 480. */
    private const val PRO120_MIN_SHORT = 600
    private fun shortSide(): Int = android.content.res.Resources.getSystem().displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }

    /** Model name for HA: profile name for non-Shelly profiles (NSPanel Pro reports a board name), otherwise Android model. */
    val modelId: String get() = model?.takeIf { it.vendor != "Shelly" || HwSim.active }?.name ?: (Build.MODEL ?: "")

    private const val SHT3X = "/sys/devices/platform/sht3x-user/sht3x_access"
    private val RELAY_FILES = listOf(
        listOf("/sys/devices/platform/leds/red_enable", "/sys/class/strelay/relay1"),
        listOf("/sys/devices/platform/leds/green_enable", "/sys/class/strelay/relay2"),
    )

    // Linux-Tastencodes (input-event-codes.h), wie ShellyElevate
    private const val KEY_1 = 2; private const val KEY_BOOKMARKS = 156; private const val KEY_F1 = 59; private const val KEY_F5 = 63; private const val KEY_F6 = 64
    private const val KEY_F10 = 68; private const val KEY_F11 = 87; private const val KEY_F12 = 88
    private const val LONG_MS = 1000L; private const val MULTI_MS = 400L
    private const val FIRST_MS = 2000L; private const val FALLBACK_MS = 6000L
    private const val NEAR_HOLD_MS = 3000L

    /** Zustand geändert (aus beliebigem Thread). */
    @Volatile var onChange: (() -> Unit)? = null
    /** Druck: Quelle (button_1…button_4, power, input_1) und Art (short, double, triple, long). */
    @Volatile var onEvent: ((String, String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var sm: SensorManager? = null
    private var app: Context? = null
    /** echter Messwert seit dem Start (sonst Startwert aus [FALLBACK_MS]) */
    private var luxMeasured = false
    private var nearMeasured = false
    private var started = false
    private val readers = mutableListOf<Thread>()
    @Volatile private var running = false

    @Volatile private var lux: Float = -1f
    private var luxSent: Float = -1f
    private var luxSentAt = 0L
    @Volatile private var near: Boolean? = null
    private var hasLight = false
    private var hasProxSensor = false
    @Volatile private var gpioProximity = false
    @Volatile private var keyNodes = 0
    @Volatile private var temperature: Double? = null
    @Volatile private var humidity: Double? = null
    @Volatile private var inputLevel: Boolean? = null
    /** In HA abgewählte Funktionen (ab 1.93, HP-086): relay_1…, input_1, buttons, lux, proximity, temperature, humidity. */
    @Volatile var off: Set<String> = emptySet()
        private set

    /**
     * ab 3.3.2b7 (#53): Korrektur des eingebauten Temperatursensors in °C (−10 … +10), aus den Bildschirm-
     * einstellungen der Integration (set_screen „temp_offset“, bei jedem Verbinden). Gilt für den Wert an HA, die
     * Anzeige und das Thermostat mit Display-Sensor; gemerkt in Prefs „hw“, gilt auch ohne HA.
     */
    @Volatile var tempOffset: Double = 0.0
        private set

    /** Teil von set_screen (fehlt der Schlüssel: unverändert). */
    fun configure(c: JSONObject) {
        if (!c.has("temp_offset")) return
        val v = c.optDouble("temp_offset", 0.0).let { if (it.isNaN()) 0.0 else Math.round(it.coerceIn(-10.0, 10.0) * 10.0) / 10.0 }
        if (v == tempOffset) return
        tempOffset = v
        prefs()?.edit()?.putFloat("temp_offset", v.toFloat())?.apply()
        AppLog.add("Temperaturkorrektur: $v °C")
        readClimate()
        changed()
        if (LocalThermostat.useDisplaySensor) LocalThermostat.regulate("Temperaturkorrektur")
    }

    /** Abgewählte Funktionen setzen (Auftrag set_features); gemerkt in Prefs „hw“, gilt auch ohne HA. */
    fun setOff(list: Collection<String>) {
        val n = list.toSet()
        if (n == off) return
        off = n
        prefs()?.edit()?.putStringSet("off", n)?.apply()
        AppLog.add("Funktionen aus: ${if (n.isEmpty()) "keine" else n.sorted().joinToString()}")
        changed()
    }

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        val s = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sm = s
        s?.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { hasLight = s.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        if (model?.proximity != false) s?.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { hasProxSensor = s.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        tempOffset = prefs()?.getFloat("temp_offset", 0f)?.toDouble()?.let { Math.round(it * 10.0) / 10.0 } ?: 0.0
        readClimate()
        startInput()
        startBattery(ctx.applicationContext)
        off = prefs()?.getStringSet("off", null)?.toSet() ?: emptySet()
        prefs()?.getInt("prox_delta", -1)?.takeIf { it > 0 }?.let { reflect.delta = it }
        startTouchWake()
        MotionCam.init(ctx)
        // ab 1.89 (HP-082): der Eingang meldet nur Flanken; Startwert = zuletzt gemerkter Pegel, sonst offen
        if (keyNodes > 0 && (model?.inputs ?: 0) > 0 && inputLevel == null) inputLevel = prefs()?.getBoolean("input", false) ?: false
        AppLog.add("Hardware: Modell ${model?.name ?: "unbekannt (${Build.MODEL})"}, Lux ${hasLight}, Naeherung ${hasProxSensor}/gpio ${gpioProximity}, " +
            "Klima ${temperature != null}, Relais ${relayCount()}, Eingabeknoten $keyNodes")
        main.postDelayed(reRegister, FIRST_MS)
        main.postDelayed(fallback, FALLBACK_MS)
    }

    private fun prefs() = app?.getSharedPreferences("hw", Context.MODE_PRIVATE)

    // --- Akku (ab 2.30b7, GitHub #8): Tablets melden Ladestand und Laden; Shelly-Displays (bekanntes Modell) nie ---
    @Volatile var batteryLevel: Int? = null; private set
    @Volatile var charging: Boolean? = null; private set
    private var batReceiver: android.content.BroadcastReceiver? = null

    private fun startBattery(ctx: Context) {
        if (model != null) return
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: android.content.Intent?) { i?.let { onBattery(it) } }
        }
        batReceiver = r
        // sticky: liefert den aktuellen Stand sofort
        val first = try { ctx.registerReceiver(r, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null }
        first?.let { onBattery(it) }
        if (first != null) ChargeCtl.probeAsync { changed() }   // ab 2.47b2 (HP-117): Laden selbst schalten?
    }

    private fun onBattery(i: android.content.Intent) {
        val bm = android.os.BatteryManager.EXTRA_PRESENT
        if (!i.getBooleanExtra(bm, false)) { if (batteryLevel != null) { batteryLevel = null; charging = null; changed() }; return }
        val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
        if (level < 0) return
        val pct = (level * 100 + scale / 2) / scale
        val status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        val chg = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL
        // ab 2.47b2: Schutz – Laden gestoppt und Akku fast leer (z. B. HA weg) → Laden selbst wieder an
        if (ChargeCtl.wanted == false && pct <= ChargeCtl.FLOOR) Thread({ ChargeCtl.set(true); changed() }, "ChargeCtl").start()
        if (pct == batteryLevel && chg == charging) return
        val first = batteryLevel == null
        batteryLevel = pct; charging = chg
        if (first) AppLog.add("Akku: $pct %, lädt $chg")
        changed()
    }

    /** HP-070: noch kein Lux-Wert → Lichtsensor einmal ab- und wieder anmelden. */
    private val reRegister = Runnable {
        val s = sm ?: return@Runnable
        if (!started || !hasLight || luxMeasured) return@Runnable
        s.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
            try { s.unregisterListener(this, it) } catch (_: Exception) {}
            hasLight = s.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        AppLog.add("Hardware: kein Lux-Wert nach ${FIRST_MS / 1000} s, Lichtsensor neu angemeldet")
    }

    /** HP-070: weiter ohne Messwert → letzter gemerkter Wert (Lux) bzw. „frei“ (Näherung). */
    private val fallback = Runnable {
        if (!started) return@Runnable
        val p = prefs()
        var any = false
        if (hasLight && !luxMeasured && lux < 0) {
            // ab 1.71: ohne gemerkten Wert 0 lx – ein Lichtsensor, der nie meldet, steht im Dunkeln (konstant 0)
            val last = p?.getFloat("lux", -1f) ?: -1f
            lux = if (last >= 0) last else 0f; any = true
            AppLog.add("Hardware: kein Lux-Messwert seit Start, ${if (last >= 0) "letzter Wert $last lx" else "kein gemerkter Wert, 0 lx"}")
        }
        if ((hasProxSensor || gpioProximity) && !nearMeasured && near == null) {
            near = p?.takeIf { it.contains("near") }?.getBoolean("near", false) ?: false
            any = true
            AppLog.add("Hardware: kein Näherungs-Messwert seit Start, Startwert ${if (near == true) "nah" else "frei"}")
        }
        if (any) changed()
    }

    /** Messwerte merken (minütlich), damit nach einem Neustart ein Startwert da ist. */
    private fun remember() {
        val e = prefs()?.edit() ?: return
        if (luxMeasured && lux >= 0) e.putFloat("lux", lux)
        if (nearMeasured) near?.let { e.putBoolean("near", it) }
        e.apply()
    }

    fun stop() {
        if (!started) return
        started = false
        main.removeCallbacks(reRegister); main.removeCallbacks(fallback); main.removeCallbacks(releaseNear)
        remember()
        try { sm?.unregisterListener(this) } catch (_: Exception) {}
        batReceiver?.let { r -> try { app?.unregisterReceiver(r) } catch (_: Exception) {} }; batReceiver = null
        running = false
        readers.forEach { it.interrupt() }
        readers.clear()
    }

    // --- Sensoren (HP-039) ---

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_LIGHT -> {
                val first = !luxMeasured
                luxMeasured = true
                lux = e.values[0].coerceAtLeast(0f)
                SensorRing.add("lux", lux)  // ab 3.1b7: Rohwerte für die Diagnose
                if (first) { AppLog.add("Hardware: erster Lux-Wert $lux"); changed(); return }
                // melden ab 10 % bzw. 5 lx Abweichung, höchstens alle 5 s (sonst minütlich mit den Messwerten)
                val now = SystemClock.elapsedRealtime()
                val diff = Math.abs(lux - luxSent)
                if (luxSent < 0 || (now - luxSentAt >= 5000 && diff >= 5f && diff >= luxSent * 0.1f)) changed()
            }
            Sensor.TYPE_PROXIMITY -> {
                val v = e.values[0]
                proximityRaw = v; proximityRange = e.sensor.maximumRange
                SensorRing.add("proximity", v)  // ab 3.1b7: Rohwerte für die Diagnose
                if (sonoffProximity) binary.feed(v)?.let { n ->
                    // ab 3.1b5 (Int#38): 0/1 presence is the state itself, at once in both directions (no hold)
                    val was = near == true
                    nearMeasured = true; main.removeCallbacks(releaseNear)
                    if (n && !was) nearSince = SystemClock.elapsedRealtime()
                    setNearNow(n)
                    if (n && !was) Screen.onNear()
                    return
                }
                if (reflectance) { reflectNear(v); return }
                val was = near == true
                val n = when {
                    model?.invertProximity == true -> v > 0f
                    model?.learnFar == true -> farLevel.feed(v, e.sensor.maximumRange)
                    else -> v < e.sensor.maximumRange
                }
                nearMeasured = true
                setNear(n)
                if (sonoffProximity && n && !was) Screen.onNear()   // ab 3.1b5: Screen leaves Sonoff panels to Hardware
            }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Android light sensor present (ab 2.37b1: otherwise the camera's brightness estimate feeds Screen). */
    val hasLightSensor: Boolean get() = hasLight

    /**
     * ab 3.1b3 (Int#38): "near" is held at least [NEAR_HOLD_MS], so that a short pulse (hand wave, reflectance
     * sensors) reaches HA – the report is sent 300 ms after a change and would otherwise already read "free".
     */
    @Volatile private var nearSince = 0L
    private val releaseNear = Runnable { setNearNow(false) }

    private fun setNear(n: Boolean) {
        main.removeCallbacks(releaseNear)
        val now = SystemClock.elapsedRealtime()
        if (n) { if (near != true) nearSince = now; setNearNow(true); return }
        val left = NEAR_HOLD_MS - (now - nearSince)
        if (near == true && left > 0) main.postDelayed(releaseNear, left) else setNearNow(false)
    }

    private fun setNearNow(n: Boolean) { if (near != n) { near = n; changed() } }

    // --- Reflectance proximity (ab 2.32, NSPanel Pro) ---

    /** Proximity sensor reports reflectance; Screen then leaves waking to Hardware. */
    val reflectance: Boolean get() = model?.reflectance == true
    /** ab 3.1b5 (Int#38): Sonoff NSPanel Pro – proximity evaluated (and the screen woken) only here, see [BinaryPresence]. */
    val sonoffProximity: Boolean get() = model?.vendor == "Sonoff"
    private val binary = BinaryPresence()
    /** Threshold only for a real reflectance sensor (not while the sensor reports 0/1). */
    private val usesThreshold: Boolean get() = reflectance && binary.analog
    private val reflect = Reflectance()
    /** ab 3.1b3 (Int#38): last raw value and range of the Android proximity sensor, as attributes in HA. */
    @Volatile var proximityRaw: Float = -1f; private set
    @Volatile private var proximityRange: Float = -1f
    private val farLevel = FarLevel()

    /** Threshold above the resting level (5–500), from HA (set_proximity), kept in prefs „hw“. */
    fun setProximityDelta(d: Int) {
        val v = d.coerceIn(Reflectance.MIN_DELTA, Reflectance.MAX_DELTA)
        if (v == reflect.delta) return
        reflect.delta = v
        prefs()?.edit()?.putInt("prox_delta", v)?.apply()
        AppLog.add("Naeherung: Schwelle $v")
        changed()
    }

    private fun reflectNear(v: Float) {
        val was = reflect.near   // ab 3.1b3: raw state, [near] is held (NEAR_HOLD_MS)
        val n = reflect.feed(v, SystemClock.elapsedRealtime())
        nearMeasured = true
        setNear(n)
        if (n && was != true) Screen.onNear()
    }

    /** ab 2.07: Näherung über gpio (XL/X2i) weckt den Bildschirm; Android-Sensoren hört Screen selbst ab. */
    private fun gpioNear(n: Boolean) {
        gpioProximity = true; nearMeasured = true; setNear(n)
        if (n) Screen.onNear()
    }

    /** Temperatur/Feuchte (sht3x) wie ShellyElevate: T = raw·175/65535 − 45 + Versatz, F = raw·100/65535 + Versatz. */
    private fun readClimate() {
        if (HwSim.active) {
            if (model?.name == "Pegasus") HwSim.climate()?.let { (t, h) -> temperature = Math.round((t + tempOffset) * 10.0) / 10.0; humidity = h }
            return
        }
        try {
            val f = File(SHT3X)
            if (!f.exists()) return
            val p = f.readText().trim().split(":")
            if (p.size < 2) return
            val m = model
            val t = p[1].trim().toDouble() * 175.0 / 65535.0 - 45.0 + (m?.tempOffset ?: 0.0) + tempOffset
            val h = p[0].trim().toDouble() * 100.0 / 65535.0 + (m?.humOffset ?: 0.0)
            temperature = Math.round(t * 10.0) / 10.0
            humidity = Math.round(h.coerceIn(0.0, 100.0)).toDouble()
        } catch (_: Exception) {}
    }

    /** Minütlich (Messwerte): Klima und Relais neu lesen. */
    fun poll() { readClimate(); remember() }

    // --- Relais (HP-040) ---

    private val relayFiles: List<List<String>> get() =
        if (HwSim.active) (0 until (model?.relays ?: 0)).map { listOfNotNull(HwSim.relayPath(it)) } else model?.relayFiles ?: RELAY_FILES

    private fun relayFile(i: Int): File? {
        val files = relayFiles
        val max = model?.relays ?: files.size
        if (i < 0 || i >= max || i >= files.size) return null
        return files[i].map { File(it) }.firstOrNull { it.exists() }
    }

    /**
     * ab 2.48b5 (#15): [Model.relayExternal] – the integration switches the relays as root via adb (Gen2 nodes are
     * root-only); the app only reads them, so a readable node counts. Otherwise a relay needs a writable node.
     */
    fun relayCount(): Int = (0 until relayFiles.size).count {
        relayFile(it)?.let { f -> f.canWrite() || (model?.relayExternal == true && !HwSim.active && f.canRead()) } == true
    }

    /** ab 3.3.9b2 (Int#60): candidate relay nodes of this model for the hardware report – exists, r/w and raw value. */
    fun relayNodes(): org.json.JSONArray = org.json.JSONArray(relayFiles.mapIndexed { i, paths ->
        org.json.JSONObject().put("relay", i + 1).put("nodes", org.json.JSONArray(paths.map { p ->
            val f = File(p)
            val v = if (f.exists() && f.canRead()) runCatching { f.readText().trim().take(32) }.getOrNull() else null
            org.json.JSONObject().put("node", shortNode(p)).put("exists", f.exists()).put("r", f.canRead()).put("w", f.canWrite())
                .put("v", v ?: org.json.JSONObject.NULL)
        }))
    })

    /** Last two path parts (leds/red_enable, strelay/relay1): full sysfs paths are long enough to be taken for a key
     *  and redacted in the integration's diagnostics. */
    private fun shortNode(path: String): String = path.split('/').filter { it.isNotEmpty() }.takeLast(2).joinToString("/")

    fun relay(i: Int): Boolean? = relayFile(i)?.let { f ->
        try { f.readText().contains("1") xor (model?.invertRelay == true && !HwSim.active) } catch (_: Exception) { null }
    }

    fun setRelay(i: Int, on: Boolean): Boolean {
        if ("relay_${i + 1}" in off) { AppLog.add("Relais ${i + 1} abgewählt"); return false }
        if (LocalThermostat.ownsRelay(i)) { AppLog.add("Relais ${i + 1} gehört dem Thermostat"); return false }
        return writeRelay(i, on)
    }

    /** Relais fürs Thermostat (ab 1.93, HP-083): ohne Prüfung auf Abwahl/Besitz; nur bei Änderung schreiben. */
    fun setRelayInternal(i: Int, on: Boolean): Boolean = if (relay(i) == on) true else writeRelay(i, on)

    // --- Tasten-LEDs (ab 3.4b1, XL) ---

    private fun ledFile(i: Int): File? {
        val files = model?.ledFiles ?: return null
        if (i < 0 || i >= files.size) return null
        val f = File(if (HwSim.active) HwSim.ledPath(i) ?: return null else files[i])
        return f.takeIf { it.exists() }
    }

    /** Number of button LEDs the app can switch (writable node), 0 without. */
    fun ledCount(): Int = (0 until (model?.ledFiles?.size ?: 0)).count { ledFile(it)?.canWrite() == true }

    fun led(i: Int): Boolean? = ledFile(i)?.let { f -> try { f.readText().trim() == "1" } catch (_: Exception) { null } }

    fun setLed(i: Int, on: Boolean): Boolean {
        val f = ledFile(i) ?: return false
        return try {
            f.writeText(if (on) "1" else "0")
            AppLog.add("Tasten-LED ${i + 1} ${if (on) "ein" else "aus"}")
            changed(); true
        } catch (e: Exception) { AppLog.add("Tasten-LED ${i + 1}: ${e.message}"); false }
    }

    /** Temperatur/Feuchte des eingebauten Sensors (X2), null ohne Sensor. */
    fun displayTemperature(): Double? = temperature
    fun displayHumidity(): Double? = humidity
    fun notifyChanged() = changed()

    private fun writeRelay(i: Int, on: Boolean): Boolean {
        val f = relayFile(i) ?: return false
        return try {
            f.writeText(if (on xor (model?.invertRelay == true && !HwSim.active)) "1" else "0")
            AppLog.add("Relais ${i + 1} ${if (on) "ein" else "aus"}")
            // ab 3.3.9b2 (Int#60): read back – on some firmware (X2 2.8.7?) the node accepts the write but the relay
            // does not follow; without this the log only showed "Relais 1 ein" while the state stayed off.
            val now = relay(i)
            if (now != on) AppLog.add("Relais ${i + 1}: geschrieben ${if (on) "ein" else "aus"}, gelesen ${when (now) { true -> "ein"; false -> "aus"; else -> "unlesbar" }} (${shortNode(f.path)})")
            changed(); true
        } catch (e: Exception) { AppLog.add("Relais ${i + 1}: ${e.message}"); false }
    }

    // --- Tasten und Eingang (HP-040) ---

    /** Eingabeknoten mit Tasten und ohne Achsen (kein Touchscreen, kein Sensor), über sysfs erkannt. */
    private fun inputNodes(): List<String> {
        val dir = File("/sys/class/input")
        return (dir.list() ?: emptyArray()).filter { it.startsWith("event") }.sorted().filter { n ->
            val caps = File(dir, "$n/device/capabilities")
            val key = try { File(caps, "key").readText().trim() } catch (_: Exception) { "0" }
            val abs = try { File(caps, "abs").readText().trim() } catch (_: Exception) { "0" }
            key.replace(" ", "").trimStart('0').isNotEmpty() && abs.replace(" ", "").trimStart('0').isEmpty()
        }.map { "/dev/input/$it" }.filter { File(it).canRead() }
    }

    /** Eingabeknoten mit gpio-Näherung (F5 = nah, F6 = frei), über sysfs erkannt. */
    private fun gpioProximityNode(): Boolean {
        val dir = File("/sys/class/input")
        return (dir.list() ?: emptyArray()).filter { it.startsWith("event") }.any { n ->
            val key = try { File(dir, "$n/device/capabilities/key").readText() } catch (_: Exception) { "" }
            KeyMask.has(key, KEY_F5) && KeyMask.has(key, KEY_F6) && File("/dev/input/$n").canRead()
        }
    }

    private fun startInput() {
        // ab 2.38: emulator simulation – buttons/input come from HwSim commands instead of /dev/input
        if (HwSim.active) { keyNodes = if (buttonIds.isNotEmpty()) 1 else 0; return }
        val nodes = try { inputNodes() } catch (_: Exception) { emptyList() }
        keyNodes = nodes.size
        if (model?.proximity != false && (try { gpioProximityNode() } catch (_: Exception) { false })) gpioProximity = true
        if (nodes.isEmpty()) return
        running = true
        // struct input_event: timeval (2× long) + u16 type + u16 code + s32 value
        val size = if (android.os.Process.is64Bit()) 24 else 16
        for (path in nodes) {
            val t = Thread({
                try {
                    DataInputStream(FileInputStream(path)).use { inp ->
                        val buf = ByteArray(size)
                        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                        while (running) {
                            inp.readFully(buf)
                            val type = bb.getShort(size - 8).toInt() and 0xffff
                            val code = bb.getShort(size - 6).toInt() and 0xffff
                            val value = bb.getInt(size - 4)
                            if (type == 1) main.post { onKey(code, value) }   // EV_KEY
                        }
                    }
                } catch (e: Exception) {
                    if (running) AppLog.add("Eingabe $path beendet: ${e.message}")
                }
            }, "hw-input").apply { isDaemon = true; start() }
            readers.add(t)
        }
    }

    /**
     * ab 2.32: wake from a display switched off by Android (NSPanel Pro): the touchscreen node is readable, so any
     * touch event while Android is not interactive wakes the screen (Screen.onRawTouch). Events while the display is
     * on are ignored here; the view handles those.
     */
    private fun startTouchWake() {
        val path = model?.touchNode ?: return
        if (!File(path).canRead()) { AppLog.add("Hardware: Touch-Knoten $path nicht lesbar"); return }
        running = true
        val size = if (android.os.Process.is64Bit()) 24 else 16
        val t = Thread({
            try {
                DataInputStream(FileInputStream(path)).use { inp ->
                    val buf = ByteArray(size)
                    var last = 0L
                    while (running) {
                        inp.readFully(buf)
                        val now = SystemClock.elapsedRealtime()
                        if (now - last < 1000) continue
                        last = now
                        main.post { Screen.onRawTouch() }
                    }
                }
            } catch (e: Exception) {
                if (running) AppLog.add("Touch $path beendet: ${e.message}")
            }
        }, "hw-touch").apply { isDaemon = true; start() }
        readers.add(t)
    }

    private val buttonIds: List<String> get() {
        val m = model ?: return emptyList()
        return (1..m.buttons).map { "button_$it" } + (if (m.power) listOf("power") else emptyList()) +
            (1..m.inputs).map { "input_$it" }
    }

    /** Auf dem Hauptthread: value 1 = gedrückt, 0 = losgelassen, 2 = Wiederholung. */
    private fun onKey(code: Int, value: Int) {
        val m = model
        when {
            code in KEY_F1 until KEY_F1 + 4 -> { val n = code - KEY_F1 + 1; if (m == null || n <= m.buttons) edge("button_$n", value) }
            code == KEY_F10 -> if (m?.power != false) edge("power", value)
            code == KEY_F11 && value == 1 -> setInput(true)
            code == KEY_F12 && value == 1 -> setInput(false)
            code == KEY_1 && value != 2 -> setInput(value == 1)
            code == KEY_BOOKMARKS && value != 2 -> if ((m?.inputs ?: 0) > 0) setInput(value == 1)
            code == KEY_F5 && value == 1 -> if (m?.proximity != false) gpioNear(true)
            code == KEY_F6 && value == 1 -> if (m?.proximity != false) gpioNear(false)
        }
    }

    /** HwSim (emulator only): a complete press of [src] (button_1…, power, input_1) of the given type. */
    fun simPress(src: String, type: String) {
        if (!HwSim.active || src !in buttonIds) { AppLog.add("HwSim: Taste $src gibt es im Profil nicht"); return }
        main.post { fire(src, type) }
    }

    /** HwSim (emulator only): input level closed/open (with edge event like the real input). */
    fun simInput(closed: Boolean) { if (HwSim.active) main.post { setInput(closed) } }

    private fun setInput(closed: Boolean) {
        if (model?.inputs == 0) return
        if (inputLevel == closed) return
        inputLevel = closed
        prefs()?.edit()?.putBoolean("input", closed)?.apply()
        changed()
        edge("input_1", if (closed) 1 else 0)
    }

    private class Press { var downAt = 0L; var clicks = 0; var down = false; var timer: Runnable? = null }
    private val presses = HashMap<String, Press>()

    private fun edge(src: String, value: Int) {
        if (value == 2) return
        val p = presses.getOrPut(src) { Press() }
        val now = SystemClock.elapsedRealtime()
        if (value == 1) {
            if (p.down) return
            p.down = true; p.downAt = now
            p.timer?.let { main.removeCallbacks(it) }
            return
        }
        if (!p.down) return
        p.down = false
        if (now - p.downAt >= LONG_MS) { p.clicks = 0; fire(src, "long"); return }
        p.clicks++
        val r = Runnable {
            val type = when (p.clicks) { 1 -> "short"; 2 -> "double"; else -> "triple" }
            p.clicks = 0; p.timer = null
            fire(src, type)
        }
        p.timer = r
        main.postDelayed(r, MULTI_MS)
    }

    private fun fire(src: String, type: String) {
        if ((if (src.startsWith("input_")) src else "buttons") in off) return
        AppLog.add("Taste $src: $type")
        onEvent?.invoke(src, type)
    }

    // --- Meldungen an die Integration ---

    private fun changed() { onChange?.invoke() }

    /** Funktionen, die die App auf diesem Display bereitstellen kann (für Stats.hardware „provides“). */
    fun provides(): List<String> = listOfNotNull(
        if (hasLight) "lux" else null,
        if (hasProxSensor || gpioProximity) "proximity" else null,
        if (temperature != null) "temperature" else null,
        if (humidity != null) "humidity" else null,
        if (relayCount() > 0) "relay" else null,
        if (batteryLevel != null) "battery" else null,
        if (MotionCam.hasCamera) "camera" else null,   // ab 2.37b1: camera as motion sensor (opt-in)
        if (keyNodes > 0 && buttonIds.isNotEmpty()) "input" else null,
    )

    /** Ausstattung für die Integration (Anzahl Relais, Tasten/Eingänge als Ereignisquellen). */
    fun info(): JSONObject = JSONObject().put("model", model?.name ?: "").put("relays", relayCount())
        .put("leds", ledCount())   // ab 3.4b1: button LEDs (XL)
        .put("buttons", JSONArray(if (keyNodes > 0) buttonIds else emptyList<String>()))
        .put("vendor", model?.vendor ?: "").put("title", model?.title ?: "")
        .put("camera", MotionCam.hasCamera)
        .put("charge_ctl", ChargeCtl.can)   // ab 2.47b2 (HP-117)
        .apply { if (usesThreshold && (hasProxSensor || gpioProximity)) put("proximity_delta", reflect.delta) }

    /** Aktueller Zustand („hw“ in device/state). */
    fun state(): JSONObject {
        val o = JSONObject()
        val off = off
        if (lux >= 0 && "lux" !in off) { o.put("lux", Math.round(lux * 10) / 10.0); luxSent = lux; luxSentAt = SystemClock.elapsedRealtime() }
        if ("proximity" !in off) near?.let { o.put("proximity", it) }
        if ("temperature" !in off) temperature?.let { o.put("temperature", it) }
        if ("humidity" !in off) humidity?.let { o.put("humidity", it) }
        val n = relayCount()
        if (n > 0) o.put("relays", JSONArray((0 until n).map { if ("relay_${it + 1}" in off) JSONObject.NULL else relay(it) ?: JSONObject.NULL }))
        val nl = ledCount()
        if (nl > 0) o.put("leds", JSONArray((0 until nl).map { led(it) ?: JSONObject.NULL }))
        if ((model?.inputs ?: 0) > 0) o.put("inputs", JSONArray(listOf(if ("input_1" in off) JSONObject.NULL else inputLevel ?: JSONObject.NULL)))
        LocalThermostat.state()?.let { o.put("thermo", it) }
        batteryLevel?.let { o.put("battery", it); o.put("charging", charging == true) }
        if (ChargeCtl.can) { o.put("charge_ctl", true); ChargeCtl.wanted?.let { o.put("charge_on", it) } }
        MotionCam.state(o)
        if (usesThreshold && "proximity" !in off) { o.put("proximity_delta", reflect.delta); reflect.baseline.takeIf { !it.isNaN() }?.let { o.put("proximity_base", Math.round(it).toInt()) } }
        if (hasProxSensor && "proximity" !in off && proximityRaw >= 0f) {
            o.put("proximity_raw", proximityRaw.toDouble()).put("proximity_range", proximityRange.toDouble())
            if (model?.learnFar == true && binary.analog) farLevel.far.takeIf { !it.isNaN() }?.let { o.put("proximity_far", it.toDouble()) }
        }
        return o
    }
}
