package io.github.chochb.hapanel

import android.content.Context
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/**
 * Einstellungsseite (ab 1.72): feste Seite links der ersten Ansicht, im Aussehen einer Abschnittsansicht mit
 * Entitäten-Karten und im eingestellten Theme. Läuft ganz lokal, also auch ohne Home Assistant oder vor der Einrichtung.
 * Änderungen wirken sofort und gehen an die Integration (ab 0.40.0 „hapanel/device/settings“), damit die Entitäten
 * denselben Stand zeigen; ohne Verbindung bleiben sie vorgemerkt (Prefs „settings_pending“) und gelten bei der
 * nächsten Anmeldung vor den gespeicherten Werten der Integration.
 */
internal const val SETTINGS_INDEX = -1

/** Werte der sichtbaren Einstellungsseite neu anzeigen (Bildschirm, Verbindung). */
internal object SettingsUi {
    var refresh: (() -> Unit)? = null
    /** Zurück-Taste: offene Unterseite schließen (true = erledigt). */
    var back: (() -> Boolean)? = null
    fun update() { refresh?.invoke() }
}

// Zoom (ab 1.91, HP-087, wie Integration 0.44.0): Faktor der Systemdichte in 5-%-Stufen, 100 % = System;
// nur bedienbar: CSS-Breite 240 px (ab 1.92) bis Pixelbreite
internal fun zoomPercents(px: Int, sys: Int): List<Int> = (50..200 step 5).filter { p ->
    val dpi = Math.round(sys * p / 100f)
    p == 100 || (dpi in 80..640 && Math.round(px * 160f / dpi) in 240..px)
}

internal fun zoomPercent(density: Int, sys: Int): Int? =
    if (density <= 0 || sys <= 0 || density == sys) null else Math.round(density * 100f / sys)

