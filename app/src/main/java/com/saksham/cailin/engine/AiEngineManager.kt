package com.saksham.cailin.engine

import com.saksham.cailin.data.EngineMode
import com.saksham.cailin.llm.LocalModelLoadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ActiveAiBackend(val label: String) {
    LOCAL("local ai"),
    CLOUD("cloud gemini")
}

data class EngineStatusSnapshot(
    val localAiLabel: String = "Model Missing",
    val modelLabel: String = "Not Loaded",
    val voiceLabel: String = "Ready",
    val offlineModeActive: Boolean = true,
    val activeBackend: ActiveAiBackend = ActiveAiBackend.LOCAL,
    val isOnline: Boolean = false
)

/**
 * Pure engine selection decision rules (unit-testable without Android dependencies).
 */
object EngineRoutingPolicy {
    fun resolveBackend(
        requestedMode: EngineMode,
        localAiEnabled: Boolean,
        isOnline: Boolean,
        hasApiKey: Boolean,
        cloudFallbackTriggered: Boolean
    ): ActiveAiBackend {
        if (cloudFallbackTriggered && localAiEnabled) {
            return ActiveAiBackend.LOCAL
        }
        return when (requestedMode) {
            EngineMode.LOCAL -> if (localAiEnabled) ActiveAiBackend.LOCAL else {
                if (isOnline && hasApiKey) ActiveAiBackend.CLOUD else ActiveAiBackend.LOCAL
            }
            EngineMode.AUTO -> {
                if (!isOnline || !hasApiKey || localAiEnabled) {
                    // Offline-first: prefer local AI by default unless user explicitly picks cloud.
                    if (localAiEnabled) ActiveAiBackend.LOCAL else ActiveAiBackend.CLOUD
                } else {
                    ActiveAiBackend.CLOUD
                }
            }
            EngineMode.CLOUD -> {
                if (isOnline && hasApiKey) ActiveAiBackend.CLOUD else ActiveAiBackend.LOCAL
            }
        }
    }

    fun isOfflineModeActive(
        isOnline: Boolean,
        activeBackend: ActiveAiBackend
    ): Boolean = !isOnline || activeBackend == ActiveAiBackend.LOCAL
}

/**
 * Tracks engine availability, automatic offline fallback, and user-facing status badges.
 * Never surfaces raw cloud API errors when Local AI can handle the request.
 */
class AiEngineManager {

    private val _status = MutableStateFlow(EngineStatusSnapshot())
    val status: StateFlow<EngineStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var cloudFallbackActive: Boolean = false

    fun markCloudFallback() {
        cloudFallbackActive = true
    }

    fun clearCloudFallback() {
        cloudFallbackActive = false
    }

    fun update(
        requestedMode: EngineMode,
        localAiEnabled: Boolean,
        isOnline: Boolean,
        hasApiKey: Boolean,
        modelInstalled: Boolean,
        modelLoadState: LocalModelLoadState,
        voiceReady: Boolean,
        voiceInfo: String = "Ready"
    ): EngineStatusSnapshot {
        if (!isOnline) {
            cloudFallbackActive = false
        }
        val activeBackend = EngineRoutingPolicy.resolveBackend(
            requestedMode = requestedMode,
            localAiEnabled = localAiEnabled,
            isOnline = isOnline,
            hasApiKey = hasApiKey,
            cloudFallbackTriggered = cloudFallbackActive
        )

        val modelLabel = when (modelLoadState) {
            LocalModelLoadState.LOADED -> "Loaded"
            LocalModelLoadState.LOADING -> "Loading"
            LocalModelLoadState.ERROR -> "Error"
            LocalModelLoadState.NOT_LOADED -> "Not Loaded"
        }

        val localAiLabel = when {
            !localAiEnabled -> "Disabled"
            modelLoadState == LocalModelLoadState.LOADED -> "Ready"
            modelLoadState == LocalModelLoadState.LOADING -> "Loading"
            modelLoadState == LocalModelLoadState.ERROR -> "Error"
            modelInstalled -> "Ready"
            else -> "Model Missing"
        }

        val offlineActive = EngineRoutingPolicy.isOfflineModeActive(isOnline, activeBackend)
        val snapshot = EngineStatusSnapshot(
            localAiLabel = localAiLabel,
            modelLabel = modelLabel,
            voiceLabel = if (voiceReady) voiceInfo else "Mic Needed",
            offlineModeActive = offlineActive,
            activeBackend = activeBackend,
            isOnline = isOnline
        )
        _status.value = snapshot
        return snapshot
    }
}
