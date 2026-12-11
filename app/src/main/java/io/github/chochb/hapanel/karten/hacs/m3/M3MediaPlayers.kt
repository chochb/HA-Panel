package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * m3-media-card 2.17 (#125, shared/media-players.ts): `players` = mehrere Player in einer Karte und
 * `hide_when_idle`. Die eigentliche Karte baut [M3MediaCard] für den gerade gezeigten Player; diese Hülle wählt ihn
 * (gewählt, sonst der spielende), zeigt „+N“ und öffnet per Halten oder „+N“ die Liste (wechseln, koppeln,
 * Gruppenlautstärke). Ab 3.1b1.
 */
object M3MediaPlayers {
    private const val GROUPING = 524288
    private val ACTIVE = setOf("playing", "paused", "buffering")
    const val INNER = "_m3_players_inner"

    fun list(card: JSONObject): List<String> {
        val main = M3.str(card, "entity") ?: return emptyList()
        val extra = M3.list(card.optJSONArray("players")).mapNotNull { when (it) { is String -> it; is JSONObject -> it.optString("entity"); else -> null } }
            .filter { it.startsWith("media_player.") }
        return (listOf(main) + extra).distinct()
    }

    /** Hülle nötig: weitere Player oder hide_when_idle. */
    fun needed(card: JSONObject): Boolean = !card.optBoolean(INNER) && (list(card).size > 1 || M3.bool(card, "hide_when_idle", false))

    private fun group(p: Panel, id: String): List<String> =
        p.state(id)?.attrs?.optJSONArray("group_members")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } } ?: emptyList()

    /** Zeilen: Mitläufer einer Gruppe stehen unter ihrem Leiter (playerRows). */
    private fun rows(p: Panel, all: List<String>): List<String> {
        val under = HashSet<String>()
        for (id in all) { val g = group(p, id); if (g.size > 1 && g[0] == id) g.drop(1).filter { it != id && it in all }.forEach { under += it } }
        return all.filter { it !in under }
    }

    private fun active(p: Panel, rows: List<String>, picked: String?): String =
        picked?.takeIf { it in rows } ?: rows.firstOrNull { p.state(it)?.state == "playing" } ?: rows.firstOrNull { p.state(it)?.state in ACTIVE } ?: rows.firstOrNull() ?: ""

    private fun canGroup(p: Panel, id: String): Boolean { val s = p.state(id) ?: return false
        return s.state != "unavailable" && (s.attrs.optInt("supported_features", 0) and GROUPING) != 0 }

    fun wrap(card: JSONObject, p: Panel, build: (JSONObject) -> View?): View {
        val ctx = p.act
        val all = list(card)
        val box = FrameLayout(ctx)
        var picked: String? = null
        var pickedPlayed = false
        var shown: String? = null
        val more = M3.text(ctx, 12f, 700).apply { gravity = Gravity.CENTER; setPadding(ctx.dpi(10), 0, ctx.dpi(10), 0)
            background = M3.rounded(M3.tint(C.TEXT, 10f), 12f, ctx) }
        lateinit var openMenu: () -> Unit
        more.setOnClickListener { openMenu() }

        // hide_when_idle: sichtbar bei Wiedergabe/Pause/Puffern; „idle“ nur mit Rest in der Warteschlange (einmal je Stopp)
        var idleKey: String? = null; var idleQueue: Boolean? = null
        lateinit var applyHiddenRef: () -> Unit
        fun resumable(id: String): Boolean {
            val s = p.state(id) ?: return false
            if (s.state in ACTIVE) return true
            if (s.state != "idle") return false
            val key = "$id:${s.lc}"
            if (idleKey != key) { idleKey = key; idleQueue = null
                p.client?.request(JSONObject().put("type", "media_player/browse_media").put("entity_id", id).put("media_content_id", "").put("media_content_type", "queue")) { ok, msg ->
                    val ch = if (ok) msg.optJSONObject("result")?.optJSONArray("children") else null
                    val left = ch != null && (0 until ch.length()).any { ch.optJSONObject(it)?.optBoolean("can_play") == true }
                    box.post { if (idleKey == key) { idleQueue = left; applyHiddenRef() } } } }
            return idleQueue ?: (box.visibility == View.VISIBLE)
        }
        fun applyHidden() {
            if (!M3.bool(card, "hide_when_idle", false)) return
            val vis = if (shown?.let { resumable(it) } == true) View.VISIBLE else View.GONE
            if (box.visibility != vis) box.visibility = vis
        }
        applyHiddenRef = { applyHidden() }
        fun rebuild() {
            val r = rows(p, all)
            // gewählter Player wird freigegeben, wenn er nach dem Spielen ruht und ein anderer spielt (releasePick)
            picked?.let { pk -> if (p.state(pk)?.state in ACTIVE) pickedPlayed = true
                else if (pickedPlayed && r.any { it != pk && p.state(it)?.state == "playing" }) { picked = null; pickedPlayed = false } }
            val cur = active(p, r, picked)
            if (cur != shown) {
                shown = cur
                val c2 = JSONObject(card.toString()).put("entity", cur).put(INNER, true)
                box.removeAllViews()
                build(c2)?.let { box.addView(it, FrameLayout.LayoutParams(-1, -2)) }
                if (r.size > 1) box.addView(more, FrameLayout.LayoutParams(-2, ctx.dpi(24), Gravity.TOP or Gravity.END).apply { topMargin = ctx.dpi(10); marginEnd = ctx.dpi(10) })
            }
            more.text = "+${r.size - 1}"
            applyHidden()
        }
        openMenu = {
            val cur = shown ?: all.first()
            val dlg = M3SheetDialog(p, card, M3.t(ctx, "media_players_title"), "mdi:speaker-multiple", M3.MEDIA)
            val grouping = card.optBoolean("player_grouping", true)
            for (id in rows(p, all)) {
                val s = p.state(id); val isCur = id == cur
                val name = s?.attrs?.optString("friendly_name")?.ifEmpty { null } ?: id
                val inGroup = id != cur && id in group(p, cur)
                dlg.content.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(12), 0, ctx.dpi(8), 0)
                    background = M3.rounded(if (isCur) M3.tint(M3.MEDIA, 16f) else M3.tint(C.TEXT, 5f), 18f, ctx)
                    addView(IconView(ctx, 22, false).apply { set(s?.attrs?.optString("icon")?.ifEmpty { null } ?: "mdi:speaker", if (isCur) M3.ink(M3.MEDIA, M3.surface) else C.TEXT, false) })
                    addView(LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL
                        addView(M3.text(ctx, 14f, 600).apply { text = name; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                        val sub = (s?.attrs?.optString("media_title")?.ifEmpty { null } ?: s?.let { Ha.stateText(id, it) } ?: "").let { if (inGroup) "${M3.t(ctx, "media_players_grouped")} · $it" else it }
                        addView(M3.text(ctx, 12f, 400).apply { text = sub; alpha = 0.6f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                    if (grouping && !isCur && canGroup(p, cur) && canGroup(p, id)) addView(M3.text(ctx, 12f, 600).apply {
                        text = M3.t(ctx, if (inGroup) "media_players_ungroup" else "media_players_group"); gravity = Gravity.CENTER
                        setPadding(ctx.dpi(12), 0, ctx.dpi(12), 0); background = M3.rounded(if (inGroup) M3.tint(M3.MEDIA, 24f) else M3.tint(C.TEXT, 8f), 16f, ctx)
                        setOnClickListener {
                            if (inGroup) p.call("media_player.unjoin", JSONObject().put("entity_id", id))
                            else p.call("media_player.join", JSONObject().put("entity_id", cur), JSONObject().put("group_members", JSONArray().put(id)))
                            dlg.dismiss() } }, LinearLayout.LayoutParams(-2, ctx.dpi(32)))
                    setOnClickListener { picked = id; pickedPlayed = false; dlg.dismiss(); rebuild() }
                }, LinearLayout.LayoutParams(-1, ctx.dpi(60)).apply { topMargin = ctx.dpi(6) })
            }
            // Gruppenlautstärke: Verhältnis der Räume bleibt (groupVolumeCalls)
            val members = group(p, cur).let { g -> if (g.size > 1) listOf(cur) + g.filter { it != cur } else emptyList() }
            val levels = members.mapNotNull { m -> p.state(m)?.attrs?.takeIf { it.has("volume_level") }?.optDouble("volume_level")?.takeIf { !it.isNaN() } }
            if (grouping && members.size > 1 && levels.isNotEmpty()) {
                val mean = levels.average()
                dlg.content.addView(M3.text(ctx, 13f, 600).apply { text = M3.t(ctx, "media_players_all"); alpha = 0.7f }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dpi(14) })
                dlg.content.addView(HaSlider(ctx) { fr ->
                    for (m in members) { val own = p.state(m)?.attrs?.takeIf { it.has("volume_level") }?.optDouble("volume_level") ?: continue
                        val next = if (mean > 0) own * (fr / mean) else fr.toDouble()
                        p.call("media_player.volume_set", JSONObject().put("entity_id", m), JSONObject().put("volume_level", Math.round(next.coerceIn(0.0, 1.0) * 100) / 100.0)) }
                }.apply { color = M3.MEDIA; set(mean.toFloat()) }, LinearLayout.LayoutParams(-1, ctx.dpi(42)).apply { topMargin = ctx.dpi(6) })
            }
            dlg.show()
        }
        box.setOnLongClickListener { openMenu(); true }
        var pending = false
        for (id in all) p.bind(id) { if (!pending) { pending = true; box.post { pending = false; rebuild() } } }
        rebuild()
        return box
    }
}
