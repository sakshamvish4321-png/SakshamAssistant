package com.saksham.cailin.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.saksham.cailin.audio.VoicePreviewPlayer
import com.saksham.cailin.data.ApiKeyStore
import com.saksham.cailin.data.SakshamConstants
import com.saksham.cailin.data.SakshamPreferences
import com.saksham.cailin.live.LiveVoiceSession
import com.saksham.cailin.tools.ToolDispatcher
import com.saksham.cailin.ui.orb.OrbState
import com.saksham.cailin.wake.WakeWordEngine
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
class SakshamController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val micTransitionLock = Any()

    val apiKeyStore = ApiKeyStore(appContext)
    val preferences = SakshamPreferences(appContext)
    val toolDispatcher = ToolDispatcher(appContext, preferences)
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

    private val wakeWordEngine = WakeWordEngine(appContext) {
        scope.launch {
            startLiveSession()
        }
    }

    private val liveSession = LiveVoiceSession(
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

    init {
        refreshStatusText()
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
            delay(SakshamConstants.ERROR_BANNER_MS)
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
        private var instance: SakshamController? = null

        fun get(context: Context): SakshamController =
            instance ?: synchronized(this) {
                instance ?: SakshamController(context.applicationContext).also { instance = it }
            }
    }
}
