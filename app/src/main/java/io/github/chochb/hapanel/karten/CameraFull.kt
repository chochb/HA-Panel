package io.github.chochb.hapanel

import android.app.Dialog
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject

/**
 * Kamera-Vollbild (ab 2.27, HP-103): Antippen einer Kamera öffnet statt der Details das Live-Bild bildschirmfüllend auf
 * Schwarz (Bild ganz sichtbar, „contain“), mit Ton (Lautsprecher-Taste schaltet stumm), Name oben, Schließen-Taste und
 * „Details“ für die bisherigen Mehr-Infos. Wiedergabe wie in Karten über HLS (camera/stream), Standbild bis zum ersten
 * Frame. Gegensprechen (Mikrofon) braucht WebRTC und ist mit HLS nicht möglich; für Klingeln Tasten per
 * Daten der Kamera-Entität (Attribut „hapanel_actions“: Liste {name, icon, action, data}) ausführbar.
 */
object CameraFull {
    private var open: Dialog? = null

    private const val CONTROLS_TIMEOUT = 3000L
    private const val MAX_ZOOM = 5f
    private const val MINIMAP = 64

    /** Tag des per Aktion geöffneten Vollbilds (hapanel.show_camera), "" ohne Tag; null = keins per Aktion offen. */
    private var remoteTag: String? = null

    /**
     * ab 3.4.8b3 (Int#73): Aktion hapanel.show_camera – Live-Bild als Vollbild über der aktuellen Ansicht, Bildschirm an.
     * Tippen schließt (statt Bedienelemente umzuschalten), nach duration s schließt es von selbst; ein neuer Aufruf ersetzt
     * das offene Bild, notify clear_notification mit gleichem Tag schließt es.
     */
    fun showRemote(p: Panel, cam: String, duration: Int, tag: String) {
        Screen.wake("on", "Aktion show_camera")
        show(p, cam, remote = true)
        val d = open ?: return
        remoteTag = tag
        if (duration > 0) Handler(Looper.getMainLooper()).postDelayed({ if (open === d) d.dismiss() }, duration * 1000L)
        AppLog.add("Aktion show_camera: $cam" + (if (duration > 0) " für $duration s" else "") + (if (tag.isNotEmpty()) " (Tag $tag)" else ""))
    }

    fun clearRemote(tag: String) {
        if (tag.isNotEmpty() && remoteTag == tag) open?.dismiss()
    }

