package com.saksham.cailin.ui.orb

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
import com.saksham.cailin.ui.theme.LocalSakshamPalette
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
fun SakshamOrb(
    state: OrbState,
    audioLevel: Float,
    modifier: Modifier = Modifier,
    pulseEnabled: Boolean = true
) {
    val palette = LocalSakshamPalette.current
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

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos == 0L) lastNanos = nanos
                val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNanos = nanos
                elapsedSec += dt

                val targetAudio = if (currentPulse) currentAudio.coerceIn(0f, 1f) else 0f
                val damp = (dt * 12f).coerceIn(0f, 1f)
                smoothAudio += (targetAudio - smoothAudio) * damp

                val rotSpeedY = when (currentState) {
                    OrbState.STANDBY -> 0.18f
                    OrbState.LISTENING -> 0.42f
                    OrbState.THINKING -> 1.65f
                    OrbState.SPEAKING -> 0.55f
                    OrbState.OFFLINE -> 0.10f
                }
                val targetScale = when (currentState) {
                    OrbState.STANDBY -> 1f + sin(elapsedSec * 1.4f) * 0.025f
                    OrbState.LISTENING -> 1f + smoothAudio * 0.24f
                    OrbState.THINKING -> 0.96f + sin(elapsedSec * 3.0f) * 0.02f
                    OrbState.SPEAKING -> 1f + smoothAudio * 0.30f
                    OrbState.OFFLINE -> 1f + sin(elapsedSec * 0.9f) * 0.015f
                }
                val targetDotScale = when (currentState) {
                    OrbState.STANDBY -> 0.92f
                    OrbState.LISTENING -> 1.0f + smoothAudio * 0.35f
                    OrbState.THINKING -> 0.72f
                    OrbState.SPEAKING -> 1.0f + smoothAudio * 0.78f
                    OrbState.OFFLINE -> 0.84f
                }
                val targetAlpha = when (currentState) {
                    OrbState.STANDBY -> 0.42f
                    OrbState.LISTENING -> 0.92f
                    OrbState.THINKING -> 0.85f
                    OrbState.SPEAKING -> 1.0f
                    OrbState.OFFLINE -> 0.34f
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
            val spread = if (state == OrbState.LISTENING) {
                val harmonic = sin(i * 1.7f + elapsedSec * 6f) * 0.5f + 0.5f
                1f + smoothAudio * (0.14f + harmonic * 0.20f)
            } else {
                1f
            }

            val px = p.x * smoothScale * spread
            val py = p.y * smoothScale * spread
            val pz = p.z * smoothScale * spread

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

        val dotColor = palette.foreground
        for (i in projected.indices) {
            val dot = projected[i]
            drawCircle(
                color = dotColor.copy(alpha = dot.alpha.coerceIn(0f, 1f)),
                radius = dot.radius.coerceAtLeast(0.75f),
                center = Offset(dot.x, dot.y)
            )
        }
    }
}
