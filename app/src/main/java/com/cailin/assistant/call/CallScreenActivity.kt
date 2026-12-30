package com.cailin.assistant.call

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.cailin.assistant.assistant.AssistantTaskRequest
import com.cailin.assistant.assistant.CalendarEventItem
import com.cailin.assistant.assistant.CalendarHelper
import com.cailin.assistant.assistant.DuringCallTaskType
import com.cailin.assistant.callscreening.CailinCallScreeningService
import com.cailin.assistant.service.CailinController
import com.cailin.assistant.service.CailinNotificationListener
import com.cailin.assistant.ui.call.CallScreenUi
import com.cailin.assistant.ui.theme.CailinTheme

/**
 * Dedicated Cailin Call Screen & Dialer Activity.
 * Handles incoming/active calls over the lock screen when approved as Default Dialer
 * or launched from Cailin's Call Assistant mode, plus ACTION_DIAL intents.
 */
class CallScreenActivity : ComponentActivity() {

    private lateinit var controller: CailinController
    private var dialerPrefillNumber = mutableStateOf("")

    private val defaultDialerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        controller.callStateManager.refreshDefaultDialerStatus()
    }

    private var hasScreeningRoleState = mutableStateOf(false)

    private val screeningRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasScreeningRoleState.value = CailinCallScreeningService.isCallScreeningRoleHeld(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = CailinController.get(this)
        hasScreeningRoleState.value = CailinCallScreeningService.isCallScreeningRoleHeld(this)
        applyCallScreenFlags()
        handleIncomingIntent(intent)

        val initialOpenAssist = intent?.getBooleanExtra(EXTRA_OPEN_ASSISTANT, false) == true
        val initialOpenAiScreening = intent?.getBooleanExtra(EXTRA_OPEN_AI_SCREENING, false) == true

        setContent {
            val darkTheme by controller.preferences.darkTheme.collectAsState()
            val personalization by controller.personalizationStore.settings.collectAsState()
            val callSnapshot by controller.callStateManager.callSnapshot.collectAsState()
            val isDefaultDialer by controller.callStateManager.isDefaultDialer.collectAsState()
            val controlState by controller.accessibilityStateManager.controlState.collectAsState()
            val notes by controller.callNotesStore.notes.collectAsState()
            val reminders by controller.reminderStore.reminders.collectAsState()
            val drafts by controller.messageDraftStore.drafts.collectAsState()
            val tasks by controller.duringCallTaskEngine.tasks.collectAsState()
            val statusText by controller.statusText.collectAsState()
            val screeningSettings by controller.aiCallScreeningStore.settings.collectAsState()
            val liveScreeningState by controller.aiCallScreeningClient.liveState.collectAsState()
            val screenedRecords by controller.aiCallScreeningStore.records.collectAsState()
            val phase0Events by controller.aiCallScreeningStore.phase0Events.collectAsState()
            val isOnline by controller.networkMonitor.isOnline.collectAsState()
            val hasScreeningRole by hasScreeningRoleState
            var screeningHealthStatus by remember { mutableStateOf("") }

            var contactResults by remember { mutableStateOf<List<ContactMatch>>(emptyList()) }
            var calendarEvents by remember {
                mutableStateOf<List<CalendarEventItem>>(
                    CalendarHelper.getUpcomingEvents(this@CallScreenActivity, 48, 8)
                )
            }
            var actionFeedback by remember { mutableStateOf("") }

            val prefill by dialerPrefillNumber
            val effectiveBanner = actionFeedback.ifBlank {
                if (prefill.isNotBlank()) "Dial target ready: $prefill" else ""
            }

            CailinTheme(
                darkTheme = darkTheme,
                themePreset = personalization.themePreset,
                customAccentHex = personalization.customAccentHex
            ) {
                CallScreenUi(
                    callSnapshot = callSnapshot,
                    controlMode = controller.callStateManager.getControlMode(),
                    isDefaultDialer = isDefaultDialer,
                    voicePolicy = controlState.duringCallVoicePolicy,
                    hasOverlayPermission = FloatingDuringCallOverlayService.canDrawOverlays(this@CallScreenActivity),
                    notes = notes,
                    reminders = reminders,
                    drafts = drafts,
                    tasks = tasks,
                    notifications = CailinNotificationListener.getRecent(6),
                    calendarEvents = calendarEvents,
                    contactResults = contactResults,
                    statusBanner = effectiveBanner.ifBlank { statusText },
                    initialOpenAssistant = initialOpenAssist,
                    initialOpenAiScreening = initialOpenAiScreening,
                    screeningSettings = screeningSettings,
                    liveScreeningState = liveScreeningState,
                    screenedRecords = screenedRecords,
                    phase0Events = phase0Events,
                    hasScreeningRole = hasScreeningRole,
                    isOnline = isOnline,
                    screeningHealthStatus = screeningHealthStatus,
                    onRequestScreeningRole = {
                        val req = CailinCallScreeningService.createRequestRoleIntent(this@CallScreenActivity)
                        if (req != null) runCatching { screeningRoleLauncher.launch(req) }
                    },
                    onToggleScreeningEnabled = { enabled ->
                        controller.aiCallScreeningStore.updateSettings { it.copy(enabled = enabled) }
                    },
                    onUpdateScreeningSettings = { transform ->
                        controller.aiCallScreeningStore.updateSettings(transform)
                    },
                    onTestScreeningHealth = {
                        screeningHealthStatus = "checking..."
                        controller.aiCallScreeningClient.testBackendHealth { _, msg ->
                            screeningHealthStatus = msg
                        }
                    },
                    onSendScreeningQuickReply = { reply ->
                        controller.sendScreeningQuickReply(reply)
                    },
                    onRequestScreeningTakeover = {
                        controller.requestScreeningTakeover()
                    },
                    onEndScreeningCall = {
                        controller.endAiScreeningCall()
                    },
                    onStartScreeningDemo = { scenario ->
                        controller.aiCallScreeningClient.startDemoScreening(scenario)
                    },
                    onDeleteScreenedRecord = { id ->
                        controller.aiCallScreeningStore.deleteRecord(id)
                    },
                    onDeleteAllScreenedRecords = {
                        controller.aiCallScreeningStore.deleteAllRecords()
                    },
                    onMarkScreenedRead = {
                        controller.aiCallScreeningStore.markAllRead()
                    },
                    onAnswer = {
                        val res = controller.callStateManager.answerIncomingCall()
                        actionFeedback = res.message
                    },
                    onReject = {
                        val res = controller.callStateManager.rejectIncomingCall()
                        actionFeedback = res.message
                    },
                    onEndCall = {
                        val res = controller.callStateManager.endActiveCall()
                        actionFeedback = res.message
                    },
                    onToggleMute = {
                        val next = !callSnapshot.isMuted
                        actionFeedback = controller.callStateManager.setMicrophoneMuted(next).message
                    },
                    onToggleSpeaker = {
                        val next = callSnapshot.audioRoute != CallAudioRoute.SPEAKER
                        actionFeedback = controller.callStateManager.setSpeakerphone(next).message
                    },
                    onToggleHold = {
                        val res = if (callSnapshot.phase == CallPhase.ON_HOLD) {
                            controller.callStateManager.resumeCall()
                        } else {
                            controller.callStateManager.holdCall()
                        }
                        actionFeedback = res.message
                    },
                    onRequestDefaultDialer = {
                        val req = controller.callStateManager.createDefaultDialerRequestIntent()
                        if (req != null) {
                            runCatching { defaultDialerLauncher.launch(req) }
                        }
                    },
                    onStartFloatingAssistant = {
                        FloatingDuringCallOverlayService.startIfPermitted(this@CallScreenActivity)
                    },
                    onAddNote = { text ->
                        controller.duringCallTaskEngine.enqueue(
                            AssistantTaskRequest(
                                type = DuringCallTaskType.CREATE_NOTE,
                                title = "Save call note",
                                payload = text,
                                requiresApproval = false
                            )
                        )
                    },
                    onAddReminder = { title, mins ->
                        controller.duringCallTaskEngine.enqueue(
                            AssistantTaskRequest(
                                type = DuringCallTaskType.CREATE_REMINDER,
                                title = "Save reminder ($mins min)",
                                payload = title,
                                secondaryPayload = mins.toString(),
                                requiresApproval = false
                            )
                        )
                    },
                    onSearchContacts = { q ->
                        contactResults = ContactsHelper.searchContacts(this@CallScreenActivity, q, 10)
                    },
                    onCallNumber = { number, name ->
                        val res = controller.callStateManager.placeOutgoingCall(number, name)
                        actionFeedback = res.message
                    },
                    onPrepareDraft = { target, body ->
                        controller.duringCallTaskEngine.enqueue(
                            AssistantTaskRequest(
                                type = DuringCallTaskType.PREPARE_MESSAGE_DRAFT,
                                title = "Save message draft to $target",
                                payload = target,
                                secondaryPayload = body,
                                requiresApproval = true
                            )
                        )
                    },
                    onOpenDraftInSms = { id ->
                        controller.messageDraftStore.openDraftInMessenger(this@CallScreenActivity, id)
                    },
                    onRefreshCalendar = {
                        calendarEvents = CalendarHelper.getUpcomingEvents(this@CallScreenActivity, 48, 8)
                    },
                    onApproveTask = { id -> controller.duringCallTaskEngine.approveTask(id) },
                    onCancelTask = { id -> controller.duringCallTaskEngine.rejectOrCancelTask(id) },
                    onRetryTask = { id -> controller.duringCallTaskEngine.retryFailedTask(id) },
                    onRunAssistantCommand = { cmd ->
                        actionFeedback = controller.runSilentDuringCallCommand(cmd)
                    },
                    onBack = { finish() },
                    initialDialNumber = prefill
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        controller.callStateManager.refreshPermissionsAndRegisterTelephony()
        hasScreeningRoleState.value = CailinCallScreeningService.isCallScreeningRoleHeld(this)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        val data: Uri? = incoming?.data
        if (incoming?.action == Intent.ACTION_DIAL && data?.scheme == "tel") {
            dialerPrefillNumber.value = data.schemeSpecificPart.orEmpty()
        }
    }

    @Suppress("DEPRECATION")
    private fun applyCallScreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    companion object {
        const val EXTRA_IS_INCOMING = "extra_is_incoming"
        const val EXTRA_OPEN_ASSISTANT = "extra_open_assistant"
        const val EXTRA_OPEN_AI_SCREENING = "extra_open_ai_screening"
    }
}
