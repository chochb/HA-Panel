package io.github.chochb.hapanel

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 2.48b4: every card/feature spec must be valid JSON – one broken spec dropped all capabilities (2.47–2.48b3). */
class CardSpecsTest {
    @Test fun allCardSpecsParse() {
        val bad = mutableListOf<String>()
        for (t in CardRegistry.ALL) for ((type, spec) in t.specs) try { JSONObject(spec) } catch (e: Exception) { bad += "$type: ${e.message}" }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun allFeatureSpecsParse() {
        val bad = mutableListOf<String>()
        for (t in FeatureRegistry.ALL) for ((type, spec) in t.specs) try { JSONArray(spec) } catch (e: Exception) { bad += "$type: ${e.message}" }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