internal fun MainActivity.buildSettingsPage(): LinearLayout {
    val ctx: Context = this
    val refreshers = ArrayList<() -> Unit>()
    val page = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
    // Breite wie buildPageInner (hui-sections-view): Spalten 320..500 dp, Abstand 8 bzw. 32
    val wDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
    val colGap = (if (wDp <= 600) Theme.px("ha-view-sections-narrow-column-gap") ?: 8f else Theme.px("ha-view-sections-column-gap") ?: 32f).toInt()
    val colMin = (Theme.px("ha-view-sections-column-min-width") ?: 320f).toInt().coerceAtLeast(1)
    val colMax = (Theme.px("ha-view-sections-column-max-width") ?: 500f).toInt().coerceAtLeast(colMin)
    val rowGap = (Theme.px("ha-view-sections-row-gap") ?: 24f).toInt()
    val cols = ((wDp + colGap) / (colMin + colGap)).coerceIn(1, 4)
    val contentW = minOf(wDp - 2 * colGap, cols * colMax + (cols - 1) * colGap)
    val side = ((wDp - contentW) / 2).coerceAtLeast(colGap)
    val col = ShadowHost(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(side), 0, dpi(side), dpi(rowGap)) }

    // --- Bausteine wie hui-entities-card ---
    fun card(title: String, icon: String): Pair<LinearLayout, LinearLayout> {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = cardBg(ctx) }
        val h = cardHeader(ctx, title)
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // Symbol mittig zur Titelzeile (Kopf hat oben space-5, unten space-6) und bündig mit den Zeilensymbolen darunter
        head.addView(IconView(ctx, 24, false).apply { set(icon, StateColor.ICON, false) },
            LinearLayout.LayoutParams(dpi(24), dpi(24)).apply { leftMargin = space(4) + dpi(8); bottomMargin = space(6) - space(5) })
        head.addView(h, LinearLayout.LayoutParams(0, WRAP, 1f)); h.setPadding(dpi(8), h.paddingTop, h.paddingRight, h.paddingBottom)
        root.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(space(4), 0, space(4), space(4)) }
        root.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = -space(2) })
        return root to box
    }
    fun LinearLayout.addRow(v: View) = addView(v, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (childCount > 0) topMargin = dpi(8) })
    fun line(icon: String, name: String): Pair<LinearLayout, TextView> {
        val l = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dpi(40) }
        l.addView(IconView(ctx, 40, false).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); gravity = Gravity.CENTER; set(icon, StateColor.ICON, false) },
            LinearLayout.LayoutParams(dpi(40), dpi(40)))
        val n = TextView(ctx).apply { text = name; haFont("m", 14f); setTextColor(C.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        l.addView(n, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(16) })
        return l to n
    }
    fun switchRow(box: LinearLayout, icon: String, name: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val (l, _) = line(icon, name)
        val sw = RowSwitch(ctx) {}
        sw.setOnClickListener { val v = !get(); sw.checked = v; set(v) }
        l.addView(sw, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(8) })
        l.setOnClickListener { sw.performClick() }
        refreshers += { sw.checked = get() }
        box.addRow(l)
    }
    fun sliderRow(box: LinearLayout, icon: String, name: String, min: Double, max: Double, step: Double,
                  get: () -> Double, text: (Double) -> String, set: (Double) -> Unit) {
        val (l, _) = line(icon, name)
        val value = TextView(ctx).apply { haFont("m", 14f); setTextColor(C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL; maxLines = 1 }
        val slider = RowSlider(ctx) { v -> value.text = text(v); set(v) }
        slider.range(min, max, step)
        l.addView(slider, LinearLayout.LayoutParams(dpi(140), dpi(40)))
        l.addView(value, LinearLayout.LayoutParams(dpi(56), WRAP).apply { marginStart = dpi(8) })
        refreshers += { val v = get(); slider.set(v); value.text = text(v) }
        box.addRow(l)
    }
    fun selectRow(box: LinearLayout, icon: String, name: String, options: () -> List<String>, labelOf: (String) -> String,
                  get: () -> String, set: (String) -> Unit) {
        val l = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        l.addView(IconView(ctx, 40, false).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); gravity = Gravity.CENTER; set(icon, StateColor.ICON, false) },
            LinearLayout.LayoutParams(dpi(40), dpi(40)))
        val sel = RowSelect(ctx)
        l.addView(sel, LinearLayout.LayoutParams(0, dpi(56), 1f).apply { marginStart = dpi(16) })
        refreshers += { sel.set(name, get(), options(), labelOf) { o -> set(o); refreshers.forEach { it() } } }
        box.addRow(l)
    }
    fun infoRow(box: LinearLayout, icon: String, name: String, get: () -> String, onClick: (() -> Unit)? = null) {
        val (l, _) = line(icon, name)
        val value = TextView(ctx).apply {
            haFont("m", 14f); setTextColor(if (onClick != null) C.PRIMARY else C.TEXT); gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        l.addView(value, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(8) })
        if (onClick != null) { l.isClickable = true; l.background = HaUi.pressable(ctx, C.TEXT, 0f); l.setOnClickListener { onClick() } }
        refreshers += { value.text = get() }
        box.addRow(l)
    }
    fun actionRow(box: LinearLayout, icon: String, name: String, action: String, onClick: () -> Unit) {
        val (l, _) = line(icon, name)
        val b = TextView(ctx).apply {
            text = action; haFont("m", 14f); setTextColor(C.PRIMARY)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); gravity = Gravity.CENTER
            minHeight = dpi(36); minWidth = dpi(64); setPadding(dpi(8), 0, dpi(8), 0)
            background = HaUi.pressable(ctx, C.PRIMARY, 0f); isClickable = true
            setOnClickListener { onClick() }
        }
        l.addView(b, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dpi(8) })
        box.addRow(l)
    }
    fun pct(v: Double) = "${Math.round(v / 255.0 * 100)} %"

    // --- Unterseiten (ab 2.20): Vollbild über der Hauptseite mit Zurück-Pfeil wie HA; Zurück-Taste schließt sie ---
    val holder = FrameLayout(ctx)
    var sub: View? = null
    fun closeSub(): Boolean {
        val s = sub ?: return false
        holder.removeView(s); sub = null; scroll.visibility = View.VISIBLE
        return true
    }
    fun subPage(title: String, vararg cards: View): () -> Unit {
        val v = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi((side - 12).coerceAtLeast(4)), dpi(4), 0, 0) }
        bar.addView(IconView(ctx, 48, false).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); gravity = Gravity.CENTER; set("mdi:arrow-left", C.TEXT, false)
            background = HaUi.pressable(ctx, C.TEXT, 0f); isClickable = true; contentDescription = I18n.s(R.string.settings_back); setOnClickListener { closeSub() }
        }, LinearLayout.LayoutParams(dpi(48), dpi(48)))
        bar.addView(TextView(ctx).apply { text = title; haFont("m", 20f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(12) })
        v.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        val sc = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val c = ShadowHost(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dpi(side), 0, dpi(side), dpi(rowGap)) }
        val w = minOf(colMax, wDp - 2 * side)
        for (card in cards) c.addView(card, LinearLayout.LayoutParams(dpi(w), WRAP).apply { topMargin = dpi(if (c.childCount == 0) 8 else rowGap) })
        sc.addView(c)
        v.addView(sc, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return {
            closeSub()
            sub = v; sc.scrollTo(0, 0)
            holder.addView(v, FrameLayout.LayoutParams(MATCH, MATCH)); scroll.visibility = View.GONE
            refreshers.forEach { it() }
        }
    }
    // Zeile, die eine Unterseite öffnet: Wert rechts (optional) und Pfeil
    fun navRow(box: LinearLayout, icon: String, name: String, get: (() -> String)?, open: () -> Unit) {
        val (l, _) = line(icon, name)
        if (get != null) {
            val value = TextView(ctx).apply { haFont("m", 14f); setTextColor(C.DIM); gravity = Gravity.END or Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }
            l.addView(value, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dpi(8) })
            refreshers += { value.text = get() }
        }
        l.addView(IconView(ctx, 24, false).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); gravity = Gravity.CENTER; set("mdi:chevron-right", C.DIM, false) },
            LinearLayout.LayoutParams(dpi(24), dpi(24)).apply { marginStart = dpi(8) })
        l.isClickable = true; l.background = HaUi.pressable(ctx, C.TEXT, 0f); l.setOnClickListener { open() }
        box.addRow(l)
    }

    // ab 3.4.12a1: gegliedert wie die Konfigseite der Integration (Anzeige / Funktionen / Gerät), je Bereich flache Karten
    // mit denselben Namen; Thermostat und „Timer starten“ sind in die Lokale Steuerung gewandert (LocalControl.kt)

    // --- Bildschirm: Ohne Berührung / Aufwecken und wach halten / Helligkeit ---
    val (timingCard, sBox) = card(I18n.s(R.string.settings_card_timing), "mdi:timer-outline")
    switchRow(sBox, "mdi:timer-off-outline", I18n.s(R.string.settings_auto_off), { Screen.enabled }) { localScreen("enabled", it) }
    fun delayText(v: Double) = if (v >= 60) "${(v / 60).toInt()}:${"%02d".format((v % 60).toInt())} min" else "${v.toInt()} s"
    sliderRow(sBox, "mdi:timer-outline", I18n.s(R.string.settings_off_delay), 5.0, 600.0, 5.0, { Screen.delay.toDouble() }, ::delayText) { localScreen("delay", it.toInt()) }
    actionRow(sBox, "mdi:power-sleep", I18n.s(R.string.settings_screen_off), I18n.s(R.string.settings_off)) { Screen.setOn(false, I18n.s(R.string.settings_settings)) }
    val (wakeCard, wBox) = card(I18n.s(R.string.settings_card_wake), "mdi:gesture-tap")
    switchRow(wBox, "mdi:gesture-tap", I18n.s(R.string.settings_touch_wake), { Screen.wakeTouch }) { localScreen("wake_touch", it) }
    // ab 2.27 (HP-098): Auswahl statt Schalter
    selectRow(wBox, "mdi:motion-sensor", I18n.s(R.string.settings_proximity), { Screen.TARGETS }, { Notifications.targetLabel(it) },
        { Screen.proximityTarget }) { localScreen("proximity_target", it) }
    val (lightCard, hBox) = card(I18n.s(R.string.settings_card_light), "mdi:brightness-6")
    switchRow(hBox, "mdi:brightness-auto", I18n.s(R.string.settings_auto_brightness), { Screen.autoBrightness }) { localScreen("auto_brightness", it) }
    sliderRow(hBox, "mdi:brightness-6", I18n.s(R.string.settings_brightness), 1.0, 255.0, 1.0, { Screen.brightness.toDouble() }, ::pct) { v ->
        // Helligkeit von Hand schaltet die Automatik aus (wie Licht „Bildschirm“ der Integration)
        localSettings(JSONObject().put("screen", JSONObject().put("brightness", v.toInt()).put("auto_brightness", false).put("on", true)))
    }
    sliderRow(hBox, "mdi:brightness-4", I18n.s(R.string.settings_min_brightness), 1.0, 255.0, 1.0, { Screen.minBrightness.toDouble() }, ::pct) { localScreen("min_brightness", it.toInt()) }

    // --- Dashboard und Aussehen: Aussehen / Bedienung ---
    val (lookCard, lBox) = card(I18n.s(R.string.settings_card_look), "mdi:palette-outline")
    selectRow(lBox, "mdi:theme-light-dark", I18n.s(R.string.settings_mode), { listOf("auto", "light", "dark") },
        { when (it) { "light" -> I18n.s(R.string.settings_light); "dark" -> I18n.s(R.string.settings_dark); else -> I18n.s(R.string.settings_automatic) } },
        { prefs.getString("mode", null) ?: "auto" }) { localSettings(JSONObject().put("mode", it)) }
    selectRow(lBox, "mdi:palette", I18n.s(R.string.settings_theme), { listOf("") + Theme.names() }, { it.ifEmpty { I18n.s(R.string.settings_profile) } },
        { prefs.getString("profile_theme", null).orEmpty() }) { localSettings(JSONObject().put("theme", it)) }
    switchRow(lBox, "mdi:weather-night", I18n.s(R.string.settings_night), { prefs.getBoolean("night", false) }) { localSettings(JSONObject().put("night", it)) }
    val px = resources.displayMetrics.widthPixels
    val sysDpi = android.content.res.Resources.getSystem().displayMetrics.densityDpi
    selectRow(lBox, "mdi:magnify-plus-outline", I18n.s(R.string.settings_zoom),
        { val cur = zoomPercent(Screen.density, sysDpi)
          (zoomPercents(px, sysDpi) + listOfNotNull(cur)).distinct().sorted().map { if (it == 100) "system" else "$it %" } },
        { if (it == "system") I18n.s(R.string.settings_system_zoom) else it },
        { zoomPercent(Screen.density, sysDpi)?.let { "$it %" } ?: "system" }) { o ->
        val d = if (o == "system") 0 else Math.round(sysDpi * (o.substringBefore(' ').toIntOrNull() ?: return@selectRow) / 100f)
        localScreen("density", d)
    }
    switchRow(lBox, "mdi:page-layout-header", I18n.s(R.string.settings_header), { prefs.getBoolean("header", true) }) { localSettings(JSONObject().put("header", it)) }
    val (touchCard, oBox) = card(I18n.s(R.string.settings_card_touch), "mdi:gesture-tap-button")
    // ab 2.54b10: Tippton statt Haptik (kein Vibrationsmotor)
    switchRow(oBox, "mdi:volume-high", I18n.s(R.string.settings_touch_sound), { Screen.touchSound }) { localScreen("touch_sound", it) }
    // ab 3.0b3: Lautstärke des Tipptons (Test-Klick beim Loslassen)
    sliderRow(oBox, "mdi:volume-medium", I18n.s(R.string.settings_touch_volume), 5.0, 100.0, 5.0, { Screen.touchVolume.toDouble() }, { "${it.toInt()} %" }) { localScreen("touch_volume", it.toInt()); TouchSound.test(ctx) }
    // ab 3.4.6b3 (HP-157): größere Tippfläche um kleine Elemente
    selectRow(oBox, "mdi:gesture-tap-button", I18n.s(R.string.settings_tap_assist), { TapAssist.LEVELS },
        { when (it) { "off" -> I18n.s(R.string.settings_tap_assist_off); "large" -> I18n.s(R.string.settings_tap_assist_large); else -> I18n.s(R.string.settings_tap_assist_normal) } },
        { Screen.tapAssist }) { localScreen("tap_assist", it) }
    // ab 3.2b6 (Int#40): card_mod-Animationen und animierte Bilder
    switchRow(oBox, "mdi:animation-play", I18n.s(R.string.settings_animations), { Screen.animations }) { localScreen("animations", it) }
    // ab 3.3.6b6 (HP-150): runder Zurück-Knopf auf Unterseiten ohne Kopfzeile
    switchRow(oBox, "mdi:arrow-left-circle-outline", I18n.s(R.string.settings_sub_back), { Screen.subBack }) { localScreen("sub_back", it) }

    // --- Bildschirmschoner: Einstellungen in HA, am Display nur „jetzt zeigen“ ---
    val (saverCard, vBox) = card(I18n.s(R.string.settings_action_saver), "mdi:image-filter-hdr")
    actionRow(vBox, "mdi:image-filter-hdr", I18n.s(R.string.settings_saver_now), I18n.s(R.string.settings_show)) { Screen.showSaver(I18n.s(R.string.settings_settings)) }

    // --- Benutzer und Modi (ab 3.1b9 Modus, ab 3.4.9a2 Benutzer): Tippen öffnet die Schnellwahl ---
    val (modeCard, dBox) = card(I18n.s(R.string.settings_area_modes), "mdi:account-switch-outline")
    // vorübergehend: „bis HH:MM“ als zweite Zeile der Beschriftung (Wert bleibt kurz, kein Abschneiden)
    if (OpMode.known) infoRow(dBox, OpMode.icon, I18n.s(R.string.mode_title) + (OpMode.untilClock()?.let { "\n" + I18n.s(R.string.mode_temporary, it) } ?: ""), { OpMode.name }) { pickOpMode() }
    if (OpMode.persons.isNotEmpty()) infoRow(dBox, "mdi:account-outline", I18n.s(R.string.person_title), { OpMode.person?.name ?: "–" }) { pickPerson() }

    // --- Mitteilungen (ab 1.76, HP-074): offene aus notify.hapanel_<display>, wegwischen = löschen ---
    val (msgCard, mBox) = card(I18n.s(R.string.settings_notifications), "mdi:message-badge-outline")
    val mList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    mBox.addRow(mList)
    var mShown = ""
    refreshers += {
        val sig = Notifications.items.joinToString("|") { it.optString("tag") + it.optLong("created") + it.optString("message") }
        if (sig != mShown) {
            mShown = sig
            mList.removeAllViews()
            if (Notifications.items.isEmpty()) {
                val (l, _) = line("mdi:check-circle-outline", I18n.s(R.string.settings_no_notifications))
                mList.addView(l)
            }
            for (n in Notifications.items.asReversed()) {
                val d = n.optJSONObject("data") ?: JSONObject()
                val ic = d.optString("notification_icon").ifEmpty { if (Notifications.isLive(n)) "mdi:progress-clock" else "mdi:bell-outline" }
                val (l, name) = line(ic, n.optString("title").ifEmpty { n.optString("message") })
                if (n.optString("title").isNotEmpty()) name.text = n.optString("title") + "\n" + n.optString("message")
                val x = IconView(ctx, 40, false).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f); set("mdi:close", C.DIM, false)
                    background = HaUi.pressable(ctx, C.TEXT, 0f); isClickable = true
                    val tag = n.optString("tag"); setOnClickListener { Notifications.dismiss(tag) }
                }
                l.addView(x, LinearLayout.LayoutParams(dpi(40), dpi(40)).apply { marginStart = dpi(8) })
                mList.addView(l, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (mList.childCount > 0) topMargin = dpi(8) })
            }
        }
    }
    actionRow(mBox, "mdi:notification-clear-all", I18n.s(R.string.settings_all_notifications), I18n.s(R.string.settings_delete)) { Notifications.dismissAll() }
    // ab 1.81: Stummschaltung (Halten an einer Mitteilung); Tippen hebt sie auf
    infoRow(mBox, "mdi:bell-off-outline", I18n.s(R.string.settings_muted), { Notifications.muteText() }) { Notifications.unmuteAll(); SettingsUi.update() }
    // ab 2.20: Feineinstellungen auf der Unterseite „Mitteilungen“
    val (msgSetCard, mBox2) = card(I18n.s(R.string.settings_appearance_sound), "mdi:message-cog-outline")
    // ab 1.87: Ton bei Mitteilungen (je Mitteilung übersteuerbar mit data.sound)
    selectRow(mBox2, "mdi:volume-high", I18n.s(R.string.settings_sound), { Notifications.SOUNDS }, { Notifications.soundLabel(it) },
        { Notifications.soundSetting() }) { Notifications.setSound(it) }
    actionRow(mBox2, "mdi:play-circle-outline", I18n.s(R.string.settings_test_sound), I18n.s(R.string.settings_play)) { Notifications.playSound() }
    // ab 1.78: Leuchtbalken für eingeklappte Live-Aktivitäten
    selectRow(mBox2, "mdi:led-strip-variant", I18n.s(R.string.settings_live_bar), { Notifications.GLOW_STYLES }, { Notifications.glowLabel(it) },
        { Notifications.glowStyle() }) { Notifications.setGlowStyle(it) }
    // ab 2.27b7 (HP-079): Dynamic Badges in der Badge-Leiste der Ansicht
    switchRow(mBox2, "mdi:shape-rounded-rectangle", I18n.s(R.string.settings_dynamic_badges), { Notifications.dynEnabled() }) { Notifications.setDynEnabled(it) }
    switchRow(mBox2, "mdi:view-sequential-outline", I18n.s(R.string.settings_show_badge_row), { Notifications.dynRow() }) { Notifications.setDynRow(it) }
    selectRow(mBox2, "mdi:format-horizontal-align-center", I18n.s(R.string.settings_badge_position), { Notifications.DYN_POS }, { Notifications.dynPosLabel(it) },
        { Notifications.dynPos() }) { Notifications.setDynPos(it) }
    // ab 1.80: Lage und Wischrichtung der Mitteilungen
    selectRow(mBox2, "mdi:dock-top", I18n.s(R.string.settings_position), { Notifications.POSITIONS }, { Notifications.posLabel(it) },
        { Notifications.position() }) { Notifications.setPosition(it) }
    sliderRow(mBox2, "mdi:arrow-expand-vertical", I18n.s(R.string.settings_edge_offset), 0.0, 400.0, 8.0, { Notifications.offsetDp().toDouble() },
        { "${it.toInt()} dp" }) { Notifications.setOffsetDp(it.toInt()) }
    selectRow(mBox2, "mdi:gesture-swipe-vertical", I18n.s(R.string.settings_dismiss_direction), { Notifications.SWIPES }, { Notifications.swipeLabel(it) },
        { Notifications.swipeSetting() }) { Notifications.setSwipe(it) }
    selectRow(mBox2, "mdi:gesture-swipe-horizontal", I18n.s(R.string.settings_side_dismiss), { Notifications.SIDES }, { Notifications.sideLabel(it) },
        { Notifications.sideSetting() }) { Notifications.setSide(it) }
    // ab 1.93 (HP-077): Wecken und Anzeigedauer
    // ab 2.28: Ziel statt immer/wichtige/nie; wichtige Mitteilungen wecken immer ins Dashboard
    selectRow(mBox2, "mdi:monitor-eye", I18n.s(R.string.settings_on_notification), { Screen.TARGETS }, { Notifications.targetLabel(it) },
        { Screen.notifTarget }) { localScreen("notif_target", it) }
    sliderRow(mBox2, "mdi:timer-outline", I18n.s(R.string.settings_banner_duration), 2.0, 60.0, 1.0, { Notifications.bannerSeconds().toDouble() },
        { "${it.toInt()} s" }) { Notifications.setBannerSeconds(it.toInt()) }


    // --- Update (ab 1.93, HP-077): bereitgestellte Version aus HA, Installation über den Update-Eintrag ---
    val (updCard, uBox) = card(I18n.s(R.string.settings_update), "mdi:package-up")
    infoRow(uBox, "mdi:cellphone-check", I18n.s(R.string.settings_installed), { BuildConfigLite.VERSION })
    infoRow(uBox, "mdi:package-variant", I18n.s(R.string.settings_available), { UpdateInfo.latestText() })
    val notes = TextView(ctx).apply { haFont("m", 14f); setTextColor(C.DIM); maxLines = 12; ellipsize = TextUtils.TruncateAt.END; setPadding(dpi(56), 0, 0, 0) }
    uBox.addRow(notes)
    refreshers += { notes.text = UpdateInfo.notes(); notes.visibility = if (notes.text.isEmpty()) View.GONE else View.VISIBLE }
    actionRow(uBox, "mdi:refresh", I18n.s(R.string.settings_check_updates), I18n.s(R.string.settings_check)) { checkUpdate(false) }
    actionRow(uBox, "mdi:download", I18n.s(R.string.settings_install_update), I18n.s(R.string.settings_install)) { checkUpdate(true) }

    // --- Gesten (ab 1.99, HP-068): Kombinationen für Systemfunktionen oder als Ereignis „Geste“ an HA ---
    val (gestCard, gBox) = card(I18n.s(R.string.settings_gestures), "mdi:gesture")
    for ((i, g) in Gestures.combos.withIndex())
        infoRow(gBox, if (g.action == "ha") "mdi:home-assistant" else "mdi:gesture-tap-hold", g.name,
            { "${GestureText.label(g.seq)} · ${GestureText.action(g.action)}" + (if (g.target.isNotEmpty()) " ${g.target}" else "") }) { editGesture(i) }
    actionRow(gBox, "mdi:gesture-double-tap", I18n.s(R.string.settings_new_gesture), I18n.s(R.string.settings_record)) { editGesture(-1) }
    // ab 2.34: Tastenbelegung (nur Anzeige, Einstellung in HA)
    for (k in Gestures.keys)
        infoRow(gBox, "mdi:gesture-tap-button", GestureText.key(k.src, k.press),
            { GestureText.action(k.action) + (if (k.target.isNotEmpty()) " ${k.target}" else "") })

    // --- Verbindung ---
    val (connCard, cBox) = card(I18n.s(R.string.settings_connection), "mdi:home-assistant")
    infoRow(cBox, "mdi:lan-connect", I18n.s(R.string.settings_status), { if (!configured) I18n.s(R.string.settings_not_configured) else if (connected) I18n.s(R.string.settings_connected) else I18n.s(R.string.settings_disconnected) })
    infoRow(cBox, "mdi:web", "Home Assistant", { prefs.getString("url", "").orEmpty().ifEmpty { "–" } }) { editUrl() }
    // ab 3.4.11b2: Sendspin-Player – ein/aus und Kopplung auf der Konfigseite der Integration (Hardware › Musik-Player)
    infoRow(cBox, "mdi:speaker-wireless", I18n.s(R.string.sendspin_title), { sendspin.statusText() })
    infoRow(cBox, "mdi:view-dashboard-outline", I18n.s(R.string.settings_dashboard), { dashboard.ifEmpty { "–" } })
    infoRow(cBox, "mdi:ip-network-outline", I18n.s(R.string.settings_ip), { Stats.network().optString("ip").ifEmpty { "–" } })
    infoRow(cBox, "mdi:information-outline", I18n.s(R.string.settings_version), { "HA Panel ${BuildConfigLite.VERSION} · ${Hardware.modelId}" })

    // --- Sprache (ab 3.4.12a1 unter System, wie die Konfigseite) ---
    val (langCard, gLBox) = card(I18n.s(R.string.settings_language), "mdi:translate")
    selectRow(gLBox, "mdi:translate", I18n.s(R.string.settings_language),
        { listOf("") + LanguageChoice.LANGUAGES.map { it.first } },
        { code -> LanguageChoice.LANGUAGES.firstOrNull { it.first == code }?.second ?: I18n.s(R.string.settings_follow_ha) },
        { I18n.forced.orEmpty() }) { language ->
        I18n.force(language)
        render(rebuild = true)
        client?.takeIf { connected }?.let { c ->
            Registry.load(c) { runOnUiThread { if (config != null) render(rebuild = true) } }
        }
    }

    // --- Wiederherstellung ---
    val (recCard, rBox) = card(I18n.s(R.string.settings_maintenance), "mdi:lifebuoy")
    actionRow(rBox, "mdi:connection", I18n.s(R.string.settings_reconnect), I18n.s(R.string.settings_connect)) { reconnect() }
    actionRow(rBox, "mdi:restart", I18n.s(R.string.settings_restart_app), I18n.s(R.string.settings_restart)) {
        HaDialog.confirm(this, I18n.s(R.string.settings_restart_question), I18n.s(R.string.settings_restart_message), I18n.s(R.string.settings_restart)) { restartApp() }
    }
    // ab 3.2b6: whole display, runs on the device itself (local adb), HA only as fallback
    actionRow(rBox, "mdi:restart-alert", I18n.s(R.string.settings_reboot_display), I18n.s(R.string.settings_restart)) { confirmReboot() }
    actionRow(rBox, "mdi:database-refresh-outline", I18n.s(R.string.settings_clear_cache), I18n.s(R.string.settings_clear)) { clearCaches() }
    actionRow(rBox, "mdi:magnify-remove-outline", I18n.s(R.string.settings_reset_appearance), I18n.s(R.string.settings_reset)) {
        localSettings(JSONObject().put("mode", "auto").put("theme", "").put("header", true).put("screen", JSONObject().put("density", 0)))
    }
    // ab 3.4.12b3: Kamera-Livebild per WebRTC je Display ein/aus, Modul laden/löschen (auch auf der Konfigseite der Integration)
    val (rtcCard, rtcBox) = card(I18n.s(R.string.rtc_title), "mdi:cctv")
    switchRow(rtcBox, "mdi:cctv", "WebRTC", { WebRtcLibrary.enabled(ctx) }) { on ->
        if (WebRtcLibrary.setEnabled(ctx, on)) reportWebRtc(want = on)
    }
    infoRow(rtcBox, "mdi:package-variant", I18n.s(R.string.rtc_module), {
        val st = WebRtcLibrary.state(ctx)
        when {
            !WebRtcLibrary.enabled(ctx) && st.optString("module") != "ready" -> "–"
            else -> when (st.optString("module")) {
                "ready" -> I18n.s(R.string.rtc_ready, st.optDouble("size_mb").toString())
                "loading" -> I18n.s(R.string.rtc_download)
                "error" -> I18n.s(R.string.rtc_error)
                else -> I18n.s(R.string.rtc_missing)
            }
        }
    }) {
        when (WebRtcLibrary.state(ctx).optString("module")) {
            "ready" -> HaDialog.confirm(this, I18n.s(R.string.rtc_delete_question), I18n.s(R.string.rtc_delete_message), I18n.s(R.string.rtc_delete), danger = true) { WebRtcLibrary.delete(ctx) }
            "loading" -> {}
            else -> if (WebRtcLibrary.enabled(ctx)) WebRtcLibrary.prepare(ctx, force = true) {}
        }
    }
    val (advCard, aBox) = card(I18n.s(R.string.settings_advanced), "mdi:cog-outline")
    // ab 3.2.1b4 (#21): Android-Tablets – Display wirklich aus (Geräteadministrator per Dialog) und Akku-Optimierung
    if (Screen.generic) {
        infoRow(aBox, "mdi:monitor-off", I18n.s(R.string.settings_real_off),
            { I18n.s(if (AdminReceiver.active(this)) R.string.settings_state_active else R.string.settings_state_inactive) }) {
            if (!AdminReceiver.active(this)) Screen.requestAdmin(this, I18n.s(R.string.settings_real_off_explanation))
            else HaDialog.confirm(this, I18n.s(R.string.settings_real_off_drop_question), I18n.s(R.string.settings_real_off_drop_message),
                I18n.s(R.string.settings_real_off_drop)) { Screen.dropAdmin(this); refreshers.forEach { it() } }
        }
        infoRow(aBox, "mdi:battery-heart-variant", I18n.s(R.string.settings_battery_opt),
            { I18n.s(if (Screen.batteryUnrestricted(this)) R.string.settings_battery_unrestricted else R.string.settings_battery_optimized) }) {
            if (!Screen.batteryUnrestricted(this)) Screen.requestBatteryUnrestricted(this)
        }
    }
    // ab 2.43 (#28): standard Android settings (Wi-Fi, sound, date …) without leaving the launcher for good; back returns
    actionRow(aBox, "mdi:android", I18n.s(R.string.settings_android_settings), I18n.s(R.string.settings_open)) { SettingsLock.androidOpen = true; openAndroidSettings() }
    switchRow(aBox, "mdi:android-debug-bridge", I18n.s(R.string.settings_adb), { AdbCtl.enabled(ctx) }) { on ->
        val ok = AdbCtl.set(ctx, on)
        AppLog.add("adb " + (if (on) "ein" else I18n.s(R.string.settings_heating_off)) + " (Einstellungen)" + (if (ok) "" else " – nicht erlaubt"))
        if (!ok) notify(I18n.s(R.string.settings_adb_denied))
        handler.postDelayed({ reportAdb(); SettingsUi.update() }, 500)
    }
    actionRow(aBox, "mdi:text-box-search-outline", I18n.s(R.string.settings_log), I18n.s(R.string.settings_show)) { showLog() }

    // --- Bereiche wie die Konfigseite; nur mit Inhalt am Display ---
    class Area(val title: String, val icon: String, val status: (() -> String)?, val cards: List<View>, val show: Boolean = true)
    val groups = listOf(
        I18n.s(R.string.settings_group_display) to listOf(
            Area(I18n.s(R.string.settings_area_dash), "mdi:view-dashboard-outline", { prefs.getString("profile_theme", null).orEmpty().ifEmpty { I18n.s(R.string.settings_profile) } }, listOf(lookCard, touchCard)),
            Area(I18n.s(R.string.settings_screen), "mdi:monitor", { if (Screen.enabled) I18n.s(R.string.settings_off_after, delayText(Screen.delay.toDouble())) else I18n.s(R.string.settings_stays_on) }, listOf(timingCard, wakeCard, lightCard)),
            Area(I18n.s(R.string.settings_action_saver), "mdi:image-filter-hdr", null, listOf(saverCard))),
        I18n.s(R.string.settings_group_functions) to listOf(
            Area(I18n.s(R.string.settings_area_modes), "mdi:account-switch-outline", { if (OpMode.known) OpMode.name else "" }, listOf(modeCard), OpMode.known || OpMode.persons.isNotEmpty()),
            Area(I18n.s(R.string.settings_area_badges), "mdi:bell-badge-outline", { Notifications.items.size.let { if (it > 0) I18n.s(R.string.settings_notif_count, it) else "" } }, listOf(msgCard, msgSetCard)),
            Area(I18n.s(R.string.settings_area_gestures), "mdi:gesture-tap", { I18n.s(R.string.settings_gesture_count, Gestures.combos.size, Gestures.keys.size) }, listOf(gestCard))),
        I18n.s(R.string.settings_group_device) to listOf(
            Area(I18n.s(R.string.settings_system), "mdi:cog-outline", { UpdateInfo.latestText() }, listOf(connCard, updCard, langCard, rtcCard, recCard, advCard))))

    // Liste: oben die Lokale Steuerung, dann je Gruppe die Bereiche
    val wide = wDp >= 840
    val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun groupLabel(t: String) = TextView(ctx).apply {
        text = t.uppercase(); haFont("s", 12f, "medium"); setTextColor(C.DIM); letterSpacing = 0.06f; setPadding(dpi(8), dpi(16), 0, dpi(4))
    }
    val (localCard, locBox) = card(I18n.s(R.string.local_title), "mdi:gesture-tap-button")
    navRow(locBox, "mdi:thermostat-box", I18n.s(R.string.local_summary), null) { showLocal("Einstellungen") }
    listBox.addView(localCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(rowGap) })
    val detail = ShadowHost(ctx).apply { orientation = LinearLayout.VERTICAL }
    val detailTitle = TextView(ctx).apply { haFont("l", 20f, "medium"); setTextColor(C.TEXT); setPadding(dpi(4), dpi(rowGap), 0, 0) }
    val areaRows = ArrayList<Pair<View, Area>>()
    fun select(a: Area) {
        detail.removeAllViews()
        detail.addView(detailTitle); detailTitle.text = a.title
        for (c in a.cards) { (c.parent as? android.view.ViewGroup)?.removeView(c); detail.addView(c, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpi(16) }) }
        for ((row, ar) in areaRows) row.isSelected = ar === a
        refreshers.forEach { it() }
    }
    for ((g, areas) in groups) {
        val vis = areas.filter { it.show }
        if (vis.isEmpty()) continue
        listBox.addView(groupLabel(g))
        val (gCard, gBox) = card("", "")
        gCard.getChildAt(0).visibility = View.GONE  // Gruppenkarte ohne Kopf
        gBox.setPadding(gBox.paddingLeft, space(2), gBox.paddingRight, space(2))
        for (a in vis) {
            val open: () -> Unit = if (wide) ({ select(a) }) else subPage(a.title, *a.cards.toTypedArray())
            navRow(gBox, a.icon, a.title, a.status, open)
            val row = gBox.getChildAt(gBox.childCount - 1)
            if (wide) row.background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), HaUi.pressable(ctx, C.PRIMARY, 0.16f))
                addState(intArrayOf(), HaUi.pressable(ctx, C.TEXT, 0f))
            }
            areaRows += row to a
        }
        listBox.addView(gCard, LinearLayout.LayoutParams(MATCH, WRAP))
    }
    if (wide) {
        // breit: Liste links (feste Breite), gewählter Bereich rechts – wie die Konfigseite
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; setPadding(dpi(colGap), 0, dpi(colGap), 0) }
        val lsc = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        lsc.addView(listBox.apply { setPadding(0, 0, 0, dpi(rowGap)) })
        row.addView(lsc, LinearLayout.LayoutParams(dpi(340), MATCH))
        val dsc = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        dsc.addView(detail.apply { setPadding(0, 0, 0, dpi(rowGap)) })
        row.addView(dsc, LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = dpi(colGap) })
        holder.addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
        areaRows.firstOrNull()?.second?.let { select(it) }
    } else {
        col.addView(listBox, LinearLayout.LayoutParams(MATCH, WRAP))
        scroll.addView(col)
        holder.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
    }
    page.addView(holder, LinearLayout.LayoutParams(MATCH, 0, 1f))
    val all = { refreshers.forEach { it() } }
    all()
    page.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { SettingsUi.refresh = all; SettingsUi.back = { closeSub() }; all() }
        // weggewischt: Unterseite schließen, damit die Seite beim Zurückkommen oben beginnt
        override fun onViewDetachedFromWindow(v: View) { closeSub(); if (SettingsUi.refresh === all) { SettingsUi.refresh = null; SettingsUi.back = null } }
    })
    return page
}

