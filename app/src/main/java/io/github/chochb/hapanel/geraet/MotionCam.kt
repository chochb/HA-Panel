package io.github.chochb.hapanel

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import org.json.JSONObject

/**
 * Camera as a motion sensor (ab 2.37b1, tablets; replaces Fully Kiosk motion detection).
 *
 * - Only with a camera (front camera preferred). Shelly displays have none: no capability, no entities, nothing runs.
 * - Opt-in: off until switched on in HA (switch „Kamera-Bewegung“), remembered in prefs „hw“.
 * - Runs only while the app is in front (Android forbids background camera use; the screen „off“ of tablets is an
 *   overlay, the activity stays resumed).
 * - Purely local: small YUV frames (about 160×120), every [INTERVAL_MS] a 16×12 grid of mean brightness, compared with
 *   the previous frame after removing the global brightness change (auto exposure, light switched on). No image leaves
 *   the device. Motion holds [HOLD_MS] after the last change and wakes the screen like proximity (target „Bei Annäherung“).
 * - Brightness estimate from exposure (exposure time, ISO, aperture) as „cam_lux“; feeds automatic brightness on
 *   devices without a light sensor.
 * - Visible indicator while the camera runs ([onIndicator], green dot top right), in addition to Android's own.
 */
object MotionCam {
    private const val INTERVAL_MS = 400L
    private const val HOLD_MS = 10_000L
    private const val SETTLE_FRAMES = 4
    private const val LIGHT_QUIET_MS = 2_000L
    private const val RETRY_MS = 30_000L
    private const val GX = 16
    private const val GY = 12
    const val DEFAULT_SENSITIVITY = 50

    @Volatile var hasCamera = false; private set
    @Volatile var enabled = false; private set
    @Volatile var sensitivity = DEFAULT_SENSITIVITY; private set
    @Volatile var running = false; private set
    @Volatile var motion: Boolean? = null; private set
    @Volatile var lux: Float = -1f; private set
    @Volatile var error: String? = null; private set

    /** Main thread: camera active (true) or stopped (false), for the indicator. */
    @Volatile var onIndicator: ((Boolean) -> Unit)? = null
    /** Main thread: camera permission missing, the activity asks the user. */
    @Volatile var onPermission: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var camId: String? = null
    private var resumed = false
    /** Permission asked once per switch-on (a denial must not loop). */
    private var asked = false
    private var thread: HandlerThread? = null
    private var bg: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var aperture = 2.0f

