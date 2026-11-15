package io.github.chochb.hapanel

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONObject

class MainActivity : Activity(), HaClient.Listener {
    private var client: HaClient? = null
    private val binders = HashMap<String, MutableList<(EntityState?) -> Unit>>()
    private var status: TextView? = null
    private var connText = ""
    private var latText = ""
    private var layout: PanelLayout? = null
    private var layoutJson = ""
    private val ref: ClientRef = { client }

    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private val url: String get() = prefs.getString("url", "") ?: ""
    private val token: String get() = prefs.getString("token", "") ?: ""
    private val dashboard: String get() = prefs.getString("dashboard", "") ?: ""
    private val configured: Boolean get() = url.isNotBlank() && token.isNotBlank() && dashboard.isNotBlank()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        readConfig(intent)
        loadCachedLayout()
        buildUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (readConfig(intent)) {
            client?.stop(); client = null
            loadCachedLayout()
            buildUi()
            startClient()
        }
    }

    override fun onStart() {
        super.onStart()
        startClient()
    }

    override fun onStop() {
        client?.stop(); client = null
        super.onStop()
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
        if (i.getStringExtra("dashboard") != null) e.remove("layout") // anderes Dashboard: Cache verwerfen
        e.apply()
        i.removeExtra("token")
        return changed
    }

    private fun loadCachedLayout() {
        layoutJson = prefs.getString("layout", "") ?: ""
        layout = try {
            if (layoutJson.isEmpty()) null else LayoutParser.parse(JSONObject(layoutJson))
        } catch (e: Exception) {
            Log.w(HaClient.TAG, "Layout-Cache defekt", e); null
        }
    }

    private fun startClient() {
        if (client != null || !configured) return
        client = HaClient(url, token, this).also { it.start() }
    }

    private fun bind(id: String, f: (EntityState?) -> Unit) {
        binders.getOrPut(id) { mutableListOf() }.add(f)
    }

    private fun buildUi() {
        binders.clear()
        status = null
        val root = FrameLayout(this).apply { setBackgroundColor(C.BG) }
        if (!configured) {
            root.addView(TextView(this).apply {
                setTextColor(C.TEXT); textSize = 18f
                setPadding(dpi(24), dpi(24), dpi(24), dpi(24))
                text = "Nicht konfiguriert.\n\nadb shell am start -n $packageName/.MainActivity " +
                    "--es url http://<ha>:8123 --es token <token> --es dashboard <url_path>"
            })
            setContentView(root)
            return
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(16), dpi(12), dpi(16), dpi(16))
        }
        col.addView(header())

        val lay = layout
        if (lay == null || lay.tiles.isEmpty()) {
            col.addView(TextView(this).apply {
                setTextColor(C.DIM); textSize = 16f; setPadding(0, dpi(24), 0, 0)
                text = if (lay == null) "Lade Dashboard „$dashboard“ …" else "Dashboard „$dashboard“ enthält keine unterstützten Kacheln."
            })
        } else {
            addTiles(col, lay.tiles)
            if (lay.skipped > 0) col.addView(TextView(this).apply {
                setTextColor(C.DIM); textSize = 12f; setPadding(0, dpi(12), 0, 0)
                text = "${lay.skipped} Karte(n) nicht unterstützt"
            })
        }
        scroll.addView(col)
        root.addView(scroll)
        setContentView(root)
        client?.let { c -> onChanged(c.states.keys.toSet()) }
    }

    private fun addTiles(col: LinearLayout, defs: List<TileDef>) {
        val cols = if (resources.configuration.screenWidthDp >= 600) 2 else 1
        val gap = dpi(10)
        var row: LinearLayout? = null
        var inRow = 0
        fun closeRow() {
            val r = row
            if (r != null && inRow in 1 until cols) r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = gap })
            row = null; inRow = 0
        }
        for (d in defs) {
            val v: View = when (d) {
                is LightDef -> LightTile(this, d, ref).also { t -> bind(d.entity) { t.update(it) } }
                is CoverDef -> CoverTile(this, d, ref).also { t -> bind(d.entity) { t.update(it) } }
                is ClimateDef -> ClimateTile(this, d, ref).also { t -> bind(d.entity) { t.update(it) } }
            }
            if (d is ClimateDef || cols == 1) {
                closeRow()
                col.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
            } else {
                if (row == null || inRow == cols) {
                    closeRow()
                    val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    col.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = gap })
                    row = r
                }
                row!!.addView(v, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (inRow > 0) marginStart = gap })
                inRow++
            }
        }
        closeRow()
    }

    private fun header(): View {
        val h = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val time = TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = 44f; setTextColor(C.TEXT)
        }
        h.addView(time)
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16), 0, 0, 0) }
        info.addView(TextClock(this).apply {
            format24Hour = "EEEE, d. MMMM"; format12Hour = "EEEE, d. MMMM"; textSize = 16f; setTextColor(C.DIM)
        })
        val weather = TextView(this).apply { textSize = 16f; setTextColor(C.DIM) }
        info.addView(weather)
        h.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        val st = TextView(this).apply { textSize = 13f; setTextColor(C.DIM); gravity = Gravity.END }
        h.addView(st)
        status = st
        // Lange auf Uhr oder Status druecken = App beenden (zurueck zu ShellyElevate)
        time.setOnLongClickListener { finish(); true }
        st.setOnLongClickListener { finish(); true }
        layout?.weather?.let { w -> bind(w) { s -> weather.text = weatherText(s) } }
        renderStatus()
        return h
    }

    private fun weatherText(s: EntityState?): String {
        if (s == null) return ""
        val t = s.attrs.optDouble("temperature", Double.NaN)
        val unit = s.attrs.optString("temperature_unit", "°C")
        val cond = COND[s.state] ?: s.state
        return if (t.isNaN()) cond else "${fmt1(t)} $unit · $cond"
    }

    private fun renderStatus() {
        status?.text = listOf(connText, latText).filter { it.isNotEmpty() }.joinToString("\n")
    }

    // --- HaClient.Listener ---

    override fun onConnection(text: String, ok: Boolean) {
        connText = text; renderStatus()
    }

    override fun onReady() {
        val c = client ?: return
        layout?.let { if (it.entityIds.isNotEmpty()) c.setEntities(it.entityIds) }
        c.fetchLayout(dashboard)
    }

    override fun onLayout(config: JSONObject) {
        val json = config.toString()
        if (json == layoutJson && layout != null) return
        layoutJson = json
        prefs.edit().putString("layout", json).apply()
        val old = layout?.entityIds
        layout = LayoutParser.parse(config)
        buildUi()
        val ids = layout!!.entityIds
        if (ids != old) client?.setEntities(ids)
    }

    override fun onLayoutChanged(urlPath: String) {
        if (urlPath == dashboard) client?.fetchLayout(dashboard)
    }

    override fun onChanged(ids: Set<String>) {
        val c = client ?: return
        for (id in ids) binders[id]?.forEach { it(c.states[id]) }
    }

    override fun onLatency(entityId: String, ms: Long) {
        latText = "Δ $ms ms"; renderStatus()
    }

    companion object {
        val COND = mapOf(
            "clear-night" to "klar", "cloudy" to "bewölkt", "fog" to "Nebel", "hail" to "Hagel",
            "lightning" to "Gewitter", "lightning-rainy" to "Gewitter", "partlycloudy" to "teils bewölkt",
            "pouring" to "Starkregen", "rainy" to "Regen", "snowy" to "Schnee", "snowy-rainy" to "Schneeregen",
            "sunny" to "sonnig", "windy" to "windig", "windy-variant" to "windig", "exceptional" to "Unwetter",
        )
    }
}
