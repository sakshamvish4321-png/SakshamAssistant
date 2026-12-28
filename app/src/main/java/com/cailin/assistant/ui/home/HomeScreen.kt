package com.cailin.assistant.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cailin.assistant.data.CustomCommand
import com.cailin.assistant.data.OrbColorMode
import com.cailin.assistant.data.OrbStyle
import com.cailin.assistant.ui.orb.CailinOrb
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.ui.orb.SakuraPerformanceMode
import com.cailin.assistant.ui.orb.SakuraPetalOverlay
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface

/**
 * Minimal monochrome home screen:
 * (1) centered orb, (2) one small monospace status line,
 * (3) plain text "settings" top-right, (4) hidden debug row on status long-press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    orbState: OrbState,
    audioLevel: Float,
    statusText: String,
    showBatteryPrompt: Boolean,
    orbStyle: OrbStyle = OrbStyle.CLASSIC,
    orbColorMode: OrbColorMode = OrbColorMode.MONOCHROME,
    orbSpeedScale: Float = 1.0f,
    sakuraEnabled: Boolean = true,
    sakuraPerfMode: SakuraPerformanceMode = SakuraPerformanceMode.HIGH,
    reducedMotion: Boolean = false,
    wakePulseTrigger: Long = 0L,
    privateMode: Boolean = false,
    dashboardEnabled: Boolean = false,
    greetingText: String = "",
    personalityLabel: String = "",
    sessionsToday: Int = 0,
    memoryCount: Int = 0,
    customCommands: List<CustomCommand> = emptyList(),
    accessibilityWarning: Boolean = false,
    activeCallLabel: String = "",
    aiScreeningLabel: String = "",
    updateAvailableLabel: String = "",
    onOpenAccessibilitySettings: () -> Unit = {},
    onOpenCallScreen: () -> Unit = {},
    onOpenAiScreening: () -> Unit = {},
    onOpenUpdateCenter: () -> Unit = {},
    onOpenReliability: () -> Unit = {},
    onRunCommand: (CustomCommand) -> Unit = {},
    onTogglePrivateMode: () -> Unit = {},
    onOpenControlCenter: () -> Unit = {},
    onOpenWorkspace: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOrbTap: () -> Unit,
    onAcceptBatteryPrompt: () -> Unit,
    onDismissBatteryPrompt: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    var debugVisible by remember { mutableStateOf(false) }
    var debugState by remember { mutableStateOf<OrbState?>(null) }
    var debugAudio by remember { mutableFloatStateOf(0.35f) }
    var debugPulse by remember { mutableStateOf(true) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }
    var orbCenterYPx by remember { mutableFloatStateOf(0f) }
    var orbRadiusPx by remember { mutableFloatStateOf(0f) }

    val effectiveState = if (debugVisible && debugState != null) debugState!! else orbState
    val effectiveAudio = if (debugVisible && debugState != null) debugAudio else audioLevel
    val centerYFrac = if (containerHeightPx > 1f && orbCenterYPx > 1f) {
        (orbCenterYPx / containerHeightPx).coerceIn(0.25f, 0.75f)
    } else {
        0.5f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (palette.isDark) {
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF0E172A),
                            palette.background
                        ),
                        center = Offset(0.5f, 0.45f),
                        radius = 1200f
                    )
                } else {
                    Brush.verticalGradient(listOf(palette.background, palette.background))
                }
            )
            .systemBarsPadding()
            .onGloballyPositioned { coords ->
                containerHeightPx = coords.size.height.toFloat()
            }
    ) {
        SakuraPetalOverlay(
            state = effectiveState,
            audioLevel = effectiveAudio,
            orbCenterYFraction = centerYFrac,
            orbRadiusPx = orbRadiusPx,
            enabled = sakuraEnabled,
            performanceMode = sakuraPerfMode,
            reducedMotion = reducedMotion,
            wakePulseTrigger = wakePulseTrigger
        )
        if (privateMode ||
            (dashboardEnabled && greetingText.isNotBlank()) ||
            accessibilityWarning ||
            activeCallLabel.isNotBlank() ||
            aiScreeningLabel.isNotBlank() ||
            updateAvailableLabel.isNotBlank()
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (dashboardEnabled && greetingText.isNotBlank()) {
                    Text(
                        text = greetingText.lowercase(),
                        style = CailinTextStyles.statusMono,
                        color = palette.foreground
                    )
                }
                if (privateMode) {
                    Text(
                        text = "private mode",
                        style = CailinTextStyles.statusMono,
                        color = palette.accent,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onTogglePrivateMode
                        )
                    )
                }
                if (activeCallLabel.isNotBlank()) {
                    Text(
                        text = activeCallLabel.lowercase(),
                        style = CailinTextStyles.statusMono,
                        color = palette.accent,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenCallScreen
                        )
                    )
                }
                if (aiScreeningLabel.isNotBlank()) {
                    Text(
                        text = aiScreeningLabel.lowercase(),
                        style = CailinTextStyles.statusMono,
                        color = palette.glowCyan,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenAiScreening
                        )
                    )
                }
                if (accessibilityWarning) {
                    Text(
                        text = "accessibility off -> fix",
                        style = CailinTextStyles.statusMono,
                        color = palette.accent,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenAccessibilitySettings
                        )
                    )
                }
                if (updateAvailableLabel.isNotBlank()) {
                    Text(
                        text = updateAvailableLabel.lowercase(),
                        style = CailinTextStyles.statusMono,
                        color = palette.accent,
                        modifier = Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpenUpdateCenter
                        )
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "calls",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenCallScreen
                )
            )
            Text(
                text = "control",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenControlCenter
                )
            )
            Text(
                text = "workspace",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenWorkspace
                )
            )
            Text(
                text = "settings",
                style = CailinTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenSettings
                )
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CailinOrb(
                state = effectiveState,
                audioLevel = effectiveAudio,
                pulseEnabled = if (debugVisible) debugPulse else true,
                orbStyle = orbStyle,
                orbColorMode = orbColorMode,
                speedScale = orbSpeedScale,
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .widthIn(max = 320.dp)
                    .aspectRatio(1f)
                    .onGloballyPositioned { coords ->
                        orbRadiusPx = coords.size.width * 0.42f
                        orbCenterYPx = coords.positionInRoot().y + coords.size.height * 0.5f
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOrbTap
                    )
            )

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = if (debugVisible && debugState != null) {
                    debugState!!.label
                } else {
                    statusText.lowercase()
                },
                style = CailinTextStyles.statusMono,
                color = palette.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = {
                        debugVisible = !debugVisible
                        if (debugVisible && debugState == null) {
                            debugState = orbState
                        }
                    }
                )
            )
        }

        AnimatedVisibility(
            visible = dashboardEnabled && !debugVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { it / 3 }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .liquidGlassSurface(shape = RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${personalityLabel.lowercase()} · $sessionsToday calls · $memoryCount mem",
                            style = CailinTextStyles.statusMono,
                            color = palette.secondary
                        )
                        Text(
                            text = if (privateMode) "private:on" else "private:off",
                            style = CailinTextStyles.statusMono,
                            color = if (privateMode) palette.glowCyan else palette.secondary,
                            modifier = Modifier.clickable { onTogglePrivateMode() }
                        )
                    }
                    val enabledCmds = customCommands.filter { it.enabled }
                    if (enabledCmds.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            enabledCmds.forEach { cmd ->
                                Text(
                                    text = "> ${cmd.trigger.lowercase()}",
                                    style = CailinTextStyles.actionMono,
                                    color = palette.foreground,
                                    modifier = Modifier
                                        .clickable { onRunCommand(cmd) }
                                        .padding(vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (debugVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(palette.background)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(hairline)
                        .background(palette.divider)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        OrbState.entries.forEach { st ->
                            val selected = debugState == st
                            Text(
                                text = st.label,
                                style = CailinTextStyles.statusMono,
                                color = if (selected) palette.foreground else palette.secondary,
                                modifier = Modifier.clickable { debugState = st }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Slider(
                            value = debugAudio,
                            onValueChange = { debugAudio = it },
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = palette.foreground,
                                activeTrackColor = palette.foreground,
                                inactiveTrackColor = palette.divider
                            )
                        )
                        Text(
                            text = if (debugPulse) "pulse:on" else "pulse:off",
                            style = CailinTextStyles.statusMono,
                            color = palette.foreground,
                            modifier = Modifier.clickable { debugPulse = !debugPulse }
                        )
                    }
                }
            }
        }

        if (showBatteryPrompt) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background.copy(alpha = 0.86f))
                    .padding(28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(shape = RoundedCornerShape(20.dp), highlight = true)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "background listening",
                        style = CailinTextStyles.statusMono,
                        color = palette.glowCyan
                    )
                    Text(
                        text = "allow unrestricted battery use so wake word keeps working when the screen is off.",
                        style = CailinTextStyles.body,
                        color = palette.foreground
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(hairline)
                            .background(palette.divider)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        Text(
                            text = "allow",
                            style = CailinTextStyles.actionMono,
                            color = palette.accent,
                            modifier = Modifier
                                .clickable(onClick = onAcceptBatteryPrompt)
                                .padding(vertical = 8.dp)
                        )
                        Text(
                            text = "later",
                            style = CailinTextStyles.actionMono,
                            color = palette.secondary,
                            modifier = Modifier
                                .clickable(onClick = onDismissBatteryPrompt)
                                .padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}
