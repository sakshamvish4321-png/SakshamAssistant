package com.cailin.assistant

import com.cailin.assistant.update.ApkSecurityVerifier
import com.cailin.assistant.update.VersionManager
import com.cailin.assistant.wake.WakePhraseMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CailinV66FeaturesTest {

    @Test
    fun voskInGraphNeighborsMatchOnlyWithHeyPrefix() {
        val onlyHeyCailin = listOf("hey cailin")

        val validVoskOutputs = listOf(
            "hey kellan",
            "hey callan",
            "hey callen",
            "hey kalan",
            "hey keeling",
            "hey kayleigh",
            "hey caylee",
            "hey galen",
            "hey allen",
            "hey helen",
            "hey ellen",
            "hey kael in",
            "hey cail in",
            "hey cal in"
        )
        for (heard in validVoskOutputs) {
            assertEquals(
                "Expected '$heard' to wake Cailin",
                "hey cailin",
                WakePhraseMatcher.findMatch(heard, onlyHeyCailin)?.second
            )
        }

        // Negative checks must remain strictly rejected
        val rejectedOutputs = listOf(
            "ok kellan",
            "hi allen",
            "hello helen",
            "the feeling",
            "the ceiling",
            "a clean",
            "he calling",
            "hey feeling",
            "hey cabin",
            "allen"
        )
        for (heard in rejectedOutputs) {
            assertNull("Expected '$heard' NOT to wake Cailin", WakePhraseMatcher.findMatch(heard, onlyHeyCailin))
        }
    }

    @Test
    fun v660VersionUpgradeAndCertVerificationPass() {
        assertTrue(VersionManager.compareSemanticVersions("6.6.0", "6.5.0") > 0)
        val cert = "d8b1994736afc70f3af204638dcf51bf7fe211b32afdea43c18f211a72b3bd1e"
        val sha = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
        val res = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = sha,
            expectedSha256 = sha,
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 16L,
            installedVersionCode = 15L,
            candidateCerts = listOf(cert),
            installedCerts = listOf(cert),
            manifestPinnedCert = cert
        )
        assertTrue(res.ok)
        assertTrue(res.sha256Matched)
        assertTrue(res.signatureMatched)
    }
}
