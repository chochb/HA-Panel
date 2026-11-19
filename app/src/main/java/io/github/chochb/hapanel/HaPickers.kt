package io.github.chochb.hapanel

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields

/**
 * Datums- und Zeitauswahl im HA-Stil statt der Android-Auswahl.
 * Datum wie ha-dialog-date-picker (HA 2026.11): Kopf Titel = Datum (Wochentag, Tag, Monat kurz), Jahr darüber,
 * optional „Löschen“; Monat mit Zurück/Heute/Weiter; Monatsraster 280 breit (Tag 32 + 2 × space-1, rund),
 * heute in --primary-color, gewählt 40 rund in --primary-color mit --text-primary-color; Fuß Abbrechen / OK.
 * Zeit wie ha-base-time-input: Stunden : Minuten (bei 12 h zusätzlich AM/PM).
 */
object HaPickers {

    private fun fmt(skeleton: String) = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(I18n.locale, skeleton), I18n.locale)

    fun date(act: Activity, initial: LocalDate?, canClear: Boolean, onPick: (LocalDate?) -> Unit) {
        var value: LocalDate? = initial
        var month = (initial ?: LocalDate.now()).withDayOfMonth(1)
        val d = HaDialog(act, "", subtitle = "", subtitleAbove = true)
        fun header() {
            val v = value
            d.titleView.text = if (v == null) I18n.s(R.string.date_picker_title) else v.format(fmt("EEEMMMd"))
            d.subtitleView?.text = v?.year?.toString() ?: ""
            d.subtitleView?.visibility = if (v == null) View.GONE else View.VISIBLE
        }
        if (canClear) d.headerIcon("mdi:backspace") { d.dismiss(); onPick(null) }
        val cal = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        d.content.addView(cal, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
        lateinit var draw: () -> Unit
        draw = {
            cal.removeAllViews()
            // Kopf des Monats: Zurück · Monat Jahr · Heute · Weiter
            val nav = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(act.space(2), act.space(2), act.space(2), 0) }
            nav.addView(d.plainIcon("mdi:chevron-left") { month = month.minusMonths(1); draw() }, LinearLayout.LayoutParams(act.dpi(48), act.dpi(48)))
            nav.addView(TextView(act).apply { text = month.format(fmt("MMMMy")); haFont("m", 14f, "medium"); setTextColor(C.TEXT); gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = act.dpi(48) })
            nav.addView(d.plainIcon("mdi:calendar-today") { value = LocalDate.now(); month = value!!.withDayOfMonth(1); header(); draw() }, LinearLayout.LayoutParams(act.dpi(48), act.dpi(48)))
            nav.addView(d.plainIcon("mdi:chevron-right") { month = month.plusMonths(1); draw() }, LinearLayout.LayoutParams(act.dpi(48), act.dpi(48)))
            cal.addView(nav, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
            val cell = act.dpi(40)
            val first = WeekFields.of(I18n.locale).firstDayOfWeek
            val wd = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
            for (i in 0 until 7) wd.addView(TextView(act).apply {
                text = first.plus(i.toLong()).getDisplayName(TextStyle.NARROW, I18n.locale); haFont("m", 14f)
                setTextColor(Theme.parse("var(--disabled-text-color)") ?: C.DISABLED); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(cell, cell))
            cal.addView(wd, LinearLayout.LayoutParams(cell * 7, LinearLayout.LayoutParams.WRAP_CONTENT))
            val today = LocalDate.now()
            val offset = (month.dayOfWeek.value - first.value + 7) % 7
            val days = month.lengthOfMonth()
            var row: LinearLayout? = null
            for (k in 0 until offset + days) {
                if (k % 7 == 0) { row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }; cal.addView(row, LinearLayout.LayoutParams(cell * 7, LinearLayout.LayoutParams.WRAP_CONTENT)) }
                val day = k - offset + 1
                val v = TextView(act).apply { gravity = Gravity.CENTER }
                if (day >= 1) {
                    val date = month.withDayOfMonth(day)
                    v.text = day.toString(); v.haFont("m", 14f)
                    val sel = date == value
                    v.setTextColor(when { sel -> Theme.parse("var(--text-primary-color)") ?: Color.WHITE; date == today -> C.PRIMARY; else -> C.TEXT })
                    val inset = if (sel) 0 else act.space(1)
                    v.background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(HaUi.alpha(C.PRIMARY, 0.2f)),
                        if (sel) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.PRIMARY) } else null,
                        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }), inset)
                    v.isClickable = true
                    v.setOnClickListener { value = date; header(); draw() }
                }
                row!!.addView(v, LinearLayout.LayoutParams(cell, cell))
            }
            // feste Höhe für 6 Wochen (calendar-month min-height), damit der Dialog beim Blättern nicht springt
            val weeks = (offset + days + 6) / 7
            if (weeks < 6) cal.addView(View(act), LinearLayout.LayoutParams(1, cell * (6 - weeks)))
        }
        header(); draw()
        d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
        d.footerAction(I18n.s(R.string.ok), true) { d.dismiss(); onPick(value ?: LocalDate.now()) }
        d.show()
    }

    fun time(act: Activity, hour: Int, minute: Int, is24: Boolean, onPick: (Int, Int) -> Unit) {
        val d = HaDialog(act, I18n.s(R.string.time_picker_title))
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        d.content.setPadding(act.space(6), act.space(6), act.space(6), 0)
        var pm = hour >= 12
        fun num(v: Int, max: Int) = d.field().apply {
            setText(String.format(I18n.locale, "%02d", v)); gravity = Gravity.CENTER; inputType = InputType.TYPE_CLASS_NUMBER
            setSelectAllOnFocus(true); filters = arrayOf(android.text.InputFilter.LengthFilter(2)); haFont("2xl", 24f)
            tag = max
        }
        val h = num(if (is24) hour else ((hour + 11) % 12) + 1, if (is24) 23 else 12)
        val m = num(minute, 59)
        row.addView(h, LinearLayout.LayoutParams(act.dpi(80), LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(TextView(act).apply { text = ":"; haFont("2xl", 24f); setTextColor(C.TEXT); setPadding(act.space(2), 0, act.space(2), 0) })
        row.addView(m, LinearLayout.LayoutParams(act.dpi(80), LinearLayout.LayoutParams.WRAP_CONTENT))
        if (!is24) {
            val seg = HaSegmented(act)
            fun setSeg() { seg.set(listOf(Triple("am", null, "AM"), Triple("pm", null, "PM")), if (pm) "pm" else "am", { C.PRIMARY }) { v -> pm = v == "pm"; setSeg() } }
            setSeg()
            row.addView(seg, LinearLayout.LayoutParams(act.dpi(112), act.dpi(48)).apply { marginStart = act.space(4) })
        }
        d.content.addView(row, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
        d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
        d.footerAction(I18n.s(R.string.ok), true) {
            var hh = h.text.toString().toIntOrNull() ?: hour
            val mm = (m.text.toString().toIntOrNull() ?: minute).coerceIn(0, 59)
            hh = if (is24) hh.coerceIn(0, 23) else (hh.coerceIn(1, 12) % 12) + if (pm) 12 else 0
            d.dismiss(); onPick(hh, mm)
        }
        d.show()
        h.requestFocus()
    }
}
