package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject

/**
 * Kamerabild in Bildkarten (HP-064), wie hui-image mit camera_image/camera_view:
 * - `camera_view: live`: Live-Bild über HA (`camera/stream`, HLS über die stream-Integration), stumm, Standbild bis zum
 *   ersten Frame; nur solange die Karte sichtbar ist (Fenster sichtbar, Bildschirm an). Abbruch → neuer Versuch.
 * - sonst (`auto`): Standbild, alle 10 s neu wie im Frontend.
 * HLS statt WebRTC (WebRTC bräuchte libwebrtc, ca. +10 MB); dafür einige Sekunden Verzögerung. Ab 2.15 spielt
 * Media3/ExoPlayer: der eingebaute MediaPlayer kann die fMP4-Segmente von HA nicht lesen (Fehler -1007, Live blieb
 * beim Standbild).
 */
object CameraImage {
    const val STILL_REFRESH_MS = 10_000L
    private const val RETRY_MS = 10_000L
    private const val MAX_RETRIES = 6

    /** Kamera-Entität der Karte (camera_image, sonst entity bzw. image_entity, wenn es eine Kamera ist), sonst null. */
    fun cameraOf(card: JSONObject, fallback: String?): String? =
        (card.optString("camera_image").ifEmpty { null } ?: fallback)?.takeIf { Ha.domain(it) == "camera" }

    /**
     * Bild in [frame] (enthält [iv] als erstes Kind) für die Kamera [cam] betreiben. Ersetzt für Kameras das einmalige
     * Laden aus [PicUtil.load].
     */
    fun attach(card: JSONObject, cam: String, p: Panel, frame: FrameLayout, iv: ImageView) {
        val live = card.optString("camera_view") == "live"
        val size = p.act.resources.displayMetrics.widthPixels
        val h = Handler(Looper.getMainLooper())
        fun stillUrl(): String? = p.state(cam)?.attrs?.optString("entity_picture")?.ifEmpty { null }
        fun loadStill() {
            val u = stillUrl() ?: return
            Images.load(u + (if (u.contains('?')) "&" else "?") + "_t=" + System.currentTimeMillis(), iv, size, useCache = false)
        }
        p.bind(cam) { stillUrl()?.let { Images.load(it, iv, size) } }
        val refresh = object : Runnable {
            override fun run() { loadStill(); h.postDelayed(this, STILL_REFRESH_MS) }
        }
        val player = if (live) LivePlayer(p.act, cam, p, iv).also { frame.addView(it.view, 1, FrameLayout.LayoutParams(MATCH, MATCH)) } else null
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { h.removeCallbacks(refresh); player?.stop() }
        })
        // Sichtbarkeit des Fensters: Aktivität im Hintergrund / Bildschirm aus → anhalten
        val watcher = object : View(p.act) {
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(visibility)
                if (visibility == View.VISIBLE) {
                    if (player != null) player.start() else { h.removeCallbacks(refresh); h.postDelayed(refresh, STILL_REFRESH_MS) }
                } else { h.removeCallbacks(refresh); player?.stop() }
            }
        }
        frame.addView(watcher, FrameLayout.LayoutParams(0, 0))
    }

    /** HLS-Wiedergabe in einer TextureView (rundet mit der Karte ab, anders als SurfaceView), Bild „cover“. */
    private class LivePlayer(ctx: Context, val cam: String, val p: Panel, val still: ImageView) : TextureView.SurfaceTextureListener {
        val view = TextureView(ctx).apply { alpha = 0f }
        private val h = Handler(Looper.getMainLooper())
        private var mp: ExoPlayer? = null
        private var surface: Surface? = null
        private var wanted = false
        private var retries = 0
        private var vw = 0; private var vh = 0
        private val retry = Runnable { if (wanted) open() }

        init { view.surfaceTextureListener = this }

        fun start() { if (wanted) return; wanted = true; retries = 0; open() }

        fun stop() {
            wanted = false; h.removeCallbacks(retry); release()
            view.alpha = 0f
        }

        private fun open() {
            if (surface == null) return  // Fläche noch nicht da: onSurfaceTextureAvailable startet
            if (mp != null) return
            val c = p.client ?: return later()
            val id = c.request(JSONObject().put("type", "camera/stream").put("entity_id", cam).put("format", "hls")) { ok, msg ->
                h.post {
                    if (!wanted || mp != null) return@post
                    val url = msg.optJSONObject("result")?.optString("url")?.ifEmpty { null }
                    if (!ok || url == null) { Log.w(HaClient.TAG, "Kamera $cam: kein Stream (${msg.optJSONObject("error")?.optString("message")})"); later(); return@post }
                    play(Images.abs(url), surface ?: return@post)
                }
            }
            if (id < 0) later()
        }

        private fun play(url: String, s: Surface) {
            try {
                val m = ExoPlayer.Builder(view.context).build()
                mp = m
                m.volume = 0f
                m.setVideoSurface(s)
                m.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { retries = 0; view.alpha = 1f; still.visibility = View.INVISIBLE }
                    override fun onVideoSizeChanged(size: VideoSize) { vw = size.width; vh = size.height; fit() }
                    override fun onPlayerError(error: PlaybackException) {
                        Log.w(HaClient.TAG, "Kamera $cam: Wiedergabefehler ${error.errorCodeName}: ${error.message}"); release(); later()
                    }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) { release(); later() } }
                })
                m.setMediaItem(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                m.playWhenReady = true
                m.prepare()
            } catch (e: Exception) {
                Log.w(HaClient.TAG, "Kamera $cam: ${e.message}"); release(); later()
            }
        }

        private fun later() {
            if (!wanted) return
            if (++retries > MAX_RETRIES) { Log.w(HaClient.TAG, "Kamera $cam: aufgegeben, Standbild"); return }
            h.removeCallbacks(retry); h.postDelayed(retry, RETRY_MS)
        }

        private fun release() {
            mp?.let { try { it.clearVideoSurface(); it.release() } catch (_: Exception) {} }
            mp = null
            view.alpha = 0f; still.visibility = View.VISIBLE
        }

        /** Wie object-fit: cover: Video mittig auf die Fläche skalieren und überstehende Ränder abschneiden. */
        private fun fit() {
            val w = view.width.toFloat(); val hh = view.height.toFloat()
            if (vw <= 0 || vh <= 0 || w <= 0f || hh <= 0f) return
            val scale = maxOf(w / vw, hh / vh)
            val sx = vw * scale / w; val sy = vh * scale / hh
            view.setTransform(Matrix().apply { setScale(sx, sy, w / 2, hh / 2) })
        }

        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
            surface = Surface(st); fit(); if (wanted) open()
        }
        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = fit()
        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            release(); surface?.release(); surface = null; return true
        }
        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
    }
}
