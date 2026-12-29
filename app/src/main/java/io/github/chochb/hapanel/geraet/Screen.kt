package io.github.chochb.hapanel

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.WindowManager
import org.json.JSONObject
import java.io.File

/**
 * Bildschirmschoner (Funktion „screen“):
 * - aus = Hintergrundbeleuchtung 0 über die sysfs-Datei (X2: für Apps beschreibbar); Android bleibt wach (KEEP_SCREEN_ON)
 * - an = gemerkte Helligkeit zurückschreiben
 * - nach [delay] s ohne Berührung aus; Aufwecken durch Berührung (erste Geste wird verschluckt) und bei Annäherung
 *   (Android-Näherungssensor), danach [keepAwake] s wach.
 * Ab 2.28 (Bildschirmlogik neu): Zustände Aus < Schoner < Dashboard. Wecken (Berührung, Annäherung, Mitteilung) hebt
 * nur an und startet die Wartezeiten neu ([wake]); keep_awake entfällt. HA steuert mit „on“ (Licht Bildschirm) und
 * „saver“ (Schalter Bildschirmschoner, hält den Schoner: [saverHold]). Automatische Helligkeit unabhängig von [enabled].
 * Aus, bis die Integration es einschaltet (Einstellung gemerkt).
 * Ab 1.59: Ist die sysfs-Datei vorhanden, aber nicht beschreibbar (X2i: 0644 system), steuert HA Panel die Helligkeit
 * über das eigene Fenster (screenBrightness); „aus“ = minimale Helligkeit plus schwarze Abdeckung über der Ansicht.
 *
 * Automatische Helligkeit (Übernahme „brightness“, nur zusammen mit „screen“): Android-Lichtsensor, linear von
 * [minBrightness] bei ≤ [luxDark] bis 255 bei ≥ [luxBright]; 3 s Wartezeit gegen Flackern,
 * Änderung erst ab 3 Stufen, 1 s Übergang. Eckwerte einstellbar, weil der X2-Sensor hinter dem Glas nur wenig misst.
 * Eine Helligkeit von Hand (Licht „Bildschirm“) schaltet die Automatik aus.
 */
object Screen : SensorEventListener {
    /** App-eigene Dichte vor dem Aufbau der Activity anwenden (aus attachBaseContext). */
    fun overrideDensity(base: Context): android.content.res.Configuration? {
        val d = base.getSharedPreferences("screen", Context.MODE_PRIVATE).getInt("density", 0)
        if (d !in 80..640) return null
        return android.content.res.Configuration().apply { densityDpi = d }
    }

    private val FILES = arrayOf(
        "/sys/devices/platform/leds-mt65xx/leds/lcd-backlight/brightness",
        "/sys/devices/platform/sprd_backlight/backlight/sprd_backlight/brightness",
        "/sys/devices/platform/backlight/backlight/backlight/brightness",
        // ab 2.32: Rockchip (NSPanel Pro); root-only there → system brightness and timeout like the X2i
        "/sys/class/backlight/backlight/brightness",
    )
    private val handler = Handler(Looper.getMainLooper())
    private var act: Activity? = null
    private val file: File? by lazy { FILES.map { File(it) }.firstOrNull { it.exists() && it.canWrite() } }
    /** ab 1.59: Backlight vorhanden, aber für Apps gesperrt → Helligkeit über das Fenster */
    private val windowMode: Boolean by lazy { file == null && (FILES.any { File(it).exists() } || HwSim.screen || generic) }
    /**
     * ab 3.2.1b4 (#21): Android-Tablet ohne Geräteprofil und ohne Backlight-Datei. Helligkeit über das Fenster (bzw.
     * Systemhelligkeit mit WRITE_SETTINGS), „aus“ = Display wirklich aus per lockNow, sobald die App Geräteadministrator
     * ist (Freigabe per Android-Dialog in den Einstellungen, [requestAdmin]); ohne Freigabe schwarze Abdeckung.
     */
    val generic: Boolean by lazy { file == null && FILES.none { File(it).exists() } && !HwSim.screen && Hardware.model == null }
    private var cover: android.view.View? = null
    /** ab 1.60: Display per System-Timeout abschalten (X2i) */
    private const val OFF_TIMEOUT = 1000
    /** ab 1.62: Zeitpunkt von „aus“; ACTION_SCREEN_ON kurz danach ignorieren (kommt am X2i direkt nach dem Abschalten) */
    private var offAt = 0L

