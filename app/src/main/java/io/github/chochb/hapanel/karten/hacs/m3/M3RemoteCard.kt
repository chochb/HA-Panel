package io.github.chochb.hapanel

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * m3-remote-card (src/m3-remote-card.ts + shared/remote-profiles.ts + shared/remote-dpad.ts): Kopf (Symbol 44, Power 44
 * rund 22 → an 16), Jetzt läuft (52/18, Tönung 11 %, Bild 34/12, Knopf 34/13, Fortschritt 2), Steuerung: Lautstärke-Wippe
 * (52 breit, Enden 52, Mitte 46, Radien 26/10, stumm rot 16), Ring-D-Pad (168, innen 37/84, Sektor 82°, OK 62/168 → 20),
 * rechte Spalte (Kanal-Wippe / Assistent 56 / eigene Knöpfe 46), Funktionsreihe (5 × 46/23 → 13), Transport, Ziffernblock
 * (3 Spalten, 52 hoch), Apps (Chips 34/17 bzw. Kacheln 5 Spalten, Marken-Farben, aktiv umrandet). Profile je Integration.
 */
object M3RemoteCard : CardType {
    override val types = setOf("custom:m3-remote-card")
    override val specs = mapOf("custom:m3-remote-card" to """{"keys": ["accent_color", "active_fill", "animation", "app_style", "apps", "art_mode", "assistant_timeout", "card_background", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "dpad_size", "entity", "fold_when_idle", "function_buttons", "glass_background", "haptics", "icon", "key_overrides", "keyboard_control", "max_apps", "media_entity", "name", "power_entity", "power_toggle", "profile", "radius", "repeat_interval", "right_buttons", "right_column", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_apps", "show_now_playing", "show_numpad", "show_rocker_labels", "show_transport", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    class Bind(val command: String? = null, val service: String? = null, val domain: String? = null, val data: JSONObject? = null)
    private fun cmd(c: String) = Bind(command = c)
    private fun svc(s: String) = Bind(service = s)
    private fun dom(d: String, s: String, k: String, v: String) = Bind(service = s, domain = d, data = JSONObject().put(k, v))
    private fun digits(f: (Int) -> Bind) = (0..9).associate { "digit_$it" to f(it) }

    private val SAMSUNG = mapOf("up" to cmd("KEY_UP"), "down" to cmd("KEY_DOWN"), "left" to cmd("KEY_LEFT"), "right" to cmd("KEY_RIGHT"), "ok" to cmd("KEY_ENTER"),
        "back" to cmd("KEY_RETURN"), "home" to cmd("KEY_HOME"), "menu" to cmd("KEY_MENU"), "info" to cmd("KEY_INFO"), "more" to cmd("KEY_MORE"), "exit" to cmd("KEY_EXIT"),
        "guide" to cmd("KEY_GUIDE"), "source" to cmd("KEY_SOURCE"), "volume_up" to svc("volume_up"), "volume_down" to svc("volume_down"), "mute" to svc("volume_mute"),
        "channel_up" to cmd("KEY_CHUP"), "channel_down" to cmd("KEY_CHDOWN"), "channel_list" to cmd("KEY_CH_LIST"), "play_pause" to cmd("KEY_PLAY_PAUSE"),
        "play" to svc("media_play"), "pause" to svc("media_pause"), "stop" to svc("media_stop"), "rewind" to cmd("KEY_REWIND"), "fast_forward" to cmd("KEY_FF"),
        "previous" to svc("media_previous_track"), "next" to svc("media_next_track"), "dash" to cmd("KEY_MINUS"), "enter" to cmd("KEY_ENTER")) + digits { cmd("KEY_$it") }
    private val ANDROID = mapOf("up" to cmd("DPAD_UP"), "down" to cmd("DPAD_DOWN"), "left" to cmd("DPAD_LEFT"), "right" to cmd("DPAD_RIGHT"), "ok" to cmd("DPAD_CENTER"),
        "back" to cmd("BACK"), "home" to cmd("HOME"), "menu" to cmd("MENU"), "settings" to cmd("SETTINGS"), "info" to cmd("INFO"), "volume_up" to cmd("VOLUME_UP"),
        "volume_down" to cmd("VOLUME_DOWN"), "mute" to cmd("VOLUME_MUTE"), "channel_up" to cmd("CHANNEL_UP"), "channel_down" to cmd("CHANNEL_DOWN"),
        "play_pause" to cmd("MEDIA_PLAY_PAUSE"), "play" to cmd("MEDIA_PLAY"), "pause" to cmd("MEDIA_PAUSE"), "stop" to cmd("MEDIA_STOP"), "rewind" to cmd("MEDIA_REWIND"),
        "fast_forward" to cmd("MEDIA_FAST_FORWARD"), "previous" to cmd("MEDIA_PREVIOUS"), "next" to cmd("MEDIA_NEXT"), "assistant" to cmd("SEARCH"), "enter" to cmd("ENTER")) + digits { cmd("$it") }
    private fun wb(b: String) = dom("webostv", "button", "button", b)
    private val WEBOS = mapOf("up" to wb("UP"), "down" to wb("DOWN"), "left" to wb("LEFT"), "right" to wb("RIGHT"), "ok" to wb("ENTER"), "back" to wb("BACK"),
        "home" to wb("HOME"), "menu" to wb("MENU"), "info" to wb("INFO"), "exit" to wb("EXIT"), "channel_up" to wb("CHANNELUP"), "channel_down" to wb("CHANNELDOWN"),
        "volume_up" to svc("volume_up"), "volume_down" to svc("volume_down"), "mute" to svc("volume_mute"), "play_pause" to svc("media_play_pause"),
        "previous" to svc("media_previous_track"), "next" to svc("media_next_track"))
    private val APPLETV = mapOf("up" to cmd("up"), "down" to cmd("down"), "left" to cmd("left"), "right" to cmd("right"), "ok" to cmd("select"), "back" to cmd("menu"),
        "home" to cmd("home"), "menu" to cmd("home_hold"), "volume_up" to cmd("volume_up"), "volume_down" to cmd("volume_down"), "play_pause" to cmd("play_pause"),
        "play" to cmd("play"), "pause" to cmd("pause"), "stop" to cmd("stop"), "rewind" to cmd("skip_backward"), "fast_forward" to cmd("skip_forward"),
        "previous" to cmd("previous"), "next" to cmd("next"), "settings" to cmd("top_menu"))
    private fun kd(m: String) = dom("kodi", "call_method", "method", m)
    private val KODI = mapOf("up" to kd("Input.Up"), "down" to kd("Input.Down"), "left" to kd("Input.Left"), "right" to kd("Input.Right"), "ok" to kd("Input.Select"),
        "back" to kd("Input.Back"), "home" to kd("Input.Home"), "info" to kd("Input.Info"), "menu" to kd("Input.ContextMenu"), "volume_up" to svc("volume_up"),
        "volume_down" to svc("volume_down"), "mute" to svc("volume_mute"), "play_pause" to svc("media_play_pause"), "stop" to svc("media_stop"),
        "previous" to svc("media_previous_track"), "next" to svc("media_next_track"))
    private val GENERIC = mapOf("volume_up" to svc("volume_up"), "volume_down" to svc("volume_down"), "mute" to svc("volume_mute"), "play_pause" to svc("media_play_pause"),
        "play" to svc("media_play"), "pause" to svc("media_pause"), "stop" to svc("media_stop"), "previous" to svc("media_previous_track"), "next" to svc("media_next_track"))
    private val KEYS = mapOf("generic" to GENERIC, "samsung" to SAMSUNG, "google_tv" to ANDROID, "lg_webos" to WEBOS, "appletv" to APPLETV, "kodi" to KODI)

    class Defaults(val icon: String, val right: String, val nowPlaying: Boolean, val transport: Boolean, val apps: String, val fn: List<String>, val text: Boolean)
    private val FN_STD = listOf("back", "home", "menu", "info", "more"); private val FN_TV = listOf("back", "home", "rewind", "fast_forward", "settings")
    private val DEFAULTS = mapOf(
        "generic" to Defaults("mdi:television", "none", true, true, "chips", FN_STD, false),
        "samsung" to Defaults("mdi:television", "channel", false, true, "chips", FN_STD, false),
        "google_tv" to Defaults("mdi:android", "assistant", true, false, "tiles", FN_TV, true),
        "lg_webos" to Defaults("mdi:television", "channel", false, true, "chips", listOf("back", "home", "menu", "info", "exit"), false),
        "appletv" to Defaults("mdi:apple", "none", true, false, "tiles", FN_TV, false),
        "kodi" to Defaults("mdi:play-box-outline", "none", true, true, "chips", FN_STD, false))
    private val ICONS = mapOf("up" to "mdi:chevron-up", "down" to "mdi:chevron-down", "left" to "mdi:chevron-left", "right" to "mdi:chevron-right", "ok" to "mdi:circle-small",
        "back" to "mdi:arrow-u-left-top", "home" to "mdi:home-outline", "menu" to "mdi:menu", "info" to "mdi:information-outline", "more" to "mdi:dots-vertical",
        "settings" to "mdi:cog-outline", "exit" to "mdi:close", "guide" to "mdi:table-of-contents", "volume_up" to "mdi:plus", "volume_down" to "mdi:minus",
        "mute" to "mdi:volume-high", "channel_up" to "mdi:chevron-up", "channel_down" to "mdi:chevron-down", "channel_list" to "mdi:format-list-bulleted",
        "play_pause" to "mdi:play-pause", "play" to "mdi:play", "pause" to "mdi:pause", "stop" to "mdi:stop", "rewind" to "mdi:rewind-10",
        "fast_forward" to "mdi:fast-forward-10", "previous" to "mdi:skip-previous", "next" to "mdi:skip-next", "assistant" to "mdi:microphone",
        "keyboard" to "mdi:keyboard-outline", "source" to "mdi:import", "dash" to "mdi:minus", "enter" to "mdi:keyboard-return") + (0..9).associate { "digit_$it" to "mdi:numeric-$it" }
    private val APP_COLORS = mapOf("netflix" to "#e50914", "youtube" to "#ff0033", "youtube music" to "#ff0033", "prime video" to "#00a8e1", "prime" to "#00a8e1",
        "amazon prime video" to "#00a8e1", "disney+" to "#5a6fe8", "disney" to "#5a6fe8", "spotify" to "#1db954", "apple tv" to "#b8c4c9", "apple tv+" to "#b8c4c9",
        "ard" to "#1c6ecc", "zdf" to "#fa7d19", "zdf mediathek" to "#fa7d19", "ardmediathek" to "#1c6ecc", "twitch" to "#9146ff", "plex" to "#e5a00d",
        "kodi" to "#5dcaa5", "dazn" to "#8ce800", "wow" to "#7b2cbf", "magentatv" to "#e20074")

    fun profileForPlatform(pl: String?) = when (pl) { "samsungtv" -> "samsung"; "androidtv_remote" -> "google_tv"; "webostv" -> "lg_webos"; "apple_tv" -> "appletv"; "kodi" -> "kodi"; else -> "generic" }
    fun platformFromName(e: String): String? = when {
        Regex("samsung", RegexOption.IGNORE_CASE).containsMatchIn(e) -> "samsungtv"; Regex("appletv|apple_tv", RegexOption.IGNORE_CASE).containsMatchIn(e) -> "apple_tv"
        Regex("kodi", RegexOption.IGNORE_CASE).containsMatchIn(e) -> "kodi"; Regex("webos|lg_", RegexOption.IGNORE_CASE).containsMatchIn(e) -> "webostv"
        Regex("android|google_?tv|shield|chromecast|nvidia|onn", RegexOption.IGNORE_CASE).containsMatchIn(e) -> "androidtv_remote"; else -> null }
    fun meaningfulAppName(raw: String?): String? { val n = raw?.trim()?.ifEmpty { null } ?: return null
        if (Regex("^default media receiver$", RegexOption.IGNORE_CASE).matches(n)) return null
        if (Regex("^[a-z0-9_]+(\\.[a-z0-9_]+){2,}$", RegexOption.IGNORE_CASE).matches(n)) return null
        return n }
    fun fmtPos(sec: Double?): String { if (sec == null || sec.isNaN() || sec < 0) return "–"; val t = sec.toLong(); val s = t % 60; val m = (t / 60) % 60; val h = t / 3600
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s) }
    private val platforms = HashMap<String, String>()

    private fun gray(a: Float) = Color.argb((a * 255).toInt(), 128, 128, 128)

    /** Ein Knopf, der sich beim Drücken umformt (Radius/Fläche) und optional wiederholt. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    class Key(ctx: Context, private val radii: FloatArray, private val pressedR: Float?, private val bgOff: Int, private val bgOn: Int, private val fgOff: Int, private val fgOn: Int,
              icon: String?, label: String?, iconDp: Int, textSp: Float, private val repeat: Long?, private val enabled: Boolean, private val onSend: () -> Unit) : FrameLayout(ctx) {
        private val bg = GradientDrawable()
        private val iv = icon?.let { IconView(ctx, iconDp, false).apply { gravity = Gravity.CENTER; set(it, fgOff, false) } }
        private val tv = label?.let { M3.text(ctx, textSp, 600, fgOff).apply { text = it; gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END } }
        private var rep: Runnable? = null
        init {
            background = bg; setRadii(false); bg.setColor(bgOff)
            iv?.let { addView(it, LayoutParams(-2, -2, Gravity.CENTER)) }; tv?.let { addView(it, LayoutParams(-2, -2, Gravity.CENTER)) }
            if (!enabled) alpha = 0.35f
            setOnTouchListener { _, e -> if (!enabled) return@setOnTouchListener true
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { show(true); if (repeat != null) { fire(); val r = object : Runnable { override fun run() { fire(); postDelayed(this, repeat) } }; rep = r; postDelayed(r, 400) } }
                    MotionEvent.ACTION_UP -> { val inside = e.x >= 0 && e.y >= 0 && e.x <= width && e.y <= height; stop(); if (repeat == null && inside) fire() }
                    MotionEvent.ACTION_CANCEL -> stop()
                    MotionEvent.ACTION_MOVE -> if (e.x < -20 || e.y < -20 || e.x > width + 20 || e.y > height + 20) stop()
                }; true }
        }
        private fun fire() { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onSend() }
        private fun stop() { rep?.let { removeCallbacks(it) }; rep = null; show(false) }
        private fun setRadii(pr: Boolean) { val d = resources.displayMetrics.density
            if (pr && pressedR != null) bg.cornerRadius = pressedR * d
            else bg.cornerRadii = floatArrayOf(radii[0] * d, radii[0] * d, radii[1] * d, radii[1] * d, radii[2] * d, radii[2] * d, radii[3] * d, radii[3] * d) }
        private fun show(pr: Boolean) { setRadii(pr); bg.setColor(if (pr) bgOn else bgOff); iv?.setTextColor(if (pr) fgOn else fgOff); tv?.setTextColor(if (pr) fgOn else fgOff); invalidate() }
    }

    /** Ring-D-Pad: vier Sektoren (82°), Pfeile auf mittlerem Radius, OK-Kreis 62/168 → Squircle 20 beim Drücken. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    class Dpad(ctx: Context, private val sizeDp: Int, private val accent: Int, private val ink: Int, private val can: (String) -> Boolean, private val send: (String) -> Unit) : FrameLayout(ctx) {
        private val dirs = listOf("up" to -90f, "right" to 0f, "down" to 90f, "left" to 180f)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val okPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        private val okText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; textAlign = Paint.Align.CENTER; typeface = Theme.typeface(700) }
        private var pressed: String? = null
        private val arrows = HashMap<String, IconView>()
        private var rep: Runnable? = null
        init {
            setWillNotDraw(false)
            val d = resources.displayMetrics.density; val size = sizeDp * d; val outer = size / 2; val inner = outer * 37f / 84f; val mid = (inner + outer) / 2
            for ((k, a) in dirs) { val iv = IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set(ICONS.getValue(k), C.TEXT, false); if (!can(k)) alpha = 0.35f }
                arrows[k] = iv; val r = Math.toRadians(a.toDouble()); val x = outer + mid * Math.cos(r).toFloat(); val y = outer + mid * Math.sin(r).toFloat(); val bs = (34 * d).toInt()
                addView(iv, LayoutParams(bs, bs).apply { leftMargin = (x - bs / 2).toInt(); topMargin = (y - bs / 2).toInt() }) }
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { val k = hit(e.x, e.y) ?: return@setOnTouchListener false; if (!can(k)) return@setOnTouchListener true
                        set(k); performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (k != "ok") { send(k); val r = object : Runnable { override fun run() { send(k); postDelayed(this, 250) } }; rep = r; postDelayed(r, 400) } }
                    MotionEvent.ACTION_UP -> { val k = pressed; release(); if (k == "ok" && hit(e.x, e.y) == "ok") send("ok") }
                    MotionEvent.ACTION_CANCEL -> release()
                }; true }
        }
        private fun hit(x: Float, y: Float): String? { val d = resources.displayMetrics.density; val c = sizeDp * d / 2; val dx = x - c; val dy = y - c; val r = Math.hypot(dx.toDouble(), dy.toDouble())
            if (r <= Math.round(sizeDp * 62f / 168f) * d / 2) return "ok"
            if (r > c + 8 * d) return null
            val a = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble()))
            return when { a >= -135 && a < -45 -> "up"; a >= -45 && a < 45 -> "right"; a >= 45 && a < 135 -> "down"; else -> "left" } }
        private fun set(k: String?) { pressed = k; arrows.forEach { (n, v) -> v.setTextColor(if (n == k) ink else C.TEXT) }; invalidate() }
        private fun release() { rep?.let { removeCallbacks(it) }; rep = null; set(null) }
        override fun onMeasure(w: Int, h: Int) { val s = (sizeDp * resources.displayMetrics.density).toInt(); super.onMeasure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY)) }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val size = sizeDp * d; val cx = size / 2; val outer = size / 2; val inner = outer * 37f / 84f; val sweep = 82f
            val ro = RectF(cx - outer, cx - outer, cx + outer, cx + outer); val ri = RectF(cx - inner, cx - inner, cx + inner, cx + inner)
            for ((k, a) in dirs) { val p = Path(); p.arcTo(ro, a - sweep / 2, sweep); p.arcTo(ri, a + sweep / 2, -sweep); p.close()
                paint.color = if (pressed == k) accent else Color.argb((0.16f * 255).toInt(), 128, 128, 128); c.drawPath(p, paint) }
            val ok = Math.round(sizeDp * 62f / 168f) * d * (if (pressed == "ok") 0.94f else 1f); val h = ok / 2
            val rr = if (pressed == "ok") 20 * d else h
            c.drawRoundRect(RectF(cx - h, cx - h, cx + h, cx + h), rr, rr, okPaint)
            okText.textSize = 15 * d; c.drawText("OK", cx, cx - (okText.descent() + okText.ascent()) / 2, okText)
        }
    }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        fun t(k: String) = M3.t(ctx, k)
        val entity = M3.str(card, "entity") ?: return M3.text(ctx, 13f, 400).apply { text = "entity?" }
        fun counterpart(prefix: String): String? { val c = prefix + entity.substringAfter('.'); return if (p.state(c) != null) c else null }
        fun remoteId(): String? = when { entity.startsWith("remote.") -> entity; M3.str(card, "media_entity") != null && !entity.startsWith("media_player.") -> entity; else -> counterpart("remote.") }
        fun mediaId(): String? = M3.str(card, "media_entity") ?: if (entity.startsWith("media_player.")) entity else counterpart("media_player.")
        fun profile(): String = M3.str(card, "profile")?.takeIf { it in DEFAULTS } ?: profileForPlatform(platforms[entity] ?: platformFromName(entity))
        val overrides = card.optJSONObject("key_overrides")
        fun binding(k: String): Bind? = overrides?.optJSONObject(k)?.let { o -> Bind(M3.str(o, "command"), M3.str(o, "service"), M3.str(o, "domain"), o.optJSONObject("data")) } ?: KEYS.getValue(profile())[k]
        fun muted() = mediaId()?.let { p.state(it) }?.attrs?.optBoolean("is_volume_muted") == true
        fun resolve(k: String): Triple<String, JSONObject, JSONObject>? { val b = binding(k) ?: return null; val rm = remoteId(); val md = mediaId()
            if (b.command != null) { rm ?: return null; return Triple("remote.send_command", JSONObject().put("entity_id", rm), JSONObject().put("command", b.command)) }
            val s = b.service ?: return null; val d = b.domain ?: "media_player"; val target = (if (d == "media_player") md else md ?: rm) ?: return null
            val data = JSONObject(); b.data?.let { o -> o.keys().forEach { data.put(it, o.get(it)) } }
            if (k == "mute" && s == "volume_mute") data.put("is_volume_muted", !muted())
            return Triple("$d.$s", JSONObject().put("entity_id", target), data) }
        fun can(k: String) = binding(k)?.let { b -> if (b.command != null) remoteId() != null else b.service != null && (if ((b.domain ?: "media_player") == "media_player") mediaId() != null else (mediaId() ?: remoteId()) != null) } ?: false
        fun send(k: String) { val (s, tg, d) = resolve(k) ?: return; p.call(s, tg, d) }
        fun hasF(sf: Int, bit: Int) = sf and bit == bit

        lateinit var render: () -> Unit
        var lastPic: String? = null
        val artImg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        render = render@{
            f.removeAllViews()
            val rm = remoteId(); val md = mediaId(); val prof = profile(); val def = DEFAULTS.getValue(prof)
            val ms = md?.let { p.state(it) }; val rs = rm?.let { p.state(it) }
            if (ms == null && rs == null && p.state(entity) == null) { f.add(M3.text(ctx, 13f, 400).apply { text = entity; alpha = 0.6f }); return@render }
            val witness = listOfNotNull(rs?.state, ms?.state)
            val on = M3.str(card, "power_entity")?.let { p.state(it)?.state == "on" } ?: witness.any { it != "unavailable" && it != "unknown" && it != "off" && it != "standby" }
            val unavailable = (rm == null && md == null) || witness.isEmpty() || witness.all { it == "unavailable" }
            val accent = M3.color(card.opt("accent_color")) ?: C.PRIMARY; val ink = M3.on(accent)
            val sf = ms?.attrs?.optInt("supported_features") ?: 0; val keys = KEYS.getValue(prof)
            val capSend = rm != null || keys["up"]?.domain != null
            val capVol = hasF(sf, 1024) || hasF(sf, 4) || (rm != null && keys["volume_up"]?.command != null)
            val capPower = hasF(sf, 256) || hasF(sf, 128) || rm != null
            // Kopf
            val app = meaningfulAppName(ms?.attrs?.optString("app_name")?.ifEmpty { null } ?: ms?.attrs?.optString("source")?.ifEmpty { null })
            val sub = if (unavailable) t("remote_unavailable") else if (on) (if (app != null) "${t("remote_on")} · $app" else t("remote_on")) else t("remote_off")
            val name = M3.str(card, "name") ?: ms?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: rs?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: "Remote"
            val head = M3Header(ctx, 44, 16f, 24)
            head.bind(M3.str(card, "icon") ?: def.icon, accent, 11f, name, sub)
            head.sub.setTextColor(accent); head.sub.alpha = 1f; head.sub.typeface = Theme.typeface(500)
            head.swatchBg.setColor(M3.tint(accent, 11f)); head.icon.setTextColor(accent)
            if (capPower) {
                fun power(onNow: Boolean) { val pe = M3.str(card, "power_entity")
                    if (pe != null) { p.call("${pe.substringBefore('.')}.${if (onNow) "turn_on" else "turn_off"}", JSONObject().put("entity_id", pe)); return }
                    val tg = rm ?: md ?: return; p.call("${tg.substringBefore('.')}.${if (onNow) "turn_on" else "turn_off"}", JSONObject().put("entity_id", tg)) }
                if (card.optBoolean("power_toggle", true) == false) {
                    head.right.addView(Key(ctx, FloatArray(4) { 16f }, null, accent, accent, ink, ink, "mdi:power", null, 22, 0f, null, true) { power(true) }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                    head.right.addView(Key(ctx, FloatArray(4) { 22f }, null, gray(0.18f), gray(0.18f), C.TEXT, C.TEXT, "mdi:power-off", null, 22, 0f, null, true) { power(false) }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginStart = ctx.dpi(6) })
                } else {
                    val r = if (on) 16f else 22f; val bg = if (on) accent else gray(0.18f); val fg = if (on) ink else C.TEXT
                    head.right.addView(Key(ctx, FloatArray(4) { r }, null, bg, bg, fg, fg, "mdi:power", null, 22, 0f, null, true) {
                        if (M3.bool(card, "art_mode", false) && on && rm != null) p.call("remote.send_command", JSONObject().put("entity_id", rm), JSONObject().put("command", "KEY_POWER")) else power(!on) },
                        LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                }
            }
            f.add(head)
            // Jetzt läuft
            val title = ms?.attrs?.optString("media_title")?.ifEmpty { null }
            if (card.optBoolean("show_now_playing", def.nowPlaying) && on && ms != null && title != null) {
                val a = ms.attrs; val dur = a.optDouble("media_duration", Double.NaN)
                var pos = a.optDouble("media_position", Double.NaN)
                if (!pos.isNaN() && ms.state == "playing") a.optString("media_position_updated_at").takeIf { it.isNotEmpty() }?.let { u ->
                    try { val since = (System.currentTimeMillis() - java.time.OffsetDateTime.parse(u).toInstant().toEpochMilli()) / 1000.0; if (since >= 0) pos += since } catch (e: Exception) {} }
                if (!pos.isNaN() && !dur.isNaN() && dur > 0) pos = Math.min(pos, dur)
                val npApp = meaningfulAppName(a.optString("app_name").ifEmpty { a.optString("media_artist").ifEmpty { a.optString("source") } })
                val hasProg = !pos.isNaN() && !dur.isNaN() && dur > 0
                val meta = listOfNotNull(npApp, if (hasProg) "${fmtPos(pos)} / ${fmtPos(dur)}" else null).joinToString(" · ")
                val tint = M3.tint(accent, 11f)
                f.add(FrameLayout(ctx).apply { background = M3.rounded(tint, 18f, ctx); clipToOutline = true; minimumHeight = ctx.dpi(52)
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(9), ctx.dpi(9), ctx.dpi(9), ctx.dpi(9))
                        val pic = a.optString("entity_picture_local").ifEmpty { a.optString("entity_picture") }.takeIf { it.isNotEmpty() && it != "null" }
                        addView(FrameLayout(ctx).apply { background = M3.rounded(gray(0.2f), 12f, ctx); clipToOutline = true
                            if (pic != null) { (artImg.parent as? android.view.ViewGroup)?.removeView(artImg); addView(artImg, FrameLayout.LayoutParams(-1, -1))
                                if (pic != lastPic) { lastPic = pic; Images.load(pic, artImg, ctx.dpi(68)) { } } }
                            else addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set(def.icon, accent, false) }, FrameLayout.LayoutParams(-1, -1)) },
                            LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { marginEnd = ctx.dpi(10) })
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(M3.text(ctx, 12f, 600).apply { text = title; ellipsize = android.text.TextUtils.TruncateAt.END })
                            addView(M3.text(ctx, 10f, 400).apply { text = meta; alpha = 0.5f; ellipsize = android.text.TextUtils.TruncateAt.END }) }, LinearLayout.LayoutParams(0, -2, 1f))
                        if (can("play_pause")) addView(Key(ctx, FloatArray(4) { 13f }, null, accent, accent, ink, ink, if (ms.state == "playing") "mdi:pause" else "mdi:play", null, 19, 0f, null, true) { send("play_pause") },
                            LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { marginStart = ctx.dpi(10) })
                    }, FrameLayout.LayoutParams(-1, -2))
                    if (hasProg) { addView(View(ctx).apply { setBackgroundColor(gray(0.25f)) }, FrameLayout.LayoutParams(-1, ctx.dpi(2), Gravity.BOTTOM))
                        addView(View(ctx).apply { setBackgroundColor(accent); pivotX = 0f; scaleX = (pos / dur).toFloat().coerceIn(0f, 1f) }, FrameLayout.LayoutParams(-1, ctx.dpi(2), Gravity.BOTTOM)) }
                    alpha = if (!on) 0.5f else 1f })
            }
            // Körper
            val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; alpha = if (unavailable) 0.3f else if (!on) 0.5f else 1f }
            fun gapLp(h: Int) = LinearLayout.LayoutParams(-1, h).apply { if (body.childCount > 0) topMargin = ctx.dpi(10) }
            val keyBg = gray(0.16f)
            fun rocker(up: String, down: String, midIcon: String, midKey: String, label: String, isMute: Boolean) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                val mutedNow = isMute && muted()
                addView(Key(ctx, floatArrayOf(26f, 26f, 10f, 10f), null, keyBg, accent, C.TEXT, ink, ICONS.getValue(up), null, 20, 0f, card.optLong("repeat_interval", 250), can(up)) { send(up) }, LinearLayout.LayoutParams(-1, ctx.dpi(52)))
                val mBg = if (mutedNow) 0xFFE57368.toInt() else keyBg; val mFg = if (mutedNow) 0xFF1C1C1C.toInt() else C.TEXT; val mr = if (mutedNow) 16f else 10f
                addView(Key(ctx, FloatArray(4) { mr }, null, mBg, accent, mFg, ink, if (isMute) (if (mutedNow) "mdi:volume-off" else "mdi:volume-high") else midIcon, null, 20, 0f, null, can(midKey)) { send(midKey) },
                    LinearLayout.LayoutParams(-1, ctx.dpi(46)).apply { topMargin = ctx.dpi(4) })
                addView(Key(ctx, floatArrayOf(10f, 10f, 26f, 26f), null, keyBg, accent, C.TEXT, ink, ICONS.getValue(down), null, 20, 0f, card.optLong("repeat_interval", 250), can(down)) { send(down) },
                    LinearLayout.LayoutParams(-1, ctx.dpi(52)).apply { topMargin = ctx.dpi(4) })
                if (card.optBoolean("show_rocker_labels", true)) addView(M3.text(ctx, 8f, 400).apply { text = label; alpha = 0.45f; letterSpacing = 0.08f }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dpi(6) }) }
            fun spacer() = View(ctx)
            val controls = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            controls.addView(if (capVol) rocker("volume_up", "volume_down", "", "mute", "VOL", true) else spacer(), LinearLayout.LayoutParams(ctx.dpi(52), -2))
            controls.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            val dsize = card.optInt("dpad_size", 168).coerceIn(140, 220)
            if (capSend && can("ok")) controls.addView(Dpad(ctx, dsize, accent, ink, { can(it) }, { send(it) }), LinearLayout.LayoutParams(ctx.dpi(dsize), ctx.dpi(dsize)))
            else controls.addView(M3.text(ctx, 11f, 400).apply { text = t("remote_no_dpad"); alpha = 0.5f; gravity = Gravity.CENTER; setPadding(ctx.dpi(8), ctx.dpi(20), ctx.dpi(8), ctx.dpi(20)) })
            controls.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            val rcMode = card.optString("right_column", "auto").let { if (it == "auto") def.right else it }
            fun sideBtn(icon: String, onTap: () -> Unit) = Key(ctx, FloatArray(4) { 16f }, 10f, keyBg, keyBg, C.TEXT, C.TEXT, icon, null, 20, 0f, null, true, onTap)
            val right: View = when (rcMode) {
                "channel" -> if (can("channel_up")) rocker("channel_up", "channel_down", ICONS.getValue("channel_list"), "channel_list", "CH", false) else spacer()
                "assistant" -> { val canA = can("assistant"); val canSrc = can("source")
                    if (!canA && !canSrc) spacer() else LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        if (canA) addView(Key(ctx, FloatArray(4) { 28f }, 18f, keyBg, 0xFF4285F4.toInt(), C.TEXT, Color.WHITE, ICONS.getValue("assistant"), null, 24, 0f, null, true) { send("assistant") }, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)))
                        if (canSrc) addView(sideBtn(ICONS.getValue("source")) { send("source") }, LinearLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46)).apply { topMargin = ctx.dpi(6) }) } }
                "custom" -> { val bs = card.optJSONArray("right_buttons"); if (bs == null || bs.length() == 0) spacer() else LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    for (i in 0 until bs.length()) { val b = bs.optJSONObject(i) ?: continue; val k = M3.str(b, "key")
                        addView(sideBtn(M3.str(b, "icon") ?: k?.let { ICONS[it] } ?: "mdi:gesture-tap-button") { b.optJSONObject("action")?.let { M3.run(p, it, md ?: rm, card = card) } ?: k?.let { send(it) } },
                            LinearLayout.LayoutParams(ctx.dpi(46), ctx.dpi(46)).apply { if (i > 0) topMargin = ctx.dpi(6) }) } } }
                else -> spacer()
            }
            controls.addView(right, LinearLayout.LayoutParams(ctx.dpi(52), -2))
            body.addView(controls, gapLp(-2))
            // Funktionsreihe
            val fnBtns = card.optJSONArray("function_buttons")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: def.fn.map { JSONObject().put("key", it) }
            fun row(items: List<JSONObject>) = LinearLayout(ctx).apply { items.forEachIndexed { i, b -> val k = M3.str(b, "key"); val usable = b.has("action") || (k != null && can(k))
                val v: View = if (usable) Key(ctx, FloatArray(4) { 23f }, 13f, keyBg, accent, C.TEXT, ink, M3.str(b, "icon") ?: k?.let { ICONS[it] } ?: "mdi:gesture-tap-button", null, 21, 0f, null, true) {
                    b.optJSONObject("action")?.let { M3.run(p, it, md ?: rm, card = card) } ?: k?.let { send(it) } } else View(ctx).apply { background = M3.rounded(gray(0.07f), 23f, ctx) }
                addView(v, LinearLayout.LayoutParams(0, ctx.dpi(46), 1f).apply { if (i > 0) marginStart = ctx.dpi(6) }) } }
            if (fnBtns.isNotEmpty() && fnBtns.any { it.has("action") || M3.str(it, "key")?.let { k -> can(k) } == true }) body.addView(row(fnBtns), gapLp(ctx.dpi(46)))
            if (card.optBoolean("show_transport", def.transport)) { val tk = listOf("previous", "play_pause", "next"); if (tk.any { can(it) }) body.addView(row(tk.map { JSONObject().put("key", it) }), gapLp(ctx.dpi(46))) }
            // Ziffernblock
            if (card.optBoolean("show_numpad", false) && can("digit_1")) {
                val ks = listOf("digit_1", "digit_2", "digit_3", "digit_4", "digit_5", "digit_6", "digit_7", "digit_8", "digit_9", "dash", "digit_0", "enter")
                body.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                    ks.chunked(3).forEachIndexed { ri, r -> addView(LinearLayout(ctx).apply { r.forEachIndexed { ci, k ->
                        val enter = k == "enter"; val dash = k == "dash"
                        val bg = if (enter) accent else if (dash) Color.TRANSPARENT else keyBg; val fg = if (enter) ink else C.TEXT
                        val key = Key(ctx, FloatArray(4) { 26f }, 14f, bg, accent, fg, ink, if (dash) "mdi:minus" else if (enter) "mdi:keyboard-return" else null, if (k.startsWith("digit_")) k.removePrefix("digit_") else null, 22, 19f, null, can(k)) { send(k) }
                        if (dash) key.foreground = GradientDrawable().apply { cornerRadius = ctx.dpf(26f); setStroke((1.5f * ctx.resources.displayMetrics.density).toInt(), keyBg) }
                        addView(key, LinearLayout.LayoutParams(0, ctx.dpi(52), 1f).apply { if (ci > 0) marginStart = ctx.dpi(8) }) } }, LinearLayout.LayoutParams(-1, -2).apply { if (ri > 0) topMargin = ctx.dpi(8) }) } }, gapLp(-2))
            }
            // Apps
            if (card.optBoolean("show_apps", true)) {
                var apps = card.optJSONArray("apps")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                if (apps.isEmpty()) apps = ms?.attrs?.optJSONArray("source_list")?.let { a -> (0 until a.length()).map { JSONObject().put("name", a.optString(it)) } } ?: emptyList()
                val max = card.optInt("max_apps", 0); if (max > 0) apps = apps.take(max)
                if (apps.isNotEmpty()) {
                    val style = card.optString("app_style", def.apps)
                    val activity = rs?.attrs?.optString("current_activity")?.ifEmpty { null }
                    val appName = ms?.attrs?.optString("app_name")?.ifEmpty { null } ?: activity
                    val appId = ms?.attrs?.optString("app_id")?.ifEmpty { null } ?: activity
                    val source = ms?.attrs?.optString("source")?.ifEmpty { null }
                    body.addView(M3.text(ctx, 11f, 400).apply { text = t("remote_apps"); alpha = 0.5f }, gapLp(-2).apply { topMargin += ctx.dpi(2) })
                    fun active(nm: String, id: String?): Boolean { val cands = listOfNotNull(appName, source).map { it.lowercase() }; val n = nm.lowercase(); val i = id?.lowercase()
                        return cands.any { c -> c == n || c == i || c.contains(n) || n.contains(c) } || (id != null && (appId == id || activity == id)) }
                    fun launch(a: JSONObject) { val act = a.optJSONObject("action"); if (act != null) { M3.run(p, act, md ?: rm, card = card); return }
                        md ?: return; p.call("media_player.select_source", JSONObject().put("entity_id", md), JSONObject().put("source", a.optString("name"))) }
                    fun appView(a: JSONObject, tile: Boolean): View { val nm = a.optString("name"); val brand = M3.color(a.opt("color")) ?: APP_COLORS[nm.trim().lowercase()]?.let { Color.parseColor(it) }
                        val act = active(nm, M3.str(a, "app_id"))
                        val bg = brand?.let { M3.tint(it, if (act) 22f else 13f) } ?: keyBg; val fg = brand ?: C.TEXT
                        val k = Key(ctx, FloatArray(4) { if (tile) 18f else 17f }, if (tile) 12f else 11f, bg, bg, fg, fg, if (tile) M3.str(a, "icon") else null, null, 19, 0f, null, true) { launch(a) }
                        val lbl = M3.text(ctx, if (tile) 8f else 12f, if (tile) 600 else 700, fg).apply { text = nm; gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }
                        val content = LinearLayout(ctx).apply { orientation = if (tile) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                            if (tile) setPadding(ctx.dpi(4), ctx.dpi(9), ctx.dpi(4), ctx.dpi(9)) else setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                            if (tile) M3.str(a, "icon")?.let { addView(IconView(ctx, 19, false).apply { gravity = Gravity.CENTER; set(it, fg, false) }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ctx.dpi(4) }) }
                            addView(lbl) }
                        k.removeAllViews(); k.addView(content, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                        if (act) k.foreground = GradientDrawable().apply { cornerRadius = ctx.dpf(if (tile) 18f else 17f); setStroke((1.5f * ctx.resources.displayMetrics.density).toInt(), brand ?: accent) }
                        return k }
                    if (style == "tiles") body.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        apps.chunked(5).forEachIndexed { ri, r -> addView(LinearLayout(ctx).apply { for (ci in 0 until 5) { val a = r.getOrNull(ci)
                            addView(if (a != null) appView(a, true) else View(ctx), LinearLayout.LayoutParams(0, -2, 1f).apply { if (ci > 0) marginStart = ctx.dpi(6) }) } },
                            LinearLayout.LayoutParams(-1, -2).apply { if (ri > 0) topMargin = ctx.dpi(6) }) } }, gapLp(-2).apply { topMargin = ctx.dpi(6) })
                    else body.addView(M3Flow(ctx, ctx.dpi(6), ctx.dpi(6)).apply { apps.forEach { addView(appView(it, false), android.view.ViewGroup.LayoutParams(-2, ctx.dpi(34))) } }, gapLp(-2).apply { topMargin = ctx.dpi(6) })
                }
            }
            f.add(body)
        }
        val ids = listOfNotNull(entity, "remote." + entity.substringAfter('.'), "media_player." + entity.substringAfter('.'), M3.str(card, "media_entity"), M3.str(card, "power_entity")).toSet()
        for (id in ids) { p.bind(id) { f.post { render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } } }
        if (M3.str(card, "profile") == null && entity !in platforms) M3NasCard.registry(p) { reg ->
            reg ?: return@registry; for (i in 0 until reg.length()) { val r = reg.optJSONObject(i) ?: continue; if (r.optString("entity_id") == entity) { platforms[entity] = r.optString("platform"); f.post { render() }; break } } }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return
            if (mediaId()?.let { p.state(it) }?.state == "playing") render(); f.postDelayed(this, 5000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 1000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        render()
        return f
    }
}
