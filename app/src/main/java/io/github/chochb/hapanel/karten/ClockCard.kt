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
    // hui-clock-card getGridOptions (HA 2026.12): digital small 1 Reihe, medium/large 2; analog small 2, medium 3, large 4; 6 Spalten
    override fun defaultSize(card: JSONObject): SectionGrid.LP {
        val size = card.optString("clock_size")
        val rows = if (card.optString("clock_style") == "analog") when (size) { "medium" -> 3; "large" -> 4; else -> 2 }
            else when (size) { "medium", "large" -> 2; else -> 1 }
        return SectionGrid.LP(6, rows)
    }
    override fun minSize(card: JSONObject): SectionGrid.LP {
        val size = card.optString("clock_size"); val t = card.optString("title").isNotEmpty()
        return if (card.optString("clock_style") == "analog") when (size) { "medium" -> SectionGrid.LP(5, if (t) 4 else 3); "large" -> SectionGrid.LP(6, if (t) 5 else 4); else -> SectionGrid.LP(2, if (t) 3 else 2) }
            else when (size) { "medium" -> SectionGrid.LP(4, if (t) 2 else 1); "large" -> SectionGrid.LP(6, 2); else -> SectionGrid.LP(3, 1) }
    }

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

    /** ab 2.33b3 (Schoner-Uhr): Datumsteile als ein ICU-Skelett („EEEE d MMMM“ → „Samstag, 5. Dezember“), null = kein Datum. */
    internal fun partsPattern(parts: List<String>): String? {
        val sk = parts.mapNotNull { SKELETON[it] }.joinToString("")
        if (sk.isEmpty()) return null
        return fixYear(DateTimePatternGenerator.getInstance(I18n.locale).getBestPattern(sk)).ifEmpty { null }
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
        // Größen wie hui-clock-card-digital (HA 2026.11): Zeit klein 2xl / mittel 48 / groß 64 (× Schriftskala),
        // Sekunden und AM/PM xs / l / 2xl, Datum s / l / 2xl
        val timeSize = when (sz) {
            "medium" -> Theme.fs("var(--ha-clock-card-digital-font-size-medium, calc(48px * var(--ha-font-size-scale)))", 48f)
            "large" -> Theme.fs("var(--ha-clock-card-digital-font-size-large, calc(64px * var(--ha-font-size-scale)))", 64f)
            else -> Theme.fs("var(--ha-clock-card-digital-font-size-small, var(--ha-font-size-2xl))", 24f)
        }
        val subSize = when (sz) { "medium" -> Theme.fs("l", 16f); "large" -> Theme.fs("2xl", 24f); else -> Theme.fs("xs", 10f) }
        val subGap = when (sz) { "medium" -> 6; "large" -> 8; else -> 4 }
        val dateSize = when (sz) { "medium" -> Theme.fs("l", 16f); "large" -> Theme.fs("2xl", 24f); else -> Theme.fs("s", 12f) }
        val h12 = use12h(card, p)
        val tz = zone(card)
        // Monats-/Tagesnamen nimmt TextClock aus Locale.getDefault() – die setzt I18n auf die App-Sprache.
        fun tc(fmt: String, size: Float, color: Int) = TextClock(ctx).apply {
            format24Hour = fmt; format12Hour = fmt; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size); setTextColor(color); includeFontPadding = false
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
        // Raster wie HA: Stunde:Minute groß (medium), rechts daneben oben die Sekunden (40 %), unten AM/PM (60 %)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val secs = card.optBoolean("show_seconds")
        val weight = Theme.typeface(Theme.fw("medium", 500))
        row.addView(tc(if (h12) "h:mm" else "HH:mm", timeSize, C.TEXT).apply { typeface = weight })
        if (secs || h12) {
            val side = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            side.addView(tc("ss", subSize, HaUi.alpha(C.TEXT, 0.4f)).apply { typeface = weight; visibility = if (secs) View.VISIBLE else View.INVISIBLE }, LinearLayout.LayoutParams(WRAP, WRAP))
            side.addView(View(ctx), LinearLayout.LayoutParams(0, 0, 1f))
            if (h12) side.addView(tc("a", subSize, HaUi.alpha(C.TEXT, 0.6f)).apply { typeface = weight }, LinearLayout.LayoutParams(WRAP, WRAP))
            row.addView(side, LinearLayout.LayoutParams(WRAP, MATCH).apply { marginStart = ctx.dpi(subGap) })
        }
        col.addView(row)
        datePattern(card.opt("date_format"))?.let { df ->
            col.addView(tc(df, dateSize, HaUi.alpha(C.TEXT, 0.8f)).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.space(1) })
        }
        return col
    }
}
