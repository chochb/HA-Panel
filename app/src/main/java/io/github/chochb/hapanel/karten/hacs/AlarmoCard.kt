package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * ab 3.2b6 (#49): Alarmo (custom:alarmo-card, nielsfaber/alarmo-card v1.6.9), Nachbau nach src/alarmo-card.ts,
 * components/alarmo-state-badge, -actions-bar, -sensor-badge, -button, -code-dialog, data/entity.ts, data/config.ts.
 * Kopf (Rand 0 50, Innenabstand 20 0, Abstand 20): Zustandsring 60 (Ring r 45/100, Strich 4/100, Rest in Zustandsfarbe,
 * Countdown aus `alarmo/countdown` als Zahl, ohne Countdown Puls bei arming/pending/triggered; Tippen = Verzögerung
 * überspringen bzw. Detaildialog), Name 24, Zustand 14. Meldungen (show_messages): ausgelöst durch / blockierende Sensoren
 * (mit „Offene Sensoren ignorieren“ = alarmo.arm force), umgangene Sensoren (show_bypassed_sensors). Aktionsleiste
 * (Fläche Text 5 %, Radius 18·s, Knöpfe 26·s bzw. 40·s mit Text, gewählt = Zustandsfarbe, Bereitschaftspunkt aus
 * `alarmo/ready_to_arm_modes` und `alarmo_updated`), `states:` (hide, button_label, button_icon, state_label, color,
 * button_order). Codefeld 200 breit, Tastenfeld 3 × 4 (56·s, Abstand 16, höchstens 300·s) nur bei Zahlencode
 * (`alarmo/config`); `use_code_dialog`: Code im HA-Dialog (Zahlen: Feld + Tasten, Text: Feld + Abbrechen/Senden).
 * Menü ⋮ (nur unscharf): Ausgangsverzögerung überspringen, offene Sensoren ignorieren. Schalten über alarmo.arm /
 * alarmo.disarm wie das Original. Der Code wird nie protokolliert und nach 120 s ohne Eingabe gelöscht.
 * Texte aus den Übersetzungen der Karte und den HA-Frontend-Texten (assets/alarmo-card-i18n.json).
 */
object AlarmoCard : CardType {
    override val types = setOf("custom:alarmo-card")

    override val specs = mapOf(
        "custom:alarmo-card" to """
            {
              "keys": ["entity", "name", "keep_keypad_visible", "button_scale_actions", "button_scale_keypad", "button_scale",
                       "states", "show_messages", "show_ready_indicator", "show_bypassed_sensors", "use_code_dialog", "hide_keypad"],
              "superfluous": ["use_clear_icon"]
            }
        """.trimIndent(),
    )

    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)

    override fun create(card: JSONObject, p: Panel): View? {
        val id = card.optString("entity").takeIf { !card.isNull("entity") && Alarmo.isAlarmEntity(it) } ?: return null
        return AlarmoView(p, card, id)
    }

    // --- Übersetzungen wie localize.ts: Sprache, sonst Grundsprache, sonst Englisch ---
    private var i18n: JSONObject? = null

    /** Abschnitt arm_options / errors (Karte) oder ha (HA-Frontend: disarm, code, enter_code, cancel, submit, clear, modes.*). */
    fun tr(ctx: Context, sec: String, key: String): String {
        val all = i18n ?: (try {
            JSONObject(ctx.assets.open("alarmo-card-i18n.json").bufferedReader().use { it.readText() })
        } catch (e: Exception) { JSONObject() }).also { i18n = it }
        fun get(l: String): String? {
            val k = all.keys().asSequence().firstOrNull { it.equals(l, true) } ?: return null
            return all.optJSONObject(k)?.optJSONObject(sec)?.optString(key)?.takeIf { it.isNotEmpty() }
        }
        val lang = I18n.lang
        return get(lang) ?: get(lang.substringBefore('-')) ?: get("en") ?: key
    }

    /** --label-badge-red / --label-badge-yellow wie im HA-Frontend. */
    fun red(): Int = Theme.color("label-badge-red", 0xFFDF4C1E.toInt())
    fun yellow(): Int = Theme.color("label-badge-yellow", 0xFFF4B400.toInt())

    /** Zustandsfarbe (computeStateColor): Farbe aus `states.<zustand>.color`, sonst Zustandsfarbe des Themes. */
    fun stateColor(card: JSONObject, id: String, st: EntityState?, useArmMode: Boolean): Int {
        if (st == null || st.state.isEmpty()) return StateColor.UNAVAILABLE
        val s = Alarmo.colorState(card, st.state, Alarmo.str(st.attrs, "arm_mode"), Alarmo.supportedFeatures(st.attrs), useArmMode)
        Alarmo.configColor(card, s)?.let { c -> StateColor.named(c)?.let { return it } }
        if (s !in Alarmo.ALARM_STATES) return Theme.color("disabled-color", StateColor.INACTIVE)
        return StateColor.stateColor(id, EntityState(s, st.attrs, st.lc)) ?: StateColor.INACTIVE
    }

    /** Fläche mit Welle (alarmo-button / ha-control-button): fill, Rand optional, Radius in px. */
    fun pressable(ctx: Context, fill: Int, radius: Float, stroke: Int? = null): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(fill); cornerRadius = radius; stroke?.let { setStroke(ctx.dpi(1), it) } }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radius }
        return RippleDrawable(ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), shape, mask)
    }
}

/**
 * Reine Logik der Alarmo-Karte (ohne Android, ab 3.2b6 #49), getestet in AlarmoCardTest.
 * Benennung wie im Original: Aktionen arm_away …/disarm, Zustände armed_away …/disarmed.
 */
object Alarmo {
    val ALARM_STATES = listOf("disarmed", "arming", "pending", "triggered", "armed_away", "armed_home", "armed_night",
        "armed_vacation", "armed_custom_bypass")
    val PENDING_STATES = setOf("arming", "pending")

    /** const.ts ICONS (Zustandsring). */
    val STATE_ICONS = mapOf("armed_away" to "mdi:shield-lock", "armed_home" to "mdi:shield-home", "armed_night" to "mdi:shield-moon",
        "armed_vacation" to "mdi:shield-airplane", "armed_custom_bypass" to "mdi:security", "disarmed" to "mdi:shield-off",
        "arming" to "mdi:shield-outline", "pending" to "mdi:shield-outline", "triggered" to "mdi:bell-ring")

