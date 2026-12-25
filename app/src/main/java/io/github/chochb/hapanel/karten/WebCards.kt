package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.InetAddress

/**
 * ab 3.4.4 (Int#67/#69): Webinhalte – sonst rendert die App alles nativ.
 * - iframe-Karte (hui-iframe-card) in einer WebView, nur solange sie im Fenster hängt; Adressen nach [Screen.webIframe]
 *   ("local" = HA, /local, LAN; "all" = alle; "off" = Platzhalter). Keine Brücke zur App, kein Dateizugriff.
 * - Unbekannte custom:-Karten optional ([Screen.webCards]) im echten HA-Frontend: WebView lädt eine leichte HA-Seite,
 *   blendet die Oberfläche aus, lädt die Lovelace-Ressourcen und erzeugt die Karte mit window.loadCardHelpers().
 *   Kostet je Karte das HA-Frontend (~150–250 MB, mehrere Sekunden) – nur auf starker Hardware ([WebSupport.cards]).
 */
object WebSupport {
    /** Mindestwerte für custom:-Karten im Frontend (X2 mit 1 GB RAM fällt bewusst durch). */
    const val CARDS_MIN_RAM_MB = 1536L
    const val CARDS_MIN_WEBVIEW = 100
    const val IFRAME_MIN_WEBVIEW = 60
    /** Höchstens so viele Frontend-Karten gleichzeitig (jede lädt das HA-Frontend). */
    const val CARDS_MAX_ALIVE = 3

    @Volatile private var cached: JSONObject? = null

    /** Hauptversion der System-WebView ohne sie zu starten (0 = keine/unklar). */
    fun webViewMajor(ctx: Context): Int {
        val name = try {
            if (Build.VERSION.SDK_INT >= 26) WebView.getCurrentWebViewPackage()?.versionName
            else listOf("com.google.android.webview", "com.android.webview", "com.android.chrome").firstNotNullOfOrNull { pkg ->
                runCatching { ctx.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull()
            }
        } catch (_: Exception) { null }
        return name?.substringBefore('.')?.toIntOrNull() ?: 0
    }

    fun ramMb(ctx: Context): Long {
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(mi)
        return mi.totalMem / (1024 * 1024)
    }

    /** {version, ram_mb, iframe, cards, reason} – geht mit den Fähigkeiten an die Integration (Konfigseite sperrt danach). */
    fun info(ctx: Context): JSONObject = cached ?: run {
        val v = webViewMajor(ctx); val ram = ramMb(ctx)
        val reason = when {
            v == 0 -> "no_webview"
            v < CARDS_MIN_WEBVIEW -> "webview_old"
            Build.VERSION.SDK_INT < 26 -> "android_old"
            ram < CARDS_MIN_RAM_MB -> "ram"
            else -> ""
        }
        JSONObject().put("version", v).put("ram_mb", ram).put("iframe", v >= IFRAME_MIN_WEBVIEW)
            .put("cards", reason.isEmpty()).put("reason", reason)
            .put("cards_min_ram_mb", CARDS_MIN_RAM_MB).put("cards_min_webview", CARDS_MIN_WEBVIEW)
            .also { cached = it }
    }

    fun iframe(ctx: Context): Boolean = info(ctx).optBoolean("iframe")
    fun cards(ctx: Context): Boolean = info(ctx).optBoolean("cards")

    /**
     * Darf [url] bei Modus „local“ geladen werden? HA selbst, private/Link-lokale IP-Adressen, Namen ohne Punkt und *.local.
     * Namen werden nicht aufgelöst (kein DNS im UI-Thread) – nur IP-Literale zählen als LAN.
     */
    fun isLocal(url: String, haBase: String): Boolean {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (u.scheme !in setOf("http", "https")) return false
        val host = (u.host ?: return false).lowercase().trim('[', ']')
        val ha = runCatching { Uri.parse(haBase).host?.lowercase() }.getOrNull()
        if (host == ha) return true
        if (!host.contains('.') && !host.contains(':')) return true
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        val literal = host.matches(Regex("^[0-9.]+$")) || host.contains(':')
        if (!literal) return false
        val a = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        if (a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress) return true
        val b = a.address
        return b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC   // IPv6 ULA fc00::/7
    }

    fun allowed(url: String, haBase: String, mode: String): Boolean = when (mode) {
        "all" -> url.startsWith("http://") || url.startsWith("https://")
        "local" -> isLocal(url, haBase)
        else -> false
    }

    /** Relative Pfade (/local/…) gegen die HA-Adresse. */
    fun absolute(url: String, haBase: String): String =
        if (url.startsWith("/")) haBase.trimEnd('/') + url else url

    @SuppressLint("SetJavaScriptEnabled")
    fun baseSettings(w: WebView) {
        w.setBackgroundColor(Color.TRANSPARENT)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            builtInZoomControls = false; displayZoomControls = false
        }
        w.isVerticalScrollBarEnabled = false; w.isHorizontalScrollBarEnabled = false
    }

