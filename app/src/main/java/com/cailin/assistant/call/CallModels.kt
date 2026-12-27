package com.cailin.assistant.call

/**
 * High-level call lifecycle states exposed across UI, voice pipeline, and tools.
 */
enum class CallPhase(val label: String) {
    IDLE("idle"),
    INCOMING("incoming"),
    DIALING("dialing"),
    ACTIVE("active"),
    ON_HOLD("on hold"),
    DISCONNECTED("disconnected");

    fun isOngoingOrRinging(): Boolean =
        this == INCOMING || this == DIALING || this == ACTIVE || this == ON_HOLD
}

/**
 * Describes how Cailin currently observes and controls phone calls.
 */
enum class CallControlMode(val label: String) {
    DEFAULT_DIALER_INCALL("default dialer (full control)"),
    COMPANION_TELEPHONY("companion mode (limited)"),
    PERMISSION_REQUIRED("phone permission missing")
}

/**
 * Audio output route during a call.
 */
enum class CallAudioRoute(val label: String) {
    EARPIECE("earpiece"),
    SPEAKER("speaker"),
    BLUETOOTH("bluetooth"),
    WIRED_HEADSET("headset")
}

/**
 * Configurable audio policy while a cellular or VoIP call is active so Cailin
 * never talks over or interrupts the user's conversation.
 */
enum class DuringCallVoicePolicy(val label: String, val description: String) {
    SILENT_VISUAL(
        "silent visual",
        "Pause AI speech during calls; respond with silent cards and notifications only."
    ),
    PRIVATE_EARPIECE_TTS(
        "private whisper",
        "Keep AI quiet automatically; only speak softly if explicitly triggered on a private headset/earpiece."
    ),
    PAUSE_ALL_VOICE(
        "pause all voice",
        "Pause wake word and all AI voice output completely until the call ends."
    );

    companion object {
        fun fromName(raw: String?): DuringCallVoicePolicy =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SILENT_VISUAL
    }
}

data class ContactMatch(
    val id: String,
    val displayName: String,
    val phoneNumber: String,
    val phoneTypeLabel: String
)

data class ActiveCallSnapshot(
    val callId: String = "",
    val displayName: String = "",
    val phoneNumber: String = "",
    val phase: CallPhase = CallPhase.IDLE,
    val startedAtMs: Long = 0L,
    val connectedAtMs: Long = 0L,
    val durationSec: Long = 0L,
    val isMuted: Boolean = false,
    val audioRoute: CallAudioRoute = CallAudioRoute.EARPIECE,
    val availableRoutes: Set<CallAudioRoute> = setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER),
    val supportsHold: Boolean = false,
    val controlledByInCallService: Boolean = false,
    val disconnectReason: String = ""
) {
    fun formattedDuration(): String {
        val total = durationSec.coerceAtLeast(0L)
        val hrs = total / 3600L
        val mins = (total % 3600L) / 60L
        val secs = total % 60L
        return if (hrs > 0L) {
            "%d:%02d:%02d".format(hrs, mins, secs)
        } else {
            "%02d:%02d".format(mins, secs)
        }
    }

    fun bestCallerTitle(): String = when {
        displayName.isNotBlank() -> displayName
        phoneNumber.isNotBlank() -> phoneNumber
        else -> "Unknown Caller"
    }
}

data class CallActionResult(
    val ok: Boolean,
    val message: String,
    val errorCode: String = "",
    val requiresDefaultDialer: Boolean = false,
    val requiresPermission: String = ""
)