    var enabled = false; private set
    var delay = 15; private set
    var wakeProximity = true; private set
    /**
     * ab 2.27 (HP-098): Verhalten bei Annäherung: „none“ nichts, „wake“ nur wecken (Schoner bleibt), „saver“ wecken und
     * Bildschirmschoner beenden. [wakeProximity] bleibt für ältere Integrationen (false = none).
     */
    var proximityAction = "saver"; private set
    val PROXIMITY_ACTIONS = listOf("none", "wake", "saver")
    /**
     * ab 2.28 (Bildschirmlogik neu): Ziel beim Wecken – „none“ nichts, „saver“ Schoner (ein laufender bleibt), „on“ Dashboard.
     * Wecken hebt nur an (Aus < Schoner < Dashboard) und startet die Wartezeiten neu. Ersetzt [proximityAction]
     * (wake → saver, saver → on) und keep_awake.
     */
    val TARGETS = listOf("none", "saver", "on")
    var proximityTarget = "on"; private set
    /** Ziel bei Mitteilungen; wichtige wecken immer nach „on“, unwichtige (low/min) nie (Notifications) */
    var notifTarget = "on"; private set
    /** Schoner von HA eingeschaltet: kein automatisches Aus, nach Berührung kehrt er zurück; endet mit HA-Befehl oder „aus“ */
    var saverHold = false; private set
    /** Auslöser des letzten Zustandswechsels (touch, proximity, notification, ha, timer, app) */
    var cause = "app"; private set
    private fun oldToTarget(a: String) = when (a) { "none" -> "none"; "wake" -> "saver"; else -> "on" }
    private fun targetToOld(t: String) = when (t) { "none" -> "none"; "saver" -> "wake"; else -> "saver" }
    private fun causeOf(why: String?) = when (why) {
        "Berührung" -> "touch"; "Annäherung" -> "proximity"; "Mitteilung" -> "notification"; "Integration", "Befehl" -> "ha"
        "Wartezeit", "Bildschirmschoner" -> "timer"; "Musik" -> "media"; else -> "app"
    }
    var wakeTouch = true; private set
    var keepAwake = 10; private set
    /** ab 2.02 (HP-090): beim Einschalten des Bildschirms zur Startseite (Schalter der Integration ab 0.51.0) */
    var homeOnWake = false; private set
    /** ab 2.54b10: Tippton (kurzer Klick bei Tippen auf Bedienelemente; Displays haben keinen Vibrationsmotor). */
    var touchSound = false; private set
    /** ab 3.4.6b3 (HP-157): größere Tippfläche um kleine Elemente – "off" | "normal" | "large" (Integration: `tap_assist`). Siehe [TapAssist]. */
    var tapAssist = "normal"; private set
    /** ab 3.2b6 (Int#40): card_mod-Animationen und animierte Bilder (an; Integration: „animations“). Siehe [CardAnims]. */
    var animations = true; private set
    // ab 3.3.6b6 (HP-150): runder Zurück-Knopf auf Unterseiten ohne Kopfzeile (Integration: `sub_back`)
    var subBack = true; private set
    /** ab 3.3.6b6 (HP-150): Abweichungen je Unterseite – "<dashboard>/<pfad oder nummer>" bzw. "~temp" → an/aus (Integration: `sub_back_views`) */
    var subBackViews = JSONObject(); private set
    /** Zurück-Knopf für diese Seite: Unterseite (path) bzw. vorübergehend gezeigtes Dashboard (path null). */
    fun subBackFor(dashboard: String, path: String?): Boolean {
        val k = if (path != null) "$dashboard/$path" else "~temp"
        return if (subBackViews.has(k)) subBackViews.optBoolean(k, subBack) else subBack
    }
    /** ab 3.0b3: Lautstärke des Tipptons in % (relativ zur Medienlautstärke). */
    var touchVolume = 80; private set
    /** ab 2.47: Kartenstil des Displays „standard“ oder „m3“ (Badges als m3-badge, Mehr-Infos als M3-Blatt); Integration ab 2.4.0. */
    /** ab 3.3.6b9 (HP-151): Aussehen der Pop-ups (PopupStyle), ersetzt den Kartenstil Standard/M3 */
    var popup = JSONObject(); private set
    var onSubBack: (() -> Unit)? = null
    /** ab 2.03: Seite dafür ("" = Startseite, sonst Pfad oder Nummer der Ansicht) */
    var homeView = ""; private set
    /** ab 2.35b7: sub pages built ahead while idle; -1 = automatic (by device memory). */
    var prebuildPages = -1; private set
    /**
     * ab 3.4.4 (Int#67/#69): Webinhalte. iframe-Karte: "off" | "local" (HA, /local, LAN) | "all";
     * webCards: unbekannte custom:-Karten im HA-Frontend (WebView) zeigen – nur auf starker Hardware ([WebSupport]).
     */
    var webIframe = "local"; private set
    var webCards = false; private set
    /** Webinhalte umgestellt: Seiten neu bauen. */
    var onWeb: (() -> Unit)? = null
    /** Seite für [homeOnWake] setzen: ab 2.04 schon nach [HOME_AFTER_MS] aus, damit sie beim Einschalten bereits steht. */
    var onWake: (() -> Unit)? = null
    private const val HOME_AFTER_MS = 10_000L
    val WEB_IFRAME = setOf("off", "local", "all")
    private val homeLater = Runnable { if (!on && homeOnWake) onWake?.invoke() }
    /** ab 2.30b5: auch hinter dem Schoner zur Startseite – seit dem Schoner geht der Bildschirm oft gar nicht mehr aus
     *  (Automatisch ausschalten aus), dann kam die Startseite nie */
    // Inhalt „Dashboard-Seite“: die Seite zeigt der Schoner selbst; Startseite erst beim Beenden (Saver.hide)
    private val homeBehindSaver = Runnable { if (saverShown && homeOnWake) { homedBehindSaver = true; if (!saverIsPage) onWake?.invoke() } }
    private var saverIsPage = false
    /** ab 3.4.6b6 (#90): Dashboard-Schoner mit „Erstes Tippen schaltet“ – die Berührung geht an die (nur gedimmte) Seite. */
    private var saverTapThrough = false
    /** Schoner endet durch ein durchgereichtes Tippen: Seite nicht wechseln (das Tippen gilt der gezeigten Seite). */
    var saverKeepPage = false
    /** Startseite wurde hinter dem Schoner gesetzt: beim Beenden nicht zur vorigen Seite zurück */
    var homedBehindSaver = false; private set
    /** Helligkeit für „an“ (0–255), beim ersten Start aus der Datei übernommen. */
    var brightness = 200; private set
    var on = true; private set
    var autoBrightness = false; private set
    var minBrightness = 48; private set
    var luxDark = 1f; private set
    var luxBright = 15f; private set
    var lux = -1f; private set
    /** zuletzt geschriebener Wert (0 = aus) */
    private var current = -1
    private var pending = -1
    private var anim: android.animation.ValueAnimator? = null
    private val applyAuto = Runnable { val t = pending; pending = -1; fadeTo(t) }
    /** Anzeigedichte nur für HA Panel (dpi, 0 = Systemwert); Änderung → Activity neu aufbauen. */
    var density = 0; private set
    var onDensity: (() -> Unit)? = null
    /** ab 2.35b8: number of pre-built pages changed (MainActivity rebuilds/trims at once). */
    var onPrebuild: (() -> Unit)? = null
    const val PREBUILD_MAX = 16
    /** Rückmeldung an die Integration (Zustand geändert). */
    var onChange: (() -> Unit)? = null
    /** ab 2.50b1: Abschalten braucht adb (goToSleep nicht erlaubt), siehe [displayPower]; in [stateJson] als sleep_adb. */
    @Volatile private var sleepViaAdb = false
    /** ab 2.50b3: zuletzt per Timeout abgeschaltet (nicht goToSleep/lockNow) – nur dann gilt der 5-s-Schutz in [screenTurnedOn]. */
    private var offViaTimeout = false

    private var swallow = false
    private val sleepLater = Runnable { if (enabled && !(saverShown && saverHold) && presenceFloor == "none") setOn(false, "Bildschirmschoner") }

    /**
     * ab 2.47 (HP-118): solange jemand da ist, bleibt der Bildschirm mindestens hier: "saver" = nicht aus (höchstens
     * Schoner), "on" = weder Schoner noch aus. "none" = Zeitablauf wie eingestellt. Setzt Presence.
     */
    var presenceFloor = "none"
        set(v) { if (field == v) return; field = v; rearm() }