    // analysis state (camera thread)
    private var prev: FloatArray? = null
    private var prevMean = 0f
    private var frames = 0
    private var lastFrame = 0L
    private var lastMotion = 0L
    /** ab 2.43: after a light change (lamp on/off, auto exposure settling) no motion until this time. */
    private var lightQuietUntil = 0L
    private var luxSent = -1f

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        camId = findCamera(ctx)
        hasCamera = camId != null
        val p = prefs()
        sensitivity = p?.getInt("cam_sens", DEFAULT_SENSITIVITY) ?: DEFAULT_SENSITIVITY
        enabled = hasCamera && p?.getBoolean("cam_on", false) == true
        if (hasCamera) AppLog.add("Kamera: $camId gefunden, Bewegung ${if (enabled) "ein" else "aus"}")
    }

    private fun prefs() = app?.getSharedPreferences("hw", Context.MODE_PRIVATE)

    private fun findCamera(ctx: Context): String? = try {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val ids = cm?.cameraIdList?.toList() ?: emptyList()
        ids.firstOrNull { cm?.getCameraCharacteristics(it)?.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
            ?: ids.firstOrNull()
    } catch (_: Exception) { null }

    /** Command set_camera from HA: enabled and/or sensitivity (1–100). */
    fun configure(c: JSONObject) {
        if (!hasCamera) return
        val e = prefs()?.edit()
        if (c.has("sensitivity")) { sensitivity = c.optInt("sensitivity", sensitivity).coerceIn(1, 100); e?.putInt("cam_sens", sensitivity) }
        if (c.has("enabled")) { enabled = c.optBoolean("enabled"); e?.putBoolean("cam_on", enabled); if (enabled) asked = false }
        e?.apply()
        AppLog.add("Kamera: Bewegung ${if (enabled) "ein" else "aus"}, Empfindlichkeit $sensitivity")
        update()
        Hardware.notifyChanged()
    }

    fun resume() { resumed = true; update() }
    fun pause() { resumed = false; update() }

    /** Permission answer from the activity. */
    fun permissionResult() { error = null; update(); Hardware.notifyChanged() }

    private fun update() {
        main.removeCallbacks(retry)
        if (enabled && resumed) { if (!running) open() } else if (running || device != null) close("aus")
        if (!enabled) { motion = null; lux = -1f; error = null }
    }

    private val retry = Runnable { if (enabled && resumed && !running) open() }

    private fun fail(why: String) {
        error = why
        AppLog.add("Kamera: $why")
        close(why)
        Hardware.notifyChanged()
        if (why != "permission") main.postDelayed(retry, RETRY_MS)
    }

    private fun open() {
        val ctx = app ?: return
        val id = camId ?: return
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            error = "permission"; Hardware.notifyChanged()
            if (!asked) { asked = true; onPermission?.invoke() }
            return
        }
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val t = HandlerThread("motion-cam").apply { start() }
        thread = t
        val h = Handler(t.looper)
        bg = h
        running = true
        prev = null; frames = 0
        try {
            val ch = cm.getCameraCharacteristics(id)
            aperture = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 2.0f
            val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888)
            val size = sizes?.filter { it.width >= 160 && it.height >= 120 }?.minByOrNull { it.width * it.height }
                ?: sizes?.minByOrNull { it.width * it.height }
            if (size == null) { fail("keine YUV-Größe"); return }
            val fps = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.minByOrNull { it.upper * 100 + it.lower }
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = r
            r.setOnImageAvailableListener({ rd -> onImage(rd) }, h)
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!running) { d.close(); return }
                    device = d
                    @Suppress("DEPRECATION")
                    d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (!running) { s.close(); return }
                            session = s
                            try {
                                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                    addTarget(r.surface)
                                    fps?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.lower, it.upper)) }
                                }.build()
                                s.setRepeatingRequest(req, captureCb, h)
                                error = null
                                AppLog.add("Kamera: läuft (${size.width}x${size.height}${fps?.let { ", $it fps" } ?: ""})")
                                main.post { onIndicator?.invoke(true) }
                                Hardware.notifyChanged()
                            } catch (e: Exception) { fail("Anfrage: ${e.message}") }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) { fail("Sitzung fehlgeschlagen") }
                    }, h)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); if (running) fail("belegt") }
                override fun onError(d: CameraDevice, err: Int) { d.close(); if (running) fail("Fehler $err") }
            }, h)
        } catch (e: SecurityException) {
            fail("permission")
        } catch (e: Exception) {
            fail("öffnen: ${e.message}")
        }
    }

    private fun close(why: String) {
        val wasRunning = running
        running = false
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        session = null; device = null; reader = null
        thread?.quitSafely(); thread = null; bg = null
        if (motion == true) motion = false
        if (wasRunning) {
            AppLog.add("Kamera: gestoppt ($why)")
            main.post { onIndicator?.invoke(false) }
        }
    }

    /** Exposure → brightness estimate: EV100 = log2(N²/t) − log2(ISO/100), lux ≈ 2.5 · 2^EV100. */
    private val captureCb = object : CameraCaptureSession.CaptureCallback() {
        private var last = 0L
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, res: TotalCaptureResult) {
            val now = SystemClock.elapsedRealtime()
            if (now - last < 2000) return
            last = now
            val t = res.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
            val iso = res.get(CaptureResult.SENSOR_SENSITIVITY) ?: return
            if (t <= 0 || iso <= 0) return
            val n = res.get(CaptureResult.LENS_APERTURE) ?: aperture
            val ev = Math.log((n * n) / (t / 1e9)) / Math.log(2.0) - Math.log(iso / 100.0) / Math.log(2.0)
            val l = MotionMath.luxFrom(ev, prevMean)
            lux = l
            if (!Hardware.hasLightSensor) main.post { Screen.feedLux(l) }
            if (luxSent < 0 || Math.abs(l - luxSent) >= maxOf(5f, luxSent * 0.15f)) { luxSent = l; Hardware.notifyChanged() }
        }
    }

    private fun onImage(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrame < INTERVAL_MS) return
            lastFrame = now
            val p = img.planes[0]
            val buf = p.buffer
            val w = img.width; val h = img.height
            val rs = p.rowStride; val ps = p.pixelStride
            val cells = FloatArray(GX * GY)
            val cw = w / GX; val chh = h / GY
            if (cw < 1 || chh < 1) return
            val step = maxOf(1, minOf(cw, chh) / 4)
            for (gy in 0 until GY) for (gx in 0 until GX) {
                var sum = 0L; var n = 0
                var y = gy * chh
                while (y < (gy + 1) * chh) {
                    var x = gx * cw
                    while (x < (gx + 1) * cw) { sum += buf.get(y * rs + x * ps).toInt() and 0xff; n++; x += step }
                    y += step
                }
                cells[gy * GX + gx] = if (n > 0) sum.toFloat() / n else 0f
            }
            analyse(cells, now)
        } catch (_: Exception) {
        } finally { img.close() }
    }

    private fun analyse(cells: FloatArray, now: Long) {
        val p = prev
        prev = cells
        prevMean = cells.average().toFloat()
        frames++
        if (p == null || frames <= SETTLE_FRAMES) return
        // ab 2.43 (#21): switching a light on/off changes the whole frame and the exposure needs a few frames to settle.
        // Such frames are no motion; wait [LIGHT_QUIET_MS] until the picture is stable again.
        if (MotionMath.lightJump(cells, p)) lightQuietUntil = now + LIGHT_QUIET_MS
        val (changed, need) = if (now < lightQuietUntil) 0 to 1 else MotionMath.changedCells(cells, p, sensitivity)
        if (changed >= need) {
            lastMotion = now
            if (motion != true) {
                motion = true
                Hardware.notifyChanged()
                main.post { Screen.onMotion() }
            }
        } else if (motion != false && now - lastMotion > HOLD_MS) {
            motion = false
            Hardware.notifyChanged()
        }
    }

    /** Values for „hw“ (device/state). */
    fun state(o: JSONObject) {
        if (!hasCamera) return
        o.put("cam_on", enabled).put("motion_sensitivity", sensitivity)
        if (enabled) {
            o.put("motion", motion ?: JSONObject.NULL)
            o.put("cam_lux", if (lux >= 0) lux.toDouble() else JSONObject.NULL)
            o.put("cam_error", error ?: JSONObject.NULL)
        } else o.put("motion", JSONObject.NULL).put("cam_lux", JSONObject.NULL).put("cam_error", JSONObject.NULL)
    }
}

