package io.github.chochb.hapanel

import android.content.Context
import android.util.TypedValue
import android.view.View.MeasureSpec
import android.widget.TextView

/**
 * ab 3.3.7 (Int#58 Nachtrag): Textzeile im Schoner, die in schmalen Rasterspalten (große Schrift, X1) kleiner wird statt
 * Wort für Wort oder mitten im Wort umzubrechen bzw. abgeschnitten zu werden.
 * - Wetterzeile („2,1 °C · 92 % · Bewölkt“): Umbruch nur an den „ · “-Trennern, jeder Wert bleibt ganz.
 * - Uhrzeit (ein Wert): bleibt einzeilig und wird verkleinert (vorher bei Wetter daneben z. B. „10:“ abgeschnitten).
 * Passt ein einzelner Wert nicht in die Breite, wird die Schrift so weit verkleinert, dass er passt.
 */
@android.annotation.SuppressLint("ViewConstructor", "AppCompatCustomView")
class SaverFitLine(ctx: Context, baseSize: Float) : TextView(ctx) {
    /** Grundgröße in px (verkleinert wird nur, wenn ein Wert nicht in die Breite passt) */
    var baseSize: Float = baseSize
        set(v) { if (v != field) { field = v; requestLayout() } }

    /** Werte ohne Trenner, z. B. ["2,1 °C", "92 %", "Bewölkt"] */
    var parts: List<String> = emptyList()
        set(v) { if (v != field) { field = v; requestLayout() } }

    /** Einzeilige Fassung für Kopfzeile und Clock-Weather-Uhr */
    val line: String get() = parts.joinToString(SEP)

    init {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, baseSize)
        // keine Silbentrennung/Optimierung: die Zeilen sind schon passend gesetzt
        hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val avail = MeasureSpec.getSize(widthMeasureSpec) - totalPaddingLeft - totalPaddingRight
        var size = baseSize
        var shown = line
        if (mode != MeasureSpec.UNSPECIFIED && avail > 0 && parts.isNotEmpty()) {
            val p = android.text.TextPaint(paint).apply { textSize = baseSize }
            val (k, lines) = wrap(parts, avail.toFloat()) { p.measureText(it) }
            size = baseSize * k
            shown = lines.joinToString("\n")
        }
        if (textSize != size) setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        if (text?.toString() != shown) text = shown
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    companion object {
        const val SEP = " · "

        /**
         * Zeilen nur an den Trennern: so viele Werte wie passen je Zeile, der Trenner bleibt am Zeilenende.
         * Ist der breiteste Wert breiter als [avail], wird verkleinert (Faktor < 1). measure = Breite bei Grundgröße.
         */
        fun wrap(parts: List<String>, avail: Float, measure: (String) -> Float): Pair<Float, List<String>> {
            if (parts.isEmpty() || avail <= 0f) return 1f to listOf(parts.joinToString(SEP))
            // breitester Wert inkl. Trenner am Zeilenende (außer beim letzten)
            val widest = parts.withIndex().maxOf { (i, s) -> measure(if (i < parts.lastIndex) "$s ·" else s) }
            val k = if (widest > avail) avail / widest * 0.98f else 1f
            val lines = mutableListOf<String>(); var cur = ""
            for (s in parts) {
                val cand = if (cur.isEmpty()) s else cur + SEP + s
                if (cur.isEmpty() || measure("$cand ·") * k <= avail) cur = cand else { lines += "$cur ·"; cur = s }
            }
            if (cur.isNotEmpty()) lines += cur
            return k to lines
        }
    }
}
