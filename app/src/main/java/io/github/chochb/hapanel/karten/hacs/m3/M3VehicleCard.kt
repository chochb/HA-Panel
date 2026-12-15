package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-vehicle-card (src/m3-vehicle-card.ts + shared/vehicle.ts): Kopf mit Schloss-Pille (30/15, Tönung 18 %), Energie
 * (geparkt: Zahl 30 + Balken 8 + Reichweite 15/700; lädt: Zahl 52 + Reichweite 20/700, Welle mit Limit-Strich, Zeile kW/voll um/Limit;
 * Hybrid: zwei Zeilen), Warnungen (48/18, Tönung 14 %), Info-Chips, Aktionen (Haupt 50 rund 24 %, Icon 50/25), Fußzeile „Aktualisiert vor“.
 */
object M3VehicleCard : CardType {
    override val types = setOf("custom:m3-vehicle-card")
    override val specs = mapOf("custom:m3-vehicle-card" to """{"keys": ["accent_color", "accent_opacity", "actions", "alerts", "animation", "card_background", "card_version", "chip_style", "chips", "collapse_blocks", "collapse_memory", "collapse_state_entity", "collapsible", "corners", "default_collapsed", "detail_mode", "detail_options", "drive", "energy", "energy.battery", "energy.capacity_kwh", "energy.charge_end", "energy.charge_limit", "energy.charge_power", "energy.charging", "energy.fuel_level", "energy.fuel_range", "energy.plugged", "energy.range", "fold_when_idle", "glass_background", "haptics", "icon", "image", "last_updated", "layout", "location", "lock", "name", "notify_automation_id", "notify_charge_done", "notify_enabled", "notify_low_below", "notify_message", "notify_mode", "notify_plug_below", "notify_plug_time", "notify_service", "notify_time", "notify_title", "notify_unlocked_minutes", "notify_weekday", "preset", "radius", "scroll_duration", "scroll_on_expand", "secondary_text_color", "stale_after_minutes", "tap_action", "text_color"]}""")
    override fun defaultSize(card: JSONObject) = SectionGrid.LP(12, 0)
    override fun minSize(card: JSONObject) = SectionGrid.LP(6, 0)

    private val MISSING = setOf("unavailable", "unknown", "none", "")
    private val ON_LIKE = setOf("on", "true", "yes", "1", "connected", "plugged", "plugged_in", "charging", "open", "unlocked")
    private val BLOCKS = listOf("energy", "alerts", "chips", "actions", "footer")
    private val SWITCHY = setOf("switch", "input_boolean", "light", "fan", "climate", "lock", "cover")
    private val LOCK_ICONS = mapOf("locked" to "mdi:lock", "unlocked" to "mdi:lock-open-variant", "moving" to "mdi:lock-clock", "jammed" to "mdi:lock-alert", "unknown" to "mdi:lock-question")

    class Reading(val ok: Boolean, val raw: String? = null, val num: Double? = null, val unit: String? = null, val entityId: String? = null, val st: EntityState? = null, val warn: Boolean = false)

    private fun slotCfg(s: Any?): JSONObject? = when (s) { is String -> s.trim().takeIf { it.isNotEmpty() }?.let { JSONObject().put("entity", it) }; is JSONObject -> if (s.has("entity") || s.has("template")) s else null; else -> null }
    fun slotEntity(s: Any?) = slotCfg(s)?.let { M3.str(it, "entity") }

