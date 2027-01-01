package io.github.chochb.hapanel

import android.content.Context
import org.json.JSONObject

/**
 * Relais in der Lokalen Steuerung (ab 3.4.12a1): welche Relais am Display als Kachel erscheinen, mit Name und Symbol
 * des Schalters aus HA. Kommt mit „set_features“ (Feld local, Integration ab 3.3.4a1) und bleibt in Prefs „local“,
 * damit die Ansicht auch ohne HA dieselben Namen zeigt.
 */
internal object LocalRelays {
    private var app: Context? = null
    @Volatile private var hidden: Set<String> = emptySet()
    @Volatile private var names: Map<String, String> = emptyMap()
    @Volatile private var icons: Map<String, String> = emptyMap()
    // ab 3.4.12b1 (Integration ab 3.3.4b1): „Bei HA-Ausfall“ je Display, unabhängig vom Thermostat; null = ältere Integration
    @Volatile private var offlineMode: String? = null
    @Volatile private var offlineWake = false

    private fun prefs() = app?.getSharedPreferences("local", Context.MODE_PRIVATE)

    fun start(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        prefs()?.getString("relays", null)?.let { runCatching { read(JSONObject(it)) } }
    }

    /** Stand aus der Integration übernehmen (null = ältere Integration, nichts ändern). */
    fun apply(j: JSONObject?) {
        if (j == null) return
        read(j)
        prefs()?.edit()?.putString("relays", j.toString())?.apply()
    }

    private fun read(j: JSONObject) {
        hidden = j.optJSONArray("hidden")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        names = j.optJSONObject("names")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap()
        icons = j.optJSONObject("icons")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap()
        val off = j.optJSONObject("offline")
        offlineMode = off?.optString("mode")?.ifEmpty { null }
        offlineWake = off?.optBoolean("wake", false) ?: false
    }

    /** Ohne HA die Lokale Steuerung öffnen? Eigene Einstellung, sonst (ältere Integration) der Thermostat-Schalter. */
    fun offlineLocal(): Boolean = offlineMode?.let { it == "local" } ?: LocalThermostat.offlineFront

    /** Dafür den Bildschirm einschalten? Ältere Integration: wie bisher ja. */
    fun offlineWakes(): Boolean = if (offlineMode != null) offlineWake else true

    /** Eigene Einstellung vorhanden (dann öffnet die Ansicht auch nur mit Timern). */
    fun offlineOwn(): Boolean = offlineMode != null

    /** Relais, die die App selbst schalten kann (Gen2: nur die Integration per adb). */
    fun switchable(): List<Int> =
        if (Hardware.model?.relayExternal == true) emptyList()
        else (0 until Hardware.relayCount()).filter { "relay_${it + 1}" !in Hardware.off }

    /** Kacheln: schaltbare, nicht ausgeblendete Relais; das Relais des Thermostats kommt als Anzeige dazu. */
    fun shown(): List<Int> = switchable().filter { LocalThermostat.ownsRelay(it) || "relay_${it + 1}" !in hidden }

    fun name(i: Int): String = names["relay_${i + 1}"]?.ifEmpty { null } ?: I18n.s(R.string.local_relay_n, i + 1)
    fun icon(i: Int, on: Boolean): String = icons["relay_${i + 1}"]?.ifEmpty { null } ?: if (on) "mdi:electric-switch-closed" else "mdi:electric-switch"
}
