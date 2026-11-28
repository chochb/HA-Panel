package io.github.chochb.hapanel

// Mel-Merkmale fürs Aktivwort (ab 1.94, HP-085): native Bibliothek hapanelmel (src/main/cpp/mel_jni.cpp, TFLM-Mikrofrontend
// mit den Einstellungen von ESPHome micro_wake_word). 16 kHz mono int16 rein, je 10 ms eine Zeile mit 40 int8-Werten raus.
class MelFrontend : AutoCloseable {
    private var handle = nativeCreate()
    private val out = ByteArray(MAX_ROWS * CHANNELS)

    val ok get() = handle != 0L

    /** Neue Zeilen (je CHANNELS Bytes) an [row] übergeben. */
    fun feed(pcm: ShortArray, n: Int, row: (ByteArray, Int) -> Unit) {
        if (handle == 0L) return
        var pos = 0
        while (pos < n) {
            val len = minOf(n - pos, MAX_ROWS * 160)
            val part = if (pos == 0 && len == pcm.size) pcm else pcm.copyOfRange(pos, pos + len)
            val rows = nativeFeed(handle, part, len, out)
            for (r in 0 until rows) row(out, r * CHANNELS)
            pos += len
        }
    }

    fun reset() { if (handle != 0L) nativeReset(handle) }

    override fun close() { if (handle != 0L) nativeDestroy(handle); handle = 0L }

    companion object {
        const val CHANNELS = 40
        private const val MAX_ROWS = 32
        val loaded: Boolean = runCatching { System.loadLibrary("hapanelmel") }.isSuccess

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeDestroy(h: Long)
        @JvmStatic private external fun nativeReset(h: Long)
        @JvmStatic private external fun nativeFeed(h: Long, pcm: ShortArray, n: Int, out: ByteArray): Int
    }
}
