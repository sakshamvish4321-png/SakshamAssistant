package com.cailin.assistant

import com.cailin.assistant.call.CallVoiceActionType
import com.cailin.assistant.call.CallVoiceCommandParser
import com.cailin.assistant.callscreening.AiCallScreeningSettings
import com.cailin.assistant.callscreening.AiCallScreeningStore
import com.cailin.assistant.callscreening.CallScreeningRules
import com.cailin.assistant.callscreening.CallTag
import com.cailin.assistant.callscreening.EqualAiPromptBuilder
import com.cailin.assistant.callscreening.ForwardingMode
import com.cailin.assistant.callscreening.ScreenedCallRecord
import com.cailin.assistant.callscreening.ScreeningDecisionType
import com.cailin.assistant.callscreening.ScreeningTranscriptLine
import com.cailin.assistant.data.DataMigrationManager
import com.cailin.assistant.tools.ToolSchemas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCallScreeningAndWakeTest {

    @Test
    fun phoneNumberNormalizationAndTakeoverLoopGuardWork() {
        assertEquals("9876543210", CallScreeningRules.last10Digits("+91 98765-43210"))
        assertEquals("9876543210", CallScreeningRules.last10Digits("09876543210"))
        assertTrue(CallScreeningRules.numbersMatch("+919876543210", "09876543210"))
        assertFalse(CallScreeningRules.numbersMatch("+919876543210", "+919811111111"))
    }

    @Test
    fun screeningRulesRespectContactsOfflineTakeoverAndPhase0() {
        val base = AiCallScreeningSettings(
            enabled = true,
            screenUnknownOnly = true,
            forwardingMode = ForwardingMode.WHEN_BUSY_REJECT,
            aiServiceNumber = "+918040001234",
            backendBaseUrl = "https://cailin-call.example.in"
        )

        // Known contacts ring normally
        val contactDecision = CallScreeningRules.evaluateIncomingCall(
            settings = base,
            callerNumber = "+919876543210",
            isKnownContact = true,
            isOnline = true,
            isTemporaryTakeoverAllowed = false
        )
        assertEquals(ScreeningDecisionType.ALLOW_RING, contactDecision.type)

        // Offline failsafe: never reject unknown calls when internet is off
        val offlineDecision = CallScreeningRules.evaluateIncomingCall(
            settings = base,
            callerNumber = "+919876543210",
            isKnownContact = false,
            isOnline = false,
            isTemporaryTakeoverAllowed = false
        )
        assertEquals(ScreeningDecisionType.ALLOW_RING, offlineDecision.type)
        assertEquals("offline_failsafe", offlineDecision.reason)

        // Takeover loop guard: AI DID number always rings through
        val aiNumberDecision = CallScreeningRules.evaluateIncomingCall(
            settings = base,
            callerNumber = "08040001234",
            isKnownContact = false,
            isOnline = true,
            isTemporaryTakeoverAllowed = false
        )
        assertEquals(ScreeningDecisionType.ALLOW_RING, aiNumberDecision.type)

        // Unknown caller online -> reject & forward + signal server
        val screenReject = CallScreeningRules.evaluateIncomingCall(
            settings = base,
            callerNumber = "+919876543210",
            isKnownContact = false,
            isOnline = true,
            isTemporaryTakeoverAllowed = false
        )
        assertEquals(ScreeningDecisionType.REJECT_FOR_FORWARD, screenReject.type)
        assertTrue(screenReject.shouldSignalServer)

        // Phase 0 silence mode works even without backend URL
        val phase0Silence = base.copy(
            enabled = false,
            phase0TestMode = true,
            backendBaseUrl = "",
            forwardingMode = ForwardingMode.WHEN_UNANSWERED_SILENCE
        )
        val p0Decision = CallScreeningRules.evaluateIncomingCall(
            settings = phase0Silence,
            callerNumber = "+919876543210",
            isKnownContact = false,
            isOnline = false,
            isTemporaryTakeoverAllowed = false
        )
        assertEquals(ScreeningDecisionType.SILENCE_FOR_FORWARD, p0Decision.type)
        assertFalse(p0Decision.shouldSignalServer)
    }

    @Test
    fun dpdpRetentionPurgesExpiredRecordsAndStripsZeroDayRecordings() {
        val now = 1_700_000_000_000L
        val oldRec = ScreenedCallRecord(
            id = "old1",
            callerNumber = "+91111",
            startedAtMs = now - 10L * 86_400_000L,
            recordingUrl = "https://rec.example/old.wav"
        )
        val freshRec = ScreenedCallRecord(
            id = "new1",
            callerNumber = "+91222",
            startedAtMs = now - 2L * 86_400_000L,
            recordingUrl = "https://rec.example/new.wav"
        )

        val kept7d = AiCallScreeningStore.purgeForRetention(listOf(oldRec, freshRec), 7, now)
        assertEquals(1, kept7d.size)
        assertEquals("new1", kept7d.first().id)

        val zeroDay = AiCallScreeningStore.purgeForRetention(listOf(freshRec), 0, now)
        assertEquals(1, zeroDay.size)
        assertEquals("", zeroDay.first().recordingUrl)
    }

    @Test
    fun multilingualWakeLockAndDeviceCommandsParseCorrectly() {
        assertEquals(
            CallVoiceActionType.WAKE_SCREEN,
            CallVoiceCommandParser.parse("Hey Cailin, phone wake up karo")?.action
        )
        assertEquals(
            CallVoiceActionType.WAKE_SCREEN,
            CallVoiceCommandParser.parse("screen on karo")?.action
        )
        assertEquals(
            CallVoiceActionType.UNLOCK_DEVICE,
            CallVoiceCommandParser.parse("Hey Cailin, lock screen kholo")?.action
        )
        assertEquals(
            CallVoiceActionType.UNLOCK_DEVICE,
            CallVoiceCommandParser.parse("unlock phone")?.action
        )
        val lockCmd = CallVoiceCommandParser.parse("Hey Cailin, phone lock karo")
        assertNotNull(lockCmd)
        assertEquals(CallVoiceActionType.LOCK_SCREEN, lockCmd?.action)
        assertTrue(lockCmd?.requiresConfirmation ?: false)

        assertEquals(
            CallVoiceActionType.TAKE_SCREENSHOT,
            CallVoiceCommandParser.parse("Hey Cailin, screenshot lo")?.action
        )
        val selfieCam = CallVoiceCommandParser.parse("Hey Cailin, selfie camera kholo")
        assertEquals(CallVoiceActionType.OPEN_CAMERA, selfieCam?.action)
        assertEquals("selfie", selfieCam?.targetQuery)
    }

    @Test
    fun toolSchemasIncludeWakeAndAiCallScreeningTools() {
        val raw = ToolSchemas.buildToolsArray().toString()
        assertTrue(raw.contains("\"wake_screen\""))
        assertTrue(raw.contains("\"unlock_device\""))
        assertTrue(raw.contains("\"take_screenshot\""))
        assertTrue(raw.contains("\"open_camera\""))
        assertTrue(raw.contains("\"set_ai_call_screening\""))
        assertTrue(raw.contains("\"get_screened_calls\""))
        assertTrue(raw.contains("\"send_call_quick_reply\""))
        assertTrue(raw.contains("\"takeover_screened_call\""))
        assertTrue(raw.contains("\"only_unread\""))
        assertEquals(CallTag.DELIVERY, CallTag.fromLabel("delivery"))
        assertEquals(listOf(5, 6, 7), DataMigrationManager.planMigrationSteps(4))
    }

    @Test
    fun equalAi10sAutoAnswerRulesAndPromptsWorkCorrectly() {
        val equalCfg = AiCallScreeningSettings(
            enabled = true,
            equalAiAutoAnswerEnabled = true,
            autoAnswerDelaySec = 10,
            equalAiTalkToSavedContacts = true,
            aiServiceNumber = "+918040001234"
        )

        // Equal AI mode must let incoming calls ring first (not immediately reject)
        val decision = CallScreeningRules.evaluateIncomingCall(
            settings = equalCfg,
            callerNumber = "+919876543210",
            isKnownContact = false,
            isOnline = true,
            isTemporaryTakeoverAllowed = false
        )
        assertEquals(ScreeningDecisionType.ALLOW_RING, decision.type)
        assertEquals("equal_ai_ring_timer", decision.reason)

        // Should auto-answer both saved contacts (when enabled) and unknown callers when online
        assertTrue(
            CallScreeningRules.shouldAutoAnswerAfterDelay(
                settings = equalCfg,
                callerNumber = "+919876543210",
                isKnownContact = true,
                isOnline = true,
                isTemporaryTakeoverAllowed = false
            )
        )
        assertFalse(
            CallScreeningRules.shouldAutoAnswerAfterDelay(
                settings = equalCfg.copy(equalAiTalkToSavedContacts = false),
                callerNumber = "+919876543210",
                isKnownContact = true,
                isOnline = true,
                isTemporaryTakeoverAllowed = false
            )
        )
        // Loop guard: never auto-answer our own AI DID
        assertFalse(
            CallScreeningRules.shouldAutoAnswerAfterDelay(
                settings = equalCfg,
                callerNumber = "08040001234",
                isKnownContact = false,
                isOnline = true,
                isTemporaryTakeoverAllowed = false
            )
        )

        val savedPrompt = EqualAiPromptBuilder.buildCallPrompt(
            ownerName = "Saksham",
            callerName = "Rahul",
            callerNumber = "+919876543210",
            isKnownContact = true,
            delaySec = 10,
            customInstructions = "",
            maxCallSec = 180
        )
        assertTrue(savedPrompt.contains("SAVED CONTACT"))
        assertTrue(savedPrompt.contains("Rahul"))

        val unknownPrompt = EqualAiPromptBuilder.buildCallPrompt(
            ownerName = "Saksham",
            callerName = "",
            callerNumber = "+919811223344",
            isKnownContact = false,
            delaySec = 10,
            customInstructions = "Ask delivery rider to leave at gate",
            maxCallSec = 180
        )
        assertTrue(unknownPrompt.contains("UNKNOWN caller"))
        assertTrue(unknownPrompt.contains("INFORMATION TO GATHER"))

        val (tag, summary) = EqualAiPromptBuilder.buildSummaryFromTranscript(
            callerName = "",
            callerNumber = "+919811223344",
            isKnownContact = false,
            transcript = listOf(
                ScreeningTranscriptLine(speaker = "caller", text = "Main Amit bol raha hoon Amazon parcel gate par hai.")
            )
        )
        assertEquals(CallTag.DELIVERY, tag)
        assertTrue(summary.contains("Amit"))
    }
}
