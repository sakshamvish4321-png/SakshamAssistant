package com.cailin.assistant.tools

import android.content.Context
import com.google.gson.JsonObject
import com.cailin.assistant.agent.AutonomousAgentEngine
import com.cailin.assistant.agent.WorkflowAndSchedulerStore
import com.cailin.assistant.assistant.CallNotesStore
import com.cailin.assistant.assistant.MessageDraftStore
import com.cailin.assistant.call.CallStateManager
import com.cailin.assistant.callscreening.AiCallScreeningClient
import com.cailin.assistant.callscreening.AiCallScreeningStore
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.ChatHistoryStore
import com.cailin.assistant.data.LlmProviderStore
import com.cailin.assistant.data.MemoryStore
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.SecurityStore
import com.cailin.assistant.system.ReminderStore
import com.cailin.assistant.web.WebIntelligenceClient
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
    preferences: CailinPreferences,
    private val securityStore: SecurityStore,
    memoryStore: MemoryStore,
    personalizationStore: PersonalizationStore,
    chatHistoryStore: ChatHistoryStore,
    reminderStore: ReminderStore,
    workflowStore: WorkflowAndSchedulerStore,
    agentEngineProvider: () -> AutonomousAgentEngine,
    webClient: WebIntelligenceClient,
    unlockHelper: DeviceUnlockHelper,
    recentPcmProvider: () -> ByteArray,
    callStateManager: CallStateManager,
    callNotesStore: CallNotesStore,
    messageDraftStore: MessageDraftStore,
    aiCallScreeningStore: AiCallScreeningStore? = null,
    aiCallScreeningClient: AiCallScreeningClient? = null,
    llmProviderStore: LlmProviderStore? = null
) {
    private val inspector = ScreenInspector(context.applicationContext)
    private val screenActions = ScreenActions(context.applicationContext, inspector, securityStore)
    private val directTools = DirectTools(
        context = context.applicationContext,
        preferences = preferences,
        securityStore = securityStore,
        memoryStore = memoryStore,
        personalizationStore = personalizationStore,
        chatHistoryStore = chatHistoryStore,
        reminderStore = reminderStore,
        workflowStore = workflowStore,
        agentEngineProvider = agentEngineProvider,
        webClient = webClient,
        unlockHelper = unlockHelper,
        recentPcmProvider = recentPcmProvider,
        callStateManager = callStateManager,
        callNotesStore = callNotesStore,
        messageDraftStore = messageDraftStore,
        aiCallScreeningStore = aiCallScreeningStore,
        aiCallScreeningClient = aiCallScreeningClient,
        llmProviderStore = llmProviderStore
    )

    private val cancelled = AtomicBoolean(false)
    private val stepCount = AtomicInteger(0)
    private val historyLock = Any()
    private val history = ArrayDeque<ToolAuditEntry>(CailinConstants.MAX_TOOL_HISTORY)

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
            if (step > CailinConstants.MAX_AGENT_STEPS) {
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

        val timeoutMs = if (name in setOf("web_search", "analyze_webpage", "get_weather", "get_news")) {
            15_000L
        } else {
            CailinConstants.TOOL_TIMEOUT_MS
        }
        val result = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.IO) {
                execute(name, args, onVoiceSwitchRequested)
            }
        } ?: error("timeout", "Tool timed out.")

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
        "read_screen" -> screenActions.readScreen(args.str("mode", "summary"))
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
            clearFirst = args.bool("clear_first", false),
            userConfirmed = args.bool("user_confirmed", false)
        )
        "scroll" -> screenActions.scroll(
            direction = args.str("direction", "down"),
            amount = args.double("amount", 0.6)
        )
        "swipe" -> screenActions.swipe(
            startXPct = args.double("start_x", 50.0),
            startYPct = args.double("start_y", 75.0),
            endXPct = args.double("end_x", 50.0),
            endYPct = args.double("end_y", 25.0),
            durationMs = args.int("duration_ms", 260)
        )
        "press_key" -> screenActions.pressKey(
            key = args.str("key"),
            userConfirmed = args.bool("user_confirmed", false)
        )
        "wait" -> screenActions.waitMs(args.int("ms", 500).toLong())
        "open_app" -> directTools.openApp(args.str("app_name"))
        "list_apps" -> directTools.listApps(args.str("query"))
        "open_url" -> directTools.openUrl(args.str("url"))
        "search_web" -> directTools.searchWeb(args.str("query"))
        "open_settings" -> directTools.openSettings(args.str("section"))
        "get_device_status" -> directTools.getDeviceStatus()
        "set_ringer_mode" -> directTools.setRingerMode(
            mode = args.str("mode"),
            userConfirmed = args.bool("user_confirmed", false)
        )
        "set_brightness" -> directTools.setBrightness(
            percent = if (args.has("percent") && !args.get("percent").isJsonNull) args.int("percent", 50) else null,
            auto = if (args.has("auto") && !args.get("auto").isJsonNull) args.bool("auto", false) else null,
            userConfirmed = args.bool("user_confirmed", false)
        )
        "unlock_device" -> directTools.unlockDevice()
        "wake_screen" -> directTools.wakeScreen(args.str("mode", "show_lockscreen"))
        "take_screenshot" -> directTools.takeScreenshot()
        "open_camera" -> directTools.openCamera(args.str("mode", "photo"))
        "set_ai_call_screening" -> directTools.setAiCallScreening(
            enabled = args.bool("enabled", true),
            customInstructions = args.str("custom_instructions")
        )
        "get_screened_calls" -> directTools.getScreenedCalls(
            limit = args.int("limit", 8),
            query = args.str("query"),
            onlyUnread = args.bool("only_unread", false)
        )
        "send_call_quick_reply" -> directTools.sendCallQuickReply(args.str("text"))
        "takeover_screened_call" -> directTools.takeoverScreenedCall()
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
        "send_sms" -> directTools.sendSms(
            recipient = args.str("recipient"),
            message = args.str("message"),
            userConfirmed = args.bool("user_confirmed", false)
        )
        "set_voice" -> directTools.setVoice(args.str("name"), onVoiceSwitchRequested)
        "set_gemini_model" -> directTools.setGeminiModel(args.str("target", "fast"), args.str("model"))
        "save_memory" -> directTools.saveMemory(args.str("fact"), args.str("category", "general"))
        "forget_memory" -> directTools.forgetMemory(args.str("query"))
        "set_private_mode" -> directTools.setPrivateMode(args.bool("enabled", true))
        "run_custom_command" -> directTools.runCustomCommand(args.str("trigger"))
        "search_memories" -> directTools.searchMemories(args.str("query"))
        "web_search" -> directTools.webSearchLive(args.str("query"))
        "analyze_webpage" -> directTools.analyzeWebpage(args.str("url"), args.str("question"))
        "get_weather" -> directTools.getWeather(args.str("city"))
        "get_news" -> directTools.getNews(args.str("topic"))
        "create_reminder" -> directTools.createReminder(
            title = args.str("title"),
            delayMinutes = args.int("delay_minutes", 5).toLong()
        )
        "list_reminders" -> directTools.listReminders()
        "complete_reminder" -> directTools.completeReminder(args.str("id"))
        "get_notifications" -> directTools.getNotifications()
        "read_clipboard" -> directTools.readClipboard()
        "search_files" -> directTools.searchFiles(args.str("query"))
        "run_workflow" -> directTools.runWorkflow(args.str("name"))
        "get_call_state" -> directTools.getCallState()
        "answer_call" -> directTools.answerCall()
        "reject_call" -> directTools.rejectCall(args.bool("user_confirmed", false))
        "end_call" -> directTools.endCall(args.bool("user_confirmed", false))
        "set_call_speaker" -> directTools.setCallSpeaker(args.bool("on", false))
        "set_call_mute" -> directTools.setCallMute(args.bool("muted", false))
        "hold_call" -> directTools.holdCall()
        "resume_call" -> directTools.resumeCall()
        "search_contacts" -> directTools.searchContacts(args.str("query"))
        "open_contacts" -> directTools.openContacts()
        "create_note" -> directTools.createNote(args.str("content"), args.str("title"))
        "list_notes" -> directTools.listNotes()
        "check_calendar" -> directTools.checkCalendar(args.int("hours_ahead", 48))
        "calculate" -> directTools.calculate(args.str("expression"))
        "prepare_message_draft" -> directTools.prepareMessageDraft(args.str("recipient"), args.str("message"))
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
            "swipe" -> "$name:${args.double("start_x", 0.0)}:${args.double("start_y", 0.0)}"
            "press_key" -> "$name:${args.str("key")}"
            "open_app" -> "$name:${args.str("app_name")}"
            else -> ""
        }
    }

    private fun record(tool: String, ok: Boolean) {
        if (securityStore.current().privateMode) return
        synchronized(historyLock) {
            if (history.size >= CailinConstants.MAX_TOOL_HISTORY) {
                history.removeFirst()
            }
            history.addLast(ToolAuditEntry(System.currentTimeMillis(), tool, ok))
        }
    }

    fun clearHistory() {
        synchronized(historyLock) {
            history.clear()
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
