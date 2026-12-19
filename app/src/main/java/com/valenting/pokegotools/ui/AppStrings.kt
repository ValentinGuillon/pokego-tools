package com.valenting.pokegotools.ui

import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.valenting.pokegotools.settings.UiLanguage

private val LocalAppResources = compositionLocalOf<Resources?> { null }

/** Only app UI resources change language; catalog names and the device locale do not. */
@Composable
internal fun AppStrings(language: UiLanguage, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val resources = remember(context, configuration, language) {
        val localized = Configuration(configuration).apply { setLocale(language.locale) }
        context.createConfigurationContext(localized).resources
    }
    CompositionLocalProvider(LocalAppResources provides resources, content = content)
}

/** Use for every translatable UI label inside PokegoApp. */
@Composable
internal fun appString(id: Int, vararg args: Any): String {
    val resources = LocalAppResources.current ?: LocalContext.current.resources
    return if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
}
