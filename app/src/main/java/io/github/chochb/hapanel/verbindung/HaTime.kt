package io.github.chochb.hapanel

import android.icu.text.DateTimePatternGenerator
import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction as D
import android.icu.text.SimpleDateFormat
import android.icu.util.Calendar
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Time and date display exactly like the HA frontend (ab 3.3.2b9): one place for every card.
 *
 * Mirrors home-assistant/frontend src/common/datetime (format_date, format_time, format_date_time, absolute_time,
 * relative_time, relative_date, use_am_pm, resolve-time-zone, first_weekday), src/common/util/select-unit and
 * new Date()/parseISO parsing. Profile settings come from frontend/get_user_data "language" (time_format,
 * date_format, date_format_custom, first_weekday, time_zone) plus the server time zone.
 *
 * Absolute formats use the same ICU skeletons that V8 builds from the Intl.DateTimeFormat options
 * (hour cycle letter in the skeleton, DateTimePatternGenerator with MATCH_HOUR_FIELD_LENGTH), so "8:05" in
 * German and "08:05" in English with a 24-hour profile come out as in the browser.
 */
object HaTime {
    enum class Unit { SECOND, MINUTE, HOUR, DAY, WEEK, MONTH, YEAR }
    enum class Style { LONG, SHORT, NARROW }
    data class Diff(val value: Long, val unit: Unit)

    // --- Profile (FrontendLocaleData) --------------------------------------------------------------------------

    /** language|system|DMY|MDY|YMD|custom */
    @Volatile var dateFormat: String = "language"
    /** Pattern for date_format custom, e.g. "YYYY-MM-DD". */
    @Volatile var dateFormatCustom: String? = null
    /** language|monday…sunday */
    @Volatile var firstWeekday: String = "language"

    /** HA core version ("2026.12.2"): the frontend changed date-only states in 2027.1. */
    @Volatile var haVersion: String = ""

    /** Frontend 2027.1+: date states numeric in UTC, date sensors with hui-timestamp-display date-only. */
    val dateStates2027: Boolean get() = Regex("""^(\d{4})\.(\d+)""").find(haVersion)?.destructured
        ?.let { (y, m) -> y.toInt() * 100 + m.toInt() >= 202701 } ?: false

    /** Takes over the profile values from the "language" user data (null = defaults). */
    fun applyProfile(v: org.json.JSONObject?) {
        dateFormat = v?.optString("date_format").orEmpty().ifEmpty { "language" }
        dateFormatCustom = v?.optString("date_format_custom")?.ifEmpty { null }
        firstWeekday = v?.optString("first_weekday").orEmpty().ifEmpty { "language" }
        patterns.clear()
    }

    /** Language of all formats = HA language (locale.language). */
    val locale: Locale get() = I18n.locale

    /** resolveTimeZone: server zone if the profile says so (and it is known), otherwise the display's zone. */
    fun zone(): ZoneId {
        if (I18n.timeZoneMode == "server") I18n.serverTimeZone?.let { z -> runCatching { return ZoneId.of(z) } }
        return ZoneId.systemDefault()
    }

    /** Zone of the server (HassConfig.time_zone), display zone if unknown. */
    fun serverZone(): ZoneId = I18n.serverTimeZone?.let { z -> runCatching { ZoneId.of(z) }.getOrNull() } ?: ZoneId.systemDefault()

    /** useAmPm: profile 12/24, otherwise the language (or Android setting for "system"). */
    fun amPm(): Boolean = !I18n.is24()

    /** firstWeekdayIndex as java DayOfWeek. */
    fun firstDayOfWeek(loc: Locale = locale, setting: String = firstWeekday): DayOfWeek = when (setting) {
        "language" -> languageFirstDay(loc)
        "monday" -> DayOfWeek.MONDAY; "tuesday" -> DayOfWeek.TUESDAY; "wednesday" -> DayOfWeek.WEDNESDAY
        "thursday" -> DayOfWeek.THURSDAY; "friday" -> DayOfWeek.FRIDAY; "saturday" -> DayOfWeek.SATURDAY
        "sunday" -> DayOfWeek.SUNDAY
        else -> DayOfWeek.MONDAY
    }

    private fun languageFirstDay(loc: Locale): DayOfWeek {
        // Intl.Locale(language).weekInfo.firstDay: the region comes from the likely subtags (de → DE, en → US)
        val ul = ULocale.addLikelySubtags(ULocale.forLocale(loc))
        val d = Calendar.getInstance(ul).firstDayOfWeek   // 1 = Sunday … 7 = Saturday
        return DayOfWeek.of(if (d == Calendar.SUNDAY) 7 else d - 1)
    }

