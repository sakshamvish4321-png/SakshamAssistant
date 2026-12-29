package com.cailin.assistant.callscreening

import java.util.UUID

/**
 * Call forwarding trigger method used when screening an unknown incoming call.
 * DoT (15 April 2024) disabled USSD-based forwarding, so users configure these in
 * Phone Settings or MyJio / Airtel Thanks app.
 */
enum class ForwardingMode(val label: String, val description: String) {
    WHEN_BUSY_REJECT(
        "when busy (reject)",
        "Rejects unknown call so carrier forwards via 'When busy' to your Indian AI number."
    ),
    WHEN_UNANSWERED_SILENCE(
        "when unanswered (silence)",
        "Silences ring via setSilenceCall(true) so carrier forwards via 'When unanswered'."
    );

    companion object {
        fun fromName(raw: String?): ForwardingMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: WHEN_BUSY_REJECT
    }
}

enum class CallTag(val label: String) {
    DELIVERY("delivery"),
    SPAM("spam"),
    BANK("bank"),
    PERSONAL("personal"),
    PROMO("promo"),
    UNKNOWN("unknown"),
    OTHER("other");

    companion object {
        fun fromLabel(raw: String?): CallTag {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.label == clean || it.name.equals(clean, true) } ?: OTHER
        }
    }
}

