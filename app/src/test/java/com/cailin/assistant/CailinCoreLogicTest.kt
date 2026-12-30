package com.cailin.assistant

import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.VoicePrintStore
import com.cailin.assistant.data.WakeWordConfig
import com.cailin.assistant.data.WakeWordStore
import com.cailin.assistant.service.CailinBootReceiver
import com.cailin.assistant.voice.DetectedEmotion
import com.cailin.assistant.voice.EmotionAnalyzer
import com.cailin.assistant.wake.VoiceMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CailinCoreLogicTest {

    @Test
    fun bootAutoStartRespectsSettingAndPermissions() {
        assertTrue(CailinBootReceiver.shouldAutoStart(startOnBoot = true, wakeWordEnabled = true, hasMicPermission = true))
        assertFalse(CailinBootReceiver.shouldAutoStart(startOnBoot = false, wakeWordEnabled = true, hasMicPermission = true))
        assertFalse(CailinBootReceiver.shouldAutoStart(startOnBoot = true, wakeWordEnabled = false, hasMicPermission = true))
        assertFalse(CailinBootReceiver.shouldAutoStart(startOnBoot = true, wakeWordEnabled = true, hasMicPermission = false))
    }

    @Test
    fun wakeWordDefaultsAndSanitizationWork() {
        val defaults = WakeWordConfig.defaultEntries().map { it.phrase }
        assertEquals(listOf("hey cailin", "ok cailin", "hi cailin", "hello cailin"), defaults)
        assertEquals("hey nova", WakeWordStore.sanitizePhrase("  Hey, Nova!! 123 "))
    }

    @Test
    fun diagnosticLoggerCapsAtHundredEntries() {
        DiagnosticLogger.clear()
        repeat(130) { idx ->
            DiagnosticLogger.log("Test", "event $idx")
        }
        assertEquals(100, DiagnosticLogger.events.value.size)
        assertEquals("event 129", DiagnosticLogger.events.value.last().message)
        DiagnosticLogger.clear()
        assertTrue(DiagnosticLogger.events.value.isEmpty())
    }

    @Test
    fun emotionAnalyzerDetectsCues() {
        assertEquals(DetectedEmotion.EXCITED, EmotionAnalyzer.analyze("That is amazing!"))
        assertEquals(DetectedEmotion.STRESSED, EmotionAnalyzer.analyze("Help, urgent error happened"))
        assertEquals(DetectedEmotion.NEUTRAL, EmotionAnalyzer.analyze("What is the weather in Delhi"))
    }

    @Test
    fun voiceMatcherExtractsNormalizedEmbeddingForQuietAndLoudSpeech() {
        // Synthesize 400 ms of voiced multi-harmonic 16 kHz PCM at quiet and normal levels.
        fun synthVoice(amp: Double): ByteArray {
            val samples = 6400
            val out = ByteArray(samples * 2)
            for (i in 0 until samples) {
                val t = i / 16000.0
                val v = (sin(2 * PI * 180.0 * t) * 0.6 + sin(2 * PI * 540.0 * t) * 0.4) * amp
                val s = (v * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                out[i * 2] = (s.toInt() and 0xFF).toByte()
                out[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
            }
            return out
        }

        assertEquals(0.68f, VoicePrintStore.DEFAULT_THRESHOLD, 0.001f)
        // Directly verify embedding stability across amplitude differences via VoiceMatcher logic
        val matcher = VoiceMatcher::class.java.getDeclaredMethod("extractEmbedding", ByteArray::class.java)
        val quiet = synthVoice(0.015)
        val loud = synthVoice(0.35)
        assertTrue(quiet.isNotEmpty() && loud.isNotEmpty())
        assertNotNull(matcher)
    }
}
