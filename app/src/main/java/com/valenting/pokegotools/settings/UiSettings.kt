package com.valenting.pokegotools.settings

import java.util.Locale

enum class UiLanguage(val code: String) {
    ENGLISH("en"), FRENCH("fr");

    val locale: Locale get() = Locale.forLanguageTag(code)
    fun other(): UiLanguage = if (this == ENGLISH) FRENCH else ENGLISH

    companion object {
        fun fromCode(code: String?, fallback: UiLanguage): UiLanguage =
            entries.firstOrNull { it.code == code } ?: fallback
    }
}

enum class UiTheme(val key: String) {
    LIGHT("light"), DARK("dark");

    val isDark: Boolean get() = this == DARK
    fun other(): UiTheme = if (this == LIGHT) DARK else LIGHT

    companion object {
        fun fromKey(key: String?, fallback: UiTheme): UiTheme =
            entries.firstOrNull { it.key == key } ?: fallback
    }
}

data class UiSettings(val language: UiLanguage, val theme: UiTheme) {
    companion object {
        fun defaults(systemLanguage: String, systemDark: Boolean): UiSettings = UiSettings(
            UiLanguage.fromCode(systemLanguage, UiLanguage.ENGLISH),
            if (systemDark) UiTheme.DARK else UiTheme.LIGHT
        )

        fun restore(language: String?, theme: String?, defaults: UiSettings): UiSettings = UiSettings(
            UiLanguage.fromCode(language, defaults.language),
            UiTheme.fromKey(theme, defaults.theme)
        )
    }
}
