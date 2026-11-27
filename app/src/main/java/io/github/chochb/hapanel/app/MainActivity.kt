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

class MainActivity : Activity(), HaClient.Listener {
    var client: HaClient? = null
        private set
    private lateinit var panel: Panel
    private var config: JSONObject? = null
    fun dashboardConfig(): JSONObject? = config
    fun dashboardId(): String = dashboard
    private var configJson = ""
    private var viewIndex = 0
    private var subscribedIds: Set<String> = emptySet()
    private var deviceId = ""
    private var status: TextView? = null
    private var dot: View? = null
    private var connected = false
    private var wasConnected = false
    private var lastSwipeDir = 0
    private val hideStatus = Runnable { status?.visibility = View.GONE }
    private val refreshIcons = Runnable { panels().forEach { it.refreshAll() } }
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { panels().forEach { it.tick() }; handler.postDelayed(this, 30_000) }
    }

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    /** Schlüssel dieses Displays bei der Integration (Freigabe, ab Integration 0.15.0) – nie ins Log. */
    private val PANEL_KEY = "panel_key"
    private val url: String get() = prefs.getString("url", "") ?: ""
    private val dashboard: String get() = prefs.getString("dashboard", "") ?: ""
    private val auth by lazy { Auth(prefs) }
    private val configured: Boolean get() = url.isNotBlank() && auth.hasAccess && dashboard.isNotBlank()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashRestart.install(this)  // ab 1.66 (HP-060): nach Absturz selbst neu starten
        handler.postDelayed(statsTick, 15_000)
        AdbCtl.schedule(this)
        Screen.attach(this)
        Screen.onDensity = { handler.post { recreate() } }
        Screen.onChange = { handler.removeCallbacks(reportScreen); handler.postDelayed(reportScreen, 300) }
        // ab 1.57 (HP-039/HP-040): Sensoren, Relais, Tasten/Eingang
        Hardware.onChange = { handler.removeCallbacks(reportHw); handler.postDelayed(reportHw, 300) }
        Hardware.onEvent = { src, press -> handler.post { sendHwEvent(src, press) } }
        Hardware.start(applicationContext)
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
        if (Screen.onTouch(ev)) return true
        return super.dispatchTouchEvent(ev)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("dump", false)) { window.decorView.post { dump(window.decorView, 0) }; return }
        intent.getStringExtra("lang")?.let { I18n.force(it.trim()); client?.let { c -> Registry.load(c) { runOnUiThread { if (config != null) render(true) } } }; return }
        if (intent.getBooleanExtra("log", false)) { showLog(); return }
        // Debug „Vorladen“ schalten (adb … --ez debug true|false)
        if (intent.hasExtra("debug")) { setDebug(intent.getBooleanExtra("debug", false)); return }
        intent.getStringExtra("nav")?.let { navigate(it); return }
        // Diagnose Bildschirmschoner: --es screen on|off|state oder JSON wie von der Integration
        intent.getStringExtra("screen")?.let { v ->
            when (v) { "on" -> Screen.setOn(true); "off" -> Screen.setOn(false); "state" -> {}; else -> runCatching { Screen.configure(JSONObject(v)) } }
            AppLog.add("Bildschirm: ${Screen.state()}"); return
        }
        // Diagnose: Detail-Dialog einer Entität öffnen (adb … --es more_info light.x)
        intent.getStringExtra("more_info")?.let { id -> MoreInfo.show(panel, id); return }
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
                "time" -> HaPickers.time(this, 9, 30, android.text.format.DateFormat.is24HourFormat(this)) { _, _ -> }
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
        override fun onReceive(c: android.content.Context?, i: Intent?) { Screen.screenTurnedOn(); handler.postDelayed({ warmUp() }, 800) }
    }

    override fun onDestroy() {
        handler.removeCallbacks(statsTick)
        Hardware.onChange = null; Hardware.onEvent = null; Hardware.stop()
        Screen.detach()
        try { unregisterReceiver(screenOn) } catch (e: Exception) {}
        // seit HP-048 trennt onStop nicht mehr: hier beenden (auch bei recreate())
        stopClient()
        holdLocks(false); holdWifi(false)
        super.onDestroy()
    }

    override fun onResume() { super.onResume(); Autostart.visible = true }

    override fun onPause() {
        Autostart.visible = false; Autostart.hiddenSince = android.os.SystemClock.elapsedRealtime()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        holdWifi(true)
        leaveBackground()
        startClient()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        enterBackground()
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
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

    private fun loadCache() {
        prefs.getString("custom_icons", null)?.let { s -> try { CustomIcons.set(org.json.JSONObject(s)) } catch (_: Exception) {} }
        configJson = prefs.getString("layout", "") ?: ""
        config = try {
            if (configJson.isEmpty()) null else JSONObject(configJson)
        } catch (e: Exception) {
            Log.w(HaClient.TAG, "Layout-Cache defekt", e); null
        }
    }

    private fun startClient() {
        if (client != null || !configured) return
        Images.baseUrl = url
        client = HaClient(url, { force -> auth.accessToken(force) }, this).also { c ->
            c.onToken = { t -> Images.token = t }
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

    /** Diagnose: sichtbarer View-Baum ins Log (adb shell am start ... --ez dump true). */
    private fun dump(v: View, depth: Int) {
        if (v.visibility != View.VISIBLE) return
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        val t = (v as? TextView)?.text?.toString()?.replace("\n", " / ")
        val label = if (v is IconView) "icon" else if (t != null) "'$t'" else v.javaClass.simpleName
        if (v !is android.view.ViewGroup || depth < 6)
            Log.i("HaPanelDump", "  ".repeat(depth) + "$label [${loc[0]},${loc[1]} ${v.width}x${v.height}]")
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) dump(v.getChildAt(i), depth + 1)
    }

    // --- Navigation ---

    fun navigate(path: String) {
        if (path.startsWith("#")) {
            if (!Bubble.openPopup(path, panel)) Toast.makeText(this, "Pop-up $path nicht gefunden", Toast.LENGTH_SHORT).show()
            return
        }
        val parts = path.trim('/').split('/')
        if (parts.firstOrNull() != dashboard) return
        // wie HA/bubble-card: ein Pfad ohne #hash schließt ein offenes Pop-up
        Bubble.closePopup()
        val views = config?.optJSONArray("views") ?: return
        val key = parts.getOrNull(1)
        val idx = when {
            key == null -> (0 until views.length()).firstOrNull { viewVisible(views.optJSONObject(it)) } ?: 0
            key.toIntOrNull() != null -> key.toInt()
            else -> (0 until views.length()).firstOrNull { views.optJSONObject(it)?.optString("path") == key } ?: return
        }
        if (idx in 0 until views.length()) { lastSwipeDir = 0; viewIndex = idx; viewExplicit = key != null; navPending = true; render() }
    }

    /** Ansicht wurde gezielt (Pfad/Index) aufgerufen – dann auch zeigen, wenn sie für diesen Benutzer ausgeblendet ist (wie HA). */
    private var viewExplicit = false

    /** HA view.visible: false blendet aus, Liste von {user} zeigt die Ansicht nur diesen Benutzern. */
    private fun viewVisible(v: JSONObject?): Boolean {
        val vis = v?.opt("visible") ?: return true
        if (vis == false) return false
        val list = vis as? JSONArray ?: return true
        val uid = panel.userId ?: return true
        return (0 until list.length()).any { list.optJSONObject(it)?.optString("user") == uid }
    }

    /** Wischen: nur zwischen Ansichten, die keine Unteransicht sind. */
    /** Nächstes render() ist ein Seitenwechsel (für die Debug-Zählung). */
    private var navPending = false

    private fun setDebug(on: Boolean) {
        prefs.edit().putBoolean("debug", on).apply()
        Debug.set(on)
        if (on) handler.postDelayed({ runDebugCheck() }, 500)
    }

    /** Debug-Prüfung, sobald das Vorladen fertig ist: Nachbarn vorgebaut, Detail-Daten im Speicher. */
    private var debugCheckPending = false

    private fun runDebugCheck() {
        if (!Debug.enabled || debugCheckPending) return
        debugCheckPending = true
        Prefetch.whenIdle {
            debugCheckPending = false
            val views = config?.optJSONArray("views") ?: return@whenIdle
            fun name(i: Int) = views.optJSONObject(i)?.optString("path")?.ifEmpty { null } ?: i.toString()
            val nb = neighbours()
            val keys = ArrayList<String>()
            for (i in listOf(viewIndex) + nb) {
                val p = pages[i]?.panel ?: (if (i == viewIndex) panel else null) ?: continue
                val ids = LinkedHashSet<String>(); Visibility.collectEntities(views.optJSONObject(i), ids)
                for (id in ids) keys += Prefetch.keys(p, id)
            }
            val (ex, exUsers) = client?.extraStats ?: (0 to 0)
            Log.i("HaPanelLog", "Abos: Rückrufe ${panels().sumOf { it.binderCount }} in ${panels().size} Panels, Zusatz-Entitäten $ex ($exUsers Nutzer)")
            Debug.check(nb.map { name(it) }, pages.keys.map { name(it) }.toSet(), keys.distinct())
        }
    }

    /** Nächste Hauptansicht in Richtung dir (1 = rechts daneben, -1 = links), sonst null. */
    private fun swipeTarget(dir: Int): Int? {
        val views = config?.optJSONArray("views") ?: return null
        val main = (0 until views.length()).filter { views.optJSONObject(it)?.optBoolean("subview") != true && viewVisible(views.optJSONObject(it)) }
        val pos = main.indexOf(viewIndex)
        if (pos < 0) return null
        return main.getOrNull(pos + dir)
    }

    private fun swipe(dir: Int) {
        val next = swipeTarget(dir) ?: return
        lastSwipeDir = dir
        viewIndex = next
        navPending = true
        render()
    }

    // --- Wischen mit dem Finger: aktuelle Seite und vorgebaute Nachbarseite gehen mit, beim Loslassen einrasten oder zurück ---

    private var dragNb: View? = null
    private var dragDir = 0

    private fun dragMove(frame: FrameLayout, page: View, dx: Float) {
        val w = frame.width.toFloat().takeIf { it > 0 } ?: return
        val dir = if (dx < 0) 1 else -1
        if (dragDir != dir) {
            dragNb?.let { it.animate().cancel(); it.setLayerType(View.LAYER_TYPE_NONE, null); frame.removeView(it) }
            dragNb = null; dragDir = dir
            val nb = swipeTarget(dir)?.let { pages[it]?.page }
            if (nb != null) {
                (nb.parent as? android.view.ViewGroup)?.removeView(nb)
                nb.setPadding(0, page.paddingTop, 0, 0); nb.alpha = 1f
                frame.addView(nb, frame.indexOfChild(page) + 1)
                nb.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                dragNb = nb
            }
        }
        page.animate().cancel()
        // Seiten als Hardware-Ebene verschieben: ganzer Bildschirm neu zeichnen kostet auf dem X2 ~45 ms GPU,
        // eine Ebene verschieben nicht. Glas bleibt dabei an der Karte (Ausschnitt erst nach dem Wischen korrigiert).
        if (page.layerType != View.LAYER_TYPE_HARDWARE) page.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        // ohne Nachbarn (Rand oder noch nicht vorgebaut) nur angedeutet
        val x = if (dragNb == null) dx * 0.25f else dx.coerceIn(-w, w)
        page.translationX = x
        dragNb?.translationX = x + dir * w
    }

    private fun dragLayersOff(vararg vs: View?) {
        for (v in vs) v?.setLayerType(View.LAYER_TYPE_NONE, null)
        Backdrop.invalidateGlass()
    }

    private fun dragEnd(frame: FrameLayout, page: View, dx: Float, vx: Float) {
        val w = frame.width.toFloat().takeIf { it > 0 } ?: return
        val dir = if (dx < 0) 1 else -1
        val nb = dragNb
        val target = swipeTarget(dir)
        val fling = ViewConfiguration.get(this).scaledMinimumFlingVelocity * 8f
        val go = nb != null && target != null && dragDir == dir && dx != 0f &&
            (abs(dx) > w * 0.18f || (abs(vx) > fling && (vx < 0) == (dx < 0)))
        dragNb = null; dragDir = 0
        if (go && nb != null && target != null) {
            val dur = (240f * (w - abs(dx)) / w).toLong().coerceIn(90L, 240L)
            page.animate().translationX(-dir * w).setDuration(dur).setUpdateListener(null).start()
            nb.animate().translationX(0f).setDuration(dur).setUpdateListener(null).withEndAction {
                dragLayersOff(page, nb)
                lastSwipeDir = 0; viewIndex = target; navPending = true; render()
            }.start()
        } else {
            page.animate().translationX(0f).setDuration(180).setUpdateListener(null).withEndAction { dragLayersOff(page) }.start()
            nb?.animate()?.translationX(dir * w)?.setDuration(180)?.setUpdateListener(null)?.withEndAction { dragLayersOff(nb); frame.removeView(nb) }?.start()
        }
    }

    /** Diagnose: Ziehen über 300 ms bis 45 % (next/prev) bzw. 10 % (back, springt zurück), dann loslassen. */
    private fun swipeTest(kind: String) {
        val frame = window.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? SwipeFrame ?: return
        val page = frame.getChildAt(0) ?: return
        val sign = if (kind == "prev") 1f else -1f
        val to = sign * frame.width * (if (kind == "back") 0.10f else 0.45f)
        android.animation.ValueAnimator.ofFloat(0f, to).apply {
            duration = 300
            addUpdateListener { dragMove(frame, page, it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { dragEnd(frame, page, to, 0f) }
            })
            start()
        }
    }

    private fun showLog() {
        val tv = TextView(this).apply {
            text = AppLog.tail(200).ifEmpty { "(leer)" }; textSize = 11f; setTextColor(C.TEXT)
            typeface = android.graphics.Typeface.MONOSPACE; setPadding(dpi(12), dpi(12), dpi(12), dpi(12))
        }
        val d = HaDialog(this, I18n.s(R.string.log_title), heightFraction = 0.85f)
        d.content.addView(tv)
        d.footerAction(I18n.s(R.string.close), true) { d.dismiss() }
        d.show()
        (d.content.parent as? ScrollView)?.post { (d.content.parent as ScrollView).fullScroll(View.FOCUS_DOWN) }
    }

    // --- Rendern ---

    /**
     * Vorgebaute Seiten: aktuelle Ansicht und ihre Nachbarn (Wischen) mit eigenem Panel – Zustände, Bilder,
     * Diagramme und Abos laufen schon, bevor man hinwischt. rebuild = Inhalt hat sich geändert (Layout, Theme …).
     */
    private class Built(val panel: Panel, val page: LinearLayout, val popups: Map<String, JSONObject>)
    private val pages = HashMap<Int, Built>()

    /** Alle lebenden Panels (aktuelle und vorgebaute Seiten). */
    private fun panels(): List<Panel> = (pages.values.map { it.panel } + panel).distinct()

    private fun invalidatePages() {
        for (b in pages.values) b.panel.clear()
        pages.clear()
        handler.removeCallbacks(prebuild)
    }

    /** Seite einer Ansicht bauen (eigenes Panel, Pop-ups der Seite getrennt merken). */
    private fun buildFor(index: Int, view: JSONObject): Built {
        val saved = HashMap(Bubble.popups)
        Bubble.popups.clear()
        val p = Panel(this).apply { userId = panel.userId }
        val t0 = android.os.SystemClock.uptimeMillis()
        try {
            val page = buildPage(view, p)
            // Leistungsmessung (hapanel-dev perf): Aufbauzeit je Ansicht im Hauptthread
            Perf.log("build", "view=$index ms=${android.os.SystemClock.uptimeMillis() - t0}")
            return Built(p, page, HashMap(Bubble.popups))
        } finally { Bubble.popups.clear(); Bubble.popups.putAll(saved) }
    }

    /** Letzte Hauptansicht (keine Unteransicht): Ziel von „Zurück“, bleibt samt Nachbarn vorgebaut. */
    private var lastMain = 0

    /** Nachbarn der aktuellen Ansicht (wie beim Wischen); in einer Unteransicht die zuletzt besuchte Hauptansicht und ihre Nachbarn. */
    private fun neighbours(): List<Int> = neighboursOf(viewIndex)

    private fun neighboursOf(index: Int): List<Int> {
        val views = config?.optJSONArray("views") ?: return emptyList()
        if (views.optJSONObject(index)?.optBoolean("subview") == true)
            return if (lastMain != index) listOf(lastMain) + neighboursOf(lastMain).filter { it != index } else emptyList()
        val main = (0 until views.length()).filter { views.optJSONObject(it)?.optBoolean("subview") != true && viewVisible(views.optJSONObject(it)) }
        val pos = main.indexOf(index)
        if (pos < 0) return emptyList()
        return listOfNotNull(main.getOrNull(pos - 1), main.getOrNull(pos + 1))
    }

    /** Nachbarseiten nacheinander vorbauen (je eine pro Durchlauf, damit die Anzeige flüssig bleibt) und Daten vorladen. */
    private val prebuild: Runnable = object : Runnable {
        override fun run() {
            val views = config?.optJSONArray("views") ?: return
            val todo = neighbours().firstOrNull { it !in pages } ?: run { runDebugCheck(); return }
            val v = views.optJSONObject(todo) ?: return
            pages[todo] = buildFor(todo, v)
            Prefetch.view(pages[todo]!!.panel, v)
            handler.postDelayed(this, 250)
        }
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

    private fun requestRender(why: String, rebuild: Boolean = true) {
        runOnUiThread {
            pendingRebuild = pendingRebuild || rebuild
            pendingWhy += why
            handler.removeCallbacks(renderLater); handler.postDelayed(renderLater, 150)
        }
    }

    private fun render(rebuild: Boolean = false) {
        handler.removeCallbacks(renderLater)
        // Theme des Dashboards (erste Ansicht mit `theme`) – ab Integration 0.18 statt Profil
        config?.optJSONArray("views")?.let { vs ->
            val t = (0 until vs.length()).asSequence().mapNotNull { vs.optJSONObject(it)?.optString("theme")?.takeIf { x -> x.isNotEmpty() } }.firstOrNull().orEmpty()
            if (Theme.setDashboardTheme(t)) { invalidatePages(); reportTheme() }
        }
        if (rebuild) invalidatePages()
        Bubble.popups.clear()
        status = null
        val root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        val cfg = config
        if (!configured || cfg == null) {
            root.addView(TextView(this).apply {
                setTextColor(C.TEXT); textSize = 18f
                setPadding(dpi(24), dpi(24), dpi(24), dpi(24))
                text = if (!configured) "Nicht konfiguriert.\n\nadb shell am start -n $packageName/.MainActivity " +
                    "--es url http://<ha>:8123 --es token <token> --es dashboard <url_path>"
                else "Lade Dashboard „$dashboard“ …"
            })
            addStatus(root)
            setContentView(root)
            return
        }
        val views = cfg.optJSONArray("views") ?: JSONArray()
        if (viewIndex >= views.length()) viewIndex = 0
        // Startansicht: erste für diesen Benutzer sichtbare (HA view.visible); gezielt aufgerufene Ansichten zeigt HA trotzdem
        if (!viewExplicit && !viewVisible(views.optJSONObject(viewIndex))) (0 until views.length()).firstOrNull { viewVisible(views.optJSONObject(it)) }?.let { viewIndex = it }
        val view = views.optJSONObject(viewIndex) ?: JSONObject()

        // Hintergrund im Theme der Ansicht (Option `theme`): lovelace-background, primary-background-color
        val bgSpec = Theme.withVars(Theme.themeVars(view.optString("theme"))) { Backdrop.spec(view.opt("background") ?: cfg.opt("background")) }
        Backdrop.prepare(this, bgSpec)
        val frame = SwipeFrame(this) { swipe(it) }
        frame.background = Backdrop.page(frame, bgSpec)
        frame.swipeEnabled = view.optBoolean("subview") != true
        // vorgebaute Seite nehmen, sonst jetzt bauen; Seiten außerhalb von aktuell ± 1 freigeben
        if (navPending) { navPending = false; Debug.page(view.optString("path").ifEmpty { viewIndex.toString() }, pages[viewIndex] != null) }
        if (!view.optBoolean("subview")) lastMain = viewIndex
        val built = pages[viewIndex] ?: buildFor(viewIndex, view).also { pages[viewIndex] = it }
        panel = built.panel
        Bubble.popups.putAll(built.popups)
        val keep = neighbours().toSet() + viewIndex
        for (k in pages.keys.toList()) if (k !in keep) pages.remove(k)?.panel?.clear()
        val page = built.page
        (page.parent as? android.view.ViewGroup)?.removeView(page)
        page.animate().cancel()
        page.translationX = 0f; page.alpha = 1f
        frame.addView(page)
        dragNb = null; dragDir = 0
        frame.onDrag = { dx -> dragMove(frame, page, dx) }
        frame.onDragEnd = { dx, vx -> dragEnd(frame, page, dx, vx) }
        // Kopfzeile wie HA (Schalter „Titelleiste“ der Integration, Dashboard kiosk_mode.hide_header)
        if (HeaderBar.wanted(cfg, prefs.getBoolean("header", true))) {
            val hh = dpf(HeaderBar.heightDp()).toInt()
            page.setPadding(0, hh, 0, 0)
            // Titel wie hui-root: config.title, sonst Titel des Dashboards (Seitenleiste, get_panels)
            val hb = HeaderBar(this, views, viewIndex, { viewVisible(it) }, cfg.optString("title").ifEmpty { null } ?: NavInfo.panelTitle(dashboardId()),
                onSelect = { i -> lastSwipeDir = 0; viewIndex = i; viewExplicit = true; navPending = true; render() },
                onBack = { goBack(view) })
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
        } else page.setPadding(0, 0, 0, 0)
        addStatus(frame)
        Debug.attach(frame)
        val tRender = android.os.SystemClock.uptimeMillis()
        setContentView(frame)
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

    /** Erste ScrollView (senkrecht) in einer Seite. */
    private fun firstScroll(v: View): android.widget.ScrollView? {
        if (v is android.widget.ScrollView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) firstScroll(v.getChildAt(i))?.let { return it }
        return null
    }

    /** Seite einer Ansicht aufbauen (sichtbare Ansicht und Vorschau nutzen denselben Code). */
    private fun buildPage(view: JSONObject, p: Panel): LinearLayout =
        // Option `theme` an der Ansicht (hui-view): Variablen für alles darin
        Theme.withVars(Theme.themeVars(view.optString("theme"))) { buildPageInner(view, p) }

    private fun buildPageInner(view: JSONObject, p: Panel): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        // Breite wie hui-sections-view: Rand 32 (8 bis 600 dp), Abschnitte 320..500 dp, Abstand 32,
        // Anzahl begrenzt durch max_columns (Standard 4) und die Summe der column_span
        // dp-Breite aus Pixeln und App-Dichte (configuration.screenWidthDp bleibt bei der Systemdichte)
        val wDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        // Theme: --ha-view-sections-column-gap (32), -narrow-column-gap (8, bis 600 dp), -column-min-width (320), -column-max-width (500)
        val colGap = (if (wDp <= 600) Theme.px("ha-view-sections-narrow-column-gap") ?: 8f else Theme.px("ha-view-sections-column-gap") ?: 32f).toInt()
        val colMin = (Theme.px("ha-view-sections-column-min-width") ?: 320f).toInt().coerceAtLeast(1)
        val colMax = (Theme.px("ha-view-sections-column-max-width") ?: 500f).toInt().coerceAtLeast(colMin)
        val secs = view.optJSONArray("sections")
        val spanSum = secs?.let { a -> (0 until a.length()).sumOf { i -> a.optJSONObject(i)?.optInt("column_span", 1)?.coerceAtLeast(1) ?: 0 } } ?: 0
        val fit = ((wDp + colGap) / (colMin + colGap)).coerceIn(1, view.optInt("max_columns", 4).coerceAtLeast(1))
        val colCount = if (spanSum > 0) minOf(fit, spanSum) else 1
        val contentW = minOf(wDp - 2 * colGap, colCount * colMax + (colCount - 1) * colGap)
        val side = if (secs == null) 12 else ((wDp - contentW) / 2).coerceAtLeast(colGap)
        val col = ShadowHost(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(side), 0, dpi(side), 0)
        }
        fun add(v: View, top: Int = 8) = col.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(top) })
        // Abstände wie hui-sections-view: Kopf mit padding-top row-gap, Raster mit padding row-gap oben/unten
        // und row-gap zwischen den Abschnitten (--ha-view-sections-row-gap, Standard 24px)
        val rowGap = (Theme.px("ha-view-sections-row-gap") ?: 24f).toInt()
        var headerFirst = true
        fun addHead(v: View) { add(v, if (headerFirst) rowGap else 8); headerFirst = false }

        val header = view.optJSONObject("header")
        val badges = view.optJSONArray("badges")
        val badgesTop = header?.optString("badges_position") == "top"
        fun addBadges() { if (badges != null && badges.length() > 0) addHead(Badges.row(badges, p)) }
        if (badgesTop) addBadges()
        // header.layout (Standard center, hui-view-header): Kopfkarte mit --card-text-align: center
        val headCenter = (header?.optString("layout")?.ifEmpty { null } ?: "center") == "center"
        header?.optJSONObject("card")?.let { c ->
            Theme.withVars(if (headCenter) mapOf("card-text-align" to "center") else mapOf("card-text-align" to "start")) { Cards.create(c, p) }?.let { addHead(it) } }
        if (!badgesTop) addBadges()

        val footers = ArrayList<Pair<View, JSONObject>>()
        p.footerHost = { v, c -> footers += v to c }
        secs?.let { a ->
            // zeilenweise wie das CSS-Grid in HA (align-items: flex-start), Breiten in Pixeln exakt
            val innerPx = resources.displayMetrics.widthPixels - 2 * dpi(side)
            val gapPx = dpi(colGap)
            val colPx = (innerPx - (colCount - 1) * gapPx) / colCount.toFloat()
            var row: LinearLayout? = null
            var used = 0
            for (i in 0 until a.length()) {
                val s = a.optJSONObject(i) ?: continue
                // Option `theme` am Abschnitt (hui-section wendet sie wie an Karten an)
                // HA hui-grid-section: --grid-column-count = 12 × column_span (begrenzt auf die Spalten der Ansicht)
                val gridCols = 12 * s.optInt("column_span", 1).coerceIn(1, colCount)
                val g = Theme.withVars(Theme.themeVars(s.optString("theme"))) { SectionGrid(this, gridCols).also { Cards.addAll(it, s.optJSONArray("cards"), p) } }
                p.visibility(g, s.optJSONArray("visibility"), null)
                // wie hui-section: Abschnitt ausblenden, wenn alle Karten ausgeblendet sind (oder keine darstellbar ist).
                // Ausnahme: Abschnitt mit Bubble-Pop-ups ohne andere Karten – in HA bleibt er mit Höhe 0 stehen (Pop-up-Karten
                // sind nicht „hidden“), sein Abstand zählt mit (HA-Messung 21.11.2026: +24 px)
                val cs = s.optJSONArray("cards")
                val onlyPopups = cs != null && cs.length() > 0 && g.childCount == 0 &&
                    (0 until cs.length()).all { cs.optJSONObject(it)?.optString("card_type") == "pop-up" }
                g.hideWhenEmpty = !onlyPopups
                if (colCount == 1) { add(g, rowGap); continue }
                val span = s.optInt("column_span", 1).coerceIn(1, colCount)
                var r = row
                if (r == null || used + span > colCount) {
                    r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
                    add(r, rowGap); row = r; used = 0
                }
                val wPx = (colPx * span + gapPx * (span - 1)).toInt()
                r.addView(g, LinearLayout.LayoutParams(wPx, WRAP).apply { if (used > 0) marginStart = gapPx })
                used += span
            }
        }
        // Panel-Ansicht mit Karte „map“: Karte füllt die Ansicht (hui-panel-view, Höhe 100 %), ohne Bildlauf
        val panelCard = view.optJSONArray("cards")?.optJSONObject(0)?.takeIf { view.optString("type") == "panel" && it.optString("type") == "map" }
        if (panelCard == null) view.optJSONArray("cards")?.takeIf { it.length() > 0 }?.let { cards ->
            val g = SectionGrid(this)
            Cards.addAll(g, cards, p, full = true)
            add(g, 12)
        }
        val footer = view.optJSONObject("footer")?.optJSONObject("card")?.let { c -> Cards.create(c, p) }
        p.footerHost = null

        col.setPadding(col.paddingLeft, 0, col.paddingRight, dpi(rowGap))
        scroll.addView(col)
        val holder = FrameLayout(this)
        // hui-panel-view: Karte randlos, ohne Rundung und Rahmen
        val panelView = panelCard?.let { Cards.create(it, p) }?.also { v ->
            v.background = null
            (v as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) (g.getChildAt(i) as? MapCardView)?.clipToOutline = false }
        }
        if (panelView != null) holder.addView(panelView, FrameLayout.LayoutParams(MATCH, MATCH))
        else holder.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        page.addView(holder, LinearLayout.LayoutParams(MATCH, 0, 1f))
        // Bubble sub-buttons footer_mode: unten schwebend; Breite footer_full_width (Rand 8 schmal bzw. 4) oder footer_width
        // (Standard 500, unter 600 dp ganze Breite), höchstens Breite − 16; bottom footer_bottom_offset (16).
        // Platz am Ende der Seite wie applyFooterPadding (Höhe + Abstand).
        for ((fv, fc) in footers) {
            val narrow = wDp < 600
            val maxW = wDp - 16
            val wFoot = when {
                fc.optBoolean("footer_full_width") -> if (narrow) maxW else wDp - 8
                else -> minOf(fc.optInt("footer_width", if (narrow) wDp else 500), maxW)
            }
            val off = fc.optInt("footer_bottom_offset", 16)
            holder.addView(fv, FrameLayout.LayoutParams(dpi(wFoot), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dpi(off) })
            fv.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, dpi(rowGap) + (b - t) + dpi(off)) }
        }
        footer?.let {
            // Fußzeile wie hui-view-footer: hoechstens max_width (Standard 600), mittig, Rand 8 oben/unten; „sticky“
            // (bottom: row-gap 8): steht im Fluss nach den Abschnitten und bleibt beim Scrollen am unteren Rand über dem Inhalt
            val fW = minOf(view.optJSONObject("footer")?.optInt("max_width", 600) ?: 600, wDp - 2 * colGap)
            val fSide = ((wDp - fW) / 2).coerceAtLeast(colGap)
            val box = FrameLayout(this).apply { setPadding(dpi(fSide), dpi(8), dpi(fSide), dpi(8)) }
            box.addView(it, FrameLayout.LayoutParams(MATCH, WRAP))
            holder.addView(box, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
            // wie hui-sections-view: Seite mindestens so hoch wie der Bildschirm, Fußzeile am Ende (Füller dazwischen)
            col.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))
            val spacer = View(this)
            col.addView(spacer, LinearLayout.LayoutParams(MATCH, 0))
            col.setPadding(col.paddingLeft, col.paddingTop, col.paddingRight, 0)
            // sticky bottom: var(--row-gap), in hui-sections-view = --ha-view-sections-row-gap (24)
            val bottomGap = dpi(rowGap)
            fun place() {
                if (spacer.layoutParams.height != box.height) { spacer.layoutParams = spacer.layoutParams.apply { height = box.height }; return }
                val flow = col.top + spacer.top - scroll.scrollY
                val stuck = holder.height - box.height - bottomGap
                box.translationY = minOf(flow, stuck).toFloat()
            }
            scroll.setOnScrollChangeListener { _, _, _, _, _ -> place() }
            box.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
            holder.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
            col.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        }
        return page
    }

    private fun addStatus(root: FrameLayout) {
        val st = TextView(this).apply {
            textSize = 13f; setTextColor(Color.WHITE)
            background = roundBg(0xE6303540.toInt(), dpf(10f))   // Toast wie HA: unabhängig vom Theme
            setPadding(dpi(14), dpi(8), dpi(14), dpi(8))
            visibility = View.GONE
        }
        root.addView(st, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dpi(80); marginStart = dpi(16); marginEnd = dpi(16)
        })
        status = st
        val d = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFFE53935.toInt()) }
            visibility = if (connected) View.GONE else View.VISIBLE
            setOnLongClickListener { showLog(); true }
        }
        root.addView(d, FrameLayout.LayoutParams(dpi(12), dpi(12), Gravity.TOP or Gravity.END).apply { topMargin = dpi(6); marginEnd = dpi(6) })
        dot = d
    }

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
    private var hardwareOk = false

    private fun registerDevice(c: HaClient, withCaps: Boolean = true, level: Int = if (withCaps) 5 else 0) {
        val dm = resources.displayMetrics
        val id = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "unbekannt"
        val name = prefs.getString("name", "")?.ifEmpty { null } ?: "${android.os.Build.MODEL} · $dashboard"
        val payload = JSONObject().put("type", "hapanel/device/subscribe").put("device_id", id).put("name", name)
            .put("model", android.os.Build.MODEL).put("width", dm.widthPixels).put("height", dm.heightPixels)
            .put("density", dm.density.toDouble()).put("app_version", BuildConfigLite.VERSION).put("dashboard", dashboard)
        deviceId = id
        if (withCaps) payload.put("theme", Theme.stateJson())   // ab Integration 0.7.0; aeltere lehnt ab -> ohne erneut
        if (level >= 2) payload.put("network", Stats.network()).put("takes_over", org.json.JSONArray(Stats.takesOver(this)))   // ab Integration 0.9.0
        if (level >= 5) payload.put("hardware", Stats.hardware(this))   // ab Integration 0.26.0 (ältere lehnt ab -> Stufe tiefer)
        hardwareOk = false
        // ab Integration 0.15.0: Schlüssel des Displays ("" = noch keiner; die Integration gibt ihn bei Freigabe aus)
        if (level >= 3) payload.put("key", prefs.getString(PANEL_KEY, "") ?: "")
        // ab Integration 0.18: Zugangsart, damit die Integration einen Refresh-Token ausstellt bzw. prüft
        if (level >= 4) payload.put("login", JSONObject().put("type", when { !auth.usesRefresh -> "token"; auth.broken -> "broken"; else -> "refresh" })
            .put("client_id", auth.clientId).put("hash", auth.refreshHash()))
        if (withCaps) try { payload.put("capabilities", Capabilities.build(this)) } catch (e: Exception) { AppLog.add("Faehigkeiten nicht lesbar: ${e.message}") }
        c.subscribe(payload, onResult = { ok, msg ->
            // aeltere Integration kennt "capabilities" nicht: ohne erneut anmelden
            if (!ok && withCaps && msg.optJSONObject("error")?.optString("code") == "invalid_format") {
                AppLog.add(when { level >= 5 -> "Integration kennt Geraeteangaben nicht - Anmeldung ohne"; level >= 4 -> "Integration kennt Zugangsart nicht - Anmeldung ohne"; level >= 3 -> "Integration kennt Schluessel nicht - Anmeldung ohne"; level >= 2 -> "Integration kennt Netz/Uebernahmen nicht - Anmeldung ohne"; else -> "Integration kennt Faehigkeiten nicht - Anmeldung ohne" })
                handler.post { if (client === c && connected) { if (level >= 2) registerDevice(c, true, level - 1) else registerDevice(c, false) } }
                return@subscribe
            }
            val result = msg.optJSONObject("result")
            // Schlüssel beim Übergang eines bekannten Displays (Integration 0.15.0)
            result?.optString("key")?.ifEmpty { null }?.let { k -> prefs.edit().putString(PANEL_KEY, k).commit(); AppLog.add("Schluessel von der Integration erhalten") }
            // noch nicht freigegeben: kein Gerät, keine Aufträge – auf das Ereignis „approved“ warten
            if (ok && result?.optBoolean("pending") == true) {
                val text = if (result.optString("reason") == "key") "Anmeldung ohne gültigen Schlüssel – in Home Assistant unter Einstellungen → Reparaturen freigeben"
                    else "Wartet auf Freigabe in Home Assistant (Einstellungen → Reparaturen)"
                runOnUiThread { notify(text, 120_000, error = false) }
                return@subscribe
            }
            if (ok && level >= 5) { hardwareOk = true; handler.postDelayed(reportHw, 1000) }
            AppLog.add(if (ok) "bei der Integration angemeldet" else "Integration nicht verfuegbar: ${msg.optJSONObject("error")?.optString("message")}")
            if (ok) loadCustomIcons(c)
            // Hell/Dunkel je Display (ab Integration 0.18)
            result?.optString("mode")?.ifEmpty { null }?.let { m -> applyMode(m) }
            // Grundtheme je Display (ab Integration 0.23)
            result?.takeIf { it.has("theme") }?.let { r -> applyProfileTheme(r.optString("theme")) }
            // Titelleiste je Display (ab Integration 0.22)
            result?.takeIf { it.has("header") }?.let { r -> applyHeader(r.optBoolean("header", true)) }
            // Schalter „Dunkelmodus“ der Integration (ab 0.8.2) steht in der Anmeldeantwort
            msg.optJSONObject("result")?.takeIf { it.has("night") }?.let { applyNight(c, it.optBoolean("night"), null) }
            // Bildschirm: gespeicherte Einstellungen der Integration übernehmen, dann Zustand melden (ab Integration 0.10)
            msg.optJSONObject("result")?.takeIf { it.has("screen") }?.let { r -> runOnUiThread { Screen.configure(r.optJSONObject("screen") ?: JSONObject()) } }
            // HA laedt eigene Integrationen nach dem Start verzoegert: spaeter erneut versuchen
            if (!ok) handler.postDelayed({ if (client === c && connected) registerDevice(c) }, 30_000)
        }) { ev ->
            when (ev.optString("type")) {
                // Freigabe in HA: Schlüssel speichern und damit neu anmelden
                "approved" -> {
                    prefs.edit().putString(PANEL_KEY, ev.optString("key")).commit()
                    AppLog.add("In Home Assistant freigegeben")
                    handler.post { if (client === c && connected) { runOnUiThread { notify("In Home Assistant freigegeben", 4000, error = false) }; registerDevice(c) } }
                }
                "rejected" -> runOnUiThread { notify("In Home Assistant abgelehnt") }
                "set_mode" -> applyMode(ev.optString("mode"))
                "set_header" -> applyHeader(ev.optBoolean("show", true))
                "set_theme" -> applyProfileTheme(ev.optString("theme"))
                // neuer Zugang (Refresh-Token) von der Integration; die laufende Verbindung bleibt, die nächste nutzt ihn
                "set_login" -> {
                    val rt = ev.optString("refresh_token"); val cid = ev.optString("client_id")
                    val ok = rt.isNotEmpty() && cid.isNotEmpty()
                    if (ok) { auth.setLogin(rt, cid); AppLog.add("Neuer Zugang von der Integration") }
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
                }
                "set_dashboard" -> setDashboard(ev)
                "set_night" -> setNight(ev)
                "icons_updated" -> loadCustomIcons(c)
                // ab 1.54 (HP-047): adb ein/aus auf Auftrag der Integration, danach Zustand melden
                "set_adb" -> {
                    val ok = AdbCtl.set(this, ev.optBoolean("enabled"))
                    AppLog.add("adb " + (if (ev.optBoolean("enabled")) "ein" else "aus") + (if (ok) "" else " – nicht erlaubt"))
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
                    handler.postDelayed({ reportAdb() }, 500)
                }
                // ab 1.57 (HP-040): Relais schalten (relay ab 0), danach Zustand melden
                "set_relay" -> {
                    val ok = Hardware.setRelay(ev.optInt("relay", -1), ev.optBoolean("on"))
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
                }
                "set_screen" -> runOnUiThread {
                    Screen.configure(ev)
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
                }
            }
        }
    }

    private val reportLater = Runnable { reportTheme() }

    /** Bildschirm-Zustand und Übernahmen an die Integration (Entitäten „Bildschirm“ …). */
    private val reportScreen = Runnable {
        val c = client ?: return@Runnable
        if (deviceId.isEmpty()) return@Runnable
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("screen", Screen.state())
            .put("takes_over", org.json.JSONArray(Stats.takesOver(this))).also { if (hardwareOk) it.put("hardware", Stats.hardware(this)) }) { _, _ -> }
    }

    /** Hardware-Zustand (HP-039/HP-040) als eigene Meldung: ältere Integration lehnt „hw“ ab, ohne andere Werte zu verlieren. */
    private var lastProvides = ""
    private val reportHw = Runnable {
        val c = client ?: return@Runnable
        if (deviceId.isEmpty() || !hardwareOk) return@Runnable
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("hw", Hardware.state())) { _, _ -> }
        // Fähigkeit neu erkannt (z. B. Näherung über gpio erst beim ersten Ereignis): Geräteangaben nachmelden
        val p = Hardware.provides().joinToString(",")
        if (p != lastProvides) { if (lastProvides.isNotEmpty()) { handler.removeCallbacks(reportScreen); handler.postDelayed(reportScreen, 300) }; lastProvides = p }
    }

    /** Tastendruck an die Integration (Ereignis-Entitäten); ältere Integration kennt den Befehl nicht. */
    private fun sendHwEvent(source: String, press: String) {
        val c = client ?: return
        if (deviceId.isEmpty()) return
        c.request(JSONObject().put("type", "hapanel/device/event").put("device_id", deviceId).put("source", source).put("press", press)) { _, _ -> }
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

    /** adb-Zustand an die Integration (eigene Meldung: ältere Integration lehnt „adb“ ab, ohne andere Werte zu verlieren). */
    private fun reportAdb() {
        val c = client ?: return
        if (deviceId.isEmpty()) return
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("adb", AdbCtl.state(this))) { _, _ -> }
    }

    /** Theme-Stand an die Integration melden (Seite „Wanddisplays“); aeltere Integration kennt den Befehl nicht. */
    private var lastThemeState = ""
    private fun reportTheme() {
        val c = client ?: return
        if (deviceId.isEmpty()) return
        val st = Theme.stateJson()
        if (st.toString() == lastThemeState) return
        lastThemeState = st.toString()
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("theme", st)) { _, _ -> }
    }

    /** Zurück aus einer Unteransicht: back_path, sonst die zuletzt besuchte Hauptansicht. */
    private fun goBack(view: JSONObject) {
        val bp = view.optString("back_path").ifEmpty { null }
        if (bp != null) { navigate(bp); return }
        lastSwipeDir = 0; viewIndex = lastMain; viewExplicit = false; navPending = true; render()
    }

    /** Auswahl „Theme“ je Display aus der Integration (ab 0.23): Grundtheme wie das Profil-Theme im Browser. */
    private fun applyProfileTheme(name: String) {
        val n = name.ifEmpty { null }
        prefs.edit().putString("profile_theme", n).apply()
        runOnUiThread { if (Theme.setProfileTheme(n)) { AppLog.add("Theme von der Integration: ${n ?: "Profil"}"); reportTheme(); requestRender("grundtheme") } }
    }

    /** Schalter „Titelleiste“ je Display aus der Integration (ab Integration 0.22). */
    private fun applyHeader(show: Boolean) {
        if (prefs.getBoolean("header", true) == show && prefs.contains("header")) return
        prefs.edit().putBoolean("header", show).apply()
        AppLog.add("Titelleiste von der Integration: ${if (show) "an" else "aus"}")
        requestRender("titelleiste", rebuild = false)
    }

    /** Hell/Dunkel/Automatisch je Display aus der Integration (ab 0.18). */
    private fun applyMode(mode: String) {
        // speichern: beim nächsten Start gleich im richtigen Modus bauen (sonst Neuaufbau nach dem Anmelden)
        prefs.edit().putString("mode", mode).apply()
        runOnUiThread {
            if (Theme.setMode(mode)) { AppLog.add("Modus von der Integration: $mode"); reportTheme(); requestRender("modus") }
        }
    }

    /** Auftrag: Schalter „Dunkelmodus“ der Integration (gilt bei Theme-Modus Automatisch). */
    private fun setNight(ev: JSONObject) {
        val c = client ?: return
        applyNight(c, ev.optBoolean("dark"), ev.optString("request_id"))
    }

    private fun applyNight(c: HaClient, dark: Boolean, requestId: String?) {
        prefs.edit().putBoolean("night", dark).apply()
        val visual = Theme.setNight(dark)
        if (visual) AppLog.add("Dunkelmodus von der Integration: ${if (dark) "an" else "aus"}")
        if (requestId != null) c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", requestId).put("ok", true)) { _, _ -> }
        reportTheme()
        if (visual) requestRender("nacht")
    }

    /** Fremdsymbole aus der Integration holen; bei Aenderung zwischenspeichern und neu aufbauen. */
    private fun loadCustomIcons(c: HaClient) {
        CustomIcons.load(c) { changed, json ->
            if (!changed) return@load
            prefs.edit().putString("custom_icons", json).apply()
            requestRender("fremdsymbole")
        }
    }

    /** Fehlerantwort: englischer Text (aeltere Integration zeigt ihn roh), dazu error_key und ggf. error_detail. */
    private fun errorReply(key: String, text: String, detail: String? = null): JSONObject =
        JSONObject().put("error", text).put("error_key", key).apply { if (!detail.isNullOrEmpty()) put("error_detail", detail) }

    /** render_result schicken; lehnt eine aeltere Integration error_key/error_detail ab (invalid_format), ohne sie erneut. */
    private fun sendResult(c: HaClient, res: JSONObject) {
        c.request(res) { ok, msg ->
            if (!ok && res.has("error_key") && msg.optJSONObject("error")?.optString("code") == "invalid_format") {
                res.remove("error_key"); res.remove("error_detail"); res.remove("id")
                c.request(res) { _, _ -> }
            }
        }
    }

    /** Auftrag der Integration (Auswahl „Dashboard“): anderes Dashboard anzeigen (wie per adb --es dashboard). */
    private fun setDashboard(ev: JSONObject) {
        val c = client ?: return
        val path = ev.optString("url_path").trim()
        val res = JSONObject().put("type", "hapanel/device/render_result").put("request_id", ev.optString("request_id"))
        if (path.isEmpty()) {
            val e = errorReply("url_path_missing", "Dashboard path is missing")
            for (k in e.keys()) res.put(k, e.get(k))
            sendResult(c, res); return
        }
        c.request(res.put("ok", true).put("dashboard", path)) { _, _ -> }
        AppLog.add("Dashboard von der Integration: $path")
        handler.postDelayed({
            prefs.edit().putString("dashboard", path).remove("layout").apply()
            stopClient()
            subscribedIds = emptySet()
            viewIndex = 0; viewExplicit = false
            loadCache()
            render(true)
            startClient()
        }, 300)
    }

    // --- HaClient.Listener ---

    override fun onConnection(text: String, ok: Boolean) {
        if (ok) {
            if (wasConnected && !connected) notify("Wieder verbunden", 3000, false) else AppLog.add("verbunden")
            wasConnected = true
        } else if (connected) {
            notify("Verbindung zu HA getrennt")
            AppLog.add("Grund: $text")  // ab 1.54: Ursache (z. B. Ping ohne Antwort, Zeitüberschreitung) im Protokoll
        } else if (text != I18n.s(R.string.connecting)) AppLog.add(text)
        connected = ok
        dot?.visibility = if (ok) View.GONE else View.VISIBLE
    }

    override fun onError(text: String) = notify(text)

    override fun onReady() {
        val c = client ?: return
        c.request(JSONObject().put("type", "auth/current_user")) { ok, msg ->
            if (ok) { val uid = msg.optJSONObject("result")?.optString("id"); panels().forEach { it.userId = uid; it.tick() } }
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
        }
        Prefetch.reset()
        warmedAfterConnect = false
        registerDevice(c)
    }

    override fun onLayout(config: JSONObject) {
        val json = config.toString()
        if (json == configJson && this.config != null) return
        configJson = json
        prefs.edit().putString("layout", json).apply()
        this.config = config
        Perf.log("render", "rebuild=true why=layout")
        render(true)
        subscribeEntities()
    }

    override fun onSubscriptionFailed(subId: Int, error: JSONObject) {
        if (panels().none { it.subscriptionFailed(subId, error) }) AppLog.add("Abo abgelehnt: " + error.optString("message").ifEmpty { error.optString("code", "?") })
    }

    /** Verzögert auf dem Hauptthread ausführen. */
    fun later(ms: Long, f: () -> Unit) { handler.postDelayed(f, ms) }

    /** Client gewollt beenden (Dashboard-/Konfigurationswechsel): kein „Verbindung getrennt“ beim Neuaufbau. */
    private fun stopClient() {
        client?.stop(); client = null
        connected = false; wasConnected = false
    }

    override fun onLayoutChanged(urlPath: String) {
        if (urlPath != dashboard) return
        if (background) layoutStale = true else client?.fetchLayout(dashboard)
    }

    /** Erste Zustände nach dem Verbinden: dann erst lohnt Vorladen (vorher sind keine Entitäten bekannt). */
    private var warmedAfterConnect = false

    override fun onChanged(ids: Set<String>) {
        panels().forEach { it.changed(ids) }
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
}
