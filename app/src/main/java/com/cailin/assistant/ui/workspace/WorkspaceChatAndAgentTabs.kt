package com.cailin.assistant.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.agent.AgentExecutionState
import com.cailin.assistant.agent.AgentRunStatus
import com.cailin.assistant.agent.ScheduledAiTask
import com.cailin.assistant.agent.SmartWorkflow
import com.cailin.assistant.data.ChatMessage
import com.cailin.assistant.multimodal.ProcessedAttachment
import com.cailin.assistant.system.ReminderItem
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette

@Composable
fun WorkspaceChatTab(
    messages: List<ChatMessage>,
    summary: String,
    attachments: List<ProcessedAttachment>,
    suggestions: List<String>,
    reasoningMode: Boolean,
    busy: Boolean,
    statusNote: String,
    onToggleReasoning: () -> Unit,
    onPickFiles: () -> Unit,
    onOpenCamera: () -> Unit,
    onAttachClipboard: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onSendPrompt: (String) -> Unit,
    onClearChat: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var input by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (reasoningMode) "reasoning:on" else "reasoning:off",
                style = CailinTextStyles.statusMono,
                color = if (reasoningMode) palette.accent else palette.secondary,
                modifier = Modifier.clickable { onToggleReasoning() }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("+files", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onPickFiles() })
                Text("camera", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onOpenCamera() })
                Text("clip", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onAttachClipboard() })
                Text("clear", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onClearChat() })
            }
        }
        Hairline(hairline)

        if (attachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                attachments.forEachIndexed { idx, att ->
                    Text(
                        text = "[${att.displayName} ×]",
                        style = CailinTextStyles.statusMono,
                        color = palette.accent,
                        modifier = Modifier.clickable { onRemoveAttachment(idx) }
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (summary.isNotBlank()) {
                Text(
                    text = "context summary: $summary",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
            }
            if (messages.isEmpty()) {
                Text(
                    text = "ask cailin anything, attach images/pdfs/audio/video, or use live camera.",
                    style = CailinTextStyles.body,
                    color = palette.secondary
                )
            } else {
                messages.forEach { msg ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${msg.role} · ${msg.source}",
                            style = CailinTextStyles.statusMono,
                            color = if (msg.role == "user") palette.accent else palette.secondary
                        )
                        Text(
                            text = msg.text,
                            style = CailinTextStyles.body,
                            color = palette.foreground
                        )
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(hairline).background(palette.divider))
                }
            }
            if (busy) {
                Text("thinking...", style = CailinTextStyles.statusMono, color = palette.accent)
            } else if (statusNote.isNotBlank()) {
                Text(statusNote, style = CailinTextStyles.statusMono, color = palette.secondary)
            }
        }

        if (suggestions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                suggestions.forEach { sug ->
                    Text(
                        text = "> $sug",
                        style = CailinTextStyles.statusMono,
                        color = palette.secondary,
                        modifier = Modifier.clickable { onSendPrompt(sug) }
                    )
                }
            }
        }

        MinimalInputField(
            value = input,
            onValueChange = { input = it },
            placeholder = "message cailin..."
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = if (busy) "running..." else "send",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (!busy && (input.isNotBlank() || attachments.isNotEmpty())) {
                        val txt = input
                        input = ""
                        onSendPrompt(txt.ifBlank { "Analyze the attached files." })
                    }
                }
            )
        }
    }
}

