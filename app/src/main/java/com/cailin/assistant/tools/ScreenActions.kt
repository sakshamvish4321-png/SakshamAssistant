package com.cailin.assistant.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.JsonObject
import com.cailin.assistant.data.SecurityStore
import com.cailin.assistant.service.AccessibilityStateManager
import com.cailin.assistant.service.CailinAccessibilityService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executes Accessibility screen actions (inspect, tap, type_text, scroll, swipe, press_key, wait)
 * with pre-action blocked-app checks, automation-pause checks, duplicate-instance guard,
 * stale/label checks, reliable gesture completion, and post-action settling.
 */
class ScreenActions(
    private val context: Context,
    private val inspector: ScreenInspector,
    private val securityStore: SecurityStore
) {

    private fun requireConnectedService(): Pair<CailinAccessibilityService?, JsonObject?> {
        val stateMgr = AccessibilityStateManager.get(context)
        if (stateMgr.controlState.value.automationPaused) {
            return null to errorResult(
                "automation_paused",
                "UI automation is paused. Tap Resume Assistant to allow screen control."
            )
        }
        val service = CailinAccessibilityService.instance
        if (service != null) return service to null
        stateMgr.refreshAccessibilityStatus("screen_actions")
        val err = if (CailinAccessibilityService.isConfiguredInSettings(context)) {
            errorResult(
                "accessibility_reconnecting",
                "Phone control is enabled in settings but Android disconnected the service. Toggle Cailin off and back on in Accessibility settings if it stays disconnected."
            )
        } else {
            errorResult(
                "accessibility_off",
                "Ask the user to turn on Cailin in Accessibility settings."
            )
        }
        return null to err
    }

    private inline fun withAutomationSlot(block: () -> JsonObject): JsonObject {
        val stateMgr = AccessibilityStateManager.get(context)
        if (!stateMgr.tryAcquireAutomationSlot()) {
            return errorResult("automation_busy", "Another UI automation step is already in progress.")
        }
        return try {
            block()
        } finally {
            stateMgr.releaseAutomationSlot()
        }
    }

    fun inspectScreen(): JsonObject {
        val (_, connErr) = requireConnectedService()
        if (connErr != null) return connErr

        val snap = inspector.inspectNow() ?: return errorResult(
            "screen_busy",
            "Screen is still transitioning or protected. Call wait and inspect_screen again."
        )
        return snap.toJson(screenChanged = false)
    }

    fun readScreen(mode: String = "summary"): JsonObject {
        val (_, connErr) = requireConnectedService()
        if (connErr != null) return connErr

        val reading = inspector.readScreenFast(mode = mode, allowOcrFallback = true)
        if (!reading.ok) {
            return when (reading.error) {
                "blocked_app" -> errorResult("blocked_app", "Tell the user to read banking/payment/auth apps themselves.")
                "accessibility_off" -> errorResult("accessibility_off", "Turn on Cailin in Accessibility settings to read the screen.")
                else -> errorResult("read_failed", "Could not read screen right now.")
            }
        }
        return reading.toJson()
    }

    fun tap(
        number: Int,
        label: String,
        mode: String,
        userConfirmed: Boolean
    ): JsonObject = withAutomationSlot {
        val (service, connErr) = requireConnectedService()
        if (service == null) return@withAutomationSlot connErr!!

        val (element, err) = inspector.resolveElement(number, label)
        if (element == null) {
            return@withAutomationSlot errorResult(err ?: "stale_screen", "Call inspect_screen and try again.")
        }

        val pre = inspector.currentSnapshot()
            ?: return@withAutomationSlot errorResult("stale_screen", "Look again.")
        if (BlockedApps.isBlockedPackage(pre.packageName)) {
            return@withAutomationSlot errorResult("blocked_app", "Tell the user to handle banking/payment/auth apps themselves.")
        }

        if (securityStore.current().confirmRiskyTaps &&
            BlockedApps.isRiskyTapLabel(element.label) &&
            !userConfirmed
        ) {
            return@withAutomationSlot errorResult(
                "needs_confirmation",
                "Ask the user to confirm '${element.label}' before passing user_confirmed=true."
            )
        }

        val beforeSig = pre.signature
        val actionId = if (mode.equals("long_click", ignoreCase = true)) {
            AccessibilityNodeInfo.ACTION_LONG_CLICK
        } else {
            AccessibilityNodeInfo.ACTION_CLICK
        }

        val performed = service.runOnWorkerBlocking {
            val node = inspector.findNodeByPath(service, element.nodePath, element.windowId)
            runCatching { node?.refresh() }
            val ok = runCatching { node?.performAction(actionId) ?: false }.getOrDefault(false)
            if (ok) {
                true
            } else {
                // Fallback tap at element center via gesture, retrying once if animating.
                dispatchTapGesture(service, element.bounds.exactCenterX(), element.bounds.exactCenterY()) || run {
                    runCatching { Thread.sleep(120) }
                    dispatchTapGesture(service, element.bounds.exactCenterX(), element.bounds.exactCenterY())
                }
            }
        } ?: false

        if (!performed) {
            return@withAutomationSlot errorResult("action_failed", "Tap could not be dispatched.")
        }

        val (after, changed) = inspector.waitForSettle(beforeSig)
        after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    fun typeText(
        number: Int,
        label: String,
        text: String,
        submit: Boolean,
        clearFirst: Boolean,
        userConfirmed: Boolean = false
    ): JsonObject = withAutomationSlot {
        val (service, connErr) = requireConnectedService()
        if (service == null) return@withAutomationSlot connErr!!

        val (element, err) = inspector.resolveElement(number, label)
        if (element == null) {
            return@withAutomationSlot errorResult(err ?: "stale_screen", "Call inspect_screen and try again.")
        }

        val pre = inspector.currentSnapshot()
            ?: return@withAutomationSlot errorResult("stale_screen", "Look again.")
        if (BlockedApps.isBlockedPackage(pre.packageName)) {
            return@withAutomationSlot errorResult("blocked_app", "Tell the user to handle this app themselves.")
        }

        if (element.isPassword ||
            BlockedApps.isSensitiveLabel(element.label) ||
            BlockedApps.containsLuhnCardNumber(text)
        ) {
            return@withAutomationSlot errorResult(
                "blocked_text",
                "Never type passwords, PINs, CVVs, or card numbers. Ask the user to enter it."
            )
        }

        if (submit && securityStore.current().confirmRiskyTaps && !userConfirmed) {
            return@withAutomationSlot errorResult(
                "needs_confirmation",
                "Confirm submitting form input into '${element.label}' before passing user_confirmed=true."
            )
        }

        val beforeSig = pre.signature
        val ok = service.runOnWorkerBlocking {
            val node = inspector.findNodeByPath(service, element.nodePath, element.windowId)
                ?: return@runOnWorkerBlocking false
            runCatching { node.refresh() }
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)

            if (clearFirst) {
                val empty = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, empty)
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            var setOk = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!setOk) {
                // Fallback for custom WebView/Compose editors that ignore ACTION_SET_TEXT.
                setOk = pasteViaClipboard(node, text)
            }
            if (setOk && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
            setOk
        } ?: false

        if (!ok) {
            return@withAutomationSlot errorResult("type_failed", "Could not type into that field.")
        }

        val (after, changed) = inspector.waitForSettle(beforeSig)
        after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    private fun pasteViaClipboard(node: AccessibilityNodeInfo, text: String): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("cailin_input", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    fun scroll(direction: String, amount: Double): JsonObject {
        val (service, connErr) = requireConnectedService()
        if (service == null) return connErr!!

        val pre = inspector.inspectNow() ?: return errorResult("stale_screen", "Look again.")
        if (BlockedApps.isBlockedPackage(pre.packageName)) {
            return errorResult("blocked_app", "Tell the user to handle this app themselves.")
        }

        val dm = context.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val factor = amount.toFloat().coerceIn(0.2f, 0.85f)

        val (sx, sy, ex, ey) = when (direction.lowercase()) {
            "down" -> listOf(w * 0.5f, h * (0.5f + factor * 0.35f), w * 0.5f, h * (0.5f - factor * 0.35f))
            "up" -> listOf(w * 0.5f, h * (0.5f - factor * 0.35f), w * 0.5f, h * (0.5f + factor * 0.35f))
            "right" -> listOf(w * (0.5f + factor * 0.35f), h * 0.5f, w * (0.5f - factor * 0.35f), h * 0.5f)
            "left" -> listOf(w * (0.5f - factor * 0.35f), h * 0.5f, w * (0.5f + factor * 0.35f), h * 0.5f)
            else -> return errorResult("invalid_direction", "Use up, down, left, or right.")
        }

        val ok = dispatchSwipeGesture(service, sx, sy, ex, ey, 260L)
        if (!ok) return errorResult("scroll_failed", "Could not dispatch scroll gesture.")

        val (after, changed) = inspector.waitForSettle(pre.signature)
        return after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    fun swipe(
        startXPct: Double,
        startYPct: Double,
        endXPct: Double,
        endYPct: Double,
        durationMs: Int
    ): JsonObject {
        val (service, connErr) = requireConnectedService()
        if (service == null) return connErr!!

        val pre = inspector.inspectNow() ?: return errorResult("stale_screen", "Look again.")
        if (BlockedApps.isBlockedPackage(pre.packageName)) {
            return errorResult("blocked_app", "Tell the user to handle this app themselves.")
        }

        val dm = context.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val sx = (startXPct.toFloat().coerceIn(2f, 98f) / 100f) * w
        val sy = (startYPct.toFloat().coerceIn(2f, 98f) / 100f) * h
        val ex = (endXPct.toFloat().coerceIn(2f, 98f) / 100f) * w
        val ey = (endYPct.toFloat().coerceIn(2f, 98f) / 100f) * h
        val dur = durationMs.toLong().coerceIn(100L, 1_500L)

        val ok = dispatchSwipeGesture(service, sx, sy, ex, ey, dur)
        if (!ok) return errorResult("swipe_failed", "Could not dispatch swipe gesture.")

        val (after, changed) = inspector.waitForSettle(pre.signature)
        return after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    fun pressKey(key: String, userConfirmed: Boolean = false): JsonObject {
        val (service, connErr) = requireConnectedService()
        if (service == null) return connErr!!

        val lowerKey = key.lowercase()
        if (securityStore.current().confirmSystemActions &&
            (lowerKey == "lock_screen" || lowerKey == "power_dialog") &&
            !userConfirmed
        ) {
            return errorResult(
                "needs_confirmation",
                "Ask the user to confirm '$lowerKey' before passing user_confirmed=true."
            )
        }

        val pre = inspector.inspectNow()
        val ok = when (lowerKey) {
            "back" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notifications" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            "power_dialog" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            "split_screen" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
            "lock_screen" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            } else {
                false
            }
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            } else {
                false
            }
            "clear_notifications" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            "all_apps" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS)
            } else {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            }
            "enter" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                service.runOnWorkerBlocking {
                    service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) ?: false
                } ?: false
            } else {
                false
            }
            "delete" -> service.runOnWorkerBlocking {
                val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return@runOnWorkerBlocking false
                val existing = node.text?.toString().orEmpty()
                if (existing.isEmpty()) return@runOnWorkerBlocking false
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        existing.dropLast(1)
                    )
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } ?: false
            else -> return errorResult(
                "invalid_key",
                "Use back, home, recents, notifications, quick_settings, clear_notifications, power_dialog, lock_screen, screenshot, split_screen, all_apps, enter, or delete."
            )
        }

        if (!ok) return errorResult("key_failed", "Key action '$key' failed on this device.")
        val (after, changed) = inspector.waitForSettle(pre?.signature)
        return after?.toJson(changed) ?: JsonObject().apply { addProperty("ok", true) }
    }

    fun waitMs(ms: Long): JsonObject {
        val clamped = ms.coerceIn(100L, 3_000L)
        runCatching { Thread.sleep(clamped) }
        val snap = inspector.inspectNow()
        return snap?.toJson(screenChanged = false) ?: JsonObject().apply { addProperty("ok", true) }
    }

    private fun dispatchTapGesture(service: CailinAccessibilityService, x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGestureBlocking(service, gesture, 1_000L)
    }

    private fun dispatchSwipeGesture(
        service: CailinAccessibilityService,
        sx: Float,
        sy: Float,
        ex: Float,
        ey: Float,
        durationMs: Long
    ): Boolean {
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return dispatchGestureBlocking(service, gesture, durationMs + 1_200L)
    }

    private fun dispatchGestureBlocking(
        service: CailinAccessibilityService,
        gesture: GestureDescription,
        timeoutMs: Long
    ): Boolean {
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed.set(true)
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                completed.set(false)
                latch.countDown()
            }
        }
        val dispatched = runCatching {
            service.dispatchGesture(gesture, callback, service.getMainHandler())
        }.getOrDefault(false)
        if (!dispatched) return false
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return completed.get()
    }

    private fun errorResult(error: String, hint: String): JsonObject = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", error)
        addProperty("hint", hint)
    }
}
