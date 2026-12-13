package io.github.chochb.hapanel

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * ab 3.2.1b2: Farbschema der Music Assistant Player Card (expressive, utils/expressive.ts) ohne Android.
 * Das Original nimmt material-color-utilities (HCT/CAM16). Hier: CIE-LCh (Ton = L*, wie HCT-Ton) mit Chroma-Kappung
 * auf den sRGB-Raum – gleiche Töne und Farbrichtungen, Chroma leicht anders skaliert. Quellfarbe aus dem Cover:
 * Farbtonbereiche (10°) nach Chroma gewichtet wie Score.ts (bunte Flächen vor grauen), sonst die Vorgabe.
 */
object MassColors {
    /** Material-Rollen, die die Karte nutzt (Namen wie --md-sys-color-*). */
    data class Scheme(
        val primary: Int, val onPrimary: Int, val primaryContainer: Int, val onPrimaryContainer: Int,
        val secondary: Int, val secondaryContainer: Int, val onSecondaryContainer: Int,
        val tertiary: Int, val tertiaryContainer: Int, val onTertiaryContainer: Int,
        val background: Int, val surface: Int, val surfaceContainerLow: Int, val surfaceContainer: Int,
        val surfaceContainerHigh: Int, val surfaceContainerHighest: Int, val onSurface: Int, val onSurfaceVariant: Int,
        val outline: Int, val outlineVariant: Int,
    )

    val SCHEMES = listOf("content", "expressive", "fidelity", "fruit_salad", "monochrome", "neutral", "rainbow", "tonal_spot", "vibrant")

    // --- sRGB <-> CIE Lab (D65) ---
    private fun lin(c: Int): Double { val s = c / 255.0; return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
    private fun gam(l: Double): Double = if (l <= 0.0031308) 12.92 * l else 1.055 * l.pow(1 / 2.4) - 0.055
    private const val XN = 0.95047; private const val ZN = 1.08883
    private fun f(t: Double) = if (t > 216.0 / 24389) cbrt(t) else (24389.0 / 27 * t + 16) / 116
    private fun fi(t: Double) = if (t * t * t > 216.0 / 24389) t * t * t else (116 * t - 16) / (24389.0 / 27)

    /** L, C, h (Grad) einer Farbe. */
    fun lch(argb: Int): DoubleArray {
        val r = lin(argb shr 16 and 255); val g = lin(argb shr 8 and 255); val b = lin(argb and 255)
        val x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / XN
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / ZN
        val l = 116 * f(y) - 16; val a = 500 * (f(x) - f(y)); val bb = 200 * (f(y) - f(z))
        var h = Math.toDegrees(atan2(bb, a)); if (h < 0) h += 360
        return doubleArrayOf(l, hypot(a, bb), h)
    }

    /** Farbe aus L, C, h oder null außerhalb von sRGB. */
    private fun rgb(l: Double, c: Double, h: Double): Int? {
        val a = c * cos(Math.toRadians(h)); val b = c * sin(Math.toRadians(h))
        val fy = (l + 16) / 116; val fx = fy + a / 500; val fz = fy - b / 200
        val x = fi(fx) * XN; val y = if (l > 8) fy * fy * fy else l / (24389.0 / 27); val z = fi(fz) * ZN
        val rl = 3.2406 * x - 1.5372 * y - 0.4986 * z
        val gl = -0.9689 * x + 1.8758 * y + 0.0415 * z
        val bl = 0.0557 * x - 0.2040 * y + 1.0570 * z
        val e = 1e-4
        if (rl < -e || gl < -e || bl < -e || rl > 1 + e || gl > 1 + e || bl > 1 + e) return null
        fun ch(v: Double) = (gam(v.coerceIn(0.0, 1.0)) * 255).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(rl) shl 16) or (ch(gl) shl 8) or ch(bl)
    }

    /** Ton t (0–100) mit gewünschter Chroma; Chroma wird bis in den sRGB-Raum gekürzt (wie HctSolver). */
    fun fromLch(l: Double, c: Double, h: Double): Int {
        if (l <= 0.0) return 0xFF000000.toInt()
        if (l >= 100.0) return 0xFFFFFFFF.toInt()
        rgb(l, c, h)?.let { return it }
        var lo = 0.0; var hi = c
        repeat(18) { val mid = (lo + hi) / 2; if (rgb(l, mid, h) != null) lo = mid else hi = mid }
        return rgb(l, lo, h) ?: rgb(l, 0.0, h) ?: 0xFF808080.toInt()
    }

    class Palette(val hue: Double, val chroma: Double) {
        fun tone(t: Int): Int = fromLch(t.toDouble(), chroma, hue)
    }

    private fun rot(h: Double, d: Double): Double = ((h + d) % 360 + 360) % 360

