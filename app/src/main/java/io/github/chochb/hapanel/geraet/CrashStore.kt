package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Absturzberichte mit Stacktrace (ab 3.1b6): [CrashRestart] schreibt jeden unerwarteten Fehler nach
 * files/crashes/<ms>.txt (höchstens [MAX], älteste fliegen raus). Bisher stand nur Klasse und Meldung im App-Log,
 * der Stacktrace war nur in logcat und nach dem Neustart weg. Der Diagnose-Download der Integration holt sie ab.
 */
object CrashStore {
    const val MAX = 5
    private const val MAX_CHARS = 16_000

    private fun dir(ctx: Context) = File(ctx.filesDir, "crashes")

    fun save(ctx: Context, thread: Thread, e: Throwable) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val d = dir(ctx).apply { mkdirs() }
        val now = System.currentTimeMillis()
        File(d, "$now.txt").writeText("app ${BuildConfigLite.VERSION} · thread ${thread.name}\n${sw.toString().take(MAX_CHARS)}")
        d.listFiles()?.sortedByDescending { it.name }?.drop(MAX)?.forEach { it.delete() }
    }

    /** Neueste zuerst, anonymisiert. */
    fun list(ctx: Context): JSONArray {
        val out = JSONArray()
        dir(ctx).listFiles()?.sortedByDescending { it.name }?.take(MAX)?.forEach { f ->
            val at = f.nameWithoutExtension.toLongOrNull() ?: return@forEach
            out.put(JSONObject().put("at", at / 1000).put("text", Redact.text(try { f.readText() } catch (e: Exception) { e.toString() })))
        }
        return out
    }
}
