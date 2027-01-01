package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.PeerConnection.*
import org.webrtc.RtpTransceiver.RtpTransceiverDirection.RECV_ONLY
import java.util.concurrent.atomic.AtomicInteger

/** Trickle ICE can precede both the HA session event and setRemoteDescription. */
internal class IceQueue<T> {
    private var deliver: ((T) -> Unit)? = null
    private val pending = mutableListOf<T>()

    fun add(value: T) {
        val send = deliver
        if (send == null) pending.add(value) else send(value)
    }

    fun ready(send: (T) -> Unit) {
        if (deliver != null) return
        deliver = send
        pending.forEach(send)
        pending.clear()
    }
}

// Android WebRTC converts the MID to UTF-8 in JNI even when the m-line
// index is present. Passing null aborts the process before Kotlin can catch it.
internal fun candidateMid(c: JSONObject): String =
    if (c.isNull("sdpMid")) "" else c.getString("sdpMid")

internal enum class CameraMode { HLS, WEB_RTC, COMPATIBILITY }

internal data class CameraTransports(val webRtc: Boolean, val hls: Boolean) {
    // Keep existing HLS dashboards unchanged until the user opts in on this display.
    fun fromPreference(saved: String?): CameraMode? =
        select(CameraMode.entries.find { it.name == saved } ?: CameraMode.HLS)

    fun select(preferred: CameraMode): CameraMode? = when {
        webRtc && preferred != CameraMode.HLS -> preferred
        hls -> CameraMode.HLS
        webRtc -> CameraMode.WEB_RTC
        else -> null
    }

    companion object {
        fun from(capabilities: JSONObject?): CameraTransports {
            val types = capabilities?.optJSONArray("frontend_stream_types")
                ?: return CameraTransports(false, true) // legacy HA
            val names = (0 until types.length()).map { types.optString(it) }
            return CameraTransports("web_rtc" in names, "hls" in names)
        }
    }
}

