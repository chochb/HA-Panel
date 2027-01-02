package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ab 3.4.13b3: Mitschnitt des Hauptthreads, auch im Release und ohne Root (Android 8.1, X2). Misst `seconds` lang:
 *  - cpu: CPU-Zeit je Thread der App (/proc/self/task, ms) und gezeichnete Bilder
 *  - msg: Dauer je Aufgabe der Hauptschleife (Handler + Callback-Klasse; Summe/Anzahl/max ms, Looper-Printer)
 *  - top/app: Stichproben des Hauptthread-Stacks alle 10 ms (je nach Gerät real weniger, samples zählt mit) (oberster Rahmen bzw. oberster App-Rahmen + Aufrufer)
 *
 * Teil der Debug-Strategie: ist an der Integration „Debug-Protokollierung“ an ([AppLog.verbose]), läuft alle
 * [AUTO_EVERY_MS] ein Mitschnitt von [AUTO_SECONDS] s; die Kurzfassung geht ins HA-Log, der letzte vollständige
 * Mitschnitt in den Diagnose-Download ([DiagReport], Schlüssel main_probe). Sonst nur per adb (--ei main_probe N).
 * Kostet selbst etwas CPU (Sampler-Thread, Printer), Zahlen daher relativ lesen.
 */
object MainProbe {
    const val TAG = "HaPanelMain"
    private const val AUTO_SECONDS = 60
    private const val AUTO_EVERY_MS = 10 * 60_000L
    private const val AUTO_FIRST_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    @Volatile private var last: JSONObject? = null
    /** Fensterwurzel zum Zählen gezeichneter Bilder (MainActivity setzt sie). */
    @Volatile var root: java.lang.ref.WeakReference<View>? = null

    /** Letzter vollständiger Mitschnitt (für den Diagnose-Download) oder ein Hinweis, dass es keinen gibt. */
    fun json(): JSONObject = last ?: JSONObject().put("none", "Debug-Protokollierung einschalten oder adb --ei main_probe N")

    /** Debug-Stufe an/aus ([AppLog.onVerbose]). Nur auf dem Hauptthread aufrufen. */
    fun onVerbose(on: Boolean) {
        main.removeCallbacks(auto)
        if (on) main.postDelayed(auto, AUTO_FIRST_MS)
    }

    private val auto: Runnable = Runnable {
        if (!AppLog.verbose) return@Runnable
        run(AUTO_SECONDS, 12) { lines ->
            AppLog.debug("Hauptthread ${AUTO_SECONDS}s: " + lines.first())
            lines.drop(1).filter { it.startsWith("cpu") || it.startsWith("msg") || it.startsWith("app") }
                .groupBy { it.substringBefore(' ') }.values.flatMap { it.take(5) }
                .forEach { AppLog.debug("Hauptthread $it") }
        }
        main.postDelayed(auto, AUTO_EVERY_MS)
    }

    /**
     * „>>>>> Dispatching to Handler (x.Y) {1a2b} x.Z@3c4d: 0“ → „Handler (x.Y) x.Z“ – ohne Regex (läuft je Nachricht
     * der Hauptschleife, soll den Mitschnitt nicht selbst verteuern): Hash-Angaben {hex} / @hex und „: what“ am Ende weg.
     */
    private fun key(s: String): String {
        var end = s.length
        val colon = s.lastIndexOf(": ")
        if (colon > 21) end = colon
        val b = StringBuilder(minOf(end - 21, 140))
        var i = 21
        while (i < end && b.length < 140) {
            val c = s[i]
            if (c == '{' || c == '@') {
                var j = i + 1
                while (j < end && (s[j] in '0'..'9' || s[j] in 'a'..'f')) j++
                if (j > i + 1 && (c == '@' || (j < end && s[j] == '}'))) { i = if (c == '{') j + 1 else j; continue }
            }
            b.append(c); i++
        }
        return b.toString()
    }

    private fun taskCpu(): Map<String, Long> {
        val out = HashMap<String, Long>()
        File("/proc/self/task").listFiles()?.forEach { t ->
            try {
                val st = File(t, "stat").readText()
                val name = st.substring(st.indexOf('(') + 1, st.lastIndexOf(')'))
                val f = st.substring(st.lastIndexOf(')') + 2).split(' ')
                out["$name#${t.name}"] = (f[11].toLong() + f[12].toLong()) * 10L  // Jiffies (USER_HZ 100) → ms
            } catch (e: Exception) { }
        }
        return out
    }

