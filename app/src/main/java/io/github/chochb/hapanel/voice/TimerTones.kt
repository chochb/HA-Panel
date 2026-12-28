package io.github.chochb.hapanel

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * ab 3.4.7rc1: Klingeltöne und Klingeldauer am Timer-Ende (Integration ab 3.2.8rc2).
 *
 * - Dateitöne (res/raw/timer_*.ogg, Herkunft/Lizenz assets/sounds/LICENSES.md): Android-Weckertöne (Apache 2.0) und der
 *   Timer-Ton des Voice PE (CC BY 4.0). Die Integration spielt dieselben Töne auf dem Lautsprecher.
 * - „custom“: eigene Tondatei aus HA (data.sound_url, /local/… oder /media/…).
 * - Klingeldauer data.sound_ring_s (Sekunden); ohne sie wie bisher sound_repeat im 3-s-Takt.
 *
 * Solange ein Timer klingelt, hört der Sprachassistent zusätzlich auf „Stopp“ (Voice.stopWanted) – ein Treffer oder das
 * Aktivwort beendet das Klingeln überall (Notifications.stopTimerRinging).
 */
object TimerTones {
    val FILES: Map<String, Int> = mapOf(
        "oxygen" to R.raw.timer_oxygen, "osmium" to R.raw.timer_osmium, "cesium" to R.raw.timer_cesium,
        "timing" to R.raw.timer_timing, "scandium" to R.raw.timer_scandium, "departure" to R.raw.timer_departure,
        "helium" to R.raw.timer_helium, "carbon" to R.raw.timer_carbon, "platinum" to R.raw.timer_platinum,
        "argon" to R.raw.timer_argon, "voice_pe" to R.raw.timer_voice_pe,
    )
    /** Klingeldauer in s (wie timer_sounds.RINGS der Integration), null = 3× kurz. */
    val RINGS: Map<String, Int?> = mapOf("short" to null, "30s" to 30, "1m" to 60, "2m" to 120, "5m" to 300, "until_confirmed" to 600)
    const val GAP_MS = 1000L

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var gen = 0

    fun isFile(name: String) = name in FILES || name == "custom"

    fun ringSeconds(ring: String): Int? = RINGS[ring]

    /** Ton-Schlüssel einer Ablaufmeldung (wie timer_sounds.display_data der Integration). */
    fun soundData(sound: String, ring: String, url: String, into: org.json.JSONObject): org.json.JSONObject {
        val secs = ringSeconds(ring)
        into.put("sound", when (sound) { "off" -> false; "default", "" -> true; else -> sound })
            .put("sound_repeat", if (secs == null) 3 else (secs / 3).coerceIn(1, 200))
        if (secs != null) into.put("sound_ring_s", secs)
        if (sound == "custom") { if (url.isNotEmpty()) into.put("sound_url", url) else into.put("sound", true) }
        return into
    }

    /**
     * Dateiton einmal spielen; [done] kommt nach dem Ende (auch bei Fehler, dann sofort). Ein neuer Ton beendet den alten.
     * [url] nur für „custom“ (relativ zu HA).
     */
    fun play(ctx: Context, name: String, url: String = "", done: (() -> Unit)? = null) {
        stop()
        val g = ++gen
        var finished = false
        val finish = { if (g == gen && !finished) { finished = true; player?.let { p -> runCatching { p.release() } }; player = null; done?.invoke() } }
        runCatching {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val p = MediaPlayer()
            p.setAudioAttributes(attrs)
            if (name == "custom") {
                if (url.isEmpty()) error("keine Adresse")
                p.setDataSource(if (url.startsWith("http")) url else Images.baseUrl.trimEnd('/') + "/" + url.trimStart('/'))
            } else {
                val res = FILES[name] ?: error("unbekannt")
                ctx.resources.openRawResourceFd(res).use { fd -> p.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            }
            p.setOnCompletionListener { main.post { finish() } }
            p.setOnErrorListener { _, what, _ -> AppLog.add("Timer-Ton $name nicht abspielbar ($what)"); main.post { finish() }; true }
            p.setOnPreparedListener {
                if (g == gen) {
                    it.start()
                    // Wächter: manche Geräte/Emulatoren melden das Ende nie – nach Dauer + 1,5 s trotzdem weiter
                    val ms = runCatching { it.duration }.getOrDefault(-1)
                    main.postDelayed({ finish() }, (if (ms > 0) ms.toLong() else 10_000L) + 1_500L)
                }
            }
            player = p
            p.prepareAsync()
            AppLog.add("Mitteilung: Ton $name")
        }.onFailure { AppLog.add("Timer-Ton $name nicht abspielbar: ${it.message}"); main.post { finish() } }
    }

    fun stop() {
        gen++
        player?.let { p -> runCatching { if (p.isPlaying) p.stop() }; runCatching { p.release() } }
        player = null
    }

    /**
     * Klingeln für eine Mitteilung: Ton, Pause 1 s, wieder – bis [seconds] vorbei sind (oder [times]-mal), solange [still]
     * wahr ist (Mitteilung da, nicht stumm). [playOther] spielt Nicht-Dateitöne (System, Wecker, App-Töne) im 3-s-Takt.
     */
    fun ring(ctx: Context, name: String, url: String, seconds: Int?, times: Int, still: () -> Boolean, playOther: () -> Unit,
             ended: () -> Unit) {
        val until = seconds?.let { SystemClock.elapsedRealtime() + it * 1000L }
        var count = 0
        fun more(): Boolean = still() && (if (until != null) SystemClock.elapsedRealtime() < until else count < times)
        fun step() {
            if (!more()) { ended(); return }
            count++
            if (isFile(name)) play(ctx, name, url) { main.postDelayed({ step() }, GAP_MS) }
            else { playOther(); main.postDelayed({ step() }, 3000L) }
        }
        step()
    }
}
