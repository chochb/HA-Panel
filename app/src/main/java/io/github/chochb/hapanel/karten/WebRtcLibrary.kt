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
    @Volatile var loaded = false
        private set
    // Several cards ask at once when a view opens; after a failed download only an explicit choice retries soon.
    @Volatile private var failedAt = 0L

    fun prepare(context: Context, force: Boolean = false, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val recent = android.os.SystemClock.elapsedRealtime() - failedAt < 60_000 && failedAt != 0L
            if (!loaded && (force || !recent)) {
                try {
                    System.load(resolve(app).absolutePath)
                    loaded = true
                } catch (e: Exception) {
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    android.util.Log.w("WebRTC", "Module unavailable", e)
                } catch (e: LinkageError) {
                    failedAt = android.os.SystemClock.elapsedRealtime()
                    android.util.Log.w("WebRTC", "Cannot link module", e)
                }
            }
            Handler(Looper.getMainLooper()).post { done(loaded) }
        }
    }

    private fun resolve(app: Context): File {
        val pins = Properties().apply { app.assets.open("webrtc.properties").use { load(it) } }
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val abi = abis.first { pins.containsKey(it) }
        val name = "webrtc-${pins.getProperty("version")}-$abi.so"
        val file = File(app.noBackupFilesDir, name)
        // The module is identical for every app version with the same SDK pin. Try the own release first, then the
        // latest stable release, so alphas and local builds without an own GitHub release still find it.
        val base = "https://github.com/chochb/HA-Panel/releases"
        val urls = listOf("$base/download/v${BuildConfig.VERSION_NAME}/$name", "$base/latest/download/$name")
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
