package io.github.chochb.hapanel

import android.icu.text.DateTimePatternGenerator
import android.icu.text.SimpleDateFormat
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONObject

/**
 * Uhr (clock) wie hui-clock-card, digital oder analog ([AnalogClock]): Zeitformat (12/24/Sprache/System), Zeitzone, Titel,
 * Datum als Vorlage (short … full, iso) oder aus Einzelteilen mit Trennern.
 * Formate kommen aus den Sprachdaten (ICU/CLDR) – dieselbe Quelle wie Intl im Browser.
 */
object ClockCard : CardType {
    override val types = setOf("clock")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "clock" to """
            {
              "keys": [
                "title",
                "clock_size",
                "clock_style",
                "show_seconds",
                "no_background",
                "date_format",
                "time_format",
                "time_zone",
                "face_style",
                "border",
                "ticks",
                "seconds_motion"
              ],
              "values": {
                "clock_style": {
                  "allowed": [
                    "digital",
                    "analog"
                  ]
                },
                "face_style": {
                  "allowed": [
                    "markers",
                    "numbers",
                    "numbers_upright",
                    "roman",
                    "roman_upright"
                  ]
                },
                "ticks": {
                  "allowed": [
                    "none",
                    "quarter",
                    "hour",
                    "minute"
                  ]
                },
                "seconds_motion": {
                  "allowed": [
                    "continuous",
                    "tick"
                  ]
                },
                "time_format": {
                  "allowed": [
                    "12",
                    "24",
                    12,
                    24,
                    "language",
                    "system"
                  ]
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
                    "year-2-digit",
                    "separator-dash",
                    "separator-slash",
                    "separator-dot",
                    "separator-comma",
                    "separator-new-line"
                  ],
                  "message": {"en": "this date part is missing on the display", "de": "dieser Datumsteil fehlt auf dem Display"}
                }
              }
            }
        """.trimIndent(),
    )

    override fun create(card: JSONObject, p: Panel): View? = clock(card, p)

    /** Datumsteil -> ICU-Skelett (wie Intl-Optionen der HA-Karte). */
    private val SKELETON = mapOf(
        "weekday-short" to "EEE", "weekday-long" to "EEEE", "day-numeric" to "d", "day-2-digit" to "dd",
        "month-short" to "MMM", "month-long" to "MMMM", "month-numeric" to "M", "month-2-digit" to "MM",
        "year-numeric" to "y", "year-2-digit" to "yy",
    )
    private val SEPARATOR = mapOf(
        "separator-dash" to "-", "separator-slash" to "/", "separator-dot" to ".",
        "separator-comma" to ", ", "separator-new-line" to "\n",
    )
    private val PRESET = mapOf(
        "short" to android.icu.text.DateFormat.SHORT, "medium" to android.icu.text.DateFormat.MEDIUM,
        "long" to android.icu.text.DateFormat.LONG, "full" to android.icu.text.DateFormat.FULL,
    )

    /** 12-Stunden-Anzeige? Kartenwert vor Profilwert (HA: time_format), Standard „language“. */
    private fun use12h(card: JSONObject, p: Panel): Boolean =
        when (card.opt("time_format")?.toString()?.ifEmpty { null } ?: I18n.timeFormat) {
            "12" -> true
            "24" -> false
            "system" -> !android.text.format.DateFormat.is24HourFormat(p.act)
            else -> {
                val pat = (android.icu.text.DateFormat.getTimeInstance(android.icu.text.DateFormat.SHORT, I18n.locale) as? SimpleDateFormat)?.toPattern().orEmpty()
                pat.contains('h') || pat.contains('K')
            }
        }

    /** Zeitzone: Karte, sonst Profil („server“ = Zeitzone von HA), sonst die des Displays (null). */
    private fun zone(card: JSONObject): String? =
        card.optString("time_zone").ifEmpty { null } ?: if (I18n.timeZoneMode == "server") I18n.serverTimeZone else null

    /** Android-Datumsmuster für date_format (Vorlage oder Teile), null = kein Datum. */
    internal fun datePattern(df: Any?): String? {
        val loc = I18n.locale
        if (df is String) {
            if (df == "iso") return "yyyy-MM-dd"
            val style = PRESET[df] ?: return null
            return (android.icu.text.DateFormat.getDateInstance(style, loc) as? SimpleDateFormat)?.toPattern()?.let(::fixYear)
        }
        val parts = (df as? org.json.JSONArray).toList()
        if (parts.isEmpty()) return null
        val gen = DateTimePatternGenerator.getInstance(loc)
        val sb = StringBuilder()
        var prevValue = false
        for (part in parts) {
            val sep = SEPARATOR[part]
            if (sep != null) { sb.append(sep); prevValue = false; continue }
            val sk = SKELETON[part] ?: continue
            if (prevValue) sb.append(' ')
            sb.append(gen.getBestPattern(sk))
            prevValue = true
        }
        return fixYear(sb.toString()).ifEmpty { null }
    }

    /** ICU „y“ = volles Jahr, Android-TextClock macht daraus zweistellig: außerhalb von '…' auf „yyyy“ setzen („yy“ bleibt). */
    private fun fixYear(p: String): String {
        val sb = StringBuilder(); var quoted = false; var i = 0
        while (i < p.length) {
            val ch = p[i]
            if (ch == '\'') { quoted = !quoted; sb.append(ch); i++; continue }
            if (!quoted && ch == 'y') {
                var n = 0; while (i < p.length && p[i] == 'y') { n++; i++ }
                sb.append(if (n == 2) "yy" else "yyyy"); continue
            }
            sb.append(ch); i++
        }
        return sb.toString()
    }

    private fun clock(card: JSONObject, p: Panel): View {
        val ctx = p.act
        val sz = card.optString("clock_size")
        val big = sz == "medium" || sz == "large"
        val timeSize = when (sz) { "medium" -> 36f; "large" -> 52f; else -> 26f }
        val subSize = when (sz) { "medium" -> 18f; "large" -> 26f; else -> timeSize }
        val dateSize = when (sz) { "medium" -> 18f; "large" -> 24f; else -> 12f }
        val h12 = use12h(card, p)
        val tz = zone(card)
        // Monats-/Tagesnamen nimmt TextClock aus Locale.getDefault() – die setzt I18n auf die App-Sprache.
        fun tc(fmt: String, size: Float, color: Int) = TextClock(ctx).apply {
            format24Hour = fmt; format12Hour = fmt; textSize = size; setTextColor(color); includeFontPadding = false
            if (tz != null) timeZone = tz
        }
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            if (!card.optBoolean("no_background")) background = cardBg(ctx)
            setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
        }
        card.optString("title").ifEmpty { null }?.let { t ->
            col.addView(TextView(ctx).apply { text = t; textSize = 13f; setTextColor(C.DIM); gravity = Gravity.CENTER })
        }
        if (card.optString("clock_style") == "analog") {
            // Zifferblatt (100) darf über den Innenabstand ragen; beschnitten wird wie in HA erst am Kartenrand
            col.clipToPadding = false
            col.addView(AnalogClock(ctx, card, tz, datePattern(card.opt("date_format"))))
            return col
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val secs = card.optBoolean("show_seconds")
        // Kleine Uhr: alles in einer Größe; mittel/groß: Sekunden und AM/PM kleiner (wie HA).
        if (!big) {
            row.addView(tc((if (h12) "h:mm" else "HH:mm") + (if (secs) ":ss" else "") + (if (h12) " a" else ""), timeSize, C.TEXT))
        } else {
            row.addView(tc(if (h12) "h:mm" else "HH:mm", timeSize, C.TEXT))
            if (secs) row.addView(tc(":ss", subSize, C.TEXT))
            if (h12) row.addView(tc("a", subSize, C.TEXT).apply { setPadding(ctx.dpi(4), 0, 0, 0) })
        }
        col.addView(row)
        datePattern(card.opt("date_format"))?.let { df ->
            col.addView(tc(df, dateSize, C.DIM).apply { gravity = Gravity.CENTER })
        }
        return col
    }
}