    /** const.ts ActionToIcon. */
    val ACTION_ICONS = mapOf("arm_away" to "mdi:lock", "arm_home" to "mdi:home", "arm_night" to "mdi:moon-waning-crescent",
        "arm_vacation" to "mdi:airplane", "arm_custom_bypass" to "mdi:shield", "disarm" to "mdi:shield-off")

    /** const.ts ActionToState. */
    val ACTION_TO_STATE = mapOf("arm_away" to "armed_away", "arm_home" to "armed_home", "arm_night" to "armed_night",
        "arm_vacation" to "armed_vacation", "arm_custom_bypass" to "armed_custom_bypass", "disarm" to "disarmed")

    const val MIN_SCALE = 1.0
    const val MAX_SCALE = 2.5
    const val CODE_CLEAR_MS = 120_000L

    fun isAlarmEntity(id: String) = id.substringBefore('.', "") == "alarm_control_panel"

    fun str(o: JSONObject?, k: String): String? = o?.takeIf { it.has(k) && !it.isNull(k) }?.optString(k)?.takeIf { it.isNotEmpty() }

    fun supportedFeatures(attrs: JSONObject?): Int = (attrs?.opt("supported_features") as? Number)?.toInt() ?: 0

    /** data/entity.ts calcSupportedActions: Reihenfolge away, home, night, vacation, custom_bypass. */
    fun supportedActions(sf: Int): List<String> = buildList {
        if (sf and 2 != 0) add("arm_away")
        if (sf and 1 != 0) add("arm_home")
        if (sf and 4 != 0) add("arm_night")
        if (sf and 32 != 0) add("arm_vacation")
        if (sf and 16 != 0) add("arm_custom_bypass")
    }

    /** data/config.ts calcStateConfig: `states.<zustand>` der Karte (oder leer). */
    fun stateConfig(card: JSONObject, state: String): JSONObject = card.optJSONObject("states")?.optJSONObject(state) ?: JSONObject()

    /** actions-bar calcButtonVisible: hide true/false oder always/never/armed/disarmed. */
    fun buttonVisible(hide: Any?, entityState: String): Boolean = when (hide) {
        null, JSONObject.NULL -> true
        is Boolean -> !hide
        "always" -> false
        "never" -> true
        "armed" -> entityState == "disarmed"
        "disarmed" -> entityState != "disarmed"
        else -> true
    }

    private fun hideOf(card: JSONObject, action: String): Any? = stateConfig(card, ACTION_TO_STATE[action] ?: action).opt("hide")

    /** Sichtbare Aktionen: disarm + unterstützte, nach `hide` gefiltert, nach `button_order` sortiert (ohne Ordnung hinten, stabil). */
    fun actions(card: JSONObject, sf: Int, entityState: String): List<String> {
        val list = (listOf("disarm") + supportedActions(sf)).filter { buttonVisible(hideOf(card, it), entityState) }
        fun order(a: String): Double? = stateConfig(card, ACTION_TO_STATE.getValue(a)).let { o ->
            if (o.has("button_order") && !o.isNull("button_order")) o.optDouble("button_order", Double.NaN).takeIf { !it.isNaN() } else null }
        return list.sortedWith { a, b ->
            val oa = order(a); val ob = order(b)
            when { oa == null && ob == null -> 0; ob == null -> -1; oa == null -> 1; else -> oa.compareTo(ob) }
        }
    }

    /** Ausgewählter Modus der Leiste: Zustand, außerhalb der Modi arm_mode (z. B. beim Scharfschalten). */
    fun selected(entityState: String, armMode: String?): String =
        if (entityState !in ACTION_TO_STATE.values && !armMode.isNullOrEmpty()) armMode else entityState

    /** Mindestens ein Knopf mit Text: alle Knöpfe 40·s statt 26·s hoch. */
    fun hasTextLabel(card: JSONObject, actions: List<String>): Boolean = actions.any { a ->
        val o = stateConfig(card, ACTION_TO_STATE.getValue(a))
        !o.has("button_label") || o.isNull("button_label") || o.optString("button_label").isNotEmpty()
    }

    /** `button_label` gesetzt (auch leer = ohne Text); null = Standardtext. */
    fun buttonLabel(card: JSONObject, action: String): String? =
        stateConfig(card, ACTION_TO_STATE.getValue(action)).let { o -> if (o.has("button_label") && !o.isNull("button_label")) o.optString("button_label") else null }

    fun buttonIcon(card: JSONObject, action: String): String =
        str(stateConfig(card, ACTION_TO_STATE.getValue(action)), "button_icon") ?: ACTION_ICONS.getValue(action)

    /** computeStateDisplay: `state_label` aus der Karte, sonst null (Zustandstext von HA). */
    fun stateLabel(card: JSONObject, state: String): String? = if (state in ALARM_STATES) str(stateConfig(card, state), "state_label") else null

    /** computeStateColor: Zustand, nach dem gefärbt wird (useArmMode: arm_mode beim Scharfschalten, einzige Aktion). */
    fun colorState(card: JSONObject, state: String, armMode: String?, sf: Int, useArmMode: Boolean): String {
        var s = state
        if (useArmMode) {
            s = selected(state, armMode)
            // wie das Original: jedes „wahre“ hide (auch always/never/…) zählt hier als ausgeblendet
            val opts = (listOf("disarm") + supportedActions(sf)).filter { !truthy(stateConfig(card, ACTION_TO_STATE.getValue(it)).opt("hide")) }
            if (opts.size == 1) s = ACTION_TO_STATE.getValue(opts[0])
        }
        return s
    }

