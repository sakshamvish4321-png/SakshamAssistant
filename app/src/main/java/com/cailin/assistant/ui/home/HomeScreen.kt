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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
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
import com.cailin.assistant.ui.theme.waterGlassBackground
import com.cailin.assistant.ui.theme.waterGlassPill

/**
 * Google Pixel + Water Glassical Home Screen:
 * Clean Pixel Assistant header, translucent frosted water-glass navigation pills,
 * centered Sakura Orb, Pixel At-a-Glance status chips, and bottom assistant dock.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    orbState: OrbState,
    audioLevel: Float,
    statusText: String,
    liveCaption: String = "",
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
            .waterGlassBackground()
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

        // Top Pixel Water-Glass Bar
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .waterGlassPill(highlight = effectiveState != OrbState.STANDBY)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (effectiveState != OrbState.STANDBY) palette.glowCyan else palette.accent
                            )
                    )
                    Text(
                        text = "Cailin",
                        style = CailinTextStyles.actionMono,
                        color = palette.foreground
                    )
                }

                Row(
                    modifier = Modifier
                        .waterGlassPill()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TopGlassNavChip("Calls", onClick = onOpenCallScreen)
                    TopGlassNavChip("Control", onClick = onOpenControlCenter)
                    TopGlassNavChip("Workspace", onClick = onOpenWorkspace)
                    TopGlassNavChip("Settings", onClick = onOpenSettings, accent = true)
                }
            }

            // Pixel At-a-Glance status badges
            if (privateMode ||
                (dashboardEnabled && greetingText.isNotBlank()) ||
                accessibilityWarning ||
                activeCallLabel.isNotBlank() ||
                aiScreeningLabel.isNotBlank() ||
                updateAvailableLabel.isNotBlank()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (dashboardEnabled && greetingText.isNotBlank()) {
                        StatusGlassBadge(greetingText, onClick = {})
                    }
                    if (privateMode) {
                        StatusGlassBadge("Private mode", highlight = true, onClick = onTogglePrivateMode)
                    }
                    if (activeCallLabel.isNotBlank()) {
                        StatusGlassBadge(activeCallLabel, highlight = true, onClick = onOpenCallScreen)
                    }
                    if (aiScreeningLabel.isNotBlank()) {
                        StatusGlassBadge(aiScreeningLabel, highlight = true, onClick = onOpenAiScreening)
                    }
                    if (accessibilityWarning) {
                        StatusGlassBadge("Accessibility off · Fix", highlight = true, onClick = onOpenAccessibilitySettings)
                    }
                    if (updateAvailableLabel.isNotBlank()) {
                        StatusGlassBadge(updateAvailableLabel, highlight = true, onClick = onOpenUpdateCenter)
                    }
                }
            }
        }

        // Center Sakura Orb + Pixel Water-Glass Status Pill
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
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
                    .fillMaxWidth(0.74f)
                    .widthIn(max = 310.dp)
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

            Spacer(modifier = Modifier.height(22.dp))

            Box(
                modifier = Modifier
                    .waterGlassPill(highlight = effectiveState != OrbState.STANDBY)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOrbTap,
                        onLongClick = {
                            debugVisible = !debugVisible
                            if (debugVisible && debugState == null) {
                                debugState = orbState
                            }
                        }
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(
                    text = if (debugVisible && debugState != null) {
                        debugState!!.label
                    } else {
                        statusText.lowercase()
                    },
                    style = CailinTextStyles.statusMono,
                    color = if (effectiveState != OrbState.STANDBY) palette.foreground else palette.secondary,
                    textAlign = TextAlign.Center
                )
            }

            if (liveCaption.isNotBlank() && effectiveState != OrbState.STANDBY) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(shape = RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = liveCaption,
                        style = CailinTextStyles.body,
                        color = palette.foreground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Bottom Pixel Water-Glass Assistant Dock
        AnimatedVisibility(
            visible = !debugVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { it / 3 }
        ) {
            if (dashboardEnabled) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .liquidGlassSurface(shape = RoundedCornerShape(24.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${personalityLabel.lowercase()} · $sessionsToday calls · $memoryCount memories",
                            style = CailinTextStyles.statusMono,
                            color = palette.secondary
                        )
                        Text(
                            text = if (privateMode) "Private: ON" else "Private: OFF",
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            enabledCmds.forEach { cmd ->
                                Box(
                                    modifier = Modifier
                                        .waterGlassPill()
                                        .clickable { onRunCommand(cmd) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = cmd.trigger,
                                        style = CailinTextStyles.statusMono,
                                        color = palette.foreground
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                        .waterGlassPill()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Say \"Hey Cailin\" or tap orb",
                        style = CailinTextStyles.statusMono,
                        color = palette.secondary,
                        modifier = Modifier.clickable { onOrbTap() }
                    )
                    Text(
                        text = "Ask",
                        style = CailinTextStyles.actionMono,
                        color = palette.accent,
                        modifier = Modifier.clickable { onOpenWorkspace() }
                    )
                }
            }
        }

        if (debugVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(14.dp)
                    .liquidGlassSurface(shape = RoundedCornerShape(22.dp), highlight = true)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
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
                            color = if (selected) palette.accent else palette.secondary,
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
                            thumbColor = palette.accent,
                            activeTrackColor = palette.accent,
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

        if (showBatteryPrompt) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background.copy(alpha = 0.82f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(shape = RoundedCornerShape(28.dp), highlight = true)
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Background listening",
                        style = CailinTextStyles.pixelTitle,
                        color = palette.foreground
                    )
                    Text(
                        text = "Allow unrestricted battery use so \"Hey Cailin\" wake word stays active reliably even when your screen is off.",
                        style = CailinTextStyles.body,
                        color = palette.secondary
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(hairline)
                            .background(palette.divider.copy(alpha = 0.55f))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .waterGlassPill(highlight = true)
                                .clickable(onClick = onAcceptBatteryPrompt)
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Allow", style = CailinTextStyles.actionMono, color = palette.accent)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .waterGlassPill()
                                .clickable(onClick = onDismissBatteryPrompt)
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Later", style = CailinTextStyles.actionMono, color = palette.secondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopGlassNavChip(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalCailinPalette.current
    Text(
        text = label,
        style = CailinTextStyles.statusMono,
        color = if (accent) palette.accent else palette.foreground,
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 2.dp)
    )
}

@Composable
private fun StatusGlassBadge(
    text: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalCailinPalette.current
    Box(
        modifier = Modifier
            .waterGlassPill(highlight = highlight)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = CailinTextStyles.statusMono,
            color = if (highlight) palette.accent else palette.foreground
        )
    }
}
