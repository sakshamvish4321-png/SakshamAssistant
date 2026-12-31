package com.cailin.assistant

import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.DataMigrationManager
import com.cailin.assistant.data.WakeWordConfig
import com.cailin.assistant.update.ApkSecurityVerifier
import com.cailin.assistant.update.VersionManager
import com.cailin.assistant.wake.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CailinV65FeaturesTest {

    @Test
    fun defaultWakeConfigOnlyEnablesHeyCailin() {
        assertEquals(listOf("hey cailin"), CailinConstants.WAKE_PHRASES)
        val cfg = WakeWordConfig()
        val enabled = cfg.entries.filter { it.enabled }.map { it.phrase }
        assertEquals(listOf("hey cailin"), enabled)
        assertTrue(cfg.entries.any { it.phrase == "ok cailin" && !it.enabled })
        assertTrue(cfg.entries.any { it.phrase == "hi cailin" && !it.enabled })
        assertTrue(cfg.entries.any { it.phrase == "hello cailin" && !it.enabled })
    }

    @Test
    fun strictHeyCailinMatcherRejectsOtherPrefixesAndFalsePositives() {
        val onlyHeyCailin = listOf("hey cailin")

        // Must match genuine "Hey Cailin" / "Hey Cailon" + phonetic Vosk variants
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey cailin", onlyHeyCailin)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey cailon", onlyHeyCailin)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey caitlin", onlyHeyCailin)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey kay lin", onlyHeyCailin)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hey kellen", onlyHeyCailin)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("hay cailin", onlyHeyCailin)?.second)
        assertEquals("hey cailin", WakePhraseMatcher.findMatch("a caitlin", onlyHeyCailin)?.second)

        val trailing = WakePhraseMatcher.findMatchWithTrailing("hey cailin open settings", onlyHeyCailin)
        assertNotNull(trailing)
        assertEquals("hey cailin", trailing?.normalizedPhrase)
        assertEquals("open settings", trailing?.trailingCommand)

        // Must NOT wake on other prefixes or standalone Cailin when only "hey cailin" is enabled
        assertNull(WakePhraseMatcher.findMatch("ok cailin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("okay caitlin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("hi cailin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("hello cailin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("suno cailin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("cailin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("caitlin", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("hey gemini", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("ok gemini", onlyHeyCailin))

        // Must NOT false-trigger on everyday English speech
        assertNull(WakePhraseMatcher.findMatch("the feeling is good", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("look at the ceiling", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("a clean room", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("he is calling you", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("he calling", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("hey feeling better", onlyHeyCailin))
        assertNull(WakePhraseMatcher.findMatch("hey cabin crew", onlyHeyCailin))
    }

    @Test
    fun schemaV7MigrationAndV650UpgradeVerificationWork() {
        assertEquals(7, DataMigrationManager.CURRENT_SCHEMA_VERSION)
        assertEquals(listOf(7), DataMigrationManager.planMigrationSteps(6))
        assertTrue(VersionManager.compareSemanticVersions("6.5.0", "6.4.0") > 0)

        val cert = "d8b1994736afc70f3af204638dcf51bf7fe211b32afdea43c18f211a72b3bd1e"
        val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        val verified = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = sha,
            expectedSha256 = sha,
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 15L,
            installedVersionCode = 14L,
            candidateCerts = listOf(cert),
            installedCerts = listOf(cert),
            manifestPinnedCert = cert
        )
        assertTrue(verified.ok)
        assertTrue(verified.sha256Matched)
        assertTrue(verified.signatureMatched)

        val wrongSig = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = sha,
            expectedSha256 = sha,
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 15L,
            installedVersionCode = 14L,
            candidateCerts = listOf("deadbeef"),
            installedCerts = listOf(cert),
            manifestPinnedCert = cert
        )
        assertFalse(wrongSig.ok)
        assertFalse(wrongSig.signatureMatched)
    }
}
