package io.github.chochb.hapanel

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Einfaches Ereignis-Log in files/hapanel.log (max. ~256 KB, aeltere Haelfte wird verworfen).
 *
 * Ab 3.1b7 (Debug-Strategie Stufe 2): Stufe „ausführlich“. Schaltet der Nutzer an der Integration
 * „Debug-Protokollierung aktivieren“ ein, schickt die Integration `set_debug`. Dann
 * - schreibt [debug] zusätzliche Zeilen (Sensor-Rohwerte, Helligkeit, fremde Helligkeitsänderungen),
 * - gehen alle Zeilen anonymisiert ([Redact]) gebündelt alle 2 s an die Integration ([sink]), die sie ins HA-Log schreibt.
 * Endet spätestens nach [MAX_VERBOSE_MS], falls die Integration das Ausschalten nicht mehr schickt.
 */
object AppLog {
    const val MAX_VERBOSE_MS = 24 * 3600_000L
    private const val FLUSH_MS = 2_000L
    private const val MAX_PENDING = 500

    private var file: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY)
    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayList<String>()
    @Volatile private var verboseUntil = 0L
    /** Empfänger der Zeilen im Modus „ausführlich“ (MainActivity: WS hapanel/device/log); false = nicht verbunden. */
    @Volatile var sink: ((List<String>) -> Boolean)? = null
    var onVerbose: ((Boolean) -> Unit)? = null

    val verbose: Boolean get() = verboseUntil > SystemClock.elapsedRealtime()

    fun init(ctx: Context) { file = File(ctx.filesDir, "hapanel.log") }

    fun setVerbose(on: Boolean) {
        val was = verbose
        verboseUntil = if (on) SystemClock.elapsedRealtime() + MAX_VERBOSE_MS else 0L
        if (was != on) {
            add("Protokoll: ${if (on) "ausführlich" else "normal"}")
            onVerbose?.invoke(on)
        }
        if (!on) synchronized(pending) { pending.clear() }
    }

    @Synchronized
    fun add(msg: String) {
        Log.i("HaPanelLog", msg)
        val line = "${fmt.format(Date())}  $msg"
        val f = file
        if (f != null) try {
            if (f.length() > 256 * 1024) {
                val keep = f.readLines().let { it.takeLast(it.size / 2) }
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            f.appendText("$line\n")
        } catch (e: Exception) { Log.w(HaClient.TAG, "Log nicht schreibbar", e) }
        if (verbose) queue(line)
    }

    /** Nur im Modus „ausführlich“ (Sensor-Rohwerte, Helligkeit …). */
    fun debug(msg: String) { if (verbose) add("· $msg") }

    private fun queue(line: String) {
        synchronized(pending) {
            pending.add(Redact.text(line))
            while (pending.size > MAX_PENDING) pending.removeAt(0)
            if (pending.size == 1) main.postDelayed(::flush, FLUSH_MS)
        }
    }

    private fun flush() {
        val s = sink ?: return
        val batch = synchronized(pending) { ArrayList(pending).also { pending.clear() } }
        if (batch.isEmpty()) return
        if (!s(batch)) synchronized(pending) { pending.addAll(0, batch) }  // später erneut (nach dem Verbinden)
    }

    /** Nach dem Verbinden: Vorgehaltenes senden. */
    fun resend() { main.post(::flush) }

    fun tail(n: Int): String = try { file?.readLines()?.takeLast(n)?.joinToString("\n") ?: "" } catch (e: Exception) { "" }
}