    /** Hinweisfläche im Stil des Platzhalters (Symbol, Titel, Zusatz). */
    fun note(ctx: Context, icon: String, title: String, sub: String): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        background = cardShape(ctx); minimumHeight = ctx.dpi(64)
        setPadding(ctx.dpi(14), ctx.dpi(10), ctx.dpi(14), ctx.dpi(10))
        Mdi.glyph(icon)?.let { g -> addView(TextView(ctx).apply { typeface = Mdi.typeface; text = g; textSize = 24f; setTextColor(Theme.color("primary-color", C.DIM)); setPadding(0, 0, ctx.dpi(10), 0) }) }
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply { text = title; textSize = 14f; setTextColor(C.TEXT); maxLines = 2 })
            if (sub.isNotEmpty()) addView(TextView(ctx).apply { text = sub; textSize = 12f; setTextColor(C.DIM); maxLines = 3 })
        })
        contentDescription = "$title: $sub"
    }
}

/** hui-iframe-card: url, aspect_ratio, title, allow, disable_sandbox (WebView hat keine Sandbox-Stufen). */
object IframeCardType : CardType {
    override val types = setOf("iframe")
    override val specs = mapOf("iframe" to """
        {"keys": ["url", "aspect_ratio", "title", "allow", "allow_open_top_navigation", "disable_sandbox", "theme"],
         "superfluous": ["allow", "allow_open_top_navigation", "disable_sandbox"]}
    """.trimIndent())

