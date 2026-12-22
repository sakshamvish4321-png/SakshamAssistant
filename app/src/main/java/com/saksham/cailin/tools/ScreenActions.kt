package com.saksham.cailin.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.JsonObject
import com.saksham.cailin.service.SakshamAccessibilityService

/**
 * Executes Accessibility screen actions (tap, type_text, scroll, press_key, wait)
 * with pre-action blocked-app checks, stale/label checks, and post-action settling.
 */
class ScreenActions(
    private val context: Context,
    private val inspector: ScreenInspector
) {

    fun inspectScreen(): JsonObject {
        val snap = inspector.inspectNow() ?: return errorResult(
            "accessibility_off",
            "Ask the user to turn on Cailin in Accessibility settings."
        )
        return snap.toJson(screenChanged = false)
    }

    fun tap(
        number: Int,
        label: String,
        mode: String,
        userConfirmed: Boolean
    ): JsonObject {
        val service = SakshamAccessibilityService.instance ?: return errorResult(
            "accessibility_off",
            "Turn on phone control in settings."
        )
        val pre = inspector.inspectNow() ?: return errorResult("stale_screen", "Look again.")
        if (BlockedApps.isBlockedPackage(pre.packageName)) {
            return errorResult("blocked_app", "Tell the user to handle banking/payment/auth apps themselves.")
        }

        val (element, err) = inspector.resolveElement(number, label)
        if (element == null) {
            return errorResult(err ?: "stale_screen", "Call inspect_screen and try again.")
        }

        if (BlockedApps.isRiskyTapLabel(element.label) && !userConfirmed) {
            return errorResult(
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
            val node = inspector.findNodeByPath(service, element.nodePath)
            val ok = node?.performAction(actionId) ?: false
            if (ok) {
                true
            } else {
                // Fallback tap at element center via gesture.
                dispatchTapGesture(service, element.bounds.exactCenterX(), element.bounds.exactCenterY())
            }
        } ?: false

        if (!performed) {
            return errorResult("action_failed", "Tap could not be dispatched.")
        }

        val (after, changed) = inspector.waitForSettle(beforeSig)
        return after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    fun typeText(
        number: Int,
        label: String,
        text: String,
        submit: Boolean,
        clearFirst: Boolean
    ): JsonObject {
        val service = SakshamAccessibilityService.instance ?: return errorResult(
            "accessibility_off",
            "Turn on phone control in settings."
        )
        val pre = inspector.inspectNow() ?: return errorResult("stale_screen", "Look again.")
        if (BlockedApps.isBlockedPackage(pre.packageName)) {
            return errorResult("blocked_app", "Tell the user to handle this app themselves.")
        }

        val (element, err) = inspector.resolveElement(number, label)
        if (element == null) {
            return errorResult(err ?: "stale_screen", "Call inspect_screen and try again.")
        }

        if (element.isPassword ||
            BlockedApps.isSensitiveLabel(element.label) ||
            BlockedApps.containsLuhnCardNumber(text)
        ) {
            return errorResult(
                "blocked_text",
                "Never type passwords, PINs, CVVs, or card numbers. Ask the user to enter it."
            )
        }

        val beforeSig = pre.signature
        val ok = service.runOnWorkerBlocking {
            val node = inspector.findNodeByPath(service, element.nodePath) ?: return@runOnWorkerBlocking false
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)

            val valueToSet = if (clearFirst) {
                val empty = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, empty)
                text
            } else {
                text
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, valueToSet)
            }
            val setOk = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (setOk && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
            setOk
        } ?: false

        if (!ok) {
            return errorResult("type_failed", "Could not type into that field.")
        }

        val (after, changed) = inspector.waitForSettle(beforeSig)
        return after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    fun scroll(direction: String, amount: Double): JsonObject {
        val service = SakshamAccessibilityService.instance ?: return errorResult(
            "accessibility_off",
            "Turn on phone control in settings."
        )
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

        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 260))
            .build()

        val ok = service.dispatchGesture(gesture, null, null)
        if (!ok) return errorResult("scroll_failed", "Could not dispatch scroll gesture.")

        val (after, changed) = inspector.waitForSettle(pre.signature)
        return after?.toJson(changed) ?: errorResult("inspect_failed", "Could not read updated screen.")
    }

    fun pressKey(key: String): JsonObject {
        val service = SakshamAccessibilityService.instance ?: return errorResult(
            "accessibility_off",
            "Turn on phone control in settings."
        )
        val pre = inspector.inspectNow()
        val ok = when (key.lowercase()) {
            "back" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notifications" -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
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
            else -> return errorResult("invalid_key", "Use back, home, recents, notifications, enter, or delete.")
        }

        if (!ok) return errorResult("key_failed", "Key action failed.")
        val (after, changed) = inspector.waitForSettle(pre?.signature)
        return after?.toJson(changed) ?: JsonObject().apply { addProperty("ok", true) }
    }

    fun waitMs(ms: Long): JsonObject {
        val clamped = ms.coerceIn(100L, 3_000L)
        Thread.sleep(clamped)
        val snap = inspector.inspectNow()
        return snap?.toJson(screenChanged = false) ?: JsonObject().apply { addProperty("ok", true) }
    }

    private fun dispatchTapGesture(service: AccessibilityService, x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return service.dispatchGesture(gesture, null, null)
    }

    private fun errorResult(error: String, hint: String): JsonObject = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", error)
        addProperty("hint", hint)
    }
}
