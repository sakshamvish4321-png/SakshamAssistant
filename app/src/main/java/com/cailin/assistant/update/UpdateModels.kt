package com.cailin.assistant.update

import java.util.UUID

enum class UpdateSourceType(val label: String) {
    GITHUB_RELEASES("github releases"),
    CUSTOM_HTTPS_MANIFEST("custom https server")
}

data class UpdateManifest(
    val latestVersionName: String,
    val latestVersionCode: Long,
    val minSupportedVersionCode: Long = 1L,
    val apkUrl: String,
    val sha256: String,
    val expectedCertSha256: String = "",
    val sizeBytes: Long = 0L,
    val releaseNotes: String = "",
    val newFeatures: List<String> = emptyList(),
    val bugFixes: List<String> = emptyList(),
    val releaseDate: String = "",
    val mandatory: Boolean = false,
    val sourceUrl: String = "",
    val apkAssetApiUrl: String = ""
) {
    fun formattedSize(): String {
        if (sizeBytes <= 0L) return "unknown"
        val mb = sizeBytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) "%.1f MB".format(mb) else "${(sizeBytes / 1024L).coerceAtLeast(1L)} KB"
    }
}

data class InstalledVersionInfo(
    val applicationId: String,
    val versionName: String,
    val versionCode: Long,
    val signingCertSha256: List<String>
)

data class UpdateSettings(
    val autoCheckEnabled: Boolean = true,
    val wifiOnlyDownload: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val sourceType: UpdateSourceType = UpdateSourceType.GITHUB_RELEASES,
    val customManifestUrl: String = "",
    val githubRepo: String = "sakshamvish4321-png/SakshamAssistant",
    val hasGithubToken: Boolean = false,
    val checkIntervalHours: Int = 12,
    val lastCheckedAtMs: Long = 0L,
    val remindLaterUntilMs: Long = 0L
)

enum class UpdateTransferStatus(val label: String) {
    IDLE("idle"),
    CHECKING("checking"),
    UP_TO_DATE("up to date"),
    UPDATE_AVAILABLE("update available"),
    DOWNLOADING("downloading"),
    PAUSED("paused"),
    VERIFYING("verifying checksum & signature"),
    READY_TO_INSTALL("verified & ready"),
    INSTALLING("installing"),
    FAILED("failed")
}

data class UpdateDownloadState(
    val status: UpdateTransferStatus = UpdateTransferStatus.IDLE,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedFilePath: String = "",
    val message: String = "",
    val error: String = ""
)

data class ApkVerificationResult(
    val ok: Boolean,
    val sha256Computed: String = "",
    val sha256Matched: Boolean = false,
    val packageNameMatched: Boolean = false,
    val versionUpgradeValid: Boolean = false,
    val signatureMatched: Boolean = false,
    val errorReason: String = ""
)

data class UpdateHistoryEntry(
    val id: String = UUID.randomUUID().toString().take(8),
    val versionCode: Long,
    val versionName: String,
    val status: String,
    val details: String,
    val timestampMs: Long = System.currentTimeMillis()
)
