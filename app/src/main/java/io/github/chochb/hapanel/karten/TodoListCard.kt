package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.ULocale
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields

/**
 * To-do-Liste nach HA (hui-todo-list-card, 2026.11):
 * Einträge über `todo/item/subscribe`, Abschnitte Aktiv / Kein Status / Erledigt,
 * Eingabezeile „Eintrag hinzufügen“, Menü „Erledigte Einträge entfernen“, Bearbeiten-Dialog wie dialog-todo-item-editor.
 * Maße: Kopf 24 sp, Eingabe 16 16 0, Abschnittskopf 14 sp medium (0 16, oben 8), Zeile min. 40 dp mit 20 dp Rand,
 * Kästchen 20 dp + 16 dp Abstand, Name 16 sp, Beschreibung/Fälligkeit 12 sp (Beschreibung max. 3 Zeilen), Trenner 1 dp (10 dp Abstand).
 * Neu anordnen (MOVE_TODO_ITEM) wie HA: Menü bei „Aktiv“, Ziehgriff, `todo/item/move` mit previous_uid.
 * Nicht umgesetzt: `theme`.
 */
object TodoListCard : CardType {
    // shopping-list: alter Typ, HA zeigt todo.shopping_list als To-do-Liste
    override val types = setOf("todo-list", "shopping-list")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "todo-list" to """
            {
              "keys": [
                "entity",
                "theme",
                "title",
                "hide_completed",
                "hide_create",
                "hide_section_headers",
                "display_order",
                "item_tap_action",
                "due_date_period"
              ],
              "values": {
                "display_order": {"allowed": ["none", "alpha_asc", "alpha_desc", "duedate_asc", "duedate_desc"]},
                "item_tap_action": {"allowed": ["edit", "toggle"]}
              },
              "superfluous": ["sort"]
            }
        """.trimIndent(),
        "shopping-list" to """{"keys": ["title", "theme"]}""",
    )

    // TodoListEntityFeature
    private const val F_CREATE = 1
    private const val F_DELETE = 2
    private const val F_UPDATE = 4
    private const val F_MOVE = 8
    private const val F_DUE_DATE = 16
    private const val F_DUE_DATETIME = 32
    private const val F_DESCRIPTION = 64

    /** --ha-color-fill-primary-loud-resting (Kästchen), --warning-color (überfällig). */
    val PRIMARY: Int get() = C.PRIMARY
    private val WARNING: Int get() = C.WARNING

    override fun create(card: JSONObject, p: Panel): View? {
        val id = (if (card.optString("type") == "shopping-list") card.optString("entity").ifEmpty { "todo.shopping_list" } else card.optString("entity"))
            .takeIf { Ha.domain(it) == "todo" } ?: return null
        return TodoListView(p, card, id)
    }

    /** Textfeld eines Eintrags; JSON-null (z. B. description: null) gilt als leer. */
    fun str(o: JSONObject?, key: String): String = if (o == null || o.isNull(key)) "" else o.optString(key)

    fun supports(p: Panel, id: String, f: Int): Boolean =
        ((p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0) and f) != 0

    /** Fälligkeit wie HA _getDueDate: Datum allein = Tagesende (lokal). */
    fun dueOf(item: JSONObject): ZonedDateTime? {
        val due = str(item, "due").ifEmpty { return null }
        val zone = ZoneId.systemDefault()
        return try {
            if (due.contains('T')) {
                runCatching { OffsetDateTime.parse(due).atZoneSameInstant(zone) }
                    .getOrElse { LocalDateTime.parse(due).atZone(zone) }
            } else {
                LocalDate.parse(due).atTime(23, 59, 59, 999_000_000).atZone(zone)
            }
        } catch (e: Exception) { null }
    }

    // --- Dienste wie HA (todo.add_item / update_item / remove_item) ---

    private fun target(id: String) = JSONObject().put("entity_id", id)

    /**
     * Dienst todo.<service> aufrufen. Mit Ansicht v wird die Änderung sofort lokal angezeigt (optimistisch),
     * die Liste aus todo/item/subscribe ersetzt sie danach; bei einem Fehler wird der alte Stand wiederhergestellt.
     */
    private fun send(p: Panel, id: String, service: String, data: JSONObject, v: TodoListView?, mutate: ((MutableList<JSONObject>) -> Unit)? = null) {
        val before = if (v != null && mutate != null) v.applyLocal(mutate) else null
        val req = JSONObject().put("type", "call_service").put("domain", "todo").put("service", service)
            .put("service_data", data).put("target", target(id))
        val sent = p.client?.request(req) { ok, msg ->
            if (!ok) {
                AppLog.add("todo.$service: " + (msg.optJSONObject("error")?.optString("message") ?: "?"))
                before?.let { v?.restore(it) }
            }
        } ?: -1
        if (sent < 0) before?.let { v?.restore(it) }
    }

    fun setStatus(p: Panel, id: String, item: JSONObject, v: TodoListView? = null) {
        val uid = str(item, "uid")
        val next = if (str(item, "status") == "needs_action") "completed" else "needs_action"
        send(p, id, "update_item", JSONObject().put("item", uid).put("rename", str(item, "summary")).put("status", next), v) { l ->
            l.firstOrNull { str(it, "uid") == uid }?.put("status", next)
        }
    }

    fun remove(p: Panel, id: String, uids: List<String>, v: TodoListView? = null) =
        send(p, id, "remove_item", JSONObject().put("item", JSONArray(uids)), v) { l -> l.removeAll { str(it, "uid") in uids } }

    fun add(p: Panel, id: String, summary: String, description: String? = null, due: String? = null, v: TodoListView? = null) {
        val d = JSONObject().put("item", summary)
        if (!description.isNullOrEmpty()) d.put("description", description)
        putDue(d, due)
        // vorläufiger Eintrag am Ende (shopping_list hängt an); die Liste aus HA ersetzt ihn
        send(p, id, "add_item", d, v) { l ->
            l.add(JSONObject().put("uid", "local-" + System.nanoTime()).put("summary", summary).put("status", "needs_action")
                .put("description", description ?: "").apply { if (due != null) put("due", due) })
        }
    }

    private fun putDue(d: JSONObject, due: String?) {
        if (due == null) return
        if (due.contains('T')) d.put("due_datetime", due) else d.put("due_date", due)
    }

    // --- Bearbeiten-Dialog (dialog-todo-item-editor) ---

    /** item = null: neuer Eintrag (nur bei due_date_period, wie HA), summary vorbelegt. */
    fun editDialog(p: Panel, id: String, item: JSONObject?, summary: String = "", v: TodoListView? = null) {
        val ctx = p.act
        val isNew = item == null
        val canUpdate = supports(p, id, F_UPDATE)
        val withDesc = supports(p, id, F_DESCRIPTION)
        val withDate = supports(p, id, F_DUE_DATE) || supports(p, id, F_DUE_DATETIME)
        val withTime = supports(p, id, F_DUE_DATETIME)
        var status = str(item, "status").ifEmpty { null } ?: "needs_action"
        var due: String? = str(item, "due").ifEmpty { null }

        val dlg = HaDialog(ctx, I18n.s(if (isNew) R.string.todo_add_item else R.string.todo_edit_item))
        val box = dlg.content.apply { setPadding(ctx.space(6), ctx.space(6), ctx.space(6), 0) }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val check = TodoCheck(ctx).apply {
            state = if (status == "completed") TodoCheck.CHECKED else TodoCheck.UNCHECKED
            isEnabled = canUpdate
            onTap = {
                status = if (status == "completed") "needs_action" else "completed"
                state = if (status == "completed") TodoCheck.CHECKED else TodoCheck.UNCHECKED
            }
        }
        if (!isNew) top.addView(check, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginEnd = ctx.dpi(8) })
        val name = dlg.field(I18n.s(R.string.todo_summary)).apply {
            setText(if (item == null) summary else str(item, "summary")); isSingleLine = true; isEnabled = isNew || canUpdate
        }
        top.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))
        box.addView(top)
        val desc = dlg.field(I18n.s(R.string.todo_description)).apply {
            setText(str(item, "description")); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2; maxLines = 6; isEnabled = isNew || canUpdate
        }
        if (withDesc) box.addView(desc, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.space(4) })

        val dueRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dueText = TextView(ctx).apply {
            setTextColor(C.TEXT); haFont("l", 16f); minHeight = ctx.dpi(48); gravity = Gravity.CENTER_VERTICAL
        }
        val clear = IconView(ctx, 20, false).apply { set("mdi:close", C.DIM, false); setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0) }
        fun showDue() {
            val z = due?.let { dueOf(JSONObject().put("due", it)) }
            val label = I18n.s(R.string.todo_due)
            dueText.text = if (z == null) "$label: –" else {
                val df = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(I18n.locale)
                val tf = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(I18n.locale)
                "$label: " + z.format(df) + if (due!!.contains('T')) ", " + z.format(tf) else ""
            }
            clear.visibility = if (due == null) View.GONE else View.VISIBLE
        }
        dueText.setOnClickListener {
            val z = due?.let { dueOf(JSONObject().put("due", it)) } ?: ZonedDateTime.now()
            HaPickers.date(ctx, due?.let { z.toLocalDate() }, true) { date ->
                if (date == null) { due = null; showDue(); return@date }
                if (!withTime) { due = date.toString(); showDue(); return@date }
                val hasT = due?.contains('T') == true
                HaPickers.time(ctx, if (hasT) z.hour else 9, if (hasT) z.minute else 0, android.text.format.DateFormat.is24HourFormat(ctx)) { h, min ->
                    due = date.atTime(h, min).atZone(ZoneId.systemDefault()).toOffsetDateTime()
                        .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                    showDue()
                }
            }
        }
        clear.setOnClickListener { due = null; showDue() }
        if (withDate) {
            dueRow.addView(dueText, LinearLayout.LayoutParams(0, WRAP, 1f)); dueRow.addView(clear, LinearLayout.LayoutParams(WRAP, ctx.dpi(48)))
            box.addView(dueRow); showDue()
        }

        if (!isNew && supports(p, id, F_DELETE)) dlg.footerAction(I18n.s(R.string.todo_delete_item), false, danger = true, start = true) {
            HaDialog.confirm(ctx, I18n.s(R.string.todo_delete_item), I18n.s(R.string.todo_confirm_delete), I18n.s(R.string.delete), danger = true) {
                remove(p, id, listOf(str(item, "uid")), v); dlg.dismiss()
            }
        }
        dlg.footerAction(I18n.s(R.string.cancel), false) { dlg.dismiss() }
        if (isNew || canUpdate) dlg.footerAction(I18n.s(if (isNew) R.string.todo_add_item else R.string.todo_save_item), true) {
            val s = name.text.toString().trim()
            if (s.isEmpty()) { Toast.makeText(ctx, I18n.s(R.string.todo_not_all_required), Toast.LENGTH_SHORT).show(); return@footerAction }
            val d = desc.text.toString()
            if (isNew) {
                add(p, id, s, if (withDesc) d else null, if (withDate) due else null, v)
            } else {
                val data = JSONObject().put("item", str(item, "uid")).put("rename", s).put("status", status)
                if (withDesc) data.put("description", d.ifEmpty { JSONObject.NULL })
                if (withDate) {
                    if (due != null) putDue(data, due)
                    else if (str(item, "due").isNotEmpty()) data.put(if (withTime) "due_datetime" else "due_date", JSONObject.NULL)
                }
                val uid = str(item, "uid")
                send(p, id, "update_item", data, v) { l ->
                    l.firstOrNull { str(it, "uid") == uid }?.let { o ->
                        o.put("summary", s).put("status", status)
                        if (withDesc) o.put("description", d)
                        if (withDate) { if (due != null) o.put("due", due) else o.remove("due") }
                    }
                }
            }
            dlg.dismiss()
        }
        dlg.show()
    }

    // --- Relative Zeit wie ha-relative-time (selectUnit + Intl.RelativeTimeFormat numeric auto, capitalize) ---

    fun relative(t: ZonedDateTime, now: ZonedDateTime = ZonedDateTime.now(t.zone)): String {
        val secs = (t.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()) / 1000.0
        val (v, unit) = selectUnit(t, now, secs)
        return fmtRelative(v, unit).replaceFirstChar { it.uppercase(I18n.locale) }
    }

    private fun selectUnit(t: ZonedDateTime, now: ZonedDateTime, u: Double): Pair<Long, ChronoUnit> {
        if (Math.abs(u) < 59) return Math.round(u) to ChronoUnit.SECONDS
        val m = u / 60
        if (Math.abs(m) < 59) return Math.round(m) to ChronoUnit.MINUTES
        val h = u / 3600
        if (Math.abs(h) < 22) return Math.round(h) to ChronoUnit.HOURS
        val d = ChronoUnit.DAYS.between(now.toLocalDate(), t.toLocalDate())
        if (d == 0L) return Math.round(h) to ChronoUnit.HOURS
        if (Math.abs(d) < 5) return d to ChronoUnit.DAYS
        val first = WeekFields.of(I18n.locale).firstDayOfWeek
        val wt = t.toLocalDate().with(TemporalAdjusters.previousOrSame(first))
        val wn = now.toLocalDate().with(TemporalAdjusters.previousOrSame(first))
        val w = ChronoUnit.WEEKS.between(wn, wt)
        if (w == 0L) return d to ChronoUnit.DAYS
        if (Math.abs(w) < 4) return w to ChronoUnit.WEEKS
        val years = (t.year - now.year).toLong()
        val months = 12 * years + t.monthValue - now.monthValue
        if (months == 0L) return w to ChronoUnit.WEEKS
        return if (Math.abs(months) < 11 || years == 0L) months to ChronoUnit.MONTHS else years to ChronoUnit.YEARS
    }

    private fun fmtRelative(v: Long, unit: ChronoUnit): String {
        val f = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(I18n.locale))
        val abs = when (unit) {
            ChronoUnit.DAYS -> AbsoluteUnit.DAY; ChronoUnit.WEEKS -> AbsoluteUnit.WEEK; ChronoUnit.MONTHS -> AbsoluteUnit.MONTH; ChronoUnit.YEARS -> AbsoluteUnit.YEAR
            else -> null
        }
        // numeric: "auto" – gestern/morgen, vorgestern/übermorgen, letzte/nächste Woche …
        val word: String? = when {
            unit == ChronoUnit.SECONDS && v == 0L -> f.format(Direction.PLAIN, AbsoluteUnit.NOW)
            abs != null && v == 0L -> f.format(Direction.THIS, abs)
            abs != null && v == 1L -> f.format(Direction.NEXT, abs)
            abs != null && v == -1L -> f.format(Direction.LAST, abs)
            abs == AbsoluteUnit.DAY && v == 2L -> runCatching { f.format(Direction.NEXT_2, abs) }.getOrNull()
            abs == AbsoluteUnit.DAY && v == -2L -> runCatching { f.format(Direction.LAST_2, abs) }.getOrNull()
            else -> null
        }
        if (!word.isNullOrEmpty()) return word
        val ru = when (unit) {
            ChronoUnit.SECONDS -> RelativeUnit.SECONDS
            ChronoUnit.MINUTES -> RelativeUnit.MINUTES
            ChronoUnit.HOURS -> RelativeUnit.HOURS
            ChronoUnit.DAYS -> RelativeUnit.DAYS
            ChronoUnit.WEEKS -> RelativeUnit.WEEKS
            ChronoUnit.MONTHS -> RelativeUnit.MONTHS
            else -> RelativeUnit.YEARS
        }
        return f.format(Math.abs(v).toDouble(), if (v < 0) Direction.LAST else Direction.NEXT, ru)
    }

    // --- Anzeige ---

    @SuppressLint("ViewConstructor")
    class TodoListView(private val p: Panel, private val cfg: JSONObject, private val eid: String) : LinearLayout(p.act) {
        private val ctx = p.act
        private var items: JSONArray? = null
        /** Neu-anordnen-Modus (HA _reordering). */
        private var reordering = false
        /** Während des Ziehens kein Neuaufbau; danach nachholen. */
        private var dragging = false
        private var renderPending = false
        private val list = LinearLayout(ctx).apply { orientation = VERTICAL }
        private val addRow = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        private val input = EditText(ctx)
        private val tick = Runnable { render(); schedule() }

        init {
            orientation = VERTICAL
            background = cardBg(ctx)
            val title = cfg.optString("title").trim()
            if (title.isNotEmpty()) addView(TextView(ctx).apply {
                text = title; haFont("var(--ha-card-header-font-size, var(--ha-font-size-2xl))", 24f); setTextColor(C.TEXT)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dpi(16), ctx.dpi(12), ctx.dpi(16), 0)
            }, LayoutParams(MATCH, ctx.dpi(12 + 48)))
            buildAddRow()
            addView(addRow, LayoutParams(MATCH, WRAP))
            addView(list, LayoutParams(MATCH, WRAP))
            p.bind(eid) { render() }
            p.subscription { c ->
                c.subscribe(JSONObject().put("type", "todo/item/subscribe").put("entity_id", eid)) { ev ->
                    items = ev.optJSONArray("items") ?: JSONArray()
                    render()
                }
            }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); schedule() }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }

        /** Neu zeichnen jede Minute (relative Fälligkeit, Tageswechsel). */
        private fun schedule() { removeCallbacks(tick); postDelayed(tick, 60_000L - System.currentTimeMillis() % 60_000L + 500) }

        private fun has(f: Int) = supports(p, eid, f)

        private fun unavailable(): Boolean = p.state(eid)?.state.let { it == null || it == "unavailable" || it == "unknown" }

        private fun buildAddRow() {
            // unten 18: Hilfszeile von ha-textfield (HA-Messung 22.11.2026)
            addRow.setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(18))
            val field = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                // ha-input (HA 2026.11, gefüllt): Fläche --ha-color-form-background, oben gerundet (4), unten Linie
                // --input-idle-line-color (1), Höhe 56, Text ab 16
                val fill = Theme.color(arrayOf("ha-color-form-background", "input-fill-color"), HaUi.alpha(C.TEXT, 0.04f))
                val line = Theme.color(arrayOf("input-idle-line-color", "secondary-text-color"), C.DIM)
                val r = ctx.dpf(4f)
                val body = android.graphics.drawable.GradientDrawable().apply { setColor(fill); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
                val under = android.graphics.drawable.GradientDrawable().apply { setColor(line) }
                background = android.graphics.drawable.LayerDrawable(arrayOf(body, under)).apply { setLayerInset(1, 0, ctx.dpi(55), 0, 0) }
                setPadding(ctx.dpi(16), 0, ctx.dpi(4), 0)
            }
            input.apply {
                hint = I18n.s(R.string.todo_add_item); setHintTextColor(C.DIM); setTextColor(C.TEXT)
                // HA-Messung 22.11.2026: Eingabe und Einträge 14 px
                haFont("m", 14f); background = null; isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_DONE; setPadding(0, 0, 0, 0)
                // Fertig-Taste der Bildschirmtastatur oder Enter (wie HA: keydown Enter)
                setOnEditorActionListener { _, a, e ->
                    val enter = e?.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                    if (a == EditorInfo.IME_ACTION_DONE || (enter && e?.action == android.view.KeyEvent.ACTION_DOWN)) { addItem(); true }
                    else enter  // Enter-Loslassen verbrauchen
                }
            }
            Dictate.attach(input)  // ab 2.29 (HP-106): Spracheingabe
            field.addView(input, LayoutParams(0, ctx.dpi(56), 1f))
            val plus = IconView(ctx, 24, false).apply {
                set("mdi:plus", C.TEXT, false); isClickable = true
                background = pressBg(ctx, Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 16f)
                setOnClickListener { addItem() }
            }
            field.addView(plus, LayoutParams(ctx.dpi(32), ctx.dpi(32)))
            addRow.addView(field, LayoutParams(0, WRAP, 1f))
        }

        private fun addItem() {
            val s = input.text.toString()
            if (s.isEmpty() || unavailable()) return
            if (cfg.has("due_date_period")) editDialog(p, eid, null, s, v = this@TodoListView) else add(p, eid, s, v = this@TodoListView)
            input.setText("")
        }

        // Sortierung/Filter wie HA _sortItems/_filterItems
        private fun period(): ZonedDateTime? {
            val cal = cfg.optJSONObject("due_date_period")?.optJSONObject("calendar") ?: return null
            val off = cal.optLong("offset", 0)
            val now = ZonedDateTime.now()
            val eod = now.toLocalDate().atTime(23, 59, 59, 999_000_000).atZone(now.zone)
            return when (cal.optString("period")) {
                "day" -> eod.plusDays(off)
                "week" -> {
                    val last = WeekFields.of(I18n.locale).firstDayOfWeek.minus(1)
                    eod.with(TemporalAdjusters.nextOrSame(last)).plusWeeks(off)
                }
                "month" -> eod.with(TemporalAdjusters.lastDayOfMonth()).plusMonths(off)
                "year" -> eod.with(TemporalAdjusters.lastDayOfYear()).plusYears(off)
                else -> null
            }
        }

        private fun pick(all: List<JSONObject>, statuses: Set<String?>, until: ZonedDateTime?): List<JSONObject> {
            val f = all.filter { it ->
                val st = str(it, "status").ifEmpty { null }
                if (st !in statuses) return@filter false
                if (until == null) return@filter true
                val d = dueOf(it); d != null && !d.isAfter(until)
            }
            return when (val o = cfg.optString("display_order", "none")) {
                "alpha_asc", "alpha_desc" -> {
                    val col = Collator.getInstance(I18n.locale)
                    val s = f.sortedWith { a, b -> col.compare(str(a, "summary"), str(b, "summary")) }
                    if (o == "alpha_desc") s.reversed() else s
                }
                "duedate_asc", "duedate_desc" -> {
                    val sign = if (o == "duedate_asc") 1 else -1
                    f.sortedWith { a, b ->
                        val x = dueOf(a)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE
                        val y = dueOf(b)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE
                        if (x == y) 0 else if (x < y) -sign else sign
                    }
                }
                else -> f
            }
        }

        fun render() {
            if (dragging) { renderPending = true; return }
            val off = unavailable()
            addRow.visibility = if (!cfg.optBoolean("hide_create") && has(F_CREATE)) VISIBLE else GONE
            input.isEnabled = !off
            list.removeAllViews()
            val arr = items ?: return
            val all = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            val until = period()
            val unchecked = pick(all, setOf("needs_action"), until)
            val noStatus = pick(all, setOf(null), until)
            val checked = pick(all, setOf("completed"), until)
            val hideHeaders = cfg.optBoolean("hide_section_headers")
            // Menü „neu anordnen“ nur ohne feste Sortierung und mit MOVE (HA _renderMenu)
            val canReorder = cfg.optString("display_order", "none").ifEmpty { "none" } == "none" && has(F_MOVE)
            if (!canReorder) reordering = false
            val menu: ((View) -> Unit)? = if (canReorder) { anchor -> reorderMenu(anchor) } else null
            if (unchecked.isEmpty() && noStatus.isEmpty()) {
                list.addView(TextView(ctx).apply {
                    text = I18n.s(R.string.todo_no_unchecked); setTextColor(C.TEXT); haFont("m", 14f)
                    setPadding(ctx.space(8), ctx.space(4) + ctx.dpi(14), ctx.space(8), ctx.space(4) + ctx.dpi(14))
                })
            } else if (reordering) {
                // Aktiv und ohne Status gemeinsam, in Listenreihenfolge, mit Ziehgriff
                list.addView(header(I18n.s(R.string.todo_reorder_items), menu))
                val box = LinearLayout(ctx).apply { orientation = VERTICAL }
                pick(all, setOf(null, "needs_action"), until).forEach { box.addView(row(it, off, box)) }
                list.addView(box, LayoutParams(MATCH, WRAP))
            }
            if (!reordering && unchecked.isNotEmpty()) {
                if (!hideHeaders) list.addView(header(I18n.s(R.string.todo_unchecked), menu))
                unchecked.forEach { list.addView(row(it, off)) }
            }
            if (!reordering && noStatus.isNotEmpty()) {
                if (unchecked.isNotEmpty()) list.addView(divider())
                list.addView(header(I18n.s(R.string.todo_no_status), if (unchecked.isEmpty()) menu else null))
                noStatus.forEach { list.addView(row(it, off)) }
            }
            if (!cfg.optBoolean("hide_completed") && checked.isNotEmpty()) {
                list.addView(divider(!hideHeaders))
                if (!hideHeaders) list.addView(header(I18n.s(R.string.todo_checked), if (has(F_DELETE)) { anchor -> clearMenu(anchor, all) } else null))
                checked.forEach { list.addView(row(it, off)) }
            }
            // Unterkante wie ha-list (8 dp)
            list.addView(View(ctx), LayoutParams(MATCH, ctx.dpi(8)))
        }

        /** Änderung sofort anzeigen (auf Kopien); Rückgabe: alter Stand für restore. */
        fun applyLocal(mutate: (MutableList<JSONObject>) -> Unit): JSONArray? {
            val arr = items ?: return null
            val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> JSONObject(o.toString()) } }.toMutableList()
            mutate(list)
            items = JSONArray(list); render()
            return arr
        }

        fun restore(arr: JSONArray) { items = arr; render() }

        private fun reorderMenu(anchor: View) {
            val pm = PopupMenu(ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault), anchor, Gravity.END)
            pm.menu.add(I18n.s(if (reordering) R.string.todo_exit_reorder else R.string.todo_reorder_items))
            pm.setOnMenuItemClickListener { reordering = !reordering; render(); true }
            pm.show()
        }

        /**
         * Ziehen am Griff (wie ha-sortable): Zeile folgt dem Finger, Nachbarn tauschen ab halber Höhe.
         * Verschoben wird immer der Nachbar, nie die gezogene Zeile – sonst bricht Android die Berührung ab.
         * Beim Loslassen: Reihenfolge lokal übernehmen, dann todo/item/move mit previous_uid (wie HA _moveItem).
         */
        @SuppressLint("ClickableViewAccessibility")
        private fun dragHandle(handle: View, r: View, box: LinearLayout) {
            var lastY = 0f; var startIdx = 0
            handle.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        handle.parent.requestDisallowInterceptTouchEvent(true)
                        dragging = true; lastY = e.rawY; startIdx = box.indexOfChild(r)
                        r.translationZ = ctx.dpf(8f); r.setBackgroundColor(C.PRESSED)
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        r.translationY += e.rawY - lastY; lastY = e.rawY
                        val i = box.indexOfChild(r)
                        if (r.translationY > 0 && i < box.childCount - 1) {
                            val next = box.getChildAt(i + 1)
                            if (r.translationY > next.height / 2f) {
                                box.removeView(next); box.addView(next, i); r.translationY -= next.height
                            }
                        } else if (r.translationY < 0 && i > 0) {
                            val prev = box.getChildAt(i - 1)
                            if (-r.translationY > prev.height / 2f) {
                                box.removeView(prev); box.addView(prev, i); r.translationY += prev.height
                            }
                        }
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        r.translationY = 0f; r.translationZ = 0f; r.background = null
                        dragging = false
                        val i = box.indexOfChild(r)
                        if (i != startIdx) moveItem(r.tag as String, if (i > 0) box.getChildAt(i - 1).tag as String else null)
                        else if (renderPending) { renderPending = false; render() }
                    }
                }
                true
            }
        }

        private fun moveItem(uid: String, previous: String?) {
            val arr = items ?: return
            val before = arr
            val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.toMutableList()
            val moved = list.firstOrNull { str(it, "uid") == uid } ?: return
            list.remove(moved)
            val at = if (previous == null) 0 else list.indexOfFirst { str(it, "uid") == previous } + 1
            list.add(at.coerceIn(0, list.size), moved)
            items = JSONArray(list); renderPending = false; render()
            val req = JSONObject().put("type", "todo/item/move").put("entity_id", eid).put("uid", uid)
            if (previous != null) req.put("previous_uid", previous)
            p.client?.request(req) { ok, msg ->
                if (!ok) {
                    AppLog.add("todo/item/move: " + (msg.optJSONObject("error")?.optString("message") ?: "?"))
                    items = before; render()
                }
            }
        }

        private fun divider(hdr: Boolean = true) = View(ctx).apply {
            setBackgroundColor(HaUi.alpha(C.DIM, 0.25f))
            // unten 6 statt 10: Abstand zum folgenden Kopf (margin-top 8) per Vergleich X2 22.11.2026 eingestellt
            layoutParams = LayoutParams(MATCH, ctx.dpi(1)).apply { topMargin = ctx.dpi(10); bottomMargin = ctx.dpi(if (hdr) 6 else 10) }
        }

        private fun header(text: String, menu: ((View) -> Unit)?): View {
            val h = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.space(4), 0, if (menu != null) ctx.dpi(4) else ctx.space(4), 0); minimumHeight = ctx.dpi(48)
            }
            h.addView(TextView(ctx).apply {
                this.text = text; setTextColor(C.TEXT); haFont("m", 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LayoutParams(0, WRAP, 1f))
            if (menu != null) {
                val btn = IconView(ctx, 24, false).apply {
                    set("mdi:dots-vertical", C.DIM, false); isClickable = true
                    background = pressBg(ctx, Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 24f)
                }
                btn.setOnClickListener { menu(btn) }
                h.addView(btn, LayoutParams(ctx.dpi(48), ctx.dpi(48)))
            }
            return h.apply { layoutParams = LayoutParams(MATCH, WRAP).apply { topMargin = ctx.space(2) } }
        }

        private fun clearMenu(anchor: View, all: List<JSONObject>) {
            val pm = PopupMenu(ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault), anchor, Gravity.END)
            pm.menu.add(I18n.s(R.string.todo_clear))
            pm.setOnMenuItemClickListener {
                val uids = all.filter { str(it, "status") == "completed" }.map { str(it, "uid") }
                HaDialog.confirm(p.act, I18n.s(R.string.todo_delete_confirm_title), I18n.plural(R.plurals.todo_delete_confirm_text, uids.size),
                    I18n.s(R.string.delete), danger = true) { remove(p, eid, uids, this@TodoListView) }
                true
            }
            pm.show()
        }

        private fun row(item: JSONObject, off: Boolean, dragBox: LinearLayout? = null): View {
            val canUpdate = has(F_UPDATE)
            val showHandle = dragBox != null && str(item, "status") != "completed"
            val showDelete = !showHandle && has(F_DELETE) && !canUpdate
            val done = str(item, "status") == "completed"
            val due = dueOf(item)
            val desc = str(item, "description")
            val multi = desc.isNotEmpty() || due != null
            val r = LinearLayout(ctx).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(40)
                setPadding(ctx.space(5), 0, if (showDelete || showHandle) ctx.dpi(12) else ctx.space(5), 0)
                tag = str(item, "uid")
                isEnabled = !off
                if (canUpdate) {
                    background = pressBg(ctx, Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.08f), 0f)
                    isClickable = true
                    setOnClickListener {
                        if (cfg.optString("item_tap_action") == "toggle") setStatus(p, eid, item, this@TodoListView) else editDialog(p, eid, item, v = this@TodoListView)
                    }
                }
            }
            val check = TodoCheck(ctx).apply {
                state = when (str(item, "status")) { "completed" -> TodoCheck.CHECKED; "" -> TodoCheck.INDETERMINATE; else -> TodoCheck.UNCHECKED }
                isEnabled = canUpdate && !off
                onTap = { setStatus(p, eid, item, this@TodoListView) }
            }
            // Kästchen 20 dp sichtbar, Trefferfläche 40 dp (wie ha-checkbox :before)
            r.addView(check, LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginStart = -ctx.dpi(10); marginEnd = 0 })
            val col = LinearLayout(ctx).apply {
                orientation = VERTICAL
                if (multi) setPadding(0, ctx.space(2), 0, ctx.space(2))
            }
            col.addView(TextView(ctx).apply {
                text = str(item, "summary"); setTextColor(C.TEXT); haFont("m", 14f)
                if (done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            })
            if (desc.isNotEmpty()) col.addView(TextView(ctx).apply {
                text = Templates.markdown(desc, context.resources.displayMetrics.density); setTextColor(C.DIM); haFont("s", 12f)
                maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            })
            if (due != null) {
                val now = ZonedDateTime.now()
                val overdue = due.isBefore(now)
                val color = if (overdue && !done) WARNING else C.DIM
                val dueLine = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                dueLine.addView(IconView(ctx, 14, false).apply { set("mdi:clock", color, false) },
                    LayoutParams(WRAP, WRAP).apply { marginEnd = ctx.dpi(4) })
                val today = !str(item, "due").contains('T') && due.toLocalDate() == now.toLocalDate()
                dueLine.addView(TextView(ctx).apply {
                    text = if (today) I18n.s(R.string.todo_today) else relative(due, now)
                    setTextColor(color); haFont("s", 12f)
                })
                col.addView(dueLine)
            }
            r.addView(col, LayoutParams(0, WRAP, 1f))
            if (showDelete) {
                val del = IconView(ctx, 24, false).apply {
                    set("mdi:delete", C.DIM, false); isClickable = true
                    background = pressBg(ctx, Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f), 24f)
                    setOnClickListener { remove(p, eid, listOf(str(item, "uid")), this@TodoListView) }
                }
                r.addView(del, LayoutParams(ctx.dpi(48), ctx.dpi(48)))
            }
            if (showHandle) {
                // Griff wie HA .handle (Symbol 24 dp, Abstand 0 4); Trefferfläche 48 dp
                val h = IconView(ctx, 24, false).apply { set("mdi:drag-horizontal-variant", C.DIM, false) }
                r.addView(h, LayoutParams(ctx.dpi(48), ctx.dpi(40)))
                dragHandle(h, r, dragBox!!)
            }
            return r
        }
    }
}

