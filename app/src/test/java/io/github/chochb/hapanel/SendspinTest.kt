package io.github.chochb.hapanel

import org.junit.Assert.*
import org.junit.Test

class SendspinTest {
    @Test fun endpoints() {
        for (url in listOf("ws://music.local:8927/sendspin", "wss://music.example/audio", "ws://[::1]:8927/sendspin"))
            assertTrue(url, sendspinEndpoint(url))
        for (url in listOf("", "http://host", "ws:///path", "ws://name@host", "ws://host:99999",
            "ws://host/?token=x", "ws://host/#x", "ws://bad host"))
            assertFalse(url, sendspinEndpoint(url))
    }
}
