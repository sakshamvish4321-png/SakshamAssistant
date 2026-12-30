package com.cailin.assistant.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileInputStream

data class InstallSessionStatus(
    val state: String = "idle",
    val message: String = "",
    val requiresUnknownAppsPermission: Boolean = false
)

/**
 * Installs a verified APK in-place over the existing Cailin installation using Android's
 * official PackageInstaller Session API (preserving all user data, settings, chat history,
 * encrypted memories, and wake word configs).
 */
object InPlaceApkInstaller {

    private val _installStatus = MutableStateFlow(InstallSessionStatus())
    val installStatus: StateFlow<InstallSessionStatus> = _installStatus.asStateFlow()

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Re-verifies the APK and commits an official PackageInstaller session.
     * Never uninstalls the existing app; Android performs an in-place upgrade after user confirmation.
     */
    fun installVerifiedApk(context: Context, apkFile: File, manifest: UpdateManifest): Boolean {
        if (!canRequestPackageInstalls(context)) {
            _installStatus.value = InstallSessionStatus(
                state = "permission_needed",
                message = "Allow 'Install unknown apps' for Cailin to perform in-place updates.",
                requiresUnknownAppsPermission = true
            )
            return false
        }

        val verification = ApkSecurityVerifier.verifyApkFile(context, apkFile, manifest)
        if (!verification.ok) {
            _installStatus.value = InstallSessionStatus(
                state = "failed",
                message = verification.errorReason
            )
            return false
        }

        return runCatching {
            val packageInstaller = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }

            val sessionId = packageInstaller.createSession(params)
            packageInstaller.openSession(sessionId).use { session ->
                session.openWrite("cailin_update.apk", 0, apkFile.length()).use { out ->
                    FileInputStream(apkFile).use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                        }
                    }
                    session.fsync(out)
                }

                val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                    action = InstallResultReceiver.ACTION_INSTALL_RESULT
                    putExtra(InstallResultReceiver.EXTRA_VERSION_NAME, manifest.latestVersionName)
                    putExtra(InstallResultReceiver.EXTRA_VERSION_CODE, manifest.latestVersionCode)
                }
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val sender = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags).intentSender
                _installStatus.value = InstallSessionStatus(
                    state = "awaiting_user_confirmation",
                    message = "Opening Android installer confirmation..."
                )
                session.commit(sender)
            }
            DiagnosticLogger.log("OTA", "PackageInstaller session committed")
            true
        }.getOrElse { err ->
            DiagnosticLogger.log("OTA", "PackageInstaller error: ${err.message}")
            _installStatus.value = InstallSessionStatus(
                state = "failed",
                message = "Could not start installer: ${err.message}"
            )
            false
        }
    }

    internal fun onInstallResult(status: Int, message: String, confirmIntent: Intent?, context: Context) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }.onFailure {
                        _installStatus.value = InstallSessionStatus(
                            state = "failed",
                            message = "Could not show Android install confirmation dialog."
                        )
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                runCatching {
                    val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "cailin_updates")
                    dir.listFiles()?.forEach { it.delete() }
                }
                _installStatus.value = InstallSessionStatus(
                    state = "success",
                    message = "Update installed successfully."
                )
                DiagnosticLogger.log("OTA", "In-place install succeeded")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _installStatus.value = InstallSessionStatus(
                    state = "cancelled",
                    message = "Installation was cancelled by the user."
                )
                DiagnosticLogger.log("OTA", "Install cancelled by user")
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                _installStatus.value = InstallSessionStatus(
                    state = "failed",
                    message = "Signature or package conflict — ensure APK uses the same signing key."
                )
                DiagnosticLogger.log("OTA", "Install signature conflict: $message")
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                _installStatus.value = InstallSessionStatus(
                    state = "failed",
                    message = "Insufficient storage to finish installation."
                )
            }
            else -> {
                _installStatus.value = InstallSessionStatus(
                    state = "failed",
                    message = message.ifBlank { "Package installation failed (code $status)." }
                )
                DiagnosticLogger.log("OTA", "Install failed ($status): $message")
            }
        }
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_INSTALL_RESULT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        InPlaceApkInstaller.onInstallResult(status, message, confirmIntent, context)
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "com.cailin.assistant.ACTION_OTA_INSTALL_RESULT"
        const val EXTRA_VERSION_NAME = "extra_version_name"
        const val EXTRA_VERSION_CODE = "extra_version_code"
    }
}
