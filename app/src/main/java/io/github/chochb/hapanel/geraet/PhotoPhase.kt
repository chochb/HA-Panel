package io.github.chochb.hapanel

/**
 * ab 2.32b2: Tageszeit eigener Fotos aus Ordner- oder Dateinamen (z. B. „Schoner/Nacht/…“, „see_abend.jpg“).
 * Wörter in den App-Sprachen; Fotos ohne Tageszeit-Wort gelten als neutral.
 */
object PhotoPhase {
    private val WORDS = mapOf(
        "dawn" to setOf("morgen", "morgens", "morgendämmerung", "sonnenaufgang", "morning", "dawn", "sunrise",
            "matin", "aube", "ochtend", "zonsopgang", "mañana", "amanecer", "mattina", "alba", "rano", "świt"),
        "day" to setOf("tag", "tags", "mittag", "day", "daytime", "noon", "jour", "dag", "día", "giorno", "dzień", "dzien"),
        "dusk" to setOf("abend", "abends", "abenddämmerung", "sonnenuntergang", "evening", "dusk", "sunset",
            "soir", "soirée", "crépuscule", "coucher", "avond", "zonsondergang", "tarde", "atardecer", "sera", "tramonto", "wieczór", "wieczor", "zachód"),
        "night" to setOf("nacht", "nachts", "night", "nighttime", "nuit", "noche", "notte", "noc"),
    )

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

    /**
     * Indizes der Bilder, die zur Tageszeit passen: passende, sonst neutrale, sonst (Morgen/Abend) Tag, sonst alle.
     */
    fun candidates(items: List<String>, phase: String): List<Int> {
        val tags = items.map { of(it) }
        fun idx(p: String?) = tags.indices.filter { tags[it] == p }
        return idx(phase).ifEmpty { idx(null) }.ifEmpty { if (phase == "dawn" || phase == "dusk") idx("day") else emptyList() }
            .ifEmpty { items.indices.toList() }
    }

    /** nächster passender Index ab [from] (zyklisch) */
    fun next(items: List<String>, phase: String, from: Int): Int {
        val c = candidates(items, phase)
        if (items.isEmpty()) return 0
        val start = Math.floorMod(from, items.size)
        return c.firstOrNull { it >= start } ?: c.first()
    }
}
