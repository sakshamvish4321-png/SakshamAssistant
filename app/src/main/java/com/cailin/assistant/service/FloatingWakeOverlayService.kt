package com.cailin.assistant.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.cailin.assistant.MainActivity
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.ui.orb.OrbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Google Gemini-style floating assistant sheet displayed over any unlocked app
 * when Cailin wakes via "Hey Cailin" / "OK Cailin" while in the background.
 * Lets the user see live captions, trigger instant live screen reading of the
 * underlying app, or stop/expand without leaving their current app.
 */
class FloatingWakeOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var stateJob: Job? = null
    private var captionJob: Job? = null
    private var levelJob: Job? = null
    private var autoHideJob: Job? = null
    private var sawActiveState = false

    private lateinit var controller: CailinController

    override fun onCreate() {
        super.onCreate()
        if (!canDrawOverlays(this)) {
            stopSelf()
            return
        }
        controller = CailinController.get(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        attachSheet()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        autoHideJob?.cancel()
        return START_NOT_STICKY
    }

    private fun attachSheet() {
        val wm = windowManager ?: return
        val density = resources.displayMetrics.density
        val padH = (16 * density).toInt()
        val padV = (14 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26 * density
                setColor(Color.parseColor("#F00A111E"))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#887DD3FC"))
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dotView = View(this).apply {
            val size = (10 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (10 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#7DD3FC"))
            }
        }

        val titleView = TextView(this).apply {
            text = "Cailin · listening"
            setTextColor(Color.parseColor("#F4F8FF"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val readScreenBtn = TextView(this).apply {
            text = "Read Screen"
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(Color.parseColor("#227DD3FC"))
            }
            setOnClickListener {
                controller.triggerLiveScreenReadFromOverlay()
            }
        }

        val openBtn = TextView(this).apply {
            text = " Open "
            setTextColor(Color.parseColor("#9FB3C8"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding((8 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
            setOnClickListener {
                val intent = Intent(this@FloatingWakeOverlayService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { startActivity(intent) }
                stopSelf()
            }
        }

        val stopBtn = TextView(this).apply {
            text = " ✕ "
            setTextColor(Color.parseColor("#FF8FAB"))
            textSize = 14f
            setPadding((6 * density).toInt(), (4 * density).toInt(), (2 * density).toInt(), (4 * density).toInt())
            setOnClickListener {
                controller.stopAiProcessing()
                stopSelf()
            }
        }

        headerRow.addView(dotView)
        headerRow.addView(titleView)
        headerRow.addView(readScreenBtn)
        headerRow.addView(openBtn)
        headerRow.addView(stopBtn)

        val captionView = TextView(this).apply {
            text = "Say a command, or tap Read Screen..."
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (8 * density).toInt(), 0, (8 * density).toInt())
        }

        val levelBarTrack = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (3 * density).toInt().coerceAtLeast(2)
            )
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2A3B55"))
                cornerRadius = 4 * density
            }
        }
        val levelBarFill = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.08f)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7DD3FC"))
                cornerRadius = 4 * density
            }
        }
        val levelBarSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.92f)
        }
        levelBarTrack.addView(levelBarFill)
        levelBarTrack.addView(levelBarSpacer)

        root.addView(headerRow)
        root.addView(captionView)
        root.addView(levelBarTrack)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (22 * density).toInt()
        }
        root.setPadding(padH, padV, padH, padV)

        val wrapper = LinearLayout(this).apply {
            setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
            addView(
                root,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        runCatching {
            wm.addView(wrapper, params)
            overlayView = wrapper
            DiagnosticLogger.log("Overlay", "Gemini-style floating wake sheet shown")
        }.onFailure {
            DiagnosticLogger.log("Overlay", "Wake overlay attach failed: ${it.message}")
            stopSelf()
            return
        }

        stateJob = scope.launch {
            controller.orbState.collect { st ->
                val statusLabel = controller.statusText.value
                titleView.text = if (st == OrbState.STANDBY && statusLabel.isNotBlank()) {
                    "Cailin · $statusLabel"
                } else {
                    "Cailin · ${st.label}"
                }
                val dotColor = when (st) {
                    OrbState.STANDBY -> "#94A3B8"
                    OrbState.LISTENING -> "#7DD3FC"
                    OrbState.THINKING -> "#FBBF24"
                    OrbState.SPEAKING -> "#FF8FAB"
                }
                (dotView.background as? GradientDrawable)?.setColor(Color.parseColor(dotColor))

                if (st != OrbState.STANDBY) {
                    sawActiveState = true
                    autoHideJob?.cancel()
                } else if (sawActiveState) {
                    autoHideJob?.cancel()
                    autoHideJob = scope.launch {
                        delay(1_800L)
                        if (controller.orbState.value == OrbState.STANDBY) {
                            stopSelf()
                        }
                    }
                }
            }
        }

        captionJob = scope.launch {
            controller.liveCaption.collect { cap ->
                if (cap.isNotBlank()) {
                    captionView.text = cap
                }
            }
        }

        levelJob = scope.launch {
            controller.audioLevel.collect { lvl ->
                val fillWeight = lvl.coerceIn(0.04f, 1.0f)
                (levelBarFill.layoutParams as? LinearLayout.LayoutParams)?.weight = fillWeight
                (levelBarSpacer.layoutParams as? LinearLayout.LayoutParams)?.weight = (1f - fillWeight).coerceAtLeast(0f)
                levelBarTrack.requestLayout()
            }
        }
    }

    override fun onDestroy() {
        autoHideJob?.cancel()
        stateJob?.cancel()
        captionJob?.cancel()
        levelJob?.cancel()
        overlayView?.let { v -> runCatching { windowManager?.removeView(v) } }
        overlayView = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

        fun showIfPermitted(context: Context): Boolean {
            if (!canDrawOverlays(context)) return false
            return runCatching {
                context.startService(Intent(context, FloatingWakeOverlayService::class.java))
                true
            }.getOrDefault(false)
        }

        fun hide(context: Context) {
            runCatching {
                context.stopService(Intent(context, FloatingWakeOverlayService::class.java))
            }
        }
    }
}
