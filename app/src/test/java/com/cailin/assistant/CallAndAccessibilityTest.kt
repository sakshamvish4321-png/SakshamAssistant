package com.cailin.assistant

import com.cailin.assistant.assistant.AssistantTaskRequest
import com.cailin.assistant.assistant.AssistantTaskStatus
import com.cailin.assistant.assistant.CalculatorEngine
import com.cailin.assistant.assistant.DuringCallTaskEngine
import com.cailin.assistant.assistant.DuringCallTaskType
import com.cailin.assistant.assistant.TaskRunOutcome
import com.cailin.assistant.call.ActiveCallSnapshot
import com.cailin.assistant.call.CallPhase
import com.cailin.assistant.call.CallVoiceActionType
import com.cailin.assistant.call.CallVoiceCommandParser
import com.cailin.assistant.data.ThemePreset
import com.cailin.assistant.engine.CailinHttpClients
import com.cailin.assistant.live.LiveProtocol
import com.cailin.assistant.service.AccessibilityServiceStatus
import com.cailin.assistant.service.AssistantControlState
import com.cailin.assistant.tools.ToolSchemas
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAndAccessibilityTest {

    @Test
    fun multilingualCallCommandsParseEnglishHindiHinglish() {
        val ans = CallVoiceCommandParser.parse("Hey Cailin, answer the call")
        assertNotNull(ans)
        assertEquals(CallVoiceActionType.ANSWER_CALL, ans?.action)
        assertFalse(ans?.requiresConfirmation ?: true)

        val rej = CallVoiceCommandParser.parse("Hey Cailin, call cut karo")
        assertNotNull(rej)
        assertEquals(CallVoiceActionType.REJECT_CALL, rej?.action)
        assertTrue(rej?.requiresConfirmation ?: false)

        val end = CallVoiceCommandParser.parse("Hey Cailin, end the call")
        assertNotNull(end)
        assertEquals(CallVoiceActionType.END_CALL, end?.action)
        assertTrue(end?.requiresConfirmation ?: false)

        val spk = CallVoiceCommandParser.parse("Hey Cailin, speaker on karo")
        assertEquals(CallVoiceActionType.SPEAKER_ON, spk?.action)

        val mute = CallVoiceCommandParser.parse("Hey Cailin, mute the microphone")
        assertEquals(CallVoiceActionType.MUTE_MIC, mute?.action)

        val unmute = CallVoiceCommandParser.parse("Hey Cailin, unmute the microphone")
        assertEquals(CallVoiceActionType.UNMUTE_MIC, unmute?.action)

        val callContactEn = CallVoiceCommandParser.parse("Hey Cailin, call Rahul")
        assertEquals(CallVoiceActionType.CALL_CONTACT, callContactEn?.action)
        assertEquals("Rahul", callContactEn?.targetQuery)
        assertTrue(callContactEn?.requiresConfirmation ?: false)

        val callContactHi = CallVoiceCommandParser.parse("Hey Cailin, Priya ko call karo")
        assertEquals(CallVoiceActionType.CALL_CONTACT, callContactHi?.action)
        assertEquals("Priya", callContactHi?.targetQuery)

        val openContacts = CallVoiceCommandParser.parse("Hey Cailin, contacts kholo")
        assertEquals(CallVoiceActionType.OPEN_CONTACTS, openContacts?.action)

        val rem = CallVoiceCommandParser.parse("Hey Cailin, create a reminder call bank tomorrow")
        assertEquals(CallVoiceActionType.CREATE_REMINDER, rem?.action)
        assertEquals("call bank tomorrow", rem?.targetQuery)
    }

    @Test
    fun calculatorEvaluatesSafeExpressionsAndRejectsInvalidOnes() {
        val ok1 = CalculatorEngine.evaluate("(1200 * 1.18) - 16")
        assertTrue(ok1.ok)
        assertEquals("1400", ok1.formatted)

        val divZero = CalculatorEngine.evaluate("10 / 0")
        assertFalse(divZero.ok)

        val empty = CalculatorEngine.evaluate("abc")
        assertFalse(empty.ok)
    }

    @Test
    fun callSnapshotFormatsDurationAndPhaseChecks() {
        val active = ActiveCallSnapshot(
            displayName = "Rahul",
            phoneNumber = "+919999999999",
            phase = CallPhase.ACTIVE,
            durationSec = 125L
        )
        assertTrue(active.phase.isOngoingOrRinging())
        assertEquals("02:05", active.formattedDuration())
        assertEquals("Rahul", active.bestCallerTitle())

        val idle = ActiveCallSnapshot(phase = CallPhase.IDLE)
        assertFalse(idle.phase.isOngoingOrRinging())
    }

    @Test
    fun assistantControlStateGatesAutomationWithoutDisablingAccessibility() {
        val connectedReady = AssistantControlState(
            accessibilityStatus = AccessibilityServiceStatus.CONNECTED,
            automationPaused = false
        )
        assertTrue(connectedReady.canAutomate())

        val pausedByUser = connectedReady.copy(automationPaused = true)
        assertFalse(pausedByUser.canAutomate())
        assertEquals(AccessibilityServiceStatus.CONNECTED, pausedByUser.accessibilityStatus)
        assertEquals("paused by user", pausedByUser.automationStatusLabel())

        val disabledInSettings = connectedReady.copy(
            accessibilityStatus = AccessibilityServiceStatus.MANUALLY_DISABLED
        )
        assertFalse(disabledInSettings.canAutomate())
        assertTrue(ThemePreset.LIQUID_SAKURA_CYAN.isDark)
        assertEquals(0xFFFF8FAB, ThemePreset.LIQUID_SAKURA_CYAN.accentHex)
    }

    private suspend fun waitForTaskStatus(
        engine: DuringCallTaskEngine,
        taskId: String,
        expected: AssistantTaskStatus,
        timeoutMs: Long = 3_000L
    ): AssistantTaskStatus {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val status = engine.tasks.value.firstOrNull { it.id == taskId }?.status
            if (status == expected) return status
            delay(20)
        }
        return engine.tasks.value.first { it.id == taskId }.status
    }

    @Test
    fun duringCallTaskEngineHandlesQueueApprovalCancelAndRetry() = runBlocking {
        var failFirstOpen = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = DuringCallTaskEngine(scope) { req, onProgress ->
            onProgress(50)
            if (req.type == DuringCallTaskType.OPEN_APP && failFirstOpen) {
                failFirstOpen = false
                TaskRunOutcome(false, "Simulated failure")
            } else {
                TaskRunOutcome(true, "Done ${req.payload}")
            }
        }

        val noteTask = engine.enqueue(
            AssistantTaskRequest(
                type = DuringCallTaskType.CREATE_NOTE,
                title = "Note",
                payload = "Order #441",
                requiresApproval = false
            )
        )
        val draftTask = engine.enqueue(
            AssistantTaskRequest(
                type = DuringCallTaskType.PREPARE_MESSAGE_DRAFT,
                title = "Draft SMS",
                payload = "Aman",
                secondaryPayload = "Will call back",
                requiresApproval = true
            )
        )
        val openTask = engine.enqueue(
            AssistantTaskRequest(
                type = DuringCallTaskType.OPEN_APP,
                title = "Open Calendar",
                payload = "Calendar",
                requiresApproval = true
            )
        )

        assertEquals(AssistantTaskStatus.COMPLETED, waitForTaskStatus(engine, noteTask.id, AssistantTaskStatus.COMPLETED))
        val noteAfter = engine.tasks.value.first { it.id == noteTask.id }
        assertEquals(100, noteAfter.progressPct)

        // Draft waiting for approval -> cancel it
        val draftBefore = engine.tasks.value.first { it.id == draftTask.id }
        assertEquals(AssistantTaskStatus.AWAITING_APPROVAL, draftBefore.status)
        assertTrue(engine.rejectOrCancelTask(draftTask.id))
        assertEquals(AssistantTaskStatus.CANCELLED, engine.tasks.value.first { it.id == draftTask.id }.status)

        // Approve openTask -> fails once, then retries and succeeds
        assertTrue(engine.approveTask(openTask.id))
        assertEquals(AssistantTaskStatus.FAILED, waitForTaskStatus(engine, openTask.id, AssistantTaskStatus.FAILED))

        assertTrue(engine.retryFailedTask(openTask.id))
        assertEquals(AssistantTaskStatus.COMPLETED, waitForTaskStatus(engine, openTask.id, AssistantTaskStatus.COMPLETED))
    }

    @Test
    fun fastPathProtocolToolCacheAndHttpPoolWorkCorrectly() {
        val json = LiveProtocol.buildAudioChunkFromBase64("AAAA")
        assertTrue(json.contains("\"mimeType\":\"audio/pcm;rate=16000\""))
        assertTrue(json.contains("\"data\":\"AAAA\""))
        assertTrue(ToolSchemas.buildToolsArray() === ToolSchemas.buildToolsArray())
        assertTrue(CailinHttpClients.llmRest.connectionPool === CailinHttpClients.webClient.connectionPool)
    }
}
