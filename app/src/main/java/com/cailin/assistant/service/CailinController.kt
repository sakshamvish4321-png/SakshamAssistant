package com.cailin.assistant.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.cailin.assistant.audio.VoicePreviewPlayer
import com.cailin.assistant.data.ApiKeyStore
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.VoicePrintStore
import com.cailin.assistant.live.LiveVoiceSession
import com.cailin.assistant.tools.DeviceUnlockHelper
import com.cailin.assistant.tools.ToolDispatcher
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.wake.VoiceMatchResult
import com.cailin.assistant.wake.VoiceMatcher
import com.cailin.assistant.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Central state coordinator. Strictly enforces ONE microphone owner at a time:
 * WakeWordEngine stops synchronously and releases AudioRecord/Recognizer BEFORE
 * LiveVoiceSession starts, and restarts when LiveVoiceSession ends.
 */
class CailinController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val micTransitionLock = Any()

    val apiKeyStore = ApiKeyStore(appContext)
    val preferences = CailinPreferences(appContext)
    val voicePrintStore = VoicePrintStore(appContext)
    val voiceMatcher = VoiceMatcher(voicePrintStore)
    val unlockHelper = DeviceUnlockHelper(appContext, voicePrintStore)

    private lateinit var liveSession: LiveVoiceSession
    val toolDispatcher = ToolDispatcher(
        context = appContext,
        preferences = preferences,
        unlockHelper = unlockHelper,
        recentPcmProvider = {
            if (::liveSession.isInitialized) liveSession.getRecentMicPcm() else ByteArray(0)
        }
    )
    private val voicePreviewPlayer = VoicePreviewPlayer(appContext, scope)

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _statusText = MutableStateFlow("standby")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _taskActive = MutableStateFlow(false)
    val taskActive: StateFlow<Boolean> = _taskActive.asStateFlow()

    private var errorJob: Job? = null
    private var transientErrorActive = false
    private var liveSessionActive = false

    private val wakeWordEngine = WakeWordEngine(appContext) { _, capturedPcm ->
        scope.launch {
            handleWakeDetected(capturedPcm)
        }
    }

    init {
        liveSession = LiveVoiceSession(
            context = appContext,
            scope = scope,
            preferences = preferences,
            toolDispatcher = toolDispatcher,
            onState = { state ->
                _orbState.value = state
                refreshStatusText()
            },
            onAudioLevel = { level ->
                _audioLevel.value = level
            },
            onTransientError = { message ->
                showTransientError(message)
            },
            onTaskActiveChanged = { running ->
                _taskActive.value = running
            },
            onEnded = {
                synchronized(micTransitionLock) {
                    liveSessionActive = false
                }
                _orbState.value = OrbState.STANDBY
                refreshStatusText()
                ensureWakeWordState()
            }
        )
        refreshStatusText()
    }

    private fun handleWakeDetected(capturedPcm: ByteArray) {
        val locked = unlockHelper.isDeviceLocked() || !unlockHelper.isScreenInteractive()
        if (locked && voicePrintStore.isVoiceMatchEnabled()) {
            val match = unlockHelper.verifyWakeUtterance(capturedPcm)
            if (!match.matched) {
                showTransientError("voice mismatch")
                synchronized(micTransitionLock) {
                    wakeWordEngine.stop()
                }
                ensureWakeWordState()
                return
            }
            unlockHelper.attemptUnlock(capturedPcm)
        } else if (voicePrintStore.hasVoicePrint.value && capturedPcm.isNotEmpty()) {
            unlockHelper.verifyWakeUtterance(capturedPcm)
        }
        startLiveSession()
    }

    fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun ensureWakeWordState() {
        scope.launch {
            synchronized(micTransitionLock) {
                if (liveSessionActive || !preferences.isWakeWordEnabled() || !hasMicPermission()) {
                    wakeWordEngine.stop()
                    return@synchronized
                }
                if (!wakeWordEngine.isRunning()) {
                    wakeWordEngine.start()
                }
            }
        }
    }

    fun pauseWakeWordForVoiceMatch() {
        synchronized(micTransitionLock) {
            wakeWordEngine.stop()
        }
    }

    fun resumeWakeWordAfterVoiceMatch() {
        ensureWakeWordState()
    }

    fun enrollVoiceSamples(samples: List<ByteArray>): Boolean = voiceMatcher.enroll(samples)

    fun verifyVoiceSample(pcmBytes: ByteArray): VoiceMatchResult = voiceMatcher.verify(pcmBytes)

    fun setVoiceMatchEnabled(enabled: Boolean) {
        voicePrintStore.setVoiceMatchEnabled(enabled)
    }

    fun clearVoicePrint() {
        voicePrintStore.clearEmbedding()
    }

    fun startLiveSession() {
        if (!hasMicPermission()) {
            showTransientError("allow microphone permission")
            return
        }
        val key = apiKeyStore.getKey()
        if (key.isEmpty()) {
            _orbState.value = OrbState.STANDBY
            refreshStatusText()
            return
        }

        voicePreviewPlayer.stop()
        synchronized(micTransitionLock) {
            if (liveSessionActive) return
            // Release wake word mic synchronously BEFORE live session opens AudioRecord.
            wakeWordEngine.stop()
            liveSessionActive = true
        }
        liveSession.start(key)
    }

    fun stopActiveSessionAndTasks() {
        toolDispatcher.cancelAll()
        voicePreviewPlayer.stop()
        liveSession.requestStop()
        synchronized(micTransitionLock) {
            liveSessionActive = false
        }
        _orbState.value = OrbState.STANDBY
        _taskActive.value = false
        refreshStatusText()
        ensureWakeWordState()
    }

    fun toggleSessionOnOrbTap() {
        if (liveSessionActive) {
            stopActiveSessionAndTasks()
        } else {
            startLiveSession()
        }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        preferences.setWakeWordEnabled(enabled)
        ensureWakeWordState()
    }

    fun previewVoice(voiceName: String) {
        preferences.setVoice(voiceName)
        val key = apiKeyStore.getKey()
        if (key.isEmpty()) {
            showTransientError("add your api key in settings")
            return
        }
        voicePreviewPlayer.preview(key, voiceName) { err ->
            showTransientError(err)
        }
    }

    fun saveApiKey(raw: String) {
        apiKeyStore.saveKey(raw)
        refreshStatusText()
    }

    fun clearApiKey() {
        apiKeyStore.clearKey()
        refreshStatusText()
    }

    fun showTransientError(message: String) {
        errorJob?.cancel()
        transientErrorActive = true
        _statusText.value = message.lowercase()
        errorJob = scope.launch {
            delay(CailinConstants.ERROR_BANNER_MS)
            transientErrorActive = false
            refreshStatusText()
        }
    }

    fun shutdownWakeWord() {
        synchronized(micTransitionLock) {
            wakeWordEngine.stop()
        }
    }

    private fun refreshStatusText() {
        if (transientErrorActive) return
        _statusText.value = if (_orbState.value == OrbState.STANDBY && !apiKeyStore.hasKey.value) {
            "add your api key in settings"
        } else {
            _orbState.value.label
        }
    }

    companion object {
        @Volatile
        private var instance: CailinController? = null

        fun get(context: Context): CailinController =
            instance ?: synchronized(this) {
                instance ?: CailinController(context.applicationContext).also { instance = it }
            }
    }
}
