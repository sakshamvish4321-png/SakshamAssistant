package com.saksham.cailin.ui.settings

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
import com.saksham.cailin.data.EngineMode
import com.saksham.cailin.engine.EngineStatusSnapshot
import com.saksham.cailin.llm.LocalModelLoadState
import com.saksham.cailin.llm.ModelInstallState
import com.saksham.cailin.ui.theme.LocalSakshamPalette
import com.saksham.cailin.ui.theme.SakshamTextStyles
import com.saksham.cailin.voice.SttOfflineDiagnostics
import com.saksham.cailin.voice.TtsVoiceDiagnostics

private enum class SettingsPage {
    MAIN,
    LOCAL_MODEL,
    OFFLINE_VOICE,
    API_KEY,
    VOICE,
    ACCESSIBILITY
}

/**
 * Monochrome settings screen preserving existing rows and adding Local AI,
 * Model Manager, Offline Voice diagnostics, Engine Mode, and History clear.
 */
@Composable
fun SettingsScreen(
    maskedApiKey: String,
    currentApiKey: String,
    selectedVoice: String,
    wakeWordEnabled: Boolean,
    darkTheme: Boolean,
    localAiEnabled: Boolean,
    engineMode: EngineMode,
    engineStatus: EngineStatusSnapshot,
    modelInstallState: ModelInstallState,
    modelLoadState: LocalModelLoadState,
    runtimeInfo: String,
    modelError: String?,
    localContextSize: Int,
    localThreadCount: Int,
    voiceConversationMode: Boolean,
    sttLanguage: String,
    sttDiagnostics: SttOfflineDiagnostics,
    ttsDiagnostics: TtsVoiceDiagnostics,
    chatMessageCount: Int,
    isAccessibilityEnabled: () -> Boolean,
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onClearApiKey: () -> Unit,
    onTestApiKey: suspend (String) -> Boolean,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onToggleLocalAi: (Boolean) -> Unit,
    onCycleEngineMode: () -> Unit,
    onStartModelDownload: () -> Unit,
    onCancelModelDownload: () -> Unit,
    onImportLocalModel: () -> Unit,
    onLoadLocalModel: () -> Unit,
    onUnloadLocalModel: () -> Unit,
    onDeleteLocalModel: () -> Unit,
    onSelectContextSize: (Int) -> Unit,
    onSelectThreadCount: (Int) -> Unit,
    onToggleVoiceConversation: (Boolean) -> Unit,
    onSelectSttLanguage: (String) -> Unit,
    onOpenSystemTtsSettings: () -> Unit,
    onRefreshVoiceDiagnostics: () -> Unit,
    onClearHistory: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val palette = LocalSakshamPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    var phoneControlOn by remember { mutableStateOf(isAccessibilityEnabled()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                phoneControlOn = isAccessibilityEnabled()
                onRefreshVoiceDiagnostics()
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
                                .padding(top = 20.dp, bottom = 28.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "settings",
                                style = SakshamTextStyles.statusMono,
                                color = palette.secondary
                            )
                            Text(
                                text = "done",
                                style = SakshamTextStyles.actionMono,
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

                        SettingsRow(
                            label = "local ai",
                            value = if (localAiEnabled) "on (${engineStatus.localAiLabel.lowercase()})" else "off",
                            hairline = hairline,
                            onClick = { onToggleLocalAi(!localAiEnabled) }
                        )
                        SettingsRow(
                            label = "ai engine",
                            value = engineMode.label,
                            hairline = hairline,
                            onClick = onCycleEngineMode
                        )
                        SettingsRow(
                            label = "local model",
                            value = when (modelInstallState) {
                                is ModelInstallState.Downloading -> "downloading ${(modelInstallState.progress * 100).toInt()}%"
                                is ModelInstallState.Installed -> engineStatus.modelLabel.lowercase()
                                is ModelInstallState.Verifying -> "verifying"
                                else -> "not installed"
                            },
                            hairline = hairline,
                            onClick = { page = SettingsPage.LOCAL_MODEL }
                        )
                        SettingsRow(
                            label = "offline voice",
                            value = if (voiceConversationMode) "continuous ($sttLanguage)" else "single ($sttLanguage)",
                            hairline = hairline,
                            onClick = { page = SettingsPage.OFFLINE_VOICE }
                        )
                        SettingsRow(
                            label = "clear history",
                            value = "$chatMessageCount msgs",
                            hairline = hairline,
                            onClick = onClearHistory
                        )
                        SettingsRow(
                            label = "api key (cloud optional)",
                            value = maskedApiKey,
                            hairline = hairline,
                            onClick = { page = SettingsPage.API_KEY }
                        )
                        SettingsRow(
                            label = "voice",
                            value = selectedVoice.lowercase(),
                            hairline = hairline,
                            onClick = { page = SettingsPage.VOICE }
                        )
                        SettingsRow(
                            label = "wake word",
                            value = if (wakeWordEnabled) "on" else "off",
                            hairline = hairline,
                            onClick = { onToggleWakeWord(!wakeWordEnabled) }
                        )
                        SettingsRow(
                            label = "theme",
                            value = if (darkTheme) "black" else "white",
                            hairline = hairline,
                            onClick = { onToggleTheme(!darkTheme) }
                        )
                        SettingsRow(
                            label = "phone control",
                            value = if (phoneControlOn) "on" else "off",
                            hairline = hairline,
                            onClick = {
                                if (phoneControlOn) {
                                    onOpenAccessibilitySettings()
                                } else {
                                    page = SettingsPage.ACCESSIBILITY
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(28.dp))
                    }
                }

                SettingsPage.LOCAL_MODEL -> {
                    ModelManagerScreen(
                        installState = modelInstallState,
                        loadState = modelLoadState,
                        runtimeInfo = runtimeInfo,
                        modelError = modelError,
                        contextSize = localContextSize,
                        threadCount = localThreadCount,
                        onStartDownload = onStartModelDownload,
                        onCancelDownload = onCancelModelDownload,
                        onImportModel = onImportLocalModel,
                        onLoadModel = onLoadLocalModel,
                        onUnloadModel = onUnloadLocalModel,
                        onDeleteModel = onDeleteLocalModel,
                        onSelectContextSize = onSelectContextSize,
                        onSelectThreadCount = onSelectThreadCount,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.OFFLINE_VOICE -> {
                    OfflineVoiceScreen(
                        voiceConversationMode = voiceConversationMode,
                        sttLanguage = sttLanguage,
                        sttDiagnostics = sttDiagnostics,
                        ttsDiagnostics = ttsDiagnostics,
                        onToggleVoiceConversation = onToggleVoiceConversation,
                        onSelectSttLanguage = onSelectSttLanguage,
                        onOpenSystemTtsSettings = onOpenSystemTtsSettings,
                        onRefresh = onRefreshVoiceDiagnostics,
                        onBack = { page = SettingsPage.MAIN }
                    )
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
    val palette = LocalSakshamPalette.current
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
                .padding(vertical = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = SakshamTextStyles.rowTitle,
                color = palette.foreground
            )
            Text(
                text = value,
                style = SakshamTextStyles.statusMono,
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
