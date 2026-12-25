package com.cailin.assistant.agent

import com.cailin.assistant.ai.MultiLlmRouter
import com.cailin.assistant.tools.ToolDispatcher
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AgentRunStatus {
    IDLE,
    PLANNING,
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class AgentStepItem(
    val index: Int,
    val description: String,
    val toolName: String,
    val argsJson: String,
    val sensitive: Boolean = false,
    val status: String = "pending",
    val resultNote: String = ""
)

data class AgentExecutionState(
    val goal: String = "",
    val runStatus: AgentRunStatus = AgentRunStatus.IDLE,
    val steps: List<AgentStepItem> = emptyList(),
    val currentIndex: Int = 0,
    val pendingApprovalReason: String = "",
    val summary: String = ""
)

/**
 * Autonomous AI Agent supporting AI Task Planning, Multi-Step Execution,
 * Live Progress Tracking, Workflow Runs, and User Approval Before Sensitive Actions.
 */
class AutonomousAgentEngine(
    private val scope: CoroutineScope,
    private val router: MultiLlmRouter,
    private val toolDispatcher: ToolDispatcher
) {
    private val _state = MutableStateFlow(AgentExecutionState())
    val state: StateFlow<AgentExecutionState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var approvalDeferred: CompletableDeferred<Boolean>? = null

    fun startGoal(goal: String) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return
        cancel()
        activeJob = scope.launch(Dispatchers.IO) {
            _state.value = AgentExecutionState(
                goal = cleanGoal,
                runStatus = AgentRunStatus.PLANNING
            )
            val planned = planSteps(cleanGoal)
            if (planned.isEmpty()) {
                _state.value = _state.value.copy(
                    runStatus = AgentRunStatus.FAILED,
                    summary = "Could not generate an executable plan."
                )
                return@launch
            }
            executePlan(cleanGoal, planned)
        }
    }

    fun runWorkflow(workflow: SmartWorkflow) {
        cancel()
        activeJob = scope.launch(Dispatchers.IO) {
            val steps = workflow.steps.mapIndexed { idx, s ->
                AgentStepItem(
                    index = idx,
                    description = s.description,
                    toolName = s.toolName,
                    argsJson = s.argsJson,
                    sensitive = isSensitiveTool(s.toolName)
                )
            }
            executePlan(workflow.name, steps)
        }
    }

    fun approvePendingStep(approved: Boolean) {
        approvalDeferred?.complete(approved)
    }

    fun cancel() {
        approvalDeferred?.complete(false)
        approvalDeferred = null
        activeJob?.cancel()
        activeJob = null
        if (_state.value.runStatus == AgentRunStatus.PLANNING ||
            _state.value.runStatus == AgentRunStatus.RUNNING ||
            _state.value.runStatus == AgentRunStatus.AWAITING_APPROVAL
        ) {
            _state.value = _state.value.copy(
                runStatus = AgentRunStatus.CANCELLED,
                summary = "Task cancelled by user."
            )
        }
    }

    private suspend fun executePlan(goal: String, initialSteps: List<AgentStepItem>) {
        val steps = initialSteps.toMutableList()
        _state.value = AgentExecutionState(
            goal = goal,
            runStatus = AgentRunStatus.RUNNING,
            steps = steps.toList(),
            currentIndex = 0
        )

        for (i in steps.indices) {
            val step = steps[i]
            steps[i] = step.copy(status = "running")
            _state.value = _state.value.copy(steps = steps.toList(), currentIndex = i)

            if (step.sensitive) {
                val deferred = CompletableDeferred<Boolean>()
                approvalDeferred = deferred
                _state.value = _state.value.copy(
                    runStatus = AgentRunStatus.AWAITING_APPROVAL,
                    pendingApprovalReason = "Approve sensitive step: ${step.description} (${step.toolName})?"
                )
                val approved = deferred.await()
                approvalDeferred = null
                if (!approved) {
                    steps[i] = step.copy(status = "skipped", resultNote = "Denied by user")
                    _state.value = _state.value.copy(
                        runStatus = AgentRunStatus.CANCELLED,
                        steps = steps.toList(),
                        pendingApprovalReason = "",
                        summary = "Stopped at sensitive action '${step.description}'."
                    )
                    return
                }
                _state.value = _state.value.copy(
                    runStatus = AgentRunStatus.RUNNING,
                    pendingApprovalReason = ""
                )
            }

            val output = runSingleStep(step)
            steps[i] = step.copy(
                status = if (output.first) "done" else "failed",
                resultNote = output.second
            )
            _state.value = _state.value.copy(steps = steps.toList())
        }

        val doneCount = steps.count { it.status == "done" }
        _state.value = _state.value.copy(
            runStatus = AgentRunStatus.COMPLETED,
            summary = "Completed $doneCount/${steps.size} steps for: $goal"
        )
    }

    private suspend fun runSingleStep(step: AgentStepItem): Pair<Boolean, String> {
        if (step.toolName == "ai_reason") {
            val reply = router.generate(
                prompt = step.description,
                systemPrompt = "Complete this planning subtask concisely."
            )
            return reply.ok to (if (reply.ok) reply.text.take(220) else reply.error)
        }

        val argsObj = runCatching {
            JsonParser.parseString(step.argsJson).asJsonObject
        }.getOrElse { JsonObject() }
        if (step.sensitive && !argsObj.has("user_confirmed")) {
            argsObj.addProperty("user_confirmed", true)
        }
        val res = toolDispatcher.dispatch(step.toolName, argsObj) {}
        val ok = res.get("ok")?.asBoolean == true
        val msg = res.get("message")?.asString
            ?: res.get("summary")?.asString
            ?: res.get("hint")?.asString
            ?: if (ok) "ok" else "failed"
        return ok to msg.take(180)
    }

    private suspend fun planSteps(goal: String): List<AgentStepItem> {
        val plannerPrompt = """
Break down this Android assistant goal into 2 to 5 concrete steps as a pure JSON array.
Available tools: web_search, get_weather, get_news, analyze_webpage, open_app, open_url, search_web, set_ringer_mode, set_brightness, set_volume, set_flashlight, set_alarm, set_timer, create_reminder, call_contact, send_sms, get_device_status, get_notifications, ai_reason.
Each item must have: {"description":"...","tool":"...","args":{...}}
Return ONLY valid JSON array, no markdown fences.
Goal: $goal
        """.trimIndent()

        val reply = router.generate(
            prompt = plannerPrompt,
            systemPrompt = "You are a strict JSON task planner for an Android assistant.",
            forceReasoning = true
        )
        if (!reply.ok) {
            return listOf(
                AgentStepItem(0, goal, "ai_reason", "{}", sensitive = false)
            )
        }

        val parsed = runCatching {
            val clean = reply.text
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = clean.indexOf('[')
            val end = clean.lastIndexOf(']')
            val jsonSlice = if (start >= 0 && end > start) clean.substring(start, end + 1) else clean
            val arr = JsonParser.parseString(jsonSlice).asJsonArray
            arr.mapIndexedNotNull { idx, el ->
                if (!el.isJsonObject) return@mapIndexedNotNull null
                val obj = el.asJsonObject
                val desc = obj.get("description")?.asString?.trim().orEmpty()
                val tool = obj.get("tool")?.asString?.trim().orEmpty().ifEmpty { "ai_reason" }
                val args = if (obj.has("args") && obj.get("args").isJsonObject) {
                    obj.getAsJsonObject("args").toString()
                } else {
                    "{}"
                }
                if (desc.isEmpty()) null else AgentStepItem(idx, desc, tool, args, isSensitiveTool(tool))
            }.take(6)
        }.getOrDefault(emptyList())

        return parsed.ifEmpty {
            listOf(AgentStepItem(0, goal, "ai_reason", "{}", sensitive = false))
        }
    }

    private fun isSensitiveTool(name: String): Boolean = name in setOf(
        "call_contact", "send_sms", "tap", "press_key", "set_ringer_mode", "set_brightness"
    )
}