@Composable
fun WorkspaceAgentTab(
    agentState: AgentExecutionState,
    workflows: List<SmartWorkflow>,
    scheduledTasks: List<ScheduledAiTask>,
    reminders: List<ReminderItem>,
    onStartGoal: (String) -> Unit,
    onApproveStep: (Boolean) -> Unit,
    onCancelAgent: () -> Unit,
    onRunWorkflow: (SmartWorkflow) -> Unit,
    onScheduleTask: (String, String, Long, Long) -> Unit,
    onCancelScheduledTask: (String) -> Unit,
    onAddReminder: (String, Long) -> Unit,
    onCompleteReminder: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var goalInput by remember { mutableStateOf("") }
    var taskTitle by remember { mutableStateOf("") }
    var taskPrompt by remember { mutableStateOf("") }
    var taskMins by remember { mutableStateOf("60") }
    var remTitle by remember { mutableStateOf("") }
    var remMins by remember { mutableStateOf("15") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        SectionLabel("autonomous goal planner")
        MinimalInputField(value = goalInput, onValueChange = { goalInput = it }, placeholder = "e.g. check weather in delhi and set morning reminder")
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "status: ${agentState.runStatus.name.lowercase()}",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("cancel", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onCancelAgent() })
                Text(
                    "plan & run",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable {
                        if (goalInput.isNotBlank()) {
                            onStartGoal(goalInput)
                            goalInput = ""
                        }
                    }
                )
            }
        }

        if (agentState.runStatus == AgentRunStatus.AWAITING_APPROVAL) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(agentState.pendingApprovalReason, style = CailinTextStyles.body, color = palette.accent)
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(top = 6.dp)) {
                Text("approve", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onApproveStep(true) })
                Text("deny", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onApproveStep(false) })
            }
        }

        agentState.steps.forEach { step ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${step.index + 1}. ${step.description}", style = CailinTextStyles.body, color = palette.foreground)
                    if (step.resultNote.isNotBlank()) {
                        Text(step.resultNote, style = CailinTextStyles.statusMono, color = palette.secondary)
                    }
                }
                Text(step.status, style = CailinTextStyles.statusMono, color = palette.accent)
            }
        }
        if (agentState.summary.isNotBlank()) {
            Text(agentState.summary, style = CailinTextStyles.statusMono, color = palette.foreground, modifier = Modifier.padding(top = 6.dp))
        }
        Hairline(hairline)

        SectionLabel("smart workflows")
        workflows.forEach { wf ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(wf.name, style = CailinTextStyles.body, color = palette.foreground)
                    Text("${wf.steps.size} steps · '${wf.trigger}'", style = CailinTextStyles.statusMono, color = palette.secondary)
                }
                Text("run", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onRunWorkflow(wf) })
            }
        }
        Hairline(hairline)

        SectionLabel("scheduled ai tasks (${scheduledTasks.size})")
        MinimalInputField(value = taskTitle, onValueChange = { taskTitle = it }, placeholder = "task title")
        MinimalInputField(value = taskPrompt, onValueChange = { taskPrompt = it }, placeholder = "ai prompt to run in background")
        MinimalInputField(value = taskMins, onValueChange = { taskMins = it }, placeholder = "interval minutes (15+ periodic, <15 one-shot)")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Text(
                "+ schedule task",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    val m = taskMins.toLongOrNull() ?: 60L
                    if (taskTitle.isNotBlank() && taskPrompt.isNotBlank()) {
                        onScheduleTask(taskTitle, taskPrompt, if (m >= 15L) m else 0L, m.coerceAtLeast(1L))
                        taskTitle = ""; taskPrompt = ""
                    }
                }
            )
        }
        scheduledTasks.forEach { t ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(t.title, style = CailinTextStyles.body, color = palette.foreground)
                    if (t.lastRunSummary.isNotBlank()) {
                        Text(t.lastRunSummary, style = CailinTextStyles.statusMono, color = palette.secondary)
                    }
                }
                Text("cancel", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onCancelScheduledTask(t.id) })
            }
        }
        Hairline(hairline)

        SectionLabel("reminders (${reminders.size})")
        MinimalInputField(value = remTitle, onValueChange = { remTitle = it }, placeholder = "reminder text")
        MinimalInputField(value = remMins, onValueChange = { remMins = it }, placeholder = "in how many minutes")
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Text(
                "+ add reminder",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (remTitle.isNotBlank()) {
                        onAddReminder(remTitle, (remMins.toLongOrNull() ?: 15L).coerceAtLeast(1L))
                        remTitle = ""
                    }
                }
            )
        }
        reminders.forEach { r ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(r.title, style = CailinTextStyles.body, color = if (r.completed) palette.secondary else palette.foreground)
                Text(
                    if (r.completed) "done" else "mark done",
                    style = CailinTextStyles.actionMono,
                    color = if (r.completed) palette.secondary else palette.accent,
                    modifier = Modifier.clickable { if (!r.completed) onCompleteReminder(r.id) }
                )
            }
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}
