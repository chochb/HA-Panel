package io.github.chochb.hapanel

/**
 * Rolling buffer of 16-bit mono PCM (little-endian) for Home Assistant wake-word verification
 * (VoiceAssistantFeature.WAKE_WORD_AUDIO / pre-wake audio, ~1.5 s at 16 kHz).
 * Not thread-safe: used only from the microphone thread.
 */
class PcmRing(capacitySamples: Int) {
    private val buf = ShortArray(capacitySamples.coerceAtLeast(1))
    private var write = 0
    private var count = 0

    val capacity: Int get() = buf.size
    val size: Int get() = count

    fun clear() { write = 0; count = 0 }

    /** Append [n] samples from [src] (oldest overwritten when full). */
    fun write(src: ShortArray, n: Int) {
        if (n <= 0) return
        val cap = buf.size
        if (n >= cap) {
            System.arraycopy(src, n - cap, buf, 0, cap)
            write = 0
            count = cap
            return
        }
        val first = minOf(n, cap - write)
        System.arraycopy(src, 0, buf, write, first)
        if (first < n) System.arraycopy(src, first, buf, 0, n - first)
        write = (write + n) % cap
        count = minOf(cap, count + n)
    }

    /**
     * Chronological little-endian PCM (oldest→newest). With [maxSamples] less than [size],
     * keeps the newest samples. Does not clear the ring.
     */
    fun toPcmBytes(maxSamples: Int = count): ByteArray {
        val n = minOf(count, maxSamples).coerceAtLeast(0)
        val out = ByteArray(n * 2)
        if (n == 0) return out
        val cap = buf.size
        val skip = count - n
        val start = if (count < cap) skip else (write + skip) % cap
        for (i in 0 until n) {
            val s = buf[(start + i) % cap].toInt()
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = (s shr 8).toByte()
        }
        return out
    }

    companion object {
        /** 16 kHz × 1.5 s – ESPHome default wake_word_audio.buffer_duration. */
        const val PRE_WAKE_MS = 1500
        const val RATE = 16000
        const val PRE_WAKE_SAMPLES = RATE * PRE_WAKE_MS / 1000

        /** Split PCM into fixed-size chunks (last may be shorter); empty input → empty list. */
        fun chunks(pcm: ByteArray, chunkBytes: Int): List<ByteArray> {
            if (pcm.isEmpty() || chunkBytes <= 0) return emptyList()
            val out = ArrayList<ByteArray>((pcm.size + chunkBytes - 1) / chunkBytes)
            var i = 0
            while (i < pcm.size) {
                val n = minOf(chunkBytes, pcm.size - i)
                out += pcm.copyOfRange(i, i + n)
                i += n
            }
            return out
        }
    }
}
