package io.github.chochb.hapanel

/**
 * ab 2.32b2: Tageszeit eigener Fotos aus Ordner- oder Dateinamen (z. B. „Schoner/Nacht/…“, „see_abend.jpg“).
 * ab 2.32b4: 6 Stufen nach Sonnenstand: twilight_am (−6…0°), sunrise (0…8°), day, sunset, twilight_pm, night.
 * Wörter in den App-Sprachen; Fotos ohne Tageszeit-Wort gelten als neutral.
 */
object PhotoPhase {
    val PHASES = listOf("twilight_am", "sunrise", "day", "sunset", "twilight_pm", "night")

    private val WORDS = mapOf(
        "twilight_am" to setOf("morgendämmerung", "morgengrauen", "dawn", "daybreak", "aube", "dageraad", "ochtendschemering",
            "alba", "świt", "swit"),
        "sunrise" to setOf("sonnenaufgang", "morgen", "morgens", "sunrise", "morning", "matin", "lever", "ochtend", "zonsopgang",
            "mañana", "amanecer", "mattina", "sorgere", "rano", "wschód"),
        "day" to setOf("tag", "tags", "mittag", "day", "daytime", "noon", "jour", "dag", "día", "giorno", "dzień", "dzien"),
        "sunset" to setOf("sonnenuntergang", "abend", "abends", "sunset", "evening", "soir", "soirée", "coucher", "avond",
            "zonsondergang", "tarde", "atardecer", "sera", "tramonto", "wieczór", "wieczor", "zachód"),
        "twilight_pm" to setOf("abenddämmerung", "dämmerung", "dusk", "twilight", "crépuscule", "avondschemering", "schemering",
            "crepúsculo", "crepuscolo", "zmierzch"),
        "night" to setOf("nacht", "nachts", "night", "nighttime", "nuit", "noche", "notte", "noc"),
    )

    /** Reihenfolge der Ersatzstufen, wenn zur Stufe keine Fotos da sind (null = Fotos ohne Tageszeit-Wort) */
    private val CHAIN = mapOf(
        "twilight_am" to listOf("twilight_am", "sunrise", "twilight_pm", null, "day"),
        "sunrise" to listOf("sunrise", "twilight_am", null, "day"),
        "day" to listOf("day", null),
        "sunset" to listOf("sunset", "twilight_pm", null, "day"),
        "twilight_pm" to listOf("twilight_pm", "sunset", "twilight_am", null, "day"),
        "night" to listOf("night", null),
    )

    /** grobe Stufe (Wetterfotos, Wetteranimation): dawn | day | dusk | night */
    fun coarse(phase: String): String = when (phase) {
        "twilight_am", "sunrise" -> "dawn"
        "sunset", "twilight_pm" -> "dusk"
        else -> phase
    }

    /** feine Stufe aus Sonnenhöhe (Grad) und Richtung */
    fun fromSun(elevation: Double, rising: Boolean): String = when {
        elevation < -6 -> "night"
        elevation < 0 -> if (rising) "twilight_am" else "twilight_pm"
        elevation < 8 -> if (rising) "sunrise" else "sunset"
        else -> "day"
    }

    /** Tageszeit eines Bildes (media-source-ID oder URL): Dateiname vor Ordnern, tiefster Ordner zuerst; null = neutral */
    fun of(id: String): String? {
        val path = id.removePrefix("ms:").substringAfter("://").substringBefore('?')
        val parts = path.split('/').filter { it.isNotEmpty() }.map {
            try { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { it }
        }
        for (p in parts.reversed()) {
            val tokens = p.substringBeforeLast('.').lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
            for (t in tokens) for ((ph, w) in WORDS) if (t in w) return ph
        }
        return null
    }

    /** Indizes der Bilder, die zur Tageszeit passen (Ersatzstufen nach [CHAIN], zuletzt alle) */
    fun candidates(items: List<String>, phase: String): List<Int> {
        val ph = when (phase) { "dawn" -> "sunrise"; "dusk" -> "sunset"; else -> phase }
        val tags = items.map { of(it) }
        for (step in CHAIN[ph] ?: listOf(ph, null)) {
            val l = tags.indices.filter { tags[it] == step }
            if (l.isNotEmpty()) return l
        }
        return items.indices.toList()
    }

    /** nächster passender Index ab [from] (zyklisch) */
    fun next(items: List<String>, phase: String, from: Int): Int {
        if (items.isEmpty()) return 0
        val c = candidates(items, phase)
        val start = Math.floorMod(from, items.size)
        return c.firstOrNull { it >= start } ?: c.first()
    }
}
