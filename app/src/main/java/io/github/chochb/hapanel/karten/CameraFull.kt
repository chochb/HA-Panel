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

    fun show(p: Panel, cam: String) {
        val act = p.act
        open?.dismiss()
        val d = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(act).apply { setBackgroundColor(Color.BLACK) }
        val still = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(still, FrameLayout.LayoutParams(MATCH, MATCH))
        val player = Player(act, cam, p, still)
        root.addView(player.view, FrameLayout.LayoutParams(MATCH, MATCH))
        p.state(cam)?.attrs?.optString("entity_picture")?.ifEmpty { null }?.let { Images.load(it, still, act.resources.displayMetrics.widthPixels, useCache = false) }

        // obere Leiste: Name, Ton, Details, Schließen
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dpi(12), act.dpi(8), act.dpi(8), act.dpi(8))
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x99000000.toInt(), 0x00000000))
        }
        bar.addView(TextView(act).apply {
            text = p.state(cam)?.let { Ha.friendly(it, cam) } ?: cam; haFont("m", 18f); setTextColor(Color.WHITE); maxLines = 1
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun button(icon: String, onClick: (IconView) -> Unit): IconView = IconView(act, 28, false).apply {
            set(icon, Color.WHITE, false); gravity = Gravity.CENTER; isClickable = true
            background = HaUi.pressable(act, Color.WHITE); setOnClickListener { onClick(this) }
        }.also { bar.addView(it, LinearLayout.LayoutParams(act.dpi(48), act.dpi(48)).apply { marginStart = act.dpi(4) }) }
        button("mdi:volume-high") { b -> player.muted = !player.muted; b.set(if (player.muted) "mdi:volume-off" else "mdi:volume-high", Color.WHITE, false) }
        button("mdi:information-outline") { d.dismiss(); MoreInfo.showDetails(p, cam) }
        button("mdi:close") { d.dismiss() }
        root.addView(bar, FrameLayout.LayoutParams(MATCH, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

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
        root.setOnClickListener { bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.setOnDismissListener { player.stop(); if (open === d) open = null }
        open = d
        d.show()
        player.start()
        AppLog.add("Kamera-Vollbild: $cam")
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
                    override fun onRenderedFirstFrame() { retries = 0; view.alpha = 1f; still.visibility = View.INVISIBLE }
                    override fun onVideoSizeChanged(size: VideoSize) { vw = size.width; vh = size.height; fit() }
                    override fun onPlayerError(error: PlaybackException) { Log.w(HaClient.TAG, "Vollbild $cam: ${error.errorCodeName}"); release(); later() }
                    override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_ENDED) { release(); later() } }
                })
                m.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                m.playWhenReady = true
                m.prepare()
            } catch (e: Exception) { release(); later() }
        }

        private fun later() { if (wanted && ++retries <= 6) h.postDelayed({ open() }, 5_000) }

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
