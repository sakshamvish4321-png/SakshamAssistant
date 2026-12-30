package com.cailin.assistant.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.data.DiagnosticEvent
import com.cailin.assistant.data.LlmProviderType
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.data.VoiceEnginePolicy
import com.cailin.assistant.service.AccessibilityServiceStatus
import com.cailin.assistant.service.AssistantControlState
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill
import com.cailin.assistant.wake.WakeEngineStatus
import java.util.Locale

/**
 * Section 7: Futuristic Assistant Control Center dashboard.
 */
@Composable
fun ControlCenterScreen(
    orbState: OrbState,
    wakeStatus: WakeEngineStatus,
    hasMicPermission: Boolean,
    serviceRunning: Boolean,
    startOnBoot: Boolean,
    continuousListening: Boolean,
    batteryUnrestricted: Boolean,
    isOnline: Boolean,
    routerConfig: LlmRouterConfig,
    voiceSpeed: Float,
    voicePitch: Float,
    sakuraEnabled: Boolean,
    sakuraPerfMode: String,
    reducedMotion: Boolean,
    diagnostics: List<DiagnosticEvent>,
    onRequestMicPermission: () -> Unit,
    onToggleService: (Boolean) -> Unit,
    onToggleStartOnBoot: (Boolean) -> Unit,
    onToggleContinuousListening: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onSelectVoiceEngine: (VoiceEnginePolicy) -> Unit,
    onSetVoiceSpeed: (Float) -> Unit,
    onSetVoicePitch: (Float) -> Unit,
    onToggleSakura: (Boolean) -> Unit,
    onSelectSakuraPerf: (String) -> Unit,
    onToggleReducedMotion: (Boolean) -> Unit,
    onOpenWakeWordSettings: () -> Unit,
    onOpenPersonalization: () -> Unit,
    controlState: AssistantControlState = AssistantControlState(),
    onStopAiProcessing: () -> Unit = {},
    onToggleVoicePause: () -> Unit = {},
    onToggleAutomationPause: () -> Unit = {},
    onResumeAssistant: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
    onOpenReliabilityDashboard: () -> Unit = {},
    onOpenUpdateCenter: () -> Unit = {},
    onOpenCallScreen: () -> Unit = {},
    onOpenAiScreening: () -> Unit = {},
    wakeScreenOnHeyCailin: Boolean = true,
    autoDismissSwipeLock: Boolean = true,
    lockscreenQuickAssist: Boolean = true,
    onToggleWakeScreenOnHeyCailin: (Boolean) -> Unit = {},
    onToggleAutoDismissSwipeLock: (Boolean) -> Unit = {},
    onToggleLockscreenQuickAssist: (Boolean) -> Unit = {},
    onTestWakeScreen: () -> Unit = {},
    onTestUnlockScreen: () -> Unit = {},
    onOpenGeminiModels: () -> Unit = {},
    lastCrashReport: String = "",
    onCopyCrashReport: (String) -> Unit = {},
    onClearCrashReport: () -> Unit = {},
    onClearDiagnostics: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    val activeModelLabel = when (routerConfig.preferredProvider) {
        LlmProviderType.GEMINI -> if (routerConfig.reasoningMode) routerConfig.geminiReasoningModel else routerConfig.geminiFastModel
        LlmProviderType.OPENAI -> routerConfig.openaiModel
        LlmProviderType.ANTHROPIC -> routerConfig.anthropicModel
        LlmProviderType.CUSTOM_OPENAI -> routerConfig.customModel.ifBlank { "custom" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Control Center", style = CailinTextStyles.pixelTitle, color = palette.foreground)
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .waterGlassPill()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Back",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent
                )
            }
        }

        // Live Telemetry Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(16.dp), highlight = serviceRunning)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusMetricRow("assistant status", orbState.label, palette.accent)
            StatusMetricRow("wake word", if (wakeStatus.running) wakeStatus.statusText else "paused (${wakeStatus.statusText})", if (wakeStatus.running) palette.accent else palette.secondary)
            StatusMetricRow("microphone", if (hasMicPermission) "granted" else "missing", if (hasMicPermission) palette.foreground else palette.accent)
            StatusMetricRow("background service", if (serviceRunning) "running" else "stopped", if (serviceRunning) palette.accent else palette.secondary)
            StatusMetricRow("accessibility", controlState.accessibilityStatus.label, if (controlState.accessibilityStatus == AccessibilityServiceStatus.CONNECTED) palette.foreground else palette.accent)
            StatusMetricRow("automation", controlState.automationStatusLabel(), if (controlState.canAutomate()) palette.foreground else palette.secondary)
            StatusMetricRow("network", if (isOnline) "online" else "offline", palette.foreground)
            StatusMetricRow("live voice model", routerConfig.effectiveGeminiLiveModel().removePrefix("models/"), palette.accent)
            StatusMetricRow("chat ai model", "${routerConfig.preferredProvider.label} · $activeModelLabel", palette.foreground)
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("stop ai", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onStopAiProcessing() })
            Text(if (controlState.voiceListeningPaused) "resume voice" else "pause voice", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onToggleVoicePause() })
            Text(if (controlState.automationPaused) "resume auto" else "pause auto", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onToggleAutomationPause() })
            Text("resume all", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onResumeAssistant() })
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("reliability dashboard", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onOpenReliabilityDashboard() })
            Text("ai screening", style = CailinTextStyles.actionMono, color = palette.glowCyan, modifier = Modifier.clickable { onOpenAiScreening() })
            Text("call screen", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onOpenCallScreen() })
            Text("updates", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onOpenUpdateCenter() })
        }
        if (controlState.accessibilityStatus != AccessibilityServiceStatus.CONNECTED) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "accessibility unavailable -> open android accessibility settings",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable { onOpenAccessibilitySettings() }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (!hasMicPermission) {
                Text("grant mic", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onRequestMicPermission() })
            } else {
                Text(
                    text = if (serviceRunning) "stop service" else "start service",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onToggleService(!serviceRunning) }
                )
            }
            Text("wake word settings", style = CailinTextStyles.actionMono, color = palette.foreground, modifier = Modifier.clickable { onOpenWakeWordSettings() })
        }
        Hairline(hairline)

        // Startup & Background Controls
        SectionLabel("always-ready & boot")
        ToggleLine("start on boot (after reboot)", startOnBoot) { onToggleStartOnBoot(!startOnBoot) }
        ToggleLine("continuous listening mode", continuousListening) { onToggleContinuousListening(!continuousListening) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenBatterySettings() }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("battery optimization", style = CailinTextStyles.body, color = palette.foreground)
            Text(
                text = if (batteryUnrestricted) "unrestricted" else "optimize -> fix",
                style = CailinTextStyles.statusMono,
                color = if (batteryUnrestricted) palette.secondary else palette.accent
            )
        }
        Hairline(hairline)

        // Wake & Lock Screen Controls
        SectionLabel("wake & lock screen")
        ToggleLine("wake screen on 'hey cailin'", wakeScreenOnHeyCailin) {
            onToggleWakeScreenOnHeyCailin(!wakeScreenOnHeyCailin)
        }
        ToggleLine("auto-dismiss swipe lock screen", autoDismissSwipeLock) {
            onToggleAutoDismissSwipeLock(!autoDismissSwipeLock)
        }
        ToggleLine("lock screen quick assist orb", lockscreenQuickAssist) {
            onToggleLockscreenQuickAssist(!lockscreenQuickAssist)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("test wake screen ->", style = CailinTextStyles.actionMono, color = palette.glowCyan, modifier = Modifier.clickable { onTestWakeScreen() })
            Text("test open lock ->", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onTestUnlockScreen() })
        }
        Hairline(hairline)

        // Voice Engine & Speed/Pitch
        SectionLabel("voice engine & tuning")
        ChipSelectorRow(
            options = VoiceEnginePolicy.entries.map { it.label },
            selected = routerConfig.voiceEnginePolicy.label,
            onSelect = { lbl -> onSelectVoiceEngine(VoiceEnginePolicy.entries.first { it.label == lbl }) }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("speed", style = CailinTextStyles.statusMono, color = palette.secondary)
            Slider(
                value = voiceSpeed,
                onValueChange = onSetVoiceSpeed,
                valueRange = 0.70f..1.40f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent, inactiveTrackColor = palette.divider)
            )
            Text(String.format(Locale.US, "%.2fx", voiceSpeed), style = CailinTextStyles.statusMono, color = palette.foreground)
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("pitch", style = CailinTextStyles.statusMono, color = palette.secondary)
            Slider(
                value = voicePitch,
                onValueChange = onSetVoicePitch,
                valueRange = 0.80f..1.25f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent, inactiveTrackColor = palette.divider)
            )
            Text(String.format(Locale.US, "%.2fx", voicePitch), style = CailinTextStyles.statusMono, color = palette.foreground)
        }
        Hairline(hairline)

        // Sakura Holographic Orbit Controls
        SectionLabel("sakura petal orbit")
        ToggleLine("sakura petal animation", sakuraEnabled) { onToggleSakura(!sakuraEnabled) }
        ToggleLine("reduced motion mode", reducedMotion) { onToggleReducedMotion(!reducedMotion) }
        Text("performance mode", style = CailinTextStyles.statusMono, color = palette.secondary)
        ChipSelectorRow(
            options = listOf("high", "balanced", "low"),
            selected = sakuraPerfMode,
            onSelect = onSelectSakuraPerf
        )
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("gemini models", style = CailinTextStyles.actionMono, color = palette.glowCyan, modifier = Modifier.clickable { onOpenGeminiModels() })
            Text("orb & theme personalization", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onOpenPersonalization() })
        }
        Hairline(hairline)

        if (lastCrashReport.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("last crash log", style = CailinTextStyles.statusMono, color = palette.sakuraPink)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("copy", style = CailinTextStyles.actionMono, color = palette.accent, modifier = Modifier.clickable { onCopyCrashReport(lastCrashReport) })
                    Text("clear", style = CailinTextStyles.actionMono, color = palette.secondary, modifier = Modifier.clickable { onClearCrashReport() })
                }
            }
            Text(
                text = lastCrashReport.take(900),
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Hairline(hairline)
        }

        // Diagnostics Log
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("diagnostics (${diagnostics.size})", style = CailinTextStyles.statusMono, color = palette.secondary)
            Text("clear", style = CailinTextStyles.statusMono, color = palette.secondary, modifier = Modifier.clickable { onClearDiagnostics() })
        }
        if (diagnostics.isEmpty()) {
            Text("no events logged yet", style = CailinTextStyles.statusMono, color = palette.secondary)
        } else {
            diagnostics.takeLast(12).reversed().forEach { ev ->
                Text(
                    text = "${ev.formattedTime()} [${ev.tag}] ${ev.message}",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary,
                    modifier = Modifier.padding(vertical = 2.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
private fun StatusMetricRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color) {
    val palette = LocalCailinPalette.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = CailinTextStyles.statusMono, color = palette.secondary)
        Text(value, style = CailinTextStyles.statusMono, color = valueColor)
    }
}
