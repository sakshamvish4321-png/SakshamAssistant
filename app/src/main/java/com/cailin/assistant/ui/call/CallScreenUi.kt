package com.cailin.assistant.ui.call

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cailin.assistant.assistant.AssistantTaskRequest
import com.cailin.assistant.assistant.AssistantTaskStatus
import com.cailin.assistant.assistant.CalculatorEngine
import com.cailin.assistant.assistant.CalendarEventItem
import com.cailin.assistant.assistant.CallNoteItem
import com.cailin.assistant.assistant.MessageDraft
import com.cailin.assistant.call.ActiveCallSnapshot
import com.cailin.assistant.call.CallAudioRoute
import com.cailin.assistant.call.CallControlMode
import com.cailin.assistant.call.CallPhase
import com.cailin.assistant.call.ContactMatch
import com.cailin.assistant.call.DuringCallVoicePolicy
import com.cailin.assistant.callscreening.AiCallScreeningSettings
import com.cailin.assistant.callscreening.LiveScreeningSessionState
import com.cailin.assistant.callscreening.Phase0TestEvent
import com.cailin.assistant.callscreening.ScreenedCallRecord
import com.cailin.assistant.service.CapturedNotification
import com.cailin.assistant.system.ReminderItem
import com.cailin.assistant.ui.orb.CailinOrb
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.ui.settings.ChipSelectorRow
import com.cailin.assistant.ui.settings.Hairline
import com.cailin.assistant.ui.settings.MinimalInputField
import com.cailin.assistant.ui.settings.SectionLabel
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassBackground
import com.cailin.assistant.ui.theme.waterGlassPill

private enum class DuringCallTab(val label: String) {
    TASKS("tasks"),
    NOTES("notes"),
    REMINDERS("reminders"),
    CONTACTS("contacts"),
    TOOLS("tools")
}

/**
 * Premium Cailin Call Screen & Embedded During-Call Assistant UI.
 * Maintains Cailin's monochrome/accent palette, monospace telemetry, and Sakura Orb identity.
 */
