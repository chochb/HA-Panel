package io.github.chochb.hapanel

import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * ab 3.3.6b5 (HA-Panel#69): Mehr-Infos einer Entität, die HA nicht kennt oder die ihre Integration gerade nicht liefert
 * (computeShowUnavailableInfo: kein Zustand oder attributes.restored) – wie ha-more-info-unavailable mit Grund,
 * „Nicht verfügbar seit“ und „Letzter bekannter Zustand“ statt der Bedienelemente.
 */
object UnavailableInfo {
    /** HA computeShowUnavailableInfo(). */
    fun applies(st: EntityState?): Boolean = st == null || st.attrs.optBoolean("restored", false)

    /** Symbol, Überschrift, Text (String-IDs) wie _renderContent; entry null = nicht in der Registry, configState = Zustand des Eintrags. */
    fun describe(entry: JSONObject?, hasState: Boolean, configState: String?): Triple<String, Int, Int> {
        if (entry == null) return Triple("mdi:help-circle-outline", R.string.unavail_not_found_title, R.string.unavail_not_found)
        val dis = entry.optString("disabled_by").takeIf { it.isNotEmpty() && it != "null" }
        if (dis == null) {
            val text = when (configState) {
                "setup_retry" -> R.string.unavail_setup_retry
                "setup_error", "migration_error" -> R.string.unavail_setup_error
                "setup_in_progress" -> R.string.unavail_setup_in_progress
                "not_loaded", "failed_unload", "unload_in_progress" -> R.string.unavail_not_loaded
                else -> if (hasState) R.string.unavail_no_longer_provided else R.string.unavail_not_provided
            }
            return Triple("mdi:power-plug-off-outline", R.string.unavail_not_provided_title, text)
        }
        val text = when (dis) {
            "integration" -> R.string.unavail_disabled_integration
            "config_entry" -> R.string.unavail_disabled_config_entry
            "device" -> R.string.unavail_disabled_device
            else -> R.string.unavail_disabled_user
        }
        return Triple("mdi:cancel", R.string.unavail_disabled_title, text)
    }

    /** Integrationsname, wenn manifest/get keinen liefert: „zigbee2mqtt“ → „Zigbee2mqtt“, „template_x“ → „Template x“. */
    fun fallbackName(platform: String): String = platform.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** Letzter Zustand vor unavailable/unknown aus history_during_period (komprimiert: s, lc/lu); Paar (Zustand, bis ms) oder null. */
    fun lastKnown(states: org.json.JSONArray?, endMs: Long): Pair<String, Long>? {
        if (states == null) return null
        for (i in states.length() - 1 downTo 0) {
            val o = states.optJSONObject(i) ?: continue
            val s = o.optString("s")
            if (s.isNotEmpty() && s != "unavailable" && s != "unknown") {
                val next = states.optJSONObject(i + 1)
                val until = next?.let { n -> ((if (n.has("lc")) n.optDouble("lc") else n.optDouble("lu")) * 1000).toLong() } ?: endMs
                return s to until
            }
        }
        return null
    }

    fun view(p: Panel, id: String, into: LinearLayout) {
        val ctx = p.act
        val st = p.state(id)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(ctx.space(6), ctx.space(6), ctx.space(6), ctx.space(4)) }
        into.addView(box, LinearLayout.LayoutParams(-1, -2))
        val c = p.client
        fun render(entry: JSONObject?, cfgState: String?, integration: String, last: Pair<String, Long>?) {
            box.removeAllViews()
            val (icon, title, text) = describe(entry, st != null, cfgState)
            box.addView(IconView(ctx, 48, false).apply { set(icon, C.DIM, false) }, LinearLayout.LayoutParams(-2, -2))
            box.addView(TextView(ctx).apply {
                setText(I18n.s(title)); haFont("xl", 22f); setTextColor(C.TEXT); gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.space(4) })
            box.addView(TextView(ctx).apply {
                setText(I18n.s(text, integration)); haFont("m", 14f); setTextColor(C.DIM); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.space(2) })
            if (last != null && st != null) {
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(ctx.space(4), ctx.space(3), ctx.space(4), ctx.space(3))
                    background = HaUi.rounded(ctx, HaUi.alpha(C.TEXT, 0.05f), ctx.dpf(12f))
                }
                fun row(k: String, v: String) = card.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(TextView(ctx).apply { setText(k); haFont("m", 14f); setTextColor(C.DIM) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(TextView(ctx).apply { setText(v); haFont("m", 14f); setTextColor(C.TEXT) }, LinearLayout.LayoutParams(-2, -2))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.space(1) })
                row(I18n.s(R.string.unavail_since), android.text.format.DateUtils.getRelativeTimeSpanString(last.second, System.currentTimeMillis(), 60_000L).toString())
                row(I18n.s(R.string.unavail_last_known), Registry.translateState(id, last.first, st.attrs.optString("device_class")) ?: last.first)
                box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.space(4) })
            }
        }
        val pl0 = Registry.platformOf(id).orEmpty()
        render(JSONObject().put("platform", pl0), null, fallbackName(pl0), null)
        if (c == null) return
        c.request(JSONObject().put("type", "config/entity_registry/get").put("entity_id", id)) { ok, r ->
            val notFound = !ok && r.optJSONObject("error")?.optString("code").let { it == "not_found" } || (!ok && r.optString("code") == "not_found")
            val entry = if (ok) (r.optJSONObject("result") ?: r) else if (notFound) null else JSONObject().put("platform", pl0)
            val platform = entry?.optString("platform").orEmpty().ifEmpty { pl0 }
            var integration = fallbackName(platform)
            var cfgState: String? = null
            var last: Pair<String, Long>? = null
            fun again() = ctx.runOnUiThread { render(entry, cfgState, integration, last) }
            again()
            if (platform.isNotEmpty()) c.request(JSONObject().put("type", "manifest/get").put("integration", platform)) { mok, m ->
                (if (mok) (m.optJSONObject("result") ?: m) else null)?.optString("name")?.takeIf { it.isNotEmpty() }?.let { integration = it; again() }
            }
            entry?.optString("config_entry_id")?.takeIf { it.isNotEmpty() && it != "null" && platform.isNotEmpty() }?.let { ceid ->
                c.request(JSONObject().put("type", "config_entries/get").put("domain", platform)) { cok, cr ->
                    val arr = if (cok) cr.optJSONArray("result") else null
                    (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optJSONObject(it) }.firstOrNull { it.optString("entry_id") == ceid }
                        ?.optString("state")?.let { cfgState = it; again() }
                }
            }
            // wie HA: kurze Zeiträume zuerst (1, 7, 30 Tage) bis zum letzten Wechsel
            if (st != null) {
                val end = if (st.lc > 0) (st.lc * 1000).toLong() else System.currentTimeMillis()
                fun hist(days: List<Int>) {
                    val dd = days.firstOrNull() ?: return
                    c.request(JSONObject().put("type", "history/history_during_period")
                        .put("start_time", Prefetch.iso(end - dd * 86_400_000L)).put("end_time", Prefetch.iso(end))
                        .put("entity_ids", org.json.JSONArray().put(id)).put("minimal_response", true).put("no_attributes", true)) { hok, h ->
                        val res = if (hok) (h.optJSONObject("result") ?: h) else null
                        val found = lastKnown(res?.optJSONArray(id), end)
                        if (found != null) { last = found; again() } else if (hok) hist(days.drop(1))
                    }
                }
                hist(listOf(1, 7, 30))
            }
        }
    }
}
