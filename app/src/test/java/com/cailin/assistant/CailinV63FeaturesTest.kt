package com.cailin.assistant

import com.cailin.assistant.ai.GeminiModelCatalog
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.live.LiveProtocol
import com.cailin.assistant.tools.ToolSchemas
import com.cailin.assistant.update.UpdateChecker
import com.cailin.assistant.update.VersionManager
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CailinV63FeaturesTest {

    @Test
    fun geminiModelNormalizationHandlesCustomAndPrefixedIds() {
        assertEquals(
            "models/gemini-3.1-flash-live-preview",
            CailinConstants.normalizeGeminiLiveModel("")
        )
        assertEquals(
            "models/gemini-2.5-flash-native-audio-preview-12-2025",
            CailinConstants.normalizeGeminiLiveModel("gemini-2.5-flash-native-audio-preview-12-2025")
        )
        assertEquals(
            "models/gemini-2.0-flash-live-001",
            CailinConstants.normalizeGeminiLiveModel("  models/gemini-2.0-flash-live-001  ")
        )
        assertEquals(
            "gemini-2.5-pro",
            CailinConstants.normalizeGeminiTextModel("models/gemini-2.5-pro", CailinConstants.DEFAULT_GEMINI_FAST_MODEL)
        )
        assertEquals(
            "gemini-2.5-flash",
            CailinConstants.normalizeGeminiTextModel("   ", CailinConstants.DEFAULT_GEMINI_FAST_MODEL)
        )
    }

    @Test
    fun liveProtocolUsesConfiguredModelAndSilenceThresholdInsteadOfFixedModel() {
        val customModel = "gemini-2.5-flash-native-audio-preview-12-2025"
        val json = LiveProtocol.buildSetupPayload(
            voiceName = "Kore",
            systemInstruction = "Test prompt",
            includeTools = false,
            includeOutputTranscription = true,
            modelId = customModel,
            silenceDurationMs = 200
        )
        val root = JsonParser.parseString(json).asJsonObject
        val setup = root.getAsJsonObject("setup")
        assertEquals("models/$customModel", setup.get("model").asString)
        val vad = setup.getAsJsonObject("realtimeInputConfig")
            .getAsJsonObject("automaticActivityDetection")
        assertEquals(200, vad.get("silenceDurationMs").asInt)
        assertTrue(setup.has("outputAudioTranscription"))
    }

    @Test
    fun geminiModelCatalogParsesLiveAndTextModelsAndExcludesEmbeddings() {
        val fakeCatalogJson = """
            {
              "models": [
                {
                  "name": "models/gemini-2.5-flash-native-audio-preview-12-2025",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                },
                {
                  "name": "models/gemini-2.5-flash",
                  "supportedGenerationMethods": ["generateContent", "countTokens"]
                },
                {
                  "name": "models/gemini-2.5-pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/text-embedding-004",
                  "supportedGenerationMethods": ["embedContent", "generateContent"]
                },
                {
                  "name": "models/imagen-3.0-generate-002",
                  "supportedGenerationMethods": ["generateContent"]
                }
              ]
            }
        """.trimIndent()

        val parsed = GeminiModelCatalog.parseModelsResponse(fakeCatalogJson)
        assertTrue(parsed.ok)
        assertTrue(parsed.liveModels.contains("models/gemini-2.5-flash-native-audio-preview-12-2025"))
        assertTrue(parsed.textModels.contains("gemini-2.5-flash"))
        assertTrue(parsed.textModels.contains("gemini-2.5-pro"))
        assertFalse(parsed.textModels.any { it.contains("embedding") })
        assertFalse(parsed.textModels.any { it.contains("imagen") })
    }

    @Test
    fun routerConfigAndToolSchemasExposeDynamicGeminiModelControls() {
        val cfg = LlmRouterConfig(geminiLiveModel = "gemini-2.0-flash-live-001")
        assertEquals("models/gemini-2.0-flash-live-001", cfg.effectiveGeminiLiveModel())

        val decls = ToolSchemas.buildToolsArray()
            .first().asJsonObject
            .getAsJsonArray("functionDeclarations")
            .map { it.asJsonObject.get("name").asString }
        assertTrue(decls.contains("set_gemini_model"))
    }

    @Test
    fun publicGitHubReleaseUpdateChecksWorkWithoutTokenAndCompareV630OverV620() {
        assertTrue(VersionManager.compareSemanticVersions("6.3.0", "6.2.0") > 0)
        val apiUrl = UpdateChecker.buildGithubReleasesApiUrl("sakshamvish4321-png/SakshamAssistant")
        val releaseJson = """
            {
              "tag_name": "v6.3.0",
              "published_at": "2026-12-30T06:00:00Z",
              "body": "Cailin v6.3.0",
              "assets": [
                {
                  "name": "Cailin-debug.apk",
                  "size": 170000000,
                  "digest": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                  "url": "https://api.github.com/repos/sakshamvish4321-png/SakshamAssistant/releases/assets/201",
                  "browser_download_url": "https://github.com/sakshamvish4321-png/SakshamAssistant/releases/download/v6.3.0/Cailin-debug.apk"
                }
              ]
            }
        """.trimIndent()

        val manifest = UpdateChecker.parseGitHubReleaseJson(
            body = releaseJson,
            apiUrl = apiUrl,
            preferApiAssets = false,
            fetchAssetText = { _, _ -> null }
        )
        assertNotNull(manifest)
        assertEquals("6.3.0", manifest?.latestVersionName)
        assertEquals(
            "https://github.com/sakshamvish4321-png/SakshamAssistant/releases/download/v6.3.0/Cailin-debug.apk",
            manifest?.apkUrl
        )
    }
}
