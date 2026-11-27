package io.github.chochb.hapanel

import java.text.SimpleDateFormat
import java.util.Calendar
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Achsen wie ECharts in HA (ha-chart-base): Werteachse mit splitNumber 5 und ECharts-nice (gerundet 1/2/3/5/10),
 * Zeitachse mit vollen Stunden, Mitternacht als Datum („21. Nov.“), sonst „4:00“.
 */
object ChartAxis {
    /** ECharts numberUtil.nice(val, round = true). */
    fun nice(v: Double): Double {
        val x = if (v <= 0) 1.0 else v
        val exp = floor(log10(x))
        val p = 10.0.pow(exp)
        val f = x / p
        val nf = when { f < 1.5 -> 1.0; f < 2.5 -> 2.0; f < 4 -> 3.0; f < 7 -> 5.0; else -> 10.0 }
        return nf * p
    }

    /** Schrittweite der Werteachse (splitNumber 5). */
    fun step(range: Double, split: Int = 5): Double = nice((if (range <= 0) 1.0 else range) / split)

    /** Beschriftungen der Zeitachse (Zeitpunkt ms, Text) zwischen t0 und t1; höchstens maxLabels. */
    fun timeTicks(t0: Long, t1: Long, maxLabels: Int, is24: Boolean): List<Pair<Long, String>> {
        val span = (t1 - t0).toDouble()
        val out = ArrayList<Pair<Long, String>>()
        val day = SimpleDateFormat("d. MMM", I18n.locale)
        if (span <= 2.5 * 86400_000) {
            val steps = intArrayOf(1, 2, 3, 4, 6, 12, 24)
            val fit = steps.filter { span / (it * 3600_000.0) <= maxLabels }
            // größter Schritt mit mindestens 5 Teilen (ECharts splitNumber 5), sonst der kleinste, der passt
            val stepH = fit.lastOrNull { span / (it * 3600_000.0) >= 5 } ?: fit.firstOrNull() ?: 24
            val hm = SimpleDateFormat(if (is24) "H:mm" else "h a", I18n.locale)
            val cal = Calendar.getInstance().apply { timeInMillis = t0; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            if (cal.timeInMillis < t0) cal.add(Calendar.HOUR_OF_DAY, 1)
            while (cal.get(Calendar.HOUR_OF_DAY) % stepH != 0) cal.add(Calendar.HOUR_OF_DAY, 1)
            while (cal.timeInMillis <= t1) {
                val mid = cal.get(Calendar.HOUR_OF_DAY) == 0
                out += cal.timeInMillis to (if (mid) day.format(cal.time) else hm.format(cal.time))
                cal.add(Calendar.HOUR_OF_DAY, stepH)
            }
        } else {
            val days = span / 86400_000
            val stepD = intArrayOf(1, 2, 3, 7, 14, 30, 61, 91).firstOrNull { days / it <= maxLabels } ?: 182
            val f = SimpleDateFormat(if (stepD >= 30) "MMM" else "d. MMM", I18n.locale)
            val cal = Calendar.getInstance().apply { timeInMillis = t0; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
            if (cal.timeInMillis < t0) cal.add(Calendar.DAY_OF_MONTH, 1)
            while (cal.timeInMillis <= t1) {
                out += cal.timeInMillis to f.format(cal.time)
                cal.add(Calendar.DAY_OF_MONTH, stepD)
            }
        }
        return out
    }
}
