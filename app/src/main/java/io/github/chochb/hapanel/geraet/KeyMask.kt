package io.github.chochb.hapanel.geraet

import android.os.Build

/** Fähigkeiten-Maske eines Eingabeknotens (ab 2.07): sysfs `capabilities/key` als Hex-Wörter, höchstes zuerst. */
object KeyMask {
    /** Tastencode [code] in [mask] gesetzt? [bits] = Wortbreite (long des Kernels), Standard aus Maske bzw. ABI. */
    fun has(mask: String, code: Int, bits: Int = 0): Boolean {
        val words = mask.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.reversed()
        if (words.isEmpty() || code < 0) return false
        val b = if (bits > 0) bits else if (words.any { it.length > 8 } || abi64()) 64 else 32
        val w = words.getOrNull(code / b) ?: return false
        return try { java.math.BigInteger(w, 16).testBit(code % b) } catch (_: Exception) { false }
    }

    private fun abi64(): Boolean = try { Build.SUPPORTED_64_BIT_ABIS?.isNotEmpty() == true } catch (_: Throwable) { false }
}
