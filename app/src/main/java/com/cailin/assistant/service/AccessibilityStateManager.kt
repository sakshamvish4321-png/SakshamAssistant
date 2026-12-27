package com.cailin.assistant.service

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.cailin.assistant.call.DuringCallVoicePolicy
import com.cailin.assistant.data.DiagnosticLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

enum class AccessibilityServiceStatus(val label: String) {
    CONNECTED("connected"),
    CONFIGURED_DISCONNECTED("reconnecting (enabled in settings)"),
    MANUALLY_DISABLED("disabled in android settings")
}

data class AssistantControlState(
    val aiProcessingActive: Boolean = false,
    val voiceListeningPaused: Boolean = false,
    val automationPaused: Boolean = false,
    val accessibilityStatus: AccessibilityServiceStatus = AccessibilityServiceStatus.MANUALLY_DISABLED,
    val manuallyDisabledWarning: Boolean = false,
    val lastStatusNote: String = "",
    val duringCallModeActive: Boolean = false,
    val duringCallVoicePolicy: DuringCallVoicePolicy = DuringCallVoicePolicy.SILENT_VISUAL
) {
    fun canAutomate(): Boolean =
        accessibilityStatus == AccessibilityServiceStatus.CONNECTED && !automationPaused

    fun automationStatusLabel(): String = when {
        accessibilityStatus == AccessibilityServiceStatus.MANUALLY_DISABLED -> "unavailable (accessibility off)"
        accessibilityStatus == AccessibilityServiceStatus.CONFIGURED_DISCONNECTED -> "waiting for android reconnect"
        automationPaused -> "paused by user"
        else -> "ready"
    }
}

/**
 * Maintains reliable Accessibility Service connection state and separate assistant controls:
 * 1. Stop AI Processing
 * 2. Pause Voice Listening
 * 3. Pause Automation
 * 4. Resume Assistant
 * 5. Accessibility Service Status (read-only + Settings shortcut; never silently re-enables or disables)
 */
class AccessibilityStateManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val automationSlotBusy = AtomicBoolean(false)

    @Volatile
    private var previouslyConnectedOrConfigured = prefs.getBoolean(KEY_WAS_ENABLED, false)

    private val _controlState = MutableStateFlow(
        AssistantControlState(
            voiceListeningPaused = prefs.getBoolean(KEY_VOICE_PAUSED, false),
            automationPaused = prefs.getBoolean(KEY_AUTOMATION_PAUSED, false),
            duringCallVoicePolicy = DuringCallVoicePolicy.fromName(
                prefs.getString(KEY_CALL_VOICE_POLICY, DuringCallVoicePolicy.SILENT_VISUAL.name)
            )
        )
    )
    val controlState: StateFlow<AssistantControlState> = _controlState.asStateFlow()

    private val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshAccessibilityStatus(source = "settings_observer")
        }
    }

    init {
        registerSettingsObserver()
        refreshAccessibilityStatus(source = "init")
    }

    private fun registerSettingsObserver() {
        runCatching {
            val resolver = appContext.contentResolver
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                settingsObserver
            )
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                false,
                settingsObserver
            )
        }
    }

    fun onServiceConnected() {
        previouslyConnectedOrConfigured = true
        prefs.edit().putBoolean(KEY_WAS_ENABLED, true).apply()
        _controlState.value = _controlState.value.copy(
            accessibilityStatus = AccessibilityServiceStatus.CONNECTED,
            manuallyDisabledWarning = false,
            lastStatusNote = "Accessibility service connected"
        )
    }

    fun onServiceUnbound() {
        refreshAccessibilityStatus(source = "onUnbind")
    }

    fun onServiceDestroyed() {
        refreshAccessibilityStatus(source = "onDestroy")
    }

    fun refreshAccessibilityStatus(source: String = "manual") {
        val connected = CailinAccessibilityService.isConnected()
        val configured = CailinAccessibilityService.isConfiguredInSettings(appContext)
        val nextStatus = when {
            connected -> AccessibilityServiceStatus.CONNECTED
            configured -> AccessibilityServiceStatus.CONFIGURED_DISCONNECTED
            else -> AccessibilityServiceStatus.MANUALLY_DISABLED
        }
        if (connected || configured) {
            previouslyConnectedOrConfigured = true
            prefs.edit().putBoolean(KEY_WAS_ENABLED, true).apply()
        }
        val showWarning = nextStatus == AccessibilityServiceStatus.MANUALLY_DISABLED &&
            previouslyConnectedOrConfigured

        val prev = _controlState.value
        if (prev.accessibilityStatus != nextStatus || prev.manuallyDisabledWarning != showWarning) {
            DiagnosticLogger.log("Accessibility", "State -> ${nextStatus.label} (source=$source)")
        }
        _controlState.value = prev.copy(
            accessibilityStatus = nextStatus,
            manuallyDisabledWarning = showWarning,
            lastStatusNote = when (nextStatus) {
                AccessibilityServiceStatus.CONNECTED -> "Accessibility active"
                AccessibilityServiceStatus.CONFIGURED_DISCONNECTED ->
                    "Enabled in Android Settings; waiting for Android to rebind"
                AccessibilityServiceStatus.MANUALLY_DISABLED ->
                    if (showWarning) "Accessibility was turned off in Android Settings"
                    else "Accessibility not enabled"
            }
        )
    }

    // --- 5 Separate Controls (NONE of these disable Android Accessibility Service) ---

    fun setAiProcessingActive(active: Boolean) {
        _controlState.value = _controlState.value.copy(aiProcessingActive = active)
    }

    fun markAiProcessingStopped() {
        _controlState.value = _controlState.value.copy(
            aiProcessingActive = false,
            lastStatusNote = "AI processing stopped (Accessibility preserved)"
        )
        DiagnosticLogger.log("Control", "Stop AI Processing (Accessibility untouched)")
    }

    fun setVoiceListeningPaused(paused: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_PAUSED, paused).apply()
        _controlState.value = _controlState.value.copy(
            voiceListeningPaused = paused,
            lastStatusNote = if (paused) "Voice listening paused" else "Voice listening active"
        )
        DiagnosticLogger.log("Control", if (paused) "Voice listening paused" else "Voice listening resumed")
    }

    fun setAutomationPaused(paused: Boolean) {
        prefs.edit().putBoolean(KEY_AUTOMATION_PAUSED, paused).apply()
        _controlState.value = _controlState.value.copy(
            automationPaused = paused,
            lastStatusNote = if (paused) {
                "UI automation paused (Android Accessibility remains enabled)"
            } else {
                "UI automation enabled"
            }
        )
        DiagnosticLogger.log("Control", if (paused) "Automation paused" else "Automation resumed")
    }

    fun resumeAssistant() {
        prefs.edit()
            .putBoolean(KEY_VOICE_PAUSED, false)
            .putBoolean(KEY_AUTOMATION_PAUSED, false)
            .apply()
        refreshAccessibilityStatus(source = "resumeAssistant")
        _controlState.value = _controlState.value.copy(
            voiceListeningPaused = false,
            automationPaused = false,
            lastStatusNote = "Assistant resumed"
        )
        DiagnosticLogger.log("Control", "Resume Assistant")
    }

    fun setDuringCallModeActive(active: Boolean) {
        if (_controlState.value.duringCallModeActive != active) {
            _controlState.value = _controlState.value.copy(duringCallModeActive = active)
        }
    }

    fun setDuringCallVoicePolicy(policy: DuringCallVoicePolicy) {
        prefs.edit().putString(KEY_CALL_VOICE_POLICY, policy.name).apply()
        _controlState.value = _controlState.value.copy(duringCallVoicePolicy = policy)
    }

    fun canAutomate(): Boolean {
        refreshAccessibilityStatus(source = "canAutomate")
        return _controlState.value.canAutomate()
    }

    /**
     * Prevents duplicate concurrent automation actions from overlapping.
     */
    fun tryAcquireAutomationSlot(): Boolean = automationSlotBusy.compareAndSet(false, true)

    fun releaseAutomationSlot() {
        automationSlotBusy.set(false)
    }

    fun openAccessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    companion object {
        private const val PREFS_NAME = "cailin_accessibility_state"
        private const val KEY_WAS_ENABLED = "was_enabled_once"
        private const val KEY_VOICE_PAUSED = "voice_listening_paused"
        private const val KEY_AUTOMATION_PAUSED = "automation_paused"
        private const val KEY_CALL_VOICE_POLICY = "during_call_voice_policy"

        @Volatile
        private var instance: AccessibilityStateManager? = null

        fun get(context: Context): AccessibilityStateManager =
            instance ?: synchronized(this) {
                instance ?: AccessibilityStateManager(context.applicationContext).also { instance = it }
            }
    }
}