/** Kästchen wie ha-checkbox (20 dp, Rand 2 dp, Radius 4 dp, Primärfüllung, Haken 0,9). */
@SuppressLint("ViewConstructor")
class TodoCheck(ctx: Context) : View(ctx) {
    companion object { const val UNCHECKED = 0; const val CHECKED = 1; const val INDETERMINATE = 2 }
    var state = UNCHECKED
        set(v) { field = v; invalidate() }
    var onTap: (() -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val tick = Path()

    init { isClickable = true; setOnClickListener { if (isEnabled) onTap?.invoke() } }

    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); invalidate() }

    override fun onDraw(c: Canvas) {
        val s = context.dpf(20f); val bw = context.dpf(2f)
        val r = context.dpf(Theme.len("var(--ha-checkbox-border-radius,var(--ha-border-radius-sm))") ?: 4f)
        val x = (width - s) / 2f; val y = (height - s) / 2f
        val a = if (isEnabled) 1f else 0.5f
        if (state == UNCHECKED) {
            box.set(x + bw / 2, y + bw / 2, x + s - bw / 2, y + s - bw / 2)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = bw; paint.color = HaUi.alpha(C.DIM, a)
            c.drawRoundRect(box, r, r, paint)
            return
        }
        box.set(x, y, x + s, y + s)
        paint.style = Paint.Style.FILL; paint.color = HaUi.alpha(TodoListCard.PRIMARY, a)
        c.drawRoundRect(box, r, r, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dpf(2f); paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND; paint.color = HaUi.alpha(Color.WHITE, a)
        val k = s * 0.9f; val ox = x + (s - k) / 2; val oy = y + (s - k) / 2
        if (state == INDETERMINATE) {
            c.drawLine(ox + k * 0.25f, oy + k / 2, ox + k * 0.75f, oy + k / 2, paint)
        } else {
            tick.reset(); tick.moveTo(ox + k * 0.22f, oy + k * 0.52f); tick.lineTo(ox + k * 0.42f, oy + k * 0.72f)
            tick.lineTo(ox + k * 0.78f, oy + k * 0.32f)
            c.drawPath(tick, paint)
        }
    }
}
