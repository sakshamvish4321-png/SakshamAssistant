package com.cailin.assistant.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.cailin.assistant.agent.AutonomousAgentEngine
import com.cailin.assistant.agent.WorkflowAndSchedulerStore
import com.cailin.assistant.ai.ChatTurnInput
import com.cailin.assistant.ai.LlmReply
import com.cailin.assistant.ai.MediaAttachmentPayload
import com.cailin.assistant.ai.MultiLlmRouter
import com.cailin.assistant.audio.ChimePlayer
import com.cailin.assistant.audio.VoicePreviewPlayer
import com.cailin.assistant.data.ApiKeyStore
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.ChatHistoryStore
import com.cailin.assistant.data.CommandActionType
import com.cailin.assistant.data.CustomCommand
import com.cailin.assistant.data.DataBackupManager
import com.cailin.assistant.data.DeletionScope
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.EncryptedVault
import com.cailin.assistant.data.LlmProviderStore
import com.cailin.assistant.data.MemoryStore
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.SecurityStore
import com.cailin.assistant.data.VoiceEnginePolicy
import com.cailin.assistant.data.VoicePrintStore
import com.cailin.assistant.data.WakeWordStore
import com.cailin.assistant.wake.WakeEngineStatus
import com.cailin.assistant.dev.DeveloperIntelligence
import com.cailin.assistant.engine.NetworkMonitor
import com.cailin.assistant.live.LiveVoiceSession
import com.cailin.assistant.llm.LocalLlmEngine
import com.cailin.assistant.llm.ModelManager
import com.cailin.assistant.multimodal.MultimodalProcessor
import com.cailin.assistant.system.ReminderStore
import com.cailin.assistant.tools.DeviceUnlockHelper
import com.cailin.assistant.tools.PromptBuilder
import com.cailin.assistant.tools.ToolDispatcher
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.voice.EmotionAnalyzer
import com.cailin.assistant.voice.LocalVoiceSession
import com.cailin.assistant.wake.VoiceMatchResult
import com.cailin.assistant.wake.VoiceMatcher
import com.cailin.assistant.wake.WakeWordEngine
import com.cailin.assistant.web.WebIntelligenceClient
import com.google.gson.JsonObject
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
    val encryptedVault = EncryptedVault(appContext)
    val securityStore = SecurityStore(encryptedVault)
    val memoryStore = MemoryStore(encryptedVault)
    val personalizationStore = PersonalizationStore(encryptedVault, preferences)
    val wakeWordStore = WakeWordStore(encryptedVault)
    val llmProviderStore = LlmProviderStore(encryptedVault)
    val chatHistoryStore = ChatHistoryStore(encryptedVault, securityStore, memoryStore)
    val reminderStore = ReminderStore(appContext, encryptedVault)
    val workflowStore = WorkflowAndSchedulerStore(appContext, encryptedVault)
    val networkMonitor = NetworkMonitor(appContext)
    val localLlmEngine = LocalLlmEngine(appContext)
    val modelManager = ModelManager(appContext, scope)
    val multiLlmRouter = MultiLlmRouter(
        apiKeyStore = apiKeyStore,
        providerStore = llmProviderStore,
        networkMonitor = networkMonitor,
        localLlmEngine = localLlmEngine,
        modelManager = modelManager
    )
    val multimodalProcessor = MultimodalProcessor(appContext)
    val webClient = WebIntelligenceClient(multiLlmRouter)
    val devIntelligence = DeveloperIntelligence(multiLlmRouter, llmProviderStore)

    val voicePrintStore = VoicePrintStore(appContext)
    val dataBackupManager = DataBackupManager(
        context = appContext,
        preferences = preferences,
        personalizationStore = personalizationStore,
        memoryStore = memoryStore,
        securityStore = securityStore,
        voicePrintStore = voicePrintStore,
        apiKeyStore = apiKeyStore
    )
    val voiceMatcher = VoiceMatcher(voicePrintStore)
    val unlockHelper = DeviceUnlockHelper(appContext, voicePrintStore)

    private lateinit var liveSession: LiveVoiceSession
    private lateinit var localVoiceSession: LocalVoiceSession
    lateinit var agentEngine: AutonomousAgentEngine
        private set

    val toolDispatcher = ToolDispatcher(
        context = appContext,
        preferences = preferences,
        securityStore = securityStore,
        memoryStore = memoryStore,
        personalizationStore = personalizationStore,
        chatHistoryStore = chatHistoryStore,
        reminderStore = reminderStore,
        workflowStore = workflowStore,
        agentEngineProvider = { agentEngine },
        webClient = webClient,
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

    private val _wakePulseTrigger = MutableStateFlow(0L)
    val wakePulseTrigger: StateFlow<Long> = _wakePulseTrigger.asStateFlow()

    private var errorJob: Job? = null
    private var transientErrorActive = false
    private var liveSessionActive = false
    private var localSessionActive = false

    private val wakeWordEngine = WakeWordEngine(
        context = appContext,
        wakePhrasesProvider = {
            (wakeWordStore.getActivePhrases() + personalizationStore.current().customWakePhrases)
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
        },
        sensitivityProvider = { wakeWordStore.current().sensitivity },
        listeningModeProvider = { wakeWordStore.current().listeningMode }
    ) { phrase, capturedPcm ->
        scope.launch {
            handleWakeDetected(phrase, capturedPcm)
        }
    }

    val wakeStatus: StateFlow<WakeEngineStatus>
        get() = wakeWordEngine.status

    init {
        agentEngine = AutonomousAgentEngine(scope, multiLlmRouter, toolDispatcher)
        liveSession = LiveVoiceSession(
            context = appContext,
            scope = scope,
            preferences = preferences,
            personalizationStore = personalizationStore,
            memoryStore = memoryStore,
            securityStore = securityStore,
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
        localVoiceSession = LocalVoiceSession(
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
            onTranscriptUpdate = {},
            onTransientError = { message ->
                showTransientError(message)
            },
            onEnded = {
                synchronized(micTransitionLock) {
                    localSessionActive = false
                }
                _orbState.value = OrbState.STANDBY
                refreshStatusText()
                ensureWakeWordState()
            }
        )
        localVoiceSession.ttsEngine.setBaseVoiceSettings(
            preferences.getVoiceSpeed(),
            preferences.getVoicePitch()
        )
        refreshStatusText()
    }

    private fun handleWakeDetected(phrase: String, capturedPcm: ByteArray) {
        DiagnosticLogger.log("Wake", "Triggered by '$phrase'")
        _wakePulseTrigger.value = System.currentTimeMillis()
        if (wakeWordStore.current().playActivationSound) {
            ChimePlayer.playConnectChime()
        }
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

    fun startWakeWordTest(
        phrases: List<String>,
        onHeard: (String) -> Unit,
        onMatch: (String) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        synchronized(micTransitionLock) {
            if (liveSessionActive || localSessionActive) {
                onError("stop active voice session first")
                return false
            }
            return wakeWordEngine.startLiveTest(phrases, onHeard, onMatch, onError)
        }
    }

    fun stopWakeWordTest() {
        synchronized(micTransitionLock) {
            wakeWordEngine.stop()
        }
        ensureWakeWordState()
    }

    fun updateVoiceSpeedAndPitch(speed: Float? = null, pitch: Float? = null) {
        if (speed != null) preferences.setVoiceSpeed(speed)
        if (pitch != null) preferences.setVoicePitch(pitch)
        localVoiceSession.ttsEngine.setBaseVoiceSettings(
            preferences.getVoiceSpeed(),
            preferences.getVoicePitch()
        )
    }

    fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun ensureWakeWordState() {
        scope.launch {
            synchronized(micTransitionLock) {
                if (liveSessionActive || localSessionActive || !preferences.isWakeWordEnabled() || !hasMicPermission()) {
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

    fun startLiveSession(initialPrompt: String? = null) {
        if (!hasMicPermission()) {
            showTransientError("allow microphone permission")
            return
        }
        val policy = llmProviderStore.current().voiceEnginePolicy
        val online = networkMonitor.isCurrentlyOnline()
        val key = apiKeyStore.getKey()

        val shouldUseOffline = when (policy) {
            VoiceEnginePolicy.OFFLINE_LOCAL -> true
            VoiceEnginePolicy.ONLINE_LIVE -> false
            VoiceEnginePolicy.AUTO_SWITCH -> !online || (key.isEmpty() && modelManager.isModelInstalled())
        }

        if (shouldUseOffline) {
            if (!modelManager.isModelInstalled()) {
                showTransientError(if (online) "add api key or local model" else "offline: install local model in workspace")
                return
            }
            voicePreviewPlayer.stop()
            synchronized(micTransitionLock) {
                if (liveSessionActive || localSessionActive) return
                wakeWordEngine.stop()
                localSessionActive = true
            }
            localVoiceSession.start()
            return
        }

        if (key.isEmpty()) {
            _orbState.value = OrbState.STANDBY
            refreshStatusText()
            return
        }

        voicePreviewPlayer.stop()
        synchronized(micTransitionLock) {
            if (liveSessionActive || localSessionActive) return
            // Release wake word mic synchronously BEFORE live session opens AudioRecord.
            wakeWordEngine.stop()
            liveSessionActive = true
        }
        liveSession.start(key, initialPrompt)
    }

    suspend fun sendWorkspaceMessage(
        userText: String,
        attachments: List<MediaAttachmentPayload> = emptyList(),
        extractedContext: String = "",
        forceReasoning: Boolean = false
    ): LlmReply {
        val clean = userText.trim()
        val combinedPrompt = if (extractedContext.isNotBlank()) {
            "$clean\n\n[Attached Context / OCR]\n$extractedContext"
        } else {
            clean
        }
        chatHistoryStore.append("user", clean.ifEmpty { "Analyze attached files" }, source = "workspace")

        val isPrivate = securityStore.current().privateMode
        val semanticHits = if (isPrivate || clean.isEmpty()) {
            emptyList()
        } else {
            chatHistoryStore.semanticSearch(clean, 4)
        }
        val emotion = EmotionAnalyzer.analyze(clean)
        val profile = chatHistoryStore.profile.value
        val summary = chatHistoryStore.conversationSummary.value
        val sysPrompt = buildString {
            append(
                PromptBuilder.build(
                    userName = preferences.getUserName(),
                    language = preferences.getLanguage(),
                    personalization = personalizationStore.current(),
                    memories = if (isPrivate) emptyList() else memoryStore.getAll(),
                    customCommands = personalizationStore.commands.value,
                    privateMode = isPrivate
                )
            )
            append("\n\nWORKSPACE CHAT MODE: You may use clean structured text, code blocks, and concise explanations when helpful.")
            if (emotion != com.cailin.assistant.voice.DetectedEmotion.NEUTRAL) {
                append("\nDetected user tone: ${emotion.label}. Adapt warmly.")
            }
            if (!isPrivate && (profile.bio.isNotBlank() || profile.city.isNotBlank())) {
                append("\nUser profile: city=${profile.city}, bio=${profile.bio}, interests=${profile.interests}")
            }
            if (!isPrivate && summary.isNotBlank()) {
                append("\nConversation summary: $summary")
            }
            if (semanticHits.isNotEmpty()) {
                append("\nRelevant semantic context:\n")
                semanticHits.forEach { (txt, _) -> append("- $txt\n") }
            }
        }

        val history = chatHistoryStore.messages.value
            .dropLast(1)
            .takeLast(10)
            .map { ChatTurnInput(it.role, it.text) }

        val reply = multiLlmRouter.generate(
            prompt = combinedPrompt,
            systemPrompt = sysPrompt,
            history = history,
            attachments = attachments,
            forceReasoning = forceReasoning
        )
        if (reply.ok) {
            chatHistoryStore.append("assistant", reply.text, source = reply.providerUsed.label)
        }
        return reply
    }

    fun executeCustomCommand(cmd: CustomCommand) {
        if (!cmd.enabled) return
        if (cmd.actionType == CommandActionType.PROMPT) {
            startLiveSession(initialPrompt = cmd.payload)
            return
        }
        scope.launch {
            val result = toolDispatcher.dispatch(
                name = "run_custom_command",
                args = JsonObject().apply { addProperty("trigger", cmd.trigger) },
                onVoiceSwitchRequested = {}
            )
            val ok = result.get("ok")?.asBoolean == true
            val msg = if (ok) {
                result.get("message")?.asString ?: "done: ${cmd.trigger}"
            } else {
                result.get("hint")?.asString ?: "command failed"
            }
            showTransientError(msg)
        }
    }

    fun restartWakeWordEngine() {
        scope.launch {
            synchronized(micTransitionLock) {
                wakeWordEngine.stop()
                if (!liveSessionActive && !localSessionActive && preferences.isWakeWordEnabled() && hasMicPermission()) {
                    wakeWordEngine.start()
                }
            }
        }
    }

    fun deleteLocalData(scopeToDelete: DeletionScope) {
        if (scopeToDelete == DeletionScope.ALL) {
            stopActiveSessionAndTasks()
        }
        dataBackupManager.deleteData(scopeToDelete)
        if (scopeToDelete == DeletionScope.PERSONALIZATION || scopeToDelete == DeletionScope.ALL) {
            restartWakeWordEngine()
        }
        refreshStatusText()
    }

    fun stopActiveSessionAndTasks() {
        toolDispatcher.cancelAll()
        voicePreviewPlayer.stop()
        liveSession.requestStop()
        localVoiceSession.stop()
        synchronized(micTransitionLock) {
            liveSessionActive = false
            localSessionActive = false
        }
        _orbState.value = OrbState.STANDBY
        _taskActive.value = false
        refreshStatusText()
        ensureWakeWordState()
    }

    fun toggleSessionOnOrbTap() {
        if (liveSessionActive || localSessionActive) {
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
