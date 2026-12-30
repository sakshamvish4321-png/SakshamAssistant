package com.cailin.assistant.update

import android.content.Context
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.EncryptedVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates Cailin's OTA Update lifecycle:
 * version detection, update checks (public/private GitHub or custom HTTPS),
 * secure resumable downloads, SHA-256 & certificate verification,
 * and in-place PackageInstaller execution.
 */
class OtaUpdateCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    vault: EncryptedVault,
    private val fallbackGithubTokenProvider: () -> String = { "" }
) {
    private val appContext = context.applicationContext
    val store = UpdateStore(appContext, vault)
    val downloadManager = ApkDownloadManager(appContext, scope)

    private val checkingInFlight = AtomicBoolean(false)

    private val _installedInfo = MutableStateFlow(VersionManager.getInstalledInfo(appContext))
    val installedInfo: StateFlow<InstalledVersionInfo> = _installedInfo.asStateFlow()

    private val _updateAvailable = MutableStateFlow(false)
    val updateAvailable: StateFlow<Boolean> = _updateAvailable.asStateFlow()

    private val _mandatoryUpdate = MutableStateFlow(false)
    val mandatoryUpdate: StateFlow<Boolean> = _mandatoryUpdate.asStateFlow()

    private val _lastCheckError = MutableStateFlow("")
    val lastCheckError: StateFlow<String> = _lastCheckError.asStateFlow()

    init {
        val cached = store.latestManifest.value
        if (cached != null) {
            val installedCode = _installedInfo.value.versionCode
            val avail = VersionManager.isUpdateAvailable(installedCode, cached)
            _updateAvailable.value = avail
            _mandatoryUpdate.value = cached.mandatory ||
                VersionManager.isBelowMinimumSupported(installedCode, cached)
            if (avail) {
                scope.launch(Dispatchers.IO) {
                    downloadManager.inspectCachedApk(cached)
                }
            } else {
                // Clean up stale downloaded APKs after an upgrade
                scope.launch(Dispatchers.IO) {
                    downloadManager.cleanupCache()
                }
            }
        }
        if (store.currentSettings().autoCheckEnabled) {
            UpdateCheckWorker.schedulePeriodic(appContext, store.currentSettings().checkIntervalHours)
        }
    }

    fun refreshInstalledInfo() {
        val installed = VersionManager.getInstalledInfo(appContext)
        _installedInfo.value = installed
        val cached = store.latestManifest.value
        if (cached != null) {
            _updateAvailable.value = VersionManager.isUpdateAvailable(installed.versionCode, cached)
            _mandatoryUpdate.value = cached.mandatory ||
                VersionManager.isBelowMinimumSupported(installed.versionCode, cached)
        }
    }

    private fun resolveGithubToken(): String =
        store.getGithubToken().ifBlank { fallbackGithubTokenProvider().trim() }

    fun checkOnLaunchIfDue() {
        val settings = store.currentSettings()
        if (!UpdateChecker.shouldRunAutoCheck(settings)) return
        checkForUpdates(manual = false)
    }

    fun checkForUpdates(manual: Boolean) {
        if (!checkingInFlight.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                val settings = store.currentSettings()
                val installed = VersionManager.getInstalledInfo(appContext)
                _installedInfo.value = installed
                _lastCheckError.value = ""
                if (manual) {
                    downloadManager.updateTransferStatus(
                        UpdateTransferStatus.CHECKING,
                        message = "Checking for updates..."
                    )
                }

                val outcome = UpdateChecker.checkForUpdate(
                    installedVersionCode = installed.versionCode,
                    settings = settings,
                    forceManual = manual,
                    githubToken = resolveGithubToken()
                )

                if (!outcome.ok) {
                    _lastCheckError.value = outcome.error
                    if (manual) {
                        downloadManager.updateTransferStatus(
                            UpdateTransferStatus.FAILED,
                            error = outcome.error
                        )
                    }
                    DiagnosticLogger.log("OTA", "Check failed: ${outcome.error}")
                    return@launch
                }

                if (outcome.skippedReason.isNotEmpty()) {
                    return@launch
                }

                store.recordCheckTimestamp()
                val previousSha = store.latestManifest.value?.sha256.orEmpty()
                val manifest = outcome.manifest
                if (manifest != null && previousSha.isNotBlank() &&
                    !previousSha.equals(manifest.sha256, ignoreCase = true)
                ) {
                    downloadManager.cleanupCache()
                }
                store.saveManifest(manifest)
                _updateAvailable.value = outcome.updateAvailable
                _mandatoryUpdate.value = outcome.mandatory

                if (outcome.updateAvailable && manifest != null) {
                    if (!downloadManager.inspectCachedApk(manifest)) {
                        downloadManager.updateTransferStatus(
                            UpdateTransferStatus.UPDATE_AVAILABLE,
                            message = "v${manifest.latestVersionName} available"
                        )
                    }
                    if (settings.notificationsEnabled &&
                        System.currentTimeMillis() >= settings.remindLaterUntilMs
                    ) {
                        UpdateCheckWorker.postUpdateNotification(appContext, manifest)
                    }
                    DiagnosticLogger.log("OTA", "Update available: v${manifest.latestVersionName} (${manifest.latestVersionCode})")
                } else {
                    downloadManager.updateTransferStatus(
                        UpdateTransferStatus.UP_TO_DATE,
                        message = "You are on the latest version (v${installed.versionName})"
                    )
                    DiagnosticLogger.log("OTA", "Already up to date (v${installed.versionName})")
                }
            } finally {
                checkingInFlight.set(false)
            }
        }
    }

    fun startOrResumeDownload() {
        val manifest = store.latestManifest.value ?: return
        downloadManager.startOrResume(
            manifest = manifest,
            wifiOnly = store.currentSettings().wifiOnlyDownload,
            githubToken = resolveGithubToken()
        )
    }

    fun pauseDownload() = downloadManager.pauseDownload()

    fun cancelDownload() = downloadManager.cancelAndClearCache()

    fun clearDownloadCache() = downloadManager.cleanupCache()

    fun installDownloadedUpdate(): Boolean {
        val manifest = store.latestManifest.value ?: return false
        val path = downloadManager.state.value.downloadedFilePath
        val file = if (path.isNotBlank()) File(path) else downloadManager.getVerifiedApkFile(manifest)
        if (!file.exists()) {
            downloadManager.updateTransferStatus(
                UpdateTransferStatus.UPDATE_AVAILABLE,
                message = "APK not found; tap download & verify again."
            )
            return false
        }
        return InPlaceApkInstaller.installVerifiedApk(appContext, file, manifest)
    }

    fun remindMeLater() {
        store.remindLater(24)
        _lastCheckError.value = ""
    }

    fun setAutoCheckEnabled(enabled: Boolean) {
        store.setAutoCheckEnabled(enabled)
        if (enabled) {
            UpdateCheckWorker.schedulePeriodic(appContext, store.currentSettings().checkIntervalHours, replacePolicy = true)
        } else {
            UpdateCheckWorker.cancelPeriodic(appContext)
        }
    }

    fun setCheckIntervalHours(hours: Int) {
        store.setCheckIntervalHours(hours)
        if (store.currentSettings().autoCheckEnabled) {
            UpdateCheckWorker.schedulePeriodic(appContext, store.currentSettings().checkIntervalHours, replacePolicy = true)
        }
    }
}
