package io.github.chochb.hapanel

import android.app.AlertDialog
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.webkit.*
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject
import java.net.URI

internal fun sendspinEndpoint(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme in listOf("ws", "wss") && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.fragment == null && uri.query == null &&
        (uri.port == -1 || uri.port in 1..65535)
}.getOrDefault(false)

/** Activity scoped. No HA credentials, remote documents or Javascript bridge. */
internal class PanelSendspin(private val host: MainActivity) {
    private val prefs get() = host.prefs
    private val handler get() = host.handler
    private var view: WebView? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val nsd get() = host.getSystemService(NsdManager::class.java)
    private var generation = 0
    val enabled get() = prefs.getBoolean("sendspin_enabled", false)
    val address get() = prefs.getString("sendspin_url", "").orEmpty()
    val name get() = prefs.getString("sendspin_name", null)
        ?: prefs.getString("name", null)?.takeIf { it.isNotBlank() } ?: "HA Panel " + Build.MODEL
    var status = "Off"
        private set(value) {
            if (field == value) return
            field = value
            SettingsUi.update()
        }

    fun enable(on: Boolean) {
        prefs.edit().putBoolean("sendspin_enabled", on).apply()
        restart()
    }

    fun edit() {
        val fields = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        fun field(label: String, initial: String) = EditText(host).apply {
            hint = label
            setSingleLine()
            setText(initial)
            fields.addView(this)
        }
        val title = field("Player name", name)
        val url = field("Auto · ws://host:8927/sendspin", address)
        val dialog = AlertDialog.Builder(host).setTitle("Sendspin · Music Assistant")
            .setView(fields).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = url.text.toString().trim()
            if (value.isNotEmpty() && !sendspinEndpoint(value)) {
                url.error = "ws://host:8927/sendspin"
                return@setOnClickListener
            }
            prefs.edit().putString("sendspin_name", title.text.toString().trim().take(64).ifEmpty { name })
                .putString("sendspin_url", value).apply()
            dialog.dismiss()
            restart()
            SettingsUi.update()
        }
    }

    private val retry = Runnable { restart() }
    private fun stopDiscovery() {
        discovery?.let { runCatching { nsd?.stopServiceDiscovery(it) } }
        discovery = null
        handler.removeCallbacks(retry)
    }

    fun close() {
        generation++
        stopDiscovery()
        view?.destroy()
        view = null
        status = "Off"
    }

    @Suppress("DEPRECATION")
    fun restart() {
        close()
        if (!enabled || Build.VERSION.SDK_INT < 26 || SafeMode.active(host)) return
        if (address.isNotEmpty()) return open(address)
        status = "Searching…"
        val token = generation
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                runCatching {
                    nsd?.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(service: NsdServiceInfo, error: Int) {}
                        override fun onServiceResolved(service: NsdServiceInfo) {
                            val ip = service.host?.hostAddress ?: return
                            val path = service.attributes["path"]?.toString(Charsets.UTF_8) ?: "/sendspin"
                            val url = URI("ws", null, ip, service.port, path, null, null).toASCIIString()
                            handler.post {
                                if (token == generation && discovery != null && sendspinEndpoint(url)) {
                                    stopDiscovery()
                                    open(url)
                                }
                            }
                        }
                    })
                }
            }
        }
        discovery = listener
        handler.postDelayed(retry, 30000)
        runCatching { nsd?.discoverServices("_sendspin-server._tcp.", NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun open(url: String) {
        status = "Starting…"
        runCatching {
            val origin = "http://sendspin.invalid/"
            val panel = WebView(host)
            view = panel
            panel.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
            }
            panel.webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(v: WebView, title: String?) {
                    if (view === v && title != null && !title.startsWith("http")) status = title
                }
            }
            panel.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse {
                    if (request.url.toString() == origin) {
                        val html = "<title>Loading</title><script src='player.js'></script>"
                        return WebResourceResponse("text/html", "utf-8", html.byteInputStream())
                    }
                    val stream = if (request.url.toString() == origin + "player.js")
                        host.assets.open("sendspin.js") else null
                    return WebResourceResponse("application/javascript", "utf-8", stream)
                }
                override fun onPageFinished(v: WebView, page: String) {
                    if (view !== v) return
                    val args = JSONObject.quote(url) + "," + JSONObject.quote(name)
                    v.evaluateJavascript("window.startPanel?.(" + args + ")?.catch(()=>document.title='Disconnected')", null)
                    updateVoice()
                }
                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (view === v) { close(); status = "WebView stopped" }
                    return true
                }
            }
            panel.loadUrl(origin)
        }.onFailure { close(); status = "WebView unavailable" }
    }

    fun updateVoice() {
        val duck = Voice.state == Voice.State.STREAM || Voice.state == Voice.State.WAIT || voicePlaybackActive()
        view?.evaluateJavascript("window.duck?.(" + duck + ")", null)
    }
}
