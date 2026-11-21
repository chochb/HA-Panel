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
        handler.postDelayed(statsTick, 15_000)
        Screen.attach(this)
        Screen.onDensity = { handler.post { recreate() } }
        Screen.onChange = { handler.removeCallbacks(reportScreen); handler.postDelayed(reportScreen, 300) }
        Mdi.init(this)
        I18n.init(this)
        AppLog.init(this)
        AppLog.add("Start ${BuildConfigLite.VERSION}")
        Theme.init(this, prefs.getString("theme_themes", null), prefs.getString("theme_selection", null),
            if (prefs.contains("night")) prefs.getBoolean("night", false) else null)
        Backdrop.install(window.decorView)
        Backdrop.onLoaded = { render(true) }
        Icons.onLoaded = { handler.removeCallbacks(refreshIcons); handler.postDelayed(refreshIcons, 300) }
        panel = Panel(this)
        Debug.enabled = prefs.getBoolean("debug", false)
        Debug.onResult = { r -> reportDebug(r) }
        // Display an: aktuelle und benachbarte Seiten samt Detail-Daten auffrischen
        registerReceiver(screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))
        readConfig(intent)
        loadCache()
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
        override fun onReceive(c: android.content.Context?, i: Intent?) { handler.postDelayed({ warmUp() }, 800) }
    }

    override fun onDestroy() {
        handler.removeCallbacks(statsTick)
        Screen.detach()
        try { unregisterReceiver(screenOn) } catch (e: Exception) {}
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        startClient()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        stopClient()
        subscribedIds = emptySet()
        super.onStop()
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
        client = HaClient(url, { auth.accessToken() }, this).also { c ->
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
            Debug.check(nb.map { name(it) }, pages.keys.map { name(it) }.toSet(), keys.distinct())
        }
    }

    private fun reportDebug(r: JSONObject) {
        val c = client ?: return
        if (deviceId.isEmpty()) return
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("debug_result", r)) { _, _ -> }
    }

    private fun swipe(dir: Int) {
        val views = config?.optJSONArray("views") ?: return
        val main = (0 until views.length()).filter { views.optJSONObject(it)?.optBoolean("subview") != true && viewVisible(views.optJSONObject(it)) }
        val pos = main.indexOf(viewIndex)
        if (pos < 0) return
        val next = main.getOrNull(pos + dir) ?: return
        lastSwipeDir = dir
        viewIndex = next
        navPending = true
        render()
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
        try {
            val page = buildPage(view, p)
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

    private fun render(rebuild: Boolean = false) {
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
        page.translationX = 0f; page.alpha = 1f
        frame.addView(page)
        addStatus(frame)
        Debug.attach(frame)
        setContentView(frame)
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

    private fun buildPageInner(view: JSONObject, p: Panel): LinearLayout {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        // Breite wie hui-sections-view: Rand 32 (8 bis 600 dp), Abschnitte 320..500 dp, Abstand 32,
        // Anzahl begrenzt durch max_columns (Standard 4) und die Summe der column_span
        val wDp = resources.configuration.screenWidthDp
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
        header?.optJSONObject("card")?.let { c -> Cards.create(c, p)?.let { addHead(it) } }
        if (!badgesTop) addBadges()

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
                val g = Theme.withVars(Theme.themeVars(s.optString("theme"))) { SectionGrid(this).also { Cards.addAll(it, s.optJSONArray("cards"), p) } }
                p.visibility(g, s.optJSONArray("visibility"), null)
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
        view.optJSONArray("cards")?.takeIf { it.length() > 0 }?.let { cards ->
            val g = SectionGrid(this)
            Cards.addAll(g, cards, p, full = true)
            add(g, 12)
        }
        val footer = view.optJSONObject("footer")?.optJSONObject("card")?.let { c -> Cards.create(c, p) }
        if (p.unsupported > 0) add(TextView(this).apply {
            setTextColor(C.DIM); textSize = 11f; gravity = Gravity.CENTER
            text = I18n.plural(R.plurals.unsupported_cards, p.unsupported)
        }, 16)

        col.setPadding(col.paddingLeft, 0, col.paddingRight, dpi(rowGap))
        scroll.addView(col)
        page.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        footer?.let {
            // Fusszeile wie HA: hoechstens max_width (Standard 600), mittig
            val fW = minOf(view.optJSONObject("footer")?.optInt("max_width", 600) ?: 600, wDp - 2 * colGap)
            val fSide = ((wDp - fW) / 2).coerceAtLeast(colGap)
            val box = FrameLayout(this).apply { setPadding(dpi(fSide), dpi(6), dpi(fSide), dpi(10)) }
            box.background = Backdrop.page(null, Theme.withVars(Theme.themeVars(view.optString("theme"))) { Backdrop.spec(view.opt("background") ?: config?.opt("background")) })
            box.addView(it, FrameLayout.LayoutParams(MATCH, WRAP))
            page.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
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

    // --- Echtbild fuer den Panel-Builder (Integration hapanel) ---

    private var previewBusy = false

    /** Stufen bei Ablehnung (invalid_format) durch ältere Integration: 4 = alles, 3 = ohne Zugangsart, 2 = ohne Schlüssel, 1 = ohne Netz/Übernahmen, 0 = ohne Fähigkeiten. */
    private fun registerDevice(c: HaClient, withCaps: Boolean = true, level: Int = if (withCaps) 4 else 0) {
        val dm = resources.displayMetrics
        val id = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "unbekannt"
        val name = prefs.getString("name", "")?.ifEmpty { null } ?: "${android.os.Build.MODEL} · $dashboard"
        val payload = JSONObject().put("type", "hapanel/device/subscribe").put("device_id", id).put("name", name)
            .put("model", android.os.Build.MODEL).put("width", dm.widthPixels).put("height", dm.heightPixels)
            .put("density", dm.density.toDouble()).put("app_version", BuildConfigLite.VERSION).put("dashboard", dashboard)
        deviceId = id
        if (withCaps) payload.put("theme", Theme.stateJson())   // ab Integration 0.7.0; aeltere lehnt ab -> ohne erneut
        if (level >= 2) payload.put("network", Stats.network()).put("takes_over", org.json.JSONArray(Stats.takesOver()))   // ab Integration 0.9.0
        // ab Integration 0.15.0: Schlüssel des Displays ("" = noch keiner; die Integration gibt ihn bei Freigabe aus)
        if (level >= 3) payload.put("key", prefs.getString(PANEL_KEY, "") ?: "")
        // ab Integration 0.18: Zugangsart, damit die Integration einen Refresh-Token ausstellt bzw. prüft
        if (level >= 4) payload.put("login", JSONObject().put("type", when { !auth.usesRefresh -> "token"; auth.broken -> "broken"; else -> "refresh" })
            .put("client_id", auth.clientId).put("hash", auth.refreshHash()))
        if (withCaps) try { payload.put("capabilities", Capabilities.build(this)) } catch (e: Exception) { AppLog.add("Faehigkeiten nicht lesbar: ${e.message}") }
        c.subscribe(payload, onResult = { ok, msg ->
            // aeltere Integration kennt "capabilities" nicht: ohne erneut anmelden
            if (!ok && withCaps && msg.optJSONObject("error")?.optString("code") == "invalid_format") {
                AppLog.add(when { level >= 4 -> "Integration kennt Zugangsart nicht - Anmeldung ohne"; level >= 3 -> "Integration kennt Schluessel nicht - Anmeldung ohne"; level >= 2 -> "Integration kennt Netz/Uebernahmen nicht - Anmeldung ohne"; else -> "Integration kennt Faehigkeiten nicht - Anmeldung ohne" })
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
            AppLog.add(if (ok) "beim Panel-Builder angemeldet" else "Panel-Builder nicht verfuegbar: ${msg.optJSONObject("error")?.optString("message")}")
            if (ok) loadCustomIcons(c)
            // Hell/Dunkel je Display (ab Integration 0.18)
            result?.optString("mode")?.ifEmpty { null }?.let { m -> applyMode(m) }
            // Schalter „Dunkelmodus“ der Integration (ab 0.8.2) steht in der Anmeldeantwort
            msg.optJSONObject("result")?.takeIf { it.has("night") }?.let { applyNight(c, it.optBoolean("night"), null) }
            // Schalter „Debug Vorladen“ der Integration (ab 0.8.13)
            msg.optJSONObject("result")?.takeIf { it.has("debug") }?.let { r -> runOnUiThread { setDebug(r.optBoolean("debug")) } }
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
                // neuer Zugang (Refresh-Token) von der Integration; die laufende Verbindung bleibt, die nächste nutzt ihn
                "set_login" -> {
                    val rt = ev.optString("refresh_token"); val cid = ev.optString("client_id")
                    val ok = rt.isNotEmpty() && cid.isNotEmpty()
                    if (ok) { auth.setLogin(rt, cid); AppLog.add("Neuer Zugang von der Integration") }
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", ok)) { _, _ -> } }
                }
                "render" -> handlePreview(ev)
                "set_dashboard" -> setDashboard(ev)
                "navigate" -> navigateRemote(ev)
                "set_theme" -> setTheme(ev)
                "set_night" -> setNight(ev)
                "set_debug" -> {
                    runOnUiThread { setDebug(ev.optBoolean("on")) }
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
                }
                "icons_updated" -> loadCustomIcons(c)
                "set_screen" -> runOnUiThread {
                    Screen.configure(ev)
                    ev.optString("request_id").ifEmpty { null }?.let { rid -> c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", rid).put("ok", true)) { _, _ -> } }
                }
            }
        }
    }

    private val reportLater = Runnable { reportTheme() }

    /** Bildschirm-Zustand und Übernahmen an die Integration (Entitäten „Bildschirm“ …, ShellyElevate-Prüfung). */
    private val reportScreen = Runnable {
        val c = client ?: return@Runnable
        if (deviceId.isEmpty()) return@Runnable
        c.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("screen", Screen.state())
            .put("takes_over", org.json.JSONArray(Stats.takesOver()))) { _, _ -> }
    }

    /** Messwerte alle 60 s an die Integration (ältere Integration lehnt „stats“ ab – Antwort wird ignoriert). */
    private val statsTick = object : Runnable {
        override fun run() {
            Thread { try { auth.keepAlive() } catch (_: Exception) {} }.start()
            if (client != null && deviceId.isNotEmpty()) Thread {
                val s = Stats.collect(applicationContext)
                handler.post { if (deviceId.isNotEmpty()) client?.request(JSONObject().put("type", "hapanel/device/state").put("device_id", deviceId).put("stats", s)) { _, _ -> } }
            }.start()
            handler.postDelayed(this, 60_000)
        }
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

    /** Auftrag: Theme/Modus setzen. Die App schreibt ins Profil ihres Benutzers; das Abo uebernimmt den Rest. */
    private fun setTheme(ev: JSONObject) {
        val c = client ?: return
        val res = JSONObject().put("type", "hapanel/device/render_result").put("request_id", ev.optString("request_id"))
        val theme = ev.optString("theme"); val mode = ev.optString("mode", "auto")
        Theme.write(c, theme, mode) { ok, err ->
            AppLog.add(if (ok) "Theme vom Panel-Builder: ${theme.ifEmpty { "Standard" }}, $mode" else "Theme nicht gespeichert: $err")
            if (ok) c.request(res.put("ok", true)) { _, _ -> }
            else { val e = errorReply("theme_failed", "Could not save the theme", err); for (k in e.keys()) res.put(k, e.get(k)); sendResult(c, res) }
        }
    }

    /** Hell/Dunkel/Automatisch je Display aus der Integration (ab 0.18). */
    private fun applyMode(mode: String) {
        runOnUiThread {
            if (Theme.setMode(mode)) { AppLog.add("Modus von der Integration: $mode"); reportTheme(); render(true) }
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
        if (visual) runOnUiThread { render(true) }
    }

    /** Fremdsymbole aus der Integration holen; bei Aenderung zwischenspeichern und neu aufbauen. */
    private fun loadCustomIcons(c: HaClient) {
        CustomIcons.load(c) { changed, json ->
            if (!changed) return@load
            prefs.edit().putString("custom_icons", json).apply()
            runOnUiThread { render(true) }
        }
    }

    /** Auftrag aus der Vergleichsansicht: Ansicht/Unteransicht wechseln, Pop-up (#hash) öffnen oder schließen. */
    private fun navigateRemote(ev: JSONObject) {
        val c = client ?: return
        val path = ev.optString("path")
        runOnUiThread {
            val base = path.substringBefore('#')
            val hash = path.substringAfter('#', "")
            Bubble.closePopup()
            if (base.isNotEmpty()) navigate(base)
            if (hash.isNotEmpty()) handler.postDelayed({ navigate("#$hash") }, 250)
            c.request(JSONObject().put("type", "hapanel/device/render_result").put("request_id", ev.optString("request_id")).put("ok", true)) { _, _ -> }
        }
    }

    /** Fehler einer Vorschau mit Schluessel (Integration uebersetzt als app_<key>), Text englisch. */
    private class PreviewError(val key: String, val detail: String, text: String) : Exception(text)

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

    /** Auftrag aus dem Panel-Builder: anderes Dashboard anzeigen (wie per adb --es dashboard). */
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
        AppLog.add("Dashboard vom Panel-Builder: $path")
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

    /** Auftrag: Entwurf unsichtbar mit demselben Code aufbauen und als JPEG zurueckschicken, oder den Bildschirm. */
    private fun handlePreview(ev: JSONObject) {
        val c = client ?: return
        val reqId = ev.optString("request_id")
        fun reply(res: JSONObject) { sendResult(c, res.put("type", "hapanel/device/render_result").put("request_id", reqId)) }
        val scale = ev.optDouble("scale", 1.0).toFloat().coerceIn(0.1f, 1f)
        val quality = ev.optInt("quality", 85).coerceIn(30, 95)
        val started = android.os.SystemClock.elapsedRealtime()
        if (ev.optString("source") == "screen") {
            try { reply(captureScreen(scale, quality, started)) }
            catch (e: Exception) { reply(errorReply("screen_failed", "Screen capture failed: ${e.message}", e.message)) }
            return
        }
        if (previewBusy) { reply(errorReply("busy", "Display is rendering another preview")); return }
        // Entwurf ohne views: das auf dem Display geladene Dashboard verwenden
        val cfg = ev.optJSONObject("config")?.takeIf { it.has("views") } ?: config
            ?: run { reply(errorReply("no_dashboard", "No dashboard loaded")); return }
        previewBusy = true
        var host: FrameLayout? = null
        var p: Panel? = null
        val decor = window.decorView as android.view.ViewGroup
        try {
            val views = cfg.optJSONArray("views") ?: JSONArray()
            val view = views.optJSONObject(ev.optInt("view", 0)) ?: JSONObject()
            // Entitaeten des Entwurfs mit abonnieren (bleiben bis zum naechsten Layout-Wechsel)
            val need = HashSet<String>(); Visibility.collectEntities(cfg, need)
            if (!subscribedIds.containsAll(need)) { subscribedIds = subscribedIds + need; c.setEntities(subscribedIds) }
            val saved = HashMap(Bubble.popups)
            val pp = Panel(this).apply { userId = panel.userId }
            p = pp
            val popupHash = ev.optString("popup").removePrefix("#")
            var popupCard: JSONObject? = null
            val page = try {
                buildPage(view, pp).also { popupCard = if (popupHash.isNotEmpty()) Bubble.popups[popupHash] ?: Bubble.popups["#$popupHash"] else null }
            } finally { Bubble.popups.clear(); Bubble.popups.putAll(saved) }
            if (popupHash.isNotEmpty() && popupCard == null) throw PreviewError("popup_missing", "#$popupHash", "Pop-up #$popupHash is not in this view")
            // sichtbar (TextClock & Co. laufen), aber neben den Bildschirm geschoben und ohne Touch
            val h = object : FrameLayout(this) {
                override fun dispatchTouchEvent(e: android.view.MotionEvent?) = false
            }
            h.background = Backdrop.page(h, Backdrop.spec(null))
            h.translationX = resources.displayMetrics.widthPixels * 2f
            val pc = popupCard
            if (pc != null) {
                // Pop-up wie im Dialog: 94 % Breite, unten
                val pv = Bubble.popupView(pc, pp, ArrayList()) {}
                captureView = pv
                h.addView(pv, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.94).toInt(), FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL))
            } else {
                captureView = page
                h.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
            }
            decor.addView(h, android.view.ViewGroup.LayoutParams(MATCH, MATCH))
            host = h
        } catch (e: Exception) {
            host?.let { decor.removeView(it) }; p?.clear(); previewBusy = false
            reply(if (e is PreviewError) errorReply(e.key, e.message ?: e.key, e.detail)
                  else errorReply("build_failed", "Building failed: ${e.message}", e.message)); return
        }
        handler.postDelayed({
            try {
                p?.refreshAll()
                val cv = captureView
                reply(when {
                    ev.optString("popup").isNotEmpty() && cv != null -> capture(cv, scale, quality, started)
                    ev.optBoolean("full") && cv is android.view.ViewGroup -> captureFull(cv, scale, quality, started)
                    else -> capture(host!!, scale, quality, started)
                })
            }
            catch (e: Exception) { reply(errorReply("render_failed", "Rendering failed: ${e.message}", e.message)) }
            finally { host?.let { decor.removeView(it) }; p?.clear(); previewBusy = false }
        }, 1800)
    }

    private var captureView: View? = null

    /** Ganze Seite: ScrollView-Inhalt in voller Hoehe statt nur des sichtbaren Ausschnitts. */
    private fun captureFull(page: android.view.ViewGroup, scale: Float, quality: Int, started: Long): JSONObject {
        val parts = (0 until page.childCount).map { page.getChildAt(it) }.filter { it.visibility != View.GONE }
            .map { if (it is ScrollView && it.childCount > 0) it.getChildAt(0) else it }
        val total = parts.sumOf { it.height }.coerceAtLeast(1)
        val w = (page.width * scale).toInt().coerceAtLeast(1)
        val h = (total * scale).toInt().coerceIn(1, 16000)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.drawColor(C.BG)
        cv.scale(scale, scale)
        for (v in parts) { v.draw(cv); cv.translate(0f, v.height.toFloat()) }
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)
        bmp.recycle()
        return JSONObject().put("image", android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP))
            .put("width", w).put("height", h).put("duration_ms", (android.os.SystemClock.elapsedRealtime() - started).toInt())
    }

    /** Bildschirm wie sichtbar: Hauptfenster plus offenes Pop-up (eigenes Fenster) mit Abdunklung. */
    private fun captureScreen(scale: Float, quality: Int, started: Long): JSONObject {
        val root = window.decorView
        val w = (root.width * scale).toInt().coerceAtLeast(1)
        val h = (root.height * scale).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.scale(scale, scale)
        root.draw(cv)
        // Alle weiteren Fenster der App darüber in ihrer Reihenfolge: Pop-ups, Detail-Dialog, Auswahllisten, Eingabe-
        // und Bestätigungsdialoge, Datums-/Zeitauswahl. Dialoge sind eigene Fenster; root.draw erfasst sie nicht.
        // Abdunklung je Fenster nach FLAG_DIM_BEHIND/dimAmount (Pop-up und Detail-Dialog zeichnen sie selbst als Overlay
        // im Hauptfenster). Liste aus WindowManagerGlobal (Android 8.1 ohne Sperre für versteckte Schnittstellen);
        // ohne sie nur die bekannten Dialoge.
        val a = IntArray(2); root.getLocationOnScreen(a)
        val wins: List<Pair<View, android.view.WindowManager.LayoutParams?>> = try {
            val g = Class.forName("android.view.WindowManagerGlobal")
            val inst = g.getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST") val views = ArrayList(g.getDeclaredField("mViews").apply { isAccessible = true }.get(inst) as List<View>)
            @Suppress("UNCHECKED_CAST") val params = ArrayList(g.getDeclaredField("mParams").apply { isAccessible = true }.get(inst) as List<android.view.WindowManager.LayoutParams>)
            views.mapIndexed { i, v -> v to params.getOrNull(i) }
        } catch (e: Throwable) {
            listOfNotNull(Bubble.current, MoreInfo.current).filter { it.isShowing }.mapNotNull { d -> d.window?.let { it.decorView to it.attributes } }
        }
        for ((dv, lp) in wins) {
            if (dv === root || !dv.isAttachedToWindow || dv.visibility != View.VISIBLE || dv.width == 0) continue
            if (lp != null && lp.flags and android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0 && lp.dimAmount > 0f)
                cv.drawColor(((lp.dimAmount * 255).toInt().coerceIn(0, 255)) shl 24)
            val b = IntArray(2); dv.getLocationOnScreen(b)
            cv.save(); cv.translate((b[0] - a[0]).toFloat(), (b[1] - a[1]).toFloat()); dv.draw(cv); cv.restore()
        }
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)
        bmp.recycle()
        return JSONObject().put("image", android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP))
            .put("width", w).put("height", h).put("duration_ms", (android.os.SystemClock.elapsedRealtime() - started).toInt())
    }

    private fun capture(v: View, scale: Float, quality: Int, started: Long): JSONObject {
        val w = (v.width * scale).toInt().coerceAtLeast(1)
        val h = (v.height * scale).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        cv.scale(scale, scale)
        v.draw(cv)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)
        bmp.recycle()
        return JSONObject().put("image", android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP))
            .put("width", w).put("height", h).put("duration_ms", (android.os.SystemClock.elapsedRealtime() - started).toInt())
    }

    // --- HaClient.Listener ---

    override fun onConnection(text: String, ok: Boolean) {
        if (ok) {
            if (wasConnected && !connected) notify("Wieder verbunden", 3000, false) else AppLog.add("verbunden")
            wasConnected = true
        } else if (connected) {
            notify("Verbindung zu HA getrennt")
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
        Theme.load(c) { visual ->
            prefs.edit().putString("theme_themes", Theme.themesJson()).putString("theme_selection", Theme.selectionJson()).apply()
            reportTheme()
            if (visual) runOnUiThread { render(true) }
        }
        Registry.load(c) { runOnUiThread { if (config != null) render(true) } }
        subscribedIds = emptySet()
        if (config != null) subscribeEntities()
        c.fetchLayout(dashboard)
        panels().forEach { it.resubscribe() }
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
        if (urlPath == dashboard) client?.fetchLayout(dashboard)
    }

    /** Erste Zustände nach dem Verbinden: dann erst lohnt Vorladen (vorher sind keine Entitäten bekannt). */
    private var warmedAfterConnect = false

    override fun onChanged(ids: Set<String>) {
        panels().forEach { it.changed(ids) }
        if (!warmedAfterConnect && ids.isNotEmpty()) { warmedAfterConnect = true; handler.postDelayed({ warmUp() }, 1000) }
    }

    override fun onLatency(entityId: String, ms: Long) {
        Log.d(HaClient.TAG, "Latenz $entityId: $ms ms")
    }
}
