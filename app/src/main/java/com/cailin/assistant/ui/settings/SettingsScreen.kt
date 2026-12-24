package com.cailin.assistant.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.wake.VoiceMatchResult

private enum class SettingsPage {
    MAIN,
    API_KEY,
    VOICE,
    VOICE_MATCH,
    ACCESSIBILITY
}

/**
 * Full-screen monochrome settings separated by 1 px hairlines.
 */
@Composable
fun SettingsScreen(
    maskedApiKey: String,
    currentApiKey: String,
    selectedVoice: String,
    wakeWordEnabled: Boolean,
    darkTheme: Boolean,
    hasVoicePrint: Boolean,
    voiceMatchEnabled: Boolean,
    hasMicPermission: () -> Boolean,
    isAccessibilityConnected: () -> Boolean,
    isAccessibilityConfigured: () -> Boolean,
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onClearApiKey: () -> Unit,
    onTestApiKey: suspend (String) -> Boolean,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onRequestMicPermission: () -> Unit,
    onPauseWakeWord: () -> Unit,
    onResumeWakeWord: () -> Unit,
    onValidateVoiceSample: (ByteArray) -> Boolean,
    onEnrollVoiceSamples: (List<ByteArray>) -> Boolean,
    onTestVoiceMatch: (ByteArray) -> VoiceMatchResult,
    onToggleVoiceMatch: (Boolean) -> Unit,
    onClearVoicePrint: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    var phoneControlConnected by remember { mutableStateOf(isAccessibilityConnected()) }
    var phoneControlConfigured by remember { mutableStateOf(isAccessibilityConfigured()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                phoneControlConnected = isAccessibilityConnected()
                phoneControlConfigured = isAccessibilityConfigured()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
    ) {
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                fadeIn(animationSpec = tween(220)) togetherWith
                    fadeOut(animationSpec = tween(180))
            },
            label = "settings_nav"
        ) { target ->
            when (target) {
                SettingsPage.MAIN -> {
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
                                text = "settings",
                                style = CailinTextStyles.statusMono,
                                color = palette.secondary
                            )
                            Text(
                                text = "done",
                                style = CailinTextStyles.actionMono,
                                color = palette.foreground,
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = onBack
                                    )
                                    .padding(vertical = 4.dp)
                            )
                        }

                        // Row 1 - api key
                        SettingsRow(
                            label = "api key",
                            value = maskedApiKey,
                            hairline = hairline,
                            onClick = { page = SettingsPage.API_KEY }
                        )
                        // Row 2 - voice
                        SettingsRow(
                            label = "voice",
                            value = selectedVoice.lowercase(),
                            hairline = hairline,
                            onClick = { page = SettingsPage.VOICE }
                        )
                        // Row 3 - wake word
                        SettingsRow(
                            label = "wake word",
                            value = if (wakeWordEnabled) "on" else "off",
                            hairline = hairline,
                            onClick = { onToggleWakeWord(!wakeWordEnabled) }
                        )
                        // Row 4 - voice match unlock
                        SettingsRow(
                            label = "voice match",
                            value = when {
                                voiceMatchEnabled && hasVoicePrint -> "on"
                                hasVoicePrint -> "enrolled"
                                else -> "not set"
                            },
                            hairline = hairline,
                            onClick = { page = SettingsPage.VOICE_MATCH }
                        )
                        // Row 5 - theme
                        SettingsRow(
                            label = "theme",
                            value = if (darkTheme) "black" else "white",
                            hairline = hairline,
                            onClick = { onToggleTheme(!darkTheme) }
                        )
                        // Row 6 - phone control
                        SettingsRow(
                            label = "phone control",
                            value = when {
                                phoneControlConnected -> "on"
                                phoneControlConfigured -> "re-enable"
                                else -> "off"
                            },
                            hairline = hairline,
                            onClick = {
                                if (phoneControlConnected) {
                                    onOpenAccessibilitySettings()
                                } else {
                                    page = SettingsPage.ACCESSIBILITY
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

                SettingsPage.API_KEY -> {
                    ApiKeyView(
                        initialKey = currentApiKey,
                        onSave = { key ->
                            onSaveApiKey(key)
                            page = SettingsPage.MAIN
                        },
                        onClear = {
                            onClearApiKey()
                        },
                        onCancel = { page = SettingsPage.MAIN },
                        onTest = onTestApiKey
                    )
                }

                SettingsPage.VOICE -> {
                    VoicePickerScreen(
                        selectedVoice = selectedVoice,
                        onSelect = { voice -> onSelectVoice(voice) },
                        onPreview = onPreviewVoice,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.VOICE_MATCH -> {
                    VoiceMatchScreen(
                        hasVoicePrint = hasVoicePrint,
                        voiceMatchEnabled = voiceMatchEnabled,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = onRequestMicPermission,
                        onPauseWakeWord = onPauseWakeWord,
                        onResumeWakeWord = onResumeWakeWord,
                        onValidateSample = onValidateVoiceSample,
                        onEnrollSamples = onEnrollVoiceSamples,
                        onTestMatch = onTestVoiceMatch,
                        onToggleEnabled = onToggleVoiceMatch,
                        onClearVoicePrint = onClearVoicePrint,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.ACCESSIBILITY -> {
                    AccessibilityExplainerView(
                        onOpenAppInfo = onOpenAppInfo,
                        onOpenAccessibility = onOpenAccessibilitySettings,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsRow(
    label: String,
    value: String,
    hairline: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    val palette = LocalCailinPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = CailinTextStyles.rowTitle,
                color = palette.foreground
            )
            Text(
                text = value,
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
}
