package io.github.chochb.hapanel

import android.graphics.Color
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/** ab 2.37b1: request code of the camera permission (MotionCam). */
private const val REQ_CAMERA = 4712

class MainActivity : Activity(), HaClient.Listener {
    var client: HaClient? = null
        private set
    internal lateinit var panel: Panel
    // ab 3.4.12b4 (HA-Panel#111): streamline_templates des gezeigten Dashboards für die Größe der streamline-card
    internal var config: JSONObject? = null
        set(v) { field = v; StreamlineCard.dashboard(v) }
    fun dashboardConfig(): JSONObject? = config
    fun dashboardId(): String = dashboard
    internal var configJson = ""
    internal var viewIndex = 0
    internal var subscribedIds: Set<String> = emptySet()
    internal var deviceId = ""
    internal var status: TextView? = null
    internal var dot: View? = null
    internal var connected = false
    /** Bei der Integration angemeldet und freigegeben (Einstellungen vom Display senden, ab 1.72). */
    internal var registered = false
    private var wasConnected = false
    internal var lastSwipeDir = 0
    private val hideStatus = Runnable { status?.visibility = View.GONE }
    private val refreshIcons = Runnable { panels().forEach { it.refreshAll() } }
    internal val handler = Handler(Looper.getMainLooper())
    internal val sendspin by lazy { PanelSendspin(this) }
    private val ticker = object : Runnable {
        override fun run() { panels().forEach { it.tick() }; handler.postDelayed(this, 30_000) }
    }

