package com.cailin.assistant

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.compose.ui.graphics.toArgb
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.cailin.assistant.assistant.CalendarHelper
import com.cailin.assistant.call.CallScreenActivity
import com.cailin.assistant.call.ContactsHelper
import com.cailin.assistant.call.FloatingDuringCallOverlayService
import com.cailin.assistant.callscreening.CailinCallScreeningService
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CrashReporter
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.ThemePreset
import com.cailin.assistant.live.GeminiLiveClient
import com.cailin.assistant.multimodal.ProcessedAttachment
import com.cailin.assistant.security.BiometricLockManager
import com.cailin.assistant.service.CailinAccessibilityService
import com.cailin.assistant.service.CailinController
import com.cailin.assistant.service.CailinForegroundService
import com.cailin.assistant.service.CailinNotificationListener
import com.cailin.assistant.system.ClipboardHelper
import com.cailin.assistant.update.InPlaceApkInstaller
import com.cailin.assistant.update.UpdateCheckWorker
import com.cailin.assistant.ui.home.HomeScreen
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.ui.orb.SakuraPerformanceMode
import com.cailin.assistant.ui.security.BiometricLockOverlay
import com.cailin.assistant.ui.settings.PermissionStatusItem
import com.cailin.assistant.ui.settings.SettingsScreen
import com.cailin.assistant.ui.theme.CailinTheme
import com.cailin.assistant.ui.theme.resolveCailinPalette
import com.cailin.assistant.ui.workspace.WorkspaceScreen
import kotlinx.coroutines.launch

private enum class AppScreen {
    HOME,
    SETTINGS,
    WORKSPACE
}

class MainActivity : FragmentActivity() {

    private lateinit var controller: CailinController

    private var pendingExportPassphrase: String? = null
    private var pendingRestorePassphrase: String? = null
    private var exportStatusState = mutableStateOf("")
    private var lastCrashReportState = mutableStateOf("")
    private var isAppLockedState = mutableStateOf(false)
    private var lockErrorState = mutableStateOf("")
    private var backgroundTimestampMs = mutableLongStateOf(0L)
    private var biometricInFlight = false
    private var sharedAttachmentsState = mutableStateOf<List<ProcessedAttachment>>(emptyList())
    private var sharedTextState = mutableStateOf("")
    private var openWorkspaceFromShare = mutableStateOf(false)
    private var lockscreenAssistActiveState = mutableStateOf(false)
    private var openUpdateCenterFromNotif = mutableStateOf(false)
    private var canRequestPackageInstallsState = mutableStateOf(false)

