package io.github.chochb.hapanel

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Detail-Dialog je Domäne (HA 2026.11.1): more-info-climate, -fan, -lock, -vacuum, -counter, -script.
 * Gemeinsame Bausteine (großer Schalter, Steuertaste) in [MoreInfoControls].
 */
object MoreInfoDomains {

    /** Text im Zustandskopf statt des Zustands (HA stateOverride); null = Zustand. */
    fun headerText(id: String, st: EntityState?): String? {
        st ?: return null
        return when (Ha.domain(id)) {
            "script" -> {
                if (st.state == "unavailable") return null
                val cur = st.attrs.optInt("current", 0)
                when {
                    cur > 1 && st.attrs.optString("mode") == "parallel" -> I18n.s(R.string.mi_running_n, cur)
                    cur > 0 -> I18n.s(R.string.mi_running)
                    else -> I18n.s(R.string.mi_idle)
                }
            }
            else -> null
        }
    }

    // ---------------------------------------------------------------- Auswahlmenüs

    /** ha-more-info-control-select-container: Menüs nebeneinander (120…160 breit, Abstand 12), waagerecht scrollbar. */
    private fun selects(p: Panel, id: String, into: LinearLayout, types: List<String>) {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        for (t in types) {
            val v = Features.create(JSONObject().put("type", t).put("style", "dropdown"), id, p, p.scope) ?: continue
            row.addView(v, LinearLayout.LayoutParams(ctx.dpi(140), ctx.dpi(48)).apply { if (row.childCount > 0) marginStart = ctx.dpi(12) })
        }
        if (row.childCount == 0) return
        val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(row, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER_HORIZONTAL)) }
        into.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(24) })
    }

    private fun has(p: Panel, id: String, f: Int) = (p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0) and f != 0

    // ---------------------------------------------------------------- Klima

    /** more-info-climate: Ist-Temperatur/-Feuchte oben (Name 14 mit 80 %, Wert 20 medium), Rundregler, Menüs. */
    fun climate(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val cur = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun block(label: String, value: () -> String?): View {
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(TextView(ctx).apply { text = label; haFont("m", 14f); setTextColor(HaUi.alpha(C.TEXT, 0.8f)); gravity = Gravity.CENTER
                letterSpacing = 0.03f }, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = ctx.dpi(4) })
            val v = TextView(ctx).apply { haFont("xl", 20f); setTextColor(C.TEXT); gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
            col.addView(v)
            p.bind(id) { val s = value(); v.text = s ?: ""; col.visibility = if (s == null) View.GONE else View.VISIBLE }
            return col
        }
        cur.addView(block(I18n.s(R.string.mi_current_temperature)) {
            p.state(id)?.attrs?.optDouble("current_temperature", Double.NaN)?.takeUnless { it.isNaN() }?.let { "${fmt1(it)} ${p.state(id)?.attrs?.optString("temperature_unit")?.ifEmpty { null } ?: "°C"}" }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        cur.addView(block(I18n.s(R.string.mi_current_humidity)) {
            p.state(id)?.attrs?.optDouble("current_humidity", Double.NaN)?.takeUnless { it.isNaN() }?.let { "${it.roundToInt()} %" }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        into.addView(cur, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8); bottomMargin = ctx.dpi(40) })

        val size = minOf(320, (ctx.resources.displayMetrics.widthPixels / ctx.resources.displayMetrics.density).roundToInt() - 48)
        val gauge = ThermostatCard(p, JSONObject().put("entity", id), bare = true)
        into.addView(FrameLayout(ctx).apply { addView(gauge, FrameLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size), Gravity.CENTER_HORIZONTAL)) },
            LinearLayout.LayoutParams(MATCH, WRAP))
        selects(p, id, into, listOf("climate-hvac-modes", "climate-preset-modes", "climate-fan-modes", "climate-swing-modes", "climate-swing-horizontal-modes")
            .filter { t ->
                val a = p.state(id)?.attrs ?: JSONObject()
                when (t) {
                    "climate-hvac-modes" -> true
                    "climate-preset-modes" -> has(p, id, 16) && a.has("preset_modes")
                    "climate-fan-modes" -> has(p, id, 8) && a.has("fan_modes")
                    "climate-swing-modes" -> has(p, id, 32) && a.has("swing_modes")
                    else -> has(p, id, 512) && a.has("swing_horizontal_modes")
                }
            })
    }

    // ---------------------------------------------------------------- Lüfter

    /** more-info-fan: Drehzahl als senkrechter Regler (SET_SPEED), sonst großer Schalter; Menüs Voreinstellung/Richtung/Schwenken. */
    fun fan(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        if (has(p, id, 1)) {
            val h = MoreInfoControls.bigHeight(ctx)
            val sl = HaSlider(ctx) { fr -> p.callEntity("fan.set_percentage", id, JSONObject().put("percentage", (fr * 100).roundToInt())) }
                .apply { vertical = true; radiusDp = Theme.px("ha-border-radius-6xl") ?: 36f }
            into.addView(MoreInfoControls.centered(ctx, sl, 130, h), LinearLayout.LayoutParams(MATCH, WRAP))
            p.bind(id) {
                val st = p.state(id)
                sl.color = StateColor.tileColor(id, st, null)
                sl.set(if (st?.state == "on") (st.attrs.optDouble("percentage", 0.0) / 100.0).toFloat() else 0f)
                sl.isEnabled = st?.state != "unavailable"
            }
            if (has(p, id, 16) || has(p, id, 32)) {
                val pw = MoreInfoControls.ControlButton(ctx, "mdi:power", radiusDp = Theme.px("ha-border-radius-3xl") ?: 24f) { p.toggle(id) }
                into.addView(FrameLayout(ctx).apply { addView(pw, FrameLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48), Gravity.CENTER_HORIZONTAL)) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(24) })
            }
        } else MoreInfoControls.toggle(p, id, into, "mdi:fan", "mdi:fan-off")
        val t = ArrayList<String>()
        if (has(p, id, 8) && p.state(id)?.attrs?.has("preset_modes") == true) t += "fan-preset-modes"
        selects(p, id, into, t)
        // Richtung/Schwenken als eigene Funktionen (HA: Menüs vorwärts/rückwärts bzw. an/aus)
        for ((f, type) in listOf(4 to "fan-direction", 2 to "fan-oscillate")) if (has(p, id, f)) {
            Features.create(JSONObject().put("type", type), id, p, p.scope)?.let {
                into.addView(it, LinearLayout.LayoutParams(MATCH, ctx.dpi(48)).apply { topMargin = ctx.dpi(12) })
            }
        }
    }

    // ---------------------------------------------------------------- Schloss

    /** more-info-lock: großer Schalter (oben = verriegelt), „Tür öffnen“ mit Rückfrage (OPEN), blockiert: Symbol + Verriegeln/Entriegeln. */
    fun lock(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val h = MoreInfoControls.bigHeight(ctx)
        val sw = MoreInfoControls.VSwitch(ctx, "mdi:lock", "mdi:lock-open-variant") { on -> p.callEntity(if (on) "lock.lock" else "lock.unlock", id) }
        val sBox = MoreInfoControls.centered(ctx, sw, 130, h)
        into.addView(sBox, LinearLayout.LayoutParams(MATCH, WRAP))
        // blockiert: Statussymbol 144 (Kreis --ha-border-radius-circle, Zustandsfarbe 20 %), Symbol 80
        val status = IconView(ctx, 144, true).apply { bgRadius(Theme.len("var(--ha-border-radius-circle)", 144f)) }
        val statusBox = MoreInfoControls.centered(ctx, status, 144, 144f).apply { visibility = View.GONE }
        into.addView(statusBox, LinearLayout.LayoutParams(MATCH, ctx.dpi(h.roundToInt())).apply { })
        (statusBox.getChildAt(0).layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER
        val jammed = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        jammed.addView(MoreInfoControls.ControlButton(ctx, null, I18n.s(R.string.mi_unlock), Theme.px("ha-border-radius-3xl") ?: 24f) { p.callEntity("lock.unlock", id) }, LinearLayout.LayoutParams(0, ctx.dpi(60), 1f))
        jammed.addView(MoreInfoControls.ControlButton(ctx, null, I18n.s(R.string.mi_lock), Theme.px("ha-border-radius-3xl") ?: 24f) { p.callEntity("lock.lock", id) }, LinearLayout.LayoutParams(0, ctx.dpi(60), 1f).apply { marginStart = ctx.dpi(12) })
        into.addView(jammed, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(24) })
        var openBtn: MoreInfoControls.ControlButton? = null
        var openDone = false  // ab 2.53b1: „Fertig“ ohne Fläche (HA .open-done), nicht von Zustandsupdates übermalen
        if (has(p, id, 1)) {
            var confirm = false
            val b = MoreInfoControls.ControlButton(ctx, null, I18n.s(R.string.mi_open_door), Theme.px("ha-border-radius-3xl") ?: 24f) {}
            b.setOnClickListener {
                if (!confirm) { confirm = true; b.label?.text = I18n.s(R.string.mi_open_door_confirm); b.setFill(C.WARNING)
                    b.postDelayed({ if (confirm) { confirm = false; b.label?.text = I18n.s(R.string.mi_open_door); b.setFill(StateColor.tileColor(id, p.state(id), null)) } }, 5000)
                } else {
                    confirm = false; openDone = true; p.callEntity("lock.open", id)
                    // HA .open-done: Text „Fertig“ in --success-color ohne Fläche
                    b.label?.text = I18n.s(R.string.mi_open_door_done); b.setFill(android.graphics.Color.TRANSPARENT)
                    b.label?.setTextColor(Theme.color("success-color", 0xFF43A047.toInt()))
                    b.postDelayed({ openDone = false; b.label?.text = I18n.s(R.string.mi_open_door); b.label?.setTextColor(android.graphics.Color.WHITE)
                        b.setFill(StateColor.tileColor(id, p.state(id), null)) }, 3000)
                }
            }
            b.label?.setTextColor(android.graphics.Color.WHITE)
            openBtn = b
            into.addView(FrameLayout(ctx).apply { addView(b, FrameLayout.LayoutParams(ctx.dpi(130), ctx.dpi(60), Gravity.CENTER_HORIZONTAL)) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(24) })
        }
        p.bind(id) {
            val st = p.state(id)
            val s = st?.state ?: "unavailable"
            val isJammed = s == "jammed"
            sw.colorOn = StateColor.stateColor(id, EntityState("locked", st?.attrs ?: JSONObject())) ?: StateColor.ICON
            sw.colorOff = StateColor.stateColor(id, EntityState("unlocked", st?.attrs ?: JSONObject())) ?: StateColor.INACTIVE
            sw.checked = s in setOf("locked", "locking")
            sw.isEnabled = s != "unavailable"; sw.invalidate()
            sBox.visibility = if (isJammed) View.GONE else View.VISIBLE
            statusBox.visibility = if (isJammed) View.VISIBLE else View.GONE
            if (isJammed) status.set(Icons.forEntity(id, st), StateColor.tileColor(id, st, null), true)
            jammed.visibility = if (isJammed) View.VISIBLE else View.GONE
            openBtn?.let { if (!openDone) it.setFill(StateColor.tileColor(id, st, null)); it.isEnabled = s != "unavailable" && s != "open" && s != "opening" }
        }
    }

    // ---------------------------------------------------------------- Staubsauger

    /** more-info-vacuum: Tastengruppe (Start/Pause, Stopp, zur Basis, Lokalisieren, Fleck), Menü Saugleistung. */
    fun vacuum(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val startPause = has(p, id, 8192) || has(p, id, 4)
        var sp: MoreInfoControls.ControlButton? = null
        fun add(icon: String, fn: () -> Unit): MoreInfoControls.ControlButton {
            val b = MoreInfoControls.ControlButton(ctx, icon, radiusDp = Theme.px("ha-border-radius-3xl") ?: 24f) { fn() }
            row.addView(b, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f).apply { if (row.childCount > 0) marginStart = ctx.dpi(12) })
            return b
        }
        val buttons = ArrayList<Pair<String, MoreInfoControls.ControlButton>>()
        if (startPause) sp = add("mdi:play") {
            val cleaning = p.state(id)?.state == "cleaning"
            p.callEntity(if (cleaning && has(p, id, 4)) "vacuum.pause" else "vacuum.start", id)
        }.also { buttons += "sp" to it }
        if (has(p, id, 8)) buttons += "stop" to add("mdi:stop") { p.callEntity("vacuum.stop", id) }
        if (has(p, id, 16)) buttons += "home" to add("mdi:home-map-marker") { p.callEntity("vacuum.return_to_base", id) }
        if (has(p, id, 512)) buttons += "locate" to add("mdi:map-marker") { p.callEntity("vacuum.locate", id) }
        if (has(p, id, 1024)) buttons += "spot" to add("mdi:target-variant") { p.callEntity("vacuum.clean_spot", id) }
        if (row.childCount > 0) into.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) })
        p.bind(id) {
            val s = p.state(id)?.state ?: "unavailable"
            val off = s == "unavailable"
            sp?.let { b -> (b.getChildAt(0) as? LinearLayout)?.getChildAt(0)?.let { iv -> (iv as? IconView)?.set(if (s == "cleaning" && has(p, id, 4)) "mdi:pause" else "mdi:play", Theme.color("control-button-icon-color", C.TEXT), false) } }
            for ((k, b) in buttons) {
                b.isEnabled = !off && when (k) {
                    "stop" -> s in setOf("cleaning", "paused", "returning", "on")
                    "home" -> s !in setOf("docked", "returning")
                    else -> true
                }
                b.alpha = if (b.isEnabled) 1f else 0.5f
            }
        }
        if (has(p, id, 32) && p.state(id)?.attrs?.has("fan_speed_list") == true) selects(p, id, into, listOf("vacuum-fan-speed"))
    }

    // ---------------------------------------------------------------- Zähler, Skript

    /**
     * more-info-input_datetime / -date / -time / -datetime: Datum- und Uhrzeitfeld wie HA (ha-date-input, ha-time-input).
     * input_datetime zeigt die Felder je nach has_date/has_time; gesetzt über input_datetime.set_datetime bzw. date/time/datetime.set_value.
     */
    fun dateTime(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val d = Ha.domain(id)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun field() = TextView(ctx).apply {
            haFont("l", 16f); setTextColor(C.TEXT); minHeight = ctx.dpi(48); gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.space(4), 0, ctx.space(4), 0); background = HaDialog.fieldOf(ctx).background; isClickable = true
        }
        val date = field(); val time = field()
        row.addView(date, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(time, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(8) })
        into.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8); bottomMargin = ctx.dpi(8) })
        p.bind(id) {
            val st = p.state(id)
            val a = st?.attrs ?: JSONObject()
            val zone = HaTime.zone()
            // Aktueller Wert als lokales Datum/Uhrzeit (datetime-Zustand ist UTC → Zeitzone von HA)
            var ld: java.time.LocalDate? = null; var lt: java.time.LocalTime? = null
            val hasDate: Boolean; val hasTime: Boolean
            when (d) {
                "input_datetime" -> {
                    hasDate = a.optBoolean("has_date", false); hasTime = a.optBoolean("has_time", false)
                    if (a.has("year")) ld = runCatching { java.time.LocalDate.of(a.optInt("year"), a.optInt("month", 1), a.optInt("day", 1)) }.getOrNull()
                    if (a.has("hour")) lt = runCatching { java.time.LocalTime.of(a.optInt("hour"), a.optInt("minute"), a.optInt("second")) }.getOrNull()
                }
                "date" -> { hasDate = true; hasTime = false; ld = runCatching { java.time.LocalDate.parse(st?.state) }.getOrNull() }
                "time" -> { hasDate = false; hasTime = true; lt = runCatching { java.time.LocalTime.parse(st?.state) }.getOrNull() }
                else -> {
                    hasDate = true; hasTime = true
                    runCatching { java.time.OffsetDateTime.parse(st?.state).atZoneSameInstant(zone) }.getOrNull()?.let { ld = it.toLocalDate(); lt = it.toLocalTime() }
                }
            }
            val un = st == null || st.state == "unavailable"
            date.visibility = if (hasDate) View.VISIBLE else View.GONE
            time.visibility = if (hasTime) View.VISIBLE else View.GONE
            date.text = ld?.let { HaTime.format(it.atStartOfDay(zone).toInstant().toEpochMilli(), "yMd", zone) } ?: "–"
            time.text = lt?.let { HaTime.time(it.atDate(java.time.LocalDate.now(zone)).atZone(zone).toInstant().toEpochMilli(), zone) } ?: "–"
            for (f in listOf(date, time)) { f.isEnabled = !un; f.alpha = if (un) 0.5f else 1f }
            fun setDateTime(nd: java.time.LocalDate?, nt: java.time.LocalTime?) {
                val dStr = nd?.toString(); val tStr = nt?.let { String.format(java.util.Locale.US, "%02d:%02d:%02d", it.hour, it.minute, it.second) }
                when (d) {
                    "input_datetime" -> p.callEntity("input_datetime.set_datetime", id, JSONObject().apply {
                        if (hasDate && dStr != null) put("date", dStr); if (hasTime && tStr != null) put("time", tStr) })
                    "date" -> if (dStr != null) p.callEntity("date.set_value", id, JSONObject().put("date", dStr))
                    "time" -> if (tStr != null) p.callEntity("time.set_value", id, JSONObject().put("time", tStr))
                    else -> {
                        // ab 3.4.2b6 (HA frontend #57163): datetime ohne Wert – erst senden, wenn Datum und Uhrzeit gewählt sind
                        if (nd == null || nt == null) {
                            ld = nd; lt = nt
                            nd?.let { date.text = HaTime.format(it.atStartOfDay(zone).toInstant().toEpochMilli(), "yMd", zone) }
                            nt?.let { time.text = HaTime.time(it.atDate(java.time.LocalDate.now(zone)).atZone(zone).toInstant().toEpochMilli(), zone) }
                            return
                        }
                        val z = java.time.ZonedDateTime.of(nd, nt, zone)
                        p.callEntity("datetime.set_value", id, JSONObject().put("datetime", z.toOffsetDateTime().toString()))
                    }
                }
            }
            date.setOnClickListener {
                if (date.isEnabled) HaPickers.date(ctx, ld, false) { nd -> if (nd != null) setDateTime(nd, lt) }
            }
            time.setOnClickListener {
                if (time.isEnabled) HaPickers.time(ctx, lt?.hour ?: 0, lt?.minute ?: 0, I18n.is24(ctx)) { h, m ->
                    setDateTime(ld, java.time.LocalTime.of(h, m, 0)) }
            }
        }
    }

    /** more-info-counter: Tasten Erhöhen, Verringern, Zurücksetzen (schlicht, klein). */
    fun counter(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val btns = listOf("increment" to R.string.mi_increment, "decrement" to R.string.mi_decrement, "reset" to R.string.mi_reset).map { (svc, res) ->
            TextView(ctx).apply {
                text = I18n.s(res); haFont("m", 14f); setTextColor(C.PRIMARY); gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(ctx.dpi(12), ctx.dpi(8), ctx.dpi(12), ctx.dpi(8))
                background = HaUi.pressable(ctx, C.PRIMARY, 0f)
                setOnClickListener { p.callEntity("counter.$svc", id) }
            }.also { row.addView(it) } to svc
        }
        into.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8); bottomMargin = ctx.dpi(8) })
        p.bind(id) {
            val st = p.state(id)
            val v = st?.state?.toDoubleOrNull()
            val a = st?.attrs ?: JSONObject()
            for ((b, svc) in btns) {
                b.isEnabled = st?.state != "unavailable" && when (svc) {
                    "increment" -> !(a.has("maximum") && v == a.optDouble("maximum"))
                    "decrement" -> !(a.has("minimum") && v == a.optDouble("minimum"))
                    else -> true
                }
                b.alpha = if (b.isEnabled) 1f else 0.4f
            }
        }
    }

    /** more-info-script: Abbrechen | Ausführen (Felder des Skripts werden nicht abgefragt). */
    fun script(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val cancel = MoreInfoControls.ControlButton(ctx, "mdi:stop", I18n.s(R.string.cancel), Theme.px("ha-border-radius-3xl") ?: 24f) { p.callEntity("script.turn_off", id) }
        // Felder (more-info-script: Kasten „Skript ausführen“ mit ha-service-control) – aus get_services, sonst ohne
        var form: ScriptFields.Form? = null
        val formBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var update: () -> Unit = {}
        val run = MoreInfoControls.ControlButton(ctx, "mdi:play", I18n.s(R.string.mi_run), Theme.px("ha-border-radius-3xl") ?: 24f) {
            p.call("script.${id.substringAfter('.')}", null, form?.values?.invoke() ?: JSONObject(), id)
        }
        row.addView(cancel, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f))
        row.addView(run, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f).apply { marginStart = ctx.dpi(12) })
        into.addView(formBox, LinearLayout.LayoutParams(MATCH, WRAP))
        into.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(8) })
        update = {
            val st = p.state(id)
            val cur = st?.attrs?.optInt("current", 0) ?: 0
            val mode = st?.attrs?.optString("mode") ?: "single"
            val canRun = st != null && st.state != "unavailable" && (form?.complete?.invoke() ?: true) && when (mode) {
                "single" -> cur == 0
                "restart" -> true
                else -> cur < st.attrs.optInt("max", 10)
            }
            run.isEnabled = canRun; run.alpha = if (canRun) 1f else 0.5f
        }
        // erst nach update: aus dem Zwischenspeicher kommt die Antwort sofort (synchron)
        ScriptFields.loadFor(p, id.substringAfter('.')) { svc ->
            val desc = svc?.optJSONObject(id.substringAfter('.'))
            desc?.optString("description")?.takeIf { it.isNotEmpty() }?.let { d ->
                formBox.addView(TextView(ctx).apply { text = d; haFont("m", 14f); setTextColor(C.TEXT); gravity = android.view.Gravity.CENTER
                    setPadding(ctx.space(4), 0, ctx.space(4), ctx.space(4)) })
            }
            val fields = desc?.optJSONObject("fields")
            if (fields != null && fields.length() > 0) {
                form = ScriptFields.form(p, fields) { update() }
                formBox.addView(form!!.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.space(4) })
            }
            update()
        }
        p.bind(id) {
            val st = p.state(id)
            val cur = st?.attrs?.optInt("current", 0) ?: 0
            val mode = st?.attrs?.optString("mode") ?: "single"
            cancel.label?.text = I18n.s(if (cur > 1 && mode in setOf("queued", "parallel")) R.string.mi_cancel_all else R.string.cancel)
            cancel.isEnabled = cur > 0; cancel.alpha = if (cancel.isEnabled) 1f else 0.5f
            // HA canRun: Pflichtfelder gefüllt; single nur ohne laufende Ausführung, sonst bis max
            update()
        }
    }
}
