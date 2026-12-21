package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.TextPaint
import android.text.style.MetricAffectingSpan

/**
 * TypefaceSpan(Typeface) gibt es erst ab Android 9 (API 28). Auf Android 7/8 (X2, NSPanel …)
 * wirft der Konstruktor NoSuchMethodError und die App stürzt ab (Int#60-Diagnose 20.12.).
 * Diese Span setzt die Schrift auf allen Versionen.
 */
class TypefaceSpanCompat(private val tf: Typeface) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) { tp.typeface = tf }
    override fun updateMeasureState(tp: TextPaint) { tp.typeface = tf }
}
