package com.valenting.pokegotools.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiSettingsTest {
    @Test fun defaultsFollowSupportedDeviceLanguageAndTheme() {
        assertEquals(UiSettings(UiLanguage.FRENCH, UiTheme.DARK), UiSettings.defaults("fr", true))
        assertEquals(UiSettings(UiLanguage.ENGLISH, UiTheme.LIGHT), UiSettings.defaults("en", false))
    }
    @Test fun unsupportedDeviceLanguageFallsBackToEnglish() {
        assertEquals(UiLanguage.ENGLISH, UiSettings.defaults("de", false).language)
    }
    @Test fun savedChoicesOverrideDeviceDefaults() {
        assertEquals(UiSettings(UiLanguage.ENGLISH, UiTheme.LIGHT),
            UiSettings.restore("en", "light", UiSettings.defaults("fr", true)))
    }
    @Test fun invalidOrMissingValuesFallBackIndependently() {
        val defaults = UiSettings.defaults("fr", false)
        assertEquals(UiSettings(UiLanguage.FRENCH, UiTheme.DARK), UiSettings.restore("invalid", "dark", defaults))
        assertEquals(defaults, UiSettings.restore(null, "invalid", defaults))
    }
    @Test fun togglesAreReversibleAndLocaleIsExplicit() {
        assertEquals(UiLanguage.ENGLISH, UiLanguage.ENGLISH.other().other())
        assertEquals("fr", UiLanguage.FRENCH.locale.language)
        assertEquals(UiTheme.LIGHT, UiTheme.LIGHT.other().other())
        assertTrue(UiTheme.DARK.isDark)
        assertFalse(UiTheme.LIGHT.isDark)
    }
}
