package io.github.chochb.hapanel

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class TranslationResourcesTest {
    private fun messages(dir: String, file: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$dir/$file.xml")).documentElement
        val out = linkedMapOf<String, String>()
        for (i in 0 until root.childNodes.length) {
            val e = root.childNodes.item(i) as? Element ?: continue
            val name = e.getAttribute("name")
            if (e.tagName == "plurals") {
                val items = e.getElementsByTagName("item")
                for (j in 0 until items.length) {
                    val item = items.item(j) as Element
                    out["$name#${item.getAttribute("quantity")}"] = item.textContent
                }
            } else out[name] = e.textContent
        }
        return out
    }

    @Test fun settingsHaveCompleteTranslationsAndMatchingFormatArguments() {
        val base = messages("values", "settings")
        val placeholders = Regex("%(?:[0-9]+\\$)?[dsf]")
        for (language in LanguageChoice.LANGUAGES.map { it.first } - "en") {
            val translated = messages("values-$language", "settings")
            assertEquals(base.keys, translated.keys)
            for ((key, value) in translated) {
                assertTrue("$language:$key", value.isNotBlank())
                assertEquals("$language:$key", placeholders.findAll(base.getValue(key)).map { it.value }.sorted().toList(),
                    placeholders.findAll(value).map { it.value }.sorted().toList())
            }
        }
    }

    @Test fun allTextsHaveCompleteTranslationsAndMatchingFormatArguments() {
        val placeholders = Regex("%(?:[0-9]+\\$)?[dsf]")
        for (file in listOf("strings", "texts")) {
            val base = messages("values", file)
            for (language in LanguageChoice.LANGUAGES.map { it.first } - "en") {
                val translated = messages("values-$language", file)
                // plurals: each language has its own quantities (sk: one/few/many/other), the names must match
                assertEquals("$language/$file", base.keys.map { it.substringBefore('#') }.toSet(), translated.keys.map { it.substringBefore('#') }.toSet())
                for ((key, value) in translated) assertEquals("$language/$file:$key",
                    placeholders.findAll(base[key] ?: base.getValue(key.substringBefore('#') + "#other")).map { it.value }.sorted().toList(),
                    placeholders.findAll(value).map { it.value }.sorted().toList())
            }
        }
    }

    @Test fun gestureFormattingAcceptsLocalizedLabelsWithoutChangingTokens() {
        val tokens = listOf("tap1", "tap1", "down2")
        assertEquals("2× Appuyer + Bas (2 doigts)", Gestures.label(tokens) {
            when (it) { "tap1" -> "Appuyer"; "down2" -> "Bas (2 doigts)"; else -> it }
        })
        assertEquals(listOf("tap1", "tap1", "down2"), tokens)
    }
}
