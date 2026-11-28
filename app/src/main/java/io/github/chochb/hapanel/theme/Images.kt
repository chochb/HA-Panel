package io.github.chochb.hapanel

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.widget.ImageView
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** Laedt Bilder aus HA (relative URLs, optional mit Bearer-Token), verkleinert, mit kleinem Cache. */
object Images {
    private val http = OkHttpClient()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** ab 2.06 (HP-049): bei Speichermangel leeren. */
    fun trim() = cache.evictAll()
    var baseUrl = ""
    var token = ""

    fun abs(url: String): String = if (url.startsWith("http")) url else baseUrl.trimEnd('/') + url

    /** Gültige http(s)-Adresse? Relative Adresse vor dem Verbinden (baseUrl leer) ist es nicht – okhttp würfe sonst
     *  IllegalArgumentException (Absturz beim Kaltstart mit Theme-Hintergrund „/local/…“, 22.11.2026). */
    fun valid(full: String): Boolean = full.toHttpUrlOrNull() != null

    fun load(url: String?, into: ImageView, sizePx: Int, useCache: Boolean = true, onDone: ((Boolean) -> Unit)? = null) {
        // "null": JSONObject.optString liefert für JSON-null den Text "null" (Absturz „Invalid URL port: 8123null“, 21.11.2026)
        if (url.isNullOrEmpty() || url == "null") { into.setImageDrawable(null); into.tag = null; onDone?.invoke(false); return }
        val full = abs(url)
        if (into.tag == full && into.drawable != null) { onDone?.invoke(true); return }
        into.tag = full
        if (useCache) cache.get(full)?.let { into.setImageBitmap(it); onDone?.invoke(true); return }
        val req = try {
            Request.Builder().url(full).apply { if (!url.contains("token=") && !url.contains("authSig=")) header("Authorization", "Bearer $token") }.build()
        } catch (e: IllegalArgumentException) {
            Log.w(HaClient.TAG, "Bildadresse ungültig: $url"); into.tag = null; onDone?.invoke(false); return
        }
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(HaClient.TAG, "Bild nicht ladbar: ${e.message}")
                main.post { if (into.tag == full) onDone?.invoke(false) }
            }
            override fun onResponse(call: Call, response: Response) {
                val bytes = response.use { if (it.isSuccessful) it.body.bytes() else null }
                val bmp = bytes?.let { decode(it, sizePx) }
                main.post {
                    if (bmp != null && useCache) cache.put(full, bmp)
                    if (into.tag == full) {
                        if (bmp != null) into.setImageBitmap(bmp)
                        onDone?.invoke(bmp != null)
                    }
                }
            }
        })
    }

    /** Rohdaten laden (Hintergrundthread, Rückruf ebenda); HA-Adressen mit Token. */
    fun fetch(url: String, cb: (ByteArray?) -> Unit) {
        val full = abs(url)
        if (!valid(full)) { cb(null); return }
        val req = Request.Builder().url(full).apply { if (full.startsWith(baseUrl) && baseUrl.isNotEmpty()) header("Authorization", "Bearer $token") }.build()
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { cb(null) }
            override fun onResponse(call: Call, response: Response) {
                val bytes = try { response.use { if (it.isSuccessful) it.body.bytes() else null } } catch (e: Exception) { null }
                cb(bytes)
            }
        })
    }

    private fun decode(b: ByteArray, size: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= size && o.outHeight / (s * 2) >= size) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
    }
}