    private val defaultDialerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        controller.callStateManager.refreshDefaultDialerStatus()
    }

    private var hasScreeningRoleState = mutableStateOf(false)

    private val screeningRoleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasScreeningRoleState.value = CailinCallScreeningService.isCallScreeningRoleHeld(this)
    }

    private val extraPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        controller.callStateManager.refreshPermissionsAndRegisterTelephony()
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            if (controller.preferences.isWakeWordEnabled()) {
                CailinForegroundService.start(this)
            }
            controller.ensureWakeWordState()
        } else {
            controller.showTransientError("microphone permission denied")
        }
    }

    private val multiFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            val processed = uris.take(5).map { controller.multimodalProcessor.processUri(it) }
            sharedAttachmentsState.value = sharedAttachmentsState.value + processed
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            controller.showTransientError("camera permission denied")
        }
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val passphrase = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri == null) {
            exportStatusState.value = "export cancelled"
            return@registerForActivityResult
        }
        val ok = controller.dataBackupManager.exportToUri(uri, passphrase)
        exportStatusState.value = if (ok) {
            if (passphrase.isNullOrBlank()) "exported json (no api key)" else "exported encrypted backup"
        } else {
            "export failed"
        }
    }

    private val restoreLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val passphrase = pendingRestorePassphrase
        pendingRestorePassphrase = null
        if (uri == null) {
            exportStatusState.value = "restore cancelled"
            return@registerForActivityResult
        }
        val outcome = controller.importBackupFromUri(uri, passphrase)
        exportStatusState.value = outcome.message
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = CailinController.get(this)

        val initialSec = controller.securityStore.current()
        if (initialSec.biometricLockEnabled && BiometricLockManager.canAuthenticate(this)) {
            isAppLockedState.value = true
        }

        val initialPers = controller.personalizationStore.current()
        applySystemBarContrast(
            controller.preferences.isDarkTheme(),
            initialPers.themePreset,
            initialPers.customAccentHex
        )
        requestInitialPermissionsIfNeeded()
        hasScreeningRoleState.value = CailinCallScreeningService.isCallScreeningRoleHeld(this)
        canRequestPackageInstallsState.value = InPlaceApkInstaller.canRequestPackageInstalls(this)
        lastCrashReportState.value = CrashReporter.readLastCrash(this)
        handleShareIntent(intent)
        handleLockscreenAssistIntent(intent)
        handleUpdateNotificationIntent(intent)

        setContent {
            val darkTheme by controller.preferences.darkTheme.collectAsState()
            val wakeEnabled by controller.preferences.wakeWordEnabled.collectAsState()
            val selectedVoice by controller.preferences.voice.collectAsState()
            val userName by controller.preferences.userName.collectAsState()
            val language by controller.preferences.language.collectAsState()
            val maskedKey by controller.apiKeyStore.maskedKey.collectAsState()
            val hasVoicePrint by controller.voicePrintStore.hasVoicePrint.collectAsState()
            val voiceMatchEnabled by controller.voicePrintStore.voiceMatchEnabled.collectAsState()
            val wakeGuardEnabled by controller.voicePrintStore.wakeGuardEnabled.collectAsState()
            val voiceMatchThreshold by controller.voicePrintStore.threshold.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val statusText by controller.statusText.collectAsState()
            val liveCaption by controller.liveCaption.collectAsState()
            val batteryPromptShown by controller.preferences.batteryPromptShown.collectAsState()

            val personalization by controller.personalizationStore.settings.collectAsState()
            val customCommands by controller.personalizationStore.commands.collectAsState()
            val security by controller.securityStore.settings.collectAsState()
            val memories by controller.memoryStore.memories.collectAsState()
            val sessionsToday by controller.securityStore.sessionsToday.collectAsState()
            val wakeWordConfig by controller.wakeWordStore.config.collectAsState()
            val wakeStatus by controller.wakeStatus.collectAsState()
            val wakePulseTrigger by controller.wakePulseTrigger.collectAsState()
            val startOnBoot by controller.preferences.startOnBoot.collectAsState()
            val continuousListening by controller.preferences.continuousListening.collectAsState()
            val voiceSpeed by controller.preferences.voiceSpeed.collectAsState()
            val voicePitch by controller.preferences.voicePitch.collectAsState()
            val sakuraEnabled by controller.preferences.sakuraEnabled.collectAsState()
            val sakuraPerfMode by controller.preferences.sakuraPerformanceMode.collectAsState()
            val reducedMotion by controller.preferences.reducedMotion.collectAsState()
            val serviceRunning by CailinForegroundService.running.collectAsState()
            val isOnline by controller.networkMonitor.isOnline.collectAsState()
            val routerConfig by controller.llmProviderStore.config.collectAsState()
            val diagnostics by DiagnosticLogger.events.collectAsState()

            val controlState by controller.accessibilityStateManager.controlState.collectAsState()
            val callSnapshot by controller.callStateManager.callSnapshot.collectAsState()
            val isDefaultDialer by controller.callStateManager.isDefaultDialer.collectAsState()
            val inCallServiceConnected by controller.callStateManager.inCallServiceConnected.collectAsState()
            val screeningSettings by controller.aiCallScreeningStore.settings.collectAsState()
            val screenedRecords by controller.aiCallScreeningStore.records.collectAsState()
            val liveScreeningState by controller.aiCallScreeningClient.liveState.collectAsState()
            val wakeScreenOnHey by controller.preferences.wakeScreenOnHeyCailin.collectAsState()
            val autoDismissSwipe by controller.preferences.autoDismissSwipeLock.collectAsState()
            val lockscreenQuickAssist by controller.preferences.lockscreenQuickAssist.collectAsState()
            val hasScreeningRole by hasScreeningRoleState

            val installedVersionInfo by controller.otaUpdateCoordinator.installedInfo.collectAsState()
            val updateSettings by controller.otaUpdateCoordinator.store.settings.collectAsState()
            val latestManifest by controller.otaUpdateCoordinator.store.latestManifest.collectAsState()
            val updateAvailable by controller.otaUpdateCoordinator.updateAvailable.collectAsState()
            val mandatoryUpdate by controller.otaUpdateCoordinator.mandatoryUpdate.collectAsState()
            val updateDownloadState by controller.otaUpdateCoordinator.downloadManager.state.collectAsState()
            val installSessionStatus by InPlaceApkInstaller.installStatus.collectAsState()
            val lastUpdateError by controller.otaUpdateCoordinator.lastCheckError.collectAsState()
            val updateHistory by controller.otaUpdateCoordinator.store.history.collectAsState()
            val canRequestPackageInstalls by canRequestPackageInstallsState

            var screen by remember { mutableStateOf(AppScreen.HOME) }
            var openControlCenterDirect by remember { mutableStateOf(false) }
            var openUpdateCenterDirect by remember { mutableStateOf(false) }
            var openReliabilityDirect by remember { mutableStateOf(false) }
            val needsBatteryPrompt = !batteryPromptShown && !isIgnoringBatteryOptimizations()
            val isLocked by isAppLockedState
            val lockError by lockErrorState
            val exportStatus by exportStatusState
            val lastCrashReport by lastCrashReportState
            val sharedAttachments by sharedAttachmentsState
            val sharedText by sharedTextState
            val openWorkspaceShare by openWorkspaceFromShare
            val openUpdateFromNotif by openUpdateCenterFromNotif

            LaunchedEffect(openWorkspaceShare) {
                if (openWorkspaceShare) {
                    screen = AppScreen.WORKSPACE
                    openWorkspaceFromShare.value = false
                }
            }

            LaunchedEffect(openUpdateFromNotif) {
                if (openUpdateFromNotif) {
                    openUpdateCenterDirect = true
                    openControlCenterDirect = false
                    openReliabilityDirect = false
                    screen = AppScreen.SETTINGS
                    openUpdateCenterFromNotif.value = false
                }
            }

            LaunchedEffect(darkTheme, personalization.themePreset, personalization.customAccentHex) {
                applySystemBarContrast(
                    darkTheme,
                    personalization.themePreset,
                    personalization.customAccentHex
                )
            }

            LaunchedEffect(wakeEnabled) {
                if (wakeEnabled && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    CailinForegroundService.start(this@MainActivity)
                }
                controller.ensureWakeWordState()
            }

            LaunchedEffect(isLocked) {
                if (isLocked) {
                    promptUnlockApp()
                }
            }

            val lockscreenAssist by lockscreenAssistActiveState
            var lockscreenSawActiveSession by remember { mutableStateOf(false) }
            LaunchedEffect(orbState, lockscreenAssist) {
                if (!lockscreenAssist) {
                    lockscreenSawActiveSession = false
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else if (orbState != OrbState.STANDBY) {
                    lockscreenSawActiveSession = true
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else if (lockscreenSawActiveSession) {
                    lockscreenSawActiveSession = false
                    lockscreenAssistActiveState.value = false
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    applyLockscreenDisplay(false)
                }
            }

            CailinTheme(
                darkTheme = darkTheme,
                themePreset = personalization.themePreset,
                customAccentHex = personalization.customAccentHex
            ) {
                if (isLocked && !lockscreenAssist) {
                    BiometricLockOverlay(
                        errorText = lockError,
                        onUnlockClick = { promptUnlockApp() }
                    )
                } else {
                    AnimatedContent(
                        targetState = screen,
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                scaleIn(initialScale = 0.985f, animationSpec = tween(260, easing = FastOutSlowInEasing))) togetherWith
                                fadeOut(animationSpec = tween(190, easing = FastOutSlowInEasing))
                        },
                        label = "root_nav"
                    ) { current ->
                        when (current) {
                            AppScreen.HOME -> {
                                HomeScreen(
                                    orbState = orbState,
                                    audioLevel = audioLevel,
                                    statusText = statusText,
                                    liveCaption = liveCaption,
                                    showBatteryPrompt = needsBatteryPrompt,
                                    orbStyle = personalization.orbStyle,
                                    orbColorMode = personalization.orbColorMode,
                                    orbSpeedScale = personalization.orbSpeedScale,
                                    sakuraEnabled = sakuraEnabled,
                                    sakuraPerfMode = SakuraPerformanceMode.fromLabel(sakuraPerfMode),
                                    reducedMotion = reducedMotion,
                                    wakePulseTrigger = wakePulseTrigger,
                                    privateMode = security.privateMode,
                                    dashboardEnabled = personalization.dashboardEnabled,
                                    greetingText = if (personalization.greetingsEnabled) {
                                        controller.personalizationStore.resolveGreeting(userName)
                                    } else {
                                        ""
                                    },
                                    personalityLabel = personalization.personalityPreset.label,
                                    sessionsToday = sessionsToday,
                                    memoryCount = memories.size,
                                    customCommands = customCommands,
                                    accessibilityWarning = controlState.manuallyDisabledWarning,
                                    activeCallLabel = if (callSnapshot.phase.isOngoingOrRinging()) {
                                        "call: ${callSnapshot.bestCallerTitle()} · ${callSnapshot.formattedDuration()}"
                                    } else {
                                        ""
                                    },
                                    aiScreeningLabel = when {
                                        liveScreeningState.isLive -> "ai screening live ->"
                                        screenedRecords.count { it.unread } > 0 ->
                                            "${screenedRecords.count { it.unread }} screened calls ->"
                                        screeningSettings.enabled -> "ai screening: on"
                                        else -> ""
                                    },
                                    updateAvailableLabel = if (updateAvailable && latestManifest != null) {
                                        "update v${latestManifest!!.latestVersionName} ->"
                                    } else {
                                        ""
                                    },
                                    onOpenAccessibilitySettings = { openAccessibilitySettings() },
                                    onOpenCallScreen = { openCallScreen() },
                                    onOpenAiScreening = { openAiScreeningScreen() },
                                    onOpenUpdateCenter = {
                                        openUpdateCenterDirect = true
                                        openControlCenterDirect = false
                                        openReliabilityDirect = false
                                        screen = AppScreen.SETTINGS
                                    },
                                    onOpenReliability = {
                                        openReliabilityDirect = true
                                        openControlCenterDirect = false
                                        openUpdateCenterDirect = false
                                        screen = AppScreen.SETTINGS
                                    },
                                    onRunCommand = { cmd -> controller.executeCustomCommand(cmd) },
                                    onTogglePrivateMode = {
                                        controller.securityStore.setPrivateMode(!security.privateMode)
                                    },
                                    onOpenControlCenter = {
                                        openControlCenterDirect = true
                                        openUpdateCenterDirect = false
                                        openReliabilityDirect = false
                                        screen = AppScreen.SETTINGS
                                    },
                                    onOpenWorkspace = { screen = AppScreen.WORKSPACE },
                                    onOpenSettings = {
                                        openControlCenterDirect = false
                                        openUpdateCenterDirect = false
                                        openReliabilityDirect = false
                                        screen = AppScreen.SETTINGS
                                    },
                                    onOrbTap = {
                                        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                            requestInitialPermissionsIfNeeded()
                                        } else {
                                            controller.toggleSessionOnOrbTap()
                                        }
                                    },
                                    onAcceptBatteryPrompt = {
                                        controller.preferences.markBatteryPromptShown()
                                        openBatteryOptimizationSettings()
                                    },
                                    onDismissBatteryPrompt = {
                                        controller.preferences.markBatteryPromptShown()
                                    }
                                )
                            }

                            AppScreen.SETTINGS -> {
                                SettingsScreen(
                                    maskedApiKey = maskedKey,
                                    currentApiKey = controller.apiKeyStore.getKey(),
                                    selectedVoice = selectedVoice,
                                    wakeWordEnabled = wakeEnabled,
                                    darkTheme = darkTheme,
                                    hasVoicePrint = hasVoicePrint,
                                    voiceMatchEnabled = voiceMatchEnabled,
                                    wakeGuardEnabled = wakeGuardEnabled,
                                    hasMicPermission = { hasPermission(Manifest.permission.RECORD_AUDIO) },
                                    isAccessibilityConnected = {
                                        CailinAccessibilityService.isConnected()
                                    },
                                    isAccessibilityConfigured = {
                                        CailinAccessibilityService.isConfiguredInSettings(this@MainActivity)
                                    },
                                    onBack = {
                                        openControlCenterDirect = false
                                        openUpdateCenterDirect = false
                                        openReliabilityDirect = false
                                        screen = AppScreen.HOME
                                    },
                                    onSaveApiKey = { controller.saveApiKey(it) },
                                    onClearApiKey = { controller.clearApiKey() },
                                    onTestApiKey = { key ->
                                        controller.testGeminiLiveModel(key, routerConfig.effectiveGeminiLiveModel())
                                    },
                                    onSelectVoice = { controller.preferences.setVoice(it) },
                                    onPreviewVoice = { controller.previewVoice(it) },
                                    onToggleWakeWord = { enabled ->
                                        controller.setWakeWordEnabled(enabled)
                                        if (enabled && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                            CailinForegroundService.start(this@MainActivity)
                                        } else if (!enabled) {
                                            CailinForegroundService.stop(this@MainActivity)
                                        }
                                    },
                                    onToggleTheme = { isDark ->
                                        controller.personalizationStore.syncDarkThemeToggle(isDark)
                                    },
                                    onRequestMicPermission = { requestInitialPermissionsIfNeeded() },
                                    onPauseWakeWord = { controller.pauseWakeWordForVoiceMatch() },
                                    onResumeWakeWord = { controller.resumeWakeWordAfterVoiceMatch() },
                                    onValidateVoiceSample = { pcm ->
                                        controller.voiceMatcher.isValidSample(pcm)
                                    },
                                    onEnrollVoiceSamples = { samples ->
                                        controller.enrollVoiceSamples(samples)
                                    },
                                    onTestVoiceMatch = { pcm ->
                                        controller.verifyVoiceSample(pcm)
                                    },
                                    onToggleVoiceMatch = { enabled ->
                                        controller.setVoiceMatchEnabled(enabled)
                                    },
                                    onToggleWakeGuard = { enabled ->
                                        controller.voicePrintStore.setWakeGuardEnabled(enabled)
                                    },
                                    voiceMatchThreshold = voiceMatchThreshold,
                                    onChangeVoiceMatchThreshold = { controller.voicePrintStore.setThreshold(it) },
                                    onClearVoicePrint = { controller.clearVoicePrint() },
                                    onOpenAppInfo = { openAppInfo() },
                                    onOpenAccessibilitySettings = { openAccessibilitySettings() },
                                    userName = userName,
                                    language = language,
                                    personalization = personalization,
                                    customCommands = customCommands,
                                    security = security,
                                    memories = memories,
                                    encryptionReady = controller.securityStore.isEncryptionActive,
                                    biometricAvailable = BiometricLockManager.canAuthenticate(this@MainActivity),
                                    permissionItems = buildPermissionItems(),
                                    exportStatus = exportStatus,
                                    onRequestApiKeyAccess = { proceed ->
                                        if (security.requireBiometricForApiKey &&
                                            BiometricLockManager.canAuthenticate(this@MainActivity)
                                        ) {
                                            verifyBiometric("Unlock API Key", "verify identity to view api key") {
                                                proceed()
                                            }
                                        } else {
                                            proceed()
                                        }
                                    },
                                    onUpdateUserName = { controller.preferences.setUserName(it) },
                                    onUpdateLanguage = { controller.preferences.setLanguage(it) },
                                    onUpdatePersonality = { preset, custom ->
                                        controller.personalizationStore.setPersonality(preset, custom)
                                    },
                                    onSelectTheme = { preset ->
                                        controller.personalizationStore.setThemePreset(preset)
                                    },
                                    onSetCustomAccent = { hex ->
                                        controller.personalizationStore.setCustomAccentHex(hex)
                                    },
                                    onUpdateOrb = { style, colorMode, speed ->
                                        controller.personalizationStore.setOrbConfig(style, colorMode, speed)
                                    },
                                    onUpdateWakePhrases = { phrases, keepDefaults ->
                                        controller.personalizationStore.setWakeWordConfig(phrases, keepDefaults)
                                        controller.restartWakeWordEngine()
                                    },
                                    onUpdateGreetings = { enabled, speak, template ->
                                        controller.personalizationStore.setGreetingConfig(enabled, speak, template)
                                    },
                                    onToggleDashboard = { enabled ->
                                        controller.personalizationStore.setDashboardEnabled(enabled)
                                    },
                                    onAddCommand = { trig, type, payload ->
                                        controller.personalizationStore.addCommand(trig, type, payload)
                                    },
                                    onToggleCommand = { id ->
                                        controller.personalizationStore.toggleCommand(id)
                                    },
                                    onRemoveCommand = { id ->
                                        controller.personalizationStore.removeCommand(id)
                                    },
                                    onToggleBiometricLock = { enable ->
                                        verifyBiometric(
                                            title = if (enable) "Enable App Lock" else "Disable App Lock",
                                            subtitle = "confirm biometrics to change app lock"
                                        ) {
                                            controller.securityStore.setBiometricLockEnabled(enable)
                                        }
                                    },
                                    onSelectLockTimeout = { sec ->
                                        controller.securityStore.setBiometricTimeoutSec(sec)
                                    },
                                    onToggleApiKeyBiometric = { req ->
                                        if (BiometricLockManager.canAuthenticate(this@MainActivity)) {
                                            verifyBiometric("API Key Protection", "confirm biometrics") {
                                                controller.securityStore.setRequireBiometricForApiKey(req)
                                            }
                                        } else {
                                            controller.securityStore.setRequireBiometricForApiKey(req)
                                        }
                                    },
                                    onTogglePrivateMode = { enabled ->
                                        controller.securityStore.setPrivateMode(enabled)
                                    },
                                    onToggleConfirmCalls = { controller.securityStore.setConfirmCalls(it) },
                                    onToggleConfirmMessages = { controller.securityStore.setConfirmMessages(it) },
                                    onToggleConfirmRiskyTaps = { controller.securityStore.setConfirmRiskyTaps(it) },
                                    onToggleConfirmSystem = { controller.securityStore.setConfirmSystemActions(it) },
                                    onToggleAutoMemory = { controller.securityStore.setAutoMemoryEnabled(it) },
                                    onAddMemory = { fact, cat -> controller.memoryStore.addMemory(fact, cat) },
                                    onRemoveMemory = { id -> controller.memoryStore.removeMemory(id) },
                                    onClearAllMemories = { controller.memoryStore.clearAll() },
                                    onExportPlainJson = {
                                        pendingExportPassphrase = null
                                        exportLauncher.launch("cailin-backup.json")
                                    },
                                    onExportEncrypted = { pass ->
                                        pendingExportPassphrase = pass
                                        exportLauncher.launch("cailin-backup.cailin")
                                    },
                                    onRestorePlainJson = {
                                        pendingRestorePassphrase = null
                                        restoreLauncher.launch(arrayOf("*/*"))
                                    },
                                    onRestoreEncrypted = { pass ->
                                        pendingRestorePassphrase = pass
                                        restoreLauncher.launch(arrayOf("*/*"))
                                    },
                                    onDeleteData = { scope ->
                                        if (security.biometricLockEnabled &&
                                            BiometricLockManager.canAuthenticate(this@MainActivity)
                                        ) {
                                            verifyBiometric("Confirm Data Wipe", "verify identity to delete ${scope.label}") {
                                                controller.deleteLocalData(scope)
                                            }
                                        } else {
                                            controller.deleteLocalData(scope)
                                        }
                                    },
                                    startInControlCenter = openControlCenterDirect,
                                    startInUpdateCenter = openUpdateCenterDirect,
                                    startInReliability = openReliabilityDirect,
                                    controlState = controlState,
                                    callSnapshot = callSnapshot,
                                    callControlMode = controller.callStateManager.getControlMode(),
                                    isDefaultDialer = isDefaultDialer,
                                    inCallServiceConnected = inCallServiceConnected,
                                    hasPhonePermissions = controller.callStateManager.hasPhoneStatePermission() &&
                                        controller.callStateManager.hasCallPhonePermission() &&
                                        controller.callStateManager.hasAnswerCallsPermission(),
                                    hasContactsPermission = ContactsHelper.hasContactsPermission(this@MainActivity),
                                    hasCalendarPermission = CalendarHelper.hasCalendarPermission(this@MainActivity),
                                    hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        hasPermission(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        true
                                    },
                                    hasNotificationListener = CailinNotificationListener.isEnabled(this@MainActivity),
                                    hasOverlayPermission = FloatingDuringCallOverlayService.canDrawOverlays(this@MainActivity),
                                    onStopAiProcessing = { controller.stopAiProcessing() },
                                    onToggleVoicePause = {
                                        controller.pauseVoiceListening(!controlState.voiceListeningPaused)
                                    },
                                    onToggleAutomationPause = {
                                        controller.pauseAutomation(!controlState.automationPaused)
                                    },
                                    onResumeAssistant = { controller.resumeAssistant() },
                                    onRequestPhonePermissions = {
                                        extraPermissionsLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.READ_PHONE_STATE,
                                                Manifest.permission.CALL_PHONE,
                                                Manifest.permission.ANSWER_PHONE_CALLS,
                                                Manifest.permission.READ_CONTACTS
                                            )
                                        )
                                    },
                                    onRequestDefaultDialer = {
                                        val req = controller.callStateManager.createDefaultDialerRequestIntent()
                                        if (req != null) runCatching { defaultDialerLauncher.launch(req) }
                                    },
                                    onRequestNotificationPermission = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                                        }
                                    },
                                    onOpenNotificationListenerSettings = {
                                        runCatching {
                                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                        }
                                    },
                                    onOpenOverlaySettings = {
                                        runCatching {
                                            startActivity(
                                                Intent(
                                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:$packageName")
                                                )
                                            )
                                        }
                                    },
                                    onRequestCalendarPermission = {
                                        extraPermissionsLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR))
                                    },
                                    onSelectDuringCallVoicePolicy = {
                                        controller.accessibilityStateManager.setDuringCallVoicePolicy(it)
                                    },
                                    onOpenCallScreen = { openCallScreen() },
                                    installedVersionInfo = installedVersionInfo,
                                    updateSettings = updateSettings,
                                    latestManifest = latestManifest,
                                    updateAvailable = updateAvailable,
                                    mandatoryUpdate = mandatoryUpdate,
                                    updateDownloadState = updateDownloadState,
                                    installSessionStatus = installSessionStatus,
                                    lastUpdateError = lastUpdateError,
                                    downloadDirectoryPath = controller.otaUpdateCoordinator.downloadManager.getDownloadDirectory().absolutePath,
                                    canRequestPackageInstalls = canRequestPackageInstalls,
                                    updateHistory = updateHistory,
                                    migrationOutcome = controller.migrationOutcome,
                                    onCheckUpdates = { controller.otaUpdateCoordinator.checkForUpdates(manual = true) },
                                    onStartOrResumeUpdateDownload = { controller.otaUpdateCoordinator.startOrResumeDownload() },
                                    onPauseUpdateDownload = { controller.otaUpdateCoordinator.pauseDownload() },
                                    onCancelUpdateDownload = { controller.otaUpdateCoordinator.cancelDownload() },
                                    onInstallUpdate = { controller.otaUpdateCoordinator.installDownloadedUpdate() },
                                    onRemindUpdateLater = { controller.otaUpdateCoordinator.remindMeLater() },
                                    onOpenUnknownAppsSettings = {
                                        runCatching {
                                            startActivity(InPlaceApkInstaller.createUnknownSourcesSettingsIntent(this@MainActivity))
                                        }
                                    },
                                    onToggleAutoUpdateCheck = { controller.otaUpdateCoordinator.setAutoCheckEnabled(it) },
                                    onToggleWifiOnlyUpdate = { controller.otaUpdateCoordinator.store.setWifiOnlyDownload(it) },
                                    onToggleUpdateNotifications = { controller.otaUpdateCoordinator.store.setNotificationsEnabled(it) },
                                    onSelectUpdateSourceType = { controller.otaUpdateCoordinator.store.setSourceType(it) },
                                    onSaveCustomUpdateUrl = { controller.otaUpdateCoordinator.store.setCustomManifestUrl(it) },
                                    onSetUpdateCheckIntervalHours = { controller.otaUpdateCoordinator.setCheckIntervalHours(it) },
                                    onSaveUpdateGithubRepo = { controller.otaUpdateCoordinator.store.setGithubRepo(it) },
                                    onSaveUpdateGithubToken = { controller.otaUpdateCoordinator.store.setGithubToken(it) },
                                    onClearUpdateDownloadCache = { controller.otaUpdateCoordinator.clearDownloadCache() },
                                    wakeWordConfig = wakeWordConfig,
                                    wakeEngineStatus = wakeStatus,
                                    orbState = orbState,
                                    serviceRunning = serviceRunning,
                                    startOnBoot = startOnBoot,
                                    continuousListening = continuousListening,
                                    batteryUnrestricted = isIgnoringBatteryOptimizations(),
                                    isOnline = isOnline,
                                    routerConfig = routerConfig,
                                    voiceSpeed = voiceSpeed,
                                    voicePitch = voicePitch,
                                    sakuraEnabled = sakuraEnabled,
                                    sakuraPerfMode = sakuraPerfMode,
                                    reducedMotion = reducedMotion,
                                    diagnostics = diagnostics,
                                    onAddWakeWord = { phrase, lang ->
                                        controller.wakeWordStore.addEntry(phrase, lang)
                                        controller.restartWakeWordEngine()
                                    },
                                    onEditWakeWord = { id, phrase ->
                                        controller.wakeWordStore.editEntry(id, phrase)
                                        controller.restartWakeWordEngine()
                                    },
                                    onDeleteWakeWord = { id ->
                                        controller.wakeWordStore.deleteEntry(id)
                                        controller.restartWakeWordEngine()
                                    },
                                    onToggleWakeEntry = { id ->
                                        controller.wakeWordStore.toggleEntry(id)
                                        controller.restartWakeWordEngine()
                                    },
                                    onSetDefaultWake = { id ->
                                        controller.wakeWordStore.setDefault(id)
                                        controller.restartWakeWordEngine()
                                    },
                                    onSetWakeSensitivity = { controller.wakeWordStore.setSensitivity(it) },
                                    onSetWakeLanguage = { controller.wakeWordStore.setLanguage(it) },
                                    onSetWakeListeningMode = { mode ->
                                        controller.wakeWordStore.setListeningMode(mode)
                                        controller.restartWakeWordEngine()
                                    },
                                    onToggleWakeSound = { controller.wakeWordStore.setPlayActivationSound(it) },
                                    onToggleAutoRestartAfterWake = { controller.wakeWordStore.setAutoRestartAfterWake(it) },
                                    onStartWakeTest = { phrases, onHeard, onMatch, onErr ->
                                        controller.startWakeWordTest(phrases, onHeard, onMatch, onErr)
                                    },
                                    onStopWakeTest = { controller.stopWakeWordTest() },
                                    onToggleService = { enable ->
                                        if (enable && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                            CailinForegroundService.start(this@MainActivity)
                                        } else if (!enable) {
                                            CailinForegroundService.stop(this@MainActivity)
                                        }
                                    },
                                    onToggleStartOnBoot = { controller.preferences.setStartOnBootEnabled(it) },
                                    onToggleContinuousListening = { controller.preferences.setVoiceConversationMode(it) },
                                    onOpenBatterySettings = { openBatteryOptimizationSettings() },
                                    onSelectVoiceEngine = { controller.llmProviderStore.setVoiceEnginePolicy(it) },
                                    onSetVoiceSpeed = { controller.updateVoiceSpeedAndPitch(speed = it) },
                                    onSetVoicePitch = { controller.updateVoiceSpeedAndPitch(pitch = it) },
                                    onToggleSakura = { controller.preferences.setSakuraEnabled(it) },
                                    onSelectSakuraPerf = { controller.preferences.setSakuraPerformanceMode(it) },
                                    onToggleReducedMotion = { controller.preferences.setReducedMotion(it) },
                                    onOpenAiScreening = { openAiScreeningScreen() },
                                    hasCallScreeningRole = hasScreeningRole,
                                    aiScreeningEnabled = screeningSettings.enabled,
                                    onRequestCallScreeningRole = {
                                        val req = CailinCallScreeningService.createRequestRoleIntent(this@MainActivity)
                                        if (req != null) runCatching { screeningRoleLauncher.launch(req) }
                                    },
                                    wakeScreenOnHeyCailin = wakeScreenOnHey,
                                    autoDismissSwipeLock = autoDismissSwipe,
                                    lockscreenQuickAssist = lockscreenQuickAssist,
                                    onToggleWakeScreenOnHeyCailin = { controller.preferences.setWakeScreenOnHeyCailin(it) },
                                    onToggleAutoDismissSwipeLock = { controller.preferences.setAutoDismissSwipeLock(it) },
                                    onToggleLockscreenQuickAssist = { controller.preferences.setLockscreenQuickAssist(it) },
                                    onTestWakeScreen = {
                                        val res = controller.unlockHelper.wakeScreen(openLockscreenAssist = true)
                                        controller.showTransientError(res.message)
                                    },
                                    onTestUnlockScreen = {
                                        val res = controller.unlockHelper.attemptUnlock(null, allowPromptFallback = true)
                                        controller.showTransientError(res.message)
                                    },
                                    onSaveGeminiModels = { fast, reasoning, live ->
                                        controller.llmProviderStore.setGeminiModels(fast, reasoning, live)
                                    },
                                    onFetchGeminiCatalog = { controller.fetchAvailableGeminiModels() },
                                    onTestGeminiLiveModel = { modelId ->
                                        controller.testGeminiLiveModel(controller.apiKeyStore.getKey(), modelId)
                                    },
                                    lastCrashReport = lastCrashReport,
                                    onCopyCrashReport = { text ->
                                        ClipboardHelper.writeText(this@MainActivity, text)
                                        controller.showTransientError("crash log copied")
                                    },
                                    onClearCrashReport = {
                                        CrashReporter.clearLastCrash(this@MainActivity)
                                        lastCrashReportState.value = ""
                                    },
                                    onClearDiagnostics = { DiagnosticLogger.clear() }
                                )
                            }

                            AppScreen.WORKSPACE -> {
                                WorkspaceScreen(
                                    controller = controller,
                                    sharedAttachments = sharedAttachments,
                                    sharedText = sharedText,
                                    onConsumeShared = {
                                        sharedAttachmentsState.value = emptyList()
                                        sharedTextState.value = ""
                                    },
                                    onPickFiles = {
                                        multiFilePickerLauncher.launch(arrayOf("*/*"))
                                    },
                                    hasCameraPermission = { hasPermission(Manifest.permission.CAMERA) },
                                    onRequestCameraPermission = {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    },
                                    onBack = { screen = AppScreen.HOME }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
        handleLockscreenAssistIntent(intent)
        handleUpdateNotificationIntent(intent)
    }

    private fun handleUpdateNotificationIntent(incoming: Intent?) {
        if (incoming?.action == UpdateCheckWorker.ACTION_OPEN_UPDATE_CENTER) {
            openUpdateCenterFromNotif.value = true
        }
    }

    private fun openCallScreen() {
        runCatching {
            startActivity(Intent(this, CallScreenActivity::class.java))
        }
    }

    private fun openAiScreeningScreen() {
        runCatching {
            startActivity(
                Intent(this, CallScreenActivity::class.java).apply {
                    putExtra(CallScreenActivity.EXTRA_OPEN_AI_SCREENING, true)
                }
            )
        }
    }

    private fun handleLockscreenAssistIntent(incoming: Intent?) {
        if (incoming?.action == CailinConstants.ACTION_LOCKSCREEN_ASSIST) {
            lockscreenAssistActiveState.value = true
            applyLockscreenDisplay(true)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLockscreenDisplay(enable: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(enable)
            setTurnScreenOn(enable)
        } else {
            if (enable) {
                window.addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                )
            } else {
                window.clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun handleShareIntent(incoming: Intent?) {
        if (incoming == null) return
        val action = incoming.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return

        val sharedStr = incoming.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val uris = mutableListOf<Uri>()
        if (action == Intent.ACTION_SEND) {
            (incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
        } else {
            incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
        }

        if (sharedStr.isNotBlank()) {
            sharedTextState.value = sharedStr
        }
        if (uris.isNotEmpty()) {
            lifecycleScope.launch {
                val processed = uris.take(5).map { controller.multimodalProcessor.processUri(it) }
                sharedAttachmentsState.value = sharedAttachmentsState.value + processed
            }
        }
        openWorkspaceFromShare.value = true
    }

    override fun onPause() {
        controller.isUiInForeground = false
        super.onPause()
    }

    override fun onStop() {
        controller.isUiInForeground = false
        super.onStop()
        if (!biometricInFlight) {
            backgroundTimestampMs.longValue = System.currentTimeMillis()
        }
    }

    override fun onResume() {
        super.onResume()
        controller.isUiInForeground = true
        controller.accessibilityStateManager.refreshAccessibilityStatus("activity_resume")
        controller.callStateManager.refreshPermissionsAndRegisterTelephony()
        hasScreeningRoleState.value = CailinCallScreeningService.isCallScreeningRoleHeld(this)
        canRequestPackageInstallsState.value = InPlaceApkInstaller.canRequestPackageInstalls(this)
        controller.otaUpdateCoordinator.refreshInstalledInfo()
        if (controller.preferences.isWakeWordEnabled() && hasPermission(Manifest.permission.RECORD_AUDIO)) {
            CailinForegroundService.start(this)
        }
        controller.ensureWakeWordState()
        val sec = controller.securityStore.current()
        if (!biometricInFlight &&
            sec.biometricLockEnabled &&
            BiometricLockManager.canAuthenticate(this) &&
            backgroundTimestampMs.longValue > 0L
        ) {
            val elapsedMs = System.currentTimeMillis() - backgroundTimestampMs.longValue
            if (elapsedMs >= sec.biometricTimeoutSec * 1_000L) {
                isAppLockedState.value = true
            }
            backgroundTimestampMs.longValue = 0L
        }
    }

    private fun promptUnlockApp() {
        if (biometricInFlight) return
        biometricInFlight = true
        lockErrorState.value = ""
        BiometricLockManager.authenticate(
            activity = this,
            title = "Unlock Cailin",
            subtitle = "confirm biometrics or device pin",
            onSuccess = {
                biometricInFlight = false
                backgroundTimestampMs.longValue = 0L
                lockErrorState.value = ""
                isAppLockedState.value = false
            },
            onError = { err ->
                biometricInFlight = false
                lockErrorState.value = err
            }
        )
    }

    private fun verifyBiometric(title: String, subtitle: String, onSuccess: () -> Unit) {
        if (biometricInFlight) return
        biometricInFlight = true
        BiometricLockManager.authenticate(
            activity = this,
            title = title,
            subtitle = subtitle,
            onSuccess = {
                biometricInFlight = false
                onSuccess()
            },
            onError = { err ->
                biometricInFlight = false
                controller.showTransientError(err)
            }
        )
    }

    private fun buildPermissionItems(): List<PermissionStatusItem> {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val list = mutableListOf(
            PermissionStatusItem(
                title = "microphone",
                purpose = "live voice & offline wake word",
                granted = hasPermission(Manifest.permission.RECORD_AUDIO),
                onManage = {
                    if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                        permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    } else {
                        openAppInfo()
                    }
                }
            ),
            PermissionStatusItem(
                title = "phone control (accessibility)",
                purpose = "screen reading & hands-free taps",
                granted = CailinAccessibilityService.isConnected(),
                onManage = { openAccessibilitySettings() }
            ),
            PermissionStatusItem(
                title = "contacts",
                purpose = "call & message lookup by name",
                granted = hasPermission(Manifest.permission.READ_CONTACTS),
                onManage = { permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS)) }
            ),
            PermissionStatusItem(
                title = "phone calls",
                purpose = "direct calling after confirmation",
                granted = hasPermission(Manifest.permission.CALL_PHONE),
                onManage = { permissionLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE)) }
            ),
            PermissionStatusItem(
                title = "battery unrestricted",
                purpose = "keep wake word active when screen off",
                granted = isIgnoringBatteryOptimizations(),
                onManage = { openBatteryOptimizationSettings() }
            ),
            PermissionStatusItem(
                title = "modify system settings",
                purpose = "direct brightness control",
                granted = Settings.System.canWrite(this),
                onManage = {
                    runCatching {
                        startActivity(
                            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                                data = Uri.parse("package:$packageName")
                            }
                        )
                    }
                }
            ),
            PermissionStatusItem(
                title = "do not disturb access",
                purpose = "direct silent ringer mode",
                granted = nm.isNotificationPolicyAccessGranted,
                onManage = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    }
                }
            ),
            PermissionStatusItem(
                title = "notification understanding",
                purpose = "read recent non-banking notifications",
                granted = CailinNotificationListener.isEnabled(this),
                onManage = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(
                1,
                PermissionStatusItem(
                    title = "notifications",
                    purpose = "foreground listener & stop button",
                    granted = hasPermission(Manifest.permission.POST_NOTIFICATIONS),
                    onManage = {
                        permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                    }
                )
            )
        }
        return list
    }

    private fun applySystemBarContrast(
        isDark: Boolean,
        preset: ThemePreset,
        customAccentHex: String
    ) {
        val palette = resolveCailinPalette(isDark, preset, customAccentHex)
        val bgInt = palette.background.toArgb()
        val barStyle = if (palette.isDark) {
            SystemBarStyle.dark(bgInt)
        } else {
            SystemBarStyle.light(bgInt, bgInt)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
    }

    private fun requestInitialPermissionsIfNeeded() {
        val missing = mutableListOf<String>()
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else if (controller.preferences.isWakeWordEnabled()) {
            CailinForegroundService.start(this)
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun openBatteryOptimizationSettings() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(direct) }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun openAppInfo() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }
}
