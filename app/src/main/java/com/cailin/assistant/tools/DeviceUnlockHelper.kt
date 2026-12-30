package com.cailin.assistant.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.cailin.assistant.data.VoicePrintStore
import com.cailin.assistant.service.CailinAccessibilityService
import com.cailin.assistant.service.CailinForegroundService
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
    val screenAwake: Boolean = true,
    val error: String = "",
    val message: String = ""
)

data class DeviceWakeOutcome(
    val ok: Boolean,
    val screenAwake: Boolean,
    val isLocked: Boolean,
    val message: String
)

/**
 * Coordinates mobile wake-up, lock screen viewing/dismissal, and voice-match verification.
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

    fun isDeviceSecure(): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isDeviceSecure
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

    /**
     * Wakes up the mobile screen without requiring voice enrollment.
     * Supports showing the normal lock screen OR opening Cailin's Lock Screen Assist view.
     */
    fun wakeScreen(openLockscreenAssist: Boolean = false): DeviceWakeOutcome {
        val awake = UnlockProxyActivity.wakeDisplayOnly(context)
        if (openLockscreenAssist) {
            CailinForegroundService.wakeLockScreenUi(context)
        }
        val locked = isDeviceLocked()
        return DeviceWakeOutcome(
            ok = awake || isScreenInteractive(),
            screenAwake = isScreenInteractive(),
            isLocked = locked,
            message = when {
                !isScreenInteractive() -> "Tried to wake screen, but display stayed asleep."
                openLockscreenAssist && locked -> "Screen woken with Cailin lock screen assistant."
                locked -> "Mobile woken up — lock screen is now visible."
                else -> "Screen is awake and unlocked."
            }
        )
    }

    /**
     * Hands-free Gemini-style lockscreen wake:
     * Wakes display, dismisses swipe-only keyguard if configured, and launches Cailin's
     * lockscreen assistant without forcing a PIN prompt over hands-free voice answers.
     */
    fun wakeForHandsFreeAssist(
        dismissSwipeLock: Boolean = true,
        openLockscreenAssist: Boolean = true
    ): DeviceWakeOutcome {
        val awake = UnlockProxyActivity.wakeDisplayOnly(context)
        if (dismissSwipeLock && isDeviceLocked() && !isDeviceSecure()) {
            val outcome = UnlockProxyActivity.wakeAndDismiss(context)
            if (!outcome.unlocked) {
                performSwipeUpUnlock()
            }
        }
        if (openLockscreenAssist) {
            CailinForegroundService.wakeLockScreenUi(context)
        }
        val locked = isDeviceLocked()
        return DeviceWakeOutcome(
            ok = awake || isScreenInteractive(),
            screenAwake = isScreenInteractive(),
            isLocked = locked,
            message = if (locked) "Lock screen assistant ready." else "Unlocked and ready."
        )
    }

    fun lockScreenNow(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val svc = CailinAccessibilityService.instance ?: return false
        return runCatching {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        }.getOrDefault(false)
    }

    /**
     * Opens the lock screen / unlocks the device:
     * - Swipe-only lockscreen: wakes display and dismisses lockscreen (with Accessibility swipe-up fallback).
     * - Secure lockscreen (PIN/Pattern/Biometric):
     *   - If Voice Match is enabled & enrolled, verifies voice first, then wakes & opens unlock prompt.
     *   - If Voice Match is NOT enabled/enrolled and allowPromptFallback is true, still wakes screen
     *     and opens the system unlock prompt so the user can enter PIN / fingerprint immediately.
     */
    fun attemptUnlock(
        livePcmSample: ByteArray?,
        allowPromptFallback: Boolean = true
    ): DeviceUnlockOutcome {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked && isScreenInteractive()) {
            return DeviceUnlockOutcome(
                ok = true,
                unlocked = true,
                voiceMatched = true,
                score = recentVerifiedScore.get(),
                awaitingSecureLock = false,
                screenAwake = true,
                message = "Device is already awake and unlocked."
            )
        }

        val voiceEnrolled = voicePrintStore.hasVoicePrint.value
        val voiceMatchRequired = voicePrintStore.isVoiceMatchEnabled()

        var matched = hasRecentVoiceVerification()
        var score = recentVerifiedScore.get()

        if (!matched && voiceEnrolled && livePcmSample != null && livePcmSample.isNotEmpty()) {
            val res = voiceMatcher.verify(livePcmSample)
            score = res.score
            matched = res.matched
            if (matched) {
                recentVerifiedAtMs.set(System.currentTimeMillis())
                recentVerifiedScore.set(score)
            }
        }

        if (voiceMatchRequired && voiceEnrolled && !matched) {
            return DeviceUnlockOutcome(
                ok = false,
                unlocked = false,
                voiceMatched = false,
                score = score,
                awaitingSecureLock = km.isDeviceSecure,
                screenAwake = isScreenInteractive(),
                error = "voice_mismatch",
                message = "Voice did not match the enrolled owner voice."
            )
        }

        if (!voiceEnrolled && !allowPromptFallback && km.isDeviceSecure) {
            return DeviceUnlockOutcome(
                ok = false,
                unlocked = false,
                voiceMatched = false,
                score = 0f,
                awaitingSecureLock = true,
                screenAwake = isScreenInteractive(),
                error = "voiceprint_not_enrolled",
                message = "Enroll your voice in Settings > Voice Match first to unlock hands-free."
            )
        }

        val outcome = UnlockProxyActivity.wakeAndDismiss(context)
        if (!outcome.unlocked && !km.isDeviceSecure) {
            performSwipeUpUnlock()
        }

        val finalLocked = km.isKeyguardLocked
        val awakeNow = isScreenInteractive()
        return if (!finalLocked) {
            DeviceUnlockOutcome(
                ok = true,
                unlocked = true,
                voiceMatched = matched || !voiceMatchRequired,
                score = score,
                awaitingSecureLock = false,
                screenAwake = awakeNow,
                message = if (matched) "Voice matched and lock screen opened." else "Screen woken and lock screen opened."
            )
        } else if (km.isDeviceSecure) {
            DeviceUnlockOutcome(
                ok = true,
                unlocked = false,
                voiceMatched = matched,
                score = score,
                awaitingSecureLock = true,
                screenAwake = awakeNow,
                message = if (matched) {
                    "Voice matched. Screen woken and PIN/biometric prompt opened."
                } else {
                    "Screen woken and system unlock prompt opened for your PIN or fingerprint."
                }
            )
        } else {
            DeviceUnlockOutcome(
                ok = false,
                unlocked = false,
                voiceMatched = matched,
                score = score,
                awaitingSecureLock = false,
                screenAwake = awakeNow,
                error = "unlock_failed",
                message = "Screen woken, but swipe lock screen could not be dismissed automatically."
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
