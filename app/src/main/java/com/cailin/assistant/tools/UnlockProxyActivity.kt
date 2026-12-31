package com.cailin.assistant.tools

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Lockscreen-capable proxy activity used to:
 * 1) Wake the mobile display cleanly (even while locked)
 * 2) Dismiss swipe keyguard or open the system PIN/Biometric unlock prompt.
 */
class UnlockProxyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }

        val mode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_DISMISS_KEYGUARD
        if (mode == MODE_WAKE_ONLY) {
            // Brief frame ensures display powers on reliably across MIUI/HyperOS/OxygenOS before finishing.
            Handler(Looper.getMainLooper()).postDelayed({
                val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                complete(unlocked = !km.isKeyguardLocked, awaitingSecureAuth = km.isKeyguardLocked && km.isDeviceSecure)
            }, 140L)
            return
        }

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!km.isKeyguardLocked) {
            complete(unlocked = true, awaitingSecureAuth = false)
            return
        }

        km.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    complete(unlocked = true, awaitingSecureAuth = false)
                }

                override fun onDismissCancelled() {
                    complete(unlocked = false, awaitingSecureAuth = km.isDeviceSecure)
                }

                override fun onDismissError() {
                    complete(unlocked = false, awaitingSecureAuth = km.isDeviceSecure)
                }
            }
        )
    }

    private fun complete(unlocked: Boolean, awaitingSecureAuth: Boolean) {
        lastUnlocked = unlocked
        lastAwaitingSecure = awaitingSecureAuth
        pendingLatch?.countDown()
        pendingLatch = null
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val EXTRA_MODE = "extra_mode"
        private const val MODE_WAKE_ONLY = "wake_only"
        private const val MODE_DISMISS_KEYGUARD = "dismiss_keyguard"

        @Volatile
        private var pendingLatch: CountDownLatch? = null

        @Volatile
        private var lastUnlocked: Boolean = false

        @Volatile
        private var lastAwaitingSecure: Boolean = false

        data class DismissOutcome(
            val unlocked: Boolean,
            val awaitingSecureAuth: Boolean,
            val screenAwake: Boolean = true
        )

        @Suppress("DEPRECATION")
        fun wakeDisplayOnly(context: Context, timeoutMs: Long = 1_600L): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = runCatching {
                pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "Cailin::DisplayWake"
                ).apply { acquire(3_500L) }
            }.getOrNull()

            if (pm.isInteractive) {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                return true
            }

            val latch = CountDownLatch(1)
            pendingLatch = latch
            val intent = Intent(context, UnlockProxyActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_WAKE_ONLY)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)

            if (started) {
                // Poll briefly until display turns interactive instead of blocking the full 1.6s if background launch was suppressed.
                val deadline = System.currentTimeMillis() + minOf(timeoutMs, 450L)
                while (!pm.isInteractive && System.currentTimeMillis() < deadline) {
                    if (latch.await(45L, TimeUnit.MILLISECONDS)) break
                }
            }
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            return pm.isInteractive
        }

        @Suppress("DEPRECATION")
        fun wakeAndDismiss(context: Context, timeoutMs: Long = 3_500L): DismissOutcome {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = runCatching {
                pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "Cailin::VoiceUnlockWake"
                ).apply { acquire(4_500L) }
            }.getOrNull()

            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (!km.isKeyguardLocked) {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                return DismissOutcome(unlocked = true, awaitingSecureAuth = false, screenAwake = pm.isInteractive)
            }

            val latch = CountDownLatch(1)
            pendingLatch = latch
            lastUnlocked = false
            lastAwaitingSecure = km.isDeviceSecure

            val intent = Intent(context, UnlockProxyActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_DISMISS_KEYGUARD)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            val started = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)

            if (started) {
                // Poll briefly until display turns interactive instead of blocking the full 1.6s if background launch was suppressed.
                val deadline = System.currentTimeMillis() + minOf(timeoutMs, 450L)
                while (!pm.isInteractive && System.currentTimeMillis() < deadline) {
                    if (latch.await(45L, TimeUnit.MILLISECONDS)) break
                }
            }
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }

            val stillLocked = km.isKeyguardLocked
            return DismissOutcome(
                unlocked = !stillLocked || lastUnlocked,
                awaitingSecureAuth = stillLocked && (km.isDeviceSecure || lastAwaitingSecure),
                screenAwake = pm.isInteractive
            )
        }
    }
}
