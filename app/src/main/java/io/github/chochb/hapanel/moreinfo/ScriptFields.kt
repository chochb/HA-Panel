package io.github.chochb.hapanel

import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Felder eines Skripts im Detail-Dialog wie more-info-script + ha-service-control (HA 2026.11):
 * Kasten (padding space-4, Rand 1 divider-color, Radius md), Titel „Skript ausführen“ fett; je Feld Name, Beschreibung,
 * Auswahl nach selector; optionale Felder mit Kästchen (nur angehakt mitgesendet). Felder aus get_services (script.<id>.fields).
 * Selektoren: select (bis 5 Optionen als Auswahlknöpfe, sonst Liste), number (box/slider), text, boolean, entity, icon,
 * time, date; übrige als Text (JSON).
 */
object ScriptFields {
    /** Schlüssel im Vorlade-Speicher (Prefetch) für die Dienstbeschreibungen (get_services). */
    const val KEY = "services"
    val payload = { JSONObject().put("type", "get_services") }

    init {
        // nur die Skript-Beschreibungen behalten – get_services enthält alle Domänen (mehrere MB als JSONObject)
        Prefetch.shrink[KEY] = { m -> JSONObject().put("result", JSONObject().put("script", m.optJSONObject("result")?.optJSONObject("script") ?: JSONObject())) }
    }

    /** Dienstbeschreibungen der Domäne script – über Prefetch (vorgeladen beim Anzeigen, vom Debug geprüft). */
    fun load(p: Panel, refresh: Boolean = false, done: (JSONObject?) -> Unit) {
        val c = p.client ?: return done(null)
        Prefetch.request(c, KEY, if (refresh) 0L else Prefetch.TTL, payload) { ok, msg ->
            val r = if (ok) msg.optJSONObject("result")?.optJSONObject("script") else null
            p.act.runOnUiThread { done(r) }
        }
    }

    /** Wie load, lädt aber neu, wenn das Skript fehlt (neu angelegt oder geändert). */
    fun loadFor(p: Panel, script: String, done: (JSONObject?) -> Unit) {
        load(p) { s -> if (s != null && !s.has(script)) load(p, true, done) else done(s) }
    }

    class Form(val view: View, val values: () -> JSONObject, val complete: () -> Boolean)