data class ScreeningTranscriptLine(
    val id: String = UUID.randomUUID().toString().take(8),
    val speaker: String, // "ai", "caller", "user"
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ScreenedCallRecord(
    val id: String = UUID.randomUUID().toString().take(12),
    val callerNumber: String,
    val callerName: String = "",
    val startedAtMs: Long = System.currentTimeMillis(),
    val endedAtMs: Long = 0L,
    val durationSec: Int = 0,
    val tag: CallTag = CallTag.UNKNOWN,
    val reasonSummary: String = "",
    val transcript: List<ScreeningTranscriptLine> = emptyList(),
    val recordingUrl: String = "",
    val promoMuted: Boolean = false,
    val takenOver: Boolean = false,
    val phase0Test: Boolean = false,
    val unread: Boolean = true
) {
    fun bestTitle(): String = callerName.ifBlank { callerNumber.ifBlank { "Unknown Caller" } }
}

data class AiCallScreeningSettings(
    val enabled: Boolean = false,
    val equalAiAutoAnswerEnabled: Boolean = false,
    val autoAnswerDelaySec: Int = 10,
    val useRootForCallControl: Boolean = false,
    val equalAiTalkToSavedContacts: Boolean = true,
    val screenUnknownOnly: Boolean = true,
    val forwardingMode: ForwardingMode = ForwardingMode.WHEN_BUSY_REJECT,
    val aiServiceNumber: String = "",
    val backendBaseUrl: String = "",
    val backendApiToken: String = "",
    val deviceId: String = "",
    val maxCallDurationSec: Int = 180,
    val autoMutePromo: Boolean = true,
    val allowAddressOnlyWithPermission: Boolean = true,
    val customInstructions: String = "Loan ya credit card promo wale ko politely mana karo. Delivery wale ko bolo gate ya guard ke paas rakh de.",
    val quickReplies: List<String> = DEFAULT_QUICK_REPLIES,
    val recordingRetentionDays: Int = 7,
    val phase0TestMode: Boolean = false
) {
    companion object {
        val DEFAULT_QUICK_REPLIES = listOf(
            "Parcel darwaze pe rakh do",
            "2 minute mein call back karta hoon",
            "Naam aur kaam batao",
            "Abhi busy hoon, WhatsApp message bhej do",
            "Interest nahi hai, thank you"
        )
    }
}

data class LiveScreeningSessionState(
    val callId: String = "",
    val callerNumber: String = "",
    val callerLabel: String = "",
    val isLive: Boolean = false,
    val isDemo: Boolean = false,
    val connectionStatus: String = "idle",
    val tag: CallTag = CallTag.UNKNOWN,
    val detectedReason: String = "",
    val waveformLevel: Float = 0f,
    val elapsedSec: Int = 0,
    val maxDurationSec: Int = 180,
    val autoAnswerCountdownSec: Int = 0,
    val takeoverRequested: Boolean = false,
    val promoMuted: Boolean = false,
    val transcript: List<ScreeningTranscriptLine> = emptyList()
)

data class Phase0TestEvent(
    val timestampMs: Long = System.currentTimeMillis(),
    val callerNumber: String,
    val actionTaken: String,
    val note: String
)

enum class ScreeningDecisionType {
    ALLOW_RING,
    REJECT_FOR_FORWARD,
    SILENCE_FOR_FORWARD
}

data class ScreeningDecision(
    val type: ScreeningDecisionType,
    val reason: String,
    val shouldSignalServer: Boolean = false
)

/**
 * Pure decision & phone normalization helpers used by CailinCallScreeningService and unit tests.
 */
object CallScreeningRules {

    fun normalizePhoneDigits(raw: String?): String =
        raw.orEmpty().filter { it.isDigit() }

    fun last10Digits(raw: String?): String {
        val digits = normalizePhoneDigits(raw)
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    fun numbersMatch(a: String?, b: String?): Boolean {
        val na = last10Digits(a)
        val nb = last10Digits(b)
        return na.length >= 7 && nb.length >= 7 && na == nb
    }

    fun evaluateIncomingCall(
        settings: AiCallScreeningSettings,
        callerNumber: String,
        isKnownContact: Boolean,
        isOnline: Boolean,
        isTemporaryTakeoverAllowed: Boolean
    ): ScreeningDecision {
        if (!settings.enabled && !settings.phase0TestMode) {
            return ScreeningDecision(ScreeningDecisionType.ALLOW_RING, "screening_disabled")
        }

        // Loop protection: never screen/reject calls arriving from our own AI / Exotel DID number
        // or a number actively cleared for user takeover.
        if (numbersMatch(callerNumber, settings.aiServiceNumber) || isTemporaryTakeoverAllowed) {
            return ScreeningDecision(ScreeningDecisionType.ALLOW_RING, "takeover_or_ai_number_allow")
        }

        if (settings.screenUnknownOnly && isKnownContact) {
            return ScreeningDecision(ScreeningDecisionType.ALLOW_RING, "known_contact")
        }

        // Phase 0 local test forwards directly using phone settings without needing backend/internet.
        if (settings.phase0TestMode) {
            return if (settings.forwardingMode == ForwardingMode.WHEN_UNANSWERED_SILENCE) {
                ScreeningDecision(ScreeningDecisionType.SILENCE_FOR_FORWARD, "phase0_silence_forward")
            } else {
                ScreeningDecision(ScreeningDecisionType.REJECT_FOR_FORWARD, "phase0_reject_forward")
            }
        }

        // Equal AI mode: let the phone ring normally for autoAnswerDelaySec (default 10s),
        // then Cailin auto-answers on-device if the user didn't pick up.
        if (settings.equalAiAutoAnswerEnabled) {
            return ScreeningDecision(ScreeningDecisionType.ALLOW_RING, "equal_ai_ring_timer")
        }

        // Tricky case from plan: "Internet nahi: call reject mat karo, normal ring hone do."
        if (!isOnline) {
            return ScreeningDecision(ScreeningDecisionType.ALLOW_RING, "offline_failsafe")
        }

        if (settings.backendBaseUrl.isBlank()) {
            return ScreeningDecision(ScreeningDecisionType.ALLOW_RING, "backend_not_configured")
        }

        return if (settings.forwardingMode == ForwardingMode.WHEN_UNANSWERED_SILENCE) {
            ScreeningDecision(
                ScreeningDecisionType.SILENCE_FOR_FORWARD,
                "ai_screen_silence",
                shouldSignalServer = true
            )
        } else {
            ScreeningDecision(
                ScreeningDecisionType.REJECT_FOR_FORWARD,
                "ai_screen_reject",
                shouldSignalServer = true
            )
        }
    }

    /**
     * Returns true when Equal AI should start the ring countdown and auto-answer
     * if the user does not pick up within autoAnswerDelaySec.
     */
    fun shouldAutoAnswerAfterDelay(
        settings: AiCallScreeningSettings,
        callerNumber: String,
        isKnownContact: Boolean,
        isOnline: Boolean,
        isTemporaryTakeoverAllowed: Boolean
    ): Boolean {
        if (!settings.equalAiAutoAnswerEnabled || settings.phase0TestMode) return false
        if (!isOnline) return false
        if (numbersMatch(callerNumber, settings.aiServiceNumber) || isTemporaryTakeoverAllowed) return false
        if (isKnownContact && !settings.equalAiTalkToSavedContacts) return false
        return true
    }
}