    fun show(p: Panel, cam: String, remote: Boolean = false) {
        val act = p.act
        open?.dismiss()
        remoteTag = null
        val d = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        // HA 2026.12 keep-awake: Bildschirm bleibt an, solange die Kamera offen ist
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(act).apply { setBackgroundColor(Color.BLACK) }
        // Bildfläche (Standbild + Video), wird beim Zoomen skaliert und verschoben
        val stage = FrameLayout(act).apply { pivotX = 0f; pivotY = 0f }
        val still = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        stage.addView(still, FrameLayout.LayoutParams(MATCH, MATCH))
        val player = Player(act, cam, p, still)
        stage.addView(player.view, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(stage, FrameLayout.LayoutParams(MATCH, MATCH))
        val pic = p.state(cam)?.attrs?.optString("entity_picture")?.ifEmpty { null }
        pic?.let { Images.load(it, still, act.resources.displayMetrics.widthPixels, useCache = false) }

        // obere Leiste: Verbindungsabzeichen, Name, Details, Schließen
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dpi(12), act.dpi(8), act.dpi(8), act.dpi(8))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x99000000.toInt(), 0x00000000))
        }
        val badge = StreamBadge(act)
        bar.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, act.dpi(28)).apply { marginEnd = act.dpi(12) })
        bar.addView(TextView(act).apply {
            text = p.state(cam)?.let { Ha.friendly(it, cam) } ?: cam; haFont("m", 18f); setTextColor(Color.WHITE); maxLines = 1
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun button(icon: String, onClick: (IconView) -> Unit): IconView = IconView(act, 28, false).apply {
            set(icon, Color.WHITE, false); gravity = Gravity.CENTER; isClickable = true
            background = HaUi.pressable(act, Color.WHITE); setOnClickListener { onClick(this) }
        }.also { bar.addView(it, LinearLayout.LayoutParams(act.dpi(48), act.dpi(48)).apply { marginStart = act.dpi(4) }) }
        button("mdi:information-outline") { d.dismiss(); MoreInfo.showDetails(p, cam) }
        button("mdi:close") { d.dismiss() }
        root.addView(bar, FrameLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // rechts oben unter der Leiste: Übersichtskarte + Zoom zurücksetzen (nur gezoomt)
        val zoomRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        val minimap = Minimap(act, pic)
        zoomRow.addView(minimap, LinearLayout.LayoutParams(act.dpi(MINIMAP), act.dpi(MINIMAP * 9 / 16)).apply { marginEnd = act.dpi(8) })
        val resetZoom = roundControl(act, "mdi:magnify-minus-outline")
        zoomRow.addView(resetZoom, LinearLayout.LayoutParams(act.dpi(40), act.dpi(40)))
        root.addView(zoomRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = act.dpi(68); marginEnd = act.dpi(8) })

        // links unten: Ton (nur mit Tonspur; bleibt stehen, solange stumm)
        val sound = roundControl(act, "mdi:volume-high").apply { visibility = View.GONE }
        root.addView(sound, FrameLayout.LayoutParams(act.dpi(40), act.dpi(40), Gravity.BOTTOM or Gravity.START).apply { setMargins(act.dpi(8), 0, 0, act.dpi(8)) })

        // Tasten der Entität (z. B. Tür öffnen an der Klingel), unten mittig
        p.state(cam)?.attrs?.optJSONArray("hapanel_actions")?.let { arr ->
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, 0, 0, act.dpi(24)) }
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                row.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true
                    setPadding(act.dpi(16), act.dpi(8), act.dpi(16), act.dpi(8))
                    background = HaUi.pressable(act, Color.WHITE)
                    addView(IconView(act, 32, false).apply { set(a.optString("icon", "mdi:gesture-tap"), Color.WHITE, false); gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(act.dpi(40), act.dpi(40)))
                    addView(TextView(act).apply { text = a.optString("name"); haFont("m", 13f); setTextColor(Color.WHITE) })
                    setOnClickListener {
                        val svc = a.optString("action").ifEmpty { a.optString("service") }
                        if (svc.contains('.')) p.call(svc, a.optJSONObject("target"), a.optJSONObject("data") ?: JSONObject())
                    }
                })
            }
            root.addView(row, FrameLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }

        // ---- Bedienelemente: nach 3 s ohne Eingabe ausblenden, Tippen schaltet um (ha-camera-player behaviour.1/2)
        val h = Handler(Looper.getMainLooper())
        var controls = true
        var hasAudio = false
        var zoomed = false
        fun applyControls() {
            val vis = if (controls) View.VISIBLE else View.INVISIBLE
            bar.visibility = vis
            // Abzeichen bleibt sichtbar, solange nicht live; ohne Leiste dann allein oben links
            if (!controls && badge.state != "live") { bar.visibility = View.VISIBLE; for (i in 0 until bar.childCount) bar.getChildAt(i).visibility = if (bar.getChildAt(i) === badge) View.VISIBLE else View.INVISIBLE; bar.background.alpha = 0 }
            else { for (i in 0 until bar.childCount) bar.getChildAt(i).visibility = View.VISIBLE; bar.background.alpha = 255 }
            zoomRow.visibility = if (zoomed && controls) View.VISIBLE else View.GONE
            sound.visibility = if (hasAudio && (controls || player.muted)) View.VISIBLE else View.GONE
        }
        val hide = Runnable { controls = false; applyControls() }
        fun poke() { controls = true; applyControls(); h.removeCallbacks(hide); h.postDelayed(hide, CONTROLS_TIMEOUT) }

        sound.setOnClickListener {
            player.muted = !player.muted
            (sound.getChildAt(0) as IconView).set(if (player.muted) "mdi:volume-off" else "mdi:volume-high", Color.WHITE, false)
            sound.contentDescription = I18n.s(if (player.muted) R.string.cam_unmute else R.string.cam_mute)
            poke()
        }
        sound.contentDescription = I18n.s(R.string.cam_mute)
        badge.setOnClickListener { streamInfo(act, badge.state); poke() }
        player.onStatus = { st -> badge.state = st; applyControls() }
        player.onAudio = { a -> hasAudio = a; applyControls() }

        // ---- Zoom (Zwei-Finger, Doppeltippen 2×/zurück, Ziehen verschiebt), höchstens 5×, Bild bleibt im Rahmen
        var scale = 1f; var tx = 0f; var ty = 0f
        fun picRect(): android.graphics.RectF {
            val w = root.width.toFloat(); val hh = root.height.toFloat()
            val (pw, ph) = player.videoSize().takeIf { it.first > 0 }
                ?: still.drawable?.let { it.intrinsicWidth to it.intrinsicHeight }?.takeIf { it.first > 0 } ?: (16 to 9)
            val fit = minOf(w / pw, hh / ph)
            val rw = pw * fit; val rh = ph * fit
            return android.graphics.RectF((w - rw) / 2, (hh - rh) / 2, (w + rw) / 2, (hh + rh) / 2)
        }
        fun clampAxis(off: Float, len: Float, start: Float, plen: Float): Float {
            val scaled = plen * scale
            if (scaled <= len) return (len - scaled) / 2 - start * scale
            return off.coerceIn(len - (start + plen) * scale, -start * scale)
        }
        fun applyZoom() {
            val r = picRect()
            if (scale <= 1f) { scale = 1f; tx = 0f; ty = 0f } else {
                tx = clampAxis(tx, root.width.toFloat(), r.left, r.width())
                ty = clampAxis(ty, root.height.toFloat(), r.top, r.height())
            }
            stage.scaleX = scale; stage.scaleY = scale; stage.translationX = tx; stage.translationY = ty
            val was = zoomed
            zoomed = scale > 1f
            // sichtbarer Teil des Bildes für die Übersicht (0..1)
            if (zoomed) {
                val vx = (-tx / scale - r.left) / r.width(); val vy = (-ty / scale - r.top) / r.height()
                val vw = root.width / scale / r.width(); val vh = root.height / scale / r.height()
                minimap.setArea(vx.coerceIn(0f, 1f), vy.coerceIn(0f, 1f), vw.coerceAtMost(1f), vh.coerceAtMost(1f), r.width() / r.height())
            }
            if (was != zoomed) applyControls()
        }
        fun zoomAt(newScale: Float, fx: Float, fy: Float) {
            val ns = newScale.coerceIn(1f, MAX_ZOOM)
            // Punkt unter dem Finger bleibt stehen
            tx = fx - (fx - tx) * ns / scale; ty = fy - (fy - ty) * ns / scale
            scale = ns; applyZoom()
        }
        resetZoom.contentDescription = I18n.s(R.string.cam_reset_zoom)
        resetZoom.setOnClickListener { scale = 1f; applyZoom(); poke() }

        val scaleDet = android.view.ScaleGestureDetector(act, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(det: android.view.ScaleGestureDetector): Boolean { zoomAt(scale * det.scaleFactor, det.focusX, det.focusY); return true }
        })
        val gestDet = android.view.GestureDetector(act, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                if (remote) { d.dismiss(); return true }
                if (controls) { controls = false; h.removeCallbacks(hide); applyControls() } else poke()
                return true
            }
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                if (scale > 1f) { scale = 1f; applyZoom() } else zoomAt(2f, e.x, e.y)
                return true
            }
            override fun onScroll(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, dx: Float, dy: Float): Boolean {
                if (scale <= 1f || scaleDet.isInProgress) return false
                tx -= dx; ty -= dy; applyZoom(); return true
            }
        })
        root.setOnTouchListener { _, e -> scaleDet.onTouchEvent(e); gestDet.onTouchEvent(e); true }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (scale > 1f) applyZoom() }

        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.setOnDismissListener { h.removeCallbacksAndMessages(null); player.stop(); if (open === d) { open = null; remoteTag = null } }
        open = d
        d.show()
        if (p.state(cam)?.state == "unavailable") badge.state = "unavailable"
        player.start()
        poke()
        AppLog.add("Kamera-Vollbild: $cam")
    }

    /** Runde Taste wie .control im ha-camera-player: 40, Symbol 22, Schwarz 45 %, heller Rand. */
    private fun roundControl(ctx: android.content.Context, icon: String) = FrameLayout(ctx).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x73000000); setStroke(ctx.dpi(1), 0x26FFFFFF)
        }
        isClickable = true
        addView(IconView(ctx, 22, false).apply { set(icon, Color.WHITE, false); gravity = Gravity.CENTER }, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    /** ha-camera-stream-badge: Pille 28 hoch, Punkt 8 (grün live, weiß pulsierend beim Verbinden, rot getrennt). */
    private class StreamBadge(ctx: android.content.Context) : LinearLayout(ctx) {
        private val dot = View(ctx)
        private val label = TextView(ctx).apply { haFont("s", 12f); setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
        private val dotBg = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
        private var pulse: android.animation.ObjectAnimator? = null
        var state = "connecting"
            set(v) { field = v; render() }
        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(14f); setColor(0x73000000); setStroke(ctx.dpi(1), 0x26FFFFFF) }
            dot.background = dotBg
            addView(dot, LayoutParams(ctx.dpi(8), ctx.dpi(8)).apply { marginEnd = ctx.dpi(4) })
            addView(label)
            isClickable = true
            contentDescription = I18n.s(R.string.cam_show_details)
            render()
        }
        private fun render() {
            pulse?.cancel(); dot.alpha = 1f
            dotBg.setColor(when (state) { "live" -> 0xFF3BA55C.toInt(); "disconnected" -> 0xFFE0453A.toInt(); "unavailable" -> 0x80FFFFFF.toInt(); else -> 0xCCFFFFFF.toInt() })
            label.text = I18n.s(when (state) { "live" -> R.string.cam_live; "disconnected" -> R.string.cam_disconnected; "unavailable" -> R.string.unavailable; else -> R.string.cam_connecting })
            if (state == "connecting") pulse = android.animation.ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.3f, 1f).apply {
                duration = 1200; repeatCount = android.animation.ValueAnimator.INFINITE; start() }
        }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); pulse?.cancel() }
    }

    /** Übersicht: ganzes Bild klein, sichtbarer Teil weiß umrandet (64 an der langen Seite). */
    private class Minimap(ctx: android.content.Context, pic: String?) : FrameLayout(ctx) {
        private val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_XY }
        private val area = View(ctx).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(2f); setColor(0x33FFFFFF); setStroke((1.5f * ctx.resources.displayMetrics.density).toInt(), Color.WHITE) }
        }
        init {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(4f); setColor(0x73000000); setStroke(ctx.dpi(1), 0x4DFFFFFF) }
            clipToOutline = true
            addView(img, LayoutParams(MATCH, MATCH)); addView(area, LayoutParams(0, 0))
            pic?.let { Images.load(it, img, ctx.dpi(MINIMAP), useCache = false) }
        }
        fun setArea(x: Float, y: Float, w: Float, h: Float, aspect: Float) {
            val long = context.dpi(MINIMAP)
            val mw = if (aspect >= 1f) long else (long * aspect).toInt()
            val mh = if (aspect >= 1f) (long / aspect).toInt() else long
            (layoutParams as? ViewGroup.LayoutParams)?.let { if (it.width != mw || it.height != mh) { it.width = mw; it.height = mh; layoutParams = it } }
            (area.layoutParams as LayoutParams).apply { width = (w * mw).toInt(); height = (h * mh).toInt(); leftMargin = (x * mw).toInt(); topMargin = (y * mh).toInt() }
            area.requestLayout()
        }
    }

    /** Verbindungsinfo (ha-camera-stream-info-dialog): Einleitung, HLS in Benutzung, WebRTC im Panel nicht verfügbar. */
    private fun streamInfo(act: android.app.Activity, state: String) {
        val dlg = HaDialog(act, I18n.s(R.string.cam_stream_title))
        dlg.content.addView(dlg.text(I18n.s(when (state) {
            "unavailable" -> R.string.cam_stream_unavailable
            "disconnected" -> R.string.cam_stream_disconnected
            else -> R.string.cam_stream_intro
        })))
        fun entry(name: String, status: String, desc: String) {
            dlg.content.addView(TextView(act).apply {
                text = "$name · $status"; haFont("m", 16f); setTextColor(C.TEXT)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }, LinearLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = act.dpi(16) })
            dlg.content.addView(dlg.text(desc).apply { setTextColor(C.DIM) })
        }
        entry("HLS", I18n.s(if (state == "live") R.string.cam_stream_in_use else R.string.cam_connecting), I18n.s(R.string.cam_stream_hls))
        entry("WebRTC", I18n.s(R.string.cam_stream_not_in_app), I18n.s(R.string.cam_stream_webrtc))
        dlg.footerAction(I18n.s(R.string.close), true) { dlg.dismiss() }
        dlg.show()
    }

    /** Wie die Live-Wiedergabe der Karten, aber mit Ton und „contain“. */
    private class Player(ctx: android.content.Context, val cam: String, val p: Panel, val still: ImageView) : TextureView.SurfaceTextureListener {
        val view = TextureView(ctx).apply { alpha = 0f }
        private val h = Handler(Looper.getMainLooper())
        private var mp: ExoPlayer? = null
        private var surface: Surface? = null
        private var wanted = false
        private var retries = 0
        private var vw = 0; private var vh = 0
        var muted = false
            set(v) { field = v; mp?.volume = if (v) 0f else 1f }
        var onStatus: (String) -> Unit = {}
        var onAudio: (Boolean) -> Unit = {}
        fun videoSize() = vw to vh

        init { view.surfaceTextureListener = this }

        fun start() { wanted = true; open() }
        fun stop() { wanted = false; h.removeCallbacksAndMessages(null); release() }

        private fun open() {
            if (surface == null || mp != null || !wanted) return
            val c = p.client ?: return later()
            val id = c.request(JSONObject().put("type", "camera/stream").put("entity_id", cam).put("format", "hls")) { ok, msg ->
                h.post {
                    if (!wanted || mp != null) return@post
                    val url = msg.optJSONObject("result")?.optString("url")?.ifEmpty { null }
                    if (!ok || url == null) { later(); return@post }
                    play(Images.abs(url), surface ?: return@post)
                }
            }
            if (id < 0) later()
        }

        private fun play(url: String, s: Surface) {
            try {
                val m = ExoPlayer.Builder(view.context).build()
                mp = m
                m.volume = if (muted) 0f else 1f
                m.setVideoSurface(s)
                m.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onRenderedFirstFrame() { retries = 0; view.alpha = 1f; still.visibility = View.INVISIBLE; onStatus("live") }
                    override fun onVideoSizeChanged(size: VideoSize) { vw = size.width; vh = size.height; fit() }
                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { onAudio(tracks.containsType(androidx.media3.common.C.TRACK_TYPE_AUDIO)) }
                    override fun onPlayerError(error: PlaybackException) { Log.w(HaClient.TAG, "Vollbild $cam: ${error.errorCodeName}"); release(); later() }
                    override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_ENDED) { release(); later() } }
                })
                m.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                m.playWhenReady = true
                m.prepare()
            } catch (e: Exception) { release(); later() }
        }

        private fun later() {
            if (!wanted) return
            if (p.state(cam)?.state == "unavailable") onStatus("unavailable")
            else if (p.client == null || retries >= 6) onStatus("disconnected") else onStatus("connecting")
            if (++retries <= 6) h.postDelayed({ open() }, 5_000)
        }

        private fun release() {
            mp?.let { try { it.clearVideoSurface(); it.release() } catch (_: Exception) {} }
            mp = null; view.alpha = 0f; still.visibility = View.VISIBLE
        }

        /** object-fit: contain */
        private fun fit() {
            val w = view.width.toFloat(); val hh = view.height.toFloat()
            if (vw <= 0 || vh <= 0 || w <= 0f || hh <= 0f) return
            val scale = minOf(w / vw, hh / vh)
            view.setTransform(Matrix().apply { setScale(vw * scale / w, vh * scale / hh, w / 2, hh / 2) })
        }

        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) { surface = Surface(st); fit(); open() }
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = fit()
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { release(); surface?.release(); surface = null; return true }
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }
}