    internal val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    /** Schlüssel dieses Displays bei der Integration (Freigabe, ab Integration 0.15.0) – nie ins Log. */
    internal val PANEL_KEY = "panel_key"
    private val url: String get() = prefs.getString("url", "") ?: ""
    /** Dashboard des Displays (Auswahl in HA). */
    internal val homeDashboard: String get() = prefs.getString("dashboard", "") ?: ""
    /** ab 2.34: vorübergehend gezeigtes anderes Dashboard (Geste/Taste „Dashboard öffnen“), bis Startansicht oder Schoner. */
    internal var tempDashboard: String? = null
    /** Recently opened sub pages, kept built (oldest first). */
    internal val recentSubs = LinkedHashSet<Int>()
    private val SUB_KEEP = 3
    /** HA panels the app can show as a dashboard (the integration resolves them, ab 2.35b4). */
    internal val HA_PANELS = setOf("home", "light", "climate", "security", "maintenance", "energy")
    private var tempView: String? = null
    internal val dashboard: String get() = tempDashboard ?: homeDashboard
    internal val auth by lazy { Auth(prefs) }
    internal val configured: Boolean get() = url.isNotBlank() && auth.hasAccess && dashboard.isNotBlank()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        IdleAnim.covered = { Saver.covers(it) }  // ab 3.3.9b6: Leerlauf-Animationen unter dem Schoner anhalten
        HwSim.init(this)  // ab 2.38: hardware simulation in the emulator (before Hardware.model is read)
        // ab 2.48b2 (#15): started as home screen while the original interface (eWeLink, tablet launcher) is active →
        // hand over to it instead of taking the screen back
        if (toOriginalHome(intent)) { handedOver = true; finish(); return }
        CrashRestart.install(this)  // ab 1.66 (HP-060): nach Absturz selbst neu starten
        // ab 3.3.4b7 (Int#56): sicherer Modus endet mit einem App-Update; Kartenfehler gesammelt an die Integration
        SafeMode.checkVersion(this)
        CardGuard.onError = { handler.removeCallbacks(healthLater); handler.postDelayed(healthLater, 1500) }
        SafeMode.onLeave = { handler.removeCallbacks(healthLater); handler.postDelayed(healthLater, 1500) }
        CardTemplates.init(this)  // ab 3.0 (HP-136): eingebaute Kartenvorlagen (Home Connect)
        // ab 2.23: normaler Start (Startbildschirm, Launcher, am start ohne Extras) beendet einen liegen gebliebenen
        // Stargate-Modus. Sonst startet die App nach dem nächsten Neustart nicht und Stargate bleibt vorn (X2i 29.11.2026)
        if (AdbCtl.stargate(this) && intent?.extras == null) {
            AdbCtl.setStargate(this, false)
            AppLog.add("Stargate-Modus: aus (App gestartet)")
            Autostart.startService(this)
        }
        handler.postDelayed(statsTick, 15_000)
        AdbCtl.scheduleIfMissing(this)  // ab 3.3.5b5 (#64): nicht bei jedem Start neu stellen
        DeviceReboot.afterBoot(this)
        Screen.attach(this)
        Voice.onChange = { sendspin.updateVoice() }  // Alpha 3.4.11a3: Sendspin nativ
        sendspin.restart()
        SettingsLock.attach(this)
        Notifications.attach(this)  // ab 1.76 (HP-074): Ebene für Mitteilungen über dem Inhalt
        Screen.onDensity = { handler.post { recreate() } }
        Screen.onPrebuild = { handler.post { while (prebuiltSubs.size > subPrebuildMax) prebuiltSubs.remove(prebuiltSubs.last()); val keep = neighbours().toSet() + viewIndex + recentSubs + prebuiltSubs; for (k in pages.keys.toList()) if (k !in keep) pages.remove(k)?.panel?.clear(); handler.removeCallbacks(subPrebuild); handler.postDelayed(subPrebuild, 500) } }
        // ab 2.47: Kartenstil Standard/M3 gewechselt → Seiten neu aufbauen (Badges, Detailansicht)
        Screen.onSubBack = { requestRender("sub_back") }
        Screen.onWeb = { requestRender("web") }  // ab 3.4.4: Webinhalte (iframe/custom:) umgestellt
        // ab 2.02 (HP-090): Bildschirm an → Startseite (erste Ansicht), offene Details schließen
        Screen.onWake = { handler.post { MoreInfo.current?.dismiss(); leaveTempDashboard(); wakeView()?.let { if (viewIndex != it) { lastSwipeDir = 0; viewIndex = it; viewExplicit = false; navPending = true; render() } } } }
        // ab 2.16 (HP-043): Bildschirmschoner-Ansicht
        Saver.attach(this)
        Screen.onSaver = { show -> handler.post { if (show) { leaveTempDashboard(); Saver.show(this) } else { val keep = Screen.saverKeepPage; Screen.saverKeepPage = false; Saver.hide(this, restore = !keep) }
            // ab 3.4.9a2: Symbol am Display über Schoner bzw. Dashboard
            WhoBadge.refresh()
            // ab 3.4.9a3: „Zurück zu Gast nach dem Schoner“ beim Aufwachen (der Schoner zeigt noch Fotos/Termine des Benutzers)
            if (!show && OpMode.indicator.optString("reset") == "saver" && OpMode.person?.id?.let { it != "guest" } == true) OpMode.setPerson("guest") } }
        WhoBadge.attach(this)
        if (Screen.saverShown) handler.post { Saver.show(this) }
        // ab 2.22: Tippen im Schoner auf Wetter/Wiedergabe → Details der Entität
        // ab 2.47 (HP-116): Live-Badges im Schoner zuerst
        Screen.saverTarget = { x, y -> WhoBadge.targetAt(x, y) ?: Notifications.saverTargetAt(x, y) ?: Saver.targetAt(x, y) }
        // ab 3.4.5: die Quelle-Pille folgt wie jedes Live-Badge „Tippen im Schoner“ (live_saver_tap)
        Screen.saverTapKeeps = { id -> id == WhoBadge.ID || Notifications.saverTapKeeps(id) || (id?.startsWith(Saver.SOURCE) == true && Notifications.saverTap() == "keep") }
        Screen.onSaverSwipe = { id, dx -> Notifications.swipeFromSaver(id, dx) }
        Screen.saverPassThrough = { id -> Notifications.saverPassThrough(id) || Saver.passThrough(id) }
        Screen.onSaverPassEnd = { Notifications.saverPassEnd() }
        // ab 2.54b10 (HP-127): Ablaufprotokoll an die Integration (Logbuch, Verlauf)
        Trace.sender = { ev, done ->
            val c = client
            if (c == null || !connected || deviceId.isEmpty()) false
            else { c.request(JSONObject().put("type", "hapanel/device/trace").put("device_id", deviceId).put("event", ev)) { ok, msg -> val unknown = !ok && msg.optJSONObject("error")?.optString("code") == "unknown_command"; handler.post { done(!unknown) } }; true }
        }
        // ab 3.1b7: Log-Zeilen im Modus „ausführlich“ ins HA-Log (Integration 3.0.1b8); ältere Integration kennt es nicht
        AppLog.sink = { lines ->
            val c = client
            if (c == null || !connected || deviceId.isEmpty()) false
            else { c.request(JSONObject().put("type", "hapanel/device/log").put("device_id", deviceId).put("lines", org.json.JSONArray(lines))) { ok, msg ->
                if (!ok && msg.optJSONObject("error")?.optString("code") == "unknown_command") AppLog.setVerbose(false) }; true }
        }
        AppLog.onVerbose = { on -> handler.post { Screen.onVerbose(on); MainProbe.onVerbose(on) } }
        MainProbe.root = java.lang.ref.WeakReference(window.decorView)  // ab 3.4.13b3: Bilder zählen
        Screen.onSaverDrag = { id, dx, end -> Notifications.dragInSaver(id, dx, end) }
        Screen.saverGesture = { kind -> Saver.gesture(kind) }
        Screen.saverGesturesOn = { Saver.gesturesOn() }
        Screen.saverDoubleOn = { Saver.doubleOn() }
        Screen.saverMultiOn = { Saver.gesturesOn() && Gestures.saverMulti() }
        // ab 3.4.8a1: Gesten im Schoner können alles auslösen, was eine Geste im Dashboard kann; was eine Seite öffnet, beendet den Schoner
        Saver.runCombo = { c ->
            if (c.action in setOf("view", "dashboard", "home", "entity", "settings", "local", "mode", "timer")) Screen.hideSaver("Geste")
            runGesture(c)
        }
        Screen.onSaverTap = { id -> if (id == WhoBadge.ID) { handler.post { WhoBadge.tap() } } else { MoreInfo.armFromSaver(); handler.postDelayed({ if (Notifications.isLiveTarget(id)) Notifications.tapFromSaver(id) else if (panelReady && id.startsWith(Saver.SOURCE)) id.removePrefix(Saver.SOURCE).let { eid -> MediaExtras.browse(panel, eid, panel.state(eid)?.attrs.let { at -> SaverMusic.browseStart(at, SaverMusic.queueInfo(eid, at), SaverMusic.playlistOf(eid, at)) }) } else if (panelReady && id.startsWith("agenda:")) Saver.agendaTap(this, id) else if (panelReady && !TapOpen.open(this, id)) MoreInfo.show(panel, id) }, 150) } }
        Screen.onChange = { handler.removeCallbacks(reportScreen); handler.postDelayed(reportScreen, 300); handler.post { SettingsUi.update() } }
        // ab 1.57 (HP-039/HP-040): Sensoren, Relais, Tasten/Eingang
        Hardware.onChange = { handler.removeCallbacks(reportHw); handler.postDelayed(reportHw, 300) }
        Hardware.onEvent = { src, press -> handler.post { sendHwEvent(src, press); runKey(src, press) } }
        Hardware.start(applicationContext)
        LocalRelays.start(applicationContext)  // ab 3.4.12a1: Lokale Steuerung
        // ab 2.37b1: camera motion (opt-in): indicator while running, ask for the permission if adb didn't grant it
        MotionCam.onIndicator = { on -> camIndicator(on) }
        MotionCam.onPermission = { runOnUiThread { try { requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQ_CAMERA) } catch (_: Exception) {} } }
        setupGestures()  // ab 1.99 (HP-068): Gesten und Kombinationen
        setupVoice()  // ab 1.94 (HP-085): Sprachassistent
        setupThermostat()  // ab 1.93 (HP-083): Thermostat auf dem Display
        Warmup.start(this)  // Symbolschrift und ICU im Hintergrund
        I18n.init(this)
        // Register (Namen, Bereiche, Übersetzungen) aus dem Zwischenspeicher, damit der erste Aufbau vollständig ist
        Registry.init(this); Registry.restoreAsync(this)
        AppLog.init(this)
        AppLog.add("Start ${BuildConfigLite.VERSION}")
        Autostart.startService(this)
        Theme.init(this, prefs.getString("theme_themes", null), prefs.getString("theme_selection", null),
            if (prefs.contains("night")) prefs.getBoolean("night", false) else null)
        // Grundtheme je Display aus der Integration (ab 0.23), gespeichert für den Start ohne Verbindung
        Theme.setProfileTheme(prefs.getString("profile_theme", null))
        Theme.setMode(prefs.getString("mode", null))
        Backdrop.install(window.decorView)
        // Hintergrundbild geladen: nur Fläche neu setzen, Seiten bleiben (Glas liest das Bild beim Zeichnen)
        Backdrop.onLoaded = { requestRender("hintergrund", rebuild = false); handler.post { Backdrop.invalidateGlass() } }
        Icons.onLoaded = { handler.removeCallbacks(refreshIcons); handler.postDelayed(refreshIcons, 300) }
        NavInfo.restore(prefs.getString("panels", null))
        NavInfo.onSave = { prefs.edit().putString("panels", it).apply() }
        NavInfo.onLoaded = { requestRender("navinfo") }
        panel = Panel(this)
        Debug.enabled = prefs.getBoolean("debug", false)
        // Ergebnis ins App-Protokoll (--ez log true); seit 1.08 nicht mehr an die Integration
        Debug.onResult = { r -> AppLog.add("Debug Vorladen: $r") }
        // Display an: aktuelle und benachbarte Seiten samt Detail-Daten auffrischen
        registerReceiver(screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))
        readConfig(intent)
        loadCache()
        Mdi.init(this)  // wartet nur, falls Warmup noch lädt
        Registry.awaitRestore()
        render()
    }

    /** Anzeigedichte nur für HA Panel (Integration: Zahl „Anzeigedichte“); Systemdichte bleibt unberührt. */
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        Screen.overrideDensity(base)?.let { applyOverrideConfiguration(it) }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        MemCare.touched()  // ab 2.06 (HP-049): keine Speicherbereinigung während der Bedienung
        KeyboardOut.onTouch(window, ev)  // ab 2.29b8: Tippen neben ein Textfeld schließt die Tastatur
        when (Screen.onTouch(ev)) {
            Screen.TOUCH_SWALLOW -> return true
            // Tippen, das den Bildschirm geweckt hat: als Abbruch weitergeben (keine Aktion, Ansicht setzt Druckzustand zurück)
            Screen.TOUCH_CANCEL -> {
                val c = android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(c); c.recycle(); return true
            }
        }
        // ab 1.99 (HP-068): Gesten; mehrere Finger und laufende Kombinationen gehören der Erkennung
        when (Gestures.onTouch(ev)) {
            Gestures.SWALLOW -> return true
            Gestures.CANCEL -> {
                val c = android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(c); c.recycle(); return true
            }
        }
        // ab 3.4.6b3 (HP-157): knapp neben kleine Elemente getippt → Berührung dorthin verschieben
        val e = TapAssist.adjust(findViewById(android.R.id.content), ev)
        TouchSound.onTouch(window.decorView, e)  // ab 2.54b10: Tippton
        return try { super.dispatchTouchEvent(e) } finally { if (e !== ev) e.recycle() }
    }

    /** ab 2.48b2 (#15): in original-interface mode a HOME start goes to the stored original home. True if handed over. */
    private fun toOriginalHome(i: Intent?): Boolean {
        if (i == null || !i.hasCategory(Intent.CATEGORY_HOME) || !AdbCtl.stargate(this)) return false
        val home = AdbCtl.originalHome(this) ?: return false
        return try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(home)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AppLog.add("Original-Startbildschirm: ${home.flattenToShortString()}")
            true
        } catch (e: Exception) { AppLog.add("Original-Startbildschirm: ${e.message}"); false }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (HwSim.handle(intent)) return
        if (toOriginalHome(intent)) { moveTaskToBack(true); return }   // ab 2.48b2 (#15)
        // ab 3.4.6b3 (HP-157): Tippflächen sichtbar machen (adb … --ez tap_debug true|false)
        if (intent.hasExtra("tap_debug")) { TapAssist.debug(findViewById(android.R.id.content), intent.getBooleanExtra("tap_debug", false)); return }
        if (intent.getBooleanExtra("dump", false)) { window.decorView.post { dump(window.decorView, 0) }; return }
        // ab 3.4.1b7: Zusammenspiel-Diagnose (--ei probe 10): Bilder, Layouts, Flächen benannter Teile, rohe IDs
        if (intent.hasExtra("probe")) { probe(intent.getIntExtra("probe", 10).coerceIn(0, 60)); return }
        if (intent.hasExtra("redraw_probe")) { redrawProbe(intent.getIntExtra("redraw_probe", 5).coerceIn(1, 60)); return }
        if (intent.hasExtra("main_probe")) { mainProbe(intent.getIntExtra("main_probe", 20).coerceIn(1, 120)); return }
        intent.getStringExtra("lang")?.let { I18n.force(it.trim()); client?.let { c -> Registry.load(c) { runOnUiThread { if (config != null) render(true) } } }; return }
        if (intent.getBooleanExtra("log", false)) { showLog(); return }
        // ab 3.4.5b6 (HA-Panel#88): Speicherbericht sofort (adb … --ez mem_report true)
        if (intent.getBooleanExtra("mem_report", false)) { Thread({ MemReport.take("manuell") }, "MemReport").start(); return }
        // Debug „Vorladen“ schalten (adb … --ez debug true|false)
        if (intent.hasExtra("debug")) { setDebug(intent.getBooleanExtra("debug", false)); return }
        // ab 3.2b1 (HA-Panel#48): Messmodus Aktivwort (--ei voice_bench 1..4, 0 = aus) und Ton vorhören (--es voice_tone chime)
        if (intent.hasExtra("voice_bench")) { Voice.bench(intent.getIntExtra("voice_bench", 0)); return }
        intent.getStringExtra("voice_tone")?.let { Voice.preview(it, intent.getIntExtra("voice_volume", 70)); return }
        // ab 3.2b3: optischen Hinweis ohne Sprache prüfen (--es voice_overlay listen|think|answer|error|hide, --es voice_visual both)
        intent.getStringExtra("voice_visual")?.let { VoiceOverlay.mode = it }
        // ab 3.2b5: Aktivwort-Erkennung nachstellen (--es voice_wake alexa) – startet eine echte Sitzung in HA
        intent.getStringExtra("voice_wake")?.let { Voice.onWake?.invoke(Voice.WakeHit(it)); return }
        // ab 3.4b1: Sprach-Timer ohne HA prüfen (--es voice_timer 90:Nudeln | done:Nudeln | clear)
        intent.getStringExtra("voice_timer")?.let { VoiceTimers.test(this, it); return }
        intent.getStringExtra("voice_overlay")?.let { k ->
            if (k == "hide") VoiceOverlay.hide() else runCatching { VoiceOverlay.Phase.valueOf(k.uppercase()) }.getOrNull()?.let { ph ->
                VoiceOverlay.show(this, ph, if (ph == VoiceOverlay.Phase.LISTEN) I18n.s(R.string.voice_listening) else null,
                    when (ph) { VoiceOverlay.Phase.THINK -> "„Schalte das Licht im Wohnzimmer an“"; VoiceOverlay.Phase.ANSWER -> "Licht im Wohnzimmer ist an."; else -> null })
            }
            return
        }
        intent.getStringExtra("nav")?.let { navigate(it); return }
        // Diagnose Bildschirmschoner: --es screen on|off|state oder JSON wie von der Integration
        intent.getStringExtra("screen")?.let { v ->
            when (v) { "on" -> Screen.setOn(true, "Befehl"); "off" -> Screen.setOn(false, "Befehl"); "state" -> {}; else -> runCatching { Screen.configure(JSONObject(v)) } }
            AppLog.add("Bildschirm: ${Screen.state()}"); return
        }
        // Diagnose: Detail-Dialog einer Entität öffnen (adb … --es more_info light.x)
        intent.getStringExtra("more_info")?.let { id -> MoreInfo.show(panel, id); return }
        intent.getStringExtra("tap_open")?.let { id -> if (!TapOpen.open(this, id)) MoreInfo.show(panel, id); return }  // ab 3.3.6b1: Diagnose wie Tippen im Schoner
        // Diagnose: Medienbrowser bzw. Lautsprecher-Auswahl ohne Antippen öffnen
        intent.getStringExtra("browse_media")?.let { id -> MediaExtras.browse(panel, id); return }
        intent.getStringExtra("join_media")?.let { id -> MediaExtras.group(panel, id); return }
        // Diagnose: Wischen mit dem Finger nachstellen, ohne Eingabe (--es swipe_test next|prev|back = halb ziehen, loslassen bzw. zurück)
        intent.getStringExtra("swipe_test")?.let { k -> swipeTest(k); return }
        // Diagnose: Seite senkrecht scrollen ohne Eingabe (--ei scroll_test <dp>, 0 = nach oben)
        if (intent.hasExtra("scroll_test")) { val y = intent.getIntExtra("scroll_test", 0)
            firstScroll(window.decorView)?.smoothScrollTo(0, dpf(y.toFloat()).toInt()); return }
        // Diagnose: eigene Dialoge ansehen, ohne etwas auszuloesen (Rueckrufe leer)
        intent.getStringExtra("dialog_test")?.let { k ->
            when (k) {
                "choose" -> HaUi.choose(this, "Auswahl", listOf("Eins", "Zwei", "Drei"), listOf("mdi:numeric-1", null, null), 1) { }
                "confirm" -> HaDialog.confirm(this, null, I18n.s(R.string.confirm_action), I18n.s(R.string.yes)) { }
                "danger" -> HaDialog.confirm(this, I18n.s(R.string.todo_delete_item), I18n.s(R.string.todo_confirm_delete), I18n.s(R.string.delete), danger = true) { }
                "date" -> HaPickers.date(this, java.time.LocalDate.now(), true) { }
                "time" -> HaPickers.time(this, 9, 30, I18n.is24(this)) { _, _ -> }
                "number" -> HaDialog(this, "Zahl").apply {
                    content.setPadding(space(6), space(6), space(6), 0)
                    content.addView(field().apply { setText("21.5") })
                    footerAction(I18n.s(R.string.cancel), false) { dismiss() }; footerAction(I18n.s(R.string.ok), true) { dismiss() }
                }.show()
            }
            return
        }
        if (readConfig(intent)) {
            stopClient()
            subscribedIds = emptySet()
            viewIndex = 0; viewExplicit = false
            loadCache()
            render(true)
            startClient()
        }
    }

    private val screenOn = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            Screen.screenTurnedOn()
            screenOnAt = System.currentTimeMillis()  // ab 3.4.10a: Verbindungsanalyse der Integration (Trennung kurz nach dem Aufwachen)
            client?.probe()  // ab 3.4.2b2: halb offene Verbindung nach dem Schlaf sofort erkennen
            handler.postDelayed({ warmUp() }, 800)
        }
    }

    /** ab 2.48b2: onCreate handed over to the original home and finished before anything was set up. */
    private var handedOver = false

    override fun onDestroy() {
        if (handedOver) { super.onDestroy(); return }
        Voice.onChange = null
        sendspin.close()
        handler.removeCallbacks(statsTick)
        Hardware.onChange = null; Hardware.onEvent = null; Hardware.stop()
        MotionCam.onIndicator = null; MotionCam.onPermission = null; MotionCam.pause()
        Screen.detach()
        Saver.detach()
        Notifications.detach(this)
        try { unregisterReceiver(screenOn) } catch (e: Exception) {}
        // seit HP-048 trennt onStop nicht mehr: hier beenden (auch bei recreate())
        stopClient()
        holdLocks(false); holdWifi(false)
        super.onDestroy()
    }

    override fun onResume() { super.onResume(); SettingsLock.androidOpen = false; Autostart.visible = true; MotionCam.resume(); SettingsUi.refresh?.invoke() }  // 3.2.1b4: Freigaben (#21) nach Rückkehr aus Android-Dialogen

    override fun onPause() {
        Autostart.visible = false; Autostart.hiddenSince = android.os.SystemClock.elapsedRealtime()
        MotionCam.pause()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        holdWifi(true)
        leaveBackground()
        startClient()
        handler.post(ticker)
        MemCare.start()
        // ab 3.4.5b6 (HA-Panel#88): Speicherbericht – Zähler der Oberfläche
        MemReport.init(this)
        MemReport.counters = {
            val ps = panels()
            (client?.memCounts() ?: JSONObject())
                .put("panels", ps.size).put("pages", pages.size)
                .put("binders", ps.sumOf { it.binderCount }).put("visibility", ps.sumOf { it.visibilityCount }).put("sub_makers", ps.sumOf { it.subMakerCount })
                .put("popups", Bubble.popups.size)
        }
        CardAnims.foreground = true  // ab 3.2b6 (Int#40)
    }

    override fun onTrimMemory(level: Int) { super.onTrimMemory(level); MemCare.trim(level) }

    override fun onStop() {
        CardAnims.foreground = false  // ab 3.2b6 (Int#40): keine Animationen im Hintergrund / bei abgeschaltetem Bildschirm
        handler.removeCallbacks(ticker)
        MemCare.stop()
        enterBackground()
        guardOtherApps()  // ab 3.3.4b1 (Int#54): gesperrte Einstellungen sperren auch andere Apps
        super.onStop()
    }

    // --- Hintergrund (HP-048) ---
    // Bis 1.55 trennte onStop die Verbindung. Schickt etwas Android schlafen
    // (goToSleep) → onStop → Display in HA „nicht verbunden“, Aufträge (set_adb, set_dashboard) kamen nicht an und
    // der adb-Rückfall lief los. Jetzt bleibt die Verbindung; Entitäten- und Karten-Abos ruhen, eine Wecksperre
    // (CPU) hält sie im Schlaf, die WLAN-Sperre gilt immer ([holdWifi]). Last dann: Ping alle 20 s, Messwerte alle 60 s.

    /** Oberfläche nicht sichtbar: Verbindung halten, Abos ruhen. */
    private var background = false
    /** Dashboard hat sich im Hintergrund geändert: beim Zurückkommen neu laden. */
    private var layoutStale = false
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    private fun enterBackground() {
        if (background) return
        background = true
        subscribedIds = emptySet()
        client?.let { c -> c.dropEntities(); panels().forEach { it.pause() } }
        holdLocks(true)
        AppLog.add("Hintergrund: Verbindung bleibt")
    }

    private fun leaveBackground() {
        if (!background) return
        background = false
        holdLocks(false)
        val c = client ?: return
        if (!c.ready) return  // onReady abonniert nach dem Verbinden ohnehin alles
        if (config != null) subscribeEntities()
        panels().forEach { it.pause(); it.resubscribe() }  // pause: im Hintergrund neu entstandene Abos nicht doppeln
        if (layoutStale) { layoutStale = false; c.fetchLayout(dashboard) }
    }

    private fun holdLocks(on: Boolean) {
        try {
            if (on) {
                if (wakeLock == null) wakeLock = (getSystemService(POWER_SERVICE) as android.os.PowerManager)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "hapanel:verbindung").apply { setReferenceCounted(false) }
                wakeLock?.acquire()
            } else {
                wakeLock?.takeIf { it.isHeld }?.release()
            }
        } catch (e: Exception) { AppLog.add("Wecksperre: ${e.message}") }
    }

    /**
     * WLAN-Sperre (Hochleistung) ab 1.64 dauerhaft, solange die Oberfläche lebt – bis 1.63 nur im Hintergrund.
     * Am X2i fiel nach „Bildschirm an“ (Sperre frei → WLAN-Stromsparen) der Empfang auf ~6 Mbit/s, Pongs und
     * Bilder hingen; Displays hängen am Netzteil, Stromsparen bringt nichts.
     */
    private fun holdWifi(on: Boolean) {
        try {
            if (on) {
                @Suppress("DEPRECATION")
                if (wifiLock == null) wifiLock = (applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager)
                    .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "hapanel:verbindung").apply { setReferenceCounted(false) }
                wifiLock?.takeIf { !it.isHeld }?.acquire()
            } else wifiLock?.takeIf { it.isHeld }?.release()
        } catch (e: Exception) { AppLog.add("WLAN-Sperre: ${e.message}") }
    }

    override fun onBackPressed() {
        if (viewIndex == SETTINGS_INDEX && SettingsUi.back?.invoke() == true) return
        if (viewIndex != SETTINGS_INDEX) navHistory.removeLastOrNull()?.let { to ->
            navBack = true
            try { navigate(to) } finally { navBack = false }
            return
        }
        if (viewIndex != 0) { viewIndex = 0; viewExplicit = false; render() } else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    /** Konfiguration per adb: am start ... --es url <url> --es token <token> --es dashboard <url_path> */
    private fun readConfig(i: Intent?): Boolean {
        if (i == null) return false
        // Autostart an/aus (adb: --ez autostart false), wirkt sofort
        if (i.hasExtra("autostart")) { Autostart.setEnabled(this, i.getBooleanExtra("autostart", true)); i.removeExtra("autostart") }
        var changed = false
        val e = prefs.edit()
        // ab Integration 0.18 (hapanel.install): refresh_token + client_id statt token, dazu der Schlüssel der Freigabe
        for (key in listOf("url", "token", "dashboard", Auth.REFRESH, Auth.CLIENT)) {
            val v = i.getStringExtra(key)?.trim()
            if (!v.isNullOrEmpty()) { e.putString(key, v); changed = true }
        }
        i.getStringExtra("key")?.trim()?.takeIf { it.isNotEmpty() }?.let { e.putString(PANEL_KEY, it); changed = true }
        if (i.getStringExtra("dashboard") != null) e.remove("layout")
        e.commit()
        for (k in listOf("token", Auth.REFRESH, "key")) i.removeExtra(k)
        return changed
    }

    internal fun loadCache() {
        prefs.getString("custom_icons", null)?.let { s -> try { CustomIcons.set(org.json.JSONObject(s)) } catch (_: Exception) {} }
        configJson = prefs.getString("layout", "") ?: ""
        config = try {
            if (configJson.isEmpty()) null else JSONObject(configJson)
        } catch (e: Exception) {
            Log.w(HaClient.TAG, "Layout-Cache defekt", e); null
        }
    }

    internal fun startClient() {
        if (client != null || !configured) return
        Images.baseUrl = url
        Images.tokenSource = { force -> auth.accessToken(force) }
        client = HaClient(url, { force -> auth.accessToken(force) }, this).also { c ->
            c.onToken = { t -> Images.token = t }
            c.deviceIdOf = { deviceId }
            c.start()
        }
    }

    private fun entityIds(): Set<String> {
        val out = HashSet<String>()
        Visibility.collectEntities(config, out)
        return out
    }

    private fun subscribeEntities() {
        val ids = entityIds()
        if (ids == subscribedIds || ids.isEmpty()) return
        subscribedIds = ids
        client?.setEntities(ids)
    }

    // --- Navigation ---

    /**
     * ab 3.3.6b5 (HA-Panel#69): Verlauf der Sprünge wie der Browser-Verlauf in HA – navigate legt den bisherigen Ort ab,
     * navigation_replace ersetzt ihn (kein neuer Eintrag), Zurück springt zum letzten Ort; ohne Verlauf wie bisher zur ersten Ansicht.
     */
    internal val navHistory = ArrayDeque<String>()
    private var navDepth = 0
    private var navBack = false

    /** Aktueller Ort als Pfad /dashboard/ansicht (Ansicht = path oder Index); null in den Einstellungen. */
    internal fun currentLocation(): String? {
        if (viewIndex < 0) return null
        val v = config?.optJSONArray("views")?.optJSONObject(viewIndex)?.optString("path")?.ifEmpty { null }
        return "/$dashboard/${v ?: viewIndex}"
    }

    fun navigate(path: String, replace: Boolean = false) {
        val top = navDepth == 0
        val from = if (top) currentLocation() else null
        navDepth++
        try { navigateTo(path) } finally { navDepth-- }
        if (top && !navBack && !replace && from != null && !path.startsWith("#") && currentLocation() != from) {
            NavHistory.push(navHistory, from)
        }
    }

    private fun navigateTo(path: String) {
        if (path.startsWith("#")) {
            if (!Bubble.openPopup(path, panel)) Toast.makeText(this, "Pop-up $path nicht gefunden", Toast.LENGTH_SHORT).show()
            return
        }
        // like HA: ?query / #hash after the path do not choose the view; a path without "/" is relative to the dashboard
        val clean = path.substringBefore('?').substringBefore('#')
        val abs = if (clean.startsWith("/")) clean else "/$dashboard/$clean"
        val parts = abs.trim('/').split('/')
        val first = parts.firstOrNull() ?: return
        if (first != dashboard) {
            // another dashboard (url_path with "-") or a panel the Overview links to: show it for now (back arrow returns)
            // ab 3.4.12b4 (HA-Panel#109): also dashboards without "-" (default dashboard "lovelace", see get_panels)
            if (first == homeDashboard || first.contains('-') || first in HA_PANELS || NavInfo.isDashboard(first)) openDashboard(abs.trim('/'))
            else AppLog.add("Navigieren: $abs ist kein Dashboard – bleibt")
            return
        }
        // wie HA/bubble-card: ein Pfad ohne #hash schließt ein offenes Pop-up
        Bubble.closePopup()
        val key = parts.getOrNull(1)
        // ab 1.75: Einstellungsseite gezielt öffnen (hapanel-dev, Intent --es nav /<dashboard>/__settings)
        if (key == "__settings") { openSettingsPage("nav"); return }
        // ab 3.4.12a1: Lokale Steuerung (Thermostat, Relais, Timer)
        if (key == "__local") { showLocal("nav"); return }
        val views = config?.optJSONArray("views") ?: return
        val idx = when {
            key == null -> (0 until views.length()).firstOrNull { viewVisible(views.optJSONObject(it)) } ?: 0
            key.toIntOrNull() != null -> key.toInt()
            else -> (0 until views.length()).firstOrNull { views.optJSONObject(it)?.optString("path") == key } ?: return
        }
        if (idx in 0 until views.length()) { lastSwipeDir = 0; viewIndex = idx; viewExplicit = key != null; navPending = true; render() }
    }

    /**
     * ab 2.05 (HP-089): Entität aus einer Mitteilung öffnen. Steht sie nativ auf einer Ansicht des Dashboards,
     * wird zuerst dorthin gewechselt (aktuelle Ansicht hat Vorrang, sonst die erste sichtbare), dann Mehr-Infos;
     * sonst Mehr-Infos als Pop-up über der aktuellen Seite.
     */
    fun openEntity(id: String) {
        val idx = viewOfEntity(id)
        if (idx != null && idx != viewIndex) {
            Bubble.closePopup()
            lastSwipeDir = 0; viewIndex = idx; viewExplicit = true; navPending = true; render()
            AppLog.add("Mitteilung: $id auf Ansicht $idx")
            handler.postDelayed({ MoreInfo.show(panel, id) }, 250)
        } else MoreInfo.show(panel, id)
    }

    /** Index der Ansicht, auf der die Entität vorkommt (aktuelle zuerst), null = auf keiner. */
    internal fun viewOfEntity(id: String): Int? {
        val views = config?.optJSONArray("views") ?: return null
        fun has(i: Int): Boolean = HashSet<String>().also { Visibility.collectEntities(views.optJSONObject(i), it) }.contains(id)
        if (viewIndex in 0 until views.length() && has(viewIndex)) return viewIndex
        return (0 until views.length()).firstOrNull { viewVisible(views.optJSONObject(it)) && has(it) }
            ?: (0 until views.length()).firstOrNull { has(it) }
    }

    /** Ansicht wurde gezielt (Pfad/Index) aufgerufen – dann auch zeigen, wenn sie für diesen Benutzer ausgeblendet ist (wie HA). */
    internal var viewExplicit = false

    /** HA view.visible: false blendet aus, Liste von {user} zeigt die Ansicht nur diesen Benutzern. */
    internal fun viewVisible(v: JSONObject?): Boolean {
        val vis = v?.opt("visible") ?: return true
        if (vis == false) return false
        val list = vis as? JSONArray ?: return true
        val uid = panel.userId ?: return true
        return (0 until list.length()).any { list.optJSONObject(it)?.optString("user") == uid }
    }

    /** Wischen: nur zwischen Ansichten, die keine Unteransicht sind. */
    /** Nächstes render() ist ein Seitenwechsel (für die Debug-Zählung). */
    internal var navPending = false

    /** Debug-Prüfung, sobald das Vorladen fertig ist: Nachbarn vorgebaut, Detail-Daten im Speicher. */
    internal var debugCheckPending = false

    // --- Wischen mit dem Finger: aktuelle Seite und vorgebaute Nachbarseite gehen mit, beim Loslassen einrasten oder zurück ---

    internal var dragNb: View? = null
    internal var dragDir = 0

    // --- Rendern ---

    /**
     * Vorgebaute Seiten: aktuelle Ansicht und ihre Nachbarn (Wischen) mit eigenem Panel – Zustände, Bilder,
     * Diagramme und Abos laufen schon, bevor man hinwischt. rebuild = Inhalt hat sich geändert (Layout, Theme …).
     */
    internal class Built(val panel: Panel, val page: LinearLayout, val popups: Map<String, JSONObject>)
    internal val pages = HashMap<Int, Built>()
    internal class HomeStash(val config: JSONObject?, val json: String, val pages: HashMap<Int, Built>, val viewIndex: Int, val lastMain: Int,
                             val recent: LinkedHashSet<Int>, val prebuilt: LinkedHashSet<Int>, val theme: String)
    internal var homeStash: HomeStash? = null

    /** Alle lebenden Panels (aktuelle und vorgebaute Seiten). */

    internal fun panels(): List<Panel> = (pages.values.map { it.panel } + panel + (homeStash?.pages?.values?.map { it.panel } ?: emptyList())).distinct()

    private fun invalidatePages() {
        for (b in pages.values) b.panel.clear()
        pages.clear()
        recentSubs.clear()
        prebuiltSubs.clear()
        MemCare.rebuilt()
        handler.removeCallbacks(prebuild)
    }

    /** Seite einer Ansicht bauen (eigenes Panel, Pop-ups der Seite getrennt merken). */
    private fun buildFor(index: Int, view: JSONObject): Built {
        val saved = HashMap(Bubble.popups)
        Bubble.popups.clear()
        val p = Panel(this).apply { userId = panel.userId }
        val t0 = android.os.SystemClock.uptimeMillis()
        try {
            val page = if (index == SETTINGS_INDEX) buildSettingsPage() else buildPage(view, p)
            // Leistungsmessung (hapanel-dev perf): Aufbauzeit je Ansicht im Hauptthread
            Perf.log("build", "view=$index ms=${android.os.SystemClock.uptimeMillis() - t0}")
            return Built(p, page, HashMap(Bubble.popups))
        } finally { Bubble.popups.clear(); Bubble.popups.putAll(saved) }
    }

    /** Letzte Hauptansicht (keine Unteransicht): Ziel von „Zurück“, bleibt samt Nachbarn vorgebaut. */
    internal var lastMain = 0

    /** Nachbarn der aktuellen Ansicht (wie beim Wischen); in einer Unteransicht die zuletzt besuchte Hauptansicht und ihre Nachbarn. */
    internal fun neighbours(): List<Int> = neighboursOf(viewIndex)

    private fun neighboursOf(index: Int): List<Int> {
        val views = config?.optJSONArray("views") ?: return emptyList()
        // Einstellungsseite: links der ersten sichtbaren Hauptansicht
        if (index == SETTINGS_INDEX) return listOfNotNull(firstMain())
        if (views.optJSONObject(index)?.optBoolean("subview") == true)
            return if (lastMain != index) listOf(lastMain) + neighboursOf(lastMain).filter { it != index } else emptyList()
        val main = (0 until views.length()).filter { views.optJSONObject(it)?.optBoolean("subview") != true && viewVisible(views.optJSONObject(it)) }
        val pos = main.indexOf(index)
        if (pos < 0) return emptyList()
        return listOfNotNull(main.getOrNull(pos - 1) ?: SETTINGS_INDEX.takeIf { SettingsLock.open(connected) }, main.getOrNull(pos + 1))
    }

    internal val panelReady: Boolean get() = ::panel.isInitialized

    /** ab 2.16 (HP-043): nach dem Bildschirmschoner (Inhalt „Dashboard-Seite“) zur vorigen Seite zurück. */
    internal fun showView(i: Int) {
        if (viewIndex == i) return
        lastSwipeDir = 0; viewIndex = i; viewExplicit = false; navPending = true; render()
    }

    /** Ab 2.03 (HP-090): Ziel beim Einschalten – gewählte Ansicht (Pfad oder Nummer), sonst Startseite; eigenständig das Thermostat. */
    internal fun wakeView(): Int? {
        val views = config?.optJSONArray("views") ?: return null
        val want = Screen.homeView
        if (want.isNotEmpty() && !standalone) {
            val i = (0 until views.length()).firstOrNull { views.optJSONObject(it)?.optString("path") == want } ?: want.toIntOrNull()?.takeIf { it in 0 until views.length() }
            if (i != null && viewVisible(views.optJSONObject(i))) return i
        }
        return firstMain()
    }

    /** Erste sichtbare Hauptansicht (Startseite), rechts der Einstellungsseite. */
    internal fun firstMain(): Int? {
        val views = config?.optJSONArray("views") ?: return null
        return (0 until views.length()).firstOrNull { views.optJSONObject(it)?.optBoolean("subview") != true && viewVisible(views.optJSONObject(it)) }
    }

    /** Nachbarseiten nacheinander vorbauen (je eine pro Durchlauf, damit die Anzeige flüssig bleibt) und Daten vorladen. */
    private val prebuild: Runnable = object : Runnable {
        override fun run() {
            val views = config?.optJSONArray("views") ?: return
            val todo = neighbours().firstOrNull { it !in pages } ?: run { stageNow(); runDebugCheck(); handler.removeCallbacks(subPrebuild); handler.postDelayed(subPrebuild, SUB_IDLE_MS); return }
            val v = (if (todo == SETTINGS_INDEX) JSONObject() else views.optJSONObject(todo)) ?: return
            pages[todo] = buildFor(todo, v)
            Prefetch.view(pages[todo]!!.panel, v)
            handler.postDelayed(this, 250)
        }
    }

    /**
     * ab 2.35b5: sub pages the current view links to (area pages of the Overview …) are built ahead while the display is
     * quiet, one per pass, at most [subPrebuildMax] (fewer on small devices); a touch postpones the next one.
     */
    private val SUB_IDLE_MS = 10_000L   // ab 2.35b9: 10 s (a page takes 1–3 s on the X2 and blocks touches meanwhile)
    internal val prebuiltSubs = LinkedHashSet<Int>()
    private val subPrebuildAuto: Int by lazy {
        val mc = (getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager)?.memoryClass ?: 128
        if (mc >= 256) 6 else if (mc >= 192) 4 else 2   // X2: 128 MB heap, 900 MB RAM
    }
    /** ab 2.35b7: set per display in HA (Screen.prebuildPages), -1 = automatic. */
    private val subPrebuildMax: Int get() = Screen.prebuildPages.takeIf { it >= 0 } ?: subPrebuildAuto
    private val subPrebuild: Runnable = object : Runnable {
        override fun run() {
            val views = config?.optJSONArray("views") ?: return
            if (viewIndex == SETTINGS_INDEX || isFinishing) return
            if (MemCare.idleMs() < SUB_IDLE_MS) { handler.postDelayed(this, SUB_IDLE_MS - MemCare.idleMs() + 200); return }
            if (prebuiltSubs.size >= subPrebuildMax) return
            // ab 2.35b8: a page costs ~10 MB Java heap; stop while the heap is 60 % full (X2: 128 MB) instead of risking OOM
            val rt = Runtime.getRuntime()
            fun heapUsed() = rt.totalMemory() - rt.freeMemory()
            if (heapUsed() > rt.maxMemory() * 6 / 10) {
                rt.gc()
                if (heapUsed() > rt.maxMemory() * 6 / 10) { Perf.log("prebuild", "stop heap=${heapUsed() shr 20}/${rt.maxMemory() shr 20} MB pages=${prebuiltSubs.size}"); return }
            }
            val todo = linkedSubs(views.optJSONObject(viewIndex)).firstOrNull { it !in pages } ?: return
            val v = views.optJSONObject(todo) ?: return
            Perf.log("prebuild", "sub view=$todo")
            pages[todo] = buildFor(todo, v)
            prebuiltSubs.add(todo)
            handler.postDelayed(this, 800)
        }
    }

    /** Sub pages of this dashboard the view links to (navigation_path relative or /dashboard/view), in order. */
    private fun linkedSubs(view: JSONObject?): List<Int> {
        val views = config?.optJSONArray("views") ?: return emptyList()
        val txt = view?.toString() ?: return emptyList()
        val out = LinkedHashSet<Int>()
        for (m in Regex("\"navigation_path\":\"([^\"?#]+)").findAll(txt)) {
            val path = m.groupValues[1].replace("\\/", "/")
            val key = if (path.startsWith("/")) path.trim('/').split('/').takeIf { it.size == 2 && it[0] == dashboard }?.get(1) else path
            key ?: continue
            val i = (0 until views.length()).firstOrNull { views.optJSONObject(it)?.optString("path") == key } ?: continue
            if (views.optJSONObject(i)?.optBoolean("subview") == true && i != viewIndex) out.add(i)
        }
        return out.toList()
    }

    /** Display an (oder zurück im Vordergrund): Seiten und Detail-Daten auffrischen. */
    private fun warmUp() {
        val views = config?.optJSONArray("views") ?: return
        Prefetch.view(panel, views.optJSONObject(viewIndex))
        for (i in neighbours()) pages[i]?.let { Prefetch.view(it.panel, views.optJSONObject(i)) }
        handler.removeCallbacks(prebuild); handler.postDelayed(prebuild, 400)
    }

    /**
     * Neuaufbau aus Hintergrund-Ereignissen (Theme, Übersetzungen, Symbole, Navigation …) zusammenfassen:
     * kommen mehrere kurz nacheinander (Start), wird nur einmal gebaut. Grund steht im Log (HaPanelPerf „render“).
     * Bedienung (Wechsel, Navigation) ruft render() weiter direkt auf.
     */
    private var pendingRebuild = false
    private val pendingWhy = LinkedHashSet<String>()
    private val renderLater = Runnable {
        val rb = pendingRebuild
        Perf.log("render", "rebuild=$rb why=${pendingWhy.joinToString(",")}")
        pendingRebuild = false; pendingWhy.clear()
        render(rb)
    }

    internal fun requestRender(why: String, rebuild: Boolean = true) {
        runOnUiThread {
            pendingRebuild = pendingRebuild || rebuild
            pendingWhy += why
            handler.removeCallbacks(renderLater); handler.postDelayed(renderLater, 150)
        }
    }

    internal fun render(rebuild: Boolean = false) {
        handler.removeCallbacks(renderLater)
        // ab 3.3.2b6 (#56): Einstellungsseite nur, solange die Zugriffsregel sie erlaubt (alle Wege führen hierher)
        if (viewIndex != SETTINGS_INDEX) SettingsLock.unlocked = false
        else if (configured && !SettingsLock.open(connected)) { viewIndex = firstMain() ?: 0; lastSwipeDir = 0 }
        // Theme des Dashboards (erste Ansicht mit `theme`) – ab Integration 0.18 statt Profil
        config?.optJSONArray("views")?.let { vs ->
            val t = (0 until vs.length()).asSequence().mapNotNull { vs.optJSONObject(it)?.optString("theme")?.takeIf { x -> x.isNotEmpty() } }.firstOrNull().orEmpty()
            if (Theme.setDashboardTheme(t)) { invalidatePages(); reportTheme() }
        }
        if (rebuild) invalidatePages()
        Bubble.popups.clear()
        status = null
        val root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        // ab 3.3.4b7 (Int#56): im sicheren Modus kein Dashboard (es hat die App abstürzen lassen), Verbindung bleibt
        val safe = configured && SafeMode.active(this)
        val cfg = if (safe) null else config
        if (!configured || cfg == null) {
            // ohne Dashboard (nicht eingerichtet, HA nie erreicht): Einstellungen links daneben, auch per Knopf
            if (viewIndex == SETTINGS_INDEX) {
                val frame = SwipeFrame(this) { d -> if (d > 0) { viewIndex = 0; render() } }
                frame.setBackgroundColor(C.BG)
                frame.addView(buildSettingsPage())
                addStatus(frame)
                setContentView(frame)
                return
            }
            // ab 3.3.2b6 (#56): eingerichtet, aber ohne Dashboard gilt die Zugriffsregel (nicht eingerichtet: immer)
            fun toSettings() { if (!configured) { viewIndex = SETTINGS_INDEX; render() } else openSettingsPage("ohne Dashboard") }
            val frame = SwipeFrame(this) { d -> if (d < 0) toSettings() }
            frame.setBackgroundColor(C.BG)
            frame.addView(root)
            if (!configured || SettingsLock.reachable(connected)) root.addView(makeButton(this, I18n.s(R.string.settings_settings)) { toSettings() },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(dpi(24), 0, 0, dpi(24)) })
            root.addView(TextView(this).apply {
                setTextColor(C.TEXT); textSize = 18f
                setPadding(dpi(24), dpi(24), dpi(24), dpi(24))
                text = if (!configured) "Nicht konfiguriert.\n\nadb shell am start -n $packageName/.MainActivity " +
                    "--es url http://<ha>:8123 --es token <token> --es dashboard <url_path>"
                else if (safe) I18n.s(R.string.safe_mode_text, dashboard)
                else layoutError?.let { "Dashboard „$dashboard“ lässt sich nicht laden:\n$it" } ?: "Lade Dashboard „$dashboard“ …"
            })
            if (safe) root.addView(makeButton(this, I18n.s(R.string.safe_mode_retry)) { SafeMode.leave(this, "Knopf am Display"); render(true) },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dpi(24), dpi(24)) })
            addStatus(root)
            setContentView(frame)
            return
        }
        val views = cfg.optJSONArray("views") ?: JSONArray()
        if (viewIndex >= views.length() || viewIndex < SETTINGS_INDEX) viewIndex = 0
        val settings = viewIndex == SETTINGS_INDEX
        // Startansicht: erste für diesen Benutzer sichtbare (HA view.visible); gezielt aufgerufene Ansichten zeigt HA trotzdem
        if (!settings && !viewExplicit && !viewVisible(views.optJSONObject(viewIndex))) (0 until views.length()).firstOrNull { viewVisible(views.optJSONObject(it)) }?.let { viewIndex = it }
        val view = (if (settings) null else views.optJSONObject(viewIndex)) ?: JSONObject()

        // Hintergrund im Theme der Ansicht (Option `theme`): lovelace-background, primary-background-color
        val bgSpec = Theme.withVars(Theme.themeVars(view.optString("theme"))) { Backdrop.spec(view.opt("background") ?: cfg.opt("background")) }
        Backdrop.prepare(this, bgSpec)
        val frame = SwipeFrame(this) { swipe(it) }
        frame.background = Backdrop.page(frame, bgSpec)
        frame.swipeEnabled = true   // ab 2.35b4: in a sub page swiping right goes back (MainSwipe.backSwipe)
        frame.canSwipe = { dir -> swipeTarget(dir) != null || backSwipe(dir) != null ||
            // ab 3.4.12b2: Einstellungen mit PIN – Wischen nach rechts auf der ersten Ansicht fragt nach der PIN (MainSwipe.dragEnd);
            // seit 3.4.8b3 (#101) verhinderte „ohne Ziel kein Gummiband“ genau dieses Wischen
            (dir < 0 && viewIndex == firstMain() && SettingsLock.pinNeeded(connected)) }   // ab 3.4.8b3 (#101): ohne Ziel kein Gummiband
        // vorgebaute Seite nehmen, sonst jetzt bauen; Seiten außerhalb von aktuell ± 1 freigeben
        if (navPending) { navPending = false; Debug.page(view.optString("path").ifEmpty { viewIndex.toString() }, pages[viewIndex] != null) }
        if (!settings && !view.optBoolean("subview")) lastMain = viewIndex
        val built = pages[viewIndex] ?: buildFor(viewIndex, view).also { pages[viewIndex] = it }
        panel = built.panel
        Bubble.popups.putAll(built.popups)
        // ab 2.35b4: recently opened sub pages stay built (an area page takes seconds on the X2), at most SUB_KEEP
        if (!settings && view.optBoolean("subview")) { recentSubs.remove(viewIndex); recentSubs.add(viewIndex); while (recentSubs.size > SUB_KEEP) recentSubs.remove(recentSubs.first()) }
        // pre-built sub pages stay while their view links to them (back on the Overview), the others go
        if (!settings && !view.optBoolean("subview")) prebuiltSubs.retainAll(linkedSubs(view).toSet())
        prebuiltSubs.removeAll(recentSubs)
        while (prebuiltSubs.size > subPrebuildMax) prebuiltSubs.remove(prebuiltSubs.last())
        val keep = neighbours().toSet() + viewIndex + recentSubs + prebuiltSubs
        for (k in pages.keys.toList()) if (k !in keep) pages.remove(k)?.panel?.clear()
        val page = built.page
        (page.parent as? android.view.ViewGroup)?.removeView(page)
        page.animate().cancel()
        page.translationX = 0f; page.alpha = 1f
        frame.addView(page)
        dragNb = null; dragDir = 0
        frame.onDrag = { dx -> dragMove(frame, page, dx) }
        frame.onDragEnd = { dx, vx -> dragEnd(frame, page, dx, vx) }
        frame.onPrime = { d -> dragPrime(frame, page, d) }
        frame.onRelease = { dragUnprime(frame, page) }
        // Kopfzeile wie HA (Schalter „Titelleiste“ der Integration, Dashboard kiosk_mode.hide_header)
        val headerOn = HeaderBar.wanted(cfg, prefs.getBoolean("header", true))
        WhoBadge.headerPx = if (headerOn) dpf(HeaderBar.heightDp()).toInt() else 0
        if (headerOn) {
            val hh = dpf(HeaderBar.heightDp()).toInt()
            page.setPadding(0, hh, 0, 0)
            // Titel wie hui-root: config.title, sonst Titel des Dashboards (Seitenleiste, get_panels)
            val hb = HeaderBar(this, views, viewIndex, { viewVisible(it) }, cfg.optString("title").ifEmpty { null } ?: NavInfo.panelTitle(dashboardId()),
                onSelect = { i -> if (i == SETTINGS_INDEX) openSettingsPage("Titelleiste") else { lastSwipeDir = 0; viewIndex = i; viewExplicit = true; navPending = true; render() } },
                onBack = { goBack(view) }, showSettings = SettingsLock.reachable(connected))
            // --bar-box-shadow bei gescrollter Seite (hui-root [scrolled]); Außenschatten als Ebene unter der Kopfzeile
            hb.shadowLayer()?.let { frame.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, hh + dpf(hb.shadowExtraDp()).toInt(), Gravity.TOP)) }
            frame.addView(hb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, hh, Gravity.TOP))
            firstScroll(page)?.let { sv ->
                val l = android.view.ViewTreeObserver.OnScrollChangedListener { hb.scrolled = sv.scrollY > 0 }
                hb.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnScrollChangedListener(l); hb.scrolled = sv.scrollY > 0 }
                    override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnScrollChangedListener(l) }
                })
            }
        } else {
            page.setPadding(0, 0, 0, 0)
            // without a header bar a sub page (or a dashboard shown for now) still needs a way back: a round back key top left
            // ab 3.3.6b6 (HP-150): je Display abschaltbar, wenn das Dashboard eigene Zurück-Knöpfe hat
            // je Unterseite abweichend (Integration: Unterseiten › Auswählen …); Pfad wie in HA: path, sonst Nummer der Ansicht
            val sub = view.optBoolean("subview")
            if ((sub || tempDashboard != null) && Screen.subBackFor(dashboard, if (sub) view.optString("path").ifEmpty { viewIndex.toString() } else null)) frame.addView(floatingBack { goBack(view) },
                FrameLayout.LayoutParams(dpf(44f).toInt(), dpf(44f).toInt(), Gravity.TOP or Gravity.START).apply { leftMargin = dpf(12f).toInt(); topMargin = dpf(12f).toInt() })
        }
        addStatus(frame)
        Debug.attach(frame)
        val tRender = android.os.SystemClock.uptimeMillis()
        setContentView(frame)
        Saver.reattachPageFx(this)  // ab 3.4.6b7: Glas-Wetter über dem Dashboard-Schoner bleibt obenauf
        SwipeNotch.adopt(frame)  // ab 2.01 (HP-068): Notch bleibt nach dem Umblättern stehen
        Perf.firstDraw(frame, "show view=$viewIndex", tRender)
        // gelesene Theme-Variablen wachsen mit dem Aufbau: Stand verzögert melden
        handler.removeCallbacks(reportLater); handler.postDelayed(reportLater, 3000)
        Prefetch.view(panel, view)
        handler.removeCallbacks(prebuild); handler.postDelayed(prebuild, 400)
        if (lastSwipeDir != 0) {
            page.translationX = lastSwipeDir * resources.displayMetrics.widthPixels * 0.25f
            page.alpha = 0.4f
            page.animate().translationX(0f).alpha(1f).setDuration(180)
                .setUpdateListener { Backdrop.invalidateGlass() }
                .withEndAction { Backdrop.invalidateGlass() }
                .start()
            lastSwipeDir = 0
        }
    }

    /** Seite einer Ansicht aufbauen (sichtbare Ansicht und Vorschau nutzen denselben Code). */
    private fun buildPage(view: JSONObject, p: Panel): LinearLayout =
        // Option `theme` an der Ansicht (hui-view): Variablen für alles darin
        Theme.withVars(Theme.themeVars(view.optString("theme"))) { buildPageInner(view, p) }

    /** Kurze Meldung (verschwindet nach ms), immer auch ins Log. */
    fun notify(text: String, ms: Long = 6000, error: Boolean = true) {
        AppLog.add(if (error) "Fehler: $text" else text)
        val s = status ?: return
        s.text = text
        s.setTextColor(if (error) 0xFFFFCDD2.toInt() else Color.WHITE)
        s.visibility = View.VISIBLE
        handler.removeCallbacks(hideStatus)
        handler.postDelayed(hideStatus, ms)
    }

    /** Stufen bei Ablehnung (invalid_format) durch ältere Integration: 4 = alles, 3 = ohne Zugangsart, 2 = ohne Schlüssel, 1 = ohne Netz/Übernahmen, 0 = ohne Fähigkeiten. */
    /** Integration nimmt „hardware“ an (ab 0.26.0); sonst bleibt es aus der Zustandsmeldung draußen. */
    internal var hardwareOk = false

    private val reportLater = Runnable { reportTheme() }
    private val healthLater = Runnable { reportHealth() }

    /** Bildschirm-Zustand und Übernahmen an die Integration (Entitäten „Bildschirm“ …). */
    private val reportScreen = Runnable {
        val c = client ?: return@Runnable
        if (deviceId.isEmpty()) return@Runnable
        Trace.flush()
        AppLog.resend()  // ab 3.1b7: vorgehaltene Zeilen „ausführlich“
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("screen", Screen.state())
            .put("takes_over", org.json.JSONArray(Stats.takesOver(this))).also { if (hardwareOk) it.put("hardware", Stats.hardware(this)) }) { _, _ -> }
    }

    /** Hardware-Zustand (HP-039/HP-040) als eigene Meldung: ältere Integration lehnt „hw“ ab, ohne andere Werte zu verlieren. */
    private var lastProvides = ""
    internal val reportHw = Runnable {
        val c = client ?: return@Runnable
        if (deviceId.isEmpty() || !hardwareOk) return@Runnable
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("hw", Hardware.state().also { h -> lastDrop?.let { h.put("last_drop", it) } })) { _, _ -> }
        // Fähigkeit neu erkannt (z. B. Näherung über gpio erst beim ersten Ereignis): Geräteangaben nachmelden
        val p = Hardware.provides().joinToString(",")
        if (p != lastProvides) { if (lastProvides.isNotEmpty()) { handler.removeCallbacks(reportScreen); handler.postDelayed(reportScreen, 300) }; lastProvides = p }
    }

    /** Messwerte alle 60 s an die Integration (ältere Integration lehnt „stats“ ab – Antwort wird ignoriert). */
    private val statsTick = object : Runnable {
        override fun run() {
            Thread { try { auth.keepAlive() } catch (_: Exception) {} }.start()
            if (client != null && deviceId.isNotEmpty()) Thread {
                val s = Stats.collect(applicationContext)
                handler.post { if (deviceId.isNotEmpty()) client?.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("stats", s)) { _, _ -> } }
            }.start()
            if (client != null && connected && deviceId.isNotEmpty()) { AdbCtl.markSeen(applicationContext); reportAdb(); Hardware.poll(); reportHw.run() }
            handler.postDelayed(this, 60_000)
        }
    }

    /** Theme-Stand an die Integration melden (Seite „Wanddisplays“); aeltere Integration kennt den Befehl nicht. */
    internal var lastThemeState = ""
    internal var lastHealth: String? = null

    // --- HaClient.Listener ---

    /** ab 1.97: letzte Trennung von HA {at, reason, offline_s}; geht mit dem Hardware-Zustand an die Integration. */
    internal var lastDrop: JSONObject? = null
    private var dropAt = 0L
    private var dropReason = ""
    private var dropSinceOn = -1L
    private var dropRssi = 0
    private var dropWifi: JSONObject? = null
    internal var screenOnAt = 0L

    override fun onConnection(text: String, ok: Boolean) {
        if (!ok && connected) {
            dropAt = System.currentTimeMillis(); dropReason = text.substringBefore(" – neu in")
            // ab 3.4.10a: Sekunden seit „Bildschirm an“ und WLAN-Empfang zum Zeitpunkt der Trennung (Verbindungsanalyse)
            dropSinceOn = if (screenOnAt > 0) (dropAt - screenOnAt) / 1000 else -1L
            dropRssi = Stats.wifiRssi(applicationContext) ?: 0
            dropWifi = Stats.wifiDetails(applicationContext)   // ab 3.4.11: Band, Geschwindigkeit, Access Point
        }
        if (ok && dropAt > 0) {
            lastDrop = JSONObject().put("at", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.ROOT).format(java.util.Date(dropAt)))
                .put("reason", dropReason).put("offline_s", (System.currentTimeMillis() - dropAt) / 1000)
                .also { d -> if (dropSinceOn >= 0) d.put("since_on", dropSinceOn); if (dropRssi < 0) d.put("rssi", dropRssi) }
                .also { d ->
                    // ab 3.4.11: WLAN beim Abbruch und danach – anderer Access Point = Roaming während des Abbruchs
                    dropWifi?.let { w -> w.optDouble("band").takeIf { !it.isNaN() }?.let { d.put("band", it) }; w.optInt("link_mbps").takeIf { it > 0 }?.let { d.put("link_mbps", it) }; w.optString("ap").takeIf { it.isNotEmpty() }?.let { d.put("ap", it) } }
                    Stats.wifiDetails(applicationContext)?.optString("ap")?.takeIf { it.isNotEmpty() }?.let { d.put("ap_after", it) }
                }
            dropAt = 0L
        }
        if (ok) {
            if (wasConnected && !connected) notify("Wieder verbunden", 3000, false) else AppLog.add("verbunden")
            wasConnected = true
        } else if (connected) {
            notify(I18n.s(R.string.conn_lost))
            AppLog.add("Grund: $text")  // ab 1.54: Ursache (z. B. Ping ohne Antwort, Zeitüberschreitung) im Protokoll
        } else if (text != I18n.s(R.string.connecting)) AppLog.add(text)
        connected = ok
        if (!ok) registered = false
        dot?.visibility = if (ok) View.GONE else View.VISIBLE
        SettingsUi.update()
        thermoConnection(ok)
        // ab 3.3.2b6 (#56): Regeln „nur offline“ hängen an der Verbindung
        if (SettingsLock.mode == "offline" || SettingsLock.mode == "offline_pin") { enforceSettingsLock(); if (viewIndex != SETTINGS_INDEX && configured) handler.post { render() } }
    }

    /** Name des HA-Benutzers (auth/current_user), gemerkt für den nächsten Start. */
    var userName: String? = null
        get() = field ?: prefs.getString("user_name", null)

    /** Fehler beim Laden des Dashboards, solange keins angezeigt wird (statt endlos „Lade …“, ab 2.35b2). */
    private var layoutError: String? = null

    override fun onError(text: String) {
        notify(text)
        if (text.startsWith("Dashboard:") && config == null) { layoutError = text.removePrefix("Dashboard:").trim(); render() }
    }

    override fun onReady() {
        val c = client ?: return
        c.request(JSONObject().put("type", "auth/current_user")) { ok, msg ->
            if (ok) { val uid = msg.optJSONObject("result")?.optString("id"); panels().forEach { it.userId = uid; it.tick() }
                // Name für die Variable `user` (Markdown); bei Änderung Seiten mit Vorlage neu aufbauen
                val un = msg.optJSONObject("result")?.optString("name")?.ifEmpty { null }
                if (un != userName) { userName = un; prefs.edit().putString("user_name", un).apply(); if (config?.toString()?.let { Regex("\\{\\{-?\\s*user\\b").containsMatchIn(it) } == true) render(true) } }
        }
        Icons.load(c)
        NavInfo.load(c)
        Theme.load(c) { visual ->
            prefs.edit().putString("theme_themes", Theme.themesJson()).putString("theme_selection", Theme.selectionJson()).apply()
            reportTheme()
            if (visual) requestRender("themes")
        }
        Registry.load(c) { changed -> if (changed && config != null) requestRender("registry") }
        subscribedIds = emptySet()
        if (background) layoutStale = true else {
            if (config != null) subscribeEntities()
            c.fetchLayout(dashboard)
            panels().forEach { it.resubscribe() }
            Saver.reconnected()
        }
        Prefetch.reset()
        warmedAfterConnect = false
        registerDevice(c)
    }

    override fun onLayout(config: JSONObject) {
        val json = config.toString()
        if (json == configJson && this.config != null) return
        configJson = json
        layoutError = null
        // ab 3.3.4b7 (Int#56): anderes/geändertes Dashboard als beim Absturz → normal versuchen; Kartenfehler gelten neu
        if (SafeMode.active(this) && SafeMode.changed(this, json)) SafeMode.leave(this, "Dashboard geändert")
        CardGuard.clear()
        if (tempDashboard == null) prefs.edit().putString("layout", json).apply()
        this.config = config
        Perf.log("render", "rebuild=true why=layout")
        render(true)
        subscribeEntities()
        tempView?.let { v -> tempView = null; navigate("/$dashboard/$v") }
    }

    /** ab 2.34: anderes Dashboard vorübergehend zeigen; target = url_path oder url_path/ansicht. */
    /**
     * ab 3.3.6b5 (HA-Panel#69): Aktion „url“ – Adresse im Browser des Geräts öffnen (keine eingebettete Webansicht);
     * ein Pfad ohne Schema gilt wie in HA relativ zur HA-Adresse. Ohne Browser ein Hinweis.
     */
    internal fun openUrl(url: String) {
        val u = url.trim()
        if (u.isEmpty()) return
        val abs = NavHistory.absoluteUrl(u, Images.baseUrl)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(abs)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AppLog.add("Adresse geöffnet: $abs")
        } catch (e: Exception) {
            AppLog.add("Adresse nicht zu öffnen ($abs): ${e.javaClass.simpleName}")
            Toast.makeText(this, I18n.s(R.string.url_no_browser, abs), Toast.LENGTH_LONG).show()
        }
    }

    internal fun openDashboard(target: String) {
        val parts = target.trim('/').split('/', limit = 2)
        val path = parts[0]
        val view = parts.getOrNull(1)?.ifEmpty { null }
        if (path.isEmpty()) return
        if (path == homeDashboard) {
            leaveTempDashboard()
            if (view != null) navigate("/$path/$view") else firstMain()?.let { lastSwipeDir = 0; viewIndex = it; viewExplicit = false; navPending = true; render() }
            return
        }
        if (path == tempDashboard) { if (view != null) navigate("/$path/$view"); return }
        AppLog.add("Dashboard vorübergehend: $path")
        Bubble.closePopup(); MoreInfo.current?.dismiss()
        // ab 2.35b9: keep the own dashboard's built pages while another one is shown, so going back is instant
        // (before, the Overview and all pre-built sub pages were rebuilt on every return: 2 s and more on the X2)
        if (tempDashboard == null && config != null) {
            homeStash = HomeStash(config, configJson, HashMap(pages), viewIndex, lastMain, LinkedHashSet(recentSubs), LinkedHashSet(prebuiltSubs), Theme.dashboardTheme())
            pages.clear(); recentSubs.clear(); prebuiltSubs.clear()
            handler.removeCallbacks(subPrebuild)
        }
        tempDashboard = path; tempView = view
        lastSwipeDir = 0; viewIndex = 0; viewExplicit = false
        client?.fetchLayout(path)
    }

    private fun floatingBack(onClick: () -> Unit): View = IconView(this, 24, false).apply {
        set("mdi:arrow-left", Theme.baseColor("primary-text-color") ?: android.graphics.Color.WHITE, false)
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Theme.baseColor("card-background-color")?.let { android.graphics.Color.argb(220, android.graphics.Color.red(it), android.graphics.Color.green(it), android.graphics.Color.blue(it)) } ?: android.graphics.Color.argb(200, 30, 30, 30))
        }
        elevation = dpf(4f)
        isClickable = true; setOnClickListener { onClick() }
    }

    /** Zurück zum eigenen Dashboard; true, wenn ein anderes gezeigt wurde. */
    internal fun leaveTempDashboard(): Boolean {
        if (tempDashboard == null) return false
        AppLog.add("Dashboard zurück: $homeDashboard")
        tempDashboard = null; tempView = null
        val st = homeStash; homeStash = null
        if (st != null && st.config != null) {
            invalidatePages()
            config = st.config; configJson = st.json
            Theme.setDashboardTheme(st.theme)
            pages.putAll(st.pages); recentSubs.addAll(st.recent); prebuiltSubs.addAll(st.prebuilt)
            lastMain = st.lastMain
            lastSwipeDir = 0; viewIndex = st.viewIndex; viewExplicit = false; navPending = true
            Perf.log("render", "restore home pages=${st.pages.size}")
            render(false)
        } else {
            loadCache()
            lastSwipeDir = 0; viewIndex = firstMain() ?: 0; viewExplicit = false; navPending = true
            render(true)
        }
        subscribeEntities()
        client?.fetchLayout(homeDashboard)
        return true
    }

    override fun onSubscriptionFailed(subId: Int, error: JSONObject) {
        if (Saver.agendaSubscriptionFailed(subId, error)) return
        if (panels().none { it.subscriptionFailed(subId, error) }) AppLog.add("Abo abgelehnt: " + error.optString("message").ifEmpty { error.optString("code", "?") })
    }

    /** Verzögert auf dem Hauptthread ausführen. */
    fun later(ms: Long, f: () -> Unit) { handler.postDelayed(f, ms) }

    /** Client gewollt beenden (Dashboard-/Konfigurationswechsel): kein „Verbindung getrennt“ beim Neuaufbau. */
    internal fun stopClient() {
        client?.stop(); client = null
        connected = false; wasConnected = false; registered = false
    }

    override fun onLayoutChanged(urlPath: String) {
        if (urlPath != dashboard) return
        if (background) layoutStale = true else client?.fetchLayout(dashboard)
    }

    /** Erste Zustände nach dem Verbinden: dann erst lohnt Vorladen (vorher sind keine Entitäten bekannt). */
    private var warmedAfterConnect = false

    override fun onChanged(ids: Set<String>) {
        panels().forEach { it.changed(ids) }
        // ab 2.13 (HP-096): neues Cover/Bild vorgemerkter Entitäten vorladen (auch für nicht gezeigte Seiten)
        if (::panel.isInitialized) ImagePreload.changed(panel, ids)
        if (!warmedAfterConnect && ids.isNotEmpty()) {
            warmedAfterConnect = true; handler.postDelayed({ warmUp() }, 1000)
            // Erste Zustände nach dem Verbinden: Seiten wurden vorher (ohne Zustände) gebaut und seit 1.29 nicht mehr neu
            // aufgebaut. Einzelne Texte behielten dabei die Breite vom leeren Zustand (Android 8). Seite ohne Neubau neu
            // einsetzen (wie ein Ansichtswechsel), das misst alles neu.
            requestRender("zustaende", rebuild = false)
        }
    }

    override fun onLatency(entityId: String, ms: Long) {
        Log.d(HaClient.TAG, "Latenz $entityId: $ms ms")
    }

    // --- ab 2.37b1: camera motion ---

    private var camDot: android.view.View? = null

    /** Small green dot top right while the camera runs (privacy: always visible, also over the screen saver). */
    private fun camIndicator(on: Boolean) {
        val decor = window?.decorView as? android.view.ViewGroup ?: return
        if (!on) { camDot?.let { decor.removeView(it) }; camDot = null; return }
        if (camDot != null) return
        val px = (8 * resources.displayMetrics.density).toInt()
        val dot = android.view.View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFF34C759.toInt()) }
            alpha = 0.8f
            contentDescription = "Kamera aktiv"
        }
        decor.addView(dot, android.widget.FrameLayout.LayoutParams(px, px, android.view.Gravity.TOP or android.view.Gravity.END).apply { setMargins(0, px / 2, px / 2, 0) })
        camDot = dot
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) MotionCam.permissionResult()
    }
}
