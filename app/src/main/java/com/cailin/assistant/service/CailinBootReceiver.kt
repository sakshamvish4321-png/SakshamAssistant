package com.cailin.assistant.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cailin.assistant.MainActivity
import com.cailin.assistant.R
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.DiagnosticLogger

/**
 * Restores Cailin's always-ready wake service after device reboot or app update
 * when Start on Boot + Wake Word are enabled and Android permits foreground start.
 * Falls back gracefully to an activation notification if Android 14+ restricts
 * microphone foreground service launch from BOOT_COMPLETED.
 */
class CailinBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val appContext = context.applicationContext
        val prefs = CailinPreferences(appContext)
        DiagnosticLogger.log("Boot", "Received $action (startOnBoot=${prefs.isStartOnBootEnabled()})")

        if (!shouldAutoStart(
                startOnBoot = prefs.isStartOnBootEnabled(),
                wakeWordEnabled = prefs.isWakeWordEnabled(),
                hasMicPermission = hasPermission(appContext, Manifest.permission.RECORD_AUDIO)
            )
        ) {
            DiagnosticLogger.log("Boot", "Auto-start skipped by user setting or missing mic permission")
            return
        }

        val started = CailinForegroundService.start(appContext)
        if (!started) {
            DiagnosticLogger.log("Boot", "Direct FGS start blocked by Android restriction; posting tap-to-resume notification")
            postTapToActivateNotification(appContext)
        } else {
            DiagnosticLogger.log("Boot", "CailinForegroundService restored after $action")
        }
    }

    private fun hasPermission(context: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    private fun postTapToActivateNotification(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        ) {
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CailinConstants.NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.notification_title),
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            context,
            102,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                action = CailinConstants.ACTION_START_SESSION
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CailinConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Cailin Ready")
            .setContentText("Tap to resume always-ready Hey Cailin listening after reboot")
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        nm.notify(BOOT_NOTIF_ID, notif)
    }

    companion object {
        private const val BOOT_NOTIF_ID = 1009
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )

        fun shouldAutoStart(
            startOnBoot: Boolean,
            wakeWordEnabled: Boolean,
            hasMicPermission: Boolean
        ): Boolean = startOnBoot && wakeWordEnabled && hasMicPermission
    }
}
