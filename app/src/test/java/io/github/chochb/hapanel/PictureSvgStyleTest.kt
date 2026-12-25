package io.github.chochb.hapanel

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Int#68 (SVG in picture-elements) und Int#70 (vw/vh/clamp, Stile). */
class PictureSvgStyleTest {
    @After fun reset() { Theme.viewportOverride = null }

    @Test fun viewportUnits() {
        Theme.viewportOverride = 1280f to 800f
        assertEquals(128f, Theme.len("10vw")!!, 0.01f)
        assertEquals(40f, Theme.len("5vh")!!, 0.01f)
        assertEquals(8f, Theme.len("1vmin")!!, 0.01f)
        assertEquals(12.8f, Theme.len("1vmax")!!, 0.01f)
    }

    @Test fun clampBounds() {
        Theme.viewportOverride = 1280f to 800f
        assertEquals(12.8f, Theme.len("clamp(12px, 1vw, 24px)")!!, 0.01f)
        assertEquals(24f, Theme.len("clamp(12px, 5vw, 24px)")!!, 0.01f)
        assertEquals(12f, Theme.len("clamp(12px, 0.5vw, 24px)")!!, 0.01f)
        assertEquals(74f, Theme.len("calc(5vw + 10px)")!!, 0.01f)
        assertEquals(25.6f, Theme.len("calc(clamp(10px, 1vw, 20px) * 2)")!!, 0.01f)
        assertEquals(30f, Theme.len("50%", 60f)!!, 0.01f)
        assertNull(Theme.len("clamp(1px, 2px)"))
    }

    @Test fun svgDetection() {
        assertTrue(SvgLite.isSvg("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()))
        assertTrue(SvgLite.isSvg("\uFEFF  <?xml version=\"1.0\"?>\n<!-- x -->\n<svg viewBox='0 0 10 10'></svg>".toByteArray()))
        assertFalse(SvgLite.isSvg(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertFalse(SvgLite.isSvg("<html><body>404</body></html>".toByteArray()))
    }

    @Test fun cssRulesAndSelectors() {
        val r = SvgLite.cssRules("<svg><style><![CDATA[ /* c */ .st0{fill:#f00;stroke:none} rect, #a { opacity: .5 !important } ]]></style></svg>")
        assertEquals(3, r.size)
        assertEquals(".st0", r[0].first); assertEquals("#f00", r[0].second["fill"])
        assertEquals(".5", r[1].second["opacity"])
        assertEquals(10, SvgLite.matches(".st0", "path", null, setOf("st0")))
        assertEquals(-1, SvgLite.matches(".st0", "path", null, setOf("st1")))
        assertEquals(1, SvgLite.matches("rect", "rect", null, emptySet()))
        assertEquals(111, SvgLite.matches("rect#a.b", "rect", "a", setOf("b")))
        assertEquals(-1, SvgLite.matches("g > rect", "rect", null, emptySet()))
    }
}
