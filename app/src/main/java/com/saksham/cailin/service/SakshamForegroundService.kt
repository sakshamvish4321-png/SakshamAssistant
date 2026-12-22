package com.saksham.cailin.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.saksham.cailin.MainActivity
import com.saksham.cailin.R
import com.saksham.cailin.data.SakshamConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground microphone service holding a PARTIAL_WAKE_LOCK so offline wake word
 * stays active with the screen off. Shows a Stop action while phone tasks run.
 */
class SakshamForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var observerJob: Job? = null
    private lateinit var controller: SakshamController

    override fun onCreate() {
        super.onCreate()
        controller = SakshamController.get(this)
        createChannel()
        acquireWakeLock()

        val initialNotification = buildNotification(taskActive = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SakshamConstants.NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(SakshamConstants.NOTIFICATION_ID, initialNotification)
        }

        observerJob = scope.launch {
            controller.taskActive.collect { active ->
                updateNotification(active)
            }
        }
        controller.ensureWakeWordState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            SakshamConstants.ACTION_STOP -> controller.stopActiveSessionAndTasks()
            SakshamConstants.ACTION_START_SESSION -> controller.startLiveSession()
            else -> controller.ensureWakeWordState()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        observerJob?.cancel()
        controller.shutdownWakeWord()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            SakshamConstants.NOTIFICATION_CHANNEL_ID,
            getString(R.string.notification_title),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(taskActive: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, SakshamConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(
                if (taskActive) {
                    getString(R.string.notification_working)
                } else {
                    getString(R.string.notification_listening)
                }
            )
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)

        if (taskActive) {
            val stopIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, SakshamForegroundService::class.java).apply {
                    action = SakshamConstants.ACTION_STOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notification_stop), stopIntent)
        }

        return builder.build()
    }

    private fun updateNotification(taskActive: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(SakshamConstants.NOTIFICATION_ID, buildNotification(taskActive))
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock?.isHeld == true) return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Cailin::WakeWordLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, SakshamForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SakshamForegroundService::class.java))
        }
    }
}
