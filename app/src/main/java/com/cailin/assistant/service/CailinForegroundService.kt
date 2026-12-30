package com.cailin.assistant.service

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.cailin.assistant.MainActivity
import com.cailin.assistant.R
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground microphone service holding a PARTIAL_WAKE_LOCK so offline wake word
 * stays active with the screen off, monitors screen lock/unlock broadcasts, and runs
 * a self-healing wake watchdog so hands-free listening auto-restarts reliably.
 */
class CailinForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var observerJob: Job? = null
    private var watchdogJob: Job? = null
    private var screenReceiverRegistered = false
    private lateinit var controller: CailinController

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_ON ||
                action == Intent.ACTION_SCREEN_OFF ||
                action == Intent.ACTION_USER_PRESENT
            ) {
                controller.ensureWakeWordState()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        controller = CailinController.get(this)
        createChannel()
        acquireWakeLock()

        val initialNotification = buildNotification(taskActive = false)
        val startedFg = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    CailinConstants.NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(CailinConstants.NOTIFICATION_ID, initialNotification)
            }
            true
        }.getOrElse { err ->
            DiagnosticLogger.log("Service", "startForeground failed: ${err.message}")
            false
        }

        if (!startedFg) {
            stopSelf()
            return
        }

        _running.value = true
        DiagnosticLogger.log("Service", "CailinForegroundService started")

        registerScreenReceiver()

        observerJob = scope.launch {
            controller.taskActive.collect { active ->
                updateNotification(active)
            }
        }

        // Self-healing watchdog: keeps wake word alive across OEM audio focus steals & screen transitions.
        watchdogJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(3_000L)
                controller.ensureWakeWordState()
            }
        }

        controller.ensureWakeWordState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            CailinConstants.ACTION_STOP,
            CailinConstants.ACTION_STOP_AI -> controller.stopAiProcessing()
            CailinConstants.ACTION_PAUSE_VOICE -> controller.pauseVoiceListening()
            CailinConstants.ACTION_RESUME_ASSISTANT -> controller.resumeAssistant()
            CailinConstants.ACTION_START_SESSION -> controller.startLiveSession()
            else -> controller.ensureWakeWordState()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _running.value = false
        DiagnosticLogger.log("Service", "CailinForegroundService stopped")
        watchdogJob?.cancel()
        observerJob?.cancel()
        unregisterScreenReceiver()
        controller.shutdownWakeWord()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenStateReceiver, filter)
            }
            screenReceiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(screenStateReceiver) }
        screenReceiverRegistered = false
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CailinConstants.NOTIFICATION_CHANNEL_ID,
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

        val builder = NotificationCompat.Builder(this, CailinConstants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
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
                Intent(this, CailinForegroundService::class.java).apply {
                    action = CailinConstants.ACTION_STOP_AI
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notification_stop), stopIntent)
        } else {
            val paused = AccessibilityStateManager.get(this).controlState.value.voiceListeningPaused
            val toggleIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, CailinForegroundService::class.java).apply {
                    action = if (paused) {
                        CailinConstants.ACTION_RESUME_ASSISTANT
                    } else {
                        CailinConstants.ACTION_PAUSE_VOICE
                    }
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, if (paused) "Resume" else "Pause Voice", toggleIntent)
        }

        return builder.build()
    }

    private fun updateNotification(taskActive: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(CailinConstants.NOTIFICATION_ID, buildNotification(taskActive))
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
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun isRunning(): Boolean = _running.value

        fun start(context: Context): Boolean {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) {
                DiagnosticLogger.log("Service", "Skip start: RECORD_AUDIO not granted")
                return false
            }
            if (_running.value) {
                runCatching { CailinController.get(context).ensureWakeWordState() }
                return true
            }
            val intent = Intent(context, CailinForegroundService::class.java)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrElse { err ->
                DiagnosticLogger.log("Service", "startForegroundService blocked: ${err.message}")
                false
            }
        }

        fun stop(context: Context) {
            _running.value = false
            runCatching {
                context.stopService(Intent(context, CailinForegroundService::class.java))
            }
        }

        /**
         * Wakes the display and brings Cailin's Sakura Orb over the lock screen
         * when activated hands-free while locked. Uses timed wake lock + FullScreenIntent
         * backup so Android 10-15 background activity launch restrictions never block it.
         */
        @Suppress("DEPRECATION")
        fun wakeLockScreenUi(context: Context) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val wasScreenOff = !pm.isInteractive
            val canOverlay = Settings.canDrawOverlays(context)

            // Timed wake lock keeps screen awake until MainActivity renders on lockscreen.
            runCatching {
                pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "Cailin::LockScreenWake"
                ).apply { acquire(5_000L) }
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = CailinConstants.ACTION_LOCKSCREEN_ASSIST
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }

            val directAttempted = if (canOverlay || !wasScreenOff) {
                runCatching {
                    context.startActivity(launchIntent)
                    true
                }.getOrDefault(false)
            } else {
                false
            }

            // Always post FullScreenIntent fallback when screen was off or overlay permission is off,
            // because Android 10+ silently ignores background startActivity without throwing.
            if (wasScreenOff || !canOverlay || km.isKeyguardLocked || !directAttempted) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val wakeChannelId = "cailin_lock_wake_channel"
                val ch = NotificationChannel(
                    wakeChannelId,
                    "Cailin Lockscreen Wake",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(ch)
                val fullIntent = PendingIntent.getActivity(
                    context,
                    201,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, wakeChannelId)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("Cailin Listening")
                    .setContentText("Tap to talk to Cailin")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setFullScreenIntent(fullIntent, true)
                    .setTimeoutAfter(4_500L)
                    .setAutoCancel(true)
                    .build()
                nm.notify(1010, notif)
            }
        }
    }
}
