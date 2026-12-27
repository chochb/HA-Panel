package io.github.chochb.hapanel

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.RenderMode
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * ab 3.4.7 (Integration ab 3.2.8, fx.py): lustige Anlass-Animationen im Schoner – Schneemann im Winter, Feuerwerk an
 * Silvester, Osterhase, Kürbisse, Weihnachtsmann, Torte und Konfetti am Geburtstag.
 *
 * Die Integration liefert den Plan (Anlässe heute in Vorrang-Reihenfolge, je mit Animationen) und die Lottie-Dateien;
 * hier wird nur entschieden, wann eine Animation läuft: kurz nach dem Start des Schoners, danach alle fx_interval Minuten,
 * nicht nachts (außer der Anlass erlaubt es, z. B. Silvester) und nicht in den Modi „Nicht stören“/„Schlafen“.
 * Die Animation nimmt keine Berührung an und wird nach dem Abspielen ganz entfernt (kein Zeichnen im Leerlauf).
 */
class SaverFx(
    private val a: MainActivity,
    private val host: FrameLayout,
    private val cfg: JSONObject,
    /** freie Ecken des Schoners, beste zuerst (z. B. "br", "bl"): dort stehen Uhr und Infos nicht */
    private val freeCorners: List<String>,
    private val isNight: () -> Boolean,
    /** Musik-Schoner sichtbar: seine Tasten liegen unten, die Ecken-Animation weicht nach oben neben die Uhr aus */
    private val musicShown: () -> Boolean = { false },
    /** keine Vollbild-Animationen (Schneefall, Feuerwerk, Konfetti): Dashboard oder Wetteranimation läuft schon */
    private val noFull: () -> Boolean = { false },
    /** Abstand: fx_interval (Schoner, Standard 15 min) bzw. fx_dash_interval (Dashboard, Standard 60 min) */
    private val intervalKey: String = "fx_interval",
    /** zusätzliche Bedingung beim regelmäßigen Spielen (Dashboard: Schoner aus, Bildschirm an) */
    private val canPlay: () -> Boolean = { true },
    private val enabledKey: String = "fx",
) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var label: TextView? = null
    private var released = false
    private val intervalMs get() = max(1, cfg.optInt(intervalKey, if (intervalKey == "fx_interval") 15 else 60)) * 60_000L
    private val tick = Runnable { playDue() }

    fun start() {
        if (!cfg.optBoolean(enabledKey)) return
        handler.postDelayed(tick, FIRST_DELAY_MS)
    }

    fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        clear()
    }

    /** Anlass sofort spielen (Konfigseite „Animation testen“), unabhängig von Datum, Nacht und Modus. */
    fun test(occ: JSONObject) {
        handler.removeCallbacks(tick)
        play(occ, test = true)
        if (cfg.optBoolean(enabledKey)) handler.postDelayed(tick, intervalMs)
    }

    private fun playDue() {
        if (released) return
        handler.postDelayed(tick, intervalMs)
        if (OpMode.id in QUIET_MODES || !canPlay()) return
        plan { occasions ->
            val now = System.currentTimeMillis() / 1000
            val night = isNight()
            val occ = occasions.firstOrNull { o ->
                (!o.has("from") || now in o.optLong("from")..o.optLong("to")) && (!night || o.optBoolean("night") || cfg.optBoolean("fx_night"))
            } ?: return@plan
            play(occ, test = false)
        }
    }

    private fun play(occ: JSONObject, test: Boolean) {
        val arr = occ.optJSONArray("anims") ?: return
        val all = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optString("url").startsWith("/api/hapanel/") }
        // nicht überfrachten: über dem Dashboard und neben einer Wetteranimation nur Figuren, kein Vollbild-Effekt
        val list = if (noFull()) all.filter { it.optString("mode") != "full" } else all
        if (list.isEmpty()) return
        val pick = list.filter { it.optString("id") != lastId }.ifEmpty { list }.random()
        lastId = pick.optString("id")
        if (!test && playing) return  // nie zwei Anlass-Animationen gleichzeitig (Schoner + Dashboard)
        // Systemanimationen aus (Bedienungshilfen/Entwickleroptionen): Lottie spränge sofort ans Ende → nichts zu sehen
        if (Settings.Global.getFloat(a.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) {
            AppLog.add("Anlass-Animation übersprungen: Animationen sind in Android ausgeschaltet"); return
        }
        val text = if (occ.optString("id") == "birthday") birthdayText(occ) else null
        AppLog.add("Anlass-Animation: ${occ.optString("id")} → ${pick.optString("id")}${if (test) " (Test)" else ""}")
        composition(pick.optString("url")) { comp ->
            if (released || comp == null) return@composition
            show(comp, pick.optString("mode", "corner"), text)
        }
    }

    private fun birthdayText(occ: JSONObject): String {
        val names = occ.optJSONArray("names")?.let { n -> (0 until n.length()).map { n.optString(it) }.filter { it.isNotBlank() } } ?: emptyList()
        return if (names.isEmpty()) I18n.s(R.string.fx_birthday_anon) else I18n.s(R.string.fx_birthday, names.joinToString(" & "))
    }

    private fun show(comp: LottieComposition, mode: String, text: String?) {
        clear()
        val w = host.width.takeIf { it > 0 } ?: a.resources.displayMetrics.widthPixels
        val h = host.height.takeIf { it > 0 } ?: a.resources.displayMetrics.heightPixels
        val minDim = min(w, h).toFloat()
        val ratio = comp.bounds.width().toFloat() / max(1, comp.bounds.height())
        val secs = comp.duration / 1000f
        // so oft wiederholen, dass die Animation etwa PLAY_S lang läuft (kurze Schleifen), höchstens 6×
        val repeats = if (secs <= 0f) 0 else min(5, max(0, ceil(PLAY_S / secs).toInt() - 1))
        val v = LottieAnimationView(a).apply {
            setComposition(comp)
            repeatCount = repeats
            // Bildrate der Datei (meist 24–30) statt 60 fps: halbiert die Last auf schwachen Displays (X2)
            setUseCompositionFrameRate(true)
            setRenderMode(RenderMode.AUTOMATIC)
            isClickable = false; isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = 0f
        }
        val corner = freeCorners.firstOrNull { it[0] == 'b' } ?: freeCorners.firstOrNull() ?: "br"
        val g = (if (corner[0] == 't') Gravity.TOP else Gravity.BOTTOM) or (if (corner[1] == 'l') Gravity.START else Gravity.END)
        val margin = (minDim * 0.03f).toInt()
        var travel: (() -> Unit)? = null
        when (mode) {
            "full" -> host.addView(v, FrameLayout.LayoutParams(-1, -1))
            "fly", "walk" -> {
                val vh = (minDim * if (mode == "fly") 0.32f else 0.30f).toInt()
                val vw = (vh * ratio).toInt()
                val lp = FrameLayout.LayoutParams(vw, vh, (if (mode == "fly") Gravity.TOP else Gravity.BOTTOM) or Gravity.START)
                if (mode == "fly") lp.topMargin = (h * 0.08f).toInt() else lp.bottomMargin = margin
                host.addView(v, lp)
                // quer über den Bildschirm, von links nach rechts (die Motive schauen nach rechts)
                val dur = (max(1f, secs) * (repeats + 1) * 1000).toLong()
                v.translationX = -vw.toFloat()
                travel = { v.animate().translationX(w.toFloat()).setDuration(dur).setInterpolator(null).start() }
            }
            "hang" -> {
                val vh = (minDim * 0.45f).toInt()
                host.addView(v, FrameLayout.LayoutParams((vh * ratio).toInt(), vh, Gravity.TOP or (if (corner[1] == 'l') Gravity.START else Gravity.END)).apply {
                    marginStart = (w * 0.08f).toInt(); marginEnd = (w * 0.08f).toInt() })
            }
            else -> if (musicShown()) {
                // oben in der Ecke, klein: zwischen Uhrzeile und Cover statt über Vor/Zurück
                val vh = (minDim * 0.28f).toInt()
                host.addView(v, FrameLayout.LayoutParams(min((vh * ratio).toInt(), (w * 0.32f).toInt()), vh, Gravity.TOP or Gravity.END).apply { setMargins(margin, margin, margin, margin) })
            } else {
                val vh = (minDim * 0.40f).toInt()
                host.addView(v, FrameLayout.LayoutParams(min((vh * ratio).toInt(), (w * 0.45f).toInt()), vh, g).apply { setMargins(margin, margin, margin, margin) })
            }
        }
        view = v
        playing = true
        text?.let { t -> label = TextView(a).apply {
            this.text = t
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, minDim * 0.075f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setShadowLayer(minDim * 0.012f, 0f, minDim * 0.004f, 0xCC000000.toInt())
            gravity = Gravity.CENTER
            alpha = 0f
            isClickable = false
        }.also { host.addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply { setMargins(margin, 0, margin, 0) }) } }
        v.addAnimatorListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) { fadeOut() }
        })
        v.animate().alpha(1f).setDuration(FADE_MS).start()
        label?.animate()?.alpha(1f)?.setDuration(FADE_MS)?.start()
        travel?.invoke()
        v.playAnimation()
        // Sicherheitsnetz: nie länger als MAX_MS (z. B. wenn die Animation hängt)
        handler.postDelayed({ if (view === v) fadeOut() }, MAX_MS)
    }

    private fun fadeOut() {
        val v = view ?: return
        playing = false
        val l = label
        view = null; label = null
        l?.animate()?.alpha(0f)?.setDuration(FADE_MS)?.withEndAction { host.removeView(l) }?.start()
        v.animate().alpha(0f).setDuration(FADE_MS).withEndAction { (v as? LottieAnimationView)?.cancelAnimation(); host.removeView(v) }.start()
    }

    private fun clear() {
        if (view != null) playing = false
        (view as? LottieAnimationView)?.cancelAnimation()
        view?.let { it.animate().cancel(); host.removeView(it) }
        label?.let { host.removeView(it) }
        view = null; label = null
    }

    /** Plan der Integration (hapanel/device/fx_plan), gilt bis valid_until (Mitternacht), höchstens 1 h. */
    private fun plan(cb: (List<JSONObject>) -> Unit) {
        val now = System.currentTimeMillis()
        val cached = planCache
        if (cached != null && now < cached.first) { cb(cached.second); return }
        val c = a.client
        if (c == null || a.deviceId.isEmpty() || c.request(JSONObject().put("type", "hapanel/device/fx_plan").put("device_id", a.deviceId)) { ok, msg ->
                val r = if (ok) msg.optJSONObject("result") else null
                if (!ok) AppLog.add("Anlass-Animationen: ${msg.optJSONObject("error")?.optString("message")}")
                val arr = r?.optJSONArray("occasions")
                val list = (0 until (arr?.length() ?: 0)).mapNotNull { arr!!.optJSONObject(it) }
                val until = min(r?.optLong("valid_until", 0L)?.times(1000) ?: 0L, now + 3600_000L).takeIf { it > now } ?: (now + 600_000L)
                handler.post { if (r != null) planCache = until to list; cb(list) }
            } < 0) cb(emptyList())
    }

    private fun composition(url: String, cb: (LottieComposition?) -> Unit) {
        comps[url]?.let { cb(it); return }
        Images.fetch(url) { bytes ->
            if (bytes == null) { handler.post { AppLog.add("Anlass-Animation nicht ladbar: $url"); cb(null) }; return@fetch }
            LottieCompositionFactory.fromJsonString(String(bytes, Charsets.UTF_8), url)
                .addListener { comp -> handler.post { comps.put(url, comp); cb(comp) } }
                .addFailureListener { e -> handler.post { AppLog.add("Anlass-Animation fehlerhaft: $url (${e.message})"); cb(null) } }
        }
    }

    companion object {
        private const val FIRST_DELAY_MS = 20_000L
        private const val PLAY_S = 8f
        private const val MAX_MS = 45_000L
        private const val FADE_MS = 400L
        private val QUIET_MODES = setOf("dnd", "sleep")
        /** über Schoner-Starts hinweg: Plan bis Mitternacht/1 h, zuletzt gespielte Animation (nicht zweimal hintereinander) */
        private var planCache: Pair<Long, List<JSONObject>>? = null
        private var lastId: String? = null
        /** läuft gerade irgendwo eine Anlass-Animation (Schoner oder Dashboard) */
        private var playing = false
        private val comps = android.util.LruCache<String, LottieComposition>(4)

        /** Plan verwerfen (Einstellungen geändert). */
        fun invalidate() { planCache = null }

        /**
         * ab 3.4.7b4: Anlass-Animationen auch über dem Dashboard (Einstellung fx_dash, Abstand fx_dash_interval, Standard 60 min).
         * Eigene, leere Ebene über der Seite (decorView), nimmt keine Berührung an; nur Figuren (Ecke/Flug), kein Vollbild,
         * nicht während der Schoner läuft, nicht bei ausgeschaltetem Bildschirm, nachts nur mit „Auch nachts“.
         */
        private var dash: SaverFx? = null
        private var dashLayer: FrameLayout? = null

        fun configureDash(a: MainActivity, cfg: JSONObject) {
            dash?.release(); dash = null
            dashLayer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; dashLayer = null
            if (!cfg.optBoolean("fx") || !cfg.optBoolean("fx_dash")) return
            dash = dashFx(a, cfg).also { it.start() }
        }

        private fun dashFx(a: MainActivity, cfg: JSONObject): SaverFx {
            val layer = dashLayer ?: FrameLayout(a).apply {
                isClickable = false; isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }.also { l -> (a.window.decorView as? android.view.ViewGroup)?.addView(l, android.view.ViewGroup.LayoutParams(-1, -1)); dashLayer = l }
            return SaverFx(a, layer, cfg, listOf("br", "bl"), { Saver.phaseNow(a, null) == "night" }, { false }, { true }, "fx_dash_interval",
                { Screen.on && !Screen.saverShown }, "fx_dash")
        }

        /** „Animation testen“ ohne laufenden Schoner: über dem Dashboard spielen. */
        fun testDash(a: MainActivity, cfg: JSONObject, occ: JSONObject) {
            (dash ?: dashFx(a, cfg).also { dash = it }).test(occ)
        }

        /** Schoner geht an: Dashboard-Animation sofort weg (darunter unsichtbar). */
        fun hideDash() { dash?.clear() }
    }
}
