package com.cailin.assistant

import com.cailin.assistant.data.DataMigrationManager
import com.cailin.assistant.update.ApkSecurityVerifier
import com.cailin.assistant.update.UpdateChecker
import com.cailin.assistant.update.UpdateManifest
import com.cailin.assistant.update.UpdateSettings
import com.cailin.assistant.update.UpdateSourceType
import com.cailin.assistant.update.VersionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OtaUpdateSystemTest {

    @Test
    fun versionUpgradeChecksWorkFor10To11To12() {
        val manifest11 = UpdateManifest(
            latestVersionName = "1.1",
            latestVersionCode = 2L,
            minSupportedVersionCode = 1L,
            apkUrl = "https://example.com/cailin-1.1.apk",
            sha256 = "abc123"
        )
        assertTrue(VersionManager.isUpdateAvailable(1L, manifest11))
        assertFalse(VersionManager.isUpdateAvailable(2L, manifest11))

        val manifest12 = manifest11.copy(
            latestVersionName = "1.2",
            latestVersionCode = 3L,
            minSupportedVersionCode = 2L,
            mandatory = true
        )
        assertTrue(VersionManager.isUpdateAvailable(2L, manifest12))
        assertTrue(VersionManager.isBelowMinimumSupported(1L, manifest12))
        assertFalse(VersionManager.isBelowMinimumSupported(2L, manifest12))
        assertTrue(VersionManager.compareSemanticVersions("1.2.0", "1.1.0") > 0)
    }

    @Test
    fun securityVerifierRejectsBadChecksumWrongPackageDowngradeAndWrongSignature() {
        val validSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val certA = "aa11bb22cc33dd44"
        val certB = "ff99ee88dd77cc66"

        val valid = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = validSha,
            expectedSha256 = validSha.uppercase(),
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 8L,
            installedVersionCode = 7L,
            candidateCerts = listOf(certA),
            installedCerts = listOf(certA),
            manifestPinnedCert = certA
        )
        assertTrue(valid.ok)

        val badSha = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = validSha,
            expectedSha256 = "deadbeef",
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 8L,
            installedVersionCode = 7L,
            candidateCerts = listOf(certA),
            installedCerts = listOf(certA)
        )
        assertFalse(badSha.ok)
        assertFalse(badSha.sha256Matched)

        val badSig = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = validSha,
            expectedSha256 = validSha,
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 8L,
            installedVersionCode = 7L,
            candidateCerts = listOf(certB),
            installedCerts = listOf(certA)
        )
        assertFalse(badSig.ok)
        assertFalse(badSig.signatureMatched)

        val downgrade = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = validSha,
            expectedSha256 = validSha,
            candidatePackageName = "com.cailin.assistant",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 6L,
            installedVersionCode = 7L,
            candidateCerts = listOf(certA),
            installedCerts = listOf(certA)
        )
        assertFalse(downgrade.ok)
        assertFalse(downgrade.versionUpgradeValid)

        val wrongPkg = ApkSecurityVerifier.verifyMetadata(
            computedSha256 = validSha,
            expectedSha256 = validSha,
            candidatePackageName = "com.evil.clone",
            installedPackageName = "com.cailin.assistant",
            candidateVersionCode = 8L,
            installedVersionCode = 7L,
            candidateCerts = listOf(certA),
            installedCerts = listOf(certA)
        )
        assertFalse(wrongPkg.ok)
        assertFalse(wrongPkg.packageNameMatched)
    }

    @Test
    fun updateCheckerEnforcesHttpsAndParsesManifestJson() {
        assertTrue(UpdateChecker.isHttpsUrl("https://api.github.com/repos/a/b/releases/latest"))
        assertFalse(UpdateChecker.isHttpsUrl("http://insecure.example.com/app.apk"))

        val json = """
            {
              "latestVersionName": "5.0.0",
              "latestVersionCode": 7,
              "minSupportedVersionCode": 4,
              "apkUrl": "https://example.com/Cailin-debug.apk",
              "sha256": "abc123def456",
              "sizeBytes": 12345678,
              "releaseDate": "2026-12-27",
              "mandatory": false,
              "newFeatures": ["Call Assistant", "OTA Updates"],
              "bugFixes": ["Fixed audio focus"]
            }
        """.trimIndent()
        val parsed = UpdateChecker.parseManifestJson(json, "https://example.com/manifest.json")
        assertNotNull(parsed)
        assertEquals("5.0.0", parsed?.latestVersionName)
        assertEquals(7L, parsed?.latestVersionCode)
        assertEquals(2, parsed?.newFeatures?.size)
        assertEquals(1, parsed?.bugFixes?.size)

        val httpOutcome = UpdateChecker.checkForUpdate(
            installedVersionCode = 6L,
            settings = UpdateSettings(
                sourceType = UpdateSourceType.CUSTOM_HTTPS_MANIFEST,
                customManifestUrl = "http://not-https.example.com/manifest.json"
            ),
            forceManual = true
        )
        assertFalse(httpOutcome.ok)
    }

    @Test
    fun migrationPlannerAndSha256ComputationWork() {
        assertEquals(listOf(4, 5), DataMigrationManager.planMigrationSteps(3, 5))
        assertTrue(DataMigrationManager.planMigrationSteps(5, 5).isEmpty())

        val tmp = File.createTempFile("cailin_sha_test", ".bin")
        try {
            tmp.writeText("cailin-ota-test-payload")
            val digest = ApkSecurityVerifier.computeFileSha256(tmp)
            assertEquals(64, digest.length)
        } finally {
            tmp.delete()
        }
    }
}
