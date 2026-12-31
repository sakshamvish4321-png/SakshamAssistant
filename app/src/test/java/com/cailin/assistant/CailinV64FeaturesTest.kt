package com.cailin.assistant

import com.cailin.assistant.call.CallVoiceActionType
import com.cailin.assistant.call.CallVoiceCommandParser
import com.cailin.assistant.data.WakeWordConfig
import com.cailin.assistant.live.LiveProtocol
import com.cailin.assistant.tools.ScreenInspector
import com.cailin.assistant.tools.ToolSchemas
import com.cailin.assistant.update.VersionManager
import com.cailin.assistant.wake.WakePhraseMatcher
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CailinV64FeaturesTest {

    @Test
    fun wakeWordDefaultsIncludeHeyCailinOnlyEnabledAndAutoRestart() {
        val cfg = WakeWordConfig()
        assertTrue(cfg.autoRestartAfterWake)
        val enabledPhrases = cfg.entries.filter { it.enabled }.map { it.phrase }
        assertEquals(listOf("hey cailin"), enabledPhrases)
        val allPhrases = cfg.entries.map { it.phrase }
        assertTrue(allPhrases.contains("ok cailin"))
    }

    @Test
    fun wakePhraseMatcherExtractsTrailingCommandsAndHandlesOkGeminiVariants() {
        val phrases = listOf("hey cailin", "ok cailin", "hi cailin", "hello cailin", "cailin", "hey gemini", "ok gemini")

        val trailing1 = WakePhraseMatcher.findMatchWithTrailing("hey cailin open youtube now", phrases)
        assertNotNull(trailing1)
        assertEquals("hey cailin", trailing1?.normalizedPhrase)
        assertEquals("open youtube now", trailing1?.trailingCommand)

        val trailing2 = WakePhraseMatcher.findMatchWithTrailing("o k caitlin read my screen", phrases)
        assertNotNull(trailing2)
        assertEquals("ok cailin", trailing2?.normalizedPhrase)
        assertEquals("read my screen", trailing2?.trailingCommand)

        val trailing3 = WakePhraseMatcher.findMatchWithTrailing("hey katelyn what is the weather", phrases)
        assertNotNull(trailing3)
        assertEquals("hey cailin", trailing3?.normalizedPhrase)
        assertEquals("what is the weather", trailing3?.trailingCommand)

        val gemini1 = WakePhraseMatcher.findMatchWithTrailing("ok jemini check notifications", phrases)
        assertNotNull(gemini1)
        assertEquals("ok gemini", gemini1?.normalizedPhrase)
        assertEquals("check notifications", gemini1?.trailingCommand)

        // Should still ignore unrelated speech
        assertNull(WakePhraseMatcher.findMatchWithTrailing("hello how are you doing today", phrases))
    }

    @Test
    fun liveScreenReadingCommandsAndToolSchemasAreRegistered() {
        val enCmd = CallVoiceCommandParser.parse("Hey Cailin, read my screen")
        assertEquals(CallVoiceActionType.READ_SCREEN, enCmd?.action)

        val hiCmd = CallVoiceCommandParser.parse("OK Cailin, screen par kya hai")
        assertEquals(CallVoiceActionType.READ_SCREEN, hiCmd?.action)

        val padhoCmd = CallVoiceCommandParser.parse("screen padho")
        assertEquals(CallVoiceActionType.READ_SCREEN, padhoCmd?.action)

        val decls = ToolSchemas.buildToolsArray()
            .first().asJsonObject
            .getAsJsonArray("functionDeclarations")
            .map { it.asJsonObject.get("name").asString }
        assertTrue(decls.contains("read_screen"))
        assertTrue(decls.contains("inspect_screen"))
    }

    @Test
    fun screenInspectorDeduplicatesReadableLinesWithoutTruncatingParagraphs() {
        val longParagraph = "This is a full news article paragraph that exceeds sixty characters and must stay intact for live screen reading."
        val formatted = ScreenInspector.formatReadableLines(
            listOf(
                "Breaking News",
                "breaking news",
                longParagraph,
                "   ",
                longParagraph
            )
        )
        assertTrue(formatted.contains("Breaking News"))
        assertTrue(formatted.contains(longParagraph))
        assertEquals(2, formatted.lines().size)
    }

    @Test
    fun fastLiveProtocolAndV64VersionComparisonWork() {
        val json = LiveProtocol.buildSetupPayload(
            voiceName = "Kore",
            systemInstruction = "Test",
            includeTools = false,
            silenceDurationMs = 150
        )
        val vad = JsonParser.parseString(json).asJsonObject
            .getAsJsonObject("setup")
            .getAsJsonObject("realtimeInputConfig")
            .getAsJsonObject("automaticActivityDetection")
        assertEquals(150, vad.get("silenceDurationMs").asInt)
        assertTrue(VersionManager.compareSemanticVersions("6.4.0", "6.3.0") > 0)
        assertFalse(VersionManager.compareSemanticVersions("6.4.0", "6.4.0") != 0)
    }

    @Test
    fun apkSecurityVerifierAcceptsMatchingShaAndCertAndRejectsMismatch() {
        val valid = com.cailin.assistant.update.ApkSecurityVerifier.verifyMetadata(
            computedSha256 = "abc123",
            expectedSha256 = "ABC123",
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 14L,
            installedVersionCode = 13L,
            candidateCerts = listOf("d8b19947"),
            installedCerts = listOf("D8:B1:99:47")
        )
        assertTrue(valid.ok)

        val badSha = com.cailin.assistant.update.ApkSecurityVerifier.verifyMetadata(
            computedSha256 = "deadbeef",
            expectedSha256 = "abc123",
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 14L,
            installedVersionCode = 13L,
            candidateCerts = listOf("d8b19947"),
            installedCerts = listOf("d8b19947")
        )
        assertFalse(badSha.ok)
        assertFalse(badSha.sha256Matched)
    }
}
