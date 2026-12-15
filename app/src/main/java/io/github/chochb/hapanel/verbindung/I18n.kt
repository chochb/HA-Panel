package io.github.chochb.hapanel

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/**
 * Sprache der App = Sprache in HA (Profil des Display-Benutzers, sonst Systemsprache, sonst Englisch).
 * Eigene Texte kommen aus den Android-Ressourcen dieser Sprache (values = Englisch, values-de = Deutsch, values-fr = Französisch),
 * Zustände und Modi vorrangig aus den HA-Übersetzungen (siehe [Registry.translateState]).
 */
object I18n {
    @Volatile var lang: String = "en"; private set
    @Volatile var locale: Locale = Locale.ENGLISH; private set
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
        val p = prefs(ctx)
        apply(LanguageChoice.resolve(p.getString("lang_forced", null),
            p.getString("ha_lang", null) ?: p.getString("lang", null), Resources.getSystem().configuration.locales[0].toLanguageTag()))
    }

    /** Fest eingestellte Sprache (Startparameter lang), null = Sprache aus HA. */
    val forced: String? get() = app?.let { prefs(it).getString("lang_forced", null) }

    /** Sprache fest einstellen (leer = wieder automatisch aus HA). */
    fun force(l: String) {
        app?.let { prefs(it).edit().apply { if (l.isEmpty()) remove("lang_forced") else putString("lang_forced", l) }.apply() }
        val profile = app?.let { prefs(it).getString("ha_lang", null) }
        apply(LanguageChoice.resolve(l, profile, Resources.getSystem().configuration.locales[0].toLanguageTag()))
        app?.let { prefs(it).edit().putString("lang", lang).apply() }
    }

    /** Sprache aus HA übernehmen (außer sie ist fest eingestellt); true = sie hat sich geändert. */
    fun setLanguage(l: String): Boolean {
        app?.let { prefs(it).edit().putString("ha_lang", l).apply() }
        val tag = LanguageChoice.resolve(forced, l, Resources.getSystem().configuration.locales[0].toLanguageTag())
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

    fun s(id: Int, vararg args: Any): String {
        val resources = res ?: app?.resources ?: return ""
        // Literal percent signs are valid in unformatted UI labels.
        return if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
    }

    /**
     * 24-hour clock? ab 3.2b1 (HA-Panel-Integration#39): HA profile time_format (language|system|12|24) instead of the
     * Android setting everywhere; "language" = pattern of [locale], "system" = Android setting.
     */
    fun is24(ctx: Context): Boolean = is24(timeFormat, locale) { android.text.format.DateFormat.is24HourFormat(ctx) }

    /** [is24] with the app context (HaTime, ab 3.3.3b1). */
    fun is24(): Boolean = is24(timeFormat, locale) { app?.let { android.text.format.DateFormat.is24HourFormat(it) } ?: true }

    /** useAmPm (inverted): 12/24 fixed, "system" = Android setting, otherwise the hour cycle of the language. */
    fun is24(setting: String, loc: Locale, system: () -> Boolean): Boolean = when (setting) {
        "12" -> false
        "24" -> true
        "system" -> system()
        else -> {
            val pat = (java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, loc) as? java.text.SimpleDateFormat)?.toPattern().orEmpty()
            !(pat.contains('h') || pat.contains('K'))
        }
    }

    fun plural(id: Int, n: Int): String = (res ?: app?.resources)?.getQuantityString(id, n, n) ?: n.toString()
}
