package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Entitätenkarte nach HA (hui-entities-card, hui-generic-entity-row):
 * Kopfzeile 24 sp (Zeilenhöhe 48, Abstand 12/16/16), Inhalt 0 16 16, Zeilen min. 40 dp mit 8 dp Abstand;
 * Symbol 40 dp (Glyphe 24), Name 14 sp mit 16 dp Abstand, Wert/Steuerelement rechts.
 * Zeilentypen: Text, Schalter, Taste (button/input_button/script/scene), Auswahl (select/input_select),
 * Zahl (number/input_number, Regler oder Eingabe), Datum/Uhrzeit (input_datetime), Abschnitt, Trennlinie.
 */
object EntitiesCard : CardType {
    override val types = setOf("entities")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "entities" to """
            {
              "keys": ["title", "entities", "state_color", "theme", "header", "footer", "icon", "color"],
              "superfluous": ["show_header_toggle"]
            }
        """.trimIndent(),
    )

    /** hui-header-footer: picture (Bild über die Breite), buttons (Symboltasten), graph (Verlauf einer Entität). */
    fun headerFooter(cfg: JSONObject, p: Panel): View? {
        val ctx = p.act
        return when (cfg.optString("type")) {
            "picture" -> android.widget.ImageView(ctx).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true
                Images.load(cfg.optString("image"), this, ctx.resources.displayMetrics.widthPixels)
                attachActions(this, p, cfg, null, "none", defHold = "none")
            }
            "buttons" -> EntityCardType.buttonsRow(cfg, p)
            "graph" -> cfg.optString("entity").ifEmpty { null }?.let { id ->
                TrendGraph(p, id, JSONObject().put("hours_to_show", cfg.optDouble("hours_to_show", 24.0)).put("detail", cfg.optInt("detail", 1) == 2)) {
                    Theme.color("accent-color", 0xFFFF9800.toInt()) }.apply { minimumHeight = ctx.dpi(40) }
            }
            else -> null
        }
    }

    /** HA-Primärfarbe (Standard-Theme), für Schalter, Regler und Textknöpfe. */
    private val PRIMARY: Int get() = C.PRIMARY

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val rows = card.optJSONArray("entities") ?: return null
        val stateColor = card.optBoolean("state_color", false)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val title = card.optString("title").trim()
        // header (hui-header-footer): vor der Kopfzeile
        card.optJSONObject("header")?.let { cfg -> headerFooter(cfg, p)?.let { root.addView(it, LinearLayout.LayoutParams(MATCH, if (cfg.optString("type") == "graph") ctx.dpi(48) else WRAP)) } }
        if (title.isNotEmpty()) {
            val h = cardHeader(ctx, title)
            // icon: Symbol vor dem Titel
            card.optString("icon").ifEmpty { null }?.let { ic ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(IconView(ctx, 24, false).apply { set(ic, StateColor.ICON, false) }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { leftMargin = ctx.dpi(16); topMargin = ctx.dpi(8) })
                row.addView(h, LinearLayout.LayoutParams(0, WRAP, 1f)); h.setPadding(ctx.dpi(8), h.paddingTop, h.paddingRight, h.paddingBottom)
                root.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            } ?: root.addView(h, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        // .card-content wie ha-card: padding space-4; direkt nach der Kopfzeile padding-top 0 und margin-top −space-2
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.space(4), if (title.isEmpty()) ctx.space(4) else 0, ctx.space(4), ctx.space(4))
        }
        root.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (title.isNotEmpty()) topMargin = -ctx.space(2) })
        for (i in 0 until rows.length()) {
            val cfg = when (val r = rows.opt(i)) {
                is String -> JSONObject().put("entity", r)
                is JSONObject -> r
                else -> continue
            }
            val v = row(cfg, p, stateColor) ?: continue
            box.addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (box.childCount > 0) topMargin = ctx.dpi(8) })
            cfg.optJSONArray("visibility")?.let { p.visibility(v, it, cfg.optString("entity").ifEmpty { null }) }
        }
        card.optJSONObject("footer")?.let { cfg -> headerFooter(cfg, p)?.let { root.addView(it, LinearLayout.LayoutParams(MATCH, if (cfg.optString("type") == "graph") ctx.dpi(48) else WRAP)) } }
        return root
    }

    /** ab 3.3.6b5: Zeile einer HA unbekannten Entität als hui-warning „Entität nicht gefunden“. */
    fun row(cfg: JSONObject, p: Panel, stateColor: Boolean): View? =
        rowPlain(cfg, p, stateColor)?.let { v -> if (cfg.optString("type") in setOf("", "simple-entity")) NotFoundWarning.wrap(v, cfg.optString("entity"), p, true) else v }

    private fun rowPlain(cfg: JSONObject, p: Panel, stateColor: Boolean): View? {
        val ctx = p.act
        when (cfg.optString("type")) {
            "section" -> return section(ctx, cfg.optString("label"))
            "divider" -> return View(ctx).apply {
                setBackgroundColor(HaUi.alpha(C.DIM, 0.25f)); minimumHeight = ctx.dpi(1)
                layoutParams = LinearLayout.LayoutParams(MATCH, ctx.dpi(1))
            }
            // hui-conditional-row: Zeile nur bei erfüllten Bedingungen
            "conditional" -> {
                val inner = cfg.optJSONObject("row") ?: return null
                val v = row(inner, p, stateColor) ?: return null
                p.visibility(v, cfg.optJSONArray("conditions"), inner.optString("entity").ifEmpty { null })
                return v
            }
            // hui-text-entity-row: Symbol, Name, Text
            "text" -> return textRow(ctx, cfg)
            "", "simple-entity" -> Unit
            else -> return null  // weitere Sonderzeilen (attribute, buttons, weblink …) noch nicht
        }
        val id = cfg.optString("entity").ifEmpty { return null }
        val d = Ha.domain(id)
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(40)
        }
        val icon = IconView(ctx, 40, false).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); gravity = Gravity.CENTER }
        val name = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        info.addView(icon, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        val iconCfg = cfg.optString("icon").ifEmpty { null }
        // state_names (Kartenpakete, z. B. program_names): Anzeigenamen für Zustände/Optionen, gesendet wird der Originalwert
        val names = cfg.optJSONObject("state_names")
        fun shown(s: String?): String? = s?.let { names?.optString(it)?.ifEmpty { null } }

        // Auswahl: HA zeigt hier den Namen als Feldbeschriftung statt als eigene Spalte
        if (d == "select" || d == "input_select") {
            val sel = RowSelect(ctx)
            line.addView(info, LinearLayout.LayoutParams(WRAP, WRAP))
            line.addView(sel, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f).apply { marginStart = ctx.dpi(16) })
            p.bind(id) {
                val st = p.state(id)
                icon.set(iconCfg ?: Icons.forEntity(id, st), StdUtil.iconColor(id, st, stateColor || cfg.has("color"), cfg.optString("color").ifEmpty { null }), false)
                val opts = st?.attrs?.optJSONArray("options").toList()
                sel.set(Ha.cardName(cfg, "name", st, id) ?: id, st?.state, opts, { o -> shown(o) ?: Registry.translateState(id, o, "") ?: o }) { o ->
                    p.callEntity("$d.select_option", id, JSONObject().put("option", o))
                }
            }
            attachActions(info, p, cfg, id, "more-info")
            return line
        }

        info.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(16) })
        line.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        val value: View? = when (d) {
            "button", "input_button" -> textButton(ctx, cfg.optString("action_name").ifEmpty { I18n.s(R.string.press) }) {
                p.callEntity("$d.press", id)
            }
            "script" -> textButton(ctx, cfg.optString("action_name").ifEmpty { I18n.s(R.string.run) }) { p.callEntity("script.turn_on", id) }
            "scene" -> textButton(ctx, cfg.optString("action_name").ifEmpty { I18n.s(R.string.activate) }) { p.callEntity("scene.turn_on", id) }
            "number", "input_number" -> numberControl(ctx, p, id, d)
            "input_datetime" -> dateTimeControl(ctx, p, id)
            "input_text", "text" -> textControl(ctx, p, id, d)
            // hui-lock-entity-row: Textknopf Entriegeln/Verriegeln
            "lock" -> textButton(ctx, "") {
                val locked = p.state(id)?.state == "locked"
                p.callEntity(if (locked) "lock.unlock" else "lock.lock", id)
            }.also { b -> p.bind(id) {
                val st = p.state(id)
                b.text = if (st?.state == "locked") (I18n.s(R.string.txt_unlock)) else (I18n.s(R.string.txt_lock))
                b.isEnabled = st?.state != "unavailable"; b.alpha = if (b.isEnabled) 1f else 0.4f
            } }
            // hui-cover-entity-row / ha-cover-controls: Öffnen, Stopp, Schließen
            "cover" -> coverControls(ctx, p, id)
            // hui-input-select-entity-row / hui-select-entity-row: Auswahl
            "input_select", "select" -> selectControl(ctx, p, id, d)
            else -> if (d in Ha.TOGGLEABLE) RowSwitch(ctx) { p.toggle(id) }.also { sw ->
                p.bind(id) { sw.checked = p.state(id)?.state == "on"; sw.isEnabled = p.state(id)?.state != "unavailable" }
            } else null
        }
        val text = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        if (value != null) {
            line.addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
        } else {
            line.addView(text, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
        }
        p.bind(id) {
            val st = p.state(id)
            name.text = Ha.cardName(cfg, "name", st, id) ?: id
            icon.set(iconCfg ?: Icons.forEntity(id, st), StdUtil.iconColor(id, st, stateColor || cfg.has("color"), cfg.optString("color").ifEmpty { null }), false)
            // ab 3.3.2b8 (Int#50): Zeitstempel-Sensor wie hui-simple-entity-row über hui-timestamp-display (format, Standard relativ)
            if (value == null) text.text = shown(st?.state) ?: (if (Ha.domain(id) == "sensor") StdUtil.timestamp(st, cfg.optString("format").ifEmpty { null }) else null) ?: Ha.stateText(id, st)
        }
        attachActions(info, p, cfg, id, "more-info")
        return line
    }

    private fun textRow(ctx: Context, cfg: JSONObject): View {
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(40)
        }
        val icon = IconView(ctx, 40, false).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); gravity = Gravity.CENTER }
        cfg.optString("icon").ifEmpty { null }?.let { icon.set(it, StateColor.ICON, false) }
        line.addView(icon, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        line.addView(TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END; text = cfg.optString("name")
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(16) })
        cfg.optString("text").ifEmpty { null }?.let { t ->
            line.addView(TextView(ctx).apply {
                haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL; maxLines = 1; text = t
            }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
        }
        return line
    }

    private fun iconColor(id: String, st: EntityState?, stateColor: Boolean): Int =
        StdUtil.iconColor(id, st, stateColor)   // wie state-badge: auch inaktive Zustandsfarben (Schloss verriegelt grün)

    /** Abschnittszeile: Trennlinie über die ganze Breite, darunter die Beschriftung (500, 16 dp Abstand). */
    private fun section(ctx: Context, label: String): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(View(ctx).apply { setBackgroundColor(HaUi.alpha(C.DIM, 0.25f)) },
            LinearLayout.LayoutParams(MATCH, ctx.dpi(1)).apply { topMargin = ctx.dpi(8); marginStart = -ctx.dpi(16); marginEnd = -ctx.dpi(16) })
        if (label.isNotEmpty()) addView(TextView(ctx).apply {
            text = label; haFont("m", 14f); setTextColor(C.TEXT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8); topMargin = ctx.dpi(16); bottomMargin = ctx.dpi(8) })
    }

    /** ha-cover-controls: Pfeil hoch, Stopp, Pfeil runter (je 48, deaktiviert nach Zustand/Position). */
    private fun coverControls(ctx: Context, p: Panel, id: String): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun b(icon: String, svc: String) = IconView(ctx, 24, false).apply {
            set(icon, C.TEXT, false); isClickable = true
            background = null
            setOnClickListener { p.callEntity("cover.$svc", id) }
        }
        val up = b("mdi:arrow-up", "open_cover"); val stop = b("mdi:stop", "stop_cover"); val down = b("mdi:arrow-down", "close_cover")
        for (v in listOf(up, stop, down)) row.addView(v, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
        p.bind(id) {
            val st = p.state(id); val s = st?.state
            val f = st?.attrs?.optInt("supported_features") ?: 0
            val pos = st?.attrs?.optDouble("current_position", Double.NaN) ?: Double.NaN
            val fullyOpen = if (!pos.isNaN()) pos >= 100 else s == "open"
            val fullyClosed = if (!pos.isNaN()) pos <= 0 else s == "closed"
            fun en(v: IconView, on: Boolean, supported: Boolean) {
                v.visibility = if (supported) View.VISIBLE else View.INVISIBLE
                v.isEnabled = on && s != "unavailable"
                v.setTextColor(if (v.isEnabled) C.TEXT else Theme.color("disabled-text-color", HaUi.alpha(C.TEXT, 0.38f)))
            }
            en(up, !fullyOpen && s != "opening", f and 1 != 0)
            en(stop, true, f and 8 != 0)
            en(down, !fullyClosed && s != "closing", f and 2 != 0)
        }
        return row
    }

    /** Auswahl (input_select/select): aktuelle Option mit Pfeil, Tippen öffnet die Liste. */
    private fun selectControl(ctx: Context, p: Panel, id: String, d: String): View {
        val t = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; minHeight = ctx.dpi(40)
            compoundDrawablePadding = ctx.dpi(4); setPadding(ctx.dpi(8), 0, 0, 0)
        }
        p.bind(id) {
            val st = p.state(id)
            t.text = android.text.SpannableStringBuilder(st?.state?.let { Registry.translateState(id, it, "") ?: it } ?: "–").append("  ").append(
                android.text.SpannableString(Mdi.glyph("mdi:menu-down") ?: "▾").apply { setSpan(MdiSpanSel(ctx.dpf(20f)), 0, length, 0) })
        }
        t.setOnClickListener {
            val st = p.state(id) ?: return@setOnClickListener
            val opts = st.attrs.optJSONArray("options") ?: return@setOnClickListener
            val list = (0 until opts.length()).map { opts.optString(it) }
            HaUi.choose(ctx, Ha.friendly(st, id), list.map { Registry.translateState(id, it, "") ?: it }, list.map { null }, list.indexOf(st.state)) { i ->
                p.callEntity("$d.select_option", id, org.json.JSONObject().put("option", list[i]))
            }
        }
        return t
    }

    private class MdiSpanSel(private val px: Float) : android.text.style.MetricAffectingSpan() {
        override fun updateDrawState(tp: android.text.TextPaint) { tp.typeface = Mdi.typeface; tp.textSize = px }
        override fun updateMeasureState(tp: android.text.TextPaint) { tp.typeface = Mdi.typeface; tp.textSize = px }
    }

    private fun textButton(ctx: Context, label: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label; haFont("m", 14f); setTextColor(PRIMARY)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); gravity = Gravity.CENTER
        minHeight = ctx.dpi(36); minWidth = ctx.dpi(64); setPadding(ctx.dpi(8), 0, ctx.dpi(8), 0)
        background = HaUi.pressable(ctx, PRIMARY, 0f); isClickable = true
        setOnClickListener { onClick() }
    }

    /** Zahl: Regler (mode slider bzw. auto mit ≤ 256 Schritten) oder Eingabefeld, Wert rechts daneben. */
    private fun numberControl(ctx: Context, p: Panel, id: String, d: String): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val slider = RowSlider(ctx) { v -> p.callEntity("$d.set_value", id, JSONObject().put("value", v)) }
        val value = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
        }
        row.addView(slider, LinearLayout.LayoutParams(ctx.dpi(140), ctx.dpi(40)))
        row.addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
        p.bind(id) {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            val min = a.optDouble("min", 0.0); val max = a.optDouble("max", 100.0); val step = a.optDouble("step", 1.0)
            val mode = a.optString("mode", "auto")
            val known = st != null && st.state != "unavailable" && st.state != "unknown"
            val useSlider = known && (mode == "slider" || (mode == "auto" && step > 0 && (max - min) / step <= 256))
            slider.visibility = if (useSlider) View.VISIBLE else View.GONE
            slider.range(min, max, step)
            st?.state?.toDoubleOrNull()?.let { slider.set(it) }
            value.text = Ha.stateText(id, st)
            value.background = if (useSlider || !known) null else underline(ctx)
            value.isClickable = !useSlider && known
            value.setOnClickListener(if (useSlider || !known) null else View.OnClickListener {
                editNumber(ctx, Ha.cardName(JSONObject(), "name", st, id) ?: id, st?.state.orEmpty(), min, max) { v ->
                    p.callEntity("$d.set_value", id, JSONObject().put("value", v))
                }
            })
            if (!useSlider && known) value.setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6)) else value.setPadding(0, 0, 0, 0)
        }
        return row
    }

    /**
     * hui-input-text-entity-row / hui-text-entity-row: Eingabefeld wie ha-textfield (min/max Länge, Passwort-Modus),
     * Übernehmen bei Fertig-Taste bzw. beim Verlassen über input_text.set_value / text.set_value.
     */
    private fun textControl(ctx: Context, p: Panel, id: String, d: String): View {
        val e = HaDialog.fieldOf(ctx).apply { isSingleLine = true; haFont("m", 14f); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE }
        var last = ""
        fun commit() {
            val v = e.text.toString()
            if (v == last) return
            last = v
            p.callEntity("$d.set_value", id, JSONObject().put("value", v))
        }
        e.setOnEditorActionListener { _, _, _ -> commit(); e.clearFocus(); false }
        val prev = e.onFocusChangeListener
        e.setOnFocusChangeListener { v, f -> prev?.onFocusChange(v, f); if (!f) commit() }
        p.bind(id) {
            val st = p.state(id) ?: return@bind
            val a = st.attrs
            if (a.optString("mode") == "password") e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            e.filters = arrayOf(android.text.InputFilter.LengthFilter(a.optInt("max", 255).coerceAtLeast(1)))
            if (!e.hasFocus()) { last = if (st.state == "unknown" || st.state == "unavailable") "" else st.state; e.setText(last) }
            e.isEnabled = st.state != "unavailable"
        }
        e.width = ctx.dpi(180)
        return e
    }

    /** Datum/Uhrzeit: Anzeige wie HA, Antippen öffnet die Auswahl im HA-Stil (HaPickers); gesetzt über input_datetime.set_datetime. */
    private fun dateTimeControl(ctx: Context, p: Panel, id: String): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val date = field(ctx); val time = field(ctx)
        row.addView(date, LinearLayout.LayoutParams(WRAP, WRAP))
        row.addView(time, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(8) })
        p.bind(id) {
            val a = p.state(id)?.attrs ?: JSONObject()
            val hasDate = a.optBoolean("has_date", false); val hasTime = a.optBoolean("has_time", false)
            val y = a.optInt("year", 2000); val mo = a.optInt("month", 1); val dd = a.optInt("day", 1)
            val h = a.optInt("hour", 0); val mi = a.optInt("minute", 0)
            date.visibility = if (hasDate) View.VISIBLE else View.GONE
            time.visibility = if (hasTime) View.VISIBLE else View.GONE
            // wie ha-date-input/ha-time-input: Format aus dem HA-Profil (vorher fest TT.MM.JJJJ)
            val z = HaTime.zone()
            date.text = runCatching { HaTime.format(java.time.LocalDate.of(y, mo, dd).atStartOfDay(z).toInstant().toEpochMilli(), "yMd", z) }
                .getOrElse { String.format(I18n.locale, "%02d.%02d.%04d", dd, mo, y) }
            time.text = HaTime.time(java.time.LocalDate.now(z).atTime(h, mi).atZone(z).toInstant().toEpochMilli(), z)
            date.setOnClickListener {
                HaPickers.date(ctx as android.app.Activity, java.time.LocalDate.of(y, mo, dd), false) { nd ->
                    if (nd != null) p.callEntity("input_datetime.set_datetime", id, JSONObject().put("date", nd.toString()))
                }
            }
            time.setOnClickListener {
                HaPickers.time(ctx as android.app.Activity, h, mi, I18n.is24(ctx)) { nh, nmin ->
                    p.callEntity("input_datetime.set_datetime", id,
                        JSONObject().put("time", String.format(java.util.Locale.US, "%02d:%02d:00", nh, nmin)))
                }
            }
        }
        return row
    }

    private fun field(ctx: Context) = TextView(ctx).apply {
        haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.CENTER
        background = underline(ctx); isClickable = true; setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
    }

    private fun underline(ctx: Context) = android.graphics.drawable.LayerDrawable(arrayOf(
        android.graphics.drawable.ColorDrawable(HaUi.alpha(C.TEXT, 0.06f)),
        android.graphics.drawable.ColorDrawable(HaUi.alpha(C.DIM, 0.6f)),
    )).apply { setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL); setLayerHeight(1, ctx.dpi(1)) }

    private fun editNumber(ctx: Context, title: String, cur: String, min: Double, max: Double, onSet: (Double) -> Unit) {
        val act = ctx as android.app.Activity
        val d = HaDialog(act, title)
        d.content.setPadding(act.space(6), act.space(6), act.space(6), 0)
        val input = d.field().apply {
            setText(cur); setSelectAllOnFocus(true)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        d.content.addView(input, LinearLayout.LayoutParams(MATCH, WRAP))
        d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
        d.footerAction(I18n.s(R.string.ok), true) {
            input.text.toString().replace(',', '.').toDoubleOrNull()?.coerceIn(min, max)?.let(onSet); d.dismiss()
        }
        d.show()
        input.requestFocus()
    }

}

