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

    /** Vorgeladene Ebenen des Medienbrowsers (entity|content_id → Antwort) und Gruppier-Kandidaten je Entität. */
    private val browseCache = HashMap<String, JSONObject>()
    private val candCache = HashMap<String, List<Pair<String, String>>>()

    /** Beim Öffnen des Detail-Dialogs: oberste Medienebene und Lautsprecher-Liste schon laden. */
    fun prefetch(p: Panel, id: String) {
        val sf = p.state(id)?.attrs?.optInt("supported_features", 0) ?: 0
        if (sf and F_BROWSE_MEDIA != 0) p.client?.request(JSONObject().put("type", "media_player/browse_media").put("entity_id", id)) { ok, msg ->
            msg.optJSONObject("result")?.takeIf { ok }?.let { synchronized(browseCache) { browseCache["$id|"] = it } }
        }
        if (sf and F_GROUPING != 0) candidates(p, id) {}
    }

    private fun candidates(p: Panel, id: String, done: (List<Pair<String, String>>) -> Unit) {
        val c = p.client ?: return
        c.request(JSONObject().put("type", "get_states")) { _, msg ->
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
            synchronized(candCache) { candCache[id] = cands }
            done(cands)
        }
    }

    private val CLASS_ICON = mapOf(
        "album" to "mdi:album", "app" to "mdi:application", "artist" to "mdi:account-music", "channel" to "mdi:television-classic",
        "composer" to "mdi:account-music-outline", "contributing_artist" to "mdi:account-music", "directory" to "mdi:folder",
        "episode" to "mdi:television-classic", "game" to "mdi:gamepad-variant", "genre" to "mdi:drama-masks",
        "image" to "mdi:image", "movie" to "mdi:movie", "music" to "mdi:music", "playlist" to "mdi:playlist-music",
        "podcast" to "mdi:podcast", "season" to "mdi:television-classic", "track" to "mdi:file-music",
        "tv_show" to "mdi:television-classic", "url" to "mdi:web", "video" to "mdi:video")

    /** Medienbrowser als Dialog: Ebenen mit Zurück, Einträge mit Bild bzw. Symbol; Ordner öffnen, Abspielbares abspielen. */
    fun browse(p: Panel, id: String, start: SaverMusic.BrowseStart? = null) {
        val ctx = p.act
        val stack = ArrayList<Pair<String?, String?>>()     // (media_content_id, media_content_type)
        var openTitle = start?.open                          // ab 3.4.5b5: diesen Eintrag der Startebene gleich öffnen
        var findTrack = start?.find                          // ab 3.4.5b7: laufende Playlist über die Herkunft öffnen
        // wie dialog-media-player-browse: ha-dialog, Titel = aktuelle Ebene, Zurück-Pfeil statt Schließen in Unterebenen
        val d = HaDialog(ctx, I18n.s(R.string.browse_media), heightFraction = 0.8f)
        val title = d.titleView
        val list = d.content.apply { setPadding(0, ctx.space(2), 0, ctx.space(3)) }

        fun load() {
            val (cid, ctype) = stack.lastOrNull() ?: (null to null)
            d.navigation(stack.size > 1) { if (stack.size > 1) { stack.removeAt(stack.size - 1); load() } }
            list.removeAllViews()
            list.addView(TextView(ctx).apply { text = I18n.s(R.string.history_loading); setTextColor(C.DIM); setPadding(ctx.dpi(24), ctx.dpi(16), 0, ctx.dpi(16)) })
            val req = JSONObject().put("type", "media_player/browse_media").put("entity_id", id)
            if (cid != null) req.put("media_content_id", cid).put("media_content_type", ctype ?: "")
            val key = "$id|${cid.orEmpty()}"
            fun show(ok: Boolean, msg: JSONObject) {
                val r = msg.optJSONObject("result")
                if (ok && r != null) synchronized(browseCache) { browseCache[key] = r }
                list.post {
                    list.removeAllViews()
                    title.text = r?.optString("title").orEmpty().ifEmpty { I18n.s(R.string.browse_media) }
                    val ch = r?.optJSONArray("children") ?: JSONArray()
                    findTrack?.let { _ ->
                        findTrack = null
                        val pls = (0 until ch.length()).mapNotNull { ch.optJSONObject(it) }.filter { it.optBoolean("can_expand") }
                        if (ok && pls.isNotEmpty()) {
                            list.removeAllViews()
                            list.addView(TextView(ctx).apply { text = I18n.s(R.string.browse_finding_playlist); setTextColor(C.DIM); setPadding(ctx.dpi(24), ctx.dpi(16), 0, ctx.dpi(16)) })
                            // Herkunft von Music Assistant (nur über die HOMEii Flow Engine); ohne sie bleibt der Ordner Playlists
                            SaverMusic.fetchOrigin(p.client, id, p.state(id)?.attrs) { origin ->
                                list.post { if (origin != null) { stack += origin.id to origin.type; load() } else show(ok, msg) }
                            }
                            return@post
                        }
                    }
                    openTitle?.let { want ->
                        openTitle = null
                        // Music Assistant nennt Alben „Künstler - Album“: genauer Treffer zuerst, sonst Endung
                        val items = (0 until ch.length()).mapNotNull { ch.optJSONObject(it) }.filter { it.optBoolean("can_expand") }
                        val hit = items.firstOrNull { it.optString("title").trim().equals("${start?.artist} - $want", true) }
                            ?: items.firstOrNull { SaverMusic.matchesAlbum(it.optString("title"), want, start?.artist) }
                        if (hit != null) { stack += hit.optString("media_content_id") to hit.optString("media_content_type"); load(); return@post }
                    }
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
                            setPadding(ctx.space(6), ctx.dpi(6), ctx.space(4), ctx.dpi(6)); minimumHeight = ctx.dpi(56)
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
                        if (canPlay && canExpand) row.addView(d.plainIcon("mdi:play") { play() }, LinearLayout.LayoutParams(ctx.dpi(48), ctx.dpi(48)))
                        row.setOnClickListener {
                            if (canExpand) { stack += item.optString("media_content_id") to item.optString("media_content_type"); load() }
                            else if (canPlay) play()
                        }
                        list.addView(row, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
                    }
                }
            }
            // vorgeladen: sofort zeigen; sonst laden
            val cached = synchronized(browseCache) { browseCache[key] }
            if (cached != null) show(true, JSONObject().put("result", cached)) else p.client?.request(req) { ok, msg -> show(ok, msg) }
        }
        stack += null to null
        if (start != null) stack += start.id to start.type   // Zurück führt zur Wurzel
        load()
        d.show()
    }

    /** Lautsprecher gruppieren wie dialog-join-media-players: Geräte derselben Integration mit GROUPING. */
    fun group(p: Panel, id: String) {
        val ctx = p.act
        val cached = synchronized(candCache) { candCache[id] }
        if (cached != null) showGroup(p, id, cached) else candidates(p, id) { showGroup(p, id, it) }
    }

    /** Wie dialog-join-media-players: eigenes Gerät (fest), übrige als ha-media-player-toggle; Alle auswählen, Abbrechen, Übernehmen. */
    private fun showGroup(p: Panel, id: String, cands: List<Pair<String, String>>) {
        p.act.runOnUiThread {
            val ctx = p.act
            val members = p.state(id)?.attrs?.optJSONArray("group_members")?.let { j -> (0 until j.length()).map { j.optString(it) } } ?: emptyList()
            val selected = LinkedHashSet(cands.map { it.first }.filter { it in members })
            val dlg = HaDialog(p.act, I18n.s(R.string.media_players))
            dlg.content.setPadding(ctx.space(6), ctx.space(6), ctx.space(6), 0)
            val switches = ArrayList<RowSwitch>()
            fun row(eid: String, name: String, checked: Boolean, disabled: Boolean) {
                val st = p.state(eid)
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(IconView(ctx, 24, false).apply {
                    set(when (st?.state) { "playing" -> "mdi:speaker-play"; "paused" -> "mdi:speaker-pause"; else -> "mdi:speaker" }, Theme.color("state-icon-color", C.DIM), false)
                    gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ctx.dpi(24), ctx.dpi(24)))
                val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                info.addView(TextView(ctx).apply { text = name; haFont("m", 14f); setTextColor(C.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                (Registry.area(eid) ?: Registry.device(eid))?.let { sec -> info.addView(TextView(ctx).apply { text = sec; haFont("s", 12f); setTextColor(C.DIM); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }) }
                r.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ctx.space(4); marginEnd = ctx.space(4) })
                lateinit var sw: RowSwitch
                sw = RowSwitch(ctx) { if (selected.contains(eid)) selected.remove(eid) else selected.add(eid); sw.checked = eid in selected }
                sw.checked = checked; sw.isEnabled = !disabled; sw.alpha = if (disabled) 0.5f else 1f
                if (!disabled) switches += sw.also { it.tag = eid }
                r.addView(sw)
                dlg.content.addView(r, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.space(4) })
            }
            row(id, p.state(id)?.let { Ha.friendly(it, id) } ?: id, true, true)
            for ((e, n) in cands) row(e, n, e in selected, false)
            dlg.headerAction(I18n.s(R.string.select_all)) { selected.addAll(cands.map { it.first }); switches.forEach { it.checked = true } }
            dlg.footerAction(I18n.s(R.string.cancel), false) { dlg.dismiss() }
            dlg.footerAction(I18n.s(R.string.apply), true) {
                val add = selected.filter { it !in members }
                val remove = members.filter { it != id && it !in selected && cands.any { c -> c.first == it } }
                if (selected.isNotEmpty() && (add.isNotEmpty() || remove.isNotEmpty())) p.callEntity("media_player.join", id, JSONObject().put("group_members", JSONArray(selected.toList())))
                for (r in remove) p.callEntity("media_player.unjoin", r)
                dlg.dismiss()
            }
            dlg.show()
        }
    }
}
