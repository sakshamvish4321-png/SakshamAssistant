package com.cailin.assistant.update

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Verifies every downloaded APK before installation:
 * 1) File integrity via SHA-256 checksum
 * 2) Package ID matches com.cailin.assistant
 * 3) versionCode is strictly newer than installed versionCode
 * 4) Signing certificate matches the currently installed APK (and optional manifest pinned cert)
 */
object ApkSecurityVerifier {

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Pure logic helper used both at runtime and in JVM tests to verify digests and signing certs.
     */
    fun verifyMetadata(
        computedSha256: String,
        expectedSha256: String,
        candidatePackageName: String,
        installedPackageName: String,
        candidateVersionCode: Long,
        installedVersionCode: Long,
        candidateCerts: List<String>,
        installedCerts: List<String>,
        manifestPinnedCert: String = ""
    ): ApkVerificationResult {
        val cleanExpectedSha = expectedSha256.trim().lowercase()
        if (cleanExpectedSha.isEmpty()) {
            return ApkVerificationResult(
                ok = false,
                sha256Computed = computedSha256,
                errorReason = "Manifest missing required SHA-256 checksum; refusing unverified APK."
            )
        }
        val shaOk = computedSha256.equals(cleanExpectedSha, ignoreCase = true)
        if (!shaOk) {
            return ApkVerificationResult(
                ok = false,
                sha256Computed = computedSha256,
                sha256Matched = false,
                errorReason = "SHA-256 checksum mismatch."
            )
        }

        val pkgOk = candidatePackageName == installedPackageName
        if (!pkgOk) {
            return ApkVerificationResult(
                ok = false,
                sha256Computed = computedSha256,
                sha256Matched = true,
                packageNameMatched = false,
                errorReason = "Package ID mismatch ($candidatePackageName != $installedPackageName)."
            )
        }

        val verOk = VersionManager.isUpgradeVersionValid(installedVersionCode, candidateVersionCode)
        if (!verOk) {
            return ApkVerificationResult(
                ok = false,
                sha256Computed = computedSha256,
                sha256Matched = true,
                packageNameMatched = true,
                versionUpgradeValid = false,
                errorReason = "APK version ($candidateVersionCode) is not newer than installed ($installedVersionCode)."
            )
        }

        val normCandidateCerts = candidateCerts.map { it.lowercase().replace(":", "") }.toSet()
        val normInstalledCerts = installedCerts.map { it.lowercase().replace(":", "") }.toSet()
        val matchesInstalled = normCandidateCerts.isNotEmpty() &&
            normInstalledCerts.isNotEmpty() &&
            normCandidateCerts.any { it in normInstalledCerts }

        val cleanPinned = manifestPinnedCert.trim().lowercase().replace(":", "")
        val matchesPinned = cleanPinned.isEmpty() || cleanPinned in normCandidateCerts
        val sigOk = matchesInstalled && matchesPinned
        if (!sigOk) {
            return ApkVerificationResult(
                ok = false,
                sha256Computed = computedSha256,
                sha256Matched = true,
                packageNameMatched = true,
                versionUpgradeValid = true,
                signatureMatched = false,
                errorReason = "APK signing certificate does not match the installed Cailin signature."
            )
        }

        return ApkVerificationResult(
            ok = true,
            sha256Computed = computedSha256,
            sha256Matched = true,
            packageNameMatched = true,
            versionUpgradeValid = true,
            signatureMatched = true
        )
    }

    fun verifyApkFile(context: Context, apkFile: File, manifest: UpdateManifest): ApkVerificationResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return ApkVerificationResult(ok = false, errorReason = "Downloaded APK file is missing or empty.")
        }
        val computedSha = runCatching { computeFileSha256(apkFile) }.getOrElse {
            return ApkVerificationResult(ok = false, errorReason = "Failed to hash APK: ${it.message}")
        }
        val pm = context.packageManager
        val archiveInfo = VersionManager.getArchivePackageInfoWithSignatures(pm, apkFile.absolutePath)
            ?: return ApkVerificationResult(
                ok = false,
                sha256Computed = computedSha,
                errorReason = "Downloaded file is not a valid Android APK."
            )

        val installed = VersionManager.getInstalledInfo(context)
        val candidateCerts = VersionManager.extractSigningCertSha256(archiveInfo)
        val candidateVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)

        return verifyMetadata(
            computedSha256 = computedSha,
            expectedSha256 = manifest.sha256,
            candidatePackageName = archiveInfo.packageName.orEmpty(),
            installedPackageName = installed.applicationId,
            candidateVersionCode = candidateVersionCode,
            installedVersionCode = installed.versionCode,
            candidateCerts = candidateCerts,
            installedCerts = installed.signingCertSha256,
            manifestPinnedCert = manifest.expectedCertSha256
        )
    }
}
