package com.saksham.cailin.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.saksham.cailin.engine.EngineStatusSnapshot
import com.saksham.cailin.ui.orb.OrbState
import com.saksham.cailin.ui.orb.SakshamOrb
import com.saksham.cailin.ui.theme.LocalSakshamPalette
import com.saksham.cailin.ui.theme.SakshamTextStyles

/**
 * Minimal monochrome home screen preserving the 3D Fibonacci orb,
 * adding offline-first Local AI status indicators, continuous voice toggle,
 * and quick access to text chat & settings.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    orbState: OrbState,
    audioLevel: Float,
    statusText: String,
    liveTranscript: String,
    engineStatus: EngineStatusSnapshot,
    localAiEnabled: Boolean,
    voiceConversationMode: Boolean,
    showBatteryPrompt: Boolean,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
    onToggleLocalAi: () -> Unit,
    onToggleVoiceConversation: () -> Unit,
    onOrbTap: () -> Unit,
    onAcceptBatteryPrompt: () -> Unit,
    onDismissBatteryPrompt: () -> Unit
) {
    val palette = LocalSakshamPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }

    var debugVisible by remember { mutableStateOf(false) }
    var debugState by remember { mutableStateOf<OrbState?>(null) }
    var debugAudio by remember { mutableFloatStateOf(0.35f) }
    var debugPulse by remember { mutableStateOf(true) }

    val effectiveState = if (debugVisible && debugState != null) debugState!! else orbState
    val effectiveAudio = if (debugVisible && debugState != null) debugAudio else audioLevel

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "chat",
                style = SakshamTextStyles.actionMono,
                color = palette.secondary,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenChat
                )
            )
            Text(
                text = if (engineStatus.offlineModeActive) "offline mode" else "online",
                style = SakshamTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "settings",
                style = SakshamTextStyles.actionMono,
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
            SakshamOrb(
                state = effectiveState,
                audioLevel = effectiveAudio,
                pulseEnabled = if (debugVisible) debugPulse else true,
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .widthIn(max = 310.dp)
                    .aspectRatio(1f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOrbTap
                    )
            )

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = if (debugVisible && debugState != null) {
                    debugState!!.label
                } else {
                    statusText.lowercase()
                },
                style = SakshamTextStyles.statusMono,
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

            if (liveTranscript.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = liveTranscript,
                    style = SakshamTextStyles.caption,
                    color = palette.foreground,
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }
        }

        if (!debugVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Local AI: ${engineStatus.localAiLabel} · Model: ${engineStatus.modelLabel}\nVoice: ${engineStatus.voiceLabel} · Offline Mode: ${if (engineStatus.offlineModeActive) "Active" else "Inactive"}",
                    style = SakshamTextStyles.statusMono,
                    color = palette.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(hairline)
                        .background(palette.divider)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (localAiEnabled) "local ai: on" else "local ai: off",
                        style = SakshamTextStyles.actionMono,
                        color = if (localAiEnabled) palette.foreground else palette.secondary,
                        modifier = Modifier
                            .clickable(onClick = onToggleLocalAi)
                            .padding(vertical = 4.dp)
                    )
                    Text(
                        text = if (voiceConversationMode) "voice conv: on" else "voice conv: off",
                        style = SakshamTextStyles.actionMono,
                        color = if (voiceConversationMode) palette.foreground else palette.secondary,
                        modifier = Modifier
                            .clickable(onClick = onToggleVoiceConversation)
                            .padding(vertical = 4.dp)
                    )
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
                                style = SakshamTextStyles.statusMono,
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
                            style = SakshamTextStyles.statusMono,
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
                    .background(palette.background.copy(alpha = 0.94f))
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "background listening",
                        style = SakshamTextStyles.statusMono,
                        color = palette.secondary
                    )
                    Text(
                        text = "allow unrestricted battery use so wake word keeps working when the screen is off.",
                        style = SakshamTextStyles.body,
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
                            style = SakshamTextStyles.actionMono,
                            color = palette.foreground,
                            modifier = Modifier
                                .clickable(onClick = onAcceptBatteryPrompt)
                                .padding(vertical = 8.dp)
                        )
                        Text(
                            text = "later",
                            style = SakshamTextStyles.actionMono,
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
