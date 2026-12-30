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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.call.ActiveCallSnapshot
import com.cailin.assistant.call.CallControlMode
import com.cailin.assistant.call.DuringCallVoicePolicy
import com.cailin.assistant.service.AccessibilityServiceStatus
import com.cailin.assistant.service.AssistantControlState
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassPill
import com.cailin.assistant.wake.WakeEngineStatus

data class ReliabilityMetric(
    val title: String,
    val status: String,
    val healthy: Boolean,
    val explanation: String,
    val actionLabel: String = "",
    val onAction: (() -> Unit)? = null
)

/**
 * Module 8 & Module 4 Dashboard:
 * Shows all 10 live permission/reliability statuses with clear explanations,
 * Accessibility disabled warning, and the 5 separate Assistant controls.
 */
@Composable
fun ReliabilityDashboardScreen(
    controlState: AssistantControlState,
    callSnapshot: ActiveCallSnapshot,
    callControlMode: CallControlMode,
    isDefaultDialer: Boolean,
    inCallServiceConnected: Boolean,
    hasPhonePermissions: Boolean,
    hasContactsPermission: Boolean,
    hasCalendarPermission: Boolean,
    hasMicPermission: Boolean,
    hasNotificationPermission: Boolean,
    hasNotificationListener: Boolean,
    hasOverlayPermission: Boolean,
    backgroundServiceRunning: Boolean,
    batteryUnrestricted: Boolean,
    wakeStatus: WakeEngineStatus,
    onStopAiProcessing: () -> Unit,
    onToggleVoicePause: () -> Unit,
    onToggleAutomationPause: () -> Unit,
    onResumeAssistant: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestPhonePermissions: () -> Unit,
    onRequestDefaultDialer: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onToggleBackgroundService: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onSelectDuringCallVoicePolicy: (DuringCallVoicePolicy) -> Unit,
    onOpenCallScreen: () -> Unit,
    hasCallScreeningRole: Boolean = false,
    aiScreeningEnabled: Boolean = false,
    voiceMatchEnrolled: Boolean = false,
    onRequestCallScreeningRole: () -> Unit = {},
    onOpenAiScreening: () -> Unit = {},
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    val metrics = listOf(
        ReliabilityMetric(
            title = "1. phone permissions",
            status = if (hasPhonePermissions) "granted" else "missing",
            healthy = hasPhonePermissions,
            explanation = "Needed to detect incoming/outgoing calls, answer or end calls, and look up caller contacts.",
            actionLabel = if (hasPhonePermissions) "" else "grant",
            onAction = if (hasPhonePermissions) null else onRequestPhonePermissions
        ),
        ReliabilityMetric(
            title = "2. default dialer role",
            status = if (isDefaultDialer) "cailin (active)" else "system dialer",
            healthy = isDefaultDialer,
            explanation = "Optional explicit role required by Android for InCallService (hold, mute, audio route, custom call screen). Cailin never replaces your dialer silently.",
            actionLabel = if (isDefaultDialer) "open call ui" else "request role",
            onAction = if (isDefaultDialer) onOpenCallScreen else onRequestDefaultDialer
        ),
        ReliabilityMetric(
            title = "3. call service status",
            status = if (inCallServiceConnected) "InCallService bound" else callControlMode.label,
            healthy = inCallServiceConnected || hasPhonePermissions,
            explanation = "Tracks whether Telecom InCallService or companion TelephonyCallback is active.",
            actionLabel = "open call ui",
            onAction = onOpenCallScreen
        ),
        ReliabilityMetric(
            title = "4. accessibility service",
            status = controlState.accessibilityStatus.label,
            healthy = controlState.accessibilityStatus == AccessibilityServiceStatus.CONNECTED,
            explanation = "Required for reading on-screen UI labels and user-approved taps. Stopping Cailin never turns this off.",
            actionLabel = "android settings",
            onAction = onOpenAccessibilitySettings
        ),
        ReliabilityMetric(
            title = "5. microphone permission",
            status = if (hasMicPermission) "granted" else "missing",
            healthy = hasMicPermission,
            explanation = "Needed for 'Hey Cailin' wake word detection and voice assistant sessions.",
            actionLabel = if (hasMicPermission) "" else "grant",
            onAction = if (hasMicPermission) null else onRequestMicPermission
        ),
        ReliabilityMetric(
            title = "6. notification permission",
            status = buildString {
                append(if (hasNotificationPermission) "post:on" else "post:off")
                append(" · ")
                append(if (hasNotificationListener) "read:on" else "read:off")
            },
            healthy = hasNotificationPermission,
            explanation = "Post permission keeps Cailin's background indicator & during-call cards visible; listener access reads non-banking notifications.",
            actionLabel = if (!hasNotificationPermission) "allow post" else if (!hasNotificationListener) "listener settings" else "",
            onAction = if (!hasNotificationPermission) onRequestNotificationPermission else if (!hasNotificationListener) onOpenNotificationListenerSettings else null
        ),
        ReliabilityMetric(
            title = "7. background service",
            status = "${if (backgroundServiceRunning) "running" else "stopped"} · ${if (batteryUnrestricted) "unrestricted" else "optimized"}",
            healthy = backgroundServiceRunning,
            explanation = "Foreground service keeps offline wake word responsive with screen off.",
            actionLabel = if (backgroundServiceRunning) "stop svc" else "start svc",
            onAction = onToggleBackgroundService
        ),
        ReliabilityMetric(
            title = "8. wake word status",
            status = when {
                controlState.voiceListeningPaused -> "paused by user"
                wakeStatus.running -> "${wakeStatus.statusText} (${wakeStatus.activePhrasesCount})"
                else -> wakeStatus.statusText
            },
            healthy = wakeStatus.running && !controlState.voiceListeningPaused,
            explanation = "Offline Vosk wake engine listening for registered Hindi/English/Hinglish triggers."
        ),
        ReliabilityMetric(
            title = "9. automation status",
            status = controlState.automationStatusLabel(),
            healthy = controlState.canAutomate(),
            explanation = "Software gate for smart accessibility automation. You can pause automation without disabling Android Accessibility.",
            actionLabel = if (controlState.automationPaused) "resume" else "pause",
            onAction = onToggleAutomationPause
        ),
        ReliabilityMetric(
            title = "10. active call status",
            status = if (callSnapshot.phase.isOngoingOrRinging()) {
                "${callSnapshot.phase.label} · ${callSnapshot.bestCallerTitle()} (${callSnapshot.formattedDuration()})"
            } else {
                callSnapshot.phase.label
            },
            healthy = true,
            explanation = "Live call state and duration. Automatically triggers silent During-Call Assistant mode during calls.",
            actionLabel = "call screen",
            onAction = onOpenCallScreen
        ),
        ReliabilityMetric(
            title = "11. ai call screening role",
            status = "${if (hasCallScreeningRole) "granted" else "missing"} · ${if (aiScreeningEnabled) "active" else "off"}",
            healthy = hasCallScreeningRole,
            explanation = "Screens unknown calls in Hindi/Hinglish via carrier forwarding while letting contacts & takeover calls ring.",
            actionLabel = if (!hasCallScreeningRole) "grant role" else "ai screening",
            onAction = if (!hasCallScreeningRole) onRequestCallScreeningRole else onOpenAiScreening
        ),
        ReliabilityMetric(
            title = "12. lock screen & wake",
            status = if (voiceMatchEnrolled) "voice match ready" else "wake & prompt ready",
            healthy = true,
            explanation = "Supports hands-free 'phone wake up karo' and 'lock screen kholo' with Voice Match or system PIN/biometric prompt."
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Reliability & Permissions", style = CailinTextStyles.pixelTitle, color = palette.foreground)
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

        // Accessibility disabled warning
        if (controlState.accessibilityStatus != AccessibilityServiceStatus.CONNECTED) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(shape = RoundedCornerShape(14.dp), highlight = true)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (controlState.manuallyDisabledWarning) {
                        "warning: accessibility was turned off in android settings"
                    } else {
                        "accessibility service unavailable (${controlState.accessibilityStatus.label})"
                    },
                    style = CailinTextStyles.statusMono,
                    color = palette.accent
                )
                Text(
                    text = "Android requires you to re-enable Accessibility manually. Smart UI automation is safely paused until enabled.",
                    style = CailinTextStyles.body,
                    color = palette.foreground
                )
                Text(
                    text = "open accessibility settings ->",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onOpenAccessibilitySettings() }
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        // 5 Separate Assistant Controls
        SectionLabel("independent assistant controls")
        Text(
            text = "Stopping AI or pausing voice/automation never disables Android Accessibility.",
            style = CailinTextStyles.statusMono,
            color = palette.secondary,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(shape = RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ControlRow(
                title = "1. stop ai processing",
                status = if (controlState.aiProcessingActive) "active -> tap to stop" else "idle",
                accent = controlState.aiProcessingActive,
                onClick = onStopAiProcessing
            )
            ControlRow(
                title = "2. pause voice listening",
                status = if (controlState.voiceListeningPaused) "paused" else "active -> pause",
                accent = controlState.voiceListeningPaused,
                onClick = onToggleVoicePause
            )
            ControlRow(
                title = "3. pause automation",
                status = if (controlState.automationPaused) "paused" else "active -> pause",
                accent = controlState.automationPaused,
                onClick = onToggleAutomationPause
            )
            ControlRow(
                title = "4. resume assistant",
                status = "restore voice & automation",
                accent = controlState.voiceListeningPaused || controlState.automationPaused,
                onClick = onResumeAssistant
            )
            ControlRow(
                title = "5. accessibility service status",
                status = controlState.accessibilityStatus.label,
                accent = controlState.accessibilityStatus != AccessibilityServiceStatus.CONNECTED,
                onClick = onOpenAccessibilitySettings
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        SectionLabel("during-call voice behavior")
        Text(
            text = controlState.duringCallVoicePolicy.description,
            style = CailinTextStyles.statusMono,
            color = palette.secondary,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        ChipSelectorRow(
            options = DuringCallVoicePolicy.entries.map { it.label },
            selected = controlState.duringCallVoicePolicy.label,
            onSelect = { lbl ->
                onSelectDuringCallVoicePolicy(DuringCallVoicePolicy.entries.first { it.label == lbl })
            }
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (hasOverlayPermission) "floating call pill: permitted" else "floating call pill: off",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = if (hasOverlayPermission) "manage" else "allow overlay",
                style = CailinTextStyles.actionMono,
                color = palette.accent,
                modifier = Modifier.clickable { onOpenOverlaySettings() }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "contacts: ${if (hasContactsPermission) "on" else "off"} · calendar: ${if (hasCalendarPermission) "on" else "off"}",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            if (!hasCalendarPermission) {
                Text(
                    text = "allow calendar",
                    style = CailinTextStyles.actionMono,
                    color = palette.accent,
                    modifier = Modifier.clickable { onRequestCalendarPermission() }
                )
            }
        }

        Hairline(hairline)
        SectionLabel("system & permission diagnostics (12 checks)")

        metrics.forEach { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item.title, style = CailinTextStyles.body, color = palette.foreground)
                    Text(
                        text = item.status,
                        style = CailinTextStyles.statusMono,
                        color = if (item.healthy) palette.foreground else palette.accent
                    )
                }
                Text(item.explanation, style = CailinTextStyles.statusMono, color = palette.secondary)
                if (item.actionLabel.isNotBlank() && item.onAction != null) {
                    Text(
                        text = "${item.actionLabel} ->",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clickable { item.onAction.invoke() }
                    )
                }
            }
            Hairline(hairline)
        }

        Spacer(modifier = Modifier.height(36.dp))
    }
}

@Composable
private fun ControlRow(
    title: String,
    status: String,
    accent: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalCailinPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = CailinTextStyles.body, color = palette.foreground)
        Text(
            text = status,
            style = CailinTextStyles.statusMono,
            color = if (accent) palette.accent else palette.secondary
        )
    }
}
