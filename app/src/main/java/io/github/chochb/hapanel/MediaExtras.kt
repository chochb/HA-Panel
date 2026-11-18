package io.github.chochb.hapanel

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Detail-Dialog Mediaplayer: „Medien durchsuchen“ (media_player/browse_media, Abspielen mit play_media) und
 * „Lautsprecher“ (Gruppieren: media_player.join/unjoin) wie die Tasten in more-info-media_player.
 */
object MediaExtras {
    const val F_BROWSE_MEDIA = 131072
    const val F_GROUPING = 524288

    private val CLASS_ICON = mapOf(
        "album" to "mdi:album", "app" to "mdi:application", "artist" to "mdi:account-music", "channel" to "mdi:television-classic",
        "composer" to "mdi:account-music-outline", "contributing_artist" to "mdi:account-music", "directory" to "mdi:folder",
        "episode" to "mdi:television-classic", "game" to "mdi:gamepad-variant", "genre" to "mdi:drama-masks",
        "image" to "mdi:image", "movie" to "mdi:movie", "music" to "mdi:music", "playlist" to "mdi:playlist-music",
        "podcast" to "mdi:podcast", "season" to "mdi:television-classic", "track" to "mdi:file-music",
        "tv_show" to "mdi:television-classic", "url" to "mdi:web", "video" to "mdi:video")

    /** Medienbrowser als Dialog: Ebenen mit Zurück, Einträge mit Bild bzw. Symbol; Ordner öffnen, Abspielbares abspielen. */
    fun browse(p: Panel, id: String) {
        val ctx = p.act
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val stack = ArrayList<Pair<String?, String?>>()     // (media_content_id, media_content_type)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(C.DIALOG); cornerRadius = ctx.dpf(Theme.len("var(--ha-border-radius-2xl)") ?: 20f) }
        }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.dpi(8), ctx.dpi(8), ctx.dpi(16), ctx.dpi(8)) }
        val back = iconButton(ctx, "mdi:arrow-left") {}
        val title = TextView(ctx).apply { haFont("xl", 20f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        head.addView(back, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
        head.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(8) })
        head.addView(iconButton(ctx, "mdi:close") { d.dismiss() }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, ctx.dpi(12)) }
        root.addView(head)
        root.addView(ScrollView(ctx).apply { addView(list) }, LinearLayout.LayoutParams(MATCH, 0, 1f))

        fun load() {
            val (cid, ctype) = stack.lastOrNull() ?: (null to null)
            back.visibility = if (stack.size > 1) View.VISIBLE else View.INVISIBLE
            list.removeAllViews()
            list.addView(TextView(ctx).apply { text = I18n.s(R.string.history_loading); setTextColor(C.DIM); setPadding(ctx.dpi(24), ctx.dpi(16), 0, ctx.dpi(16)) })
            val req = JSONObject().put("type", "media_player/browse_media").put("entity_id", id)
            if (cid != null) req.put("media_content_id", cid).put("media_content_type", ctype ?: "")
            p.client?.request(req) { ok, msg ->
                val r = msg.optJSONObject("result")
                list.post {
                    list.removeAllViews()
                    title.text = r?.optString("title").orEmpty().ifEmpty { I18n.s(R.string.browse_media) }
                    val ch = r?.optJSONArray("children") ?: JSONArray()
                    if (!ok || ch.length() == 0) {
                        list.addView(TextView(ctx).apply { text = if (!ok) msg.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { I18n.s(R.string.history_error) } else I18n.s(R.string.browse_empty)
                            setTextColor(C.DIM); setPadding(ctx.dpi(24), ctx.dpi(16), ctx.dpi(24), ctx.dpi(16)) })
                        return@post
                    }
                    for (i in 0 until ch.length()) {
                        val item = ch.optJSONObject(i) ?: continue
                        val canPlay = item.optBoolean("can_play"); val canExpand = item.optBoolean("can_expand")
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            setPadding(ctx.dpi(16), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6)); minimumHeight = ctx.dpi(56)
                            background = pressBg(ctx, Color.TRANSPARENT, HaUi.alpha(C.TEXT, 0.12f))
                        }
                        val thumbUrl = item.optString("thumbnail").takeIf { u -> u.isNotEmpty() && u != "null" }
                        if (thumbUrl != null) {
                            val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                                outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(4f)) } } }
                            Images.load(thumbUrl, img, ctx.dpi(48))
                            row.addView(img, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                        } else row.addView(IconView(ctx, 24, false).apply {
                            set(CLASS_ICON[item.optString("children_media_class").ifEmpty { item.optString("media_class") }] ?: if (canExpand) "mdi:folder" else "mdi:music", C.DIM, false)
                            gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                        row.addView(TextView(ctx).apply { text = item.optString("title"); haFont("m", 14f); setTextColor(C.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.dpi(16) })
                        fun play() { p.callEntity("media_player.play_media", id, JSONObject().put("media_content_id", item.optString("media_content_id")).put("media_content_type", item.optString("media_content_type"))); d.dismiss() }
                        if (canPlay && canExpand) row.addView(iconButton(ctx, "mdi:play") { play() }, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                        row.setOnClickListener {
                            if (canExpand) { stack += item.optString("media_content_id") to item.optString("media_content_type"); load() }
                            else if (canPlay) play()
                        }
                        list.addView(row, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
                    }
                }
            }
        }
        back.setOnClickListener { if (stack.size > 1) { stack.removeAt(stack.size - 1); load() } }
        stack += null to null
        load()
        d.setContentView(root)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val dm = ctx.resources.displayMetrics
        d.window?.setLayout((dm.widthPixels * 0.94).toInt(), (dm.heightPixels * 0.8).toInt())
        d.show()
    }

    /** Lautsprecher gruppieren wie dialog-join-media-players: Geräte derselben Integration mit GROUPING. */
    fun group(p: Panel, id: String) {
        val ctx = p.act
        val c = p.client ?: return
        c.request(JSONObject().put("type", "get_states")) { ok, msg ->
            val arr = msg.optJSONArray("result") ?: return@request
            val pl = Registry.platformOf(id)
            val cands = ArrayList<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val e = o.optString("entity_id")
                if (!e.startsWith("media_player.") || e == id) continue
                val a = o.optJSONObject("attributes") ?: continue
                if (a.optInt("supported_features", 0) and F_GROUPING == 0) continue
                if (pl != null && Registry.platformOf(e) != null && Registry.platformOf(e) != pl) continue
                cands += e to a.optString("friendly_name").ifEmpty { e }
            }
            val members = p.state(id)?.attrs?.optJSONArray("group_members")?.let { j -> (0 until j.length()).map { j.optString(it) } } ?: emptyList()
            val checked = BooleanArray(cands.size) { cands[it].first in members }
            p.act.runOnUiThread {
                AlertDialog.Builder(ctx).setTitle(I18n.s(R.string.join_title))
                    .setMultiChoiceItems(cands.map { it.second }.toTypedArray(), checked) { _, i, v -> checked[i] = v }
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(I18n.s(R.string.apply)) { _, _ ->
                        val add = cands.filterIndexed { i, x -> checked[i] && x.first !in members }.map { it.first }
                        val remove = cands.filterIndexed { i, x -> !checked[i] && x.first in members }.map { it.first }
                        if (add.isNotEmpty()) p.callEntity("media_player.join", id, JSONObject().put("group_members", JSONArray(add)))
                        for (r in remove) p.callEntity("media_player.unjoin", r)
                    }.show()
            }
        }
    }
}