    // --- Parsing ---------------------------------------------------------------------------------------------

    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:[.,](\d{1,9}))?)?\s*(Z|z|[+-]\d{2}(?::?\d{2})?)?)?$""")

    /**
     * ISO timestamp like `new Date(s)` in the browser: with or without "T", with or without seconds, fractions
     * and zone; without zone = local time of the display; date only = midnight UTC.
     * [dateOnlyLocal] = date-fns parseISO (ha-relative-time with a string): date only = local midnight.
     */
    fun parse(s: String?, dateOnlyLocal: Boolean = false, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val m = ISO.matchEntire(s?.trim() ?: return null) ?: return null
        val g = m.groupValues
        return try {
            val date = LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt())
            if (g[4].isEmpty()) return date.atStartOfDay(if (dateOnlyLocal) zone else ZoneOffset.UTC).toInstant()
            val nanos = if (g[7].isEmpty()) 0 else g[7].padEnd(9, '0').toInt()
            val t = LocalDateTime.of(date, LocalTime.of(g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt(), nanos))
            when (val z = g[8]) {
                "" -> t.atZone(zone).toInstant()
                "Z", "z" -> t.toInstant(ZoneOffset.UTC)
                else -> {
                    val sign = if (z[0] == '-') -1 else 1
                    val digits = z.substring(1).replace(":", "")
                    val h = digits.substring(0, 2).toInt(); val mi = if (digits.length >= 4) digits.substring(2, 4).toInt() else 0
                    t.toInstant(ZoneOffset.ofHoursMinutes(sign * h, sign * mi))
                }
            }
        } catch (e: DateTimeException) { null } catch (e: NumberFormatException) { null }
    }

    /** [parse] in epoch milliseconds. */
    fun parseMs(s: String?, dateOnlyLocal: Boolean = false): Long? = parse(s, dateOnlyLocal)?.toEpochMilli()

    /** isDate: "YYYY-MM-DD" only. */
    fun isDate(s: String?): Boolean = s != null && Regex("""^\d{4}-(0[1-9]|1[0-2])-([12]\d|0[1-9]|3[01])$""").matches(s)

    // --- Relative ------------------------------------------------------------------------------------------

    /** select-unit.ts selectUnit with DEFAULT_THRESHOLDS; calendar steps in the display's zone (browser local). */
    fun selectUnit(from: Instant, to: Instant, zone: ZoneId = ZoneId.systemDefault(), firstDay: DayOfWeek = firstDayOfWeek()): Diff {
        val secs = (from.toEpochMilli() - to.toEpochMilli()) / 1000.0
        if (Math.abs(secs) < 59) return Diff(Math.round(secs), Unit.SECOND)
        val mins = secs / 60
        if (Math.abs(mins) < 59) return Diff(Math.round(mins), Unit.MINUTE)
        val hours = secs / 3600
        if (Math.abs(hours) < 22) return Diff(Math.round(hours), Unit.HOUR)
        val fromDate = from.atZone(zone).toLocalDate()
        val toDate = to.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(toDate, fromDate)
        if (days == 0L) return Diff(Math.round(hours), Unit.HOUR)
        if (Math.abs(days) < 5) return Diff(days, Unit.DAY)
        return calendarUnits(fromDate, toDate, days, firstDay)
    }

    /** Week/month/year part shared by selectUnit and relativeDate. */
    private fun calendarUnits(fromDate: LocalDate, toDate: LocalDate, days: Long, firstDay: DayOfWeek): Diff {
        val fromWeek = fromDate.with(TemporalAdjusters.previousOrSame(firstDay))
        val toWeek = toDate.with(TemporalAdjusters.previousOrSame(firstDay))
        val weeks = ChronoUnit.DAYS.between(toWeek, fromWeek) / 7
        if (weeks == 0L) return Diff(days, Unit.DAY)
        if (Math.abs(weeks) < 4) return Diff(weeks, Unit.WEEK)
        val years = (fromDate.year - toDate.year).toLong()
        val months = years * 12 + fromDate.monthValue - toDate.monthValue
        if (months == 0L) return Diff(weeks, Unit.WEEK)
        return if (Math.abs(months) < 11 || years == 0L) Diff(months, Unit.MONTH) else Diff(years, Unit.YEAR)
    }

    /**
     * relativeTime / ha-relative-time: "vor 5 Minuten", "gestern", "in 3 Tagen", "letzte Woche" …
     * [includeTense] false = only the amount ("5 Minuten", hui-timestamp-display "total").
     */
    fun relative(from: Instant, to: Instant = Instant.now(), style: Style = Style.LONG, capitalize: Boolean = false,
                 includeTense: Boolean = true, loc: Locale = locale): String {
        val d = selectUnit(from, to, ZoneId.systemDefault(), firstDayOfWeek(loc))
        val s = if (includeTense) formatRelative(d, style, loc) else formatAmount(d, style, loc)
        return if (capitalize) cap(s, loc) else s
    }

    fun relative(epochMs: Long, style: Style = Style.LONG, capitalize: Boolean = false): String =
        relative(Instant.ofEpochMilli(epochMs), style = style, capitalize = capitalize)

    /** ha-relative-time with a string datetime (parseISO); empty/invalid = "never". */
    fun relative(iso: String?, style: Style = Style.LONG, capitalize: Boolean = false): String? =
        parse(iso, dateOnlyLocal = true)?.let { relative(it, style = style, capitalize = capitalize) }

    /** relative_date.ts relativeDate: calendar day (no time) relative to today in the profile zone. */
    fun relativeDate(date: LocalDate, today: LocalDate = LocalDate.now(zone()), style: Style = Style.LONG,
                     capitalize: Boolean = false, loc: Locale = locale): String {
        val days = ChronoUnit.DAYS.between(today, date)
        val d = if (Math.abs(days) < 5) Diff(days, Unit.DAY) else calendarUnits(date, today, days, firstDayOfWeek(loc))
        val s = formatRelative(d, style, loc)
        return if (capitalize) cap(s, loc) else s
    }

    /** capitalizeFirstLetter */
    fun cap(s: String, loc: Locale = locale): String = s.replaceFirstChar { it.uppercase(loc) }

    private fun icuStyle(s: Style) = when (s) {
        Style.LONG -> RelativeDateTimeFormatter.Style.LONG
        Style.SHORT -> RelativeDateTimeFormatter.Style.SHORT
        Style.NARROW -> RelativeDateTimeFormatter.Style.NARROW
    }

    private val relFormatters = ConcurrentHashMap<String, RelativeDateTimeFormatter>()

    /** Intl.RelativeTimeFormat(language, { numeric: "auto", style }).format(value, unit) */
    fun formatRelative(d: Diff, style: Style = Style.LONG, loc: Locale = locale): String {
        val f = relFormatters.getOrPut("${loc.toLanguageTag()}|$style") {
            RelativeDateTimeFormatter.getInstance(ULocale.forLocale(loc), null, icuStyle(style), android.icu.text.DisplayContext.CAPITALIZATION_NONE)
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val u = when (d.unit) {
                Unit.SECOND -> RelativeDateTimeFormatter.RelativeDateTimeUnit.SECOND
                Unit.MINUTE -> RelativeDateTimeFormatter.RelativeDateTimeUnit.MINUTE
                Unit.HOUR -> RelativeDateTimeFormatter.RelativeDateTimeUnit.HOUR
                Unit.DAY -> RelativeDateTimeFormatter.RelativeDateTimeUnit.DAY
                Unit.WEEK -> RelativeDateTimeFormatter.RelativeDateTimeUnit.WEEK
                Unit.MONTH -> RelativeDateTimeFormatter.RelativeDateTimeUnit.MONTH
                Unit.YEAR -> RelativeDateTimeFormatter.RelativeDateTimeUnit.YEAR
            }
            return f.format(d.value.toDouble(), u)
        }
        return formatRelativeLegacy(f, d)
    }

    /** Android 7/8 (ICU without RelativeDateTimeUnit): numeric auto by hand. */
    private fun formatRelativeLegacy(f: RelativeDateTimeFormatter, d: Diff): String {
        val v = d.value
        val abs = when (d.unit) {
            Unit.DAY -> RelativeDateTimeFormatter.AbsoluteUnit.DAY; Unit.WEEK -> RelativeDateTimeFormatter.AbsoluteUnit.WEEK
            Unit.MONTH -> RelativeDateTimeFormatter.AbsoluteUnit.MONTH; Unit.YEAR -> RelativeDateTimeFormatter.AbsoluteUnit.YEAR
            else -> null
        }
        val word: String? = runCatching {
            when {
                d.unit == Unit.SECOND && v == 0L -> f.format(D.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
                abs != null && v == 0L -> f.format(D.THIS, abs)
                abs != null && v == 1L -> f.format(D.NEXT, abs)
                abs != null && v == -1L -> f.format(D.LAST, abs)
                abs == RelativeDateTimeFormatter.AbsoluteUnit.DAY && v == 2L -> f.format(D.NEXT_2, abs)
                abs == RelativeDateTimeFormatter.AbsoluteUnit.DAY && v == -2L -> f.format(D.LAST_2, abs)
                else -> null
            }
        }.getOrNull()
        if (!word.isNullOrEmpty()) return word
        val ru = when (d.unit) {
            Unit.SECOND -> RelativeDateTimeFormatter.RelativeUnit.SECONDS; Unit.MINUTE -> RelativeDateTimeFormatter.RelativeUnit.MINUTES
            Unit.HOUR -> RelativeDateTimeFormatter.RelativeUnit.HOURS; Unit.DAY -> RelativeDateTimeFormatter.RelativeUnit.DAYS
            Unit.WEEK -> RelativeDateTimeFormatter.RelativeUnit.WEEKS; Unit.MONTH -> RelativeDateTimeFormatter.RelativeUnit.MONTHS
            Unit.YEAR -> RelativeDateTimeFormatter.RelativeUnit.YEARS
        }
        return f.format(Math.abs(v).toDouble(), if (v < 0) D.LAST else D.NEXT, ru)
    }

    /** Intl.NumberFormat(language, { style: "unit", unit, unitDisplay: style }).format(|value|) */
    fun formatAmount(d: Diff, style: Style = Style.LONG, loc: Locale = locale): String {
        val width = when (style) { Style.LONG -> MeasureFormat.FormatWidth.WIDE; Style.SHORT -> MeasureFormat.FormatWidth.SHORT; Style.NARROW -> MeasureFormat.FormatWidth.NARROW }
        val u = when (d.unit) {
            Unit.SECOND -> MeasureUnit.SECOND; Unit.MINUTE -> MeasureUnit.MINUTE; Unit.HOUR -> MeasureUnit.HOUR
            Unit.DAY -> MeasureUnit.DAY; Unit.WEEK -> MeasureUnit.WEEK; Unit.MONTH -> MeasureUnit.MONTH; Unit.YEAR -> MeasureUnit.YEAR
        }
        return MeasureFormat.getInstance(ULocale.forLocale(loc), width).format(android.icu.util.Measure(Math.abs(d.value), u))
    }

    // --- Absolute ------------------------------------------------------------------------------------------

    private val patterns = ConcurrentHashMap<String, String>()

    /**
     * Intl.DateTimeFormat(language, options).format like V8: [skeleton] uses "j" for the hour, replaced by the
     * profile's hour cycle (h/H, "jj" = 2-digit), best pattern with MATCH_HOUR_FIELD_LENGTH.
     */
    fun format(epochMs: Long, skeleton: String, zone: ZoneId = zone(), loc: Locale = locale, amPm: Boolean = amPm()): String {
        val sk = skeleton.replace('j', if (amPm) 'h' else 'H')
        val key = "${loc.toLanguageTag()}|$sk"
        val ul = ULocale.forLocale(loc)
        val pat = patterns.getOrPut(key) { bestPattern(sk, ul, loc) }
        val f = SimpleDateFormat(pat, ul)
        f.timeZone = android.icu.util.TimeZone.getTimeZone(zone.id)
        // V8 (Chrome, HA companion apps) replaces the narrow no-break space before AM/PM with a normal space
        return f.format(java.util.Date(epochMs)).replace('\u202F', ' ')
    }

    /**
     * CLDR 42+ (ICU 72, V8) joins a long/full date with a time by the "atTime" pattern ("18. Dezember 2026 um 18:05");
     * older device ICU (Android 7–13) only knows "{1}, {0}". Join those cases ourselves so every display matches the browser.
     */
    private val AT_TIME = mapOf("de" to " 'um' ", "en" to " 'at' ", "fr" to " 'à' ", "nl" to " 'om' ", "es" to " 'a las' ",
        "it" to " 'alle ore' ", "pl" to " ", "sk" to " 'o' ")
    private val AT_TIME_FULL = mapOf("es" to ", ")
    private fun bestPattern(sk: String, ul: ULocale, loc: Locale): String {
        val gen = DateTimePatternGenerator.getInstance(ul)
        val timeSk = sk.filter { it in "hHkKjmsa" }; val dateSk = sk.filter { it !in "hHkKjmsa" }
        val long = dateSk.count { it == 'M' || it == 'L' } >= 4
        val glue = (if (dateSk.contains("EEEE")) AT_TIME_FULL[loc.language] else null) ?: AT_TIME[loc.language]
        if (timeSk.isEmpty() || dateSk.isEmpty() || !long || glue == null) return gen.getBestPattern(sk, DateTimePatternGenerator.MATCH_HOUR_FIELD_LENGTH)
        return gen.getBestPattern(dateSk, DateTimePatternGenerator.MATCH_HOUR_FIELD_LENGTH) + glue +
            gen.getBestPattern(timeSk, DateTimePatternGenerator.MATCH_HOUR_FIELD_LENGTH)
    }

    /** Intl.DateTimeFormat.formatRange (FullCalendar titles): "15.–21. Dez. 2026". */
    fun formatRange(startMs: Long, endMs: Long, skeleton: String, zone: ZoneId = zone(), loc: Locale = locale): String {
        val f = android.icu.text.DateIntervalFormat.getInstance(skeleton.replace('j', if (amPm()) 'h' else 'H'), ULocale.forLocale(loc))
        f.timeZone = android.icu.util.TimeZone.getTimeZone(zone.id)
        return f.format(android.icu.util.DateInterval(startMs, endMs)).replace('\u202F', ' ')
    }

    private fun hour(amPm: Boolean, twoDigitIn24: Boolean) = if (amPm || !twoDigitIn24) "j" else "jj"

    // format_time.ts
    /** 9:15 PM || 21:15 */
    fun time(ms: Long, zone: ZoneId = zone()) = format(ms, "jmm", zone)
    /** 9:15:24 PM || 21:15:24 */
    fun timeWithSeconds(ms: Long, zone: ZoneId = zone()) = format(ms, hour(amPm(), true) + "mmss", zone)
    /** Tuesday 7:00 PM || Tuesday 19:00 */
    fun timeWeekday(ms: Long, zone: ZoneId = zone()) = format(ms, "EEEE" + hour(amPm(), true) + "mm", zone)
    /** 21:15 (always 24 h) */
    fun time24h(ms: Long, zone: ZoneId = zone()) = format(ms, "Hmm", zone, Locale.UK, amPm = false)

    // format_date.ts
    /** Tuesday, August 10 */
    fun dateWeekdayDay(ms: Long, zone: ZoneId = zone()) = format(ms, "EEEEMMMMd", zone)
    /** August 10, 2021 */
    fun date(ms: Long, zone: ZoneId = zone()) = format(ms, "yMMMMd", zone)
    /** Aug 10, 2021 */
    fun dateShort(ms: Long, zone: ZoneId = zone()) = format(ms, "yMMMd", zone)
    /** Aug 10 */
    fun dateVeryShort(ms: Long, zone: ZoneId = zone()) = format(ms, "MMMd", zone)
    /** August 2021 */
    fun dateMonthYear(ms: Long, zone: ZoneId = zone()) = format(ms, "yMMMM", zone)
    /** August */
    fun dateMonth(ms: Long, zone: ZoneId = zone()) = format(ms, "MMMM", zone)
    /** Aug */
    fun dateMonthShort(ms: Long, zone: ZoneId = zone()) = format(ms, "MMM", zone)
    /** 2021 */
    fun dateYear(ms: Long, zone: ZoneId = zone()) = format(ms, "y", zone)
    /** Monday */
    fun dateWeekday(ms: Long, zone: ZoneId = zone()) = format(ms, "EEEE", zone)
    /** Mon */
    fun dateWeekdayShort(ms: Long, zone: ZoneId = zone()) = format(ms, "EEE", zone)
    /** Mon, Aug 10 */
    fun dateWeekdayVeryShortDate(ms: Long, zone: ZoneId = zone()) = format(ms, "EEEMMMd", zone)
    /** Mon, Aug 10, 2021 */
    fun dateWeekdayShortDate(ms: Long, zone: ZoneId = zone()) = format(ms, "EEEyMMMd", zone)

    /** 10/08/2021 in the profile's date_format (language/system/DMY/MDY/YMD/custom). */
    fun dateNumeric(ms: Long, zone: ZoneId = zone(), setting: String = dateFormat, custom: String? = dateFormatCustom): String {
        if (setting == "custom") customParts(custom)?.let { parts ->
            return parts.joinToString("") { p -> CUSTOM_TOKENS[p]?.let { format(ms, it, zone) } ?: p }
        }
        if (setting == "system") return format(ms, "yMd", zone, systemLocale())
        if (setting !in setOf("DMY", "MDY", "YMD")) return format(ms, "yMd", zone)
        return reorderNumeric(formatParts(ms, "yMd", zone), setting, locale.language)
    }

    /** Intl formatToParts: (type, value) with type day|month|year|literal|… */
    fun formatParts(epochMs: Long, skeleton: String, zone: ZoneId = zone(), loc: Locale = locale): List<Pair<String, String>> {
        val ul = ULocale.forLocale(loc)
        val pat = patterns.getOrPut("${loc.toLanguageTag()}|$skeleton") { DateTimePatternGenerator.getInstance(ul).getBestPattern(skeleton, DateTimePatternGenerator.MATCH_HOUR_FIELD_LENGTH) }
        val f = SimpleDateFormat(pat, ul)
        f.timeZone = android.icu.util.TimeZone.getTimeZone(zone.id)
        val it = f.formatToCharacterIterator(java.util.Date(epochMs))
        val out = mutableListOf<Pair<String, String>>()
        var c = it.first()
        while (c != java.text.CharacterIterator.DONE) {
            val end = it.runLimit
            val type = when (it.attributes.keys.firstOrNull()) {
                android.icu.text.DateFormat.Field.DAY_OF_MONTH -> "day"
                android.icu.text.DateFormat.Field.MONTH -> "month"
                android.icu.text.DateFormat.Field.YEAR -> "year"
                null -> "literal"
                else -> "other"
            }
            val sb = StringBuilder()
            while (it.index < end) { sb.append(c); c = it.next() }
            out += type to sb.toString().replace('\u202F', ' ')
        }
        return out
    }

    /** formatDateNumeric DMY/MDY/YMD: parts of the language format, first literal as separator, trailing literal kept. */
    fun reorderNumeric(parts: List<Pair<String, String>>, setting: String, language: String): String {
        fun part(t: String) = parts.firstOrNull { it.first == t }?.second ?: ""
        val literal = part("literal")
        var last = parts.lastOrNull()?.takeIf { it.first == "literal" }?.second ?: ""
        if (language == "bg" && setting == "YMD") last = ""
        val day = part("day"); val month = part("month"); val year = part("year")
        return when (setting) {
            "DMY" -> "$day$literal$month$literal$year$last"
            "MDY" -> "$month$literal$day$literal$year$last"
            else -> "$year$literal$month$literal$day$last"
        }
    }

    private val CUSTOM_TOKENS = mapOf("YYYY" to "y", "YY" to "yy", "MM" to "MM", "M" to "M", "DD" to "dd", "D" to "d")

    /** parseCustomDateFormat: tokens + separators, exactly one year, month and day. */
    fun customParts(format: String?): List<String>? {
        if (format.isNullOrEmpty()) return null
        val parts = Regex("""YYYY|YY|MM|M|DD|D|[-/. ]""").findAll(format).map { it.value }.toList()
        if (parts.joinToString("") != format) return null
        val fields = parts.mapNotNull { CUSTOM_TOKENS[it]?.first() }
        if (fields.size != 3 || fields.toSet().size != 3) return null
        return parts
    }

    private fun systemLocale(): Locale = android.content.res.Resources.getSystem().configuration.locales[0]

    // format_date_time.ts
    /** August 9, 2021, 8:23 AM */
    fun dateTime(ms: Long, zone: ZoneId = zone()) = format(ms, "yMMMMd" + hour(amPm(), true) + "mm", zone)
    /** Aug 9, 2021, 8:23 AM */
    fun shortDateTimeWithYear(ms: Long, zone: ZoneId = zone()) = format(ms, "yMMMd" + hour(amPm(), true) + "mm", zone)
    /** Aug 9, 8:23 AM */
    fun shortDateTime(ms: Long, zone: ZoneId = zone()) = format(ms, "MMMd" + hour(amPm(), true) + "mm", zone)
    /** Aug 9, 8:23:15 AM */
    fun shortDateTimeWithSeconds(ms: Long, zone: ZoneId = zone()) = format(ms, "MMMd" + hour(amPm(), true) + "mmss", zone)
    /** Aug 9, 8:23 AM, with year when not this year */
    fun shortDateTimeWithConditionalYear(ms: Long, zone: ZoneId = zone()) =
        if (Instant.ofEpochMilli(ms).atZone(zone).year == LocalDate.now(zone).year) shortDateTime(ms, zone) else shortDateTimeWithYear(ms, zone)
    /** August 9, 2021, 8:23:15 AM */
    fun dateTimeWithSeconds(ms: Long, zone: ZoneId = zone()) = format(ms, "yMMMMd" + hour(amPm(), true) + "mmss", zone)
    /** 9/8/2021, 8:23 AM */
    fun dateTimeNumeric(ms: Long, zone: ZoneId = zone()) = "${dateNumeric(ms, zone)}, ${time(ms, zone)}"

    /** absolute_time.ts: today = time, this year = short date + time, otherwise with year. */
    fun absolute(ms: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = zone()): String {
        val a = Instant.ofEpochMilli(ms).atZone(zone); val b = Instant.ofEpochMilli(now).atZone(zone)
        return when {
            a.toLocalDate() == b.toLocalDate() -> time(ms, zone)
            a.year == b.year -> shortDateTime(ms, zone)
            else -> shortDateTimeWithYear(ms, zone)
        }
    }

    /**
     * chart/axis-label.ts formatTimeLabel: label of a time axis tick for an axis spanning [minutesDifference].
     * Second = true where HA renders the label bold (month start, day start).
     */
    fun timeLabel(ms: Long, minutesDifference: Double): Pair<String, Boolean> {
        val dayDifference = minutesDifference / 60 / 24
        val local = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())   // new Date(value).getMonth() …: browser local
        return when {
            dayDifference > 88 -> if (local.monthValue == 1) dateMonthYear(ms) to true else dateMonth(ms) to false
            dayDifference > 35 -> dateVeryShort(ms) to (local.dayOfMonth == 1)
            dayDifference > 7 -> dateVeryShort(ms) to (local.dayOfMonth == 1)
            dayDifference > 2 -> dateWeekdayShort(ms) to false
            minutesDifference > 0 && minutesDifference < 5 -> timeWithSeconds(ms) to false
            local.hour == 0 && local.minute == 0 && local.second == 0 -> dateVeryShort(ms) to true
            else -> time(ms) to false
        }
    }

    // --- State display (compute_state_display.ts) -----------------------------------------------------------

    /**
     * date / input_datetime / time / sensor device_class date: time zone agnostic strings.
     * "YYYY-MM-DD HH:MM:SS" = date + time (local), "YYYY-MM-DD" = numeric date, "HH:MM[:SS]" = time.
     */
    fun dateTimeState(state: String): String? = try {
        val c = state.split(" ")
        val local = ZoneId.systemDefault()
        when {
            c.size == 2 -> parse(c.joinToString("T"))?.let { dateTime(it.toEpochMilli(), local) }
            // 2027.1: numeric date of the calendar day; 2026.12: formatDate of local midnight ("15. Dezember 2026")
            c.size == 1 && dateStates2027 && isDate(state) -> parse(state)?.let { dateNumeric(it.toEpochMilli(), ZoneOffset.UTC) }
            c.size == 1 && !dateStates2027 && state.contains('-') -> parse("${state}T00:00")?.let { date(it.toEpochMilli(), local) }
            c.size == 1 && state.contains(':') -> {
                val today = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.now().atZone(ZoneOffset.UTC))
                parse("${today}T$state")?.let { time(it.toEpochMilli(), local) }
            }
            else -> null
        }
    } catch (e: Exception) { null }

    /** Timestamp states (sensor device_class timestamp, button, scene, event …): formatDateTime. */
    fun timestampState(state: String): String? = parse(state)?.let { dateTime(it.toEpochMilli()) }

    /**
     * compute_attribute_display.ts for string attributes: timestamp (T or space) → formatDateTimeWithSeconds,
     * date only → formatDate at local midnight in the device zone, else null (ab 3.3.2rc1, Int#50).
     */
    fun attributeDisplay(v: String): String? {
        if (!Regex("""^\d{4}-(0[1-9]|1[0-2])-([12]\d|0[1-9]|3[01])""").containsMatchIn(v)) return null
        if (isDate(v)) return parse(v, dateOnlyLocal = true, zone = ZoneId.systemDefault())?.let { date(it.toEpochMilli(), ZoneId.systemDefault()) }
        if (v.length > 10 && (v[10] == 'T' || v[10] == ' ')) return parse(v)?.let { dateTimeWithSeconds(it.toEpochMilli()) }
        return null
    }

    /** const.ts TIMESTAMP_STATE_DOMAINS: the state is the time of the last use. */
    val TIMESTAMP_STATE_DOMAINS = setOf("ai_task", "button", "conversation", "event", "image", "infrared", "input_button",
        "notify", "radio_frequency", "scene", "stt", "tag", "tts", "wake_word", "datetime")

    /** sensor.ts SENSOR_TIMESTAMP_DEVICE_CLASSES */
    val SENSOR_TIMESTAMP_DEVICE_CLASSES = setOf("timestamp", "uptime")

    /** parse_date_state hasDateState: calendar day without time (2027.1+). */
    fun hasDateState(domain: String, attrs: org.json.JSONObject): Boolean = when (domain) {
        "sensor" -> attrs.optString("device_class") == "date"
        "input_datetime" -> attrs.optBoolean("has_date") && attrs.has("has_time") && !attrs.optBoolean("has_time")
        else -> domain == "date"
    }

    /**
     * state-display / render-entity-value renderState for "state": timestamp states as hui-timestamp-display
     * (time_format of the card or relative, uptime = total, capitalized). null = no timestamp state.
     */
    fun stateDisplay(domain: String, state: String, attrs: org.json.JSONObject, timeFormat: Any?): String? {
        if (state == "unavailable" || state == "unknown") return null
        val hasFormat = timeFormat != null && timeFormat != org.json.JSONObject.NULL && timeFormat.toString().isNotEmpty()
        if (dateStates2027 && hasFormat && hasDateState(domain, attrs) && isDate(state))
            return parse(state)?.let { timestampDisplay(it, timeFormat, dateOnly = true, capitalize = true) }
        val dc = attrs.optString("device_class")
        val isTs = (domain == "sensor" && dc in SENSOR_TIMESTAMP_DEVICE_CLASSES) || domain in TIMESTAMP_STATE_DOMAINS
        if (!isTs) return null
        val ts = parse(state) ?: return null
        return timestampDisplay(ts, if (hasFormat) timeFormat else if (dc == "uptime") "total" else "relative", capitalize = true)
    }

    /**
     * state-display TIMESTAMP_DOMAIN_CONTENTS (HA frontend state-display.ts): these attributes are shown as
     * hui-timestamp-display (relative unless the card or the domain sets a format, capitalized), not as plain
     * attribute values. Int#50: calendar start_time in a badge reads „Morgen“ in HA, not the full date.
     */
    private val TIMESTAMP_DOMAIN_CONTENTS: Map<String, Map<String, String?>> = mapOf(
        "calendar" to mapOf("start_time" to null, "end_time" to null),
        "input_datetime" to mapOf("timestamp" to null),
        "sun" to listOf("next_dawn", "next_dusk", "next_midnight", "next_noon", "next_rising", "next_setting").associateWith { null },
        "timer" to mapOf("finishes_at" to "datetime"),
    )

    /** Timestamp attribute of [domain] as in state-display (null = no such attribute or no value). */
    fun domainTimestampContent(domain: String, key: String, attrs: org.json.JSONObject, timeFormat: Any? = null): String? {
        val contents = TIMESTAMP_DOMAIN_CONTENTS[domain] ?: return null
        if (!contents.containsKey(key) || !attrs.has(key) || attrs.isNull(key)) return null
        val ts: Instant = if (domain == "input_datetime" && key == "timestamp") {
            val sec = attrs.optDouble(key, Double.NaN).takeIf { !it.isNaN() } ?: return null
            Instant.ofEpochMilli((sec * 1000).toLong())
        } else parse(attrs.optString(key).takeIf { it.isNotEmpty() }) ?: return null
        val hasFormat = timeFormat != null && timeFormat != org.json.JSONObject.NULL && timeFormat.toString().isNotEmpty()
        return timestampDisplay(ts, if (hasFormat) timeFormat else contents[key], capitalize = true)
    }

    // --- hui-timestamp-display ------------------------------------------------------------------------------

    /**
     * hui-timestamp-display: format relative|total|date|time|datetime, optional style object
     * ({ type, style }) as in HA 2026.12+; [dateOnly] for date-only values (shown in UTC as the calendar day).
     */
    fun timestampDisplay(ts: Instant, format: Any?, dateOnly: Boolean = false, capitalize: Boolean = false): String {
        val (type0, style0) = when (format) {
            is org.json.JSONObject -> format.optString("type").ifEmpty { "relative" } to format.optString("style").ifEmpty { null }
            is String -> format.ifEmpty { "relative" } to null
            else -> "relative" to null
        }
        val (type, style) = if (dateOnly && type0 != "date" && type0 != "relative") "date" to "short" else type0 to style0
        val zone = if (dateOnly) ZoneOffset.UTC else zone()
        val ms = ts.toEpochMilli()
        val relStyle = when (style) { "short" -> Style.SHORT; "narrow" -> Style.NARROW; else -> Style.LONG }
        val out = when (type) {
            "relative" -> if (dateOnly) relativeDate(ts.atZone(ZoneOffset.UTC).toLocalDate(), style = relStyle)
                else relative(ts, style = relStyle)
            "total" -> relative(Instant.now(), ts, style = relStyle, includeTense = false)
            "date" -> if (style == "short") dateNumeric(ms, zone) else date(ms, zone)
            "datetime" -> if (style == "short") dateTimeNumeric(ms, zone) else dateTime(ms, zone)
            "time" -> if (style == "long") timeWithSeconds(ms, zone) else time(ms, zone)
            else -> return relative(ts)
        }
        return if (capitalize) cap(out) else out
    }
}
