package io.github.chochb.hapanel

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
    private var status: TextView? = null
    private var connText = ""
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() { panel.tick(); handler.postDelayed(this, 30_000) }
    }

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private val url: String get() = prefs.getString("url", "") ?: ""
    private val token: String get() = prefs.getString("token", "") ?: ""
    private val dashboard: String get() = prefs.getString("dashboard", "") ?: ""
    private val configured: Boolean get() = url.isNotBlank() && token.isNotBlank() && dashboard.isNotBlank()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Mdi.init(this)
        panel = Panel(this)
        readConfig(intent)
        loadCache()
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("dump", false)) { window.decorView.post { dump(window.decorView, 0) }; return }
        intent.getStringExtra("nav")?.let { navigate(it); return }
        if (readConfig(intent)) {
            client?.stop(); client = null
            subscribedIds = emptySet()
            viewIndex = 0
            loadCache()
            render()
            startClient()
        }
    }

    override fun onStart() {
        super.onStart()
        startClient()
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        client?.stop(); client = null
        subscribedIds = emptySet()
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (viewIndex != 0) { viewIndex = 0; render() } else @Suppress("DEPRECATION") super.onBackPressed()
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
        for (key in listOf("url", "token", "dashboard")) {
            val v = i.getStringExtra(key)?.trim()
            if (!v.isNullOrEmpty()) { e.putString(key, v); changed = true }
        }
        if (i.getStringExtra("dashboard") != null) e.remove("layout")
        e.apply()
        i.removeExtra("token")
        return changed
    }

    private fun loadCache() {
        configJson = prefs.getString("layout", "") ?: ""
        config = try {
            if (configJson.isEmpty()) null else JSONObject(configJson)
        } catch (e: Exception) {
            Log.w(HaClient.TAG, "Layout-Cache defekt", e); null
        }
    }

    private fun startClient() {
        if (client != null || !configured) return
        Images.baseUrl = url; Images.token = token
        client = HaClient(url, token, this).also { it.start() }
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
            key == null -> 0
            key.toIntOrNull() != null -> key.toInt()
            else -> (0 until views.length()).firstOrNull { views.optJSONObject(it)?.optString("path") == key } ?: return
        }
        if (idx in 0 until views.length()) { viewIndex = idx; render() }
    }

    // --- Rendern ---

    private fun render() {
        panel.clear()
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
        val view = views.optJSONObject(viewIndex) ?: JSONObject()

        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(12), dpi(12), dpi(12), dpi(20))
        }
        fun add(v: View, top: Int = 8) = col.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(top) })

        val header = view.optJSONObject("header")
        val badges = view.optJSONArray("badges")
        val badgesTop = header?.optString("badges_position") == "top"
        fun addBadges() { if (badges != null && badges.length() > 0) add(Badges.row(badges, panel)) }
        if (badgesTop) addBadges()
        header?.optJSONObject("card")?.let { c -> Cards.create(c, panel)?.let { add(it) } }
        if (!badgesTop) addBadges()

        view.optJSONArray("sections")?.let { secs ->
            val maxCols = view.optInt("max_columns", 4)
            val w = resources.configuration.screenWidthDp - 24
            val cols = ((w + 8) / (320 + 8)).coerceIn(1, maxCols)
            val grids = (0 until secs.length()).mapNotNull { i ->
                val s = secs.optJSONObject(i) ?: return@mapNotNull null
                SectionGrid(this).also { g ->
                    Cards.addAll(g, s.optJSONArray("cards"), panel)
                    panel.visibility(g, s.optJSONArray("visibility"), null)
                }
            }
            if (cols == 1) grids.forEach { add(it, 12) } else {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val columns = (0 until cols).map { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
                columns.forEachIndexed { i, c -> row.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = dpi(12) }) }
                grids.forEachIndexed { i, g -> columns[i % cols].addView(g, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(12) }) }
                add(row, 0)
            }
        }
        view.optJSONArray("cards")?.takeIf { it.length() > 0 }?.let { cards ->
            val g = SectionGrid(this)
            Cards.addAll(g, cards, panel, full = true)
            add(g, 12)
        }
        view.optJSONObject("footer")?.optJSONObject("card")?.let { c -> Cards.create(c, panel)?.let { add(it, 12) } }
        if (panel.unsupported > 0) add(TextView(this).apply {
            setTextColor(C.DIM); textSize = 11f; gravity = Gravity.CENTER
            text = "${panel.unsupported} Karte(n) noch nicht unterstützt"
        }, 16)

        scroll.addView(col)
        root.addView(scroll)
        addStatus(root)
        setContentView(root)
    }

    private fun addStatus(root: FrameLayout) {
        val st = TextView(this).apply {
            textSize = 12f; setTextColor(C.TEXT)
            background = roundBg(0xCC8B2E2E.toInt(), dpf(8f))
            setPadding(dpi(10), dpi(4), dpi(10), dpi(4))
        }
        root.addView(st, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply {
            topMargin = dpi(6); marginEnd = dpi(6)
        })
        status = st
        renderStatus()
    }

    private fun renderStatus() {
        val s = status ?: return
        s.text = connText
        s.visibility = if (connText.isEmpty() || connText == "verbunden") View.GONE else View.VISIBLE
    }

    // --- HaClient.Listener ---

    override fun onConnection(text: String, ok: Boolean) {
        connText = text; renderStatus()
    }

    override fun onReady() {
        val c = client ?: return
        c.request(JSONObject().put("type", "auth/current_user")) { ok, msg ->
            if (ok) { panel.userId = msg.optJSONObject("result")?.optString("id"); panel.tick() }
        }
        subscribedIds = emptySet()
        if (config != null) subscribeEntities()
        c.fetchLayout(dashboard)
        panel.resubscribe()
    }

    override fun onLayout(config: JSONObject) {
        val json = config.toString()
        if (json == configJson && this.config != null) return
        configJson = json
        prefs.edit().putString("layout", json).apply()
        this.config = config
        render()
        subscribeEntities()
    }

    override fun onLayoutChanged(urlPath: String) {
        if (urlPath == dashboard) client?.fetchLayout(dashboard)
    }

    override fun onChanged(ids: Set<String>) = panel.changed(ids)

    override fun onLatency(entityId: String, ms: Long) {
        Log.d(HaClient.TAG, "Latenz $entityId: $ms ms")
    }
}
