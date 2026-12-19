package com.valenting.pokegotools.ui

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.valenting.pokegotools.R

private const val TAPS_TO_OPEN = 3
private const val BURST_MILLIS = 650
private const val SHAKE_VIBRATION_MILLIS = 45L
private const val OPEN_VIBRATION_MILLIS = 85L

// A timed pulse avoids depending on optional OEM-defined haptic presets.
// Mark it as touch feedback so Android can apply the user's vibration policy.
@Suppress("DEPRECATION")
private fun logoPulse(context: Context, durationMillis: Long) {
    val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Vibrator::class.java)
    } ?: return
    if (!vibrator.hasVibrator()) return

    val effect = VibrationEffect.createOneShot(
        durationMillis, VibrationEffect.DEFAULT_AMPLITUDE
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
    } else {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        vibrator.vibrate(effect, attributes)
    }
}

private val lightRays = listOf(
    Offset(-.94f, -.34f), Offset(-.71f, -.71f), Offset(-.27f, -.96f),
    Offset(.27f, -.96f), Offset(.71f, -.71f), Offset(.94f, -.34f)
)

@Composable
internal fun HomeLogo(active: Boolean) {
    // State belongs to this Home visit, not to the active flag. The parent
    // keys the visit on return so the outgoing page never flashes closed.
    var taps by remember { mutableIntStateOf(0) }
    var opened by remember { mutableStateOf(false) }
    var bursting by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val burst = remember { Animatable(0f) }
    val interactionSource = remember { MutableInteractionSource() }
    val view = LocalView.current
    val homeActive by rememberUpdatedState(active)

    val tapCount = taps
    LaunchedEffect(tapCount) {
        if (tapCount == 0) return@LaunchedEffect
        // Restart the wobble on every tap. Rapid taps still count. A pending
        // animation can finish naturally while the outgoing page is covered;
        // it is cancelled when this visit is disposed.
        shake.snapTo(0f)
        shake.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 280
                -5f at 45
                5f at 100
                -3.5f at 155
                2f at 210
                0f at 280
            }
        )
        if (tapCount >= TAPS_TO_OPEN) {
            burst.snapTo(0f)
            opened = true
            bursting = true
            // Play the confirmation at the reveal, not at the third tap.
            // Do not play it if a tool is already sliding over Home.
            if (homeActive) {
                logoPulse(view.context, OPEN_VIBRATION_MILLIS)
            }
            try {
                burst.animateTo(1f, tween(BURST_MILLIS, easing = LinearEasing))
            } finally {
                bursting = false
            }
        }
    }

    Box(
        Modifier.size(208.dp).testTag("screen-home").clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = active && taps < TAPS_TO_OPEN,
            onClick = {
                if (active && taps < TAPS_TO_OPEN) {
                    taps++
                    // A small pulse at the start of every accepted shake.
                    logoPulse(view.context, SHAKE_VIBRATION_MILLIS)
                }
            }
        )
    ) {
        Image(
            painter = painterResource(
                if (opened) R.drawable.logo_foreground else R.drawable.logo_foreground_closed
            ),
            contentDescription = appString(R.string.app_name),
            modifier = Modifier.fillMaxSize()
                .graphicsLayer { rotationZ = shake.value }
                .testTag(if (opened) "home-logo-open" else "home-logo-closed")
        )
        if (bursting) {
            // Light emerges from the gap between the two halves of the logo.
            // It is local to the image, never a full-screen flash.
            Canvas(Modifier.fillMaxSize().testTag("home-logo-burst")) {
                val progress = burst.value.coerceIn(0f, 1f)
                val remaining = 1f - progress
                val strength = remaining * remaining
                val extent = minOf(size.width, size.height)
                val origin = Offset(size.width * .49f, size.height * .53f)
                val center = origin - Offset(0f, extent * .12f * progress)
                val radius = extent * (.09f + .23f * progress)
                val gold = Color(0xFFFFE47C)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = .94f * strength),
                            gold.copy(alpha = .58f * strength),
                            Color.Transparent
                        ),
                        center = center,
                        radius = radius
                    ),
                    radius = radius,
                    center = center
                )
                // Short golden-white rays travel up and out, then fade.
                val rayStart = extent * (.045f + .27f * progress)
                val rayLength = extent * .075f * (1f - .65f * progress)
                for (direction in lightRays) {
                    val start = origin + direction * rayStart
                    val end = start + direction * rayLength
                    drawLine(gold.copy(alpha = .80f * remaining), start, end,
                        strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color.White.copy(alpha = .92f * remaining), start, end,
                        strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
    }
}
