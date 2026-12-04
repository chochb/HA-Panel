package io.github.chochb.hapanel

/** Empty choice follows Home Assistant; a missing profile falls back to the device locale. */
internal object LanguageChoice {
    fun resolve(choice: String?, profile: String?, system: String?): String =
        sequenceOf(choice, profile, system, "en")
            .mapNotNull { it?.trim()?.replace('_', '-')?.takeIf(String::isNotEmpty) }
            .first()
}