/** One receive-only HA subscription. Control and teardown run on the HA client's main thread. */
internal class CameraRtc(
    private val client: HaClient,
    private val cam: String,
    private val surface: Surface,
    private val receiveAudio: Boolean,
    private val compatibility: Boolean,
    private val onSize: (Int, Int) -> Unit,
    private val onLive: (Boolean) -> Unit,
    private val failed: (String) -> Unit
) : PeerConnection.Observer {
    companion object {
        private var initialized = false
    }

    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    private var subscription = -1
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var adm: org.webrtc.audio.AudioDeviceModule? = null
    private var pc: PeerConnection? = null
    private var channel: DataChannel? = null
    private var renderer: EglRenderer? = null
    private var video: VideoTrack? = null
    private var audio: AudioTrack? = null
    private val local = IceQueue<IceCandidate>()
    private val remote = IceQueue<IceCandidate>()
    private val rendered = AtomicInteger()
    private var lastCount = 0
    private var sink: VideoSink? = null

    private var live = false
    var muted = true
        set(value) { field = value; audio?.setEnabled(live && !value) }

    // Never dispose a PeerConnection inside a native observer callback.
    private fun dispatch(block: () -> Unit) {
        main.post {
            if (closed) return@post
            try { block() }
            catch (e: Exception) { failed(e.javaClass.simpleName) }
            catch (e: LinkageError) { failed(e.javaClass.simpleName) }
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (closed) return
            val count = rendered.get()
            if (count == lastCount) return failed("no video")
            lastCount = count
            main.postDelayed(this, 6000)
        }
    }

    fun start(context: Context, config: JSONObject) = dispatch {
        main.postDelayed(watchdog, 10000)
        if (!initialized) {
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions
                .builder(context.applicationContext)
                .setNativeLibraryLoader { WebRtcLibrary.loaded }
                .createInitializationOptions())
            initialized = true
        }
        val gl = EglBase.create().also { egl = it }.eglBaseContext
        // No shared context asks MediaCodec for linear frames instead of a decoder texture.
        // Camera sound is media (volume, ducking and output like HLS), not a voice call; receive-only never records.
        val audioModule = org.webrtc.audio.JavaAudioDeviceModule.builder(context.applicationContext)
            .setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .createAudioDeviceModule().also { adm = it }
        val f = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioModule)
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(if (compatibility) null else gl))
            .createPeerConnectionFactory().also { factory = it }
        val options = config.optJSONObject("configuration") ?: JSONObject()
        val servers = options.optJSONArray("iceServers") ?: JSONArray()
        val ice = (0 until servers.length()).mapNotNull { i ->
            val s = servers.getJSONObject(i)
            val urls = s.optJSONArray("urls")?.let { a -> (0 until a.length()).map { a.getString(it) } }
                ?: listOf(s.optString("urls"))
            val valid = urls.filter { it.isNotBlank() }
            if (valid.isEmpty()) return@mapNotNull null
            IceServer.builder(valid).setUsername(s.optString("username")).setPassword(s.optString("credential")).createIceServer()
        }
        val rtc = RTCConfiguration(ice).apply {
            sdpSemantics = SdpSemantics.UNIFIED_PLAN
            if (options.optString("iceTransportPolicy") == "relay") iceTransportsType = IceTransportsType.RELAY
        }
        val peer = f.createPeerConnection(rtc, this) ?: return@dispatch failed("peer")
        pc = peer
        val recv = RtpTransceiver.RtpTransceiverInit(RECV_ONLY)
        peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, recv)
        if (receiveAudio) peer.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, recv)
        if (!config.isNull("dataChannel")) config.getString("dataChannel").takeIf { it.isNotEmpty() }?.let {
            channel = peer.createDataChannel(it, DataChannel.Init())
        }
        peer.createOffer(Sdp { offer ->
            checkNotNull(offer)
            peer.setLocalDescription(Sdp { subscribe(offer.description) }, offer)
        }, MediaConstraints())
    }

    private inner class Sdp(val done: (SessionDescription?) -> Unit) : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) = dispatch { done(sdp) }
        override fun onSetSuccess() = dispatch { done(null) }
        override fun onCreateFailure(error: String) = dispatch { failed("create SDP") }
        override fun onSetFailure(error: String) = dispatch { failed("set SDP") }
    }

    private fun request(type: String) = JSONObject().put("entity_id", cam).put("type", "camera/webrtc/$type")

    private fun subscribe(offer: String) {
        subscription = client.subscribe(request("offer").put("offer", offer), onResult = { ok, _ ->
            if (!ok) dispatch { failed("offer rejected") }
        }) { event -> dispatch { signal(event) } }
        if (subscription < 0) failed("offline")
    }

    private fun signal(event: JSONObject) {
        when (event.getString("type")) {
            "session" -> {
                val id = event.getString("session_id")
                local.ready { ice ->
                    val candidate = JSONObject().put("candidate", ice.sdp)
                        .put("sdpMid", ice.sdpMid).put("sdpMLineIndex", ice.sdpMLineIndex)
                    val msg = request("candidate").put("session_id", id).put("candidate", candidate)
                    // Losing a single candidate is harmless if another pair connects.
                    client.request(msg) { _, _ -> }
                }
            }
            "answer" -> {
                val answer = SessionDescription(SessionDescription.Type.ANSWER, event.getString("answer"))
                pc?.setRemoteDescription(Sdp { attachTracks() }, answer)
            }
            "candidate" -> {
                val c = event.optJSONObject("candidate") ?: return
                val sdp = c.optString("candidate")
                if (sdp.isBlank()) return // end of candidates
                val mid = candidateMid(c)
                remote.add(IceCandidate(mid, c.optInt("sdpMLineIndex", 0), sdp))
            }
            "error" -> failed("signaling")
        }
    }

    private fun attachTracks() {
        val peer = pc ?: return
        remote.ready { peer.addIceCandidate(it) }
        // An inactive m-line still has a receiver. Only expose negotiated tracks.
        val tracks = peer.transceivers.filter { it.currentDirection == RECV_ONLY }
            .mapNotNull { it.receiver.track() }
        audio = tracks.filterIsInstance<AudioTrack>().firstOrNull()?.apply { setEnabled(false) }
        val track = tracks.filterIsInstance<VideoTrack>().firstOrNull() ?: return failed("no video track")
        video = track
        val output = EglRenderer("Camera").also { renderer = it }
        output.init(checkNotNull(egl).eglBaseContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        output.createEglSurface(surface)
        output.addRenderListener {
            if (rendered.incrementAndGet() == 1) dispatch {
                live = true
                audio?.setEnabled(!muted)
                onLive(audio != null)
            }
        }
        var width = 0
        var height = 0
        sink = VideoSink { frame ->
            val w = frame.rotatedWidth
            val h = frame.rotatedHeight
            if (width != w || height != h) {
                width = w
                height = h
                dispatch { onSize(w, h) }
            }
            output.onFrame(frame)
        }
        track.addSink(sink)
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        if (subscription >= 0) client.unsubscribe(subscription)
        sink?.let { video?.removeSink(it) }
        channel?.dispose()
        pc?.dispose()
        renderer?.release()
        factory?.dispose()
        adm?.release()
        egl?.release()
    }

    override fun onIceCandidate(candidate: IceCandidate) = dispatch { local.add(candidate) }
    override fun onIceConnectionChange(state: IceConnectionState) = dispatch {
        if (state == IceConnectionState.FAILED) failed("ICE")
    }
    override fun onSignalingChange(state: SignalingState) {}
    override fun onIceGatheringChange(state: IceGatheringState) {}
    override fun onIceConnectionReceivingChange(receiving: Boolean) {}
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
    override fun onAddStream(stream: MediaStream) {}
    override fun onRemoveStream(stream: MediaStream) {}
    override fun onDataChannel(channel: DataChannel) {}
    override fun onRenegotiationNeeded() {}
}
