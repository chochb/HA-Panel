package io.github.chochb.hapanel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BtProxyTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun rahmenUndVarint() {
        // [0x00][Länge][Typ][Nutzlast]
        assertEquals("000302010203", hex(Proto.frame(2, byteArrayOf(1, 2, 3))))
        val o = ByteArrayOutputStream(); Proto.raw(o, 300); assertEquals("ac02", hex(o.toByteArray()))
        assertEquals(300, Proto.readVarint(ByteArrayInputStream(byteArrayOf(0xac.toByte(), 0x02))))
    }

    @Test fun zickzackFuerRssi() {
        val o = ByteArrayOutputStream(); Proto.zigzag(o, 3, -70)
        // Feld 3 varint (0x18), -70 → 139 (0x8b 0x01)
        assertEquals("188b01", hex(o.toByteArray()))
        val p = ByteArrayOutputStream(); Proto.zigzag(p, 2, 5); assertEquals("100a", hex(p.toByteArray()))
    }

    @Test fun macUndFelder() {
        assertEquals(0xAABBCCDDEEFFL, Proto.mac("AA:BB:CC:DD:EE:FF"))
        val o = ByteArrayOutputStream(); Proto.string(o, 2, "x"); Proto.varint(o, 1, 1L)
        assertEquals(1L, Proto.varintField(o.toByteArray(), 1))
        assertEquals(0L, Proto.varintField(o.toByteArray(), 5))
        // negativer int32 (Fehlercode) als 10-Byte-Varint
        val n = ByteArrayOutputStream(); Proto.raw(n, -1L); assertEquals(10, n.size())
    }

    @Test fun werbedatenOhneAuffuellung() {
        val b = ByteArray(62).also { byteArrayOf(2, 1, 6, 3, 0x16, 0xd2.toByte(), 0xfc.toByte()).copyInto(it) }
        assertArrayEquals(byteArrayOf(2, 1, 6, 3, 0x16, 0xd2.toByte(), 0xfc.toByte()), Proto.trimAd(b))
    }

    @Test fun geraetename() {
        assertEquals("arbeitszimmer-wall-display-x2", BtProxy.slug("Arbeitszimmer Wall Display X2"))
        assertEquals("kueche-shelly", BtProxy.slug("Küche · Shelly"))
        assertEquals(31, BtProxy.slug("a".repeat(40)).length)
    }
}
