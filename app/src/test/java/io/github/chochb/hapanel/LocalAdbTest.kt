package io.github.chochb.hapanel

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import javax.crypto.Cipher

/** ab 3.2b6: adb key format and token signature of the local adb client (display reboot without HA). */
class LocalAdbTest {
    private val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    private val pub = kp.public as RSAPublicKey

    @Test
    fun keyStructMatchesAndroidPubkey() {
        val b = ByteBuffer.wrap(LocalAdb.keyStruct(pub)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(524, b.capacity())
        assertEquals(64, b.int)
        val n0inv = b.int.toLong() and 0xffffffffL
        val mod = ByteArray(256).also { b.get(it) }
        val rr = ByteArray(256).also { b.get(it) }
        assertEquals(65537, b.int)
        val n = BigInteger(1, mod.reversedArray())
        assertEquals(pub.modulus, n)
        val r32 = BigInteger.ONE.shiftLeft(32)
        // n0inv = -1/n mod 2^32
        assertEquals(r32.subtract(BigInteger.ONE), n.multiply(BigInteger.valueOf(n0inv)).mod(r32))
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(n), BigInteger(1, rr.reversedArray()))
    }

    @Test
    fun signatureIsSha1DigestInfoOverToken() {
        val token = ByteArray(20) { it.toByte() }
        val sig = LocalAdb.sign(kp.private as RSAPrivateKey, token)
        assertEquals(256, sig.size)
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, pub) }
        val plain = c.doFinal(sig)
        assertArrayEquals(token, plain.copyOfRange(plain.size - 20, plain.size))
        assertEquals(0x30, plain[0].toInt())
    }
}
