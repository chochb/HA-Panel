package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityRefsTest {
    @Test fun ersterNutzerErweitert() {
        val r = EntityRefs()
        assertTrue(r.acquire("light.a"))
        assertFalse(r.acquire("light.a"))
        assertEquals(2, r.count("light.a")); assertEquals(setOf("light.a"), r.ids())
    }

    @Test fun letzterNutzerEntfernt() {
        val r = EntityRefs()
        r.acquire("light.a"); r.acquire("light.a")
        assertFalse(r.release("light.a"))
        assertTrue(r.release("light.a"))
        assertEquals(0, r.size)
    }

    @Test fun freigebenOhneAcquireIgnoriert() {
        val r = EntityRefs()
        assertFalse(r.release("light.x"))
        assertEquals(0, r.total)
    }

    @Test fun summeFuerDiagnose() {
        val r = EntityRefs()
        r.acquire("a"); r.acquire("a"); r.acquire("b")
        assertEquals(3, r.total); assertEquals(2, r.size)
        r.clear(); assertEquals(0, r.total)
    }
}
