package io.github.chochb.hapanel

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashResolveTest {
    private fun cfg(s: String) = JSONObject(s)

    @Test fun strategyDashboard() = assertTrue(DashResolve.needs(cfg("""{"strategy":{"type":"home"}}""")))

    @Test fun sectionStrategy() = assertTrue(DashResolve.strategy(cfg("""{"views":[{"sections":[{"strategy":{"type":"x"}}]}]}""")))

    @Test fun plainDashboardStaysDirect() {
        val c = cfg("""{"views":[{"cards":[{"type":"tile","entity":"light.x"},{"type":"custom:mushroom-light-card"}]}]}""")
        assertFalse(DashResolve.needs(c))
    }

    @Test fun grafitInSection() {
        val c = cfg("""{"views":[{"type":"sections","sections":[{"type":"grid","cards":[{"type":"custom:grafit-room","area":"a"}]}]}]}""")
        assertTrue(DashResolve.grafit(c))
        assertFalse(DashResolve.strategy(c))
        assertTrue(DashResolve.needs(c))
    }

    @Test fun grafitNestedInColumnsAndStack() {
        val c = cfg("""{"views":[{"cards":[{"type":"vertical-stack","cards":[{"type":"custom:grafit-columns","cards":[{"type":"custom:grafit-glance","topic":"lights"}]}]}]}]}""")
        assertTrue(DashResolve.grafit(c))
    }

    @Test fun grafitColumnsAloneIsNotEnough() {
        assertFalse(DashResolve.grafit(cfg("""{"views":[{"cards":[{"type":"custom:grafit-columns","cards":[]}]}]}""")))
        assertFalse(DashResolve.grafit(cfg("""{"views":[{"cards":[{"type":"markdown","content":"custom:grafit-room"}]}]}""")))
    }
}
