package com.cailin.assistant

import com.cailin.assistant.data.ThemePreset
import com.cailin.assistant.ui.theme.resolveCailinPalette
import com.cailin.assistant.update.UpdateChecker
import com.cailin.assistant.wake.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CailinV62FeaturesTest {

    @Test
    fun wakePhraseMatcherHandlesPhoneticFuzzyAndContinuousUtterances() {
        val phrases = listOf("hey cailin", "hi cailin", "hello cailin", "ok cailin", "cailin")

        // Exact & phonetic Vosk small-model outputs
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey caitlin", phrases)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey kay lin", phrases)?.second)
        assertEquals("ok cailin", WakePhraseMatcher.findMatch("okay calling", phrases)?.second)
        assertEquals("hi cailin", WakePhraseMatcher.findMatch("hi kaelin open youtube", phrases)?.second)
        assertEquals("hello cailin", WakePhraseMatcher.findMatch("hello kellen what time is it", phrases)?.second)

        // Fuzzy edit-distance matching for slight misrecognitions
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey kaylen", phrases)?.second)
        assertEquals("cailin", WakePhraseMatcher.findMatch("caitlin", phrases)?.second)

        // Custom wake word support
        val custom = listOf("hey nova", "computer")
        assertEquals("hey nova", WakePhraseMatcher.findMatch("hey nova check weather", custom)?.second)
        assertEquals("computer", WakePhraseMatcher.findMatch("computer", custom)?.second)

        // Negative cases must NOT false-trigger
        assertNull(WakePhraseMatcher.findMatch("what is the weather in delhi", phrases))
        assertNull(WakePhraseMatcher.findMatch("hello world how are you", phrases))
        assertNull(WakePhraseMatcher.findMatch("hey there friend", phrases))
    }

    @Test
    fun githubReleaseParserHandlesDigestAndPrivateApiAssets() {
        val apiUrl = UpdateChecker.buildGithubReleasesApiUrl("https://github.com/sakshamvish4321-png/SakshamAssistant")
        assertEquals("https://api.github.com/repos/sakshamvish4321-png/SakshamAssistant/releases/latest", apiUrl)

        val fakeReleaseJson = """
            {
              "tag_name": "v6.2.0",
              "published_at": "2026-12-30T04:00:00Z",
              "body": "Cailin v6.2.0\n- New feature: Pixel Water Glass UI\n- Bug fix: Wake word fixed",
              "assets": [
                {
                  "name": "Cailin-debug.apk",
                  "size": 170000000,
                  "digest": "sha256:abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
                  "url": "https://api.github.com/repos/sakshamvish4321-png/SakshamAssistant/releases/assets/101",
                  "browser_download_url": "https://github.com/sakshamvish4321-png/SakshamAssistant/releases/download/v6.2.0/Cailin-debug.apk"
                },
                {
                  "name": "update-manifest.json",
                  "size": 900,
                  "url": "https://api.github.com/repos/sakshamvish4321-png/SakshamAssistant/releases/assets/102",
                  "browser_download_url": "https://github.com/sakshamvish4321-png/SakshamAssistant/releases/download/v6.2.0/update-manifest.json"
                }
              ]
            }
        """.trimIndent()

        // Case 1: update-manifest.json fetched via authenticated API asset URL
        val manifestJson = """
            {
              "latestVersionName": "6.2.0",
              "latestVersionCode": 12,
              "minSupportedVersionCode": 1,
              "apkUrl": "https://github.com/sakshamvish4321-png/SakshamAssistant/releases/download/v6.2.0/Cailin-debug.apk",
              "sha256": "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
              "sizeBytes": 170000000
            }
        """.trimIndent()
        val parsedFromManifest = UpdateChecker.parseGitHubReleaseJson(
            body = fakeReleaseJson,
            apiUrl = apiUrl,
            preferApiAssets = true,
            fetchAssetText = { url, isApi ->
                assertTrue(isApi)
                assertTrue(url.endsWith("/assets/102"))
                manifestJson
            }
        )
        assertNotNull(parsedFromManifest)
        assertEquals("6.2.0", parsedFromManifest?.latestVersionName)
        assertEquals(12L, parsedFromManifest?.latestVersionCode)
        assertEquals(
            "https://api.github.com/repos/sakshamvish4321-png/SakshamAssistant/releases/assets/101",
            parsedFromManifest?.apkAssetApiUrl
        )

        // Case 2: Fallback when update-manifest.json missing — uses GitHub asset.digest sha256!
        val parsedFallback = UpdateChecker.parseGitHubReleaseJson(
            body = fakeReleaseJson,
            apiUrl = apiUrl,
            preferApiAssets = false,
            fetchAssetText = { _, _ -> null }
        )
        assertNotNull(parsedFallback)
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", parsedFallback?.sha256)
        assertTrue((parsedFallback?.latestVersionCode ?: 0L) >= 60200L)
    }

    @Test
    fun pixelWaterGlassThemesResolveCorrectlyInDarkAndLight() {
        val darkGlass = resolveCailinPalette(darkTheme = true, preset = ThemePreset.PIXEL_WATER_GLASS)
        assertTrue(darkGlass.isDark)
        assertTrue(darkGlass.isLiquidGlass)

        val lightGlass = resolveCailinPalette(darkTheme = false, preset = ThemePreset.PAPER)
        assertFalse(lightGlass.isDark)
        assertTrue(lightGlass.isLiquidGlass)
    }
}
