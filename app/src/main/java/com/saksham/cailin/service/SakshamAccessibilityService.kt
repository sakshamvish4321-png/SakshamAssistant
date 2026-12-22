package com.saksham.cailin.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * AccessibilityService providing a dedicated HandlerThread for ScreenInspector
 * and screen actions. Never reads or stores content unless a tool explicitly asks.
 */
class SakshamAccessibilityService : AccessibilityService() {

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    @Volatile
    var foregroundPackage: String = ""
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        val thread = HandlerThread("SakshamAccessibilityWorker").also { it.start() }
        workerThread = thread
        workerHandler = Handler(thread.looper)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            foregroundPackage = pkg
        }
    }

    override fun onInterrupt() {
        // No continuous speech feedback used.
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        workerThread?.quitSafely()
        workerThread = null
        workerHandler = null
        super.onDestroy()
    }

    fun <T> runOnWorkerBlocking(timeoutMs: Long = 2_500L, block: () -> T): T? {
        val handler = workerHandler ?: return runCatching(block).getOrNull()
        val latch = CountDownLatch(1)
        var result: T? = null
        handler.post {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        return if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result else null
    }

    companion object {
        @Volatile
        var instance: SakshamAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, SakshamAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabledServices.split(':').any {
                val parsed = ComponentName.unflattenFromString(it)
                parsed == expected
            }
        }
    }
}
