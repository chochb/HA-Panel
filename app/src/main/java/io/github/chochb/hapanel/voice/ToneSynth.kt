package io.github.chochb.hapanel

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

// ab 3.2b1 (HA-Panel#48): confirmation sounds of the wake word, synthesised on the display (no recordings, no licences).
// Pure Kotlin (no Android) so the shapes are unit-tested; playback in voice/Tones.kt.
object ToneSynth {
    const val RATE = 22050
    // ab 3.4.7rc3: ack/soft für den Ton nach dem Sprechen (wählbar auch beim Aktivwort-Weg der App, die Integration bietet sie dort nicht an)
    val IDS = listOf("blip", "chime", "computer", "robot", "click", "ack", "soft")

    /** PCM 16 bit mono at [RATE]; unknown ids fall back to "blip". Peak about 80 % of full scale, at most 400 ms. */
    fun render(id: String): ShortArray {
        val parts: List<Part> = when (id) {
            // two-note chime, rising fourth, bell-like decay
            "chime" -> listOf(Part(784.0, 784.0, 0.14, 0.0, bell = true), Part(1047.0, 1047.0, 0.26, 0.0, bell = true))
            // three short computer bleeps, rising
            "computer" -> listOf(Part(1400.0, 1400.0, 0.055, 0.025, square = true), Part(1800.0, 1800.0, 0.055, 0.025, square = true),
                Part(2300.0, 2300.0, 0.07, 0.0, square = true))
            // robotic chirps and whistles (frequency sweeps)
            "robot" -> listOf(Part(900.0, 2400.0, 0.07, 0.015), Part(2400.0, 1200.0, 0.06, 0.015), Part(1500.0, 2900.0, 0.09, 0.0))
            // very short, discreet
            "click" -> listOf(Part(2000.0, 1600.0, 0.012, 0.0))
            // ab 3.4.7rc3 „Verstanden“: two soft bell notes falling a fourth (answer to the rising wake chime)
            "ack" -> listOf(Part(1047.0, 1047.0, 0.09, 0.02, bell = true), Part(784.0, 784.0, 0.2, 0.0, bell = true))
            // ab 3.4.7rc3 „Sanft“: one low, round bell note
            "soft" -> listOf(Part(587.0, 587.0, 0.24, 0.0, bell = true))
            else -> listOf(Part(880.0, 880.0, 0.12, 0.0))
        }
        val total = parts.sumOf { ((it.dur + it.gap) * RATE).toInt() }
        val out = ShortArray(min(total, (0.4 * RATE).toInt()))
        var pos = 0
        for (p in parts) {
            val n = (p.dur * RATE).toInt()
            var phase = 0.0
            for (i in 0 until n) {
                if (pos >= out.size) return out
                val t = i.toDouble() / n
                val f = p.from + (p.to - p.from) * t
                phase += 2 * PI * f / RATE
                var s = sin(phase)
                if (p.square) s = 0.8 * s + 0.2 * sin(3 * phase)
                if (p.bell) s = 0.85 * s + 0.15 * sin(2 * phase)
                // 4 ms fade in, then decay (bell) or 6 ms fade out, so nothing clicks
                val attack = min(1.0, i / (0.004 * RATE))
                val release = if (p.bell) exp(-4.0 * t) else min(1.0, (n - i) / (0.006 * RATE))
                out[pos++] = (s * attack * release * 0.8 * Short.MAX_VALUE).toInt().toShort()
            }
            pos += (p.gap * RATE).toInt()
        }
        return out
    }

    private class Part(val from: Double, val to: Double, val dur: Double, val gap: Double,
                       val square: Boolean = false, val bell: Boolean = false)
}
