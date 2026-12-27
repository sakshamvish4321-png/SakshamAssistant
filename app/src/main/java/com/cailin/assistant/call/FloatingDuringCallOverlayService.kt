package com.cailin.assistant.call

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Compact floating during-call assistant pill displayed ONLY when:
 * 1) SYSTEM_ALERT_WINDOW (Display over other apps) is explicitly granted by the user, and
 * 2) A call is active or the user requested the floating overlay.
 *
 * Provides quick silent access to Call Screen / During-Call Assistant, Mute, and Speaker.
 */
class FloatingDuringCallOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var observerJob: Job? = null
    private lateinit var callManager: CallStateManager

    override fun onCreate() {
        super.onCreate()
        if (!canDrawOverlays(this)) {
            stopSelf()
            return
        }
        callManager = CallStateManager.get(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        attachPill()
    }

    private fun attachPill() {
        val wm = windowManager ?: return
        val density = resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (10 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(Color.parseColor("#EE101218"))
                setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#44FFFFFF"))
            }
        }

        val titleView = TextView(this).apply {
            text = "cailin · call"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        val muteBtn = TextView(this).apply {
            text = "  [mute]"
            setTextColor(Color.parseColor("#A5B4FC"))
            textSize = 12f
            setOnClickListener {
                val muted = callManager.callSnapshot.value.isMuted
                callManager.setMicrophoneMuted(!muted)
            }
        }
        val assistBtn = TextView(this).apply {
            text = "  [assist]"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 12f
            setOnClickListener {
                val intent = Intent(this@FloatingDuringCallOverlayService, CallScreenActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(CallScreenActivity.EXTRA_OPEN_ASSISTANT, true)
                }
                runCatching { startActivity(intent) }
            }
        }
        val closeBtn = TextView(this).apply {
            text = "  [x]"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 12f
            setOnClickListener { stopSelf() }
        }

        root.addView(titleView)
        root.addView(muteBtn)
        root.addView(assistBtn)
        root.addView(closeBtn)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (16 * density).toInt()
            y = (96 * density).toInt()
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX - (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(root, params)
            overlayView = root
            DiagnosticLogger.log("Overlay", "Floating during-call assistant pill shown")
        }.onFailure {
            DiagnosticLogger.log("Overlay", "Overlay attach failed: ${it.message}")
            stopSelf()
            return
        }

        observerJob = scope.launch {
            callManager.callSnapshot.collect { snap ->
                titleView.text = if (snap.phase.isOngoingOrRinging()) {
                    "cailin · ${snap.formattedDuration()}"
                } else {
                    "cailin · standby"
                }
                muteBtn.text = if (snap.isMuted) "  [unmute]" else "  [mute]"
            }
        }
    }

    override fun onDestroy() {
        observerJob?.cancel()
        overlayView?.let { v -> runCatching { windowManager?.removeView(v) } }
        overlayView = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun canDrawOverlays(context: Context): Boolean =
            Settings.canDrawOverlays(context)

        fun startIfPermitted(context: Context): Boolean {
            if (!canDrawOverlays(context)) return false
            return runCatching {
                context.startService(Intent(context, FloatingDuringCallOverlayService::class.java))
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, FloatingDuringCallOverlayService::class.java))
            }
        }
    }
}
