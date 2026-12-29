package io.github.chochb.hapanel

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import org.json.JSONObject

/**
 * Kamerabild in Bildkarten (HP-064), wie hui-image mit camera_image/camera_view:
 * - `camera_view: live`: Live-Bild über HA (HLS oder WebRTC), stumm, Standbild bis zum
 *   ersten Frame; nur solange die Karte sichtbar ist (Fenster sichtbar, Bildschirm an). Abbruch → neuer Versuch.
 * - sonst (`auto`): Standbild, alle 10 s neu wie im Frontend.
 */
object CameraImage {
    const val STILL_REFRESH_MS = 10_000L

    /** Kamera-Entität der Karte (camera_image, sonst entity bzw. image_entity, wenn es eine Kamera ist), sonst null. */
    fun cameraOf(card: JSONObject, fallback: String?): String? =
        (card.optString("camera_image").ifEmpty { null } ?: fallback)?.takeIf { Ha.domain(it) == "camera" }

    /**
     * Bild in [frame] (enthält [iv] als erstes Kind) für die Kamera [cam] betreiben. Ersetzt für Kameras das einmalige
     * Laden aus [PicUtil.load].
     */
    fun attach(card: JSONObject, cam: String, p: Panel, frame: FrameLayout, iv: ImageView) {
        val live = card.optString("camera_view") == "live"
        val size = p.act.resources.displayMetrics.widthPixels
        val h = Handler(Looper.getMainLooper())
        fun stillUrl(): String? = p.state(cam)?.attrs?.optString("entity_picture")?.ifEmpty { null }
        fun loadStill() {
            val u = stillUrl() ?: return
            Images.load(u + (if (u.contains('?')) "&" else "?") + "_t=" + System.currentTimeMillis(), iv, size, useCache = false)
        }
        p.bind(cam) { stillUrl()?.let { Images.load(it, iv, size) } }
        val refresh = object : Runnable {
            override fun run() { loadStill(); h.postDelayed(this, STILL_REFRESH_MS) }
        }
        val player = if (live) CameraPlayer(p.act, cam, p, iv, inline = true).also {
            frame.addView(it.view, 1, FrameLayout.LayoutParams(MATCH, MATCH))
        } else null
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { h.removeCallbacks(refresh); player?.stop() }
        })
        // Sichtbarkeit des Fensters: Aktivität im Hintergrund / Bildschirm aus → anhalten
        val watcher = object : View(p.act) {
            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(visibility)
                if (visibility == View.VISIBLE) {
                    if (player != null) player.start() else { h.removeCallbacks(refresh); h.postDelayed(refresh, STILL_REFRESH_MS) }
                } else { h.removeCallbacks(refresh); player?.stop() }
            }
        }
        frame.addView(watcher, FrameLayout.LayoutParams(0, 0))
    }
}
