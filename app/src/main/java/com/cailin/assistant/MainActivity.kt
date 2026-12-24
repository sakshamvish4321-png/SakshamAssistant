package com.cailin.assistant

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
import com.cailin.assistant.live.GeminiLiveClient
import com.cailin.assistant.service.CailinAccessibilityService
import com.cailin.assistant.service.CailinController
import com.cailin.assistant.service.CailinForegroundService
import com.cailin.assistant.ui.home.HomeScreen
import com.cailin.assistant.ui.settings.SettingsScreen
import com.cailin.assistant.ui.theme.CailinTheme

private enum class AppScreen {
    HOME,
    SETTINGS
}

class MainActivity : ComponentActivity() {

    private lateinit var controller: CailinController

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = CailinController.get(this)

        applySystemBarContrast(controller.preferences.isDarkTheme())
        requestInitialPermissionsIfNeeded()

        setContent {
            val darkTheme by controller.preferences.darkTheme.collectAsState()
            val wakeEnabled by controller.preferences.wakeWordEnabled.collectAsState()
            val selectedVoice by controller.preferences.voice.collectAsState()
            val maskedKey by controller.apiKeyStore.maskedKey.collectAsState()
            val hasVoicePrint by controller.voicePrintStore.hasVoicePrint.collectAsState()
            val voiceMatchEnabled by controller.voicePrintStore.voiceMatchEnabled.collectAsState()
            val orbState by controller.orbState.collectAsState()
            val audioLevel by controller.audioLevel.collectAsState()
            val statusText by controller.statusText.collectAsState()
            val batteryPromptShown by controller.preferences.batteryPromptShown.collectAsState()

            var screen by remember { mutableStateOf(AppScreen.HOME) }
            val needsBatteryPrompt = !batteryPromptShown && !isIgnoringBatteryOptimizations()

            LaunchedEffect(darkTheme) {
                applySystemBarContrast(darkTheme)
            }

            LaunchedEffect(wakeEnabled) {
                if (wakeEnabled && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    CailinForegroundService.start(this@MainActivity)
                }
                controller.ensureWakeWordState()
            }

            CailinTheme(darkTheme = darkTheme) {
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
                                showBatteryPrompt = needsBatteryPrompt,
                                onOpenSettings = { screen = AppScreen.SETTINGS },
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
                                onBack = { screen = AppScreen.HOME },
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
                                    controller.preferences.setDarkTheme(isDark)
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
                                onOpenAccessibilitySettings = { openAccessibilitySettings() }
                            )
                        }
                    }
                }
            }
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