/** Kleiner Schalter wie ha-entity-toggle (Spur 36 × 14, Knopf 20). */
@SuppressLint("ViewConstructor")
class RowSwitch(ctx: Context, private val onToggle: () -> Unit) : View(ctx) {
    var checked = false
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    init { isClickable = true; setOnClickListener { if (isEnabled) onToggle() } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dpi(48), context.dpi(40))

    /**
     * ha-entity-toggle → ha-switch (HA 2026.11, Web Awesome): Spur 38 × 20 (--ha-entity-toggle-switch-width/-size),
     * Knopf 14 (--ha-entity-toggle-switch-thumb-size), Rand 1; Farben --ha-switch-* mit HA-Rückfällen; gesperrt 30 %.
     */
    override fun onDraw(c: Canvas) {
        val tw = context.dpf(Theme.px("ha-entity-toggle-switch-width") ?: 38f)
        val th = context.dpf(Theme.px("ha-entity-toggle-switch-size") ?: 20f)
        val ts = context.dpf(Theme.px("ha-entity-toggle-switch-thumb-size") ?: 14f)
        val cy = height / 2f; val x0 = (width - tw) / 2f
        val on = checked
        val a = if (isEnabled) 1f else 0.3f
        fun col(names: Array<String>, fb: Int) = Theme.color(names, fb).let { HaUi.alpha(it, Color.alpha(it) / 255f * a) }
        r.set(x0, cy - th / 2, x0 + tw, cy + th / 2)
        paint.style = Paint.Style.FILL
        paint.color = if (on) col(arrayOf("ha-switch-checked-background-color", "ha-color-fill-primary-normal-resting"), HaUi.alpha(C.PRIMARY, 0.3f))
            else col(arrayOf("ha-switch-background-color", "ha-color-fill-disabled-quiet-resting"), HaUi.alpha(C.DIM, 0.2f))
        c.drawRoundRect(r, th / 2, th / 2, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dpf(1f)
        paint.color = if (on) col(arrayOf("ha-switch-checked-border-color", "ha-color-border-primary-loud", "primary-color"), C.PRIMARY)
            else col(arrayOf("ha-switch-border-color", "ha-color-border-neutral-normal"), HaUi.alpha(C.DIM, 0.6f))
        r.inset(paint.strokeWidth / 2, paint.strokeWidth / 2); c.drawRoundRect(r, th / 2, th / 2, paint)
        paint.style = Paint.Style.FILL
        paint.color = if (on) col(arrayOf("ha-switch-checked-thumb-background-color", "ha-color-on-primary-normal", "primary-color"), C.PRIMARY)
            else col(arrayOf("ha-switch-thumb-background-color", "ha-color-on-neutral-normal"), C.DIM)
        val pad = (th - ts) / 2
        val cx = if (on) x0 + tw - pad - ts / 2 else x0 + pad + ts / 2
        c.drawCircle(cx, cy, ts / 2, paint)
    }
}

/** Schmaler Regler wie ha-slider (Spur 4, Knopf 16), meldet den Wert beim Loslassen. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class RowSlider(ctx: Context, private val onCommit: (Double) -> Unit) : View(ctx) {
    private var min = 0.0; private var max = 100.0; private var step = 1.0; private var value = 0.0
    private var dragging = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    fun range(min: Double, max: Double, step: Double) { this.min = min; this.max = if (max > min) max else min + 1; this.step = step; invalidate() }
    fun set(v: Double) { if (!dragging) { value = v; invalidate() } }

    private fun pad() = context.dpf(10f)
    private fun frac() = ((value - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val w = width - 2 * pad()
        val f = ((e.x - pad()) / w).coerceIn(0f, 1f)
        var v = min + f * (max - min)
        if (step > 0) v = min + ((v - min) / step).roundToInt() * step
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); value = v; invalidate() }
            MotionEvent.ACTION_MOVE -> { value = v; invalidate() }
            MotionEvent.ACTION_UP -> { value = v; dragging = false; invalidate(); onCommit(v) }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cy = height / 2f; val x0 = pad(); val x1 = width - pad(); val th = context.dpf(4f)
        val xv = x0 + frac() * (x1 - x0)
        paint.color = HaUi.alpha(C.PRIMARY, 0.3f); r.set(x0, cy - th / 2, x1, cy + th / 2); c.drawRoundRect(r, th / 2, th / 2, paint)
        paint.color = C.PRIMARY; r.set(x0, cy - th / 2, xv, cy + th / 2); c.drawRoundRect(r, th / 2, th / 2, paint)
        c.drawCircle(xv, cy, context.dpf(8f), paint)
    }
}

/** Auswahlfeld wie ha-select (gefüllt): Beschriftung 12 sp oben, Wert 16 sp, Pfeil rechts; Auswahl als Dialog. */
class RowSelect(ctx: Context) : LinearLayout(ctx) {
    private val label = TextView(ctx).apply { haFont("s", 12f); setTextColor(C.DIM); maxLines = 1 }
    private val value = TextView(ctx).apply {
        haFont("l", 16f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private var opts: List<String> = emptyList()
    private var sel: String? = null
    private var pick: (String) -> Unit = {}

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dpi(16), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6))
        background = HaUi.rounded(ctx, HaUi.alpha(C.TEXT, 0.06f), 4f)
        val col = LinearLayout(ctx).apply { orientation = VERTICAL; addView(label); addView(value) }
        addView(col, LayoutParams(0, WRAP, 1f))
        addView(HaUi.iconText(ctx, "mdi:menu-down", 24f, C.DIM))
        isClickable = true
        setOnClickListener {
            if (opts.isNotEmpty()) HaUi.choose(ctx, label.text.toString(), opts.map { labelOf(it) }, opts.map { null }, opts.indexOf(sel)) { i -> pick(opts[i]) }
        }
    }

