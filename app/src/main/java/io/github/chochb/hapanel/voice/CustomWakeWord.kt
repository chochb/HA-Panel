package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

// Eigenes Aktivwort (ab 3.3.9b3, Int#59): microWakeWord-v2-Modell per Manifest-URL wie bei ESPHome (JSON + .tflite
// daneben). Die Integration schickt custom_url in voice_config; die App lädt Manifest und Modell einmal, prüft das Modell
// (Eingabe [1, n, 40] int8, Schritt 10 ms) und legt beides unter files/wakewords/ ab. Ergebnis {url, ok, name, error}
// geht per device/state „voice_custom“ an die Integration (Name in der Auswahl, Reparatur bei Fehler). Lädt es nicht,
// hört Voice auf das eingebaute Wort (Wort 1) bzw. nur auf Wort 1 (Wort 2).
object CustomWakeWord {
    const val ID = "custom"
    private const val MAX_JSON = 64 * 1024
    private const val MAX_MODEL = 4 * 1024 * 1024

    data class Status(val url: String, val ok: Boolean, val name: String, val error: String)

    @Volatile var status: Status? = null; private set
    /** Hauptthread: neuer Stand (auch unverändert nach erneutem voice_config) – VoiceUi meldet ihn an die Integration. */
    var onStatus: ((Status) -> Unit)? = null

