package io.github.chochb.hapanel

import android.graphics.Typeface
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Uhr (clock). */
object ClockCard : CardType {
    override val types = setOf("clock")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "clock" to """
            {
              "keys": [
                "clock_size",
                "clock_style",
                "show_seconds",
                "no_background",
                "date_format"
              ],
              "superfluous": [
                "face_style",
                "border",
                "ticks",
                "seconds_motion"
              ],
              "values": {
                "clock_style": {
                  "allowed": [
                    "digital"
                  ],
                  "partial": [
                    "analog"
                  ],
                  "message": "Analoguhr erscheint auf dem Display digital"
                },
                "date_format": {
                  "items": [
                    "weekday-short",
                    "weekday-long",
                    "day-numeric",
                    "day-2-digit",
                    "month-short",
                    "month-long",
                    "month-numeric",
                    "month-2-digit",
                    "year-numeric",
                    "year-2-digit"
                  ],
                  "message": "dieser Datumsteil fehlt auf dem Display"
                }
              }
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? = clock(card, p)

    private val DATE_PART = mapOf(
        "weekday-short" to "EEE", "weekday-long" to "EEEE", "day-numeric" to "d.", "day-2-digit" to "dd.",
        "month-short" to "MMM", "month-long" to "MMMM", "month-numeric" to "M.", "month-2-digit" to "MM.",
        "year-numeric" to "yyyy", "year-2-digit" to "yy",
    )

    private fun clock(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val size = when (card.optString("clock_size")) { "medium" -> 36f; "large" -> 52f; else -> 26f }
        val fmt = if (card.optBoolean("show_seconds")) "HH:mm:ss" else "HH:mm"
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            if (!card.optBoolean("no_background")) background = cardBg(ctx)
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
        }
        col.addView(TextClock(ctx).apply {
            format24Hour = fmt; format12Hour = fmt; textSize = size; setTextColor(C.TEXT); includeFontPadding = false
        })
        val parts = card.optJSONArray("date_format").toList().mapNotNull { DATE_PART[it] }
        if (parts.isNotEmpty()) {
            val df = parts.joinToString(" ")
            col.addView(TextClock(ctx).apply { format24Hour = df; format12Hour = df; textSize = 12f; setTextColor(C.DIM) })
        }
        return col
    }
}
