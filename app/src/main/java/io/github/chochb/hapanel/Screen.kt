package io.github.chochb.hapanel

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.WindowManager
import org.json.JSONObject
import java.io.File

/**
 * Bildschirmschoner (Funktion „screen“):
 * - aus = Hintergrundbeleuchtung 0 über die sysfs-Datei (X2: für Apps beschreibbar); Android bleibt wach (KEEP_SCREEN_ON)
 * - an = gemerkte Helligkeit zurückschreiben
 * - nach [delay] s ohne Berührung aus; Aufwecken durch Berührung (erste Geste wird verschluckt) und bei Annäherung
 *   (Android-Näherungssensor), danach [keepAwake] s wach.
 * Aus, bis die Integration es einschaltet (Einstellung gemerkt).
 * Ab 1.59: Ist die sysfs-Datei vorhanden, aber nicht beschreibbar (X2i: 0644 system), steuert HA Panel die Helligkeit
 * über das eigene Fenster (screenBrightness); „aus“ = minimale Helligkeit plus schwarze Abdeckung über der Ansicht.
 *
 * Automatische Helligkeit (Übernahme „brightness“, nur zusammen mit „screen“): Android-Lichtsensor, linear von
 * [minBrightness] bei ≤ [luxDark] bis 255 bei ≥ [luxBright]; 3 s Wartezeit gegen Flackern,
 * Änderung erst ab 3 Stufen, 1 s Übergang. Eckwerte einstellbar, weil der X2-Sensor hinter dem Glas nur wenig misst.
 * Eine Helligkeit von Hand (Licht „Bildschirm“) schaltet die Automatik aus.
 */
object Screen : SensorEventListener {
    /** App-eigene Dichte vor dem Aufbau der Activity anwenden (aus attachBaseContext). */
    fun overrideDensity(base: Context): android.content.res.Configuration? {
        val d = base.getSharedPreferences("screen", Context.MODE_PRIVATE).getInt("density", 0)
        if (d !in 80..640) return null
        return android.content.res.Configuration().apply { densityDpi = d }
    }

    private val FILES = arrayOf(
        "/sys/devices/platform/leds-mt65xx/leds/lcd-backlight/brightness",
        "/sys/devices/platform/sprd_backlight/backlight/sprd_backlight/brightness",
        "/sys/devices/platform/backlight/backlight/backlight/brightness",
    )
    private val handler = Handler(Looper.getMainLooper())
    private var act: Activity? = null
    private val file: File? by lazy { FILES.map { File(it) }.firstOrNull { it.exists() && it.canWrite() } }
    /** ab 1.59: Backlight vorhanden, aber für Apps gesperrt → Helligkeit über das Fenster */
    private val windowMode: Boolean by lazy { file == null && FILES.any { File(it).exists() } }
    private var cover: android.view.View? = null

    var enabled = false; private set
    var delay = 15; private set
    var wakeProximity = true; private set
    var wakeTouch = true; private set
    var keepAwake = 10; private set
    /** Helligkeit für „an“ (0–255), beim ersten Start aus der Datei übernommen. */
    var brightness = 200; private set
    var on = true; private set
    var autoBrightness = false; private set
    var minBrightness = 48; private set
    var luxDark = 1f; private set
    var luxBright = 15f; private set
    var lux = -1f; private set
    /** zuletzt geschriebener Wert (0 = aus) */
    private var current = -1
    private var pending = -1
    private var anim: android.animation.ValueAnimator? = null
    private val applyAuto = Runnable { val t = pending; pending = -1; fadeTo(t) }
    /** Anzeigedichte nur für HA Panel (dpi, 0 = Systemwert); Änderung → Activity neu aufbauen. */
    var density = 0; private set
    var onDensity: (() -> Unit)? = null
    /** Rückmeldung an die Integration (Zustand geändert). */
    var onChange: (() -> Unit)? = null

    private var swallow = false
    private val sleepLater = Runnable { if (enabled) setOn(false) }

    val available get() = file != null || windowMode