    /** JavaScript-Wahrheitswert eines Konfigurationswerts. */
    fun truthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is Boolean -> v
        is String -> v.isNotEmpty()
        is Number -> v.toDouble() != 0.0 && !v.toDouble().isNaN()
        else -> true
    }

    /** `states.<zustand>.color` (Farbname oder CSS-Farbe), null = Theme-Farbe. */
    fun configColor(card: JSONObject, state: String): String? = str(stateConfig(card, state), "color")

    /** Name: `name` der Karte (nicht leer), sonst friendly_name. */
    fun name(card: JSONObject, attrs: JSONObject?, id: String): String =
        card.optString("name").takeIf { !card.isNull("name") && it.isNotEmpty() } ?: str(attrs, "friendly_name") ?: id

    /** codeRequired: code_format nicht null (fehlt es, gilt es wie im Original als verlangt). */
    fun codeRequired(attrs: JSONObject?): Boolean = attrs == null || !attrs.has("code_format") || !attrs.isNull("code_format")

    /** Skalierung (button_scale_actions / _keypad, früher button_scale), 1 … 2,5. */
    fun scale(card: JSONObject, key: String): Double {
        val v = (card.opt(key) as? Number)?.toDouble()?.takeIf { it != 0.0 } ?: (card.opt("button_scale") as? Number)?.toDouble() ?: 1.0
        return v.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** Restzeit des Countdowns in Sekunden (nie negativ). */
    fun remaining(endMs: Long, nowMs: Long): Double = ((endMs - nowMs) / 1000.0).coerceAtLeast(0.0)

    /** Zahl im Zustandsring: gerundete Restsekunden. */
    fun countdownText(remaining: Double): String = Math.max(Math.round(remaining), 0L).toString()

    /** getFraction: Anteil des Rings ((gerundete Restzeit − 1) / Dauer), ohne Dauer ganz. */
    fun fraction(remaining: Double, duration: Double): Float =
        if (duration <= 0.0) 1f else ((Math.round(remaining) - 1) / duration).toFloat().coerceIn(0f, 1f)

    /** Ereignis gehört zu diesem Bereich (alarmo_updated area_id; Hauptalarm = null). */
    fun sameArea(eventArea: Any?, area: Any?): Boolean {
        fun norm(v: Any?): String? = when (v) { null, JSONObject.NULL -> null; is Number -> v.toLong().toString(); else -> v.toString() }
        return norm(eventArea) == norm(area)
    }

    /** Befehl aus failed_to_arm (arm_away …) als Modus für alarmo.arm (armed_away …). */
    fun modeOfCommand(cmd: String?): String? = when {
        cmd.isNullOrEmpty() -> null
        cmd in ACTION_TO_STATE -> ACTION_TO_STATE[cmd]
        cmd in ACTION_TO_STATE.values -> cmd
        else -> null
    }

    /** open_sensors: Objekt {entity: zustand} oder Liste. */
    fun sensorIds(v: Any?): List<String> = when (v) {
        is JSONObject -> v.keys().asSequence().toList()
        is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it) as? String }
        else -> emptyList()
    }

    /** Welche Meldung: "triggered", "blocking" (Scharfschalten gescheitert), "bypassed" oder null. */
    fun message(card: JSONObject, state: String, attrs: JSONObject?, warning: Boolean): String? {
        if (!card.optBoolean("show_messages", true)) return null
        val open = truthy(attrs?.opt("open_sensors"))
        if (open && state == "triggered") return "triggered"
        if (open && warning) return "blocking"
        if (state.startsWith("armed_") && sensorIds(attrs?.opt("bypassed_sensors")).isNotEmpty() && card.optBoolean("show_bypassed_sensors", true)) return "bypassed"
        return null
    }
}

/** Die Karte selbst (eine Instanz je Kartenaufbau). */
@SuppressLint("ViewConstructor")
private class AlarmoView(private val p: Panel, private val card: JSONObject, private val id: String) : FrameLayout(p.act) {
    private val ctx = p.act
    private val sA = Alarmo.scale(card, "button_scale_actions").toFloat()
    private val sK = Alarmo.scale(card, "button_scale_keypad").toFloat()
    private val keepKeypad = card.optBoolean("keep_keypad_visible", false)
    private val useDialog = card.optBoolean("use_code_dialog", false)
    private val hideKeypad = card.optBoolean("hide_keypad", false)

    // Zustand wie die Karte (@state)
    private var input = ""
    private var codeError = false
    private var warning = false
    private var area: Any? = null
    private var areaKnown = false
    private var codeFormat: String? = null
    private var backend: Boolean? = null
    private var readyModes: List<String>? = null
    private var skipDelay = false
    private var force = false
    private var lastCommand: String? = null
    private var lastCode: String? = null
    private var lastState: String? = null
    private var lastChanged = 0.0
    private var dialog: CodeDialog? = null
    /** Zuletzt im Dialog gesendeter Code (nur für „Offene Sensoren ignorieren“, nie protokolliert). */
    private var lastDialogCode: String? = null
    private var lastFormat: String? = "-"
    private val watched = HashSet<String>()

    // Countdown (alarmo-state-badge)
    private var duration = 0.0
    private var endMs = 0L

