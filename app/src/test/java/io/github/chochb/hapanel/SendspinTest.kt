package io.github.chochb.hapanel

import org.junit.Assert.*
import org.junit.Test

class SendspinTest {
    @Test fun servers() {
        for (s in listOf("", "music.local", "192.168.1.5:8927", "ws://music.local:8927/sendspin", "wss://music.example/audio", "[::1]:8927/sendspin"))
            assertTrue(s, sendspinServer(s))
        for (s in listOf("http://host", "ws://host:abc", "host:", "ws://name@host", "ws://host/?token=x", "ws://host/#x", "bad host", "a".repeat(201)))
            assertFalse(s, sendspinServer(s))
    }
}
