package io.github.chochb.hapanel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/** Klassen-Histogramm aus einem kleinen, von Hand gebauten Android-HPROF (HA-Panel#88). */
class HprofHistogramTest {
    private fun rec(out: DataOutputStream, tag: Int, body: ByteArray) {
        out.writeByte(tag); out.writeInt(0); out.writeInt(body.size); out.write(body)
    }

    private fun body(f: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).f() }.toByteArray()

    private fun dump(): File {
        val bos = ByteArrayOutputStream()
        val o = DataOutputStream(bos)
        o.write("JAVA PROFILE 1.0.3".toByteArray()); o.writeByte(0); o.writeInt(4); o.writeLong(0)
        rec(o, 0x01, body { writeInt(1); write("io.github.chochb.hapanel.Foo".toByteArray()) })
        rec(o, 0x01, body { writeInt(2); write("geheimer Dashboard-Text".toByteArray()) })
        rec(o, 0x02, body { writeInt(1); writeInt(100); writeInt(0); writeInt(1) })
        rec(o, 0x1C, body {
            // Zygote-Heap: zählt nicht
            writeByte(0xFE); writeInt('Z'.code); writeInt(0)
            writeByte(0x21); writeInt(500); writeInt(0); writeInt(100); writeInt(8); write(ByteArray(8))
            // App-Heap
            writeByte(0xFE); writeInt('A'.code); writeInt(0)
            writeByte(0x89); writeInt(9)
            writeByte(0x20); writeInt(100); writeInt(0); repeat(6) { writeInt(0) }; writeInt(8)
            writeShort(0); writeShort(1); writeInt(7); writeByte(10); writeInt(42); writeShort(1); writeInt(3); writeByte(10)
            writeByte(0x21); writeInt(501); writeInt(0); writeInt(100); writeInt(8); write(ByteArray(8))
            writeByte(0x21); writeInt(502); writeInt(0); writeInt(100); writeInt(8); write(ByteArray(8))
            writeByte(0x23); writeInt(503); writeInt(0); writeInt(10); writeByte(8); write(ByteArray(10))
            writeByte(0xC3); writeInt(504); writeInt(0); writeInt(3); writeByte(5)
        })
        rec(o, 0x2C, ByteArray(0))
        return File.createTempFile("hprof", ".hprof").apply { writeBytes(bos.toByteArray()); deleteOnExit() }
    }

    @Test fun countsAppHeapPerClassWithoutContent() {
        val r = HprofHistogram.read(dump())
        val foo = r.rows.first { it.name == "io.github.chochb.hapanel.Foo" }
        assertEquals(2L, foo.count); assertEquals(16L, foo.bytes)
        val bytes = r.rows.first { it.name == "byte[]" }
        assertEquals(1L, bytes.count); assertEquals(10L, bytes.bytes)
        assertEquals(3L, r.objects)
        assertFalse(r.rows.any { it.name.contains("geheim") })
    }
}