    @Volatile private var loading: String? = null
    @Volatile private var lastTry = 0L
    private const val RETRY_MS = 60_000L
    private val main = Handler(Looper.getMainLooper())
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "wakewords").apply { mkdirs() }
    fun manifestFile(ctx: Context) = File(dir(ctx), "custom.json")
    fun modelFile(ctx: Context) = File(dir(ctx), "custom.tflite")
    private fun urlFile(ctx: Context) = File(dir(ctx), "custom.url")

    /** Gespeicherten Stand lesen (ohne Netz), z. B. nach App-Start. */
    fun init(ctx: Context) {
        if (status != null) return
        val url = runCatching { urlFile(ctx).readText() }.getOrNull() ?: return
        val j = manifest(ctx) ?: return
        if (modelFile(ctx).exists()) status = Status(url, true, j.optString("wake_word").ifEmpty { "Custom" }, "")
    }

    /** Manifest des geladenen Modells, nur wenn es zur gewünschten URL passt und geprüft wurde. */
    fun manifest(ctx: Context, url: String? = null): JSONObject? {
        val st = status
        if (url != null && (st == null || !st.ok || st.url != url)) return null
        return runCatching { JSONObject(manifestFile(ctx).readText()) }.getOrNull()
            ?.takeIf { modelFile(ctx).exists() }
    }

    fun ready(ctx: Context, url: String): Boolean = url.isNotEmpty() && manifest(ctx, url) != null

    /**
     * Modell für [url] bereitstellen. Schon da: Stand gleich melden. Sonst im Hintergrund laden, danach [loaded]
     * (Hintergrundthread) und Stand melden. Leere URL: nichts zu tun.
     */
    fun ensure(ctx: Context, url: String, loaded: () -> Unit) {
        if (url.isEmpty()) return
        init(ctx)
        // relative Adresse erst mit bekannter HA-Adresse (voice_config nach dem Verbinden lädt dann)
        if (!url.startsWith("http") && Images.baseUrl.isEmpty() && !ready(ctx, url)) return
        if (ready(ctx, url)) { status?.let { st -> main.post { onStatus?.invoke(st) } }; return }
        if (loading == url) return
        // gescheitert: dieselbe Adresse erst nach 1 min wieder versuchen (voice_config kommt bei jedem Verbinden)
        val st0 = status
        if (st0 != null && !st0.ok && st0.url == url && SystemClock.elapsedRealtime() - lastTry < RETRY_MS) {
            main.post { onStatus?.invoke(st0) }; return
        }
        lastTry = SystemClock.elapsedRealtime()
        loading = url
        Thread({
            val st = try {
                Status(url, true, download(ctx, url, "custom"), "")
            } catch (e: Exception) {
                Status(url, false, "", (e.message ?: e.javaClass.simpleName).take(300))
            }
            status = st
            loading = null
            AppLog.add(if (st.ok) "Eigenes Aktivwort: ${st.name} geladen ($url)" else "Eigenes Aktivwort: $url lädt nicht – ${st.error}")
            loaded()
            main.post { onStatus?.invoke(st) }
        }, "hapanel-wakeword").also { it.isDaemon = true }.start()
    }

    private fun get(url: String, max: Int): ByteArray {
        val req = Request.Builder().url(url).apply {
            // eigene HA-Adresse: mit Zugangstoken (für /local unnötig, schadet aber nicht)
            val base = Images.baseUrl
            if (base.isNotEmpty() && url.startsWith(base.trimEnd('/') + "/") && Images.token.isNotEmpty())
                header("Authorization", "Bearer ${Images.token}")
        }.build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code} ($url)")
            val body = r.body ?: throw IllegalStateException("empty response ($url)")
            if (body.contentLength() > max) throw IllegalStateException("file too large ($url)")
            val bytes = body.byteStream().use { s -> s.readNBytesCompat(max + 1) }
            if (bytes.size > max) throw IllegalStateException("file too large ($url)")
            return bytes
        }
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Manifest + Modell holen, prüfen, als [name].json/.tflite ablegen; liefert den Namen des Worts. [sha256]: Prüfsumme des Modells (ESPHome). */
    private fun download(ctx: Context, url: String, name: String, sha256: String = ""): String {
        val full = if (url.startsWith("http")) url else {
            if (Images.baseUrl.isEmpty()) throw IllegalStateException("not connected to Home Assistant")
            Images.baseUrl.trimEnd('/') + "/" + url.trimStart('/')
        }
        val base = full.toHttpUrlOrNull() ?: throw IllegalArgumentException("invalid URL")
        val j = try { JSONObject(String(get(full, MAX_JSON), Charsets.UTF_8)) } catch (e: org.json.JSONException) {
            throw IllegalArgumentException("manifest is not valid JSON")
        }
        val m = checkManifest(j)
        val modelName = j.optString("model")
        val modelUrl = base.resolve(modelName)?.toString() ?: throw IllegalArgumentException("invalid model address \"$modelName\"")
        val bytes = get(modelUrl, MAX_MODEL)
        if (sha256.isNotEmpty() && sha256(bytes) != sha256) throw IllegalArgumentException("model checksum does not match")
        val d = dir(ctx)
        val tmpModel = File(d, "$name.tflite.part")
        tmpModel.writeBytes(bytes)
        try {
            WakeWord.check(tmpModel)
        } catch (e: Exception) {
            tmpModel.delete()
            throw IllegalArgumentException("model not usable: ${e.message ?: e.javaClass.simpleName}")
        }
        j.put("model", "$name.tflite")
        j.put("micro", m)
        if (sha256.isNotEmpty()) j.put("sha256", sha256)
        val tmpJson = File(d, "$name.json.part")
        tmpJson.writeText(j.toString())
        if (!tmpModel.renameTo(File(d, "$name.tflite")) || !tmpJson.renameTo(File(d, "$name.json"))) throw IllegalStateException("cannot save model")
        if (name == "custom") urlFile(ctx).writeText(url)
        return j.optString("wake_word").trim().ifEmpty { "Custom" }.take(60)
    }

    // ---- ab 3.4.2b2: eigene Wörter aus HA über ESPHome (/config/custom_wake_words), je Kennung eigene Dateien ----

    private val extLoading = java.util.Collections.synchronizedSet(HashSet<String>())
    private val extFailed = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun extName(id: String) = "x_" + id.removePrefix(EspVoice.EXT).replace(Regex("[^A-Za-z0-9_-]"), "_").take(60)
    fun extModel(ctx: Context, id: String) = File(dir(ctx), extName(id) + ".tflite")

    /** Manifest eines eigenen ESPHome-Worts, nur wenn geladen und (falls HA sie kennt) mit passender Prüfsumme. */
    fun extManifest(ctx: Context, id: String): JSONObject? {
        val j = runCatching { JSONObject(File(dir(ctx), extName(id) + ".json").readText()) }.getOrNull() ?: return null
        if (!extModel(ctx, id).exists()) return null
        val want = EspVoice.externals[id.removePrefix(EspVoice.EXT)]?.hash ?: ""
        return j.takeIf { want.isEmpty() || it.optString("sha256") == want }
    }

    fun extReady(ctx: Context, id: String) = extManifest(ctx, id) != null

    /** Eigenes Wort aus HA laden (Hintergrund), falls noch nicht da oder geändert; danach [loaded] (Hintergrundthread). */
    fun ensureExternal(ctx: Context, e: EspVoice.External, loaded: () -> Unit) {
        val id = EspVoice.EXT + e.id
        if (extReady(ctx, id) || e.url.isEmpty() || !extLoading.add(id)) return
        val failed = extFailed[id]
        if (failed != null && SystemClock.elapsedRealtime() - failed < RETRY_MS) { extLoading.remove(id); return }
        Thread({
            try {
                val name = download(ctx, e.url, extName(id), e.hash)
                extFailed.remove(id)
                AppLog.add("Aktivwort aus HA: $name geladen")
                loaded()
            } catch (x: Exception) {
                extFailed[id] = SystemClock.elapsedRealtime()
                AppLog.add("Aktivwort aus HA: ${e.name} lädt nicht – ${x.message ?: x.javaClass.simpleName}")
            } finally { extLoading.remove(id) }
        }, "hapanel-wakeword").also { it.isDaemon = true }.start()
    }

    internal fun sha256(b: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Manifest wie ESPHome micro_wake_word v2 prüfen; liefert den Abschnitt „micro“. */
    internal fun checkManifest(j: JSONObject): JSONObject {
        if (j.optString("type") != "micro") throw IllegalArgumentException("manifest type is not \"micro\" (microWakeWord)")
        if (j.optInt("version", 1) != 2) throw IllegalArgumentException("only microWakeWord v2 models are supported (version ${j.opt("version")})")
        if (j.optString("model").isEmpty()) throw IllegalArgumentException("manifest has no \"model\"")
        val m = j.optJSONObject("micro") ?: throw IllegalArgumentException("manifest has no \"micro\" section")
        val step = m.optInt("feature_step_size", 10)
        if (step != 10) throw IllegalArgumentException("feature_step_size $step is not supported (10 ms)")
        val cut = m.optDouble("probability_cutoff", 0.97)
        if (cut.isNaN() || cut <= 0.0 || cut >= 1.0) throw IllegalArgumentException("probability_cutoff $cut out of range")
        return m
    }
}