    // --- ab 2.16 (HP-043): Bildschirmschoner als eigener Zustand zwischen An und Aus (Ansicht: Saver) ---
    /** Schoner nach [saverAfter] s ohne Berührung; „Bildschirm aus“ ([enabled]) folgt [delay] s nach seinem Beginn. */
    var saverEnabled = false; private set
    var saverAfter = 60; private set
    /** Helligkeit im Schoner in % (0 = unverändert) */
    var saverDim = 0; private set
    var saverShown = false; private set
    /** MainActivity: Ansicht zeigen (true) bzw. entfernen (false) */
    var onSaver: ((Boolean) -> Unit)? = null
    private var saverSwallow = false
    /** ab 2.22: Tippen im Schoner auf Wetter/Wiedergabe öffnet die Details (MainActivity) */
    var saverTarget: ((Float, Float) -> String?)? = null
    var onSaverTap: ((String) -> Unit)? = null
    /** ab 2.47 (HP-116): Tippen auf dieses Ziel lässt den Schoner stehen (Live-Badge, „Schoner bleibt“) */
    var saverTapKeeps: ((String?) -> Boolean)? = null
    private var saverKeep = false
    private var saverTapId: String? = null
    /** ab 2.54b5 (HP-115): Gesten im Schoner – Berührung ohne Ziel beendet ihn erst, wenn sie keine belegte Geste ist */
    var saverGesture: ((String) -> Boolean)? = null
    var saverGesturesOn: (() -> Boolean)? = null
    var saverDoubleOn: (() -> Boolean)? = null
    /** ab 3.4.8a1: Gesten mit mehreren Fingern im Schoner belegt? */
    var saverMultiOn: (() -> Boolean)? = null
    private var saverGest = false
    private var saverGestOn = false
    private var saverDownId: String? = null
    /** ab 2.54b6: seitliches Wischen auf einem Ziel im Schoner (Live-Aktivität wegwischen); true = erledigt */
    var onSaverSwipe: ((String, Float) -> Boolean)? = null
    /** ab 2.54b8: Ziel folgt beim Wischen dem Finger (dx), end = losgelassen ohne Wegwischen → zurückgleiten */
    var onSaverDrag: ((String, Float, Boolean) -> Unit)? = null
    /** ab 3.0b7: Berührung auf diesem Ziel geht unverändert an die Ansicht (aufgeklappte Live-Aktivität: Wischen/Tasten wie im Dashboard) */
    var saverPassThrough: ((String?) -> Boolean)? = null
    /** ab 3.0b7: Berührung im Durchreichen beendet (Schoner-Zeit neu, Aktivität länger stehen lassen) */
    var onSaverPassEnd: (() -> Unit)? = null
    private var saverPass = false
    private var saverMulti = false
    private var saverFingers = 1
    private var lastSaverTap = 0L
    private var lastSaverTapX = 0f
    private var lastSaverTapY = 0f
    private val saverSingle = Runnable { if (saverShown) hideSaver("Berührung") }
    private val saverLater = Runnable { if ((saverEnabled || saverHold) && on && !saverShown && presenceFloor != "on") showSaver("Wartezeit") }

    fun configureSaver(c: JSONObject) {
        saverEnabled = c.optBoolean("enabled")
        saverAfter = c.optInt("after", 60).coerceIn(5, 3600)
        saverDim = c.optInt("dim", 0).coerceIn(0, 100)
        saverIsPage = c.optString("content") == "dashboard"
        saverTapThrough = saverIsPage && c.optBoolean("tap_through")
        if (!saverEnabled) saverHold = false
        if (!saverEnabled && saverShown) hideSaver("ausgeschaltet") else rearm()
        sensors(proximityTarget != "none", autoBrightness)
        if (saverShown && on) fadeTo(level())
        onChange?.invoke()
    }

    /** Schoner zeigen (Wartezeit oder Auftrag „Bildschirmzustand: Bildschirmschoner“); weckt bei Bedarf. */
    fun showSaver(why: String) {
        if (saverShown) { if (!on) setOn(true, why) else rearm(); return }
        // ab 2.29 (HP-107): Schoner vor dem Einschalten zeigen, sonst blitzt kurz das Dashboard auf
        saverShown = true
        cause = causeOf(why)
        AppLog.add("Bildschirmschoner an ($why)")
        Trace.add("saver", "on", Trace.causeOf(why), why)
        onSaver?.invoke(true)
        handler.removeCallbacks(homeBehindSaver); homedBehindSaver = false
        if (homeOnWake) handler.postDelayed(homeBehindSaver, HOME_AFTER_MS)
        // Licht erst an, wenn die Schoner-Ansicht gezeichnet ist (onSaver läuft über handler.post)
        if (!on) handler.postDelayed({ if (saverShown && !on) setOn(true, why) }, SAVER_FIRST_MS) else fadeTo(level())
        rearm()
        CardAnims.refresh()  // ab 3.2b6 (Int#40): Animationen hinter dem Schoner anhalten
        onChange?.invoke()
    }

    fun hideSaver(why: String) {
        if (!saverShown) return
        saverShown = false
        handler.removeCallbacks(homeBehindSaver)
        cause = causeOf(why)
        AppLog.add("Bildschirmschoner aus ($why)")
        Trace.add("saver", "off", Trace.causeOf(why), why)
        onSaver?.invoke(false)
        fadeTo(level())
        rearm()
        CardAnims.refresh()  // ab 3.2b6 (Int#40)
        onChange?.invoke()
    }

    val available get() = file != null || windowMode

    fun attach(a: Activity) {
        act = a
        val p = a.getSharedPreferences("screen", Context.MODE_PRIVATE)
        enabled = p.getBoolean("enabled", false); delay = p.getInt("delay", 15)
        wakeProximity = p.getBoolean("wake_proximity", true); wakeTouch = p.getBoolean("wake_touch", true)
        proximityAction = p.getString("prox_action", null) ?: if (wakeProximity) "saver" else "none"
        proximityTarget = p.getString("prox_target", null)?.takeIf { it in TARGETS } ?: oldToTarget(proximityAction)
        notifTarget = p.getString("notif_target", null)?.takeIf { it in TARGETS } ?: "on"
        keepAwake = p.getInt("keep_awake", 10); homeOnWake = p.getBoolean("home_on_wake", false); touchSound = p.getBoolean("touch_sound", false); animations = p.getBoolean("animations", true); subBack = p.getBoolean("sub_back", true); subBackViews = runCatching { JSONObject(p.getString("sub_back_views", null) ?: "{}") }.getOrDefault(JSONObject()); touchVolume = p.getInt("touch_volume", 80); homeView = p.getString("home_view", "") ?: ""; popup = runCatching { JSONObject(p.getString("popup", null) ?: "{}") }.getOrDefault(JSONObject()); prebuildPages = p.getInt("prebuild_pages", -1); webIframe = p.getString("web_iframe", "local") ?: "local"; webCards = p.getBoolean("web_cards", false)
        tapAssist = p.getString("tap_assist", "normal")?.takeIf { it in TapAssist.LEVELS } ?: "normal"
        autoBrightness = p.getBoolean("auto_brightness", false); minBrightness = p.getInt("min_brightness", 48)
        luxDark = p.getFloat("lux_dark", 1f); luxBright = p.getFloat("lux_bright", 15f)
        density = p.getInt("density", 0)
        val now = read()
        current = now ?: -1
        brightness = p.getInt("brightness", now?.takeIf { it > 0 } ?: 200)
        // tatsächlicher Stand (Bildschirm kann bereits abgeschaltet sein)
        if (now != null) on = now > 0
        apply()
        // ab 1.59: Fenster-Helligkeit gilt nur für dieses Fenster → nach jedem Aufbau neu setzen
        if (windowMode) { if (on) restoreTimeout(a); write(if (on) level() else 0) }
        // ab 2.50b3 (#15): nach lockNow über der Sperre zeigen – schon beim Aufbau, nicht erst beim Abschalten
        if (AdminReceiver.active(a) && android.os.Build.VERSION.SDK_INT >= 27) a.setShowWhenLocked(true)
    }

