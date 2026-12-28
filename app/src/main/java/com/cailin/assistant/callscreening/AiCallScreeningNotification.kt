package com.cailin.assistant.callscreening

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
import com.cailin.assistant.R
import com.cailin.assistant.call.CallScreenActivity
import com.cailin.assistant.service.CailinController

/**
 * High-priority Caller Card Notification shown during live AI Call Screening
 * and after summary completion, with quick-reply & takeover actions.
 */
object AiCallScreeningNotification {

    const val CHANNEL_ID = "cailin_ai_call_screening"
    const val NOTIF_ID = 2055
    const val ACTION_TAKEOVER = "com.cailin.assistant.ACTION_SCREENING_TAKEOVER"
    const val ACTION_QUICK_REPLY_BUSY = "com.cailin.assistant.ACTION_SCREENING_QUICK_BUSY"
    const val ACTION_END_BOT = "com.cailin.assistant.ACTION_SCREENING_END_BOT"

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "AI Call Screening",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Live caller card, transcript summary, and takeover actions"
        }
        nm.createNotificationChannel(ch)
    }

    fun showLiveCallerCard(context: Context, state: LiveScreeningSessionState) {
        if (!canPost(context)) return
        ensureChannel(context)

        val openIntent = PendingIntent.getActivity(
            context,
            601,
            Intent(context, CallScreenActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(CallScreenActivity.EXTRA_OPEN_AI_SCREENING, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val takeoverIntent = PendingIntent.getBroadcast(
            context,
            602,
            Intent(context, ScreeningNotificationActionReceiver::class.java).apply {
                action = ACTION_TAKEOVER
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val quickBusyIntent = PendingIntent.getBroadcast(
            context,
            603,
            Intent(context, ScreeningNotificationActionReceiver::class.java).apply {
                action = ACTION_QUICK_REPLY_BUSY
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = buildString {
            append("AI Screening: ")
            append(state.callerLabel.ifBlank { state.callerNumber.ifBlank { "Unknown" } })
            if (state.tag != CallTag.UNKNOWN) append(" [${state.tag.label}]")
        }
        val lastLine = state.transcript.lastOrNull()?.text.orEmpty()
        val body = state.detectedReason.ifBlank { lastLine.ifBlank { "Cailin AI is asking caller's name & reason..." } }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(state.isLive)
            .setAutoCancel(!state.isLive)
            .setContentIntent(openIntent)

        if (state.isLive) {
            builder.addAction(0, "Takeover", takeoverIntent)
            builder.addAction(0, "Busy Reply", quickBusyIntent)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, builder.build()) }
    }

    fun showSummaryCard(context: Context, record: ScreenedCallRecord) {
        if (!canPost(context)) return
        ensureChannel(context)

        val openIntent = PendingIntent.getActivity(
            context,
            604,
            Intent(context, CallScreenActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(CallScreenActivity.EXTRA_OPEN_AI_SCREENING, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "${record.bestTitle()} · [${record.tag.label}]"
        val summary = record.reasonSummary.ifBlank { "Call screened (${record.durationSec}s)" }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, notif) }
    }

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}

class ScreeningNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val controller = CailinController.get(context)
        when (intent?.action) {
            AiCallScreeningNotification.ACTION_TAKEOVER -> controller.requestScreeningTakeover()
            AiCallScreeningNotification.ACTION_QUICK_REPLY_BUSY ->
                controller.sendScreeningQuickReply("Abhi busy hoon, please message bhej do")
            AiCallScreeningNotification.ACTION_END_BOT -> controller.endAiScreeningCall()
        }
    }
}