    /** HA getGridOptions der iframe-Karte: volle Breite, 4 Zeilen (bzw. nach aspect_ratio im Masonry). */
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 4)
    override fun minSize(card: JSONObject) = SectionGrid.LP(3, 2)

    override fun create(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val base = p.act.auth.baseUrl
        val raw = card.optString("url").trim()
        val url = WebSupport.absolute(raw, base)
        val mode = Screen.webIframe
        if (raw.isEmpty()) return WebSupport.note(ctx, "mdi:web-off", I18n.s(R.string.web_iframe_title), I18n.s(R.string.web_no_url))
        if (!WebSupport.iframe(ctx)) return WebSupport.note(ctx, "mdi:web-off", I18n.s(R.string.web_iframe_title), I18n.s(R.string.web_no_webview))
        if (!WebSupport.allowed(url, base, mode)) return WebSupport.note(ctx, "mdi:web-off", I18n.s(R.string.web_iframe_title),
            I18n.s(if (mode == "off") R.string.web_iframe_off else R.string.web_iframe_blocked, Uri.parse(url).host ?: url))
        val title = card.optString("title").takeIf { it.isNotEmpty() }
        val ratio = ratio(card.optString("aspect_ratio"))
        return IframeView(ctx, url, base, mode, title, ratio)
    }

    /** aspect_ratio wie HA: "50%", "16:9", "16x9", "1.78" (Breite/Höhe) → Höhe je Breite; Vorgabe 50 %. */
    fun ratio(s: String): Float {
        val t = s.trim()
        if (t.isEmpty()) return 0.5f
        t.removeSuffix("%").toFloatOrNull()?.takeIf { t.endsWith("%") && it > 0 }?.let { return it / 100f }
        Regex("^(\\d+(?:\\.\\d+)?)\\s*[:x]\\s*(\\d+(?:\\.\\d+)?)$").find(t)?.let { m ->
            val w = m.groupValues[1].toFloat(); val h = m.groupValues[2].toFloat()
            if (w > 0 && h > 0) return h / w
        }
        t.toFloatOrNull()?.takeIf { it > 0 }?.let { return 1f / it }
        return 0.5f
    }

    /** Karte mit WebView, die erst beim Einhängen entsteht und beim Aushängen freigegeben wird. */
    @SuppressLint("ViewConstructor")
    private class IframeView(ctx: Context, val url: String, val base: String, val mode: String, title: String?, val ratio: Float) : LinearLayout(ctx) {
        private val host = FrameLayout(ctx)
        private var web: WebView? = null
        private val main = Handler(Looper.getMainLooper())
        private val release = Runnable { drop() }

        init {
            orientation = VERTICAL
            background = cardShape(ctx)
            clipToOutline = true
            if (title != null) addView(TextView(ctx).apply {
                text = title; textSize = 20f; setTextColor(C.TEXT)
                setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), ctx.dpi(8))
            })
            addView(host, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            contentDescription = title ?: url
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Raster mit fester Höhe: füllen; sonst Höhe nach aspect_ratio (wie die padding-top-Hülle von HA)
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val head = if (childCount > 1) { getChildAt(0).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED); getChildAt(0).measuredHeight } else 0
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(head + (w * ratio).toInt(), MeasureSpec.EXACTLY))
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            main.removeCallbacks(release)
            if (web == null) create()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            // kurz warten: Umhängen beim Neuaufbau soll die Seite nicht neu laden
            main.postDelayed(release, 3_000)
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            web?.let { if (visibility == VISIBLE) it.onResume() else it.onPause() }
        }

        private fun create() {
            host.removeAllViews()
            val w = try { WebView(context) } catch (e: Exception) {
                AppLog.add("iframe: WebView nicht verfügbar: ${e.message}")
                host.addView(WebSupport.note(context, "mdi:web-off", I18n.s(R.string.web_iframe_title), I18n.s(R.string.web_no_webview)))
                return
            }
            WebSupport.baseSettings(w)
            w.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // Navigation im Rahmen nur zu erlaubten Adressen (Hauptrahmen); Unterrahmen lässt die WebView zu
                    if (!request.isForMainFrame) return false
                    val ok = WebSupport.allowed(request.url.toString(), base, mode)
                    if (!ok) AppLog.add("iframe: Ziel gesperrt ${request.url.host}")
                    return !ok
                }
                // Renderer weg (Speichermangel/Absturz): ohne true reißt WebView die ganze App mit
                @TargetApi(Build.VERSION_CODES.O)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    AppLog.add("iframe: Webansicht beendet (crash=${detail.didCrash()})")
                    if (web === view) { drop(); host.addView(WebSupport.note(context, "mdi:web-off", I18n.s(R.string.web_iframe_title), I18n.s(R.string.web_crashed))) }
                    else runCatching { view.destroy() }
                    return true
                }
            }
            host.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            web = w
            w.loadUrl(url)
        }

        private fun drop() {
            val w = web ?: return
            web = null
            host.removeView(w)
            runCatching { w.stopLoading(); w.loadUrl("about:blank"); w.destroy() }
        }
    }
}

/**
 * Unbekannte custom:-Karte im HA-Frontend. Ablauf: /manifest.json (gleiche Herkunft) → Zugang als „hassTokens“ in den
 * localStorage (Format des HA-Frontends, Refresh-Token des Displays) → leichte HA-Seite /profile/general → Oberfläche
 * ausblenden, Lovelace-Ressourcen laden, Karte erzeugen, hass weiterreichen. Mehr-Infos, Aktionen und Navigation gehen
 * an die App (nativ), damit keine Dialoge in der unsichtbaren HA-Oberfläche aufgehen.
 */
object WebCustomCard {
    @Volatile var alive = 0; private set

    /** null = nicht zuständig (aus, Hardware zu schwach) → normaler Platzhalter. */
    fun create(card: JSONObject, p: Panel): View? {
        val type = card.optString("type")
        if (!type.startsWith("custom:") || !Screen.webCards) return null
        val ctx = p.act
        if (!WebSupport.cards(ctx)) return WebSupport.note(ctx, "mdi:puzzle-remove-outline", I18n.s(R.string.card_unsupported),
            "$type · " + I18n.s(R.string.web_cards_weak))
        if (p.act.auth.baseUrl.isEmpty()) return null
        return CardView(p, card)
    }

    @SuppressLint("ViewConstructor", "AddJavascriptInterface")
    private class CardView(val p: Panel, val card: JSONObject) : FrameLayout(p.act) {
        private var web: WebView? = null
        private var counted = false
        private var contentH = 0
        private val main = Handler(Looper.getMainLooper())
        private val release = Runnable { drop() }
        // Notbremse: Karte nicht fertig (z. B. Element gibt es nicht) → nach 40 s Platzhalter statt ewig „lädt“
        private val timeout = Runnable { if (web != null && loading.parent != null) fail(I18n.s(R.string.web_cards_timeout)) }
        private val type = card.optString("type")
        private val loading = WebSupport.note(context, "mdi:web-sync", I18n.s(R.string.web_cards_loading), type)

