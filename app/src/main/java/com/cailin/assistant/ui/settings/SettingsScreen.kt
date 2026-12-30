package com.cailin.assistant.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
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
import com.cailin.assistant.ai.GeminiCatalogResult
import com.cailin.assistant.call.ActiveCallSnapshot
import com.cailin.assistant.call.CallControlMode
import com.cailin.assistant.call.DuringCallVoicePolicy
import com.cailin.assistant.data.CommandActionType
import com.cailin.assistant.data.CustomCommand
import com.cailin.assistant.data.DeletionScope
import com.cailin.assistant.data.DiagnosticEvent
import com.cailin.assistant.data.LlmRouterConfig
import com.cailin.assistant.data.MemoryEntry
import com.cailin.assistant.data.MigrationOutcome
import com.cailin.assistant.data.OrbColorMode
import com.cailin.assistant.data.OrbStyle
import com.cailin.assistant.data.PersonalizationSettings
import com.cailin.assistant.data.PersonalityPreset
import com.cailin.assistant.data.SecuritySettings
import com.cailin.assistant.data.ThemePreset
import com.cailin.assistant.data.VoiceEnginePolicy
import com.cailin.assistant.data.WakeListeningMode
import com.cailin.assistant.data.WakeWordConfig
import com.cailin.assistant.service.AssistantControlState
import com.cailin.assistant.ui.orb.OrbState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cailin.assistant.ui.theme.CailinTextStyles
import com.cailin.assistant.ui.theme.LocalCailinPalette
import com.cailin.assistant.ui.theme.liquidGlassSurface
import com.cailin.assistant.ui.theme.waterGlassBackground
import com.cailin.assistant.ui.theme.waterGlassPill
import com.cailin.assistant.ui.update.UpdateCenterScreen
import com.cailin.assistant.update.InstallSessionStatus
import com.cailin.assistant.update.InstalledVersionInfo
import com.cailin.assistant.update.UpdateDownloadState
import com.cailin.assistant.update.UpdateHistoryEntry
import com.cailin.assistant.update.UpdateManifest
import com.cailin.assistant.update.UpdateSettings
import com.cailin.assistant.update.UpdateSourceType
import com.cailin.assistant.wake.VoiceMatchResult
import com.cailin.assistant.wake.WakeEngineStatus

