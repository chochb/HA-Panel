package io.github.chochb.hapanel

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Einfaches Ereignis-Log in files/hapanel.log (max. ~256 KB, aeltere Haelfte wird verworfen). */
object AppLog {
    private var file: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY)

    fun init(ctx: Context) { file = File(ctx.filesDir, "hapanel.log") }

    @Synchronized
    fun add(msg: String) {
        Log.i("HaPanelLog", msg)
        val f = file ?: return
        try {
            if (f.length() > 256 * 1024) {
                val keep = f.readLines().let { it.takeLast(it.size / 2) }
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            f.appendText("${fmt.format(Date())}  $msg\n")
        } catch (e: Exception) { Log.w(HaClient.TAG, "Log nicht schreibbar", e) }
    }

    fun tail(n: Int): String = try { file?.readLines()?.takeLast(n)?.joinToString("\n") ?: "" } catch (e: Exception) { "" }
}
