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
import android.widget.ImageView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject

/** A visible texture owns at most one live session. Inline cards use cover and never request audio. */
internal class CameraPlayer(
    ctx: Context, private val cam: String, private val p: Panel,
    private val still: ImageView, private val inline: Boolean = false
) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var surface: Surface? = null
    private var wanted = false
    private var selection = 0
    private var generation = 0
    private var busy = false
    private var retries = 0
    private var rtc: CameraRtc? = null
    private var hls: ExoPlayer? = null
    private var vw = 0
    private var vh = 0
    private val preferenceKey = "camera_stream_$cam"
    var available = CameraTransports(false, false)
        private set
    var active: CameraMode? = null
        private set
    /** ab 3.4.12b3: the camera offers WebRTC, but WebRTC is off on this display (available then hides it). */
    var rtcOff = false
        private set

    fun select(mode: CameraMode) {
        if (!wanted || available.select(mode) != mode) return
        if (mode != CameraMode.HLS && !WebRtcLibrary.enabled(view.context)) return
        if (mode != CameraMode.HLS && !WebRtcLibrary.loaded) {
            // Keep the existing HLS stream playing while the user installs the module.
            val choice = ++selection
            android.widget.Toast.makeText(view.context, I18n.s(R.string.rtc_download), android.widget.Toast.LENGTH_SHORT).show()
            WebRtcLibrary.prepare(view.context, force = true) { ok ->
                if (selection != choice || !wanted) return@prepare
                if (ok) select(mode)
                else android.widget.Toast.makeText(view.context, I18n.s(R.string.rtc_failed), android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        selection++
        p.act.prefs.edit().putString(preferenceKey, mode.name).apply()
        if (active == mode) return
        release()
        retries = 0
        open()
    }

    var muted = inline
        set(value) {
            field = value
            rtc?.muted = value
            hls?.volume = if (value) 0f else 1f
        }
    var onStatus: (String) -> Unit = {}
    var onAudio: (Boolean) -> Unit = {}
    fun videoSize() = vw to vh

    val view = object : TextureView(ctx) {
        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (isVisible) open() else release()
        }
    }.apply { alpha = 0f; surfaceTextureListener = this@CameraPlayer }

    fun start() {
        if (wanted) return
        wanted = true
        retries = 0
        open()
    }

    fun stop() {
        wanted = false
        release()
    }

    private fun open() {
        if (!wanted || !view.isShown || surface == null || busy || view.windowVisibility != View.VISIBLE) return
        busy = true
        val c = p.client?.takeIf { it.ready } ?: return retry()
        onStatus(if (p.state(cam)?.state == "unavailable") "unavailable" else "connecting")
        request(c, "camera/capabilities") { caps ->
            val offered = CameraTransports.from(caps)
            // ab 3.4.12b3: WebRTC only when it is on for this display (HA config page or display settings)
            rtcOff = offered.webRtc && !WebRtcLibrary.enabled(view.context)
            available = if (rtcOff) offered.copy(webRtc = false) else offered
            val saved = p.act.prefs.getString(preferenceKey, null)
            val mode = available.fromPreference(saved)
            when {
                mode == null && rtcOff -> {
                    // WebRTC-only camera while WebRTC is off: say so instead of retrying or reporting a lost connection
                    busy = false
                    onStatus("rtc_off")
                }
                mode == null -> retry()
                mode == CameraMode.HLS -> startHls(c)
                saved != CameraMode.WEB_RTC.name && saved != CameraMode.COMPATIBILITY.name -> {
                    // A WebRTC-only camera must not trigger a download without consent: ask instead of reporting a lost connection.
                    busy = false
                    onStatus("choose")
                }
                WebRtcLibrary.loaded -> startWebRtc(c, mode)
                else -> {
                    val token = generation
                    WebRtcLibrary.prepare(view.context) { ok ->
                        if (generation != token || !wanted) return@prepare
                        if (!ok) android.widget.Toast.makeText(view.context, I18n.s(R.string.rtc_failed), android.widget.Toast.LENGTH_LONG).show()
                        when {
                            ok -> startWebRtc(c, mode)
                            available.hls -> startHls(c)
                            else -> {
                                busy = false
                                onStatus("disconnected")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startWebRtc(c: HaClient, mode: CameraMode) {
        active = mode
        fun fallback(reason: String) {
            Log.w(HaClient.TAG, "WebRTC: $reason")
            if (!available.hls || !c.ready) return retry()
            release()
            busy = true
            onStatus("connecting")
            startHls(c)
        }
        request(c, "camera/webrtc/get_client_config") { config ->
            if (config == null) return@request fallback("configuration unavailable")
            val output = surface ?: return@request
            rtc = CameraRtc(c, cam, output, receiveAudio = !inline,
                compatibility = mode == CameraMode.COMPATIBILITY, onSize = ::size,
                onLive = { audio -> onAudio(audio); live() }, failed = ::fallback).also {
                it.muted = muted
                it.start(view.context, config)
            }
        }
    }

    // Ignore responses from an old surface or a timed-out request.
    private fun request(c: HaClient, type: String, done: (JSONObject?) -> Unit) {
        val payload = JSONObject().put("type", type).put("entity_id", cam)
        if (type == "camera/stream") payload.put("format", "hls")
        val id = ++generation
        fun finish(result: JSONObject?) {
            if (id != generation) return
            generation++
            main.removeCallbacksAndMessages(null)
            done(result)
        }
        main.postDelayed({ finish(null) }, 8000)
        if (c.request(payload) { ok, msg -> finish(if (ok) msg.optJSONObject("result") else null) } < 0) finish(null)
    }

    private fun live() {
        retries = 0
        view.alpha = 1f
        still.visibility = View.INVISIBLE
        onStatus("live")
    }

    private fun size(width: Int, height: Int) {
        vw = width
        vh = height
        fit()
    }

    private fun startHls(c: HaClient) {
        active = CameraMode.HLS
        request(c, "camera/stream") { result ->
            val url = result?.optString("url").orEmpty()
            if (url.isBlank()) return@request retry()
            try {
                val m = ExoPlayer.Builder(view.context).build()
                hls = m
                m.volume = if (muted) 0f else 1f
                m.setVideoSurface(surface)
                m.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        if (hls !== m) return
                        live()
                    }
                    override fun onVideoSizeChanged(size: VideoSize) {
                        if (hls === m) size(size.width, size.height)
                    }
                    override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                        if (hls === m) onAudio(tracks.containsType(androidx.media3.common.C.TRACK_TYPE_AUDIO))
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (hls === m) retry()
                    }
                    override fun onPlaybackStateChanged(state: Int) {
                        if (hls === m && state == Player.STATE_ENDED) retry()
                    }
                })
                m.setMediaItem(MediaItem.Builder().setUri(Images.abs(url)).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                m.playWhenReady = true
                m.prepare()
            } catch (_: Exception) { retry() }
        }
    }

    private fun retry() {
        release()
        if (!wanted) return
        onStatus(when {
            p.state(cam)?.state == "unavailable" -> "unavailable"
            p.client?.ready != true || retries >= 6 -> "disconnected"
            else -> "connecting"
        })
        if (++retries <= 6) main.postDelayed({ open() }, if (inline) 10000L else 5000L)
    }

    private fun release() {
        generation++
        main.removeCallbacksAndMessages(null)
        busy = false
        rtc?.close()
        rtc = null
        val m = hls
        hls = null
        m?.let { it.clearVideoSurface(); it.release() }
        active = null
        onAudio(false)
        view.alpha = 0f
        still.visibility = View.VISIBLE
    }

    private fun fit() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (vw <= 0 || vh <= 0 || w <= 0f || h <= 0f) return
        val scale = if (inline) maxOf(w / vw, h / vh) else minOf(w / vw, h / vh)
        view.setTransform(Matrix().apply { setScale(vw * scale / w, vh * scale / h, w / 2, h / 2) })
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(st)
        fit()
        open()
    }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = fit()
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        release()
        surface?.release()
        surface = null
        return true
    }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}
