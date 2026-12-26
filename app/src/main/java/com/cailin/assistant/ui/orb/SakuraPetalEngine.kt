package com.cailin.assistant.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

enum class SakuraPerformanceMode(val label: String, val orbitCount: Int, val maxPool: Int, val moteCount: Int) {
    HIGH("high", 26, 140, 22),
    BALANCED("balanced", 18, 90, 12),
    LOW("low", 10, 44, 6);

    companion object {
        fun fromLabel(raw: String): SakuraPerformanceMode =
            entries.firstOrNull { it.label.equals(raw.trim(), ignoreCase = true) } ?: HIGH
    }
}

enum class PetalMode {
    ORBIT,
    RESTORE_TO_ORBIT,
    SCATTER_FALL
}

class SakuraPetal(
    var active: Boolean = false,
    var mode: PetalMode = PetalMode.ORBIT,
    var orbitSlot: Int = 0,
    var orbitAngle: Float = 0f,
    var orbitRadiusMul: Float = 1f,
    var bobPhase: Float = 0f,
    var x: Float = 0f,
    var y: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var rotationDeg: Float = 0f,
    var rotSpeedDeg: Float = 0f,
    var tumblePhase: Float = 0f,
    var tumbleSpeed: Float = 2.4f,
    var sizePx: Float = 14f,
    var alpha: Float = 0f,
    var baseAlpha: Float = 0.8f,
    var colorIndex: Int = 0,
    var depth: Float = 1f,
    var lifeSec: Float = 0f,
    var maxLifeSec: Float = 5.5f
)

class AmbientMote(
    var angle: Float = 0f,
    var radiusMul: Float = 1f,
    var speed: Float = 0.25f,
    var sizePx: Float = 2.5f,
    var phase: Float = 0f,
    var alpha: Float = 0.45f
)

/**
 * Pooled, allocation-free Sakura petal particle physics engine.
 * Handles circular orbit (IDLE/LISTENING), spiral trails (THINKING),
 * audio-synchronized multi-directional scatter with gravity + air resistance (SPEAKING),
 * and seamless orbit restoration (AFTER SPEAKING).
 */
