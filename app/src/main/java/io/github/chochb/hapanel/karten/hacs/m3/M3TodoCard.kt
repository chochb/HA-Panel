package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.graphics.Paint
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-todo-card (src/m3-todo-card.ts): Kopf (Symbol 46/17, Name 15/700 bzw. Listenwahl, „x offen · y erledigt“, Zähler 30),
 * Eingabe 50/25 + Knopf 50/18, Schnell-Chips 30, offene Zeilen 50/17 (Haken 24, Radius 12/7), Gruppen per „Kategorie:“,
 * langes Drücken 500 ms = Umbenennen/Löschen, erledigt-Aufklapper 42/18 mit „Erledigte löschen“ (4 s scharf), Zeilen 40/14.
 * Einträge per WS todo/item/list, neu geladen bei jeder Zustandsänderung. Ohne entity: alle todo.* (Listenwahl).
 */
object M3TodoCard : CardType {
    override val types = setOf("custom:m3-todo-card")
    override val specs = mapOf("custom:m3-todo-card" to """{"keys": ["accent_color", "accent_opacity", "add_position", "animation", "card_background", "card_version", "corners", "detail_mode", "entities", "entity", "exclude_area", "exclude_entities", "exclude_labels", "glass_background", "group_by_category", "icon", "include_area", "include_labels", "max_quick_add", "name", "prevent_duplicates", "quick_add", "quick_add_mode", "radius", "reorderable", "secondary_text_color", "show_clear_completed", "show_completed", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private class Item(val uid: String, val summary: String, var done: Boolean)
    private const val CHOICE_KEY = "m3_todo_list_choice"
    private val choiceCache = HashMap<String, String>()

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val sec = C.TEXT
        val accent = M3.color(card.opt("accent_color")) ?: M3.DRY_AUTO
        val tint = M3.tint(accent, card.optDouble("accent_opacity", 18.0).toFloat())
        val accFg = M3.ink(accent, tint)
        fun strs(k: String) = card.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } } ?: emptyList()
        val named = strs("entities").let { l -> val e = M3.str(card, "entity"); if (l.isEmpty()) listOfNotNull(e) else (l + listOfNotNull(e)).distinct() }
        fun lists(): List<String> {
            if (named.isNotEmpty()) return named
            val exc = strs("exclude_entities").toSet(); val incA = strs("include_area").toSet(); val excA = strs("exclude_area").toSet()
            return Registry.idsIn(setOf("todo")).filter { id -> id !in exc && !Registry.isHidden(id) &&
                (incA.isEmpty() || Registry.areaIdOf(id) in incA) && Registry.areaIdOf(id) !in excA }
                .sortedBy { (p.state(it)?.attrs?.optString("friendly_name") ?: it).lowercase() }
        }
        val choiceId = if (named.isNotEmpty()) named.joinToString("|") else "*"
        var selected: String? = choiceCache[choiceId]
        var items = listOf<Item>()
        var loadedFor: String? = null; var lastKey: String? = null
        var expanded = false; var clearArmed = false; var editing: String? = null
        var pulse: String? = null
        val showCompleted = M3.bool(card, "show_completed", true)

        fun active(): String? { val l = lists(); return selected?.takeIf { it in l } ?: M3.str(card, "entity")?.takeIf { it in l } ?: l.firstOrNull() }
        fun supports(id: String, bit: Int) = ((p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0) and bit) != 0
        fun available(id: String) = p.state(id)?.state.let { it != null && it != "unavailable" && it != "unknown" }

        lateinit var render: () -> Unit
        fun load(id: String) {
            val req = JSONObject().put("type", "todo/item/list").put("entity_id", id)
            p.client?.request(req) { ok, msg -> f.post {
                if (ok && id == active()) {
                    val arr = msg.optJSONObject("result")?.optJSONArray("items") ?: JSONArray()
                    items = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { showCompleted || it.optString("status") == "needs_action" }
                        .map { Item(it.optString("uid"), it.optString("summary"), it.optString("status") == "completed") }
                    loadedFor = id; render()
                } } }
        }
        fun maybeFetch() { val id = active() ?: return; val st = p.state(id) ?: return
            val key = "$id|${st.state}|${st.lc}"; if (key == lastKey) return; lastKey = key; load(id) }
        fun call(svc: String, data: JSONObject) { val id = active() ?: return
            p.call("todo.$svc", JSONObject().put("entity_id", id), data)
            f.postDelayed({ lastKey = null; maybeFetch() }, 700) }
        fun move(uid: String, prev: String?) { val id = active() ?: return
            val req = JSONObject().put("type", "todo/item/move").put("entity_id", id).put("uid", uid); if (prev != null) req.put("previous_uid", prev)
            p.client?.request(req) { _, _ -> f.post { lastKey = null; maybeFetch() } } }

        fun check(done: Boolean, size: Int): View = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(if (done) 7f else 12f)
                if (done) { setColor(accent); setStroke(ctx.dpi(2), accFg) } else setStroke(ctx.dpi(2), 0x59FFFFFF) }
            if (done) addView(IconView(ctx, 15, false).apply { gravity = Gravity.CENTER; set("mdi:check", 0xFF1C1C1C.toInt(), false) }, FrameLayout.LayoutParams(-1, -1))
            layoutParams = LinearLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size)) }
        fun rowBase(h: Int, r: Float) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(M3.tint(C.TEXT, 6f), r, ctx); minimumHeight = ctx.dpi(h) }
        val input = EditText(ctx).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; setSingleLine()
            setTextColor(C.TEXT); textSize = 14f; typeface = Theme.typeface(400); hint = M3.t(ctx, "todo_add_placeholder")
            setHintTextColor(HaUi.alpha(sec, 0.45f)); setPadding(ctx.dpi(18), 0, ctx.dpi(18), 0); imeOptions = EditorInfo.IME_ACTION_DONE
            val bg = GradientDrawable().apply { cornerRadius = ctx.dpf(25f); setColor(M3.tint(C.TEXT, 7f)) }; background = bg
            // ab 2.54 (HP-125): Spracheingabe (Mikro im Feld) wie beim HA-Todo-Feld
            Dictate.attach(this) { _, has -> bg.cornerRadius = ctx.dpf(if (has) 16f else 25f); bg.setColor(M3.tint(C.TEXT, if (has) 11f else 7f)) } }
        fun add(text0: String) {
            val text = text0.trim(); val id = active() ?: return; if (text.isEmpty() || !available(id)) return
            if (M3.bool(card, "prevent_duplicates", true)) items.firstOrNull { !it.done && it.summary.equals(text, true) }?.let { hit ->
                pulse = hit.uid; render(); f.postDelayed({ pulse = null; render() }, 900); input.setText(""); return }
            input.setText(""); call("add_item", JSONObject().put("item", text))
            if (card.optString("add_position") == "top" && supports(id, 8)) f.postDelayed({ items.firstOrNull { !it.done && it.summary == text }?.let { move(it.uid, null) } }, 1500)
        }
        input.setOnEditorActionListener { v, a, e -> if (a == EditorInfo.IME_ACTION_DONE || e?.keyCode == KeyEvent.KEYCODE_ENTER) { add(v.text.toString()); true } else false }

        fun toggle(it: Item) { val id = active() ?: return; if (!available(id)) return
            it.done = !it.done; render(); call("update_item", JSONObject().put("item", it.uid).put("status", if (it.done) "completed" else "needs_action")) }

        fun openRow(it: Item, label: String): View {
            if (editing == it.uid) return rowBase(50, 17f).apply {
                val ed = EditText(ctx).apply { setText(it.summary); setSingleLine(); background = null; setPadding(0, 0, 0, 0); textSize = 13f
                    typeface = Theme.typeface(500); setTextColor(C.TEXT); imeOptions = EditorInfo.IME_ACTION_DONE
                    setOnEditorActionListener { v, _, _ -> val t = v.text.toString().trim(); editing = null
                        if (t.isNotEmpty() && t != it.summary) call("update_item", JSONObject().put("item", it.uid).put("rename", t)); render(); true } }
                addView(ed, LinearLayout.LayoutParams(0, -2, 1f))
                addView(IconView(ctx, 18, false).apply { set("mdi:trash-can-outline", 0xFFE57368.toInt(), false)
                    setOnClickListener { _ -> editing = null; call("remove_item", JSONObject().put("item", it.uid)); render() } },
                    LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginStart = ctx.dpi(8) })
                post { ed.requestFocus(); ed.setSelection(ed.text.length) } }
            return rowBase(50, 17f).apply {
                if (pulse == it.uid) (background as GradientDrawable).setColor(tint)
                addView(check(it.done, 24))
                val shown = if (label.isNotEmpty() && it.summary.startsWith("$label", true)) it.summary.substringAfter(':').trim() else it.summary
                addView(M3.text(ctx, 13f, if (it.done) 400 else 500).apply { text = shown; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    if (it.done) { alpha = 0.55f; paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG } },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                setOnClickListener { _ -> toggle(it) }
                setOnLongClickListener { _ -> if (available(active() ?: "")) { editing = it.uid; render() }; true } }
        }

        render = render@{
            f.removeAllViews()
            val id = active()
            if (id == null) { f.add(M3.text(ctx, 12f, 400, sec).apply { text = M3.t(ctx, "todo_no_lists"); alpha = 0.45f; gravity = Gravity.CENTER
                setPadding(0, ctx.dpi(10), 0, ctx.dpi(10)) }); return@render }
            val st = p.state(id)
            if (loadedFor != id) items = emptyList()
            val open = items.filter { !it.done }; val done = items.filter { it.done }
            val avail = available(id)
            val picker = lists().size > 1
            // Kopf
            val head = M3Header(ctx, 46, 17f, 24)
            val name = (if (picker) null else M3.str(card, "name")) ?: st?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: id
            head.bind(M3.str(card, "icon") ?: "mdi:cart-outline", accent, 0f, name, M3.t(ctx, "todo_open_done", "offen" to open.size, "erledigt" to done.size))
            (head.swatch.background as GradientDrawable).setColor(tint); head.icon.set(M3.str(card, "icon") ?: "mdi:cart-outline", accFg, false)
            head.sub.alpha = 0.6f
            if (picker) {
                val texts = head.name.parent as LinearLayout; texts.removeView(head.name)
                val nameRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    addView(head.name, LinearLayout.LayoutParams(-2, -2, 0f)); addView(IconView(ctx, 18, false).apply { set("mdi:chevron-down", HaUi.alpha(sec, 0.7f), false) },
                        LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginStart = ctx.dpi(2) }) }
                texts.addView(nameRow, 0, M3.lp())
                nameRow.setOnClickListener { v -> PopupMenu(ctx, v).apply { val l = lists()
                    l.forEachIndexed { i, e -> menu.add(0, i, i, p.state(e)?.attrs?.optString("friendly_name")?.takeIf { it.isNotEmpty() } ?: e) }
                    setOnMenuItemClickListener { mi -> val pick = l[mi.itemId]; selected = pick; choiceCache[choiceId] = pick; lastKey = null; loadedFor = null
                        p.client?.request(JSONObject().put("type", "frontend/get_user_data").put("key", CHOICE_KEY)) { ok, msg ->
                            val cur = (if (ok) msg.optJSONObject("result")?.optJSONObject("value") else null) ?: JSONObject()
                            p.client?.request(JSONObject().put("type", "frontend/set_user_data").put("key", CHOICE_KEY).put("value", cur.put(choiceId, pick))) { _, _ -> } }
                        render(); maybeFetch(); true }; show() } }
            }
            head.right.addView(FrameLayout(ctx).apply { background = M3.rounded(tint, 15f, ctx); minimumWidth = ctx.dpi(30); setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
                if (open.isEmpty()) addView(IconView(ctx, 17, false).apply { set("mdi:check", accFg, false) }, FrameLayout.LayoutParams(ctx.dpi(17), ctx.dpi(17), Gravity.CENTER))
                else addView(M3.text(ctx, 13f, 700, accFg).apply { text = open.size.toString(); gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) },
                LinearLayout.LayoutParams(-2, ctx.dpi(30)))
            f.add(head)
            // Eingabe
            if (avail) {
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    (input.parent as? android.view.ViewGroup)?.removeView(input)
                    addView(input, LinearLayout.LayoutParams(0, ctx.dpi(50), 1f))
                    addView(FrameLayout(ctx).apply { background = M3.rounded(accent, 18f, ctx)
                        addView(IconView(ctx, 24, false).apply { set("mdi:plus", 0xFF1C1C1C.toInt(), false) }, FrameLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24), Gravity.CENTER))
                        setOnClickListener { add(input.text.toString()) } }, LinearLayout.LayoutParams(ctx.dpi(50), ctx.dpi(50)).apply { marginStart = ctx.dpi(8) }) },
                    LinearLayout.LayoutParams(-1, ctx.dpi(50)))
                // Schnell-Chips
                val openNames = open.map { it.summary.lowercase() }.toSet()
                val cands = when (card.optString("quick_add_mode")) { "fixed" -> strs("quick_add"); "recent" -> done.reversed().map { it.summary }; else -> emptyList() }
                val chips = cands.map { it.trim() }.filter { it.isNotEmpty() && it.lowercase() !in openNames }.distinctBy { it.lowercase() }.take(card.optInt("max_quick_add", 4))
                if (chips.isNotEmpty()) f.add(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6), 0, 0).apply { for (c in chips) addView(M3.text(ctx, 12f, 500).apply {
                    text = android.text.SpannableStringBuilder().apply { append("+", android.text.style.ForegroundColorSpan(HaUi.alpha(C.TEXT, 0.5f)), 0); append(" "); append(c) }
                    gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(M3.tint(C.TEXT, 7f), 15f, ctx)
                    height = ctx.dpi(30); setOnClickListener { add(c) } }) })
            } else f.add(M3.text(ctx, 12f, 400, sec).apply { text = M3.t(ctx, "todo_unavailable"); alpha = 0.45f; gravity = Gravity.CENTER; setPadding(0, ctx.dpi(10), 0, ctx.dpi(10)) })
            // Offene
            fun rows(list: List<Item>, label: String) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                list.forEachIndexed { i, it -> addView(openRow(it, label), LinearLayout.LayoutParams(-1, ctx.dpi(50)).apply { if (i > 0) topMargin = ctx.dpi(6) }) } }
            if (open.isEmpty()) f.add(M3.text(ctx, 12f, 400, sec).apply { text = if (loadedFor == id) M3.t(ctx, "todo_empty") else ""; alpha = 0.45f; gravity = Gravity.CENTER
                setPadding(0, ctx.dpi(10), 0, ctx.dpi(10)) })
            else if (!M3.bool(card, "group_by_category", false)) f.add(rows(open, ""))
            else {
                val groups = LinkedHashMap<String, MutableList<Item>>()
                for (it in open) { val s = it.summary.indexOf(':'); groups.getOrPut(if (s > 0) it.summary.substring(0, s).trim() else "") { ArrayList() } += it }
                for ((label, list) in groups.entries.sortedWith(compareBy({ it.key.isEmpty() }, { it.key.lowercase() }))) {
                    if (label.isNotEmpty()) f.add(M3.text(ctx, 11f, 600, sec).apply { text = label; alpha = 0.5f; setPadding(ctx.dpi(4), ctx.dpi(2), ctx.dpi(4), 0) })
                    f.add(rows(list, label))
                }
            }
            // Erledigt
            if (showCompleted && done.isNotEmpty()) {
                val canClear = M3.bool(card, "show_clear_completed", true) && supports(id, 2)
                f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    addView(rowBase(42, if (expanded) 12f else 18f).apply {
                        addView(check(true, 22))
                        addView(M3.text(ctx, 12f, 600, sec).apply { text = M3.t(ctx, "todo_done_count", "n" to done.size); alpha = 0.75f },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                        if (canClear && expanded) addView(M3.text(ctx, 11f, 600, if (clearArmed) 0xFFE57368.toInt() else accFg).apply {
                            text = M3.t(ctx, if (clearArmed) "todo_clear_confirm" else "todo_clear_completed")
                            setOnClickListener { if (!clearArmed) { clearArmed = true; render(); f.postDelayed({ clearArmed = false; render() }, 4000) }
                                else { clearArmed = false; call("remove_completed_items", JSONObject()); render() } } },
                            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(12) })
                        addView(IconView(ctx, 18, false).apply { set(if (expanded) "mdi:chevron-up" else "mdi:chevron-down", sec, false); alpha = 0.5f })
                        setOnClickListener { expanded = !expanded; render() } }, LinearLayout.LayoutParams(-1, ctx.dpi(42)))
                    if (expanded) for (it in done) addView(rowBase(40, 14f).apply { alpha = 0.6f
                        addView(check(true, 24))
                        addView(M3.text(ctx, 13f, 400).apply { text = it.summary; maxLines = 1; alpha = 0.55f; paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                        setOnClickListener { _ -> toggle(it) } }, LinearLayout.LayoutParams(-1, ctx.dpi(40)).apply { topMargin = ctx.dpi(6) })
                })
            }
        }

        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear() } })
        val bound = HashSet<String>()
        fun bindAll() { for (id in lists()) {
            if (bound.add(id)) p.bind(id) { render(); maybeFetch() }
            if (id !in tokens && p.state(id) == null) p.client?.watch(id) { f.post { render(); maybeFetch() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } } }
        // gespeicherte Listenwahl (frontend user data, wie das Original)
        if (lists().size > 1 && selected == null) p.client?.request(JSONObject().put("type", "frontend/get_user_data").put("key", CHOICE_KEY)) { ok, msg ->
            f.post { val pick = if (ok) msg.optJSONObject("result")?.optJSONObject("value")?.optString(choiceId)?.takeIf { it.isNotEmpty() } else null
                if (pick != null && selected == null) { selected = pick; choiceCache[choiceId] = pick; lastKey = null; render(); maybeFetch() } } }
        bindAll(); render(); maybeFetch()
        if (named.isEmpty()) f.postDelayed({ if (f.isAttachedToWindow) { bindAll(); render(); maybeFetch() } }, 4000)
        return f
    }
}
