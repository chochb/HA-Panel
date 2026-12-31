package io.github.chochb.hapanel

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebRtcLibraryTest {
    @get:Rule val folder = TemporaryFolder()
    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun replacesCorruptCacheAndReusesVerifiedBytes() {
        val file = folder.newFile()
        file.writeText("bad")
        WebRtcLibrary.verified(file, digest) { "abc".byteInputStream() }
        assertEquals("abc", WebRtcLibrary.verified(file, digest) { error("offline") }.readText())
    }

    @Test fun rejectedDownloadsLeaveNoFile() {
        val file = folder.root.resolve("module.so")
        assertThrows(IllegalStateException::class.java) {
            WebRtcLibrary.verified(file, digest) { "tampered".byteInputStream() }
        }
        assertThrows(java.io.IOException::class.java) {
            WebRtcLibrary.verified(file, digest) { throw java.io.IOException() }
        }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}
