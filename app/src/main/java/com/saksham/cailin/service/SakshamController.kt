package com.saksham.cailin.service

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.saksham.cailin.audio.VoicePreviewPlayer
import com.saksham.cailin.data.ApiKeyStore
import com.saksham.cailin.data.ChatHistoryStore
import com.saksham.cailin.data.EngineMode
import com.saksham.cailin.data.SakshamConstants
import com.saksham.cailin.data.SakshamPreferences
import com.saksham.cailin.engine.ActiveAiBackend
import com.saksham.cailin.engine.AiEngineManager
import com.saksham.cailin.engine.NetworkMonitor
import com.saksham.cailin.live.LiveVoiceSession
import com.saksham.cailin.llm.LocalLlmEngine
import com.saksham.cailin.llm.LocalModelLoadState
import com.saksham.cailin.llm.ModelInstallState
import com.saksham.cailin.llm.ModelManager
import com.saksham.cailin.tools.OfflineActionRouter
import com.saksham.cailin.tools.PromptBuilder
import com.saksham.cailin.tools.ToolDispatcher
import com.saksham.cailin.ui.orb.OrbState
import com.saksham.cailin.voice.LocalVoiceSession
import com.saksham.cailin.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Central state coordinator for Cailin:
 * - Strictly enforces ONE microphone owner at a time (WakeWordEngine vs LiveVoiceSession vs LocalVoiceSession)
 * - Coordinates offline-first Local LLM (llama.cpp) + Cloud Gemini Live switching
 * - Handles text chat streaming, continuous voice mode, and low-memory lifecycle callbacks
 */
