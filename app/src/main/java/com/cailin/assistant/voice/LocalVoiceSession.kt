package com.cailin.assistant.voice

import android.content.Context
import com.cailin.assistant.audio.AudioSessionRouter
import com.cailin.assistant.audio.ChimePlayer
import com.cailin.assistant.data.ChatHistoryStore
import com.cailin.assistant.data.CailinPreferences
import com.cailin.assistant.llm.LocalLlmEngine
import com.cailin.assistant.llm.ModelManager
import com.cailin.assistant.tools.OfflineActionRouter
import com.cailin.assistant.tools.PromptBuilder
import com.cailin.assistant.tools.ToolDispatcher
import com.cailin.assistant.ui.orb.OrbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Full offline real-time voice conversation pipeline:
 * Mic (VAD / SpeechRecognizer / Vosk) -> Local LLM (llama.cpp) -> Sentence-streaming TTS -> Speaker,
 * with continuous hands-free turns and automatic barge-in interruption.
 */
class LocalVoiceSession(
    context: Context,
    private val scope: CoroutineScope,
    private val preferences: CailinPreferences,
    private val localLlmEngine: LocalLlmEngine,
    private val modelManager: ModelManager,
    private val chatHistoryStore: ChatHistoryStore,
    private val toolDispatcher: ToolDispatcher,
    private val onState: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onTranscriptUpdate: (String) -> Unit,
    private val onTransientError: (String) -> Unit,
    private val onEnded: () -> Unit
) {
    private val appContext = context.applicationContext
    private val router = AudioSessionRouter(appContext)
    private val active = AtomicBoolean(false)
    private val silenceCycles = AtomicInteger(0)

    private var generationJob: Job? = null
    private val bargeInMonitor = VoiceBargeInMonitor {
        if (active.get()) {
            handleUserBargeIn()
        }
    }

    val ttsEngine = OfflineTtsEngine(
        context = appContext,
        scope = scope,
        onAudioLevel = { lvl ->
            if (active.get()) onAudioLevel(lvl)
        },
        onSpeakingChanged = { speaking ->
            if (!active.get()) return@OfflineTtsEngine
            if (speaking) {
                onState(OrbState.SPEAKING)
                // Release STT mic before starting barge-in VAD monitor (single mic owner)
                speechRecognizer.stopListening()
                bargeInMonitor.start()
            } else {
                bargeInMonitor.stop()
            }
        },
        onAllDone = {
            if (!active.get()) return@OfflineTtsEngine
            bargeInMonitor.stop()
            if (preferences.isVoiceConversationMode()) {
                beginListeningTurn()
            } else {
                stopInternal(notifyEnded = true)
            }
        }
    )

    val speechRecognizer: OfflineSpeechRecognizer = OfflineSpeechRecognizer(
        context = appContext,
        onTranscript = { text ->
            if (!active.get()) return@OfflineSpeechRecognizer
            silenceCycles.set(0)
            onTranscriptUpdate(text)
            handleRecognizedText(text)
        },
        onPartialTranscript = { partial ->
            if (active.get()) onTranscriptUpdate(partial)
        },
        onAudioLevel = { lvl ->
            if (active.get() && !ttsEngine.isSpeaking()) {
                onAudioLevel(lvl)
            }
        },
        onTimeoutOrSilence = {
            if (!active.get()) return@OfflineSpeechRecognizer
            val count = silenceCycles.incrementAndGet()
            if (preferences.isVoiceConversationMode() && count < MAX_SILENCE_CYCLES) {
                beginListeningTurn()
            } else {
                stopInternal(notifyEnded = true)
            }
        },
        onError = { err ->
            if (active.get()) {
                onTransientError(err)
                stopInternal(notifyEnded = true)
            }
        }
    )

    fun start() {
        if (active.getAndSet(true)) return
        silenceCycles.set(0)
        router.acquire()
        ChimePlayer.playConnectChime()

        scope.launch(Dispatchers.IO) {
            if (!ensureModelLoaded()) {
                onTransientError("download local model in settings")
                stopInternal(notifyEnded = true)
                return@launch
            }
            if (active.get()) {
                beginListeningTurn()
            }
        }
    }

    fun isActive(): Boolean = active.get()

    fun interruptSpeakingAndListen() {
        if (!active.get()) return
        handleUserBargeIn()
    }

    fun stop() {
        stopInternal(notifyEnded = true)
    }

    fun shutdown() {
        stopInternal(notifyEnded = false)
        ttsEngine.shutdown()
    }

    private suspend fun ensureModelLoaded(): Boolean {
        if (localLlmEngine.isLoaded()) return true
        val modelFile = modelManager.getModelFile() ?: return false
        onState(OrbState.THINKING)
        val sysPrompt = PromptBuilder.buildLocalPrompt(
            userName = preferences.getUserName(),
            language = preferences.getLanguage()
        )
        return localLlmEngine.loadModel(
            modelFile = modelFile,
            systemPrompt = sysPrompt,
            contextSize = preferences.getLocalContextSize(),
            threadCount = preferences.getLocalThreadCount()
        )
    }

    private fun beginListeningTurn() {
        if (!active.get()) return
        bargeInMonitor.stop()
        onState(OrbState.LISTENING)
        speechRecognizer.startListening(preferences.getSttLanguage())
    }

    private fun handleUserBargeIn() {
        generationJob?.cancel()
        generationJob = null
        localLlmEngine.cancelGeneration()
        bargeInMonitor.stop()
        ttsEngine.interrupt()
        beginListeningTurn()
    }

    private fun handleRecognizedText(userText: String) {
        val clean = userText.trim()
        val lower = clean.lowercase()
        if (lower in setOf("stop", "exit", "bye", "goodbye", "cancel", "band karo")) {
            chatHistoryStore.append("user", clean, source = "local")
            chatHistoryStore.append("assistant", "Okay, standing by.", source = "local")
            stopInternal(notifyEnded = true)
            return
        }

        chatHistoryStore.append("user", clean, source = "local")
        val emotion = EmotionAnalyzer.analyze(clean)
        ttsEngine.setEmotionProfile(emotion)
        onState(OrbState.THINKING)

        generationJob?.cancel()
        generationJob = scope.launch(Dispatchers.IO) {
            // Check deterministic offline phone commands first
            val cmd = OfflineActionRouter.matchCommand(clean)
            if (cmd != null) {
                if (cmd.toolName != "blocked_notice") {
                    toolDispatcher.dispatch(cmd.toolName, cmd.args) {}
                }
                chatHistoryStore.append("assistant", cmd.spokenReply, source = "action")
                if (active.get()) {
                    ttsEngine.speakSegment(cmd.spokenReply, flushQueue = true)
                }
                return@launch
            }

            if (!ensureModelLoaded()) {
                onTransientError("local model not loaded")
                stopInternal(notifyEnded = true)
                return@launch
            }

            val sentenceBuffer = StringBuilder()
            var spokeFirstChunk = false

            val result = localLlmEngine.generateReply(clean, maxTokens = 180) { token ->
                if (!active.get()) return@generateReply
                sentenceBuffer.append(token)
                val buffered = sentenceBuffer.toString()
                val splitIdx = findSentenceBoundary(buffered)
                if (splitIdx >= 0) {
                    val segment = buffered.substring(0, splitIdx + 1).trim()
                    sentenceBuffer.delete(0, splitIdx + 1)
                    if (segment.isNotEmpty()) {
                        ttsEngine.speakSegment(segment, flushQueue = !spokeFirstChunk)
                        spokeFirstChunk = true
                    }
                }
            }

            if (!active.get()) return@launch

            val remainder = sentenceBuffer.toString().trim()
            if (remainder.isNotEmpty()) {
                ttsEngine.speakSegment(remainder, flushQueue = !spokeFirstChunk)
                spokeFirstChunk = true
            }

            result.onSuccess { fullReply ->
                val finalReply = fullReply.ifBlank { "I heard you." }
                chatHistoryStore.append("assistant", finalReply, source = "local")
                if (!spokeFirstChunk && active.get()) {
                    ttsEngine.speakSegment(finalReply, flushQueue = true)
                }
            }.onFailure {
                if (active.get()) {
                    onTransientError("local inference interrupted")
                    beginListeningTurn()
                }
            }
        }
    }

    private fun findSentenceBoundary(text: String): Int {
        if (text.length < 16) return -1
        for (i in text.indices) {
            val ch = text[i]
            if ((ch == '.' || ch == '!' || ch == '?' || ch == '।' || ch == '\n') && i >= 10) {
                return i
            }
        }
        return -1
    }

    private fun stopInternal(notifyEnded: Boolean) {
        if (!active.getAndSet(false)) return
        generationJob?.cancel()
        generationJob = null
        localLlmEngine.cancelGeneration()
        bargeInMonitor.stop()
        speechRecognizer.stopListening()
        ttsEngine.interrupt()
        router.release()
        onAudioLevel(0f)
        onState(OrbState.STANDBY)
        if (notifyEnded) onEnded()
    }

    private companion object {
        const val MAX_SILENCE_CYCLES = 3 // ~25 seconds total continuous silence
    }
}