/** Eine Bildschirm-Einstellung lokal setzen und melden. */
internal fun MainActivity.localScreen(key: String, value: Any) = localSettings(JSONObject().put("screen", JSONObject().put(key, value)))

/**
 * Einstellungen von der Einstellungsseite: sofort anwenden, vormerken und an die Integration senden.
 * Schlüssel: screen {…}, mode (auto/light/dark), theme ("" = Profil), header, night.
 */
internal fun MainActivity.localSettings(s: JSONObject) {
    applySettings(s, I18n.s(R.string.settings_settings))
    // vormerken (Bildschirm zusammenführen, „on“ ist Zustand und wird nicht gemerkt)
    val pend = pendingSettings()
    for (k in s.keys()) {
        if (k == "screen") {
            val sc = pend.optJSONObject("screen") ?: JSONObject()
            val src = s.getJSONObject("screen")
            for (sk in src.keys()) if (sk != "on") sc.put(sk, src.get(sk))
            if (sc.length() > 0) pend.put("screen", sc)
        } else pend.put(k, s.get(k))
    }
    prefs.edit().putString("settings_pending", pend.toString()).apply()
    sendPendingSettings()
    SettingsUi.update()
}

internal fun MainActivity.pendingSettings(): JSONObject =
    prefs.getString("settings_pending", null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

/** Einstellungen anwenden (von der Seite oder vorgemerkt bei der Anmeldung). */
internal fun MainActivity.applySettings(s: JSONObject, source: String) {
    s.optJSONObject("screen")?.let { Screen.configure(it) }
    if (s.has("mode")) {
        val m = s.optString("mode")
        prefs.edit().putString("mode", m).apply()
        if (Theme.setMode(m)) { AppLog.add("Modus ($source): $m"); reportTheme(); requestRender("modus") }
    }
    if (s.has("theme")) {
        val t = s.optString("theme").ifEmpty { null }
        prefs.edit().putString("profile_theme", t).apply()
        if (Theme.setProfileTheme(t)) { AppLog.add("Theme ($source): ${t ?: "Profil"}"); reportTheme(); requestRender("grundtheme") }
    }
    if (s.has("header")) {
        val show = s.optBoolean("header", true)
        if (prefs.getBoolean("header", true) != show || !prefs.contains("header")) {
            prefs.edit().putBoolean("header", show).apply()
            AppLog.add("Titelleiste ($source): ${if (show) "an" else I18n.s(R.string.settings_heating_off)}")
            requestRender("titelleiste", rebuild = false)
        }
    }
    if (s.has("night")) {
        val dark = s.optBoolean("night")
        prefs.edit().putBoolean("night", dark).apply()
        if (Theme.setNight(dark)) { AppLog.add("Dunkelmodus ($source): ${if (dark) "an" else I18n.s(R.string.settings_heating_off)}"); reportTheme(); requestRender("nacht") }
    }
}

/**
 * Anmeldeantwort der Integration mit vorgemerkten lokalen Einstellungen überschreiben (die lokale Änderung ist neuer).
 * Ältere Integration ohne „hapanel/device/settings“ verwirft sie danach – dann gilt wieder HA.
 */
internal fun MainActivity.overlayPending(result: JSONObject?): JSONObject? {
    val pend = pendingSettings()
    if (result == null || pend.length() == 0) return result
    val r = JSONObject(result.toString())
    pend.optJSONObject("screen")?.let { ps ->
        val sc = r.optJSONObject("screen") ?: JSONObject()
        for (k in ps.keys()) sc.put(k, ps.get(k))
        r.put("screen", sc)
    }
    if (pend.has("mode")) r.put("mode", pend.optString("mode"))
    if (pend.has("theme")) r.put("theme", pend.optString("theme"))
    if (pend.has("header")) r.put("header", pend.optBoolean("header", true))
    if (pend.has("night")) r.put("night", pend.optBoolean("night"))
    return r
}

/** Vorgemerkte Einstellungen an die Integration (nur verbunden und angemeldet). */
internal fun MainActivity.sendPendingSettings() {
    val c = client ?: return
    if (!connected || deviceId.isEmpty() || !registered) return
    val pend = pendingSettings()
    if (pend.length() == 0) return
    val sent = pend.toString()
    val req = JSONObject(sent).put("type", "hapanel/device/settings").put("device_id", deviceId)
    c.request(req) { ok, msg ->
        val code = msg.optJSONObject("error")?.optString("code")
        if (ok || code == "unknown_command" || code == "invalid_format") {
            if (!ok) AppLog.add("Integration kennt Einstellungen vom Display nicht (ab 0.40.0) – nur lokal")
            handler.post { if (prefs.getString("settings_pending", null) == sent) prefs.edit().remove("settings_pending").apply() }
        } else AppLog.add("Einstellungen nicht übernommen: ${msg.optJSONObject("error")?.optString("message")}")
    }
}

/** Verbindung neu aufbauen (Wiederherstellung). */
internal fun MainActivity.reconnect() {
    AppLog.add("Neu verbinden (Einstellungen)")
    stopClient(); registered = false
    SettingsUi.update()
    startClient()
}

/** App neu starten (Wiederherstellung): Prozess beenden, Autostart/Wächter bzw. Alarm startet neu. */
internal fun MainActivity.restartApp(log: Boolean = true) {
    if (log) AppLog.add("Neustart (Einstellungen)")
    val i = packageManager.getLaunchIntentForPackage(packageName)?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
    if (i != null) {
        val pi = android.app.PendingIntent.getActivity(this, 1, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT)
        (getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 1500, pi)
    }
    finishAffinity()
    handler.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 300)
}