    private val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, ctx.dpi(16)) }
    private val ring = Ring(ctx)
    private val ringValue = TextView(ctx).apply {
        gravity = Gravity.CENTER; includeFontPadding = false; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 21f); typeface = Theme.typeface(500)
    }
    private val ringIcon = IconView(ctx, 25, false)
    private val badge = FrameLayout(ctx)
    private val nameView = StdUtil.text(ctx, 24f, C.TEXT)
    private val stateView = StdUtil.text(ctx, 14f, C.TEXT)
    private val warnBox = Pct90(ctx).apply { setPadding(0, 0, 0, ctx.dpi(20)) }
    private val actionsBar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val field = HaDialog.fieldOf(ctx, AlarmoCard.tr(ctx, "ha", "code"))
    private val hint = StdUtil.text(ctx, 12f, AlarmoCard.red())
    private val fieldBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val keypad = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
    private val keys = ArrayList<TextView>()
    private lateinit var clearKey: TextView
    private val menuBtn = TextView(ctx)
    private val noBackend = StdUtil.text(ctx, 14f, C.TEXT).apply { maxLines = 6; setPadding(ctx.dpi(16), ctx.dpi(16), ctx.dpi(16), ctx.dpi(16)) }
    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { val t = it.animatedValue as Float; badge.alpha = Math.abs(1f - 2f * t) }
    }
    private val clearTimer = Runnable { clearCode() }
    private val tick = object : Runnable {
        override fun run() {
            if (endMs <= 0L) return
            updateRing(true)
            if (Alarmo.remaining(endMs, System.currentTimeMillis()) > 0) postDelayed(this, 1000)
        }
    }
    private var settingText = false

    init {
        background = cardBg(ctx)
        // Kopf: Zustandsring 60, Name 24, Zustand 14 (Rand 0 50, Innenabstand 20 0, Abstand 20)
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(ctx.dpi(50), ctx.dpi(20), ctx.dpi(50), ctx.dpi(20)) }
        badge.addView(ring, LayoutParams(MATCH, MATCH))
        badge.addView(ringIcon, LayoutParams(WRAP, WRAP, Gravity.CENTER))
        badge.addView(ringValue, LayoutParams(MATCH, MATCH))
        badge.setOnClickListener { badgeClick() }
        head.addView(badge, LinearLayout.LayoutParams(ctx.dpi(60), ctx.dpi(60)))
        val summary = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
            addView(nameView); addView(stateView) }
        head.addView(summary, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ctx.dpi(20) })
        nameView.ellipsize = null; nameView.maxLines = 2; stateView.maxLines = 2
        body.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(noBackend, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(warnBox, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(actionsBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = ctx.dpi(10); rightMargin = ctx.dpi(10) })
        // Codefeld (ha-input, 200 breit, Rand 15) mit Fehlerhinweis
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        if (android.os.Build.VERSION.SDK_INT >= 26) field.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        field.gravity = Gravity.CENTER
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                if (settingText) return
                clearCodeError(); input = s?.toString() ?: ""; setCodeClearTimer(); refreshKeys()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        hint.gravity = Gravity.CENTER; hint.visibility = View.GONE
        fieldBox.addView(field, LinearLayout.LayoutParams(ctx.dpi(200), WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
        fieldBox.addView(hint, LinearLayout.LayoutParams(ctx.dpi(200), WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ctx.dpi(4) })
        body.addView(fieldBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(15); bottomMargin = ctx.dpi(15) })
        buildKeypad()
        body.addView(keypad, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(body, LayoutParams(MATCH, WRAP))
        // Menü ⋮ (ha-dropdown, rechts 4 oben 4): Optionen fürs Scharfschalten, nur unscharf
        menuBtn.apply {
            typeface = Mdi.typeface; text = Mdi.glyph("mdi:dots-vertical"); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); setTextColor(C.TEXT)
            gravity = Gravity.CENTER; includeFontPadding = false
            background = RippleDrawable(ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
            setOnClickListener { armMenu(this) }
        }
        addView(menuBtn, LayoutParams(ctx.dpi(48), ctx.dpi(48), Gravity.TOP or Gravity.END).apply { topMargin = ctx.dpi(4); marginEnd = ctx.dpi(4) })

        p.subscription { c ->
            loadBackend(c)
            c.subscribe(JSONObject().put("type", "subscribe_events").put("event_type", "alarmo_updated")) { ev -> post { onAlarmoEvent(ev) } }
        }
        p.bind(id) { onState() }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { if (endMs > 0L) { removeCallbacks(tick); post(tick) }; render() }
            override fun onViewDetachedFromWindow(v: View) { pulse.cancel(); removeCallbacks(tick); removeCallbacks(clearTimer); dialog?.dismiss() }
        })
    }

    // --- Daten der Integration (loadBackendConfig) ---

    private fun loadBackend(c: HaClient) {
        if (backend == true) return
        c.request(JSONObject().put("type", "alarmo/entities")) { ok, msg ->
            post {
                if (!ok) { backend = false; render(); return@post }
                val list = msg.optJSONArray("result")
                if (list != null) for (i in 0 until list.length()) {
                    val e = list.optJSONObject(i) ?: continue
                    if (e.optString("entity_id") == id) { area = e.opt("area_id")?.takeIf { it != JSONObject.NULL && it != "" }; areaKnown = true }
                }
                c.request(JSONObject().put("type", "alarmo/config")) { ok2, m2 ->
                    post {
                        if (!ok2) { backend = false; render(); return@post }
                        codeFormat = m2.optJSONObject("result")?.let { Alarmo.str(it, "code_format") }
                        backend = true
                        c.request(JSONObject().put("type", "alarmo/ready_to_arm_modes").put("entity_id", id)) { ok3, m3 ->
                            post {
                                if (ok3) readyModes = m3.optJSONObject("result")?.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                                else backend = false
                                render()
                            }
                        }
                        render()
                    }
                }
            }
        }
    }

    /** alarmo_updated (_fetchData); offener Codedialog bekommt dieselben Ereignisse. */
    private fun onAlarmoEvent(ev: JSONObject) {
        val d = ev.optJSONObject("data") ?: return
        // Entität unbekannt (nicht von Alarmo): wie das Original kein Ereignis zuordnen
        if (!areaKnown || !Alarmo.sameArea(d.opt("area_id"), area)) return
        val e = d.optString("event")
        dialog?.onEvent(e)
        when (e) {
            "arm" -> clearCode()
            "invalid_code_provided", "no_code_provided" -> showCodeError()
            "failed_to_arm" -> {
                warning = true; lastCommand = Alarmo.str(d, "command")
                lastCode = lastDialogCode ?: input
                clearCode()
            }
            "command_not_allowed" -> clearCode()
            "ready_to_arm_modes_changed" -> readyModes = d.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.optString(it) } }
        }
        render()
    }

    /** Zustandswechsel (processStateUpdate + Countdown des Zustandsrings). */
    private fun onState() {
        val st = p.state(id)
        val s = st?.state
        if (backend == false) p.client?.let { loadBackend(it) }
        if (st != null && s != null) {
            // ab 3.3.4b1 (HA-Panel#49): Codedialog schließt auch, wenn sich nach dem Senden der Zustand ändert – nicht nur über
            // alarmo_updated (das ohne bekannte Alarmo-Fläche/area nicht zugeordnet wird; dann blieb der Dialog offen)
            if (lastState != null && s != lastState) dialog?.stateChanged()
            if (s == "disarmed") clearCode()
            else if (lastState != null && st.lc != lastChanged) clearCode()
            if (s != lastState) {
                if (s in Alarmo.PENDING_STATES) startTimer()
                else if (lastState in Alarmo.PENDING_STATES) stopTimer()
            }
            lastChanged = st.lc
        }
        lastState = s
        render()
    }

    private fun startTimer() {
        removeCallbacks(tick)
        p.client?.request(JSONObject().put("type", "alarmo/countdown").put("entity_id", id)) { ok, msg ->
            post {
                val r = msg.optJSONObject("result")
                if (ok && r != null && p.state(id)?.state in Alarmo.PENDING_STATES) {
                    duration = r.optDouble("delay", 0.0)
                    endMs = System.currentTimeMillis() + (r.optDouble("remaining", 0.0) * 1000).toLong()
                    removeCallbacks(tick); post(tick)
                    render()
                }
            }
        }
    }

    private fun stopTimer() { removeCallbacks(tick); endMs = 0L; duration = 0.0 }

    private fun timerRunning() = endMs > 0L && duration > 0.0

    private fun badgeClick() {
        val s = p.state(id)?.state
        if (s in Alarmo.PENDING_STATES && endMs > 0L) p.call("alarmo.skip_delay", null, JSONObject().put("entity_id", id))
        else MoreInfo.show(p, id)
    }

    // --- Code (Eingabe, Fehler, Löschen nach 120 s) ---

    private fun setInput(v: String) {
        input = v
        settingText = true; field.setText(v); settingText = false
        refreshKeys()
    }

    private fun showCodeError() {
        if (fieldBox.visibility != View.VISIBLE) return
        codeError = true
        hint.text = AlarmoCard.tr(ctx, "errors", "invalid_pin"); hint.visibility = View.VISIBLE
        field.setTextColor(AlarmoCard.red())
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 400
            addUpdateListener { val t = it.animatedValue as Float; fieldBox.translationX = (Math.sin(t * Math.PI * 4) * ctx.dpf(10f)).toFloat() }
            start()
        }
    }

    private fun clearCodeError() {
        if (!codeError) return
        codeError = false
        hint.visibility = View.GONE; field.setTextColor(C.TEXT)
        setInput(""); removeCallbacks(clearTimer)
    }

    private fun clearCode() {
        setInput(""); clearCodeError(); removeCallbacks(clearTimer)
    }

    private fun setCodeClearTimer() {
        removeCallbacks(clearTimer)
        if (input.isNotEmpty()) postDelayed(clearTimer, Alarmo.CODE_CLEAR_MS)
    }

    // --- Aktionen ---

    private fun armMenu(anchor: View) {
        val pm = PopupMenu(ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault), anchor, Gravity.END)
        pm.menu.add(0, 0, 0, AlarmoCard.tr(ctx, "arm_options", "heading")).isEnabled = false
        pm.menu.add(0, 1, 1, AlarmoCard.tr(ctx, "arm_options", "skip_delay")).setCheckable(true).isChecked = skipDelay
        pm.menu.add(0, 2, 2, AlarmoCard.tr(ctx, "arm_options", "force")).setCheckable(true).isChecked = force
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) { 1 -> skipDelay = !skipDelay; 2 -> force = !force }
            true
        }
        pm.show()
    }

    private fun actionClick(action: String) {
        clearCodeError()
        val st = p.state(id)
        if (useDialog && !hideKeypad && Alarmo.codeRequired(st?.attrs)) {
            dialog?.dismiss()
            dialog = CodeDialog(action).also { it.show() }
            return
        }
        send(action, input)
        warning = false; skipDelay = false; force = false
        render()
    }

    /** alarmo.disarm / alarmo.arm (mit skip_delay, force) wie die Karte; der Code geht nur an HA. */
    private fun send(action: String, code: String) {
        if (action == "disarm") p.call("alarmo.disarm", null, JSONObject().put("entity_id", id).put("code", code))
        else p.call("alarmo.arm", null, JSONObject().put("skip_delay", skipDelay).put("force", force).put("entity_id", id)
            .put("mode", Alarmo.ACTION_TO_STATE[action]).put("code", code))
    }

    private fun forceRetry() {
        val mode = Alarmo.modeOfCommand(lastCommand) ?: return
        p.call("alarmo.arm", null, JSONObject().put("entity_id", id).put("mode", mode).put("code", lastCode ?: "").put("force", true))
        lastCommand = null; lastCode = null; lastDialogCode = null
    }

    // --- Darstellung ---

    private fun render() {
        val st = p.state(id)
        val s = st?.state ?: "unavailable"
        val attrs = st?.attrs
        val color = AlarmoCard.stateColor(card, id, st, false)
        nameView.text = Alarmo.name(card, attrs, id)
        stateView.text = Alarmo.stateLabel(card, s) ?: Ha.stateText(id, st)
        nameView.setTextColor(C.TEXT); stateView.setTextColor(C.TEXT)
        noBackend.visibility = if (backend == false) View.VISIBLE else View.GONE
        noBackend.text = "Could not establish a connection with the alarmo integration. Please check if it is installed and the correct entity is selected in the card settings."
        menuBtn.visibility = if (s == "disarmed") View.VISIBLE else View.GONE

        // Zustandsring
        ring.track = Theme.color("disabled-text-color", 0xFF6F6F6F.toInt()); ring.color = color
        ringValue.setTextColor(color)
        ringIcon.set(Alarmo.STATE_ICONS[s] ?: "mdi:shield-outline", color, false)
        updateRing(false)
        val pulsing = (s == "triggered" || s in Alarmo.PENDING_STATES) && !timerRunning()
        if (pulsing) { if (!pulse.isStarted) pulse.start() } else if (pulse.isStarted) { pulse.cancel(); badge.alpha = 1f }

        renderWarning(s, attrs)
        renderActions(st, s)

        // Codefeld und Tastenfeld
        val required = Alarmo.codeRequired(attrs)
        val showField = !((!required && !keepKeypad) || useDialog)
        fieldBox.visibility = if (showField) View.VISIBLE else View.GONE
        field.isEnabled = required
        if (lastFormat != codeFormat) {
            lastFormat = codeFormat
            field.inputType = if (codeFormat == "number") InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val showKeypad = !((!required && !keepKeypad) || codeFormat != "number" || useDialog || hideKeypad)
        keypad.visibility = if (showKeypad) View.VISIBLE else View.GONE
        refreshKeys()
    }

    private fun updateRing(animate: Boolean) {
        val now = System.currentTimeMillis()
        if (timerRunning()) {
            val rem = Alarmo.remaining(endMs, now)
            ringValue.text = Alarmo.countdownText(rem); ringValue.visibility = View.VISIBLE; ringIcon.visibility = View.GONE
            ring.setFraction(Alarmo.fraction(rem, duration), animate)
            if (rem <= 0) removeCallbacks(tick)
        } else {
            ringValue.visibility = View.GONE; ringIcon.visibility = View.VISIBLE
            ring.setFraction(1f, false)
        }
    }

    /** _renderWarning: Kasten mit Titel im oberen Rand (90 % breit, Rand 0 auto 20), Sensoren je 64 breit. */
    private fun renderWarning(s: String, attrs: JSONObject?) {
        warnBox.removeAllViews()
        val kind = Alarmo.message(card, s, attrs, warning)
        if (kind == null) { warnBox.visibility = View.GONE; return }
        warnBox.visibility = View.VISIBLE
        val yellow = kind == "bypassed"
        val border = if (yellow) AlarmoCard.yellow() else AlarmoCard.red()
        val titleColor = if (yellow) 0xFFD0863D.toInt() else AlarmoCard.red()
        val ids = Alarmo.sensorIds(if (yellow) attrs?.opt("bypassed_sensors") else attrs?.opt("open_sensors"))
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply { setStroke(ctx.dpi(1), border); cornerRadius = ctx.dpf(4f) }
            setPadding(ctx.dpi(15), ctx.dpi(14), ctx.dpi(15), ctx.dpi(5))
        }
        val flow = FlowRow(ctx).apply { align = 0 }
        for (sid in ids) {
            watch(sid)
            flow.addView(sensorBadge(sid, if (yellow) AlarmoCard.yellow() else AlarmoCard.red()))
        }
        box.addView(flow, LinearLayout.LayoutParams(MATCH, WRAP))
        if (kind == "blocking") {
            val b = TextView(ctx).apply {
                text = AlarmoCard.tr(ctx, "arm_options", "force"); setTextColor(C.PRIMARY); gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f * sA); typeface = Theme.typeface(500); letterSpacing = 0.04f
                val pad = ctx.dpi((14 * sA).toInt()); setPadding(pad, pad, pad, pad)
                background = AlarmoCard.pressable(ctx, Color.TRANSPARENT, ctx.dpf(8f), Theme.color("outline-color", HaUi.alpha(C.TEXT, 0.2f)))
                setOnClickListener { forceRetry() }
            }
            box.addView(b, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ctx.dpi(5); bottomMargin = ctx.dpi(10) })
        }
        val title = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(C.TILE); setPadding(ctx.dpi(5), 0, ctx.dpi(5), 0)
            addView(IconView(ctx, 24, false).apply { set("mdi:alert", titleColor, false) }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)).apply { marginEnd = ctx.dpi(4) })
            addView(StdUtil.text(ctx, 14f, titleColor, 500).apply {
                maxLines = 3; ellipsize = null
                text = AlarmoCard.tr(ctx, "errors", when (kind) { "blocking" -> "blocking_sensors"; "triggered" -> "triggered_sensors"; else -> "bypassed_sensors" })
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        val frame = FrameLayout(ctx)
        frame.addView(box, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(12) })
        frame.addView(title, LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { leftMargin = ctx.dpi(15); rightMargin = ctx.dpi(15) })
        warnBox.addView(frame, LayoutParams(MATCH, WRAP))
    }

    /** Sensoren, die nicht im Dashboard stehen, zusätzlich abonnieren (einmal je Entität). */
    private fun watch(sid: String) {
        if (!watched.add(sid)) return
        if (p.state(sid) == null) p.subscription { c -> c.watch(sid) { post { render() } } }
        var first = true
        p.bind(sid) { if (first) first = false else post { render() } }
    }

    /** alarmo-sensor-badge: Kreis 2,5 em (Rand 0,1 em, aktiv rot), Zustand als Pille unten, Name 0,9 em darunter. */
    private fun sensorBadge(sid: String, activeColor: Int): View {
        val st = p.state(sid)
        val active = st?.state == "on"
        val ring = if (active) activeColor else C.PRIMARY
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { MoreInfo.show(p, sid) } }
        val circle = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(ctx.dpi(2), ring) }
            addView(IconView(ctx, 24, false).apply { set(Ha.icon(sid, st), C.TEXT, false) }, LayoutParams(WRAP, WRAP, Gravity.CENTER))
        }
        val pill = StdUtil.text(ctx, 10f, Color.WHITE, 500).apply {
            text = (if (st == null) I18n.s(R.string.unavailable) else Ha.stateText(sid, st)).uppercase(I18n.locale)
            gravity = Gravity.CENTER; setPadding(ctx.dpi(6), ctx.dpi(2), ctx.dpi(6), ctx.dpi(2))
            background = GradientDrawable().apply { cornerRadius = ctx.dpf(10f); setColor(ring) }
        }
        val wrap = FrameLayout(ctx).apply { clipChildren = false
            addView(circle, LayoutParams(ctx.dpi(52), ctx.dpi(52), Gravity.CENTER_HORIZONTAL))
            addView(pill, LayoutParams(WRAP, WRAP, Gravity.CENTER_HORIZONTAL).apply { topMargin = ctx.dpi(44) }) }
        col.addView(wrap, LinearLayout.LayoutParams(ctx.dpi(64), ctx.dpi(62)))
        val name = Alarmo.str(st?.attrs, "friendly_name") ?: sid.substringAfter('.')
        col.addView(StdUtil.text(ctx, 12.6f, C.TEXT).apply { text = name; gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(ctx.dpi(64), WRAP).apply { topMargin = ctx.dpi(8) })
        col.layoutParams = android.view.ViewGroup.LayoutParams(ctx.dpi(64), WRAP)
        col.setPadding(0, ctx.dpi(5), 0, ctx.dpi(5))
        return col
    }

    /** alarmo-actions-bar: Fläche Text 5 % (Radius 18·s, Innenabstand 4), Knöpfe gleich breit, gewählt in Zustandsfarbe. */
    private fun renderActions(st: EntityState?, s: String) {
        actionsBar.removeAllViews()
        if (st == null) return
        val list = Alarmo.actions(card, Alarmo.supportedFeatures(st.attrs), s)
        if (list.isEmpty()) return
        val selected = Alarmo.selected(s, Alarmo.str(st.attrs, "arm_mode"))
        val selColor = AlarmoCard.stateColor(card, id, st, true)
        val hasText = Alarmo.hasTextLabel(card, list)
        val ready = if (card.optBoolean("show_ready_indicator", true)) readyModes else null
        actionsBar.background = GradientDrawable().apply { setColor(HaUi.alpha(C.TEXT, 0.05f)); cornerRadius = ctx.dpf(18f * sA) }
        val pad = ctx.dpi(4); actionsBar.setPadding(pad, pad, pad, pad)
        for (a in list) {
            val state = Alarmo.ACTION_TO_STATE.getValue(a)
            val isSel = state == selected
            val fg = if (isSel) Color.WHITE else C.TEXT
            val content = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(ctx.dpi(2), ctx.dpi(8), ctx.dpi(2), ctx.dpi(8))
                background = AlarmoCard.pressable(ctx, if (isSel) selColor else Color.TRANSPARENT, ctx.dpf(14f * sA))
                minimumHeight = ctx.dpi(((if (hasText) 40f else 26f) * sA + 16).toInt())
                setOnClickListener { actionClick(a) }
            }
            val iconBox = FrameLayout(ctx).apply { clipChildren = false }
            iconBox.addView(IconView(ctx, (22 * sA).toInt(), false).apply { set(Alarmo.buttonIcon(card, a), fg, false) }, LayoutParams(WRAP, WRAP, Gravity.CENTER))
            if (!isSel && ready != null) {
                val ok = a == "disarm" || state in ready
                iconBox.addView(IconView(ctx, (22 * sA).toInt(), false).apply {
                    set("mdi:circle-medium", if (ok) Theme.color("green-color", 0xFF4CAF50.toInt()) else Theme.color("red-color", 0xFFF44336.toInt()), false)
                }, LayoutParams(WRAP, WRAP, Gravity.CENTER).apply { leftMargin = ctx.dpi((28 * sA).toInt()); bottomMargin = ctx.dpi(8) })
            }
            content.addView(iconBox, LinearLayout.LayoutParams(MATCH, ctx.dpi((22 * sA).toInt())))
            val label = Alarmo.buttonLabel(card, a) ?: if (a == "disarm" && s != "disarmed") AlarmoCard.tr(ctx, "ha", "disarm")
                else AlarmoCard.tr(ctx, "ha", "modes.$state")
            if (label.isNotEmpty()) content.addView(StdUtil.text(ctx, 16f * sA, fg).apply {
                    text = label; gravity = Gravity.CENTER; ellipsize = null; maxLines = 1; fitWidth(this, 16f * sA)
                }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.dpi(4) })
            actionsBar.addView(content, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(1); marginEnd = ctx.dpi(1) })
        }
    }

    /** Beschriftung schmaler Spalten (z. B. „Deaktiviert“ auf vier Tasten): Schrift bis 60 % verkleinern statt abschneiden. */
    private fun fitWidth(tv: TextView, sp: Float) {
        tv.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ ->
            if (r - l == or_ - ol) return@addOnLayoutChangeListener
            val t = v as TextView
            val avail = (r - l - t.paddingLeft - t.paddingRight).toFloat()
            if (avail <= 0f) return@addOnLayoutChangeListener
            val paint = android.text.TextPaint(t.paint)
            var size = sp
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, size, t.resources.displayMetrics)
            while (size > sp * 0.6f && paint.measureText(t.text.toString()) > avail) {
                size -= 0.5f
                paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, size, t.resources.displayMetrics)
            }
            if (size != sp || t.textSize != paint.textSize) t.post { t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size) }
        }
    }

    /** #keypad: 1–9, Lücke, 0, Löschen (rot); Tasten 56·s rund, Text 5 %, Schrift 24·s, Abstand 16, höchstens 300·s. */
    private fun buildKeypad() {
        val size = ctx.dpi((56 * sK).toInt()); val gap = ctx.dpi(16)
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "clear"))
        for ((ri, r) in rows.withIndex()) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            for ((ci, k) in r.withIndex()) {
                val b = TextView(ctx).apply {
                    gravity = Gravity.CENTER; includeFontPadding = false; tag = k
                    if (k == "clear") { typeface = Mdi.typeface; text = Mdi.glyph("mdi:close"); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f * sK) }
                    else { text = k; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f * sK); typeface = Theme.typeface(500) }
                    if (k.isEmpty()) visibility = View.INVISIBLE
                    setOnClickListener { padClick(k) }
                }
                if (k == "clear") clearKey = b else if (k.isNotEmpty()) keys += b
                row.addView(b, LinearLayout.LayoutParams(size, size).apply { if (ci > 0) marginStart = gap })
            }
            keypad.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; if (ri > 0) topMargin = gap })
        }
    }

    private fun padClick(k: String) {
        clearCodeError()
        setInput(if (k == "clear") "" else input + k)
        setCodeClearTimer()
    }

    private fun refreshKeys() {
        if (!::clearKey.isInitialized) return
        val required = Alarmo.codeRequired(p.state(id)?.attrs)
        val disabledFg = Theme.color("disabled-text-color", 0xFF6F6F6F.toInt())
        val round = ctx.dpf(28f * sK)
        for (b in keys) {
            b.isEnabled = required
            b.setTextColor(if (required) C.TEXT else disabledFg)
            b.background = AlarmoCard.pressable(ctx, HaUi.alpha(C.TEXT, 0.05f), round)
        }
        val clearOn = required && input.isNotEmpty()
        val red = Theme.color("red-color", 0xFFF44336.toInt())
        clearKey.isEnabled = clearOn
        clearKey.setTextColor(if (clearOn) red else disabledFg)
        clearKey.background = AlarmoCard.pressable(ctx, if (clearOn) HaUi.alpha(red, 0.10f) else HaUi.alpha(C.TEXT, 0.05f), round)
    }

    /**
     * alarmo-code-dialog: HA-Dialog „Code eingeben“. Zahlen: Feld (240) + Tasten 56 (Radius 28, Abstand 24),
     * letzte Reihe Löschen (rot) / 0 / Senden (grün); Text: Feld + Abbrechen / Senden. Schließt bei arm/disarm/trigger/
     * failed_to_arm/command_not_allowed, zeigt „Ungültig“ bei falschem oder fehlendem Code.
     */
    private inner class CodeDialog(private val action: String) {
        private val isText = codeFormat == "text"
        private val d = HaDialog(ctx, AlarmoCard.tr(ctx, "ha", "enter_code"))
        private val f = HaDialog.fieldOf(ctx, AlarmoCard.tr(ctx, "ha", "input_label"))
        private val err = StdUtil.text(ctx, 12f, AlarmoCard.red()).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        private val fbox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        private var code = ""
        private var setting = false
        private var error = false
        private var clear: TextView? = null
        private var result: String? = null
        private var sent = false
        private val timer = Runnable { setCode(""); clearError() }

        fun show() {
            d.content.setPadding(ctx.space(6), ctx.space(4), ctx.space(6), ctx.space(4))
            f.inputType = if (isText) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            if (android.os.Build.VERSION.SDK_INT >= 26) f.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            f.gravity = Gravity.CENTER
            f.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (setting) return
                    clearError(); code = s?.toString() ?: ""; setTimer(); refresh()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            f.setOnEditorActionListener { _, _, _ -> if (code.isNotEmpty()) submit(); true }
            fbox.addView(f, LinearLayout.LayoutParams(ctx.dpi(240), WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
            fbox.addView(err, LinearLayout.LayoutParams(ctx.dpi(240), WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ctx.dpi(4) })
            d.content.addView(fbox, LinearLayout.LayoutParams(MATCH, WRAP))
            if (isText) {
                d.footerAction(AlarmoCard.tr(ctx, "ha", "cancel"), false) { d.dismiss() }
                d.footerAction(AlarmoCard.tr(ctx, "ha", "submit"), true) { submit() }
            } else {
                val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(12), ctx.dpi(12), ctx.dpi(12), ctx.dpi(12)) }
                val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("clear", "0", "submit"))
                val base = C.BTN
                for ((ri, r) in rows.withIndex()) {
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                    for ((ci, k) in r.withIndex()) {
                        val b = TextView(ctx).apply {
                            gravity = Gravity.CENTER; includeFontPadding = false; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
                            when (k) {
                                "clear" -> { typeface = Mdi.typeface; text = Mdi.glyph("mdi:close"); clear = this }
                                "submit" -> { typeface = Mdi.typeface; text = Mdi.glyph("mdi:check")
                                    val g = Theme.color("green-color", 0xFF4CAF50.toInt()); setTextColor(g); background = AlarmoCard.pressable(ctx, HaUi.alpha(g, 0.2f), ctx.dpf(28f)) }
                                else -> { text = k; setTextColor(C.TEXT); background = AlarmoCard.pressable(ctx, base, ctx.dpf(28f)) }
                            }
                            setOnClickListener { press(k) }
                        }
                        row.addView(b, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)).apply { if (ci > 0) marginStart = ctx.dpi(24) })
                    }
                    grid.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; if (ri > 0) topMargin = ctx.dpi(24) })
                }
                d.content.addView(grid, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = ctx.dpi(12) })
                // Tasten statt Bildschirmtastatur (Wandpanel): Tastatur erst beim Tippen ins Feld
                d.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            }
            refresh()
            d.onDismiss = {
                fbox.removeCallbacks(timer)
                if (dialog === this) dialog = null
                if (result == "arm" || result == "disarm") { warning = false; skipDelay = false; force = false; render() }
                code = ""
            }
            d.show()
        }

        fun dismiss() = d.dismiss()

        /** Zustand der Entität hat sich geändert: nach gesendetem Code wie arm/disarm schließen. */
        fun stateChanged() {
            if (!sent) return
            result = if (action == "disarm") "disarm" else "arm"; d.dismiss()
        }

        fun onEvent(e: String) {
            when (e) {
                "disarm", "arm", "trigger", "failed_to_arm", "command_not_allowed" -> { result = e; d.dismiss() }
                "invalid_code_provided", "no_code_provided" -> showError()
            }
        }

        private fun press(k: String) {
            when (k) {
                "clear" -> setCode("")
                "submit" -> submit()
                else -> { clearError(); setTimer(); setCode(code + k) }
            }
        }

        private fun setCode(v: String) { code = v; setting = true; f.setText(v); setting = false; refresh() }

        private fun refresh() {
            val c = clear ?: return
            val red = Theme.color("red-color", 0xFFF44336.toInt())
            c.isEnabled = code.isNotEmpty()
            c.setTextColor(if (c.isEnabled) red else Theme.color("disabled-text-color", 0xFF6F6F6F.toInt()))
            c.background = AlarmoCard.pressable(ctx, if (c.isEnabled) HaUi.alpha(red, 0.2f) else C.BTN, ctx.dpf(28f))
        }

        private fun submit() {
            val c = code
            clearError()
            lastDialogCode = c
            sent = true
            send(action, c)
        }

        private fun showError() {
            error = true
            err.text = AlarmoCard.tr(ctx, "errors", "invalid_pin"); err.visibility = View.VISIBLE
            f.setTextColor(AlarmoCard.red())
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 400
                addUpdateListener { val t = it.animatedValue as Float; fbox.translationX = (Math.sin(t * Math.PI * 4) * ctx.dpf(10f)).toFloat() }
                start()
            }
        }

        private fun clearError() {
            if (!error) return
            error = false; err.visibility = View.GONE; f.setTextColor(C.TEXT)
            setCode(""); fbox.removeCallbacks(timer)
        }

        private fun setTimer() { fbox.removeCallbacks(timer); fbox.postDelayed(timer, Alarmo.CODE_CLEAR_MS) }
    }

    /** Kind auf 90 % der Breite, mittig (div.messagebox width: 90 %). */
    private class Pct90(ctx: Context) : android.view.ViewGroup(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            val total = MeasureSpec.getSize(w); val cw = (total * 0.9f).toInt()
            var ch = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i); if (c.visibility == GONE) continue
                c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                ch = Math.max(ch, c.measuredHeight)
            }
            setMeasuredDimension(total, if (childCount == 0) 0 else ch + paddingTop + paddingBottom)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (i in 0 until childCount) {
                val c = getChildAt(i); val off = (width - c.measuredWidth) / 2
                c.layout(off, paddingTop, off + c.measuredWidth, paddingTop + c.measuredHeight)
            }
        }
    }

    /** Ring des Zustands (SVG r 45 von 100, Strich 4): Spur, darüber der Rest ab oben im Uhrzeigersinn. */
    private class Ring(ctx: Context) : View(ctx) {
        var track = Color.GRAY
        var color = Color.WHITE
        private var frac = 1f
        private var anim: ValueAnimator? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val rect = RectF()

        fun setFraction(f: Float, animate: Boolean) {
            anim?.cancel()
            if (!animate || !isAttachedToWindow) { frac = f; invalidate(); return }
            anim = ValueAnimator.ofFloat(frac, f).apply {
                duration = 1000; interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { frac = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        override fun onDraw(c: Canvas) {
            val s = Math.min(width, height).toFloat()
            val sw = s * 0.04f; val r = s * 0.45f
            paint.strokeWidth = sw
            rect.set(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
            paint.color = track; c.drawArc(rect, 0f, 360f, false, paint)
            paint.color = color
            if (frac > 0f) c.drawArc(rect, -90f, 360f * frac, false, paint)
        }
    }
}
