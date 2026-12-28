package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

// Aktivwort (ab 1.94, HP-085): microWakeWord-Modelle (ESPHome v2, assets/wakewords, Apache-2.0) über LiteRT.
// Die Modelle sind „streaming“: Eingabe [1, n, 40] int8 mit n neuen Zeilen je Aufruf (Schritt), Zustand im Modell.
// Erkannt, wenn der Mittelwert der letzten sliding_window_size Ausgaben über probability_cutoff liegt (wie ESPHome).
// ab 3.3.9b3 (Int#59): auch ein eigenes Modell aus files/wakewords (CustomWakeWord, id „custom“).
class WakeWord private constructor(private val ctx: Context, val id: String, private val model: String,
                                   val cutoff: Float, private val window: Int, private val file: File? = null) : AutoCloseable {
    private var interp: Interpreter? = null
    private var frames = 0
    private lateinit var input: ByteBuffer
    private lateinit var output: ByteBuffer
    private var inZero = 0
    private var outScale = 1f / 256f
    private var outZero = 0
    private var outUnsigned = true
    private val scores = FloatArray(window)
    private var scorePos = 0
    private var filled = 0
    private var rows = 0
    var lastScore = 0f
        private set
    /** Mittelwert des sliding window (wie ESPHome average_probability beim Treffer). */
    fun windowAverage(): Float {
        if (filled == 0) return lastScore
        var s = 0f
        for (i in 0 until filled) s += scores[i]
        return s / filled
    }
    // ab 3.2b1 (HA-Panel#48, Messmodus): Rechenzeit je Aufruf in µs (Ringpuffer) für Mittel und p95
    private val runUs = IntArray(512)
    private var runCount = 0

    private fun open() {
        val i = Interpreter(file?.let { map(it) } ?: ctx.assets.openFd("wakewords/$model").let { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
        }, options())
        try { checkTensors(i) } catch (e: Exception) { i.close(); throw e }
        val tin = i.getInputTensor(0)
        val tout = i.getOutputTensor(0)
        frames = tin.shape()[1]
        inZero = tin.quantizationParams().zeroPoint
        outUnsigned = tout.dataType() == DataType.UINT8
        tout.quantizationParams().let { q -> if (q.scale > 0f) { outScale = q.scale; outZero = q.zeroPoint } }
        input = ByteBuffer.allocateDirect(frames * MelFrontend.CHANNELS).order(ByteOrder.nativeOrder())
        output = ByteBuffer.allocateDirect(tout.numBytes()).order(ByteOrder.nativeOrder())
        interp = i
    }

    /** Eine Mel-Zeile; true = Aktivwort erkannt (danach reset()). */
    fun push(row: ByteArray, off: Int): Boolean {
        val i = interp ?: return false
        input.put(row, off, MelFrontend.CHANNELS)
        if (++rows < frames) return false
        rows = 0
        input.rewind()
        output.rewind()
        val t0 = System.nanoTime()
        i.run(input, output)
        runUs[runCount++ % runUs.size] = ((System.nanoTime() - t0) / 1000).toInt()
        input.rewind()
        val b = output.get(0).toInt()
        val raw = if (outUnsigned) b and 0xFF else b
        lastScore = ((raw - outZero) * outScale).coerceIn(0f, 1f)
        scores[scorePos] = lastScore
        scorePos = (scorePos + 1) % window
        if (filled < window) filled++
        return filled == window && scores.average() > cutoff
    }

    /** Messmodus: (Aufrufe, Mittel ms, p95 ms) seit dem letzten Aufruf, danach zurückgesetzt. */
    fun takeStats(): Triple<Int, Float, Float> {
        val n = minOf(runCount, runUs.size)
        val calls = runCount
        runCount = 0
        if (n == 0) return Triple(0, 0f, 0f)
        val v = runUs.copyOf(n).also { it.sort() }
        return Triple(calls, v.average().toFloat() / 1000f, v[(n * 95 / 100).coerceAtMost(n - 1)] / 1000f)
    }

    /** Zustand des Modells verwerfen (neuer Interpreter), z. B. nach einer Erkennung oder Pause. */
    fun reset() {
        interp?.close(); interp = null
        rows = 0; filled = 0; scorePos = 0; scores.fill(0f)
        open()
    }

    override fun close() { interp?.close(); interp = null }

    companion object {
        val IDS = listOf("okay_nabu", "hey_jarvis", "alexa", "hey_mycroft")

        /** Schwelle aus der Empfindlichkeit 0–100: 50 = Vorgabe des Modells, 0 → 0,99, 100 → 0,5. */
        fun cutoff(base: Float, sensitivity: Int): Float {
            val s = sensitivity.coerceIn(0, 100)
            return if (s <= 50) base + (0.99f - base) * (50 - s) / 50f else base - (base - 0.5f) * (s - 50) / 50f
        }

        // nur CPU-Kernel ohne XNNPACK: auf 32-Bit-Displays stürzt XNNPACK mit int8 ab (Befund ShellyElevate)
        private fun options() = Interpreter.Options().setNumThreads(1).setUseXNNPACK(false)

        private fun map(f: File): MappedByteBuffer = FileInputStream(f).channel.use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }

        /** Streaming-Modell wie microWakeWord v2: Eingabe [1, n, 40] int8, Ausgabe uint8/int8. */
        private fun checkTensors(i: Interpreter) {
            val tin = i.getInputTensor(0)
            val tout = i.getOutputTensor(0)
            require(tin.shape().size >= 3 && tin.shape()[1] >= 1 && tin.shape()[2] == MelFrontend.CHANNELS) { "input ${tin.shape().contentToString()}, expected [1, n, 40]" }
            require(tin.dataType() == DataType.INT8) { "input type ${tin.dataType()}, expected INT8" }
            require(tout.dataType() == DataType.UINT8 || tout.dataType() == DataType.INT8) { "output type ${tout.dataType()}" }
        }

        /** ab 3.3.9b3: heruntergeladenes Modell prüfen (öffnen, Tensoren, ein Probelauf mit Stille). */
        fun check(f: File) {
            Interpreter(map(f), options()).use { i ->
                checkTensors(i)
                val tin = i.getInputTensor(0)
                val inp = ByteBuffer.allocateDirect(tin.numBytes()).order(ByteOrder.nativeOrder())
                val out = ByteBuffer.allocateDirect(i.getOutputTensor(0).numBytes()).order(ByteOrder.nativeOrder())
                i.run(inp, out)
            }
        }

        /** ab 3.4.7rc1: internes „Stopp“-Modell (assets/wakewords/stop.*, wie beim Voice PE), nur beim Klingeln. */
        fun loadStop(ctx: Context): WakeWord {
            val j = JSONObject(ctx.assets.open("wakewords/stop.json").bufferedReader().use { it.readText() })
            val m = j.getJSONObject("micro")
            return WakeWord(ctx, "stop", j.optString("model", "stop.tflite"), m.optDouble("probability_cutoff", 0.5).toFloat(),
                m.optInt("sliding_window_size", 5).coerceAtLeast(1)).also { it.open() }
        }

        fun load(ctx: Context, id: String, sensitivity: Int): WakeWord {
            // eigenes Wort nur, wenn geladen und geprüft; sonst (und bei Fehler beim Öffnen) das eingebaute
            if (id == CustomWakeWord.ID) {
                val j = CustomWakeWord.manifest(ctx, Voice.customUrl)
                if (j != null) {
                    val w = runCatching {
                        val m = j.getJSONObject("micro")
                        WakeWord(ctx, id, "custom.tflite", cutoff(m.optDouble("probability_cutoff", 0.97).toFloat(), sensitivity),
                            m.optInt("sliding_window_size", 5).coerceAtLeast(1), CustomWakeWord.modelFile(ctx)).also { it.open() }
                    }
                    w.exceptionOrNull()?.let { AppLog.add("Eigenes Aktivwort lässt sich nicht öffnen: ${it.message}") }
                    w.getOrNull()?.let { return it }
                }
            }
            // ab 3.4.2b2: eigenes Wort aus HA (ESPHome), Kennung „x:…“
            if (id.startsWith(EspVoice.EXT)) {
                CustomWakeWord.extManifest(ctx, id)?.let { j ->
                    val w = runCatching {
                        val m = j.getJSONObject("micro")
                        WakeWord(ctx, id, j.optString("model"), cutoff(m.optDouble("probability_cutoff", 0.97).toFloat(), sensitivity),
                            m.optInt("sliding_window_size", 5).coerceAtLeast(1), CustomWakeWord.extModel(ctx, id)).also { it.open() }
                    }
                    w.exceptionOrNull()?.let { AppLog.add("Aktivwort aus HA lässt sich nicht öffnen: ${it.message}") }
                    w.getOrNull()?.let { return it }
                }
            }
            val name = if (id in IDS) id else IDS[0]
            val j = JSONObject(ctx.assets.open("wakewords/$name.json").bufferedReader().use { it.readText() })
            val m = j.getJSONObject("micro")
            return WakeWord(ctx, name, j.optString("model", "$name.tflite"),
                cutoff(m.optDouble("probability_cutoff", 0.97).toFloat(), sensitivity),
                m.optInt("sliding_window_size", 5).coerceAtLeast(1)).also { it.open() }
        }
    }
}
