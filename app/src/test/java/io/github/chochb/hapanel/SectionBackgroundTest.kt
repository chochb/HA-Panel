package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** HA resolveSectionBackground / hasSectionBackground (HA-Panel#94). */
class SectionBackgroundTest {
    @Test fun trueMeansDefaultBackground() = assertTrue(SectionBox.has(JSONObject("""{"type":"grid","background":true}""")))
    @Test fun objectMeansBackground() = assertTrue(SectionBox.has(JSONObject("""{"type":"grid","background":{"opacity":100}}""")))
    @Test fun emptyObjectMeansBackground() = assertTrue(SectionBox.has(JSONObject("""{"type":"grid","background":{}}""")))
    @Test fun falseMeansNone() = assertFalse(SectionBox.has(JSONObject("""{"type":"grid","background":false}""")))
    @Test fun missingMeansNone() = assertFalse(SectionBox.has(JSONObject("""{"type":"grid","cards":[]}""")))
    @Test fun stringIsIgnored() = assertFalse(SectionBox.has(JSONObject("""{"type":"grid","background":"red"}""")))
}
