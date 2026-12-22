package com.saksham.cailin.tools

import android.content.Context
import com.google.gson.JsonObject
import com.saksham.cailin.data.SakshamConstants
import com.saksham.cailin.data.SakshamPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class ToolAuditEntry(
    val timestampMs: Long,
    val tool: String,
    val ok: Boolean
)

/**
 * Enforces runtime safety guards around every tool call:
 * 25-step budget, 3-repeat stuck detector, 5-second timeout, cancel flag,
 * and an in-memory ring of the last 50 (timestamp, tool, ok) entries.
 * Never logs typed text or API keys.
 */
class ToolDispatcher(
    context: Context,
    preferences: SakshamPreferences
) {
    private val inspector = ScreenInspector(context.applicationContext)
    private val screenActions = ScreenActions(context.applicationContext, inspector)
    private val directTools = DirectTools(context.applicationContext, preferences)

    private val cancelled = AtomicBoolean(false)
    private val stepCount = AtomicInteger(0)
    private val historyLock = Any()
    private val history = ArrayDeque<ToolAuditEntry>(SakshamConstants.MAX_TOOL_HISTORY)

    private var lastActionKey: String = ""
    private var repeatCount: Int = 0

    fun resetSession() {
        cancelled.set(false)
        stepCount.set(0)
        synchronized(historyLock) {
            lastActionKey = ""
            repeatCount = 0
        }
    }

    fun cancelAll() {
        cancelled.set(true)
    }

    fun getRecentHistory(): List<ToolAuditEntry> = synchronized(historyLock) {
        history.toList()
    }

    suspend fun dispatch(
        name: String,
        args: JsonObject,
        onVoiceSwitchRequested: (String) -> Unit
    ): JsonObject {
        if (cancelled.get()) {
            return error("cancelled", "User stopped the task.")
        }

        if (name != "task_done" && name != "set_voice") {
            val step = stepCount.incrementAndGet()
            if (step > SakshamConstants.MAX_AGENT_STEPS) {
                record(name, false)
                return error("step_limit", "Reached 25-step limit. Stop and tell the user where you got to.")
            }
        }

        val fingerprint = actionFingerprint(name, args)
        val stuck = synchronized(historyLock) {
            if (fingerprint.isNotEmpty() && fingerprint == lastActionKey) {
                repeatCount++
            } else {
                lastActionKey = fingerprint
                repeatCount = 1
            }
            repeatCount >= 3
        }
        if (stuck && name != "wait" && name != "inspect_screen") {
            record(name, false)
            return error("stuck", "Same action repeated 3 times. Try something different or stop.")
        }

        val result = withTimeoutOrNull(SakshamConstants.TOOL_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                execute(name, args, onVoiceSwitchRequested)
            }
        } ?: error("timeout", "Tool timed out after 5 seconds.")

        val ok = result.get("ok")?.asBoolean == true
        record(name, ok)
        return result
    }

    private fun execute(
        name: String,
        args: JsonObject,
        onVoiceSwitchRequested: (String) -> Unit
    ): JsonObject = when (name) {
        "inspect_screen" -> screenActions.inspectScreen()
        "tap" -> screenActions.tap(
            number = args.int("number", -1),
            label = args.str("label"),
            mode = args.str("mode", "click"),
            userConfirmed = args.bool("user_confirmed", false)
        )
        "type_text" -> screenActions.typeText(
            number = args.int("number", -1),
            label = args.str("label"),
            text = args.str("text"),
            submit = args.bool("submit", false),
            clearFirst = args.bool("clear_first", false)
        )
        "scroll" -> screenActions.scroll(
            direction = args.str("direction", "down"),
            amount = args.double("amount", 0.6)
        )
        "press_key" -> screenActions.pressKey(args.str("key"))
        "wait" -> screenActions.waitMs(args.int("ms", 500).toLong())
        "open_app" -> directTools.openApp(args.str("app_name"))
        "open_url" -> directTools.openUrl(args.str("url"))
        "media_control" -> directTools.mediaControl(args.str("action"))
        "set_volume" -> directTools.setVolume(
            percent = if (args.has("percent") && !args.get("percent").isJsonNull) args.int("percent", 50) else null,
            direction = if (args.has("direction") && !args.get("direction").isJsonNull) args.str("direction") else null
        )
        "set_flashlight" -> directTools.setFlashlight(args.bool("on", false))
        "set_alarm" -> directTools.setAlarm(
            hour = args.int("hour", -1),
            minute = args.int("minute", -1),
            label = args.str("label")
        )
        "set_timer" -> directTools.setTimer(
            seconds = args.int("seconds", -1),
            label = args.str("label")
        )
        "call_contact" -> directTools.callContact(
            name = args.str("name"),
            userConfirmed = args.bool("user_confirmed", false)
        )
        "set_voice" -> directTools.setVoice(args.str("name"), onVoiceSwitchRequested)
        "task_done" -> {
            stepCount.set(0)
            JsonObject().apply {
                addProperty("ok", true)
                addProperty("summary", args.str("summary"))
            }
        }
        else -> error("unknown_tool", "Tool '$name' is not supported.")
    }

    private fun actionFingerprint(name: String, args: JsonObject): String {
        return when (name) {
            "tap" -> "$name:${args.int("number", -1)}:${args.str("label")}"
            "type_text" -> "$name:${args.int("number", -1)}:${args.str("label")}"
            "scroll" -> "$name:${args.str("direction")}"
            "press_key" -> "$name:${args.str("key")}"
            "open_app" -> "$name:${args.str("app_name")}"
            else -> ""
        }
    }

    private fun record(tool: String, ok: Boolean) {
        synchronized(historyLock) {
            if (history.size >= SakshamConstants.MAX_TOOL_HISTORY) {
                history.removeFirst()
            }
            history.addLast(ToolAuditEntry(System.currentTimeMillis(), tool, ok))
        }
    }

    private fun error(code: String, hint: String): JsonObject = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", code)
        addProperty("hint", hint)
    }

    private fun JsonObject.str(key: String, default: String = ""): String =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asString else default }
            .getOrDefault(default)

    private fun JsonObject.int(key: String, default: Int): Int =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asInt else default }
            .getOrDefault(default)

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asBoolean else default }
            .getOrDefault(default)

    private fun JsonObject.double(key: String, default: Double): Double =
        runCatching { if (has(key) && !get(key).isJsonNull) get(key).asDouble else default }
            .getOrDefault(default)
}
