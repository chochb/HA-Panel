package io.github.chochb.hapanel

/** Empty choice follows Home Assistant; a missing profile falls back to the device locale. */
internal object LanguageChoice {
    /** Sprachen mit eigenen Texten (values-<code>/settings.xml, strings.xml, texts.xml); neue Sprache: Ordner + Eintrag hier. */
    val LANGUAGES = listOf("en" to "English", "de" to "Deutsch", "fr" to "Français", "nl" to "Nederlands",
        "es" to "Español", "it" to "Italiano", "pl" to "Polski", "sk" to "Slovenčina")

    fun resolve(choice: String?, profile: String?, system: String?): String =
        sequenceOf(choice, profile, system, "en")
            .mapNotNull { it?.trim()?.replace('_', '-')?.takeIf(String::isNotEmpty) }
            .first()
}
