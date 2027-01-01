package io.github.zerodivideerror.imageoverlay

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle

/** Persist identifiers that do not depend on the UI language. */
internal enum class ThemeChoice(
    val key: String,
) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    HIGH_CONTRAST("high_contrast"),
    ;

    companion object {
        /** Unknown and absent keys use the device setting. */
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM
    }

    /** Resolve system mode against the current device night configuration. */
    fun resolve(systemDark: Boolean): ThemeChoice =
        if (this == SYSTEM) {
            if (systemDark) DARK else LIGHT
        } else {
            this
        }
}

/** Semantic colors for application chrome, never for the source or overlay bitmap. */
internal data class ThemePalette(
    val background: Int,
    val ink: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    val surface: Int,
    val preview: Int,
    val card: Int,
    val outline: Int,
    val danger: Int,
    val onDanger: Int,
    val warning: Int,
    val onWarning: Int,
    val selected: Int,
    val lifted: Int,
    val disabled: Int,
    val dark: Boolean,
    val highContrast: Boolean = false,
) {
    companion object {
        val light =
            ThemePalette(
                0xFFF6F7F3.toInt(),
                0xFF162B25.toInt(),
                0xFF52645D.toInt(),
                0xFF335E55.toInt(),
                0xFFFFFFFF.toInt(),
                0xFFE4EBE4.toInt(),
                0xFFE5EAE5.toInt(),
                0xFFFFFFFF.toInt(),
                0xFF899A91.toInt(),
                0xFF9D3D39.toInt(),
                0xFFFFFFFF.toInt(),
                0xFFF2D58C.toInt(),
                0xFF543A08.toInt(),
                0xFFE6F1ED.toInt(),
                0xFFF3FFF9.toInt(),
                0xFF89948E.toInt(),
                false,
            )
        val dark =
            ThemePalette(
                0xFF111C19.toInt(),
                0xFFEDF5EF.toInt(),
                0xFFB4C6BC.toInt(),
                0xFFA8D8C7.toInt(),
                0xFF132A22.toInt(),
                0xFF263730.toInt(),
                0xFF202F29.toInt(),
                0xFF1A2923.toInt(),
                0xFF82988C.toInt(),
                0xFFFFB4AA.toInt(),
                0xFF451713.toInt(),
                0xFFF2D58C.toInt(),
                0xFF543A08.toInt(),
                0xFF354B40.toInt(),
                0xFF3A5146.toInt(),
                0xFF73877E.toInt(),
                true,
            )
        val contrast =
            ThemePalette(
                0xFF000000.toInt(),
                0xFFFFFFFF.toInt(),
                0xFFE5E5E5.toInt(),
                0xFFFFFF00.toInt(),
                0xFF000000.toInt(),
                0xFF171717.toInt(),
                0xFF111111.toInt(),
                0xFF000000.toInt(),
                0xFFFFFFFF.toInt(),
                0xFFFFA9A9.toInt(),
                0xFF000000.toInt(),
                0xFFFFFF00.toInt(),
                0xFF000000.toInt(),
                0xFF303000.toInt(),
                0xFF3A3A00.toInt(),
                0xFF999999.toInt(),
                true,
                true,
            )

        /** Return the palette for the resolved appearance. */
        fun forChoice(choice: ThemeChoice): ThemePalette =
            when (choice) {
                ThemeChoice.SYSTEM, ThemeChoice.LIGHT -> light
                ThemeChoice.DARK -> dark
                ThemeChoice.HIGH_CONTRAST -> contrast
            }
    }
}

/** Own the app-wide theme preference independently of image and set data. */
internal object AppTheme {
    const val KEY = "theme"

    /** Read the stable preference, defaulting to the device setting. */
    fun choice(context: Context) = ThemeChoice.fromKey(AppLanguage.preferences(context).getString(KEY, null))

    /** Persist only an actual change to the appearance preference. */
    fun save(
        context: Context,
        choice: ThemeChoice,
    ) {
        if (choice != AppTheme.choice(context)) {
            AppLanguage
                .preferences(context)
                .edit()
                .putString(KEY, choice.key)
                .apply()
        }
    }

    /** Re-evaluate the current UI mode whenever an activity is created. */
    fun resolved(context: Context): ThemeChoice =
        choice(context).resolve(
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
        )

    /** Return the appearance snapshot for custom views created in this configuration. */
    fun palette(context: Context) = ThemePalette.forChoice(resolved(context))
}

/** Apply locale and appearance before creating native widgets and dialogs. */
open class ThemedActivity : Activity() {
    internal val palette by lazy { AppTheme.palette(this) }

    /** Preserve the device configuration while applying the app locale. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.localized(base))
    }

    /** Select the matching native theme; Android recreates activities on night-mode changes. */
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(
            when (AppTheme.resolved(this)) {
                ThemeChoice.SYSTEM, ThemeChoice.LIGHT -> R.style.AppTheme
                ThemeChoice.DARK -> R.style.AppTheme_Dark
                ThemeChoice.HIGH_CONTRAST -> R.style.AppTheme_Contrast
            },
        )
        super.onCreate(savedInstanceState)
    }
}
