package io.github.chochb.hapanel

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * ab 3.3.6b9 (HP-149): Schoner-Ansicht „Musik läuft“ im Stil von HOMEii Music Flow – großes Cover, Hintergrund aus dem
 * Cover (stark vergrößert = weich), Titel, Künstler, Album, Fortschritt und Tasten; Uhr und Wetter klein oben.
 * Liegt über Foto/Uhr des Schoners, solange eine Wiedergabe-Entität des Schoners „playing“ meldet.
 * Tasten: [Saver.targetAt] liefert "music:<taste>", die Berührung geht dann an die Ansicht statt den Schoner zu beenden.
 */
class SaverMusic(private val a: MainActivity, minDim: Float, land: Boolean) : FrameLayout(a) {
    var entity: String? = null; private set
    // ab 3.3.6rc4: deckender dunkler Grund unter dem Cover-Hintergrund – vorher schienen Foto und Kacheln durch, solange kein Bild geladen war
    private val bg = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF202020.toInt()) }
    private val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0x33FFFFFF) }
    private val title = text(minDim * 0.075f, Color.WHITE, bold = true)
    private val artist = text(minDim * 0.045f, 0xE6FFFFFF.toInt())
    private val album = text(minDim * 0.035f, 0x99FFFFFF.toInt())
    private val app = text(minDim * 0.03f, 0x99FFFFFF.toInt())
    private val clock = text(minDim * 0.04f, 0xE6FFFFFF.toInt())
    private val bar = View(a)
    private val barBg = FrameLayout(a)
    private val tPos = text(minDim * 0.028f, 0xB3FFFFFF.toInt())
    private val tDur = text(minDim * 0.028f, 0xB3FFFFFF.toInt())
    private val play = button(minDim * 0.12f, "mdi:play-circle")
    val buttons = listOf(button(minDim * 0.075f, "mdi:skip-previous") to "previous", play to "play_pause", button(minDim * 0.075f, "mdi:skip-next") to "next")
    private var pic: String? = null
    private var pos = 0.0; private var posAt = 0L; private var dur = 0.0; private var playing = false

    init {
        addView(bg, LayoutParams(-1, -1))
        addView(View(a).apply { setBackgroundColor(0x99000000.toInt()) }, LayoutParams(-1, -1))
        val pad = (minDim * 0.06f).toInt()
        val coverSize = (minDim * (if (land) 0.62f else 0.55f)).toInt()
        cover.clipToOutline = true
        cover.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, minDim * 0.03f) }
        }
        cover.elevation = minDim * 0.02f
        val info = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = if (land) Gravity.START else Gravity.CENTER_HORIZONTAL }
        for (t in listOf(title, artist, album, app)) { t.maxLines = 2; t.ellipsize = android.text.TextUtils.TruncateAt.END; if (!land) t.gravity = Gravity.CENTER }
        info.addView(title); info.addView(artist, lp(minDim * 0.01f)); info.addView(album, lp(minDim * 0.005f)); info.addView(app, lp(minDim * 0.005f))
        barBg.background = GradientDrawable().apply { cornerRadius = minDim; setColor(0x40FFFFFF) }
        bar.background = GradientDrawable().apply { cornerRadius = minDim; setColor(Color.WHITE) }
        barBg.addView(bar, LayoutParams(0, -1))
        info.addView(barBg, LinearLayout.LayoutParams(-1, (minDim * 0.012f).toInt().coerceAtLeast(4)).apply { topMargin = (minDim * 0.05f).toInt() })
        info.addView(LinearLayout(a).apply {
            addView(tPos, LinearLayout.LayoutParams(0, -2, 1f)); addView(tDur); tDur.gravity = Gravity.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (minDim * 0.01f).toInt() })
        info.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (land) Gravity.START else Gravity.CENTER_HORIZONTAL)
            for ((b, _) in buttons) addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (minDim * 0.04f).toInt() })
        }, lp(minDim * 0.03f))
        val box = LinearLayout(a).apply {
            orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
            addView(cover, LinearLayout.LayoutParams(coverSize, coverSize))
            addView(info, if (land) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = pad }
                else LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
        }
        addView(box, LayoutParams(-1, -1))
        addView(clock, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(pad / 2, pad / 2, pad / 2, pad / 2) })
        isClickable = true
    }

    private fun lp(top: Float) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = top.toInt() }

    private fun text(px: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px); setTextColor(color); includeFontPadding = false
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        setShadowLayer(px * 0.08f, 0f, px * 0.03f, 0x66000000)
    }

    private fun button(px: Float, icon: String) = TextView(a).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px); setTextColor(Color.WHITE); typeface = Mdi.typeface
        text = Mdi.glyph(icon) ?: ""; includeFontPadding = false; gravity = Gravity.CENTER
    }

    /** Uhr/Wetter oben rechts (fertiger Text vom Schoner). */
    fun header(s: CharSequence) { clock.text = s }

    /**
     * ab 3.3.6rc4: [content] wie die Schoner-Karte „Wiedergabe“ (title, artist, album, app), [showCover] = Cover anzeigen.
     * Ohne Cover bleibt der dunkle Grund, Text und Tasten stehen allein in der Mitte.
     */
    fun bind(id: String, st: EntityState, content: Set<String>, showCover: Boolean, onAction: (String, String) -> Unit) {
        if (id != entity) { entity = id; pic = null; for ((b, k) in buttons) b.setOnClickListener { onAction(id, k) } }
        val at = st.attrs
        fun attr(k: String) = at.optString(k).takeIf { it != "null" } ?: ""
        title.text = if ("title" in content) attr("media_title").ifEmpty { at.optString("friendly_name", id) } else ""
        artist.text = if ("artist" in content) attr("media_artist") else ""
        album.text = if ("album" in content) attr("media_album_name") else ""
        app.text = if ("app" in content) attr("app_name").ifEmpty { attr("source") } else ""
        for (t in listOf(title, artist, album, app)) t.visibility = if (t.text.isNullOrEmpty()) GONE else VISIBLE
        playing = st.state == "playing"
        play.text = Mdi.glyph(if (playing) "mdi:pause-circle" else "mdi:play-circle") ?: ""
        dur = at.optDouble("media_duration", 0.0).takeIf { !it.isNaN() } ?: 0.0
        pos = at.optDouble("media_position", 0.0).takeIf { !it.isNaN() } ?: 0.0
        posAt = WeatherMoreInfo.parseIso(at.optString("media_position_updated_at"))?.time ?: 0L
        val p = if (!showCover) null else (at.optString("entity_picture_local").ifEmpty { at.optString("entity_picture") }).takeIf { it.isNotEmpty() && it != "null" }
        // ab 3.3.6rc4: ohne Bild keine leere Cover-Fläche
        cover.visibility = if (p != null) VISIBLE else GONE
        if (p != pic) {
            pic = p
            if (p == null) { cover.setImageDrawable(null); bg.setImageDrawable(null) }
            else {
                Images.load(p, cover, cover.layoutParams.width.coerceAtLeast(128))
                // winziges Bild, groß gezogen = weicher Hintergrund (ohne RenderEffect, auch auf Android 8)
                Images.load(p, bg, 24)
            }
        }
        tick()
    }

    /** Fortschritt je Sekunde (vom Schoner-Takt). */
    fun tick() {
        val now = System.currentTimeMillis()
        val cur = HomeiiFlow.position(pos, posAt, playing, now, dur)
        tPos.text = if (dur > 0 || cur > 0) HomeiiFlow.time(cur) else ""
        tDur.text = if (dur > 0) HomeiiFlow.time(dur) else ""
        barBg.visibility = if (dur > 0) VISIBLE else INVISIBLE
        val w = barBg.width
        if (w > 0) bar.layoutParams = (bar.layoutParams as LayoutParams).apply { width = if (dur > 0) (w * (cur / dur)).toInt().coerceIn(0, w) else 0 }
    }

    /** Bildschirmfläche der Taste unter (x, y) oder null. */
    fun buttonAt(x: Float, y: Float): String? {
        val loc = IntArray(2)
        for ((b, k) in buttons) {
            if (!b.isShown) continue
            b.getLocationOnScreen(loc)
            if (x >= loc[0] && x <= loc[0] + b.width && y >= loc[1] && y <= loc[1] + b.height) return k
        }
        return null
    }

    companion object {
        fun service(key: String) = when (key) { "previous" -> "media_player.media_previous_track"; "next" -> "media_player.media_next_track"; else -> "media_player.media_play_pause" }
    }
}
