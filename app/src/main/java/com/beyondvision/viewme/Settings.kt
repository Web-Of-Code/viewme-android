package com.beyondvision.viewme

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** App theme: follow the system, Light, Dark, or ViewME (the Windows app's navy and blue). */
enum class AppTheme { System, Light, Dark, ViewME }

/** App language. [System] follows the device language when it is Spanish or French, else English. */
enum class AppLanguage(val code: String?) { System(null), English("en"), Spanish("es"), French("fr") }

/**
 * The user's settings, saved in SharedPreferences and held in Compose state so the UI follows changes.
 * Defaults: the ViewME theme (as the Windows app looks) and the system language.
 */
object Settings {
    private const val FILE = "settings"
    private const val THEME = "theme"
    private const val LANGUAGE = "language"

    private var prefs: SharedPreferences? = null

    var theme by mutableStateOf(AppTheme.ViewME)
        private set
    var language by mutableStateOf(AppLanguage.System)
        private set

    /** Loads the saved settings. Safe to call more than once (both activities call it). */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        theme = enumOr(p.getString(THEME, null), AppTheme.ViewME)
        language = enumOr(p.getString(LANGUAGE, null), AppLanguage.System)
    }

    fun chooseTheme(value: AppTheme) {
        theme = value
        prefs?.edit()?.putString(THEME, value.name)?.apply()
    }

    fun chooseLanguage(value: AppLanguage) {
        language = value
        prefs?.edit()?.putString(LANGUAGE, value.name)?.commit() // committed now: the activity restarts next
    }

    /** [base] with the chosen language applied; unchanged for System. */
    fun localized(base: Context): Context {
        val p = (base.applicationContext ?: base).getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val code = enumOr(p.getString(LANGUAGE, null), AppLanguage.System).code
        if (code == null) {
            // Back to the device language, also for number and date formats.
            Locale.setDefault(android.content.res.Resources.getSystem().configuration.locales[0])
            return base
        }
        val locale = Locale.forLanguageTag(code)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }

    /** Whether the theme draws dark, given the device's own setting. */
    fun isDark(theme: AppTheme, systemDark: Boolean): Boolean = when (theme) {
        AppTheme.System -> systemDark
        AppTheme.Light -> false
        AppTheme.Dark, AppTheme.ViewME -> true
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback
}
