package io.github.chochb.hapanel

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bibliothek der m3-media-card im M3-Blatt (media-sheet.ts): Kopf mit Zurück (Unterebene), Titel der Ebene und Schließen;
 * Einträge als Zeilen (Bild bzw. Symbol im Feld, Titel, Pfeil bzw. Abspielen). Ordner öffnen, Abspielbares spielt und schließt.
 */
object M3MediaLibrary {
    private val CLASS_ICON = mapOf("album" to "mdi:album", "app" to "mdi:application", "artist" to "mdi:account-music", "channel" to "mdi:television-classic",
        "directory" to "mdi:folder", "episode" to "mdi:television-classic", "genre" to "mdi:drama-masks", "image" to "mdi:image", "movie" to "mdi:movie",
        "music" to "mdi:music", "playlist" to "mdi:playlist-music", "podcast" to "mdi:podcast", "track" to "mdi:file-music",
        "tv_show" to "mdi:television-classic", "url" to "mdi:web", "video" to "mdi:video")

    private val NON_MUSIC_SOURCES = setOf("ai_task", "camera", "image", "image_upload", "tts", "shelly", "tapo_control", "motioneye", "frigate", "nest",
        "unifiprotect", "reolink", "xiaomi_miio", "synology_dsm", "immich", "google_photos", "netatmo", "ring")
    /** shared/media-links.ts isMusicSource: nur die oberste Ebene, nach Domain der media-source. */
    fun isMusicSource(contentId: String?): Boolean {
        val m = Regex("^media-source://([^/]+)").find(contentId ?: "") ?: return true
        return m.groupValues[1] !in NON_MUSIC_SOURCES
    }

