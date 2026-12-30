package com.cailin.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.wake.VoiceMatchResult
import com.cailin.assistant.wake.VoiceMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun VoiceMatchScreen(
    hasVoicePrint: Boolean,
    voiceMatchEnabled: Boolean,
    wakeGuardEnabled: Boolean = false,
    threshold: Float = 0.68f,
    hasMicPermission: () -> Boolean,
    onRequestMicPermission: () -> Unit,
    onPauseWakeWord: () -> Unit,
    onResumeWakeWord: () -> Unit,
    onValidateSample: (ByteArray) -> Boolean,
    onEnrollSamples: (List<ByteArray>) -> Boolean,
    onTestMatch: (ByteArray) -> VoiceMatchResult,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleWakeGuard: (Boolean) -> Unit = {},
    onChangeThreshold: (Float) -> Unit = {},
    onClearVoicePrint: () -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    var liveLevel by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp, bottom = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "voice match",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
            Text(
                text = "back",
                style = CailinTextStyles.actionMono,
                color = palette.foreground,
                modifier = Modifier
                    .clickable(
                        enabled = !busy,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onBack
                    )
                    .padding(vertical = 4.dp)
            )
        }

        Text(
            text = "verify your voice when unlocking the phone with 'hey cailin'. swipe lockscreens unlock hands-free; pin or biometric locks wake and open the system unlock prompt.",
            style = CailinTextStyles.body,
            color = palette.foreground
        )

        Spacer(modifier = Modifier.height(28.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        // Unlock toggle row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy && hasVoicePrint) {
                    onToggleEnabled(!voiceMatchEnabled)
                }
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "unlock on voice match",
                style = CailinTextStyles.rowTitle,
                color = if (hasVoicePrint) palette.foreground else palette.secondary
            )
            Text(
                text = when {
                    !hasVoicePrint -> "enroll first"
                    voiceMatchEnabled -> "on"
                    else -> "off"
                },
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        // Gemini-style speaker-only wake guard row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy && hasVoicePrint) {
                    onToggleWakeGuard(!wakeGuardEnabled)
                }
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "speaker-only wake word",
                    style = CailinTextStyles.rowTitle,
                    color = if (hasVoicePrint) palette.foreground else palette.secondary
                )
                Text(
                    text = "only respond to your voice (like gemini voice match)",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
            }
            Text(
                text = when {
                    !hasVoicePrint -> "enroll first"
                    wakeGuardEnabled -> "on"
                    else -> "off"
                },
                style = CailinTextStyles.statusMono,
                color = if (wakeGuardEnabled && hasVoicePrint) palette.accent else palette.secondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        // Enroll row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy) {
                    if (!hasMicPermission()) {
                        onRequestMicPermission()
                        statusMessage = "allow microphone permission first"
                        return@clickable
                    }
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { onPauseWakeWord() }
                            val prompts = listOf(
                                "say 'hey cailin'",
                                "say 'ok cailin'",
                                "say 'hey cailin, what is the weather?'"
                            )
                            val collected = mutableListOf<ByteArray>()
                            var step = 1
                            while (step <= prompts.size) {
                                statusMessage = "${prompts[step - 1]} (sample $step of ${prompts.size})..."
                                val pcm = withContext(Dispatchers.IO) {
                                    VoiceMatcher.captureSampleBlocking(2_400L) { lvl ->
                                        liveLevel = lvl
                                    }
                                }
                                val valid = pcm != null && withContext(Dispatchers.IO) {
                                    onValidateSample(pcm)
                                }
                                if (valid) {
                                    collected.add(pcm!!)
                                    statusMessage = "sample $step captured"
                                    step++
                                    delay(500)
                                } else {
                                    statusMessage = "could not hear voice clearly, retrying sample $step..."
                                    delay(800)
                                }
                            }
                            val saved = withContext(Dispatchers.IO) { onEnrollSamples(collected) }
                            statusMessage = if (saved) {
                                "voiceprint enrolled and unlock enabled"
                            } else {
                                "enrollment failed, please try again"
                            }
                        } finally {
                            liveLevel = 0f
                            withContext(Dispatchers.IO) { onResumeWakeWord() }
                            busy = false
                        }
                    }
                }
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (hasVoicePrint) "re-enroll voice" else "enroll voice",
                style = CailinTextStyles.rowTitle,
                color = palette.foreground
            )
            Text(
                text = if (busy) "listening" else "3 samples",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        // Test match row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !busy && hasVoicePrint) {
                    if (!hasMicPermission()) {
                        onRequestMicPermission()
                        statusMessage = "allow microphone permission first"
                        return@clickable
                    }
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { onPauseWakeWord() }
                            statusMessage = "speak now to test voice match..."
                            val pcm = withContext(Dispatchers.IO) {
                                VoiceMatcher.captureSampleBlocking(2_400L) { lvl ->
                                    liveLevel = lvl
                                }
                            }
                            if (pcm == null) {
                                statusMessage = "microphone capture failed"
                            } else {
                                val res = withContext(Dispatchers.IO) { onTestMatch(pcm) }
                                val pct = (res.score * 100f).roundToInt().coerceIn(0, 100)
                                statusMessage = when {
                                    !res.speechDetected -> "no speech detected"
                                    res.matched -> "matched ($pct%)"
                                    else -> "no match ($pct%)"
                                }
                            }
                        } finally {
                            liveLevel = 0f
                            withContext(Dispatchers.IO) { onResumeWakeWord() }
                            busy = false
                        }
                    }
                }
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "test voice match",
                style = CailinTextStyles.rowTitle,
                color = if (hasVoicePrint) palette.foreground else palette.secondary
            )
            Text(
                text = "verify",
                style = CailinTextStyles.statusMono,
                color = palette.secondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(hairline)
                .background(palette.divider)
        )

        if (hasVoicePrint) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "match threshold",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
                Slider(
                    value = threshold,
                    onValueChange = onChangeThreshold,
                    valueRange = 0.55f..0.88f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                        inactiveTrackColor = palette.divider
                    )
                )
                Text(
                    text = "${(threshold * 100).roundToInt()}%",
                    style = CailinTextStyles.statusMono,
                    color = palette.foreground
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(hairline)
                    .background(palette.divider)
            )
        }

        if (hasVoicePrint) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !busy) {
                        onClearVoicePrint()
                        statusMessage = "voiceprint cleared"
                    }
                    .padding(vertical = 22.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "clear voiceprint",
                    style = CailinTextStyles.rowTitle,
                    color = palette.secondary
                )
                Text(
                    text = "remove",
                    style = CailinTextStyles.statusMono,
                    color = palette.secondary
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(hairline)
                    .background(palette.divider)
            )
        }

        if (busy || liveLevel > 0f) {
            Spacer(modifier = Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(palette.divider)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(liveLevel.coerceIn(0.04f, 1f))
                        .height(2.dp)
                        .background(palette.foreground)
                )
            }
        }

        if (statusMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = statusMessage,
                style = CailinTextStyles.statusMono,
                color = palette.foreground
            )
        }

        Spacer(modifier = Modifier.height(32.dp))
    }
}
