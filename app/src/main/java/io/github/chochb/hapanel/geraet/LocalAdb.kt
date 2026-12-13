package io.github.chochb.hapanel

import android.content.Context
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * ab 3.2b6: minimal adb client to the display's own adbd (127.0.0.1:5555), so the app can run „reboot“ without Home
 * Assistant – a hanging display often has no HA connection. Android gives apps no reboot right; the shell user has it.
 *
 * Own RSA key in filesDir (adbkey + adbkey.pub). The first connection shows Android's „Allow USB debugging?“ prompt
 * on the display; with „Always allow“ every later reboot runs without asking.
 */
object LocalAdb {
    private const val CNXN = 0x4e584e43
    private const val AUTH = 0x48545541
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val CLSE = 0x45534c43
    private const val VERSION = 0x01000000
    private const val MAX_DATA = 4096
    private const val AUTH_TOKEN = 1
    private const val AUTH_SIGNATURE = 2
    private const val AUTH_RSAPUBLICKEY = 3
    /** DigestInfo prefix of SHA-1: adbd treats the 20-byte token as a SHA-1 digest (RSA_sign NID_sha1). */
    private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

    class AdbException(val reason: String, msg: String) : Exception(msg)

    private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    /** Is something listening on the local adb port? (adbd only listens over TCP when tcpip 5555 is set) */
    fun portOpen(port: Int = 5555): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 800); true }
    } catch (_: Exception) { false }

    /**
     * Runs „shell:[cmd]“. Blocks (network) – never on the main thread. [onPrompt] is called when adbd asks the user to
     * allow the key (first use). Returns the output that arrived before the stream closed (reboot: usually nothing).
     */
    fun shell(ctx: Context, cmd: String, authTimeoutMs: Int = 30_000, onPrompt: () -> Unit = {}, port: Int = 5555): String {
        val (priv, pub) = keys(ctx)
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 2000)
            s.soTimeout = 5000
            val inp = DataInputStream(s.getInputStream())
            val out = s.getOutputStream()
            send(out, CNXN, VERSION, MAX_DATA, "host::\u0000".toByteArray())
            var signed = false
            while (true) {
                val m = read(inp)
                when (m.cmd) {
                    CNXN -> break
                    AUTH -> {
                        if (m.arg0 != AUTH_TOKEN) throw AdbException("auth", "unexpected AUTH type ${m.arg0}")
                        if (!signed) {
                            signed = true
                            send(out, AUTH, AUTH_SIGNATURE, 0, sign(priv, m.data))
                        } else {
                            // key not yet allowed: hand over the public key, Android asks on the display
                            send(out, AUTH, AUTH_RSAPUBLICKEY, 0, pub)
                            onPrompt()
                            s.soTimeout = authTimeoutMs
                        }
                    }
                    else -> throw AdbException("protocol", "unexpected message 0x${Integer.toHexString(m.cmd)}")
                }
            }
            s.soTimeout = 5000
            send(out, OPEN, 1, 0, "shell:$cmd\u0000".toByteArray())
            val sb = StringBuilder()
            try {
                while (true) {
                    val m = read(inp)
                    when (m.cmd) {
                        OKAY -> {}
                        CLSE -> break
                        else -> { sb.append(String(m.data)); send(out, OKAY, 1, m.arg0, ByteArray(0)) }
                    }
                }
            } catch (_: java.io.IOException) {
                // reboot: adbd goes away before CLSE
            }
            return sb.toString()
        }
    }

    private fun send(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray) {
        val b = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.size).putInt(data.sumOf { it.toInt() and 0xff }).putInt(cmd.inv())
        b.put(data)
        out.write(b.array()); out.flush()
    }

    private fun read(inp: DataInputStream): Msg {
        val h = ByteArray(24); inp.readFully(h)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int
        if (len < 0 || len > 1 shl 20) throw AdbException("protocol", "bad length $len")
        val d = ByteArray(len); inp.readFully(d)
        return Msg(cmd, a0, a1, d)
    }

    internal fun sign(priv: RSAPrivateKey, token: ByteArray): ByteArray {
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.ENCRYPT_MODE, priv)
        return c.doFinal(SHA1_PREFIX + token)
    }

    /** Own key pair, created on first use. */
    @Synchronized
    private fun keys(ctx: Context): Pair<RSAPrivateKey, ByteArray> {
        val fPriv = File(ctx.filesDir, "adbkey"); val fPub = File(ctx.filesDir, "adbkey.pub")
        val kf = KeyFactory.getInstance("RSA")
        if (fPriv.exists() && fPub.exists()) runCatching {
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(fPriv.readBytes())) as RSAPrivateKey
            val pub = kf.generatePublic(X509EncodedKeySpec(fPub.readBytes())) as RSAPublicKey
            return priv to adbPublicKey(pub)
        }
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        fPriv.writeBytes(kp.private.encoded); fPub.writeBytes(kp.public.encoded)
        return (kp.private as RSAPrivateKey) to adbPublicKey(kp.public as RSAPublicKey)
    }

    /** Android's adb public key format (android_pubkey: words, n0inv, modulus LE, rr LE, exponent) as „base64 name\0“. */
    internal fun adbPublicKey(pub: RSAPublicKey, name: String = "hapanel@display"): ByteArray {
        val enc = android.util.Base64.encodeToString(keyStruct(pub), android.util.Base64.NO_WRAP)
        return "$enc $name\u0000".toByteArray()
    }

    internal fun keyStruct(pub: RSAPublicKey): ByteArray {
        val words = 2048 / 32
        val n = pub.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(2 * 2048).mod(n)
        val b = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(words).putInt(n0inv).put(le(n, 256)).put(le(rr, 256)).putInt(pub.publicExponent.toInt())
        return b.array()
    }

    private fun le(v: BigInteger, size: Int): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(size)
        for (i in 0 until minOf(size, be.size)) out[i] = be[be.size - 1 - i]
        return out
    }
}
