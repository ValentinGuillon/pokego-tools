package com.valenting.pokegotools.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The light background and primary blue come from the original application.
// These are development colors; the final dark palette will be reviewed later.
private val LightColors = lightColorScheme(
    primary = Color(0xFF3466AF),
    onPrimary = Color.White,
    background = Color(0xFFFFCB05),
    onBackground = Color(0xFF14264A),
    surface = Color(0xFFFFF5CC),
    onSurface = Color(0xFF14264A)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFCB05),
    onPrimary = Color(0xFF14264A),
    background = Color(0xFF101827),
    onBackground = Color(0xFFEDF1FA),
    surface = Color(0xFF1C2940),
    onSurface = Color(0xFFEDF1FA)
)

@Composable
fun PokegoTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