/** Zwischenspeicher leeren (Dashboard, Register, Fremdsymbole) und neu laden. */
/** ab 2.43 (#28): open the standard Android settings (settings page, HA button „Android settings“). */
internal fun MainActivity.openAndroidSettings() {
    AppLog.add("Android-Einstellungen geöffnet")
    try {
        startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        AppLog.add("Android-Einstellungen nicht verfügbar: ${e.message}")
        notify(I18n.s(R.string.settings_android_settings_missing))
    }
}

internal fun MainActivity.clearCaches() {
    AppLog.add("Zwischenspeicher geleert (Einstellungen)")
    prefs.edit().remove("layout").remove("custom_icons").remove("panels").apply()
    runCatching { java.io.File(filesDir, "registry.json").delete() }
    config = null
    viewIndex = SETTINGS_INDEX
    reconnect()
    render(rebuild = true)
}

/** Adresse von Home Assistant ändern (z. B. neue IP), danach neu verbinden. */
internal fun MainActivity.editUrl() {
    val d = HaDialog(this, I18n.s(R.string.settings_ha_url))
    val e = HaDialog.fieldOf(this).apply {
        isSingleLine = true; haFont("m", 14f); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        setText(prefs.getString("url", "").orEmpty().ifEmpty { "http://" }); setSelection(text.length)
    }
    d.content.addView(e, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dpi(24), dpi(8), dpi(24), dpi(8)) })
    d.footerAction(I18n.s(R.string.cancel), false) { d.dismiss() }
    d.footerAction(I18n.s(R.string.ok), true) {
        val u = e.text.toString().trim().trimEnd('/')
        if (!u.startsWith("http://") && !u.startsWith("https://")) { notify(I18n.s(R.string.settings_invalid_url)); return@footerAction }
        d.dismiss()
        if (u != prefs.getString("url", "")) {
            prefs.edit().putString("url", u).commit()
            AppLog.add("Adresse geändert (Einstellungen): $u")
            reconnect()
        }
    }
    d.show()
}


