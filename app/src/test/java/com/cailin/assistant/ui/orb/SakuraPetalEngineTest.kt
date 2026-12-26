package com.cailin.assistant.ui.orb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SakuraPetalEngineTest {

    @Test
    fun idleInitializesCircularOrbitWithExpectedDensity() {
        val engine = SakuraPetalEngine()
        engine.step(
            dtRaw = 0.016f,
            width = 1080f,
            height = 2400f,
            orbCx = 540f,
            orbCy = 1200f,
            orbRadius = 220f,
            state = OrbState.STANDBY,
            audioLevel = 0f,
            perfMode = SakuraPerformanceMode.BALANCED,
            reducedMotion = false
        )
        assertEquals(SakuraPerformanceMode.BALANCED.orbitCount, engine.activeParticleCount())
    }

    @Test
    fun speakingScattersPetalsAndRestoresOrbitAfterward() {
        val engine = SakuraPetalEngine()
        // Establish idle orbit
        engine.step(0.016f, 1080f, 2400f, 540f, 1200f, 220f, OrbState.STANDBY, 0f, SakuraPerformanceMode.HIGH, false)
        val idleCount = engine.activeParticleCount()

        // Speaking triggers scatter wave
        repeat(15) {
            engine.step(0.033f, 1080f, 2400f, 540f, 1200f, 220f, OrbState.SPEAKING, 0.85f, SakuraPerformanceMode.HIGH, false)
        }
        val speakingCount = engine.activeParticleCount()
        assertTrue("Expected scattered petals > idle orbit ($speakingCount vs $idleCount)", speakingCount > idleCount)

        // After speaking, step long enough for scattered petals to drift out & orbit to restore
        repeat(300) {
            engine.step(0.04f, 1080f, 2400f, 540f, 1200f, 220f, OrbState.STANDBY, 0f, SakuraPerformanceMode.HIGH, false)
        }
        assertEquals(SakuraPerformanceMode.HIGH.orbitCount, engine.activeParticleCount())
    }

    @Test
    fun wakePulseExpandsAndCompletesSmoothly() {
        val engine = SakuraPetalEngine()
        engine.triggerWakePulse()
        assertTrue(engine.wakePulseProgress > 0f)
        repeat(50) {
            engine.step(0.033f, 1080f, 2400f, 540f, 1200f, 220f, OrbState.LISTENING, 0.4f, SakuraPerformanceMode.LOW, false)
        }
        assertEquals(-1f, engine.wakePulseProgress, 0.001f)
    }

    @Test
    fun reducedMotionDisablesScattering() {
        val engine = SakuraPetalEngine()
        repeat(20) {
            engine.step(0.033f, 1080f, 2400f, 540f, 1200f, 220f, OrbState.SPEAKING, 0.95f, SakuraPerformanceMode.HIGH, true)
        }
        assertEquals(SakuraPerformanceMode.LOW.orbitCount, engine.activeParticleCount())
    }
}
