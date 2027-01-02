package io.github.chochb.hapanel

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Detail-Dialog wie HAs more-info (HA 2026.11.1, `ha-more-info-dialog` + `ha-more-info-info`).
 * Bei Breiten bis 870 px zeigt HA ihn als Unterblatt (`ha-bottom-sheet`): volle Breite, oben 20 gerundet,
 * Griff 40×4, höchstens 90 % hoch. Kopf: Schließen, Bereich ▸ Gerät, Name, Verlauf-Taste (Steuer-Domänen).
 * Inhalt: Zustandszeile (Domänen ohne eigene Steuerung), Verlauf und Aktivität (24 h), Steuerung bzw. Attribute.
 * Ab 2.02 (HP-024): wie ha-adaptive-dialog nur bis 870 × 500 CSS-px Unterblatt, sonst mittiger Dialog (580 breit, höchstens
 * 95 %, alle Ecken gerundet, ohne Griff) – z. B. XL quer 1138 × 711.
 * Ab 2.02 (HP-027): Unterblatt per Griff (bzw. Kopfzeile) nach unten ziehen schließt es, wie ha-bottom-sheet.
 */
object MoreInfo {
    /** Offener Dialog (für das Echtbild). */
    var current: Dialog? = null

    /** HA `computeShowNewMoreInfo`: Domänen mit eigener Steuerung und Zustandskopf. */
    private val NEW = setOf("alarm_control_panel", "cover", "climate", "conversation", "fan", "humidifier", "input_boolean",
        "lawn_mower", "light", "lock", "siren", "script", "switch", "timer", "vacuum", "valve", "water_heater", "weather", "media_player")

    /** HA DOMAINS_HIDE_DEFAULT_MORE_INFO: keine Attributliste. */
    private val HIDE_DEFAULT = setOf("input_number", "input_select", "input_text", "number", "scene", "select", "text", "update")

    /** HA DOMAINS_WITH_MORE_INFO: Verlauf/Aktivität nicht im Info-Teil, sondern über die Verlauf-Taste im Kopf. */
    private val HISTORY_BUTTON = setOf("alarm_control_panel", "automation", "calendar", "camera", "climate", "configurator",
        "conversation", "counter", "cover", "date", "datetime", "fan", "group", "humidifier", "image", "input_boolean",
        "input_datetime", "lawn_mower", "light", "lock", "media_player", "person", "remote", "script", "scene", "siren", "sun",
        "switch", "time", "timer", "timer_list", "update", "vacuum", "valve", "water_heater", "weather")

    /** Attribute, die HA in der Attributliste nicht zeigt (STATE_ATTRIBUTES, Auszug). */
    private val HIDDEN_ATTRS = setOf("friendly_name", "icon", "entity_picture", "unit_of_measurement", "device_class",
        "state_class", "supported_features", "attribution", "assumed_state", "editable", "id", "restored", "hidden",
        "emulated_hue", "emulated_hue_name", "haaska_hidden", "haaska_name", "homebridge_hidden", "homebridge_name",
        "custom_ui_more_info", "custom_ui_state_card", "templates", "event_types", "options", "available_tones",
        "supported_color_modes", "color_mode", "min_color_temp_kelvin", "max_color_temp_kelvin", "min_mireds", "max_mireds",
        "effect_list", "hvac_modes", "preset_modes", "fan_modes", "swing_modes", "source_list", "sound_mode_list")

    /** Zusatz-Abos für Entitäten, die nicht im Dashboard-Abo stehen (id → Abo-ID). */
    private val watching = HashMap<String, Int>()
    private var currentId: String? = null

    /**
     * ab 3.4.2b4: Mehr-Infos, die ein Tippen im Schoner öffnet (Wetter, Live-Badge, Rückfall von HOMEii), schließen nach
     * so vielen Sekunden ohne Berührung wie die Pop-ups (Dashboard › Pop-ups › Automatisch schließen, Standard 60 s) –
     * sonst blieben sie über dem wieder startenden Schoner stehen. Im Dashboard geöffnete Mehr-Infos bleiben wie in HA offen.
     */
    private var fromSaverUntil = 0L
    fun armFromSaver() { fromSaverUntil = android.os.SystemClock.uptimeMillis() + 6000 }

