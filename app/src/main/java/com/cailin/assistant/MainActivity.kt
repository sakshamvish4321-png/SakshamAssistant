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
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.cailin.assistant.data.ThemePreset
import com.cailin.assistant.live.GeminiLiveClient
import com.cailin.assistant.security.BiometricLockManager
import com.cailin.assistant.service.CailinAccessibilityService
import com.cailin.assistant.service.CailinController
import com.cailin.assistant.service.CailinForegroundService
import com.cailin.assistant.ui.home.HomeScreen
import com.cailin.assistant.ui.security.BiometricLockOverlay
import com.cailin.assistant.ui.settings.PermissionStatusItem
import com.cailin.assistant.ui.settings.SettingsScreen
import com.cailin.assistant.ui.theme.CailinTheme
import com.cailin.assistant.ui.theme.resolveCailinPalette
import com.cailin.assistant.update.InPlaceApkInstaller
import com.cailin.assistant.update.UpdateCheckWorker

private enum class AppScreen {
    HOME,
    SETTINGS
}

class MainActivity : FragmentActivity() {

    private lateinit var controller: CailinController

    private var pendingExportPassphrase: String? = null
    private var exportStatusState = mutableStateOf("")
    private var isAppLockedState = mutableStateOf(false)
    private var lockErrorState = mutableStateOf("")
    private var backgroundTimestampMs = mutableLongStateOf(0L)
    private var biometricInFlight = false
    private var openUpdateCenterFromNotif = mutableStateOf(false)
    private var canRequestPackageInstallsState = mutableStateOf(false)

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
        canRequestPackageInstallsState.value = InPlaceApkInstaller.canRequestPackageInstalls(this)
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
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val statusText by controller.statusText.collectAsState()
            val batteryPromptShown by controller.preferences.batteryPromptShown.collectAsState()
            val wakePulseTrigger by controller.wakePulseTrigger.collectAsState()

            val personalization by controller.personalizationStore.settings.collectAsState()
            val customCommands by controller.personalizationStore.commands.collectAsState()
            val security by controller.securityStore.settings.collectAsState()
            val memories by controller.memoryStore.memories.collectAsState()
            val sessionsToday by controller.securityStore.sessionsToday.collectAsState()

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
            var openUpdateCenterDirect by remember { mutableStateOf(false) }
            val needsBatteryPrompt = !batteryPromptShown && !isIgnoringBatteryOptimizations()
            val isLocked by isAppLockedState
            val lockError by lockErrorState
            val exportStatus by exportStatusState
            val openUpdateFromNotif by openUpdateCenterFromNotif

