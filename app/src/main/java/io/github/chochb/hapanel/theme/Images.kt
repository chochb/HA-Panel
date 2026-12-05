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
    /**
     * ab 2.30b1: Zugangstoken je Anfrage frisch (Refresh-Token: HA-Zugangstoken gelten 30 min). Bis 2.29 kam das Token nur
     * beim Verbinden der WebSocket – blieb sie länger offen, lehnte HA Bilder mit 401 ab (Pixabay-Schoner schwarz, 05.12.2026).
     * Läuft im okhttp-Thread (tokenSource darf blockieren); bei 401 einmal mit erzwungen neuem Token wiederholen.
     */
    private object StaticArtwork
    private var http = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val original = chain.request()
            val r = if (original.tag(StaticArtwork::class.java) == null) original.newBuilder().cacheControl(okhttp3.CacheControl.FORCE_NETWORK).build() else original
            try { chain.proceed(r) } catch (e: IOException) {
                if (r.tag(StaticArtwork::class.java) == null) throw e
                // Configured artwork remains available during HA/network outages.
                chain.proceed(r.newBuilder().cacheControl(okhttp3.CacheControl.FORCE_CACHE).build())
            }
        }
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (chain.request().tag(StaticArtwork::class.java) != null && response.isSuccessful)
                response.newBuilder().header("Cache-Control", "private, max-age=3600").build()
            else response.newBuilder().header("Cache-Control", "no-store").build()
        }
        .addInterceptor { chain ->
            val r = chain.request()
            val src = tokenSource
            if (src == null || r.header("Authorization") == null) return@addInterceptor chain.proceed(r)
            val t = try { src(false) } catch (_: Exception) { null }
            if (!t.isNullOrEmpty()) token = t
            chain.proceed(if (t.isNullOrEmpty()) r else r.newBuilder().header("Authorization", "Bearer $t").build())
        }
        .authenticator { _, resp ->
            val src = tokenSource
            if (src == null || resp.priorResponse != null || resp.request.header("Authorization") == null) return@authenticator null
            val t = try { src(true) } catch (_: Exception) { null }
            if (t.isNullOrEmpty() || resp.request.header("Authorization") == "Bearer $t") return@authenticator null
            token = t
            resp.request.newBuilder().header("Authorization", "Bearer $t").build()
        }
        .build()
    /** Bounded private cache for configured artwork only; no media streams or camera frames. */
    fun init(context: android.content.Context) {
        if (http.cache == null) http = http.newBuilder()
            .cache(okhttp3.Cache(java.io.File(context.cacheDir, "artwork"), 24L * 1024 * 1024)).build()
    }
    private val main = Handler(Looper.getMainLooper())
    // ab 2.13 (HP-096): Größe nach Heap (1/10, 8–20 MB) statt fest 8 MB, damit vorgeladene Bilder (Medien, Bild-Entitäten)
    // nicht gleich wieder verdrängt werden
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).coerceIn(8L shl 20, 20L shl 20).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: Bitmap, newValue: Bitmap?) { if (newValue == null) sizes.remove(key) }
    }
    /** Angefragte Größe je Eintrag: ein kleiner dekodiertes Bild reicht für eine größere Anzeige nicht. */
    private val sizes = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Laufende Downloads je Adresse (Hauptthread): Anzeige und Vorladen teilen sich eine Anfrage. */
    private val inflight = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    /** ab 2.06 (HP-049): bei Speichermangel leeren. */
    fun trim() = cache.evictAll()

    /** Bild im Speicher, das für sizePx groß genug ist (oder nicht verkleinert wurde). */
    private fun cached(full: String, sizePx: Int): Bitmap? {
        val b = cache.get(full) ?: return null
        val req = sizes[full] ?: 0
        return if (req >= sizePx * 3 / 4 || maxOf(b.width, b.height) < req) b else null
    }

    fun isCached(url: String?, sizePx: Int): Boolean = !url.isNullOrEmpty() && url != "null" && cached(key(abs(url)), sizePx) != null

    /**
     * Speicherschlüssel: Mediaplayer-Cover (/api/media_player_proxy/…?token=…&cache=…) ohne den Zugriffstoken – HA
     * erneuert ihn alle 5 min, das Bild bleibt gleich (cache = Prüfsumme). Bis 2.11 lud jede Karte es dann neu.
     */
    internal fun key(full: String): String = ImagePreload.cacheKey(full)

    /**
     * ab 2.13 (HP-096): Bild nur in den Speicher laden (Medien-Cover, Bild-Entitäten, Bildkarten), damit es beim
     * Seitenwechsel, im Detail-Dialog oder nach Titelwechsel sofort da ist. Hauptthread.
     */
    fun prefetch(url: String?, sizePx: Int) {
        if (url.isNullOrEmpty() || url == "null") return
        val full = abs(url)
        if (!valid(full) || cached(key(full), sizePx) != null || inflight.containsKey(key(full))) return
        download(url, full, sizePx) { }
    }

    /** Download mit Zusammenlegung gleicher Adressen; Rückruf im Hauptthread (null = fehlgeschlagen). */
    private fun download(url: String, full: String, sizePx: Int, useCache: Boolean = true, cb: (Bitmap?) -> Unit) {
        val k = key(full)
        inflight[k]?.let { if (useCache) { it += cb; return } }
        val req = try {
            Request.Builder().url(full).apply {
                if (useCache && Luxe.isArtwork(url)) tag(StaticArtwork::class.java, StaticArtwork)
                if (ownHost(full) && !url.contains("token=") && !url.contains("authSig=")) header("Authorization", "Bearer $token") }.build()
        } catch (e: IllegalArgumentException) {
            Log.w(HaClient.TAG, "Bildadresse ungültig: $url"); cb(null); return
        }
        val waiters = mutableListOf(cb)
        if (useCache) inflight[k] = waiters
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.w(HaClient.TAG, "Bild nicht ladbar: ${e.message}")
                main.post { if (useCache) inflight.remove(k); waiters.forEach { it(null) } }
            }
            override fun onResponse(call: Call, response: Response) {
                val bytes = try { response.use { if (it.isSuccessful) it.body.bytes() else null } } catch (e: Exception) { null }
                val bmp = bytes?.let { decode(it, sizePx) }
                main.post {
                    if (useCache) inflight.remove(k)
                    if (bmp != null && useCache) { sizes[k] = sizePx; cache.put(k, bmp) }
                    waiters.forEach { it(bmp) }
                }
            }
        })
    }
    /** ab 2.29b2: HA-Token nur an HA selbst (fremde Server wie GitHub antworten mit Token 404). */
    private fun ownHost(full: String): Boolean {
        val h = full.toHttpUrlOrNull() ?: return false
        val b = baseUrl.toHttpUrlOrNull() ?: return !full.startsWith("http")
        return h.scheme == b.scheme && h.host == b.host && h.port == b.port
    }

    var baseUrl = ""
    @Volatile var token = ""
    /** ab 2.30b1: Quelle für frische Zugangstoken (force = neu holen); blockiert, nur im Hintergrund aufrufen. */
    @Volatile var tokenSource: ((Boolean) -> String?)? = null

    fun abs(url: String): String = if (url.startsWith("http")) url else baseUrl.trimEnd('/') + url

    /** Gültige http(s)-Adresse? Relative Adresse vor dem Verbinden (baseUrl leer) ist es nicht – okhttp würfe sonst
     *  IllegalArgumentException (Absturz beim Kaltstart mit Theme-Hintergrund „/local/…“, 22.11.2026). */
    fun valid(full: String): Boolean = full.toHttpUrlOrNull() != null

    fun load(url: String?, into: ImageView, sizePx: Int, useCache: Boolean = true, onDone: ((Boolean) -> Unit)? = null) {
        // "null": JSONObject.optString liefert für JSON-null den Text "null" (Absturz „Invalid URL port: 8123null“, 21.11.2026)
        if (url.isNullOrEmpty() || url == "null") { into.setImageDrawable(null); into.tag = null; onDone?.invoke(false); return }
        val full = abs(url)
        val k = key(full)
        if (into.tag == k && into.drawable != null) { onDone?.invoke(true); return }
        into.tag = k
        if (useCache) cached(k, sizePx)?.let { into.setImageBitmap(it); onDone?.invoke(true); return }
        download(url, full, sizePx, useCache) { bmp ->
            if (into.tag == k) {
                if (bmp != null) into.setImageBitmap(bmp)
                onDone?.invoke(bmp != null)
            }
        }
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
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        return rotated(bmp, exifOrientation(b))
    }

    /** ab 2.30b7 (GitHub #9): EXIF-Ausrichtung (nur JPEG), z. B. Hochkantfotos vom Handy; 1 = normal. */
    private fun exifOrientation(b: ByteArray): Int {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return 1
        return try {
            android.media.ExifInterface(java.io.ByteArrayInputStream(b))
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) { 1 }
    }

    /** Bild nach EXIF-Ausrichtung drehen/spiegeln (2–8); sonst unverändert. */
    private fun rotated(bmp: Bitmap, orientation: Int): Bitmap {
        val m = exifMatrix(orientation) ?: return bmp
        return try {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { if (it !== bmp) bmp.recycle() }
        } catch (_: OutOfMemoryError) { bmp }
    }

    internal fun exifMatrix(orientation: Int): android.graphics.Matrix? {
        val m = android.graphics.Matrix()
        when (orientation) {
            2 -> m.setScale(-1f, 1f)
            3 -> m.setRotate(180f)
            4 -> m.setScale(1f, -1f)
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            8 -> m.setRotate(-90f)
            else -> return null
        }
        return m
    }
}
