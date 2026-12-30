package com.cailin.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.cailin.assistant.data.DiagnosticLogger
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class UiChangeEvent(
    val packageName: String = "",
    val eventType: Int = 0,
    val timestampMs: Long = 0L
)

/**
 * AccessibilityService providing a dedicated HandlerThread for ScreenInspector,
 * live fast screen reading, ML Kit OCR screenshot fallback, and screen actions.
 * Never reads or stores content unless a tool explicitly asks.
 * Never calls disableSelf() during stop/pause assistant actions.
 */
class CailinAccessibilityService : AccessibilityService() {

    private val threadLock = Any()
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    @Volatile
    var foregroundPackage: String = ""
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        runCatching {
            serviceInfo = serviceInfo?.apply {
                flags = flags or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
        }
        ensureWorkerReady()
        instance = this
        AccessibilityStateManager.get(this).onServiceConnected()
        DiagnosticLogger.log("Accessibility", "Service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (instance !== this) {
            instance = this
            AccessibilityStateManager.get(this).onServiceConnected()
        }
        val pkg = event?.packageName?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (!pkg.isNullOrBlank()) {
            foregroundPackage = pkg
        }
        if (event != null) {
            val type = event.eventType
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
            ) {
                _uiChangeEvents.value = UiChangeEvent(
                    packageName = pkg.orEmpty(),
                    eventType = type,
                    timestampMs = System.currentTimeMillis()
                )
            }
        }
    }

    override fun onInterrupt() {
        // No continuous speech feedback used.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        AccessibilityStateManager.get(this).onServiceUnbound()
        DiagnosticLogger.log("Accessibility", "Service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        AccessibilityStateManager.get(this).onServiceDestroyed()
        DiagnosticLogger.log("Accessibility", "Service destroyed")
        synchronized(threadLock) {
            runCatching { workerThread?.quitSafely() }
            workerThread = null
            workerHandler = null
        }
        super.onDestroy()
    }

    private fun ensureWorkerReady(): Handler {
        synchronized(threadLock) {
            val currentThread = workerThread
            val currentHandler = workerHandler
            if (currentThread != null && currentThread.isAlive && currentHandler != null) {
                return currentHandler
            }
            val thread = HandlerThread("CailinAccessibilityWorker").also { it.start() }
            val handler = Handler(thread.looper)
            workerThread = thread
            workerHandler = handler
            return handler
        }
    }

    fun getMainHandler(): Handler = mainHandler

    /**
     * Resolves the best available active window root, falling back to interactive
     * windows when rootInActiveWindow is transiently null during UI transitions.
     */
    fun findActiveRoot(preferNonSelf: Boolean = false): AccessibilityNodeInfo? {
        val directRoot = runCatching { rootInActiveWindow }.getOrNull()
        val directPkg = runCatching { directRoot?.packageName?.toString() }.getOrNull().orEmpty()
        if (directRoot != null && (!preferNonSelf || directPkg != packageName)) {
            runCatching { directRoot.refresh() }
            val hasChildren = runCatching { directRoot.childCount > 0 }.getOrDefault(false)
            if (hasChildren) {
                return directRoot
            }
        }

        val winList = runCatching { windows }.getOrNull().orEmpty()
        val prioritized = winList
            .filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .sortedByDescending { win ->
                var score = 0
                val rootPkg = runCatching { win.root?.packageName?.toString() }.getOrNull().orEmpty()
                if (preferNonSelf && rootPkg == packageName) score -= 20
                if (win.isActive) score += 10
                if (win.isFocused) score += 8
                when (win.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> score += 6
                    AccessibilityWindowInfo.TYPE_SYSTEM -> score += 4
                    AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> score -= 5
                    AccessibilityWindowInfo.TYPE_INPUT_METHOD -> score -= 4
                }
                score
            }
        for (win in prioritized) {
            val root = runCatching { win.root }.getOrNull()
            if (root != null) {
                runCatching { root.refresh() }
                if (runCatching { root.childCount > 0 }.getOrDefault(true)) {
                    return root
                }
            }
        }
        return directRoot
    }

    /**
     * Android 11+ fast in-memory screenshot + ML Kit OCR fallback for image/canvas/PDF screens.
     */
    fun captureScreenshotOcrBlocking(timeoutMs: Long = 1_600L): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        val latch = CountDownLatch(1)
        val ocrResult = AtomicReference("")
        val executor = java.util.concurrent.Executor { runnable -> mainHandler.post(runnable) }

        val started = runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hardwareBmp: Bitmap? = null
                        var softBmp: Bitmap? = null
                        try {
                            val buffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            hardwareBmp = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            buffer.close()
                            if (hardwareBmp != null) {
                                softBmp = hardwareBmp.copy(Bitmap.Config.ARGB_8888, false)
                                val image = InputImage.fromBitmap(softBmp ?: hardwareBmp, 0)
                                textRecognizer.process(image)
                                    .addOnSuccessListener { result ->
                                        ocrResult.set(result.text.orEmpty().trim())
                                        latch.countDown()
                                    }
                                    .addOnFailureListener {
                                        latch.countDown()
                                    }
                            } else {
                                latch.countDown()
                            }
                        } catch (_: Throwable) {
                            latch.countDown()
                        } finally {
                            runCatching { hardwareBmp?.recycle() }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
            true
        }.getOrDefault(false)

        if (!started) return ""
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return ocrResult.get()
    }

    fun <T> runOnWorkerBlocking(timeoutMs: Long = 2_500L, block: () -> T): T? {
        val handler = runCatching { ensureWorkerReady() }.getOrNull()
            ?: return runCatching(block).getOrNull()
        if (Looper.myLooper() == handler.looper) {
            return runCatching(block).getOrNull()
        }
        val latch = CountDownLatch(1)
        var result: T? = null
        val posted = handler.post {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        if (!posted) return runCatching(block).getOrNull()
        return if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result else null
    }

    companion object {
        @Volatile
        var instance: CailinAccessibilityService? = null
            private set

        private val _uiChangeEvents = MutableStateFlow(UiChangeEvent())
        val uiChangeEvents: StateFlow<UiChangeEvent> = _uiChangeEvents.asStateFlow()

        fun isConnected(): Boolean = instance != null

        fun isConfiguredInSettings(context: Context): Boolean {
            val resolver = context.contentResolver
            val globalEnabled = runCatching {
                Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            }.getOrDefault(0)
            if (globalEnabled != 1) return false

            val expected = ComponentName(context, CailinAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabledServices.split(':').any {
                val parsed = ComponentName.unflattenFromString(it)
                parsed == expected
            }
        }

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            return isConfiguredInSettings(context)
        }
    }
}