    override fun create(card: JSONObject, p: Panel): View? {
        val ctx = p.act
        val f = M3Frame(p, card)
        fun t(k: String) = M3.t(ctx, k)
        val nfmt = { v: Double, d: Int -> java.text.NumberFormat.getNumberInstance(I18n.locale).apply { maximumFractionDigits = d; minimumFractionDigits = 0 }.format(v) }
        fun read(s: Any?): Reading? { val c = slotCfg(s) ?: return null; val id = M3.str(c, "entity"); val st = id?.let { p.state(it) }
            val raw = if (c.has("template")) c.opt("template")?.toString()?.takeIf { !it.contains("{{") && !it.contains("{%") } else st?.let { if (c.has("attribute")) it.attrs.opt(c.optString("attribute"))?.takeIf { v -> v != JSONObject.NULL && v !is JSONObject && v !is JSONArray }?.toString() else it.state }
            if (raw == null || raw.trim().lowercase() in MISSING) return Reading(false, entityId = id, st = st)
            val num = raw.trim().replace(',', '.').toDoubleOrNull()
            val unit = M3.str(c, "unit") ?: if (c.has("attribute") || c.has("template")) null else st?.attrs?.optString("unit_of_measurement")?.ifEmpty { null }
            val warn = num != null && ((c.has("warn_below") && num < c.optDouble("warn_below")) || (c.has("warn_above") && num > c.optDouble("warn_above")))
            return Reading(true, raw.trim(), num, unit, id, st, warn) }
        fun readsOn(r: Reading?) = if (r?.ok != true || r.raw == null) null else r.raw.lowercase() in ON_LIKE
        fun since(ms: Long) = M3Held.heldFor(ctx, ms)
        fun condMet(c: JSONObject, fb: String?, now: Long): Boolean {
            if (c.has("template")) { val tp = c.optString("template"); if (tp.contains("{{") || tp.contains("{%")) return false
                if (tp.trim().lowercase() in setOf("", "false", "0", "off", "no", "none")) return false
                if (!c.has("entity") && !c.has("value") && !c.has("above") && !c.has("below") && !c.has("regex")) return true }
            val id = M3.str(c, "entity") ?: fb ?: return false; val st = p.state(id) ?: return false
            val raw = if (c.has("attribute")) st.attrs.opt(c.optString("attribute"))?.takeIf { it != JSONObject.NULL }?.toString() ?: return false else st.state
            val lower = raw.lowercase()
            val met = when { c.has("value") -> { val v = c.opt("value"); (if (v is JSONArray) (0 until v.length()).map { v.opt(it).toString() } else listOf(v.toString())).any { it.lowercase() == lower } }
                lower in MISSING -> return false
                c.has("regex") || c.has("above") || c.has("below") -> { val n = raw.replace(',', '.').toDoubleOrNull()
                    (!c.has("regex") || Regex(c.optString("regex")).containsMatchIn(raw)) && (!c.has("above") || (n != null && n > c.optDouble("above"))) && (!c.has("below") || (n != null && n < c.optDouble("below"))) }
                else -> lower in ON_LIKE }
            if (!met) return false
            val fm = c.optDouble("for_minutes", 0.0); if (fm > 0 && now - (st.lc * 1000).toLong() < fm * 60_000) return false
            return true }
        fun allMet(w: Any?, fb: String?, now: Long): Boolean = when (w) { null -> true; is JSONObject -> condMet(w, fb, now); is JSONArray -> (0 until w.length()).all { i -> w.optJSONObject(i)?.let { condMet(it, fb, now) } ?: true }; else -> true }
        fun condEntities(w: Any?): List<String> = when (w) { is JSONObject -> listOfNotNull(M3.str(w, "entity")); is JSONArray -> (0 until w.length()).mapNotNull { w.optJSONObject(it)?.let { c -> M3.str(c, "entity") } }; else -> emptyList() }

        lateinit var render: () -> Unit
        val wave = M3VacuumCard.WaveBar(ctx)
        render = render@{
            f.removeAllViews()
            val now = System.currentTimeMillis()
            val drive = card.optString("drive", "ev"); val electric = drive != "fuel"; val fueled = drive != "ev"
            val e = card.optJSONObject("energy") ?: JSONObject()
            val battery = if (electric) read(e.opt("battery")) else null
            val fuel = if (fueled) read(e.opt("fuel_level")) else null
            val charging: Boolean? = if (!electric) null else read(e.opt("charging"))?.takeIf { it.ok && it.raw != null }?.let { r -> val v = r.raw!!.lowercase(); val cs = e.opt("charging") as? JSONObject
                if (r.entityId?.startsWith("binary_sensor.") == true && cs?.has("attribute") != true) v == "on"
                else (cs?.optJSONArray("charging_states")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("charging", "on", "true")).any { it.lowercase() == v } }
            val plugged = if (electric) readsOn(read(e.opt("plugged"))) ?: (if (charging == true) true else null) else null
            val power = if (electric) read(e.opt("charge_power")) else null
            val limit = if (electric) read(e.opt("charge_limit")) else null
            val kw = power?.takeIf { it.ok && it.num != null }?.let { when ((it.unit ?: "").lowercase()) { "w" -> it.num!! / 1000; "mw" -> it.num!! * 1000; else -> it.num!! } }
            val end: Pair<Long, Boolean>? = if (charging != true) null else run { val rep = read(e.opt("charge_end"))
                if (rep?.ok == true && rep.raw != null) try { val at = java.time.OffsetDateTime.parse(rep.raw).toInstant().toEpochMilli(); if (at > now - 60_000) return@run at to false } catch (x: Exception) {}
                val cap = e.optDouble("capacity_kwh", 0.0); val b = battery?.num
                if (cap <= 0 || b == null || kw == null || kw <= 0) return@run null
                val target = limit?.num ?: 100.0; if (target <= b) return@run null
                val hours = ((target - b) / 100) * cap / kw; if (hours.isNaN() || hours > 48) null else (now + (hours * 3_600_000).toLong()) to true }
            val lockR = read(card.opt("lock"))
            val lock: String? = lockR?.let { r -> if (!r.ok || r.raw == null) "unknown" else { val v = r.raw.lowercase()
                if (r.entityId?.startsWith("binary_sensor.") == true) (if (v == "on") "unlocked" else if (v == "off") "locked" else "unknown")
                else when (v) { "locked", "true", "closed" -> "locked"; "unlocked", "open", "false", "opening" -> "unlocked"; "locking", "unlocking" -> "moving"; "jammed" -> "jammed"; else -> "unknown" } } }
            val placeR = read(card.opt("location"))
            val place: String? = placeR?.let { r -> if (!r.ok || r.raw == null) null else { val dom = r.entityId?.substringBefore('.')
                if ((dom == "device_tracker" || dom == "person") && (r.st == null || r.raw == r.st.state)) when (r.raw) { "home" -> t("vehicle_home"); "not_home" -> t("vehicle_away")
                    else -> p.state("zone." + r.raw.lowercase().replace(Regex("\\s+"), "_"))?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: r.raw } else r.raw } }
            val placeSince = placeR?.st?.let { (it.lc * 1000).toLong() }
            val primary = battery ?: fuel
            val updR = read(card.opt("last_updated"))
            fun lastReport(r: Reading?, statesTime: Boolean): Long? { r ?: return null
                if (statesTime && r.ok && r.raw != null && !Regex("^-?[\\d.,]+$").matches(r.raw)) try { return java.time.OffsetDateTime.parse(r.raw).toInstant().toEpochMilli() } catch (x: Exception) {}
                return r.st?.let { (it.lc * 1000).toLong() } }
            val reportedAt = if (updR != null) lastReport(updR, true) else lastReport(primary, false)
            val staleAfter = card.optDouble("stale_after_minutes", 0.0)
            val stale = staleAfter > 0 && reportedAt != null && now - reportedAt > staleAfter * 60_000
            val mode = when { charging == true -> "charging"; plugged == true -> "plugged"; primary?.ok == true || charging == false -> "parked"; else -> "unknown" }
            val primaryEntity = (if (electric) slotEntity(e.opt("battery")) else null) ?: (if (fueled) slotEntity(e.opt("fuel_level")) else null)
            val unmapped = battery == null && fuel == null
            val accent = M3.color(card.opt("accent_color")) ?: M3.OK
            val warnC = M3.SOLAR
            fun pct(r: Reading?) = r?.takeIf { it.ok }?.num?.coerceIn(0.0, 100.0)
            fun value(r: Reading?) = if (r?.ok != true) "–" else if (r.num != null) "${nfmt(r.num, if (Math.abs(r.num) < 10 && r.num % 1 != 0.0) 1 else 0)}${r.unit?.let { u -> if (u == "%") " %" else " $u" } ?: ""}" else r.raw ?: "–"
            // Kopf
            val name = M3.str(card, "name") ?: t("vehicle_default_name")
            val parts = ArrayList<String>()
            if (!unmapped) { if (mode == "unknown") parts += t("vehicle_unknown") else if (charging != null || plugged != null) parts += t(when (mode) { "charging" -> "vehicle_charging"; "plugged" -> "vehicle_plugged"; else -> "vehicle_parked" }) }
            if (place != null) { parts += place; if (mode != "charging" && placeSince != null && now - placeSince >= 60_000) parts += t("vehicle_since").replace("{t}", since(placeSince)) }
            val head = M3Header(ctx)
            head.bind(M3.str(card, "icon") ?: "mdi:car", accent, 16f, name, parts.joinToString(" · "))
            M3.str(card, "image")?.let { img -> val iv = android.widget.ImageView(ctx).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }; head.swatch.addView(iv, FrameLayout.LayoutParams(-1, -1)); head.swatch.clipToOutline = true; Images.load(img, iv, ctx.dpi(88)) {} }
            if (lock != null) { val col = when (lock) { "locked" -> M3.OK; "unlocked", "jammed" -> warnC; else -> M3.OFF }; val tint = M3.tint(col, 18f); val ink = M3.ink(col, tint)
                head.right.addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(tint, 15f, ctx)
                    addView(IconView(ctx, 16, false).apply { set(LOCK_ICONS.getValue(lock), ink, false) }, LinearLayout.LayoutParams(ctx.dpi(16), ctx.dpi(16)).apply { marginEnd = ctx.dpi(6) })
                    addView(M3.text(ctx, 13f, 700, ink).apply { text = when (lock) { "locked" -> t("vehicle_locked"); "unlocked" -> t("vehicle_unlocked"); "jammed" -> t("vehicle_jammed"); "moving" -> t("vehicle_lock_moving"); else -> "–" } })
                    lockR.entityId?.let { id -> setOnClickListener { M3DetailSheet.open(p, card, id) } } }, LinearLayout.LayoutParams(-2, ctx.dpi(30))) }
            head.setOnClickListener { card.optJSONObject("tap_action")?.let { M3.run(p, it, primaryEntity, card = card) } ?: primaryEntity?.let { M3DetailSheet.open(p, card, it) } }
            f.add(head)
            fun bar(percent: Double?, lim: Double?, h: Int, col: Int) = FrameLayout(ctx).apply {
                addView(View(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.12f), h / 2f, ctx) }, FrameLayout.LayoutParams(-1, ctx.dpi(h), Gravity.CENTER_VERTICAL))
                if (percent != null) addView(View(ctx).apply { background = M3.rounded(M3.fill(col), h / 2f, ctx); pivotX = 0f; scaleX = (percent / 100).toFloat() }, FrameLayout.LayoutParams(-1, ctx.dpi(h), Gravity.CENTER_VERTICAL))
                if (lim != null && lim < 100) addView(View(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.7f), 2f, ctx) }, FrameLayout.LayoutParams(ctx.dpi(3), ctx.dpi(16), Gravity.CENTER_VERTICAL).also { lp ->
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> val c = getChildAt(childCount - 1); val x = (v.width * lim / 100).toFloat() - ctx.dpi(3) / 2f; if (c.translationX != x) c.translationX = x } }) }
            fun waveV(percent: Double?, lim: Double?, col: Int): View { (wave.parent as? android.view.ViewGroup)?.removeView(wave)
                wave.value = ((percent ?: 0.0) / 100).toFloat(); wave.color = M3.fill(col); wave.stroke = 6f; wave.amp = if (percent == null) 0f else 3.5f
                wave.running = percent != null && card.optString("animation", "auto") != "off"; wave.invalidate()
                return FrameLayout(ctx).apply { addView(wave, FrameLayout.LayoutParams(-1, ctx.dpi(20)))
                    if (lim != null && lim < 100) addView(View(ctx).apply { background = M3.rounded(HaUi.alpha(C.TEXT, 0.7f), 1.5f, ctx) }, FrameLayout.LayoutParams(ctx.dpi(3), ctx.dpi(16), Gravity.CENTER_VERTICAL).also {
                        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> val c = getChildAt(childCount - 1); val x = (v.width * lim / 100).toFloat() - ctx.dpi(3) / 2f; if (c.translationX != x) c.translationX = x } }) } }
            fun figure(r: Reading?, compact: Boolean, col: Int) = M3.text(ctx, if (compact) 30f else 52f, 700, M3.ink(col, M3.surface)).apply { includeFontPadding = false; letterSpacing = -0.03f
                val ok = r?.ok == true && r.num != null
                text = android.text.SpannableStringBuilder(if (ok) nfmt(r!!.num!!, 0) else "–").apply { if (ok) { val s0 = length; append(" " + (r!!.unit ?: "%")); setSpan(android.text.style.AbsoluteSizeSpan(ctx.dpi(if (compact) 14 else 20)), s0, length, 0) } } }
            fun caption(col: Int): View? { val left = ArrayList<String>(); kw?.let { left += "${nfmt(it, if (it < 10) 1 else 0)} kW" }
                end?.let { (at, est) -> left += t(if (est) "vehicle_full_approx" else "vehicle_full_at").replace("{t}", java.text.SimpleDateFormat("HH:mm", I18n.locale).format(java.util.Date(at))) }
                val lim = pct(limit); if (left.isEmpty() && lim == null) return null
                return LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                    val ink = M3.ink(col, M3.surface)
                    if (left.isNotEmpty()) { addView(IconView(ctx, 15, false).apply { set("mdi:lightning-bolt", ink, false) }, LinearLayout.LayoutParams(ctx.dpi(15), ctx.dpi(15)).apply { marginEnd = ctx.dpi(4) })
                        addView(M3.text(ctx, 12f, 600, ink).apply { text = left.joinToString(" · "); ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f)) }
                    else addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                    lim?.let { addView(M3.text(ctx, 12f, 400).apply { text = t("vehicle_limit").replace("{n}", nfmt(it, 0)); alpha = 0.65f }) } } }
            val layout = card.optJSONArray("layout")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in BLOCKS }.distinct() } ?: BLOCKS
            for (block in layout) when (block) {
                "energy" -> {
                    if (unmapped) { f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                        addView(IconView(ctx, 18, false).apply { set("mdi:battery-unknown", HaUi.alpha(C.TEXT, 0.65f), false) }, LinearLayout.LayoutParams(ctx.dpi(18), ctx.dpi(18)).apply { marginEnd = ctx.dpi(8) })
                        addView(M3.text(ctx, 13f, 400).apply { text = t("vehicle_unmapped"); alpha = 0.65f }) }); continue }
                    if (drive == "hybrid" && battery != null && fuel != null) {
                        f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            for (kind in listOf("battery", "fuel")) { val lv = if (kind == "battery") battery else fuel; val rg = if (kind == "battery") read(e.opt("range")) else read(e.opt("fuel_range"))
                                val col = if (lv.warn) warnC else accent; val ink = M3.ink(col, M3.surface); val chg = kind == "battery" && mode == "charging"
                                addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                                    addView(IconView(ctx, 20, false).apply { set(if (kind == "battery") (if (chg) "mdi:battery-charging" else "mdi:battery") else "mdi:gas-station", ink, false) }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)).apply { marginEnd = ctx.dpi(10) })
                                    addView(M3.text(ctx, 15f, 700, ink).apply { text = value(lv); minWidth = ctx.dpi(44) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(10) })
                                    addView(if (chg) waveV(pct(lv), pct(limit), col) else bar(pct(lv), null, 6, col), LinearLayout.LayoutParams(0, ctx.dpi(20), 1f))
                                    rg?.let { addView(M3.text(ctx, 15f, 700).apply { text = value(it) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(10) }) } },
                                    LinearLayout.LayoutParams(-1, -2).apply { if (childCount > 0) topMargin = ctx.dpi(10) }) }
                            if (mode == "charging") caption(accent)?.let { addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(10) }) } })
                        continue }
                    val level = battery ?: fuel; val range = if (battery != null) read(e.opt("range")) else read(e.opt("fuel_range"))
                    val col = if (level?.warn == true) warnC else accent
                    if (mode == "charging" && battery != null) {
                        f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                            addView(LinearLayout(ctx).apply { gravity = Gravity.BOTTOM; addView(figure(level, false, col), LinearLayout.LayoutParams(0, -2, 1f))
                                range?.let { addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                                    addView(M3.text(ctx, 20f, 700).apply { text = value(it) }); addView(M3.text(ctx, 12f, 400).apply { text = t("vehicle_range"); alpha = 0.65f; gravity = Gravity.END }) }) } })
                            addView(waveV(pct(level), pct(limit), col), LinearLayout.LayoutParams(-1, ctx.dpi(20)).apply { topMargin = ctx.dpi(6) })
                            caption(col)?.let { addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(6) }) } })
                    } else {
                        val showLimit = if (mode == "plugged") pct(limit) else null
                        f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL
                            addView(figure(level, true, col), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dpi(12) })
                            addView(bar(pct(level), showLimit, 8, col), LinearLayout.LayoutParams(0, ctx.dpi(16), 1f))
                            range?.let { addView(M3.text(ctx, 15f, 700).apply { text = value(it) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.dpi(12) }) } })
                    }
                }
                "alerts" -> { val al = card.optJSONArray("alerts")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }?.filter { it.optString("text").isNotEmpty() && allMet(it.opt("when"), primaryEntity, now) } ?: emptyList()
                    if (al.isNotEmpty()) f.add(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        al.forEachIndexed { i, a -> val info = a.optString("severity") == "info"; val col = if (info) M3.OFF else warnC; val tint = M3.tint(col, 14f)
                            addView(LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.dpi(48); setPadding(ctx.dpi(14), ctx.dpi(8), ctx.dpi(8), ctx.dpi(8)); background = M3.rounded(tint, 18f, ctx)
                                addView(IconView(ctx, 20, false).apply { set(M3.str(a, "icon") ?: if (info) "mdi:information-outline" else "mdi:alert-outline", M3.ink(col, tint), false) }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)).apply { marginEnd = ctx.dpi(10) })
                                addView(M3.text(ctx, 13f, 500, C.TEXT, 3).apply { text = a.optString("text") }, LinearLayout.LayoutParams(0, -2, 1f))
                                a.optJSONObject("action")?.let { ac -> val bt = M3.tint(col, 28f)
                                    addView(M3.text(ctx, 13f, 700, M3.ink(col, bt)).apply { text = ac.optString("name"); gravity = Gravity.CENTER; setPadding(ctx.dpi(14), 0, ctx.dpi(14), 0); background = M3.rounded(bt, 16f, ctx)
                                        setOnClickListener { M3.run(p, ac.optJSONObject("tap_action"), M3.str(ac, "entity"), card = card) } }, LinearLayout.LayoutParams(-2, ctx.dpi(32)).apply { marginStart = ctx.dpi(10) }) } },
                                LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = ctx.dpi(8) }) } }) }
                "chips" -> { val cs = card.optJSONArray("chips")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                    val mapped = cs.map { c -> if (!c.has("warn_below") && !c.has("warn_above")) c else JSONObject(c.toString()).apply { val st = JSONArray()
                        if (c.has("warn_below")) st.put(JSONObject().put("below", c.optDouble("warn_below")).put("color", "#f0a24a"))
                        if (c.has("warn_above")) st.put(JSONObject().put("above", c.optDouble("warn_above")).put("color", "#f0a24a"))
                        c.optJSONArray("states")?.let { a -> for (i in 0 until a.length()) st.put(a.get(i)) }; put("states", st) } }
                    M3ApplianceCard.infoChips(p, card, mapped, accent)?.let { f.add(it) } }
                "actions" -> { val all = card.optJSONArray("actions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                    val first = all.firstOrNull(); val shown = all.filter { allMet(it.opt("visible"), M3.str(it, "entity") ?: primaryEntity, now) }
                    val prim = if (first != null && first.optBoolean("primary") && shown.firstOrNull() === first) first else null
                    val rest = if (prim != null) shown.drop(1) else shown
                    if (prim != null || rest.isNotEmpty()) f.add(LinearLayout(ctx).apply {
                        fun btn(a: JSONObject, isPrim: Boolean): View { val id = M3.str(a, "entity"); val st = id?.let { p.state(it) }
                            val switchy = a.optJSONObject("tap_action")?.optString("action") == "toggle" || (id?.substringBefore('.') in SWITCHY)
                            val on = st != null && switchy && st.state in setOf("on", "open", "unlocked", "heat", "cool", "auto", "playing", "home")
                            val tint = M3.tint(accent, 24f); val soft = M3.tint(accent, 18f)
                            val bg = if (isPrim) tint else if (on) soft else M3.tint(C.TEXT, 8f); val fg = if (isPrim) M3.ink(accent, tint) else if (on) M3.ink(accent, soft) else HaUi.alpha(C.TEXT, 0.7f)
                            val label = M3.str(a, "name") ?: st?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: ""
                            return M3Button(ctx, if (isPrim) 25f else if (on) 16f else 25f, 12f).apply { bind(bg, fg, M3.str(a, "icon"), if (isPrim) M3.str(a, "name") else null, if (isPrim) 20f else 22f)
                                if (isPrim) { this.label.textSize = 15f; this.label.typeface = Theme.typeface(700) }; contentDescription = label
                                val cfg = JSONObject().put("tap_action", a.optJSONObject("tap_action") ?: JSONObject().put("action", if (id != null) "more-info" else "none"))
                                a.optJSONObject("hold_action")?.let { cfg.put("hold_action", it) }; a.optJSONObject("double_tap_action")?.let { cfg.put("double_tap_action", it) }
                                attachActions(this, p, cfg, id, "more-info", defHold = "none") } }
                        prim?.let { addView(btn(it, true), LinearLayout.LayoutParams(0, ctx.dpi(50), 1f)) }
                        for (a in rest) addView(btn(a, false), (if (prim != null) LinearLayout.LayoutParams(ctx.dpi(50), ctx.dpi(50)) else LinearLayout.LayoutParams(0, ctx.dpi(50), 1f)).apply { if (childCount > 0) marginStart = ctx.dpi(8) }) }) }
                "footer" -> if (reportedAt != null) { val held = since(reportedAt)
                    f.add(LinearLayout(ctx).apply { gravity = Gravity.CENTER
                        if (stale) { val ink = M3.ink(warnC, M3.surface); addView(IconView(ctx, 15, false).apply { set("mdi:clock-alert-outline", ink, false) }, LinearLayout.LayoutParams(ctx.dpi(15), ctx.dpi(15)).apply { marginEnd = ctx.dpi(6) })
                            addView(M3.text(ctx, 12f, 600, ink).apply { text = t("vehicle_stale").replace("{t}", held) }) }
                        else addView(M3.text(ctx, 12f, 400).apply { alpha = 0.55f; text = if (now - reportedAt < 60_000) t("vehicle_updated_now") else t("vehicle_updated").replace("{t}", held) }) }) }
            }
        }
        val e0 = card.optJSONObject("energy") ?: JSONObject()
        val ids = (listOf("battery", "range", "charging", "plugged", "charge_power", "charge_limit", "charge_end", "fuel_level", "fuel_range").mapNotNull { slotEntity(e0.opt(it)) } +
            listOfNotNull(slotEntity(card.opt("lock")), slotEntity(card.opt("location")), slotEntity(card.opt("last_updated"))) +
            (card.optJSONArray("chips")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { c -> M3.str(c, "entity") } } } ?: emptyList()) +
            (card.optJSONArray("alerts")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.flatMap { condEntities(it.opt("when")) + listOfNotNull(it.optJSONObject("action")?.let { ac -> M3.str(ac, "entity") }) } } ?: emptyList()) +
            (card.optJSONArray("actions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.flatMap { listOfNotNull(M3.str(it, "entity")) + condEntities(it.opt("visible")) } } ?: emptyList())).toSet()
        for (id in ids) { p.bind(id) { f.post { render() } }; if (p.state(id) == null) p.client?.watch(id) { f.post { render() } } }
        val tick = object : Runnable { override fun run() { if (!f.isAttachedToWindow) return; render(); f.postDelayed(this, 60_000) } }
        f.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { f.removeCallbacks(tick); f.postDelayed(tick, 60_000) }
            override fun onViewDetachedFromWindow(v: View) { f.removeCallbacks(tick) } })
        render()
        return f
    }
}