    fun attach(a: Activity) {
        act = a
        val p = a.getSharedPreferences("screen", Context.MODE_PRIVATE)
        enabled = p.getBoolean("enabled", false); delay = p.getInt("delay", 15)
        wakeProximity = p.getBoolean("wake_proximity", true); wakeTouch = p.getBoolean("wake_touch", true)
        keepAwake = p.getInt("keep_awake", 10)
        autoBrightness = p.getBoolean("auto_brightness", false); minBrightness = p.getInt("min_brightness", 48)
        luxDark = p.getFloat("lux_dark", 1f); luxBright = p.getFloat("lux_bright", 15f)
        density = p.getInt("density", 0)
        val now = read()
        current = now ?: -1
        brightness = p.getInt("brightness", now?.takeIf { it > 0 } ?: 200)
        // tatsächlicher Stand (Bildschirm kann bereits abgeschaltet sein)
        if (now != null) on = now > 0
        apply()
        // ab 1.59: Fenster-Helligkeit gilt nur für dieses Fenster → nach jedem Aufbau neu setzen
        if (windowMode) write(if (on) level() else 0)
    }

    fun detach() { handler.removeCallbacks(sleepLater); handler.removeCallbacks(applyAuto); anim?.cancel(); sensors(false); cover = null; act = null }

    private fun read(): Int? = runCatching { file?.readText()?.trim()?.toInt() }.getOrNull()
    private fun write(v: Int) {
        current = v.coerceIn(0, 255)
        if (file == null) { if (windowMode) writeWindow(current); return }
        runCatching { file?.writeText(current.toString()) }.onFailure { AppLog.add("Helligkeit nicht schreibbar: ${it.message}") }
    }

    /** Fenster-Helligkeit (ab 1.59, X2i): 0 = minimale Helligkeit und schwarze Abdeckung. */
    private fun writeWindow(v: Int) {
        val a = act ?: return
        a.runOnUiThread {
            val lp = a.window.attributes
            lp.screenBrightness = if (v <= 0) 0f else (v / 255f).coerceIn(0.004f, 1f)
            a.window.attributes = lp
            val root = a.window.decorView as? android.view.ViewGroup ?: return@runOnUiThread
            if (v <= 0) {
                if (cover == null) cover = android.view.View(a).apply { setBackgroundColor(android.graphics.Color.BLACK); isClickable = false; isFocusable = false }
                if (cover?.parent == null) root.addView(cover, android.view.ViewGroup.LayoutParams(-1, -1))
            } else cover?.let { root.removeView(it) }
        }
    }

    private fun save() {
        act?.getSharedPreferences("screen", Context.MODE_PRIVATE)?.edit()
            ?.putBoolean("enabled", enabled)?.putInt("delay", delay)?.putBoolean("wake_proximity", wakeProximity)
            ?.putBoolean("wake_touch", wakeTouch)?.putInt("keep_awake", keepAwake)?.putInt("brightness", brightness)
            ?.putBoolean("auto_brightness", autoBrightness)?.putInt("min_brightness", minBrightness)
            ?.putFloat("lux_dark", luxDark)?.putFloat("lux_bright", luxBright)?.putInt("density", density)?.apply()
    }

    /** Einstellungen aus der Integration (Teilmenge genügt). */
    fun configure(c: JSONObject) {
        if (c.has("enabled")) enabled = c.optBoolean("enabled")
        if (c.has("delay")) delay = c.optInt("delay").coerceIn(5, 3600)
        if (c.has("wake_proximity")) wakeProximity = c.optBoolean("wake_proximity")
        if (c.has("wake_touch")) wakeTouch = c.optBoolean("wake_touch")
        if (c.has("keep_awake")) keepAwake = c.optInt("keep_awake").coerceIn(0, 600)
        if (c.has("brightness")) brightness = c.optInt("brightness").coerceIn(1, 255)
        if (c.has("auto_brightness")) autoBrightness = c.optBoolean("auto_brightness")
        if (c.has("min_brightness")) minBrightness = c.optInt("min_brightness").coerceIn(1, 255)
        if (c.has("lux_dark")) luxDark = c.optDouble("lux_dark").toFloat().coerceAtLeast(0f)
        if (c.has("lux_bright")) luxBright = c.optDouble("lux_bright").toFloat().coerceAtLeast(luxDark + 1f)
        var densityChanged = false
        if (c.has("density")) {
            val d = c.optInt("density").let { if (it in 80..640) it else 0 }
            if (d != density) { density = d; densityChanged = true }
        }
        save(); apply()
        if (densityChanged) { AppLog.add("Anzeigedichte: ${if (density > 0) "$density dpi" else "System"}"); onDensity?.invoke() }
        if (c.has("on")) setOn(c.optBoolean("on"))
        else if (on && (c.has("brightness") || c.has("auto_brightness") || c.has("min_brightness") || c.has("lux_dark") || c.has("lux_bright"))) fadeTo(level())
        onChange?.invoke()
    }

