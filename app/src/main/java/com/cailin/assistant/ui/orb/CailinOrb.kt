package com.cailin.assistant.ui.orb

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.lerp
import com.cailin.assistant.data.OrbColorMode
import com.cailin.assistant.data.OrbStyle
import com.cailin.assistant.ui.theme.LocalCailinPalette
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private class ProjectedDot(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
    var radius: Float = 1f,
    var alpha: Float = 1f
)

/**
 * Native 3D monochrome Fibonacci dot-sphere rendered with crisp Compose Canvas circles.
 * No glow, no blur, no gradients, no colors.
 */
@Composable
fun CailinOrb(
    state: OrbState,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    pulseEnabled: Boolean = true,
    orbStyle: OrbStyle = OrbStyle.CLASSIC,
    orbColorMode: OrbColorMode = OrbColorMode.MONOCHROME,
    speedScale: Float = 1.0f
) {
    val palette = LocalCailinPalette.current
    val basePoints = remember { FibonacciSphere.generate(700) }
    val projected = remember(basePoints) { Array(basePoints.size) { ProjectedDot() } }

    var angleY by remember { mutableFloatStateOf(0f) }
    var angleX by remember { mutableFloatStateOf(0.28f) }
    var smoothAudio by remember { mutableFloatStateOf(0f) }
    var smoothScale by remember { mutableFloatStateOf(1f) }
    var smoothDotScale by remember { mutableFloatStateOf(1f) }
    var smoothAlpha by remember { mutableFloatStateOf(0.42f) }
    var elapsedSec by remember { mutableFloatStateOf(0f) }
    var frameTick by remember { mutableStateOf(0L) }

    val currentState by rememberUpdatedState(state)
    val currentAudio by rememberUpdatedState(audioLevel)
    val currentPulse by rememberUpdatedState(pulseEnabled)
    val currentStyle by rememberUpdatedState(orbStyle)
    val currentSpeed by rememberUpdatedState(speedScale.coerceIn(0.5f, 1.5f))

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos == 0L) lastNanos = nanos
                val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = nanos
                elapsedSec += dt * currentSpeed

                val targetAudio = if (currentPulse) currentAudio.coerceIn(0f, 1f) else 0f
                val damp = (dt * 12f).coerceIn(0f, 1f)
                smoothAudio += (targetAudio - smoothAudio) * damp

                val styleRotMul = when (currentStyle) {
                    OrbStyle.VORTEX -> 1.45f
                    OrbStyle.MINIMAL -> 0.65f
                    else -> 1.0f
                }
                val rotSpeedY = when (currentState) {
                    OrbState.STANDBY -> 0.18f
                    OrbState.LISTENING -> 0.42f
                    OrbState.THINKING -> 1.65f
                    OrbState.SPEAKING -> 0.55f
                } * styleRotMul * currentSpeed
                val targetScale = when (currentState) {
                    OrbState.STANDBY -> 1f + sin(elapsedSec * 1.4f) * 0.025f
                    OrbState.LISTENING -> 1f + smoothAudio * 0.24f
                    OrbState.THINKING -> 0.96f + sin(elapsedSec * 3.0f) * 0.02f
                    OrbState.SPEAKING -> 1f + smoothAudio * 0.30f
                }
                val targetDotScale = when (currentState) {
                    OrbState.STANDBY -> 0.92f
                    OrbState.LISTENING -> 1.0f + smoothAudio * 0.35f
                    OrbState.THINKING -> 0.72f
                    OrbState.SPEAKING -> 1.0f + smoothAudio * 0.78f
                }
                val targetAlpha = when (currentState) {
                    OrbState.STANDBY -> 0.42f
                    OrbState.LISTENING -> 0.92f
                    OrbState.THINKING -> 0.85f
                    OrbState.SPEAKING -> 1.0f
                }

                angleY += rotSpeedY * dt
                angleX = 0.28f + sin(elapsedSec * 0.35f) * 0.12f
                smoothScale += (targetScale - smoothScale) * (dt * 8f).coerceIn(0f, 1f)
                smoothDotScale += (targetDotScale - smoothDotScale) * (dt * 9f).coerceIn(0f, 1f)
                smoothAlpha += (targetAlpha - smoothAlpha) * (dt * 6f).coerceIn(0f, 1f)
                frameTick = nanos
            }
        }
    }

    Canvas(modifier = modifier) {
        // Read tick so Compose redraws every frame.
        frameTick

        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseRadius = min(size.width, size.height) * 0.33f
        val cosY = cos(angleY)
        val sinY = sin(angleY)
        val cosX = cos(angleX)
        val sinX = sin(angleX)
        val maxDotBase = (baseRadius * 0.024f).coerceIn(1.5f, 4.2f)

        for (i in basePoints.indices) {
            val p = basePoints[i]
            val spread = when {
                orbStyle == OrbStyle.PULSE -> {
                    val wave = sin(p.y * 5f - elapsedSec * 4.5f) * 0.5f + 0.5f
                    1f + (0.04f + smoothAudio * 0.28f) * wave
                }
                orbStyle == OrbStyle.VORTEX -> {
                    val twist = sin(p.y * 3.5f + elapsedSec * 3.2f) * 0.08f
                    1f + twist + smoothAudio * 0.16f
                }
                orbStyle == OrbStyle.MINIMAL -> {
                    0.82f + smoothAudio * 0.14f
                }
                state == OrbState.LISTENING -> {
                    val harmonic = sin(i * 1.7f + elapsedSec * 6f) * 0.5f + 0.5f
                    1f + smoothAudio * (0.14f + harmonic * 0.20f)
                }
                else -> 1f
            }

            val swirlAngle = if (orbStyle == OrbStyle.VORTEX) p.y * 0.55f else 0f
            val px = (p.x * cos(swirlAngle) - p.z * sin(swirlAngle)) * smoothScale * spread
            val py = p.y * smoothScale * spread
            val pz = (p.x * sin(swirlAngle) + p.z * cos(swirlAngle)) * smoothScale * spread

            // Rotate around Y axis
            val x1 = px * cosY - pz * sinY
            val z1 = px * sinY + pz * cosY

            // Rotate around X axis
            val y2 = py * cosX - z1 * sinX
            val z2 = py * sinX + z1 * cosX

            val perspective = 2.8f / (2.8f - z2 * 0.6f)
            val depth01 = ((z2 + 1.15f) / 2.3f).coerceIn(0f, 1f)

            val dot = projected[i]
            dot.x = cx + x1 * baseRadius * perspective
            dot.y = cy + y2 * baseRadius * perspective
            dot.z = z2
            dot.radius = maxDotBase * (0.38f + depth01 * 0.85f) * perspective * smoothDotScale
            dot.alpha = (0.14f + depth01 * 0.86f) * smoothAlpha
        }

        val dotColor = when (orbColorMode) {
            OrbColorMode.MONOCHROME -> palette.foreground
            OrbColorMode.ACCENT -> palette.accent
            OrbColorMode.REACTIVE -> when (state) {
                OrbState.STANDBY -> lerp(palette.secondary, palette.foreground, 0.35f)
                OrbState.LISTENING -> palette.accent
                OrbState.THINKING -> palette.foreground
                OrbState.SPEAKING -> lerp(palette.accent, palette.foreground, 0.30f)
            }
        }
        val minDotScale = if (orbStyle == OrbStyle.MINIMAL) 0.68f else 1f
        for (i in projected.indices) {
            val dot = projected[i]
            drawCircle(
                color = dotColor.copy(alpha = dot.alpha.coerceIn(0f, 1f)),
                radius = (dot.radius * minDotScale).coerceAtLeast(0.75f),
                center = Offset(dot.x, dot.y)
            )
        }
    }
}
