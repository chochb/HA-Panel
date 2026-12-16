package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject

/**
 * Sicherer Modus (ab 3.3.4b7, Int#56): Stürzt die App trotz [CardGuard] mehrfach ab (Budget von [CrashRestart]
 * erschöpft), startet sie noch einmal – aber ohne Dashboard. So bleibt sie mit HA verbunden, meldet den Absturz
 * (Reparatur in HA) und lässt sich aus HA einrichten; bisher blieb sie einfach weg (Shelly: wieder Stargate).
 * Ende: anderes/geändertes Dashboard von HA, Knopf „Dashboard erneut laden“ am Display, App-Update.
 */
object SafeMode {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** Von MainActivity: nach dem Verlassen den Zustand an HA melden (Reparatur „sicherer Modus“ aufräumen). */
    @Volatile var onLeave: (() -> Unit)? = null

    fun active(ctx: Context): Boolean = prefs(ctx).getBoolean("safe_mode", false)

    /** Vom Absturz-Handler: commit(), der Prozess endet gleich danach. */
    fun enter(ctx: Context, e: Throwable) {
        val p = prefs(ctx)
        p.edit().putBoolean("safe_mode", true)
            .putInt("safe_layout", (p.getString("layout", "") ?: "").hashCode())
            .putString("safe_reason", "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(300))
            .putString("safe_version", BuildConfigLite.VERSION)
            .commit()
    }

    fun leave(ctx: Context, why: String) {
        if (!active(ctx)) return
        prefs(ctx).edit().putBoolean("safe_mode", false).putString("crash_times", "").apply()
        AppLog.add("Sicherer Modus beendet: $why")
        onLeave?.invoke()
    }

    /** Anderes Dashboard als das, bei dem die App abstürzte? (dann erneut versuchen) */
    fun changed(ctx: Context, layoutJson: String): Boolean = layoutJson.hashCode() != prefs(ctx).getInt("safe_layout", 0)

    /** Nach einem App-Update neu versuchen (der Fehler kann behoben sein). */
    fun checkVersion(ctx: Context) {
        if (active(ctx) && prefs(ctx).getString("safe_version", "") != BuildConfigLite.VERSION) leave(ctx, "App-Update")
    }

    /** Letzter Absturz, noch nicht an die Integration gemeldet. */
    fun rememberCrash(ctx: Context, e: Throwable) {
        prefs(ctx).edit().putString("crash_unreported", JSONObject()
            .put("at", System.currentTimeMillis() / 1000)
            .put("error", "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(300))
            .put("where", e.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" })
            .put("version", BuildConfigLite.VERSION).toString()).commit()
    }

    /** Zustand für die Integration (device/state „health“). */
    fun health(ctx: Context): JSONObject {
        val p = prefs(ctx)
        val o = JSONObject().put("safe_mode", active(ctx)).put("card_errors", CardGuard.list())
        if (active(ctx)) o.put("safe_reason", p.getString("safe_reason", ""))
        p.getString("crash_unreported", null)?.let { try { o.put("crash", JSONObject(it)) } catch (_: Exception) {} }
        return o
    }

    /** Gibt es etwas für HA? (sonst nichts senden, siehe reportHealth) */
    fun hasIssue(h: JSONObject): Boolean =
        h.optBoolean("safe_mode") || h.has("crash") || (h.optJSONArray("card_errors")?.length() ?: 0) > 0

    /** Liegt in HA noch eine Meldung von uns (Reparatur), die bei „alles gut“ aufgeräumt werden muss? */
    fun reported(ctx: Context): Boolean = prefs(ctx).getBoolean("health_reported", false)

    fun setReported(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("health_reported", v).apply() }

    fun crashReported(ctx: Context) { prefs(ctx).edit().remove("crash_unreported").apply() }
}
