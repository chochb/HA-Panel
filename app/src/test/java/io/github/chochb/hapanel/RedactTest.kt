package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactTest {
    private fun r(s: String) = Redact.text(s)

    @Test fun ipv4() = assertEquals("connect <ip>:8123 failed", r("connect 192.168.1.20:8123 failed"))
    @Test fun ipv6() {
        assertEquals("via <ip> ok", r("via fe80::1c2d:3eff:fe4a:5b6c ok"))
        assertEquals("via <ip> ok", r("via 2001:0db8:85a3:0000:0000:8a2e:0370:7334 ok"))
    }
    @Test fun mac() = assertEquals("wlan <mac>", r("wlan AA:bb:cc:01:02:03"))
    @Test fun email() = assertEquals("user <email>", r("user max.mustermann@example.com"))
    @Test fun urlHost() = assertEquals("ws://<host>/api/websocket", r("ws://homeassistant.local:8123/api/websocket"))
    @Test fun token() {
        assertEquals("auth <token>", r("auth eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ4In0.abcDEF123_-"))
        assertEquals("key <secret>", r("key 0123456789abcdef0123456789abcdef"))
    }
    @Test fun keepsUsefulText() {
        val s = "2026-12-12 08:30:45  Bildschirm an (Ursache touch) · App 3.1b6 · light.wohnzimmer_screen 0.5 · at io.github.chochb.hapanel.Screen.on(Screen.kt:120)"
        assertEquals(s, r(s))
    }
}