        init {
            addView(loading, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            contentDescription = type
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY && contentH > 0) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(context.dpi(contentH), MeasureSpec.EXACTLY))
            } else super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            main.removeCallbacks(release)
            if (web == null) start()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            main.postDelayed(release, 3_000)
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            web?.let { if (visibility == VISIBLE) it.onResume() else it.onPause() }
        }

        private fun fail(msg: String) {
            AppLog.add("Webkarte $type: $msg")
            drop()
            removeAllViews()
            addView(WebSupport.note(context, "mdi:puzzle-remove-outline", I18n.s(R.string.card_unsupported), "$type · $msg"))
        }

        private fun start() {
            if (alive >= WebSupport.CARDS_MAX_ALIVE) { fail(I18n.s(R.string.web_cards_limit, WebSupport.CARDS_MAX_ALIVE)); return }
            val w = try { WebView(context) } catch (e: Exception) { fail(e.message ?: "WebView"); return }
            alive++; counted = true
            WebSupport.baseSettings(w)
            val base = p.act.auth.baseUrl.trimEnd('/')
            val baseHost = Uri.parse(base).host
            w.addJavascriptInterface(Bridge(), "HPBridge")
            w.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && request.url.host != baseHost   // nur HA selbst
                override fun onPageFinished(view: WebView, url: String) {
                    if (web !== view) return
                    when {
                        url.endsWith("/manifest.json") -> tokens(view, base)
                        url.contains("hp_card=1") -> view.evaluateJavascript(bootstrap(card, dashPath()), null)
                    }
                }
                @TargetApi(Build.VERSION_CODES.O)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (web === view) fail(I18n.s(R.string.web_crashed)) else runCatching { view.destroy() }
                    return true
                }
            }
            web = w
            w.visibility = INVISIBLE
            addView(w, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            w.loadUrl("$base/manifest.json")
            main.postDelayed(timeout, 40_000)
        }

        /** Zugang im Hintergrund holen (Netz), dann als hassTokens setzen und zur leichten HA-Seite. */
        private fun tokens(view: WebView, base: String) {
            val auth = p.act.auth
            Thread {
                val access = auth.accessToken() ?: ""
                val t = JSONObject().put("hassUrl", base).put("clientId", auth.clientId.ifEmpty { JSONObject.NULL })
                    .put("refresh_token", auth.refreshToken.ifEmpty { JSONObject.NULL }).put("access_token", access)
                    .put("token_type", "Bearer")
                    // Langzeit-Token: weit in der Zukunft, damit das Frontend nicht erneuern will
                    .put("expires_in", if (auth.usesRefresh) 1800 else 315_360_000)
                    .put("expires", System.currentTimeMillis() + if (auth.usesRefresh) 1_500_000L else 315_360_000_000L)
                main.post {
                    if (web !== view) return@post
                    if (access.isEmpty()) { fail("no access"); return@post }
                    val js = "localStorage.setItem('hassTokens', ${JSONObject.quote(t.toString())});" +
                        "localStorage.setItem('dockedSidebar', '\"always_hidden\"');" +
                        // Theme und Hell/Dunkel wie die App, sonst nimmt das Frontend prefers-color-scheme der WebView
                        "localStorage.setItem('selectedTheme', ${JSONObject.quote(JSONObject().put("theme", Theme.name).put("dark", Theme.dark).toString())});" +
                        "location.replace('/profile/general?hp_card=1');"
                    view.evaluateJavascript(js, null)
                }
            }.start()
        }

        /** Lovelace-Dashboard für ältere Frontends (Helfer erst mit Dashboard): das eigene, sonst „lovelace“. */
        private fun dashPath(): String = p.act.dashboard.takeIf { it.contains('-') } ?: "lovelace"

        private fun drop() {
            val w = web
            web = null
            main.removeCallbacks(timeout)
            if (counted) { alive--; counted = false }
            if (w != null) { removeView(w); runCatching { w.stopLoading(); w.loadUrl("about:blank"); w.destroy() } }
        }

        /** Nur diese Aufrufe kennt die Seite: Größe, fertig, Fehler, Mehr-Infos, Aktion, Navigation. */
        private inner class Bridge {
            @JavascriptInterface fun size(h: Int) { main.post { if (h > 0 && h != contentH) { contentH = h; requestLayout() } } }
            @JavascriptInterface fun ready() { main.post { web?.visibility = VISIBLE; removeView(loading) } }
            @JavascriptInterface fun error(msg: String) { main.post { fail(msg.take(120)) } }
            @JavascriptInterface fun moreInfo(id: String) { main.post { if (id.isNotEmpty()) MoreInfo.show(p, id) } }
            @JavascriptInterface fun action(json: String) {
                main.post {
                    runCatching {
                        val d = JSONObject(json)
                        val cfg = d.optJSONObject("config") ?: JSONObject()
                        val which = d.optString("action", "tap")
                        p.run(cfg.optJSONObject(which + "_action"), cfg.optString("entity").ifEmpty { null }, if (which == "tap") "more-info" else "none", cfg)
                    }.onFailure { AppLog.add("Webkarte $type Aktion: ${it.message}") }
                }
            }
            @JavascriptInterface fun navigate(path: String) {
                main.post { p.run(JSONObject().put("action", "navigate").put("navigation_path", path), null, "none") }
            }
        }
    }

    /** Seiten-Skript: HA-Oberfläche weg, Ressourcen laden, Karte bauen, hass nachführen, Ereignisse an die App. */
    fun bootstrap(card: JSONObject, dash: String): String = """
        (async () => {
          const B = window.HPBridge, cfg = ${card}, DASH = ${JSONObject.quote(dash)};
          try {
            const st = document.createElement('style');
            st.textContent = 'html,body{background:transparent!important;margin:0;overflow:hidden}home-assistant{display:none!important}#hp{position:absolute;left:0;top:0;right:0}';
            document.head.appendChild(st);
            const wait = (f, ms) => new Promise((res, rej) => { const t0 = Date.now(); const t = setInterval(() => {
              let v; try { v = f(); } catch (e) {}
              if (v) { clearInterval(t); res(v); } else if (Date.now() - t0 > ms) { clearInterval(t); rej(new Error('timeout')); } }, 100); });
            const ha = await wait(() => { const e = document.querySelector('home-assistant'); return e && e.hass && e.hass.states && e; }, 30000);
            const go = (path) => { history.pushState(null, '', path); window.dispatchEvent(new CustomEvent('location-changed', { detail: { replace: false } })); };
            // neuere Frontends (ab ~2026.12) haben loadCardHelpers auf jeder Seite; ältere erst mit einem Dashboard:
            // kurz (unsichtbar) das Standard-Dashboard öffnen, Helfer holen, zurück zur leichten Seite
            if (!window.loadCardHelpers) await wait(() => window.loadCardHelpers, 2000).catch(() => {});
            if (!window.loadCardHelpers) { go('/' + DASH + '/0?hp_card=1'); await wait(() => window.loadCardHelpers, 30000); go('/profile/general?hp_card=1'); }
            const res = await ha.hass.callWS({ type: 'lovelace/resources' }).catch(() => []);
            for (const r of res) {
              if (r.type === 'css') { const l = document.createElement('link'); l.rel = 'stylesheet'; l.href = r.url; document.head.appendChild(l); }
              else { const s = document.createElement('script'); if (r.type === 'module') s.type = 'module'; s.src = r.url; document.head.appendChild(s); }
            }
            const tag = cfg.type.slice(7);
            await Promise.race([customElements.whenDefined(tag), new Promise(r => setTimeout(r, 10000))]);
            if (!customElements.get(tag)) throw new Error('element ' + tag + ' not loaded');
            const helpers = await window.loadCardHelpers();
            const box = document.createElement('div'); box.id = 'hp'; document.body.appendChild(box);
            box.addEventListener('hass-more-info', e => { e.stopPropagation(); B.moreInfo((e.detail && e.detail.entityId) || ''); }, true);
            box.addEventListener('hass-action', e => { e.stopPropagation(); B.action(JSON.stringify(e.detail || {})); }, true);
            const push = history.pushState.bind(history);
            history.pushState = (s, t, u) => { if (u && String(u).indexOf('hp_card=1') < 0) B.navigate(String(u)); else push(s, t, u); };
            const el = helpers.createCardElement(cfg);
            el.hass = ha.hass;
            box.appendChild(el);
            let last = ha.hass;
            setInterval(() => { if (ha.hass !== last) { last = ha.hass; el.hass = last; } }, 250);
            new ResizeObserver(() => B.size(Math.ceil(box.getBoundingClientRect().height))).observe(box);
            setTimeout(() => B.ready(), 300);
          } catch (e) { B.error(String((e && e.message) || e)); }
        })();
    """.trimIndent()
}
