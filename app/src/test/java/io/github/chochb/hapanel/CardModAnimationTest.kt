package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ab 3.2b6 (Int#40): card_mod-Animationen – Parser, Zeitfunktionen, Interpolation ([CssAnim]). */
class CardModAnimationTest {
    /** Einfacher Farbleser (#rgb/#rrggbb/#aarrggbb-frei, transparent) ohne Android. */
    private fun hex(v: String): Int? {
        val t = v.trim().lowercase()
        if (t == "transparent") return 0
        if (!t.startsWith("#")) return when (t) { "red" -> 0xFFFF0000.toInt(); "blue" -> 0xFF0000FF.toInt(); else -> null }
        val h = t.drop(1)
        return when (h.length) {
            3 -> (0xFF shl 24) or h.map { "$it$it".toInt(16) }.let { (it[0] shl 16) or (it[1] shl 8) or it[2] }
            6 -> (0xFF000000.toInt()) or h.toInt(16)
            else -> null
        }
    }

    private val issueCss = "ha-card { animation: pulse 1.6s ease-in-out infinite; } @keyframes pulse { 50% { box-shadow: 0 0 18px #66d17a; } }"

    @Test fun keyframesParsed() {
        val kf = CssAnim.keyframes(issueCss)
        assertEquals(setOf("pulse"), kf.keys)
        val f = kf.getValue("pulse")
        assertEquals(1, f.size)
        assertEquals(0.5f, f[0].offset, 1e-6f)
        assertEquals("0 0 18px #66d17a", f[0].decls["box-shadow"])
    }

    @Test fun keyframesFromToListsAndComments() {
        val kf = CssAnim.keyframes("/* x */ @-webkit-keyframes blink { from, to { opacity: 1 } 50% { opacity: 0.2; animation-timing-function: steps(2) } } @keyframes spin { to { transform: rotate(360deg) } }")
        val b = kf.getValue("blink")
        assertEquals(listOf(0f, 0.5f, 1f), b.map { it.offset })
        assertEquals(2, b[1].timing!!.steps)
        assertEquals(listOf(1f), kf.getValue("spin").map { it.offset })
    }

    @Test fun shorthandAndLonghands() {
        val s = CssAnim.animations(mapOf("animation" to "pulse 1.6s ease-in-out infinite")).single()
        assertEquals("pulse", s.name)
        assertEquals(1600f, s.duration, 0f)
        assertEquals(CssAnim.EASE_IN_OUT, s.timing)
        assertTrue(s.infinite)
        val t = CssAnim.animations(mapOf("animation" to "200ms cubic-bezier(0.1, 0.7, 1.0, 0.1) 1s 3 alternate both blink")).single()
        assertEquals("blink", t.name); assertEquals(200f, t.duration, 0f); assertEquals(1000f, t.delay, 0f)
        assertEquals(3f, t.iterations, 0f); assertEquals(CssAnim.ALTERNATE, t.direction)
        assertTrue(t.fillForwards && t.fillBackwards)
        assertEquals(CssAnim.bezier(0.1f, 0.7f, 1f, 0.1f), t.timing)
        val l = CssAnim.animations(mapOf("animation-name" to "a, b", "animation-duration" to "2s", "animation-iteration-count" to "infinite, 2",
            "animation-direction" to "alternate-reverse"))
        assertEquals(listOf("a", "b"), l.map { it.name })
        assertEquals(listOf(2000f, 2000f), l.map { it.duration })
        assertTrue(l[0].infinite); assertEquals(2f, l[1].iterations, 0f)
        assertEquals(CssAnim.ALTERNATE_REVERSE, l[1].direction)
        // ohne Dauer, none oder pausiert → keine (pausiert wird von program() verworfen)
        assertTrue(CssAnim.animations(mapOf("animation" to "pulse infinite")).isEmpty())
        assertTrue(CssAnim.animations(mapOf("animation" to "none")).isEmpty())
        assertTrue(CssAnim.animations(mapOf("animation" to "pulse 1s paused")).single().paused)
    }

    @Test fun timingFunctions() {
        assertEquals(0.5f, CssAnim.ease(0.5f, CssAnim.LINEAR), 1e-6f)
        assertEquals(0.5f, CssAnim.ease(0.5f, CssAnim.EASE_IN_OUT), 1e-3f)          // symmetrisch
        assertEquals(0.8024f, CssAnim.ease(0.5f, CssAnim.EASE), 2e-3f)              // Browserwert
        assertTrue(CssAnim.ease(0.25f, CssAnim.EASE_IN) < 0.25f)
        assertTrue(CssAnim.ease(0.25f, CssAnim.EASE_OUT) > 0.25f)
        assertEquals(0f, CssAnim.ease(0f, CssAnim.EASE), 0f)
        assertEquals(1f, CssAnim.ease(1f, CssAnim.EASE), 0f)
        val st = CssAnim.timing("steps(4)")!!
        assertEquals(0f, CssAnim.ease(0.2f, st), 0f)
        assertEquals(0.25f, CssAnim.ease(0.3f, st), 0f)
        assertEquals(1f, CssAnim.ease(1f, st), 0f)
        val ss = CssAnim.timing("steps(4, start)")!!
        assertEquals(0.25f, CssAnim.ease(0.1f, ss), 0f)
        assertEquals(1f, CssAnim.ease(0.9f, ss), 0f)
        assertEquals(1f, CssAnim.ease(0.1f, CssAnim.timing("step-start")!!), 0f)
        assertEquals(0f, CssAnim.ease(0.9f, CssAnim.timing("step-end")!!), 0f)
        assertNull(CssAnim.timing("bounce"))
    }

    @Test fun progressDirectionsAndFill() {
        val alt = CssAnim.animations(mapOf("animation" to "x 1s linear 2 alternate")).single()
        assertEquals(0.25f, CssAnim.progress(alt, 250f), 1e-6f)
        assertEquals(0.75f, CssAnim.progress(alt, 1250f), 1e-6f)  // zweiter Durchlauf rückwärts
        assertTrue(CssAnim.progress(alt, 2500f).isNaN())           // vorbei, ohne forwards
        assertTrue(CssAnim.finished(alt, 2000f))
        val rev = CssAnim.animations(mapOf("animation" to "x 1s linear infinite reverse")).single()
        assertEquals(0.75f, CssAnim.progress(rev, 5250f), 1e-4f)
        assertFalse(CssAnim.finished(rev, 1e9f))
        val delayed = CssAnim.animations(mapOf("animation" to "x 1s linear 500ms forwards")).single()
        assertTrue(CssAnim.progress(delayed, 100f).isNaN())
        assertEquals(1f, CssAnim.progress(delayed, 9999f), 0f)
    }

    @Test fun issueExampleInterpolatesFromBase() {
        val pg = CssAnim.program(issueCss, mapOf("animation" to "pulse 1.6s linear infinite"), ::hex)!!
        assertTrue(pg.has(CssAnim.SHADOW)); assertFalse(pg.has(CssAnim.OPACITY))
        val base = Array(CssAnim.PROPS) { FloatArray(CssAnim.CHANNELS[it]).also { a -> CssAnim.identity(it, a) } }
        val out = CssAnim.Out()
        // Mitte: voller Schatten
        assertTrue(CssAnim.frame(pg, 800f, base, out))
        assertTrue(out.has[CssAnim.SHADOW])
        val s = out.v[CssAnim.SHADOW]
        assertEquals(18f, s[2], 1e-3f)
        assertEquals(0xFF66D17A.toInt(), CssAnim.argb(s, 4))
        // Viertel (linear): halber Weg vom Grundwert (kein Schatten, durchsichtig) – Farbe vormultipliziert, nicht abgedunkelt
        CssAnim.frame(pg, 400f, base, out)
        assertEquals(9f, out.v[CssAnim.SHADOW][2], 1e-3f)
        val c = CssAnim.argb(out.v[CssAnim.SHADOW], 4)
        assertEquals(0x80, c ushr 24)
        assertEquals(0x66D17A, c and 0xFFFFFF)
        // Anfang = Grundwert
        CssAnim.frame(pg, 0f, base, out)
        assertEquals(0f, out.v[CssAnim.SHADOW][2], 1e-6f)
    }

    @Test fun opacityTransformAndColors() {
        val css = "@keyframes b { 0% { opacity: 1; transform: scale(1) } 50% { opacity: 0.2; transform: scale(1.2) rotate(90deg) translateX(10px); border-color: #ff0000; color: #0000ff } 100% { opacity: 1 } }"
        val pg = CssAnim.program(css, mapOf("animation-name" to "b", "animation-duration" to "1s", "animation-timing-function" to "linear"), ::hex)!!
        val base = Array(CssAnim.PROPS) { FloatArray(CssAnim.CHANNELS[it]).also { a -> CssAnim.identity(it, a) } }
        CssAnim.premul(0xFF00FF00.toInt(), base[CssAnim.BORDER], 0)
        val out = CssAnim.Out()
        CssAnim.frame(pg, 250f, base, out)
        assertEquals(0.6f, out.v[CssAnim.OPACITY][0], 1e-4f)
        val t = out.v[CssAnim.TRANSFORM]
        assertEquals(1.1f, t[0], 1e-4f); assertEquals(1.1f, t[1], 1e-4f); assertEquals(45f, t[2], 1e-3f); assertEquals(5f, t[3], 1e-3f)
        assertEquals(0xFF808000.toInt(), CssAnim.argb(out.v[CssAnim.BORDER], 0))  // halb grün (Grundwert), halb rot
        CssAnim.frame(pg, 500f, base, out)
        assertEquals(0xFF0000FF.toInt(), CssAnim.argb(out.v[CssAnim.COLOR], 0))
        // 100 % ohne transform: zurück zum Grundwert
        CssAnim.frame(pg, 999f, base, out)
        assertEquals(1f, out.v[CssAnim.TRANSFORM][0], 1e-2f)
        // endlich (1 Durchlauf), danach vorbei
        assertFalse(CssAnim.frame(pg, 1001f, base, out))
        assertFalse(out.has[CssAnim.OPACITY])
    }

    @Test fun valueParsers() {
        val a = FloatArray(8)
        assertTrue(CssAnim.shadow("inset 0 0 4px red, 2px 3px 10px 1px #00f", false, ::hex, a))
        assertEquals(listOf(2f, 3f, 10f, 1f), a.take(4))
        assertEquals(0xFF0000FF.toInt(), CssAnim.argb(a, 4))
        assertTrue(CssAnim.shadow("drop-shadow(0 0 6px #fff)", true, ::hex, a))
        assertEquals(6f, a[2], 0f)
        val c = FloatArray(4)
        assertTrue(CssAnim.value(CssAnim.BORDER, "border", "2px solid red", ::hex, c))
        assertEquals(0xFFFF0000.toInt(), CssAnim.argb(c, 0))
        val t = FloatArray(5)
        assertTrue(CssAnim.transform("translate(4px, -2px) scaleX(2) rotate(0.5turn)", t))
        assertEquals(listOf(2f, 1f, 180f, 4f, -2f), t.toList())
        assertEquals(16f, CssAnim.length("1em")!!, 0f)
        assertEquals(1600f, CssAnim.time("1.6s")!!, 1e-3f)
    }

    @Test fun unknownKeyframesOrPropsGiveNoProgram() {
        assertNull(CssAnim.program(issueCss, mapOf("animation" to "other 1s infinite"), ::hex))
        assertNull(CssAnim.program("@keyframes x { to { width: 10px } }", mapOf("animation" to "x 1s"), ::hex))
        assertNull(CssAnim.program(issueCss, emptyMap(), ::hex))
    }

    @Test fun splitKeyframesKeepsRest() {
        val (rest, kf) = CssAnim.splitKeyframes("animation: p 1s infinite; @keyframes p { 50% { opacity: .5 } } border: none")
        assertEquals("animation: p 1s infinite;  border: none", rest.trim())
        assertTrue(kf.trim().startsWith("@keyframes p"))
    }

    /** Text ohne Selektor mit @keyframes bleibt `ha-card { … }`; Shadow-Teile der Symbole werden Symbolregeln. */
    @Test fun cardModExpandWithKeyframesAndIconShadow() {
        val e = CardMod.expand("animation: p 1s infinite;\n@keyframes p { 50% { opacity: .5 } }")
        assertTrue(e, e.startsWith("ha-card { animation: p 1s infinite; }"))
        assertTrue(e.contains("@keyframes p"))
        assertEquals("ha-card { border: none }", CardMod.expand("border: none"))
        val card = JSONObject("""{"type":"custom:mushroom-template-card","card_mod":{"style":{"mushroom-shape-icon$":".shape { animation: spin 2s linear infinite; }\n@keyframes spin { to { transform: rotate(360deg) } }"}}}""")
        val css = CardMod.Style(CardMod.raw(card)!!).css
        assertTrue(css, css.contains("mushroom-shape-icon { animation: spin 2s linear infinite; }"))
        assertTrue(css.contains("@keyframes spin"))
        val props = ThemeCss.styleOf(css, ThemeCss.cardHost(card), "mushroom-shape-icon").props
        assertEquals("spin 2s linear infinite", props["animation"])
        val pg = CssAnim.program(css, props, ::hex)
        assertNotNull(pg); assertTrue(pg!!.has(CssAnim.TRANSFORM))
    }

    @Test fun animatedImageSignature() {
        assertTrue(animatedImage("GIF89a".toByteArray()))
        val webp = ByteArray(30); "RIFF".toByteArray().copyInto(webp, 0); "WEBP".toByteArray().copyInto(webp, 8); "VP8X".toByteArray().copyInto(webp, 12)
        assertFalse(animatedImage(webp))
        webp[20] = 0x02
        assertTrue(animatedImage(webp))
        assertFalse(animatedImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0, 0, 0, 0)))
    }
}
