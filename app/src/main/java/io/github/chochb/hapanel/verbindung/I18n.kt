package io.github.chochb.hapanel

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/**
 * Sprache der App = Sprache in HA (Profil des Display-Benutzers, sonst Systemsprache, sonst Englisch).
 * Eigene Texte kommen aus den Android-Ressourcen dieser Sprache (values = Englisch, values-de = Deutsch),
 * Zustände und Modi vorrangig aus den HA-Übersetzungen (siehe [Registry.translateState]).
 */
object I18n {
    @Volatile var lang: String = "de"; private set
    @Volatile var locale: Locale = Locale.GERMANY; private set
    /** Zeitformat und Zeitzone aus dem HA-Profil (für Uhren): language|system|12|24, local|server. */
    @Volatile var timeFormat: String = "language"
    @Volatile var timeZoneMode: String = "local"
    @Volatile var serverTimeZone: String? = null
    private var app: Context? = null
    private var res: Resources? = null

    /** Deutsch aktiv: dann gelten die eingebauten deutschen Tabellen als Rückfall. */
    val de: Boolean get() = lang.startsWith("de")

    /** Beim Start: zuletzt bekannte Sprache, bis HA geantwortet hat. */
    fun init(ctx: Context) {
        app = ctx.applicationContext
        apply(prefs(ctx).getString("lang", null) ?: Locale.getDefault().toLanguageTag())
    }

    /** Fest eingestellte Sprache (Startparameter lang), null = Sprache aus HA. */
    val forced: String? get() = app?.let { prefs(it).getString("lang_forced", null) }

    /** Sprache fest einstellen (leer = wieder automatisch aus HA). */
    fun force(l: String) {
        app?.let { prefs(it).edit().apply { if (l.isEmpty()) remove("lang_forced") else putString("lang_forced", l) }.apply() }
        if (l.isNotEmpty()) setLanguage(l)
    }

    /** Sprache aus HA übernehmen (außer sie ist fest eingestellt); true = sie hat sich geändert. */
    fun setLanguage(l: String): Boolean {
        val tag = forced ?: l.ifEmpty { "en" }
        if (tag == lang && res != null) return false
        apply(tag)
        app?.let { prefs(it).edit().putString("lang", tag).apply() }
        AppLog.add("Sprache: $tag")
        return true
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("hapanel_i18n", Context.MODE_PRIVATE)

    private fun apply(tag: String) {
        lang = tag
        locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)   // u. a. für TextClock (Monats-/Tagesnamen, AM/PM)
        val ctx = app ?: return
        val cfg = Configuration(ctx.resources.configuration)
        cfg.setLocale(locale)
        res = ctx.createConfigurationContext(cfg).resources
    }

    fun s(id: Int, vararg args: Any): String = (res ?: app?.resources)?.getString(id, *args) ?: ""

    fun plural(id: Int, n: Int): String = (res ?: app?.resources)?.getQuantityString(id, n, n) ?: n.toString()
}
