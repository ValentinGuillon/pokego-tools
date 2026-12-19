package com.valenting.pokegotools.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Overflow menus are a deeper gold than the light background, while other
// light surfaces (such as dialogs) keep their existing colors.
internal val LightOverflowMenuColor = Color(0xFFE6B600)

// Deliberately disable dynamic colors: the app has a stable branded palette.
private val LightColors = lightColorScheme(
    primary = Color(0xFF3466AF), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E6FC), onPrimaryContainer = Color(0xFF14264A),
    secondary = Color(0xFF3466AF), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE799), onSecondaryContainer = Color(0xFF14264A),
    tertiary = Color(0xFF4A607F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD8E6FC), onTertiaryContainer = Color(0xFF14264A),
    background = Color(0xFFFFCB05), onBackground = Color(0xFF14264A),
    // Light panels are a step above the background; completed fields are lighter still.
    surface = Color(0xFFFFE799), onSurface = Color(0xFF14264A),
    surfaceVariant = Color(0xFFFFF5CC), onSurfaceVariant = Color(0xFF33435F),
    surfaceContainerLowest = Color(0xFFFFFBEC), surfaceContainerLow = Color(0xFFFFF8D9),
    surfaceContainer = Color(0xFFFFF1BB), surfaceContainerHigh = Color(0xFFFFEBA7),
    surfaceContainerHighest = Color(0xFFFFE28B), outline = Color(0xFF6D694D)
)

// Provisional navy/yellow companion palette, subject to device review.
private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFCB05), onPrimary = Color(0xFF14264A),
    primaryContainer = Color(0xFF514411), onPrimaryContainer = Color(0xFFFFE384),
    secondary = Color(0xFFA8C9FF), onSecondary = Color(0xFF14264A),
    secondaryContainer = Color(0xFF2C4265), onSecondaryContainer = Color(0xFFE5EDFC),
    tertiary = Color(0xFFC1D0E6), onTertiary = Color(0xFF1C2940),
    tertiaryContainer = Color(0xFF2C4265), onTertiaryContainer = Color(0xFFE5EDFC),
    background = Color(0xFF101827), onBackground = Color(0xFFEDF1FA),
    surface = Color(0xFF1C2940), onSurface = Color(0xFFEDF1FA),
    surfaceVariant = Color(0xFF2C3950), onSurfaceVariant = Color(0xFFCED8EB),
    surfaceContainerLowest = Color(0xFF0D1523), surfaceContainerLow = Color(0xFF172235),
    surfaceContainer = Color(0xFF1C2940), surfaceContainerHigh = Color(0xFF26354D),
    surfaceContainerHighest = Color(0xFF303F57), outline = Color(0xFF9AA9C1)
)

@Composable
fun PokegoTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