            LaunchedEffect(openUpdateFromNotif) {
                if (openUpdateFromNotif) {
                    openUpdateCenterDirect = true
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

            CailinTheme(
                darkTheme = darkTheme,
                themePreset = personalization.themePreset,
                customAccentHex = personalization.customAccentHex
            ) {
                if (isLocked) {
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
                                    showBatteryPrompt = needsBatteryPrompt,
                                    orbStyle = personalization.orbStyle,
                                    orbColorMode = personalization.orbColorMode,
                                    orbSpeedScale = personalization.orbSpeedScale,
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
                                    updateAvailableLabel = if (updateAvailable && latestManifest != null) {
                                        "update v${latestManifest!!.latestVersionName} ->"
                                    } else {
                                        ""
                                    },
                                    onOpenUpdateCenter = {
                                        openUpdateCenterDirect = true
                                        screen = AppScreen.SETTINGS
                                    },
                                    onRunCommand = { cmd -> controller.executeCustomCommand(cmd) },
                                    onTogglePrivateMode = {
                                        controller.securityStore.setPrivateMode(!security.privateMode)
                                    },
                                    onOpenSettings = {
                                        openUpdateCenterDirect = false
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
                                    hasMicPermission = { hasPermission(Manifest.permission.RECORD_AUDIO) },
                                    isAccessibilityConnected = {
                                        CailinAccessibilityService.isConnected()
                                    },
                                    isAccessibilityConfigured = {
                                        CailinAccessibilityService.isConfiguredInSettings(this@MainActivity)
                                    },
                                    onBack = {
                                        openUpdateCenterDirect = false
                                        screen = AppScreen.HOME
                                    },
                                    onSaveApiKey = { controller.saveApiKey(it) },
                                    onClearApiKey = { controller.clearApiKey() },
                                    onTestApiKey = { key -> GeminiLiveClient.testConnection(key) },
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
                                    startInUpdateCenter = openUpdateCenterDirect,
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
                                    onClearUpdateDownloadCache = { controller.otaUpdateCoordinator.clearDownloadCache() }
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
        handleUpdateNotificationIntent(intent)
    }

    private fun handleUpdateNotificationIntent(intent: Intent?) {
        if (intent?.action == UpdateCheckWorker.ACTION_OPEN_UPDATE_CENTER) {
            openUpdateCenterFromNotif.value = true
            intent.action = null
        }
    }

    override fun onStop() {
        super.onStop()
        if (!biometricInFlight) {
            backgroundTimestampMs.longValue = System.currentTimeMillis()
        }
    }

    override fun onResume() {
        super.onResume()
        canRequestPackageInstallsState.value = InPlaceApkInstaller.canRequestPackageInstalls(this)
        controller.otaUpdateCoordinator.refreshInstalledInfo()
        val sec = controller.securityStore.current()
        if (sec.biometricLockEnabled &&
            !biometricInFlight &&
            BiometricLockManager.canAuthenticate(this)
        ) {
            val bgAt = backgroundTimestampMs.longValue
            if (bgAt > 0L) {
                val elapsedSec = (System.currentTimeMillis() - bgAt) / 1000L
                if (elapsedSec >= sec.biometricTimeoutSec) {
                    isAppLockedState.value = true
                }
            }
        }
        controller.ensureWakeWordState()
    }

    private fun promptUnlockApp() {
        if (biometricInFlight) return
        biometricInFlight = true
        lockErrorState.value = ""
        BiometricLockManager.authenticate(
            activity = this,
            title = "Unlock Cailin",
            subtitle = "verify identity to continue",
            onSuccess = {
                biometricInFlight = false
                isAppLockedState.value = false
                lockErrorState.value = ""
                backgroundTimestampMs.longValue = 0L
            },
            onError = { msg ->
                biometricInFlight = false
                lockErrorState.value = msg
            }
        )
    }

    private fun verifyBiometric(title: String, subtitle: String, onSuccess: () -> Unit) {
        if (!BiometricLockManager.canAuthenticate(this)) {
            onSuccess()
            return
        }
        biometricInFlight = true
        BiometricLockManager.authenticate(
            activity = this,
            title = title,
            subtitle = subtitle,
            onSuccess = {
                biometricInFlight = false
                onSuccess()
            },
            onError = { msg ->
                biometricInFlight = false
                controller.showTransientError(msg)
            }
        )
    }

    private fun buildPermissionItems(): List<PermissionStatusItem> {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val list = mutableListOf(
            PermissionStatusItem(
                title = "microphone",
                purpose = "voice conversation & offline wake word",
                granted = hasPermission(Manifest.permission.RECORD_AUDIO),
                onManage = { requestInitialPermissionsIfNeeded() }
            ),
            PermissionStatusItem(
                title = "phone control (accessibility)",
                purpose = "read screen & perform gestures",
                granted = CailinAccessibilityService.isConnected(),
                onManage = { openAccessibilitySettings() }
            ),
            PermissionStatusItem(
                title = "contacts & calls",
                purpose = "call contacts by name",
                granted = hasPermission(Manifest.permission.READ_CONTACTS) &&
                    hasPermission(Manifest.permission.CALL_PHONE),
                onManage = {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
                    )
                }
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
                title = "install app updates",
                purpose = "verified in-place OTA upgrades",
                granted = InPlaceApkInstaller.canRequestPackageInstalls(this),
                onManage = {
                    runCatching {
                        startActivity(InPlaceApkInstaller.createUnknownSourcesSettingsIntent(this))
                    }
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(
                1,
                PermissionStatusItem(
                    title = "notifications",
                    purpose = "foreground listener, stop button & update alerts",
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
