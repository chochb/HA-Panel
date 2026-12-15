package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-camera-card / m3-doorbell-card (src/m3-camera-card.ts, shared/camera-*.ts, shared/doorbell-config.ts):
 * Kopf (Symbol in Ereignisfarbe, „Zuletzt: Klingel um 14:12“, bis 2 Messwerte + Akku-Pille 32/16), Bühne 16:9 Radius 22
 * (Standbild alle snapshot_refresh s, Live auf Wunsch über den App-Player = HLS, Pillen Standbild/Live/Ereignis, Vollbild 40/12),
 * Knöpfe (Live 56/28 grün, runde 56 für Tür/Aktionen, max. 3), Klingeln (doorbell-Ereignis < ring_timeout: Fläche blau,
 * Live, Sprechen/Tür/Ignorieren), Kamera-Chips 36/18 und Ereignisleiste (Verlauf der event./binary_sensor-Entitäten).
 * Abweichungen: Tür-Schieber = Knopf ohne Rückfrage; Schwenken/Neigen und Positionen fehlen; Live über HLS statt WebRTC.
 */
object M3CameraCard : CardType {
    override val types = setOf("custom:m3-camera-card", "custom:m3-doorbell-card")
    override val specs = mapOf("custom:m3-camera-card" to """{"keys": ["accent_color", "actions", "active_fill", "animation", "auto_live_on_motion", "camera", "cameras", "cameras[].actions", "cameras[].battery", "cameras[].camera", "cameras[].door_action", "cameras[].doorbell", "cameras[].event_tap", "cameras[].events", "cameras[].live_provider", "cameras[].name", "cameras[].person", "cameras[].power", "cameras[].presets", "cameras[].ptz", "cameras[].sensors", "cameras[].snapshot_url_template", "cameras[].talk_action", "card_background", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_camera", "default_collapsed", "detail_mode", "detail_options", "door_action", "events_all_action", "events_hours", "glass_background", "icon", "live_audio", "live_button_color", "live_idle_timeout", "max_events", "motion", "name", "notify_automation_id", "notify_cooldown", "notify_detections", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_snapshot", "notify_time", "notify_title", "notify_weekday", "package", "power_entity", "radius", "ring_overlay", "ring_timeout", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_events", "show_header", "show_still_time", "snapshot_refresh", "talk_action", "text_color"]}""", "custom:m3-doorbell-card" to """{"keys": ["accent_color", "actions", "active_fill", "animation", "auto_live_on_motion", "battery", "camera", "cameras", "card_background", "card_version", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_camera", "default_collapsed", "detail_mode", "detail_options", "door", "door_action", "door_confirmation", "door_style", "doorbell", "events", "events_all_action", "events_hours", "glass_background", "icon", "live_audio", "live_button_color", "live_idle_timeout", "max_events", "motion", "name", "notify_*", "notify_automation_id", "notify_cooldown", "notify_detections", "notify_enabled", "notify_message", "notify_mode", "notify_service", "notify_snapshot", "notify_time", "notify_title", "notify_weekday", "package", "person", "power_entity", "radius", "ring_overlay", "ring_timeout", "scroll_duration", "scroll_on_expand", "secondary_text_color", "shape_by_state", "show_events", "show_header", "show_still_time", "snapshot_refresh", "talk_action", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val KIND_ICON = mapOf("ring" to "mdi:bell-ring-outline", "door" to "mdi:door-open", "person" to "mdi:account-outline",
        "package" to "mdi:package-variant-closed", "motion" to "mdi:run", "other" to "mdi:motion-sensor")
    private val KIND_COLOR = mapOf("ring" to M3.COOL, "door" to M3.OK, "person" to M3.OK, "package" to M3.SOLAR, "motion" to M3.FAN, "other" to M3.FAN)
    private val KIND_WORDS = listOf("door" to Regex("\\b(unlock|unlocked|opened|door open|open door)\\b", RegexOption.IGNORE_CASE),
        "ring" to Regex("\\b(ding|ring|ringing|doorbell|press|pressed|button)\\b", RegexOption.IGNORE_CASE),
        "package" to Regex("\\b(package|parcel|delivery)\\b", RegexOption.IGNORE_CASE), "person" to Regex("\\b(person|people|face|human)\\b", RegexOption.IGNORE_CASE),
        "motion" to Regex("\\b(motion|movement|moving|vehicle|animal|car|dog|cat)\\b", RegexOption.IGNORE_CASE))

    class Ev(val entity: String, val kind: String, val at: Long)
    class Cam(val o: JSONObject) {
        val camera = M3.str(o, "camera"); val id = camera ?: M3.str(o, "doorbell") ?: ""
        fun s(k: String) = M3.str(o, k)
        fun events() = (listOfNotNull(s("doorbell"), s("person"), s("package"), s("motion")) + (o.optJSONArray("events")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList())).filter { it.isNotEmpty() }.distinct()
        fun sensors() = o.optJSONArray("sensors")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.take(2) } ?: emptyList()
        fun doors(): List<JSONObject> = when (val d = o.opt("door_action")) { is JSONArray -> (0 until d.length()).mapNotNull { d.optJSONObject(it) }; is JSONObject -> listOf(d); else -> emptyList() }
        fun actions(): List<JSONObject> = o.optJSONArray("actions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        fun kindOf(entity: String, type: String?): String {
            if (entity == s("doorbell")) return "ring"
            if (type != null) { val w = type.replace(Regex("[_-]"), " "); for ((k, re) in KIND_WORDS) if (re.containsMatchIn(w)) return k }
            return when (entity) { s("person") -> "person"; s("package") -> "package"; s("motion") -> "motion"; else -> "other" }
        }
    }

    /** doorbellToCameraConfig */
    private fun normalize(card: JSONObject): Pair<JSONObject, List<Cam>> {
        if (card.optString("type") == "custom:m3-doorbell-card") {
            val e = JSONObject(); for (k in listOf("name", "icon", "doorbell", "battery", "motion", "person", "package")) M3.str(card, k)?.let { e.put(k, it) }
            card.optJSONArray("events")?.let { e.put("events", it) }
            val door = M3.str(card, "door")
            if (card.has("door_action")) e.put("door_action", card.opt("door_action"))
            else if (door != null) { val dom = door.substringBefore('.')
                val svc = when (dom) { "button", "input_button" -> "$dom.press"; "lock" -> "lock.unlock"; "switch", "input_boolean", "script" -> "$dom.turn_on"; else -> null }
                if (svc != null) e.put("door_action", JSONObject().put("tap_action", JSONObject().put("action", "perform-action").put("perform_action", svc).put("target", JSONObject().put("entity_id", door)))
                    .put("style", card.optString("door_style", "slide")).apply { if (card.optString("door_style") == "button" && card.optBoolean("door_confirmation", true) == false) put("confirmation", false); if (dom == "lock") put("feedback_entity", door) }) }
            val c = JSONObject(card.toString()).put("cameras", JSONArray().put(e)); return c to listOf(Cam(withDefaults(c, e)))
        }
        val raw = ArrayList<Any>(); card.optJSONArray("cameras")?.let { a -> for (i in 0 until a.length()) raw += a.opt(i) }
        if (raw.isEmpty()) M3.str(card, "camera")?.let { raw += it }
        val seen = HashSet<String>()
        return card to raw.mapNotNull { r -> val o = when (r) { is String -> JSONObject().put("camera", r); is JSONObject -> JSONObject(r.toString()); else -> null } ?: return@mapNotNull null
            val c = Cam(withDefaults(card, o)); if (c.id.isEmpty() || !seen.add(c.id)) null else c }
    }
    private fun withDefaults(card: JSONObject, o: JSONObject): JSONObject { for (k in listOf("actions", "door_action", "talk_action")) if (!o.has(k) && card.has(k)) o.put(k, card.opt(k)); return o }

    override fun create(card0: JSONObject, p: Panel): View? {
        val ctx = p.act
        val (card, cams) = normalize(card0)
        if (cams.isEmpty()) return null
        val f = M3Frame(p, card)
        fun t(k: String, vararg a: Pair<String, Any>) = M3.t(ctx, k, *a)
        var selected = M3.str(card, "default_camera")?.takeIf { d -> cams.any { it.id == d } } ?: cams[0].id
        fun cam() = cams.first { it.id == selected }
        var live = false; var liveFor: String? = null
        var ringAt = 0L; var ignoredAt = 0L; var ringCam: String? = null
        val events = HashMap<String, List<Ev>>(); val loaded = HashSet<String>()
        var stillAt = 0L
        val doorState = HashMap<Int, Long>()   // Index → „geöffnet“ bis
        var talk = false
        val born = System.currentTimeMillis()
        val hours = card.optDouble("events_hours", 24.0); val ringMs = card.optLong("ring_timeout", 60) * 1000
        fun windowStart() = System.currentTimeMillis() - (hours * 3600_000).toLong()
        fun time(ms: Long) = java.text.SimpleDateFormat(if (M3.use12h(card, ctx)) "h:mm a" else "HH:mm", I18n.locale).format(java.util.Date(ms))
        fun ago(ms: Long): String { val m = (System.currentTimeMillis() - ms) / 60_000
            return when { m < 1 -> t("camera_just_now"); m < 60 -> t("camera_minutes_ago", "n" to m); m < 1440 -> t("camera_hours_ago", "n" to m / 60); else -> t("camera_days_ago", "n" to m / 1440) } }
        fun kindLabel(k: String) = t("camera_kind_$k")
        fun parseIso(s: String?): Long? = s?.let { try { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() } catch (e: Exception) { null } }
        fun lastRing(c: Cam): Long? { val d = c.s("doorbell") ?: return null; val st = p.state(d) ?: return null
            if (st.state == "unavailable" || st.state == "unknown") return null
            return if (d.startsWith("event.")) parseIso(st.state) else (st.lc * 1000).toLong().takeIf { it > 0 } }
        fun detection(c: Cam): Pair<String, Long>? {
            for ((k, e) in listOf("person" to c.s("person"), "package" to c.s("package"), "motion" to c.s("motion"))) { if (e == null) continue
                val st = p.state(e) ?: continue; if (st.state == "unavailable" || st.state == "unknown") continue
                if (e.startsWith("event.")) { val at = parseIso(st.state) ?: continue; if (System.currentTimeMillis() - at < ringMs) return k to at }
                else if (st.state == "on") return k to (st.lc * 1000).toLong() }
            return null
        }
        fun loadHistory(c: Cam, after: () -> Unit) {
            if (c.id in loaded || card.optBoolean("show_events", true) == false) return
            val ids = c.events().filter { p.state(it) != null }; if (ids.isEmpty() || (ids.size < c.events().size && System.currentTimeMillis() - born < 8_000)) return
            loaded += c.id
            val start = windowStart(); val out = ArrayList<Ev>(); var left = 0
            for ((withAttrs, list) in listOf(true to ids.filter { it.startsWith("event.") }, false to ids.filter { !it.startsWith("event.") })) { if (list.isEmpty()) continue; left++
                p.client?.request(JSONObject().put("type", "history/history_during_period").put("start_time", Prefetch.iso(start)).put("entity_ids", JSONArray(list))
                    .put("minimal_response", !withAttrs).put("no_attributes", !withAttrs).put("significant_changes_only", false)) { ok, msg -> f.post {
                    if (ok) msg.optJSONObject("result")?.let { r -> for (e in r.keys()) { val rows = r.optJSONArray(e) ?: continue; var prev: String? = null
                        for (i in 0 until rows.length()) { val row = rows.optJSONObject(i) ?: continue; val s = row.optString("s")
                            if (e.startsWith("event.")) { val at = parseIso(s); if (at != null && at >= start && s != prev) out += Ev(e, c.kindOf(e, row.optJSONObject("a")?.optString("event_type")?.ifEmpty { null }), at) }
                            else if (s == "on" && prev != "on") { val at = ((if (row.has("lc")) row.optDouble("lc") else row.optDouble("lu", 0.0)) * 1000).toLong(); if (at >= start) out += Ev(e, c.kindOf(e, null), at) }
                            prev = s } } }
                    if (--left == 0) { val all = (events[c.id].orEmpty() + out).sortedByDescending { it.at }.distinctBy { "${it.entity}|${it.at}" }; events[c.id] = all; after() } } } }
        }

        lateinit var render: () -> Unit
        val idle = card.optLong("live_idle_timeout", 60) * 1000
        val idleR = Runnable { if (live && liveFor == "user") { live = false; liveFor = null; render() } }
        val stageBox = FrameLayout(ctx)
        var stageKey: String? = null
        fun buildStage(c: Cam, unavailable: Boolean) {
            val key = "${c.id}|$live|$unavailable"; if (key == stageKey) return; stageKey = key
            stageBox.removeAllViews()
            if (unavailable) { stageBox.addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(IconView(ctx, 40, false).apply { set("mdi:video-off-outline", HaUi.alpha(C.TEXT, 0.6f), false) })
                addView(M3.text(ctx, 13f, 500).apply { text = t("camera_unavailable"); alpha = 0.7f }) }, FrameLayout.LayoutParams(-1, -1)); return }
            val fr = FrameLayout(ctx); val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            fr.addView(iv, FrameLayout.LayoutParams(-1, -1)); stageBox.addView(fr, FrameLayout.LayoutParams(-1, -1))
            CameraImage.attach(JSONObject().put("camera_view", if (live) "live" else "auto"), c.camera!!, p, fr, iv)
            stillAt = System.currentTimeMillis()
        }
        fun pill(icon: String?, text: String, bg: Int = HaUi.alpha(0xFF000000.toInt(), 0.55f), dot: Boolean = false) = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(bg, 15f, ctx)
            if (dot) addView(View(ctx).apply { background = M3.rounded(0xFFE53935.toInt(), 4f, ctx) }, LinearLayout.LayoutParams(ctx.dpi(8), ctx.dpi(8)).apply { marginEnd = ctx.dpi(6) })
            icon?.let { addView(IconView(ctx, 16, false).apply { set(it, 0xFFFFFFFF.toInt(), false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) }) }
            addView(M3.text(ctx, 13f, 600, 0xFFFFFFFF.toInt()).apply { this.text = text; maxLines = 1 }) }
        fun round(icon: String, desc: String, bg: Int = M3.tint(C.TEXT, 8f), fg: Int = C.TEXT, onClick: () -> Unit) = M3Button(ctx, 28f, 14f) { onClick() }.apply { bind(bg, fg, icon); contentDescription = desc }
        fun confirm(title: String, text: String?, ok: String, run: () -> Unit) { val d = M3SheetDialog(p, card, title); text?.let { d.content.addView(d.text(it)) }
            d.footerAction(t("camera_cancel"), false) { d.dismiss() }; d.footerAction(ok, true) { d.dismiss(); run() }; d.show() }
        fun openDoor(i: Int, door: JSONObject) {
            val go = { M3.run(p, door.optJSONObject("tap_action"), null, card = card); doorState[i] = System.currentTimeMillis() + 3000; render(); f.postDelayed({ render() }, 3100); Unit }
            if (door.optBoolean("confirmation", true) == false || door.optString("style") == "slide") go()
            else confirm(M3.str(door, "name") ?: t("camera_door_confirm_title"), t("camera_door_confirm_text", "camera" to (M3.str(cam().o, "name") ?: p.state(cam().camera ?: "")?.attrs?.optString("friendly_name") ?: "")), M3.str(door, "name") ?: t("camera_open_door"), go)
        }
        fun doorOpen(i: Int, door: JSONObject): Boolean { M3.str(door, "feedback_entity")?.takeIf { !it.startsWith("event.") }?.let { fb -> val s = p.state(fb)?.state; return s == "on" || s == "open" || s == "unlocked" || s == "opening" }
            return (doorState[i] ?: 0) > System.currentTimeMillis() }

        render = render@{
            val c = cam()
            val st = c.camera?.let { p.state(it) }
            val power = M3.str(c.o, "power")
            val poweredOff = power != null && p.state(power)?.state == "off"
            val unavailable = c.camera != null && (poweredOff || st == null || st.state == "unavailable")
            // Klingeln
            val now = System.currentTimeMillis()
            var ringing = false
            for (cc in cams) { val at = lastRing(cc) ?: continue; if (now - at < ringMs && at > ignoredAt) { if (at > ringAt) { ringAt = at; ringCam = cc.id; if (selected != cc.id) { selected = cc.id; return@render render() }
                live = true; f.postDelayed({ render() }, ringMs - (now - at) + 200) } } }
            ringing = ringCam == c.id && now - ringAt < ringMs && ringAt > ignoredAt
            if (!ringing && liveFor == "ring") { live = false; liveFor = null }
            if (ringing && !live) { live = true; liveFor = "ring" }
            val det = if (ringing) null else detection(c)
            if (det != null && card.optBoolean("auto_live_on_motion", false) && !live) { live = true; liveFor = "motion" }
            val evs = events[c.id].orEmpty().filter { it.at >= windowStart() }
            f.removeAllViews()
            val stateColor = if (ringing) M3.COOL else det?.let { KIND_COLOR[it.first] }
            f.bindSurface(if (ringing) M3.tint(M3.COOL, 22f) else null, if (ringing) M3.COOL else null)
            val name = M3.str(c.o, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: M3.str(card, "name") ?: t("camera_default_name")
            val head = M3Header(ctx)
            val sub = when { ringing -> "$name · ${ago(ringAt)}"; unavailable -> if (poweredOff) t("camera_off") else t("camera_unavailable")
                det != null -> t("camera_detected", "event" to kindLabel(det.first), "when" to ago(det.second))
                evs.isNotEmpty() -> t("camera_last", "event" to kindLabel(evs[0].kind), "time" to time(evs[0].at))
                card.optBoolean("show_events", true) == false -> ""; else -> t("camera_no_events") }
            head.bind(if (ringing) "mdi:bell-ring-outline" else M3.str(c.o, "icon") ?: if (c.s("doorbell") != null) "mdi:doorbell-video" else "mdi:cctv",
                stateColor ?: C.TEXT, if (stateColor != null) 26f else 9f, if (ringing) t("camera_ringing") else name, sub)
            for (sid in c.sensors()) { val ss = p.state(sid) ?: continue; if (ss.state == "unavailable" || ss.state == "unknown") continue
                val dc = ss.attrs.optString("device_class"); val ic = ss.attrs.optString("icon").ifEmpty { when (dc) { "temperature" -> "mdi:thermometer"; "humidity" -> "mdi:water-percent"; "carbon_dioxide" -> "mdi:molecule-co2"; "illuminance" -> "mdi:brightness-5"; else -> "mdi:gauge" } }
                head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(M3.tint(C.TEXT, 8f), 16f, ctx)
                    addView(IconView(ctx, 16, false).apply { set(ic, C.TEXT, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(4) })
                    addView(M3.text(ctx, 13f, 600).apply { text = Ha.stateText(sid, ss) }); setOnClickListener { M3DetailSheet.open(p, card, sid) } }, LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { marginStart = ctx.dpi(6) }) }
            c.s("battery")?.let { b -> p.state(b)?.state?.toDoubleOrNull()?.let { v -> val low = v < 30; val step = Math.round(v / 10).toInt() * 10
                val ic = if (low) "mdi:battery-alert-variant-outline" else if (step >= 100) "mdi:battery" else "mdi:battery-${Math.max(10, step)}"
                val bg = if (low) M3.tint(M3.HEAT, 16f) else M3.tint(C.TEXT, 8f); val fg = if (low) M3.ink(M3.HEAT, bg) else C.TEXT
                head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(bg, 16f, ctx)
                    addView(IconView(ctx, 16, false).apply { set(ic, fg, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(4) })
                    addView(M3.text(ctx, 13f, 600, fg).apply { text = "${Math.round(v)} %" }) }, LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { marginStart = ctx.dpi(6) }) } }
            head.setOnClickListener { c.camera?.let { M3DetailSheet.open(p, card, it) } }
            // show_header: false (2.16.0): nur das Bild; Klingeln, Zuklappen und Stromschalter brauchen den Kopf
            if (!(card.optBoolean("show_header", true).not() && !ringing && !M3.bool(card, "collapsible", false) && M3.str(card, "power_entity") == null)) f.add(head)
            // Bühne
            if (c.camera != null) {
                buildStage(c, unavailable)
                (stageBox.parent as? android.view.ViewGroup)?.removeView(stageBox)
                val outer = object : FrameLayout(ctx) { override fun onMeasure(w: Int, h: Int) { val ww = MeasureSpec.getSize(w); super.onMeasure(w, MeasureSpec.makeMeasureSpec(ww * 9 / 16, MeasureSpec.EXACTLY)) } }
                outer.background = M3.rounded(M3.tint(C.TEXT, 8f), 22f, ctx); outer.clipToOutline = true
                outer.addView(stageBox, FrameLayout.LayoutParams(-1, -1))
                val pad = ctx.dpi(10)
                if (!unavailable) {
                    // show_still_time: false (2.16.0) = kein Zeit-Chip auf dem Standbild
                    val tl = if (live) pill(null, t("camera_live"), dot = true) else if (card.optBoolean("show_still_time", true)) pill("mdi:image-outline", time(stillAt)) else null
                    if (tl != null) outer.addView(tl, FrameLayout.LayoutParams(-2, ctx.dpi(30), Gravity.TOP or Gravity.START).apply { setMargins(pad, pad, 0, 0) })
                    outer.addView(FrameLayout(ctx).apply { background = M3.rounded(HaUi.alpha(0xFF000000.toInt(), 0.45f), 12f, ctx)
                        addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER; set("mdi:fullscreen", 0xFFFFFFFF.toInt(), false) }, FrameLayout.LayoutParams(-1, -1))
                        setOnClickListener { CameraFull.show(p, c.camera) } }, FrameLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, pad, pad) })
                }
                if (det != null) outer.addView(pill(KIND_ICON[det.first], kindLabel(det.first), HaUi.alpha(KIND_COLOR.getValue(det.first), 0.85f)),
                    FrameLayout.LayoutParams(-2, ctx.dpi(30), Gravity.TOP or Gravity.END).apply { setMargins(0, pad, pad, 0) })
                val bl = LinearLayout(ctx)
                if (talk) bl.addView(pill("mdi:microphone", t("camera_talk_active")))
                c.doors().forEachIndexed { i, d -> if (doorOpen(i, d)) bl.addView(pill("mdi:door-open", M3.str(d, "name")?.let { t("camera_door_named_opened", "name" to it) } ?: t("camera_door_opened")), LinearLayout.LayoutParams(-2, ctx.dpi(30)).apply { marginEnd = ctx.dpi(6) }) }
                if (bl.childCount > 0) outer.addView(bl, FrameLayout.LayoutParams(-2, ctx.dpi(30), Gravity.BOTTOM or Gravity.START).apply { setMargins(pad, 0, 0, pad) })
                f.add(outer)
            }
            // Knöpfe
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            fun addRound(v: View) = row.addView(v, LinearLayout.LayoutParams(ctx.dpi(56), ctx.dpi(56)).apply { if (row.childCount > 0) marginStart = ctx.dpi(8) })
            fun wide(icon: String, label: String, bg: Int, fg: Int, onClick: () -> Unit) = row.addView(M3Button(ctx, 28f, 14f) { onClick() }.apply {
                bind(bg, fg, icon, label); this.label.textSize = 15f; this.label.typeface = Theme.typeface(700); this.label.maxLines = 1 }, LinearLayout.LayoutParams(0, ctx.dpi(56), 1f).apply { if (row.childCount > 0) marginStart = ctx.dpi(8) })
            val doors = c.doors()
            if (ringing) {
                c.o.optJSONObject("talk_action")?.let { ta -> val bg = if (talk) M3.COOL else M3.mix(M3.COOL, 0xFFFFFFFF.toInt(), 0.15f)
                    wide(M3.str(ta, "icon") ?: "mdi:microphone", M3.str(ta, "name") ?: t("camera_talk"), bg, M3.on(bg)) {
                        talk = !talk; M3.run(p, if (talk) ta.optJSONObject("tap_action") else ta.optJSONObject("stop_action"), null, card = card); render() } }
                doors.forEachIndexed { i, d -> wide(M3.str(d, "icon") ?: "mdi:lock-outline", if (doorOpen(i, d)) t("camera_door_opened") else M3.str(d, "name") ?: t("camera_open_door"), M3.OK, M3.on(M3.OK)) { openDoor(i, d) } }
                addRound(round("mdi:close", t("camera_ignore")) { ignoredAt = ringAt; ringCam = null; talk = false; render() })
            } else {
                val doorWide = c.camera == null && doors.isNotEmpty()
                if (doorWide) doors.forEachIndexed { i, d -> wide(M3.str(d, "icon") ?: "mdi:lock-outline", if (doorOpen(i, d)) t("camera_door_opened") else M3.str(d, "name") ?: t("camera_open_door"), M3.OK, M3.on(M3.OK)) { openDoor(i, d) } }
                val sf = st?.attrs?.optInt("supported_features", 0) ?: 0
                val canStream = c.camera != null && (sf and 2) != 0 && M3.str(c.o, "live_provider") != "image"
                // live_button_color (2.16.0): Füllung des „Live ansehen“-Knopfs, Schrift passend
                val liveCol = M3.color(card.opt("live_button_color"))
                if (canStream) wide(if (live) "mdi:stop" else "mdi:play", if (live) t("camera_stop_live") else t("camera_watch_live"), if (live) M3.tint(C.TEXT, 12f) else liveCol ?: M3.OK, if (live) C.TEXT else liveCol?.let { M3.on(it) } ?: 0xFF1C1C1C.toInt()) {
                    if (!unavailable) { live = !live; liveFor = if (live) "user" else null; render(); f.removeCallbacks(idleR); if (live && idle > 0) f.postDelayed(idleR, idle) } }
                val icons = ArrayList<View>()
                if (!doorWide) doors.forEachIndexed { i, d -> val open = doorOpen(i, d)
                    icons += round(if (open) "mdi:lock-open-variant-outline" else M3.str(d, "icon") ?: "mdi:lock-outline", M3.str(d, "name") ?: t("camera_open_door"),
                        if (open) M3.tint(M3.OK, 22f) else M3.tint(C.TEXT, 8f), if (open) M3.ink(M3.OK, M3.tint(M3.OK, 22f)) else C.TEXT) { openDoor(i, d) } }
                for (a in c.actions().sortedByDescending { it.optBoolean("primary") }) { val on = M3.str(a, "entity")?.let { p.state(it)?.state in setOf("on", "open", "unlocked", "playing", "home") } == true
                    icons += round(M3.str(a, "icon") ?: "mdi:gesture-tap", M3.str(a, "name") ?: "", if (on) M3.tint(M3.OK, 22f) else M3.tint(C.TEXT, 8f), C.TEXT) {
                        val go = { M3.run(p, a.optJSONObject("tap_action"), M3.str(a, "entity"), card = card); Unit }
                        if (a.opt("confirmation").let { it == true || it is JSONObject }) confirm(a.optJSONObject("confirmation")?.let { M3.str(it, "text") } ?: t("camera_confirm_title", "name" to (M3.str(a, "name") ?: "")), null, t("camera_confirm_ok"), go) else go() } }
                for (v in icons.take(3)) addRound(v)
            }
            if (row.childCount > 0) f.add(row)
            // Chips
            if (!ringing && cams.size > 1) f.add(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false
                addView(LinearLayout(ctx).apply { for (cc in cams) { val on = cc.id == selected
                    val bg = if (on) M3.mix(C.PRIMARY, M3.surface, 0.78f) else 0
                    addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0)
                        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ctx.dpf(if (on) 10f else 18f); setColor(bg); if (!on) setStroke(ctx.dpi(1), HaUi.alpha(C.TEXT, 0.18f)) }
                        addView(IconView(ctx, 18, false).apply { set(M3.str(cc.o, "icon") ?: if (cc.s("doorbell") != null) "mdi:doorbell-video" else "mdi:cctv", C.TEXT, false) }, LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginEnd = ctx.dpi(6) })
                        addView(M3.text(ctx, 14f, 500).apply { text = M3.str(cc.o, "name") ?: cc.camera?.let { p.state(it)?.attrs?.optString("friendly_name") } ?: cc.id })
                        setOnClickListener { if (selected != cc.id) { selected = cc.id; live = false; liveFor = null; stageKey = null; render(); loadHistory(cc) { render() } } }
                    }, LinearLayout.LayoutParams(-2, ctx.dpi(36)).apply { if (childCount > 0) marginStart = ctx.dpi(8) }) } }) })
            // Ereignisse
            if (!ringing && card.optBoolean("show_events", true) && evs.isNotEmpty()) {
                val mid = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
                val today = evs.count { it.at >= mid }
                f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    addView(M3.text(ctx, 13f, 500).apply { alpha = 0.7f; text = if (hours <= 24 && today == evs.size) t("camera_events_today", "n" to today) else t("camera_events_hours", "h" to hours.toInt(), "n" to evs.size) }, LinearLayout.LayoutParams(0, -2, 1f))
                    card.optJSONObject("events_all_action")?.let { a -> addView(M3.text(ctx, 13f, 700, C.PRIMARY).apply { text = t("camera_events_all"); setOnClickListener { M3.run(p, a, null, card = card) } }) } })
                f.add(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false
                    addView(LinearLayout(ctx).apply { for (e in evs.take(card.optInt("max_events", 10))) { val col = KIND_COLOR.getValue(e.kind)
                        addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(FrameLayout(ctx).apply { background = M3.rounded(M3.tint(col, 18f), 14f, ctx)
                                addView(IconView(ctx, 26, false).apply { gravity = Gravity.CENTER; set(KIND_ICON.getValue(e.kind), col, false) }, FrameLayout.LayoutParams(-1, -1)) },
                                LinearLayout.LayoutParams(ctx.dpi(92), ctx.dpi(56)).apply { bottomMargin = ctx.dpi(4) })
                            addView(M3.text(ctx, 13f, 600).apply { text = kindLabel(e.kind) })
                            addView(M3.text(ctx, 12f, 400).apply { text = time(e.at); alpha = 0.65f })
                            setOnClickListener { M3DetailSheet.open(p, card, e.entity) } }, LinearLayout.LayoutParams(-2, -2).apply { if (childCount > 0) marginStart = ctx.dpi(10) }) } }) })
            }
        }

        val tokens = HashMap<String, Int>()
        val ids = cams.flatMap { c -> listOfNotNull(c.camera, c.s("battery"), c.s("power")) + c.sensors() + c.events() + c.doors().mapNotNull { M3.str(it, "feedback_entity") } + c.actions().mapNotNull { M3.str(it, "entity") } }.toSet()
        for (id in ids) { p.bind(id) { f.post { if (id in cams.flatMap { it.events() }) { val c = cams.firstOrNull { id in it.events() }
                if (c != null) { val st = p.state(id); if (st != null && st.state != "unavailable" && st.state != "unknown") {
                    val at = if (id.startsWith("event.")) parseIso(st.state) else if (st.state == "on") (st.lc * 1000).toLong() else null
                    if (at != null) events[c.id] = (listOf(Ev(id, c.kindOf(id, if (id.startsWith("event.")) st.attrs.optString("event_type").ifEmpty { null } else null), at)) + events[c.id].orEmpty()).distinctBy { "${it.entity}|${it.at}" }.sortedByDescending { it.at } } } }
                render() } }
            if (p.state(id) == null) p.client?.watch(id) { f.post { render(); loadHistory(cam()) { render() } } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
        // Live endet nach live_idle_timeout ohne Berührung bzw. wenn die Karte den Bildschirm verlässt.
        f.setOnTouchListener { _, _ -> f.removeCallbacks(idleR); if (idle > 0) f.postDelayed(idleR, idle); false }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; render(); f.postDelayed(this, 30_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 30_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick); f.removeCallbacks(idleR); if (live) { live = false; liveFor = null; stageKey = null } } })
        render(); loadHistory(cam()) { render() }
        f.postDelayed({ loadHistory(cam()) { render() } }, 8_500)
        return f
    }
}