/** Stand der bereitgestellten App-Version (ab 1.93, HP-077; Integration ab 0.45.0 „hapanel/device/update“). */
internal object UpdateInfo {
    var latest: String? = null
    var summary: String = ""
    var error: String? = null
    var checked = false
    fun latestText(): String = when {
        error != null -> error!!
        !checked -> "–"
        latest == null -> I18n.s(R.string.settings_no_update)
        latest == BuildConfigLite.VERSION -> I18n.s(R.string.settings_version_current, latest!!)
        else -> I18n.s(R.string.settings_version_available, latest!!)
    }
    fun notes(): String = if (latest != null && latest != BuildConfigLite.VERSION) summary else ""
}

internal fun MainActivity.checkUpdate(install: Boolean) {
    val c = client
    if (c == null || !registered || deviceId.isEmpty()) { notify(I18n.s(R.string.settings_ha_disconnected)); return }
    c.request(JSONObject().put("type", "hapanel/device/update").put("device_id", deviceId).put("install", install)) { ok, msg ->
        runOnUiThread {
            val r = msg.optJSONObject("result")
            if (ok && r != null) {
                UpdateInfo.checked = true; UpdateInfo.error = null
                UpdateInfo.latest = r.optString("latest").ifEmpty { null }
                UpdateInfo.summary = r.optString("notes").ifEmpty { r.optString("summary") }
                if (install) { AppLog.add("Update ${UpdateInfo.latest} aus den Einstellungen gestartet"); notify(I18n.s(R.string.settings_update_installing, UpdateInfo.latest ?: ""), 8000, error = false) }
            } else {
                val m = msg.optJSONObject("error")?.optString("message").orEmpty()
                if (install) notify(if (m.isNotEmpty()) I18n.s(R.string.settings_update_error, m) else I18n.s(R.string.settings_update_failed))
                else UpdateInfo.error = if (msg.optJSONObject("error")?.optString("code") == "unknown_command") I18n.s(R.string.settings_integration_old) else m.ifEmpty { I18n.s(R.string.settings_unavailable) }
            }
            SettingsUi.update()
        }
    }
}