    /**
     * Startet einen Mitschnitt; [done] bekommt auf dem Hauptthread die Zeilen (erste = Kopfzeile, je Block höchstens
     * [maxRows]). false, wenn schon einer läuft. Nur auf dem Hauptthread aufrufen.
     */
    fun run(seconds: Int, maxRows: Int, done: (List<String>) -> Unit): Boolean {
        if (!running.compareAndSet(false, true)) return false
        val looper = Looper.getMainLooper()
        val mainThread = looper.thread
        val msgSum = HashMap<String, Long>(); val msgCnt = HashMap<String, Int>(); val msgMax = HashMap<String, Long>()
        var curKey: String? = null; var curT = 0L
        looper.setMessageLogging { s ->
            if (s.startsWith(">>>>> Dispatching to ")) {
                curKey = key(s); curT = System.nanoTime()
            } else if (s.startsWith("<<<<< Finished to ")) {
                val k = curKey ?: return@setMessageLogging
                val d = System.nanoTime() - curT; curKey = null
                msgSum[k] = (msgSum[k] ?: 0L) + d; msgCnt[k] = (msgCnt[k] ?: 0) + 1
                if (d > (msgMax[k] ?: 0L)) msgMax[k] = d
            }
        }
        val cpu0 = taskCpu()
        val t0 = SystemClock.elapsedRealtime()
        var frames = 0
        val stop = AtomicBoolean(false)
        val pre = ViewTreeObserver.OnPreDrawListener { frames++; true }  // nur gezeichnete Bilder, weckt selbst nichts
        val view = root?.get()
        view?.viewTreeObserver?.addOnPreDrawListener(pre)
        val top = HashMap<String, Int>(); val app = HashMap<String, Int>()
        var samples = 0; var idle = 0
        val sampler = Thread({
            while (!stop.get()) {
                val st = mainThread.stackTrace
                synchronized(top) {
                    samples++
                    if (st.isEmpty() || st[0].methodName == "nativePollOnce") idle++
                    else {
                        val k = st[0].className.substringAfterLast('.') + "." + st[0].methodName
                        top[k] = (top[k] ?: 0) + 1
                        val i = st.indexOfFirst { it.className.startsWith("io.github.chochb") }
                        val ak = if (i < 0) "(nur System) $k" else {
                            val a = st[i]; val c = st.getOrNull(i + 1)
                            a.className.substringAfterLast('.') + "." + a.methodName + ":" + a.lineNumber +
                                (c?.let { " < " + it.className.substringAfterLast('.') + "." + it.methodName } ?: "")
                        }
                        app[ak] = (app[ak] ?: 0) + 1
                    }
                }
                try { Thread.sleep(10) } catch (e: InterruptedException) { break }
            }
        }, "hapanel-mainprobe")
        sampler.priority = Thread.MIN_PRIORITY
        sampler.start()
        main.postDelayed({
            stop.set(true); sampler.interrupt(); try { sampler.join(300) } catch (e: InterruptedException) { }
            looper.setMessageLogging(null)
            view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(pre)
            val secs = (SystemClock.elapsedRealtime() - t0) / 1000.0
            val cpu1 = taskCpu()
            val lines = ArrayList<String>()
            synchronized(top) {
                lines.add("secs=${"%.1f".format(secs)} frames=${if (view == null) "?" else frames} samples=$samples idle=$idle saver_covering=${Saver.covering}")
                cpu1.map { (k, v) -> k to v - (cpu0[k] ?: 0L) }.filter { it.second > 0 }.sortedByDescending { it.second }
                    .take(maxRows).forEach { (k, v) -> lines.add("cpu ${v}ms $k") }
                msgSum.entries.sortedByDescending { it.value }.take(maxRows).forEach { (k, v) ->
                    lines.add("msg ${v / 1_000_000}ms n=${msgCnt[k]} max=${(msgMax[k] ?: 0L) / 1_000_000}ms $k")
                }
                top.entries.sortedByDescending { it.value }.take(maxRows).forEach { (k, n) -> lines.add("top $n $k") }
                app.entries.sortedByDescending { it.value }.take(maxRows).forEach { (k, n) -> lines.add("app $n $k") }
            }
            last = JSONObject().put("t", System.currentTimeMillis()).put("lines", JSONArray(lines))
            running.set(false)
            done(lines)
        }, seconds * 1000L)
        return true
    }
}
