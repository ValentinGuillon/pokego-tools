package com.valenting.pokegotools.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration

internal class SettingsStore(private val preferences: SharedPreferences) {
    fun read(defaults: UiSettings): UiSettings = UiSettings.restore(
        preferences.all[LANGUAGE] as? String,
        preferences.all[THEME] as? String,
        defaults
    )

    fun write(settings: UiSettings) {
        preferences.edit().putString(LANGUAGE, settings.language.code)
            .putString(THEME, settings.theme.key).apply()
    }

    companion object {
        private const val FILE = "ui_settings"
        private const val LANGUAGE = "language"
        private const val THEME = "theme"

        fun from(context: Context): SettingsStore = SettingsStore(
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        )

        fun defaults(configuration: Configuration): UiSettings = UiSettings.defaults(
            configuration.locales[0].language,
            configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        )
    }
}