    fun form(p: Panel, fields: JSONObject, onChange: () -> Unit): Form {
        val ctx = p.act
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = ctx.space(4); setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-md)") ?: 8f)
                setStroke(ctx.dpi(1), Theme.parse("var(--divider-color)") ?: HaUi.alpha(C.TEXT, 0.12f))
            }
        }
        box.addView(TextView(ctx).apply { text = I18n.s(R.string.script_run_title); haFont("m", 14f, "bold"); setTextColor(C.TEXT) })
        val getters = LinkedHashMap<String, () -> Any?>()
        val included = HashMap<String, () -> Boolean>()
        val required = ArrayList<String>()
        val keys = fields.keys().asSequence().toList()
        for (k in keys) {
            val f = fields.optJSONObject(k) ?: continue
            if (f.optBoolean("advanced")) continue
            val req = f.optBoolean("required")
            if (req) required += k
            val sel = f.optJSONObject("selector") ?: JSONObject().put("text", JSONObject())
            val type = sel.keys().asSequence().firstOrNull() ?: "text"
            val cfg = sel.optJSONObject(type) ?: JSONObject()
            val def = f.opt("default").takeIf { it != null && it != JSONObject.NULL }

            val item = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.space(3), 0, 0) }
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            var check: TodoCheck? = null
            val holder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            fun setEnabled(on: Boolean) { holder.alpha = if (on) 1f else 0.5f; enableAll(holder, on) }
            if (!req) {
                check = TodoCheck(ctx).apply { state = TodoCheck.UNCHECKED }
                check.onTap = { check.state = if (check.state == TodoCheck.CHECKED) TodoCheck.UNCHECKED else TodoCheck.CHECKED; setEnabled(check.state == TodoCheck.CHECKED); onChange() }
                head.addView(check, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)).apply { marginEnd = ctx.space(2) })
            }
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(ctx).apply { text = f.optString("name").ifEmpty { k }; haFont("l", 16f); setTextColor(C.TEXT) })
            f.optString("description").takeIf { it.isNotEmpty() }?.let { d -> texts.addView(TextView(ctx).apply { text = d; haFont("s", 12f); setTextColor(C.DIM) }) }
            head.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(head)
            getters[k] = selector(p, type, cfg, def, holder, onChange)
            item.addView(holder, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.space(2) })
            val ch = check
            included[k] = { ch == null || ch.state == TodoCheck.CHECKED }
            if (ch != null) setEnabled(false)
            box.addView(item)
        }
        val values = {
            val o = JSONObject()
            for ((k, g) in getters) if (included[k]?.invoke() != false) g()?.let { o.put(k, it) }
            o
        }
        val complete = { val v = values(); required.all { v.has(it) && v.opt(it).toString().isNotEmpty() } }
        return Form(box, values, complete)
    }

    private fun enableAll(v: View, on: Boolean) {
        v.isEnabled = on
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) enableAll(v.getChildAt(i), on)
    }

    /** Baut die Auswahl in [into] und liefert den aktuellen Wert (null = leer). */
    private fun selector(p: Panel, type: String, cfg: JSONObject, def: Any?, into: LinearLayout, onChange: () -> Unit): () -> Any? {
        val ctx = p.act
        fun field(text: String?, input: Int): android.widget.EditText {
            val e = HaDialog.fieldOf(ctx).apply { setText(text ?: ""); inputType = input }
            e.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { onChange() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            into.addView(e, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
            return e
        }
        fun picker(labels: List<String>, values: List<String>, start: String?, icons: List<String?>? = null): () -> Any? {
            var cur = start
            val t = TextView(ctx).apply {
                haFont("l", 16f); setTextColor(C.TEXT); minHeight = ctx.dpi(48); gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.space(4), 0, ctx.space(4), 0); background = HaDialog.fieldOf(ctx).background; isClickable = true
            }
            fun show() { t.text = values.indexOf(cur).takeIf { it >= 0 }?.let { labels[it] } ?: (cur ?: "–") }
            t.setOnClickListener { if (t.isEnabled) HaUi.choose(ctx, "", labels, icons ?: labels.map { null }, values.indexOf(cur)) { i -> cur = values[i]; show(); onChange() } }
            show(); into.addView(t, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
            return { cur }
        }
        return when (type) {
            "select" -> {
                val opts = cfg.optJSONArray("options") ?: JSONArray()
                val values = (0 until opts.length()).map { i -> opts.opt(i).let { o -> if (o is JSONObject) o.optString("value") else o.toString() } }
                val labels = (0 until opts.length()).map { i -> opts.opt(i).let { o -> if (o is JSONObject) o.optString("label", o.optString("value")) else o.toString() } }
                if (values.size in 1..5 && !cfg.optBoolean("multiple") && !cfg.optBoolean("custom_value")) {
                    // ha-selector-select: wenige Optionen als Auswahlknöpfe (ha-radio)
                    var cur: String? = def?.toString()
                    val rows = ArrayList<Pair<TextView, String>>()
                    fun mark() { for ((v, value) in rows) v.text = Mdi.glyph(if (value == cur) "mdi:radiobox-marked" else "mdi:radiobox-blank") }
                    values.forEachIndexed { i, value ->
                        val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(40); isClickable = true }
                        val dot = TextView(ctx).apply { typeface = Mdi.typeface; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 22f); setTextColor(C.PRIMARY); gravity = Gravity.CENTER }
                        r.addView(dot, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
                        r.addView(TextView(ctx).apply { text = labels[i]; haFont("m", 14f); setTextColor(C.TEXT) })
                        r.setOnClickListener { if (r.isEnabled) { cur = value; mark(); onChange() } }
                        rows += dot to value; into.addView(r)
                    }
                    mark(); { cur }
                } else picker(labels, values, def?.toString())
            }
            "number" -> {
                val min = cfg.optDouble("min", 0.0); val max = cfg.optDouble("max", 100.0); val step = cfg.optDouble("step", 1.0).takeIf { !it.isNaN() && it > 0 } ?: 1.0
                fun fmt(v: Double) = if (step % 1.0 == 0.0) Math.round(v).toString() else v.toString()
                if (cfg.optString("mode") == "box") {
                    val e = field(def?.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
                    cfg.optString("unit_of_measurement").takeIf { it.isNotEmpty() }?.let { e.hint = it }
                    ({ e.text.toString().replace(',', '.').toDoubleOrNull()?.coerceIn(min, max)?.let { if (step % 1.0 == 0.0) it.toLong() else it } })
                } else {
                    // ha-selector-number (slider): Regler + Wert
                    val steps = ((max - min) / step).toInt().coerceAtLeast(1)
                    var v = (def?.toString()?.toDoubleOrNull() ?: min).coerceIn(min, max)
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val lbl = TextView(ctx).apply { haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL }
                    val unit = cfg.optString("unit_of_measurement").let { if (it.isEmpty()) "" else " $it" }
                    val sb = android.widget.SeekBar(ctx).apply {
                        this.max = steps; progress = ((v - min) / step).toInt()
                        progressTintList = android.content.res.ColorStateList.valueOf(C.PRIMARY); thumbTintList = progressTintList
                        setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(s: android.widget.SeekBar?, pr: Int, user: Boolean) { v = min + pr * step; lbl.text = fmt(v) + unit; if (user) onChange() }
                            override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                            override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
                        })
                    }
                    lbl.text = fmt(v) + unit
                    row.addView(sb, LinearLayout.LayoutParams(0, ctx.dpi(48), 1f)); row.addView(lbl, LinearLayout.LayoutParams(ctx.dpi(72), LinearLayout.LayoutParams.WRAP_CONTENT))
                    into.addView(row)
                    ({ if (step % 1.0 == 0.0) Math.round(v) else v })
                }
            }
            "boolean" -> {
                var on = def == true || def?.toString() == "true"
                lateinit var sw: RowSwitch
                sw = RowSwitch(ctx) { on = !on; sw.checked = on; onChange() }
                sw.checked = on
                into.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                ({ on })
            }
            "entity" -> {
                val f = cfg.optJSONArray("filter")?.optJSONObject(0) ?: cfg
                val domains = when (val d = f.opt("domain")) { is JSONArray -> (0 until d.length()).map { d.optString(it) }; is String -> listOf(d); else -> emptyList() }
                val ids = (p.client?.states?.keys ?: emptySet<String>()).filter { domains.isEmpty() || Ha.domain(it) in domains }
                    .sortedBy { p.state(it)?.let { s -> Ha.friendly(s, it) } ?: it }
                picker(ids.map { p.state(it)?.let { s -> Ha.friendly(s, it) } ?: it }, ids, def?.toString())
            }
            "time" -> {
                var cur: String? = def?.toString()
                val t = TextView(ctx).apply { haFont("l", 16f); setTextColor(C.TEXT); minHeight = ctx.dpi(48); gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.space(4), 0, ctx.space(4), 0); background = HaDialog.fieldOf(ctx).background; isClickable = true }
                fun show() { t.text = cur?.take(5) ?: "–" }
                t.setOnClickListener { if (t.isEnabled) {
                    val hm = cur?.split(":")
                    HaPickers.time(ctx, hm?.getOrNull(0)?.toIntOrNull() ?: 0, hm?.getOrNull(1)?.toIntOrNull() ?: 0, android.text.format.DateFormat.is24HourFormat(ctx)) { h, m ->
                        cur = String.format(java.util.Locale.US, "%02d:%02d:00", h, m); show(); onChange() } } }
                show(); into.addView(t, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT)); { cur }
            }
            "date" -> {
                var cur: String? = def?.toString()
                val t = TextView(ctx).apply { haFont("l", 16f); setTextColor(C.TEXT); minHeight = ctx.dpi(48); gravity = Gravity.CENTER_VERTICAL
                    setPadding(ctx.space(4), 0, ctx.space(4), 0); background = HaDialog.fieldOf(ctx).background; isClickable = true }
                fun show() { t.text = cur ?: "–" }
                t.setOnClickListener { if (t.isEnabled) HaPickers.date(ctx, cur?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }, false) { d -> cur = d?.toString(); show(); onChange() } }
                show(); into.addView(t, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT)); { cur }
            }
            "icon" -> {
                val e = field(def?.toString(), InputType.TYPE_CLASS_TEXT)
                e.hint = "mdi:…"
                ({ e.text.toString().trim().ifEmpty { null } })
            }
            "text" -> {
                val multi = cfg.optBoolean("multiline")
                val e = field(def?.toString(), InputType.TYPE_CLASS_TEXT or if (multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
                ({ e.text.toString().ifEmpty { null } })
            }
            else -> {
                // unbekannter Selektor: Text bzw. JSON (Objekt/Liste)
                val e = field(def?.toString(), InputType.TYPE_CLASS_TEXT)
                ({ e.text.toString().trim().ifEmpty { null }?.let { s -> runCatching { if (s.startsWith("{")) JSONObject(s) else if (s.startsWith("[")) JSONArray(s) else s }.getOrDefault(s) } })
            }
        }
    }
}
