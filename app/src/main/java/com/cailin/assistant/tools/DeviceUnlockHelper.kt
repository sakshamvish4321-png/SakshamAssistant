package com.cailin.assistant.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.cailin.assistant.data.VoicePrintStore
import com.cailin.assistant.service.CailinAccessibilityService
import com.cailin.assistant.wake.VoiceMatchResult
import com.cailin.assistant.wake.VoiceMatcher
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class DeviceUnlockOutcome(
    val ok: Boolean,
    val unlocked: Boolean,
    val voiceMatched: Boolean,
    val score: Float,
    val awaitingSecureLock: Boolean,
    val error: String = "",
    val message: String = ""
)

/**
 * Coordinates voice-match verification and screen wake / keyguard dismissal.
 */
class DeviceUnlockHelper(
    private val context: Context,
    private val voicePrintStore: VoicePrintStore
) {
    private val voiceMatcher = VoiceMatcher(voicePrintStore)
    private val recentVerifiedAtMs = AtomicLong(0L)
    private val recentVerifiedScore = AtomicReference(0f)

    fun isVoicePrintEnrolled(): Boolean = voicePrintStore.hasVoicePrint.value

    fun isVoiceMatchUnlockEnabled(): Boolean = voicePrintStore.isVoiceMatchEnabled()

    fun isDeviceLocked(): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    fun isScreenInteractive(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isInteractive
    }

    fun verifyWakeUtterance(pcmBytes: ByteArray): VoiceMatchResult {
        val res = voiceMatcher.verify(pcmBytes)
        if (res.matched) {
            recentVerifiedAtMs.set(System.currentTimeMillis())
            recentVerifiedScore.set(res.score)
        }
        return res
    }

    fun hasRecentVoiceVerification(maxAgeMs: Long = 25_000L): Boolean {
        val ts = recentVerifiedAtMs.get()
        return ts > 0L && (System.currentTimeMillis() - ts) <= maxAgeMs
    }

    fun attemptUnlock(livePcmSample: ByteArray?): DeviceUnlockOutcome {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked && isScreenInteractive()) {
            return DeviceUnlockOutcome(
                ok = true,
                unlocked = true,
                voiceMatched = true,
                score = recentVerifiedScore.get(),
                awaitingSecureLock = false,
                message = "Device is already unlocked."
            )
        }

        if (!voicePrintStore.hasVoicePrint.value) {
            return DeviceUnlockOutcome(
                ok = false,
                unlocked = false,
                voiceMatched = false,
                score = 0f,
                awaitingSecureLock = km.isDeviceSecure,
                error = "voiceprint_not_enrolled",
                message = "Enroll your voice in Settings > Voice Match first to unlock by voice."
            )
        }

        var matched = hasRecentVoiceVerification()
        var score = recentVerifiedScore.get()

        if (!matched && livePcmSample != null && livePcmSample.isNotEmpty()) {
            val res = voiceMatcher.verify(livePcmSample)
            score = res.score
            matched = res.matched
            if (matched) {
                recentVerifiedAtMs.set(System.currentTimeMillis())
                recentVerifiedScore.set(score)
            }
        }

        if (!matched) {
            return DeviceUnlockOutcome(
                ok = false,
                unlocked = false,
                voiceMatched = false,
                score = score,
                awaitingSecureLock = km.isDeviceSecure,
                error = "voice_mismatch",
                message = "Voice did not match the enrolled owner voice."
            )
        }

        val outcome = UnlockProxyActivity.wakeAndDismiss(context)
        if (!outcome.unlocked && !km.isDeviceSecure) {
            // Fallback swipe-up gesture via Accessibility for swipe-only lockscreens.
            performSwipeUpUnlock()
        }

        val finalLocked = km.isKeyguardLocked
        return if (!finalLocked) {
            DeviceUnlockOutcome(
                ok = true,
                unlocked = true,
                voiceMatched = true,
                score = score,
                awaitingSecureLock = false,
                message = "Voice matched and device unlocked."
            )
        } else if (km.isDeviceSecure) {
            DeviceUnlockOutcome(
                ok = true,
                unlocked = false,
                voiceMatched = true,
                score = score,
                awaitingSecureLock = true,
                message = "Voice matched. Screen woken and system unlock prompt opened for PIN or biometric."
            )
        } else {
            DeviceUnlockOutcome(
                ok = false,
                unlocked = false,
                voiceMatched = true,
                score = score,
                awaitingSecureLock = false,
                error = "unlock_failed",
                message = "Voice matched and screen woken, but lockscreen could not be dismissed automatically."
            )
        }
    }

    private fun performSwipeUpUnlock() {
        val service = CailinAccessibilityService.instance ?: return
        val dm = context.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.85f)
            lineTo(w * 0.5f, h * 0.25f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 220))
            .build()
        val latch = CountDownLatch(1)
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }
        val dispatched = runCatching {
            service.dispatchGesture(gesture, callback, Handler(Looper.getMainLooper()))
        }.getOrDefault(false)
        if (dispatched) {
            latch.await(1_000L, TimeUnit.MILLISECONDS)
        }
    }
}