    private fun apply() {
        val a = act ?: return
        if (enabled) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors(enabled && wakeProximity, enabled && autoBrightness)
        if (!enabled && !on) setOn(true)
        rearm()
    }

    private fun rearm(extra: Int = 0) {
        handler.removeCallbacks(sleepLater)
        if (enabled && on) handler.postDelayed(sleepLater, (maxOf(delay, extra)) * 1000L)
    }

    fun setOn(v: Boolean) {
        if (!available) return
        if (v == on) { if (v) rearm(); return }
        on = v
        anim?.cancel(); handler.removeCallbacks(applyAuto)
        write(if (v) level() else 0)
        AppLog.add(if (v) "Bildschirm an" else "Bildschirm aus")
        if (v) rearm() else handler.removeCallbacks(sleepLater)
        onChange?.invoke()
    }

    /** Aus MainActivity.dispatchTouchEvent: true = Geste verschlucken (Aufwecken). */
    fun onTouch(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            swallow = !on
            if (swallow) { if (wakeTouch) setOn(true) else return true }
        }
        if (swallow) { if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { swallow = false; rearm() }; return true }
        if (e.actionMasked == MotionEvent.ACTION_UP) rearm()
        else handler.removeCallbacks(sleepLater)
        return false
    }

    /** Helligkeit für „an“: Automatik (Lichtsensor) oder fester Wert. */
    private fun level(): Int {
        if (!(enabled && autoBrightness) || lux < 0) return brightness
        if (lux <= luxDark) return minBrightness
        if (lux >= luxBright) return 255
        return (minBrightness + (255 - minBrightness) * (lux - luxDark) / (luxBright - luxDark)).toInt().coerceIn(minBrightness, 255)
    }

    /** Über 1 s zum Zielwert überblenden; danach Zustand melden. */
    private fun fadeTo(target: Int) {
        if (!on || target < 0 || !available) return
        anim?.cancel()
        val from = if (current >= 0) current else target
        if (from == target) return
        anim = android.animation.ValueAnimator.ofInt(from, target).apply {
            duration = 1000
            addUpdateListener { v -> val x = v.animatedValue as Int; if (x != current) write(x) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { onChange?.invoke() }
            })
            start()
        }
    }

    private var proxRegistered = false
    private var lightRegistered = false
    private fun sensors(proximity: Boolean, light: Boolean = false) {
        val sm = act?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        if (proximity && !proxRegistered) sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { proxRegistered = sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        else if (!proximity && proxRegistered) { sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm.unregisterListener(this, it) }; proxRegistered = false }
        if (light && !lightRegistered) sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { lightRegistered = sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        else if (!light && lightRegistered) { sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.unregisterListener(this, it) }; lightRegistered = false; lux = -1f }
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val near = e.values[0] < e.sensor.maximumRange
                if (near && enabled && wakeProximity) { if (!on) setOn(true); rearm(keepAwake) }
            }
            Sensor.TYPE_LIGHT -> {
                val first = lux < 0
                lux = e.values[0].coerceAtLeast(0f)
                if (!(enabled && autoBrightness && on)) return
                val want = level()
                if (first) { fadeTo(want); return }
                // Wartezeit 3 s gegen Flackern, erst ab 3 Stufen Abweichung
                if (pending >= 0 && Math.abs(want - pending) < 3) return
                if (pending < 0 && Math.abs(want - current) < 3) return
                pending = want
                handler.removeCallbacks(applyAuto); handler.postDelayed(applyAuto, 3000)
            }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    fun state(): JSONObject {
        // ohne eigenen Bildschirmschoner: Stand aus der Datei lesen
        if (!enabled) read()?.let { on = it > 0 }
        return stateJson()
    }

    private fun stateJson(): JSONObject = JSONObject().put("available", available).put("enabled", enabled).put("on", on)
        .put("brightness", if (on && current > 0) current else level())
        .put("auto_brightness", autoBrightness).put("min_brightness", minBrightness).put("lux_dark", luxDark.toDouble()).put("lux_bright", luxBright.toDouble())
        .put("density", density).put("system_density", android.content.res.Resources.getSystem().displayMetrics.densityDpi)
        .put("lux", if (lux >= 0) Math.round(lux * 10) / 10.0 else JSONObject.NULL)
        .put("delay", delay).put("wake_proximity", wakeProximity).put("wake_touch", wakeTouch).put("keep_awake", keepAwake)
}