class SakshamController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val micTransitionLock = Any()

    val apiKeyStore = ApiKeyStore(appContext)
    val preferences = SakshamPreferences(appContext)
    val chatHistoryStore = ChatHistoryStore(appContext)
    val toolDispatcher = ToolDispatcher(appContext, preferences)
    val modelManager = ModelManager(appContext, scope)
    val localLlmEngine = LocalLlmEngine(appContext)
    val networkMonitor = NetworkMonitor(appContext)
    val engineManager = AiEngineManager()

    private val voicePreviewPlayer = VoicePreviewPlayer(appContext, scope)

    private val _orbState = MutableStateFlow(OrbState.OFFLINE)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _statusText = MutableStateFlow("offline")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _taskActive = MutableStateFlow(false)
    val taskActive: StateFlow<Boolean> = _taskActive.asStateFlow()

    private val _liveTranscript = MutableStateFlow("")
    val liveTranscript: StateFlow<String> = _liveTranscript.asStateFlow()

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _isGeneratingText = MutableStateFlow(false)
    val isGeneratingText: StateFlow<Boolean> = _isGeneratingText.asStateFlow()

    private var errorJob: Job? = null
    private var textJob: Job? = null
    private var transientErrorActive = false
    private var liveSessionActive = false
    private var localSessionActive = false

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
            // Offline-first fallback: never leak raw cloud API errors if local AI is usable.
            if (preferences.isLocalAiEnabled() && modelManager.isModelInstalled()) {
                engineManager.markCloudFallback()
                scope.launch {
                    synchronized(micTransitionLock) {
                        liveSessionActive = false
                    }
                    startLocalVoiceInternal()
                }
            } else {
                showTransientError(message)
            }
        },
        onTaskActiveChanged = { running ->
            _taskActive.value = running
        },
        onEnded = {
            synchronized(micTransitionLock) {
                liveSessionActive = false
            }
            resetIdleOrbState()
            ensureWakeWordState()
        }
    )

    val localVoiceSession = LocalVoiceSession(
        context = appContext,
        scope = scope,
        preferences = preferences,
        localLlmEngine = localLlmEngine,
        modelManager = modelManager,
        chatHistoryStore = chatHistoryStore,
        toolDispatcher = toolDispatcher,
        onState = { state ->
            _orbState.value = state
            refreshStatusText()
        },
        onAudioLevel = { level ->
            _audioLevel.value = level
        },
        onTranscriptUpdate = { partial ->
            _liveTranscript.value = partial
        },
        onTransientError = { message ->
            showTransientError(message)
        },
        onEnded = {
            synchronized(micTransitionLock) {
                localSessionActive = false
            }
            _liveTranscript.value = ""
            resetIdleOrbState()
            ensureWakeWordState()
        }
    )

    init {
        observeEngineStatus()
        resetIdleOrbState()
    }

    private fun observeEngineStatus() {
        scope.launch {
            combine(
                preferences.engineMode,
                preferences.localAiEnabled,
                networkMonitor.isOnline,
                apiKeyStore.hasKey,
                modelManager.installState,
                localLlmEngine.loadState
            ) { values ->
                val mode = values[0] as EngineMode
                val localEnabled = values[1] as Boolean
                val online = values[2] as Boolean
                val hasKey = values[3] as Boolean
                val installState = values[4] as ModelInstallState
                val loadState = values[5] as LocalModelLoadState
                val installed = installState is ModelInstallState.Installed || modelManager.isModelInstalled()
                engineManager.update(
                    requestedMode = mode,
                    localAiEnabled = localEnabled,
                    isOnline = online,
                    hasApiKey = hasKey,
                    modelInstalled = installed,
                    modelLoadState = loadState,
                    voiceReady = hasMicPermission() && localVoiceSession.ttsEngine.diagnostics.value.ready,
                    voiceInfo = if (hasMicPermission()) "Ready" else "Mic Needed"
                )
            }.collect {
                if (!liveSessionActive && !localSessionActive && !_isGeneratingText.value) {
                    resetIdleOrbState()
                }
            }
        }
    }

    fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun refreshDiagnostics() {
        networkMonitor.refresh()
        modelManager.refreshInstalledModel()
        localVoiceSession.speechRecognizer.refreshDiagnostics()
        localVoiceSession.ttsEngine.refreshDiagnostics()
    }

    fun ensureWakeWordState() {
        scope.launch {
            synchronized(micTransitionLock) {
                if (liveSessionActive ||
                    localSessionActive ||
                    !preferences.isWakeWordEnabled() ||
                    !hasMicPermission()
                ) {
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

        voicePreviewPlayer.stop()
        val snapshot = refreshSnapshot()

        val shouldUseCloud = snapshot.activeBackend == ActiveAiBackend.CLOUD &&
            snapshot.isOnline &&
            apiKeyStore.getKey().isNotEmpty()

        if (shouldUseCloud) {
            val key = apiKeyStore.getKey()
            synchronized(micTransitionLock) {
                if (liveSessionActive || localSessionActive) return
                wakeWordEngine.stop()
                liveSessionActive = true
            }
            liveSession.start(key)
        } else {
            startLocalVoiceInternal()
        }
    }

    private fun startLocalVoiceInternal() {
        if (!modelManager.isModelInstalled()) {
            showTransientError("download local model in settings")
            resetIdleOrbState()
            ensureWakeWordState()
            return
        }
        synchronized(micTransitionLock) {
            if (liveSessionActive || localSessionActive) return
            wakeWordEngine.stop()
            localSessionActive = true
        }
        localVoiceSession.start()
    }

    fun stopActiveSessionAndTasks() {
        toolDispatcher.cancelAll()
        voicePreviewPlayer.stop()
        textJob?.cancel()
        textJob = null
        _isGeneratingText.value = false
        _streamingReply.value = ""
        _liveTranscript.value = ""
        localLlmEngine.cancelGeneration()

        liveSession.requestStop()
        localVoiceSession.stop()

        synchronized(micTransitionLock) {
            liveSessionActive = false
            localSessionActive = false
        }
        _taskActive.value = false
        resetIdleOrbState()
        ensureWakeWordState()
    }

    fun toggleSessionOnOrbTap() {
        if (localSessionActive && localVoiceSession.ttsEngine.isSpeaking()) {
            // Tapping orb while Cailin speaks interrupts her cleanly and listens immediately.
            localVoiceSession.interruptSpeakingAndListen()
            return
        }
        if (liveSessionActive || localSessionActive) {
            stopActiveSessionAndTasks()
        } else {
            startLiveSession()
        }
    }

    fun sendTextMessage(rawText: String, speakResponse: Boolean = false) {
        val clean = rawText.trim()
        if (clean.isEmpty() || _isGeneratingText.value) return

        chatHistoryStore.append("user", clean, source = "local")
        _isGeneratingText.value = true
        _streamingReply.value = ""
        _orbState.value = OrbState.THINKING
        refreshStatusText()

        textJob?.cancel()
        textJob = scope.launch(Dispatchers.IO) {
            try {
                val cmd = OfflineActionRouter.matchCommand(clean)
                if (cmd != null) {
                    if (cmd.toolName != "blocked_notice") {
                        toolDispatcher.dispatch(cmd.toolName, cmd.args) {}
                    }
                    chatHistoryStore.append("assistant", cmd.spokenReply, source = "action")
                    if (speakResponse) {
                        localVoiceSession.ttsEngine.speakSegment(cmd.spokenReply, flushQueue = true)
                    }
                    return@launch
                }

                if (!ensureLocalModelLoaded()) {
                    chatHistoryStore.append(
                        "assistant",
                        "Local model is not installed yet. Open settings -> local model to install Qwen2.5-0.5B.",
                        source = "local"
                    )
                    return@launch
                }

                val builder = StringBuilder()
                val res = localLlmEngine.generateReply(clean, maxTokens = 240) { piece ->
                    builder.append(piece)
                    _streamingReply.value = builder.toString()
                }
                res.onSuccess { reply ->
                    val finalText = reply.ifBlank { builder.toString().trim() }.ifBlank { "Okay." }
                    chatHistoryStore.append("assistant", finalText, source = "local")
                    if (speakResponse) {
                        localVoiceSession.ttsEngine.speakSegment(finalText, flushQueue = true)
                    }
                }.onFailure { err ->
                    showTransientError(err.message ?: "local generation failed")
                }
            } finally {
                _streamingReply.value = ""
                _isGeneratingText.value = false
                if (!liveSessionActive && !localSessionActive) {
                    resetIdleOrbState()
                }
            }
        }
    }

    fun loadLocalModelNow() {
        scope.launch(Dispatchers.IO) {
            if (!ensureLocalModelLoaded()) {
                showTransientError(localLlmEngine.lastError.value ?: "model not installed")
            }
        }
    }

    fun unloadLocalModelNow() {
        scope.launch(Dispatchers.IO) {
            localLlmEngine.unload()
        }
    }

    fun importLocalModel(uri: Uri) {
        scope.launch(Dispatchers.IO) {
            localLlmEngine.unload()
            val ok = modelManager.importLocalModel(uri)
            if (ok) {
                ensureLocalModelLoaded()
            } else {
                showTransientError("invalid gguf model file")
            }
        }
    }

    fun deleteLocalModel() {
        scope.launch(Dispatchers.IO) {
            localLlmEngine.unload()
            modelManager.deleteInstalledModels()
        }
    }

    fun clearConversationHistory() {
        chatHistoryStore.clearHistory()
        scope.launch(Dispatchers.IO) {
            if (localLlmEngine.isLoaded()) {
                val sys = PromptBuilder.buildLocalPrompt(
                    userName = preferences.getUserName(),
                    language = preferences.getLanguage()
                )
                localLlmEngine.resetConversation(sys)
            }
        }
    }

    private suspend fun ensureLocalModelLoaded(): Boolean {
        if (localLlmEngine.isLoaded()) return true
        val file = modelManager.getModelFile() ?: return false
        val sys = PromptBuilder.buildLocalPrompt(
            userName = preferences.getUserName(),
            language = preferences.getLanguage()
        )
        return localLlmEngine.loadModel(
            modelFile = file,
            systemPrompt = sys,
            contextSize = preferences.getLocalContextSize(),
            threadCount = preferences.getLocalThreadCount()
        )
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        preferences.setWakeWordEnabled(enabled)
        ensureWakeWordState()
    }

    fun previewVoice(voiceName: String) {
        preferences.setVoice(voiceName)
        val key = apiKeyStore.getKey()
        if (key.isNotEmpty() && networkMonitor.refresh()) {
            voicePreviewPlayer.preview(key, voiceName) { err ->
                showTransientError(err)
            }
        } else {
            localVoiceSession.ttsEngine.speakSegment("Hi, I am Cailin, ready offline.", flushQueue = true)
        }
    }

    fun saveApiKey(raw: String) {
        apiKeyStore.saveKey(raw)
        engineManager.clearCloudFallback()
        refreshStatusText()
    }

    fun clearApiKey() {
        apiKeyStore.clearKey()
        refreshStatusText()
    }

    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        val critical = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (critical && !localSessionActive && !_isGeneratingText.value) {
            scope.launch(Dispatchers.IO) {
                localLlmEngine.unload()
            }
        }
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

    private fun refreshSnapshot() = engineManager.update(
        requestedMode = preferences.getEngineMode(),
        localAiEnabled = preferences.isLocalAiEnabled(),
        isOnline = networkMonitor.refresh(),
        hasApiKey = apiKeyStore.hasKey.value,
        modelInstalled = modelManager.isModelInstalled(),
        modelLoadState = localLlmEngine.loadState.value,
        voiceReady = hasMicPermission() && localVoiceSession.ttsEngine.diagnostics.value.ready,
        voiceInfo = if (hasMicPermission()) "Ready" else "Mic Needed"
    )

    private fun resetIdleOrbState() {
        val status = engineManager.status.value
        _orbState.value = if (status.offlineModeActive) OrbState.OFFLINE else OrbState.STANDBY
        refreshStatusText()
    }

    private fun refreshStatusText() {
        if (transientErrorActive) return
        val status = engineManager.status.value
        _statusText.value = when {
            _orbState.value == OrbState.OFFLINE && !modelManager.isModelInstalled() ->
                "offline · install model in settings"
            _orbState.value == OrbState.OFFLINE ->
                "offline · tap orb or say hey cailin"
            else -> _orbState.value.label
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