class SakuraPetalEngine(
    private val rng: Random = Random(2026)
) {
    val petals: Array<SakuraPetal> = Array(MAX_POOL_CAPACITY) { SakuraPetal() }
    val motes: Array<AmbientMote> = Array(MAX_MOTES) { idx ->
        AmbientMote(
            angle = (idx.toFloat() / MAX_MOTES) * TWO_PI,
            radiusMul = 0.88f + rng.nextFloat() * 0.48f,
            speed = (0.14f + rng.nextFloat() * 0.22f) * if (idx % 2 == 0) 1f else -1f,
            sizePx = 1.8f + rng.nextFloat() * 2.6f,
            phase = rng.nextFloat() * TWO_PI,
            alpha = 0.25f + rng.nextFloat() * 0.45f
        )
    }

    var wakePulseProgress: Float = -1f
        private set
    var orbGlowAlpha: Float = 0.16f
        private set

    private var initializedOrbit = false
    private var lastState: OrbState = OrbState.STANDBY
    private var prevAudioLevel: Float = 0f
    private var scatterAccumulator: Float = 0f
    private var waveCooldownSec: Float = 0f
    private var elapsedSec: Float = 0f
    private var currentPerfMode: SakuraPerformanceMode = SakuraPerformanceMode.HIGH

    fun triggerWakePulse() {
        wakePulseProgress = 0.001f
    }

    fun step(
        dtRaw: Float,
        width: Float,
        height: Float,
        orbCx: Float,
        orbCy: Float,
        orbRadius: Float,
        state: OrbState,
        audioLevel: Float,
        perfMode: SakuraPerformanceMode,
        reducedMotion: Boolean
    ) {
        if (width <= 1f || height <= 1f || orbRadius <= 1f) return
        val dt = dtRaw.coerceIn(0.001f, 0.05f)
        elapsedSec += dt
        val audio = audioLevel.coerceIn(0f, 1f)

        val effectivePerf = if (reducedMotion) SakuraPerformanceMode.LOW else perfMode
        if (!initializedOrbit || effectivePerf != currentPerfMode) {
            currentPerfMode = effectivePerf
            ensureOrbitRing(orbCx, orbCy, orbRadius, effectivePerf.orbitCount, smoothRestore = initializedOrbit)
            initializedOrbit = true
        }

        // Update wake pulse ring
        if (wakePulseProgress > 0f) {
            wakePulseProgress += dt * 1.45f
            if (wakePulseProgress >= 1f) wakePulseProgress = -1f
        }

        // Smooth glow level
        val targetGlow = when (state) {
            OrbState.STANDBY -> 0.16f
            OrbState.LISTENING -> 0.26f + audio * 0.22f
            OrbState.THINKING -> 0.34f + (sin(elapsedSec * 3.5f) * 0.5f + 0.5f) * 0.14f
            OrbState.SPEAKING -> 0.28f + audio * 0.34f
        }
        orbGlowAlpha += (targetGlow - orbGlowAlpha) * (dt * 6f).coerceIn(0f, 1f)

        // State transitions
        if (state != lastState) {
            if (state == OrbState.SPEAKING && !reducedMotion) {
                spawnScatterWave(
                    orbCx = orbCx,
                    orbCy = orbCy,
                    orbRadius = orbRadius,
                    count = (effectivePerf.orbitCount * 0.65f).toInt().coerceAtLeast(6),
                    intensity = maxOf(0.55f, audio),
                    maxPool = effectivePerf.maxPool
                )
            } else if (lastState == OrbState.SPEAKING) {
                // Smoothly restore orbit petals after speaking without snapping.
                ensureOrbitRing(orbCx, orbCy, orbRadius, effectivePerf.orbitCount, smoothRestore = true)
            }
            lastState = state
        }

        // Continuous audio-synchronized scattering during SPEAKING
        if (state == OrbState.SPEAKING && !reducedMotion) {
            waveCooldownSec = (waveCooldownSec - dt).coerceAtLeast(0f)
            // Gentle wave when speech resumes after a pause
            if (prevAudioLevel < 0.08f && audio >= 0.16f && waveCooldownSec <= 0f) {
                spawnScatterWave(
                    orbCx = orbCx,
                    orbCy = orbCy,
                    orbRadius = orbRadius,
                    count = (effectivePerf.orbitCount * 0.45f).toInt().coerceAtLeast(4),
                    intensity = audio,
                    maxPool = effectivePerf.maxPool
                )
                waveCooldownSec = 0.45f
            }
            if (audio > 0.06f) {
                val rate = (4f + audio * 26f) * (effectivePerf.maxPool / 140f)
                scatterAccumulator += rate * dt
                val toSpawn = scatterAccumulator.toInt()
                if (toSpawn > 0) {
                    scatterAccumulator -= toSpawn
                    spawnScatterWave(
                        orbCx = orbCx,
                        orbCy = orbCy,
                        orbRadius = orbRadius,
                        count = toSpawn.coerceAtMost(5),
                        intensity = audio,
                        maxPool = effectivePerf.maxPool
                    )
                }
            }
        }
        prevAudioLevel = audio

        val orbitSpeed = when (state) {
            OrbState.STANDBY -> if (reducedMotion) 0.16f else 0.34f
            OrbState.LISTENING -> 0.58f + audio * 0.48f
            OrbState.THINKING -> 1.15f
            OrbState.SPEAKING -> 0.45f + audio * 0.35f
        }

        val scaleBase = (orbRadius / 160f).coerceIn(0.65f, 1.8f)

        // Step ambient particles
        val activeMotes = effectivePerf.moteCount
        for (i in 0 until activeMotes) {
            val m = motes[i]
            val mul = if (state == OrbState.THINKING) 1.8f else 1f
            m.angle += m.speed * mul * dt
            m.phase += dt * 1.8f
        }

        // Step pooled Sakura petals
        val poolLimit = effectivePerf.maxPool
        for (i in 0 until poolLimit) {
            val p = petals[i]
            if (!p.active) continue

            p.lifeSec += dt
            p.tumblePhase += p.tumbleSpeed * dt

            when (p.mode) {
                PetalMode.ORBIT -> {
                    p.orbitAngle += orbitSpeed * dt
                    val spiralOffset = if (state == OrbState.THINKING) {
                        sin(elapsedSec * 2.4f - p.orbitAngle * 2f) * 0.14f - 0.05f
                    } else {
                        0f
                    }
                    val audioPulse = when (state) {
                        OrbState.LISTENING -> audio * 0.18f
                        OrbState.SPEAKING -> audio * 0.12f
                        else -> 0f
                    }
                    val bob = sin(elapsedSec * 1.5f + p.bobPhase) * 0.045f
                    val radius = orbRadius * (p.orbitRadiusMul + spiralOffset + audioPulse + bob)
                    val targetX = orbCx + cos(p.orbitAngle) * radius
                    val targetY = orbCy + sin(p.orbitAngle) * radius

                    p.x += (targetX - p.x) * (dt * 10f).coerceIn(0f, 1f)
                    p.y += (targetY - p.y) * (dt * 10f).coerceIn(0f, 1f)
                    p.rotationDeg = (p.orbitAngle * RAD_TO_DEG) + 90f + sin(p.bobPhase + elapsedSec) * 14f
                    val targetA = p.baseAlpha * if (state == OrbState.STANDBY) 0.85f else 1.0f
                    p.alpha += (targetA - p.alpha) * (dt * 4f).coerceIn(0f, 1f)
                }

                PetalMode.RESTORE_TO_ORBIT -> {
                    p.orbitAngle += orbitSpeed * dt
                    val radius = orbRadius * p.orbitRadiusMul
                    val targetX = orbCx + cos(p.orbitAngle) * radius
                    val targetY = orbCy + sin(p.orbitAngle) * radius

                    p.x += (targetX - p.x) * (dt * 3.6f).coerceIn(0f, 1f)
                    p.y += (targetY - p.y) * (dt * 3.6f).coerceIn(0f, 1f)
                    p.rotationDeg += p.rotSpeedDeg * dt * 0.5f
                    p.alpha += (p.baseAlpha - p.alpha) * (dt * 2.4f).coerceIn(0f, 1f)

                    val dx = targetX - p.x
                    val dy = targetY - p.y
                    if (dx * dx + dy * dy < 36f) {
                        p.mode = PetalMode.ORBIT
                    }
                }

                PetalMode.SCATTER_FALL -> {
                    // Realistic gravity + air resistance + gentle flutter drift
                    val gravity = 125f * scaleBase * p.depth
                    p.vy += gravity * dt
                    val airDragX = (1f - 1.25f * dt).coerceIn(0.8f, 1f)
                    val airDragY = (1f - 0.72f * dt).coerceIn(0.85f, 1f)
                    p.vx *= airDragX
                    p.vy *= airDragY

                    // Cross-breeze flutter
                    p.vx += sin(p.tumblePhase * 1.3f + p.lifeSec * 2.0f) * 44f * scaleBase * dt

                    p.x += p.vx * dt
                    p.y += p.vy * dt
                    p.rotationDeg += p.rotSpeedDeg * dt

                    // Fade gradually near the bottom of screen or end of life
                    val bottomFadeStart = height * 0.72f
                    val posFade = if (p.y > bottomFadeStart) {
                        (1f - (p.y - bottomFadeStart) / (height * 0.28f)).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                    val lifeFade = if (p.lifeSec > p.maxLifeSec * 0.75f) {
                        (1f - (p.lifeSec - p.maxLifeSec * 0.75f) / (p.maxLifeSec * 0.25f)).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                    val fadeIn = (p.lifeSec / 0.25f).coerceIn(0f, 1f)
                    p.alpha = p.baseAlpha * fadeIn * minOf(posFade, lifeFade)

                    if (p.y > height + 40f || p.x < -60f || p.x > width + 60f || p.lifeSec >= p.maxLifeSec || p.alpha <= 0.01f) {
                        p.active = false
                    }
                }
            }
        }
    }

    private fun ensureOrbitRing(
        orbCx: Float,
        orbCy: Float,
        orbRadius: Float,
        orbitCount: Int,
        smoothRestore: Boolean
    ) {
        // Deactivate excess orbit petals if density lowered
        for (i in petals.indices) {
            val p = petals[i]
            if ((p.mode == PetalMode.ORBIT || p.mode == PetalMode.RESTORE_TO_ORBIT) && i >= orbitCount) {
                p.active = false
            }
        }

        val scaleBase = (orbRadius / 160f).coerceIn(0.65f, 1.8f)
        for (slot in 0 until orbitCount) {
            val p = petals[slot]
            val angle = (slot.toFloat() / orbitCount) * TWO_PI
            val radiusMul = 1.02f + (slot % 3) * 0.055f + (rng.nextFloat() - 0.5f) * 0.04f
            if (p.active && (p.mode == PetalMode.ORBIT || p.mode == PetalMode.RESTORE_TO_ORBIT)) {
                p.orbitSlot = slot
                p.orbitRadiusMul = radiusMul
                continue
            }
            p.active = true
            p.mode = if (smoothRestore) PetalMode.RESTORE_TO_ORBIT else PetalMode.ORBIT
            p.orbitSlot = slot
            p.orbitAngle = angle
            p.orbitRadiusMul = radiusMul
            p.bobPhase = rng.nextFloat() * TWO_PI
            val spawnR = if (smoothRestore) orbRadius * (1.28f + rng.nextFloat() * 0.25f) else orbRadius * radiusMul
            p.x = orbCx + cos(angle) * spawnR
            p.y = orbCy + sin(angle) * spawnR
            p.vx = 0f
            p.vy = 0f
            p.rotationDeg = angle * RAD_TO_DEG + 90f
            p.rotSpeedDeg = (rng.nextFloat() - 0.5f) * 70f
            p.tumblePhase = rng.nextFloat() * TWO_PI
            p.tumbleSpeed = 1.6f + rng.nextFloat() * 1.4f
            p.sizePx = (11f + rng.nextFloat() * 8f) * scaleBase
            p.baseAlpha = 0.65f + rng.nextFloat() * 0.30f
            p.alpha = if (smoothRestore) 0.05f else p.baseAlpha
            p.colorIndex = slot % 4
            p.depth = 0.8f + (slot % 4) * 0.12f
            p.lifeSec = 0f
        }
    }

    private fun spawnScatterWave(
        orbCx: Float,
        orbCy: Float,
        orbRadius: Float,
        count: Int,
        intensity: Float,
        maxPool: Int
    ) {
        val scaleBase = (orbRadius / 160f).coerceIn(0.65f, 1.8f)
        val orbitReserve = currentPerfMode.orbitCount
        var spawned = 0
        for (i in orbitReserve until maxPool) {
            if (spawned >= count) break
            val p = petals[i]
            if (p.active) continue

            val angle = rng.nextFloat() * TWO_PI
            val launchRadius = orbRadius * (0.94f + rng.nextFloat() * 0.18f)
            val speed = (115f + rng.nextFloat() * 210f) * (0.55f + intensity * 0.85f) * scaleBase

            p.active = true
            p.mode = PetalMode.SCATTER_FALL
            p.x = orbCx + cos(angle) * launchRadius
            p.y = orbCy + sin(angle) * launchRadius
            p.vx = cos(angle) * speed
            p.vy = sin(angle) * speed * 0.85f - 35f * scaleBase
            p.rotationDeg = rng.nextFloat() * 360f
            p.rotSpeedDeg = (rng.nextFloat() - 0.5f) * 200f
            p.tumblePhase = rng.nextFloat() * TWO_PI
            p.tumbleSpeed = 2.5f + rng.nextFloat() * 3.0f
            p.sizePx = (10f + rng.nextFloat() * 11f) * scaleBase
            p.baseAlpha = 0.72f + rng.nextFloat() * 0.28f
            p.alpha = 0.1f
            p.colorIndex = rng.nextInt(4)
            p.depth = 0.65f + rng.nextFloat() * 0.60f
            p.lifeSec = 0f
            p.maxLifeSec = 4.2f + rng.nextFloat() * 2.8f
            spawned++
        }
    }

    fun activeParticleCount(): Int = petals.count { it.active }

    private companion object {
        const val MAX_POOL_CAPACITY = 140
        const val MAX_MOTES = 24
        const val TWO_PI = (PI * 2.0).toFloat()
        const val RAD_TO_DEG = (180.0 / PI).toFloat()
    }
}
