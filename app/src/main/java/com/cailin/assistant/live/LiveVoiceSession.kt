package com.cailin.assistant.live

import android.content.Context
import com.cailin.assistant.audio.AudioSessionRouter
import com.cailin.assistant.audio.ChimePlayer
import com.cailin.assistant.audio.MicRecorder
import com.cailin.assistant.audio.PcmPlayer
import com.cailin.assistant.call.CallStateManager
import com.cailin.assistant.data.CailinConstants
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.data.MemoryStore
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.SecurityStore
import com.cailin.assistant.data.VoiceEnginePolicy
import com.cailin.assistant.tools.PromptBuilder
import com.cailin.assistant.tools.ToolDispatcher
import com.cailin.assistant.ui.orb.OrbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Coordinates one live voice conversation:
 * audio routing, mic streaming, PCM playback, tool calls, inactivity timeout,
 * quiet reconnects, and mid-conversation voice switching.
 */
class LiveVoiceSession(
    context: Context,
    private val scope: CoroutineScope,
    private val preferences: CailinPreferences,
    private val personalizationStore: PersonalizationStore,
    private val memoryStore: MemoryStore,
    private val securityStore: SecurityStore,
    private val toolDispatcher: ToolDispatcher,
    private val onState: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onTransientError: (String) -> Unit,
    private val onTaskActiveChanged: (Boolean) -> Unit,
    private val onEnded: () -> Unit,
    private val liveModelProvider: () -> String = { CailinConstants.DEFAULT_GEMINI_LIVE_MODEL },
    private val voicePolicyProvider: () -> VoiceEnginePolicy = { VoiceEnginePolicy.ONLINE_LIVE },
    private val onLiveTranscript: (speaker: String, text: String) -> Unit = { _, _ -> },
    private val onPreSetupFailure: ((reason: String, initialPrompt: String?) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val router = AudioSessionRouter(appContext)
    private val active = AtomicBoolean(false)
    private val setupReady = AtomicBoolean(false)
    private val closingForSwitch = AtomicBoolean(false)
    private val reconnectAttempts = AtomicInteger(0)
    private val lastActivityMs = AtomicLong(0L)
    private val pendingVoiceSwitch = AtomicReference<String?>(null)
    private val pendingInitialPrompt = AtomicReference<String?>(null)
    private val preSetupLock = Any()
    private val preSetupQueue = ArrayDeque<ByteArray>(80)

    private val micRingLock = Any()
    private val micRing = ByteArray(LIVE_RING_BYTES)
    private var micRingPos = 0
    private var micRingFilled = 0

    private var apiKey: String = ""
    private var activeModelId: String = CailinConstants.DEFAULT_GEMINI_LIVE_MODEL
    private val triedModels = LinkedHashSet<String>()
    private val userSpeechSeen = AtomicBoolean(false)
    private val modelResponseStarted = AtomicBoolean(false)
    private var wakeTriggeredSession: Boolean = false
    private var lastFailureReason: String = ""
    private var client: GeminiLiveClient? = null
    private var micRecorder: MicRecorder? = null
    private var pcmPlayer: PcmPlayer? = null
    private var watchdogJob: Job? = null
    private var wakeAckJob: Job? = null
    private var toolJob: Job? = null

    fun start(
        key: String,
        initialPrompt: String? = null,
        playChime: Boolean = true,
        fromWakeWord: Boolean = false
    ) {
        if (active.getAndSet(true)) return
        apiKey = key.trim()
        if (apiKey.isEmpty()) {
            onTransientError("add your api key in settings")
            active.set(false)
            onEnded()
            return
        }

        reconnectAttempts.set(0)
        triedModels.clear()
        userSpeechSeen.set(false)
        modelResponseStarted.set(false)
        wakeTriggeredSession = fromWakeWord
        lastFailureReason = ""
        activeModelId = CailinConstants.normalizeGeminiLiveModel(liveModelProvider())
        triedModels.add(activeModelId.lowercase())
        pendingVoiceSwitch.set(null)
        pendingInitialPrompt.set(initialPrompt?.trim()?.takeIf { it.isNotEmpty() })
        resetMicRing()
        synchronized(preSetupLock) { preSetupQueue.clear() }
        toolDispatcher.resetSession()
        securityStore.recordSessionStart()
        lastActivityMs.set(System.currentTimeMillis())

        onState(OrbState.THINKING)
        // Start WebSocket handshake in parallel with audio setup for minimum first-byte latency.
        openSocket(preferences.getVoice())
        val callOngoing = CallStateManager.get(appContext).isCallActiveOrRinging()
        if (!callOngoing) {
            router.acquire()
            if (playChime) {
                ChimePlayer.playConnectChime()
            }
        }

        val player = PcmPlayer(
            onAudioLevel = { lvl -> onAudioLevel(lvl) },
            onSpeakingChanged = { speaking ->
                if (!active.get()) return@PcmPlayer
                lastActivityMs.set(System.currentTimeMillis())
                onState(if (speaking) OrbState.SPEAKING else OrbState.LISTENING)
            }
        )
        pcmPlayer = player
        if (!callOngoing) {
            player.start()
        }

        val recorder = MicRecorder(
            onChunk = { chunk ->
                appendMicRing(chunk)
                if (!active.get()) return@MicRecorder
                val energy = estimateActiveAudio(chunk)
                if (energy) {
                    lastActivityMs.set(System.currentTimeMillis())
                    if (setupReady.get()) {
                        userSpeechSeen.set(true)
                    }
                }
                if (!setupReady.get()) {
                    synchronized(preSetupLock) {
                        if (preSetupQueue.size >= 75) preSetupQueue.removeFirst()
                        preSetupQueue.addLast(chunk)
                    }
                    return@MicRecorder
                }
                client?.sendJson(LiveProtocol.buildAudioChunk(chunk))
            },
            onAudioLevel = { lvl ->
                if (active.get() && pcmPlayer?.isSpeaking() != true) {
                    onAudioLevel(lvl)
                }
            },
            onError = { err ->
                if (active.get()) {
                    onTransientError(err)
                    stopInternal(notifyEnded = true)
                }
            }
        )
        micRecorder = recorder
        if (!recorder.start()) {
            stopInternal(notifyEnded = true)
            return
        }

        startWatchdog()
    }

    fun getRecentMicPcm(): ByteArray {
        synchronized(micRingLock) {
            if (micRingFilled == 0) return ByteArray(0)
            val out = ByteArray(micRingFilled)
            val start = (micRingPos - micRingFilled + micRing.size) % micRing.size
            val first = minOf(micRingFilled, micRing.size - start)
            System.arraycopy(micRing, start, out, 0, first)
            if (first < micRingFilled) {
                System.arraycopy(micRing, 0, out, first, micRingFilled - first)
            }
            return out
        }
    }

    private fun resetMicRing() {
        synchronized(micRingLock) {
            micRingPos = 0
            micRingFilled = 0
        }
    }

    private fun appendMicRing(src: ByteArray) {
        synchronized(micRingLock) {
            var offset = 0
            var remaining = src.size
            while (remaining > 0) {
                val space = micRing.size - micRingPos
                val chunk = minOf(remaining, space)
                System.arraycopy(src, offset, micRing, micRingPos, chunk)
                micRingPos = (micRingPos + chunk) % micRing.size
                micRingFilled = minOf(micRing.size, micRingFilled + chunk)
                offset += chunk
                remaining -= chunk
            }
        }
    }

    private fun openSocket(voiceName: String) {
        setupReady.set(false)
        closingForSwitch.set(false)
        val isPrivate = securityStore.current().privateMode
        val systemInstruction = PromptBuilder.build(
            userName = preferences.getUserName(),
            language = preferences.getLanguage(),
            personalization = personalizationStore.current(),
            memories = if (isPrivate) emptyList() else memoryStore.getAll(),
            customCommands = personalizationStore.commands.value,
            privateMode = isPrivate
        )
        val selectedModel = activeModelId
        val silenceMs = if (voicePolicyProvider() == VoiceEnginePolicy.FAST_LIVE) 150 else 220
        val setupPayload = LiveProtocol.buildSetupPayload(
            voiceName = voiceName,
            systemInstruction = systemInstruction,
            includeTools = true,
            includeOutputTranscription = true,
            modelId = selectedModel,
            silenceDurationMs = silenceMs
        )
        val liveClient = GeminiLiveClient { event ->
            handleEvent(event)
        }
        client = liveClient
        liveClient.connect(apiKey, setupPayload)
    }

    private fun handleEvent(event: LiveEvent) {
        if (!active.get()) return
        when (event) {
            is LiveEvent.SetupComplete -> {
                setupReady.set(true)
                reconnectAttempts.set(0)
                lastActivityMs.set(System.currentTimeMillis())
                onState(OrbState.LISTENING)
                val buffered = synchronized(preSetupLock) {
                    val copy = preSetupQueue.toList()
                    preSetupQueue.clear()
                    copy
                }
                for (pcm in buffered) {
                    client?.sendJson(LiveProtocol.buildAudioChunk(pcm))
                }
                val initial = pendingInitialPrompt.getAndSet(null)
                if (initial != null) {
                    userSpeechSeen.set(true)
                    client?.sendJson(LiveProtocol.buildUserTextTurn(initial))
                } else if (wakeTriggeredSession) {
                    wakeAckJob?.cancel()
                    wakeAckJob = scope.launch(Dispatchers.IO) {
                        delay(750L)
                        if (active.get() && setupReady.get() && !userSpeechSeen.get() && !modelResponseStarted.get()) {
                            client?.sendJson(
                                LiveProtocol.buildUserTextTurn(
                                    "The user just woke you up by saying 'Hey Cailin' and is waiting. Respond right now in 2 to 4 short warm words (such as 'Yes, listening?' or 'Haan boliye?') and wait for their request."
                                )
                            )
                        }
                    }
                }
            }

            is LiveEvent.AudioChunk -> {
                modelResponseStarted.set(true)
                lastActivityMs.set(System.currentTimeMillis())
                if (!CallStateManager.get(appContext).isCallActiveOrRinging()) {
                    pcmPlayer?.enqueue(event.pcmBytes)
                }
            }

            is LiveEvent.InputTranscript -> {
                userSpeechSeen.set(true)
                lastActivityMs.set(System.currentTimeMillis())
                onLiveTranscript("user", event.text)
            }

            is LiveEvent.OutputTranscript -> {
                modelResponseStarted.set(true)
                lastActivityMs.set(System.currentTimeMillis())
                onLiveTranscript("assistant", event.text)
            }

            is LiveEvent.Interrupted -> {
                lastActivityMs.set(System.currentTimeMillis())
                pcmPlayer?.interrupt()
                onState(OrbState.LISTENING)
                maybeExecutePendingVoiceSwitch()
            }

            is LiveEvent.TurnComplete -> {
                lastActivityMs.set(System.currentTimeMillis())
                if (pendingVoiceSwitch.get() != null) {
                    scope.launch(Dispatchers.IO) {
                        val deadline = System.currentTimeMillis() + 4_000L
                        while (active.get() && pcmPlayer?.isSpeaking() == true && System.currentTimeMillis() < deadline) {
                            delay(80)
                        }
                        maybeExecutePendingVoiceSwitch()
                    }
                }
            }

            is LiveEvent.ToolCall -> {
                modelResponseStarted.set(true)
                lastActivityMs.set(System.currentTimeMillis())
                onState(OrbState.THINKING)
                onTaskActiveChanged(true)
                toolJob = scope.launch(Dispatchers.IO) {
                    val responses = mutableListOf<Pair<FunctionCallPayload, com.google.gson.JsonObject>>()
                    for (call in event.calls) {
                        val result = toolDispatcher.dispatch(
                            name = call.name,
                            args = call.args,
                            onVoiceSwitchRequested = { newVoice ->
                                pendingVoiceSwitch.set(newVoice)
                            }
                        )
                        responses.add(call to result)
                    }
                    if (active.get()) {
                        client?.sendJson(LiveProtocol.buildToolResponse(responses))
                        onTaskActiveChanged(false)
                        if (pcmPlayer?.isSpeaking() != true) {
                            onState(OrbState.LISTENING)
                        }
                    }
                }
            }

            is LiveEvent.GoAway -> {
                tryReconnect("reconnecting")
            }

            is LiveEvent.Closed -> {
                if (closingForSwitch.get()) return
                if (!setupReady.get() && (event.code == 1007 || event.code == 1008) && tryFallbackModel()) {
                    return
                }
                if (event.code == 1007 || event.code == 1008 || event.code == 1011 || event.code == 1002) {
                    lastFailureReason = "socket ${event.code}"
                    onTransientError(lastFailureReason)
                    stopInternal(notifyEnded = true)
                } else if (event.code != 1000) {
                    tryReconnect("socket ${event.code}")
                } else {
                    stopInternal(notifyEnded = true)
                }
            }

            is LiveEvent.Failure -> {
                if (closingForSwitch.get()) return
                val msg = event.message
                if (!setupReady.get() && (msg.contains("404") || msg.contains("400")) && tryFallbackModel()) {
                    return
                }
                if (msg.contains("401") || msg.contains("403") || msg.contains("400")) {
                    lastFailureReason = msg
                    onTransientError(msg)
                    stopInternal(notifyEnded = true)
                } else {
                    tryReconnect(msg)
                }
            }
        }
    }

    private fun maybeExecutePendingVoiceSwitch() {
        val nextVoice = pendingVoiceSwitch.getAndSet(null) ?: return
        if (!active.get()) return
        closingForSwitch.set(true)
        client?.close()
        onState(OrbState.THINKING)
        openSocket(nextVoice)
    }

    private fun tryFallbackModel(): Boolean {
        if (!active.get()) return false
        val fallback = CailinConstants.GEMINI_LIVE_MODEL_PRESETS.firstOrNull {
            it.lowercase() !in triedModels
        } ?: return false
        triedModels.add(fallback.lowercase())
        activeModelId = fallback
        closingForSwitch.set(true)
        client?.close()
        scope.launch(Dispatchers.IO) {
            if (active.get()) {
                openSocket(preferences.getVoice())
            }
        }
        return true
    }

    private fun tryReconnect(reason: String) {
        if (!active.get()) return
        val attempt = reconnectAttempts.incrementAndGet()
        if (attempt > CailinConstants.MAX_RECONNECT_RETRIES) {
            lastFailureReason = reason
            onTransientError(reason)
            stopInternal(notifyEnded = true)
            return
        }
        closingForSwitch.set(true)
        client?.close()
        scope.launch(Dispatchers.IO) {
            delay(350L * attempt)
            if (active.get()) {
                openSocket(preferences.getVoice())
            }
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch(Dispatchers.IO) {
            while (active.get()) {
                delay(500)
                if (pcmPlayer?.isSpeaking() == true) {
                    lastActivityMs.set(System.currentTimeMillis())
                    continue
                }
                val idleMs = System.currentTimeMillis() - lastActivityMs.get()
                if (idleMs >= CailinConstants.INACTIVITY_TIMEOUT_MS) {
                    stopInternal(notifyEnded = true)
                    break
                }
            }
        }
    }

    private fun estimateActiveAudio(bytes: ByteArray): Boolean {
        var i = 0
        var peaks = 0
        while (i + 1 < bytes.size) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()
            if (sample > 750 || sample < -750) {
                peaks++
                if (peaks > 8) return true
            }
            i += 4
        }
        return false
    }

    fun isActive(): Boolean = active.get()

    fun sendUserPrompt(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || !active.get()) return false
        if (setupReady.get()) {
            return client?.sendJson(LiveProtocol.buildUserTextTurn(clean)) ?: false
        }
        pendingInitialPrompt.set(clean)
        return true
    }

    fun requestStop() {
        toolDispatcher.cancelAll()
        stopInternal(notifyEnded = true)
    }

    private fun stopInternal(notifyEnded: Boolean) {
        if (!active.getAndSet(false)) return
        val failedBeforeSetup = !setupReady.get() && !modelResponseStarted.get() && lastFailureReason.isNotBlank()
        val failedPrompt = pendingInitialPrompt.getAndSet(null)
        setupReady.set(false)
        watchdogJob?.cancel()
        watchdogJob = null
        wakeAckJob?.cancel()
        wakeAckJob = null
        toolJob?.cancel()
        toolJob = null
        onTaskActiveChanged(false)
        client?.close()
        client = null
        micRecorder?.stop()
        micRecorder = null
        pcmPlayer?.stop()
        pcmPlayer = null
        router.release()
        if (securityStore.current().privateMode) {
            resetMicRing()
            toolDispatcher.clearHistory()
        }
        synchronized(preSetupLock) { preSetupQueue.clear() }
        onAudioLevel(0f)
        onState(OrbState.STANDBY)
        if (failedBeforeSetup && wakeTriggeredSession) {
            onPreSetupFailure?.invoke(lastFailureReason, failedPrompt)
        }
        if (notifyEnded) onEnded()
    }

    private companion object {
        const val LIVE_RING_BYTES = CailinConstants.MIC_SAMPLE_RATE * 2 * 5 / 2
    }
}
