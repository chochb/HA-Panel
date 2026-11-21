package io.github.chochb.hapanel

import android.content.SharedPreferences
import android.util.Log
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Zugang zu HA. Ab Integration 0.18: Refresh-Token je Display (wie ShellyElevate ha_login) – die App holt sich damit
 * kurzlebige Zugangstoken über /auth/token. Rückfall: Langzeit-Token (bisherige Einrichtung).
 * Tokens nie ins Log.
 */
class Auth(private val prefs: SharedPreferences) {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    @Volatile private var access: String? = null
    @Volatile private var expiresAt = 0L
    @Volatile private var lastRefresh = 0L
    /** Refresh-Token von HA abgelehnt (widerrufen/abgelaufen) – die Integration soll einen neuen ausstellen. */
    @Volatile var broken = false; private set
    /** Grund, warum kein Zugang da ist (für die Statusanzeige). */
    @Volatile var problem: String? = null; private set

    val baseUrl: String get() = prefs.getString("url", "") ?: ""
    val refreshToken: String get() = prefs.getString(REFRESH, "") ?: ""
    val clientId: String get() = prefs.getString(CLIENT, "") ?: ""
    private val longLived: String get() = prefs.getString("token", "") ?: ""
    val usesRefresh: Boolean get() = refreshToken.isNotEmpty() && clientId.isNotEmpty()
    val hasAccess: Boolean get() = usesRefresh || longLived.isNotEmpty()

    /** Neuer Zugang von der Integration (Einrichtung oder Ereignis „set_login“). */
    fun setLogin(refresh: String, client: String) {
        prefs.edit().putString(REFRESH, refresh).putString(CLIENT, client).commit()
        access = null; expiresAt = 0L; broken = false
    }

    /** Zugangstoken für die Verbindung. Blockiert (Netz) – nicht im Hauptthread aufrufen. */
    fun accessToken(force: Boolean = false): String? {
        if (!usesRefresh) {
            problem = if (longLived.isEmpty()) "kein Zugang eingerichtet" else null
            return longLived.ifEmpty { null }
        }
        val now = System.currentTimeMillis()
        val cur = access
        if (!force && cur != null && now < expiresAt - 60_000) return cur
        return try {
            val body = FormBody.Builder().add("grant_type", "refresh_token").add("client_id", clientId).add("refresh_token", refreshToken).build()
            http.newCall(Request.Builder().url(baseUrl.trimEnd('/') + "/auth/token").post(body).build()).execute().use { r ->
                val txt = r.body?.string() ?: ""
                if (!r.isSuccessful) {
                    if (r.code in 400..403) broken = true
                    problem = "Zugang abgelehnt (HTTP ${r.code})"
                    AppLog.add("Zugang: Erneuern abgelehnt (HTTP ${r.code})" + if (longLived.isNotEmpty()) " – Rückfall auf Langzeit-Token" else "")
                    return longLived.ifEmpty { null }
                }
                val j = JSONObject(txt)
                access = j.getString("access_token")
                expiresAt = now + j.optLong("expires_in", 1800) * 1000
                lastRefresh = now
                problem = null; broken = false
                access
            }
        } catch (e: Exception) {
            problem = "Zugang nicht erneuerbar: ${e.message}"
            Log.w(TAG, "Zugang nicht erneuerbar: ${e.message}")
            // Netz weg: altes Token ist evtl. noch gültig, sonst Langzeit-Token
            cur ?: longLived.ifEmpty { null }
        }
    }

    /** Kurzer Hash des Refresh-Tokens (Integration prüft, ob die App den gespeicherten Token hat); nie den Token selbst. */
    fun refreshHash(): String {
        val rt = refreshToken
        if (rt.isEmpty()) return ""
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(rt.toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** Refresh-Token regelmäßig benutzen, damit HA es nicht als unbenutzt verfallen lässt (Aufruf aus dem Hintergrund). */
    fun keepAlive() {
        if (usesRefresh && System.currentTimeMillis() - lastRefresh > 12 * 3_600_000L) accessToken(force = true)
    }

    companion object {
        const val TAG = "HaPanelAuth"
        const val REFRESH = "refresh_token"
        const val CLIENT = "client_id"
    }
}
