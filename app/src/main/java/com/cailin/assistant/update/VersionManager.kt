package com.cailin.assistant.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.security.MessageDigest

/**
 * Reads installed package identity, versionCode/versionName, and signing certificates
 * and validates upgrade eligibility against an UpdateManifest.
 */
object VersionManager {

    fun getInstalledInfo(context: Context): InstalledVersionInfo {
        val pm = context.packageManager
        val pkgName = context.packageName
        val info = getPackageInfoWithSignatures(pm, pkgName)
        val versionName = info?.versionName.orEmpty().ifBlank { "unknown" }
        val versionCode = info?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
        val certs = extractSigningCertSha256(info)
        return InstalledVersionInfo(
            applicationId = pkgName,
            versionName = versionName,
            versionCode = versionCode,
            signingCertSha256 = certs
        )
    }

    fun isUpdateAvailable(installedVersionCode: Long, manifest: UpdateManifest): Boolean =
        manifest.latestVersionCode > installedVersionCode

    fun isBelowMinimumSupported(installedVersionCode: Long, manifest: UpdateManifest): Boolean =
        manifest.minSupportedVersionCode > 1L && installedVersionCode < manifest.minSupportedVersionCode

    fun isUpgradeVersionValid(installedVersionCode: Long, candidateVersionCode: Long): Boolean =
        candidateVersionCode > installedVersionCode

    fun compareSemanticVersions(a: String, b: String): Int {
        val partsA = a.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val partsB = b.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val len = maxOf(partsA.size, partsB.size)
        for (i in 0 until len) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    @Suppress("DEPRECATION")
    fun getPackageInfoWithSignatures(pm: PackageManager, packageName: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    fun getArchivePackageInfoWithSignatures(pm: PackageManager, apkPath: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    fun extractSigningCertSha256(pkgInfo: PackageInfo?): List<String> {
        if (pkgInfo == null) return emptyList()
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory?.takeIf { it.isNotEmpty() }
                        ?: signingInfo.apkContentsSigners
                }
            } else {
                null
            }
        } else {
            pkgInfo.signatures
        } ?: return emptyList()

        val md = MessageDigest.getInstance("SHA-256")
        return signatures.mapNotNull { sig ->
            runCatching {
                val digest = md.digest(sig.toByteArray())
                digest.joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }.distinct()
    }
}
