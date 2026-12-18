package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * m3-pet-card (m3-cards 2.18, src/m3-pet-card.ts + shared/pet-tasks.ts + shared/pet-food.ts): ein Haustier versorgen.
 * Füttern heute (Zeitfenster), weitere Zeitfenster-Aufgaben, Ring-Kacheln (alle n Stunden), Intervall-Aufgaben (alle n Tage)
 * und optional der Futtervorrat. Jede Aufgabe liest „zuletzt erledigt“ aus einem Helfer (input_datetime / input_button);
 * Antippen setzt ihn auf jetzt. Der Benachrichtigungs-Teil (pet-notify, Editor; notify_automation_id) bleibt beim Original.
 * Ab 3.3.5rc1 devices (m3-cards 2.19, shared/pet-devices.ts → [M3PetDevices]): je Gerät ein Abschnitt nach dem Futtervorrat –
 * Symbol, Name, Status und bis zu zwei Tageszahlen, Kamerabild, aktive Störungen als Chips, Füllstände als Balken, Tasten
 * (Füttern mit Portionswahl, Reinigen, weitere); Füttern/Reinigen hakt die passende Aufgabe (tick_task) mit ab.
 */
object M3PetCard : CardType {
    override val types = setOf("custom:m3-pet-card")
    override val specs = mapOf("custom:m3-pet-card" to """{"keys": ["card_background", "card_version", "collapsible", "color", "corners", "day_start", "default_collapsed", "detail_mode", "detail_options", "devices", "feeding_entity", "feeding_slots", "feedings_entity", "feedings_per_day", "food", "glass_background", "icon", "name", "notify_automation_id", "pet_type", "pets", "radius", "secondary_text_color", "show_header", "tasks", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private const val DAY_MIN = 24 * 60
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    private const val SLOT_LEAD_MIN = 120
    private val PET_ICON = mapOf("cat" to "mdi:cat", "dog" to "mdi:dog", "other" to "mdi:paw")
    private val PET_COLORS = mapOf("cat" to 0xFFB69DF8.toInt(), "dog" to 0xFFE8915A.toInt(), "other" to 0xFF5DCAA5.toInt())
    private const val WARN = 0xFFF0C46E.toInt()
    private const val ERROR = 0xFFF28B82.toInt()

    // ---- Daten (shared/pet-tasks.ts) -----------------------------------------------------------------------------

    class Slot(val name: String, val from: String, val icon: String, val entity: String?, val offset: Int)
    class Task(val id: String, val name: String, val icon: String, val type: String, val feeding: Boolean, val entity: String?, val tap: JSONObject?,
               val confirm: Boolean, val description: String?, val slots: List<Slot>, val intervalHours: Double, val warnAt: Double, val dueAt: Double,
               val dueText: String?, val intervalDays: Double)

    fun parseHm(v: String?): Int? {
        val m = Regex("^\\s*(\\d{1,2}):(\\d{2})").find(v ?: "") ?: return null
        val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
        return if (h < 24 && mi < 60) h * 60 + mi else null
    }
    fun petType(card: JSONObject) = card.optString("pet_type").takeIf { it == "dog" || it == "other" } ?: "cat"
    fun feedingCount(v: Any?): Int { val n = (v as? Number)?.toInt() ?: Regex("^\\s*(\\d+)").find(v?.toString() ?: "")?.groupValues?.get(1)?.toInt(); return if (n == 2 || n == 3) n else 1 }

    private fun slotCfg(name: String, from: String, icon: String) = JSONObject().put("name", name).put("from", from).put("icon", icon)
    fun defaultFeedingSlots(count: Int, t: (String) -> String): List<JSONObject> {
        if (count == 1) return listOf(slotCfg(t("pet_task_feed"), "07:00", "mdi:bowl-mix-outline"))
        val morning = slotCfg(t("pet_slot_morning"), "06:00", "mdi:weather-sunset-up")
        val noon = slotCfg(t("pet_slot_noon"), "12:00", "mdi:white-balance-sunny")
        val evening = slotCfg(t("pet_slot_evening"), "18:00", "mdi:weather-sunset-down")
        return if (count == 2) listOf(morning, evening) else listOf(morning, noon, evening)
    }

    fun presetTasks(type: String, t: (String) -> String): List<JSONObject> {
        val water = JSONObject().put("id", "water").put("name", t("pet_task_water")).put("icon", "mdi:water-outline").put("type", "ring").put("interval_hours", 24).put("due_text", t("pet_task_water_due"))
        return when (type) {
            "cat" -> listOf(JSONObject().put("id", "litter").put("name", t("pet_task_litter")).put("icon", "mdi:shovel").put("type", "ring").put("interval_hours", 24).put("due_text", t("pet_task_litter_due")),
                water, JSONObject().put("id", "deep_clean").put("name", t("pet_task_deep_clean")).put("icon", "mdi:spray-bottle").put("type", "interval").put("interval_days", 42).put("description", t("pet_task_deep_clean_desc")))
            "dog" -> listOf(JSONObject().put("id", "walk").put("name", t("pet_task_walk")).put("icon", "mdi:dog-side").put("type", "slots").put("slots", JSONArray()
                .put(slotCfg(t("pet_slot_morning"), "07:00", "mdi:weather-sunset-up")).put(slotCfg(t("pet_slot_noon"), "12:00", "mdi:white-balance-sunny")).put(slotCfg(t("pet_slot_evening"), "19:00", "mdi:weather-sunset-down"))),
                water, JSONObject().put("id", "brush").put("name", t("pet_task_brush")).put("icon", "mdi:brush").put("type", "interval").put("interval_days", 14).put("description", t("pet_task_brush_desc")))
            else -> listOf(water)
        }
    }

    private fun share(v: Any?, fb: Double): Double { val n = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull(); return if (n != null && n in 0.0..1.0) n else fb }
    private fun positive(v: Any?, fb: Double): Double { val n = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull(); return if (n != null && n > 0) n else fb }

    fun resolveSlots(slots: List<JSONObject>, dayStart: Int, fallbackIcon: String): List<Slot> = slots.mapNotNull { s ->
        val at = parseHm(s.optString("from")) ?: return@mapNotNull null
        Slot(s.optString("name"), s.optString("from"), M3.str(s, "icon") ?: fallbackIcon, M3.str(s, "entity"), (at - dayStart + DAY_MIN) % DAY_MIN)
    }.sortedBy { it.offset }

    private fun resolveTask(t: JSONObject, dayStart: Int, feeding: Boolean = false): Task {
        val type = t.optString("type").takeIf { it == "ring" || it == "interval" } ?: "slots"
        val icon = M3.str(t, "icon") ?: when (type) { "ring" -> "mdi:refresh"; "interval" -> "mdi:calendar-refresh"; else -> "mdi:check" }
        return Task(t.optString("id"), t.optString("name"), icon, type, feeding, M3.str(t, "entity"), t.optJSONObject("tap_action"), t.optBoolean("confirm", false),
            M3.str(t, "description"), if (type == "slots") resolveSlots(M3.objs(t.optJSONArray("slots")), dayStart, icon) else emptyList(),
            positive(t.opt("interval_hours"), 24.0), share(t.opt("warn_at"), 0.4), share(t.opt("due_at"), 0.15), M3.str(t, "due_text"), positive(t.opt("interval_days"), 30.0))
    }

    fun feedingSlotsFor(own: List<JSONObject>, count: Int?, t: (String) -> String): List<JSONObject> {
        if (own.isNotEmpty() && (count == null || count == own.size)) return own
        val n = feedingCount(count)
        if (own.isNotEmpty() && n < own.size) return own.take(n)
        return defaultFeedingSlots(n, t).mapIndexed { i, s -> own.getOrNull(i)?.let { M3.str(it, "entity") }?.let { e -> s.put("entity", e) } ?: s }
    }

    fun resolveTasks(card: JSONObject, t: (String) -> String, feedings: Int?): List<Task> {
        val dayStart = parseHm(card.optString("day_start")) ?: 0
        val own = card.optJSONArray("tasks")?.let { M3.objs(it) } ?: presetTasks(petType(card), t)
        val ownFeeding = own.firstOrNull { it.optString("id") == "feeding" }
        val ownSlots = M3.objs(card.optJSONArray("feeding_slots"))
        val perDay = if (card.has("feedings_per_day")) card.opt("feedings_per_day").let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() } else null
        val feedingSlots = feedingSlotsFor(ownSlots, feedings ?: (if (ownSlots.isNotEmpty()) null else perDay), t)
        val feeding = if (ownFeeding != null) {
            val c = JSONObject(ownFeeding.toString()).put("type", "slots")
            if (M3.str(c, "entity") == null) M3.str(card, "feeding_entity")?.let { c.put("entity", it) }
            if (M3.objs(c.optJSONArray("slots")).isEmpty()) c.put("slots", JSONArray(feedingSlots))
            resolveTask(c, dayStart, true)
        } else resolveTask(JSONObject().put("id", "feeding").put("name", t("pet_task_feed")).put("icon", "mdi:bowl-mix-outline").put("type", "slots")
            .put("entity", M3.str(card, "feeding_entity") ?: JSONObject.NULL).put("slots", JSONArray(feedingSlots)), dayStart, true)
        return listOf(feeding) + own.filter { it.optString("id") != "feeding" }.map { resolveTask(it, dayStart) }
    }

    /** Letzter Tagesbeginn ≤ jetzt (Wanduhr). */
    fun dayBase(now: Long, dayStart: Int): Long {
        val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.HOUR_OF_DAY, dayStart / 60); set(Calendar.MINUTE, dayStart % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (c.timeInMillis > now) c.add(Calendar.DAY_OF_MONTH, -1)
        return c.timeInMillis
    }
    private fun atOffset(base: Long, offset: Int) = Calendar.getInstance().apply { timeInMillis = base; add(Calendar.MINUTE, offset) }.timeInMillis

    /** input_datetime „2026-11-02 08:12:00“ (lokal), Zeitstempel ISO; 1970 = nie gesetzt. */
    fun parseDoneState(state: String?): Long? {
        if (state.isNullOrEmpty() || state == "unknown" || state == "unavailable") return null
        val ms = HaTime.parseMs(state, dateOnlyLocal = true)
        return ms?.takeIf { it >= DAY_MS }
    }

    /** Werte, die zurückgenommen wurden (auf einen Wert folgt ein früherer), zählen nicht. */
    fun keptTimes(values: List<Long?>): List<Long> { val seq = values.filterNotNull(); return seq.filterIndexed { i, v -> i == seq.size - 1 || v <= seq[i + 1] } }

    class Window(val start: Long, val from: Long, val end: Long)
    fun slotBounds(slots: List<Slot>): List<Pair<Int, Int>> {
        val starts = slots.mapIndexed { i, s -> if (i == 0) maxOf(0, s.offset - SLOT_LEAD_MIN) else maxOf(s.offset - SLOT_LEAD_MIN, slots[i - 1].offset) }
        return starts.mapIndexed { i, st -> st to (if (i + 1 < starts.size) starts[i + 1] else DAY_MIN) }
    }

    class SlotState(val status: String, val window: Window, val at: Long? = null)
    fun slotStates(slots: List<Slot>, base: Long, now: Long, times: (Int) -> List<Long>?): List<SlotState> =
        slotBounds(slots).mapIndexed { i, b ->
            val w = Window(atOffset(base, b.first), atOffset(base, slots[i].offset), atOffset(base, b.second))
            val list = times(i) ?: return@mapIndexed SlotState("unknown", w)
            val inside = list.filter { it >= w.start && it < w.end }
            when { inside.isNotEmpty() -> SlotState("done", w, inside.minOrNull()); now < w.from -> SlotState("upcoming", w); now >= w.end -> SlotState("missed", w); else -> SlotState("due", w) }
        }

    class Ring(val tone: String, val rest: Double, val elapsed: Long?, val overdue: Boolean)
    fun ringState(last: Long?, now: Long, hours: Double, warnAt: Double, dueAt: Double): Ring {
        if (last == null) return Ring("due", 0.0, null, true)
        val elapsed = maxOf(0L, now - last)
        val rest = (1 - elapsed / (hours * HOUR_MS)).coerceIn(0.0, 1.0)
        return Ring(if (rest <= dueAt) "due" else if (rest <= warnAt) "warn" else "ok", rest, elapsed, rest <= 0)
    }

    class Interval(val tone: String, val progress: Double, val daysLeft: Int, val daysAgo: Int?, val overdue: Boolean)
    private fun calendarDays(from: Long, to: Long): Int {
        fun noon(t: Long) = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        return Math.round((noon(to) - noon(from)).toDouble() / DAY_MS).toInt()
    }
    fun intervalState(last: Long?, now: Long, days: Double): Interval {
        if (last == null) return Interval("due", 1.0, 0, null, true)
        val dueAt = Calendar.getInstance().apply { timeInMillis = last; add(Calendar.DAY_OF_MONTH, days.toInt()) }.timeInMillis
        val daysLeft = calendarDays(now, dueAt)
        val progress = maxOf(0.0, (now - last) / (days * DAY_MS))
        val overdue = daysLeft <= 0
        return Interval(if (overdue) "due" else if (progress >= 0.8) "warn" else "ok", minOf(1.0, progress), daysLeft, calendarDays(last, now), overdue)
    }

    // ---- Futter (shared/pet-food.ts) ------------------------------------------------------------------------------

    fun reachDays(stock: Double?, portion: Double, perDay: Int): Double? = if (stock == null || portion <= 0 || perDay <= 0) null else maxOf(0.0, stock) / (portion * perDay)
    private fun roundTo(v: Double, places: Int): Double { val f = Math.pow(10.0, places.toDouble()); return Math.round(v * f) / f }
    fun readNumber(v: Any?): Double? = when (v) { null -> null; is Number -> v.toDouble(); else -> v.toString().takeIf { it.isNotEmpty() }?.replace(",", ".")?.toDoubleOrNull()?.takeIf { it.isFinite() } }
    fun foodDecimals(unit: String?, portion: Double): Int {
        val u = (unit ?: "").trim().lowercase()
        if (u == "g" || u == "ml") return 0
        if (u == "kg" || u == "l") return 1
        val text = portion.toString().removeSuffix(".0"); val dot = text.indexOf('.')
        return maxOf(1, if (dot < 0) 0 else minOf(2, text.length - dot - 1))
    }

    // ---- Karte ------------------------------------------------------------------------------------------------------

    private class Ring2(ctx: Context) : View(ctx) {
        var rest = 0.0; var color = 0; var track = 0
        private val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val box = RectF()
        override fun onDraw(c: Canvas) {
            val sw = width * 5f / 44f; pt.strokeWidth = sw
            box.set(sw / 2, sw / 2, width - sw / 2, height - sw / 2)
            pt.color = track; c.drawArc(box, 0f, 360f, false, pt)
            val r = maxOf(rest, if (rest > 0) 0.03 else 0.0)
            if (r > 0) { pt.color = color; c.drawArc(box, -90f, (360 * r).toFloat(), false, pt) }
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        fun t(k: String, vararg a: Pair<String, Any>) = M3.t(ctx, k, *a)
        val tx: (String) -> String = { t(it) }
        val type = petType(card)
        // m3-cards 2.19: Standard Theme-Primärfarbe, color: pet je Tier
        val accent = when (val c = card.optString("color").ifEmpty { "theme" }) { "pet" -> PET_COLORS.getValue(type); "theme" -> C.PRIMARY; else -> M3.color(c) ?: PET_COLORS.getValue(type) }
        val sec = C.TEXT
        val dayStart = parseHm(card.optString("day_start")) ?: 0
        var now = System.currentTimeMillis()
        var seen = HashMap<String, MutableList<Long?>>()   // geteilte Helfer: Tageswerte, Verlauf zuerst
        val lastSeen = HashMap<String, String?>()
        var historyFor = ""
        var undo: Pair<String, (() -> Unit)?>? = null
        var sprung: String? = null
        lateinit var render: () -> Unit

        class Tone(val solid: Int, val text: Int, val tile: Int, val tileText: Int, val well: Int, val wellInk: Int, val ink: Int)
        fun tone(color: Int): Tone { val solid = M3.fill(color); val tile = M3.tint(color, 12f); val well = M3.tint(color, 24f)
            return Tone(solid, M3.fill(color, 4.5), tile, M3.ink(color, tile, 4.5), well, M3.ink(color, well, 3.0), M3.on(solid)) }
        val neutralTile = M3.tint(C.TEXT, 5f)
        val neutral = Tone(sec, sec, neutralTile, HaUi.alpha(sec, 0.7f), M3.tint(C.TEXT, 8f), C.TEXT, C.TEXT)
        val tAccent = tone(accent); val tWarn = tone(WARN); val tError = tone(ERROR)
        fun toneOf(name: String) = when (name) { "accent" -> tAccent; "warn" -> tWarn; "error" -> tError; else -> neutral }

        fun feedingsOverride(): Int? = M3.str(card, "feedings_entity")?.let { p.state(it) }?.takeIf { it.state != "unavailable" && it.state != "unknown" }?.let { feedingCount(it.state) }
        fun tasks() = resolveTasks(card, tx, feedingsOverride())
        fun sharedEntities(ts: List<Task>): List<String> {
            val count = LinkedHashMap<String, Int>()
            for (task in ts) for (s in task.slots) (s.entity ?: task.entity)?.let { count[it] = (count[it] ?: 0) + 1 }
            return count.filter { it.value > 1 }.keys.toList()
        }
        val food = card.optJSONObject("food")
        fun stateOf(id: String?) = id?.let { p.state(it) }
        fun portion(): Double { val pv = food?.opt("portion"); val n = if (pv is String) readNumber(stateOf(pv)?.state) else readNumber(pv); return if (n != null && n > 0) n else 1.0 }
        fun foodState() = stateOf(food?.let { M3.str(it, "entity") })
        fun foodWritable() = food?.let { M3.str(it, "entity") }?.startsWith("input_number.") == true && foodState()?.let { it.state != "unavailable" } == true
        fun foodUnit(): String { val fromHelper = food?.let { M3.str(it, "unit_entity") }?.let { stateOf(it)?.state }?.takeIf { it != "unknown" && it != "unavailable" }
            return fromHelper ?: food?.let { M3.str(it, "unit") } ?: foodState()?.attrs?.optString("unit_of_measurement").orEmpty() }
        fun amount(v: Double): String { val u = foodUnit(); val n = java.text.NumberFormat.getNumberInstance(I18n.locale).apply { minimumFractionDigits = 0; maximumFractionDigits = foodDecimals(u, portion()) }.format(v)
            return if (u.isNotEmpty()) "$n $u" else n }
        fun setFood(v: Double) { food?.let { M3.str(it, "entity") }?.let { p.call("input_number.set_value", JSONObject().put("entity_id", it), JSONObject().put("value", v)) } }
        fun perDay(ts: List<Task>) = maxOf(1, ts.firstOrNull { it.feeding }?.slots?.size ?: 1)
        val use12 = M3.use12h(card, ctx)
        fun clock(ms: Long) = java.text.SimpleDateFormat(if (use12) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))
        fun hm(v: String) = (parseHm(v) ?: 0).let { m -> java.text.SimpleDateFormat(if (use12) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, m / 60); set(Calendar.MINUTE, m % 60) }.timeInMillis)) }
        // Intl.RelativeTimeFormat (kurz, numeric auto): „vor 5 Min.“, „vor 3 Std.“, „vor 2 Tagen“, „in 3 Tagen“, „gestern“
        fun relative(value: Long, unit: Int): String {
            val de = I18n.lang.startsWith("de"); val n = Math.abs(value)
            val word = when (unit) { 0 -> if (de) "Min." else "min."; 1 -> if (de) "Std." else "hr."; else -> if (de) (if (n == 1L) "Tag" else "Tagen") else (if (n == 1L) "day" else "days") }
            return when {
                unit == 2 && value == 0L -> if (de) "heute" else "today"
                unit == 2 && value == -1L -> if (de) "gestern" else "yesterday"
                unit == 2 && value == 1L -> if (de) "morgen" else "tomorrow"
                value < 0 -> if (de) "vor $n $word" else "$n $word ago"
                else -> "in $n $word"
            }
        }
        fun ago(ms: Long): String { val min = Math.round(ms / 60_000.0); if (min < 60) return relative(-maxOf(1, min), 0)
            val h = Math.round(min / 60.0); if (h < 48) return relative(-h, 1); return relative(-Math.round(h / 24.0), 2) }
        fun inDays(d: Int) = relative(d.toLong(), 2)
        fun every(d: Double): String { val n = d.toInt(); return if (n % 7 == 0 && n >= 14) t("pet_every_weeks", "n" to n / 7) else t("pet_every_days", "n" to n) }

        fun loadHistory(ids: List<String>, base: Long, key: String) {
            p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(base))
                .put("entity_ids", JSONArray(ids)).put("minimal_response", true).put("no_attributes", true)) { ok, msg ->
                val res = if (ok) msg.optJSONObject("result") else null
                f.post { if (historyFor != key || res == null) return@post
                    for (id in ids) { val rows = res.optJSONArray(id); val past = (0 until (rows?.length() ?: 0)).map { parseDoneState(rows!!.optJSONObject(it)?.optString("s")) }
                        seen[id] = (past + (seen[id] ?: mutableListOf())).toMutableList() }
                    render() } }
        }
        fun track(ts: List<Task>) {
            val shared = sharedEntities(ts)
            val base = dayBase(now, dayStart)
            val key = "$base|${shared.joinToString(",")}"
            if (key != historyFor) { historyFor = key; seen = HashMap(); lastSeen.clear(); if (shared.isNotEmpty()) loadHistory(shared, base, key) }
            for (id in shared) { val st = p.state(id)?.let { "${it.state}|${it.lc}" }
                if (lastSeen.containsKey(id) && lastSeen[id] == st) continue
                lastSeen[id] = st; seen.getOrPut(id) { mutableListOf() } += parseDoneState(p.state(id)?.state) }
        }

        fun writable(e: String?) = e != null && (e.startsWith("input_datetime.") || e.startsWith("input_button."))
        fun actionable(task: Task, e: String?) = task.tap != null || writable(e)
        fun showUndo(msg: String, back: (() -> Unit)?) { val mine = msg to back; undo = mine; render()
            f.postDelayed({ if (undo === mine) { undo = null; render() } }, 4000) }
        fun ask(task: Task, run: () -> Unit) {
            if (!task.confirm) { run(); return }
            val d = M3SheetDialog(p, card, t("pet_confirm_title", "task" to task.name), task.icon, accent)
            d.footerAction(t("pet_cancel"), false) { d.dismiss() }; d.footerAction(t("pet_confirm_ok"), true) { d.dismiss(); run() }; d.show()
        }
        fun done(task: Task, entity: String?, key: String, slot: Boolean) {
            val before = stateOf(entity)?.state
            var back: (() -> Unit)? = null
            when {
                task.tap != null -> M3.run(p, task.tap, entity, card = card)
                entity?.startsWith("input_datetime.") == true -> {
                    p.call("input_datetime.set_datetime", JSONObject().put("entity_id", entity), JSONObject().put("timestamp", System.currentTimeMillis() / 1000))
                    parseDoneState(before)?.let { prev -> back = { p.call("input_datetime.set_datetime", JSONObject().put("entity_id", entity), JSONObject().put("timestamp", prev / 1000)) } }
                }
                entity?.startsWith("input_button.") == true -> p.call("input_button.press", JSONObject().put("entity_id", entity))
                else -> return
            }
            sprung = key; f.postDelayed({ if (sprung == key) { sprung = null; render() } }, 700)
            var msg = if (task.feeding) t("pet_snack_fed") else t("pet_snack_done", "task" to task.name)
            val stock = readNumber(foodState()?.state)
            if (slot && task.feeding && food != null && food.optBoolean("auto_decrement", true) && foodWritable() && stock != null) {
                val por = portion(); setFood(roundTo(maxOf(0.0, stock - por), 6))
                msg = t("pet_snack_fed_food", "amount" to amount(por))
                val undoTime = back; back = { undoTime?.invoke(); setFood(stock) }
            }
            showUndo(msg, back)
        }
        fun tapSlot(task: Task, slot: Slot, st: SlotState, key: String) {
            when {
                st.status == "done" -> { showUndo(t("pet_snack_already", "time" to clock(st.at!!)), null); return }
                st.status in setOf("missed", "unknown", "unlinked") -> return
                now < st.window.start -> { showUndo(t("pet_snack_not_yet", "time" to clock(st.window.start)), null); return }
            }
            ask(task) { done(task, slot.entity ?: task.entity, key, true) }
        }
        fun editFood() {
            if (!foodWritable()) return
            val stock = readNumber(foodState()?.state)
            val d = M3SheetDialog(p, card, t("pet_food_edit"), "mdi:package-variant-closed", accent)
            val input = EditText(ctx).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText(stock?.let { java.text.DecimalFormat("0.######").format(it) } ?: ""); setTextColor(C.TEXT); setSingleLine() }
            d.content.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), ctx.dpi(8), ctx.dpi(16), ctx.dpi(8))
                addView(input, LinearLayout.LayoutParams(ctx.dpi(140), -2)); foodUnit().takeIf { it.isNotEmpty() }?.let { u -> addView(M3.text(ctx, 15f, 400).apply { text = u }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) } }, M3.lp())
            d.footerAction(t("pet_cancel"), false) { d.dismiss() }
            d.footerAction(t("pet_food_set"), true) { d.dismiss()
                val v = readNumber(input.text.toString())
                if (v != null && v >= 0) {
                    val max = readNumber(foodState()?.attrs?.opt("max"))
                    setFood(if (max != null) minOf(max, v) else v)
                    showUndo(t("pet_snack_saved"), stock?.let { s -> { setFood(s) } }) } }
            d.show()
        }

        // devices (m3-cards 2.19): Registrierung der Geräte-Entitäten, Zustände, Abos
        val devices = M3.objs(card.optJSONArray("devices"))
        val devState: (String) -> M3PetDevices.St? = { id -> p.state(id)?.let { M3PetDevices.St(it.state, it.attrs) } }
        fun catName(id: String) = when (Registry.categoryOf(id)) { 0 -> "config"; 1 -> "diagnostic"; else -> null }
        fun devRegistry(): Map<String, M3PetDevices.Entry> {
            val out = HashMap<String, M3PetDevices.Entry>()
            if (devices.isEmpty()) return out
            val byDevice = Registry.deviceEntities()
            for (d in devices) {
                M3.str(d, "device")?.let { dev -> byDevice[dev]?.forEach { id -> out[id] = M3PetDevices.Entry(dev, catName(id), Registry.isHidden(id)) } }
                d.optJSONArray("entities")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotEmpty() && it !in out }?.let { id ->
                    out[id] = M3PetDevices.Entry(Registry.deviceOf(id), catName(id), Registry.isHidden(id)) } }
            }
            return out
        }
        val devBound = HashSet<String>()
        val devWatched = HashSet<String>()
        val devTokens = ArrayList<Int>()
        // Geräte-Entitäten stehen meist nicht im Dashboard: einzeln abonnieren; solange die Verbindung fehlt (watch -1),
        // beim nächsten Zeichnen erneut versuchen
        fun watchDevices() {
            if (devices.isEmpty()) return
            val reg = devRegistry()
            for (d in devices) for (id in M3PetDevices.candidateIds(d, reg)) {
                if (devBound.add(id)) p.bind(id) { f.post { render() } }
                if (p.state(id) == null && id !in devWatched) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { devTokens += it; devWatched += id }
            }
        }

        // collapsible / default_collapsed (m3-cards 2.19): zugeklappt bleibt der Kopf mit der Stimmungszeile; ohne Kopf kein Pfeil
        val collapsible = M3.bool(card, "collapsible", false) && M3.bool(card, "show_header", true)
        val foldKey = "m3fold:pet:" + (M3.str(card, "name") ?: M3.str(card, "pet_type") ?: "pet")
        val prefs = ctx.getSharedPreferences("m3", Context.MODE_PRIVATE)
        var folded = collapsible && prefs.getBoolean(foldKey, M3.bool(card, "default_collapsed", false))
        render = render@{
            f.removeAllViews()
            now = System.currentTimeMillis()
            val ts = tasks(); track(ts)
            val base = dayBase(now, dayStart)
            val shared = sharedEntities(ts).toSet()
            class View2(val task: Task, val slots: List<SlotState>? = null, val ring: Ring? = null, val interval: Interval? = null, val unknown: Boolean = false, val unlinked: Boolean = false)
            val views = ts.map { task ->
                if (task.type == "slots") {
                    val slots = slotStates(task.slots, base, now) { i ->
                        val id = task.slots[i].entity ?: task.entity; val st = stateOf(id)
                        if (id == null || st == null || st.state == "unavailable") null
                        else if (id in shared) keptTimes((seen[id] ?: emptyList<Long?>()) + parseDoneState(st.state))
                        else listOfNotNull(parseDoneState(st.state)) }
                        .mapIndexed { i, s -> if ((task.slots[i].entity ?: task.entity) != null) s else SlotState("unlinked", s.window) }
                    View2(task, slots, unlinked = slots.all { it.status == "unlinked" })
                } else if (task.entity == null) View2(task, unlinked = true)
                else { val st = stateOf(task.entity)
                    if (st == null || st.state == "unavailable") View2(task, unknown = true)
                    else { val last = parseDoneState(st.state)
                        if (task.type == "ring") View2(task, ring = ringState(last, now, task.intervalHours, task.warnAt, task.dueAt))
                        else View2(task, interval = intervalState(last, now, task.intervalDays)) } }
            }
            // petMood
            val open = views.sumOf { v -> (v.slots?.count { it.status == "due" } ?: 0) + (if (v.ring?.tone == "due") 1 else 0) + (if (v.interval?.tone == "due") 1 else 0) }
            val overdue = views.any { (it.ring?.overdue == true && it.ring.tone == "due") || it.interval?.overdue == true }
            val mood = if (open == 0) "happy" else if (open > 2 || overdue) "error" else "warn"
            val moodTone = toneOf(when (mood) { "happy" -> "accent"; "warn" -> "warn"; else -> "error" })

            if (M3.bool(card, "show_header", true)) {
                val pets = M3.list(card.optJSONArray("pets")).map { it.toString().trim() }.filter { it.isNotEmpty() }
                val subtitle = when { mood != "happy" -> if (open == 1) t("pet_open_one") else t("pet_open_many", "n" to open)
                    pets.isEmpty() -> t("pet_all_done"); pets.size == 1 -> t("pet_content_one", "name" to pets[0])
                    else -> t("pet_content_many", "names" to (pets.dropLast(1).joinToString(", ") + (if (I18n.lang.startsWith("de")) " und " else " and ") + pets.last())) }
                var next: Pair<Long, String>? = null
                for (v in views) v.slots?.forEachIndexed { i, s -> if (s.status == "upcoming" && (next == null || s.window.from < next!!.first)) {
                    val sl = v.task.slots[i]; val n = if (v.task.feeding) sl.name else "${v.task.name} ${sl.name}".trim()
                    next = s.window.from to "$n · ${clock(s.window.from)}" } }
                val head = M3Header(ctx)
                val icon = M3.str(card, "icon") ?: PET_ICON.getValue(type)
                head.bind(icon, accent, 24f, M3.str(card, "name") ?: t("pet_default_name_$type"), subtitle)
                head.swatchBg.setColor(moodTone.well); head.icon.set(icon, moodTone.wellInk, false)
                if (mood != "happy") { head.sub.setTextColor(moodTone.text); head.sub.alpha = 1f }
                next?.let { n -> head.right.addView(M3.text(ctx, 12f, 400, sec).apply { alpha = 0.7f; text = n.second; fontFeatureSettings = "tnum" }) }
                if (collapsible) head.right.addView(M3Button(ctx, 22f, 14f) {
                    folded = !folded; prefs.edit().putBoolean(foldKey, folded).apply(); render() }.apply {
                        bind(M3.tint(accent, 7f), accent, "mdi:chevron-down"); this.icon.rotation = if (folded) 0f else 180f; contentDescription = M3.str(card, "name") ?: "" },
                    LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(8) })
                f.add(head)
                if (folded) return@render
            }

            fun slotGroup(v: View2?, title: String) {
                val slots = v?.slots?.takeIf { it.isNotEmpty() } ?: return
                val n = slots.size
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 13f, 500, sec).apply { alpha = 0.7f; text = title; setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0) })
                    val compact = n == 3
                    val grid = M3Flow(ctx, ctx.dpi(8), ctx.dpi(8), if (n >= 4) ctx.dpi(140) else 0, if (n < 4) n else 0)
                    slots.forEachIndexed { i, st ->
                        val task = v.task; val slot = task.slots[i]
                        val key = "${task.id}:${slot.name}:${slot.from}"; val entity = slot.entity ?: task.entity
                        val tn = toneOf(when (st.status) { "done" -> "accent"; "due" -> "warn"; "missed" -> "error"; else -> "neutral" })
                        val name = if (n == 1 && task.feeding) task.name else slot.name
                        val status = when (st.status) { "done" -> t("pet_slot_at", "time" to clock(st.at!!)); "due" -> t("pet_slot_due"); "missed" -> t("pet_slot_missed")
                            "unlinked" -> t("pet_unlinked"); "unknown" -> "–"; else -> t("pet_slot_from", "time" to hm(slot.from)) }
                        val dim = st.status == "unknown" || st.status == "unlinked"
                        val disabled = dim || st.status == "missed" || (!actionable(task, entity) && st.status != "done")
                        val bg = if (st.status == "upcoming") neutralTile else tn.tile
                        val wellSize = if (compact) 32 else 40
                        grid.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(64)
                            setPadding(ctx.dpi(if (compact) 8 else 12), ctx.dpi(10), ctx.dpi(if (compact) 8 else 12), ctx.dpi(10)); background = M3.rounded(bg, 18f, ctx); if (dim) alpha = 0.5f
                            val done = st.status == "done"
                            addView(FrameLayout(ctx).apply { background = M3.rounded(if (done) tAccent.solid else tn.well, if (done) wellSize / 2f else 12f, ctx)
                                addView(IconView(ctx, if (compact) 18 else 20, false).apply { gravity = Gravity.CENTER; set(if (done) "mdi:check" else slot.icon, if (done) tAccent.ink else tn.wellInk, false) }, FrameLayout.LayoutParams(-1, -1))
                                if (sprung == key) { scaleX = 0.6f; scaleY = 0.6f; animate().scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start() } },
                                LinearLayout.LayoutParams(ctx.dpi(wellSize), ctx.dpi(wellSize)))
                            addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                                addView(M3.text(ctx, if (compact) 14f else 15f, 600).apply { text = name; ellipsize = TextUtils.TruncateAt.END })
                                addView(M3.text(ctx, if (compact) 12f else 13f, 400, if (st.status == "upcoming") sec else tn.tileText).apply { text = status; if (st.status == "upcoming") alpha = 0.7f; ellipsize = TextUtils.TruncateAt.END }) },
                                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(if (compact) 8 else 12) })
                            if (!disabled) setOnClickListener { tapSlot(task, slot, st, key) } })
                    }
                    addView(grid, M3.lp().apply { topMargin = ctx.dpi(8) }) })
            }
            slotGroup(views.firstOrNull { it.task.feeding }, t("pet_feed_today"))
            // Futtervorrat
            if (food != null && M3.str(food, "entity") != null) {
                val st = foodState(); val stock = readNumber(st?.state)
                val reach = reachDays(stock, portion(), perDay(ts))
                val low = reach != null && reach < food.optDouble("low_threshold_days", 5.0)
                val reachText = when { reach == null -> ""; reach < 1 -> t("pet_food_reach_less"); Math.round(reach) == 1L -> t("pet_food_reach_one"); else -> t("pet_food_reach", "n" to Math.floor(reach).toInt()) }
                val tn = if (low) tWarn else neutral
                val bg = if (low) tWarn.tile else neutralTile
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48); setPadding(ctx.dpi(12), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6)); background = M3.rounded(bg, 18f, ctx)
                    if (st == null || st.state == "unavailable") alpha = 0.5f
                    addView(IconView(ctx, 20, false).apply { set(if (low) "mdi:package-variant" else "mdi:package-variant-closed", tn.wellInk, false) }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 14f, 600).apply { text = stock?.let { amount(it) } ?: "–"; fontFeatureSettings = "tnum" })
                        if (reachText.isNotEmpty()) addView(M3.text(ctx, 12f, 400, if (low) tWarn.tileText else sec).apply { text = reachText; if (!low) alpha = 0.7f }) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                    fun chip(icon: String, label: String, filled: Boolean, click: () -> Unit) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                        val solid = if (low) tWarn.solid else tAccent.solid
                        val cb = if (filled) solid else M3.tint(if (low) WARN else sec, 18f); val fg = if (filled) M3.on(solid) else C.TEXT
                        background = M3.rounded(cb, 15f, ctx)
                        addView(IconView(ctx, 16, false).apply { set(icon, fg, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) })
                        addView(M3.text(ctx, 13f, 600, fg).apply { text = label })
                        setOnClickListener { click() } }
                    if (low) food.optJSONObject("buy_action")?.let { a -> addView(chip("mdi:cart-plus", t("pet_food_buy"), true) { M3.run(p, a, null, card = card); showUndo(t("pet_snack_buy"), null) },
                        LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { marginStart = ctx.dpi(6) }) }
                    if (foodWritable()) {
                        addView(chip("mdi:plus", t("pet_food_refill"), false) {
                            val s0 = readNumber(foodState()?.state)
                            if (s0 != null) {
                                val amt = food.optDouble("refill_amount", 0.0).takeIf { it > 0 } ?: roundTo(portion() * perDay(tasks()) * 7, 3)
                                val max = readNumber(foodState()?.attrs?.opt("max"))
                                val next = roundTo(maxOf(0.0, s0) + amt, 6).let { if (max != null) minOf(max, it) else it }
                                setFood(next); showUndo(t("pet_snack_refilled", "amount" to amount(amt))) { setFood(s0) } } },
                            LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { marginStart = ctx.dpi(6) })
                        addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 8f), 16f, ctx); contentDescription = t("pet_food_edit")
                            addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:dots-horizontal", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                            setOnClickListener { editFood() } }, LinearLayout.LayoutParams(ctx.dpi(32), ctx.dpi(32)).apply { marginStart = ctx.dpi(6) })
                        setOnLongClickListener { editFood(); true }
                    } })
            }
            // Geräte (devices, m3-cards 2.19): nach dem Futtervorrat, vor den weiteren Aufgaben
            if (devices.isNotEmpty()) {
                watchDevices()
                val reg = devRegistry()
                devices.forEachIndexed { di, dcfg ->
                    val plan = M3PetDevices.plan(dcfg, devState, reg)
                    if (plan.entities.isEmpty()) return@forEachIndexed
                    val devName = M3.str(dcfg, "name") ?: M3.str(dcfg, "device")?.let { Registry.deviceName(it) }
                    val name = devName ?: t("pet_device_kind_${plan.kind}")
                    val icon = M3.str(dcfg, "icon") ?: M3PetDevices.DEVICE_ICON.getValue(plan.kind)
                    fun stateText(id: String) = p.state(id)?.let { M3.stateWithUnit(id, it) } ?: "–"
                    fun label(id: String) = M3PetDevices.shortName(p.state(id)?.attrs?.opt("friendly_name") as? String, devName, id)
                    val meta = listOfNotNull(plan.status?.let { stateText(it) }) + plan.stats.map { "${label(it)} ${stateText(it)}" }
                    val err = plan.problems.isNotEmpty()
                    val tileBg = if (err) tError.tile else neutralTile
                    val camera = if (dcfg.optBoolean("show_camera", true)) plan.camera else null
                    f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(12), ctx.dpi(10), ctx.dpi(10), ctx.dpi(10)); background = M3.rounded(tileBg, 18f, ctx)
                        contentDescription = name
                        // Kopfzeile: Symbol, Name, Status · Zahlen; Kamerabild rechts
                        addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                                val well = if (err) tError.well else M3.tint(accent, 20f); val wellInk = if (err) tError.wellInk else tAccent.text
                                addView(FrameLayout(ctx).apply { background = M3.rounded(well, 12f, ctx)
                                    addView(IconView(ctx, 20, false).apply { gravity = Gravity.CENTER; set(icon, wellInk, false) }, FrameLayout.LayoutParams(-1, -1)) },
                                    LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)))
                                addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                                    addView(M3.text(ctx, 14f, 600).apply { text = name; ellipsize = TextUtils.TruncateAt.END })
                                    if (meta.isNotEmpty()) addView(M3.text(ctx, 12f, 400, if (err) tError.tileText else neutral.tileText).apply { text = meta.joinToString(" · "); ellipsize = TextUtils.TruncateAt.END }) },
                                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                                (plan.status ?: plan.entities.firstOrNull())?.let { target -> setOnClickListener { M3DetailSheet.open(p, card, target) } } },
                                LinearLayout.LayoutParams(0, -2, 1f))
                            camera?.let { cam -> addView(FrameLayout(ctx).apply { background = M3.rounded(if (err) tError.well else neutral.well, 12f, ctx); clipToOutline = true
                                contentDescription = label(cam)
                                val pic = p.state(cam)?.attrs?.opt("entity_picture") as? String
                                if (!pic.isNullOrEmpty()) addView(android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; Images.load(pic, this, ctx.dpi(72), false) }, FrameLayout.LayoutParams(-1, -1))
                                else addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set("mdi:cctv", neutral.wellInk, false) }, FrameLayout.LayoutParams(-1, -1))
                                setOnClickListener { M3DetailSheet.open(p, card, cam) } }, LinearLayout.LayoutParams(ctx.dpi(72), ctx.dpi(48)).apply { marginStart = ctx.dpi(10) }) } }, M3.lp())
                        // Störungen
                        if (plan.problems.isNotEmpty()) addView(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply {
                            for (id in plan.problems) addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); minimumHeight = ctx.dpi(32)
                                background = M3.rounded(M3.tint(ERROR, 18f), 15f, ctx)
                                addView(IconView(ctx, 16, false).apply { set("mdi:alert-circle-outline", tError.text, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) })
                                addView(M3.text(ctx, 13f, 600, tError.text).apply { text = if (id.startsWith("binary_sensor.")) label(id) else "${label(id)}: ${stateText(id)}" }) },
                                ViewGroup.LayoutParams(-2, ctx.dpi(32))) }, M3.lp().apply { topMargin = ctx.dpi(10) })
                        // Füllstände
                        for (id in plan.levels) {
                            val v = p.state(id)?.state?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { it / 100 } ?: 0.0
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                                addView(M3.text(ctx, 12f, 400, if (err) tError.tileText else neutral.tileText).apply { text = label(id) }, LinearLayout.LayoutParams(-2, -2))
                                addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 10f), 3f, ctx); clipToOutline = true
                                    val w = if (v >= 1) 1.0 else maxOf(if (v > 0) 0.03 else 0.0, maxOf(0.0, v))
                                    addView(View(ctx).apply { background = M3.rounded(tAccent.solid, 3f, ctx) }, FrameLayout.LayoutParams(0, -1))
                                    addOnLayoutChangeListener { fl, l, _, r, _, _, _, _, _ -> val c = (fl as FrameLayout).getChildAt(0); val px = ((r - l) * w).toInt()
                                        if (c.layoutParams.width != px) fl.post { c.layoutParams = FrameLayout.LayoutParams(px, -1) } } },
                                    LinearLayout.LayoutParams(0, ctx.dpi(6), 1f).apply { marginStart = ctx.dpi(10); marginEnd = ctx.dpi(10) })
                                addView(M3.text(ctx, 12f, 600).apply { text = stateText(id); fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(-2, -2)) },
                                M3.lp().apply { topMargin = ctx.dpi(10) })
                        }
                        // Tasten: Füttern (Portion), Reinigen, weitere; die erste gefüllt
                        if (plan.actions.isNotEmpty()) addView(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply {
                            plan.actions.forEachIndexed { j, a ->
                                val key = "dev:$di:$j"
                                val feed = a.kind == "feed_select" || a.kind == "feed_button"
                                val aIcon = if (feed) "mdi:food-drumstick-outline" else if (a.kind == "clean") "mdi:broom" else "mdi:gesture-tap-button"
                                val aLabel = if (feed) t("pet_device_feed") else if (a.kind == "clean" && a.entity.startsWith("vacuum.")) t("pet_device_clean") else label(a.entity)
                                val portion = if (a.kind == "feed_select") M3.str(dcfg, "feed_portion")?.takeIf { it in a.options } else null
                                fun runAction(option: String?) {
                                    val id = a.entity; val target = JSONObject().put("entity_id", id)
                                    when (id.substringBefore('.')) {
                                        "select" -> p.call("select.select_option", target, JSONObject().put("option", option))
                                        "vacuum" -> p.call("vacuum.start", target)
                                        "script" -> p.call("script.turn_on", target)
                                        else -> p.call("button.press", target)
                                    }
                                    sprung = key; f.postDelayed({ if (sprung == key) { sprung = null; render() } }, 700)
                                    // Füttern oder Reinigen hakt die Aufgabe ab, als wäre sie hier angetippt
                                    val tickId = M3PetDevices.tickTask(dcfg, plan.kind)
                                    val view = if ((feed || a.kind == "clean") && tickId != null) views.firstOrNull { it.task.id == tickId } else null
                                    if (view != null && !view.unlinked && !view.unknown) {
                                        if (view.task.type == "slots") {
                                            val i = view.slots?.indexOfFirst { it.status == "due" } ?: -1
                                            if (i >= 0) { done(view.task, view.task.slots[i].entity ?: view.task.entity, key, true); return }
                                        } else { done(view.task, view.task.entity, key, false); return }
                                    }
                                    showUndo(if (feed) (option?.let { t("pet_device_fed_portion", "portion" to it) } ?: t("pet_device_fed")) else t("pet_device_started", "name" to aLabel), null)
                                }
                                val main = j == 0
                                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0)
                                    val cb = if (main) tAccent.solid else M3.tint(sec, 18f); val fg = if (main) tAccent.ink else C.TEXT
                                    background = M3.rounded(cb, 15f, ctx)
                                    addView(IconView(ctx, 16, false).apply { set(aIcon, fg, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) })
                                    addView(M3.text(ctx, 13f, 600, fg).apply { text = if (portion != null) "$aLabel · $portion" else aLabel })
                                    if (sprung == key) { scaleX = 0.9f; scaleY = 0.9f; animate().scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start() }
                                    setOnClickListener { v ->
                                        if (a.kind == "feed_select" && portion == null) android.widget.PopupMenu(ctx, v).apply {
                                            a.options.forEachIndexed { i, o -> menu.add(0, i, i, o) }
                                            setOnMenuItemClickListener { mi -> runAction(a.options[mi.itemId]); true }; show() }
                                        else runAction(portion) } },
                                    ViewGroup.LayoutParams(-2, ctx.dpi(32)))
                            } }, M3.lp().apply { topMargin = ctx.dpi(10) })
                    })
                }
            }
            views.filter { it.task.type == "slots" && !it.task.feeding }.forEach { slotGroup(it, t("pet_task_today", "task" to it.task.name)) }

            fun ringTone(v: View2) = if (v.unknown || v.unlinked) neutral else toneOf(when (v.ring?.tone) { "due" -> "error"; "warn" -> "warn"; null -> "neutral"; else -> "accent" })
            fun intTone(v: View2) = if (v.unknown || v.unlinked) neutral else toneOf(when (v.interval?.tone) { "due" -> "error"; "warn" -> "warn"; null -> "neutral"; else -> "accent" })
            fun intWhen(v: View2): String { val r = v.interval
                return when { v.unlinked -> t("pet_unlinked"); v.unknown || r == null -> "–"; r.daysAgo == null -> t("pet_never"); r.daysLeft < 0 -> t("pet_overdue"); r.daysLeft == 0 -> t("pet_due_today"); else -> inDays(r.daysLeft) } }
            fun intMeta(v: View2) = listOfNotNull(v.task.description, v.interval?.daysAgo?.let { t("pet_last_ago", "ago" to inDays(-it)) }, every(v.task.intervalDays)).joinToString(" · ")
            fun bar(v: View2, tn: Tone): View = FrameLayout(ctx).apply { background = M3.rounded(M3.tint(C.TEXT, 10f), 3f, ctx); clipToOutline = true
                val pr = v.interval?.progress ?: 0.0; val w = maxOf(if (pr > 0) 0.03 else 0.0, pr)
                addView(View(ctx).apply { background = M3.rounded(tn.solid, 3f, ctx) }, FrameLayout.LayoutParams(0, -1))
                addOnLayoutChangeListener { fl, l, _, r, _, _, _, _, _ -> val c = (fl as FrameLayout).getChildAt(0); val px = ((r - l) * w).toInt()
                    if (c.layoutParams.width != px) fl.post { c.layoutParams = FrameLayout.LayoutParams(px, -1) } } }
            fun well(task: Task, tn: Tone, key: String) = FrameLayout(ctx).apply { background = M3.rounded(tn.well, 16f, ctx)
                addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(task.icon, tn.wellInk, false) }, FrameLayout.LayoutParams(-1, -1))
                if (sprung == key) { scaleX = 0.6f; scaleY = 0.6f; animate().scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start() } }
            fun tile(v: View2, wide: Boolean): View {
                val task = v.task; val ring = task.type == "ring"
                val key = (if (ring) "ring:" else "int:") + task.id
                val tn = if (ring) ringTone(v) else intTone(v)
                val rs = v.ring
                val status = if (ring) when { v.unlinked -> t("pet_unlinked"); v.unknown -> "–"; rs?.elapsed == null -> t("pet_never"); rs.tone == "due" -> task.dueText ?: t("pet_due"); else -> ago(rs.elapsed) } else intWhen(v)
                val disabled = v.unknown || v.unlinked || !actionable(task, task.entity)
                val ringV = if (ring) Ring2(ctx).apply { rest = rs?.rest ?: 0.0; color = tn.solid; track = M3.tint(C.TEXT, 10f) } else null
                val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(M3.text(ctx, 15f, 600).apply { text = task.name; ellipsize = TextUtils.TruncateAt.END })
                    addView(M3.text(ctx, 13f, 400, tn.tileText).apply { text = status; ellipsize = TextUtils.TruncateAt.END })
                    if (!ring) addView(bar(v, tn), LinearLayout.LayoutParams(-1, ctx.dpi(6)).apply { topMargin = ctx.dpi(6) }) }
                val box: LinearLayout = if (wide) LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    addView(well(task, tn, key), LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                    addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    ringV?.let { addView(it, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(12) }) } }
                else object : LinearLayout(ctx) {
                    // Quadrat (aspect-ratio 1), min 128, max 184
                    override fun onMeasure(w: Int, h: Int) { val wd = MeasureSpec.getSize(w); val ht = wd.coerceIn(ctx.dpi(128), ctx.dpi(184))
                        super.onMeasure(w, MeasureSpec.makeMeasureSpec(ht, MeasureSpec.EXACTLY)) }
                }.apply { orientation = LinearLayout.VERTICAL
                    addView(LinearLayout(ctx).apply { addView(well(task, tn, key), LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44))); addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        ringV?.let { addView(it, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44))) } }, M3.lp())
                    addView(View(ctx), LinearLayout.LayoutParams(-1, 0, 1f))
                    addView(texts, M3.lp()) }
                return box.apply { setPadding(ctx.dpi(14), ctx.dpi(14), ctx.dpi(14), ctx.dpi(14)); background = M3.rounded(tn.tile, 22f, ctx); if (v.unknown || v.unlinked) alpha = 0.5f
                    if (!disabled) setOnClickListener { ask(task) { done(task, task.entity, key, false) } } }
            }
            // gridLayout: alle Ring-Aufgaben, dazu die erste Intervall-Aufgabe, wenn eine Zelle frei bleibt
            val rings = views.filter { it.task.type == "ring" }; val ints = views.filter { it.task.type == "interval" }
            val fillCell = rings.size % 2 == 1 && ints.isNotEmpty()
            val tiles = if (fillCell) rings + ints[0] else rings
            val rows = if (fillCell) ints.drop(1) else ints
            if (tiles.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                tiles.chunked(2).forEachIndexed { ri, pair -> addView(LinearLayout(ctx).apply {
                    pair.forEachIndexed { i, v -> addView(tile(v, pair.size == 1), LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = ctx.dpi(8) }) } },
                    M3.lp().apply { if (ri > 0) topMargin = ctx.dpi(8) }) } })
            for (v in rows) {
                val tn = intTone(v); val key = "int:${v.task.id}"
                val disabled = v.unknown || v.unlinked || !actionable(v.task, v.task.entity)
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), ctx.dpi(14), ctx.dpi(14), ctx.dpi(14))
                    background = M3.rounded(if (tn === tError) tn.tile else neutralTile, 22f, ctx); if (v.unknown || v.unlinked) alpha = 0.5f
                    addView(well(v.task, tn, key), LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM
                            addView(M3.text(ctx, 15f, 600).apply { text = v.task.name; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(M3.text(ctx, 13f, 400, if (tn === tAccent) sec else tn.text).apply { text = intWhen(v); if (tn === tAccent) alpha = 0.7f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) })
                        addView(bar(v, tn), LinearLayout.LayoutParams(-1, ctx.dpi(6)).apply { topMargin = ctx.dpi(6) })
                        addView(M3.text(ctx, 12f, 400, sec, 2).apply { text = intMeta(v); alpha = 0.7f }, M3.lp().apply { topMargin = ctx.dpi(6) }) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(14) })
                    if (!disabled) setOnClickListener { ask(v.task) { done(v.task, v.task.entity, key, false) } } })
            }
            // Ersatz für showSnackbar: Zeile mit „Rückgängig“ unten in der Karte, 4 s
            undo?.let { u -> val ub = M3.mix(M3.surface, C.TEXT, 0.85f); val fg = M3.on(ub)
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(16), 0, ctx.dpi(8), 0); background = M3.rounded(ub, 12f, ctx)
                    addView(M3.text(ctx, 14f, 400, fg).apply { text = u.first; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                    u.second?.let { back -> addView(M3.text(ctx, 14f, 600, M3.ink(accent, ub, 4.5)).apply { text = t("pet_snack_undo"); gravity = Gravity.CENTER; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                        setOnClickListener { back(); undo = null; render() } }, LinearLayout.LayoutParams(-2, -1)) } }, LinearLayout.LayoutParams(-1, ctx.dpi(48))) }
        }

        val ids = LinkedHashSet<String>()
        for (task in tasks()) { task.entity?.let { ids += it }; task.slots.forEach { s -> s.entity?.let { ids += it } } }
        listOfNotNull(M3.str(card, "feeding_entity"), M3.str(card, "feedings_entity"), food?.let { M3.str(it, "entity") }, food?.let { M3.str(it, "unit_entity") },
            (food?.opt("portion") as? String)).forEach { ids += it }
        val tokens = HashMap<String, Int>()
        var bound = false
        for (id in ids) { p.bind(id) { if (bound) render() }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
        bound = true
        watchDevices()
        // Minutentakt (VisibleTicker „minute“)
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow) { render(); f.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L) } } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000L - System.currentTimeMillis() % 60_000L); watchDevices() }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick); tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear(); devTokens.forEach { p.client?.unsubscribe(it) }; devTokens.clear(); devWatched.clear() } })
        render()
        return f
    }
}
