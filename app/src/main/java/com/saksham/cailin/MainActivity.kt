package com.saksham.cailin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.saksham.cailin.data.EngineMode
import com.saksham.cailin.live.GeminiLiveClient
import com.saksham.cailin.service.SakshamAccessibilityService
import com.saksham.cailin.service.SakshamController
import com.saksham.cailin.service.SakshamForegroundService
import com.saksham.cailin.ui.chat.ChatScreen
import com.saksham.cailin.ui.home.HomeScreen
import com.saksham.cailin.ui.settings.SettingsScreen
import com.saksham.cailin.ui.theme.SakshamTheme

private enum class AppScreen {
    HOME,
    CHAT,
    SETTINGS
}

class MainActivity : ComponentActivity() {

    private lateinit var controller: SakshamController

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            if (controller.preferences.isWakeWordEnabled()) {
                SakshamForegroundService.start(this)
            }
            controller.ensureWakeWordState()
            controller.refreshDiagnostics()
        } else {
            controller.showTransientError("microphone permission denied")
        }
    }

    private val importGgufLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            controller.importLocalModel(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = SakshamController.get(this)

        applySystemBarContrast(controller.preferences.isDarkTheme())
        requestInitialPermissionsIfNeeded()

        setContent {
            val darkTheme by controller.preferences.darkTheme.collectAsState()
            val wakeEnabled by controller.preferences.wakeWordEnabled.collectAsState()
            val selectedVoice by controller.preferences.voice.collectAsState()
            val localAiEnabled by controller.preferences.localAiEnabled.collectAsState()
            val engineMode by controller.preferences.engineMode.collectAsState()
            val localContextSize by controller.preferences.localContextSize.collectAsState()
            val localThreadCount by controller.preferences.localThreadCount.collectAsState()
            val voiceConvMode by controller.preferences.voiceConversationMode.collectAsState()
            val sttLanguage by controller.preferences.sttLanguage.collectAsState()

            val maskedKey by controller.apiKeyStore.maskedKey.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val statusText by controller.statusText.collectAsState()
            val liveTranscript by controller.liveTranscript.collectAsState()
            val engineStatus by controller.engineManager.status.collectAsState()
            val modelInstallState by controller.modelManager.installState.collectAsState()
            val modelLoadState by controller.localLlmEngine.loadState.collectAsState()
            val runtimeInfo by controller.localLlmEngine.runtimeInfo.collectAsState()
            val modelError by controller.localLlmEngine.lastError.collectAsState()
            val sttDiagnostics by controller.localVoiceSession.speechRecognizer.diagnostics.collectAsState()
            val ttsDiagnostics by controller.localVoiceSession.ttsEngine.diagnostics.collectAsState()
            val chatMessages by controller.chatHistoryStore.messages.collectAsState()
            val streamingReply by controller.streamingReply.collectAsState()
            val isGeneratingText by controller.isGeneratingText.collectAsState()
            val batteryPromptShown by controller.preferences.batteryPromptShown.collectAsState()

            var screen by remember { mutableStateOf(AppScreen.HOME) }
            val needsBatteryPrompt = !batteryPromptShown && !isIgnoringBatteryOptimizations()

            LaunchedEffect(darkTheme) {
                applySystemBarContrast(darkTheme)
            }

            LaunchedEffect(wakeEnabled) {
                if (wakeEnabled && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    SakshamForegroundService.start(this@MainActivity)
                }
                controller.ensureWakeWordState()
            }

            SakshamTheme(darkTheme = darkTheme) {
                AnimatedContent(
                    targetState = screen,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(220)) togetherWith
                            fadeOut(animationSpec = tween(180))
                    },
                    label = "root_nav"
                ) { current ->
                    when (current) {
                        AppScreen.HOME -> {
                            HomeScreen(
                                orbState = orbState,
                                audioLevel = audioLevel,
                                statusText = statusText,
                                liveTranscript = liveTranscript,
                                engineStatus = engineStatus,
                                localAiEnabled = localAiEnabled,
                                voiceConversationMode = voiceConvMode,
                                showBatteryPrompt = needsBatteryPrompt,
                                onOpenSettings = { screen = AppScreen.SETTINGS },
                                onOpenChat = { screen = AppScreen.CHAT },
                                onToggleLocalAi = {
                                    controller.preferences.setLocalAiEnabled(!localAiEnabled)
                                },
                                onToggleVoiceConversation = {
                                    controller.preferences.setVoiceConversationMode(!voiceConvMode)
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

                        AppScreen.CHAT -> {
                            ChatScreen(
                                messages = chatMessages,
                                streamingReply = streamingReply,
                                isGenerating = isGeneratingText,
                                engineStatus = engineStatus,
                                onSend = { text, speak ->
                                    controller.sendTextMessage(text, speakResponse = speak)
                                },
                                onCancelGeneration = {
                                    controller.localLlmEngine.cancelGeneration()
                                },
                                onClearHistory = {
                                    controller.clearConversationHistory()
                                },
                                onBack = { screen = AppScreen.HOME }
                            )
                        }

                        AppScreen.SETTINGS -> {
                            SettingsScreen(
                                maskedApiKey = maskedKey,
                                currentApiKey = controller.apiKeyStore.getKey(),
                                selectedVoice = selectedVoice,
                                wakeWordEnabled = wakeEnabled,
                                darkTheme = darkTheme,
                                localAiEnabled = localAiEnabled,
                                engineMode = engineMode,
                                engineStatus = engineStatus,
                                modelInstallState = modelInstallState,
                                modelLoadState = modelLoadState,
                                runtimeInfo = runtimeInfo,
                                modelError = modelError,
                                localContextSize = localContextSize,
                                localThreadCount = localThreadCount,
                                voiceConversationMode = voiceConvMode,
                                sttLanguage = sttLanguage,
                                sttDiagnostics = sttDiagnostics,
                                ttsDiagnostics = ttsDiagnostics,
                                chatMessageCount = chatMessages.size,
                                isAccessibilityEnabled = {
                                    SakshamAccessibilityService.isEnabled(this@MainActivity)
                                },
                                onBack = { screen = AppScreen.HOME },
                                onSaveApiKey = { controller.saveApiKey(it) },
                                onClearApiKey = { controller.clearApiKey() },
                                onTestApiKey = { key -> GeminiLiveClient.testConnection(key) },
                                onSelectVoice = { controller.preferences.setVoice(it) },
                                onPreviewVoice = { controller.previewVoice(it) },
                                onToggleWakeWord = { enabled ->
                                    controller.setWakeWordEnabled(enabled)
                                    if (enabled && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                        SakshamForegroundService.start(this@MainActivity)
                                    } else if (!enabled) {
                                        SakshamForegroundService.stop(this@MainActivity)
                                    }
                                },
                                onToggleTheme = { isDark ->
                                    controller.preferences.setDarkTheme(isDark)
                                },
                                onToggleLocalAi = { enabled ->
                                    controller.preferences.setLocalAiEnabled(enabled)
                                },
                                onCycleEngineMode = {
                                    val modes = EngineMode.entries
                                    val next = modes[(modes.indexOf(engineMode) + 1) % modes.size]
                                    controller.preferences.setEngineMode(next)
                                },
                                onStartModelDownload = {
                                    controller.modelManager.startDownloadWithUserConsent()
                                },
                                onCancelModelDownload = {
                                    controller.modelManager.cancelDownload()
                                },
                                onImportLocalModel = {
                                    importGgufLauncher.launch(arrayOf("*/*"))
                                },
                                onLoadLocalModel = {
                                    controller.loadLocalModelNow()
                                },
                                onUnloadLocalModel = {
                                    controller.unloadLocalModelNow()
                                },
                                onDeleteLocalModel = {
                                    controller.deleteLocalModel()
                                },
                                onSelectContextSize = { size ->
                                    controller.preferences.setLocalContextSize(size)
                                },
                                onSelectThreadCount = { threads ->
                                    controller.preferences.setLocalThreadCount(threads)
                                },
                                onToggleVoiceConversation = { enabled ->
                                    controller.preferences.setVoiceConversationMode(enabled)
                                },
                                onSelectSttLanguage = { lang ->
                                    controller.preferences.setSttLanguage(lang)
                                },
                                onOpenSystemTtsSettings = {
                                    openSystemTtsSettings()
                                },
                                onRefreshVoiceDiagnostics = {
                                    controller.refreshDiagnostics()
                                },
                                onClearHistory = {
                                    controller.clearConversationHistory()
                                    controller.showTransientError("conversation history cleared")
                                },
                                onOpenAppInfo = { openAppInfo() },
                                onOpenAccessibilitySettings = { openAccessibilitySettings() }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        controller.refreshDiagnostics()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::controller.isInitialized) {
            controller.onTrimMemory(level)
        }
    }

    private fun applySystemBarContrast(isDark: Boolean) {
        val barStyle = if (isDark) {
            SystemBarStyle.dark(Color.BLACK)
        } else {
            SystemBarStyle.light(Color.WHITE, Color.WHITE)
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
            SakshamForegroundService.start(this)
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

    private fun openSystemTtsSettings() {
        runCatching {
            startActivity(Intent("com.android.settings.TTS_SETTINGS"))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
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
