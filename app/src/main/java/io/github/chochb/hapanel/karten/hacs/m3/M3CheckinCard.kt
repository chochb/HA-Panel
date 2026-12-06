package io.github.chochb.hapanel

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * m3-checkin-card (src/m3-checkin-card.ts): Ein-/Ausgecheckt als ein Element. Karte getönt (an 10 % Akzent, aus 5 % grau).
 * Stil segmented (Spur 4/22, Hälften 44/18, aktiv gefüllt), status (Laufzeit 26/700 + Knopf 52/26, Puls-Punkt) oder swipe
 * (Spur 54, Griff 46, ab 75 % zählt). Bestätigen double_tap/hold (600 ms). Seit = echter Wechsel aus 14 Tagen Verlauf.
 * user_entity_map: je Betrachter eigene Entität, Avatare 30 der Eingecheckten.
 */
object M3CheckinCard : CardType {
    override val types = setOf("custom:m3-checkin-card")
    override val specs = mapOf("custom:m3-checkin-card" to """{"keys": ["active_fill", "animation", "button_label_in", "button_label_out", "card_background", "card_version", "checkin_action", "checkout_action", "color", "color_checkout", "color_off", "confirm", "corners", "detail_mode", "entity", "glass_background", "haptics", "home_state", "icon", "icon_in", "icon_off", "icon_out", "label_in", "label_out", "name", "optimistic_timeout", "radius", "secondary_text_color", "shape_by_state", "show_people", "since_entity", "state_on", "status_in", "status_out", "style", "swipe_label_in", "swipe_label_out", "tap_action", "text_color", "user_entity_map"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val SWITCHABLE = mapOf("input_boolean" to ("input_boolean.turn_on" to "input_boolean.turn_off"), "switch" to ("switch.turn_on" to "switch.turn_off"))
    private val MISSING = setOf("unavailable", "unknown", "")

    @SuppressLint("ClickableViewAccessibility")
    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        val colorIn = M3.color(card.opt("color")) ?: 0xFF81C784.toInt()
        val colorOff = M3.color(card.opt("color_off")) ?: 0xFF8B909B.toInt()
        val colorOut = M3.color(card.opt("color_checkout")) ?: 0xFFE0A05A.toInt()
        val style = card.optString("style").let { if (it == "status" || it == "swipe") it else "segmented" }
        val map = card.optJSONObject("user_entity_map")
        val showPeople = map != null && map.length() > 0 && card.optBoolean("show_people", true)
        fun viewerEntity(): String? {
            val def = M3.str(card, "entity")
            if (map == null) return def
            val uid = p.userId
            val uname = uid?.let { u -> Registry.idsIn(setOf("person")).firstNotNullOfOrNull { id -> p.state(id)?.takeIf { it.attrs.optString("user_id") == u }?.attrs?.optString("friendly_name") } }
            for (k in map.keys()) { val kk = k.trim().lowercase(); if ((uid != null && kk == uid.lowercase()) || (uname != null && kk == uname.trim().lowercase())) return map.optString(k) }
            return def
        }
        var pending: String? = null; var pendingSince = 0L; var unconfirmed = false
        var armed: String? = null; var armedText = ""
        var holding: String? = null
        var hist: Triple<String, Long?, Boolean>? = null   // key, at, older
        var fetching: String? = null
        val pulses = ArrayList<ValueAnimator>()

        fun stateOf(id: String, st: EntityState?): String {
            val raw = st?.state ?: ""
            if (raw in MISSING) return "unavailable"
            val dm = id.substringBefore('.')
            val on = if (dm == "person" || dm == "device_tracker") card.optString("home_state", "home") else card.optString("state_on", "on")
            return if (raw == on) "in" else "out"
        }
        fun action(id: String, dir: String): JSONObject? {
            card.optJSONObject(if (dir == "in") "checkin_action" else "checkout_action")?.let { return it }
            val s = SWITCHABLE[id.substringBefore('.')] ?: return null
            return JSONObject().put("action", "perform-action").put("perform_action", if (dir == "in") s.first else s.second).put("target", JSONObject().put("entity_id", id))
        }
        fun clock(at: Long): String {
            val now = System.currentTimeMillis()
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(at)
            val a = Calendar.getInstance().apply { timeInMillis = at }; val b = Calendar.getInstance()
            if (a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return time
            val days = (now - at) / 86_400_000.0
            return SimpleDateFormat(if (days < 6) "EEE" else "d. MMM", Locale.getDefault()).format(at) + " " + time
        }

        lateinit var render: () -> Unit
        val settleTimer = Runnable { val id = viewerEntity(); if (pending != null && id != null && stateOf(id, p.state(id)) != pending) unconfirmed = true; pending = null; render() }
        val disarm = Runnable { armed = null; render() }
        fun choose(id: String, target: String, shown: String) {
            if (shown == target || shown == "unavailable") return
            val a = action(id, target) ?: return
            armed = null; f.removeCallbacks(disarm)
            pending = target; pendingSince = System.currentTimeMillis(); unconfirmed = false
            f.removeCallbacks(settleTimer); f.postDelayed(settleTimer, card.optLong("optimistic_timeout", 5000L))
            M3.run(p, a, id, null)
            render()
        }

        render = render@{
            pulses.forEach { it.cancel() }; pulses.clear()
            f.removeAllViews()
            val id = viewerEntity()
            val st = id?.let { p.state(it) }
            if (id == null || st == null) { f.add(M3.text(ctx, 13f, 400).apply { text = id ?: "user_entity_map"; alpha = 0.6f }); return@render }
            val actual = stateOf(id, st)
            if (pending != null && actual != "unavailable" && (actual == pending || (st.lc * 1000).toLong() > pendingSince)) { pending = null; f.removeCallbacks(settleTimer) }
            val shown = pending ?: actual
            val checkedIn = shown == "in"; val unavailable = shown == "unavailable"
            val tone = if (checkedIn) colorIn else colorOff
            f.bindSurface(M3.tint(tone, if (checkedIn) 10f else 5f), null)
            f.alpha = if (unavailable) 0.4f else 1f
            val canSwitch = action(id, "in") != null && !unavailable
            // Seit
            val key = "$id|${st.state}|${st.lc}"
            if (card.optString("since_entity").isEmpty() && hist?.first != key && fetching != key && st.state !in MISSING) {
                fetching = key
                M3Held.fetch(p, f, mapOf(id to st.state), 14) { m -> val c = m[id]; hist = Triple(key, c?.at, c?.older ?: false); fetching = null; render() }
            }
            val now = System.currentTimeMillis()
            val lastChanged = (st.lc * 1000).toLong().takeIf { it > 0 && it <= now + 60_000 }
            val since: Long? = M3.str(card, "since_entity")?.let { se -> p.state(se)?.state?.takeIf { it !in MISSING }?.let { raw ->
                try { java.time.OffsetDateTime.parse(if (raw.contains("T")) raw else raw.replace(" ", "T")).toInstant().toEpochMilli() } catch (_: Exception) {
                    try { java.time.LocalDateTime.parse(if (raw.contains("T")) raw else raw.replace(" ", "T")).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } catch (_: Exception) { null } } }?.takeIf { it <= now + 60_000 } }
                ?: hist?.takeIf { it.first == key && it.second != null && (lastChanged == null || it.second!! <= lastChanged) }?.second ?: lastChanged
            val older = card.optString("since_entity").isEmpty() && pending == null && hist?.first == key && hist?.third == true
            fun olderLine() = M3.t(ctx, if (shown == "in") "checkin_status_in_old" else "checkin_status_out_old", "d" to 14)
            val sub = when {
                unavailable -> M3.t(ctx, "appliance_unavailable")
                unconfirmed -> M3.t(ctx, "checkin_unconfirmed")
                older -> olderLine()
                style == "status" -> { val s = if (pending != null) null else since
                    if (s == null) M3.t(ctx, if (checkedIn) "checkin_status_in_bare" else "checkin_status_out_bare") else M3.t(ctx, if (checkedIn) "checkin_since_in" else "checkin_since_out", "time" to clock(s)) }
                else -> { val s = if (pending != null) null else since
                    val bare = M3.t(ctx, if (checkedIn) "checkin_status_in_bare" else "checkin_status_out_bare")
                    if (s == null) bare else if (now - s < 60_000) "$bare · ${M3.t(ctx, "checkin_just_now")}" else {
                        val tpl = M3.str(card, if (checkedIn) "status_in" else "status_out") ?: M3.t(ctx, if (checkedIn) "checkin_status_in" else "checkin_status_out")
                        tpl.replace("{duration}", M3Held.heldFor(ctx, s, now)).replace("{time}", SimpleDateFormat("HH:mm", Locale.getDefault()).format(s)) } }
            }
            val header = M3Header(ctx)
            val hIcon = if (checkedIn) M3.str(card, "icon") ?: "mdi:account-check" else M3.str(card, "icon_off") ?: "mdi:account-off"
            header.bind(hIcon, tone, if (checkedIn) 20f else 12f,
                M3.str(card, "name") ?: st.attrs.optString("friendly_name").ifEmpty { M3.t(ctx, "checkin_default_name") }, sub)
            val iconBg = M3.tint(tone, if (checkedIn) 20f else 12f)
            header.icon.set(hIcon, if (checkedIn) M3.ink(colorIn, iconBg, 3.0) else colorOff, false)
            if (!checkedIn) header.icon.alpha = 0.6f
            header.sub.setTextColor(if (checkedIn) M3.ink(colorIn, iconBg, 4.5) else HaUi.alpha(C.TEXT, 0.7f)); header.sub.alpha = 1f
            header.setOnClickListener { M3.run(p, card.optJSONObject("tap_action"), id, JSONObject().put("action", "more-info")) }
            if (style == "status" && checkedIn) {
                val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colorIn) } }
                header.swatch.clipChildren = false; (header.swatch.parent as? android.view.ViewGroup)?.clipChildren = false
                header.swatch.addView(dot, FrameLayout.LayoutParams(ctx.dpi(10), ctx.dpi(10), Gravity.TOP or Gravity.END).apply { setMargins(0, -ctx.dpi(2), -ctx.dpi(2), 0) })
                if (card.optString("animation") != "off") pulses += ValueAnimator.ofFloat(1f, 0.35f, 1f).apply { duration = 2000; repeatCount = ValueAnimator.INFINITE
                    addUpdateListener { dot.alpha = it.animatedValue as Float }; start() }
            }
            f.add(header)
            // Personen
            if (showPeople) {
                val people = map!!.keys().asSequence().mapNotNull { k -> val e = map.optString(k); val es = p.state(e) ?: return@mapNotNull null
                    if (stateOf(e, es) != "in") return@mapNotNull null
                    val person = Registry.idsIn(setOf("person")).mapNotNull { pid -> p.state(pid)?.let { pid to it } }
                        .firstOrNull { (_, ps) -> ps.attrs.optString("user_id") == k || ps.attrs.optString("friendly_name").equals(k, true) }?.second
                    (person?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: k) to person?.attrs?.optString("entity_picture")?.takeIf { it.isNotEmpty() && it != "null" } }.toList()
                if (people.isNotEmpty()) {
                    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val avs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dpi(8), 0, 0, 0) }
                    val shownP = if (people.size > 5) people.take(4) else people
                    val ring = M3.tint(tone, if (checkedIn) 10f else 5f)
                    for ((n, pic) in shownP) {
                        val av = FrameLayout(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(iconBg); setStroke(ctx.dpi(2), ring) }; clipToOutline = true }
                        if (pic != null) { val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }; av.addView(iv, FrameLayout.LayoutParams(-1, -1)); Images.load(pic, iv, ctx.dpi(30)) }
                        else av.addView(M3.text(ctx, 11f, 700, if (checkedIn) M3.ink(colorIn, iconBg, 3.0) else colorOff).apply { gravity = Gravity.CENTER
                            text = n.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { if (it.size >= 2) "${it[0][0]}${it[1][0]}" else n.take(2) }.uppercase() }, FrameLayout.LayoutParams(-1, -1))
                        avs.addView(av, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = -ctx.dpi(8) })
                    }
                    if (people.size > shownP.size) avs.addView(M3.text(ctx, 11f, 700).apply { gravity = Gravity.CENTER; text = "+${people.size - shownP.size}"
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(M3.tint(C.TEXT, 12f)); setStroke(ctx.dpi(2), ring) } }, LinearLayout.LayoutParams(ctx.dpi(30), ctx.dpi(30)).apply { marginStart = -ctx.dpi(8) })
                    row.addView(avs)
                    row.addView(M3.text(ctx, 13f, 600).apply { text = if (people.size <= 2) people.joinToString(", ") { it.first } else M3.t(ctx, "checkin_people_n", "n" to people.size); maxLines = 1 },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(10) })
                    f.add(row)
                }
            }
            // Bedienelement
            val confirm = card.optString("confirm", "none")
            fun press(target: String, v: View, onArm: () -> Unit) {
                if (!canSwitch) return
                when (confirm) {
                    "double_tap" -> if (armed == target) choose(id, target, shown) else { armed = target; armedText = M3.t(ctx, "checkin_confirm"); f.removeCallbacks(disarm); f.postDelayed(disarm, 3000); onArm(); render() }
                    "hold" -> { armed = target; armedText = M3.t(ctx, "checkin_hold_hint"); f.removeCallbacks(disarm); f.postDelayed(disarm, 1500); render() }
                    else -> choose(id, target, shown)
                }
            }
            fun holdable(v: View, target: String, fill: View?) {
                if (confirm != "hold") return
                val done = Runnable { holding = null; choose(id, target, shown) }
                v.setOnTouchListener { _, e -> when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { if (!canSwitch) return@setOnTouchListener false; holding = target; fill?.animate()?.scaleX(1f)?.setDuration(600)?.start(); f.postDelayed(done, 600); true }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (holding == target) { holding = null; f.removeCallbacks(done); fill?.animate()?.cancel(); fill?.scaleX = 0f
                        armed = target; armedText = M3.t(ctx, "checkin_hold_hint"); f.removeCallbacks(disarm); f.postDelayed(disarm, 1500); render() }; true }
                    else -> true } }
            }
            when (style) {
                "segmented" -> {
                    val narrow = f.width in 1 until ctx.dpi(280)
                    val seg = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; background = M3.rounded(HaUi.alpha(C.TEXT, 0.07f), 22f, ctx); setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4)) }
                    for ((target, label, icon) in listOf(Triple("in", M3.str(card, "label_in") ?: M3.t(ctx, "checkin_label_in"), M3.str(card, "icon_in") ?: "mdi:login"),
                        Triple("out", M3.str(card, "label_out") ?: M3.t(ctx, "checkin_label_out"), M3.str(card, "icon_out") ?: "mdi:logout"))) {
                        val active = (target == "in") == checkedIn
                        val isArmed = !active && armed == target
                        val fg = if (active) (if (checkedIn) M3.on(tone) else 0xFF1C1C1C.toInt()) else C.TEXT
                        val h = FrameLayout(ctx).apply {
                            background = GradientDrawable().apply { cornerRadius = ctx.dpf(18f); setColor(if (active) tone else 0)
                                if (isArmed) setStroke(ctx.dpi(2), if (checkedIn) C.TEXT else colorIn) }
                            alpha = if (active || isArmed) 1f else 0.6f; clipToOutline = true }
                        val fill = View(ctx).apply { setBackgroundColor(HaUi.alpha(fg, 0.16f)); pivotX = 0f; scaleX = 0f }
                        h.addView(fill, FrameLayout.LayoutParams(-1, -1))
                        h.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                            addView(IconView(ctx, 17, false).apply { set(icon, fg, false) })
                            if (!narrow || isArmed) addView(M3.text(ctx, 13f, if (active) 700 else 600, fg).apply { text = if (isArmed) armedText else label; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                                LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) }, FrameLayout.LayoutParams(-1, -1))
                        if (!active) { h.setOnClickListener { press(target, h) {} }; holdable(h, target, fill) }
                        seg.addView(h, LinearLayout.LayoutParams(0, ctx.dpi(44), 1f).apply { if (target == "out") marginStart = ctx.dpi(4) })
                    }
                    f.add(seg)
                }
                "status" -> {
                    val s = if (pending != null) now else since
                    if (!unavailable && s != null) {
                        val (value, unit) = if (older) "14+" to "d" else { val m = max(0L, (now - s) / 60000); if (m < 60) "$m" to "m" else { val hh = m / 60; if (hh < 48) "$hh:${(m % 60).toString().padStart(2, '0')}" to "h" else "${hh / 24}" to "d" } }
                        val runC = if (checkedIn) M3.ink(colorIn, M3.surface, 3.0) else C.TEXT
                        f.add(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(ctx.dpi(2), 0, ctx.dpi(2), 0)
                            addView(M3.text(ctx, 26f, 700, runC).apply { text = value; includeFontPadding = false; letterSpacing = -0.01f })
                            addView(M3.text(ctx, 13f, 600, runC).apply { text = M3.t(ctx, "checkin_unit_$unit"); alpha = 0.8f }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(6) }) })
                    }
                    val target = if (checkedIn) "out" else "in"
                    if (action(id, target) != null) {
                        val bg = if (target == "in") colorIn else HaUi.alpha(C.TEXT, 0.10f)
                        val fg = if (target == "in") M3.on(colorIn) else C.TEXT
                        val isArmed = armed == target
                        val b = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = ctx.dpf(26f); setColor(bg); if (isArmed) setStroke(ctx.dpi(2), fg) }; clipToOutline = true; alpha = if (canSwitch) 1f else 0.5f }
                        val fill = View(ctx).apply { setBackgroundColor(HaUi.alpha(fg, 0.16f)); pivotX = 0f; scaleX = 0f }
                        b.addView(fill, FrameLayout.LayoutParams(-1, -1))
                        b.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                            addView(IconView(ctx, 20, false).apply { set(if (target == "in") M3.str(card, "icon_in") ?: "mdi:login" else M3.str(card, "icon_out") ?: "mdi:logout", fg, false) })
                            addView(M3.text(ctx, 15f, 700, fg).apply { text = if (isArmed) armedText else if (target == "in") M3.str(card, "button_label_in") ?: M3.t(ctx, "checkin_action_in") else M3.str(card, "button_label_out") ?: M3.t(ctx, "checkin_action_out"); maxLines = 1 },
                                LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(8) }) }, FrameLayout.LayoutParams(-1, -1))
                        b.setOnClickListener { press(target, b) {} }; holdable(b, target, fill)
                        f.add(b.apply { layoutParams = LinearLayout.LayoutParams(-1, ctx.dpi(52)) })
                    }
                }
                else -> {
                    val target = if (checkedIn) "out" else "in"
                    if (action(id, target) != null) {
                        val tc = if (target == "in") colorIn else colorOut
                        val track = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = ctx.dpf(27f); setColor(M3.tint(tc, 14f)) } }
                        track.addView(M3.text(ctx, 13f, 600).apply { text = if (target == "in") M3.str(card, "swipe_label_in") ?: M3.t(ctx, "checkin_swipe_in") else M3.str(card, "swipe_label_out") ?: M3.t(ctx, "checkin_swipe_out")
                            gravity = Gravity.CENTER; maxLines = 1; setPadding(ctx.dpi(58), 0, ctx.dpi(58), 0) }, FrameLayout.LayoutParams(-1, -1))
                        val hs = ctx.dpi(46)
                        val handle = FrameLayout(ctx).apply { background = GradientDrawable().apply { cornerRadius = hs / 2f; setColor(tc) }
                            addView(IconView(ctx, 24, false).apply { gravity = Gravity.CENTER; set(if (target == "in") M3.str(card, "icon_in") ?: "mdi:chevron-double-right" else M3.str(card, "icon_out") ?: "mdi:chevron-double-left", M3.on(tc), false) }, FrameLayout.LayoutParams(-1, -1)) }
                        track.addView(handle, FrameLayout.LayoutParams(hs, hs, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = ctx.dpi(4) })
                        fun travel() = track.width - 2 * ctx.dpi(4) - hs
                        track.post { handle.translationX = if (checkedIn) travel().toFloat() else 0f }
                        var x0 = 0f; var prog = 0f; var moved = false
                        val plain = card.optString("animation") == "off"
                        if (plain) track.setOnClickListener { if (canSwitch) choose(id, target, shown) }
                        else handle.setOnTouchListener { _, e -> val tr = max(1, travel())
                            when (e.actionMasked) {
                                MotionEvent.ACTION_DOWN -> { if (!canSwitch) return@setOnTouchListener false; x0 = e.rawX; prog = 0f; moved = false; track.parent?.requestDisallowInterceptTouchEvent(true)
                                    (handle.background as GradientDrawable).cornerRadius = ctx.dpf(15f); true }
                                MotionEvent.ACTION_MOVE -> { val dx = e.rawX - x0; if (abs(dx) > 4) moved = true
                                    prog = min(1f, max(0f, (if (checkedIn) -dx else dx) / tr))
                                    handle.translationX = if (checkedIn) tr * (1 - prog) else tr * prog
                                    (track.background as GradientDrawable).setColor(M3.tint(tc, 14f + prog * 36f)); true }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { (handle.background as GradientDrawable).cornerRadius = hs / 2f
                                    if (e.actionMasked == MotionEvent.ACTION_UP && prog >= 0.75f) choose(id, target, shown)
                                    else { val home = if (checkedIn) tr.toFloat() else 0f
                                        if (!moved) handle.animate().translationX(home + (if (checkedIn) -1 else 1) * ctx.dpf(14f)).setDuration(90).withEndAction { handle.animate().translationX(home).setDuration(180).start() }.start()
                                        else handle.animate().translationX(home).setDuration(350).setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
                                        (track.background as GradientDrawable).setColor(M3.tint(tc, 14f)) }
                                    true }
                                else -> true } }
                        f.add(track.apply { layoutParams = LinearLayout.LayoutParams(-1, ctx.dpi(54)) })
                    }
                }
            }
        }
        val ids = listOfNotNull(M3.str(card, "entity"), M3.str(card, "since_entity")) + (map?.keys()?.asSequence()?.map { map.optString(it) }?.toList() ?: emptyList())
        val tokens = HashMap<String, Int>()
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { tokens.values.forEach { p.client?.unsubscribe(it) }; tokens.clear(); pulses.forEach { it.cancel() } } })
        for (id in ids.toSet()) { p.bind(id) { render() }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } }?.takeIf { it >= 0 }?.let { tokens[id] = it } }
        if (showPeople) for (pid in Registry.idsIn(setOf("person"))) p.bind(pid) { render() }
        val tick = object : Runnable { override fun run() { if (f.isAttachedToWindow && holding == null) render(); f.postDelayed(this, if (style == "status") 10_000L else 60_000L) } }
        f.postDelayed(tick, if (style == "status") 10_000L else 60_000L)
        render()
        return f
    }
}
