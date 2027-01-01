package io.github.chochb.hapanel

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal object WebRtcLibrary {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private const val KEY = "webrtc_enabled"
    /** SDK version → first GitHub release that carries its modules (fallback for builds without an own release). */
    private val FIRST_RELEASE = mapOf("150.7871.10" to "v3.4.11b3")
    @Volatile var loaded = false
        private set
    @Volatile var loading = false
        private set
    @Volatile var lastError = ""
        private set
    // Several cards ask at once when a view opens; after a failed download only an explicit choice retries soon.
    @Volatile private var failedAt = 0L
    /** ab 3.4.12b3: called on the main thread after the switch or the module changed (report + settings page). */
    var onChange: (() -> Unit)? = null

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /**
     * ab 3.4.12b3: WebRTC per display, off by default (integration 3.3.4b3: switch per display). 3.4.11b3 had no switch:
     * displays where a camera already uses WebRTC keep it on.
     */
    fun enabled(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!p.contains(KEY)) {
            val used = p.all.any { (k, v) -> k.startsWith("camera_stream_") && v is String && v != CameraMode.HLS.name }
            p.edit().putBoolean(KEY, used).apply()
            return used
        }
        return p.getBoolean(KEY, false)
    }

    /** Turn WebRTC on (download the module in the background) or off (delete it). Returns whether it changed. */
    fun setEnabled(ctx: Context, on: Boolean): Boolean {
        if (enabled(ctx) == on) return false
        prefs(ctx).edit().putBoolean(KEY, on).apply()
        if (on) prepare(ctx, force = true) {} else delete(ctx)
        changed()
        return true
    }

    /** Delete the downloaded module (frees the storage; a module loaded in this process stays until the app restarts). */
    fun delete(ctx: Context) {
        val app = ctx.applicationContext
        worker.execute {
            runCatching { moduleFile(app).delete() }
            lastError = ""
            changed()
        }
    }

    /** {module: ready|missing|loading|error, size_mb, error} for the integration; want only after a change on the display. */
    fun state(ctx: Context): org.json.JSONObject {
        val f = runCatching { moduleFile(ctx.applicationContext) }.getOrNull()
        val module = when {
            loading -> "loading"
            f?.isFile == true -> "ready"
            lastError.isNotEmpty() -> "error"
            else -> "missing"
        }
        return org.json.JSONObject().put("module", module).put("error", lastError)
            .put("size_mb", if (f?.isFile == true) Math.round(f.length() / 104857.6) / 10.0 else 0.0)
    }

    private fun changed() = main.post { onChange?.invoke() }

    fun prepare(context: Context, force: Boolean = false, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val recent = android.os.SystemClock.elapsedRealtime() - failedAt < 60_000 && failedAt != 0L
            // Never download without consent: the switch decides (HA or the settings page on the display).
            val missing = runCatching { !moduleFile(app).isFile }.getOrDefault(true)
            if (enabled(app) && (!loaded || (force && missing)) && (force || !recent)) {
                loading = true
                changed()
                try {
                    val file = resolve(app)
                    if (!loaded) System.load(file.absolutePath)
                    loaded = true
                    lastError = ""
                } catch (e: Exception) {
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    lastError = if (e is java.io.FileNotFoundException) "Download not found: ${e.message}" else e.message ?: e.javaClass.simpleName
                    android.util.Log.w("WebRTC", "Module unavailable", e)
                } catch (e: LinkageError) {
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    lastError = e.message ?: e.javaClass.simpleName
                    android.util.Log.w("WebRTC", "Cannot link module", e)
                } finally {
                    loading = false
                    changed()
                }
            }
            val ok = loaded && enabled(app)
            main.post { done(ok) }
        }
    }

    private fun moduleFile(app: Context): File {
        val pins = Properties().apply { app.assets.open("webrtc.properties").use { load(it) } }
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val abi = abis.first { pins.containsKey(it) }
        return File(app.noBackupFilesDir, "webrtc-${pins.getProperty("version")}-$abi.so")
    }

    private fun resolve(app: Context): File {
        val pins = Properties().apply { app.assets.open("webrtc.properties").use { load(it) } }
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val abi = abis.first { pins.containsKey(it) }
        val file = moduleFile(app)
        val name = file.name
        // The module is identical for every app version with the same SDK pin. Try the own release first, then the
        // latest stable release, so alphas and local builds without an own GitHub release still find it.
        val base = "https://github.com/chochb/HA-Panel/releases"
        // ab 3.4.12b3: as long as the latest stable release has no module (alphas, first betas), also try the release
        // that first shipped this SDK pin; the SHA-256 pin decides, not the URL
        val first = FIRST_RELEASE[pins.getProperty("version")]
        val urls = listOfNotNull("$base/download/v${BuildConfig.VERSION_NAME}/$name", "$base/latest/download/$name",
            first?.let { "$base/download/$it/$name" }).distinct()
        var error: Exception? = null
        for (url in urls) {
            try {
                return verified(file, pins.getProperty(abi)) {
                    val connection = URL(url).openConnection() as HttpsURLConnection
                    connection.connectTimeout = 10000
                    connection.readTimeout = 15000
                    connection.inputStream
                }
            } catch (e: java.io.IOException) {
                error = e
            } catch (e: IllegalStateException) {
                error = e
            }
        }
        throw checkNotNull(error)
    }

    internal fun verified(file: File, expected: String, download: () -> InputStream): File {
        fun valid(candidate: File): Boolean {
            val hash = MessageDigest.getInstance("SHA-256")
            candidate.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
            }
            return hash.digest().joinToString("") { "%02x".format(it) } == expected
        }
        if (file.isFile && valid(file)) return file
        val temp = File.createTempFile("rtc", ".part", file.parentFile)
        try {
            download().use { input ->
                temp.outputStream().use { out ->
                    check(temp.setReadOnly())
                    val buffer = ByteArray(65536)
                    var size = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= 64L * 1024 * 1024)
                        out.write(buffer, 0, count)
                    }
                }
            }
            check(valid(temp)) { "WebRTC checksum mismatch" }
            check(temp.renameTo(file))
            return file
        } finally {
            temp.delete()
        }
    }
}