@Composable
fun CallScreenUi(
    callSnapshot: ActiveCallSnapshot,
    controlMode: CallControlMode,
    isDefaultDialer: Boolean,
    voicePolicy: DuringCallVoicePolicy,
    hasOverlayPermission: Boolean,
    notes: List<CallNoteItem>,
    reminders: List<ReminderItem>,
    drafts: List<MessageDraft>,
    tasks: List<AssistantTaskRequest>,
    notifications: List<CapturedNotification>,
    calendarEvents: List<CalendarEventItem>,
    contactResults: List<ContactMatch>,
    statusBanner: String,
    initialOpenAssistant: Boolean = false,
    initialOpenAiScreening: Boolean = false,
    screeningSettings: AiCallScreeningSettings = AiCallScreeningSettings(),
    liveScreeningState: LiveScreeningSessionState = LiveScreeningSessionState(),
    screenedRecords: List<ScreenedCallRecord> = emptyList(),
    phase0Events: List<Phase0TestEvent> = emptyList(),
    hasScreeningRole: Boolean = false,
    isOnline: Boolean = true,
    screeningHealthStatus: String = "",
    onRequestScreeningRole: () -> Unit = {},
    onToggleScreeningEnabled: (Boolean) -> Unit = {},
    onUpdateScreeningSettings: ((AiCallScreeningSettings) -> AiCallScreeningSettings) -> Unit = {},
    onTestScreeningHealth: () -> Unit = {},
    onSendScreeningQuickReply: (String) -> Unit = {},
    onRequestScreeningTakeover: () -> Unit = {},
    onEndScreeningCall: () -> Unit = {},
    onStartScreeningDemo: (String) -> Unit = {},
    onDeleteScreenedRecord: (String) -> Unit = {},
    onDeleteAllScreenedRecords: () -> Unit = {},
    onMarkScreenedRead: () -> Unit = {},
    onAnswer: () -> Unit,
    onReject: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleHold: () -> Unit,
    onRequestDefaultDialer: () -> Unit,
    onStartFloatingAssistant: () -> Unit,
    onAddNote: (String) -> Unit,
    onAddReminder: (String, Long) -> Unit,
    onSearchContacts: (String) -> Unit,
    onCallNumber: (String, String) -> Unit,
    onPrepareDraft: (String, String) -> Unit,
    onOpenDraftInSms: (String) -> Unit,
    onRefreshCalendar: () -> Unit,
    onApproveTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onRunAssistantCommand: (String) -> Unit,
    onBack: () -> Unit,
    initialDialNumber: String = ""
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var assistantExpanded by remember(initialOpenAssistant) { mutableStateOf(initialOpenAssistant) }
    var selectedTab by remember { mutableStateOf(DuringCallTab.TASKS) }
    var aiScreeningMode by remember(initialOpenAiScreening, liveScreeningState.isLive) {
        mutableStateOf(initialOpenAiScreening || liveScreeningState.isLive)
    }
    var quickDialInput by remember(initialDialNumber) { mutableStateOf(initialDialNumber) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .waterGlassBackground()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        // Pixel Water-Glass Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (aiScreeningMode) "Cailin Call Screen" else "Cailin Calling",
                style = CailinTextStyles.pixelTitle,
                color = palette.foreground
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!aiScreeningMode) {
                    Box(
                        modifier = Modifier
                            .waterGlassPill(highlight = assistantExpanded)
                            .clickable { assistantExpanded = !assistantExpanded }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (assistantExpanded) "Hide Assist" else "Assist",
                            style = CailinTextStyles.statusMono,
                            color = palette.accent
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .waterGlassPill()
                        .clickable { onBack() }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Close",
                        style = CailinTextStyles.actionMono,
                        color = palette.foreground
                    )
                }
            }
        }

        // Top-level switch between AI Unknown-Call Screening and Dialer/During-Call Assistant
        ChipSelectorRow(
            options = listOf("ai call screening", "dialer & during-call"),
            selected = if (aiScreeningMode) "ai call screening" else "dialer & during-call",
            onSelect = { chosen ->
                aiScreeningMode = chosen == "ai call screening"
            }
        )
        Spacer(modifier = Modifier.height(14.dp))

        if (aiScreeningMode) {
            AiCallScreeningPanel(
                settings = screeningSettings,
                liveState = liveScreeningState,
                records = screenedRecords,
                phase0Events = phase0Events,
                hasScreeningRole = hasScreeningRole,
                isOnline = isOnline,
                healthCheckStatus = screeningHealthStatus,
                onRequestScreeningRole = onRequestScreeningRole,
                onToggleEnabled = onToggleScreeningEnabled,
                onUpdateSettings = onUpdateScreeningSettings,
                onTestBackendHealth = onTestScreeningHealth,
                onSendQuickReply = onSendScreeningQuickReply,
                onRequestTakeover = onRequestScreeningTakeover,
                onEndScreening = onEndScreeningCall,
                onStartDemo = onStartScreeningDemo,
                onDeleteRecord = onDeleteScreenedRecord,
                onDeleteAllRecords = onDeleteAllScreenedRecords,
                onMarkAllRead = onMarkScreenedRead
            )
            Spacer(modifier = Modifier.height(36.dp))
            return@Column
        }

        // Default Dialer prompt banner (explicit approval only)
        if (!isDefaultDialer) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(shape = RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "mode: ${controlMode.label}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                Text(
                    text = "Set Cailin as your Default Dialer for full InCallService controls (hold, audio route, mute, custom call screen).",
                    style = CailinTextStyles.body,
                    color = palette.foreground
                )
                Text(
                    text = "enable default dialer ->",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onRequestDefaultDialer() }
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Caller & Call State Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(
                    shape = RoundedCornerShape(20.dp),
                    highlight = callSnapshot.phase.isOngoingOrRinging()
                )
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CailinOrb(
                state = when (callSnapshot.phase) {
                    CallPhase.INCOMING -> OrbState.LISTENING
                    CallPhase.ACTIVE -> OrbState.SPEAKING
                    CallPhase.DIALING -> OrbState.THINKING
                    else -> OrbState.STANDBY
                },
                audioLevel = if (callSnapshot.phase == CallPhase.ACTIVE && !callSnapshot.isMuted) 0.35f else 0.08f,
                pulseEnabled = callSnapshot.phase.isOngoingOrRinging(),
                modifier = Modifier.size(84.dp)
            )

            Text(
                text = callSnapshot.bestCallerTitle(),
                style = CailinTextStyles.rowTitle.copy(fontSize = 22.sp),
                color = palette.foreground,
                textAlign = TextAlign.Center
            )

            if (callSnapshot.phoneNumber.isNotBlank() && callSnapshot.phoneNumber != callSnapshot.displayName) {
                Text(
                    text = callSnapshot.phoneNumber,
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
            }

            val phaseText = when (callSnapshot.phase) {
                CallPhase.IDLE -> "no active call"
                CallPhase.INCOMING -> "incoming call"
                CallPhase.DIALING -> "dialing..."
                CallPhase.ACTIVE -> "active · ${callSnapshot.formattedDuration()}"
                CallPhase.ON_HOLD -> "on hold · ${callSnapshot.formattedDuration()}"
                CallPhase.DISCONNECTED -> callSnapshot.disconnectReason.ifBlank { "call ended" }
            }
            Text(
                text = phaseText,
                style = CailinTextStyles.statusMono,
                color = if (callSnapshot.phase.isOngoingOrRinging()) palette.accent else palette.secondary
            )

            Text(
                text = "audio safety: ${voicePolicy.label} · call audio never recorded",
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                textAlign = TextAlign.Center
            )
        }

        if (statusBanner.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = statusBanner,
                style = CailinTextStyles.statusMono,
                color = palette.accent,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Call Control Buttons
        if (callSnapshot.phase == CallPhase.INCOMING) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CallActionPill(
                    label = "answer",
                    highlight = true,
                    modifier = Modifier.weight(1f),
                    onClick = onAnswer
                )
                CallActionPill(
                    label = "reject",
                    highlight = false,
                    modifier = Modifier.weight(1f),
                    onClick = onReject
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CallActionPill(
                label = if (callSnapshot.isMuted) "unmute" else "mute",
                highlight = callSnapshot.isMuted,
                modifier = Modifier.weight(1f),
                onClick = onToggleMute
            )
            CallActionPill(
                label = if (callSnapshot.audioRoute == CallAudioRoute.SPEAKER) "speaker:on" else "speaker",
                highlight = callSnapshot.audioRoute == CallAudioRoute.SPEAKER,
                modifier = Modifier.weight(1f),
                onClick = onToggleSpeaker
            )
            if (callSnapshot.supportsHold || isDefaultDialer) {
                CallActionPill(
                    label = if (callSnapshot.phase == CallPhase.ON_HOLD) "resume" else "hold",
                    highlight = callSnapshot.phase == CallPhase.ON_HOLD,
                    modifier = Modifier.weight(1f),
                    onClick = onToggleHold
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (callSnapshot.phase == CallPhase.ACTIVE ||
                callSnapshot.phase == CallPhase.DIALING ||
                callSnapshot.phase == CallPhase.ON_HOLD
            ) {
                CallActionPill(
                    label = "end call",
                    highlight = true,
                    modifier = Modifier.weight(1f),
                    onClick = onEndCall
                )
            }
            CallActionPill(
                label = if (assistantExpanded) "assistant:open" else "during-call assistant",
                highlight = assistantExpanded,
                modifier = Modifier.weight(1f),
                onClick = { assistantExpanded = !assistantExpanded }
            )
        }

        if (hasOverlayPermission) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "launch compact floating assistant pill",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onStartFloatingAssistant() }
                    .padding(vertical = 6.dp),
                textAlign = TextAlign.Center
            )
        }

        // Quick Pixel Dialer & Contact Search Card when idle
        if (!callSnapshot.phase.isOngoingOrRinging()) {
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Quick Dial & Contact Search", style = CailinTextStyles.pixelSection, color = palette.accent)
                MinimalInputField(
                    value = quickDialInput,
                    onValueChange = {
                        quickDialInput = it
                        if (it.isNotBlank()) onSearchContacts(it)
                    },
                    placeholder = "Enter phone number or contact name..."
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Box(
                        modifier = Modifier
                            .waterGlassPill(highlight = quickDialInput.isNotBlank())
                            .clickable(enabled = quickDialInput.isNotBlank()) {
                                val target = quickDialInput.trim()
                                val contactMatch = contactResults.firstOrNull {
                                    it.displayName.equals(target, ignoreCase = true) ||
                                        it.phoneNumber == target
                                } ?: contactResults.firstOrNull()
                                if (target.any { it.isDigit() } && target.none { it.isLetter() }) {
                                    onCallNumber(target, target)
                                } else if (contactMatch != null) {
                                    onCallNumber(contactMatch.phoneNumber, contactMatch.displayName)
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 9.dp)
                    ) {
                        Text("Call via Cailin", style = CailinTextStyles.actionMono, color = palette.accent)
                    }
                }
                if (quickDialInput.isNotBlank() && contactResults.isNotEmpty()) {
                    contactResults.take(4).forEach { match ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onCallNumber(match.phoneNumber, match.displayName) }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(match.displayName, style = CailinTextStyles.body, color = palette.foreground)
                                Text("${match.phoneNumber} (${match.phoneTypeLabel})", style = CailinTextStyles.statusMono, color = palette.secondary)
                            }
                            Text("Call", style = CailinTextStyles.actionMono, color = palette.accent)
                        }
                    }
                }
            }
        }

        // Embedded Silent During-Call Assistant Panel
        if (assistantExpanded) {
            Spacer(modifier = Modifier.height(14.dp))
            Hairline(hairline)
            DuringCallAssistantPanel(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
                notes = notes,
                reminders = reminders,
                drafts = drafts,
                tasks = tasks,
                notifications = notifications,
                calendarEvents = calendarEvents,
                contactResults = contactResults,
                onAddNote = onAddNote,
                onAddReminder = onAddReminder,
                onSearchContacts = onSearchContacts,
                onCallNumber = onCallNumber,
                onPrepareDraft = onPrepareDraft,
                onOpenDraftInSms = onOpenDraftInSms,
                onRefreshCalendar = onRefreshCalendar,
                onApproveTask = onApproveTask,
                onCancelTask = onCancelTask,
                onRetryTask = onRetryTask,
                onRunAssistantCommand = onRunAssistantCommand
            )
        }

        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