    /** ab 2.27 (HP-103): Kameras öffnen das Vollbild (dort „Details“ für diesen Dialog). */
    fun show(p: Panel, id: String) {
        // ab 3.3.6b9 (HP-151): immer der Inhalt von HA (kein Kartenstil „M3“ des Displays mehr)
        showStandard(p, id)
    }

    /** Mehr-Infos wie in HA, auch im Stil „M3“ (Rückfall des M3-Blatts, Zahnrad). */
    fun showStandard(p: Panel, id: String) {
        if (Ha.domain(id) == "camera" && p.act.prefs.getBoolean("camera_full", true)) { CameraFull.show(p, id); return }
        showDetails(p, id)
    }

    fun showDetails(p: Panel, id: String) {
        val ctx = p.act
        current?.dismiss()
        currentId = id
        if (p.state(id) == null && !watching.containsKey(id)) {
            // Entität nicht im Abo: einzeln abonnieren und den Dialog mit Zustand neu aufbauen
            p.client?.watch(id) { if (currentId == id && current != null) showDetails(p, id) }?.takeIf { it >= 0 }?.let { watching[id] = it }
        }
        val own = ArrayList<() -> Unit>()
        val autoMs = if (android.os.SystemClock.uptimeMillis() < fromSaverUntil) PopupStyle.parse(Screen.popup).autoClose * 1000L else 0L
        fromSaverUntil = 0L
        var touched: () -> Unit = {}
        val d = object : Dialog(ctx) {
            override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) touched()
                return super.dispatchTouchEvent(ev)
            }
        }
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val bg = Theme.color(arrayOf("ha-bottom-sheet-surface-background", "ha-dialog-surface-background", "card-background-color", "ha-color-surface-default"), C.DIALOG)
        val dm = ctx.resources.displayMetrics
        val dialogMode = isDialogMode(dm.widthPixels / dm.density, dm.heightPixels / dm.density)
        // ab 2.52b4 (#39): Höhe aus der echten Bildschirmgröße (heightPixels zieht die ausgeblendete Navigationsleiste ab);
        // auf kleinen Bildschirmen (< 600 dp hoch, NSPanel Pro 480 × 480) fast volle Höhe statt 90 %
        val realH = android.util.DisplayMetrics().also { @Suppress("DEPRECATION") p.act.windowManager.defaultDisplay.getRealMetrics(it) }.heightPixels
        val small = MoreInfoControls.smallScreen(ctx)
        val maxH = if (small) realH - ctx.dpi(8) else (realH * 0.9f).toInt()
        val sheet = MaxHeight(ctx, maxH).apply {
            orientation = LinearLayout.VERTICAL
            if (dialogMode) {
                val r = ctx.dpf(Theme.len("var(--ha-dialog-border-radius, var(--ha-border-radius-3xl))") ?: 24f)
                background = Backdrop.dialogSurface(Theme.color(arrayOf("ha-dialog-surface-background", "mdc-theme-surface", "card-background-color", "ha-color-surface-default"), C.DIALOG), FloatArray(8) { r })
            } else {
                // ha-adaptive-dialog setzt --ha-bottom-sheet-border-radius: var(--ha-border-radius-2xl) am Element
                val r = ctx.dpf(Theme.len("var(--ha-border-radius-2xl)") ?: 20f)
                background = Backdrop.dialogSurface(bg, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f))
            }
        }
        // Griff (nur Unterblatt); Ziehfläche 24 hoch über die ganze Breite
        val grip = android.widget.FrameLayout(ctx)
        if (!dialogMode) {
            grip.addView(View(ctx).apply {
                background = GradientDrawable().apply { setColor(Theme.color(arrayOf("ha-bottom-sheet-handle-color", "divider-color"), HaUi.alpha(C.DIM, 0.3f))); cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-md)") ?: 8f) }
            }, android.widget.FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(4), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = ctx.dpi(6) })
            sheet.addView(grip, LinearLayout.LayoutParams(MATCH, ctx.dpi(16)))
        }

        val body = ShadowHost(ctx).apply { orientation = LinearLayout.VERTICAL }  // Kartenschatten auch im Dialog
        val scroll = ScrollView(ctx).apply { addView(body); isVerticalScrollBarEnabled = false }
        var historyView = false
        lateinit var header: Header
        fun fill() {
            body.removeAllViews()
            own.forEach { it() }; own.clear()
            val prev = p.scope
            p.scope = own
            try {
                if (historyView) history(p, id, body, true) else info(p, id, body)
            } finally { p.scope = prev }
            header.set(historyView)
            scroll.scrollTo(0, 0)
        }
        header = Header(ctx, p, id, onClose = { if (historyView) { historyView = false; fill() } else d.dismiss() },
            onHistory = if (Ha.domain(id) in HISTORY_BUTTON) ({ historyView = true; fill() }) else null)
        sheet.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        if (!dialogMode) { val drag = SheetDrag(sheet) { d.dismiss() }; grip.setOnTouchListener(drag); header.setOnTouchListener(drag) }
        sheet.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        fill()

        // ab 2.52b4 (#39): auf kleinen Bildschirmen Fenster über die ganze Höhe, Blatt unten darin; Tippen daneben schließt
        val fullH = small && !dialogMode
        if (fullH) {
            sheet.isClickable = true
            d.setContentView(android.widget.FrameLayout(ctx).apply {
                addView(sheet, android.widget.FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
                setOnClickListener { d.dismiss() }
            })
        } else d.setContentView(sheet)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (dialogMode) {
                setLayout(minOf(ctx.dpi(580), (dm.widthPixels * 0.95f).toInt()), WRAP)
                setGravity(Gravity.CENTER)
            } else {
                setLayout(dm.widthPixels, if (fullH) realH else WRAP)
                setGravity(Gravity.BOTTOM)
            }
            // Abdunklung zeichnet Backdrop.scrim (Farbe + backdrop-filter wie ha-bottom-sheet), nicht Android
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // ab 2.52b3 (#39): Vollbild der App beibehalten wie M3DetailSheet – beim Zeigen nicht fokussierbar (sonst holt
            // Android Status- und Navigationsleiste zurück und das Blatt verliert auf kleinen Bildschirmen Höhe),
            // Leisten-Flags der Activity übernehmen; Fokus nach show() zurück
            addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            // ab 2.52b4 (#39): sonst begrenzt Android das Fenster auf die Fläche ohne (ausgeblendete) Navigationsleiste
            if (small) addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            @Suppress("DEPRECATION")
            p.act.window?.decorView?.systemUiVisibility?.let { decorView.systemUiVisibility = it }
        }
        d.setCanceledOnTouchOutside(true)
        val autoClose = Runnable { if (d.isShowing) d.dismiss() }
        if (autoMs > 0) { touched = { sheet.removeCallbacks(autoClose); sheet.postDelayed(autoClose, autoMs) }; sheet.postDelayed(autoClose, autoMs) }
        d.setOnDismissListener {
            sheet.removeCallbacks(autoClose)
            own.forEach { it() }; own.clear()
            if (current === d) { current = null; currentId = null }
            // Zusatz-Abo beenden, wenn kein Dialog mehr diese Entität zeigt
            p.act.later(500) { watching[id]?.let { sid -> if (currentId != id) { p.client?.unsubscribe(sid); watching.remove(id) } } }
        }
        current = d
        // wie ha-bottom-sheet: scrim-color und scrim-backdrop-filter (HA-Standard: transparent, brightness(68%))
        own += Backdrop.scrim(p.act,
            Theme.parse("var(--ha-bottom-sheet-scrim-color, var(--mdc-dialog-scrim-color, transparent))"),
            "var(--ha-bottom-sheet-scrim-backdrop-filter, var(--ha-dialog-scrim-backdrop-filter, var(--dialog-backdrop-filter, none)))")
        d.show()
        d.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        // Glasfläche richtet sich nach der Bildschirmlage; während der Einblendung des Fensters ändert sie sich ohne Neuzeichnen
        for (ms in longArrayOf(120, 350, 700)) sheet.postDelayed({ sheet.invalidate() }, ms)
        sheet.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.invalidate() }
    }

    /** Kopf wie ha-dialog-header: Schließen (bzw. Zurück), Bereich ▸ Gerät (14), Name (20), Verlauf-Taste. */
    private class Header(ctx: Context, p: Panel, id: String, onClose: () -> Unit, onHistory: (() -> Unit)?) : LinearLayout(ctx) {
        private val nav = IconView(ctx, 24, false)
        private val hist = onHistory?.let { IconView(ctx, 24, false) }
        private val main = TextView(ctx)

        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dpi(4), ctx.dpi(6), ctx.dpi(4), ctx.dpi(6))
            minimumHeight = ctx.dpi(64)
            nav.setOnClickListener { onClose() }
            addView(nav, LayoutParams(ctx.dpi(48), ctx.dpi(48)))
            val col = LinearLayout(ctx).apply { orientation = VERTICAL; setPadding(ctx.dpi(4), 0, ctx.dpi(4), 0) }
            val st = p.state(id)
            val friendly = Ha.friendly(st, id)
            // HA: Teile [Bereich, Gerät, Entität]; der letzte ist der Titel, die übrigen die Brotkrumen
            val ent = Registry.part(JSONObject().put("type", "entity"), id, friendly)
            val parts = listOfNotNull(Registry.area(id), Registry.device(id), ent?.takeIf { it != Registry.device(id) }).filter { it.isNotBlank() }
            val title = parts.lastOrNull() ?: friendly
            val crumbs = parts.dropLast(1)
            if (crumbs.isNotEmpty()) col.addView(TextView(ctx).apply {
                text = crumbs.joinToString(" ▸ "); haFont("m", 14f); setTextColor(C.DIM)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
            })
            main.apply {
                text = title; haFont("xl", 20f); setTextColor(C.TEXT)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, ctx.dpi(2), 0, 0)
            }
            col.addView(main)
            addView(col, LayoutParams(0, WRAP, 1f))
            if (hist != null) {
                hist.set("mdi:chart-box-outline", C.TEXT, false)
                hist.setOnClickListener { onHistory?.invoke() }
                addView(hist, LayoutParams(ctx.dpi(48), ctx.dpi(48)))
            }
            set(false)
        }

        fun set(historyView: Boolean) {
            nav.set(if (historyView) "mdi:arrow-left" else "mdi:close", C.TEXT, false)
            hist?.visibility = if (historyView) View.GONE else View.VISIBLE
        }
    }

    /** Wie ha-more-info-info. */
    private fun info(p: Panel, id: String, body: LinearLayout) {
        val ctx = p.act
        val d = Ha.domain(id)
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.space(6), ctx.space(2), ctx.space(6), ctx.space(6)) }
        body.addView(content, LinearLayout.LayoutParams(MATCH, WRAP))
        // ab 3.3.6b5 (HA-Panel#69): computeShowUnavailableInfo – Grund statt Bedienung, Verlauf/Aktivität wie HA darunter
        if (UnavailableInfo.applies(p.state(id))) {
            UnavailableInfo.view(p, id, content)
            if (p.state(id) != null && d !in HISTORY_BUTTON) {
                val sec = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                history(p, id, sec, false)
                content.addView(sec, LinearLayout.LayoutParams(MATCH, WRAP).apply { marginStart = -ctx.space(6); marginEnd = -ctx.space(6) })
            }
            return
        }
        if (p.state(id) == null) content.addView(TextView(ctx).apply {
            text = I18n.s(R.string.unavailable); setTextColor(Theme.color("warning-color", 0xFFFFA600.toInt())); haFont("m", 14f)
        })
        if (d !in NEW && d != "camera") {
            EntitiesCard.row(JSONObject().put("entity", id).put("tap_action", JSONObject().put("action", "none"))
                .put("hold_action", JSONObject().put("action", "none")), p, true)?.let {
                content.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.space(4) })
            }
        }
        if (d !in HISTORY_BUTTON) {
            val sec = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            history(p, id, sec, false)
            content.addView(sec, LinearLayout.LayoutParams(MATCH, WRAP).apply { marginStart = -ctx.space(6); marginEnd = -ctx.space(6) })
        }
        controls(p, id, content)
    }

    /** Verlauf (24 h) und Aktivität; full = eigene Ansicht über die Verlauf-Taste. */
    private fun history(p: Panel, id: String, into: LinearLayout, full: Boolean) {
        val ctx = p.act
        val chart = HistoryChart(p, id)
        into.addView(sectionTitle(ctx, I18n.s(R.string.mi_history)), LinearLayout.LayoutParams(MATCH, WRAP).apply { if (full) topMargin = ctx.space(2) })
        into.addView(chart, LinearLayout.LayoutParams(MATCH, WRAP).apply { marginStart = ctx.space(6); marginEnd = ctx.space(6); bottomMargin = ctx.space(4) })
        p.bind(id) { chart.update() }
        if (showLogbook(p, id)) {
            into.addView(sectionTitle(ctx, I18n.s(R.string.mi_logbook)), LinearLayout.LayoutParams(MATCH, WRAP))
            val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.space(6), 0, ctx.space(6), ctx.space(4)) }
            into.addView(list, LinearLayout.LayoutParams(MATCH, WRAP))
            logbook(p, id, list)
        }
    }

    fun showsLogbook(p: Panel, id: String) = showLogbook(p, id)

    /** HA computeShowLogBookComponent: nicht für Zahlen-Sensoren. */
    private fun showLogbook(p: Panel, id: String): Boolean {
        val st = p.state(id) ?: return false
        if (Ha.domain(id) == "sensor" && (st.attrs.optString("unit_of_measurement").isNotEmpty() || st.attrs.optString("state_class").isNotEmpty())) return false
        return true
    }

    private fun sectionTitle(ctx: Context, s: String) = TextView(ctx).apply {
        text = s; haFont("l", 16f); setTextColor(C.TEXT)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(ctx.space(6), 0, ctx.space(6), ctx.space(2))
    }

    /** Aktivität der letzten 24 h (logbook/get_events), neueste zuerst, höchstens 100. */
    private fun logbook(p: Panel, id: String, list: LinearLayout) {
        val ctx = p.act
        val c = p.client ?: return
        Prefetch.request(c, "logbook|$id", payload = { Prefetch.logbookPayload(id) }) { ok, msg ->
            val arr = msg.optJSONArray("result") ?: JSONArray()
            p.act.runOnUiThread {
                list.removeAllViews()
                val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.reversed().take(100)
                if (!ok || items.isEmpty()) {
                    list.addView(TextView(ctx).apply { text = I18n.s(R.string.logbook_none); setTextColor(C.DIM); haFont("m", 14f) })
                    return@runOnUiThread
                }
                val attrs = p.state(id)?.attrs ?: JSONObject()
                for (e in items) {
                    val s = e.optString("state")
                    val label = if (s.isNotEmpty()) Ha.stateText(id, EntityState(s, attrs)) else e.optString("message")
                    val whenSec = e.optDouble("when", 0.0)
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, ctx.dpi(6), 0, ctx.dpi(6)) }
                    row.addView(TextView(ctx).apply { text = label; setTextColor(C.TEXT); haFont("m", 14f) })
                    row.addView(TextView(ctx).apply {
                        text = TodoListCard.relative(Instant.ofEpochMilli((whenSec * 1000).toLong()).atZone(ZoneId.systemDefault()))
                        setTextColor(C.DIM); haFont("s", 12f)
                    })
                    list.addView(row)
                }
            }
        }
    }

    /** more-info-content: Steuerung je Domäne; ohne eigene Steuerung die Attribute (more-info-default). */
    /** HA computeImageUrl (data/image.ts): Bild über den Image-Proxy, nur mit Zugangstoken. */
    internal fun imageUrl(id: String, st: EntityState?): String? {
        val tok = st?.attrs?.takeUnless { it.isNull("access_token") }?.optString("access_token").orEmpty()
        if (tok.isEmpty()) return null
        return "/api/image_proxy/$id?token=$tok&state=${android.net.Uri.encode(st!!.state)}"
    }

    /**
     * ab 3.4.12b4 (HA-Panel#110): wie more-info-image – Bild mittig, höchstens so breit wie der Dialog, sonst in
     * natürlicher Größe (1 Bildpunkt = 1 CSS-Pixel); neues Bild bei jedem Zustandswechsel (neues Token bzw. Bild).
     */
    private fun image(p: Panel, id: String, content: LinearLayout) {
        val ctx = p.act
        val iv = android.widget.ImageView(ctx).apply { adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
        content.addView(iv, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.space(2); gravity = Gravity.CENTER_HORIZONTAL })
        var last: String? = null
        p.bind(id) {
            val url = imageUrl(id, p.state(id))
            iv.visibility = if (url == null) View.GONE else View.VISIBLE
            if (url == null || url == last) return@bind
            last = url
            Images.load(url, iv, ctx.resources.displayMetrics.widthPixels, useCache = false) { ok ->
                val w = iv.drawable?.intrinsicWidth ?: 0
                if (!ok || w <= 0) return@load
                val avail = (content.width - content.paddingLeft - content.paddingRight).takeIf { it > 0 } ?: Int.MAX_VALUE
                val want = ctx.dpi(w)
                iv.layoutParams = (iv.layoutParams as LinearLayout.LayoutParams).apply { width = if (want >= avail) MATCH else want }
            }
        }
    }

    private fun controls(p: Panel, id: String, content: LinearLayout) {
        val ctx = p.act
        val d = Ha.domain(id)
        if ((d in NEW || d in setOf("vacuum", "script")) && d !in setOf("weather", "media_player", "climate")) content.addView(stateHeader(p, id), LinearLayout.LayoutParams(MATCH, WRAP))
        if (d == "weather") {
            content.addView(WeatherMoreInfo.build(p, id, p.scope ?: ArrayList()), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.space(2) })
            return
        }
        when (d) {
            "light" -> { MoreInfoControls.light(p, id, content); attributes(p, id, content); return }
            "switch", "input_boolean", "siren" -> { MoreInfoControls.toggle(p, id, content); attributes(p, id, content); return }
            "media_player" -> { MoreInfoControls.media(p, id, content); attributes(p, id, content); return }
            "cover", "valve" -> { MoreInfoControls.cover(p, id, content); attributes(p, id, content); return }
            "climate" -> { MoreInfoDomains.climate(p, id, content); attributes(p, id, content); return }
            "fan" -> { MoreInfoDomains.fan(p, id, content); attributes(p, id, content); return }
            "lock" -> { MoreInfoDomains.lock(p, id, content); attributes(p, id, content); return }
            "vacuum" -> { MoreInfoDomains.vacuum(p, id, content); attributes(p, id, content); return }
            "counter" -> { MoreInfoDomains.counter(p, id, content); attributes(p, id, content); return }
            "input_datetime", "date", "time", "datetime" -> { MoreInfoDomains.dateTime(p, id, content); attributes(p, id, content); return }
            "script" -> { MoreInfoDomains.script(p, id, content); attributes(p, id, content); return }
            // more-info-timer_list: nur die Timer-Liste (ha-timer-list create-at-end), ohne Attribute
            // ab 3.4.12b4 (HA-Panel#110): more-info-image – das Bild selbst, ohne Attribute
            "image" -> { image(p, id, content); return }
            "timer_list" -> { TimerListCardType.create(JSONObject().put("entity", id), p)?.let { content.addView(it, LinearLayout.LayoutParams(MATCH, WRAP)) }; return }
        }
        val feats = when (d) {
            "cover" -> listOf("cover-open-close", "cover-position")
            "climate" -> listOf("target-temperature", "climate-hvac-modes")
            "media_player" -> listOf("media-player-playback", "media-player-volume-slider")
            "fan", "valve", "lock" -> listOf("toggle")
            // ab 3.3.5b2 (#66): Bedienung wie HA-Dialoge über vorhandene Kachel-Funktionen
            "humidifier" -> listOf("humidifier-toggle", "target-humidity", "humidifier-modes")
            "water_heater" -> listOf("target-temperature", "water-heater-operation-modes")
            "alarm_control_panel" -> listOf("alarm-modes")
            "lawn_mower" -> listOf("lawn-mower-commands")
            "timer" -> listOf("timer-actions")
            "update" -> listOf("update-actions")
            "script" -> listOf("toggle")
            else -> emptyList()
        }
        for (t in feats) {
            Features.create(JSONObject().put("type", t), id, p, p.scope)?.let {
                content.addView(it, LinearLayout.LayoutParams(MATCH, ctx.dpi(52)).apply { topMargin = ctx.dpi(14) })
            }
        }
        if (d !in HIDE_DEFAULT) attributes(p, id, content)
    }

    /** ha-more-info-state-header: Zustand 36 px, darunter „vor x Minuten“ (16 medium). */
    private fun stateHeader(p: Panel, id: String): View {
        val ctx = p.act
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val small = MoreInfoControls.smallScreen(ctx)  // ab 2.52b4 (#39): kompakter auf 480 × 480
        val state = TextView(ctx).apply { setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (small) 28f else 36f); setTextColor(C.TEXT); gravity = Gravity.CENTER }
        val time = TextView(ctx).apply {
            haFont("l", 16f); setTextColor(C.TEXT); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, ctx.dpi(4), 0, ctx.dpi(4))
        }
        col.addView(state); col.addView(time, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = ctx.dpi(if (small) 8 else 20) })
        // Abdeckung (HA 2026.12): Ziehen/Anforderung überschreiben Zustand und Zeile darunter
        CoverMoreInfo.header = Triple(id, state, time)
        p.bind(id) {
            val st = p.state(id)
            state.text = MoreInfoDomains.headerText(id, st) ?: Ha.stateText(id, st)
            // Skript: HA changedOverride = last_triggered
            val lt = if (Ha.domain(id) == "script") st?.attrs?.optString("last_triggered")?.takeIf { it.isNotEmpty() && it != "null" }
                ?.let { HaTime.parseMs(it)?.let { ms -> ms / 1000.0 } } else null
            time.text = (lt ?: st?.lc)?.takeIf { it > 0 }?.let { TodoListCard.relative(Instant.ofEpochMilli((it * 1000).toLong()).atZone(ZoneId.systemDefault())) } ?: ""
        }
        return col
    }

    /** ha-attributes als aufklappbarer Abschnitt „Attribute“ (zu Beginn zu). */
    private fun attributes(p: Panel, id: String, content: LinearLayout) {
        val ctx = p.act
        val attrs = p.state(id)?.attrs ?: return
        val keys = attrs.keys().asSequence().filter { it !in HIDDEN_ATTRS }.toList()
        if (keys.isEmpty()) return
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, ctx.dpi(4), 0, 0) }
        val arrow = IconView(ctx, 24, false).apply { set("mdi:chevron-down", C.TEXT, false) }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48)
            addView(TextView(ctx).apply { text = I18n.s(R.string.mi_attributes); haFont("m", 14f); setTextColor(C.TEXT)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(arrow)
            setOnClickListener {
                val open = box.visibility != View.VISIBLE
                box.visibility = if (open) View.VISIBLE else View.GONE
                arrow.set(if (open) "mdi:chevron-up" else "mdi:chevron-down", C.TEXT, false)
            }
        }
        content.addView(head, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.space(4) })
        content.addView(box, LinearLayout.LayoutParams(MATCH, WRAP))
        for (k in keys.sorted()) {
            val v = attrs.opt(k)
            val text = when (v) {
                is JSONArray -> (0 until v.length()).joinToString(", ") { v.opt(it).toString() }
                is JSONObject -> v.toString()
                null, JSONObject.NULL -> "—"
                is Boolean -> I18n.s(if (v) R.string.yes else R.string.no)
                else -> Registry.translateAttr(id, k, v.toString()) ?: (v as? String)?.let { HaTime.attributeDisplay(it) } ?: v.toString()
            }
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, ctx.dpi(6), 0, ctx.dpi(6)) }
            row.addView(TextView(ctx).apply { this.text = k.replace('_', ' ').replaceFirstChar { it.uppercase(I18n.locale) }; setTextColor(C.TEXT); haFont("m", 14f) },
                LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(TextView(ctx).apply { this.text = text; setTextColor(C.TEXT); haFont("m", 14f); gravity = Gravity.END },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = ctx.dpi(8) })
            box.addView(row)
        }
    }

    /** LinearLayout mit Höchsthöhe (Unterblatt: 90 % des Bildschirms). */
    /** ADAPTIVE_DIALOG_MEDIA_QUERY „(max-width: 870px), (max-height: 500px)“ → Unterblatt, sonst Dialog (HP-024). */
    fun isDialogMode(cssWidth: Float, cssHeight: Float): Boolean = cssWidth > 870f && cssHeight > 500f

    /**
     * Unterblatt nach unten ziehen (HP-027): folgt dem Finger, schließt ab einem Viertel der Höhe oder schnellem Wurf
     * (> 1000 px/s), sonst federt es zurück. Nur nach unten; ein Tippen ohne Bewegung bleibt ein Tippen.
     */
    private class SheetDrag(private val sheet: View, private val close: () -> Unit) : View.OnTouchListener {
        private var y0 = 0f
        private var dragging = false
        private var vt: android.view.VelocityTracker? = null

        override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
            val slop = android.view.ViewConfiguration.get(v.context).scaledTouchSlop
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    y0 = e.rawY; dragging = false
                    vt?.recycle(); vt = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
                    sheet.animate().cancel()
                    return true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    val dy = e.rawY - y0
                    if (!dragging && dy > slop) dragging = true
                    if (dragging) sheet.translationY = dy.coerceAtLeast(0f)
                    return true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val vy = vt?.yVelocity ?: 0f
                    vt?.recycle(); vt = null
                    if (!dragging) return false
                    dragging = false
                    val h = sheet.height.coerceAtLeast(1)
                    if (e.actionMasked == android.view.MotionEvent.ACTION_UP && (sheet.translationY > h / 4f || vy > 1000f)) {
                        sheet.animate().translationY(h.toFloat()).setDuration(150).withEndAction { close() }.start()
                    } else sheet.animate().translationY(0f).setDuration(150).start()
                    return true
                }
            }
            return false
        }
    }

    private class MaxHeight(ctx: Context, private val max: Int) : LinearLayout(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // ab 2.52b4 (#39): nie höher als der Platz, den das Fenster wirklich gibt (sonst wird der untere Teil abgeschnitten
            // und die Rollo-Anpassung misst gegen eine zu große Höhe)
            val avail = MeasureSpec.getSize(heightMeasureSpec)
            val h = if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && avail > 0) minOf(max, avail) else max
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        }
    }
}