/** Pure math of [MotionCam] (unit-tested without Android). */
object MotionMath {
    /** EV at mid grey, corrected by the measured mean brightness (0–255, mid grey ≈ 118): lux ≈ 2.5 · 2^EV100 · mean/118. */
    fun luxFrom(ev100: Double, mean: Float): Float {
        val corr = if (mean > 1f) mean / 118f else 1f
        return (2.5 * Math.pow(2.0, ev100) * corr).toFloat().coerceIn(0f, 100_000f).let { Math.round(it * 10) / 10f }
    }

    /**
     * ab 2.43 (#21): whole-frame light change (light switched on/off, exposure jump): mean brightness changes by more than
     * 12 % (at least 8 steps) or more than 60 % of the cells change in the same direction.
     */
    fun lightJump(cells: FloatArray, prev: FloatArray): Boolean {
        val mean = cells.average().toFloat(); val pm = prev.average().toFloat()
        if (Math.abs(mean - pm) > maxOf(8f, 0.12f * maxOf(mean, pm))) return true
        var up = 0; var down = 0
        for (i in cells.indices) { val d = cells[i] - prev[i]; if (d > 6f) up++ else if (d < -6f) down++ }
        return maxOf(up, down) > cells.size * 0.6f
    }

    /**
     * Changed cells after removing the global brightness change, and how many count as motion. Sensitivity 1–100:
     * cell threshold 40 → 6 brightness steps, needed share 12 % → 2 % of the cells.
     */
    fun changedCells(cells: FloatArray, prev: FloatArray, sens: Int): Pair<Int, Int> {
        val s = sens.coerceIn(1, 100)
        val mean = cells.average().toFloat(); val pm = prev.average().toFloat()
        val thr = 40f - (s - 1) * 34f / 99f
        // ab 2.43 (#21): a lamp scales brightness (bright areas gain more than dark ones) → compare relative to the
        // frame mean (gain-normalised, scaled to mid grey) instead of only subtracting the mean.
        val g = if (mean > 4f && pm > 4f) 118f / mean else 0f
        val gp = if (g > 0f) 118f / pm else 0f
        var changed = 0
        for (i in cells.indices) {
            val d = if (g > 0f) cells[i] * g - prev[i] * gp else (cells[i] - mean) - (prev[i] - pm)
            if (Math.abs(d) > thr) changed++
        }
        val need = maxOf(1, Math.round(cells.size * (0.12f - s * 0.001f)))
        return changed to need
    }
}
