package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageChoiceTest {
    @Test fun explicitLanguageOverridesProfileAndDevice() {
        assertEquals("fr", LanguageChoice.resolve("fr", "en", "de-DE"))
    }

    @Test fun automaticReturnsToHomeAssistantLanguage() {
        assertEquals("en-GB", LanguageChoice.resolve("", "en-GB", "de-DE"))
    }

    @Test fun offlineWithoutProfileUsesDeviceLocale() {
        assertEquals("fr-CA", LanguageChoice.resolve(null, null, "fr_CA"))
    }

    @Test fun missingLanguagesFallBackToEnglish() {
        assertEquals("en", LanguageChoice.resolve(" ", "", null))
    }
}