    /**
     * Quellfarbe aus Bildpunkten (ARGB, z. B. 48 × 48): Farbtonbereiche nach Chroma gewichtet, bester Bereich gemittelt.
     * null = kein bunter Anteil (Karte nimmt dann die Vorgabe, wie generateDefaultExpressiveSchemeColor).
     */
    fun source(pixels: IntArray): Int? {
        val bins = 36
        val weight = DoubleArray(bins); val sumL = DoubleArray(bins); val sumC = DoubleArray(bins)
        val sumX = DoubleArray(bins); val sumY = DoubleArray(bins)
        var counted = 0
        for (px in pixels) {
            if (px ushr 24 < 255) continue
            val (l, c, h) = lch(px).let { Triple(it[0], it[1], it[2]) }
            counted++
            if (c < 12 || l < 12 || l > 95) continue
            val i = (h / (360.0 / bins)).toInt().coerceIn(0, bins - 1)
            val w = c
            weight[i] += w; sumL[i] += l * w; sumC[i] += c * w
            sumX[i] += cos(Math.toRadians(h)) * w; sumY[i] += sin(Math.toRadians(h)) * w
        }
        if (counted == 0) return null
        // Nachbarbereiche mitzählen (Farbton liegt oft auf einer Grenze)
        var best = -1; var bestW = 0.0
        for (i in 0 until bins) {
            val w = weight[i] + 0.5 * (weight[(i + 1) % bins] + weight[(i + bins - 1) % bins])
            if (w > bestW) { bestW = w; best = i }
        }
        // mindestens 1 % der Fläche mit Chroma 12+ (sonst graues Bild)
        if (best < 0 || bestW < counted * 12 * 0.01) return null
        val w = weight[best]
        var h = Math.toDegrees(atan2(sumY[best], sumX[best])); if (h < 0) h += 360
        return fromLch(sumL[best] / w, sumC[best] / w, h)
    }

    /** Paletten je Schema (primary, secondary, tertiary, neutral, neutralVariant) wie die Scheme*-Klassen. */
    fun palettes(sourceArgb: Int, variant: String): List<Palette> {
        val (_, c0, h) = lch(sourceArgb).let { Triple(it[0], it[1], it[2]) }
        return when (variant) {
            "monochrome" -> List(5) { Palette(h, 0.0) }
            "neutral" -> listOf(Palette(h, 14.0), Palette(h, 9.0), Palette(h, 18.0), Palette(h, 2.0), Palette(h, 2.0))
            "tonal_spot" -> listOf(Palette(h, 40.0), Palette(h, 18.0), Palette(rot(h, 60.0), 27.0), Palette(h, 7.0), Palette(h, 9.0))
            "vibrant" -> listOf(Palette(h, 130.0), Palette(rot(h, 20.0), 27.0), Palette(rot(h, 50.0), 36.0), Palette(h, 11.0), Palette(h, 13.0))
            "rainbow" -> listOf(Palette(h, 54.0), Palette(h, 18.0), Palette(rot(h, 60.0), 27.0), Palette(h, 0.0), Palette(h, 0.0))
            "fruit_salad" -> listOf(Palette(rot(h, -50.0), 54.0), Palette(rot(h, -50.0), 40.0), Palette(h, 40.0), Palette(h, 11.0), Palette(h, 18.0))
            "content", "fidelity" -> listOf(Palette(h, c0), Palette(h, maxOf(c0 - 36, c0 * 0.5)), Palette(rot(h, 60.0), maxOf(c0 * 0.6, 20.0)),
                Palette(h, c0 / 8), Palette(h, c0 / 8 + 4))
            // Standard der Karte: expressive (Primär um 240° gedreht)
            else -> listOf(Palette(rot(h, 240.0), 45.0), Palette(rot(h, 45.0), 27.0), Palette(rot(h, 120.0), 36.0), Palette(rot(h, 15.0), 9.0), Palette(rot(h, 15.0), 13.0))
        }
    }

    /** Rollen nach den Tönen der Material-Spezifikation (hell / dunkel). */
    fun scheme(sourceArgb: Int, variant: String, dark: Boolean): Scheme {
        val (p, s, t, n, nv) = palettes(sourceArgb, variant)
        fun d(light: Int, darkT: Int) = if (dark) darkT else light
        return Scheme(
            primary = p.tone(d(40, 80)), onPrimary = p.tone(d(100, 20)), primaryContainer = p.tone(d(90, 30)), onPrimaryContainer = p.tone(d(10, 90)),
            secondary = s.tone(d(40, 80)), secondaryContainer = s.tone(d(90, 30)), onSecondaryContainer = s.tone(d(10, 90)),
            tertiary = t.tone(d(40, 80)), tertiaryContainer = t.tone(d(90, 30)), onTertiaryContainer = t.tone(d(10, 90)),
            background = n.tone(d(98, 6)), surface = n.tone(d(98, 6)), surfaceContainerLow = n.tone(d(96, 10)),
            surfaceContainer = n.tone(d(94, 12)), surfaceContainerHigh = n.tone(d(92, 17)), surfaceContainerHighest = n.tone(d(90, 22)),
            onSurface = n.tone(d(10, 90)), onSurfaceVariant = nv.tone(d(30, 80)), outline = nv.tone(d(50, 60)), outlineVariant = nv.tone(d(80, 30)),
        )
    }
}
