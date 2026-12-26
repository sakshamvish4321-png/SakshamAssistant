package com.cailin.assistant

import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.WakeWordConfig
import com.cailin.assistant.data.WakeWordStore
import com.cailin.assistant.service.CailinBootReceiver
import com.cailin.assistant.voice.DetectedEmotion
import com.cailin.assistant.voice.EmotionAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(listOf("hey cailin", "hi cailin", "hello cailin"), defaults)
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
}
