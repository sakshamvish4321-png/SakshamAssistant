package com.cailin.assistant.call

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import androidx.core.app.NotificationCompat
import com.cailin.assistant.R
import com.cailin.assistant.data.DiagnosticLogger

/**
 * Official Android Telecom InCallService.
 * Only bound by Android when the user explicitly approves Cailin as Default Dialer.
 * Provides real answer/reject/disconnect/hold/mute/speaker control and launches CallScreenActivity.
 */
class CailinInCallService : InCallService() {

    private lateinit var callManager: CallStateManager

    override fun onCreate() {
        super.onCreate()
        callManager = CallStateManager.get(this)
        callManager.onInCallServiceBound(this)
        createCallNotificationChannel()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        callManager.onTelecomCallAdded(call)
        val snap = callManager.callSnapshot.value
        postCallNotification(snap)
        launchCallScreen(snap.phase == CallPhase.INCOMING)
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        callManager.onTelecomCallRemoved(call)
        cancelCallNotification()
    }

    @Deprecated("Deprecated in Java")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        @Suppress("DEPRECATION")
        super.onCallAudioStateChanged(audioState)
        callManager.onInCallAudioStateChanged(audioState)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (::callManager.isInitialized) {
            callManager.onInCallServiceUnbound(this)
        }
        cancelCallNotification()
        return super.onUnbind(intent)
    }

    private fun launchCallScreen(incoming: Boolean) {
        val intent = Intent(this, CallScreenActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            putExtra(CallScreenActivity.EXTRA_IS_INCOMING, incoming)
        }
        runCatching { startActivity(intent) }.onFailure { err ->
            DiagnosticLogger.log("Call", "Direct CallScreen launch deferred to notification: ${err.message}")
        }
    }

    private fun createCallNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CALL_CHANNEL_ID,
                "Cailin Active Calls",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun postCallNotification(snap: ActiveCallSnapshot) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            this,
            501,
            Intent(this, CallScreenActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = snap.bestCallerTitle()
        val status = if (snap.phase == CallPhase.INCOMING) "Incoming call" else "Active call via Cailin"
        val builder = NotificationCompat.Builder(this, CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(status)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent)

        if (snap.phase == CallPhase.INCOMING) {
            builder.setFullScreenIntent(openIntent, true)
        }
        runCatching { nm.notify(CALL_NOTIF_ID, builder.build()) }
    }

    private fun cancelCallNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.cancel(CALL_NOTIF_ID) }
    }

    companion object {
        private const val CALL_CHANNEL_ID = "cailin_call_channel"
        private const val CALL_NOTIF_ID = 2042
    }
}
