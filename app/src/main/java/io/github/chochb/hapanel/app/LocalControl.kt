package io.github.chochb.hapanel

import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lokale Steuerung (ab 3.4.12a1): eigene Vollbild-Ansicht für alles, was ohne Home Assistant auf dem Display läuft –
 * Thermostat (wenn in HA eingeschaltet), Relais (schaltbar, nicht ausgeblendet; das Relais des Thermostats nur als
 * Anzeige) und lokale Timer. Keine Einstellung: das Zahnrad oben und „Zeitplan“ folgen der Einstellungssperre (#56),
 * Bedienen geht immer. Erreichbar über die oberste Zeile der Einstellungen, die Gestenaktion „local“, den
 * Navigationspfad __local und von selbst ohne HA (Einstellung „Bei HA-Ausfall“ der Integration, ab 3.4.12b1 unabhängig vom Thermostat).
 */
internal object LocalUi {
    var dialog: HaDialog? = null
    /** von selbst geöffnet (HA-Ausfall): schließt wieder, wenn HA zurück ist */
    var auto = false
    var panel: Panel? = null
}

/** Gibt es außer dem Timer etwas zu zeigen (für den HA-Ausfall)? */
internal fun localHasControls(): Boolean = LocalThermostat.enabled || LocalRelays.shown().isNotEmpty()

internal fun MainActivity.closeLocal() { LocalUi.dialog?.dismiss() }

internal fun MainActivity.showLocal(why: String, auto: Boolean = false) {
    LocalUi.dialog?.let { LocalUi.auto = LocalUi.auto && auto; return }
    AppLog.add("Lokale Steuerung geöffnet ($why)")
    LocalUi.auto = auto
    val ctx = this
    val d = HaDialog(this, I18n.s(R.string.local_title), null, full = true)
    d.navigation(true) { d.dismiss() }
    d.headerIcon("mdi:cog-outline") { d.dismiss(); openSettingsPage("Lokale Steuerung") }
    val refreshers = ArrayList<() -> Unit>()

    val wDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
    val wide = wDp >= 840
    val thermo = LocalThermostat.enabled

    fun card(title: String, icon: String, color: Int = StateColor.ICON): Pair<LinearLayout, LinearLayout> {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(space(4), space(3), space(4), 0) }
        head.addView(IconView(ctx, 24, false).apply { set(icon, color, false) }, LinearLayout.LayoutParams(dpi(24), dpi(24)))
        head.addView(TextView(ctx).apply { text = title; haFont("l", 16f, "medium"); setTextColor(C.TEXT) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpi(12) })
        root.addView(head)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(space(4), space(2), space(4), space(4)) }
        root.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        return root to box
    }
    fun textButton(t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; haFont("m", 14f, "medium"); setTextColor(C.PRIMARY); gravity = Gravity.CENTER
        minHeight = dpi(40); minWidth = dpi(56); setPadding(dpi(12), 0, dpi(12), 0)
        background = HaUi.pressable(ctx, C.PRIMARY, 0.12f); isClickable = true; setOnClickListener { onClick() }
    }

    // --- Thermostat: Karte der lokalen Entität (wie die Ansicht „Thermostat“), darunter Messwert und Zeitplan ---
    var thermoCard: View? = null
    if (thermo) {
        val (root, box) = card(I18n.s(R.string.settings_thermostat), "mdi:thermostat")
        val p = Panel(this).apply { userId = panel.userId }
        LocalUi.panel = p
        val cfg = JSONObject().put("type", "thermostat").put("entity", LocalThermostat.LOCAL_ID)
            .put("features", JSONArray()
                .put(JSONObject().put("type", "climate-hvac-modes").put("hvac_modes", JSONArray(listOf("heat", "off"))))
                .put(JSONObject().put("type", "climate-preset-modes").put("style", "icons").put("preset_modes", JSONArray(LocalThermostat.MODES))))
        box.addView(ThermostatCard(p, cfg, bare = true), LinearLayout.LayoutParams(MATCH, WRAP))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val info = TextView(ctx).apply { haFont("m", 14f); setTextColor(C.DIM); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        row.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(textButton(I18n.s(R.string.settings_schedule)) {
            // Zeitplan = Einstellung: folgt der Sperre (#56)
            if (SettingsLock.open(connected)) showScheduleEditor()
            else if (SettingsLock.pinNeeded(connected)) askSettingsPin { showScheduleEditor() }
            else notify(I18n.s(R.string.settings_unavailable), 3000, error = false)
        })
        box.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(8) })
        refreshers += {
            val a = when (LocalThermostat.action()) { "heating" -> I18n.s(R.string.settings_heating_active); "idle" -> I18n.s(R.string.settings_target_reached); else -> I18n.s(R.string.settings_heating_off) }
            val now = LocalThermostat.current()?.let { "%.1f °C".format(it.value) } ?: "–"
            info.text = "$now · $a"
        }
        thermoCard = root
    }

    // --- Relais: je Relais eine Zeile zum Schalten; das Relais des Thermostats nur als Anzeige ---
    var relayCard: View? = null
    val relays = LocalRelays.shown()
    if (relays.isNotEmpty()) {
        val (root, box) = card(I18n.s(R.string.local_relays), "mdi:electric-switch")
        for (i in relays) {
            val owned = LocalThermostat.ownsRelay(i)
            val l = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dpi(56) }
            val ic = IconView(ctx, 40, false).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26f); gravity = Gravity.CENTER }
            l.addView(ic, LinearLayout.LayoutParams(dpi(40), dpi(40)))
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            val name = TextView(ctx).apply { haFont("m", 15f, "medium"); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            val sub = TextView(ctx).apply { haFont("s", 13f); setTextColor(C.DIM); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            texts.addView(name); texts.addView(sub)
            l.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(12) })
            if (owned) {
                name.text = I18n.s(R.string.local_heating)
                sub.text = I18n.s(R.string.local_thermo_owned, i + 1)
                refreshers += { ic.set("mdi:fire", if (LocalThermostat.action() == "heating") (Theme.parse("var(--state-climate-heat-color, #ff8100)") ?: 0xFFFF8100.toInt()) else C.DIM, false) }
            } else {
                name.text = LocalRelays.name(i)
                val sw = RowSwitch(ctx) {}
                sw.setOnClickListener {
                    val want = Hardware.relay(i) != true
                    if (!Hardware.setRelay(i, want)) notify(I18n.s(R.string.settings_unavailable), 3000)
                    refreshers.forEach { it() }
                }
                l.addView(sw, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(8) })
                l.isClickable = true; l.background = HaUi.pressable(ctx, C.TEXT, 0f); l.setOnClickListener { sw.performClick() }
                refreshers += {
                    val on = Hardware.relay(i) == true
                    sw.checked = on
                    val state = I18n.s(if (on) R.string.local_on else R.string.local_off)
                    val nr = I18n.s(R.string.local_relay_n, i + 1)
                    sub.text = if (name.text.toString() == nr) state else "$nr · $state"
                    ic.set(LocalRelays.icon(i, on), if (on) (Theme.parse("var(--state-switch-on-color, var(--amber-color, #ffc107))") ?: 0xFFFFC107.toInt()) else C.DIM, false)
                }
            }
            box.addView(l, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        relayCard = root
    }

    // --- Timer: laufende lokale Timer (+1 min, Stopp), darunter Schnellstart ---
    val (timerCard, tBox) = card(I18n.s(R.string.local_timer), "mdi:timer-outline", (Theme.parse("var(--amber-color, #ffc107)") ?: 0xFFFFC107.toInt()))
    val runList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    tBox.addView(runList, LinearLayout.LayoutParams(MATCH, WRAP))
    val chips = ChipFlow(ctx, dpi(8))
    for (m in listOf(1, 3, 5, 10, 15, 30)) chips.addView(textButton("$m min") { VoiceTimers.startLocal(m * 60); refreshers.forEach { it() } })
    chips.addView(textButton(I18n.s(R.string.local_custom)) { VoiceTimers.pickLocalOnly() })
    tBox.addView(chips, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(8) })
    if (!thermo && relays.isEmpty() && LocalRelays.switchable().isEmpty())
        tBox.addView(TextView(ctx).apply { text = I18n.s(R.string.local_no_relays); haFont("s", 13f); setTextColor(C.DIM) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(12) })
    var runSig = ""
    val runTexts = HashMap<String, TextView>()
    refreshers += {
        val list = VoiceTimers.locals()
        val sig = list.joinToString("|") { it.id + it.active }
        if (sig != runSig) {
            runSig = sig; runList.removeAllViews(); runTexts.clear()
            for (t in list) {
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dpi(52) }
                r.addView(IconView(ctx, 24, false).apply { set(if (t.active) "mdi:timer-sand" else "mdi:timer-pause-outline", C.TEXT, false) }, LinearLayout.LayoutParams(dpi(24), dpi(24)))
                r.addView(TextView(ctx).apply { text = t.name; haFont("m", 15f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(12) })
                val left = TextView(ctx).apply { haFont("xl", 22f, "medium"); setTextColor(C.TEXT); fontFeatureSettings = "tnum" }
                runTexts[t.id] = left
                r.addView(left, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(8) })
                r.addView(textButton("+1 min") { VoiceTimers.localAction(t.id, VoiceTimers.ACT_ADD, 60); refreshers.forEach { it() } },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(8) })
                r.addView(textButton(I18n.s(R.string.local_stop)) { VoiceTimers.localAction(t.id, VoiceTimers.ACT_CANCEL, null); refreshers.forEach { it() } },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(8) })
                runList.addView(r, LinearLayout.LayoutParams(MATCH, WRAP))
            }
        }
        for (t in list) runTexts[t.id]?.text = VoiceTimers.timeText(t.left)
    }

    // --- Anordnung: breit Thermostat links, Relais + Timer rechts; sonst untereinander (max. 560 dp) ---
    val gap = dpi(16)
    d.content.setPadding(gap, gap, gap, gap)
    fun stack(vararg v: View?): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        for (x in v.filterNotNull()) addView(x, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (childCount > 0) topMargin = gap })
    }
    if (wide && thermoCard != null) {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
        row.addView(stack(thermoCard), LinearLayout.LayoutParams(0, WRAP, 1.15f))
        row.addView(stack(relayCard, timerCard), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = gap })
        d.content.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
    } else {
        val w = minOf(dpi(560), resources.displayMetrics.widthPixels - 2 * gap)
        d.content.gravity = Gravity.CENTER_HORIZONTAL
        d.content.addView(stack(thermoCard, relayCard, timerCard), LinearLayout.LayoutParams(w, WRAP))
    }

    // Verbindungszustand als Untertitel; Werte jede Sekunde (Timer, Relais von außen)
    val sub = TextView(ctx).apply { haFont("m", 14f); setTextColor((Theme.parse("var(--error-color, #db4437)") ?: 0xFFDB4437.toInt())); setPadding(gap, dpi(8), gap, 0) }
    d.content.addView(sub, 0, LinearLayout.LayoutParams(MATCH, WRAP))
    refreshers += { sub.text = I18n.s(R.string.local_offline); sub.visibility = if (connected || !configured) View.GONE else View.VISIBLE }
    val tick = object : Runnable { override fun run() { refreshers.forEach { it() }; handler.postDelayed(this, 1000) } }
    val thermoL: () -> Unit = { handler.post { refreshers.forEach { it() } } }
    LocalThermostat.addListener(thermoL)
    d.onDismiss = {
        handler.removeCallbacks(tick); LocalThermostat.removeListener(thermoL)
        LocalUi.panel?.clear(); LocalUi.panel = null; LocalUi.dialog = null; LocalUi.auto = false
    }
    LocalUi.dialog = d
    refreshers.forEach { it() }
    handler.post(tick)
    d.show()
}

/** Einfache umbrechende Zeile (Schnellstart-Knöpfe). */
private class ChipFlow(ctx: android.content.Context, private val gapPx: Int) : android.view.ViewGroup(ctx) {
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec)
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += rowH + gapPx; rowH = 0 }
            x += c.measuredWidth + gapPx; rowH = maxOf(rowH, c.measuredHeight)
        }
        setMeasuredDimension(maxW, y + rowH)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += rowH + gapPx; rowH = 0 }
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + gapPx; rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}
