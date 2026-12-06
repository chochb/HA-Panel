package io.github.chochb.hapanel

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * ab 2.38: Repairs and updates from the Overview as a popup. HA opens /config/repairs and /config/updates there; the
 * display has no HA settings pages, so the repairs and updates cards open these lists instead (Christoph 06.12.).
 * Repairs: open issues (not ignored) with the integration's own title and severity; fixing stays in HA.
 * Updates: available updates (not skipped) with installed → latest version and an install button (update.install).
 */
object MaintenanceSheets {
    /** HA default target of the card or a navigate to the matching /config page → popup instead. */
    fun wantsPopup(card: JSONObject, page: String): Boolean {
        val tap = card.optJSONObject("tap_action") ?: return true
        if (tap.optString("action") != "navigate") return false
        return tap.optString("navigation_path").substringBefore('?').trimEnd('/') == "/config/$page"
    }

    /** Card copy without the tap_action, so attachActions uses onTap. */
    fun withoutTap(card: JSONObject): JSONObject = JSONObject(card.toString()).apply { remove("tap_action") }

    private fun row(p: Panel, icon: String, color: Int, title: String, sub: String?, end: View?, onClick: (() -> Unit)?): View {
        val ctx = p.act
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.space(6), ctx.dpi(8), ctx.space(4), ctx.dpi(8)); minimumHeight = ctx.dpi(64)
        }
        r.addView(IconView(ctx, 24, false).apply { set(icon, color, false) }, LinearLayout.LayoutParams(ctx.dpi(40), ctx.dpi(40)))
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(8), 0) }
        texts.addView(TextView(ctx).apply {
            text = title; haFont("m", 16f); setTextColor(C.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        if (!sub.isNullOrEmpty()) texts.addView(TextView(ctx).apply {
            text = sub; haFont("s", 14f); setTextColor(C.DIM); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        r.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        end?.let { r.addView(it) }
        if (onClick != null) { r.isClickable = true; r.background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(HaUi.alpha(C.TEXT, 0.12f)), null, android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)); r.setOnClickListener { onClick() } }
        return r
    }

    private fun empty(p: Panel, text: String): View = TextView(p.act).apply {
        this.text = text; haFont("m", 14f); setTextColor(C.DIM); gravity = Gravity.CENTER
        setPadding(p.act.space(6), p.act.space(8), p.act.space(6), p.act.space(8))
    }

    // --- Repairs ---

    fun showRepairs(p: Panel) {
        val c = p.client?.takeIf { it.ready } ?: return
        val d = HaDialog(p.act, I18n.s(R.string.txt_repairs), heightFraction = 0f)
        val list = d.content
        list.addView(empty(p, "…"))
        d.show()
        c.request(JSONObject().put("type", "repairs/list_issues")) { ok, msg ->
            val all = msg.optJSONObject("result")?.optJSONArray("issues") ?: JSONArray()
            val issues = (0 until all.length()).mapNotNull { all.optJSONObject(it) }.filter { !it.optBoolean("ignored") }
            val domains = issues.flatMap { listOf(it.optString("domain"), it.optString("issue_domain")) }.filter { it.isNotEmpty() }.distinct()
            val tr = HashMap<String, String>()
            var pending = 2
            fun done() {
                if (--pending > 0) return
                list.post {
                    list.removeAllViews()
                    if (!ok || issues.isEmpty()) { list.addView(empty(p, I18n.s(R.string.txt_no_issues))); return@post }
                    for (i in issues) {
                        val dom = i.optString("domain"); val key = i.optString("translation_key")
                        val ph = i.optJSONObject("translation_placeholders")
                        var title = tr["component.$dom.issues.$key.title"] ?: key.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        ph?.keys()?.forEach { k -> title = title.replace("{$k}", ph.optString(k)) }
                        val idom = Ha.str(i, "issue_domain").ifEmpty { dom }
                        val integ = tr["component.$idom.title"] ?: idom.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        val sev = i.optString("severity")
                        val col = if (sev == "error" || sev == "critical") Theme.parse("var(--error-color)") ?: 0xFFDB4437.toInt()
                            else Theme.color("warning-color", 0xFFFFA600.toInt())
                        list.addView(row(p, if (sev == "error" || sev == "critical") "mdi:alert-circle" else "mdi:alert", col, title, integ, null, null))
                    }
                }
            }
            for (cat in listOf("issues", "title")) {
                c.request(JSONObject().put("type", "frontend/get_translations").put("language", I18n.lang).put("category", cat)
                    .put("integration", JSONArray(domains))) { ok2, m2 ->
                    if (ok2) m2.optJSONObject("result")?.optJSONObject("resources")?.let { r -> r.keys().forEach { k -> tr[k] = r.optString(k) } }
                    done()
                }
            }
        }
    }

    // --- Updates ---

    fun showUpdates(p: Panel) {
        val c = p.client?.takeIf { it.ready } ?: return
        val d = HaDialog(p.act, I18n.s(R.string.txt_updates), heightFraction = 0f)
        val list = d.content
        list.addView(empty(p, "…"))
        var open = true
        d.onDismiss = { open = false }
        val col = Theme.color("info-color", 0xFF039BE5.toInt())
        fun load() {
            c.request(JSONObject().put("type", "get_states")) { _, msg ->
                val arr = msg.optJSONArray("result") ?: JSONArray()
                val ups = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { o ->
                    val a = o.optJSONObject("attributes") ?: JSONObject()
                    o.optString("entity_id").startsWith("update.") && o.optString("state") == "on" &&
                        (a.isNull("skipped_version") || a.optString("skipped_version") != a.optString("latest_version"))
                }.sortedBy { it.optJSONObject("attributes")?.let { a -> Ha.str(a, "friendly_name") }?.lowercase() }
                list.post {
                    if (!open) return@post
                    list.removeAllViews()
                    if (ups.isEmpty()) { list.addView(empty(p, I18n.s(R.string.txt_no_updates))); return@post }
                    var busy = false
                    for (o in ups) {
                        val id = o.optString("entity_id"); val a = o.optJSONObject("attributes") ?: JSONObject()
                        // friendly_name names the device (several displays share the title "HA Panel")
                        val name = Ha.str(a, "friendly_name").ifEmpty { Ha.str(a, "title") }.ifEmpty { id }
                        val inst = Ha.str(a, "installed_version"); val latest = Ha.str(a, "latest_version")
                        val progress = a.opt("in_progress")
                        val running = progress == true || progress is Number
                        busy = busy || running
                        val sub = if (running) (if (progress is Number) "$inst → $latest · ${progress}%" else "$inst → $latest · …") else "$inst → $latest"
                        val canInstall = (a.optInt("supported_features") and 1) != 0 && !running
                        val btn = if (canInstall) d.button(I18n.s(R.string.install), false) {
                            p.call("update.install", JSONObject().put("entity_id", id))
                            list.postDelayed({ if (open) load() }, 1500)
                        } else null
                        list.addView(row(p, "mdi:package-up", col, name, sub, btn) { MoreInfo.show(p, id) })
                    }
                    // follow running installs while the popup is open
                    if (busy) list.postDelayed({ if (open) load() }, 5000)
                }
            }
        }
        d.show()
        load()
    }
}
