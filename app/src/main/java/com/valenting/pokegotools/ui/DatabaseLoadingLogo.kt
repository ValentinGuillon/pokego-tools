package com.valenting.pokegotools.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.valenting.pokegotools.R

private enum class LoadingPhase { HIDDEN, SHAKING, OPEN }
private const val OPEN_EFFECT_MILLIS = 650
private const val OPEN_DISPLAY_MILLIS = OPEN_EFFECT_MILLIS * 2

/** A visual indicator only: never delays catalog readiness, navigation or tests. */
@Composable
internal fun DatabaseLoadingLogo(loading: Boolean, ready: Boolean) {
    var phase by remember { mutableStateOf(if (loading) LoadingPhase.SHAKING else LoadingPhase.HIDDEN) }
    val burst = remember { Animatable(0f) }
    LaunchedEffect(loading, ready) {
        when {
            loading -> phase = LoadingPhase.SHAKING
            ready && phase == LoadingPhase.SHAKING -> {
                burst.snapTo(0f)
                phase = LoadingPhase.OPEN
                burst.animateTo(1f, tween(OPEN_DISPLAY_MILLIS, easing = LinearEasing))
                phase = LoadingPhase.HIDDEN
            }
            !ready -> phase = LoadingPhase.HIDDEN
        }
    }
    if (phase == LoadingPhase.HIDDEN) return
    val opened = phase == LoadingPhase.OPEN
    Box(Modifier.size(42.dp).testTag("database-loading-indicator")) {
        val angle = if (!opened) {
            val wobble = rememberInfiniteTransition(label = "database-logo-shake")
            val value by wobble.animateFloat(
                initialValue = 0f, targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1000
                        -10f at 45
                        10f at 100
                        -7f at 155
                        4f at 210
                        0f at 280
                        0f at 1000
                    }, repeatMode = RepeatMode.Restart
                ), label = "shake-and-rest"
            )
            value
        } else 0f
        Image(painterResource(if (opened) R.drawable.logo_foreground else R.drawable.logo_foreground_closed),
            contentDescription = appString(if (opened) R.string.ng_loading_done else R.string.database_loading),
            modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = angle }
                .testTag(if (opened) "database-logo-open" else "database-logo-closed"))
        if (opened) {
            Canvas(Modifier.fillMaxSize()) {
                // Finish the same burst in the first half, then hold the open logo.
                val progress = (burst.value * 2f).coerceAtMost(1f)
                val radius = size.minDimension * (.10f + .27f * progress)
                val center = Offset(size.width * .49f, size.height * (.53f - .12f * progress))
                drawCircle(brush = Brush.radialGradient(listOf(Color.White.copy(alpha = 1f - progress),
                    Color(0xFFFFE47C).copy(alpha = .7f * (1f - progress)), Color.Transparent), center = center, radius = radius),
                    radius = radius, center = center)
            }
        }
    }
}