private fun CallActionPill(
    label: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalCailinPalette.current
    Box(
        modifier = modifier
            .liquidGlassSurface(shape = CircleShape, highlight = highlight)
            .clickable { onClick() }
            .padding(vertical = 13.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = CailinTextStyles.actionMono,
            color = if (highlight) palette.glowCyan else palette.foreground,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun DuringCallAssistantPanel(
    selectedTab: DuringCallTab,
    onSelectTab: (DuringCallTab) -> Unit,
    notes: List<CallNoteItem>,
    reminders: List<ReminderItem>,
    drafts: List<MessageDraft>,
    tasks: List<AssistantTaskRequest>,
    notifications: List<CapturedNotification>,
    calendarEvents: List<CalendarEventItem>,
    contactResults: List<ContactMatch>,
    onAddNote: (String) -> Unit,
    onAddReminder: (String, Long) -> Unit,
    onSearchContacts: (String) -> Unit,
    onCallNumber: (String, String) -> Unit,
    onPrepareDraft: (String, String) -> Unit,
    onOpenDraftInSms: (String) -> Unit,
    onRefreshCalendar: () -> Unit,
    onApproveTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onRunAssistantCommand: (String) -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    var commandText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "during-call assistant (silent visual mode)",
            style = CailinTextStyles.statusMono,
            color = palette.accent
        )

        // Silent command / Hinglish / English quick bar
        MinimalInputField(
            value = commandText,
            onValueChange = { commandText = it },
            placeholder = "type silent command: note likho / reminder / call / calc..."
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                text = "run task ->",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable {
                    if (commandText.isNotBlank()) {
                        onRunAssistantCommand(commandText)
                        commandText = ""
                    }
                }
            )
        }

        ChipSelectorRow(
            options = DuringCallTab.entries.map { it.label },
            selected = selectedTab.label,
            onSelect = { lbl -> onSelectTab(DuringCallTab.entries.first { it.label == lbl }) }
        )

        when (selectedTab) {
            DuringCallTab.TASKS -> {
                SectionLabel("during-call task queue (${tasks.size})")
                if (tasks.isEmpty()) {
                    Text("no queued tasks", style = CailinTextStyles.body, color = palette.secondary)
                } else {
                    tasks.take(10).forEach { task ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(hairline, palette.divider, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(task.title, style = CailinTextStyles.body, color = palette.foreground)
                                Text("${task.status.label} ${task.progressPct}%", style = CailinTextStyles.statusMono, color = palette.accent)
                            }
                            if (task.resultMessage.isNotBlank()) {
                                Text(task.resultMessage, style = CailinTextStyles.statusMono, color = palette.secondary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (task.status == AssistantTaskStatus.AWAITING_APPROVAL) {
                                    Text("approve", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onApproveTask(task.id) })
                                    Text("cancel", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onCancelTask(task.id) })
                                } else if (task.status == AssistantTaskStatus.QUEUED || task.status == AssistantTaskStatus.RUNNING) {
                                    Text("cancel", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onCancelTask(task.id) })
                                } else if (task.status == AssistantTaskStatus.FAILED) {
                                    Text("retry", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onRetryTask(task.id) })
                                }
                            }
                        }
                    }
                }
            }

            DuringCallTab.NOTES -> {
                var noteInput by remember { mutableStateOf("") }
                MinimalInputField(
                    value = noteInput,
                    onValueChange = { noteInput = it },
                    placeholder = "quick call note..."
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        text = "+ save note",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable {
                            if (noteInput.isNotBlank()) {
                                onAddNote(noteInput)
                                noteInput = ""
                            }
                        }
                    )
                }
                notes.take(8).forEach { n ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(n.title, style = CailinTextStyles.body, color = palette.foreground)
                        Text(
                            text = if (n.callerContext.isNotBlank()) "${n.content} · call: ${n.callerContext}" else n.content,
                            style = CailinTextStyles.statusMono,
                            color = palette.secondary
                        )
                    }
                    Hairline(hairline)
                }
            }

            DuringCallTab.REMINDERS -> {
                var remTitle by remember { mutableStateOf("") }
                var remMins by remember { mutableStateOf("15") }
                MinimalInputField(value = remTitle, onValueChange = { remTitle = it }, placeholder = "reminder text...")
                MinimalInputField(value = remMins, onValueChange = { remMins = it }, placeholder = "minutes (e.g. 15)")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        text = "+ save reminder",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable {
                            val mins = remMins.toLongOrNull()?.coerceAtLeast(1L) ?: 15L
                            if (remTitle.isNotBlank()) {
                                onAddReminder(remTitle, mins)
                                remTitle = ""
                            }
                        }
                    )
                }
                reminders.take(8).forEach { r ->
                    Text(
                        text = "• ${r.title} [${if (r.completed) "done" else "pending"}]",
                        style = CailinTextStyles.body,
                        color = palette.foreground
                    )
                }
            }

            DuringCallTab.CONTACTS -> {
                var query by remember { mutableStateOf("") }
                var draftTarget by remember { mutableStateOf("") }
                var draftBody by remember { mutableStateOf("") }
                MinimalInputField(value = query, onValueChange = { query = it; onSearchContacts(it) }, placeholder = "search contact name or number...")
                contactResults.take(6).forEach { c ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.displayName, style = CailinTextStyles.body, color = palette.foreground)
                            Text("${c.phoneNumber} (${c.phoneTypeLabel})", style = CailinTextStyles.statusMono, color = palette.secondary)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("draft", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable {
                                draftTarget = c.phoneNumber
                            })
                            Text("call", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable {
                                onCallNumber(c.phoneNumber, c.displayName)
                            })
                        }
                    }
                    Hairline(hairline)
                }
                SectionLabel("message draft (never auto-sends)")
                MinimalInputField(value = draftTarget, onValueChange = { draftTarget = it }, placeholder = "recipient")
                MinimalInputField(value = draftBody, onValueChange = { draftBody = it }, placeholder = "draft text")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        text = "save draft",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable {
                            if (draftTarget.isNotBlank() && draftBody.isNotBlank()) {
                                onPrepareDraft(draftTarget, draftBody)
                                draftBody = ""
                            }
                        }
                    )
                }
                drafts.take(4).forEach { d ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${d.recipientName}: ${d.body.take(40)}", style = CailinTextStyles.statusMono, color = palette.foreground)
                        Text("open sms", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onOpenDraftInSms(d.id) })
                    }
                }
            }

            DuringCallTab.TOOLS -> {
                var calcExpr by remember { mutableStateOf("") }
                var calcOut by remember { mutableStateOf("") }
                SectionLabel("during-call calculator")
                MinimalInputField(value = calcExpr, onValueChange = { calcExpr = it }, placeholder = "e.g. (1450 * 1.18) - 200")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (calcOut.isNotBlank()) "= $calcOut" else "", style = CailinTextStyles.rowTitle, color = palette.accent)
                    Text(
                        text = "calculate",
                        style = CailinTextStyles.actionMono,
                        color = palette.foreground,
                        modifier = Modifier.clickable {
                            val res = CalculatorEngine.evaluate(calcExpr)
                            calcOut = if (res.ok) res.formatted else res.error
                        }
                    )
                }
                Hairline(hairline)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SectionLabel("upcoming calendar (${calendarEvents.size})")
                    Text("refresh", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onRefreshCalendar() })
                }
                if (calendarEvents.isEmpty()) {
                    Text("no upcoming events or calendar permission off", style = CailinTextStyles.statusMono, color = palette.secondary)
                } else {
                    calendarEvents.take(5).forEach { ev ->
                        Text("${ev.formattedWindow()} · ${ev.title}", style = CailinTextStyles.body, color = palette.foreground)
                    }
                }
                Hairline(hairline)
                SectionLabel("recent notifications (${notifications.size})")
                if (notifications.isEmpty()) {
                    Text("no recent notifications", style = CailinTextStyles.statusMono, color = palette.secondary)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        notifications.take(5).forEach { n ->
                            Column(
                                modifier = Modifier
                                    .border(hairline, palette.divider, RoundedCornerShape(8.dp))
                                    .padding(8.dp)
                            ) {
                                Text(n.appLabel, style = CailinTextStyles.statusMono, color = palette.accent)
                                Text(n.title.ifBlank { n.text }, style = CailinTextStyles.body, color = palette.foreground)
                            }
                        }
                    }
                }
            }
        }
    }
}
