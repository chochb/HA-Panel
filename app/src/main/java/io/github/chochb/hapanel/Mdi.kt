package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface

/** Material Design Icons als Font. Namen wie in HA ("mdi:lightbulb"); "ios:"-Icons werden ersetzt. */
object Mdi {
    @Volatile private var map: HashMap<String, Int>? = null
    lateinit var typeface: Typeface
        private set

    /** Synchronisiert: wird beim Start im Hintergrund geladen (Warmup); der Hauptthread wartet nur, falls noch nicht fertig. */
    @Synchronized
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

    /** Ersatz fuer Custom-Icon-Sets (ios:, phu:, hue:). Unbekannte: Heuristik, sonst null. */
    private val CUSTOM = mapOf(
        "lamp-ceiling-fill" to "ceiling-light", "lamp-ceiling" to "ceiling-light",
        "ikea-hektar-floor-lamp" to "floor-lamp", "homepod-mini-2" to "speaker", "homepod-mini" to "speaker",
        "homepod" to "speaker", "sunrise-circle-fill" to "weather-sunset-up", "sunset-circle-fill" to "weather-sunset-down",
        "power-circle-fill" to "power", "moon-fill" to "weather-night", "bed-double-fill" to "bed",
        "lightbulb-fill" to "lightbulb", "tv-fill" to "television", "tv" to "television",
        "blinds-vertical-closed" to "blinds", "fan-fill" to "fan", "thermometer-medium" to "thermometer",
    )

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
        val raw = name.substringAfter(':')
        val cands = if (name.startsWith("mdi:")) listOf(raw) else listOfNotNull(
            IOS[raw], CUSTOM[raw], raw,
            raw.removeSuffix("-fill"), raw.removeSuffix("-fill").removeSuffix("-circle"),
            raw.removeSuffix("-fill").removeSuffix("-circle").trimEnd('-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9'),
        )
        val cp = cands.firstNotNullOfOrNull { m[it] } ?: return null
        return String(Character.toChars(cp))
    }
}