private enum class SettingsPage {
    MAIN,
    API_KEY,
    GEMINI_MODELS,
    VOICE,
    VOICE_MATCH,
    ACCESSIBILITY,
    PERSONALIZATION,
    SECURITY,
    PERMISSIONS,
    MEMORIES,
    WAKE_WORDS,
    CONTROL_CENTER,
    RELIABILITY,
    UPDATE_CENTER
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
    wakeGuardEnabled: Boolean = false,
    hasMicPermission: () -> Boolean,
    isAccessibilityConnected: () -> Boolean,
    isAccessibilityConfigured: () -> Boolean,
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onClearApiKey: () -> Unit,
    onTestApiKey: suspend (String) -> Pair<Boolean, String>,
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
    onToggleWakeGuard: (Boolean) -> Unit = {},
    voiceMatchThreshold: Float = 0.68f,
    onChangeVoiceMatchThreshold: (Float) -> Unit = {},
    onClearVoicePrint: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    userName: String = "",
    language: String = "auto",
    personalization: PersonalizationSettings = PersonalizationSettings(),
    customCommands: List<CustomCommand> = emptyList(),
    security: SecuritySettings = SecuritySettings(),
    memories: List<MemoryEntry> = emptyList(),
    encryptionReady: Boolean = true,
    biometricAvailable: Boolean = false,
    permissionItems: List<PermissionStatusItem> = emptyList(),
    exportStatus: String = "",
    onRequestApiKeyAccess: (() -> Unit) -> Unit = { it() },
    onUpdateUserName: (String) -> Unit = {},
    onUpdateLanguage: (String) -> Unit = {},
    onUpdatePersonality: (PersonalityPreset, String?) -> Unit = { _, _ -> },
    onSelectTheme: (ThemePreset) -> Unit = {},
    onSetCustomAccent: (String) -> Unit = {},
    onUpdateOrb: (OrbStyle?, OrbColorMode?, Float?) -> Unit = { _, _, _ -> },
    onUpdateWakePhrases: (List<String>, Boolean) -> Unit = { _, _ -> },
    onUpdateGreetings: (Boolean?, Boolean?, String?) -> Unit = { _, _, _ -> },
    onToggleDashboard: (Boolean) -> Unit = {},
    onAddCommand: (String, CommandActionType, String) -> Unit = { _, _, _ -> },
    onToggleCommand: (String) -> Unit = {},
    onRemoveCommand: (String) -> Unit = {},
    onToggleBiometricLock: (Boolean) -> Unit = {},
    onSelectLockTimeout: (Int) -> Unit = {},
    onToggleApiKeyBiometric: (Boolean) -> Unit = {},
    onTogglePrivateMode: (Boolean) -> Unit = {},
    onToggleConfirmCalls: (Boolean) -> Unit = {},
    onToggleConfirmMessages: (Boolean) -> Unit = {},
    onToggleConfirmRiskyTaps: (Boolean) -> Unit = {},
    onToggleConfirmSystem: (Boolean) -> Unit = {},
    onToggleAutoMemory: (Boolean) -> Unit = {},
    onAddMemory: (String, String) -> Unit = { _, _ -> },
    onRemoveMemory: (String) -> Unit = {},
    onClearAllMemories: () -> Unit = {},
    onExportPlainJson: () -> Unit = {},
    onExportEncrypted: (String) -> Unit = {},
    onRestorePlainJson: () -> Unit = {},
    onRestoreEncrypted: (String) -> Unit = {},
    onDeleteData: (DeletionScope) -> Unit = {},
    startInControlCenter: Boolean = false,
    startInUpdateCenter: Boolean = false,
    startInReliability: Boolean = false,
    controlState: AssistantControlState = AssistantControlState(),
    callSnapshot: ActiveCallSnapshot = ActiveCallSnapshot(),
    callControlMode: CallControlMode = CallControlMode.COMPANION_TELEPHONY,
    isDefaultDialer: Boolean = false,
    inCallServiceConnected: Boolean = false,
    hasPhonePermissions: Boolean = false,
    hasContactsPermission: Boolean = false,
    hasCalendarPermission: Boolean = false,
    hasNotificationPermission: Boolean = false,
    hasNotificationListener: Boolean = false,
    hasOverlayPermission: Boolean = false,
    onStopAiProcessing: () -> Unit = {},
    onToggleVoicePause: () -> Unit = {},
    onToggleAutomationPause: () -> Unit = {},
    onResumeAssistant: () -> Unit = {},
    onRequestPhonePermissions: () -> Unit = {},
    onRequestDefaultDialer: () -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
    onOpenNotificationListenerSettings: () -> Unit = {},
    onOpenOverlaySettings: () -> Unit = {},
    onRequestCalendarPermission: () -> Unit = {},
    onSelectDuringCallVoicePolicy: (DuringCallVoicePolicy) -> Unit = {},
    onOpenCallScreen: () -> Unit = {},
    installedVersionInfo: InstalledVersionInfo = InstalledVersionInfo("com.cailin.assistant", "5.2.0", 9L, emptyList()),
    updateSettings: UpdateSettings = UpdateSettings(),
    latestManifest: UpdateManifest? = null,
    updateAvailable: Boolean = false,
    mandatoryUpdate: Boolean = false,
    updateDownloadState: UpdateDownloadState = UpdateDownloadState(),
    installSessionStatus: InstallSessionStatus = InstallSessionStatus(),
    lastUpdateError: String = "",
    downloadDirectoryPath: String = "",
    canRequestPackageInstalls: Boolean = false,
    updateHistory: List<UpdateHistoryEntry> = emptyList(),
    migrationOutcome: MigrationOutcome? = null,
    onCheckUpdates: () -> Unit = {},
    onStartOrResumeUpdateDownload: () -> Unit = {},
    onPauseUpdateDownload: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onRemindUpdateLater: () -> Unit = {},
    onOpenUnknownAppsSettings: () -> Unit = {},
    onToggleAutoUpdateCheck: (Boolean) -> Unit = {},
    onToggleWifiOnlyUpdate: (Boolean) -> Unit = {},
    onToggleUpdateNotifications: (Boolean) -> Unit = {},
    onSelectUpdateSourceType: (UpdateSourceType) -> Unit = {},
    onSaveCustomUpdateUrl: (String) -> Unit = {},
    wakeWordConfig: WakeWordConfig = WakeWordConfig(),
    wakeEngineStatus: WakeEngineStatus = WakeEngineStatus(),
    orbState: OrbState = OrbState.STANDBY,
    serviceRunning: Boolean = false,
    startOnBoot: Boolean = true,
    continuousListening: Boolean = true,
    batteryUnrestricted: Boolean = false,
    isOnline: Boolean = true,
    routerConfig: LlmRouterConfig = LlmRouterConfig(),
    voiceSpeed: Float = 1.0f,
    voicePitch: Float = 1.04f,
    sakuraEnabled: Boolean = true,
    sakuraPerfMode: String = "high",
    reducedMotion: Boolean = false,
    diagnostics: List<DiagnosticEvent> = emptyList(),
    onAddWakeWord: (String, String) -> Unit = { _, _ -> },
    onEditWakeWord: (String, String) -> Unit = { _, _ -> },
    onDeleteWakeWord: (String) -> Unit = {},
    onToggleWakeEntry: (String) -> Unit = {},
    onSetDefaultWake: (String) -> Unit = {},
    onSetWakeSensitivity: (Float) -> Unit = {},
    onSetWakeLanguage: (String) -> Unit = {},
    onSetWakeListeningMode: (WakeListeningMode) -> Unit = {},
    onToggleWakeSound: (Boolean) -> Unit = {},
    onToggleAutoRestartAfterWake: (Boolean) -> Unit = {},
    onStartWakeTest: (List<String>, (String) -> Unit, (String) -> Unit, (String) -> Unit) -> Boolean = { _, _, _, _ -> false },
    onStopWakeTest: () -> Unit = {},
    onToggleService: (Boolean) -> Unit = {},
    onToggleStartOnBoot: (Boolean) -> Unit = {},
    onToggleContinuousListening: (Boolean) -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onSelectVoiceEngine: (VoiceEnginePolicy) -> Unit = {},
    onSetVoiceSpeed: (Float) -> Unit = {},
    onSetVoicePitch: (Float) -> Unit = {},
    onToggleSakura: (Boolean) -> Unit = {},
    onSelectSakuraPerf: (String) -> Unit = {},
    onToggleReducedMotion: (Boolean) -> Unit = {},
    onOpenAiScreening: () -> Unit = {},
    hasCallScreeningRole: Boolean = false,
    aiScreeningEnabled: Boolean = false,
    onRequestCallScreeningRole: () -> Unit = {},
    wakeScreenOnHeyCailin: Boolean = true,
    autoDismissSwipeLock: Boolean = true,
    lockscreenQuickAssist: Boolean = true,
    onToggleWakeScreenOnHeyCailin: (Boolean) -> Unit = {},
    onToggleAutoDismissSwipeLock: (Boolean) -> Unit = {},
    onToggleLockscreenQuickAssist: (Boolean) -> Unit = {},
    onTestWakeScreen: () -> Unit = {},
    onTestUnlockScreen: () -> Unit = {},
    onClearDiagnostics: () -> Unit = {},
    onSaveGeminiModels: (fast: String, reasoning: String, live: String) -> Unit = { _, _, _ -> },
    onFetchGeminiCatalog: suspend () -> GeminiCatalogResult = { GeminiCatalogResult(false) },
    onTestGeminiLiveModel: suspend (String) -> Pair<Boolean, String> = { false to "unavailable" },
    lastCrashReport: String = "",
    onCopyCrashReport: (String) -> Unit = {},
    onClearCrashReport: () -> Unit = {},
    onSetUpdateCheckIntervalHours: (Int) -> Unit = {},
    onSaveUpdateGithubRepo: (String) -> Unit = {},
    onSaveUpdateGithubToken: (String) -> Unit = {},
    onClearUpdateDownloadCache: () -> Unit = {}
) {
    val palette = LocalCailinPalette.current
    val hairline = with(LocalDensity.current) { 1.toDp() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var page by remember(startInControlCenter, startInUpdateCenter, startInReliability) {
        mutableStateOf(
            when {
                startInUpdateCenter -> SettingsPage.UPDATE_CENTER
                startInReliability -> SettingsPage.RELIABILITY
                startInControlCenter -> SettingsPage.CONTROL_CENTER
                else -> SettingsPage.MAIN
            }
        )
    }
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
            .waterGlassBackground()
            .systemBarsPadding()
    ) {
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                (fadeIn(animationSpec = tween(250, easing = FastOutSlowInEasing)) +
                    scaleIn(initialScale = 0.988f, animationSpec = tween(250, easing = FastOutSlowInEasing))) togetherWith
                    fadeOut(animationSpec = tween(180, easing = FastOutSlowInEasing))
            },
            label = "settings_nav"
        ) { target ->
            when (target) {
                SettingsPage.MAIN -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 18.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Settings",
                                style = CailinTextStyles.pixelTitle,
                                color = palette.foreground
                            )
                            Box(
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
                                    text = "Done",
                                    style = CailinTextStyles.actionMono,
                                    color = palette.accent
                                )
                            }
                        }

                        SectionLabel("AI & Voice")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                                .padding(horizontal = 16.dp)
                        ) {
                            SettingsRow(
                                label = "API Key",
                                value = maskedApiKey,
                                hairline = hairline,
                                onClick = { onRequestApiKeyAccess { page = SettingsPage.API_KEY } }
                            )
                            SettingsRow(
                                label = "Gemini Models",
                                value = routerConfig.effectiveGeminiLiveModel().removePrefix("models/"),
                                hairline = hairline,
                                onClick = { page = SettingsPage.GEMINI_MODELS }
                            )
                            SettingsRow(
                                label = "Voice",
                                value = selectedVoice,
                                hairline = hairline,
                                onClick = { page = SettingsPage.VOICE }
                            )
                            SettingsRow(
                                label = "Personalization",
                                value = personalization.personalityPreset.label,
                                hairline = hairline,
                                showDivider = false,
                                onClick = { page = SettingsPage.PERSONALIZATION }
                            )
                        }

                        SectionLabel("Wake Word & Security")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                                .padding(horizontal = 16.dp)
                        ) {
                            SettingsRow(
                                label = "Always-on Wake Word",
                                value = if (wakeWordEnabled) "on" else "off",
                                hairline = hairline,
                                onClick = { onToggleWakeWord(!wakeWordEnabled) }
                            )
                            SettingsRow(
                                label = "Wake Word Manager",
                                value = "${wakeWordConfig.entries.count { it.enabled }} active",
                                hairline = hairline,
                                onClick = { page = SettingsPage.WAKE_WORDS }
                            )
                            SettingsRow(
                                label = "Voice Match Unlock",
                                value = when {
                                    voiceMatchEnabled && hasVoicePrint -> "on"
                                    hasVoicePrint -> "enrolled"
                                    else -> "not set"
                                },
                                hairline = hairline,
                                onClick = { page = SettingsPage.VOICE_MATCH }
                            )
                            SettingsRow(
                                label = "Security & Privacy",
                                value = if (security.privateMode) "private" else if (security.biometricLockEnabled) "locked" else "aes-256",
                                hairline = hairline,
                                showDivider = false,
                                onClick = { page = SettingsPage.SECURITY }
                            )
                        }

                        SectionLabel("Cailin Calling Assistant")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                                .padding(horizontal = 16.dp)
                        ) {
                            SettingsRow(
                                label = "Cailin Call Assistant",
                                value = if (isDefaultDialer) "default dialer" else "companion",
                                hairline = hairline,
                                onClick = onOpenCallScreen
                            )
                            SettingsRow(
                                label = "Cailin Call Screening",
                                value = if (aiScreeningEnabled) "on" else "off",
                                hairline = hairline,
                                showDivider = false,
                                onClick = onOpenAiScreening
                            )
                        }

                        SectionLabel("Appearance, System & Updates")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(shape = RoundedCornerShape(22.dp))
                                .padding(horizontal = 16.dp)
                        ) {
                            SettingsRow(
                                label = "Theme Mode",
                                value = if (darkTheme) "pixel dark glass" else "pixel light glass",
                                hairline = hairline,
                                onClick = { onToggleTheme(!darkTheme) }
                            )
                            SettingsRow(
                                label = "Phone Control (Accessibility)",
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
                            SettingsRow(
                                label = "Control Center",
                                value = if (serviceRunning) "running" else "standby",
                                hairline = hairline,
                                onClick = { page = SettingsPage.CONTROL_CENTER }
                            )
                            SettingsRow(
                                label = "Reliability & Permissions",
                                value = controlState.accessibilityStatus.label,
                                hairline = hairline,
                                onClick = { page = SettingsPage.RELIABILITY }
                            )
                            SettingsRow(
                                label = "Update Center",
                                value = if (updateAvailable && latestManifest != null) {
                                    "new v${latestManifest.latestVersionName}"
                                } else {
                                    "v${installedVersionInfo.versionName}"
                                },
                                hairline = hairline,
                                showDivider = false,
                                onClick = { page = SettingsPage.UPDATE_CENTER }
                            )
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

                SettingsPage.API_KEY -> {
                    ApiKeyView(
                        initialKey = currentApiKey,
                        activeLiveModel = routerConfig.effectiveGeminiLiveModel(),
                        onOpenModels = { page = SettingsPage.GEMINI_MODELS },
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

                SettingsPage.GEMINI_MODELS -> {
                    GeminiModelsScreen(
                        config = routerConfig,
                        hasApiKey = currentApiKey.isNotBlank(),
                        onSaveModels = onSaveGeminiModels,
                        onFetchCatalog = onFetchGeminiCatalog,
                        onTestLiveModel = onTestGeminiLiveModel,
                        onBack = { page = SettingsPage.MAIN }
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
                        wakeGuardEnabled = wakeGuardEnabled,
                        threshold = voiceMatchThreshold,
                        hasMicPermission = hasMicPermission,
                        onRequestMicPermission = onRequestMicPermission,
                        onPauseWakeWord = onPauseWakeWord,
                        onResumeWakeWord = onResumeWakeWord,
                        onValidateSample = onValidateVoiceSample,
                        onEnrollSamples = onEnrollVoiceSamples,
                        onTestMatch = onTestVoiceMatch,
                        onToggleEnabled = onToggleVoiceMatch,
                        onToggleWakeGuard = onToggleWakeGuard,
                        onChangeThreshold = onChangeVoiceMatchThreshold,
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

                SettingsPage.PERSONALIZATION -> {
                    PersonalizationScreen(
                        userName = userName,
                        language = language,
                        selectedVoice = selectedVoice,
                        settings = personalization,
                        commands = customCommands,
                        onUpdateUserName = onUpdateUserName,
                        onUpdateLanguage = onUpdateLanguage,
                        onOpenVoicePicker = { page = SettingsPage.VOICE },
                        onUpdatePersonality = onUpdatePersonality,
                        onSelectTheme = onSelectTheme,
                        onSetCustomAccent = onSetCustomAccent,
                        onUpdateOrb = onUpdateOrb,
                        onUpdateWakePhrases = onUpdateWakePhrases,
                        onUpdateGreetings = onUpdateGreetings,
                        onToggleDashboard = onToggleDashboard,
                        onAddCommand = onAddCommand,
                        onToggleCommand = onToggleCommand,
                        onRemoveCommand = onRemoveCommand,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.SECURITY -> {
                    SecurityPrivacyScreen(
                        encryptionReady = encryptionReady,
                        biometricAvailable = biometricAvailable,
                        security = security,
                        memoryCount = memories.size,
                        maskedApiKey = maskedApiKey,
                        exportStatus = exportStatus,
                        onToggleBiometricLock = onToggleBiometricLock,
                        onSelectLockTimeout = onSelectLockTimeout,
                        onToggleApiKeyBiometric = onToggleApiKeyBiometric,
                        onOpenApiKey = { onRequestApiKeyAccess { page = SettingsPage.API_KEY } },
                        onTogglePrivateMode = onTogglePrivateMode,
                        onToggleConfirmCalls = onToggleConfirmCalls,
                        onToggleConfirmMessages = onToggleConfirmMessages,
                        onToggleConfirmRiskyTaps = onToggleConfirmRiskyTaps,
                        onToggleConfirmSystem = onToggleConfirmSystem,
                        onOpenPermissions = { page = SettingsPage.PERMISSIONS },
                        onOpenMemories = { page = SettingsPage.MEMORIES },
                        onExportPlainJson = onExportPlainJson,
                        onExportEncrypted = onExportEncrypted,
                        onRestorePlainJson = onRestorePlainJson,
                        onRestoreEncrypted = onRestoreEncrypted,
                        onDeleteData = onDeleteData,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.PERMISSIONS -> {
                    PermissionManagerView(
                        items = permissionItems,
                        onBack = { page = SettingsPage.SECURITY }
                    )
                }

                SettingsPage.MEMORIES -> {
                    MemoryManagerView(
                        memories = memories,
                        autoMemoryEnabled = security.autoMemoryEnabled,
                        privateMode = security.privateMode,
                        onToggleAutoMemory = { onToggleAutoMemory(!security.autoMemoryEnabled) },
                        onAddMemory = onAddMemory,
                        onRemoveMemory = onRemoveMemory,
                        onClearAllMemories = onClearAllMemories,
                        onBack = { page = SettingsPage.SECURITY }
                    )
                }

                SettingsPage.WAKE_WORDS -> {
                    WakeWordManagerScreen(
                        wakeEnabled = wakeWordEnabled,
                        hasMicPermission = hasMicPermission,
                        config = wakeWordConfig,
                        engineStatus = wakeEngineStatus,
                        onToggleWakeEnabled = onToggleWakeWord,
                        onRequestMicPermission = onRequestMicPermission,
                        onAddWakeWord = onAddWakeWord,
                        onEditWakeWord = onEditWakeWord,
                        onDeleteWakeWord = onDeleteWakeWord,
                        onToggleEntry = onToggleWakeEntry,
                        onSetDefault = onSetDefaultWake,
                        onSetSensitivity = onSetWakeSensitivity,
                        onSetLanguage = onSetWakeLanguage,
                        onSetListeningMode = onSetWakeListeningMode,
                        onToggleActivationSound = onToggleWakeSound,
                        onToggleAutoRestartAfterWake = onToggleAutoRestartAfterWake,
                        hasOverlayPermission = hasOverlayPermission,
                        onOpenOverlaySettings = onOpenOverlaySettings,
                        onStartLiveTest = onStartWakeTest,
                        onStopLiveTest = onStopWakeTest,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.CONTROL_CENTER -> {
                    ControlCenterScreen(
                        orbState = orbState,
                        wakeStatus = wakeEngineStatus,
                        hasMicPermission = hasMicPermission(),
                        serviceRunning = serviceRunning,
                        startOnBoot = startOnBoot,
                        continuousListening = continuousListening,
                        batteryUnrestricted = batteryUnrestricted,
                        isOnline = isOnline,
                        routerConfig = routerConfig,
                        voiceSpeed = voiceSpeed,
                        voicePitch = voicePitch,
                        sakuraEnabled = sakuraEnabled,
                        sakuraPerfMode = sakuraPerfMode,
                        reducedMotion = reducedMotion,
                        diagnostics = diagnostics,
                        onRequestMicPermission = onRequestMicPermission,
                        onToggleService = onToggleService,
                        onToggleStartOnBoot = onToggleStartOnBoot,
                        onToggleContinuousListening = onToggleContinuousListening,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onSelectVoiceEngine = onSelectVoiceEngine,
                        onSetVoiceSpeed = onSetVoiceSpeed,
                        onSetVoicePitch = onSetVoicePitch,
                        onToggleSakura = onToggleSakura,
                        onSelectSakuraPerf = onSelectSakuraPerf,
                        onToggleReducedMotion = onToggleReducedMotion,
                        onOpenWakeWordSettings = { page = SettingsPage.WAKE_WORDS },
                        onOpenPersonalization = { page = SettingsPage.PERSONALIZATION },
                        controlState = controlState,
                        onStopAiProcessing = onStopAiProcessing,
                        onToggleVoicePause = onToggleVoicePause,
                        onToggleAutomationPause = onToggleAutomationPause,
                        onResumeAssistant = onResumeAssistant,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onOpenReliabilityDashboard = { page = SettingsPage.RELIABILITY },
                        onOpenUpdateCenter = { page = SettingsPage.UPDATE_CENTER },
                        onOpenCallScreen = onOpenCallScreen,
                        onOpenAiScreening = onOpenAiScreening,
                        wakeScreenOnHeyCailin = wakeScreenOnHeyCailin,
                        autoDismissSwipeLock = autoDismissSwipeLock,
                        lockscreenQuickAssist = lockscreenQuickAssist,
                        onToggleWakeScreenOnHeyCailin = onToggleWakeScreenOnHeyCailin,
                        onToggleAutoDismissSwipeLock = onToggleAutoDismissSwipeLock,
                        onToggleLockscreenQuickAssist = onToggleLockscreenQuickAssist,
                        onTestWakeScreen = onTestWakeScreen,
                        onTestUnlockScreen = onTestUnlockScreen,
                        onOpenGeminiModels = { page = SettingsPage.GEMINI_MODELS },
                        lastCrashReport = lastCrashReport,
                        onCopyCrashReport = onCopyCrashReport,
                        onClearCrashReport = onClearCrashReport,
                        onClearDiagnostics = onClearDiagnostics,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.RELIABILITY -> {
                    ReliabilityDashboardScreen(
                        controlState = controlState,
                        callSnapshot = callSnapshot,
                        callControlMode = callControlMode,
                        isDefaultDialer = isDefaultDialer,
                        inCallServiceConnected = inCallServiceConnected,
                        hasPhonePermissions = hasPhonePermissions,
                        hasContactsPermission = hasContactsPermission,
                        hasCalendarPermission = hasCalendarPermission,
                        hasMicPermission = hasMicPermission(),
                        hasNotificationPermission = hasNotificationPermission,
                        hasNotificationListener = hasNotificationListener,
                        hasOverlayPermission = hasOverlayPermission,
                        backgroundServiceRunning = serviceRunning,
                        batteryUnrestricted = batteryUnrestricted,
                        wakeStatus = wakeEngineStatus,
                        onStopAiProcessing = onStopAiProcessing,
                        onToggleVoicePause = onToggleVoicePause,
                        onToggleAutomationPause = onToggleAutomationPause,
                        onResumeAssistant = onResumeAssistant,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onRequestPhonePermissions = onRequestPhonePermissions,
                        onRequestDefaultDialer = onRequestDefaultDialer,
                        onRequestMicPermission = onRequestMicPermission,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onOpenNotificationListenerSettings = onOpenNotificationListenerSettings,
                        onToggleBackgroundService = { onToggleService(!serviceRunning) },
                        onOpenOverlaySettings = onOpenOverlaySettings,
                        onRequestCalendarPermission = onRequestCalendarPermission,
                        onSelectDuringCallVoicePolicy = onSelectDuringCallVoicePolicy,
                        onOpenCallScreen = onOpenCallScreen,
                        hasCallScreeningRole = hasCallScreeningRole,
                        aiScreeningEnabled = aiScreeningEnabled,
                        voiceMatchEnrolled = hasVoicePrint,
                        onRequestCallScreeningRole = onRequestCallScreeningRole,
                        onOpenAiScreening = onOpenAiScreening,
                        onBack = { page = SettingsPage.MAIN }
                    )
                }

                SettingsPage.UPDATE_CENTER -> {
                    UpdateCenterScreen(
                        installedInfo = installedVersionInfo,
                        updateSettings = updateSettings,
                        latestManifest = latestManifest,
                        updateAvailable = updateAvailable,
                        mandatoryUpdate = mandatoryUpdate,
                        downloadState = updateDownloadState,
                        installStatus = installSessionStatus,
                        lastCheckError = lastUpdateError,
                        downloadDirectoryPath = downloadDirectoryPath,
                        canRequestPackageInstalls = canRequestPackageInstalls,
                        updateHistory = updateHistory,
                        migrationOutcome = migrationOutcome,
                        onCheckAgain = onCheckUpdates,
                        onStartOrResumeDownload = onStartOrResumeUpdateDownload,
                        onPauseDownload = onPauseUpdateDownload,
                        onCancelDownload = onCancelUpdateDownload,
                        onInstallUpdate = onInstallUpdate,
                        onRemindLater = onRemindUpdateLater,
                        onOpenUnknownAppsSettings = onOpenUnknownAppsSettings,
                        onToggleAutoCheck = onToggleAutoUpdateCheck,
                        onToggleWifiOnly = onToggleWifiOnlyUpdate,
                        onToggleNotifications = onToggleUpdateNotifications,
                        onSelectSourceType = onSelectUpdateSourceType,
                        onSaveCustomUrl = onSaveCustomUpdateUrl,
                        onSetCheckIntervalHours = onSetUpdateCheckIntervalHours,
                        onSaveGithubRepo = onSaveUpdateGithubRepo,
                        onSaveGithubToken = onSaveUpdateGithubToken,
                        onClearDownloadCache = onClearUpdateDownloadCache,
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
    showDivider: Boolean = true,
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
                .padding(vertical = 17.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = CailinTextStyles.rowTitle,
                color = palette.foreground,
                modifier = Modifier.weight(1f).padding(end = 10.dp)
            )
            Box(
                modifier = Modifier
                    .waterGlassPill()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = value,
                    style = CailinTextStyles.statusMono,
                    color = palette.accent
                )
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(hairline)
                    .background(palette.divider.copy(alpha = 0.55f))
            )
        }
    }
}