    fun show(p: Panel, card: JSONObject, id: String, accent: Int) {
        val ctx = p.act
        val stack = ArrayList<Pair<String?, String?>>()
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        var handle: M3Sheet.Handle? = null
        val well = M3.tint(accent, 20f)
        val rowBg = M3.tint(C.TEXT, 5f)
        // Kopf: Symbolfeld (Bibliothek) bzw. Zurück, Titel, Schließen
        val iconBox = FrameLayout(ctx).apply { background = M3.rounded(well, 16f, ctx) }
        val icon = IconView(ctx, 22, false).apply { gravity = Gravity.CENTER }
        iconBox.addView(icon, FrameLayout.LayoutParams(-1, -1))
        val title = M3.text(ctx, 18f, 700, C.TEXT, 2)
        col.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, ctx.dpi(16))
            addView(iconBox, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)).apply { marginEnd = ctx.dpi(12) })
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(FrameLayout(ctx).apply { background = M3.rounded(rowBg, 17f, ctx); contentDescription = M3.t(ctx, "detail_close")
                addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:close", C.TEXT, false) }, FrameLayout.LayoutParams(-1, -1))
                setOnClickListener { handle?.close?.invoke(null) } }, LinearLayout.LayoutParams(ctx.dpi(34), ctx.dpi(34)).apply { marginStart = ctx.dpi(12) })
        })
        // Reiter Warteschlange | Bibliothek (nur, wenn der Player eine Browse-Ebene „queue“ hat)
        var tab = "library"
        val tabs = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; background = M3.rounded(rowBg, 20f, ctx); setPadding(ctx.dpi(4), ctx.dpi(4), ctx.dpi(4), ctx.dpi(4)) }
        col.addView(tabs, LinearLayout.LayoutParams(-1, ctx.dpi(44)).apply { bottomMargin = ctx.dpi(12) })
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list, LinearLayout.LayoutParams(-1, -2))
        val minH = (ctx.resources.displayMetrics.heightPixels * 0.5f).toInt()
        list.minimumHeight = minH

        fun note(text: String) = list.addView(M3.text(ctx, 14f, 400).apply { this.text = text; alpha = 0.6f; setPadding(0, ctx.dpi(12), 0, ctx.dpi(12)) })

        lateinit var load: () -> Unit
        load = {
            val deep = tab == "library" && stack.size > 1
            icon.set(if (deep) "mdi:arrow-left" else "mdi:music-box-multiple", M3.ink(accent, well), false)
            iconBox.setOnClickListener(if (deep) View.OnClickListener { stack.removeAt(stack.size - 1); load() } else null)
            iconBox.isClickable = deep
            list.removeAllViews()
            if (title.text.isNullOrEmpty()) title.text = M3.t(ctx, "media_browse_root")
            val (cid, ctype) = if (tab == "queue") ("" to "queue") else stack.last()
            val req = JSONObject().put("type", "media_player/browse_media").put("entity_id", id)
            if (cid != null) req.put("media_content_id", cid).put("media_content_type", ctype ?: "")
            p.client?.request(req) { ok, msg -> list.post {
                list.removeAllViews()
                val r = msg.optJSONObject("result")
                title.text = r?.optString("title").orEmpty().ifEmpty { M3.t(ctx, "media_browse_root") }
                val ch = r?.optJSONArray("children") ?: JSONArray()
                if (!ok) { note(M3.t(ctx, "media_browse_error")); return@post }
                if (ch.length() == 0) { note(M3.t(ctx, "media_browse_empty")); return@post }
                for (i in 0 until ch.length()) {
                    val item = ch.optJSONObject(i) ?: continue
                    // library_sources: music (m3-cards 2.19): oben keine Kamera-, Bild-, Sprach- und Aufnahme-Quellen
                    if (!deep && tab != "queue" && card.optString("library_sources") == "music" && !isMusicSource(item.optString("media_content_id"))) continue
                    val canPlay = item.optBoolean("can_play"); val canExpand = item.optBoolean("can_expand")
                    fun play() { p.callEntity("media_player.play_media", id, JSONObject().put("media_content_id", item.optString("media_content_id"))
                        .put("media_content_type", item.optString("media_content_type"))); handle?.close?.invoke(null) }
                    list.addView(LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(ctx.dpi(8), ctx.dpi(6), ctx.dpi(8), ctx.dpi(6)); background = M3.rounded(rowBg, 15f, ctx); minimumHeight = ctx.dpi(56)
                        val thumb = item.optString("thumbnail").takeIf { it.isNotEmpty() && it != "null" }
                        val box = FrameLayout(ctx).apply { background = M3.rounded(well, 12f, ctx); clipToOutline = true
                            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.dpf(12f)) } } }
                        if (thumb != null) box.addView(ImageView(ctx).apply {
                            // Quellen-Logos (brands) ganz zeigen, Cover füllen
                            if (thumb.contains("/brands/")) { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(ctx.dpi(7), ctx.dpi(7), ctx.dpi(7), ctx.dpi(7)) } else scaleType = ImageView.ScaleType.CENTER_CROP
                            Images.load(thumb, this, ctx.dpi(44)) }, FrameLayout.LayoutParams(-1, -1))
                        else box.addView(IconView(ctx, 22, false).apply { gravity = Gravity.CENTER
                            set(CLASS_ICON[item.optString("children_media_class").ifEmpty { item.optString("media_class") }] ?: if (canExpand) "mdi:folder" else "mdi:music", M3.ink(accent, well), false) },
                            FrameLayout.LayoutParams(-1, -1))
                        addView(box, LinearLayout.LayoutParams(ctx.dpi(44), ctx.dpi(44)))
                        addView(M3.text(ctx, 14f, 600, C.TEXT, 2).apply { text = item.optString("title") }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ctx.dpi(12) })
                        if (canPlay) addView(FrameLayout(ctx).apply { background = M3.rounded(accent, 18f, ctx); contentDescription = M3.t(ctx, "media_browse_play", "title" to item.optString("title"))
                            addView(IconView(ctx, 18, false).apply { gravity = Gravity.CENTER; set("mdi:play", M3.on(accent), false) }, FrameLayout.LayoutParams(-1, -1))
                            setOnClickListener { play() } }, LinearLayout.LayoutParams(ctx.dpi(36), ctx.dpi(36)).apply { marginStart = ctx.dpi(8) })
                        if (canExpand) addView(IconView(ctx, 18, false).apply { set("mdi:chevron-right", C.TEXT, false); alpha = 0.4f }, LinearLayout.LayoutParams(ctx.dpi(20), ctx.dpi(20)).apply { marginStart = ctx.dpi(6) })
                        setOnClickListener { if (canExpand) { stack += item.optString("media_content_id") to item.optString("media_content_type"); load() } else if (canPlay) play() }
                    }, LinearLayout.LayoutParams(-1, -2).apply { if (list.childCount > 0) topMargin = ctx.dpi(6) })
                }
                handle?.toTop?.invoke()
            } }
        }
        stack += null to null
        fun drawTabs() {
            tabs.removeAllViews()
            for (k in listOf("queue", "library")) { val on = k == tab
                tabs.addView(M3.text(ctx, 14f, if (on) 700 else 500, if (on) M3.on(accent) else C.TEXT).apply { text = M3.t(ctx, "media_browse_tab_$k"); gravity = Gravity.CENTER
                    background = if (on) M3.rounded(accent, 16f, ctx) else null
                    setOnClickListener { if (tab != k) { tab = k; if (k == "library") { stack.clear(); stack += null to null }; drawTabs(); load() } } },
                    LinearLayout.LayoutParams(0, -1, 1f)) }
        }
        p.client?.request(JSONObject().put("type", "media_player/browse_media").put("entity_id", id).put("media_content_id", "").put("media_content_type", "queue")) { ok, msg ->
            if (ok && (msg.optJSONObject("result")?.optJSONArray("children")?.length() ?: 0) > 0) tabs.post { tabs.visibility = View.VISIBLE; drawTabs() } }
        load()
        handle = M3Sheet.present(p, card, col, ArrayList())
    }
}