    /** ab 3.2.1b4 (#21): Freigabe „Bildschirm sperren“ per Android-Dialog (Tablets, ohne adb). */
    fun requestAdmin(a: Activity, explanation: String) {
        runCatching {
            a.startActivity(android.content.Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, AdminReceiver.component(a))
                .putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation))
        }.onFailure { AppLog.add("Display-Aus freigeben: ${it.message}") }
    }

    /** ab 3.2.1b4 (#21): Freigabe wieder abgeben (geht nur durch die App selbst). */
    fun dropAdmin(a: Activity) {
        runCatching { (a.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager).removeActiveAdmin(AdminReceiver.component(a)) }
            .onFailure { AppLog.add("Display-Aus abgeben: ${it.message}") }
    }

    /** ab 3.2.1b4 (#21): ausgenommen von der Akku-Optimierung (Verbindung bleibt bei Display aus). */
    fun batteryUnrestricted(c: Context): Boolean = android.os.Build.VERSION.SDK_INT < 23 ||
        (c.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(c.packageName)

    @android.annotation.SuppressLint("BatteryLife")
    fun requestBatteryUnrestricted(a: Activity) {
        if (android.os.Build.VERSION.SDK_INT < 23) return
        runCatching {
            a.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${a.packageName}")))
        }.recoverCatching { a.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            .onFailure { AppLog.add("Akku-Optimierung: ${it.message}") }
    }

    /** ab 2.50b3: nach lockNow eine einfache Sperre (ohne PIN) wegnehmen, damit die App direkt vorn ist. */
    private fun dismissKeyguard() {
        val a = act ?: return
        if (android.os.Build.VERSION.SDK_INT < 26 || !AdminReceiver.active(a)) return
        val km = a.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (km.isKeyguardLocked && !km.isKeyguardSecure) runCatching { km.requestDismissKeyguard(a, null) }
    }

    fun detach() { handler.removeCallbacks(sleepLater); handler.removeCallbacks(saverLater); handler.removeCallbacks(applyAuto); anim?.cancel(); sensors(false); cover = null; act = null }

    private fun read(): Int? = runCatching { file?.readText()?.trim()?.toInt() }.getOrNull()
    private fun write(v: Int) {
        if (v.coerceIn(0, 255) != current) AppLog.debug("Helligkeit $current → ${v.coerceIn(0, 255)}")
        current = v.coerceIn(0, 255)
        if (file == null) { if (windowMode) { writeWindow(current); displayPower(current > 0) }; return }
        runCatching { file?.writeText(current.toString()) }.onFailure { AppLog.add("Helligkeit nicht schreibbar: ${it.message}") }
    }

    /**
     * X2i-Helligkeit (ab 1.62, wie im früheren Eigenbau, Wiki „X2i: Helligkeit und Sleep“): Systemhelligkeit
     * (Settings.System.SCREEN_BRIGHTNESS, WRITE_SETTINGS) statt Fenster-Override – den ignoriert das X2i.
     * 0 = schwarze Abdeckung, das Abschalten macht [displayPower].
     */
    private fun writeWindow(v: Int) {
        val a = act ?: return
        val sysWrite = android.provider.Settings.System.canWrite(a)
        if (v > 0 && sysWrite) runCatching {
            val cr = a.contentResolver
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, v)
        }.onFailure { AppLog.add("Helligkeit (System): ${it.message}") }
        a.runOnUiThread {
            val lp = a.window.attributes
            // ab 3.2.1b4 (#21): Tablet ohne WRITE_SETTINGS → Helligkeit nur für dieses Fenster
            val want = if (generic && !sysWrite && v > 0) v / 255f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            if (lp.screenBrightness != want) {
                lp.screenBrightness = want
                a.window.attributes = lp
            }
            val root = a.window.decorView as? android.view.ViewGroup ?: return@runOnUiThread
            if (v <= 0) {
                if (cover == null) cover = android.view.View(a).apply { setBackgroundColor(android.graphics.Color.BLACK); isClickable = false; isFocusable = false }
                if (cover?.parent == null) root.addView(cover, android.view.ViewGroup.LayoutParams(-1, -1))
            } else cover?.let { root.removeView(it) }
        }
    }

    /** PowerManager.goToSleep/wakeUp per Reflection (versteckte API, wirkt am X2i laut Eigenbau trotz DEVICE_POWER „nicht gewährt“). */
    private fun powerCall(pm: android.os.PowerManager, name: String): Boolean = runCatching {
        pm.javaClass.getMethod(name, java.lang.Long.TYPE).invoke(pm, android.os.SystemClock.uptimeMillis()); true
    }.getOrElse { AppLog.add("$name: ${(it.cause ?: it).javaClass.simpleName} ${(it.cause ?: it).message}"); false }

    /** ab 1.60 (X2i): Display wirklich ab-/einschalten über System-Timeout bzw. Wecksperre. */
    private fun displayPower(wantOn: Boolean) {
        val a = act ?: return
        val p = a.getSharedPreferences("screen", Context.MODE_PRIVATE)
        val cr = a.contentResolver
        val canWrite = android.provider.Settings.System.canWrite(a)
        if (!wantOn) {
            a.runOnUiThread { a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            // ab 1.62: zuerst goToSleep (Backlight wirklich 0); Rückfall: Timeout + „wach beim Laden“ (1.60/1.61)
            val pm = a.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            offViaTimeout = false
            // goToSleep braucht DEVICE_POWER – auf normalen Tablets nie vorhanden (#21), dort gleich lockNow
            if (!generic && powerCall(pm, "goToSleep")) { AppLog.add("Bildschirm aus: goToSleep"); sleepViaAdb = false; return }
            // ab 2.50b2 (#15): Geräteadministrator (force-lock, per adb vergeben) schaltet sofort ab, ohne Umweg über adb
            if (AdminReceiver.active(a) && runCatching {
                    a.runOnUiThread { if (android.os.Build.VERSION.SDK_INT >= 27) a.setShowWhenLocked(true) }
                    (a.getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager).lockNow(); true
                }.getOrElse { AppLog.add("lockNow: ${it.message}"); false }) { AppLog.add("Bildschirm aus: lockNow"); sleepViaAdb = false; return }
            // ab 2.50b1 (#15): ohne goToSleep zählt Androids Timeout (mind. 10 s) ab der letzten Berührung – nach „aus“ per
            // Touch blieb das Bild so lange schwarz mit Licht an. Die Integration schickt dann per adb KEYCODE_SLEEP.
            // ab 3.2.1b4 (#21): Tablet ohne Freigabe – nur schwarze Abdeckung, System-Timeout bleibt unangetastet
            if (generic) { AppLog.add("Bildschirm aus: Abdeckung (Display-Aus nicht freigegeben)"); return }
            sleepViaAdb = true
            offViaTimeout = true
            if (!canWrite) { AppLog.add("Bildschirm aus: WRITE_SETTINGS fehlt"); return }
            runCatching {
                val cur = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, 60000)
                if (cur != OFF_TIMEOUT && !p.contains("sys_timeout")) p.edit().putInt("sys_timeout", cur).apply()
                android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, OFF_TIMEOUT)
            }.onFailure { AppLog.add("Bildschirm aus: ${it.message}") }
            // ab 1.61: Shelly setzt „wach beim Laden“ (7) → Timeout wirkt erst mit 0 (WRITE_SECURE_SETTINGS)
            runCatching {
                val stay = android.provider.Settings.Global.getInt(cr, android.provider.Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0)
                if (stay != 0) {
                    if (!p.contains("sys_stay_on")) p.edit().putInt("sys_stay_on", stay).apply()
                    android.provider.Settings.Global.putInt(cr, android.provider.Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0)
                }
            }.onFailure { AppLog.add("Bildschirm aus (wach beim Laden): ${it.message}") }
        } else {
            sleepViaAdb = false
            restoreTimeout(a)
            a.runOnUiThread { if (enabled) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            val pm = a.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            handler.postDelayed({ dismissKeyguard() }, 300)   // ab 2.50b3: nach lockNow keine Sperre zeigen
            if (!pm.isInteractive && !generic && powerCall(pm, "wakeUp")) return
            if (!pm.isInteractive) runCatching {
                @Suppress("DEPRECATION")
                pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    android.os.PowerManager.ON_AFTER_RELEASE, "hapanel:wecken").acquire(3000)
            }.onFailure { AppLog.add("Wecken: ${it.message}") }
        }
    }

    private fun restoreTimeout(a: Activity) {
        val p = a.getSharedPreferences("screen", Context.MODE_PRIVATE)
        if (p.contains("sys_stay_on")) runCatching {
            android.provider.Settings.Global.putInt(a.contentResolver, android.provider.Settings.Global.STAY_ON_WHILE_PLUGGED_IN, p.getInt("sys_stay_on", 7))
            p.edit().remove("sys_stay_on").apply()
        }.onFailure { AppLog.add("Wach beim Laden zurück: ${it.message}") }
        if (!p.contains("sys_timeout")) return
        runCatching {
            android.provider.Settings.System.putInt(a.contentResolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, p.getInt("sys_timeout", 60000))
            p.edit().remove("sys_timeout").apply()
        }.onFailure { AppLog.add("Timeout zurück: ${it.message}") }
    }

    /** Aus MainActivity (ACTION_SCREEN_ON): Display wurde von außen eingeschaltet → Zustand „an“. */
    fun screenTurnedOn() {
        dismissKeyguard()
        if (!windowMode || on) return
        // ab 2.50b3 (#15): der 5-s-Schutz gilt nur fürs Abschalten per Timeout (X2i meldet dort gleich danach SCREEN_ON).
        // Nach goToSleep/lockNow ist das Display wirklich aus – SCREEN_ON heißt: Berührung/Näherung hat es geweckt.
        if (offViaTimeout && android.os.SystemClock.elapsedRealtime() - offAt < 5000) {
            AppLog.add("Bildschirm an kurz nach aus: ignoriert")
            // Absicherung: ist es nach Ablauf des Schutzes wirklich an, App auch auf „an“ (sonst schwarz bei Licht an)
            handler.postDelayed({ if (!on && interactive()) setOn(true, "von außen") }, 5000)
            return
        }
        setOn(true, "von außen")
    }

    private fun interactive(): Boolean = (act?.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive == true

    private fun save() {
        act?.getSharedPreferences("screen", Context.MODE_PRIVATE)?.edit()
            ?.putBoolean("enabled", enabled)?.putInt("delay", delay)?.putBoolean("wake_proximity", wakeProximity)
            ?.putString("prox_action", proximityAction)?.putString("prox_target", proximityTarget)?.putString("notif_target", notifTarget)?.putBoolean("wake_touch", wakeTouch)?.putInt("keep_awake", keepAwake)?.putBoolean("home_on_wake", homeOnWake)?.putBoolean("touch_sound", touchSound)?.putBoolean("animations", animations)?.putBoolean("sub_back", subBack)?.putString("sub_back_views", subBackViews.toString())?.putInt("touch_volume", touchVolume)?.putString("home_view", homeView)?.putString("popup", popup.toString())?.putInt("prebuild_pages", prebuildPages)?.putString("web_iframe", webIframe)?.putBoolean("web_cards", webCards)?.putString("tap_assist", tapAssist)?.putInt("brightness", brightness)
            ?.putBoolean("auto_brightness", autoBrightness)?.putInt("min_brightness", minBrightness)
            ?.putFloat("lux_dark", luxDark)?.putFloat("lux_bright", luxBright)?.putInt("density", density)?.apply()
    }

    /** Einstellungen aus der Integration (Teilmenge genügt). */
    fun configure(c: JSONObject) {
        val wasEnabled = enabled
        if (c.has("enabled")) enabled = c.optBoolean("enabled")
        if (c.has("delay")) delay = c.optInt("delay").coerceIn(5, 3600)
        if (c.has("wake_proximity")) {
            wakeProximity = c.optBoolean("wake_proximity")
            if (!c.has("proximity_action")) proximityAction = if (!wakeProximity) "none" else if (proximityAction == "none") "saver" else proximityAction
        }
        if (c.has("proximity_action")) c.optString("proximity_action").takeIf { it in PROXIMITY_ACTIONS }?.let { proximityAction = it; wakeProximity = it != "none" }
        // ab 2.28: neues Ziel; ältere Integrationen schicken nur proximity_action/wake_proximity
        if (c.has("proximity_target")) c.optString("proximity_target").takeIf { it in TARGETS }?.let { proximityTarget = it; proximityAction = targetToOld(it); wakeProximity = it != "none" }
        else if (c.has("proximity_action") || c.has("wake_proximity")) proximityTarget = if (!wakeProximity) "none" else oldToTarget(proximityAction)
        if (c.has("notif_target")) c.optString("notif_target").takeIf { it in TARGETS }?.let { notifTarget = it }
        if (c.has("wake_touch")) wakeTouch = c.optBoolean("wake_touch")
        if (c.has("keep_awake")) keepAwake = c.optInt("keep_awake").coerceIn(0, 600)
        if (c.has("home_on_wake")) homeOnWake = c.optBoolean("home_on_wake")
        if (c.has("touch_sound")) touchSound = c.optBoolean("touch_sound")
        c.optString("tap_assist", "").takeIf { it in TapAssist.LEVELS }?.let { tapAssist = it }
        if (c.has("animations")) animations = c.optBoolean("animations", true)
        if (c.has("sub_back")) c.optBoolean("sub_back", true).let { if (it != subBack) { subBack = it; onSubBack?.invoke() } }
        c.optJSONObject("sub_back_views")?.let { if (it.toString() != subBackViews.toString()) { subBackViews = it; onSubBack?.invoke() } }
        if (c.has("touch_volume")) touchVolume = c.optInt("touch_volume").coerceIn(5, 100)
        if (c.has("home_view")) homeView = c.optString("home_view")
        c.optJSONObject("popup")?.let { popup = it }
        if (c.has("prebuild_pages")) c.optInt("prebuild_pages", -1).coerceIn(-1, PREBUILD_MAX).let { if (it != prebuildPages) { prebuildPages = it; onPrebuild?.invoke() } }
        c.optString("web_iframe", "").takeIf { it in WEB_IFRAME && it != webIframe }?.let { webIframe = it; onWeb?.invoke() }
        if (c.has("web_cards")) c.optBoolean("web_cards", false).let { if (it != webCards) { webCards = it; onWeb?.invoke() } }
        if (c.has("brightness")) brightness = c.optInt("brightness").coerceIn(1, 255)
        if (c.has("auto_brightness")) autoBrightness = c.optBoolean("auto_brightness")
        if (c.has("min_brightness")) minBrightness = c.optInt("min_brightness").coerceIn(1, 255)
        if (c.has("lux_dark")) luxDark = c.optDouble("lux_dark").toFloat().coerceAtLeast(0f)
        if (c.has("lux_bright")) luxBright = c.optDouble("lux_bright").toFloat().coerceAtLeast(luxDark + 1f)
        var densityChanged = false
        if (c.has("density")) {
            val d = c.optInt("density").let { if (it in 80..640) it else 0 }
            if (d != density) { density = d; densityChanged = true }
        }
        save(); apply(wasEnabled && !enabled)
        if (densityChanged) { AppLog.add("Anzeigedichte: ${if (density > 0) "$density dpi" else "System"}"); onDensity?.invoke() }
        // ab 2.28: „on“ = Display (Licht): aus → Bildschirm aus (beendet Halten); an aus „aus“ → Dashboard, ein laufender
        // Schoner bleibt (z. B. Helligkeit setzen). „saver“ = Schalter Bildschirmschoner: an zeigt und hält, aus → Dashboard.
        if (c.has("on")) { if (c.optBoolean("on")) { if (!on) setOn(true, "Integration") else rearm() } else setOn(false, "Integration") }
        if (c.has("saver")) {
            if (c.optBoolean("saver")) { saverHold = true; showSaver("Integration") }
            else { saverHold = false; hideSaver("Integration") }
        }
        // ab 1.63: Helligkeit auch dann übernehmen, wenn „on“ mitkommt (Licht „Bildschirm“ sendet immer on=true)
        if (on && (c.has("brightness") || c.has("auto_brightness") || c.has("min_brightness") || c.has("lux_dark") || c.has("lux_bright"))) fadeTo(level())
        CardAnims.refresh()  // ab 3.2b6 (Int#40)
        onChange?.invoke()
    }

    /**
     * ab 1.82: Ohne Bildschirmschoner nur beim Abschalten des Schoners (bzw. beim Start) einschalten, nicht bei jeder
     * Konfiguration: sonst weckte jedes Neuverbinden und jede Ruhezustand-Taste das Display (kurzes An/Aus nachts).
     */
    private fun apply(forceOn: Boolean = true) {
        val a = act ?: return
        if (enabled && (on || !windowMode)) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors(proximityTarget != "none", autoBrightness)
        if (forceOn && !enabled && !on) setOn(true, "Bildschirmschoner aus")
        rearm()
    }

    private fun rearm(extra: Int = 0) {
        handler.removeCallbacks(sleepLater); handler.removeCallbacks(saverLater)
        if (!on) return
        // ab 2.16: erst der Schoner, „aus“ erst ab seinem Beginn; ab 2.28: gehaltener Schoner geht nicht aus
        if ((saverEnabled || saverHold) && !saverShown) { handler.postDelayed(saverLater, maxOf(saverAfter, extra) * 1000L); return }
        if (enabled && !(saverShown && saverHold)) handler.postDelayed(sleepLater, (maxOf(delay, extra)) * 1000L)
    }

    /**
     * ab 3.1b7 (Debug-Strategie Stufe 2): im Modus „ausführlich“ alle 5 s die Backlight-Datei lesen und fremde
     * Änderungen protokollieren (XL 11.12.: Shelly Stargate änderte die Helligkeit im Hintergrund, ohne Spur im Log).
     */
    private val foreignWatch = object : Runnable {
        override fun run() {
            if (!AppLog.verbose) return
            read()?.let { v -> if (v != current) AppLog.debug("Helligkeit fremd geändert: Datei $v, App $current") }
            handler.postDelayed(this, 5_000)
        }
    }

    fun onVerbose(on: Boolean) {
        handler.removeCallbacks(foreignWatch)
        if (on && file != null) handler.postDelayed(foreignWatch, 5_000)
    }

    fun setOn(v: Boolean, why: String? = null) {
        if (!available) return
        if (v == on) { if (v) rearm(); return }
        on = v
        cause = causeOf(why)
        if (!v) { offAt = android.os.SystemClock.elapsedRealtime(); saverHold = false }
        if (!v && saverShown) { saverShown = false; onSaver?.invoke(false); Trace.add("saver", "off", Trace.causeOf(why), why) }
        anim?.cancel(); handler.removeCallbacks(applyAuto)
        write(if (v) level() else 0)
        AppLog.add((if (v) "Bildschirm an" else "Bildschirm aus") + (why?.let { " ($it)" } ?: ""))
        Trace.add("screen", if (v) "on" else "off", Trace.causeOf(why), why)
        if (v) rearm() else { handler.removeCallbacks(sleepLater); handler.removeCallbacks(saverLater) }
        // ab 2.04: nach 10 s aus schon umschalten (beim Einschalten kein sichtbarer Sprung); kürzer aus = Seite bleibt
        handler.removeCallbacks(homeLater)
        if (!v && homeOnWake) handler.postDelayed(homeLater, HOME_AFTER_MS)
        Presence.onScreen(v, why)
        CardAnims.refresh()  // ab 3.2b6 (Int#40): bei Bildschirm aus anhalten
        onChange?.invoke()
    }

    private const val SAVER_FIRST_MS = 150L
    private const val DOUBLE_MS = 300L
    const val TOUCH_PASS = 0
    const val TOUCH_SWALLOW = 1
    const val TOUCH_CANCEL = 2
    private var wakeX = 0f
    private var wakeY = 0f
    private var wakeMoved = false

    /**
     * Aus MainActivity.dispatchTouchEvent. Ab 1.73: Die Geste, die den Bildschirm weckt, geht weiter an die Ansicht,
     * damit z. B. Wischen gleich wirkt. Nur ein Tippen ohne Bewegung wird beim Loslassen abgebrochen (TOUCH_CANCEL),
     * damit man im Dunkeln nichts aus Versehen schaltet. Ohne „Durch Berührung aufwecken“ bleibt die Geste verschluckt.
     */
    /** ab 3.3.6b9 (HP-149): Zeit seit der letzten Berührung (für „Musik läuft“ automatisch). */
    private var lastTouchAt = 0L
    fun idleMs(): Long = android.os.SystemClock.uptimeMillis() - lastTouchAt
    fun onTouch(e: MotionEvent): Int {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) lastTouchAt = android.os.SystemClock.uptimeMillis()
        // ab 2.16: Berührung beendet den Schoner; die Geste geht nicht an die Ansicht
        if (e.actionMasked == MotionEvent.ACTION_DOWN) saverPass = false
        if (e.actionMasked == MotionEvent.ACTION_DOWN && on && saverShown) {
            saverTapId = saverTarget?.invoke(e.rawX, e.rawY); wakeX = e.rawX; wakeY = e.rawY
            // ab 3.0b7: aufgeklappte Live-Aktivität bedient sich selbst (halb wischen → Stumm/Löschen, Halten → Tasten, Stumm-Auswahl)
            if (saverPassThrough?.invoke(saverTapId) == true) {
                saverPass = true; saverSwallow = false; saverGest = false; saverTapId = null; saverDownId = null
                handler.removeCallbacks(sleepLater); handler.removeCallbacks(saverLater)
                return TOUCH_PASS
            }
            // ab 3.4.6b6 (#90): Dashboard-Schoner mit „Erstes Tippen schaltet“ – Schoner endet, die Berührung wirkt auf der Seite
            // (nicht auf Live-Badges/-Aktivitäten im Schoner: die behalten ihr eigenes Tippen)
            if (saverTapThrough && saverTapId == null) {
                saverTapId = null; saverDownId = null; swallow = false; wakeMoved = false; saverKeepPage = true
                hideSaver("Berührung")
                return TOUCH_PASS
            }
            saverSwallow = true
            saverKeep = saverTapKeeps?.invoke(saverTapId) == true
            // ab 2.54b5 (HP-115): ohne Ziel entscheidet erst das Loslassen (Wischen, Doppeltippen, Tippen)
            saverGestOn = saverGesturesOn?.invoke() == true
            saverGest = saverTapId == null && saverGestOn
            saverDownId = saverTapId
            saverMulti = false; saverFingers = 1
            if (saverGest) handler.removeCallbacks(saverSingle)
            // ab 2.54b6: mit Ziel entscheidet ebenfalls erst das Loslassen (Tippen oder Wischen), sonst ging der Schoner beim Aufsetzen zu
            if (!saverKeep && !saverGest && saverTapId == null) hideSaver("Berührung")
        }
        if (saverPass) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { saverPass = false; rearm(); onSaverPassEnd?.invoke() }
            return TOUCH_PASS
        }
        if (saverSwallow && saverGest) {
            // ab 3.4.8a1: mehrere Finger beenden den Schoner nur, wenn keine Geste mit mehreren Fingern belegt ist
            if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                saverFingers = maxOf(saverFingers, minOf(e.pointerCount, 3))
                if (!saverMulti) { saverMulti = true; handler.removeCallbacks(saverSingle); if (saverMultiOn?.invoke() != true) hideSaver("Berührung") }
            }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                saverSwallow = false; saverGest = false; rearm()
                if (e.actionMasked == MotionEvent.ACTION_CANCEL || !saverShown) return TOUCH_SWALLOW
                val dens = act?.resources?.displayMetrics?.density ?: 1f
                val dx = e.rawX - wakeX; val dy = e.rawY - wakeY
                val th = 48 * dens
                val kind = when {
                    Math.abs(dx) >= th && Math.abs(dx) > Math.abs(dy) -> if (dx < 0) "left" else "right"
                    Math.abs(dy) >= th -> if (dy < 0) "up" else "down"
                    else -> null
                }
                if (saverMulti) { if (kind == null || saverGesture?.invoke("$kind$saverFingers") != true) hideSaver("Berührung"); return TOUCH_SWALLOW }
                if (kind != null) { handler.removeCallbacks(saverSingle); if (saverGesture?.invoke("${kind}1") != true) hideSaver("Berührung"); return TOUCH_SWALLOW }
                val now = android.os.SystemClock.uptimeMillis()
                val near = Math.abs(e.rawX - lastSaverTapX) < th && Math.abs(e.rawY - lastSaverTapY) < th
                if (now - lastSaverTap < DOUBLE_MS && near) {
                    lastSaverTap = 0L; handler.removeCallbacks(saverSingle)
                    if (saverGesture?.invoke("double") != true) hideSaver("Berührung")
                    return TOUCH_SWALLOW
                }
                lastSaverTap = now; lastSaverTapX = e.rawX; lastSaverTapY = e.rawY
                // einfaches Tippen beendet den Schoner; mit belegtem Doppeltippen erst nach dessen Wartezeit
                if (saverDoubleOn?.invoke() == true) handler.postDelayed(saverSingle, DOUBLE_MS) else hideSaver("Berührung")
            }
            return TOUCH_SWALLOW
        }
        if (saverSwallow) {
            val slop = act?.let { android.view.ViewConfiguration.get(it).scaledTouchSlop } ?: 16
            if (e.actionMasked == MotionEvent.ACTION_MOVE && (Math.abs(e.rawX - wakeX) > slop || Math.abs(e.rawY - wakeY) > slop)) saverTapId = null
            if (e.actionMasked == MotionEvent.ACTION_MOVE && saverTapId == null) saverDownId?.let { onSaverDrag?.invoke(it, e.rawX - wakeX, false) }
            if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) saverTapId = null
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                val keep = saverKeep
                saverSwallow = false; saverKeep = false; rearm()
                val id = saverTapId; saverTapId = null
                val down = saverDownId; saverDownId = null
                if (e.actionMasked == MotionEvent.ACTION_CANCEL || !saverShown) { down?.let { onSaverDrag?.invoke(it, 0f, true) }; return TOUCH_SWALLOW }
                if (id != null) { if (!keep) hideSaver("Berührung"); onSaverTap?.invoke(id); return TOUCH_SWALLOW }
                if (down == null) return TOUCH_SWALLOW
                // ab 2.54b6: Wischen, das auf einem Ziel beginnt – Live-Aktivität seitlich wegwischen, sonst wie Schoner-Geste
                val dens = act?.resources?.displayMetrics?.density ?: 1f
                val dx = e.rawX - wakeX; val dy = e.rawY - wakeY
                val th = 48 * dens
                val horiz = Math.abs(dx) >= th && Math.abs(dx) > Math.abs(dy)
                if (horiz && onSaverSwipe?.invoke(down, dx) == true) return TOUCH_SWALLOW
                onSaverDrag?.invoke(down, 0f, true)
                val kind = when { horiz -> if (dx < 0) "left" else "right"; Math.abs(dy) >= th -> if (dy < 0) "up" else "down"; else -> null }
                if (!(saverGestOn && kind != null && saverGesture?.invoke("${kind}1") == true)) hideSaver("Berührung")
            }
            return TOUCH_SWALLOW
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            swallow = false; wakeMoved = false
            if (!on) {
                swallow = true; wakeX = e.rawX; wakeY = e.rawY
                if (!wakeTouch) return TOUCH_SWALLOW
                setOn(true, "Berührung")
            }
        }
        if (swallow) {
            if (!on && !wakeTouch) { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) swallow = false; return TOUCH_SWALLOW }
            // Weckgeste: durchreichen; als Wischen zählt sie ab der Berührungsschwelle des Systems
            val slop = act?.let { android.view.ViewConfiguration.get(it).scaledTouchSlop } ?: 16
            if (e.actionMasked == MotionEvent.ACTION_MOVE && (Math.abs(e.rawX - wakeX) > slop || Math.abs(e.rawY - wakeY) > slop)) wakeMoved = true
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                swallow = false; rearm()
                return if (wakeMoved || e.actionMasked == MotionEvent.ACTION_CANCEL) TOUCH_PASS else TOUCH_CANCEL
            }
            return TOUCH_PASS
        }
        if (e.actionMasked == MotionEvent.ACTION_UP) rearm()
        else { handler.removeCallbacks(sleepLater); handler.removeCallbacks(saverLater) }
        return TOUCH_PASS
    }

    /** Helligkeit für „an“: Automatik (Lichtsensor) oder fester Wert. */
    private fun level(): Int {
        val l = baseLevel()
        return if (saverShown && saverDim > 0) minOf(l, maxOf(1, saverDim * 255 / 100)) else l
    }

    private fun baseLevel(): Int {
        // ab 2.28: Automatik unabhängig von „Automatisch ausschalten“
        if (!autoBrightness || lux < 0) return brightness
        if (lux <= luxDark) return minBrightness
        if (lux >= luxBright) return 255
        return (minBrightness + (255 - minBrightness) * (lux - luxDark) / (luxBright - luxDark)).toInt().coerceIn(minBrightness, 255)
    }

    /** Über 1 s zum Zielwert überblenden; danach Zustand melden. */
    private fun fadeTo(target: Int) {
        if (!on || target < 0 || !available) return
        anim?.cancel()
        val from = if (current >= 0) current else target
        if (from == target) return
        anim = android.animation.ValueAnimator.ofInt(from, target).apply {
            duration = 1000
            addUpdateListener { v -> val x = v.animatedValue as Int; if (x != current) write(x) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { onChange?.invoke() }
            })
            start()
        }
    }

    private var proxRegistered = false
    private var lightRegistered = false
    private fun sensors(proximity: Boolean, light: Boolean = false) {
        val sm = act?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        // ab 3.3.2b8 (Int#46): not on models without a proximity sensor (X1)
        if (proximity && !proxRegistered && Hardware.model?.proximity != false) sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { proxRegistered = sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        else if (!proximity && proxRegistered) { sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm.unregisterListener(this, it) }; proxRegistered = false }
        if (light && !lightRegistered) sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { lightRegistered = sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        else if (!light && lightRegistered) { sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.unregisterListener(this, it) }; lightRegistered = false; lux = -1f }
    }

    /**
     * ab 2.32: touch on the raw touchscreen node (Hardware, NSPanel Pro). Only while Android has switched the display
     * off (timeout): then no MotionEvent reaches the view, so wake like a touch would.
     */
    fun onRawTouch() {
        val a = act ?: return
        if (on || !wakeTouch) return
        val pm = a.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return
        if (pm.isInteractive) return
        setOn(true, "Berührung")
    }

    /** Annäherung erkannt: Bildschirm wecken (Android-Sensor hier, gpio F5 am XL/X2i über Hardware, ab 2.07). */
    fun onNear() {
        handler.post { if (act != null) wake(proximityTarget, "Annäherung") }
    }

    /** ab 2.37b1: camera motion wakes like proximity (same target „Bei Annäherung“). */
    fun onMotion() {
        handler.post { if (act != null) wake(proximityTarget, "Bewegung") }
    }

    /**
     * ab 2.28: Wecken auf ein Ziel. Hebt nur an (Aus < Schoner < Dashboard), nie ab; die Wartezeiten beginnen neu.
     * „saver“ ohne eingeschalteten Schoner weckt ins Dashboard.
     */
    fun wake(target: String, why: String) {
        if (!available) return
        when (target) {
            "saver" -> if (!on) { if (saverEnabled) showSaver(why) else setOn(true, why) } else rearm()
            "on" -> { if (saverShown) hideSaver(why); if (!on) setOn(true, why) else rearm() }
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                // ab 2.32: reflectance sensors (NSPanel Pro) are evaluated by Hardware, which calls onNear()
                // ab 3.1b5 (Int#38): all Sonoff NSPanel Pro (0/1 presence) likewise
                if (Hardware.reflectance || Hardware.sonoffProximity) return
                val near = e.values[0] < e.sensor.maximumRange
                if (near) onNear()
            }
            Sensor.TYPE_LIGHT -> feedLux(e.values[0])
        }
    }

    /** Light value (Android light sensor; ab 2.37b1 also the camera's estimate on devices without one). Main thread. */
    fun feedLux(v: Float) {
        val first = lux < 0
        lux = v.coerceAtLeast(0f)
        if (!(autoBrightness && on)) return
        val want = level()
        if (first) { fadeTo(want); return }
        // Wartezeit 3 s gegen Flackern, erst ab 3 Stufen Abweichung
        if (pending >= 0 && Math.abs(want - pending) < 3) return
        if (pending < 0 && Math.abs(want - current) < 3) return
        pending = want
        handler.removeCallbacks(applyAuto); handler.postDelayed(applyAuto, 3000)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    fun state(): JSONObject {
        // ohne eigenen Bildschirmschoner: Stand aus der Datei lesen
        if (!enabled) read()?.let { on = it > 0 }
        return stateJson()
    }

    private fun stateJson(): JSONObject = SettingsLock.state(JSONObject()).put("available", available).put("enabled", enabled).put("on", on).put("sleep_adb", sleepViaAdb && !on)
        .put("real_off", act?.let { AdminReceiver.active(it) } ?: false)
        .put("brightness", if (on && current > 0) current else level())
        .put("auto_brightness", autoBrightness).put("min_brightness", minBrightness).put("lux_dark", luxDark.toDouble()).put("lux_bright", luxBright.toDouble())
        .put("density", density).put("system_density", android.content.res.Resources.getSystem().displayMetrics.densityDpi)
        .put("lux", if (lux >= 0) Math.round(lux * 10) / 10.0 else JSONObject.NULL)
        .put("delay", delay).put("wake_proximity", wakeProximity).put("proximity_action", proximityAction).put("wake_touch", wakeTouch).put("keep_awake", keepAwake)
        .put("home_on_wake", homeOnWake).put("touch_sound", touchSound).put("animations", animations).put("sub_back", subBack).put("sub_back_views", subBackViews).put("touch_volume", touchVolume).put("home_view", homeView).put("popup", popup).put("prebuild_pages", prebuildPages)
        .put("web_iframe", webIframe).put("web_cards", webCards).put("tap_assist", tapAssist)
        .put("saver", saverShown).put("saver_enabled", saverEnabled).put("saver_after", saverAfter)
        .put("proximity_target", proximityTarget).put("notif_target", notifTarget).put("saver_hold", saverHold).put("cause", cause)
}