    private var labelOf: (String) -> String = { it }

    fun set(name: String, selected: String?, options: List<String>, labelOf: (String) -> String, onPick: (String) -> Unit) {
        label.text = name; sel = selected; opts = options; pick = onPick; this.labelOf = labelOf
        value.text = when (selected) { null -> "–"; "unavailable" -> I18n.s(R.string.unavailable); "unknown" -> I18n.s(R.string.unknown); else -> labelOf(selected) }
    }
}

/**
 * Bedingte Karte (conditional): zeigt die innere Karte nur, wenn alle Bedingungen erfüllt sind.
 * Bedingungen wie bei `visibility`; das alte Format ohne `condition` (entity + state/state_not) gilt als Zustandsbedingung.
 */
object ConditionalCard : CardType {
    override val types = setOf("conditional")

    /** Was die Prüfung der Integration zu diesem Typ wissen muss (Schlüssel, Werte, überflüssige Optionen). */
    override val specs = mapOf(
        "conditional" to """
            {
              "keys": ["conditions", "card"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject): SectionGrid.LP = card.optJSONObject("card")?.let { Cards.lp(it) } ?: SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val inner = card.optJSONObject("card") ?: return null
        val v = Cards.create(inner, p) ?: return null
        val conds = card.optJSONArray("conditions") ?: JSONArray()
        if (conds.length() > 0) p.visibility(v, conds, inner.optString("entity").ifEmpty { null })
        return v
    }
}
