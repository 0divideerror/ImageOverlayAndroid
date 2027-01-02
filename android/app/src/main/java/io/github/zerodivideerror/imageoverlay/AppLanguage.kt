package io.github.zerodivideerror.imageoverlay

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList

/** Store stable language identifiers, independent of translated labels. */
internal enum class LanguageChoice(
    val key: String,
) {
    SYSTEM("system"),
    JAPANESE("ja"),
    ENGLISH("en"),
    ;

    companion object {
        /** Resolve a stored language key; missing or unknown identifiers fall back to the device setting. */
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM
    }

    /** Return the effective supported language tag; system mode chooses the first supported device language, or Japanese. */
    fun resolve(deviceLanguages: List<String>): String =
        when (this) {
            SYSTEM -> deviceLanguages.firstOrNull { it == "ja" || it == "en" } ?: "ja"
            JAPANESE -> "ja"
            ENGLISH -> "en"
        }
}

internal object AppLanguage {
    const val KEY = "language"

    /** Open the shared preferences used for application appearance and language settings. */
    fun preferences(context: Context) = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    /** Read the persisted language preference, defaulting to system mode. */
    fun choice(context: Context) = LanguageChoice.fromKey(preferences(context).getString(KEY, null))

    /** Persist a stable language key rather than a translated display label. */
    fun save(
        context: Context,
        choice: LanguageChoice,
    ) {
        preferences(context).edit().putString(KEY, choice.key).apply()
    }

    /** Create a configuration context for the selected language without changing the device locale. */
    fun localized(context: Context): Context {
        val locales = Resources.getSystem().configuration.locales
        val deviceLanguages = (0 until locales.size()).map { locales[it].language }
        val language = choice(context).resolve(deviceLanguages)
        val config = Configuration(context.resources.configuration)
        config.setLocales(LocaleList.forLanguageTags(language))
        return context.createConfigurationContext(config)
    }
}
