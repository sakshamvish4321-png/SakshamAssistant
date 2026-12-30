package com.cailin.assistant.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cailin.assistant.MainActivity
import com.cailin.assistant.R
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.EncryptedVault
import com.cailin.assistant.data.LlmProviderStore
import java.util.concurrent.TimeUnit

/**
 * Periodic background OTA update checker respecting check interval & notification preferences.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val vault = EncryptedVault(applicationContext)
        val store = UpdateStore(applicationContext, vault)
        val settings = store.currentSettings()
        if (!settings.autoCheckEnabled) return Result.success()

        val token = store.getGithubToken().ifBlank {
            LlmProviderStore(vault).getGitHubToken()
        }
        val installed = VersionManager.getInstalledInfo(applicationContext)
        val outcome = UpdateChecker.checkForUpdate(
            installedVersionCode = installed.versionCode,
            settings = settings,
            forceManual = false,
            githubToken = token
        )
        if (!outcome.ok || outcome.skippedReason.isNotEmpty()) {
            return Result.success()
        }

        store.recordCheckTimestamp()
        val manifest = outcome.manifest
        if (outcome.updateAvailable && manifest != null) {
            store.saveManifest(manifest)
            DiagnosticLogger.log("OTA", "Background check found v${manifest.latestVersionName}")
            if (settings.notificationsEnabled &&
                System.currentTimeMillis() >= settings.remindLaterUntilMs
            ) {
                postUpdateNotification(applicationContext, manifest)
            }
        }
        return Result.success()
    }

    companion object {
        const val ACTION_OPEN_UPDATE_CENTER = "com.cailin.assistant.ACTION_OPEN_UPDATE_CENTER"
        private const val WORK_NAME = "cailin_periodic_ota_check"
        private const val CHANNEL_ID = "cailin_ota_updates_channel"
        private const val NOTIF_ID = 3088

        fun schedulePeriodic(
            context: Context,
            intervalHours: Int = 12,
            replacePolicy: Boolean = false
        ) {
            val req = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
                intervalHours.coerceAtLeast(6).toLong(),
                TimeUnit.HOURS
            ).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                if (replacePolicy) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun cancelPeriodic(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
            }
        }

        fun postUpdateNotification(context: Context, manifest: UpdateManifest) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Cailin Updates", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val openIntent = PendingIntent.getActivity(
                context,
                301,
                Intent(context, MainActivity::class.java).apply {
                    action = ACTION_OPEN_UPDATE_CENTER
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Cailin v${manifest.latestVersionName} available")
                .setContentText("Tap to review release notes and install safely in-place.")
                .setAutoCancel(true)
                .setContentIntent(openIntent)
                .build()
            nm.notify(NOTIF_ID, notif)
        }
    }
}
