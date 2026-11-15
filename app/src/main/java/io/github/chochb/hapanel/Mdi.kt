package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface

/** Material Design Icons als Font. Namen wie in HA ("mdi:lightbulb"); "ios:"-Icons werden ersetzt. */
object Mdi {
    private var map: HashMap<String, Int>? = null
    lateinit var typeface: Typeface
        private set

    fun init(ctx: Context) {
        if (map != null) return
        typeface = Typeface.createFromAsset(ctx.assets, "mdi.ttf")
        val m = HashMap<String, Int>(8000)
        ctx.assets.open("mdi.txt").bufferedReader().forEachLine { l ->
            val i = l.indexOf(' ')
            if (i > 0) m[l.substring(0, i)] = l.substring(i + 1).toInt(16)
        }
        map = m
    }

    private val IOS = mapOf(
        "radio" to "radio",
        "lamp-desk" to "desk-lamp",
        "music-note-arrow-trianglehead-clockwise" to "music-note-plus",
        "arrow-backward-circle" to "arrow-left-circle",
        "washer" to "washing-machine",
    )

    fun glyph(name: String?): String? {
        if (name.isNullOrBlank()) return null
        val m = map ?: return null
        val n = when {
            name.startsWith("mdi:") -> name.substring(4)
            name.startsWith("ios:") -> IOS[name.substring(4)] ?: name.substring(4)
            else -> name.substringAfter(':')
        }
        val cp = m[n] ?: return null
        return String(Character.toChars(cp))
    }
}
