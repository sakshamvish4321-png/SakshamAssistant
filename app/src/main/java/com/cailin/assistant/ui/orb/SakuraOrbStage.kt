package com.cailin.assistant.ui.orb

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val SAKURA_COLORS = listOf(
    Color(0xFFFFB7C5), // Classic cherry blossom pastel pink
    Color(0xFFFFD6E0), // Soft petal pink
    Color(0xFFFFF4F7), // Translucent white-pink
    Color(0xFFF48FB1)  // Deeper rose-pink accent
)

/**
 * Full-screen Sakura petal orbit & scattering overlay rendered around the central Cailin Orb.
 * Uses a single reusable Path and pre-allocated petal pool for smooth 60fps rendering.
 */
@Composable
fun SakuraPetalOverlay(
    state: OrbState,
    audioLevel: Float,
    orbCenterYFraction: Float = 0.5f,
    orbRadiusPx: Float = 0f,
    enabled: Boolean = true,
    performanceMode: SakuraPerformanceMode = SakuraPerformanceMode.HIGH,
    reducedMotion: Boolean = false,
    wakePulseTrigger: Long = 0L,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    val engine = remember { SakuraPetalEngine() }
    val reusablePath = remember { Path() }
    val highlightPath = remember { Path() }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    var frameTick by remember { mutableLongStateOf(0L) }

    val curState by rememberUpdatedState(state)
    val curAudio by rememberUpdatedState(audioLevel)
    val curPerf by rememberUpdatedState(performanceMode)
    val curReduced by rememberUpdatedState(reducedMotion)
    val curCenterYFrac by rememberUpdatedState(orbCenterYFraction)
    val curOrbRadius by rememberUpdatedState(orbRadiusPx)

    LaunchedEffect(wakePulseTrigger) {
        if (wakePulseTrigger > 0L) {
            engine.triggerWakePulse()
        }
    }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos == 0L) lastNanos = nanos
                val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = nanos

                val w = stageSize.width.toFloat()
                val h = stageSize.height.toFloat()
                if (w > 1f && h > 1f) {
                    val cx = w * 0.5f
                    val cy = h * curCenterYFrac
                    val effectiveOrbR = if (curOrbRadius > 10f) curOrbRadius else min(w, h) * 0.25f
                    engine.step(
                        dtRaw = dt,
                        width = w,
                        height = h,
                        orbCx = cx,
                        orbCy = cy,
                        orbRadius = effectiveOrbR,
                        state = curState,
                        audioLevel = curAudio,
                        perfMode = curPerf,
                        reducedMotion = curReduced
                    )
                }
                frameTick = nanos
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().onSizeChanged { stageSize = it }) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            frameTick

            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas
            val cx = w * 0.5f
            val cy = h * curCenterYFrac
            val orbR = if (curOrbRadius > 10f) curOrbRadius else min(w, h) * 0.25f

            // Soft translucent Sakura Pink + Cyan Glow atmospheric aura behind central orb
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF22D3EE).copy(alpha = engine.orbGlowAlpha * 0.28f),
                        Color(0xFFFF8FAB).copy(alpha = engine.orbGlowAlpha * 0.42f),
                        Color(0xFFF48FB1).copy(alpha = engine.orbGlowAlpha * 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = orbR * 2.15f
                ),
                radius = orbR * 2.15f,
                center = Offset(cx, cy)
            )

            // Subtle liquid glass halo rim
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFFF8FAB).copy(alpha = engine.orbGlowAlpha * 0.48f),
                        Color(0xFF22D3EE).copy(alpha = engine.orbGlowAlpha * 0.52f)
                    )
                ),
                radius = orbR * (1.06f + curAudio * 0.08f),
                center = Offset(cx, cy),
                style = Stroke(width = 1.6f)
            )

            // Wake-word circular energy pulse
            val pulse = engine.wakePulseProgress
            if (pulse > 0f) {
                val pulseR = orbR * (0.45f + pulse * 1.55f)
                val pulseAlpha = ((1f - pulse) * 0.78f).coerceIn(0f, 1f)
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF22D3EE).copy(alpha = pulseAlpha),
                            Color(0xFFFFB7C5).copy(alpha = pulseAlpha)
                        )
                    ),
                    radius = pulseR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 3.5f * (1f - pulse * 0.5f))
                )
            }

            // Ambient glowing cherry blossom motes
            val moteCount = if (curReduced) 6 else curPerf.moteCount
            for (i in 0 until moteCount) {
                val m = engine.motes[i]
                val r = orbR * (m.radiusMul + sin(m.phase) * 0.06f)
                val mx = cx + cos(m.angle) * r
                val my = cy + sin(m.angle) * r
                val twinkle = (0.55f + 0.45f * sin(m.phase * 1.7f)).coerceIn(0f, 1f)
                drawCircle(
                    color = Color(0xFFFFE4EC).copy(alpha = m.alpha * twinkle),
                    radius = m.sizePx,
                    center = Offset(mx, my)
                )
            }

            // Individual animated Sakura petals (notched cherry blossom geometry)
            val poolLimit = if (curReduced) SakuraPerformanceMode.LOW.maxPool else curPerf.maxPool
            for (i in 0 until poolLimit) {
                val p = engine.petals[i]
                if (!p.active || p.alpha <= 0.01f) continue

                val baseColor = SAKURA_COLORS[p.colorIndex and 3]
                val tumbleScaleX = (0.38f + 0.62f * abs(cos(p.tumblePhase))).coerceIn(0.32f, 1f)
                val s = p.sizePx

                reusablePath.reset()
                reusablePath.moveTo(0f, s * 0.52f)
                reusablePath.cubicTo(
                    -s * 0.56f, s * 0.22f,
                    -s * 0.50f, -s * 0.42f,
                    -s * 0.14f, -s * 0.54f
                )
                // Signature cherry blossom V-notch at tip
                reusablePath.lineTo(0f, -s * 0.38f)
                reusablePath.lineTo(s * 0.14f, -s * 0.54f)
                reusablePath.cubicTo(
                    s * 0.50f, -s * 0.42f,
                    s * 0.56f, s * 0.22f,
                    0f, s * 0.52f
                )
                reusablePath.close()

                highlightPath.reset()
                highlightPath.moveTo(0f, s * 0.34f)
                highlightPath.lineTo(0f, -s * 0.22f)

                withTransform({
                    translate(left = p.x, top = p.y)
                    rotate(degrees = p.rotationDeg, pivot = Offset.Zero)
                    scale(scaleX = tumbleScaleX, scaleY = 1f, pivot = Offset.Zero)
                }) {
                    drawPath(
                        path = reusablePath,
                        color = baseColor.copy(alpha = p.alpha.coerceIn(0f, 1f))
                    )
                    drawPath(
                        path = highlightPath,
                        color = Color.White.copy(alpha = (p.alpha * 0.45f).coerceIn(0f, 1f)),
                        style = Stroke(width = (s * 0.08f).coerceAtLeast(1f))
                    )
                }
            }
        }
    }
}
