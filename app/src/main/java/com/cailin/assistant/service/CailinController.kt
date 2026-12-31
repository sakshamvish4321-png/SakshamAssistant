package com.cailin.assistant.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.cailin.assistant.agent.AutonomousAgentEngine
import com.cailin.assistant.agent.WorkflowAndSchedulerStore
import com.cailin.assistant.ai.ChatTurnInput
import com.cailin.assistant.ai.GeminiCatalogResult
import com.cailin.assistant.ai.GeminiModelCatalog
import com.cailin.assistant.ai.LlmReply
import com.cailin.assistant.ai.MediaAttachmentPayload
import com.cailin.assistant.ai.MultiLlmRouter
import com.cailin.assistant.assistant.AssistantTaskRequest
import com.cailin.assistant.assistant.CalculatorEngine
import com.cailin.assistant.assistant.CalendarHelper
import com.cailin.assistant.assistant.CallNotesStore
import com.cailin.assistant.assistant.DuringCallTaskEngine
import com.cailin.assistant.assistant.DuringCallTaskType
import com.cailin.assistant.assistant.MessageDraftStore
import com.cailin.assistant.assistant.TaskRunOutcome
import com.cailin.assistant.audio.ChimePlayer
import com.cailin.assistant.audio.VoicePreviewPlayer
import com.cailin.assistant.call.CallPhase
import com.cailin.assistant.call.CallStateManager
import com.cailin.assistant.call.CallVoiceActionType
import com.cailin.assistant.call.CallVoiceCommandParser
import com.cailin.assistant.call.ContactsHelper
import com.cailin.assistant.call.DuringCallVoicePolicy
import com.cailin.assistant.call.FloatingDuringCallOverlayService
import com.cailin.assistant.callscreening.AiCallScreeningClient
import com.cailin.assistant.callscreening.AiCallScreeningStore
import com.cailin.assistant.callscreening.CallScreeningRules
import com.cailin.assistant.callscreening.EqualAiCallSession
import com.cailin.assistant.callscreening.RootCallHelper
import com.cailin.assistant.data.ApiKeyStore
import com.cailin.assistant.data.BackupImportOutcome
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.ChatHistoryStore
import com.cailin.assistant.data.CommandActionType
import com.cailin.assistant.data.CrashReporter
import com.cailin.assistant.data.CustomCommand
import com.cailin.assistant.data.DataBackupManager
import com.cailin.assistant.data.DataMigrationManager
import com.cailin.assistant.data.DeletionScope
import com.cailin.assistant.data.DiagnosticLogger
import com.cailin.assistant.data.EncryptedVault
import com.cailin.assistant.data.LlmProviderStore
import com.cailin.assistant.data.MemoryStore
import com.cailin.assistant.data.MigrationOutcome
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.SecurityStore
import com.cailin.assistant.data.VoicePrintStore
import com.cailin.assistant.data.WakeWordStore
import com.cailin.assistant.update.OtaUpdateCoordinator
import com.cailin.assistant.wake.WakeEngineStatus
import com.cailin.assistant.dev.DeveloperIntelligence
import com.cailin.assistant.engine.NetworkMonitor
import com.cailin.assistant.live.GeminiLiveClient
import com.cailin.assistant.live.LiveVoiceSession
import com.cailin.assistant.multimodal.MultimodalProcessor
import com.cailin.assistant.system.ReminderStore
import com.cailin.assistant.tools.DeviceUnlockHelper
import com.cailin.assistant.tools.PromptBuilder
import com.cailin.assistant.tools.ToolDispatcher
import com.cailin.assistant.ui.orb.OrbState
import com.cailin.assistant.voice.EmotionAnalyzer
import com.cailin.assistant.voice.OfflineSpeechRecognizer
import com.cailin.assistant.voice.OfflineTtsEngine
import com.cailin.assistant.wake.VoiceMatchResult
import com.cailin.assistant.wake.VoiceMatcher
import com.cailin.assistant.wake.VoskModelLoader
import com.cailin.assistant.wake.WakeWordEngine
import com.cailin.assistant.web.WebIntelligenceClient
import com.google.gson.JsonObject
import kotlin.math.abs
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
    val callNotesStore = CallNotesStore(encryptedVault)
    val messageDraftStore = MessageDraftStore(encryptedVault)
    val callStateManager = CallStateManager.get(appContext)
    val aiCallScreeningStore = AiCallScreeningStore(appContext, encryptedVault)
    val aiCallScreeningClient = AiCallScreeningClient(appContext, scope, aiCallScreeningStore)
    val accessibilityStateManager = AccessibilityStateManager.get(appContext)
    val otaUpdateCoordinator = OtaUpdateCoordinator(
        context = appContext,
        scope = scope,
        vault = encryptedVault,
        fallbackGithubTokenProvider = { llmProviderStore.getGitHubToken() }
    )
    @Volatile
    var migrationOutcome: MigrationOutcome = MigrationOutcome(
        previousSchemaVersion = 0,
        currentSchemaVersion = DataMigrationManager.CURRENT_SCHEMA_VERSION,
        upgradedAppFromCode = 0L,
        upgradedAppToCode = 0L,
        migratedSuccessfully = true,
        note = "Checking schema..."
    )
        private set
    val networkMonitor = NetworkMonitor(appContext)
    val multiLlmRouter = MultiLlmRouter(
        apiKeyStore = apiKeyStore,
        providerStore = llmProviderStore,
        networkMonitor = networkMonitor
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
        apiKeyStore = apiKeyStore,
        llmProviderStore = llmProviderStore
    )
    val voiceMatcher = VoiceMatcher(voicePrintStore)
    val unlockHelper = DeviceUnlockHelper(appContext, voicePrintStore)

    private lateinit var liveSession: LiveVoiceSession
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
        },
        callStateManager = callStateManager,
        callNotesStore = callNotesStore,
        messageDraftStore = messageDraftStore,
        aiCallScreeningStore = aiCallScreeningStore,
        aiCallScreeningClient = aiCallScreeningClient,
        llmProviderStore = llmProviderStore
    )

    val duringCallTaskEngine: DuringCallTaskEngine = DuringCallTaskEngine(scope) { req, onProgress ->
        executeDuringCallTask(req, onProgress)
    }
    private val voicePreviewPlayer = VoicePreviewPlayer(appContext, scope)

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _statusText = MutableStateFlow("standby")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _liveCaption = MutableStateFlow("")
    val liveCaption: StateFlow<String> = _liveCaption.asStateFlow()

    private val _taskActive = MutableStateFlow(false)
    val taskActive: StateFlow<Boolean> = _taskActive.asStateFlow()

    private val _wakePulseTrigger = MutableStateFlow(0L)
    val wakePulseTrigger: StateFlow<Long> = _wakePulseTrigger.asStateFlow()

    private var errorJob: Job? = null
    private var equalAiTimerJob: Job? = null
    private var equalAiArmedCallId: String = ""
    private var transientErrorActive = false
    @Volatile
    private var liveSessionActive = false
    @Volatile
    var isUiInForeground = false
    private val liveSessionTransitionPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val wakeTransitionInProgress = java.util.concurrent.atomic.AtomicBoolean(false)
    private val offlineFallbackActive = java.util.concurrent.atomic.AtomicBoolean(false)

    private var offlineStt: OfflineSpeechRecognizer? = null
    private var offlineTts: OfflineTtsEngine? = null

    private val equalAiCallSession = EqualAiCallSession(
        context = appContext,
        scope = scope,
        clientBridge = aiCallScreeningClient,
        onRequestHangup = {
            val res = callStateManager.endActiveCall()
            if (!res.ok && aiCallScreeningStore.currentSettings().useRootForCallControl) {
                RootCallHelper.endCallViaRoot()
            }
        }
    )

    private val wakeWordEngine = WakeWordEngine(
        context = appContext,
        wakePhrasesProvider = {
            (wakeWordStore.getActivePhrases() + personalizationStore.current().customWakePhrases)
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
        },
        sensitivityProvider = { wakeWordStore.current().sensitivity },
        listeningModeProvider = { wakeWordStore.current().listeningMode },
        onUnexpectedStop = {
            scope.launch {
                delay(750L)
                ensureWakeWordState()
            }
        }
    ) { phrase, capturedPcm, trailingCommand ->
        if (wakeTransitionInProgress.compareAndSet(false, true)) {
            scope.launch(Dispatchers.IO) {
                handleWakeDetected(phrase, capturedPcm, trailingCommand)
            }
        }
    }

    val wakeStatus: StateFlow<WakeEngineStatus>
        get() = wakeWordEngine.status

    init {
        CrashReporter.install(appContext)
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
                if (level == 0f && _audioLevel.value != 0f || abs(level - _audioLevel.value) >= 0.018f) {
                    _audioLevel.value = level
                }
            },
            onTransientError = { message ->
                showTransientError(message)
            },
            onTaskActiveChanged = { running ->
                _taskActive.value = running
                accessibilityStateManager.setAiProcessingActive(running)
            },
            onEnded = {
                synchronized(micTransitionLock) {
                    liveSessionActive = false
                }
                liveSessionTransitionPending.set(false)
                accessibilityStateManager.setAiProcessingActive(false)
                _liveCaption.value = ""
                _orbState.value = OrbState.STANDBY
                refreshStatusText()
                if (wakeWordStore.current().autoRestartAfterWake) {
                    scope.launch(Dispatchers.IO) {
                        delay(140L)
                        ensureWakeWordState()
                    }
                }
            },
            liveModelProvider = { llmProviderStore.current().effectiveGeminiLiveModel() },
            voicePolicyProvider = { llmProviderStore.current().voiceEnginePolicy },
            onLiveTranscript = { speaker, text ->
                val clean = text.trim()
                if (clean.isNotEmpty()) {
                    val prefix = if (speaker == "user") "you: " else "cailin: "
                    _liveCaption.value = "$prefix${clean.take(140)}"
                    if (!securityStore.current().privateMode) {
                        chatHistoryStore.append(speaker, clean, source = "voice")
                    }
                }
            },
            onPreSetupFailure = { reason, failedPrompt ->
                scope.launch(Dispatchers.IO) {
                    delay(120L)
                    if (!liveSessionActive && !offlineFallbackActive.get()) {
                        DiagnosticLogger.log("Live", "Pre-setup fallback ($reason)")
                        val reply = if (!failedPrompt.isNullOrBlank()) {
                            executeOfflineOrLocalUtterance(failedPrompt)
                        } else if (reason.contains("401") || reason.contains("403")) {
                            "Your Gemini API key looks invalid or unauthorized. Please check it in Settings."
                        } else {
                            "I could not reach Gemini Live right now. You can try again or check your API key and network."
                        }
                        if (offlineFallbackActive.compareAndSet(false, true)) {
                            _liveCaption.value = "cailin: $reply"
                            getOrCreateOfflineTts().speakSegment(reply, flushQueue = true)
                        }
                    }
                }
            }
        )
        callStateManager.addCallStateListener { snap ->
            val ongoing = snap.phase.isOngoingOrRinging()
            accessibilityStateManager.setDuringCallModeActive(ongoing)
            ChimePlayer.suppressedForCall = ongoing
            if (ongoing) {
                voicePreviewPlayer.stop()
                if (snap.phase == CallPhase.INCOMING) {
                    maybeStartEqualAiRingTimer(snap)
                } else if (snap.phase == CallPhase.ACTIVE) {
                    // User answered manually before timer expired, OR Equal AI answered it.
                    if (equalAiTimerJob?.isActive == true) {
                        cancelEqualAiRingTimer()
                    }
                    if (liveSessionActive) {
                        liveSession.requestStop()
                    }
                }
                ensureWakeWordState()
            } else if (snap.phase == CallPhase.IDLE || snap.phase == CallPhase.DISCONNECTED) {
                cancelEqualAiRingTimer()
                if (equalAiCallSession.isActive()) {
                    equalAiCallSession.stop()
                }
                FloatingDuringCallOverlayService.stop(appContext)
                ensureWakeWordState()
            }
        }
        // Pre-warm offline Vosk model, non-destructive migration, and throttled OTA check off the UI thread.
        VoskModelLoader.preloadAsync(appContext, scope)
        scope.launch(Dispatchers.IO) {
            migrationOutcome = DataMigrationManager.runMigrationsIfNeeded(
                context = appContext,
                preferences = preferences,
                memoryStore = memoryStore,
                wakeWordStore = wakeWordStore,
                callNotesStore = callNotesStore,
                updateStore = otaUpdateCoordinator.store
            )
            otaUpdateCoordinator.checkOnLaunchIfDue()
        }
        refreshStatusText()
    }

    private fun handleWakeDetected(phrase: String, capturedPcm: ByteArray, trailingCommand: String = "") {
        var handoffStarted = false
        try {
            DiagnosticLogger.log("Wake", "Triggered by '$phrase' (trailing='${trailingCommand.take(40)}')")
            _wakePulseTrigger.value = System.currentTimeMillis()
            val shouldPlayChime = wakeWordStore.current().playActivationSound
            if (shouldPlayChime) {
                ChimePlayer.playConnectChime()
            }

            val locked = unlockHelper.isDeviceLocked() || !unlockHelper.isScreenInteractive()
            val mustVerifyVoice = (locked && voicePrintStore.isVoiceMatchEnabled()) ||
                voicePrintStore.isWakeGuardEnabled()

            if (mustVerifyVoice) {
                val match = unlockHelper.verifyWakeUtterance(capturedPcm)
                val pct = (match.score * 100f).toInt().coerceIn(0, 100)
                DiagnosticLogger.log("VoiceMatch", "score=$pct% matched=${match.matched} speech=${match.speechDetected}")
                if (!match.matched) {
                    showTransientError(if (match.speechDetected) "voice mismatch ($pct%)" else "voice not clear")
                    wakeTransitionInProgress.set(false)
                    if (wakeWordStore.current().autoRestartAfterWake) {
                        ensureWakeWordState()
                    }
                    return
                }
            } else if (voicePrintStore.hasVoicePrint.value && capturedPcm.isNotEmpty()) {
                unlockHelper.verifyWakeUtterance(capturedPcm)
            }

            if (locked) {
                if (preferences.isWakeScreenOnHeyCailin() || voicePrintStore.isVoiceMatchEnabled()) {
                    scope.launch(Dispatchers.IO) {
                        unlockHelper.wakeForHandsFreeAssist(
                            dismissSwipeLock = preferences.isAutoDismissSwipeLock(),
                            openLockscreenAssist = preferences.isLockscreenQuickAssist()
                        )
                    }
                }
            } else if (!isUiInForeground) {
                // Gemini-style floating assistant sheet over whichever app the user is viewing.
                FloatingWakeOverlayService.showIfPermitted(appContext)
            }

            val trailingPrompt = trailingCommand.trim().takeIf { cmd ->
                cmd.split(' ').count { it.isNotBlank() } >= 2
            }

            val hasKey = apiKeyStore.getKey().isNotBlank()
            val online = networkMonitor.refresh()
            if (hasKey && online) {
                handoffStarted = true
                startLiveSession(initialPrompt = trailingPrompt, playChime = false, fromWakeWord = true)
            } else {
                handoffStarted = true
                runOfflineWakeFallback(trailingPrompt, fromWakeWord = true)
            }
        } finally {
            wakeTransitionInProgress.set(false)
            if (!handoffStarted && wakeWordStore.current().autoRestartAfterWake) {
                ensureWakeWordState()
            }
        }
    }

    private fun getOrCreateOfflineTts(): OfflineTtsEngine {
        offlineTts?.let { return it }
        return OfflineTtsEngine(
            context = appContext,
            scope = scope,
            onAudioLevel = { lvl -> _audioLevel.value = lvl },
            onSpeakingChanged = { speaking ->
                _orbState.value = if (speaking) OrbState.SPEAKING else OrbState.STANDBY
                refreshStatusText()
            },
            onAllDone = {
                offlineFallbackActive.set(false)
                _orbState.value = OrbState.STANDBY
                refreshStatusText()
                if (wakeWordStore.current().autoRestartAfterWake) {
                    scope.launch(Dispatchers.IO) {
                        delay(140L)
                        ensureWakeWordState()
                    }
                }
            }
        ).also {
            it.setBaseVoiceSettings(preferences.getVoiceSpeed(), preferences.getVoicePitch())
            offlineTts = it
        }
    }

    private fun runOfflineWakeFallback(trailingCommand: String?, fromWakeWord: Boolean = false) {
        if (!offlineFallbackActive.compareAndSet(false, true)) return
        if (!trailingCommand.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                var ttsDispatched = false
                try {
                    _orbState.value = OrbState.THINKING
                    _liveCaption.value = "you: $trailingCommand"
                    val reply = executeOfflineOrLocalUtterance(trailingCommand)
                    _liveCaption.value = "cailin: $reply"
                    getOrCreateOfflineTts().speakSegment(reply, flushQueue = true)
                    ttsDispatched = true
                } catch (err: Throwable) {
                    showTransientError(err.message ?: "offline command failed")
                } finally {
                    if (!ttsDispatched) {
                        offlineFallbackActive.set(false)
                        _orbState.value = OrbState.STANDBY
                        refreshStatusText()
                        if (wakeWordStore.current().autoRestartAfterWake) {
                            ensureWakeWordState()
                        }
                    }
                }
            }
            return
        }

        scope.launch(Dispatchers.IO) {
            synchronized(micTransitionLock) {
                wakeWordEngine.stop()
            }
            _orbState.value = OrbState.LISTENING
            _statusText.value = if (apiKeyStore.getKey().isBlank()) "offline mode (add api key)" else "offline listening"
            val stt = OfflineSpeechRecognizer(
                context = appContext,
                onTranscript = { text ->
                    offlineStt?.stopListening()
                    offlineStt = null
                    _liveCaption.value = "you: $text"
                    scope.launch(Dispatchers.IO) {
                        var ttsDispatched = false
                        try {
                            _orbState.value = OrbState.THINKING
                            val reply = executeOfflineOrLocalUtterance(text)
                            _liveCaption.value = "cailin: $reply"
                            getOrCreateOfflineTts().speakSegment(reply, flushQueue = true)
                            ttsDispatched = true
                        } catch (err: Throwable) {
                            showTransientError(err.message ?: "offline command failed")
                        } finally {
                            if (!ttsDispatched) {
                                offlineFallbackActive.set(false)
                                _orbState.value = OrbState.STANDBY
                                refreshStatusText()
                                if (wakeWordStore.current().autoRestartAfterWake) {
                                    ensureWakeWordState()
                                }
                            }
                        }
                    }
                },
                onPartialTranscript = { partial ->
                    _liveCaption.value = "you: $partial"
                },
                onAudioLevel = { lvl -> _audioLevel.value = lvl },
                onTimeoutOrSilence = {
                    offlineStt = null
                    if (fromWakeWord) {
                        val ack = if (apiKeyStore.getKey().isBlank()) {
                            "Yes, I heard Hey Cailin. Please add your Gemini API key in Settings for full AI responses."
                        } else {
                            "Yes, I'm listening offline. Ask me to call, toggle flashlight, read screen, or open an app."
                        }
                        _liveCaption.value = "cailin: $ack"
                        getOrCreateOfflineTts().speakSegment(ack, flushQueue = true)
                    } else {
                        offlineFallbackActive.set(false)
                        _orbState.value = OrbState.STANDBY
                        _liveCaption.value = ""
                        refreshStatusText()
                        if (wakeWordStore.current().autoRestartAfterWake) {
                            ensureWakeWordState()
                        }
                    }
                },
                onError = { err ->
                    offlineStt = null
                    offlineFallbackActive.set(false)
                    _orbState.value = OrbState.STANDBY
                    showTransientError(err)
                    if (wakeWordStore.current().autoRestartAfterWake) {
                        ensureWakeWordState()
                    }
                }
            )
            offlineStt = stt
            stt.startListening(preferences.getLanguage())
        }
    }

    private suspend fun executeOfflineOrLocalUtterance(utterance: String): String {
        val lower = utterance.trim().lowercase()
        val parsed = CallVoiceCommandParser.parse(utterance)
        if (parsed != null) {
            return executeVoiceCallCommand(utterance, userConfirmed = true)
        }
        if (lower in setOf("hi", "hello", "hey", "hey cailin", "namaste", "hii")) {
            val name = preferences.getUserName().trim()
            return if (name.isNotEmpty()) "Hi $name, I'm listening!" else "Yes, I'm listening!"
        }
        if (lower.contains("who are you") || lower.contains("your name") || lower.contains("kaun ho")) {
            return "I am Cailin, your Android voice assistant."
        }
        if (lower.contains("how are you") || lower.contains("kaise ho")) {
            return "I'm doing great and ready to help!"
        }
        if (lower.contains("time") || lower.contains("samay") || lower.contains("kitne baje")) {
            val now = java.time.LocalTime.now()
            val fmt = java.time.format.DateTimeFormatter.ofPattern("hh:mm a", java.util.Locale.ENGLISH)
            return "It is ${now.format(fmt)}."
        }
        if (lower.contains("date") || lower.contains("today") || lower.contains("aaj")) {
            val today = java.time.LocalDate.now()
            val fmt = java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", java.util.Locale.ENGLISH)
            return "Today is ${today.format(fmt)}."
        }
        if (lower.contains("battery") || lower.contains("status")) {
            val res = toolDispatcher.dispatch("get_device_status", JsonObject(), {})
            val pct = res.get("battery_percent")?.asInt ?: -1
            if (pct >= 0) {
                val charging = res.get("charging")?.asBoolean == true
                return if (charging) "Battery is $pct percent and charging." else "Battery is $pct percent."
            }
        }
        if (lower.contains("flashlight on") || lower.contains("torch on")) {
            val res = toolDispatcher.dispatch("set_flashlight", JsonObject().apply { addProperty("on", true) }, {})
            return res.get("message")?.asString ?: "Flashlight on"
        }
        if (lower.contains("flashlight off") || lower.contains("torch off")) {
            val res = toolDispatcher.dispatch("set_flashlight", JsonObject().apply { addProperty("on", false) }, {})
            return res.get("message")?.asString ?: "Flashlight off"
        }
        if (lower.startsWith("open ")) {
            val app = utterance.trim().substring(5).trim()
            val res = toolDispatcher.dispatch("open_app", JsonObject().apply { addProperty("app_name", app) }, {})
            return res.get("message")?.asString ?: res.get("hint")?.asString ?: "Done"
        }
        return if (apiKeyStore.getKey().isBlank()) {
            "Please add your Gemini API key in Settings for full AI answers."
        } else {
            "You are offline right now. Try screen reading, calls, torch, time, or opening an app."
        }
    }

    fun triggerLiveScreenReadFromOverlay() {
        if (liveSessionActive && liveSession.isActive()) {
            liveSession.sendUserPrompt("Call read_screen right now and read or summarize what is on my screen briefly.")
            return
        }
        scope.launch(Dispatchers.IO) {
            _orbState.value = OrbState.THINKING
            refreshStatusText()
            val res = toolDispatcher.dispatch(
                "read_screen",
                JsonObject().apply { addProperty("mode", "summary") },
                {}
            )
            val ok = res.get("ok")?.asBoolean == true
            val summary = if (ok) {
                val app = res.get("app")?.asString.orEmpty()
                val content = res.get("content")?.asString.orEmpty().take(360)
                if (app.isNotBlank()) "$app: $content" else content
            } else {
                res.get("hint")?.asString ?: "Turn on Accessibility to read screen."
            }
            _liveCaption.value = "cailin: $summary"
            getOrCreateOfflineTts().speakSegment(summary, flushQueue = true)
        }
    }

    fun startWakeWordTest(
        phrases: List<String>,
        onHeard: (String) -> Unit,
        onMatch: (String) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        synchronized(micTransitionLock) {
            if (liveSessionActive) {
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
        offlineTts?.setBaseVoiceSettings(preferences.getVoiceSpeed(), preferences.getVoicePitch())
    }

    fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    fun ensureWakeWordState() {
        scope.launch(Dispatchers.IO) {
            if (isUiInForeground &&
                preferences.isWakeWordEnabled() &&
                hasMicPermission() &&
                !CailinForegroundService.isRunning()
            ) {
                CailinForegroundService.start(appContext)
            }
            // Unpack/load Vosk model off micTransitionLock so tap-to-talk never blocks during first-run copy.
            if (!VoskModelLoader.isLoaded() && preferences.isWakeWordEnabled() && hasMicPermission()) {
                VoskModelLoader.load(appContext)
            }
            synchronized(micTransitionLock) {
                val ctrl = accessibilityStateManager.controlState.value
                val pauseForCall = callStateManager.isCallActiveOrRinging() &&
                    ctrl.duringCallVoicePolicy == DuringCallVoicePolicy.PAUSE_ALL_VOICE
                if (liveSessionActive ||
                    liveSessionTransitionPending.get() ||
                    wakeTransitionInProgress.get() ||
                    offlineFallbackActive.get() ||
                    equalAiCallSession.isActive() ||
                    !preferences.isWakeWordEnabled() ||
                    !hasMicPermission() ||
                    ctrl.voiceListeningPaused ||
                    pauseForCall
                ) {
                    if (!liveSessionActive &&
                        !liveSessionTransitionPending.get() &&
                        !wakeTransitionInProgress.get() &&
                        !offlineFallbackActive.get() &&
                        !equalAiCallSession.isActive()
                    ) {
                        wakeWordEngine.stop()
                    }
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

    fun startLiveSession(
        initialPrompt: String? = null,
        playChime: Boolean = true,
        fromWakeWord: Boolean = false
    ) {
        if (!hasMicPermission()) {
            showTransientError("allow microphone permission")
            ensureWakeWordState()
            return
        }
        val key = apiKeyStore.getKey()
        if (key.isEmpty()) {
            _orbState.value = OrbState.STANDBY
            refreshStatusText()
            ensureWakeWordState()
            return
        }

        if (liveSessionActive || !liveSessionTransitionPending.compareAndSet(false, true)) {
            return
        }
        _orbState.value = OrbState.THINKING
        refreshStatusText()
        scope.launch(Dispatchers.IO) {
            try {
                voicePreviewPlayer.stop()
                synchronized(micTransitionLock) {
                    if (liveSessionActive) {
                        liveSessionTransitionPending.set(false)
                        return@launch
                    }
                    // Release wake word mic synchronously off the UI thread BEFORE live session opens AudioRecord.
                    wakeWordEngine.stop()
                    liveSessionActive = true
                }
                liveSessionTransitionPending.set(false)
                liveSession.start(key, initialPrompt, playChime = playChime, fromWakeWord = fromWakeWord)
            } finally {
                liveSessionTransitionPending.set(false)
            }
        }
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
                if (!liveSessionActive && preferences.isWakeWordEnabled() && hasMicPermission()) {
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
        stopAiProcessing()
    }

    /**
     * Separate Control 1: Stops AI processing, live voice, agent, and during-call task queue.
     * NEVER disables the Android Accessibility Service.
     */
    fun stopAiProcessing() {
        toolDispatcher.cancelAll()
        agentEngine.cancel()
        duringCallTaskEngine.cancelAllActive()
        voicePreviewPlayer.stop()
        accessibilityStateManager.markAiProcessingStopped()
        _orbState.value = OrbState.STANDBY
        _taskActive.value = false
        refreshStatusText()
        scope.launch(Dispatchers.IO) {
            wakeTransitionInProgress.set(false)
            offlineStt?.stopListening()
            offlineStt = null
            offlineTts?.interrupt()
            offlineFallbackActive.set(false)
            liveSession.requestStop()
            synchronized(micTransitionLock) {
                liveSessionActive = false
            }
            ensureWakeWordState()
        }
    }

    /**
     * Separate Control 2: Pause / Resume Voice Listening without disabling Accessibility.
     */
    fun pauseVoiceListening(paused: Boolean = true) {
        accessibilityStateManager.setVoiceListeningPaused(paused)
        if (paused) {
            scope.launch(Dispatchers.IO) {
                synchronized(micTransitionLock) { wakeWordEngine.stop() }
                if (liveSessionActive) liveSession.requestStop()
            }
        } else {
            ensureWakeWordState()
        }
    }

    /**
     * Separate Control 3: Software pause for UI Automation without turning off Android Accessibility.
     */
    fun pauseAutomation(paused: Boolean = true) {
        accessibilityStateManager.setAutomationPaused(paused)
        if (paused) toolDispatcher.cancelAll()
    }

    /**
     * Separate Control 4: Resume Assistant voice listening and UI automation.
     */
    fun resumeAssistant() {
        accessibilityStateManager.resumeAssistant()
        ensureWakeWordState()
    }

    fun executeVoiceCallCommand(utterance: String, userConfirmed: Boolean = false): String {
        val parsed = CallVoiceCommandParser.parse(utterance) ?: return "Command not recognized."
        if (parsed.requiresConfirmation && !userConfirmed && securityStore.current().confirmCalls) {
            return "Confirmation required: ${parsed.confirmationPrompt}"
        }
        return when (parsed.action) {
            CallVoiceActionType.ANSWER_CALL -> callStateManager.answerIncomingCall().message
            CallVoiceActionType.REJECT_CALL -> callStateManager.rejectIncomingCall().message
            CallVoiceActionType.END_CALL -> callStateManager.endActiveCall().message
            CallVoiceActionType.SPEAKER_ON -> callStateManager.setSpeakerphone(true).message
            CallVoiceActionType.SPEAKER_OFF -> callStateManager.setSpeakerphone(false).message
            CallVoiceActionType.MUTE_MIC -> callStateManager.setMicrophoneMuted(true).message
            CallVoiceActionType.UNMUTE_MIC -> callStateManager.setMicrophoneMuted(false).message
            CallVoiceActionType.HOLD_CALL -> callStateManager.holdCall().message
            CallVoiceActionType.RESUME_CALL -> callStateManager.resumeCall().message
            CallVoiceActionType.OPEN_CONTACTS -> {
                if (ContactsHelper.openContactsApp(appContext)) "Opened contacts" else "Could not open contacts"
            }
            CallVoiceActionType.CALL_CONTACT -> {
                val matches = ContactsHelper.searchContacts(appContext, parsed.targetQuery, 5)
                when {
                    matches.isEmpty() -> "No contact found matching '${parsed.targetQuery}'"
                    matches.size > 1 -> "Multiple contacts match '${parsed.targetQuery}': ${matches.take(3).joinToString { it.displayName }}"
                    else -> callStateManager.placeOutgoingCall(matches.first().phoneNumber, matches.first().displayName).message
                }
            }
            CallVoiceActionType.CREATE_REMINDER -> {
                val title = parsed.targetQuery.ifBlank { "Follow up after call" }
                val item = reminderStore.addReminder(title, 15L)
                if (item != null) "Reminder saved: ${item.title}" else "Could not save reminder"
            }
            CallVoiceActionType.CREATE_NOTE -> {
                val caller = callStateManager.callSnapshot.value.let {
                    if (it.phase.isOngoingOrRinging()) it.bestCallerTitle() else ""
                }
                val note = callNotesStore.addNote(parsed.targetQuery, callerContext = caller)
                if (note != null) "Note saved: ${note.title}" else "Provide note text"
            }
            CallVoiceActionType.CHECK_CALENDAR -> {
                val events = CalendarHelper.getUpcomingEvents(appContext, 48, 4)
                if (events.isEmpty()) "No upcoming events found or calendar permission missing."
                else events.joinToString("; ") { "${it.formattedWindow()} ${it.title}" }
            }
            CallVoiceActionType.CALCULATE -> {
                val calc = CalculatorEngine.evaluate(parsed.targetQuery)
                if (calc.ok) "= ${calc.formatted}" else calc.error
            }
            CallVoiceActionType.WAKE_SCREEN -> {
                unlockHelper.wakeScreen(openLockscreenAssist = preferences.isLockscreenQuickAssist()).message
            }
            CallVoiceActionType.UNLOCK_DEVICE -> {
                unlockHelper.attemptUnlock(
                    livePcmSample = if (::liveSession.isInitialized) liveSession.getRecentMicPcm() else null,
                    allowPromptFallback = true
                ).message
            }
            CallVoiceActionType.LOCK_SCREEN -> {
                if (unlockHelper.lockScreenNow()) "Screen locked" else "Enable Accessibility to lock screen"
            }
            CallVoiceActionType.TAKE_SCREENSHOT -> {
                var resultMsg = "Capturing screenshot"
                scope.launch {
                    val res = toolDispatcher.dispatch("take_screenshot", JsonObject(), {})
                    resultMsg = res.get("message")?.asString ?: res.get("hint")?.asString ?: resultMsg
                    showTransientError(resultMsg)
                }
                resultMsg
            }
            CallVoiceActionType.OPEN_CAMERA -> {
                val mode = parsed.targetQuery.ifBlank { "photo" }
                scope.launch {
                    toolDispatcher.dispatch(
                        "open_camera",
                        JsonObject().apply { addProperty("mode", mode) },
                        {}
                    )
                }
                "Opening $mode camera"
            }
            CallVoiceActionType.READ_SCREEN -> {
                val res = kotlinx.coroutines.runBlocking {
                    toolDispatcher.dispatch(
                        "read_screen",
                        JsonObject().apply { addProperty("mode", "summary") },
                        {}
                    )
                }
                if (res.get("ok")?.asBoolean == true) {
                    val app = res.get("app")?.asString.orEmpty()
                    val content = res.get("content")?.asString.orEmpty().take(420)
                    if (app.isNotBlank()) "$app: $content" else content
                } else {
                    res.get("hint")?.asString ?: "Enable Accessibility to read screen."
                }
            }
        }
    }

    private fun maybeStartEqualAiRingTimer(snap: com.cailin.assistant.call.ActiveCallSnapshot) {
        val cfg = aiCallScreeningStore.currentSettings()
        val callerNumber = snap.phoneNumber.trim()
        val resolvedName = snap.displayName.ifBlank {
            if (callerNumber.isNotBlank()) ContactsHelper.lookupCallerName(appContext, callerNumber) else ""
        }
        val isKnownContact = resolvedName.isNotBlank()
        val isOnline = networkMonitor.isOnline.value
        val takeoverAllowed = aiCallScreeningStore.isTemporaryTakeoverAllowed(callerNumber)

        if (!CallScreeningRules.shouldAutoAnswerAfterDelay(
                settings = cfg,
                callerNumber = callerNumber,
                isKnownContact = isKnownContact,
                isOnline = isOnline,
                isTemporaryTakeoverAllowed = takeoverAllowed
            )
        ) {
            return
        }

        val callToken = snap.callId.ifBlank { "ring_${snap.startedAtMs}" }
        if (equalAiArmedCallId == callToken && equalAiTimerJob?.isActive == true) return
        equalAiTimerJob?.cancel()
        equalAiArmedCallId = callToken

        val label = resolvedName.ifBlank { callerNumber.ifBlank { "Unknown Caller" } }
        val delaySec = cfg.autoAnswerDelaySec.coerceIn(5, 30)
        DiagnosticLogger.log("CailinCallAssist", "Ring countdown started: ${delaySec}s for $label (saved=$isKnownContact)")

        equalAiTimerJob = scope.launch {
            for (secLeft in delaySec downTo 1) {
                val curPhase = callStateManager.callSnapshot.value.phase
                if (curPhase != CallPhase.INCOMING) {
                    aiCallScreeningClient.updateCountdownStatus("", 0)
                    return@launch
                }
                aiCallScreeningClient.updateCountdownStatus(label, secLeft)
                delay(1_000L)
            }

            if (callStateManager.callSnapshot.value.phase != CallPhase.INCOMING) {
                aiCallScreeningClient.updateCountdownStatus("", 0)
                return@launch
            }
            aiCallScreeningClient.updateCountdownStatus("", 0)

            val key = apiKeyStore.getKey()
            if (key.isBlank()) {
                DiagnosticLogger.log("CailinCallAssist", "Skipped auto-answer: Gemini API key missing")
                return@launch
            }

            // Release wake word / live mic BEFORE auto-answering the call.
            synchronized(micTransitionLock) {
                wakeWordEngine.stop()
            }
            if (liveSessionActive) {
                liveSession.requestStop()
            }

            val ans = callStateManager.answerIncomingCall()
            val answered = if (ans.ok) {
                true
            } else if (cfg.useRootForCallControl) {
                RootCallHelper.answerCallViaRoot()
            } else {
                false
            }
            if (!answered) {
                DiagnosticLogger.log("CailinCallAssist", "Auto-answer failed: ${ans.message}")
                ensureWakeWordState()
                return@launch
            }

            // Wait briefly for telecom audio route to enter active call state before opening mic/speaker.
            delay(500L)
            callStateManager.setSpeakerphone(true)
            val started = equalAiCallSession.start(
                apiKey = key,
                voiceName = preferences.getVoice(),
                ownerName = preferences.getUserName(),
                callerNumber = callerNumber,
                callerName = resolvedName,
                isKnownContact = isKnownContact,
                settings = cfg,
                modelId = llmProviderStore.current().effectiveGeminiLiveModel()
            )
            if (!started) {
                ensureWakeWordState()
            }
        }
    }

    private fun cancelEqualAiRingTimer() {
        equalAiTimerJob?.cancel()
        equalAiTimerJob = null
        equalAiArmedCallId = ""
        aiCallScreeningClient.updateCountdownStatus("", 0)
    }

    fun requestScreeningTakeover() {
        if (equalAiCallSession.isActive()) {
            equalAiCallSession.stop(reasonOverride = "Call taken over by owner.", takenOver = true)
            callStateManager.setSpeakerphone(false)
            ensureWakeWordState()
            return
        }
        aiCallScreeningClient.requestTakeover()
    }

    fun sendScreeningQuickReply(reply: String) {
        if (equalAiCallSession.isActive()) {
            aiCallScreeningClient.appendOnDeviceTranscript("user", reply)
            equalAiCallSession.sendQuickReply(reply)
            return
        }
        aiCallScreeningClient.sendQuickReply(reply)
    }

    fun endAiScreeningCall() {
        if (equalAiCallSession.isActive()) {
            equalAiCallSession.stop(reasonOverride = "Screening ended by user.")
            val res = callStateManager.endActiveCall()
            if (!res.ok && aiCallScreeningStore.currentSettings().useRootForCallControl) {
                RootCallHelper.endCallViaRoot()
            }
            ensureWakeWordState()
            return
        }
        aiCallScreeningClient.endScreeningCall()
    }

    fun runSilentDuringCallCommand(commandText: String): String {
        val clean = commandText.trim()
        if (clean.isEmpty()) return ""
        val parsed = CallVoiceCommandParser.parse(clean)
        if (parsed != null) {
            return when (parsed.action) {
                CallVoiceActionType.CREATE_NOTE -> {
                    duringCallTaskEngine.enqueue(
                        AssistantTaskRequest(
                            type = DuringCallTaskType.CREATE_NOTE,
                            title = "Save note",
                            payload = parsed.targetQuery.ifBlank { clean },
                            requiresApproval = false
                        )
                    )
                    "Queued note task"
                }
                CallVoiceActionType.CREATE_REMINDER -> {
                    duringCallTaskEngine.enqueue(
                        AssistantTaskRequest(
                            type = DuringCallTaskType.CREATE_REMINDER,
                            title = "Save reminder",
                            payload = parsed.targetQuery.ifBlank { clean },
                            secondaryPayload = "15",
                            requiresApproval = false
                        )
                    )
                    "Queued reminder task"
                }
                CallVoiceActionType.CHECK_CALENDAR -> {
                    duringCallTaskEngine.enqueue(
                        AssistantTaskRequest(
                            type = DuringCallTaskType.CHECK_CALENDAR,
                            title = "Check upcoming calendar",
                            payload = "48",
                            requiresApproval = false
                        )
                    )
                    "Checking calendar silently"
                }
                CallVoiceActionType.CALCULATE -> {
                    val res = CalculatorEngine.evaluate(parsed.targetQuery)
                    if (res.ok) "Result: ${res.formatted}" else res.error
                }
                else -> executeVoiceCallCommand(clean, userConfirmed = false)
            }
        }
        val calc = CalculatorEngine.evaluate(clean)
        if (calc.ok && clean.any { it in listOf('+', '-', '*', '/', '%') }) {
            return "Result: ${calc.formatted}"
        }
        // Fallback: save as a note or queue open-app if asked
        if (clean.lowercase().startsWith("open ")) {
            val app = clean.substring(5).trim()
            duringCallTaskEngine.enqueue(
                AssistantTaskRequest(
                    type = DuringCallTaskType.OPEN_APP,
                    title = "Open $app",
                    payload = app,
                    requiresApproval = true
                )
            )
            return "Approval needed in Tasks tab to open $app"
        }
        duringCallTaskEngine.enqueue(
            AssistantTaskRequest(
                type = DuringCallTaskType.CREATE_NOTE,
                title = "Dictated call note",
                payload = clean,
                requiresApproval = false
            )
        )
        return "Saved to during-call notes"
    }

    private suspend fun executeDuringCallTask(
        req: AssistantTaskRequest,
        onProgress: (Int) -> Unit
    ): TaskRunOutcome {
        onProgress(35)
        return when (req.type) {
            DuringCallTaskType.CREATE_NOTE -> {
                val caller = callStateManager.callSnapshot.value.let {
                    if (it.phase.isOngoingOrRinging()) it.bestCallerTitle() else ""
                }
                val note = callNotesStore.addNote(req.payload, callerContext = caller)
                onProgress(95)
                if (note != null) TaskRunOutcome(true, "Saved note '${note.title}'")
                else TaskRunOutcome(false, "Note text was empty")
            }
            DuringCallTaskType.CREATE_REMINDER -> {
                val mins = req.secondaryPayload.toLongOrNull()?.coerceAtLeast(1L) ?: 15L
                val rem = reminderStore.addReminder(req.payload, mins)
                onProgress(95)
                if (rem != null) TaskRunOutcome(true, "Reminder set for $mins min")
                else TaskRunOutcome(false, "Invalid reminder title")
            }
            DuringCallTaskType.SEARCH_CONTACTS -> {
                val hits = ContactsHelper.searchContacts(appContext, req.payload, 6)
                onProgress(95)
                if (hits.isEmpty()) TaskRunOutcome(false, "No contacts matched '${req.payload}'")
                else TaskRunOutcome(true, hits.joinToString { "${it.displayName}: ${it.phoneNumber}" })
            }
            DuringCallTaskType.CHECK_CALENDAR -> {
                val hours = req.payload.toIntOrNull() ?: 48
                val events = CalendarHelper.getUpcomingEvents(appContext, hours, 5)
                onProgress(95)
                if (!CalendarHelper.hasCalendarPermission(appContext)) {
                    TaskRunOutcome(false, "Calendar permission not granted")
                } else if (events.isEmpty()) {
                    TaskRunOutcome(true, "No events in next ${hours}h")
                } else {
                    TaskRunOutcome(true, events.joinToString(" | ") { "${it.formattedWindow()} ${it.title}" })
                }
            }
            DuringCallTaskType.CALCULATE -> {
                val calc = CalculatorEngine.evaluate(req.payload)
                onProgress(95)
                if (calc.ok) TaskRunOutcome(true, "= ${calc.formatted}")
                else TaskRunOutcome(false, calc.error)
            }
            DuringCallTaskType.OPEN_APP -> {
                val res = toolDispatcher.dispatch(
                    "open_app",
                    JsonObject().apply { addProperty("app_name", req.payload) },
                    onVoiceSwitchRequested = {}
                )
                onProgress(95)
                val ok = res.get("ok")?.asBoolean == true
                val msg = res.get("message")?.asString ?: res.get("hint")?.asString ?: "Done"
                TaskRunOutcome(ok, msg)
            }
            DuringCallTaskType.PREPARE_MESSAGE_DRAFT -> {
                val draft = messageDraftStore.createDraft(req.payload, req.payload, req.secondaryPayload)
                onProgress(95)
                if (draft != null) TaskRunOutcome(true, "Draft saved for ${draft.recipientName} (not sent)")
                else TaskRunOutcome(false, "Could not create draft")
            }
            DuringCallTaskType.UI_AUTOMATION -> {
                if (!accessibilityStateManager.canAutomate()) {
                    TaskRunOutcome(false, "Automation unavailable or paused")
                } else {
                    onProgress(95)
                    TaskRunOutcome(true, "UI step ready: ${req.payload}")
                }
            }
        }
    }

    fun toggleSessionOnOrbTap() {
        if (liveSessionActive || liveSessionTransitionPending.get() || offlineFallbackActive.get()) {
            stopActiveSessionAndTasks()
        } else if (apiKeyStore.getKey().isNotBlank() && networkMonitor.refresh()) {
            startLiveSession()
        } else {
            runOfflineWakeFallback(null)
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
        voicePreviewPlayer.preview(
            apiKey = key,
            voiceName = voiceName,
            modelId = llmProviderStore.current().effectiveGeminiLiveModel()
        ) { err ->
            showTransientError(err)
        }
    }

    suspend fun fetchAvailableGeminiModels(): GeminiCatalogResult =
        GeminiModelCatalog.fetchModels(apiKeyStore.getKey())

    suspend fun testGeminiLiveModel(apiKey: String, modelId: String): Pair<Boolean, String> =
        GeminiLiveClient.testConnectionDetailed(apiKey, modelId)

    fun importBackupFromUri(uri: Uri, passphrase: String?): BackupImportOutcome {
        val outcome = dataBackupManager.importFromUri(uri, passphrase)
        if (outcome.ok) {
            restartWakeWordEngine()
            refreshStatusText()
        }
        return outcome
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
        scope.launch(Dispatchers.IO) {
            synchronized(micTransitionLock) {
                wakeWordEngine.stop()
            }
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
